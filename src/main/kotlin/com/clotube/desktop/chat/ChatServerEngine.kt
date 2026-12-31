package com.clotube.desktop.chat

import com.google.gson.Gson
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure JDK 21 + Gson headless single-port HTTP + RFC 6455 WebSocket Chat Server engine.
 *
 * Used identically by:
 * 1) `ChatServerMain` running inside a dedicated `-Xmx<customMB>m` child JVM process
 * 2) `ChatServerLauncher` in-process fallback when no standalone `javaw.exe`/`java.exe` exists
 *
 * Zero dependencies on Compose, AWT UI, `LanShareServer`, `LocalStreamServer`, or
 * `WatchPartySyncController`.
 */
class ChatServerEngine(
    val config: ChatServerStartConfig,
    private val mode: String = "child-jvm",
    private val onEvent: (ChatControlEvent) -> Unit
) {
    private val gson = Gson()
    private val running = AtomicBoolean(false)
    private val stopping = AtomicBoolean(false)
    private val acceptExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "Clotube-ChatSrv-Worker").apply { isDaemon = true }
    }
    private val heartbeatScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "Clotube-ChatSrv-HB").apply { isDaemon = true }
    }

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var boundPort: Int = 0
    @Volatile private var keepHistoryOnExit: Boolean = config.keepHistoryOnExit
    @Volatile private var keepMediaOnExit: Boolean = config.keepMediaOnExit

    private val sessionId = "sess_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
    private val tempRootDir = File(config.tempRootDir.ifBlank { defaultTempRoot() })
    private val historyRootDir = File(config.historyRootDir.ifBlank { defaultHistoryRoot() })
    private val sessionDir = File(tempRootDir, sessionId).apply { mkdirs() }
    private val roomArchiveId: String

    val spillStore: ChatHistorySpillStore
    val mediaStore: ChatMediaStore
    val security: WatchPartyChatSecurity

    private val peersById = ConcurrentHashMap<String, ConnectedPeer>()
    private val approvedReconnectKeys = ConcurrentHashMap<String, ApprovedIdentity>()
    private val pendingKnocks = ConcurrentHashMap<String, PendingKnock>()
    private val peerIdSeq = java.util.concurrent.atomic.AtomicLong(0L)

    init {
        ChatMediaStore.sweepOrphanTempDirs(tempRootDir.takeIf { it != sessionDir } ?: tempRootDir)
        sessionDir.mkdirs()

        val resumedId = config.resumeRoomArchiveId?.trim()?.takeIf { it.isNotEmpty() }
        roomArchiveId = if (resumedId != null && ChatHistorySpillStore.copySavedArchiveIntoSession(historyRootDir, resumedId, sessionDir)) {
            ChatHistorySpillStore.safeArchiveId(resumedId)
        } else {
            ChatHistorySpillStore.generateArchiveId()
        }

        val clampedHeapMb = ChatProtocolConstants.clampHeapCapMb(config.heapCapMb)
        spillStore = ChatHistorySpillStore(
            roomArchiveId = roomArchiveId,
            roomTitle = ChatProtocolConstants.sanitizeRoomTitle(config.roomTitle),
            sessionRootDir = sessionDir,
            historyRootDir = historyRootDir,
            heapCapMb = clampedHeapMb
        )
        mediaStore = ChatMediaStore(
            mediaDir = File(sessionDir, "media"),
            quotaMb = ChatProtocolConstants.clampMediaQuotaMb(config.mediaQuotaMb)
        )
        security = WatchPartyChatSecurity(
            bindAddress = config.bindAddress,
            initialSessionToken = config.sessionToken,
            initialPin = config.pin,
            initialRequireApproval = config.requireApproval,
            onAlert = { alert ->
                onEvent(ChatControlEvent(event = "SECURITY_ALERT", securityAlert = alert))
            }
        )
    }

    val inviteUrl: String
        get() = ChatProtocolConstants.buildInviteUrl(
            hostIp = config.bindAddress,
            port = boundPort,
            token = security.sessionToken,
            requirePin = security.hasPin
        )

    fun start(): Int {
        if (!running.compareAndSet(false, true)) return boundPort
        val bindAddr = InetAddress.getByName(config.bindAddress.trim().ifEmpty { "127.0.0.1" })
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(bindAddr, config.port.coerceIn(0, 65535)), 32)
        serverSocket = ss
        boundPort = ss.localPort

        // Record a clean room start event (not persisted as a user chat bubble).
        onEvent(
            ChatControlEvent(
                event = "READY",
                bindAddress = config.bindAddress,
                port = boundPort,
                inviteUrl = inviteUrl,
                roomArchiveId = roomArchiveId,
                heapStats = currentHeapStats(),
                participants = participantsSnapshot(),
                pendingKnocks = knocksSnapshot()
            )
        )

        acceptExecutor.execute {
            while (running.get() && !stopping.get()) {
                val client = try {
                    ss.accept()
                } catch (_: Exception) {
                    break
                }
                acceptExecutor.execute {
                    handleIncomingSocket(client)
                }
            }
        }

        heartbeatScheduler.scheduleAtFixedRate({
            if (!running.get() || stopping.get()) return@scheduleAtFixedRate
            try {
                // Prune stale knocks older than 2 minutes.
                val now = System.currentTimeMillis()
                var knocksChanged = false
                pendingKnocks.entries.removeIf { (_, knock) ->
                    val expired = now - knock.requestedAtMs > 120_000L
                    if (expired) {
                        knocksChanged = true
                        try { knock.closeWithError("APPROVAL_TIMEOUT", "Join request timed out") } catch (_: Exception) {}
                    }
                    expired
                }
                if (knocksChanged) emitKnocksUpdate()

                onEvent(
                    ChatControlEvent(
                        event = "STATUS",
                        heapStats = currentHeapStats(),
                        participants = participantsSnapshot(),
                        pendingKnocks = knocksSnapshot()
                    )
                )
            } catch (_: Throwable) {}
        }, 3L, 3L, TimeUnit.SECONDS)

        return boundPort
    }

    fun handleControlCommand(cmd: ChatControlCommand) {
        when (cmd.cmd.uppercase()) {
            "STATUS" -> {
                onEvent(
                    ChatControlEvent(
                        event = "STATUS",
                        heapStats = currentHeapStats(),
                        participants = participantsSnapshot(),
                        pendingKnocks = knocksSnapshot()
                    )
                )
            }
            "SET_PIN" -> {
                security.updatePin(cmd.pin.orEmpty())
                onEvent(
                    ChatControlEvent(
                        event = "STATUS",
                        inviteUrl = inviteUrl,
                        heapStats = currentHeapStats(),
                        participants = participantsSnapshot(),
                        pendingKnocks = knocksSnapshot()
                    )
                )
            }
            "SET_REQUIRE_APPROVAL" -> {
                val req = cmd.requireApproval ?: true
                security.requireApproval = req
                security.emitAlert("INFO", config.bindAddress, "Host", if (req) "Knock-to-Join enabled" else "Auto-approve enabled")
            }
            "SET_KEEP_HISTORY" -> {
                cmd.keepHistoryOnExit?.let { keepHistoryOnExit = it }
                cmd.keepMediaOnExit?.let { keepMediaOnExit = it }
            }
            "SET_MEDIA_QUOTA" -> {
                cmd.mediaQuotaMb?.let {
                    mediaStore.quotaMb = ChatProtocolConstants.clampMediaQuotaMb(it)
                }
                emitStatusUpdate()
            }
            "APPROVE" -> {
                val id = cmd.knockId ?: return
                val knock = pendingKnocks.remove(id) ?: return
                emitKnocksUpdate()
                knock.approve()
            }
            "REJECT" -> {
                val id = cmd.knockId ?: return
                val knock = pendingKnocks.remove(id) ?: return
                emitKnocksUpdate()
                security.emitAlert("INFO", knock.remoteIp, knock.displayName, "Host rejected join request")
                knock.closeWithError("REJECTED", "Chat Host declined your request")
            }
            "KICK" -> {
                val peerId = cmd.peerId ?: return
                val peer = peersById.remove(peerId) ?: return
                approvedReconnectKeys.remove(peer.reconnectKey)
                security.onPeerDisconnected(peerId)
                peer.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_KICKED, reason = cmd.reason ?: "Removed by Chat Host"))
                peer.close()
                broadcastParticipants()
                appendSystemMessage("${peer.displayName} was removed from chat")
                security.emitAlert("WARN", peer.remoteIp, peer.displayName, "Kicked by Host")
            }
            "MUTE" -> {
                val peerId = cmd.peerId ?: return
                val muted = cmd.muted ?: true
                security.setMuted(peerId, muted)
                peersById[peerId]?.isMuted = muted
                broadcastParticipants()
                val label = peersById[peerId]?.displayName ?: peerId
                security.emitAlert("INFO", peersById[peerId]?.remoteIp.orEmpty(), label, if (muted) "Muted by Host" else "Unmuted by Host")
            }
            "BAN_IP" -> {
                val ip = cmd.ip?.trim().orEmpty()
                if (ip.isNotEmpty()) {
                    security.banIp(ip, reason = cmd.reason ?: "Banned by Host")
                    peersById.values.filter { it.remoteIp == WatchPartyChatSecurity.normalizeIp(ip) }.forEach { p ->
                        peersById.remove(p.peerId)
                        approvedReconnectKeys.remove(p.reconnectKey)
                        security.onPeerDisconnected(p.peerId)
                        p.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_KICKED, reason = "IP banned by Chat Host"))
                        p.close()
                    }
                    broadcastParticipants()
                }
            }
            "UNBAN_IP" -> {
                cmd.ip?.let { security.unbanIp(it) }
            }
            "CLEAR_MEDIA" -> {
                mediaStore.clearAllMedia()
                security.emitAlert("INFO", config.bindAddress, "Host", "Cleared cached room media")
                emitStatusUpdate()
            }
            "SHUTDOWN" -> {
                shutdown(reason = cmd.reason ?: "chat_host_closed")
            }
        }
    }

    fun shutdown(reason: String = "chat_host_closed"): ChatSavedRoomMeta? {
        if (!stopping.compareAndSet(false, true)) return null
        running.set(false)

        var savedMeta: ChatSavedRoomMeta? = null
        try {
            // Notify all connected clients explicitly so Viewers distinguish Host close from a brief Wi-Fi drop.
            val endEnv = ChatEnvelope(type = TYPE_CHAT_SERVER_CLOSED, reason = reason)
            peersById.values.forEach { p ->
                try { p.sendEncrypted(endEnv) } catch (_: Exception) {}
            }
            if (peersById.isNotEmpty()) {
                // Brief flush window (~250 ms) so OS TCP buffers deliver CHAT_SERVER_CLOSED before socket close.
                try { Thread.sleep(250L) } catch (_: InterruptedException) {}
            }
            peersById.values.forEach { p ->
                try { p.close() } catch (_: Exception) {}
            }
            peersById.clear()
            pendingKnocks.values.forEach { k ->
                try { k.closeWithError("CHAT_SERVER_CLOSED", "The host closed the chat") } catch (_: Exception) {}
            }
            pendingKnocks.clear()
        } catch (_: Exception) {}

        try { serverSocket?.close() } catch (_: Exception) {}
        try { heartbeatScheduler.shutdownNow() } catch (_: Exception) {}
        try { acceptExecutor.shutdownNow() } catch (_: Exception) {}

        if (keepHistoryOnExit) {
            try {
                savedMeta = spillStore.persistArchiveToHistoryDir(
                    keepMedia = keepMediaOnExit,
                    mediaSourceDir = if (keepMediaOnExit) mediaStore.mediaDir else null
                )
            } catch (_: Exception) {}
        }

        // Always wipe ephemeral temp session folder on clean exit.
        try { sessionDir.deleteRecursively() } catch (_: Exception) {}

        onEvent(
            ChatControlEvent(
                event = "SHUTDOWN_COMPLETE",
                savedArchiveId = savedMeta?.roomArchiveId,
                savedMessageCount = savedMeta?.totalMessages
            )
        )
        return savedMeta
    }

    fun currentHeapStats(): ChatHeapStats = spillStore.heapStats(
        mediaDiskBytes = mediaStore.totalDiskBytes(),
        mediaQuotaMb = mediaStore.quotaMb,
        mode = mode
    )

    private fun participantsSnapshot(): List<ChatParticipant> {
        return peersById.values
            .sortedWith(compareByDescending<ConnectedPeer> { it.isHost }.thenBy { it.connectedAtMs })
            .map {
                ChatParticipant(
                    peerId = it.peerId,
                    accountUsername = it.accountUsername,
                    displayName = it.displayName,
                    isHost = it.isHost,
                    isMuted = it.isMuted,
                    remoteIp = it.remoteIp,
                    connectedAtMs = it.connectedAtMs
                )
            }
    }

    /**
     * Public peer roster sent strictly to non-host Viewers â€” strips account usernames, emails,
     * IP addresses, and join metadata so only public chat identity fields leave the server.
     */
    private fun publicParticipantsSnapshot(): List<ChatParticipant> {
        return peersById.values
            .sortedWith(compareByDescending<ConnectedPeer> { it.isHost }.thenBy { it.connectedAtMs })
            .map {
                ChatParticipant(
                    peerId = it.peerId,
                    accountUsername = "",
                    displayName = it.displayName,
                    isHost = it.isHost,
                    isMuted = it.isMuted,
                    remoteIp = "",
                    connectedAtMs = 0L
                )
            }
    }

    private fun knocksSnapshot(): List<ChatKnockRequest> {
        return pendingKnocks.values
            .sortedBy { it.requestedAtMs }
            .map {
                ChatKnockRequest(
                    knockId = it.knockId,
                    remoteIp = it.remoteIp,
                    accountUsername = it.accountUsername,
                    displayName = it.displayName,
                    requestedAtMs = it.requestedAtMs
                )
            }
    }

    private fun emitStatusUpdate() {
        onEvent(
            ChatControlEvent(
                event = "STATUS",
                heapStats = currentHeapStats(),
                participants = participantsSnapshot(),
                pendingKnocks = knocksSnapshot()
            )
        )
    }

    private fun emitKnocksUpdate() {
        onEvent(
            ChatControlEvent(
                event = "STATUS",
                heapStats = currentHeapStats(),
                participants = participantsSnapshot(),
                pendingKnocks = knocksSnapshot()
            )
        )
    }

    private fun handleIncomingSocket(socket: Socket) {
        val remoteIp = WatchPartyChatSecurity.normalizeIp(socket.inetAddress?.hostAddress.orEmpty())
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = ChatProtocolConstants.HANDSHAKE_TIMEOUT_MS.toInt()

            if (!security.isRemoteIpAllowed(remoteIp)) {
                security.emitAlert("BLOCK", remoteIp, "", "Rejected connection outside allowed network/subnet")
                sendSimpleHttpResponse(socket.getOutputStream(), 403, "Forbidden", "Outside allowed network")
                socket.close()
                return
            }

            val input = BufferedInputStream(socket.getInputStream(), 16 * 1024)
            val output = BufferedOutputStream(socket.getOutputStream(), 16 * 1024)

            val requestHead = readHttpHeaders(input) ?: run {
                socket.close()
                return
            }

            val path = requestHead.path.substringBefore('?')
            when {
                requestHead.method == "GET" && path == ChatProtocolConstants.WS_PATH -> {
                    handleWebSocketUpgrade(socket, input, output, requestHead, remoteIp)
                }
                requestHead.method == "POST" && path == ChatProtocolConstants.UPLOAD_PATH -> {
                    handleMediaUpload(socket, input, output, requestHead, remoteIp)
                }
                (requestHead.method == "GET" || requestHead.method == "HEAD") && path.startsWith(ChatProtocolConstants.MEDIA_PATH_PREFIX) -> {
                    val mediaId = path.removePrefix(ChatProtocolConstants.MEDIA_PATH_PREFIX)
                    handleMediaDownload(output, requestHead, path, mediaId, isThumb = false, headOnly = requestHead.method == "HEAD", remoteIp = remoteIp)
                    socket.close()
                }
                (requestHead.method == "GET" || requestHead.method == "HEAD") && path.startsWith(ChatProtocolConstants.THUMB_PATH_PREFIX) -> {
                    val mediaId = path.removePrefix(ChatProtocolConstants.THUMB_PATH_PREFIX)
                    handleMediaDownload(output, requestHead, path, mediaId, isThumb = true, headOnly = requestHead.method == "HEAD", remoteIp = remoteIp)
                    socket.close()
                }
                else -> {
                    sendSimpleHttpResponse(output, 404, "Not Found", "Unknown endpoint")
                    socket.close()
                }
            }
        } catch (_: SocketTimeoutException) {
            try { socket.close() } catch (_: Exception) {}
        } catch (_: Exception) {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun handleWebSocketUpgrade(
        socket: Socket,
        input: InputStream,
        output: OutputStream,
        head: HttpRequestHead,
        remoteIp: String
    ) {
        val wsKey = head.headers["sec-websocket-key"] ?: run {
            sendSimpleHttpResponse(output, 400, "Bad Request", "Missing Sec-WebSocket-Key")
            socket.close()
            return
        }
        if (!security.tryAcquireHandshakeSlot()) {
            security.emitAlert("WARN", remoteIp, "", "Rejected concurrent handshake flood")
            sendSimpleHttpResponse(output, 429, "Too Many Requests", "Handshake busy")
            socket.close()
            return
        }

        var slotHeld = true
        var peer: ConnectedPeer? = null
        try {
            val acceptKey = computeWsAcceptKey(wsKey)
            val response = buildString {
                append("HTTP/1.1 101 Switching Protocols\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Accept: $acceptKey\r\n\r\n")
            }
            output.write(response.toByteArray(StandardCharsets.US_ASCII))
            output.flush()

            // 1. Server sends HELLO with ephemeral X25519 public key.
            val serverKp = WatchPartyChatCrypto.generateX25519KeyPair()
            val hello = ChatEnvelope(
                type = ChatProtocolConstants.TYPE_HELLO,
                serverX25519Pub = WatchPartyChatCrypto.encodePublicKey(serverKp.public),
                requirePin = security.hasPin,
                requireApproval = security.requireApproval,
                roomId = roomArchiveId,
                roomTitle = spillStore.roomTitle,
                maxUploadBytes = ChatProtocolConstants.MAX_UPLOAD_BYTES,
                mediaQuotaBytes = mediaStore.quotaMb * 1024L * 1024L,
                heapCapMb = spillStore.heapCapMb
            )
            writeWsTextFrame(output, gson.toJson(hello))

            // 2. Receive AUTH frame containing client's ephemeral X25519 pub + AES-GCM encrypted credentials.
            val authRaw = readWsTextFrame(input, maxPayloadBytes = 32 * 1024) ?: run {
                socket.close()
                return
            }
            val authOuter = gson.fromJson(authRaw, ChatEnvelope::class.java)
            if (authOuter == null || authOuter.type != ChatProtocolConstants.TYPE_AUTH ||
                authOuter.clientX25519Pub.isNullOrBlank() ||
                authOuter.iv.isNullOrBlank() || authOuter.ciphertext.isNullOrBlank()
            ) {
                security.recordAuthFailure(remoteIp, "Malformed AUTH frame")
                socket.close()
                return
            }

            val clientPub = try {
                WatchPartyChatCrypto.decodeX25519PublicKey(authOuter.clientX25519Pub)
            } catch (_: Exception) {
                security.recordAuthFailure(remoteIp, "Invalid X25519 key")
                socket.close()
                return
            }
            val shared = WatchPartyChatCrypto.computeSharedSecret(serverKp.private, clientPub)
            val sessionKey = WatchPartyChatCrypto.deriveSessionKey(shared, security.sessionToken)

            val decryptedAuthJson = try {
                WatchPartyChatCrypto.decryptText(sessionKey, authOuter.iv, authOuter.ciphertext, aad = "clotube-chat-auth-v1")
            } catch (_: Exception) {
                security.recordAuthFailure(remoteIp, "Invalid invite token / decryption failure")
                writeWsTextFrame(output, gson.toJson(ChatEnvelope(type = ChatProtocolConstants.TYPE_AUTH_ERROR, code = "INVALID_TOKEN", error = "Invalid invite link or token")))
                socket.close()
                return
            }

            val inner = gson.fromJson(decryptedAuthJson, ChatEnvelope::class.java) ?: run {
                security.recordAuthFailure(remoteIp, "Corrupt AUTH payload")
                socket.close()
                return
            }
            if (!security.verifyToken(inner.token)) {
                security.recordAuthFailure(remoteIp, "Token mismatch")
                writeWsTextFrame(output, gson.toJson(ChatEnvelope(type = ChatProtocolConstants.TYPE_AUTH_ERROR, code = "INVALID_TOKEN", error = "Invalid invite link or token")))
                socket.close()
                return
            }
            if (!security.verifyPin(inner.pin)) {
                security.recordAuthFailure(remoteIp, "Wrong PIN")
                sendEncryptedFrame(output, sessionKey, ChatEnvelope(type = ChatProtocolConstants.TYPE_AUTH_ERROR, code = "INVALID_PIN", error = "Incorrect Room PIN"))
                socket.close()
                return
            }

            security.clearAuthFailures(remoteIp)
            val accountUser = ChatProtocolConstants.sanitizeAccountUsername(inner.accountUsername.orEmpty(), fallback = "Viewer")
            val displayName = ChatProtocolConstants.resolveDisplayName(inner.displayName.orEmpty(), accountUser, fallback = accountUser)
            val isLocalHostIp = socket.inetAddress?.isLoopbackAddress == true ||
                remoteIp == WatchPartyChatSecurity.normalizeIp(config.bindAddress)
            val validBootstrap = config.hostBootstrapSecret.isNotBlank() &&
                WatchPartyChatCrypto.constantTimeEquals(inner.reconnectKey.orEmpty(), config.hostBootstrapSecret)
            val isLocalHostIdentity = isLocalHostIp && validBootstrap &&
                accountUser.equals(ChatProtocolConstants.sanitizeAccountUsername(config.hostAccountUsername, fallback = "Host"), ignoreCase = true)

            val previousApproved = inner.reconnectKey?.let { approvedReconnectKeys[it] }
            val needsKnock = security.requireApproval && !isLocalHostIdentity && previousApproved == null

            security.releaseHandshakeSlot()
            slotHeld = false
            socket.soTimeout = 0 // Long-lived WS connection

            if (needsKnock) {
                val knockId = "k_${UUID.randomUUID().toString().take(8)}"
                val decisionLatch = java.util.concurrent.CountDownLatch(1)
                val approvedFlag = AtomicBoolean(false)
                val knock = PendingKnock(
                    knockId = knockId,
                    remoteIp = remoteIp,
                    accountUsername = accountUser,
                    displayName = displayName,
                    requestedAtMs = System.currentTimeMillis(),
                    approveFn = {
                        approvedFlag.set(true)
                        decisionLatch.countDown()
                    },
                    rejectFn = { code, msg ->
                        try {
                            sendEncryptedFrame(output, sessionKey, ChatEnvelope(type = ChatProtocolConstants.TYPE_AUTH_ERROR, code = code, error = msg))
                        } catch (_: Exception) {}
                        try { socket.close() } catch (_: Exception) {}
                        decisionLatch.countDown()
                    }
                )
                pendingKnocks[knockId] = knock
                sendEncryptedFrame(output, sessionKey, ChatEnvelope(type = ChatProtocolConstants.TYPE_AUTH_PENDING, knockId = knockId))
                security.emitAlert("INFO", remoteIp, displayName, "Knocking to join (account: $accountUser)")
                emitKnocksUpdate()

                decisionLatch.await(125L, TimeUnit.SECONDS)
                if (!approvedFlag.get() || socket.isClosed) {
                    pendingKnocks.remove(knockId)
                    try { socket.close() } catch (_: Exception) {}
                    return
                }
            }

            // Authenticated & approved -> register peer and stamp authoritative identity.
            val peerId = previousApproved?.peerId ?: "p_${peerIdSeq.incrementAndGet()}"
            val reconnectKey = previousApproved?.reconnectKey ?: WatchPartyChatCrypto.generateRandomToken(24)
            val effectiveAccount = previousApproved?.accountUsername ?: accountUser
            val effectiveIsHost = isLocalHostIdentity || (previousApproved?.isHost == true)
            approvedReconnectKeys[reconnectKey] = ApprovedIdentity(peerId, reconnectKey, effectiveAccount, effectiveIsHost)

            val mediaKey = WatchPartyChatCrypto.deriveMediaKey(sessionKey, peerId)
            val connectedPeer = ConnectedPeer(
                peerId = peerId,
                reconnectKey = reconnectKey,
                accountUsername = effectiveAccount,
                displayName = displayName,
                isHost = effectiveIsHost,
                isMuted = security.isMuted(peerId),
                remoteIp = remoteIp,
                connectedAtMs = System.currentTimeMillis(),
                socket = socket,
                output = output,
                sessionKey = sessionKey,
                mediaKey = mediaKey,
                gson = gson
            )
            peer = connectedPeer
            // Replace any stale socket for same peerId cleanly.
            peersById.put(peerId, connectedPeer)?.let { old ->
                try { old.close() } catch (_: Exception) {}
            }

            val (tailMessages, hasMore) = spillStore.recentMaterializedMessages(ChatProtocolConstants.INITIAL_TAIL_SIZE)
            connectedPeer.sendEncrypted(
                ChatEnvelope(
                    type = ChatProtocolConstants.TYPE_AUTH_OK,
                    peerId = peerId,
                    reconnectKey = reconnectKey,
                    accountUsername = effectiveAccount,
                    displayName = displayName,
                    isHost = effectiveIsHost,
                    roomId = roomArchiveId,
                    roomTitle = spillStore.roomTitle,
                    messages = tailMessages,
                    hasMore = hasMore,
                    oldestSeq = tailMessages.minOfOrNull { it.msgSeq } ?: 0L,
                    lastSeq = spillStore.currentLastSeq(),
                    pinnedMsgIds = spillStore.currentPinnedIds(),
                    participants = if (effectiveIsHost) participantsSnapshot() else publicParticipantsSnapshot(),
                    maxUploadBytes = ChatProtocolConstants.MAX_UPLOAD_BYTES,
                    mediaQuotaBytes = mediaStore.quotaMb * 1024L * 1024L,
                    heapCapMb = spillStore.heapCapMb
                )
            )
            broadcastParticipants()
            if (previousApproved == null && !effectiveIsHost) {
                appendSystemMessage("$displayName joined the chat")
            }

            // Main encrypted message loop.
            while (running.get() && !stopping.get() && !socket.isClosed) {
                val frame = readWsTextFrame(input, maxPayloadBytes = 256 * 1024) ?: break
                val outer = try {
                    gson.fromJson(frame, ChatEnvelope::class.java)
                } catch (_: Exception) {
                    continue
                } ?: continue
                if (outer.iv.isNullOrBlank() || outer.ciphertext.isNullOrBlank()) continue
                val plaintext = try {
                    WatchPartyChatCrypto.decryptText(sessionKey, outer.iv, outer.ciphertext)
                } catch (_: Exception) {
                    security.emitAlert("WARN", remoteIp, connectedPeer.displayName, "Dropped corrupted/tampered WS frame")
                    continue
                }
                val env = try {
                    gson.fromJson(plaintext, ChatEnvelope::class.java)
                } catch (_: Exception) {
                    continue
                } ?: continue
                handlePeerMessage(connectedPeer, env)
            }
        } catch (_: Exception) {
        } finally {
            if (slotHeld) security.releaseHandshakeSlot()
            if (peer != null) {
                val removed = peersById.remove(peer.peerId, peer)
                security.onPeerDisconnected(peer.peerId)
                try { peer.close() } catch (_: Exception) {}
                if (removed) {
                    broadcastParticipants()
                    if (!stopping.get() && !peer.isHost) {
                        appendSystemMessage("${peer.displayName} left the chat")
                    }
                }
            } else {
                try { socket.close() } catch (_: Exception) {}
            }
        }
    }

    private fun handlePeerMessage(peer: ConnectedPeer, env: ChatEnvelope) {
        when (env.type) {
            ChatProtocolConstants.TYPE_PING -> {
                peer.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_PONG, timestampMs = env.timestampMs ?: System.currentTimeMillis()))
            }
            ChatProtocolConstants.TYPE_TYPING -> {
                if (!security.allowTyping(peer.peerId) || peer.isMuted) return
                val payload = ChatEnvelope(
                    type = ChatProtocolConstants.TYPE_TYPING,
                    peerId = peer.peerId,
                    displayName = peer.displayName,
                    isTyping = env.isTyping == true
                )
                broadcastToAll(payload, excludePeerId = peer.peerId)
            }
            ChatProtocolConstants.TYPE_MSG_SEND -> {
                if (!security.allowMessage(peer.peerId)) {
                    val reason = if (peer.isMuted) "You are muted by the Chat Host" else "Sending too fast â€” slow down"
                    peer.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_ERROR, reqId = env.reqId, error = reason))
                    return
                }
                // Blind relay: server requires opaque client-side Layer-2 E2EE payload and NEVER stores plaintext.
                if ((env.e2eeVersion ?: 0) < 2 || env.e2eeIv.isNullOrBlank() || env.e2eePayload.isNullOrBlank()) {
                    peer.sendEncrypted(
                        ChatEnvelope(
                            type = ChatProtocolConstants.TYPE_ERROR,
                            reqId = env.reqId,
                            code = "E2EE_REQUIRED",
                            error = "Message must be encrypted client-side (Layer-2 E2EE required)"
                        )
                    )
                    return
                }
                if (env.e2eePayload.length > ChatProtocolConstants.MAX_E2EE_CIPHERTEXT_B64_CHARS) {
                    peer.sendEncrypted(
                        ChatEnvelope(
                            type = ChatProtocolConstants.TYPE_ERROR,
                            reqId = env.reqId,
                            code = "PAYLOAD_TOO_LARGE",
                            error = "Message payload exceeds maximum size"
                        )
                    )
                    return
                }
                val rawAttachments = when {
                    !env.attachments.isNullOrEmpty() -> env.attachments.take(ChatProtocolConstants.MAX_IMAGES_PER_MESSAGE)
                    env.attachment != null -> listOf(env.attachment)
                    else -> emptyList()
                }
                val opaqueAttachments = rawAttachments.mapNotNull { sanitizeClientAttachmentRef(it) }
                val primaryOpaque = opaqueAttachments.firstOrNull()
                val safeMsgId = env.targetMsgId?.takeIf { it.length in 8..64 && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }
                    ?: UUID.randomUUID().toString()
                val now = System.currentTimeMillis()
                // Atomically assign msgSeq, store opaque ciphertext (spilling at 70%), and enqueue broadcast.
                spillStore.appendRecord(
                    builder = { seq ->
                        ChatMessageRecord(
                            recordType = ChatProtocolConstants.RECORD_MESSAGE,
                            msgSeq = seq,
                            msgId = safeMsgId,
                            senderPeerId = peer.peerId,
                            senderAccountUsername = peer.accountUsername, // routing metadata for sender-only hard delete
                            senderDisplayName = "",                       // encrypted inside e2eePayload
                            sentAtMs = now,
                            text = "",                                    // encrypted inside e2eePayload
                            attachment = primaryOpaque,
                            attachments = opaqueAttachments,
                            e2eeVersion = 2,
                            e2eeIv = env.e2eeIv,
                            e2eePayload = env.e2eePayload,
                            e2eeAad = env.e2eeAad
                        )
                    },
                    onCommitted = { committed ->
                        broadcastToAll(ChatEnvelope(type = ChatProtocolConstants.TYPE_MSG_BROADCAST, message = committed))
                    }
                )
            }
            ChatProtocolConstants.TYPE_MSG_EDIT -> {
                val targetId = env.targetMsgId?.takeIf { it.isNotBlank() } ?: return
                if (!security.allowMessage(peer.peerId)) {
                    val reason = if (peer.isMuted) "You are muted by the Chat Host" else "Editing too fast â€” slow down"
                    peer.sendEncrypted(
                        ChatEnvelope(
                            type = ChatProtocolConstants.TYPE_ERROR,
                            reqId = env.reqId,
                            code = "RATE_LIMITED",
                            error = reason
                        )
                    )
                    return
                }
                if ((env.e2eeVersion ?: 0) < 2 || env.e2eeIv.isNullOrBlank() || env.e2eePayload.isNullOrBlank()) {
                    peer.sendEncrypted(
                        ChatEnvelope(
                            type = ChatProtocolConstants.TYPE_ERROR,
                            reqId = env.reqId,
                            code = "E2EE_REQUIRED",
                            error = "Edit must be encrypted client-side (Layer-2 E2EE required)"
                        )
                    )
                    return
                }
                if (env.e2eePayload.length > ChatProtocolConstants.MAX_E2EE_CIPHERTEXT_B64_CHARS) {
                    peer.sendEncrypted(
                        ChatEnvelope(
                            type = ChatProtocolConstants.TYPE_ERROR,
                            reqId = env.reqId,
                            code = "PAYLOAD_TOO_LARGE",
                            error = "Edited message payload exceeds maximum size"
                        )
                    )
                    return
                }
                val result = spillStore.commitEditAtomic(
                    targetMsgId = targetId,
                    requestingPeerId = peer.peerId,
                    requestingAccountUsername = peer.accountUsername,
                    requestedEditRevision = env.editRevision,
                    e2eeVersion = 2,
                    e2eeIv = env.e2eeIv,
                    e2eePayload = env.e2eePayload,
                    e2eeAad = env.e2eeAad,
                    serverTimestampMs = System.currentTimeMillis(),
                    onCommitted = { rec ->
                        broadcastToAll(ChatEnvelope(type = ChatProtocolConstants.TYPE_MSG_EDITED, message = rec))
                    }
                )
                when (result) {
                    is ChatHistorySpillStore.EditCommitResult.Committed -> Unit
                    ChatHistorySpillStore.EditCommitResult.NotFoundOrDeleted -> {
                        peer.sendEncrypted(
                            ChatEnvelope(
                                type = ChatProtocolConstants.TYPE_ERROR,
                                reqId = env.reqId,
                                code = "NOT_FOUND_OR_DELETED",
                                error = "Message no longer exists"
                            )
                        )
                    }
                    ChatHistorySpillStore.EditCommitResult.SystemMessage -> {
                        peer.sendEncrypted(
                            ChatEnvelope(
                                type = ChatProtocolConstants.TYPE_ERROR,
                                reqId = env.reqId,
                                code = "CANNOT_EDIT_SYSTEM_MESSAGE",
                                error = "System messages cannot be edited"
                            )
                        )
                    }
                    ChatHistorySpillStore.EditCommitResult.ForbiddenNotSender -> {
                        // Strict sender-only enforcement: even the Chat Host is rejected.
                        peer.sendEncrypted(
                            ChatEnvelope(
                                type = ChatProtocolConstants.TYPE_ERROR,
                                reqId = env.reqId,
                                code = "FORBIDDEN_NOT_SENDER",
                                error = "You can only edit your own messages"
                            )
                        )
                    }
                    is ChatHistorySpillStore.EditCommitResult.RevisionConflict -> {
                        peer.sendEncrypted(
                            ChatEnvelope(
                                type = ChatProtocolConstants.TYPE_ERROR,
                                reqId = env.reqId,
                                code = "EDIT_REVISION_CONFLICT",
                                lastSeq = result.currentRevision.toLong(),
                                error = "Message was already edited; refresh and try again"
                            )
                        )
                    }
                }
            }
            ChatProtocolConstants.TYPE_MSG_DELETE -> {
                val targetId = env.targetMsgId?.takeIf { it.isNotBlank() } ?: return
                val target = spillStore.findMaterializedMessage(targetId) ?: return
                val isSameSender = target.senderPeerId == peer.peerId ||
                    (target.senderAccountUsername.isNotBlank() &&
                        target.senderAccountUsername.equals(peer.accountUsername, ignoreCase = true))
                if (!isSameSender) {
                    peer.sendEncrypted(
                        ChatEnvelope(
                            type = ChatProtocolConstants.TYPE_ERROR,
                            reqId = env.reqId,
                            code = "FORBIDDEN_NOT_SENDER",
                            error = "You can only delete your own messages"
                        )
                    )
                    return
                }
                val archiveMediaDir = File(historyRootDir, "${ChatHistorySpillStore.safeArchiveId(roomArchiveId)}/media")
                spillStore.hardDeleteMessage(targetId) { deleted ->
                    if (deleted.mediaIds.isNotEmpty()) {
                        mediaStore.purgeMediaIds(deleted.mediaIds, archiveMediaDir = archiveMediaDir)
                    }
                    // Broadcast minimal zero-trace event (msgSeq + msgId + pinnedMsgIds ONLY).
                    broadcastToAll(
                        ChatEnvelope(
                            type = TYPE_MSG_HARD_DELETED,
                            targetMsgId = deleted.msgId,
                            lastSeq = deleted.msgSeq,
                            pinnedMsgIds = deleted.pinnedMsgIds
                        )
                    )
                }
            }
            ChatProtocolConstants.TYPE_REACTION_TOGGLE -> {
                val targetId = env.targetMsgId?.takeIf { it.isNotBlank() } ?: return
                val emoji = env.emoji?.trim()?.take(16)?.takeIf { it.isNotEmpty() } ?: return
                val target = spillStore.findMaterializedMessage(targetId) ?: return
                val alreadyReacted = target.reactions[emoji]?.contains(peer.peerId) == true
                val added = !alreadyReacted
                val now = System.currentTimeMillis()
                spillStore.appendRecord(
                    builder = { seq ->
                        ChatMessageRecord(
                            recordType = ChatProtocolConstants.RECORD_REACTION,
                            msgSeq = seq,
                            msgId = UUID.randomUUID().toString(),
                            senderPeerId = peer.peerId,
                            senderAccountUsername = peer.accountUsername,
                            senderDisplayName = peer.displayName,
                            sentAtMs = now,
                            targetMsgId = targetId,
                            reactionEmoji = emoji,
                            reactionAdded = added,
                            reactionPeerId = peer.peerId
                        )
                    },
                    onCommitted = { rec ->
                        broadcastToAll(ChatEnvelope(type = ChatProtocolConstants.TYPE_REACTION_TOGGLE, message = rec))
                    }
                )
            }
            ChatProtocolConstants.TYPE_PIN_TOGGLE -> {
                if (!peer.isHost) {
                    peer.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_ERROR, error = "Only Chat Host can pin messages"))
                    return
                }
                val targetId = env.targetMsgId?.takeIf { it.isNotBlank() } ?: return
                val shouldPin = !spillStore.currentPinnedIds().contains(targetId)
                val now = System.currentTimeMillis()
                spillStore.appendRecord(
                    builder = { seq ->
                        ChatMessageRecord(
                            recordType = ChatProtocolConstants.RECORD_PIN,
                            msgSeq = seq,
                            msgId = UUID.randomUUID().toString(),
                            senderPeerId = peer.peerId,
                            senderAccountUsername = peer.accountUsername,
                            senderDisplayName = peer.displayName,
                            sentAtMs = now,
                            targetMsgId = targetId,
                            pinned = shouldPin
                        )
                    },
                    onCommitted = { rec ->
                        broadcastToAll(
                            ChatEnvelope(
                                type = ChatProtocolConstants.TYPE_PIN_TOGGLE,
                                message = rec,
                                pinnedMsgIds = spillStore.currentPinnedIds()
                            )
                        )
                    }
                )
            }
            ChatProtocolConstants.TYPE_HISTORY_PAGE_REQUEST -> {
                val page = spillStore.queryHistoryPage(
                    beforeSeq = env.beforeSeq,
                    limit = env.limit ?: ChatProtocolConstants.DEFAULT_HISTORY_PAGE_SIZE,
                    filterSenderAccount = env.filterSenderAccount,
                    beforeTimestampMs = env.beforeTimestampMs
                )
                peer.sendEncrypted(
                    ChatEnvelope(
                        type = ChatProtocolConstants.TYPE_HISTORY_PAGE_RESPONSE,
                        reqId = env.reqId,
                        messages = page.messages,
                        hasMore = page.hasMore,
                        oldestSeq = page.oldestSeq,
                        lastSeq = page.lastSeq
                    )
                )
            }
        }
    }

    private fun handleMediaUpload(
        socket: Socket,
        input: InputStream,
        output: OutputStream,
        head: HttpRequestHead,
        remoteIp: String
    ) {
        val peer = authenticateMediaRequest(head, ChatProtocolConstants.UPLOAD_PATH) ?: run {
            security.recordAuthFailure(remoteIp, "Unauthorized media upload")
            sendSimpleHttpResponse(output, 401, "Unauthorized", "Invalid media credentials")
            socket.close()
            return
        }
        if (peer.isMuted) {
            sendSimpleHttpResponse(output, 403, "Forbidden", "Muted")
            socket.close()
            return
        }
        if (!security.tryBeginUpload(peer.peerId)) {
            sendSimpleHttpResponse(output, 429, "Too Many Requests", "One upload at a time")
            socket.close()
            return
        }

        try {
            socket.soTimeout = 30_000
            val isOpaqueE2ee = head.headers["x-chat-opaque-blob"] == "1"
            val attachment = if (isOpaqueE2ee) {
                val blobKind = head.headers["x-chat-blob-kind"].orEmpty().lowercase()
                val existingMediaId = head.headers["x-chat-media-id"]
                mediaStore.storeEncryptedBlob(
                    decryptedTransportSource = input,
                    decryptTransportStreamFn = { src, dst, maxBytes ->
                        WatchPartyChatCrypto.decryptStream(src, dst, peer.mediaKey, maxPlaintextBytes = maxBytes)
                    },
                    existingMediaId = existingMediaId,
                    isThumbnail = (blobKind == "thumb")
                )
            } else {
                val rawName = head.headers["x-chat-filename"]
                    ?.let { try { String(Base64.getUrlDecoder().decode(it), StandardCharsets.UTF_8) } catch (_: Exception) { it } }
                    .orEmpty()
                mediaStore.storeUpload(
                    originalFileName = rawName,
                    decryptedSource = input,
                    decryptStreamFn = { src, dst, maxBytes ->
                        WatchPartyChatCrypto.decryptStream(src, dst, peer.mediaKey, maxPlaintextBytes = maxBytes)
                    }
                )
            }
            val json = gson.toJson(attachment)
            val enc = WatchPartyChatCrypto.encryptText(peer.mediaKey, json, aad = "clotube-chat-upload-resp")
            val body = gson.toJson(enc).toByteArray(StandardCharsets.UTF_8)
            output.write(
                (
                    "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/json\r\n" +
                        "Content-Length: ${body.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    ).toByteArray(StandardCharsets.US_ASCII)
            )
            output.write(body)
            output.flush()
            emitStatusUpdate()
        } catch (e: WatchPartyChatCrypto.UploadTooLargeException) {
            security.emitAlert("WARN", remoteIp, peer.displayName, "Rejected upload > 10 MB")
            sendSimpleHttpResponse(
                output,
                413,
                "Payload Too Large",
                "${ChatMediaStore.VIDEO_TOO_LARGE_ERROR} Oversized images are auto-compressed client-side."
            )
        } catch (e: ChatMediaStore.UnsupportedMediaTypeException) {
            security.emitAlert("WARN", remoteIp, peer.displayName, "Rejected unsupported/spoofed upload: ${e.message}")
            sendSimpleHttpResponse(output, 415, "Unsupported Media Type", e.message ?: "Unsupported format")
        } catch (e: Exception) {
            sendSimpleHttpResponse(output, 400, "Bad Request", e.message ?: "Upload failed")
        } finally {
            security.endUpload(peer.peerId)
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun handleMediaDownload(
        output: OutputStream,
        head: HttpRequestHead,
        path: String,
        mediaId: String,
        isThumb: Boolean,
        headOnly: Boolean,
        remoteIp: String
    ) {
        val peer = authenticateMediaRequest(head, path) ?: run {
            security.recordAuthFailure(remoteIp, "Unauthorized media fetch")
            sendSimpleHttpResponse(output, 401, "Unauthorized", "Invalid media credentials")
            return
        }
        val entry = mediaStore.getEntry(mediaId) ?: run {
            sendSimpleHttpResponse(output, 404, "Not Found", "Media expired or missing")
            return
        }
        val file = if (isThumb) entry.thumbFile ?: run {
            sendSimpleHttpResponse(output, 404, "Not Found", "No thumbnail")
            return
        } else entry.file
        if (!file.exists()) {
            sendSimpleHttpResponse(output, 404, "Not Found", "Media expired")
            return
        }

        val totalSize = file.length()
        val rangeHeader = head.headers["range"]
        val (start, endInclusive, isPartial) = parseSingleRange(rangeHeader, totalSize) ?: run {
            output.write(
                (
                    "HTTP/1.1 416 Range Not Satisfiable\r\n" +
                        "Content-Range: bytes */$totalSize\r\n" +
                        "Connection: close\r\n\r\n"
                    ).toByteArray(StandardCharsets.US_ASCII)
            )
            output.flush()
            return
        }

        val plainLen = (endInclusive - start + 1L).coerceAtLeast(0L)
        val statusLine = if (isPartial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n"
        val headers = buildString {
            append(statusLine)
            append("Content-Type: application/octet-stream\r\n")
            append("X-Chat-Mime: ${if (isThumb) "image/jpeg" else entry.mimeType}\r\n")
            append("X-Chat-Plaintext-Length: $plainLen\r\n")
            append("X-Chat-Total-Length: $totalSize\r\n")
            append("Accept-Ranges: bytes\r\n")
            if (isPartial) {
                append("Content-Range: bytes $start-$endInclusive/$totalSize\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.US_ASCII))
        output.flush()
        if (headOnly) return

        FileInputStream(file).use { fis ->
            if (start > 0L) {
                var skipped = 0L
                while (skipped < start) {
                    val s = fis.skip(start - skipped)
                    if (s <= 0L) break
                    skipped += s
                }
            }
            val bounded = BoundedInputStream(fis, plainLen)
            WatchPartyChatCrypto.encryptStream(bounded, output, peer.mediaKey)
        }
    }

    private fun authenticateMediaRequest(head: HttpRequestHead, path: String): ConnectedPeer? {
        val peerId = head.headers["x-chat-peer"] ?: return null
        val ts = head.headers["x-chat-ts"]?.toLongOrNull() ?: return null
        val sig = head.headers["x-chat-media-auth"] ?: return null
        val peer = peersById[peerId] ?: return null
        return if (WatchPartyChatCrypto.verifyMediaRequest(peer.mediaKey, head.method, path, ts, sig)) {
            peer
        } else {
            null
        }
    }

    private fun sanitizeClientAttachmentRef(raw: ChatAttachment): ChatAttachment? {
        val entry = mediaStore.getEntry(raw.mediaId) ?: return null
        if (entry.kind == "encrypted") {
            // Blind server stores ONLY opaque mediaId + encrypted size + thumb flag (no filename, mimeType, or key).
            return ChatAttachment(
                mediaId = entry.mediaId,
                fileName = "",
                mimeType = "application/octet-stream",
                kind = "encrypted",
                sizeBytes = entry.sizeBytes,
                hasThumb = entry.thumbFile?.exists() == true,
                expired = false,
                mediaEncKeyB64 = null
            )
        }
        return ChatAttachment(
            mediaId = entry.mediaId,
            fileName = entry.fileName,
            mimeType = entry.mimeType,
            kind = entry.kind,
            sizeBytes = entry.sizeBytes,
            width = entry.width,
            height = entry.height,
            hasThumb = entry.thumbFile?.exists() == true,
            expired = false,
            mediaEncKeyB64 = null
        )
    }

    private fun lookupReplySummary(msgId: String): ChatMessageRecord? = findMessageById(msgId)

    private fun findMessageById(msgId: String): ChatMessageRecord? {
        val recent = spillStore.queryHistoryPage(beforeSeq = null, limit = 100)
        recent.messages.firstOrNull { it.msgId == msgId }?.let { return it }
        var cursor: Long? = recent.oldestSeq.takeIf { it > 1L && recent.hasMore }
        var scans = 0
        while (cursor != null && scans < 10) {
            val page = spillStore.queryHistoryPage(beforeSeq = cursor, limit = 100)
            page.messages.firstOrNull { it.msgId == msgId }?.let { return it }
            cursor = page.oldestSeq.takeIf { page.hasMore && it < (cursor ?: 0L) }
            scans++
        }
        return null
    }

    private fun appendSystemMessage(text: String) {
        // Ephemeral live notification only: never persist user nicknames or plaintext system events to disk segments.
        val ephemeral = ChatMessageRecord(
            recordType = ChatProtocolConstants.RECORD_SYSTEM,
            msgSeq = spillStore.currentLastSeq(),
            msgId = "sys_${UUID.randomUUID()}",
            senderPeerId = "system",
            senderAccountUsername = "system",
            senderDisplayName = "System",
            sentAtMs = System.currentTimeMillis(),
            text = text
        )
        broadcastToAll(ChatEnvelope(type = ChatProtocolConstants.TYPE_SYSTEM_EVENT, message = ephemeral))
    }

    private fun broadcastParticipants() {
        val hostEnv = ChatEnvelope(type = ChatProtocolConstants.TYPE_PARTICIPANTS, participants = participantsSnapshot())
        val viewerEnv = ChatEnvelope(type = ChatProtocolConstants.TYPE_PARTICIPANTS, participants = publicParticipantsSnapshot())
        peersById.values.forEach { p ->
            p.sendEncrypted(if (p.isHost) hostEnv else viewerEnv)
        }
        emitStatusUpdate()
    }

    private fun broadcastToAll(env: ChatEnvelope, excludePeerId: String? = null) {
        peersById.values.forEach { p ->
            if (excludePeerId != null && p.peerId == excludePeerId) return@forEach
            p.sendEncrypted(env)
        }
    }

    private fun sendEncryptedFrame(output: OutputStream, key: ByteArray, env: ChatEnvelope) {
        val blob = WatchPartyChatCrypto.encryptText(key, gson.toJson(env))
        val wire = gson.toJson(ChatEnvelope(type = env.type, iv = blob.ivBase64, ciphertext = blob.ciphertextBase64))
        writeWsTextFrame(output, wire)
    }

    private class ConnectedPeer(
        val peerId: String,
        val reconnectKey: String,
        val accountUsername: String,
        val displayName: String,
        val isHost: Boolean,
        @Volatile var isMuted: Boolean,
        val remoteIp: String,
        val connectedAtMs: Long,
        private val socket: Socket,
        private val output: OutputStream,
        private val sessionKey: ByteArray,
        val mediaKey: ByteArray,
        private val gson: Gson
    ) {
        private val writeLock = Any()

        fun sendEncrypted(env: ChatEnvelope) {
            try {
                val blob = WatchPartyChatCrypto.encryptText(sessionKey, gson.toJson(env))
                val wire = gson.toJson(ChatEnvelope(type = env.type, iv = blob.ivBase64, ciphertext = blob.ciphertextBase64))
                synchronized(writeLock) {
                    writeWsTextFrame(output, wire)
                }
            } catch (_: Exception) {
                close()
            }
        }

        fun close() {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private data class ApprovedIdentity(
        val peerId: String,
        val reconnectKey: String,
        val accountUsername: String,
        val isHost: Boolean
    )

    private class PendingKnock(
        val knockId: String,
        val remoteIp: String,
        val accountUsername: String,
        val displayName: String,
        val requestedAtMs: Long,
        private val approveFn: () -> Unit,
        private val rejectFn: (String, String) -> Unit
    ) {
        fun approve() = approveFn()
        fun closeWithError(code: String, message: String) = rejectFn(code, message)
    }

    private data class HttpRequestHead(
        val method: String,
        val path: String,
        val headers: Map<String, String>
    )

    private class BoundedInputStream(private val delegate: InputStream, private var remaining: Long) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val v = delegate.read()
            if (v >= 0) remaining--
            return v
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val allowed = minOf(len.toLong(), remaining).toInt()
            val n = delegate.read(b, off, allowed)
            if (n > 0) remaining -= n
            return n
        }
    }

    companion object {
        const val TYPE_MSG_HARD_DELETED = "MSG_HARD_DELETED"
        const val TYPE_CHAT_SERVER_CLOSED = "CHAT_SERVER_CLOSED"
        private const val WS_MAGIC_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        private fun defaultTempRoot(): String {
            val appData = System.getenv("APPDATA")?.trim().orEmpty()
            val base = if (appData.isNotEmpty()) File(appData, "Clotube/temp/watchparty-chat")
            else File(System.getProperty("user.home"), ".clotube/temp/watchparty-chat")
            return base.absolutePath
        }

        private fun defaultHistoryRoot(): String {
            val appData = System.getenv("APPDATA")?.trim().orEmpty()
            val base = if (appData.isNotEmpty()) File(appData, "Clotube/chat-history")
            else File(System.getProperty("user.home"), ".clotube/chat-history")
            return base.absolutePath
        }

        internal fun computeWsAcceptKey(wsKey: String): String {
            val digest = MessageDigest.getInstance("SHA-1")
            return Base64.getEncoder().encodeToString(digest.digest((wsKey.trim() + WS_MAGIC_GUID).toByteArray(StandardCharsets.US_ASCII)))
        }

        private fun readHttpHeaders(input: InputStream): HttpRequestHead? {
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
            val text = out.toString(StandardCharsets.US_ASCII)
            val lines = text.split("\r\n").filter { it.isNotEmpty() }
            if (lines.isEmpty()) return null
            val parts = lines[0].split(' ')
            if (parts.size < 2) return null
            val headers = LinkedHashMap<String, String>()
            for (i in 1 until lines.size) {
                val idx = lines[i].indexOf(':')
                if (idx <= 0) continue
                headers[lines[i].substring(0, idx).trim().lowercase()] = lines[i].substring(idx + 1).trim()
            }
            return HttpRequestHead(method = parts[0].uppercase(), path = parts[1], headers = headers)
        }

        private fun sendSimpleHttpResponse(output: OutputStream, status: Int, reason: String, body: String) {
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            val resp = "HTTP/1.1 $status $reason\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
            try {
                output.write(resp.toByteArray(StandardCharsets.US_ASCII))
                output.write(bytes)
                output.flush()
            } catch (_: Exception) {}
        }

        private fun parseSingleRange(header: String?, totalSize: Long): Triple<Long, Long, Boolean>? {
            if (totalSize <= 0L) return Triple(0L, 0L, false)
            if (header.isNullOrBlank() || !header.startsWith("bytes=")) {
                return Triple(0L, totalSize - 1L, false)
            }
            val spec = header.removePrefix("bytes=").substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash < 0) return null
            val startStr = spec.substring(0, dash).trim()
            val endStr = spec.substring(dash + 1).trim()
            return try {
                if (startStr.isEmpty()) {
                    val suffix = endStr.toLong()
                    if (suffix <= 0L) return null
                    val start = maxOf(0L, totalSize - suffix)
                    Triple(start, totalSize - 1L, true)
                } else {
                    val start = startStr.toLong()
                    val end = if (endStr.isEmpty()) totalSize - 1L else minOf(endStr.toLong(), totalSize - 1L)
                    if (start < 0L || start >= totalSize || end < start) return null
                    Triple(start, end, true)
                }
            } catch (_: Exception) {
                null
            }
        }

        internal fun writeWsTextFrame(output: OutputStream, text: String, masked: Boolean = false) {
            val payload = text.toByteArray(StandardCharsets.UTF_8)
            output.write(0x81) // FIN + text opcode
            val maskBit = if (masked) 0x80 else 0
            when {
                payload.size < 126 -> output.write(maskBit or payload.size)
                payload.size <= 65535 -> {
                    output.write(maskBit or 126)
                    output.write((payload.size shr 8) and 0xFF)
                    output.write(payload.size and 0xFF)
                }
                else -> {
                    output.write(maskBit or 127)
                    val len = payload.size.toLong()
                    for (shift in 56 downTo 0 step 8) {
                        output.write(((len shr shift) and 0xFF).toInt())
                    }
                }
            }
            if (masked) {
                val mask = ByteArray(4)
                java.security.SecureRandom().nextBytes(mask)
                output.write(mask)
                val maskedPayload = ByteArray(payload.size)
                for (i in payload.indices) {
                    maskedPayload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
                }
                output.write(maskedPayload)
            } else {
                output.write(payload)
            }
            output.flush()
        }

        internal fun readWsTextFrame(input: InputStream, maxPayloadBytes: Int = 256 * 1024): String? {
            val dataIn = DataInputStream(input)
            while (true) {
                val b0 = try { dataIn.readUnsignedByte() } catch (_: EOFException) { return null }
                val b1 = try { dataIn.readUnsignedByte() } catch (_: EOFException) { return null }
                val opcode = b0 and 0x0F
                val isMasked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                when (len) {
                    126L -> len = dataIn.readUnsignedShort().toLong()
                    127L -> len = dataIn.readLong()
                }
                if (len < 0L || len > maxPayloadBytes) {
                    throw IOException("WS frame exceeds max payload: $len")
                }
                val mask = if (isMasked) ByteArray(4).also { dataIn.readFully(it) } else null
                val payload = ByteArray(len.toInt())
                dataIn.readFully(payload)
                if (mask != null) {
                    for (i in payload.indices) {
                        payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
                    }
                }
                when (opcode) {
                    0x01 -> return String(payload, StandardCharsets.UTF_8)
                    0x08 -> return null // Close frame
                    0x09 -> continue    // Ping
                    0x0A -> continue    // Pong
                    else -> continue
                }
            }
        }
    }
}
