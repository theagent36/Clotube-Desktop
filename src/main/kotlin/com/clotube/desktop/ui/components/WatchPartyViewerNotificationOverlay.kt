package com.clotube.desktop.ui.components

import androidx.compose.animation.Animatable as ColorAnimatable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.lifecycle.AppLifecycleManager
import com.clotube.desktop.media.VideoPlayer
import com.clotube.desktop.media.WatchPartySyncController
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.skia.Bitmap as SkiaBitmap
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

data class WatchPartyViewerNotification(
    val id: Long,
    val viewerName: String,
    val isJoin: Boolean = true,
    val actionText: String = "",
    val onClick: (() -> Unit)? = null
) {
    val displayText: String
        get() = if (actionText.isNotBlank()) {
            if (actionText.startsWith(":")) "$viewerName$actionText" else "$viewerName $actionText"
        } else if (isJoin) {
            "$viewerName joined"
        } else {
            "$viewerName left"
        }
}

internal sealed interface KillfeedAction {
    data class Spawn(val notification: WatchPartyViewerNotification, val slotIndex: Int) : KillfeedAction
    data class BeginExit(val id: Long) : KillfeedAction
    data class MoveSlot(val id: Long, val newSlotIndex: Int) : KillfeedAction
    data class Remove(val id: Long) : KillfeedAction
}

/**
 * Pure monotonic-clock scheduler implementing Valorant-style killfeed choreography:
 * - Simultaneous arrivals cascade beneath previous rows with a crisp micro-stagger.
 * - Up to [maxVisible] non-exiting rows stack top-to-bottom; overflow waits in FIFO order.
 * - Each row dismisses independently by sliding right, with [minExitSpacingMs] so rapid
 *   bursts visibly step upward one by one instead of vanishing all at once.
 * - Remaining rows shift upward after a brief [exitLeadBeforeCollapseMs] lead so exiting
 *   and ascending glyphs never collide visually.
 */
internal class KillfeedScheduler(
    private val maxVisible: Int = WatchPartyViewerNotificationState.MAX_VISIBLE_ENTRIES,
    private val maxPending: Int = WatchPartyViewerNotificationState.MAX_PENDING_NOTIFICATIONS,
    private val enterSlideDurationMs: Long = WatchPartyViewerNotificationState.ENTER_SLIDE_DURATION_MS.toLong(),
    private val enterStaggerMs: Long = WatchPartyViewerNotificationState.ENTER_STAGGER_MS,
    private var holdDurationMs: Long = WatchPartyViewerNotificationState.HOLD_DURATION_MS,
    private var holdBurstDurationMs: Long = WatchPartyViewerNotificationState.HOLD_BURST_DURATION_MS,
    private val exitLeadBeforeCollapseMs: Long = WatchPartyViewerNotificationState.EXIT_LEAD_BEFORE_COLLAPSE_MS,
    private val minExitSpacingMs: Long = WatchPartyViewerNotificationState.MIN_EXIT_SPACING_MS,
    private val removeAfterExitMs: Long = WatchPartyViewerNotificationState.REMOVE_AFTER_EXIT_MS
) {
    private data class TrackedEntry(
        val notification: WatchPartyViewerNotification,
        var slotIndex: Int,
        val spawnedAtMs: Long,
        val expireAtMs: Long,
        var isExiting: Boolean = false,
        var removeAtMs: Long = Long.MAX_VALUE
    )

    private val pending = ArrayDeque<WatchPartyViewerNotification>()
    private val entries = mutableListOf<TrackedEntry>()
    private var nextSpawnAtMs: Long = 0L
    private var lastExitStartMs: Long = Long.MIN_VALUE / 4
    private var collapseDueAtMs: Long = Long.MAX_VALUE

    fun enqueue(notification: WatchPartyViewerNotification) {
        if (pending.size >= maxPending) {
            pending.removeFirst()
        }
        pending.addLast(notification)
    }

    fun updateHoldDuration(
        holdMs: Long,
        burstHoldMs: Long = minOf(holdMs, WatchPartyViewerNotificationState.HOLD_BURST_DURATION_MS)
    ) {
        holdDurationMs = holdMs.coerceAtLeast(1000L)
        holdBurstDurationMs = burstHoldMs.coerceIn(500L, holdDurationMs)
    }

    fun clear() {
        pending.clear()
        entries.clear()
        nextSpawnAtMs = 0L
        lastExitStartMs = Long.MIN_VALUE / 4
        collapseDueAtMs = Long.MAX_VALUE
    }

    fun isEmpty(): Boolean = pending.isEmpty() && entries.isEmpty()

    fun tick(nowMs: Long): List<KillfeedAction> {
        val actions = mutableListOf<KillfeedAction>()

        // 1. Unmount entries whose right-exit slide has finished.
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.isExiting && nowMs >= entry.removeAtMs) {
                iterator.remove()
                actions.add(KillfeedAction.Remove(entry.notification.id))
            }
        }

        // 2. Shift surviving rows upward shortly after an entry starts sliding right.
        if (collapseDueAtMs != Long.MAX_VALUE && nowMs >= collapseDueAtMs) {
            collapseDueAtMs = Long.MAX_VALUE
            val survivors = entries.filter { !it.isExiting }.sortedBy { it.slotIndex }
            survivors.forEachIndexed { targetSlot, entry ->
                if (entry.slotIndex != targetSlot) {
                    entry.slotIndex = targetSlot
                    actions.add(KillfeedAction.MoveSlot(entry.notification.id, targetSlot))
                }
            }
        }

        // 3. Spawn queued notifications into the next slot beneath currently active rows.
        val activeCount = entries.count { !it.isExiting }
        if (pending.isNotEmpty() &&
            collapseDueAtMs == Long.MAX_VALUE &&
            activeCount < maxVisible &&
            nowMs >= nextSpawnAtMs
        ) {
            val next = pending.removeFirst()
            val slot = activeCount
            entries.add(
                TrackedEntry(
                    notification = next,
                    slotIndex = slot,
                    spawnedAtMs = nowMs,
                    expireAtMs = nowMs + enterSlideDurationMs + holdDurationMs
                )
            )
            nextSpawnAtMs = nowMs + enterStaggerMs
            actions.add(KillfeedAction.Spawn(next, slot))
        }

        // 4. Dismiss the oldest active row once its hold expires (accelerated when overflow waits).
        val oldest = entries.filter { !it.isExiting }.minByOrNull { it.slotIndex }
        if (oldest != null) {
            val effectiveExpireAt = effectiveExpireTime(oldest)
            val spacedExpireAt = maxOf(effectiveExpireAt, lastExitStartMs + minExitSpacingMs)
            if (nowMs >= spacedExpireAt) {
                oldest.isExiting = true
                oldest.removeAtMs = nowMs + removeAfterExitMs
                lastExitStartMs = nowMs
                collapseDueAtMs = minOf(collapseDueAtMs, nowMs + exitLeadBeforeCollapseMs)
                actions.add(KillfeedAction.BeginExit(oldest.notification.id))
            }
        }

        return actions
    }

    /**
     * Returns milliseconds until the next scheduled transition, or `null` when completely idle.
     */
    fun nextWaitMs(nowMs: Long): Long? {
        var nextAt = Long.MAX_VALUE

        for (entry in entries) {
            if (entry.isExiting && entry.removeAtMs < nextAt) {
                nextAt = entry.removeAtMs
            }
        }

        if (collapseDueAtMs < nextAt) {
            nextAt = collapseDueAtMs
        }

        val activeCount = entries.count { !it.isExiting }
        if (pending.isNotEmpty() && collapseDueAtMs == Long.MAX_VALUE && activeCount < maxVisible) {
            val spawnAt = maxOf(nowMs, nextSpawnAtMs)
            if (spawnAt < nextAt) nextAt = spawnAt
        }

        val oldest = entries.filter { !it.isExiting }.minByOrNull { it.slotIndex }
        if (oldest != null) {
            val exitAt = maxOf(effectiveExpireTime(oldest), lastExitStartMs + minExitSpacingMs)
            if (exitAt < nextAt) nextAt = exitAt
        }

        if (nextAt == Long.MAX_VALUE) return null
        return (nextAt - nowMs).coerceAtLeast(0L)
    }

    private fun effectiveExpireTime(entry: TrackedEntry): Long {
        if (pending.isEmpty()) return entry.expireAtMs
        val burstExpire = entry.spawnedAtMs + enterSlideDurationMs + holdBurstDurationMs
        return minOf(entry.expireAtMs, burstExpire)
    }
}

@Stable
class WatchPartyViewerFeedEntry(
    val notification: WatchPartyViewerNotification,
    initialSlot: Int
) {
    val id: Long get() = notification.id
    val slideProgress = Animatable(1f)       // 1f = offscreen right, 0f = settled top-right
    val alphaProgress = Animatable(0f)       // 0f -> 1f enter, 1f -> 0f exit
    val slotAnim = Animatable(initialSlot.toFloat()) // Continuous row index for GPU translationY
    var targetSlot by mutableStateOf(initialSlot)
        internal set
    var isExiting by mutableStateOf(false)
        internal set
    var textColorIsDark by mutableStateOf(false)
        internal set
    var hasInitialColorSample by mutableStateOf(false)
        internal set
}

/**
 * Multi-row GPU killfeed state hoisted above fullscreen/windowed branches so toggling
 * fullscreen mid-animation preserves every row's exact position, slide, and upward spring.
 */
@Stable
class WatchPartyViewerNotificationState {
    internal val scheduler = KillfeedScheduler()
    internal val wakeSignal = Channel<Unit>(Channel.CONFLATED)
    private var nextId = 1L

    val activeEntries = mutableStateListOf<WatchPartyViewerFeedEntry>()

    fun enqueue(viewerName: String, isJoin: Boolean) {
        if (!DesktopAppSettings.state.chatPlaybackTelemetryToasts) return
        val cleanName = WatchPartySyncController.sanitizeViewerName(viewerName)
        scheduler.enqueue(
            WatchPartyViewerNotification(
                id = nextId++,
                viewerName = cleanName,
                isJoin = isJoin
            )
        )
        wakeSignal.trySend(Unit)
    }

    fun enqueueAction(viewerName: String, action: String, posMs: Long = -1L) {
        if (!DesktopAppSettings.state.chatPlaybackTelemetryToasts) return
        val cleanName = WatchPartySyncController.sanitizeViewerName(viewerName)
        val label = formatWatchPartyActionLabel(action, posMs) ?: return
        scheduler.enqueue(
            WatchPartyViewerNotification(
                id = nextId++,
                viewerName = cleanName,
                actionText = label
            )
        )
        wakeSignal.trySend(Unit)
    }

    fun enqueueChatMessage(senderDisplayName: String, preview: String, onClick: (() -> Unit)? = null) {
        val cleanName = WatchPartySyncController.sanitizeViewerName(senderDisplayName, fallback = "Member")
        val normalized = preview.replace(Regex("\\s+"), " ").trim()
        val shortPreview = if (normalized.length > 60) normalized.take(59).trimEnd() + "…" else normalized
        if (shortPreview.isEmpty()) return
        val formattedAction = if (shortPreview.startsWith("sent a ")) shortPreview else ": $shortPreview"
        scheduler.enqueue(
            WatchPartyViewerNotification(
                id = nextId++,
                viewerName = cleanName,
                actionText = formattedAction,
                onClick = onClick
            )
        )
        wakeSignal.trySend(Unit)
    }

    fun clear() {
        scheduler.clear()
        activeEntries.clear()
        wakeSignal.trySend(Unit)
    }

    companion object {
        const val MAX_VISIBLE_ENTRIES = 5
        const val MAX_PENDING_NOTIFICATIONS = 20
        const val ENTER_SLIDE_DURATION_MS = 340
        const val ENTER_ALPHA_DURATION_MS = 240
        const val ENTER_STAGGER_MS = 55L
        const val HOLD_DURATION_MS = 3000L
        const val HOLD_BURST_DURATION_MS = 1500L
        const val EXIT_SLIDE_DURATION_MS = 320
        const val EXIT_ALPHA_DURATION_MS = 220
        const val EXIT_LEAD_BEFORE_COLLAPSE_MS = 60L
        const val MIN_EXIT_SPACING_MS = 380L
        const val REMOVE_AFTER_EXIT_MS = 340L
        const val LUMINANCE_RESAMPLE_INTERVAL_MS = 250L
        const val ROW_GAP_DP = 6f
    }
}

internal fun formatWatchPartyActionLabel(action: String, posMs: Long = -1L): String? {
    return when (action.trim().uppercase()) {
        "PLAY" -> "played"
        "PAUSE" -> "paused"
        "SEEK" -> if (posMs >= 0L) "seeked to ${formatWatchPartyActionTime(posMs)}" else "seeked"
        else -> null
    }
}

internal fun formatWatchPartyActionTime(posMs: Long): String {
    val totalSeconds = (posMs / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
    }
}

private fun monotonicNowMs(): Long = System.nanoTime() / 1_000_000L

@Composable
fun rememberWatchPartyViewerNotificationState(key: Any?): WatchPartyViewerNotificationState {
    val state = remember(key) { WatchPartyViewerNotificationState() }
    val toastDurationSec = DesktopAppSettings.state.chatToastDurationSec

    LaunchedEffect(state, toastDurationSec) {
        val holdMs = toastDurationSec.coerceIn(3, 15) * 1000L
        state.scheduler.updateHoldDuration(
            holdMs = holdMs,
            burstHoldMs = minOf(holdMs, WatchPartyViewerNotificationState.HOLD_BURST_DURATION_MS)
        )
        state.wakeSignal.trySend(Unit)
    }

    LaunchedEffect(state) {
        while (isActive) {
            val now = monotonicNowMs()
            val actions = state.scheduler.tick(now)
            for (action in actions) {
                when (action) {
                    is KillfeedAction.Spawn -> {
                        val entry = WatchPartyViewerFeedEntry(
                            notification = action.notification,
                            initialSlot = action.slotIndex
                        )
                        state.activeEntries.add(entry)
                        launch {
                            entry.slideProgress.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(
                                    durationMillis = WatchPartyViewerNotificationState.ENTER_SLIDE_DURATION_MS,
                                    easing = FluidMotionKit.CinemaDecel
                                )
                            )
                        }
                        launch {
                            entry.alphaProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = WatchPartyViewerNotificationState.ENTER_ALPHA_DURATION_MS,
                                    easing = FluidMotionKit.CinemaDecel
                                )
                            )
                        }
                    }
                    is KillfeedAction.BeginExit -> {
                        val entry = state.activeEntries.firstOrNull { it.id == action.id } ?: continue
                        entry.isExiting = true
                        launch {
                            entry.slideProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = WatchPartyViewerNotificationState.EXIT_SLIDE_DURATION_MS,
                                    easing = FastOutLinearInEasing
                                )
                            )
                        }
                        launch {
                            entry.alphaProgress.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(
                                    durationMillis = WatchPartyViewerNotificationState.EXIT_ALPHA_DURATION_MS,
                                    easing = FastOutLinearInEasing
                                )
                            )
                        }
                    }
                    is KillfeedAction.MoveSlot -> {
                        val entry = state.activeEntries.firstOrNull { it.id == action.id } ?: continue
                        entry.targetSlot = action.newSlotIndex
                        launch {
                            entry.slotAnim.animateTo(
                                targetValue = action.newSlotIndex.toFloat(),
                                animationSpec = FluidMotionKit.SilkSpring
                            )
                        }
                    }
                    is KillfeedAction.Remove -> {
                        state.activeEntries.removeAll { it.id == action.id }
                    }
                }
            }

            val waitMs = state.scheduler.nextWaitMs(monotonicNowMs())
            if (waitMs == null) {
                state.wakeSignal.receive()
            } else if (waitMs > 0L) {
                withTimeoutOrNull(waitMs) {
                    state.wakeSignal.receive()
                }
            }
        }
    }

    return state
}

/**
 * Transparent, strictly borderless top-right Watch Party killfeed overlay.
 * Stacks simultaneous viewer joins/leaves beneath each other and slides surviving rows
 * upward via `FluidMotionKit.SilkSpring` inside `graphicsLayer` (zero layout re-measurement)
 * as older rows dismiss to the right. Each row independently adapts its ink color to the
 * live media pixels directly behind it.
 */
@Composable
fun WatchPartyViewerNotificationOverlay(
    state: WatchPartyViewerNotificationState,
    player: VideoPlayer?,
    viewportSize: IntSize,
    darkScrimAlpha: Float,
    topPadding: Dp,
    endPadding: Dp,
    fontSize: TextUnit,
    modifier: Modifier = Modifier
) {
    if (state.activeEntries.isEmpty()) return

    val density = LocalDensity.current
    val estimatedRowHeightPx = with(density) { fontSize.toPx() * 1.35f }
    val rowGapPx = with(density) { WatchPartyViewerNotificationState.ROW_GAP_DP.dp.toPx() }
    var measuredRowHeightPx by remember(fontSize) { mutableFloatStateOf(0f) }
    val effectiveRowHeightPx = if (measuredRowHeightPx > 0f) measuredRowHeightPx else estimatedRowHeightPx
    val rowPitchPx = effectiveRowHeightPx + rowGapPx
    val reservedFeedHeightDp = remember(fontSize) {
        (((fontSize.value * 1.35f) + WatchPartyViewerNotificationState.ROW_GAP_DP) *
            WatchPartyViewerNotificationState.MAX_VISIBLE_ENTRIES + 14f).dp
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .padding(top = topPadding, end = endPadding, bottom = 6.dp),
        contentAlignment = Alignment.TopEnd
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = reservedFeedHeightDp),
            contentAlignment = Alignment.TopEnd
        ) {
            for (entry in state.activeEntries) {
                key(entry.id) {
                    WatchPartyViewerFeedRow(
                        entry = entry,
                        player = player,
                        viewportSize = viewportSize,
                        darkScrimAlpha = darkScrimAlpha,
                        topPadding = topPadding,
                        endPadding = endPadding,
                        fontSize = fontSize,
                        rowHeightPx = effectiveRowHeightPx,
                        rowPitchPx = rowPitchPx,
                        onRowHeightMeasured = { measured ->
                            if (measured > 0f && abs(measured - measuredRowHeightPx) > 1f) {
                                measuredRowHeightPx = measured
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun WatchPartyViewerFeedRow(
    entry: WatchPartyViewerFeedEntry,
    player: VideoPlayer?,
    viewportSize: IntSize,
    darkScrimAlpha: Float,
    topPadding: Dp,
    endPadding: Dp,
    fontSize: TextUnit,
    rowHeightPx: Float,
    rowPitchPx: Float,
    onRowHeightMeasured: (Float) -> Unit
) {
    val isAppActive = AppLifecycleManager.isAppActive
    var measuredTextSize by remember(entry.id) { mutableStateOf(IntSize.Zero) }

    val density = LocalDensity.current
    val topPaddingPx = with(density) { topPadding.toPx() }
    val endPaddingPx = with(density) { endPadding.toPx() }
    val defaultWidthPx = with(density) { 210.dp.toPx() }
    val exitExtraPx = with(density) { 10.dp.toPx() }

    val textColorAnim = remember(entry.id) {
        ColorAnimatable(
            if (entry.textColorIsDark) ClotubeStudioTokens.StudioWhiteInk else ClotubeStudioTokens.StudioWhite
        )
    }

    fun sampleCurrentPolarity(currentDark: Boolean, slotPosition: Float): Boolean {
        val frame = player?.currentFrame ?: return currentDark
        if (viewportSize.width <= 0 || viewportSize.height <= 0) return currentDark
        val textW = if (measuredTextSize.width > 0) measuredTextSize.width.toFloat() else defaultWidthPx
        val textH = if (measuredTextSize.height > 0) measuredTextSize.height.toFloat() else rowHeightPx
        val right = (viewportSize.width - endPaddingPx).coerceAtLeast(1f)
        val left = (right - textW).coerceAtLeast(0f)
        val top = (topPaddingPx + slotPosition * rowPitchPx).coerceAtLeast(0f)
        val bottom = (top + textH).coerceAtMost(viewportSize.height.toFloat())
        val meanLum = sampleRegionMeanLuminance(
            frame = frame,
            viewportWidth = viewportSize.width.toFloat(),
            viewportHeight = viewportSize.height.toFloat(),
            videoAspectRatio = player.videoAspectRatio,
            regionLeft = left,
            regionTop = top,
            regionRight = right,
            regionBottom = bottom,
            darkScrimAlpha = darkScrimAlpha
        ) ?: return currentDark
        return shouldUseDarkText(meanLum, currentDark)
    }

    // Sample immediately on spawn so Frame 1 matches media contrast, then track live slot/scene changes.
    LaunchedEffect(entry.id, player, viewportSize, darkScrimAlpha, isAppActive) {
        val initialPolarity = sampleCurrentPolarity(entry.textColorIsDark, entry.targetSlot.toFloat())
        val initialColor = if (initialPolarity) ClotubeStudioTokens.StudioWhiteInk else ClotubeStudioTokens.StudioWhite
        entry.textColorIsDark = initialPolarity
        if (!entry.hasInitialColorSample) {
            textColorAnim.snapTo(initialColor)
            entry.hasInitialColorSample = true
        } else if (textColorAnim.targetValue != initialColor) {
            textColorAnim.animateTo(
                targetValue = initialColor,
                animationSpec = tween(durationMillis = 220, easing = FluidMotionKit.CinemaDecel)
            )
        }
        if (!isAppActive) return@LaunchedEffect
        while (isActive && AppLifecycleManager.isAppActive) {
            delay(WatchPartyViewerNotificationState.LUMINANCE_RESAMPLE_INTERVAL_MS)
            val nextPolarity = sampleCurrentPolarity(entry.textColorIsDark, entry.slotAnim.value)
            if (nextPolarity != entry.textColorIsDark) {
                entry.textColorIsDark = nextPolarity
                val nextColor = if (nextPolarity) ClotubeStudioTokens.StudioWhiteInk else ClotubeStudioTokens.StudioWhite
                textColorAnim.animateTo(
                    targetValue = nextColor,
                    animationSpec = tween(durationMillis = 220, easing = FluidMotionKit.CinemaDecel)
                )
            }
        }
    }

    // Subtle glyph-only shadow preserves readability across noisy edges without any container or border.
    val textShadow = remember(entry.textColorIsDark) {
        if (entry.textColorIsDark) {
            Shadow(color = Color(0x66FFFFFF), offset = Offset(0f, 1f), blurRadius = 5f)
        } else {
            Shadow(color = Color(0x99000000), offset = Offset(0f, 1f), blurRadius = 6f)
        }
    }

    val currentOnClick by rememberUpdatedState(entry.notification.onClick)
    Text(
        text = entry.notification.displayText,
        color = textColorAnim.value,
        fontSize = fontSize,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.1.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(shadow = textShadow),
        modifier = Modifier
            .onSizeChanged { measured ->
                measuredTextSize = measured
                onRowHeightMeasured(measured.height.toFloat())
            }
            .then(
                if (currentOnClick != null) {
                    Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { currentOnClick?.invoke() }
                } else {
                    Modifier
                }
            )
            .graphicsLayer {
                val slidePx = size.width + endPaddingPx + exitExtraPx
                translationX = entry.slideProgress.value * slidePx
                translationY = entry.slotAnim.value * rowPitchPx
                alpha = entry.alphaProgress.value.coerceIn(0f, 1f)
            }
    )
}

/**
 * Matches [VideoPlayer.RenderVideoContent]'s `ContentScale.Fit` destination rectangle so
 * luminance sampling tracks the actual pixels (including black letterbox bars) behind the text.
 */
internal fun computeRenderedVideoRect(
    viewportWidth: Float,
    viewportHeight: Float,
    frameWidth: Int,
    frameHeight: Int,
    videoAspectRatio: Float
): Rect {
    if (viewportWidth <= 0f || viewportHeight <= 0f || frameWidth <= 0 || frameHeight <= 0) {
        return Rect.Zero
    }
    val canvasRatio = viewportWidth / viewportHeight
    val frameRatio = videoAspectRatio
        .takeIf { it.isFinite() && it > 0.1f }
        ?: (frameWidth.toFloat() / frameHeight.toFloat())
    if (abs(canvasRatio - frameRatio) < 0.02f) {
        return Rect(0f, 0f, viewportWidth, viewportHeight)
    }
    val scale = min(viewportWidth / frameRatio, viewportHeight)
    val targetW = (frameRatio * scale).coerceAtLeast(1f)
    val targetH = scale.coerceAtLeast(1f)
    val offsetX = (viewportWidth - targetW) / 2f
    val offsetY = (viewportHeight - targetH) / 2f
    return Rect(offsetX, offsetY, offsetX + targetW, offsetY + targetH)
}

internal fun srgbChannelToLinear(channel: Float): Float {
    val c = channel.coerceIn(0f, 1f)
    return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
}

internal fun computeRelativeLuminance(r: Float, g: Float, b: Float): Float {
    return (0.2126f * srgbChannelToLinear(r) +
        0.7152f * srgbChannelToLinear(g) +
        0.0722f * srgbChannelToLinear(b)).coerceIn(0f, 1f)
}

internal fun computeContrastRatio(lum1: Float, lum2: Float): Float {
    val lighter = maxOf(lum1, lum2).coerceIn(0f, 1f)
    val darker = minOf(lum1, lum2).coerceIn(0f, 1f)
    return (lighter + 0.05f) / (darker + 0.05f)
}

/**
 * Selects dark ink (`#090C12`) or light ink (`#F8FAFC`) based on WCAG 2.1 contrast ratio,
 * with a small hysteresis band around the crossover point (~0.181) to prevent grain flicker.
 */
internal fun shouldUseDarkText(
    backgroundLuminance: Float,
    previouslyDarkText: Boolean
): Boolean {
    val bg = backgroundLuminance.coerceIn(0f, 1f)
    val lightInkLum = computeRelativeLuminance(
        ClotubeStudioTokens.StudioWhite.red,
        ClotubeStudioTokens.StudioWhite.green,
        ClotubeStudioTokens.StudioWhite.blue
    )
    val darkInkLum = computeRelativeLuminance(
        ClotubeStudioTokens.StudioWhiteInk.red,
        ClotubeStudioTokens.StudioWhiteInk.green,
        ClotubeStudioTokens.StudioWhiteInk.blue
    )
    val lightContrast = computeContrastRatio(lightInkLum, bg)
    val darkContrast = computeContrastRatio(darkInkLum, bg)
    val hysteresis = 0.75f
    return if (previouslyDarkText) {
        (lightContrast - darkContrast) <= hysteresis
    } else {
        (darkContrast - lightContrast) > hysteresis
    }
}

internal fun pickBestContrastTextColor(
    backgroundLuminance: Float,
    previouslyDarkText: Boolean
): Color {
    return if (shouldUseDarkText(backgroundLuminance, previouslyDarkText)) {
        ClotubeStudioTokens.StudioWhiteInk
    } else {
        ClotubeStudioTokens.StudioWhite
    }
}

private fun sampleRegionMeanLuminance(
    frame: ImageBitmap,
    viewportWidth: Float,
    viewportHeight: Float,
    videoAspectRatio: Float,
    regionLeft: Float,
    regionTop: Float,
    regionRight: Float,
    regionBottom: Float,
    darkScrimAlpha: Float
): Float? {
    val bitmap: SkiaBitmap = try {
        frame.asSkiaBitmap()
    } catch (_: Throwable) {
        return null
    }
    return try {
        if (bitmap.isClosed || bitmap.width <= 0 || bitmap.height <= 0) return null
        val videoRect = computeRenderedVideoRect(
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            frameWidth = bitmap.width,
            frameHeight = bitmap.height,
            videoAspectRatio = videoAspectRatio
        )
        if (videoRect.width <= 1f || videoRect.height <= 1f) return null

        val safeLeft = regionLeft.coerceIn(0f, viewportWidth)
        val safeRight = regionRight.coerceIn(safeLeft, viewportWidth)
        val safeTop = regionTop.coerceIn(0f, viewportHeight)
        val safeBottom = regionBottom.coerceIn(safeTop, viewportHeight)
        val scrimKeep = (1f - darkScrimAlpha.coerceIn(0f, 1f))

        val cols = 8
        val rows = 4
        var totalLum = 0f
        var count = 0
        for (ry in 0 until rows) {
            val fy = if (rows == 1) 0.5f else (ry + 0.5f) / rows
            val vy = safeTop + (safeBottom - safeTop) * fy
            for (cx in 0 until cols) {
                val fx = if (cols == 1) 0.5f else (cx + 0.5f) / cols
                val vx = safeLeft + (safeRight - safeLeft) * fx
                if (vx < videoRect.left || vx > videoRect.right || vy < videoRect.top || vy > videoRect.bottom) {
                    // Letterbox/pillarbox area is rendered pure black.
                    count++
                    continue
                }
                val u = ((vx - videoRect.left) / videoRect.width).coerceIn(0f, 1f)
                val v = ((vy - videoRect.top) / videoRect.height).coerceIn(0f, 1f)
                val px = (u * (bitmap.width - 1)).toInt().coerceIn(0, bitmap.width - 1)
                val py = (v * (bitmap.height - 1)).toInt().coerceIn(0, bitmap.height - 1)
                val argb = bitmap.getColor(px, py)
                val r = (((argb ushr 16) and 0xFF) / 255f) * scrimKeep
                val g = (((argb ushr 8) and 0xFF) / 255f) * scrimKeep
                val b = ((argb and 0xFF) / 255f) * scrimKeep
                totalLum += computeRelativeLuminance(r, g, b)
                count++
            }
        }
        if (count == 0) null else (totalLum / count).coerceIn(0f, 1f)
    } catch (_: Throwable) {
        null
    }
}
