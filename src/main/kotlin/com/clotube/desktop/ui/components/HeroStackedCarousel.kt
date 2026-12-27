package com.clotube.desktop.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.clotube.desktop.data.DesktopContinueWatchingItem
import com.clotube.desktop.data.DesktopOnlineMetadataResolver
import com.clotube.desktop.lifecycle.AppLifecycleManager
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.ui.motion.FluidMotionKit
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.random.Random

data class HeroCarouselEntry(
    val item: DesktopMediaItem,
    val isSeries: Boolean,
    val overlineLabel: String,
    val primaryCtaLabel: String,
    val secondaryCtaLabel: String = "My list",
    val episodeSubtitle: String? = null,
    val resumeItem: DesktopContinueWatchingItem? = null,
    val portraitPosterUrl: String? = item.thumbnailUrl,
    val portraitFallbackUrl: String? = item.fallbackThumbnailUrl,
    val wideBackdropUrl: String? = resumeItem?.thumbnailUrl?.takeIf { it.isNotBlank() }
        ?: item.fallbackThumbnailUrl?.takeIf { it.isNotBlank() }
        ?: item.thumbnailUrl,
    val wideFallbackUrl: String? = item.thumbnailUrl
)

@Stable
class HeroCarouselState(initialSeed: Long = System.nanoTime()) {
    val baseSeed: Long = initialSeed
    var virtualIndex by mutableIntStateOf(0)
    var elapsedCountdownMs by mutableLongStateOf(0L)
    var isTransitioning by mutableStateOf(false)
    internal val resolvedPosterOverrides = mutableMapOf<String, Pair<String?, String?>>()
}

@Composable
fun HeroStackedCarousel(
    entries: List<HeroCarouselEntry>,
    userEmail: String,
    accessToken: String,
    onPrimaryAction: (HeroCarouselEntry) -> Unit,
    onSecondaryAction: (HeroCarouselEntry) -> Unit = {},
    modifier: Modifier = Modifier,
    cardHeight: Dp = 380.dp,
    slideDurationMs: Long = 5000L,
    state: HeroCarouselState? = null,
    isPaused: Boolean = false,
    isPausedProvider: () -> Boolean = { isPaused }
) {
    val uniqueEntries = remember(entries) { entries.distinctBy { it.item.id } }
    if (uniqueEntries.isEmpty()) return

    val count = uniqueEntries.size
    val catalogIds = remember(uniqueEntries) { uniqueEntries.map { it.item.id } }
    val resolvedState = state ?: remember(catalogIds) { HeroCarouselState() }
    val baseSeed = resolvedState.baseSeed

    fun rawCycleList(cycle: Int): List<HeroCarouselEntry> {
        if (count <= 1) return uniqueEntries
        return uniqueEntries.shuffled(Random(baseSeed + cycle * 7919L))
    }

    fun entryForVirtualSlot(slotIndex: Int): HeroCarouselEntry {
        if (count <= 1) return uniqueEntries[0]
        val cycle = Math.floorDiv(slotIndex, count)
        val posInCycle = Math.floorMod(slotIndex, count)
        val current = rawCycleList(cycle)
        val prevLastId = rawCycleList(cycle - 1).last().item.id
        val adjusted = if (current[0].item.id == prevLastId) {
            current.drop(1) + current[0]
        } else {
            current
        }
        return adjusted[posInCycle]
    }

    val latestIsPausedProvider by rememberUpdatedState(isPausedProvider)
    val virtualIndex = resolvedState.virtualIndex
    fun updateVirtualIndex(nextIndex: Int) {
        resolvedState.elapsedCountdownMs = 0L
        resolvedState.virtualIndex = nextIndex
    }
    val activeIndex = Math.floorMod(virtualIndex, count)

    val positionAnim = remember(resolvedState) { Animatable(virtualIndex.toFloat()) }
    LaunchedEffect(resolvedState, virtualIndex) {
        val target = virtualIndex.toFloat()
        if (positionAnim.value != target) {
            if (latestIsPausedProvider() || AppLifecycleManager.isEcoSuspended) {
                resolvedState.isTransitioning = false
                positionAnim.snapTo(target)
            } else {
                resolvedState.isTransitioning = true
                try {
                    positionAnim.animateTo(
                        targetValue = target,
                        animationSpec = FluidMotionKit.Smooth
                    )
                } finally {
                    resolvedState.isTransitioning = false
                }
            }
        }
    }
    val animatedPosition = positionAnim.value

    // 5-second Royal Blue timer progress (GPU draw-phase isolated, paused when off-screen or eco-suspended)
    val timerProgress = remember(resolvedState) {
        Animatable((resolvedState.elapsedCountdownMs.toFloat() / slideDurationMs.toFloat()).coerceIn(0f, 1f))
    }

    LaunchedEffect(resolvedState, count, slideDurationMs) {
        if (count <= 1) {
            resolvedState.elapsedCountdownMs = 0L
            timerProgress.snapTo(0f)
            return@LaunchedEffect
        }

        var lastObservedVirtualIndex = resolvedState.virtualIndex
        timerProgress.snapTo((resolvedState.elapsedCountdownMs.toFloat() / slideDurationMs.toFloat()).coerceIn(0f, 1f))

        while (true) {
            if (resolvedState.virtualIndex != lastObservedVirtualIndex) {
                lastObservedVirtualIndex = resolvedState.virtualIndex
                resolvedState.elapsedCountdownMs = 0L
                timerProgress.snapTo(0f)
            }

            if (latestIsPausedProvider() || AppLifecycleManager.isEcoSuspended) {
                if (positionAnim.isRunning || resolvedState.isTransitioning) {
                    positionAnim.snapTo(resolvedState.virtualIndex.toFloat())
                    resolvedState.isTransitioning = false
                }
                delay(200L)
                continue
            }

            if (resolvedState.elapsedCountdownMs >= slideDurationMs) {
                val nextIndex = resolvedState.virtualIndex + 1
                resolvedState.elapsedCountdownMs = 0L
                lastObservedVirtualIndex = nextIndex
                timerProgress.snapTo(0f)
                resolvedState.virtualIndex = nextIndex
                continue
            }

            val step = DesktopFramePacer.targetFrameDelayMs
            delay(step)
            if (latestIsPausedProvider() || AppLifecycleManager.isEcoSuspended) {
                continue
            }
            if (resolvedState.virtualIndex != lastObservedVirtualIndex) {
                lastObservedVirtualIndex = resolvedState.virtualIndex
                resolvedState.elapsedCountdownMs = 0L
                timerProgress.snapTo(0f)
                continue
            }
            resolvedState.elapsedCountdownMs = (resolvedState.elapsedCountdownMs + step).coerceAtMost(slideDurationMs)
            timerProgress.snapTo((resolvedState.elapsedCountdownMs.toFloat() / slideDurationMs.toFloat()).coerceIn(0f, 1f))
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(cardHeight)
    ) {
        val totalWidthDp = maxWidth
        val stackSlotsVisible = if (count > 1) minOf(4, count - 1) else 0
        val stackOverhangDp = when (stackSlotsVisible) {
            4 -> 128.dp
            3 -> 100.dp
            2 -> 70.dp
            1 -> 38.dp
            else -> 0.dp
        }
        val prevSlotOverhangDp = when (stackSlotsVisible) {
            4 -> 100.dp
            3 -> 70.dp
            2 -> 38.dp
            else -> 0.dp
        }

        // Flush right-edge alignment: wideCardWidth + stackOverhangDp == totalWidthDp
        val wideCardWidth = if (count > 1) {
            (totalWidthDp - stackOverhangDp).coerceAtLeast(360.dp)
        } else {
            totalWidthDp
        }

        // True 2:3 vertical poster dimensions when stacked underneath
        val baseVerticalHeight = cardHeight * 0.86f
        val baseVerticalWidth = baseVerticalHeight * (2f / 3f)

        val baseStep = floor(animatedPosition).toInt()
        val startOffset = if (count > 1) -1 else 0
        val endOffset = if (count > 1) stackSlotsVisible + 1 else 0

        for (relOffset in startOffset..endOffset) {
            val slotIndex = baseStep + relOffset
            val entry = entryForVirtualSlot(slotIndex)
            val diff = slotIndex - animatedPosition

            // morphT = 1.0 when fully expanded wide hero card (diff == 0),
            // morphT = 0.0 when stacked as vertical 2:3 poster card (diff >= 1)
            val morphT = when {
                diff <= 0f -> 1f
                diff >= 1f -> 0f
                else -> 1f - diff
            }

            val isForeground = abs(diff) < 0.04f
            val isPeekingVerticalCard = diff >= 0.55f && diff <= stackSlotsVisible.toFloat() + 0.25f

            val currentWidth = lerp(baseVerticalWidth, wideCardWidth, morphT)
            val currentHeight = lerp(baseVerticalHeight, cardHeight, morphT)

            val peekPastWide = when {
                diff <= 0f -> 0.dp
                diff > (stackSlotsVisible + 1).toFloat() -> prevSlotOverhangDp
                diff > stackSlotsVisible.toFloat() -> {
                    val dealT = (diff - stackSlotsVisible.toFloat()).coerceIn(0f, 1f)
                    lerp(stackOverhangDp, prevSlotOverhangDp, dealT)
                }
                diff <= 1f -> lerp(38.dp, 0.dp, morphT)
                diff <= 2f -> 38.dp + 32.dp * (diff - 1f)
                diff <= 3f -> 70.dp + 30.dp * (diff - 2f)
                else -> 100.dp + 28.dp * (diff - 3f)
            }

            val offsetX = if (diff < 0f) {
                150.dp * diff
            } else {
                wideCardWidth + peekPastWide - currentWidth
            }

            val stackScale = when {
                diff < 0f -> (1f + diff * 0.04f).coerceIn(0.92f, 1f)
                diff <= 1f -> 1f
                else -> (1f - (diff - 1f) * 0.08f).coerceIn(0.72f, 1f)
            }

            val cardAlpha = when {
                diff < 0f -> (1f + diff).coerceIn(0f, 1f)
                diff > (stackSlotsVisible + 1).toFloat() -> 0f
                diff > stackSlotsVisible.toFloat() -> ((stackSlotsVisible + 1).toFloat() - diff).coerceIn(0f, 1f)
                else -> 1f
            }

            val cardZIndex = when {
                diff < 0f -> 11f + diff // Outgoing front card stays above expanding card while fading out
                else -> 10f - diff      // Slot 0 = 10f, Slot 1 = 9f (tucked under Slot 0), etc.
            }

            val depthScrimAlpha = when {
                diff <= 0.15f -> 0f
                diff < 1f -> ((diff - 0.15f) / 0.85f) * 0.14f
                else -> (0.14f + (diff - 1f) * 0.16f).coerceIn(0f, 0.62f)
            }

            key(slotIndex) {
                StackedMorphingHeroCard(
                    entry = entry,
                    userEmail = userEmail,
                    accessToken = accessToken,
                    carouselState = resolvedState,
                    morphT = morphT,
                    isPeekingVerticalCard = isPeekingVerticalCard,
                    depthScrimAlpha = depthScrimAlpha,
                    timerProgress = if (isForeground && count > 1) timerProgress else null,
                    onSelectCard = {
                        val stepsForward = diff.roundToInt().coerceAtLeast(1)
                        updateVirtualIndex(virtualIndex + stepsForward)
                    },
                    onPrimaryAction = { onPrimaryAction(entry) },
                    onSecondaryAction = { onSecondaryAction(entry) },
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(currentWidth)
                        .height(currentHeight)
                        .zIndex(cardZIndex)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(1f, 0.5f)
                            translationX = offsetX.toPx()
                            scaleX = stackScale
                            scaleY = stackScale
                            alpha = cardAlpha
                        }
                )
            }
        }

        // Slide Navigation Chevrons & 5-Dot Indicator Pill (Anchored to bottom-right of active wide banner)
        if (count > 1) {
            val dotCount = minOf(count, 5)
            val activeDot = activeIndex % dotCount
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .width(wideCardWidth)
                    .padding(end = 24.dp, bottom = 22.dp)
                    .zIndex(20f),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { updateVirtualIndex(virtualIndex - 1) },
                        modifier = Modifier
                            .size(32.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ChevronLeft,
                            contentDescription = "Previous",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        for (dotIdx in 0 until dotCount) {
                            val isSelected = dotIdx == activeDot
                            val dotScaleX by animateFloatAsState(
                                targetValue = if (isSelected) 1f else 0.35f,
                                animationSpec = FluidMotionKit.Snappy,
                                label = "hero_dot_scale_$dotIdx"
                            )
                            val dotAlpha by animateFloatAsState(
                                targetValue = if (isSelected) 1f else 0.42f,
                                animationSpec = tween(200, easing = FluidMotionKit.CinemaDecel),
                                label = "hero_dot_alpha_$dotIdx"
                            )
                            Box(
                                modifier = Modifier
                                    .width(20.dp)
                                    .height(6.dp)
                                    .graphicsLayer {
                                        scaleX = dotScaleX
                                        alpha = dotAlpha
                                    }
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (isSelected) Color(0xFF42A5F5) else Color.White)
                                    .clickable {
                                        val delta = (dotIdx - activeDot + dotCount) % dotCount
                                        if (delta > 0) updateVirtualIndex(virtualIndex + delta)
                                    }
                                    .pointerHoverIcon(PointerIcon.Hand)
                            )
                        }
                    }

                    IconButton(
                        onClick = { updateVirtualIndex(virtualIndex + 1) },
                        modifier = Modifier
                            .size(32.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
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
}

@Composable
private fun StackedMorphingHeroCard(
    entry: HeroCarouselEntry,
    userEmail: String,
    accessToken: String,
    carouselState: HeroCarouselState,
    morphT: Float,
    isPeekingVerticalCard: Boolean,
    depthScrimAlpha: Float,
    timerProgress: Animatable<Float, *>?,
    onSelectCard: () -> Unit,
    onPrimaryAction: () -> Unit,
    onSecondaryAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val item = entry.item
    val cachedOverride = carouselState.resolvedPosterOverrides[item.id]

    var resolvedPortraitPrimary by remember(item.id, entry.portraitPosterUrl, cachedOverride?.first) {
        mutableStateOf(cachedOverride?.first ?: entry.portraitPosterUrl)
    }
    var resolvedPortraitFallback by remember(item.id, entry.portraitFallbackUrl, cachedOverride?.second) {
        mutableStateOf(cachedOverride?.second ?: entry.portraitFallbackUrl)
    }

    // Load vertical 2:3 theatrical poster for stacked state
    val portraitBitmap = rememberThumbnailBitmap(
        primaryUrl = resolvedPortraitPrimary,
        fallbackUrl = resolvedPortraitFallback,
        accessToken = accessToken,
        userEmail = userEmail,
        size = ThumbnailSize.CARD
    )

    // Self-heal if primary thumbnail was a wide landscape frame rather than a vertical 2:3 poster
    LaunchedEffect(item.id, portraitBitmap) {
        val needsVerticalPoster = portraitBitmap == null ||
            (portraitBitmap.width > portraitBitmap.height * 1.15f)
        if (needsVerticalPoster) {
            val resolved = runCatching {
                DesktopOnlineMetadataResolver.resolveBulletproofPoster(
                    rawTitle = item.title,
                    year = item.releaseYear.ifBlank { null },
                    isSeries = entry.isSeries
                )
            }.getOrNull()
            val newPrimary = resolved?.primaryUrl?.takeIf { it.isNotBlank() }
            val newFallback = resolved?.fallbackUrl?.takeIf { it.isNotBlank() }
            if (newPrimary != null && newPrimary != resolvedPortraitPrimary) {
                resolvedPortraitPrimary = newPrimary
                resolvedPortraitFallback = newFallback ?: resolvedPortraitFallback
                carouselState.resolvedPosterOverrides[item.id] = resolvedPortraitPrimary to resolvedPortraitFallback
            } else if (newFallback != null && newFallback != resolvedPortraitPrimary && portraitBitmap == null) {
                resolvedPortraitPrimary = newFallback
                carouselState.resolvedPosterOverrides[item.id] = resolvedPortraitPrimary to resolvedPortraitFallback
            }
        }
    }

    // Load wide landscape backdrop for expanded hero state
    val wideBitmap = rememberThumbnailBitmap(
        primaryUrl = entry.wideBackdropUrl?.takeIf { it.isNotBlank() } ?: resolvedPortraitPrimary,
        fallbackUrl = entry.wideFallbackUrl?.takeIf { it.isNotBlank() } ?: resolvedPortraitFallback,
        accessToken = accessToken,
        userEmail = userEmail,
        size = ThumbnailSize.HERO
    )

    val cornerRadius = lerp(14.dp, 18.dp, morphT)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(Color(0xFF0E131E))
            .then(
                if (isPeekingVerticalCard) {
                    Modifier
                        .clickable { onSelectCard() }
                        .pointerHoverIcon(PointerIcon.Hand)
                } else {
                    Modifier
                }
            )
    ) {
        // 1. VERTICAL 2:3 POSTER LAYER (Visible while stacked underneath on the right)
        val verticalBitmapToDraw = portraitBitmap ?: wideBitmap
        if (verticalBitmapToDraw != null) {
            Image(
                bitmap = verticalBitmapToDraw,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = (1f - morphT * 0.85f).coerceIn(0f, 1f)
                    }
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFF192234), Color(0xFF0A0E17))
                        )
                    )
            )
        }

        // 2. WIDE HERO BANNER ARTWORK LAYER (Cross-dissolves in as card expands to wide hero)
        if (morphT > 0.02f) {
            val wideBitmapToDraw = wideBitmap ?: portraitBitmap
            if (wideBitmapToDraw != null) {
                Image(
                    bitmap = wideBitmapToDraw,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = morphT.coerceIn(0f, 1f)
                        }
                )
            }

            // Cinema Vignette Gradients (Fade in proportionally with wide expansion)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = morphT }
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color(0xF8080B11),
                                Color(0xEE080B11),
                                Color(0xB3080B11),
                                Color(0x4D080B11),
                                Color.Transparent
                            )
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = morphT }
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color(0x66080B11),
                                Color(0xE607090E)
                            )
                        )
                    )
            )
        }

        // 3. EXPANDED WIDE HERO METADATA & CTAs (Visible on active wide hero card)
        if (morphT > 0.35f) {
            val contentAlpha = ((morphT - 0.35f) / 0.65f).coerceIn(0f, 1f)
            Column(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(horizontal = 36.dp, vertical = 28.dp)
                    .widthIn(max = 580.dp)
                    .graphicsLayer { alpha = contentAlpha }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(12.dp)
                            .background(Color(0xFF42A5F5))
                    )
                    Text(
                        text = entry.overlineLabel,
                        color = Color(0xFFCBD5E1),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = item.title.uppercase(),
                    color = Color.White,
                    fontSize = 36.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (!entry.episodeSubtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = entry.episodeSubtitle,
                        color = Color(0xFF42A5F5),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!entry.isSeries && item.durationMs > 0L) {
                        Text(
                            text = formatHeroDuration(item.durationMs),
                            color = Color(0xFFCBD5E1),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(text = "•", color = Color(0xFF64748B), fontSize = 13.sp)
                    }

                    Text(
                        text = item.genre.ifBlank { if (entry.isSeries) "TV Series • Drama" else "Action • Drama" },
                        color = Color(0xFF42A5F5),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )

                    val remainingLabel = entry.resumeItem?.subtitle
                        ?.takeIf { it.contains("left", ignoreCase = true) }
                        ?.substringAfterLast("•")
                        ?.trim()
                    if (!remainingLabel.isNullOrBlank()) {
                        Text(text = "•", color = Color(0xFF64748B), fontSize = 13.sp)
                        Text(
                            text = remainingLabel,
                            color = Color(0xFF93C5FD),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                val genreTokens = remember(item.genre) {
                    item.genre.split("•", ",")
                        .map { it.trim() }
                        .filter {
                            it.isNotBlank() &&
                                !it.equals("Movie", ignoreCase = true) &&
                                !it.equals("Cinema", ignoreCase = true)
                        }
                }

                if (genreTokens.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        genreTokens.take(4).forEach { genreTag ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0x99131D2D),
                                border = BorderStroke(1.dp, Color(0x661E3A5F))
                            ) {
                                Text(
                                    text = genreTag,
                                    color = Color(0xFFE2E8F0),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(20.dp))
                } else {
                    Spacer(modifier = Modifier.height(16.dp))
                }

                // Action Button
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onPrimaryAction,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .height(42.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = entry.primaryCtaLabel,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // 5. DEPTH SCRIM FOR STACKED VERTICAL CARDS
        if (depthScrimAlpha > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF07090E).copy(alpha = depthScrimAlpha))
            )
        }

        // 6. ROYAL BLUE GRADIENT COUNTDOWN TIMER BAR (Active wide card bottom edge)
        if (timerProgress != null) {
            val royalBlueBrush = remember {
                Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xFF0D47A1), // Deep Royal Blue
                        Color(0xFF42A5F5)  // Light Royal Blue
                    )
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(3.5.dp)
                    .background(Color(0x26FFFFFF))
                    .drawWithContent {
                        drawContent()
                        val fraction = timerProgress.value.coerceIn(0f, 1f)
                        if (fraction > 0f) {
                            drawRect(
                                brush = royalBlueBrush,
                                size = Size(width = size.width * fraction, height = size.height)
                            )
                        }
                    }
            )
        }
    }
}

private fun formatHeroDuration(durationMs: Long): String {
    val totalMinutes = (durationMs / 60000L).coerceAtLeast(1L)
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return if (hours > 0L) "${hours}h %02dm".format(minutes) else "${minutes}m"
}
