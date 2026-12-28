package com.clotube.desktop.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint as ComposePaint
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.clotube.desktop.lifecycle.AppLifecycleManager
import com.clotube.desktop.media.VideoPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color as SkiaColor
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Shared Compose state holding the single monotonically smoothed ambient light texture.
 */
object LiveAmbientBackdropState {
    var currentBitmap by mutableStateOf<ImageBitmap?>(null)
    var viewportBoundsInRoot by mutableStateOf<Rect?>(null)
    var isEnabled by mutableStateOf(false)
    var averageColor by mutableStateOf(Color(0xFF5B9BF8))
    var averageLuminance by mutableFloatStateOf(0.18f)

    fun clear() {
        isEnabled = false
        viewportBoundsInRoot = null
        currentBitmap = null
        averageColor = Color(0xFF5B9BF8)
        averageLuminance = 0.18f
    }
}

private const val SAMPLE_W = 24
private const val SAMPLE_H = 14
private const val PIXEL_COUNT = SAMPLE_W * SAMPLE_H
private const val BLUR_W = 160
private const val BLUR_H = 110
private const val FRAME_SAMPLE_INTERVAL_MS = 400L
private const val EMA_TICK_MS = 66L
private const val EMA_STEP_ALPHA = 0.07f
private const val NOISE_DEADBAND = 0.015f

private val SampleDstRect = SkiaRect.makeWH(SAMPLE_W.toFloat(), SAMPLE_H.toFloat())
private val FullBlurRect = SkiaRect.makeWH(BLUR_W.toFloat(), BLUR_H.toFloat())
private val EmaPixelInfo = ImageInfo(SAMPLE_W, SAMPLE_H, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
private val BlurPixelInfo = ImageInfo(BLUR_W, BLUR_H, ColorType.BGRA_8888, ColorAlphaType.PREMUL)

private class MonotonicEmaAmbientResources {
    val sampleSurface: Surface = Surface.makeRasterN32Premul(SAMPLE_W, SAMPLE_H)
    val blurSurface: Surface = Surface.makeRasterN32Premul(BLUR_W, BLUR_H)
    val sampleReadBitmap: Bitmap = Bitmap().apply { allocPixels(EmaPixelInfo) }
    val emaBitmap: Bitmap = Bitmap().apply { allocPixels(EmaPixelInfo) }
    // Double-buffered output bitmaps eliminate per-tick Image/ImageBitmap snapshot allocations.
    // Intentionally left for Skiko Cleaner on dispose so 380ms overlay fade-out never draws a closed bitmap.
    private val blurBitmapA: Bitmap = Bitmap().apply { allocPixels(BlurPixelInfo) }
    private val blurBitmapB: Bitmap = Bitmap().apply { allocPixels(BlurPixelInfo) }
    private val composeBlurA: ImageBitmap = blurBitmapA.asComposeImageBitmap()
    private val composeBlurB: ImageBitmap = blurBitmapB.asComposeImageBitmap()
    private var useBlurA: Boolean = true
    val emaBytes: ByteArray = ByteArray(PIXEL_COUNT * 4)
    val targetRgb: FloatArray = FloatArray(PIXEL_COUNT * 3)
    val emaStage1: FloatArray = FloatArray(PIXEL_COUNT * 3)
    val emaStage2: FloatArray = FloatArray(PIXEL_COUNT * 3)

    val blurPaint: SkiaPaint = SkiaPaint().apply {
        isAntiAlias = true
        imageFilter = ImageFilter.makeBlur(28f, 28f, FilterTileMode.CLAMP)
    }

    fun readNextBlurFrame(surface: Surface): ImageBitmap? {
        val targetBmp = if (useBlurA) blurBitmapA else blurBitmapB
        val targetCompose = if (useBlurA) composeBlurA else composeBlurB
        return if (surface.readPixels(targetBmp, 0, 0)) {
            targetBmp.notifyPixelsChanged()
            useBlurA = !useBlurA
            targetCompose
        } else {
            null
        }
    }

    fun close() {
        try { blurPaint.close() } catch (_: Throwable) {}
        try { emaBitmap.close() } catch (_: Throwable) {}
        try { sampleReadBitmap.close() } catch (_: Throwable) {}
        try { blurSurface.close() } catch (_: Throwable) {}
        try { sampleSurface.close() } catch (_: Throwable) {}
    }
}

/**
 * Samples live video frames every 400ms into a 24x14 grid with a 0.015f compression-noise deadband,
 * advances a two-stage 32-bit float EMA at ~24 FPS (42ms ticks, stepAlpha = 0.045f), blurs to
 * 160x110, and publishes a single monotonically updated texture with zero crossfade midpoint dip.
 */
@Composable
fun LiveVideoAmbientProducer(
    player: VideoPlayer?,
    viewportBoundsInRoot: Rect?,
    enabled: Boolean
) {
    LiveAmbientBackdropState.isEnabled = enabled
    LiveAmbientBackdropState.viewportBoundsInRoot = if (enabled) viewportBoundsInRoot else null

    var isSeeded by remember(player) { mutableStateOf(false) }
    var hasTarget by remember(player) { mutableStateOf(false) }
    var lastSampleAtMs by remember(player) { mutableStateOf(0L) }
    val resources = remember { MonotonicEmaAmbientResources() }

    DisposableEffect(Unit) {
        onDispose {
            LiveAmbientBackdropState.clear()
            resources.close()
        }
    }

    val isAppActive = AppLifecycleManager.isAppActive

    LaunchedEffect(player, enabled, player?.isPlaying, isAppActive) {
        if (!enabled) {
            isSeeded = false
            hasTarget = false
            lastSampleAtMs = 0L
            LiveAmbientBackdropState.clear()
            return@LaunchedEffect
        }
        if (player == null || !isAppActive) {
            return@LaunchedEffect
        }

        val sampleSurface = resources.sampleSurface
        val blurSurface = resources.blurSurface
        val sampleReadBitmap = resources.sampleReadBitmap
        val emaBitmap = resources.emaBitmap
        val emaBytes = resources.emaBytes
        val targetRgb = resources.targetRgb
        val emaStage1 = resources.emaStage1
        val emaStage2 = resources.emaStage2
        val blurPaint = resources.blurPaint

        while (isActive && enabled && AppLifecycleManager.isAppActive) {
            val now = System.currentTimeMillis()

            // 1. Sample player frame at most once every 400ms
            if ((now - lastSampleAtMs) >= FRAME_SAMPLE_INTERVAL_MS || !hasTarget) {
                val frame = player.sampleAmbientFrame(SAMPLE_W, SAMPLE_H)
                if (frame != null && player.isFirstFrameRendered) {
                    try {
                        val srcBitmap = frame.asSkiaBitmap()
                        Image.makeFromBitmap(srcBitmap).use { srcImage ->
                            val srcRect = SkiaRect.makeWH(srcImage.width.toFloat(), srcImage.height.toFloat())
                            sampleSurface.canvas.clear(SkiaColor.TRANSPARENT)
                            sampleSurface.canvas.drawImageRect(
                                srcImage,
                                srcRect,
                                SampleDstRect,
                                SamplingMode.LINEAR,
                                null,
                                true
                            )
                        }

                        val readOk = sampleSurface.makeImageSnapshot().use { snapshot ->
                            snapshot.readPixels(sampleReadBitmap, 0, 0)
                        }

                        if (readOk) {
                            for (y in 0 until SAMPLE_H) {
                                val rowOffset = y * SAMPLE_W
                                for (x in 0 until SAMPLE_W) {
                                    val floatIdx = (rowOffset + x) * 3
                                    val argb = sampleReadBitmap.getColor(x, y)
                                    val r = ((argb ushr 16) and 0xFF) / 255f
                                    val g = ((argb ushr 8) and 0xFF) / 255f
                                    val b = (argb and 0xFF) / 255f

                                    val lum = (0.2126f * r) + (0.7152f * g) + (0.0722f * b)
                                    val targetLum = (lum / (1f + lum * 0.55f)) * 0.92f
                                    val lumScale = if (lum > 1e-4f) targetLum / lum else 1f
                                    val compR = r * lumScale
                                    val compG = g * lumScale
                                    val compB = b * lumScale

                                    val satBoost = 1.40f
                                    val newR = (targetLum + (compR - targetLum) * satBoost).coerceIn(0f, 0.80f)
                                    val newG = (targetLum + (compG - targetLum) * satBoost).coerceIn(0f, 0.80f)
                                    val newB = (targetLum + (compB - targetLum) * satBoost).coerceIn(0f, 0.80f)

                                    if (!hasTarget || abs(newR - targetRgb[floatIdx]) >= NOISE_DEADBAND) {
                                        targetRgb[floatIdx] = newR
                                    }
                                    if (!hasTarget || abs(newG - targetRgb[floatIdx + 1]) >= NOISE_DEADBAND) {
                                        targetRgb[floatIdx + 1] = newG
                                    }
                                    if (!hasTarget || abs(newB - targetRgb[floatIdx + 2]) >= NOISE_DEADBAND) {
                                        targetRgb[floatIdx + 2] = newB
                                    }
                                }
                            }
                            hasTarget = true
                            lastSampleAtMs = now
                        }
                    } catch (_: Throwable) {
                    }
                }
            }

            // 2. Advance 32-bit float two-stage EMA monotonically every ~42ms tick
            if (hasTarget) {
                try {
                    if (!isSeeded) {
                        targetRgb.copyInto(emaStage1)
                        targetRgb.copyInto(emaStage2)
                        isSeeded = true
                    } else {
                        for (i in 0 until (PIXEL_COUNT * 3)) {
                            emaStage1[i] += EMA_STEP_ALPHA * (targetRgb[i] - emaStage1[i])
                            emaStage2[i] += EMA_STEP_ALPHA * (emaStage1[i] - emaStage2[i])
                        }
                    }

                    var sumR = 0f
                    var sumG = 0f
                    var sumB = 0f
                    for (p in 0 until PIXEL_COUNT) {
                        val floatIdx = p * 3
                        val byteIdx = p * 4
                        val r = emaStage2[floatIdx].coerceIn(0f, 1f)
                        val g = emaStage2[floatIdx + 1].coerceIn(0f, 1f)
                        val b = emaStage2[floatIdx + 2].coerceIn(0f, 1f)
                        sumR += r
                        sumG += g
                        sumB += b
                        // BGRA_8888 pixel layout
                        emaBytes[byteIdx] = (b * 255f + 0.5f).toInt().toByte()
                        emaBytes[byteIdx + 1] = (g * 255f + 0.5f).toInt().toByte()
                        emaBytes[byteIdx + 2] = (r * 255f + 0.5f).toInt().toByte()
                        emaBytes[byteIdx + 3] = 255.toByte()
                    }
                    val invCount = 1f / PIXEL_COUNT.toFloat()
                    val avgR = (sumR * invCount).coerceIn(0f, 1f)
                    val avgG = (sumG * invCount).coerceIn(0f, 1f)
                    val avgB = (sumB * invCount).coerceIn(0f, 1f)
                    val avgLum = (0.2126f * avgR + 0.7152f * avgG + 0.0722f * avgB).coerceIn(0f, 1f)
                    if (abs(avgLum - LiveAmbientBackdropState.averageLuminance) >= 0.02f) {
                        LiveAmbientBackdropState.averageLuminance = avgLum
                        LiveAmbientBackdropState.averageColor = Color(
                            red = avgR.coerceAtLeast(0.18f),
                            green = avgG.coerceAtLeast(0.22f),
                            blue = avgB.coerceAtLeast(0.35f),
                            alpha = 1f
                        )
                    }

                    emaBitmap.installPixels(EmaPixelInfo, emaBytes, SAMPLE_W * 4)

                    Image.makeFromBitmap(emaBitmap).use { emaImage ->
                        blurSurface.canvas.drawImageRect(
                            emaImage,
                            SampleDstRect,
                            FullBlurRect,
                            SamplingMode.LINEAR,
                            blurPaint,
                            true
                        )
                    }

                    resources.readNextBlurFrame(blurSurface)?.let { frameBmp ->
                        LiveAmbientBackdropState.currentBitmap = frameBmp
                    }
                } catch (_: Throwable) {
                }
            }

            delay(EMA_TICK_MS)
        }
    }
}

/**
 * Renders the single monotonically smoothed rectangular ambient glow at constant opacity behind
 * both the top bar and active player screen using 4-sided linear 8-stop smoothstep DstIn masks.
 */
@Composable
fun YouTubeAmbientWorkspaceOverlay(
    workspaceBoundsInRoot: Rect?,
    modifier: Modifier = Modifier
) {
    val isEnabled = LiveAmbientBackdropState.isEnabled
    val currentBitmap = LiveAmbientBackdropState.currentBitmap
    val viewportBounds = LiveAmbientBackdropState.viewportBoundsInRoot

    val hasTarget = isEnabled && currentBitmap != null && viewportBounds != null
    val masterAlpha by animateFloatAsState(
        targetValue = if (hasTarget) 1f else 0f,
        animationSpec = tween(durationMillis = 380),
        label = "ambient_workspace_master_alpha"
    )

    // Retain last rendered texture and bounds during the 380ms fade-out when toggling Ambient Mode OFF
    var cachedCurrentBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var cachedViewportBounds by remember { mutableStateOf<Rect?>(null) }

    if (hasTarget) {
        cachedCurrentBitmap = currentBitmap
        cachedViewportBounds = viewportBounds
    } else if (masterAlpha <= 0.001f) {
        cachedCurrentBitmap = null
        cachedViewportBounds = null
    }

    val renderCurrent = if (hasTarget) currentBitmap else cachedCurrentBitmap
    val renderViewport = if (hasTarget) viewportBounds else cachedViewportBounds

    if (masterAlpha <= 0.001f || renderCurrent == null || renderViewport == null || workspaceBoundsInRoot == null) {
        return
    }

    val layerPaint = remember { ComposePaint() }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = masterAlpha }
    ) {
        val localRect = renderViewport.translate(-workspaceBoundsInRoot.left, -workspaceBoundsInRoot.top)
        if (localRect.width <= 1f || localRect.height <= 1f) return@Canvas

        val bleedX = localRect.width * 0.24f
        val bleedTop = localRect.height * 0.46f
        val bleedBottom = localRect.height * 0.48f
        val glowBounds = Rect(
            left = localRect.left - bleedX,
            top = localRect.top - bleedTop,
            right = localRect.right + bleedX,
            bottom = localRect.bottom + bleedBottom
        )

        val dstOffset = IntOffset(glowBounds.left.roundToInt(), glowBounds.top.roundToInt())
        val dstSize = IntSize(
            glowBounds.width.roundToInt().coerceAtLeast(1),
            glowBounds.height.roundToInt().coerceAtLeast(1)
        )

        drawContext.canvas.saveLayer(Rect(Offset.Zero, size), layerPaint)
        try {
            drawImage(
                image = renderCurrent,
                dstOffset = dstOffset,
                dstSize = dstSize,
                alpha = 0.48f,
                filterQuality = FilterQuality.High
            )

            // 1. Top Edge Smoothstep Fade (bleeds smoothly across the top bar)
            val topFadeStart = glowBounds.top.coerceAtLeast(0f)
            val topFadeEnd = localRect.top.coerceAtLeast(topFadeStart + 1f)
            drawRect(
                brush = Brush.verticalGradient(
                    0.00f to Color.Transparent,
                    0.12f to Color.White.copy(alpha = 0.06f),
                    0.26f to Color.White.copy(alpha = 0.22f),
                    0.44f to Color.White.copy(alpha = 0.48f),
                    0.62f to Color.White.copy(alpha = 0.74f),
                    0.78f to Color.White.copy(alpha = 0.92f),
                    0.92f to Color.White.copy(alpha = 0.99f),
                    1.00f to Color.White,
                    startY = topFadeStart,
                    endY = topFadeEnd
                ),
                topLeft = Offset(0f, 0f),
                size = Size(size.width, topFadeEnd),
                blendMode = BlendMode.DstIn
            )

            // 2. Bottom Edge Smoothstep Fade (into open space below the player)
            val bottomFadeStart = localRect.bottom
            val bottomFadeEnd = glowBounds.bottom.coerceAtLeast(bottomFadeStart + 1f)
            if (bottomFadeStart < size.height) {
                drawRect(
                    brush = Brush.verticalGradient(
                        0.00f to Color.White,
                        0.08f to Color.White.copy(alpha = 0.99f),
                        0.22f to Color.White.copy(alpha = 0.92f),
                        0.38f to Color.White.copy(alpha = 0.74f),
                        0.56f to Color.White.copy(alpha = 0.48f),
                        0.74f to Color.White.copy(alpha = 0.22f),
                        0.88f to Color.White.copy(alpha = 0.06f),
                        1.00f to Color.Transparent,
                        startY = bottomFadeStart,
                        endY = bottomFadeEnd
                    ),
                    topLeft = Offset(0f, bottomFadeStart),
                    size = Size(size.width, (size.height - bottomFadeStart).coerceAtLeast(1f)),
                    blendMode = BlendMode.DstIn
                )
            }

            // 3. Left Edge Smoothstep Fade
            val leftFadeStart = glowBounds.left.coerceAtLeast(0f)
            val leftFadeEnd = localRect.left.coerceAtLeast(leftFadeStart + 1f)
            drawRect(
                brush = Brush.horizontalGradient(
                    0.00f to Color.Transparent,
                    0.12f to Color.White.copy(alpha = 0.06f),
                    0.26f to Color.White.copy(alpha = 0.22f),
                    0.44f to Color.White.copy(alpha = 0.48f),
                    0.62f to Color.White.copy(alpha = 0.74f),
                    0.78f to Color.White.copy(alpha = 0.92f),
                    0.92f to Color.White.copy(alpha = 0.99f),
                    1.00f to Color.White,
                    startX = leftFadeStart,
                    endX = leftFadeEnd
                ),
                topLeft = Offset(0f, 0f),
                size = Size(leftFadeEnd, size.height),
                blendMode = BlendMode.DstIn
            )

            // 4. Right Edge Smoothstep Fade
            val rightFadeStart = localRect.right
            val rightFadeEnd = glowBounds.right.coerceAtLeast(rightFadeStart + 1f)
            if (rightFadeStart < size.width) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        0.00f to Color.White,
                        0.08f to Color.White.copy(alpha = 0.99f),
                        0.22f to Color.White.copy(alpha = 0.92f),
                        0.38f to Color.White.copy(alpha = 0.74f),
                        0.56f to Color.White.copy(alpha = 0.48f),
                        0.74f to Color.White.copy(alpha = 0.22f),
                        0.88f to Color.White.copy(alpha = 0.06f),
                        1.00f to Color.Transparent,
                        startX = rightFadeStart,
                        endX = rightFadeEnd
                    ),
                    topLeft = Offset(rightFadeStart, 0f),
                    size = Size((size.width - rightFadeStart).coerceAtLeast(1f), size.height),
                    blendMode = BlendMode.DstIn
                )
            }
        } finally {
            drawContext.canvas.restore()
        }
    }
}

@Composable
fun AmbientModeIcon(
    tint: Color,
    modifier: Modifier = Modifier.size(20.dp)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.5f
        val strokePx = (minOf(w, h) * 0.095f).coerceAtLeast(1.5f)

        // 1. Center horizontal rounded screen outline
        val rectW = w * 0.62f
        val rectH = h * 0.42f
        val cornerR = minOf(w, h) * 0.11f
        drawRoundRect(
            color = tint,
            topLeft = Offset(cx - rectW * 0.5f, cy - rectH * 0.5f),
            size = Size(rectW, rectH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(cornerR, cornerR),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokePx)
        )

        // 2. Three top radiating rays (left diagonal, center vertical, right diagonal)
        val innerYOffset = rectH * 0.5f + strokePx * 1.45f
        val outerYOffset = innerYOffset + h * 0.11f
        val sideInnerX = rectW * 0.36f
        val sideOuterX = sideInnerX + w * 0.085f

        // Top-center vertical ray
        drawLine(
            color = tint,
            start = Offset(cx, cy - innerYOffset),
            end = Offset(cx, cy - outerYOffset),
            strokeWidth = strokePx,
            cap = androidx.compose.ui.graphics.StrokeCap.Round
        )
        // Top-left diagonal ray
        drawLine(
            color = tint,
            start = Offset(cx - sideInnerX, cy - innerYOffset * 0.96f),
            end = Offset(cx - sideOuterX, cy - outerYOffset * 0.94f),
            strokeWidth = strokePx,
            cap = androidx.compose.ui.graphics.StrokeCap.Round
        )
        // Top-right diagonal ray
        drawLine(
            color = tint,
            start = Offset(cx + sideInnerX, cy - innerYOffset * 0.96f),
            end = Offset(cx + sideOuterX, cy - outerYOffset * 0.94f),
            strokeWidth = strokePx,
            cap = androidx.compose.ui.graphics.StrokeCap.Round
        )

        // 3. Three bottom radiating rays (left diagonal, center vertical, right diagonal)
        // Bottom-center vertical ray
        drawLine(
            color = tint,
            start = Offset(cx, cy + innerYOffset),
            end = Offset(cx, cy + outerYOffset),
            strokeWidth = strokePx,
            cap = androidx.compose.ui.graphics.StrokeCap.Round
        )
        // Bottom-left diagonal ray
        drawLine(
            color = tint,
            start = Offset(cx - sideInnerX, cy + innerYOffset * 0.96f),
            end = Offset(cx - sideOuterX, cy + outerYOffset * 0.94f),
            strokeWidth = strokePx,
            cap = androidx.compose.ui.graphics.StrokeCap.Round
        )
        // Bottom-right diagonal ray
        drawLine(
            color = tint,
            start = Offset(cx + sideInnerX, cy + innerYOffset * 0.96f),
            end = Offset(cx + sideOuterX, cy + outerYOffset * 0.94f),
            strokeWidth = strokePx,
            cap = androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}
