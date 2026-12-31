package com.clotube.desktop.ui.screens

import androidx.compose.animation.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.net.URI
import kotlin.math.abs
import kotlin.math.roundToInt
import com.clotube.desktop.media.WatchPartySyncController
import com.clotube.desktop.data.ContinueWatchingDisplayData
import com.clotube.desktop.chat.WatchPartyChatManager
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.data.DesktopContinueWatchingItem
import com.clotube.desktop.data.DesktopContinueWatchingSnapshotStore
import com.clotube.desktop.data.DesktopGlobalSearchEngine
import com.clotube.desktop.data.DesktopTmdbKeyManager
import com.clotube.desktop.ui.components.DesktopTmdbKeyPromptDialog
import com.clotube.desktop.data.DesktopLibraryCache
import com.clotube.desktop.data.DesktopSearchHistoryManager
import com.clotube.desktop.data.DesktopSeriesCache
import com.clotube.desktop.data.DesktopWatchHistoryManager
import com.clotube.desktop.data.DesktopWatchHistorySync
import com.clotube.desktop.data.DesktopWatchlistManager
import com.clotube.desktop.data.DesktopWatchlistSync
import com.clotube.desktop.data.WatchlistMediaType
import com.clotube.desktop.data.WatchlistStatus
import com.clotube.desktop.image.DesktopCanonicalImageCache
import com.clotube.desktop.image.rememberCanonicalArtwork
import com.clotube.desktop.media.VideoPlayer
import com.clotube.desktop.media.LanShareServer
import com.clotube.desktop.media.LocalStreamServer
import com.clotube.desktop.media.WatchPartyHostManager
import com.clotube.desktop.media.WatchPartyMediaMetadata
import com.clotube.desktop.ui.components.WatchPartyCallbackBridge
import com.clotube.desktop.ui.components.WatchPartyPipSnapshot
import com.clotube.desktop.model.DesktopEpisode
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.model.GlobalSearchResult
import com.clotube.desktop.ui.components.ExternalTitlePreviewModal
import com.clotube.desktop.ui.components.HeroCarouselEntry
import com.clotube.desktop.ui.components.HeroCarouselState
import com.clotube.desktop.ui.components.HeroStackedCarousel
import com.clotube.desktop.ui.components.ImdbStyleTitleDetailScreen
import com.clotube.desktop.ui.components.YouTubeAmbientWorkspaceOverlay
import com.clotube.desktop.ui.components.resolveRelatedTitleToGlobalSearchResult
import com.clotube.desktop.ui.state.HeroSlotState
import com.clotube.desktop.ui.state.HeroSlotStateMachine
import com.clotube.desktop.ui.components.DesktopFramePacer
import com.clotube.desktop.ui.components.WatchPartyChatDrawer
import com.clotube.desktop.ui.components.WatchPartyChatHostPanel
import com.clotube.desktop.ui.components.WatchPartyOpenChatInviteToast
import com.clotube.desktop.ui.components.WatchPartyChatMediaViewer
import com.clotube.desktop.ui.components.WatchPartyHostClosedModal
import com.clotube.desktop.ui.components.DesktopMoviePipOverlay
import com.clotube.desktop.ui.components.GlobalPipWindowManager
import com.clotube.desktop.ui.components.MoviePipSession
import com.clotube.desktop.ui.components.PipResizeCorner
import com.clotube.desktop.ui.motion.FluidEntranceContainer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.clotube.desktop.ui.motion.AmbientGlassConfig
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LiquidGlassMorphContainer
import com.clotube.desktop.ui.motion.LocalAmbientGlassConfig
import com.clotube.desktop.ui.motion.LocalPosterTransitionState
import com.clotube.desktop.ui.motion.LocalTabBarMinimizeState
import com.clotube.desktop.ui.motion.PosterTransitionState
import com.clotube.desktop.ui.motion.rememberTabBarMinimizeState
import com.clotube.desktop.ui.motion.scrollTransitionItem
import com.clotube.desktop.ui.motion.symbolBounce
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import com.clotube.desktop.ui.theme.TypographicFallbackPoster
import com.clotube.desktop.lifecycle.AppLifecycleManager
import com.clotube.desktop.network.DesktopNetworkMonitor
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DesktopNavSection(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    MOVIES("Movies", Icons.Rounded.Movie),
    SERIES("Series", Icons.Rounded.Tv),
    WATCHLIST("Watchlist", Icons.Rounded.Bookmarks),
    DISCOVER("Discover", Icons.Rounded.Explore),
    RECENTS("Recents", Icons.Rounded.History),
    SETTINGS("Settings", Icons.Rounded.Settings);

    companion object {
        // Compatibility alias so legacy DesktopNavSection.TV_SERIES calls resolve to SERIES
        val TV_SERIES: DesktopNavSection get() = SERIES
    }
}

private data class GuestWatchPartySession(
    val streamUrl: String,
    val syncUrl: String,
    val sessionToken: String,
    val title: String = "Watch Party Stream",
    val nickname: String = ""
)

private sealed interface DesktopActiveView {
    data class GuestWatchParty(val session: GuestWatchPartySession) : DesktopActiveView
    data class Series(val series: DesktopMediaItem, val episodeId: String?) : DesktopActiveView
    data class Movie(val movie: DesktopMediaItem) : DesktopActiveView
    data class Library(val section: DesktopNavSection) : DesktopActiveView
}

private data class PipResizeAnchor(
    val corner: PipResizeCorner,
    val startRect: Rect,
    val startWidthPx: Float
)

private class ActiveMoviePlayerHolder(var session: MoviePipSession? = null)
private class PipOwnerPlayerHolder(var player: VideoPlayer? = null)

private const val PIP_ASPECT_RATIO = 16f / 9f
private val PIP_DEFAULT_WIDTH = 320.dp
private val PIP_MIN_WIDTH = 224.dp
private val PIP_MAX_WIDTH = 560.dp
private val PIP_EDGE_MARGIN = 16.dp

private data class NavHistoryEntry(
    val section: DesktopNavSection,
    val seriesDetail: DesktopMediaItem? = null,
    val moviePlayer: DesktopMediaItem? = null,
    val searchQuery: String = "",
    val isSearchOverlayOpen: Boolean = false,
    val titleDetailResult: GlobalSearchResult? = null
)

// [4.7] Hoisted immutable graphics tokens to prevent 60fps GC allocation churn
private val CardBottomScrimBrush = Brush.verticalGradient(
    listOf(Color.Transparent, Color(0xCC05070B), Color(0xF205070B))
)
private val CardSurfaceColor = Color(0xFF0F1420)
private val CardBorderColor = Color(0xFF1B2333)
private val CardShape = RoundedCornerShape(12.dp)
private val ChipShape = RoundedCornerShape(18.dp)
private val ChipActiveColor = Color(0xFF2563EB)
private val ChipInactiveColor = Color(0xFF111622)
private val ChipBorderColor = Color(0xFF1E2638)
private val BadgeShape = RoundedCornerShape(4.dp)
private val BadgeBackground = Color(0xCC000000)
private val CardProgressTrackColor = Color(0x661E293B)
private val CardProgressFillColor = ClotubeStudioTokens.CinemaCobalt
private val SeriesCardPosterShape = RoundedCornerShape(10.dp)
private val SeriesCardHoverSheenBrush = Brush.verticalGradient(
    colors = listOf(Color(0x2EFFFFFF), Color.Transparent)
)

private fun calculatePortraitColumns(
    availableWidth: Dp,
    minCardWidth: Dp = 185.dp,
    spacing: Dp = 16.dp
): Int {
    if (availableWidth <= 0.dp) return 2
    return ((availableWidth + spacing) / (minCardWidth + spacing))
        .toInt()
        .coerceAtLeast(2)
}

private fun calculateLandscapeColumns(
    availableWidth: Dp,
    minCardWidth: Dp = 260.dp,
    spacing: Dp = 16.dp
): Int {
    if (availableWidth <= 0.dp) return 1
    return ((availableWidth + spacing) / (minCardWidth + spacing))
        .toInt()
        .coerceAtLeast(1)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DesktopHomeScreen(
    userEmail: String,
    userName: String,
    accessToken: String = "",
    userAvatarUrl: String = "",
    onSignOut: () -> Unit,
    activeSection: DesktopNavSection = DesktopNavSection.HOME,
    onNavigateSection: (DesktopNavSection) -> Unit = {},
    featuredItem: DesktopMediaItem? = null,
    continueWatching: List<DesktopMediaItem> = emptyList(),
    movies: List<DesktopMediaItem> = emptyList(),
    series: List<DesktopMediaItem> = emptyList(),
    onMediaClick: (DesktopMediaItem) -> Unit = {},
    onClearHistory: () -> Unit = {},
    onRemoveHistoryItem: (DesktopMediaItem) -> Unit = {},
    isAppFullscreen: Boolean = false,
    onFullscreenToggle: (Boolean) -> Unit = {},
    isFullscreen: Boolean = isAppFullscreen,
    onToggleFullscreen: () -> Unit = { onFullscreenToggle(!isAppFullscreen) },
    onRefresh: () -> Unit = {},
    onRescan: () -> Unit = onRefresh,
    isSyncing: Boolean = false,
    modifier: Modifier = Modifier
) {
    val effectiveFullscreen = isFullscreen || isAppFullscreen
    var currentSection by remember(activeSection) { mutableStateOf(activeSection) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearchFieldFocused by remember { mutableStateOf(false) }
    var isTrailerFullscreen by remember { mutableStateOf(false) }
    var isSearchDetailOpen by remember { mutableStateOf(false) }
    var previewExternalResult by remember { mutableStateOf<GlobalSearchResult?>(null) }
    var targetedEpisodeId by remember { mutableStateOf<String?>(null) }
    var pendingSeriesInitialSeekMs by remember { mutableLongStateOf(0L) }
    var pendingSeriesInitialDurationMs by remember { mutableLongStateOf(0L) }
    var pendingSeriesFromContinueWatching by remember { mutableStateOf(false) }
    var pendingMovieInitialSeekMs by remember { mutableLongStateOf(0L) }
    var pendingMovieInitialDurationMs by remember { mutableLongStateOf(0L) }
    var pendingFromContinueWatching by remember { mutableStateOf(false) }
    val searchFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    var selectedSeriesForDetail by remember { mutableStateOf<DesktopMediaItem?>(null) }
    var selectedMovieForPlayer by remember { mutableStateOf<DesktopMediaItem?>(null) }
    var activeGuestWatchPartySession by remember { mutableStateOf<GuestWatchPartySession?>(null) }
    var showJoinWatchPartyDialog by remember { mutableStateOf(false) }
    var watchPartyAnchorBounds by remember { mutableStateOf<Rect?>(null) }
    var watchPartyEndedReason by remember { mutableStateOf<String?>(null) }
    var pipSession by remember { mutableStateOf<MoviePipSession?>(null) }
    var expandedPlayerSession by remember { mutableStateOf<MoviePipSession?>(null) }
    val activeMoviePlayerHolder = remember { ActiveMoviePlayerHolder() }
    val pipOwnerHolder = remember { PipOwnerPlayerHolder() }
    var pipOffsetPx by remember { mutableStateOf<Offset?>(null) }
    var pipWidthDp by remember { mutableStateOf(PIP_DEFAULT_WIDTH) }
    var rootContainerSize by remember { mutableStateOf(IntSize.Zero) }
    var resizeStartAnchor by remember { mutableStateOf<PipResizeAnchor?>(null) }
    var activeTitleDetailResult by remember { mutableStateOf<GlobalSearchResult?>(null) }
    var isSearchOverlayOpen by remember { mutableStateOf(false) }
    var watchlistScrollTarget by remember { mutableStateOf<WatchlistScrollTarget?>(null) }
    var watchHistoryRevision by remember { mutableIntStateOf(0) }
    var isSidebarOpen by remember { mutableStateOf(false) }
    val savedTmdbCred by DesktopTmdbKeyManager.credentialState.collectAsState()
    val tmdbDontAsk by DesktopTmdbKeyManager.dontAskState.collectAsState()
    val tmdbAuthError by DesktopTmdbKeyManager.authErrorState.collectAsState()
    val needsTmdbKey = savedTmdbCred.isBlank() || tmdbAuthError != null
    var focusTmdbOnSettings by remember { mutableStateOf(false) }
    var focusTmdbTrigger by remember { mutableIntStateOf(0) }
    var showTmdbKeyPrompt by remember { mutableStateOf(false) }
    var activeTmdbPromptSource by remember { mutableStateOf<String?>(null) }
    var discoverPopupDismissedThisVisit by remember { mutableStateOf(false) }
    var searchPopupDismissedThisSession by remember { mutableStateOf(false) }
    var lastAuthErrorSeenForDiscover by remember { mutableStateOf<String?>(null) }
    var lastAuthErrorSeenForSearch by remember { mutableStateOf<String?>(null) }
    val backStack = remember { mutableStateListOf<NavHistoryEntry>() }
    val forwardStack = remember { mutableStateListOf<NavHistoryEntry>() }
    val coroutineScope = rememberCoroutineScope()

    fun savePipProgress(session: MoviePipSession) {
        if (session.isGuestWatchParty) return
        val player = session.player
        if (player.isDisposed) return
        val meta = session.seriesMeta
        val durMs = meta?.durationMs?.takeIf { it > 0L } ?: player.totalDurationMs
        if (durMs <= 0L) return
        if (player.boundMediaId.isNotEmpty() && player.boundMediaId != session.mediaId) return
        val curMs = player.currentTimeMs
        if (userEmail.isBlank() || curMs <= 1000L) return
        try {
            if (meta != null) {
                DesktopWatchHistoryManager.recordPlaybackProgress(
                    email = userEmail,
                    fileId = meta.episodeId,
                    title = meta.episodeTitle,
                    positionMs = curMs,
                    durationMs = durMs,
                    isSeries = true,
                    seriesId = meta.seriesId,
                    seasonNumber = meta.seasonNumber,
                    episodeNumber = meta.episodeNumber,
                    accessToken = accessToken
                )
                if (durMs > 0L && curMs >= (durMs * 0.9).toLong()) {
                    DesktopWatchHistoryManager.setEpisodeWatched(
                        email = userEmail,
                        fileId = meta.episodeId,
                        isWatched = true,
                        seriesId = meta.seriesId,
                        seasonNumber = meta.seasonNumber,
                        episodeNumber = meta.episodeNumber,
                        title = meta.episodeTitle,
                        durationMs = durMs
                    )
                }
                DesktopWatchHistorySync.pushHistoryAsync(force = !player.isPlaying)
            } else {
                DesktopWatchHistoryManager.recordPlaybackProgress(
                    email = userEmail,
                    fileId = session.movie.id,
                    title = session.movie.title,
                    positionMs = curMs,
                    durationMs = durMs,
                    isSeries = false,
                    accessToken = accessToken
                )
                DesktopWatchHistorySync.pushHistoryAsync(force = !player.isPlaying)
            }
        } catch (t: Throwable) {
            System.err.println("[HomePip] Failed to save watch progress: ${t.message}")
        }
    }

    fun teardownPipWatchPartyIfNeeded(
        session: MoviePipSession,
        isAppExitOrSignOut: Boolean = false,
        enterIdleForHost: Boolean = true
    ) {
        val controller = session.watchPartySyncController
        if (session.isWatchPartyHost) {
            try { session.player.applyTemporarySyncRate(session.player.playbackSpeed) } catch (_: Throwable) {}
            if (isAppExitOrSignOut) {
                WatchPartyHostManager.stopHostSession("host_closed")
            } else if (enterIdleForHost) {
                // Closing PiP returns Host Watch Party to idle lobby; Guests stay connected.
                WatchPartyHostManager.enterIdleIfActive()
            }
        } else if (session.isGuestWatchParty) {
            WatchPartyChatManager.detachWatchPartySync(controller)
            try { session.player.applyTemporarySyncRate(session.player.playbackSpeed) } catch (_: Throwable) {}
            try { controller?.stop(broadcastEnd = false) } catch (_: Exception) {}
        }
    }

    fun closeAndReleasePip(isAppExitOrSignOut: Boolean = false, enterIdleForHost: Boolean = true) {
        val current = pipSession ?: return
        pipSession = null
        pipOwnerHolder.player = null
        if (!current.isGuestWatchParty) {
            savePipProgress(current)
        }
        teardownPipWatchPartyIfNeeded(
            current,
            isAppExitOrSignOut = isAppExitOrSignOut,
            enterIdleForHost = enterIdleForHost
        )
        current.player.release()
        if (!current.isGuestWatchParty) {
            watchHistoryRevision++
        }
    }

    fun minimizeActiveMovieToPip(): Boolean {
        val active = activeMoviePlayerHolder.session ?: return false
        when {
            active.isGuestWatchParty -> if (activeGuestWatchPartySession == null) return false
            active.isSeries -> if (selectedSeriesForDetail == null) return false
            else -> if (selectedMovieForPlayer == null) return false
        }
        if (active.player.boundMediaId.isNotEmpty() && active.player.boundMediaId != active.mediaId) {
            return false
        }
        val existingPip = pipSession
        if (existingPip != null && existingPip.player !== active.player) {
            closeAndReleasePip()
        }
        val sessionForPip = if (!active.isGuestWatchParty && WatchPartyHostManager.isActive) {
            active.copy(
                watchPartySyncController = WatchPartyHostManager.controller,
                isWatchPartyHost = true,
                watchPartyHostShareUrl = WatchPartyHostManager.shareUrl,
                watchPartyHostSyncUrl = WatchPartyHostManager.syncUrl,
                watchPartyHostToken = WatchPartyHostManager.sessionToken,
                watchPartyHostGuestCount = WatchPartyHostManager.guestCount,
                watchPartyFanOutBuffer = WatchPartyHostManager.fanOutBuffer,
                watchPartyCallbackBridge = WatchPartyHostManager.callbackBridge
            )
        } else {
            active
        }
        pipOwnerHolder.player = sessionForPip.player
        pipSession = sessionForPip
        expandedPlayerSession = null
        activeMoviePlayerHolder.session = null
        return true
    }

    fun triggerWatchPartyEndedByHost(reason: String) {
        val safeReason = reason.trim().ifBlank { "host_closed" }
        val targetPip = pipSession?.takeIf { it.isGuestWatchParty }
        val targetActive = activeMoviePlayerHolder.session?.takeIf { it.isGuestWatchParty }
        val targetExpanded = expandedPlayerSession?.takeIf { it.isGuestWatchParty }
        val targetPlayer = targetPip?.player ?: targetActive?.player ?: targetExpanded?.player
        val targetController = targetPip?.watchPartySyncController
            ?: targetActive?.watchPartySyncController
            ?: targetExpanded?.watchPartySyncController
        try {
            targetPlayer?.setMuted(true)
            targetPlayer?.pause()
            targetPlayer?.stop()
        } catch (_: Throwable) {}
        try {
            targetController?.stop(broadcastEnd = false)
        } catch (_: Exception) {}
        if (watchPartyEndedReason == null) {
            if (effectiveFullscreen) {
                onToggleFullscreen()
            }
            watchPartyEndedReason = safeReason
        }
        WatchPartyChatManager.suppressHostClosedNotice()
    }

    fun dismissWatchPartyEndedModal() {
        val targetPip = pipSession?.takeIf { it.isGuestWatchParty }
        val targetActive = activeMoviePlayerHolder.session?.takeIf { it.isGuestWatchParty }
        val targetExpanded = expandedPlayerSession?.takeIf { it.isGuestWatchParty }
        val playersToRelease = listOfNotNull(
            targetPip?.player,
            targetActive?.player,
            targetExpanded?.player
        ).distinct()
        val controllersToStop = listOfNotNull(
            targetPip?.watchPartySyncController,
            targetActive?.watchPartySyncController,
            targetExpanded?.watchPartySyncController
        ).distinct()
        if (targetPip != null) {
            pipSession = null
            pipOwnerHolder.player = null
        }
        if (targetActive != null) {
            activeMoviePlayerHolder.session = null
        }
        if (targetExpanded != null) {
            expandedPlayerSession = null
        }
        activeGuestWatchPartySession = null
        watchPartyEndedReason = null
        Thread({
            for (c in controllersToStop) {
                try { c.stop(broadcastEnd = false) } catch (_: Exception) {}
            }
            for (p in playersToRelease) {
                try { p.release() } catch (_: Throwable) {}
            }
        }, "Clotube-WatchPartyEnd-Teardown").apply {
            isDaemon = true
            start()
        }
        if (currentSection != DesktopNavSection.HOME || selectedMovieForPlayer != null || selectedSeriesForDetail != null) {
            selectedMovieForPlayer = null
            selectedSeriesForDetail = null
            currentSection = DesktopNavSection.HOME
            onNavigateSection(DesktopNavSection.HOME)
        }
    }

    fun clearPendingSeriesNavigation() {
        targetedEpisodeId = null
        pendingSeriesInitialSeekMs = 0L
        pendingSeriesInitialDurationMs = 0L
        pendingSeriesFromContinueWatching = false
    }

    fun clearPendingMovieNavigation() {
        pendingMovieInitialSeekMs = 0L
        pendingMovieInitialDurationMs = 0L
        pendingFromContinueWatching = false
    }

    fun prepareMovieNavigation(movie: DesktopMediaItem) {
        val activeGuest = activeMoviePlayerHolder.session?.takeIf { it.isGuestWatchParty }
        if (activeGuest != null) {
            activeMoviePlayerHolder.session = null
            teardownPipWatchPartyIfNeeded(activeGuest)
            activeGuest.player.release()
        }
        activeGuestWatchPartySession = null
        val activePip = pipSession
        if (activePip != null && !activePip.isGuestWatchParty && !activePip.isSeries && activePip.movie.id == movie.id) {
            expandedPlayerSession = activePip
            pipSession = null
            pipOwnerHolder.player = null
        } else {
            closeAndReleasePip(enterIdleForHost = false)
            expandedPlayerSession = null
            activeMoviePlayerHolder.session = null
        }
    }

    fun prepareSeriesNavigation(seriesId: String, targetEpisodeId: String? = null) {
        val activeGuest = activeMoviePlayerHolder.session?.takeIf { it.isGuestWatchParty }
        if (activeGuest != null) {
            activeMoviePlayerHolder.session = null
            teardownPipWatchPartyIfNeeded(activeGuest)
            activeGuest.player.release()
        }
        activeGuestWatchPartySession = null
        val activePip = pipSession
        if (activePip != null &&
            !activePip.isGuestWatchParty &&
            activePip.isSeries &&
            activePip.seriesMeta?.seriesId == seriesId &&
            (targetEpisodeId == null || activePip.seriesMeta.episodeId == targetEpisodeId)
        ) {
            expandedPlayerSession = activePip
            pipSession = null
            pipOwnerHolder.player = null
        } else {
            closeAndReleasePip(enterIdleForHost = false)
            expandedPlayerSession = null
            activeMoviePlayerHolder.session = null
        }
    }

    fun releaseAllPipSessionsOnExit() {
        val activeHolder = activeMoviePlayerHolder.session
        activeMoviePlayerHolder.session = null
        pipOwnerHolder.player = null
        val activePip = pipSession
        pipSession = null
        val activeExpanded = expandedPlayerSession
        expandedPlayerSession = null
        if (activePip != null) {
            if (!activePip.isGuestWatchParty) savePipProgress(activePip)
            teardownPipWatchPartyIfNeeded(activePip, isAppExitOrSignOut = true)
            activePip.player.release()
        }
        if (activeExpanded != null && activeExpanded.player !== activePip?.player) {
            if (!activeExpanded.isGuestWatchParty) savePipProgress(activeExpanded)
            teardownPipWatchPartyIfNeeded(activeExpanded, isAppExitOrSignOut = true)
            activeExpanded.player.release()
        }
        if (activeHolder != null && activeHolder.player !== activePip?.player && activeHolder.player !== activeExpanded?.player) {
            teardownPipWatchPartyIfNeeded(activeHolder, isAppExitOrSignOut = true)
        }
        // Always ensure any idle/lobby Host Watch Party and decoupled Chat Server stop cleanly on app exit or sign-out.
        GlobalPipWindowManager.clear()
        WatchPartyChatManager.shutdownOnExit()
        WatchPartyHostManager.stopHostSession("host_closed")
    }

    // Bind PiP fallback callbacks while a Guest or Host Watch Party is minimized (screen unmounted).
    LaunchedEffect(
        pipSession?.player,
        pipSession?.isGuestWatchParty,
        pipSession?.isWatchPartyHost,
        pipSession?.watchPartyCallbackBridge
    ) {
        val session = pipSession ?: return@LaunchedEffect
        val bridge = session.watchPartyCallbackBridge ?: return@LaunchedEffect
        if (!session.isGuestWatchParty && !session.isWatchPartyHost) return@LaunchedEffect
        val pipPlayer = session.player
        bridge.stateProvider = {
            val rawPlaying = pipPlayer.intendedPlayingState ?: pipPlayer.isPlaying
            WatchPartySyncController.PlaybackSnapshot(
                posMs = pipPlayer.currentTimeMs.coerceAtLeast(0L),
                isPlaying = session.watchPartySyncController?.currentCanonicalIsPlaying(rawPlaying) ?: rawPlaying,
                isBuffering = pipPlayer.isBuffering,
                isScrubbing = false,
                isFrameReady = pipPlayer.isTargetFrameReady,
                baseRate = pipPlayer.playbackSpeed,
                durationMs = pipPlayer.totalDurationMs.coerceAtLeast(0L),
                lastTrackSwitchEpochMs = pipPlayer.lastTrackSwitchEpochMs
            )
        }
        if (session.isGuestWatchParty) {
            bridge.openChatListener = WatchPartyChatManager.syncOpenChatListener
            WatchPartyChatManager.attachWatchPartySync(session.watchPartySyncController)
            bridge.onPipMetadataUpdated = { incoming ->
                coroutineScope.launch(Dispatchers.Main) {
                    val cur = pipSession
                    if (cur != null && cur.player === pipPlayer) {
                        val merged = (cur.watchPartyMetadata ?: WatchPartyMediaMetadata()).mergeWith(incoming)
                        pipSession = cur.copy(watchPartyMetadata = merged)
                    }
                }
            }
            bridge.onHostClosedSession = { reason ->
                coroutineScope.launch(Dispatchers.Main) {
                    triggerWatchPartyEndedByHost(reason)
                }
            }
            bridge.listener = object : WatchPartySyncController.Listener {
                override fun onJoinState(posMs: Long, isPlaying: Boolean, seq: Long) {
                    coroutineScope.launch(Dispatchers.Main) {
                        if (posMs >= 1000L && abs(pipPlayer.currentTimeMs - posMs) > 1500L) {
                            pipPlayer.seekToTime(posMs)
                        }
                        if (isPlaying) {
                            pipPlayer.play()
                        } else {
                            pipPlayer.pause()
                        }
                    }
                }

                override fun onRemotePlay(posMs: Long, seq: Long, origin: String) {
                    coroutineScope.launch(Dispatchers.Main) {
                        if (posMs > 0L && abs(pipPlayer.currentTimeMs - posMs) > 1500L) {
                            pipPlayer.seekToTime(posMs)
                        }
                        pipPlayer.play()
                    }
                }

                override fun onRemotePause(posMs: Long, seq: Long, origin: String) {
                    coroutineScope.launch(Dispatchers.Main) {
                        pipPlayer.pause()
                        if (posMs > 0L && abs(pipPlayer.currentTimeMs - posMs) > 1500L) {
                            pipPlayer.seekToTime(posMs)
                        }
                    }
                }

                override fun onRemoteSeek(posMs: Long, seq: Long, origin: String) {
                    coroutineScope.launch(Dispatchers.Main) {
                        pipPlayer.seekToTime(posMs.coerceAtLeast(0L))
                    }
                }

                override fun onAdjustPlaybackRate(rate: Float) {
                    coroutineScope.launch(Dispatchers.Main) {
                        pipPlayer.applyTemporarySyncRate(rate)
                    }
                }

                override fun onDriftCorrection(targetPosMs: Long, hostIsPlaying: Boolean, driftMs: Long) {
                    coroutineScope.launch(Dispatchers.Main) {
                        pipPlayer.applyTemporarySyncRate(pipPlayer.playbackSpeed)
                        pipPlayer.seekToTime(targetPosMs.coerceAtLeast(0L))
                        if (hostIsPlaying) {
                            pipPlayer.play()
                        } else {
                            pipPlayer.pause()
                        }
                    }
                }
            }
        } else if (session.isWatchPartyHost) {
            bridge.onPipGuestCountChanged = { count ->
                coroutineScope.launch(Dispatchers.Main) {
                    val cur = pipSession
                    if (cur != null && cur.player === pipPlayer) {
                        pipSession = cur.copy(watchPartyHostGuestCount = count)
                    }
                }
            }
            val pipListener = object : WatchPartySyncController.Listener {
                override fun onRemotePlay(posMs: Long, seq: Long, origin: String) {
                    coroutineScope.launch(Dispatchers.Main) {
                        if (posMs > 0L && abs(pipPlayer.currentTimeMs - posMs) > 1500L) {
                            pipPlayer.seekToTime(posMs)
                        }
                        pipPlayer.play()
                    }
                }

                override fun onRemotePause(posMs: Long, seq: Long, origin: String) {
                    coroutineScope.launch(Dispatchers.Main) {
                        pipPlayer.pause()
                        if (posMs > 0L && abs(pipPlayer.currentTimeMs - posMs) > 1500L) {
                            pipPlayer.seekToTime(posMs)
                        }
                    }
                }

                override fun onRemoteSeek(posMs: Long, seq: Long, origin: String) {
                    coroutineScope.launch(Dispatchers.Main) {
                        pipPlayer.seekToTime(posMs.coerceAtLeast(0L))
                    }
                }
            }
            val pipStateProvider = {
                val rawPlaying = pipPlayer.intendedPlayingState ?: pipPlayer.isPlaying
                WatchPartySyncController.PlaybackSnapshot(
                    posMs = pipPlayer.currentTimeMs.coerceAtLeast(0L),
                    isPlaying = WatchPartyHostManager.controller?.currentCanonicalIsPlaying(rawPlaying) ?: rawPlaying,
                    isBuffering = pipPlayer.isBuffering,
                    isScrubbing = false,
                    isFrameReady = pipPlayer.isTargetFrameReady,
                    baseRate = pipPlayer.playbackSpeed,
                    durationMs = pipPlayer.totalDurationMs.coerceAtLeast(0L),
                    lastTrackSwitchEpochMs = pipPlayer.lastTrackSwitchEpochMs
                )
            }
            WatchPartyHostManager.bindPlayerBridge(
                listener = pipListener,
                stateProvider = pipStateProvider,
                onRestorePlaybackRate = {
                    try { pipPlayer.applyTemporarySyncRate(pipPlayer.playbackSpeed) } catch (_: Throwable) {}
                }
            )
        }
    }

    LaunchedEffect(pipSession?.player, pipSession?.isGuestWatchParty, userEmail) {
        val session = pipSession ?: return@LaunchedEffect
        if (session.isGuestWatchParty) return@LaunchedEffect
        var lastSavedAtMs = System.currentTimeMillis()
        var wasPlaying = session.player.isPlaying
        while (isActive) {
            delay(1000L)
            val playingNow = session.player.isPlaying
            val now = System.currentTimeMillis()
            if (playingNow && now - lastSavedAtMs >= 5000L) {
                savePipProgress(session)
                lastSavedAtMs = now
            } else if (wasPlaying && !playingNow) {
                savePipProgress(session)
                lastSavedAtMs = now
            }
            wasPlaying = playingNow
        }
    }

    DisposableEffect(userEmail) {
        onDispose {
            releaseAllPipSessionsOnExit()
        }
    }

    val recentSearchesRevision = DesktopSearchHistoryManager.recentSearchesRevision.intValue
    val recentSearches = remember(userEmail, recentSearchesRevision) {
        DesktopSearchHistoryManager.getRecentSearches(userEmail)
    }

    // Reset search UI, navigation history, and cached online responses on profile switch
    LaunchedEffect(userEmail) {
        searchQuery = ""
        isSearchFieldFocused = false
        isSearchOverlayOpen = false
        activeTitleDetailResult = null
        isTrailerFullscreen = false
        isSearchDetailOpen = false
        previewExternalResult = null
        isSidebarOpen = false
        backStack.clear()
        forwardStack.clear()
        DesktopGlobalSearchEngine.clearCache()
    }

    LaunchedEffect(selectedMovieForPlayer, selectedSeriesForDetail, activeGuestWatchPartySession, effectiveFullscreen) {
        if (selectedMovieForPlayer != null || selectedSeriesForDetail != null || activeGuestWatchPartySession != null || effectiveFullscreen) {
            isSidebarOpen = false
        }
    }

    val handleSignOut: () -> Unit = {
        releaseAllPipSessionsOnExit()
        activeGuestWatchPartySession = null
        showJoinWatchPartyDialog = false
        searchQuery = ""
        isSearchFieldFocused = false
        isSearchOverlayOpen = false
        activeTitleDetailResult = null
        isTrailerFullscreen = false
        isSearchDetailOpen = false
        previewExternalResult = null
        isSidebarOpen = false
        backStack.clear()
        forwardStack.clear()
        DesktopGlobalSearchEngine.clearCache()
        DesktopSearchHistoryManager.clearMemoryCache()
        onSignOut()
    }

    val posterTransitionState = remember { PosterTransitionState() }

    fun currentHistoryEntry(): NavHistoryEntry = NavHistoryEntry(
        section = currentSection,
        seriesDetail = selectedSeriesForDetail,
        moviePlayer = selectedMovieForPlayer,
        searchQuery = searchQuery,
        isSearchOverlayOpen = isSearchOverlayOpen,
        titleDetailResult = activeTitleDetailResult
    )

    fun applyHistoryEntry(entry: NavHistoryEntry) {
        if (entry.seriesDetail != null) {
            prepareSeriesNavigation(entry.seriesDetail.id)
        } else if (entry.moviePlayer != null) {
            prepareMovieNavigation(entry.moviePlayer)
        } else if (selectedMovieForPlayer != null || selectedSeriesForDetail != null || activeGuestWatchPartySession != null) {
            minimizeActiveMovieToPip()
        }
        val wasInMedia = selectedMovieForPlayer != null || selectedSeriesForDetail != null || activeGuestWatchPartySession != null
        activeGuestWatchPartySession = null
        selectedSeriesForDetail = entry.seriesDetail
        selectedMovieForPlayer = entry.moviePlayer
        activeTitleDetailResult = entry.titleDetailResult
        searchQuery = entry.searchQuery
        isSearchOverlayOpen = entry.isSearchOverlayOpen || entry.searchQuery.isNotBlank() || entry.titleDetailResult != null
        if (entry.seriesDetail == null) {
            clearPendingSeriesNavigation()
        }
        if (entry.moviePlayer == null) {
            clearPendingMovieNavigation()
        }
        currentSection = entry.section
        onNavigateSection(entry.section)
        if (entry.section != DesktopNavSection.SETTINGS) {
            focusTmdbOnSettings = false
        }
        isSidebarOpen = false
        isTrailerFullscreen = false
        isSearchDetailOpen = entry.titleDetailResult != null
        previewExternalResult = null
        if (entry.section != DesktopNavSection.DISCOVER) {
            isSearchFieldFocused = false
            focusManager.clearFocus()
        }
        if (entry.moviePlayer == null && entry.seriesDetail == null) {
            if (wasInMedia) {
                watchHistoryRevision++
            }
            onFullscreenToggle(false)
        }
    }

    fun navigateWithHistory(target: NavHistoryEntry) {
        val current = currentHistoryEntry()
        if (current == target) return
        if (backStack.size >= 50) {
            backStack.removeAt(0)
        }
        backStack.add(current)
        forwardStack.clear()
        applyHistoryEntry(target)
    }

    fun navigateBack() {
        if (backStack.isEmpty()) return
        forwardStack.add(currentHistoryEntry())
        val previous = backStack.removeAt(backStack.lastIndex)
        applyHistoryEntry(previous)
    }

    fun navigateForward() {
        if (forwardStack.isEmpty()) return
        if (backStack.size >= 50) {
            backStack.removeAt(0)
        }
        backStack.add(currentHistoryEntry())
        val next = forwardStack.removeAt(forwardStack.lastIndex)
        applyHistoryEntry(next)
    }

    fun openTitleDetailWithHistory(result: GlobalSearchResult) {
        val snapshot = currentHistoryEntry()
        val target = snapshot.copy(
            isSearchOverlayOpen = true,
            titleDetailResult = result
        )
        navigateWithHistory(target)
    }

    fun closeTitleDetailWithHistory() {
        if (activeTitleDetailResult == null) return
        val target = currentHistoryEntry().copy(
            isSearchOverlayOpen = if (searchQuery.isBlank()) false else isSearchOverlayOpen,
            titleDetailResult = null
        )
        navigateWithHistory(target)
    }

    val openDiscoverAndFocusSearch: (Boolean) -> Unit = { requestFocus ->
        if (selectedMovieForPlayer != null || selectedSeriesForDetail != null || activeGuestWatchPartySession != null) {
            minimizeActiveMovieToPip()
            if (effectiveFullscreen) {
                onToggleFullscreen()
            }
        }
        val needsNavigation = currentSection != DesktopNavSection.DISCOVER ||
            selectedSeriesForDetail != null ||
            selectedMovieForPlayer != null ||
            activeGuestWatchPartySession != null
        if (needsNavigation) {
            posterTransitionState.clear()
            isSidebarOpen = false
            clearPendingSeriesNavigation()
            clearPendingMovieNavigation()
            previewExternalResult = null
            if (effectiveFullscreen) {
                onToggleFullscreen()
            }
            navigateWithHistory(
                NavHistoryEntry(
                    section = DesktopNavSection.DISCOVER,
                    searchQuery = searchQuery,
                    isSearchOverlayOpen = true
                )
            )
            activeGuestWatchPartySession = null
            selectedMovieForPlayer = null
            selectedSeriesForDetail = null
        } else {
            isSidebarOpen = false
            previewExternalResult = null
            isSearchOverlayOpen = true
        }
        if (requestFocus) {
            isSearchFieldFocused = true
            try {
                searchFocusRequester.requestFocus()
            } catch (_: Throwable) {}
        }
    }

    val navigateTo: (DesktopNavSection) -> Unit = { section ->
        posterTransitionState.clear()
        isSidebarOpen = false
        clearPendingSeriesNavigation()
        clearPendingMovieNavigation()
        if (section != DesktopNavSection.SETTINGS) {
            focusTmdbOnSettings = false
        }
        if (section != DesktopNavSection.DISCOVER) {
            isSearchFieldFocused = false
            focusManager.clearFocus()
        }
        isTrailerFullscreen = false
        isSearchDetailOpen = false
        previewExternalResult = null
        minimizeActiveMovieToPip()
        activeGuestWatchPartySession = null
        if (effectiveFullscreen) {
            onToggleFullscreen()
        }
        navigateWithHistory(
            NavHistoryEntry(
                section = section,
                searchQuery = "",
                isSearchOverlayOpen = false,
                titleDetailResult = null
            )
        )
        selectedMovieForPlayer = null
        selectedSeriesForDetail = null
    }

    val openTmdbSettings: () -> Unit = {
        showTmdbKeyPrompt = false
        posterTransitionState.clear()
        isSidebarOpen = false
        clearPendingSeriesNavigation()
        clearPendingMovieNavigation()
        isSearchFieldFocused = false
        focusManager.clearFocus()
        isTrailerFullscreen = false
        isSearchDetailOpen = false
        previewExternalResult = null
        minimizeActiveMovieToPip()
        activeGuestWatchPartySession = null
        if (effectiveFullscreen) {
            onToggleFullscreen()
        }
        focusTmdbOnSettings = true
        focusTmdbTrigger++
        navigateWithHistory(
            NavHistoryEntry(
                section = DesktopNavSection.SETTINGS,
                searchQuery = "",
                isSearchOverlayOpen = false,
                titleDetailResult = null
            )
        )
        selectedMovieForPlayer = null
        selectedSeriesForDetail = null
    }

    // Trigger 1: Show TMDB key prompt when opening Discover without a valid key
    LaunchedEffect(currentSection, needsTmdbKey, tmdbDontAsk, tmdbAuthError) {
        if (currentSection != DesktopNavSection.DISCOVER) {
            discoverPopupDismissedThisVisit = false
        } else if (searchQuery.trim().length < 2 && activeTitleDetailResult == null) {
            val authChanged = tmdbAuthError != null && tmdbAuthError != lastAuthErrorSeenForDiscover
            val shouldPrompt = needsTmdbKey && (
                (!tmdbDontAsk && !discoverPopupDismissedThisVisit) ||
                    (tmdbAuthError != null && (authChanged || !discoverPopupDismissedThisVisit))
                )
            if (shouldPrompt) {
                activeTmdbPromptSource = "DISCOVER"
                lastAuthErrorSeenForDiscover = tmdbAuthError
                showTmdbKeyPrompt = true
            }
        }
    }

    // Trigger 2: Debounced (350 ms) TMDB key prompt when typing in Global Search
    LaunchedEffect(isSearchFieldFocused, searchQuery, needsTmdbKey, tmdbDontAsk, tmdbAuthError) {
        val trimmed = searchQuery.trim()
        if ((isSearchFieldFocused || currentSection == DesktopNavSection.DISCOVER) && trimmed.length >= 2) {
            delay(350L)
            val authChanged = tmdbAuthError != null && tmdbAuthError != lastAuthErrorSeenForSearch
            val shouldPrompt = needsTmdbKey && (
                (!tmdbDontAsk && !searchPopupDismissedThisSession) ||
                    (tmdbAuthError != null && authChanged)
                )
            if (shouldPrompt) {
                activeTmdbPromptSource = "SEARCH"
                lastAuthErrorSeenForSearch = tmdbAuthError
                showTmdbKeyPrompt = true
            }
        }
    }

    // Auto-close prompt as soon as a valid key is active
    LaunchedEffect(needsTmdbKey) {
        if (!needsTmdbKey && showTmdbKeyPrompt) {
            showTmdbKeyPrompt = false
        }
    }

    val filteredMovies = remember(movies, searchQuery) {
        if (searchQuery.isBlank()) movies
        else movies.filter { it.title.contains(searchQuery, ignoreCase = true) }
    }
    val filteredSeries = remember(series, searchQuery) {
        if (searchQuery.isBlank()) series
        else series.filter { it.title.contains(searchQuery, ignoreCase = true) }
    }

    val latestOpenDiscoverAndFocusSearch by rememberUpdatedState(openDiscoverAndFocusSearch)
    val latestNavigateBack by rememberUpdatedState(::navigateBack)
    val latestNavigateForward by rememberUpdatedState(::navigateForward)

    // Keyboard Shortcuts (Ctrl+K to switch to Discover & focus search; Alt+Left/Right history nav; ESC closes Drawer, Modal, Dropdown, then search)
    val dispatcher = remember(focusManager) {
        KeyEventDispatcher { e ->
            if (e.id == KeyEvent.KEY_PRESSED) {
                if ((e.isControlDown || e.isMetaDown) && e.keyCode == KeyEvent.VK_K) {
                    latestOpenDiscoverAndFocusSearch(true)
                    true
                } else if (e.isAltDown && !e.isControlDown && !e.isShiftDown && e.keyCode == KeyEvent.VK_LEFT) {
                    if (backStack.isNotEmpty()) {
                        latestNavigateBack()
                        return@KeyEventDispatcher true
                    }
                    false
                } else if (e.isAltDown && !e.isControlDown && !e.isShiftDown && e.keyCode == KeyEvent.VK_RIGHT) {
                    if (forwardStack.isNotEmpty()) {
                        latestNavigateForward()
                        return@KeyEventDispatcher true
                    }
                    false
                } else if (e.keyCode == KeyEvent.VK_ESCAPE) {
                    val isRecentDropdownOpen = isSearchFieldFocused &&
                        searchQuery.trim().length < 2 &&
                        recentSearches.isNotEmpty()
                    when {
                        isSidebarOpen -> {
                            isSidebarOpen = false
                            true
                        }
                        previewExternalResult != null -> {
                            previewExternalResult = null
                            true
                        }
                        isTrailerFullscreen || isSearchDetailOpen -> {
                            false
                        }
                        isRecentDropdownOpen -> {
                            isSearchFieldFocused = false
                            focusManager.clearFocus()
                            true
                        }
                        searchQuery.isNotBlank() -> {
                            searchQuery = ""
                            isSearchFieldFocused = false
                            focusManager.clearFocus()
                            true
                        }
                        isSearchFieldFocused -> {
                            isSearchFieldFocused = false
                            focusManager.clearFocus()
                            true
                        }
                        else -> false
                    }
                } else false
            } else false
        }
    }

    DisposableEffect(dispatcher) {
        val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        kfm.addKeyEventDispatcher(dispatcher)
        onDispose {
            kfm.removeKeyEventDispatcher(dispatcher)
        }
    }

    val isAnyPlayerActive = selectedMovieForPlayer != null || selectedSeriesForDetail != null || activeGuestWatchPartySession != null
    val hideNavigation = effectiveFullscreen
    val isSearchActive = currentSection == DesktopNavSection.DISCOVER || isSearchFieldFocused || searchQuery.isNotBlank()
    val topBarMinimizeState = rememberTabBarMinimizeState(collapseDistanceDp = 96f)
    topBarMinimizeState.enabled = !isAnyPlayerActive &&
        !isSidebarOpen &&
        !showJoinWatchPartyDialog &&
        previewExternalResult == null
    LaunchedEffect(currentSection, isAnyPlayerActive) {
        topBarMinimizeState.reset()
    }

    val liveAmbientEnabled = com.clotube.desktop.ui.components.LiveAmbientBackdropState.isEnabled &&
        com.clotube.desktop.ui.components.LiveAmbientBackdropState.currentBitmap != null
    val liveAmbientLum = com.clotube.desktop.ui.components.LiveAmbientBackdropState.averageLuminance
    val liveAmbientColor = com.clotube.desktop.ui.components.LiveAmbientBackdropState.averageColor
    val ambientGlassConfig = remember(liveAmbientEnabled, liveAmbientLum, liveAmbientColor) {
        if (liveAmbientEnabled) {
            AmbientGlassConfig(
                tintColor = androidx.compose.ui.graphics.lerp(ClotubeStudioTokens.CinemaCobalt, liveAmbientColor, 0.45f),
                glassAlpha = (0.97f + liveAmbientLum * 0.015f).coerceIn(0.97f, 0.985f),
                rimIntensity = (0.94f + liveAmbientLum * 0.30f).coerceIn(0.92f, 1.25f)
            )
        } else {
            AmbientGlassConfig()
        }
    }

    CompositionLocalProvider(
        LocalPosterTransitionState provides posterTransitionState,
        LocalAmbientGlassConfig provides ambientGlassConfig,
        LocalTabBarMinimizeState provides topBarMinimizeState
    ) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .onPointerEvent(PointerEventType.Press, pass = PointerEventPass.Initial) { event ->
                val awtButton = (event.awtEventOrNull as? MouseEvent)?.button
                val isMouseBack = event.button == PointerButton.Back || awtButton == 4
                val isMouseForward = event.button == PointerButton.Forward || awtButton == 5

                when {
                    isMouseBack -> {
                        when {
                            previewExternalResult != null -> {
                                previewExternalResult = null
                                event.changes.forEach { it.consume() }
                            }
                            isSidebarOpen -> {
                                isSidebarOpen = false
                                event.changes.forEach { it.consume() }
                            }
                            backStack.isNotEmpty() -> {
                                navigateBack()
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                    isMouseForward -> {
                        if (previewExternalResult == null && !isSidebarOpen && forwardStack.isNotEmpty()) {
                            navigateForward()
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
            }
            .background(ClotubeStudioTokens.VoidCanvas)
            .onSizeChanged {
                posterTransitionState.viewportSize = it
                rootContainerSize = it
            }
    ) {
        // FULL-WIDTH WORKSPACE (Anchored Top Bar + Ambient Overlay + Screen Content)
        var workspaceBounds by remember { mutableStateOf<Rect?>(null) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ClotubeStudioTokens.VoidCanvas)
                .onGloballyPositioned { workspaceBounds = it.boundsInRoot() }
        ) {
        if (!hideNavigation) {
            YouTubeAmbientWorkspaceOverlay(workspaceBoundsInRoot = workspaceBounds)
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
        ) {
            // Top App Bar (Hidden during active media fullscreen)
            if (!hideNavigation) {
                Box(modifier = Modifier.fillMaxWidth().zIndex(10f)) {
                    DesktopFigmaTopBar(
                        searchQuery = searchQuery,
                        onSearchChange = { next ->
                            searchQuery = next
                            openDiscoverAndFocusSearch(false)
                        },
                        isSearchFieldFocused = isSearchFieldFocused,
                        onSearchFocusChanged = { focused ->
                            isSearchFieldFocused = focused
                            if (focused) {
                                openDiscoverAndFocusSearch(false)
                            }
                        },
                        onSearchSubmit = {
                            val trimmed = searchQuery.trim()
                            if (trimmed.isNotEmpty()) {
                                val authChanged = tmdbAuthError != null && tmdbAuthError != lastAuthErrorSeenForSearch
                                if (needsTmdbKey && ((!tmdbDontAsk && !searchPopupDismissedThisSession) || authChanged)) {
                                    activeTmdbPromptSource = "SEARCH"
                                    lastAuthErrorSeenForSearch = tmdbAuthError
                                    showTmdbKeyPrompt = true
                                }
                            }
                            openDiscoverAndFocusSearch(false)
                            if (trimmed.length >= 2) {
                                DesktopSearchHistoryManager.recordSearchQuery(userEmail, searchQuery)
                            }
                        },
                        isSearchActive = isSearchActive,
                        searchFocusRequester = searchFocusRequester,
                        userName = userName.ifBlank { userEmail.substringBefore('@').ifBlank { "Clotube User" } },
                        userEmail = userEmail,
                        userAvatarUrl = userAvatarUrl,
                        onSignOut = handleSignOut,
                        onOpenSettings = { navigateTo(DesktopNavSection.SETTINGS) },
                        onToggleSidebar = { isSidebarOpen = !isSidebarOpen },
                        onBrandClick = { navigateTo(DesktopNavSection.HOME) },
                        canGoBack = backStack.isNotEmpty(),
                        canGoForward = forwardStack.isNotEmpty(),
                        onNavigateBack = ::navigateBack,
                        onNavigateForward = ::navigateForward,
                        onJoinWatchParty = { showJoinWatchPartyDialog = !showJoinWatchPartyDialog },
                        isWatchPartyPopupOpen = showJoinWatchPartyDialog,
                        onWatchPartyButtonBoundsChanged = { watchPartyAnchorBounds = it },
                        minimizeFraction = topBarMinimizeState.fraction
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .nestedScroll(topBarMinimizeState.nestedScrollConnection)
            ) {
                val activeView: DesktopActiveView = when {
                    activeGuestWatchPartySession != null -> DesktopActiveView.GuestWatchParty(activeGuestWatchPartySession!!)
                    selectedSeriesForDetail != null -> DesktopActiveView.Series(selectedSeriesForDetail!!, targetedEpisodeId)
                    selectedMovieForPlayer != null -> DesktopActiveView.Movie(selectedMovieForPlayer!!)
                    else -> DesktopActiveView.Library(currentSection)
                }

                AnimatedContent(
                targetState = activeView,
                transitionSpec = {
                    val enteringDetailOrPlayer = (targetState is DesktopActiveView.Movie || targetState is DesktopActiveView.Series) && initialState is DesktopActiveView.Library
                    val exitingToLibrary = targetState is DesktopActiveView.Library && (initialState is DesktopActiveView.Movie || initialState is DesktopActiveView.Series)

                    if (enteringDetailOrPlayer) {
                        val (originScale, originPivot) = posterTransitionState.computeOriginTransform(
                            posterTransitionState.activeSpec
                        )
                        (scaleIn(
                            initialScale = originScale,
                            transformOrigin = originPivot,
                            animationSpec = FluidMotionKit.Smooth
                        ) + fadeIn(
                            animationSpec = tween(160, easing = FluidMotionKit.CinemaDecel)
                        )).togetherWith(
                            fadeOut(
                                animationSpec = tween(150, easing = FastOutLinearInEasing)
                            )
                        )
                    } else if (exitingToLibrary) {
                        val (targetZoomScale, originPivot) = posterTransitionState.computeOriginTransform(
                            posterTransitionState.activeSpec
                        )
                        fadeIn(
                            animationSpec = tween(220, easing = FluidMotionKit.CinemaDecel)
                        ).togetherWith(
                            scaleOut(
                                targetScale = targetZoomScale.coerceAtLeast(0.14f),
                                transformOrigin = originPivot,
                                animationSpec = FluidMotionKit.Smooth
                            ) + fadeOut(
                                animationSpec = tween(180, easing = FastOutLinearInEasing)
                            )
                        )
                    } else if (initialState is DesktopActiveView.Library && targetState is DesktopActiveView.Library) {
                        // DIRECTION-AWARE HORIZON SLIDE & DEPTH CROSS-DISSOLVE
                        // (Home <-> Movies <-> Series <-> Watchlist <-> Recents <-> Settings)
                        val fromSection = (initialState as DesktopActiveView.Library).section
                        val toSection = (targetState as DesktopActiveView.Library).section
                        val isMovingForward = toSection.ordinal > fromSection.ordinal

                        val slideOffset = 64 // Subtle 64px offset prevents motion sickness on wide desktop monitors

                        if (isMovingForward) {
                            (slideInHorizontally(
                                initialOffsetX = { slideOffset },
                                animationSpec = tween(300, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                            ) + fadeIn(
                                animationSpec = tween(280)
                            ) + scaleIn(
                                initialScale = 0.985f,
                                animationSpec = tween(300, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                            )).togetherWith(
                                slideOutHorizontally(
                                    targetOffsetX = { -slideOffset },
                                    animationSpec = tween(220, easing = FastOutLinearInEasing)
                                ) + fadeOut(
                                    animationSpec = tween(180)
                                ) + scaleOut(
                                    targetScale = 0.985f,
                                    animationSpec = tween(220)
                                )
                            )
                        } else {
                            (slideInHorizontally(
                                initialOffsetX = { -slideOffset },
                                animationSpec = tween(300, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                            ) + fadeIn(
                                animationSpec = tween(280)
                            ) + scaleIn(
                                initialScale = 0.985f,
                                animationSpec = tween(300, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                            )).togetherWith(
                                slideOutHorizontally(
                                    targetOffsetX = { slideOffset },
                                    animationSpec = tween(220, easing = FastOutLinearInEasing)
                                ) + fadeOut(
                                    animationSpec = tween(180)
                                ) + scaleOut(
                                    targetScale = 0.985f,
                                    animationSpec = tween(220)
                                )
                            )
                        }
                    } else {
                        (fadeIn(
                            animationSpec = tween(220)
                        ) + scaleIn(
                            initialScale = 0.98f,
                            animationSpec = tween(220, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                        )).togetherWith(
                            fadeOut(
                                animationSpec = tween(180)
                            ) + scaleOut(
                                targetScale = 1.01f,
                                animationSpec = tween(180)
                            )
                        )
                    }
                },
                label = "CinemaScreenTransition"
            ) { viewState ->
                when (viewState) {
                    is DesktopActiveView.GuestWatchParty -> {
                        val guest = viewState.session
                        val guestMediaItem = remember(guest.streamUrl, guest.sessionToken, guest.title) {
                            DesktopMediaItem(
                                id = "watch-party-guest",
                                title = guest.title,
                                isSeries = false,
                                streamUrl = guest.streamUrl
                            )
                        }
                        key(guest.sessionToken, guest.streamUrl) {
                            val guestReuse = expandedPlayerSession?.takeIf {
                                it.isGuestWatchParty &&
                                    (it.guestWatchPartySession as? GuestWatchPartySession)?.sessionToken == guest.sessionToken &&
                                    (it.guestWatchPartySession as? GuestWatchPartySession)?.streamUrl == guest.streamUrl
                            }
                            val realAccountName = WatchPartySyncController.sanitizeViewerName(
                                userName.ifBlank { userEmail.substringBefore('@') }
                            )
                            val displayName = WatchPartySyncController.resolveDisplayName(
                                nickname = guest.nickname.ifBlank { DesktopAppSettings.state.watchPartyNickname },
                                accountUsername = realAccountName
                            )
                            DesktopMoviePlayerScreen(
                                initialMovie = guestMediaItem,
                                allMovies = emptyList(),
                                accessToken = "",
                                userEmail = "",
                                viewerName = displayName,
                                accountUsername = realAccountName,
                                initialSeekMs = 0L,
                                initialDurationMs = 0L,
                                fromContinueWatching = false,
                                isGuestWatchParty = true,
                                guestStreamUrl = guest.streamUrl,
                                guestSyncUrl = guest.syncUrl,
                                guestSessionToken = guest.sessionToken,
                                reusedPlayer = guestReuse?.player,
                                reusedSyncController = guestReuse?.watchPartySyncController,
                                reusedWatchPartyMeta = guestReuse?.watchPartyMetadata,
                                reusedWatchPartyBridge = guestReuse?.watchPartyCallbackBridge,
                                onEnterPip = { movie, player ->
                                    val existingPip = pipSession
                                    if (existingPip != null && existingPip.player !== player) {
                                        closeAndReleasePip()
                                    }
                                    val activeWp = activeMoviePlayerHolder.session?.takeIf { it.player === player }
                                    pipOwnerHolder.player = player
                                    pipSession = MoviePipSession(
                                        movie = movie,
                                        player = player,
                                        guestWatchPartySession = guest,
                                        watchPartySyncController = activeWp?.watchPartySyncController,
                                        watchPartyMetadata = activeWp?.watchPartyMetadata,
                                        watchPartyCallbackBridge = activeWp?.watchPartyCallbackBridge,
                                        isManualPip = true
                                    )
                                    expandedPlayerSession = null
                                    activeMoviePlayerHolder.session = null
                                    activeGuestWatchPartySession = null
                                },
                                onActivePlayerChanged = { movie, player ->
                                    if (player != null) {
                                        val prev = activeMoviePlayerHolder.session?.takeIf {
                                            it.isGuestWatchParty &&
                                                (it.guestWatchPartySession as? GuestWatchPartySession)?.sessionToken == guest.sessionToken
                                        }
                                        activeMoviePlayerHolder.session = MoviePipSession(
                                            movie = movie,
                                            player = player,
                                            guestWatchPartySession = guest,
                                            watchPartySyncController = prev?.watchPartySyncController,
                                            watchPartyMetadata = prev?.watchPartyMetadata,
                                            watchPartyCallbackBridge = prev?.watchPartyCallbackBridge
                                        )
                                    } else if (activeMoviePlayerHolder.session?.isGuestWatchParty == true) {
                                        activeMoviePlayerHolder.session = null
                                    }
                                },
                                onWatchPartyStateForPip = { snap ->
                                    val cur = activeMoviePlayerHolder.session
                                    if (cur != null && cur.isGuestWatchParty) {
                                        activeMoviePlayerHolder.session = cur.copy(
                                            watchPartySyncController = snap.controller,
                                            watchPartyMetadata = snap.metadata,
                                            watchPartyCallbackBridge = snap.callbackBridge
                                        )
                                    }
                                },
                                isPlayerOwnedByPip = { candidate -> pipOwnerHolder.player === candidate },
                                onWatchPartyEndedByHost = { reason -> triggerWatchPartyEndedByHost(reason) },
                                isFullscreen = effectiveFullscreen,
                                onToggleFullscreen = onToggleFullscreen,
                                onBack = {
                                    if (effectiveFullscreen) onToggleFullscreen()
                                    if (activeMoviePlayerHolder.session?.isGuestWatchParty == true) {
                                        activeMoviePlayerHolder.session = null
                                    }
                                    expandedPlayerSession = null
                                    activeGuestWatchPartySession = null
                                }
                            )
                        }
                    }
                    is DesktopActiveView.Series -> {
                        val currentSeries = viewState.series
                        val seriesReuse = expandedPlayerSession?.takeIf {
                            it.isSeries && it.seriesMeta?.seriesId == currentSeries.id
                        }
                        key(currentSeries.id) {
                            DesktopSeriesDetailScreen(
                                seriesItem = currentSeries,
                                accessToken = accessToken,
                                userEmail = userEmail,
                                initialEpisodeId = viewState.episodeId,
                                initialSeekMs = pendingSeriesInitialSeekMs,
                                initialDurationMs = pendingSeriesInitialDurationMs,
                                fromContinueWatching = pendingSeriesFromContinueWatching,
                                reusedPlayer = seriesReuse?.player,
                                reusedEpisodeId = seriesReuse?.seriesMeta?.episodeId,
                                reusedSeasonNumber = seriesReuse?.seriesMeta?.seasonNumber,
                                onEnterPip = { meta, player ->
                                    val existingPip = pipSession
                                    if (existingPip != null && existingPip.player !== player) {
                                        closeAndReleasePip()
                                    }
                                    val s = MoviePipSession(
                                        movie = currentSeries,
                                        player = player,
                                        seriesMeta = meta,
                                        watchPartySyncController = if (WatchPartyHostManager.isActive) WatchPartyHostManager.controller else null,
                                        isWatchPartyHost = WatchPartyHostManager.isActive,
                                        watchPartyHostShareUrl = if (WatchPartyHostManager.isActive) WatchPartyHostManager.shareUrl else "",
                                        watchPartyHostSyncUrl = if (WatchPartyHostManager.isActive) WatchPartyHostManager.syncUrl else "",
                                        watchPartyHostToken = if (WatchPartyHostManager.isActive) WatchPartyHostManager.sessionToken else "",
                                        watchPartyHostGuestCount = if (WatchPartyHostManager.isActive) WatchPartyHostManager.guestCount else 0,
                                        watchPartyFanOutBuffer = if (WatchPartyHostManager.isActive) WatchPartyHostManager.fanOutBuffer else null,
                                        watchPartyCallbackBridge = if (WatchPartyHostManager.isActive) WatchPartyHostManager.callbackBridge else null,
                                        isManualPip = true
                                    )
                                    pipOwnerHolder.player = player
                                    pipSession = s
                                    expandedPlayerSession = null
                                    if (activeMoviePlayerHolder.session?.mediaId == meta.episodeId) {
                                        activeMoviePlayerHolder.session = null
                                    }
                                    clearPendingSeriesNavigation()
                                    selectedSeriesForDetail = null
                                },
                                onActivePlayerChanged = { meta, player ->
                                    if (player != null) {
                                        activeMoviePlayerHolder.session = MoviePipSession(
                                            movie = currentSeries,
                                            player = player,
                                            seriesMeta = meta,
                                            watchPartySyncController = if (WatchPartyHostManager.isActive) WatchPartyHostManager.controller else null,
                                            isWatchPartyHost = WatchPartyHostManager.isActive,
                                            watchPartyHostShareUrl = if (WatchPartyHostManager.isActive) WatchPartyHostManager.shareUrl else "",
                                            watchPartyHostSyncUrl = if (WatchPartyHostManager.isActive) WatchPartyHostManager.syncUrl else "",
                                            watchPartyHostToken = if (WatchPartyHostManager.isActive) WatchPartyHostManager.sessionToken else "",
                                            watchPartyHostGuestCount = if (WatchPartyHostManager.isActive) WatchPartyHostManager.guestCount else 0,
                                            watchPartyFanOutBuffer = if (WatchPartyHostManager.isActive) WatchPartyHostManager.fanOutBuffer else null,
                                            watchPartyCallbackBridge = if (WatchPartyHostManager.isActive) WatchPartyHostManager.callbackBridge else null
                                        )
                                    } else if (activeMoviePlayerHolder.session?.mediaId == meta.episodeId) {
                                        activeMoviePlayerHolder.session = null
                                    }
                                },
                                isPlayerOwnedByPip = { candidate -> pipOwnerHolder.player === candidate },
                                isFullscreen = effectiveFullscreen,
                                onToggleFullscreen = onToggleFullscreen,
                                onBack = {
                                    if (effectiveFullscreen) onToggleFullscreen() else {
                                        expandedPlayerSession = null
                                        if (activeMoviePlayerHolder.session?.isSeries == true &&
                                            activeMoviePlayerHolder.session?.seriesMeta?.seriesId == currentSeries.id
                                        ) {
                                            activeMoviePlayerHolder.session = null
                                        }
                                        clearPendingSeriesNavigation()
                                        watchHistoryRevision++
                                        if (backStack.isNotEmpty()) {
                                            navigateBack()
                                        } else {
                                            selectedSeriesForDetail = null
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    is DesktopActiveView.Movie -> {
                        val movieResumePos = pendingMovieInitialSeekMs
                        val movieResumeDur = if (pendingMovieInitialDurationMs > 0L) {
                            pendingMovieInitialDurationMs
                        } else {
                            viewState.movie.durationMs.coerceAtLeast(0L)
                        }

                        key(viewState.movie.id) {
                            val movieReuse = expandedPlayerSession?.takeIf {
                                !it.isGuestWatchParty && !it.isSeries && it.movie.id == viewState.movie.id
                            }
                            DesktopMoviePlayerScreen(
                                initialMovie = viewState.movie,
                                allMovies = filteredMovies,
                                accessToken = accessToken,
                                userEmail = userEmail,
                                viewerName = WatchPartySyncController.resolveDisplayName(
                                    nickname = DesktopAppSettings.state.watchPartyNickname,
                                    accountUsername = userName.ifBlank { userEmail.substringBefore('@') }
                                ),
                                accountUsername = userName.ifBlank { userEmail.substringBefore('@') },
                                initialSeekMs = movieResumePos,
                                initialDurationMs = movieResumeDur,
                                fromContinueWatching = pendingFromContinueWatching,
                                reusedPlayer = movieReuse?.player,
                                reusedSyncController = movieReuse?.watchPartySyncController,
                                reusedWatchPartyMeta = movieReuse?.watchPartyMetadata,
                                reusedWatchPartyBridge = movieReuse?.watchPartyCallbackBridge,
                                reusedFanOutBuffer = movieReuse?.watchPartyFanOutBuffer,
                                reusedIsWatchPartyHost = movieReuse?.isWatchPartyHost == true,
                                reusedHostShareUrl = movieReuse?.watchPartyHostShareUrl.orEmpty(),
                                reusedHostSyncUrl = movieReuse?.watchPartyHostSyncUrl.orEmpty(),
                                reusedHostToken = movieReuse?.watchPartyHostToken.orEmpty(),
                                reusedHostGuestCount = movieReuse?.watchPartyHostGuestCount ?: 0,
                                onEnterPip = { movie, player ->
                                    val existingPip = pipSession
                                    if (existingPip != null && existingPip.player !== player) {
                                        closeAndReleasePip()
                                    }
                                    val activeWp = activeMoviePlayerHolder.session?.takeIf { it.player === player }
                                    pipOwnerHolder.player = player
                                    pipSession = MoviePipSession(
                                        movie = movie,
                                        player = player,
                                        watchPartySyncController = activeWp?.watchPartySyncController,
                                        watchPartyMetadata = activeWp?.watchPartyMetadata,
                                        isWatchPartyHost = activeWp?.isWatchPartyHost == true,
                                        watchPartyHostShareUrl = activeWp?.watchPartyHostShareUrl.orEmpty(),
                                        watchPartyHostSyncUrl = activeWp?.watchPartyHostSyncUrl.orEmpty(),
                                        watchPartyHostToken = activeWp?.watchPartyHostToken.orEmpty(),
                                        watchPartyHostGuestCount = activeWp?.watchPartyHostGuestCount ?: 0,
                                        watchPartyFanOutBuffer = activeWp?.watchPartyFanOutBuffer,
                                        watchPartyCallbackBridge = activeWp?.watchPartyCallbackBridge,
                                        isManualPip = true
                                    )
                                    expandedPlayerSession = null
                                    activeMoviePlayerHolder.session = null
                                    clearPendingMovieNavigation()
                                    selectedMovieForPlayer = null
                                },
                                onActivePlayerChanged = { movie, player ->
                                    if (player != null) {
                                        val prev = activeMoviePlayerHolder.session?.takeIf { !it.isGuestWatchParty && it.movie.id == movie.id }
                                        val hostActive = WatchPartyHostManager.isActive
                                        activeMoviePlayerHolder.session = MoviePipSession(
                                            movie = movie,
                                            player = player,
                                            watchPartySyncController = if (hostActive) WatchPartyHostManager.controller else prev?.watchPartySyncController,
                                            watchPartyMetadata = prev?.watchPartyMetadata,
                                            isWatchPartyHost = hostActive || prev?.isWatchPartyHost == true,
                                            watchPartyHostShareUrl = if (hostActive) WatchPartyHostManager.shareUrl else prev?.watchPartyHostShareUrl.orEmpty(),
                                            watchPartyHostSyncUrl = if (hostActive) WatchPartyHostManager.syncUrl else prev?.watchPartyHostSyncUrl.orEmpty(),
                                            watchPartyHostToken = if (hostActive) WatchPartyHostManager.sessionToken else prev?.watchPartyHostToken.orEmpty(),
                                            watchPartyHostGuestCount = if (hostActive) WatchPartyHostManager.guestCount else (prev?.watchPartyHostGuestCount ?: 0),
                                            watchPartyFanOutBuffer = if (hostActive) WatchPartyHostManager.fanOutBuffer else prev?.watchPartyFanOutBuffer,
                                            watchPartyCallbackBridge = if (hostActive) WatchPartyHostManager.callbackBridge else prev?.watchPartyCallbackBridge
                                        )
                                    } else if (activeMoviePlayerHolder.session?.movie?.id == movie.id) {
                                        activeMoviePlayerHolder.session = null
                                    }
                                },
                                onWatchPartyStateForPip = { snap ->
                                    val cur = activeMoviePlayerHolder.session
                                    if (cur != null && !cur.isGuestWatchParty && cur.movie.id == viewState.movie.id) {
                                        activeMoviePlayerHolder.session = cur.copy(
                                            watchPartySyncController = snap.controller,
                                            watchPartyMetadata = snap.metadata,
                                            isWatchPartyHost = snap.isHost,
                                            watchPartyHostShareUrl = snap.hostShareUrl,
                                            watchPartyHostSyncUrl = snap.hostSyncUrl,
                                            watchPartyHostToken = snap.hostToken,
                                            watchPartyHostGuestCount = snap.hostGuestCount,
                                            watchPartyFanOutBuffer = snap.fanOutBuffer,
                                            watchPartyCallbackBridge = snap.callbackBridge
                                        )
                                    }
                                },
                                isPlayerOwnedByPip = { candidate -> pipOwnerHolder.player === candidate },
                                onBack = {
                                    if (effectiveFullscreen) onToggleFullscreen()
                                    if (activeMoviePlayerHolder.session?.movie?.id == viewState.movie.id) {
                                        activeMoviePlayerHolder.session = null
                                    }
                                    expandedPlayerSession = null
                                    clearPendingMovieNavigation()
                                    watchHistoryRevision++
                                    if (backStack.isNotEmpty()) {
                                        navigateBack()
                                    } else {
                                        selectedMovieForPlayer = null
                                    }
                                },
                                isFullscreen = effectiveFullscreen,
                                onToggleFullscreen = onToggleFullscreen
                            )
                        }
                    }
                    is DesktopActiveView.Library -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            when (viewState.section) {
                            DesktopNavSection.HOME -> {
                                FigmaHomeContent(
                                    featuredItem = featuredItem,
                                    continueWatching = continueWatching,
                                    movies = filteredMovies,
                                    series = filteredSeries,
                                    userEmail = userEmail,
                                    accessToken = accessToken,
                                    watchHistoryRevision = watchHistoryRevision,
                                    onMovieClick = { movie ->
                                        prepareMovieNavigation(movie)
                                        clearPendingSeriesNavigation()
                                        clearPendingMovieNavigation()
                                        navigateWithHistory(
                                            NavHistoryEntry(
                                                section = currentSection,
                                                moviePlayer = movie
                                            )
                                        )
                                        onMediaClick(movie)
                                    },
                                    onNavigateSection = navigateTo,
                                    onSeriesClick = { seriesItem ->
                                        prepareSeriesNavigation(seriesItem.id)
                                        clearPendingMovieNavigation()
                                        clearPendingSeriesNavigation()
                                        navigateWithHistory(
                                            NavHistoryEntry(
                                                section = currentSection,
                                                seriesDetail = seriesItem
                                            )
                                        )
                                    },
                                    onContinueWatchingClick = { item ->
                                        val isMovie = movies.any { it.id == item.mediaId }
                                        if (item.isSeries && !item.seriesId.isNullOrBlank() && !isMovie) {
                                            val matchedSeries = series.find { it.id == item.seriesId } ?: DesktopMediaItem(
                                                id = item.seriesId,
                                                title = item.subtitle.substringBefore("•").trim().ifBlank { item.title },
                                                durationMs = item.durationMs,
                                                progressMs = item.positionMs,
                                                genre = "Series",
                                                thumbnailUrl = item.thumbnailUrl,
                                                fallbackThumbnailUrl = item.fallbackThumbnailUrl.ifBlank { null },
                                                isSeries = true
                                            )
                                            prepareSeriesNavigation(matchedSeries.id, item.mediaId)
                                            clearPendingMovieNavigation()
                                            targetedEpisodeId = item.mediaId
                                            pendingSeriesInitialSeekMs = item.positionMs.coerceAtLeast(0L)
                                            pendingSeriesInitialDurationMs = item.durationMs.coerceAtLeast(0L)
                                            pendingSeriesFromContinueWatching = true
                                            navigateWithHistory(
                                                NavHistoryEntry(
                                                    section = currentSection,
                                                    seriesDetail = matchedSeries
                                                )
                                            )
                                        } else {
                                            val matchedMovie = movies.find { it.id == item.mediaId } ?: DesktopMediaItem(
                                                id = item.mediaId,
                                                title = item.title,
                                                durationMs = item.durationMs,
                                                progressMs = item.positionMs,
                                                genre = "Movie",
                                                thumbnailUrl = item.thumbnailUrl,
                                                fallbackThumbnailUrl = item.fallbackThumbnailUrl.ifBlank { null },
                                                streamUrl = "https://www.googleapis.com/drive/v3/files/${item.mediaId}?alt=media",
                                                isSeries = false
                                            )
                                            prepareMovieNavigation(matchedMovie)
                                            clearPendingSeriesNavigation()
                                            pendingMovieInitialSeekMs = item.positionMs.coerceAtLeast(0L)
                                            pendingMovieInitialDurationMs = item.durationMs.coerceAtLeast(0L)
                                            pendingFromContinueWatching = true
                                            navigateWithHistory(
                                                NavHistoryEntry(
                                                    section = currentSection,
                                                    moviePlayer = matchedMovie
                                                )
                                            )
                                        }
                                    },
                                    onRescan = onRescan,
                                    isSyncing = isSyncing
                                )
                            }
                            DesktopNavSection.DISCOVER -> {
                                DesktopDiscoverScreen(
                                    searchQuery = searchQuery,
                                    userEmail = userEmail,
                                    accessToken = accessToken,
                                    movies = movies,
                                    series = series,
                                    onClearSearch = {
                                        searchQuery = ""
                                        isSearchFieldFocused = false
                                        isSearchOverlayOpen = false
                                        activeTitleDetailResult = null
                                        isTrailerFullscreen = false
                                        isSearchDetailOpen = false
                                        focusManager.clearFocus()
                                    },
                                    onOpenDriveMovie = { movieItem ->
                                        prepareMovieNavigation(movieItem)
                                        isSearchFieldFocused = false
                                        isTrailerFullscreen = false
                                        isSearchDetailOpen = false
                                        previewExternalResult = null
                                        focusManager.clearFocus()
                                        clearPendingSeriesNavigation()
                                        clearPendingMovieNavigation()
                                        navigateWithHistory(
                                            NavHistoryEntry(
                                                section = currentSection,
                                                moviePlayer = movieItem
                                            )
                                        )
                                        onMediaClick(movieItem)
                                    },
                                    onOpenDriveSeries = { seriesItem, episodeId ->
                                        prepareSeriesNavigation(seriesItem.id, episodeId)
                                        isSearchFieldFocused = false
                                        isTrailerFullscreen = false
                                        isSearchDetailOpen = false
                                        previewExternalResult = null
                                        focusManager.clearFocus()
                                        clearPendingMovieNavigation()
                                        clearPendingSeriesNavigation()
                                        targetedEpisodeId = episodeId
                                        navigateWithHistory(
                                            NavHistoryEntry(
                                                section = currentSection,
                                                seriesDetail = seriesItem
                                            )
                                        )
                                    },
                                    onTrailerFullscreenChanged = { fs ->
                                        isTrailerFullscreen = fs
                                        if (fs != effectiveFullscreen) {
                                            onFullscreenToggle(fs)
                                        }
                                    },
                                    onDetailOrTrailerActiveChanged = { active ->
                                        isSearchDetailOpen = active
                                    },
                                    selectedDetailResult = activeTitleDetailResult,
                                    onOpenDetail = ::openTitleDetailWithHistory,
                                    onCloseDetail = ::closeTitleDetailWithHistory,
                                    onNavigateToWatchlist = { target ->
                                        isTrailerFullscreen = false
                                        isSearchDetailOpen = false
                                        watchlistScrollTarget = target
                                        navigateTo(DesktopNavSection.WATCHLIST)
                                    },
                                    onOpenTmdbSettings = openTmdbSettings,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            DesktopNavSection.MOVIES -> {
                                FigmaMoviesContent(
                                    movies = filteredMovies,
                                    userEmail = userEmail,
                                    accessToken = accessToken,
                                    watchHistoryRevision = watchHistoryRevision,
                                    onMovieClick = { movieItem ->
                                        prepareMovieNavigation(movieItem)
                                        clearPendingSeriesNavigation()
                                        clearPendingMovieNavigation()
                                        navigateWithHistory(
                                            NavHistoryEntry(
                                                section = currentSection,
                                                moviePlayer = movieItem
                                            )
                                        )
                                        onMediaClick(movieItem)
                                    }
                                )
                            }
                            DesktopNavSection.SERIES -> {
                                FigmaSeriesContent(
                                    series = filteredSeries,
                                    userEmail = userEmail,
                                    accessToken = accessToken,
                                    watchHistoryRevision = watchHistoryRevision,
                                    onSeriesClick = { seriesItem, epId ->
                                        prepareSeriesNavigation(seriesItem.id, epId)
                                        clearPendingMovieNavigation()
                                        clearPendingSeriesNavigation()
                                        targetedEpisodeId = epId
                                        navigateWithHistory(
                                            NavHistoryEntry(
                                                section = currentSection,
                                                seriesDetail = seriesItem
                                            )
                                        )
                                    }
                                )
                            }
                            DesktopNavSection.WATCHLIST -> {
                                FigmaWatchlistContent(
                                    userEmail = userEmail,
                                    accessToken = accessToken,
                                    movies = movies,
                                    series = series,
                                    initialScrollTarget = watchlistScrollTarget,
                                    onConsumeScrollTarget = { watchlistScrollTarget = null },
                                    onMovieClick = { movie ->
                                        prepareMovieNavigation(movie)
                                        clearPendingSeriesNavigation()
                                        clearPendingMovieNavigation()
                                        navigateWithHistory(
                                            NavHistoryEntry(
                                                section = currentSection,
                                                moviePlayer = movie
                                            )
                                        )
                                        onMediaClick(movie)
                                    },
                                    onSeriesClick = { seriesItem ->
                                        prepareSeriesNavigation(seriesItem.id)
                                        clearPendingMovieNavigation()
                                        clearPendingSeriesNavigation()
                                        navigateWithHistory(
                                            NavHistoryEntry(
                                                section = currentSection,
                                                seriesDetail = seriesItem
                                            )
                                        )
                                    },
                                    onOpenTitleDetail = ::openTitleDetailWithHistory
                                )
                            }
                            DesktopNavSection.RECENTS -> {
                                FigmaRecentsContent(
                                    userEmail = userEmail,
                                    accessToken = accessToken,
                                    movies = movies,
                                    series = series,
                                    watchHistoryRevision = watchHistoryRevision,
                                    onMovieClick = { movieItem ->
                                        prepareMovieNavigation(movieItem)
                                        clearPendingSeriesNavigation()
                                        pendingFromContinueWatching = false
                                        pendingMovieInitialSeekMs = if (DesktopWatchHistorySync.hasCompletedInitialSync) {
                                            DesktopWatchHistoryManager.getPlaybackPosition(userEmail, movieItem.id)
                                        } else {
                                            movieItem.progressMs.coerceAtLeast(0L)
                                        }
                                        pendingMovieInitialDurationMs = movieItem.durationMs.coerceAtLeast(0L)
                                        navigateWithHistory(
                                            NavHistoryEntry(
                                                section = currentSection,
                                                moviePlayer = movieItem
                                            )
                                        )
                                        onMediaClick(movieItem)
                                    },
                                    onSeriesEpisodeClick = { seriesItem, episodeId ->
                                        prepareSeriesNavigation(seriesItem.id, episodeId)
                                        clearPendingMovieNavigation()
                                        pendingSeriesFromContinueWatching = false
                                        targetedEpisodeId = episodeId
                                        pendingSeriesInitialSeekMs = if (DesktopWatchHistorySync.hasCompletedInitialSync) {
                                            DesktopWatchHistoryManager.getPlaybackPosition(userEmail, episodeId)
                                        } else {
                                            0L
                                        }
                                        pendingSeriesInitialDurationMs = 0L
                                        navigateWithHistory(
                                            NavHistoryEntry(
                                                section = currentSection,
                                                seriesDetail = seriesItem
                                            )
                                        )
                                    },
                                    onHistoryChanged = {
                                        watchHistoryRevision++
                                    }
                                )
                            }
                            DesktopNavSection.SETTINGS -> {
                                DesktopSettingsScreen(
                                    userEmail = userEmail,
                                    userName = userName,
                                    onSignOut = handleSignOut,
                                    onRescanLibrary = onRescan,
                                    onClearWatchHistory = {
                                        DesktopWatchHistoryManager.clearLocalHistory(userEmail)
                                        onClearHistory()
                                        watchHistoryRevision++
                                    },
                                    focusTmdb = focusTmdbOnSettings,
                                    focusTmdbTrigger = focusTmdbTrigger
                                )
                            }
                        }

                            if (viewState.section != DesktopNavSection.DISCOVER) {
                                activeTitleDetailResult?.let { detailItem ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color(0xFF07090E))
                                    ) {
                                        ImdbStyleTitleDetailScreen(
                                            result = detailItem,
                                            searchQuery = "",
                                            userEmail = userEmail,
                                            accessToken = accessToken,
                                            onCloseDetail = {
                                                isTrailerFullscreen = false
                                                closeTitleDetailWithHistory()
                                            },
                                            onPlayMovie = { mediaItem ->
                                                prepareMovieNavigation(mediaItem)
                                                isTrailerFullscreen = false
                                                isSearchDetailOpen = false
                                                clearPendingSeriesNavigation()
                                                clearPendingMovieNavigation()
                                                navigateWithHistory(
                                                    NavHistoryEntry(
                                                        section = currentSection,
                                                        moviePlayer = mediaItem
                                                    )
                                                )
                                                onMediaClick(mediaItem)
                                            },
                                            onOpenSeries = { seriesItem ->
                                                prepareSeriesNavigation(seriesItem.id)
                                                isTrailerFullscreen = false
                                                isSearchDetailOpen = false
                                                clearPendingMovieNavigation()
                                                clearPendingSeriesNavigation()
                                                navigateWithHistory(
                                                    NavHistoryEntry(
                                                        section = currentSection,
                                                        seriesDetail = seriesItem
                                                    )
                                                )
                                            },
                                            onSelectRelatedTitle = { related ->
                                                isTrailerFullscreen = false
                                                openTitleDetailWithHistory(
                                                    resolveRelatedTitleToGlobalSearchResult(
                                                        related = related,
                                                        userEmail = userEmail,
                                                        movies = movies,
                                                        series = series
                                                    )
                                                )
                                            },
                                            onTrailerFullscreenChanged = { fs ->
                                                isTrailerFullscreen = fs
                                                if (fs != effectiveFullscreen) {
                                                    onFullscreenToggle(fs)
                                                }
                                            },
                                            onNavigateToWatchlist = { target ->
                                                isTrailerFullscreen = false
                                                isSearchDetailOpen = false
                                                watchlistScrollTarget = target
                                                navigateTo(DesktopNavSection.WATCHLIST)
                                            },
                                            onOpenTmdbSettings = openTmdbSettings,
                                            modifier = Modifier.fillMaxSize()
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

        // YouTube-Style Slide-In Navigation Drawer Overlay (Above workspace, below ExternalTitlePreviewModal)
        if (!hideNavigation) {
            DesktopSlideInSidebarDrawer(
                visible = isSidebarOpen,
                activeSection = currentSection,
                onSelectSection = navigateTo,
                onDismiss = { isSidebarOpen = false },
                modifier = Modifier.zIndex(30f)
            )
        }

        val activePip = pipSession
        val expandActivePip: (MoviePipSession) -> Unit = { target ->
            expandedPlayerSession = target
            when {
                target.isGuestWatchParty -> {
                    selectedMovieForPlayer = null
                    selectedSeriesForDetail = null
                    activeGuestWatchPartySession = target.guestWatchPartySession as? GuestWatchPartySession
                }
                target.isSeries -> {
                    activeGuestWatchPartySession = null
                    selectedMovieForPlayer = null
                    selectedSeriesForDetail = target.movie
                }
                else -> {
                    activeGuestWatchPartySession = null
                    selectedSeriesForDetail = null
                    selectedMovieForPlayer = target.movie
                }
            }
            pipSession = null
            pipOwnerHolder.player = null
        }
        LaunchedEffect(activePip, DesktopAppSettings.state.globalMiniplayerEnabled) {
            GlobalPipWindowManager.sync(
                session = activePip,
                onExpand = { pipSession?.let { expandActivePip(it) } },
                onClose = { closeAndReleasePip() }
            )
        }
        val showInAppPip = activePip != null &&
            !(activePip.isManualPip && DesktopAppSettings.state.globalMiniplayerEnabled) &&
            ((selectedMovieForPlayer == null && selectedSeriesForDetail == null && activeGuestWatchPartySession == null) || isSearchActive) &&
            rootContainerSize != IntSize.Zero
        if (showInAppPip && activePip != null) {
            val density = LocalDensity.current
            val containerW = rootContainerSize.width.toFloat()
            val containerH = rootContainerSize.height.toFloat()
            val marginPx = with(density) { PIP_EDGE_MARGIN.toPx() }
            val maxContainerW = minOf(
                containerW - 2f * marginPx,
                (containerH - 2f * marginPx) * PIP_ASPECT_RATIO
            ).coerceAtLeast(120f)
            val effectiveMinW = with(density) { PIP_MIN_WIDTH.toPx() }.coerceAtMost(maxContainerW)
            val maxAllowedW = with(density) { PIP_MAX_WIDTH.toPx() }
                .coerceAtMost(maxContainerW)
                .coerceAtLeast(effectiveMinW)
            val activeWidthPx = with(density) { pipWidthDp.toPx() }.coerceIn(effectiveMinW, maxAllowedW)
            val activeHeightPx = activeWidthPx / PIP_ASPECT_RATIO
            val maxX = (containerW - activeWidthPx - marginPx).coerceAtLeast(marginPx)
            val maxY = (containerH - activeHeightPx - marginPx).coerceAtLeast(marginPx)
            val defaultOffset = Offset(maxX, maxY)

            fun resolveClampedOffset(): Offset = (pipOffsetPx ?: defaultOffset).let { o ->
                Offset(o.x.coerceIn(marginPx, maxX), o.y.coerceIn(marginPx, maxY))
            }

            val activeWidthDp = with(density) { activeWidthPx.toDp() }
            val activeHeightDp = with(density) { activeHeightPx.toDp() }

            DesktopMoviePipOverlay(
                session = activePip,
                pipWidth = activeWidthDp,
                pipHeight = activeHeightDp,
                unreadChatCount = WatchPartyChatManager.unreadCount,
                onOpenChat = { WatchPartyChatManager.openDrawer() },
                onExpand = {
                    expandedPlayerSession = activePip
                    when {
                        activePip.isGuestWatchParty -> {
                            selectedMovieForPlayer = null
                            selectedSeriesForDetail = null
                            activeGuestWatchPartySession = activePip.guestWatchPartySession as? GuestWatchPartySession
                        }
                        activePip.isSeries -> {
                            activeGuestWatchPartySession = null
                            selectedMovieForPlayer = null
                            selectedSeriesForDetail = activePip.movie
                        }
                        else -> {
                            activeGuestWatchPartySession = null
                            selectedSeriesForDetail = null
                            selectedMovieForPlayer = activePip.movie
                        }
                    }
                    pipSession = null
                    pipOwnerHolder.player = null
                },
                onClose = { closeAndReleasePip() },
                onDragDelta = { delta ->
                    val base = resolveClampedOffset()
                    pipOffsetPx = Offset(
                        x = (base.x + delta.x).coerceIn(marginPx, maxX),
                        y = (base.y + delta.y).coerceIn(marginPx, maxY)
                    )
                },
                onResizeStart = { corner ->
                    val cur = resolveClampedOffset()
                    resizeStartAnchor = PipResizeAnchor(
                        corner = corner,
                        startRect = Rect(cur.x, cur.y, cur.x + activeWidthPx, cur.y + activeHeightPx),
                        startWidthPx = activeWidthPx
                    )
                },
                onResizeBy = { corner, totalDelta ->
                    val anchor = resizeStartAnchor ?: return@DesktopMoviePipOverlay
                    if (anchor.corner != corner) return@DesktopMoviePipOverlay
                    val r = anchor.startRect
                    val dx = totalDelta.x
                    val dy = totalDelta.y
                    val anchorX: Float
                    val anchorY: Float
                    val rawW: Float
                    val rawH: Float
                    val maxWByX: Float
                    val maxHByY: Float
                    when (corner) {
                        PipResizeCorner.BOTTOM_END -> {
                            anchorX = r.left; anchorY = r.top
                            rawW = (r.right + dx) - anchorX
                            rawH = (r.bottom + dy) - anchorY
                            maxWByX = (containerW - marginPx) - anchorX
                            maxHByY = (containerH - marginPx) - anchorY
                        }
                        PipResizeCorner.TOP_END -> {
                            anchorX = r.left; anchorY = r.bottom
                            rawW = (r.right + dx) - anchorX
                            rawH = anchorY - (r.top + dy)
                            maxWByX = (containerW - marginPx) - anchorX
                            maxHByY = anchorY - marginPx
                        }
                        PipResizeCorner.BOTTOM_START -> {
                            anchorX = r.right; anchorY = r.top
                            rawW = anchorX - (r.left + dx)
                            rawH = (r.bottom + dy) - anchorY
                            maxWByX = anchorX - marginPx
                            maxHByY = (containerH - marginPx) - anchorY
                        }
                        PipResizeCorner.TOP_START -> {
                            anchorX = r.right; anchorY = r.bottom
                            rawW = anchorX - (r.left + dx)
                            rawH = anchorY - (r.top + dy)
                            maxWByX = anchorX - marginPx
                            maxHByY = anchorY - marginPx
                        }
                    }
                    val dw = rawW - anchor.startWidthPx
                    val dhAsW = (rawH * PIP_ASPECT_RATIO) - anchor.startWidthPx
                    val desiredW = if (abs(dw) >= abs(dhAsW)) rawW else rawH * PIP_ASPECT_RATIO
                    val maxW = minOf(maxAllowedW, maxWByX, maxHByY * PIP_ASPECT_RATIO).coerceAtLeast(effectiveMinW)
                    val newW = desiredW.coerceIn(effectiveMinW, maxW)
                    val newH = newW / PIP_ASPECT_RATIO
                    val newLeft = when (corner) {
                        PipResizeCorner.BOTTOM_END, PipResizeCorner.TOP_END -> anchorX
                        PipResizeCorner.BOTTOM_START, PipResizeCorner.TOP_START -> anchorX - newW
                    }
                    val newTop = when (corner) {
                        PipResizeCorner.BOTTOM_END, PipResizeCorner.BOTTOM_START -> anchorY
                        PipResizeCorner.TOP_END, PipResizeCorner.TOP_START -> anchorY - newH
                    }
                    pipWidthDp = with(density) { newW.toDp() }
                    pipOffsetPx = Offset(newLeft, newTop)
                },
                onResizeEnd = { resizeStartAnchor = null },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset {
                        val cur = resolveClampedOffset()
                        IntOffset(cur.x.roundToInt(), cur.y.roundToInt())
                    }
                    .zIndex(50f)
            )
        }

        // Full-Window Obsidian Cinema External Title Preview Modal ("Not in Drive" cards)
    previewExternalResult?.let { externalItem ->
        ExternalTitlePreviewModal(
            result = externalItem,
            searchQuery = searchQuery,
            userEmail = userEmail,
            accessToken = accessToken,
            onDismiss = { previewExternalResult = null },
            onNavigateToWatchlist = { target ->
                previewExternalResult = null
                watchlistScrollTarget = target
                navigateTo(DesktopNavSection.WATCHLIST)
            },
            modifier = Modifier.zIndex(50f)
        )
    }

    // Root-layered TMDB BYOK prompt dialog (above Top Bar, Search, Discover, and Sidebars)
    DesktopTmdbKeyPromptDialog(
        visible = showTmdbKeyPrompt && needsTmdbKey,
        authError = tmdbAuthError,
        onAddKeyInSettings = openTmdbSettings,
        onContinueAnyway = { dontAskAgain ->
            showTmdbKeyPrompt = false
            when (activeTmdbPromptSource) {
                "DISCOVER" -> discoverPopupDismissedThisVisit = true
                "SEARCH" -> searchPopupDismissedThisSession = true
            }
            if (dontAskAgain && tmdbAuthError == null) {
                DesktopTmdbKeyManager.setDontAskAgain(true)
            }
        }
    )

    // Single visibility truth: Chat button & drawer are visible strictly while hosting or joined to a Watch Party.
    val isHostingWatchParty = WatchPartyHostManager.isActive
    val isGuestWatchParty = activeGuestWatchPartySession != null || pipSession?.isGuestWatchParty == true
    val isInWatchParty = isHostingWatchParty || isGuestWatchParty
    var wasInWatchParty by remember { mutableStateOf(false) }

    // Bind Host Watch Party open-chat relay listener for the full lifetime of Home (including idle lobby & PiP).
    DisposableEffect(Unit) {
        val chatRelayListener = WatchPartyChatManager.syncOpenChatListener
        WatchPartyHostManager.openChatRelayListener = chatRelayListener
        onDispose {
            if (WatchPartyHostManager.openChatRelayListener === chatRelayListener) {
                WatchPartyHostManager.openChatRelayListener = null
            }
        }
    }
    LaunchedEffect(WatchPartyHostManager.isActive, WatchPartyHostManager.controller) {
        val hostController = WatchPartyHostManager.controller
        if (WatchPartyHostManager.isActive && hostController != null) {
            WatchPartyChatManager.attachWatchPartySync(hostController)
        } else if (hostController == null && !isGuestWatchParty) {
            // Host session ended; nothing else attached in guest mode.
            WatchPartyChatManager.detachWatchPartySync(null)
        }
    }

    LaunchedEffect(watchPartyEndedReason) {
        if (watchPartyEndedReason != null) {
            WatchPartyChatManager.suppressHostClosedNotice()
        }
    }

    LaunchedEffect(isInWatchParty) {
        if (isInWatchParty) {
            wasInWatchParty = true
        } else {
            if (WatchPartyChatManager.isDrawerOpen) {
                WatchPartyChatManager.closeDrawer()
            }
            if (wasInWatchParty) {
                // Cancellation-safe debounce so rapid movie/series/PiP handoffs never tear down active Chat.
                delay(200L)
                wasInWatchParty = false
                WatchPartyChatManager.closeDrawer()
                val suppressNotice = watchPartyEndedReason != null
                withContext(Dispatchers.IO) {
                    WatchPartyChatManager.shutdownForWatchPartyEnd(suppressHostClosedNotice = suppressNotice)
                }
            }
        }
    }

    // Root-layered decoupled Watch Party Chat drawer, Host/Join panel, media lightbox, and non-player toggle.
    // WatchPartyChatManager is intentionally outside MoviePipSession so MEDIA_SWITCH rebuilds never affect Chat.
    // When inside Movie, Series, or Guest Watch Party players, the Chat button renders inline in the player top-right HUD.
    val chatAccountUsername = userName.ifBlank { userEmail.substringBefore('@') }
    val isInsideAnyPlayerView = activeGuestWatchPartySession != null ||
        selectedMovieForPlayer != null ||
        selectedSeriesForDetail != null
    if (isInWatchParty && !WatchPartyChatManager.isDrawerOpen && !isInsideAnyPlayerView && !effectiveFullscreen) {
        PlayerTopRightChatButton(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 74.dp, end = 24.dp)
                .zIndex(39f)
        )
    }

    val activeChatMediaTitle: String? = when {
        selectedMovieForPlayer != null -> selectedMovieForPlayer!!.title.takeIf { it.isNotBlank() }
        activeGuestWatchPartySession != null -> {
            val guestTitle = activeMoviePlayerHolder.session?.watchPartyMetadata?.title
                ?.takeIf { it.isNotBlank() && !WatchPartyMediaMetadata.isPlaceholderWatchPartyTitle(it) }
                ?: expandedPlayerSession?.watchPartyMetadata?.title
                    ?.takeIf { it.isNotBlank() && !WatchPartyMediaMetadata.isPlaceholderWatchPartyTitle(it) }
            guestTitle ?: WatchPartyHostManager.activeMediaTitle.takeIf { it.isNotBlank() }
        }
        selectedSeriesForDetail != null -> {
            val series = selectedSeriesForDetail!!
            val epMeta = activeMoviePlayerHolder.session?.seriesMeta?.takeIf { it.seriesId == series.id }
                ?: expandedPlayerSession?.seriesMeta?.takeIf { it.seriesId == series.id }
            if (epMeta != null && epMeta.seasonNumber > 0 && epMeta.episodeNumber > 0) {
                "${series.title} • S%02dE%02d".format(epMeta.seasonNumber, epMeta.episodeNumber)
            } else {
                series.title.takeIf { it.isNotBlank() }
            }
        }
        pipSession != null -> {
            val pip = pipSession!!
            val epMeta = pip.seriesMeta
            if (epMeta != null && epMeta.seasonNumber > 0 && epMeta.episodeNumber > 0) {
                "${pip.movie.title} • S%02dE%02d".format(epMeta.seasonNumber, epMeta.episodeNumber)
            } else {
                pip.displayTitle.takeIf { it.isNotBlank() } ?: pip.movie.title.takeIf { it.isNotBlank() }
            }
        }
        else -> null
    }
    LaunchedEffect(activeChatMediaTitle) {
        WatchPartyChatManager.updateActiveMediaTitle(activeChatMediaTitle)
    }

    val hasActiveChatVideo = expandedPlayerSession != null || activeMoviePlayerHolder.session != null || pipSession != null
    WatchPartyChatManager.activeFrameProvider = {
        val activeP = expandedPlayerSession?.player ?: activeMoviePlayerHolder.session?.player ?: pipSession?.player
        activeP?.currentFrame to activeP?.currentTimeMs
    }
    val isNormalDockedChat = !effectiveFullscreen &&
        (selectedMovieForPlayer != null || activeGuestWatchPartySession != null || selectedSeriesForDetail != null)
    if (!isNormalDockedChat) {
        val overlayTopInset = when {
            effectiveFullscreen -> 68.dp // Clears top padding (20.dp) + top bar row (38–42.dp) + 8.dp gap
            else -> 64.dp // Clears DesktopTopBar on non-player Library views
        }
        val overlayBottomInset = when {
            effectiveFullscreen -> 92.dp // Clears fullscreen transport bar + scrubber thumb + 12.dp breathing room
            else -> 0.dp
        }
        WatchPartyChatDrawer(
            visible = isInWatchParty && WatchPartyChatManager.isDrawerOpen,
            isDocked = false,
            showHostClosedModal = true,
            hasActiveVideo = hasActiveChatVideo,
            topInset = overlayTopInset,
            bottomInset = overlayBottomInset,
            currentMoviePosMsProvider = { activeMoviePlayerHolder.session?.player?.currentTimeMs },
            onOpenHostPanel = { WatchPartyChatManager.isHostPanelOpen = true },
            onClose = { WatchPartyChatManager.closeDrawer() },
            modifier = Modifier.zIndex(40f)
        )
    } else {
        // Keep the Host-closed modal root-layered even while Chat is docked inside Movie or Series players.
        WatchPartyHostClosedModal(modifier = Modifier.zIndex(65f))
    }

    WatchPartyChatHostPanel(
        visible = WatchPartyChatManager.isHostPanelOpen,
        accountUsername = chatAccountUsername,
        nickname = DesktopAppSettings.state.watchPartyNickname,
        defaultRoomTitle = WatchPartyHostManager.activeMediaTitle.ifBlank { expandedPlayerSession?.displayTitle.orEmpty() },
        onDismiss = { WatchPartyChatManager.isHostPanelOpen = false },
        modifier = Modifier.fillMaxSize().zIndex(52f)
    )

    WatchPartyOpenChatInviteToast(
        isInWatchParty = isInWatchParty,
        accountUsername = chatAccountUsername,
        nickname = DesktopAppSettings.state.watchPartyNickname,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 24.dp, bottom = if (effectiveFullscreen) 104.dp else 28.dp)
            .zIndex(48f)
    )

    WatchPartyChatMediaViewer()

    // Root-layered iOS 27 Liquid Glass Morph popover anchored directly to the top-right Watch Party pill.
    // Kept mounted across exit so LiquidGlassMorphContainer finishes its full droplet drain animation.
    JoinWatchPartyDialog(
        visible = showJoinWatchPartyDialog,
        anchorBoundsInRoot = watchPartyAnchorBounds,
        workspaceBoundsInRoot = workspaceBounds,
        containerSizePx = rootContainerSize,
        defaultAccountUsername = userName.ifBlank { userEmail.substringBefore('@') },
        onDismiss = { showJoinWatchPartyDialog = false },
        onJoin = { session ->
            showJoinWatchPartyDialog = false
            isSidebarOpen = false
            if (effectiveFullscreen) {
                onToggleFullscreen()
            }
            if (activeGuestWatchPartySession != null) {
                val activeGuest = activeMoviePlayerHolder.session?.takeIf { it.isGuestWatchParty }
                activeMoviePlayerHolder.session = null
                if (activeGuest != null) {
                    teardownPipWatchPartyIfNeeded(activeGuest)
                    activeGuest.player.release()
                }
            } else {
                minimizeActiveMovieToPip()
            }
            if (pipSession?.isGuestWatchParty == true) {
                closeAndReleasePip()
            }
            clearPendingSeriesNavigation()
            clearPendingMovieNavigation()
            selectedSeriesForDetail = null
            selectedMovieForPlayer = null
            activeGuestWatchPartySession = session
        },
        modifier = Modifier.zIndex(60f)
    )

    // Root-level animated modal when the Host closes or switches episodes in Watch Party (works from full player OR PiP).
    AnimatedVisibility(
        visible = watchPartyEndedReason != null,
        enter = fadeIn(animationSpec = tween(durationMillis = 220)),
        exit = fadeOut(animationSpec = tween(durationMillis = 180)),
        modifier = Modifier.fillMaxSize().zIndex(70f)
    ) {
        val currentReason = watchPartyEndedReason.orEmpty()
        WatchPartyEndedModal(
            reason = currentReason,
            onDismiss = { dismissWatchPartyEndedModal() },
            cardModifier = Modifier.animateEnterExit(
                enter = fadeIn(animationSpec = tween(durationMillis = 220)) +
                    scaleIn(
                        initialScale = 0.88f,
                        animationSpec = FluidMotionKit.Bouncy
                    ),
                exit = fadeOut(animationSpec = tween(durationMillis = 160)) +
                    scaleOut(
                        targetScale = 0.94f,
                        animationSpec = tween(durationMillis = 160)
                    )
            )
        )
    }
    }
    }
}

@Composable
private fun WatchPartyEndedModal(
    reason: String,
    onDismiss: () -> Unit,
    cardModifier: Modifier = Modifier
) {
    val iconScale = remember { Animatable(0.6f) }
    LaunchedEffect(Unit) {
        iconScale.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.55f, stiffness = 420f)
        )
    }

    DisposableEffect(Unit) {
        val dispatcher = KeyEventDispatcher { e ->
            if (e.id == KeyEvent.KEY_PRESSED &&
                (e.keyCode == KeyEvent.VK_ENTER || e.keyCode == KeyEvent.VK_ESCAPE)
            ) {
                onDismiss()
                true
            } else {
                false
            }
        }
        val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        kfm.addKeyEventDispatcher(dispatcher)
        onDispose { kfm.removeKeyEventDispatcher(dispatcher) }
    }

    val subtitle = if (reason == "host_switched_episode") {
        "The host switched episodes and closed this watch party."
    } else {
        "The host closed the watch party. Playback has stopped."
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xA605070B))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = ClotubeStudioTokens.ElevatedSurface.copy(alpha = 0.96f),
            shadowElevation = 24.dp,
            border = BorderStroke(1.dp, Color(0x24FFFFFF)),
            modifier = cardModifier.width(344.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .graphicsLayer {
                            scaleX = iconScale.value
                            scaleY = iconScale.value
                        }
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x1AE11D48))
                        .border(1.dp, Color(0x33E11D48), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LinkOff,
                        contentDescription = null,
                        tint = Color(0xFFFB7185),
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Watch Party Ended",
                    color = Color(0xFFF8FAFC),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = subtitle,
                    color = Color(0xFF94A3B8),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(22.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ClotubeStudioTokens.StudioWhite,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onDismiss)
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Back to Home",
                            color = ClotubeStudioTokens.StudioWhiteInk,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

private data class ParsedJoinInput(
    val session: GuestWatchPartySession?,
    val derivedSyncUrl: String = "",
    val derivedToken: String = "",
    val errorMessage: String? = null
)

private fun parseJoinWatchPartyInput(
    rawStreamUrl: String,
    rawCustomSyncUrl: String,
    rawCustomToken: String
): ParsedJoinInput {
    val streamUrl = rawStreamUrl.trim()
    if (streamUrl.isEmpty()) {
        return ParsedJoinInput(session = null, errorMessage = "Enter the host's LAN stream URL.")
    }

    val uri = try {
        URI(streamUrl)
    } catch (_: Exception) {
        return ParsedJoinInput(session = null, errorMessage = "Malformed stream URL.")
    }

    val scheme = uri.scheme?.lowercase().orEmpty()
    if (scheme != "http" && scheme != "https") {
        return ParsedJoinInput(session = null, errorMessage = "Stream URL must start with http:// or https://.")
    }

    val host = uri.host?.takeIf { it.isNotBlank() }
        ?: return ParsedJoinInput(session = null, errorMessage = "Stream URL is missing a valid host IP.")

    val port = uri.port
    if (port != -1 && port !in 1..65535) {
        return ParsedJoinInput(session = null, errorMessage = "Stream URL has an invalid port.")
    }

    val rawPath = uri.rawPath.orEmpty()
    if (!rawPath.startsWith("/share/")) {
        return ParsedJoinInput(
            session = null,
            errorMessage = "Stream URL must use the /share/<sessionToken> path."
        )
    }
    val tokenFromPath = rawPath.removePrefix("/share/")
    if (tokenFromPath.isBlank() || tokenFromPath.contains('/')) {
        return ParsedJoinInput(
            session = null,
            errorMessage = "Stream URL is missing a valid session token after /share/."
        )
    }

    val effectivePort = when {
        port in 1..65535 -> port
        scheme == "https" -> 443
        else -> 80
    }
    var syncPortFromQuery: Int? = null
    val streamQuery = uri.rawQuery.orEmpty()
    if (streamQuery.isNotEmpty()) {
        for (pair in streamQuery.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val k = pair.substring(0, idx)
            if (k == "sync") {
                val rawSyncPort = pair.substring(idx + 1).trim()
                val parsedSyncPort = rawSyncPort.toIntOrNull()
                if (parsedSyncPort == null || parsedSyncPort !in 1..65535) {
                    return ParsedJoinInput(
                        session = null,
                        derivedToken = tokenFromPath,
                        errorMessage = "Invalid ?sync=<port> parameter (expected 1-65535)."
                    )
                }
                syncPortFromQuery = parsedSyncPort
            }
        }
    }
    val derivedSyncPort = syncPortFromQuery ?: effectivePort
    val defaultSyncUrl = "ws://$host:$derivedSyncPort${WatchPartySyncController.SYNC_PATH}"
    val cleanStreamUrl = if (port in 1..65535) {
        "$scheme://$host:$port$rawPath"
    } else {
        "$scheme://$host$rawPath"
    }

    val customSyncUrl = rawCustomSyncUrl.trim()
    var tokenFromSyncQuery: String? = null
    val finalSyncUrl = if (customSyncUrl.isNotEmpty()) {
        val syncUri = try {
            URI(customSyncUrl)
        } catch (_: Exception) {
            return ParsedJoinInput(session = null, derivedSyncUrl = defaultSyncUrl, derivedToken = tokenFromPath, errorMessage = "Malformed custom sync URL.")
        }
        if (!syncUri.scheme.equals("ws", ignoreCase = true)) {
            return ParsedJoinInput(session = null, derivedSyncUrl = defaultSyncUrl, derivedToken = tokenFromPath, errorMessage = "Custom sync URL must start with ws://.")
        }
        val syncHost = syncUri.host?.takeIf { it.isNotBlank() }
            ?: return ParsedJoinInput(session = null, derivedSyncUrl = defaultSyncUrl, derivedToken = tokenFromPath, errorMessage = "Custom sync URL is missing a host IP.")
        if (syncUri.port !in 1..65535) {
            return ParsedJoinInput(session = null, derivedSyncUrl = defaultSyncUrl, derivedToken = tokenFromPath, errorMessage = "Custom sync URL must include an explicit port.")
        }
        val syncPath = syncUri.path?.takeIf { it.isNotBlank() } ?: WatchPartySyncController.SYNC_PATH
        val query = syncUri.rawQuery.orEmpty()
        if (query.isNotEmpty()) {
            for (pair in query.split('&')) {
                val idx = pair.indexOf('=')
                if (idx > 0 && pair.substring(0, idx) == "token") {
                    tokenFromSyncQuery = pair.substring(idx + 1).takeIf { it.isNotBlank() }
                }
            }
        }
        "ws://$syncHost:${syncUri.port}$syncPath"
    } else {
        defaultSyncUrl
    }

    val finalToken = rawCustomToken.trim().ifEmpty { tokenFromSyncQuery ?: tokenFromPath }
    if (finalToken.isBlank()) {
        return ParsedJoinInput(session = null, derivedSyncUrl = defaultSyncUrl, derivedToken = tokenFromPath, errorMessage = "Session token cannot be empty.")
    }

    return ParsedJoinInput(
        session = GuestWatchPartySession(
            streamUrl = cleanStreamUrl,
            syncUrl = finalSyncUrl,
            sessionToken = finalToken
        ),
        derivedSyncUrl = defaultSyncUrl,
        derivedToken = tokenFromPath,
        errorMessage = null
    )
}

@Composable
private fun JoinWatchPartyGlassInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    hasError: Boolean = false,
    isMonospace: Boolean = true,
    focusRequester: FocusRequester? = null,
    imeAction: ImeAction = ImeAction.Done,
    onSubmit: (() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null
) {
    var isFocused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = when {
            hasError -> Color(0xB3FB7185)
            isFocused -> ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.78f)
            else -> Color(0x24FFFFFF)
        },
        animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
        label = "wp_input_border"
    )
    val wellFill by animateColorAsState(
        targetValue = if (isFocused) Color(0xA6080C15) else Color(0x73060A11),
        animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
        label = "wp_input_fill"
    )
    val shape = remember { RoundedCornerShape(13.dp) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                color = if (isFocused) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp,
                maxLines = 1
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(shape)
                .background(wellFill)
                .border(1.dp, borderColor, shape)
                .padding(start = 13.dp, end = if (trailingContent != null) 6.dp else 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = Color(0xFF526074),
                        fontSize = 11.5.sp,
                        fontFamily = if (isMonospace) FontFamily.Monospace else FontFamily.SansSerif,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = ClotubeStudioTokens.TextPrimary,
                        fontSize = 12.sp,
                        fontFamily = if (isMonospace) FontFamily.Monospace else FontFamily.SansSerif,
                        fontWeight = FontWeight.Normal
                    ),
                    cursorBrush = SolidColor(ClotubeStudioTokens.CinemaCobalt),
                    keyboardOptions = KeyboardOptions(imeAction = imeAction),
                    keyboardActions = KeyboardActions(onDone = { onSubmit?.invoke() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                        .onFocusChanged { isFocused = it.isFocused }
                        .onPreviewKeyEvent { keyEvent ->
                            if (keyEvent.type == KeyEventType.KeyDown &&
                                (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter) &&
                                onSubmit != null
                            ) {
                                onSubmit()
                                true
                            } else {
                                false
                            }
                        }
                )
            }
            if (trailingContent != null) {
                trailingContent()
            }
        }
    }
}

@Composable
private fun JoinWatchPartyDialog(
    visible: Boolean,
    anchorBoundsInRoot: Rect?,
    workspaceBoundsInRoot: Rect?,
    containerSizePx: IntSize,
    defaultAccountUsername: String = "",
    onDismiss: () -> Unit,
    onJoin: (GuestWatchPartySession) -> Unit,
    modifier: Modifier = Modifier
) {
    // Keep the scrim and morph container mounted until the exit droplet animation finishes.
    val scrimTransitionState = remember { MutableTransitionState(false) }
    scrimTransitionState.targetState = visible

    var streamUrlInput by remember { mutableStateOf("") }
    var nicknameInput by remember { mutableStateOf(DesktopAppSettings.state.watchPartyNickname) }
    var showAdvanced by remember { mutableStateOf(false) }
    var customSyncUrlInput by remember { mutableStateOf("") }
    var customTokenInput by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pasteFeedback by remember { mutableStateOf(false) }
    var pasteBounceTrigger by remember { mutableIntStateOf(0) }
    var openBounceTrigger by remember { mutableIntStateOf(0) }

    val linkFocusRequester = remember { FocusRequester() }
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    // Reset form only when opening so text remains intact while draining closed.
    LaunchedEffect(visible) {
        if (visible) {
            errorMessage = null
            pasteFeedback = false
            nicknameInput = DesktopAppSettings.state.watchPartyNickname
            openBounceTrigger++
            kotlinx.coroutines.delay(130L)
            runCatching { linkFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(pasteBounceTrigger) {
        if (pasteBounceTrigger > 0) {
            pasteFeedback = true
            kotlinx.coroutines.delay(1200L)
            pasteFeedback = false
        }
    }

    DisposableEffect(visible) {
        if (!visible) return@DisposableEffect onDispose {}
        val dispatcher = KeyEventDispatcher { e ->
            if (e.id == java.awt.event.KeyEvent.KEY_PRESSED && e.keyCode == java.awt.event.KeyEvent.VK_ESCAPE) {
                latestOnDismiss()
                true
            } else {
                false
            }
        }
        val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        kfm.addKeyEventDispatcher(dispatcher)
        onDispose { kfm.removeKeyEventDispatcher(dispatcher) }
    }

    if (!scrimTransitionState.currentState && !scrimTransitionState.targetState) {
        return
    }

    val scrimTransition = rememberTransition(scrimTransitionState, label = "wp_scrim_transition")
    val scrimAlpha by scrimTransition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 220, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 235, easing = FastOutLinearInEasing)
        },
        label = "wp_scrim_alpha"
    ) { isOpen -> if (isOpen) 1f else 0f }

    val liveParse = remember(streamUrlInput, customSyncUrlInput, customTokenInput) {
        if (streamUrlInput.isBlank()) null
        else parseJoinWatchPartyInput(streamUrlInput, customSyncUrlInput, customTokenInput)
    }
    val canJoin = liveParse?.session != null
    val hasLiveError = !errorMessage.isNullOrBlank() || (streamUrlInput.isNotBlank() && liveParse?.session == null)

    val readClipboardText: () -> String? = {
        try {
            val cb = Toolkit.getDefaultToolkit().systemClipboard
            if (cb.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                (cb.getData(DataFlavor.stringFlavor) as? String)?.trim()?.takeIf { it.isNotEmpty() }
            } else null
        } catch (_: Throwable) {
            null
        }
    }

    val submitJoin: () -> Unit = {
        val parsed = parseJoinWatchPartyInput(
            rawStreamUrl = streamUrlInput,
            rawCustomSyncUrl = customSyncUrlInput,
            rawCustomToken = customTokenInput
        )
        val session = parsed.session
        if (session != null) {
            val cleanNickname = WatchPartySyncController.sanitizeViewerName(nicknameInput, fallback = "")
            DesktopAppSettings.update { copy(watchPartyNickname = cleanNickname) }
            onJoin(session.copy(nickname = cleanNickname))
        } else {
            errorMessage = parsed.errorMessage ?: "Invalid Watch Party URL."
        }
    }

    val density = LocalDensity.current
    val panelWidth = 412.dp
    val panelWidthPx = with(density) { panelWidth.toPx() }
    val edgeMarginPx = with(density) { 16.dp.toPx() }
    val anchorGapPx = with(density) { 10.dp.toPx() }

    val originOffset = workspaceBoundsInRoot?.topLeft ?: Offset.Zero
    val hasValidAnchor = anchorBoundsInRoot != null &&
        anchorBoundsInRoot.width > 1f &&
        containerSizePx.width > 0

    val panelOffset: IntOffset
    val morphOrigin: TransformOrigin
    if (hasValidAnchor) {
        val localAnchor = anchorBoundsInRoot!!.translate(-originOffset.x, -originOffset.y)
        val maxLeft = (containerSizePx.width - panelWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val desiredLeft = localAnchor.right + with(density) { 8.dp.toPx() } - panelWidthPx
        val clampedLeft = desiredLeft.coerceIn(edgeMarginPx, maxLeft)
        val clampedTop = (localAnchor.bottom + anchorGapPx)
            .coerceIn(with(density) { 54.dp.toPx() }, (containerSizePx.height - with(density) { 260.dp.toPx() }).coerceAtLeast(54f))
        val anchorCenterX = (localAnchor.left + localAnchor.right) * 0.5f
        val pivotX = ((anchorCenterX - clampedLeft) / panelWidthPx.coerceAtLeast(1f)).coerceIn(0.18f, 0.90f)
        panelOffset = IntOffset(clampedLeft.roundToInt(), clampedTop.roundToInt())
        morphOrigin = TransformOrigin(pivotX, 0.0f)
    } else {
        panelOffset = IntOffset(0, with(density) { 64.dp.roundToPx() })
        morphOrigin = TransformOrigin(0.84f, 0.0f)
    }

    val glassBadgeRim = remember {
        Brush.verticalGradient(
            colors = listOf(Color(0x52FFFFFF), Color(0x14FFFFFF), Color(0x3D5B9BF8))
        )
    }
    val glassDividerBrush = remember {
        Brush.horizontalGradient(
            colors = listOf(Color.Transparent, Color(0x26FFFFFF), Color.Transparent)
        )
    }

    val closeInteraction = remember { MutableInteractionSource() }
    val isCloseHovered by closeInteraction.collectIsHoveredAsState()
    val isClosePressed by closeInteraction.collectIsPressedAsState()
    val closeScale by animateFloatAsState(
        targetValue = when {
            isClosePressed -> 0.86f
            isCloseHovered -> 1.08f
            else -> 1f
        },
        animationSpec = if (isClosePressed) FluidMotionKit.TactilePress else FluidMotionKit.SilkSpring,
        label = "wp_close_scale"
    )

    val pasteInteraction = remember { MutableInteractionSource() }
    val isPasteHovered by pasteInteraction.collectIsHoveredAsState()
    val isPastePressed by pasteInteraction.collectIsPressedAsState()
    val pasteScale by animateFloatAsState(
        targetValue = if (isPastePressed) 0.92f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "wp_paste_scale"
    )

    val cancelInteraction = remember { MutableInteractionSource() }
    val isCancelHovered by cancelInteraction.collectIsHoveredAsState()
    val isCancelPressed by cancelInteraction.collectIsPressedAsState()
    val cancelScale by animateFloatAsState(
        targetValue = if (isCancelPressed) 0.94f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "wp_cancel_scale"
    )

    val joinInteraction = remember { MutableInteractionSource() }
    val isJoinHovered by joinInteraction.collectIsHoveredAsState()
    val isJoinPressed by joinInteraction.collectIsPressedAsState()
    val joinScale by animateFloatAsState(
        targetValue = when {
            isJoinPressed -> 0.94f
            isJoinHovered && canJoin -> 1.03f
            else -> 1f
        },
        animationSpec = if (isJoinPressed) FluidMotionKit.TactilePress else FluidMotionKit.SilkSpring,
        label = "wp_join_scale"
    )

    val advChevronRotation by animateFloatAsState(
        targetValue = if (showAdvanced) 180f else 0f,
        animationSpec = FluidMotionKit.SilkSpring,
        label = "wp_adv_chevron"
    )

    Box(modifier = modifier.fillMaxSize()) {
        // Subtle frosted dim scrim fading smoothly in sync with the Liquid Glass droplet morph.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrimAlpha.coerceIn(0f, 1f) }
                .background(Color(0x6605070C))
                .then(
                    if (visible) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss
                        )
                    } else {
                        Modifier
                    }
                )
        )

        // Anchored iOS 27 Liquid Glass Morph card blooming directly from the Watch Party pill.
        Box(
            modifier = if (hasValidAnchor) {
                Modifier.offset { panelOffset }
            } else {
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 64.dp, end = 24.dp)
            }
        ) {
            LiquidGlassMorphContainer(
                visible = visible,
                seedSize = 34.dp,
                targetCornerRadius = 22.dp,
                transformOrigin = morphOrigin,
                liftOffsetDp = 12f,
                animateOnMount = true,
                consumeClicksWhenVisible = true,
                modifier = Modifier.width(panelWidth)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(Color(0x385B9BF8), Color(0x1493C5FD))
                                        )
                                    )
                                    .border(1.dp, glassBadgeRim, RoundedCornerShape(12.dp))
                                    .symbolBounce(openBounceTrigger, peakScale = 1.16f, durationMs = 380),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Groups,
                                    contentDescription = null,
                                    tint = ClotubeStudioTokens.SoftIce,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = "Join Watch Party",
                                    color = Color.White,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = (-0.2).sp
                                )
                                Text(
                                    text = "Paste a LAN or Tailscale invite link",
                                    color = ClotubeStudioTokens.TextSecondary,
                                    fontSize = 11.5.sp
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .graphicsLayer {
                                    scaleX = closeScale
                                    scaleY = closeScale
                                }
                                .clip(CircleShape)
                                .background(
                                    if (isCloseHovered) Color(0x26FFFFFF) else Color(0x12FFFFFF)
                                )
                                .border(1.dp, Color(0x1FFFFFFF), CircleShape)
                                .clickable(
                                    interactionSource = closeInteraction,
                                    indication = null,
                                    onClick = onDismiss
                                )
                                .pointerHoverIcon(PointerIcon.Hand),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close",
                                tint = if (isCloseHovered) Color.White else ClotubeStudioTokens.TextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    // Subtle refracted glass hairline
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(glassDividerBrush)
                    )

                    // Live Persistent Host Session Control Card (copy invite / end Watch Party from any screen)
                    if (WatchPartyHostManager.isActive) {
                        val hostTitle = WatchPartyHostManager.activeMediaTitle.ifBlank {
                            if (WatchPartyHostManager.activeMediaKind == WatchPartySyncController.MEDIA_KIND_IDLE) {
                                "Idle — pick a movie or episode"
                            } else {
                                "Streaming live"
                            }
                        }
                        var hostCopied by remember { mutableStateOf(false) }
                        LaunchedEffect(hostCopied) {
                            if (hostCopied) {
                                kotlinx.coroutines.delay(1400L)
                                hostCopied = false
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x1F38BDF8))
                                .border(1.dp, Color(0x4D38BDF8), RoundedCornerShape(14.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF38BDF8))
                                    )
                                    Text(
                                        text = "Hosting • ${WatchPartyHostManager.guestCount} joined",
                                        color = Color(0xFFE0F2FE),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }
                                Text(
                                    text = hostTitle,
                                    color = ClotubeStudioTokens.TextSecondary,
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (hostCopied) Color(0x3310B981) else Color(0x2E5B9BF8),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            if (copyWatchPartyTextToClipboard(WatchPartyHostManager.shareUrl)) {
                                                hostCopied = true
                                            }
                                        }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(vertical = 8.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (hostCopied) "Copied!" else "Copy Invite",
                                            color = if (hostCopied) Color(0xFF6EE7B7) else Color(0xFFDBEAFE),
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0x29E11D48),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            WatchPartyHostManager.stopHostSession("host_closed")
                                            onDismiss()
                                        }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(vertical = 8.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "End Watch Party",
                                            color = Color(0xFFFDA4AF),
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Primary Invite Link Glass Field
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "INVITE LINK",
                                color = ClotubeStudioTokens.TextMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.1.sp
                            )
                            AnimatedContent(
                                targetState = when {
                                    canJoin -> "ready"
                                    streamUrlInput.isNotBlank() -> "invalid"
                                    else -> "idle"
                                },
                                transitionSpec = {
                                    (fadeIn(tween(160)) + scaleIn(initialScale = 0.88f, animationSpec = FluidMotionKit.Snappy))
                                        .togetherWith(fadeOut(tween(120)))
                                },
                                label = "wp_link_status"
                            ) { status ->
                                when (status) {
                                    "ready" -> Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(ClotubeStudioTokens.CinemaCobalt)
                                        )
                                        Text(
                                            text = "Ready to join",
                                            color = ClotubeStudioTokens.SoftIce,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                    "invalid" -> Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFFFB7185))
                                        )
                                        Text(
                                            text = "Check link",
                                            color = Color(0xFFFDA4AF),
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                    else -> Spacer(modifier = Modifier.height(14.dp))
                                }
                            }
                        }

                        JoinWatchPartyGlassInputField(
                            value = streamUrlInput,
                            onValueChange = {
                                streamUrlInput = it
                                errorMessage = null
                            },
                            placeholder = "http://<host>:<port>/share/<token>",
                            hasError = hasLiveError && !errorMessage.isNullOrBlank(),
                            focusRequester = linkFocusRequester,
                            imeAction = ImeAction.Done,
                            onSubmit = submitJoin,
                            trailingContent = {
                                Row(
                                    modifier = Modifier
                                        .graphicsLayer {
                                            scaleX = pasteScale
                                            scaleY = pasteScale
                                        }
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(
                                            when {
                                                pasteFeedback -> Color(0x335B9BF8)
                                                isPasteHovered -> Color(0x2BFFFFFF)
                                                else -> Color(0x17FFFFFF)
                                            }
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = if (pasteFeedback) Color(0x665B9BF8) else Color(0x1FFFFFFF),
                                            shape = RoundedCornerShape(9.dp)
                                        )
                                        .clickable(
                                            interactionSource = pasteInteraction,
                                            indication = null
                                        ) {
                                            readClipboardText()?.let { pasted ->
                                                streamUrlInput = pasted
                                                errorMessage = null
                                                pasteBounceTrigger++
                                            }
                                        }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .symbolBounce(pasteBounceTrigger, peakScale = 1.12f, durationMs = 280)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (pasteFeedback) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = ClotubeStudioTokens.SoftIce,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                    Text(
                                        text = if (pasteFeedback) "Pasted" else "Paste",
                                        color = if (pasteFeedback) ClotubeStudioTokens.SoftIce else Color(0xFFE2E8F0),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        )
                    }

                    // Live Parsed Sync Readiness Capsule
                    AnimatedVisibility(
                        visible = canJoin,
                        enter = fadeIn(tween(200)) + expandVertically(
                            animationSpec = spring(dampingRatio = 0.85f, stiffness = 380f)
                        ),
                        exit = fadeOut(tween(130)) + shrinkVertically(tween(160))
                    ) {
                        val parsedSession = liveParse?.session
                        if (parsedSession != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0x1F5B9BF8))
                                    .border(1.dp, Color(0x385B9BF8), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 11.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = ClotubeStudioTokens.CinemaCobalt,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = parsedSession.syncUrl,
                                    color = Color(0xFFDBEAFE),
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0x2E5B9BF8))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "Token OK",
                                        color = ClotubeStudioTokens.SoftIce,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    // Optional Watch Party Nickname Field (displayed only; real username stays stored in logs & future chat history)
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        JoinWatchPartyGlassInputField(
                            value = nicknameInput,
                            onValueChange = { nicknameInput = it.take(WatchPartySyncController.MAX_VIEWER_NAME_CHARS) },
                            label = "NICKNAME (OPTIONAL)",
                            placeholder = defaultAccountUsername.ifBlank { "Shown in Watch Party" },
                            isMonospace = false,
                            imeAction = ImeAction.Done,
                            onSubmit = submitJoin
                        )
                        Text(
                            text = "Shown to others in the party. Your account username is kept for logs and chat history.",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 10.sp
                        )
                    }

                    // Collapsible Advanced Override Section
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(glassDividerBrush)
                        )
                        val advInteraction = remember { MutableInteractionSource() }
                        val isAdvHovered by advInteraction.collectIsHoveredAsState()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isAdvHovered) Color(0x12FFFFFF) else Color.Transparent)
                                .clickable(
                                    interactionSource = advInteraction,
                                    indication = null
                                ) { showAdvanced = !showAdvanced }
                                .pointerHoverIcon(PointerIcon.Hand)
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = if (isAdvHovered || showAdvanced) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextMuted,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Advanced — Sync URL & Token override",
                                    color = if (isAdvHovered || showAdvanced) ClotubeStudioTokens.TextPrimary else ClotubeStudioTokens.TextSecondary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = if (isAdvHovered || showAdvanced) Color.White else ClotubeStudioTokens.TextMuted,
                                modifier = Modifier
                                    .size(16.dp)
                                    .graphicsLayer {
                                        transformOrigin = TransformOrigin.Center
                                        rotationZ = advChevronRotation
                                    }
                            )
                        }

                        AnimatedVisibility(
                            visible = showAdvanced,
                            enter = fadeIn(tween(200, easing = FluidMotionKit.CinemaDecel)) + expandVertically(
                                animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f)
                            ),
                            exit = fadeOut(tween(130)) + shrinkVertically(tween(170))
                        ) {
                            Column(
                                modifier = Modifier.padding(top = 2.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                JoinWatchPartyGlassInputField(
                                    value = customSyncUrlInput,
                                    onValueChange = {
                                        customSyncUrlInput = it
                                        errorMessage = null
                                    },
                                    label = "CUSTOM SYNC URL (OPTIONAL)",
                                    placeholder = liveParse?.derivedSyncUrl?.ifBlank { "ws://<host>:<port>/sync" }
                                        ?: "ws://<host>:<port>/sync",
                                    imeAction = ImeAction.Next
                                )
                                JoinWatchPartyGlassInputField(
                                    value = customTokenInput,
                                    onValueChange = {
                                        customTokenInput = it
                                        errorMessage = null
                                    },
                                    label = "CUSTOM SESSION TOKEN (OPTIONAL)",
                                    placeholder = if (!liveParse?.derivedToken.isNullOrBlank()) {
                                        "Auto-extracted from /share/..."
                                    } else {
                                        "Override session token"
                                    },
                                    isMonospace = false,
                                    imeAction = ImeAction.Done,
                                    onSubmit = submitJoin
                                )
                            }
                        }
                    }

                    // Inline Validation Error Pill
                    AnimatedVisibility(
                        visible = !errorMessage.isNullOrBlank(),
                        enter = fadeIn(tween(160)) + expandVertically(tween(180)),
                        exit = fadeOut(tween(120)) + shrinkVertically(tween(150))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(11.dp))
                                .background(Color(0x1FFB7185))
                                .border(1.dp, Color(0x4DFB7185), RoundedCornerShape(11.dp))
                                .padding(horizontal = 11.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = Color(0xFFFB7185),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = errorMessage.orEmpty(),
                                color = Color(0xFFFECDD3),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    // Action Footer (iOS 27 Glass Pill Buttons)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .height(36.dp)
                                .graphicsLayer {
                                    scaleX = cancelScale
                                    scaleY = cancelScale
                                }
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (isCancelHovered) Color(0x1FFFFFFF) else Color(0x0DFFFFFF)
                                )
                                .border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(999.dp))
                                .clickable(
                                    interactionSource = cancelInteraction,
                                    indication = null,
                                    onClick = onDismiss
                                )
                                .pointerHoverIcon(PointerIcon.Hand)
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Cancel",
                                color = if (isCancelHovered) Color.White else ClotubeStudioTokens.TextSecondary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Row(
                            modifier = Modifier
                                .height(36.dp)
                                .graphicsLayer {
                                    scaleX = joinScale
                                    scaleY = joinScale
                                }
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    ClotubeStudioTokens.StudioWhite.copy(alpha = if (canJoin) 1f else 0.36f)
                                )
                                .clickable(
                                    interactionSource = joinInteraction,
                                    indication = null,
                                    onClick = submitJoin
                                )
                                .pointerHoverIcon(PointerIcon.Hand)
                                .padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = ClotubeStudioTokens.StudioWhiteInk,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Join Stream",
                                color = ClotubeStudioTokens.StudioWhiteInk,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClotubeHamburgerBrandHeader(
    onToggleSidebar: () -> Unit,
    onLogoClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val menuInteraction = remember { MutableInteractionSource() }
        val isMenuHovered by menuInteraction.collectIsHoveredAsState()

        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (isMenuHovered) ClotubeStudioTokens.ElevatedHover else Color.Transparent)
                .clickable(
                    interactionSource = menuInteraction,
                    indication = null,
                    onClick = onToggleSidebar
                )
                .pointerHoverIcon(PointerIcon.Hand),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Menu,
                contentDescription = "Toggle Navigation Drawer",
                tint = ClotubeStudioTokens.TextPrimary,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        val brandInteraction = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(
                    interactionSource = brandInteraction,
                    indication = null,
                    onClick = onLogoClick
                )
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            com.clotube.desktop.ui.components.ClotubeGlyphIcon(size = 28.dp)
            Text(
                text = "Clotube",
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.3).sp
            )
        }
    }
}

@Composable
private fun DesktopSlideInSidebarDrawer(
    visible: Boolean,
    activeSection: DesktopNavSection,
    onSelectSection: (DesktopNavSection) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        // Dimmed Scrim Backdrop
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x8804060A))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
        }

        // Slide-In Frosted Liquid Glass Navigation Drawer
        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(
                animationSpec = tween(240, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
            ) { -it } + fadeIn(tween(180)),
            exit = slideOutHorizontally(
                animationSpec = tween(200, easing = FastOutLinearInEasing)
            ) { -it } + fadeOut(tween(150)),
            modifier = Modifier.fillMaxHeight()
        ) {
            val glassConfig = LocalAmbientGlassConfig.current
            val rimBoost = glassConfig.rimIntensity
            val navBaseColor = Color(0xFF101522)
            val navBounds = remember { mutableStateMapOf<DesktopNavSection, Rect>() }
            val activeX = remember { Animatable(0f) }
            val activeY = remember { Animatable(0f) }
            val activeW = remember { Animatable(0f) }
            val activeH = remember { Animatable(0f) }
            val activeAlpha = remember { Animatable(0f) }
            var hasInitializedActive by remember { mutableStateOf(false) }

            val activeRect = navBounds[activeSection]
            LaunchedEffect(activeSection, activeRect) {
                val target = activeRect ?: return@LaunchedEffect
                if (!hasInitializedActive) {
                    activeX.snapTo(target.left)
                    activeY.snapTo(target.top)
                    activeW.snapTo(target.width)
                    activeH.snapTo(target.height)
                    activeAlpha.snapTo(1f)
                    hasInitializedActive = true
                } else {
                    val slideSpring = spring<Float>(dampingRatio = 0.78f, stiffness = 420f)
                    launch { activeX.animateTo(target.left, slideSpring) }
                    launch { activeY.animateTo(target.top, slideSpring) }
                    launch { activeW.animateTo(target.width, slideSpring) }
                    launch { activeH.animateTo(target.height, slideSpring) }
                    launch { activeAlpha.animateTo(1f, tween(160, easing = FluidMotionKit.CinemaDecel)) }
                }
            }

            Row(
                modifier = Modifier
                    .width(232.dp)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { /* Consume pointer clicks inside drawer surface */ }
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    navBaseColor.copy(alpha = 1f),
                                    ClotubeStudioTokens.RecessedChrome.copy(alpha = 1f)
                                )
                            )
                        )
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.045f * rimBoost),
                                    Color.Transparent,
                                    ClotubeStudioTokens.SoftIce.copy(alpha = 0.02f * rimBoost)
                                )
                            )
                        )
                ) {
                    // Drawer Top Header aligned pixel-for-pixel with DesktopFigmaTopBar (56.dp height, 16.dp start padding)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        ClotubeHamburgerBrandHeader(
                            onToggleSidebar = onDismiss,
                            onLogoClick = { onSelectSection(DesktopNavSection.HOME) }
                        )
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f * rimBoost), thickness = 1.dp)

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 24.dp)
                            .drawWithContent {
                                val a = activeAlpha.value.coerceIn(0f, 1f)
                                if (a > 0.005f && activeW.value > 1f && activeH.value > 1f) {
                                    val l = activeX.value
                                    val t = activeY.value
                                    val w = activeW.value
                                    val h = activeH.value
                                    val rPx = 10.dp.toPx().coerceAtMost(minOf(w, h) * 0.5f)
                                    val corner = CornerRadius(rPx, rPx)
                                    val topLeft = Offset(l, t)
                                    val rectSize = Size(w, h)

                                    // Crisp outer shadow halo
                                    drawRoundRect(
                                        color = Color(0x52000000).copy(alpha = 0.32f * a),
                                        topLeft = Offset(l, t + 1.5.dp.toPx()),
                                        size = rectSize,
                                        cornerRadius = corner,
                                        style = Stroke(width = 3.dp.toPx())
                                    )
                                    // Frosted glass active pill fill
                                    drawRoundRect(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(
                                                Color.White.copy(alpha = 0.12f * a),
                                                ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.09f * a)
                                            ),
                                            startY = t,
                                            endY = t + h
                                        ),
                                        topLeft = topLeft,
                                        size = rectSize,
                                        cornerRadius = corner
                                    )
                                    // Faint inner top sheen
                                    drawRoundRect(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(
                                                Color.White.copy(alpha = 0.08f * a),
                                                Color.Transparent
                                            ),
                                            startY = t,
                                            endY = t + h * 0.55f
                                        ),
                                        topLeft = topLeft,
                                        size = rectSize,
                                        cornerRadius = corner
                                    )
                                    // Specular hairline gradient rim
                                    drawRoundRect(
                                        brush = Brush.linearGradient(
                                            colors = listOf(
                                                Color.White.copy(alpha = (0.28f * rimBoost * a).coerceIn(0f, 1f)),
                                                Color.White.copy(alpha = (0.08f * rimBoost * a).coerceIn(0f, 1f)),
                                                ClotubeStudioTokens.SoftIce.copy(alpha = (0.22f * rimBoost * a).coerceIn(0f, 1f))
                                            ),
                                            start = Offset(l, t),
                                            end = Offset(l + w, t + h)
                                        ),
                                        topLeft = topLeft,
                                        size = rectSize,
                                        cornerRadius = corner,
                                        style = Stroke(width = 1.dp.toPx())
                                    )
                                    // Attached 3.dp CinemaCobalt left indicator bar gliding with the box
                                    val barW = 3.dp.toPx()
                                    val barH = 18.dp.toPx().coerceAtMost((h - 8.dp.toPx()).coerceAtLeast(4f))
                                    val barX = l + 6.dp.toPx()
                                    val barY = t + (h - barH) * 0.5f
                                    drawRoundRect(
                                        color = ClotubeStudioTokens.CinemaCobalt.copy(alpha = a),
                                        topLeft = Offset(barX, barY),
                                        size = Size(barW, barH),
                                        cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f)
                                    )
                                }
                                drawContent()
                            },
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val navItems = listOf(
                            DesktopNavSection.HOME,
                            DesktopNavSection.MOVIES,
                            DesktopNavSection.SERIES,
                            DesktopNavSection.WATCHLIST,
                            DesktopNavSection.DISCOVER,
                            DesktopNavSection.RECENTS
                        )

                        navItems.forEach { section ->
                            DrawerNavItemRow(
                                section = section,
                                isSelected = activeSection == section,
                                onClick = { onSelectSection(section) },
                                modifier = Modifier.onGloballyPositioned { coords ->
                                    val pos = coords.positionInParent()
                                    val sz = coords.size
                                    navBounds[section] = Rect(pos.x, pos.y, pos.x + sz.width, pos.y + sz.height)
                                }
                            )
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        // Bottom Settings Navigation Item
                        DrawerNavItemRow(
                            section = DesktopNavSection.SETTINGS,
                            isSelected = activeSection == DesktopNavSection.SETTINGS,
                            onClick = { onSelectSection(DesktopNavSection.SETTINGS) },
                            modifier = Modifier.onGloballyPositioned { coords ->
                                val pos = coords.positionInParent()
                                val sz = coords.size
                                navBounds[DesktopNavSection.SETTINGS] = Rect(pos.x, pos.y, pos.x + sz.width, pos.y + sz.height)
                            }
                        )
                    }
                }

                // Right-edge 1.dp translucent specular hairline divider
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.05f * rimBoost),
                                    Color.White.copy(alpha = 0.16f * rimBoost),
                                    ClotubeStudioTokens.SoftIce.copy(alpha = 0.09f * rimBoost),
                                    Color.White.copy(alpha = 0.04f * rimBoost)
                                )
                            )
                        )
                )
            }
        }
    }
}

@Composable
private fun DrawerNavItemRow(
    section: DesktopNavSection,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rimBoost = LocalAmbientGlassConfig.current.rimIntensity
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = remember { RoundedCornerShape(10.dp) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            // Instant hover box & outline (zero sliding delay or fade trail); active pill slides smoothly on click
            .background(if (!isSelected && isHovered) Color.White.copy(alpha = 0.06f) else Color.Transparent)
            .border(
                width = 1.dp,
                color = if (!isSelected && isHovered) Color.White.copy(alpha = 0.15f * rimBoost) else Color.Transparent,
                shape = shape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val itemIcon = if (section == DesktopNavSection.WATCHLIST) {
                if (isSelected) Icons.Rounded.Bookmarks else Icons.Rounded.BookmarkBorder
            } else {
                section.icon
            }

            Icon(
                imageVector = itemIcon,
                contentDescription = section.label,
                tint = when {
                    isSelected -> ClotubeStudioTokens.CinemaCobalt
                    isHovered -> Color(0xFFCBD5E1)
                    else -> ClotubeStudioTokens.TextMuted
                },
                modifier = Modifier.size(18.dp)
            )

            Spacer(modifier = Modifier.width(12.dp))

            Text(
                text = section.label,
                color = when {
                    isSelected -> Color.White
                    isHovered -> Color(0xFFE2E8F0)
                    else -> ClotubeStudioTokens.TextSecondary
                },
                fontSize = 13.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TopBarHistoryNavButtons(
    canGoBack: Boolean,
    canGoForward: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        TopBarNavCircleButton(
            icon = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = "Navigate Back",
            enabled = canGoBack,
            onClick = onBack
        )
        TopBarNavCircleButton(
            icon = Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = "Navigate Forward",
            enabled = canGoForward,
            onClick = onForward
        )
    }
}

@Composable
private fun TopBarNavCircleButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(
                when {
                    !enabled -> ClotubeStudioTokens.ElevatedSurface.copy(alpha = 0.42f)
                    isHovered -> ClotubeStudioTokens.ElevatedHover
                    else -> ClotubeStudioTokens.ElevatedSurface
                }
            )
            .then(
                if (enabled) {
                    Modifier
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            onClick = onClick
                        )
                        .pointerHoverIcon(PointerIcon.Hand)
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                !enabled -> ClotubeStudioTokens.TextMuted.copy(alpha = 0.35f)
                isHovered -> Color.White
                else -> Color(0xFFCBD5E1)
            },
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun DesktopFigmaTopBar(
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    isSearchFieldFocused: Boolean = false,
    onSearchFocusChanged: (Boolean) -> Unit = {},
    onSearchSubmit: () -> Unit = {},
    isSearchActive: Boolean = false,
    searchFocusRequester: FocusRequester,
    userName: String,
    userEmail: String,
    userAvatarUrl: String = "",
    onSignOut: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onToggleSidebar: () -> Unit = {},
    onBrandClick: () -> Unit = {},
    canGoBack: Boolean = false,
    canGoForward: Boolean = false,
    onNavigateBack: () -> Unit = {},
    onNavigateForward: () -> Unit = {},
    onJoinWatchParty: () -> Unit = {},
    isWatchPartyPopupOpen: Boolean = false,
    onWatchPartyButtonBoundsChanged: (Rect) -> Unit = {},
    minimizeFraction: Float = 0f
) {
    var showAccountMenu by remember { mutableStateOf(false) }
    var searchPillWidthPx by remember { mutableIntStateOf(0) }
    val recentSearchesRevision = DesktopSearchHistoryManager.recentSearchesRevision.intValue
    val recentSearches = remember(userEmail, recentSearchesRevision) {
        DesktopSearchHistoryManager.getRecentSearches(userEmail)
    }
    val showRecentDropdown = isSearchFieldFocused &&
        searchQuery.trim().length < 2 &&
        recentSearches.isNotEmpty() &&
        searchPillWidthPx > 0
    val avatarKey = remember(userEmail) {
        val safeEmail = userEmail.trim().lowercase().replace(Regex("[^a-z0-9._@-]"), "_").ifBlank { "guest" }
        "user_avatar_$safeEmail"
    }
    val avatarBitmap = rememberCanonicalArtwork(
        canonicalKey = avatarKey,
        candidateUrl = userAvatarUrl
    )

    val initials = remember(userName) {
        userName.split(" ")
            .mapNotNull { it.firstOrNull()?.uppercaseChar() }
            .take(2)
            .joinToString("")
            .ifBlank { "CU" }
    }

    val searchBorderAlpha by animateFloatAsState(
        targetValue = if (isSearchActive) 1f else 0f,
        animationSpec = tween(160),
        label = "TopBarSearchBorderAlpha"
    )

    val safeMinimize = minimizeFraction.coerceIn(0f, 1f)
    // Never scale or translate the top bar so popup lists and scrolling never resize it;
    // fade in a subtle frosted glass backdrop and bottom hairline divider instead.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(ClotubeStudioTokens.VoidCanvas.copy(alpha = 0.78f * safeMinimize))
    ) {
        if (safeMinimize > 0.02f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color.White.copy(alpha = 0.10f * safeMinimize))
            )
        }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(start = 16.dp, end = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ClotubeHamburgerBrandHeader(
                onToggleSidebar = onToggleSidebar,
                onLogoClick = onBrandClick
            )

            Spacer(modifier = Modifier.width(14.dp))

            TopBarHistoryNavButtons(
                canGoBack = canGoBack,
                canGoForward = canGoForward,
                onBack = onNavigateBack,
                onForward = onNavigateForward
            )

            Spacer(modifier = Modifier.width(16.dp))

            // Search Input Pill (borderless tonal at rest, subtle CinemaCobalt focus hairline when active)
            Box(
                modifier = Modifier.weight(1f, fill = false)
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(min = 320.dp, max = 440.dp)
                        .height(36.dp)
                        .onSizeChanged { searchPillWidthPx = it.width }
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            onSearchFocusChanged(true)
                            try {
                                searchFocusRequester.requestFocus()
                            } catch (_: Throwable) {}
                        },
                    shape = RoundedCornerShape(10.dp),
                    color = ClotubeStudioTokens.ElevatedSurface,
                    border = if (searchBorderAlpha > 0.01f) {
                        BorderStroke(1.dp, ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.45f * searchBorderAlpha))
                    } else {
                        null
                    }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "Search",
                                tint = if (isSearchActive) ClotubeStudioTokens.CinemaCobalt else ClotubeStudioTokens.TextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            androidx.compose.foundation.text.BasicTextField(
                                value = searchQuery,
                                onValueChange = onSearchChange,
                                singleLine = true,
                                cursorBrush = SolidColor(ClotubeStudioTokens.CinemaCobalt),
                                textStyle = androidx.compose.ui.text.TextStyle(
                                    color = Color.White,
                                    fontSize = 13.sp
                                ),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { onSearchSubmit() }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(searchFocusRequester)
                                    .onFocusChanged { focusState ->
                                        onSearchFocusChanged(focusState.isFocused)
                                    }
                                    .onPreviewKeyEvent { keyEvent ->
                                        if (keyEvent.type == KeyEventType.KeyDown &&
                                            (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)
                                        ) {
                                            onSearchSubmit()
                                            true
                                        } else {
                                            false
                                        }
                                    },
                                decorationBox = { innerTextField ->
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            text = "Search Drive, TMDB, movies, series...",
                                            color = ClotubeStudioTokens.TextMuted,
                                            fontSize = 13.sp
                                        )
                                    }
                                    innerTextField()
                                }
                            )
                        }

                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear",
                                tint = ClotubeStudioTokens.TextSecondary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        onSearchChange("")
                                        try {
                                            searchFocusRequester.requestFocus()
                                        } catch (_: Throwable) {}
                                    }
                                    .pointerHoverIcon(PointerIcon.Hand)
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = ClotubeStudioTokens.ElevatedHover
                            ) {
                                Text(
                                    text = "Ctrl K",
                                    color = ClotubeStudioTokens.TextMuted,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = ClotubeStudioTokens.TabularNumericStyle,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                if (showRecentDropdown) {
                    val density = LocalDensity.current
                    val dropdownWidthDp = with(density) { searchPillWidthPx.toDp() }
                    val dropdownOffsetY = with(density) { 42.dp.roundToPx() }

                    Popup(
                        alignment = Alignment.TopStart,
                        offset = IntOffset(x = 0, y = dropdownOffsetY),
                        onDismissRequest = { onSearchFocusChanged(false) },
                        properties = PopupProperties(focusable = false)
                    ) {
                        LiquidGlassMorphContainer(
                            visible = showRecentDropdown,
                            seedSize = 28.dp,
                            targetCornerRadius = 12.dp,
                            transformOrigin = TransformOrigin(0.15f, 0.0f),
                            animateOnMount = true,
                            consumeClicksWhenVisible = false,
                            modifier = Modifier.width(dropdownWidthDp)
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                // Compact header ("Recent" on left, "Clear" action on right)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Recent",
                                        color = ClotubeStudioTokens.TextMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Clear",
                                        color = ClotubeStudioTokens.CinemaCobalt,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .clickable {
                                                DesktopSearchHistoryManager.clearRecentSearches(userEmail)
                                            }
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    )
                                }

                                HorizontalDivider(
                                    color = Color(0x18FFFFFF),
                                    thickness = 1.dp
                                )

                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 280.dp)
                                        .padding(vertical = 4.dp, horizontal = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    items(
                                        items = recentSearches,
                                        key = { "dropdown_recent_${it.query.lowercase()}_${it.timestamp}" }
                                    ) { entry ->
                                        CompactRecentDropdownRow(
                                            query = entry.query,
                                            onClick = {
                                                DesktopSearchHistoryManager.recordSearchQuery(userEmail, entry.query)
                                                onSearchChange(entry.query)
                                            },
                                            onRemove = {
                                                DesktopSearchHistoryManager.removeSearchQuery(userEmail, entry.query)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Right Actions (Borderless Tonal Watch Party Join + Online Status Pill + Account)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val isOnline by DesktopNetworkMonitor.isOnline.collectAsState()
            val joinInteraction = remember { MutableInteractionSource() }
            val isJoinHovered by joinInteraction.collectIsHoveredAsState()
            val isJoinPressed by joinInteraction.collectIsPressedAsState()
            var joinBounceTrigger by remember { mutableIntStateOf(0) }
            val joinPillScale by animateFloatAsState(
                targetValue = if (isJoinPressed) 0.94f else 1f,
                animationSpec = FluidMotionKit.TactilePress,
                label = "wp_header_pill_scale"
            )
            val joinPillFill by animateColorAsState(
                targetValue = when {
                    isWatchPartyPopupOpen -> Color(0x2E5B9BF8)
                    isJoinHovered -> Color(0xFF1A2436)
                    else -> ClotubeStudioTokens.ElevatedSurface
                },
                animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                label = "wp_header_pill_fill"
            )
            val joinPillBorder by animateColorAsState(
                targetValue = when {
                    isWatchPartyPopupOpen -> Color(0x665B9BF8)
                    isJoinHovered -> Color(0x2B93C5FD)
                    else -> Color.Transparent
                },
                animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                label = "wp_header_pill_border"
            )

            // Compact Liquid Glass Watch Party Join / Hosting pill anchored as the morph origin for the popover
            val isHostingLive = WatchPartyHostManager.isActive
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = when {
                    isHostingLive -> Color(0x2438BDF8)
                    else -> joinPillFill
                },
                border = BorderStroke(
                    1.dp,
                    if (isHostingLive) Color(0x6638BDF8) else joinPillBorder
                ),
                modifier = Modifier
                    .onGloballyPositioned { coords ->
                        onWatchPartyButtonBoundsChanged(coords.boundsInRoot())
                    }
                    .graphicsLayer {
                        scaleX = joinPillScale
                        scaleY = joinPillScale
                    }
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(
                        interactionSource = joinInteraction,
                        indication = null,
                        onClick = {
                            joinBounceTrigger++
                            onJoinWatchParty()
                        }
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isHostingLive) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF38BDF8))
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = "Join Watch Party",
                            tint = when {
                                isWatchPartyPopupOpen -> ClotubeStudioTokens.SoftIce
                                isJoinHovered -> Color(0xFF38BDF8)
                                else -> ClotubeStudioTokens.TextSecondary
                            },
                            modifier = Modifier
                                .size(14.dp)
                                .symbolBounce(joinBounceTrigger, peakScale = 1.24f, durationMs = 300)
                        )
                    }
                    Text(
                        text = if (isHostingLive) "Hosting • ${WatchPartyHostManager.guestCount}" else "Watch Party",
                        color = when {
                            isHostingLive -> Color(0xFFE0F2FE)
                            isWatchPartyPopupOpen -> Color.White
                            isJoinHovered -> Color(0xFF38BDF8)
                            else -> Color(0xFFCBD5E1)
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        style = ClotubeStudioTokens.TabularNumericStyle
                    )
                }
            }

            // STUDIO ONLINE / OFFLINE STATUS PILL (Borderless matte tonal pill)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (isOnline) ClotubeStudioTokens.ElevatedSurface else Color(0xFF1E1116)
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
                            .background(if (isOnline) Color(0xFF10B981) else Color(0xFFEF4444))
                    )
                    Icon(
                        imageVector = if (isOnline) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                        contentDescription = if (isOnline) "Online" else "Offline",
                        tint = if (isOnline) ClotubeStudioTokens.TextSecondary else Color(0xFFF87171),
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (isOnline) "Online" else "Offline",
                        color = if (isOnline) Color(0xFFCBD5E1) else Color(0xFFFCA5A5),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(24.dp))
                        .clickable { showAccountMenu = true }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (avatarBitmap != null) {
                            Image(
                                bitmap = avatarBitmap,
                                contentDescription = userName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Text(
                                text = initials,
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Column {
                        Text(
                            text = userName,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Text(
                            text = "Google account",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 10.sp,
                            maxLines = 1
                        )
                    }

                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Account menu",
                        tint = ClotubeStudioTokens.TextMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }

                if (showAccountMenu) {
                    Popup(
                        alignment = Alignment.TopEnd,
                        offset = IntOffset(
                            x = 0,
                            y = with(LocalDensity.current) { 42.dp.roundToPx() }
                        ),
                        onDismissRequest = { showAccountMenu = false },
                        properties = PopupProperties(focusable = true)
                    ) {
                        LiquidGlassMorphContainer(
                            visible = showAccountMenu,
                            seedSize = 28.dp,
                            targetCornerRadius = 14.dp,
                            transformOrigin = TransformOrigin(0.88f, 0.0f),
                            animateOnMount = true,
                            consumeClicksWhenVisible = false,
                            modifier = Modifier.widthIn(min = 240.dp, max = 300.dp)
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(
                                                Brush.linearGradient(
                                                    listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))
                                                )
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (avatarBitmap != null) {
                                            Image(
                                                bitmap = avatarBitmap,
                                                contentDescription = userName,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Text(
                                                text = initials,
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }

                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = userName,
                                            color = ClotubeStudioTokens.TextPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (userEmail.isNotBlank()) {
                                            Text(
                                                text = userEmail,
                                                color = ClotubeStudioTokens.TextMuted,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color(0x1A10B981))
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF10B981))
                                            )
                                            Text(
                                                text = "Google Account Connected",
                                                color = Color(0xFF34D399),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }

                                HorizontalDivider(
                                    color = Color(0x18FFFFFF),
                                    thickness = 1.dp
                                )

                                val settingsInteraction = remember { MutableInteractionSource() }
                                val isSettingsHovered by settingsInteraction.collectIsHoveredAsState()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (isSettingsHovered) ClotubeStudioTokens.ElevatedHover else Color.Transparent
                                        )
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(
                                            interactionSource = settingsInteraction,
                                            indication = null
                                        ) {
                                            showAccountMenu = false
                                            onOpenSettings()
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Settings,
                                        contentDescription = "Settings",
                                        tint = ClotubeStudioTokens.TextSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Settings",
                                        color = ClotubeStudioTokens.TextPrimary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }

                                HorizontalDivider(
                                    color = Color(0x18FFFFFF),
                                    thickness = 1.dp
                                )

                                val signOutInteraction = remember { MutableInteractionSource() }
                                val isSignOutHovered by signOutInteraction.collectIsHoveredAsState()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (isSignOutHovered) ClotubeStudioTokens.ElevatedHover else Color.Transparent
                                        )
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(
                                            interactionSource = signOutInteraction,
                                            indication = null
                                        ) {
                                            showAccountMenu = false
                                            onSignOut()
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Logout,
                                        contentDescription = "Sign Out",
                                        tint = Color(0xFFFB7185),
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Sign Out",
                                        color = Color(0xFFFB7185),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium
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

@Composable
private fun CompactRecentDropdownRow(
    query: String,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val rowInteraction = remember { MutableInteractionSource() }
    val rowHovered by rowInteraction.collectIsHoveredAsState()
    val removeInteraction = remember { MutableInteractionSource() }
    val removeHovered by removeInteraction.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (rowHovered) ClotubeStudioTokens.ElevatedHover else Color.Transparent)
            .clickable(
                interactionSource = rowInteraction,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.History,
                contentDescription = null,
                tint = if (rowHovered) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextMuted,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = query,
                color = if (rowHovered) Color.White else ClotubeStudioTokens.TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(if (removeHovered) Color(0x33FFFFFF) else Color.Transparent)
                .clickable(
                    interactionSource = removeInteraction,
                    indication = null,
                    onClick = onRemove
                )
                .pointerHoverIcon(PointerIcon.Hand),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Remove $query",
                tint = if (removeHovered) Color.White else ClotubeStudioTokens.TextMuted,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

private val ContinueCardThumbShape = RoundedCornerShape(10.dp)
private val ContinueCardHoverSheenBrush = Brush.verticalGradient(
    colors = listOf(Color(0x2EFFFFFF), Color.Transparent)
)

@Composable
private fun ContinueWatchingShelf(
    items: List<DesktopContinueWatchingItem>,
    userEmail: String,
    accessToken: String,
    onItemClick: (DesktopContinueWatchingItem) -> Unit,
    modifier: Modifier = Modifier,
    movies: List<DesktopMediaItem> = emptyList(),
    series: List<DesktopMediaItem> = emptyList()
) {
    if (items.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                text = "Continue Watching",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )

            Text(
                text = "${items.size} in progress",
                color = ClotubeStudioTokens.TextMuted,
                fontSize = 12.sp,
                style = ClotubeStudioTokens.TabularNumericStyle
            )
        }

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val spacing = 16.dp
            val columns = calculateLandscapeColumns(maxWidth, minCardWidth = 260.dp, spacing = spacing)
            val rows = remember(items, columns) { items.chunked(columns) }

            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                rows.forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing)
                    ) {
                        for (i in 0 until columns) {
                            val item = rowItems.getOrNull(i)
                            if (item != null) {
                                ContinueWatchingCard(
                                    item = item,
                                    userEmail = userEmail,
                                    accessToken = accessToken,
                                    onClick = { onItemClick(item) },
                                    modifier = Modifier.weight(1f),
                                    movies = movies,
                                    series = series
                                )
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueWatchingCard(
    item: DesktopContinueWatchingItem,
    userEmail: String,
    accessToken: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    movies: List<DesktopMediaItem> = emptyList(),
    series: List<DesktopMediaItem> = emptyList()
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val coroutineScope = rememberCoroutineScope()

    val clickFlashAlpha = remember { Animatable(0f) }

    val cardScale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.98f
            isHovered -> 1.022f
            else -> 1.0f
        },
        animationSpec = com.clotube.desktop.ui.motion.FluidMotionKit.SilkSpring,
        label = "continue_card_scale"
    )

    val catalogMovie = remember(item.mediaId, movies) {
        movies.find { it.id == item.mediaId }
    }
    val catalogSeries = remember(item.seriesId, series) {
        if (!item.seriesId.isNullOrBlank()) series.find { it.id == item.seriesId } else null
    }
    val resolvedArtworkUrl = remember(
        item.thumbnailUrl,
        item.fallbackThumbnailUrl,
        catalogSeries?.thumbnailUrl,
        catalogSeries?.fallbackThumbnailUrl,
        catalogMovie?.thumbnailUrl,
        catalogMovie?.fallbackThumbnailUrl
    ) {
        val candidates = listOf(
            item.thumbnailUrl,
            item.fallbackThumbnailUrl,
            catalogSeries?.thumbnailUrl,
            catalogSeries?.fallbackThumbnailUrl,
            catalogMovie?.thumbnailUrl,
            catalogMovie?.fallbackThumbnailUrl
        )
        candidates
            .firstOrNull { !it.isNullOrBlank() && !DesktopContinueWatchingSnapshotStore.isPoisonedDriveFrameUrl(it) }
            ?: candidates.firstOrNull { !it.isNullOrBlank() }
            ?: ""
    }
    val secondaryPosterUrl = remember(
        item.fallbackThumbnailUrl,
        catalogSeries?.thumbnailUrl,
        catalogSeries?.fallbackThumbnailUrl,
        catalogMovie?.thumbnailUrl
    ) {
        listOf(
            item.fallbackThumbnailUrl,
            catalogSeries?.thumbnailUrl,
            catalogSeries?.fallbackThumbnailUrl,
            catalogMovie?.thumbnailUrl
        ).firstOrNull { !it.isNullOrBlank() && !DesktopContinueWatchingSnapshotStore.isPoisonedDriveFrameUrl(it) }
    }
    val fallbackCacheKey = remember(item.mediaId, item.seriesId, item.isSeries) {
        if (item.isSeries && !item.seriesId.isNullOrBlank()) {
            DesktopCanonicalImageCache.seriesPosterKey(item.seriesId)
        } else {
            DesktopCanonicalImageCache.moviePosterKey(item.mediaId)
        }
    }
    val posterBitmap = rememberCanonicalArtwork(
        canonicalKey = DesktopCanonicalImageCache.heroKey(item.mediaId),
        candidateUrl = resolvedArtworkUrl,
        accessToken = accessToken,
        fallbackUrl = secondaryPosterUrl,
        fallbackCanonicalKey = fallbackCacheKey
    )

    // Calculate remaining runtime specifically for the top-right pill
    val remainingMs = (item.durationMs - item.positionMs).coerceAtLeast(0L)
    val remainingStr = remember(remainingMs) {
        val formatted = DesktopWatchHistoryManager.formatRemainingTime(remainingMs)
            .removeSuffix("left")
            .trim()
        if (formatted.isNotBlank()) "$formatted left" else ""
    }

    // Clean subtitle below thumbnail (e.g., "S1 E8 • Episode Title" or movie genre)
    val bottomSubtitle = remember(item.subtitle, item.isSeries, catalogMovie?.genre) {
        val clean = item.subtitle
            .replace(Regex("(?i)\\s*•?\\s*\\d+h?\\s*\\d*m?\\s*left"), "")
            .replace(Regex("^S(\\d+)E(\\d+)"), "S$1 E$2")
            .trim()
        when {
            clean.isNotBlank() && !clean.equals("Movie", ignoreCase = true) && !clean.contains("left", ignoreCase = true) -> clean
            !item.isSeries && !catalogMovie?.genre.isNullOrBlank() -> catalogMovie!!.genre
            item.isSeries -> "Series"
            else -> "Movie"
        }
    }

    Column(
        modifier = modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    coroutineScope.launch {
                        clickFlashAlpha.snapTo(0.45f)
                        clickFlashAlpha.animateTo(0f, tween(260))
                    }
                    onClick()
                }
            )
    ) {
        // Borderless 16:9 Artwork Frame
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .graphicsLayer {
                    scaleX = cardScale
                    scaleY = cardScale
                    clip = false
                }
                .shadow(
                    elevation = if (isHovered) 14.dp else 0.dp,
                    shape = ContinueCardThumbShape,
                    ambientColor = Color(0x99000000),
                    spotColor = Color(0x99000000)
                )
                .clip(ContinueCardThumbShape)
                .background(ClotubeStudioTokens.ElevatedSurface)
        ) {
            if (posterBitmap != null) {
                Image(
                    bitmap = posterBitmap,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                TypographicFallbackPoster(
                    title = item.title,
                    year = null,
                    isSeries = item.isSeries,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Subtle Top-Edge Specular Sheen on Hover
            if (isHovered) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .align(Alignment.TopCenter)
                        .background(ContinueCardHoverSheenBrush)
                )
            }

            // Top-Left Episode Pill (Series only; zero MOVIE badge on movies)
            if (item.isSeries) {
                val episodeBadgeText = if ((item.seasonNumber ?: 0) >= 1 && (item.episodeNumber ?: 0) >= 1) {
                    "S${item.seasonNumber} E${item.episodeNumber}"
                } else {
                    "Series"
                }
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = Color(0xCC090C12),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                ) {
                    Text(
                        text = episodeBadgeText,
                        color = ClotubeStudioTokens.TextPrimary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = ClotubeStudioTokens.TabularNumericStyle,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            // Top-Right Remaining Time Pill
            if (remainingStr.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = Color(0xCC090C12),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                ) {
                    Text(
                        text = remainingStr,
                        color = Color(0xFFCBD5E1),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        style = ClotubeStudioTokens.TabularNumericStyle,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            // Bottom-Right Frosted Play Disc on Hover
            if (isHovered) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(0xD9090C12))
                        .border(1.dp, Color(0x2EFFFFFF), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Bottom 3.dp Progress Track flush with thumbnail edge
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .align(Alignment.BottomCenter)
                    .background(Color(0x4D1E293B))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(item.progressFraction.coerceIn(0.02f, 1f))
                        .background(ClotubeStudioTokens.CinemaCobalt)
                )
            }

            // Flash Ripple Layer Triggered on Click
            if (clickFlashAlpha.value > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.White.copy(alpha = clickFlashAlpha.value * 0.4f))
                )
            }
        }

        Spacer(modifier = Modifier.height(9.dp))

        // Below-Thumbnail Metadata directly on #07090E
        Text(
            text = item.title,
            color = ClotubeStudioTokens.TextPrimary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = bottomSubtitle,
            color = ClotubeStudioTokens.TextMuted,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = ClotubeStudioTokens.TabularNumericStyle
        )
    }
}

@Composable
private fun FigmaHomeContent(
    featuredItem: DesktopMediaItem?,
    continueWatching: List<DesktopMediaItem>,
    movies: List<DesktopMediaItem>,
    series: List<DesktopMediaItem>,
    userEmail: String = "",
    accessToken: String = "",
    watchHistoryRevision: Int = 0,
    onMovieClick: (DesktopMediaItem) -> Unit,
    onNavigateSection: (DesktopNavSection) -> Unit,
    onSeriesClick: (DesktopMediaItem) -> Unit,
    onContinueWatchingClick: ((DesktopContinueWatchingItem) -> Unit)? = null,
    onRescan: () -> Unit = {},
    isSyncing: Boolean = false
) {
    val scrollState = rememberScrollState()

    val cachedData = remember(userEmail) {
        if (userEmail.isNotBlank()) DesktopLibraryCache.loadSync(userEmail) else null
    }
    val effectiveMovies = if (movies.isNotEmpty()) movies else (cachedData?.movies ?: emptyList())
    val effectiveSeries = if (series.isNotEmpty()) series else (cachedData?.series ?: emptyList())
    val hasMedia = effectiveMovies.isNotEmpty() || effectiveSeries.isNotEmpty()

    remember(userEmail) {
        if (userEmail.isNotBlank()) {
            HeroSlotStateMachine.hydrateFromLocalSnapshot(userEmail)
        }
        userEmail
    }

    val globalRevision = DesktopWatchHistoryManager.historyRevision.intValue
    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val continueWatchingItems = remember(userEmail, effectiveMovies, effectiveSeries, watchHistoryRevision, globalRevision, watchlistRevision) {
        DesktopWatchHistoryManager.getContinueWatching(userEmail, effectiveMovies, effectiveSeries)
    }

    val heroSlotState by HeroSlotStateMachine.heroState.collectAsState()

    LaunchedEffect(featuredItem?.id, featuredItem?.thumbnailUrl) {
        if (featuredItem != null) {
            HeroSlotStateMachine.onCatalogFeaturedAvailable(featuredItem)
        }
    }

    val handleResumeHero: (ContinueWatchingDisplayData) -> Unit = { cw ->
        val matchedMovie = effectiveMovies.find { it.id == cw.mediaId }
        val isMovie = matchedMovie != null && !cw.isSeries
        val headerSub = cw.seriesTitle?.takeIf { it.isNotBlank() } ?: cw.displayHeader
        val cwItem = DesktopContinueWatchingItem(
            mediaId = cw.mediaId,
            title = cw.displayTitle.ifBlank { cw.seriesTitle ?: cw.episodeTitle ?: "Resume" },
            subtitle = headerSub,
            thumbnailUrl = cw.canonicalArtworkUrl,
            fallbackThumbnailUrl = cw.canonicalArtworkUrl,
            positionMs = cw.currentPositionMs,
            durationMs = cw.durationMs,
            progressFraction = cw.progressFraction,
            isSeries = cw.isSeries && !isMovie,
            seriesId = cw.seriesId,
            seasonNumber = cw.seasonNumber,
            episodeNumber = cw.episodeNumber,
            episodeTitle = cw.episodeTitle.orEmpty(),
            timestamp = cw.updatedAt
        )
        onContinueWatchingClick?.invoke(cwItem)
    }

    val handleFeaturedHeroClick: (DesktopMediaItem) -> Unit = { media ->
        if (media.isSeries || effectiveSeries.any { it.id == media.id }) {
            onSeriesClick(media)
        } else {
            onMovieClick(media)
        }
    }

    if (!hasMedia && heroSlotState !is HeroSlotState.ContinueWatching && continueWatchingItems.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(start = 28.dp, end = 28.dp, top = 8.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            HomeHeroSlotBanner(
                heroState = heroSlotState,
                accessToken = accessToken,
                onResumeContinueWatching = handleResumeHero,
                onFeaturedClick = handleFeaturedHeroClick
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isSyncing) {
                    // Subtle inline indexing pill underneath the Hero skeleton (no centered blocking spinner)
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0D111A))
                            .border(1.dp, Color(0xFF1B2234), RoundedCornerShape(12.dp))
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Indexing items from Google Drive...",
                                color = Color.White,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Scanning Movies and Series folders in the background.",
                                color = Color(0xFF8E9BAE),
                                fontSize = 11.5.sp
                            )
                        }
                    }
                } else {
                    // Subtle, non-intrusive inline card (never a floating popup)
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF0D111A)),
                        border = BorderStroke(1.dp, Color(0xFF1B2234)),
                        modifier = Modifier.widthIn(max = 440.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF131D2E)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudQueue,
                                    contentDescription = null,
                                    tint = ClotubeStudioTokens.CinemaCobalt,
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            Text(
                                text = "No Media Indexed in Google Drive",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                text = "Clotube connected to your account, but found 0 movies or series folders in Drive. Check that your folders are named 'Movies' or 'Series', or verify your internet connection.",
                                color = Color(0xFF8E9BAE),
                                fontSize = 12.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                lineHeight = 17.sp
                            )

                            Button(
                                onClick = onRescan,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 9.dp),
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                            ) {
                                Icon(imageVector = Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = "Rescan Cloud Library", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                            }
                        }
                    }
                }
            }
        }
        return
    }

    val heroScope = rememberCoroutineScope()
    val homeCatalogKey = remember(effectiveMovies, effectiveSeries) {
        (effectiveMovies.map { it.id } + effectiveSeries.map { it.id }).toSet()
    }
    val homeHeroState = remember(homeCatalogKey) { HeroCarouselState() }
    val randomHomeHeroEntries = remember(homeCatalogKey) {
        val combined = (effectiveMovies + effectiveSeries)
            .distinctBy { it.id }
            .shuffled(kotlin.random.Random(System.nanoTime()))

        val pool = if (combined.isNotEmpty()) combined else listOfNotNull(featuredItem)
        val seriesIds = effectiveSeries.map { it.id }.toSet()

        pool.map { media ->
            val isSeriesItem = seriesIds.contains(media.id)
            val inProgress = continueWatching.find { it.id == media.id }
            HeroCarouselEntry(
                item = media,
                isSeries = isSeriesItem,
                overlineLabel = if (isSeriesItem) "FEATURED SERIES IN YOUR DRIVE" else "FEATURED MOVIE IN YOUR DRIVE",
                primaryCtaLabel = when {
                    isSeriesItem -> "View series"
                    inProgress != null -> "Resume watching"
                    else -> "Watch now"
                },
                secondaryCtaLabel = "My list",
                portraitPosterUrl = media.thumbnailUrl,
                portraitFallbackUrl = media.fallbackThumbnailUrl,
                wideBackdropUrl = media.fallbackThumbnailUrl?.takeIf { it.isNotBlank() } ?: media.thumbnailUrl,
                wideFallbackUrl = media.thumbnailUrl
            )
        }
    }

    val topPaddingPx = with(LocalDensity.current) { 8.dp.roundToPx() }
    var heroHeightPx by remember { mutableIntStateOf(0) }
    val isHomeHeroVisible by remember(scrollState, topPaddingPx) {
        derivedStateOf {
            heroHeightPx == 0 || scrollState.value < (topPaddingPx + heroHeightPx)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(start = 28.dp, end = 28.dp, top = 8.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        if (randomHomeHeroEntries.isNotEmpty()) {
            HeroStackedCarousel(
                entries = randomHomeHeroEntries,
                userEmail = userEmail,
                accessToken = accessToken,
                cardHeight = 380.dp,
                state = homeHeroState,
                isPausedProvider = { !isHomeHeroVisible },
                modifier = Modifier.onSizeChanged { heroHeightPx = it.height },
                onPrimaryAction = { entry ->
                    if (entry.isSeries) onSeriesClick(entry.item)
                    else onMovieClick(entry.item)
                },
                onSecondaryAction = { entry ->
                    if (userEmail.isNotBlank()) {
                        heroScope.launch {
                            DesktopWatchlistManager.upsertEntry(
                                email = userEmail,
                                title = entry.item.title,
                                mediaType = if (entry.isSeries) WatchlistMediaType.SERIES else WatchlistMediaType.MOVIE,
                                status = WatchlistStatus.WATCH_LATER,
                                driveId = entry.item.id,
                                posterUrl = entry.item.thumbnailUrl,
                                year = entry.item.releaseYear
                            )
                            DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
                        }
                    }
                }
            )
        } else {
            // Layer 2 fallback when catalog is still hydrating while continueWatching exists
            HomeHeroSlotBanner(
                heroState = heroSlotState,
                accessToken = accessToken,
                onResumeContinueWatching = handleResumeHero,
                onFeaturedClick = handleFeaturedHeroClick
            )
        }

        // 2. Continue Watching Shelf (Renders immediately on Frame 1 from cw_shelf_snapshot.json or RAM)
        if (continueWatchingItems.isNotEmpty()) {
            ContinueWatchingShelf(
                items = continueWatchingItems,
                userEmail = userEmail,
                accessToken = accessToken,
                onItemClick = { item ->
                    onContinueWatchingClick?.invoke(item)
                },
                movies = effectiveMovies,
                series = effectiveSeries
            )
        }

        if (effectiveMovies.isNotEmpty()) {
            FigmaCarouselSection(
                title = "Movies",
                actionLabel = "View all",
                items = effectiveMovies,
                accessToken = accessToken,
                userEmail = userEmail,
                onActionClick = { onNavigateSection(DesktopNavSection.MOVIES) },
                onItemClick = onMovieClick,
                isSeriesSection = false
            )
        }

        if (effectiveSeries.isNotEmpty()) {
            FigmaCarouselSection(
                title = "Series",
                actionLabel = "View all",
                items = effectiveSeries,
                accessToken = accessToken,
                userEmail = userEmail,
                onActionClick = { onNavigateSection(DesktopNavSection.SERIES) },
                onItemClick = onSeriesClick,
                isSeriesSection = true
            )
        }
    }
}

@Composable
private fun StudioCategoryChip(
    title: String,
    count: Int,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable { onClick() }
            .pointerHoverIcon(PointerIcon.Hand),
        shape = RoundedCornerShape(20.dp),
        color = if (isSelected) Color(0xFFE2E8F0) else Color(0xFF12151E),
        border = BorderStroke(
            width = 1.dp,
            color = if (isSelected) Color(0xFFE2E8F0) else Color(0xFF1E2433)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                color = if (isSelected) Color(0xFF090A0F) else Color(0xFF94A3B8),
                fontSize = 12.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
            )

            // Embedded Item Count Pill
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) Color(0x26000000) else Color(0xFF1A202C))
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            ) {
                Text(
                    text = "$count",
                    color = if (isSelected) Color(0xFF090A0F) else Color(0xFF64748B),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun FigmaMoviesContent(
    movies: List<DesktopMediaItem>,
    userEmail: String,
    accessToken: String,
    watchHistoryRevision: Int = 0,
    onMovieClick: (DesktopMediaItem) -> Unit
) {
    val globalRevision = DesktopWatchHistoryManager.historyRevision.intValue
    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val lastWatchedMovie = remember(movies, userEmail, watchHistoryRevision, globalRevision, watchlistRevision) {
        DesktopWatchHistoryManager.getLastWatchedMovie(userEmail, movies)
    }

    val groupMoviesByLanguage = DesktopAppSettings.state.groupMoviesByLanguage

    val detectedLanguages = remember(movies) {
        val languages = movies.map { it.language.ifBlank { "English" } }.distinct()
        val priority = listOf("Bengali", "Hindi", "English")
        val sortedPriority = priority.filter { it in languages }
        val others = languages.filter { it !in priority }.sorted()
        listOf("All") + sortedPriority + others
    }
    var selectedLanguage by remember { mutableStateOf("All") }

    val genreFilters = remember(movies) {
        val extracted = movies
            .flatMap { it.genre.split(" • ", ",", "•").map { g -> g.trim() } }
            .filter { it.isNotBlank() && it !in listOf("Movie", "Cinema") }
            .distinct()
        listOf("All") + extracted
    }
    var selectedGenre by remember { mutableStateOf("All") }

    val displayMovies = remember(movies, selectedLanguage, groupMoviesByLanguage, selectedGenre) {
        if (groupMoviesByLanguage) {
            if (selectedLanguage == "All") movies
            else movies.filter { it.language.ifBlank { "English" }.equals(selectedLanguage, ignoreCase = true) }
        } else {
            if (selectedGenre == "All") movies
            else movies.filter { it.genre.contains(selectedGenre, ignoreCase = true) }
        }
    }

    val heroScope = rememberCoroutineScope()
    val moviesCatalogKey = remember(movies) { movies.map { it.id }.toSet() }
    val moviesHeroState = remember(moviesCatalogKey) { HeroCarouselState() }
    val shuffledMovieIds = remember(moviesCatalogKey) {
        movies.map { it.id }.distinct().shuffled(kotlin.random.Random(System.nanoTime()))
    }
    val randomMovieHeroEntries = remember(shuffledMovieIds, movies, lastWatchedMovie) {
        val moviesById = movies.associateBy { it.id }
        shuffledMovieIds.mapNotNull { id ->
            val movie = moviesById[id] ?: return@mapNotNull null
            val resume = lastWatchedMovie?.takeIf { it.mediaId == movie.id && it.positionMs > 0L }
            HeroCarouselEntry(
                item = movie,
                isSeries = false,
                overlineLabel = if (resume != null) "RESUME WATCHING" else "FEATURED MOVIE",
                primaryCtaLabel = if (resume != null) "Resume watching" else "Watch now",
                secondaryCtaLabel = "My list",
                resumeItem = resume,
                portraitPosterUrl = movie.thumbnailUrl,
                portraitFallbackUrl = movie.fallbackThumbnailUrl,
                wideBackdropUrl = resume?.thumbnailUrl?.takeIf { it.isNotBlank() }
                    ?: movie.fallbackThumbnailUrl?.takeIf { it.isNotBlank() }
                    ?: movie.thumbnailUrl,
                wideFallbackUrl = movie.thumbnailUrl
            )
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val spacing = 16.dp
        val contentWidth = (maxWidth - 56.dp).coerceAtLeast(200.dp)
        val isPortraitLayout = true
        val columns = if (isPortraitLayout) {
            calculatePortraitColumns(contentWidth, minCardWidth = 185.dp, spacing = spacing)
        } else {
            calculateLandscapeColumns(contentWidth, minCardWidth = 260.dp, spacing = spacing)
        }
        val movieRows = remember(displayMovies, columns) { displayMovies.chunked(columns) }
        val shelvesByLanguage = remember(movies, detectedLanguages, columns) {
            detectedLanguages
                .asSequence()
                .filter { it != "All" }
                .mapNotNull { lang ->
                    val shelfMovies = movies.filter {
                        it.language.ifBlank { "English" }.equals(lang, ignoreCase = true)
                    }
                    if (shelfMovies.isEmpty()) null
                    else Triple(lang, shelfMovies.size, shelfMovies.chunked(columns))
                }
                .toList()
        }
        val listState = rememberLazyListState()
        val isMoviesHeroVisible by remember(listState) {
            derivedStateOf {
                val info = listState.layoutInfo
                if (info.visibleItemsInfo.isEmpty()) return@derivedStateOf true
                val hero = info.visibleItemsInfo.firstOrNull { it.key == "movies_stacked_hero_carousel" }
                    ?: return@derivedStateOf false
                (hero.offset + hero.size) > info.viewportStartOffset &&
                    hero.offset < info.viewportEndOffset
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 12.dp, bottom = 64.dp)
        ) {
        item(key = "movies_header_row") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = "Movies",
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "${displayMovies.size}",
                        color = ClotubeStudioTokens.TextPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black,
                        style = ClotubeStudioTokens.TabularNumericStyle
                    )
                    Text(
                        text = if (groupMoviesByLanguage && selectedLanguage != "All") "$selectedLanguage movies" else "movies available",
                        color = ClotubeStudioTokens.TextMuted,
                        fontSize = 11.sp
                    )
                }
            }
        }

        if (randomMovieHeroEntries.isNotEmpty()) {
            item(key = "movies_stacked_hero_carousel", contentType = "hero_carousel") {
                Box(modifier = Modifier.padding(top = 24.dp)) {
                    HeroStackedCarousel(
                        entries = randomMovieHeroEntries,
                        userEmail = userEmail,
                        accessToken = accessToken,
                        cardHeight = 350.dp,
                        state = moviesHeroState,
                        isPausedProvider = { !isMoviesHeroVisible },
                        onPrimaryAction = { entry -> onMovieClick(entry.item) },
                        onSecondaryAction = { entry ->
                            if (userEmail.isNotBlank()) {
                                heroScope.launch {
                                    DesktopWatchlistManager.upsertEntry(
                                        email = userEmail,
                                        title = entry.item.title,
                                        mediaType = WatchlistMediaType.MOVIE,
                                        status = WatchlistStatus.WATCH_LATER,
                                        driveId = entry.item.id,
                                        posterUrl = entry.item.thumbnailUrl,
                                        year = entry.item.releaseYear
                                    )
                                    DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
                                }
                            }
                        }
                    )
                }
            }
        }

        item(key = "movies_filter_chips") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (groupMoviesByLanguage) {
                    if (detectedLanguages.size > 1) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            detectedLanguages.forEach { lang ->
                                val isSelected = selectedLanguage.equals(lang, ignoreCase = true)
                                val count = remember(movies, lang) {
                                    if (lang == "All") movies.size
                                    else movies.count { it.language.ifBlank { "English" }.equals(lang, ignoreCase = true) }
                                }

                                StudioCategoryChip(
                                    title = lang,
                                    count = count,
                                    isSelected = isSelected,
                                    onClick = { selectedLanguage = lang }
                                )
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                } else {
                    if (genreFilters.size > 1) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            genreFilters.forEach { genre ->
                                val isSelected = selectedGenre.equals(genre, ignoreCase = true)
                                val count = remember(movies, genre) {
                                    if (genre == "All") movies.size
                                    else movies.count { it.genre.contains(genre, ignoreCase = true) }
                                }

                                StudioCategoryChip(
                                    title = genre,
                                    count = count,
                                    isSelected = isSelected,
                                    onClick = { selectedGenre = genre }
                                )
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        if (groupMoviesByLanguage && selectedLanguage == "All") {
            shelvesByLanguage.forEach { (lang, count, shelfRows) ->
                OttLanguageMovieShelf(
                    language = lang,
                    movieCount = count,
                    shelfRows = shelfRows,
                    columns = columns,
                    spacing = spacing,
                    userEmail = userEmail,
                    accessToken = accessToken,
                    onMovieClick = onMovieClick,
                    isScrollInProgress = { listState.isScrollInProgress }
                )
            }
        } else {
            // Dynamic Movies Grid: responsive auto-fit columns
            items(
                items = movieRows,
                key = { row -> "movies_row_${columns}_${row.joinToString(",") { it.id }}" },
                contentType = { "movie_grid_row" }
            ) { rowItems ->
                MovieGridRow(
                    rowItems = rowItems,
                    columns = columns,
                    spacing = spacing,
                    userEmail = userEmail,
                    accessToken = accessToken,
                    onMovieClick = onMovieClick,
                    isScrollInProgress = listState.isScrollInProgress,
                    modifier = Modifier
                        .padding(top = 24.dp)
                        .scrollTransitionItem(
                            listState = listState,
                            itemKey = "movies_row_${columns}_${rowItems.joinToString(",") { it.id }}"
                        )
                )
            }
        }
    }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.OttLanguageMovieShelf(
    language: String,
    movieCount: Int,
    shelfRows: List<List<DesktopMediaItem>>,
    columns: Int,
    spacing: Dp,
    userEmail: String,
    accessToken: String,
    onMovieClick: (DesktopMediaItem) -> Unit,
    isScrollInProgress: () -> Boolean
) {
    item(key = "ott_shelf_header_$language", contentType = "movie_shelf_header") {
        // Header: title + count pill only (no scroll arrows or "View all")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 24.dp),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$language Movies",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )
            Spacer(modifier = Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1E293B))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "$movieCount",
                    color = ClotubeStudioTokens.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    style = ClotubeStudioTokens.TabularNumericStyle
                )
            }
        }
    }

    itemsIndexed(
        items = shelfRows,
        key = { _, row -> "ott_row_${language}_${row.joinToString(",") { it.id }}" },
        contentType = { _, _ -> "movie_grid_row" }
    ) { rowIndex, rowItems ->
        MovieGridRow(
            rowItems = rowItems,
            columns = columns,
            spacing = spacing,
            userEmail = userEmail,
            accessToken = accessToken,
            onMovieClick = onMovieClick,
            isScrollInProgress = isScrollInProgress(),
            modifier = Modifier.padding(top = if (rowIndex == 0) 14.dp else 24.dp)
        )
    }
}

@Composable
private fun MovieGridRow(
    rowItems: List<DesktopMediaItem>,
    columns: Int,
    spacing: Dp,
    userEmail: String,
    accessToken: String,
    onMovieClick: (DesktopMediaItem) -> Unit,
    isScrollInProgress: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing)
    ) {
        for (i in 0 until columns) {
            val item = rowItems.getOrNull(i)
            if (item != null) {
                MediaCardContextMenuBox(
                    item = item,
                    userEmail = userEmail,
                    accessToken = accessToken,
                    modifier = Modifier.weight(1f)
                ) {
                    DesktopSeriesGridCard(
                        seriesItem = item,
                        userEmail = userEmail,
                        accessToken = accessToken,
                        onClick = { onMovieClick(item) },
                        modifier = Modifier.fillMaxWidth(),
                        isSeries = false,
                        isScrollInProgress = isScrollInProgress
                    )
                }
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MovieHeroBillboard(
    movieItem: DesktopMediaItem,
    resumeItem: DesktopContinueWatchingItem?,
    userEmail: String,
    accessToken: String,
    onPlayClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bannerBitmap = rememberCanonicalArtwork(
        canonicalKey = DesktopCanonicalImageCache.moviePosterKey(movieItem.id),
        candidateUrl = movieItem.thumbnailUrl.orEmpty(),
        accessToken = accessToken,
        fallbackUrl = movieItem.fallbackThumbnailUrl
    )

    val isResume = resumeItem != null && resumeItem.mediaId == movieItem.id && resumeItem.positionMs > 0L

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(340.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF0B0F17))
    ) {
        HeroRightFadeBackdrop(
            bitmap = bannerBitmap,
            contentDescription = movieItem.title
        )

        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth(0.54f)
                .padding(horizontal = 36.dp, vertical = 28.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF94A3B8))
                )
                Text(
                    text = if (isResume) "RESUME WATCHING" else "FEATURED MOVIE",
                    color = Color(0xFF94A3B8),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.6.sp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = movieItem.title.uppercase(),
                color = Color.White,
                fontSize = 38.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (movieItem.durationMs > 0L) {
                    Text(
                        text = formatDuration(movieItem.durationMs),
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(text = "•", color = Color(0xFF64748B), fontSize = 12.sp)
                }
                Text(
                    text = movieItem.genre.ifBlank { "Action • Drama" },
                    color = Color(0xFFCBD5E1),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                if (isResume && resumeItem?.subtitle?.contains("left", ignoreCase = true) == true) {
                    Text(text = "•", color = Color(0xFF64748B), fontSize = 12.sp)
                    Text(
                        text = resumeItem.subtitle.substringAfterLast("•").trim(),
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            val genreList = movieItem.genre.split(" • ", ",", "•").map { it.trim() }.filter { it.isNotBlank() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                genreList.take(3).forEach { tag ->
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color(0xFF101520).copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, Color(0xFF1E2838))
                    ) {
                        Text(
                            text = tag,
                            color = Color(0xFFCBD5E1),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onPlayClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF090A0F)
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(38.dp).pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color(0xFF090A0F),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isResume) "Resume watching" else "Watch now",
                        color = Color(0xFF090A0F),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Bottom Scrubber Bar (Only rendered when movie is in-progress)
        if (isResume && resumeItem != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .align(Alignment.BottomStart)
                    .background(Color(0x331E2838))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(resumeItem.progressFraction.coerceIn(0.02f, 1f))
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0xFF2563EB), Color(0xFF60A5FA))
                            )
                        )
                )
            }
        }
    }
}

// -------------------------------------------------------------
// 2. SERIES CONTENT WITH LAST-WATCHED HERO BILLBOARD & SCRUBBER
// -------------------------------------------------------------
@Composable
private fun FigmaSeriesContent(
    series: List<DesktopMediaItem>,
    userEmail: String,
    accessToken: String,
    watchHistoryRevision: Int = 0,
    onSeriesClick: (DesktopMediaItem, String?) -> Unit
) {
    val globalRevision = DesktopWatchHistoryManager.historyRevision.intValue
    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val lastWatchedSeries = remember(series, userEmail, watchHistoryRevision, globalRevision, watchlistRevision) {
        DesktopWatchHistoryManager.getLastWatchedSeries(userEmail, series)
    }

    val seriesCatalogKey = remember(series) { series.map { it.id }.toSet() }
    val seriesHeroState = remember(seriesCatalogKey) { HeroCarouselState() }
    val shuffledSeriesIds = remember(seriesCatalogKey) {
        series.map { it.id }.distinct().shuffled(kotlin.random.Random(System.nanoTime()))
    }
    val randomSeriesHeroEntries = remember(shuffledSeriesIds, series, lastWatchedSeries) {
        val seriesById = series.associateBy { it.id }
        shuffledSeriesIds.mapNotNull { id ->
            val show = seriesById[id] ?: return@mapNotNull null
            val resume = lastWatchedSeries?.takeIf { it.seriesId == show.id && it.mediaId.isNotBlank() }
            HeroCarouselEntry(
                item = show,
                isSeries = true,
                overlineLabel = if (resume != null) "RESUME EPISODE" else "FEATURED SERIES",
                primaryCtaLabel = if (resume != null) "Resume S${resume.seasonNumber}E${resume.episodeNumber}" else "View Episodes",
                secondaryCtaLabel = "All Episodes",
                episodeSubtitle = resume?.let { r ->
                    val code = "S${r.seasonNumber}E${r.episodeNumber}"
                    if (r.episodeTitle.isNotBlank()) "$code • ${r.episodeTitle}" else code
                },
                resumeItem = resume,
                portraitPosterUrl = show.thumbnailUrl,
                portraitFallbackUrl = show.fallbackThumbnailUrl,
                wideBackdropUrl = resume?.thumbnailUrl?.takeIf { it.isNotBlank() }
                    ?: show.fallbackThumbnailUrl?.takeIf { it.isNotBlank() }
                    ?: show.thumbnailUrl,
                wideFallbackUrl = show.thumbnailUrl
            )
        }
    }

    val genreFilters = remember(series) {
        val extracted = series
            .flatMap { it.genre.split(" • ", ",", "•").map { g -> g.trim() } }
            .map { if (it.equals("Science-Fiction", ignoreCase = true)) "Sci-Fi" else it }
            .filter { it.isNotBlank() && it !in listOf("Series", "TV Series") }
            .distinct()
        listOf("All") + extracted
    }
    var selectedGenre by remember { mutableStateOf("All") }

    val filteredSeries = remember(series, selectedGenre) {
        if (selectedGenre == "All") series
        else series.filter { item ->
            val clean = item.genre.replace("Science-Fiction", "Sci-Fi", ignoreCase = true)
            clean.contains(selectedGenre, ignoreCase = true)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val spacing = 16.dp
        val contentWidth = (maxWidth - 56.dp).coerceAtLeast(200.dp)
        val columns = calculatePortraitColumns(contentWidth, minCardWidth = 185.dp, spacing = spacing)
        val seriesRows = remember(filteredSeries, columns) { filteredSeries.chunked(columns) }
        val listState = rememberLazyListState()
        val isSeriesHeroVisible by remember(listState) {
            derivedStateOf {
                val info = listState.layoutInfo
                if (info.visibleItemsInfo.isEmpty()) return@derivedStateOf true
                val hero = info.visibleItemsInfo.firstOrNull { it.key == "series_stacked_hero_carousel" }
                    ?: return@derivedStateOf false
                (hero.offset + hero.size) > info.viewportStartOffset &&
                    hero.offset < info.viewportEndOffset
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 12.dp, bottom = 64.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
        item(key = "series_header_row") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = "Series",
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "${series.size}",
                        color = ClotubeStudioTokens.TextPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black,
                        style = ClotubeStudioTokens.TabularNumericStyle
                    )
                    Text(
                        text = "series in your library",
                        color = ClotubeStudioTokens.TextMuted,
                        fontSize = 11.sp
                    )
                }
            }
        }

        if (randomSeriesHeroEntries.isNotEmpty()) {
            item(key = "series_stacked_hero_carousel", contentType = "hero_carousel") {
                HeroStackedCarousel(
                    entries = randomSeriesHeroEntries,
                    userEmail = userEmail,
                    accessToken = accessToken,
                    cardHeight = 350.dp,
                    state = seriesHeroState,
                    isPausedProvider = { !isSeriesHeroVisible },
                    onPrimaryAction = { entry ->
                        val epId = entry.resumeItem?.mediaId
                        onSeriesClick(entry.item, epId)
                    },
                    onSecondaryAction = { entry ->
                        onSeriesClick(entry.item, null)
                    }
                )
            }
        }

        if (genreFilters.size > 1) {
            item(key = "series_genre_chips") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    genreFilters.forEach { genre ->
                        val isSelected = selectedGenre.equals(genre, ignoreCase = true)
                        val count = remember(series, genre) {
                            if (genre == "All") series.size
                            else series.count { item ->
                                val clean = item.genre.replace("Science-Fiction", "Sci-Fi", ignoreCase = true)
                                clean.contains(genre, ignoreCase = true)
                            }
                        }

                        StudioCategoryChip(
                            title = genre,
                            count = count,
                            isSelected = isSelected,
                            onClick = { selectedGenre = genre }
                        )
                    }
                }
            }
        }

        // Responsive Auto-Fit Series Grid (Borderless 2:3 Posters)
        itemsIndexed(seriesRows, key = { rowIndex, row -> "${columns}_${rowIndex}_${row.joinToString(",") { it.id }}" }) { rowIndex, rowItems ->
            val rowKey = "${columns}_${rowIndex}_${rowItems.joinToString(",") { it.id }}"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .scrollTransitionItem(listState = listState, itemKey = rowKey),
                horizontalArrangement = Arrangement.spacedBy(spacing)
            ) {
                for (i in 0 until columns) {
                    val item = rowItems.getOrNull(i)
                    if (item != null) {
                        val index = rowIndex * columns + i
                        FluidEntranceContainer(
                            index = index,
                            modifier = Modifier.weight(1f)
                        ) {
                            MediaCardContextMenuBox(
                                item = item,
                                userEmail = userEmail,
                                accessToken = accessToken
                            ) {
                                DesktopSeriesGridCard(
                                    seriesItem = item,
                                    userEmail = userEmail,
                                    accessToken = accessToken,
                                    onClick = { onSeriesClick(item, null) },
                                    modifier = Modifier.fillMaxWidth(),
                                    isSeries = true
                                )
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun SeriesHeroBillboard(
    seriesItem: DesktopMediaItem,
    resumeItem: DesktopContinueWatchingItem?,
    userEmail: String,
    accessToken: String,
    onResumeEpisode: (String) -> Unit,
    onViewEpisodes: () -> Unit,
    modifier: Modifier = Modifier
) {
    val seriesBannerUrl = remember(seriesItem.thumbnailUrl, resumeItem?.thumbnailUrl) {
        val primary = seriesItem.thumbnailUrl?.takeIf { it.isNotBlank() }
        val resume = resumeItem?.thumbnailUrl?.takeIf { it.isNotBlank() }
        if (primary != null && !DesktopContinueWatchingSnapshotStore.isPoisonedDriveFrameUrl(primary)) {
            primary
        } else {
            resume ?: primary.orEmpty()
        }
    }
    val bannerBitmap = rememberCanonicalArtwork(
        canonicalKey = DesktopCanonicalImageCache.seriesPosterKey(seriesItem.id),
        candidateUrl = seriesBannerUrl,
        accessToken = accessToken,
        fallbackUrl = seriesItem.fallbackThumbnailUrl ?: resumeItem?.thumbnailUrl?.takeIf { it.isNotBlank() }
    )

    val isResume = resumeItem != null && resumeItem.mediaId.isNotBlank()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(340.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF0B0F17))
    ) {
        HeroRightFadeBackdrop(
            bitmap = bannerBitmap,
            contentDescription = seriesItem.title
        )

        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth(0.54f)
                .padding(horizontal = 36.dp, vertical = 28.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF94A3B8))
                )
                Text(
                    text = if (isResume) "RESUME EPISODE" else "FEATURED SERIES",
                    color = Color(0xFF94A3B8),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.6.sp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = seriesItem.title.uppercase(),
                color = Color.White,
                fontSize = 38.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(6.dp))

            if (isResume && resumeItem != null) {
                val epCode = "S${resumeItem.seasonNumber}E${resumeItem.episodeNumber}"
                Text(
                    text = "$epCode • ${resumeItem.episodeTitle}",
                    color = Color(0xFFCBD5E1),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            val genreList = seriesItem.genre.split(" • ", ",", "•").map { it.trim() }.filter { it.isNotBlank() }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = genreList.joinToString(" • "),
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )

                if (isResume && resumeItem?.subtitle?.contains("left", ignoreCase = true) == true) {
                    Text(text = "•", color = Color(0xFF64748B), fontSize = 12.sp)
                    Text(
                        text = resumeItem.subtitle.substringAfterLast("•").trim(),
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                genreList.take(3).forEach { tag ->
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color(0xFF101520).copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, Color(0xFF1E2838))
                    ) {
                        Text(
                            text = tag,
                            color = Color(0xFFCBD5E1),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        if (isResume && resumeItem != null) {
                            onResumeEpisode(resumeItem.mediaId)
                        } else {
                            onViewEpisodes()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF090A0F)
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(38.dp).pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color(0xFF090A0F),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isResume && resumeItem != null) {
                            "Resume S${resumeItem.seasonNumber}E${resumeItem.episodeNumber}"
                        } else {
                            "View Episodes"
                        },
                        color = Color(0xFF090A0F),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Surface(
                    modifier = Modifier
                        .height(38.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onViewEpisodes() }
                        .pointerHoverIcon(PointerIcon.Hand),
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0x1FFFFFFF),
                    border = BorderStroke(1.dp, Color(0x26FFFFFF))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "All Episodes",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // Bottom Scrubber Bar (Only rendered when episode is in-progress)
        if (isResume && resumeItem != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .align(Alignment.BottomStart)
                    .background(Color(0x331E2838))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(resumeItem.progressFraction.coerceIn(0.02f, 1f))
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0xFF2563EB), Color(0xFF60A5FA))
                            )
                        )
                )
            }
        }
    }
}

@Composable
fun MediaCardContextMenuBox(
    item: DesktopMediaItem,
    userEmail: String,
    accessToken: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var isPopupMounted by remember { mutableStateOf(false) }
    var targetExpanded by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(IntOffset.Zero) }
    val coroutineScope = rememberCoroutineScope()
    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue

    val currentStatus = remember(item.id, item.title, item.releaseYear, userEmail, watchlistRevision) {
        DesktopWatchlistManager.getStatusForMedia(userEmail, item.title, item.id, year = item.releaseYear)
    }
    val canRemoveFromWatchlist = currentStatus != null

    val dismissMenu: () -> Unit = {
        targetExpanded = false
    }

    Box(
        modifier = modifier.pointerInput(item.id, userEmail) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                        val pos = event.changes.firstOrNull()?.position
                        if (pos != null) {
                            menuOffset = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                            isPopupMounted = true
                            targetExpanded = true
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
            }
        }
    ) {
        content()

        if (isPopupMounted) {
            val density = LocalDensity.current
            val haloPadding = 8.dp
            val haloPaddingPx = with(density) { haloPadding.roundToPx() }
            val glassDividerBrush = remember {
                Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, Color(0x28FFFFFF), Color.Transparent)
                )
            }

            LaunchedEffect(targetExpanded) {
                if (!targetExpanded) {
                    delay(240L)
                    isPopupMounted = false
                }
            }

            Popup(
                offset = IntOffset(menuOffset.x - haloPaddingPx, menuOffset.y - haloPaddingPx),
                onDismissRequest = dismissMenu,
                properties = PopupProperties(focusable = true)
            ) {
                Box(modifier = Modifier.padding(haloPadding)) {
                    LiquidGlassMorphContainer(
                        visible = targetExpanded,
                        seedSize = 26.dp,
                        targetCornerRadius = 16.dp,
                        transformOrigin = TransformOrigin(0f, 0f),
                        liftOffsetDp = 6f,
                        animateOnMount = true,
                        consumeClicksWhenVisible = true,
                        modifier = Modifier.width(226.dp)
                    ) {
                        Column(modifier = Modifier.padding(vertical = 8.dp)) {
                            Text(
                                text = "SET WATCH STATUS",
                                color = ClotubeStudioTokens.TextSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.2.sp,
                                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 6.dp)
                            )

                            WatchlistStatus.selectableStatuses.forEachIndexed { index, statusOption ->
                                val isSelected = currentStatus == statusOption
                                val rowInteraction = remember { MutableInteractionSource() }
                                val rowHovered by rowInteraction.collectIsHoveredAsState()
                                val rowPressed by rowInteraction.collectIsPressedAsState()

                                val itemAlpha = remember { Animatable(0f) }
                                val itemSlideX = remember { Animatable(-8f) }

                                LaunchedEffect(targetExpanded) {
                                    if (targetExpanded) {
                                        itemAlpha.snapTo(0f)
                                        itemSlideX.snapTo(-8f)
                                        delay(index * 22L)
                                        launch {
                                            itemAlpha.animateTo(
                                                targetValue = 1f,
                                                animationSpec = tween(
                                                    durationMillis = 160,
                                                    easing = FluidMotionKit.CinemaDecel
                                                )
                                            )
                                        }
                                        itemSlideX.animateTo(
                                            targetValue = 0f,
                                            animationSpec = FluidMotionKit.SilkSpring
                                        )
                                    }
                                }

                                val rowScale by animateFloatAsState(
                                    targetValue = if (rowPressed) 0.965f else 1f,
                                    animationSpec = FluidMotionKit.TactilePress,
                                    label = "context_row_scale"
                                )
                                val hoverNudgeX by animateFloatAsState(
                                    targetValue = if (rowHovered) 2.5f else 0f,
                                    animationSpec = FluidMotionKit.SilkSpring,
                                    label = "context_row_hover_nudge"
                                )

                                val (iconVector, accentColor, selectedTextColor) = when (statusOption) {
                                    WatchlistStatus.WATCHED -> Triple(
                                        Icons.Rounded.CheckCircle,
                                        Color(0xFF10B981),
                                        Color(0xFF6EE7B7)
                                    )
                                    WatchlistStatus.WATCH_LATER -> Triple(
                                        Icons.Rounded.BookmarkAdd,
                                        ClotubeStudioTokens.CinemaCobalt,
                                        ClotubeStudioTokens.SoftIce
                                    )
                                    WatchlistStatus.REWATCH -> Triple(
                                        Icons.Rounded.Replay,
                                        Color(0xFF3B82F6),
                                        ClotubeStudioTokens.SoftIce
                                    )
                                    WatchlistStatus.UNWATCHED -> Triple(
                                        Icons.Rounded.Check,
                                        Color(0xFF94A3B8),
                                        Color(0xFFCBD5E1)
                                    )
                                }

                                val rowFill by animateColorAsState(
                                    targetValue = when {
                                        isSelected && rowHovered -> accentColor.copy(alpha = 0.22f)
                                        isSelected -> accentColor.copy(alpha = 0.14f)
                                        rowHovered -> Color(0x18FFFFFF)
                                        else -> Color.Transparent
                                    },
                                    animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
                                    label = "context_row_fill"
                                )
                                val rowBorder by animateColorAsState(
                                    targetValue = when {
                                        isSelected && rowHovered -> accentColor.copy(alpha = 0.56f)
                                        isSelected -> accentColor.copy(alpha = 0.38f)
                                        rowHovered -> Color(0x28FFFFFF)
                                        else -> Color.Transparent
                                    },
                                    animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
                                    label = "context_row_border"
                                )

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 1.5.dp)
                                        .graphicsLayer {
                                            alpha = itemAlpha.value
                                            translationX = itemSlideX.value + hoverNudgeX
                                            scaleX = rowScale
                                            scaleY = rowScale
                                        }
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(rowFill)
                                        .border(1.dp, rowBorder, RoundedCornerShape(10.dp))
                                        .clickable(
                                            interactionSource = rowInteraction,
                                            indication = null
                                        ) {
                                            dismissMenu()
                                            coroutineScope.launch {
                                                DesktopWatchlistManager.upsertEntry(
                                                    email = userEmail,
                                                    title = item.title,
                                                    mediaType = if (item.isSeries) WatchlistMediaType.SERIES else WatchlistMediaType.MOVIE,
                                                    status = statusOption,
                                                    driveId = item.id,
                                                    posterUrl = item.thumbnailUrl,
                                                    year = item.releaseYear
                                                )
                                                DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
                                            }
                                        }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .padding(horizontal = 9.dp, vertical = 7.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(24.dp)
                                                    .clip(CircleShape)
                                                    .background(accentColor.copy(alpha = if (isSelected) 0.22f else 0.12f))
                                                    .border(
                                                        0.75.dp,
                                                        accentColor.copy(alpha = if (isSelected) 0.44f else 0.20f),
                                                        CircleShape
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = iconVector,
                                                    contentDescription = statusOption.label,
                                                    tint = if (isSelected) selectedTextColor else accentColor,
                                                    modifier = Modifier.size(13.5.dp)
                                                )
                                            }
                                            Text(
                                                text = statusOption.label,
                                                color = if (isSelected) selectedTextColor else ClotubeStudioTokens.TextPrimary,
                                                fontSize = 12.5.sp,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                            )
                                        }

                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "Active",
                                                tint = selectedTextColor,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            // Edge-faded refracted glass hairline divider
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp, horizontal = 12.dp)
                                    .height(1.dp)
                                    .background(glassDividerBrush)
                            )

                            // Remove from Watchlist Glass Pill Row
                            val removeInteraction = remember { MutableInteractionSource() }
                            val removeHovered by removeInteraction.collectIsHoveredAsState()
                            val removePressed by removeInteraction.collectIsPressedAsState()
                            val removeAlpha = remember { Animatable(0f) }
                            val removeSlideX = remember { Animatable(-8f) }

                            LaunchedEffect(targetExpanded) {
                                if (targetExpanded) {
                                    removeAlpha.snapTo(0f)
                                    removeSlideX.snapTo(-8f)
                                    delay(WatchlistStatus.selectableStatuses.size * 22L)
                                    launch {
                                        removeAlpha.animateTo(
                                            targetValue = 1f,
                                            animationSpec = tween(
                                                durationMillis = 160,
                                                easing = FluidMotionKit.CinemaDecel
                                            )
                                        )
                                    }
                                    removeSlideX.animateTo(
                                        targetValue = 0f,
                                        animationSpec = FluidMotionKit.SilkSpring
                                    )
                                }
                            }

                            val removeScale by animateFloatAsState(
                                targetValue = if (canRemoveFromWatchlist && removePressed) 0.965f else 1f,
                                animationSpec = FluidMotionKit.TactilePress,
                                label = "context_remove_scale"
                            )
                            val removeHoverNudgeX by animateFloatAsState(
                                targetValue = if (canRemoveFromWatchlist && removeHovered) 2.5f else 0f,
                                animationSpec = FluidMotionKit.SilkSpring,
                                label = "context_remove_hover_nudge"
                            )
                            val removeFill by animateColorAsState(
                                targetValue = if (canRemoveFromWatchlist && removeHovered) {
                                    Color(0x24E11D48)
                                } else {
                                    Color.Transparent
                                },
                                animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
                                label = "context_remove_fill"
                            )
                            val removeBorder by animateColorAsState(
                                targetValue = if (canRemoveFromWatchlist && removeHovered) {
                                    Color(0x4DFB7185)
                                } else {
                                    Color.Transparent
                                },
                                animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
                                label = "context_remove_border"
                            )

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                                    .graphicsLayer {
                                        alpha = removeAlpha.value
                                        translationX = removeSlideX.value + removeHoverNudgeX
                                        scaleX = removeScale
                                        scaleY = removeScale
                                    }
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(removeFill)
                                    .border(1.dp, removeBorder, RoundedCornerShape(10.dp))
                                    .clickable(
                                        enabled = canRemoveFromWatchlist,
                                        interactionSource = removeInteraction,
                                        indication = null
                                    ) {
                                        dismissMenu()
                                        coroutineScope.launch {
                                            val removed = DesktopWatchlistManager.removeMediaFromWatchlist(
                                                email = userEmail,
                                                title = item.title,
                                                driveId = item.id
                                            )
                                            if (removed) {
                                                DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
                                                if (!item.isSeries) {
                                                    DesktopWatchHistorySync.pushLocalHistory(userEmail, accessToken, force = true)
                                                }
                                            }
                                        }
                                    }
                                    .then(
                                        if (canRemoveFromWatchlist) {
                                            Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(horizontal = 9.dp, vertical = 7.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (canRemoveFromWatchlist) Color(0x1CE11D48) else Color(0x0DFFFFFF)
                                            )
                                            .border(
                                                0.75.dp,
                                                if (canRemoveFromWatchlist) Color(0x38FB7185) else Color(0x16FFFFFF),
                                                CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.BookmarkRemove,
                                            contentDescription = "Remove from Watchlist",
                                            tint = when {
                                                !canRemoveFromWatchlist -> Color(0xFF475569)
                                                removeHovered -> Color(0xFFFDA4AF)
                                                else -> Color(0xFFFB7185)
                                            },
                                            modifier = Modifier.size(13.5.dp)
                                        )
                                    }
                                    Text(
                                        text = "Remove from Watchlist",
                                        color = when {
                                            !canRemoveFromWatchlist -> Color(0xFF475569)
                                            removeHovered -> Color(0xFFFECDD3)
                                            else -> Color(0xFFFCA5A5)
                                        },
                                        fontSize = 12.5.sp,
                                        fontWeight = if (canRemoveFromWatchlist) FontWeight.Medium else FontWeight.Normal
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

@Composable
fun DesktopSeriesGridCard(
    seriesItem: DesktopMediaItem,
    userEmail: String,
    accessToken: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSeries: Boolean = seriesItem.isSeries,
    isScrollInProgress: Boolean = false
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val cardScale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.98f
            isHovered -> 1.022f
            else -> 1.0f
        },
        animationSpec = com.clotube.desktop.ui.motion.FluidMotionKit.SilkSpring,
        label = "series_card_scale"
    )

    val posterKey = remember(seriesItem.id, isSeries) {
        if (isSeries) DesktopCanonicalImageCache.seriesPosterKey(seriesItem.id)
        else DesktopCanonicalImageCache.moviePosterKey(seriesItem.id)
    }
    val posterBitmap = rememberCanonicalArtwork(
        canonicalKey = posterKey,
        candidateUrl = seriesItem.thumbnailUrl.orEmpty(),
        accessToken = accessToken,
        fallbackUrl = seriesItem.fallbackThumbnailUrl,
        deferLoad = isScrollInProgress,
        allowSyncDiskRead = false
    )

    val cachedSeries = remember(seriesItem.id, userEmail, isSeries) {
        if (isSeries) DesktopSeriesCache.get(userEmail, seriesItem.id) else null
    }
    val seasonCount = cachedSeries?.seasons?.size ?: 0

    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val historyRevision = DesktopWatchHistoryManager.historyRevision.intValue

    val isExplicitlyRemoved = remember(seriesItem.id, seriesItem.title, seriesItem.releaseYear, userEmail, watchlistRevision) {
        DesktopWatchlistManager.isExplicitlyRemovedFromWatchlist(
            email = userEmail,
            title = seriesItem.title,
            driveId = seriesItem.id,
            year = seriesItem.releaseYear
        )
    }
    val cardWatchlistStatus = remember(seriesItem.id, seriesItem.title, seriesItem.releaseYear, userEmail, watchlistRevision) {
        if (userEmail.isBlank()) null
        else DesktopWatchlistManager.getStatusForMedia(userEmail, seriesItem.title, seriesItem.id, year = seriesItem.releaseYear)
    }
    val isCardHistoryWatched = remember(seriesItem.id, seriesItem.isSeries, userEmail, historyRevision) {
        !seriesItem.isSeries && userEmail.isNotBlank() && DesktopWatchHistoryManager.isEpisodeWatched(userEmail, seriesItem.id)
    }
    val showWatchedBadge = cardWatchlistStatus == WatchlistStatus.WATCHED ||
        (cardWatchlistStatus == null && !isExplicitlyRemoved && isCardHistoryWatched)

    val genreSummary = remember(seriesItem.genre) {
        seriesItem.genre.split("•", ",")
            .map { it.trim() }
            .filter {
                it.isNotBlank() &&
                !it.equals("Movie", ignoreCase = true) &&
                !it.equals("Series", ignoreCase = true) &&
                !it.equals("TV Series", ignoreCase = true)
            }
            .take(2)
            .joinToString(" • ")
    }

    val metadataLine = remember(seriesItem.releaseYear, genreSummary, isSeries) {
        val fallbackLabel = if (isSeries) "Series" else "Movie"
        listOfNotNull(
            seriesItem.releaseYear.takeIf { it.isNotBlank() },
            genreSummary.ifBlank { fallbackLabel }
        ).joinToString(" • ")
    }

    Column(
        modifier = modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    ) {
        // Borderless 2:3 Full-Bleed Poster Frame
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .graphicsLayer {
                    scaleX = cardScale
                    scaleY = cardScale
                    clip = true
                    shape = SeriesCardPosterShape
                }
                .background(ClotubeStudioTokens.ElevatedSurface)
        ) {
            if (posterBitmap != null) {
                Image(
                    bitmap = posterBitmap,
                    contentDescription = seriesItem.title,
                    contentScale = ContentScale.Crop,
                    filterQuality = if (isScrollInProgress) FilterQuality.Low else FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                TypographicFallbackPoster(
                    title = seriesItem.title,
                    year = seriesItem.releaseYear.takeIf { it.isNotBlank() },
                    isSeries = isSeries,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Hover Top-Edge Specular Sheen + Bottom-End Frosted Play Disc
            if (isHovered) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .align(Alignment.TopCenter)
                        .background(SeriesCardHoverSheenBrush)
                )

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(0xD9090C12))
                        .border(1.dp, Color(0x2EFFFFFF), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Season Count Pill (Top Right, borderless translucent)
            if (seasonCount > 0) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = Color(0xCC090D14),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                ) {
                    Text(
                        text = "$seasonCount ${if (seasonCount == 1) "Season" else "Seasons"}",
                        color = Color(0xFFCBD5E1),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        style = ClotubeStudioTokens.TabularNumericStyle,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            // Top-Left Watchlist Status Badge (borderless translucent pill)
            if (showWatchedBadge) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = Color(0xCC090D14),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Watched",
                            tint = Color(0xFF10B981),
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "Watched",
                            color = Color(0xFF6EE7B7),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else if (cardWatchlistStatus == WatchlistStatus.WATCH_LATER) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = Color(0xCC090D14),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bookmark,
                            contentDescription = "Watch Later",
                            tint = ClotubeStudioTokens.CinemaCobalt,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "Watch Later",
                            color = ClotubeStudioTokens.SoftIce,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else if (cardWatchlistStatus == WatchlistStatus.REWATCH) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = Color(0xCC090D14),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Replay,
                            contentDescription = "Rewatch",
                            tint = ClotubeStudioTokens.CinemaCobalt,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "Rewatch",
                            color = ClotubeStudioTokens.SoftIce,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(9.dp))

        Text(
            text = seriesItem.title,
            color = ClotubeStudioTokens.TextPrimary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = metadataLine,
            color = ClotubeStudioTokens.TextMuted,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = ClotubeStudioTokens.TabularNumericStyle
        )
    }
}

@Composable
private fun FigmaRecentsContent(
    userEmail: String,
    accessToken: String,
    movies: List<DesktopMediaItem> = emptyList(),
    series: List<DesktopMediaItem> = emptyList(),
    watchHistoryRevision: Int,
    onMovieClick: (DesktopMediaItem) -> Unit,
    onSeriesEpisodeClick: (DesktopMediaItem, String) -> Unit = { _, _ -> },
    onHistoryChanged: () -> Unit = {}
) {
    val coroutineScope = rememberCoroutineScope()
    var isClearing by remember { mutableStateOf(false) }

    val globalRevision = DesktopWatchHistoryManager.historyRevision.intValue
    val historyItems = remember(userEmail, movies, series, watchHistoryRevision, globalRevision) {
        DesktopWatchHistoryManager.getAllWatchHistory(userEmail, movies, series)
    }

    LaunchedEffect(userEmail) {
        if (userEmail.isNotBlank()) {
            DesktopWatchHistorySync.pullAndMerge(userEmail, accessToken)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 8.dp)
    ) {
        // ----------------------------------------------------
        // HEADER BLOCK
        // ----------------------------------------------------
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Column {
                Text(
                    text = "YOUR WATCH HISTORY",
                    color = Color(0xFF94A3B8),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.6.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Recents",
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.4).sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Jump back into what you've watched.",
                    color = Color(0xFF64748B),
                    fontSize = 12.sp
                )
            }

            if (historyItems.isNotEmpty()) {
                val clearInteraction = remember { MutableInteractionSource() }
                val isClearHovered by clearInteraction.collectIsHoveredAsState()

                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = clearInteraction,
                            indication = null,
                            enabled = !isClearing
                        ) {
                            isClearing = true
                            coroutineScope.launch {
                                DesktopWatchHistoryManager.clearAllHistory(userEmail)
                                onHistoryChanged()
                                isClearing = false
                            }
                        }
                        .pointerHoverIcon(if (!isClearing) PointerIcon.Hand else PointerIcon.Default),
                    shape = RoundedCornerShape(8.dp),
                    color = if (isClearHovered) Color(0x1AE11D48) else ClotubeStudioTokens.ElevatedSurface
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = "Clear watch history",
                            tint = if (isClearHovered) Color(0xFFFB7185) else Color(0xFF94A3B8),
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = if (isClearing) "Clearing..." else "Clear watch history",
                            color = if (isClearHovered) Color(0xFFFB7185) else Color(0xFFCBD5E1),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // ----------------------------------------------------
        // RECENT ITEMS LIST OR EMPTY STATE
        // ----------------------------------------------------
        if (historyItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ClotubeStudioTokens.ElevatedSurface),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.HistoryToggleOff,
                        contentDescription = null,
                        tint = Color(0xFF475569),
                        modifier = Modifier.size(42.dp)
                    )
                    Text(
                        text = "No watch history",
                        color = Color(0xFFCBD5E1),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Movies and series you watch will appear here.",
                        color = Color(0xFF64748B),
                        fontSize = 12.sp
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 64.dp)
            ) {
                items(historyItems, key = { it.mediaId }) { item ->
                    DesktopRecentHistoryCard(
                        item = item,
                        userEmail = userEmail,
                        accessToken = accessToken,
                        onClick = {
                            if (item.isSeries && !item.seriesId.isNullOrBlank()) {
                                val matched = series.find { it.id == item.seriesId }
                                if (matched != null) {
                                    onSeriesEpisodeClick(matched, item.mediaId)
                                } else {
                                    val dummyMedia = DesktopMediaItem(
                                        id = item.seriesId,
                                        title = item.title,
                                        genre = "Series",
                                        streamUrl = ""
                                    )
                                    onSeriesEpisodeClick(dummyMedia, item.mediaId)
                                }
                            } else {
                                val matched = movies.find { it.id == item.mediaId }
                                if (matched != null) {
                                    onMovieClick(matched)
                                } else {
                                    val dummyMovie = DesktopMediaItem(
                                        id = item.mediaId,
                                        title = item.title,
                                        genre = item.subtitle.ifBlank { "Movie" },
                                        streamUrl = ""
                                    )
                                    onMovieClick(dummyMovie)
                                }
                            }
                        },
                        onRemove = {
                            coroutineScope.launch {
                                DesktopWatchHistoryManager.removeHistoryItem(userEmail, item.mediaId)
                                DesktopWatchHistorySync.pushLocalHistory(userEmail, accessToken, force = true)
                                onHistoryChanged()
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopRecentHistoryCard(
    item: DesktopContinueWatchingItem,
    userEmail: String,
    accessToken: String,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isHovered by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(84.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> isHovered = true
                            PointerEventType.Exit -> isHovered = false
                        }
                    }
                }
            },
        shape = RoundedCornerShape(10.dp),
        color = if (isHovered) ClotubeStudioTokens.ElevatedHover else ClotubeStudioTokens.ElevatedSurface
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // ----------------------------------------------------
            // THUMBNAIL CONTAINER WITH HOVER PLAY DISC
            // ----------------------------------------------------
            Box(
                modifier = Modifier
                    .width(114.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF0A0D14))
            ) {
                val thumb = rememberCanonicalArtwork(
                    canonicalKey = DesktopCanonicalImageCache.heroKey(item.mediaId),
                    candidateUrl = item.thumbnailUrl,
                    accessToken = accessToken,
                    fallbackUrl = item.fallbackThumbnailUrl.ifBlank { null }
                )
                if (thumb != null) {
                    Image(
                        bitmap = thumb,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Vignette
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color(0x66000000))
                            )
                        )
                )

                // Frosted Play Disc on Hover
                if (isHovered) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.35f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(0xD90A0E17))
                                .border(1.dp, Color(0x33FFFFFF), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(16.dp))

            // ----------------------------------------------------
            // TITLE & SUBTITLE
            // ----------------------------------------------------
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.subtitle.ifBlank { if (item.isSeries) "Series Episode" else "Feature Film" },
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(20.dp))

            // ----------------------------------------------------
            // PROGRESS BAR & STATUS
            // ----------------------------------------------------
            Column(
                modifier = Modifier.width(200.dp),
                horizontalAlignment = Alignment.End
            ) {
                val percent = (item.progressFraction * 100).toInt()
                Text(
                    text = if (percent > 0) "$percent% watched" else "Not started",
                    color = if (percent > 0) Color(0xFFCBD5E1) else ClotubeStudioTokens.TextMuted,
                    fontSize = 11.sp,
                    fontWeight = if (percent > 0) FontWeight.Medium else FontWeight.Normal,
                    style = ClotubeStudioTokens.TabularNumericStyle
                )
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0x331E2838))
                ) {
                    if (percent > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(item.progressFraction.coerceIn(0.02f, 1f))
                                .background(ClotubeStudioTokens.CinemaCobalt)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(16.dp))

            // ----------------------------------------------------
            // REMOVE ITEM GHOST BUTTON
            // ----------------------------------------------------
            val removeInteraction = remember { MutableInteractionSource() }
            val isRemoveHovered by removeInteraction.collectIsHoveredAsState()

            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(if (isRemoveHovered) Color(0x1AE11D48) else Color.Transparent)
                    .clickable(
                        interactionSource = removeInteraction,
                        indication = null,
                        onClick = onRemove
                    )
                    .pointerHoverIcon(PointerIcon.Hand),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Remove from history",
                    tint = if (isRemoveHovered) Color(0xFFFB7185) else Color(0xFF64748B),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun HeroSlideCardContent(
    item: DesktopMediaItem,
    seriesList: List<DesktopMediaItem>,
    onMovieClick: (DesktopMediaItem) -> Unit,
    onSeriesClick: (DesktopMediaItem) -> Unit,
    modifier: Modifier = Modifier,
    userEmail: String = "",
    accessToken: String = ""
) {
    val isSeries = remember(item.id, seriesList) {
        seriesList.any { it.id == item.id }
    }
    val slideKey = remember(item.id, isSeries) {
        if (isSeries) DesktopCanonicalImageCache.seriesPosterKey(item.id)
        else DesktopCanonicalImageCache.moviePosterKey(item.id)
    }
    val backdrop = rememberCanonicalArtwork(
        canonicalKey = slideKey,
        candidateUrl = item.thumbnailUrl.orEmpty(),
        accessToken = accessToken,
        fallbackUrl = item.fallbackThumbnailUrl
    )

    Box(modifier = modifier) {
        HeroRightFadeBackdrop(
            bitmap = backdrop,
            contentDescription = item.title
        )

        // Metadata Details Column
        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth(0.54f)
                .padding(horizontal = 36.dp, vertical = 28.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(12.dp)
                        .background(Color(0xFF94A3B8)) // Studio Ice Slate
                )
                Text(
                    text = if (isSeries) "FEATURED SERIES IN YOUR DRIVE" else "FEATURED IN YOUR DRIVE",
                    color = Color(0xFF94A3B8), // Non-fluorescent muted slate
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.6.sp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = item.title.uppercase(),
                color = Color.White,
                fontSize = 38.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.3).sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (item.durationMs > 0L) {
                    Text(
                        text = formatDuration(item.durationMs),
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(text = "•", color = Color(0xFF475569), fontSize = 12.sp)
                }

                Text(
                    text = item.genre.ifBlank { if (isSeries) "Series" else "Movie" },
                    color = Color(0xFFCBD5E1), // Clean neutral silver
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Genre Badges
            val genreTokens = remember(item.genre) {
                item.genre.split("•", ",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() && !it.equals("Movie", ignoreCase = true) && !it.equals("TV Series", ignoreCase = true) && !it.equals("Series", ignoreCase = true) }
            }

            if (genreTokens.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    genreTokens.take(4).forEach { genreTag ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0x331E293B),
                            border = BorderStroke(1.dp, Color(0x33475569))
                        ) {
                            Text(
                                text = genreTag,
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(22.dp))
            } else {
                Spacer(modifier = Modifier.height(18.dp))
            }

            // Professional Action CTAs
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // High-Contrast Pure White Primary CTA
                Button(
                    onClick = {
                        if (isSeries) onSeriesClick(item)
                        else onMovieClick(item)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF090A0F)
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .height(40.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color(0xFF090A0F),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isSeries) "View series" else if (userEmail.isNotBlank() && DesktopWatchHistoryManager.hasSavedWatchProgress(userEmail, item.id)) "Resume watching" else "Play movie",
                        color = Color(0xFF090A0F),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Frosted Glass Secondary CTA
                Surface(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { }
                        .pointerHoverIcon(PointerIcon.Hand),
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0x1FFFFFFF),
                    border = BorderStroke(1.dp, Color(0x26FFFFFF))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "My list",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FigmaHeroSlideshowBanner(
    items: List<DesktopMediaItem>,
    seriesList: List<DesktopMediaItem>,
    onMovieClick: (DesktopMediaItem) -> Unit,
    onSeriesClick: (DesktopMediaItem) -> Unit,
    modifier: Modifier = Modifier,
    userEmail: String = "",
    accessToken: String = ""
) {
    if (items.isEmpty()) return

    val shuffledItems = remember(items) { items.shuffled() }
    var currentIndex by remember(shuffledItems) { mutableIntStateOf(0) }
    var outgoingIndex by remember(shuffledItems) { mutableIntStateOf(-1) }
    var isMovingForward by remember { mutableStateOf(true) }

    var timerProgressFraction by remember { mutableFloatStateOf(0f) }
    var slideTransitionFraction by remember { mutableFloatStateOf(1f) }
    val isTransitioning = slideTransitionFraction < 1f

    var manualTriggerKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(currentIndex, shuffledItems, manualTriggerKey) {
        if (shuffledItems.size <= 1) return@LaunchedEffect

        // 1. PHASE A: SLIDE TRANSITION (Paced at adaptive frame rate, eco-mode suspended)
        if (outgoingIndex != -1) {
            val slideDurationMs = 500L
            var slideElapsedMs = 0L

            while (slideElapsedMs < slideDurationMs) {
                // Check Background Eco Mode suspension
                if (AppLifecycleManager.isEcoSuspended) {
                    kotlinx.coroutines.delay(250L)
                    continue
                }

                val step = DesktopFramePacer.targetFrameDelayMs
                kotlinx.coroutines.delay(step)
                slideElapsedMs += step
                val rawFrac = (slideElapsedMs.toFloat() / slideDurationMs.toFloat()).coerceIn(0f, 1f)
                slideTransitionFraction = androidx.compose.animation.core.FastOutSlowInEasing.transform(rawFrac)
            }
            slideTransitionFraction = 1f
            outgoingIndex = -1
        } else {
            slideTransitionFraction = 1f
        }

        // 2. PHASE B: COUNTDOWN TIMER (5000ms display phase)
        timerProgressFraction = 0f
        val countdownDurationMs = 5000L
        var activeCountdownElapsedMs = 0L

        while (activeCountdownElapsedMs < countdownDurationMs) {
            // Check Background Eco Mode suspension
            if (AppLifecycleManager.isEcoSuspended) {
                kotlinx.coroutines.delay(250L)
                continue
            }

            val step = DesktopFramePacer.targetFrameDelayMs
            kotlinx.coroutines.delay(step)
            activeCountdownElapsedMs += step
            timerProgressFraction = (activeCountdownElapsedMs.toFloat() / countdownDurationMs.toFloat()).coerceIn(0f, 1f)
        }

        isMovingForward = true
        outgoingIndex = currentIndex
        currentIndex = (currentIndex + 1) % shuffledItems.size
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(380.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF0B0F17))
    ) {
        val currentItem = shuffledItems[currentIndex.coerceIn(0, shuffledItems.lastIndex)]
        val outgoingItem = if (outgoingIndex in shuffledItems.indices) shuffledItems[outgoingIndex] else null

        Box(modifier = Modifier.fillMaxSize()) {
            if (isTransitioning && outgoingItem != null) {
                HeroSlideCardContent(
                    item = outgoingItem,
                    seriesList = seriesList,
                    onMovieClick = onMovieClick,
                    onSeriesClick = onSeriesClick,
                    userEmail = userEmail,
                    accessToken = accessToken,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = (if (isMovingForward) -slideTransitionFraction else slideTransitionFraction) * size.width
                            alpha = (1f - slideTransitionFraction).coerceIn(0f, 1f)
                        }
                )
            }

            HeroSlideCardContent(
                item = currentItem,
                seriesList = seriesList,
                onMovieClick = onMovieClick,
                onSeriesClick = onSeriesClick,
                userEmail = userEmail,
                accessToken = accessToken,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (isTransitioning) {
                            translationX = (if (isMovingForward) (1f - slideTransitionFraction) else -(1f - slideTransitionFraction)) * size.width
                            alpha = slideTransitionFraction.coerceIn(0f, 1f)
                        } else {
                            translationX = 0f
                            alpha = 1f
                        }
                    }
            )
        }

        // Progress Bar
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(3.dp)
                .background(Color(0x26FFFFFF))
                .drawWithContent {
                    drawContent()
                    val progress = timerProgressFraction
                    if (progress > 0f) {
                        drawRect(
                            brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                                colors = listOf(Color(0x80FFFFFF), Color.White)
                            ),
                            size = androidx.compose.ui.geometry.Size(
                                width = size.width * progress.coerceIn(0f, 1f),
                                height = size.height
                            )
                        )
                    }
                }
        )

        // Chevron Controls & Indicator Dots
        if (shuffledItems.size > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 24.dp, bottom = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = {
                        if (!isTransitioning) {
                            isMovingForward = false
                            outgoingIndex = currentIndex
                            currentIndex = if (currentIndex > 0) currentIndex - 1 else shuffledItems.lastIndex
                            manualTriggerKey++
                        }
                    },
                    modifier = Modifier.size(32.dp).clip(CircleShape).background(Color(0x800C111A))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronLeft,
                        contentDescription = "Previous",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Slide Dots: Clean White Active Pill instead of neon cyan
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    shuffledItems.take(8).forEachIndexed { index, _ ->
                        val isSelected = index == (currentIndex % 8)
                        Box(
                            modifier = Modifier
                                .width(if (isSelected) 18.dp else 6.dp)
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (isSelected) Color.White else Color(0x40FFFFFF))
                                .clickable {
                                    if (!isTransitioning && currentIndex != index) {
                                        isMovingForward = index > currentIndex
                                        outgoingIndex = currentIndex
                                        currentIndex = index
                                        manualTriggerKey++
                                    }
                                }
                        )
                    }
                }

                IconButton(
                    onClick = {
                        if (!isTransitioning) {
                            isMovingForward = true
                            outgoingIndex = currentIndex
                            currentIndex = (currentIndex + 1) % shuffledItems.size
                            manualTriggerKey++
                        }
                    },
                    modifier = Modifier.size(32.dp).clip(CircleShape).background(Color(0x800C111A))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "Next",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeHeroSlotBanner(
    heroState: HeroSlotState,
    accessToken: String = "",
    onResumeContinueWatching: (ContinueWatchingDisplayData) -> Unit,
    onFeaturedClick: (DesktopMediaItem) -> Unit
) {
    when (heroState) {
        is HeroSlotState.Resolving -> {
            // Layer 2 invariant: render calm Obsidian skeleton placeholder while resolving; never flash wrong movie or spinner.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(370.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(Color(0xFF10131B), Color(0xFF181C26), Color(0xFF10131B))
                        )
                    )
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(horizontal = 36.dp, vertical = 28.dp)
                        .widthIn(max = 460.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(120.dp)
                            .height(12.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF1E2636))
                    )
                    Box(
                        modifier = Modifier
                            .width(340.dp)
                            .height(42.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF182030))
                    )
                    Box(
                        modifier = Modifier
                            .width(220.dp)
                            .height(16.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF161D2C))
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            modifier = Modifier
                                .width(116.dp)
                                .height(40.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF1F283A))
                        )
                    }
                }
            }
        }

        is HeroSlotState.ContinueWatching -> {
            ContinueWatchingHeroBanner(
                item = heroState.item,
                accessToken = accessToken,
                onResumeClick = { onResumeContinueWatching(heroState.item) }
            )
        }

        is HeroSlotState.FeaturedFallback -> {
            FigmaHeroBanner(
                item = heroState.movie,
                overline = "FEATURED",
                primaryButtonText = "Watch now",
                accessToken = accessToken,
                onPrimaryClick = { onFeaturedClick(heroState.movie) }
            )
        }
    }
}

@Composable
private fun HeroRightFadeBackdrop(
    bitmap: ImageBitmap?,
    contentDescription: String,
    baseColor: Color = Color(0xFF0B0F17),
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseColor)
    ) {
        if (bitmap != null) {
            val isPortraitPoster = bitmap.height > bitmap.width
            // Anchor portrait headshots to the upper third (-0.58f) so foreheads/eyes never clip;
            // keep landscape thumbnails slightly upper-biased (-0.22f) to preserve full framing.
            val smartAlignment = remember(isPortraitPoster) {
                if (isPortraitPoster) {
                    BiasAlignment(horizontalBias = 0.0f, verticalBias = -0.58f)
                } else {
                    BiasAlignment(horizontalBias = 0.0f, verticalBias = -0.22f)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.62f)
                    .align(Alignment.CenterEnd)
            ) {
                Image(
                    bitmap = bitmap,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    alignment = smartAlignment,
                    filterQuality = FilterQuality.High,
                    modifier = Modifier.fillMaxSize()
                )

                // Multi-stop horizontal feathering from solid left background into transparent right stage
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0.00f to baseColor,
                                0.14f to baseColor.copy(alpha = 0.94f),
                                0.30f to baseColor.copy(alpha = 0.62f),
                                0.48f to baseColor.copy(alpha = 0.18f),
                                0.65f to Color.Transparent,
                                1.00f to Color.Transparent
                            )
                        )
                )

                // Subtle bottom edge vignette so slide indicators/badges remain legible without dimming faces
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.00f to Color.Transparent,
                                0.72f to Color.Transparent,
                                1.00f to baseColor.copy(alpha = 0.75f)
                            )
                        )
                )
            }
        }
    }
}

@Composable
private fun ContinueWatchingHeroBanner(
    item: ContinueWatchingDisplayData,
    accessToken: String = "",
    onResumeClick: () -> Unit
) {
    val heroBitmap = rememberCanonicalArtwork(
        canonicalKey = DesktopCanonicalImageCache.heroKey(item.mediaId),
        candidateUrl = item.canonicalArtworkUrl,
        accessToken = accessToken
    )

    val heroTitle = remember(item) {
        if (item.isSeries && !item.seriesTitle.isNullOrBlank()) {
            item.seriesTitle
        } else {
            item.displayTitle.ifBlank { item.seriesTitle ?: item.episodeTitle ?: "Continue Watching" }
        }
    }

    val episodeSubtitle = remember(item) {
        buildString {
            if (item.isSeries && item.seasonNumber != null && item.episodeNumber != null) {
                append("S%02dE%02d".format(item.seasonNumber, item.episodeNumber))
                val epName = item.episodeTitle?.takeIf { it.isNotBlank() }
                if (epName != null && !epName.equals(heroTitle, ignoreCase = true)) {
                    append(" • ")
                    append(epName)
                }
            }
        }
    }

    val remainingLabel = remember(item.currentPositionMs, item.durationMs) {
        val remainingMs = (item.durationMs - item.currentPositionMs).coerceAtLeast(0L)
        if (item.durationMs > 0L && remainingMs > 0L) {
            DesktopWatchHistoryManager.formatRemainingTime(remainingMs)
        } else {
            ""
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(370.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF0B0F17))
    ) {
        HeroRightFadeBackdrop(
            bitmap = heroBitmap,
            contentDescription = heroTitle
        )

        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth(0.54f)
                .padding(horizontal = 36.dp, vertical = 28.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(12.dp)
                        .background(Color(0xFF3877EE))
                )
                Text(
                    text = item.displayHeader.ifBlank { "CONTINUE WATCHING" },
                    color = Color(0xFF94A3B8),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.6.sp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = heroTitle.uppercase(),
                color = Color.White,
                fontSize = 42.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (episodeSubtitle.isNotBlank()) {
                    Text(
                        text = episodeSubtitle,
                        color = Color(0xFFCBD5E1),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (episodeSubtitle.isNotBlank() && remainingLabel.isNotBlank()) {
                    Text(text = "•", color = Color(0xFF64748B), fontSize = 13.sp)
                }
                if (remainingLabel.isNotBlank()) {
                    Text(
                        text = remainingLabel,
                        color = Color(0xFFCBD5E1),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            val clampedProgress = item.progressFraction.coerceIn(0.02f, 1f)
            Box(
                modifier = Modifier
                    .width(260.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0x33FFFFFF))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(clampedProgress)
                        .fillMaxHeight()
                        .background(Color(0xFF3877EE))
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onResumeClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF090A0F)
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .height(40.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color(0xFF090A0F),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Resume",
                        color = Color(0xFF090A0F),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun FigmaHeroBanner(
    item: DesktopMediaItem,
    overline: String,
    primaryButtonText: String,
    accessToken: String = "",
    onPrimaryClick: () -> Unit
) {
    val heroKey = remember(item.id, item.isSeries) {
        if (item.isSeries) DesktopCanonicalImageCache.seriesPosterKey(item.id)
        else DesktopCanonicalImageCache.moviePosterKey(item.id)
    }
    val heroBitmap = rememberCanonicalArtwork(
        canonicalKey = heroKey,
        candidateUrl = item.thumbnailUrl.orEmpty(),
        accessToken = accessToken,
        fallbackUrl = item.fallbackThumbnailUrl
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(370.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF0B0F17))
    ) {
        HeroRightFadeBackdrop(
            bitmap = heroBitmap,
            contentDescription = item.title
        )

        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth(0.54f)
                .padding(horizontal = 36.dp, vertical = 28.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(12.dp)
                        .background(Color(0xFF94A3B8))
                )
                Text(
                    text = overline,
                    color = Color(0xFF94A3B8),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.6.sp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = item.title.uppercase(),
                color = Color.White,
                fontSize = 42.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (item.durationMs > 0L) {
                    Text(
                        text = formatDuration(item.durationMs),
                        color = Color(0xFFCBD5E1),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(text = "•", color = Color(0xFF64748B), fontSize = 13.sp)
                }

                Text(
                    text = item.genre.ifBlank { "Action • Drama" },
                    color = Color(0xFFCBD5E1),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            val genreTokens = remember(item.genre) {
                item.genre.split("•", ",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() && !it.equals("Movie", ignoreCase = true) }
            }

            if (genreTokens.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    genreTokens.forEach { genreTag ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0x331E293B),
                            border = BorderStroke(1.dp, Color(0x33475569))
                        ) {
                            Text(
                                text = genreTag,
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
            } else {
                Spacer(modifier = Modifier.height(16.dp))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onPrimaryClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF090A0F)
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .height(40.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color(0xFF090A0F),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = primaryButtonText,
                        color = Color(0xFF090A0F),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun FigmaCarouselSection(
    @Suppress("UNUSED_PARAMETER") overline: String = "",
    title: String,
    actionLabel: String,
    items: List<DesktopMediaItem>,
    accessToken: String = "",
    userEmail: String = "",
    @Suppress("UNUSED_PARAMETER") cardWidth: androidx.compose.ui.unit.Dp = 180.dp,
    @Suppress("UNUSED_PARAMETER") cardHeight: androidx.compose.ui.unit.Dp = 270.dp,
    trailingHeaderContent: (@Composable () -> Unit)? = null,
    onActionClick: () -> Unit,
    onItemClick: (DesktopMediaItem) -> Unit,
    isSeriesSection: Boolean = false
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                trailingHeaderContent?.invoke()

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onActionClick() }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = actionLabel,
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = actionLabel,
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Responsive Auto-Fit Single-Row Shelf (No Horizontal Scroll)
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val spacing = 16.dp
            val columns = calculatePortraitColumns(
                availableWidth = maxWidth,
                minCardWidth = 185.dp,
                spacing = spacing
            )
            val visibleShelfItems = remember(items, columns) { items.take(columns) }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing)
            ) {
                for (i in 0 until columns) {
                    val item = visibleShelfItems.getOrNull(i)
                    if (item != null) {
                        FluidEntranceContainer(
                            index = i,
                            modifier = Modifier.weight(1f)
                        ) {
                            MediaCardContextMenuBox(
                                item = item,
                                userEmail = userEmail,
                                accessToken = accessToken
                            ) {
                                DesktopFigmaMediaCard(
                                    item = item,
                                    accessToken = accessToken,
                                    userEmail = userEmail,
                                    onClick = { onItemClick(item) },
                                    modifier = Modifier.fillMaxWidth(),
                                    isSeries = isSeriesSection || item.isSeries
                                )
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalMinutes = (durationMs / 60000L).coerceAtLeast(1L)
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return if (hours > 0L) "${hours}h %02dm".format(minutes) else "${minutes}m"
}
