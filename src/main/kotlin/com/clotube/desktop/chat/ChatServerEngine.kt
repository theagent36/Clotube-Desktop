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
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.Semaphore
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
    private val transferRequestSemaphore = Semaphore(4, true)
    private val transferredOut = AtomicBoolean(false)

    // In-memory salted PIN hash mirror & ban map (never stores plaintext PINs or writes them to disk).
    @Volatile private var localPinSalt: ByteArray? = null
    @Volatile private var localPinHash: ByteArray? = null
    @Volatile private var transferredPinSalt: ByteArray? = null
    @Volatile private var transferredPinHash: ByteArray? = null
    private val trackedBannedIps = ConcurrentHashMap<String, Long>()

    // Transport keypair advertised on promotion/commit (each WS handshake still uses ephemeral X25519).
    @Volatile private var staticTransportKeyPair: KeyPair = WatchPartyChatCrypto.generateX25519KeyPair()

    // Staging & live transfer state.
    private val transferLock = Any()
    @Volatile private var isStagingMode: Boolean = config.stagingMode
    @Volatile private var stagingTransferToken: String = config.transferToken
    @Volatile private var stagingTransferEpoch: Long = config.transferEpoch
    @Volatile private var stagingOfferId: String = config.transferOfferId
    @Volatile private var stagingTicketSigningKey: ByteArray? = if (config.stagingMode) WatchPartyChatCrypto.generateRoomContentKey() else null
    @Volatile private var stagingDeltaCommitted: Boolean = false
    @Volatile private var importedManifest: TransferBundleManifest? = null
    @Volatile private var importedManifestSha256: String? = null
    @Volatile private var importedDroppedMediaCount: Int = 0
    @Volatile private var importedDroppedMediaBytes: Long = 0L
    private val stagingUsedNonces = ConcurrentHashMap<String, Long>()
    private val validUnusedTickets = ConcurrentHashMap<String, TransferReconnectTicketPayload>()
    private val consumedTicketIds = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var activeTicketEpoch: Long = 0L
    @Volatile private var activeSourceTransfer: SourceTransferState? = null
    @Volatile internal var reconnectTicketTtlMs: Long = ChatProtocolConstants.RECONNECT_TICKET_TTL_MS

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
        val effectiveSessionToken = config.sessionToken.ifBlank { WatchPartyChatCrypto.generateRandomToken(24) }
        security = WatchPartyChatSecurity(
            bindAddress = config.bindAddress,
            initialSessionToken = effectiveSessionToken,
            initialPin = config.pin,
            initialRequireApproval = config.requireApproval,
            onAlert = { alert ->
                onEvent(ChatControlEvent(event = "SECURITY_ALERT", securityAlert = alert))
            }
        )
        updateLocalPinPolicy(config.pin)
    }

    val inviteUrl: String
        get() = ChatProtocolConstants.buildInviteUrl(
            hostIp = config.bindAddress,
            port = boundPort,
            token = security.sessionToken,
            requirePin = effectiveHasPin()
        )

    fun isStaging(): Boolean = isStagingMode

    fun transportPublicKeyBase64(): String = WatchPartyChatCrypto.encodePublicKey(staticTransportKeyPair.public)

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
                inviteUrl = if (isStagingMode) "" else inviteUrl,
                roomArchiveId = roomArchiveId,
                heapStats = currentHeapStats(),
                participants = participantsSnapshot(),
                pendingKnocks = knocksSnapshot(),
                staging = isStagingMode,
                transferEpoch = stagingTransferEpoch.takeIf { isStagingMode && it > 0L },
                offerId = stagingOfferId.takeIf { isStagingMode && it.isNotBlank() },
                serverX25519Pub = transportPublicKeyBase64()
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
                val rawPin = cmd.pin.orEmpty()
                transferredPinSalt = null
                transferredPinHash = null
                security.updatePin(rawPin)
                updateLocalPinPolicy(rawPin)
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
                    val normIp = WatchPartyChatSecurity.normalizeIp(ip)
                    trackedBannedIps[normIp] = System.currentTimeMillis() + ChatProtocolConstants.IP_BAN_DURATION_MS
                    security.banIp(ip, reason = cmd.reason ?: "Banned by Host")
                    peersById.values.filter { it.remoteIp == normIp }.forEach { p ->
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
                cmd.ip?.let {
                    trackedBannedIps.remove(WatchPartyChatSecurity.normalizeIp(it))
                    security.unbanIp(it)
                }
            }
            "CLEAR_MEDIA" -> {
                mediaStore.clearAllMedia()
                security.emitAlert("INFO", config.bindAddress, "Host", "Cleared cached room media")
                emitStatusUpdate()
            }
            "TRANSFER_IMPORT_BUNDLE" -> {
                val srcUrl = cmd.transferSourceUrl.orEmpty()
                val token = cmd.transferToken.orEmpty()
                val epoch = cmd.transferEpoch ?: stagingTransferEpoch
                val offerId = cmd.offerId ?: stagingOfferId
                acceptExecutor.execute {
                    try {
                        val res = importTransferBundleFromSource(srcUrl, token, epoch, offerId)
                        val stats = currentHeapStats()
                        onEvent(
                            ChatControlEvent(
                                event = "TRANSFER_IMPORT_READY",
                                offerId = offerId,
                                transferEpoch = epoch,
                                staging = isStagingMode,
                                transferReady = true,
                                chatDataBytes = stats.spilledDiskBytes + stats.hotEstimatedBytes,
                                mediaBytes = res.importedMediaBytes,
                                droppedMediaCount = res.droppedMediaCount,
                                droppedMediaBytes = res.droppedMediaBytes,
                                mediaQuotaMb = mediaStore.quotaMb,
                                finalLastSeq = res.cutSeq,
                                serverX25519Pub = transportPublicKeyBase64()
                            )
                        )
                    } catch (e: Exception) {
                        System.err.println("[ChatTransfer] import-failed offer=$offerId epoch=$epoch code=${e.javaClass.simpleName}")
                        onEvent(
                            ChatControlEvent(
                                event = "TRANSFER_ERROR",
                                offerId = offerId,
                                transferEpoch = epoch,
                                staging = isStagingMode,
                                transferReady = false,
                                transferError = e.message ?: "Bundle import failed"
                            )
                        )
                    }
                }
            }
            "TRANSFER_PROMOTE" -> {
                try {
                    promoteFromStaging()
                } catch (e: Exception) {
                    onEvent(
                        ChatControlEvent(
                            event = "TRANSFER_ERROR",
                            offerId = stagingOfferId,
                            transferEpoch = stagingTransferEpoch,
                            staging = isStagingMode,
                            transferError = e.message ?: "Promote failed"
                        )
                    )
                }
            }
            "TRANSFER_DISCARD_STAGING" -> {
                discardStaging()
            }
            "TRANSFER_CANCEL" -> {
                cancelTransfer(cmd.offerId.orEmpty(), cmd.reason ?: "cancelled_by_host")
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
            // Only emit CHAT_SERVER_CLOSED when NOT handing off ownership via CHAT_TRANSFERRED.
            if (!transferredOut.get()) {
                val endEnv = ChatEnvelope(type = TYPE_CHAT_SERVER_CLOSED, reason = reason)
                peersById.values.forEach { p ->
                    try { p.sendEncrypted(endEnv) } catch (_: Exception) {}
                }
                if (peersById.isNotEmpty()) {
                    // Brief flush window (~250 ms) so OS TCP buffers deliver CHAT_SERVER_CLOSED before socket close.
                    try { Thread.sleep(250L) } catch (_: InterruptedException) {}
                }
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

        // Wipe transfer tokens, snapshots, and in-memory PIN hashes on exit.
        clearSourceTransferState(unfreeze = true)
        stagingTransferToken = ""
        stagingUsedNonces.clear()
        validUnusedTickets.clear()
        consumedTicketIds.clear()
        WatchPartyChatCrypto.zeroize(stagingTicketSigningKey)
        stagingTicketSigningKey = null
        WatchPartyChatCrypto.zeroize(localPinHash)
        WatchPartyChatCrypto.zeroize(localPinSalt)
        WatchPartyChatCrypto.zeroize(transferredPinHash)
        WatchPartyChatCrypto.zeroize(transferredPinSalt)
        localPinHash = null
        localPinSalt = null
        transferredPinHash = null
        transferredPinSalt = null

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
     * Public peer roster sent strictly to non-host Viewers — strips account usernames, emails,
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
                requestHead.method == "GET" && path == ChatProtocolConstants.TRANSFER_HEALTH_PATH -> {
                    handleTransferHealth(output, requestHead, path)
                    socket.close()
                }
                requestHead.method == "GET" && path == ChatProtocolConstants.TRANSFER_MANIFEST_PATH -> {
                    handleTransferManifest(output, requestHead, path)
                    socket.close()
                }
                requestHead.method == "GET" && path.startsWith(ChatProtocolConstants.TRANSFER_SEGMENT_PATH_PREFIX) -> {
                    val segName = path.removePrefix(ChatProtocolConstants.TRANSFER_SEGMENT_PATH_PREFIX)
                    handleTransferSegmentDownload(output, requestHead, path, segName)
                    socket.close()
                }
                requestHead.method == "GET" && path.startsWith(ChatProtocolConstants.TRANSFER_MEDIA_PATH_PREFIX) -> {
                    val fileName = path.removePrefix(ChatProtocolConstants.TRANSFER_MEDIA_PATH_PREFIX)
                    handleTransferMediaDownload(output, requestHead, path, fileName, isThumb = false)
                    socket.close()
                }
                requestHead.method == "GET" && path.startsWith(ChatProtocolConstants.TRANSFER_THUMB_PATH_PREFIX) -> {
                    val fileName = path.removePrefix(ChatProtocolConstants.TRANSFER_THUMB_PATH_PREFIX)
                    handleTransferMediaDownload(output, requestHead, path, fileName, isThumb = true)
                    socket.close()
                }
                requestHead.method == "POST" && path == ChatProtocolConstants.TRANSFER_DELTA_PATH -> {
                    handleTransferDeltaPost(socket, input, output, requestHead, path)
                    socket.close()
                }
                requestHead.method == "GET" && path == ChatProtocolConstants.WS_PATH -> {
                    if (isStagingMode) {
                        sendSimpleHttpResponse(output, 503, "Service Unavailable", ChatProtocolConstants.CODE_STAGING_MODE)
                        socket.close()
                    } else {
                        handleWebSocketUpgrade(socket, input, output, requestHead, remoteIp)
                    }
                }
                requestHead.method == "POST" && path == ChatProtocolConstants.UPLOAD_PATH -> {
                    if (isStagingMode) {
                        sendSimpleHttpResponse(output, 503, "Service Unavailable", ChatProtocolConstants.CODE_STAGING_MODE)
                        socket.close()
                    } else {
                        handleMediaUpload(socket, input, output, requestHead, remoteIp)
                    }
                }
                (requestHead.method == "GET" || requestHead.method == "HEAD") && path.startsWith(ChatProtocolConstants.MEDIA_PATH_PREFIX) -> {
                    if (isStagingMode) {
                        sendSimpleHttpResponse(output, 503, "Service Unavailable", ChatProtocolConstants.CODE_STAGING_MODE)
                    } else {
                        val mediaId = path.removePrefix(ChatProtocolConstants.MEDIA_PATH_PREFIX)
                        handleMediaDownload(output, requestHead, path, mediaId, isThumb = false, headOnly = requestHead.method == "HEAD", remoteIp = remoteIp)
                    }
                    socket.close()
                }
                (requestHead.method == "GET" || requestHead.method == "HEAD") && path.startsWith(ChatProtocolConstants.THUMB_PATH_PREFIX) -> {
                    if (isStagingMode) {
                        sendSimpleHttpResponse(output, 503, "Service Unavailable", ChatProtocolConstants.CODE_STAGING_MODE)
                    } else {
                        val mediaId = path.removePrefix(ChatProtocolConstants.THUMB_PATH_PREFIX)
                        handleMediaDownload(output, requestHead, path, mediaId, isThumb = true, headOnly = requestHead.method == "HEAD", remoteIp = remoteIp)
                    }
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
                requirePin = effectiveHasPin(),
                requireApproval = security.requireApproval,
                roomId = roomArchiveId,
                roomTitle = spillStore.roomTitle,
                maxUploadBytes = ChatProtocolConstants.MAX_UPLOAD_BYTES,
                mediaQuotaBytes = mediaStore.quotaMb * 1024L * 1024L,
                heapCapMb = spillStore.heapCapMb,
                supportsChatTransfer = true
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

            // Re-check IP ban right before admitting (covers bans transferred or added mid-handshake).
            if (security.isIpBanned(remoteIp)) {
                sendEncryptedFrame(output, sessionKey, ChatEnvelope(type = ChatProtocolConstants.TYPE_AUTH_ERROR, code = "IP_BANNED", error = "IP banned by Chat Host"))
                socket.close()
                return
            }

            val presentedTicket = inner.reconnectTicket?.trim().orEmpty()
            val consumedTicket: TransferReconnectTicketPayload? = if (presentedTicket.isNotEmpty()) {
                when (val result = consumeReconnectTicket(presentedTicket)) {
                    is TicketConsumeResult.Valid -> result.payload
                    is TicketConsumeResult.Expired -> {
                        security.recordAuthFailure(remoteIp, "Expired reconnect ticket")
                        sendEncryptedFrame(output, sessionKey, ChatEnvelope(type = ChatProtocolConstants.TYPE_AUTH_ERROR, code = ChatProtocolConstants.CODE_TICKET_EXPIRED, error = result.reason))
                        socket.close()
                        return
                    }
                    is TicketConsumeResult.Replayed -> {
                        security.recordAuthFailure(remoteIp, "Replayed reconnect ticket")
                        sendEncryptedFrame(output, sessionKey, ChatEnvelope(type = ChatProtocolConstants.TYPE_AUTH_ERROR, code = ChatProtocolConstants.CODE_TICKET_REPLAYED, error = result.reason))
                        socket.close()
                        return
                    }
                    is TicketConsumeResult.Invalid -> {
                        security.recordAuthFailure(remoteIp, "Invalid reconnect ticket")
                        sendEncryptedFrame(output, sessionKey, ChatEnvelope(type = ChatProtocolConstants.TYPE_AUTH_ERROR, code = ChatProtocolConstants.CODE_TICKET_INVALID, error = result.reason))
                        socket.close()
                        return
                    }
                }
            } else {
                null
            }

            // Valid single-use reconnectTicket bypasses PIN and Knock-to-Join (IP bans & mutes still apply).
            if (consumedTicket == null && !verifyEffectivePin(inner.pin)) {
                security.recordAuthFailure(remoteIp, "Wrong PIN")
                sendEncryptedFrame(output, sessionKey, ChatEnvelope(type = ChatProtocolConstants.TYPE_AUTH_ERROR, code = "INVALID_PIN", error = "Incorrect Room PIN"))
                socket.close()
                return
            }

            security.clearAuthFailures(remoteIp)
            val accountUser = consumedTicket?.accountUsername?.takeIf { it.isNotBlank() }
                ?: ChatProtocolConstants.sanitizeAccountUsername(inner.accountUsername.orEmpty(), fallback = "Viewer")
            val displayName = consumedTicket?.displayName?.takeIf { it.isNotBlank() }
                ?: ChatProtocolConstants.resolveDisplayName(inner.displayName.orEmpty(), accountUser, fallback = accountUser)
            val isLocalHostIp = socket.inetAddress?.isLoopbackAddress == true ||
                remoteIp == WatchPartyChatSecurity.normalizeIp(config.bindAddress)
            val validBootstrap = config.hostBootstrapSecret.isNotBlank() &&
                WatchPartyChatCrypto.constantTimeEquals(inner.reconnectKey.orEmpty(), config.hostBootstrapSecret)
            val isLocalHostIdentity = consumedTicket == null && isLocalHostIp && validBootstrap &&
                accountUser.equals(ChatProtocolConstants.sanitizeAccountUsername(config.hostAccountUsername, fallback = "Host"), ignoreCase = true)

            val previousApproved = if (consumedTicket == null) inner.reconnectKey?.let { approvedReconnectKeys[it] } else null
            val needsKnock = consumedTicket == null && security.requireApproval && !isLocalHostIdentity && previousApproved == null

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
            val peerId = consumedTicket?.peerId ?: previousApproved?.peerId ?: "p_${peerIdSeq.incrementAndGet()}"
            advancePeerIdSeqIfNeeded(peerId)
            val reconnectKey = previousApproved?.reconnectKey ?: WatchPartyChatCrypto.generateRandomToken(24)
            val effectiveAccount = consumedTicket?.accountUsername ?: previousApproved?.accountUsername ?: accountUser
            // Migrated peers entering via reconnectTicket NEVER inherit Host privileges on the new Host.
            val effectiveIsHost = if (consumedTicket != null) false else (isLocalHostIdentity || (previousApproved?.isHost == true))
            if (consumedTicket?.isMuted == true) {
                security.setMuted(peerId, true)
            }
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
                supportsChatTransfer = inner.supportsChatTransfer,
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
                    heapCapMb = spillStore.heapCapMb,
                    supportsChatTransfer = true
                )
            )
            broadcastParticipants()
            if (consumedTicket == null && previousApproved == null && !effectiveIsHost) {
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
                    val reason = if (peer.isMuted) "You are muted by the Chat Host" else "Sending too fast — slow down"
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
                try {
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
                } catch (_: ChatHistorySpillStore.TransferInProgressException) {
                    sendTransferInProgressError(peer, env.reqId)
                }
            }
            ChatProtocolConstants.TYPE_MSG_EDIT -> {
                val targetId = env.targetMsgId?.takeIf { it.isNotBlank() } ?: return
                if (!security.allowMessage(peer.peerId)) {
                    val reason = if (peer.isMuted) "You are muted by the Chat Host" else "Editing too fast — slow down"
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
                    ChatHistorySpillStore.EditCommitResult.TransferInProgress -> {
                        sendTransferInProgressError(peer, env.reqId)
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
                try {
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
                } catch (_: ChatHistorySpillStore.TransferInProgressException) {
                    sendTransferInProgressError(peer, env.reqId)
                }
            }
            ChatProtocolConstants.TYPE_REACTION_TOGGLE -> {
                val targetId = env.targetMsgId?.takeIf { it.isNotBlank() } ?: return
                val emoji = env.emoji?.trim()?.take(16)?.takeIf { it.isNotEmpty() } ?: return
                val target = spillStore.findMaterializedMessage(targetId) ?: return
                val alreadyReacted = target.reactions[emoji]?.contains(peer.peerId) == true
                val added = !alreadyReacted
                val now = System.currentTimeMillis()
                try {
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
                } catch (_: ChatHistorySpillStore.TransferInProgressException) {
                    sendTransferInProgressError(peer, env.reqId)
                }
            }
            ChatProtocolConstants.TYPE_PIN_TOGGLE -> {
                if (!peer.isHost) {
                    peer.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_ERROR, error = "Only Chat Host can pin messages"))
                    return
                }
                val targetId = env.targetMsgId?.takeIf { it.isNotBlank() } ?: return
                val shouldPin = !spillStore.currentPinnedIds().contains(targetId)
                val now = System.currentTimeMillis()
                try {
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
                } catch (_: ChatHistorySpillStore.TransferInProgressException) {
                    sendTransferInProgressError(peer, env.reqId)
                }
            }
            ChatProtocolConstants.TYPE_TRANSFER_OFFER -> {
                if (!peer.isHost) {
                    peer.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_ERROR, reqId = env.reqId, code = "FORBIDDEN", error = "Only Chat Host can initiate transfer"))
                    return
                }
                val offer = env.transferOffer ?: return
                val target = peersById[offer.targetPeerId] ?: run {
                    peer.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_ERROR, reqId = env.reqId, code = "TARGET_NOT_FOUND", error = "Transfer target is not connected"))
                    return
                }
                if (!target.supportsChatTransfer) {
                    peer.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_ERROR, reqId = env.reqId, code = "TRANSFER_UNSUPPORTED", error = "Target client does not support live chat transfer"))
                    return
                }
                target.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_TRANSFER_OFFER, transferOffer = offer))
            }
            ChatProtocolConstants.TYPE_TRANSFER_ACCEPT -> {
                val accept = env.transferAccept ?: return
                val validUrl = validateTransferEndpointUrl(accept.targetEndpointUrl, config.bindAddress)
                if (validUrl == null) {
                    peer.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_ERROR, reqId = env.reqId, code = "INVALID_TRANSFER_ENDPOINT", error = "Transfer endpoint must be a private LAN or Tailscale IP"))
                    return
                }
                val active = activeSourceTransfer
                if (active == null || active.offerId != accept.offerId || active.targetPeerId != peer.peerId) {
                    peer.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_ERROR, reqId = env.reqId, code = "INVALID_OFFER", error = "No matching active transfer offer"))
                    return
                }
                onEvent(
                    ChatControlEvent(
                        event = "TRANSFER_ACCEPTED",
                        offerId = accept.offerId,
                        transferEpoch = active.transferEpoch,
                        mediaQuotaMb = accept.targetMediaQuotaMb,
                        droppedMediaBytes = accept.droppedMediaBytes
                    )
                )
            }
            ChatProtocolConstants.TYPE_TRANSFER_DECLINE -> {
                val decline = env.transferDecline ?: return
                val active = activeSourceTransfer
                if (active != null && active.offerId == decline.offerId && active.targetPeerId == peer.peerId) {
                    cancelTransfer(decline.offerId, decline.reason.ifBlank { "declined_by_target" })
                }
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

    private fun sendTransferInProgressError(peer: ConnectedPeer, reqId: String?) {
        peer.sendEncrypted(
            ChatEnvelope(
                type = ChatProtocolConstants.TYPE_ERROR,
                reqId = reqId,
                code = ChatProtocolConstants.CODE_TRANSFER_IN_PROGRESS,
                error = "Chat transfer in progress; retry shortly"
            )
        )
    }

    // ==================== Live Chat Server Ownership Transfer (Phase 1 Backend) ====================

    private class SourceTransferState(
        val offerId: String,
        val transferEpoch: Long,
        val targetPeerId: String,
        @Volatile var transferToken: String,
        val expiresAtMs: Long,
        val mediaSnapshotDir: File,
        val manifest: TransferBundleManifest,
        val manifestSha256: String,
        val usedNonces: ConcurrentHashMap<String, Long> = ConcurrentHashMap(),
        @Volatile var committed: Boolean = false
    )

    private sealed class TicketConsumeResult {
        data class Valid(val payload: TransferReconnectTicketPayload) : TicketConsumeResult()
        data class Expired(val reason: String) : TicketConsumeResult()
        data class Replayed(val reason: String) : TicketConsumeResult()
        data class Invalid(val reason: String) : TicketConsumeResult()
    }

    private fun updateLocalPinPolicy(rawPin: String) {
        val clean = ChatProtocolConstants.sanitizePin(rawPin)
        if (clean.length < ChatProtocolConstants.MIN_PIN_LENGTH) {
            WatchPartyChatCrypto.zeroize(localPinHash)
            WatchPartyChatCrypto.zeroize(localPinSalt)
            localPinHash = null
            localPinSalt = null
            return
        }
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val hash = WatchPartyChatCrypto.hashPin(clean, salt)
        localPinSalt = salt
        localPinHash = hash
    }

    private fun effectiveHasPin(): Boolean = transferredPinHash != null || security.hasPin

    private fun verifyEffectivePin(candidatePin: String?): Boolean {
        val tHash = transferredPinHash
        val tSalt = transferredPinSalt
        if (tHash != null && tSalt != null) {
            val clean = ChatProtocolConstants.sanitizePin(candidatePin.orEmpty())
            if (clean.length < ChatProtocolConstants.MIN_PIN_LENGTH) return false
            val actual = WatchPartyChatCrypto.hashPin(clean, tSalt)
            return WatchPartyChatCrypto.constantTimeEquals(tHash, actual)
        }
        return security.verifyPin(candidatePin)
    }

    private fun exportPinPolicy(): TransferPinPolicy {
        val hash = transferredPinHash ?: localPinHash
        val salt = transferredPinSalt ?: localPinSalt
        return if (hash != null && salt != null) {
            TransferPinPolicy(
                hasPin = true,
                pinHashB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(hash),
                pinSaltB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(salt)
            )
        } else {
            TransferPinPolicy(hasPin = false)
        }
    }

    private fun rosterSnapshotForTransfer(): List<TransferRosterEntry> {
        return peersById.values
            .sortedWith(compareByDescending<ConnectedPeer> { it.isHost }.thenBy { it.connectedAtMs })
            .map {
                TransferRosterEntry(
                    peerId = it.peerId,
                    senderAccountUsername = it.accountUsername,
                    senderDisplayName = it.displayName,
                    isMuted = it.isMuted || security.isMuted(it.peerId),
                    remoteIp = it.remoteIp,
                    wasHost = it.isHost
                )
            }
    }

    private fun activeBannedIpsSnapshot(): Map<String, Long> {
        val now = System.currentTimeMillis()
        trackedBannedIps.entries.removeIf { (_, exp) -> exp <= now }
        return HashMap(trackedBannedIps)
    }

    private fun advancePeerIdSeqIfNeeded(peerId: String) {
        if (peerId.startsWith("p_")) {
            val num = peerId.removePrefix("p_").toLongOrNull() ?: return
            while (true) {
                val cur = peerIdSeq.get()
                if (num <= cur || peerIdSeq.compareAndSet(cur, num)) break
            }
        }
    }

    /**
     * Phase 1/2 (on source B): validates private-network scope and target capability,
     * snapshots spilled segments + opaque `*.enc` media immutably at `cutSeq`, allocates
     * a one-time `transferToken`, and delivers `TRANSFER_OFFER` strictly to [targetPeerId].
     */
    fun prepareTransferOffer(
        targetPeerId: String,
        transferEpoch: Long,
        offerId: String = UUID.randomUUID().toString(),
        expiresInMs: Long = ChatProtocolConstants.TRANSFER_OFFER_TTL_MS
    ): Pair<TransferOfferDto, String> {
        require(validateTransferHost(config.bindAddress, config.bindAddress)) {
            "Transfer rejected: bound address is not a private LAN or Tailscale IP"
        }
        require(transferEpoch > 0L) { "transferEpoch must be positive" }
        val connectedTarget = peersById[targetPeerId]
        if (connectedTarget != null && !connectedTarget.supportsChatTransfer) {
            throw IllegalStateException("Target peer does not support live chat transfer")
        }

        val segSnapshot = spillStore.beginTransferSnapshot(offerId = offerId, transferEpoch = transferEpoch)
        val mediaSnapDir = File(sessionDir, "transfer-media-${transferEpoch}_${UUID.randomUUID().toString().take(6)}")
        val mediaSnapshot = mediaStore.createTransferMediaSnapshot(mediaSnapDir)
        val roster = rosterSnapshotForTransfer()
        val mutedIds = roster.filter { it.isMuted }.map { it.peerId }
        val bans = activeBannedIpsSnapshot()
        val pins = segSnapshot.pinnedMsgIds
        val km = segSnapshot.keyManifest

        val manifest = TransferBundleManifest(
            roomArchiveId = roomArchiveId,
            roomTitle = spillStore.roomTitle,
            cutSeq = segSnapshot.cutSeq,
            totalMessages = segSnapshot.totalMessages,
            pinnedMessageIds = pins,
            pinnedMessageId = pins.firstOrNull(),
            roster = roster,
            mutedPeerIds = mutedIds,
            bannedIps = bans,
            pinPolicy = exportPinPolicy(),
            requireApproval = security.requireApproval,
            createdAtMs = segSnapshot.createdAtMs,
            keyMode = km?.keyMode,
            kdfSaltB64 = km?.kdfSaltB64,
            kdfIterations = km?.kdfIterations ?: 0,
            keyCheckNonceB64 = km?.keyCheckNonceB64,
            keyCheckCiphertextB64 = km?.keyCheckCiphertextB64,
            wrappedRoomKeyIvB64 = km?.wrappedRoomKeyIvB64,
            wrappedRoomKeyCtB64 = km?.wrappedRoomKeyCtB64,
            segments = segSnapshot.segments,
            media = mediaSnapshot.entries
        )
        val manifestSha = ChatHistorySpillStore.computeManifestSha256(manifest)
        val transferToken = WatchPartyChatCrypto.generateRandomToken(32)
        val expiresAt = System.currentTimeMillis() + expiresInMs.coerceIn(5_000L, 5 * 60_000L)

        synchronized(transferLock) {
            clearSourceTransferState(unfreeze = false)
            activeSourceTransfer = SourceTransferState(
                offerId = offerId,
                transferEpoch = transferEpoch,
                targetPeerId = targetPeerId,
                transferToken = transferToken,
                expiresAtMs = expiresAt,
                mediaSnapshotDir = mediaSnapDir,
                manifest = manifest,
                manifestSha256 = manifestSha
            )
        }

        val chatBytes = manifest.segments.sumOf { it.byteSize }
        val mediaBytes = manifest.media.sumOf { it.sizeBytes + it.thumbSizeBytes }
        val offer = TransferOfferDto(
            offerId = offerId,
            targetPeerId = targetPeerId,
            chatDataBytes = chatBytes,
            mediaBytes = mediaBytes,
            messageCount = manifest.totalMessages,
            mediaCount = manifest.media.size,
            roomArchiveId = roomArchiveId,
            transferEpoch = transferEpoch,
            expiresAtMs = expiresAt
        )
        connectedTarget?.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_TRANSFER_OFFER, transferOffer = offer))
        System.err.println(
            "[ChatTransfer] offer=$offerId epoch=$transferEpoch cutSeq=${manifest.cutSeq} " +
                "segs=${manifest.segments.size} media=${manifest.media.size} chatBytes=$chatBytes mediaBytes=$mediaBytes"
        )
        return offer to transferToken
    }

    /**
     * Phase 2A (on staging C): streams manifest, segments, and quota-filtered opaque `*.enc`
     * media + thumbnails from source B over HMAC-SHA256-authenticated HTTP, verifying SHA-256
     * digests and canonical filenames at constant memory footprint.
     */
    fun importTransferBundleFromSource(
        sourceBaseUrl: String,
        transferToken: String,
        transferEpoch: Long,
        offerId: String
    ): TransferImportResult {
        check(isStagingMode) { "Bundle import is only allowed in staging mode" }
        check(transferEpoch == stagingTransferEpoch && transferEpoch > 0L) { "Transfer epoch mismatch" }
        require(transferToken.isNotBlank()) { "Missing transferToken" }
        val baseUri = validateTransferEndpointUrl(sourceBaseUrl, config.bindAddress)
            ?: throw SecurityException("Rejected non-private transfer source endpoint")
        val normalizedBase = "http://${baseUri.host}:${baseUri.port}"

        // 1. Fetch & verify manifest.
        val manifestResp = executeSignedGet(normalizedBase, ChatProtocolConstants.TRANSFER_MANIFEST_PATH, transferToken, transferEpoch)
        if (manifestResp.code != 200) {
            throw IllegalStateException("Failed to fetch transfer manifest (HTTP ${manifestResp.code})")
        }
        val manifestJson = manifestResp.body.toString(StandardCharsets.UTF_8)
        val headerSha = manifestResp.header("x-transfer-manifest-sha256").orEmpty()
        val manifest = gson.fromJson(manifestJson, TransferBundleManifest::class.java)
            ?: throw IllegalStateException("Corrupt transfer manifest")
        val computedSha = ChatHistorySpillStore.computeManifestSha256(manifest)
        if (headerSha.isNotBlank() && !WatchPartyChatCrypto.constantTimeEquals(headerSha.lowercase(), computedSha.lowercase())) {
            throw SecurityException("Manifest SHA-256 header mismatch")
        }

        // 2. Stream immutable segments and verify SHA-256 + byte sizes.
        val importedSegments = ArrayList<ChatSegmentIndexEntry>(manifest.segments.size)
        for (segEntry in manifest.segments) {
            val safeName = File(segEntry.fileName).name
            if (safeName != segEntry.fileName || !safeName.endsWith(".jsonl") || safeName.contains("..")) {
                throw SecurityException("Unsafe segment path in manifest: ${segEntry.fileName}")
            }
            val segPath = "${ChatProtocolConstants.TRANSFER_SEGMENT_PATH_PREFIX}$safeName"
            val imported = streamSignedGet(normalizedBase, segPath, transferToken, transferEpoch) { input ->
                spillStore.importSegmentFileFromStream(segEntry, input)
            }
            importedSegments.add(imported)
        }
        spillStore.hydrateFromImportedManifest(manifest, importedSegments)

        // 3. Enforce target C's media quota (dropping oldest-by-LRU cleanly) and stream accepted *.enc blobs.
        val quotaPlan = mediaStore.planQuotaForImport(manifest.media)
        var importedMediaCount = 0
        var importedMediaBytes = 0L
        for (mediaEntry in quotaPlan.accepted) {
            val mediaPath = "${ChatProtocolConstants.TRANSFER_MEDIA_PATH_PREFIX}${mediaEntry.fileName}"
            streamSignedGet(normalizedBase, mediaPath, transferToken, transferEpoch) { input ->
                mediaStore.importEncryptedMediaFile(mediaEntry, input, isThumbnail = false)
            }
            importedMediaCount++
            importedMediaBytes += mediaEntry.sizeBytes

            val thumbName = mediaEntry.thumbFileName
            if (!thumbName.isNullOrBlank() && mediaEntry.thumbSizeBytes > 0L && !mediaEntry.thumbSha256Hex.isNullOrBlank()) {
                val thumbPath = "${ChatProtocolConstants.TRANSFER_THUMB_PATH_PREFIX}$thumbName"
                streamSignedGet(normalizedBase, thumbPath, transferToken, transferEpoch) { input ->
                    mediaStore.importEncryptedMediaFile(mediaEntry, input, isThumbnail = true)
                }
                importedMediaBytes += mediaEntry.thumbSizeBytes
            }
        }
        mediaStore.reorderLruByAccessTime()

        // 4. Stage non-secret PIN hash/salt, Knock-to-Join flag, mutes, and IP bans strictly in memory.
        applyTransferredSecurityPolicy(manifest.pinPolicy, manifest.requireApproval, manifest.mutedPeerIds, manifest.bannedIps)

        importedManifest = manifest
        importedManifestSha256 = computedSha
        importedDroppedMediaCount = quotaPlan.dropped.size
        importedDroppedMediaBytes = quotaPlan.droppedBytes
        stagingOfferId = offerId

        System.err.println(
            "[ChatTransfer] imported offer=$offerId epoch=$transferEpoch cutSeq=${manifest.cutSeq} " +
                "segs=${importedSegments.size} media=$importedMediaCount droppedMedia=${quotaPlan.dropped.size} " +
                "droppedBytes=${quotaPlan.droppedBytes}"
        )
        return TransferImportResult(
            importedMessages = manifest.totalMessages,
            importedSegments = importedSegments.size,
            importedMediaCount = importedMediaCount,
            importedMediaBytes = importedMediaBytes,
            droppedMediaCount = quotaPlan.dropped.size,
            droppedMediaBytes = quotaPlan.droppedBytes,
            cutSeq = manifest.cutSeq,
            manifestSha256 = computedSha
        )
    }

    /**
     * Phase 3 (on source B): lightweight authenticated reachability probe against target C's
     * `/chat/transfer-health` endpoint before entering write-freeze.
     */
    fun probeTransferHealth(
        targetEndpointUrl: String,
        targetTransferToken: String,
        transferEpoch: Long
    ): TransferHealthResponse {
        val uri = validateTransferEndpointUrl(targetEndpointUrl, config.bindAddress)
            ?: throw SecurityException("Rejected non-private transfer target endpoint")
        val normalized = "http://${uri.host}:${uri.port}"
        val resp = executeSignedGet(normalized, ChatProtocolConstants.TRANSFER_HEALTH_PATH, targetTransferToken, transferEpoch)
        if (resp.code != 200) {
            throw IllegalStateException("Health probe failed (HTTP ${resp.code})")
        }
        val health = gson.fromJson(resp.body.toString(StandardCharsets.UTF_8), TransferHealthResponse::class.java)
            ?: throw IllegalStateException("Invalid health probe payload")
        if (!health.ok || health.transferEpoch != transferEpoch || !health.staging || !health.ready) {
            throw IllegalStateException("Target staging server reported not ready")
        }
        return health
    }

    /**
     * Phases 3–5 (on source B): probes target health, broadcasts `TRANSFER_PREPARING`, briefly
     * freezes writes inside `synchronized(chatStateLock)`, pushes delta + tombstones to C,
     * validates SHA-256 ack, delivers per-peer `TRANSFER_COMMIT` (each peer gets ONLY its own
     * single-use `reconnectTicket`), broadcasts `CHAT_TRANSFERRED` (distinct from
     * `CHAT_SERVER_CLOSED`), and optionally schedules delayed clean shutdown.
     */
    fun executeTransferCutover(
        offerId: String,
        targetEndpointUrl: String,
        targetTransferToken: String,
        newHostDisplayName: String = "New Host",
        scheduleShutdownGraceMs: Long? = ChatProtocolConstants.TRANSFER_SHUTDOWN_GRACE_MS
    ): TransferDeltaAck {
        val targetUri = validateTransferEndpointUrl(targetEndpointUrl, config.bindAddress)
            ?: throw SecurityException("Rejected non-private transfer target endpoint")
        val normalizedTarget = "http://${targetUri.host}:${targetUri.port}"
        val state = synchronized(transferLock) { activeSourceTransfer }
            ?: throw IllegalStateException("No active transfer for offerId=$offerId")
        check(state.offerId == offerId) { "Transfer offerId mismatch" }
        if (System.currentTimeMillis() > state.expiresAtMs) {
            cancelTransfer(offerId, "offer_expired")
            throw IllegalStateException("Transfer offer expired")
        }

        try {
            // Confirm firewall/NAT reachability BEFORE freezing writes.
            probeTransferHealth(normalizedTarget, targetTransferToken, state.transferEpoch)

            val freezeStartedMs = System.currentTimeMillis()
            broadcastToAll(
                ChatEnvelope(
                    type = ChatProtocolConstants.TYPE_TRANSFER_PREPARING,
                    transferPreparing = TransferPreparingDto(
                        offerId = offerId,
                        transferEpoch = state.transferEpoch,
                        freezeStartedAtMs = freezeStartedMs
                    )
                )
            )

            val roster = rosterSnapshotForTransfer()
            val mutedIds = roster.filter { it.isMuted }.map { it.peerId }
            val bans = activeBannedIpsSnapshot()
            val delta = spillStore.freezeForTransferAndExportDelta(
                offerId = offerId,
                manifestSha256 = state.manifestSha256,
                rosterUpdates = roster,
                mutedPeerIds = mutedIds,
                bannedIps = bans
            )

            val ackResp = executeSignedPostJson(
                normalizedTarget,
                ChatProtocolConstants.TRANSFER_DELTA_PATH,
                targetTransferToken,
                state.transferEpoch,
                gson.toJson(delta)
            )
            if (ackResp.code != 200) {
                throw IllegalStateException("Delta push rejected (HTTP ${ackResp.code})")
            }
            val ack = gson.fromJson(ackResp.body.toString(StandardCharsets.UTF_8), TransferDeltaAck::class.java)
                ?: throw IllegalStateException("Invalid delta ack")
            if (!ack.ok ||
                ack.offerId != offerId ||
                ack.transferEpoch != state.transferEpoch ||
                ack.finalLastSeq != delta.finalLastSeq ||
                !WatchPartyChatCrypto.constantTimeEquals(ack.manifestSha256.lowercase(), state.manifestSha256.lowercase())
            ) {
                throw IllegalStateException(ack.error ?: "Delta ack verification failed")
            }

            // Validate advertised target endpoint returned by C.
            val validatedNewUri = validateTransferEndpointUrl(ack.newEndpointUrl, config.bindAddress)
                ?: throw SecurityException("Target returned invalid non-private endpoint")

            // Deliver per-peer TRANSFER_COMMIT so NO peer receives another peer's ticket!
            peersById.values.forEach { peer ->
                val ticket = ack.reconnectTickets[peer.peerId].orEmpty()
                peer.sendEncrypted(
                    ChatEnvelope(
                        type = ChatProtocolConstants.TYPE_TRANSFER_COMMIT,
                        transferCommit = TransferCommitDto(
                            offerId = offerId,
                            transferEpoch = state.transferEpoch,
                            newEndpointUrl = "http://${validatedNewUri.host}:${validatedNewUri.port}",
                            newRoomToken = ack.newRoomToken,
                            newTransportPublicKey = ack.newTransportPublicKey,
                            finalLastSeq = ack.finalLastSeq,
                            reconnectTicket = ticket
                        )
                    )
                )
            }

            state.committed = true
            state.transferToken = ""
            transferredOut.set(true)
            clearSourceTransferState(unfreeze = true)

            // Distinct from CHAT_SERVER_CLOSED so clients reconnect seamlessly to the new Host.
            broadcastToAll(
                ChatEnvelope(
                    type = ChatProtocolConstants.TYPE_CHAT_TRANSFERRED,
                    chatTransferred = ChatTransferredDto(
                        offerId = offerId,
                        transferEpoch = state.transferEpoch,
                        newHostDisplayName = newHostDisplayName
                    )
                )
            )
            System.err.println(
                "[ChatTransfer] committed offer=$offerId epoch=${state.transferEpoch} " +
                    "finalLastSeq=${ack.finalLastSeq} tickets=${ack.reconnectTickets.size} " +
                    "droppedMedia=${ack.droppedMediaCount} droppedBytes=${ack.droppedMediaBytes}"
            )

            if (scheduleShutdownGraceMs != null && scheduleShutdownGraceMs >= 0L) {
                heartbeatScheduler.schedule({
                    try { shutdown("chat_transferred") } catch (_: Throwable) {}
                }, scheduleShutdownGraceMs, TimeUnit.MILLISECONDS)
            }
            return ack
        } catch (t: Throwable) {
            if (!state.committed) {
                cancelTransfer(offerId, t.message ?: "cutover_failed")
            }
            throw t
        }
    }

    /**
     * Immediately unfreezes writes on source B, discards snapshots & one-time token, and
     * broadcasts `TRANSFER_CANCELLED`.
     */
    fun cancelTransfer(offerId: String, reason: String = "cancelled") {
        val cleared = clearSourceTransferState(unfreeze = true, matchOfferId = offerId.takeIf { it.isNotBlank() })
        if (cleared) {
            broadcastToAll(
                ChatEnvelope(
                    type = ChatProtocolConstants.TYPE_TRANSFER_CANCELLED,
                    transferCancelled = TransferCancelledDto(offerId = offerId, reason = reason)
                )
            )
            onEvent(ChatControlEvent(event = "TRANSFER_CANCELLED", offerId = offerId, error = reason))
            System.err.println("[ChatTransfer] cancelled offer=$offerId reason=$reason")
        }
    }

    /**
     * Transitions target C from staging to active, accepting Host C's own client via
     * `hostBootstrapSecret` and migrated peers via their single-use `reconnectTicket`s.
     */
    fun promoteFromStaging() {
        check(isStagingMode) { "Server is not in staging mode" }
        stagingTransferToken = ""
        stagingUsedNonces.clear()
        isStagingMode = false
        onEvent(
            ChatControlEvent(
                event = "TRANSFER_PROMOTED",
                bindAddress = config.bindAddress,
                port = boundPort,
                inviteUrl = inviteUrl,
                roomArchiveId = roomArchiveId,
                heapStats = currentHeapStats(),
                staging = false,
                transferEpoch = activeTicketEpoch.takeIf { it > 0L } ?: stagingTransferEpoch,
                offerId = stagingOfferId.takeIf { it.isNotBlank() },
                serverX25519Pub = transportPublicKeyBase64(),
                finalLastSeq = spillStore.currentLastSeq()
            )
        )
        onEvent(
            ChatControlEvent(
                event = "READY",
                bindAddress = config.bindAddress,
                port = boundPort,
                inviteUrl = inviteUrl,
                roomArchiveId = roomArchiveId,
                heapStats = currentHeapStats(),
                participants = participantsSnapshot(),
                pendingKnocks = knocksSnapshot(),
                staging = false,
                serverX25519Pub = transportPublicKeyBase64()
            )
        )
        System.err.println("[ChatTransfer] promoted offer=$stagingOfferId epoch=$activeTicketEpoch lastSeq=${spillStore.currentLastSeq()}")
    }

    /**
     * Aborts a staging instance and wipes its staging directory with zero persisted residue.
     */
    fun discardStaging() {
        keepHistoryOnExit = false
        keepMediaOnExit = false
        stagingTransferToken = ""
        stagingUsedNonces.clear()
        validUnusedTickets.clear()
        consumedTicketIds.clear()
        WatchPartyChatCrypto.zeroize(stagingTicketSigningKey)
        stagingTicketSigningKey = null
        System.err.println("[ChatTransfer] discarded staging offer=$stagingOfferId epoch=$stagingTransferEpoch")
        shutdown(reason = "staging_discarded")
    }

    private fun clearSourceTransferState(unfreeze: Boolean, matchOfferId: String? = null): Boolean {
        val prev = synchronized(transferLock) {
            val cur = activeSourceTransfer
            if (matchOfferId != null && cur != null && cur.offerId != matchOfferId) {
                return false
            }
            activeSourceTransfer = null
            cur
        }
        if (prev != null) {
            prev.transferToken = ""
            prev.usedNonces.clear()
            try { prev.mediaSnapshotDir.deleteRecursively() } catch (_: Exception) {}
        }
        if (unfreeze) {
            spillStore.unfreezeAndClearTransfer(matchOfferId)
        }
        return prev != null || (unfreeze && matchOfferId == null)
    }

    private fun applyTransferredSecurityPolicy(
        pinPolicy: TransferPinPolicy,
        requireApproval: Boolean,
        mutedPeerIds: List<String>,
        bannedIps: Map<String, Long>,
        previouslyMutedPeerIds: List<String> = emptyList()
    ) {
        security.requireApproval = requireApproval
        if (pinPolicy.hasPin && !pinPolicy.pinHashB64.isNullOrBlank() && !pinPolicy.pinSaltB64.isNullOrBlank()) {
            try {
                val hash = Base64.getUrlDecoder().decode(pinPolicy.pinHashB64)
                val salt = Base64.getUrlDecoder().decode(pinPolicy.pinSaltB64)
                if (hash.isNotEmpty() && salt.isNotEmpty()) {
                    transferredPinHash = hash
                    transferredPinSalt = salt
                }
            } catch (_: Exception) {}
        }
        val activeMutes = mutedPeerIds.filter { it.isNotBlank() }.toSet()
        for (oldMuted in previouslyMutedPeerIds) {
            if (oldMuted.isNotBlank() && oldMuted !in activeMutes) {
                security.setMuted(oldMuted, false)
            }
        }
        for (peerId in activeMutes) {
            security.setMuted(peerId, true)
        }
        val now = System.currentTimeMillis()
        for ((ip, expiresAt) in bannedIps) {
            val remaining = expiresAt - now
            if (ip.isNotBlank() && remaining > 0L) {
                val norm = WatchPartyChatSecurity.normalizeIp(ip)
                trackedBannedIps[norm] = expiresAt
                security.banIp(norm, durationMs = remaining, reason = "Transferred ban")
            }
        }
    }

    private fun mintSignedReconnectTicket(entry: TransferRosterEntry, epoch: Long): String {
        val signingKey = stagingTicketSigningKey ?: throw IllegalStateException("Ticket signing key unavailable")
        val ticketId = "rt_${UUID.randomUUID().toString().replace("-", "")}"
        val ttl = reconnectTicketTtlMs.coerceIn(50L, 60_000L)
        val payload = TransferReconnectTicketPayload(
            ticketId = ticketId,
            transferEpoch = epoch,
            peerId = entry.peerId,
            accountUsername = entry.senderAccountUsername,
            displayName = entry.senderDisplayName,
            isHost = false, // Migrated peers never retain Host privileges on target C.
            isMuted = entry.isMuted,
            expiresAtMs = System.currentTimeMillis() + ttl
        )
        val payloadBytes = gson.toJson(payload).toByteArray(StandardCharsets.UTF_8)
        val sig = WatchPartyChatCrypto.hmacSha256(signingKey, payloadBytes)
        val b64 = Base64.getUrlEncoder().withoutPadding()
        validUnusedTickets[ticketId] = payload
        return "${b64.encodeToString(payloadBytes)}.${b64.encodeToString(sig)}"
    }

    private fun consumeReconnectTicket(rawTicket: String): TicketConsumeResult {
        val signingKey = stagingTicketSigningKey ?: return TicketConsumeResult.Invalid("No transfer tickets active")
        val parts = rawTicket.split('.')
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) {
            return TicketConsumeResult.Invalid("Malformed reconnect ticket")
        }
        val dec = Base64.getUrlDecoder()
        val payloadBytes = try { dec.decode(parts[0]) } catch (_: Exception) { return TicketConsumeResult.Invalid("Corrupt ticket payload") }
        val sigBytes = try { dec.decode(parts[1]) } catch (_: Exception) { return TicketConsumeResult.Invalid("Corrupt ticket signature") }
        val expectedSig = WatchPartyChatCrypto.hmacSha256(signingKey, payloadBytes)
        if (!WatchPartyChatCrypto.constantTimeEquals(expectedSig, sigBytes)) {
            return TicketConsumeResult.Invalid("Invalid reconnect ticket signature")
        }
        val payload = try {
            gson.fromJson(String(payloadBytes, StandardCharsets.UTF_8), TransferReconnectTicketPayload::class.java)
        } catch (_: Exception) {
            return TicketConsumeResult.Invalid("Unreadable ticket payload")
        } ?: return TicketConsumeResult.Invalid("Empty ticket payload")
        if (payload.ticketId.isBlank() || payload.peerId.isBlank() || payload.transferEpoch != activeTicketEpoch) {
            return TicketConsumeResult.Invalid("Reconnect ticket epoch or identity mismatch")
        }
        if (System.currentTimeMillis() > payload.expiresAtMs) {
            validUnusedTickets.remove(payload.ticketId)
            return TicketConsumeResult.Expired("Reconnect ticket expired")
        }
        val expected = validUnusedTickets.remove(payload.ticketId)
        if (expected == null) {
            return if (consumedTicketIds.contains(payload.ticketId)) {
                TicketConsumeResult.Replayed("Reconnect ticket already consumed")
            } else {
                TicketConsumeResult.Invalid("Unknown reconnect ticket")
            }
        }
        consumedTicketIds.add(payload.ticketId)
        if (expected.peerId != payload.peerId ||
            expected.accountUsername != payload.accountUsername ||
            expected.transferEpoch != payload.transferEpoch
        ) {
            return TicketConsumeResult.Invalid("Ticket binding mismatch")
        }
        return TicketConsumeResult.Valid(expected)
    }

    private fun handleTransferHealth(output: OutputStream, head: HttpRequestHead, path: String) {
        val (token, epoch, nonces) = when {
            isStagingMode && stagingTransferToken.isNotBlank() -> Triple(stagingTransferToken, stagingTransferEpoch, stagingUsedNonces)
            else -> {
                val src = activeSourceTransfer
                if (src != null && src.transferToken.isNotBlank() && System.currentTimeMillis() <= src.expiresAtMs) {
                    Triple(src.transferToken, src.transferEpoch, src.usedNonces)
                } else {
                    sendSimpleHttpResponse(output, 404, "Not Found", "No active transfer")
                    return
                }
            }
        }
        if (!verifyTransferHmac(head, path, token, epoch, nonces)) {
            sendSimpleHttpResponse(output, 401, "Unauthorized", "Invalid transfer probe credentials")
            return
        }
        val body = gson.toJson(
            TransferHealthResponse(
                ok = true,
                transferEpoch = epoch,
                staging = isStagingMode,
                ready = !stopping.get(),
                heapCapMb = spillStore.heapCapMb,
                mediaQuotaMb = mediaStore.quotaMb
            )
        ).toByteArray(StandardCharsets.UTF_8)
        sendJsonResponse(output, 200, "OK", body)
    }

    private fun authenticateSourceBundleRequest(output: OutputStream, head: HttpRequestHead, path: String): SourceTransferState? {
        val state = activeSourceTransfer
        if (state == null || state.committed || state.transferToken.isBlank() || System.currentTimeMillis() > state.expiresAtMs) {
            sendSimpleHttpResponse(output, 404, "Not Found", "No active transfer bundle")
            return null
        }
        if (!verifyTransferHmac(head, path, state.transferToken, state.transferEpoch, state.usedNonces)) {
            sendSimpleHttpResponse(output, 401, "Unauthorized", "Invalid transfer signature")
            return null
        }
        return state
    }

    private fun handleTransferManifest(output: OutputStream, head: HttpRequestHead, path: String) {
        if (!transferRequestSemaphore.tryAcquire(250L, TimeUnit.MILLISECONDS)) {
            sendSimpleHttpResponse(output, 429, "Too Many Requests", "Transfer busy")
            return
        }
        try {
            val state = authenticateSourceBundleRequest(output, head, path) ?: return
            val body = gson.toJson(state.manifest).toByteArray(StandardCharsets.UTF_8)
            val hdr = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json\r\n" +
                "X-Transfer-Manifest-Sha256: ${state.manifestSha256}\r\n" +
                "Content-Length: ${body.size}\r\n" +
                "Connection: close\r\n\r\n"
            output.write(hdr.toByteArray(StandardCharsets.US_ASCII))
            output.write(body)
            output.flush()
        } finally {
            transferRequestSemaphore.release()
        }
    }

    private fun handleTransferSegmentDownload(output: OutputStream, head: HttpRequestHead, path: String, segName: String) {
        if (!transferRequestSemaphore.tryAcquire(250L, TimeUnit.MILLISECONDS)) {
            sendSimpleHttpResponse(output, 429, "Too Many Requests", "Transfer busy")
            return
        }
        try {
            authenticateSourceBundleRequest(output, head, path) ?: return
            val file = spillStore.resolveSnapshotSegmentFile(segName) ?: run {
                sendSimpleHttpResponse(output, 404, "Not Found", "Segment not found")
                return
            }
            val hdr = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/x-ndjson\r\n" +
                "Content-Length: ${file.length()}\r\n" +
                "Connection: close\r\n\r\n"
            output.write(hdr.toByteArray(StandardCharsets.US_ASCII))
            mediaStore.streamFileTo(file, output)
        } finally {
            transferRequestSemaphore.release()
        }
    }

    private fun handleTransferMediaDownload(output: OutputStream, head: HttpRequestHead, path: String, fileName: String, isThumb: Boolean) {
        if (!transferRequestSemaphore.tryAcquire(250L, TimeUnit.MILLISECONDS)) {
            sendSimpleHttpResponse(output, 429, "Too Many Requests", "Transfer busy")
            return
        }
        try {
            val state = authenticateSourceBundleRequest(output, head, path) ?: return
            val file = mediaStore.resolveSnapshotMediaFile(state.mediaSnapshotDir, fileName, isThumb) ?: run {
                sendSimpleHttpResponse(output, 404, "Not Found", "Media blob not found")
                return
            }
            val hdr = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/octet-stream\r\n" +
                "Content-Length: ${file.length()}\r\n" +
                "Connection: close\r\n\r\n"
            output.write(hdr.toByteArray(StandardCharsets.US_ASCII))
            mediaStore.streamFileTo(file, output)
        } finally {
            transferRequestSemaphore.release()
        }
    }

    private fun handleTransferDeltaPost(socket: Socket, input: InputStream, output: OutputStream, head: HttpRequestHead, path: String) {
        if (!isStagingMode || stagingTransferToken.isBlank()) {
            sendSimpleHttpResponse(output, 409, "Conflict", "Not accepting transfer delta")
            return
        }
        if (!verifyTransferHmac(head, path, stagingTransferToken, stagingTransferEpoch, stagingUsedNonces)) {
            sendSimpleHttpResponse(output, 401, "Unauthorized", "Invalid delta signature")
            return
        }
        val manifest = importedManifest
        val expectedManifestSha = importedManifestSha256
        if (manifest == null || expectedManifestSha.isNullOrBlank()) {
            sendSimpleHttpResponse(output, 409, "Conflict", "Bundle manifest not yet imported")
            return
        }
        val contentLen = head.headers["content-length"]?.toIntOrNull()
        if (contentLen == null || contentLen <= 0 || contentLen > ChatProtocolConstants.MAX_TRANSFER_DELTA_BYTES) {
            sendSimpleHttpResponse(output, 413, "Payload Too Large", "Invalid delta payload size")
            return
        }
        try {
            socket.soTimeout = 10_000
            val bodyBytes = ByteArray(contentLen)
            DataInputStream(input).readFully(bodyBytes)
            val delta = gson.fromJson(String(bodyBytes, StandardCharsets.UTF_8), TransferDeltaBundle::class.java)
                ?: throw IllegalArgumentException("Corrupt delta bundle")
            if (delta.offerId != stagingOfferId || delta.transferEpoch != stagingTransferEpoch) {
                sendSimpleHttpResponse(output, 409, "Conflict", "Delta offerId/epoch mismatch")
                return
            }

            val result = spillStore.applyTransferDelta(delta, expectedManifestSha)
            val purgedMediaCount = if (result.purgedMediaIds.isNotEmpty()) {
                mediaStore.purgeMediaIds(result.purgedMediaIds)
            } else {
                0
            }

            applyTransferredSecurityPolicy(
                pinPolicy = manifest.pinPolicy,
                requireApproval = manifest.requireApproval,
                mutedPeerIds = delta.mutedPeerIds,
                bannedIps = delta.bannedIps,
                previouslyMutedPeerIds = manifest.mutedPeerIds
            )

            // Merge roster and mint one signed single-use reconnectTicket per peer.
            val mergedRoster = LinkedHashMap<String, TransferRosterEntry>()
            manifest.roster.forEach { if (it.peerId.isNotBlank()) mergedRoster[it.peerId] = it }
            delta.rosterUpdates.forEach { if (it.peerId.isNotBlank()) mergedRoster[it.peerId] = it }

            activeTicketEpoch = delta.transferEpoch
            val ticketsByPeer = LinkedHashMap<String, String>()
            for ((peerId, entry) in mergedRoster) {
                ticketsByPeer[peerId] = mintSignedReconnectTicket(entry, delta.transferEpoch)
                advancePeerIdSeqIfNeeded(peerId)
            }

            // One-time transferToken burned immediately upon delta commit.
            stagingTransferToken = ""
            stagingUsedNonces.clear()
            stagingDeltaCommitted = true

            val ack = TransferDeltaAck(
                ok = true,
                offerId = delta.offerId,
                transferEpoch = delta.transferEpoch,
                finalLastSeq = result.finalLastSeq,
                manifestSha256 = expectedManifestSha,
                droppedMediaCount = importedDroppedMediaCount,
                droppedMediaBytes = importedDroppedMediaBytes,
                newEndpointUrl = "http://${config.bindAddress}:$boundPort",
                newPort = boundPort,
                newRoomToken = security.sessionToken,
                newTransportPublicKey = transportPublicKeyBase64(),
                reconnectTickets = ticketsByPeer
            )
            System.err.println(
                "[ChatTransfer] delta-applied offer=${delta.offerId} epoch=${delta.transferEpoch} " +
                    "finalLastSeq=${result.finalLastSeq} new=${result.appliedNewCount} edits=${result.appliedEditCount} " +
                    "purgedMsgs=${result.appliedHardDeleteCount} purgedMedia=$purgedMediaCount tickets=${ticketsByPeer.size}"
            )
            sendJsonResponse(output, 200, "OK", gson.toJson(ack).toByteArray(StandardCharsets.UTF_8))
        } catch (e: SecurityException) {
            sendSimpleHttpResponse(output, 400, "Bad Request", e.message ?: "Integrity check failed")
        } catch (e: Exception) {
            sendSimpleHttpResponse(output, 400, "Bad Request", e.message ?: "Delta apply failed")
        }
    }

    private data class SimpleHttpResponse(
        val code: Int,
        val headers: Map<String, String>,
        val body: ByteArray
    ) {
        fun header(name: String): String? = headers[name.lowercase()]
    }

    private fun executeSignedGet(baseUrl: String, path: String, token: String, epoch: Long): SimpleHttpResponse {
        val conn = (URL("$baseUrl$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 3_000
            readTimeout = 10_000
            useCaches = false
            signTransferHeaders(token, epoch, "GET", path).forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { readBoundedBytes(it, ChatProtocolConstants.MAX_TRANSFER_DELTA_BYTES) } ?: ByteArray(0)
            val hdrs = conn.headerFields.entries
                .filter { it.key != null && it.value.isNotEmpty() }
                .associate { it.key.lowercase() to it.value.first() }
            SimpleHttpResponse(code = code, headers = hdrs, body = body)
        } finally {
            conn.disconnect()
        }
    }

    private fun <T> streamSignedGet(
        baseUrl: String,
        path: String,
        token: String,
        epoch: Long,
        consumer: (InputStream) -> T
    ): T {
        val conn = (URL("$baseUrl$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 3_000
            readTimeout = 30_000
            useCaches = false
            signTransferHeaders(token, epoch, "GET", path).forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Transfer stream $path failed (HTTP $code)")
            }
            conn.inputStream.use { input -> consumer(input) }
        } finally {
            conn.disconnect()
        }
    }

    private fun executeSignedPostJson(
        baseUrl: String,
        path: String,
        token: String,
        epoch: Long,
        jsonBody: String
    ): SimpleHttpResponse {
        val bodyBytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
        val conn = (URL("$baseUrl$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 3_000
            readTimeout = 10_000
            useCaches = false
            setFixedLengthStreamingMode(bodyBytes.size)
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            signTransferHeaders(token, epoch, "POST", path).forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            conn.outputStream.use { it.write(bodyBytes); it.flush() }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { readBoundedBytes(it, ChatProtocolConstants.MAX_TRANSFER_DELTA_BYTES) } ?: ByteArray(0)
            val hdrs = conn.headerFields.entries
                .filter { it.key != null && it.value.isNotEmpty() }
                .associate { it.key.lowercase() to it.value.first() }
            SimpleHttpResponse(code = code, headers = hdrs, body = body)
        } finally {
            conn.disconnect()
        }
    }

    private fun sendJsonResponse(output: OutputStream, status: Int, reason: String, body: ByteArray) {
        val hdr = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        output.write(hdr.toByteArray(StandardCharsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) throw IOException("Transfer response exceeded limit: $maxBytes")
            out.write(buf, 0, read)
        }
        return out.toByteArray()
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
        val supportsChatTransfer: Boolean = false,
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

        /**
         * Validates transfer hosts strictly against RFC 1918 LAN / Tailscale CGNAT (`100.64/10`),
         * reusing [WatchPartyChatSecurity]'s private subnet classifiers.
         * Rejects `0.0.0.0`, unspecified/multicast, public IPs, and loopback-only external advertise.
         */
        fun validateTransferHost(candidateHostRaw: String, boundAddressRaw: String): Boolean {
            val candidateHost = candidateHostRaw.trim()
            val boundHost = boundAddressRaw.trim()
            if (candidateHost.isEmpty() || boundHost.isEmpty()) return false
            if (candidateHost == "0.0.0.0" || candidateHost == "::" || candidateHost == "::0") return false
            if (boundHost == "0.0.0.0" || boundHost == "::" || boundHost == "::0") return false

            val candidate = try { InetAddress.getByName(candidateHost) } catch (_: Exception) { return false }
            val bound = try { InetAddress.getByName(boundHost) } catch (_: Exception) { return false }
            if (candidate.isAnyLocalAddress || candidate.isMulticastAddress || bound.isAnyLocalAddress) return false
            if (candidate !is Inet4Address || bound !is Inet4Address) {
                return candidate.isLoopbackAddress && bound.isLoopbackAddress
            }
            if (bound.isLoopbackAddress) {
                return candidate.isLoopbackAddress
            }
            if (candidate.isLoopbackAddress) {
                // Reject loopback-only external advertise when bound on LAN or Tailscale.
                return false
            }
            if (WatchPartyChatSecurity.isPrivateLanIpv4(bound)) {
                if (!WatchPartyChatSecurity.isPrivateLanIpv4(candidate)) return false
                val cb = candidate.address
                val bb = bound.address
                return when (bb[0].toInt() and 0xFF) {
                    192 -> cb[0] == bb[0] && cb[1] == bb[1]
                    172 -> cb[0] == bb[0] && ((cb[1].toInt() and 0xFF) in 16..31)
                    10 -> cb[0] == bb[0]
                    else -> false
                }
            }
            if (WatchPartyChatSecurity.isTailscaleCgnatIpv4(bound)) {
                return WatchPartyChatSecurity.isTailscaleCgnatIpv4(candidate)
            }
            return false
        }

        fun validateTransferEndpointUrl(urlRaw: String, boundAddressRaw: String): URI? {
            return try {
                val uri = URI(urlRaw.trim())
                if (!uri.scheme.equals("http", ignoreCase = true) && !uri.scheme.equals("ws", ignoreCase = true)) {
                    return null
                }
                if (uri.userInfo != null) return null
                val host = uri.host?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                if (uri.port !in 1..65535) return null
                if (!validateTransferHost(host, boundAddressRaw)) return null
                uri
            } catch (_: Exception) {
                null
            }
        }

        internal fun signTransferHeaders(
            token: String,
            epoch: Long,
            method: String,
            path: String,
            nowMs: Long = System.currentTimeMillis()
        ): Map<String, String> {
            val nonce = WatchPartyChatCrypto.generateRandomToken(16)
            val payload = "${method.uppercase()}:$path:$nowMs:$nonce:$epoch".toByteArray(StandardCharsets.UTF_8)
            val sig = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(WatchPartyChatCrypto.hmacSha256(token.toByteArray(StandardCharsets.UTF_8), payload))
            return linkedMapOf(
                "X-Transfer-Epoch" to epoch.toString(),
                "X-Transfer-Ts" to nowMs.toString(),
                "X-Transfer-Nonce" to nonce,
                "X-Transfer-Sig" to sig
            )
        }

        private fun verifyTransferHmac(
            head: HttpRequestHead,
            path: String,
            expectedToken: String,
            expectedEpoch: Long,
            usedNonces: ConcurrentHashMap<String, Long>,
            nowMs: Long = System.currentTimeMillis()
        ): Boolean {
            if (expectedToken.isBlank() || expectedEpoch <= 0L) return false
            val epoch = head.headers["x-transfer-epoch"]?.toLongOrNull() ?: return false
            if (epoch != expectedEpoch) return false
            val ts = head.headers["x-transfer-ts"]?.toLongOrNull() ?: return false
            if (kotlin.math.abs(nowMs - ts) > ChatProtocolConstants.TRANSFER_AUTH_CLOCK_SKEW_MS) return false
            val nonce = head.headers["x-transfer-nonce"]?.trim().orEmpty()
            if (nonce.length !in 8..128) return false
            val sig = head.headers["x-transfer-sig"]?.trim().orEmpty()
            if (sig.isEmpty()) return false

            val payload = "${head.method.uppercase()}:$path:$ts:$nonce:$epoch".toByteArray(StandardCharsets.UTF_8)
            val expectedSig = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(WatchPartyChatCrypto.hmacSha256(expectedToken.toByteArray(StandardCharsets.UTF_8), payload))
            if (!WatchPartyChatCrypto.constantTimeEquals(expectedSig, sig)) return false

            val expiryCutoff = nowMs - (2L * ChatProtocolConstants.TRANSFER_AUTH_CLOCK_SKEW_MS)
            usedNonces.entries.removeIf { (_, seenAt) -> seenAt < expiryCutoff }
            return usedNonces.putIfAbsent(nonce, nowMs) == null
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
