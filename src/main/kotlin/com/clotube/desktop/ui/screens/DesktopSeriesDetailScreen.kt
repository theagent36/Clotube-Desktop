package com.clotube.desktop.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Velocity
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.data.DesktopDriveScanner
import com.clotube.desktop.data.DesktopSeriesCache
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
import com.clotube.desktop.media.DirectMemoryVideoPlayer
import com.clotube.desktop.media.LocalStreamServer
import com.clotube.desktop.model.DesktopEpisode
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.model.DesktopSeason
import com.clotube.desktop.model.DesktopSeries
import com.clotube.desktop.ui.state.HeroSlotStateMachine
import com.clotube.desktop.ui.components.PacedEqualizerBars
import com.clotube.desktop.ui.components.PacedLoadingSpinner
import com.clotube.desktop.ui.components.LiveVideoAmbientProducer
import com.clotube.desktop.ui.components.SubtitleCanvasOverlay
import com.clotube.desktop.ui.components.SubtitleScaleOsdBadge
import com.clotube.desktop.ui.components.onCtrlScrollSubtitleScale
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.util.concurrent.atomic.AtomicBoolean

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
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()

    // 1. Frame-1 Cache Read Scoped to User Profile
    val cachedSeries = remember(seriesItem.id, userEmail) { 
        DesktopSeriesCache.get(userEmail, seriesItem.id) 
    }
    var seriesDetails by remember(seriesItem.id, userEmail) { mutableStateOf<DesktopSeries?>(cachedSeries) }
    var isLoading by remember(seriesItem.id, userEmail) { mutableStateOf(cachedSeries == null) }

    val initialResume = remember(seriesItem.id, userEmail) {
        DesktopWatchHistoryManager.getSeriesResumeState(userEmail, seriesItem.id)
    }
    val targetEpisodeId = initialEpisodeId ?: initialResume?.lastEpisodeId

    val initialTargetEpisode = remember(seriesItem.id, userEmail, targetEpisodeId) {
        if (!targetEpisodeId.isNullOrBlank() && cachedSeries != null) {
            cachedSeries.seasons.flatMap { it.episodes }.find { it.id == targetEpisodeId }
                ?: cachedSeries.seasons.firstOrNull()?.episodes?.firstOrNull()
        } else {
            cachedSeries?.seasons?.firstOrNull()?.episodes?.firstOrNull()
        }
    }
    val initialTargetSeasonNumber = remember(seriesItem.id, userEmail, initialTargetEpisode) {
        initialTargetEpisode?.seasonNumber 
            ?: cachedSeries?.seasons?.find { s -> s.episodes.any { it.id == initialTargetEpisode?.id } }?.seasonNumber
            ?: cachedSeries?.seasons?.firstOrNull()?.seasonNumber ?: 1
    }

    var activeEpisode by remember(seriesItem.id, userEmail) {
        mutableStateOf<DesktopEpisode?>(initialTargetEpisode)
    }
    val browsingSeasonState = remember(seriesItem.id, userEmail) {
        mutableIntStateOf(initialTargetSeasonNumber)
    }
    var browsingSeasonNumber by browsingSeasonState
    var selectedSeasonNumber by browsingSeasonState

    var seasonDropdownExpanded by remember { mutableStateOf(false) }

    val historyRev = DesktopWatchHistoryManager.historyRevision.intValue
    var watchedEpisodeIds by remember(userEmail, historyRev) {
        mutableStateOf(DesktopWatchHistoryManager.getWatchedEpisodeIds(userEmail))
    }

    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val currentSeriesStatus = remember(seriesItem.id, seriesItem.title, userEmail, watchlistRevision) {
        DesktopWatchlistManager.getStatusForMedia(userEmail, seriesItem.title, seriesItem.id)
    }

    // 2. Off-Thread Drive Scanning (Runs strictly on Dispatchers.IO to never block the EDT)
    LaunchedEffect(seriesItem.id, userEmail) {
        yield()
        seriesDetails?.let { registerSeriesOfficialArtwork(it) }
        if (seriesDetails == null) {
            isLoading = true
            val loaded = withContext(Dispatchers.IO) {
                try {
                    val scanner = DesktopDriveScanner(accessToken)
                    val result = scanner.loadSeriesDetails(seriesItem.id, seriesItem.title)
                    DesktopSeriesCache.save(userEmail, result)
                    registerSeriesOfficialArtwork(result)
                    result
                } catch (e: Exception) {
                    System.err.println("[DesktopSeriesDetailScreen] Failed to scan series: ${e.message}")
                    null
                }
            }

            if (loaded != null) {
                withContext(Dispatchers.Main) {
                    seriesDetails = loaded

                    // Resume targeted episode if navigating from Continue Watching or resume state
                    val latestResume = DesktopWatchHistoryManager.getSeriesResumeState(userEmail, seriesItem.id)
                    val effectiveTargetId = initialEpisodeId ?: latestResume?.lastEpisodeId
                    val matchedSeason = if (!effectiveTargetId.isNullOrBlank()) {
                        loaded.seasons.find { s -> s.episodes.any { it.id == effectiveTargetId } }
                    } else null
                    val matchedEp = matchedSeason?.episodes?.find { it.id == effectiveTargetId }

                    if (matchedSeason != null && matchedEp != null) {
                        browsingSeasonNumber = matchedSeason.seasonNumber
                        activeEpisode = matchedEp
                    } else {
                        val initialSeason = loaded.seasons.firstOrNull()
                        if (initialSeason != null) {
                            browsingSeasonNumber = initialSeason.seasonNumber
                            activeEpisode = initialSeason.episodes.firstOrNull()
                        }
                    }
                }
            }
            isLoading = false
        } else {
            // Background quiet revalidation: Only update state if Drive data actually changed
            withContext(Dispatchers.IO) {
                try {
                    val scanner = DesktopDriveScanner(accessToken)
                    val fresh = scanner.loadSeriesDetails(seriesItem.id, seriesItem.title)
                    if (fresh.seasons.isNotEmpty()) {
                        DesktopSeriesCache.save(userEmail, fresh)
                        registerSeriesOfficialArtwork(fresh)

                        val currentCount = seriesDetails?.seasons?.sumOf { it.episodes.size } ?: 0
                        val freshCount = fresh.seasons.sumOf { it.episodes.size }
                        val currentIds = seriesDetails?.seasons?.flatMap { it.episodes }?.map { it.id } ?: emptyList()
                        val freshIds = fresh.seasons.flatMap { it.episodes }.map { it.id }

                        // Only assign on Main thread if there is an actual difference to avoid wiping scroll state
                        if (currentCount != freshCount || currentIds != freshIds) {
                            withContext(Dispatchers.Main) {
                                seriesDetails = fresh
                            }
                        }
                    }
                } catch (e: Exception) {
                    System.err.println("[DesktopSeriesDetailScreen] Background refresh error: ${e.message}")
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
                CircularProgressIndicator(
                    color = ClotubeStudioTokens.CinemaCobalt,
                    strokeWidth = 3.5.dp,
                    modifier = Modifier.size(46.dp)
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

    val activeStreamUrl = remember(activeEpisode?.id, accessToken) {
        val ep = activeEpisode
        if (ep != null && ep.id.isNotBlank()) {
            val port = LocalStreamServer.start()
            val token = DesktopAuthManager.getCredential()?.accessToken?.takeIf { it.isNotBlank() } ?: accessToken
            "http://127.0.0.1:$port/stream?id=${ep.id}&token=$token"
        } else ""
    }

    val cinemaColor = DesktopAppSettings.state.cinemaColorEnhancement
    val shouldResume = DesktopAppSettings.state.resumePlayback

    fun episodeRequiresDriveSync(ep: DesktopEpisode?): Boolean {
        if (ep == null || !DesktopAppSettings.state.resumePlayback || userEmail.isBlank()) return false
        val hasExplicitSeek = (ep.id == initialEpisodeId && initialSeekMs >= 1000L)
        return hasExplicitSeek || DesktopWatchHistoryManager.hasSavedWatchProgress(userEmail, ep.id)
    }

    // 1. Resolve saved position for the active episode from Google Drive watch history BEFORE creating player
    val needsDriveHistorySync = episodeRequiresDriveSync(activeEpisode)

    var isDriveTimestampLoaded by remember(activeEpisode?.id) {
        mutableStateOf(!needsDriveHistorySync)
    }
    var resolvedInitialSeekMs by remember(activeEpisode?.id) {
        mutableLongStateOf(0L)
    }
    var resolvedInitialDurationMs by remember(activeEpisode?.id) {
        mutableLongStateOf(activeEpisode?.durationMs?.coerceAtLeast(0L) ?: 0L)
    }

    LaunchedEffect(activeEpisode?.id, userEmail) {
        val ep = activeEpisode ?: return@LaunchedEffect

        if (!episodeRequiresDriveSync(ep)) {
            // New episode (< 1s watched): skip "Syncing watch history..." and Drive pull completely
            resolvedInitialSeekMs = 0L
            resolvedInitialDurationMs = ep.durationMs.coerceAtLeast(0L)
            isDriveTimestampLoaded = true
            return@LaunchedEffect
        }

        isDriveTimestampLoaded = false
        val (targetSeek, targetDur) = withContext(Dispatchers.IO) {
            if (accessToken.isNotBlank() && DesktopWatchHistorySync.isInternetAvailable()) {
                withTimeoutOrNull(4000L) {
                    DesktopWatchHistorySync.pullAndMerge(userEmail, accessToken)
                }
            }
            val syncedPos = DesktopWatchHistoryManager.getPlaybackPosition(userEmail, ep.id)
            val syncedDur = DesktopWatchHistoryManager.getPlaybackDuration(userEmail, ep.id)
            val fallbackSeek = if (ep.id == initialEpisodeId && initialSeekMs >= 1000L) initialSeekMs else 0L
            val finalSeek = if (syncedPos >= 1000L) syncedPos else fallbackSeek
            val finalDur = if (syncedDur > 0L) syncedDur else ep.durationMs.coerceAtLeast(0L)
            finalSeek to finalDur
        }

        if (activeEpisode?.id == ep.id) {
            resolvedInitialSeekMs = targetSeek
            resolvedInitialDurationMs = targetDur
            isDriveTimestampLoaded = true
        }
    }

    var player by remember { mutableStateOf<DirectMemoryVideoPlayer?>(null) }
    var pendingReleasePlayer by remember { mutableStateOf<DirectMemoryVideoPlayer?>(null) }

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

    LaunchedEffect(activeEpisode?.id, activeStreamUrl, isDriveTimestampLoaded, subtitleScalePercent, cinemaColor) {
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

        if (!isDriveTimestampLoaded || activeStreamUrl.isBlank()) return@LaunchedEffect
        if (player != null) return@LaunchedEffect

        delay(60L)
        if (!isActive || activeEpisode?.id != targetEp.id) return@LaunchedEffect
        val initialSeekTarget = resolvedInitialSeekMs
        try {
            player = DirectMemoryVideoPlayer(
                mediaUrl = activeStreamUrl,
                initialSeekMs = initialSeekTarget,
                boundMediaId = targetEp.id
            )
        } catch (t: Throwable) {
            System.err.println("[DesktopSeriesDetailScreen] Failed to initialize player: ${t.message}")
        }
    }

    // 2. Periodic Progress Recording
    fun saveActiveEpisodeProgress(allowZeroOverwrite: Boolean = false) {
        val ep = activeEpisode ?: return
        val activePlayer = player ?: return

        // CRITICAL GUARD: Only save when timestamp is loaded and frame is ready for this episode
        if (!isDriveTimestampLoaded) return
        if (!activePlayer.isTargetFrameReady) return
        if (activePlayer.boundMediaId.isNotEmpty() && activePlayer.boundMediaId != ep.id) return

        val pos = activePlayer.currentTimeMs
        val dur = activePlayer.totalDurationMs.takeIf { it > 0L } ?: ep.durationMs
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
        if (targetEpisode.id == activeEpisode?.id) return

        // Flush outgoing episode progress while activeEpisode & player still match
        saveActiveEpisodeProgress(false)
        DesktopWatchHistorySync.pushHistoryAsync(force = true)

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

    LaunchedEffect(player?.isPlaying, player?.isTargetFrameReady, player?.boundMediaId, activeEpisode?.id, isDriveTimestampLoaded, userEmail) {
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

    DisposableEffect(Unit) {
        onDispose {
            latestSaveProgressOnDispose()
            DesktopWatchHistorySync.pushHistoryAsync(force = true)
            val p = player
            val pending = pendingReleasePlayer
            player = null
            pendingReleasePlayer = null
            Thread({
                try { p?.release() } catch (_: Throwable) {}
                try { pending?.release() } catch (_: Throwable) {}
            }, "Clotube-SeriesDetail-Dispose").apply {
                isDaemon = true
                start()
            }
        }
    }

    val handleNextEpisode: (() -> Unit)? = if (hasNextGlobal && nextEpisode != null) {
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

    val handlePreviousEpisode: (() -> Unit)? = if (hasPrevGlobal && prevEpisode != null) {
        {
            switchToEpisode(prevEpisode)
        }
    } else null

    // Fullscreen Cinema Overlay
    if (isFullscreen) {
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

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                when {
                    isFullscreen -> Color.Black
                    ambientEnabled -> Color.Transparent
                    else -> ClotubeStudioTokens.VoidCanvas
                }
            )
    ) {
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
                                saveActiveEpisodeProgress()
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
                        Column {
                            Text(
                                text = "CLOTUBE ORIGINAL SERIES",
                                color = ClotubeStudioTokens.SoftIce,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.6.sp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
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

                                // Status Pill Button next to series title
                                var statusDropdownExpanded by remember { mutableStateOf(false) }
                                Box {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = when (currentSeriesStatus) {
                                            WatchlistStatus.WATCHED -> Color(0x1F10B981)
                                            WatchlistStatus.WATCH_LATER -> Color(0x245B9BF8)
                                            WatchlistStatus.REWATCH -> Color(0x2B5B9BF8)
                                            WatchlistStatus.UNWATCHED, null -> ClotubeStudioTokens.ElevatedSurface
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            when (currentSeriesStatus) {
                                                WatchlistStatus.WATCHED -> Color(0x4010B981)
                                                WatchlistStatus.WATCH_LATER -> Color(0x475B9BF8)
                                                WatchlistStatus.REWATCH -> Color(0x735B9BF8)
                                                WatchlistStatus.UNWATCHED, null -> Color(0xFF283449)
                                            }
                                        ),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(20.dp))
                                            .clickable { statusDropdownExpanded = true }
                                            .pointerHoverIcon(PointerIcon.Hand)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = when (currentSeriesStatus) {
                                                    WatchlistStatus.WATCHED -> Icons.Rounded.Check
                                                    WatchlistStatus.WATCH_LATER -> Icons.Rounded.Bookmark
                                                    WatchlistStatus.REWATCH -> Icons.Rounded.Replay
                                                    WatchlistStatus.UNWATCHED, null -> Icons.Rounded.BookmarkBorder
                                                },
                                                contentDescription = null,
                                                tint = when (currentSeriesStatus) {
                                                    WatchlistStatus.WATCHED -> Color(0xFF6EE7B7)
                                                    WatchlistStatus.WATCH_LATER -> ClotubeStudioTokens.SoftIce
                                                    WatchlistStatus.REWATCH -> ClotubeStudioTokens.CinemaCobalt
                                                    WatchlistStatus.UNWATCHED, null -> ClotubeStudioTokens.TextSecondary
                                                },
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = currentSeriesStatus?.takeIf { it != WatchlistStatus.UNWATCHED }?.label ?: "Add to Watchlist",
                                                color = when (currentSeriesStatus) {
                                                    WatchlistStatus.WATCHED -> Color(0xFF6EE7B7)
                                                    WatchlistStatus.WATCH_LATER -> ClotubeStudioTokens.SoftIce
                                                    WatchlistStatus.REWATCH -> ClotubeStudioTokens.CinemaCobalt
                                                    WatchlistStatus.UNWATCHED, null -> Color(0xFFCBD5E1)
                                                },
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.ArrowDropDown,
                                                contentDescription = null,
                                                tint = ClotubeStudioTokens.TextSecondary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }

                                    val canRemoveFromWatchlist = currentSeriesStatus != null && currentSeriesStatus != WatchlistStatus.UNWATCHED

                                    DropdownMenu(
                                        expanded = statusDropdownExpanded,
                                        onDismissRequest = { statusDropdownExpanded = false },
                                        modifier = Modifier
                                            .background(ClotubeStudioTokens.ElevatedSurface)
                                            .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(8.dp))
                                    ) {
                                        WatchlistStatus.selectableStatuses.forEach { status ->
                                            val isSelected = currentSeriesStatus == status
                                            val activeColor = when (status) {
                                                WatchlistStatus.WATCHED -> Color(0xFF6EE7B7)
                                                WatchlistStatus.WATCH_LATER -> ClotubeStudioTokens.SoftIce
                                                WatchlistStatus.REWATCH -> ClotubeStudioTokens.CinemaCobalt
                                                WatchlistStatus.UNWATCHED -> ClotubeStudioTokens.TextSecondary
                                            }
                                            val statusIcon = when (status) {
                                                WatchlistStatus.WATCHED -> Icons.Rounded.CheckCircle
                                                WatchlistStatus.WATCH_LATER -> Icons.Rounded.BookmarkAdd
                                                WatchlistStatus.REWATCH -> Icons.Rounded.Replay
                                                WatchlistStatus.UNWATCHED -> Icons.Rounded.BookmarkBorder
                                            }
                                            DropdownMenuItem(
                                                text = {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = statusIcon,
                                                            contentDescription = status.label,
                                                            tint = activeColor,
                                                            modifier = Modifier.size(15.dp)
                                                        )
                                                        Text(
                                                            text = status.label,
                                                            color = if (isSelected) activeColor else Color.White,
                                                            fontSize = 12.sp,
                                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                                        )
                                                    }
                                                },
                                                onClick = {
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
                                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                            )
                                        }

                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 4.dp, horizontal = 10.dp)
                                                .height(1.dp)
                                                .background(ClotubeStudioTokens.HairlineDivider)
                                        )

                                        DropdownMenuItem(
                                            enabled = canRemoveFromWatchlist,
                                            text = {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.BookmarkRemove,
                                                        contentDescription = "Remove from Watchlist",
                                                        tint = if (canRemoveFromWatchlist) Color(0xFFFCA5A5) else Color(0xFF475569),
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                    Text(
                                                        text = "Remove from Watchlist",
                                                        color = if (canRemoveFromWatchlist) Color(0xFFFCA5A5) else Color(0xFF475569),
                                                        fontSize = 12.sp,
                                                        fontWeight = if (canRemoveFromWatchlist) FontWeight.Medium else FontWeight.Normal
                                                    )
                                                }
                                            },
                                            onClick = {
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
                                            modifier = if (canRemoveFromWatchlist) {
                                                Modifier.pointerHoverIcon(PointerIcon.Hand)
                                            } else {
                                                Modifier
                                            }
                                        )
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
                    }
                }
            }

        // 3. MAIN SPLIT VIEW
        item(key = "main_split_view") {
            var playerViewportHeightPx by remember { mutableIntStateOf(0) }
            val density = LocalDensity.current

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                // LEFT COLUMN: 16:9 Viewport + Active Episode Info
                Column(
                    modifier = Modifier
                        .weight(0.67f)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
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
                                saveActiveEpisodeProgress()
                                onBack()
                            },
                            onNextEpisode = handleNextEpisode,
                            onPreviousEpisode = handlePreviousEpisode,
                            hasNextEpisode = hasNextGlobal,
                            hasPreviousEpisode = hasPrevGlobal,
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

                // RIGHT COLUMN: Episode List & Season Dropdown
                val episodePanelHeight = with(density) {
                    if (playerViewportHeightPx > 0) playerViewportHeightPx.toDp() else 460.dp
                }

                Surface(
                    modifier = Modifier
                        .weight(0.33f)
                        .height(episodePanelHeight)
                        // Absorb nested scroll boundary deltas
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
                    shape = RoundedCornerShape(14.dp),
                    color = ClotubeStudioTokens.RecessedChrome,
                    border = null
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(18.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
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
                                    style = ClotubeStudioTokens.TabularNumericStyle
                                )
                            }

                            // Dynamic Season Selector Dropdown
                            Box {
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { seasonDropdownExpanded = true }
                                        .pointerHoverIcon(PointerIcon.Hand),
                                    shape = RoundedCornerShape(8.dp),
                                    color = ClotubeStudioTokens.ElevatedSurface
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = currentSeason.title,
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            style = ClotubeStudioTokens.TabularNumericStyle
                                        )
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = null,
                                            tint = ClotubeStudioTokens.TextSecondary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }

                                DropdownMenu(
                                    expanded = seasonDropdownExpanded,
                                    onDismissRequest = { seasonDropdownExpanded = false },
                                    modifier = Modifier
                                        .background(ClotubeStudioTokens.ElevatedSurface)
                                        .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(10.dp))
                                ) {
                                    series.seasons.forEach { season ->
                                        val isCurrent = season.seasonNumber == selectedSeasonNumber
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = "${season.title} (${season.episodes.size} eps)",
                                                    color = if (isCurrent) ClotubeStudioTokens.CinemaCobalt else Color(0xFFCBD5E1),
                                                    fontSize = 12.sp,
                                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                                    style = ClotubeStudioTokens.TabularNumericStyle
                                                )
                                            },
                                            onClick = {
                                                selectedSeasonNumber = season.seasonNumber
                                                seasonDropdownExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Subheader with Watched Progress & "Mark All Watched" Toggle
                        val seasonWatchedCount = seasonEpisodes.count { watchedEpisodeIds.contains(it.id) }
                        val areAllSeasonEpisodesWatched = seasonEpisodes.isNotEmpty() && seasonWatchedCount == seasonEpisodes.size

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
                                color = ClotubeStudioTokens.SoftIce,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable {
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
                                            DesktopWatchHistorySync.pushLocalHistory(userEmail, accessToken, force = true)
                                        }
                                    }
                                    .pointerHoverIcon(PointerIcon.Hand)
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(color = ClotubeStudioTokens.HairlineDivider, thickness = 1.dp)
                        Spacer(modifier = Modifier.height(12.dp))

                        // Scrollable List of Episodes
                        LazyColumn(
                            state = episodeListState,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(seasonEpisodes, key = { it.id }) { ep ->
                                val isSelected = activeEpisode?.id == ep.id
                                val isWatched = watchedEpisodeIds.contains(ep.id) || DesktopWatchHistoryManager.isEpisodeWatched(userEmail, ep.id)

                                val interactionSource = remember { MutableInteractionSource() }
                                val isHovered by interactionSource.collectIsHoveredAsState()
                                val isPressed by interactionSource.collectIsPressedAsState()

                                val cardScale by animateFloatAsState(
                                    targetValue = when {
                                        isPressed -> 0.985f
                                        isHovered -> 1.015f
                                        else -> 1.0f
                                    },
                                    animationSpec = if (isPressed) com.clotube.desktop.ui.motion.FluidMotionKit.TactilePress
                                                    else com.clotube.desktop.ui.motion.FluidMotionKit.SilkSpring,
                                    label = "episode_card_scale"
                                )

                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            scaleX = cardScale
                                            scaleY = cardScale
                                            clip = false
                                        }
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(
                                            interactionSource = interactionSource,
                                            indication = null
                                        ) {
                                            switchToEpisode(ep)
                                        }
                                        .pointerHoverIcon(PointerIcon.Hand),
                                    shape = RoundedCornerShape(10.dp),
                                    color = when {
                                        isSelected -> Color(0xFF131C2E)
                                        isHovered -> ClotubeStudioTokens.ElevatedHover
                                        else -> ClotubeStudioTokens.ElevatedSurface
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = if (isSelected) 4.dp else 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        if (isSelected) {
                                            Box(
                                                modifier = Modifier
                                                    .width(3.dp)
                                                    .height(24.dp)
                                                    .clip(RoundedCornerShape(2.dp))
                                                    .background(ClotubeStudioTokens.CinemaCobalt)
                                            )
                                        }
                                        // 16:9 Thumbnail Box
                                        Box(
                                            modifier = Modifier
                                                .width(96.dp)
                                                .height(54.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color(0xFF161E2E)),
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
                                                    tint = ClotubeStudioTokens.CinemaCobalt,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }

                                            IconButton(
                                                onClick = {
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
                                                        DesktopWatchHistorySync.pushLocalHistory(userEmail, accessToken, force = true)
                                                    }
                                                },
                                                modifier = Modifier
                                                    .size(28.dp)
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
                                                            .border(1.5.dp, Color(0xFF222B3D), CircleShape)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudDone,
                                contentDescription = null,
                                tint = Color(0xFF64748B),
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Progress saved to profile",
                                color = Color(0xFF64748B),
                                fontSize = 10.sp
                            )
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
