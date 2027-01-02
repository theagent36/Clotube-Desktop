package com.clotube.desktop.ui.screens

import androidx.compose.animation.*
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import com.clotube.desktop.ui.components.AmbientModeIcon
import com.clotube.desktop.ui.components.CinemaColorFilter
import com.clotube.desktop.ui.components.DesktopPauseOverlay
import com.clotube.desktop.ui.components.HoverRevealVolumeControl
import com.clotube.desktop.ui.components.PacedLoadingSpinner
import com.clotube.desktop.ui.components.PlayPauseBezelOverlay
import com.clotube.desktop.ui.components.PlayPauseFeedbackAction
import com.clotube.desktop.ui.components.PlayerSettingsMenuOverlay
import com.clotube.desktop.ui.components.PlayerSettingsPage
import com.clotube.desktop.ui.components.SettingsGearButton
import com.clotube.desktop.ui.components.SubtitleCanvasOverlay
import com.clotube.desktop.ui.components.SubtitleScaleOsdBadge
import com.clotube.desktop.ui.components.VideoPlaybackStatsContent
import com.clotube.desktop.ui.components.WatchPartyViewerNotificationOverlay
import com.clotube.desktop.ui.components.WatchPartyViewerNotificationState
import com.clotube.desktop.ui.components.onCtrlScrollSubtitleScale
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LiquidGlassMaterializeContainer
import com.clotube.desktop.ui.motion.LiquidGlassPill
import com.clotube.desktop.ui.motion.NumericRollingText
import com.clotube.desktop.ui.motion.rememberKeyframeBadgeState
import com.clotube.desktop.ui.motion.symbolBounce
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.clotube.desktop.chat.WatchPartyChatManager
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.data.DesktopOnlineMetadataResolver
import com.clotube.desktop.data.PauseScreenMetadata
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import com.clotube.desktop.media.RenderVideo
import com.clotube.desktop.media.VideoPlayer
import com.clotube.desktop.media.VideoPlayerEventListener
import com.clotube.desktop.media.VideoPlayerFactory
import com.clotube.desktop.media.LocalStreamServer
import com.clotube.desktop.model.DesktopEpisode
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.ui.input.pointer.PointerEventPass
import java.awt.AWTEvent
import java.awt.Container
import java.awt.Cursor
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Point
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private val SharedInvisibleSeriesCursor: Cursor by lazy {
    val transparentImg = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
    Toolkit.getDefaultToolkit().createCustomCursor(transparentImg, Point(0, 0), "invisibleSeriesCursor")
}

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

private enum class SeriesPlayerPopupType {
    NONE, SUBTITLES, AUDIO, SPEED
}

private enum class SeriesSeekFeedbackDirection {
    REWIND, FORWARD
}

@Composable
fun DesktopSeriesPlayerScreen(
    player: VideoPlayer?,
    seriesTitle: String,
    currentEpisode: DesktopEpisode? = null,
    episodeTitle: String = "",
    seasonNumber: Int = 1,
    episodeNumber: Int = 1,
    nextEpisodeTitle: String = "",
    nextSeasonNumber: Int = 1,
    nextEpisodeNumber: Int = 1,
    initialSeekMs: Long = 0L,
    initialDurationMs: Long = 0L,
    isDriveTimestampLoaded: Boolean,
    onInitialSeekApplied: (() -> Unit)? = null,
    onProgressUpdate: ((Long) -> Unit)? = null,
    isFullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    onNavigateBack: () -> Unit,
    onNextEpisode: (() -> Unit)? = null,
    onPreviousEpisode: (() -> Unit)? = null,
    hasNextEpisode: Boolean = false,
    hasPreviousEpisode: Boolean = false,
    onEnterPip: (() -> Unit)? = null,
    isPlayerOwnedByPip: (VideoPlayer) -> Boolean = { false },
    introSkipSeconds: Int = 85,
    isIntroAlreadyPassed: Boolean = false,
    onIntroPassed: ((Long) -> Unit)? = null,
    accessToken: String = "",
    isGuestWatchParty: Boolean = false,
    watchPartyActive: Boolean = false,
    watchPartyGuestCount: Int = 0,
    watchPartyContent: (@Composable (onDismissMenu: () -> Unit) -> Unit)? = null,
    onWatchPartySeek: ((Long) -> Unit)? = null,
    viewerNotificationState: WatchPartyViewerNotificationState? = null,
    modifier: Modifier = Modifier
) {
    DesktopSeriesPlayerContent(
        player = player,
        seriesTitle = seriesTitle,
        currentEpisode = currentEpisode,
        episodeTitle = episodeTitle,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        nextEpisodeTitle = nextEpisodeTitle,
        nextSeasonNumber = nextSeasonNumber,
        nextEpisodeNumber = nextEpisodeNumber,
        initialSeekMs = initialSeekMs,
        initialDurationMs = initialDurationMs,
        isDriveTimestampLoaded = isDriveTimestampLoaded,
        onInitialSeekApplied = onInitialSeekApplied,
        onProgressUpdate = onProgressUpdate,
        isFullscreen = isFullscreen,
        onToggleFullscreen = onToggleFullscreen,
        onNavigateBack = onNavigateBack,
        onNextEpisode = onNextEpisode,
        onPreviousEpisode = onPreviousEpisode,
        hasNextEpisode = hasNextEpisode,
        hasPreviousEpisode = hasPreviousEpisode,
        onEnterPip = onEnterPip,
        isPlayerOwnedByPip = isPlayerOwnedByPip,
        introSkipSeconds = introSkipSeconds,
        isIntroAlreadyPassed = isIntroAlreadyPassed,
        onIntroPassed = onIntroPassed,
        accessToken = accessToken,
        isGuestWatchParty = isGuestWatchParty,
        watchPartyActive = watchPartyActive,
        watchPartyGuestCount = watchPartyGuestCount,
        watchPartyContent = watchPartyContent,
        onWatchPartySeek = onWatchPartySeek,
        viewerNotificationState = viewerNotificationState,
        modifier = modifier
    )
}

@Composable
fun DesktopSeriesPlayerScreen(
    mediaUrl: String,
    seriesTitle: String,
    currentEpisode: DesktopEpisode? = null,
    episodeTitle: String = "",
    seasonNumber: Int = 1,
    episodeNumber: Int = 1,
    nextEpisodeTitle: String = "",
    nextSeasonNumber: Int = 1,
    nextEpisodeNumber: Int = 1,
    initialSeekMs: Long = 0L,
    initialDurationMs: Long = 0L,
    isDriveTimestampLoaded: Boolean = true,
    onInitialSeekApplied: (() -> Unit)? = null,
    onProgressUpdate: ((Long) -> Unit)? = null,
    isFullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    onNavigateBack: () -> Unit,
    onNextEpisode: (() -> Unit)? = null,
    onPreviousEpisode: (() -> Unit)? = null,
    hasNextEpisode: Boolean = false,
    hasPreviousEpisode: Boolean = false,
    onEnterPip: (() -> Unit)? = null,
    isPlayerOwnedByPip: (VideoPlayer) -> Boolean = { false },
    introSkipSeconds: Int = 85,
    isIntroAlreadyPassed: Boolean = false,
    onIntroPassed: ((Long) -> Unit)? = null,
    accessToken: String = "",
    isGuestWatchParty: Boolean = false,
    modifier: Modifier = Modifier
) {
    val cinemaColor = DesktopAppSettings.state.cinemaColorEnhancement
    val player = remember(mediaUrl, cinemaColor) { VideoPlayerFactory.create(mediaUrl = mediaUrl) }
    DisposableEffect(player) {
        onDispose { player.release() }
    }

    DesktopSeriesPlayerContent(
        player = player,
        seriesTitle = seriesTitle,
        currentEpisode = currentEpisode,
        episodeTitle = episodeTitle,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        nextEpisodeTitle = nextEpisodeTitle,
        nextSeasonNumber = nextSeasonNumber,
        nextEpisodeNumber = nextEpisodeNumber,
        initialSeekMs = initialSeekMs,
        initialDurationMs = initialDurationMs,
        isDriveTimestampLoaded = isDriveTimestampLoaded,
        onInitialSeekApplied = onInitialSeekApplied,
        onProgressUpdate = onProgressUpdate,
        isFullscreen = isFullscreen,
        onToggleFullscreen = onToggleFullscreen,
        onNavigateBack = onNavigateBack,
        onNextEpisode = onNextEpisode,
        onPreviousEpisode = onPreviousEpisode,
        hasNextEpisode = hasNextEpisode,
        hasPreviousEpisode = hasPreviousEpisode,
        onEnterPip = onEnterPip,
        isPlayerOwnedByPip = isPlayerOwnedByPip,
        introSkipSeconds = introSkipSeconds,
        isIntroAlreadyPassed = isIntroAlreadyPassed,
        onIntroPassed = onIntroPassed,
        accessToken = accessToken,
        modifier = modifier
    )
}

@Composable
fun DesktopSeriesPlayerScreen(
    fileId: String,
    accessToken: String,
    seriesTitle: String,
    currentEpisode: DesktopEpisode? = null,
    episodeTitle: String = "",
    seasonNumber: Int = 1,
    episodeNumber: Int = 1,
    nextEpisodeTitle: String = "",
    nextSeasonNumber: Int = 1,
    nextEpisodeNumber: Int = 1,
    initialSeekMs: Long = 0L,
    initialDurationMs: Long = 0L,
    isDriveTimestampLoaded: Boolean = true,
    onInitialSeekApplied: (() -> Unit)? = null,
    onProgressUpdate: ((Long) -> Unit)? = null,
    isFullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    onNavigateBack: () -> Unit,
    onNextEpisode: (() -> Unit)? = null,
    onPreviousEpisode: (() -> Unit)? = null,
    hasNextEpisode: Boolean = false,
    hasPreviousEpisode: Boolean = false,
    onEnterPip: (() -> Unit)? = null,
    isPlayerOwnedByPip: (VideoPlayer) -> Boolean = { false },
    introSkipSeconds: Int = 85,
    isIntroAlreadyPassed: Boolean = false,
    onIntroPassed: ((Long) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val streamUrl = remember(fileId, accessToken) {
        LocalStreamServer.getStreamUrl(fileId, accessToken)
    }

    DesktopSeriesPlayerScreen(
        mediaUrl = streamUrl,
        seriesTitle = seriesTitle,
        currentEpisode = currentEpisode,
        episodeTitle = episodeTitle,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        nextEpisodeTitle = nextEpisodeTitle,
        nextSeasonNumber = nextSeasonNumber,
        nextEpisodeNumber = nextEpisodeNumber,
        initialSeekMs = initialSeekMs,
        initialDurationMs = initialDurationMs,
        isDriveTimestampLoaded = isDriveTimestampLoaded,
        onInitialSeekApplied = onInitialSeekApplied,
        onProgressUpdate = onProgressUpdate,
        isFullscreen = isFullscreen,
        onToggleFullscreen = onToggleFullscreen,
        onNavigateBack = onNavigateBack,
        onNextEpisode = onNextEpisode,
        onPreviousEpisode = onPreviousEpisode,
        hasNextEpisode = hasNextEpisode,
        hasPreviousEpisode = hasPreviousEpisode,
        onEnterPip = onEnterPip,
        isPlayerOwnedByPip = isPlayerOwnedByPip,
        introSkipSeconds = introSkipSeconds,
        isIntroAlreadyPassed = isIntroAlreadyPassed,
        onIntroPassed = onIntroPassed,
        accessToken = accessToken,
        modifier = modifier
    )
}

@Composable
private fun DesktopSeriesPlayerContent(
    player: VideoPlayer?,
    seriesTitle: String,
    currentEpisode: DesktopEpisode? = null,
    episodeTitle: String,
    seasonNumber: Int,
    episodeNumber: Int,
    nextEpisodeTitle: String,
    nextSeasonNumber: Int,
    nextEpisodeNumber: Int,
    initialSeekMs: Long = 0L,
    initialDurationMs: Long = 0L,
    isDriveTimestampLoaded: Boolean,
    onInitialSeekApplied: (() -> Unit)? = null,
    onProgressUpdate: ((Long) -> Unit)? = null,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onNavigateBack: () -> Unit,
    onNextEpisode: (() -> Unit)?,
    onPreviousEpisode: (() -> Unit)?,
    hasNextEpisode: Boolean,
    hasPreviousEpisode: Boolean,
    onEnterPip: (() -> Unit)? = null,
    isPlayerOwnedByPip: (VideoPlayer) -> Boolean = { false },
    introSkipSeconds: Int = 85,
    isIntroAlreadyPassed: Boolean = false,
    onIntroPassed: ((Long) -> Unit)? = null,
    accessToken: String = "",
    isGuestWatchParty: Boolean = false,
    watchPartyActive: Boolean = false,
    watchPartyGuestCount: Int = 0,
    watchPartyContent: (@Composable (onDismissMenu: () -> Unit) -> Unit)? = null,
    onWatchPartySeek: ((Long) -> Unit)? = null,
    viewerNotificationState: WatchPartyViewerNotificationState? = null,
    modifier: Modifier = Modifier
) {
    val latestIsPlayerOwnedByPip by rememberUpdatedState(isPlayerOwnedByPip)
    val latestSeriesViewerNotificationState by rememberUpdatedState(viewerNotificationState)
    androidx.compose.runtime.DisposableEffect(viewerNotificationState) {
        val unregister = WatchPartyChatManager.addChatToastListener { sender, preview ->
            latestSeriesViewerNotificationState?.enqueueChatMessage(sender, preview) {
                WatchPartyChatManager.openDrawer()
            }
        }
        onDispose { unregister() }
    }
    val boundId = player?.boundMediaId ?: ""
    val currentEpisode = currentEpisode ?: remember(boundId, seriesTitle, episodeTitle, seasonNumber, episodeNumber) {
        DesktopEpisode(
            id = boundId,
            seriesId = "",
            seriesTitle = seriesTitle,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            title = episodeTitle
        )
    }

    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(currentEpisode.id, isFullscreen) {
        try {
            focusRequester.requestFocus()
        } catch (_: Throwable) {}
    }

    LaunchedEffect(currentEpisode.id, player) {
        val p = player ?: return@LaunchedEffect
        delay(3500L)
        if (!p.isFirstFrameRendered && !p.isPlaying && p.currentTimeMs == 0L) {
            println("[DesktopSeriesPlayerScreen] Watchdog: First frame not rendered after 3.5s. Restarting stream: ${p.mediaUrl}")
            p.restartStream(p.mediaUrl, initialSeekMs)
        }
    }

    var controlsVisible by remember(currentEpisode.id) { mutableStateOf(true) }
    val pauseMetadataKey = "${seriesTitle}_${seasonNumber}_${episodeNumber}"
    var pauseMetadata by remember(pauseMetadataKey) {
        mutableStateOf(
            PauseScreenMetadata(
                title = seriesTitle,
                episodeTitle = episodeTitle,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                isSeries = true
            )
        )
    }

    LaunchedEffect(pauseMetadataKey) {
        pauseMetadata = DesktopOnlineMetadataResolver.resolvePauseMetadata(
            cacheKey = pauseMetadataKey,
            title = seriesTitle,
            isSeries = true,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            fallbackEpisodeTitle = episodeTitle
        )
    }
    val activeColorFilter = if (
        DesktopAppSettings.state.cinemaColorEnhancement &&
        player?.handlesNativeHdrToneMapping != true
    ) {
        CinemaColorFilter.ToneMappedColorFilter
    } else {
        null
    }

    var subtitleScalePercent by remember {
        mutableIntStateOf(DesktopAppSettings.state.subtitleScalePercent)
    }
    var showSubtitleScaleOsd by remember { mutableStateOf(false) }
    var subtitleScaleTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(DesktopAppSettings.state.subtitleScalePercent) {
        val newScale = DesktopAppSettings.state.subtitleScalePercent
        subtitleScalePercent = newScale
        player?.applySubtitleScale(newScale)
    }

    LaunchedEffect(subtitleScaleTrigger) {
        if (subtitleScaleTrigger > 0) {
            showSubtitleScaleOsd = true
            delay(1000L)
            showSubtitleScaleOsd = false
        }
    }
    var isScrubbing by remember(currentEpisode.id) { mutableStateOf(false) }
    var showRemainingTime by remember { mutableStateOf(false) }
    var scrubFraction by remember(currentEpisode.id) { mutableFloatStateOf(0f) }
    var playNextDismissed by remember(currentEpisode.id) { mutableStateOf(false) }
    var introDismissed by remember(currentEpisode.id) { mutableStateOf(false) }
    var reportedIntroPassed by remember(currentEpisode.id, introSkipSeconds) { mutableStateOf(false) }
    var optimisticSeekMs by remember(currentEpisode.id) { mutableLongStateOf(-1L) }
    var showSettingsMenu by remember(currentEpisode.id) { mutableStateOf(false) }
    var settingsMenuPage by remember(currentEpisode.id) { mutableStateOf(PlayerSettingsPage.ROOT) }
    var videoViewportSize by remember { mutableStateOf(IntSize.Zero) }
    var playPauseFeedbackAction by remember(currentEpisode.id) { mutableStateOf<PlayPauseFeedbackAction?>(null) }
    var playPauseFeedbackTrigger by remember(currentEpisode.id) { mutableIntStateOf(0) }

    val isPlayerSynced = player == null || player.boundMediaId.isEmpty() || player.boundMediaId == currentEpisode.id
    val isVideoFrameReady = isDriveTimestampLoaded &&
        player != null &&
        player.isTargetFrameReady &&
        isPlayerSynced

    // Controls appear as soon as timestamp details are fetched from Google Drive
    val areVideoControlsReady = isDriveTimestampLoaded
    val areControlsReady = areVideoControlsReady

    val shouldShowInitialOverlay = !isVideoFrameReady
    val initialOverlayState = remember(currentEpisode.id) {
        MutableTransitionState(shouldShowInitialOverlay)
    }
    initialOverlayState.targetState = shouldShowInitialOverlay
    val isInitialOverlayActive = initialOverlayState.currentState || initialOverlayState.targetState

    val currentLoadingLabel = if (!isDriveTimestampLoaded) "Syncing watch history..." else "Loading video..."
    var displayedLoadingLabel by remember(currentEpisode.id) { mutableStateOf(currentLoadingLabel) }
    if (!isVideoFrameReady) {
        displayedLoadingLabel = currentLoadingLabel
    }

    LaunchedEffect(areControlsReady, isVideoFrameReady) {
        if (areControlsReady && !isVideoFrameReady) {
            controlsVisible = true
        }
    }

    val effectiveCurrentTimeMs: () -> Long = {
        val p = player
        if (p != null && isVideoFrameReady) {
            if (optimisticSeekMs >= 0L) optimisticSeekMs else p.currentTimeMs
        } else {
            if (optimisticSeekMs >= 0L) optimisticSeekMs else initialSeekMs
        }
    }

    val effectiveTotalDurationMs: () -> Long = {
        val p = player
        when {
            p != null && isPlayerSynced && p.totalDurationMs > 0L -> p.totalDurationMs
            initialDurationMs > 0L -> initialDurationMs
            currentEpisode.durationMs > 0L -> currentEpisode.durationMs
            else -> 0L
        }
    }

    var currentSubtitleId by remember(player) { mutableIntStateOf(-1) }
    var currentAudioId by remember(player) { mutableIntStateOf(-1) }
    var currentSpeed by remember(player) {
        mutableFloatStateOf(DesktopAppSettings.state.defaultSpeed)
    }

    var seekFeedbackDirection by remember { mutableStateOf<SeriesSeekFeedbackDirection?>(null) }
    var seekFeedbackTrigger by remember { mutableIntStateOf(0) }

    // Auto-Play & Binge State
    var hasAutoPlayTriggered by remember(currentEpisode.id) { mutableStateOf(false) }

    val shouldAutoPlay = DesktopAppSettings.state.autoPlayNextEpisode
    val seekStepMs = remember(DesktopAppSettings.state.seekStepSeconds) {
        DesktopAppSettings.state.seekStepSeconds * 1000L
    }

    // LibVLC Native Event Hook for finished playback
    val latestOnNextEpisode by rememberUpdatedState(onNextEpisode)
    val latestHasNextEpisode by rememberUpdatedState(hasNextEpisode)
    val latestShouldAutoPlay by rememberUpdatedState(shouldAutoPlay)

    DisposableEffect(player) {
        val activePlayer = player ?: return@DisposableEffect onDispose {}
        if (activePlayer.isDisposed) {
            return@DisposableEffect onDispose {}
        }

        val endListener = object : VideoPlayerEventListener {
            override fun onFinished() {
                SwingUtilities.invokeLater {
                    if (latestShouldAutoPlay && latestHasNextEpisode && !hasAutoPlayTriggered) {
                        hasAutoPlayTriggered = true
                        latestOnNextEpisode?.invoke()
                    }
                }
            }
        }

        val attached = activePlayer.addPlaybackListener(endListener)
        onDispose {
            if (attached) {
                activePlayer.removePlaybackListener(endListener)
            }
        }
    }

    // Trigger condition: Last 35 seconds of the episode (derived state so it only changes boolean value once)
    val shouldShowAutoPlayPrompt by remember(player, isPlayerSynced, areControlsReady, shouldAutoPlay, hasNextEpisode, playNextDismissed, hasAutoPlayTriggered) {
        derivedStateOf {
            val p = player ?: return@derivedStateOf false
            val remaining = (p.totalDurationMs - p.currentTimeMs).coerceAtLeast(0L)
            areControlsReady &&
                    isPlayerSynced &&
                    p.totalDurationMs > 0L &&
                    shouldAutoPlay &&
                    hasNextEpisode &&
                    !playNextDismissed &&
                    !hasAutoPlayTriggered &&
                    p.totalDurationMs > 40000L &&
                    remaining in 1L..35000L
        }
    }

    val skipMs = introSkipSeconds.coerceAtLeast(0) * 1000L
    val introWindowEndMs = maxOf(120_000L, skipMs + 30_000L)
    val shouldShowSkipIntro by remember(
        player,
        isPlayerSynced,
        isVideoFrameReady,
        isDriveTimestampLoaded,
        introSkipSeconds,
        skipMs,
        introWindowEndMs,
        introDismissed,
        isIntroAlreadyPassed
    ) {
        derivedStateOf {
            if (player == null) return@derivedStateOf false
            val totalDur = effectiveTotalDurationMs()
            val currentPosMs = effectiveCurrentTimeMs().coerceAtLeast(0L)
            introSkipSeconds > 0 &&
                !isIntroAlreadyPassed &&
                !introDismissed &&
                isDriveTimestampLoaded &&
                isVideoFrameReady &&
                isPlayerSynced &&
                (totalDur <= 0L || totalDur > 40_000L) &&
                currentPosMs in 3_000L..introWindowEndMs
        }
    }

    // Dynamic countdown tracking actual remaining seconds (quantized to 1000ms steps)
    val autoPlayCountdownSeconds by remember(player, isPlayerSynced, areControlsReady) {
        derivedStateOf {
            val p = player
            if (!areControlsReady || !isPlayerSynced || p == null) 35
            else {
                val remaining = (p.totalDurationMs - p.currentTimeMs).coerceAtLeast(0L)
                (remaining / 1000L).toInt().coerceAtLeast(1)
            }
        }
    }

    // Auto-advance to next episode when runtime reaches 0 (<= 800ms)
    LaunchedEffect(player, isPlayerSynced, areControlsReady, shouldAutoPlay, hasNextEpisode, playNextDismissed, hasAutoPlayTriggered) {
        val p = player ?: return@LaunchedEffect
        if (shouldAutoPlay && hasNextEpisode && onNextEpisode != null) {
            snapshotFlow {
                if (areControlsReady && isPlayerSynced && p.totalDurationMs > 40000L) {
                    (p.totalDurationMs - p.currentTimeMs).coerceAtLeast(0L)
                } else {
                    Long.MAX_VALUE
                }
            }.collect { rem ->
                if (!playNextDismissed && !hasAutoPlayTriggered && rem in 1L..800L) {
                    hasAutoPlayTriggered = true
                    onNextEpisode()
                }
            }
        }
    }

    var isPointerOverPlayer by remember { mutableStateOf(false) }
    val currentIsFullscreen by rememberUpdatedState(isFullscreen)

    LaunchedEffect(isFullscreen) {
        if (!isFullscreen) {
            isPointerOverPlayer = false
        }
    }

    val invisibleCursor = SharedInvisibleSeriesCursor
    val defaultCursor = remember { Cursor.getDefaultCursor() }
    val hiddenPointerIcon = remember { PointerIcon(invisibleCursor) }

    val isCursorHidden = !controlsVisible &&
        isVideoFrameReady &&
        (player?.isPlaying == true) &&
        !isScrubbing &&
        !showSettingsMenu &&
        !shouldShowAutoPlayPrompt &&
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
            val p = player
            if (p != null && isVideoFrameReady) {
                val wasPlaying = p.isPlaying
                p.togglePlayPause()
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

    LaunchedEffect(seekFeedbackTrigger) {
        if (seekFeedbackDirection != null) {
            delay(650L)
            seekFeedbackDirection = null
        }
    }

    LaunchedEffect(player?.isFirstFrameRendered) {
        val p = player
        if (p != null && p.isFirstFrameRendered) {
            if (currentSubtitleId != -99) {
                currentSubtitleId = p.getActiveSubtitleTrackId()
            }
            currentAudioId = p.getActiveAudioTrackId()
        }
    }

    LaunchedEffect(controlsVisible, player?.isPlaying, isScrubbing, showSettingsMenu, isVideoFrameReady) {
        if (isVideoFrameReady && controlsVisible && (player?.isPlaying == true) && !isScrubbing && !showSettingsMenu) {
            delay(3500L)
            controlsVisible = false
        }
    }

    LaunchedEffect(isFullscreen, isPointerOverPlayer, isVideoFrameReady, isScrubbing, showSettingsMenu) {
        if (!isFullscreen && isVideoFrameReady && !isPointerOverPlayer && !isScrubbing && !showSettingsMenu) {
            controlsVisible = false
        }
    }

    var showPauseOverlay by remember(pauseMetadataKey) { mutableStateOf(false) }

    LaunchedEffect(
        pauseMetadataKey,
        player?.isPlaying,
        isVideoFrameReady,
        isScrubbing,
        showSettingsMenu
    ) {
        if (player != null &&
            isVideoFrameReady &&
            !player.isPlaying &&
            !isScrubbing &&
            !showSettingsMenu
        ) {
            delay(2000L)
            showPauseOverlay = true
        } else {
            showPauseOverlay = false
        }
    }

    LaunchedEffect(player, optimisticSeekMs) {
        val p = player ?: return@LaunchedEffect
        if (optimisticSeekMs >= 0L) {
            snapshotFlow { p.currentTimeMs }
                .collect { cur ->
                    if (kotlin.math.abs(cur - optimisticSeekMs) < 1500L) {
                        optimisticSeekMs = -1L
                    }
                }
        }
    }

    // Initial Resume Settlement Notification
    LaunchedEffect(isVideoFrameReady) {
        if (isVideoFrameReady) {
            onInitialSeekApplied?.invoke()
        }
    }

    val latestOnProgressUpdate by rememberUpdatedState(onProgressUpdate)
    val latestOnIntroPassed by rememberUpdatedState(onIntroPassed)
    val latestOnWatchPartySeek by rememberUpdatedState(onWatchPartySeek)

    LaunchedEffect(
        player,
        currentEpisode.id,
        introSkipSeconds,
        skipMs,
        isDriveTimestampLoaded,
        isPlayerSynced,
        reportedIntroPassed
    ) {
        val p = player ?: return@LaunchedEffect
        if (!isDriveTimestampLoaded || !isPlayerSynced || introSkipSeconds <= 0 || reportedIntroPassed) {
            return@LaunchedEffect
        }
        snapshotFlow { effectiveCurrentTimeMs().coerceAtLeast(0L) }
            .collect { currentPosMs ->
                if (!reportedIntroPassed && isDriveTimestampLoaded && isPlayerSynced &&
                    introSkipSeconds > 0 && currentPosMs > skipMs
                ) {
                    reportedIntroPassed = true
                    latestOnIntroPassed?.invoke(currentPosMs)
                }
            }
    }

    DisposableEffect(player, areControlsReady, isFullscreen, showSettingsMenu, hasNextEpisode, hasPreviousEpisode, seekStepMs) {
        val dispatcher = KeyEventDispatcher { e ->
            val activeP = player
            if ((activeP != null && latestIsPlayerOwnedByPip(activeP)) || WatchPartyChatManager.isComposerFocused) {
                return@KeyEventDispatcher false
            }
            if (e.id == KeyEvent.KEY_PRESSED) {
                wakeControlsAndCursor()

                if (!areControlsReady) {
                    if (e.keyCode == KeyEvent.VK_ESCAPE) {
                        if (isFullscreen) {
                            onToggleFullscreen()
                            true
                        } else {
                            onNavigateBack()
                            true
                        }
                    } else false
                } else {
                    val p = player
                    when (e.keyCode) {
                        KeyEvent.VK_LEFT -> {
                            val totalMs = effectiveTotalDurationMs()
                            if (p != null && p.isFirstFrameRendered && totalMs > 0L) {
                                p.seekRelative(-seekStepMs)
                                val newTime = p.currentTimeMs.coerceIn(0L, totalMs)
                                optimisticSeekMs = newTime
                                latestOnWatchPartySeek?.invoke(newTime)
                                seekFeedbackDirection = SeriesSeekFeedbackDirection.REWIND
                                seekFeedbackTrigger++
                                latestOnProgressUpdate?.invoke(newTime)
                            }
                            true
                        }
                        KeyEvent.VK_RIGHT -> {
                            val totalMs = effectiveTotalDurationMs()
                            if (p != null && p.isFirstFrameRendered && totalMs > 0L) {
                                p.seekRelative(seekStepMs)
                                val newTime = p.currentTimeMs.coerceIn(0L, totalMs)
                                optimisticSeekMs = newTime
                                latestOnWatchPartySeek?.invoke(newTime)
                                seekFeedbackDirection = SeriesSeekFeedbackDirection.FORWARD
                                seekFeedbackTrigger++
                                latestOnProgressUpdate?.invoke(newTime)
                            }
                            true
                        }
                        KeyEvent.VK_SPACE -> {
                            if (p != null) {
                                val wasPlaying = p.isPlaying
                                p.togglePlayPause()
                                currentTriggerPlayPauseFeedback(wasPlaying)
                            }
                            true
                        }
                        KeyEvent.VK_N -> {
                            if (hasNextEpisode && onNextEpisode != null) {
                                onNextEpisode()
                                true
                            } else false
                        }
                        KeyEvent.VK_P -> {
                            if (hasPreviousEpisode && onPreviousEpisode != null) {
                                onPreviousEpisode()
                                true
                            } else false
                        }
                        KeyEvent.VK_F -> {
                            onToggleFullscreen()
                            true
                        }
                        KeyEvent.VK_M -> {
                            if (p != null) {
                                p.toggleMute()
                                true
                            } else false
                        }
                        KeyEvent.VK_UP -> {
                            if (p != null) {
                                p.adjustVolume(5)
                                true
                            } else false
                        }
                        KeyEvent.VK_DOWN -> {
                            if (p != null) {
                                p.adjustVolume(-5)
                                true
                            } else false
                        }
                        KeyEvent.VK_ESCAPE -> {
                            if (showSettingsMenu) {
                                showSettingsMenu = false
                                true
                            } else if (isFullscreen) {
                                onToggleFullscreen()
                                true
                            } else {
                                onNavigateBack()
                                true
                            }
                        }
                        else -> false
                    }
                }
            } else false
        }

        val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        kfm.addKeyEventDispatcher(dispatcher)
        onDispose {
            kfm.removeKeyEventDispatcher(dispatcher)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .pointerHoverIcon(if (isCursorHidden) hiddenPointerIcon else PointerIcon.Default)
            .pointerInput(isFullscreen, currentEpisode.id) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (isFullscreen) {
                            if (event.type == PointerEventType.Move || event.type == PointerEventType.Press) {
                                wakeControlsAndCursor()
                            }
                        } else {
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
            }
            .onCtrlScrollSubtitleScale(
                currentPercent = subtitleScalePercent,
                onScaleStep = { nextPercent ->
                    subtitleScalePercent = nextPercent
                    subtitleScaleTrigger++
                    player?.applySubtitleScale(nextPercent)
                    DesktopAppSettings.update { copy(subtitleScalePercent = nextPercent) }
                }
            )
    ) {
        player?.RenderVideo(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { videoViewportSize = it }
                .pointerInput(currentEpisode.id) {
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

        // 1. Initial Load Overlay (Instant mount on Frame 1, smooth 320ms fade-out into first frame)
        AnimatedVisibility(
            visibleState = initialOverlayState,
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
                    PacedLoadingSpinner(
                        color = ClotubeStudioTokens.CinemaCobalt,
                        modifier = Modifier.size(46.dp),
                        strokeWidth = 3.5.dp
                    )
                    Text(
                        text = displayedLoadingLabel,
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // 2. Mid-Playback Network Buffering Spinner (Strictly blocked until initial overlay fade-out finishes)
        if (!isInitialOverlayActive && player?.isBuffering == true) {
            PacedLoadingSpinner(
                color = ClotubeStudioTokens.CinemaCobalt,
                modifier = Modifier
                    .size(46.dp)
                    .align(Alignment.Center),
                strokeWidth = 3.5.dp
            )
        }


        if (areControlsReady) {
            // Seek Feedback Indicator
        SeriesSeekFeedbackIndicator(
            direction = SeriesSeekFeedbackDirection.REWIND,
            visible = seekFeedbackDirection == SeriesSeekFeedbackDirection.REWIND,
            trigger = seekFeedbackTrigger,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 54.dp)
        )
        SeriesSeekFeedbackIndicator(
            direction = SeriesSeekFeedbackDirection.FORWARD,
            visible = seekFeedbackDirection == SeriesSeekFeedbackDirection.FORWARD,
            trigger = seekFeedbackTrigger,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 54.dp)
        )

        PlayPauseBezelOverlay(
            action = playPauseFeedbackAction,
            triggerKey = playPauseFeedbackTrigger,
            isCompact = !isFullscreen,
            modifier = Modifier.align(Alignment.Center)
        )

        // ========================================================
        // LAYER 2: CINEMATIC VIGNETTE SCRIM (BEHIND CONTROLS & POPUPS)
        // ========================================================
        AnimatedVisibility(
            visible = controlsVisible || isScrubbing || showSettingsMenu,
            enter = fadeIn(tween(250)),
            exit = fadeOut(tween(250)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Black.copy(alpha = 0.80f),
                                0.15f to Color.Black.copy(alpha = 0.45f),
                                0.30f to Color.Transparent,
                                0.65f to Color.Transparent,
                                0.82f to Color.Black.copy(alpha = 0.55f),
                                1.0f to Color.Black.copy(alpha = 0.90f)
                            )
                        )
                    )
            )
        }

        // ========================================================
        // LAYER 3: CONTROLS HUD (TOP BAR & BOTTOM TRANSPORT BAR)
        // ========================================================
        AnimatedVisibility(
            visible = controlsVisible || isScrubbing || showSettingsMenu,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(200)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top Cinema Header (Title, Episode Info & Top-Right Chat Toggle)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = if (isFullscreen) 20.dp else 16.dp)
                        .align(Alignment.TopCenter)
                ) {
                    Column(
                        horizontalAlignment = if (isFullscreen) Alignment.CenterHorizontally else Alignment.Start,
                        modifier = Modifier
                            .align(if (isFullscreen) Alignment.Center else Alignment.CenterStart)
                            .padding(
                                start = if (isFullscreen) 96.dp else 0.dp,
                                end = 96.dp
                            )
                    ) {
                        Text(
                            text = seriesTitle,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subline = if (isFullscreen) {
                            "S$seasonNumber E$episodeNumber"
                        } else {
                            val epNumberText = "S%02dE%02d".format(seasonNumber, episodeNumber)
                            if (episodeTitle.isNotBlank()) "$epNumberText • $episodeTitle" else epNumberText
                        }
                        Text(
                            text = subline,
                            color = ClotubeStudioTokens.SoftIce,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )
                    }

                    if (isFullscreen && (watchPartyActive || isGuestWatchParty)) {
                        PlayerTopRightChatButton(
                            modifier = Modifier.align(Alignment.CenterEnd)
                        )
                    }
                }

                // -------------------------------------------------------------------------
                // DOCKED BOTTOM TRANSPORT BAR (REVERTED FROM FLOATING CAPSULE)
                // -------------------------------------------------------------------------
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Transparent,
                                    Color(0xCC05070B),
                                    Color(0xF205070B)
                                )
                            )
                        )
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    SeriesBottomTransportBar(
                        player = player,
                        currentEpisodeId = currentEpisode.id,
                        isPlayerSynced = isPlayerSynced,
                        timeMsProvider = effectiveCurrentTimeMs,
                        durationMsProvider = effectiveTotalDurationMs,
                        showRemainingTime = showRemainingTime,
                        onToggleRemainingTime = { showRemainingTime = !showRemainingTime },
                        onScrubbingStateChange = { isScrubbing = it },
                        onSeek = { targetMs ->
                            if (isPlayerSynced) {
                                val totalDur = effectiveTotalDurationMs()
                                if (totalDur > 0L) {
                                    optimisticSeekMs = targetMs
                                    player?.seekToTime(targetMs)
                                    onWatchPartySeek?.invoke(targetMs)
                                    onProgressUpdate?.invoke(targetMs)
                                }
                            }
                        },
                        onSeekRelative = { deltaMs ->
                            if (isPlayerSynced) {
                                val p = player
                                val totalDur = effectiveTotalDurationMs()
                                if (p != null && p.isFirstFrameRendered && totalDur > 0L) {
                                    p.seekRelative(deltaMs)
                                    val targetMs = p.currentTimeMs.coerceIn(0L, totalDur)
                                    optimisticSeekMs = targetMs
                                    onWatchPartySeek?.invoke(targetMs)
                                    onProgressUpdate?.invoke(targetMs)
                                }
                            }
                        },
                        isFullscreen = isFullscreen,
                        isSettingsMenuOpen = showSettingsMenu,
                        onPreviousEpisode = onPreviousEpisode,
                        onNextEpisode = onNextEpisode,
                        hasPreviousEpisode = hasPreviousEpisode,
                        hasNextEpisode = hasNextEpisode,
                        onToggleSettingsMenu = {
                            if (showSettingsMenu) {
                                showSettingsMenu = false
                            } else {
                                val p = player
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
                        onEnterPip = if (onEnterPip != null && player != null) {
                            {
                                if (isFullscreen) {
                                    onToggleFullscreen()
                                }
                                onEnterPip()
                            }
                        } else null,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // ========================================================
        // LAYER 4: FLOATING SKIP INTRO & NEXT EPISODE PROMPTS (ABOVE VIGNETTE)
        // ========================================================
        LiquidGlassMaterializeContainer(
            visible = shouldShowSkipIntro && !shouldShowAutoPlayPrompt,
            initialScale = 0.90f,
            riseOffsetDp = 12f,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    bottom = if (controlsVisible || isScrubbing) 84.dp else 28.dp,
                    end = 24.dp
                )
        ) {
            val skipIntroInteraction = remember { MutableInteractionSource() }
            val isSkipIntroHovered by skipIntroInteraction.collectIsHoveredAsState()
            LiquidGlassPill(
                cornerRadius = 50.dp,
                modifier = Modifier
                    .graphicsLayer {
                        val s = if (isSkipIntroHovered) 1.03f else 1f
                        scaleX = s
                        scaleY = s
                    }
                    .clickable(
                        interactionSource = skipIntroInteraction,
                        indication = null
                    ) {
                        val p = player
                        val totalDurationMs = effectiveTotalDurationMs()
                        val currentPosMs = effectiveCurrentTimeMs().coerceAtLeast(0L)
                        if (p != null && isPlayerSynced) {
                            val targetMs = if (totalDurationMs > 1000L) {
                                (currentPosMs + skipMs).coerceAtMost((totalDurationMs - 1000L).coerceAtLeast(currentPosMs))
                            } else {
                                currentPosMs + skipMs
                            }
                            introDismissed = true
                            optimisticSeekMs = targetMs
                            p.seekToTime(targetMs, isUserScrub = true)
                            onWatchPartySeek?.invoke(targetMs)
                            onProgressUpdate?.invoke(targetMs)
                            if (targetMs > skipMs || (totalDurationMs in 1L..skipMs)) {
                                reportedIntroPassed = true
                                val reportedPosMs = if (totalDurationMs in 1L..skipMs) {
                                    maxOf(targetMs, skipMs + 1L)
                                } else {
                                    targetMs
                                }
                                onIntroPassed?.invoke(reportedPosMs)
                            }
                        } else {
                            introDismissed = true
                        }
                    }
                    .pointerHoverIcon(PointerIcon.Hand)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FastForward,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.CinemaCobalt,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Skip Intro (+${introSkipSeconds}s)",
                        color = ClotubeStudioTokens.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = ClotubeStudioTokens.TabularNumericStyle
                    )
                }
            }
        }

        LiquidGlassMaterializeContainer(
            visible = shouldShowAutoPlayPrompt,
            initialScale = 0.92f,
            riseOffsetDp = 16f,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = 76.dp, end = 24.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xEC0D1422),
                border = BorderStroke(1.dp, Color(0x665B9BF8)),
                elevation = 16.dp,
                modifier = Modifier
                    .shadow(16.dp, RoundedCornerShape(12.dp))
                    .widthIn(min = 280.dp, max = 320.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    // Header: Status + Dismiss 'X'
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(0.dp)
                        ) {
                            Text(
                                text = "UP NEXT IN ",
                                color = ClotubeStudioTokens.SoftIce,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                            NumericRollingText(
                                text = "${autoPlayCountdownSeconds}",
                                color = ClotubeStudioTokens.SoftIce,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp,
                                countsDown = true
                            )
                            Text(
                                text = "S",
                                color = ClotubeStudioTokens.SoftIce,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cancel Auto-Play",
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable { playNextDismissed = true }
                                .pointerHoverIcon(PointerIcon.Hand)
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Next Episode Title & Index
                    val nextEpCode = "S%02dE%02d".format(nextSeasonNumber, nextEpisodeNumber)
                    val nextDisplayTitle = if (nextEpisodeTitle.isNotBlank()) "$nextEpCode • $nextEpisodeTitle" else nextEpCode
                    Text(
                        text = nextDisplayTitle,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // Redesigned Full-Width "Play Now" Button (Dismiss Button Removed)
                    Button(
                        onClick = {
                            if (onNextEpisode != null) {
                                hasAutoPlayTriggered = true
                                onNextEpisode()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = Color(0xFF2563EB),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(8.dp),
                        elevation = ButtonDefaults.elevation(defaultElevation = 4.dp, pressedElevation = 2.dp),
                        contentPadding = PaddingValues(vertical = 10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Play Now",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // ========================================================
        // LAYER 5: UNIFIED SETTINGS OVERLAY (HIGHEST Z-INDEX — NEVER DARKENED)
        // ========================================================
        // Outside-click dismiss scrim leaves the bottom transport bar clickable so the gear icon collapses directly.
        if (showSettingsMenu) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = if (isFullscreen) 72.dp else 54.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { showSettingsMenu = false }
            )
        }

        val seriesSettingsMaxHeight = with(LocalDensity.current) {
            if (videoViewportSize.height > 0) {
                (videoViewportSize.height.toDp() - 96.dp).coerceIn(220.dp, 480.dp)
            } else {
                if (isFullscreen) 480.dp else 380.dp
            }
        }
        val seriesAmbientEnabled = DesktopAppSettings.state.ambientModeEnabled
        PlayerSettingsMenuOverlay(
            visible = showSettingsMenu,
            activePage = settingsMenuPage,
            onNavigatePage = { nextPage ->
                val p = player
                if (p != null) {
                    if (nextPage == PlayerSettingsPage.CAPTIONS && currentSubtitleId != -99) {
                        currentSubtitleId = p.getActiveSubtitleTrackId()
                    } else if (nextPage == PlayerSettingsPage.AUDIO) {
                        currentAudioId = p.getActiveAudioTrackId()
                    }
                }
                settingsMenuPage = nextPage
            },
            player = player,
            ambientEnabled = seriesAmbientEnabled,
            onToggleAmbient = {
                DesktopAppSettings.update { copy(ambientModeEnabled = !seriesAmbientEnabled) }
            },
            currentSubtitleId = currentSubtitleId,
            currentAudioId = currentAudioId,
            currentSpeed = currentSpeed,
            onSelectSubtitle = { trackId ->
                val p = player
                if (p != null) {
                    val isOff = trackId == -1
                    if (trackId == -99) {
                        p.reactivateExternalSubtitle()
                    } else {
                        val trackTitle = if (isOff) "Off" else (p.getSubtitleTracks().find { it.first == trackId }?.second ?: "")
                        p.setSubtitleTrack(trackId, trackTitle, isOff)
                    }
                }
                currentSubtitleId = trackId
            },
            onSelectAudio = { trackId, trackTitle ->
                player?.setAudioTrack(trackId, trackTitle)
                currentAudioId = trackId
            },
            onSelectSpeed = { speed ->
                currentSpeed = speed
                player?.setPlaybackRate(speed)
            },
            watchPartyActive = watchPartyActive,
            watchPartyGuestCount = watchPartyGuestCount,
            watchPartyContent = watchPartyContent?.let { contentBuilder ->
                { contentBuilder { showSettingsMenu = false } }
            },
            infoContent = {
                VideoPlaybackStatsContent(
                    active = showSettingsMenu && settingsMenuPage == PlayerSettingsPage.INFO,
                    player = player,
                    driveFileId = currentEpisode.id,
                    accessToken = accessToken,
                    viewportSize = videoViewportSize,
                    cinemaColorFilterActive = activeColorFilter != null,
                    isGuestWatchParty = isGuestWatchParty,
                    fallbackTitle = episodeTitle.ifBlank { seriesTitle },
                    showHeader = false,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            maxHeight = seriesSettingsMaxHeight,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    bottom = if (isFullscreen) 80.dp else 64.dp,
                    end = if (isFullscreen) 24.dp else 16.dp
                )
        )
        }

        SubtitleCanvasOverlay(
            cues = player?.externalSubtitleCues ?: emptyList(),
            currentTimeMs = player?.currentTimeMs ?: 0L,
            scalePercent = subtitleScalePercent,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = if (controlsVisible) 96.dp else 36.dp, start = 24.dp, end = 24.dp)
        )

        SubtitleScaleOsdBadge(
            scalePercent = subtitleScalePercent,
            visible = showSubtitleScaleOsd,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 28.dp, end = 32.dp)
        )

        val isInWatchPartySeriesFs = watchPartyActive || isGuestWatchParty
        val showSeriesChatWhenHidden = isFullscreen &&
            isInWatchPartySeriesFs &&
            (WatchPartyChatManager.isDrawerOpen || WatchPartyChatManager.unreadCount > 0) &&
            !(controlsVisible || isScrubbing || showSettingsMenu)
        if (showSeriesChatWhenHidden) {
            PlayerTopRightChatButton(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 20.dp, end = 24.dp)
                    .zIndex(13f)
            )
        }

        if (viewerNotificationState != null && !isInitialOverlayActive) {
            val topRightDarkScrim = when {
                showPauseOverlay -> 0.53f
                controlsVisible || isScrubbing || showSettingsMenu -> 0.62f
                else -> 0f
            }
            val seriesChatRowVisible = isFullscreen && (
                controlsVisible || isScrubbing || showSettingsMenu ||
                    (isInWatchPartySeriesFs && (WatchPartyChatManager.isDrawerOpen || WatchPartyChatManager.unreadCount > 0))
                )
            val seriesToastTopPadding by animateDpAsState(
                targetValue = when {
                    seriesChatRowVisible -> 60.dp
                    isFullscreen -> 24.dp
                    else -> 16.dp
                },
                animationSpec = tween(durationMillis = 180),
                label = "SeriesToastTopPadding"
            )
            WatchPartyViewerNotificationOverlay(
                state = viewerNotificationState,
                player = player,
                viewportSize = videoViewportSize,
                darkScrimAlpha = topRightDarkScrim,
                topPadding = seriesToastTopPadding,
                endPadding = if (isFullscreen && isInWatchPartySeriesFs && WatchPartyChatManager.isDrawerOpen) 364.dp else if (isFullscreen) 24.dp else 18.dp,
                fontSize = if (isFullscreen) 15.sp else 13.sp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .zIndex(12f)
            )
        }
    }
}

@Composable
private fun SeriesSeekFeedbackIndicator(
    direction: SeriesSeekFeedbackDirection,
    visible: Boolean,
    trigger: Int = 0,
    modifier: Modifier = Modifier
) {
    val directionSign = if (direction == SeriesSeekFeedbackDirection.REWIND) -1f else 1f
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
                        .size(74.dp)
                        .padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = if (direction == SeriesSeekFeedbackDirection.REWIND) Icons.Default.FastRewind else Icons.Default.FastForward,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.CinemaCobalt,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val seekSec = DesktopAppSettings.state.seekStepSeconds
                    Text(
                        text = if (direction == SeriesSeekFeedbackDirection.REWIND) "-$seekSec" else "+$seekSec",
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

@Composable
private fun SeriesInPlayerSettingsPopup(
    activePopup: SeriesPlayerPopupType,
    player: VideoPlayer?,
    currentSubtitleId: Int,
    currentAudioId: Int,
    currentSpeed: Float,
    onSelectSubtitle: (Int) -> Unit,
    onSelectAudio: (Int, String) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var cachedPopupType by remember { mutableStateOf(SeriesPlayerPopupType.SUBTITLES) }
    if (activePopup != SeriesPlayerPopupType.NONE) {
        cachedPopupType = activePopup
    }
    val displayType = if (activePopup != SeriesPlayerPopupType.NONE) activePopup else cachedPopupType

    val transformOrigin = remember(displayType) {
        when (displayType) {
            SeriesPlayerPopupType.SUBTITLES -> TransformOrigin(0.32f, 1.0f)
            SeriesPlayerPopupType.AUDIO     -> TransformOrigin(0.58f, 1.0f)
            SeriesPlayerPopupType.SPEED     -> TransformOrigin(0.82f, 1.0f)
            SeriesPlayerPopupType.NONE      -> TransformOrigin(0.82f, 1.0f)
        }
    }

    AnimatedVisibility(
        visible = activePopup != SeriesPlayerPopupType.NONE,
        enter = scaleIn(
            initialScale = 0.12f,
            transformOrigin = transformOrigin,
            animationSpec = tween(durationMillis = 240, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
        ) + fadeIn(animationSpec = tween(durationMillis = 160)),
        exit = scaleOut(
            targetScale = 0.08f,
            transformOrigin = transformOrigin,
            animationSpec = tween(durationMillis = 190, easing = FastOutLinearInEasing)
        ) + fadeOut(animationSpec = tween(durationMillis = 150)),
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xF20B0E16), // Frosted obsidian glass
            border = null,
            elevation = 16.dp,
            modifier = Modifier
                .widthIn(min = 220.dp, max = 290.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { }
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                when (displayType) {
                    SeriesPlayerPopupType.SUBTITLES -> {
                        Text(
                            text = "SUBTITLES",
                            color = Color(0xFF64748B),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                        Divider(
                            color = Color(0xFF161D2B),
                            thickness = 1.dp,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                        )

                        // 1. Add External Subtitle File (VLC Action)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val p = player ?: return@clickable
                                    com.clotube.desktop.ui.utils.SubtitleFilePicker.openSubtitleDialog { path ->
                                        if (p.loadExternalSubtitle(path)) {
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

                        Divider(
                            color = Color(0xFF161D2B),
                            thickness = 1.dp,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                        )

                        // 2. Active External Subtitle Entry (if loaded)
                        player?.externalSubtitleName?.let { extName ->
                            SeriesMenuOptionItem(
                                label = "[External] $extName",
                                isSelected = currentSubtitleId == -99,
                                onClick = {
                                    onSelectSubtitle(-99)
                                }
                            )
                        }

                        // 3. Subtitles Off Option
                        SeriesMenuOptionItem(
                            label = "Subtitles Off",
                            isSelected = currentSubtitleId == -1,
                            onClick = {
                                player?.setSubtitleTrack(-1, isOff = true)
                                onSelectSubtitle(-1)
                            }
                        )

                        // 4. Embedded Streams from Media Container
                        val spuTracks = player?.getSubtitleTracks() ?: emptyList()
                        spuTracks.filter { it.first != -1 }.forEach { track ->
                            SeriesMenuOptionItem(
                                label = track.second,
                                isSelected = currentSubtitleId == track.first,
                                onClick = {
                                    onSelectSubtitle(track.first)
                                }
                            )
                        }
                    }

                    SeriesPlayerPopupType.AUDIO -> {
                        Text(
                            text = "AUDIO TRACK",
                            color = Color(0xFF64748B),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                        Divider(
                            color = Color(0xFF161D2B),
                            thickness = 1.dp,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                        )

                        val audioTracks = player?.getAudioTracks() ?: emptyList()
                        if (audioTracks.isEmpty()) {
                            SeriesMenuOptionItem(
                                label = "Default Audio",
                                isSelected = true,
                                onClick = onDismiss
                            )
                        } else {
                            audioTracks.forEach { (trackId, trackDesc) ->
                                SeriesMenuOptionItem(
                                    label = trackDesc,
                                    isSelected = trackId == currentAudioId,
                                    onClick = { onSelectAudio(trackId, trackDesc) }
                                )
                            }
                        }
                    }

                    SeriesPlayerPopupType.SPEED -> {
                        Text(
                            text = "PLAYBACK SPEED",
                            color = Color(0xFF64748B),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                        Divider(
                            color = Color(0xFF161D2B),
                            thickness = 1.dp,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                        )

                        listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                            SeriesMenuOptionItem(
                                label = "${speed}x" + if (speed == 1.0f) " (Normal)" else "",
                                isSelected = currentSpeed == speed,
                                onClick = { onSelectSpeed(speed) }
                            )
                        }
                    }

                    SeriesPlayerPopupType.NONE -> {}
                }
            }
        }
    }
}

@Composable
private fun SeriesMenuOptionItem(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .background(
                when {
                    isSelected -> Color(0xFF141C2B)
                    isHovered -> Color(0xFF0F1522)
                    else -> Color.Transparent
                }
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = if (isSelected) ClotubeStudioTokens.CinemaCobalt else if (isHovered) Color(0xFFE2E8F0) else Color(0xFFCBD5E1),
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

@Composable
private fun IsolatedSeriesPlayerTimecode(
    player: VideoPlayer? = null,
    currentEpisodeId: String = "",
    timeMsProvider: () -> Long,
    durationMsProvider: () -> Long,
    showRemainingTime: Boolean,
    onToggleRemainingTime: () -> Unit,
    formatTime: (Long) -> String,
    modifier: Modifier = Modifier
) {
    val latestTimeMsProvider by rememberUpdatedState(timeMsProvider)
    val latestDurationMsProvider by rememberUpdatedState(durationMsProvider)
    val latestFormatTime by rememberUpdatedState(formatTime)

    val quantizedTick by remember(currentEpisodeId, player) {
        derivedStateOf { latestTimeMsProvider().coerceAtLeast(0L) / 250L }
    }
    val displayCurrentMs by remember(currentEpisodeId, player) {
        derivedStateOf { quantizedTick * 250L }
    }
    val displayDurationMs by remember(currentEpisodeId, player) {
        derivedStateOf { latestDurationMsProvider().coerceAtLeast(0L) }
    }
    val formattedCurrent by remember(currentEpisodeId, player) {
        derivedStateOf { latestFormatTime(displayCurrentMs) }
    }
    val formattedRightSide by remember(currentEpisodeId, player, showRemainingTime) {
        derivedStateOf {
            if (showRemainingTime && displayDurationMs > 0L) {
                val remainingMs = (displayDurationMs - displayCurrentMs).coerceAtLeast(0L)
                "-${latestFormatTime(remainingMs)}"
            } else {
                latestFormatTime(displayDurationMs)
            }
        }
    }

    val hoverInteraction = remember { MutableInteractionSource() }
    val isHovered by hoverInteraction.collectIsHoveredAsState()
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
            text = formattedCurrent,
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
            text = formattedRightSide,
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
    currentEpisodeId: String = "",
    isPlayerSynced: Boolean = true,
    timeMsProvider: () -> Long,
    durationMsProvider: () -> Long,
    onScrubbingStateChange: ((Boolean) -> Unit)? = null,
    onSeek: ((Long) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var isScrubbing by remember(currentEpisodeId) { mutableStateOf(false) }
    var scrubProgress by remember(currentEpisodeId) { mutableFloatStateOf(0f) }
    var isTimelineHovered by remember(currentEpisodeId) { mutableStateOf(false) }
    var hoverFraction by remember(currentEpisodeId) { mutableFloatStateOf(0f) }
    var optimisticSeekMs by remember(currentEpisodeId, player?.boundMediaId) { mutableLongStateOf(-1L) }
    var optimisticSetAtMs by remember(currentEpisodeId, player?.boundMediaId) { mutableLongStateOf(0L) }
    val density = LocalDensity.current

    val synced = isPlayerSynced && (player == null || player.boundMediaId.isEmpty() || currentEpisodeId.isEmpty() || player.boundMediaId == currentEpisodeId)

    val currentPlayer by rememberUpdatedState(player)
    val currentSynced by rememberUpdatedState(synced)
    val currentTimeProvider by rememberUpdatedState(timeMsProvider)
    val currentDurationProvider by rememberUpdatedState(durationMsProvider)
    val currentOnScrubbingStateChange by rememberUpdatedState(onScrubbingStateChange)
    val currentOnSeek by rememberUpdatedState(onSeek)

    // Clear optimistic seek lock once LibVLC catches up or 2500ms timeout elapses
    LaunchedEffect(optimisticSeekMs) {
        val targetMs = optimisticSeekMs
        if (targetMs < 0L) return@LaunchedEffect
        while (isActive && optimisticSeekMs == targetMs) {
            val elapsed = System.currentTimeMillis() - optimisticSetAtMs
            val curTime = currentTimeProvider().let { t ->
                if (t > 0L) t else (currentPlayer?.currentTimeMs ?: 0L)
            }
            if (kotlin.math.abs(curTime - targetMs) <= 2500L || elapsed > 2500L) {
                optimisticSeekMs = -1L
                break
            }
            delay(100L)
        }
    }

    val rawFraction by remember {
        derivedStateOf {
            if (!currentSynced) return@derivedStateOf 0f
            val totalMs = currentDurationProvider().let { d ->
                if (d > 0L) d else (currentPlayer?.totalDurationMs ?: 0L)
            }
            if (totalMs > 0L) {
                val effMs = if (optimisticSeekMs >= 0L && (System.currentTimeMillis() - optimisticSetAtMs) <= 2500L) {
                    optimisticSeekMs
                } else {
                    val cur = currentTimeProvider().let { t ->
                        if (t > 0L) t else (currentPlayer?.currentTimeMs ?: 0L)
                    }
                    (cur.coerceAtLeast(0L) / 250L) * 250L
                }
                (effMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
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
        val isSeekable = currentSynced && currentDurationProvider() > 0L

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
                        isScrubbing = false
                        currentOnScrubbingStateChange?.invoke(false)

                        if (currentSynced) {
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
                                    currentPlayer?.seekToTime(targetMs)
                                }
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
            Box(
                modifier = Modifier
                    .fillMaxWidth(currentFraction.coerceIn(0.001f, 1f))
                    .height(trackHeight)
                    .clip(RoundedCornerShape(3.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color(0xFF2563EB), ClotubeStudioTokens.CinemaCobalt)
                        )
                    )
            )

            // Scrubber Thumb (ClotubeStudioTokens.CinemaCobalt)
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

            // Floating Magnetic Timecode Tooltip Bubble (High-contrast glass)
            val tooltipDurationMs = currentDurationProvider().let { d ->
                if (d > 0L) d else (currentPlayer?.totalDurationMs ?: 0L)
            }
            if ((isTimelineHovered || isScrubbing) && tooltipDurationMs > 0L) {
                val previewFraction = if (isScrubbing) currentFraction else hoverFraction
                val previewTimeMs = (previewFraction * tooltipDurationMs).toLong()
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
private fun SeriesBottomTransportBar(
    player: VideoPlayer?,
    currentEpisodeId: String = "",
    isPlayerSynced: Boolean = true,
    timeMsProvider: () -> Long,
    durationMsProvider: () -> Long,
    showRemainingTime: Boolean,
    onToggleRemainingTime: () -> Unit,
    onScrubbingStateChange: (Boolean) -> Unit,
    onSeek: (Long) -> Unit,
    onSeekRelative: ((Long) -> Unit)? = null,
    isFullscreen: Boolean,
    isSettingsMenuOpen: Boolean,
    onPreviousEpisode: (() -> Unit)?,
    onNextEpisode: (() -> Unit)?,
    hasPreviousEpisode: Boolean,
    hasNextEpisode: Boolean,
    onToggleSettingsMenu: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onEnterPip: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier) {
        val isCompact = !isFullscreen && maxWidth < 600.dp
        val isUltraCompact = !isFullscreen && maxWidth < 440.dp

        Column(modifier = Modifier.fillMaxWidth()) {
            // ========================================================
            // 1. FLUID INTERACTIVE TIMELINE SCRUBBER
            // ========================================================
            IsolatedPlayerScrubber(
                player = player,
                currentEpisodeId = currentEpisodeId,
                isPlayerSynced = isPlayerSynced,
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
                FluidTransportIconButton(
                    onClick = { onPreviousEpisode?.invoke() },
                    enabled = hasPreviousEpisode && onPreviousEpisode != null,
                    icon = Icons.Default.SkipPrevious,
                    contentDescription = "Previous Episode (P)",
                    size = 32.dp,
                    iconSize = 20.dp
                )

                FluidTransportIconButton(
                    onClick = {
                        val totalMs = durationMsProvider()
                        if (totalMs > 0L) {
                            if (onSeekRelative != null) {
                                onSeekRelative(-stepMs)
                            } else {
                                val currentMs = timeMsProvider()
                                val newTime = (currentMs - stepMs).coerceIn(0L, totalMs)
                                onSeek(newTime)
                            }
                        }
                    },
                    icon = when (seekSec) {
                        5 -> Icons.Rounded.Replay5
                        30 -> Icons.Rounded.Replay30
                        else -> Icons.Rounded.Replay10
                    },
                    contentDescription = "Rewind ${seekSec}s",
                    size = 30.dp,
                    iconSize = 19.dp
                )

                // Prominent Play/Pause Button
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
                        player?.togglePlayPause()
                    },
                    interactionSource = playInteraction,
                    modifier = Modifier
                        .size(34.dp)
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

                FluidTransportIconButton(
                    onClick = {
                        val totalMs = durationMsProvider()
                        if (totalMs > 0L) {
                            if (onSeekRelative != null) {
                                onSeekRelative(stepMs)
                            } else {
                                val currentMs = timeMsProvider()
                                val newTime = (currentMs + stepMs).coerceIn(0L, totalMs)
                                onSeek(newTime)
                            }
                        }
                    },
                    icon = when (seekSec) {
                        5 -> Icons.Rounded.Forward5
                        30 -> Icons.Rounded.Forward30
                        else -> Icons.Rounded.Forward10
                    },
                    contentDescription = "Forward ${seekSec}s",
                    size = 30.dp,
                    iconSize = 19.dp
                )

                FluidTransportIconButton(
                    onClick = { onNextEpisode?.invoke() },
                    enabled = hasNextEpisode && onNextEpisode != null,
                    icon = Icons.Default.SkipNext,
                    contentDescription = "Next Episode (N)",
                    size = 32.dp,
                    iconSize = 20.dp
                )

                HoverRevealVolumeControl(
                    volume = player?.volume ?: 100,
                    isMuted = player == null || player.isMuted,
                    showSlider = showVolumeSlider,
                    onToggleMute = {
                        val p = player ?: return@HoverRevealVolumeControl
                        if (p.isMuted || p.volume == 0) {
                            p.setMuted(false)
                            if (p.volume == 0) p.setVolumeLevel(100)
                        } else {
                            p.setMuted(true)
                        }
                    },
                    sliderWidth = 76.dp,
                    iconSize = 28.dp,
                    iconGlyphSize = 19.dp,
                    sliderContent = { _, onDragStateChange ->
                        SeriesSlickVolumeSlider(
                            volume = if (player == null || player.isMuted) 0 else player.volume,
                            onVolumeChange = { player?.setVolumeLevel(it) },
                            onDragStateChange = onDragStateChange
                        )
                    },
                    trailingContent = trailingContent
                )
            }

            @Composable
            fun renderRightButtons() {
                LiquidGlassPill {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 4.dp else 6.dp)
                    ) {
                        SettingsGearButton(
                            isOpen = isSettingsMenuOpen,
                            onClick = onToggleSettingsMenu,
                            size = 30.dp,
                            iconSize = 19.dp
                        )

                        if (onEnterPip != null) {
                            FluidTransportIconButton(
                                onClick = onEnterPip,
                                icon = Icons.Rounded.PictureInPictureAlt,
                                contentDescription = "Picture in Picture",
                                size = 30.dp,
                                iconSize = 18.dp
                            )
                        }

                        FluidTransportIconButton(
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
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        renderLeftButtons(showVolumeSlider = false)
                    }
                    IsolatedSeriesPlayerTimecode(
                        player = player,
                        currentEpisodeId = currentEpisodeId,
                        timeMsProvider = timeMsProvider,
                        durationMsProvider = durationMsProvider,
                        showRemainingTime = showRemainingTime,
                        onToggleRemainingTime = onToggleRemainingTime,
                        formatTime = ::formatDuration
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
                // ========================================================
                // 2. TACTILE TRANSPORT CONTROLS ROW
                // ========================================================
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Left Controls: Prev, -10s, Play/Pause, +10s, Next, Volume + Sliding Timer
                    Row(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 4.dp else 10.dp)
                    ) {
                        renderLeftButtons(
                            showVolumeSlider = !isUltraCompact,
                            trailingContent = {
                                Box(modifier = Modifier.padding(start = if (isCompact) 2.dp else 6.dp)) {
                                    IsolatedSeriesPlayerTimecode(
                                        player = player,
                                        currentEpisodeId = currentEpisodeId,
                                        timeMsProvider = timeMsProvider,
                                        durationMsProvider = durationMsProvider,
                                        showRemainingTime = showRemainingTime,
                                        onToggleRemainingTime = onToggleRemainingTime,
                                        formatTime = ::formatDuration
                                    )
                                }
                            }
                        )
                    }

                    // Right Controls: Ambient Mode, Subtitles, Audio, Speed, Fullscreen
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 4.dp else 10.dp)
                    ) {
                        renderRightButtons()
                    }
                }
            }
        }
    }
}

/**
 * High-performance GPU-scaled transport icon button with silk spring physics.
 */
@Composable
private fun FluidTransportIconButton(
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

@Composable
private fun SeriesSlickVolumeSlider(
    volume: Int,
    onVolumeChange: (Int) -> Unit,
    onDragStateChange: (Boolean) -> Unit = {}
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
        modifier = Modifier
            .width(76.dp)
            .height(24.dp)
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
