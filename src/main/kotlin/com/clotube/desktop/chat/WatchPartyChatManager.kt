package com.clotube.desktop.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.clotube.desktop.data.ChatNotificationSound
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.data.DesktopProfileManager
import com.clotube.desktop.lifecycle.AppLifecycleManager
import com.clotube.desktop.media.DirectMemoryVideoPlayer
import com.clotube.desktop.media.LanShareServer
import com.clotube.desktop.media.LibMpvLoader
import com.clotube.desktop.media.LibMpvVideoPlayer
import com.clotube.desktop.media.VideoEngineType
import com.clotube.desktop.media.VideoPlayer
import com.clotube.desktop.media.VideoPlayerConfig
import com.clotube.desktop.media.WatchPartySyncController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.imageio.ImageIO
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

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

    data class PendingImageDraft(
        val draftId: String,
        val tempFile: File,
        val previewBitmap: ImageBitmap,
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val width: Int,
        val height: Int,
        val capturedAtPosMs: Long? = null
    )

    data class StageResult(
        val addedCount: Int,
        val skippedForCap: Int,
        val rejectedCount: Int
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleLock = Any()

    val tempRootDir: File by lazy {
        File(DesktopProfileManager.appDataRoot, "temp/watchparty-chat").apply { mkdirs() }
    }
    val draftsRootDir: File by lazy {
        File(tempRootDir, "drafts").apply { mkdirs() }
    }
    val historyRootDir: File by lazy {
        File(DesktopProfileManager.appDataRoot, "chat-history").apply { mkdirs() }
    }
    val keystoreRootDir: File by lazy {
        File(DesktopProfileManager.appDataRoot, "keystore").apply { mkdirs() }
    }
    private val clientDownloadsDir: File by lazy {
        File(tempRootDir, "client-downloads").apply { mkdirs() }
    }

    val isDpapiAvailable: Boolean
        get() = WatchPartyChatCrypto.isDpapiAvailable()

    fun dpapiKeyFile(roomArchiveId: String): File {
        return File(keystoreRootDir, "${ChatHistorySpillStore.safeArchiveId(roomArchiveId)}.dpapi")
    }

    fun canAutoUnlockArchive(archive: ChatSavedRoomMeta): Boolean {
        return archive.hasKeyCheck && dpapiKeyFile(archive.roomArchiveId).exists()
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
    var requireApproval by mutableStateOf(DesktopAppSettings.state.chatRequireApprovalDefault)
        private set
    var openToWatchParty by mutableStateOf(DesktopAppSettings.state.chatOpenToWatchPartyDefault)
        private set
    var openToWatchPartyError by mutableStateOf("")
        private set
    var activeOpenChatOffer by mutableStateOf<WatchPartySyncController.OpenChatAnnouncement?>(null)
        private set
    var isJoiningOpenChat by mutableStateOf(false)
        private set
    var openChatJoinError by mutableStateOf("")
        private set
    var hostError by mutableStateOf("")
        private set
    var resumeUnlockError by mutableStateOf("")
        private set
    var lastGeneratedRecoveryKey by mutableStateOf("")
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
    var unreadMentionCount by mutableIntStateOf(0)
        private set
    val hasUnreadMention: Boolean
        get() = unreadMentionCount > 0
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
    @Volatile var activeDrawerBoundsInWindow: java.awt.Rectangle? = null
    var dropNoticeText by mutableStateOf("")
        private set
    var pendingImageAttachments by mutableStateOf<List<PendingImageDraft>>(emptyList())
        private set
    var batchUploadIndex by mutableIntStateOf(0)
        private set
    var batchUploadTotal by mutableIntStateOf(0)
        private set
    var batchUploadStatusText by mutableStateOf("")
        private set
    var isBatchUploading by mutableStateOf(false)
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
    @Volatile private var suppressNextHostClosedNotice: Boolean = false
    @Volatile private var activeArchiveHadManifestOnLaunch: Boolean = false
    @Volatile private var activeBatchUploadJob: Job? = null
    private val batchUploadCancelled = AtomicBoolean(false)
    private val noticeSequence = AtomicLong(0L)
    private val uploadSlotLock = Any()
    private val draftsLock = Any()
    private val inFlightThumbs = ConcurrentHashMap.newKeySet<String>()
    private val dismissedOpenChatIds = ConcurrentHashMap.newKeySet<String>()
    private val pendingOpenChatJoins = ConcurrentHashMap<String, PendingOpenChatJoin>()
    private val chatToastListeners = CopyOnWriteArrayList<(senderDisplayName: String, preview: String) -> Unit>()
    private val thumbBitmapState = mutableStateOf(0) // bump to trigger Compose reads after thumb load

    @Volatile private var attachedSyncController: WatchPartySyncController? = null
    @Volatile private var activeOpenChatSessionId: String = ""

    private data class PendingOpenChatJoin(
        val chatSessionId: String,
        val keyPair: java.security.KeyPair,
        val pin: String,
        val accountUsername: String,
        val nickname: String
    )

    val syncOpenChatListener: WatchPartySyncController.Listener = object : WatchPartySyncController.Listener {
        override fun onJoinState(posMs: Long, isPlaying: Boolean, seq: Long) {
            onWatchPartySyncConnected(attachedSyncController)
        }

        override fun onOpenChatAnnounced(announcement: WatchPartySyncController.OpenChatAnnouncement) {
            handleOpenChatAnnounced(announcement)
        }

        override fun onOpenChatUnannounced(chatSessionId: String) {
            handleOpenChatUnannounced(chatSessionId)
        }

        override fun onOpenChatAnnounceRejected(
            existingAnnouncement: WatchPartySyncController.OpenChatAnnouncement?,
            reason: String
        ) {
            handleOpenChatAnnounceRejected(existingAnnouncement)
        }

        override fun onOpenChatJoinRequest(
            chatSessionId: String,
            reqId: String,
            requesterPeerId: String,
            requesterName: String,
            clientPubKey: String
        ) {
            handleOpenChatJoinRequest(chatSessionId, reqId, requesterPeerId, clientPubKey)
        }

        override fun onOpenChatJoinGrant(
            chatSessionId: String,
            reqId: String,
            serverPubKey: String,
            encIv: String,
            encPayload: String,
            error: String
        ) {
            handleOpenChatJoinGrant(chatSessionId, reqId, serverPubKey, encIv, encPayload, error)
        }
    }

    fun attachWatchPartySync(controller: WatchPartySyncController?) {
        if (controller == null) return
        if (attachedSyncController === controller) {
            if (isHosting && openToWatchParty) publishOpenChatIfPossible()
            return
        }
        attachedSyncController = controller
        controller.currentOpenChatAnnouncement()?.let { existing ->
            val localPeerId = controller.currentLocalPeerId()
            if (localPeerId.isEmpty() || existing.hostPeerId != localPeerId) {
                handleOpenChatAnnounced(existing)
            }
        }
        if (isHosting && openToWatchParty) {
            publishOpenChatIfPossible()
        }
    }

    fun detachWatchPartySync(controller: WatchPartySyncController?) {
        if (controller == null) return
        if (attachedSyncController !== controller) return
        attachedSyncController = null
    }

    fun onWatchPartySyncConnected(controller: WatchPartySyncController?) {
        val target = controller ?: attachedSyncController ?: return
        if (attachedSyncController !== target) {
            attachedSyncController = target
        }
        if (isHosting && openToWatchParty) {
            publishOpenChatIfPossible()
        }
    }

    fun updateOpenToWatchParty(enabled: Boolean) {
        openToWatchPartyError = ""
        openToWatchParty = enabled
        if (!isHosting) return
        if (enabled) {
            publishOpenChatIfPossible()
        } else {
            withdrawOpenChatIfPossible()
        }
    }

    fun dismissOpenChatOffer() {
        val offer = activeOpenChatOffer
        if (offer != null) {
            dismissedOpenChatIds.add(offer.chatSessionId)
            pendingOpenChatJoins.entries.removeIf { it.value.chatSessionId == offer.chatSessionId }
        }
        activeOpenChatOffer = null
        isJoiningOpenChat = false
        openChatJoinError = ""
    }

    fun clearOpenChatJoinError() {
        openChatJoinError = ""
    }

    fun requestJoinOpenChat(
        pin: String,
        accountUsername: String,
        nickname: String
    ) {
        val offer = activeOpenChatOffer ?: return
        val sync = attachedSyncController
        if (sync == null || !sync.isRunning()) {
            openChatJoinError = "Not connected to the Watch Party host."
            return
        }
        if (isJoiningOpenChat) return

        val cleanPin = ChatProtocolConstants.sanitizePin(pin)
        if (offer.requirePin && cleanPin.length < ChatProtocolConstants.MIN_PIN_LENGTH) {
            openChatJoinError = "Enter the 4–6 digit Room PIN."
            return
        }

        val cleanAccount = ChatProtocolConstants.sanitizeAccountUsername(accountUsername, fallback = "Viewer")
        val cleanDisplay = ChatProtocolConstants.resolveDisplayName(nickname, cleanAccount, fallback = cleanAccount)
        val kp = try {
            WatchPartyChatCrypto.generateX25519KeyPair()
        } catch (_: Exception) {
            openChatJoinError = "Unable to start secure chat join."
            return
        }
        val reqId = "jr_${WatchPartyChatCrypto.generateRandomToken(12)}"
        pendingOpenChatJoins[reqId] = PendingOpenChatJoin(
            chatSessionId = offer.chatSessionId,
            keyPair = kp,
            pin = cleanPin,
            accountUsername = cleanAccount,
            nickname = cleanDisplay
        )
        isJoiningOpenChat = true
        openChatJoinError = ""

        val sent = sync.requestOpenChatJoin(
            chatSessionId = offer.chatSessionId,
            reqId = reqId,
            clientPubKey = WatchPartyChatCrypto.encodePublicKey(kp.public)
        )
        if (!sent) {
            pendingOpenChatJoins.remove(reqId)
            isJoiningOpenChat = false
            openChatJoinError = "Unable to reach the Watch Party host."
            return
        }

        scope.launch {
            delay(10_000L)
            if (pendingOpenChatJoins.remove(reqId) != null) {
                isJoiningOpenChat = false
                openChatJoinError = "Chat host did not respond in time. Try again."
            }
        }
    }

    private fun publishOpenChatIfPossible() {
        val sync = attachedSyncController ?: return
        if (!isHosting || !openToWatchParty || !sync.isRunning()) return
        val sessionId = activeOpenChatSessionId.ifBlank {
            "chat_${WatchPartyChatCrypto.generateRandomToken(12)}".also { activeOpenChatSessionId = it }
        }
        sync.announceOpenChat(
            chatSessionId = sessionId,
            roomTitle = roomTitle,
            requirePin = hostPin.length >= ChatProtocolConstants.MIN_PIN_LENGTH
        )
    }

    private fun withdrawOpenChatIfPossible() {
        val sessionId = activeOpenChatSessionId
        if (sessionId.isBlank()) return
        attachedSyncController?.unannounceOpenChat(sessionId)
    }

    private fun handleOpenChatAnnounced(announcement: WatchPartySyncController.OpenChatAnnouncement) {
        if (isHosting && activeOpenChatSessionId.isNotBlank() && announcement.chatSessionId == activeOpenChatSessionId) {
            return
        }
        if (announcement.chatSessionId in dismissedOpenChatIds) {
            return
        }
        val prevId = activeOpenChatOffer?.chatSessionId
        activeOpenChatOffer = announcement
        if (prevId != announcement.chatSessionId) {
            isJoiningOpenChat = false
            openChatJoinError = ""
        }
    }

    private fun handleOpenChatUnannounced(chatSessionId: String) {
        dismissedOpenChatIds.remove(chatSessionId)
        pendingOpenChatJoins.entries.removeIf { it.value.chatSessionId == chatSessionId }
        if (activeOpenChatOffer?.chatSessionId == chatSessionId) {
            activeOpenChatOffer = null
            isJoiningOpenChat = false
            openChatJoinError = ""
        }
    }

    private fun handleOpenChatAnnounceRejected(existing: WatchPartySyncController.OpenChatAnnouncement?) {
        openToWatchParty = false
        openToWatchPartyError = if (existing != null) {
            "A party chat by ${existing.hostDisplayName} is already open in this Watch Party."
        } else {
            "Another party chat is already open in this Watch Party."
        }
    }

    private fun handleOpenChatJoinRequest(
        chatSessionId: String,
        reqId: String,
        requesterPeerId: String,
        clientPubKey: String
    ) {
        val sync = attachedSyncController ?: return
        if (!isHosting || !openToWatchParty || activeOpenChatSessionId != chatSessionId || hostInviteUrl.isBlank()) {
            sync.sendOpenChatJoinGrant(
                chatSessionId = chatSessionId,
                reqId = reqId,
                targetPeerId = requesterPeerId,
                serverPubKey = "",
                encIv = "",
                encPayload = "",
                error = "That party chat is no longer open."
            )
            return
        }
        val currentInvite = hostInviteUrl
        scope.launch(Dispatchers.IO) {
            try {
                val sealed = WatchPartyChatCrypto.sealOpenChatInvite(
                    inviteUrl = currentInvite,
                    clientPubKeyBase64 = clientPubKey,
                    chatSessionId = chatSessionId,
                    reqId = reqId,
                    targetPeerId = requesterPeerId
                )
                sync.sendOpenChatJoinGrant(
                    chatSessionId = chatSessionId,
                    reqId = reqId,
                    targetPeerId = requesterPeerId,
                    serverPubKey = sealed.serverPubKey,
                    encIv = sealed.ivBase64,
                    encPayload = sealed.ciphertextBase64
                )
            } catch (_: Exception) {
                sync.sendOpenChatJoinGrant(
                    chatSessionId = chatSessionId,
                    reqId = reqId,
                    targetPeerId = requesterPeerId,
                    serverPubKey = "",
                    encIv = "",
                    encPayload = "",
                    error = "Failed to verify join request."
                )
            }
        }
    }

    private fun handleOpenChatJoinGrant(
        chatSessionId: String,
        reqId: String,
        serverPubKey: String,
        encIv: String,
        encPayload: String,
        error: String
    ) {
        val pending = pendingOpenChatJoins.remove(reqId) ?: return
        if (pending.chatSessionId != chatSessionId) return
        if (error.isNotBlank()) {
            isJoiningOpenChat = false
            openChatJoinError = error
            return
        }
        scope.launch(Dispatchers.IO) {
            val localPeerId = attachedSyncController?.currentLocalPeerId().orEmpty()
            if (localPeerId.isEmpty()) {
                isJoiningOpenChat = false
                openChatJoinError = "Missing Watch Party peer identity."
                return@launch
            }
            val inviteUrl = try {
                WatchPartyChatCrypto.openSealedOpenChatInvite(
                    clientPrivateKey = pending.keyPair.private,
                    serverPubKeyBase64 = serverPubKey,
                    ivBase64 = encIv,
                    ciphertextBase64 = encPayload,
                    chatSessionId = chatSessionId,
                    reqId = reqId,
                    expectedLocalPeerId = localPeerId
                )
            } catch (_: Exception) {
                isJoiningOpenChat = false
                openChatJoinError = "Could not decrypt chat invite."
                return@launch
            }
            val parsed = ChatProtocolConstants.parseInviteUrl(inviteUrl)
            if (parsed == null || parsed.roomKeyB64.isNullOrBlank()) {
                isJoiningOpenChat = false
                openChatJoinError = "Received an invalid chat invite."
                return@launch
            }
            isJoiningOpenChat = false
            openChatJoinError = ""
            val joined = joinWithInvite(
                inviteInput = inviteUrl,
                pin = pending.pin,
                accountUsername = pending.accountUsername,
                nickname = pending.nickname
            )
            if (joined) {
                activeOpenChatOffer = null
                openDrawer()
            } else {
                openChatJoinError = connectionError.ifBlank { "Unable to join party chat." }
            }
        }
    }

    fun addChatToastListener(listener: (senderDisplayName: String, preview: String) -> Unit): () -> Unit {
        chatToastListeners.add(listener)
        return { chatToastListeners.remove(listener) }
    }

    fun getMentionSuggestions(prefix: String, limit: Int = 8): List<ChatMentionCandidate> {
        if (limit <= 0) return emptyList()
        val query = prefix.trim().lowercase()
        val results = ArrayList<ChatMentionCandidate>(limit)
        if (query.isEmpty() ||
            ChatMentionHelper.EVERYONE_TOKEN.startsWith(query) ||
            "all".startsWith(query)
        ) {
            results.add(
                ChatMentionCandidate(
                    peerId = "@everyone",
                    displayName = ChatMentionHelper.EVERYONE_TOKEN,
                    isHost = false,
                    isEveryone = true
                )
            )
            if (results.size >= limit) return results
        }

        // Public nickname + peerId + role ONLY — never expose emails or raw accountUsername.
        val publicParticipants = participants
            .asSequence()
            .filter { it.peerId.isNotBlank() }
            .map { p ->
                val safeNick = p.displayName.trim()
                    .takeIf { it.isNotEmpty() && !it.contains('@') }
                    ?: if (p.isHost) "Host" else "Viewer"
                ChatMentionCandidate(
                    peerId = p.peerId,
                    displayName = safeNick,
                    isHost = p.isHost,
                    isEveryone = false
                )
            }
            .distinctBy { it.peerId }
            .sortedWith(compareByDescending<ChatMentionCandidate> { it.isHost }.thenBy { it.displayName.lowercase() })
            .toList()

        // Prefix matches first, then substring matches.
        for (cand in publicParticipants) {
            if (query.isEmpty() || cand.displayName.lowercase().startsWith(query)) {
                results.add(cand)
                if (results.size >= limit) return results
            }
        }
        if (query.isNotEmpty()) {
            for (cand in publicParticipants) {
                val lower = cand.displayName.lowercase()
                if (!lower.startsWith(query) && lower.contains(query)) {
                    results.add(cand)
                    if (results.size >= limit) return results
                }
            }
        }
        return results
    }

    private fun formatChatToastPreview(msg: ChatMessageRecord, taggedForMe: Boolean = false): String {
        val base = run {
            if (msg.isSticker) {
                "sent a sticker"
            } else {
                val allAtts = msg.allAttachments
                if (allAtts.size > 1) {
                    val comment = msg.text.replace(Regex("\\s+"), " ").trim()
                    if (comment.isNotEmpty()) {
                        val full = "sent ${allAtts.size} photos: $comment"
                        if (full.length > 60) full.take(59).trimEnd() + "…" else full
                    } else {
                        "sent ${allAtts.size} photos"
                    }
                } else if (allAtts.size == 1) {
                    val att = allAtts.first()
                    when {
                        att.fileName.contains("snapshot", ignoreCase = true) -> "sent a snapshot"
                        att.kind.equals("video", ignoreCase = true) -> "sent a video"
                        else -> "sent a photo"
                    }
                } else {
                    val normalized = msg.text.replace(Regex("\\s+"), " ").trim()
                    if (normalized.length > 60) normalized.take(59).trimEnd() + "…" else normalized
                }
            }
        }
        if (base.isEmpty()) return ""
        val isEveryoneTag = msg.mentionEveryone ||
            ChatMentionHelper.containsToken(msg.text, ChatMentionHelper.EVERYONE_TOKEN) ||
            ChatMentionHelper.containsToken(msg.text, "all")
        return when {
            isEveryoneTag -> "@everyone: $base"
            taggedForMe -> "mentioned you: $base"
            else -> base
        }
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
        val preferred = DesktopAppSettings.sanitizePreferredAdapter(DesktopAppSettings.state.chatPreferredAdapter)
        if (selectedInterfaceAddress == null || availableInterfaces.none { it.address == selectedInterfaceAddress }) {
            selectedInterfaceAddress = preferred
                .takeIf { pref -> pref.isNotEmpty() && availableInterfaces.any { it.address == pref } }
                ?: availableInterfaces.firstOrNull()?.address
        }
    }

    fun selectInterfaceAddress(address: String?) {
        selectedInterfaceAddress = address
    }

    /**
     * Updates the selected adapter immediately if available in private LAN interfaces,
     * falling back to auto-selection if empty/offline.
     */
    fun applyPreferredInterfaceAddress(address: String?) {
        val clean = DesktopAppSettings.sanitizePreferredAdapter(address)
        if (clean.isEmpty()) {
            selectedInterfaceAddress = availableInterfaces.firstOrNull()?.address
        } else if (availableInterfaces.any { it.address == clean }) {
            selectedInterfaceAddress = clean
        }
    }

    fun refreshSavedArchives() {
        savedArchives = ChatHistorySpillStore.listSavedArchives(historyRootDir)
    }

    fun clearResumeUnlockError() {
        resumeUnlockError = ""
    }

    fun deleteSavedArchive(roomArchiveId: String) {
        scope.launch {
            ChatHistorySpillStore.deleteSavedArchive(historyRootDir, roomArchiveId)
            try { dpapiKeyFile(roomArchiveId).delete() } catch (_: Exception) {}
            refreshSavedArchives()
        }
    }

    fun deleteAllSavedArchives(onComplete: ((Int, Long) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val currentArchives = ChatHistorySpillStore.listSavedArchives(historyRootDir)
            val totalCount = currentArchives.size
            val totalBytes = currentArchives.sumOf { it.diskBytes }
            for (archive in currentArchives) {
                ChatHistorySpillStore.deleteSavedArchive(historyRootDir, archive.roomArchiveId)
                try { dpapiKeyFile(archive.roomArchiveId).delete() } catch (_: Exception) {}
            }
            refreshSavedArchives()
            onComplete?.invoke(totalCount, totalBytes)
        }
    }

    internal fun shouldNotifyIncomingMessage(
        senderPeerId: String,
        myPeerId: String,
        isDrawerOpen: Boolean,
        isAppActive: Boolean
    ): Boolean = senderPeerId != myPeerId && (!isDrawerOpen || !isAppActive)

    fun clearUnreadIfViewing() {
        if (isDrawerOpen && AppLifecycleManager.isAppActive) {
            unreadCount = 0
            unreadMentionCount = 0
        }
    }

    fun openDrawer() {
        unreadCount = 0
        unreadMentionCount = 0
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
        requireApproval: Boolean = DesktopAppSettings.state.chatRequireApprovalDefault,
        openToWatchParty: Boolean = DesktopAppSettings.state.chatOpenToWatchPartyDefault,
        heapCapMb: Int = DesktopAppSettings.state.chatHeapCapMb,
        mediaQuotaMb: Int = DesktopAppSettings.state.chatMediaQuotaMb,
        keepHistoryOnExit: Boolean = DesktopAppSettings.state.chatKeepHistoryOnExit,
        keepMediaOnExit: Boolean = DesktopAppSettings.state.chatKeepMediaOnExit,
        resumeRoomArchiveId: String? = null,
        bindAddressOverride: String? = null,
        backupPassphrase: String = "",
        rememberKeyWithDpapi: Boolean = true,
        resumeSecretInput: String = "",
        onStartResult: ((Boolean) -> Unit)? = null
    ) {
        val cleanTitle = ChatProtocolConstants.sanitizeRoomTitle(roomTitle)
        val cleanAccount = ChatProtocolConstants.sanitizeAccountUsername(accountUsername, fallback = "Host")
        val cleanDisplay = ChatProtocolConstants.resolveDisplayName(nickname, cleanAccount, fallback = cleanAccount)
        val cleanPin = ChatProtocolConstants.sanitizePin(pin)
        val clampedHeap = ChatProtocolConstants.clampHeapCapMb(heapCapMb)
        val clampedQuota = ChatProtocolConstants.clampMediaQuotaMb(mediaQuotaMb)

        scope.launch {
            synchronized(lifecycleLock) {
                if (isHosting || isStartingHost) {
                    onStartResult?.invoke(false)
                    return@launch
                }
                isStartingHost = true
                hostError = ""
                resumeUnlockError = ""
            }

            // If resuming a saved archive, unlock and verify the exact original Room Content Key BEFORE launching server.
            var unlockedResumeKey: ByteArray? = null
            if (!resumeRoomArchiveId.isNullOrBlank()) {
                val archiveMeta = ChatHistorySpillStore.readArchiveMeta(historyRootDir, resumeRoomArchiveId)
                if (archiveMeta == null || archiveMeta.isLegacyUnrecoverable) {
                    isStartingHost = false
                    val err = "Legacy encrypted archive (original key was wiped on close — cannot be decrypted)."
                    hostError = err
                    resumeUnlockError = err
                    onStartResult?.invoke(false)
                    return@launch
                }
                val candidateKey = if (resumeSecretInput.isNotBlank()) {
                    WatchPartyChatCrypto.unlockArchiveRoomKeyWithSecret(resumeSecretInput, archiveMeta)
                } else {
                    val dpapiFile = dpapiKeyFile(resumeRoomArchiveId)
                    val unsealed = WatchPartyChatCrypto.unsealDpapiKeyFromFile(dpapiFile)
                    if (unsealed != null && WatchPartyChatCrypto.verifyArchiveRoomKey(resumeRoomArchiveId, unsealed, archiveMeta)) {
                        unsealed
                    } else {
                        WatchPartyChatCrypto.zeroize(unsealed)
                        null
                    }
                }
                if (candidateKey == null) {
                    isStartingHost = false
                    val err = "Incorrect passphrase or recovery key."
                    resumeUnlockError = err
                    hostError = err
                    onStartResult?.invoke(false)
                    return@launch
                }
                unlockedResumeKey = candidateKey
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

            val roomKeyBytes = unlockedResumeKey ?: WatchPartyChatCrypto.generateRoomContentKey()
            try {
                suppressNextHostClosedNotice = false
                securityAlerts = emptyList()
                pendingKnocks = emptyList()
                lastGeneratedRecoveryKey = ""
                activeArchiveHadManifestOnLaunch = false
                // Layer-2 E2EE room key stays strictly client-side in the `#` invite fragment — NEVER passed to ChatServerStartConfig.
                val roomKeyB64 = WatchPartyChatCrypto.encodeKeyBase64(roomKeyBytes)
                val handle = ChatServerLauncher.launch(cfg, onEvent = ::onServerEvent)
                serverHandle = handle

                // For fresh rooms with Keep History ON (or explicit backup passphrase), stamp ONLY non-secret keyCheck/wrap metadata.
                if (resumeRoomArchiveId.isNullOrBlank() && (keepHistoryOnExit || backupPassphrase.isNotBlank())) {
                    val passChars = backupPassphrase.takeIf { it.isNotBlank() }?.toCharArray()
                    val useDpapi = passChars == null && rememberKeyWithDpapi && isDpapiAvailable
                    try {
                        val manifest = WatchPartyChatCrypto.createArchiveKeyManifest(
                            roomArchiveId = handle.roomArchiveId,
                            roomKey = roomKeyBytes,
                            passphrase = passChars,
                            dpapiLocal = useDpapi
                        )
                        if (useDpapi) {
                            WatchPartyChatCrypto.sealDpapiKeyToFile(roomKeyBytes, dpapiKeyFile(handle.roomArchiveId))
                        }
                        if (passChars == null) {
                            lastGeneratedRecoveryKey = roomKeyB64
                        }
                        ChatHistorySpillStore.stampArchiveKeyManifest(
                            historyRootDir = historyRootDir,
                            roomArchiveId = handle.roomArchiveId,
                            roomTitle = cleanTitle,
                            manifest = manifest
                        )
                        activeArchiveHadManifestOnLaunch = true
                    } finally {
                        passChars?.fill('\u0000')
                    }
                }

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
                this@WatchPartyChatManager.openToWatchParty = openToWatchParty
                this@WatchPartyChatManager.openToWatchPartyError = ""
                this@WatchPartyChatManager.activeOpenChatSessionId = "chat_${WatchPartyChatCrypto.generateRandomToken(12)}"
                this@WatchPartyChatManager.roomTitle = cleanTitle
                isSelfChatHost = true
                if (openToWatchParty) {
                    publishOpenChatIfPossible()
                }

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
                onStartResult?.invoke(true)
            } catch (e: Exception) {
                isStartingHost = false
                isHosting = false
                hostError = e.message ?: "Failed to start Chat Server"
                onStartResult?.invoke(false)
            } finally {
                WatchPartyChatCrypto.zeroize(roomKeyBytes)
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
        if (isHosting && openToWatchParty) {
            publishOpenChatIfPossible()
        }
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

    fun sendTextMessage(
        rawText: String,
        moviePosMs: Long? = null,
        pendingMentionPeerIds: Map<String, String> = emptyMap()
    ) {
        val editing = editingTarget
        if (editing != null) {
            if (editMessage(editing.msgId, rawText, pendingMentionPeerIds)) {
                editingTarget = null
            }
            return
        }
        val client = chatClient ?: return
        val converted = if (DesktopAppSettings.state.chatAutoConvertShortcodes) {
            WatchPartyChatEmojiCatalog.convertAllShortcodes(rawText)
        } else {
            rawText
        }
        val clean = ChatProtocolConstants.sanitizeMessageText(converted)
        if (clean.isEmpty()) return

        val resolved = ChatMentionHelper.resolveOutgoingMentions(
            text = clean,
            participants = participants,
            pendingMentionPeerIds = pendingMentionPeerIds
        )
        val reply = replyTarget
        client.sendMessage(
            text = clean,
            moviePosMs = moviePosMs,
            replyToMsgId = reply?.msgId,
            replyToDisplayName = reply?.senderDisplayName,
            replyToSnippet = reply?.text?.take(90) ?: reply?.attachment?.fileName,
            mentionedPeerIds = resolved.mentionedPeerIds,
            mentionEveryone = resolved.mentionEveryone
        )
        replyTarget = null
    }

    /**
     * Single source of truth for multi-file ingest across the Win11 multi-select Attach picker,
     * Drag-and-Drop, and File Explorer `Ctrl+V` paste.
     *
     * Runs entirely off-EDT:
     * - Images (`jpg/jpeg/png/webp/gif`) stage strictly into [pendingImageAttachments] (cap 20, NEVER auto-send).
     * - A single video (`mp4/webm/mov`, <= 10 MB) with no images uploads through the existing single-video flow.
     * - Mixed images + videos or >1 video keep valid images staged and emit a clear inline notice.
     * - Unsupported files are skipped safely with an inline notice.
     */
    fun handlePickedOrDroppedFiles(
        files: List<File>,
        caption: String = "",
        moviePosMs: Long? = null,
        pendingMentionPeerIds: Map<String, String> = emptyMap(),
        onSingleVideoAccepted: (() -> Unit)? = null
    ) {
        if (files.isEmpty()) return
        scope.launch {
            val allowedImageExts = setOf("jpg", "jpeg", "png", "webp", "gif")
            val allowedVideoExts = setOf("mp4", "webm", "mov")
            val imageFiles = ArrayList<File>()
            val videoFiles = ArrayList<File>()
            var unsupportedCount = 0

            for (file in files) {
                if (!file.exists() || !file.isFile) {
                    unsupportedCount++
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
                when {
                    magic != null && magic.kind == "image" && (ext.isEmpty() || ext in allowedImageExts || magic.mimeType.startsWith("image/")) -> {
                        imageFiles.add(file)
                    }
                    magic != null && magic.kind == "video" && (ext.isEmpty() || ext in allowedVideoExts || magic.mimeType.startsWith("video/")) -> {
                        videoFiles.add(file)
                    }
                    else -> unsupportedCount++
                }
            }

            val noticeParts = ArrayList<String>(3)
            if (imageFiles.isNotEmpty()) {
                val res = stageImagesBlocking(
                    files = imageFiles,
                    capturedAtPosMs = null,
                    deleteSourceFilesAfterCopy = false,
                    suppressNotice = true
                )
                if (res.skippedForCap > 0) {
                    noticeParts.add("Maximum ${ChatProtocolConstants.MAX_IMAGES_PER_MESSAGE} images per message — added ${res.addedCount} (${res.skippedForCap} skipped).")
                } else if (res.rejectedCount > 0 && res.addedCount == 0) {
                    unsupportedCount += res.rejectedCount
                }
            }

            if (videoFiles.size == 1 && imageFiles.isEmpty()) {
                if (onSingleVideoAccepted != null) {
                    javax.swing.SwingUtilities.invokeLater { onSingleVideoAccepted() }
                }
                sendVideoFileInternal(
                    file = videoFiles.first(),
                    caption = caption,
                    moviePosMs = moviePosMs,
                    pendingMentionPeerIds = pendingMentionPeerIds
                )
            } else if (videoFiles.isNotEmpty()) {
                noticeParts.add("Videos must be sent separately (1 at a time, max 10 MB).")
            }

            if (unsupportedCount > 0) {
                noticeParts.add("Skipped $unsupportedCount unsupported file(s).")
            }

            if (noticeParts.isNotEmpty()) {
                showTransientNotice(noticeParts.joinToString(" "), durationMs = 4_500L)
            }
        }
    }

    fun ingestMediaFiles(
        files: List<File>,
        caption: String = "",
        moviePosMs: Long? = null,
        pendingMentionPeerIds: Map<String, String> = emptyMap()
    ) {
        handlePickedOrDroppedFiles(files, caption, moviePosMs, pendingMentionPeerIds)
    }

    /**
     * Exposes a safe transient notice helper for UI clipboard/drag guards.
     */
    fun postTransientNotice(message: String, durationMs: Long = 3_500L) {
        showTransientNotice(message, durationMs)
    }

    /**
     * Stages up to [ChatProtocolConstants.MAX_IMAGES_PER_MESSAGE] (20) images into temp draft files
     * with tiny <= 160px preview thumbnails so full-resolution bitmaps never accumulate on `-Xmx768m`.
     */
    fun stageImages(
        files: List<File>,
        capturedAtPosMs: Long? = null,
        deleteSourceFilesAfterCopy: Boolean = false
    ) {
        if (files.isEmpty()) return
        scope.launch {
            stageImagesBlocking(files, capturedAtPosMs, deleteSourceFilesAfterCopy)
        }
    }

    fun stageImagesBlocking(
        files: List<File>,
        capturedAtPosMs: Long? = null,
        deleteSourceFilesAfterCopy: Boolean = false,
        suppressNotice: Boolean = false
    ): StageResult {
        if (files.isEmpty()) return StageResult(0, 0, 0)
        draftsRootDir.mkdirs()

        val added = ArrayList<PendingImageDraft>()
        var skippedForCap = 0
        var rejectedCount = 0

        for (source in files) {
            try {
                if (!source.exists() || !source.isFile) {
                    rejectedCount++
                    continue
                }
                val hdr = ByteArray(32)
                try {
                    source.inputStream().use { it.read(hdr) }
                } catch (_: Exception) {
                    rejectedCount++
                    continue
                }
                val format = ChatMediaStore.detectMagicFormat(hdr)
                if (format == null || format.kind != "image") {
                    rejectedCount++
                    continue
                }
                if (source.length() > ChatMediaStore.IMAGE_PRE_DECODE_MAX_BYTES) {
                    rejectedCount++
                    uploadError = "Image is too large to optimize safely (max 60 MB source)."
                    continue
                }

                val canAccept = synchronized(draftsLock) {
                    pendingImageAttachments.size + added.size < ChatProtocolConstants.MAX_IMAGES_PER_MESSAGE
                }
                if (!canAccept) {
                    skippedForCap++
                    continue
                }

                val draftId = "draft_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                val draftFile = File(draftsRootDir, "$draftId.${format.extension}")
                source.copyTo(draftFile, overwrite = true)

                val (previewBmp, w, h) = createDraftPreviewThumbnail(draftFile, format.extension)
                val safeName = ChatMediaStore.sanitizeDisplayFileName(source.name, "image.${format.extension}")
                added.add(
                    PendingImageDraft(
                        draftId = draftId,
                        tempFile = draftFile,
                        previewBitmap = previewBmp,
                        displayName = safeName,
                        mimeType = format.mimeType,
                        sizeBytes = draftFile.length(),
                        width = w,
                        height = h,
                        capturedAtPosMs = capturedAtPosMs?.takeIf { it >= 0L }
                    )
                )
            } catch (_: Exception) {
                rejectedCount++
            } finally {
                if (deleteSourceFilesAfterCopy) {
                    try { source.delete() } catch (_: Exception) {}
                }
            }
        }

        var keptCount = 0
        if (added.isNotEmpty()) {
            synchronized(draftsLock) {
                val roomLeft = (ChatProtocolConstants.MAX_IMAGES_PER_MESSAGE - pendingImageAttachments.size).coerceAtLeast(0)
                val kept = added.take(roomLeft)
                val overflow = added.drop(roomLeft)
                overflow.forEach { try { it.tempFile.delete() } catch (_: Exception) {} }
                skippedForCap += overflow.size
                keptCount = kept.size
                pendingImageAttachments = pendingImageAttachments + kept
            }
        }

        if (!suppressNotice) {
            if (skippedForCap > 0) {
                showTransientNotice(
                    "Maximum ${ChatProtocolConstants.MAX_IMAGES_PER_MESSAGE} images per message — added $keptCount ($skippedForCap skipped).",
                    durationMs = 4_500L
                )
            } else if (rejectedCount > 0 && keptCount == 0) {
                showTransientNotice("Ignored $rejectedCount non-image or oversized file(s)", durationMs = 3_500L)
            }
        }

        return StageResult(addedCount = keptCount, skippedForCap = skippedForCap, rejectedCount = rejectedCount)
    }

    private fun createDraftPreviewThumbnail(draftFile: File, extension: String): Triple<ImageBitmap, Int, Int> {
        var decoded: BufferedImage? = null
        var scaled: BufferedImage? = null
        return try {
            decoded = if (extension != "webp") ImageIO.read(draftFile) else null
            if (decoded != null) {
                val origW = decoded.width
                val origH = decoded.height
                val maxSide = 160.0
                val scale = minOf(1.0, maxSide / maxOf(origW, origH).toDouble())
                val tw = maxOf(1, (origW * scale).toInt())
                val th = maxOf(1, (origH * scale).toInt())
                scaled = BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB)
                val g = scaled.createGraphics()
                g.drawImage(decoded, 0, 0, tw, th, null)
                g.dispose()
                val baos = ByteArrayOutputStream()
                ImageIO.write(scaled, "jpg", baos)
                val bytes = baos.toByteArray()
                try {
                    Triple(SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap(), origW, origH)
                } finally {
                    bytes.fill(0)
                }
            } else {
                val ph = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
                scaled = ph
                val baos = ByteArrayOutputStream()
                ImageIO.write(ph, "jpg", baos)
                val bytes = baos.toByteArray()
                try {
                    Triple(SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap(), 0, 0)
                } finally {
                    bytes.fill(0)
                }
            }
        } catch (_: Throwable) {
            val ph = BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB)
            scaled = ph
            val baos = ByteArrayOutputStream()
            ImageIO.write(ph, "jpg", baos)
            val bytes = baos.toByteArray()
            try {
                Triple(SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap(), 0, 0)
            } finally {
                bytes.fill(0)
            }
        } finally {
            decoded?.flush()
            scaled?.flush()
        }
    }

    fun removePendingImage(draftId: String) {
        synchronized(draftsLock) {
            val target = pendingImageAttachments.firstOrNull { it.draftId == draftId } ?: return
            pendingImageAttachments = pendingImageAttachments.filterNot { it.draftId == draftId }
            try { target.tempFile.delete() } catch (_: Exception) {}
        }
    }

    fun clearPendingImages() {
        synchronized(draftsLock) {
            val old = pendingImageAttachments
            pendingImageAttachments = emptyList()
            for (d in old) {
                try { d.tempFile.delete() } catch (_: Exception) {}
            }
        }
        try {
            draftsRootDir.listFiles()?.forEach { f ->
                if (f.isFile) f.delete()
            }
        } catch (_: Exception) {}
    }

    fun cancelPendingBatchUpload() {
        batchUploadCancelled.set(true)
        try { activeBatchUploadJob?.cancel() } catch (_: Exception) {}
        activeBatchUploadJob = null
        isBatchUploading = false
        batchUploadIndex = 0
        batchUploadTotal = 0
        batchUploadStatusText = ""
        uploadProgress = null
    }

    /**
     * Sends either a text-only message, an image-only message (1–20 staged images), or
     * 1–20 staged images + comment (up to 2,000 chars with `:emoji:` conversion and `@mentions`).
     * Uploads strictly sequentially (`1 upload/peer`).
     */
    fun sendDraftMessage(
        rawText: String,
        moviePosMs: Long? = null,
        pendingMentionPeerIds: Map<String, String> = emptyMap(),
        onSuccess: (() -> Unit)? = null
    ) {
        val editing = editingTarget
        if (editing != null) {
            if (editMessage(editing.msgId, rawText, pendingMentionPeerIds)) {
                editingTarget = null
                onSuccess?.invoke()
            }
            return
        }

        val staged = synchronized(draftsLock) { pendingImageAttachments.toList() }
        if (staged.isEmpty()) {
            sendTextMessage(rawText, moviePosMs, pendingMentionPeerIds)
            onSuccess?.invoke()
            return
        }

        val client = chatClient ?: return
        if (isBatchUploading) return

        val quotaBytes = DesktopAppSettings.state.chatMediaQuotaMb.toLong() * 1024L * 1024L
        val totalStagedBytes = staged.sumOf { it.sizeBytes }
        val nearQuota = totalStagedBytes > (quotaBytes * 0.85).toLong()
        if (nearQuota) {
            dropNoticeText = "Large batch near ${DesktopAppSettings.state.chatMediaQuotaMb} MB quota — optimizing to prevent eviction."
        }

        batchUploadCancelled.set(false)
        isBatchUploading = true
        batchUploadIndex = 0
        batchUploadTotal = staged.size
        uploadError = ""
        uploadProgress = 0.02f

        activeBatchUploadJob = scope.launch {
            val uploadedAttachments = ArrayList<ChatAttachment>(staged.size)
            try {
                for ((idx, draft) in staged.withIndex()) {
                    if (batchUploadCancelled.get()) {
                        uploadStatusText = ""
                        batchUploadStatusText = "Upload cancelled — staged images kept."
                        return@launch
                    }
                    batchUploadIndex = idx + 1
                    batchUploadStatusText = "Uploading ${idx + 1} / ${staged.size}..."
                    uploadStatusText = batchUploadStatusText

                    var tempOptimized: File? = null
                    try {
                        val fileToUpload = if (draft.sizeBytes > ChatProtocolConstants.MAX_UPLOAD_BYTES ||
                            (nearQuota && draft.sizeBytes > 1_500_000L && draft.mimeType != "image/gif")
                        ) {
                            uploadStatusText = "Optimizing ${idx + 1} / ${staged.size}..."
                            val optimized = ChatMediaStore.compressImageToFitLimit(draft.tempFile)
                            if (optimized != null) {
                                tempOptimized = optimized
                                optimized
                            } else if (draft.sizeBytes > ChatProtocolConstants.MAX_UPLOAD_BYTES) {
                                throw IllegalStateException(
                                    if (draft.mimeType == "image/gif") "Animated GIF exceeds 10 MB and cannot be auto-compressed."
                                    else "Could not optimize image to fit under 10 MB."
                                )
                            } else {
                                draft.tempFile
                            }
                        } else {
                            draft.tempFile
                        }

                        if (batchUploadCancelled.get()) return@launch
                        val uploaded = client.uploadMediaFile(fileToUpload) { p ->
                            uploadProgress = ((idx + p) / maxOf(1, staged.size).toFloat()).coerceIn(0f, 1f)
                        }
                        uploadedAttachments.add(uploaded)
                    } finally {
                        try { tempOptimized?.delete() } catch (_: Exception) {}
                    }
                }

                if (batchUploadCancelled.get()) return@launch

                val converted = if (DesktopAppSettings.state.chatAutoConvertShortcodes) {
                    WatchPartyChatEmojiCatalog.convertAllShortcodes(rawText)
                } else {
                    rawText
                }
                val cleanText = ChatProtocolConstants.sanitizeMessageText(converted)
                val resolved = ChatMentionHelper.resolveOutgoingMentions(
                    text = cleanText,
                    participants = participants,
                    pendingMentionPeerIds = pendingMentionPeerIds
                )
                val reply = replyTarget
                client.sendMessage(
                    text = cleanText,
                    moviePosMs = moviePosMs ?: staged.firstNotNullOfOrNull { it.capturedAtPosMs },
                    replyToMsgId = reply?.msgId,
                    replyToDisplayName = reply?.senderDisplayName,
                    replyToSnippet = reply?.text?.take(90) ?: reply?.allAttachments?.firstOrNull()?.fileName,
                    attachments = uploadedAttachments,
                    mentionedPeerIds = resolved.mentionedPeerIds,
                    mentionEveryone = resolved.mentionEveryone
                )
                replyTarget = null
                // Clear staged drafts and delete temp files strictly after successful send.
                clearPendingImages()
                onSuccess?.invoke()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Preserve comment + remaining staged drafts cleanly on partial failure.
                uploadError = "Upload failed on image $batchUploadIndex / ${staged.size}: ${e.message ?: "Network error"}"
            } finally {
                isBatchUploading = false
                batchUploadIndex = 0
                batchUploadTotal = 0
                batchUploadStatusText = ""
                uploadStatusText = ""
                uploadProgress = null
                activeBatchUploadJob = null
            }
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

    fun sendPendingSnapshot(
        caption: String = "",
        pendingMentionPeerIds: Map<String, String> = emptyMap()
    ) {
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
                sendMediaFileAndAwait(snap.file, effectiveCaption, snap.capturedAtPosMs, pendingMentionPeerIds)
            } finally {
                try { snap.file.delete() } catch (_: Exception) {}
            }
        }
    }

    private fun sendMediaFileAndAwait(
        file: File,
        caption: String,
        moviePosMs: Long?,
        pendingMentionPeerIds: Map<String, String> = emptyMap()
    ) {
        val client = chatClient ?: return
        uploadError = ""
        uploadProgress = 0.02f
        try {
            val attachment = client.uploadMediaFile(file) { p -> uploadProgress = p }
            val cleanCaption = ChatProtocolConstants.sanitizeMessageText(caption)
            val resolved = ChatMentionHelper.resolveOutgoingMentions(
                text = cleanCaption,
                participants = participants,
                pendingMentionPeerIds = pendingMentionPeerIds
            )
            val reply = replyTarget
            client.sendMessage(
                text = cleanCaption,
                moviePosMs = moviePosMs,
                replyToMsgId = reply?.msgId,
                replyToDisplayName = reply?.senderDisplayName,
                replyToSnippet = reply?.text?.take(90) ?: reply?.attachment?.fileName,
                attachment = attachment,
                mentionedPeerIds = resolved.mentionedPeerIds,
                mentionEveryone = resolved.mentionEveryone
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

    fun sendMediaFile(
        file: File,
        caption: String = "",
        moviePosMs: Long? = null,
        pendingMentionPeerIds: Map<String, String> = emptyMap()
    ) {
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
        // Images (including Ctrl+V clipboard pastes) stage cleanly into pendingImageAttachments instead of sending immediately!
        if (format.kind == "image") {
            val isClipboardTemp = file.name.startsWith("clotube_paste_")
            stageImages(listOf(file), capturedAtPosMs = moviePosMs, deleteSourceFilesAfterCopy = isClipboardTemp)
            return
        }
        sendVideoFileInternal(file, caption, moviePosMs, pendingMentionPeerIds)
    }

    private fun sendVideoFileInternal(
        file: File,
        caption: String = "",
        moviePosMs: Long? = null,
        pendingMentionPeerIds: Map<String, String> = emptyMap()
    ) {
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
                val cleanCaption = ChatProtocolConstants.sanitizeMessageText(caption)
                val resolved = ChatMentionHelper.resolveOutgoingMentions(
                    text = cleanCaption,
                    participants = participants,
                    pendingMentionPeerIds = pendingMentionPeerIds
                )
                val reply = replyTarget
                client.sendMessage(
                    text = cleanCaption,
                    moviePosMs = moviePosMs,
                    replyToMsgId = reply?.msgId,
                    replyToDisplayName = reply?.senderDisplayName,
                    replyToSnippet = reply?.text?.take(90) ?: reply?.attachment?.fileName,
                    attachment = attachment,
                    mentionedPeerIds = resolved.mentionedPeerIds,
                    mentionEveryone = resolved.mentionEveryone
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

    fun editMessage(
        targetMsgId: String,
        rawNewText: String,
        pendingMentionPeerIds: Map<String, String> = emptyMap()
    ): Boolean {
        val client = chatClient ?: return false
        val target = messages.firstOrNull { it.msgId == targetMsgId } ?: return false
        if (target.deleted || target.recordType == ChatProtocolConstants.RECORD_SYSTEM) return false
        val isOwnMessage = target.senderPeerId == myPeerId ||
            (myAccountUsername.isNotBlank() &&
                target.senderAccountUsername.equals(myAccountUsername, ignoreCase = true))
        if (!isOwnMessage) return false

        val converted = if (DesktopAppSettings.state.chatAutoConvertShortcodes) {
            WatchPartyChatEmojiCatalog.convertAllShortcodes(rawNewText)
        } else {
            rawNewText
        }
        val clean = ChatProtocolConstants.sanitizeMessageText(converted)
        // Reject whitespace-only edits ONLY when the message has no attachment.
        if (clean.isEmpty() && target.attachment == null) return false

        val resolved = ChatMentionHelper.resolveOutgoingMentions(
            text = clean,
            participants = participants,
            pendingMentionPeerIds = pendingMentionPeerIds
        )
        client.sendEdit(
            targetMsgId = target.msgId,
            newText = clean,
            mentionedPeerIds = resolved.mentionedPeerIds,
            mentionEveryone = resolved.mentionEveryone,
            targetMsgSeq = target.msgSeq,
            nextEditRevision = target.editRevision + 1,
            preserveAttachment = target.attachment,
            preserveAttachments = target.allAttachments,
            preserveMoviePosMs = target.moviePosMs,
            preserveIsSticker = target.isSticker,
            preserveStickerName = target.stickerName
        )
        return true
    }

    fun sendEdit(
        targetMsgId: String,
        newText: String,
        pendingMentionPeerIds: Map<String, String> = emptyMap()
    ) {
        editMessage(targetMsgId, newText, pendingMentionPeerIds)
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
        val effectiveTyping = isTyping &&
            DesktopAppSettings.state.chatShowTypingIndicator &&
            AppLifecycleManager.isAppActive
        chatClient?.sendTyping(effectiveTyping)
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
        val attachment = messages.firstNotNullOfOrNull { m ->
            m.allAttachments.firstOrNull { it.mediaId == mediaId }
        } ?: return null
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

    private fun showTransientNotice(message: String, durationMs: Long = 3_500L) {
        val seq = noticeSequence.incrementAndGet()
        dropNoticeText = message
        scope.launch {
            delay(durationMs)
            if (noticeSequence.get() == seq && dropNoticeText == message) {
                dropNoticeText = ""
            }
        }
    }

    /**
     * Uploads and sends a locally stored custom sticker as a single Layer-2 E2EE message
     * (`isSticker = true`, blank text) without clearing composer drafts or staged multi-image attachments.
     * Respects the server's `1 upload/peer` limit cleanly.
     */
    fun sendSticker(stickerId: String) {
        val client = chatClient ?: run {
            showTransientNotice("Connect to chat before sending a sticker.")
            return
        }
        val canStart = synchronized(uploadSlotLock) {
            if (isBatchUploading || uploadProgress != null) {
                false
            } else {
                uploadProgress = 0.02f
                true
            }
        }
        if (!canStart) {
            showTransientNotice("Wait for the current upload to finish before sending a sticker.")
            return
        }

        scope.launch {
            var tempFile: File? = null
            try {
                uploadError = ""
                uploadStatusText = "Sending sticker..."
                WatchPartyStickerStore.ensureLoaded()
                val sticker = WatchPartyStickerStore.stickers.value.firstOrNull { it.id == stickerId }
                    ?: run {
                        showTransientNotice("Sticker not found.")
                        return@launch
                    }
                val bytes = WatchPartyStickerStore.loadStickerBytes(stickerId)
                    ?: run {
                        showTransientNotice("Sticker file is unavailable.")
                        return@launch
                    }
                clientDownloadsDir.mkdirs()
                val ext = if (sticker.mime == "image/gif") "gif" else "png"
                val dest = File(clientDownloadsDir, "clotube_sticker_${UUID.randomUUID().toString().replace("-", "")}.$ext")
                tempFile = dest
                dest.writeBytes(bytes)

                val attachment = client.uploadMediaFile(dest) { p -> uploadProgress = p }
                val reply = replyTarget
                client.sendMessage(
                    text = "",
                    moviePosMs = null,
                    replyToMsgId = reply?.msgId,
                    replyToDisplayName = reply?.senderDisplayName,
                    replyToSnippet = reply?.text?.take(90)?.ifBlank {
                        if (reply.isSticker) "Sticker" else reply.allAttachments.firstOrNull()?.fileName
                    },
                    attachment = attachment,
                    isSticker = true,
                    stickerName = sticker.name.take(LocalStickerStore.MAX_NAME_LENGTH)
                )
                replyTarget = null
            } catch (e: Exception) {
                showTransientNotice(e.message ?: "Failed to send sticker.")
            } finally {
                try { tempFile?.delete() } catch (_: Exception) {}
                uploadStatusText = ""
                synchronized(uploadSlotLock) {
                    uploadProgress = null
                }
            }
        }
    }

    /**
     * Fetches decrypted bytes for an E2EE chat media attachment off-EDT and saves it into
     * the local custom sticker store (strictly outside temp/archive folders).
     */
    fun saveChatAttachmentAsSticker(mediaId: String, suggestedName: String? = null) {
        val attachment = messages.firstNotNullOfOrNull { m ->
            m.allAttachments.firstOrNull { it.mediaId == mediaId }
        } ?: run {
            showTransientNotice("Attachment not found.")
            return
        }
        val client = chatClient
        scope.launch {
            var tempDl: File? = null
            try {
                val liveFile = activeMediaPreview?.takeIf { it.attachment.mediaId == mediaId }?.localFile
                val bytes = if (liveFile != null && liveFile.exists() && liveFile.length() == attachment.sizeBytes) {
                    if (liveFile.length() > LocalStickerStore.MAX_PRE_DECODE_BYTES) {
                        showTransientNotice("Image is too large (max 25 MB).")
                        return@launch
                    }
                    liveFile.readBytes()
                } else {
                    if (client == null) {
                        showTransientNotice("Not connected to chat.")
                        return@launch
                    }
                    val ext = attachment.fileName.substringAfterLast('.', "").takeIf { it.length in 2..5 } ?: "bin"
                    clientDownloadsDir.mkdirs()
                    val dl = File.createTempFile("clotube_stk_dl_", ".$ext", clientDownloadsDir)
                    tempDl = dl
                    client.downloadMediaToFile(attachment, dl)
                    if (dl.length() > LocalStickerStore.MAX_PRE_DECODE_BYTES) {
                        showTransientNotice("Image is too large (max 25 MB).")
                        return@launch
                    }
                    dl.readBytes()
                }
                val name = suggestedName?.takeIf { it.isNotBlank() }
                    ?: attachment.fileName.substringBeforeLast('.')
                saveBytesAsStickerInternal(bytes, name)
            } catch (e: Exception) {
                showTransientNotice(e.message ?: "Failed to save sticker.")
            } finally {
                try { tempDl?.delete() } catch (_: Exception) {}
            }
        }
    }

    fun saveBytesAsSticker(bytes: ByteArray, suggestedName: String? = null) {
        scope.launch {
            saveBytesAsStickerInternal(bytes, suggestedName)
        }
    }

    private fun saveBytesAsStickerInternal(bytes: ByteArray, suggestedName: String?) {
        when (val result = WatchPartyStickerStore.saveStickerFromBytes(bytes, suggestedName)) {
            is SaveStickerResult.Saved -> showTransientNotice("Saved to custom stickers")
            is SaveStickerResult.AlreadyExists -> showTransientNotice("Already in your stickers")
            is SaveStickerResult.Error -> showTransientNotice(result.message)
        }
    }

    /**
     * Imports one or more local image files sequentially off-EDT into custom sticker storage
     * and posts a concise summary notice.
     */
    fun importCustomStickers(files: List<File>) {
        if (files.isEmpty()) return
        scope.launch {
            var added = 0
            var duplicates = 0
            var failed = 0
            var lastError = ""
            for (file in files) {
                when (val result = WatchPartyStickerStore.saveStickerFromFile(file)) {
                    is SaveStickerResult.Saved -> added++
                    is SaveStickerResult.AlreadyExists -> duplicates++
                    is SaveStickerResult.Error -> {
                        failed++
                        lastError = result.message
                    }
                }
            }
            val notice = if (files.size == 1) {
                when {
                    added == 1 -> "Saved to custom stickers"
                    duplicates == 1 -> "Already in your stickers"
                    else -> lastError.ifBlank { "Failed to import sticker." }
                }
            } else {
                buildString {
                    append("Added ")
                    append(added)
                    append(if (added == 1) " sticker" else " stickers")
                    val details = ArrayList<String>(2)
                    if (duplicates > 0) {
                        details.add("$duplicates duplicate${if (duplicates == 1) "" else "s"} skipped")
                    }
                    if (failed > 0) {
                        details.add("$failed failed")
                    }
                    if (details.isNotEmpty()) {
                        append(" (")
                        append(details.joinToString(", "))
                        append(")")
                    }
                    append(".")
                }
            }
            showTransientNotice(notice, durationMs = 4_500L)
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
                unreadMentionCount != 0 ||
                isDrawerOpen ||
                isHostPanelOpen ||
                isComposerFocused ||
                messages.isNotEmpty() ||
                activeMediaPreview != null ||
                pendingSnapshot != null ||
                pendingImageAttachments.isNotEmpty() ||
                activeClipPlayer != null ||
                activeOpenChatOffer != null ||
                pendingOpenChatJoins.isNotEmpty() ||
                dismissedOpenChatIds.isNotEmpty() ||
                attachedSyncController != null
        }
        if (!hasAnythingToClean) return

        val hadServerHandle = serverHandle != null
        releaseActiveClipPlayer()
        val liveFile = activeMediaPreview?.localFile
        activeMediaPreview = null
        try { liveFile?.delete() } catch (_: Throwable) {}

        stopHostingBlocking(reason = "watch_party_ended", resetPanelToChooser = true)
        dismissedOpenChatIds.clear()
        pendingOpenChatJoins.clear()
        activeOpenChatOffer = null
        isJoiningOpenChat = false
        openChatJoinError = ""
        openToWatchPartyError = ""
        attachedSyncController = null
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
        WatchPartyChatSoundPlayer.release()
        val liveFile = activeMediaPreview?.localFile
        activeMediaPreview = null
        try { liveFile?.delete() } catch (_: Throwable) {}
        stopHostingBlocking("app_exit")
        cancelPendingBatchUpload()
        clearPendingImages()
        try { ChatImageCache.clear() } catch (_: Throwable) {}
        try { clientDownloadsDir.deleteRecursively() } catch (_: Throwable) {}
    }

    private fun stopHostingBlocking(reason: String, resetPanelToChooser: Boolean = false) {
        withdrawOpenChatIfPossible()
        activeOpenChatSessionId = ""
        openToWatchParty = DesktopAppSettings.state.chatOpenToWatchPartyDefault
        openToWatchPartyError = ""

        val client = synchronized(lifecycleLock) {
            val c = chatClient
            chatClient = null
            c
        }
        try { client?.close() } catch (_: Exception) {}

        val closingArchiveId = hostRoomArchiveId
        val hadManifestOnLaunch = activeArchiveHadManifestOnLaunch
        activeArchiveHadManifestOnLaunch = false

        val handle = synchronized(lifecycleLock) {
            val h = serverHandle
            serverHandle = null
            h
        }
        if (handle != null) {
            try { handle.shutdownAndAwait(reason = reason, timeoutMs = 1_500L) } catch (_: Exception) {}
        }

        // Remove orphan manifest/DPAPI keystore artifacts if a fresh room closed without saving segments.
        if (hadManifestOnLaunch && closingArchiveId.isNotBlank()) {
            val archiveDir = File(historyRootDir, ChatHistorySpillStore.safeArchiveId(closingArchiveId))
            val segDir = File(archiveDir, "segments")
            val hasSavedSegments = segDir.exists() && (segDir.listFiles()?.any { it.isFile && it.name.endsWith(".jsonl") } == true)
            if (!hasSavedSegments) {
                try { archiveDir.deleteRecursively() } catch (_: Exception) {}
                try { dpapiKeyFile(closingArchiveId).delete() } catch (_: Exception) {}
            }
        }

        isHosting = false
        isStartingHost = false
        hostInviteUrl = ""
        hostBindAddress = ""
        hostPort = 0
        hostRoomArchiveId = ""
        hostMode = ""
        hostError = ""
        resumeUnlockError = ""
        lastGeneratedRecoveryKey = ""
        pendingKnocks = emptyList()
        securityAlerts = emptyList()
        isSelfChatHost = false
        roomTitle = "Watch Party Chat"
        if (resetPanelToChooser) {
            isDrawerOpen = false
            isHostPanelOpen = false
            isComposerFocused = false
            isDragOverChatDrawer = false
            activeDrawerBoundsInWindow = null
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
                    val shouldNotify = shouldNotifyIncomingMessage(
                        senderPeerId = msg.senderPeerId,
                        myPeerId = myPeerId,
                        isDrawerOpen = isDrawerOpen,
                        isAppActive = AppLifecycleManager.isAppActive
                    )
                    if (shouldNotify) {
                        unreadCount += 1
                        val taggedForMe = ChatMentionHelper.isMessageTaggedForMe(
                            msg = msg,
                            localPeerId = myPeerId,
                            localDisplayName = myDisplayName
                        )
                        if (taggedForMe) {
                            unreadMentionCount += 1
                        }
                        val shouldEmit = DesktopAppSettings.shouldEmitChatNotification(
                            mode = DesktopAppSettings.state.chatNotificationMode,
                            taggedForMe = taggedForMe
                        )
                        if (shouldEmit && msg.recordType == ChatProtocolConstants.RECORD_MESSAGE) {
                            playChimeIfAllowed()
                            if (!isDrawerOpen) {
                                val senderLabel = msg.senderDisplayName.ifBlank { "Member" }
                                val preview = formatChatToastPreview(msg, taggedForMe = taggedForMe)
                                if (preview.isNotEmpty()) {
                                    for (cb in chatToastListeners) {
                                        try { cb(senderLabel, preview) } catch (_: Throwable) {}
                                    }
                                }
                            }
                        }
                    }
                }

                override fun onMessageEdited(op: ChatMessageRecord) {
                    val target = op.targetMsgId ?: return
                    val current = messages.firstOrNull { it.msgId == target } ?: return
                    if (current.deleted) return
                    // Reject stale out-of-order edits strictly by monotonic editRevision.
                    if ((op.editRevision > 0 || current.editRevision > 0) && op.editRevision <= current.editRevision) {
                        return
                    }
                    val updatedAttachment = op.attachment ?: current.attachment
                    val updatedMoviePos = op.moviePosMs ?: current.moviePosMs
                    val updatedSnippet = op.text.take(90).ifBlank { updatedAttachment?.fileName }
                    val updatedMsg = current.copy(
                        senderDisplayName = op.senderDisplayName.ifBlank { current.senderDisplayName },
                        text = op.text,
                        moviePosMs = updatedMoviePos,
                        attachment = updatedAttachment,
                        attachments = if (op.allAttachments.isNotEmpty()) op.allAttachments else current.allAttachments,
                        isSticker = current.isSticker || op.isSticker,
                        stickerName = current.stickerName ?: op.stickerName,
                        editedAtMs = op.editedAtMs ?: op.sentAtMs,
                        editRevision = maxOf(current.editRevision, op.editRevision),
                        mentionedPeerIds = op.mentionedPeerIds,
                        mentionEveryone = op.mentionEveryone
                    )
                    // Silent in-place update: NO chime, NO toast, NO unreadCount / unreadMentionCount bump.
                    // Refresh any live reply preview snippets referencing the edited message too.
                    messages = messages.map { m ->
                        when {
                            m.msgId == target -> updatedMsg
                            m.replyToMsgId == target -> m.copy(replyToSnippet = updatedSnippet)
                            else -> m
                        }
                    }
                    if (replyTarget?.msgId == target) {
                        replyTarget = updatedMsg
                    }
                }

                override fun onMessageDeleted(op: ChatMessageRecord) {
                    val target = op.targetMsgId ?: return
                    if (editingTarget?.msgId == target) editingTarget = null
                    if (replyTarget?.msgId == target) replyTarget = null
                    onMessageHardDeleted(target, op.msgSeq, pinnedMsgIds.filter { it != target })
                }

                override fun onMessageHardDeleted(targetMsgId: String, msgSeq: Long, pinnedIds: List<String>) {
                    val removed = messages.firstOrNull { it.msgId == targetMsgId }
                    val removedMediaIds = removed?.allAttachments
                        ?.mapNotNull { it.mediaId.takeIf { id -> id.isNotBlank() } }
                        .orEmpty()
                    if (removedMediaIds.isNotEmpty()) {
                        ChatImageCache.evictAll(removedMediaIds)
                        try {
                            clientDownloadsDir.listFiles()?.forEach { f ->
                                if (f.isFile && removedMediaIds.any { mid ->
                                        f.nameWithoutExtension.equals(mid, ignoreCase = true) ||
                                            f.name.startsWith("$mid.", ignoreCase = true)
                                    }
                                ) {
                                    f.delete()
                                }
                            }
                        } catch (_: Exception) {}
                        if (activeMediaPreview?.attachment?.mediaId in removedMediaIds) {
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
        unreadMentionCount = 0
        replyTarget = null
        editingTarget = null
        activeMediaPreview = null
        uploadProgress = null
        uploadError = ""
        roomSafetyFingerprint = ""
        activeMediaTitle = null
        cancelPendingBatchUpload()
        clearPendingImages()
        discardPendingSnapshot()
    }

    private fun playChimeIfAllowed() {
        val sound = DesktopAppSettings.state.chatNotificationSound
        if (sound == ChatNotificationSound.MUTED) return
        val customPath = DesktopAppSettings.state.chatCustomSoundPath
        scope.launch(Dispatchers.IO) {
            WatchPartyChatSoundPlayer.playIfAllowed(
                sound = sound,
                customSoundPath = customPath
            ) {
                DesktopAppSettings.state.chatNotificationSound == ChatNotificationSound.MUTED
            }
        }
    }
}
