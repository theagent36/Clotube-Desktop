package com.clotube.desktop.ui.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.clotube.desktop.lifecycle.AppLifecycleManager
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Dynamic ambient glass tint context (mirrors iOS 27's adaptive glass transparency/refraction).
 * Values stay high-contrast and never drop legibility over bright or dark video frames.
 */
data class AmbientGlassConfig(
    val tintColor: Color = ClotubeStudioTokens.CinemaCobalt,
    val glassAlpha: Float = 0.98f,
    val rimIntensity: Float = 1.0f
)

val LocalAmbientGlassConfig = compositionLocalOf { AmbientGlassConfig() }

private val DefaultGlassBase = Color(0xFF101522)
private val DefaultGlassHaloDark = Color(0x66000000)
private val DefaultGlassHaloSoft = Color(0x33000000)

/**
 * iOS 26/27 `GlassEffectTransition.matchedGeometry` equivalent for Compose Desktop / Skia:
 * - Zero layout re-measurement: content stays at crisp 1:1 scale while a reusable RoundRect
 *   clipPath morphs from a compact droplet anchored at [transformOrigin] into the full panel.
 * - Asymmetric surface-tension springs + delayed content materialization + dynamic sheen rim.
 */
@Composable
fun LiquidGlassMorphContainer(
    visible: Boolean,
    modifier: Modifier = Modifier,
    seedSize: Dp = 30.dp,
    targetCornerRadius: Dp = 14.dp,
    transformOrigin: TransformOrigin = TransformOrigin(0.5f, 0.0f),
    liftOffsetDp: Float = 10f,
    animateOnMount: Boolean = false,
    consumeClicksWhenVisible: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val transitionState = remember { MutableTransitionState(if (animateOnMount) false else visible) }
    transitionState.targetState = visible
    if (!transitionState.currentState && !transitionState.targetState) return

    BlockTabBarMinimize(active = true)

    val glassConfig = LocalAmbientGlassConfig.current
    val transition = rememberTransition(transitionState, label = "liquid_glass_morph")

    val heightProgress by transition.animateFloat(
        transitionSpec = {
            if (targetState) FluidMotionKit.LiquidHeightSpring
            else tween(durationMillis = 220, easing = FastOutLinearInEasing)
        },
        label = "lg_morph_h"
    ) { open -> if (open) 1f else 0f }

    val widthProgress by transition.animateFloat(
        transitionSpec = {
            if (targetState) FluidMotionKit.LiquidWidthSpring
            else tween(durationMillis = 195, easing = FastOutLinearInEasing)
        },
        label = "lg_morph_w"
    ) { open -> if (open) 1f else 0f }

    val cornerMorph by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 300, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 200, easing = FastOutLinearInEasing)
        },
        label = "lg_morph_corner"
    ) { open -> if (open) 1f else 0f }

    val shellAlpha by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 120, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 180, delayMillis = 45, easing = FastOutLinearInEasing)
        },
        label = "lg_shell_alpha"
    ) { open -> if (open) 1f else 0f }

    val contentAlpha by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 200, delayMillis = 75, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 85, easing = FastOutLinearInEasing)
        },
        label = "lg_content_alpha"
    ) { open -> if (open) 1f else 0f }

    val contentRiseY by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 240, delayMillis = 60, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 100, easing = FastOutLinearInEasing)
        },
        label = "lg_content_rise"
    ) { open -> if (open) 0f else (if (transformOrigin.pivotFractionY >= 0.5f) 8f else -8f) }

    val liftY by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 260, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 200, easing = FastOutLinearInEasing)
        },
        label = "lg_lift_y"
    ) { open -> if (open) 0f else (if (transformOrigin.pivotFractionY >= 0.5f) liftOffsetDp else -liftOffsetDp) }

    val morphPath = remember { Path() }

    Box(
        modifier = modifier
            .graphicsLayer {
                translationY = liftY * density
            }
            .drawWithContent {
                val safeShellAlpha = shellAlpha.coerceIn(0f, 1f)
                if (safeShellAlpha <= 0.005f || size.width <= 1f || size.height <= 1f) {
                    return@drawWithContent
                }

                val seedPx = seedSize.toPx().coerceAtMost(minOf(size.width, size.height))
                val targetRadiusPx = targetCornerRadius.toPx().coerceAtMost(minOf(size.width, size.height) * 0.5f)
                val anchorX = size.width * transformOrigin.pivotFractionX
                val anchorY = size.height * transformOrigin.pivotFractionY

                val startLeft = (anchorX - seedPx * 0.5f).coerceIn(0f, (size.width - seedPx).coerceAtLeast(0f))
                val startRight = startLeft + seedPx
                val startTop = (anchorY - seedPx * 0.5f).coerceIn(0f, (size.height - seedPx).coerceAtLeast(0f))
                val startBottom = startTop + seedPx

                val curLeft = startLeft + (0f - startLeft) * widthProgress
                val curRight = startRight + (size.width - startRight) * widthProgress
                val curTop = startTop + (0f - startTop) * heightProgress
                val curBottom = startBottom + (size.height - startBottom) * heightProgress

                val finalLeft = minOf(curLeft, curRight - 4f)
                val finalRight = maxOf(curRight, finalLeft + seedPx * 0.5f)
                val finalTop = minOf(curTop, curBottom - 4f)
                val finalBottom = maxOf(curBottom, finalTop + seedPx * 0.5f)
                val curW = finalRight - finalLeft
                val curH = finalBottom - finalTop

                val maxRadius = minOf(curW, curH) * 0.5f
                val cornerBase = seedPx * 0.5f + (targetRadiusPx - seedPx * 0.5f) * cornerMorph.coerceIn(0f, 1f)
                val radiusPx = cornerBase.coerceIn(targetRadiusPx.coerceAtMost(maxRadius), maxRadius)

                morphPath.reset()
                morphPath.addRoundRect(
                    RoundRect(
                        left = finalLeft,
                        top = finalTop,
                        right = finalRight,
                        bottom = finalBottom,
                        cornerRadius = CornerRadius(radiusPx, radiusPx)
                    )
                )

                drawPath(
                    path = morphPath,
                    color = DefaultGlassHaloSoft.copy(alpha = DefaultGlassHaloSoft.alpha * safeShellAlpha),
                    style = Stroke(width = 10.dp.toPx())
                )
                drawPath(
                    path = morphPath,
                    color = DefaultGlassHaloDark.copy(alpha = DefaultGlassHaloDark.alpha * safeShellAlpha),
                    style = Stroke(width = 4.dp.toPx())
                )

                val avgProgress = ((widthProgress + heightProgress) * 0.5f).coerceIn(0f, 1f)
                val motionSheen = sin(avgProgress * PI).toFloat().coerceIn(0f, 1f)
                val rimBoost = glassConfig.rimIntensity

                clipPath(morphPath) {
                    drawRect(
                        color = DefaultGlassBase.copy(alpha = glassConfig.glassAlpha.coerceIn(0.96f, 0.99f) * safeShellAlpha),
                        topLeft = Offset(finalLeft, finalTop),
                        size = Size(curW, curH)
                    )
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = (0.045f + 0.07f * motionSheen) * rimBoost * safeShellAlpha),
                                Color.White.copy(alpha = 0.01f * safeShellAlpha),
                                glassConfig.tintColor.copy(alpha = (0.045f + 0.06f * motionSheen) * rimBoost * safeShellAlpha)
                            ),
                            start = Offset(finalLeft, finalTop),
                            end = Offset(finalRight, finalBottom)
                        ),
                        topLeft = Offset(finalLeft, finalTop),
                        size = Size(curW, curH)
                    )
                    if (contentAlpha > 0.01f) {
                        this@drawWithContent.drawContent()
                    }
                }

                drawPath(
                    path = morphPath,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = (0.22f + 0.22f * motionSheen) * rimBoost * safeShellAlpha),
                            Color.White.copy(alpha = (0.09f + 0.07f * motionSheen) * rimBoost * safeShellAlpha),
                            ClotubeStudioTokens.SoftIce.copy(alpha = (0.14f + 0.18f * motionSheen) * rimBoost * safeShellAlpha)
                        ),
                        start = Offset(finalLeft, finalTop),
                        end = Offset(finalRight, finalBottom)
                    ),
                    style = Stroke(width = (1.0f + 0.45f * motionSheen).dp.toPx())
                )
            }
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    alpha = contentAlpha.coerceIn(0f, 1f)
                    translationY = contentRiseY * density
                }
                .then(
                    if (visible && consumeClicksWhenVisible) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { }
                    } else {
                        Modifier
                    }
                ),
            content = content
        )
    }
}

/**
 * iOS 26/27 `GlassEffectTransition.materialize` equivalent:
 * Smooth frosted-glass scale + fade + upward settle with zero layout re-measurement.
 */
@Composable
fun LiquidGlassMaterializeContainer(
    visible: Boolean,
    modifier: Modifier = Modifier,
    initialScale: Float = 0.94f,
    riseOffsetDp: Float = 14f,
    animateOnMount: Boolean = false,
    transformOrigin: TransformOrigin = TransformOrigin.Center,
    content: @Composable BoxScope.() -> Unit
) {
    val transitionState = remember { MutableTransitionState(if (animateOnMount) false else visible) }
    transitionState.targetState = visible
    if (!transitionState.currentState && !transitionState.targetState) return

    BlockTabBarMinimize(active = true)

    val transition = rememberTransition(transitionState, label = "liquid_glass_materialize")
    val scale by transition.animateFloat(
        transitionSpec = {
            if (targetState) FluidMotionKit.Smooth
            else tween(durationMillis = 170, easing = FastOutLinearInEasing)
        },
        label = "materialize_scale"
    ) { open -> if (open) 1f else initialScale }

    val alpha by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 220, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 150, easing = FastOutLinearInEasing)
        },
        label = "materialize_alpha"
    ) { open -> if (open) 1f else 0f }

    val riseY by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 260, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 160, easing = FastOutLinearInEasing)
        },
        label = "materialize_rise"
    ) { open -> if (open) 0f else riseOffsetDp }

    Box(
        modifier = modifier.graphicsLayer {
            this.transformOrigin = transformOrigin
            scaleX = scale
            scaleY = scale
            translationY = riseY * density
            this.alpha = alpha.coerceIn(0f, 1f)
        },
        content = content
    )
}

/**
 * Cohesive translucent glass pill mirroring SwiftUI's `glassEffectUnion(id:namespace:)`.
 */
@Composable
fun LiquidGlassPill(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 999.dp,
    content: @Composable RowScope.() -> Unit
) {
    val glassConfig = LocalAmbientGlassConfig.current
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val rimBrush = remember(glassConfig.tintColor, glassConfig.rimIntensity) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.22f * glassConfig.rimIntensity),
                Color.White.copy(alpha = 0.06f * glassConfig.rimIntensity),
                glassConfig.tintColor.copy(alpha = 0.16f * glassConfig.rimIntensity)
            )
        )
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(DefaultGlassBase.copy(alpha = (glassConfig.glassAlpha * 0.68f).coerceIn(0.45f, 0.85f)))
            .border(width = 1.dp, brush = rimBrush, shape = shape),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * iOS `contentTransition(.numericText(countsDown:))` equivalent:
 * Rolls changed digits vertically with tabular numerals (`tnum`) so timers, countdowns,
 * subtitle scale %, and live stats never jitter horizontally.
 */
@Composable
fun NumericRollingText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    countsDown: Boolean = false
) {
    val baseStyle = remember(style, color, fontSize, fontWeight, fontFamily, letterSpacing) {
        style.copy(
            color = if (color != Color.Unspecified) color else style.color,
            fontSize = if (fontSize.isSpecified) fontSize else style.fontSize,
            fontWeight = fontWeight ?: style.fontWeight,
            fontFamily = fontFamily ?: style.fontFamily,
            letterSpacing = if (letterSpacing.isSpecified) letterSpacing else style.letterSpacing,
            fontFeatureSettings = "tnum"
        )
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (idx in text.indices) {
            val ch = text[idx]
            if (ch.isDigit()) {
                AnimatedContent(
                    targetState = ch,
                    transitionSpec = {
                        val direction = if (countsDown) 1 else -1
                        (slideInVertically(
                            initialOffsetY = { h -> direction * h },
                            animationSpec = tween(durationMillis = 190, easing = FluidMotionKit.CinemaDecel)
                        ) + fadeIn(tween(150))) togetherWith (slideOutVertically(
                            targetOffsetY = { h -> -direction * h },
                            animationSpec = tween(durationMillis = 160, easing = FastOutLinearInEasing)
                        ) + fadeOut(tween(110))) using SizeTransform(clip = false)
                    },
                    label = "num_roll_$idx"
                ) { digit ->
                    Text(
                        text = digit.toString(),
                        style = baseStyle,
                        maxLines = 1
                    )
                }
            } else {
                Text(
                    text = ch.toString(),
                    style = baseStyle,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * iOS `.symbolEffect(.bounce)` discrete GPU pulse on trigger change (zero layout re-measurement).
 */
fun Modifier.symbolBounce(
    trigger: Int,
    peakScale: Float = 1.24f,
    durationMs: Int = 340
): Modifier = composed {
    val scaleAnim = remember { Animatable(1f) }
    LaunchedEffect(trigger) {
        if (trigger > 0) {
            scaleAnim.snapTo(1f)
            scaleAnim.animateTo(
                targetValue = 1f,
                animationSpec = keyframes {
                    durationMillis = durationMs
                    1f at 0
                    peakScale at (durationMs * 0.30f).toInt() using FluidMotionKit.CinemaDecel
                    0.93f at (durationMs * 0.65f).toInt()
                    1f at durationMs
                }
            )
        }
    }
    this.graphicsLayer {
        transformOrigin = TransformOrigin.Center
        scaleX = scaleAnim.value
        scaleY = scaleAnim.value
    }
}

/**
 * iOS `.symbolEffect(.rotate)` focus-gated rotation replacement for unbounded `rememberInfiniteTransition`.
 * Pauses automatically when the window loses focus or [active] turns false.
 */
@Composable
fun rememberFocusGatedRotation(
    active: Boolean,
    periodMs: Int = 900
): Float {
    val rotation = remember { Animatable(0f) }
    LaunchedEffect(active, AppLifecycleManager.isAppActive) {
        if (active && AppLifecycleManager.isAppActive) {
            while (isActive && AppLifecycleManager.isAppActive) {
                rotation.snapTo(rotation.value % 360f)
                rotation.animateTo(
                    targetValue = (rotation.value % 360f) + 360f,
                    animationSpec = tween(durationMillis = periodMs, easing = LinearEasing)
                )
            }
        } else if (!active) {
            rotation.snapTo(0f)
        }
    }
    return rotation.value
}

/**
 * iOS `keyframeAnimator` helper for seek/badge pop + directional nudge + fade.
 */
@Composable
fun rememberKeyframeBadgeState(
    trigger: Int,
    directionSign: Float,
    nudgeDp: Float = 14f,
    durationMs: Int = 560
): Triple<Float, Float, Float> {
    val scale = remember { Animatable(1f) }
    val offsetX = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }

    LaunchedEffect(trigger) {
        if (trigger > 0) {
            launch {
                scale.snapTo(0.80f)
                scale.animateTo(
                    targetValue = 1f,
                    animationSpec = keyframes {
                        durationMillis = durationMs
                        0.80f at 0
                        1.14f at 110 using FluidMotionKit.CinemaDecel
                        1.0f at 260
                        0.95f at durationMs
                    }
                )
            }
            launch {
                offsetX.snapTo(0f)
                offsetX.animateTo(
                    targetValue = 0f,
                    animationSpec = keyframes {
                        durationMillis = durationMs
                        0f at 0
                        (directionSign * nudgeDp) at 130 using FluidMotionKit.CinemaDecel
                        (directionSign * nudgeDp * 0.35f) at 360
                        0f at durationMs
                    }
                )
            }
            launch {
                alpha.snapTo(0f)
                alpha.animateTo(
                    targetValue = 0f,
                    animationSpec = keyframes {
                        durationMillis = durationMs
                        0f at 0
                        1f at 90
                        1f at 380
                        0f at durationMs
                    }
                )
            }
        } else {
            delay(0L)
        }
    }

    return Triple(scale.value, offsetX.value, alpha.value)
}

/**
 * iOS `phaseAnimator` staggered reveal entrance for modal/pause metadata rows.
 */
@Composable
fun PhasedRevealRow(
    visible: Boolean,
    phaseIndex: Int,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val alpha = remember { Animatable(0f) }
    val translateY = remember { Animatable(14f) }

    LaunchedEffect(visible) {
        if (visible) {
            val stagger = (phaseIndex * 55L).coerceAtMost(280L)
            delay(stagger)
            launch {
                alpha.animateTo(1f, tween(durationMillis = 320, easing = FluidMotionKit.CinemaDecel))
            }
            launch {
                translateY.animateTo(0f, FluidMotionKit.Smooth)
            }
        } else {
            alpha.animateTo(0f, tween(durationMillis = 120, easing = FastOutLinearInEasing))
            translateY.snapTo(12f)
        }
    }

    Box(
        modifier = modifier.graphicsLayer {
            this.alpha = alpha.value.coerceIn(0f, 1f)
            translationY = translateY.value * density
        },
        content = content
    )
}

/**
 * iOS `scrollTransition` equivalent for Compose `LazyColumn` / `LazyRow`:
 * Reads `listState.layoutInfo` inside `graphicsLayer` so scale/alpha/parallax animate smoothly
 * with zero layout re-measurement and zero recomposition per scroll pixel.
 */
fun Modifier.scrollTransitionItem(
    listState: LazyListState,
    itemKey: Any,
    minScale: Float = 0.96f,
    minAlpha: Float = 0.72f,
    maxParallaxDp: Float = 10f
): Modifier = this.graphicsLayer {
    val info = listState.layoutInfo
    val viewportStart = info.viewportStartOffset.toFloat()
    val viewportEnd = info.viewportEndOffset.toFloat()
    val viewportHeight = (viewportEnd - viewportStart).coerceAtLeast(1f)
    val item = info.visibleItemsInfo.firstOrNull { it.key == itemKey }
    if (item != null) {
        val itemStart = item.offset.toFloat()
        val itemEnd = itemStart + item.size.toFloat()
        // Distance beyond viewport edge mapped to 0..1 (0 = cleanly inside viewport)
        val exitTop = ((viewportStart - itemStart) / item.size.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        val enterBottom = ((itemEnd - viewportEnd) / item.size.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        val edgeFraction = maxOf(exitTop * 0.55f, enterBottom * 0.75f).coerceIn(0f, 1f)

        val s = 1f - (1f - minScale) * edgeFraction
        scaleX = s
        scaleY = s
        alpha = 1f - (1f - minAlpha) * edgeFraction
        val centerBias = (((itemStart + itemEnd) * 0.5f - (viewportStart + viewportEnd) * 0.5f) / viewportHeight).coerceIn(-0.6f, 0.6f)
        translationY = centerBias * maxParallaxDp * density
    }
}

/**
 * iOS `tabBarMinimizeBehavior` equivalent tracking scroll deltas into a smooth 0f..1f fraction.
 * 0f = fully expanded top chrome, 1f = condensed frosted Liquid Glass header.
 */
@Stable
class TabBarMinimizeState(private val collapseDistancePx: Float = 120f) {
    var fraction by mutableFloatStateOf(0f)
        private set

    var enabled by mutableStateOf(true)
    private var overlayBlockerCount by mutableIntStateOf(0)

    fun reset() {
        fraction = 0f
    }

    fun pushOverlayBlocker() {
        overlayBlockerCount++
    }

    fun popOverlayBlocker() {
        if (overlayBlockerCount > 0) {
            overlayBlockerCount--
        }
    }

    val nestedScrollConnection = object : NestedScrollConnection {
        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource
        ): Offset {
            if (!enabled || overlayBlockerCount > 0) return Offset.Zero
            val deltaY = consumed.y
            if (deltaY != 0f) {
                fraction = (fraction - (deltaY / collapseDistancePx)).coerceIn(0f, 1f)
            }
            return Offset.Zero
        }
    }
}

val LocalTabBarMinimizeState = compositionLocalOf<TabBarMinimizeState?> { null }

/**
 * Registers an active popup/overlay/sheet blocker so nested scrolling inside it
 * never modifies the top bar's scroll-minimize state.
 */
@Composable
fun BlockTabBarMinimize(active: Boolean = true) {
    val state = LocalTabBarMinimizeState.current
    DisposableEffect(state, active) {
        if (active) {
            state?.pushOverlayBlocker()
        }
        onDispose {
            if (active) {
                state?.popOverlayBlocker()
            }
        }
    }
}

@Composable
fun rememberTabBarMinimizeState(collapseDistanceDp: Float = 96f): TabBarMinimizeState {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val distPx = remember(density, collapseDistanceDp) { collapseDistanceDp * density.density }
    return remember(distPx) { TabBarMinimizeState(distPx.coerceAtLeast(32f)) }
}

/**
 * iOS `presentationDetents` draggable modal sheet container with a grab handle,
 * medium/large detent snap points, and swipe-down-to-dismiss using `InteractiveSpring`.
 */
@Composable
fun DetentSheetContainer(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    mediumDetentOffsetDp: Float = 36f,
    dismissThresholdDp: Float = 110f,
    content: @Composable BoxScope.() -> Unit
) {
    BlockTabBarMinimize(active = true)
    val scope = rememberCoroutineScope()
    val offsetY = remember { Animatable(0f) }
    var isLargeDetent by remember { mutableStateOf(true) }

    Column(
        modifier = modifier.graphicsLayer {
            translationY = offsetY.value * density
        },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Grab Handle (drag down to step to medium detent or dismiss; drag up to snap to large detent)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .pointerInput(Unit) {
                    var totalDragDp = 0f
                    detectVerticalDragGestures(
                        onDragStart = { totalDragDp = 0f },
                        onDragCancel = {
                            scope.launch {
                                val target = if (isLargeDetent) 0f else mediumDetentOffsetDp
                                offsetY.animateTo(target, FluidMotionKit.InteractiveSpring)
                            }
                        },
                        onDragEnd = {
                            scope.launch {
                                when {
                                    totalDragDp > dismissThresholdDp -> {
                                        offsetY.animateTo(dismissThresholdDp + 90f, tween(170, easing = FastOutLinearInEasing))
                                        onDismiss()
                                    }
                                    totalDragDp > mediumDetentOffsetDp * 0.65f -> {
                                        isLargeDetent = false
                                        offsetY.animateTo(mediumDetentOffsetDp, FluidMotionKit.InteractiveSpring)
                                    }
                                    else -> {
                                        isLargeDetent = true
                                        offsetY.animateTo(0f, FluidMotionKit.InteractiveSpring)
                                    }
                                }
                            }
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            val deltaDp = dragAmount / density
                            totalDragDp += deltaDp
                            scope.launch {
                                val next = (offsetY.value + deltaDp).coerceIn(-14f, dismissThresholdDp + 80f)
                                offsetY.snapTo(next)
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Spacer(
                modifier = Modifier
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0x55FFFFFF))
            )
        }
        Box(content = content)
    }
}
