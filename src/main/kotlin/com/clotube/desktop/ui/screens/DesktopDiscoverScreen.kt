package com.clotube.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clotube.desktop.data.DesktopDriveCatalogMatcher
import com.clotube.desktop.data.DesktopGlobalSearchEngine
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
    modifier: Modifier = Modifier
) {
    val cleanQuery = searchQuery.trim()
    val isSearchMode = cleanQuery.length >= 2

    val isOnline by DesktopNetworkMonitor.isOnline.collectAsState()

    var selectedGenre by remember { mutableStateOf("All") }
    var selectedDetailResult by remember { mutableStateOf<GlobalSearchResult?>(null) }
    var retainedDetailResult by remember { mutableStateOf<GlobalSearchResult?>(null) }
    var isTrailerFullscreen by remember { mutableStateOf(false) }
    val posterTransitionState = LocalPosterTransitionState.current

    LaunchedEffect(cleanQuery) {
        selectedDetailResult = null
    }

    LaunchedEffect(selectedDetailResult) {
        if (selectedDetailResult != null) {
            retainedDetailResult = selectedDetailResult
        } else {
            isTrailerFullscreen = false
        }
        onDetailOrTrailerActiveChanged(selectedDetailResult != null)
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

    // Build local Drive browse models once per library/profile change
    val driveBrowseItems = remember(userEmail, movies, series) {
        DesktopGlobalSearchEngine.buildDriveBrowseResults(
            userEmail = userEmail,
            movies = movies,
            series = series
        )
    }

    // Online Discover feeds (Trending Now + Popular Series) keyed by selectedGenre & connectivity
    var discoverFeeds by remember {
        mutableStateOf(DesktopGlobalSearchEngine.DiscoverBrowseFeeds(emptyList(), emptyList()))
    }
    var isFetchingFeeds by remember { mutableStateOf(false) }

    LaunchedEffect(selectedGenre, isOnline) {
        if (!isOnline) {
            discoverFeeds = DesktopGlobalSearchEngine.DiscoverBrowseFeeds(emptyList(), emptyList())
            isFetchingFeeds = false
            return@LaunchedEffect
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

    val driveFilteredByGenre = remember(driveBrowseItems, selectedGenre) {
        if (selectedGenre == "All") {
            driveBrowseItems
        } else {
            driveBrowseItems.filter { it.genre.contains(selectedGenre, ignoreCase = true) }
        }
    }

    val driveMoviesFallback = remember(driveFilteredByGenre) {
        val onlyMovies = driveFilteredByGenre.filter { it.mediaType == SearchMediaType.MOVIE }
        onlyMovies.ifEmpty { driveFilteredByGenre }
    }

    val driveSeriesFallback = remember(driveFilteredByGenre) {
        driveFilteredByGenre.filter { it.isSeries }
    }

    // Merge & enrich online Trending Now with local Drive matches via DesktopDriveCatalogMatcher
    val trendingNowItems = remember(discoverFeeds.trendingNow, driveBrowseItems, driveMoviesFallback) {
        val online = discoverFeeds.trendingNow
        if (online.isEmpty()) {
            driveMoviesFallback
        } else {
            val matchedLocal = driveBrowseItems.filter { local ->
                online.any { candidate -> DesktopDriveCatalogMatcher.matchesDriveItem(local, candidate) }
            }
            DesktopDriveCatalogMatcher.mergeAndDeduplicate(
                localResults = matchedLocal,
                onlineResults = online
            )
        }
    }

    // Merge & enrich online Popular Series with local Drive series via DesktopDriveCatalogMatcher
    val popularSeriesItems = remember(discoverFeeds.popularSeries, driveBrowseItems, driveSeriesFallback) {
        val online = discoverFeeds.popularSeries
        if (online.isEmpty()) {
            driveSeriesFallback
        } else {
            val driveSeriesOnly = driveBrowseItems.filter { it.isSeries }
            val matchedLocal = driveSeriesOnly.filter { local ->
                online.any { candidate -> DesktopDriveCatalogMatcher.matchesDriveItem(local, candidate) }
            }
            DesktopDriveCatalogMatcher.mergeAndDeduplicate(
                localResults = matchedLocal,
                onlineResults = online
            )
        }
    }

    // Enrich "In Your Drive" items with matched online metadata/posters/ratings when available
    val inYourDriveItems = remember(driveFilteredByGenre, discoverFeeds) {
        if (driveFilteredByGenre.isEmpty()) {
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
                onSelectResultForDetail = { item -> selectedDetailResult = item },
                onDismiss = onClearSearch,
                modifier = Modifier.fillMaxSize()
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

                    // Genre Filter Capsule Strip
                    item(key = "discover_genre_strip") {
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
                    }

                    // Shelf 1: Trending Now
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
                            onCardClick = { item ->
                                selectedDetailResult = item
                            }
                        )
                    }

                    // Shelf 2: Popular Series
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
                            onCardClick = { item ->
                                selectedDetailResult = item
                            }
                        )
                    }

                    // Shelf/Grid 3: In Your Drive
                    item(key = "discover_drive_header") {
                        DiscoverSectionTitleRow(
                            title = "In Your Drive",
                            icon = Icons.Rounded.Folder,
                            iconTint = Color(0xFF34D399),
                            count = inYourDriveItems.size,
                            isLoading = false
                        )
                    }

                    if (inYourDriveItems.isEmpty()) {
                        item(key = "discover_drive_empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(ClotubeStudioTokens.ElevatedSurface)
                                    .padding(horizontal = 24.dp, vertical = 28.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Explore,
                                        contentDescription = null,
                                        tint = ClotubeStudioTokens.TextMuted,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = if (selectedGenre == "All") {
                                            "No movies or series found in your Google Drive yet."
                                        } else {
                                            "No $selectedGenre titles found in your Google Drive."
                                        },
                                        color = ClotubeStudioTokens.TextSecondary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    } else {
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
                                                selectedDetailResult = item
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
            visible = selectedDetailResult != null,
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
                        if (selectedDetailResult == null) {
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
                            selectedDetailResult = null
                        },
                        onPlayMovie = { mediaItem ->
                            isTrailerFullscreen = false
                            selectedDetailResult = null
                            onOpenDriveMovie(mediaItem)
                        },
                        onOpenSeries = { seriesItem ->
                            isTrailerFullscreen = false
                            selectedDetailResult = null
                            onOpenDriveSeries(seriesItem, null)
                        },
                        onSelectRelatedTitle = { related ->
                            isTrailerFullscreen = false
                            selectedDetailResult = resolveRelatedTitleToGlobalSearchResult(
                                related = related,
                                userEmail = userEmail,
                                movies = movies,
                                series = series
                            )
                        },
                        onTrailerFullscreenChanged = { isTrailerFullscreen = it }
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
private fun DiscoverSectionTitleRow(
    title: String,
    icon: ImageVector,
    iconTint: Color,
    count: Int,
    isLoading: Boolean,
    trailingAction: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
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
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp
            )
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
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
                        key = { item -> "${title}_${item.id}_${item.isInDrive}_${item.mediaType.name}" }
                    ) { item ->
                        Box(modifier = Modifier.width(cardWidth)) {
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
