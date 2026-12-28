package com.clotube.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.clotube.desktop.data.*
import com.clotube.desktop.image.DesktopCanonicalImageCache
import com.clotube.desktop.image.rememberCanonicalArtwork
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.model.GlobalSearchResult
import com.clotube.desktop.model.SearchMediaType
import com.clotube.desktop.network.DesktopNetworkMonitor
import com.clotube.desktop.ui.motion.DetentSheetContainer
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LocalAmbientGlassConfig
import com.clotube.desktop.ui.motion.rememberFocusGatedRotation
import com.clotube.desktop.ui.motion.symbolBounce
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class WatchlistViewTab(val label: String) {
    MY_LIST("My List"),
    SEQUENCES("Sequences")
}

private sealed interface WatchlistModalState {
    data object StudioPresetPicker : WatchlistModalState
    data object CustomSequenceBuilder : WatchlistModalState
    data class WatchlistEditor(val initialEntry: WatchlistEntry?) : WatchlistModalState
}

private enum class WatchlistFilter(val label: String) {
    ALL("All"),
    WATCHED("Watched"),
    WATCH_LATER("Watch Later"),
    REWATCH("Re-watch"),
    CUSTOM_ONLY("Not in Drive")
}

data class WatchlistScrollTarget(
    val title: String,
    val normalizedTitle: String,
    val driveId: String? = null,
    val imdbId: String? = null,
    val nonce: Long = System.nanoTime()
)

@Composable
fun FigmaWatchlistContent(
    userEmail: String,
    accessToken: String,
    movies: List<DesktopMediaItem>,
    series: List<DesktopMediaItem>,
    onMovieClick: (DesktopMediaItem) -> Unit,
    onSeriesClick: (DesktopMediaItem) -> Unit,
    onOpenTitleDetail: (GlobalSearchResult) -> Unit = {},
    initialScrollTarget: WatchlistScrollTarget? = null,
    onConsumeScrollTarget: () -> Unit = {}
) {
    val revision = DesktopWatchlistManager.watchlistRevision.intValue
    val allEntries = remember(userEmail, revision) {
        DesktopWatchlistManager.getVisibleEntries(userEmail)
    }
    val sequenceRevision = DesktopSequenceManager.sequenceRevision.intValue
    val sequences = remember(userEmail, sequenceRevision) {
        DesktopSequenceManager.getVisibleSequences(userEmail)
    }

    var selectedFilter by remember { mutableStateOf(WatchlistFilter.ALL) }
    var activeTab by remember { mutableStateOf(WatchlistViewTab.MY_LIST) }
    var showPresetDialog by remember { mutableStateOf(false) }
    var showCustomSequenceDialog by remember { mutableStateOf(false) }
    var selectedSequenceId by remember { mutableStateOf<String?>(null) }
    var sequenceCascadeKey by remember { mutableIntStateOf(0) }
    var overviewCascadeKey by remember { mutableIntStateOf(0) }
    val selectedSequence = remember(sequences, selectedSequenceId) {
        sequences.firstOrNull { it.id == selectedSequenceId } ?: sequences.firstOrNull()
    }
    var filterQuery by remember { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<WatchlistEntry?>(null) }
    var isRefreshingWatchlist by remember { mutableStateOf(false) }
    var refreshFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    var watchedExpanded by remember { mutableStateOf(true) }
    var watchLaterExpanded by remember { mutableStateOf(true) }
    var rewatchExpanded by remember { mutableStateOf(true) }
    val myListState = rememberLazyListState()
    val isScrollingState = remember { derivedStateOf { myListState.isScrollInProgress } }
    var highlightedEntryId by remember { mutableStateOf<String?>(null) }

    val coroutineScope = rememberCoroutineScope()
    val isOnline by DesktopNetworkMonitor.isOnline.collectAsState()

    LaunchedEffect(userEmail, revision) {
        if (userEmail.isNotBlank()) {
            if (initialScrollTarget != null || myListState.isScrollInProgress) {
                delay(550L)
                while (myListState.isScrollInProgress) {
                    delay(150L)
                }
            }
            DesktopWatchlistManager.resolveMissingOffDrivePosters(
                email = userEmail,
                accessToken = accessToken,
                driveMovies = movies,
                driveSeries = series
            )
        }
    }

    LaunchedEffect(activeTab, userEmail, selectedSequence?.id, movies.size) {
        val activeSequence = selectedSequence
        if (activeTab == WatchlistViewTab.SEQUENCES && userEmail.isNotBlank() && activeSequence != null) {
            if (DesktopSequenceManager.resolveMissingSequencePosters(userEmail, activeSequence.id, movies, series)) {
                DesktopSequenceSync.pushLocalSequences(userEmail, accessToken)
            }
        }
    }

    LaunchedEffect(initialScrollTarget?.nonce) {
        val target = initialScrollTarget ?: return@LaunchedEffect
        activeTab = WatchlistViewTab.MY_LIST
        selectedFilter = WatchlistFilter.ALL
        filterQuery = ""

        withFrameNanos { }

        val currentEntries = DesktopWatchlistManager.getVisibleEntries(userEmail)
        val matchedEntry = currentEntries.firstOrNull { entry ->
            (!target.driveId.isNullOrBlank() && entry.driveId == target.driveId) ||
                (!target.imdbId.isNullOrBlank() && entry.driveId == target.imdbId) ||
                (target.normalizedTitle.isNotBlank() && entry.normalizedTitle == target.normalizedTitle)
        }

        if (matchedEntry != null) {
            when (matchedEntry.status) {
                WatchlistStatus.WATCHED -> watchedExpanded = true
                WatchlistStatus.WATCH_LATER -> watchLaterExpanded = true
                WatchlistStatus.REWATCH -> rewatchExpanded = true
                else -> Unit
            }

            withFrameNanos { }

            val watchedSection = currentEntries.filter { it.status == WatchlistStatus.WATCHED }
            val watchLaterSection = currentEntries.filter { it.status == WatchlistStatus.WATCH_LATER }
            val rewatchSection = currentEntries.filter { it.status == WatchlistStatus.REWATCH }

            val watchedSectionSize = 1 + if (watchedExpanded) watchedSection.size.coerceAtLeast(1) else 0
            val watchLaterSectionSize = 1 + if (watchLaterExpanded) watchLaterSection.size.coerceAtLeast(1) else 0

            val targetIndex = when (matchedEntry.status) {
                WatchlistStatus.WATCHED -> {
                    val idx = watchedSection.indexOfFirst { it.id == matchedEntry.id }
                    if (idx >= 0) 1 + idx else -1
                }
                WatchlistStatus.WATCH_LATER -> {
                    val idx = watchLaterSection.indexOfFirst { it.id == matchedEntry.id }
                    if (idx >= 0) watchedSectionSize + 1 + idx else -1
                }
                WatchlistStatus.REWATCH -> {
                    val idx = rewatchSection.indexOfFirst { it.id == matchedEntry.id }
                    if (idx >= 0) watchedSectionSize + watchLaterSectionSize + 1 + idx else -1
                }
                else -> -1
            }

            if (targetIndex >= 0) {
                if (kotlin.math.abs(targetIndex - myListState.firstVisibleItemIndex) > 10) {
                    myListState.scrollToItem((targetIndex - 6).coerceAtLeast(0))
                }
                myListState.animateScrollToItem(
                    index = targetIndex,
                    scrollOffset = 0
                )
                highlightedEntryId = matchedEntry.id
                onConsumeScrollTarget()
                delay(1800L)
                if (highlightedEntryId == matchedEntry.id) {
                    highlightedEntryId = null
                }
            } else {
                onConsumeScrollTarget()
            }
        } else {
            onConsumeScrollTarget()
        }
    }

    LaunchedEffect(refreshFeedback) {
        if (refreshFeedback != null) {
            delay(2500L)
            refreshFeedback = null
        }
    }

    val driveIdSet = remember(movies, series) {
        (movies + series).map { it.id }.toSet()
    }

    fun isDriveMediaMatchingEntry(entry: WatchlistEntry, media: DesktopMediaItem): Boolean {
        if (!entry.driveId.isNullOrBlank() && !DesktopWatchlistManager.isExternalCanonicalId(entry.driveId)) {
            return media.id == entry.driveId
        }
        val entryNorm = entry.normalizedTitle.ifBlank { DesktopWatchlistManager.normalizeTitle(entry.title) }
        if (entryNorm.isBlank() || DesktopWatchlistManager.normalizeTitle(media.title) != entryNorm) {
            return false
        }
        val entryYear = DesktopWatchlistManager.extractYear(entry.year)
            ?: DesktopWatchlistManager.extractYear(entry.title)
        val mediaYear = DesktopWatchlistManager.extractYear(media.releaseYear)
            ?: DesktopWatchlistManager.extractYear(media.title)
        return entryYear == null || mediaYear == null || kotlin.math.abs(entryYear - mediaYear) <= 1
    }

    LaunchedEffect(userEmail, allEntries.isNotEmpty()) {
        if (userEmail.isNotBlank() && allEntries.isNotEmpty()) {
            if (initialScrollTarget != null) {
                delay(450L)
            }
            val orderedFirst25 = (
                allEntries.asSequence().filter { it.status == WatchlistStatus.WATCHED } +
                    allEntries.asSequence().filter { it.status == WatchlistStatus.WATCH_LATER } +
                    allEntries.asSequence().filter { it.status == WatchlistStatus.REWATCH }
                ).take(25).toList()
            val keysToWarm = orderedFirst25.map { entry ->
                val pool = if (entry.mediaType == WatchlistMediaType.SERIES) series else movies
                val matchedMedia = pool.firstOrNull { isDriveMediaMatchingEntry(entry, it) }
                val driveKeyId = matchedMedia?.id?.takeIf { it.isNotBlank() }
                    ?: entry.driveId?.takeIf { it.isNotBlank() }
                if (driveKeyId != null) {
                    if (entry.mediaType == WatchlistMediaType.SERIES) {
                        DesktopCanonicalImageCache.seriesPosterKey(driveKeyId)
                    } else {
                        DesktopCanonicalImageCache.moviePosterKey(driveKeyId)
                    }
                } else {
                    "watchlist_poster_${entry.id}"
                }
            }
            DesktopCanonicalImageCache.warmDiskCachedArtworks(keysToWarm, maxCount = 25)
        }
    }

    fun isEntryInDrive(entry: WatchlistEntry): Boolean {
        val hasMatchedDriveId = !entry.driveId.isNullOrBlank() &&
            !DesktopWatchlistManager.isExternalCanonicalId(entry.driveId) &&
            driveIdSet.contains(entry.driveId)
        if (hasMatchedDriveId) return true
        if (!entry.driveId.isNullOrBlank() && !DesktopWatchlistManager.isExternalCanonicalId(entry.driveId)) {
            return false
        }
        val pool = if (entry.mediaType == WatchlistMediaType.SERIES) series else movies
        return pool.any { isDriveMediaMatchingEntry(entry, it) }
    }

    val filterCounts = remember(allEntries, movies, series, driveIdSet) {
        mapOf(
            WatchlistFilter.ALL to allEntries.size,
            WatchlistFilter.WATCHED to allEntries.count { it.status == WatchlistStatus.WATCHED },
            WatchlistFilter.WATCH_LATER to allEntries.count { it.status == WatchlistStatus.WATCH_LATER },
            WatchlistFilter.REWATCH to allEntries.count { it.status == WatchlistStatus.REWATCH },
            WatchlistFilter.CUSTOM_ONLY to allEntries.count { !isEntryInDrive(it) }
        )
    }

    val filteredEntries = remember(allEntries, selectedFilter, filterQuery, movies, series, driveIdSet) {
        allEntries.filter { entry ->
            val matchesFilter = when (selectedFilter) {
                WatchlistFilter.ALL -> true
                WatchlistFilter.WATCHED -> entry.status == WatchlistStatus.WATCHED
                WatchlistFilter.WATCH_LATER -> entry.status == WatchlistStatus.WATCH_LATER
                WatchlistFilter.REWATCH -> entry.status == WatchlistStatus.REWATCH
                WatchlistFilter.CUSTOM_ONLY -> !isEntryInDrive(entry)
            }
            val matchesQuery = filterQuery.isBlank() ||
                entry.title.contains(filterQuery.trim(), ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    val watchedEntries = remember(filteredEntries) {
        filteredEntries.filter { it.status == WatchlistStatus.WATCHED }
    }
    val watchLaterEntries = remember(filteredEntries) {
        filteredEntries.filter { it.status == WatchlistStatus.WATCH_LATER }
    }
    val rewatchEntries = remember(filteredEntries) {
        filteredEntries.filter { it.status == WatchlistStatus.REWATCH }
    }

    val activeModal: WatchlistModalState? = when {
        showPresetDialog -> WatchlistModalState.StudioPresetPicker
        showCustomSequenceDialog -> WatchlistModalState.CustomSequenceBuilder
        showAddDialog -> WatchlistModalState.WatchlistEditor(null)
        editingEntry != null -> WatchlistModalState.WatchlistEditor(editingEntry)
        else -> null
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp, vertical = 8.dp)
        ) {
        // ----------------------------------------------------
        // STUDIO HEADER BLOCK
        // ----------------------------------------------------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Text(
                    text = "Watchlist",
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ClotubeStudioTokens.RecessedChrome
                ) {
                    Row(
                        modifier = Modifier.padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        WatchlistViewTab.entries.forEach { tab ->
                            val isTabSelected = activeTab == tab
                            val tabInteraction = remember { MutableInteractionSource() }
                            val isTabHovered by tabInteraction.collectIsHoveredAsState()
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .hoverable(tabInteraction)
                                    .clickable(
                                        interactionSource = tabInteraction,
                                        indication = null
                                    ) { activeTab = tab }
                                    .pointerHoverIcon(PointerIcon.Hand),
                                shape = RoundedCornerShape(7.dp),
                                color = if (isTabSelected) ClotubeStudioTokens.StudioWhite else Color.Transparent
                            ) {
                                Text(
                                    text = tab.label,
                                    color = when {
                                        isTabSelected -> ClotubeStudioTokens.StudioWhiteInk
                                        isTabHovered -> ClotubeStudioTokens.TextPrimary
                                        else -> ClotubeStudioTokens.TextSecondary
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = if (isTabSelected) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            AnimatedContent(
                targetState = activeTab,
                modifier = Modifier.height(48.dp),
                contentAlignment = Alignment.CenterEnd,
                transitionSpec = {
                    val movingToSequences = targetState == WatchlistViewTab.SEQUENCES
                    val ease = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
                    val offset = 16
                    if (movingToSequences) {
                        (slideInHorizontally(initialOffsetX = { offset }, animationSpec = tween(220, easing = ease)) +
                            fadeIn(animationSpec = tween(220))).togetherWith(
                            slideOutHorizontally(targetOffsetX = { -offset }, animationSpec = tween(180, easing = FastOutLinearInEasing)) +
                                fadeOut(animationSpec = tween(160))
                        )
                    } else {
                        (slideInHorizontally(initialOffsetX = { -offset }, animationSpec = tween(220, easing = ease)) +
                            fadeIn(animationSpec = tween(220))).togetherWith(
                            slideOutHorizontally(targetOffsetX = { offset }, animationSpec = tween(180, easing = FastOutLinearInEasing)) +
                                fadeOut(animationSpec = tween(160))
                        )
                    }
                },
                label = "WatchlistHeaderActionsTransition"
            ) { currentTab ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (currentTab == WatchlistViewTab.MY_LIST) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "${allEntries.size}",
                            color = ClotubeStudioTokens.TextPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )
                        Text(
                            text = if (allEntries.size == 1) "title tracked" else "titles tracked",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 11.sp
                        )
                    }

                    AnimatedVisibility(
                        visible = refreshFeedback != null,
                        enter = fadeIn(animationSpec = tween(200)),
                        exit = fadeOut(animationSpec = tween(300))
                    ) {
                        val feedback = refreshFeedback
                        if (feedback != null) {
                            val (message, isError) = feedback
                            val accent = if (isError) Color(0xFFEF4444) else Color(0xFF10B981)
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = accent.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                                        contentDescription = message,
                                        tint = accent,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = message,
                                        color = accent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    val refreshInteractionSource = remember { MutableInteractionSource() }
                    val isRefreshHovered by refreshInteractionSource.collectIsHoveredAsState()
                    val iconRotation = rememberFocusGatedRotation(
                        active = isRefreshingWatchlist,
                        periodMs = 850
                    )

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isRefreshHovered && !isRefreshingWatchlist) ClotubeStudioTokens.ElevatedHover else ClotubeStudioTokens.ElevatedSurface,
                        modifier = Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .hoverable(refreshInteractionSource)
                            .clickable(
                                enabled = !isRefreshingWatchlist,
                                interactionSource = refreshInteractionSource,
                                indication = null
                            ) {
                                if (isRefreshingWatchlist) return@clickable
                                coroutineScope.launch {
                                    if (!isOnline) {
                                        refreshFeedback = "Offline" to true
                                        return@launch
                                    }
                                    isRefreshingWatchlist = true
                                    refreshFeedback = null
                                    val success = try {
                                        DesktopWatchlistSync.refreshWatchlistFromDrive(userEmail, accessToken)
                                    } catch (_: Exception) {
                                        false
                                    }
                                    isRefreshingWatchlist = false
                                    refreshFeedback = if (success) "Synced" to false else "Sync failed" to true
                                }
                            }
                            .pointerHoverIcon(if (isRefreshingWatchlist) PointerIcon.Default else PointerIcon.Hand)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh watchlist",
                                tint = if (isRefreshingWatchlist || isRefreshHovered) ClotubeStudioTokens.CinemaCobalt else Color(0xFFCBD5E1),
                                modifier = Modifier
                                    .size(16.dp)
                                    .graphicsLayer { rotationZ = iconRotation }
                            )
                            Text(
                                text = if (isRefreshingWatchlist) "Syncing..." else "Refresh",
                                color = if (isRefreshingWatchlist) ClotubeStudioTokens.SoftIce else Color(0xFFE2E8F0),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }

                    Button(
                        onClick = { showAddDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ClotubeStudioTokens.StudioWhite,
                            contentColor = ClotubeStudioTokens.StudioWhiteInk
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier
                            .height(40.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Add title",
                            tint = ClotubeStudioTokens.StudioWhiteInk,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Add Title",
                            color = ClotubeStudioTokens.StudioWhiteInk,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else if (sequences.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SequenceHeaderActionButton(
                            label = "+ Studio Preset",
                            icon = null,
                            isPrimary = false,
                            onClick = { showPresetDialog = true }
                        )
                        SequenceHeaderActionButton(
                            label = "+ Custom Sequence",
                            icon = null,
                            isPrimary = true,
                            onClick = { showCustomSequenceDialog = true }
                        )
                    }
                }
            }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        AnimatedContent(
            targetState = activeTab == WatchlistViewTab.SEQUENCES,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            transitionSpec = {
                val movingToSequences = targetState
                val enterEase = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
                val slideOffset = 64

                if (movingToSequences) {
                    (slideInHorizontally(
                        initialOffsetX = { slideOffset },
                        animationSpec = tween(durationMillis = 300, easing = enterEase)
                    ) + fadeIn(
                        animationSpec = tween(durationMillis = 280)
                    ) + scaleIn(
                        initialScale = 0.985f,
                        animationSpec = tween(durationMillis = 300, easing = enterEase)
                    )).togetherWith(
                        slideOutHorizontally(
                            targetOffsetX = { -slideOffset },
                            animationSpec = tween(durationMillis = 220, easing = FastOutLinearInEasing)
                        ) + fadeOut(
                            animationSpec = tween(durationMillis = 180)
                        ) + scaleOut(
                            targetScale = 0.985f,
                            animationSpec = tween(durationMillis = 220)
                        )
                    )
                } else {
                    (slideInHorizontally(
                        initialOffsetX = { -slideOffset },
                        animationSpec = tween(durationMillis = 300, easing = enterEase)
                    ) + fadeIn(
                        animationSpec = tween(durationMillis = 280)
                    ) + scaleIn(
                        initialScale = 0.985f,
                        animationSpec = tween(durationMillis = 300, easing = enterEase)
                    )).togetherWith(
                        slideOutHorizontally(
                            targetOffsetX = { slideOffset },
                            animationSpec = tween(durationMillis = 220, easing = FastOutLinearInEasing)
                        ) + fadeOut(
                            animationSpec = tween(durationMillis = 180)
                        ) + scaleOut(
                            targetScale = 0.985f,
                            animationSpec = tween(durationMillis = 220)
                        )
                    )
                }
            },
            label = "WatchlistSubPageSlideTransition"
        ) { showSequences ->
            if (showSequences) {
                SequencesViewContent(
                    userEmail = userEmail,
                    accessToken = accessToken,
                    movies = movies,
                    series = series,
                    selectedSequenceId = selectedSequenceId,
                    sequenceCascadeKey = sequenceCascadeKey,
                    overviewCascadeKey = overviewCascadeKey,
                    onSelectSequence = { id ->
                        if (id != null && id != selectedSequenceId) {
                            selectedSequenceId = id
                            sequenceCascadeKey++
                        } else if (id != null) {
                            selectedSequenceId = id
                        }
                    },
                    onOpenPresetDialog = { showPresetDialog = true },
                    onOpenCustomDialog = { showCustomSequenceDialog = true },
                    onMovieClick = onMovieClick,
                    onSeriesClick = onSeriesClick,
                    onOpenTitleDetail = onOpenTitleDetail,
                    coroutineScope = coroutineScope
                )
            } else {
                Column(modifier = Modifier.fillMaxSize()) {

        // ----------------------------------------------------
        // STUDIO CAPSULE FILTER CHIPS + PILL SEARCH INPUT
        // ----------------------------------------------------
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WatchlistFilter.entries.forEach { filter ->
                    val isSelected = selectedFilter == filter
                    val count = filterCounts[filter] ?: 0
                    val chipInteraction = remember { MutableInteractionSource() }
                    val isChipHovered by chipInteraction.collectIsHoveredAsState()

                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(
                                interactionSource = chipInteraction,
                                indication = null
                            ) { selectedFilter = filter }
                            .pointerHoverIcon(PointerIcon.Hand),
                        shape = RoundedCornerShape(20.dp),
                        color = when {
                            isSelected -> ClotubeStudioTokens.StudioWhite
                            isChipHovered -> ClotubeStudioTokens.ElevatedHover
                            else -> ClotubeStudioTokens.ElevatedSurface
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = filter.label,
                                color = if (isSelected) ClotubeStudioTokens.StudioWhiteInk else ClotubeStudioTokens.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) Color(0x26000000) else ClotubeStudioTokens.ElevatedHover)
                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = "$count",
                                    color = if (isSelected) ClotubeStudioTokens.StudioWhiteInk else ClotubeStudioTokens.TextMuted,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = ClotubeStudioTokens.TabularNumericStyle
                                )
                            }
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .width(250.dp)
                    .height(38.dp),
                shape = RoundedCornerShape(20.dp),
                color = ClotubeStudioTokens.ElevatedSurface,
                border = if (isSearchFocused) {
                    BorderStroke(1.dp, ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.45f))
                } else {
                    null
                }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "Filter watchlist",
                        tint = if (isSearchFocused) ClotubeStudioTokens.CinemaCobalt else ClotubeStudioTokens.TextMuted,
                        modifier = Modifier.size(15.dp)
                    )

                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (filterQuery.isEmpty()) {
                            Text(
                                text = "Filter watchlist...",
                                color = ClotubeStudioTokens.TextMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        BasicTextField(
                            value = filterQuery,
                            onValueChange = { filterQuery = it },
                            singleLine = true,
                            cursorBrush = SolidColor(ClotubeStudioTokens.CinemaCobalt),
                            textStyle = TextStyle(
                                color = Color.White,
                                fontSize = 12.sp
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { isSearchFocused = it.isFocused }
                        )
                    }

                    if (filterQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF1A2230))
                                .clickable { filterQuery = "" }
                                .pointerHoverIcon(PointerIcon.Hand),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear filter",
                                tint = Color(0xFFCBD5E1),
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // ----------------------------------------------------
        // CATEGORIZED 3-SECTION WATCHLIST (WATCHED / WATCH LATER / RE-WATCH)
        // ----------------------------------------------------
        val showAllThreeSections = selectedFilter == WatchlistFilter.ALL && filterQuery.isBlank()

        if (!showAllThreeSections && filteredEntries.isEmpty()) {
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
                        imageVector = Icons.Rounded.BookmarkBorder,
                        contentDescription = null,
                        tint = Color(0xFF475569),
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = "No titles in this view",
                        color = Color(0xFFCBD5E1),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Click \"Add Title\" to track any movie or series—even if it isn't on Google Drive.",
                        color = Color(0xFF64748B),
                        fontSize = 12.sp
                    )
                }
            }
        } else {
            LazyColumn(
                state = myListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 44.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 1. WATCHED CATEGORY
                if (showAllThreeSections || watchedEntries.isNotEmpty()) {
                    watchlistCategorySection(
                        sectionKey = "watched",
                        title = "Watched",
                        subtitle = "Completed movies and series",
                        icon = Icons.Rounded.CheckCircle,
                        accentColor = Color(0xFF10B981),
                        emptyPlaceholder = "No watched movies or series yet.",
                        entries = watchedEntries,
                        isExpanded = watchedExpanded,
                        onToggleExpand = { watchedExpanded = !watchedExpanded },
                        userEmail = userEmail,
                        accessToken = accessToken,
                        movies = movies,
                        series = series,
                        coroutineScope = coroutineScope,
                        isScrollingState = isScrollingState,
                        highlightedEntryId = highlightedEntryId,
                        onMovieClick = onMovieClick,
                        onSeriesClick = onSeriesClick,
                        onOpenTitleDetail = onOpenTitleDetail,
                        onEditEntry = { editingEntry = it }
                    )
                }

                // 2. WATCH LATER CATEGORY
                if (showAllThreeSections || watchLaterEntries.isNotEmpty()) {
                    watchlistCategorySection(
                        sectionKey = "watch_later",
                        title = "Watch Later",
                        subtitle = "Queued up for your next session",
                        icon = Icons.Rounded.Bookmark,
                        accentColor = Color(0xFF60A5FA),
                        emptyPlaceholder = "No titles saved to Watch Later yet.",
                        entries = watchLaterEntries,
                        isExpanded = watchLaterExpanded,
                        onToggleExpand = { watchLaterExpanded = !watchLaterExpanded },
                        userEmail = userEmail,
                        accessToken = accessToken,
                        movies = movies,
                        series = series,
                        coroutineScope = coroutineScope,
                        isScrollingState = isScrollingState,
                        highlightedEntryId = highlightedEntryId,
                        onMovieClick = onMovieClick,
                        onSeriesClick = onSeriesClick,
                        onOpenTitleDetail = onOpenTitleDetail,
                        onEditEntry = { editingEntry = it }
                    )
                }

                // 3. RE-WATCH CATEGORY
                if (showAllThreeSections || rewatchEntries.isNotEmpty()) {
                    watchlistCategorySection(
                        sectionKey = "rewatch",
                        title = "Re-watch",
                        subtitle = "Favorites lined up for another watch",
                        icon = Icons.Rounded.Replay,
                        accentColor = Color(0xFF3877EE),
                        emptyPlaceholder = "No titles marked for Re-watch yet.",
                        entries = rewatchEntries,
                        isExpanded = rewatchExpanded,
                        onToggleExpand = { rewatchExpanded = !rewatchExpanded },
                        userEmail = userEmail,
                        accessToken = accessToken,
                        movies = movies,
                        series = series,
                        coroutineScope = coroutineScope,
                        isScrollingState = isScrollingState,
                        highlightedEntryId = highlightedEntryId,
                        onMovieClick = onMovieClick,
                        onSeriesClick = onSeriesClick,
                        onOpenTitleDetail = onOpenTitleDetail,
                        onEditEntry = { editingEntry = it }
                    )
                }
            }
        }
                }
            }
        }
        }

        StudioAnimatedModalOverlay(
            currentModal = activeModal,
            onDismiss = {
                showPresetDialog = false
                showCustomSequenceDialog = false
                showAddDialog = false
                editingEntry = null
            }
        ) { modal ->
            when (modal) {
                WatchlistModalState.StudioPresetPicker -> {
                    StudioPresetPickerDialog(
                        onDismiss = { showPresetDialog = false },
                        onSelectPreset = { presetKey ->
                            showPresetDialog = false
                            coroutineScope.launch {
                                val created = withContext(Dispatchers.IO) {
                                    DesktopSequenceManager.createFromPreset(
                                        email = userEmail,
                                        presetKey = presetKey,
                                        driveMovies = movies,
                                        driveSeries = series
                                    )
                                }
                                if (created != null) {
                                    selectedSequenceId = created.id
                                    activeTab = WatchlistViewTab.SEQUENCES
                                    overviewCascadeKey++
                                    sequenceCascadeKey++
                                    DesktopSequenceSync.pushLocalSequences(userEmail, accessToken)
                                }
                            }
                        }
                    )
                }

                WatchlistModalState.CustomSequenceBuilder -> {
                    CustomSequenceBuilderDialog(
                        driveMovies = movies,
                        onDismiss = { showCustomSequenceDialog = false },
                        onSave = { name, studioLabel, rawItems, autoSort ->
                            showCustomSequenceDialog = false
                            coroutineScope.launch {
                                val created = withContext(Dispatchers.IO) {
                                    DesktopSequenceManager.createCustomSequence(
                                        email = userEmail,
                                        name = name,
                                        studioLabel = studioLabel,
                                        rawItems = rawItems,
                                        autoSortByReleaseOrder = autoSort,
                                        driveMovies = movies,
                                        driveSeries = series
                                    )
                                }
                                if (created != null) {
                                    selectedSequenceId = created.id
                                    activeTab = WatchlistViewTab.SEQUENCES
                                    overviewCascadeKey++
                                    sequenceCascadeKey++
                                    DesktopSequenceSync.pushLocalSequences(userEmail, accessToken)
                                }
                            }
                        }
                    )
                }

                is WatchlistModalState.WatchlistEditor -> {
                    val target = modal.initialEntry
                    WatchlistEditorDialog(
                        initialEntry = target,
                        onDismiss = {
                            showAddDialog = false
                            editingEntry = null
                        },
                        onSave = { title, type, status ->
                            showAddDialog = false
                            editingEntry = null
                            coroutineScope.launch {
                                if (target == null) {
                                    DesktopWatchlistManager.upsertEntry(
                                        email = userEmail,
                                        title = title,
                                        mediaType = type,
                                        status = status,
                                        driveId = null
                                    )
                                } else {
                                    DesktopWatchlistManager.updateEntryById(
                                        email = userEmail,
                                        entryId = target.id,
                                        newTitle = title,
                                        newMediaType = type,
                                        newStatus = status
                                    )
                                }
                                DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
                                DesktopWatchlistManager.resolveMissingOffDrivePosters(
                                    email = userEmail,
                                    accessToken = accessToken,
                                    driveMovies = movies,
                                    driveSeries = series
                                )
                            }
                        }
                    )
                }
            }
        }
    }
}

private fun LazyListScope.watchlistCategorySection(
    sectionKey: String,
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    emptyPlaceholder: String,
    entries: List<WatchlistEntry>,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    userEmail: String,
    accessToken: String,
    movies: List<DesktopMediaItem>,
    series: List<DesktopMediaItem>,
    coroutineScope: CoroutineScope,
    isScrollingState: State<Boolean>,
    highlightedEntryId: String? = null,
    onMovieClick: (DesktopMediaItem) -> Unit,
    onSeriesClick: (DesktopMediaItem) -> Unit,
    onOpenTitleDetail: (GlobalSearchResult) -> Unit,
    onEditEntry: (WatchlistEntry) -> Unit
) {
    item(key = "header_$sectionKey") {
        WatchlistCategoryHeader(
            title = title,
            subtitle = subtitle,
            icon = icon,
            accentColor = accentColor,
            count = entries.size,
            isExpanded = isExpanded,
            onToggleExpand = onToggleExpand,
            modifier = Modifier.padding(top = if (sectionKey == "watched") 2.dp else 14.dp, bottom = 2.dp)
        )
    }

    if (isExpanded) {
        if (entries.isEmpty()) {
            item(key = "empty_$sectionKey") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ClotubeStudioTokens.ElevatedSurface)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = emptyPlaceholder,
                        color = ClotubeStudioTokens.TextMuted,
                        fontSize = 12.sp
                    )
                }
            }
        } else {
            items(entries, key = { "${sectionKey}_${it.id}" }) { entry ->
                val matchedDriveMovie = remember(entry, movies) {
                    if (entry.mediaType == WatchlistMediaType.SERIES) null
                    else movies.firstOrNull { media ->
                        if (!entry.driveId.isNullOrBlank() && !DesktopWatchlistManager.isExternalCanonicalId(entry.driveId)) {
                            media.id == entry.driveId
                        } else {
                            val entryNorm = entry.normalizedTitle.ifBlank { DesktopWatchlistManager.normalizeTitle(entry.title) }
                            val titleMatches = entryNorm.isNotBlank() && DesktopWatchlistManager.normalizeTitle(media.title) == entryNorm
                            if (!titleMatches) {
                                false
                            } else {
                                val entryYear = DesktopWatchlistManager.extractYear(entry.year)
                                    ?: DesktopWatchlistManager.extractYear(entry.title)
                                val mediaYear = DesktopWatchlistManager.extractYear(media.releaseYear)
                                    ?: DesktopWatchlistManager.extractYear(media.title)
                                entryYear == null || mediaYear == null || kotlin.math.abs(entryYear - mediaYear) <= 1
                            }
                        }
                    }
                }
                val matchedDriveSeries = remember(entry, series) {
                    if (entry.mediaType == WatchlistMediaType.MOVIE) null
                    else series.firstOrNull { media ->
                        if (!entry.driveId.isNullOrBlank() && !DesktopWatchlistManager.isExternalCanonicalId(entry.driveId)) {
                            media.id == entry.driveId
                        } else {
                            val entryNorm = entry.normalizedTitle.ifBlank { DesktopWatchlistManager.normalizeTitle(entry.title) }
                            val titleMatches = entryNorm.isNotBlank() && DesktopWatchlistManager.normalizeTitle(media.title) == entryNorm
                            if (!titleMatches) {
                                false
                            } else {
                                val entryYear = DesktopWatchlistManager.extractYear(entry.year)
                                    ?: DesktopWatchlistManager.extractYear(entry.title)
                                val mediaYear = DesktopWatchlistManager.extractYear(media.releaseYear)
                                    ?: DesktopWatchlistManager.extractYear(media.title)
                                entryYear == null || mediaYear == null || kotlin.math.abs(entryYear - mediaYear) <= 1
                            }
                        }
                    }
                }
                val matchedMedia = matchedDriveMovie ?: matchedDriveSeries

                WatchlistRowCard(
                    entry = entry,
                    matchedMedia = matchedMedia,
                    userEmail = userEmail,
                    accessToken = accessToken,
                    isScrolling = isScrollingState.value,
                    isHighlighted = entry.id == highlightedEntryId,
                    onOpenMedia = {
                        when {
                            entry.mediaType == WatchlistMediaType.MOVIE ->
                                onOpenTitleDetail(entry.toGlobalSearchResult(matchedDriveMovie))
                            matchedDriveSeries != null -> onSeriesClick(matchedDriveSeries)
                            else -> onOpenTitleDetail(entry.toGlobalSearchResult(null))
                        }
                    },
                    onStatusChange = { newStatus ->
                        coroutineScope.launch {
                            DesktopWatchlistManager.updateEntryById(
                                email = userEmail,
                                entryId = entry.id,
                                newStatus = newStatus
                            )
                            DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
                        }
                    },
                    onEdit = { onEditEntry(entry) },
                    onDelete = {
                        coroutineScope.launch {
                            DesktopWatchlistManager.deleteEntryById(userEmail, entry.id)
                            DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
                            if (entry.mediaType == WatchlistMediaType.MOVIE) {
                                DesktopWatchHistorySync.pushLocalHistory(userEmail, accessToken, force = true)
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun WatchlistCategoryHeader(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    count: Int,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onToggleExpand() }
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(accentColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = accentColor,
                modifier = Modifier.size(15.dp)
            )
        }

        Text(
            text = title,
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(ClotubeStudioTokens.ElevatedSurface)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        ) {
            Text(
                text = "$count",
                color = Color(0xFFCBD5E1),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                style = ClotubeStudioTokens.TabularNumericStyle
            )
        }

        Text(
            text = subtitle,
            color = ClotubeStudioTokens.TextMuted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(ClotubeStudioTokens.HairlineDivider)
        )

        Icon(
            imageVector = if (isExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
            contentDescription = if (isExpanded) "Collapse $title" else "Expand $title",
            tint = Color(0xFF64748B),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun WatchlistRowCard(
    entry: WatchlistEntry,
    matchedMedia: DesktopMediaItem?,
    userEmail: String,
    accessToken: String,
    onOpenMedia: () -> Unit,
    onStatusChange: (WatchlistStatus) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    isScrolling: Boolean = false,
    isHighlighted: Boolean = false
) {
    val rowInteraction = remember { MutableInteractionSource() }
    val isHovered by rowInteraction.collectIsHoveredAsState()
    val isPressed by rowInteraction.collectIsPressedAsState()
    val glassConfig = LocalAmbientGlassConfig.current
    val isAvailableInDrive = matchedMedia != null

    val rowScale by animateFloatAsState(
        targetValue = if (isPressed) 0.992f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "watchlist_row_scale"
    )
    val rowFill by animateColorAsState(
        targetValue = when {
            isHighlighted -> Color(0x285B9BF8)
            isHovered -> Color(0x16FFFFFF)
            else -> Color(0x0BFFFFFF)
        },
        animationSpec = tween(durationMillis = 160, easing = FluidMotionKit.CinemaDecel),
        label = "watchlist_row_fill"
    )
    val rowTopRim by animateColorAsState(
        targetValue = when {
            isHighlighted -> ClotubeStudioTokens.SoftIce.copy(alpha = 0.72f)
            isHovered -> Color.White.copy(alpha = 0.30f * glassConfig.rimIntensity)
            else -> Color.White.copy(alpha = 0.16f * glassConfig.rimIntensity)
        },
        animationSpec = tween(durationMillis = 160, easing = FluidMotionKit.CinemaDecel),
        label = "watchlist_row_top_rim"
    )
    val rowBottomRim by animateColorAsState(
        targetValue = when {
            isHighlighted -> ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.85f)
            isHovered -> glassConfig.tintColor.copy(alpha = 0.28f * glassConfig.rimIntensity)
            else -> ClotubeStudioTokens.SoftIce.copy(alpha = 0.08f * glassConfig.rimIntensity)
        },
        animationSpec = tween(durationMillis = 160, easing = FluidMotionKit.CinemaDecel),
        label = "watchlist_row_bottom_rim"
    )
    val rowBorderBrush = remember(rowTopRim, rowBottomRim) {
        Brush.linearGradient(
            colors = listOf(rowTopRim, Color(0x0AFFFFFF), rowBottomRim)
        )
    }

    val primaryPosterUrl = remember(matchedMedia?.thumbnailUrl, entry.posterUrl) {
        matchedMedia?.thumbnailUrl?.takeIf { it.isNotBlank() }
            ?: entry.posterUrl?.takeIf { it.isNotBlank() }
    }
    val fallbackPosterUrl = remember(matchedMedia?.fallbackThumbnailUrl, entry.posterUrl) {
        matchedMedia?.fallbackThumbnailUrl?.takeIf { it.isNotBlank() }
            ?: entry.posterUrl?.takeIf { it.isNotBlank() }
    }

    val canonicalKey = remember(matchedMedia?.id, entry.driveId, entry.id, entry.mediaType) {
        val driveKeyId = matchedMedia?.id?.takeIf { it.isNotBlank() } ?: entry.driveId?.takeIf { it.isNotBlank() }
        if (driveKeyId != null) {
            if (entry.mediaType == WatchlistMediaType.SERIES) {
                DesktopCanonicalImageCache.seriesPosterKey(driveKeyId)
            } else {
                DesktopCanonicalImageCache.moviePosterKey(driveKeyId)
            }
        } else {
            "watchlist_poster_${entry.id}"
        }
    }
    val thumbBitmap = rememberCanonicalArtwork(
        canonicalKey = canonicalKey,
        candidateUrl = primaryPosterUrl.orEmpty(),
        accessToken = accessToken,
        fallbackUrl = fallbackPosterUrl,
        deferLoad = isScrolling
    )

    val rowShape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(78.dp)
            .graphicsLayer {
                scaleX = rowScale
                scaleY = rowScale
            }
            .clip(rowShape)
            .background(rowFill)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (isHovered || isHighlighted) 0.06f else 0.03f),
                        Color.Transparent,
                        glassConfig.tintColor.copy(alpha = if (isHighlighted) 0.12f else 0.035f)
                    )
                )
            )
            .border(
                width = if (isHighlighted) 1.5.dp else 1.dp,
                brush = rowBorderBrush,
                shape = rowShape
            )
            .hoverable(rowInteraction)
            .clickable(
                interactionSource = rowInteraction,
                indication = null
            ) { onOpenMedia() }
            .pointerHoverIcon(PointerIcon.Hand)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(42.dp)
                    .height(56.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x5506090F))
                    .border(
                        1.dp,
                        Brush.linearGradient(listOf(Color(0x36FFFFFF), Color(0x0EFFFFFF))),
                        RoundedCornerShape(8.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (thumbBitmap != null) {
                    Image(
                        bitmap = thumbBitmap,
                        contentDescription = entry.title,
                        contentScale = ContentScale.Crop,
                        filterQuality = if (isScrolling) {
                            androidx.compose.ui.graphics.FilterQuality.Low
                        } else {
                            androidx.compose.ui.graphics.FilterQuality.Medium
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = if (entry.mediaType == WatchlistMediaType.SERIES) Icons.Rounded.Tv else Icons.Rounded.Movie,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.CinemaCobalt,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = entry.mediaType.label,
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text("•", color = Color(0xFF475569), fontSize = 11.sp)
                    Text(
                        text = if (isAvailableInDrive) "In Google Drive" else "Custom Entry (Off-Drive)",
                        color = if (isAvailableInDrive) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x5206090F))
                    .border(1.dp, Color(0x1EFFFFFF), RoundedCornerShape(999.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                WatchlistStatus.selectableStatuses.forEach { statusOption ->
                    val active = entry.status == statusOption
                    val segInteraction = remember { MutableInteractionSource() }
                    val segHovered by segInteraction.collectIsHoveredAsState()
                    val segPressed by segInteraction.collectIsPressedAsState()
                    val segScale by animateFloatAsState(
                        targetValue = if (segPressed) 0.93f else 1f,
                        animationSpec = FluidMotionKit.TactilePress,
                        label = "watchlist_seg_scale"
                    )
                    val segmentLabel = if (statusOption == WatchlistStatus.REWATCH) "Re-watch" else statusOption.label
                    val segmentFill by animateColorAsState(
                        targetValue = when {
                            active && statusOption == WatchlistStatus.WATCHED -> Color(0x2B10B981)
                            active && statusOption == WatchlistStatus.WATCH_LATER -> Color(0x305B9BF8)
                            active && statusOption == WatchlistStatus.REWATCH -> Color(0x363B82F6)
                            segHovered -> Color(0x14FFFFFF)
                            else -> Color.Transparent
                        },
                        animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
                        label = "watchlist_seg_fill"
                    )
                    val segmentBorder by animateColorAsState(
                        targetValue = when {
                            active && statusOption == WatchlistStatus.WATCHED -> Color(0x6110B981)
                            active && statusOption == WatchlistStatus.WATCH_LATER -> Color(0x6B93C5FD)
                            active && statusOption == WatchlistStatus.REWATCH -> Color(0x7A60A5FA)
                            segHovered -> Color(0x22FFFFFF)
                            else -> Color.Transparent
                        },
                        animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
                        label = "watchlist_seg_border"
                    )
                    val textColor by animateColorAsState(
                        targetValue = when {
                            !active && segHovered -> Color(0xFFE2E8F0)
                            !active -> ClotubeStudioTokens.TextMuted
                            statusOption == WatchlistStatus.WATCHED -> Color(0xFF6EE7B7)
                            statusOption == WatchlistStatus.WATCH_LATER -> ClotubeStudioTokens.SoftIce
                            statusOption == WatchlistStatus.REWATCH -> Color(0xFF93C5FD)
                            else -> Color(0xFFCBD5E1)
                        },
                        animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
                        label = "watchlist_seg_text"
                    )

                    Box(
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = segScale
                                scaleY = segScale
                            }
                            .clip(RoundedCornerShape(999.dp))
                            .background(segmentFill)
                            .border(1.dp, segmentBorder, RoundedCornerShape(999.dp))
                            .hoverable(segInteraction)
                            .clickable(
                                interactionSource = segInteraction,
                                indication = null
                            ) { onStatusChange(statusOption) }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = segmentLabel,
                            color = textColor,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            val editInteraction = remember { MutableInteractionSource() }
            val isEditHovered by editInteraction.collectIsHoveredAsState()
            val isEditPressed by editInteraction.collectIsPressedAsState()
            val editScale by animateFloatAsState(
                targetValue = if (isEditPressed) 0.90f else 1f,
                animationSpec = FluidMotionKit.TactilePress,
                label = "watchlist_edit_scale"
            )
            val editBg by animateColorAsState(
                targetValue = if (isEditHovered) Color(0x20FFFFFF) else Color(0x0AFFFFFF),
                animationSpec = tween(durationMillis = 140, easing = FluidMotionKit.CinemaDecel),
                label = "watchlist_edit_bg"
            )
            val editBorder by animateColorAsState(
                targetValue = if (isEditHovered) Color(0x36FFFFFF) else Color(0x16FFFFFF),
                animationSpec = tween(durationMillis = 140, easing = FluidMotionKit.CinemaDecel),
                label = "watchlist_edit_border"
            )
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .graphicsLayer {
                        scaleX = editScale
                        scaleY = editScale
                    }
                    .clip(CircleShape)
                    .background(editBg)
                    .border(1.dp, editBorder, CircleShape)
                    .clickable(interactionSource = editInteraction, indication = null, onClick = onEdit)
                    .pointerHoverIcon(PointerIcon.Hand),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = "Edit item",
                    tint = if (isEditHovered) Color.White else ClotubeStudioTokens.TextSecondary,
                    modifier = Modifier.size(14.5.dp)
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            val removeInteraction = remember { MutableInteractionSource() }
            val isRemoveHovered by removeInteraction.collectIsHoveredAsState()
            val isRemovePressed by removeInteraction.collectIsPressedAsState()
            val removeScale by animateFloatAsState(
                targetValue = if (isRemovePressed) 0.90f else 1f,
                animationSpec = FluidMotionKit.TactilePress,
                label = "watchlist_remove_scale"
            )
            val removeBg by animateColorAsState(
                targetValue = if (isRemoveHovered) Color(0x24E11D48) else Color(0x0AFFFFFF),
                animationSpec = tween(durationMillis = 140, easing = FluidMotionKit.CinemaDecel),
                label = "watchlist_remove_bg"
            )
            val removeBorder by animateColorAsState(
                targetValue = if (isRemoveHovered) Color(0x4DFB7185) else Color(0x16FFFFFF),
                animationSpec = tween(durationMillis = 140, easing = FluidMotionKit.CinemaDecel),
                label = "watchlist_remove_border"
            )
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .graphicsLayer {
                        scaleX = removeScale
                        scaleY = removeScale
                    }
                    .clip(CircleShape)
                    .background(removeBg)
                    .border(1.dp, removeBorder, CircleShape)
                    .clickable(interactionSource = removeInteraction, indication = null, onClick = onDelete)
                    .pointerHoverIcon(PointerIcon.Hand),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete from watchlist",
                    tint = if (isRemoveHovered) Color(0xFFFB7185) else ClotubeStudioTokens.TextSecondary,
                    modifier = Modifier.size(15.5.dp)
                )
            }
        }
    }
}

@Composable
private fun WatchlistEditorDialog(
    initialEntry: WatchlistEntry?,
    onDismiss: () -> Unit,
    onSave: (String, WatchlistMediaType, WatchlistStatus) -> Unit
) {
    var title by remember { mutableStateOf(initialEntry?.title ?: "") }
    var mediaType by remember { mutableStateOf(initialEntry?.mediaType ?: WatchlistMediaType.MOVIE) }
    var status by remember { mutableStateOf(initialEntry?.status ?: WatchlistStatus.WATCHED) }
    var isInputFocused by remember { mutableStateOf(false) }

    val dialogBorder = remember {
        Brush.verticalGradient(
            colors = listOf(Color(0xFF283347), Color(0xFF141923))
        )
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0E131C),
        border = BorderStroke(1.dp, dialogBorder),
        shadowElevation = 24.dp,
        modifier = Modifier.width(430.dp)
    ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (initialEntry == null) "CUSTOM WATCHLIST ENTRY" else "EDIT WATCHLIST ENTRY",
                        color = Color(0xFF94A3B8),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp
                    )
                    Text(
                        text = if (initialEntry == null) "Add to Watchlist" else "Edit Watchlist Item",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "TITLE",
                        color = Color(0xFF64748B),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp
                    )
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp),
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF090C12),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isInputFocused) Color(0xFF60A5FA) else Color(0xFF1E2838)
                        )
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (title.isEmpty()) {
                                Text(
                                    text = "Enter movie or series name...",
                                    color = Color(0xFF475569),
                                    fontSize = 13.sp
                                )
                            }
                            BasicTextField(
                                value = title,
                                onValueChange = { title = it },
                                singleLine = true,
                                cursorBrush = SolidColor(Color(0xFF60A5FA)),
                                textStyle = TextStyle(
                                    color = Color.White,
                                    fontSize = 13.sp
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { isInputFocused = it.isFocused }
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "TYPE",
                        color = Color(0xFF64748B),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF090C12))
                            .border(1.dp, Color(0xFF1A2230), RoundedCornerShape(8.dp))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        WatchlistMediaType.entries.forEach { type ->
                            val selected = mediaType == type
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (selected) Color(0xFF1A2333) else Color.Transparent)
                                    .border(
                                        1.dp,
                                        if (selected) Color(0xFF2E3B52) else Color.Transparent,
                                        RoundedCornerShape(6.dp)
                                    )
                                    .clickable { mediaType = type }
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = type.label,
                                    color = if (selected) Color.White else Color(0xFF94A3B8),
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "STATUS",
                        color = Color(0xFF64748B),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF090C12))
                            .border(1.dp, Color(0xFF1A2230), RoundedCornerShape(8.dp))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        WatchlistStatus.selectableStatuses.forEach { st ->
                            val selected = status == st
                            val label = if (st == WatchlistStatus.REWATCH) "Re-watch" else st.label
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (selected) Color(0xFF1A2333) else Color.Transparent)
                                    .border(
                                        1.dp,
                                        if (selected) Color(0xFF2E3B52) else Color.Transparent,
                                        RoundedCornerShape(6.dp)
                                    )
                                    .clickable { status = st }
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) Color.White else Color(0xFF94A3B8),
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onDismiss() }
                            .pointerHoverIcon(PointerIcon.Hand),
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF141A26),
                        border = BorderStroke(1.dp, Color(0xFF222B3D))
                    ) {
                        Text(
                            text = "Cancel",
                            color = Color(0xFFCBD5E1),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    val canSave = title.isNotBlank()
                    Button(
                        onClick = { if (canSave) onSave(title.trim(), mediaType, status) },
                        enabled = canSave,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color(0xFF090A0F),
                            disabledContainerColor = Color(0xFF1E2433),
                            disabledContentColor = Color(0xFF64748B)
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 9.dp),
                        modifier = Modifier.pointerHoverIcon(if (canSave) PointerIcon.Hand else PointerIcon.Default)
                    ) {
                        Text(
                            text = "Save",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
}

@OptIn(ExperimentalAnimationApi::class)
@Composable
private fun <T> StudioAnimatedModalOverlay(
    currentModal: T?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit
) {
    var retainedModal by remember { mutableStateOf<T?>(null) }
    LaunchedEffect(currentModal) {
        if (currentModal != null) {
            retainedModal = currentModal
        }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(currentModal) {
        if (currentModal != null) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    AnimatedVisibility(
        visible = currentModal != null,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(170, easing = FastOutLinearInEasing)),
        modifier = modifier
            .fillMaxSize()
            .zIndex(50f)
    ) {
        val perspectiveRotX by transition.animateFloat(
            transitionSpec = {
                when {
                    targetState == EnterExitState.Visible -> spring(dampingRatio = 0.80f, stiffness = 420f)
                    else -> tween(durationMillis = 150, easing = FastOutLinearInEasing)
                }
            },
            label = "modalPerspectiveRotX"
        ) { state ->
            when (state) {
                EnterExitState.PreEnter -> 5f
                EnterExitState.Visible -> 0f
                EnterExitState.PostExit -> 3f
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Escape) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xB804060A))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )

            val modalToRender = currentModal ?: retainedModal
            if (modalToRender != null) {
                Box(
                    modifier = Modifier
                        .animateEnterExit(
                            enter = scaleIn(
                                initialScale = 0.88f,
                                animationSpec = spring(dampingRatio = 0.80f, stiffness = 420f)
                            ) + slideInVertically(
                                initialOffsetY = { 22 },
                                animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f)
                            ) + fadeIn(tween(190, easing = FluidMotionKit.CinemaDecel)),
                            exit = scaleOut(
                                targetScale = 0.92f,
                                animationSpec = tween(150, easing = FastOutLinearInEasing)
                            ) + slideOutVertically(
                                targetOffsetY = { 14 },
                                animationSpec = tween(150, easing = FastOutLinearInEasing)
                            ) + fadeOut(tween(140))
                        )
                        .graphicsLayer {
                            rotationX = perspectiveRotX
                            cameraDistance = 14f * density
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                ) {
                    DetentSheetContainer(onDismiss = onDismiss) {
                        content(modalToRender)
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkedSequenceRowSlideIn(
    itemKey: String,
    cascadeGeneration: Int,
    staggerIndex: Int,
    revealedKeys: MutableSet<String>,
    didScroll: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val shouldAnimate = remember(itemKey, cascadeGeneration) {
        val eligible = cascadeGeneration > 0 && !didScroll && revealedKeys.add(itemKey)
        if (!eligible) {
            revealedKeys.add(itemKey)
        }
        eligible
    }

    val slideProgress = remember(itemKey, cascadeGeneration) {
        Animatable(if (shouldAnimate) 0f else 1f)
    }

    if (shouldAnimate) {
        LaunchedEffect(itemKey, cascadeGeneration) {
            val staggerDelayMs = (staggerIndex * 34L).coerceAtMost(480L)
            if (staggerDelayMs > 0L) {
                delay(staggerDelayMs)
            }
            slideProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.82f,
                    stiffness = 340f
                )
            )
        }
    }

    Box(
        modifier = modifier.graphicsLayer {
            val p = slideProgress.value
            if (p < 1f) {
                translationX = -56.dp.toPx() * (1f - p)
                alpha = (p * 1.35f).coerceIn(0f, 1f)
            }
        }
    ) {
        content()
    }
}

@Composable
private fun SequenceHeaderActionButton(
    label: String,
    icon: ImageVector?,
    isPrimary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val containerColor = when {
        isPrimary && isHovered -> Color(0xFFE2E8F0)
        isPrimary -> ClotubeStudioTokens.StudioWhite
        isHovered -> ClotubeStudioTokens.ElevatedHover
        else -> ClotubeStudioTokens.ElevatedSurface
    }
    val contentColor = if (isPrimary) ClotubeStudioTokens.StudioWhiteInk else ClotubeStudioTokens.SoftIce

    Surface(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(8.dp))
            .hoverable(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand),
        shape = RoundedCornerShape(8.dp),
        color = containerColor
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = label,
                color = contentColor,
                fontSize = 12.sp,
                fontWeight = if (isPrimary) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SequencesViewContent(
    userEmail: String,
    accessToken: String,
    movies: List<DesktopMediaItem>,
    series: List<DesktopMediaItem>,
    selectedSequenceId: String?,
    sequenceCascadeKey: Int,
    overviewCascadeKey: Int,
    onSelectSequence: (String?) -> Unit,
    onOpenPresetDialog: () -> Unit,
    onOpenCustomDialog: () -> Unit,
    onMovieClick: (DesktopMediaItem) -> Unit,
    onSeriesClick: (DesktopMediaItem) -> Unit,
    onOpenTitleDetail: (GlobalSearchResult) -> Unit,
    coroutineScope: CoroutineScope
) {
    val sequenceRevision = DesktopSequenceManager.sequenceRevision.intValue
    val watchlistRevision = DesktopWatchlistManager.watchlistRevision.intValue
    val revealedSequenceRowKeys = remember(sequenceCascadeKey) { HashSet<String>() }
    val revealedOverviewCardKeys = remember(overviewCascadeKey) { HashSet<String>() }
    val didScrollDuringWave = remember(sequenceCascadeKey) { mutableStateOf(false) }
    val sequenceListState = rememberLazyListState()

    LaunchedEffect(sequenceCascadeKey, sequenceListState.isScrollInProgress) {
        if (sequenceListState.isScrollInProgress) {
            didScrollDuringWave.value = true
        }
    }

    val summaries = remember(userEmail, sequenceRevision, watchlistRevision, movies, series) {
        DesktopSequenceManager.getVisibleSequences(userEmail).map { seq ->
            DesktopSequenceManager.computeProgress(userEmail, seq, movies, series)
        }
    }

    val activeSummary = remember(summaries, selectedSequenceId) {
        summaries.firstOrNull { it.sequence.id == selectedSequenceId } ?: summaries.firstOrNull()
    }

    LaunchedEffect(summaries, activeSummary?.sequence?.id) {
        if (activeSummary != null && activeSummary.sequence.id != selectedSequenceId) {
            onSelectSequence(activeSummary.sequence.id)
        }
    }

    if (summaries.isEmpty()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp),
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF0B0F17),
            border = BorderStroke(
                width = 1.dp,
                brush = Brush.verticalGradient(listOf(Color(0xFF1E2738), Color(0xFF0E131D)))
            )
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Surface(
                        modifier = Modifier.size(52.dp),
                        shape = CircleShape,
                        color = ClotubeStudioTokens.ElevatedSurface
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.MovieFilter,
                                contentDescription = null,
                                tint = ClotubeStudioTokens.CinemaCobalt,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "No Official Watch Sequences Yet",
                        color = ClotubeStudioTokens.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Start with an official Marvel, Star Wars, or Wizarding World release-order slate, or build your own marathon sequence.",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 12.5.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SequenceHeaderActionButton(
                            label = "+ Studio Preset",
                            icon = null,
                            isPrimary = false,
                            onClick = onOpenPresetDialog
                        )
                        SequenceHeaderActionButton(
                            label = "+ Custom Sequence",
                            icon = null,
                            isPrimary = true,
                            onClick = onOpenCustomDialog
                        )
                    }
                }
            }
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(summaries, key = { _, it -> it.sequence.id }) { cardIdx, summary ->
                val isSelected = activeSummary?.sequence?.id == summary.sequence.id
                val progressFraction = if (summary.totalCount > 0) {
                    summary.watchedCount.toFloat() / summary.totalCount.toFloat()
                } else 0f
                val cardInteraction = remember { MutableInteractionSource() }
                val isCardHovered by cardInteraction.collectIsHoveredAsState()
                val isCardPressed by cardInteraction.collectIsPressedAsState()
                val glassConfig = LocalAmbientGlassConfig.current
                val cardScale by animateFloatAsState(
                    targetValue = if (isCardPressed) 0.982f else 1f,
                    animationSpec = FluidMotionKit.TactilePress,
                    label = "seq_card_scale"
                )
                val cardBg by animateColorAsState(
                    targetValue = when {
                        isSelected -> Color(0x225B9BF8)
                        isCardHovered -> Color(0x18FFFFFF)
                        else -> Color(0x0DFFFFFF)
                    },
                    animationSpec = tween(durationMillis = 170, easing = FluidMotionKit.CinemaDecel),
                    label = "seq_card_bg"
                )
                val cardRimTop by animateColorAsState(
                    targetValue = when {
                        isSelected -> ClotubeStudioTokens.SoftIce.copy(alpha = 0.78f)
                        isCardHovered -> Color.White.copy(alpha = 0.34f * glassConfig.rimIntensity)
                        else -> Color.White.copy(alpha = 0.20f * glassConfig.rimIntensity)
                    },
                    animationSpec = tween(durationMillis = 170, easing = FluidMotionKit.CinemaDecel),
                    label = "seq_card_rim_top"
                )
                val cardRimBottom by animateColorAsState(
                    targetValue = when {
                        isSelected -> ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.85f)
                        isCardHovered -> glassConfig.tintColor.copy(alpha = 0.30f * glassConfig.rimIntensity)
                        else -> ClotubeStudioTokens.SoftIce.copy(alpha = 0.12f * glassConfig.rimIntensity)
                    },
                    animationSpec = tween(durationMillis = 170, easing = FluidMotionKit.CinemaDecel),
                    label = "seq_card_rim_bottom"
                )
                val cardShape = RoundedCornerShape(16.dp)

                LinkedSequenceRowSlideIn(
                    itemKey = "card_${summary.sequence.id}",
                    cascadeGeneration = overviewCascadeKey,
                    staggerIndex = cardIdx,
                    revealedKeys = revealedOverviewCardKeys,
                    didScroll = false,
                    modifier = Modifier.animateItem(
                        fadeInSpec = null,
                        fadeOutSpec = null,
                        placementSpec = spring(dampingRatio = 0.85f, stiffness = 360f)
                    )
                ) {
                Box(
                    modifier = Modifier
                        .width(292.dp)
                        .graphicsLayer {
                            scaleX = cardScale
                            scaleY = cardScale
                        }
                        .clip(cardShape)
                        .background(cardBg)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = if (isSelected) 0.09f else if (isCardHovered) 0.07f else 0.04f),
                                    Color.Transparent,
                                    glassConfig.tintColor.copy(alpha = if (isSelected) 0.12f else 0.04f)
                                )
                            )
                        )
                        .border(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            brush = Brush.linearGradient(listOf(cardRimTop, Color(0x0DFFFFFF), cardRimBottom)),
                            shape = cardShape
                        )
                        .hoverable(cardInteraction)
                        .clickable(
                            interactionSource = cardInteraction,
                            indication = null
                        ) { onSelectSequence(summary.sequence.id) }
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SequencePosterThumbnail(
                                step = summary.upNextStep ?: summary.steps.firstOrNull(),
                                accessToken = accessToken
                            )

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (summary.sequence.studioLabel.isNotBlank()) {
                                        Text(
                                            text = summary.sequence.studioLabel.uppercase(),
                                            color = ClotubeStudioTokens.SoftIce,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 1.4.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                    } else {
                                        Spacer(modifier = Modifier.width(1.dp))
                                    }

                                    Text(
                                        text = "${summary.watchedCount} / ${summary.totalCount} Watched",
                                        color = ClotubeStudioTokens.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }

                                Text(
                                    text = summary.sequence.name,
                                    color = ClotubeStudioTokens.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0x20FFFFFF))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .fillMaxWidth(progressFraction.coerceIn(0f, 1f))
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(
                                                if (summary.watchedCount == summary.totalCount && summary.totalCount > 0) {
                                                    Brush.horizontalGradient(listOf(Color(0xFF10B981), Color(0xFF6EE7B7)))
                                                } else {
                                                    Brush.horizontalGradient(listOf(Color(0xFF3B82F6), ClotubeStudioTokens.SoftIce))
                                                }
                                            )
                                    )
                                }
                            }
                        }

                        val upNext = summary.upNextStep
                        val canPlayUpNext = upNext?.matchedDriveMedia != null
                        val isCompleted = upNext == null && summary.totalCount > 0
                        val ctaText = when {
                            summary.totalCount == 0 -> "Empty Sequence"
                            isCompleted -> "Completed"
                            canPlayUpNext -> "▶ Up Next: #${upNext?.item?.orderIndex} ${upNext?.item?.title}"
                            else -> "▶ Up Next: #${upNext?.item?.orderIndex} · Not in Drive"
                        }
                        val ctaInteraction = remember { MutableInteractionSource() }
                        val isCtaHovered by ctaInteraction.collectIsHoveredAsState()
                        val isCtaPressed by ctaInteraction.collectIsPressedAsState()
                        val ctaScale by animateFloatAsState(
                            targetValue = if (canPlayUpNext && isCtaPressed) 0.96f else 1f,
                            animationSpec = FluidMotionKit.TactilePress,
                            label = "seq_card_cta_scale"
                        )
                        val ctaBg = when {
                            canPlayUpNext && isCtaHovered -> Color(0xFFE2E8F0)
                            canPlayUpNext -> ClotubeStudioTokens.StudioWhite
                            isCompleted -> Color(0x2410B981)
                            else -> Color(0x10FFFFFF)
                        }
                        val ctaBorder = when {
                            canPlayUpNext -> Color.White.copy(alpha = 0.6f)
                            isCompleted -> Color(0x5210B981)
                            else -> Color(0x1AFFFFFF)
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(32.dp)
                                .graphicsLayer {
                                    scaleX = ctaScale
                                    scaleY = ctaScale
                                }
                                .clip(RoundedCornerShape(999.dp))
                                .background(ctaBg)
                                .border(1.dp, ctaBorder, RoundedCornerShape(999.dp))
                                .hoverable(ctaInteraction)
                                .then(
                                    if (canPlayUpNext) {
                                        Modifier.clickable(
                                            interactionSource = ctaInteraction,
                                            indication = null
                                        ) {
                                            val media = upNext?.matchedDriveMedia ?: return@clickable
                                            if (media.isSeries) onSeriesClick(media) else onMovieClick(media)
                                        }.pointerHoverIcon(PointerIcon.Hand)
                                    } else {
                                        Modifier
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = ctaText,
                                color = when {
                                    canPlayUpNext -> ClotubeStudioTokens.StudioWhiteInk
                                    isCompleted -> Color(0xFF6EE7B7)
                                    else -> ClotubeStudioTokens.TextMuted
                                },
                                fontSize = 11.sp,
                                fontWeight = if (canPlayUpNext) FontWeight.Bold else FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = ClotubeStudioTokens.TabularNumericStyle,
                                modifier = Modifier.padding(horizontal = 12.dp)
                            )
                        }
                    }
                }
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        if (activeSummary != null) {
            val sequence = activeSummary.sequence
            val upNext = activeSummary.upNextStep
            val canPlayActiveUpNext = upNext?.matchedDriveMedia != null
            val isActiveCompleted = upNext == null && activeSummary.totalCount > 0
            var arrangeBounceTrigger by remember { mutableIntStateOf(0) }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = sequence.name,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${activeSummary.watchedCount} / ${activeSummary.totalCount} Watched",
                            color = ClotubeStudioTokens.SoftIce,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )
                    }
                    if (sequence.studioLabel.isNotBlank()) {
                        Text(
                            text = "${sequence.studioLabel} • Official Production Release Order",
                            color = ClotubeStudioTokens.TextSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val activeCtaInteraction = remember { MutableInteractionSource() }
                    val isActiveCtaHovered by activeCtaInteraction.collectIsHoveredAsState()
                    val isActiveCtaPressed by activeCtaInteraction.collectIsPressedAsState()
                    val activeCtaScale by animateFloatAsState(
                        targetValue = if (canPlayActiveUpNext && isActiveCtaPressed) 0.95f else 1f,
                        animationSpec = FluidMotionKit.TactilePress,
                        label = "active_seq_cta_scale"
                    )
                    Box(
                        modifier = Modifier
                            .height(34.dp)
                            .graphicsLayer {
                                scaleX = activeCtaScale
                                scaleY = activeCtaScale
                            }
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                when {
                                    canPlayActiveUpNext && isActiveCtaHovered -> Color(0xFFE2E8F0)
                                    canPlayActiveUpNext -> ClotubeStudioTokens.StudioWhite
                                    isActiveCompleted -> Color(0x2410B981)
                                    else -> Color(0x10FFFFFF)
                                }
                            )
                            .border(
                                1.dp,
                                when {
                                    canPlayActiveUpNext -> Color.White.copy(alpha = 0.6f)
                                    isActiveCompleted -> Color(0x5210B981)
                                    else -> Color(0x1CFFFFFF)
                                },
                                RoundedCornerShape(999.dp)
                            )
                            .hoverable(activeCtaInteraction)
                            .then(
                                if (canPlayActiveUpNext) {
                                    Modifier.clickable(
                                        interactionSource = activeCtaInteraction,
                                        indication = null
                                    ) {
                                        val media = upNext?.matchedDriveMedia ?: return@clickable
                                        if (media.isSeries) onSeriesClick(media) else onMovieClick(media)
                                    }.pointerHoverIcon(PointerIcon.Hand)
                                } else {
                                    Modifier
                                }
                            )
                            .padding(horizontal = 15.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = when {
                                activeSummary.totalCount == 0 -> "Empty"
                                isActiveCompleted -> "Completed"
                                canPlayActiveUpNext -> "▶ Up Next: #${upNext?.item?.orderIndex} ${upNext?.item?.title}"
                                else -> "Not in Drive"
                            },
                            color = when {
                                canPlayActiveUpNext -> ClotubeStudioTokens.StudioWhiteInk
                                isActiveCompleted -> Color(0xFF6EE7B7)
                                else -> ClotubeStudioTokens.TextMuted
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )
                    }

                    val arrangeInteraction = remember { MutableInteractionSource() }
                    val isArrangeHovered by arrangeInteraction.collectIsHoveredAsState()
                    val isArrangePressed by arrangeInteraction.collectIsPressedAsState()
                    val arrangeScale by animateFloatAsState(
                        targetValue = if (isArrangePressed) 0.95f else 1f,
                        animationSpec = FluidMotionKit.TactilePress,
                        label = "arrange_btn_scale"
                    )
                    val arrangeBg by animateColorAsState(
                        targetValue = if (isArrangeHovered) Color(0x21FFFFFF) else Color(0x12FFFFFF),
                        animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
                        label = "arrange_btn_bg"
                    )
                    val arrangeBorder by animateColorAsState(
                        targetValue = if (isArrangeHovered) Color(0x3AFFFFFF) else Color(0x22FFFFFF),
                        animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
                        label = "arrange_btn_border"
                    )
                    Box(
                        modifier = Modifier
                            .height(34.dp)
                            .graphicsLayer {
                                scaleX = arrangeScale
                                scaleY = arrangeScale
                            }
                            .clip(RoundedCornerShape(999.dp))
                            .background(arrangeBg)
                            .border(1.dp, arrangeBorder, RoundedCornerShape(999.dp))
                            .hoverable(arrangeInteraction)
                            .clickable(
                                interactionSource = arrangeInteraction,
                                indication = null
                            ) {
                                arrangeBounceTrigger++
                                coroutineScope.launch {
                                    withContext(Dispatchers.IO) {
                                        DesktopSequenceManager.autoArrangeSequence(userEmail, sequence.id)
                                    }
                                    DesktopSequenceSync.pushLocalSequences(userEmail, accessToken)
                                }
                            }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(horizontal = 13.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = "Auto-Arrange in Release Order",
                                tint = ClotubeStudioTokens.SoftIce,
                                modifier = Modifier
                                    .size(14.dp)
                                    .symbolBounce(arrangeBounceTrigger, peakScale = 1.25f, durationMs = 300)
                            )
                            Text(
                                text = "Auto-Arrange in Release Order",
                                color = ClotubeStudioTokens.TextPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    val deleteInteraction = remember { MutableInteractionSource() }
                    val isDeleteHovered by deleteInteraction.collectIsHoveredAsState()
                    val isDeletePressed by deleteInteraction.collectIsPressedAsState()
                    val deleteScale by animateFloatAsState(
                        targetValue = if (isDeletePressed) 0.90f else 1f,
                        animationSpec = FluidMotionKit.TactilePress,
                        label = "seq_delete_scale"
                    )
                    val deleteBg by animateColorAsState(
                        targetValue = if (isDeleteHovered) Color(0x26E11D48) else Color(0x12FFFFFF),
                        animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
                        label = "seq_delete_bg"
                    )
                    val deleteBorder by animateColorAsState(
                        targetValue = if (isDeleteHovered) Color(0x52FB7185) else Color(0x22FFFFFF),
                        animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
                        label = "seq_delete_border"
                    )
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .graphicsLayer {
                                scaleX = deleteScale
                                scaleY = deleteScale
                            }
                            .clip(CircleShape)
                            .background(deleteBg)
                            .border(1.dp, deleteBorder, CircleShape)
                            .hoverable(deleteInteraction)
                            .clickable(
                                interactionSource = deleteInteraction,
                                indication = null
                            ) {
                                coroutineScope.launch {
                                    withContext(Dispatchers.IO) {
                                        DesktopSequenceManager.deleteSequence(userEmail, sequence.id)
                                    }
                                    DesktopSequenceSync.pushLocalSequences(userEmail, accessToken)
                                }
                            }
                            .pointerHoverIcon(PointerIcon.Hand),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete sequence",
                            tint = if (isDeleteHovered) Color(0xFFFB7185) else ClotubeStudioTokens.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                state = sequenceListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 44.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(
                    items = activeSummary.steps,
                    key = { _, step -> "${sequence.id}_${step.item.id}" }
                ) { idx, step ->
                    val prevPhase = if (idx > 0) activeSummary.steps[idx - 1].item.phaseLabel else null
                    val currentPhase = step.item.phaseLabel
                    val isUpNextStep = upNext?.item?.id == step.item.id
                    LinkedSequenceRowSlideIn(
                        itemKey = "${sequence.id}_${step.item.id}",
                        cascadeGeneration = sequenceCascadeKey,
                        staggerIndex = idx,
                        revealedKeys = revealedSequenceRowKeys,
                        didScroll = didScrollDuringWave.value,
                        modifier = Modifier.animateItem(
                            fadeInSpec = null,
                            fadeOutSpec = null,
                            placementSpec = spring(dampingRatio = 0.85f, stiffness = 360f)
                        )
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            if (!currentPhase.isNullOrBlank() && currentPhase != prevPhase) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = if (idx == 0) 2.dp else 12.dp, bottom = 6.dp, start = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(3.dp)
                                            .height(13.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(ClotubeStudioTokens.CinemaCobalt)
                                    )
                                    Text(
                                        text = currentPhase.uppercase(),
                                        color = ClotubeStudioTokens.SoftIce,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.5.sp
                                    )
                                }
                            }

                            SequenceStepRow(
                                step = step,
                                accessToken = accessToken,
                                isUpNext = isUpNextStep,
                                isFirst = idx == 0,
                                isLast = idx == activeSummary.steps.lastIndex,
                                onToggleWatched = { checked ->
                                    coroutineScope.launch {
                                        val media = step.matchedDriveMedia
                                        DesktopWatchlistManager.upsertEntry(
                                            email = userEmail,
                                            title = step.item.title,
                                            mediaType = step.item.mediaType,
                                            status = if (checked) WatchlistStatus.WATCHED else WatchlistStatus.UNWATCHED,
                                            driveId = media?.id?.takeIf { it.isNotBlank() } ?: step.item.driveId,
                                            posterUrl = media?.thumbnailUrl ?: step.item.posterUrl,
                                            year = step.item.releaseYear.takeIf { it > 0 }?.toString().orEmpty(),
                                            externalId = step.item.imdbId
                                        )
                                        DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
                                    }
                                },
                                onMarkAllUpToHereWatched = {
                                    coroutineScope.launch {
                                        DesktopSequenceManager.markAllUpToStepWatched(
                                            email = userEmail,
                                            sequenceId = sequence.id,
                                            targetOrderIndex = step.item.orderIndex,
                                            driveMovies = movies,
                                            driveSeries = series
                                        )
                                        DesktopWatchlistSync.pushLocalWatchlist(userEmail, accessToken)
                                    }
                                },
                                onMoveUp = {
                                    if (idx > 0) {
                                        val mutable = activeSummary.steps.map { it.item }.toMutableList()
                                        val swapped = mutable.removeAt(idx)
                                        mutable.add(idx - 1, swapped)
                                        coroutineScope.launch {
                                            withContext(Dispatchers.IO) {
                                                DesktopSequenceManager.reorderSequenceItems(userEmail, sequence.id, mutable)
                                            }
                                            DesktopSequenceSync.pushLocalSequences(userEmail, accessToken)
                                        }
                                    }
                                },
                                onMoveDown = {
                                    if (idx < activeSummary.steps.lastIndex) {
                                        val mutable = activeSummary.steps.map { it.item }.toMutableList()
                                        val swapped = mutable.removeAt(idx)
                                        mutable.add(idx + 1, swapped)
                                        coroutineScope.launch {
                                            withContext(Dispatchers.IO) {
                                                DesktopSequenceManager.reorderSequenceItems(userEmail, sequence.id, mutable)
                                            }
                                            DesktopSequenceSync.pushLocalSequences(userEmail, accessToken)
                                        }
                                    }
                                },
                                onOpenMedia = {
                                    val matchedMedia = step.matchedDriveMedia
                                    val isSeries = step.item.mediaType == WatchlistMediaType.SERIES || matchedMedia?.isSeries == true
                                    when {
                                        !isSeries -> onOpenTitleDetail(step.toGlobalSearchResult())
                                        matchedMedia != null -> onSeriesClick(matchedMedia)
                                        else -> onOpenTitleDetail(step.toGlobalSearchResult())
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SequencePosterThumbnail(
    step: SequenceStepProgress?,
    accessToken: String
) {
    val primaryPosterUrl = remember(step?.matchedDriveMedia?.thumbnailUrl, step?.item?.posterUrl) {
        step?.matchedDriveMedia?.thumbnailUrl?.takeIf { it.isNotBlank() }
            ?: step?.item?.posterUrl?.takeIf { it.isNotBlank() }
    }
    val fallbackPosterUrl = remember(step?.matchedDriveMedia?.fallbackThumbnailUrl, step?.item?.posterUrl) {
        step?.matchedDriveMedia?.fallbackThumbnailUrl?.takeIf { it.isNotBlank() }
            ?: step?.item?.posterUrl?.takeIf { it.isNotBlank() }
    }
    val canonicalKey = remember(step?.matchedDriveMedia?.id, step?.item?.driveId, step?.item?.id) {
        val driveKeyId = step?.matchedDriveMedia?.id?.takeIf { it.isNotBlank() }
            ?: step?.item?.driveId?.takeIf { it.isNotBlank() }
        if (driveKeyId != null) {
            DesktopCanonicalImageCache.moviePosterKey(driveKeyId)
        } else {
            "sequence_poster_${step?.item?.id.orEmpty()}"
        }
    }
    val stepThumbBitmap = if (step != null) {
        rememberCanonicalArtwork(
            canonicalKey = canonicalKey,
            candidateUrl = primaryPosterUrl.orEmpty(),
            accessToken = accessToken,
            fallbackUrl = fallbackPosterUrl
        )
    } else {
        null
    }

    Box(
        modifier = Modifier
            .width(42.dp)
            .height(56.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0x5506090F))
            .border(
                1.dp,
                Brush.linearGradient(listOf(Color(0x36FFFFFF), Color(0x0EFFFFFF))),
                RoundedCornerShape(8.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        if (stepThumbBitmap != null) {
            Image(
                bitmap = stepThumbBitmap,
                contentDescription = step?.item?.title,
                contentScale = ContentScale.Crop,
                filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = if (step?.item?.mediaType == WatchlistMediaType.SERIES) Icons.Rounded.Tv else Icons.Rounded.Movie,
                contentDescription = null,
                tint = Color(0xFF60A5FA),
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun SequenceStepRow(
    step: SequenceStepProgress,
    accessToken: String,
    isUpNext: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    onToggleWatched: (Boolean) -> Unit,
    onMarkAllUpToHereWatched: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onOpenMedia: () -> Unit
) {
    val item = step.item
    val inDrive = step.matchedDriveMedia != null
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val glassConfig = LocalAmbientGlassConfig.current
    var checkBounceTrigger by remember { mutableIntStateOf(0) }

    val rowScale by animateFloatAsState(
        targetValue = if (isPressed) 0.994f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "seq_step_scale"
    )
    val rowBg by animateColorAsState(
        targetValue = when {
            isUpNext && isHovered -> Color(0x205B9BF8)
            isUpNext -> Color(0x145B9BF8)
            isHovered -> Color(0x16FFFFFF)
            else -> Color(0x0BFFFFFF)
        },
        animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
        label = "seq_step_bg"
    )
    val rowTopRim by animateColorAsState(
        targetValue = when {
            isUpNext -> ClotubeStudioTokens.SoftIce.copy(alpha = 0.56f)
            isHovered -> Color.White.copy(alpha = 0.30f * glassConfig.rimIntensity)
            else -> Color.White.copy(alpha = 0.16f * glassConfig.rimIntensity)
        },
        animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
        label = "seq_step_top_rim"
    )
    val rowBottomRim by animateColorAsState(
        targetValue = when {
            isUpNext -> ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.56f)
            isHovered -> glassConfig.tintColor.copy(alpha = 0.28f * glassConfig.rimIntensity)
            else -> ClotubeStudioTokens.SoftIce.copy(alpha = 0.08f * glassConfig.rimIntensity)
        },
        animationSpec = tween(durationMillis = 150, easing = FluidMotionKit.CinemaDecel),
        label = "seq_step_bottom_rim"
    )
    val rowShape = RoundedCornerShape(14.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = rowScale
                scaleY = rowScale
            }
            .clip(rowShape)
            .background(rowBg)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (isHovered) 0.06f else 0.03f),
                        Color.Transparent,
                        glassConfig.tintColor.copy(alpha = if (isUpNext) 0.08f else 0.03f)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(listOf(rowTopRim, Color(0x0AFFFFFF), rowBottomRim)),
                shape = rowShape
            )
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null) { onOpenMedia() }
            .pointerHoverIcon(PointerIcon.Hand)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (isUpNext) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(vertical = 8.dp)
                        .width(3.dp)
                        .height(34.dp)
                        .clip(RoundedCornerShape(topEnd = 3.dp, bottomEnd = 3.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(ClotubeStudioTokens.SoftIce, ClotubeStudioTokens.CinemaCobalt)
                            )
                        )
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .symbolBounce(checkBounceTrigger, peakScale = 1.24f, durationMs = 260)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (step.isWatched) Color(0xD910B981) else Color(0x10FFFFFF))
                        .border(
                            1.dp,
                            if (step.isWatched) Color(0xFF6EE7B7).copy(alpha = 0.72f) else Color(0x30FFFFFF),
                            RoundedCornerShape(6.dp)
                        )
                        .clickable {
                            checkBounceTrigger++
                            onToggleWatched(!step.isWatched)
                        }
                        .pointerHoverIcon(PointerIcon.Hand),
                    contentAlignment = Alignment.Center
                ) {
                    if (step.isWatched) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Watched",
                            tint = Color.White,
                            modifier = Modifier.size(13.5.dp)
                        )
                    }
                }

                Text(
                    text = "#%02d".format(item.orderIndex),
                    color = if (isUpNext) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    style = ClotubeStudioTokens.TabularNumericStyle,
                    modifier = Modifier.width(34.dp)
                )

                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SequencePosterThumbnail(
                        step = step,
                        accessToken = accessToken
                    )

                    Spacer(modifier = Modifier.width(14.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            color = if (step.isWatched) ClotubeStudioTokens.TextSecondary else ClotubeStudioTokens.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (item.releaseYear > 0) {
                            Text(
                                text = "${item.releaseYear}",
                                color = ClotubeStudioTokens.TextMuted,
                                fontSize = 11.sp,
                                style = ClotubeStudioTokens.TabularNumericStyle
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (inDrive) Color(0x2410B981) else Color(0x10FFFFFF))
                        .border(
                            1.dp,
                            if (inDrive) Color(0x5210B981) else Color(0x1CFFFFFF),
                            RoundedCornerShape(999.dp)
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (inDrive) "In Drive" else "Not in Drive",
                        color = if (inDrive) Color(0xFF6EE7B7) else ClotubeStudioTokens.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                val markAllInteraction = remember { MutableInteractionSource() }
                val isMarkAllHovered by markAllInteraction.collectIsHoveredAsState()
                val isMarkAllPressed by markAllInteraction.collectIsPressedAsState()
                val markAllScale by animateFloatAsState(
                    targetValue = if (isMarkAllPressed) 0.95f else 1f,
                    animationSpec = FluidMotionKit.TactilePress,
                    label = "mark_all_scale"
                )
                val markAllBg by animateColorAsState(
                    targetValue = if (isMarkAllHovered) Color(0x20FFFFFF) else Color(0x10FFFFFF),
                    animationSpec = tween(durationMillis = 140, easing = FluidMotionKit.CinemaDecel),
                    label = "mark_all_bg"
                )
                val markAllBorder by animateColorAsState(
                    targetValue = if (isMarkAllHovered) Color(0x36FFFFFF) else Color(0x1EFFFFFF),
                    animationSpec = tween(durationMillis = 140, easing = FluidMotionKit.CinemaDecel),
                    label = "mark_all_border"
                )
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = markAllScale
                            scaleY = markAllScale
                        }
                        .clip(RoundedCornerShape(999.dp))
                        .background(markAllBg)
                        .border(1.dp, markAllBorder, RoundedCornerShape(999.dp))
                        .hoverable(markAllInteraction)
                        .clickable(
                            interactionSource = markAllInteraction,
                            indication = null
                        ) { onMarkAllUpToHereWatched() }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .padding(horizontal = 11.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "Mark all up to here watched",
                        color = if (isMarkAllHovered) Color.White else ClotubeStudioTokens.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    val upInteraction = remember { MutableInteractionSource() }
                    val isUpHovered by upInteraction.collectIsHoveredAsState()
                    val isUpPressed by upInteraction.collectIsPressedAsState()
                    val upScale by animateFloatAsState(
                        targetValue = if (!isFirst && isUpPressed) 0.88f else 1f,
                        animationSpec = FluidMotionKit.TactilePress,
                        label = "seq_up_scale"
                    )
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .graphicsLayer {
                                scaleX = upScale
                                scaleY = upScale
                            }
                            .clip(CircleShape)
                            .background(if (!isFirst && isUpHovered) Color(0x22FFFFFF) else Color(0x0EFFFFFF))
                            .border(
                                1.dp,
                                when {
                                    isFirst -> Color(0x10FFFFFF)
                                    isUpHovered -> Color(0x36FFFFFF)
                                    else -> Color(0x1EFFFFFF)
                                },
                                CircleShape
                            )
                            .hoverable(upInteraction)
                            .clickable(
                                enabled = !isFirst,
                                interactionSource = upInteraction,
                                indication = null
                            ) { onMoveUp() }
                            .pointerHoverIcon(if (!isFirst) PointerIcon.Hand else PointerIcon.Default),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowUp,
                            contentDescription = "Move up",
                            tint = when {
                                isFirst -> Color(0xFF334155)
                                isUpHovered -> Color.White
                                else -> ClotubeStudioTokens.TextSecondary
                            },
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    val downInteraction = remember { MutableInteractionSource() }
                    val isDownHovered by downInteraction.collectIsHoveredAsState()
                    val isDownPressed by downInteraction.collectIsPressedAsState()
                    val downScale by animateFloatAsState(
                        targetValue = if (!isLast && isDownPressed) 0.88f else 1f,
                        animationSpec = FluidMotionKit.TactilePress,
                        label = "seq_down_scale"
                    )
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .graphicsLayer {
                                scaleX = downScale
                                scaleY = downScale
                            }
                            .clip(CircleShape)
                            .background(if (!isLast && isDownHovered) Color(0x22FFFFFF) else Color(0x0EFFFFFF))
                            .border(
                                1.dp,
                                when {
                                    isLast -> Color(0x10FFFFFF)
                                    isDownHovered -> Color(0x36FFFFFF)
                                    else -> Color(0x1EFFFFFF)
                                },
                                CircleShape
                            )
                            .hoverable(downInteraction)
                            .clickable(
                                enabled = !isLast,
                                interactionSource = downInteraction,
                                indication = null
                            ) { onMoveDown() }
                            .pointerHoverIcon(if (!isLast) PointerIcon.Hand else PointerIcon.Default),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Move down",
                            tint = when {
                                isLast -> Color(0xFF334155)
                                isDownHovered -> Color.White
                                else -> ClotubeStudioTokens.TextSecondary
                            },
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioPresetPickerDialog(
    onDismiss: () -> Unit,
    onSelectPreset: (String) -> Unit
) {
    val presets = remember { DesktopSequenceManager.getBuiltInPresets() }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0E131C),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(listOf(Color(0xFF283347), Color(0xFF141923)))
        ),
        shadowElevation = 24.dp,
        modifier = Modifier.width(520.dp)
    ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "PRODUCTION RELEASE SLATES",
                            color = Color(0xFF94A3B8),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.4.sp
                        )
                        Text(
                            text = "Official Studio Release Slates",
                            color = ClotubeStudioTokens.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Create a sequence in verified production-house theatrical release order.",
                            color = ClotubeStudioTokens.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = ClotubeStudioTokens.TextSecondary
                        )
                    }
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.heightIn(max = 420.dp)
                ) {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(presets, key = { it.presetKey ?: it.id }) { preset ->
                            val presetKey = preset.presetKey ?: return@items
                            val phases = preset.items.mapNotNull { it.phaseLabel }.distinct()
                            val yearRange = if (preset.items.isNotEmpty()) {
                                "${preset.items.first().releaseYear}–${preset.items.last().releaseYear}"
                            } else ""
                            val presetInteraction = remember { MutableInteractionSource() }
                            val isPresetHovered by presetInteraction.collectIsHoveredAsState()

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .hoverable(presetInteraction)
                                    .clickable(
                                        interactionSource = presetInteraction,
                                        indication = null
                                    ) { onSelectPreset(presetKey) }
                                    .pointerHoverIcon(PointerIcon.Hand),
                                shape = RoundedCornerShape(10.dp),
                                color = if (isPresetHovered) ClotubeStudioTokens.ElevatedHover else Color(0xFF090C12),
                                border = BorderStroke(
                                    1.dp,
                                    if (isPresetHovered) ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.55f) else Color(0xFF1E2838)
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                                    ) {
                                        Text(
                                            text = "${preset.studioLabel} — ${preset.name}",
                                            color = ClotubeStudioTokens.TextPrimary,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "${preset.items.size} films ($yearRange)" +
                                                if (phases.isNotEmpty() && phases.first() != phases.last()) " • ${phases.first()}–${phases.last()}" else "",
                                            color = ClotubeStudioTokens.TextSecondary,
                                            fontSize = 11.sp,
                                            style = ClotubeStudioTokens.TabularNumericStyle
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = ClotubeStudioTokens.StudioWhite
                                    ) {
                                        Text(
                                            text = "Add Slate",
                                            color = ClotubeStudioTokens.StudioWhiteInk,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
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
private fun CustomSequenceBuilderDialog(
    driveMovies: List<DesktopMediaItem>,
    onDismiss: () -> Unit,
    onSave: (name: String, studioLabel: String, items: List<SequenceEntryItem>, autoSort: Boolean) -> Unit
) {
    var sequenceName by remember { mutableStateOf("") }
    var studioLabel by remember { mutableStateOf("") }
    var customTitleInput by remember { mutableStateOf("") }
    var movieFilterQuery by remember { mutableStateOf("") }
    var autoSortByReleaseOrder by remember { mutableStateOf(true) }
    val selectedDriveIds = remember { mutableStateListOf<String>() }
    val customTitles = remember { mutableStateListOf<String>() }

    val filteredDriveMovies = remember(driveMovies, movieFilterQuery) {
        val q = movieFilterQuery.trim()
        if (q.isBlank()) driveMovies else driveMovies.filter { it.title.contains(q, ignoreCase = true) }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0E131C),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(listOf(Color(0xFF283347), Color(0xFF141923)))
        ),
        shadowElevation = 24.dp,
        modifier = Modifier.width(560.dp).heightIn(max = 650.dp)
    ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "CUSTOM MARATHON BUILDER",
                            color = Color(0xFF94A3B8),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.4.sp
                        )
                        Text(
                            text = "Create Custom Sequence",
                            color = ClotubeStudioTokens.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = ClotubeStudioTokens.TextSecondary
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = sequenceName,
                        onValueChange = { sequenceName = it },
                        label = { Text("Sequence Name", fontSize = 12.sp) },
                        placeholder = { Text("e.g., Nolan Filmography", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color(0xFF090C12),
                            unfocusedContainerColor = Color(0xFF090C12),
                            focusedBorderColor = ClotubeStudioTokens.CinemaCobalt,
                            unfocusedBorderColor = Color(0xFF1E2838),
                            focusedTextColor = ClotubeStudioTokens.TextPrimary,
                            unfocusedTextColor = ClotubeStudioTokens.TextPrimary,
                            focusedLabelColor = ClotubeStudioTokens.SoftIce,
                            unfocusedLabelColor = ClotubeStudioTokens.TextMuted
                        )
                    )
                    OutlinedTextField(
                        value = studioLabel,
                        onValueChange = { studioLabel = it },
                        label = { Text("Studio / Tag (Optional)", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color(0xFF090C12),
                            unfocusedContainerColor = Color(0xFF090C12),
                            focusedBorderColor = ClotubeStudioTokens.CinemaCobalt,
                            unfocusedBorderColor = Color(0xFF1E2838),
                            focusedTextColor = ClotubeStudioTokens.TextPrimary,
                            unfocusedTextColor = ClotubeStudioTokens.TextPrimary,
                            focusedLabelColor = ClotubeStudioTokens.SoftIce,
                            unfocusedLabelColor = ClotubeStudioTokens.TextMuted
                        )
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = customTitleInput,
                        onValueChange = { customTitleInput = it },
                        label = { Text("Add Custom / Off-Drive Title", fontSize = 12.sp) },
                        placeholder = { Text("e.g., Interstellar (2014)", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color(0xFF090C12),
                            unfocusedContainerColor = Color(0xFF090C12),
                            focusedBorderColor = ClotubeStudioTokens.CinemaCobalt,
                            unfocusedBorderColor = Color(0xFF1E2838),
                            focusedTextColor = ClotubeStudioTokens.TextPrimary,
                            unfocusedTextColor = ClotubeStudioTokens.TextPrimary,
                            focusedLabelColor = ClotubeStudioTokens.SoftIce,
                            unfocusedLabelColor = ClotubeStudioTokens.TextMuted
                        )
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (customTitleInput.isNotBlank()) ClotubeStudioTokens.ElevatedHover else Color(0xFF141A26),
                        border = BorderStroke(1.dp, Color(0xFF1E2838)),
                        modifier = Modifier
                            .height(48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = customTitleInput.isNotBlank()) {
                                val trimmed = customTitleInput.trim()
                                if (trimmed.isNotBlank() && trimmed !in customTitles) {
                                    customTitles.add(trimmed)
                                    customTitleInput = ""
                                }
                            }
                            .pointerHoverIcon(if (customTitleInput.isNotBlank()) PointerIcon.Hand else PointerIcon.Default)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Add",
                                color = if (customTitleInput.isNotBlank()) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                if (customTitles.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(customTitles) { customTitle ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = ClotubeStudioTokens.ElevatedSurface,
                                border = BorderStroke(1.dp, ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.4f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = customTitle,
                                        color = ClotubeStudioTokens.SoftIce,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove",
                                        tint = ClotubeStudioTokens.SoftIce,
                                        modifier = Modifier
                                            .size(13.dp)
                                            .clickable { customTitles.remove(customTitle) }
                                            .pointerHoverIcon(PointerIcon.Hand)
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = movieFilterQuery,
                    onValueChange = { movieFilterQuery = it },
                    placeholder = { Text("Search Drive movies to include...", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color(0xFF090C12),
                        unfocusedContainerColor = Color(0xFF090C12),
                        focusedBorderColor = ClotubeStudioTokens.CinemaCobalt,
                        unfocusedBorderColor = Color(0xFF1E2838),
                        focusedTextColor = ClotubeStudioTokens.TextPrimary,
                        unfocusedTextColor = ClotubeStudioTokens.TextPrimary
                    )
                )

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF090C12),
                    border = BorderStroke(1.dp, Color(0xFF1E2838)),
                    modifier = Modifier.fillMaxWidth().height(176.dp)
                ) {
                    if (filteredDriveMovies.isEmpty()) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            Text(
                                text = "No matching Drive movies",
                                color = ClotubeStudioTokens.TextMuted,
                                fontSize = 12.sp
                            )
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(filteredDriveMovies, key = { it.id }) { movie ->
                                val isChecked = movie.id in selectedDriveIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isChecked) ClotubeStudioTokens.ElevatedSurface else Color.Transparent)
                                        .clickable {
                                            if (isChecked) selectedDriveIds.remove(movie.id) else selectedDriveIds.add(movie.id)
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                        .pointerHoverIcon(PointerIcon.Hand),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(17.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(if (isChecked) ClotubeStudioTokens.CinemaCobalt else Color.Transparent)
                                            .then(
                                                if (!isChecked) Modifier.border(1.5.dp, Color(0xFF2C364B), RoundedCornerShape(4.dp)) else Modifier
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isChecked) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = ClotubeStudioTokens.StudioWhiteInk,
                                                modifier = Modifier.size(12.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = movie.title,
                                        color = ClotubeStudioTokens.TextPrimary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (movie.releaseYear.isNotBlank()) {
                                        Text(
                                            text = movie.releaseYear,
                                            color = ClotubeStudioTokens.TextMuted,
                                            fontSize = 11.sp,
                                            style = ClotubeStudioTokens.TabularNumericStyle
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { autoSortByReleaseOrder = !autoSortByReleaseOrder }
                        .pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (autoSortByReleaseOrder) ClotubeStudioTokens.CinemaCobalt else Color.Transparent)
                            .then(
                                if (!autoSortByReleaseOrder) Modifier.border(1.5.dp, Color(0xFF2C364B), RoundedCornerShape(4.dp)) else Modifier
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (autoSortByReleaseOrder) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = ClotubeStudioTokens.StudioWhiteInk,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Auto-arrange in official release order",
                        color = ClotubeStudioTokens.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                val totalSelected = selectedDriveIds.size + customTitles.size
                val canSave = sequenceName.isNotBlank() && totalSelected > 0
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$totalSelected titles selected",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 12.sp,
                        style = ClotubeStudioTokens.TabularNumericStyle
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            modifier = Modifier
                                .height(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onDismiss() }
                                .pointerHoverIcon(PointerIcon.Hand),
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFF141A26),
                            border = BorderStroke(1.dp, Color(0xFF222B3D))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Cancel",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier
                                .height(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = canSave) {
                                    val driveLookup = driveMovies.associateBy { it.id }
                                    val rawItems = mutableListOf<SequenceEntryItem>()
                                    selectedDriveIds.forEachIndexed { idx, id ->
                                        val media = driveLookup[id] ?: return@forEachIndexed
                                        val parsedYear = DesktopWatchlistManager.extractYear(media.releaseYear)
                                            ?: DesktopWatchlistManager.extractYear(media.title)
                                            ?: 0
                                        rawItems.add(
                                            SequenceEntryItem(
                                                orderIndex = idx + 1,
                                                title = media.title,
                                                normalizedTitle = DesktopDriveCatalogMatcher.normalizeTitle(media.title)
                                                    .ifBlank { DesktopWatchlistManager.normalizeTitle(media.title) },
                                                releaseYear = parsedYear,
                                                mediaType = WatchlistMediaType.MOVIE,
                                                driveId = media.id,
                                                posterUrl = media.thumbnailUrl
                                            )
                                        )
                                    }
                                    customTitles.forEach { rawTitle ->
                                        val parsedYear = DesktopWatchlistManager.extractYear(rawTitle) ?: 0
                                        rawItems.add(
                                            SequenceEntryItem(
                                                orderIndex = rawItems.size + 1,
                                                title = rawTitle,
                                                normalizedTitle = DesktopDriveCatalogMatcher.normalizeTitle(rawTitle)
                                                    .ifBlank { DesktopWatchlistManager.normalizeTitle(rawTitle) },
                                                releaseYear = parsedYear,
                                                mediaType = WatchlistMediaType.MOVIE
                                            )
                                        )
                                    }
                                    onSave(sequenceName.trim(), studioLabel.trim(), rawItems, autoSortByReleaseOrder)
                                }
                                .pointerHoverIcon(if (canSave) PointerIcon.Hand else PointerIcon.Default),
                            shape = RoundedCornerShape(8.dp),
                            color = if (canSave) ClotubeStudioTokens.StudioWhite else ClotubeStudioTokens.ElevatedHover
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .padding(horizontal = 20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Create Sequence",
                                    color = if (canSave) ClotubeStudioTokens.StudioWhiteInk else ClotubeStudioTokens.TextMuted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
    }
}

private fun WatchlistEntry.toGlobalSearchResult(matchedMedia: DesktopMediaItem?): GlobalSearchResult {
    val isSeries = mediaType == WatchlistMediaType.SERIES
    val isInDrive = matchedMedia != null
    val resolvedImdbId = driveId?.takeIf { it.startsWith("tt") }
        ?: externalId?.takeIf { it.startsWith("tt") }
        ?: ""
    val nonDriveExternalId = externalId?.takeIf { it.isNotBlank() }
        ?: driveId?.takeIf { it.isNotBlank() && DesktopWatchlistManager.isExternalCanonicalId(it) }
    val resolvedExternalId = resolvedImdbId.ifBlank { nonDriveExternalId ?: "watchlist_$id" }
    val resolvedPosterUrl = matchedMedia?.thumbnailUrl?.takeIf { it.isNotBlank() } ?: posterUrl.orEmpty()

    return GlobalSearchResult(
        id = matchedMedia?.id?.takeIf { it.isNotBlank() } ?: resolvedExternalId,
        title = title,
        mediaType = if (isSeries) SearchMediaType.TV_SERIES else SearchMediaType.MOVIE,
        isInDrive = isInDrive,
        year = year,
        posterUrl = resolvedPosterUrl,
        fallbackPosterUrl = matchedMedia?.fallbackThumbnailUrl,
        backdropUrl = backdropUrl.orEmpty(),
        genre = matchedMedia?.genre.orEmpty(),
        imdbId = resolvedImdbId,
        driveMediaItem = if (!isSeries) matchedMedia else null,
        parentSeriesItem = if (isSeries) matchedMedia else null,
        externalId = resolvedExternalId
    )
}

private fun SequenceStepProgress.toGlobalSearchResult(): GlobalSearchResult {
    val item = this.item
    val matchedMedia = this.matchedDriveMedia
    val isSeries = item.mediaType == WatchlistMediaType.SERIES
    val imdbId = item.imdbId?.takeIf { it.startsWith("tt") }.orEmpty()
    val externalId = imdbId.ifBlank {
        item.tmdbId?.let { "tmdb_${if (isSeries) "tv" else "movie"}_$it" } ?: "seq_${item.id}"
    }
    val year = if (item.releaseYear > 0) item.releaseYear.toString() else ""
    val posterUrl = matchedMedia?.thumbnailUrl?.takeIf { it.isNotBlank() } ?: item.posterUrl.orEmpty()

    return GlobalSearchResult(
        id = matchedMedia?.id?.takeIf { it.isNotBlank() } ?: externalId,
        title = item.title,
        mediaType = if (isSeries) SearchMediaType.TV_SERIES else SearchMediaType.MOVIE,
        isInDrive = matchedMedia != null,
        year = year,
        posterUrl = posterUrl,
        fallbackPosterUrl = matchedMedia?.fallbackThumbnailUrl,
        genre = matchedMedia?.genre.orEmpty(),
        imdbId = imdbId,
        driveMediaItem = if (!isSeries) matchedMedia else null,
        parentSeriesItem = if (isSeries) matchedMedia else null,
        externalId = externalId
    )
}
