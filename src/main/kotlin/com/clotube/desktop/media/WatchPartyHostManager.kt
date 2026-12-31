package com.clotube.desktop.media

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.ui.components.WatchPartyCallbackBridge
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * App-lifetime singleton owner for the Host Watch Together session.
 *
 * Keeping the LAN HTTP relay (`LanShareServer`), off-heap fan-out buffer (`SharedFanOutBuffer`),
 * and WebSocket control hub (`WatchPartySyncController`) hoisted above individual player screens
 * ensures a Watch Party stays alive seamlessly across:
 * - Movie -> Movie switches (e.g., Up Next in Sequence or browsing back to pick another movie)
 * - Series Episode -> Episode switches
 * - Movie <-> Series switches
 * - Fullscreen toggles and PiP minimize/expand/close transitions
 *
 * The Host Watch Party ends ONLY when the Host explicitly stops it or closes Clotube.
 */
object WatchPartyHostManager {

    private val lifecycleLock = Any()
    private val bridgeTokenSeq = AtomicLong(0L)

    var isActive by mutableStateOf(false)
        private set
    var isStarting by mutableStateOf(false)
        private set
    var shareUrl by mutableStateOf("")
        private set
    var syncUrl by mutableStateOf("")
        private set
    var sessionToken by mutableStateOf("")
        private set
    var guestCount by mutableIntStateOf(0)
        private set
    var participants by mutableStateOf<List<WatchPartySyncController.WatchPartyParticipant>>(emptyList())
        private set
    var statusText by mutableStateOf("")
        private set
    var errorText by mutableStateOf("")
        private set
    var availableInterfaces by mutableStateOf<List<LanShareServer.LanInterface>>(emptyList())
        private set
    var selectedLanAddress by mutableStateOf<String?>(null)
        private set
    var activeMediaId by mutableStateOf("")
        private set
    var activeMediaKind by mutableStateOf(WatchPartySyncController.MEDIA_KIND_IDLE)
        private set
    var activeMediaTitle by mutableStateOf("")
        private set
    var mediaEpoch by mutableLongStateOf(0L)
        private set

    @Volatile var controller: WatchPartySyncController? = null
        private set
    @Volatile var fanOutBuffer: SharedFanOutBuffer? = null
        private set
    @Volatile var callbackBridge: WatchPartyCallbackBridge? = null
        private set

    @Volatile private var activeBridgeToken: Long = 0L
    @Volatile private var activeFallbackRestoreRate: (() -> Unit)? = null
    @Volatile var openChatRelayListener: WatchPartySyncController.Listener? = null
    private val viewerEventListeners = CopyOnWriteArrayList<(viewerName: String, peerId: String, isJoin: Boolean) -> Unit>()
    private val viewerActionListeners = CopyOnWriteArrayList<(viewerName: String, action: String, posMs: Long, peerId: String) -> Unit>()

    fun refreshInterfaces() {
        availableInterfaces = LanShareServer.listLanInterfaces()
    }

    fun selectLanInterfaceAddress(chosenAddress: String?) {
        selectedLanAddress = chosenAddress
        availableInterfaces = LanShareServer.listLanInterfaces()
    }

    fun addViewerEventListener(listener: (viewerName: String, peerId: String, isJoin: Boolean) -> Unit): () -> Unit {
        viewerEventListeners.add(listener)
        return { viewerEventListeners.remove(listener) }
    }

    fun addViewerActionListener(listener: (viewerName: String, action: String, posMs: Long, peerId: String) -> Unit): () -> Unit {
        viewerActionListeners.add(listener)
        return { viewerActionListeners.remove(listener) }
    }

    fun startHostSession(
        mediaId: String,
        mediaKind: String,
        initialMetadata: WatchPartyMediaMetadata,
        accessToken: String,
        hostViewerName: String,
        bindOverride: String? = null,
        hostAccountUsername: String = ""
    ): Boolean {
        if (mediaId.isBlank()) {
            errorText = "No active media to share."
            return false
        }
        synchronized(lifecycleLock) {
            if (isActive || isStarting) return isActive
            isStarting = true
            errorText = ""

            val interfaces = LanShareServer.listLanInterfaces()
            availableInterfaces = interfaces
            val targetInterface = bindOverride?.let { addr -> interfaces.firstOrNull { it.address == addr } }
                ?: selectedLanAddress?.let { addr -> interfaces.firstOrNull { it.address == addr } }
                ?: interfaces.firstOrNull()
            if (targetInterface == null) {
                isStarting = false
                errorText = "No LAN or Tailscale adapter detected."
                return false
            }

            val createdBuffer = try {
                SharedFanOutBuffer(
                    fileId = mediaId,
                    initialTotalSize = -1L,
                    initialContentType = "application/octet-stream",
                    strictSync = true
                )
            } catch (_: Exception) {
                isStarting = false
                errorText = "Unable to allocate fan-out buffer."
                return false
            }

            LocalStreamServer.attachFanOutBuffer(createdBuffer)
            val driveFallback = createDriveFallback(mediaId, createdBuffer, accessToken)
            val session = LanShareServer.startSession(
                buffer = createdBuffer,
                bindAddress = targetInterface.address,
                port = 0,
                fallbackProvider = driveFallback
            )
            if (session == null) {
                LocalStreamServer.detachFanOutBuffer(createdBuffer)
                createdBuffer.close()
                isStarting = false
                errorText = "Failed to bind LAN HTTP listener."
                return false
            }

            val bridge = WatchPartyCallbackBridge(
                onPipGuestCountChanged = { count -> guestCount = count }
            )
            val createdController = WatchPartySyncController(
                listener = object : WatchPartySyncController.Listener {
                    override fun onRemotePlay(posMs: Long, seq: Long, origin: String) {
                        bridge.onRemotePlay(posMs, seq, origin)
                    }

                    override fun onRemotePause(posMs: Long, seq: Long, origin: String) {
                        bridge.onRemotePause(posMs, seq, origin)
                    }

                    override fun onRemoteSeek(posMs: Long, seq: Long, origin: String) {
                        bridge.onRemoteSeek(posMs, seq, origin)
                    }

                    override fun onRemoteBuffering(posMs: Long, seq: Long, origin: String) {
                        bridge.onRemoteBuffering(posMs, seq, origin)
                    }

                    override fun onRemoteReady(posMs: Long, seq: Long, origin: String) {
                        bridge.onRemoteReady(posMs, seq, origin)
                    }

                    override fun onPeerCountChanged(connectedGuests: Int) {
                        guestCount = connectedGuests
                        refreshParticipants()
                        bridge.onPeerCountChanged(connectedGuests)
                    }

                    override fun onViewerJoined(viewerName: String, peerId: String) {
                        refreshParticipants()
                        for (cb in viewerEventListeners) {
                            try { cb(viewerName, peerId, true) } catch (_: Throwable) {}
                        }
                        bridge.onViewerJoined(viewerName, peerId)
                    }

                    override fun onViewerLeft(viewerName: String, peerId: String) {
                        refreshParticipants()
                        for (cb in viewerEventListeners) {
                            try { cb(viewerName, peerId, false) } catch (_: Throwable) {}
                        }
                        bridge.onViewerLeft(viewerName, peerId)
                    }

                    override fun onViewerAction(viewerName: String, action: String, posMs: Long, peerId: String) {
                        for (cb in viewerActionListeners) {
                            try { cb(viewerName, action, posMs, peerId) } catch (_: Throwable) {}
                        }
                        bridge.onViewerAction(viewerName, action, posMs, peerId)
                    }

                    override fun onOpenChatAnnounced(announcement: WatchPartySyncController.OpenChatAnnouncement) {
                        openChatRelayListener?.onOpenChatAnnounced(announcement)
                    }

                    override fun onOpenChatUnannounced(chatSessionId: String) {
                        openChatRelayListener?.onOpenChatUnannounced(chatSessionId)
                    }

                    override fun onOpenChatAnnounceRejected(
                        existingAnnouncement: WatchPartySyncController.OpenChatAnnouncement?,
                        reason: String
                    ) {
                        openChatRelayListener?.onOpenChatAnnounceRejected(existingAnnouncement, reason)
                    }

                    override fun onOpenChatJoinRequest(
                        chatSessionId: String,
                        reqId: String,
                        requesterPeerId: String,
                        requesterName: String,
                        clientPubKey: String
                    ) {
                        openChatRelayListener?.onOpenChatJoinRequest(
                            chatSessionId,
                            reqId,
                            requesterPeerId,
                            requesterName,
                            clientPubKey
                        )
                    }

                    override fun onOpenChatJoinGrant(
                        chatSessionId: String,
                        reqId: String,
                        serverPubKey: String,
                        encIv: String,
                        encPayload: String,
                        error: String
                    ) {
                        openChatRelayListener?.onOpenChatJoinGrant(
                            chatSessionId,
                            reqId,
                            serverPubKey,
                            encIv,
                            encPayload,
                            error
                        )
                    }

                    override fun onDisconnected(reason: String) {
                        bridge.onDisconnected(reason)
                    }
                },
                stateProvider = {
                    bridge.stateProvider?.invoke() ?: idleSnapshot()
                }
            )

            val cleanKind = WatchPartySyncController.sanitizeMediaKind(mediaKind)
            val cleanMeta = initialMetadata.sanitized()
            val endpoint = createdController.startHost(
                bindAddress = session.bindAddress,
                sessionToken = session.sessionToken,
                port = 0,
                initialMetadata = cleanMeta,
                hostViewerName = hostViewerName,
                initialMediaEpoch = session.mediaEpoch,
                initialMediaKind = cleanKind,
                hostAccountUsername = hostAccountUsername
            )
            if (endpoint == null) {
                createdController.stop(broadcastEnd = false)
                LanShareServer.stop()
                LocalStreamServer.detachFanOutBuffer(createdBuffer)
                createdBuffer.close()
                isStarting = false
                errorText = "Failed to start LAN sync listener."
                return false
            }

            fanOutBuffer = createdBuffer
            callbackBridge = bridge
            controller = createdController
            shareUrl = if (endpoint.port in 1..65535) {
                "${session.shareUrl}?sync=${endpoint.port}"
            } else {
                session.shareUrl
            }
            syncUrl = endpoint.syncUrl
            sessionToken = session.sessionToken
            guestCount = 0
            errorText = ""
            statusText = "Ready on ${targetInterface.kind.name.lowercase().replaceFirstChar { it.uppercase() }}"
            activeMediaId = mediaId
            activeMediaKind = cleanKind
            activeMediaTitle = cleanMeta.title
            mediaEpoch = session.mediaEpoch
            isStarting = false
            isActive = true
            refreshParticipants()
            println("[WatchPartyHostManager] Persistent Watch Party started epoch=${session.mediaEpoch} media=$mediaId")
            return true
        }
    }

    /**
     * Switches the active movie/episode inside the already-running Watch Party session.
     * Preserves the listening HTTP/WS ports, invite URL, token, and all connected Guests.
     *
     * No-op if the Watch Party is not active or if [mediaId] is already the active media item
     * (e.g., during fullscreen toggles or PiP expand).
     */
    fun switchMediaIfActive(
        mediaId: String,
        mediaKind: String,
        metadata: WatchPartyMediaMetadata,
        accessToken: String,
        posMs: Long = 0L,
        isPlaying: Boolean = false
    ) {
        if (mediaId.isBlank()) return
        synchronized(lifecycleLock) {
            val activeController = controller ?: return
            if (!isActive || !activeController.isRunning()) return
            if (activeMediaId == mediaId && activeMediaKind != WatchPartySyncController.MEDIA_KIND_IDLE) {
                return
            }

            val previousBuffer = fanOutBuffer
            val newBuffer = try {
                SharedFanOutBuffer(
                    fileId = mediaId,
                    initialTotalSize = -1L,
                    initialContentType = "application/octet-stream",
                    strictSync = true
                )
            } catch (e: Exception) {
                System.err.println("[WatchPartyHostManager] Failed to allocate buffer for media switch: ${e.message}")
                return
            }

            val driveFallback = createDriveFallback(mediaId, newBuffer, accessToken)
            LocalStreamServer.attachFanOutBuffer(newBuffer)
            val updatedSession = LanShareServer.switchSessionMedia(newBuffer, driveFallback)
            if (updatedSession == null) {
                LocalStreamServer.detachFanOutBuffer(newBuffer)
                newBuffer.close()
                if (previousBuffer != null && !previousBuffer.isClosed()) {
                    LocalStreamServer.attachFanOutBuffer(previousBuffer)
                }
                return
            }

            // Old buffer is already closed by LanShareServer.switchSessionMedia; clear our ref.
            fanOutBuffer = newBuffer
            val cleanKind = WatchPartySyncController.sanitizeMediaKind(mediaKind)
            val cleanMeta = metadata.sanitized()
            activeMediaId = mediaId
            activeMediaKind = cleanKind
            activeMediaTitle = cleanMeta.title
            mediaEpoch = updatedSession.mediaEpoch
            statusText = "Live"

            activeController.switchHostMedia(
                mediaEpoch = updatedSession.mediaEpoch,
                mediaKind = cleanKind,
                metadata = cleanMeta,
                posMs = posMs,
                isPlaying = isPlaying
            )
            println("[WatchPartyHostManager] Switched Watch Party media -> epoch=${updatedSession.mediaEpoch} kind=$cleanKind title='${cleanMeta.title}'")
        }
    }

    /**
     * Moves the active Watch Party into lobby/idle mode when the Host exits a player screen
     * back to browsing without explicitly stopping the Watch Party.
     */
    fun enterIdleIfActive() {
        synchronized(lifecycleLock) {
            val activeController = controller ?: return
            if (!isActive || !activeController.isRunning()) return
            if (activeMediaKind == WatchPartySyncController.MEDIA_KIND_IDLE && activeMediaId.isEmpty()) {
                return
            }
            val previousBuffer = fanOutBuffer
            fanOutBuffer = null
            LocalStreamServer.detachFanOutBuffer(previousBuffer)
            val updatedSession = LanShareServer.clearSessionMediaForIdle()
            val nextEpoch = updatedSession?.mediaEpoch ?: (mediaEpoch + 1L)
            activeMediaId = ""
            activeMediaKind = WatchPartySyncController.MEDIA_KIND_IDLE
            activeMediaTitle = ""
            mediaEpoch = nextEpoch
            statusText = "Idle • Waiting for title"
            activeController.enterHostIdle(nextEpoch)
            println("[WatchPartyHostManager] Watch Party entered idle lobby (epoch=$nextEpoch, guests=$guestCount)")
        }
    }

    fun updateSharedMetadata(metadata: WatchPartyMediaMetadata) {
        if (!isActive || activeMediaKind == WatchPartySyncController.MEDIA_KIND_IDLE) return
        val clean = metadata.sanitized()
        if (clean.title.isNotBlank() && !WatchPartyMediaMetadata.isPlaceholderWatchPartyTitle(clean.title)) {
            activeMediaTitle = clean.title
        }
        controller?.updateSharedMetadata(clean)
    }

    fun syncAllGuests(posMs: Long, durationMs: Long, isPlaying: Boolean): Int {
        if (!isActive || activeMediaKind == WatchPartySyncController.MEDIA_KIND_IDLE) return 0
        return controller?.syncAllGuests(posMs, durationMs, isPlaying) ?: 0
    }

    fun bindPlayerBridge(
        listener: WatchPartySyncController.Listener,
        stateProvider: () -> WatchPartySyncController.PlaybackSnapshot,
        onRestorePlaybackRate: (() -> Unit)? = null
    ): Long {
        val token = bridgeTokenSeq.incrementAndGet()
        activeBridgeToken = token
        activeFallbackRestoreRate = onRestorePlaybackRate
        callbackBridge?.let { bridge ->
            bridge.listener = listener
            bridge.stateProvider = stateProvider
        }
        return token
    }

    fun unbindPlayerBridge(token: Long) {
        if (token == 0L || activeBridgeToken != token) return
        activeBridgeToken = 0L
        activeFallbackRestoreRate = null
        callbackBridge?.let { bridge ->
            bridge.listener = null
            bridge.stateProvider = { idleSnapshot() }
        }
    }

    fun changeLanInterface(
        chosenAddress: String?,
        accessToken: String,
        hostViewerName: String,
        hostAccountUsername: String = ""
    ) {
        selectLanInterfaceAddress(chosenAddress)
        if (!isActive) return
        val savedMediaId = activeMediaId
        val savedKind = activeMediaKind
        val savedTitle = activeMediaTitle
        stopHostSession(reason = "host_changed_adapter")
        if (savedMediaId.isNotBlank() && savedKind != WatchPartySyncController.MEDIA_KIND_IDLE) {
            startHostSession(
                mediaId = savedMediaId,
                mediaKind = savedKind,
                initialMetadata = WatchPartyMediaMetadata(title = savedTitle),
                accessToken = accessToken,
                hostViewerName = hostViewerName,
                bindOverride = chosenAddress,
                hostAccountUsername = hostAccountUsername
            )
        }
    }

    /**
     * Terminates the active Host Watch Party session completely (explicit Stop or app close).
     * Mandatory teardown order:
     * 1) restore playback speed -> 2) notifySessionEndedAndStop -> 3) LanShareServer.stop ->
     * 4) detachFanOutBuffer -> 5) buffer.close()
     */
    fun stopHostSession(reason: String = "host_closed") {
        val prevController: WatchPartySyncController?
        val prevBuffer: SharedFanOutBuffer?
        val prevRestoreRate: (() -> Unit)?

        synchronized(lifecycleLock) {
            prevController = controller
            prevBuffer = fanOutBuffer
            prevRestoreRate = activeFallbackRestoreRate
            if (!isActive && prevController == null && prevBuffer == null) {
                return
            }
            controller = null
            callbackBridge = null
            fanOutBuffer = null
            activeBridgeToken = 0L
            activeFallbackRestoreRate = null
            isActive = false
            isStarting = false
            shareUrl = ""
            syncUrl = ""
            sessionToken = ""
            guestCount = 0
            participants = emptyList()
            statusText = ""
            errorText = ""
            activeMediaId = ""
            activeMediaKind = WatchPartySyncController.MEDIA_KIND_IDLE
            activeMediaTitle = ""
            mediaEpoch = 0L
        }

        try { prevRestoreRate?.invoke() } catch (_: Throwable) {}
        try { prevController?.notifySessionEndedAndStop(reason) } catch (_: Exception) {}
        try { LanShareServer.stop() } catch (_: Exception) {}
        try { LocalStreamServer.detachFanOutBuffer(prevBuffer) } catch (_: Exception) {}
        try { prevBuffer?.close() } catch (_: Exception) {}
        println("[WatchPartyHostManager] Watch Party stopped (reason=$reason)")
    }

    private fun refreshParticipants() {
        participants = controller?.connectedParticipantsSnapshot().orEmpty()
    }

    private fun createDriveFallback(
        mediaId: String,
        buffer: SharedFanOutBuffer,
        accessToken: String
    ): LanShareServer.RangeFallbackProvider {
        return object : LanShareServer.RangeFallbackProvider {
            override fun probeMetadata(): LanShareServer.StreamMetadata? {
                val meta = LocalStreamServer.probeDriveMetadata(mediaId, accessToken) ?: return null
                return LanShareServer.StreamMetadata(meta.totalSize, meta.contentType)
            }

            override fun openRange(startOffset: Long, endInclusive: Long): InputStream? {
                val stream = LocalStreamServer.openDriveRangeStream(
                    fileId = mediaId,
                    startOffset = startOffset,
                    endInclusive = endInclusive,
                    fallbackToken = accessToken
                ) ?: return null
                if (stream.totalSize > 0L || !stream.contentType.isNullOrBlank()) {
                    buffer.updateMetadata(stream.totalSize, stream.contentType)
                }
                return stream
            }
        }
    }

    private fun idleSnapshot(): WatchPartySyncController.PlaybackSnapshot {
        return WatchPartySyncController.PlaybackSnapshot(
            posMs = 0L,
            isPlaying = false,
            isBuffering = false,
            isScrubbing = false,
            isFrameReady = false,
            baseRate = DesktopAppSettings.state.defaultSpeed,
            durationMs = 0L
        )
    }

    /**
     * Appends `?m=<epoch>` (or `&m=<epoch>`) to a Guest stream base URL without disturbing
     * existing query parameters or duplicating `m`.
     */
    fun appendMediaEpochToStreamUrl(baseStreamUrl: String, epoch: Long): String {
        val trimmed = baseStreamUrl.trim()
        if (trimmed.isEmpty() || epoch <= 0L) return trimmed
        val base = trimmed.substringBefore('?')
        val existingQuery = if (trimmed.contains('?')) trimmed.substringAfter('?') else ""
        val filtered = existingQuery
            .split('&')
            .filter { it.isNotEmpty() && !it.startsWith("m=") }
        val newQuery = (filtered + "m=$epoch").joinToString("&")
        return "$base?$newQuery"
    }
}
