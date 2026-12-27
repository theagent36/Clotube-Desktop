package com.clotube.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.data.DesktopContinueWatchingSnapshotStore
import com.clotube.desktop.data.DesktopProfileManager
import com.clotube.desktop.image.ArtworkProvenance
import com.clotube.desktop.image.DesktopCanonicalImageCache
import com.clotube.desktop.media.LibMpvLoader
import com.clotube.desktop.media.MpvWarmupManager
import com.clotube.desktop.media.VideoEngineType
import com.clotube.desktop.media.VlcWarmupManager
import com.clotube.desktop.ui.components.ClotubeGlyphIcon
import com.clotube.desktop.ui.components.PacedLoadingSpinner
import com.clotube.desktop.ui.motion.FluidMotionKit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun DesktopBootScreen(
    onBootComplete: () -> Unit
) {
    val currentOnBootComplete by rememberUpdatedState(onBootComplete)

    // Stage Animators
    val auraRadius = remember { Animatable(0f) }
    val auraAlpha = remember { Animatable(0f) }
    val rippleScale = remember { Animatable(0.2f) }
    val rippleAlpha = remember { Animatable(0f) }

    val iconScale = remember { Animatable(0.6f) }
    val iconAlpha = remember { Animatable(0f) }

    val streakWidth = remember { Animatable(0f) }
    val textAlpha = remember { Animatable(0f) }
    val letterSpacingAnim = remember { Animatable(14f) }

    var showFirstBootSetup by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // Non-blocking fire-and-forget pre-warm of Continue Watching thumbnails into RAM
        launch(Dispatchers.IO) {
            try {
                val activeEmail = DesktopProfileManager.getActiveEmail()
                    ?.takeIf { it.isNotBlank() }
                    ?: DesktopProfileManager.listSavedProfiles().firstOrNull()?.email?.takeIf { it.isNotBlank() }
                if (!activeEmail.isNullOrBlank()) {
                    val heroSnap = DesktopContinueWatchingSnapshotStore.readSnapshot(activeEmail)
                    val shelfSnap = DesktopContinueWatchingSnapshotStore.readShelfSnapshot(activeEmail)

                    val targets = mutableListOf<Triple<String, String, String?>>()
                    if (heroSnap != null && !heroSnap.confirmedEmpty && heroSnap.mediaId.isNotBlank()) {
                        val heroKey = DesktopCanonicalImageCache.heroKey(heroSnap.mediaId)
                        val heroUrl = heroSnap.canonicalArtworkUrl.trim()
                        if (DesktopCanonicalImageCache.classifyProvenance(heroUrl) == ArtworkProvenance.OFFICIAL_CATALOG) {
                            targets.add(Triple(heroKey, heroUrl, null))
                        } else {
                            DesktopCanonicalImageCache.getCachedOrDiskBitmapSync(heroKey)
                        }
                    }

                    val shelfItems = shelfSnap?.items.orEmpty()
                    var warmedCount = 0
                    for (item in shelfItems) {
                        if (warmedCount >= 6) break
                        if (item.mediaId.isBlank()) continue
                        val primaryUrl = item.thumbnailUrl.trim()
                        val fallbackUrl = item.fallbackThumbnailUrl.trim()
                        val officialUrl = when {
                            DesktopCanonicalImageCache.classifyProvenance(primaryUrl) == ArtworkProvenance.OFFICIAL_CATALOG -> primaryUrl
                            DesktopCanonicalImageCache.classifyProvenance(fallbackUrl) == ArtworkProvenance.OFFICIAL_CATALOG -> fallbackUrl
                            else -> ""
                        }
                        val heroKey = DesktopCanonicalImageCache.heroKey(item.mediaId)
                        if (officialUrl.isNotBlank()) {
                            val safeFallback = fallbackUrl.takeIf {
                                it.isNotBlank() &&
                                    it != officialUrl &&
                                    DesktopCanonicalImageCache.classifyProvenance(it) == ArtworkProvenance.OFFICIAL_CATALOG
                            }
                            targets.add(Triple(heroKey, officialUrl, safeFallback))
                            warmedCount++
                        } else {
                            DesktopCanonicalImageCache.getCachedOrDiskBitmapSync(heroKey)
                        }
                    }

                    // Pass 1: Pre-decode already-cached disk images into RAM immediately
                    for ((key, url, _) in targets) {
                        DesktopCanonicalImageCache.getCachedOrDiskBitmapSync(key, url)
                    }
                    // Pass 2: Fetch & decode any official artwork not yet on disk
                    for ((key, url, fb) in targets) {
                        if (DesktopCanonicalImageCache.getCachedBitmap(key) == null) {
                            DesktopCanonicalImageCache.loadOrGet(
                                canonicalKey = key,
                                candidateUrl = url,
                                fallbackUrl = fb
                            )
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }

        // Initial black pause
        delay(150L)

        // Phase 1: Radial aura expansion + shockwave pulse
        launch {
            auraAlpha.animateTo(0.65f, tween(400, easing = LinearEasing))
            auraAlpha.animateTo(0.35f, tween(1000, easing = FastOutSlowInEasing))
        }
        launch {
            auraRadius.animateTo(280f, tween(1200, easing = FastOutSlowInEasing))
        }

        launch {
            rippleAlpha.snapTo(0.85f)
            launch {
                rippleScale.animateTo(
                    targetValue = 2.4f,
                    animationSpec = tween(750, easing = CubicBezierEasing(0.1f, 0.8f, 0.3f, 1f))
                )
            }
            rippleAlpha.animateTo(0f, tween(750, easing = FastOutSlowInEasing))
        }

        // Phase 2: 3D Glyph zooms into focus
        delay(120L)
        launch {
            iconAlpha.animateTo(1f, tween(350))
        }
        iconScale.animateTo(
            targetValue = 1.0f,
            animationSpec = FluidMotionKit.SilkSpring
        )

        // Phase 3: Anamorphic Light Streak & Cinematic Typography Tracking
        delay(80L)
        launch {
            streakWidth.animateTo(1f, tween(500, easing = FastOutSlowInEasing))
        }
        launch {
            textAlpha.animateTo(1f, tween(450))
        }
        letterSpacingAnim.animateTo(4.5f, tween(600, easing = FastOutSlowInEasing))

        // Phase 4: Hold cinema lockup
        delay(550L)

        // Phase 5: Keep spinner visible until active engine binaries and checks are verified
        val useMpvWarmup = DesktopAppSettings.state.videoEngine == VideoEngineType.LIBMPV && LibMpvLoader.isAvailable()
        val needsSetup = if (useMpvWarmup) {
            MpvWarmupManager.needsFirstBootSetup()
        } else {
            VlcWarmupManager.needsFirstBootSetup()
        }
        if (needsSetup) {
            showFirstBootSetup = true
            val shownAt = System.currentTimeMillis()

            // Yield so the spinner renders on screen before starting the warm-up & engine probe
            delay(150L)

            if (useMpvWarmup) {
                MpvWarmupManager.ensureWarmedUpAndVerified()
            } else {
                VlcWarmupManager.ensureWarmedUpAndVerified()
            }

            // Hold slightly after verification finishes so the transition feels smooth and complete
            val elapsed = System.currentTimeMillis() - shownAt
            if (elapsed < 1600L) {
                delay(1600L - elapsed)
            } else {
                delay(300L)
            }
        }

        currentOnBootComplete()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF000000)),
        contentAlignment = Alignment.Center
    ) {
        // 1. Skia GPU Aura & Shockwave Ripple Layer
        Canvas(modifier = Modifier.fillMaxSize()) {
            val centerOffset = Offset(size.width / 2f, size.height / 2f)

            if (auraAlpha.value > 0f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to Color(0xFF00E5FF).copy(alpha = auraAlpha.value),
                            0.45f to Color(0xFF1D4ED8).copy(alpha = auraAlpha.value * 0.5f),
                            1.0f to Color.Transparent
                        ),
                        center = centerOffset,
                        radius = auraRadius.value.dp.toPx()
                    ),
                    center = centerOffset,
                    radius = auraRadius.value.dp.toPx()
                )
            }

            if (rippleAlpha.value > 0f) {
                val baseRadius = 56.dp.toPx()
                drawCircle(
                    color = Color(0xFF00E5FF).copy(alpha = rippleAlpha.value),
                    radius = baseRadius * rippleScale.value,
                    center = centerOffset,
                    style = Stroke(width = 1.8.dp.toPx())
                )
            }
        }

        // 2. Central Brand Identity Column
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            ClotubeGlyphIcon(
                size = 110.dp,
                modifier = Modifier.graphicsLayer {
                    scaleX = iconScale.value
                    scaleY = iconScale.value
                    alpha = iconAlpha.value
                }
            )

            Spacer(modifier = Modifier.height(18.dp))

            Box(
                modifier = Modifier
                    .size(width = 240.dp, height = 1.5.dp)
                    .graphicsLayer { scaleX = streakWidth.value.coerceIn(0f, 1f) }
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color(0xFF00E5FF),
                                Color(0xFF38BDF8),
                                Color(0xFF00E5FF),
                                Color.Transparent
                            )
                        )
                    )
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "CLOTUBE",
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.SansSerif,
                letterSpacing = letterSpacingAnim.value.sp,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha.value
                }
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "DIRECT CLOUD CINEMA",
                color = Color(0xFF94A3B8),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 3.sp,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha.value * 0.75f
                }
            )

            // 3. First-Boot Setup Spinner & Status Message Below App Logo
            AnimatedVisibility(
                visible = showFirstBootSetup,
                enter = fadeIn(animationSpec = tween(350)) + expandVertically(animationSpec = tween(350)),
                exit = fadeOut(animationSpec = tween(200))
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(top = 32.dp)
                ) {
                    PacedLoadingSpinner(
                        color = Color(0xFF00E5FF),
                        strokeWidth = 3.dp,
                        size = 30.dp
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = "Setting up. First time boot takes some time",
                        color = Color(0xFFCBD5E1),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.SansSerif,
                        letterSpacing = 0.3.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}