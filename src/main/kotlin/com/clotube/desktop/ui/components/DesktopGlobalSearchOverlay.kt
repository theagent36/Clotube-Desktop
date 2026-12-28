package com.clotube.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.defaultScrollbarStyle
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.ManageSearch
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.clotube.desktop.data.DesktopDriveCatalogMatcher
import com.clotube.desktop.data.DesktopTmdbKeyManager
import com.clotube.desktop.ui.screens.WatchlistScrollTarget
import com.clotube.desktop.data.DesktopGlobalSearchEngine
import com.clotube.desktop.data.DesktopLibraryCache
import com.clotube.desktop.data.DesktopOnlineMetadataResolver
import com.clotube.desktop.data.DesktopSearchHistoryManager
import com.clotube.desktop.data.DesktopSequenceManager
import com.clotube.desktop.data.DesktopSequenceSync
import com.clotube.desktop.data.DesktopWatchHistoryManager
import com.clotube.desktop.data.DesktopWatchlistManager
import com.clotube.desktop.data.DesktopWatchlistSync
import com.clotube.desktop.data.ImdbCastCredit
import com.clotube.desktop.data.ImdbPageDetail
import com.clotube.desktop.data.ImdbRelatedTitle
import com.clotube.desktop.data.PosterPair
import com.clotube.desktop.data.SequenceEntryItem
import com.clotube.desktop.data.TrailerInfo
import com.clotube.desktop.data.TrailerQualityOption
import com.clotube.desktop.data.WatchlistMediaType
import com.clotube.desktop.data.WatchlistStatus
import com.clotube.desktop.image.rememberCanonicalArtwork
import com.clotube.desktop.media.RenderVideo
import com.clotube.desktop.media.VideoPlayer
import com.clotube.desktop.media.VideoPlayerFactory
import com.clotube.desktop.media.LocalStreamServer
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.model.GlobalSearchResult
import com.clotube.desktop.model.SearchMediaType
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LiquidGlassMaterializeContainer
import com.clotube.desktop.ui.motion.LiquidGlassMorphContainer
import com.clotube.desktop.ui.motion.LocalPosterTransitionState
import com.clotube.desktop.ui.motion.trackPosterBounds
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import com.clotube.desktop.ui.theme.TypographicFallbackPoster
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.net.URI
import kotlin.math.min

// Studio Obsidian & Ice Slate Palette (backed by ClotubeStudioTokens)
private val ObsidianCanvas = ClotubeStudioTokens.VoidCanvas
private val ObsidianOverlaySurface = ClotubeStudioTokens.RecessedChrome
private val ObsidianCardBase = ClotubeStudioTokens.ElevatedSurface
private val ObsidianCardHover = ClotubeStudioTokens.ElevatedHover
private val ObsidianDropdownSurface = Color(0xFF0B0E16)
private val ObsidianSurface = ClotubeStudioTokens.ElevatedSurface
private val ObsidianElevated = ClotubeStudioTokens.ElevatedHover
private val ObsidianBorder = Color(0xFF222B3D)
private val TopLitCardBorder = Brush.verticalGradient(listOf(Color(0xFF222B3D), Color(0xFF131824)))
private val TopLitHoverBorder = Brush.verticalGradient(listOf(Color(0x55FFFFFF), Color(0x55FFFFFF)))

// Studio Ice Blue & Semantic Accents (NO saturated royal-blue or neon colors)
private val IceBlueIcon = ClotubeStudioTokens.CinemaCobalt
private val IceBlueText = ClotubeStudioTokens.SoftIce
private val IceBlueFill = Color(0x245B9BF8)
private val IceBlueBorder = Color(0x475B9BF8)

private val EmeraldIcon = Color(0xFF10B981)
private val EmeraldText = Color(0xFF6EE7B7)
private val EmeraldFill = Color(0x1F10B981)
private val EmeraldBorder = Color(0x4010B981)

private val SilverIcon = Color(0xFFCBD5E1)
private val SilverText = ClotubeStudioTokens.TextPrimary
private val SilverFill = Color(0xFF1E2534)
private val SilverBorder = Color(0x33FFFFFF)

private val RoseText = Color(0xFFFB7185)
private val RoseHoverFill = Color(0x1AE11D48)

private val SlateMuted = ClotubeStudioTokens.TextMuted
private val SlateSecondary = ClotubeStudioTokens.TextSecondary
private val TextPrimary = ClotubeStudioTokens.StudioWhite
private val TextBody = Color(0xFFCBD5E1)
private val StarAmber = Color(0xFFFBBF24)

enum class SearchAvailabilityFilter(val label: String) {
    ALL("All"),
    IN_DRIVE("In Drive"),
    NOT_IN_DRIVE("Not in Drive")
}

enum class SearchMediaTypeFilter(val label: String) {
    ALL_TYPES("All Types"),
    MOVIES("Movies"),
    TV_SERIES("Series")
}

enum class SearchWatchlistFilter(val label: String) {
    ANY_STATUS("Any Status"),
    WATCHED("Watched"),
    WATCH_LATER("Watch Later"),
    REWATCH("Rewatch")
}

enum class SearchRatingFilter(val label: String, val minRating: Double) {
    ANY("Any Rating", 0.0),
    PLUS_6("6.0+", 6.0),
    PLUS_7("7.0+", 7.0),
    PLUS_8("8.0+", 8.0),
    PLUS_9("9.0+", 9.0)
}

enum class SearchSortOption(val label: String) {
    RELEVANCE("Relevance"),
    TITLE_AZ("Title A–Z"),
    YEAR_NEWEST("Year Newest")
}

/**
 * Floating Hybrid Global Search Overlay anchored beneath the desktop top bar.
 *
 * - Blank input displays per-profile local Recent Searches from [DesktopSearchHistoryManager].
 * - Queries of length >= 2 run instantaneous (0 ms) local Drive catalog search and concurrently
 *   debounce (250 ms) external TMDB/Cinemeta/IMDb lookups merged via [DesktopDriveCatalogMatcher].
 * - Provides Availability, Media Type, Watchlist Status, and Sort chip strips.
 */
@Composable
fun DesktopGlobalSearchOverlay(
    searchQuery: String,
    userEmail: String,
    accessToken: String,
    movies: List<DesktopMediaItem>,
    series: List<DesktopMediaItem>,
    @Suppress("UNUSED_PARAMETER") onSelectRecentQuery: (String) -> Unit,
    onDismiss: () -> Unit,
    onOpenDriveMovie: (DesktopMediaItem) -> Unit,
    onOpenDriveSeries: (DesktopMediaItem, String?) -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenExternalPreview: (GlobalSearchResult) -> Unit,
    onTrailerFullscreenChanged: (Boolean) -> Unit = {},
    onDetailOrTrailerActiveChanged: (Boolean) -> Unit = {},
    selectedDetailResult: GlobalSearchResult? = null,
    onOpenDetail: ((GlobalSearchResult) -> Unit)? = null,
    onCloseDetail: (() -> Unit)? = null,
    onNavigateToWatchlist: (WatchlistScrollTarget) -> Unit = {},
    onOpenTmdbSettings: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val cleanQuery = searchQuery.trim()
    val isQuerySearchable = cleanQuery.length >= 2

    // Detail View Selection State (opens full IMDb-layout detail view inside search workspace)
    var internalDetailResult by remember { mutableStateOf<GlobalSearchResult?>(null) }
    val activeDetailResult = if (onOpenDetail != null) selectedDetailResult else internalDetailResult
    val openDetail: (GlobalSearchResult) -> Unit = { item ->
        if (onOpenDetail != null) onOpenDetail(item) else internalDetailResult = item
    }
    val closeDetail: () -> Unit = {
        if (onCloseDetail != null) onCloseDetail() else internalDetailResult = null
    }
    var isTrailerFullscreen by remember { mutableStateOf(false) }

    var previousCleanQuery by remember { mutableStateOf(cleanQuery) }
    LaunchedEffect(cleanQuery) {
        if (cleanQuery != previousCleanQuery) {
            previousCleanQuery = cleanQuery
            closeDetail()
        }
    }

    LaunchedEffect(activeDetailResult) {
        if (activeDetailResult == null) {
            isTrailerFullscreen = false
        }
        onDetailOrTrailerActiveChanged(activeDetailResult != null)
    }

    LaunchedEffect(isTrailerFullscreen) {
        onTrailerFullscreenChanged(isTrailerFullscreen)
    }

    DisposableEffect(Unit) {
        onDispose {
            onTrailerFullscreenChanged(false)
            onDetailOrTrailerActiveChanged(false)
        }
    }

    // Full-Page Workspace Canvas anchored below top bar (64.dp), edge-to-edge in trailer fullscreen
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(top = if (isTrailerFullscreen) 0.dp else 64.dp)
            .background(if (isTrailerFullscreen) Color.Black else ObsidianCanvas)
    ) {
        Surface(
            color = ObsidianCanvas,
            modifier = Modifier.fillMaxSize()
        ) {
            if (!isQuerySearchable) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 28.dp, vertical = 64.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ManageSearch,
                            contentDescription = null,
                            tint = SlateMuted,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "Type at least 2 characters to search your Drive and online catalogs...",
                            color = SlateSecondary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            } else {
                DesktopHybridSearchResultsPane(
                    searchQuery = searchQuery,
                    userEmail = userEmail,
                    accessToken = accessToken,
                    movies = movies,
                    series = series,
                    onOpenDriveSeries = onOpenDriveSeries,
                    onSelectResultForDetail = { item -> openDetail(item) },
                    onDismiss = onDismiss,
                    onOpenTmdbSettings = onOpenTmdbSettings,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Full-Bleed IMDb-Layout Detail View inside the Search Workspace
        activeDetailResult?.let { detailItem ->
            ImdbStyleTitleDetailScreen(
                result = detailItem,
                searchQuery = searchQuery,
                userEmail = userEmail,
                accessToken = accessToken,
                onCloseDetail = {
                    isTrailerFullscreen = false
                    closeDetail()
                },
                onPlayMovie = { mediaItem ->
                    isTrailerFullscreen = false
                    if (onOpenDetail == null) {
                        internalDetailResult = null
                    }
                    onOpenDriveMovie(mediaItem)
                },
                onOpenSeries = { seriesItem ->
                    isTrailerFullscreen = false
                    if (onOpenDetail == null) {
                        internalDetailResult = null
                    }
                    onOpenDriveSeries(seriesItem, null)
                },
                onSelectRelatedTitle = { related ->
                    isTrailerFullscreen = false
                    openDetail(
                        resolveRelatedTitleToGlobalSearchResult(
                            related = related,
                            userEmail = userEmail,
                            movies = movies,
                            series = series
                        )
                    )
                },
                onTrailerFullscreenChanged = { isTrailerFullscreen = it },
                onNavigateToWatchlist = onNavigateToWatchlist,
                onOpenTmdbSettings = onOpenTmdbSettings
            )
        }
    }
}

/**
 * Resolves a related TMDB title click into an enriched [GlobalSearchResult], matching against
 * local Google Drive movies/series via [DesktopDriveCatalogMatcher] when available.
 */
fun resolveRelatedTitleToGlobalSearchResult(
    related: ImdbRelatedTitle,
    userEmail: String,
    movies: List<DesktopMediaItem>,
    series: List<DesktopMediaItem>
): GlobalSearchResult {
    val onlineCandidate = GlobalSearchResult(
        id = "tmdb_${if (related.isSeries) "tv" else "movie"}_${related.tmdbId}",
        title = related.title,
        mediaType = if (related.isSeries) SearchMediaType.TV_SERIES else SearchMediaType.MOVIE,
        isInDrive = false,
        year = related.year,
        rating = related.rating,
        posterUrl = related.posterUrl,
        fallbackPosterUrl = related.fallbackPosterUrl.ifBlank { null },
        imdbId = related.imdbId,
        externalSource = "TMDb",
        externalId = "tmdb_${if (related.isSeries) "tv" else "movie"}_${related.tmdbId}"
    )
    val localHits = DesktopGlobalSearchEngine.searchLocalDriveCatalog(
        query = related.title,
        userEmail = userEmail,
        movies = movies,
        series = series
    )
    val confirmedLocalHits = localHits.filter { localCandidate ->
        DesktopDriveCatalogMatcher.matchesDriveItem(localCandidate, onlineCandidate)
    }
    return if (confirmedLocalHits.isNotEmpty()) {
        DesktopDriveCatalogMatcher.mergeAndDeduplicate(
            localResults = confirmedLocalHits,
            onlineResults = listOf(onlineCandidate)
        ).firstOrNull { it.isInDrive } ?: onlineCandidate
    } else {
        onlineCandidate
    }
}

/**
 * Inline Hybrid Global Search results pane combining 0 ms local Google Drive catalog hits with
 * debounced (250 ms) online TMDB/Cinemeta/IMDb lookups merged via [DesktopDriveCatalogMatcher].
 */
@Composable
fun DesktopHybridSearchResultsPane(
    searchQuery: String,
    userEmail: String,
    accessToken: String,
    movies: List<DesktopMediaItem>,
    series: List<DesktopMediaItem>,
    onOpenDriveSeries: (DesktopMediaItem, String?) -> Unit,
    onSelectResultForDetail: (GlobalSearchResult) -> Unit,
    onDismiss: () -> Unit,
    onOpenTmdbSettings: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val cleanQuery = searchQuery.trim()
    val isQuerySearchable = cleanQuery.length >= 2

    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val historyRevision = DesktopWatchHistoryManager.historyRevision.intValue
    val savedTmdbCred by DesktopTmdbKeyManager.credentialState.collectAsState()
    val tmdbAuthError by DesktopTmdbKeyManager.authErrorState.collectAsState()
    val tmdbCredentialRevision by DesktopTmdbKeyManager.credentialRevision.collectAsState()
    val needsTmdbKey = savedTmdbCred.isBlank() || tmdbAuthError != null
    var searchBannerDismissed by remember(tmdbAuthError) { mutableStateOf(false) }

    // 1. Filter & Sort State
    var availabilityFilter by remember { mutableStateOf(SearchAvailabilityFilter.ALL) }
    var mediaTypeFilter by remember { mutableStateOf(SearchMediaTypeFilter.ALL_TYPES) }
    var watchlistFilter by remember { mutableStateOf(SearchWatchlistFilter.ANY_STATUS) }
    var ratingFilter by remember { mutableStateOf(SearchRatingFilter.ANY) }
    var sortOption by remember { mutableStateOf(SearchSortOption.RELEVANCE) }

    // 2. Instantaneous (0 ms) Local Drive Catalog Search
    val localResults = remember(cleanQuery, userEmail, movies, series) {
        if (!isQuerySearchable) {
            emptyList()
        } else {
            DesktopGlobalSearchEngine.searchLocalDriveCatalog(
                query = cleanQuery,
                userEmail = userEmail,
                movies = movies,
                series = series
            )
        }
    }

    // 3. Concurrent Debounced (250 ms) External Catalog Search (immediate on credentialRevision change)
    var onlineResults by remember { mutableStateOf<List<GlobalSearchResult>>(emptyList()) }
    var isFetchingOnline by remember { mutableStateOf(false) }
    var lastSearchQuery by remember { mutableStateOf(cleanQuery) }
    var lastSearchRevision by remember { mutableIntStateOf(tmdbCredentialRevision) }

    LaunchedEffect(cleanQuery, tmdbCredentialRevision) {
        val revisionOnlyChange = (cleanQuery == lastSearchQuery) && (tmdbCredentialRevision != lastSearchRevision)
        lastSearchQuery = cleanQuery
        lastSearchRevision = tmdbCredentialRevision

        if (cleanQuery.length < 2) {
            onlineResults = emptyList()
            isFetchingOnline = false
            return@LaunchedEffect
        }

        if (!revisionOnlyChange) {
            onlineResults = emptyList()
        }
        isFetchingOnline = true
        try {
            if (!revisionOnlyChange) {
                delay(250L)
            }
            val fetched = DesktopGlobalSearchEngine.searchOnlineCatalog(
                query = cleanQuery,
                debounceMs = 0L
            )
            onlineResults = fetched
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onlineResults = emptyList()
        } finally {
            isFetchingOnline = false
        }
    }

    // 4. 4-Tier Deduplication & Metadata Enrichment
    val mergedResults = remember(localResults, onlineResults) {
        if (localResults.isEmpty() && onlineResults.isEmpty()) {
            emptyList()
        } else {
            DesktopDriveCatalogMatcher.mergeAndDeduplicate(
                localResults = localResults,
                onlineResults = onlineResults
            )
        }
    }

    val isDefaultUnfiltered =
        availabilityFilter == SearchAvailabilityFilter.ALL &&
        mediaTypeFilter == SearchMediaTypeFilter.ALL_TYPES &&
        watchlistFilter == SearchWatchlistFilter.ANY_STATUS &&
        ratingFilter == SearchRatingFilter.ANY &&
        sortOption == SearchSortOption.RELEVANCE

    val prefersSeriesByQuery = remember(cleanQuery) {
        Regex("(?i)\\b(series|shows?|tv|webseries)\\b")
            .containsMatchIn(cleanQuery.trim().lowercase())
    }

    val filteredAndSortedResults = remember(
        mergedResults,
        availabilityFilter,
        mediaTypeFilter,
        watchlistFilter,
        ratingFilter,
        sortOption,
        isDefaultUnfiltered,
        prefersSeriesByQuery,
        watchlistRevision,
        historyRevision,
        userEmail
    ) {
        val filtered = mergedResults.filter { item ->
            val availabilityOk = when (availabilityFilter) {
                SearchAvailabilityFilter.ALL -> true
                SearchAvailabilityFilter.IN_DRIVE -> item.isInDrive
                SearchAvailabilityFilter.NOT_IN_DRIVE -> !item.isInDrive
            }
            if (!availabilityOk) return@filter false

            val mediaTypeOk = when (mediaTypeFilter) {
                SearchMediaTypeFilter.ALL_TYPES -> true
                SearchMediaTypeFilter.MOVIES -> item.mediaType == SearchMediaType.MOVIE
                SearchMediaTypeFilter.TV_SERIES ->
                    item.mediaType == SearchMediaType.TV_SERIES || item.mediaType == SearchMediaType.EPISODE
            }
            if (!mediaTypeOk) return@filter false

            if (watchlistFilter != SearchWatchlistFilter.ANY_STATUS) {
                val savedStatus = DesktopWatchlistManager.getStatusForSearchResult(userEmail, item)
                val status = resolveEffectiveWatchlistStatus(userEmail, item, savedStatus)
                val target = when (watchlistFilter) {
                    SearchWatchlistFilter.WATCH_LATER -> WatchlistStatus.WATCH_LATER
                    SearchWatchlistFilter.WATCHED -> WatchlistStatus.WATCHED
                    SearchWatchlistFilter.REWATCH -> WatchlistStatus.REWATCH
                    SearchWatchlistFilter.ANY_STATUS -> null
                }
                if (status != target) return@filter false
            }

            val matchesRating = ratingFilter == SearchRatingFilter.ANY || item.rating >= ratingFilter.minRating
            if (!matchesRating) return@filter false

            true
        }

        if (isDefaultUnfiltered) {
            val inDrive = filtered
                .filter { it.isInDrive }
                .sortedWith(
                    compareByDescending<GlobalSearchResult> { it.relevanceScore }
                        .thenBy { it.title.lowercase() }
                )
            val boostedMediaType = if (prefersSeriesByQuery) {
                SearchMediaType.TV_SERIES
            } else {
                SearchMediaType.MOVIE
            }
            val notInDrive = filtered
                .filterNot { it.isInDrive }
                .sortedWith(
                    compareByDescending<GlobalSearchResult> { result ->
                        result.relevanceScore + if (result.mediaType == boostedMediaType) 110 else 0
                    }
                        .thenByDescending { it.voteCount }
                        .thenByDescending { it.popularity }
                        .thenByDescending { it.rating }
                        .thenBy { it.title.lowercase() }
                )
            inDrive + notInDrive
        } else {
            when (sortOption) {
                SearchSortOption.RELEVANCE -> filtered.sortedWith(
                    compareByDescending<GlobalSearchResult> { it.isInDrive }
                        .thenByDescending { it.relevanceScore }
                        .thenByDescending { it.voteCount }
                        .thenByDescending { it.popularity }
                        .thenByDescending { it.rating }
                        .thenBy { it.title.lowercase() }
                )
                SearchSortOption.TITLE_AZ -> filtered.sortedWith(
                    compareBy<GlobalSearchResult> { it.title.lowercase() }
                        .thenByDescending { it.isInDrive }
                        .thenByDescending { it.relevanceScore }
                )
                SearchSortOption.YEAR_NEWEST -> filtered.sortedWith(
                    compareByDescending<GlobalSearchResult> { it.year.toIntOrNull() ?: 0 }
                        .thenByDescending { it.isInDrive }
                        .thenByDescending { it.relevanceScore }
                        .thenBy { it.title.lowercase() }
                )
            }
        }
    }

    val hasActiveFilters = availabilityFilter != SearchAvailabilityFilter.ALL ||
        mediaTypeFilter != SearchMediaTypeFilter.ALL_TYPES ||
        watchlistFilter != SearchWatchlistFilter.ANY_STATUS ||
        ratingFilter != SearchRatingFilter.ANY

    Column(modifier = modifier.background(ObsidianCanvas)) {
        // Inline TMDB Key Hint Banner above filters & search results
        DesktopTmdbKeyHintBanner(
            visible = needsTmdbKey && !searchBannerDismissed,
            message = tmdbAuthError ?: "Add a free TMDB key for full global search, ratings & cast",
            isAuthError = tmdbAuthError != null,
            onActionClick = onOpenTmdbSettings,
            onDismiss = { searchBannerDismissed = true },
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 10.dp)
        )

        // Full-width Filter & Sort Chip Strips
        SearchFilterAndSortHeader(
            availabilityFilter = availabilityFilter,
            onSelectAvailability = { availabilityFilter = it },
            mediaTypeFilter = mediaTypeFilter,
            onSelectMediaType = { mediaTypeFilter = it },
            watchlistFilter = watchlistFilter,
            onSelectWatchlist = { watchlistFilter = it },
            ratingFilter = ratingFilter,
            onSelectRating = { ratingFilter = it },
            sortOption = sortOption,
            onSelectSort = { sortOption = it },
            resultCount = filteredAndSortedResults.size,
            isFetchingOnline = isFetchingOnline,
            onDismiss = onDismiss
        )

        HorizontalDivider(color = Color(0xFF161B26), thickness = 1.dp)

        // Non-blocking inline remote search status bar (never hides 0 ms local Drive results)
        if (isFetchingOnline) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianOverlaySurface)
                    .padding(horizontal = 28.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PacedLoadingSpinner(
                    size = 13.dp,
                    strokeWidth = 1.8.dp,
                    color = IceBlueIcon
                )
                Text(
                    text = "Searching IMDb & external catalogs...",
                    color = SlateSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            HorizontalDivider(color = Color(0xFF171C28), thickness = 1.dp)
        }

        // Responsive Adaptive Portrait Poster Card Grid
        val inDriveResults = remember(filteredAndSortedResults) {
            filteredAndSortedResults.filter { it.isInDrive }
        }
        val cloudResults = remember(filteredAndSortedResults) {
            filteredAndSortedResults.filter { !it.isInDrive }
        }

        if (filteredAndSortedResults.isEmpty()) {
            SearchEmptyState(
                cleanQuery = cleanQuery,
                isFetchingOnline = isFetchingOnline,
                hasActiveFilters = hasActiveFilters,
                mergedResultsNotEmpty = mergedResults.isNotEmpty(),
                onResetFilters = {
                    availabilityFilter = SearchAvailabilityFilter.ALL
                    mediaTypeFilter = SearchMediaTypeFilter.ALL_TYPES
                    watchlistFilter = SearchWatchlistFilter.ANY_STATUS
                    ratingFilter = SearchRatingFilter.ANY
                    sortOption = SearchSortOption.RELEVANCE
                }
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 192.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(26.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 36.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 28.dp)
            ) {
                // -------------------------------------------------------------
                // SECTION 1: IN DRIVE MEDIA (Available for instant Drive streaming)
                // -------------------------------------------------------------
                val showDriveSection = availabilityFilter == SearchAvailabilityFilter.ALL ||
                    availabilityFilter == SearchAvailabilityFilter.IN_DRIVE

                if (showDriveSection) {
                    val driveCountLabel = if (inDriveResults.size == 1) "1 title" else "${inDriveResults.size} titles"
                    item(
                        key = "header_in_drive",
                        span = { GridItemSpan(maxLineSpan) }
                    ) {
                        SearchSectionHeader(
                            icon = Icons.Rounded.Folder,
                            iconTint = Color(0xFF34D399),
                            title = "In Drive Media",
                            countText = driveCountLabel
                        )
                    }

                    if (inDriveResults.isNotEmpty()) {
                        items(
                            items = inDriveResults,
                            key = { item -> "drive_${item.id}_${item.mediaType.name}" }
                        ) { item ->
                            SearchPortraitMediaCard(
                                result = item,
                                userEmail = userEmail,
                                accessToken = accessToken,
                                searchQuery = searchQuery,
                                onCardClick = {
                                    if (searchQuery.trim().isNotBlank()) {
                                        DesktopSearchHistoryManager.recordSearchQuery(userEmail, searchQuery)
                                    }
                                    if (item.mediaType == SearchMediaType.EPISODE) {
                                        val parent = item.parentSeriesItem ?: item.driveMediaItem
                                        if (parent != null) onOpenDriveSeries(parent, item.episodeId)
                                    } else {
                                        onSelectResultForDetail(item)
                                    }
                                }
                            )
                        }
                    } else if (availabilityFilter == SearchAvailabilityFilter.ALL && cloudResults.isNotEmpty()) {
                        item(
                            key = "empty_drive_note",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            DriveEmptyInlineNote(cleanQuery = cleanQuery)
                        }
                    }
                }

                // -------------------------------------------------------------
                // SECTION 2: SEARCHED FROM THE CLOUD (External TMDB / IMDb catalog)
                // -------------------------------------------------------------
                val showCloudSection = availabilityFilter == SearchAvailabilityFilter.ALL ||
                    availabilityFilter == SearchAvailabilityFilter.NOT_IN_DRIVE

                if (showCloudSection && (cloudResults.isNotEmpty() || availabilityFilter == SearchAvailabilityFilter.NOT_IN_DRIVE)) {
                    if (showDriveSection) {
                        item(
                            key = "divider_between_sections",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp, bottom = 2.dp)
                            ) {
                                HorizontalDivider(color = Color(0xFF1E2638), thickness = 1.dp)
                            }
                        }
                    }

                    val cloudCountLabel = if (cloudResults.size == 1) "1 title" else "${cloudResults.size} titles"
                    item(
                        key = "header_cloud",
                        span = { GridItemSpan(maxLineSpan) }
                    ) {
                        SearchSectionHeader(
                            icon = Icons.Rounded.TravelExplore,
                            iconTint = IceBlueText,
                            title = "Searched from the Cloud",
                            countText = cloudCountLabel
                        )
                    }

                    if (cloudResults.isNotEmpty()) {
                        items(
                            items = cloudResults,
                            key = { item -> "cloud_${item.id}_${item.externalSource}_${item.mediaType.name}" }
                        ) { item ->
                            SearchPortraitMediaCard(
                                result = item,
                                userEmail = userEmail,
                                accessToken = accessToken,
                                searchQuery = searchQuery,
                                onCardClick = {
                                    if (searchQuery.trim().isNotBlank()) {
                                        DesktopSearchHistoryManager.recordSearchQuery(userEmail, searchQuery)
                                    }
                                    onSelectResultForDetail(item)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// SECTION HEADERS & GRID ROW HELPERS
// -----------------------------------------------------------------------------

@Composable
private fun SearchSectionHeader(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    countText: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(18.dp)
        )

        Text(
            text = title,
            color = TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = countText,
            color = ClotubeStudioTokens.TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            style = ClotubeStudioTokens.TabularNumericStyle
        )
    }
}

@Composable
private fun DriveEmptyInlineNote(cleanQuery: String) {
    Text(
        text = "No matching files in Google Drive for \"$cleanQuery\"",
        color = SlateMuted,
        fontSize = 12.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    )
}

@Composable
private fun SearchEmptyState(
    cleanQuery: String,
    isFetchingOnline: Boolean,
    hasActiveFilters: Boolean,
    mergedResultsNotEmpty: Boolean,
    onResetFilters: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 60.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(ClotubeStudioTokens.ElevatedSurface),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isFetchingOnline) Icons.Rounded.TravelExplore else Icons.Rounded.SearchOff,
                    contentDescription = null,
                    tint = if (isFetchingOnline) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextMuted,
                    modifier = Modifier.size(26.dp)
                )
            }
            Text(
                text = when {
                    isFetchingOnline -> "Checking external catalogs for \"$cleanQuery\"..."
                    hasActiveFilters && mergedResultsNotEmpty ->
                        "No results match the active filters for \"$cleanQuery\""
                    else -> "No results found for \"$cleanQuery\""
                },
                color = ClotubeStudioTokens.TextSecondary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            if (hasActiveFilters && mergedResultsNotEmpty) {
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = ClotubeStudioTokens.ElevatedSurface,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .clickable { onResetFilters() }
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Text(
                        text = "Reset Filters",
                        color = ClotubeStudioTokens.SoftIce,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// COMPACT FILTERS TRIGGER & POPOVER MENU
// -----------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchFilterAndSortHeader(
    availabilityFilter: SearchAvailabilityFilter,
    onSelectAvailability: (SearchAvailabilityFilter) -> Unit,
    mediaTypeFilter: SearchMediaTypeFilter,
    onSelectMediaType: (SearchMediaTypeFilter) -> Unit,
    watchlistFilter: SearchWatchlistFilter,
    onSelectWatchlist: (SearchWatchlistFilter) -> Unit,
    ratingFilter: SearchRatingFilter,
    onSelectRating: (SearchRatingFilter) -> Unit,
    sortOption: SearchSortOption,
    onSelectSort: (SearchSortOption) -> Unit,
    resultCount: Int,
    isFetchingOnline: Boolean,
    onDismiss: () -> Unit = {}
) {
    var isFilterMenuOpen by remember { mutableStateOf(false) }

    val activeFilterCount = listOf(
        availabilityFilter != SearchAvailabilityFilter.ALL,
        mediaTypeFilter != SearchMediaTypeFilter.ALL_TYPES,
        watchlistFilter != SearchWatchlistFilter.ANY_STATUS,
        ratingFilter != SearchRatingFilter.ANY,
        sortOption != SearchSortOption.RELEVANCE
    ).count { it }

    val arrowRotation by animateFloatAsState(
        targetValue = if (isFilterMenuOpen) 180f else 0f,
        animationSpec = tween(160),
        label = "FiltersArrowRotation"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ClotubeStudioTokens.VoidCanvas)
            .padding(horizontal = 28.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Filters Menu Trigger + Anchored Popover
            Box {
                val triggerInteraction = remember { MutableInteractionSource() }
                val triggerHovered by triggerInteraction.collectIsHoveredAsState()
                val isTriggerHighlighted = isFilterMenuOpen || activeFilterCount > 0

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = when {
                        isTriggerHighlighted -> ClotubeStudioTokens.ElevatedHover
                        triggerHovered -> ClotubeStudioTokens.ElevatedHover
                        else -> ClotubeStudioTokens.ElevatedSurface
                    },
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isTriggerHighlighted) {
                            ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.55f)
                        } else {
                            ClotubeStudioTokens.HairlineDivider
                        }
                    ),
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(
                            interactionSource = triggerInteraction,
                            indication = null
                        ) { isFilterMenuOpen = !isFilterMenuOpen }
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Filters",
                            tint = if (activeFilterCount > 0) {
                                ClotubeStudioTokens.CinemaCobalt
                            } else {
                                ClotubeStudioTokens.TextSecondary
                            },
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Filters",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (activeFilterCount > 0) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(ClotubeStudioTokens.CinemaCobalt)
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "$activeFilterCount",
                                    color = Color(0xFF07090E),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = ClotubeStudioTokens.TabularNumericStyle
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = ClotubeStudioTokens.TextSecondary,
                            modifier = Modifier
                                .size(15.dp)
                                .graphicsLayer { rotationZ = arrowRotation }
                        )
                    }
                }

                if (isFilterMenuOpen) {
                    val offsetY = with(LocalDensity.current) { 38.dp.roundToPx() }
                    Popup(
                        alignment = Alignment.TopEnd,
                        offset = IntOffset(x = 0, y = offsetY),
                        onDismissRequest = { isFilterMenuOpen = false },
                        properties = PopupProperties(focusable = true)
                    ) {
                        LiquidGlassMorphContainer(
                            visible = isFilterMenuOpen,
                            seedSize = 28.dp,
                            targetCornerRadius = 14.dp,
                            transformOrigin = TransformOrigin(0.88f, 0.0f),
                            animateOnMount = true,
                            consumeClicksWhenVisible = false,
                            modifier = Modifier.width(330.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Filters & Sort",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (activeFilterCount > 0) {
                                        Text(
                                            text = "Reset",
                                            color = ClotubeStudioTokens.CinemaCobalt,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(5.dp))
                                                .clickable {
                                                    onSelectAvailability(SearchAvailabilityFilter.ALL)
                                                    onSelectMediaType(SearchMediaTypeFilter.ALL_TYPES)
                                                    onSelectWatchlist(SearchWatchlistFilter.ANY_STATUS)
                                                    onSelectRating(SearchRatingFilter.ANY)
                                                    onSelectSort(SearchSortOption.RELEVANCE)
                                                }
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }

                                HorizontalDivider(
                                    color = ClotubeStudioTokens.HairlineDivider,
                                    thickness = 1.dp
                                )

                                FilterMenuSection(
                                    title = "AVAILABILITY",
                                    options = SearchAvailabilityFilter.entries,
                                    selected = availabilityFilter,
                                    labelOf = { it.label },
                                    onSelect = onSelectAvailability
                                )

                                FilterMenuSection(
                                    title = "MEDIA TYPE",
                                    options = SearchMediaTypeFilter.entries,
                                    selected = mediaTypeFilter,
                                    labelOf = { it.label },
                                    onSelect = onSelectMediaType
                                )

                                FilterMenuSection(
                                    title = "WATCHLIST STATUS",
                                    options = SearchWatchlistFilter.entries,
                                    selected = watchlistFilter,
                                    labelOf = { it.label },
                                    onSelect = onSelectWatchlist
                                )

                                FilterMenuSection(
                                    title = "RATING",
                                    options = SearchRatingFilter.entries,
                                    selected = ratingFilter,
                                    labelOf = { it.label },
                                    onSelect = onSelectRating
                                )

                                FilterMenuSection(
                                    title = "SORT BY",
                                    options = SearchSortOption.entries,
                                    selected = sortOption,
                                    labelOf = { it.label },
                                    onSelect = onSelectSort
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = if (isFetchingOnline && resultCount == 0) "..." else "$resultCount found",
                color = ClotubeStudioTokens.TextMuted,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                style = ClotubeStudioTokens.TabularNumericStyle
            )

            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF12151E))
                    .border(1.dp, Color(0xFF1E2433), CircleShape)
                    .clickable { onDismiss() }
                    .pointerHoverIcon(PointerIcon.Hand),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close search",
                    tint = Color(0xFF94A3B8),
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> FilterMenuSection(
    title: String,
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            color = ClotubeStudioTokens.TextMuted,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            options.forEach { option ->
                FilterMenuOptionPill(
                    label = labelOf(option),
                    selected = option == selected,
                    onClick = { onSelect(option) }
                )
            }
        }
    }
}

@Composable
private fun FilterMenuOptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val bgColor by animateColorAsState(
        targetValue = when {
            selected -> ClotubeStudioTokens.StudioWhite
            hovered -> ClotubeStudioTokens.ElevatedHover
            else -> Color(0xFF0A0D14)
        },
        animationSpec = tween(140),
        label = "FilterMenuPillBg"
    )

    val textColor by animateColorAsState(
        targetValue = when {
            selected -> ClotubeStudioTokens.StudioWhiteInk
            hovered -> ClotubeStudioTokens.TextPrimary
            else -> ClotubeStudioTokens.TextSecondary
        },
        animationSpec = tween(140),
        label = "FilterMenuPillText"
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = bgColor,
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand)
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

// -----------------------------------------------------------------------------
// PORTRAIT POSTER CARD & INLINE WATCHLIST DROPDOWN
// -----------------------------------------------------------------------------

private fun resolveEffectiveWatchlistStatus(
    userEmail: String,
    item: GlobalSearchResult,
    savedStatus: WatchlistStatus?
): WatchlistStatus? {
    if (savedStatus != null) return savedStatus
    if (!item.isInDrive || (item.mediaType != SearchMediaType.EPISODE && item.mediaType != SearchMediaType.MOVIE)) {
        return null
    }
    val mediaId = if (item.mediaType == SearchMediaType.EPISODE) {
        item.episodeId ?: item.driveMediaItem?.id
    } else {
        item.driveMediaItem?.id ?: item.id
    }?.trim()?.takeIf { it.isNotBlank() && !DesktopWatchlistManager.isExternalCanonicalId(it) }
        ?: return null
    val resolvedYear = item.year.ifBlank { item.driveMediaItem?.releaseYear.orEmpty() }
    val resolvedExternalId = item.imdbId.ifBlank { item.externalId }.ifBlank { null }
    val parentTitle = item.parentSeriesItem?.title.orEmpty()
    val parentDriveId = item.parentSeriesItem?.id
    val parentYear = item.year.ifBlank { item.parentSeriesItem?.releaseYear.orEmpty() }
    val isExplicitlyRemoved =
        DesktopWatchlistManager.isExplicitlyRemovedFromWatchlist(
            email = userEmail,
            title = item.title,
            driveId = mediaId,
            year = resolvedYear,
            externalId = resolvedExternalId
        ) ||
        (parentTitle.isNotBlank() && DesktopWatchlistManager.isExplicitlyRemovedFromWatchlist(
            email = userEmail,
            title = parentTitle,
            driveId = parentDriveId,
            year = parentYear,
            externalId = resolvedExternalId
        ))
    return if (!isExplicitlyRemoved && DesktopWatchHistoryManager.isEpisodeWatched(userEmail, mediaId)) {
        WatchlistStatus.WATCHED
    } else {
        null
    }
}

@Composable
fun SearchPortraitMediaCard(
    result: GlobalSearchResult,
    userEmail: String,
    accessToken: String,
    searchQuery: String,
    onCardClick: () -> Unit
) {
    val posterTransitionState = LocalPosterTransitionState.current
    var posterBounds by remember { mutableStateOf<Rect?>(null) }

    val cardInteraction = remember { MutableInteractionSource() }
    val isHovered by cardInteraction.collectIsHoveredAsState()
    val isPressed by cardInteraction.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.985f
            isHovered -> 1.02f
            else -> 1.0f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "PortraitCardScale"
    )

    val shadowElevation by animateDpAsState(
        targetValue = if (isHovered) 12.dp else 0.dp,
        animationSpec = tween(150),
        label = "PortraitPosterShadow"
    )

    val hoverBorderProgress by animateFloatAsState(
        targetValue = if (isHovered) 1f else 0f,
        animationSpec = tween(150),
        label = "PortraitPosterHoverBorder"
    )

    val knownDrivePosterUrl = if (result.isInDrive) {
        (result.driveMediaItem ?: result.parentSeriesItem)?.thumbnailUrl?.takeIf { it.isNotBlank() }
    } else null
    val isDriveEpisodePoster = result.isInDrive &&
        result.mediaType == SearchMediaType.EPISODE &&
        result.posterUrl.isNotBlank() &&
        (knownDrivePosterUrl == null || result.posterUrl != knownDrivePosterUrl)
    val candidatePosters = result.candidatePosterUrls.filter {
        it.isNotBlank() && (it != result.backdropUrl || it == knownDrivePosterUrl || isDriveEpisodePoster)
    }
    val distinctResultPoster = result.posterUrl.takeIf {
        it.isNotBlank() && (it != result.backdropUrl || it == knownDrivePosterUrl || isDriveEpisodePoster)
    } ?: candidatePosters.firstOrNull()
    val distinctResultFallback = result.fallbackPosterUrl?.takeIf {
        it.isNotBlank() && (it != result.backdropUrl || it == knownDrivePosterUrl || isDriveEpisodePoster) &&
            it != distinctResultPoster
    } ?: candidatePosters.firstOrNull { it != distinctResultPoster }

    // Bulletproof On-Card Poster Backfill when neither posterUrl nor fallbackPosterUrl is usable
    var backfilledPair by remember(result.id, result.title) { mutableStateOf<PosterPair?>(null) }
    LaunchedEffect(result.id, result.title, distinctResultPoster, distinctResultFallback) {
        if (distinctResultPoster == null && distinctResultFallback == null) {
            backfilledPair = DesktopOnlineMetadataResolver.resolveBulletproofPoster(
                rawTitle = result.title,
                year = result.year.ifBlank { null },
                isSeries = result.isSeries
            )
        }
    }

    val distinctBackfillPrimary = backfilledPair?.primaryUrl?.takeIf { it.isNotBlank() && it != result.backdropUrl }
    val effectivePrimaryUrl = distinctResultPoster
        ?: distinctResultFallback
        ?: distinctBackfillPrimary
    val effectiveFallbackUrl = listOf(
        distinctResultFallback,
        backfilledPair?.fallbackUrl?.takeIf { it.isNotBlank() && it != result.backdropUrl }
    ).firstOrNull { it != null && it != effectivePrimaryUrl }

    val posterBitmap = rememberThumbnailBitmap(
        primaryUrl = effectivePrimaryUrl,
        fallbackUrl = effectiveFallbackUrl,
        accessToken = accessToken,
        userEmail = userEmail,
        size = ThumbnailSize.CARD,
        cacheKeyPrefix = "search_poster_${result.id}"
    )

    val subtitleText = remember(result) {
        if (result.mediaType == SearchMediaType.EPISODE) {
            val epCode = if (result.seasonNumber != null && result.episodeNumber != null) {
                "S%02dE%02d".format(result.seasonNumber, result.episodeNumber)
            } else {
                "Episode"
            }
            val parentName = result.parentSeriesItem?.title?.takeIf { it.isNotBlank() }
                ?: result.originalTitle.ifBlank { "Series" }
            "$epCode • $parentName"
        } else {
            val rawGenre = result.genre
                .ifBlank { result.driveMediaItem?.genre.orEmpty() }
                .ifBlank { result.parentSeriesItem?.genre.orEmpty() }
            val genreSummary = rawGenre.split("•", ",")
                .map { it.trim() }
                .filter {
                    it.isNotBlank() &&
                    !it.equals("Movie", ignoreCase = true) &&
                    !it.equals("Series", ignoreCase = true) &&
                    !it.equals("TV Series", ignoreCase = true)
                }
                .take(2)
                .joinToString(" • ")
            val typeLabel = if (result.mediaType == SearchMediaType.TV_SERIES || result.isSeries) "Series" else "Movie"
            if (genreSummary.isNotBlank()) {
                listOfNotNull(
                    result.year.takeIf { it.isNotBlank() },
                    typeLabel,
                    genreSummary
                ).joinToString(" • ")
            } else {
                "${result.year.ifBlank { "—" }} • $typeLabel"
            }
        }
    }

    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val historyRevision = DesktopWatchHistoryManager.historyRevision.intValue
    val savedStatus = remember(
        result.id,
        result.externalId,
        result.imdbId,
        result.year,
        result.isInDrive,
        result.matchedProviderIds,
        result.title,
        watchlistRevision,
        userEmail
    ) {
        DesktopWatchlistManager.getStatusForSearchResult(userEmail, result)
    }
    val currentStatus = remember(
        result.id,
        result.externalId,
        result.imdbId,
        result.year,
        result.isInDrive,
        result.matchedProviderIds,
        result.title,
        savedStatus,
        watchlistRevision,
        historyRevision,
        userEmail
    ) {
        resolveEffectiveWatchlistStatus(userEmail, result, savedStatus)
    }
    val canRemoveFromWatchlist = savedStatus != null && savedStatus != WatchlistStatus.UNWATCHED

    var isDropdownExpanded by remember(result.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        // Clickable Card Body (Borderless 2:3 Poster + Editorial Title/Metadata)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = {
                        posterTransitionState?.launchFrom(
                            mediaId = result.id,
                            bounds = posterBounds,
                            posterUrl = effectivePrimaryUrl,
                            fallbackPosterUrl = effectiveFallbackUrl
                        )
                        onCardClick()
                    }
                )
                .pointerHoverIcon(PointerIcon.Hand)
        ) {
            // 2:3 Portrait Poster Frame (Borderless at rest)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .trackPosterBounds { posterBounds = it }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .shadow(
                        elevation = shadowElevation,
                        shape = RoundedCornerShape(10.dp),
                        ambientColor = Color(0x99000000),
                        spotColor = Color(0x99000000)
                    )
                    .clip(RoundedCornerShape(10.dp))
                    .background(ClotubeStudioTokens.ElevatedSurface)
                    .then(
                        if (hoverBorderProgress > 0f) {
                            Modifier.border(
                                width = 1.dp,
                                color = Color.White.copy(alpha = (0x24 / 255f) * hoverBorderProgress),
                                shape = RoundedCornerShape(10.dp)
                            )
                        } else {
                            Modifier
                        }
                    )
            ) {
                if (posterBitmap != null) {
                    Image(
                        bitmap = posterBitmap,
                        contentDescription = result.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    TypographicFallbackPoster(
                        title = result.title,
                        year = result.year.takeIf { it.isNotBlank() },
                        isSeries = result.mediaType == SearchMediaType.TV_SERIES || result.isSeries,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Top-Left Availability Pill (only shown when in Google Drive)
                if (result.isInDrive) {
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
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF10B981))
                            )
                            Text(
                                text = "In Drive",
                                color = Color(0xFF34D399),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Top-Right Rating Badge (borderless translucent pill)
                if (result.rating > 0.0) {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = Color(0xCC090D14),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = "Rating",
                                tint = StarAmber,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = "%.1f".format(result.rating),
                                color = TextPrimary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                style = ClotubeStudioTokens.TabularNumericStyle
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Editorial Title + Year/Type Metadata
            Text(
                text = result.title,
                color = ClotubeStudioTokens.TextPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitleText,
                color = ClotubeStudioTokens.TextMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = ClotubeStudioTokens.TabularNumericStyle
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Inline "Add to Watchlist" 4-Item Dropdown Trigger + Anchored Popup
        WatchlistCardDropdownButton(
            currentStatus = currentStatus,
            canRemove = canRemoveFromWatchlist,
            isDropdownExpanded = isDropdownExpanded,
            onToggleExpand = { isDropdownExpanded = !isDropdownExpanded },
            onDismissRequest = { isDropdownExpanded = false },
            onSelectStatus = { chosenStatus ->
                isDropdownExpanded = false
                if (searchQuery.trim().isNotBlank()) {
                    DesktopSearchHistoryManager.recordSearchQuery(userEmail, searchQuery)
                }
                val saved = DesktopWatchlistManager.setSearchResultWatchlistStatus(
                    email = userEmail,
                    result = result,
                    newStatus = chosenStatus
                )
                if (saved) {
                    CoroutineScope(Dispatchers.IO + NonCancellable).launch {
                        DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
                    }
                }
            },
            onRemoveFromWatchlist = {
                isDropdownExpanded = false
                if (searchQuery.trim().isNotBlank()) {
                    DesktopSearchHistoryManager.recordSearchQuery(userEmail, searchQuery)
                }
                DesktopWatchlistManager.removeSearchResultFromWatchlist(
                    email = userEmail,
                    accessToken = accessToken,
                    result = result
                )
            }
        )
    }
}

@Composable
private fun WatchlistCardDropdownButton(
    currentStatus: WatchlistStatus?,
    canRemove: Boolean,
    isDropdownExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onDismissRequest: () -> Unit,
    onSelectStatus: (WatchlistStatus) -> Unit,
    onRemoveFromWatchlist: () -> Unit
) {
    val triggerInteraction = remember { MutableInteractionSource() }
    val triggerHovered by triggerInteraction.collectIsHoveredAsState()
    val triggerPressed by triggerInteraction.collectIsPressedAsState()

    val isUnset = currentStatus == null || currentStatus == WatchlistStatus.UNWATCHED
    val (baseBg, baseBorder, iconColor, textColor, leadingIcon, labelText) = when (currentStatus) {
        WatchlistStatus.WATCHED -> WatchlistButtonStyle(
            bg = if (triggerHovered || isDropdownExpanded) Color(0x2B10B981) else Color(0x1F10B981),
            border = if (triggerHovered || isDropdownExpanded) Color(0x6634D399) else Color(0x4510B981),
            iconTint = EmeraldIcon,
            textTint = EmeraldText,
            icon = Icons.Rounded.CheckCircle,
            label = "Watched"
        )
        WatchlistStatus.WATCH_LATER -> WatchlistButtonStyle(
            bg = if (triggerHovered || isDropdownExpanded) Color(0x305B9BF8) else Color(0x205B9BF8),
            border = if (triggerHovered || isDropdownExpanded) Color(0x7093C5FD) else Color(0x475B9BF8),
            iconTint = IceBlueIcon,
            textTint = IceBlueText,
            icon = Icons.Rounded.Bookmark,
            label = "Watch Later"
        )
        WatchlistStatus.REWATCH -> WatchlistButtonStyle(
            bg = if (triggerHovered || isDropdownExpanded) Color(0x29FFFFFF) else Color(0x16FFFFFF),
            border = if (triggerHovered || isDropdownExpanded) Color(0x52FFFFFF) else Color(0x2CFFFFFF),
            iconTint = SilverIcon,
            textTint = SilverText,
            icon = Icons.Rounded.Replay,
            label = "Rewatch"
        )
        WatchlistStatus.UNWATCHED, null -> WatchlistButtonStyle(
            bg = when {
                isDropdownExpanded -> Color(0x2B5B9BF8)
                triggerHovered -> Color(0x20FFFFFF)
                else -> Color(0x12FFFFFF)
            },
            border = when {
                isDropdownExpanded -> Color(0x6B93C5FD)
                triggerHovered -> Color(0x38FFFFFF)
                else -> Color(0x20FFFFFF)
            },
            iconTint = if (isDropdownExpanded) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextSecondary,
            textTint = if (isDropdownExpanded || triggerHovered) Color.White else Color(0xFFE2E8F0),
            icon = Icons.Rounded.Add,
            label = "Add to Watchlist"
        )
    }

    val animatedBg by animateColorAsState(
        targetValue = baseBg,
        animationSpec = tween(durationMillis = 160, easing = FluidMotionKit.CinemaDecel),
        label = "watchlistTriggerBg"
    )
    val animatedBorder by animateColorAsState(
        targetValue = baseBorder,
        animationSpec = tween(durationMillis = 160, easing = FluidMotionKit.CinemaDecel),
        label = "watchlistTriggerBorder"
    )
    val triggerScale by animateFloatAsState(
        targetValue = if (triggerPressed) 0.955f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "watchlistTriggerScale"
    )

    var triggerWidthPx by remember { mutableIntStateOf(0) }
    var triggerHeightPx by remember { mutableIntStateOf(0) }

    val chevronRotation by animateFloatAsState(
        targetValue = if (isDropdownExpanded) 180f else 0f,
        animationSpec = FluidMotionKit.SilkSpring,
        label = "watchlistChevronRotation"
    )

    Box(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged {
                    triggerWidthPx = it.width
                    triggerHeightPx = it.height
                }
                .height(31.dp)
                .graphicsLayer {
                    scaleX = triggerScale
                    scaleY = triggerScale
                }
                .clip(RoundedCornerShape(10.dp))
                .background(animatedBg)
                .border(1.dp, animatedBorder, RoundedCornerShape(10.dp))
                .clickable(
                    interactionSource = triggerInteraction,
                    indication = null,
                    onClick = onToggleExpand
                )
                .pointerHoverIcon(PointerIcon.Hand)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = iconColor,
                        modifier = Modifier.size(13.5.dp)
                    )
                    Text(
                        text = labelText,
                        color = textColor,
                        fontSize = 11.5.sp,
                        fontWeight = if (isUnset) FontWeight.Medium else FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Watchlist options",
                    tint = when {
                        isDropdownExpanded && isUnset -> ClotubeStudioTokens.SoftIce
                        isUnset -> ClotubeStudioTokens.TextSecondary
                        else -> textColor.copy(alpha = 0.85f)
                    },
                    modifier = Modifier
                        .size(15.dp)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin.Center
                            rotationZ = chevronRotation
                        }
                )
            }
        }

        WatchlistAnimatedPopupMenu(
            isDropdownExpanded = isDropdownExpanded,
            currentStatus = currentStatus,
            canRemove = canRemove,
            triggerWidthPx = triggerWidthPx,
            triggerHeightPx = triggerHeightPx,
            fallbackHeightDp = 31.dp,
            onDismissRequest = onDismissRequest,
            onSelectStatus = onSelectStatus,
            onRemoveFromWatchlist = onRemoveFromWatchlist
        )
    }
}

@Composable
private fun WatchlistAnimatedPopupMenu(
    isDropdownExpanded: Boolean,
    currentStatus: WatchlistStatus?,
    canRemove: Boolean,
    triggerWidthPx: Int,
    triggerHeightPx: Int,
    fallbackHeightDp: androidx.compose.ui.unit.Dp,
    onDismissRequest: () -> Unit,
    onSelectStatus: (WatchlistStatus) -> Unit,
    onRemoveFromWatchlist: () -> Unit
) {
    var isMenuMounted by remember { mutableStateOf(false) }

    LaunchedEffect(isDropdownExpanded) {
        if (isDropdownExpanded) {
            isMenuMounted = true
        } else if (isMenuMounted) {
            delay(240L)
            isMenuMounted = false
        }
    }

    if (isDropdownExpanded || isMenuMounted) {
        val density = LocalDensity.current
        val haloPadding = 8.dp
        val haloPaddingPx = with(density) { haloPadding.roundToPx() }
        val menuWidth = with(density) { triggerWidthPx.toDp() }
        val gapPx = with(density) { 6.dp.roundToPx() }
        val fallbackHeightPx = with(density) { fallbackHeightDp.roundToPx() }
        val popupOffsetY = (if (triggerHeightPx > 0) triggerHeightPx else fallbackHeightPx) + gapPx - haloPaddingPx
        val isAddedToWatchlist = canRemove
        val glassDividerBrush = remember {
            Brush.horizontalGradient(
                colors = listOf(Color.Transparent, Color(0x28FFFFFF), Color.Transparent)
            )
        }

        Popup(
            alignment = Alignment.TopStart,
            offset = IntOffset(-haloPaddingPx, popupOffsetY),
            onDismissRequest = onDismissRequest,
            properties = PopupProperties(focusable = true)
        ) {
            Box(modifier = Modifier.padding(haloPadding)) {
                LiquidGlassMorphContainer(
                    visible = isDropdownExpanded,
                    seedSize = 26.dp,
                    targetCornerRadius = 15.dp,
                    transformOrigin = TransformOrigin(0.5f, 0f),
                    liftOffsetDp = 6f,
                    animateOnMount = true,
                    consumeClicksWhenVisible = true,
                    modifier = Modifier.width(if (triggerWidthPx > 0) menuWidth else 206.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                    ) {
                        WatchlistDropdownMenuItem(
                            label = "Watched",
                            icon = Icons.Rounded.CheckCircle,
                            iconColor = EmeraldIcon,
                            activeTextColor = EmeraldText,
                            activeBorderColor = EmeraldBorder,
                            hoverBg = EmeraldFill,
                            isActive = currentStatus == WatchlistStatus.WATCHED,
                            isMenuExpanded = isDropdownExpanded,
                            itemIndex = 0,
                            onClick = { onSelectStatus(WatchlistStatus.WATCHED) }
                        )
                        WatchlistDropdownMenuItem(
                            label = "Watch Later",
                            icon = Icons.Rounded.Bookmark,
                            iconColor = IceBlueIcon,
                            activeTextColor = IceBlueText,
                            activeBorderColor = IceBlueBorder,
                            hoverBg = IceBlueFill,
                            isActive = currentStatus == WatchlistStatus.WATCH_LATER,
                            isMenuExpanded = isDropdownExpanded,
                            itemIndex = 1,
                            onClick = { onSelectStatus(WatchlistStatus.WATCH_LATER) }
                        )
                        WatchlistDropdownMenuItem(
                            label = "Rewatch",
                            icon = Icons.Rounded.Replay,
                            iconColor = SilverIcon,
                            activeTextColor = SilverText,
                            activeBorderColor = SilverBorder,
                            hoverBg = Color(0x1CFFFFFF),
                            isActive = currentStatus == WatchlistStatus.REWATCH,
                            isMenuExpanded = isDropdownExpanded,
                            itemIndex = 2,
                            onClick = { onSelectStatus(WatchlistStatus.REWATCH) }
                        )

                        if (isAddedToWatchlist) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 5.dp, horizontal = 10.dp)
                                    .height(1.dp)
                                    .background(glassDividerBrush)
                            )

                            WatchlistDropdownMenuItem(
                                label = "Remove from Watchlist",
                                icon = Icons.Rounded.DeleteOutline,
                                iconColor = RoseText,
                                activeTextColor = RoseText,
                                activeBorderColor = Color(0x4DFB7185),
                                hoverBg = Color(0x24E11D48),
                                isActive = false,
                                isDestructive = true,
                                isMenuExpanded = isDropdownExpanded,
                                itemIndex = 3,
                                onClick = onRemoveFromWatchlist
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class WatchlistButtonStyle(
    val bg: Color,
    val border: Color,
    val iconTint: Color,
    val textTint: Color,
    val icon: ImageVector,
    val label: String
)

@Composable
private fun WatchlistDropdownMenuItem(
    label: String,
    icon: ImageVector,
    iconColor: Color,
    activeTextColor: Color,
    activeBorderColor: Color,
    hoverBg: Color,
    isActive: Boolean,
    isDestructive: Boolean = false,
    isMenuExpanded: Boolean,
    itemIndex: Int,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()

    val itemAlpha = remember { Animatable(0f) }
    val itemOffsetY = remember { Animatable(-5f) }

    LaunchedEffect(isMenuExpanded) {
        if (isMenuExpanded) {
            itemAlpha.snapTo(0f)
            itemOffsetY.snapTo(-5f)
            delay(18L * itemIndex)
            coroutineScope {
                launch {
                    itemAlpha.animateTo(
                        1f,
                        tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel)
                    )
                }
                launch {
                    itemOffsetY.animateTo(0f, FluidMotionKit.SilkSpring)
                }
            }
        }
    }

    val rowScale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "watchlistRowScale"
    )
    val rowBg by animateColorAsState(
        targetValue = when {
            isActive && hovered -> hoverBg.copy(alpha = (hoverBg.alpha + 0.08f).coerceAtMost(0.32f))
            isActive -> hoverBg
            hovered -> if (isDestructive) hoverBg else Color(0x16FFFFFF)
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 140, easing = FluidMotionKit.CinemaDecel),
        label = "watchlistRowBg"
    )
    val rowBorder by animateColorAsState(
        targetValue = when {
            isActive -> activeBorderColor
            hovered -> if (isDestructive) activeBorderColor else Color(0x28FFFFFF)
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 140, easing = FluidMotionKit.CinemaDecel),
        label = "watchlistRowBorder"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = itemAlpha.value
                translationY = itemOffsetY.value
                scaleX = rowScale
                scaleY = rowScale
            }
            .padding(horizontal = 6.dp, vertical = 1.5.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(rowBg)
            .border(1.dp, rowBorder, RoundedCornerShape(9.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 8.dp, vertical = 6.5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(
                            if (isDestructive) Color(0x1CE11D48) else iconColor.copy(alpha = if (isActive) 0.22f else 0.12f)
                        )
                        .border(
                            0.75.dp,
                            if (isDestructive) Color(0x38FB7185) else iconColor.copy(alpha = if (isActive) 0.44f else 0.20f),
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isActive) activeTextColor else iconColor,
                        modifier = Modifier.size(13.dp)
                    )
                }
                Text(
                    text = label,
                    color = when {
                        isActive -> activeTextColor
                        isDestructive && hovered -> Color(0xFFFECDD3)
                        isDestructive -> RoseText
                        else -> TextPrimary
                    },
                    fontSize = 11.5.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isActive) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Active",
                    tint = activeTextColor,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun WatchlistStatusPill(status: WatchlistStatus) {
    val (bg, border, textColor) = when (status) {
        WatchlistStatus.WATCHED -> Triple(EmeraldFill, EmeraldBorder, EmeraldText)
        WatchlistStatus.WATCH_LATER -> Triple(IceBlueFill, IceBlueBorder, IceBlueText)
        WatchlistStatus.REWATCH -> Triple(SilverFill, SilverBorder, SilverText)
        WatchlistStatus.UNWATCHED -> Triple(
            ObsidianDropdownSurface,
            Color(0x3364748B),
            SlateSecondary
        )
    }

    Surface(
        shape = RoundedCornerShape(5.dp),
        color = bg,
        border = BorderStroke(1.dp, border)
    ) {
        Text(
            text = status.label,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun RatingPill(rating: Double) {
    Surface(
        shape = RoundedCornerShape(5.dp),
        color = Color(0x21FBBF24),
        border = BorderStroke(1.dp, Color(0x47FBBF24))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Star,
                contentDescription = "Rating",
                tint = StarAmber,
                modifier = Modifier.size(11.dp)
            )
            Text(
                text = "%.1f".format(rating),
                color = StarAmber,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

// -----------------------------------------------------------------------------
// FULL-BLEED IMDb-LAYOUT TITLE DETAIL VIEW
// -----------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImdbStyleTitleDetailScreen(
    result: GlobalSearchResult,
    searchQuery: String,
    userEmail: String,
    accessToken: String,
    onCloseDetail: () -> Unit,
    onPlayMovie: (DesktopMediaItem) -> Unit,
    onOpenSeries: (DesktopMediaItem) -> Unit,
    onSelectRelatedTitle: (ImdbRelatedTitle) -> Unit = {},
    onTrailerFullscreenChanged: (Boolean) -> Unit = {},
    onNavigateToWatchlist: (WatchlistScrollTarget) -> Unit = {},
    onOpenTmdbSettings: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    var isPointerOverTrailers by remember(result.id) { mutableStateOf(false) }
    val detailCoroutineScope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(result.id) {
        scrollState.scrollTo(0)
        try {
            focusRequester.requestFocus()
        } catch (_: Throwable) {
        }
    }

    val knownImdbId = remember(result) {
        result.imdbId.takeIf { it.startsWith("tt") }
            ?: result.externalId.takeIf { it.startsWith("tt") }
    }
    val knownTmdbId = remember(result) {
        when {
            result.externalId.startsWith("tmdb_movie_") || result.externalId.startsWith("tmdb_tv_") ->
                result.externalId.substringAfterLast('_').toLongOrNull()
            else -> result.matchedProviderIds
                .firstOrNull { it.startsWith("tmdb_movie_") || it.startsWith("tmdb_tv_") }
                ?.substringAfterLast('_')
                ?.toLongOrNull()
        }
    }

    var detail by remember(result.id) {
        mutableStateOf(
            ImdbPageDetail(
                imdbId = knownImdbId.orEmpty(),
                tmdbId = knownTmdbId ?: -1L,
                title = result.title,
                originalTitle = result.originalTitle,
                year = result.year,
                imdbRating = if (result.rating > 0.0) String.format(java.util.Locale.US, "%.1f", result.rating) else "",
                posterUrl = result.posterUrl,
                fallbackPosterUrl = result.fallbackPosterUrl.orEmpty(),
                backdropUrl = result.backdropUrl,
                genres = result.genre.split(",", "•", "·").map { it.trim() }.filter { it.isNotBlank() },
                overview = result.overview,
                stars = result.castSubtitle.split(",").map { it.trim() }.filter { it.isNotBlank() }.take(4),
                isSeries = result.isSeries,
                ratingFromImdb = result.externalSource.equals("CINEMETA", ignoreCase = true) && result.rating > 0.0
            )
        )
    }
    var isLoadingDetail by remember(result.id) { mutableStateOf(true) }
    val savedTmdbCred by DesktopTmdbKeyManager.credentialState.collectAsState()
    val tmdbAuthError by DesktopTmdbKeyManager.authErrorState.collectAsState()
    val tmdbCredentialRevision by DesktopTmdbKeyManager.credentialRevision.collectAsState()
    val needsTmdbKey = savedTmdbCred.isBlank() || tmdbAuthError != null
    var detailBannerDismissed by remember(result.id, tmdbAuthError) { mutableStateOf(false) }

    LaunchedEffect(result.id, tmdbCredentialRevision) {
        isLoadingDetail = true
        try {
            detail = DesktopOnlineMetadataResolver.resolveImdbPageDetail(
                title = result.title,
                year = result.year.ifBlank { null },
                isSeries = result.isSeries,
                knownImdbId = knownImdbId,
                knownTmdbId = knownTmdbId,
                seedPosterUrl = result.posterUrl,
                seedFallbackPosterUrl = result.fallbackPosterUrl,
                seedBackdropUrl = result.backdropUrl,
                seedOverview = result.overview,
                seedRating = result.rating
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        } finally {
            isLoadingDetail = false
        }
    }

    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val historyRevision = DesktopWatchHistoryManager.historyRevision.intValue
    val savedStatus = remember(
        result.id,
        result.externalId,
        result.imdbId,
        result.year,
        result.isInDrive,
        result.matchedProviderIds,
        result.title,
        watchlistRevision,
        userEmail
    ) {
        DesktopWatchlistManager.getStatusForSearchResult(userEmail, result)
    }
    val currentStatus = remember(
        result.id,
        result.externalId,
        result.imdbId,
        result.year,
        result.isInDrive,
        result.matchedProviderIds,
        result.title,
        savedStatus,
        watchlistRevision,
        historyRevision,
        userEmail
    ) {
        resolveEffectiveWatchlistStatus(userEmail, result, savedStatus)
    }
    val canRemoveFromWatchlist = savedStatus != null && savedStatus != WatchlistStatus.UNWATCHED

    fun applyWatchlistStatus(status: WatchlistStatus) {
        if (searchQuery.trim().length >= 2) {
            DesktopSearchHistoryManager.recordSearchQuery(userEmail, searchQuery)
        }
        val saved = DesktopWatchlistManager.setSearchResultWatchlistStatus(
            email = userEmail,
            result = result,
            newStatus = status
        )
        if (saved) {
            CoroutineScope(Dispatchers.IO + NonCancellable).launch {
                DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
            }
        }
    }

    fun removeFromWatchlist() {
        if (searchQuery.trim().length >= 2) {
            DesktopSearchHistoryManager.recordSearchQuery(userEmail, searchQuery)
        }
        DesktopWatchlistManager.removeSearchResultFromWatchlist(
            email = userEmail,
            accessToken = accessToken,
            result = result
        )
    }

    var isTrailerActive by remember(result.id) { mutableStateOf(false) }
    var isResolvingTrailer by remember(result.id) { mutableStateOf(false) }
    var resolvedTrailerUrl by remember(result.id) { mutableStateOf<String?>(null) }
    var trailerPlaybackError by remember(result.id) { mutableStateOf(false) }
    var trailerRetryCount by remember(result.id) { mutableIntStateOf(0) }
    var isTrailerFullscreen by remember(result.id) { mutableStateOf(false) }
    var isTrailerCaptionsOn by remember(result.id) { mutableStateOf(false) }
    var trailerCaptionCues by remember(result.id) { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var noCaptionsOsdTrigger by remember(result.id) { mutableIntStateOf(0) }
    var showNoCaptionsOsd by remember(result.id) { mutableStateOf(false) }
    var trailerQualityOptions by remember(result.id) { mutableStateOf<List<TrailerQualityOption>>(emptyList()) }
    var selectedQualityIndex by remember(result.id) { mutableIntStateOf(0) }
    var pendingQualitySeekMs by remember(result.id) { mutableLongStateOf(0L) }
    var qualityOsdLabel by remember(result.id) { mutableStateOf<String?>(null) }
    var qualityOsdTrigger by remember(result.id) { mutableIntStateOf(0) }
    var showTrailerQualityMenu by remember(result.id) { mutableStateOf(false) }

    val availableTrailers = remember(detail.trailers, detail.trailer) {
        detail.trailers.ifEmpty { listOfNotNull(detail.trailer) }.filter { it.isAvailable }
    }
    var selectedTrailerIndex by remember(result.id) { mutableIntStateOf(0) }
    val safeTrailerIndex = selectedTrailerIndex.coerceIn(0, (availableTrailers.size - 1).coerceAtLeast(0))
    val activeTrailer = availableTrailers.getOrNull(safeTrailerIndex)
    var failedQualityIndices by remember(result.id, activeTrailer, trailerRetryCount) {
        mutableStateOf<Set<Int>>(emptySet())
    }

    // Hoisted on Main/Compose thread above inline vs fullscreen branch so fullscreen reparenting never reloads LibVLC
    val selectedQualityOption = trailerQualityOptions.getOrNull(selectedQualityIndex)
    val rawVideoUrl = selectedQualityOption?.streamUrl
    val rawAudioUrl = selectedQualityOption?.audioUrl
    val activeStreamUrl = if (!rawVideoUrl.isNullOrBlank()) {
        remember(rawVideoUrl) { proxyExternalTrailerStreamUrl(rawVideoUrl) }
    } else {
        resolvedTrailerUrl
    }
    val proxiedAudioUrl = if (!rawAudioUrl.isNullOrBlank()) {
        remember(rawAudioUrl) { proxyExternalTrailerStreamUrl(rawAudioUrl) }
    } else {
        null
    }
    val trailerPlayer: VideoPlayer? = if (
        isTrailerActive &&
        !isResolvingTrailer &&
        !trailerPlaybackError &&
        !activeStreamUrl.isNullOrBlank()
    ) {
        remember(activeStreamUrl, proxiedAudioUrl, trailerRetryCount) {
            VideoPlayerFactory.create(
                mediaUrl = activeStreamUrl,
                initialSeekMs = pendingQualitySeekMs,
                audioStreamUrl = proxiedAudioUrl
            )
        }
    } else {
        null
    }

    fun handleTrailerQualityPlaybackError(currentPositionMs: Long) {
        val updatedFailed = failedQualityIndices + selectedQualityIndex
        failedQualityIndices = updatedFailed
        val nextIndex = trailerQualityOptions.indices.firstOrNull { it > selectedQualityIndex && it !in updatedFailed }
            ?: trailerQualityOptions.indices.firstOrNull { it !in updatedFailed }
        val nextOption = nextIndex?.let { trailerQualityOptions.getOrNull(it) }
        if (nextIndex != null && nextOption != null) {
            showTrailerQualityMenu = false
            pendingQualitySeekMs = currentPositionMs.coerceAtLeast(0L)
            selectedQualityIndex = nextIndex
            qualityOsdLabel = "Quality: ${nextOption.label}"
            qualityOsdTrigger++
        } else {
            trailerPlaybackError = true
        }
    }

    if (trailerPlayer != null) {
        LaunchedEffect(trailerPlayer, trailerPlayer.hasPlaybackError, isTrailerFullscreen, selectedQualityIndex, trailerQualityOptions.size) {
            if (isTrailerFullscreen && trailerPlayer.hasPlaybackError) {
                handleTrailerQualityPlaybackError(trailerPlayer.currentTimeMs)
            }
        }
        LaunchedEffect(trailerPlayer, trailerPlayer.isFirstFrameRendered, isTrailerCaptionsOn) {
            if (trailerPlayer.isFirstFrameRendered && isTrailerCaptionsOn && trailerCaptionCues.isEmpty()) {
                val firstEmbedded = trailerPlayer.getSubtitleTracks().firstOrNull { it.first != -1 }
                if (firstEmbedded != null) {
                    trailerPlayer.setSubtitleTrack(
                        trackId = firstEmbedded.first,
                        description = firstEmbedded.second,
                        isOff = false
                    )
                }
            }
        }
        DisposableEffect(trailerPlayer) {
            onDispose {
                trailerPlayer.release()
            }
        }
    }

    LaunchedEffect(isTrailerActive) {
        if (!isTrailerActive) {
            isTrailerFullscreen = false
            isTrailerCaptionsOn = false
            showTrailerQualityMenu = false
            trailerQualityOptions = emptyList()
            selectedQualityIndex = 0
            failedQualityIndices = emptySet()
            pendingQualitySeekMs = 0L
            qualityOsdLabel = null
        } else {
            runCatching { focusRequester.requestFocus() }
        }
    }

    LaunchedEffect(trailerPlaybackError) {
        if (trailerPlaybackError) {
            isTrailerFullscreen = false
            isTrailerCaptionsOn = false
            showTrailerQualityMenu = false
            qualityOsdLabel = null
        }
    }

    LaunchedEffect(isTrailerFullscreen) {
        showTrailerQualityMenu = false
        onTrailerFullscreenChanged(isTrailerFullscreen)
        if (isTrailerActive) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onTrailerFullscreenChanged(false)
        }
    }

    LaunchedEffect(noCaptionsOsdTrigger) {
        if (noCaptionsOsdTrigger > 0) {
            showNoCaptionsOsd = true
            delay(2000L)
            showNoCaptionsOsd = false
        }
    }

    LaunchedEffect(qualityOsdTrigger) {
        if (qualityOsdTrigger > 0 && qualityOsdLabel != null) {
            delay(1500L)
            qualityOsdLabel = null
        }
    }

    fun toggleTrailerCaptions() {
        val player = trailerPlayer ?: return
        if (isTrailerCaptionsOn) {
            player.setSubtitleTrack(-1, isOff = true)
            isTrailerCaptionsOn = false
        } else {
            val firstEmbedded = player.getSubtitleTracks().firstOrNull { it.first != -1 }
            if (firstEmbedded != null) {
                player.setSubtitleTrack(
                    trackId = firstEmbedded.first,
                    description = firstEmbedded.second,
                    isOff = false
                )
            }
            if (firstEmbedded != null || trailerCaptionCues.isNotEmpty()) {
                isTrailerCaptionsOn = true
            } else {
                isTrailerCaptionsOn = false
                noCaptionsOsdTrigger++
            }
        }
    }

    fun selectTrailerQuality(index: Int) {
        val player = trailerPlayer ?: return
        showTrailerQualityMenu = false
        val option = trailerQualityOptions.getOrNull(index) ?: return
        if (index != selectedQualityIndex) {
            pendingQualitySeekMs = player.currentTimeMs.coerceAtLeast(0L)
            selectedQualityIndex = index
            qualityOsdLabel = "Quality: ${option.label}"
            qualityOsdTrigger++
        }
    }

    fun selectAndPlayTrailer(index: Int) {
        if (index !in availableTrailers.indices) return
        if (index == safeTrailerIndex && isTrailerActive && !trailerPlaybackError) return
        selectedTrailerIndex = index
        resolvedTrailerUrl = null
        trailerQualityOptions = emptyList()
        selectedQualityIndex = 0
        failedQualityIndices = emptySet()
        pendingQualitySeekMs = 0L
        qualityOsdLabel = null
        showTrailerQualityMenu = false
        trailerCaptionCues = emptyList()
        isTrailerCaptionsOn = false
        trailerPlaybackError = false
        trailerRetryCount = 0
        isResolvingTrailer = true
        isTrailerActive = true
        detailCoroutineScope.launch {
            runCatching { scrollState.animateScrollTo(0) }
        }
    }

    fun openTrailer() {
        resolvedTrailerUrl = null
        trailerPlaybackError = false
        trailerRetryCount = 0
        isTrailerFullscreen = false
        isTrailerCaptionsOn = false
        showTrailerQualityMenu = false
        trailerCaptionCues = emptyList()
        trailerQualityOptions = emptyList()
        selectedQualityIndex = 0
        failedQualityIndices = emptySet()
        pendingQualitySeekMs = 0L
        qualityOsdLabel = null
        isResolvingTrailer = true
        isTrailerActive = true
    }

    fun closeTrailer() {
        isTrailerFullscreen = false
        isTrailerCaptionsOn = false
        showTrailerQualityMenu = false
        trailerQualityOptions = emptyList()
        selectedQualityIndex = 0
        failedQualityIndices = emptySet()
        pendingQualitySeekMs = 0L
        qualityOsdLabel = null
        isTrailerActive = false
        resolvedTrailerUrl = null
        trailerPlaybackError = false
    }

    fun retryTrailer() {
        activeTrailer?.let { DesktopOnlineMetadataResolver.invalidateTrailerStreamCache(it) }
        isTrailerFullscreen = false
        isTrailerCaptionsOn = false
        showTrailerQualityMenu = false
        trailerQualityOptions = emptyList()
        selectedQualityIndex = 0
        failedQualityIndices = emptySet()
        pendingQualitySeekMs = 0L
        qualityOsdLabel = null
        resolvedTrailerUrl = null
        trailerPlaybackError = false
        isResolvingTrailer = true
        trailerRetryCount++
    }

    LaunchedEffect(result.id, isTrailerActive, activeTrailer, trailerRetryCount) {
        val trailer = activeTrailer
        if (!isTrailerActive || resolvedTrailerUrl != null || trailer == null) return@LaunchedEffect
        isResolvingTrailer = true
        trailerPlaybackError = false
        try {
            val (options, captions) = coroutineScope {
                val streamsDeferred = async(Dispatchers.IO) {
                    DesktopOnlineMetadataResolver.resolveTrailerQualityStreams(
                        trailer = trailer,
                        title = detail.title.ifBlank { result.title },
                        year = detail.year.ifBlank { result.year },
                        isSeries = detail.isSeries,
                        forceRefresh = trailerRetryCount > 0
                    )
                }
                val captionsDeferred = async(Dispatchers.IO) {
                    DesktopOnlineMetadataResolver.resolveTrailerOriginalCaptions(trailer)
                }
                streamsDeferred.await() to captionsDeferred.await()
            }
            trailerCaptionCues = captions
            trailerQualityOptions = options
            selectedQualityIndex = 0
            val streamUrl = options.firstOrNull()?.streamUrl
            if (!streamUrl.isNullOrBlank()) {
                resolvedTrailerUrl = proxyExternalTrailerStreamUrl(streamUrl)
            } else {
                trailerPlaybackError = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            trailerPlaybackError = true
        } finally {
            isResolvingTrailer = false
        }
    }

    fun teardownTrailerAndNavigate(action: () -> Unit) {
        isTrailerFullscreen = false
        isTrailerCaptionsOn = false
        showTrailerQualityMenu = false
        trailerCaptionCues = emptyList()
        trailerQualityOptions = emptyList()
        selectedQualityIndex = 0
        selectedTrailerIndex = 0
        pendingQualitySeekMs = 0L
        qualityOsdLabel = null
        isTrailerActive = false
        resolvedTrailerUrl = null
        trailerPlayer?.release()
        action()
    }

    fun triggerDrivePlayback() {
        if (searchQuery.trim().length >= 2) {
            DesktopSearchHistoryManager.recordSearchQuery(userEmail, searchQuery)
        }
        teardownTrailerAndNavigate {
            if (result.isSeries) {
                (result.parentSeriesItem ?: result.driveMediaItem)?.let(onOpenSeries)
            } else {
                result.driveMediaItem?.let(onPlayMovie)
            }
        }
    }

    val effectiveBackdropUrl = detail.backdropUrl.ifBlank { result.backdropUrl }.ifBlank { null }
    val knownDrivePosterUrl = if (result.isInDrive) {
        (result.driveMediaItem ?: result.parentSeriesItem)?.thumbnailUrl?.takeIf { it.isNotBlank() }
    } else null
    val safeResultPoster = result.posterUrl.takeIf {
        it.isNotBlank() && ((it != effectiveBackdropUrl && it != result.backdropUrl) || it == knownDrivePosterUrl)
    }.orEmpty()
    val safeDetailPoster = detail.posterUrl.takeIf {
        it.isNotBlank() && ((it != effectiveBackdropUrl && it != detail.backdropUrl) || it == knownDrivePosterUrl) &&
            !it.contains("/w780/", ignoreCase = true) &&
            !it.contains("/w1280/", ignoreCase = true) &&
            !it.contains("/original/", ignoreCase = true)
    }.orEmpty()
    val safeDetailFallbackPoster = detail.fallbackPosterUrl.takeIf {
        it.isNotBlank() && ((it != effectiveBackdropUrl && it != detail.backdropUrl) || it == knownDrivePosterUrl)
    }.orEmpty()
    val safeResultFallbackPoster = result.fallbackPosterUrl?.takeIf {
        it.isNotBlank() && ((it != effectiveBackdropUrl && it != result.backdropUrl) || it == knownDrivePosterUrl)
    }.orEmpty()

    var healedPosterPair by remember(result.id) { mutableStateOf<PosterPair?>(null) }
    val basePosterPrimary = safeResultPoster.ifBlank { safeDetailPoster }.ifBlank { null }
    val basePosterFallback = listOf(safeDetailFallbackPoster, safeResultFallbackPoster, safeDetailPoster)
        .firstOrNull { it.isNotBlank() && it != basePosterPrimary }
    val resolvedPosterPrimary = healedPosterPair?.primaryUrl?.ifBlank { null } ?: basePosterPrimary
    val resolvedPosterFallback = healedPosterPair?.fallbackUrl?.ifBlank { null } ?: basePosterFallback

    val posterBitmap = rememberThumbnailBitmap(
        primaryUrl = resolvedPosterPrimary,
        fallbackUrl = resolvedPosterFallback,
        accessToken = accessToken,
        userEmail = userEmail,
        size = ThumbnailSize.CARD,
        cacheKeyPrefix = "detail_poster_${result.id}"
    )

    // Runtime Portrait-Orientation Self-Healing Guard: reject widescreen images in the 2:3 poster slot
    LaunchedEffect(result.id, resolvedPosterPrimary, posterBitmap) {
        if (posterBitmap != null && posterBitmap.width > posterBitmap.height * 1.15f && healedPosterPair == null) {
            invalidateThumbnailCache(resolvedPosterPrimary)
            invalidateThumbnailCache(resolvedPosterFallback)
            val pair = DesktopOnlineMetadataResolver.resolveBulletproofPoster(
                rawTitle = detail.title.ifBlank { result.title },
                year = detail.year.ifBlank { result.year }.ifBlank { null },
                isSeries = detail.isSeries
            )
            if (!pair.primaryUrl.isNullOrBlank()) {
                healedPosterPair = pair
            }
        }
    }

    val backdropBitmap = rememberThumbnailBitmap(
        primaryUrl = effectiveBackdropUrl,
        fallbackUrl = null,
        accessToken = accessToken,
        userEmail = userEmail,
        size = ThumbnailSize.HERO,
        cacheKeyPrefix = "detail_backdrop_${result.id}"
    )

    val heroTrailerPrimaryUrl = remember(activeTrailer) {
        activeTrailer?.heroThumbnailUrl.orEmpty()
    }
    val heroTrailerFallbackUrl = remember(activeTrailer, effectiveBackdropUrl) {
        when {
            activeTrailer != null && activeTrailer.youtubeKey.isNotBlank() ->
                "https://i.ytimg.com/vi/${activeTrailer.youtubeKey}/hqdefault.jpg"
            !effectiveBackdropUrl.isNullOrBlank() -> effectiveBackdropUrl
            else -> ""
        }
    }
    val heroTrailerBitmap = if (heroTrailerPrimaryUrl.isNotBlank()) {
        rememberThumbnailBitmap(
            primaryUrl = heroTrailerPrimaryUrl,
            fallbackUrl = heroTrailerFallbackUrl,
            accessToken = accessToken,
            userEmail = userEmail,
            size = ThumbnailSize.HERO
        )
    } else {
        null
    }
    val effectiveHeroBackdropBitmap = heroTrailerBitmap ?: backdropBitmap

    val activeTrailerInfo = activeTrailer

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF07090E))
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.Escape -> {
                            when {
                                showTrailerQualityMenu -> showTrailerQualityMenu = false
                                isTrailerFullscreen -> isTrailerFullscreen = false
                                isTrailerActive -> closeTrailer()
                                else -> teardownTrailerAndNavigate(onCloseDetail)
                            }
                            true
                        }
                        Key.F -> {
                            if (isTrailerActive && trailerPlayer != null) {
                                isTrailerFullscreen = !isTrailerFullscreen
                                true
                            } else {
                                false
                            }
                        }
                        Key.C -> {
                            if (isTrailerActive && trailerPlayer != null) {
                                toggleTrailerCaptions()
                                true
                            } else {
                                false
                            }
                        }
                        Key.Q -> {
                            if (isTrailerActive && trailerPlayer != null) {
                                showTrailerQualityMenu = !showTrailerQualityMenu
                                true
                            } else {
                                false
                            }
                        }
                        Key.DirectionLeft -> {
                            val player = trailerPlayer
                            if (isTrailerActive && player != null) {
                                player.seekToTime((player.currentTimeMs - 5000L).coerceAtLeast(0L))
                                true
                            } else {
                                false
                            }
                        }
                        Key.DirectionRight -> {
                            val player = trailerPlayer
                            if (isTrailerActive && player != null) {
                                val maxDur = player.totalDurationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                                player.seekToTime((player.currentTimeMs + 5000L).coerceAtMost(maxDur))
                                true
                            } else {
                                false
                            }
                        }
                        Key.Spacebar -> {
                            val player = trailerPlayer
                            if (isTrailerActive && player != null) {
                                player.togglePlayPause()
                                true
                            } else {
                                false
                            }
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState, enabled = !isPointerOverTrailers)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp, vertical = 20.dp)
            ) {
                // Minimal Top Navigation Bar (Left-aligned Back to Search only)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val backInteraction = remember { MutableInteractionSource() }
                    val backHovered by backInteraction.collectIsHoveredAsState()
                    val backLabel = if (searchQuery.isBlank()) "Back" else "Back to Search"
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (backHovered) Color(0xFF141A26) else Color.Transparent)
                            .clickable(
                                interactionSource = backInteraction,
                                indication = null,
                                onClick = { teardownTrailerAndNavigate(onCloseDetail) }
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = backLabel,
                            tint = if (backHovered) TextPrimary else Color(0xFF94A3B8),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = backLabel,
                            color = if (backHovered) TextPrimary else Color(0xFF94A3B8),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Section 1 — IMDb Title & Rating Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = detail.title,
                            color = Color(0xFFF8FAFC),
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 36.sp
                        )

                        if (detail.originalTitle.isNotBlank() &&
                            !detail.originalTitle.equals(detail.title, ignoreCase = true)
                        ) {
                            Text(
                                text = "Original title: ${detail.originalTitle}",
                                color = Color(0xFF94A3B8),
                                fontSize = 12.5.sp
                            )
                        }

                        val primaryDateLabel = detail.releaseDateFormatted.ifBlank { detail.year }
                        val metaParts = listOf(
                            primaryDateLabel,
                            detail.certification,
                            detail.runtimeFormatted
                        ).filter { it.isNotBlank() }

                        if (metaParts.isNotEmpty()) {
                            Text(
                                text = metaParts.joinToString("  ·  "),
                                color = Color(0xFF94A3B8),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                style = ClotubeStudioTokens.TabularNumericStyle
                            )
                        }
                    }

                    if (detail.imdbRating.isNotBlank()) {
                        val ratingHeading = "IMDb RATING"
                        val imdbUrl = if (detail.imdbId.startsWith("tt")) {
                            "https://www.imdb.com/title/${detail.imdbId}/"
                        } else {
                            "https://www.imdb.com/find/?q=${java.net.URLEncoder.encode(detail.title.ifBlank { result.title }, "UTF-8")}"
                        }
                        val ratingInteraction = remember { MutableInteractionSource() }
                        val ratingHovered by ratingInteraction.collectIsHoveredAsState()
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clickable(
                                    interactionSource = ratingInteraction,
                                    indication = null,
                                    onClick = {
                                        runCatching {
                                            if (Desktop.isDesktopSupported()) {
                                                Desktop.getDesktop().browse(URI(imdbUrl))
                                            }
                                        }
                                    }
                                )
                                .pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Text(
                                text = "$ratingHeading ↗",
                                color = if (ratingHovered) Color(0xFFF5C518) else Color(0xFF94A3B8),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.2.sp,
                                textDecoration = if (ratingHovered) TextDecoration.Underline else TextDecoration.None
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Star,
                                    contentDescription = ratingHeading,
                                    tint = Color(0xFFF5C518),
                                    modifier = Modifier.size(24.dp)
                                )
                                Column {
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(
                                            text = detail.imdbRating,
                                            color = Color.White,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "/10",
                                            color = Color(0xFF94A3B8),
                                            fontSize = 13.sp,
                                            modifier = Modifier.padding(bottom = 1.dp)
                                        )
                                    }
                                    if (detail.imdbVoteCount.isNotBlank()) {
                                        Text(
                                            text = detail.imdbVoteCount,
                                            color = Color(0xFF64748B),
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Inline TMDB Key Hint Banner directly below Title & Ratings strip
                DesktopTmdbKeyHintBanner(
                    visible = needsTmdbKey && !detailBannerDismissed,
                    message = tmdbAuthError ?: "Add a free TMDB key for TMDB score, full cast & similar titles",
                    isAuthError = tmdbAuthError != null,
                    onActionClick = {
                        closeTrailer()
                        onOpenTmdbSettings()
                    },
                    onDismiss = { detailBannerDismissed = true },
                    modifier = Modifier.padding(top = 12.dp)
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Section 2 — IMDb Side-by-Side Hero Media Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(410.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Left — 2:3 Theatrical Poster with top-left Watchlist flag
                    val displayPosterBitmap = posterBitmap?.takeIf { it.width <= it.height * 1.15f }
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF0D1017))
                    ) {
                        if (displayPosterBitmap != null) {
                            Image(
                                bitmap = displayPosterBitmap,
                                contentDescription = detail.title,
                                contentScale = ContentScale.Crop,
                                alignment = Alignment.TopCenter,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(Color(0xFF131823), Color(0xFF0B0E15))
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (detail.isSeries) Icons.Rounded.Tv else Icons.Rounded.Movie,
                                    contentDescription = null,
                                    tint = Color(0xFF334155),
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }

                        val flagBg = when (currentStatus) {
                            WatchlistStatus.WATCHED -> Color(0xCC064E3B)
                            WatchlistStatus.WATCH_LATER -> Color(0xCC1E3A5F)
                            WatchlistStatus.REWATCH -> Color(0xCC1E2534)
                            WatchlistStatus.UNWATCHED, null -> Color(0xCC0B0F17)
                        }
                        val flagIconTint = when (currentStatus) {
                            WatchlistStatus.WATCHED -> EmeraldText
                            WatchlistStatus.WATCH_LATER -> IceBlueText
                            WatchlistStatus.REWATCH -> SilverText
                            WatchlistStatus.UNWATCHED, null -> Color.White
                        }
                        val isInWatchlist = currentStatus != null && currentStatus != WatchlistStatus.UNWATCHED
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .size(width = 32.dp, height = 38.dp)
                                .clip(RoundedCornerShape(bottomEnd = 8.dp))
                                .background(flagBg)
                                .clickable {
                                    if (isInWatchlist) {
                                        removeFromWatchlist()
                                    } else {
                                        applyWatchlistStatus(WatchlistStatus.WATCH_LATER)
                                    }
                                }
                                .pointerHoverIcon(PointerIcon.Hand),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isInWatchlist) Icons.Rounded.Check else Icons.Rounded.Add,
                                contentDescription = if (isInWatchlist) "In Watchlist" else "Add to Watchlist",
                                tint = flagIconTint,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Right — Wide Cinematic Backdrop / Inline Trailer Player
                    val trailerInfo = activeTrailer
                    val hasTrailer = trailerInfo?.isAvailable == true
                    val backdropInteraction = remember { MutableInteractionSource() }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF0D111A))
                            .then(
                                if (hasTrailer && !isTrailerActive) {
                                    Modifier
                                        .clickable(
                                            interactionSource = backdropInteraction,
                                            indication = null,
                                            onClick = { openTrailer() }
                                        )
                                        .pointerHoverIcon(PointerIcon.Hand)
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        if (isTrailerActive && trailerInfo != null) {
                            if (!isTrailerFullscreen) {
                                InlineBackdropTrailerPlayer(
                                    trailer = trailerInfo,
                                    backdropBitmap = effectiveHeroBackdropBitmap,
                                    title = detail.title,
                                    isResolvingTrailer = isResolvingTrailer,
                                    resolvedTrailerUrl = resolvedTrailerUrl,
                                    trailerPlaybackError = trailerPlaybackError,
                                    trailerPlayer = trailerPlayer,
                                    trailerQualityOptions = trailerQualityOptions,
                                    selectedQualityIndex = selectedQualityIndex,
                                    failedQualityIndices = failedQualityIndices,
                                    availableTrailers = availableTrailers,
                                    selectedTrailerIndex = safeTrailerIndex,
                                    onHandlePlaybackError = { currentMs ->
                                        handleTrailerQualityPlaybackError(currentMs)
                                    },
                                    onSelectQualityIndex = { selectTrailerQuality(it) },
                                    onMarkPlaybackError = { trailerPlaybackError = true },
                                    onSelectTrailerIndex = { selectAndPlayTrailer(it) },
                                    onRetryTrailer = { retryTrailer() },
                                    onCloseTrailer = { closeTrailer() },
                                    playerContent = {
                                        if (trailerPlayer != null) {
                                            TrailerPlayerViewport(
                                                trailerPlayer = trailerPlayer,
                                                trailer = trailerInfo,
                                                title = detail.title.ifBlank { result.title },
                                                isTrailerFullscreen = false,
                                                isTrailerCaptionsOn = isTrailerCaptionsOn,
                                                trailerCaptionCues = trailerCaptionCues,
                                                showNoCaptionsOsd = showNoCaptionsOsd,
                                                qualityLabel = trailerQualityOptions.getOrNull(selectedQualityIndex)?.label ?: "HD",
                                                hasMultipleQualities = trailerQualityOptions.indices.count { it !in failedQualityIndices } > 1,
                                                qualityOsdLabel = qualityOsdLabel,
                                                trailerQualityOptions = trailerQualityOptions,
                                                selectedQualityIndex = selectedQualityIndex,
                                                failedQualityIndices = failedQualityIndices,
                                                showTrailerQualityMenu = showTrailerQualityMenu,
                                                availableTrailers = availableTrailers,
                                                selectedTrailerIndex = safeTrailerIndex,
                                                onSelectTrailerIndex = { selectAndPlayTrailer(it) },
                                                onToggleFullscreen = {
                                                    showTrailerQualityMenu = false
                                                    isTrailerFullscreen = true
                                                },
                                                onExitFullscreen = {
                                                    showTrailerQualityMenu = false
                                                    isTrailerFullscreen = false
                                                },
                                                onToggleCaptions = { toggleTrailerCaptions() },
                                                onToggleQualityMenu = { showTrailerQualityMenu = !showTrailerQualityMenu },
                                                onDismissQualityMenu = { showTrailerQualityMenu = false },
                                                onSelectQualityIndex = { selectTrailerQuality(it) },
                                                onCloseTrailer = { closeTrailer() }
                                            )
                                        }
                                    }
                                )
                            }
                        } else {
                            if (effectiveHeroBackdropBitmap != null) {
                                Image(
                                    bitmap = effectiveHeroBackdropBitmap,
                                    contentDescription = "${detail.title} backdrop",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(Color(0xFF111622), Color(0xFF090C12))
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (detail.isSeries) Icons.Rounded.Tv else Icons.Rounded.Movie,
                                        contentDescription = null,
                                        tint = Color(0xFF283247),
                                        modifier = Modifier.size(36.dp)
                                    )
                                }
                            }

                            if (hasTrailer) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .fillMaxWidth()
                                        .height(96.dp)
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(Color.Transparent, Color(0x9907090E))
                                            )
                                        )
                                )

                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(18.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    val playPillInteraction = remember { MutableInteractionSource() }
                                    val playPillHovered by playPillInteraction.collectIsHoveredAsState()
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(24.dp))
                                            .clickable(
                                                interactionSource = playPillInteraction,
                                                indication = null,
                                                onClick = { openTrailer() }
                                            )
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .padding(end = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (playPillHovered) Color.White.copy(alpha = 0.16f) else Color(0x66090D14)
                                                )
                                                .border(1.5.dp, Color.White, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = "Play trailer",
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }

                                        Text(
                                            text = "Play trailer",
                                            color = Color.White,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )

                                        if (trailerInfo.durationFormatted.isNotBlank()) {
                                            Text(
                                                text = trailerInfo.durationFormatted,
                                                color = Color(0xFFCBD5E1),
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }

                                    if (availableTrailers.size > 1) {
                                        Surface(
                                            shape = RoundedCornerShape(20.dp),
                                            color = Color(0xCC0B0F17),
                                            border = BorderStroke(1.dp, Color(0xFF263248))
                                        ) {
                                            Text(
                                                text = "${safeTrailerIndex + 1} of ${availableTrailers.size} trailers",
                                                color = Color(0xFF38BDF8),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                            )
                                        }
                                    }
                                }
                            } else if (isLoadingDetail) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .fillMaxWidth()
                                        .height(96.dp)
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(Color.Transparent, Color(0x9907090E))
                                            )
                                        )
                                )

                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(18.dp)
                                        .clip(RoundedCornerShape(24.dp))
                                        .background(Color(0x99090D14))
                                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(24.dp))
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    PacedLoadingSpinner(
                                        color = Color(0xFF60A5FA),
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Loading trailer...",
                                        color = Color(0xFFCBD5E1),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                if (availableTrailers.size > 1) {
                    val trailersListState = rememberLazyListState()
                    val trailersScrollScope = rememberCoroutineScope()
                    LaunchedEffect(safeTrailerIndex, availableTrailers.size) {
                        if (availableTrailers.size > 1 && safeTrailerIndex in availableTrailers.indices) {
                            trailersListState.animateScrollToItem(safeTrailerIndex)
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(result.id) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        when (event.type) {
                                            PointerEventType.Enter, PointerEventType.Move, PointerEventType.Scroll -> {
                                                if (!isPointerOverTrailers) {
                                                    isPointerOverTrailers = true
                                                }
                                            }
                                            PointerEventType.Exit -> {
                                                isPointerOverTrailers = false
                                            }
                                        }
                                    }
                                }
                            }
                            .pointerInput(trailersListState) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (event.type == PointerEventType.Scroll) {
                                            val scrollDelta = event.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                                            val rawDelta = if (kotlin.math.abs(scrollDelta.x) > kotlin.math.abs(scrollDelta.y)) {
                                                scrollDelta.x
                                            } else {
                                                scrollDelta.y
                                            }
                                            if (rawDelta != 0f) {
                                                val deltaPx = rawDelta * 56.dp.toPx()
                                                trailersScrollScope.launch {
                                                    trailersListState.scrollBy(deltaPx)
                                                }
                                            }
                                            // Always consume scroll events over the Trailers section, even at boundaries
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                }
                            }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            DetailStripSectionHeader(title = "Trailers")
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF0E1420),
                                border = BorderStroke(1.dp, Color(0xFF222D42))
                            ) {
                                Text(
                                    text = "${availableTrailers.size} trailers",
                                    color = Color(0xFF38BDF8),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        val trailerFallbackBackdrop = effectiveBackdropUrl.orEmpty()
                        LazyRow(
                            state = trailersListState,
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            itemsIndexed(
                                items = availableTrailers,
                                key = { idx, item -> "trailer_${idx}_${item.imdbVideoId}_${item.youtubeKey}_${item.title}" }
                            ) { index, trailerItem ->
                                DetailTrailerCard(
                                    trailerItem = trailerItem,
                                    fallbackBackdropUrl = trailerFallbackBackdrop,
                                    resultId = result.id,
                                    index = index,
                                    isPlayingNow = index == safeTrailerIndex && isTrailerActive,
                                    accessToken = accessToken,
                                    userEmail = userEmail,
                                    onClick = { selectAndPlayTrailer(index) }
                                )
                            }
                        }
                        if (trailersListState.canScrollForward || trailersListState.canScrollBackward) {
                            HorizontalScrollbar(
                                adapter = rememberScrollbarAdapter(trailersListState),
                                style = defaultScrollbarStyle().copy(
                                    thickness = 4.dp,
                                    shape = RoundedCornerShape(2.dp),
                                    unhoverColor = Color(0xFF263042),
                                    hoverColor = Color(0xFF38BDF8)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                            )
                        }
                    }
                } else {
                    LaunchedEffect(availableTrailers.size) {
                        if (availableTrailers.size <= 1) {
                            isPointerOverTrailers = false
                        }
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                // Section 3 — Two-Column Body Below Media (68% Left Metadata / 32% Right Drive & Watchlist Controls)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    // Left Column (68%)
                    Column(modifier = Modifier.weight(0.68f)) {
                        if (detail.genres.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                detail.genres.forEach { genreLabel ->
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(Color(0xFF101520))
                                            .border(1.dp, Color(0xFF263042), RoundedCornerShape(20.dp))
                                            .padding(horizontal = 12.dp, vertical = 5.dp)
                                    ) {
                                        Text(
                                            text = genreLabel,
                                            color = Color(0xFFE2E8F0),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                        }

                        if (isLoadingDetail && detail.overview.isBlank()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(14.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFF131823))
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.92f)
                                        .height(14.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFF131823))
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.68f)
                                        .height(14.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFF131823))
                                )
                            }
                        } else {
                            Text(
                                text = detail.overview.ifBlank {
                                    "No overview synopsis is currently available for this title."
                                },
                                color = if (detail.overview.isNotBlank()) Color(0xFFE2E8F0) else Color(0xFF64748B),
                                fontSize = 14.sp,
                                lineHeight = 22.sp
                            )
                        }

                        val creditRows = buildList {
                            if (detail.directors.isNotEmpty()) {
                                add((if (detail.isSeries) "Creator" else "Director") to detail.directors)
                            }
                            if (detail.writers.isNotEmpty()) {
                                add("Writers" to detail.writers)
                            }
                        }

                        if (creditRows.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(18.dp))
                            creditRows.forEach { (roleLabel, people) ->
                                HorizontalDivider(color = Color(0xFF1E2638), thickness = 1.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Text(
                                        text = roleLabel,
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.width(84.dp)
                                    )
                                    Text(
                                        text = people.joinToString("  ·  "),
                                        color = Color(0xFF60A5FA),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            HorizontalDivider(color = Color(0xFF1E2638), thickness = 1.dp)
                        }
                    }

                    // Right Column (32%) — Clotube Drive & Watchlist Controls
                    Column(modifier = Modifier.weight(0.32f)) {
                        if (result.isInDrive) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF0E1618))
                                    .border(1.dp, Color(0x2E10B981), RoundedCornerShape(10.dp))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF34D399))
                                    )
                                    Text(
                                        text = "In your Google Drive",
                                        color = Color(0xFF6EE7B7),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                val watchNowInteraction = remember { MutableInteractionSource() }
                                val watchNowHovered by watchNowInteraction.collectIsHoveredAsState()
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (watchNowHovered) Color(0xFFE2E8F0) else Color.White,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(38.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(
                                            interactionSource = watchNowInteraction,
                                            indication = null,
                                            onClick = { triggerDrivePlayback() }
                                        )
                                        .pointerHoverIcon(PointerIcon.Hand)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = null,
                                            tint = Color(0xFF090A0F),
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Watch Now",
                                            color = Color(0xFF090A0F),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudOff,
                                    contentDescription = null,
                                    tint = Color(0xFF64748B),
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Not in your Google Drive",
                                    color = Color(0xFF64748B),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Split Watchlist Action Bar (+ Add to Watchlist | ▾)
                        var isSplitMenuExpanded by remember(result.id) { mutableStateOf(false) }
                        var splitWidthPx by remember { mutableIntStateOf(0) }
                        var splitHeightPx by remember { mutableIntStateOf(0) }

                        val isUnset = currentStatus == null || currentStatus == WatchlistStatus.UNWATCHED
                        val (splitBg, splitBorder, splitIconTint, splitTextTint, splitIcon, splitLabel) = when (currentStatus) {
                            WatchlistStatus.WATCHED -> Triple(EmeraldFill, EmeraldBorder, EmeraldIcon) to Triple(EmeraldText, Icons.Rounded.CheckCircle, "Watched")
                            WatchlistStatus.WATCH_LATER -> Triple(IceBlueFill, IceBlueBorder, IceBlueIcon) to Triple(IceBlueText, Icons.Rounded.Bookmark, "Watch Later")
                            WatchlistStatus.REWATCH -> Triple(SilverFill, SilverBorder, SilverIcon) to Triple(SilverText, Icons.Rounded.Replay, "Rewatch")
                            WatchlistStatus.UNWATCHED, null -> Triple(Color(0xFF141A26), Color.White.copy(alpha = 0.10f), Color(0xFFE2E8F0)) to Triple(Color(0xFFF8FAFC), Icons.Rounded.Add, "Add to Watchlist")
                        }.let { (left, right) ->
                            DetailSplitStyle(left.first, left.second, left.third, right.first, right.second, right.third)
                        }

                        val chevronRotation by animateFloatAsState(
                            targetValue = if (isSplitMenuExpanded) 180f else 0f,
                            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                            label = "detailWatchlistChevronRotation"
                        )

                        Box(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = splitBg,
                                border = BorderStroke(1.dp, splitBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp)
                                    .onSizeChanged {
                                        splitWidthPx = it.width
                                        splitHeightPx = it.height
                                    }
                            ) {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    val mainInteraction = remember { MutableInteractionSource() }
                                    val mainHovered by mainInteraction.collectIsHoveredAsState()
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .background(if (mainHovered && isUnset) Color(0xFF1A2232) else Color.Transparent)
                                            .clickable(
                                                interactionSource = mainInteraction,
                                                indication = null,
                                                onClick = {
                                                    if (isUnset) {
                                                        applyWatchlistStatus(WatchlistStatus.WATCH_LATER)
                                                    } else {
                                                        isSplitMenuExpanded = !isSplitMenuExpanded
                                                    }
                                                }
                                            )
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = splitIcon,
                                            contentDescription = null,
                                            tint = splitIconTint,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = splitLabel,
                                            color = splitTextTint,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .fillMaxHeight()
                                            .background(Color(0xFF1E2638))
                                    )

                                    val dropInteraction = remember { MutableInteractionSource() }
                                    val dropHovered by dropInteraction.collectIsHoveredAsState()
                                    Box(
                                        modifier = Modifier
                                            .width(40.dp)
                                            .fillMaxHeight()
                                            .background(if (dropHovered) Color.White.copy(alpha = 0.06f) else Color.Transparent)
                                            .clickable(
                                                interactionSource = dropInteraction,
                                                indication = null,
                                                onClick = { isSplitMenuExpanded = !isSplitMenuExpanded }
                                            )
                                            .pointerHoverIcon(PointerIcon.Hand),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = "Watchlist options",
                                            tint = splitTextTint.copy(alpha = 0.85f),
                                            modifier = Modifier
                                                .size(18.dp)
                                                .graphicsLayer { rotationZ = chevronRotation }
                                        )
                                    }
                                }
                            }

                            WatchlistAnimatedPopupMenu(
                                isDropdownExpanded = isSplitMenuExpanded,
                                currentStatus = currentStatus,
                                canRemove = canRemoveFromWatchlist,
                                triggerWidthPx = splitWidthPx,
                                triggerHeightPx = splitHeightPx,
                                fallbackHeightDp = 40.dp,
                                onDismissRequest = { isSplitMenuExpanded = false },
                                onSelectStatus = { chosenStatus ->
                                    isSplitMenuExpanded = false
                                    applyWatchlistStatus(chosenStatus)
                                },
                                onRemoveFromWatchlist = {
                                    isSplitMenuExpanded = false
                                    removeFromWatchlist()
                                }
                            )
                        }

                        if (!result.isSeries) {
                            Spacer(modifier = Modifier.height(10.dp))
                            SaveFranchiseInReleaseOrderButton(
                                title = detail.title.ifBlank { result.title },
                                year = detail.year.ifBlank { result.year },
                                imdbId = detail.imdbId.ifBlank { knownImdbId.orEmpty() },
                                tmdbId = detail.tmdbId.takeIf { it > 0L }?.toInt(),
                                searchResult = result,
                                userEmail = userEmail,
                                accessToken = accessToken,
                                anchorCastAndDirectors = (
                                    detail.directors +
                                        detail.castCredits.map { it.name } +
                                        detail.stars +
                                        result.castSubtitle.split(",").map { it.trim() }
                                    ).filter { it.isNotBlank() }.distinct()
                            )
                            val isInWatchlist = currentStatus == WatchlistStatus.WATCHED ||
                                currentStatus == WatchlistStatus.WATCH_LATER ||
                                currentStatus == WatchlistStatus.REWATCH
                            if (isInWatchlist) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            val targetTitle = detail.title.ifBlank { result.title }
                                            onNavigateToWatchlist(
                                                WatchlistScrollTarget(
                                                    title = targetTitle,
                                                    normalizedTitle = DesktopWatchlistManager.normalizeTitle(targetTitle),
                                                    driveId = result.driveMediaItem?.id,
                                                    imdbId = detail.imdbId.ifBlank { knownImdbId.orEmpty() }.ifBlank { null }
                                                )
                                            )
                                        }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .padding(vertical = 4.dp, horizontal = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "View in Watchlist",
                                        color = ClotubeStudioTokens.CinemaCobalt,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                        contentDescription = "View in Watchlist",
                                        tint = ClotubeStudioTokens.CinemaCobalt,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Section 4 — Full-Width Top Cast Strip
                val displayedCast = remember(detail.castCredits, detail.stars) {
                    if (detail.castCredits.isNotEmpty()) {
                        detail.castCredits
                    } else {
                        detail.stars.map { ImdbCastCredit(name = it) }
                    }
                }
                if (displayedCast.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(34.dp))
                    DetailStripSectionHeader(title = "Top Cast")
                    Spacer(modifier = Modifier.height(14.dp))
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        items(
                            items = displayedCast,
                            key = { "${it.name}_${it.character}" }
                        ) { member ->
                            DetailCastCard(
                                member = member,
                                accessToken = accessToken,
                                userEmail = userEmail
                            )
                        }
                    }
                }

                // Section 5 — Full-Width More Like This Strip
                if (detail.relatedTitles.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(34.dp))
                    DetailStripSectionHeader(title = "More Like This")
                    Spacer(modifier = Modifier.height(14.dp))
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        items(
                            items = detail.relatedTitles,
                            key = { "rel_${it.tmdbId}_${it.title}" }
                        ) { related ->
                            DetailRelatedTitleCard(
                                item = related,
                                accessToken = accessToken,
                                userEmail = userEmail,
                                onClick = {
                                    teardownTrailerAndNavigate { onSelectRelatedTitle(related) }
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }

        if (isTrailerFullscreen && isTrailerActive && trailerPlayer != null && activeTrailerInfo != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                TrailerPlayerViewport(
                    trailerPlayer = trailerPlayer,
                    trailer = activeTrailerInfo,
                    title = detail.title.ifBlank { result.title },
                    isTrailerFullscreen = true,
                    isTrailerCaptionsOn = isTrailerCaptionsOn,
                    trailerCaptionCues = trailerCaptionCues,
                    showNoCaptionsOsd = showNoCaptionsOsd,
                    qualityLabel = trailerQualityOptions.getOrNull(selectedQualityIndex)?.label ?: "HD",
                    hasMultipleQualities = trailerQualityOptions.indices.count { it !in failedQualityIndices } > 1,
                    qualityOsdLabel = qualityOsdLabel,
                    trailerQualityOptions = trailerQualityOptions,
                    selectedQualityIndex = selectedQualityIndex,
                    failedQualityIndices = failedQualityIndices,
                    showTrailerQualityMenu = showTrailerQualityMenu,
                    availableTrailers = availableTrailers,
                    selectedTrailerIndex = safeTrailerIndex,
                    onSelectTrailerIndex = { selectAndPlayTrailer(it) },
                    onToggleFullscreen = {
                        showTrailerQualityMenu = false
                        isTrailerFullscreen = false
                    },
                    onExitFullscreen = {
                        showTrailerQualityMenu = false
                        isTrailerFullscreen = false
                    },
                    onToggleCaptions = { toggleTrailerCaptions() },
                    onToggleQualityMenu = { showTrailerQualityMenu = !showTrailerQualityMenu },
                    onDismissQualityMenu = { showTrailerQualityMenu = false },
                    onSelectQualityIndex = { selectTrailerQuality(it) },
                    onCloseTrailer = { closeTrailer() }
                )
            }
        }
    }
}

@Composable
private fun DetailTrailerCard(
    trailerItem: TrailerInfo,
    fallbackBackdropUrl: String,
    resultId: String,
    index: Int,
    isPlayingNow: Boolean,
    accessToken: String,
    userEmail: String,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val thumbBitmap = rememberThumbnailBitmap(
        primaryUrl = trailerItem.effectiveThumbnailUrl.ifBlank { null },
        fallbackUrl = fallbackBackdropUrl.ifBlank { null },
        accessToken = accessToken,
        userEmail = userEmail,
        size = ThumbnailSize.CARD,
        cacheKeyPrefix = "detail_trailer_${resultId}_$index"
    )
    val borderColor = when {
        isPlayingNow -> Color(0xFF38BDF8)
        hovered -> Color(0xFF334155)
        else -> Color(0xFF1E2638)
    }
    val borderWidth = if (isPlayingNow) 1.5.dp else 1.dp

    Column(
        modifier = Modifier
            .width(236.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF0D111A))
                .border(borderWidth, borderColor, RoundedCornerShape(8.dp))
        ) {
            if (thumbBitmap != null) {
                Image(
                    bitmap = thumbBitmap,
                    contentDescription = trailerItem.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0xFF131823), Color(0xFF0A0D14))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Movie,
                        contentDescription = null,
                        tint = Color(0xFF334155),
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(56.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xCC07090E))
                        )
                    )
            )

            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (isPlayingNow) Color(0xFF38BDF8) else Color(0xB3090D14))
                    .border(
                        width = 1.dp,
                        color = if (isPlayingNow) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.75f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Play ${trailerItem.title}",
                    tint = if (isPlayingNow) Color(0xFF07090E) else Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }

            val badgeText = when {
                isPlayingNow -> "Playing"
                trailerItem.durationFormatted.isNotBlank() -> trailerItem.durationFormatted
                else -> trailerItem.typeLabel
            }
            if (badgeText.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isPlayingNow) Color(0xE60EA5E9) else Color(0xCC090D14),
                    border = BorderStroke(
                        1.dp,
                        if (isPlayingNow) Color(0xFF38BDF8) else Color(0xFF263248)
                    ),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                ) {
                    Text(
                        text = badgeText,
                        color = if (isPlayingNow) Color(0xFF07090E) else Color(0xFFE2E8F0),
                        fontSize = 10.5.sp,
                        fontWeight = if (isPlayingNow) FontWeight.Bold else FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(7.dp))

        Text(
            text = trailerItem.title,
            color = if (isPlayingNow) Color(0xFF38BDF8) else Color.White,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        val subtitleText = listOf(trailerItem.typeLabel, trailerItem.durationFormatted)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        if (subtitleText.isNotBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitleText,
                color = Color(0xFF94A3B8),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DetailStripSectionHeader(title: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(16.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0xFF60A5FA))
        )
        Text(
            text = title,
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun DetailCastCard(
    member: ImdbCastCredit,
    accessToken: String,
    userEmail: String
) {
    val portraitBitmap = rememberThumbnailBitmap(
        primaryUrl = member.photoUrl.ifBlank { null },
        fallbackUrl = null,
        accessToken = accessToken,
        userEmail = userEmail,
        size = ThumbnailSize.CARD
    )
    val initials = remember(member.name) {
        member.name.split(" ")
            .filter { it.isNotBlank() }
            .take(2)
            .mapNotNull { it.firstOrNull()?.uppercaseChar() }
            .joinToString("")
            .ifBlank { "?" }
    }

    Column(
        modifier = Modifier.width(124.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(CircleShape)
                .background(Color(0xFF111622)),
            contentAlignment = Alignment.Center
        ) {
            if (portraitBitmap != null) {
                Image(
                    bitmap = portraitBitmap,
                    contentDescription = member.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = initials,
                    color = Color(0xFF64748B),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = member.name,
            color = Color(0xFFF1F5F9),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        if (member.character.isNotBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = member.character,
                color = Color(0xFF64748B),
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DetailRelatedTitleCard(
    item: ImdbRelatedTitle,
    accessToken: String,
    userEmail: String,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (hovered) 1.02f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "DetailRelatedCardScale"
    )
    val shadowElevation by animateDpAsState(
        targetValue = if (hovered) 10.dp else 0.dp,
        animationSpec = tween(140),
        label = "DetailRelatedCardShadow"
    )

    val posterBitmap = rememberThumbnailBitmap(
        primaryUrl = item.posterUrl.ifBlank { null },
        fallbackUrl = item.fallbackPosterUrl.ifBlank { null },
        accessToken = accessToken,
        userEmail = userEmail,
        size = ThumbnailSize.CARD,
        cacheKeyPrefix = "detail_related_${item.tmdbId}"
    )

    Column(
        modifier = Modifier
            .width(156.dp)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .shadow(
                    elevation = shadowElevation,
                    shape = RoundedCornerShape(8.dp),
                    ambientColor = Color(0x80000000),
                    spotColor = Color(0x80000000)
                )
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF0D1017))
        ) {
            if (posterBitmap != null) {
                Image(
                    bitmap = posterBitmap,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0xFF131823), Color(0xFF0B0E15))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (item.isSeries) Icons.Rounded.Tv else Icons.Rounded.Movie,
                        contentDescription = null,
                        tint = Color(0xFF334155),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            if (item.rating > 0.0) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = Color(0xB8090D14),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = "Rating",
                            tint = StarAmber,
                            modifier = Modifier.size(10.dp)
                        )
                        Text(
                            text = String.format(java.util.Locale.US, "%.1f", item.rating),
                            color = TextPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = item.title,
            color = Color(0xFFF1F5F9),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        if (item.year.isNotBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = item.year,
                color = Color(0xFF64748B),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private data class DetailSplitStyle(
    val bg: Color,
    val border: Color,
    val iconTint: Color,
    val textTint: Color,
    val icon: ImageVector,
    val label: String
)

@Composable
private fun InlineBackdropTrailerPlayer(
    trailer: TrailerInfo,
    backdropBitmap: androidx.compose.ui.graphics.ImageBitmap?,
    title: String,
    isResolvingTrailer: Boolean,
    resolvedTrailerUrl: String?,
    trailerPlaybackError: Boolean,
    trailerPlayer: VideoPlayer?,
    trailerQualityOptions: List<TrailerQualityOption> = emptyList(),
    selectedQualityIndex: Int = 0,
    failedQualityIndices: Set<Int> = emptySet(),
    availableTrailers: List<TrailerInfo> = emptyList(),
    selectedTrailerIndex: Int = 0,
    onHandlePlaybackError: ((Long) -> Unit)? = null,
    onSelectQualityIndex: (Int) -> Unit = {},
    onMarkPlaybackError: () -> Unit = {},
    onSelectTrailerIndex: (Int) -> Unit = {},
    onRetryTrailer: () -> Unit,
    onCloseTrailer: () -> Unit,
    playerContent: @Composable () -> Unit
) {
    val hasPlayer = trailerPlayer != null

    LaunchedEffect(
        trailerPlayer,
        trailerPlayer?.hasPlaybackError,
        selectedQualityIndex,
        failedQualityIndices,
        trailerQualityOptions.size
    ) {
        if (trailerPlayer != null && trailerPlayer.hasPlaybackError) {
            if (onHandlePlaybackError != null) {
                onHandlePlaybackError(trailerPlayer.currentTimeMs)
            } else {
                val nextIndex = trailerQualityOptions.indices.firstOrNull {
                    it > selectedQualityIndex && it !in failedQualityIndices
                } ?: trailerQualityOptions.indices.firstOrNull { it !in failedQualityIndices }
                if (nextIndex != null) {
                    onSelectQualityIndex(nextIndex)
                } else {
                    onMarkPlaybackError()
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black)
    ) {
        when {
            isResolvingTrailer -> {
                if (backdropBitmap != null) {
                    Image(
                        bitmap = backdropBitmap,
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        alpha = 0.35f,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PacedLoadingSpinner(
                        color = Color(0xFF60A5FA),
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(30.dp)
                    )
                    Text(
                        text = "Loading trailer...",
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (availableTrailers.size > 1) {
                        TrailerSwitcherPillButton(
                            availableTrailers = availableTrailers,
                            selectedTrailerIndex = selectedTrailerIndex,
                            onSelectTrailerIndex = onSelectTrailerIndex
                        )
                    }
                    if (trailer.youtubeWatchUrl.isNotBlank()) {
                        TrailerOverlayPillButton(
                            label = "YouTube ↗",
                            onClick = {
                                runCatching {
                                    if (Desktop.isDesktopSupported()) {
                                        Desktop.getDesktop().browse(URI(trailer.youtubeWatchUrl))
                                    }
                                }
                            }
                        )
                    }
                    TrailerClosePill(onClick = onCloseTrailer)
                }
            }

            trailerPlaybackError || resolvedTrailerUrl.isNullOrBlank() || !hasPlayer -> {
                if (backdropBitmap != null) {
                    Image(
                        bitmap = backdropBitmap,
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        alpha = 0.35f,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (availableTrailers.size > 1) {
                        TrailerSwitcherPillButton(
                            availableTrailers = availableTrailers,
                            selectedTrailerIndex = selectedTrailerIndex,
                            onSelectTrailerIndex = onSelectTrailerIndex
                        )
                    }
                    if (trailer.youtubeWatchUrl.isNotBlank()) {
                        TrailerOverlayPillButton(
                            label = "YouTube ↗",
                            onClick = {
                                runCatching {
                                    if (Desktop.isDesktopSupported()) {
                                        Desktop.getDesktop().browse(URI(trailer.youtubeWatchUrl))
                                    }
                                }
                            }
                        )
                    }
                    TrailerClosePill(onClick = onCloseTrailer)
                }
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Inline trailer stream unavailable",
                        color = Color(0xFFCBD5E1),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrailerOverlayPillButton(
                            label = "Retry",
                            onClick = onRetryTrailer
                        )
                        if (trailer.youtubeWatchUrl.isNotBlank()) {
                            TrailerOverlayPillButton(
                                label = "Watch on YouTube ↗",
                                onClick = {
                                    runCatching {
                                        if (Desktop.isDesktopSupported()) {
                                            Desktop.getDesktop().browse(URI(trailer.youtubeWatchUrl))
                                        }
                                    }
                                }
                            )
                        }
                        TrailerOverlayPillButton(
                            label = "Close",
                            onClick = onCloseTrailer
                        )
                    }
                }
            }

            else -> {
                playerContent()
            }
        }
    }
}

@Composable
private fun TrailerPlayerViewport(
    trailerPlayer: VideoPlayer,
    trailer: TrailerInfo,
    title: String,
    isTrailerFullscreen: Boolean,
    isTrailerCaptionsOn: Boolean,
    trailerCaptionCues: List<SubtitleCue>,
    showNoCaptionsOsd: Boolean,
    qualityLabel: String,
    hasMultipleQualities: Boolean,
    qualityOsdLabel: String?,
    trailerQualityOptions: List<TrailerQualityOption>,
    selectedQualityIndex: Int,
    failedQualityIndices: Set<Int> = emptySet(),
    showTrailerQualityMenu: Boolean,
    availableTrailers: List<TrailerInfo> = emptyList(),
    selectedTrailerIndex: Int = 0,
    onSelectTrailerIndex: (Int) -> Unit = {},
    onToggleFullscreen: () -> Unit,
    onExitFullscreen: () -> Unit,
    onToggleCaptions: () -> Unit,
    onToggleQualityMenu: () -> Unit,
    onDismissQualityMenu: () -> Unit,
    onSelectQualityIndex: (Int) -> Unit,
    onCloseTrailer: () -> Unit
) {
    var isHudVisible by remember { mutableStateOf(true) }
    var lastPointerMoveMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var isScrubbing by remember { mutableStateOf(false) }
    var showTrailerSwitcherMenu by remember(availableTrailers, selectedTrailerIndex) { mutableStateOf(false) }

    val latestShowQualityMenu by rememberUpdatedState(showTrailerQualityMenu)
    val latestShowSwitcherMenu by rememberUpdatedState(showTrailerSwitcherMenu)

    LaunchedEffect(
        lastPointerMoveMs,
        trailerPlayer.isPlaying,
        isScrubbing,
        showTrailerQualityMenu,
        showTrailerSwitcherMenu
    ) {
        isHudVisible = true
        if (trailerPlayer.isPlaying && !isScrubbing && !showTrailerQualityMenu && !showTrailerSwitcherMenu) {
            delay(2500L)
            isHudVisible = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Move ||
                            event.type == PointerEventType.Enter ||
                            event.type == PointerEventType.Press
                        ) {
                            lastPointerMoveMs = System.currentTimeMillis()
                        }
                    }
                }
            }
    ) {
        trailerPlayer.RenderVideo(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(trailerPlayer) {
                    detectTapGestures(
                        onTap = {
                            lastPointerMoveMs = System.currentTimeMillis()
                            when {
                                latestShowSwitcherMenu -> showTrailerSwitcherMenu = false
                                latestShowQualityMenu -> onDismissQualityMenu()
                                else -> trailerPlayer.togglePlayPause()
                            }
                        },
                        onDoubleTap = {
                            lastPointerMoveMs = System.currentTimeMillis()
                            onToggleFullscreen()
                        }
                    )
                },
            contentScale = ContentScale.Fit,
            applyColorFilter = null
        )

        if (isTrailerCaptionsOn && trailerCaptionCues.isNotEmpty()) {
            SubtitleCanvasOverlay(
                cues = trailerCaptionCues,
                currentTimeMs = trailerPlayer.currentTimeMs,
                scalePercent = if (isTrailerFullscreen) 100 else 75,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        bottom = if (isHudVisible) 58.dp else 20.dp,
                        start = 24.dp,
                        end = 24.dp
                    )
            )
        }

        if (showNoCaptionsOsd) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xCC0B0E16),
                border = BorderStroke(1.dp, Color(0xFF263248)),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 18.dp)
            ) {
                Text(
                    text = "No captions available",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }

        if (!qualityOsdLabel.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xD90B0E16),
                border = BorderStroke(1.dp, Color(0xFF263248)),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(bottom = 84.dp)
            ) {
                Text(
                    text = qualityOsdLabel,
                    color = Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }

        if (!trailerPlayer.isFirstFrameRendered || trailerPlayer.isBuffering) {
            PacedLoadingSpinner(
                color = Color(0xFF60A5FA),
                strokeWidth = 2.5.dp,
                modifier = Modifier
                    .size(28.dp)
                    .align(Alignment.Center)
            )
        }

        if (isHudVisible) {
            // Top Overlay Header (Fullscreen Back + Title on left; YouTube + Close on right)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .then(
                        if (isTrailerFullscreen) {
                            Modifier.background(
                                Brush.verticalGradient(
                                    colors = listOf(Color(0xB307090E), Color.Transparent)
                                )
                            )
                        } else {
                            Modifier
                        }
                    )
                    .padding(
                        horizontal = if (isTrailerFullscreen) 20.dp else 12.dp,
                        vertical = if (isTrailerFullscreen) 16.dp else 12.dp
                    )
            ) {
                if (isTrailerFullscreen) {
                    val backInteraction = remember { MutableInteractionSource() }
                    val backHovered by backInteraction.collectIsHoveredAsState()
                    Row(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(end = 150.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (backHovered) Color(0x33FFFFFF) else Color.Transparent)
                            .clickable(
                                interactionSource = backInteraction,
                                indication = null,
                                onClick = {
                                    lastPointerMoveMs = System.currentTimeMillis()
                                    onExitFullscreen()
                                }
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Exit fullscreen",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = title,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (availableTrailers.size > 1) {
                        TrailerSwitcherPillButton(
                            availableTrailers = availableTrailers,
                            selectedTrailerIndex = selectedTrailerIndex,
                            onSelectTrailerIndex = { idx ->
                                lastPointerMoveMs = System.currentTimeMillis()
                                onSelectTrailerIndex(idx)
                            },
                            externalExpanded = showTrailerSwitcherMenu,
                            onExpandedChange = { expanded ->
                                lastPointerMoveMs = System.currentTimeMillis()
                                showTrailerSwitcherMenu = expanded
                            }
                        )
                    }
                    if (trailer.youtubeWatchUrl.isNotBlank()) {
                        TrailerOverlayPillButton(
                            label = "YouTube ↗",
                            onClick = {
                                runCatching {
                                    if (Desktop.isDesktopSupported()) {
                                        Desktop.getDesktop().browse(URI(trailer.youtubeWatchUrl))
                                    }
                                }
                            }
                        )
                    }
                    TrailerClosePill(onClick = onCloseTrailer)
                }
            }

            // Upward Studio Obsidian Quality List Menu
            if (showTrailerQualityMenu) {
                val menuOptions = if (trailerQualityOptions.isNotEmpty()) {
                    trailerQualityOptions
                } else {
                    listOf(TrailerQualityOption(label = "Auto", streamUrl = "", heightPx = 0))
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xF20F1420),
                    border = BorderStroke(1.dp, Color(0xFF263248)),
                    shadowElevation = 14.dp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = 52.dp, end = 14.dp)
                        .widthIn(min = 148.dp, max = 190.dp)
                        .pointerInput(Unit) {
                            detectTapGestures { /* Consume taps inside menu */ }
                        }
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 6.dp)
                    ) {
                        Text(
                            text = "QUALITY",
                            color = Color(0xFF64748B),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                        )
                        val indexedOptions = menuOptions.mapIndexed { index, option -> index to option }
                        val visibleOptions = indexedOptions.filter { (index, _) -> index !in failedQualityIndices }
                            .ifEmpty { indexedOptions }
                        visibleOptions.forEach { (index, option) ->
                            val isSelected = index == selectedQualityIndex
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (isSelected) Color(0xFF132238) else Color.Transparent)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = {
                                            lastPointerMoveMs = System.currentTimeMillis()
                                            onSelectQualityIndex(index)
                                        }
                                    )
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = option.label,
                                    color = if (isSelected) Color(0xFF38BDF8) else Color.White,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                )
                                if (isSelected) {
                                    Text(
                                        text = "✓",
                                        color = Color(0xFF38BDF8),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Transport Bar
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xD907090E))
                        )
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 1. Play / Pause
                    Icon(
                        imageVector = if (trailerPlayer.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (trailerPlayer.isPlaying) "Pause" else "Play",
                        tint = Color.White,
                        modifier = Modifier
                            .size(22.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    lastPointerMoveMs = System.currentTimeMillis()
                                    trailerPlayer.togglePlayPause()
                                }
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                    )

                    // 2. Interactive Seek Bar
                    val progressFraction = if (trailerPlayer.totalDurationMs > 0L) {
                        (trailerPlayer.currentTimeMs.toFloat() / trailerPlayer.totalDurationMs.toFloat())
                            .coerceIn(0f, 1f)
                    } else {
                        trailerPlayer.positionFraction.coerceIn(0f, 1f)
                    }
                    TrailerTrackBar(
                        fraction = progressFraction,
                        onSeekFraction = { frac ->
                            lastPointerMoveMs = System.currentTimeMillis()
                            trailerPlayer.seekToFraction(frac)
                        },
                        onScrubStateChanged = { scrubbing -> isScrubbing = scrubbing },
                        modifier = Modifier.weight(1f)
                    )

                    // 3. Monospace Timecode
                    val timeText = "${formatTrailerTime(trailerPlayer.currentTimeMs)} / ${formatTrailerTime(trailerPlayer.totalDurationMs)}"
                    Text(
                        text = timeText,
                        color = Color(0xFFCBD5E1),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )

                    // 4. Mute / Unmute
                    val isMutedOrZero = trailerPlayer.isMuted || trailerPlayer.volume == 0
                    Icon(
                        imageVector = if (isMutedOrZero) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = if (isMutedOrZero) "Unmute" else "Mute",
                        tint = Color.White,
                        modifier = Modifier
                            .size(18.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    lastPointerMoveMs = System.currentTimeMillis()
                                    trailerPlayer.toggleMute()
                                }
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                    )

                    // 5. Compact Volume Slider
                    val volFraction = if (trailerPlayer.isMuted) 0f else (trailerPlayer.volume / 100f).coerceIn(0f, 1f)
                    TrailerTrackBar(
                        fraction = volFraction,
                        onSeekFraction = { frac ->
                            lastPointerMoveMs = System.currentTimeMillis()
                            trailerPlayer.setVolumeLevel((frac * 100f).toInt())
                        },
                        onScrubStateChanged = { scrubbing -> isScrubbing = scrubbing },
                        modifier = Modifier.width(64.dp)
                    )

                    // 6. Quality Toggle Pill
                    val qualityInteraction = remember { MutableInteractionSource() }
                    val qualityHovered by qualityInteraction.collectIsHoveredAsState()
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (qualityHovered) Color(0x40FFFFFF) else Color(0x26FFFFFF))
                            .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(6.dp))
                            .clickable(
                                interactionSource = qualityInteraction,
                                indication = null,
                                onClick = {
                                    lastPointerMoveMs = System.currentTimeMillis()
                                    onToggleQualityMenu()
                                }
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = qualityLabel,
                            color = if (hasMultipleQualities) Color(0xFF38BDF8) else Color(0xFFCBD5E1),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    // 7. Captions (CC) Toggle Button
                    Icon(
                        imageVector = Icons.Rounded.ClosedCaption,
                        contentDescription = "Captions",
                        tint = if (isTrailerCaptionsOn) Color(0xFF38BDF8) else Color.White,
                        modifier = Modifier
                            .size(20.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    lastPointerMoveMs = System.currentTimeMillis()
                                    onToggleCaptions()
                                }
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                    )

                    // 7. Fullscreen Toggle Button
                    Icon(
                        imageVector = if (isTrailerFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                        contentDescription = if (isTrailerFullscreen) "Exit Fullscreen" else "Fullscreen",
                        tint = Color.White,
                        modifier = Modifier
                            .size(20.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    lastPointerMoveMs = System.currentTimeMillis()
                                    onToggleFullscreen()
                                }
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                    )
                }
            }
        }
    }
}

@Composable
private fun TrailerTrackBar(
    fraction: Float,
    onSeekFraction: (Float) -> Unit,
    onScrubStateChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val hoverInteraction = remember { MutableInteractionSource() }
    val hovered by hoverInteraction.collectIsHoveredAsState()
    val focused by hoverInteraction.collectIsFocusedAsState()
    val currentFraction by rememberUpdatedState(fraction.coerceIn(0f, 1f))

    Box(
        modifier = modifier
            .height(18.dp)
            .focusable(interactionSource = hoverInteraction)
            .semantics {
                contentDescription = "Slider control"
                progressBarRangeInfo = ProgressBarRangeInfo(currentFraction, 0f..1f)
                setProgress { target ->
                    onSeekFraction(target.coerceIn(0f, 1f))
                    true
                }
            }
            .onKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (keyEvent.key) {
                    Key.DirectionLeft, Key.DirectionDown -> {
                        onSeekFraction((currentFraction - 0.05f).coerceIn(0f, 1f))
                        true
                    }
                    Key.DirectionRight, Key.DirectionUp -> {
                        onSeekFraction((currentFraction + 0.05f).coerceIn(0f, 1f))
                        true
                    }
                    else -> false
                }
            }
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = if (size.width > 0) (offset.x / size.width.toFloat()).coerceIn(0f, 1f) else 0f
                    onSeekFraction(frac)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { onScrubStateChanged(true) },
                    onDragEnd = { onScrubStateChanged(false) },
                    onDragCancel = { onScrubStateChanged(false) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val frac = if (size.width > 0) (change.position.x / size.width.toFloat()).coerceIn(0f, 1f) else 0f
                        onSeekFraction(frac)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(18.dp)) {
            val active = hovered || focused
            val trackHeight = if (active) 4.dp.toPx() else 3.dp.toPx()
            val yTop = (size.height - trackHeight) / 2f
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)
            drawRoundRect(
                color = Color(0x38FFFFFF),
                topLeft = Offset(0f, yTop),
                size = Size(size.width, trackHeight),
                cornerRadius = corner
            )
            val fillW = (size.width * fraction.coerceIn(0f, 1f))
            if (fillW > 0f) {
                drawRoundRect(
                    color = Color(0xFF60A5FA),
                    topLeft = Offset(0f, yTop),
                    size = Size(fillW, trackHeight),
                    cornerRadius = corner
                )
            }
            drawCircle(
                color = if (focused) Color(0xFF93C5FD) else Color.White,
                radius = if (active) 5.dp.toPx() else 4.dp.toPx(),
                center = Offset(fillW.coerceIn(0f, size.width), size.height / 2f)
            )
        }
    }
}

@Composable
private fun TrailerClosePill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(if (hovered) Color(0xE6141A26) else Color(0xCC090D14))
            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "Close trailer",
            tint = Color.White,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun TrailerSwitcherPillButton(
    availableTrailers: List<TrailerInfo>,
    selectedTrailerIndex: Int,
    onSelectTrailerIndex: (Int) -> Unit,
    externalExpanded: Boolean? = null,
    onExpandedChange: ((Boolean) -> Unit)? = null
) {
    var internalExpanded by remember(availableTrailers, selectedTrailerIndex) { mutableStateOf(false) }
    val expanded = externalExpanded ?: internalExpanded
    val setExpanded: (Boolean) -> Unit = { next ->
        if (onExpandedChange != null) onExpandedChange(next) else internalExpanded = next
    }
    val density = LocalDensity.current

    Box {
        TrailerOverlayPillButton(
            label = "Trailer ${selectedTrailerIndex + 1}/${availableTrailers.size} ▾",
            onClick = { setExpanded(!expanded) }
        )

        if (expanded) {
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, with(density) { 34.dp.roundToPx() }),
                onDismissRequest = { setExpanded(false) },
                properties = PopupProperties(focusable = true)
            ) {
                LiquidGlassMorphContainer(
                    visible = expanded,
                    seedSize = 26.dp,
                    targetCornerRadius = 12.dp,
                    transformOrigin = TransformOrigin(0.85f, 0.0f),
                    animateOnMount = true,
                    consumeClicksWhenVisible = false,
                    modifier = Modifier.widthIn(min = 210.dp, max = 300.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 6.dp)
                    ) {
                        Text(
                            text = "TRAILERS",
                            color = Color(0xFF64748B),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                        )
                        availableTrailers.forEachIndexed { index, item ->
                            val isSelected = index == selectedTrailerIndex
                            val rowInteraction = remember { MutableInteractionSource() }
                            val rowHovered by rowInteraction.collectIsHoveredAsState()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        when {
                                            isSelected -> Color(0xFF132238)
                                            rowHovered -> Color(0xFF172033)
                                            else -> Color.Transparent
                                        }
                                    )
                                    .clickable(
                                        interactionSource = rowInteraction,
                                        indication = null,
                                        onClick = {
                                            setExpanded(false)
                                            onSelectTrailerIndex(index)
                                        }
                                    )
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "${index + 1}. ${item.title}",
                                        color = if (isSelected) Color(0xFF38BDF8) else Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val sub = listOf(item.typeLabel, item.durationFormatted)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · ")
                                    if (sub.isNotBlank()) {
                                        Text(
                                            text = sub,
                                            color = Color(0xFF94A3B8),
                                            fontSize = 10.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Text(
                                        text = "✓",
                                        color = Color(0xFF38BDF8),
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
    }
}

@Composable
private fun TrailerOverlayPillButton(
    label: String,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (hovered) Color(0xE6141A26) else Color(0xCC090D14))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

private fun formatTrailerTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}

// -----------------------------------------------------------------------------
// EXTERNAL TITLE PREVIEW MODAL ("NOT IN DRIVE" TITLES)
// -----------------------------------------------------------------------------

/**
 * Obsidian Cinema External Title Preview Modal displayed when clicking any `"Not in Drive"`
 * search card. Allows inspecting full TMDB/Cinemeta/IMDb metadata and directly updating or
 * removing the title's Watchlist status with Google Drive sync.
 */
@Composable
fun ExternalTitlePreviewModal(
    result: GlobalSearchResult,
    searchQuery: String,
    userEmail: String,
    accessToken: String,
    onDismiss: () -> Unit,
    onNavigateToWatchlist: (WatchlistScrollTarget) -> Unit = {},
    onOpenTmdbSettings: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue

    // On-demand TMDB /find/{imdb_id} detail enrichment for IMDb hits missing plot overview/rating/backdrop
    var enrichedResult by remember(result.id) { mutableStateOf(result) }
    var isEnriching by remember(result.id) {
        mutableStateOf(result.overview.isBlank() && result.imdbId.startsWith("tt"))
    }

    LaunchedEffect(result.id) {
        enrichedResult = result
        if (result.overview.isBlank() && result.imdbId.startsWith("tt")) {
            isEnriching = true
            try {
                enrichedResult = DesktopGlobalSearchEngine.enrichExternalResult(result)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                enrichedResult = result
            } finally {
                isEnriching = false
            }
        } else {
            isEnriching = false
        }
    }

    val existingEntry = remember(enrichedResult, userEmail, watchlistRevision) {
        DesktopWatchlistManager.findEntryForSearchResult(userEmail, enrichedResult)
    }
    val activeStatus = existingEntry?.status

    var modalPosterPair by remember(enrichedResult.id, enrichedResult.title) { mutableStateOf<PosterPair?>(null) }
    LaunchedEffect(enrichedResult.id, enrichedResult.title, enrichedResult.posterUrl, enrichedResult.fallbackPosterUrl) {
        val hasUsablePoster = enrichedResult.posterUrl.isNotBlank() && enrichedResult.posterUrl != enrichedResult.backdropUrl
        val hasUsableFallback = !enrichedResult.fallbackPosterUrl.isNullOrBlank() && enrichedResult.fallbackPosterUrl != enrichedResult.backdropUrl
        if (!hasUsablePoster && !hasUsableFallback) {
            modalPosterPair = DesktopOnlineMetadataResolver.resolveBulletproofPoster(
                rawTitle = enrichedResult.title,
                year = enrichedResult.year.ifBlank { null },
                isSeries = enrichedResult.isSeries
            )
        }
    }

    val posterBitmap = rememberThumbnailBitmap(
        primaryUrl = enrichedResult.posterUrl.takeIf { it.isNotBlank() && it != enrichedResult.backdropUrl }
            ?: enrichedResult.fallbackPosterUrls.firstOrNull { it != enrichedResult.backdropUrl }
            ?: modalPosterPair?.primaryUrl?.takeIf { it.isNotBlank() && it != enrichedResult.backdropUrl },
        fallbackUrl = enrichedResult.fallbackPosterUrl?.takeIf { it.isNotBlank() && it != enrichedResult.backdropUrl }
            ?: enrichedResult.fallbackPosterUrls.firstOrNull { it != enrichedResult.backdropUrl && it != enrichedResult.posterUrl }
            ?: modalPosterPair?.fallbackUrl?.takeIf { it.isNotBlank() && it != enrichedResult.backdropUrl },
        accessToken = accessToken,
        userEmail = userEmail,
        size = ThumbnailSize.CARD,
        cacheKeyPrefix = "preview_poster_${enrichedResult.id}"
    )

    val backdropBitmap = rememberCanonicalArtwork(
        canonicalKey = "search_preview_backdrop_${enrichedResult.id}",
        candidateUrl = enrichedResult.backdropUrl,
        accessToken = accessToken
    )

    fun applyWatchlistStatus(status: WatchlistStatus) {
        if (searchQuery.trim().length >= 2) {
            DesktopSearchHistoryManager.recordSearchQuery(userEmail, searchQuery)
        }
        val saved = DesktopWatchlistManager.setSearchResultWatchlistStatus(
            email = userEmail,
            result = enrichedResult,
            newStatus = status
        )
        if (saved) {
            CoroutineScope(Dispatchers.IO + NonCancellable).launch {
                DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
            }
        }
    }

    fun removeFromWatchlist() {
        if (existingEntry == null) return
        if (searchQuery.trim().length >= 2) {
            DesktopSearchHistoryManager.recordSearchQuery(userEmail, searchQuery)
        }
        DesktopWatchlistManager.removeSearchResultFromWatchlist(
            email = userEmail,
            accessToken = accessToken,
            result = enrichedResult
        )
    }

    // Dimmed Obsidian modal backdrop
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xCC04060A))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.Center
    ) {
        LiquidGlassMaterializeContainer(
            visible = true,
            initialScale = 0.92f,
            riseOffsetDp = 16f,
            animateOnMount = true
        ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color(0xF20C1019),
            border = BorderStroke(1.dp, Color(0x2BFFFFFF)),
            shadowElevation = 28.dp,
            modifier = Modifier
                .widthIn(min = 560.dp, max = 680.dp)
                .padding(24.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { /* Keep clicks inside modal from dismissing */ }
                )
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                // Subtle TMDB w780 cinematic backdrop header when enriched
                if (backdropBitmap != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                    ) {
                        Image(
                            bitmap = backdropBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            alpha = 0.24f,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color(0x3310131B),
                                            ObsidianSurface
                                        )
                                    )
                                )
                        )
                    }
                }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // Top Row: "Not present in your Google Drive" Indicator Pill + Close Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = ObsidianElevated,
                        border = BorderStroke(1.dp, Color(0xFF334155))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudOff,
                                contentDescription = null,
                                tint = SlateSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Not present in your Google Drive",
                                color = TextBody,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    val closeInteraction = remember { MutableInteractionSource() }
                    val closeHovered by closeInteraction.collectIsHoveredAsState()
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(if (closeHovered) ObsidianElevated else Color(0xFF141824))
                            .border(1.dp, ObsidianBorder, CircleShape)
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
                            contentDescription = "Close preview",
                            tint = if (closeHovered) TextPrimary else SlateSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // Main Content: High-Resolution Poster + Metadata & Enriched Overview
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    // Poster Container
                    Box(
                        modifier = Modifier
                            .width(156.dp)
                            .height(234.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(ObsidianElevated)
                            .border(1.dp, Color(0xFF283247), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (posterBitmap != null) {
                            Image(
                                bitmap = posterBitmap,
                                contentDescription = enrichedResult.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = if (enrichedResult.mediaType == SearchMediaType.TV_SERIES) {
                                    Icons.Rounded.Tv
                                } else {
                                    Icons.Rounded.Movie
                                },
                                contentDescription = null,
                                tint = SlateMuted,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                    }

                    // Metadata & Synopsis Column
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = enrichedResult.title,
                                color = TextPrimary,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )

                            if (enrichedResult.originalTitle.isNotBlank() &&
                                !enrichedResult.originalTitle.equals(enrichedResult.title, ignoreCase = true)
                            ) {
                                Text(
                                    text = enrichedResult.originalTitle,
                                    color = SlateMuted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Metadata Pills: Media Type, Year, Rating, Source
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = IceBlueFill,
                                border = BorderStroke(1.dp, IceBlueBorder)
                            ) {
                                Text(
                                    text = if (enrichedResult.mediaType == SearchMediaType.TV_SERIES) "Series" else "Movie",
                                    color = IceBlueText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }

                            if (enrichedResult.year.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = ObsidianElevated,
                                    border = BorderStroke(1.dp, ObsidianBorder)
                                ) {
                                    Text(
                                        text = enrichedResult.year,
                                        color = TextBody,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }

                            if (enrichedResult.rating > 0.0) {
                                RatingPill(rating = enrichedResult.rating)
                            }

                            if (enrichedResult.externalSource.isNotBlank()) {
                                Text(
                                    text = enrichedResult.externalSource,
                                    color = SlateMuted,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        if (enrichedResult.genre.isNotBlank()) {
                            Text(
                                text = enrichedResult.genre,
                                color = SlateSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (enrichedResult.castSubtitle.isNotBlank()) {
                            Text(
                                text = "Starring: ${enrichedResult.castSubtitle}",
                                color = SlateSecondary,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        // Full Overview Synopsis (scrollable when lengthy, with non-blocking TMDB enrich indicator)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 60.dp, max = 136.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            if (isEnriching && enrichedResult.overview.isBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(top = 4.dp)
                                ) {
                                    PacedLoadingSpinner(
                                        size = 13.dp,
                                        strokeWidth = 1.8.dp,
                                        color = IceBlueIcon
                                    )
                                    Text(
                                        text = "Loading plot synopsis & rating...",
                                        color = SlateSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                            } else {
                                Text(
                                    text = enrichedResult.overview.ifBlank {
                                        "No overview synopsis is currently available for this title."
                                    },
                                    color = if (enrichedResult.overview.isNotBlank()) TextBody else SlateMuted,
                                    fontSize = 12.5.sp,
                                    lineHeight = 19.sp
                                )
                            }
                        }
                    }
                }

                // Elevated Action Bar: Watchlist Controls
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ObsidianElevated,
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "WATCHLIST ACTIONS",
                                color = SlateSecondary,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.1.sp
                            )

                            if (activeStatus != null) {
                                WatchlistStatusPill(status = activeStatus)
                            } else {
                                Text(
                                    text = "Not in Watchlist",
                                    color = SlateMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ModalWatchlistActionButton(
                                label = "Watched",
                                icon = Icons.Rounded.CheckCircle,
                                isActive = activeStatus == WatchlistStatus.WATCHED,
                                activeFill = EmeraldFill,
                                activeBorder = EmeraldBorder,
                                activeIconColor = EmeraldIcon,
                                activeTextColor = EmeraldText,
                                onClick = { applyWatchlistStatus(WatchlistStatus.WATCHED) },
                                modifier = Modifier.weight(1f)
                            )

                            ModalWatchlistActionButton(
                                label = "Watch Later",
                                icon = Icons.Rounded.Bookmark,
                                isActive = activeStatus == WatchlistStatus.WATCH_LATER,
                                activeFill = IceBlueFill,
                                activeBorder = IceBlueBorder,
                                activeIconColor = IceBlueIcon,
                                activeTextColor = IceBlueText,
                                onClick = { applyWatchlistStatus(WatchlistStatus.WATCH_LATER) },
                                modifier = Modifier.weight(1f)
                            )

                            ModalWatchlistActionButton(
                                label = "Rewatch",
                                icon = Icons.Rounded.Replay,
                                isActive = activeStatus == WatchlistStatus.REWATCH,
                                activeFill = SilverFill,
                                activeBorder = SilverBorder,
                                activeIconColor = SilverIcon,
                                activeTextColor = SilverText,
                                onClick = { applyWatchlistStatus(WatchlistStatus.REWATCH) },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Remove from Watchlist Button (only shown when already in Watchlist)
                        val canRemove = existingEntry != null
                        if (canRemove) {
                            val removeInteraction = remember { MutableInteractionSource() }
                            val removeHovered by removeInteraction.collectIsHoveredAsState()

                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = if (removeHovered) RoseHoverFill else ObsidianDropdownSurface,
                                border = BorderStroke(
                                    1.dp,
                                    if (removeHovered) RoseText.copy(alpha = 0.55f) else Color(0x33FB7185)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(9.dp))
                                    .clickable(
                                        interactionSource = removeInteraction,
                                        indication = null,
                                        onClick = { removeFromWatchlist() }
                                    )
                                    .pointerHoverIcon(PointerIcon.Hand)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Remove from Watchlist",
                                        tint = RoseText,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Remove from Watchlist",
                                        color = RoseText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        if (!enrichedResult.isSeries) {
                            SaveFranchiseInReleaseOrderButton(
                                title = enrichedResult.title,
                                year = enrichedResult.year,
                                imdbId = enrichedResult.imdbId,
                                tmdbId = null,
                                searchResult = enrichedResult,
                                userEmail = userEmail,
                                accessToken = accessToken,
                                anchorCastAndDirectors = enrichedResult.castSubtitle
                                    .split(",")
                                    .map { it.trim() }
                                    .filter { it.isNotBlank() }
                            )
                            val isInWatchlist = activeStatus == WatchlistStatus.WATCHED ||
                                activeStatus == WatchlistStatus.WATCH_LATER ||
                                activeStatus == WatchlistStatus.REWATCH
                            if (isInWatchlist) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            onDismiss()
                                            onNavigateToWatchlist(
                                                WatchlistScrollTarget(
                                                    title = enrichedResult.title,
                                                    normalizedTitle = DesktopWatchlistManager.normalizeTitle(enrichedResult.title),
                                                    driveId = enrichedResult.driveMediaItem?.id,
                                                    imdbId = enrichedResult.imdbId.ifBlank { null }
                                                )
                                            )
                                        }
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .padding(vertical = 4.dp, horizontal = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "View in Watchlist",
                                        color = ClotubeStudioTokens.CinemaCobalt,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                        contentDescription = "View in Watchlist",
                                        tint = ClotubeStudioTokens.CinemaCobalt,
                                        modifier = Modifier.size(14.dp)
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

@Composable
private fun SaveFranchiseInReleaseOrderButton(
    title: String,
    year: String,
    imdbId: String,
    tmdbId: Int?,
    searchResult: GlobalSearchResult,
    userEmail: String,
    accessToken: String,
    anchorCastAndDirectors: List<String> = emptyList()
) {
    val coroutineScope = rememberCoroutineScope()
    var isResolvingFranchise by remember(searchResult.id, title) { mutableStateOf(false) }
    var feedbackMessage by remember(searchResult.id, title) { mutableStateOf<Pair<String, Boolean>?>(null) }

    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (isHovered && !isResolvingFranchise) ClotubeStudioTokens.ElevatedHover else ClotubeStudioTokens.ElevatedSurface,
            border = BorderStroke(
                width = 1.dp,
                color = if (isHovered) ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.55f) else ClotubeStudioTokens.HairlineDivider
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(
                    enabled = !isResolvingFranchise && userEmail.isNotBlank(),
                    interactionSource = interaction,
                    indication = null
                ) {
                    if (isResolvingFranchise || userEmail.isBlank()) return@clickable
                    isResolvingFranchise = true
                    feedbackMessage = null
                    coroutineScope.launch {
                        val resolvedSeq = withContext(Dispatchers.IO) {
                            val driveMovies = DesktopLibraryCache.loadSync(userEmail)?.movies.orEmpty()
                            val cleanTitle = title.trim()
                            val candidateTmdbId = tmdbId
                                ?: searchResult.externalId
                                    .takeIf { it.startsWith("tmdb_movie_") || (searchResult.externalSource.equals("TMDB", ignoreCase = true) && it.all(Char::isDigit)) }
                                    ?.substringAfterLast('_')
                                    ?.toIntOrNull()
                                ?: searchResult.matchedProviderIds
                                    .firstOrNull { it.startsWith("tmdb_movie_") }
                                    ?.substringAfterLast('_')
                                    ?.toIntOrNull()

                            DesktopSequenceManager.resolveAndCreateFranchiseSequence(
                                email = userEmail,
                                title = cleanTitle,
                                year = year,
                                imdbId = imdbId,
                                tmdbId = candidateTmdbId,
                                driveMovies = driveMovies,
                                driveSeries = emptyList(),
                                anchorCastAndDirectors = anchorCastAndDirectors
                            )
                        }

                        if (resolvedSeq != null) {
                            DesktopSequenceSync.pushLocalSequences(userEmail, accessToken)
                            feedbackMessage = "Saved '${resolvedSeq.name}' (${resolvedSeq.items.size} movies)" to true
                        } else {
                            feedbackMessage = "No multi-movie franchise found for this title" to false
                        }
                        isResolvingFranchise = false
                    }
                }
                .pointerHoverIcon(if (isResolvingFranchise) PointerIcon.Default else PointerIcon.Hand)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (isResolvingFranchise) {
                    PacedLoadingSpinner(
                        color = ClotubeStudioTokens.CinemaCobalt,
                        strokeWidth = 2.dp,
                        size = 14.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.FormatListNumbered,
                        contentDescription = "Save Franchise in Release Order",
                        tint = ClotubeStudioTokens.CinemaCobalt,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isResolvingFranchise) "Resolving Franchise Order..." else "Save Franchise in Release Order",
                    color = ClotubeStudioTokens.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        val feedback = feedbackMessage
        if (feedback != null) {
            val (msg, isOk) = feedback
            Text(
                text = msg,
                color = if (isOk) Color(0xFF34D399) else ClotubeStudioTokens.TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun ModalWatchlistActionButton(
    label: String,
    icon: ImageVector,
    isActive: Boolean,
    activeFill: Color,
    activeBorder: Color,
    activeIconColor: Color,
    activeTextColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val bg by animateColorAsState(
        targetValue = when {
            isActive -> activeFill
            hovered -> ObsidianCardHover
            else -> ObsidianCardBase
        },
        animationSpec = tween(150),
        label = "ModalActionBg"
    )

    val border by animateColorAsState(
        targetValue = when {
            isActive -> activeBorder
            hovered -> Color(0xFF3A4660)
            else -> ObsidianBorder
        },
        animationSpec = tween(150),
        label = "ModalActionBorder"
    )

    Surface(
        shape = RoundedCornerShape(9.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isActive) activeIconColor else TextBody,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                color = if (isActive) activeTextColor else TextBody,
                fontSize = 12.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun proxyExternalTrailerStreamUrl(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    if (trimmed.isBlank()) return trimmed
    val isExternalHttp = (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)) &&
        !trimmed.startsWith("http://127.0.0.1:", ignoreCase = true) &&
        !trimmed.startsWith("http://localhost:", ignoreCase = true)
    return if (isExternalHttp) {
        LocalStreamServer.buildProxyUrl(
            targetUrl = trimmed,
            referer = "https://www.youtube.com/"
        )
    } else {
        trimmed
    }
}
