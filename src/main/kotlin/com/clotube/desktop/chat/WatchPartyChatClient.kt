package com.clotube.desktop.chat

import com.google.gson.Gson
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO

/**
 * Pure encrypted RFC 6455 WebSocket + chunked AES-256-GCM HTTP media client for Clotube's
 * decoupled Watch Party Chat.
 *
 * Completely independent of `WatchPartySyncController`, `LanShareServer`, and active video players.
 */
class WatchPartyChatClient(
    host: String,
    port: Int,
    token: String,
    pin: String,
    val accountUsername: String,
    val displayName: String,
    private val initialReconnectKey: String? = null,
    roomContentKey: ByteArray? = null,
    private val listener: Listener
) {
    @Volatile var host: String = host
        private set
    @Volatile var port: Int = port
        private set
    @Volatile var token: String = token
        private set
    @Volatile var pin: String = pin
        private set

    interface Listener {
        fun onConnecting()
        fun onKnocking(knockId: String, roomTitle: String)
        fun onConnected(authOk: ChatEnvelope)
        fun onReconnecting(attempt: Int)
        fun onMessageAdded(msg: ChatMessageRecord)
        fun onMessageEdited(op: ChatMessageRecord)
        fun onMessageDeleted(op: ChatMessageRecord)
        fun onMessageHardDeleted(targetMsgId: String, msgSeq: Long, pinnedIds: List<String>) {}
        fun onReactionToggled(op: ChatMessageRecord)
        fun onPinUpdated(op: ChatMessageRecord, pinnedIds: List<String>)
        fun onSystemEvent(msg: ChatMessageRecord)
        fun onParticipantsUpdated(participants: List<ChatParticipant>)
        fun onTypingChanged(peerId: String, displayName: String, isTyping: Boolean)
        fun onHistoryPageReceived(messages: List<ChatMessageRecord>, hasMore: Boolean, oldestSeq: Long)
        fun onError(message: String)
        fun onHostClosedChat(reason: String) {}
        fun onDisconnected(reason: String, wasKickedOrRejected: Boolean)
        fun onTransferOffer(offer: TransferOfferDto) {}
        fun onTransferAccept(accept: TransferAcceptDto) {}
        fun onTransferDecline(decline: TransferDeclineDto) {}
        fun onTransferPreparing(preparing: TransferPreparingDto) {}
        fun onTransferCancelled(cancelled: TransferCancelledDto) {}
        fun onTransferCommitted(commit: TransferCommitDto) {}
        fun onTransferReconnectSucceeded(authOk: ChatEnvelope) {}
        fun onChatTransferred(transferred: ChatTransferredDto) {}
    }

    private val gson = Gson()
    private val secureRandom = SecureRandom()
    private val closed = AtomicBoolean(false)
    private val writeLock = Any()
    private val outboxLock = Any()
    private val outbox = ArrayDeque<ChatEnvelope>()
    private val inFlightMutableFrames = LinkedHashMap<String, ChatEnvelope>(24)
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Clotube-ChatClient-IO").apply { isDaemon = true }
    }
    private val pingScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "Clotube-ChatClient-Ping").apply { isDaemon = true }
    }

    @Volatile private var socket: Socket? = null
    @Volatile private var output: BufferedOutputStream? = null
    @Volatile private var sessionKey: ByteArray? = null
    @Volatile private var mediaKey: ByteArray? = null
    private val roomKey: ByteArray? = roomContentKey?.copyOf()
    @Volatile var peerId: String = ""
        private set
    @Volatile private var savedReconnectKey: String? = initialReconnectKey
    @Volatile private var pendingReconnectTicket: String? = null
    @Volatile private var pendingTransferCommit: TransferCommitDto? = null
    @Volatile private var isTransferPreparing: Boolean = false
    @Volatile private var cutoverInProgress: Boolean = false
    @Volatile private var isTransferReconnectAttempt: Boolean = false
    @Volatile private var uploadGateLatch: CountDownLatch = CountDownLatch(0)
    @Volatile private var isConnectedFlag: Boolean = false
    @Volatile private var hostClosedHandled: Boolean = false
    @Volatile private var transferredHandled: Boolean = false
    @Volatile private var lastTypingSentMs: Long = 0L

    fun isTransferBuffering(): Boolean = isTransferPreparing || cutoverInProgress

    fun bufferedOutboxCount(): Int = synchronized(outboxLock) { outbox.size }

    fun start() {
        executor.execute {
            runConnectLoop()
        }
        pingScheduler.scheduleAtFixedRate({
            if (!closed.get() && isConnectedFlag) {
                try {
                    sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_PING, timestampMs = System.currentTimeMillis()))
                } catch (_: Exception) {}
            }
        }, 20L, 20L, TimeUnit.SECONDS)
    }

    fun isConnected(): Boolean = !closed.get() && isConnectedFlag

    private fun runConnectLoop() {
        var attempt = 0
        while (!closed.get()) {
            try {
                if (isTransferReconnectAttempt) {
                    // Silent cutover reconnect: do not emit CONNECTING/RECONNECTING noise.
                } else if (attempt == 0) {
                    listener.onConnecting()
                } else {
                    listener.onReconnecting(attempt)
                }
                val outcome = connectAndPump()

                // If TRANSFER_COMMIT arrived, immediately perform a silent cutover to the new Host
                // without emitting onHostClosedChat or onDisconnected.
                val commit = pendingTransferCommit
                if (commit != null && !closed.get()) {
                    pendingTransferCommit = null
                    val parsedUri = validatePrivateTransferUri(commit.newEndpointUrl)
                    if (parsedUri != null) {
                        host = parsedUri.host
                        port = parsedUri.port
                        token = commit.newRoomToken
                        pendingReconnectTicket = commit.reconnectTicket.takeIf { it.isNotBlank() }
                        isTransferReconnectAttempt = true
                        cutoverInProgress = true
                        transferredHandled = false
                        attempt = 0
                        continue
                    } else {
                        cutoverInProgress = false
                        isTransferPreparing = false
                        isTransferReconnectAttempt = false
                        releaseUploadGate()
                        listener.onError("Rejected non-private transfer target endpoint")
                        break
                    }
                }

                if (closed.get() || outcome.terminal || transferredHandled) {
                    releaseUploadGate()
                    if (!closed.get() && !hostClosedHandled && !transferredHandled) {
                        listener.onDisconnected(outcome.reason, outcome.terminal)
                    }
                    break
                }
            } catch (e: Exception) {
                if (closed.get()) break
                if (transferredHandled && pendingTransferCommit == null) break
            }
            attempt++
            if (attempt > 4) {
                cutoverInProgress = false
                isTransferPreparing = false
                isTransferReconnectAttempt = false
                releaseUploadGate()
                if (!closed.get() && !transferredHandled) {
                    listener.onDisconnected("Lost connection to chat server", false)
                }
                break
            }
            try {
                Thread.sleep(minOf(4_000L, if (isTransferReconnectAttempt) 250L * attempt else 700L * attempt))
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private data class PumpOutcome(val reason: String, val terminal: Boolean)

    private fun connectAndPump(): PumpOutcome {
        val sock = Socket()
        socket = sock
        sock.tcpNoDelay = true
        sock.connect(InetSocketAddress(host, port), 5_000)
        sock.soTimeout = 10_000

        val input = BufferedInputStream(sock.getInputStream(), 16 * 1024)
        val out = BufferedOutputStream(sock.getOutputStream(), 16 * 1024)
        output = out

        val wsKeyBytes = ByteArray(16).also { secureRandom.nextBytes(it) }
        val wsKey = Base64.getEncoder().encodeToString(wsKeyBytes)
        val upgradeReq = buildString {
            append("GET ${ChatProtocolConstants.WS_PATH} HTTP/1.1\r\n")
            append("Host: $host:$port\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: $wsKey\r\n")
            append("Sec-WebSocket-Version: 13\r\n\r\n")
        }
        out.write(upgradeReq.toByteArray(StandardCharsets.US_ASCII))
        out.flush()

        val respHeaders = readHttpHeaderBlock(input)
            ?: return PumpOutcome("Connection closed during handshake", false)
        if (!respHeaders.startsWith("HTTP/1.1 101")) {
            return PumpOutcome("Chat server rejected connection", true)
        }

        val helloRaw = ChatServerEngine.readWsTextFrame(input, maxPayloadBytes = 32 * 1024)
            ?: return PumpOutcome("Missing server HELLO", false)
        val hello = gson.fromJson(helloRaw, ChatEnvelope::class.java)
            ?: return PumpOutcome("Malformed server HELLO", true)
        if (hello.type != ChatProtocolConstants.TYPE_HELLO || hello.serverX25519Pub.isNullOrBlank()) {
            return PumpOutcome("Incompatible chat server protocol", true)
        }

        val clientKp = WatchPartyChatCrypto.generateX25519KeyPair()
        val serverPub = WatchPartyChatCrypto.decodeX25519PublicKey(hello.serverX25519Pub)
        val shared = WatchPartyChatCrypto.computeSharedSecret(clientKp.private, serverPub)
        val derivedKey = WatchPartyChatCrypto.deriveSessionKey(shared, token)
        sessionKey = derivedKey

        val ticketForThisAttempt = pendingReconnectTicket
        val innerAuth = ChatEnvelope(
            token = token,
            pin = if (!ticketForThisAttempt.isNullOrBlank()) "" else pin,
            accountUsername = accountUsername,
            displayName = displayName,
            reconnectKey = if (!ticketForThisAttempt.isNullOrBlank()) null else savedReconnectKey,
            reconnectTicket = ticketForThisAttempt,
            supportsChatTransfer = true
        )
        val blob = WatchPartyChatCrypto.encryptText(derivedKey, gson.toJson(innerAuth), aad = "clotube-chat-auth-v1")
        val outerAuth = ChatEnvelope(
            type = ChatProtocolConstants.TYPE_AUTH,
            clientX25519Pub = WatchPartyChatCrypto.encodePublicKey(clientKp.public),
            iv = blob.ivBase64,
            ciphertext = blob.ciphertextBase64
        )
        synchronized(writeLock) {
            ChatServerEngine.writeWsTextFrame(out, gson.toJson(outerAuth), masked = true)
        }

        sock.soTimeout = 0 // Wait indefinitely for Knock approval or live frames.
        while (!closed.get() && !sock.isClosed) {
            val frame = ChatServerEngine.readWsTextFrame(input, maxPayloadBytes = 512 * 1024) ?: break
            val outer = try { gson.fromJson(frame, ChatEnvelope::class.java) } catch (_: Exception) { continue } ?: continue

            if (outer.type == ChatProtocolConstants.TYPE_AUTH_ERROR && outer.iv.isNullOrBlank()) {
                return PumpOutcome(outer.error ?: "Authentication failed", true)
            }
            if (outer.iv.isNullOrBlank() || outer.ciphertext.isNullOrBlank()) continue
            val plain = try {
                WatchPartyChatCrypto.decryptText(derivedKey, outer.iv, outer.ciphertext)
            } catch (_: Exception) {
                continue
            }
            val env = try { gson.fromJson(plain, ChatEnvelope::class.java) } catch (_: Exception) { continue } ?: continue

            when (env.type) {
                ChatProtocolConstants.TYPE_AUTH_PENDING -> {
                    listener.onKnocking(env.knockId.orEmpty(), hello.roomTitle.orEmpty())
                }
                ChatProtocolConstants.TYPE_AUTH_ERROR -> {
                    return PumpOutcome(env.error ?: "Access denied", true)
                }
                ChatProtocolConstants.TYPE_AUTH_OK -> {
                    val assignedPeerId = env.peerId.orEmpty()
                    peerId = assignedPeerId
                    savedReconnectKey = env.reconnectKey ?: savedReconnectKey
                    pendingReconnectTicket = null
                    mediaKey = WatchPartyChatCrypto.deriveMediaKey(derivedKey, assignedPeerId)
                    isConnectedFlag = true
                    val wasTransferReconnect = isTransferReconnectAttempt
                    isTransferReconnectAttempt = false
                    cutoverInProgress = false
                    isTransferPreparing = false
                    releaseUploadGate()
                    val decryptedTail = env.messages.orEmpty().map { decryptRecord(it) }
                    val authOkEnv = env.copy(messages = decryptedTail)
                    if (wasTransferReconnect) {
                        listener.onTransferReconnectSucceeded(authOkEnv)
                    } else {
                        listener.onConnected(authOkEnv)
                    }
                    flushOutboxLockedOrUnlocked()
                }
                ChatProtocolConstants.TYPE_MSG_BROADCAST -> env.message?.let { listener.onMessageAdded(decryptRecord(it)) }
                ChatProtocolConstants.TYPE_MSG_EDITED,
                ChatProtocolConstants.TYPE_MSG_EDIT -> env.message?.let { listener.onMessageEdited(decryptRecord(it)) }
                ChatProtocolConstants.TYPE_MSG_DELETE -> env.message?.let { listener.onMessageDeleted(it) }
                ChatServerEngine.TYPE_MSG_HARD_DELETED -> {
                    env.targetMsgId?.takeIf { it.isNotBlank() }?.let { targetId ->
                        listener.onMessageHardDeleted(
                            targetMsgId = targetId,
                            msgSeq = env.lastSeq ?: 0L,
                            pinnedIds = env.pinnedMsgIds.orEmpty()
                        )
                    }
                }
                ChatProtocolConstants.TYPE_REACTION_TOGGLE -> env.message?.let { listener.onReactionToggled(it) }
                ChatProtocolConstants.TYPE_PIN_TOGGLE -> {
                    env.message?.let { listener.onPinUpdated(it, env.pinnedMsgIds.orEmpty()) }
                }
                ChatProtocolConstants.TYPE_SYSTEM_EVENT -> env.message?.let { listener.onSystemEvent(it) }
                ChatProtocolConstants.TYPE_PARTICIPANTS -> listener.onParticipantsUpdated(env.participants.orEmpty())
                ChatProtocolConstants.TYPE_TYPING -> {
                    listener.onTypingChanged(env.peerId.orEmpty(), env.displayName.orEmpty(), env.isTyping == true)
                }
                ChatProtocolConstants.TYPE_HISTORY_PAGE_RESPONSE -> {
                    listener.onHistoryPageReceived(
                        messages = env.messages.orEmpty().map { decryptRecord(it) },
                        hasMore = env.hasMore == true,
                        oldestSeq = env.oldestSeq ?: 0L
                    )
                }
                ChatProtocolConstants.TYPE_TRANSFER_OFFER -> {
                    env.transferOffer?.let { listener.onTransferOffer(it) }
                }
                ChatProtocolConstants.TYPE_TRANSFER_ACCEPT -> {
                    env.transferAccept?.let { listener.onTransferAccept(it) }
                }
                ChatProtocolConstants.TYPE_TRANSFER_DECLINE -> {
                    env.transferDecline?.let { listener.onTransferDecline(it) }
                }
                ChatProtocolConstants.TYPE_TRANSFER_PREPARING -> {
                    val prep = env.transferPreparing
                    if (prep != null) {
                        enterTransferPreparing()
                        listener.onTransferPreparing(prep)
                    }
                }
                ChatProtocolConstants.TYPE_TRANSFER_CANCELLED -> {
                    exitTransferPreparingAndFlush()
                    env.transferCancelled?.let { listener.onTransferCancelled(it) }
                }
                ChatProtocolConstants.TYPE_TRANSFER_COMMIT -> {
                    val commit = env.transferCommit
                    if (commit != null) {
                        enterTransferPreparing()
                        cutoverInProgress = true
                        pendingTransferCommit = commit
                        isConnectedFlag = false
                        listener.onTransferCommitted(commit)
                        // Break out cleanly to open the fresh WebSocket to C with reconnectTicket.
                        return PumpOutcome("transfer_commit", false)
                    }
                }
                ChatProtocolConstants.TYPE_CHAT_TRANSFERRED -> {
                    val dto = env.chatTransferred ?: ChatTransferredDto()
                    isConnectedFlag = false
                    transferredHandled = true
                    if (pendingTransferCommit == null) {
                        isTransferPreparing = false
                        releaseUploadGate()
                    }
                    // Strictly distinct from CHAT_SERVER_CLOSED: do NOT zeroize roomKey, do NOT fire onHostClosedChat.
                    listener.onChatTransferred(dto)
                    return PumpOutcome("chat_transferred", true)
                }
                ChatProtocolConstants.TYPE_ERROR -> {
                    if (env.code == ChatProtocolConstants.CODE_TRANSFER_IN_PROGRESS) {
                        // Silently re-queue the rejected frame into the FIFO outbox for flush after cutover/rollback.
                        val reqId = env.reqId
                        if (!reqId.isNullOrBlank()) {
                            synchronized(outboxLock) {
                                inFlightMutableFrames.remove(reqId)?.let { retryEnv ->
                                    enqueueOutboxLocked(retryEnv)
                                }
                            }
                        }
                        enterTransferPreparing()
                    } else {
                        env.reqId?.let { id -> synchronized(outboxLock) { inFlightMutableFrames.remove(id) } }
                        env.error?.takeIf { it.isNotBlank() }?.let { listener.onError(it) }
                    }
                }
                ChatProtocolConstants.TYPE_KICKED -> {
                    isConnectedFlag = false
                    return PumpOutcome(env.reason ?: "Removed by Chat Host", true)
                }
                ChatServerEngine.TYPE_CHAT_SERVER_CLOSED,
                ChatProtocolConstants.TYPE_SESSION_ENDED -> {
                    if (transferredHandled || cutoverInProgress || pendingTransferCommit != null) {
                        return PumpOutcome("transfer_in_progress", false)
                    }
                    isConnectedFlag = false
                    hostClosedHandled = true
                    val msg = env.reason?.takeIf { it.isNotBlank() && it != "chat_host_closed" } ?: "The host closed the chat"
                    WatchPartyChatCrypto.zeroize(roomKey)
                    WatchPartyChatCrypto.zeroize(sessionKey)
                    WatchPartyChatCrypto.zeroize(mediaKey)
                    sessionKey = null
                    mediaKey = null
                    listener.onHostClosedChat(msg)
                    return PumpOutcome(msg, true)
                }
            }
        }
        isConnectedFlag = false
        return PumpOutcome("Disconnected", false)
    }

    fun sendMessage(
        text: String,
        moviePosMs: Long? = null,
        replyToMsgId: String? = null,
        replyToDisplayName: String? = null,
        replyToSnippet: String? = null,
        attachment: ChatAttachment? = null,
        attachments: List<ChatAttachment> = emptyList(),
        mentionedPeerIds: List<String> = emptyList(),
        mentionEveryone: Boolean = false,
        isSticker: Boolean = false,
        stickerName: String? = null
    ) {
        val activeRoomKey = roomKey ?: throw IOException("Missing Layer-2 E2EE room key")
        val msgId = UUID.randomUUID().toString()
        val effectiveAttachments = if (attachments.isNotEmpty()) {
            attachments.take(ChatProtocolConstants.MAX_IMAGES_PER_MESSAGE)
        } else {
            listOfNotNull(attachment)
        }
        val primaryAttachment = effectiveAttachments.firstOrNull()
        val safeStickerName = stickerName?.take(LocalStickerStore.MAX_NAME_LENGTH)?.takeIf { isSticker && it.isNotBlank() }
        val payload = ChatE2eeContentPayload(
            displayName = displayName,
            text = text,
            moviePosMs = moviePosMs,
            replyToMsgId = replyToMsgId,
            replyToDisplayName = replyToDisplayName,
            replyToSnippet = replyToSnippet,
            attachment = primaryAttachment,
            attachments = effectiveAttachments,
            isSticker = isSticker,
            stickerName = safeStickerName,
            mentionedPeerIds = mentionedPeerIds.distinct(),
            mentionEveryone = mentionEveryone
        )
        val aad = WatchPartyChatCrypto.buildE2eeAad(msgId = msgId, senderPeerId = peerId)
        val plainBytes = gson.toJson(payload).toByteArray(StandardCharsets.UTF_8)
        val framedBytes = ChatHistorySpillStore.compressPayload(plainBytes)
        val blob = try {
            WatchPartyChatCrypto.encryptBytes(activeRoomKey, framedBytes, aad.toByteArray(StandardCharsets.UTF_8))
        } finally {
            WatchPartyChatCrypto.zeroize(plainBytes)
            WatchPartyChatCrypto.zeroize(framedBytes)
        }
        val opaqueList = effectiveAttachments.map {
            ChatAttachment(mediaId = it.mediaId, sizeBytes = it.sizeBytes, hasThumb = it.hasThumb, kind = "encrypted")
        }
        sendEncrypted(
            ChatEnvelope(
                type = ChatProtocolConstants.TYPE_MSG_SEND,
                reqId = UUID.randomUUID().toString(),
                targetMsgId = msgId,
                attachment = opaqueList.firstOrNull(),
                attachments = opaqueList.takeIf { it.isNotEmpty() },
                e2eeVersion = 2,
                e2eeIv = blob.ivBase64,
                e2eePayload = blob.ciphertextBase64,
                e2eeAad = aad
            )
        )
    }

    fun sendEdit(
        targetMsgId: String,
        newText: String,
        mentionedPeerIds: List<String> = emptyList(),
        mentionEveryone: Boolean = false,
        targetMsgSeq: Long = 0L,
        nextEditRevision: Int = 1,
        preserveAttachment: ChatAttachment? = null,
        preserveAttachments: List<ChatAttachment> = emptyList(),
        preserveMoviePosMs: Long? = null,
        preserveIsSticker: Boolean = false,
        preserveStickerName: String? = null
    ) {
        val activeRoomKey = roomKey ?: throw IOException("Missing Layer-2 E2EE room key")
        val safeRev = nextEditRevision.coerceAtLeast(1)
        val effectiveAtts = if (preserveAttachments.isNotEmpty()) {
            preserveAttachments.take(ChatProtocolConstants.MAX_IMAGES_PER_MESSAGE)
        } else {
            listOfNotNull(preserveAttachment)
        }
        val safeStickerName = preserveStickerName?.take(LocalStickerStore.MAX_NAME_LENGTH)?.takeIf { preserveIsSticker && it.isNotBlank() }
        val payload = ChatE2eeContentPayload(
            displayName = displayName,
            text = newText,
            moviePosMs = preserveMoviePosMs,
            attachment = effectiveAtts.firstOrNull(),
            attachments = effectiveAtts,
            isSticker = preserveIsSticker,
            stickerName = safeStickerName,
            editedAtMs = System.currentTimeMillis(),
            editRevision = safeRev,
            mentionedPeerIds = mentionedPeerIds.distinct(),
            mentionEveryone = mentionEveryone
        )
        val aad = WatchPartyChatCrypto.buildE2eeAad(
            msgId = targetMsgId,
            senderPeerId = peerId,
            msgSeqHint = targetMsgSeq,
            targetMsgId = targetMsgId,
            editRevision = safeRev
        )
        val plainBytes = gson.toJson(payload).toByteArray(StandardCharsets.UTF_8)
        val framedBytes = ChatHistorySpillStore.compressPayload(plainBytes)
        val blob = try {
            // Fresh random 12-byte GCM IV is generated on every encryptBytes call.
            WatchPartyChatCrypto.encryptBytes(activeRoomKey, framedBytes, aad.toByteArray(StandardCharsets.UTF_8))
        } finally {
            WatchPartyChatCrypto.zeroize(plainBytes)
            WatchPartyChatCrypto.zeroize(framedBytes)
        }
        sendEncrypted(
            ChatEnvelope(
                type = ChatProtocolConstants.TYPE_MSG_EDIT,
                targetMsgId = targetMsgId,
                editRevision = safeRev,
                e2eeVersion = 2,
                e2eeIv = blob.ivBase64,
                e2eePayload = blob.ciphertextBase64,
                e2eeAad = aad
            )
        )
    }

    private fun decryptRecord(rec: ChatMessageRecord): ChatMessageRecord {
        if (rec.recordType == ChatProtocolConstants.RECORD_SYSTEM || rec.e2eePayload.isNullOrBlank() || rec.e2eeIv.isNullOrBlank()) {
            return rec
        }
        val activeRoomKey = roomKey ?: return rec.copy(
            senderDisplayName = rec.senderAccountUsername.ifBlank { "Member" },
            text = "[Encrypted message — missing room key]"
        )
        val expectedAad = when {
            rec.editRevision > 0 -> {
                val targetId = rec.targetMsgId?.takeIf { it.isNotBlank() } ?: rec.msgId
                val targetSeq = rec.targetMsgSeq ?: rec.msgSeq
                val aadSender = rec.editSenderPeerId?.takeIf { it.isNotBlank() } ?: rec.senderPeerId
                WatchPartyChatCrypto.buildE2eeAad(
                    msgId = targetId,
                    senderPeerId = aadSender,
                    msgSeqHint = targetSeq,
                    targetMsgId = targetId,
                    editRevision = rec.editRevision
                )
            }
            rec.recordType == ChatProtocolConstants.RECORD_EDIT -> {
                val targetId = rec.targetMsgId.orEmpty()
                val aadSender = rec.editSenderPeerId?.takeIf { it.isNotBlank() } ?: rec.senderPeerId
                WatchPartyChatCrypto.buildE2eeAad(targetId, aadSender, 0L, targetId, 0)
            }
            else -> WatchPartyChatCrypto.buildE2eeAad(rec.msgId, rec.senderPeerId)
        }
        val framedBytes = try {
            WatchPartyChatCrypto.decryptBytes(
                key = activeRoomKey,
                ivBase64 = rec.e2eeIv,
                ciphertextBase64 = rec.e2eePayload,
                aad = expectedAad.toByteArray(StandardCharsets.UTF_8)
            )
        } catch (_: Exception) {
            return rec.copy(
                senderDisplayName = rec.senderAccountUsername.ifBlank { "Member" },
                text = UNDECRYPTABLE_MARKER
            )
        }
        val plainBytes = try {
            ChatHistorySpillStore.decompressPayload(framedBytes)
        } catch (_: Exception) {
            WatchPartyChatCrypto.zeroize(framedBytes)
            return rec.copy(
                senderDisplayName = rec.senderAccountUsername.ifBlank { "Member" },
                text = "[Rejected oversized or malformed compressed payload]"
            )
        } finally {
            WatchPartyChatCrypto.zeroize(framedBytes)
        }
        return try {
            val payload = gson.fromJson(String(plainBytes, StandardCharsets.UTF_8), ChatE2eeContentPayload::class.java)
                ?: return rec
            if (rec.editRevision > 0 && payload.editRevision > 0 && payload.editRevision != rec.editRevision) {
                return rec.copy(
                    senderDisplayName = rec.senderAccountUsername.ifBlank { "Member" },
                    text = "[Rejected mismatched edit revision]"
                )
            }
            @Suppress("USELESS_ELVIS")
            val safeMentions = payload.mentionedPeerIds ?: emptyList()
            @Suppress("USELESS_ELVIS")
            val safePayloadAtts = payload.attachments ?: emptyList()
            val effectiveAttachments = when {
                safePayloadAtts.isNotEmpty() -> safePayloadAtts
                payload.attachment != null -> listOf(payload.attachment)
                else -> rec.allAttachments
            }
            rec.copy(
                senderDisplayName = payload.displayName.ifBlank { rec.senderAccountUsername.ifBlank { "Member" } },
                text = payload.text,
                moviePosMs = payload.moviePosMs ?: rec.moviePosMs,
                replyToMsgId = payload.replyToMsgId ?: rec.replyToMsgId,
                replyToDisplayName = payload.replyToDisplayName ?: rec.replyToDisplayName,
                replyToSnippet = payload.replyToSnippet ?: rec.replyToSnippet,
                attachment = effectiveAttachments.firstOrNull(),
                attachments = effectiveAttachments,
                isSticker = payload.isSticker,
                stickerName = payload.stickerName?.take(LocalStickerStore.MAX_NAME_LENGTH),
                editedAtMs = payload.editedAtMs ?: rec.editedAtMs,
                editRevision = maxOf(rec.editRevision, payload.editRevision),
                mentionedPeerIds = safeMentions,
                mentionEveryone = payload.mentionEveryone
            )
        } finally {
            WatchPartyChatCrypto.zeroize(plainBytes)
        }
    }

    fun sendDelete(targetMsgId: String) {
        sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_MSG_DELETE, reqId = UUID.randomUUID().toString(), targetMsgId = targetMsgId))
    }

    fun sendReactionToggle(targetMsgId: String, emoji: String) {
        sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_REACTION_TOGGLE, reqId = UUID.randomUUID().toString(), targetMsgId = targetMsgId, emoji = emoji))
    }

    fun sendPinToggle(targetMsgId: String) {
        sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_PIN_TOGGLE, reqId = UUID.randomUUID().toString(), targetMsgId = targetMsgId))
    }

    fun sendTransferOffer(offer: TransferOfferDto) {
        sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_TRANSFER_OFFER, reqId = UUID.randomUUID().toString(), transferOffer = offer))
    }

    fun sendTransferAccept(accept: TransferAcceptDto) {
        sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_TRANSFER_ACCEPT, reqId = UUID.randomUUID().toString(), transferAccept = accept))
    }

    fun sendTransferDecline(decline: TransferDeclineDto) {
        sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_TRANSFER_DECLINE, reqId = UUID.randomUUID().toString(), transferDecline = decline))
    }

    /**
     * Pre-cutover reachability probe against candidate `<ip>:<port>/chat/transfer-health`.
     * Rejects `0.0.0.0`, public IPs, and loopback advertises on LAN/Tailscale connections.
     */
    fun probeTransferHealth(
        targetEndpointUrl: String,
        probeToken: String,
        transferEpoch: Long,
        timeoutMs: Int = 7_000
    ): Boolean {
        if (probeToken.isBlank() || transferEpoch <= 0L) return false
        val uri = validatePrivateTransferUri(targetEndpointUrl) ?: return false
        val normalizedBase = "http://${uri.host}:${uri.port}"
        val headers = ChatServerEngine.signTransferHeaders(
            token = probeToken,
            epoch = transferEpoch,
            method = "GET",
            path = ChatProtocolConstants.TRANSFER_HEALTH_PATH
        )
        val conn = try {
            (URL("$normalizedBase${ChatProtocolConstants.TRANSFER_HEALTH_PATH}").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs.coerceIn(500, 10_000)
                readTimeout = timeoutMs.coerceIn(500, 10_000)
                useCaches = false
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
        } catch (_: Exception) {
            return false
        }
        return try {
            if (conn.responseCode != 200) return false
            val body = conn.inputStream.use { it.readNBytes(4096) }
            val resp = gson.fromJson(String(body, StandardCharsets.UTF_8), TransferHealthResponse::class.java) ?: return false
            resp.ok && resp.transferEpoch == transferEpoch && resp.staging && resp.ready
        } catch (_: Exception) {
            false
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Completes a seamless target-side Host promotion on C without dropping message history or drafts.
     */
    fun performSilentCutover(commit: TransferCommitDto) {
        val uri = validatePrivateTransferUri(commit.newEndpointUrl) ?: return
        enterTransferPreparing()
        cutoverInProgress = true
        pendingTransferCommit = commit.copy(newEndpointUrl = "http://${uri.host}:${uri.port}")
        isConnectedFlag = false
        try { socket?.close() } catch (_: Exception) {}
    }

    private fun validatePrivateTransferUri(urlRaw: String): URI? {
        return try {
            val uri = URI(urlRaw.trim())
            if (!uri.scheme.equals("http", ignoreCase = true) && !uri.scheme.equals("ws", ignoreCase = true)) return null
            if (uri.userInfo != null) return null
            val candidateHost = uri.host?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (uri.port !in 1..65535) return null
            if (candidateHost == "0.0.0.0" || candidateHost == "::" || candidateHost == "::0") return null
            val candidate = InetAddress.getByName(candidateHost)
            if (candidate.isAnyLocalAddress || candidate.isMulticastAddress || candidate !is Inet4Address) return null
            val currentBound = try { InetAddress.getByName(host) as? Inet4Address } catch (_: Exception) { null }
            if (currentBound != null && currentBound.isLoopbackAddress) {
                if (candidate.isLoopbackAddress) return uri
            }
            if (candidate.isLoopbackAddress) return null
            if (WatchPartyChatSecurity.isPrivateLanIpv4(candidate) || WatchPartyChatSecurity.isTailscaleCgnatIpv4(candidate)) {
                uri
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun enterTransferPreparing() {
        synchronized(outboxLock) {
            isTransferPreparing = true
            if (uploadGateLatch.count == 0L) {
                uploadGateLatch = CountDownLatch(1)
            }
        }
    }

    private fun exitTransferPreparingAndFlush() {
        synchronized(outboxLock) {
            isTransferPreparing = false
            releaseUploadGate()
        }
        flushOutboxLockedOrUnlocked()
    }

    private fun releaseUploadGate() {
        try { uploadGateLatch.countDown() } catch (_: Exception) {}
    }

    private fun awaitUploadGateIfPreparing(maxWaitMs: Long = 6_000L) {
        val latch = uploadGateLatch
        if (isTransferBuffering() && latch.count > 0L) {
            try { latch.await(maxWaitMs, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}
        }
    }

    private fun isMutableOutboxType(type: String): Boolean {
        return type == ChatProtocolConstants.TYPE_MSG_SEND ||
            type == ChatProtocolConstants.TYPE_MSG_EDIT ||
            type == ChatProtocolConstants.TYPE_MSG_DELETE ||
            type == ChatProtocolConstants.TYPE_REACTION_TOGGLE ||
            type == ChatProtocolConstants.TYPE_PIN_TOGGLE
    }

    private fun enqueueOutboxLocked(env: ChatEnvelope) {
        if (outbox.size >= MAX_OUTBOX_SIZE) {
            outbox.removeFirst()
        }
        outbox.addLast(env)
    }

    private fun trackInFlightLocked(env: ChatEnvelope) {
        val reqId = env.reqId ?: return
        if (inFlightMutableFrames.size >= 16) {
            val firstKey = inFlightMutableFrames.keys.firstOrNull()
            if (firstKey != null) inFlightMutableFrames.remove(firstKey)
        }
        inFlightMutableFrames[reqId] = env
    }

    private fun flushOutboxLockedOrUnlocked() {
        while (!closed.get() && isConnectedFlag && !isTransferBuffering()) {
            val next = synchronized(outboxLock) {
                if (outbox.isEmpty()) null else outbox.removeFirst()
            } ?: break
            sendEncryptedRaw(next)
        }
    }

    fun sendTyping(isTyping: Boolean) {
        val now = System.currentTimeMillis()
        if (isTyping && now - lastTypingSentMs < ChatProtocolConstants.TYPING_MIN_INTERVAL_MS) return
        lastTypingSentMs = now
        sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_TYPING, isTyping = isTyping))
    }

    fun requestHistoryPage(beforeSeq: Long, limit: Int = ChatProtocolConstants.DEFAULT_HISTORY_PAGE_SIZE) {
        sendEncrypted(
            ChatEnvelope(
                type = ChatProtocolConstants.TYPE_HISTORY_PAGE_REQUEST,
                reqId = UUID.randomUUID().toString(),
                beforeSeq = beforeSeq,
                limit = limit
            )
        )
    }

    /**
     * Client-side Layer-2 per-media AES-256-GCM encryption + Layer-1 transport streaming upload.
     * The blind server receives and stores strictly opaque `*.enc` / `*.thumb.enc` blobs.
     */
    fun uploadMediaFile(file: File, onProgress: ((Float) -> Unit)? = null): ChatAttachment {
        awaitUploadGateIfPreparing()
        val activeMediaKey = mediaKey ?: throw IOException("Not connected to chat server")
        if (!file.exists() || !file.isFile) throw IOException("Selected file does not exist")
        val plainSize = file.length()
        if (plainSize <= 0L) throw IOException("Cannot upload empty file")
        if (plainSize > ChatProtocolConstants.MAX_UPLOAD_BYTES) {
            throw WatchPartyChatCrypto.UploadTooLargeException("Max file size is 10 MB")
        }

        val headerProbe = ByteArray(32)
        FileInputStream(file).use { fis -> fis.read(headerProbe) }
        val format = ChatMediaStore.detectMagicFormat(headerProbe)
            ?: throw ChatMediaStore.UnsupportedMediaTypeException("Unsupported file format (allowed: JPEG, PNG, WebP, GIF, MP4, WebM, MOV)")

        // Generate thumbnail & dimensions locally on the client (never on the blind server).
        var width = 0
        var height = 0
        var plainThumbBytes: ByteArray? = null
        if (format.kind == "image" && format.extension != "webp") {
            try {
                val img = ImageIO.read(file)
                if (img != null) {
                    width = img.width
                    height = img.height
                    val maxDim = 320.0
                    val scale = minOf(1.0, maxDim / maxOf(width, height).toDouble())
                    val tw = maxOf(1, (width * scale).toInt())
                    val th = maxOf(1, (height * scale).toInt())
                    val outImg = BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB)
                    val g = outImg.createGraphics()
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                    g.drawImage(img, 0, 0, tw, th, null)
                    g.dispose()
                    val baos = ByteArrayOutputStream()
                    ImageIO.write(outImg, "jpg", baos)
                    plainThumbBytes = baos.toByteArray()
                }
            } catch (_: Exception) {}
        }

        val mediaContentKey = WatchPartyChatCrypto.generateMediaContentKey()
        val tempEncMedia = File.createTempFile("clotube_e2ee_media_", ".enc")
        var encThumbBytes: ByteArray? = null
        try {
            // Encrypt full media bytes locally with random per-media AES-256-GCM key.
            FileInputStream(file).use { fis ->
                FileOutputStream(tempEncMedia).use { fos ->
                    WatchPartyChatCrypto.encryptStream(fis, fos, mediaContentKey, maxPlaintextBytes = ChatProtocolConstants.MAX_UPLOAD_BYTES)
                }
            }
            val uploadedMedia = uploadOpaqueBlob(
                blobFile = tempEncMedia,
                activeMediaKey = activeMediaKey,
                blobKind = "media",
                existingMediaId = null,
                onProgress = onProgress
            )

            // Encrypt and upload 320px thumbnail blob if present.
            var hasThumb = false
            plainThumbBytes?.let { tb ->
                val thumbKey = WatchPartyChatCrypto.deriveMediaThumbKey(mediaContentKey)
                val encThumbOut = ByteArrayOutputStream()
                try {
                    WatchPartyChatCrypto.encryptStream(ByteArrayInputStream(tb), encThumbOut, thumbKey)
                    encThumbBytes = encThumbOut.toByteArray()
                    val thumbTmp = File.createTempFile("clotube_e2ee_thumb_", ".enc")
                    try {
                        thumbTmp.writeBytes(encThumbBytes!!)
                        uploadOpaqueBlob(thumbTmp, activeMediaKey, blobKind = "thumb", existingMediaId = uploadedMedia.mediaId, onProgress = null)
                        hasThumb = true
                    } finally {
                        thumbTmp.delete()
                    }
                } finally {
                    WatchPartyChatCrypto.zeroize(thumbKey)
                    WatchPartyChatCrypto.zeroize(tb)
                    WatchPartyChatCrypto.zeroize(encThumbBytes)
                }
            }

            return ChatAttachment(
                mediaId = uploadedMedia.mediaId,
                fileName = ChatMediaStore.sanitizeDisplayFileName(file.name, "${format.kind}.${format.extension}"),
                mimeType = format.mimeType,
                kind = format.kind,
                sizeBytes = plainSize,
                width = width,
                height = height,
                hasThumb = hasThumb,
                expired = false,
                mediaEncKeyB64 = WatchPartyChatCrypto.encodeKeyBase64(mediaContentKey)
            )
        } finally {
            tempEncMedia.delete()
            WatchPartyChatCrypto.zeroize(mediaContentKey)
            WatchPartyChatCrypto.zeroize(plainThumbBytes)
        }
    }

    private fun uploadOpaqueBlob(
        blobFile: File,
        activeMediaKey: ByteArray,
        blobKind: String,
        existingMediaId: String?,
        onProgress: ((Float) -> Unit)?
    ): ChatAttachment {
        val size = blobFile.length()
        val ts = System.currentTimeMillis()
        val sig = WatchPartyChatCrypto.signMediaRequest(activeMediaKey, "POST", ChatProtocolConstants.UPLOAD_PATH, ts)
        Socket().use { sock ->
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress(host, port), 5_000)
            sock.soTimeout = 30_000
            val out = BufferedOutputStream(sock.getOutputStream(), 32 * 1024)
            val inp = BufferedInputStream(sock.getInputStream(), 16 * 1024)
            val req = buildString {
                append("POST ${ChatProtocolConstants.UPLOAD_PATH} HTTP/1.1\r\n")
                append("Host: $host:$port\r\n")
                append("X-Chat-Peer: $peerId\r\n")
                append("X-Chat-Ts: $ts\r\n")
                append("X-Chat-Media-Auth: $sig\r\n")
                append("X-Chat-Opaque-Blob: 1\r\n")
                append("X-Chat-Blob-Kind: $blobKind\r\n")
                if (!existingMediaId.isNullOrBlank()) {
                    append("X-Chat-Media-Id: $existingMediaId\r\n")
                }
                append("Content-Type: application/octet-stream\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(req.toByteArray(StandardCharsets.US_ASCII))
            out.flush()

            FileInputStream(blobFile).use { fis ->
                WatchPartyChatCrypto.encryptStream(
                    input = fis,
                    output = out,
                    key = activeMediaKey,
                    maxPlaintextBytes = ChatProtocolConstants.MAX_UPLOAD_BYTES + 256L * 1024L,
                    onProgress = { sent ->
                        onProgress?.invoke((sent.toFloat() / maxOf(1L, size).toFloat()).coerceIn(0f, 1f))
                    }
                )
            }

            val respHeaders = readHttpHeaderBlock(inp) ?: throw IOException("Upload closed without response")
            val statusLine = respHeaders.substringBefore("\r\n")
            val bodyBytes = inp.readAllBytes()
            if (!statusLine.contains(" 200 ")) {
                throw IOException(String(bodyBytes, StandardCharsets.UTF_8).ifBlank { statusLine })
            }
            val enc = gson.fromJson(String(bodyBytes, StandardCharsets.UTF_8), WatchPartyChatCrypto.EncryptedBlob::class.java)
                ?: throw IOException("Invalid encrypted upload response")
            val decJson = WatchPartyChatCrypto.decryptText(activeMediaKey, enc.ivBase64, enc.ciphertextBase64, aad = "clotube-chat-upload-resp")
            return gson.fromJson(decJson, ChatAttachment::class.java)
                ?: throw IOException("Malformed attachment metadata")
        }
    }

    fun downloadThumbBytes(attachment: ChatAttachment): ByteArray? {
        val activeMediaKey = mediaKey ?: return null
        val contentKey = attachment.mediaEncKeyB64?.let { WatchPartyChatCrypto.decodeKeyBase64(it) } ?: return null
        val thumbKey = WatchPartyChatCrypto.deriveMediaThumbKey(contentKey)
        val path = "${ChatProtocolConstants.THUMB_PATH_PREFIX}${attachment.mediaId}"
        val encOut = ByteArrayOutputStream()
        val decOut = ByteArrayOutputStream()
        return try {
            streamEncryptedGet(path, activeMediaKey, encOut)
            WatchPartyChatCrypto.decryptStream(ByteArrayInputStream(encOut.toByteArray()), decOut, thumbKey)
            decOut.toByteArray().takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        } finally {
            WatchPartyChatCrypto.zeroize(contentKey)
            WatchPartyChatCrypto.zeroize(thumbKey)
        }
    }

    fun downloadMediaToFile(attachment: ChatAttachment, destFile: File, onProgress: ((Float) -> Unit)? = null): File {
        val activeMediaKey = mediaKey ?: throw IOException("Not connected to chat server")
        val contentKey = attachment.mediaEncKeyB64?.let { WatchPartyChatCrypto.decodeKeyBase64(it) }
            ?: throw IOException("Missing per-media decryption key")
        val path = "${ChatProtocolConstants.MEDIA_PATH_PREFIX}${attachment.mediaId}"
        destFile.parentFile?.mkdirs()
        val encTmp = File(destFile.parentFile, "${destFile.name}.enc.part")
        val plainTmp = File(destFile.parentFile, "${destFile.name}.part")
        try {
            FileOutputStream(encTmp).use { fos ->
                streamEncryptedGet(path, activeMediaKey, fos) { received ->
                    if (attachment.sizeBytes > 0L) {
                        onProgress?.invoke((received.toFloat() / maxOf(1L, attachment.sizeBytes).toFloat()).coerceIn(0f, 0.9f))
                    }
                }
            }
            FileInputStream(encTmp).use { fis ->
                FileOutputStream(plainTmp).use { fos ->
                    WatchPartyChatCrypto.decryptStream(fis, fos, contentKey, maxPlaintextBytes = ChatProtocolConstants.MAX_UPLOAD_BYTES)
                }
            }
            if (!plainTmp.renameTo(destFile)) {
                plainTmp.copyTo(destFile, overwrite = true)
                plainTmp.delete()
            }
            onProgress?.invoke(1f)
            return destFile
        } catch (t: Throwable) {
            plainTmp.delete()
            throw t
        } finally {
            encTmp.delete()
            WatchPartyChatCrypto.zeroize(contentKey)
        }
    }

    private fun streamEncryptedGet(
        path: String,
        activeMediaKey: ByteArray,
        dest: java.io.OutputStream,
        onProgress: ((Long) -> Unit)? = null
    ) {
        val ts = System.currentTimeMillis()
        val sig = WatchPartyChatCrypto.signMediaRequest(activeMediaKey, "GET", path, ts)
        Socket().use { sock ->
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress(host, port), 5_000)
            sock.soTimeout = 30_000
            val out = BufferedOutputStream(sock.getOutputStream(), 16 * 1024)
            val inp = BufferedInputStream(sock.getInputStream(), 32 * 1024)
            val req = buildString {
                append("GET $path HTTP/1.1\r\n")
                append("Host: $host:$port\r\n")
                append("X-Chat-Peer: $peerId\r\n")
                append("X-Chat-Ts: $ts\r\n")
                append("X-Chat-Media-Auth: $sig\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(req.toByteArray(StandardCharsets.US_ASCII))
            out.flush()

            val headers = readHttpHeaderBlock(inp) ?: throw IOException("No HTTP response")
            val statusLine = headers.substringBefore("\r\n")
            if (!statusLine.contains(" 200 ") && !statusLine.contains(" 206 ")) {
                throw IOException("Media unavailable ($statusLine)")
            }
            WatchPartyChatCrypto.decryptStream(
                input = inp,
                output = dest,
                key = activeMediaKey,
                maxPlaintextBytes = ChatProtocolConstants.MAX_UPLOAD_BYTES + 256L * 1024L,
                onProgress = onProgress
            )
        }
    }

    private fun sendEncrypted(env: ChatEnvelope) {
        val isMutable = isMutableOutboxType(env.type)
        if (isMutable && isTransferBuffering()) {
            synchronized(outboxLock) { enqueueOutboxLocked(env) }
            return
        }
        if (isMutable && !closed.get()) {
            synchronized(outboxLock) { trackInFlightLocked(env) }
        }
        sendEncryptedRaw(env)
    }

    private fun sendEncryptedRaw(env: ChatEnvelope) {
        val key = sessionKey ?: return
        val out = output ?: return
        if (closed.get() || !isConnectedFlag) {
            if (isMutableOutboxType(env.type) && isTransferBuffering()) {
                synchronized(outboxLock) { enqueueOutboxLocked(env) }
            }
            return
        }
        try {
            val blob = WatchPartyChatCrypto.encryptText(key, gson.toJson(env))
            val wire = gson.toJson(ChatEnvelope(type = env.type, iv = blob.ivBase64, ciphertext = blob.ciphertextBase64))
            synchronized(writeLock) {
                ChatServerEngine.writeWsTextFrame(out, wire, masked = true)
            }
        } catch (_: Exception) {
            if (isMutableOutboxType(env.type) && isTransferBuffering()) {
                synchronized(outboxLock) { enqueueOutboxLocked(env) }
            } else {
                try { socket?.close() } catch (_: Exception) {}
            }
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        isConnectedFlag = false
        isTransferPreparing = false
        cutoverInProgress = false
        releaseUploadGate()
        synchronized(outboxLock) {
            outbox.clear()
            inFlightMutableFrames.clear()
        }
        // Wipe ephemeral Layer-2 room content key & transport keys from RAM immediately on chat close.
        WatchPartyChatCrypto.zeroize(roomKey)
        WatchPartyChatCrypto.zeroize(sessionKey)
        WatchPartyChatCrypto.zeroize(mediaKey)
        sessionKey = null
        mediaKey = null
        try { pingScheduler.shutdownNow() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        try { executor.shutdownNow() } catch (_: Exception) {}
    }

    private fun readHttpHeaderBlock(input: InputStream): String? {
        val out = ByteArrayOutputStream(512)
        var matched = 0
        while (out.size() < 16 * 1024) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            matched = when {
                matched == 0 && b == '\r'.code -> 1
                matched == 1 && b == '\n'.code -> 2
                matched == 2 && b == '\r'.code -> 3
                matched == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) break
        }
        return out.toString(StandardCharsets.US_ASCII)
    }

    companion object {
        const val UNDECRYPTABLE_MARKER = "[Unable to decrypt — room key mismatch or tampered AAD]"
        const val MAX_OUTBOX_SIZE = 128
    }
}
