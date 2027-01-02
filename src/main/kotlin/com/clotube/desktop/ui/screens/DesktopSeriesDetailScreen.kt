package com.clotube.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import com.clotube.desktop.auth.DesktopAuthManager
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BookmarkRemove
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.clotube.desktop.ui.components.PacedLoadingSpinner
import com.clotube.desktop.ui.components.WatchPartyChatDrawer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.zIndex
import com.clotube.desktop.chat.WatchPartyChatManager
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.data.DesktopDriveScanner
import com.clotube.desktop.data.DesktopSeriesCache
import com.clotube.desktop.network.DesktopNetworkMonitor
import com.clotube.desktop.data.DesktopSeriesSettingsManager
import com.clotube.desktop.data.DesktopWatchHistoryManager
import com.clotube.desktop.data.DesktopWatchHistorySync
import com.clotube.desktop.data.DesktopSeriesEpisode
import com.clotube.desktop.data.DesktopWatchlistManager
import com.clotube.desktop.data.DesktopWatchlistSync
import com.clotube.desktop.data.WatchlistMediaType
import com.clotube.desktop.data.WatchlistStatus
import com.clotube.desktop.image.ArtworkProvenance
import com.clotube.desktop.image.DesktopCanonicalImageCache
import com.clotube.desktop.image.rememberCanonicalArtwork
import com.clotube.desktop.media.VideoPlayer
import com.clotube.desktop.media.VideoPlayerFactory
import com.clotube.desktop.media.LanShareServer
import com.clotube.desktop.media.LocalStreamServer
import com.clotube.desktop.media.SharedFanOutBuffer
import com.clotube.desktop.media.WatchPartyHostManager
import com.clotube.desktop.media.WatchPartyMediaMetadata
import com.clotube.desktop.media.WatchPartySyncController
import com.clotube.desktop.model.DesktopEpisode
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.model.DesktopSeason
import com.clotube.desktop.model.DesktopSeries
import com.clotube.desktop.ui.state.HeroSlotStateMachine
import com.clotube.desktop.ui.components.PacedEqualizerBars
import com.clotube.desktop.ui.components.PacedLoadingSpinner
import com.clotube.desktop.ui.components.LiveVideoAmbientProducer
import com.clotube.desktop.ui.components.SeriesPipMetadata
import com.clotube.desktop.ui.components.SubtitleCanvasOverlay
import com.clotube.desktop.ui.components.SubtitleScaleOsdBadge
import com.clotube.desktop.ui.components.WatchPartyViewerNotificationOverlay
import com.clotube.desktop.ui.components.rememberWatchPartyViewerNotificationState
import com.clotube.desktop.ui.components.onCtrlScrollSubtitleScale
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LiquidGlassMorphContainer
import com.clotube.desktop.ui.motion.LocalAmbientGlassConfig
import com.clotube.desktop.ui.motion.scrollTransitionItem
import com.clotube.desktop.ui.motion.symbolBounce
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.util.concurrent.atomic.AtomicBoolean

private class SeriesReuseRef(
    var player: VideoPlayer?,
    var episodeId: String?
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DesktopSeriesDetailScreen(
    seriesItem: DesktopMediaItem,
    accessToken: String,
    userEmail: String = "",
    initialEpisodeId: String? = null,
    initialSeekMs: Long = 0L,
    isFullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    fromContinueWatching: Boolean = false,
    initialDurationMs: Long = 0L,
    reusedPlayer: VideoPlayer? = null,
    reusedEpisodeId: String? = null,
    reusedSeasonNumber: Int? = null,
    onEnterPip: ((SeriesPipMetadata, VideoPlayer) -> Unit)? = null,
    onActivePlayerChanged: ((SeriesPipMetadata, VideoPlayer?) -> Unit)? = null,
    isPlayerOwnedByPip: (VideoPlayer) -> Boolean = { false },
    isGuestWatchParty: Boolean = false,
    guestStreamUrl: String = "",
    guestSyncUrl: String = "",
    guestSessionToken: String = ""
) {
    val coroutineScope = rememberCoroutineScope()
    val latestOnEnterPip by rememberUpdatedState(onEnterPip)
    val latestOnActivePlayerChanged by rememberUpdatedState(onActivePlayerChanged)
    val latestIsPlayerOwnedByPip by rememberUpdatedState(isPlayerOwnedByPip)
    val reuseRef = remember(seriesItem.id) { SeriesReuseRef(reusedPlayer, reusedEpisodeId) }
    val isScreenExiting = remember { AtomicBoolean(false) }
    var handedOffToPip by remember(seriesItem.id) { mutableStateOf(false) }
    val isGuestMode = isGuestWatchParty && guestStreamUrl.isNotBlank()

    // 1. Frame-1 Cache Read Scoped to User Profile (bypassed in Guest Watch Party mode)
    val cachedSeries = remember(seriesItem.id, userEmail, isGuestMode) {
        if (isGuestMode) {
            val epId = initialEpisodeId?.takeIf { it.isNotBlank() } ?: seriesItem.id
            val ep = DesktopEpisode(
                id = epId,
                seriesId = seriesItem.id,
                seriesTitle = seriesItem.title,
                seasonNumber = reusedSeasonNumber ?: 1,
                episodeNumber = 1,
                title = seriesItem.title,
                durationMs = initialDurationMs.coerceAtLeast(0L)
            )
            DesktopSeries(
                id = seriesItem.id,
                title = seriesItem.title,
                posterUrl = seriesItem.thumbnailUrl.orEmpty(),
                seasons = listOf(DesktopSeason(ep.seasonNumber, "Season ${ep.seasonNumber}", listOf(ep)))
            )
        } else {
            DesktopSeriesCache.get(userEmail, seriesItem.id)
        }
    }
    var seriesDetails by remember(seriesItem.id, userEmail, isGuestMode) { mutableStateOf<DesktopSeries?>(cachedSeries) }
    var isLoading by remember(seriesItem.id, userEmail, isGuestMode) { mutableStateOf(cachedSeries == null) }

    val effectiveExplicitEpisodeId = reuseRef.episodeId?.takeIf { it.isNotBlank() } ?: initialEpisodeId
    val initialResolution = remember(seriesItem.id, userEmail, effectiveExplicitEpisodeId, isGuestMode) {
        if (isGuestMode) {
            SeriesEntryResolution(
                targetEpisode = cachedSeries?.seasons?.firstOrNull()?.episodes?.firstOrNull(),
                showPlayNextPrompt = false,
                lastCompletedEpisode = null,
                isSeriesFullyWatched = false
            )
        } else {
            resolveSeriesEntryTarget(cachedSeries, userEmail, seriesItem.id, effectiveExplicitEpisodeId)
        }
    }
    val initialTargetEpisode = initialResolution.targetEpisode
    val initialTargetSeasonNumber = remember(seriesItem.id, userEmail, initialTargetEpisode, reusedSeasonNumber) {
        if (initialTargetEpisode != null && initialTargetEpisode.id == reuseRef.episodeId && reusedSeasonNumber != null) {
            reusedSeasonNumber
        } else {
            initialTargetEpisode?.seasonNumber
                ?: cachedSeries?.seasons?.firstOrNull()?.seasonNumber
                ?: 1
        }
    }

    var activeEpisode by remember(seriesItem.id, userEmail) {
        mutableStateOf<DesktopEpisode?>(initialTargetEpisode)
    }
    var pendingNextEpisodePrompt by remember(seriesItem.id, userEmail) {
        mutableStateOf(initialResolution.showPlayNextPrompt)
    }
    var isPlaybackDeferred by remember(seriesItem.id, userEmail) {
        mutableStateOf(false)
    }
    var completedPromptEpisode by remember(seriesItem.id, userEmail) {
        mutableStateOf(initialResolution.lastCompletedEpisode)
    }
    var isSeriesCompletedPrompt by remember(seriesItem.id, userEmail) {
        mutableStateOf(initialResolution.isSeriesFullyWatched)
    }
    val browsingSeasonState = remember(seriesItem.id, userEmail) {
        mutableIntStateOf(initialTargetSeasonNumber)
    }
    var browsingSeasonNumber by browsingSeasonState
    var selectedSeasonNumber by browsingSeasonState

    var seasonDropdownExpanded by remember { mutableStateOf(false) }

    var isRescanning by remember(seriesItem.id) { mutableStateOf(false) }
    var rescanStatusText by remember(seriesItem.id) { mutableStateOf<String?>(null) }
    var rescanStatusIsError by remember(seriesItem.id) { mutableStateOf(false) }
    val latestSeriesId by rememberUpdatedState(seriesItem.id)

    LaunchedEffect(rescanStatusText, isRescanning) {
        val snapshot = rescanStatusText ?: return@LaunchedEffect
        if (isRescanning) return@LaunchedEffect
        delay(3000L)
        if (rescanStatusText == snapshot && !isRescanning) {
            rescanStatusText = null
        }
    }

    fun triggerSeriesRescan() {
        if (isRescanning || isGuestMode) return
        if (!DesktopNetworkMonitor.isOnline.value) {
            rescanStatusIsError = true
            rescanStatusText = "Offline — showing cached episodes"
            return
        }
        isRescanning = true
        rescanStatusIsError = false
        rescanStatusText = "Rescanning Drive..."
        val targetSeriesId = seriesItem.id
        val targetSeriesTitle = seriesItem.title
        val previousEpisodes = seriesDetails?.seasons?.flatMap { it.episodes }.orEmpty()

        coroutineScope.launch {
            val fresh = withContext(Dispatchers.IO) {
                try {
                    val freshToken = DesktopAuthManager.getCredential(userEmail.ifBlank { null })?.accessToken?.takeIf { it.isNotBlank() }
                        ?: DesktopAuthManager.getCredential()?.accessToken?.takeIf { it.isNotBlank() }
                        ?: accessToken
                    val scanner = DesktopDriveScanner(freshToken)
                    scanner.loadSeriesDetails(targetSeriesId, targetSeriesTitle, forceRefresh = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    System.err.println("[DesktopSeriesDetailScreen] Manual rescan failed for $targetSeriesTitle: ${e.message}")
                    null
                }
            }

            if (latestSeriesId != targetSeriesId) return@launch

            if (fresh != null && fresh.seasons.any { it.episodes.isNotEmpty() }) {
                DesktopSeriesCache.save(userEmail, fresh)
                registerSeriesOfficialArtwork(fresh)

                val prevIds = previousEpisodes.map { it.id }.toSet()
                val freshEpisodes = fresh.seasons.flatMap { it.episodes }
                val addedCount = freshEpisodes.count { it.id !in prevIds }
                val removedCount = prevIds.count { id -> freshEpisodes.none { it.id == id } }

                seriesDetails = fresh
                val currentActiveId = activeEpisode?.id
                if (currentActiveId == null || freshEpisodes.none { it.id == currentActiveId }) {
                    activeEpisode = freshEpisodes.firstOrNull()
                }
                if (fresh.seasons.none { it.seasonNumber == selectedSeasonNumber }) {
                    selectedSeasonNumber = fresh.seasons.firstOrNull()?.seasonNumber ?: 1
                }

                rescanStatusIsError = false
                rescanStatusText = when {
                    addedCount > 0 && removedCount > 0 -> "Updated • +$addedCount / -$removedCount"
                    addedCount > 0 -> "Updated • +$addedCount added"
                    removedCount > 0 -> "Updated • -$removedCount removed"
                    else -> "Up to date • ${freshEpisodes.size} episodes"
                }
            } else {
                rescanStatusIsError = true
                rescanStatusText = "Rescan failed — try again"
            }
            isRescanning = false
        }
    }

    val historyRev = DesktopWatchHistoryManager.historyRevision.intValue
    var watchedEpisodeIds by remember(userEmail, historyRev, isGuestMode) {
        mutableStateOf(if (isGuestMode) emptySet() else DesktopWatchHistoryManager.getWatchedEpisodeIds(userEmail))
    }

    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val currentSeriesStatus = remember(seriesItem.id, seriesItem.title, userEmail, watchlistRevision, isGuestMode) {
        if (isGuestMode) null else DesktopWatchlistManager.getStatusForMedia(userEmail, seriesItem.title, seriesItem.id)
    }

    val initialEp = activeEpisode
    val initialMatchesReuse = !isGuestMode && initialEp != null &&
        initialEp.id == reuseRef.episodeId &&
        reuseRef.player != null &&
        (reuseRef.player!!.boundMediaId.isEmpty() || reuseRef.player!!.boundMediaId == initialEp.id)
    var player by remember {
        mutableStateOf<VideoPlayer?>(if (initialMatchesReuse) reuseRef.player else null)
    }

    // 2. Off-Thread Drive Scanning (skipped completely in Guest Watch Party mode)
    LaunchedEffect(seriesItem.id, userEmail, isGuestMode) {
        if (isGuestMode) {
            isLoading = false
            return@LaunchedEffect
        }
        yield()
        seriesDetails?.let { registerSeriesOfficialArtwork(it) }
        if (seriesDetails == null) {
            isLoading = true
            val loaded = withContext(Dispatchers.IO) {
                try {
                    val scanner = DesktopDriveScanner(accessToken)
                    val result = scanner.loadSeriesDetails(seriesItem.id, seriesItem.title)
                    if (result.seasons.any { it.episodes.isNotEmpty() }) {
                        DesktopSeriesCache.save(userEmail, result)
                        registerSeriesOfficialArtwork(result)
                    }
                    result
                } catch (e: Exception) {
                    System.err.println("[DesktopSeriesDetailScreen] Failed to scan series: ${e.message}")
                    null
                }
            }

            if (loaded != null) {
                withContext(Dispatchers.Main) {
                    seriesDetails = loaded

                    val loadedResolution = resolveSeriesEntryTarget(
                        series = loaded,
                        userEmail = userEmail,
                        seriesId = seriesItem.id,
                        explicitEpisodeId = effectiveExplicitEpisodeId
                    )
                    val resolvedEp = loadedResolution.targetEpisode
                    if (resolvedEp != null) {
                        browsingSeasonNumber = if (resolvedEp.id == reuseRef.episodeId && reusedSeasonNumber != null) {
                            reusedSeasonNumber
                        } else {
                            resolvedEp.seasonNumber
                        }
                        activeEpisode = resolvedEp
                    } else {
                        val initialSeason = loaded.seasons.firstOrNull()
                        if (initialSeason != null) {
                            browsingSeasonNumber = initialSeason.seasonNumber
                            activeEpisode = initialSeason.episodes.firstOrNull()
                        }
                    }
                    pendingNextEpisodePrompt = loadedResolution.showPlayNextPrompt
                    completedPromptEpisode = loadedResolution.lastCompletedEpisode
                    isSeriesCompletedPrompt = loadedResolution.isSeriesFullyWatched
                    isPlaybackDeferred = false
                }
            }
            isLoading = false
        } else {
            if (initialEpisodeId == null &&
                reuseRef.episodeId.isNullOrBlank() &&
                player == null &&
                !pendingNextEpisodePrompt &&
                DesktopWatchHistoryManager.getWatchedEpisodeIds(userEmail).isEmpty() &&
                accessToken.isNotBlank() &&
                DesktopWatchHistorySync.isInternetAvailable()
            ) {
                withContext(Dispatchers.IO) {
                    withTimeoutOrNull(3000L) {
                        DesktopWatchHistorySync.pullAndMerge(userEmail, accessToken)
                    }
                }
                withContext(Dispatchers.Main) {
                    val currentSeries = seriesDetails
                    if (currentSeries != null && player == null) {
                        val refreshed = resolveSeriesEntryTarget(
                            series = currentSeries,
                            userEmail = userEmail,
                            seriesId = seriesItem.id,
                            explicitEpisodeId = initialEpisodeId
                        )
                        refreshed.targetEpisode?.let { targetEp ->
                            activeEpisode = targetEp
                            browsingSeasonNumber = targetEp.seasonNumber
                        }
                        pendingNextEpisodePrompt = refreshed.showPlayNextPrompt
                        completedPromptEpisode = refreshed.lastCompletedEpisode
                        isSeriesCompletedPrompt = refreshed.isSeriesFullyWatched
                        isPlaybackDeferred = false
                    }
                }
            }
            // Background quiet revalidation: Only update state if Drive data actually changed
            if (DesktopNetworkMonitor.isOnline.value) {
                val targetSeriesId = seriesItem.id
                withContext(Dispatchers.IO) {
                    try {
                        val freshToken = DesktopAuthManager.getCredential(userEmail.ifBlank { null })?.accessToken?.takeIf { it.isNotBlank() }
                            ?: DesktopAuthManager.getCredential()?.accessToken?.takeIf { it.isNotBlank() }
                            ?: accessToken
                        val scanner = DesktopDriveScanner(freshToken)
                        val fresh = scanner.loadSeriesDetails(targetSeriesId, seriesItem.title, forceRefresh = true)
                        if (fresh.seasons.any { it.episodes.isNotEmpty() }) {
                            val currentSeries = seriesDetails
                            val currentEpisodes = currentSeries?.seasons?.flatMap { it.episodes }.orEmpty()
                            val freshEpisodes = fresh.seasons.flatMap { it.episodes }
                            val currentIds = currentEpisodes.map { it.id }
                            val freshIds = freshEpisodes.map { it.id }
                            val hasChanges = currentEpisodes.size != freshEpisodes.size ||
                                currentIds != freshIds ||
                                currentEpisodes != freshEpisodes ||
                                currentSeries?.synopsis != fresh.synopsis ||
                                currentSeries?.posterUrl != fresh.posterUrl

                            // Only persist and assign on Main thread if there is an actual difference
                            if (hasChanges) {
                                DesktopSeriesCache.save(userEmail, fresh)
                                registerSeriesOfficialArtwork(fresh)
                                withContext(Dispatchers.Main) {
                                    if (latestSeriesId == targetSeriesId) {
                                        seriesDetails = fresh
                                        val currentActiveId = activeEpisode?.id
                                        if (currentActiveId == null || freshEpisodes.none { it.id == currentActiveId }) {
                                            activeEpisode = freshEpisodes.firstOrNull()
                                        }
                                        if (fresh.seasons.none { it.seasonNumber == selectedSeasonNumber }) {
                                            selectedSeasonNumber = fresh.seasons.firstOrNull()?.seasonNumber ?: 1
                                        }
                                    }
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        System.err.println("[DesktopSeriesDetailScreen] Background refresh error: ${e.message}")
                    }
                }
            }
        }
    }

    // 3. IMMEDIATE LOADING SPINNER (Renders on Frame 1 while IO thread scans Drive)
    if (isLoading || seriesDetails == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(ClotubeStudioTokens.VoidCanvas),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                PacedLoadingSpinner(
                    color = ClotubeStudioTokens.CinemaCobalt,
                    strokeWidth = 3.5.dp,
                    size = 46.dp
                )
                Text(
                    text = "Indexing series information from google drive takes time for the first time",
                    color = ClotubeStudioTokens.TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
        return
    }

    val series = seriesDetails!!

    val currentSeason = series.seasons.find { it.seasonNumber == selectedSeasonNumber }
        ?: series.seasons.firstOrNull() ?: DesktopSeason(1, "Season 1", emptyList())
    val displayedEpisodes = currentSeason.episodes
    val seasonEpisodes = displayedEpisodes

    val activeEpisodeIndex = displayedEpisodes.indexOfFirst { it.id == activeEpisode?.id }.coerceAtLeast(0)
    val currentEpisode = activeEpisode ?: displayedEpisodes.firstOrNull() ?: DesktopEpisode(
        id = "",
        seriesId = series.id,
        seriesTitle = series.title,
        seasonNumber = 1,
        episodeNumber = 1,
        title = ""
    )

    // Remember scroll state for the episode playlist LazyColumn
    val episodeListState = rememberLazyListState()
    val hasAutoScrolledToActive = remember(seriesItem.id, selectedSeasonNumber) { mutableStateOf(false) }

    // Auto-scroll to active episode once on load, never fighting manual user scrolling
    LaunchedEffect(activeEpisode?.id, selectedSeasonNumber, seasonEpisodes.size) {
        if (!hasAutoScrolledToActive.value && seasonEpisodes.isNotEmpty() && !episodeListState.isScrollInProgress) {
            val targetIdx = seasonEpisodes.indexOfFirst { it.id == activeEpisode?.id }
            if (targetIdx > 0) {
                hasAutoScrolledToActive.value = true
                episodeListState.scrollToItem(targetIdx)
            }
        }
    }

    val episodeListScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset = Offset.Zero
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                // Absorb all remaining boundary delta so the outer page never scrolls
                return available
            }
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                return available
            }
        }
    }

    // Synchronize season dropdown if filtered by season
    LaunchedEffect(currentEpisode.seasonNumber) {
        if (selectedSeasonNumber != currentEpisode.seasonNumber) {
            selectedSeasonNumber = currentEpisode.seasonNumber
        }
    }

    val allEpisodes = remember(series.seasons) {
        series.seasons.flatMap { it.episodes }
    }
    val globalEpIndex = allEpisodes.indexOfFirst { it.id == activeEpisode?.id }
    val hasPrevGlobal = globalEpIndex > 0
    val hasNextGlobal = globalEpIndex in 0 until (allEpisodes.size - 1)
    val nextEpisode = if (hasNextGlobal) allEpisodes[globalEpIndex + 1] else null
    val prevEpisode = if (hasPrevGlobal) allEpisodes[globalEpIndex - 1] else null

    val activeStreamUrl = remember(activeEpisode?.id, accessToken, isGuestMode, guestStreamUrl) {
        val ep = activeEpisode
        when {
            isGuestMode -> guestStreamUrl
            ep != null && ep.id.isNotBlank() -> {
                val port = LocalStreamServer.start()
                val token = DesktopAuthManager.getCredential()?.accessToken?.takeIf { it.isNotBlank() } ?: accessToken
                "http://127.0.0.1:$port/stream?id=${ep.id}&token=$token"
            }
            else -> ""
        }
    }

    // Watch Together session state:
    // - Host state lives globally inside WatchPartyHostManager (persists across episodes, movies, and navigation).
    // - Guest state stays local to this screen.
    val availableLanInterfaces = WatchPartyHostManager.availableInterfaces.ifEmpty {
        remember { LanShareServer.listLanInterfaces() }
    }
    val selectedLanAddress = WatchPartyHostManager.selectedLanAddress
    val isWatchPartyHostActive = !isGuestMode && WatchPartyHostManager.isActive
    val isStartingWatchParty = !isGuestMode && WatchPartyHostManager.isStarting
    val watchPartyShareUrl = if (isWatchPartyHostActive) WatchPartyHostManager.shareUrl else ""
    val watchPartySyncUrl = if (isWatchPartyHostActive) WatchPartyHostManager.syncUrl else ""
    val watchPartyToken = if (isWatchPartyHostActive) WatchPartyHostManager.sessionToken else ""
    var guestSidePeerCount by remember(seriesItem.id) { mutableIntStateOf(0) }
    val watchPartyGuestCount = if (isWatchPartyHostActive) WatchPartyHostManager.guestCount else guestSidePeerCount
    var guestWatchPartyStatusText by remember(seriesItem.id) { mutableStateOf("") }
    val watchPartyStatusText = if (isWatchPartyHostActive) WatchPartyHostManager.statusText else guestWatchPartyStatusText
    val watchPartyErrorText = if (!isGuestMode) WatchPartyHostManager.errorText else ""
    var guestSyncController by remember(seriesItem.id) { mutableStateOf<WatchPartySyncController?>(null) }
    val watchPartySyncController: WatchPartySyncController? = if (isGuestMode) {
        guestSyncController
    } else {
        WatchPartyHostManager.controller
    }
    val viewerNotificationState = rememberWatchPartyViewerNotificationState(seriesItem.id)
    var lastRemoteControlAtMs by remember(seriesItem.id) { mutableLongStateOf(0L) }
    val latestSeriesPlayer by rememberUpdatedState(player)
    val latestActiveEpisodeForHost by rememberUpdatedState(activeEpisode)
    val latestWatchPartySyncController by rememberUpdatedState(watchPartySyncController)

    // Explicit Stop Sharing (invoked ONLY from the user's "Stop Sharing" button).
    val stopSeriesWatchPartyWithReason: (Boolean, String) -> Unit = { _, reason ->
        if (isGuestMode) {
            val controller = guestSyncController
            val p = latestSeriesPlayer
            guestSyncController = null
            guestWatchPartyStatusText = ""
            try { p?.applyTemporarySyncRate(p.playbackSpeed) } catch (_: Throwable) {}
            WatchPartyChatManager.detachWatchPartySync(controller)
            try { controller?.stop(broadcastEnd = false) } catch (_: Exception) {}
        } else {
            val p = latestSeriesPlayer
            try { p?.applyTemporarySyncRate(p.playbackSpeed) } catch (_: Throwable) {}
            WatchPartyHostManager.stopHostSession(reason)
        }
    }

    val stopSeriesWatchParty: (Boolean) -> Unit = { keepPopupOpen ->
        stopSeriesWatchPartyWithReason(keepPopupOpen, "host_closed")
    }

    val cinemaColor = DesktopAppSettings.state.cinemaColorEnhancement
    val shouldResume = DesktopAppSettings.state.resumePlayback

    fun episodeRequiresDriveSync(ep: DesktopEpisode?): Boolean {
        if (isGuestMode) return false
        if (pendingNextEpisodePrompt || isPlaybackDeferred) return false
        if (ep == null || !DesktopAppSettings.state.resumePlayback || userEmail.isBlank()) return false
        return !DesktopWatchHistorySync.hasCompletedInitialSync ||
            (fromContinueWatching && ep.id == initialEpisodeId) ||
            (ep.id == initialEpisodeId && initialSeekMs >= 1000L) ||
            DesktopWatchHistoryManager.hasSavedWatchProgress(userEmail, ep.id)
    }

    // 1. Resolve saved position for the active episode from Google Drive watch history BEFORE creating player
    val needsDriveHistorySync = !isGuestMode && !initialMatchesReuse && episodeRequiresDriveSync(activeEpisode)

    var isDriveTimestampLoaded by remember(activeEpisode?.id) {
        mutableStateOf(isGuestMode || initialMatchesReuse || !needsDriveHistorySync)
    }
    var resolvedInitialSeekMs by remember(activeEpisode?.id) {
        mutableLongStateOf(if (isGuestMode) initialSeekMs.coerceAtLeast(0L) else 0L)
    }
    var resolvedInitialDurationMs by remember(activeEpisode?.id) {
        mutableLongStateOf(
            if (activeEpisode?.id == initialEpisodeId && initialDurationMs > 0L) {
                initialDurationMs
            } else {
                activeEpisode?.durationMs?.coerceAtLeast(0L) ?: 0L
            }
        )
    }

    fun buildHostEpisodeMetadata(durationOverrideMs: Long = 0L): WatchPartyMediaMetadata {
        val ep = latestActiveEpisodeForHost
        val liveDur = latestSeriesPlayer?.totalDurationMs ?: 0L
        val dur = when {
            durationOverrideMs > 0L -> durationOverrideMs
            liveDur > 0L -> liveDur
            resolvedInitialDurationMs > 0L -> resolvedInitialDurationMs
            ep != null && ep.durationMs > 0L -> ep.durationMs
            else -> 0L
        }
        val epLabel = if (ep != null) {
            val tag = "S%02dE%02d".format(ep.seasonNumber, ep.episodeNumber)
            if (ep.title.isNotBlank()) "${series.title} · $tag · ${ep.title}" else "${series.title} · $tag"
        } else {
            series.title
        }
        return WatchPartyMediaMetadata(
            title = epLabel,
            durationMs = dur,
            releaseYear = series.releaseYear,
            genre = series.genres,
            plotSummary = ep?.synopsis?.ifBlank { series.synopsis } ?: series.synopsis
        ).sanitized()
    }

    val buildSeriesSyncListener: () -> WatchPartySyncController.Listener = {
        object : WatchPartySyncController.Listener {
            override fun onJoinState(posMs: Long, isPlaying: Boolean, seq: Long) {
                coroutineScope.launch(Dispatchers.Main) {
                    val p = latestSeriesPlayer ?: return@launch
                    lastRemoteControlAtMs = System.currentTimeMillis()
                    if (posMs >= 1000L && kotlin.math.abs(p.currentTimeMs - posMs) > 1500L) {
                        resolvedInitialSeekMs = posMs
                        p.seekToTime(posMs)
                    }
                    if (isPlaying) p.play() else p.pause()
                }
            }

            override fun onRemotePlay(posMs: Long, seq: Long, origin: String) {
                coroutineScope.launch(Dispatchers.Main) {
                    val p = latestSeriesPlayer ?: return@launch
                    lastRemoteControlAtMs = System.currentTimeMillis()
                    if (posMs > 0L && kotlin.math.abs(p.currentTimeMs - posMs) > 1500L) {
                        p.seekToTime(posMs)
                    }
                    p.play()
                }
            }

            override fun onRemotePause(posMs: Long, seq: Long, origin: String) {
                coroutineScope.launch(Dispatchers.Main) {
                    val p = latestSeriesPlayer ?: return@launch
                    lastRemoteControlAtMs = System.currentTimeMillis()
                    p.pause()
                    if (posMs > 0L && kotlin.math.abs(p.currentTimeMs - posMs) > 1500L) {
                        p.seekToTime(posMs)
                    }
                }
            }

            override fun onRemoteSeek(posMs: Long, seq: Long, origin: String) {
                coroutineScope.launch(Dispatchers.Main) {
                    val p = latestSeriesPlayer ?: return@launch
                    lastRemoteControlAtMs = System.currentTimeMillis()
                    val safePos = posMs.coerceAtLeast(0L)
                    resolvedInitialSeekMs = safePos
                    p.seekToTime(safePos)
                }
            }

            override fun onAdjustPlaybackRate(rate: Float) {
                coroutineScope.launch(Dispatchers.Main) {
                    latestSeriesPlayer?.applyTemporarySyncRate(rate)
                }
            }

            override fun onDriftCorrection(targetPosMs: Long, hostIsPlaying: Boolean, driftMs: Long) {
                coroutineScope.launch(Dispatchers.Main) {
                    val p = latestSeriesPlayer ?: return@launch
                    lastRemoteControlAtMs = System.currentTimeMillis()
                    p.applyTemporarySyncRate(p.playbackSpeed)
                    p.seekToTime(targetPosMs.coerceAtLeast(0L))
                    if (hostIsPlaying) p.play() else p.pause()
                }
            }

            override fun onPeerCountChanged(connectedGuests: Int) {
                coroutineScope.launch(Dispatchers.Main) {
                    if (isGuestMode) {
                        guestSidePeerCount = connectedGuests
                    }
                }
            }

            override fun onViewerJoined(viewerName: String, peerId: String) {
                if (!isGuestMode) return
                coroutineScope.launch(Dispatchers.Main) {
                    viewerNotificationState.enqueue(viewerName = viewerName, isJoin = true)
                }
            }

            override fun onViewerLeft(viewerName: String, peerId: String) {
                if (!isGuestMode) return
                coroutineScope.launch(Dispatchers.Main) {
                    viewerNotificationState.enqueue(viewerName = viewerName, isJoin = false)
                }
            }

            override fun onViewerAction(viewerName: String, action: String, posMs: Long, peerId: String) {
                if (!isGuestMode) return
                coroutineScope.launch(Dispatchers.Main) {
                    viewerNotificationState.enqueueAction(viewerName = viewerName, action = action, posMs = posMs)
                }
            }

            override fun onDisconnected(reason: String) {
                coroutineScope.launch(Dispatchers.Main) {
                    if (isGuestMode) {
                        val p = latestSeriesPlayer
                        try { p?.applyTemporarySyncRate(p.playbackSpeed) } catch (_: Throwable) {}
                        guestWatchPartyStatusText = reason
                    }
                }
            }
        }
    }

    val buildSeriesSnapshotProvider: () -> WatchPartySyncController.PlaybackSnapshot = {
        val p = latestSeriesPlayer
        val rawPlaying = p?.intendedPlayingState ?: (p?.isPlaying == true)
        WatchPartySyncController.PlaybackSnapshot(
            posMs = (p?.currentTimeMs ?: resolvedInitialSeekMs).coerceAtLeast(0L),
            isPlaying = latestWatchPartySyncController?.currentCanonicalIsPlaying(rawPlaying) ?: rawPlaying,
            isBuffering = p?.isBuffering == true,
            isScrubbing = false,
            isFrameReady = p?.isTargetFrameReady == true,
            baseRate = p?.playbackSpeed ?: DesktopAppSettings.state.defaultSpeed,
            durationMs = (p?.totalDurationMs ?: resolvedInitialDurationMs).coerceAtLeast(0L),
            lastTrackSwitchEpochMs = p?.lastTrackSwitchEpochMs ?: 0L
        )
    }

    val startSeriesWatchParty: (String?) -> Unit = { bindOverride ->
        val targetEp = activeEpisode
        if (!isGuestMode && !WatchPartyHostManager.isActive && !WatchPartyHostManager.isStarting && targetEp != null && targetEp.id.isNotBlank()) {
            val savedAuth = DesktopAuthManager.getSavedAuthState()
            val realAccountName = WatchPartySyncController.sanitizeViewerName(
                savedAuth.userName.ifBlank { userEmail.substringBefore('@') }
            )
            val hostDisplayName = WatchPartySyncController.resolveDisplayName(
                nickname = DesktopAppSettings.state.watchPartyNickname,
                accountUsername = realAccountName
            )
            val started = WatchPartyHostManager.startHostSession(
                mediaId = targetEp.id,
                mediaKind = WatchPartySyncController.MEDIA_KIND_EPISODE,
                initialMetadata = buildHostEpisodeMetadata(),
                accessToken = accessToken,
                hostViewerName = hostDisplayName,
                bindOverride = bindOverride,
                hostAccountUsername = realAccountName
            )
            if (started) {
                WatchPartyHostManager.bindPlayerBridge(
                    listener = buildSeriesSyncListener(),
                    stateProvider = buildSeriesSnapshotProvider,
                    onRestorePlaybackRate = {
                        val p = latestSeriesPlayer
                        try { p?.applyTemporarySyncRate(p.playbackSpeed) } catch (_: Throwable) {}
                    }
                )
                if (DesktopAppSettings.state.chatAutoOpenOnJoin && WatchPartyChatManager.isActiveOrHosting) {
                    WatchPartyChatManager.openDrawer()
                }
            }
        }
    }

    val handleSelectLanInterface: (String?) -> Unit = { chosenAddress ->
        val savedAuth = DesktopAuthManager.getSavedAuthState()
        val realAccountName = WatchPartySyncController.sanitizeViewerName(
            savedAuth.userName.ifBlank { userEmail.substringBefore('@') }
        )
        val hostDisplayName = WatchPartySyncController.resolveDisplayName(
            nickname = DesktopAppSettings.state.watchPartyNickname,
            accountUsername = realAccountName
        )
        WatchPartyHostManager.changeLanInterface(
            chosenAddress = chosenAddress,
            accessToken = accessToken,
            hostViewerName = hostDisplayName,
            hostAccountUsername = realAccountName
        )
        if (WatchPartyHostManager.isActive) {
            WatchPartyHostManager.bindPlayerBridge(
                listener = buildSeriesSyncListener(),
                stateProvider = buildSeriesSnapshotProvider,
                onRestorePlaybackRate = {
                    val p = latestSeriesPlayer
                    try { p?.applyTemporarySyncRate(p.playbackSpeed) } catch (_: Throwable) {}
                }
            )
        }
    }

    // Automatically switch the active persistent Host Watch Party to the current episode whenever opened or changed.
    LaunchedEffect(isGuestMode, activeEpisode?.id, WatchPartyHostManager.isActive, accessToken) {
        val ep = activeEpisode ?: return@LaunchedEffect
        if (!isGuestMode && WatchPartyHostManager.isActive && ep.id.isNotBlank()) {
            WatchPartyHostManager.switchMediaIfActive(
                mediaId = ep.id,
                mediaKind = WatchPartySyncController.MEDIA_KIND_EPISODE,
                metadata = buildHostEpisodeMetadata(),
                accessToken = accessToken,
                posMs = 0L,
                isPlaying = false
            )
        }
    }

    // Keep live episode metadata synced (e.g., once totalDurationMs resolves from LibVLC).
    LaunchedEffect(isGuestMode, WatchPartyHostManager.isActive, activeEpisode?.id, player?.totalDurationMs) {
        if (!isGuestMode && WatchPartyHostManager.isActive && activeEpisode != null) {
            WatchPartyHostManager.updateSharedMetadata(buildHostEpisodeMetadata())
        }
    }

    // Bind live Host episode playback callbacks while this series screen is mounted.
    DisposableEffect(isGuestMode, WatchPartyHostManager.isActive, WatchPartyHostManager.controller, activeEpisode?.id) {
        if (isGuestMode || !WatchPartyHostManager.isActive) return@DisposableEffect onDispose {}
        val bridgeToken = WatchPartyHostManager.bindPlayerBridge(
            listener = buildSeriesSyncListener(),
            stateProvider = buildSeriesSnapshotProvider,
            onRestorePlaybackRate = {
                val p = latestSeriesPlayer
                try { p?.applyTemporarySyncRate(p.playbackSpeed) } catch (_: Throwable) {}
            }
        )
        val removeViewerListener = WatchPartyHostManager.addViewerEventListener { name, _, isJoin ->
            coroutineScope.launch(Dispatchers.Main) {
                viewerNotificationState.enqueue(viewerName = name, isJoin = isJoin)
            }
        }
        val removeActionListener = WatchPartyHostManager.addViewerActionListener { name, action, posMs, _ ->
            coroutineScope.launch(Dispatchers.Main) {
                viewerNotificationState.enqueueAction(viewerName = name, action = action, posMs = posMs)
            }
        }
        onDispose {
            removeViewerListener()
            removeActionListener()
            WatchPartyHostManager.unbindPlayerBridge(bridgeToken)
        }
    }

    val seriesWatchPartyMenuContent: (@Composable (onDismissMenu: () -> Unit) -> Unit)? = if (!isGuestMode) {
        { onDismissMenu ->
            WatchTogetherJoinPanel(
                isActive = isWatchPartyHostActive,
                shareUrl = watchPartyShareUrl,
                syncUrl = watchPartySyncUrl,
                sessionToken = watchPartyToken,
                guestCount = watchPartyGuestCount,
                statusText = watchPartyStatusText,
                onStopSharing = { stopSeriesWatchParty(true) },
                onDismiss = onDismissMenu,
                onStartSharing = { startSeriesWatchParty(selectedLanAddress) },
                isStarting = isStartingWatchParty,
                errorText = watchPartyErrorText,
                onSyncAll = {
                    val p = player
                    WatchPartyHostManager.syncAllGuests(
                        posMs = (p?.currentTimeMs ?: resolvedInitialSeekMs).coerceAtLeast(0L),
                        durationMs = (p?.totalDurationMs?.takeIf { it > 0L } ?: resolvedInitialDurationMs).coerceAtLeast(0L),
                        isPlaying = p?.isPlaying == true
                    )
                },
                availableInterfaces = availableLanInterfaces,
                selectedInterfaceAddress = selectedLanAddress,
                onSelectInterface = handleSelectLanInterface,
                participants = WatchPartyHostManager.participants,
                embeddedInMenu = true
            )
        }
    } else null

    LaunchedEffect(isGuestMode, guestSyncUrl, guestSessionToken, seriesItem.id) {
        if (!isGuestMode || guestSyncUrl.isBlank() || guestSessionToken.isBlank()) return@LaunchedEffect
        val parsed = parseWatchPartyWsEndpoint(guestSyncUrl) ?: run {
            guestWatchPartyStatusText = "Invalid sync URL."
            return@LaunchedEffect
        }
        val baseSeriesListener = buildSeriesSyncListener()
        val openChatDelegate = WatchPartyChatManager.syncOpenChatListener
        val controller = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener by baseSeriesListener {
                override fun onJoinState(posMs: Long, isPlaying: Boolean, seq: Long) {
                    baseSeriesListener.onJoinState(posMs, isPlaying, seq)
                    openChatDelegate.onJoinState(posMs, isPlaying, seq)
                }

                override fun onOpenChatAnnounced(announcement: WatchPartySyncController.OpenChatAnnouncement) {
                    openChatDelegate.onOpenChatAnnounced(announcement)
                }

                override fun onOpenChatUnannounced(chatSessionId: String) {
                    openChatDelegate.onOpenChatUnannounced(chatSessionId)
                }

                override fun onOpenChatAnnounceRejected(
                    existingAnnouncement: WatchPartySyncController.OpenChatAnnouncement?,
                    reason: String
                ) {
                    openChatDelegate.onOpenChatAnnounceRejected(existingAnnouncement, reason)
                }

                override fun onOpenChatJoinRequest(
                    chatSessionId: String,
                    reqId: String,
                    requesterPeerId: String,
                    requesterName: String,
                    clientPubKey: String
                ) {
                    openChatDelegate.onOpenChatJoinRequest(chatSessionId, reqId, requesterPeerId, requesterName, clientPubKey)
                }

                override fun onOpenChatJoinGrant(
                    chatSessionId: String,
                    reqId: String,
                    serverPubKey: String,
                    encIv: String,
                    encPayload: String,
                    error: String
                ) {
                    openChatDelegate.onOpenChatJoinGrant(chatSessionId, reqId, serverPubKey, encIv, encPayload, error)
                }
            },
            stateProvider = buildSeriesSnapshotProvider
        )
        guestSyncController = controller
        WatchPartyChatManager.attachWatchPartySync(controller)
        val connected = withContext(Dispatchers.IO) {
            controller.connectGuest(
                hostAddress = parsed.first,
                port = parsed.second,
                sessionToken = guestSessionToken,
                syncPath = parsed.third
            )
        }
        if (isActive) {
            guestWatchPartyStatusText = if (connected) "Connected to Host" else "Sync offline"
            if (connected) {
                WatchPartyChatManager.onWatchPartySyncConnected(controller)
            }
            if (connected && DesktopAppSettings.state.chatAutoOpenOnJoin && WatchPartyChatManager.isActiveOrHosting) {
                WatchPartyChatManager.openDrawer()
            }
        } else {
            WatchPartyChatManager.detachWatchPartySync(controller)
            controller.stop()
        }
    }

    LaunchedEffect(activeEpisode?.id, userEmail, isGuestMode) {
        val ep = activeEpisode ?: return@LaunchedEffect
        if (isGuestMode) {
            resolvedInitialSeekMs = initialSeekMs.coerceAtLeast(0L)
            resolvedInitialDurationMs = initialDurationMs.coerceAtLeast(ep.durationMs.coerceAtLeast(0L))
            isDriveTimestampLoaded = true
            return@LaunchedEffect
        }
        val reuseCandidate = reuseRef.player
        if (ep.id == reuseRef.episodeId &&
            reuseCandidate != null &&
            (reuseCandidate.boundMediaId.isEmpty() || reuseCandidate.boundMediaId == ep.id)
        ) {
            isDriveTimestampLoaded = true
            return@LaunchedEffect
        }

        if (!episodeRequiresDriveSync(ep)) {
            // New episode (< 1s watched): skip "Syncing watch history..." and Drive pull completely
            resolvedInitialSeekMs = 0L
            resolvedInitialDurationMs = if (ep.id == initialEpisodeId && initialDurationMs > 0L) {
                initialDurationMs
            } else {
                ep.durationMs.coerceAtLeast(0L)
            }
            isDriveTimestampLoaded = true
            return@LaunchedEffect
        }

        isDriveTimestampLoaded = false
        val wasAlreadySynced = DesktopWatchHistorySync.hasCompletedInitialSync
        val hadSavedProgressBefore = DesktopWatchHistoryManager.hasSavedWatchProgress(userEmail, ep.id)
        val (targetSeek, targetDur) = withContext(Dispatchers.IO) {
            val initialOk = DesktopWatchHistorySync.awaitOrTriggerInitialSync(
                email = userEmail,
                accessToken = accessToken,
                timeoutMs = 4500L
            )
            if (wasAlreadySynced &&
                (hadSavedProgressBefore || DesktopWatchHistoryManager.hasSavedWatchProgress(userEmail, ep.id)) &&
                accessToken.isNotBlank() &&
                DesktopWatchHistorySync.isInternetAvailable()
            ) {
                withTimeoutOrNull(4000L) {
                    DesktopWatchHistorySync.pullAndMerge(userEmail, accessToken)
                }
            }
            val syncedPos = DesktopWatchHistoryManager.getPlaybackPosition(userEmail, ep.id)
            val syncedDur = DesktopWatchHistoryManager.getPlaybackDuration(userEmail, ep.id)
            val isExplicitlyCompleted = DesktopWatchHistoryManager.isEpisodeWatched(userEmail, ep.id)
            val fallbackSeek = if (ep.id == initialEpisodeId && initialSeekMs >= 1000L) initialSeekMs else 0L
            val finalSeek = when {
                syncedPos >= 1000L -> syncedPos
                initialOk && DesktopWatchHistorySync.hasCompletedInitialSync -> {
                    if (!isExplicitlyCompleted) fallbackSeek else 0L
                }
                else -> fallbackSeek
            }
            val finalDur = when {
                syncedDur > 0L -> syncedDur
                ep.id == initialEpisodeId && initialDurationMs > 0L -> initialDurationMs
                else -> ep.durationMs.coerceAtLeast(0L)
            }
            finalSeek to finalDur
        }

        if (activeEpisode?.id == ep.id) {
            resolvedInitialSeekMs = targetSeek
            resolvedInitialDurationMs = targetDur
            isDriveTimestampLoaded = true
        }
    }

    var pendingReleasePlayer by remember { mutableStateOf<VideoPlayer?>(null) }

    fun buildSeriesPipMeta(ep: DesktopEpisode): SeriesPipMetadata = SeriesPipMetadata(
        seriesId = series.id,
        seriesTitle = series.title,
        episodeId = ep.id,
        episodeTitle = ep.title,
        seasonNumber = ep.seasonNumber,
        episodeNumber = ep.episodeNumber,
        durationMs = ep.durationMs,
        thumbnailUrl = ep.thumbnailUrl.ifBlank { series.posterUrl.ifBlank { seriesItem.thumbnailUrl } }
    )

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

    LaunchedEffect(
        activeEpisode?.id,
        activeStreamUrl,
        isDriveTimestampLoaded,
        subtitleScalePercent,
        cinemaColor,
        pendingNextEpisodePrompt,
        isPlaybackDeferred
    ) {
        if (isScreenExiting.get() || handedOffToPip || pendingNextEpisodePrompt || isPlaybackDeferred) return@LaunchedEffect
        val targetEp = activeEpisode ?: return@LaunchedEffect

        // 1. Complete teardown of any previous player on Dispatchers.IO BEFORE initializing the next player
        val toRelease = pendingReleasePlayer
        pendingReleasePlayer = null
        if (toRelease != null) {
            withContext(Dispatchers.IO) {
                try {
                    toRelease.release()
                } catch (_: Throwable) {}
            }
        }

        if (isScreenExiting.get() || handedOffToPip) return@LaunchedEffect
        val reuseCandidate = reuseRef.player
        if (targetEp.id == reuseRef.episodeId &&
            reuseCandidate != null &&
            (reuseCandidate.boundMediaId.isEmpty() || reuseCandidate.boundMediaId == targetEp.id)
        ) {
            player = reuseCandidate
            isDriveTimestampLoaded = true
            reuseRef.player = null
            reuseRef.episodeId = null
            return@LaunchedEffect
        }

        if (!isDriveTimestampLoaded || activeStreamUrl.isBlank()) return@LaunchedEffect
        if (player != null) return@LaunchedEffect

        delay(60L)
        if (!isActive || isScreenExiting.get() || handedOffToPip || activeEpisode?.id != targetEp.id) return@LaunchedEffect
        val initialSeekTarget = resolvedInitialSeekMs
        try {
            val created = VideoPlayerFactory.create(
                mediaUrl = activeStreamUrl,
                initialSeekMs = initialSeekTarget,
                boundMediaId = targetEp.id
            )
            if (!isActive || isScreenExiting.get() || handedOffToPip || player != null || activeEpisode?.id != targetEp.id) {
                created.release()
                return@LaunchedEffect
            }
            player = created
        } catch (t: Throwable) {
            System.err.println("[DesktopSeriesDetailScreen] Failed to initialize player: ${t.message}")
        }
    }

    // 2. Periodic Progress Recording
    fun saveActiveEpisodeProgress(allowZeroOverwrite: Boolean = false) {
        if (isGuestMode) return
        if (pendingNextEpisodePrompt || isPlaybackDeferred) return
        val ep = activeEpisode ?: return
        val activePlayer = player ?: return

        // CRITICAL GUARD: Only save when timestamp is loaded and frame is ready for this episode
        if (!isDriveTimestampLoaded) return
        if (!activePlayer.isTargetFrameReady) return
        if (activePlayer.boundMediaId.isNotEmpty() && activePlayer.boundMediaId != ep.id) return

        val pos = activePlayer.currentTimeMs
        val dur = activePlayer.totalDurationMs.takeIf { it > 0L } ?: ep.durationMs
        if (pos > 0L) {
            val epIntroSkipSeconds = DesktopSeriesSettingsManager.getIntroSkipSeconds(userEmail, seriesItem.id)
            DesktopSeriesSettingsManager.recordEpisodePosition(
                email = userEmail,
                episodeId = ep.id,
                positionMs = pos,
                introSkipSeconds = epIntroSkipSeconds,
                forcePersist = (epIntroSkipSeconds > 0 && pos > epIntroSkipSeconds * 1000L)
            )
        }
        if (pos < 1500L && !allowZeroOverwrite) return

        DesktopWatchHistoryManager.recordPlaybackProgress(
            email = userEmail,
            fileId = ep.id,
            title = ep.title,
            positionMs = pos,
            durationMs = dur,
            isSeries = true,
            seriesId = seriesItem.id,
            seasonNumber = ep.seasonNumber,
            episodeNumber = ep.episodeNumber,
            allowZeroOverwrite = allowZeroOverwrite
        )

        val isPaused = !(player?.isPlaying ?: false)
        val isWatched = dur > 0L && (pos >= dur * 0.90f)
        DesktopWatchHistorySync.pushHistoryAsync(force = isPaused || isWatched)
    }
    val saveSeriesProgress = { saveActiveEpisodeProgress(false) }

    fun switchToEpisode(targetEpisode: DesktopSeriesEpisode) {
        if (isGuestMode) return
        if (targetEpisode.id == activeEpisode?.id && !pendingNextEpisodePrompt && !isPlaybackDeferred) return

        // Flush outgoing episode progress while activeEpisode & player still match.
        // Active Watch Party stays alive seamlessly; LaunchedEffect switches the fan-out buffer
        // and broadcasts MEDIA_SWITCH to all connected Guests automatically.
        saveActiveEpisodeProgress(false)
        DesktopWatchHistorySync.pushHistoryAsync(force = true)

        pendingNextEpisodePrompt = false
        isPlaybackDeferred = false
        completedPromptEpisode = null
        isSeriesCompletedPrompt = false

        val outgoing = player
        player = null
        val stalePending = pendingReleasePlayer
        pendingReleasePlayer = outgoing
        if (stalePending != null && stalePending !== outgoing) {
            Thread({
                try { stalePending.release() } catch (_: Throwable) {}
            }, "Clotube-SeriesDetail-StaleRelease").apply {
                isDaemon = true
                start()
            }
        }

        val requiresSync = episodeRequiresDriveSync(targetEpisode)
        isDriveTimestampLoaded = !requiresSync
        resolvedInitialSeekMs = 0L
        resolvedInitialDurationMs = targetEpisode.durationMs.coerceAtLeast(0L)

        if (targetEpisode.seasonNumber != selectedSeasonNumber) {
            selectedSeasonNumber = targetEpisode.seasonNumber
        }
        activeEpisode = targetEpisode
    }

    LaunchedEffect(player?.isPlaying, player?.isTargetFrameReady, player?.boundMediaId, activeEpisode?.id, isDriveTimestampLoaded, userEmail, isGuestMode) {
        if (isGuestMode) return@LaunchedEffect
        val p = player
        val ep = activeEpisode
        if (p != null && ep != null && isDriveTimestampLoaded && p.isTargetFrameReady && (p.boundMediaId.isEmpty() || p.boundMediaId == ep.id) && userEmail.isNotBlank()) {
            if (p.isPlaying) {
                while (isActive) {
                    delay(5000L)
                    saveActiveEpisodeProgress(false)
                }
            } else {
                saveActiveEpisodeProgress(false)
            }
        }
    }

    val latestSaveProgressOnDispose by rememberUpdatedState { saveActiveEpisodeProgress(false) }
    val latestStopSeriesWatchParty by rememberUpdatedState(stopSeriesWatchParty)

    // Wire explicit user Play/Pause toggles and track-switch suppression into WatchPartySyncController.
    // Passive LibVLC playing()/paused() callbacks are intentionally NOT broadcast to prevent echoes/flicker.
    LaunchedEffect(player, watchPartySyncController) {
        val controller = watchPartySyncController
        player?.onUserTogglePlayPause = if (controller != null) {
            { targetPlay, posMs ->
                controller.sendLocalPlayState(isPlaying = targetPlay, posMs = posMs)
            }
        } else null
    }

    DisposableEffect(player, watchPartySyncController) {
        onDispose {
            player?.onUserTogglePlayPause = null
        }
    }

    LaunchedEffect(player, activeEpisode?.id) {
        val p = player ?: return@LaunchedEffect
        val ep = activeEpisode ?: return@LaunchedEffect
        if (p.boundMediaId.isEmpty() || p.boundMediaId == ep.id) {
            latestOnActivePlayerChanged?.invoke(buildSeriesPipMeta(ep), p)
        }
    }

    LaunchedEffect(player, watchPartySyncController) {
        player?.onLocalTrackSwitchStart = {
            watchPartySyncController?.suppressDriftCorrectionFor(WatchPartySyncController.DEFAULT_TRACK_SWITCH_SUPPRESS_MS)
        }
    }

    LaunchedEffect(isGuestMode, player?.isTargetFrameReady, watchPartySyncController) {
        if (isGuestMode && player?.isTargetFrameReady == true) {
            watchPartySyncController?.notifyFirstFrameRendered()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            isScreenExiting.set(true)
            val activeP = player
            val ownedByPip = activeP != null && latestIsPlayerOwnedByPip(activeP)
            if (!handedOffToPip && !ownedByPip) {
                if (!isGuestMode) {
                    latestSaveProgressOnDispose()
                    DesktopWatchHistorySync.pushHistoryAsync(force = true)
                    if (WatchPartyHostManager.isActive) {
                        WatchPartyHostManager.enterIdleIfActive()
                    }
                } else {
                    latestStopSeriesWatchParty(false)
                }
            }
            val pending = pendingReleasePlayer
            player = null
            pendingReleasePlayer = null
            Thread({
                if (!handedOffToPip && !ownedByPip && activeP != null) {
                    try { activeP.release() } catch (_: Throwable) {}
                }
                try { pending?.release() } catch (_: Throwable) {}
            }, "Clotube-VLC-Teardown").apply {
                isDaemon = true
                start()
            }
        }
    }

    val handleNextEpisode: (() -> Unit)? = if (!isGuestMode && hasNextGlobal && nextEpisode != null) {
        {
            activeEpisode?.let { currentEp ->
                watchedEpisodeIds = watchedEpisodeIds + currentEp.id
                coroutineScope.launch {
                    DesktopWatchHistoryManager.setEpisodeWatched(
                        email = userEmail,
                        fileId = currentEp.id,
                        isWatched = true,
                        seriesId = series.id,
                        seasonNumber = currentEp.seasonNumber,
                        episodeNumber = currentEp.episodeNumber,
                        title = currentEp.title,
                        durationMs = currentEp.durationMs
                    )
                    // Advance series resume pointer to next episode
                    DesktopWatchHistoryManager.recordPlaybackProgress(
                        email = userEmail,
                        fileId = nextEpisode.id,
                        title = nextEpisode.title,
                        positionMs = 0L,
                        durationMs = nextEpisode.durationMs,
                        isSeries = true,
                        seriesId = series.id,
                        seasonNumber = nextEpisode.seasonNumber,
                        episodeNumber = nextEpisode.episodeNumber,
                        allowZeroOverwrite = true
                    )
                    DesktopWatchHistorySync.pushHistoryAsync(force = true)
                }
            }
            switchToEpisode(nextEpisode)
        }
    } else null

    val handlePreviousEpisode: (() -> Unit)? = if (!isGuestMode && hasPrevGlobal && prevEpisode != null) {
        {
            switchToEpisode(prevEpisode)
        }
    } else null

    val settingsRevision = DesktopSeriesSettingsManager.settingsRevision.intValue
    val introSkipSeconds = remember(userEmail, series.id, settingsRevision) {
        DesktopSeriesSettingsManager.getIntroSkipSeconds(userEmail, series.id)
    }
    val introAlreadyPassed = remember(
        userEmail,
        activeEpisode?.id,
        introSkipSeconds,
        resolvedInitialSeekMs,
        historyRev,
        settingsRevision
    ) {
        val ep = activeEpisode ?: return@remember false
        val rawHistoryPos = DesktopWatchHistoryManager.getRawSavedPositionMs(userEmail, ep.id)
        val bestHistoryPos = maxOf(resolvedInitialSeekMs, rawHistoryPos)
        DesktopSeriesSettingsManager.hasPassedIntro(
            email = userEmail,
            episodeId = ep.id,
            introSkipSeconds = introSkipSeconds,
            historySavedPosMs = bestHistoryPos
        )
    }
    val handleIntroPassed: (Long) -> Unit = { posMs ->
        if (!isGuestMode) {
            val ep = activeEpisode
            if (ep != null) {
                DesktopSeriesSettingsManager.recordEpisodePosition(
                    email = userEmail,
                    episodeId = ep.id,
                    positionMs = posMs,
                    introSkipSeconds = introSkipSeconds,
                    forcePersist = true
                )
                if (posMs > 0L) {
                    val p = player
                    if (isDriveTimestampLoaded && p != null && p.isTargetFrameReady &&
                        (p.boundMediaId.isEmpty() || p.boundMediaId == ep.id)
                    ) {
                        val effDur = p.totalDurationMs.takeIf { it > 0L } ?: ep.durationMs
                        val historyPosMs = if (effDur > 0L) posMs.coerceAtMost(effDur) else posMs
                        DesktopWatchHistoryManager.recordPlaybackProgress(
                            email = userEmail,
                            fileId = ep.id,
                            title = ep.title,
                            positionMs = historyPosMs,
                            durationMs = effDur,
                            isSeries = true,
                            seriesId = series.id,
                            seasonNumber = ep.seasonNumber,
                            episodeNumber = ep.episodeNumber,
                            allowZeroOverwrite = true
                        )
                        val isCompleted = effDur > 0L && historyPosMs >= (effDur * 0.90f)
                        DesktopWatchHistorySync.pushHistoryAsync(force = isCompleted)
                    }
                }
            }
        }
    }

    // Fullscreen Cinema Overlay
    if (isFullscreen && !pendingNextEpisodePrompt && !isPlaybackDeferred) {
        DesktopSeriesPlayerScreen(
            player = player,
            currentEpisode = activeEpisode ?: currentEpisode,
            seriesTitle = series.title,
            episodeTitle = activeEpisode?.title ?: "",
            seasonNumber = activeEpisode?.seasonNumber ?: 1,
            episodeNumber = activeEpisode?.episodeNumber ?: 1,
            nextEpisodeTitle = nextEpisode?.title ?: "",
            nextSeasonNumber = nextEpisode?.seasonNumber ?: 1,
            nextEpisodeNumber = nextEpisode?.episodeNumber ?: 1,
            initialSeekMs = resolvedInitialSeekMs,
            initialDurationMs = resolvedInitialDurationMs,
            isDriveTimestampLoaded = isDriveTimestampLoaded,
            onInitialSeekApplied = null,
            onProgressUpdate = { currentPos ->
                if (isGuestMode) return@DesktopSeriesPlayerScreen
                activeEpisode?.let { ep ->
                    val p = player
                    if (!isDriveTimestampLoaded) return@let
                    if (p == null || !p.isTargetFrameReady) return@let
                    if (p.boundMediaId.isNotEmpty() && p.boundMediaId != ep.id) return@let
                    val effDur = p.totalDurationMs.takeIf { it > 0L } ?: ep.durationMs
                    DesktopWatchHistoryManager.recordPlaybackProgress(
                        email = userEmail,
                        fileId = ep.id,
                        title = ep.title,
                        positionMs = currentPos,
                        durationMs = effDur,
                        isSeries = true,
                        seriesId = series.id,
                        seasonNumber = ep.seasonNumber,
                        episodeNumber = ep.episodeNumber,
                        allowZeroOverwrite = true
                    )
                    val isCompleted = effDur > 0L && currentPos >= (effDur * 0.90f)
                    DesktopWatchHistorySync.pushHistoryAsync(force = isCompleted)
                }
            },
            isFullscreen = true,
            onToggleFullscreen = onToggleFullscreen,
            onNavigateBack = {
                saveActiveEpisodeProgress()
                onToggleFullscreen()
            },
            onNextEpisode = handleNextEpisode,
            onPreviousEpisode = handlePreviousEpisode,
            hasNextEpisode = hasNextGlobal,
            hasPreviousEpisode = hasPrevGlobal,
            onEnterPip = if (latestOnEnterPip != null && activeEpisode != null && player != null) {
                {
                    val ep = activeEpisode
                    val p = player
                    if (ep != null && p != null) {
                        handedOffToPip = true
                        latestOnEnterPip?.invoke(buildSeriesPipMeta(ep), p)
                    }
                }
            } else null,
            isPlayerOwnedByPip = { candidate -> handedOffToPip || latestIsPlayerOwnedByPip(candidate) },
            introSkipSeconds = introSkipSeconds,
            isIntroAlreadyPassed = introAlreadyPassed,
            onIntroPassed = handleIntroPassed,
            accessToken = if (isGuestMode) "" else accessToken,
            isGuestWatchParty = isGuestMode,
            watchPartyActive = isWatchPartyHostActive,
            watchPartyGuestCount = watchPartyGuestCount,
            watchPartyContent = seriesWatchPartyMenuContent,
            onWatchPartySeek = { targetMs ->
                watchPartySyncController?.sendSeek(targetMs, isFinal = true)
            },
            viewerNotificationState = viewerNotificationState,
            modifier = Modifier.fillMaxSize()
        )
        return
    }

    // Live YouTube-Style Ambient Mode state
    val ambientEnabled = DesktopAppSettings.state.ambientModeEnabled
    var viewportBounds by remember { mutableStateOf<Rect?>(null) }

    LiveVideoAmbientProducer(
        player = player,
        viewportBoundsInRoot = viewportBounds,
        enabled = ambientEnabled && !isFullscreen
    )

    val screenFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        try {
            screenFocusRequester.requestFocus()
        } catch (_: Throwable) {}
    }

    val listState = rememberLazyListState()
    var seriesRootBounds by remember { mutableStateOf<Rect?>(null) }
    var seriesRootSize by remember { mutableStateOf(IntSize.Zero) }
    var seasonPillBounds by remember { mutableStateOf<Rect?>(null) }
    var seasonPillBounceTrigger by remember { mutableIntStateOf(0) }
    var introSkipMenuExpanded by remember { mutableStateOf(false) }
    var introPillBounds by remember { mutableStateOf<Rect?>(null) }
    var introPillBounceTrigger by remember { mutableIntStateOf(0) }
    var statusDropdownExpanded by remember { mutableStateOf(false) }
    var statusPillBounds by remember { mutableStateOf<Rect?>(null) }
    var statusPillBounceTrigger by remember { mutableIntStateOf(0) }

    // Dismiss Liquid Glass popovers cleanly when the outer page scrolls or Escape is pressed.
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            if (seasonDropdownExpanded) seasonDropdownExpanded = false
            if (introSkipMenuExpanded) introSkipMenuExpanded = false
            if (statusDropdownExpanded) statusDropdownExpanded = false
        }
    }

    DisposableEffect(seasonDropdownExpanded, introSkipMenuExpanded, statusDropdownExpanded) {
        if (!seasonDropdownExpanded && !introSkipMenuExpanded && !statusDropdownExpanded) return@DisposableEffect onDispose {}
        val dispatcher = KeyEventDispatcher { e ->
            if (e.id == KeyEvent.KEY_PRESSED && e.keyCode == KeyEvent.VK_ESCAPE) {
                when {
                    statusDropdownExpanded -> statusDropdownExpanded = false
                    introSkipMenuExpanded -> introSkipMenuExpanded = false
                    seasonDropdownExpanded -> seasonDropdownExpanded = false
                }
                true
            } else {
                false
            }
        }
        val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        kfm.addKeyEventDispatcher(dispatcher)
        onDispose { kfm.removeKeyEventDispatcher(dispatcher) }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { seriesRootBounds = it.boundsInRoot() }
            .onSizeChanged { seriesRootSize = it }
            .background(
                when {
                    isFullscreen -> Color.Black
                    ambientEnabled -> Color.Transparent
                    else -> ClotubeStudioTokens.VoidCanvas
                }
            )
    ) {
        val maxSeriesViewportHeight = if (maxHeight.value.isFinite()) {
            (maxHeight * 0.72f).coerceIn(260.dp, 620.dp)
        } else {
            620.dp
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .background(
                    when {
                        isFullscreen -> Color.Black
                        ambientEnabled -> Color.Transparent
                        else -> ClotubeStudioTokens.VoidCanvas
                    }
                )
                .focusRequester(screenFocusRequester)
                .focusable()
                .onKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.N -> {
                                nextEpisode?.let { switchToEpisode(it) }
                                true
                            }
                            Key.P -> {
                                prevEpisode?.let { switchToEpisode(it) }
                                true
                            }
                            else -> false
                        }
                    } else false
                },
            contentPadding = PaddingValues(bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // 1 + 2. Breadcrumb & Series Header Area
            item(key = "series_header_block") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 28.dp, end = 28.dp, top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    // Breadcrumb Action
                    val backInteraction = remember { MutableInteractionSource() }
                    val isBackHovered by backInteraction.collectIsHoveredAsState()

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(
                                interactionSource = backInteraction,
                                indication = null
                            ) {
                                isScreenExiting.set(true)
                                saveActiveEpisodeProgress()
                                activeEpisode?.let { ep ->
                                    latestOnActivePlayerChanged?.invoke(buildSeriesPipMeta(ep), null)
                                }
                                onBack()
                            }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = if (isBackHovered) Color.White else ClotubeStudioTokens.TextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Back to Series",
                            color = if (isBackHovered) Color.White else ClotubeStudioTokens.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // Series Header Block
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Text(
                                    text = series.title,
                                    color = Color.White,
                                    fontSize = 36.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = (-0.5).sp
                                )

                                    // Status Pill Button next to series title (hidden in Guest mode)
                                    if (!isGuestMode) {
                                        val statusPillInteraction = remember { MutableInteractionSource() }
                                        val isStatusPillHovered by statusPillInteraction.collectIsHoveredAsState()
                                        val isStatusPillPressed by statusPillInteraction.collectIsPressedAsState()
                                        val statusPillScale by animateFloatAsState(
                                            targetValue = if (isStatusPillPressed) 0.94f else 1f,
                                            animationSpec = FluidMotionKit.TactilePress,
                                            label = "status_pill_scale"
                                        )
                                        val statusChevronRotation by animateFloatAsState(
                                            targetValue = if (statusDropdownExpanded) 180f else 0f,
                                            animationSpec = FluidMotionKit.SilkSpring,
                                            label = "status_pill_chevron"
                                        )
                                        val statusAccentFill = when (currentSeriesStatus) {
                                            WatchlistStatus.WATCHED -> if (statusDropdownExpanded || isStatusPillHovered) Color(0x2E10B981) else Color(0x1F10B981)
                                            WatchlistStatus.WATCH_LATER -> if (statusDropdownExpanded || isStatusPillHovered) Color(0x365B9BF8) else Color(0x245B9BF8)
                                            WatchlistStatus.REWATCH -> if (statusDropdownExpanded || isStatusPillHovered) Color(0x385B9BF8) else Color(0x265B9BF8)
                                            WatchlistStatus.UNWATCHED, null -> when {
                                                statusDropdownExpanded -> Color(0x2B5B9BF8)
                                                isStatusPillHovered -> Color(0x21FFFFFF)
                                                else -> Color(0x14FFFFFF)
                                            }
                                        }
                                        val statusAccentBorder = when (currentSeriesStatus) {
                                            WatchlistStatus.WATCHED -> if (statusDropdownExpanded || isStatusPillHovered) Color(0x7034D399) else Color(0x4A10B981)
                                            WatchlistStatus.WATCH_LATER -> if (statusDropdownExpanded || isStatusPillHovered) Color(0x7A93C5FD) else Color(0x4D5B9BF8)
                                            WatchlistStatus.REWATCH -> if (statusDropdownExpanded || isStatusPillHovered) Color(0x8093C5FD) else Color(0x665B9BF8)
                                            WatchlistStatus.UNWATCHED, null -> when {
                                                statusDropdownExpanded -> Color(0x7093C5FD)
                                                isStatusPillHovered -> Color(0x38FFFFFF)
                                                else -> Color(0x24FFFFFF)
                                            }
                                        }
                                        val statusPillFill by animateColorAsState(
                                            targetValue = statusAccentFill,
                                            animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                                            label = "status_pill_fill"
                                        )
                                        val statusPillBorder by animateColorAsState(
                                            targetValue = statusAccentBorder,
                                            animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                                            label = "status_pill_border"
                                        )
                                        val statusTint = when (currentSeriesStatus) {
                                            WatchlistStatus.WATCHED -> Color(0xFF6EE7B7)
                                            WatchlistStatus.WATCH_LATER -> ClotubeStudioTokens.SoftIce
                                            WatchlistStatus.REWATCH -> Color(0xFF93C5FD)
                                            WatchlistStatus.UNWATCHED, null -> ClotubeStudioTokens.TextSecondary
                                        }

                                        Box(
                                            modifier = Modifier
                                                .onGloballyPositioned { coords ->
                                                    statusPillBounds = coords.boundsInRoot()
                                                }
                                                .graphicsLayer {
                                                    scaleX = statusPillScale
                                                    scaleY = statusPillScale
                                                }
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(statusPillFill)
                                                .border(1.dp, statusPillBorder, RoundedCornerShape(999.dp))
                                                .clickable(
                                                    interactionSource = statusPillInteraction,
                                                    indication = null
                                                ) {
                                                    statusPillBounceTrigger++
                                                    seasonDropdownExpanded = false
                                                    introSkipMenuExpanded = false
                                                    statusDropdownExpanded = !statusDropdownExpanded
                                                }
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = when (currentSeriesStatus) {
                                                        WatchlistStatus.WATCHED -> Icons.Rounded.CheckCircle
                                                        WatchlistStatus.WATCH_LATER -> Icons.Rounded.Bookmark
                                                        WatchlistStatus.REWATCH -> Icons.Rounded.Replay
                                                        WatchlistStatus.UNWATCHED, null -> Icons.Rounded.BookmarkBorder
                                                    },
                                                    contentDescription = null,
                                                    tint = statusTint,
                                                    modifier = Modifier
                                                        .size(13.5.dp)
                                                        .symbolBounce(statusPillBounceTrigger, peakScale = 1.22f, durationMs = 280)
                                                )
                                                Text(
                                                    text = currentSeriesStatus?.takeIf { it != WatchlistStatus.UNWATCHED }?.label ?: "Add to Watchlist",
                                                    color = when (currentSeriesStatus) {
                                                        WatchlistStatus.WATCHED -> Color(0xFF6EE7B7)
                                                        WatchlistStatus.WATCH_LATER -> ClotubeStudioTokens.SoftIce
                                                        WatchlistStatus.REWATCH -> Color(0xFF93C5FD)
                                                        WatchlistStatus.UNWATCHED, null -> if (statusDropdownExpanded) Color.White else ClotubeStudioTokens.TextPrimary
                                                    },
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Icon(
                                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                                    contentDescription = "Watchlist status",
                                                    tint = if (statusDropdownExpanded) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextSecondary,
                                                    modifier = Modifier
                                                        .size(15.dp)
                                                        .graphicsLayer {
                                                            transformOrigin = TransformOrigin.Center
                                                            rotationZ = statusChevronRotation
                                                        }
                                                )
                                            }
                                        }
                                    }

                                // Guest-only Watch Together badge + Resync button (Host Watch Party lives inside the video player gear menu)
                                if (isGuestMode) {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = Color(0x2638BDF8),
                                        border = BorderStroke(1.dp, Color(0x8038BDF8)),
                                        modifier = Modifier.clip(RoundedCornerShape(20.dp))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Groups,
                                                contentDescription = "Watch Together",
                                                tint = Color(0xFF38BDF8),
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = "Watch Together • Guest",
                                                color = Color(0xFF38BDF8),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }

                                    var seriesResyncConfirmed by remember(seriesItem.id) { mutableStateOf(false) }
                                    var seriesResyncTrigger by remember(seriesItem.id) { mutableIntStateOf(0) }
                                    val seriesSpin = remember { Animatable(0f) }
                                    LaunchedEffect(seriesResyncTrigger) {
                                        if (seriesResyncTrigger > 0) {
                                            seriesResyncConfirmed = true
                                            seriesSpin.snapTo(0f)
                                            seriesSpin.animateTo(360f, tween(durationMillis = 520, easing = LinearEasing))
                                            delay(850L)
                                            seriesResyncConfirmed = false
                                        }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = if (seriesResyncConfirmed) Color(0x1F10B981) else ClotubeStudioTokens.ElevatedSurface,
                                        border = BorderStroke(
                                            1.dp,
                                            if (seriesResyncConfirmed) Color(0x6610B981) else Color(0xFF263248)
                                        ),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(20.dp))
                                            .clickable {
                                                watchPartySyncController?.requestResyncFromHost()
                                                seriesResyncTrigger++
                                            }
                                            .pointerHoverIcon(PointerIcon.Hand)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (seriesResyncConfirmed) Icons.Rounded.Check else Icons.Rounded.Sync,
                                                contentDescription = "Resync with host",
                                                tint = if (seriesResyncConfirmed) Color(0xFF34D399) else Color(0xFF38BDF8),
                                                modifier = Modifier
                                                    .size(13.dp)
                                                    .graphicsLayer { rotationZ = if (seriesResyncConfirmed) 0f else seriesSpin.value }
                                            )
                                            Text(
                                                text = if (seriesResyncConfirmed) "Synced" else "Resync",
                                                color = if (seriesResyncConfirmed) Color(0xFF6EE7B7) else Color(0xFFCBD5E1),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))

                            val seasonsCountText = "${series.seasons.size} ${if (series.seasons.size == 1) "Season" else "Seasons"}"
                            val metaTokens = listOf(
                                series.releaseYear,
                                series.ageRating,
                                seasonsCountText,
                                series.genres
                            ).filter { it.isNotBlank() }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                metaTokens.forEachIndexed { index, token ->
                                    if (index > 0) {
                                        Text(
                                            text = "•",
                                            color = Color(0xFF475569),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text(
                                        text = token,
                                        color = ClotubeStudioTokens.TextSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }
                            }
                        }

                        // Right-side Header Action Pills (Liquid Glass Intro Skipper Pill anchoring root-layered morph overlay)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val introPillInteraction = remember { MutableInteractionSource() }
                            val isIntroPillHovered by introPillInteraction.collectIsHoveredAsState()
                            val isIntroPillPressed by introPillInteraction.collectIsPressedAsState()
                            val introPillScale by animateFloatAsState(
                                targetValue = if (isIntroPillPressed) 0.94f else 1f,
                                animationSpec = FluidMotionKit.TactilePress,
                                label = "intro_pill_scale"
                            )
                            val introChevronRotation by animateFloatAsState(
                                targetValue = if (introSkipMenuExpanded) 180f else 0f,
                                animationSpec = FluidMotionKit.SilkSpring,
                                label = "intro_pill_chevron"
                            )
                            val introPillFill by animateColorAsState(
                                targetValue = when {
                                    introSkipMenuExpanded -> Color(0x335B9BF8)
                                    isIntroPillHovered -> Color(0x21FFFFFF)
                                    else -> Color(0x14FFFFFF)
                                },
                                animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                                label = "intro_pill_fill"
                            )
                            val introPillBorder by animateColorAsState(
                                targetValue = when {
                                    introSkipMenuExpanded -> Color(0x7093C5FD)
                                    isIntroPillHovered -> Color(0x38FFFFFF)
                                    else -> Color(0x24FFFFFF)
                                },
                                animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                                label = "intro_pill_border"
                            )
                            val introPillLabel = if (introSkipSeconds == 0) {
                                "Intro Skipper • Off"
                            } else {
                                "Intro Skipper • ${introSkipSeconds}s"
                            }

                            Box(
                                modifier = Modifier
                                    .onGloballyPositioned { coords ->
                                        introPillBounds = coords.boundsInRoot()
                                    }
                                    .graphicsLayer {
                                        scaleX = introPillScale
                                        scaleY = introPillScale
                                    }
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(introPillFill)
                                    .border(1.dp, introPillBorder, RoundedCornerShape(999.dp))
                                    .clickable(
                                        interactionSource = introPillInteraction,
                                        indication = null
                                    ) {
                                        introPillBounceTrigger++
                                        seasonDropdownExpanded = false
                                        statusDropdownExpanded = false
                                        introSkipMenuExpanded = !introSkipMenuExpanded
                                    }
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(horizontal = 13.dp, vertical = 7.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.FastForward,
                                        contentDescription = null,
                                        tint = when {
                                            introSkipMenuExpanded -> ClotubeStudioTokens.SoftIce
                                            introSkipSeconds == 0 -> ClotubeStudioTokens.TextSecondary
                                            else -> ClotubeStudioTokens.CinemaCobalt
                                        },
                                        modifier = Modifier
                                            .size(14.dp)
                                            .symbolBounce(introPillBounceTrigger, peakScale = 1.22f, durationMs = 280)
                                    )
                                    Text(
                                        text = introPillLabel,
                                        color = if (introSkipMenuExpanded) Color.White else ClotubeStudioTokens.TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = "Configure Intro Skipper",
                                        tint = if (introSkipMenuExpanded) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextSecondary,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .graphicsLayer {
                                                transformOrigin = TransformOrigin.Center
                                                rotationZ = introChevronRotation
                                            }
                                    )
                                }
                            }

                            if (isWatchPartyHostActive || isGuestMode) {
                                PlayerTopRightChatButton()
                            }
                        }
                    }
                }
            }

        // 3. MAIN SPLIT VIEW
        item(key = "main_split_view") {
            var playerViewportHeightPx by remember { mutableIntStateOf(0) }
            val density = LocalDensity.current
            val targetAspectRatio = player?.videoAspectRatio
                ?.takeIf { it.isFinite() && it in 0.5f..3.0f }
                ?: (16f / 9f)
            val animatedAspectRatio by animateFloatAsState(
                targetValue = targetAspectRatio,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                label = "SeriesAdaptiveAspectRatio"
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                // LEFT COLUMN: Adaptive DAR Viewport + Active Episode Info
                Column(
                    modifier = Modifier
                        .weight(0.67f)
                ) {
                    BoxWithConstraints(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        val safeRatio = animatedAspectRatio.coerceIn(0.5f, 3.0f)
                        val viewportWidth = minOf(maxWidth, maxSeriesViewportHeight * safeRatio)
                        val viewportHeight = viewportWidth / safeRatio

                        Box(
                            modifier = Modifier
                                .width(viewportWidth)
                                .height(viewportHeight)
                                .onGloballyPositioned { coords ->
                                    viewportBounds = coords.boundsInRoot()
                                    playerViewportHeightPx = coords.size.height
                                }
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black)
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
                        val promptEpisode = activeEpisode
                        if ((pendingNextEpisodePrompt || isPlaybackDeferred) && promptEpisode != null) {
                            SeriesUpNextPromptOverlay(
                                seriesTitle = series.title,
                                targetEpisode = promptEpisode,
                                lastCompletedEpisode = completedPromptEpisode,
                                isSeriesFullyWatched = isSeriesCompletedPrompt,
                                isMinimized = isPlaybackDeferred,
                                accessToken = accessToken,
                                userEmail = userEmail,
                                onPlayNext = {
                                    pendingNextEpisodePrompt = false
                                    isPlaybackDeferred = false
                                    completedPromptEpisode = null
                                    isSeriesCompletedPrompt = false
                                    isDriveTimestampLoaded = true
                                    resolvedInitialSeekMs = 0L
                                    resolvedInitialDurationMs = promptEpisode.durationMs.coerceAtLeast(0L)
                                },
                                onBrowseEpisodes = {
                                    pendingNextEpisodePrompt = false
                                    isPlaybackDeferred = true
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            DesktopSeriesPlayerScreen(
                                player = player,
                                currentEpisode = activeEpisode ?: currentEpisode,
                                seriesTitle = series.title,
                                episodeTitle = activeEpisode?.title ?: "",
                                seasonNumber = activeEpisode?.seasonNumber ?: 1,
                                episodeNumber = activeEpisode?.episodeNumber ?: 1,
                                nextEpisodeTitle = nextEpisode?.title ?: "",
                                nextSeasonNumber = nextEpisode?.seasonNumber ?: 1,
                                nextEpisodeNumber = nextEpisode?.episodeNumber ?: 1,
                                initialSeekMs = resolvedInitialSeekMs,
                                initialDurationMs = resolvedInitialDurationMs,
                                isDriveTimestampLoaded = isDriveTimestampLoaded,
                                onInitialSeekApplied = null,
                                onProgressUpdate = { currentPos ->
                                    if (isGuestMode) return@DesktopSeriesPlayerScreen
                                    activeEpisode?.let { ep ->
                                        val p = player
                                        if (!isDriveTimestampLoaded) return@let
                                        if (p == null || !p.isTargetFrameReady) return@let
                                        if (p.boundMediaId.isNotEmpty() && p.boundMediaId != ep.id) return@let
                                        val effDur = p.totalDurationMs.takeIf { it > 0L } ?: ep.durationMs
                                        DesktopWatchHistoryManager.recordPlaybackProgress(
                                            email = userEmail,
                                            fileId = ep.id,
                                            title = ep.title,
                                            positionMs = currentPos,
                                            durationMs = effDur,
                                            isSeries = true,
                                            seriesId = series.id,
                                            seasonNumber = ep.seasonNumber,
                                            episodeNumber = ep.episodeNumber,
                                            allowZeroOverwrite = true
                                        )
                                        val isCompleted = effDur > 0L && currentPos >= (effDur * 0.90f)
                                        DesktopWatchHistorySync.pushHistoryAsync(force = isCompleted)
                                    }
                                },
                                isFullscreen = false,
                                onToggleFullscreen = onToggleFullscreen,
                                onNavigateBack = {
                                    isScreenExiting.set(true)
                                    saveActiveEpisodeProgress()
                                    activeEpisode?.let { ep ->
                                        latestOnActivePlayerChanged?.invoke(buildSeriesPipMeta(ep), null)
                                    }
                                    onBack()
                                },
                                onNextEpisode = handleNextEpisode,
                                onPreviousEpisode = handlePreviousEpisode,
                                hasNextEpisode = hasNextGlobal,
                                hasPreviousEpisode = hasPrevGlobal,
                                onEnterPip = if (latestOnEnterPip != null && activeEpisode != null && player != null) {
                                    {
                                        val ep = activeEpisode
                                        val p = player
                                        if (ep != null && p != null) {
                                            handedOffToPip = true
                                            latestOnEnterPip?.invoke(buildSeriesPipMeta(ep), p)
                                        }
                                    }
                                } else null,
                                isPlayerOwnedByPip = { candidate -> handedOffToPip || latestIsPlayerOwnedByPip(candidate) },
                                introSkipSeconds = introSkipSeconds,
                                isIntroAlreadyPassed = introAlreadyPassed,
                                onIntroPassed = handleIntroPassed,
                                accessToken = if (isGuestMode) "" else accessToken,
                                isGuestWatchParty = isGuestMode,
                                watchPartyActive = isWatchPartyHostActive,
                                watchPartyGuestCount = watchPartyGuestCount,
                                watchPartyContent = seriesWatchPartyMenuContent,
                                onWatchPartySeek = { targetMs ->
                                    watchPartySyncController?.sendSeek(targetMs, isFinal = true)
                                },
                                viewerNotificationState = viewerNotificationState,
                                modifier = Modifier.fillMaxSize()
                            )

                            SubtitleScaleOsdBadge(
                                scalePercent = subtitleScalePercent,
                                visible = showSubtitleScaleOsd,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 28.dp, end = 32.dp)
                            )
                        }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    activeEpisode?.let { ep ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "EPISODE ${ep.episodeNumber}",
                                color = ClotubeStudioTokens.SoftIce,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.4.sp,
                                style = ClotubeStudioTokens.TabularNumericStyle
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = ep.title,
                                    color = Color.White,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = ep.durationFormatted,
                                    color = ClotubeStudioTokens.TextSecondary,
                                    fontSize = 13.sp,
                                    style = ClotubeStudioTokens.TabularNumericStyle
                                )
                            }
                            if (ep.synopsis.isNotBlank()) {
                                Text(
                                    text = ep.synopsis,
                                    color = ClotubeStudioTokens.TextSecondary,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // RIGHT COLUMN: Liquid Glass Episode List & Anchored Season Dropdown Trigger
                val episodePanelHeight = with(density) {
                    if (playerViewportHeightPx > 0) {
                        playerViewportHeightPx.toDp().coerceAtLeast(360.dp)
                    } else {
                        460.dp
                    }
                }
                val panelGlass = LocalAmbientGlassConfig.current
                val panelShape = remember { RoundedCornerShape(18.dp) }
                val panelFillBrush = remember(panelGlass.glassAlpha) {
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF0E131F).copy(alpha = (panelGlass.glassAlpha * 0.80f).coerceIn(0.62f, 0.90f)),
                            Color(0xFF090D16).copy(alpha = (panelGlass.glassAlpha * 0.90f).coerceIn(0.72f, 0.94f))
                        )
                    )
                }
                val panelRimBrush = remember(panelGlass.tintColor, panelGlass.rimIntensity) {
                    Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.22f * panelGlass.rimIntensity),
                            Color.White.copy(alpha = 0.06f * panelGlass.rimIntensity),
                            ClotubeStudioTokens.SoftIce.copy(alpha = 0.16f * panelGlass.rimIntensity)
                        )
                    )
                }
                val panelSpecularWash = remember(panelGlass.tintColor) {
                    Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.06f),
                            Color.Transparent,
                            panelGlass.tintColor.copy(alpha = 0.06f)
                        )
                    )
                }
                val panelDividerBrush = remember {
                    Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color(0x28FFFFFF), Color.Transparent)
                    )
                }

                val isSeriesChatOpen = (isWatchPartyHostActive || isGuestMode) && WatchPartyChatManager.isDrawerOpen
                var episodesTrayExpanded by remember { mutableStateOf(false) }
                LaunchedEffect(isSeriesChatOpen) {
                    if (isSeriesChatOpen) episodesTrayExpanded = false
                }
                val seriesChatPresence by animateFloatAsState(
                    targetValue = if (isSeriesChatOpen) 1f else 0f,
                    animationSpec = FluidMotionKit.SilkSpring,
                    label = "series_docked_chat_presence"
                )
                val episodesTrayWeight by animateFloatAsState(
                    targetValue = when {
                        !isSeriesChatOpen -> 1f
                        episodesTrayExpanded -> 0.42f
                        else -> 0.001f
                    },
                    animationSpec = FluidMotionKit.SilkSpring,
                    label = "series_episodes_rail_weight"
                )
                val episodesHandleChevronRotation by animateFloatAsState(
                    targetValue = if (episodesTrayExpanded) 180f else 0f,
                    animationSpec = FluidMotionKit.SilkSpring,
                    label = "series_episodes_handle_chevron"
                )

                Column(
                    modifier = Modifier
                        .weight(0.33f)
                        .height(episodePanelHeight)
                        // Absorb nested scroll boundary deltas across both docked Chat and Episode List
                        .nestedScroll(episodeListScrollConnection)
                        // Consume mouse wheel events on Main pass after inner LazyColumn processes them
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    if (event.type == PointerEventType.Scroll) {
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            }
                        },
                    verticalArrangement = Arrangement.spacedBy(if (isSeriesChatOpen) 8.dp else 0.dp)
                ) {
                    if (isSeriesChatOpen || seriesChatPresence > 0.01f) {
                        val chatWeight = (1f - episodesTrayWeight).coerceAtLeast(0.001f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(if (isSeriesChatOpen) chatWeight else seriesChatPresence.coerceAtLeast(0.001f))
                        ) {
                            WatchPartyChatDrawer(
                                visible = isSeriesChatOpen,
                                isDocked = true,
                                showHostClosedModal = false,
                                hasActiveVideo = player != null,
                                topInset = 0.dp,
                                bottomInset = 0.dp,
                                currentMoviePosMsProvider = { player?.currentTimeMs },
                                onOpenHostPanel = { WatchPartyChatManager.isHostPanelOpen = true },
                                onClose = { WatchPartyChatManager.closeDrawer() },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    if (isSeriesChatOpen) {
                        // Compact collapsible handle mirroring Movies' "Movies in the Drive • Show Movies" bar.
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0x9910141E))
                                .border(0.5.dp, Color(0x1FFFFFFF), RoundedCornerShape(12.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { episodesTrayExpanded = !episodesTrayExpanded }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Episode List",
                                    color = Color(0xFFE2E8F0),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${seasonEpisodes.size}",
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
                                    text = if (episodesTrayExpanded) "Hide" else "Show Episodes",
                                    color = ClotubeStudioTokens.SoftIce,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowUp,
                                    contentDescription = if (episodesTrayExpanded) "Collapse Episode list" else "Expand Episode list",
                                    tint = ClotubeStudioTokens.SoftIce,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .graphicsLayer {
                                            transformOrigin = TransformOrigin.Center
                                            rotationZ = episodesHandleChevronRotation
                                        }
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(episodesTrayWeight.coerceAtLeast(0.001f))
                            .graphicsLayer {
                                val collapsed = isSeriesChatOpen && !episodesTrayExpanded
                                translationY = if (collapsed) 24.dp.toPx() else 0f
                                alpha = if (collapsed) 0f else 1f
                            }
                            .clip(panelShape)
                            .background(panelFillBrush)
                            .background(panelSpecularWash)
                            .border(1.dp, panelRimBrush, panelShape)
                    ) {
                        if (!isSeriesChatOpen || episodesTrayExpanded || episodesTrayWeight > 0.08f) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(if (isSeriesChatOpen) 10.dp else 16.dp)
                        ) {
                            if (!isSeriesChatOpen) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "EPISODE LIST",
                                        color = ClotubeStudioTokens.SoftIce,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.5.sp
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "${seasonEpisodes.size} episodes",
                                        color = Color.White,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = (-0.2).sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val rescanInteraction = remember { MutableInteractionSource() }
                                    val isRescanHovered by rescanInteraction.collectIsHoveredAsState()
                                    val rescanRotation = if (isRescanning) {
                                        val infiniteTransition = rememberInfiniteTransition(label = "series_rescan_spin")
                                        val angle by infiniteTransition.animateFloat(
                                            initialValue = 0f,
                                            targetValue = 360f,
                                            animationSpec = infiniteRepeatable(
                                                animation = tween(durationMillis = 850, easing = LinearEasing),
                                                repeatMode = RepeatMode.Restart
                                            ),
                                            label = "series_rescan_angle"
                                        )
                                        angle
                                    } else {
                                        0f
                                    }
                                    val rescanFill by animateColorAsState(
                                        targetValue = when {
                                            isRescanning -> Color(0x265B9BF8)
                                            isRescanHovered -> Color(0x21FFFFFF)
                                            else -> Color(0x14FFFFFF)
                                        },
                                        animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                                        label = "series_rescan_fill"
                                    )
                                    val rescanBorder by animateColorAsState(
                                        targetValue = when {
                                            isRescanning -> Color(0x705B9BF8)
                                            isRescanHovered -> Color(0x38FFFFFF)
                                            else -> Color(0x24FFFFFF)
                                        },
                                        animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                                        label = "series_rescan_border"
                                    )

                                    TooltipArea(
                                        delayMillis = 250,
                                        tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 20.dp)),
                                        tooltip = {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(7.dp))
                                                    .background(Color(0xEB0E1320))
                                                    .border(0.5.dp, Color(0x2EFFFFFF), RoundedCornerShape(7.dp))
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            ) {
                                                Text(
                                                    text = if (isRescanning) "Rescanning Drive..." else "Rescan series episodes",
                                                    color = Color(0xFFE2E8F0),
                                                    fontSize = 10.sp
                                                )
                                            }
                                        }
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .graphicsLayer { alpha = if (isRescanning) 0.8f else 1f }
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(rescanFill)
                                                .border(1.dp, rescanBorder, RoundedCornerShape(8.dp))
                                                .clickable(
                                                    enabled = !isRescanning,
                                                    interactionSource = rescanInteraction,
                                                    indication = null
                                                ) { triggerSeriesRescan() }
                                                .pointerHoverIcon(if (isRescanning) PointerIcon.Default else PointerIcon.Hand),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Refresh,
                                                contentDescription = "Rescan series episodes from Google Drive",
                                                tint = if (isRescanning) ClotubeStudioTokens.CinemaCobalt else ClotubeStudioTokens.SoftIce,
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .graphicsLayer { rotationZ = rescanRotation }
                                            )
                                        }
                                    }

                                    // Liquid Glass Season Selector Pill (anchors the root-layered LiquidGlassMorphContainer)
                                    val seasonPillInteraction = remember { MutableInteractionSource() }
                                    val isSeasonPillHovered by seasonPillInteraction.collectIsHoveredAsState()
                                    val isSeasonPillPressed by seasonPillInteraction.collectIsPressedAsState()
                                    val seasonPillScale by animateFloatAsState(
                                        targetValue = if (isSeasonPillPressed) 0.94f else 1f,
                                        animationSpec = FluidMotionKit.TactilePress,
                                        label = "season_pill_scale"
                                    )
                                    val seasonChevronRotation by animateFloatAsState(
                                        targetValue = if (seasonDropdownExpanded) 180f else 0f,
                                        animationSpec = FluidMotionKit.SilkSpring,
                                        label = "season_pill_chevron"
                                    )
                                    val seasonPillFill by animateColorAsState(
                                        targetValue = when {
                                            seasonDropdownExpanded -> Color(0x335B9BF8)
                                            isSeasonPillHovered -> Color(0x21FFFFFF)
                                            else -> Color(0x14FFFFFF)
                                        },
                                        animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                                        label = "season_pill_fill"
                                    )
                                    val seasonPillBorder by animateColorAsState(
                                        targetValue = when {
                                            seasonDropdownExpanded -> Color(0x7093C5FD)
                                            isSeasonPillHovered -> Color(0x38FFFFFF)
                                            else -> Color(0x24FFFFFF)
                                        },
                                        animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                                        label = "season_pill_border"
                                    )

                                    Box(
                                        modifier = Modifier
                                            .onGloballyPositioned { coords ->
                                                seasonPillBounds = coords.boundsInRoot()
                                            }
                                            .graphicsLayer {
                                                scaleX = seasonPillScale
                                                scaleY = seasonPillScale
                                            }
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(seasonPillFill)
                                            .border(1.dp, seasonPillBorder, RoundedCornerShape(999.dp))
                                            .clickable(
                                                interactionSource = seasonPillInteraction,
                                                indication = null
                                            ) {
                                                seasonPillBounceTrigger++
                                                introSkipMenuExpanded = false
                                                statusDropdownExpanded = false
                                                seasonDropdownExpanded = !seasonDropdownExpanded
                                            }
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .padding(horizontal = 12.dp, vertical = 7.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Text(
                                                text = currentSeason.title,
                                                color = if (seasonDropdownExpanded) Color.White else Color(0xFFE2E8F0),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                style = ClotubeStudioTokens.TabularNumericStyle
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = "Select Season",
                                                tint = if (seasonDropdownExpanded) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextSecondary,
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .symbolBounce(seasonPillBounceTrigger, peakScale = 1.18f, durationMs = 260)
                                                    .graphicsLayer {
                                                        transformOrigin = TransformOrigin.Center
                                                        rotationZ = seasonChevronRotation
                                                    }
                                            )
                                        }
                                    }
                                }
                            }

                            AnimatedVisibility(
                                visible = rescanStatusText != null,
                                enter = fadeIn(tween(180)) + expandVertically(tween(180)),
                                exit = fadeOut(tween(180)) + shrinkVertically(tween(180))
                            ) {
                                val status = rescanStatusText.orEmpty()
                                val statusColor = if (rescanStatusIsError) Color(0xFFF59E0B) else ClotubeStudioTokens.SoftIce
                                val statusBg = if (rescanStatusIsError) Color(0x1FF59E0B) else Color(0x1A5B9BF8)
                                val statusBorder = if (rescanStatusIsError) Color(0x47F59E0B) else Color(0x385B9BF8)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(statusBg)
                                        .border(0.5.dp, statusBorder, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = status,
                                        color = statusColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }
                            }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Subheader with Watched Progress & "Mark All Watched" Capsule Link
                        val seasonWatchedCount = seasonEpisodes.count { watchedEpisodeIds.contains(it.id) }
                        val areAllSeasonEpisodesWatched = seasonEpisodes.isNotEmpty() && seasonWatchedCount == seasonEpisodes.size
                        val markAllInteraction = remember { MutableInteractionSource() }
                        val isMarkAllHovered by markAllInteraction.collectIsHoveredAsState()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (areAllSeasonEpisodesWatched) Color(0xFF10B981) else ClotubeStudioTokens.CinemaCobalt)
                                )
                                Text(
                                    text = if (seasonEpisodes.isEmpty()) {
                                        "No episodes"
                                    } else if (seasonWatchedCount > 0) {
                                        "$seasonWatchedCount of ${seasonEpisodes.size} watched"
                                    } else {
                                        "${seasonEpisodes.size} episodes ready"
                                    },
                                    color = ClotubeStudioTokens.TextSecondary,
                                    fontSize = 11.sp,
                                    style = ClotubeStudioTokens.TabularNumericStyle
                                )
                            }
                            Text(
                                text = if (areAllSeasonEpisodesWatched) "Mark all unwatched" else "Mark all watched",
                                color = if (isMarkAllHovered) Color.White else ClotubeStudioTokens.SoftIce,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (isMarkAllHovered) Color(0x1F93C5FD) else Color.Transparent)
                                    .clickable(
                                        interactionSource = markAllInteraction,
                                        indication = null
                                    ) {
                                        if (isGuestMode) return@clickable
                                        val markWatched = !areAllSeasonEpisodesWatched
                                        val currentSeasonIds = seasonEpisodes.map { it.id }
                                        watchedEpisodeIds = if (markWatched) {
                                            watchedEpisodeIds + currentSeasonIds
                                        } else {
                                            watchedEpisodeIds - currentSeasonIds.toSet()
                                        }
                                        coroutineScope.launch {
                                            DesktopWatchHistoryManager.setSeasonEpisodesWatched(
                                                email = userEmail,
                                                episodes = seasonEpisodes,
                                                isWatched = markWatched,
                                                seriesId = series.id
                                            )
                                        }
                                    }
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(panelDividerBrush)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        }

                        // Direction-aware animated episode list when switching seasons
                        AnimatedContent(
                            targetState = selectedSeasonNumber,
                            transitionSpec = {
                                val movingForward = targetState >= initialState
                                val slidePx = 42
                                if (movingForward) {
                                    (slideInHorizontally(
                                        initialOffsetX = { slidePx },
                                        animationSpec = tween(260, easing = FluidMotionKit.CinemaDecel)
                                    ) + fadeIn(tween(240))) togetherWith (slideOutHorizontally(
                                        targetOffsetX = { -slidePx },
                                        animationSpec = tween(170, easing = FastOutLinearInEasing)
                                    ) + fadeOut(tween(140)))
                                } else {
                                    (slideInHorizontally(
                                        initialOffsetX = { -slidePx },
                                        animationSpec = tween(260, easing = FluidMotionKit.CinemaDecel)
                                    ) + fadeIn(tween(240))) togetherWith (slideOutHorizontally(
                                        targetOffsetX = { slidePx },
                                        animationSpec = tween(170, easing = FastOutLinearInEasing)
                                    ) + fadeOut(tween(140)))
                                } using SizeTransform(clip = true)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            label = "season_episode_list_transition"
                        ) { targetSeasonNum ->
                            val displayedEpisodes = series.seasons
                                .firstOrNull { it.seasonNumber == targetSeasonNum }
                                ?.episodes
                                .orEmpty()
                            val displayedListState = if (targetSeasonNum == selectedSeasonNumber) {
                                episodeListState
                            } else {
                                remember(targetSeasonNum) { LazyListState() }
                            }

                            LazyColumn(
                                state = displayedListState,
                                contentPadding = PaddingValues(vertical = 2.dp),
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(displayedEpisodes, key = { it.id }) { ep ->
                                    val isSelected = activeEpisode?.id == ep.id
                                    val isWatched = !isGuestMode && (watchedEpisodeIds.contains(ep.id) || DesktopWatchHistoryManager.isEpisodeWatched(userEmail, ep.id))

                                    val interactionSource = remember { MutableInteractionSource() }
                                    val isHovered by interactionSource.collectIsHoveredAsState()
                                    val isPressed by interactionSource.collectIsPressedAsState()
                                    var watchedToggleBounce by remember { mutableIntStateOf(0) }

                                    val cardScale by animateFloatAsState(
                                        targetValue = when {
                                            isPressed -> 0.982f
                                            isHovered -> 1.012f
                                            else -> 1.0f
                                        },
                                        animationSpec = if (isPressed) FluidMotionKit.TactilePress
                                                        else FluidMotionKit.SilkSpring,
                                        label = "episode_card_scale"
                                    )
                                    val cardBorderColor by animateColorAsState(
                                        targetValue = when {
                                            isSelected -> Color(0x6693C5FD)
                                            isHovered -> Color(0x2BFFFFFF)
                                            else -> Color(0x10FFFFFF)
                                        },
                                        animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                                        label = "episode_card_border"
                                    )
                                    val activeBarAlpha by animateFloatAsState(
                                        targetValue = if (isSelected) 1f else 0f,
                                        animationSpec = tween(durationMillis = 200, easing = FluidMotionKit.CinemaDecel),
                                        label = "episode_active_bar"
                                    )
                                    val epShape = remember { RoundedCornerShape(12.dp) }
                                    val epSelectedBrush = remember {
                                        Brush.linearGradient(
                                            colors = listOf(Color(0x335B9BF8), Color(0x1493C5FD))
                                        )
                                    }

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .scrollTransitionItem(
                                                listState = displayedListState,
                                                itemKey = ep.id,
                                                minScale = 0.97f,
                                                minAlpha = 0.65f,
                                                maxParallaxDp = 4f
                                            )
                                            .graphicsLayer {
                                                scaleX = cardScale
                                                scaleY = cardScale
                                                clip = false
                                            }
                                            .clip(epShape)
                                            .then(
                                                if (isSelected) {
                                                    Modifier.background(epSelectedBrush)
                                                } else {
                                                    Modifier.background(
                                                        if (isHovered) Color(0x1AFFFFFF) else Color(0x0BFFFFFF)
                                                    )
                                                }
                                            )
                                            .border(1.dp, cardBorderColor, epShape)
                                            .clickable(
                                                interactionSource = interactionSource,
                                                indication = null
                                            ) {
                                                switchToEpisode(ep)
                                            }
                                            .pointerHoverIcon(PointerIcon.Hand)
                                    ) {
                                        // Fixed-slot active indicator pill (zero horizontal layout shift)
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.CenterStart)
                                                .padding(start = 3.dp)
                                                .width(3.dp)
                                                .height(24.dp)
                                                .graphicsLayer { alpha = activeBarAlpha }
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(ClotubeStudioTokens.CinemaCobalt)
                                        )

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            // 16:9 Thumbnail Box
                                            Box(
                                                modifier = Modifier
                                                    .width(96.dp)
                                                    .height(54.dp)
                                                    .clip(RoundedCornerShape(9.dp))
                                                    .background(Color(0xFF161E2E))
                                                    .border(1.dp, Color(0x21FFFFFF), RoundedCornerShape(9.dp)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                            // Compute dedicated Google Drive frame fallback for this specific episode
                                            val episodeDriveThumb = remember(ep.id) {
                                                "https://drive.google.com/thumbnail?id=${ep.id}&sz=w800"
                                            }

                                            // Self-healing guard: reject empty URLs or URLs matching the main series poster
                                            val primaryEpisodeThumb = remember(ep.thumbnailUrl, seriesItem.thumbnailUrl) {
                                                ep.thumbnailUrl?.takeIf { url ->
                                                    url.isNotBlank() && 
                                                    url != seriesItem.thumbnailUrl && 
                                                    url != seriesItem.fallbackThumbnailUrl
                                                }
                                            }

                                            val thumbnail = rememberCanonicalArtwork(
                                                canonicalKey = DesktopCanonicalImageCache.heroKey(ep.id),
                                                candidateUrl = primaryEpisodeThumb ?: episodeDriveThumb,
                                                accessToken = accessToken,
                                                fallbackUrl = episodeDriveThumb
                                            )

                                            if (thumbnail != null) {
                                                Image(
                                                    bitmap = thumbnail,
                                                    contentDescription = ep.title,
                                                    contentScale = ContentScale.Crop,
                                                    filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(Color(0xFF141A26)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Movie,
                                                        contentDescription = null,
                                                        tint = Color(0xFF475569),
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                            }

                                            when {
                                                isSelected -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(Color.Black.copy(alpha = 0.45f)),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(26.dp)
                                                                .clip(CircleShape)
                                                                .background(Color(0xD90A0E17))
                                                                .border(1.dp, Color(0x33FFFFFF), CircleShape),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Rounded.PlayArrow,
                                                                contentDescription = "Playing",
                                                                tint = Color.White,
                                                                modifier = Modifier.size(15.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                isHovered -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(Color.Black.copy(alpha = 0.45f)),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(26.dp)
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
                                                isWatched -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(22.dp)
                                                            .clip(CircleShape)
                                                            .background(Color(0xD90A0E17))
                                                            .border(1.dp, Color(0x26FFFFFF), CircleShape),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Check,
                                                            contentDescription = "Watched",
                                                            tint = Color(0xFF10B981),
                                                            modifier = Modifier.size(13.dp)
                                                        )
                                                    }
                                                }
                                                else -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(22.dp)
                                                            .clip(CircleShape)
                                                            .background(Color(0xCC000000)),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Text(
                                                            text = "${ep.episodeNumber}",
                                                            color = ClotubeStudioTokens.TextSecondary,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            style = ClotubeStudioTokens.TabularNumericStyle
                                                        )
                                                    }
                                                }
                                            }

                                            // Thumbnail Progress Line
                                            val epProgressMs = remember(ep.id, userEmail, historyRev) {
                                                DesktopWatchHistoryManager.getPlaybackPosition(userEmail, ep.id)
                                            }
                                            val epProgressFraction = if (ep.durationMs > 0L) {
                                                (epProgressMs.toFloat() / ep.durationMs.toFloat()).coerceIn(0f, 1f)
                                            } else 0f
                                            if (epProgressFraction > 0f && !isWatched) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(2.5.dp)
                                                        .align(Alignment.BottomCenter)
                                                        .background(Color(0x331E2838))
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxHeight()
                                                            .fillMaxWidth(epProgressFraction)
                                                            .background(
                                                                Brush.horizontalGradient(
                                                                    listOf(Color(0xFF2563EB), ClotubeStudioTokens.CinemaCobalt)
                                                                )
                                                            )
                                                    )
                                                }
                                            }
                                        }

                                        // Episode Title & Runtime
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "EPISODE ${ep.episodeNumber}",
                                                color = ClotubeStudioTokens.SoftIce,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                letterSpacing = 1.4.sp,
                                                style = ClotubeStudioTokens.TabularNumericStyle
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = ep.title,
                                                color = if (isWatched && !isSelected) Color(0xFFCBD5E1).copy(alpha = 0.75f) else Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Text(
                                                    text = ep.durationFormatted,
                                                    color = ClotubeStudioTokens.TextSecondary,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    style = ClotubeStudioTokens.TabularNumericStyle
                                                )
                                                Text(
                                                    text = "•",
                                                    color = Color(0xFF475569),
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    text = "Direct Stream",
                                                    color = ClotubeStudioTokens.TextMuted,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }

                                        // Right End: Playing Indicator and Watched Toggle Button
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.GraphicEq,
                                                        contentDescription = "Playing",
                                                        tint = ClotubeStudioTokens.SoftIce,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }

                                                IconButton(
                                                    onClick = {
                                                        if (isGuestMode) return@IconButton
                                                        watchedToggleBounce++
                                                        val markWatched = !isWatched
                                                        watchedEpisodeIds = if (markWatched) {
                                                            watchedEpisodeIds + ep.id
                                                        } else {
                                                            watchedEpisodeIds - ep.id
                                                        }
                                                        coroutineScope.launch {
                                                            DesktopWatchHistoryManager.setEpisodeWatched(
                                                                email = userEmail,
                                                                fileId = ep.id,
                                                                isWatched = markWatched,
                                                                seriesId = series.id,
                                                                seasonNumber = ep.seasonNumber,
                                                                episodeNumber = ep.episodeNumber,
                                                                title = ep.title,
                                                                durationMs = ep.durationMs
                                                            )
                                                        }
                                                    },
                                                    modifier = Modifier
                                                        .size(28.dp)
                                                        .symbolBounce(watchedToggleBounce, peakScale = 1.24f, durationMs = 280)
                                                        .pointerHoverIcon(PointerIcon.Hand)
                                                ) {
                                                    if (isWatched) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.CheckCircle,
                                                            contentDescription = "Watched",
                                                            tint = Color(0xFF10B981),
                                                            modifier = Modifier.size(19.dp)
                                                        )
                                                    } else {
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

                        if (!isSeriesChatOpen) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(panelDividerBrush)
                        )
                        Spacer(modifier = Modifier.height(9.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudDone,
                                contentDescription = null,
                                tint = ClotubeStudioTokens.TextMuted,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Progress saved to profile",
                                color = ClotubeStudioTokens.TextMuted,
                                fontSize = 10.5.sp
                            )
                        }
                        }
                        }
                        }
                    }
                }
            }
        }

        // 4. "ABOUT THE SERIES" SECTION
        item(key = "about_the_series") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp)
            ) {
            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, thickness = 1.dp)
            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(0.6f)) {
                    Text(
                        text = "ABOUT THE SERIES",
                        color = ClotubeStudioTokens.SoftIce,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.6.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    if (series.tagline.isNotBlank()) {
                        Text(
                            text = series.tagline,
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.3).sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    Text(
                        text = series.synopsis.ifBlank { "No overview available for this series." },
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 13.sp,
                        lineHeight = 21.sp
                    )
                }

                Column(
                    modifier = Modifier.weight(0.35f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (series.creators.isNotBlank()) {
                        MetadataLine(label = "Creators", value = series.creators)
                    }
                    if (series.cast.isNotBlank()) {
                        MetadataLine(label = "Cast", value = series.cast)
                    }
                    if (series.genres.isNotBlank()) {
                        MetadataLine(label = "Genres", value = series.genres)
                    }
                }
            }
            }
        }
        }

        // Root-layered iOS 27 Liquid Glass Morph Season Dropdown (replaces native DropdownMenu)
        SeasonSelectorGlassDropdownOverlay(
            visible = seasonDropdownExpanded && !isFullscreen,
            seasons = series.seasons,
            selectedSeasonNumber = selectedSeasonNumber,
            anchorBoundsInRoot = seasonPillBounds,
            rootBoundsInRoot = seriesRootBounds,
            containerSizePx = seriesRootSize,
            onSelectSeason = { seasonNum ->
                selectedSeasonNumber = seasonNum
                seasonDropdownExpanded = false
            },
            onDismiss = { seasonDropdownExpanded = false },
            modifier = Modifier.zIndex(50f)
        )

        // Root-layered iOS 27 Liquid Glass Morph Intro Skipper Popover (replaces native DropdownMenu)
        IntroSkipperGlassDropdownOverlay(
            visible = introSkipMenuExpanded && !isFullscreen,
            introSkipSeconds = introSkipSeconds,
            anchorBoundsInRoot = introPillBounds,
            rootBoundsInRoot = seriesRootBounds,
            containerSizePx = seriesRootSize,
            onApplySeconds = { seconds ->
                DesktopSeriesSettingsManager.setIntroSkipSeconds(userEmail, series.id, seconds)
            },
            onResetDefault = {
                DesktopSeriesSettingsManager.resetIntroSkipSeconds(userEmail, series.id)
            },
            onDismiss = { introSkipMenuExpanded = false },
            modifier = Modifier.zIndex(50f)
        )

        // Root-layered iOS 27 Liquid Glass Morph Watch Status Popover (replaces native DropdownMenu)
        WatchStatusGlassDropdownOverlay(
            visible = statusDropdownExpanded && !isGuestMode && !isFullscreen,
            currentStatus = currentSeriesStatus,
            anchorBoundsInRoot = statusPillBounds,
            rootBoundsInRoot = seriesRootBounds,
            containerSizePx = seriesRootSize,
            onSelectStatus = { status ->
                statusDropdownExpanded = false
                coroutineScope.launch {
                    DesktopWatchlistManager.upsertEntry(
                        email = userEmail,
                        title = seriesItem.title,
                        mediaType = WatchlistMediaType.SERIES,
                        status = status,
                        driveId = seriesItem.id,
                        posterUrl = series.posterUrl.ifBlank { seriesItem.thumbnailUrl }
                    )
                    DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
                }
            },
            onRemoveFromWatchlist = {
                statusDropdownExpanded = false
                coroutineScope.launch {
                    val removed = DesktopWatchlistManager.removeMediaFromWatchlist(
                        email = userEmail,
                        title = seriesItem.title,
                        driveId = seriesItem.id
                    )
                    if (removed) {
                        DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
                    }
                }
            },
            onDismiss = { statusDropdownExpanded = false },
            modifier = Modifier.zIndex(50f)
        )
    }
}

@Composable
private fun WatchStatusGlassDropdownOverlay(
    visible: Boolean,
    currentStatus: WatchlistStatus?,
    anchorBoundsInRoot: Rect?,
    rootBoundsInRoot: Rect?,
    containerSizePx: IntSize,
    onSelectStatus: (WatchlistStatus) -> Unit,
    onRemoveFromWatchlist: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val retainState = remember { MutableTransitionState(false) }
    retainState.targetState = visible
    if (!retainState.currentState && !retainState.targetState) {
        return
    }

    val retainTransition = rememberTransition(retainState, label = "watch_status_scrim_transition")
    val scrimAlpha by retainTransition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 160, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 235, easing = FastOutLinearInEasing)
        },
        label = "watch_status_scrim_alpha"
    ) { isOpen -> if (isOpen) 1f else 0f }

    val density = LocalDensity.current
    val panelWidth = 232.dp
    val panelWidthPx = with(density) { panelWidth.toPx() }
    val edgeMarginPx = with(density) { 12.dp.toPx() }
    val gapPx = with(density) { 8.dp.toPx() }

    val rootOrigin = rootBoundsInRoot?.topLeft ?: Offset.Zero
    val hasValidAnchor = anchorBoundsInRoot != null && anchorBoundsInRoot.width > 1f && containerSizePx.width > 0

    val panelOffset: IntOffset
    val morphOrigin: TransformOrigin
    if (hasValidAnchor) {
        val localAnchor = anchorBoundsInRoot!!.translate(-rootOrigin.x, -rootOrigin.y)
        val maxLeft = (containerSizePx.width - panelWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val clampedLeft = localAnchor.left.coerceIn(edgeMarginPx, maxLeft)
        val maxTop = (containerSizePx.height - with(density) { 220.dp.toPx() }).coerceAtLeast(edgeMarginPx)
        val clampedTop = (localAnchor.bottom + gapPx).coerceIn(edgeMarginPx, maxTop)
        val anchorCenterX = (localAnchor.left + localAnchor.right) * 0.5f
        val pivotX = ((anchorCenterX - clampedLeft) / panelWidthPx.coerceAtLeast(1f)).coerceIn(0.16f, 0.84f)
        panelOffset = IntOffset(clampedLeft.roundToInt(), clampedTop.roundToInt())
        morphOrigin = TransformOrigin(pivotX, 0.0f)
    } else {
        panelOffset = IntOffset(with(density) { 200.dp.roundToPx() }, with(density) { 120.dp.roundToPx() })
        morphOrigin = TransformOrigin(0.28f, 0.0f)
    }

    val canRemoveFromWatchlist = currentStatus != null && currentStatus != WatchlistStatus.UNWATCHED
    val glassDividerBrush = remember {
        Brush.horizontalGradient(
            colors = listOf(Color.Transparent, Color(0x28FFFFFF), Color.Transparent)
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrimAlpha.coerceIn(0f, 1f) }
                .background(Color(0x2605070C))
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

        Box(
            modifier = if (hasValidAnchor) {
                Modifier.offset { panelOffset }
            } else {
                Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 120.dp, start = 200.dp)
            }
        ) {
            LiquidGlassMorphContainer(
                visible = visible,
                seedSize = 28.dp,
                targetCornerRadius = 16.dp,
                transformOrigin = morphOrigin,
                liftOffsetDp = 8f,
                animateOnMount = true,
                consumeClicksWhenVisible = true,
                modifier = Modifier.width(panelWidth)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                ) {
                    Text(
                        text = "SET WATCH STATUS",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 6.dp)
                    )

                    WatchlistStatus.selectableStatuses.forEachIndexed { index, status ->
                        val isSelected = currentStatus == status
                        val rowInteraction = remember { MutableInteractionSource() }
                        val rowHovered by rowInteraction.collectIsHoveredAsState()
                        val rowPressed by rowInteraction.collectIsPressedAsState()

                        val itemAlpha = remember { Animatable(0f) }
                        val itemSlideY = remember { Animatable(-6f) }

                        LaunchedEffect(visible) {
                            if (visible) {
                                itemAlpha.snapTo(0f)
                                itemSlideY.snapTo(-6f)
                                delay(index * 22L)
                                launch {
                                    itemAlpha.animateTo(
                                        1f,
                                        tween(durationMillis = 160, easing = FluidMotionKit.CinemaDecel)
                                    )
                                }
                                itemSlideY.animateTo(0f, FluidMotionKit.SilkSpring)
                            }
                        }

                        val rowScale by animateFloatAsState(
                            targetValue = if (rowPressed) 0.96f else 1f,
                            animationSpec = FluidMotionKit.TactilePress,
                            label = "series_status_row_scale"
                        )
                        val (statusIcon, accentColor, selectedTextColor) = when (status) {
                            WatchlistStatus.WATCHED -> Triple(
                                Icons.Rounded.CheckCircle,
                                Color(0xFF10B981),
                                Color(0xFF6EE7B7)
                            )
                            WatchlistStatus.WATCH_LATER -> Triple(
                                Icons.Rounded.Bookmark,
                                ClotubeStudioTokens.CinemaCobalt,
                                ClotubeStudioTokens.SoftIce
                            )
                            WatchlistStatus.REWATCH -> Triple(
                                Icons.Rounded.Replay,
                                Color(0xFF3B82F6),
                                ClotubeStudioTokens.SoftIce
                            )
                            WatchlistStatus.UNWATCHED -> Triple(
                                Icons.Rounded.BookmarkBorder,
                                ClotubeStudioTokens.TextSecondary,
                                ClotubeStudioTokens.TextPrimary
                            )
                        }
                        val rowFill by animateColorAsState(
                            targetValue = when {
                                isSelected && rowHovered -> accentColor.copy(alpha = 0.22f)
                                isSelected -> accentColor.copy(alpha = 0.14f)
                                rowHovered -> Color(0x18FFFFFF)
                                else -> Color.Transparent
                            },
                            animationSpec = tween(durationMillis = 140, easing = FluidMotionKit.CinemaDecel),
                            label = "series_status_row_fill"
                        )
                        val rowBorder by animateColorAsState(
                            targetValue = when {
                                isSelected && rowHovered -> accentColor.copy(alpha = 0.56f)
                                isSelected -> accentColor.copy(alpha = 0.40f)
                                rowHovered -> Color(0x28FFFFFF)
                                else -> Color.Transparent
                            },
                            animationSpec = tween(durationMillis = 140, easing = FluidMotionKit.CinemaDecel),
                            label = "series_status_row_border"
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 1.5.dp)
                                .graphicsLayer {
                                    alpha = itemAlpha.value
                                    translationY = itemSlideY.value
                                    scaleX = rowScale
                                    scaleY = rowScale
                                }
                                .clip(RoundedCornerShape(10.dp))
                                .background(rowFill)
                                .border(1.dp, rowBorder, RoundedCornerShape(10.dp))
                                .clickable(
                                    interactionSource = rowInteraction,
                                    indication = null
                                ) { onSelectStatus(status) }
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
                                            imageVector = statusIcon,
                                            contentDescription = status.label,
                                            tint = if (isSelected) selectedTextColor else accentColor,
                                            modifier = Modifier.size(13.5.dp)
                                        )
                                    }
                                    Text(
                                        text = status.label,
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

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp, horizontal = 12.dp)
                            .height(1.dp)
                            .background(glassDividerBrush)
                    )

                    val removeInteraction = remember { MutableInteractionSource() }
                    val removeHovered by removeInteraction.collectIsHoveredAsState()
                    val removePressed by removeInteraction.collectIsPressedAsState()
                    val removeAlpha = remember { Animatable(0f) }
                    val removeSlideY = remember { Animatable(-6f) }

                    LaunchedEffect(visible) {
                        if (visible) {
                            removeAlpha.snapTo(0f)
                            removeSlideY.snapTo(-6f)
                            delay(WatchlistStatus.selectableStatuses.size * 22L)
                            launch {
                                removeAlpha.animateTo(
                                    1f,
                                    tween(durationMillis = 160, easing = FluidMotionKit.CinemaDecel)
                                )
                            }
                            removeSlideY.animateTo(0f, FluidMotionKit.SilkSpring)
                        }
                    }

                    val removeScale by animateFloatAsState(
                        targetValue = if (canRemoveFromWatchlist && removePressed) 0.96f else 1f,
                        animationSpec = FluidMotionKit.TactilePress,
                        label = "series_status_remove_scale"
                    )
                    val removeFill by animateColorAsState(
                        targetValue = if (canRemoveFromWatchlist && removeHovered) Color(0x24E11D48) else Color.Transparent,
                        animationSpec = tween(durationMillis = 140, easing = FluidMotionKit.CinemaDecel),
                        label = "series_status_remove_fill"
                    )
                    val removeBorder by animateColorAsState(
                        targetValue = if (canRemoveFromWatchlist && removeHovered) Color(0x4DFB7185) else Color.Transparent,
                        animationSpec = tween(durationMillis = 140, easing = FluidMotionKit.CinemaDecel),
                        label = "series_status_remove_border"
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                            .graphicsLayer {
                                alpha = removeAlpha.value
                                translationY = removeSlideY.value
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
                            ) { onRemoveFromWatchlist() }
                            .then(
                                if (canRemoveFromWatchlist) Modifier.pointerHoverIcon(PointerIcon.Hand)
                                else Modifier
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
                                    .background(if (canRemoveFromWatchlist) Color(0x1CE11D48) else Color(0x0DFFFFFF))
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

@Composable
private fun IntroSkipperGlassDropdownOverlay(
    visible: Boolean,
    introSkipSeconds: Int,
    anchorBoundsInRoot: Rect?,
    rootBoundsInRoot: Rect?,
    containerSizePx: IntSize,
    onApplySeconds: (Int) -> Unit,
    onResetDefault: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val retainState = remember { MutableTransitionState(false) }
    retainState.targetState = visible
    var customSecondsInput by remember { mutableStateOf(introSkipSeconds.toString()) }
    var openBounceTrigger by remember { mutableIntStateOf(0) }
    var resetBounceTrigger by remember { mutableIntStateOf(0) }
    var applyBounceTrigger by remember { mutableIntStateOf(0) }
    var isInputFocused by remember { mutableStateOf(false) }

    LaunchedEffect(visible, introSkipSeconds) {
        if (visible) {
            customSecondsInput = introSkipSeconds.toString()
        }
    }
    LaunchedEffect(visible) {
        if (visible) {
            openBounceTrigger++
        }
    }

    if (!retainState.currentState && !retainState.targetState) {
        return
    }

    val retainTransition = rememberTransition(retainState, label = "intro_skip_scrim_transition")
    val scrimAlpha by retainTransition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 160, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 235, easing = FastOutLinearInEasing)
        },
        label = "intro_skip_scrim_alpha"
    ) { isOpen -> if (isOpen) 1f else 0f }

    val applyCustomSeconds: () -> Unit = {
        val parsed = customSecondsInput.toIntOrNull() ?: introSkipSeconds
        val clamped = parsed.coerceIn(
            DesktopSeriesSettingsManager.MIN_INTRO_SKIP_SECONDS,
            DesktopSeriesSettingsManager.MAX_INTRO_SKIP_SECONDS
        )
        onApplySeconds(clamped)
        customSecondsInput = clamped.toString()
        applyBounceTrigger++
    }

    val density = LocalDensity.current
    val panelWidth = 328.dp
    val panelWidthPx = with(density) { panelWidth.toPx() }
    val edgeMarginPx = with(density) { 12.dp.toPx() }
    val gapPx = with(density) { 10.dp.toPx() }

    val rootOrigin = rootBoundsInRoot?.topLeft ?: Offset.Zero
    val hasValidAnchor = anchorBoundsInRoot != null && anchorBoundsInRoot.width > 1f && containerSizePx.width > 0

    val panelOffset: IntOffset
    val morphOrigin: TransformOrigin
    if (hasValidAnchor) {
        val localAnchor = anchorBoundsInRoot!!.translate(-rootOrigin.x, -rootOrigin.y)
        val maxLeft = (containerSizePx.width - panelWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val clampedLeft = (localAnchor.right - panelWidthPx).coerceIn(edgeMarginPx, maxLeft)
        val maxTop = (containerSizePx.height - with(density) { 260.dp.toPx() }).coerceAtLeast(edgeMarginPx)
        val clampedTop = (localAnchor.bottom + gapPx).coerceIn(edgeMarginPx, maxTop)
        val anchorCenterX = (localAnchor.left + localAnchor.right) * 0.5f
        val pivotX = ((anchorCenterX - clampedLeft) / panelWidthPx.coerceAtLeast(1f)).coerceIn(0.20f, 0.90f)
        panelOffset = IntOffset(clampedLeft.roundToInt(), clampedTop.roundToInt())
        morphOrigin = TransformOrigin(pivotX, 0.0f)
    } else {
        panelOffset = IntOffset(0, with(density) { 120.dp.roundToPx() })
        morphOrigin = TransformOrigin(0.84f, 0.0f)
    }

    val glassBadgeRim = remember {
        Brush.verticalGradient(
            colors = listOf(Color(0x52FFFFFF), Color(0x14FFFFFF), Color(0x3D5B9BF8))
        )
    }
    val glassDividerBrush = remember {
        Brush.horizontalGradient(
            colors = listOf(Color.Transparent, Color(0x28FFFFFF), Color.Transparent)
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrimAlpha.coerceIn(0f, 1f) }
                .background(Color(0x2E05070C))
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

        Box(
            modifier = if (hasValidAnchor) {
                Modifier.offset { panelOffset }
            } else {
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 120.dp, end = 28.dp)
            }
        ) {
            LiquidGlassMorphContainer(
                visible = visible,
                seedSize = 30.dp,
                targetCornerRadius = 18.dp,
                transformOrigin = morphOrigin,
                liftOffsetDp = 10f,
                animateOnMount = true,
                consumeClicksWhenVisible = true,
                modifier = Modifier.width(panelWidth)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(Color(0x385B9BF8), Color(0x1493C5FD))
                                        )
                                    )
                                    .border(1.dp, glassBadgeRim, RoundedCornerShape(10.dp))
                                    .symbolBounce(openBounceTrigger, peakScale = 1.16f, durationMs = 340),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FastForward,
                                    contentDescription = null,
                                    tint = ClotubeStudioTokens.SoftIce,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = "Intro Skipper",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = (-0.2).sp
                                )
                                Text(
                                    text = "Skip prompt duration at episode start",
                                    color = ClotubeStudioTokens.TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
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
                            label = "intro_close_scale"
                        )
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .graphicsLayer {
                                    scaleX = closeScale
                                    scaleY = closeScale
                                }
                                .clip(CircleShape)
                                .background(if (isCloseHovered) Color(0x26FFFFFF) else Color(0x12FFFFFF))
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
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(glassDividerBrush)
                    )

                    // Preset glass pills
                    val presetRows = remember {
                        listOf(
                            listOf(0, 30, 45, 60),
                            listOf(85, 90, 120)
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        presetRows.forEach { rowPresets ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                rowPresets.forEach { presetSeconds ->
                                    val isActive = introSkipSeconds == presetSeconds
                                    val chipInteraction = remember(presetSeconds) { MutableInteractionSource() }
                                    val isChipHovered by chipInteraction.collectIsHoveredAsState()
                                    val isChipPressed by chipInteraction.collectIsPressedAsState()
                                    val chipScale by animateFloatAsState(
                                        targetValue = if (isChipPressed) 0.93f else 1f,
                                        animationSpec = FluidMotionKit.TactilePress,
                                        label = "intro_preset_scale_$presetSeconds"
                                    )
                                    val chipLabel = if (presetSeconds == 0) "Off" else "${presetSeconds}s"
                                    val chipShape = remember { RoundedCornerShape(10.dp) }

                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .graphicsLayer {
                                                scaleX = chipScale
                                                scaleY = chipScale
                                            }
                                            .clip(chipShape)
                                            .background(
                                                when {
                                                    isActive -> Color(0x305B9BF8)
                                                    isChipHovered -> Color(0x1EFFFFFF)
                                                    else -> Color(0x0EFFFFFF)
                                                }
                                            )
                                            .border(
                                                width = 1.dp,
                                                color = when {
                                                    isActive -> Color(0x7093C5FD)
                                                    isChipHovered -> Color(0x2BFFFFFF)
                                                    else -> Color(0x16FFFFFF)
                                                },
                                                shape = chipShape
                                            )
                                            .clickable(
                                                interactionSource = chipInteraction,
                                                indication = null
                                            ) {
                                                onApplySeconds(presetSeconds)
                                                customSecondsInput = presetSeconds.toString()
                                            }
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .padding(vertical = 7.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = chipLabel,
                                            color = when {
                                                isActive -> Color.White
                                                isChipHovered -> Color(0xFFE2E8F0)
                                                else -> ClotubeStudioTokens.TextSecondary
                                            },
                                            fontSize = 11.5.sp,
                                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                            style = ClotubeStudioTokens.TabularNumericStyle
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
                            .background(glassDividerBrush)
                    )

                    // Custom duration glass row: -5s, glass input well, +5s, StudioWhite Apply pill
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        val stepValue: (Int) -> Unit = { delta ->
                            val base = customSecondsInput.toIntOrNull() ?: introSkipSeconds
                            val next = (base + delta).coerceIn(
                                DesktopSeriesSettingsManager.MIN_INTRO_SKIP_SECONDS,
                                DesktopSeriesSettingsManager.MAX_INTRO_SKIP_SECONDS
                            )
                            customSecondsInput = next.toString()
                        }

                        listOf(-5 to "-5s", 5 to "+5s").forEachIndexed { idx, (delta, label) ->
                            val stepInteraction = remember(delta) { MutableInteractionSource() }
                            val isStepHovered by stepInteraction.collectIsHoveredAsState()
                            val isStepPressed by stepInteraction.collectIsPressedAsState()
                            val stepScale by animateFloatAsState(
                                targetValue = if (isStepPressed) 0.92f else 1f,
                                animationSpec = FluidMotionKit.TactilePress,
                                label = "intro_step_scale_$delta"
                            )
                            val stepChip: @Composable () -> Unit = {
                                Box(
                                    modifier = Modifier
                                        .height(34.dp)
                                        .graphicsLayer {
                                            scaleX = stepScale
                                            scaleY = stepScale
                                        }
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isStepHovered) Color(0x1EFFFFFF) else Color(0x0EFFFFFF))
                                        .border(1.dp, if (isStepHovered) Color(0x2BFFFFFF) else Color(0x16FFFFFF), RoundedCornerShape(10.dp))
                                        .clickable(
                                            interactionSource = stepInteraction,
                                            indication = null
                                        ) { stepValue(delta) }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        color = ClotubeStudioTokens.TextPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }
                            }
                            if (idx == 0) {
                                stepChip()
                                val inputBorderColor by animateColorAsState(
                                    targetValue = if (isInputFocused) ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.78f) else Color(0x24FFFFFF),
                                    animationSpec = tween(durationMillis = 160, easing = FluidMotionKit.CinemaDecel),
                                    label = "intro_input_border"
                                )
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isInputFocused) Color(0xA6080C15) else Color(0x73060A11))
                                        .border(1.dp, inputBorderColor, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    BasicTextField(
                                        value = customSecondsInput,
                                        onValueChange = { raw ->
                                            customSecondsInput = raw.filter { it.isDigit() }.take(3)
                                        },
                                        singleLine = true,
                                        textStyle = ClotubeStudioTokens.TabularNumericStyle.merge(
                                            TextStyle(
                                                color = ClotubeStudioTokens.TextPrimary,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                textAlign = TextAlign.Start
                                            )
                                        ),
                                        cursorBrush = SolidColor(ClotubeStudioTokens.CinemaCobalt),
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Number,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = { applyCustomSeconds() }
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .onFocusChanged { isInputFocused = it.isFocused }
                                    )
                                    Text(
                                        text = "s",
                                        color = ClotubeStudioTokens.TextMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            } else {
                                stepChip()
                            }
                        }

                        val applyInteraction = remember { MutableInteractionSource() }
                        val isApplyHovered by applyInteraction.collectIsHoveredAsState()
                        val isApplyPressed by applyInteraction.collectIsPressedAsState()
                        val applyScale by animateFloatAsState(
                            targetValue = when {
                                isApplyPressed -> 0.93f
                                isApplyHovered -> 1.04f
                                else -> 1f
                            },
                            animationSpec = if (isApplyPressed) FluidMotionKit.TactilePress else FluidMotionKit.SilkSpring,
                            label = "intro_apply_scale"
                        )
                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .graphicsLayer {
                                    scaleX = applyScale
                                    scaleY = applyScale
                                }
                                .symbolBounce(applyBounceTrigger, peakScale = 1.09f, durationMs = 260)
                                .clip(RoundedCornerShape(999.dp))
                                .background(ClotubeStudioTokens.StudioWhite)
                                .clickable(
                                    interactionSource = applyInteraction,
                                    indication = null
                                ) { applyCustomSeconds() }
                                .pointerHoverIcon(PointerIcon.Hand)
                                .padding(horizontal = 15.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Apply",
                                color = ClotubeStudioTokens.StudioWhiteInk,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(glassDividerBrush)
                    )

                    // Footer: Reset to default (85s)
                    val resetInteraction = remember { MutableInteractionSource() }
                    val isResetHovered by resetInteraction.collectIsHoveredAsState()
                    val isResetPressed by resetInteraction.collectIsPressedAsState()
                    val resetScale by animateFloatAsState(
                        targetValue = if (isResetPressed) 0.97f else 1f,
                        animationSpec = FluidMotionKit.TactilePress,
                        label = "intro_reset_scale"
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                scaleX = resetScale
                                scaleY = resetScale
                            }
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isResetHovered) Color(0x16FFFFFF) else Color.Transparent)
                            .clickable(
                                interactionSource = resetInteraction,
                                indication = null
                            ) {
                                resetBounceTrigger++
                                onResetDefault()
                                customSecondsInput = DesktopSeriesSettingsManager.DEFAULT_INTRO_SKIP_SECONDS.toString()
                            }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Reset to default (${DesktopSeriesSettingsManager.DEFAULT_INTRO_SKIP_SECONDS}s)",
                            color = if (isResetHovered) Color.White else ClotubeStudioTokens.TextSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = "Reset",
                            tint = if (isResetHovered) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextSecondary,
                            modifier = Modifier
                                .size(15.dp)
                                .symbolBounce(resetBounceTrigger, peakScale = 1.24f, durationMs = 280)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SeasonSelectorGlassDropdownOverlay(
    visible: Boolean,
    seasons: List<DesktopSeason>,
    selectedSeasonNumber: Int,
    anchorBoundsInRoot: Rect?,
    rootBoundsInRoot: Rect?,
    containerSizePx: IntSize,
    onSelectSeason: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val retainState = remember { MutableTransitionState(false) }
    retainState.targetState = visible
    if (!retainState.currentState && !retainState.targetState) {
        return
    }

    val retainTransition = rememberTransition(retainState, label = "season_dropdown_scrim_transition")
    val scrimAlpha by retainTransition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 160, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 235, easing = FastOutLinearInEasing)
        },
        label = "season_dropdown_scrim_alpha"
    ) { isOpen -> if (isOpen) 1f else 0f }

    val density = LocalDensity.current
    val menuWidth = 224.dp
    val menuWidthPx = with(density) { menuWidth.toPx() }
    val edgeMarginPx = with(density) { 12.dp.toPx() }
    val gapPx = with(density) { 8.dp.toPx() }

    val rootOrigin = rootBoundsInRoot?.topLeft ?: Offset.Zero
    val hasValidAnchor = anchorBoundsInRoot != null && anchorBoundsInRoot.width > 1f && containerSizePx.width > 0

    val menuOffset: IntOffset
    val morphOrigin: TransformOrigin
    if (hasValidAnchor) {
        val localAnchor = anchorBoundsInRoot!!.translate(-rootOrigin.x, -rootOrigin.y)
        val maxLeft = (containerSizePx.width - menuWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val clampedLeft = (localAnchor.right - menuWidthPx).coerceIn(edgeMarginPx, maxLeft)
        val maxTop = (containerSizePx.height - with(density) { 180.dp.toPx() }).coerceAtLeast(edgeMarginPx)
        val clampedTop = (localAnchor.bottom + gapPx).coerceIn(edgeMarginPx, maxTop)
        val anchorCenterX = (localAnchor.left + localAnchor.right) * 0.5f
        val pivotX = ((anchorCenterX - clampedLeft) / menuWidthPx.coerceAtLeast(1f)).coerceIn(0.20f, 0.90f)
        menuOffset = IntOffset(clampedLeft.roundToInt(), clampedTop.roundToInt())
        morphOrigin = TransformOrigin(pivotX, 0.0f)
    } else {
        menuOffset = IntOffset(0, with(density) { 120.dp.roundToPx() })
        morphOrigin = TransformOrigin(0.82f, 0.0f)
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Subtle transparent click-catcher dismiss layer (only intercepts while open)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrimAlpha.coerceIn(0f, 1f) }
                .background(Color(0x2405070C))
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

        Box(
            modifier = if (hasValidAnchor) {
                Modifier.offset { menuOffset }
            } else {
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 120.dp, end = 28.dp)
            }
        ) {
            LiquidGlassMorphContainer(
                visible = visible,
                seedSize = 28.dp,
                targetCornerRadius = 16.dp,
                transformOrigin = morphOrigin,
                liftOffsetDp = 10f,
                animateOnMount = true,
                consumeClicksWhenVisible = true,
                modifier = Modifier.width(menuWidth)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    seasons.forEach { season ->
                        val isCurrent = season.seasonNumber == selectedSeasonNumber
                        val rowInteraction = remember { MutableInteractionSource() }
                        val isRowHovered by rowInteraction.collectIsHoveredAsState()
                        val isRowPressed by rowInteraction.collectIsPressedAsState()
                        val rowScale by animateFloatAsState(
                            targetValue = if (isRowPressed) 0.96f else 1f,
                            animationSpec = FluidMotionKit.TactilePress,
                            label = "season_item_scale"
                        )
                        val rowShape = remember { RoundedCornerShape(10.dp) }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    scaleX = rowScale
                                    scaleY = rowScale
                                }
                                .clip(rowShape)
                                .background(
                                    when {
                                        isCurrent -> Color(0x2E5B9BF8)
                                        isRowHovered -> Color(0x18FFFFFF)
                                        else -> Color.Transparent
                                    }
                                )
                                .border(
                                    width = 1.dp,
                                    color = when {
                                        isCurrent -> Color(0x4D93C5FD)
                                        isRowHovered -> Color(0x1AFFFFFF)
                                        else -> Color.Transparent
                                    },
                                    shape = rowShape
                                )
                                .clickable(
                                    interactionSource = rowInteraction,
                                    indication = null
                                ) { onSelectSeason(season.seasonNumber) }
                                .pointerHoverIcon(PointerIcon.Hand)
                                .padding(horizontal = 11.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = season.title,
                                    color = if (isCurrent) Color.White else Color(0xFFE2E8F0),
                                    fontSize = 12.5.sp,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = ClotubeStudioTokens.TabularNumericStyle
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (isCurrent) Color(0x2E5B9BF8) else Color(0x12FFFFFF))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "${season.episodes.size} eps",
                                        color = if (isCurrent) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextMuted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }
                            }

                            if (isCurrent) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Selected",
                                    tint = ClotubeStudioTokens.SoftIce,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimatedEqualizerBars(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    barColor: Color = ClotubeStudioTokens.CinemaCobalt
) {
    PacedEqualizerBars(
        isPlaying = isPlaying,
        modifier = modifier,
        barColor = barColor
    )
}

private fun registerSeriesOfficialArtwork(series: DesktopSeries) {
    val seriesArt = series.backdropUrl.ifBlank { series.posterUrl }
    if (DesktopCanonicalImageCache.classifyProvenance(seriesArt) == ArtworkProvenance.OFFICIAL_CATALOG) {
        DesktopCanonicalImageCache.registerOfficialArtworkUrl(
            canonicalKey = DesktopCanonicalImageCache.seriesPosterKey(series.id),
            officialUrl = seriesArt
        )
        HeroSlotStateMachine.enrichContinueWatchingInPlace(
            mediaId = "",
            seriesId = series.id,
            officialArtworkUrl = seriesArt,
            resolvedSeriesTitle = series.title
        )
    }
    for (season in series.seasons) {
        for (ep in season.episodes) {
            val epArt = ep.thumbnailUrl
            if (DesktopCanonicalImageCache.classifyProvenance(epArt) == ArtworkProvenance.OFFICIAL_CATALOG) {
                DesktopCanonicalImageCache.registerOfficialArtworkUrl(
                    canonicalKey = DesktopCanonicalImageCache.heroKey(ep.id),
                    officialUrl = epArt,
                    linkedMediaId = ep.id
                )
                HeroSlotStateMachine.enrichContinueWatchingInPlace(
                    mediaId = ep.id,
                    seriesId = series.id,
                    officialArtworkUrl = epArt,
                    resolvedSeriesTitle = series.title,
                    resolvedEpisodeTitle = ep.title
                )
            }
        }
    }
}

@Composable
private fun rememberDriveThumbnail(url: String?, accessToken: String = "", userEmail: String = ""): ImageBitmap? {
    val effectiveUrl = url.orEmpty()
    val canonicalKey = "drive_thumb_${effectiveUrl.substringBefore('?')}"
    return rememberCanonicalArtwork(
        canonicalKey = canonicalKey,
        candidateUrl = effectiveUrl,
        accessToken = accessToken
    )
}

@Composable
private fun MetadataLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = Color(0xFF64748B), fontSize = 12.sp)
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = value,
            color = Color(0xFFCBD5E1),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f, fill = false),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private data class SeriesEntryResolution(
    val targetEpisode: DesktopEpisode?,
    val showPlayNextPrompt: Boolean,
    val lastCompletedEpisode: DesktopEpisode? = null,
    val isSeriesFullyWatched: Boolean = false
)

private fun resolveSeriesEntryTarget(
    series: DesktopSeries?,
    userEmail: String,
    seriesId: String,
    explicitEpisodeId: String?
): SeriesEntryResolution {
    if (series == null) return SeriesEntryResolution(null, false)
    val sortedEpisodes = series.seasons
        .flatMap { it.episodes }
        .sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber }))
    if (sortedEpisodes.isEmpty()) return SeriesEntryResolution(null, false)

    if (!explicitEpisodeId.isNullOrBlank()) {
        val explicit = sortedEpisodes.find { it.id == explicitEpisodeId }
        if (explicit != null) return SeriesEntryResolution(explicit, false)
    }

    val resumeState = DesktopWatchHistoryManager.getSeriesResumeState(userEmail, seriesId)
    if (resumeState != null) {
        val resumeEp = sortedEpisodes.find { it.id == resumeState.lastEpisodeId }
        if (resumeEp != null && !DesktopWatchHistoryManager.isEpisodeWatched(userEmail, resumeEp.id)) {
            if (resumeState.positionMs >= 1500L) return SeriesEntryResolution(resumeEp, false)
            val prevCompleted = sortedEpisodes
                .filter { DesktopWatchHistoryManager.isEpisodeWatched(userEmail, it.id) }
                .maxByOrNull { DesktopWatchHistoryManager.getEpisodeTimestamp(userEmail, it.id) }
            return SeriesEntryResolution(resumeEp, true, prevCompleted)
        }
    }

    val watchedSet = DesktopWatchHistoryManager.getWatchedEpisodeIds(userEmail)
    val watchedEpisodes = sortedEpisodes.filter {
        it.id in watchedSet || DesktopWatchHistoryManager.isEpisodeWatched(userEmail, it.id)
    }
    if (watchedEpisodes.isEmpty()) return SeriesEntryResolution(sortedEpisodes.first(), false)

    val mostRecentWatched = watchedEpisodes
        .filter { DesktopWatchHistoryManager.getEpisodeTimestamp(userEmail, it.id) > 0L }
        .maxByOrNull { DesktopWatchHistoryManager.getEpisodeTimestamp(userEmail, it.id) }
        ?: watchedEpisodes.last()

    val anchorIdx = sortedEpisodes.indexOfFirst { it.id == mostRecentWatched.id }.coerceAtLeast(0)
    val nextUnwatched = sortedEpisodes.drop(anchorIdx + 1)
        .firstOrNull { it.id !in watchedSet && !DesktopWatchHistoryManager.isEpisodeWatched(userEmail, it.id) }
        ?: sortedEpisodes.firstOrNull { it.id !in watchedSet && !DesktopWatchHistoryManager.isEpisodeWatched(userEmail, it.id) }

    return if (nextUnwatched != null) {
        SeriesEntryResolution(nextUnwatched, true, mostRecentWatched, false)
    } else {
        SeriesEntryResolution(sortedEpisodes.first(), true, mostRecentWatched, true)
    }
}

@Composable
private fun SeriesUpNextPromptOverlay(
    seriesTitle: String,
    targetEpisode: DesktopEpisode,
    lastCompletedEpisode: DesktopEpisode?,
    isSeriesFullyWatched: Boolean,
    isMinimized: Boolean,
    accessToken: String,
    userEmail: String,
    onPlayNext: () -> Unit,
    onBrowseEpisodes: () -> Unit,
    modifier: Modifier = Modifier
) {
    val thumb = rememberDriveThumbnail(targetEpisode.thumbnailUrl, accessToken, userEmail)
    val nextCode = "S${targetEpisode.seasonNumber}E${targetEpisode.episodeNumber}"
    val overline = when {
        isSeriesFullyWatched -> "ALL EPISODES WATCHED"
        lastCompletedEpisode != null ->
            "S${lastCompletedEpisode.seasonNumber}E${lastCompletedEpisode.episodeNumber} COMPLETED"
        else -> "UP NEXT"
    }
    val heading = if (isSeriesFullyWatched) "Replay $seriesTitle?" else "Play Next Episode: $nextCode"
    val primaryLabel = if (isSeriesFullyWatched) "Replay $nextCode" else "Play $nextCode"
    val durationLabel = (targetEpisode.durationMs / 60000L).let { if (it > 0L) "${it}m" else "" }
    val subtitle = listOf(targetEpisode.title, durationLabel).filter { it.isNotBlank() }.joinToString("  •  ")

    Box(modifier = modifier.background(Color(0xFF07090E)), contentAlignment = Alignment.Center) {
        if (thumb != null) {
            Image(bitmap = thumb, contentDescription = targetEpisode.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Box(modifier = Modifier.fillMaxSize().background(Color(0xB807090E)))

        if (isMinimized) {
            Surface(
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onPlayNext() }.pointerHoverIcon(PointerIcon.Hand),
                shape = RoundedCornerShape(10.dp),
                color = ClotubeStudioTokens.CinemaCobalt
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, primaryLabel, tint = Color.White, modifier = Modifier.size(20.dp))
                    Text(primaryLabel, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = ClotubeStudioTokens.TabularNumericStyle)
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xE60F141E),
                border = BorderStroke(1.dp, Color(0xFF263346)),
                modifier = Modifier.widthIn(max = 460.dp).padding(horizontal = 24.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(overline, color = ClotubeStudioTokens.SoftIce, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp, style = ClotubeStudioTokens.TabularNumericStyle)
                    Text(heading, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    if (subtitle.isNotBlank()) {
                        Text(subtitle, color = ClotubeStudioTokens.TextSecondary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = onPlayNext,
                            colors = ButtonDefaults.buttonColors(containerColor = ClotubeStudioTokens.CinemaCobalt),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(40.dp).pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(primaryLabel, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, style = ClotubeStudioTokens.TabularNumericStyle)
                        }
                        OutlinedButton(
                            onClick = onBrowseEpisodes,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, Color(0xFF2D3B50)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ClotubeStudioTokens.TextSecondary),
                            modifier = Modifier.height(40.dp).pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Text("Browse Episodes", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}
