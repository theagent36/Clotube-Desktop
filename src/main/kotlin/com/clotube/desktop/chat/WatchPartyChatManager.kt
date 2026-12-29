package com.clotube.desktop.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.data.DesktopProfileManager
import com.clotube.desktop.media.DirectMemoryVideoPlayer
import com.clotube.desktop.media.LanShareServer
import com.clotube.desktop.media.LibMpvLoader
import com.clotube.desktop.media.LibMpvVideoPlayer
import com.clotube.desktop.media.VideoEngineType
import com.clotube.desktop.media.VideoPlayer
import com.clotube.desktop.media.VideoPlayerConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.math.PI
import kotlin.math.sin

/**
 * App-lifetime singleton coordinating Clotube's completely decoupled Watch Party Chat.
 *
 * Design invariants (Rev 5):
 * - Completely independent of `WatchPartyHostManager` (`Stream Host ≠ Chat Host`).
 * - NOT stored inside `MoviePipSession` so `v2.4.8`'s `onActivePlayerChanged` /
 *   `minimizeActiveMovieToPip()` session rebuilds never disrupt Chat state.
 * - Survives movie/episode switches, idle lobby, fullscreen toggles, and Global Miniplayer mode.
 */
object WatchPartyChatManager {

    enum class ConnectionState {
        DISCONNECTED,
        CONNECTING,
        KNOCKING,
        CONNECTED,
        RECONNECTING,
        ERROR
    }

    data class MediaPreviewRequest(
        val attachment: ChatAttachment,
        val senderDisplayName: String,
        val sentAtMs: Long,
        val localFile: File? = null,
        val isLoading: Boolean = false,
        val error: String? = null
    )

    data class PendingSnapshot(
        val previewBitmap: ImageBitmap,
        val file: File,
        val capturedAtPosMs: Long?,
        val width: Int,
        val height: Int
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleLock = Any()

    val tempRootDir: File by lazy {
        File(DesktopProfileManager.appDataRoot, "temp/watchparty-chat").apply { mkdirs() }
    }
    val historyRootDir: File by lazy {
        File(DesktopProfileManager.appDataRoot, "chat-history").apply { mkdirs() }
    }
    private val clientDownloadsDir: File by lazy {
        File(tempRootDir, "client-downloads").apply { mkdirs() }
    }

    // Hosting state (independent of Stream Host)
    var isHosting by mutableStateOf(false)
        private set
    var isStartingHost by mutableStateOf(false)
        private set
    var hostInviteUrl by mutableStateOf("")
        private set
    var hostBindAddress by mutableStateOf("")
        private set
    var hostPort by mutableIntStateOf(0)
        private set
    var hostRoomArchiveId by mutableStateOf("")
        private set
    var hostMode by mutableStateOf("")
        private set
    var hostPin by mutableStateOf("")
        private set
    var requireApproval by mutableStateOf(true)
        private set
    var hostError by mutableStateOf("")
        private set
    var heapStats by mutableStateOf(ChatHeapStats())
        private set
    var pendingKnocks by mutableStateOf<List<ChatKnockRequest>>(emptyList())
        private set
    var securityAlerts by mutableStateOf<List<ChatSecurityAlert>>(emptyList())
        private set
    var savedArchives by mutableStateOf<List<ChatSavedRoomMeta>>(emptyList())
        private set
    var availableInterfaces by mutableStateOf<List<LanShareServer.LanInterface>>(emptyList())
        private set
    var selectedInterfaceAddress by mutableStateOf<String?>(null)
        private set

    // Room / client state
    var connectionState by mutableStateOf(ConnectionState.DISCONNECTED)
        private set
    var connectionError by mutableStateOf("")
        private set
    var roomTitle by mutableStateOf("Watch Party Chat")
        private set
    var activeMediaTitle by mutableStateOf<String?>(null)
        private set

    fun updateActiveMediaTitle(title: String?) {
        val normalized = title?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized != activeMediaTitle) {
            activeMediaTitle = normalized
        }
    }
    var roomId by mutableStateOf("")
        private set
    var myPeerId by mutableStateOf("")
        private set
    var myAccountUsername by mutableStateOf("")
        private set
    var myDisplayName by mutableStateOf("")
        private set
    var isSelfChatHost by mutableStateOf(false)
        private set
    var messages by mutableStateOf<List<ChatMessageRecord>>(emptyList())
        private set
    var pinnedMsgIds by mutableStateOf<List<String>>(emptyList())
        private set
    var participants by mutableStateOf<List<ChatParticipant>>(emptyList())
        private set
    var typingPeers by mutableStateOf<Map<String, String>>(emptyMap()) // peerId -> displayName
        private set
    var hasMoreHistory by mutableStateOf(false)
        private set
    var oldestSeq by mutableLongStateOf(0L)
        private set
    var isLoadingHistory by mutableStateOf(false)
        private set
    var unreadCount by mutableIntStateOf(0)
        private set
    var roomSafetyFingerprint by mutableStateOf("")
        private set
    val e2eeCaveatNote: String =
        "E2EE active (server blind). Live participating devices hold the ephemeral room key in RAM while open; closing chat wipes it permanently so saved host archives cannot be decrypted without the original invite key."
    var uploadProgress by mutableStateOf<Float?>(null)
        private set
    var uploadStatusText by mutableStateOf("")
        private set
    var uploadError by mutableStateOf("")
        private set
    var isDragOverChatDrawer by mutableStateOf(false)
    var dropNoticeText by mutableStateOf("")
        private set

    // Shared UI overlay states
    var isDrawerOpen by mutableStateOf(false)
    var isHostPanelOpen by mutableStateOf(false)
    var isComposerFocused by mutableStateOf(false)
    var hostClosedNoticeVisible by mutableStateOf(false)
        private set
    var hostClosedReason by mutableStateOf("")
        private set
    var chatPanelResetNonce by mutableIntStateOf(0)
        private set
    var replyTarget by mutableStateOf<ChatMessageRecord?>(null)
    var editingTarget by mutableStateOf<ChatMessageRecord?>(null)
    var activeMediaPreview by mutableStateOf<MediaPreviewRequest?>(null)
        private set
    var pendingSnapshot by mutableStateOf<PendingSnapshot?>(null)
        private set
    var isCapturingSnapshot by mutableStateOf(false)
        private set

    @Volatile var activeFrameProvider: (() -> Pair<ImageBitmap?, Long?>)? = null
    @Volatile private var serverHandle: ChatServerLauncher.ChatServerHandle? = null
    @Volatile private var chatClient: WatchPartyChatClient? = null
    @Volatile private var activeClipPlayer: VideoPlayer? = null
    @Volatile private var lastChimeMs: Long = 0L
    @Volatile private var suppressNextHostClosedNotice: Boolean = false
    private val inFlightThumbs = ConcurrentHashMap.newKeySet<String>()
    private val chatToastListeners = CopyOnWriteArrayList<(senderDisplayName: String, preview: String) -> Unit>()
    private val thumbBitmapState = mutableStateOf(0) // bump to trigger Compose reads after thumb load

    fun addChatToastListener(listener: (senderDisplayName: String, preview: String) -> Unit): () -> Unit {
        chatToastListeners.add(listener)
        return { chatToastListeners.remove(listener) }
    }

    private fun formatChatToastPreview(msg: ChatMessageRecord): String {
        val att = msg.attachment
        if (att != null) {
            return when {
                att.fileName.contains("snapshot", ignoreCase = true) -> "sent a snapshot"
                att.kind.equals("video", ignoreCase = true) -> "sent a video"
                else -> "sent a photo"
            }
        }
        val normalized = msg.text.replace(Regex("\\s+"), " ").trim()
        return if (normalized.length > 60) normalized.take(59).trimEnd() + "…" else normalized
    }

    init {
        // Startup orphan sweep touches ONLY ephemeral temp folder — never chat-history/.
        ChatMediaStore.sweepOrphanTempDirs(tempRootDir)
        clientDownloadsDir.mkdirs()
        refreshSavedArchives()
        refreshInterfaces()
    }

    val isConnected: Boolean
        get() = connectionState == ConnectionState.CONNECTED

    val isActiveOrHosting: Boolean
        get() = isHosting || connectionState != ConnectionState.DISCONNECTED

    fun refreshInterfaces() {
        availableInterfaces = LanShareServer.listLanInterfaces()
        if (selectedInterfaceAddress == null || availableInterfaces.none { it.address == selectedInterfaceAddress }) {
            selectedInterfaceAddress = availableInterfaces.firstOrNull()?.address
        }
    }

    fun selectInterfaceAddress(address: String?) {
        selectedInterfaceAddress = address
    }

    fun refreshSavedArchives() {
        savedArchives = ChatHistorySpillStore.listSavedArchives(historyRootDir)
    }

    fun deleteSavedArchive(roomArchiveId: String) {
        scope.launch {
            ChatHistorySpillStore.deleteSavedArchive(historyRootDir, roomArchiveId)
            refreshSavedArchives()
        }
    }

    fun openDrawer() {
        unreadCount = 0
        val hasLiveOrPendingSession = isHosting ||
            isConnected ||
            connectionState == ConnectionState.CONNECTING ||
            connectionState == ConnectionState.KNOCKING ||
            connectionState == ConnectionState.RECONNECTING
        if (!hasLiveOrPendingSession && messages.isEmpty()) {
            // Reopening after a chat ended lands cleanly on the original Host / Join chooser.
            isDrawerOpen = false
            isComposerFocused = false
            chatPanelResetNonce += 1
            isHostPanelOpen = true
            return
        }
        isDrawerOpen = true
    }

    fun dismissHostClosedNotice() {
        hostClosedNoticeVisible = false
        hostClosedReason = ""
        isDrawerOpen = false
        isComposerFocused = false
        chatPanelResetNonce += 1
        isHostPanelOpen = true
    }

    /**
     * Suppresses the standalone "The host closed the chat" modal when the parent
     * Watch Party already ended (e.g., Guest sees the single `Watch Party Ended` modal).
     */
    fun suppressHostClosedNotice() {
        suppressNextHostClosedNotice = true
        hostClosedNoticeVisible = false
        hostClosedReason = ""
    }

    fun closeDrawer() {
        isDrawerOpen = false
        isComposerFocused = false
        isDragOverChatDrawer = false
    }

    fun toggleDrawer() {
        if (isDrawerOpen) closeDrawer() else openDrawer()
    }

    fun startHosting(
        roomTitle: String,
        accountUsername: String,
        nickname: String,
        pin: String = hostPin,
        requireApproval: Boolean = this.requireApproval,
        heapCapMb: Int = DesktopAppSettings.state.chatHeapCapMb,
        mediaQuotaMb: Int = DesktopAppSettings.state.chatMediaQuotaMb,
        keepHistoryOnExit: Boolean = DesktopAppSettings.state.chatKeepHistoryOnExit,
        keepMediaOnExit: Boolean = DesktopAppSettings.state.chatKeepMediaOnExit,
        resumeRoomArchiveId: String? = null,
        bindAddressOverride: String? = null
    ) {
        val cleanTitle = ChatProtocolConstants.sanitizeRoomTitle(roomTitle)
        val cleanAccount = ChatProtocolConstants.sanitizeAccountUsername(accountUsername, fallback = "Host")
        val cleanDisplay = ChatProtocolConstants.resolveDisplayName(nickname, cleanAccount, fallback = cleanAccount)
        val cleanPin = ChatProtocolConstants.sanitizePin(pin)
        val clampedHeap = ChatProtocolConstants.clampHeapCapMb(heapCapMb)
        val clampedQuota = ChatProtocolConstants.clampMediaQuotaMb(mediaQuotaMb)

        scope.launch {
            synchronized(lifecycleLock) {
                if (isHosting || isStartingHost) return@launch
                isStartingHost = true
                hostError = ""
            }

            refreshInterfaces()
            val bindIp = bindAddressOverride?.takeIf { it.isNotBlank() }
                ?: selectedInterfaceAddress?.takeIf { it.isNotBlank() }
                ?: availableInterfaces.firstOrNull()?.address
                ?: "127.0.0.1"

            val token = WatchPartyChatCrypto.generateRandomToken(24)
            val bootstrapSecret = WatchPartyChatCrypto.generateRandomToken(24)
            val cfg = ChatServerStartConfig(
                bindAddress = bindIp,
                port = 0,
                sessionToken = token,
                roomTitle = cleanTitle,
                hostAccountUsername = cleanAccount,
                hostDisplayName = cleanDisplay,
                pin = cleanPin,
                requireApproval = requireApproval,
                heapCapMb = clampedHeap,
                mediaQuotaMb = clampedQuota,
                keepHistoryOnExit = keepHistoryOnExit,
                keepMediaOnExit = keepMediaOnExit,
                tempRootDir = tempRootDir.absolutePath,
                historyRootDir = historyRootDir.absolutePath,
                resumeRoomArchiveId = resumeRoomArchiveId,
                hostBootstrapSecret = bootstrapSecret
            )

            try {
                suppressNextHostClosedNotice = false
                securityAlerts = emptyList()
                pendingKnocks = emptyList()
                // Layer-2 E2EE room key stays strictly client-side in the `#` invite fragment — NEVER passed to ChatServerStartConfig.
                val roomKeyBytes = WatchPartyChatCrypto.generateRoomContentKey()
                val roomKeyB64 = WatchPartyChatCrypto.encodeKeyBase64(roomKeyBytes)
                try {
                    val handle = ChatServerLauncher.launch(cfg, onEvent = ::onServerEvent)
                    serverHandle = handle
                    isHosting = true
                    isStartingHost = false
                    hostInviteUrl = ChatProtocolConstants.buildInviteUrl(
                        hostIp = handle.bindAddress,
                        port = handle.port,
                        token = token,
                        requirePin = cleanPin.length >= ChatProtocolConstants.MIN_PIN_LENGTH,
                        roomKeyB64 = roomKeyB64
                    )
                    hostBindAddress = handle.bindAddress
                    hostPort = handle.port
                    hostRoomArchiveId = handle.roomArchiveId
                    hostMode = handle.mode
                    hostPin = cleanPin
                    roomSafetyFingerprint = WatchPartyChatCrypto.safetyFingerprint(roomKeyBytes)
                    this@WatchPartyChatManager.requireApproval = requireApproval
                    this@WatchPartyChatManager.roomTitle = cleanTitle
                    isSelfChatHost = true

                    // Automatically join our own Chat Server using the private bootstrap secret.
                    connectClientInternal(
                        host = handle.bindAddress,
                        port = handle.port,
                        token = token,
                        pin = cleanPin,
                        accountUsername = cleanAccount,
                        displayName = cleanDisplay,
                        initialReconnectKey = bootstrapSecret,
                        roomContentKey = roomKeyBytes
                    )
                } finally {
                    WatchPartyChatCrypto.zeroize(roomKeyBytes)
                }
            } catch (e: Exception) {
                isStartingHost = false
                isHosting = false
                hostError = e.message ?: "Failed to start Chat Server"
            }
        }
    }

    fun stopHosting(reason: String = "chat_host_closed") {
        scope.launch {
            stopHostingBlocking(reason)
            refreshSavedArchives()
        }
    }

    fun joinWithInvite(
        inviteInput: String,
        pin: String,
        accountUsername: String,
        nickname: String
    ): Boolean {
        val parsed = ChatProtocolConstants.parseInviteUrl(inviteInput)
        if (parsed == null) {
            connectionState = ConnectionState.ERROR
            connectionError = "Invalid Chat invite link."
            return false
        }
        val decodedRoomKey = parsed.roomKeyB64?.let { WatchPartyChatCrypto.decodeKeyBase64(it) }
        if (decodedRoomKey == null) {
            connectionState = ConnectionState.ERROR
            connectionError = "Invite link is missing the E2EE room key (#...&rk=...)."
            return false
        }
        val cleanAccount = ChatProtocolConstants.sanitizeAccountUsername(accountUsername, fallback = "Viewer")
        val cleanDisplay = ChatProtocolConstants.resolveDisplayName(nickname, cleanAccount, fallback = cleanAccount)
        val cleanPin = ChatProtocolConstants.sanitizePin(pin)
        suppressNextHostClosedNotice = false
        isSelfChatHost = false
        roomSafetyFingerprint = WatchPartyChatCrypto.safetyFingerprint(decodedRoomKey)
        try {
            connectClientInternal(
                host = parsed.host,
                port = parsed.port,
                token = parsed.token,
                pin = cleanPin,
                accountUsername = cleanAccount,
                displayName = cleanDisplay,
                initialReconnectKey = null,
                roomContentKey = decodedRoomKey
            )
        } finally {
            WatchPartyChatCrypto.zeroize(decodedRoomKey)
        }
        return true
    }

    fun leaveChat() {
        val client = synchronized(lifecycleLock) {
            val c = chatClient
            chatClient = null
            c
        }
        try { client?.close() } catch (_: Exception) {}
        resetClientState(ConnectionState.DISCONNECTED, "")
    }

    fun updateHostPin(newPin: String) {
        val clean = ChatProtocolConstants.sanitizePin(newPin)
        hostPin = clean
        serverHandle?.sendCommand(ChatControlCommand(cmd = "SET_PIN", pin = clean))
    }

    fun updateRequireApproval(enabled: Boolean) {
        requireApproval = enabled
        serverHandle?.sendCommand(ChatControlCommand(cmd = "SET_REQUIRE_APPROVAL", requireApproval = enabled))
    }

    fun updateKeepHistoryOnExit(keepHistory: Boolean, keepMedia: Boolean = DesktopAppSettings.state.chatKeepMediaOnExit) {
        DesktopAppSettings.update { copy(chatKeepHistoryOnExit = keepHistory, chatKeepMediaOnExit = keepMedia) }
        serverHandle?.sendCommand(
            ChatControlCommand(cmd = "SET_KEEP_HISTORY", keepHistoryOnExit = keepHistory, keepMediaOnExit = keepMedia)
        )
    }

    fun updateMediaQuotaMb(quotaMb: Int) {
        val clamped = ChatProtocolConstants.clampMediaQuotaMb(quotaMb)
        DesktopAppSettings.update { copy(chatMediaQuotaMb = clamped) }
        serverHandle?.sendCommand(ChatControlCommand(cmd = "SET_MEDIA_QUOTA", mediaQuotaMb = clamped))
    }

    fun approveKnock(knockId: String) {
        serverHandle?.sendCommand(ChatControlCommand(cmd = "APPROVE", knockId = knockId))
    }

    fun rejectKnock(knockId: String) {
        serverHandle?.sendCommand(ChatControlCommand(cmd = "REJECT", knockId = knockId))
    }

    fun kickPeer(peerId: String) {
        serverHandle?.sendCommand(ChatControlCommand(cmd = "KICK", peerId = peerId))
    }

    fun toggleMutePeer(peerId: String, currentlyMuted: Boolean) {
        serverHandle?.sendCommand(ChatControlCommand(cmd = "MUTE", peerId = peerId, muted = !currentlyMuted))
    }

    fun banIp(ip: String) {
        serverHandle?.sendCommand(ChatControlCommand(cmd = "BAN_IP", ip = ip))
    }

    fun clearHostMedia() {
        serverHandle?.sendCommand(ChatControlCommand(cmd = "CLEAR_MEDIA"))
    }

    fun sendTextMessage(rawText: String, moviePosMs: Long? = null) {
        val client = chatClient ?: return
        val clean = ChatProtocolConstants.sanitizeMessageText(rawText)
        if (clean.isEmpty()) return

        val editing = editingTarget
        if (editing != null) {
            client.sendEdit(editing.msgId, clean)
            editingTarget = null
            return
        }
        val reply = replyTarget
        client.sendMessage(
            text = clean,
            moviePosMs = moviePosMs,
            replyToMsgId = reply?.msgId,
            replyToDisplayName = reply?.senderDisplayName,
            replyToSnippet = reply?.text?.take(90) ?: reply?.attachment?.fileName
        )
        replyTarget = null
    }

    /**
     * Shared media-ingest entry point for both the native Win11 file picker and Drag & Drop.
     * Routes every valid image/video through [sendMediaFile] (magic-byte check, Prompt 5
     * >10 MB image auto-compress, >10 MB video block, and Layer-2 E2EE encryption).
     */
    fun ingestMediaFiles(files: List<File>, caption: String = "", moviePosMs: Long? = null) {
        if (files.isEmpty()) return
        val allowedExts = setOf("jpg", "jpeg", "png", "webp", "gif", "mp4", "webm", "mov")
        val accepted = mutableListOf<File>()
        var ignoredCount = 0

        for (file in files) {
            if (!file.exists() || !file.isFile) {
                ignoredCount++
                continue
            }
            val ext = file.extension.lowercase()
            val magic = try {
                val hdr = ByteArray(32)
                file.inputStream().use { it.read(hdr) }
                ChatMediaStore.detectMagicFormat(hdr)
            } catch (_: Exception) {
                null
            }
            if (magic != null && (ext.isEmpty() || ext in allowedExts || magic.kind == "image" || magic.kind == "video")) {
                accepted.add(file)
            } else {
                ignoredCount++
            }
        }

        if (ignoredCount > 0) {
            dropNoticeText = "Ignored $ignoredCount non-media file(s)"
            scope.launch {
                delay(3_500L)
                if (dropNoticeText.startsWith("Ignored ")) dropNoticeText = ""
            }
        } else {
            dropNoticeText = ""
        }

        accepted.forEachIndexed { idx, file ->
            sendMediaFile(
                file = file,
                caption = if (idx == 0) caption else "",
                moviePosMs = moviePosMs
            )
        }
    }

    fun captureSceneSnapshot() {
        if (isCapturingSnapshot || !isConnected) return
        val provider = activeFrameProvider ?: return
        val (frame, posMs) = try { provider() } catch (_: Throwable) { return }
        if (frame == null) {
            dropNoticeText = "No active video frame to capture yet."
            scope.launch {
                delay(2_500L)
                if (dropNoticeText == "No active video frame to capture yet.") dropNoticeText = ""
            }
            return
        }

        // Deep-copy live Skia Bitmap pixels synchronously into our own array so the video thread
        // can reuse its double buffer immediately without tearing or crashing. NEVER close `src`!
        val copiedPixels: IntArray
        val width: Int
        val height: Int
        try {
            val src = frame.asSkiaBitmap()
            if (src.isClosed || src.width <= 0 || src.height <= 0) return
            width = src.width
            height = src.height
            val rowBytes = width * 4
            val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
            val bgra = src.readPixels(info, rowBytes, 0, 0)
            copiedPixels = IntArray(width * height)
            if (bgra != null && bgra.size >= width * height * 4) {
                var bi = 0
                for (i in copiedPixels.indices) {
                    val b = bgra[bi].toInt() and 0xFF
                    val g = bgra[bi + 1].toInt() and 0xFF
                    val r = bgra[bi + 2].toInt() and 0xFF
                    copiedPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    bi += 4
                }
                bgra.fill(0)
            } else {
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        copiedPixels[y * width + x] = src.getColor(x, y)
                    }
                }
            }
        } catch (_: Throwable) {
            dropNoticeText = "Unable to capture frame right now."
            return
        }

        isCapturingSnapshot = true
        scope.launch {
            var tempRaw: File? = null
            var rgbImg: BufferedImage? = null
            try {
                discardPendingSnapshot()
                val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
                img.setRGB(0, 0, width, height, copiedPixels, 0, width)
                rgbImg = img
                copiedPixels.fill(0)

                clientDownloadsDir.mkdirs()
                val rawJpg = File.createTempFile("clotube_snapshot_", ".jpg", clientDownloadsDir)
                tempRaw = rawJpg
                ImageIO.write(img, "jpg", rawJpg)

                val finalFile = if (rawJpg.length() > ChatProtocolConstants.MAX_UPLOAD_BYTES) {
                    val optimized = ChatMediaStore.compressImageToFitLimit(rawJpg)
                    if (optimized != null) {
                        rawJpg.delete()
                        tempRaw = optimized
                        optimized
                    } else rawJpg
                } else rawJpg

                // Small 240px preview thumbnail for inline confirmation bar.
                val scale = minOf(1.0, 240.0 / maxOf(width, height).toDouble())
                val tw = maxOf(1, (width * scale).toInt())
                val th = maxOf(1, (height * scale).toInt())
                val thumbImg = BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB)
                val g = thumbImg.createGraphics()
                g.drawImage(img, 0, 0, tw, th, null)
                g.dispose()
                val baos = ByteArrayOutputStream()
                ImageIO.write(thumbImg, "jpg", baos)
                thumbImg.flush()
                val thumbBytes = baos.toByteArray()
                val previewBmp = try {
                    SkiaImage.makeFromEncoded(thumbBytes).toComposeImageBitmap()
                } finally {
                    thumbBytes.fill(0)
                }

                pendingSnapshot = PendingSnapshot(
                    previewBitmap = previewBmp,
                    file = finalFile,
                    capturedAtPosMs = posMs?.takeIf { it >= 0L },
                    width = width,
                    height = height
                )
                tempRaw = null // ownership moved to pendingSnapshot
            } catch (e: Exception) {
                try { tempRaw?.delete() } catch (_: Exception) {}
                uploadError = e.message ?: "Snapshot failed"
            } finally {
                rgbImg?.flush()
                isCapturingSnapshot = false
            }
        }
    }

    fun sendPendingSnapshot(caption: String = "") {
        val snap = pendingSnapshot ?: return
        pendingSnapshot = null
        val passiveStamp = snap.capturedAtPosMs?.let { "at ${formatSnapshotTimestamp(it)}" }.orEmpty()
        val effectiveCaption = when {
            caption.isNotBlank() && passiveStamp.isNotBlank() -> "$caption ($passiveStamp)"
            caption.isNotBlank() -> caption
            passiveStamp.isNotBlank() -> passiveStamp
            else -> ""
        }
        scope.launch {
            try {
                // Upload through standard Prompt 5 + Layer-2 E2EE pipeline.
                sendMediaFileAndAwait(snap.file, effectiveCaption, snap.capturedAtPosMs)
            } finally {
                try { snap.file.delete() } catch (_: Exception) {}
            }
        }
    }

    private fun sendMediaFileAndAwait(file: File, caption: String, moviePosMs: Long?) {
        val client = chatClient ?: return
        uploadError = ""
        uploadProgress = 0.02f
        try {
            val attachment = client.uploadMediaFile(file) { p -> uploadProgress = p }
            val reply = replyTarget
            client.sendMessage(
                text = ChatProtocolConstants.sanitizeMessageText(caption),
                moviePosMs = moviePosMs,
                replyToMsgId = reply?.msgId,
                replyToDisplayName = reply?.senderDisplayName,
                replyToSnippet = reply?.text?.take(90) ?: reply?.attachment?.fileName,
                attachment = attachment
            )
            replyTarget = null
        } catch (e: Exception) {
            uploadError = e.message ?: "Snapshot upload failed"
        } finally {
            uploadProgress = null
        }
    }

    fun discardPendingSnapshot() {
        val prev = pendingSnapshot
        pendingSnapshot = null
        if (prev != null) {
            try { prev.file.delete() } catch (_: Exception) {}
        }
    }

    private fun formatSnapshotTimestamp(posMs: Long): String {
        val totalSec = (posMs.coerceAtLeast(0L) / 1000L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(java.util.Locale.US, "%02d:%02d", m, s)
    }

    fun sendMediaFile(file: File, caption: String = "", moviePosMs: Long? = null) {
        val client = chatClient ?: return
        if (!file.exists() || !file.isFile) {
            uploadError = "File not found."
            return
        }
        val header = ByteArray(32)
        try {
            file.inputStream().use { it.read(header) }
        } catch (_: Exception) {
            uploadError = "Unable to read selected file."
            return
        }
        val format = ChatMediaStore.detectMagicFormat(header)
        if (format == null) {
            uploadError = "Unsupported file format (allowed: JPEG, PNG, WebP, GIF, MP4, WebM, MOV)."
            return
        }
        if (format.kind == "video" && file.length() > ChatProtocolConstants.MAX_UPLOAD_BYTES) {
            uploadError = ChatMediaStore.VIDEO_TOO_LARGE_ERROR
            return
        }
        if (format.kind == "image" && file.length() > ChatMediaStore.IMAGE_PRE_DECODE_MAX_BYTES) {
            uploadError = "Image is too large to optimize safely (max 60 MB source)."
            return
        }

        scope.launch {
            uploadError = ""
            uploadStatusText = ""
            uploadProgress = 0.02f
            var tempOptimizedFile: File? = null
            try {
                // Client-side optimization BEFORE Layer-2 per-media AES-256-GCM encryption so
                // the blind server never sees plaintext pixels.
                val fileToUpload = if (format.kind == "image" && file.length() > ChatProtocolConstants.MAX_UPLOAD_BYTES) {
                    uploadStatusText = "Optimizing image to fit 10 MB..."
                    val optimized = ChatMediaStore.compressImageToFitLimit(file)
                        ?: throw IllegalStateException(
                            if (format.extension == "gif") "Animated GIF exceeds 10 MB and cannot be auto-compressed."
                            else "Could not optimize image to fit under 10 MB."
                        )
                    tempOptimizedFile = optimized
                    uploadStatusText = ""
                    optimized
                } else {
                    file
                }

                val attachment = client.uploadMediaFile(fileToUpload) { p ->
                    uploadProgress = p
                }
                val reply = replyTarget
                client.sendMessage(
                    text = ChatProtocolConstants.sanitizeMessageText(caption),
                    moviePosMs = moviePosMs,
                    replyToMsgId = reply?.msgId,
                    replyToDisplayName = reply?.senderDisplayName,
                    replyToSnippet = reply?.text?.take(90) ?: reply?.attachment?.fileName,
                    attachment = attachment
                )
                replyTarget = null
            } catch (e: Exception) {
                uploadError = e.message ?: "Upload failed"
            } finally {
                tempOptimizedFile?.delete()
                uploadStatusText = ""
                uploadProgress = null
            }
        }
    }

    fun sendEdit(targetMsgId: String, newText: String) {
        chatClient?.sendEdit(targetMsgId, newText)
    }

    fun sendDelete(targetMsgId: String) {
        val target = messages.firstOrNull { it.msgId == targetMsgId } ?: return
        val isOwnMessage = target.senderPeerId == myPeerId ||
            (myAccountUsername.isNotBlank() &&
                target.senderAccountUsername.equals(myAccountUsername, ignoreCase = true))
        if (!isOwnMessage || target.deleted) return
        chatClient?.sendDelete(targetMsgId)
    }

    fun toggleReaction(targetMsgId: String, emoji: String) {
        chatClient?.sendReactionToggle(targetMsgId, emoji)
    }

    fun togglePin(targetMsgId: String) {
        chatClient?.sendPinToggle(targetMsgId)
    }

    fun notifyTyping(isTyping: Boolean) {
        chatClient?.sendTyping(isTyping)
    }

    fun loadOlderMessages() {
        val client = chatClient ?: return
        if (isLoadingHistory || !hasMoreHistory || oldestSeq <= 1L) return
        isLoadingHistory = true
        client.requestHistoryPage(beforeSeq = oldestSeq, limit = ChatProtocolConstants.DEFAULT_HISTORY_PAGE_SIZE)
    }

    fun getThumbnailBitmap(mediaId: String): ImageBitmap? {
        // Read state counter to recompose when async fetch finishes.
        thumbBitmapState.value
        ChatImageCache.get(mediaId)?.let { return it }
        val client = chatClient ?: return null
        val attachment = messages.firstOrNull { it.attachment?.mediaId == mediaId }?.attachment ?: return null
        if (inFlightThumbs.add(mediaId)) {
            scope.launch {
                try {
                    val bytes = client.downloadThumbBytes(attachment) ?: return@launch
                    val skia = SkiaImage.makeFromEncoded(bytes)
                    val bmp = skia.toComposeImageBitmap()
                    ChatImageCache.put(mediaId, bmp)
                    thumbBitmapState.value += 1
                } catch (_: Exception) {
                } finally {
                    inFlightThumbs.remove(mediaId)
                }
            }
        }
        return null
    }

    /**
     * Picks the opposite engine from the main player so an isolated chat clip never contends
     * with the active Watch Party movie/series engine (falling back cleanly if unavailable).
     */
    fun createIsolatedClipPlayer(localVideoFile: File): Pair<VideoPlayer, String>? {
        val mainEngine = if (DesktopAppSettings.state.videoEngine == VideoEngineType.LIBMPV && LibMpvLoader.isAvailable()) {
            VideoEngineType.LIBMPV
        } else {
            VideoEngineType.LIBVLC
        }
        val order = if (mainEngine == VideoEngineType.LIBMPV) {
            listOf(VideoEngineType.LIBVLC, VideoEngineType.LIBMPV)
        } else {
            listOf(VideoEngineType.LIBMPV, VideoEngineType.LIBVLC)
        }
        for (candidate in order) {
            if (candidate == VideoEngineType.LIBMPV && !LibMpvLoader.isAvailable()) continue
            try {
                val created: VideoPlayer = if (candidate == VideoEngineType.LIBMPV) {
                    LibMpvVideoPlayer(
                        VideoPlayerConfig(
                            mediaUrl = localVideoFile.absolutePath,
                            initialSeekMs = 0L,
                            boundMediaId = "",
                            backBufferMb = 16
                        )
                    )
                } else {
                    DirectMemoryVideoPlayer(
                        mediaUrl = localVideoFile.absolutePath,
                        initialSeekMs = 0L,
                        boundMediaId = ""
                    )
                }
                // Start muted so previewing a clip never blasts over an active Watch Party movie.
                try { created.setMuted(true) } catch (_: Throwable) {}
                releaseActiveClipPlayer()
                activeClipPlayer = created
                return created to if (candidate == VideoEngineType.LIBMPV) "libmpv" else "LibVLC"
            } catch (_: Throwable) {
                continue
            }
        }
        return null
    }

    fun releaseActiveClipPlayer() {
        val prev = synchronized(lifecycleLock) {
            val p = activeClipPlayer
            activeClipPlayer = null
            p
        }
        if (prev != null) {
            try { prev.pause() } catch (_: Throwable) {}
            try { prev.release() } catch (_: Throwable) {}
        }
    }

    fun openMediaPreview(attachment: ChatAttachment, senderDisplayName: String, sentAtMs: Long) {
        val client = chatClient ?: return
        releaseActiveClipPlayer()
        val prevFile = activeMediaPreview?.localFile
        if (prevFile != null) {
            try { prevFile.delete() } catch (_: Exception) {}
        }

        val ext = attachment.fileName.substringAfterLast('.', "").takeIf { it.length in 2..5 }
            ?: if (attachment.kind == "video") "mp4" else "bin"
        // Decrypt into a unique temp file deleted immediately when the modal closes.
        val uniqueDest = try {
            clientDownloadsDir.mkdirs()
            File.createTempFile("clotube_clip_", ".$ext", clientDownloadsDir)
        } catch (_: Exception) {
            File(clientDownloadsDir, "${attachment.mediaId}_${System.nanoTime()}.$ext")
        }
        activeMediaPreview = MediaPreviewRequest(attachment, senderDisplayName, sentAtMs, isLoading = true)
        scope.launch {
            try {
                val downloaded = client.downloadMediaToFile(attachment, uniqueDest)
                if (activeMediaPreview?.attachment?.mediaId == attachment.mediaId) {
                    activeMediaPreview = MediaPreviewRequest(
                        attachment,
                        senderDisplayName,
                        sentAtMs,
                        localFile = downloaded,
                        isLoading = false
                    )
                } else {
                    try { downloaded.delete() } catch (_: Exception) {}
                }
            } catch (e: Exception) {
                try { uniqueDest.delete() } catch (_: Exception) {}
                if (activeMediaPreview?.attachment?.mediaId == attachment.mediaId) {
                    activeMediaPreview = MediaPreviewRequest(
                        attachment,
                        senderDisplayName,
                        sentAtMs,
                        error = e.message ?: "Media unavailable"
                    )
                }
            }
        }
    }

    fun closeMediaPreview() {
        val fileToDelete = activeMediaPreview?.localFile
        activeMediaPreview = null
        // Release native player handle FIRST so Windows unlocks the temp file before deletion.
        releaseActiveClipPlayer()
        if (fileToDelete != null) {
            scope.launch {
                repeat(3) { attempt ->
                    if (!fileToDelete.exists() || fileToDelete.delete()) return@launch
                    if (attempt < 2) delay(40L)
                }
            }
        }
    }

    fun saveAttachmentAs(attachment: ChatAttachment, targetFile: File, onComplete: (Boolean, String) -> Unit) {
        val client = chatClient ?: run {
            onComplete(false, "Not connected to chat")
            return
        }
        scope.launch {
            var tempSrc: File? = null
            try {
                val liveFile = activeMediaPreview?.takeIf { it.attachment.mediaId == attachment.mediaId }?.localFile
                val src = if (liveFile != null && liveFile.exists() && liveFile.length() == attachment.sizeBytes) {
                    liveFile
                } else {
                    val ext = attachment.fileName.substringAfterLast('.', "").takeIf { it.length in 2..5 } ?: "bin"
                    val dl = File.createTempFile("clotube_save_", ".$ext", clientDownloadsDir)
                    tempSrc = dl
                    client.downloadMediaToFile(attachment, dl)
                }
                val ok = ChatMediaStore.saveMediaCopy(src, targetFile)
                onComplete(ok, if (ok) "Saved to ${targetFile.name}" else "Failed to save file")
            } catch (e: Exception) {
                onComplete(false, e.message ?: "Download failed")
            } finally {
                try { tempSrc?.delete() } catch (_: Exception) {}
            }
        }
    }

    /**
     * Reusable, idempotent teardown invoked when a Watch Party session ends (`isInWatchParty: true -> false`).
     * Safe no-op if no chat server is running and no client is connected.
     *
     * Unlike a process exit, this keeps [scope] and all reusable pools alive so the user can
     * immediately host or join another Watch Party Chat later in the same app session.
     * Must be invoked off the EDT/UI thread (e.g., `Dispatchers.IO`).
     */
    fun shutdownForWatchPartyEnd(suppressHostClosedNotice: Boolean = false) {
        if (suppressHostClosedNotice) {
            suppressHostClosedNotice()
        }

        val hasAnythingToClean = synchronized(lifecycleLock) {
            isHosting ||
                isStartingHost ||
                serverHandle != null ||
                chatClient != null ||
                connectionState != ConnectionState.DISCONNECTED ||
                activeMediaTitle != null ||
                unreadCount != 0 ||
                isDrawerOpen ||
                isHostPanelOpen ||
                isComposerFocused ||
                messages.isNotEmpty() ||
                activeMediaPreview != null ||
                pendingSnapshot != null ||
                activeClipPlayer != null
        }
        if (!hasAnythingToClean) return

        val hadServerHandle = serverHandle != null
        releaseActiveClipPlayer()
        val liveFile = activeMediaPreview?.localFile
        activeMediaPreview = null
        try { liveFile?.delete() } catch (_: Throwable) {}

        stopHostingBlocking(reason = "watch_party_ended", resetPanelToChooser = true)
        try { ChatImageCache.clear() } catch (_: Throwable) {}
        if (hadServerHandle) {
            try { refreshSavedArchives() } catch (_: Throwable) {}
        }
    }

    /**
     * Synchronous shutdown entry point for `Main.kt` `onCloseRequest` and JVM shutdown hook.
     * Flushes hot-RAM history inside the exit budget when `Keep history on exit` is ON.
     */
    fun shutdownOnExit() {
        releaseActiveClipPlayer()
        val liveFile = activeMediaPreview?.localFile
        activeMediaPreview = null
        try { liveFile?.delete() } catch (_: Throwable) {}
        stopHostingBlocking("app_exit")
        try { ChatImageCache.clear() } catch (_: Throwable) {}
        try { clientDownloadsDir.deleteRecursively() } catch (_: Throwable) {}
    }

    private fun stopHostingBlocking(reason: String, resetPanelToChooser: Boolean = false) {
        val client = synchronized(lifecycleLock) {
            val c = chatClient
            chatClient = null
            c
        }
        try { client?.close() } catch (_: Exception) {}

        val handle = synchronized(lifecycleLock) {
            val h = serverHandle
            serverHandle = null
            h
        }
        if (handle != null) {
            try { handle.shutdownAndAwait(reason = reason, timeoutMs = 1_500L) } catch (_: Exception) {}
        }

        isHosting = false
        isStartingHost = false
        hostInviteUrl = ""
        hostBindAddress = ""
        hostPort = 0
        hostRoomArchiveId = ""
        hostMode = ""
        hostError = ""
        pendingKnocks = emptyList()
        securityAlerts = emptyList()
        isSelfChatHost = false
        roomTitle = "Watch Party Chat"
        if (resetPanelToChooser) {
            isDrawerOpen = false
            isHostPanelOpen = false
            isComposerFocused = false
            isDragOverChatDrawer = false
            dropNoticeText = ""
            chatPanelResetNonce += 1
        }
        resetClientState(ConnectionState.DISCONNECTED, "")
    }

    private fun connectClientInternal(
        host: String,
        port: Int,
        token: String,
        pin: String,
        accountUsername: String,
        displayName: String,
        initialReconnectKey: String?,
        roomContentKey: ByteArray? = null
    ) {
        val previous = synchronized(lifecycleLock) {
            val p = chatClient
            chatClient = null
            p
        }
        try { previous?.close() } catch (_: Exception) {}

        myAccountUsername = accountUsername
        myDisplayName = displayName
        connectionError = ""
        connectionState = ConnectionState.CONNECTING

        val client = WatchPartyChatClient(
            host = host,
            port = port,
            token = token,
            pin = pin,
            accountUsername = accountUsername,
            displayName = displayName,
            initialReconnectKey = initialReconnectKey,
            roomContentKey = roomContentKey,
            listener = object : WatchPartyChatClient.Listener {
                override fun onConnecting() {
                    connectionState = ConnectionState.CONNECTING
                }

                override fun onKnocking(knockId: String, roomTitle: String) {
                    connectionState = ConnectionState.KNOCKING
                    if (roomTitle.isNotBlank()) this@WatchPartyChatManager.roomTitle = roomTitle
                }

                override fun onConnected(authOk: ChatEnvelope) {
                    connectionState = ConnectionState.CONNECTED
                    connectionError = ""
                    myPeerId = authOk.peerId.orEmpty()
                    myAccountUsername = authOk.accountUsername ?: myAccountUsername
                    myDisplayName = authOk.displayName ?: myDisplayName
                    isSelfChatHost = authOk.isHost == true
                    roomId = authOk.roomId.orEmpty()
                    authOk.roomTitle?.takeIf { it.isNotBlank() }?.let { roomTitle = it }
                    messages = authOk.messages.orEmpty().sortedBy { it.msgSeq }
                    hasMoreHistory = authOk.hasMore == true
                    oldestSeq = authOk.oldestSeq ?: 0L
                    pinnedMsgIds = authOk.pinnedMsgIds.orEmpty()
                    participants = authOk.participants.orEmpty()
                    typingPeers = emptyMap()
                }

                override fun onReconnecting(attempt: Int) {
                    connectionState = ConnectionState.RECONNECTING
                }

                override fun onMessageAdded(msg: ChatMessageRecord) {
                    if (messages.none { it.msgId == msg.msgId }) {
                        messages = (messages + msg).sortedBy { it.msgSeq }
                    }
                    if (msg.senderPeerId != myPeerId && !isDrawerOpen) {
                        unreadCount += 1
                        playChimeIfAllowed()
                        if (DesktopAppSettings.state.chatNotificationsEnabled && msg.recordType == ChatProtocolConstants.RECORD_MESSAGE) {
                            val senderLabel = msg.senderDisplayName.ifBlank { "Member" }
                            val preview = formatChatToastPreview(msg)
                            if (preview.isNotEmpty()) {
                                for (cb in chatToastListeners) {
                                    try { cb(senderLabel, preview) } catch (_: Throwable) {}
                                }
                            }
                        }
                    }
                }

                override fun onMessageEdited(op: ChatMessageRecord) {
                    val target = op.targetMsgId ?: return
                    messages = messages.map { m ->
                        if (m.msgId == target && !m.deleted) m.copy(text = op.text, editedAtMs = op.editedAtMs ?: op.sentAtMs) else m
                    }
                }

                override fun onMessageDeleted(op: ChatMessageRecord) {
                    val target = op.targetMsgId ?: return
                    onMessageHardDeleted(target, op.msgSeq, pinnedMsgIds.filter { it != target })
                }

                override fun onMessageHardDeleted(targetMsgId: String, msgSeq: Long, pinnedIds: List<String>) {
                    val removed = messages.firstOrNull { it.msgId == targetMsgId }
                    removed?.attachment?.mediaId?.takeIf { it.isNotBlank() }?.let { mid ->
                        ChatImageCache.evict(mid)
                        try {
                            clientDownloadsDir.listFiles()?.forEach { f ->
                                if (f.isFile && (f.nameWithoutExtension.equals(mid, ignoreCase = true) || f.name.startsWith("$mid.", ignoreCase = true))) {
                                    f.delete()
                                }
                            }
                        } catch (_: Exception) {}
                        if (activeMediaPreview?.attachment?.mediaId == mid) {
                            activeMediaPreview = null
                        }
                    }
                    messages = messages
                        .filterNot { it.msgId == targetMsgId }
                        .map { m ->
                            if (m.replyToMsgId == targetMsgId) {
                                m.copy(replyToMsgId = null, replyToDisplayName = null, replyToSnippet = null)
                            } else m
                        }
                    pinnedMsgIds = pinnedIds
                    if (replyTarget?.msgId == targetMsgId) replyTarget = null
                    if (editingTarget?.msgId == targetMsgId) editingTarget = null
                }

                override fun onReactionToggled(op: ChatMessageRecord) {
                    val target = op.targetMsgId ?: return
                    val emoji = op.reactionEmoji ?: return
                    val actor = op.reactionPeerId ?: op.senderPeerId
                    messages = messages.map { m ->
                        if (m.msgId != target) return@map m
                        val mutable = m.reactions.mapValues { it.value.toMutableList() }.toMutableMap()
                        val list = mutable.getOrPut(emoji) { mutableListOf() }
                        if (op.reactionAdded == true) {
                            if (!list.contains(actor)) list.add(actor)
                        } else {
                            list.remove(actor)
                        }
                        if (list.isEmpty()) mutable.remove(emoji)
                        m.copy(reactions = mutable.mapValues { it.value.toList() })
                    }
                }

                override fun onPinUpdated(op: ChatMessageRecord, pinnedIds: List<String>) {
                    pinnedMsgIds = pinnedIds
                    val target = op.targetMsgId ?: return
                    messages = messages.map { m ->
                        if (m.msgId == target) m.copy(pinned = op.pinned) else m
                    }
                }

                override fun onSystemEvent(msg: ChatMessageRecord) {
                    if (messages.none { it.msgId == msg.msgId }) {
                        messages = (messages + msg).sortedBy { it.msgSeq }
                    }
                }

                override fun onParticipantsUpdated(participants: List<ChatParticipant>) {
                    this@WatchPartyChatManager.participants = participants
                }

                override fun onTypingChanged(peerId: String, displayName: String, isTyping: Boolean) {
                    if (peerId.isBlank() || peerId == myPeerId) return
                    typingPeers = if (isTyping) {
                        typingPeers + (peerId to displayName)
                    } else {
                        typingPeers - peerId
                    }
                    if (isTyping) {
                        scope.launch {
                            delay(3_500L)
                            typingPeers = typingPeers - peerId
                        }
                    }
                }

                override fun onHistoryPageReceived(messages: List<ChatMessageRecord>, hasMore: Boolean, oldestSeq: Long) {
                    isLoadingHistory = false
                    hasMoreHistory = hasMore
                    if (oldestSeq > 0L) this@WatchPartyChatManager.oldestSeq = oldestSeq
                    if (messages.isNotEmpty()) {
                        val existingIds = this@WatchPartyChatManager.messages.map { it.msgId }.toSet()
                        val merged = (messages.filter { it.msgId !in existingIds } + this@WatchPartyChatManager.messages)
                            .sortedBy { it.msgSeq }
                        this@WatchPartyChatManager.messages = merged
                    }
                }

                override fun onError(message: String) {
                    connectionError = message
                }

                override fun onHostClosedChat(reason: String) {
                    val showViewerNotice = !isSelfChatHost && !suppressNextHostClosedNotice
                    val c = synchronized(lifecycleLock) {
                        val existing = chatClient
                        chatClient = null
                        existing
                    }
                    try { c?.close() } catch (_: Exception) {}
                    isSelfChatHost = false
                    isDrawerOpen = false
                    isComposerFocused = false
                    isHostPanelOpen = false
                    chatPanelResetNonce += 1
                    resetClientState(ConnectionState.DISCONNECTED, "")
                    if (showViewerNotice) {
                        hostClosedReason = reason.ifBlank { "The host closed the chat" }
                        hostClosedNoticeVisible = true
                    }
                }

                override fun onDisconnected(reason: String, wasKickedOrRejected: Boolean) {
                    if (wasKickedOrRejected) {
                        connectionState = ConnectionState.ERROR
                        connectionError = reason
                    } else {
                        connectionState = ConnectionState.DISCONNECTED
                        connectionError = reason
                    }
                }
            }
        )
        chatClient = client
        client.start()
    }

    private fun onServerEvent(ev: ChatControlEvent) {
        when (ev.event) {
            "READY" -> {
                ev.heapStats?.let { heapStats = it }
                ev.pendingKnocks?.let { pendingKnocks = it }
            }
            "STATUS" -> {
                ev.heapStats?.let { heapStats = it }
                ev.pendingKnocks?.let { pendingKnocks = it }
            }
            "SECURITY_ALERT" -> {
                ev.securityAlert?.let { alert ->
                    securityAlerts = (listOf(alert) + securityAlerts).take(120)
                }
            }
        }
    }

    private fun resetClientState(state: ConnectionState, err: String) {
        connectionState = state
        connectionError = err
        myPeerId = ""
        messages = emptyList()
        pinnedMsgIds = emptyList()
        participants = emptyList()
        typingPeers = emptyMap()
        hasMoreHistory = false
        oldestSeq = 0L
        isLoadingHistory = false
        unreadCount = 0
        replyTarget = null
        editingTarget = null
        activeMediaPreview = null
        uploadProgress = null
        uploadError = ""
        roomSafetyFingerprint = ""
        activeMediaTitle = null
        discardPendingSnapshot()
    }

    private fun playChimeIfAllowed() {
        if (DesktopAppSettings.state.chatSoundMuted) return
        val now = System.currentTimeMillis()
        if (now - lastChimeMs < 1_500L) return
        lastChimeMs = now
        scope.launch {
            try {
                val sampleRate = 22050f
                val format = AudioFormat(sampleRate, 8, 1, true, false)
                val samples = (sampleRate * 0.085f).toInt()
                val buf = ByteArray(samples)
                for (i in 0 until samples) {
                    val env = 1.0 - (i.toDouble() / samples)
                    buf[i] = (sin(2.0 * PI * 660.0 * i / sampleRate) * 28.0 * env).toInt().toByte()
                }
                AudioSystem.getSourceDataLine(format).use { line ->
                    line.open(format)
                    line.start()
                    line.write(buf, 0, buf.size)
                    line.drain()
                }
            } catch (_: Throwable) {}
        }
    }
}
