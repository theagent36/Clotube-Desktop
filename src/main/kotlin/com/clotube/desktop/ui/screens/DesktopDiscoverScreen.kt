package com.clotube.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.WifiOff
import com.clotube.desktop.ui.components.PacedLoadingSpinner
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clotube.desktop.data.DesktopDriveCatalogMatcher
import com.clotube.desktop.data.DesktopTmdbKeyManager
import com.clotube.desktop.ui.components.DesktopTmdbKeyHintBanner
import com.clotube.desktop.data.DesktopGlobalSearchEngine
import com.clotube.desktop.data.DesktopWatchHistoryManager
import com.clotube.desktop.data.DesktopWatchlistManager
import com.clotube.desktop.data.WatchlistStatus
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.model.GlobalSearchResult
import com.clotube.desktop.model.SearchMediaType
import com.clotube.desktop.network.DesktopNetworkMonitor
import com.clotube.desktop.ui.components.DesktopHybridSearchResultsPane
import com.clotube.desktop.ui.components.ImdbStyleTitleDetailScreen
import com.clotube.desktop.ui.components.SearchPortraitMediaCard
import com.clotube.desktop.ui.components.resolveRelatedTitleToGlobalSearchResult
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LocalPosterTransitionState
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val DiscoverGenres = listOf(
    "All",
    "Action",
    "Sci-Fi",
    "Drama",
    "Thriller",
    "Comedy",
    "Animation",
    "Horror",
    "Documentary"
)

private enum class DiscoverSubPage(val title: String) {
    TRENDING_MOVIES("Trending Movies"),
    POPULAR_SERIES("Popular Series")
}

@Composable
fun DesktopDiscoverScreen(
    searchQuery: String,
    userEmail: String,
    accessToken: String,
    movies: List<DesktopMediaItem>,
    series: List<DesktopMediaItem>,
    onClearSearch: () -> Unit,
    onOpenDriveMovie: (DesktopMediaItem) -> Unit,
    onOpenDriveSeries: (DesktopMediaItem, String?) -> Unit,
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
    val isSearchMode = cleanQuery.length >= 2

    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val historyRevision = DesktopWatchHistoryManager.historyRevision.intValue
    val isOnline by DesktopNetworkMonitor.isOnline.collectAsState()
    val savedTmdbCred by DesktopTmdbKeyManager.credentialState.collectAsState()
    val tmdbAuthError by DesktopTmdbKeyManager.authErrorState.collectAsState()
    val tmdbCredentialRevision by DesktopTmdbKeyManager.credentialRevision.collectAsState()
    val needsTmdbKey = savedTmdbCred.isBlank() || tmdbAuthError != null
    var tmdbBannerDismissed by remember(tmdbAuthError) { mutableStateOf(false) }

    var selectedGenre by remember { mutableStateOf("All") }
    var activeSubPage by remember(userEmail) { mutableStateOf<DiscoverSubPage?>(null) }
    var internalDetailResult by remember { mutableStateOf<GlobalSearchResult?>(null) }
    val activeDetailResult = if (onOpenDetail != null) selectedDetailResult else internalDetailResult
    val openDetail: (GlobalSearchResult) -> Unit = { item ->
        if (onOpenDetail != null) onOpenDetail(item) else internalDetailResult = item
    }
    val closeDetail: () -> Unit = {
        if (onCloseDetail != null) onCloseDetail() else internalDetailResult = null
    }
    var retainedDetailResult by remember { mutableStateOf(activeDetailResult) }
    var isTrailerFullscreen by remember { mutableStateOf(false) }
    val posterTransitionState = LocalPosterTransitionState.current

    LaunchedEffect(isSearchMode) {
        if (isSearchMode) {
            activeSubPage = null
        }
    }

    var previousCleanQuery by remember { mutableStateOf(cleanQuery) }
    LaunchedEffect(cleanQuery) {
        if (cleanQuery != previousCleanQuery) {
            previousCleanQuery = cleanQuery
            closeDetail()
        }
    }

    LaunchedEffect(activeDetailResult) {
        if (activeDetailResult != null) {
            retainedDetailResult = activeDetailResult
        } else {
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

    // Build local Drive browse models once per library/profile/watchlist/history change
    val allDriveBrowseItems = remember(userEmail, movies, series) {
        DesktopGlobalSearchEngine.buildDriveBrowseResults(
            userEmail = userEmail,
            movies = movies,
            series = series
        )
    }

    val browseMovies = remember(userEmail, movies, watchlistRevision, historyRevision) {
        movies.filter { !isMediaItemInActiveWatchlist(userEmail, it) }
    }
    val browseSeries = remember(userEmail, series, watchlistRevision, historyRevision) {
        series.filter { !isMediaItemInActiveWatchlist(userEmail, it) }
    }
    val driveBrowseItems = remember(userEmail, browseMovies, browseSeries) {
        DesktopGlobalSearchEngine.buildDriveBrowseResults(
            userEmail = userEmail,
            movies = browseMovies,
            series = browseSeries
        )
    }

    // Online Discover feeds (Trending Now + Popular Series) keyed by selectedGenre & connectivity
    var discoverFeeds by remember {
        mutableStateOf(DesktopGlobalSearchEngine.DiscoverBrowseFeeds(emptyList(), emptyList()))
    }
    var isFetchingFeeds by remember { mutableStateOf(false) }
    var lastLoadedFeedsRevision by remember { mutableIntStateOf(tmdbCredentialRevision) }

    LaunchedEffect(selectedGenre, isOnline, tmdbCredentialRevision) {
        if (!isOnline) {
            discoverFeeds = DesktopGlobalSearchEngine.DiscoverBrowseFeeds(emptyList(), emptyList())
            isFetchingFeeds = false
            return@LaunchedEffect
        }

        if (tmdbCredentialRevision != lastLoadedFeedsRevision) {
            discoverFeeds = DesktopGlobalSearchEngine.DiscoverBrowseFeeds(emptyList(), emptyList())
            lastLoadedFeedsRevision = tmdbCredentialRevision
        }
        isFetchingFeeds = true
        try {
            discoverFeeds = DesktopGlobalSearchEngine.fetchDiscoverFeeds(selectedGenre)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            discoverFeeds = DesktopGlobalSearchEngine.DiscoverBrowseFeeds(emptyList(), emptyList())
        } finally {
            isFetchingFeeds = false
        }
    }

    val driveFilteredByGenre = remember(driveBrowseItems, selectedGenre, userEmail, watchlistRevision, historyRevision) {
        val genreFiltered = if (selectedGenre == "All") {
            driveBrowseItems
        } else {
            driveBrowseItems.filter { it.genre.contains(selectedGenre, ignoreCase = true) }
        }
        genreFiltered.filter { !isSearchResultInActiveWatchlist(userEmail, it) }
    }

    val driveMoviesFallback = remember(driveFilteredByGenre) {
        val onlyMovies = driveFilteredByGenre.filter { it.mediaType == SearchMediaType.MOVIE }
        onlyMovies.ifEmpty { driveFilteredByGenre }
    }

    val driveSeriesFallback = remember(driveFilteredByGenre) {
        driveFilteredByGenre.filter { it.isSeries }
    }

    // Merge & enrich online Trending Now with local Drive matches via DesktopDriveCatalogMatcher
    val trendingNowItems = remember(
        discoverFeeds.trendingNow,
        allDriveBrowseItems,
        driveMoviesFallback,
        userEmail,
        watchlistRevision,
        historyRevision
    ) {
        val online = discoverFeeds.trendingNow
        val merged = if (online.isEmpty()) {
            driveMoviesFallback
        } else {
            val matchedLocal = allDriveBrowseItems.filter { local ->
                online.any { candidate -> DesktopDriveCatalogMatcher.matchesDriveItem(local, candidate) }
            }
            DesktopDriveCatalogMatcher.mergeAndDeduplicate(
                localResults = matchedLocal,
                onlineResults = online
            )
        }
        merged.filter { !isSearchResultInActiveWatchlist(userEmail, it) }
    }

    // Merge & enrich online Popular Series with local Drive series via DesktopDriveCatalogMatcher
    val popularSeriesItems = remember(
        discoverFeeds.popularSeries,
        allDriveBrowseItems,
        driveSeriesFallback,
        userEmail,
        watchlistRevision,
        historyRevision
    ) {
        val online = discoverFeeds.popularSeries
        val merged = if (online.isEmpty()) {
            driveSeriesFallback
        } else {
            val driveSeriesOnly = allDriveBrowseItems.filter { it.isSeries }
            val matchedLocal = driveSeriesOnly.filter { local ->
                online.any { candidate -> DesktopDriveCatalogMatcher.matchesDriveItem(local, candidate) }
            }
            DesktopDriveCatalogMatcher.mergeAndDeduplicate(
                localResults = matchedLocal,
                onlineResults = online
            )
        }
        merged.filter { !isSearchResultInActiveWatchlist(userEmail, it) }
    }

    // Enrich "In Your Drive" items with matched online metadata/posters/ratings when available
    val inYourDriveItems = remember(
        driveFilteredByGenre,
        discoverFeeds,
        userEmail,
        watchlistRevision,
        historyRevision
    ) {
        val merged = if (driveFilteredByGenre.isEmpty()) {
            emptyList()
        } else {
            val onlinePool = discoverFeeds.trendingNow + discoverFeeds.popularSeries
            if (onlinePool.isEmpty()) {
                driveFilteredByGenre
            } else {
                DesktopDriveCatalogMatcher.mergeAndDeduplicate(
                    localResults = driveFilteredByGenre,
                    onlineResults = onlinePool
                ).filter { it.isInDrive }
            }
        }
        merged.filter { !isSearchResultInActiveWatchlist(userEmail, it) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (isTrailerFullscreen) Color.Black else ClotubeStudioTokens.VoidCanvas)
    ) {
        if (isSearchMode) {
            // Search Mode: Inline Hybrid Global Search results inside Discover workspace
            DesktopHybridSearchResultsPane(
                searchQuery = searchQuery,
                userEmail = userEmail,
                accessToken = accessToken,
                movies = movies,
                series = series,
                onOpenDriveSeries = onOpenDriveSeries,
                onSelectResultForDetail = { item -> openDetail(item) },
                onDismiss = onClearSearch,
                onOpenTmdbSettings = onOpenTmdbSettings,
                modifier = Modifier.fillMaxSize()
            )
        } else if (activeSubPage != null) {
            val currentSubPage = activeSubPage!!
            DiscoverExpandedSubPageView(
                subPage = currentSubPage,
                selectedGenre = selectedGenre,
                onSelectGenre = { selectedGenre = it },
                allDriveBrowseItems = allDriveBrowseItems,
                driveFallbackItems = when (currentSubPage) {
                    DiscoverSubPage.TRENDING_MOVIES -> driveMoviesFallback
                    DiscoverSubPage.POPULAR_SERIES -> driveSeriesFallback
                },
                isOnline = isOnline,
                tmdbCredentialRevision = tmdbCredentialRevision,
                needsTmdbKey = needsTmdbKey,
                tmdbAuthError = tmdbAuthError,
                tmdbBannerDismissed = tmdbBannerDismissed,
                onDismissTmdbBanner = { tmdbBannerDismissed = true },
                onOpenTmdbSettings = onOpenTmdbSettings,
                userEmail = userEmail,
                accessToken = accessToken,
                watchlistRevision = watchlistRevision,
                historyRevision = historyRevision,
                onBackToDiscover = { activeSubPage = null },
                onCardClick = { item -> openDetail(item) }
            )
        } else {
            // Browse Mode: Recent Searches chips + Genre capsules + 2:3 Portrait Shelves & Grid
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val horizontalPadding = 28.dp
                val gridSpacing = 18.dp
                val contentWidth = (maxWidth - horizontalPadding * 2).coerceAtLeast(200.dp)
                val gridColumns = ((contentWidth + gridSpacing) / (180.dp + gridSpacing))
                    .toInt()
                    .coerceAtLeast(2)
                val driveGridRows = remember(inYourDriveItems, gridColumns) {
                    inYourDriveItems.chunked(gridColumns)
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = horizontalPadding,
                        end = horizontalPadding,
                        top = 12.dp,
                        bottom = 64.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    // Top Title & Status Row
                    item(key = "discover_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "Discover",
                                    color = Color.White,
                                    fontSize = 28.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.5).sp
                                )

                                if (cleanQuery.length == 1) {
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = ClotubeStudioTokens.ElevatedSurface
                                    ) {
                                        Text(
                                            text = "Type 1 more character to search",
                                            color = ClotubeStudioTokens.TextSecondary,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }

                            if (!isOnline) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = ClotubeStudioTokens.ElevatedSurface
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.WifiOff,
                                            contentDescription = "Offline",
                                            tint = Color(0xFFF87171),
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = "Offline • Showing Drive catalog",
                                            color = ClotubeStudioTokens.TextSecondary,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Genre Filter Capsule Strip + inline TMDB key hint banner
                    item(key = "discover_genre_strip") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                DiscoverGenres.forEach { genre ->
                                    DiscoverGenreCapsule(
                                        label = genre,
                                        selected = selectedGenre == genre,
                                        onClick = { selectedGenre = genre }
                                    )
                                }
                            }

                            DesktopTmdbKeyHintBanner(
                                visible = needsTmdbKey && !tmdbBannerDismissed,
                                message = tmdbAuthError ?: "Add a free TMDB key for full catalog & genre feeds",
                                isAuthError = tmdbAuthError != null,
                                onActionClick = onOpenTmdbSettings,
                                onDismiss = { tmdbBannerDismissed = true }
                            )
                        }
                    }

                    // Shelf 1: Trending Now
                    if (trendingNowItems.isNotEmpty() || (isFetchingFeeds && discoverFeeds.trendingNow.isEmpty())) {
                        item(key = "discover_trending_shelf") {
                            DiscoverPosterShelfSection(
                                title = "Trending Now",
                                icon = Icons.Rounded.LocalFireDepartment,
                                iconTint = ClotubeStudioTokens.CinemaCobalt,
                                items = trendingNowItems,
                                isLoading = isFetchingFeeds && discoverFeeds.trendingNow.isEmpty(),
                                emptyMessage = "No trending titles found for $selectedGenre",
                                userEmail = userEmail,
                                accessToken = accessToken,
                                onHeaderClick = { activeSubPage = DiscoverSubPage.TRENDING_MOVIES },
                                onCardClick = { item ->
                                    openDetail(item)
                                }
                            )
                        }
                    }

                    // Shelf 2: Popular Series
                    if (popularSeriesItems.isNotEmpty() || (isFetchingFeeds && discoverFeeds.popularSeries.isEmpty())) {
                        item(key = "discover_popular_series_shelf") {
                            DiscoverPosterShelfSection(
                                title = "Popular Series",
                                icon = Icons.Rounded.LiveTv,
                                iconTint = ClotubeStudioTokens.SoftIce,
                                items = popularSeriesItems,
                                isLoading = isFetchingFeeds && discoverFeeds.popularSeries.isEmpty(),
                                emptyMessage = "No popular series found for $selectedGenre",
                                userEmail = userEmail,
                                accessToken = accessToken,
                                onHeaderClick = { activeSubPage = DiscoverSubPage.POPULAR_SERIES },
                                onCardClick = { item ->
                                    openDetail(item)
                                }
                            )
                        }
                    }

                    // Shelf/Grid 3: In Your Drive
                    if (inYourDriveItems.isNotEmpty()) {
                        item(key = "discover_drive_header") {
                            DiscoverSectionTitleRow(
                                title = "In Your Drive",
                                icon = Icons.Rounded.Folder,
                                iconTint = Color(0xFF34D399),
                                count = inYourDriveItems.size,
                                isLoading = false
                            )
                        }

                        items(
                            items = driveGridRows,
                            key = { row -> "drive_row_${row.first().id}_${row.size}" }
                        ) { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(gridSpacing)
                            ) {
                                rowItems.forEach { item ->
                                    Box(modifier = Modifier.weight(1f)) {
                                        SearchPortraitMediaCard(
                                            result = item,
                                            userEmail = userEmail,
                                            accessToken = accessToken,
                                            searchQuery = "",
                                            onCardClick = {
                                                openDetail(item)
                                            }
                                        )
                                    }
                                }
                                repeat((gridColumns - rowItems.size).coerceAtLeast(0)) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Full-Bleed IMDb-Layout Detail View for both Browse & Search Mode cards
        val (originScale, originPivot) = posterTransitionState?.computeOriginTransform(
            posterTransitionState.activeSpec
        ) ?: (0.90f to TransformOrigin.Center)

        AnimatedVisibility(
            visible = activeDetailResult != null,
            enter = scaleIn(
                initialScale = originScale,
                transformOrigin = originPivot,
                animationSpec = tween(360, easing = FluidMotionKit.CinemaDecel)
            ) + fadeIn(
                animationSpec = tween(160, easing = FluidMotionKit.CinemaDecel)
            ),
            exit = scaleOut(
                targetScale = originScale.coerceAtLeast(0.14f),
                transformOrigin = originPivot,
                animationSpec = tween(280, easing = FluidMotionKit.CinemaDecel)
            ) + fadeOut(
                animationSpec = tween(180)
            ),
            modifier = Modifier.fillMaxSize()
        ) {
            retainedDetailResult?.let { detailItem ->
                DisposableEffect(Unit) {
                    onDispose {
                        if (activeDetailResult == null) {
                            retainedDetailResult = null
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF07090E))
                ) {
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
    }
}

@Composable
private fun DiscoverGenreCapsule(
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
            else -> ClotubeStudioTokens.ElevatedSurface
        },
        animationSpec = tween(140),
        label = "DiscoverGenreBg"
    )

    val textColor by animateColorAsState(
        targetValue = when {
            selected -> ClotubeStudioTokens.StudioWhiteInk
            hovered -> ClotubeStudioTokens.TextPrimary
            else -> ClotubeStudioTokens.TextSecondary
        },
        animationSpec = tween(140),
        label = "DiscoverGenreText"
    )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = bgColor,
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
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
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun DiscoverExpandedSubPageView(
    subPage: DiscoverSubPage,
    selectedGenre: String,
    onSelectGenre: (String) -> Unit,
    allDriveBrowseItems: List<GlobalSearchResult>,
    driveFallbackItems: List<GlobalSearchResult>,
    isOnline: Boolean,
    tmdbCredentialRevision: Int,
    needsTmdbKey: Boolean,
    tmdbAuthError: String?,
    tmdbBannerDismissed: Boolean,
    onDismissTmdbBanner: () -> Unit,
    onOpenTmdbSettings: () -> Unit,
    userEmail: String,
    accessToken: String,
    watchlistRevision: Int,
    historyRevision: Int,
    onBackToDiscover: () -> Unit,
    onCardClick: (GlobalSearchResult) -> Unit
) {
    var accumulatedRawItems by remember(subPage, selectedGenre, tmdbCredentialRevision) {
        mutableStateOf<List<GlobalSearchResult>>(emptyList())
    }
    var currentPage by remember(subPage, selectedGenre, tmdbCredentialRevision) { mutableIntStateOf(1) }
    var lastLoadedPage by remember(subPage, selectedGenre, tmdbCredentialRevision) { mutableIntStateOf(0) }
    var isLoadingPage by remember(subPage, selectedGenre, tmdbCredentialRevision) { mutableStateOf(isOnline) }
    var hasMorePages by remember(subPage, selectedGenre, tmdbCredentialRevision) { mutableStateOf(isOnline) }
    val gridState = key(subPage, selectedGenre, tmdbCredentialRevision) { rememberLazyGridState() }

    LaunchedEffect(subPage, selectedGenre, currentPage, isOnline, tmdbCredentialRevision) {
        if (!isOnline) {
            isLoadingPage = false
            hasMorePages = false
            return@LaunchedEffect
        }

        isLoadingPage = true
        var autoSkipToNext = false
        try {
            val response = when (subPage) {
                DiscoverSubPage.TRENDING_MOVIES ->
                    DesktopGlobalSearchEngine.fetchTrendingMoviesPage(currentPage, selectedGenre)
                DiscoverSubPage.POPULAR_SERIES ->
                    DesktopGlobalSearchEngine.fetchPopularSeriesPage(currentPage, selectedGenre)
            }
            val newUniqueItems = filterNewUniqueDiscoveryItems(
                existing = accumulatedRawItems,
                incoming = response.items
            )
            if (newUniqueItems.isNotEmpty()) {
                accumulatedRawItems = accumulatedRawItems + newUniqueItems
            }
            hasMorePages = response.hasMore
            lastLoadedPage = currentPage
            if (newUniqueItems.isEmpty() && response.hasMore && currentPage < 20) {
                autoSkipToNext = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            hasMorePages = false
            lastLoadedPage = currentPage
        } finally {
            isLoadingPage = false
        }
        if (autoSkipToNext) {
            currentPage++
        }
    }

    val visibleSubPageItems = remember(
        subPage,
        accumulatedRawItems,
        allDriveBrowseItems,
        driveFallbackItems,
        isOnline,
        isLoadingPage,
        lastLoadedPage,
        userEmail,
        watchlistRevision,
        historyRevision
    ) {
        val merged = mergeSubPageWithDriveCatalog(
            subPage = subPage,
            accumulatedRawItems = accumulatedRawItems,
            allDriveBrowseItems = allDriveBrowseItems,
            driveFallbackItems = driveFallbackItems,
            isOnline = isOnline,
            isLoadingFirstPage = isLoadingPage && lastLoadedPage == 0
        )
        merged.filter { !isSearchResultInActiveWatchlist(userEmail, it) }
    }

    // Viewport Underflow Auto-Fill (also covers Watchlist-filtered empty page 1 before grid mounts)
    LaunchedEffect(
        subPage,
        selectedGenre,
        isLoadingPage,
        hasMorePages,
        visibleSubPageItems.size,
        currentPage,
        lastLoadedPage,
        isOnline
    ) {
        if (isOnline &&
            !isLoadingPage &&
            hasMorePages &&
            lastLoadedPage >= currentPage &&
            visibleSubPageItems.size < 18 &&
            currentPage < 5
        ) {
            currentPage++
        }
    }

    // Reliable Infinite Scroll Trigger (Both Near-Bottom & Short-Viewport)
    LaunchedEffect(gridState, subPage, selectedGenre, hasMorePages, isLoadingPage, lastLoadedPage, currentPage, isOnline) {
        if (!isOnline) return@LaunchedEffect
        snapshotFlow {
            val info = gridState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            val nearBottom = total > 0 && lastVisible >= (total - 8).coerceAtLeast(0)
            val cannotScrollYet = total > 0 && !gridState.canScrollForward
            nearBottom || cannotScrollYet
        }.collect { shouldLoad ->
            if (shouldLoad && hasMorePages && !isLoadingPage && lastLoadedPage >= currentPage) {
                currentPage++
            }
        }
    }

    val backInteraction = remember { MutableInteractionSource() }
    val backHovered by backInteraction.collectIsHoveredAsState()
    val backContentColor by animateColorAsState(
        targetValue = if (backHovered) Color.White else ClotubeStudioTokens.TextSecondary,
        animationSpec = tween(140),
        label = "DiscoverBackColor"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp)
            .padding(top = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        interactionSource = backInteraction,
                        indication = null,
                        onClick = onBackToDiscover
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back to Discover",
                    tint = backContentColor,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Back to Discover",
                    color = backContentColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            if (!isOnline) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = ClotubeStudioTokens.ElevatedSurface
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WifiOff,
                            contentDescription = "Offline",
                            tint = Color(0xFFF87171),
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "Offline • Showing Drive catalog",
                            color = ClotubeStudioTokens.TextSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = subPage.title,
                color = Color.White,
                fontSize = 27.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp
            )

            if (isLoadingPage) {
                PacedLoadingSpinner(
                    size = 16.dp,
                    strokeWidth = 2.dp,
                    color = ClotubeStudioTokens.CinemaCobalt
                )
            }

            if (!isLoadingPage || visibleSubPageItems.isNotEmpty()) {
                Text(
                    text = "${visibleSubPageItems.size}",
                    color = ClotubeStudioTokens.TextMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = ClotubeStudioTokens.TabularNumericStyle
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DiscoverGenres.forEach { genre ->
                DiscoverGenreCapsule(
                    label = genre,
                    selected = selectedGenre == genre,
                    onClick = { onSelectGenre(genre) }
                )
            }
        }

        DesktopTmdbKeyHintBanner(
            visible = needsTmdbKey && !tmdbBannerDismissed,
            message = tmdbAuthError ?: "Add a free TMDB key for full catalog & genre feeds",
            isAuthError = tmdbAuthError != null,
            onActionClick = onOpenTmdbSettings,
            onDismiss = onDismissTmdbBanner,
            modifier = Modifier.padding(top = 12.dp)
        )

        Spacer(modifier = Modifier.height(8.dp))

        when {
            visibleSubPageItems.isEmpty() && isLoadingPage -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        PacedLoadingSpinner(
                            size = 22.dp,
                            strokeWidth = 2.dp,
                            color = ClotubeStudioTokens.CinemaCobalt
                        )
                        Text(
                            text = "Loading ${subPage.title.lowercase()}...",
                            color = ClotubeStudioTokens.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
            visibleSubPageItems.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ClotubeStudioTokens.ElevatedSurface)
                        .padding(horizontal = 22.dp, vertical = 26.dp)
                ) {
                    Text(
                        text = "No ${subPage.title.lowercase()} found for $selectedGenre",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            else -> {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 185.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 36.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(
                        items = visibleSubPageItems,
                        key = { "subpage_${subPage.name}_${it.id}" }
                    ) { item ->
                        Box(
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(
                                    durationMillis = 220,
                                    easing = FluidMotionKit.CinemaDecel
                                ),
                                placementSpec = spring(
                                    dampingRatio = 0.82f,
                                    stiffness = 360f,
                                    visibilityThreshold = IntOffset.VisibilityThreshold
                                ),
                                fadeOutSpec = tween(
                                    durationMillis = 180,
                                    easing = FluidMotionKit.CinemaDecel
                                )
                            )
                        ) {
                            SearchPortraitMediaCard(
                                result = item,
                                userEmail = userEmail,
                                accessToken = accessToken,
                                searchQuery = "",
                                onCardClick = { onCardClick(item) }
                            )
                        }
                    }

                    if (isLoadingPage && visibleSubPageItems.isNotEmpty()) {
                        item(
                            key = "subpage_${subPage.name}_loading_footer",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 18.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PacedLoadingSpinner(
                                    size = 22.dp,
                                    strokeWidth = 2.dp,
                                    color = ClotubeStudioTokens.CinemaCobalt
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Loading more titles...",
                                    color = ClotubeStudioTokens.TextMuted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    } else if (!hasMorePages && !isLoadingPage && visibleSubPageItems.isNotEmpty()) {
                        item(
                            key = "subpage_${subPage.name}_end_footer",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "All available titles loaded",
                                    color = ClotubeStudioTokens.TextMuted,
                                    fontSize = 12.sp,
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

private val DISCOVERY_TITLE_NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

private fun normalizeDiscoveryTitle(raw: String): String {
    return raw.trim()
        .lowercase()
        .replace(DISCOVERY_TITLE_NON_ALNUM_REGEX, " ")
        .trim()
}

private fun filterNewUniqueDiscoveryItems(
    existing: List<GlobalSearchResult>,
    incoming: List<GlobalSearchResult>
): List<GlobalSearchResult> {
    if (incoming.isEmpty()) return emptyList()

    val seenIds = HashSet<String>(existing.size + incoming.size)
    val seenImdbIds = HashSet<String>(existing.size + incoming.size)
    val seenTmdbIds = HashSet<String>(existing.size + incoming.size)
    val seenTitleYears = HashSet<String>(existing.size + incoming.size)

    fun extractPositiveTmdbId(item: GlobalSearchResult): String? {
        if (!item.externalSource.equals("TMDB", ignoreCase = true)) return null
        val trimmed = item.externalId.trim()
        val numeric = trimmed.toLongOrNull() ?: return null
        return if (numeric > 0L) "${item.mediaType.name}|$trimmed" else null
    }

    fun registerKeys(item: GlobalSearchResult) {
        item.id.trim().takeIf { it.isNotBlank() }?.let { seenIds.add(it) }
        item.imdbId.trim().lowercase().takeIf { it.startsWith("tt") }?.let { seenImdbIds.add(it) }
        extractPositiveTmdbId(item)?.let { seenTmdbIds.add(it) }
        val normTitle = normalizeDiscoveryTitle(item.title)
        if (normTitle.isNotBlank()) {
            seenTitleYears.add("$normTitle|${item.year.trim()}")
        }
    }

    for (item in existing) {
        registerKeys(item)
    }

    val uniqueIncoming = ArrayList<GlobalSearchResult>(incoming.size)
    for (candidate in incoming) {
        val idKey = candidate.id.trim()
        val imdbKey = candidate.imdbId.trim().lowercase().takeIf { it.startsWith("tt") }
        val tmdbKey = extractPositiveTmdbId(candidate)
        val normTitle = normalizeDiscoveryTitle(candidate.title)
        val titleYearKey = if (normTitle.isNotBlank()) "$normTitle|${candidate.year.trim()}" else null

        val isDuplicate = (idKey.isNotBlank() && idKey in seenIds) ||
            (imdbKey != null && imdbKey in seenImdbIds) ||
            (tmdbKey != null && tmdbKey in seenTmdbIds) ||
            (titleYearKey != null && titleYearKey in seenTitleYears)

        if (!isDuplicate) {
            uniqueIncoming.add(candidate)
            registerKeys(candidate)
        }
    }

    return uniqueIncoming
}

private fun mergeSubPageWithDriveCatalog(
    subPage: DiscoverSubPage,
    accumulatedRawItems: List<GlobalSearchResult>,
    allDriveBrowseItems: List<GlobalSearchResult>,
    driveFallbackItems: List<GlobalSearchResult>,
    isOnline: Boolean,
    isLoadingFirstPage: Boolean
): List<GlobalSearchResult> {
    if (accumulatedRawItems.isEmpty()) {
        return if (!isOnline || !isLoadingFirstPage) driveFallbackItems else emptyList()
    }

    val localCandidates = when (subPage) {
        DiscoverSubPage.TRENDING_MOVIES -> allDriveBrowseItems.filter { it.mediaType == SearchMediaType.MOVIE }
        DiscoverSubPage.POPULAR_SERIES -> allDriveBrowseItems.filter { it.isSeries }
    }
    val matchedLocal = localCandidates.filter { local ->
        accumulatedRawItems.any { candidate ->
            DesktopDriveCatalogMatcher.matchesDriveItem(local, candidate)
        }
    }
    val merged = DesktopDriveCatalogMatcher.mergeAndDeduplicate(
        localResults = matchedLocal,
        onlineResults = accumulatedRawItems
    )

    val positionById = HashMap<String, Int>(accumulatedRawItems.size)
    val positionByImdb = HashMap<String, Int>(accumulatedRawItems.size)
    val positionByTmdb = HashMap<String, Int>(accumulatedRawItems.size)
    val positionByTitleYear = HashMap<String, Int>(accumulatedRawItems.size)

    accumulatedRawItems.forEachIndexed { index, raw ->
        raw.id.trim().takeIf { it.isNotBlank() }?.let { positionById.putIfAbsent(it, index) }
        raw.imdbId.trim().lowercase().takeIf { it.startsWith("tt") }?.let {
            positionByImdb.putIfAbsent(it, index)
        }
        if (raw.externalSource.equals("TMDB", ignoreCase = true)) {
            val ext = raw.externalId.trim()
            if ((ext.toLongOrNull() ?: 0L) > 0L) {
                positionByTmdb.putIfAbsent("${raw.mediaType.name}|$ext", index)
            }
        }
        val normTitle = normalizeDiscoveryTitle(raw.title)
        if (normTitle.isNotBlank()) {
            positionByTitleYear.putIfAbsent("$normTitle|${raw.year.trim()}", index)
        }
    }

    fun originalOrderFor(item: GlobalSearchResult): Int {
        positionById[item.id.trim()]?.let { return it }
        item.imdbId.trim().lowercase().takeIf { it.startsWith("tt") }?.let { imdb ->
            positionByImdb[imdb]?.let { return it }
        }
        val ext = item.externalId.trim()
        if (ext.isNotBlank()) {
            positionByTmdb["${item.mediaType.name}|$ext"]?.let { return it }
        }
        val normTitle = normalizeDiscoveryTitle(item.title)
        if (normTitle.isNotBlank()) {
            positionByTitleYear["$normTitle|${item.year.trim()}"]?.let { return it }
        }
        if (item.isInDrive) {
            val matchedIdx = accumulatedRawItems.indexOfFirst { raw ->
                DesktopDriveCatalogMatcher.matchesDriveItem(item, raw)
            }
            if (matchedIdx >= 0) return matchedIdx
        }
        return Int.MAX_VALUE
    }

    return merged
        .sortedBy { originalOrderFor(it) }
        .distinctBy { it.id }
}

@Composable
private fun DiscoverSectionTitleRow(
    title: String,
    icon: ImageVector,
    iconTint: Color,
    count: Int,
    isLoading: Boolean,
    onHeaderClick: (() -> Unit)? = null,
    trailingAction: (@Composable () -> Unit)? = null
) {
    val headerInteraction = remember { MutableInteractionSource() }
    val headerHovered by headerInteraction.collectIsHoveredAsState()
    val headerBg by animateColorAsState(
        targetValue = if (onHeaderClick != null && headerHovered) {
            ClotubeStudioTokens.ElevatedHover.copy(alpha = 0.7f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(140),
        label = "DiscoverHeaderBg"
    )
    val viewAllColor by animateColorAsState(
        targetValue = if (headerHovered) Color.White else ClotubeStudioTokens.TextSecondary,
        animationSpec = tween(140),
        label = "DiscoverViewAllColor"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val headerModifier = if (onHeaderClick != null) {
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(headerBg)
                .clickable(
                    interactionSource = headerInteraction,
                    indication = null,
                    onClick = onHeaderClick
                )
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(horizontal = 6.dp, vertical = 4.dp)
        } else {
            Modifier
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = headerModifier
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = title,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp
            )
            if (isLoading) {
                PacedLoadingSpinner(
                    size = 14.dp,
                    strokeWidth = 2.dp,
                    color = ClotubeStudioTokens.CinemaCobalt
                )
            } else {
                Text(
                    text = "$count",
                    color = ClotubeStudioTokens.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = ClotubeStudioTokens.TabularNumericStyle
                )
            }
            if (onHeaderClick != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "View all",
                        color = viewAllColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Open $title",
                        tint = viewAllColor,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        trailingAction?.invoke()
    }
}

@Composable
private fun DiscoverPosterShelfSection(
    title: String,
    icon: ImageVector,
    iconTint: Color,
    items: List<GlobalSearchResult>,
    isLoading: Boolean,
    emptyMessage: String,
    userEmail: String,
    accessToken: String,
    onCardClick: (GlobalSearchResult) -> Unit,
    onHeaderClick: (() -> Unit)? = null,
    cardWidth: Dp = 176.dp
) {
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        DiscoverSectionTitleRow(
            title = title,
            icon = icon,
            iconTint = iconTint,
            count = items.size,
            isLoading = isLoading,
            onHeaderClick = onHeaderClick,
            trailingAction = if (items.size > 4) {
                {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ShelfScrollButton(
                            icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = "Scroll $title left",
                            enabled = listState.canScrollBackward,
                            onClick = {
                                coroutineScope.launch {
                                    val target = (listState.firstVisibleItemIndex - 3).coerceAtLeast(0)
                                    listState.animateScrollToItem(target)
                                }
                            }
                        )
                        ShelfScrollButton(
                            icon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "Scroll $title right",
                            enabled = listState.canScrollForward,
                            onClick = {
                                coroutineScope.launch {
                                    val target = (listState.firstVisibleItemIndex + 3)
                                        .coerceAtMost((items.size - 1).coerceAtLeast(0))
                                    listState.animateScrollToItem(target)
                                }
                            }
                        )
                    }
                }
            } else null
        )

        when {
            isLoading && items.isEmpty() -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    repeat(6) {
                        Box(
                            modifier = Modifier
                                .width(cardWidth)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(ClotubeStudioTokens.ElevatedSurface)
                        )
                    }
                }
            }
            items.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ClotubeStudioTokens.ElevatedSurface)
                        .padding(horizontal = 20.dp, vertical = 22.dp)
                ) {
                    Text(
                        text = emptyMessage,
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            else -> {
                LazyRow(
                    state = listState,
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(
                        items = items,
                        key = { item -> "shelf_${title}_${item.id}" }
                    ) { item ->
                        Box(
                            modifier = Modifier
                                .width(cardWidth)
                                .animateItem(
                                    fadeInSpec = tween(
                                        durationMillis = 220,
                                        easing = FluidMotionKit.CinemaDecel
                                    ),
                                    placementSpec = spring(
                                        dampingRatio = 0.82f,
                                        stiffness = 360f,
                                        visibilityThreshold = IntOffset.VisibilityThreshold
                                    ),
                                    fadeOutSpec = tween(
                                        durationMillis = 180,
                                        easing = FluidMotionKit.CinemaDecel
                                    )
                                )
                        ) {
                            SearchPortraitMediaCard(
                                result = item,
                                userEmail = userEmail,
                                accessToken = accessToken,
                                searchQuery = "",
                                onCardClick = { onCardClick(item) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfScrollButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(
                when {
                    !enabled -> ClotubeStudioTokens.ElevatedSurface.copy(alpha = 0.45f)
                    hovered -> ClotubeStudioTokens.ElevatedHover
                    else -> ClotubeStudioTokens.ElevatedSurface
                }
            )
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) ClotubeStudioTokens.TextPrimary else ClotubeStudioTokens.TextMuted.copy(alpha = 0.5f),
            modifier = Modifier.size(16.dp)
        )
    }
}

private fun isSearchResultInActiveWatchlist(
    userEmail: String,
    result: GlobalSearchResult
): Boolean {
    if (userEmail.isBlank()) return false
    val status = DesktopWatchlistManager.getStatusForSearchResult(userEmail, result)
    if (status == WatchlistStatus.WATCHED ||
        status == WatchlistStatus.WATCH_LATER ||
        status == WatchlistStatus.REWATCH
    ) {
        return true
    }
    if (result.isInDrive &&
        result.mediaType == SearchMediaType.MOVIE &&
        !DesktopWatchlistManager.isExplicitlyRemovedFromWatchlist(userEmail, result.title, result.id) &&
        DesktopWatchHistoryManager.isEpisodeWatched(userEmail, result.id)
    ) {
        return true
    }
    return false
}

private fun isMediaItemInActiveWatchlist(
    userEmail: String,
    item: DesktopMediaItem
): Boolean {
    if (userEmail.isBlank()) return false
    val status = DesktopWatchlistManager.getStatusForMedia(userEmail, item.title, item.id)
    if (status == WatchlistStatus.WATCHED ||
        status == WatchlistStatus.WATCH_LATER ||
        status == WatchlistStatus.REWATCH
    ) {
        return true
    }
    if (!item.isSeries &&
        !DesktopWatchlistManager.isExplicitlyRemovedFromWatchlist(userEmail, item.title, item.id) &&
        DesktopWatchHistoryManager.isEpisodeWatched(userEmail, item.id)
    ) {
        return true
    }
    return false
}
