package com.clotube.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LiquidGlassPill
import com.clotube.desktop.ui.motion.LocalAmbientGlassConfig
import com.clotube.desktop.ui.motion.NumericRollingText
import com.clotube.desktop.ui.motion.rememberKeyframeBadgeState
import com.clotube.desktop.ui.motion.scrollTransitionItem
import com.clotube.desktop.ui.motion.symbolBounce
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import com.clotube.desktop.ui.components.AmbientModeIcon
import com.clotube.desktop.ui.components.CinemaColorFilter
import com.clotube.desktop.ui.components.DesktopPauseOverlay
import com.clotube.desktop.ui.components.HoverRevealVolumeControl
import com.clotube.desktop.ui.components.LiveVideoAmbientProducer
import com.clotube.desktop.ui.components.PacedBufferingSpinner
import com.clotube.desktop.ui.components.PlayPauseBezelOverlay
import com.clotube.desktop.ui.components.PlayPauseFeedbackAction
import com.clotube.desktop.ui.components.PlayerSettingsMenuOverlay
import com.clotube.desktop.ui.components.PlayerSettingsPage
import com.clotube.desktop.ui.components.SettingsGearButton
import com.clotube.desktop.ui.components.SubtitleCanvasOverlay
import com.clotube.desktop.ui.components.SubtitleScaleOsdBadge
import com.clotube.desktop.ui.components.VideoPlaybackStatsContent
import com.clotube.desktop.ui.components.WatchPartyCallbackBridge
import com.clotube.desktop.ui.components.WatchPartyChatDrawer
import com.clotube.desktop.ui.components.WatchPartyPipSnapshot
import com.clotube.desktop.ui.components.WatchPartyViewerNotificationOverlay
import com.clotube.desktop.ui.components.onCtrlScrollSubtitleScale
import com.clotube.desktop.ui.components.rememberWatchPartyViewerNotificationState
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.clotube.desktop.auth.DesktopAuthManager
import com.clotube.desktop.chat.WatchPartyChatManager
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.data.DesktopOnlineMetadataResolver
import com.clotube.desktop.data.DesktopSequenceManager
import com.clotube.desktop.data.DesktopWatchHistoryManager
import com.clotube.desktop.data.DesktopWatchHistorySync
import com.clotube.desktop.data.DesktopWatchlistManager
import com.clotube.desktop.data.DesktopWatchlistSync
import com.clotube.desktop.data.MovieRichDetails
import com.clotube.desktop.data.PauseScreenMetadata
import com.clotube.desktop.data.WatchlistMediaType
import com.clotube.desktop.data.WatchlistStatus
import com.clotube.desktop.image.ArtworkProvenance
import com.clotube.desktop.image.DesktopCanonicalImageCache
import com.clotube.desktop.image.rememberCanonicalArtwork
import com.clotube.desktop.media.RenderVideo
import com.clotube.desktop.media.VideoEngineType
import com.clotube.desktop.media.VideoPlayer
import com.clotube.desktop.media.VideoPlayerEventListener
import com.clotube.desktop.media.VideoPlayerFactory
import com.clotube.desktop.media.LanShareServer
import com.clotube.desktop.media.LocalStreamServer
import com.clotube.desktop.media.SharedFanOutBuffer
import com.clotube.desktop.media.WatchPartyHostManager
import com.clotube.desktop.media.WatchPartyMediaMetadata
import com.clotube.desktop.media.WatchPartySyncController
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.ui.state.HeroSlotStateMachine
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.input.pointer.PointerEventPass
import java.awt.AWTEvent
import java.awt.Container
import java.awt.Cursor
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Point
import java.awt.Toolkit
import java.awt.Window
import java.awt.datatransfer.StringSelection
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private class MovieReuseRef(var player: VideoPlayer? = null)

private val SharedInvisibleCursor: Cursor by lazy {
    val transparentImg = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
    Toolkit.getDefaultToolkit().createCustomCursor(transparentImg, Point(0, 0), "invisibleCursor")
}

private val MovieProgressSaveScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

private fun applyPlayerWindowCursor(targetCursor: Cursor) {
    try {
        for (win in Window.getWindows()) {
            if (win.isDisplayable) {
                win.cursor = targetCursor
                if (win is Container) {
                    for (child in win.components) {
                        child.cursor = targetCursor
                        if (child is Container) {
                            for (grandChild in child.components) {
                                grandChild.cursor = targetCursor
                            }
                        }
                    }
                }
            }
        }
    } catch (_: Throwable) {}
}

data class DesktopMovieItem(
    val id: String,
    val title: String,
    val durationFormatted: String = "2h 19m",
    val durationMs: Long = 0L,
    val genres: String = "Action • Thriller",
    val thumbnailUrl: String? = null,
    val streamUrl: String = ""
)

enum class PlayerPopupType {
    NONE, SUBTITLES, AUDIO, SPEED
}

enum class SeekFeedbackDirection {
    REWIND, FORWARD
}

@Composable
fun DesktopMoviePlayerScreen(
    initialMovie: DesktopMovieItem,
    allMovies: List<DesktopMovieItem> = emptyList(),
    userEmail: String = "",
    viewerName: String = "",
    accountUsername: String = "",
    accessToken: String = "",
    initialSeekMs: Long = 0L,
    isFullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    reusedPlayer: VideoPlayer? = null,
    onEnterPip: ((DesktopMediaItem, VideoPlayer) -> Unit)? = null,
    onActivePlayerChanged: ((DesktopMediaItem, VideoPlayer?) -> Unit)? = null,
    isPlayerOwnedByPip: (VideoPlayer) -> Boolean = { false },
    fromContinueWatching: Boolean = false,
    initialDurationMs: Long = 0L,
    isGuestWatchParty: Boolean = false,
    guestStreamUrl: String = "",
    guestSyncUrl: String = "",
    guestSessionToken: String = "",
    reusedSyncController: WatchPartySyncController? = null,
    reusedWatchPartyMeta: WatchPartyMediaMetadata? = null,
    reusedWatchPartyBridge: WatchPartyCallbackBridge? = null,
    reusedFanOutBuffer: SharedFanOutBuffer? = null,
    reusedIsWatchPartyHost: Boolean = false,
    reusedHostShareUrl: String = "",
    reusedHostSyncUrl: String = "",
    reusedHostToken: String = "",
    reusedHostGuestCount: Int = 0,
    onWatchPartyStateForPip: ((WatchPartyPipSnapshot) -> Unit)? = null,
    onWatchPartyEndedByHost: ((reason: String) -> Unit)? = null,
    onBack: () -> Unit
) {
    val latestOnActivePlayerChanged by rememberUpdatedState(onActivePlayerChanged)
    val latestIsPlayerOwnedByPip by rememberUpdatedState(isPlayerOwnedByPip)
    val latestOnWatchPartyStateForPip by rememberUpdatedState(onWatchPartyStateForPip)
    val latestOnWatchPartyEndedByHost by rememberUpdatedState(onWatchPartyEndedByHost)
    var currentPlayingMovie by remember(initialMovie.id) { mutableStateOf(initialMovie) }
    val isGuestMode = isGuestWatchParty && guestStreamUrl.isNotBlank()
    val localAccountUsername = remember(accountUsername, userEmail) {
        val savedAuth = if (accountUsername.isBlank()) DesktopAuthManager.getSavedAuthState() else null
        WatchPartySyncController.sanitizeViewerName(
            accountUsername
                .ifBlank { savedAuth?.userName.orEmpty() }
                .ifBlank { userEmail.substringBefore('@') }
                .ifBlank { savedAuth?.userEmail?.substringBefore('@').orEmpty() }
        )
    }
    val localViewerName = remember(viewerName, localAccountUsername, DesktopAppSettings.state.watchPartyNickname, isGuestMode) {
        val nick = if (isGuestMode) {
            viewerName
        } else {
            DesktopAppSettings.state.watchPartyNickname.ifBlank { viewerName }
        }
        WatchPartySyncController.resolveDisplayName(nick, localAccountUsername)
    }
    val viewerNotificationState = rememberWatchPartyViewerNotificationState(currentPlayingMovie.id)
    val latestViewerNotificationState by rememberUpdatedState(viewerNotificationState)
    androidx.compose.runtime.DisposableEffect(viewerNotificationState) {
        val unregister = WatchPartyChatManager.addChatToastListener { sender, preview ->
            latestViewerNotificationState.enqueueChatMessage(sender, preview) {
                WatchPartyChatManager.openDrawer()
            }
        }
        onDispose { unregister() }
    }
    var guestMeta by remember(guestStreamUrl) {
        mutableStateOf(reusedWatchPartyMeta ?: WatchPartyMediaMetadata())
    }
    var isGuestEnrichingMeta by remember(guestStreamUrl) { mutableStateOf(false) }
    val currentMediaItem = remember(currentPlayingMovie) {
        DesktopMediaItem(
            id = currentPlayingMovie.id,
            title = currentPlayingMovie.title,
            durationMs = currentPlayingMovie.durationMs,
            genre = currentPlayingMovie.genres,
            thumbnailUrl = currentPlayingMovie.thumbnailUrl,
            streamUrl = currentPlayingMovie.streamUrl
        )
    }
    var maxObservedPositionMs by remember(currentPlayingMovie.id) { mutableLongStateOf(0L) }
    var lastKnownDurationMs by remember(currentPlayingMovie.id) { mutableLongStateOf(0L) }
    var nextSequenceMovie by remember(currentPlayingMovie.id) { mutableStateOf<DesktopMovieItem?>(null) }
    var nextSequenceLabel by remember(currentPlayingMovie.id) { mutableStateOf("") }
    var isNextSequenceDismissed by remember(currentPlayingMovie.id) { mutableStateOf(false) }
    var richDetails by remember(currentPlayingMovie.id, currentPlayingMovie.title) {
        mutableStateOf<MovieRichDetails?>(null)
    }
    var isFetchingRichDetails by remember(currentPlayingMovie.id, currentPlayingMovie.title) {
        mutableStateOf(true)
    }
    var pauseMetadata by remember(currentPlayingMovie.id, isGuestMode) {
        mutableStateOf(
            PauseScreenMetadata(
                title = if (isGuestMode) "Watch Party" else currentPlayingMovie.title,
                isSeries = false
            )
        )
    }

    LaunchedEffect(currentPlayingMovie.id, isGuestMode) {
        if (isGuestMode) return@LaunchedEffect
        pauseMetadata = DesktopOnlineMetadataResolver.resolvePauseMetadata(
            cacheKey = currentPlayingMovie.id,
            title = currentPlayingMovie.title,
            isSeries = false
        )
    }

    LaunchedEffect(currentPlayingMovie.id, currentPlayingMovie.title, isGuestMode) {
        if (isGuestMode) {
            isFetchingRichDetails = false
            return@LaunchedEffect
        }
        isFetchingRichDetails = true
        try {
            val resolved = DesktopOnlineMetadataResolver.resolveMovieRichDetails(currentPlayingMovie.title)
            richDetails = resolved
            if (resolved != null &&
                DesktopCanonicalImageCache.classifyProvenance(resolved.posterUrl) == ArtworkProvenance.OFFICIAL_CATALOG
            ) {
                DesktopCanonicalImageCache.registerOfficialArtworkUrl(
                    canonicalKey = DesktopCanonicalImageCache.moviePosterKey(currentPlayingMovie.id),
                    officialUrl = resolved.posterUrl,
                    linkedMediaId = currentPlayingMovie.id
                )
                HeroSlotStateMachine.enrichContinueWatchingInPlace(
                    mediaId = currentPlayingMovie.id,
                    officialArtworkUrl = resolved.posterUrl,
                    resolvedTitle = resolved.officialTitle.ifBlank { null }
                )
            }
        } catch (_: Exception) {
        } finally {
            isFetchingRichDetails = false
        }
    }

    // Keep Guest pause overlay synchronized with Host-provided metadata (never shows placeholder).
    LaunchedEffect(isGuestMode, guestMeta) {
        if (!isGuestMode) return@LaunchedEffect
        val realTitle = guestMeta.title.takeIf {
            it.isNotBlank() && !WatchPartyMediaMetadata.isPlaceholderWatchPartyTitle(it)
        } ?: "Watch Party"
        pauseMetadata = PauseScreenMetadata(
            title = realTitle,
            logoUrl = guestMeta.logoUrl.takeIf { it.isNotBlank() },
            year = guestMeta.releaseYear,
            rating = guestMeta.imdbRating.toDoubleOrNull() ?: 0.0,
            synopsis = guestMeta.plotSummary,
            isSeries = false
        )
    }

    // Safe Guest fallback enrichment for missing public fields only (never touches Drive or watch history).
    LaunchedEffect(isGuestMode, guestMeta.title, guestMeta.releaseYear) {
        if (!isGuestMode) return@LaunchedEffect
        val realTitle = guestMeta.title.takeIf {
            it.isNotBlank() && !WatchPartyMediaMetadata.isPlaceholderWatchPartyTitle(it)
        } ?: return@LaunchedEffect
        if (guestMeta.plotSummary.isNotBlank() && guestMeta.imdbRating.isNotBlank()) return@LaunchedEffect
        isGuestEnrichingMeta = true
        try {
            val resolved = DesktopOnlineMetadataResolver.resolveMovieRichDetails(realTitle, guestMeta.releaseYear)
            val fallbackUpdate = WatchPartyMediaMetadata(
                title = resolved.officialTitle,
                releaseYear = resolved.releaseYear,
                genre = resolved.genres,
                director = resolved.director,
                imdbRating = resolved.ratingValue,
                imdbVoteCount = resolved.ratingCount,
                plotSummary = resolved.plotSummary
            )
            guestMeta = guestMeta.mergeWith(fallbackUpdate)
        } catch (_: Exception) {
        } finally {
            isGuestEnrichingMeta = false
        }
    }

    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val historyRevision = DesktopWatchHistoryManager.historyRevision.intValue

    val seekStepMs = remember(DesktopAppSettings.state.seekStepSeconds) {
        DesktopAppSettings.state.seekStepSeconds * 1000L
    }

    val cinemaColor = DesktopAppSettings.state.cinemaColorEnhancement
    val shouldResume = DesktopAppSettings.state.resumePlayback
    val ambientEnabled = DesktopAppSettings.state.ambientModeEnabled

    var subtitleScalePercent by remember {
        mutableIntStateOf(DesktopAppSettings.state.subtitleScalePercent)
    }
    var showSubtitleScaleOsd by remember { mutableStateOf(false) }
    var subtitleScaleTrigger by remember { mutableIntStateOf(0) }

    fun movieRequiresDriveSync(movieId: String): Boolean {
        if (isGuestMode) return false
        if (!DesktopAppSettings.state.resumePlayback || userEmail.isBlank() || movieId.isBlank()) return false
        val isTargetInitialMovie = (movieId == initialMovie.id)
        return !DesktopWatchHistorySync.hasCompletedInitialSync ||
            (fromContinueWatching && isTargetInitialMovie) ||
            (isTargetInitialMovie && initialSeekMs >= 1000L) ||
            DesktopWatchHistoryManager.hasSavedWatchProgress(userEmail, movieId)
    }

    val isScreenExiting = remember { AtomicBoolean(false) }
    val movieReuseRef = remember(currentPlayingMovie.id) {
        val candidate = reusedPlayer?.takeIf {
            it.boundMediaId.isEmpty() || it.boundMediaId == currentPlayingMovie.id
        }
        MovieReuseRef(candidate)
    }
    val isReusingValidPlayer = movieReuseRef.player != null
    val needsDriveHistorySync = !isGuestMode && !isReusingValidPlayer && movieRequiresDriveSync(currentPlayingMovie.id)
    var isDriveTimestampLoaded by remember(currentPlayingMovie.id) {
        mutableStateOf(isGuestMode || isReusingValidPlayer || !needsDriveHistorySync)
    }
    var resolvedInitialSeekMs by remember(currentPlayingMovie.id) {
        mutableLongStateOf(if (isGuestMode) initialSeekMs.coerceAtLeast(0L) else 0L)
    }
    var resolvedInitialDurationMs by remember(currentPlayingMovie.id) {
        mutableLongStateOf(
            if (currentPlayingMovie.id == initialMovie.id && initialDurationMs > 0L) {
                initialDurationMs
            } else {
                currentPlayingMovie.durationMs.coerceAtLeast(0L)
            }
        )
    }

    var handedOffToPip by remember(currentPlayingMovie.id) { mutableStateOf(false) }

    LaunchedEffect(currentPlayingMovie.id, userEmail, isGuestMode) {
        if (isScreenExiting.get() || handedOffToPip) return@LaunchedEffect
        val targetMovieId = currentPlayingMovie.id
        if (isGuestMode) {
            resolvedInitialSeekMs = initialSeekMs.coerceAtLeast(0L)
            resolvedInitialDurationMs = if (targetMovieId == initialMovie.id && initialDurationMs > 0L) {
                initialDurationMs
            } else {
                currentPlayingMovie.durationMs.coerceAtLeast(0L)
            }
            isDriveTimestampLoaded = true
            return@LaunchedEffect
        }
        if (movieReuseRef.player != null) {
            isDriveTimestampLoaded = true
            return@LaunchedEffect
        }
        if (!movieRequiresDriveSync(targetMovieId)) {
            resolvedInitialSeekMs = 0L
            resolvedInitialDurationMs = if (targetMovieId == initialMovie.id && initialDurationMs > 0L) {
                initialDurationMs
            } else {
                currentPlayingMovie.durationMs.coerceAtLeast(0L)
            }
            isDriveTimestampLoaded = true
            return@LaunchedEffect
        }

        isDriveTimestampLoaded = false
        val wasAlreadySynced = DesktopWatchHistorySync.hasCompletedInitialSync
        val hadSavedProgressBefore = DesktopWatchHistoryManager.hasSavedWatchProgress(userEmail, targetMovieId)
        val isTargetInitialMovie = (targetMovieId == initialMovie.id)
        val (targetSeek, targetDur) = withContext(Dispatchers.IO) {
            val initialOk = DesktopWatchHistorySync.awaitOrTriggerInitialSync(
                email = userEmail,
                accessToken = accessToken,
                timeoutMs = 4500L
            )
            if (wasAlreadySynced &&
                (hadSavedProgressBefore || DesktopWatchHistoryManager.hasSavedWatchProgress(userEmail, targetMovieId)) &&
                accessToken.isNotBlank() &&
                DesktopWatchHistorySync.isInternetAvailable()
            ) {
                withTimeoutOrNull(4000L) {
                    DesktopWatchHistorySync.pullAndMerge(userEmail, accessToken)
                }
            }
            val syncedPos = DesktopWatchHistoryManager.getPlaybackPosition(userEmail, targetMovieId)
            val syncedDur = DesktopWatchHistoryManager.getPlaybackDuration(userEmail, targetMovieId)
            val isExplicitlyCompleted = DesktopWatchHistoryManager.isEpisodeWatched(userEmail, targetMovieId)
            val fallbackSeek = if (isTargetInitialMovie && initialSeekMs >= 1000L) initialSeekMs else 0L
            val finalPos = when {
                syncedPos >= 1000L -> syncedPos
                initialOk && DesktopWatchHistorySync.hasCompletedInitialSync -> {
                    if (!isExplicitlyCompleted) fallbackSeek else 0L
                }
                else -> fallbackSeek
            }
            val finalDur = when {
                syncedDur > 0L -> syncedDur
                isTargetInitialMovie && initialDurationMs > 0L -> initialDurationMs
                else -> currentPlayingMovie.durationMs.coerceAtLeast(0L)
            }
            finalPos to finalDur
        }

        if (!isScreenExiting.get() && !handedOffToPip && currentPlayingMovie.id == targetMovieId) {
            resolvedInitialSeekMs = targetSeek
            resolvedInitialDurationMs = targetDur
            isDriveTimestampLoaded = true
        }
    }

    val guestBaseStreamUrl = remember(guestStreamUrl) { guestStreamUrl.substringBefore('?') }
    var guestMediaEpoch by remember(guestStreamUrl) {
        mutableLongStateOf(
            if (isGuestMode && reusedSyncController != null) reusedSyncController.currentMediaEpoch() else 0L
        )
    }
    var guestMediaKind by remember(guestStreamUrl) {
        mutableStateOf(
            if (isGuestMode && reusedSyncController != null) reusedSyncController.currentMediaKind()
            else WatchPartySyncController.MEDIA_KIND_MOVIE
        )
    }
    var guestStreamRevision by remember(guestStreamUrl) { mutableIntStateOf(0) }
    var hasReceivedGuestJoinContext by remember(guestStreamUrl) {
        mutableStateOf(
            !isGuestMode || (reusedSyncController != null && reusedSyncController.isRunning())
        )
    }
    val activeStreamUrl = when {
        isGuestMode -> if (guestMediaKind == WatchPartySyncController.MEDIA_KIND_IDLE) {
            ""
        } else {
            WatchPartyHostManager.appendMediaEpochToStreamUrl(guestBaseStreamUrl, guestMediaEpoch)
        }
        currentPlayingMovie.streamUrl.isNotBlank() -> currentPlayingMovie.streamUrl
        accessToken.isNotBlank() -> ""
        else -> "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4"
    }

    var hasCompletedEntryTransition by remember { mutableStateOf(false) }
    var player by remember(currentPlayingMovie.id, activeStreamUrl, guestStreamRevision, cinemaColor) {
        mutableStateOf<VideoPlayer?>(if (guestMediaKind == WatchPartySyncController.MEDIA_KIND_IDLE) null else movieReuseRef.player)
    }

    // Watch Together session state:
    // - Host state lives globally inside WatchPartyHostManager (persists across movies, episodes, and navigation).
    // - Guest state stays local to this screen and hoisted into MoviePipSession across fullscreen/PiP.
    val uiScope = rememberCoroutineScope()
    val hostIsActive = !isGuestMode && WatchPartyHostManager.isActive
    val hostIsStarting = !isGuestMode && WatchPartyHostManager.isStarting
    val isWatchPartyHostActive = hostIsActive
    val isStartingWatchParty = hostIsStarting
    val availableLanInterfaces = WatchPartyHostManager.availableInterfaces.ifEmpty {
        remember { LanShareServer.listLanInterfaces() }
    }
    val selectedLanAddress = WatchPartyHostManager.selectedLanAddress
    var showSettingsMenu by remember(currentPlayingMovie.id) { mutableStateOf(false) }
    var settingsMenuPage by remember(currentPlayingMovie.id) { mutableStateOf(PlayerSettingsPage.ROOT) }
    var videoViewportSize by remember { mutableStateOf(IntSize.Zero) }
    val watchPartyShareUrl = if (hostIsActive) WatchPartyHostManager.shareUrl else ""
    val watchPartySyncUrl = if (hostIsActive) WatchPartyHostManager.syncUrl else ""
    val watchPartyToken = if (hostIsActive) WatchPartyHostManager.sessionToken else ""
    var guestSidePeerCount by remember(guestStreamUrl) { mutableIntStateOf(0) }
    val watchPartyGuestCount = if (hostIsActive) WatchPartyHostManager.guestCount else guestSidePeerCount
    var guestWatchPartyStatusText by remember(guestStreamUrl) {
        mutableStateOf(
            if (isGuestMode && reusedSyncController != null) {
                if (reusedSyncController.isRunning()) "Connected to Host" else "Sync offline"
            } else {
                ""
            }
        )
    }
    val watchPartyStatusText = if (hostIsActive) WatchPartyHostManager.statusText else guestWatchPartyStatusText
    val watchPartyErrorText = if (!isGuestMode) WatchPartyHostManager.errorText else ""
    val ownedFanOutBuffer = if (hostIsActive) WatchPartyHostManager.fanOutBuffer else null
    var guestSyncController by remember(guestStreamUrl) {
        mutableStateOf<WatchPartySyncController?>(if (isGuestMode) reusedSyncController else null)
    }
    var guestCallbackBridge by remember(guestStreamUrl) {
        mutableStateOf<WatchPartyCallbackBridge?>(if (isGuestMode) reusedWatchPartyBridge else null)
    }
    val watchPartySyncController: WatchPartySyncController? = if (isGuestMode) {
        guestSyncController
    } else {
        WatchPartyHostManager.controller
    }
    val watchPartyCallbackBridge: WatchPartyCallbackBridge? = if (isGuestMode) {
        guestCallbackBridge
    } else {
        WatchPartyHostManager.callbackBridge
    }
    var lastRemoteControlAtMs by remember(currentPlayingMovie.id) { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    val latestPlayerForSync by rememberUpdatedState(player)
    val latestIsScrubbing by rememberUpdatedState(isScrubbing)
    val latestWatchPartySyncController by rememberUpdatedState(watchPartySyncController)
    val latestRichDetailsForHost by rememberUpdatedState(richDetails)
    val latestPauseMetadataForHost by rememberUpdatedState(pauseMetadata)
    val latestMovieForHost by rememberUpdatedState(currentPlayingMovie)

    fun buildHostSharedMetadata(durationOverrideMs: Long = 0L): WatchPartyMediaMetadata {
        val movie = latestMovieForHost
        val rich = latestRichDetailsForHost
        val pause = latestPauseMetadataForHost
        val liveDur = latestPlayerForSync?.totalDurationMs ?: 0L
        val dur = when {
            durationOverrideMs > 0L -> durationOverrideMs
            liveDur > 0L -> liveDur
            resolvedInitialDurationMs > 0L -> resolvedInitialDurationMs
            movie.durationMs > 0L -> movie.durationMs
            else -> 0L
        }
        return WatchPartyMediaMetadata(
            title = rich?.officialTitle?.ifBlank { movie.title } ?: movie.title,
            durationMs = dur,
            releaseYear = rich?.releaseYear?.ifBlank { pause.year }.orEmpty(),
            genre = rich?.genres?.ifBlank { movie.genres } ?: movie.genres,
            director = rich?.director.orEmpty(),
            imdbRating = rich?.ratingValue.orEmpty(),
            imdbVoteCount = rich?.ratingCount.orEmpty(),
            plotSummary = rich?.plotSummary?.ifBlank { pause.synopsis }.orEmpty(),
            logoUrl = pause.logoUrl.orEmpty()
        ).sanitized()
    }

    // Explicit Stop Sharing (invoked ONLY from the user's "Stop Sharing" button).
    val stopMovieWatchParty: (Boolean) -> Unit = { keepPopupOpen ->
        if (isGuestMode) {
            val controller = guestSyncController
            val p = latestPlayerForSync
            guestSyncController = null
            guestCallbackBridge = null
            guestWatchPartyStatusText = ""
            viewerNotificationState.clear()
            latestOnWatchPartyStateForPip?.invoke(WatchPartyPipSnapshot())
            try { p?.applyTemporarySyncRate(p.playbackSpeed) } catch (_: Throwable) {}
            WatchPartyChatManager.detachWatchPartySync(controller)
            try { controller?.stop(broadcastEnd = false) } catch (_: Exception) {}
        } else {
            val p = latestPlayerForSync
            if (!keepPopupOpen) showSettingsMenu = false
            viewerNotificationState.clear()
            try { p?.applyTemporarySyncRate(p.playbackSpeed) } catch (_: Throwable) {}
            WatchPartyHostManager.stopHostSession("host_closed")
            latestOnWatchPartyStateForPip?.invoke(WatchPartyPipSnapshot())
        }
    }

    fun buildCurrentWatchPartyPipSnapshot(): WatchPartyPipSnapshot {
        val meta = if (isGuestMode) {
            guestMeta.takeIf { it.hasAnyField() }
        } else if (WatchPartyHostManager.isActive) {
            buildHostSharedMetadata()
        } else {
            null
        }
        return WatchPartyPipSnapshot(
            controller = watchPartySyncController,
            metadata = meta,
            isHost = !isGuestMode && WatchPartyHostManager.isActive,
            hostShareUrl = if (!isGuestMode && WatchPartyHostManager.isActive) WatchPartyHostManager.shareUrl else "",
            hostSyncUrl = if (!isGuestMode && WatchPartyHostManager.isActive) WatchPartyHostManager.syncUrl else "",
            hostToken = if (!isGuestMode && WatchPartyHostManager.isActive) WatchPartyHostManager.sessionToken else "",
            hostGuestCount = if (!isGuestMode && WatchPartyHostManager.isActive) WatchPartyHostManager.guestCount else 0,
            fanOutBuffer = if (!isGuestMode && WatchPartyHostManager.isActive) WatchPartyHostManager.fanOutBuffer else null,
            callbackBridge = watchPartyCallbackBridge
        )
    }

    val buildScreenSnapshotProvider: () -> WatchPartySyncController.PlaybackSnapshot = {
        val p = latestPlayerForSync
        val rawPlaying = p?.intendedPlayingState ?: (p?.isPlaying == true)
        WatchPartySyncController.PlaybackSnapshot(
            posMs = (p?.currentTimeMs ?: resolvedInitialSeekMs).coerceAtLeast(0L),
            isPlaying = latestWatchPartySyncController?.currentCanonicalIsPlaying(rawPlaying) ?: rawPlaying,
            isBuffering = p?.isBuffering == true,
            isScrubbing = latestIsScrubbing,
            isFrameReady = p?.isTargetFrameReady == true,
            baseRate = p?.playbackSpeed ?: DesktopAppSettings.state.defaultSpeed,
            durationMs = (p?.totalDurationMs ?: resolvedInitialDurationMs).coerceAtLeast(0L),
            lastTrackSwitchEpochMs = p?.lastTrackSwitchEpochMs ?: 0L
        )
    }

    val createMovieSyncListener: (WatchPartySyncController?) -> WatchPartySyncController.Listener = { _ ->
        object : WatchPartySyncController.Listener {
            override fun onJoinState(posMs: Long, isPlaying: Boolean, seq: Long) {
                uiScope.launch(Dispatchers.Main) {
                    if (guestMediaKind == WatchPartySyncController.MEDIA_KIND_IDLE) return@launch
                    val p = latestPlayerForSync ?: return@launch
                    lastRemoteControlAtMs = System.currentTimeMillis()
                    if (posMs >= 1000L && abs(p.currentTimeMs - posMs) > 1500L) {
                        resolvedInitialSeekMs = posMs
                        p.seekToTime(posMs)
                    }
                    if (isPlaying) p.play() else p.pause()
                }
            }

            override fun onJoinMediaContext(mediaEpoch: Long, mediaKind: String, metadata: WatchPartyMediaMetadata?) {
                uiScope.launch(Dispatchers.Main) {
                    if (!isGuestMode) return@launch
                    val safeKind = WatchPartySyncController.sanitizeMediaKind(mediaKind)
                    guestMediaEpoch = if (mediaEpoch > 0L) mediaEpoch else 1L
                    guestMediaKind = safeKind
                    if (safeKind == WatchPartySyncController.MEDIA_KIND_IDLE) {
                        val old = latestPlayerForSync
                        player = null
                        guestMeta = WatchPartyMediaMetadata()
                        resolvedInitialSeekMs = 0L
                        resolvedInitialDurationMs = 0L
                        guestWatchPartyStatusText = "Waiting for Host"
                        if (old != null) {
                            Thread({
                                try {
                                    old.setMuted(true)
                                    old.pause()
                                    old.stop()
                                    old.release()
                                } catch (_: Throwable) {}
                            }, "Clotube-GuestIdle-Release").apply { isDaemon = true; start() }
                        }
                    } else {
                        if (metadata != null) {
                            guestMeta = metadata.sanitized()
                            if (metadata.durationMs > 0L) resolvedInitialDurationMs = metadata.durationMs
                        }
                        guestWatchPartyStatusText = "Connected to Host"
                    }
                    hasReceivedGuestJoinContext = true
                    latestOnWatchPartyStateForPip?.invoke(buildCurrentWatchPartyPipSnapshot())
                }
            }

            override fun onMediaSwitch(
                mediaEpoch: Long,
                mediaKind: String,
                metadata: WatchPartyMediaMetadata,
                posMs: Long,
                isPlaying: Boolean,
                seq: Long
            ) {
                uiScope.launch(Dispatchers.Main) {
                    if (!isGuestMode) return@launch
                    val safeKind = WatchPartySyncController.sanitizeMediaKind(mediaKind)
                    val oldPlayer = latestPlayerForSync
                    player = null
                    movieReuseRef.player = null
                    if (oldPlayer != null) {
                        Thread({
                            try {
                                oldPlayer.setMuted(true)
                                oldPlayer.pause()
                                oldPlayer.stop()
                                oldPlayer.release()
                            } catch (_: Throwable) {}
                        }, "Clotube-GuestSwitch-Release").apply { isDaemon = true; start() }
                    }
                    guestMediaEpoch = if (mediaEpoch > 0L) mediaEpoch else (guestMediaEpoch + 1L)
                    guestMediaKind = safeKind
                    if (safeKind == WatchPartySyncController.MEDIA_KIND_IDLE) {
                        guestMeta = WatchPartyMediaMetadata()
                        resolvedInitialSeekMs = 0L
                        resolvedInitialDurationMs = 0L
                        guestWatchPartyStatusText = "Waiting for Host"
                    } else {
                        guestMeta = metadata.sanitized()
                        resolvedInitialSeekMs = posMs.coerceAtLeast(0L)
                        resolvedInitialDurationMs = metadata.durationMs.coerceAtLeast(0L)
                        guestWatchPartyStatusText = "Connected to Host"
                        guestStreamRevision++
                    }
                    hasReceivedGuestJoinContext = true
                    latestOnWatchPartyStateForPip?.invoke(buildCurrentWatchPartyPipSnapshot())
                }
            }

            override fun onRemotePlay(posMs: Long, seq: Long, origin: String) {
                uiScope.launch(Dispatchers.Main) {
                    val p = latestPlayerForSync ?: return@launch
                    lastRemoteControlAtMs = System.currentTimeMillis()
                    if (posMs > 0L && abs(p.currentTimeMs - posMs) > 1500L) {
                        p.seekToTime(posMs)
                    }
                    p.play()
                }
            }

            override fun onRemotePause(posMs: Long, seq: Long, origin: String) {
                uiScope.launch(Dispatchers.Main) {
                    val p = latestPlayerForSync ?: return@launch
                    lastRemoteControlAtMs = System.currentTimeMillis()
                    p.pause()
                    if (posMs > 0L && abs(p.currentTimeMs - posMs) > 1500L) {
                        p.seekToTime(posMs)
                    }
                }
            }

            override fun onRemoteSeek(posMs: Long, seq: Long, origin: String) {
                uiScope.launch(Dispatchers.Main) {
                    val p = latestPlayerForSync ?: return@launch
                    lastRemoteControlAtMs = System.currentTimeMillis()
                    val safePos = posMs.coerceAtLeast(0L)
                    resolvedInitialSeekMs = safePos
                    p.seekToTime(safePos)
                }
            }

            override fun onAdjustPlaybackRate(rate: Float) {
                uiScope.launch(Dispatchers.Main) {
                    latestPlayerForSync?.applyTemporarySyncRate(rate)
                }
            }

            override fun onDriftCorrection(targetPosMs: Long, hostIsPlaying: Boolean, driftMs: Long) {
                uiScope.launch(Dispatchers.Main) {
                    val p = latestPlayerForSync ?: return@launch
                    lastRemoteControlAtMs = System.currentTimeMillis()
                    p.applyTemporarySyncRate(p.playbackSpeed)
                    p.seekToTime(targetPosMs.coerceAtLeast(0L))
                    if (hostIsPlaying) p.play() else p.pause()
                }
            }

            override fun onPeerCountChanged(connectedGuests: Int) {
                uiScope.launch(Dispatchers.Main) {
                    if (isGuestMode) {
                        guestSidePeerCount = connectedGuests
                    }
                }
            }

            override fun onViewerJoined(viewerName: String, peerId: String) {
                if (!isGuestMode) return
                uiScope.launch(Dispatchers.Main) {
                    viewerNotificationState.enqueue(viewerName = viewerName, isJoin = true)
                }
            }

            override fun onViewerLeft(viewerName: String, peerId: String) {
                if (!isGuestMode) return
                uiScope.launch(Dispatchers.Main) {
                    viewerNotificationState.enqueue(viewerName = viewerName, isJoin = false)
                }
            }

            override fun onViewerAction(viewerName: String, action: String, posMs: Long, peerId: String) {
                if (!isGuestMode) return
                uiScope.launch(Dispatchers.Main) {
                    viewerNotificationState.enqueueAction(viewerName = viewerName, action = action, posMs = posMs)
                }
            }

            override fun onDisconnected(reason: String) {
                uiScope.launch(Dispatchers.Main) {
                    if (isGuestMode) {
                        val p = latestPlayerForSync
                        try { p?.applyTemporarySyncRate(p.playbackSpeed) } catch (_: Throwable) {}
                        guestWatchPartyStatusText = reason
                    }
                }
            }
        }
    }

    val startMovieWatchParty: (String?) -> Unit = { bindOverride ->
        if (!isGuestMode && !WatchPartyHostManager.isActive && !WatchPartyHostManager.isStarting) {
            val started = WatchPartyHostManager.startHostSession(
                mediaId = currentPlayingMovie.id,
                mediaKind = WatchPartySyncController.MEDIA_KIND_MOVIE,
                initialMetadata = buildHostSharedMetadata(),
                accessToken = accessToken,
                hostViewerName = localViewerName,
                bindOverride = bindOverride,
                hostAccountUsername = localAccountUsername
            )
            if (started) {
                WatchPartyHostManager.bindPlayerBridge(
                    listener = createMovieSyncListener(null),
                    stateProvider = buildScreenSnapshotProvider,
                    onRestorePlaybackRate = {
                        val p = latestPlayerForSync
                        try { p?.applyTemporarySyncRate(p.playbackSpeed) } catch (_: Throwable) {}
                    }
                )
                latestOnWatchPartyStateForPip?.invoke(buildCurrentWatchPartyPipSnapshot())
                if (DesktopAppSettings.state.chatAutoOpenOnJoin && WatchPartyChatManager.isActiveOrHosting) {
                    WatchPartyChatManager.openDrawer()
                }
            }
            settingsMenuPage = PlayerSettingsPage.WATCH_PARTY
            showSettingsMenu = true
        }
    }

    val handleSelectLanInterface: (String?) -> Unit = { chosenAddress ->
        WatchPartyHostManager.changeLanInterface(
            chosenAddress = chosenAddress,
            accessToken = accessToken,
            hostViewerName = localViewerName,
            hostAccountUsername = localAccountUsername
        )
        if (WatchPartyHostManager.isActive) {
            WatchPartyHostManager.bindPlayerBridge(
                listener = createMovieSyncListener(null),
                stateProvider = buildScreenSnapshotProvider,
                onRestorePlaybackRate = {
                    val p = latestPlayerForSync
                    try { p?.applyTemporarySyncRate(p.playbackSpeed) } catch (_: Throwable) {}
                }
            )
            latestOnWatchPartyStateForPip?.invoke(buildCurrentWatchPartyPipSnapshot())
        }
    }

    // Automatically switch the active persistent Host Watch Party to this movie when opened or changed.
    LaunchedEffect(isGuestMode, currentPlayingMovie.id, WatchPartyHostManager.isActive, accessToken) {
        if (!isGuestMode && WatchPartyHostManager.isActive) {
            WatchPartyHostManager.switchMediaIfActive(
                mediaId = currentPlayingMovie.id,
                mediaKind = WatchPartySyncController.MEDIA_KIND_MOVIE,
                metadata = buildHostSharedMetadata(),
                accessToken = accessToken,
                posMs = 0L,
                isPlaying = false
            )
        }
    }

    // Bind live Host player callbacks & viewer notifications while this movie screen is mounted.
    DisposableEffect(isGuestMode, WatchPartyHostManager.isActive, WatchPartyHostManager.controller, currentPlayingMovie.id) {
        if (isGuestMode || !WatchPartyHostManager.isActive) return@DisposableEffect onDispose {}
        val bridgeToken = WatchPartyHostManager.bindPlayerBridge(
            listener = createMovieSyncListener(null),
            stateProvider = buildScreenSnapshotProvider,
            onRestorePlaybackRate = {
                val p = latestPlayerForSync
                try { p?.applyTemporarySyncRate(p.playbackSpeed) } catch (_: Throwable) {}
            }
        )
        val removeViewerListener = WatchPartyHostManager.addViewerEventListener { name, _, isJoin ->
            uiScope.launch(Dispatchers.Main) {
                viewerNotificationState.enqueue(viewerName = name, isJoin = isJoin)
            }
        }
        val removeActionListener = WatchPartyHostManager.addViewerActionListener { name, action, posMs, _ ->
            uiScope.launch(Dispatchers.Main) {
                viewerNotificationState.enqueueAction(viewerName = name, action = action, posMs = posMs)
            }
        }
        onDispose {
            removeViewerListener()
            removeActionListener()
            WatchPartyHostManager.unbindPlayerBridge(bridgeToken)
        }
    }

    val bindScreenCallbacksToBridge: (WatchPartyCallbackBridge) -> Unit = { bridge ->
        bridge.listener = createMovieSyncListener(null)
        bridge.stateProvider = buildScreenSnapshotProvider
        bridge.onMetadataUpdated = { incoming ->
            uiScope.launch(Dispatchers.Main) {
                guestMeta = incoming.sanitized()
                if (incoming.durationMs > 0L) {
                    resolvedInitialDurationMs = incoming.durationMs
                }
            }
        }
        bridge.onHostClosedSession = { reason ->
            uiScope.launch(Dispatchers.Main) {
                val p = latestPlayerForSync
                try {
                    p?.setMuted(true)
                    p?.pause()
                    p?.stop()
                } catch (_: Throwable) {}
                guestWatchPartyStatusText = "Host ended session"
                latestOnWatchPartyEndedByHost?.invoke(reason)
            }
        }
    }

    // Re-bind live UI callbacks onto any reused Guest WatchPartyCallbackBridge (PiP expand).
    LaunchedEffect(isGuestMode, guestCallbackBridge, guestSyncController, currentPlayingMovie.id) {
        if (!isGuestMode) return@LaunchedEffect
        val bridge = guestCallbackBridge ?: return@LaunchedEffect
        bindScreenCallbacksToBridge(bridge)
    }

    // Keep Home's activeMoviePlayerHolder Watch Party snapshot continuously fresh for sidebar/search auto-PiP.
    LaunchedEffect(
        isGuestMode,
        WatchPartyHostManager.isActive,
        WatchPartyHostManager.controller,
        WatchPartyHostManager.shareUrl,
        WatchPartyHostManager.syncUrl,
        WatchPartyHostManager.sessionToken,
        WatchPartyHostManager.guestCount,
        WatchPartyHostManager.fanOutBuffer,
        guestSyncController,
        guestCallbackBridge,
        guestMeta,
        richDetails,
        pauseMetadata.logoUrl,
        player
    ) {
        if (latestWatchPartySyncController != null || isWatchPartyHostActive || isGuestMode) {
            latestOnWatchPartyStateForPip?.invoke(buildCurrentWatchPartyPipSnapshot())
        }
    }

    // Guest Watch Party sync connection lifecycle (reuses live controller/bridge seamlessly on PiP expand).
    LaunchedEffect(isGuestMode, guestSyncUrl, guestSessionToken, currentPlayingMovie.id) {
        if (!isGuestMode || guestSyncUrl.isBlank() || guestSessionToken.isBlank()) return@LaunchedEffect
        val existingController = reusedSyncController
        val existingBridge = reusedWatchPartyBridge
        if (existingController != null && existingBridge != null) {
            bindScreenCallbacksToBridge(existingBridge)
            existingBridge.openChatListener = WatchPartyChatManager.syncOpenChatListener
            WatchPartyChatManager.attachWatchPartySync(existingController)
            guestCallbackBridge = existingBridge
            guestSyncController = existingController
            guestMediaEpoch = existingController.currentMediaEpoch()
            guestMediaKind = existingController.currentMediaKind()
            hasReceivedGuestJoinContext = true
            guestWatchPartyStatusText = if (existingController.isRunning()) "Connected to Host" else "Sync offline"
            latestOnWatchPartyStateForPip?.invoke(buildCurrentWatchPartyPipSnapshot())
            return@LaunchedEffect
        }
        val parsed = parseWatchPartyWsEndpoint(guestSyncUrl) ?: run {
            guestWatchPartyStatusText = "Invalid sync URL."
            hasReceivedGuestJoinContext = true
            return@LaunchedEffect
        }
        val bridge = WatchPartyCallbackBridge()
        bindScreenCallbacksToBridge(bridge)
        bridge.openChatListener = WatchPartyChatManager.syncOpenChatListener
        val controller = WatchPartySyncController(
            listener = bridge,
            stateProvider = { bridge.stateProvider?.invoke() ?: buildScreenSnapshotProvider() },
            onMetadataUpdated = { incoming ->
                bridge.onPipMetadataUpdated?.invoke(incoming)
                bridge.onMetadataUpdated?.invoke(incoming)
            },
            onHostClosedSession = { reason ->
                bridge.onHostClosedSession?.invoke(reason)
            }
        )
        guestCallbackBridge = bridge
        guestSyncController = controller
        WatchPartyChatManager.attachWatchPartySync(controller)
        latestOnWatchPartyStateForPip?.invoke(buildCurrentWatchPartyPipSnapshot())
        val connected = withContext(Dispatchers.IO) {
            controller.connectGuest(
                hostAddress = parsed.first,
                port = parsed.second,
                sessionToken = guestSessionToken,
                syncPath = parsed.third,
                viewerName = localViewerName,
                accountUsername = localAccountUsername
            )
        }
        if (isActive) {
            if (!connected) {
                guestWatchPartyStatusText = "Sync offline"
                hasReceivedGuestJoinContext = true
            } else {
                WatchPartyChatManager.onWatchPartySyncConnected(controller)
                if (DesktopAppSettings.state.chatAutoOpenOnJoin && WatchPartyChatManager.isActiveOrHosting) {
                    WatchPartyChatManager.openDrawer()
                }
                if (!hasReceivedGuestJoinContext) {
                    guestWatchPartyStatusText = "Connected to Host"
                    // Wait briefly for JOIN_STATE media context; fall back safely if an older host omits it.
                    delay(1200L)
                    if (!hasReceivedGuestJoinContext) hasReceivedGuestJoinContext = true
                }
            }
            latestOnWatchPartyStateForPip?.invoke(buildCurrentWatchPartyPipSnapshot())
        } else if (!handedOffToPip) {
            WatchPartyChatManager.detachWatchPartySync(controller)
            controller.stop()
        }
    }

    LaunchedEffect(
        currentPlayingMovie.id,
        activeStreamUrl,
        guestStreamRevision,
        guestMediaKind,
        hasReceivedGuestJoinContext,
        isDriveTimestampLoaded,
        cinemaColor,
        isGuestMode
    ) {
        if (isScreenExiting.get() || handedOffToPip) return@LaunchedEffect
        if (isGuestMode) {
            if (!hasReceivedGuestJoinContext) return@LaunchedEffect
            if (guestMediaKind == WatchPartySyncController.MEDIA_KIND_IDLE) return@LaunchedEffect
        }
        val reuseCandidate = movieReuseRef.player
        if (reuseCandidate != null && (reuseCandidate.boundMediaId.isEmpty() || reuseCandidate.boundMediaId == currentPlayingMovie.id)) {
            player = reuseCandidate
            movieReuseRef.player = null
            isDriveTimestampLoaded = true
            hasCompletedEntryTransition = true
            return@LaunchedEffect
        }
        if (!isDriveTimestampLoaded) return@LaunchedEffect
        if (!isGuestMode && activeStreamUrl.isBlank() && accessToken.isBlank()) return@LaunchedEffect
        if (player != null) return@LaunchedEffect
        delay(if (!hasCompletedEntryTransition) 280L else 50L)
        if (!isActive || isScreenExiting.get() || handedOffToPip || player != null) return@LaunchedEffect
        if (isGuestMode && guestMediaKind == WatchPartySyncController.MEDIA_KIND_IDLE) return@LaunchedEffect
        hasCompletedEntryTransition = true
        val resolvedStreamUrl = when {
            isGuestMode -> activeStreamUrl
            activeStreamUrl.isNotBlank() -> activeStreamUrl
            else -> {
                val p = withContext(Dispatchers.IO) { LocalStreamServer.start() }
                if (!isActive || isScreenExiting.get() || handedOffToPip) return@LaunchedEffect
                if (p > 0) "http://127.0.0.1:$p/stream?id=${currentPlayingMovie.id}&token=$accessToken" else ""
            }
        }
        if (resolvedStreamUrl.isBlank()) return@LaunchedEffect
        val created = VideoPlayerFactory.create(
            mediaUrl = resolvedStreamUrl,
            initialSeekMs = resolvedInitialSeekMs,
            boundMediaId = currentPlayingMovie.id
        )
        // Guard against exit/PiP occurring while blocking native player initialization was in flight.
        if (!isActive || isScreenExiting.get() || handedOffToPip || player != null ||
            (isGuestMode && guestMediaKind == WatchPartySyncController.MEDIA_KIND_IDLE)
        ) {
            created.release()
            return@LaunchedEffect
        }
        player = created
    }

    val activePlayer = player

    LaunchedEffect(activePlayer, currentPlayingMovie.id) {
        val p = activePlayer ?: return@LaunchedEffect
        if (p.boundMediaId.isEmpty() || p.boundMediaId == currentPlayingMovie.id) {
            latestOnActivePlayerChanged?.invoke(currentMediaItem, p)
        }
    }

    var resyncConfirmTrigger by remember(currentPlayingMovie.id) { mutableIntStateOf(0) }
    var showResyncCheck by remember(currentPlayingMovie.id) { mutableStateOf(false) }

    LaunchedEffect(resyncConfirmTrigger) {
        if (resyncConfirmTrigger > 0) {
            showResyncCheck = true
            delay(1350L)
            showResyncCheck = false
        }
    }

    LaunchedEffect(activePlayer, watchPartySyncController) {
        activePlayer?.onLocalTrackSwitchStart = {
            watchPartySyncController?.suppressDriftCorrectionFor(WatchPartySyncController.DEFAULT_TRACK_SWITCH_SUPPRESS_MS)
        }
    }

    LaunchedEffect(isGuestMode, activePlayer?.isTargetFrameReady, watchPartySyncController) {
        if (isGuestMode && activePlayer?.isTargetFrameReady == true) {
            watchPartySyncController?.notifyFirstFrameRendered()
        }
    }
    val isVideoFrameReady = isDriveTimestampLoaded &&
        activePlayer != null &&
        activePlayer.isTargetFrameReady &&
        (activePlayer.boundMediaId.isEmpty() || activePlayer.boundMediaId == currentPlayingMovie.id)

    // Controls & scrubber appear immediately once Google Drive timestamp details are fetched
    val areVideoControlsReady = isDriveTimestampLoaded

    // Watch-history recording remains strictly locked until the actual video frame at the target timestamp is playing
    val canRecordPlaybackProgress = !isGuestMode && isVideoFrameReady

    val shouldShowInitialOverlay = !isVideoFrameReady
    val movieInitialOverlayState = remember(currentPlayingMovie.id) {
        MutableTransitionState(shouldShowInitialOverlay)
    }
    movieInitialOverlayState.targetState = shouldShowInitialOverlay
    val isMovieInitialOverlayActive = movieInitialOverlayState.currentState || movieInitialOverlayState.targetState

    val currentMovieLoadingLabel = when {
        isGuestMode && guestMediaKind == WatchPartySyncController.MEDIA_KIND_IDLE -> "Host is choosing the next title..."
        isGuestMode -> "Connecting to Watch Party stream..."
        !isDriveTimestampLoaded -> "Syncing watch history..."
        else -> "Loading video..."
    }
    var displayedMovieLoadingLabel by remember(currentPlayingMovie.id) { mutableStateOf(currentMovieLoadingLabel) }
    if (shouldShowInitialOverlay) {
        displayedMovieLoadingLabel = currentMovieLoadingLabel
    }

    val effectiveCurrentTimeMs: () -> Long = {
        val p = activePlayer
        if (p != null && p.isTargetFrameReady) {
            p.currentTimeMs
        } else {
            resolvedInitialSeekMs
        }
    }

    val effectiveTotalDurationMs: () -> Long = {
        val p = activePlayer
        when {
            p != null && p.totalDurationMs > 0L -> p.totalDurationMs
            resolvedInitialDurationMs > 0L -> resolvedInitialDurationMs
            currentPlayingMovie.durationMs > 0L -> currentPlayingMovie.durationMs
            else -> 0L
        }
    }

    LaunchedEffect(effectiveTotalDurationMs()) {
        val curDur = effectiveTotalDurationMs()
        if (curDur > 0L && lastKnownDurationMs <= 0L) {
            lastKnownDurationMs = curDur
        }
    }

    LaunchedEffect(WatchPartyHostManager.isActive, richDetails, pauseMetadata.logoUrl, currentPlayingMovie.id, effectiveTotalDurationMs()) {
        if (!isGuestMode && WatchPartyHostManager.isActive) {
            WatchPartyHostManager.updateSharedMetadata(buildHostSharedMetadata(effectiveTotalDurationMs()))
        }
    }

    LaunchedEffect(DesktopAppSettings.state.subtitleScalePercent) {
        val newScale = DesktopAppSettings.state.subtitleScalePercent
        subtitleScalePercent = newScale
        activePlayer?.applySubtitleScale(newScale)
    }

    LaunchedEffect(subtitleScaleTrigger) {
        if (subtitleScaleTrigger > 0) {
            showSubtitleScaleOsd = true
            delay(1000L)
            showSubtitleScaleOsd = false
        }
    }

    // Periodic Progress Recording (every 5 seconds during playback, and on pause)
    val saveMovieProgress = {
        if (!isGuestMode) {
            val p = activePlayer
            if (canRecordPlaybackProgress && p != null) {
                val curMs = if (p.currentTimeMs > 0L) p.currentTimeMs else maxObservedPositionMs
                val durMs = if (p.totalDurationMs > 0L) p.totalDurationMs else lastKnownDurationMs
                if (curMs > 1000L && userEmail.isNotBlank()) {
                    try {
                        DesktopWatchHistoryManager.recordPlaybackProgress(
                            email = userEmail,
                            fileId = currentPlayingMovie.id,
                            title = currentPlayingMovie.title,
                            positionMs = curMs,
                            durationMs = durMs,
                            isSeries = false,
                            accessToken = accessToken
                        )
                        DesktopWatchHistorySync.pushHistoryAsync(force = !p.isPlaying)
                    } catch (t: Throwable) {
                        System.err.println("[MoviePlayer] Failed to save watch progress: ${t.message}")
                    }
                }
            }
        }
    }

    val triggerNextSequenceLookup: (String, String) -> Unit = { movieId, movieTitle ->
        if (!isGuestMode && userEmail.isNotBlank() && !isNextSequenceDismissed && nextSequenceMovie == null) {
            MovieProgressSaveScope.launch(Dispatchers.IO) {
                val driveMediaList = allMovies.map {
                    DesktopMediaItem(
                        id = it.id,
                        title = it.title,
                        thumbnailUrl = it.thumbnailUrl,
                        durationMs = it.durationMs
                    )
                }
                val nextStep = DesktopSequenceManager.findNextInAnySequence(
                    email = userEmail,
                    completedTitle = movieTitle,
                    completedDriveId = movieId,
                    driveMovies = driveMediaList,
                    driveSeries = emptyList()
                )
                val matchedId = nextStep?.matchedDriveMedia?.id
                val matchedMovie = if (matchedId != null) allMovies.firstOrNull { it.id == matchedId } else null
                if (nextStep != null && matchedMovie != null) {
                    withContext(Dispatchers.Main) {
                        if (currentPlayingMovie.id == movieId && !isNextSequenceDismissed && nextSequenceMovie == null) {
                            nextSequenceLabel = "Up Next in Sequence: #${nextStep.item.orderIndex} ${nextStep.item.title}"
                            nextSequenceMovie = matchedMovie
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(activePlayer?.isPlaying, canRecordPlaybackProgress, currentPlayingMovie.id, userEmail) {
        val p = activePlayer ?: return@LaunchedEffect
        if (!canRecordPlaybackProgress) return@LaunchedEffect
        if (p.isPlaying && userEmail.isNotBlank()) {
            while (isActive) {
                if (p.currentTimeMs > 0L) {
                    maxObservedPositionMs = maxOf(maxObservedPositionMs, p.currentTimeMs)
                }
                if (p.totalDurationMs > 0L) {
                    lastKnownDurationMs = p.totalDurationMs
                }
                val curDur = p.totalDurationMs.takeIf { it > 0L } ?: lastKnownDurationMs
                if (curDur > 0L && p.currentTimeMs >= (curDur * 0.90).toLong()) {
                    triggerNextSequenceLookup(currentPlayingMovie.id, currentPlayingMovie.title)
                }
                delay(5000L)
                saveMovieProgress()
            }
        } else if (!p.isPlaying && userEmail.isNotBlank()) {
            if (p.currentTimeMs > 0L) {
                maxObservedPositionMs = maxOf(maxObservedPositionMs, p.currentTimeMs)
            }
            if (p.totalDurationMs > 0L) {
                lastKnownDurationMs = p.totalDurationMs
            }
            saveMovieProgress()
        }
    }

    val latestCanRecordPlaybackProgress by rememberUpdatedState(canRecordPlaybackProgress)
    val latestSaveMovieProgress by rememberUpdatedState(saveMovieProgress)
    val latestStopMovieWatchParty by rememberUpdatedState(stopMovieWatchParty)

    DisposableEffect(activePlayer) {
        val p = activePlayer
        val boundMovieId = currentPlayingMovie.id
        val boundMovieTitle = currentPlayingMovie.title
        val endListener = if (p != null) {
            object : VideoPlayerEventListener {
                override fun onPlaying() {
                    // Explicit user play/pause actions emit directly via sendLocalPlayState;
                    // never broadcast passive engine callbacks (prevents buffering/seek echoes).
                }

                override fun onPaused() {
                    // Explicit user play/pause actions emit directly via sendLocalPlayState.
                }

                override fun onBuffering(percent: Float) {
                    // Never emit local track-switch or transient local buffering pauses to the peer.
                }

                override fun onFinished() {
                    if (isGuestMode) return
                    val email = userEmail
                    val token = accessToken
                    val completedDur = lastKnownDurationMs.takeIf { it > 0L }
                        ?: p.totalDurationMs.takeIf { it > 0L }
                        ?: 7200_000L
                    MovieProgressSaveScope.launch(Dispatchers.IO) {
                        DesktopWatchHistoryManager.recordPlaybackProgress(
                            email = email,
                            fileId = boundMovieId,
                            title = boundMovieTitle,
                            positionMs = completedDur,
                            durationMs = completedDur,
                            isSeries = false,
                            accessToken = token,
                            allowZeroOverwrite = true
                        )
                        DesktopWatchHistorySync.pushHistoryAsync(force = true)
                    }
                    triggerNextSequenceLookup(boundMovieId, boundMovieTitle)
                }
            }
        } else null

        val attached = if (p != null && endListener != null) {
            p.addPlaybackListener(endListener)
        } else false

        onDispose {
            if (attached && p != null && endListener != null) {
                p.removePlaybackListener(endListener)
            }
            if (!isGuestMode && latestCanRecordPlaybackProgress) {
                latestSaveMovieProgress()
            }
            val ownedByPip = p != null && latestIsPlayerOwnedByPip(p)
            if (!handedOffToPip && !ownedByPip) {
                if (!isGuestMode) {
                    DesktopWatchHistorySync.pushHistoryAsync(force = true)
                }
                if (p != null) {
                    p.release()
                }
            }
        }
    }

    // Ensure Guest sync controller stops on true exit while Host Watch Party stays alive in idle lobby.
    val latestHandedOffToPip by rememberUpdatedState(handedOffToPip)
    DisposableEffect(Unit) {
        onDispose {
            isScreenExiting.set(true)
            val activeP = latestPlayerForSync
            val ownedByPip = activeP != null && latestIsPlayerOwnedByPip(activeP)
            if (!latestHandedOffToPip && !ownedByPip) {
                if (isGuestMode) {
                    latestStopMovieWatchParty(false)
                } else if (WatchPartyHostManager.isActive) {
                    WatchPartyHostManager.enterIdleIfActive()
                }
                activeP?.release()
            }
        }
    }

    var controlsVisible by remember(currentPlayingMovie.id) { mutableStateOf(true) }

    LaunchedEffect(areVideoControlsReady, isVideoFrameReady) {
        if (areVideoControlsReady && !isVideoFrameReady) {
            controlsVisible = true
        }
    }

    var showRemainingTime by remember { mutableStateOf(false) }
    var seekFeedbackDirection by remember { mutableStateOf<SeekFeedbackDirection?>(null) }
    var seekFeedbackTrigger by remember { mutableIntStateOf(0) }
    var playPauseFeedbackAction by remember(currentPlayingMovie.id) { mutableStateOf<PlayPauseFeedbackAction?>(null) }
    var playPauseFeedbackTrigger by remember(currentPlayingMovie.id) { mutableIntStateOf(0) }

    // Auto-dismiss seek feedback badge after 650ms
    LaunchedEffect(seekFeedbackTrigger) {
        if (seekFeedbackDirection != null) {
            delay(650L)
            seekFeedbackDirection = null
        }
    }

    // Active track state management
    var currentSubtitleId by remember(currentPlayingMovie.id) { mutableIntStateOf(-1) }
    var currentAudioId by remember(currentPlayingMovie.id) { mutableIntStateOf(-1) }
    var currentSpeed by remember(currentPlayingMovie.id, activePlayer) {
        mutableFloatStateOf(DesktopAppSettings.state.defaultSpeed)
    }

    // Synchronize LibVLC track selection
    LaunchedEffect(activePlayer?.isFirstFrameRendered) {
        val p = activePlayer
        if (p != null && p.isFirstFrameRendered) {
            if (currentSubtitleId != -99) {
                currentSubtitleId = p.getActiveSubtitleTrackId()
            }
            currentAudioId = p.getActiveAudioTrackId()
        }
    }

    var isPointerOverPlayer by remember { mutableStateOf(false) }
    val currentIsFullscreen by rememberUpdatedState(isFullscreen)

    LaunchedEffect(isFullscreen) {
        if (!isFullscreen) {
            isPointerOverPlayer = false
        }
    }

    // Auto-hide controls timer (paused if the settings menu is open or scrubbing)
    LaunchedEffect(controlsVisible, activePlayer?.isPlaying, isScrubbing, showSettingsMenu, areVideoControlsReady, isVideoFrameReady) {
        val isPlaying = activePlayer?.isPlaying == true
        if (areVideoControlsReady && isVideoFrameReady && controlsVisible && isPlaying && !isScrubbing && !showSettingsMenu) {
            delay(3500L)
            controlsVisible = false
        }
    }

    // Enforce immediate hide in normal mode when the pointer is outside the player viewport
    LaunchedEffect(isFullscreen, isPointerOverPlayer, isVideoFrameReady, isScrubbing, showSettingsMenu) {
        if (!isFullscreen && isVideoFrameReady && !isPointerOverPlayer && !isScrubbing && !showSettingsMenu) {
            controlsVisible = false
        }
    }

    var showPauseOverlay by remember(currentPlayingMovie.id) { mutableStateOf(false) }

    LaunchedEffect(
        currentPlayingMovie.id,
        activePlayer?.isPlaying,
        isVideoFrameReady,
        isScrubbing,
        showSettingsMenu
    ) {
        if (activePlayer != null &&
            isVideoFrameReady &&
            !activePlayer.isPlaying &&
            !isScrubbing &&
            !showSettingsMenu
        ) {
            delay(2000L)
            showPauseOverlay = true
        } else {
            showPauseOverlay = false
        }
    }

    // =========================================================================
    // INVISIBLE CURSOR ARCHITECTURE
    // =========================================================================
    val invisibleCursor = SharedInvisibleCursor
    val defaultCursor = remember { Cursor.getDefaultCursor() }
    val hiddenPointerIcon = remember { PointerIcon(invisibleCursor) }

    val isCursorHidden = areVideoControlsReady &&
        isVideoFrameReady &&
        !controlsVisible &&
        (activePlayer?.isPlaying == true) &&
        !isScrubbing &&
        !showSettingsMenu &&
        (isFullscreen || isPointerOverPlayer)

    LaunchedEffect(isCursorHidden, isFullscreen) {
        applyPlayerWindowCursor(if (isCursorHidden) invisibleCursor else defaultCursor)
    }

    val wakeControlsAndCursor by rememberUpdatedState {
        if (!controlsVisible) {
            controlsVisible = true
        }
        applyPlayerWindowCursor(defaultCursor)
    }

    val handleViewportSingleTap: () -> Unit = {
        if (showSettingsMenu) {
            showSettingsMenu = false
        } else {
            val p = latestPlayerForSync
            if (p != null && isVideoFrameReady) {
                val wasPlaying = p.isPlaying
                val curPos = p.currentTimeMs
                val targetPlay = p.togglePlayPauseAndReturnTarget(notifyCallback = false)
                latestWatchPartySyncController?.sendLocalPlayState(isPlaying = targetPlay, posMs = curPos)
                controlsVisible = true
                wakeControlsAndCursor()
                playPauseFeedbackAction = if (!wasPlaying) PlayPauseFeedbackAction.PLAY else PlayPauseFeedbackAction.PAUSE
                playPauseFeedbackTrigger++
            }
        }
    }
    val currentOnSingleTap by rememberUpdatedState(handleViewportSingleTap)
    val currentTriggerPlayPauseFeedback by rememberUpdatedState { wasPlaying: Boolean ->
        playPauseFeedbackAction = if (!wasPlaying) PlayPauseFeedbackAction.PLAY else PlayPauseFeedbackAction.PAUSE
        playPauseFeedbackTrigger++
    }

    DisposableEffect(Unit) {
        var lastX = Int.MIN_VALUE
        var lastY = Int.MIN_VALUE
        val awtMouseListener = AWTEventListener { event ->
            if (!currentIsFullscreen) return@AWTEventListener
            if (event is MouseEvent) {
                when (event.id) {
                    MouseEvent.MOUSE_MOVED, MouseEvent.MOUSE_DRAGGED -> {
                        val dx = if (lastX == Int.MIN_VALUE) 999 else abs(event.xOnScreen - lastX)
                        val dy = if (lastY == Int.MIN_VALUE) 999 else abs(event.yOnScreen - lastY)
                        lastX = event.xOnScreen
                        lastY = event.yOnScreen
                        if (dx >= 2 || dy >= 2) {
                            wakeControlsAndCursor()
                        }
                    }
                    MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_CLICKED -> {
                        lastX = event.xOnScreen
                        lastY = event.yOnScreen
                        wakeControlsAndCursor()
                    }
                }
            }
        }
        try {
            Toolkit.getDefaultToolkit().addAWTEventListener(
                awtMouseListener,
                AWTEvent.MOUSE_MOTION_EVENT_MASK or AWTEvent.MOUSE_EVENT_MASK
            )
        } catch (_: Throwable) {}

        onDispose {
            try {
                Toolkit.getDefaultToolkit().removeAWTEventListener(awtMouseListener)
            } catch (_: Throwable) {}
            applyPlayerWindowCursor(defaultCursor)
        }
    }

    // =========================================================================
    // BULLETPROOF AWT KEY EVENT DISPATCHER (Immune to Compose focus loss)
    // =========================================================================
    DisposableEffect(activePlayer, isFullscreen, showSettingsMenu, seekStepMs, areVideoControlsReady) {
        val dispatcher = KeyEventDispatcher { e ->
            val p = activePlayer
            if (handedOffToPip || (p != null && latestIsPlayerOwnedByPip(p)) || WatchPartyChatManager.isComposerFocused) {
                return@KeyEventDispatcher false
            }
            if (e.id == KeyEvent.KEY_PRESSED) {
                if (areVideoControlsReady && p != null) {
                    // Any key interaction makes controls and cursor visible
                    wakeControlsAndCursor()

                    when (e.keyCode) {
                        KeyEvent.VK_LEFT -> {
                            val totalMs = p.totalDurationMs
                            if (p.isFirstFrameRendered && totalMs > 0L) {
                                p.seekRelative(-seekStepMs)
                                val newTime = p.currentTimeMs.coerceIn(0L, totalMs)
                                latestWatchPartySyncController?.sendSeek(newTime, isFinal = true)
                                seekFeedbackDirection = SeekFeedbackDirection.REWIND
                                seekFeedbackTrigger++
                            }
                            true
                        }
                        KeyEvent.VK_RIGHT -> {
                            val totalMs = p.totalDurationMs
                            if (p.isFirstFrameRendered && totalMs > 0L) {
                                p.seekRelative(seekStepMs)
                                val newTime = p.currentTimeMs.coerceIn(0L, totalMs)
                                latestWatchPartySyncController?.sendSeek(newTime, isFinal = true)
                                seekFeedbackDirection = SeekFeedbackDirection.FORWARD
                                seekFeedbackTrigger++
                            }
                            true
                        }
                        KeyEvent.VK_SPACE -> {
                            val wasPlaying = p.isPlaying
                            val curPos = p.currentTimeMs
                            val targetPlay = p.togglePlayPauseAndReturnTarget(notifyCallback = false)
                            latestWatchPartySyncController?.sendLocalPlayState(isPlaying = targetPlay, posMs = curPos)
                            currentTriggerPlayPauseFeedback(wasPlaying)
                            true
                        }
                        KeyEvent.VK_F -> {
                            onToggleFullscreen()
                            true
                        }
                        KeyEvent.VK_M -> {
                            p.toggleMute()
                            true
                        }
                        KeyEvent.VK_UP -> {
                            p.adjustVolume(5)
                            true
                        }
                        KeyEvent.VK_DOWN -> {
                            p.adjustVolume(-5)
                            true
                        }
                        KeyEvent.VK_ESCAPE -> {
                            if (showSettingsMenu) {
                                showSettingsMenu = false
                                true
                            } else if (isFullscreen) {
                                onToggleFullscreen()
                                true
                            } else {
                                isScreenExiting.set(true)
                                saveMovieProgress()
                                if (isGuestMode) {
                                    stopMovieWatchParty(false)
                                } else if (WatchPartyHostManager.isActive) {
                                    WatchPartyHostManager.enterIdleIfActive()
                                }
                                latestOnActivePlayerChanged?.invoke(currentMediaItem, null)
                                p.release()
                                player = null
                                onBack()
                                true
                            }
                        }
                        else -> false
                    }
                } else {
                    if (e.keyCode == KeyEvent.VK_ESCAPE) {
                        if (isFullscreen) {
                            onToggleFullscreen()
                            true
                        } else {
                            isScreenExiting.set(true)
                            if (isGuestMode) {
                                stopMovieWatchParty(false)
                            } else if (WatchPartyHostManager.isActive) {
                                WatchPartyHostManager.enterIdleIfActive()
                            }
                            latestOnActivePlayerChanged?.invoke(currentMediaItem, null)
                            onBack()
                            true
                        }
                    } else false
                }
            } else false
        }

        val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        kfm.addKeyEventDispatcher(dispatcher)

        onDispose {
            kfm.removeKeyEventDispatcher(dispatcher)
        }
    }

    var viewportBounds by remember { mutableStateOf<Rect?>(null) }

    LiveVideoAmbientProducer(
        player = activePlayer,
        viewportBoundsInRoot = viewportBounds,
        enabled = ambientEnabled && !isFullscreen
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                when {
                    isFullscreen -> Color.Black
                    ambientEnabled -> Color.Transparent
                    else -> ClotubeStudioTokens.VoidCanvas
                }
            )
            .onCtrlScrollSubtitleScale(
                currentPercent = subtitleScalePercent,
                onScaleStep = { nextPercent ->
                    subtitleScalePercent = nextPercent
                    subtitleScaleTrigger++
                    activePlayer?.applySubtitleScale(nextPercent)
                    DesktopAppSettings.update { copy(subtitleScalePercent = nextPercent) }
                }
            )
    ) {
        if (isFullscreen) {
            // ========================================================
            // FULLSCREEN CINEMA VIEW
            // ========================================================
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerHoverIcon(if (isCursorHidden) hiddenPointerIcon else PointerIcon.Default)
                    .pointerInput(isFullscreen, currentPlayingMovie.id) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Move || event.type == PointerEventType.Press) {
                                    wakeControlsAndCursor()
                                }
                            }
                        }
                    }
            ) {
                val activeColorFilter = if (cinemaColor && activePlayer?.handlesNativeHdrToneMapping != true) {
                    CinemaColorFilter.ToneMappedColorFilter
                } else {
                    null
                }
                activePlayer?.RenderVideo(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { videoViewportSize = it }
                        .pointerInput(currentPlayingMovie.id) {
                            detectTapGestures(
                                onDoubleTap = { onToggleFullscreen() },
                                onTap = { currentOnSingleTap() }
                            )
                        },
                    contentScale = ContentScale.Fit,
                    applyColorFilter = activeColorFilter
                )

                DesktopPauseOverlay(
                    visible = showPauseOverlay,
                    metadata = pauseMetadata,
                    accessToken = accessToken,
                    isCompact = !isFullscreen,
                    modifier = Modifier.fillMaxSize()
                )

                // 1. Initial Load Overlay (Instant pure-black mount, smooth 320ms fade-out into first frame)
                AnimatedVisibility(
                    visibleState = movieInitialOverlayState,
                    enter = EnterTransition.None,
                    exit = fadeOut(animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            PacedBufferingSpinner(
                                color = ClotubeStudioTokens.CinemaCobalt,
                                size = 46.dp
                            )
                            Text(
                                text = displayedMovieLoadingLabel,
                                color = ClotubeStudioTokens.TextSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // 2. Mid-Playback Buffering Indicator (Strictly blocked until initial overlay fade-out finishes)
                if (!isMovieInitialOverlayActive && activePlayer?.isBuffering == true) {
                    PacedBufferingSpinner(
                        color = ClotubeStudioTokens.CinemaCobalt,
                        size = 46.dp,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                if (areVideoControlsReady) {
                    // Left (-10) Indicator
                    SeekFeedbackIndicator(
                        direction = SeekFeedbackDirection.REWIND,
                        visible = seekFeedbackDirection == SeekFeedbackDirection.REWIND,
                        trigger = seekFeedbackTrigger,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 48.dp)
                    )

                    // Right (+10) Indicator
                    SeekFeedbackIndicator(
                        direction = SeekFeedbackDirection.FORWARD,
                        visible = seekFeedbackDirection == SeekFeedbackDirection.FORWARD,
                        trigger = seekFeedbackTrigger,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 48.dp)
                    )

                    PlayPauseBezelOverlay(
                        action = playPauseFeedbackAction,
                        triggerKey = playPauseFeedbackTrigger,
                        isCompact = !isFullscreen,
                        modifier = Modifier.align(Alignment.Center)
                    )

                    AnimatedVisibility(
                        visible = controlsVisible || isScrubbing || showSettingsMenu,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Black.copy(alpha = 0.7f),
                                            Color.Transparent,
                                            Color.Black.copy(alpha = 0.85f)
                                        )
                                    )
                                )
                        ) {
                            // Top Bar
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 20.dp)
                                    .align(Alignment.TopCenter)
                            ) {
                                IconButton(
                                    onClick = onToggleFullscreen,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .align(Alignment.CenterStart)
                                        .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Exit Fullscreen", tint = Color.White)
                                }
                                Text(
                                    text = if (isGuestMode) {
                                        guestMeta.title.takeIf {
                                            it.isNotBlank() && !WatchPartyMediaMetadata.isPlaceholderWatchPartyTitle(it)
                                        } ?: if (guestMediaKind == WatchPartySyncController.MEDIA_KIND_IDLE) "Watch Party Lobby" else currentPlayingMovie.title
                                    } else {
                                        currentPlayingMovie.title
                                    },
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .padding(horizontal = 108.dp)
                                )
                                if (isWatchPartyHostActive || isGuestMode) {
                                    PlayerTopRightChatButton(
                                        modifier = Modifier.align(Alignment.CenterEnd)
                                    )
                                }
                            }

                            // Bottom Transport Bar
                            BottomTransportBar(
                                player = activePlayer,
                                timeMsProvider = effectiveCurrentTimeMs,
                                durationMsProvider = effectiveTotalDurationMs,
                                showRemainingTime = showRemainingTime,
                                onToggleRemainingTime = { showRemainingTime = !showRemainingTime },
                                onScrubbingStateChange = { isScrubbing = it },
                                isFullscreen = true,
                                isSettingsMenuOpen = showSettingsMenu,
                                onToggleSettingsMenu = {
                                    if (showSettingsMenu) {
                                        showSettingsMenu = false
                                    } else {
                                        val p = activePlayer
                                        if (p != null) {
                                            if (currentSubtitleId != -99) {
                                                currentSubtitleId = p.getActiveSubtitleTrackId()
                                            }
                                            currentAudioId = p.getActiveAudioTrackId()
                                        }
                                        settingsMenuPage = PlayerSettingsPage.ROOT
                                        showSettingsMenu = true
                                    }
                                },
                                onToggleFullscreen = onToggleFullscreen,
                                onEnterPip = if (onEnterPip != null && activePlayer != null) {
                                    {
                                        latestOnWatchPartyStateForPip?.invoke(buildCurrentWatchPartyPipSnapshot())
                                        if (isFullscreen) {
                                            onToggleFullscreen()
                                        }
                                        handedOffToPip = true
                                        val mediaItem = DesktopMediaItem(
                                            id = currentPlayingMovie.id,
                                            title = currentPlayingMovie.title,
                                            durationMs = currentPlayingMovie.durationMs,
                                            genre = currentPlayingMovie.genres,
                                            thumbnailUrl = currentPlayingMovie.thumbnailUrl,
                                            streamUrl = currentPlayingMovie.streamUrl
                                        )
                                        onEnterPip(mediaItem, activePlayer)
                                    }
                                } else null,
                                onSeek = { targetMs ->
                                    resolvedInitialSeekMs = targetMs
                                    val liveDur = activePlayer?.totalDurationMs ?: 0L
                                    if (liveDur > 0L && resolvedInitialDurationMs <= 0L) {
                                        resolvedInitialDurationMs = liveDur
                                    }
                                    activePlayer?.seekToTime(targetMs, isUserScrub = true, exact = false)
                                    latestWatchPartySyncController?.sendSeek(targetMs, isFinal = true)
                                    val effDur = if (liveDur > 0L) liveDur else lastKnownDurationMs
                                    if (!isGuestMode && userEmail.isNotBlank()) {
                                        DesktopWatchHistoryManager.recordPlaybackProgress(
                                            email = userEmail,
                                            fileId = currentPlayingMovie.id,
                                            title = currentPlayingMovie.title,
                                            positionMs = targetMs,
                                            durationMs = effDur,
                                            isSeries = false,
                                            allowZeroOverwrite = true
                                        )
                                        DesktopWatchHistorySync.pushHistoryAsync(force = true)
                                    }
                                },
                                onSeekRelative = { deltaMs ->
                                    val p = activePlayer
                                    if (p != null && p.isFirstFrameRendered) {
                                        val liveDur = p.totalDurationMs
                                        if (liveDur > 0L && resolvedInitialDurationMs <= 0L) {
                                            resolvedInitialDurationMs = liveDur
                                        }
                                        p.seekRelative(deltaMs)
                                        val targetMs = if (liveDur > 0L) p.currentTimeMs.coerceIn(0L, liveDur) else p.currentTimeMs.coerceAtLeast(0L)
                                        resolvedInitialSeekMs = targetMs
                                        latestWatchPartySyncController?.sendSeek(targetMs, isFinal = true)
                                        val effDur = if (liveDur > 0L) liveDur else lastKnownDurationMs
                                        if (!isGuestMode && userEmail.isNotBlank()) {
                                            DesktopWatchHistoryManager.recordPlaybackProgress(
                                                email = userEmail,
                                                fileId = currentPlayingMovie.id,
                                                title = currentPlayingMovie.title,
                                                positionMs = targetMs,
                                                durationMs = effDur,
                                                isSeries = false,
                                                allowZeroOverwrite = true
                                            )
                                            DesktopWatchHistorySync.pushHistoryAsync(force = true)
                                        }
                                    }
                                },
                                isWatchPartyGuest = isGuestMode,
                                onSyncPlayPause = { targetIsPlaying, posMs ->
                                    latestWatchPartySyncController?.sendLocalPlayState(isPlaying = targetIsPlaying, posMs = posMs)
                                },
                                onResync = if (isGuestMode) {
                                    {
                                        latestWatchPartySyncController?.requestResyncFromHost()
                                        resyncConfirmTrigger++
                                    }
                                } else null,
                                resyncConfirmed = showResyncCheck,
                                resyncTrigger = resyncConfirmTrigger,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 24.dp, vertical = 18.dp)
                            )
                        }
                    }

                    // Outside-click dismiss scrim leaves the bottom transport bar clickable so the gear icon collapses directly.
                    if (showSettingsMenu) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = 72.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { showSettingsMenu = false }
                        )
                    }

                    val fullscreenSettingsMaxHeight = with(LocalDensity.current) {
                        if (videoViewportSize.height > 0) {
                            (videoViewportSize.height.toDp() - 104.dp).coerceIn(260.dp, 500.dp)
                        } else {
                            480.dp
                        }
                    }
                    PlayerSettingsMenuOverlay(
                        visible = showSettingsMenu,
                        activePage = settingsMenuPage,
                        onNavigatePage = { nextPage ->
                            val p = activePlayer
                            if (p != null) {
                                if (nextPage == PlayerSettingsPage.CAPTIONS && currentSubtitleId != -99) {
                                    currentSubtitleId = p.getActiveSubtitleTrackId()
                                } else if (nextPage == PlayerSettingsPage.AUDIO) {
                                    currentAudioId = p.getActiveAudioTrackId()
                                }
                            }
                            settingsMenuPage = nextPage
                        },
                        player = activePlayer,
                        ambientEnabled = ambientEnabled,
                        onToggleAmbient = {
                            DesktopAppSettings.update { copy(ambientModeEnabled = !ambientEnabled) }
                        },
                        currentSubtitleId = currentSubtitleId,
                        currentAudioId = currentAudioId,
                        currentSpeed = currentSpeed,
                        onSelectSubtitle = { id ->
                            val p = activePlayer ?: return@PlayerSettingsMenuOverlay
                            watchPartySyncController?.suppressDriftCorrectionFor(WatchPartySyncController.DEFAULT_TRACK_SWITCH_SUPPRESS_MS)
                            currentSubtitleId = id
                            if (id == -99) {
                                p.reactivateExternalSubtitle()
                            } else {
                                p.setSubtitleTrack(id, isOff = (id == -1))
                            }
                        },
                        onSelectAudio = { id, _ ->
                            val p = activePlayer ?: return@PlayerSettingsMenuOverlay
                            watchPartySyncController?.suppressDriftCorrectionFor(WatchPartySyncController.DEFAULT_TRACK_SWITCH_SUPPRESS_MS)
                            currentAudioId = id
                            p.setAudioTrack(id)
                        },
                        onSelectSpeed = { speed ->
                            val p = activePlayer ?: return@PlayerSettingsMenuOverlay
                            currentSpeed = speed
                            watchPartySyncController?.notifyUserPlaybackRateChanged(speed)
                            p.setPlaybackRate(speed)
                        },
                        watchPartyActive = isWatchPartyHostActive,
                        watchPartyGuestCount = watchPartyGuestCount,
                        watchPartyContent = if (!isGuestMode) {
                            {
                                WatchTogetherJoinPanel(
                                    isActive = isWatchPartyHostActive,
                                    shareUrl = watchPartyShareUrl,
                                    syncUrl = watchPartySyncUrl,
                                    sessionToken = watchPartyToken,
                                    guestCount = watchPartyGuestCount,
                                    statusText = watchPartyStatusText,
                                    onStopSharing = { stopMovieWatchParty(true) },
                                    onDismiss = { showSettingsMenu = false },
                                    onStartSharing = { startMovieWatchParty(selectedLanAddress) },
                                    isStarting = isStartingWatchParty,
                                    errorText = watchPartyErrorText,
                                    onSyncAll = {
                                        watchPartySyncController?.syncAllGuests(
                                            posMs = effectiveCurrentTimeMs(),
                                            durationMs = effectiveTotalDurationMs(),
                                            isPlaying = activePlayer?.isPlaying == true
                                        ) ?: 0
                                    },
                                    availableInterfaces = availableLanInterfaces,
                                    selectedInterfaceAddress = selectedLanAddress,
                                    onSelectInterface = handleSelectLanInterface,
                                    participants = WatchPartyHostManager.participants,
                                    embeddedInMenu = true
                                )
                            }
                        } else null,
                        infoContent = {
                            VideoPlaybackStatsContent(
                                active = showSettingsMenu && settingsMenuPage == PlayerSettingsPage.INFO,
                                player = activePlayer,
                                driveFileId = currentPlayingMovie.id,
                                accessToken = accessToken,
                                viewportSize = videoViewportSize,
                                cinemaColorFilterActive = activeColorFilter != null,
                                isGuestWatchParty = isGuestMode,
                                fallbackTitle = currentPlayingMovie.title,
                                showHeader = false,
                                modifier = Modifier.fillMaxWidth()
                            )
                        },
                        maxHeight = fullscreenSettingsMaxHeight,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 24.dp, bottom = 80.dp)
                    )

                    SubtitleCanvasOverlay(
                        cues = activePlayer?.externalSubtitleCues ?: emptyList(),
                        currentTimeMs = activePlayer?.currentTimeMs ?: 0L,
                        scalePercent = subtitleScalePercent,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = if (controlsVisible) 96.dp else 36.dp, start = 24.dp, end = 24.dp)
                    )

                    val upcomingFullscreenMovie = nextSequenceMovie
                    if (upcomingFullscreenMovie != null && !isNextSequenceDismissed) {
                        SequenceUpNextOverlayCard(
                            label = nextSequenceLabel,
                            onPlayNow = {
                                saveMovieProgress()
                                activePlayer?.release()
                                currentPlayingMovie = upcomingFullscreenMovie
                            },
                            onDismiss = {
                                isNextSequenceDismissed = true
                                nextSequenceMovie = null
                            },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 24.dp, bottom = if (controlsVisible) 90.dp else 28.dp)
                        )
                    }
                }

                val isInWatchPartyFs = isWatchPartyHostActive || isGuestMode
                val showFsChatWhenHidden = isInWatchPartyFs &&
                    (WatchPartyChatManager.isDrawerOpen || WatchPartyChatManager.unreadCount > 0) &&
                    !(controlsVisible || isScrubbing || showSettingsMenu)
                if (showFsChatWhenHidden) {
                    PlayerTopRightChatButton(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 20.dp, end = 24.dp)
                            .zIndex(13f)
                    )
                }

                if (!isMovieInitialOverlayActive) {
                    val fullscreenTopRightDarkScrim = when {
                        showPauseOverlay -> 0.53f
                        controlsVisible || isScrubbing || showSettingsMenu -> 0.62f
                        else -> 0f
                    }
                    val fsChatRowVisible = controlsVisible || isScrubbing || showSettingsMenu ||
                        (isInWatchPartyFs && (WatchPartyChatManager.isDrawerOpen || WatchPartyChatManager.unreadCount > 0))
                    val fsToastTopPadding by animateDpAsState(
                        targetValue = if (fsChatRowVisible) 60.dp else 24.dp,
                        animationSpec = tween(durationMillis = 180),
                        label = "MovieFsToastTopPadding"
                    )
                    WatchPartyViewerNotificationOverlay(
                        state = viewerNotificationState,
                        player = activePlayer,
                        viewportSize = videoViewportSize,
                        darkScrimAlpha = fullscreenTopRightDarkScrim,
                        topPadding = fsToastTopPadding,
                        endPadding = if (isInWatchPartyFs && WatchPartyChatManager.isDrawerOpen) 364.dp else 24.dp,
                        fontSize = 15.sp,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .zIndex(12f)
                    )
                }
            }
        } else {
            // ========================================================
            // NORMAL VIEW (2-COLUMN SPLIT CINEMA LAYOUT)
            // ========================================================
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 28.dp, vertical = 18.dp)
            ) {
                // Top "Back to Collection" Header & Status Pill
                val backInteraction = remember { MutableInteractionSource() }
                val isBackHovered by backInteraction.collectIsHoveredAsState()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(
                                interactionSource = backInteraction,
                                indication = null,
                                onClick = {
                                    isScreenExiting.set(true)
                                    saveMovieProgress()
                                    if (isGuestMode) {
                                        stopMovieWatchParty(false)
                                    } else if (WatchPartyHostManager.isActive) {
                                        WatchPartyHostManager.enterIdleIfActive()
                                    }
                                    latestOnActivePlayerChanged?.invoke(currentMediaItem, null)
                                    activePlayer?.release()
                                    player = null
                                    onBack()
                                }
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = if (isBackHovered) Color.White else Color(0xFF94A3B8),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Back to Collection",
                            color = if (isBackHovered) Color.White else Color(0xFF94A3B8),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color(0xFF0E131C),
                            border = BorderStroke(1.dp, Color(0xFF1B2433))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                isGuestMode -> Color(0xFF38BDF8)
                                                isWatchPartyHostActive -> Color(0xFF38BDF8)
                                                activePlayer == null -> Color(0xFF64748B)
                                                else -> Color(0xFF10B981)
                                            }
                                        )
                                )
                                Text(
                                    text = when {
                                        isGuestMode -> "Watch Together • Guest${if (watchPartyStatusText.isNotBlank()) " ($watchPartyStatusText)" else ""}"
                                        isWatchPartyHostActive -> "Watch Together • $watchPartyGuestCount joined"
                                        activePlayer == null -> "Direct Stream Ready"
                                        activePlayer.engineType == VideoEngineType.LIBMPV && activePlayer.handlesNativeHdrToneMapping -> "libmpv • GPU HDR Active"
                                        activePlayer.engineType == VideoEngineType.LIBMPV -> "libmpv • SW Fallback Active"
                                        else -> "LibVLC • Direct Stream Active"
                                    },
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        if (isWatchPartyHostActive || isGuestMode) {
                            PlayerTopRightChatButton()
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(28.dp)
                ) {
                    // LEFT COLUMN: Viewport + Controls + Metadata (Vertically scrollable in normal mode)
                    val leftScrollState = rememberScrollState()
                    val targetAspectRatio = activePlayer?.videoAspectRatio
                        ?.takeIf { it.isFinite() && it in 0.5f..3.0f }
                        ?: (16f / 9f)
                    val animatedAspectRatio by animateFloatAsState(
                        targetValue = targetAspectRatio,
                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                        label = "MovieAdaptiveAspectRatio"
                    )

                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(0.68f)
                            .fillMaxHeight()
                    ) {
                        val reservedMetaHeight = 148.dp
                        val maxViewportHeight = if (maxHeight.value.isFinite()) {
                            (maxHeight - reservedMetaHeight).coerceAtLeast(240.dp)
                        } else {
                            560.dp
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(leftScrollState)
                                .padding(end = 6.dp)
                        ) {
                            BoxWithConstraints(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                val safeRatio = animatedAspectRatio.coerceIn(0.5f, 3.0f)
                                val viewportWidth = minOf(maxWidth, maxViewportHeight * safeRatio)
                                val viewportHeight = viewportWidth / safeRatio

                                Card(
                                    shape = RoundedCornerShape(14.dp),
                                    backgroundColor = Color.Black,
                                    elevation = 0.dp,
                                    modifier = Modifier
                                        .width(viewportWidth)
                                        .height(viewportHeight)
                                        .onGloballyPositioned { viewportBounds = it.boundsInRoot() }
                                        .pointerHoverIcon(if (isCursorHidden) hiddenPointerIcon else PointerIcon.Default)
                                        .pointerInput(currentPlayingMovie.id) {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                                    when (event.type) {
                                                        PointerEventType.Enter,
                                                        PointerEventType.Move,
                                                        PointerEventType.Press -> {
                                                            isPointerOverPlayer = true
                                                            wakeControlsAndCursor()
                                                        }
                                                        PointerEventType.Exit -> {
                                                            isPointerOverPlayer = false
                                                            if (isVideoFrameReady && !isScrubbing && !showSettingsMenu) {
                                                                controlsVisible = false
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                ) {
                                    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                                        val activeColorFilter = if (cinemaColor && activePlayer?.handlesNativeHdrToneMapping != true) {
                                            CinemaColorFilter.ToneMappedColorFilter
                                        } else {
                                            null
                                        }
                                        activePlayer?.RenderVideo(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .onSizeChanged { videoViewportSize = it }
                                                .pointerInput(currentPlayingMovie.id) {
                                                    detectTapGestures(
                                                        onDoubleTap = { onToggleFullscreen() },
                                                        onTap = { currentOnSingleTap() }
                                                    )
                                                },
                                            contentScale = ContentScale.Fit,
                                            applyColorFilter = activeColorFilter
                                        )

                                DesktopPauseOverlay(
                                    visible = showPauseOverlay,
                                    metadata = pauseMetadata,
                                    accessToken = accessToken,
                                    isCompact = !isFullscreen,
                                    modifier = Modifier.fillMaxSize()
                                )

                                // 1. Initial Load Overlay (Instant pure-black mount, smooth 320ms fade-out into first frame)
                                androidx.compose.animation.AnimatedVisibility(
                                    visibleState = movieInitialOverlayState,
                                    enter = EnterTransition.None,
                                    exit = fadeOut(animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing)),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color.Black),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(16.dp)
                                        ) {
                                            PacedBufferingSpinner(
                                                color = Color(0xFF38BDF8),
                                                size = 46.dp
                                            )
                                            Text(
                                                text = displayedMovieLoadingLabel,
                                                color = Color(0xFF94A3B8),
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }

                                // 2. Mid-Playback Buffering Indicator (Strictly blocked until initial overlay fade-out finishes)
                                if (!isMovieInitialOverlayActive && activePlayer?.isBuffering == true) {
                                    PacedBufferingSpinner(
                                        color = Color(0xFF38BDF8),
                                        size = 46.dp,
                                        modifier = Modifier.align(Alignment.Center)
                                    )
                                }

                                if (areVideoControlsReady) {
                                    // Left (-10) Indicator
                                    SeekFeedbackIndicator(
                                        direction = SeekFeedbackDirection.REWIND,
                                        visible = seekFeedbackDirection == SeekFeedbackDirection.REWIND,
                                        trigger = seekFeedbackTrigger,
                                        modifier = Modifier
                                            .align(Alignment.CenterStart)
                                            .padding(start = 36.dp)
                                    )

                                    // Right (+10) Indicator
                                    SeekFeedbackIndicator(
                                        direction = SeekFeedbackDirection.FORWARD,
                                        visible = seekFeedbackDirection == SeekFeedbackDirection.FORWARD,
                                        trigger = seekFeedbackTrigger,
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .padding(end = 36.dp)
                                    )

                                    PlayPauseBezelOverlay(
                                        action = playPauseFeedbackAction,
                                        triggerKey = playPauseFeedbackTrigger,
                                        isCompact = !isFullscreen,
                                        modifier = Modifier.align(Alignment.Center)
                                    )

                                    // Docked Bottom Transport Controls
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = areVideoControlsReady && (controlsVisible || isScrubbing || showSettingsMenu),
                                        enter = fadeIn(tween(150)),
                                        exit = fadeOut(tween(180)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .align(Alignment.BottomCenter)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(
                                                    Brush.verticalGradient(
                                                        listOf(Color.Transparent, Color(0xCC05070B), Color(0xF205070B))
                                                    )
                                                )
                                                .padding(horizontal = 16.dp, vertical = 10.dp)
                                        ) {
                                            BottomTransportBar(
                                                player = activePlayer,
                                                timeMsProvider = effectiveCurrentTimeMs,
                                                durationMsProvider = effectiveTotalDurationMs,
                                                showRemainingTime = showRemainingTime,
                                                onToggleRemainingTime = { showRemainingTime = !showRemainingTime },
                                                onScrubbingStateChange = { isScrubbing = it },
                                                isFullscreen = false,
                                                isSettingsMenuOpen = showSettingsMenu,
                                                onToggleSettingsMenu = {
                                                    if (showSettingsMenu) {
                                                        showSettingsMenu = false
                                                    } else {
                                                        val p = activePlayer
                                                        if (p != null) {
                                                            if (currentSubtitleId != -99) {
                                                                currentSubtitleId = p.getActiveSubtitleTrackId()
                                                            }
                                                            currentAudioId = p.getActiveAudioTrackId()
                                                        }
                                                        settingsMenuPage = PlayerSettingsPage.ROOT
                                                        showSettingsMenu = true
                                                    }
                                                },
                                                onToggleFullscreen = onToggleFullscreen,
                                                onEnterPip = if (onEnterPip != null && activePlayer != null) {
                                                    {
                                                        latestOnWatchPartyStateForPip?.invoke(buildCurrentWatchPartyPipSnapshot())
                                                        if (isFullscreen) {
                                                            onToggleFullscreen()
                                                        }
                                                        handedOffToPip = true
                                                        val mediaItem = DesktopMediaItem(
                                                            id = currentPlayingMovie.id,
                                                            title = currentPlayingMovie.title,
                                                            durationMs = currentPlayingMovie.durationMs,
                                                            genre = currentPlayingMovie.genres,
                                                            thumbnailUrl = currentPlayingMovie.thumbnailUrl,
                                                            streamUrl = currentPlayingMovie.streamUrl
                                                        )
                                                        onEnterPip(mediaItem, activePlayer)
                                                    }
                                                } else null,
                                                onSeek = { targetMs ->
                                                    resolvedInitialSeekMs = targetMs
                                                    val liveDur = activePlayer?.totalDurationMs ?: 0L
                                                    if (liveDur > 0L && resolvedInitialDurationMs <= 0L) {
                                                        resolvedInitialDurationMs = liveDur
                                                    }
                                                    activePlayer?.seekToTime(targetMs, isUserScrub = true, exact = false)
                                                    latestWatchPartySyncController?.sendSeek(targetMs, isFinal = true)
                                                    val effDur = if (liveDur > 0L) liveDur else lastKnownDurationMs
                                                    if (!isGuestMode && userEmail.isNotBlank()) {
                                                        DesktopWatchHistoryManager.recordPlaybackProgress(
                                                            email = userEmail,
                                                            fileId = currentPlayingMovie.id,
                                                            title = currentPlayingMovie.title,
                                                            positionMs = targetMs,
                                                            durationMs = effDur,
                                                            isSeries = false,
                                                            allowZeroOverwrite = true
                                                        )
                                                        DesktopWatchHistorySync.pushHistoryAsync(force = true)
                                                    }
                                                },
                                                onSeekRelative = { deltaMs ->
                                                    val p = activePlayer
                                                    if (p != null && p.isFirstFrameRendered) {
                                                        val liveDur = p.totalDurationMs
                                                        if (liveDur > 0L && resolvedInitialDurationMs <= 0L) {
                                                            resolvedInitialDurationMs = liveDur
                                                        }
                                                        p.seekRelative(deltaMs)
                                                        val targetMs = if (liveDur > 0L) p.currentTimeMs.coerceIn(0L, liveDur) else p.currentTimeMs.coerceAtLeast(0L)
                                                        resolvedInitialSeekMs = targetMs
                                                        latestWatchPartySyncController?.sendSeek(targetMs, isFinal = true)
                                                        val effDur = if (liveDur > 0L) liveDur else lastKnownDurationMs
                                                        if (!isGuestMode && userEmail.isNotBlank()) {
                                                            DesktopWatchHistoryManager.recordPlaybackProgress(
                                                                email = userEmail,
                                                                fileId = currentPlayingMovie.id,
                                                                title = currentPlayingMovie.title,
                                                                positionMs = targetMs,
                                                                durationMs = effDur,
                                                                isSeries = false,
                                                                allowZeroOverwrite = true
                                                            )
                                                            DesktopWatchHistorySync.pushHistoryAsync(force = true)
                                                        }
                                                    }
                                                },
                                                isWatchPartyGuest = isGuestMode,
                                                onSyncPlayPause = { targetIsPlaying, posMs ->
                                                    latestWatchPartySyncController?.sendLocalPlayState(isPlaying = targetIsPlaying, posMs = posMs)
                                                },
                                                onResync = if (isGuestMode) {
                                                    {
                                                        latestWatchPartySyncController?.requestResyncFromHost()
                                                        resyncConfirmTrigger++
                                                    }
                                                } else null,
                                                resyncConfirmed = showResyncCheck,
                                                resyncTrigger = resyncConfirmTrigger,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }

                                    // Outside-click dismiss scrim leaves the bottom transport bar clickable so the gear icon collapses directly.
                                    if (showSettingsMenu) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(bottom = 54.dp)
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null
                                                ) { showSettingsMenu = false }
                                        )
                                    }

                                    val windowedSettingsMaxHeight = with(LocalDensity.current) {
                                        if (videoViewportSize.height > 0) {
                                            (videoViewportSize.height.toDp() - 80.dp).coerceIn(220.dp, 420.dp)
                                        } else {
                                            380.dp
                                        }
                                    }
                                    PlayerSettingsMenuOverlay(
                                        visible = showSettingsMenu,
                                        activePage = settingsMenuPage,
                                        onNavigatePage = { nextPage ->
                                            val p = activePlayer
                                            if (p != null) {
                                                if (nextPage == PlayerSettingsPage.CAPTIONS && currentSubtitleId != -99) {
                                                    currentSubtitleId = p.getActiveSubtitleTrackId()
                                                } else if (nextPage == PlayerSettingsPage.AUDIO) {
                                                    currentAudioId = p.getActiveAudioTrackId()
                                                }
                                            }
                                            settingsMenuPage = nextPage
                                        },
                                        player = activePlayer,
                                        ambientEnabled = ambientEnabled,
                                        onToggleAmbient = {
                                            DesktopAppSettings.update { copy(ambientModeEnabled = !ambientEnabled) }
                                        },
                                        currentSubtitleId = currentSubtitleId,
                                        currentAudioId = currentAudioId,
                                        currentSpeed = currentSpeed,
                                        onSelectSubtitle = { id ->
                                            val p = activePlayer ?: return@PlayerSettingsMenuOverlay
                                            watchPartySyncController?.suppressDriftCorrectionFor(WatchPartySyncController.DEFAULT_TRACK_SWITCH_SUPPRESS_MS)
                                            currentSubtitleId = id
                                            if (id == -99) {
                                                p.reactivateExternalSubtitle()
                                            } else {
                                                p.setSubtitleTrack(id, isOff = (id == -1))
                                            }
                                        },
                                        onSelectAudio = { id, _ ->
                                            val p = activePlayer ?: return@PlayerSettingsMenuOverlay
                                            watchPartySyncController?.suppressDriftCorrectionFor(WatchPartySyncController.DEFAULT_TRACK_SWITCH_SUPPRESS_MS)
                                            currentAudioId = id
                                            p.setAudioTrack(id)
                                        },
                                        onSelectSpeed = { speed ->
                                            val p = activePlayer ?: return@PlayerSettingsMenuOverlay
                                            currentSpeed = speed
                                            watchPartySyncController?.notifyUserPlaybackRateChanged(speed)
                                            p.setPlaybackRate(speed)
                                        },
                                        watchPartyActive = isWatchPartyHostActive,
                                        watchPartyGuestCount = watchPartyGuestCount,
                                        watchPartyContent = if (!isGuestMode) {
                                            {
                                                WatchTogetherJoinPanel(
                                                    isActive = isWatchPartyHostActive,
                                                    shareUrl = watchPartyShareUrl,
                                                    syncUrl = watchPartySyncUrl,
                                                    sessionToken = watchPartyToken,
                                                    guestCount = watchPartyGuestCount,
                                                    statusText = watchPartyStatusText,
                                                    onStopSharing = { stopMovieWatchParty(true) },
                                                    onDismiss = { showSettingsMenu = false },
                                                    onStartSharing = { startMovieWatchParty(selectedLanAddress) },
                                                    isStarting = isStartingWatchParty,
                                                    errorText = watchPartyErrorText,
                                                    onSyncAll = {
                                                        watchPartySyncController?.syncAllGuests(
                                                            posMs = effectiveCurrentTimeMs(),
                                                            durationMs = effectiveTotalDurationMs(),
                                                            isPlaying = activePlayer?.isPlaying == true
                                                        ) ?: 0
                                                    },
                                                    availableInterfaces = availableLanInterfaces,
                                                    selectedInterfaceAddress = selectedLanAddress,
                                                    onSelectInterface = handleSelectLanInterface,
                                                    participants = WatchPartyHostManager.participants,
                                                    embeddedInMenu = true
                                                )
                                            }
                                        } else null,
                                        infoContent = {
                                            VideoPlaybackStatsContent(
                                                active = showSettingsMenu && settingsMenuPage == PlayerSettingsPage.INFO,
                                                player = activePlayer,
                                                driveFileId = currentPlayingMovie.id,
                                                accessToken = accessToken,
                                                viewportSize = videoViewportSize,
                                                cinemaColorFilterActive = activeColorFilter != null,
                                                isGuestWatchParty = isGuestMode,
                                                fallbackTitle = currentPlayingMovie.title,
                                                showHeader = false,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        },
                                        maxHeight = windowedSettingsMaxHeight,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(bottom = 58.dp, end = 16.dp)
                                    )

                                    if (activePlayer != null) {

                                    SubtitleCanvasOverlay(
                                        cues = activePlayer.externalSubtitleCues,
                                        currentTimeMs = activePlayer.currentTimeMs,
                                        scalePercent = subtitleScalePercent,
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(bottom = if (controlsVisible) 72.dp else 24.dp, start = 16.dp, end = 16.dp)
                                    )

                                    val upcomingWindowedMovie = nextSequenceMovie
                                    if (upcomingWindowedMovie != null && !isNextSequenceDismissed) {
                                        SequenceUpNextOverlayCard(
                                            label = nextSequenceLabel,
                                            onPlayNow = {
                                                saveMovieProgress()
                                                activePlayer.release()
                                                currentPlayingMovie = upcomingWindowedMovie
                                            },
                                            onDismiss = {
                                                isNextSequenceDismissed = true
                                                nextSequenceMovie = null
                                            },
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(end = 16.dp, bottom = if (controlsVisible) 76.dp else 18.dp)
                                        )
                                        }
                                    }
                                }

                                if (!isMovieInitialOverlayActive) {
                                    val windowedTopRightDarkScrim = if (showPauseOverlay) 0.53f else 0f
                                    WatchPartyViewerNotificationOverlay(
                                        state = viewerNotificationState,
                                        player = activePlayer,
                                        viewportSize = videoViewportSize,
                                        darkScrimAlpha = windowedTopRightDarkScrim,
                                        topPadding = 14.dp,
                                        endPadding = 16.dp,
                                        fontSize = 13.sp,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .zIndex(12f)
                                    )
                                }
                            }
                            }
                        }

                        Spacer(modifier = Modifier.height(18.dp))

                        // ========================================================
                        // RICH IMDB DETAILS, RATING & CAST SECTION
                        // ========================================================
                        val hasRealGuestTitle = guestMeta.title.isNotBlank() &&
                            !WatchPartyMediaMetadata.isPlaceholderWatchPartyTitle(guestMeta.title)
                        val displayTitle = if (isGuestMode) {
                            if (hasRealGuestTitle) guestMeta.title else "Watch Party"
                        } else {
                            richDetails?.officialTitle?.ifBlank { currentPlayingMovie.title } ?: currentPlayingMovie.title
                        }
                        val displayYear = if (isGuestMode) {
                            guestMeta.releaseYear
                        } else {
                            richDetails?.releaseYear?.takeIf { it.isNotBlank() } ?: ""
                        }
                        val displayGenres = if (isGuestMode) {
                            guestMeta.genre
                        } else {
                            richDetails?.genres?.takeIf { it.isNotBlank() } ?: currentPlayingMovie.genres
                        }
                        val displayDirector = if (isGuestMode) {
                            guestMeta.director
                        } else {
                            richDetails?.director?.takeIf { it.isNotBlank() } ?: ""
                        }
                        val ratingVal = if (isGuestMode) guestMeta.imdbRating else (richDetails?.ratingValue ?: "")
                        val ratingCnt = if (isGuestMode) guestMeta.imdbVoteCount else (richDetails?.ratingCount ?: "")
                        val guestRuntimeMs = effectiveTotalDurationMs().takeIf { it > 0L } ?: guestMeta.durationMs
                        val displayRuntime = if (isGuestMode) {
                            if (guestRuntimeMs > 0L) {
                                val totalMins = (guestRuntimeMs / 60_000L).coerceAtLeast(1L)
                                val hrs = totalMins / 60L
                                val mins = totalMins % 60L
                                if (hrs > 0L) "${hrs}h ${mins}m" else "${mins}m"
                            } else {
                                ""
                            }
                        } else {
                            currentPlayingMovie.durationFormatted
                        }

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            // 1. Header & Rating Row
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = if (isGuestMode) "WATCH PARTY" else "NOW PLAYING",
                                    color = ClotubeStudioTokens.SoftIce,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.2.sp
                                )
                                Spacer(modifier = Modifier.height(4.dp))

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 30.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = displayTitle,
                                        color = Color.White,
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )

                                    if (ratingVal.isNotBlank()) {
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(3.dp),
                                                color = Color(0xFFF5C518)
                                            ) {
                                                Text(
                                                    text = "IMDb",
                                                    color = Color.Black,
                                                    fontWeight = FontWeight.Black,
                                                    fontSize = 10.sp,
                                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                )
                                            }
                                            Icon(
                                                imageVector = Icons.Rounded.Star,
                                                contentDescription = null,
                                                tint = Color(0xFFF5C518),
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "$ratingVal / 10",
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                style = ClotubeStudioTokens.TabularNumericStyle
                                            )
                                            if (ratingCnt.isNotBlank()) {
                                                Text(
                                                    text = "($ratingCnt)",
                                                    color = ClotubeStudioTokens.TextSecondary,
                                                    fontSize = 11.sp,
                                                    style = ClotubeStudioTokens.TabularNumericStyle
                                                )
                                            }
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(6.dp))
                                val metaParts = mutableListOf<String>()
                                if (displayRuntime.isNotBlank()) metaParts.add(displayRuntime)
                                if (displayYear.isNotBlank()) metaParts.add(displayYear)
                                if (displayGenres.isNotBlank()) metaParts.add(displayGenres)
                                if (metaParts.isNotEmpty()) {
                                    Text(
                                        text = metaParts.joinToString("  •  "),
                                        color = ClotubeStudioTokens.TextSecondary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }

                                Spacer(modifier = Modifier.height(4.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 18.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (displayDirector.isNotBlank()) {
                                        Text(
                                            text = "Directed by $displayDirector",
                                            color = Color(0xFF64748B),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Normal
                                        )
                                    }
                                }
                            }

                            // 2. About Movie Details (Directly on canvas, no border box)
                            Spacer(modifier = Modifier.height(14.dp))
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "About the Movie",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                val summary = if (isGuestMode) {
                                    guestMeta.plotSummary.takeIf { it.isNotBlank() }
                                } else {
                                    richDetails?.plotSummary?.takeIf { it.isNotBlank() }
                                }
                                val aboutState = when {
                                    summary != null -> summary
                                    isGuestMode && (isGuestEnrichingMeta || !hasRealGuestTitle) -> "__GUEST_LOADING__"
                                    !isGuestMode && isFetchingRichDetails -> "__LOADING__"
                                    else -> "__EMPTY__"
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 60.dp)
                                ) {
                                    Crossfade(
                                        targetState = aboutState,
                                        animationSpec = tween(200),
                                        label = "about_movie_crossfade"
                                    ) { state ->
                                        when (state) {
                                            "__GUEST_LOADING__" -> Text(
                                                text = "Loading movie details from host...",
                                                color = Color(0xFF64748B),
                                                fontSize = 12.sp
                                            )
                                            "__LOADING__" -> Text(
                                                text = "Fetching official details & synopsis from IMDb...",
                                                color = Color(0xFF64748B),
                                                fontSize = 12.sp
                                            )
                                            "__EMPTY__" -> Text(
                                                text = "No plot summary available for this title.",
                                                color = Color(0xFF64748B),
                                                fontSize = 12.sp
                                            )
                                            else -> Text(
                                                text = state,
                                                color = Color(0xFFCBD5E1),
                                                fontSize = 13.sp,
                                                lineHeight = 20.sp,
                                                fontWeight = FontWeight.Normal
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(24.dp))
                        }
                        }
                    }

                    // RIGHT COLUMN: Full-height docked Watch Party Chat (Viewer) or spring slide-down Movies rail + Chat (Host/Solo)
                    if (isGuestMode) {
                        Box(
                            modifier = Modifier
                                .weight(0.32f)
                                .fillMaxHeight()
                        ) {
                            WatchPartyChatDrawer(
                                visible = WatchPartyChatManager.isDrawerOpen,
                                isDocked = true,
                                showHostClosedModal = false,
                                hasActiveVideo = true,
                                currentMoviePosMsProvider = effectiveCurrentTimeMs,
                                onOpenHostPanel = { WatchPartyChatManager.isHostPanelOpen = true },
                                onClose = { WatchPartyChatManager.closeDrawer() },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else {
                        val isHostChatOpen = isWatchPartyHostActive && WatchPartyChatManager.isDrawerOpen
                        var moviesTrayExpanded by remember { mutableStateOf(false) }
                        LaunchedEffect(isHostChatOpen) {
                            if (isHostChatOpen) moviesTrayExpanded = false
                        }
                        val hostChatPresence by animateFloatAsState(
                            targetValue = if (isHostChatOpen) 1f else 0f,
                            animationSpec = FluidMotionKit.SilkSpring,
                            label = "host_docked_chat_presence"
                        )
                        val moviesTrayWeight by animateFloatAsState(
                            targetValue = when {
                                !isHostChatOpen -> 1f
                                moviesTrayExpanded -> 0.36f
                                else -> 0.001f
                            },
                            animationSpec = FluidMotionKit.SilkSpring,
                            label = "host_movies_rail_weight"
                        )
                        val railDividerBrush = remember {
                            Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, Color(0x28FFFFFF), Color.Transparent)
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(0.32f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(if (isHostChatOpen) 8.dp else 0.dp)
                        ) {
                            if (isHostChatOpen || hostChatPresence > 0.01f) {
                                val chatWeight = (1f - moviesTrayWeight).coerceAtLeast(0.001f)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(if (isHostChatOpen) chatWeight else hostChatPresence.coerceAtLeast(0.001f))
                                ) {
                                    WatchPartyChatDrawer(
                                        visible = isHostChatOpen,
                                        isDocked = true,
                                        showHostClosedModal = false,
                                        hasActiveVideo = true,
                                        currentMoviePosMsProvider = effectiveCurrentTimeMs,
                                        onOpenHostPanel = { WatchPartyChatManager.isHostPanelOpen = true },
                                        onClose = { WatchPartyChatManager.closeDrawer() },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }

                            if (isHostChatOpen) {
                                // Compact peeking handle so the Host can pull Movies back up anytime without closing Chat.
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color(0x9910141E))
                                        .border(0.5.dp, Color(0x1FFFFFFF), RoundedCornerShape(12.dp))
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable { moviesTrayExpanded = !moviesTrayExpanded }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "Movies in the Drive",
                                            color = Color(0xFFE2E8F0),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "${allMovies.size}",
                                            color = ClotubeStudioTokens.TextMuted,
                                            fontSize = 10.sp,
                                            style = ClotubeStudioTokens.TabularNumericStyle
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Text(
                                            text = if (moviesTrayExpanded) "Hide" else "Show Movies",
                                            color = ClotubeStudioTokens.SoftIce,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Icon(
                                            imageVector = if (moviesTrayExpanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                                            contentDescription = if (moviesTrayExpanded) "Collapse Movies list" else "Expand Movies list",
                                            tint = ClotubeStudioTokens.SoftIce,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(moviesTrayWeight.coerceAtLeast(0.001f))
                                    .graphicsLayer {
                                        val p = if (isHostChatOpen && !moviesTrayExpanded) 0f else 1f
                                        translationY = if (isHostChatOpen && !moviesTrayExpanded) 24f * density else 0f
                                        alpha = if (isHostChatOpen && !moviesTrayExpanded) 0f else p
                                    }
                            ) {
                            if (!isHostChatOpen || moviesTrayExpanded || moviesTrayWeight > 0.08f) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 14.dp, vertical = if (isHostChatOpen) 6.dp else 16.dp)
                            ) {
                                if (!isHostChatOpen) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "UP NEXT",
                                            color = ClotubeStudioTokens.SoftIce,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 1.4.sp
                                        )
                                        Text(
                                            text = "Movies in the Drive",
                                            color = Color.White,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = (-0.2).sp
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Color(0x17FFFFFF))
                                            .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(999.dp))
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "${allMovies.size} titles",
                                            color = ClotubeStudioTokens.TextSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            style = ClotubeStudioTokens.TabularNumericStyle
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(12.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(railDividerBrush)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                }

                                // Scrollable Liquid Glass Movie List
                                val playlistListState = rememberLazyListState()
                                LazyColumn(
                                    state = playlistListState,
                                    contentPadding = PaddingValues(vertical = 2.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(
                                        items = allMovies,
                                        key = { it.id },
                                        contentType = { "playlist_movie_row" }
                                    ) { movie ->
                                        val isSelected = movie.id == currentPlayingMovie.id
                                        val interactionSource = remember { MutableInteractionSource() }
                                        val isHovered by interactionSource.collectIsHoveredAsState()
                                        val isPressed by interactionSource.collectIsPressedAsState()

                                        val rowScale by animateFloatAsState(
                                            targetValue = when {
                                                isPressed -> 0.982f
                                                isHovered -> 1.012f
                                                else -> 1.0f
                                            },
                                            animationSpec = if (isPressed) FluidMotionKit.TactilePress else FluidMotionKit.SilkSpring,
                                            label = "movie_rail_row_scale"
                                        )
                                        val rowBorderColor by animateColorAsState(
                                            targetValue = when {
                                                isSelected -> Color(0x6693C5FD)
                                                isHovered -> Color(0x2BFFFFFF)
                                                else -> Color(0x10FFFFFF)
                                            },
                                            animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                                            label = "movie_rail_row_border"
                                        )
                                        val activeIndicatorAlpha by animateFloatAsState(
                                            targetValue = if (isSelected) 1f else 0f,
                                            animationSpec = tween(durationMillis = 200, easing = FluidMotionKit.CinemaDecel),
                                            label = "movie_rail_active_bar"
                                        )

                                        val watchlistStatus = if (isGuestMode) null else remember(movie.id, movie.title, userEmail, watchlistRevision) {
                                            DesktopWatchlistManager.getStatusForMedia(userEmail, movie.title, movie.id)
                                        }
                                        val isHistoryWatched = if (isGuestMode) false else remember(movie.id, userEmail, historyRevision) {
                                            DesktopWatchHistoryManager.isEpisodeWatched(userEmail, movie.id)
                                        }
                                        val isExplicitlyRemoved = if (isGuestMode) true else remember(movie.id, movie.title, userEmail, watchlistRevision) {
                                            DesktopWatchlistManager.isExplicitlyRemovedFromWatchlist(userEmail, movie.title, movie.id)
                                        }
                                        val isMovieWatched = watchlistStatus == WatchlistStatus.WATCHED ||
                                            (watchlistStatus == null && !isExplicitlyRemoved && isHistoryWatched)

                                        val mediaItem = remember(movie.id, movie.title, movie.thumbnailUrl) {
                                            DesktopMediaItem(
                                                id = movie.id,
                                                title = movie.title,
                                                thumbnailUrl = movie.thumbnailUrl,
                                                isSeries = false
                                            )
                                        }

                                        val rowShape = remember { RoundedCornerShape(12.dp) }
                                        val selectedBrush = remember {
                                            Brush.linearGradient(
                                                colors = listOf(Color(0x335B9BF8), Color(0x1493C5FD))
                                            )
                                        }

                                        MediaCardContextMenuBox(
                                            item = mediaItem,
                                            userEmail = userEmail,
                                            accessToken = accessToken
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .scrollTransitionItem(
                                                        listState = playlistListState,
                                                        itemKey = movie.id,
                                                        minScale = 0.97f,
                                                        minAlpha = 0.65f,
                                                        maxParallaxDp = 4f
                                                    )
                                                    .graphicsLayer {
                                                        scaleX = rowScale
                                                        scaleY = rowScale
                                                    }
                                                    .clip(rowShape)
                                                    .then(
                                                        if (isSelected) {
                                                            Modifier.background(selectedBrush)
                                                        } else {
                                                            Modifier.background(
                                                                if (isHovered) Color(0x1AFFFFFF) else Color(0x0BFFFFFF)
                                                            )
                                                        }
                                                    )
                                                    .border(1.dp, rowBorderColor, rowShape)
                                                    .clickable(
                                                        interactionSource = interactionSource,
                                                        indication = null
                                                    ) {
                                                        if (movie.id != currentPlayingMovie.id) {
                                                            saveMovieProgress()
                                                            activePlayer?.release()
                                                            player = null
                                                            currentPlayingMovie = movie
                                                        }
                                                    }
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                            ) {
                                                // Fixed-position active indicator pill (zero horizontal layout shift)
                                                Box(
                                                    modifier = Modifier
                                                        .align(Alignment.CenterStart)
                                                        .padding(start = 3.dp)
                                                        .width(3.dp)
                                                        .height(24.dp)
                                                        .graphicsLayer { alpha = activeIndicatorAlpha }
                                                        .clip(RoundedCornerShape(999.dp))
                                                        .background(ClotubeStudioTokens.CinemaCobalt)
                                                )

                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    // Movie Thumbnail Box
                                                    Box(
                                                        modifier = Modifier
                                                            .width(78.dp)
                                                            .height(48.dp)
                                                            .clip(RoundedCornerShape(9.dp))
                                                            .background(ClotubeStudioTokens.RecessedChrome)
                                                            .border(1.dp, Color(0x21FFFFFF), RoundedCornerShape(9.dp))
                                                    ) {
                                                        val railThumbBitmap = rememberCanonicalArtwork(
                                                            canonicalKey = DesktopCanonicalImageCache.moviePosterKey(movie.id),
                                                            candidateUrl = movie.thumbnailUrl.orEmpty(),
                                                            accessToken = accessToken,
                                                            deferLoad = playlistListState.isScrollInProgress,
                                                            allowSyncDiskRead = false
                                                        )
                                                        if (railThumbBitmap != null) {
                                                            Image(
                                                                bitmap = railThumbBitmap,
                                                                contentDescription = movie.title,
                                                                contentScale = ContentScale.Crop,
                                                                modifier = Modifier.fillMaxSize()
                                                            )
                                                        } else {
                                                            val monogram = remember(movie.title) {
                                                                movie.title.trim().take(2).uppercase().ifBlank { "MV" }
                                                            }
                                                            Box(
                                                                modifier = Modifier
                                                                    .fillMaxSize()
                                                                    .background(
                                                                        Brush.verticalGradient(
                                                                            listOf(Color(0xFF192234), Color(0xFF0C1018))
                                                                        )
                                                                    ),
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                Text(
                                                                    text = monogram,
                                                                    color = ClotubeStudioTokens.TextSecondary,
                                                                    fontSize = 13.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    letterSpacing = 0.8.sp
                                                                )
                                                            }
                                                        }
                                                    }

                                                    Spacer(modifier = Modifier.width(12.dp))

                                                    // Title & Info
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = movie.title,
                                                            color = if (isSelected || isHovered) Color.White else Color(0xFFE2E8F0),
                                                            fontSize = 13.sp,
                                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Spacer(modifier = Modifier.height(2.dp))
                                                        Text(
                                                            text = "${movie.genres}  • ${movie.durationFormatted}",
                                                            color = if (isSelected) ClotubeStudioTokens.SoftIce.copy(alpha = 0.85f) else ClotubeStudioTokens.TextSecondary,
                                                            fontSize = 11.sp,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            style = ClotubeStudioTokens.TabularNumericStyle
                                                        )
                                                    }

                                                    Spacer(modifier = Modifier.width(10.dp))

                                                    Box(
                                                        modifier = Modifier.size(22.dp),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        when {
                                                            isSelected -> {
                                                                Icon(
                                                                    imageVector = Icons.Rounded.GraphicEq,
                                                                    contentDescription = "Now Playing",
                                                                    tint = ClotubeStudioTokens.SoftIce,
                                                                    modifier = Modifier.size(18.dp)
                                                                )
                                                            }
                                                            isMovieWatched -> {
                                                                Icon(
                                                                    imageVector = Icons.Rounded.CheckCircle,
                                                                    contentDescription = "Watched",
                                                                    tint = Color(0xFF10B981),
                                                                    modifier = Modifier.size(19.dp)
                                                                )
                                                            }
                                                            watchlistStatus == WatchlistStatus.WATCH_LATER -> {
                                                                Icon(
                                                                    imageVector = Icons.Rounded.Bookmark,
                                                                    contentDescription = "Watch Later",
                                                                    tint = ClotubeStudioTokens.CinemaCobalt,
                                                                    modifier = Modifier.size(19.dp)
                                                                )
                                                            }
                                                            watchlistStatus == WatchlistStatus.REWATCH -> {
                                                                Icon(
                                                                    imageVector = Icons.Rounded.Replay,
                                                                    contentDescription = "Rewatch",
                                                                    tint = ClotubeStudioTokens.SoftIce,
                                                                    modifier = Modifier.size(19.dp)
                                                                )
                                                            }
                                                            else -> {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .size(17.dp)
                                                                        .clip(CircleShape)
                                                                        .border(1.5.dp, Color(0x33FFFFFF), CircleShape)
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            }
                            }
                        }
                    }
                }
            }
        }

        SubtitleScaleOsdBadge(
            scalePercent = subtitleScalePercent,
            visible = showSubtitleScaleOsd,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 28.dp, end = 32.dp)
        )
    }
}

/**
 * Compact Studio Obsidian Chat toggle button shared by Movie player, Series player,
 * and non-player Library views so Chat always sits cleanly at the top-right without
 * obstructing the video viewport center-right edge.
 */
@Composable
internal fun PlayerTopRightChatButton(
    isCompact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val unreadCount = WatchPartyChatManager.unreadCount
    val isDrawerOpen = WatchPartyChatManager.isDrawerOpen
    val isActive = WatchPartyChatManager.isConnected || WatchPartyChatManager.isHosting
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val bgColor = when {
        isDrawerOpen -> Color(0xE6182A46)
        isHovered -> Color(0xF0151D2B)
        else -> Color(0xD60E131C)
    }
    val borderColor = when {
        isDrawerOpen || (unreadCount > 0 && !isDrawerOpen) -> ClotubeStudioTokens.CinemaCobalt
        isHovered -> Color(0x55FFFFFF)
        else -> Color(0x2EFFFFFF)
    }
    val fgColor = if (isDrawerOpen || unreadCount > 0) ClotubeStudioTokens.SoftIce else Color(0xFFE2E8F0)

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                if (isDrawerOpen) {
                    WatchPartyChatManager.closeDrawer()
                } else {
                    WatchPartyChatManager.openDrawer()
                }
            }
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (isCompact) 10.dp else 12.dp,
                vertical = if (isCompact) 5.dp else 6.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (isDrawerOpen || unreadCount > 0) {
                    Icons.Rounded.ChatBubble
                } else {
                    Icons.Rounded.ChatBubbleOutline
                },
                contentDescription = "Toggle Watch Party Chat",
                tint = fgColor,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = "Chat",
                color = fgColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            when {
                unreadCount > 0 && !isDrawerOpen -> {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 17.dp)
                            .height(17.dp)
                            .clip(CircleShape)
                            .background(ClotubeStudioTokens.CinemaCobalt)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (unreadCount > 99) "99+" else "$unreadCount",
                            color = Color.White,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            style = ClotubeStudioTokens.TabularNumericStyle,
                            maxLines = 1
                        )
                    }
                }
                isActive -> {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF34D399))
                    )
                }
            }
        }
    }
}

// ========================================================
// SEEK FEEDBACK BADGE (-10s / +10s CINEMA GLASS OVERLAY)
// ========================================================
@Composable
private fun SeekFeedbackIndicator(
    direction: SeekFeedbackDirection,
    visible: Boolean,
    trigger: Int = 0,
    modifier: Modifier = Modifier
) {
    val directionSign = if (direction == SeekFeedbackDirection.REWIND) -1f else 1f
    val (kfScale, kfOffsetX, kfAlpha) = rememberKeyframeBadgeState(
        trigger = if (visible) trigger else 0,
        directionSign = directionSign,
        nudgeDp = 14f,
        durationMs = 560
    )

    if (visible || kfAlpha > 0.01f) {
        Box(
            modifier = modifier.graphicsLayer {
                scaleX = kfScale
                scaleY = kfScale
                translationX = kfOffsetX * density
                alpha = kfAlpha.coerceIn(0f, 1f)
            }
        ) {
            Surface(
                shape = CircleShape,
                color = Color(0xB80C111C),
                border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                elevation = 12.dp
            ) {
                Column(
                    modifier = Modifier
                        .size(76.dp)
                        .padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = if (direction == SeekFeedbackDirection.REWIND) Icons.Default.FastRewind else Icons.Default.FastForward,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.CinemaCobalt,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val seekSec = DesktopAppSettings.state.seekStepSeconds
                    Text(
                        text = if (direction == SeekFeedbackDirection.REWIND) "-$seekSec" else "+$seekSec",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        style = ClotubeStudioTokens.TabularNumericStyle
                    )
                }
            }
        }
    }
}

// ========================================================
// IN-PLAYER FLOATING SETTINGS MENU (UPWARD POPUP REPLACEMENT)
// ========================================================
@Composable
private fun InPlayerSettingsPopup(
    activePopup: PlayerPopupType,
    player: VideoPlayer,
    currentSubtitleId: Int,
    currentAudioId: Int,
    currentSpeed: Float,
    onSelectSubtitle: (Int) -> Unit,
    onSelectAudio: (Int) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    // 1. Content buffer to ensure full layout renders throughout the funnel-down animation
    var cachedPopupType by remember { mutableStateOf(PlayerPopupType.SUBTITLES) }
    if (activePopup != PlayerPopupType.NONE) {
        cachedPopupType = activePopup
    }
    val displayType = if (activePopup != PlayerPopupType.NONE) activePopup else cachedPopupType

    // 2. Dynamic horizontal anchor matching the physical location of each transport button
    val transformOrigin = remember(displayType) {
        when (displayType) {
            PlayerPopupType.SUBTITLES -> TransformOrigin(0.32f, 1.0f)
            PlayerPopupType.AUDIO     -> TransformOrigin(0.58f, 1.0f)
            PlayerPopupType.SPEED     -> TransformOrigin(0.82f, 1.0f)
            PlayerPopupType.NONE      -> TransformOrigin(0.82f, 1.0f)
        }
    }

    // 3. Fluid Pop-Up & Funnel-Down Animation
    AnimatedVisibility(
        visible = activePopup != PlayerPopupType.NONE,
        enter = scaleIn(
            initialScale = 0.12f,
            transformOrigin = transformOrigin,
            animationSpec = tween(
                durationMillis = 240,
                easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
            )
        ) + fadeIn(
            animationSpec = tween(durationMillis = 160)
        ),
        exit = scaleOut(
            targetScale = 0.08f,
            transformOrigin = transformOrigin,
            animationSpec = tween(
                durationMillis = 190,
                easing = FastOutLinearInEasing
            )
        ) + fadeOut(
            animationSpec = tween(durationMillis = 150)
        ),
        modifier = modifier
    ) {
        Card(
            shape = RoundedCornerShape(12.dp),
            backgroundColor = Color(0xF20F1420),
            border = null,
            elevation = 16.dp,
            modifier = Modifier
                .widthIn(min = 220.dp, max = 290.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { /* Consume clicks to prevent dismissing overlay */ }
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                when (displayType) {
                    PlayerPopupType.SUBTITLES -> {
                        Text(
                            text = "SUBTITLES",
                            color = Color(0xFF64748B),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )

                        // 1. Add External Subtitle File (VLC Action)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    com.clotube.desktop.ui.utils.SubtitleFilePicker.openSubtitleDialog { path ->
                                        if (player.loadExternalSubtitle(path)) {
                                            onSelectSubtitle(-99)
                                        }
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Add Subtitle File",
                                tint = ClotubeStudioTokens.CinemaCobalt,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Add Subtitle File...",
                                color = ClotubeStudioTokens.CinemaCobalt,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Divider(color = Color(0xFF1E2638), modifier = Modifier.padding(vertical = 4.dp))

                        // 2. Active External Subtitle Entry (if loaded)
                        player.externalSubtitleName?.let { extName ->
                            MenuOptionItem(
                                label = "[External] $extName",
                                isSelected = currentSubtitleId == -99,
                                onClick = {
                                    onSelectSubtitle(-99)
                                }
                            )
                        }

                        // 3. Subtitles Off Option
                        MenuOptionItem(
                            label = "Subtitles Off",
                            isSelected = currentSubtitleId == -1,
                            onClick = {
                                onSelectSubtitle(-1)
                            }
                        )

                        // 4. Embedded Streams from Media Container
                        val spuTracks = player.getSubtitleTracks()
                        spuTracks.filter { it.first != -1 }.forEach { track ->
                            MenuOptionItem(
                                label = track.second,
                                isSelected = currentSubtitleId == track.first,
                                onClick = {
                                    onSelectSubtitle(track.first)
                                }
                            )
                        }
                    }

                    PlayerPopupType.AUDIO -> {
                        Text(
                            text = "AUDIO TRACK",
                            color = Color(0xFF64748B),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )

                        val audioTracks = player.getAudioTracks()
                        if (audioTracks.isEmpty()) {
                            MenuOptionItem(
                                label = "Default Audio",
                                isSelected = true,
                                onClick = onDismiss
                            )
                        } else {
                            audioTracks.forEach { track ->
                                MenuOptionItem(
                                    label = track.second,
                                    isSelected = track.first == currentAudioId,
                                    onClick = { onSelectAudio(track.first) }
                                )
                            }
                        }
                    }

                    PlayerPopupType.SPEED -> {
                        Text(
                            text = "PLAYBACK SPEED",
                            color = Color(0xFF64748B),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )

                        listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                            MenuOptionItem(
                                label = "${speed}x" + if (speed == 1.0f) " (Normal)" else "",
                                isSelected = currentSpeed == speed,
                                onClick = { onSelectSpeed(speed) }
                            )
                        }
                    }

                    PlayerPopupType.NONE -> {}
                }
            }
        }
    }
}

@Composable
private fun MenuOptionItem(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .background(if (isSelected) Color(0xFF132238) else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = if (isSelected) ClotubeStudioTokens.CinemaCobalt else Color.White,
            fontSize = 13.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        if (isSelected) {
            Text(
                text = "✓",
                color = ClotubeStudioTokens.CinemaCobalt,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
}

// ========================================================
// SLICK SLIDERS & TRANSPORT BAR
// ========================================================
@Composable
fun SlickVolumeSlider(
    volume: Int,
    onVolumeChange: (Int) -> Unit,
    onDragStateChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val currentOnVolumeChange by rememberUpdatedState(onVolumeChange)
    val currentOnDragStateChange by rememberUpdatedState(onDragStateChange)
    var isDragging by remember { mutableStateOf(false) }
    val volumeFraction = (volume / 100f).coerceIn(0f, 1f)

    DisposableEffect(Unit) {
        onDispose {
            if (isDragging) currentOnDragStateChange(false)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .width(80.dp)
            .height(26.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    isDragging = true
                    currentOnDragStateChange(true)
                    val width = size.width.toFloat()
                    if (width > 0f) {
                        val frac = (down.position.x / width).coerceIn(0f, 1f)
                        currentOnVolumeChange((frac * 100).roundToInt())
                    }

                    val pointerId = down.id
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) {
                                change.consume()
                                if (width > 0f) {
                                    val frac = (change.position.x / width).coerceIn(0f, 1f)
                                    currentOnVolumeChange((frac * 100).roundToInt())
                                }
                                break
                            } else {
                                change.consume()
                                if (width > 0f) {
                                    val frac = (change.position.x / width).coerceIn(0f, 1f)
                                    currentOnVolumeChange((frac * 100).roundToInt())
                                }
                            }
                        }
                    } finally {
                        isDragging = false
                        currentOnDragStateChange(false)
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val density = LocalDensity.current
        val containerWidthPx = with(density) { maxWidth.toPx() }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0x33FFFFFF))
        )

        if (volumeFraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(volumeFraction)
                    .height(3.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(Color(0xFF2563EB), ClotubeStudioTokens.CinemaCobalt)
                        )
                    )
            )
        }

        val thumbSize = if (isDragging) 11.dp else 9.dp
        Box(
            modifier = Modifier
                .offset {
                    val xPos = (volumeFraction * containerWidthPx) - with(density) { (thumbSize / 2).toPx() }
                    IntOffset(
                        xPos.roundToInt().coerceIn(
                            0,
                            (containerWidthPx - with(density) { thumbSize.toPx() }).roundToInt().coerceAtLeast(0)
                        ),
                        0
                    )
                }
                .size(thumbSize)
                .shadow(3.dp, CircleShape)
                .clip(CircleShape)
                .background(ClotubeStudioTokens.CinemaCobalt)
        )
    }
}

@Composable
private fun InteractivePlayerTimecode(
    player: VideoPlayer?,
    timeMsProvider: () -> Long,
    durationMsProvider: () -> Long,
    showRemainingTime: Boolean,
    onToggleRemainingTime: () -> Unit,
    modifier: Modifier = Modifier
) {
    val latestTimeMsProvider by rememberUpdatedState(timeMsProvider)
    val latestDurationMsProvider by rememberUpdatedState(durationMsProvider)

    val displayCurrentMs by remember(player) {
        derivedStateOf {
            val provided = latestTimeMsProvider()
            if (provided > 0L) provided else (player?.currentTimeMs ?: 0L)
        }
    }

    val displayDurationMs by remember(player) {
        derivedStateOf {
            val provided = latestDurationMsProvider()
            if (provided > 0L) provided else (player?.totalDurationMs ?: 0L)
        }
    }

    val hoverInteraction = remember { MutableInteractionSource() }
    val isHovered by hoverInteraction.collectIsHoveredAsState()

    val rightSideText = if (showRemainingTime && displayDurationMs > 0L) {
        val remainingMs = (displayDurationMs - displayCurrentMs).coerceAtLeast(0L)
        "-${formatDuration(remainingMs)}"
    } else {
        formatDuration(displayDurationMs)
    }

    val timecodeStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (isHovered) Color(0x1FFFFFFF) else Color.Transparent)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = hoverInteraction,
                indication = null,
                onClick = onToggleRemainingTime
            )
            .padding(horizontal = 6.dp, vertical = 3.dp)
    ) {
        NumericRollingText(
            text = formatDuration(displayCurrentMs),
            color = Color(0xFFE2E8F0),
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            style = timecodeStyle
        )
        Text(
            text = " / ",
            color = Color(0xFF64748B),
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            style = timecodeStyle,
            maxLines = 1
        )
        NumericRollingText(
            text = rightSideText,
            color = if (showRemainingTime) ClotubeStudioTokens.SoftIce else Color(0xFFCBD5E1),
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            style = timecodeStyle,
            countsDown = showRemainingTime
        )
    }
}

@Composable
private fun IsolatedPlayerScrubber(
    player: VideoPlayer?,
    timeMsProvider: () -> Long,
    durationMsProvider: () -> Long,
    onScrubbingStateChange: ((Boolean) -> Unit)? = null,
    onSeek: ((Long) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val currentPlayer by rememberUpdatedState(player)
    val currentTimeProvider by rememberUpdatedState(timeMsProvider)
    val currentDurationProvider by rememberUpdatedState(durationMsProvider)
    val currentOnScrubbingStateChange by rememberUpdatedState(onScrubbingStateChange)
    val currentOnSeek by rememberUpdatedState(onSeek)

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubProgress by remember { mutableFloatStateOf(0f) }
    var isTimelineHovered by remember { mutableStateOf(false) }
    var hoverFraction by remember { mutableFloatStateOf(0f) }
    var optimisticSeekMs by remember(player?.boundMediaId) { mutableLongStateOf(-1L) }
    var optimisticSetAtMs by remember(player?.boundMediaId) { mutableLongStateOf(0L) }
    val density = LocalDensity.current

    // Clear optimistic seek lock once player catches up or timeout elapses (6s, or 8s while buffering)
    LaunchedEffect(optimisticSeekMs) {
        val targetMs = optimisticSeekMs
        if (targetMs < 0L) return@LaunchedEffect
        while (isActive && optimisticSeekMs == targetMs) {
            val elapsed = System.currentTimeMillis() - optimisticSetAtMs
            val maxWaitMs = if (currentPlayer?.isBuffering == true) 8000L else 6000L
            val curTime = currentTimeProvider().let { t ->
                if (t > 0L) t else (currentPlayer?.currentTimeMs ?: 0L)
            }
            if (kotlin.math.abs(curTime - targetMs) <= 2500L || elapsed > maxWaitMs) {
                optimisticSeekMs = -1L
                break
            }
            delay(100L)
        }
    }

    val rawFraction by remember {
        derivedStateOf {
            val totalDur = currentDurationProvider().let { d ->
                if (d > 0L) d else (currentPlayer?.totalDurationMs ?: 0L)
            }
            if (totalDur > 0L) {
                val maxWaitMs = if (currentPlayer?.isBuffering == true) 8000L else 6000L
                val effTime = if (optimisticSeekMs >= 0L && (System.currentTimeMillis() - optimisticSetAtMs) <= maxWaitMs) {
                    optimisticSeekMs
                } else {
                    currentTimeProvider().let { t ->
                        if (t > 0L) t else (currentPlayer?.currentTimeMs ?: 0L)
                    }
                }
                (effTime.toFloat() / totalDur.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
        }
    }

    val currentFraction = if (isScrubbing) scrubProgress.coerceIn(0f, 1f) else rawFraction

    val trackHeight by animateDpAsState(
        targetValue = if (isTimelineHovered || isScrubbing) 6.dp else 3.5.dp,
        animationSpec = FluidMotionKit.SilkSpringDp,
        label = "scrubber_track_height"
    )

    val thumbSize by animateDpAsState(
        targetValue = when {
            isScrubbing -> 16.dp
            isTimelineHovered -> 13.dp
            else -> 9.dp
        },
        animationSpec = FluidMotionKit.SilkSpringDp,
        label = "scrubber_thumb_size"
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp)
    ) {
        val containerWidthPx = with(density) { maxWidth.toPx() }
        val thumbRadiusPx = with(density) { (thumbSize / 2).toPx() }
        val totalDuration = currentDurationProvider().let { d ->
            if (d > 0L) d else (currentPlayer?.totalDurationMs ?: 0L)
        }
        val isSeekable = totalDuration > 0L

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerHoverIcon(if (isSeekable) PointerIcon.Hand else PointerIcon.Default)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            when (event.type) {
                                PointerEventType.Enter, PointerEventType.Move -> {
                                    isTimelineHovered = true
                                    val x = event.changes.firstOrNull()?.position?.x ?: 0f
                                    hoverFraction = (x / size.width.toFloat()).coerceIn(0f, 1f)
                                }
                                PointerEventType.Exit -> {
                                    isTimelineHovered = false
                                }
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val initialFraction = (down.position.x / width).coerceIn(0f, 1f)
                        isScrubbing = true
                        scrubProgress = initialFraction
                        hoverFraction = initialFraction
                        currentOnScrubbingStateChange?.invoke(true)

                        val pointerId = down.id
                        var finalFraction = initialFraction
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            finalFraction = (change.position.x / width).coerceIn(0f, 1f)
                            hoverFraction = finalFraction
                            if (!change.pressed) {
                                change.consume()
                                break
                            } else {
                                change.consume()
                                scrubProgress = finalFraction
                            }
                        }

                        scrubProgress = finalFraction
                        hoverFraction = finalFraction
                        isScrubbing = false
                        currentOnScrubbingStateChange?.invoke(false)

                        val totalDur = currentDurationProvider().let { d ->
                            if (d > 0L) d else (currentPlayer?.totalDurationMs ?: 0L)
                        }
                        if (totalDur > 0L) {
                            val targetMs = (finalFraction * totalDur).toLong()
                            optimisticSeekMs = targetMs
                            optimisticSetAtMs = System.currentTimeMillis()
                            val seekHandler = currentOnSeek
                            if (seekHandler != null) {
                                seekHandler(targetMs)
                            } else {
                                currentPlayer?.seekToTime(targetMs, isUserScrub = true, exact = false)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.CenterStart
        ) {
            // Background Track
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0x33FFFFFF))
            )

            // Hover Preview Buffer Line
            if (isTimelineHovered && !isScrubbing) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(hoverFraction)
                        .height(trackHeight)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0x3394A3B8))
                )
            }

            // Active Progress Track
            if (currentFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(currentFraction.coerceIn(0.001f, 1f))
                        .height(trackHeight)
                        .clip(RoundedCornerShape(3.dp))
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(Color(0xFF2563EB), ClotubeStudioTokens.CinemaCobalt)
                            )
                        )
                )
            }

            // Scrubber Thumb
            Box(
                modifier = Modifier
                    .offset {
                        val xPos = (currentFraction * containerWidthPx) - thumbRadiusPx
                        IntOffset(
                            xPos.toInt().coerceIn(0, (containerWidthPx - (thumbRadiusPx * 2)).toInt().coerceAtLeast(0)),
                            0
                        )
                    }
                    .size(thumbSize)
                    .shadow(4.dp, CircleShape, spotColor = Color(0x66000000))
                    .clip(CircleShape)
                    .background(ClotubeStudioTokens.CinemaCobalt)
            )

            // Floating Magnetic Timecode Tooltip Bubble
            if ((isTimelineHovered || isScrubbing) && totalDuration > 0L) {
                val previewFraction = if (isScrubbing) currentFraction else hoverFraction
                val previewTimeMs = (previewFraction * totalDuration).toLong()
                val tooltipWidthPx = with(density) { 62.dp.toPx() }
                val tooltipOffsetXPx = (previewFraction * containerWidthPx) - (tooltipWidthPx / 2f)

                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = tooltipOffsetXPx.toInt().coerceIn(0, (containerWidthPx - tooltipWidthPx).toInt().coerceAtLeast(0)),
                                y = with(density) { (-28).dp.roundToPx() }
                            )
                        }
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xE60D121C))
                        .border(1.dp, Color(0xFF222B3D), RoundedCornerShape(5.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = formatDuration(previewTimeMs),
                        color = Color(0xFFE2E8F0),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        style = ClotubeStudioTokens.TabularNumericStyle
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomTransportBar(
    player: VideoPlayer?,
    timeMsProvider: () -> Long,
    durationMsProvider: () -> Long,
    showRemainingTime: Boolean,
    onToggleRemainingTime: () -> Unit,
    onScrubbingStateChange: (Boolean) -> Unit,
    isFullscreen: Boolean,
    isSettingsMenuOpen: Boolean,
    onToggleSettingsMenu: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onEnterPip: (() -> Unit)? = null,
    onSeek: ((Long) -> Unit)? = null,
    onSeekRelative: ((Long) -> Unit)? = null,
    isWatchPartyGuest: Boolean = false,
    onSyncPlayPause: ((wasPlaying: Boolean, posMs: Long) -> Unit)? = null,
    onResync: (() -> Unit)? = null,
    resyncConfirmed: Boolean = false,
    resyncTrigger: Int = 0,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier) {
        val isCompact = !isFullscreen && maxWidth < 540.dp
        val isUltraCompact = !isFullscreen && maxWidth < 400.dp

        Column(modifier = Modifier.fillMaxWidth()) {
            // Scrubber Bar
            IsolatedPlayerScrubber(
                player = player,
                timeMsProvider = timeMsProvider,
                durationMsProvider = durationMsProvider,
                onScrubbingStateChange = onScrubbingStateChange,
                onSeek = onSeek,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(2.dp))

            val seekSec = DesktopAppSettings.state.seekStepSeconds
            val stepMs = seekSec * 1000L

            @Composable
            fun renderLeftButtons(
                showVolumeSlider: Boolean,
                trailingContent: @Composable () -> Unit = {}
            ) {
                // Rewind Button
                FluidMovieTransportIconButton(
                    onClick = {
                        val totalMs = durationMsProvider()
                        if (totalMs > 0L) {
                            if (onSeekRelative != null) {
                                onSeekRelative(-stepMs)
                            } else if (onSeek != null) {
                                val newTime = (timeMsProvider() - stepMs).coerceIn(0L, totalMs)
                                onSeek(newTime)
                            } else {
                                player?.seekRelative(-stepMs)
                            }
                        }
                    },
                    icon = when (seekSec) {
                        5 -> Icons.Rounded.Replay5
                        30 -> Icons.Rounded.Replay30
                        else -> Icons.Rounded.Replay10
                    },
                    contentDescription = "Rewind ${seekSec}s",
                    size = 28.dp,
                    iconSize = 20.dp
                )

                // Tactile Play/Pause Button
                val playInteraction = remember { MutableInteractionSource() }
                val isPlayHovered by playInteraction.collectIsHoveredAsState()
                val isPlayPressed by playInteraction.collectIsPressedAsState()
                val playScale by animateFloatAsState(
                    targetValue = when {
                        isPlayPressed -> 0.88f
                        isPlayHovered -> 1.15f
                        else -> 1.0f
                    },
                    animationSpec = if (isPlayPressed) FluidMotionKit.TactilePress
                                    else FluidMotionKit.SilkSpring,
                    label = "play_btn_scale"
                )

                var playBounceTrigger by remember { mutableIntStateOf(0) }
                IconButton(
                    onClick = {
                        playBounceTrigger++
                        val p = player
                        if (p != null) {
                            val curPos = p.currentTimeMs
                            val targetPlay = p.togglePlayPauseAndReturnTarget(notifyCallback = false)
                            onSyncPlayPause?.invoke(targetPlay, curPos)
                        }
                    },
                    interactionSource = playInteraction,
                    modifier = Modifier
                        .size(32.dp)
                        .graphicsLayer {
                            scaleX = playScale
                            scaleY = playScale
                        }
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(
                        imageVector = if (player?.isPlaying == true) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play/Pause",
                        tint = Color.White,
                        modifier = Modifier
                            .size(24.dp)
                            .symbolBounce(playBounceTrigger, peakScale = 1.24f)
                    )
                }

                // Fast Forward Button
                FluidMovieTransportIconButton(
                    onClick = {
                        val totalMs = durationMsProvider()
                        if (totalMs > 0L) {
                            if (onSeekRelative != null) {
                                onSeekRelative(stepMs)
                            } else if (onSeek != null) {
                                val newTime = (timeMsProvider() + stepMs).coerceIn(0L, totalMs)
                                onSeek(newTime)
                            } else {
                                player?.seekRelative(stepMs)
                            }
                        }
                    },
                    icon = when (seekSec) {
                        5 -> Icons.Rounded.Forward5
                        30 -> Icons.Rounded.Forward30
                        else -> Icons.Rounded.Forward10
                    },
                    contentDescription = "Forward ${seekSec}s",
                    size = 28.dp,
                    iconSize = 20.dp
                )

                HoverRevealVolumeControl(
                    volume = player?.volume ?: 100,
                    isMuted = player?.isMuted == true,
                    showSlider = showVolumeSlider,
                    onToggleMute = {
                        val p = player
                        if (p != null) {
                            if (p.isMuted || p.volume == 0) {
                                p.setMuted(false)
                                if (p.volume == 0) p.setVolumeLevel(100)
                            } else {
                                p.setMuted(true)
                            }
                        }
                    },
                    sliderWidth = 80.dp,
                    iconSize = 28.dp,
                    iconGlyphSize = 19.dp,
                    sliderContent = { _, onDragStateChange ->
                        SlickVolumeSlider(
                            volume = if (player?.isMuted == true) 0 else (player?.volume ?: 100),
                            onVolumeChange = { newVol -> player?.setVolumeLevel(newVol) },
                            onDragStateChange = onDragStateChange
                        )
                    },
                    trailingContent = trailingContent
                )
            }

            @Composable
            fun renderRightButtons() {
                LiquidGlassPill(
                    modifier = Modifier.padding(horizontal = 0.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 4.dp else 6.dp)
                    ) {
                        // 1. Unified Settings Menu (Ambient, Captions, Audio, Speed, Watch Party, Info)
                        SettingsGearButton(
                            isOpen = isSettingsMenuOpen,
                            onClick = onToggleSettingsMenu,
                            size = 30.dp,
                            iconSize = 19.dp
                        )

                        // 2. Picture-in-Picture Toggle
                        if (onEnterPip != null) {
                            FluidMovieTransportIconButton(
                                onClick = onEnterPip,
                                icon = Icons.Rounded.PictureInPictureAlt,
                                contentDescription = "Picture in Picture",
                                size = 30.dp,
                                iconSize = 18.dp
                            )
                        }

                        // 3. Fullscreen Toggle
                        FluidMovieTransportIconButton(
                            onClick = onToggleFullscreen,
                            icon = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            contentDescription = "Toggle Fullscreen",
                            size = 30.dp,
                            iconSize = 20.dp
                        )
                    }
                }
            }

            if (isUltraCompact) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        renderLeftButtons(showVolumeSlider = false)
                    }
                    InteractivePlayerTimecode(
                        player = player,
                        timeMsProvider = timeMsProvider,
                        durationMsProvider = durationMsProvider,
                        showRemainingTime = showRemainingTime,
                        onToggleRemainingTime = onToggleRemainingTime
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)
                ) {
                    renderRightButtons()
                }
            } else {
                // Transport Controls Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Left Controls: [Rewind] -> [Play/Pause] -> [Forward] -> [Volume Group + Sliding Timecode]
                    Row(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 4.dp else 10.dp)
                    ) {
                        renderLeftButtons(
                            showVolumeSlider = !isUltraCompact,
                            trailingContent = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 10.dp),
                                    modifier = Modifier.padding(start = if (isCompact) 2.dp else 6.dp)
                                ) {
                                    InteractivePlayerTimecode(
                                        player = player,
                                        timeMsProvider = timeMsProvider,
                                        durationMsProvider = durationMsProvider,
                                        showRemainingTime = showRemainingTime,
                                        onToggleRemainingTime = onToggleRemainingTime
                                    )

                                    if (isWatchPartyGuest && onResync != null) {
                                        GuestResyncTransportPill(
                                            onClick = onResync,
                                            confirmed = resyncConfirmed,
                                            trigger = resyncTrigger
                                        )
                                    }
                                }
                            }
                        )
                    }

                    // Right Controls: [Ambient Mode] -> [Caption] -> [Audio Track] -> [Speed] -> [Fullscreen]
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 4.dp else 8.dp)
                    ) {
                        renderRightButtons()
                    }
                }
            }
        }
    }
}

@Composable
private fun GuestResyncTransportPill(
    onClick: () -> Unit,
    confirmed: Boolean,
    trigger: Int
) {
    val spinAngle = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        if (trigger > 0) {
            spinAngle.snapTo(0f)
            spinAngle.animateTo(
                targetValue = 360f,
                animationSpec = tween(durationMillis = 520, easing = LinearEasing)
            )
        }
    }

    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = when {
            confirmed -> Color(0x1F10B981)
            isHovered -> Color(0xFF1A2436)
            else -> Color(0xFF0F1420)
        },
        border = BorderStroke(
            1.dp,
            when {
                confirmed -> Color(0x6610B981)
                isHovered -> Color(0x8038BDF8)
                else -> Color(0xFF263248)
            }
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = if (confirmed) Icons.Rounded.Check else Icons.Rounded.Sync,
                contentDescription = "Resync with host",
                tint = if (confirmed) Color(0xFF34D399) else if (isHovered) Color(0xFF38BDF8) else Color(0xFFCBD5E1),
                modifier = Modifier
                    .size(13.dp)
                    .graphicsLayer { rotationZ = if (confirmed) 0f else spinAngle.value }
            )
            Text(
                text = if (confirmed) "Synced" else "Resync",
                color = if (confirmed) Color(0xFF6EE7B7) else if (isHovered) Color(0xFF38BDF8) else Color(0xFFCBD5E1),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * High-performance GPU-scaled transport icon button with silk spring physics.
 */
@Composable
private fun FluidMovieTransportIconButton(
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean = true,
    active: Boolean = false,
    size: androidx.compose.ui.unit.Dp = 28.dp,
    iconSize: androidx.compose.ui.unit.Dp = 18.dp,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    var bounceTrigger by remember { mutableIntStateOf(0) }

    val scale by animateFloatAsState(
        targetValue = when {
            !enabled -> 1.0f
            isPressed -> 0.90f
            isHovered -> 1.14f
            else -> 1.0f
        },
        animationSpec = if (isPressed) FluidMotionKit.TactilePress
                        else FluidMotionKit.SilkSpring,
        label = "transport_btn_scale"
    )

    IconButton(
        onClick = {
            bounceTrigger++
            onClick()
        },
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                !enabled -> Color(0xFF475569)
                active -> ClotubeStudioTokens.CinemaCobalt
                isHovered -> Color(0xFFF1F5F9)
                else -> ClotubeStudioTokens.TextSecondary
            },
            modifier = Modifier
                .size(iconSize)
                .symbolBounce(bounceTrigger, peakScale = 1.24f)
        )
    }
}

// ========================================================
// DESKTOP MEDIA ITEM OVERLOAD (FOR HOMESCREEN & NAVIGATION)
// ========================================================
@Composable
fun DesktopMoviePlayerScreen(
    initialMovie: DesktopMediaItem,
    allMovies: List<DesktopMediaItem> = emptyList(),
    accessToken: String,
    userEmail: String = "",
    viewerName: String = "",
    accountUsername: String = "",
    initialSeekMs: Long = 0L,
    onBack: () -> Unit,
    isFullscreen: Boolean = false,
    onFullscreenToggle: ((Boolean) -> Unit)? = null,
    onToggleFullscreen: (() -> Unit)? = null,
    reusedPlayer: VideoPlayer? = null,
    onEnterPip: ((DesktopMediaItem, VideoPlayer) -> Unit)? = null,
    onActivePlayerChanged: ((DesktopMediaItem, VideoPlayer?) -> Unit)? = null,
    isPlayerOwnedByPip: (VideoPlayer) -> Boolean = { false },
    modifier: Modifier = Modifier,
    fromContinueWatching: Boolean = false,
    initialDurationMs: Long = 0L,
    isGuestWatchParty: Boolean = false,
    guestStreamUrl: String = "",
    guestSyncUrl: String = "",
    guestSessionToken: String = "",
    reusedSyncController: WatchPartySyncController? = null,
    reusedWatchPartyMeta: WatchPartyMediaMetadata? = null,
    reusedWatchPartyBridge: WatchPartyCallbackBridge? = null,
    reusedFanOutBuffer: SharedFanOutBuffer? = null,
    reusedIsWatchPartyHost: Boolean = false,
    reusedHostShareUrl: String = "",
    reusedHostSyncUrl: String = "",
    reusedHostToken: String = "",
    reusedHostGuestCount: Int = 0,
    onWatchPartyStateForPip: ((WatchPartyPipSnapshot) -> Unit)? = null,
    onWatchPartyEndedByHost: ((reason: String) -> Unit)? = null
) {
    val port = remember { LocalStreamServer.serverPort }

    fun DesktopMediaItem.toMovieItem(): DesktopMovieItem {
        val totalSec = (durationMs / 1000).coerceAtLeast(0)
        val hrs = totalSec / 3600
        val mins = (totalSec % 3600) / 60
        val durFormatted = if (hrs > 0) "${hrs}h ${mins}m" else "${mins}m"
        val genresFormatted = genre.ifBlank { "Movie • Cinema" }
        val streamUrl = when {
            isGuestWatchParty && id == initialMovie.id && guestStreamUrl.isNotBlank() -> guestStreamUrl
            port > 0 && accessToken.isNotBlank() -> "http://127.0.0.1:$port/stream?id=$id&token=$accessToken"
            else -> ""
        }
        return DesktopMovieItem(
            id = id,
            title = title,
            durationFormatted = durFormatted,
            durationMs = durationMs.coerceAtLeast(0L),
            genres = genresFormatted,
            thumbnailUrl = thumbnailUrl,
            streamUrl = streamUrl
        )
    }

    val convertedInitial = remember(initialMovie.id, accessToken, port, isGuestWatchParty, guestStreamUrl) {
        initialMovie.toMovieItem()
    }
    val convertedAll = remember(allMovies, accessToken, port, isGuestWatchParty, guestStreamUrl) {
        allMovies.map { it.toMovieItem() }
    }

    DesktopMoviePlayerScreen(
        initialMovie = convertedInitial,
        allMovies = convertedAll,
        userEmail = userEmail,
        viewerName = viewerName,
        accountUsername = accountUsername,
        accessToken = accessToken,
        initialSeekMs = initialSeekMs,
        initialDurationMs = initialDurationMs,
        fromContinueWatching = fromContinueWatching,
        isGuestWatchParty = isGuestWatchParty,
        guestStreamUrl = guestStreamUrl,
        guestSyncUrl = guestSyncUrl,
        guestSessionToken = guestSessionToken,
        reusedSyncController = reusedSyncController,
        reusedWatchPartyMeta = reusedWatchPartyMeta,
        reusedWatchPartyBridge = reusedWatchPartyBridge,
        reusedFanOutBuffer = reusedFanOutBuffer,
        reusedIsWatchPartyHost = reusedIsWatchPartyHost,
        reusedHostShareUrl = reusedHostShareUrl,
        reusedHostSyncUrl = reusedHostSyncUrl,
        reusedHostToken = reusedHostToken,
        reusedHostGuestCount = reusedHostGuestCount,
        onWatchPartyStateForPip = onWatchPartyStateForPip,
        onWatchPartyEndedByHost = onWatchPartyEndedByHost,
        isFullscreen = isFullscreen,
        onToggleFullscreen = onToggleFullscreen ?: {
            if (onFullscreenToggle != null) {
                onFullscreenToggle(!isFullscreen)
            }
        },
        reusedPlayer = reusedPlayer,
        onEnterPip = onEnterPip?.let { pipCallback ->
            { handedOffItem, playerInstance ->
                val originalItem = when {
                    handedOffItem.id == initialMovie.id -> initialMovie
                    else -> allMovies.firstOrNull { it.id == handedOffItem.id } ?: handedOffItem
                }
                pipCallback(originalItem, playerInstance)
            }
        },
        onActivePlayerChanged = onActivePlayerChanged?.let { callback ->
            { mediaItem, playerInstance ->
                val originalItem = when {
                    mediaItem.id == initialMovie.id -> initialMovie
                    else -> allMovies.firstOrNull { it.id == mediaItem.id } ?: mediaItem
                }
                callback(originalItem, playerInstance)
            }
        },
        isPlayerOwnedByPip = isPlayerOwnedByPip,
        onBack = onBack
    )
}

private fun formatDuration(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format("%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}

internal fun parseWatchPartyWsEndpoint(syncUrl: String): Triple<String, Int, String>? {
    return try {
        val uri = URI(syncUrl.trim())
        if (!uri.scheme.equals("ws", ignoreCase = true)) return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        val port = uri.port
        if (port !in 1..65535) return null
        val path = uri.path?.takeIf { it.isNotBlank() } ?: WatchPartySyncController.SYNC_PATH
        Triple(host, port, path)
    } catch (_: Exception) {
        null
    }
}

internal fun copyWatchPartyTextToClipboard(text: String): Boolean {
    if (text.isBlank()) return false
    return try {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        true
    } catch (_: Throwable) {
        false
    }
}

@Composable
internal fun WatchTogetherJoinPanel(
    isActive: Boolean,
    shareUrl: String,
    syncUrl: String,
    sessionToken: String,
    guestCount: Int,
    statusText: String,
    onStopSharing: () -> Unit,
    onDismiss: () -> Unit,
    onStartSharing: (() -> Unit)? = null,
    isStarting: Boolean = false,
    errorText: String = "",
    onSyncAll: (() -> Int)? = null,
    availableInterfaces: List<LanShareServer.LanInterface> = emptyList(),
    selectedInterfaceAddress: String? = null,
    onSelectInterface: ((String?) -> Unit)? = null,
    participants: List<WatchPartySyncController.WatchPartyParticipant> = emptyList(),
    embeddedInMenu: Boolean = false,
    modifier: Modifier = Modifier
) {
    var copiedLabel by remember { mutableStateOf("") }
    var interfaceMenuExpanded by remember { mutableStateOf(false) }
    var showParticipants by remember { mutableStateOf(false) }
    var showConnectionDetails by remember { mutableStateOf(false) }
    var syncAllTrigger by remember { mutableIntStateOf(0) }
    var syncAllConfirmedCount by remember { mutableIntStateOf(-1) }
    var lastSyncAllClickMs by remember { mutableLongStateOf(0L) }
    val syncAllSpin = remember { Animatable(0f) }

    // Reset all transient expanded/feedback states whenever sharing stops so next session starts clean.
    LaunchedEffect(isActive) {
        if (!isActive) {
            copiedLabel = ""
            interfaceMenuExpanded = false
            showParticipants = false
            showConnectionDetails = false
            syncAllConfirmedCount = -1
        }
    }

    LaunchedEffect(copiedLabel) {
        if (copiedLabel.isNotEmpty()) {
            delay(1500L)
            copiedLabel = ""
        }
    }

    LaunchedEffect(syncAllTrigger) {
        if (syncAllTrigger > 0) {
            syncAllSpin.snapTo(0f)
            syncAllSpin.animateTo(
                targetValue = 360f,
                animationSpec = tween(durationMillis = 600, easing = LinearEasing)
            )
            delay(900L)
            syncAllConfirmedCount = -1
        }
    }

    WatchTogetherPanelShell(
        embeddedInMenu = embeddedInMenu,
        isActive = isActive,
        guestCount = guestCount,
        onDismiss = onDismiss,
        modifier = modifier
    ) {
            // State A — Minimized / Idle (!isActive): clean toggle row only
            if (!isActive) {
                val toggleRowInteraction = remember { MutableInteractionSource() }
                val isToggleRowHovered by toggleRowInteraction.collectIsHoveredAsState()

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isToggleRowHovered && !isStarting) ClotubeStudioTokens.ElevatedHover else Color.Transparent)
                            .clickable(
                                enabled = !isStarting && onStartSharing != null,
                                interactionSource = toggleRowInteraction,
                                indication = null
                            ) { onStartSharing?.invoke() }
                            .pointerHoverIcon(if (!isStarting && onStartSharing != null) PointerIcon.Hand else PointerIcon.Default)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Watch Together",
                                color = Color(0xFFF1F5F9),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (isStarting) "Starting..." else "Stream this video over LAN or Tailscale",
                                color = Color(0xFF64748B),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isStarting) {
                            PacedBufferingSpinner(
                                color = ClotubeStudioTokens.CinemaCobalt,
                                size = 14.dp
                            )
                        } else {
                            // Studio Obsidian pill toggle switch
                            Box(
                                modifier = Modifier
                                    .width(36.dp)
                                    .height(20.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF1E2638))
                                    .padding(2.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF94A3B8))
                                )
                            }
                        }
                    }

                    val displayedError = errorText.ifBlank { statusText }
                    if (displayedError.isNotBlank()) {
                        Text(
                            text = displayedError,
                            color = Color(0xFFFB7185),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 6.dp)
                        )
                    }

                    // Compact optional Host nickname input before starting Watch Together
                    var hostNick by remember { mutableStateOf(DesktopAppSettings.state.watchPartyNickname) }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "NICKNAME (OPTIONAL)",
                            color = Color(0xFF64748B),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.9.sp
                        )
                        androidx.compose.foundation.text.BasicTextField(
                            value = hostNick,
                            onValueChange = { raw ->
                                val trimmed = raw.take(WatchPartySyncController.MAX_VIEWER_NAME_CHARS)
                                hostNick = trimmed
                                DesktopAppSettings.update {
                                    copy(watchPartyNickname = WatchPartySyncController.sanitizeViewerName(trimmed, fallback = ""))
                                }
                            },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(
                                color = Color(0xFFE2E8F0),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(ClotubeStudioTokens.CinemaCobalt),
                            decorationBox = { innerTextField ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0x6607090E))
                                        .border(1.dp, Color(0x14FFFFFF), RoundedCornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (hostNick.isEmpty()) {
                                        Text(
                                            text = "Shown to viewers (defaults to username)",
                                            color = Color(0xFF526074),
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    innerTextField()
                                }
                            }
                        )
                    }
                }
            }

            // State B — Expanded / Active (isActive): adapter selector, invite link, details, actions
            if (isActive && onSelectInterface != null && availableInterfaces.isNotEmpty()) {
                val effectiveNic = selectedInterfaceAddress?.let { addr ->
                    availableInterfaces.firstOrNull { it.address == addr }
                } ?: availableInterfaces.firstOrNull()
                val nicKindLabel = effectiveNic?.kind?.let {
                    it.name.lowercase().replaceFirstChar { ch -> ch.uppercase() }
                } ?: "Auto"
                val nicAddress = effectiveNic?.address.orEmpty()
                val nicIcon = when (effectiveNic?.kind) {
                    LanShareServer.InterfaceKind.WIFI -> Icons.Rounded.Wifi
                    LanShareServer.InterfaceKind.TAILSCALE -> Icons.Rounded.VpnLock
                    LanShareServer.InterfaceKind.HOTSPOT -> Icons.Rounded.WifiTethering
                    else -> Icons.Rounded.Lan
                }
                val adapterRowInteraction = remember { MutableInteractionSource() }
                val isAdapterHovered by adapterRowInteraction.collectIsHoveredAsState()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isAdapterHovered) ClotubeStudioTokens.ElevatedHover else Color.Transparent)
                        .clickable(
                            interactionSource = adapterRowInteraction,
                            indication = null
                        ) { interfaceMenuExpanded = !interfaceMenuExpanded }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = nicIcon,
                            contentDescription = "Network Adapter",
                            tint = ClotubeStudioTokens.CinemaCobalt,
                            modifier = Modifier.size(16.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = if (selectedInterfaceAddress == null) "Auto ($nicKindLabel)" else nicKindLabel,
                                color = Color(0xFFE2E8F0),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (nicAddress.isNotBlank()) {
                                Text(
                                    text = nicAddress,
                                    color = Color(0xFF64748B),
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    style = ClotubeStudioTokens.TabularNumericStyle
                                )
                            }
                        }
                    }
                    Icon(
                        imageVector = if (interfaceMenuExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = Color(0xFF64748B),
                        modifier = Modifier.size(18.dp)
                    )
                }

                AnimatedVisibility(visible = interfaceMenuExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0x5507090E))
                            .padding(vertical = 4.dp)
                    ) {
                        val autoSelected = selectedInterfaceAddress == null
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    interfaceMenuExpanded = false
                                    onSelectInterface(null)
                                }
                                .pointerHoverIcon(PointerIcon.Hand)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Auto (Prefer Ethernet)",
                                color = if (autoSelected) Color.White else Color(0xFFCBD5E1),
                                fontSize = 12.sp,
                                fontWeight = if (autoSelected) FontWeight.SemiBold else FontWeight.Normal
                            )
                            if (autoSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Selected",
                                    tint = ClotubeStudioTokens.CinemaCobalt,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                        availableInterfaces.forEach { nic ->
                            val isSelected = selectedInterfaceAddress == nic.address
                            val kindLabel = nic.kind.name.lowercase().replaceFirstChar { it.uppercase() }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        interfaceMenuExpanded = false
                                        onSelectInterface(nic.address)
                                    }
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = kindLabel,
                                        color = if (isSelected) Color.White else Color(0xFFCBD5E1),
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                    Text(
                                        text = nic.address,
                                        color = Color(0xFF64748B),
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Selected",
                                        tint = ClotubeStudioTokens.CinemaCobalt,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color(0x14FFFFFF))
                )
            }

            // 4. Compact Single-Line Invite Link Strip + Collapsible Connection Details
            if (isActive && shareUrl.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "INVITE LINK",
                        color = Color(0xFF64748B),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0x6607090E),
                        border = BorderStroke(1.dp, Color(0x14FFFFFF)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = shareUrl,
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    if (copyWatchPartyTextToClipboard(shareUrl)) copiedLabel = "URL"
                                },
                                modifier = Modifier
                                    .size(26.dp)
                                    .pointerHoverIcon(PointerIcon.Hand)
                            ) {
                                Icon(
                                    imageVector = if (copiedLabel == "URL") Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy Invite Link",
                                    tint = if (copiedLabel == "URL") Color(0xFF10B981) else Color(0xFF94A3B8),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }

                    // Collapsible Participants List (Host + connected Viewers with role badges)
                    val participantCount = if (participants.isNotEmpty()) participants.size else (guestCount + 1)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showParticipants = !showParticipants }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Groups,
                                contentDescription = null,
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "People in Watch Party ($participantCount)",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                style = ClotubeStudioTokens.TabularNumericStyle
                            )
                        }
                        Icon(
                            imageVector = if (showParticipants) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = Color(0xFF64748B),
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    AnimatedVisibility(visible = showParticipants) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0x5507090E))
                                .heightIn(max = 152.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val displayedParticipants = if (participants.isNotEmpty()) {
                                participants
                            } else {
                                listOf(
                                    WatchPartySyncController.WatchPartyParticipant(
                                        peerId = WatchPartySyncController.ORIGIN_HOST,
                                        viewerName = WatchPartySyncController.DEFAULT_HOST_NAME,
                                        isHost = true
                                    )
                                )
                            }
                            displayedParticipants.forEach { member ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (member.isHost) Color(0x145B9BF8) else Color(0x0AFFFFFF))
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(if (member.isHost) ClotubeStudioTokens.CinemaCobalt else Color(0xFF10B981))
                                        )
                                        Text(
                                            text = member.viewerName,
                                            color = if (member.isHost) Color(0xFFF1F5F9) else Color(0xFFCBD5E1),
                                            fontSize = 11.5.sp,
                                            fontWeight = if (member.isHost) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (member.isHost) Color(0x2B5B9BF8) else Color(0x17FFFFFF))
                                            .padding(horizontal = 7.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = if (member.isHost) "Host" else "Viewer",
                                            color = if (member.isHost) ClotubeStudioTokens.SoftIce else Color(0xFF94A3B8),
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            letterSpacing = 0.2.sp
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Collapsible Connection Details (collapsed by default)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showConnectionDetails = !showConnectionDetails }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Connection details",
                            color = Color(0xFF64748B),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Icon(
                            imageVector = if (showConnectionDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = Color(0xFF64748B),
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    AnimatedVisibility(visible = showConnectionDetails) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (syncUrl.isNotBlank()) {
                                Text(
                                    text = syncUrl,
                                    color = Color(0xFF94A3B8),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        if (copyWatchPartyTextToClipboard(sessionToken)) copiedLabel = "TOKEN"
                                    }
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(vertical = 2.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = if (copiedLabel == "TOKEN") Icons.Rounded.Check else Icons.Rounded.Key,
                                    contentDescription = "Copy Token",
                                    tint = if (copiedLabel == "TOKEN") Color(0xFF10B981) else Color(0xFF94A3B8),
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = if (copiedLabel == "TOKEN") "Token copied" else "Copy Token",
                                    color = if (copiedLabel == "TOKEN") Color(0xFF6EE7B7) else Color(0xFFCBD5E1),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    // 5. Action Footer (Primary CTA + Balanced 2-up Secondary Row)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ClotubeStudioTokens.StudioWhite,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                if (copyWatchPartyTextToClipboard(shareUrl)) copiedLabel = "URL"
                            }
                            .pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (copiedLabel == "URL") Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                tint = ClotubeStudioTokens.StudioWhiteInk,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (copiedLabel == "URL") "Copied" else "Copy Invite Link",
                                color = ClotubeStudioTokens.StudioWhiteInk,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onSyncAll != null) {
                            val canSyncAll = guestCount > 0
                            val isSyncAllConfirmed = syncAllConfirmedCount >= 0
                            val syncInteraction = remember { MutableInteractionSource() }
                            val isSyncHovered by syncInteraction.collectIsHoveredAsState()

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = when {
                                    isSyncAllConfirmed -> Color(0x1A10B981)
                                    canSyncAll && isSyncHovered -> ClotubeStudioTokens.ElevatedHover
                                    else -> ClotubeStudioTokens.ElevatedSurface
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (isSyncAllConfirmed) Color(0x4D10B981) else Color(0x1FFFFFFF)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .graphicsLayer { alpha = if (canSyncAll || isSyncAllConfirmed) 1f else 0.42f }
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(
                                        enabled = canSyncAll,
                                        interactionSource = syncInteraction,
                                        indication = null
                                    ) {
                                        val now = System.currentTimeMillis()
                                        if (now - lastSyncAllClickMs >= 1_000L) {
                                            lastSyncAllClickMs = now
                                            val count = onSyncAll()
                                            if (count > 0) {
                                                syncAllConfirmedCount = count
                                                syncAllTrigger++
                                            }
                                        }
                                    }
                                    .pointerHoverIcon(if (canSyncAll) PointerIcon.Hand else PointerIcon.Default)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = if (isSyncAllConfirmed) Icons.Rounded.Check else Icons.Rounded.Sync,
                                        contentDescription = "Sync All Guests",
                                        tint = if (isSyncAllConfirmed) Color(0xFF10B981) else Color(0xFFE2E8F0),
                                        modifier = Modifier
                                            .size(14.dp)
                                            .graphicsLayer {
                                                rotationZ = if (isSyncAllConfirmed) 0f else syncAllSpin.value
                                            }
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = when {
                                            syncAllConfirmedCount > 1 -> "Synced $syncAllConfirmedCount"
                                            syncAllConfirmedCount == 1 -> "Synced"
                                            else -> "Sync All"
                                        },
                                        color = if (isSyncAllConfirmed) Color(0xFF6EE7B7) else Color(0xFFE2E8F0),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0x1AE11D48),
                            border = BorderStroke(1.dp, Color(0x33E11D48)),
                            modifier = Modifier
                                .weight(1f)
                                .height(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onStopSharing() }
                                .pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "Stop Sharing",
                                    color = Color(0xFFFB7185),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
    }
}

@Composable
private fun WatchTogetherPanelShell(
    embeddedInMenu: Boolean,
    isActive: Boolean,
    guestCount: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    if (embeddedInMenu) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)),
            content = content
        )
        return
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        backgroundColor = Color(0xF20F1420),
        border = BorderStroke(1.dp, Color(0x1FFFFFFF)),
        elevation = 16.dp,
        modifier = modifier
            .width(if (isActive) 312.dp else 296.dp)
            .animateContentSize(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { /* Consume clicks to prevent scrim dismissal */ }
    ) {
        Column(modifier = Modifier.padding(vertical = 10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isActive) Color(0xFF10B981) else Color(0xFF475569))
                    )
                    Text(
                        text = "WATCH TOGETHER",
                        color = Color(0xFF64748B),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    if (isActive) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0x145B9BF8)
                        ) {
                            Text(
                                text = "$guestCount joined",
                                color = ClotubeStudioTokens.CinemaCobalt,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = ClotubeStudioTokens.TabularNumericStyle,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(24.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Hide panel",
                        tint = Color(0xFF64748B),
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color(0x14FFFFFF))
            )
            content()
        }
    }
}

@Composable
private fun SequenceUpNextOverlayCard(
    label: String,
    onPlayNow: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.width(340.dp),
        shape = RoundedCornerShape(12.dp),
        color = ClotubeStudioTokens.ElevatedSurface.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.45f)),
        elevation = 10.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "OFFICIAL RELEASE SEQUENCE",
                color = ClotubeStudioTokens.CinemaCobalt,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.1.sp
            )
            Text(
                text = label,
                color = ClotubeStudioTokens.TextPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = ClotubeStudioTokens.TabularNumericStyle
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = ClotubeStudioTokens.StudioWhite,
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onPlayNow() }
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Play Now",
                            tint = ClotubeStudioTokens.StudioWhiteInk,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Play Now",
                            color = ClotubeStudioTokens.StudioWhiteInk,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = ClotubeStudioTokens.VoidCanvas,
                    border = BorderStroke(1.dp, ClotubeStudioTokens.HairlineDivider),
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onDismiss() }
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Dismiss",
                            color = ClotubeStudioTokens.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}
