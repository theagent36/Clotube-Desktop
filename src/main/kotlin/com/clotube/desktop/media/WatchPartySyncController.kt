package com.clotube.desktop.media

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Bidirectional LAN WebSocket (RFC 6455) control-plane controller for Watch Together.
 *
 * Uses pure JDK sockets so zero external dependencies or Gradle edits are required.
 *
 * Protocol messages (compact JSON, ~100-200 bytes):
 * - `PLAY` / `PAUSE`: `{"type":"PAUSE","posMs":1423500,"seq":12,"origin":"guest"}`
 * - `SEEK`: `{"type":"SEEK","posMs":1800000,"seq":13,"origin":"guest"}`
 * - `BUFFERING` / `READY`: `{"type":"READY","posMs":1800000,"seq":13,"origin":"host"}`
 * - `HEARTBEAT`: `{"type":"HEARTBEAT","posMs":1425600,"isPlaying":true,"seq":13,"ts":...}`
 * - `JOIN_STATE`: initial live playback snapshot sent to a Guest immediately on upgrade.
 *
 * Safeguards:
 * - Constant-time session token validation matching [LanShareServer]'s `sessionToken`.
 * - Host-authoritative monotonically increasing `seq` numbers.
 * - Echo-loop guard (`runApplyingRemoteAction`) so remote playback commands never ping-pong.
 * - Seek-drag filtering (only final seeks emit) and ready-gate resume after synced seeks.
 * - Drift-tolerance reconciliation (default `1800 ms`) with cooldown.
 * - Strict frame size caps, header caps, bounded peer count, and clean daemon shutdown.
 */
data class WatchPartyMediaMetadata(
    val title: String = "",
    val durationMs: Long = 0L,
    val releaseYear: String = "",
    val genre: String = "",
    val director: String = "",
    val imdbRating: String = "",
    val imdbVoteCount: String = "",
    val plotSummary: String = "",
    val logoUrl: String = ""
) {
    fun hasAnyField(): Boolean =
        title.isNotBlank() ||
            durationMs > 0L ||
            releaseYear.isNotBlank() ||
            genre.isNotBlank() ||
            director.isNotBlank() ||
            imdbRating.isNotBlank() ||
            imdbVoteCount.isNotBlank() ||
            plotSummary.isNotBlank() ||
            logoUrl.isNotBlank()

    fun sanitized(): WatchPartyMediaMetadata {
        return copy(
            title = title.trim().take(240),
            durationMs = maxOf(0L, durationMs),
            releaseYear = releaseYear.trim().take(16),
            genre = genre.trim().take(180),
            director = director.trim().take(180),
            imdbRating = imdbRating.trim().take(16),
            imdbVoteCount = imdbVoteCount.trim().take(32),
            plotSummary = plotSummary.trim().take(MAX_PLOT_SUMMARY_CHARS),
            logoUrl = sanitizePublicHttpUrl(logoUrl)
        )
    }

    fun mergeWith(update: WatchPartyMediaMetadata): WatchPartyMediaMetadata {
        val clean = update.sanitized()
        val incomingRealTitle = clean.title.takeIf { it.isNotBlank() && !isPlaceholderWatchPartyTitle(it) }
        val mergedTitle = incomingRealTitle
            ?: title.takeIf { it.isNotBlank() && !isPlaceholderWatchPartyTitle(it) }
            ?: clean.title.ifBlank { title }
        return WatchPartyMediaMetadata(
            title = mergedTitle,
            durationMs = if (clean.durationMs > 0L) clean.durationMs else durationMs,
            releaseYear = clean.releaseYear.ifBlank { releaseYear },
            genre = clean.genre.ifBlank { genre },
            director = clean.director.ifBlank { director },
            imdbRating = clean.imdbRating.ifBlank { imdbRating },
            imdbVoteCount = clean.imdbVoteCount.ifBlank { imdbVoteCount },
            plotSummary = clean.plotSummary.ifBlank { plotSummary },
            logoUrl = clean.logoUrl.ifBlank { logoUrl }
        )
    }

    companion object {
        const val MAX_PLOT_SUMMARY_CHARS = 1600

        fun isPlaceholderWatchPartyTitle(value: String): Boolean {
            val norm = value.trim()
            return norm.equals("Watch Party Stream", ignoreCase = true) ||
                norm.equals("Watch Party", ignoreCase = true)
        }

        fun sanitizePublicHttpUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.length > 1024) return ""
            val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return ""
            val scheme = uri.scheme?.lowercase() ?: return ""
            if (scheme != "http" && scheme != "https") return ""
            val host = uri.host?.lowercase() ?: return ""
            if (host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]") return ""
            if (host.startsWith("127.")) return ""
            if (host.contains("googleapis.com") || host.contains("drive.google.com")) return ""
            if (trimmed.contains("access_token=", ignoreCase = true) || trimmed.contains("token=", ignoreCase = true)) {
                return ""
            }
            return trimmed
        }
    }
}

class WatchPartySyncController(
    private val listener: Listener,
    private val stateProvider: () -> PlaybackSnapshot,
    private val driftToleranceMs: Long = DEFAULT_HARD_SEEK_DRIFT_MS,
    private val heartbeatIntervalMs: Long = DEFAULT_HEARTBEAT_INTERVAL_MS,
    private val onMetadataUpdated: ((WatchPartyMediaMetadata) -> Unit)? = null,
    private val onHostClosedSession: ((reason: String) -> Unit)? = null
) : AutoCloseable {

    init {
        require(driftToleranceMs >= 500L) { "driftToleranceMs must be >= 500, got $driftToleranceMs" }
        require(heartbeatIntervalMs >= 500L) { "heartbeatIntervalMs must be >= 500, got $heartbeatIntervalMs" }
    }

    enum class Role { NONE, HOST, GUEST }

    enum class MessageType {
        JOIN_STATE,
        PLAY,
        PAUSE,
        SEEK,
        BUFFERING,
        READY,
        HEARTBEAT,
        REQUEST_SYNC,
        SYNC_SNAPSHOT,
        META_UPDATE,
        MEDIA_SWITCH,
        SESSION_ENDED,
        VIEWER_JOINED,
        VIEWER_LEFT,
        CHAT_ANNOUNCE,
        CHAT_ANNOUNCE_REJECTED,
        CHAT_UNANNOUNCE,
        CHAT_JOIN_REQUEST,
        CHAT_JOIN_GRANT
    }

    data class OpenChatAnnouncement(
        val chatSessionId: String,
        val roomTitle: String,
        val hostPeerId: String,
        val hostDisplayName: String,
        val requirePin: Boolean = false
    )

    data class PlaybackSnapshot(
        val posMs: Long,
        val isPlaying: Boolean,
        val isBuffering: Boolean = false,
        val isScrubbing: Boolean = false,
        val isFrameReady: Boolean = true,
        val baseRate: Float = 1.0f,
        val durationMs: Long = 0L,
        val lastTrackSwitchEpochMs: Long = 0L
    )

    data class SyncMessage(
        val type: MessageType,
        val posMs: Long,
        val seq: Long = 0L,
        val origin: String = "",
        val isPlaying: Boolean? = null,
        val ts: Long = System.currentTimeMillis(),
        val clientEchoTs: Long = 0L,
        val durationMs: Long = 0L,
        val clientTs: Long = 0L,
        val forceSeek: Boolean = false,
        val metadata: WatchPartyMediaMetadata? = null,
        val reason: String = "",
        val playStateSeq: Long = 0L,
        val viewerName: String = "",
        val peerId: String = "",
        val mediaEpoch: Long = 0L,
        val mediaKind: String = "",
        val chatSessionId: String = "",
        val chatRoomTitle: String = "",
        val requirePin: Boolean = false,
        val reqId: String = "",
        val targetPeerId: String = "",
        val clientPubKey: String = "",
        val serverPubKey: String = "",
        val encIv: String = "",
        val encPayload: String = "",
        val error: String = ""
    )

    interface Listener {
        fun onJoinState(posMs: Long, isPlaying: Boolean, seq: Long) {}
        fun onJoinMediaContext(mediaEpoch: Long, mediaKind: String, metadata: WatchPartyMediaMetadata?) {}
        fun onMediaSwitch(
            mediaEpoch: Long,
            mediaKind: String,
            metadata: WatchPartyMediaMetadata,
            posMs: Long,
            isPlaying: Boolean,
            seq: Long
        ) {}
        fun onRemotePlay(posMs: Long, seq: Long, origin: String) {}
        fun onRemotePause(posMs: Long, seq: Long, origin: String) {}
        fun onRemoteSeek(posMs: Long, seq: Long, origin: String) {}
        fun onRemoteBuffering(posMs: Long, seq: Long, origin: String) {}
        fun onRemoteReady(posMs: Long, seq: Long, origin: String) {}
        fun onAdjustPlaybackRate(rate: Float) {}
        fun onDriftCorrection(targetPosMs: Long, hostIsPlaying: Boolean, driftMs: Long) {}
        fun onPeerCountChanged(connectedGuests: Int) {}
        fun onViewerJoined(viewerName: String, peerId: String) {}
        fun onViewerLeft(viewerName: String, peerId: String) {}
        fun onViewerAction(viewerName: String, action: String, posMs: Long, peerId: String) {}
        fun onOpenChatAnnounced(announcement: OpenChatAnnouncement) {}
        fun onOpenChatUnannounced(chatSessionId: String) {}
        fun onOpenChatAnnounceRejected(existingAnnouncement: OpenChatAnnouncement?, reason: String) {}
        fun onOpenChatJoinRequest(
            chatSessionId: String,
            reqId: String,
            requesterPeerId: String,
            requesterName: String,
            clientPubKey: String
        ) {}
        fun onOpenChatJoinGrant(
            chatSessionId: String,
            reqId: String,
            serverPubKey: String,
            encIv: String,
            encPayload: String,
            error: String
        ) {}
        fun onDisconnected(reason: String) {}
    }

    data class WatchPartyParticipant(
        val peerId: String,
        val viewerName: String,
        val isHost: Boolean,
        val accountUsername: String = viewerName
    )

    data class HostEndpoint(
        val bindAddress: String,
        val port: Int,
        val syncUrl: String
    )

    private class WsConnection(
        val id: String,
        val socket: Socket,
        val input: BufferedInputStream,
        val output: BufferedOutputStream,
        val isServerSide: Boolean,
        @Volatile var viewerName: String = DEFAULT_VIEWER_NAME,
        @Volatile var accountUsername: String = DEFAULT_VIEWER_NAME
    ) : AutoCloseable {
        val writeLock = Any()
        val closed = AtomicBoolean(false)
        @Volatile
        var lastReadySeq: Long = -1L

        fun sendText(payload: String): Boolean {
            if (closed.get()) return false
            val bytes = payload.toByteArray(Charsets.UTF_8)
            return writeFrame(OPCODE_TEXT, bytes)
        }

        fun sendPong(payload: ByteArray): Boolean {
            if (closed.get() || payload.size > MAX_CONTROL_PAYLOAD_BYTES) return false
            return writeFrame(OPCODE_PONG, payload)
        }

        fun sendPing(): Boolean {
            if (closed.get()) return false
            return writeFrame(OPCODE_PING, EMPTY_BYTES)
        }

        fun writeFrame(opcode: Int, payload: ByteArray): Boolean {
            if (closed.get()) return false
            val maskOutput = !isServerSide
            val len = payload.size
            if (len > MAX_FRAME_BYTES) return false

            return try {
                synchronized(writeLock) {
                    if (closed.get()) return false
                    output.write(0x80 or (opcode and 0x0F))
                    val maskBit = if (maskOutput) 0x80 else 0x00
                    when {
                        len <= 125 -> output.write(maskBit or len)
                        len <= 65535 -> {
                            output.write(maskBit or 126)
                            output.write((len ushr 8) and 0xFF)
                            output.write(len and 0xFF)
                        }
                        else -> {
                            output.write(maskBit or 127)
                            val longLen = len.toLong()
                            for (shift in 56 downTo 0 step 8) {
                                output.write(((longLen ushr shift) and 0xFFL).toInt())
                            }
                        }
                    }
                    if (maskOutput) {
                        val maskKey = ByteArray(4)
                        FRAME_RANDOM.nextBytes(maskKey)
                        output.write(maskKey)
                        if (len > 0) {
                            val masked = ByteArray(len)
                            for (i in 0 until len) {
                                masked[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                            }
                            output.write(masked)
                        }
                    } else if (len > 0) {
                        output.write(payload)
                    }
                    output.flush()
                }
                true
            } catch (_: IOException) {
                close()
                false
            }
        }

        fun readFrame(): Pair<Int, ByteArray>? {
            val b0 = input.read()
            if (b0 == -1) return null
            val b1 = input.read()
            if (b1 == -1) return null

            // Reject RSV bits (no negotiated extensions) and unexpected fragmentation.
            val fin = (b0 and 0x80) != 0
            val rsv = b0 and 0x70
            val opcode = b0 and 0x0F
            if (rsv != 0 || !fin) {
                sendCloseAndDrop(1002)
                return null
            }

            val masked = (b1 and 0x80) != 0
            // RFC 6455: client->server frames MUST be masked; server->client MUST NOT be masked.
            if (isServerSide && !masked) {
                sendCloseAndDrop(1002)
                return null
            }
            if (!isServerSide && masked) {
                sendCloseAndDrop(1002)
                return null
            }

            var payloadLen = (b1 and 0x7F).toLong()
            if (payloadLen == 126L) {
                val hi = input.read()
                val lo = input.read()
                if (hi == -1 || lo == -1) return null
                payloadLen = ((hi shl 8) or lo).toLong()
            } else if (payloadLen == 127L) {
                payloadLen = 0L
                for (i in 0 until 8) {
                    val v = input.read()
                    if (v == -1) return null
                    payloadLen = (payloadLen shl 8) or v.toLong()
                }
                if (payloadLen < 0L) {
                    sendCloseAndDrop(1002)
                    return null
                }
            }

            val isControl = opcode >= 0x08
            if (isControl && payloadLen > MAX_CONTROL_PAYLOAD_BYTES.toLong()) {
                sendCloseAndDrop(1002)
                return null
            }
            if (payloadLen > MAX_FRAME_BYTES.toLong()) {
                sendCloseAndDrop(1009)
                return null
            }

            val maskKey = if (masked) {
                val mk = ByteArray(4)
                if (!readFully(input, mk)) return null
                mk
            } else {
                EMPTY_BYTES
            }

            val payload = ByteArray(payloadLen.toInt())
            if (payload.isNotEmpty() && !readFully(input, payload)) return null
            if (masked) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                }
            }
            return opcode to payload
        }

        fun sendCloseAndDrop(code: Int) {
            if (!closed.get()) {
                val body = byteArrayOf(((code ushr 8) and 0xFF).toByte(), (code and 0xFF).toByte())
                writeFrame(OPCODE_CLOSE, body)
            }
            close()
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try { socket.close() } catch (_: Exception) {}
            try { input.close() } catch (_: Exception) {}
            try { output.close() } catch (_: Exception) {}
        }
    }

    private val lifecycleLock = Any()
    private val isApplyingRemoteAction = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    private val authoritativeSeq = AtomicLong(0L)
    private val lastAppliedSeq = AtomicLong(0L)
    private val lastDriftCorrectionAtMs = AtomicLong(0L)
    private val lastSeekSentAtMs = AtomicLong(0L)
    private val lastSeekSentPosMs = AtomicLong(-1L)
    private val peerCounter = AtomicLong(0L)

    // Guest-side PLL drift-correction state (purely monotonic RTT; zero wall-clock skew).
    private val syncRateLock = Any()
    private var currentNudgeMultiplier: Float = 1.0f
    private var rttEstimateMs: Double = 0.0
    private var lastRttProbeSentMonoMs: Long = 0L
    private var awaitingFirstFrameCatchUp: Boolean = false
    private var pendingJoinHostPosMs: Long = 0L
    private var pendingJoinHostIsPlaying: Boolean = false
    private var pendingJoinReceivedMonoMs: Long = 0L
    private var driftSuppressedUntilMonoMs: Long = 0L

    // Last Guest connection target for manual Resync reconnect when offline.
    @Volatile private var lastGuestHost: String? = null
    @Volatile private var lastGuestPort: Int = 0
    @Volatile private var lastGuestToken: String? = null
    @Volatile private var lastGuestSyncPath: String = SYNC_PATH
    @Volatile private var lastGuestViewerName: String = ""
    @Volatile private var lastGuestAccountUsername: String = ""
    @Volatile private var hostViewerName: String = ""
    @Volatile private var hostAccountUsername: String = ""
    private val reconnectInFlight = AtomicBoolean(false)
    private val sessionEndedByHost = AtomicBoolean(false)

    // Versioned play/pause state machine (strictly separated from heartbeat/seek seq).
    private val playStateLock = Any()
    @Volatile private var canonicalPlayStateSeq: Long = 0L
    @Volatile private var canonicalIsPlaying: Boolean = true
    @Volatile private var suppressLocalPlayPauseEmitUntilMs: Long = 0L
    private var lastAppliedPlayStateSeq: Long = 0L
    private var pendingLocalPlayState: Boolean? = null
    private var pendingLocalPlayStateSentAtMs: Long = 0L
    private var consecutivePlayStateMismatchCount: Int = 0

    // Safe public media metadata shared from Host to Guests (never contains Drive IDs or secrets).
    private val metadataLock = Any()
    private var sharedMetadata: WatchPartyMediaMetadata = WatchPartyMediaMetadata()
    private var guestReceivedMetadata: WatchPartyMediaMetadata = WatchPartyMediaMetadata()
    @Volatile private var currentMediaEpoch: Long = 1L
    @Volatile private var currentMediaKind: String = MEDIA_KIND_MOVIE

    // Active "open to Watch Party" chat announcement metadata (never stores invite tokens or E2EE keys).
    private val openChatLock = Any()
    @Volatile private var activeOpenChat: OpenChatAnnouncement? = null

    // Ready-gate state (Host side only, guarded by readyGateLock).
    private val readyGateLock = Any()
    private var pendingReadySeq: Long = -1L
    private var pendingReadyPosMs: Long = 0L
    private var pendingReadyShouldResume: Boolean = false
    private var pendingReadyDeadlineMs: Long = 0L
    private var hostReadySeq: Long = -1L

    // Host-side post-seek timestamp anchor so stale pre-seek LibVLC/libmpv reads never
    // leak into HEARTBEAT / PLAY / PAUSE / REQUEST_SYNC broadcasts (fixes forward jump on seek-back).
    private val hostSeekLock = Any()
    private var lastHostSeekTargetMs: Long = -1L
    private var lastHostSeekFromMs: Long = -1L
    private var lastHostSeekAtMonoMs: Long = 0L

    // Guest-side self identity & last local seek tracking so echoed SEEK broadcasts never
    // double-seek the sender's player back to the seek position 1-3 seconds later.
    @Volatile private var guestAssignedPeerId: String = ""
    @Volatile private var lastGuestLocalSeekPosMs: Long = -1L
    @Volatile private var lastGuestLocalSeekAtMonoMs: Long = 0L

    private val guestPeers = ConcurrentHashMap<String, WsConnection>()

    @Volatile
    private var role: Role = Role.NONE

    @Volatile
    private var expectedTokenBytes: ByteArray? = null

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var guestConnection: WsConnection? = null

    @Volatile
    private var workerExecutor: ExecutorService? = null

    @Volatile
    private var outboundExecutor: ExecutorService? = null

    @Volatile
    private var heartbeatExecutor: ScheduledExecutorService? = null

    @Volatile
    private var heartbeatTask: ScheduledFuture<*>? = null

    @Volatile
    private var currentHostEndpoint: HostEndpoint? = null

    fun currentRole(): Role = role

    fun isRunning(): Boolean = running.get()

    fun currentHostEndpoint(): HostEndpoint? = currentHostEndpoint

    fun connectedGuestCount(): Int = guestPeers.size

    /**
     * Returns a deterministic snapshot of all participants currently in the Watch Party
     * (Host first, followed by connected Viewers ordered by display name and peer ID).
     */
    fun connectedParticipantsSnapshot(): List<WatchPartyParticipant> {
        if (role != Role.HOST) return emptyList()
        val hostEntry = WatchPartyParticipant(
            peerId = ORIGIN_HOST,
            viewerName = sanitizeViewerName(hostViewerName, fallback = DEFAULT_HOST_NAME),
            isHost = true,
            accountUsername = sanitizeViewerName(
                hostAccountUsername,
                fallback = sanitizeViewerName(hostViewerName, fallback = DEFAULT_HOST_NAME)
            )
        )
        val viewers = guestPeers.values
            .filter { !it.closed.get() }
            .map { peer ->
                WatchPartyParticipant(
                    peerId = peer.id,
                    viewerName = sanitizeViewerName(peer.viewerName),
                    isHost = false,
                    accountUsername = sanitizeViewerName(
                        peer.accountUsername,
                        fallback = sanitizeViewerName(peer.viewerName)
                    )
                )
            }
            .sortedWith(compareBy<WatchPartyParticipant> { it.viewerName.lowercase() }.thenBy { it.peerId })
        return listOf(hostEntry) + viewers
    }

    fun currentSeq(): Long = if (role == Role.HOST) authoritativeSeq.get() else lastAppliedSeq.get()

    fun currentMediaEpoch(): Long = currentMediaEpoch

    fun currentMediaKind(): String = currentMediaKind

    fun currentLocalPeerId(): String = if (role == Role.HOST) ORIGIN_HOST else guestAssignedPeerId

    fun currentOpenChatAnnouncement(): OpenChatAnnouncement? = synchronized(openChatLock) { activeOpenChat }

    /**
     * Announces an open party chat (metadata only — never invite token or E2EE room key).
     * Enforces **first-wins**: if another peer already holds the open-chat slot, returns `false`
     * on Host (or emits `CHAT_ANNOUNCE_REJECTED` back to Guest).
     */
    fun announceOpenChat(
        chatSessionId: String,
        roomTitle: String,
        requirePin: Boolean
    ): Boolean {
        if (!running.get()) return false
        val safeSessionId = sanitizeChatSessionId(chatSessionId)
        if (safeSessionId.isEmpty()) return false
        val safeTitle = sanitizeChatRoomTitle(roomTitle)

        return when (role) {
            Role.HOST -> {
                val hostDisplay = sanitizeViewerName(hostViewerName, fallback = DEFAULT_HOST_NAME)
                val (accepted, result) = tryRegisterOpenChat(
                    ownerPeerId = ORIGIN_HOST,
                    ownerDisplayName = hostDisplay,
                    chatSessionId = safeSessionId,
                    roomTitle = safeTitle,
                    requirePin = requirePin
                )
                if (accepted) {
                    broadcastToGuestsAsync(
                        msg = SyncMessage(
                            type = MessageType.CHAT_ANNOUNCE,
                            posMs = 0L,
                            origin = ORIGIN_HOST,
                            viewerName = result.hostDisplayName,
                            peerId = result.hostPeerId,
                            chatSessionId = result.chatSessionId,
                            chatRoomTitle = result.roomTitle,
                            requirePin = result.requirePin
                        )
                    )
                    true
                } else {
                    listener.onOpenChatAnnounceRejected(result, REASON_ALREADY_ACTIVE)
                    false
                }
            }
            Role.GUEST -> {
                sendToHostAsync(
                    SyncMessage(
                        type = MessageType.CHAT_ANNOUNCE,
                        posMs = 0L,
                        origin = ORIGIN_GUEST,
                        chatSessionId = safeSessionId,
                        chatRoomTitle = safeTitle,
                        requirePin = requirePin
                    )
                )
                true
            }
            Role.NONE -> false
        }
    }

    /**
     * Withdraws an active open party chat owned by this peer.
     */
    fun unannounceOpenChat(chatSessionId: String) {
        if (!running.get()) return
        val safeSessionId = sanitizeChatSessionId(chatSessionId)
        if (safeSessionId.isEmpty()) return

        when (role) {
            Role.HOST -> {
                val cleared = synchronized(openChatLock) {
                    val cur = activeOpenChat
                    if (cur != null && cur.hostPeerId == ORIGIN_HOST && cur.chatSessionId == safeSessionId) {
                        activeOpenChat = null
                        cur
                    } else {
                        null
                    }
                }
                if (cleared != null) {
                    broadcastToGuestsAsync(
                        msg = SyncMessage(
                            type = MessageType.CHAT_UNANNOUNCE,
                            posMs = 0L,
                            origin = ORIGIN_HOST,
                            peerId = ORIGIN_HOST,
                            chatSessionId = cleared.chatSessionId
                        )
                    )
                }
            }
            Role.GUEST -> {
                synchronized(openChatLock) {
                    val cur = activeOpenChat
                    if (cur != null && cur.chatSessionId == safeSessionId && cur.hostPeerId == guestAssignedPeerId) {
                        activeOpenChat = null
                    }
                }
                sendToHostAsync(
                    SyncMessage(
                        type = MessageType.CHAT_UNANNOUNCE,
                        posMs = 0L,
                        origin = ORIGIN_GUEST,
                        chatSessionId = safeSessionId
                    )
                )
            }
            Role.NONE -> Unit
        }
    }

    /**
     * Sends an ephemeral X25519 public key to the active chat host (relayed blindly by Host A)
     * so the chat host can return the invite URL sealed strictly for this requester.
     */
    fun requestOpenChatJoin(
        chatSessionId: String,
        reqId: String,
        clientPubKey: String
    ): Boolean {
        if (!running.get()) return false
        val safeSessionId = sanitizeChatSessionId(chatSessionId)
        val safeReqId = sanitizeRelayToken(reqId, MAX_RELAY_ID_CHARS)
        val safePub = clientPubKey.trim()
        if (safeSessionId.isEmpty() || safeReqId.isEmpty() || safePub.isEmpty() || safePub.length > MAX_PUBKEY_CHARS) {
            return false
        }

        return when (role) {
            Role.HOST -> {
                val active = synchronized(openChatLock) { activeOpenChat } ?: return false
                if (active.chatSessionId != safeSessionId || active.hostPeerId == ORIGIN_HOST) return false
                val targetPeer = guestPeers[active.hostPeerId] ?: return false
                val hostDisplay = sanitizeViewerName(hostViewerName, fallback = DEFAULT_HOST_NAME)
                sendToPeerAsync(
                    targetPeer,
                    SyncMessage(
                        type = MessageType.CHAT_JOIN_REQUEST,
                        posMs = 0L,
                        origin = ORIGIN_HOST,
                        viewerName = hostDisplay,
                        peerId = ORIGIN_HOST,
                        chatSessionId = safeSessionId,
                        reqId = safeReqId,
                        clientPubKey = safePub
                    )
                )
                true
            }
            Role.GUEST -> {
                sendToHostAsync(
                    SyncMessage(
                        type = MessageType.CHAT_JOIN_REQUEST,
                        posMs = 0L,
                        origin = ORIGIN_GUEST,
                        chatSessionId = safeSessionId,
                        reqId = safeReqId,
                        clientPubKey = safePub
                    )
                )
                true
            }
            Role.NONE -> false
        }
    }

    /**
     * Returns an X25519+AES-256-GCM sealed chat invite (or error) back to [targetPeerId]
     * strictly unicast via Host A.
     */
    fun sendOpenChatJoinGrant(
        chatSessionId: String,
        reqId: String,
        targetPeerId: String,
        serverPubKey: String,
        encIv: String,
        encPayload: String,
        error: String = ""
    ) {
        if (!running.get()) return
        val safeSessionId = sanitizeChatSessionId(chatSessionId)
        val safeReqId = sanitizeRelayToken(reqId, MAX_RELAY_ID_CHARS)
        val safeTarget = sanitizeRelayToken(targetPeerId, 64)
        val safePub = serverPubKey.trim().take(MAX_PUBKEY_CHARS)
        val safeIv = encIv.trim().take(MAX_ENC_IV_CHARS)
        val safePayload = encPayload.trim().take(MAX_ENC_PAYLOAD_CHARS)
        val safeError = error.trim().take(160)
        if (safeSessionId.isEmpty() || safeReqId.isEmpty() || safeTarget.isEmpty()) return

        val msg = SyncMessage(
            type = MessageType.CHAT_JOIN_GRANT,
            posMs = 0L,
            origin = if (role == Role.HOST) ORIGIN_HOST else ORIGIN_GUEST,
            chatSessionId = safeSessionId,
            reqId = safeReqId,
            targetPeerId = safeTarget,
            serverPubKey = safePub,
            encIv = safeIv,
            encPayload = safePayload,
            error = safeError
        )
        when (role) {
            Role.HOST -> {
                val targetPeer = guestPeers[safeTarget] ?: return
                sendToPeerAsync(targetPeer, msg)
            }
            Role.GUEST -> {
                sendToHostAsync(msg)
            }
            Role.NONE -> Unit
        }
    }

    private fun tryRegisterOpenChat(
        ownerPeerId: String,
        ownerDisplayName: String,
        chatSessionId: String,
        roomTitle: String,
        requirePin: Boolean
    ): Pair<Boolean, OpenChatAnnouncement> {
        return synchronized(openChatLock) {
            val current = activeOpenChat
            if (current == null || current.hostPeerId == ownerPeerId) {
                val next = OpenChatAnnouncement(
                    chatSessionId = chatSessionId,
                    roomTitle = roomTitle,
                    hostPeerId = ownerPeerId,
                    hostDisplayName = ownerDisplayName,
                    requirePin = requirePin
                )
                activeOpenChat = next
                true to next
            } else {
                false to current
            }
        }
    }

    /**
     * Executes [block] under the echo-loop guard so remote `play()` / `pause()` / `seek()`
     * callbacks do not emit another sync event back onto the LAN.
     */
    fun runApplyingRemoteAction(block: () -> Unit) {
        val previous = isApplyingRemoteAction.getAndSet(true)
        try {
            block()
        } finally {
            isApplyingRemoteAction.set(previous)
        }
    }

    /**
     * Starts the Host RFC 6455 WebSocket server bound to [bindAddress] on an ephemeral port.
     * Validates every incoming Guest connection against [sessionToken] in constant time.
     */
    fun startHost(
        bindAddress: String,
        sessionToken: String,
        port: Int = 0,
        initialMetadata: WatchPartyMediaMetadata? = null,
        hostViewerName: String = "",
        initialMediaEpoch: Long = 1L,
        initialMediaKind: String = MEDIA_KIND_MOVIE,
        hostAccountUsername: String = ""
    ): HostEndpoint? {
        require(bindAddress.isNotBlank()) { "bindAddress must not be blank" }
        require(sessionToken.isNotBlank()) { "sessionToken must not be blank" }

        synchronized(lifecycleLock) {
            stopLocked()

            var createdServer: ServerSocket? = null
            var createdWorkers: ExecutorService? = null
            var createdOutbound: ExecutorService? = null
            var createdHeartbeat: ScheduledExecutorService? = null

            return try {
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(bindAddress.trim(), port))
                }
                createdServer = ss

                val workers = newDaemonCachedPool("WatchPartySync-HostWorker")
                val outbound = newDaemonSingleExecutor("WatchPartySync-HostOutbound")
                val heartbeat = newDaemonScheduledExecutor("WatchPartySync-Heartbeat")
                createdWorkers = workers
                createdOutbound = outbound
                createdHeartbeat = heartbeat

                serverSocket = ss
                workerExecutor = workers
                outboundExecutor = outbound
                heartbeatExecutor = heartbeat
                expectedTokenBytes = sessionToken.toByteArray(Charsets.UTF_8)
                val cleanHostAccount = sanitizeViewerName(hostAccountUsername, fallback = "")
                val cleanHostDisplay = resolveDisplayName(hostViewerName, cleanHostAccount, fallback = "")
                this.hostAccountUsername = cleanHostAccount.ifEmpty { cleanHostDisplay }
                this.hostViewerName = cleanHostDisplay
                role = Role.HOST
                sessionEndedByHost.set(false)
                synchronized(metadataLock) {
                    sharedMetadata = initialMetadata?.sanitized() ?: WatchPartyMediaMetadata()
                    guestReceivedMetadata = WatchPartyMediaMetadata()
                }
                currentMediaEpoch = initialMediaEpoch.coerceAtLeast(1L)
                currentMediaKind = sanitizeMediaKind(initialMediaKind)
                authoritativeSeq.set(0L)
                lastAppliedSeq.set(0L)
                synchronized(playStateLock) {
                    canonicalPlayStateSeq = 0L
                    canonicalIsPlaying = stateProvider().isPlaying
                    lastAppliedPlayStateSeq = 0L
                    pendingLocalPlayState = null
                    pendingLocalPlayStateSentAtMs = 0L
                    consecutivePlayStateMismatchCount = 0
                    suppressLocalPlayPauseEmitUntilMs = 0L
                }
                resetReadyGate()
                running.set(true)

                val actualPort = ss.localPort
                val endpoint = HostEndpoint(
                    bindAddress = bindAddress.trim(),
                    port = actualPort,
                    syncUrl = "ws://${bindAddress.trim()}:$actualPort$SYNC_PATH"
                )
                currentHostEndpoint = endpoint

                workers.execute { acceptLoop(ss, workers) }
                heartbeatTask = heartbeat.scheduleAtFixedRate(
                    { onHostHeartbeatTick() },
                    heartbeatIntervalMs,
                    heartbeatIntervalMs,
                    TimeUnit.MILLISECONDS
                )

                println("[WatchPartySync] Host WebSocket listening on ${endpoint.syncUrl}")
                endpoint
            } catch (e: Exception) {
                try { createdServer?.close() } catch (_: Exception) {}
                try { createdWorkers?.shutdownNow() } catch (_: Exception) {}
                try { createdOutbound?.shutdownNow() } catch (_: Exception) {}
                try { createdHeartbeat?.shutdownNow() } catch (_: Exception) {}
                running.set(false)
                role = Role.NONE
                expectedTokenBytes = null
                currentHostEndpoint = null
                System.err.println("[WatchPartySync] Failed to start Host server: ${e.message}")
                null
            }
        }
    }

    /**
     * Connects as a Guest to the Host's RFC 6455 WebSocket endpoint using [sessionToken].
     */
    fun connectGuest(
        hostAddress: String,
        port: Int,
        sessionToken: String,
        syncPath: String = SYNC_PATH,
        viewerName: String = "",
        accountUsername: String = ""
    ): Boolean {
        require(hostAddress.isNotBlank()) { "hostAddress must not be blank" }
        require(port in 1..65535) { "port must be in 1..65535, got $port" }
        require(sessionToken.isNotBlank()) { "sessionToken must not be blank" }

        synchronized(lifecycleLock) {
            stopLocked()

            var socket: Socket? = null
            var workers: ExecutorService? = null
            var outbound: ExecutorService? = null

            return try {
                val normalizedPath = if (syncPath.startsWith("/")) syncPath else "/$syncPath"
                val cleanAccount = sanitizeViewerName(accountUsername, fallback = "")
                val cleanViewerName = sanitizeViewerName(viewerName, fallback = "")
                lastGuestHost = hostAddress.trim()
                lastGuestPort = port
                lastGuestToken = sessionToken
                lastGuestSyncPath = normalizedPath
                lastGuestViewerName = cleanViewerName
                lastGuestAccountUsername = cleanAccount
                val encodedToken = URLEncoder.encode(sessionToken, "UTF-8")
                val targetPath = buildString {
                    append(normalizedPath)
                    append("?token=").append(encodedToken)
                    if (cleanViewerName.isNotEmpty()) {
                        append("&name=").append(URLEncoder.encode(cleanViewerName, "UTF-8"))
                    }
                    if (cleanAccount.isNotEmpty()) {
                        append("&username=").append(URLEncoder.encode(cleanAccount, "UTF-8"))
                    }
                }
                val safeTarget = "${hostAddress.trim()}:$port$normalizedPath"
                println("[WatchPartySync] Guest connecting to ws://$safeTarget (attempt 1)")

                val s = Socket()
                socket = s
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(hostAddress.trim(), port), CONNECT_TIMEOUT_MS)
                s.soTimeout = HANDSHAKE_READ_TIMEOUT_MS

                val input = BufferedInputStream(s.getInputStream())
                val output = BufferedOutputStream(s.getOutputStream())
                val nonceBytes = ByteArray(16)
                FRAME_RANDOM.nextBytes(nonceBytes)
                val wsKey = Base64.getEncoder().encodeToString(nonceBytes)

                val request = buildString {
                    append("GET ").append(targetPath).append(" HTTP/1.1\r\n")
                    append("Host: ").append(hostAddress.trim()).append(':').append(port).append("\r\n")
                    append("Upgrade: websocket\r\n")
                    append("Connection: Upgrade\r\n")
                    append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
                    append("Sec-WebSocket-Version: 13\r\n")
                    append("\r\n")
                }
                output.write(request.toByteArray(Charsets.US_ASCII))
                output.flush()

                val handshake = readHttpHead(input) ?: throw IOException("Empty upgrade response")
                val statusLine = handshake.firstOrNull().orEmpty()
                if (!statusLine.startsWith("HTTP/1.1 101") && !statusLine.startsWith("HTTP/1.0 101")) {
                    println("[WatchPartySync] Guest upgrade rejected by $safeTarget: $statusLine")
                    throw IOException("Rejected upgrade: $statusLine")
                }
                println("[WatchPartySync] Guest upgrade status 101 from $safeTarget")
                val headers = parseHeaders(handshake.drop(1))
                val expectedAccept = computeAcceptKey(wsKey)
                val actualAccept = headers["sec-websocket-accept"]
                if (actualAccept == null ||
                    !MessageDigest.isEqual(
                        actualAccept.trim().toByteArray(Charsets.US_ASCII),
                        expectedAccept.toByteArray(Charsets.US_ASCII)
                    )
                ) {
                    println("[WatchPartySync] Guest upgrade failed: invalid Sec-WebSocket-Accept from $safeTarget")
                    throw IOException("Invalid Sec-WebSocket-Accept header")
                }

                s.soTimeout = SOCKET_READ_TIMEOUT_MS
                val conn = WsConnection(
                    id = "host",
                    socket = s,
                    input = input,
                    output = output,
                    isServerSide = false
                )
                workers = newDaemonSingleExecutor("WatchPartySync-GuestReader")
                outbound = newDaemonSingleExecutor("WatchPartySync-GuestOutbound")

                guestConnection = conn
                workerExecutor = workers
                outboundExecutor = outbound
                role = Role.GUEST
                sessionEndedByHost.set(false)
                synchronized(metadataLock) {
                    guestReceivedMetadata = WatchPartyMediaMetadata()
                }
                authoritativeSeq.set(0L)
                lastAppliedSeq.set(0L)
                lastDriftCorrectionAtMs.set(0L)
                synchronized(playStateLock) {
                    lastAppliedPlayStateSeq = 0L
                    pendingLocalPlayState = null
                    pendingLocalPlayStateSentAtMs = 0L
                    consecutivePlayStateMismatchCount = 0
                    suppressLocalPlayPauseEmitUntilMs = 0L
                }
                resetGuestDriftState(notifyReset = false)
                running.set(true)

                workers.execute { guestReadLoop(conn) }
                println("[WatchPartySync] Guest connected to Host WebSocket.")
                true
            } catch (e: Exception) {
                try { socket?.close() } catch (_: Exception) {}
                try { workers?.shutdownNow() } catch (_: Exception) {}
                try { outbound?.shutdownNow() } catch (_: Exception) {}
                guestConnection = null
                running.set(false)
                role = Role.NONE
                System.err.println("[WatchPartySync] Guest connection failed: ${e.message}")
                false
            }
        }
    }

    fun currentCanonicalIsPlaying(fallback: Boolean): Boolean {
        return if (role == Role.HOST && running.get()) canonicalIsPlaying else fallback
    }

    fun shouldSuppressPassivePlayPauseEmit(): Boolean {
        return isApplyingRemoteAction.get() || System.currentTimeMillis() < suppressLocalPlayPauseEmitUntilMs
    }

    private fun armRemotePlayPauseSuppression() {
        val until = System.currentTimeMillis() + REMOTE_PLAY_PAUSE_SUPPRESS_MS
        if (until > suppressLocalPlayPauseEmitUntilMs) {
            suppressLocalPlayPauseEmitUntilMs = until
        }
    }

    /**
     * Emits an explicit user-initiated `PLAY` or `PAUSE` transition.
     * Bypasses passive LibVLC callback echo suppression and drift/buffering cooldowns so rapid
     * back-to-back user toggles always win.
     */
    fun sendLocalPlayState(isPlaying: Boolean, posMs: Long) {
        if (!running.get()) return
        val safePos = maxOf(0L, posMs)
        val type = if (isPlaying) MessageType.PLAY else MessageType.PAUSE
        when (role) {
            Role.HOST -> {
                resetReadyGate()
                val actorName = sanitizeViewerName(hostViewerName, fallback = DEFAULT_HOST_NAME)
                val actorAccount = sanitizeViewerName(hostAccountUsername, fallback = actorName)
                val pSeq: Long
                val seq: Long
                synchronized(playStateLock) {
                    canonicalIsPlaying = isPlaying
                    canonicalPlayStateSeq += 1L
                    pSeq = canonicalPlayStateSeq
                    seq = authoritativeSeq.incrementAndGet()
                    println("[WatchPartySync] send ${type.name} user=$actorAccount display=$actorName seq=$pSeq pos=${safePos}ms")
                    broadcastToGuestsAsync(
                        SyncMessage(
                            type = type,
                            posMs = safePos,
                            seq = seq,
                            origin = ORIGIN_HOST,
                            isPlaying = isPlaying,
                            playStateSeq = pSeq,
                            viewerName = actorName,
                            peerId = ORIGIN_HOST
                        )
                    )
                }
                listener.onViewerAction(actorName, type.name, safePos, ORIGIN_HOST)
            }
            Role.GUEST -> {
                val now = System.currentTimeMillis()
                val curSeq: Long
                synchronized(playStateLock) {
                    pendingLocalPlayState = isPlaying
                    pendingLocalPlayStateSentAtMs = now
                    consecutivePlayStateMismatchCount = 0
                    curSeq = lastAppliedPlayStateSeq
                }
                resetGuestDriftState(notifyReset = true)
                println("[WatchPartySync] send ${type.name} seq=$curSeq pos=${safePos}ms")
                sendToHostAsync(
                    SyncMessage(
                        type = type,
                        posMs = safePos,
                        seq = 0L,
                        origin = ORIGIN_GUEST,
                        isPlaying = isPlaying,
                        playStateSeq = curSeq
                    )
                )
            }
            Role.NONE -> Unit
        }
    }

    fun sendPlay(posMs: Long) {
        if (shouldSuppressPassivePlayPauseEmit() || !running.get()) return
        sendLocalPlayState(isPlaying = true, posMs = posMs)
    }

    fun sendPause(posMs: Long) {
        if (shouldSuppressPassivePlayPauseEmit() || !running.get()) return
        sendLocalPlayState(isPlaying = false, posMs = posMs)
    }

    /**
     * Emits a `SEEK` command. Non-final scrubber drag events (`isFinal = false`) are dropped
     * so only thumb-release or `-10s`/`+10s` clicks propagate across the LAN.
     */
    fun sendSeek(posMs: Long, isFinal: Boolean = true, shouldResumeWhenReady: Boolean? = null) {
        if (!isFinal || isApplyingRemoteAction.get() || !running.get()) return
        val safePos = maxOf(0L, posMs)
        val now = System.currentTimeMillis()
        if (safePos == lastSeekSentPosMs.get() && now - lastSeekSentAtMs.get() < DUPLICATE_SEEK_WINDOW_MS) {
            return
        }
        lastSeekSentPosMs.set(safePos)
        lastSeekSentAtMs.set(now)

        when (role) {
            Role.HOST -> {
                val seq = authoritativeSeq.incrementAndGet()
                val snap = stateProvider()
                val resumeFlag = shouldResumeWhenReady ?: snap.isPlaying
                recordHostSeekTarget(targetPosMs = safePos, fromPosMs = snap.posMs)
                // Only arm the ready-gate when a caller explicitly requests ready-gated resume.
                // Normal seamless seeks must not leave an 8-second timer that replays PLAY(oldPos).
                if (shouldResumeWhenReady == true && guestPeers.isNotEmpty()) {
                    armReadyGate(seq, safePos, true)
                } else {
                    resetReadyGate()
                }
                val actorName = sanitizeViewerName(hostViewerName, fallback = DEFAULT_HOST_NAME)
                val actorAccount = sanitizeViewerName(hostAccountUsername, fallback = actorName)
                val msg = SyncMessage(
                    MessageType.SEEK,
                    safePos,
                    seq = seq,
                    origin = ORIGIN_HOST,
                    isPlaying = resumeFlag,
                    viewerName = actorName,
                    peerId = ORIGIN_HOST
                )
                println("[WatchPartySync] send SEEK user=$actorAccount display=$actorName pos=${safePos}ms")
                broadcastToGuestsAsync(msg)
                listener.onViewerAction(actorName, MessageType.SEEK.name, safePos, ORIGIN_HOST)
            }
            Role.GUEST -> {
                resetGuestDriftState(notifyReset = true)
                // Suppress drift correction immediately so any in-flight pre-seek Host HEARTBEAT
                // cannot snap the Guest back forward before the Host applies this seek.
                suppressDriftCorrectionFor(POST_SEEK_HOLDOFF_MS)
                lastGuestLocalSeekPosMs = safePos
                lastGuestLocalSeekAtMonoMs = monotonicNowMs()
                val msg = SyncMessage(
                    MessageType.SEEK,
                    safePos,
                    seq = 0L,
                    origin = ORIGIN_GUEST,
                    isPlaying = shouldResumeWhenReady ?: stateProvider().isPlaying
                )
                sendToHostAsync(msg)
            }
            Role.NONE -> Unit
        }
    }

    fun sendBuffering(posMs: Long) {
        if (isApplyingRemoteAction.get() || !running.get()) return
        val safePos = maxOf(0L, posMs)
        when (role) {
            Role.HOST -> {
                val msg = SyncMessage(
                    MessageType.BUFFERING,
                    safePos,
                    seq = authoritativeSeq.get(),
                    origin = ORIGIN_HOST
                )
                broadcastToGuestsAsync(msg)
            }
            Role.GUEST -> {
                resetGuestDriftState(notifyReset = true)
                val msg = SyncMessage(
                    MessageType.BUFFERING,
                    safePos,
                    seq = lastAppliedSeq.get(),
                    origin = ORIGIN_GUEST
                )
                sendToHostAsync(msg)
            }
            Role.NONE -> Unit
        }
    }

    fun sendReady(posMs: Long, seq: Long = currentSeq()) {
        if (!running.get()) return
        val safePos = maxOf(0L, posMs)
        when (role) {
            Role.HOST -> {
                val effectiveSeq = if (seq > 0L) seq else authoritativeSeq.get()
                synchronized(readyGateLock) {
                    if (effectiveSeq > hostReadySeq) hostReadySeq = effectiveSeq
                }
                broadcastToGuestsAsync(
                    SyncMessage(MessageType.READY, safePos, seq = effectiveSeq, origin = ORIGIN_HOST)
                )
                evaluateReadyGate()
            }
            Role.GUEST -> {
                val effectiveSeq = if (seq > 0L) seq else lastAppliedSeq.get()
                sendToHostAsync(
                    SyncMessage(MessageType.READY, safePos, seq = effectiveSeq, origin = ORIGIN_GUEST)
                )
            }
            Role.NONE -> Unit
        }
    }

    /**
     * Suppresses both Tier-1 rate nudging and Tier-2 hard seeks for [durationMs] (e.g., while
     * LibVLC flushes decoders during an audio or subtitle track switch) and restores `baseRate`
     * immediately so audio is never resampled mid-switch.
     */
    fun suppressDriftCorrectionFor(durationMs: Long = DEFAULT_TRACK_SWITCH_SUPPRESS_MS) {
        if (durationMs <= 0L) return
        val until = monotonicNowMs() + durationMs
        synchronized(syncRateLock) {
            if (until > driftSuppressedUntilMonoMs) {
                driftSuppressedUntilMonoMs = until
            }
        }
        if (role == Role.GUEST) {
            resetGuestDriftState(notifyReset = true)
        }
    }

    /**
     * Broadcasts an authoritative `SYNC_SNAPSHOT` (`forceSeek = true`) to all connected Guests
     * asynchronously on the outbound daemon executor so every viewer snaps cleanly to the
     * Host's live timestamp without pausing, seeking, or buffering the Host itself.
     *
     * Returns the number of connected Guest peers targeted at dispatch time.
     */
    fun syncAllGuests(posMs: Long, durationMs: Long, isPlaying: Boolean): Int {
        if (!running.get() || role != Role.HOST) return 0
        val targets = guestPeers.size
        if (targets <= 0) return 0
        val safePos = maxOf(0L, posMs)
        val safeDur = maxOf(0L, durationMs)
        val pSeq: Long
        synchronized(playStateLock) {
            canonicalIsPlaying = isPlaying
            canonicalPlayStateSeq += 1L
            pSeq = canonicalPlayStateSeq
        }
        val seq = authoritativeSeq.incrementAndGet()
        resetReadyGate()
        val snapshot = SyncMessage(
            type = MessageType.SYNC_SNAPSHOT,
            posMs = safePos,
            seq = seq,
            origin = ORIGIN_HOST,
            isPlaying = isPlaying,
            ts = System.currentTimeMillis(),
            durationMs = safeDur,
            forceSeek = true,
            playStateSeq = pSeq
        )
        println("[WatchPartySync] sync-all sent to $targets guest(s) pos=${safePos}ms playing=$isPlaying")
        broadcastToGuestsAsync(snapshot)
        return targets
    }

    /**
     * Transitions all connected Guests to a new movie/episode (or idle lobby) without ending
     * the Watch Party session or dropping peer connections.
     *
     * Replaces [sharedMetadata] completely so title/year/plot/logo from the previous media
     * item never leak into the next one.
     */
    fun switchHostMedia(
        mediaEpoch: Long,
        mediaKind: String,
        metadata: WatchPartyMediaMetadata,
        posMs: Long = 0L,
        isPlaying: Boolean = false
    ) {
        val safeEpoch = mediaEpoch.coerceAtLeast(1L)
        val safeKind = sanitizeMediaKind(mediaKind)
        val cleanMeta = if (safeKind == MEDIA_KIND_IDLE) WatchPartyMediaMetadata() else metadata.sanitized()
        val safePos = maxOf(0L, posMs)

        synchronized(metadataLock) {
            sharedMetadata = cleanMeta
        }
        currentMediaEpoch = safeEpoch
        currentMediaKind = safeKind
        lastSeekSentPosMs.set(-1L)
        lastSeekSentAtMs.set(0L)
        resetReadyGate()

        val pSeq: Long
        synchronized(playStateLock) {
            canonicalIsPlaying = isPlaying && safeKind != MEDIA_KIND_IDLE
            canonicalPlayStateSeq += 1L
            pSeq = canonicalPlayStateSeq
        }
        val seq = authoritativeSeq.incrementAndGet()

        if (!running.get() || role != Role.HOST || guestPeers.isEmpty()) return
        val msg = SyncMessage(
            type = MessageType.MEDIA_SWITCH,
            posMs = safePos,
            seq = seq,
            origin = ORIGIN_HOST,
            isPlaying = isPlaying && safeKind != MEDIA_KIND_IDLE,
            durationMs = maxOf(0L, cleanMeta.durationMs),
            metadata = cleanMeta.takeIf { it.hasAnyField() },
            playStateSeq = pSeq,
            mediaEpoch = safeEpoch,
            mediaKind = safeKind
        )
        println("[WatchPartySync] Host broadcasting MEDIA_SWITCH epoch=$safeEpoch kind=$safeKind title='${cleanMeta.title}' to ${guestPeers.size} guest(s)")
        broadcastToGuestsAsync(msg)
    }

    /**
     * Enters Host idle (lobby) mode while preserving all connected Guest peers and tokens.
     */
    fun enterHostIdle(mediaEpoch: Long) {
        switchHostMedia(
            mediaEpoch = mediaEpoch,
            mediaKind = MEDIA_KIND_IDLE,
            metadata = WatchPartyMediaMetadata(),
            posMs = 0L,
            isPlaying = false
        )
    }

    /**
     * Stores the latest sanitized public media metadata on the Host for future joining Guests
     * and asynchronously broadcasts a lightweight `META_UPDATE` message to connected Guests.
     */
    fun updateSharedMetadata(metadata: WatchPartyMediaMetadata) {
        if (currentMediaKind == MEDIA_KIND_IDLE) return
        val clean = metadata.sanitized()
        if (!clean.hasAnyField()) return
        val merged: WatchPartyMediaMetadata
        synchronized(metadataLock) {
            val updated = sharedMetadata.mergeWith(clean)
            if (updated == sharedMetadata) return
            sharedMetadata = updated
            merged = updated
        }
        if (!running.get() || role != Role.HOST || guestPeers.isEmpty()) return
        val snap = stateProvider()
        broadcastToGuestsAsync(
            SyncMessage(
                type = MessageType.META_UPDATE,
                posMs = maxOf(0L, snap.posMs),
                seq = authoritativeSeq.get(),
                origin = ORIGIN_HOST,
                durationMs = maxOf(0L, snap.durationMs.takeIf { it > 0L } ?: merged.durationMs),
                metadata = merged
            )
        )
    }

    /**
     * Guest-initiated manual resync. Requests an authoritative `SYNC_SNAPSHOT` from the Host
     * (or triggers an immediate reconnect if the WebSocket is currently offline).
     */
    fun requestResyncFromHost(): Boolean {
        if (sessionEndedByHost.get()) return false
        val activeConn = guestConnection
        val isOnline = running.get() && role == Role.GUEST && activeConn != null && !activeConn.closed.get()
        if (isOnline) {
            val clientMono = monotonicNowMs()
            println("[WatchPartySync] resync requested")
            sendToHostAsync(
                SyncMessage(
                    type = MessageType.REQUEST_SYNC,
                    posMs = maxOf(0L, stateProvider().posMs),
                    origin = ORIGIN_GUEST,
                    clientTs = clientMono
                )
            )
            return true
        }

        val host = lastGuestHost
        val port = lastGuestPort
        val token = lastGuestToken
        val path = lastGuestSyncPath
        val viewer = lastGuestViewerName
        val account = lastGuestAccountUsername
        if (host.isNullOrBlank() || port !in 1..65535 || token.isNullOrBlank()) {
            return false
        }
        if (!reconnectInFlight.compareAndSet(false, true)) return false
        println("[WatchPartySync] resync requested while offline -> reconnecting to $host:$port$path")
        Thread({
            try {
                connectGuest(
                    hostAddress = host,
                    port = port,
                    sessionToken = token,
                    syncPath = path,
                    viewerName = viewer,
                    accountUsername = account
                )
            } finally {
                reconnectInFlight.set(false)
            }
        }, "WatchPartySync-ResyncReconnect").apply {
            isDaemon = true
            start()
        }
        return true
    }

    /**
     * Clears any active temporary PLL rate nudge when the user manually selects a playback speed.
     */
    fun notifyUserPlaybackRateChanged(newBaseRate: Float) {
        synchronized(syncRateLock) {
            currentNudgeMultiplier = 1.0f
        }
        if (role == Role.GUEST && running.get()) {
            val safeRate = newBaseRate.coerceIn(0.5f, 2.0f)
            println("[WatchPartySync] user speed changed -> reset nudge (${formatRate(safeRate)}x)")
        }
    }

    /**
     * Triggers an immediate extrapolated catch-up evaluation once the Guest renders its first
     * frame after joining mid-movie so initial buffering lag does not stay baked in.
     */
    fun notifyFirstFrameRendered() {
        if (role != Role.GUEST || !running.get()) return
        val pendingPos: Long
        val pendingPlaying: Boolean
        val elapsedMs: Long
        synchronized(syncRateLock) {
            if (!awaitingFirstFrameCatchUp) return
            awaitingFirstFrameCatchUp = false
            pendingPos = pendingJoinHostPosMs
            pendingPlaying = pendingJoinHostIsPlaying
            elapsedMs = (monotonicNowMs() - pendingJoinReceivedMonoMs).coerceAtLeast(0L)
        }
        evaluateGuestDrift(
            hostPosMs = pendingPos,
            hostIsPlaying = pendingPlaying,
            elapsedSinceReceiptMs = elapsedMs,
            isJoinCatchUp = true
        )
    }

    /**
     * Gracefully broadcasts `SESSION_ENDED` to all connected Guests on a background daemon
     * thread (never blocking Compose UI/EDT), flushes TCP buffers for ~120 ms, and then
     * closes all peer sockets, listeners, and executors.
     */
    fun notifySessionEndedAndStop(reason: String = "host_closed") {
        val safeReason = reason.trim().ifBlank { "host_closed" }.take(64)
        val peersToNotify: List<WsConnection>
        val ss: ServerSocket?
        val hb: ScheduledExecutorService?
        val ob: ExecutorService?
        val wk: ExecutorService?
        val seq: Long

        synchronized(lifecycleLock) {
            val wasHost = (role == Role.HOST)
            if (!wasHost || guestPeers.isEmpty()) {
                stopLocked()
                return
            }
            running.set(false)
            role = Role.NONE
            expectedTokenBytes = null
            currentHostEndpoint = null
            synchronized(openChatLock) { activeOpenChat = null }
            resetReadyGate()

            try { heartbeatTask?.cancel(true) } catch (_: Exception) {}
            heartbeatTask = null

            ss = serverSocket
            serverSocket = null
            peersToNotify = guestPeers.values.toList()
            guestPeers.clear()

            hb = heartbeatExecutor
            heartbeatExecutor = null
            ob = outboundExecutor
            outboundExecutor = null
            wk = workerExecutor
            workerExecutor = null
            seq = authoritativeSeq.incrementAndGet()
        }

        if (ss != null) {
            try { ss.close() } catch (_: Exception) {}
        }
        hb?.shutdownNow()
        ob?.shutdownNow()

        val encoded = encodeMessage(
            SyncMessage(
                type = MessageType.SESSION_ENDED,
                posMs = 0L,
                seq = seq,
                origin = ORIGIN_HOST,
                ts = System.currentTimeMillis(),
                reason = safeReason
            )
        )
        println("[WatchPartySync] Host broadcasting SESSION_ENDED reason=$safeReason to ${peersToNotify.size} guest(s)")

        Thread({
            try {
                for (peer in peersToNotify) {
                    try { peer.sendText(encoded) } catch (_: Exception) {}
                }
                try {
                    Thread.sleep(SESSION_ENDED_FLUSH_DELAY_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            } finally {
                for (peer in peersToNotify) {
                    try { peer.sendCloseAndDrop(1000) } catch (_: Exception) { peer.close() }
                }
                wk?.shutdownNow()
            }
        }, "WatchPartySync-SessionEndedFlush").apply {
            isDaemon = true
            start()
        }
    }

    fun stop(broadcastEnd: Boolean = true) {
        if (broadcastEnd && role == Role.HOST && guestPeers.isNotEmpty()) {
            notifySessionEndedAndStop("host_closed")
            return
        }
        synchronized(lifecycleLock) {
            stopLocked()
        }
    }

    override fun close() {
        stop(broadcastEnd = true)
    }

    private fun stopLocked() {
        val wasGuest = (role == Role.GUEST)
        running.set(false)
        role = Role.NONE
        expectedTokenBytes = null
        currentHostEndpoint = null
        synchronized(openChatLock) { activeOpenChat = null }
        resetReadyGate()
        resetGuestDriftState(notifyReset = wasGuest)
        guestAssignedPeerId = ""
        lastGuestLocalSeekPosMs = -1L
        lastGuestLocalSeekAtMonoMs = 0L
        synchronized(hostSeekLock) {
            lastHostSeekTargetMs = -1L
            lastHostSeekFromMs = -1L
            lastHostSeekAtMonoMs = 0L
        }

        try { heartbeatTask?.cancel(true) } catch (_: Exception) {}
        heartbeatTask = null

        val ss = serverSocket
        serverSocket = null
        if (ss != null) {
            try { ss.close() } catch (_: Exception) {}
        }

        val guest = guestConnection
        guestConnection = null
        if (guest != null) {
            try { guest.sendCloseAndDrop(1000) } catch (_: Exception) { guest.close() }
        }

        for ((_, peer) in guestPeers) {
            try { peer.sendCloseAndDrop(1000) } catch (_: Exception) { peer.close() }
        }
        guestPeers.clear()

        val hb = heartbeatExecutor
        heartbeatExecutor = null
        hb?.shutdownNow()

        val ob = outboundExecutor
        outboundExecutor = null
        ob?.shutdownNow()

        val wk = workerExecutor
        workerExecutor = null
        wk?.shutdownNow()
    }

    private fun acceptLoop(ss: ServerSocket, workers: ExecutorService) {
        while (running.get() && !ss.isClosed && !Thread.currentThread().isInterrupted) {
            val client = try {
                ss.accept()
            } catch (_: IOException) {
                if (!running.get() || ss.isClosed) break
                continue
            }

            if (guestPeers.size >= MAX_GUEST_PEERS) {
                println("[WatchPartySync] Host rejected peer: max peers ($MAX_GUEST_PEERS) reached")
                try { client.close() } catch (_: Exception) {}
                continue
            }

            try {
                workers.execute { handleIncomingGuest(client) }
            } catch (_: Exception) {
                try { client.close() } catch (_: Exception) {}
                if (!running.get()) break
            }
        }
    }

    private fun handleIncomingGuest(socket: Socket) {
        var conn: WsConnection? = null
        var disconnectReason = "closed"
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = HANDSHAKE_READ_TIMEOUT_MS
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())

            val headLines = readHttpHead(input) ?: run {
                println("[WatchPartySync] Host rejected peer: 400 empty/oversized handshake")
                sendSimpleHttpError(output, 400, "Bad Request")
                socket.close()
                return
            }

            val requestLine = headLines.firstOrNull().orEmpty()
            val parts = requestLine.split(' ')
            if (parts.size < 3 || !parts[0].equals("GET", ignoreCase = true)) {
                println("[WatchPartySync] Host rejected peer: 405 method-not-allowed")
                sendSimpleHttpError(output, 405, "Method Not Allowed")
                socket.close()
                return
            }

            val rawTarget = parts[1]
            val path = rawTarget.substringBefore('?')
            val rawQuery = if (rawTarget.contains('?')) rawTarget.substringAfter('?') else ""
            if (path != SYNC_PATH) {
                println("[WatchPartySync] Host rejected peer: 404 invalid-path")
                sendSimpleHttpError(output, 404, "Not Found")
                socket.close()
                return
            }

            val headers = parseHeaders(headLines.drop(1))
            val expectedToken = expectedTokenBytes
            val providedToken = extractToken(rawQuery, headers)
            if (expectedToken == null ||
                providedToken.isNullOrEmpty() ||
                !MessageDigest.isEqual(providedToken.toByteArray(Charsets.UTF_8), expectedToken)
            ) {
                println("[WatchPartySync] Host rejected peer: 403 invalid-or-missing-token")
                sendSimpleHttpError(output, 403, "Forbidden")
                socket.close()
                return
            }

            val upgradeHeader = headers["upgrade"].orEmpty()
            val connectionHeader = headers["connection"].orEmpty()
            val versionHeader = headers["sec-websocket-version"].orEmpty().trim()
            val wsKey = headers["sec-websocket-key"].orEmpty().trim()

            if (!upgradeHeader.equals("websocket", ignoreCase = true) ||
                !connectionHeader.contains("upgrade", ignoreCase = true) ||
                versionHeader != "13" ||
                wsKey.isEmpty()
            ) {
                println("[WatchPartySync] Host rejected peer: 400 invalid-websocket-headers")
                sendSimpleHttpError(output, 400, "Bad Request")
                socket.close()
                return
            }

            val acceptKey = computeAcceptKey(wsKey)
            val response = buildString {
                append("HTTP/1.1 101 Switching Protocols\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Accept: ").append(acceptKey).append("\r\n")
                append("\r\n")
            }
            output.write(response.toByteArray(Charsets.US_ASCII))
            output.flush()

            socket.soTimeout = SOCKET_READ_TIMEOUT_MS
            val rawDisplayName = extractQueryParam(rawQuery, "name").orEmpty()
            val rawAccountUsername = extractQueryParam(rawQuery, "username").orEmpty()
            val accountUser = sanitizeViewerName(
                rawAccountUsername,
                fallback = sanitizeViewerName(rawDisplayName)
            )
            val viewerName = resolveDisplayName(rawDisplayName, accountUser)
            val peerId = "guest-${peerCounter.incrementAndGet()}"
            val created = WsConnection(
                id = peerId,
                socket = socket,
                input = input,
                output = output,
                isServerSide = true,
                viewerName = viewerName,
                accountUsername = accountUser
            )
            conn = created
            guestPeers[peerId] = created
            val countAfterJoin = guestPeers.size
            println("[WatchPartySync] Host accepted peer=$peerId display=$viewerName user=$accountUser (101) connected=$countAfterJoin")
            listener.onPeerCountChanged(countAfterJoin)
            listener.onViewerJoined(viewerName, peerId)
            broadcastViewerEvent(
                type = MessageType.VIEWER_JOINED,
                viewerName = viewerName,
                peerId = peerId,
                excludePeerId = peerId
            )

            // Send immediate live state snapshot (with safe public metadata) so the Guest starts synced.
            val snap = stateProvider()
            val meta = synchronized(metadataLock) { sharedMetadata }.let { existing ->
                if (existing.durationMs <= 0L && snap.durationMs > 0L) {
                    existing.copy(durationMs = snap.durationMs)
                } else {
                    existing
                }
            }
            val effectiveDur = maxOf(0L, if (snap.durationMs > 0L) snap.durationMs else meta.durationMs)
            val joinPlaying: Boolean
            val joinPlaySeq: Long
            synchronized(playStateLock) {
                if (canonicalPlayStateSeq == 0L) {
                    canonicalIsPlaying = snap.isPlaying
                }
                joinPlaying = canonicalIsPlaying
                joinPlaySeq = canonicalPlayStateSeq
            }
            val joinMsg = SyncMessage(
                type = MessageType.JOIN_STATE,
                posMs = if (currentMediaKind == MEDIA_KIND_IDLE) 0L else maxOf(0L, snap.posMs),
                seq = authoritativeSeq.get(),
                origin = ORIGIN_HOST,
                isPlaying = if (currentMediaKind == MEDIA_KIND_IDLE) false else joinPlaying,
                durationMs = if (currentMediaKind == MEDIA_KIND_IDLE) 0L else effectiveDur,
                metadata = if (currentMediaKind == MEDIA_KIND_IDLE) null else meta.takeIf { it.hasAnyField() },
                playStateSeq = joinPlaySeq,
                viewerName = hostViewerName,
                peerId = peerId,
                mediaEpoch = currentMediaEpoch,
                mediaKind = currentMediaKind
            )
            created.sendText(encodeMessage(joinMsg))

            val currentOpenChat = synchronized(openChatLock) { activeOpenChat }
            if (currentOpenChat != null && currentOpenChat.hostPeerId != peerId) {
                created.sendText(
                    encodeMessage(
                        SyncMessage(
                            type = MessageType.CHAT_ANNOUNCE,
                            posMs = 0L,
                            origin = ORIGIN_HOST,
                            viewerName = currentOpenChat.hostDisplayName,
                            peerId = currentOpenChat.hostPeerId,
                            chatSessionId = currentOpenChat.chatSessionId,
                            chatRoomTitle = currentOpenChat.roomTitle,
                            requirePin = currentOpenChat.requirePin
                        )
                    )
                )
            }

            hostPeerReadLoop(created)
        } catch (_: InterruptedException) {
            disconnectReason = "interrupted"
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            disconnectReason = e.javaClass.simpleName
        } finally {
            if (conn != null) {
                notifyPeerLeftOnce(conn, disconnectReason)
            } else {
                try { socket.close() } catch (_: Exception) {}
            }
        }
    }

    private fun hostPeerReadLoop(peer: WsConnection) {
        var timeoutCount = 0
        while (running.get() && !peer.closed.get() && !Thread.currentThread().isInterrupted) {
            val frame = try {
                peer.readFrame()
            } catch (_: SocketTimeoutException) {
                timeoutCount++
                if (timeoutCount >= MAX_READ_TIMEOUTS) break
                if (!peer.sendPing()) break
                continue
            } catch (_: IOException) {
                break
            } ?: break

            timeoutCount = 0
            val (opcode, payload) = frame
            when (opcode) {
                OPCODE_TEXT -> {
                    val decoded = decodeMessage(String(payload, Charsets.UTF_8)) ?: continue
                    handleHostIncomingMessage(peer, decoded)
                }
                OPCODE_PING -> peer.sendPong(payload)
                OPCODE_PONG -> Unit
                OPCODE_CLOSE -> {
                    peer.sendCloseAndDrop(1000)
                    break
                }
                else -> {
                    peer.sendCloseAndDrop(1003)
                    break
                }
            }
        }
    }

    private fun guestReadLoop(conn: WsConnection) {
        var disconnectReason = "Closed"
        var timeoutCount = 0
        try {
            while (running.get() && !conn.closed.get() && !Thread.currentThread().isInterrupted) {
                val frame = try {
                    conn.readFrame()
                } catch (_: SocketTimeoutException) {
                    timeoutCount++
                    if (timeoutCount >= MAX_READ_TIMEOUTS) {
                        disconnectReason = "Timed out waiting for Host"
                        break
                    }
                    if (!conn.sendPing()) {
                        disconnectReason = "Host unreachable"
                        break
                    }
                    continue
                } catch (e: IOException) {
                    disconnectReason = e.message ?: "Connection lost"
                    break
                }
                if (frame == null) {
                    disconnectReason = "Host closed connection"
                    break
                }

                timeoutCount = 0
                val (opcode, payload) = frame
                when (opcode) {
                    OPCODE_TEXT -> {
                        val decoded = decodeMessage(String(payload, Charsets.UTF_8)) ?: continue
                        handleGuestIncomingMessage(decoded)
                        if (decoded.type == MessageType.SESSION_ENDED) {
                            disconnectReason = decoded.reason.trim().ifBlank { "host_closed" }
                            break
                        }
                    }
                    OPCODE_PING -> conn.sendPong(payload)
                    OPCODE_PONG -> Unit
                    OPCODE_CLOSE -> {
                        conn.sendCloseAndDrop(1000)
                        disconnectReason = "Host ended session"
                        break
                    }
                    else -> {
                        conn.sendCloseAndDrop(1003)
                        disconnectReason = "Unsupported WebSocket opcode"
                        break
                    }
                }
            }
        } finally {
            conn.close()
            if (guestConnection === conn) {
                guestConnection = null
            }
            val endedByHost = sessionEndedByHost.get()
            synchronized(playStateLock) {
                consecutivePlayStateMismatchCount = 0
                pendingLocalPlayState = null
                pendingLocalPlayStateSentAtMs = 0L
            }
            if (running.compareAndSet(true, false)) {
                synchronized(lifecycleLock) {
                    role = Role.NONE
                    outboundExecutor?.shutdownNow()
                    outboundExecutor = null
                    workerExecutor?.shutdown()
                    workerExecutor = null
                }
                if (!endedByHost) {
                    println("[WatchPartySync] Guest disconnected reason=$disconnectReason")
                    listener.onDisconnected(disconnectReason)
                }
            }
        }
    }

    private fun handleHostIncomingMessage(peer: WsConnection, msg: SyncMessage) {
        val safePos = maxOf(0L, msg.posMs)
        when (msg.type) {
            MessageType.PLAY,
            MessageType.PAUSE -> {
                val requestedPlaying = (msg.type == MessageType.PLAY)
                resetReadyGate()
                val livePos = resolveAuthoritativeHostPosMs(stateProvider().posMs)
                val authoritativePos = maxOf(0L, if (livePos > 0L) livePos else safePos)
                val viewerName = sanitizeViewerName(peer.viewerName)
                val pSeq: Long
                val canonicalSeq: Long
                synchronized(playStateLock) {
                    canonicalIsPlaying = requestedPlaying
                    canonicalPlayStateSeq += 1L
                    pSeq = canonicalPlayStateSeq
                    canonicalSeq = authoritativeSeq.incrementAndGet()
                    val canonical = SyncMessage(
                        type = msg.type,
                        posMs = authoritativePos,
                        seq = canonicalSeq,
                        origin = ORIGIN_GUEST,
                        isPlaying = requestedPlaying,
                        playStateSeq = pSeq,
                        viewerName = viewerName,
                        peerId = peer.id
                    )
                    println("[WatchPartySync] recv ${msg.type.name} user=${peer.accountUsername} display=$viewerName seq=$pSeq -> applied")
                    // Broadcast authoritative state back to ALL connected Guests (including sender) to clear pending latch.
                    broadcastToGuestsAsync(canonical)
                }
                listener.onViewerAction(viewerName, msg.type.name, authoritativePos, peer.id)
                armRemotePlayPauseSuppression()
                runApplyingRemoteAction {
                    if (requestedPlaying) listener.onRemotePlay(authoritativePos, canonicalSeq, ORIGIN_GUEST)
                    else listener.onRemotePause(authoritativePos, canonicalSeq, ORIGIN_GUEST)
                }
            }
            MessageType.SEEK -> {
                val canonicalSeq = authoritativeSeq.incrementAndGet()
                val snap = stateProvider()
                val resumeFlag = msg.isPlaying ?: snap.isPlaying
                recordHostSeekTarget(targetPosMs = safePos, fromPosMs = snap.posMs)
                // Do not arm the dead 8-second ready-gate on seamless Guest seeks.
                resetReadyGate()
                val canonical = SyncMessage(
                    type = MessageType.SEEK,
                    posMs = safePos,
                    seq = canonicalSeq,
                    origin = ORIGIN_GUEST,
                    isPlaying = resumeFlag,
                    viewerName = sanitizeViewerName(peer.viewerName),
                    peerId = peer.id
                )
                broadcastToGuestsAsync(canonical)
                println("[WatchPartySync] recv SEEK user=${peer.accountUsername} display=${canonical.viewerName} pos=${safePos}ms")
                listener.onViewerAction(canonical.viewerName, MessageType.SEEK.name, safePos, peer.id)
                runApplyingRemoteAction { listener.onRemoteSeek(safePos, canonicalSeq, ORIGIN_GUEST) }
            }
            MessageType.BUFFERING -> {
                val canonical = msg.copy(posMs = safePos, origin = ORIGIN_GUEST)
                broadcastToGuestsAsync(canonical)
                runApplyingRemoteAction { listener.onRemoteBuffering(safePos, msg.seq, ORIGIN_GUEST) }
            }
            MessageType.READY -> {
                if (msg.seq > peer.lastReadySeq) {
                    peer.lastReadySeq = msg.seq
                }
                val canonical = msg.copy(posMs = safePos, origin = ORIGIN_GUEST)
                broadcastToGuestsAsync(canonical)
                runApplyingRemoteAction { listener.onRemoteReady(safePos, msg.seq, ORIGIN_GUEST) }
                evaluateReadyGate()
            }
            MessageType.HEARTBEAT -> {
                // Guest RTT echo probe: reply directly to sender with authoritative Host playing state.
                if (msg.clientEchoTs > 0L) {
                    val snap = stateProvider()
                    val authPlaying: Boolean
                    val authPlaySeq: Long
                    synchronized(playStateLock) {
                        if (canonicalPlayStateSeq == 0L) {
                            canonicalIsPlaying = snap.isPlaying
                        }
                        authPlaying = canonicalIsPlaying
                        authPlaySeq = canonicalPlayStateSeq
                    }
                    val reply = SyncMessage(
                        type = MessageType.HEARTBEAT,
                        posMs = resolveAuthoritativeHostPosMs(snap.posMs),
                        seq = authoritativeSeq.get(),
                        origin = ORIGIN_HOST,
                        isPlaying = authPlaying,
                        clientEchoTs = msg.clientEchoTs,
                        playStateSeq = authPlaySeq
                    )
                    val encoded = encodeMessage(reply)
                    outboundExecutor?.let { ex ->
                        try {
                            ex.execute { peer.sendText(encoded) }
                        } catch (_: Exception) {}
                    }
                }
            }
            MessageType.REQUEST_SYNC -> {
                val snap = stateProvider()
                val authPlaying: Boolean
                val authPlaySeq: Long
                synchronized(playStateLock) {
                    if (canonicalPlayStateSeq == 0L) {
                        canonicalIsPlaying = snap.isPlaying
                    }
                    authPlaying = canonicalIsPlaying
                    authPlaySeq = canonicalPlayStateSeq
                }
                val snapshot = SyncMessage(
                    type = MessageType.SYNC_SNAPSHOT,
                    posMs = resolveAuthoritativeHostPosMs(snap.posMs),
                    seq = authoritativeSeq.get(),
                    origin = ORIGIN_HOST,
                    isPlaying = authPlaying,
                    ts = System.currentTimeMillis(),
                    clientEchoTs = msg.clientTs,
                    durationMs = maxOf(0L, snap.durationMs),
                    forceSeek = true,
                    playStateSeq = authPlaySeq
                )
                val encoded = encodeMessage(snapshot)
                outboundExecutor?.let { ex ->
                    try {
                        ex.execute { peer.sendText(encoded) }
                    } catch (_: Exception) {}
                }
            }
            MessageType.CHAT_ANNOUNCE -> {
                val safeSessionId = sanitizeChatSessionId(msg.chatSessionId)
                if (safeSessionId.isEmpty()) return
                val safeTitle = sanitizeChatRoomTitle(msg.chatRoomTitle)
                val ownerName = sanitizeViewerName(peer.viewerName)
                val (accepted, result) = tryRegisterOpenChat(
                    ownerPeerId = peer.id,
                    ownerDisplayName = ownerName,
                    chatSessionId = safeSessionId,
                    roomTitle = safeTitle,
                    requirePin = msg.requirePin
                )
                if (accepted) {
                    println("[WatchPartySync] open-chat registered owner=${peer.id} title='${result.roomTitle}' pin=${result.requirePin}")
                    broadcastToGuestsAsync(
                        msg = SyncMessage(
                            type = MessageType.CHAT_ANNOUNCE,
                            posMs = 0L,
                            origin = ORIGIN_HOST,
                            viewerName = result.hostDisplayName,
                            peerId = result.hostPeerId,
                            chatSessionId = result.chatSessionId,
                            chatRoomTitle = result.roomTitle,
                            requirePin = result.requirePin
                        ),
                        excludePeerId = peer.id
                    )
                    listener.onOpenChatAnnounced(result)
                } else {
                    println("[WatchPartySync] open-chat rejected (first-wins) requester=${peer.id} existingOwner=${result.hostPeerId}")
                    sendToPeerAsync(
                        peer,
                        SyncMessage(
                            type = MessageType.CHAT_ANNOUNCE_REJECTED,
                            posMs = 0L,
                            origin = ORIGIN_HOST,
                            reason = REASON_ALREADY_ACTIVE,
                            viewerName = result.hostDisplayName,
                            peerId = result.hostPeerId,
                            chatSessionId = result.chatSessionId,
                            chatRoomTitle = result.roomTitle,
                            requirePin = result.requirePin
                        )
                    )
                }
            }
            MessageType.CHAT_UNANNOUNCE -> {
                val safeSessionId = sanitizeChatSessionId(msg.chatSessionId)
                if (safeSessionId.isEmpty()) return
                val cleared = synchronized(openChatLock) {
                    val cur = activeOpenChat
                    if (cur != null && cur.hostPeerId == peer.id && cur.chatSessionId == safeSessionId) {
                        activeOpenChat = null
                        cur
                    } else {
                        null
                    }
                }
                if (cleared != null) {
                    println("[WatchPartySync] open-chat cleared by owner=${peer.id}")
                    broadcastToGuestsAsync(
                        msg = SyncMessage(
                            type = MessageType.CHAT_UNANNOUNCE,
                            posMs = 0L,
                            origin = ORIGIN_HOST,
                            peerId = peer.id,
                            chatSessionId = cleared.chatSessionId
                        ),
                        excludePeerId = peer.id
                    )
                    listener.onOpenChatUnannounced(cleared.chatSessionId)
                }
            }
            MessageType.CHAT_JOIN_REQUEST -> {
                val safeSessionId = sanitizeChatSessionId(msg.chatSessionId)
                val safeReqId = sanitizeRelayToken(msg.reqId, MAX_RELAY_ID_CHARS)
                val safePub = msg.clientPubKey.trim()
                if (safeSessionId.isEmpty() || safeReqId.isEmpty() || safePub.isEmpty() || safePub.length > MAX_PUBKEY_CHARS) {
                    return
                }
                val active = synchronized(openChatLock) { activeOpenChat }
                if (active == null || active.chatSessionId != safeSessionId) {
                    sendToPeerAsync(
                        peer,
                        SyncMessage(
                            type = MessageType.CHAT_JOIN_GRANT,
                            posMs = 0L,
                            origin = ORIGIN_HOST,
                            chatSessionId = safeSessionId,
                            reqId = safeReqId,
                            targetPeerId = peer.id,
                            error = "That party chat is no longer open."
                        )
                    )
                    return
                }
                if (active.hostPeerId == peer.id) return
                val requesterName = sanitizeViewerName(peer.viewerName)
                if (active.hostPeerId == ORIGIN_HOST) {
                    listener.onOpenChatJoinRequest(safeSessionId, safeReqId, peer.id, requesterName, safePub)
                } else {
                    val ownerPeer = guestPeers[active.hostPeerId]
                    if (ownerPeer == null || ownerPeer.closed.get()) {
                        sendToPeerAsync(
                            peer,
                            SyncMessage(
                                type = MessageType.CHAT_JOIN_GRANT,
                                posMs = 0L,
                                origin = ORIGIN_HOST,
                                chatSessionId = safeSessionId,
                                reqId = safeReqId,
                                targetPeerId = peer.id,
                                error = "The chat host is no longer connected."
                            )
                        )
                        return
                    }
                    sendToPeerAsync(
                        ownerPeer,
                        SyncMessage(
                            type = MessageType.CHAT_JOIN_REQUEST,
                            posMs = 0L,
                            origin = ORIGIN_HOST,
                            viewerName = requesterName,
                            peerId = peer.id,
                            chatSessionId = safeSessionId,
                            reqId = safeReqId,
                            clientPubKey = safePub
                        )
                    )
                }
            }
            MessageType.CHAT_JOIN_GRANT -> {
                val safeSessionId = sanitizeChatSessionId(msg.chatSessionId)
                val safeReqId = sanitizeRelayToken(msg.reqId, MAX_RELAY_ID_CHARS)
                val safeTarget = sanitizeRelayToken(msg.targetPeerId, 64)
                if (safeSessionId.isEmpty() || safeReqId.isEmpty() || safeTarget.isEmpty()) return
                val active = synchronized(openChatLock) { activeOpenChat } ?: return
                // Only the authoritative active chat owner may relay grants.
                if (active.hostPeerId != peer.id || active.chatSessionId != safeSessionId) return
                val safePub = msg.serverPubKey.trim().take(MAX_PUBKEY_CHARS)
                val safeIv = msg.encIv.trim().take(MAX_ENC_IV_CHARS)
                val safePayload = msg.encPayload.trim().take(MAX_ENC_PAYLOAD_CHARS)
                val safeError = msg.error.trim().take(160)
                if (safeTarget == ORIGIN_HOST) {
                    listener.onOpenChatJoinGrant(safeSessionId, safeReqId, safePub, safeIv, safePayload, safeError)
                } else {
                    val targetPeer = guestPeers[safeTarget] ?: return
                    sendToPeerAsync(
                        targetPeer,
                        SyncMessage(
                            type = MessageType.CHAT_JOIN_GRANT,
                            posMs = 0L,
                            origin = ORIGIN_HOST,
                            chatSessionId = safeSessionId,
                            reqId = safeReqId,
                            targetPeerId = safeTarget,
                            serverPubKey = safePub,
                            encIv = safeIv,
                            encPayload = safePayload,
                            error = safeError
                        )
                    )
                }
            }
            MessageType.JOIN_STATE,
            MessageType.SYNC_SNAPSHOT,
            MessageType.META_UPDATE,
            MessageType.MEDIA_SWITCH,
            MessageType.SESSION_ENDED,
            MessageType.VIEWER_JOINED,
            MessageType.VIEWER_LEFT,
            MessageType.CHAT_ANNOUNCE_REJECTED -> Unit
        }
    }

    private fun handleGuestIncomingMessage(msg: SyncMessage) {
        val safePos = maxOf(0L, msg.posMs)
        val origin = msg.origin.ifBlank { ORIGIN_HOST }
        val nowMono = monotonicNowMs()

        when (msg.type) {
            MessageType.JOIN_STATE -> {
                if (msg.seq > 0L) lastAppliedSeq.set(msg.seq)
                if (msg.peerId.isNotBlank()) {
                    guestAssignedPeerId = msg.peerId
                }
                val hostPlaying = msg.isPlaying ?: false
                val joinKind = sanitizeMediaKind(msg.mediaKind.ifBlank { MEDIA_KIND_MOVIE })
                val joinEpoch = if (msg.mediaEpoch > 0L) msg.mediaEpoch else 1L
                currentMediaEpoch = joinEpoch
                currentMediaKind = joinKind
                synchronized(playStateLock) {
                    lastAppliedPlayStateSeq = maxOf(0L, msg.playStateSeq)
                    pendingLocalPlayState = null
                    pendingLocalPlayStateSentAtMs = 0L
                    consecutivePlayStateMismatchCount = 0
                }
                synchronized(syncRateLock) {
                    pendingJoinHostPosMs = safePos
                    pendingJoinHostIsPlaying = hostPlaying && joinKind != MEDIA_KIND_IDLE
                    pendingJoinReceivedMonoMs = nowMono
                    awaitingFirstFrameCatchUp = joinKind != MEDIA_KIND_IDLE
                    currentNudgeMultiplier = 1.0f
                }
                val incomingMeta = if (joinKind == MEDIA_KIND_IDLE) {
                    null
                } else {
                    msg.metadata ?: msg.durationMs.takeIf { it > 0L }?.let {
                        WatchPartyMediaMetadata(durationMs = it)
                    }
                }
                if (incomingMeta != null && incomingMeta.hasAnyField()) {
                    val merged = synchronized(metadataLock) {
                        val next = incomingMeta.sanitized()
                        guestReceivedMetadata = next
                        next
                    }
                    onMetadataUpdated?.invoke(merged)
                } else if (joinKind == MEDIA_KIND_IDLE) {
                    synchronized(metadataLock) {
                        guestReceivedMetadata = WatchPartyMediaMetadata()
                    }
                    onMetadataUpdated?.invoke(WatchPartyMediaMetadata())
                }
                sendGuestRttProbeIfDue(nowMono, force = true)
                armRemotePlayPauseSuppression()
                runApplyingRemoteAction {
                    listener.onJoinMediaContext(joinEpoch, joinKind, incomingMeta?.sanitized())
                    listener.onJoinState(safePos, hostPlaying && joinKind != MEDIA_KIND_IDLE, msg.seq)
                }
            }
            MessageType.MEDIA_SWITCH -> {
                if (msg.seq > lastAppliedSeq.get()) {
                    lastAppliedSeq.set(msg.seq)
                }
                val nextKind = sanitizeMediaKind(msg.mediaKind.ifBlank { MEDIA_KIND_MOVIE })
                val nextEpoch = if (msg.mediaEpoch > 0L) msg.mediaEpoch else (currentMediaEpoch + 1L)
                val hostPlaying = (msg.isPlaying == true) && nextKind != MEDIA_KIND_IDLE
                currentMediaEpoch = nextEpoch
                currentMediaKind = nextKind
                synchronized(playStateLock) {
                    if (msg.playStateSeq > lastAppliedPlayStateSeq) {
                        lastAppliedPlayStateSeq = msg.playStateSeq
                    }
                    pendingLocalPlayState = null
                    pendingLocalPlayStateSentAtMs = 0L
                    consecutivePlayStateMismatchCount = 0
                }
                synchronized(syncRateLock) {
                    pendingJoinHostPosMs = safePos
                    pendingJoinHostIsPlaying = hostPlaying
                    pendingJoinReceivedMonoMs = nowMono
                    awaitingFirstFrameCatchUp = nextKind != MEDIA_KIND_IDLE
                    currentNudgeMultiplier = 1.0f
                }
                val freshMeta = if (nextKind == MEDIA_KIND_IDLE) {
                    WatchPartyMediaMetadata()
                } else {
                    (msg.metadata ?: WatchPartyMediaMetadata(durationMs = msg.durationMs)).sanitized()
                }
                synchronized(metadataLock) {
                    guestReceivedMetadata = freshMeta
                }
                resetGuestDriftState(notifyReset = true)
                armRemotePlayPauseSuppression()
                onMetadataUpdated?.invoke(freshMeta)
                println("[WatchPartySync] Guest received MEDIA_SWITCH epoch=$nextEpoch kind=$nextKind title='${freshMeta.title}'")
                runApplyingRemoteAction {
                    listener.onMediaSwitch(nextEpoch, nextKind, freshMeta, safePos, hostPlaying, msg.seq)
                }
            }
            MessageType.META_UPDATE -> {
                val incomingMeta = msg.metadata ?: return
                if (!incomingMeta.hasAnyField()) return
                val merged = synchronized(metadataLock) {
                    val next = guestReceivedMetadata.mergeWith(incomingMeta)
                    guestReceivedMetadata = next
                    next
                }
                onMetadataUpdated?.invoke(merged)
            }
            MessageType.SESSION_ENDED -> {
                val reason = msg.reason.trim().ifBlank { "host_closed" }
                val clearedChatId = synchronized(openChatLock) {
                    val prev = activeOpenChat?.chatSessionId
                    activeOpenChat = null
                    prev
                }
                if (!clearedChatId.isNullOrEmpty()) {
                    listener.onOpenChatUnannounced(clearedChatId)
                }
                resetGuestDriftState(notifyReset = true)
                if (sessionEndedByHost.compareAndSet(false, true)) {
                    println("[WatchPartySync] session ended by host (reason=$reason)")
                    onHostClosedSession?.invoke(reason)
                }
            }
            MessageType.VIEWER_JOINED -> {
                val name = sanitizeViewerName(msg.viewerName)
                listener.onViewerJoined(name, msg.peerId)
            }
            MessageType.VIEWER_LEFT -> {
                val name = sanitizeViewerName(msg.viewerName)
                listener.onViewerLeft(name, msg.peerId)
            }
            MessageType.CHAT_ANNOUNCE -> {
                val safeSessionId = sanitizeChatSessionId(msg.chatSessionId)
                if (safeSessionId.isEmpty()) return
                val announcement = OpenChatAnnouncement(
                    chatSessionId = safeSessionId,
                    roomTitle = sanitizeChatRoomTitle(msg.chatRoomTitle),
                    hostPeerId = msg.peerId.trim().take(64),
                    hostDisplayName = sanitizeViewerName(msg.viewerName, fallback = DEFAULT_HOST_NAME),
                    requirePin = msg.requirePin
                )
                synchronized(openChatLock) {
                    activeOpenChat = announcement
                }
                if (guestAssignedPeerId.isEmpty() || announcement.hostPeerId != guestAssignedPeerId) {
                    listener.onOpenChatAnnounced(announcement)
                }
            }
            MessageType.CHAT_ANNOUNCE_REJECTED -> {
                val existing = sanitizeChatSessionId(msg.chatSessionId).takeIf { it.isNotEmpty() }?.let { sid ->
                    OpenChatAnnouncement(
                        chatSessionId = sid,
                        roomTitle = sanitizeChatRoomTitle(msg.chatRoomTitle),
                        hostPeerId = msg.peerId.trim().take(64),
                        hostDisplayName = sanitizeViewerName(msg.viewerName, fallback = DEFAULT_HOST_NAME),
                        requirePin = msg.requirePin
                    )
                }
                listener.onOpenChatAnnounceRejected(existing, msg.reason.trim().ifBlank { REASON_ALREADY_ACTIVE })
            }
            MessageType.CHAT_UNANNOUNCE -> {
                val safeSessionId = sanitizeChatSessionId(msg.chatSessionId)
                if (safeSessionId.isEmpty()) return
                synchronized(openChatLock) {
                    if (activeOpenChat?.chatSessionId == safeSessionId) {
                        activeOpenChat = null
                    }
                }
                listener.onOpenChatUnannounced(safeSessionId)
            }
            MessageType.CHAT_JOIN_REQUEST -> {
                val safeSessionId = sanitizeChatSessionId(msg.chatSessionId)
                val safeReqId = sanitizeRelayToken(msg.reqId, MAX_RELAY_ID_CHARS)
                val safePub = msg.clientPubKey.trim()
                if (safeSessionId.isEmpty() || safeReqId.isEmpty() || safePub.isEmpty() || safePub.length > MAX_PUBKEY_CHARS) {
                    return
                }
                listener.onOpenChatJoinRequest(
                    chatSessionId = safeSessionId,
                    reqId = safeReqId,
                    requesterPeerId = sanitizeRelayToken(msg.peerId, 64),
                    requesterName = sanitizeViewerName(msg.viewerName),
                    clientPubKey = safePub
                )
            }
            MessageType.CHAT_JOIN_GRANT -> {
                val safeSessionId = sanitizeChatSessionId(msg.chatSessionId)
                val safeReqId = sanitizeRelayToken(msg.reqId, MAX_RELAY_ID_CHARS)
                if (safeSessionId.isEmpty() || safeReqId.isEmpty()) return
                listener.onOpenChatJoinGrant(
                    chatSessionId = safeSessionId,
                    reqId = safeReqId,
                    serverPubKey = msg.serverPubKey.trim().take(MAX_PUBKEY_CHARS),
                    encIv = msg.encIv.trim().take(MAX_ENC_IV_CHARS),
                    encPayload = msg.encPayload.trim().take(MAX_ENC_PAYLOAD_CHARS),
                    error = msg.error.trim().take(160)
                )
            }
            MessageType.PLAY,
            MessageType.PAUSE -> {
                val targetPlaying = (msg.type == MessageType.PLAY)
                val accepted = synchronized(playStateLock) {
                    if (msg.playStateSeq > 0L && msg.playStateSeq < lastAppliedPlayStateSeq) {
                        false
                    } else {
                        if (msg.playStateSeq > lastAppliedPlayStateSeq) {
                            lastAppliedPlayStateSeq = msg.playStateSeq
                        }
                        pendingLocalPlayState = null
                        pendingLocalPlayStateSentAtMs = 0L
                        consecutivePlayStateMismatchCount = 0
                        true
                    }
                }
                if (!accepted) return
                if (msg.seq > lastAppliedSeq.get()) {
                    lastAppliedSeq.set(msg.seq)
                }
                resetGuestDriftState(notifyReset = true)
                armRemotePlayPauseSuppression()
                println("[WatchPartySync] recv ${msg.type.name} seq=${msg.playStateSeq} -> applied")
                if (msg.viewerName.isNotBlank()) {
                    listener.onViewerAction(sanitizeViewerName(msg.viewerName), msg.type.name, safePos, msg.peerId)
                }
                runApplyingRemoteAction {
                    if (targetPlaying) listener.onRemotePlay(safePos, msg.seq, origin)
                    else listener.onRemotePause(safePos, msg.seq, origin)
                }
            }
            MessageType.SEEK -> {
                if (!acceptGuestSeq(msg.seq)) return
                resetGuestDriftState(notifyReset = true)
                suppressDriftCorrectionFor(POST_SEEK_HOLDOFF_MS)
                if (msg.viewerName.isNotBlank()) {
                    listener.onViewerAction(sanitizeViewerName(msg.viewerName), MessageType.SEEK.name, safePos, msg.peerId)
                }
                val myPeerId = guestAssignedPeerId
                val isSelfEchoByPeerId = myPeerId.isNotEmpty() && msg.peerId == myPeerId
                val isSelfEchoByRecentPos = myPeerId.isEmpty() &&
                    origin == ORIGIN_GUEST &&
                    lastGuestLocalSeekPosMs == safePos &&
                    (nowMono - lastGuestLocalSeekAtMonoMs) in 0L..POST_SEEK_HOLDOFF_MS
                if (isSelfEchoByPeerId || isSelfEchoByRecentPos) {
                    // Sender already sought locally; applying the echoed SEEK would snap playback
                    // backward to safePos after it has already played for 1-3 seconds.
                    return
                }
                runApplyingRemoteAction { listener.onRemoteSeek(safePos, msg.seq, origin) }
            }
            MessageType.BUFFERING -> {
                resetGuestDriftState(notifyReset = true)
                runApplyingRemoteAction { listener.onRemoteBuffering(safePos, msg.seq, origin) }
            }
            MessageType.READY -> {
                runApplyingRemoteAction { listener.onRemoteReady(safePos, msg.seq, origin) }
            }
            MessageType.SYNC_SNAPSHOT -> {
                if (msg.seq > lastAppliedSeq.get()) {
                    lastAppliedSeq.set(msg.seq)
                }
                synchronized(playStateLock) {
                    if (msg.playStateSeq > lastAppliedPlayStateSeq) {
                        lastAppliedPlayStateSeq = msg.playStateSeq
                    }
                    pendingLocalPlayState = null
                    pendingLocalPlayStateSentAtMs = 0L
                    consecutivePlayStateMismatchCount = 0
                }
                val isFromManualRequest = msg.clientEchoTs > 0L
                val rttMs = if (isFromManualRequest) {
                    (nowMono - msg.clientEchoTs).coerceIn(0L, 500L)
                } else {
                    synchronized(syncRateLock) { rttEstimateMs.toLong().coerceIn(0L, 500L) }
                }
                val hostIsPlaying = msg.isPlaying ?: stateProvider().isPlaying
                val expectedHostPos = safePos + if (hostIsPlaying) rttMs / 2L else 0L
                val local = stateProvider()
                val absDriftMs = kotlin.math.abs(expectedHostPos - local.posMs)
                resetGuestDriftState(notifyReset = true, explicitBaseRate = local.baseRate)
                suppressDriftCorrectionFor(POST_RESYNC_HOLDOFF_MS)
                armRemotePlayPauseSuppression()
                lastDriftCorrectionAtMs.set(System.currentTimeMillis())
                val tag = if (isFromManualRequest) "resync applied" else "sync-all applied"
                println("[WatchPartySync] $tag pos=${expectedHostPos}ms rtt=${rttMs}ms")
                runApplyingRemoteAction {
                    listener.onDriftCorrection(expectedHostPos, hostIsPlaying, absDriftMs)
                }
            }
            MessageType.REQUEST_SYNC -> Unit
            MessageType.HEARTBEAT -> {
                val currentSeq = lastAppliedSeq.get()
                if (msg.seq > 0L && msg.seq < currentSeq) {
                    // Stale pre-seek heartbeat generated before the latest SEEK/action; ignore completely.
                    return
                }
                if (msg.seq > currentSeq) {
                    lastAppliedSeq.set(msg.seq)
                }
                if (msg.clientEchoTs > 0L) {
                    val sampleRtt = (nowMono - msg.clientEchoTs).coerceIn(0L, MAX_RTT_SAMPLE_MS)
                    synchronized(syncRateLock) {
                        rttEstimateMs = if (rttEstimateMs <= 0.0) {
                            sampleRtt.toDouble()
                        } else {
                            (rttEstimateMs * 0.7) + (sampleRtt * 0.3)
                        }
                    }
                } else {
                    sendGuestRttProbeIfDue(nowMono, force = false)
                }

                val hostIsPlaying = msg.isPlaying ?: stateProvider().isPlaying
                val isJoinPending = synchronized(syncRateLock) {
                    if (awaitingFirstFrameCatchUp) {
                        pendingJoinHostPosMs = safePos
                        pendingJoinHostIsPlaying = hostIsPlaying
                        pendingJoinReceivedMonoMs = nowMono
                        true
                    } else {
                        false
                    }
                }
                if (isJoinPending && stateProvider().isFrameReady) {
                    synchronized(syncRateLock) { awaitingFirstFrameCatchUp = false }
                    evaluateGuestDrift(safePos, hostIsPlaying, elapsedSinceReceiptMs = 0L, isJoinCatchUp = true)
                } else if (!isJoinPending) {
                    reconcileGuestPlayStateFromHeartbeat(msg, hostIsPlaying)
                    evaluateGuestDrift(safePos, hostIsPlaying, elapsedSinceReceiptMs = 0L, isJoinCatchUp = false)
                }
            }
        }
    }

    private fun reconcileGuestPlayStateFromHeartbeat(msg: SyncMessage, hostIsPlaying: Boolean) {
        if (sessionEndedByHost.get()) return
        val local = stateProvider()
        val now = System.currentTimeMillis()
        val nowMono = monotonicNowMs()
        val suppressedByWindow = synchronized(syncRateLock) { nowMono < driftSuppressedUntilMonoMs }
        val suppressedByTrackSwitch = local.lastTrackSwitchEpochMs > 0L &&
            (now - local.lastTrackSwitchEpochMs) < DEFAULT_TRACK_SWITCH_SUPPRESS_MS
        if (suppressedByWindow || suppressedByTrackSwitch || local.isScrubbing) {
            return
        }

        val shouldApply: Boolean
        val staleSeq: Long?
        val curSeq: Long
        synchronized(playStateLock) {
            curSeq = lastAppliedPlayStateSeq
            if (msg.playStateSeq > 0L && msg.playStateSeq < lastAppliedPlayStateSeq) {
                staleSeq = msg.playStateSeq
                shouldApply = false
            } else {
                staleSeq = null
                if (msg.playStateSeq > lastAppliedPlayStateSeq) {
                    lastAppliedPlayStateSeq = msg.playStateSeq
                }
                val pending = pendingLocalPlayState
                if (pending != null) {
                    if (hostIsPlaying == pending) {
                        pendingLocalPlayState = null
                        pendingLocalPlayStateSentAtMs = 0L
                        consecutivePlayStateMismatchCount = 0
                        shouldApply = false
                    } else if (now - pendingLocalPlayStateSentAtMs < PENDING_PLAY_STATE_GRACE_MS) {
                        shouldApply = false
                    } else {
                        pendingLocalPlayState = null
                        pendingLocalPlayStateSentAtMs = 0L
                        consecutivePlayStateMismatchCount = if (hostIsPlaying != local.isPlaying) 1 else 0
                        shouldApply = false
                    }
                } else if (hostIsPlaying != local.isPlaying) {
                    consecutivePlayStateMismatchCount += 1
                    if (consecutivePlayStateMismatchCount >= PLAY_STATE_MISMATCH_THRESHOLD) {
                        consecutivePlayStateMismatchCount = 0
                        shouldApply = true
                    } else {
                        shouldApply = false
                    }
                } else {
                    consecutivePlayStateMismatchCount = 0
                    shouldApply = false
                }
            }
        }

        if (staleSeq != null) {
            println("[WatchPartySync] ignore stale heartbeat seq=$staleSeq (cur=$curSeq)")
            return
        }
        if (shouldApply) {
            println("[WatchPartySync] play-state reconciled -> isPlaying=$hostIsPlaying seq=${msg.playStateSeq}")
            resetGuestDriftState(notifyReset = true, explicitBaseRate = local.baseRate)
            armRemotePlayPauseSuppression()
            runApplyingRemoteAction {
                if (hostIsPlaying) {
                    listener.onRemotePlay(maxOf(0L, msg.posMs), msg.seq, ORIGIN_HOST)
                } else {
                    listener.onRemotePause(maxOf(0L, msg.posMs), msg.seq, ORIGIN_HOST)
                }
            }
        }
    }

    private fun sendGuestRttProbeIfDue(nowMonoMs: Long, force: Boolean) {
        val shouldSend = synchronized(syncRateLock) {
            if (!force && nowMonoMs - lastRttProbeSentMonoMs < RTT_PROBE_INTERVAL_MS) {
                false
            } else {
                lastRttProbeSentMonoMs = nowMonoMs
                true
            }
        }
        if (!shouldSend) return
        val local = stateProvider()
        sendToHostAsync(
            SyncMessage(
                type = MessageType.HEARTBEAT,
                posMs = maxOf(0L, local.posMs),
                seq = lastAppliedSeq.get(),
                origin = ORIGIN_GUEST,
                isPlaying = local.isPlaying,
                clientEchoTs = nowMonoMs
            )
        )
    }

    private fun evaluateGuestDrift(
        hostPosMs: Long,
        hostIsPlaying: Boolean,
        elapsedSinceReceiptMs: Long,
        isJoinCatchUp: Boolean
    ) {
        val local = stateProvider()
        val baseRate = local.baseRate.coerceIn(0.5f, 2.0f)

        // Never nudge or hard-seek during local audio/subtitle decoder switches or post-resync holdoff.
        val nowMono = monotonicNowMs()
        val suppressedByWindow = synchronized(syncRateLock) { nowMono < driftSuppressedUntilMonoMs }
        val suppressedByTrackSwitch = local.lastTrackSwitchEpochMs > 0L &&
            (System.currentTimeMillis() - local.lastTrackSwitchEpochMs) < DEFAULT_TRACK_SWITCH_SUPPRESS_MS
        if (suppressedByWindow || suppressedByTrackSwitch) {
            resetGuestDriftState(notifyReset = true, explicitBaseRate = baseRate)
            return
        }

        // Never nudge while paused, buffering, scrubbing, or before the first video frame renders.
        if (!hostIsPlaying || !local.isPlaying || !local.isFrameReady || local.isBuffering || local.isScrubbing) {
            resetGuestDriftState(notifyReset = true, explicitBaseRate = baseRate)
            return
        }

        val halfRttMs = synchronized(syncRateLock) { (rttEstimateMs / 2.0).toLong().coerceIn(0L, 500L) }
        val expectedHostPos = hostPosMs + elapsedSinceReceiptMs + halfRttMs
        val signedDriftMs = expectedHostPos - local.posMs // > 0 means Guest is behind Host
        val absDriftMs = kotlin.math.abs(signedDriftMs)
        val driftTag = if (signedDriftMs >= 0L) "+${signedDriftMs}ms" else "${signedDriftMs}ms"
        val hardSeekThreshold = maxOf(driftToleranceMs, NUDGE_MAX_DRIFT_MS)

        // Tier 2: Hard seek for large drifts or delayed mid-movie joins.
        if (absDriftMs > hardSeekThreshold) {
            resetGuestDriftState(notifyReset = true, explicitBaseRate = baseRate)
            val now = System.currentTimeMillis()
            if (isJoinCatchUp || now - lastDriftCorrectionAtMs.get() >= DRIFT_CORRECTION_COOLDOWN_MS) {
                lastDriftCorrectionAtMs.set(now)
                println("[WatchPartySync] drift=$driftTag -> hard-seek${if (isJoinCatchUp) " (join-catchup)" else ""}")
                runApplyingRemoteAction {
                    listener.onDriftCorrection(expectedHostPos, hostIsPlaying, absDriftMs)
                }
            }
            return
        }

        // Deadzone / Lock-in (<= 120 ms): restore baseRate and stop nudging.
        if (absDriftMs <= LOCK_IN_DEADZONE_MS) {
            val shouldLog = synchronized(syncRateLock) {
                if (currentNudgeMultiplier != 1.0f) {
                    currentNudgeMultiplier = 1.0f
                    true
                } else {
                    false
                }
            }
            if (shouldLog) {
                println("[WatchPartySync] drift=$driftTag -> locked ${formatRate(baseRate)}x")
                runApplyingRemoteAction {
                    listener.onAdjustPlaybackRate(baseRate)
                }
            }
            return
        }

        // Hysteresis band (120..200 ms): hold current state to avoid oscillating around the threshold.
        val targetMultiplier: Float = synchronized(syncRateLock) {
            if (absDriftMs < NUDGE_ENGAGE_MS) {
                if (currentNudgeMultiplier == 1.0f) null else currentNudgeMultiplier
            } else {
                val magnitude = if (absDriftMs >= NUDGE_STRONG_MS) NUDGE_STRONG_DELTA else NUDGE_GENTLE_DELTA
                if (signedDriftMs > 0L) 1.0f + magnitude else 1.0f - magnitude
            }
        } ?: return

        val changed = synchronized(syncRateLock) {
            if (targetMultiplier != currentNudgeMultiplier) {
                currentNudgeMultiplier = targetMultiplier
                true
            } else {
                false
            }
        }
        if (changed) {
            val targetRate = (baseRate * targetMultiplier).coerceIn(0.5f, 2.0f)
            println("[WatchPartySync] drift=$driftTag -> nudge ${formatRate(targetRate)}x")
            runApplyingRemoteAction {
                listener.onAdjustPlaybackRate(targetRate)
            }
        }
    }

    private fun resetGuestDriftState(notifyReset: Boolean, explicitBaseRate: Float? = null) {
        val wasNudging = synchronized(syncRateLock) {
            val active = currentNudgeMultiplier != 1.0f
            currentNudgeMultiplier = 1.0f
            active
        }
        if (notifyReset && wasNudging) {
            val baseRate = (explicitBaseRate ?: stateProvider().baseRate).coerceIn(0.5f, 2.0f)
            runApplyingRemoteAction {
                listener.onAdjustPlaybackRate(baseRate)
            }
        }
    }

    private fun acceptGuestSeq(incomingSeq: Long): Boolean {
        if (incomingSeq <= 0L) return true
        while (true) {
            val current = lastAppliedSeq.get()
            if (incomingSeq <= current) return false
            if (lastAppliedSeq.compareAndSet(current, incomingSeq)) return true
        }
    }

    private fun armReadyGate(seq: Long, posMs: Long, shouldResume: Boolean) {
        synchronized(readyGateLock) {
            pendingReadySeq = seq
            pendingReadyPosMs = posMs
            pendingReadyShouldResume = shouldResume
            pendingReadyDeadlineMs = System.currentTimeMillis() + READY_GATE_TIMEOUT_MS
        }
    }

    private fun recordHostSeekTarget(targetPosMs: Long, fromPosMs: Long) {
        synchronized(hostSeekLock) {
            lastHostSeekTargetMs = maxOf(0L, targetPosMs)
            lastHostSeekFromMs = maxOf(0L, fromPosMs)
            lastHostSeekAtMonoMs = monotonicNowMs()
        }
    }

    internal fun resolveAuthoritativeHostPosMs(livePosMs: Long): Long {
        val safeLive = maxOf(0L, livePosMs)
        val nowMono = monotonicNowMs()
        return synchronized(hostSeekLock) {
            val target = lastHostSeekTargetMs
            if (target < 0L) return@synchronized safeLive
            if ((nowMono - lastHostSeekAtMonoMs) >= POST_SEEK_HOLDOFF_MS) {
                lastHostSeekTargetMs = -1L
                lastHostSeekFromMs = -1L
                return@synchronized safeLive
            }
            val accept = shouldAcceptSeekTimeTick(
                newTimeMs = safeLive,
                pendingTargetMs = target,
                pendingFromMs = lastHostSeekFromMs,
                elapsedSinceSeekMs = nowMono - lastHostSeekAtMonoMs
            )
            if (accept) {
                lastHostSeekTargetMs = -1L
                lastHostSeekFromMs = -1L
                safeLive
            } else {
                // Host decoder has not landed on the seek target yet; never broadcast stale pre-seek pos.
                target
            }
        }
    }

    private fun resetReadyGate() {
        synchronized(readyGateLock) {
            pendingReadySeq = -1L
            pendingReadyShouldResume = false
            pendingReadyDeadlineMs = 0L
        }
    }

    private fun evaluateReadyGate() {
        var resumePosMs = -1L
        var resumeSeq = -1L
        synchronized(readyGateLock) {
            if (pendingReadySeq <= 0L || !pendingReadyShouldResume) return
            // Never hold Host paused or emit a delayed jump when zero Guests are connected.
            if (guestPeers.isEmpty()) {
                pendingReadySeq = -1L
                pendingReadyShouldResume = false
                pendingReadyDeadlineMs = 0L
                return
            }
            val targetSeq = pendingReadySeq
            val timedOut = System.currentTimeMillis() >= pendingReadyDeadlineMs
            val hostOk = hostReadySeq >= targetSeq
            val guestsOk = guestPeers.values.all { it.closed.get() || it.lastReadySeq >= targetSeq }
            if ((hostOk && guestsOk) || timedOut) {
                resumePosMs = pendingReadyPosMs
                resumeSeq = authoritativeSeq.incrementAndGet()
                pendingReadySeq = -1L
                pendingReadyShouldResume = false
                pendingReadyDeadlineMs = 0L
            }
        }
        if (resumeSeq > 0L) {
            val pSeq: Long
            synchronized(playStateLock) {
                canonicalIsPlaying = true
                canonicalPlayStateSeq += 1L
                pSeq = canonicalPlayStateSeq
            }
            val playMsg = SyncMessage(
                type = MessageType.PLAY,
                posMs = resumePosMs,
                seq = resumeSeq,
                origin = ORIGIN_HOST,
                isPlaying = true,
                playStateSeq = pSeq
            )
            broadcastToGuestsAsync(playMsg)
            armRemotePlayPauseSuppression()
            runApplyingRemoteAction { listener.onRemotePlay(resumePosMs, resumeSeq, ORIGIN_HOST) }
        }
    }

    private fun onHostHeartbeatTick() {
        if (!running.get() || role != Role.HOST) return
        evaluateReadyGate()
        if (guestPeers.isEmpty()) return
        val snap = stateProvider()
        val authPlaying: Boolean
        val authPlaySeq: Long
        synchronized(playStateLock) {
            if (canonicalPlayStateSeq == 0L) {
                canonicalIsPlaying = snap.isPlaying
            }
            authPlaying = canonicalIsPlaying
            authPlaySeq = canonicalPlayStateSeq
        }
        val hb = SyncMessage(
            type = MessageType.HEARTBEAT,
            posMs = resolveAuthoritativeHostPosMs(snap.posMs),
            seq = authoritativeSeq.get(),
            origin = ORIGIN_HOST,
            isPlaying = authPlaying,
            playStateSeq = authPlaySeq
        )
        broadcastToGuestsAsync(hb)
    }

    private fun notifyPeerLeftOnce(peer: WsConnection, disconnectReason: String) {
        val removed = guestPeers.remove(peer.id) != null
        peer.close()
        if (!removed) return
        val remaining = guestPeers.size
        println("[WatchPartySync] Host peer disconnected peer=${peer.id} display=${peer.viewerName} user=${peer.accountUsername} reason=$disconnectReason connected=$remaining")
        val clearedOpenChat = synchronized(openChatLock) {
            val cur = activeOpenChat
            if (cur != null && cur.hostPeerId == peer.id) {
                activeOpenChat = null
                cur
            } else {
                null
            }
        }
        listener.onPeerCountChanged(remaining)
        if (running.get()) {
            listener.onViewerLeft(peer.viewerName, peer.id)
            broadcastViewerEvent(
                type = MessageType.VIEWER_LEFT,
                viewerName = peer.viewerName,
                peerId = peer.id
            )
            if (clearedOpenChat != null) {
                println("[WatchPartySync] open-chat auto-cleared because owner=${peer.id} disconnected")
                broadcastToGuestsAsync(
                    SyncMessage(
                        type = MessageType.CHAT_UNANNOUNCE,
                        posMs = 0L,
                        origin = ORIGIN_HOST,
                        peerId = peer.id,
                        chatSessionId = clearedOpenChat.chatSessionId
                    )
                )
                listener.onOpenChatUnannounced(clearedOpenChat.chatSessionId)
            }
        }
        evaluateReadyGate()
    }

    private fun broadcastViewerEvent(
        type: MessageType,
        viewerName: String,
        peerId: String,
        excludePeerId: String? = null
    ) {
        if (!running.get() || role != Role.HOST) return
        broadcastToGuestsAsync(
            msg = SyncMessage(
                type = type,
                posMs = 0L,
                seq = authoritativeSeq.get(),
                origin = ORIGIN_HOST,
                viewerName = sanitizeViewerName(viewerName),
                peerId = peerId.take(64)
            ),
            excludePeerId = excludePeerId
        )
    }

    private fun broadcastToGuestsAsync(msg: SyncMessage, excludePeerId: String? = null) {
        val executor = outboundExecutor ?: return
        if (!running.get() || guestPeers.isEmpty()) return
        val encoded = encodeMessage(msg)
        try {
            executor.execute {
                for ((id, peer) in guestPeers) {
                    if (excludePeerId != null && id == excludePeerId) continue
                    if (!peer.sendText(encoded)) {
                        notifyPeerLeftOnce(peer, "send_failed")
                    }
                }
            }
        } catch (_: Exception) {
            // Executor shutting down.
        }
    }

    private fun sendToPeerAsync(peer: WsConnection, msg: SyncMessage) {
        val executor = outboundExecutor ?: return
        if (!running.get() || peer.closed.get()) return
        val encoded = encodeMessage(msg)
        try {
            executor.execute {
                if (!peer.sendText(encoded)) {
                    notifyPeerLeftOnce(peer, "send_failed")
                }
            }
        } catch (_: Exception) {
            // Executor shutting down.
        }
    }

    private fun sendToHostAsync(msg: SyncMessage) {
        val executor = outboundExecutor ?: return
        val conn = guestConnection ?: return
        if (!running.get() || conn.closed.get()) return
        val encoded = encodeMessage(msg)
        try {
            executor.execute {
                if (!conn.sendText(encoded)) {
                    conn.close()
                }
            }
        } catch (_: Exception) {
            // Executor shutting down.
        }
    }

    private fun extractQueryParam(rawQuery: String, targetKey: String): String? {
        if (rawQuery.isEmpty()) return null
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val key = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrNull()
            if (key == targetKey) {
                return runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrNull()
            }
        }
        return null
    }

    private fun extractToken(rawQuery: String, headers: Map<String, String>): String? {
        extractQueryParam(rawQuery, "token")?.let { return it }
        headers["x-watchparty-token"]?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val auth = headers["authorization"]?.trim().orEmpty()
        if (auth.startsWith("Bearer ", ignoreCase = true)) {
            return auth.substring(7).trim().takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun readHttpHead(input: InputStream): List<String>? {
        val buf = ByteArrayOutputStream(512)
        var matched = 0
        while (buf.size() < MAX_HTTP_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            buf.write(b)
            matched = when {
                matched == 0 && b == '\r'.code -> 1
                matched == 1 && b == '\n'.code -> 2
                matched == 2 && b == '\r'.code -> 3
                matched == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) {
                val raw = buf.toString(Charsets.ISO_8859_1.name())
                val lines = raw.split("\r\n").filter { it.isNotEmpty() }
                if (lines.isEmpty() || lines.size > MAX_HTTP_HEADER_LINES) return null
                return lines
            }
        }
        return null
    }

    private fun parseHeaders(lines: List<String>): Map<String, String> {
        val map = LinkedHashMap<String, String>(lines.size)
        for (line in lines) {
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val name = line.substring(0, idx).trim().lowercase()
            val value = line.substring(idx + 1).trim()
            map[name] = value
        }
        return map
    }

    private fun sendSimpleHttpError(output: OutputStream, status: Int, reason: String) {
        try {
            val resp = "HTTP/1.1 $status $reason\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
            output.write(resp.toByteArray(Charsets.US_ASCII))
            output.flush()
        } catch (_: IOException) {
        }
    }

    private fun computeAcceptKey(wsKey: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
        val combined = (wsKey + WS_MAGIC_GUID).toByteArray(Charsets.US_ASCII)
        return Base64.getEncoder().encodeToString(digest.digest(combined))
    }

    private fun newDaemonCachedPool(prefix: String): ExecutorService {
        val counter = AtomicLong(0L)
        return Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "$prefix-${counter.incrementAndGet()}").apply { isDaemon = true }
        }
    }

    private fun newDaemonSingleExecutor(name: String): ExecutorService {
        return Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, name).apply { isDaemon = true }
        }
    }

    private fun newDaemonScheduledExecutor(name: String): ScheduledExecutorService {
        return Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, name).apply { isDaemon = true }
        }
    }

    companion object {
        const val SYNC_PATH = "/sync"
        const val ORIGIN_HOST = "host"
        const val ORIGIN_GUEST = "guest"
        const val MEDIA_KIND_MOVIE = "movie"
        const val MEDIA_KIND_EPISODE = "episode"
        const val MEDIA_KIND_IDLE = "idle"
        const val DEFAULT_VIEWER_NAME = "Guest"
        const val DEFAULT_HOST_NAME = "Host"
        const val MAX_VIEWER_NAME_CHARS = 48
        const val REASON_ALREADY_ACTIVE = "already_active"
        private const val MAX_CHAT_SESSION_ID_CHARS = 64
        private const val MAX_CHAT_ROOM_TITLE_CHARS = 80
        private const val MAX_RELAY_ID_CHARS = 64
        private const val MAX_PUBKEY_CHARS = 128
        private const val MAX_ENC_IV_CHARS = 64
        private const val MAX_ENC_PAYLOAD_CHARS = 2048
        const val DEFAULT_DRIFT_TOLERANCE_MS = 2_500L
        const val DEFAULT_HARD_SEEK_DRIFT_MS = 2_500L
        const val DEFAULT_HEARTBEAT_INTERVAL_MS = 1_000L

        const val LOCK_IN_DEADZONE_MS = 120L
        const val NUDGE_ENGAGE_MS = 200L
        const val NUDGE_STRONG_MS = 700L
        const val NUDGE_MAX_DRIFT_MS = 2_500L
        const val NUDGE_GENTLE_DELTA = 0.04f
        const val NUDGE_STRONG_DELTA = 0.08f
        const val DEFAULT_TRACK_SWITCH_SUPPRESS_MS = 3_200L
        const val POST_RESYNC_HOLDOFF_MS = 1_800L
        const val POST_SEEK_HOLDOFF_MS = 3_500L
        const val HOST_SEEK_SETTLED_TOLERANCE_MS = 4_000L

        private const val WS_MAGIC_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val OPCODE_TEXT = 0x1
        private const val OPCODE_CLOSE = 0x8
        private const val OPCODE_PING = 0x9
        private const val OPCODE_PONG = 0xA

        private const val MAX_GUEST_PEERS = 8
        private const val MAX_FRAME_BYTES = 16 * 1024
        private const val MAX_CONTROL_PAYLOAD_BYTES = 125
        private const val MAX_HTTP_HEADER_BYTES = 8 * 1024
        private const val MAX_HTTP_HEADER_LINES = 64
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val HANDSHAKE_READ_TIMEOUT_MS = 5_000
        private const val SOCKET_READ_TIMEOUT_MS = 10_000
        private const val MAX_READ_TIMEOUTS = 3
        private const val READY_GATE_TIMEOUT_MS = 8_000L
        private const val SESSION_ENDED_FLUSH_DELAY_MS = 120L
        private const val REMOTE_PLAY_PAUSE_SUPPRESS_MS = 650L
        private const val PENDING_PLAY_STATE_GRACE_MS = 1_800L
        private const val PLAY_STATE_MISMATCH_THRESHOLD = 2
        private const val DRIFT_CORRECTION_COOLDOWN_MS = 2_500L
        private const val DUPLICATE_SEEK_WINDOW_MS = 120L
        private const val RTT_PROBE_INTERVAL_MS = 2_500L
        private const val MAX_RTT_SAMPLE_MS = 1_000L

        private val EMPTY_BYTES = ByteArray(0)
        private val FRAME_RANDOM = SecureRandom()
        private val WHITESPACE_REGEX = Regex("\\s+")

        fun sanitizeMediaKind(raw: String): String {
            return when (raw.trim().lowercase()) {
                MEDIA_KIND_EPISODE -> MEDIA_KIND_EPISODE
                MEDIA_KIND_IDLE -> MEDIA_KIND_IDLE
                else -> MEDIA_KIND_MOVIE
            }
        }

        fun sanitizeViewerName(raw: String, fallback: String = DEFAULT_VIEWER_NAME): String {
            val cleaned = buildString(raw.length) {
                for (ch in raw) {
                    when {
                        ch.isISOControl() -> append(' ')
                        else -> append(ch)
                    }
                }
            }.replace(WHITESPACE_REGEX, " ").trim().take(MAX_VIEWER_NAME_CHARS).trim()
            return cleaned.ifEmpty { fallback }
        }

        /**
         * Resolves the UI display name shown to Watch Party participants: uses [nickname] when
         * non-blank, otherwise falls back to the canonical [accountUsername].
         */
        fun resolveDisplayName(
            nickname: String,
            accountUsername: String,
            fallback: String = DEFAULT_VIEWER_NAME
        ): String {
            val cleanNick = sanitizeViewerName(nickname, fallback = "")
            if (cleanNick.isNotEmpty()) return cleanNick
            return sanitizeViewerName(accountUsername, fallback = fallback)
        }

        private fun sanitizeChatSessionId(raw: String): String {
            return raw.trim().take(MAX_CHAT_SESSION_ID_CHARS).filter {
                it.isLetterOrDigit() || it == '-' || it == '_'
            }
        }

        private fun sanitizeRelayToken(raw: String, maxLen: Int): String {
            return raw.trim().take(maxLen).filter {
                it.isLetterOrDigit() || it == '-' || it == '_'
            }
        }

        private fun sanitizeChatRoomTitle(raw: String): String {
            val cleaned = buildString(raw.length) {
                for (ch in raw) {
                    append(if (ch.isISOControl()) ' ' else ch)
                }
            }.replace(WHITESPACE_REGEX, " ").trim().take(MAX_CHAT_ROOM_TITLE_CHARS).trim()
            return cleaned.ifEmpty { "Watch Party Chat" }
        }

        private fun monotonicNowMs(): Long = System.nanoTime() / 1_000_000L

        private fun formatRate(rate: Float): String = String.format(java.util.Locale.US, "%.2f", rate)

        private fun readFully(input: InputStream, target: ByteArray): Boolean {
            var offset = 0
            while (offset < target.size) {
                val read = input.read(target, offset, target.size - offset)
                if (read == -1) return false
                offset += read
            }
            return true
        }

        internal fun encodeMessage(msg: SyncMessage): String {
            val safeMeta = msg.metadata?.sanitized()
            val effectiveDuration = if (msg.durationMs > 0L) msg.durationMs else (safeMeta?.durationMs ?: 0L)
            return buildString(if (safeMeta != null) 512 else 160) {
                append("{\"type\":\"")
                append(msg.type.name)
                if (msg.type != MessageType.SESSION_ENDED) {
                    append("\",\"posMs\":")
                    append(msg.posMs)
                } else {
                    append('"')
                }
                if (msg.seq > 0L) {
                    append(",\"seq\":")
                    append(msg.seq)
                }
                if (msg.playStateSeq > 0L) {
                    append(",\"playStateSeq\":")
                    append(msg.playStateSeq)
                }
                if (msg.origin.isNotEmpty() && msg.type != MessageType.SESSION_ENDED) {
                    append(",\"origin\":\"")
                    append(escapeJson(msg.origin))
                    append('"')
                }
                if (msg.reason.isNotEmpty()) {
                    append(",\"reason\":\"")
                    append(escapeJson(msg.reason))
                    append('"')
                }
                if (msg.viewerName.isNotEmpty()) {
                    append(",\"viewerName\":\"")
                    append(escapeJson(msg.viewerName))
                    append('"')
                }
                if (msg.peerId.isNotEmpty()) {
                    append(",\"peerId\":\"")
                    append(escapeJson(msg.peerId))
                    append('"')
                }
                if (msg.mediaEpoch > 0L) {
                    append(",\"mediaEpoch\":")
                    append(msg.mediaEpoch)
                }
                if (msg.mediaKind.isNotEmpty()) {
                    append(",\"mediaKind\":\"")
                    append(escapeJson(msg.mediaKind))
                    append('"')
                }
                if (msg.isPlaying != null) {
                    append(",\"isPlaying\":")
                    append(msg.isPlaying)
                }
                if (msg.type == MessageType.SESSION_ENDED) {
                    append(",\"serverTs\":")
                    append(msg.ts)
                } else {
                    append(",\"ts\":")
                    append(msg.ts)
                }
                if (msg.clientEchoTs > 0L) {
                    append(",\"clientEchoTs\":")
                    append(msg.clientEchoTs)
                }
                if (effectiveDuration > 0L) {
                    append(",\"durationMs\":")
                    append(effectiveDuration)
                }
                if (msg.clientTs > 0L) {
                    append(",\"clientTs\":")
                    append(msg.clientTs)
                }
                if (msg.forceSeek) {
                    append(",\"forceSeek\":true")
                }
                if (msg.chatSessionId.isNotEmpty()) {
                    append(",\"chatSessionId\":\"")
                    append(escapeJson(msg.chatSessionId))
                    append('"')
                }
                if (msg.chatRoomTitle.isNotEmpty()) {
                    append(",\"chatRoomTitle\":\"")
                    append(escapeJson(msg.chatRoomTitle))
                    append('"')
                }
                if (msg.requirePin) {
                    append(",\"requirePin\":true")
                }
                if (msg.reqId.isNotEmpty()) {
                    append(",\"reqId\":\"")
                    append(escapeJson(msg.reqId))
                    append('"')
                }
                if (msg.targetPeerId.isNotEmpty()) {
                    append(",\"targetPeerId\":\"")
                    append(escapeJson(msg.targetPeerId))
                    append('"')
                }
                if (msg.clientPubKey.isNotEmpty()) {
                    append(",\"clientPubKey\":\"")
                    append(escapeJson(msg.clientPubKey))
                    append('"')
                }
                if (msg.serverPubKey.isNotEmpty()) {
                    append(",\"serverPubKey\":\"")
                    append(escapeJson(msg.serverPubKey))
                    append('"')
                }
                if (msg.encIv.isNotEmpty()) {
                    append(",\"encIv\":\"")
                    append(escapeJson(msg.encIv))
                    append('"')
                }
                if (msg.encPayload.isNotEmpty()) {
                    append(",\"encPayload\":\"")
                    append(escapeJson(msg.encPayload))
                    append('"')
                }
                if (msg.error.isNotEmpty()) {
                    append(",\"error\":\"")
                    append(escapeJson(msg.error))
                    append('"')
                }
                if (safeMeta != null) {
                    if (safeMeta.title.isNotBlank()) {
                        append(",\"title\":\"")
                        append(escapeJson(safeMeta.title))
                        append('"')
                    }
                    if (safeMeta.releaseYear.isNotBlank()) {
                        append(",\"releaseYear\":\"")
                        append(escapeJson(safeMeta.releaseYear))
                        append('"')
                    }
                    if (safeMeta.genre.isNotBlank()) {
                        append(",\"genre\":\"")
                        append(escapeJson(safeMeta.genre))
                        append('"')
                    }
                    if (safeMeta.director.isNotBlank()) {
                        append(",\"director\":\"")
                        append(escapeJson(safeMeta.director))
                        append('"')
                    }
                    if (safeMeta.imdbRating.isNotBlank()) {
                        append(",\"imdbRating\":\"")
                        append(escapeJson(safeMeta.imdbRating))
                        append('"')
                    }
                    if (safeMeta.imdbVoteCount.isNotBlank()) {
                        append(",\"imdbVoteCount\":\"")
                        append(escapeJson(safeMeta.imdbVoteCount))
                        append('"')
                    }
                    if (safeMeta.plotSummary.isNotBlank()) {
                        append(",\"plotSummary\":\"")
                        append(escapeJson(safeMeta.plotSummary))
                        append('"')
                    }
                    if (safeMeta.logoUrl.isNotBlank()) {
                        append(",\"logoUrl\":\"")
                        append(escapeJson(safeMeta.logoUrl))
                        append('"')
                    }
                }
                append('}')
            }
        }

        internal fun decodeMessage(raw: String): SyncMessage? {
            val trimmed = raw.trim()
            if (trimmed.length < 2 || !trimmed.startsWith('{') || !trimmed.endsWith('}')) return null
            val fields = parseFlatJsonObject(trimmed) ?: return null
            val typeStr = fields["type"] as? String ?: return null
            val type = runCatching { MessageType.valueOf(typeStr.uppercase()) }.getOrNull() ?: return null
            val posMs = (fields["posMs"] as? Number)?.toLong() ?: 0L
            val seq = (fields["seq"] as? Number)?.toLong() ?: 0L
            val origin = (fields["origin"] as? String).orEmpty()
            val isPlaying = fields["isPlaying"] as? Boolean
            val ts = ((fields["serverTs"] ?: fields["ts"]) as? Number)?.toLong() ?: System.currentTimeMillis()
            val clientEchoTs = (fields["clientEchoTs"] as? Number)?.toLong() ?: 0L
            val durationMs = (fields["durationMs"] as? Number)?.toLong() ?: 0L
            val clientTs = (fields["clientTs"] as? Number)?.toLong() ?: 0L
            val forceSeek = (fields["forceSeek"] as? Boolean) ?: false
            val reason = (fields["reason"] as? String).orEmpty()
            val playStateSeq = (fields["playStateSeq"] as? Number)?.toLong() ?: 0L
            val viewerName = (fields["viewerName"] as? String).orEmpty()
            val peerId = (fields["peerId"] as? String).orEmpty()
            val mediaEpoch = (fields["mediaEpoch"] as? Number)?.toLong() ?: 0L
            val mediaKind = (fields["mediaKind"] as? String).orEmpty()
            val chatSessionId = (fields["chatSessionId"] as? String).orEmpty()
            val chatRoomTitle = (fields["chatRoomTitle"] as? String).orEmpty()
            val requirePin = (fields["requirePin"] as? Boolean) ?: false
            val reqId = (fields["reqId"] as? String).orEmpty()
            val targetPeerId = (fields["targetPeerId"] as? String).orEmpty()
            val clientPubKey = (fields["clientPubKey"] as? String).orEmpty()
            val serverPubKey = (fields["serverPubKey"] as? String).orEmpty()
            val encIv = (fields["encIv"] as? String).orEmpty()
            val encPayload = (fields["encPayload"] as? String).orEmpty()
            val error = (fields["error"] as? String).orEmpty()
            val meta = WatchPartyMediaMetadata(
                title = (fields["title"] as? String).orEmpty(),
                durationMs = durationMs,
                releaseYear = (fields["releaseYear"] as? String).orEmpty(),
                genre = (fields["genre"] as? String).orEmpty(),
                director = (fields["director"] as? String).orEmpty(),
                imdbRating = (fields["imdbRating"] as? String).orEmpty(),
                imdbVoteCount = (fields["imdbVoteCount"] as? String).orEmpty(),
                plotSummary = (fields["plotSummary"] as? String).orEmpty(),
                logoUrl = (fields["logoUrl"] as? String).orEmpty()
            ).sanitized().takeIf { it.hasAnyField() }
            return SyncMessage(
                type = type,
                posMs = posMs,
                seq = seq,
                origin = origin,
                isPlaying = isPlaying,
                ts = ts,
                clientEchoTs = clientEchoTs,
                durationMs = durationMs,
                clientTs = clientTs,
                forceSeek = forceSeek,
                metadata = meta,
                reason = reason,
                playStateSeq = playStateSeq,
                viewerName = viewerName,
                peerId = peerId,
                mediaEpoch = mediaEpoch,
                mediaKind = mediaKind,
                chatSessionId = chatSessionId,
                chatRoomTitle = chatRoomTitle,
                requirePin = requirePin,
                reqId = reqId,
                targetPeerId = targetPeerId,
                clientPubKey = clientPubKey,
                serverPubKey = serverPubKey,
                encIv = encIv,
                encPayload = encPayload,
                error = error
            )
        }

        private fun escapeJson(value: String): String {
            val sb = StringBuilder(value.length + 8)
            for (ch in value) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '"' -> sb.append("\\\"")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (ch.code < 0x20) {
                        sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
            return sb.toString()
        }

        private fun parseFlatJsonObject(json: String): Map<String, Any>? {
            val map = LinkedHashMap<String, Any>(8)
            var idx = 1 // skip '{'
            val len = json.length - 1 // exclude trailing '}'

            fun skipWs() {
                while (idx < len && json[idx].isWhitespace()) idx++
            }

            fun parseString(): String? {
                if (idx >= len || json[idx] != '"') return null
                idx++
                val sb = StringBuilder()
                while (idx < len) {
                    val ch = json[idx++]
                    when (ch) {
                        '"' -> return sb.toString()
                        '\\' -> {
                            if (idx >= len) return null
                            when (val esc = json[idx++]) {
                                '"', '\\', '/' -> sb.append(esc)
                                'b' -> sb.append('\b')
                                'f' -> sb.append('\u000C')
                                'n' -> sb.append('\n')
                                'r' -> sb.append('\r')
                                't' -> sb.append('\t')
                                'u' -> {
                                    if (idx + 4 > len) return null
                                    val hex = json.substring(idx, idx + 4)
                                    val code = hex.toIntOrNull(16) ?: return null
                                    sb.append(code.toChar())
                                    idx += 4
                                }
                                else -> return null
                            }
                        }
                        else -> sb.append(ch)
                    }
                }
                return null
            }

            while (true) {
                skipWs()
                if (idx >= len) break
                val key = parseString() ?: return null
                skipWs()
                if (idx >= len || json[idx++] != ':') return null
                skipWs()
                if (idx >= len) return null

                val value: Any = when (json[idx]) {
                    '"' -> parseString() ?: return null
                    't' -> {
                        if (json.startsWith("true", idx)) {
                            idx += 4
                            true
                        } else return null
                    }
                    'f' -> {
                        if (json.startsWith("false", idx)) {
                            idx += 5
                            false
                        } else return null
                    }
                    'n' -> {
                        if (json.startsWith("null", idx)) {
                            idx += 4
                            ""
                        } else return null
                    }
                    '-', in '0'..'9' -> {
                        val start = idx
                        if (json[idx] == '-') idx++
                        while (idx < len && json[idx] in '0'..'9') idx++
                        val token = json.substring(start, idx)
                        token.toLongOrNull() ?: return null
                    }
                    else -> return null
                }

                map[key] = value
                skipWs()
                if (idx >= len) break
                if (json[idx] == ',') {
                    idx++
                    continue
                }
                return null
            }
            return map
        }
    }
}
