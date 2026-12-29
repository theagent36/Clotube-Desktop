package com.clotube.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.data.DesktopTmdbKeyManager
import com.clotube.desktop.data.DesktopWatchHistorySync
import com.clotube.desktop.media.VideoEngineType
import com.clotube.desktop.ui.components.PacedLoadingSpinner
import com.clotube.desktop.ui.components.TmdbGlassPalette
import com.clotube.desktop.ui.components.TmdbPrimaryCobaltButton
import com.clotube.desktop.ui.components.TmdbSecondaryGlassButton
import com.clotube.desktop.ui.components.TmdbStatusPill
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.LiquidGlassPill
import com.clotube.desktop.ui.motion.LocalAmbientGlassConfig
import com.clotube.desktop.ui.motion.rememberFocusGatedRotation
import com.clotube.desktop.ui.motion.symbolBounce
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import com.clotube.desktop.update.DesktopUpdateManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Mirrors LiquidGlassMotionKit's live DefaultGlassBase / halo tokens so every
 * Settings surface shares the exact frosted-glass material without blur shaders.
 */
private object SettingsGlassPalette {
    val GlassBase = Color(0xFF101522)
    val HaloDark = Color(0x66000000)
    val HaloSoft = Color(0x33000000)
    val Divider = Color(0x12FFFFFF)
    val CobaltStart = Color(0xFF3877EE)
    val TrackFill = Color(0xFF0A0F1A)
    val DestructiveFill = Color(0x1CE11D48)
    val DestructiveHoverFill = Color(0x2EE11D48)
    val DestructiveBorder = Color(0x40FB7185)
    val DestructiveSolid = Color(0xCCE11D48)
    val DestructiveSolidHover = Color(0xE6E11D48)
    val DestructiveText = Color(0xFFFB7185)
    val EmeraldFill = Color(0x1610B981)
    val EmeraldBorder = Color(0x3810B981)
    val EmeraldText = Color(0xFF6EE7B7)
    val WarningAmber = Color(0xFFF59E0B)
    val WarningText = Color(0xFFFDE68A)
}

private val SlidingIndicatorSpring = spring<Float>(
    dampingRatio = 0.78f,
    stiffness = 420f
)

private class SlidingBoundsState {
    val itemRects = mutableStateMapOf<Int, Rect>()
}

private fun Modifier.settingsGlassSurface(
    cornerRadius: Dp = 16.dp,
    fillAlpha: Float = 0.72f,
    sheenTopAlpha: Float = 0.055f,
    sheenBottomAlpha: Float = 0.015f,
    rimTopAlpha: Float = 0.16f,
    rimMidAlpha: Float = 0.04f,
    rimBottomAlpha: Float = 0.10f,
    includeOuterHalo: Boolean = true,
    accentRimOverride: Brush? = null,
    borderWidth: Dp = 1.dp,
    tintBottomColor: Color = ClotubeStudioTokens.SoftIce
): Modifier = composed {
    val glassConfig = LocalAmbientGlassConfig.current
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val haloPath = remember { Path() }
    val effectiveFillAlpha = (glassConfig.glassAlpha * fillAlpha).coerceIn(0.45f, 0.98f)
    val rimBoost = glassConfig.rimIntensity

    val defaultRimBrush = remember(rimTopAlpha, rimMidAlpha, rimBottomAlpha, rimBoost) {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = (rimTopAlpha * rimBoost).coerceIn(0f, 1f)),
                Color.White.copy(alpha = (rimMidAlpha * rimBoost).coerceIn(0f, 1f)),
                ClotubeStudioTokens.SoftIce.copy(alpha = (rimBottomAlpha * rimBoost).coerceIn(0f, 1f))
            )
        )
    }

    val sheenBrush = remember(sheenTopAlpha, sheenBottomAlpha, rimBoost, tintBottomColor) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = (sheenTopAlpha * rimBoost).coerceIn(0f, 1f)),
                Color.Transparent,
                tintBottomColor.copy(alpha = (sheenBottomAlpha * rimBoost).coerceIn(0f, 1f))
            )
        )
    }

    this
        .then(
            if (includeOuterHalo) {
                Modifier.drawWithContent {
                    val rPx = cornerRadius.toPx().coerceAtMost(minOf(size.width, size.height) * 0.5f)
                    haloPath.reset()
                    haloPath.addRoundRect(
                        RoundRect(
                            left = 0f,
                            top = 0f,
                            right = size.width,
                            bottom = size.height,
                            cornerRadius = CornerRadius(rPx, rPx)
                        )
                    )
                    drawPath(
                        path = haloPath,
                        color = SettingsGlassPalette.HaloSoft,
                        style = Stroke(width = 8.dp.toPx())
                    )
                    drawPath(
                        path = haloPath,
                        color = SettingsGlassPalette.HaloDark,
                        style = Stroke(width = 3.dp.toPx())
                    )
                    drawContent()
                }
            } else {
                Modifier
            }
        )
        .clip(shape)
        .background(SettingsGlassPalette.GlassBase.copy(alpha = effectiveFillAlpha))
        .background(sheenBrush)
        .border(
            width = borderWidth,
            brush = accentRimOverride ?: defaultRimBrush,
            shape = shape
        )
}

/**
 * Shared physical sliding frosted-glass selection box + specular gradient outline
 * (plus an optional gliding hover ghost outline and optional attached cobalt rail bar).
 * Uses zero layout re-measurement — all motion runs strictly in the draw phase via RoundRect.
 */
private fun Modifier.slidingGlassIndicator(
    boundsState: SlidingBoundsState,
    selectedIndex: Int,
    hoveredIndex: Int,
    cornerRadius: Dp,
    activeFillTop: Color,
    activeFillBottom: Color,
    activeRimTop: Color,
    activeRimMid: Color,
    activeRimBottom: Color,
    hoverFillColor: Color,
    hoverRimColor: Color,
    shadowColor: Color = Color(0x4A000000),
    showAccentBar: Boolean = false,
    accentBarColor: Color = ClotubeStudioTokens.CinemaCobalt,
    accentBarWidth: Dp = 3.dp,
    accentBarHeight: Dp = 18.dp,
    accentBarInsetStart: Dp = 7.dp
): Modifier = composed {
    val activeX = remember { Animatable(0f) }
    val activeY = remember { Animatable(0f) }
    val activeW = remember { Animatable(0f) }
    val activeH = remember { Animatable(0f) }
    val activeAlpha = remember { Animatable(0f) }
    var hasInitializedActive by remember { mutableStateOf(false) }

    val activeTarget = if (selectedIndex >= 0) boundsState.itemRects[selectedIndex] else null
    LaunchedEffect(selectedIndex, activeTarget) {
        if (selectedIndex < 0) {
            hasInitializedActive = true
            activeAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 160, easing = FastOutLinearInEasing)
            )
            return@LaunchedEffect
        }
        val target = activeTarget ?: return@LaunchedEffect
        if (!hasInitializedActive || activeAlpha.value <= 0.04f) {
            activeX.snapTo(target.left)
            activeY.snapTo(target.top)
            activeW.snapTo(target.width)
            activeH.snapTo(target.height)
            if (!hasInitializedActive) {
                activeAlpha.snapTo(1f)
            } else {
                activeAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel)
                )
            }
            hasInitializedActive = true
        } else {
            launch { activeX.animateTo(target.left, SlidingIndicatorSpring) }
            launch { activeY.animateTo(target.top, SlidingIndicatorSpring) }
            launch { activeW.animateTo(target.width, SlidingIndicatorSpring) }
            launch { activeH.animateTo(target.height, SlidingIndicatorSpring) }
            launch {
                activeAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 160, easing = FluidMotionKit.CinemaDecel)
                )
            }
        }
    }

    val effectiveHoverIndex = if (hoveredIndex >= 0 && hoveredIndex != selectedIndex) hoveredIndex else -1
    val hoverTarget = if (effectiveHoverIndex >= 0) boundsState.itemRects[effectiveHoverIndex] else null

    this.drawWithContent {
        val rPx = cornerRadius.toPx()

        // 1. Instant hover highlight box & outline (zero sliding delay or exit trail)
        if (hoverTarget != null && hoverTarget.width > 1f && hoverTarget.height > 1f) {
            val hCorner = CornerRadius(
                rPx.coerceAtMost(minOf(hoverTarget.width, hoverTarget.height) * 0.5f),
                rPx.coerceAtMost(minOf(hoverTarget.width, hoverTarget.height) * 0.5f)
            )
            val hTopLeft = Offset(hoverTarget.left, hoverTarget.top)
            val hSize = Size(hoverTarget.width, hoverTarget.height)
            drawRoundRect(
                color = hoverFillColor,
                topLeft = hTopLeft,
                size = hSize,
                cornerRadius = hCorner
            )
            drawRoundRect(
                color = hoverRimColor,
                topLeft = hTopLeft,
                size = hSize,
                cornerRadius = hCorner,
                style = Stroke(width = 1.dp.toPx())
            )
        }

        // 2. Single physical sliding frosted-glass box + specular outline (+ optional cobalt bar)
        val aAlpha = activeAlpha.value.coerceIn(0f, 1f)
        if (aAlpha > 0.005f && activeW.value > 1f && activeH.value > 1f) {
            val left = activeX.value
            val top = activeY.value
            val width = activeW.value
            val height = activeH.value
            val clampedR = rPx.coerceAtMost(minOf(width, height) * 0.5f)
            val corner = CornerRadius(clampedR, clampedR)
            val topLeft = Offset(left, top)
            val rectSize = Size(width, height)

            // Crisp soft outer shadow halo under sliding pill
            drawRoundRect(
                color = shadowColor.copy(alpha = shadowColor.alpha * aAlpha),
                topLeft = Offset(left, top + 1.5.dp.toPx()),
                size = rectSize,
                cornerRadius = corner,
                style = Stroke(width = 3.dp.toPx())
            )

            // Frosted glass pill fill
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        activeFillTop.copy(alpha = activeFillTop.alpha * aAlpha),
                        activeFillBottom.copy(alpha = activeFillBottom.alpha * aAlpha)
                    ),
                    startY = top,
                    endY = top + height
                ),
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = corner
            )

            // Faint inner top specular sheen
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.09f * aAlpha),
                        Color.Transparent
                    ),
                    startY = top,
                    endY = top + height * 0.55f
                ),
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = corner
            )

            // Specular hairline gradient outline
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        activeRimTop.copy(alpha = activeRimTop.alpha * aAlpha),
                        activeRimMid.copy(alpha = activeRimMid.alpha * aAlpha),
                        activeRimBottom.copy(alpha = activeRimBottom.alpha * aAlpha)
                    ),
                    start = Offset(left, top),
                    end = Offset(left + width, top + height)
                ),
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = corner,
                style = Stroke(width = 1.dp.toPx())
            )

            // Attached cobalt left rail indicator moving as one unit with the sliding box
            if (showAccentBar) {
                val barW = accentBarWidth.toPx()
                val barH = accentBarHeight.toPx().coerceAtMost((height - 8.dp.toPx()).coerceAtLeast(4f))
                val barX = left + accentBarInsetStart.toPx()
                val barY = top + (height - barH) * 0.5f
                drawRoundRect(
                    color = accentBarColor.copy(alpha = aAlpha),
                    topLeft = Offset(barX, barY),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f)
                )
            }
        }

        drawContent()
    }
}

private enum class SettingsTab(val label: String, val icon: ImageVector) {
    ACCOUNT("Account & Drive", Icons.Rounded.CloudQueue),
    PLAYBACK("Playback Engine", Icons.Rounded.PlayCircle),
    DISPLAY("Display & Power", Icons.Rounded.Monitor),
    AUDIO_SUBS("Audio & Subtitles", Icons.Rounded.Subtitles),
    STORAGE("Storage & Cache", Icons.Rounded.Storage),
    ABOUT("About & Engine", Icons.Rounded.Info)
}

private enum class SettingsButtonVariant {
    SECONDARY_GLASS,
    PRIMARY_STUDIO,
    PRIMARY_COBALT,
    DESTRUCTIVE_SOFT,
    DESTRUCTIVE_SOLID
}

@Composable
private fun SettingsGlassActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: SettingsButtonVariant = SettingsButtonVariant.SECONDARY_GLASS,
    enabled: Boolean = true,
    cornerRadius: Dp = 10.dp,
    horizontalPadding: Dp = 14.dp,
    verticalPadding: Dp = 8.dp,
    fontSizeSp: Float = 12f,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null
) {
    val glassConfig = LocalAmbientGlassConfig.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "settings_action_btn_scale"
    )
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val rimBoost = glassConfig.rimIntensity

    val backgroundBrush = when (variant) {
        SettingsButtonVariant.PRIMARY_STUDIO -> Brush.verticalGradient(
            colors = when {
                !enabled -> listOf(Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.05f))
                hovered -> listOf(Color.White, Color(0xFFE8EEF8))
                else -> listOf(ClotubeStudioTokens.StudioWhite, Color(0xFFE2E8F0))
            }
        )
        SettingsButtonVariant.PRIMARY_COBALT -> Brush.linearGradient(
            colors = if (hovered && enabled) {
                listOf(Color(0xFF4682F2), Color(0xFF6DA8FA))
            } else {
                listOf(SettingsGlassPalette.CobaltStart, ClotubeStudioTokens.CinemaCobalt)
            }
        )
        SettingsButtonVariant.DESTRUCTIVE_SOFT -> SolidColor(
            if (hovered && enabled) SettingsGlassPalette.DestructiveHoverFill
            else SettingsGlassPalette.DestructiveFill
        )
        SettingsButtonVariant.DESTRUCTIVE_SOLID -> SolidColor(
            if (hovered && enabled) SettingsGlassPalette.DestructiveSolidHover
            else SettingsGlassPalette.DestructiveSolid
        )
        SettingsButtonVariant.SECONDARY_GLASS -> Brush.verticalGradient(
            colors = when {
                !enabled -> listOf(Color.White.copy(alpha = 0.03f), Color.White.copy(alpha = 0.02f))
                hovered -> listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.07f))
                else -> listOf(Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.04f))
            }
        )
    }

    val borderBrush = when (variant) {
        SettingsButtonVariant.PRIMARY_STUDIO -> Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = if (enabled) 0.85f else 0.14f),
                ClotubeStudioTokens.SoftIce.copy(alpha = if (enabled) 0.35f else 0.06f)
            )
        )
        SettingsButtonVariant.PRIMARY_COBALT -> Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.38f * rimBoost),
                ClotubeStudioTokens.SoftIce.copy(alpha = 0.18f * rimBoost)
            )
        )
        SettingsButtonVariant.DESTRUCTIVE_SOFT -> Brush.linearGradient(
            colors = listOf(
                Color(0xFFFDA4AF).copy(alpha = if (hovered && enabled) 0.55f else 0.34f),
                SettingsGlassPalette.DestructiveBorder
            )
        )
        SettingsButtonVariant.DESTRUCTIVE_SOLID -> Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.34f),
                Color(0xFFF43F5E).copy(alpha = 0.65f)
            )
        )
        SettingsButtonVariant.SECONDARY_GLASS -> Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = (if (hovered && enabled) 0.30f else 0.18f) * rimBoost),
                Color.White.copy(alpha = 0.05f * rimBoost),
                ClotubeStudioTokens.SoftIce.copy(alpha = (if (hovered && enabled) 0.20f else 0.10f) * rimBoost)
            )
        )
    }

    val labelColor = when (variant) {
        SettingsButtonVariant.PRIMARY_STUDIO -> if (enabled) ClotubeStudioTokens.StudioWhiteInk else ClotubeStudioTokens.TextMuted
        SettingsButtonVariant.PRIMARY_COBALT -> Color.White
        SettingsButtonVariant.DESTRUCTIVE_SOFT -> SettingsGlassPalette.DestructiveText
        SettingsButtonVariant.DESTRUCTIVE_SOLID -> Color.White
        SettingsButtonVariant.SECONDARY_GLASS -> when {
            !enabled -> ClotubeStudioTokens.TextMuted
            hovered -> Color.White
            else -> ClotubeStudioTokens.TextPrimary
        }
    }

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.58f
            }
            .clip(shape)
            .background(backgroundBrush)
            .border(width = 1.dp, brush = borderBrush, shape = shape)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        if (leadingContent != null) {
            leadingContent()
        }
        Text(
            text = label,
            color = labelColor,
            fontSize = fontSizeSp.sp,
            fontWeight = when (variant) {
                SettingsButtonVariant.PRIMARY_STUDIO,
                SettingsButtonVariant.PRIMARY_COBALT,
                SettingsButtonVariant.DESTRUCTIVE_SOLID -> FontWeight.Bold
                else -> FontWeight.SemiBold
            },
            style = ClotubeStudioTokens.TabularNumericStyle,
            maxLines = 1
        )
        if (trailingContent != null) {
            trailingContent()
        }
    }
}

@Composable
fun DesktopSettingsScreen(
    userEmail: String,
    userName: String,
    onSignOut: () -> Unit,
    onRescanLibrary: () -> Unit = {},
    onClearWatchHistory: () -> Unit = {},
    modifier: Modifier = Modifier,
    focusTmdb: Boolean = false,
    focusTmdbTrigger: Int = 0
) {
    var activeTab by remember { mutableStateOf(SettingsTab.ACCOUNT) }
    val scope = rememberCoroutineScope()
    val accountScrollState = rememberScrollState()
    var tmdbCardTopPx by remember { mutableIntStateOf(0) }
    val tmdbPulseGlow = remember { Animatable(0f) }

    LaunchedEffect(focusTmdb, focusTmdbTrigger) {
        if (focusTmdb || focusTmdbTrigger > 0) {
            activeTab = SettingsTab.ACCOUNT
            delay(80L)
            val targetPx = (tmdbCardTopPx - 24).coerceAtLeast(0)
            launch {
                runCatching {
                    accountScrollState.animateScrollTo(
                        value = targetPx,
                        animationSpec = tween(durationMillis = 420, easing = FluidMotionKit.CinemaDecel)
                    )
                }
            }
            tmdbPulseGlow.snapTo(0f)
            repeat(3) {
                tmdbPulseGlow.animateTo(1f, tween(durationMillis = 380, easing = FluidMotionKit.CinemaDecel))
                tmdbPulseGlow.animateTo(0.18f, tween(durationMillis = 420, easing = FastOutLinearInEasing))
            }
            tmdbPulseGlow.animateTo(0f, tween(durationMillis = 320, easing = FastOutLinearInEasing))
        }
    }

    var cacheSizeBytes by remember { mutableLongStateOf(0L) }
    var isCacheClearing by remember { mutableStateOf(false) }
    var isRescanning by remember { mutableStateOf(false) }

    var showSignOutDialog by remember { mutableStateOf(false) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showClearCacheDialog by remember { mutableStateOf(false) }

    var toastMessage by remember { mutableStateOf<String?>(null) }
    var toastJob by remember { mutableStateOf<Job?>(null) }

    fun showToast(msg: String) {
        toastJob?.cancel()
        toastMessage = msg
        toastJob = scope.launch {
            delay(2500L)
            toastMessage = null
        }
    }

    LaunchedEffect(userEmail) {
        cacheSizeBytes = DesktopAppSettings.calculateCacheSizeBytes(userEmail)
    }

    val settings = DesktopAppSettings.state
    val glassConfig = LocalAmbientGlassConfig.current
    val rescanAngle = rememberFocusGatedRotation(active = isRescanning, periodMs = 900)

    Box(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(ClotubeStudioTokens.VoidCanvas)
        ) {
            // LEFT SUB-NAV: Translucent Frosted Glass Rail with Single Sliding Selection Box
            Column(
                modifier = Modifier
                    .width(264.dp)
                    .fillMaxHeight()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                SettingsGlassPalette.GlassBase.copy(alpha = (glassConfig.glassAlpha * 0.56f).coerceIn(0.42f, 0.72f)),
                                ClotubeStudioTokens.RecessedChrome.copy(alpha = 0.88f)
                            )
                        )
                    )
                    .padding(horizontal = 16.dp, vertical = 24.dp)
            ) {
                Text(
                    text = "SETTINGS",
                    color = ClotubeStudioTokens.TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )

                Spacer(modifier = Modifier.height(10.dp))

                val sidebarBounds = remember { SlidingBoundsState() }
                var hoveredTabIndex by remember { mutableIntStateOf(-1) }
                val rimBoost = glassConfig.rimIntensity

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .slidingGlassIndicator(
                            boundsState = sidebarBounds,
                            selectedIndex = activeTab.ordinal,
                            hoveredIndex = hoveredTabIndex,
                            cornerRadius = 10.dp,
                            activeFillTop = Color.White.copy(alpha = 0.11f),
                            activeFillBottom = ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.08f),
                            activeRimTop = Color.White.copy(alpha = (0.28f * rimBoost).coerceIn(0f, 1f)),
                            activeRimMid = Color.White.copy(alpha = (0.08f * rimBoost).coerceIn(0f, 1f)),
                            activeRimBottom = ClotubeStudioTokens.SoftIce.copy(alpha = (0.22f * rimBoost).coerceIn(0f, 1f)),
                            hoverFillColor = Color.White.copy(alpha = 0.045f),
                            hoverRimColor = Color.White.copy(alpha = (0.14f * rimBoost).coerceIn(0f, 1f)),
                            shadowColor = Color(0x52000000),
                            showAccentBar = true,
                            accentBarColor = ClotubeStudioTokens.CinemaCobalt,
                            accentBarWidth = 3.dp,
                            accentBarHeight = 18.dp,
                            accentBarInsetStart = 7.dp
                        ),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SettingsTab.entries.forEachIndexed { index, tab ->
                        val isSelected = activeTab == tab
                        val tabInteraction = remember { MutableInteractionSource() }
                        val isTabHovered by tabInteraction.collectIsHoveredAsState()

                        LaunchedEffect(isTabHovered) {
                            if (isTabHovered) {
                                hoveredTabIndex = index
                            } else if (hoveredTabIndex == index) {
                                hoveredTabIndex = -1
                            }
                        }

                        val iconColor by animateColorAsState(
                            targetValue = when {
                                isSelected -> ClotubeStudioTokens.CinemaCobalt
                                isTabHovered -> Color(0xFFCBD5E1)
                                else -> ClotubeStudioTokens.TextMuted
                            },
                            animationSpec = tween(200, easing = FluidMotionKit.CinemaDecel),
                            label = "SettingsRailIcon"
                        )
                        val textColor by animateColorAsState(
                            targetValue = when {
                                isSelected -> Color.White
                                isTabHovered -> Color(0xFFE2E8F0)
                                else -> ClotubeStudioTokens.TextSecondary
                            },
                            animationSpec = tween(200, easing = FluidMotionKit.CinemaDecel),
                            label = "SettingsRailText"
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { coords ->
                                    val pos = coords.positionInParent()
                                    val sz = coords.size
                                    sidebarBounds.itemRects[index] = Rect(
                                        left = pos.x,
                                        top = pos.y,
                                        right = pos.x + sz.width,
                                        bottom = pos.y + sz.height
                                    )
                                }
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(
                                    interactionSource = tabInteraction,
                                    indication = null
                                ) { activeTab = tab }
                                .pointerHoverIcon(PointerIcon.Hand)
                                .padding(start = 18.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = iconColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = tab.label,
                                color = textColor,
                                fontSize = 13.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Vertical Specular Hairline Divider
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(1.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.04f),
                                Color.White.copy(alpha = 0.12f * glassConfig.rimIntensity),
                                ClotubeStudioTokens.SoftIce.copy(alpha = 0.07f * glassConfig.rimIntensity),
                                Color.White.copy(alpha = 0.03f)
                            )
                        )
                    )
            )

            // RIGHT WORKSPACE: Direction-Aware Animated Page Container
            AnimatedContent(
                targetState = activeTab,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                transitionSpec = {
                    val isMovingForward = targetState.ordinal > initialState.ordinal
                    val slideOffset = 64

                    if (isMovingForward) {
                        (slideInHorizontally(
                            initialOffsetX = { slideOffset },
                            animationSpec = tween(300, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                        ) + fadeIn(
                            animationSpec = tween(280)
                        ) + scaleIn(
                            initialScale = 0.985f,
                            animationSpec = tween(300, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                        )).togetherWith(
                            slideOutHorizontally(
                                targetOffsetX = { -slideOffset },
                                animationSpec = tween(220, easing = FastOutLinearInEasing)
                            ) + fadeOut(
                                animationSpec = tween(180)
                            ) + scaleOut(
                                targetScale = 0.985f,
                                animationSpec = tween(220)
                            )
                        )
                    } else {
                        (slideInHorizontally(
                            initialOffsetX = { -slideOffset },
                            animationSpec = tween(300, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                        ) + fadeIn(
                            animationSpec = tween(280)
                        ) + scaleIn(
                            initialScale = 0.985f,
                            animationSpec = tween(300, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                        )).togetherWith(
                            slideOutHorizontally(
                                targetOffsetX = { slideOffset },
                                animationSpec = tween(220, easing = FastOutLinearInEasing)
                            ) + fadeOut(
                                animationSpec = tween(180)
                            ) + scaleOut(
                                targetScale = 0.985f,
                                animationSpec = tween(220)
                            )
                        )
                    }
                },
                label = "SettingsPageTransition"
            ) { currentTab ->
                val tabScrollState = if (currentTab == SettingsTab.ACCOUNT) accountScrollState else rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(tabScrollState)
                        .padding(horizontal = 36.dp, vertical = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    // Header
                    Text(
                        text = currentTab.label,
                        color = ClotubeStudioTokens.TextPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp
                    )

                    when (currentTab) {
                        SettingsTab.ACCOUNT -> {
                            SettingsCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    Brush.linearGradient(
                                                        listOf(SettingsGlassPalette.CobaltStart, ClotubeStudioTokens.CinemaCobalt)
                                                    )
                                                )
                                                .border(
                                                    width = 1.dp,
                                                    brush = Brush.verticalGradient(
                                                        listOf(
                                                            Color.White.copy(alpha = 0.42f),
                                                            Color.White.copy(alpha = 0.08f)
                                                        )
                                                    ),
                                                    shape = CircleShape
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = userName.firstOrNull()?.uppercase() ?: "C",
                                                color = Color.White,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                            Text(
                                                text = userName.ifBlank { "Clotube User" },
                                                color = Color.White,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = userEmail,
                                                color = ClotubeStudioTokens.TextSecondary,
                                                fontSize = 12.sp
                                            )
                                        }
                                    }
                                    SettingsGlassActionButton(
                                        label = "Sign Out",
                                        variant = SettingsButtonVariant.DESTRUCTIVE_SOFT,
                                        verticalPadding = 7.dp,
                                        onClick = { showSignOutDialog = true }
                                    )
                                }
                            }

                            SettingsCard {
                                SettingsToggleRow(
                                    title = "Sync Watch History to Cloud",
                                    subtitle = "Keep playback timestamps in sync across desktop sessions via Google Drive.",
                                    checked = settings.autoSyncHistory,
                                    onCheckedChange = {
                                        DesktopAppSettings.update { copy(autoSyncHistory = it) }
                                        DesktopWatchHistorySync.onAutoSyncToggled(it)
                                        showToast(if (it) "Cloud history sync enabled" else "Cloud history sync paused")
                                    }
                                )
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                        Text("Delta Library Revalidation", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "Check Google Drive for newly added movies and series in the background.",
                                            color = ClotubeStudioTokens.TextSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                    SettingsGlassActionButton(
                                        label = if (isRescanning) "Scanning Drive..." else "Rescan Drive Now",
                                        enabled = !isRescanning,
                                        horizontalPadding = 12.dp,
                                        verticalPadding = 7.dp,
                                        leadingContent = {
                                            Icon(
                                                imageVector = Icons.Rounded.Refresh,
                                                contentDescription = null,
                                                tint = if (isRescanning) ClotubeStudioTokens.SoftIce else ClotubeStudioTokens.TextSecondary,
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .graphicsLayer { rotationZ = rescanAngle }
                                            )
                                        },
                                        onClick = {
                                            if (!isRescanning) {
                                                isRescanning = true
                                                onRescanLibrary()
                                                showToast("Google Drive delta scan initiated")
                                                scope.launch {
                                                    delay(2500L)
                                                    isRescanning = false
                                                }
                                            }
                                        }
                                    )
                                }
                            }

                            TmdbApiKeySettingsCard(
                                pulseGlow = tmdbPulseGlow.value,
                                onShowToast = ::showToast,
                                modifier = Modifier.onGloballyPositioned { coords ->
                                    tmdbCardTopPx = coords.positionInParent().y.toInt()
                                }
                            )
                        }

                        SettingsTab.PLAYBACK -> {
                            SettingsCard {
                                SettingsToggleRow(
                                    title = "Smart Playback Resume",
                                    subtitle = "Automatically resume movies and episodes where you previously left off.",
                                    checked = settings.resumePlayback,
                                    onCheckedChange = {
                                        DesktopAppSettings.update { copy(resumePlayback = it) }
                                        showToast(if (it) "Playback resume enabled" else "Playback will start from 00:00")
                                    }
                                )
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                SettingsToggleRow(
                                    title = "Auto-Play Next Episode",
                                    subtitle = "Automatically start the next episode when the current one finishes.",
                                    checked = settings.autoPlayNextEpisode,
                                    onCheckedChange = {
                                        DesktopAppSettings.update { copy(autoPlayNextEpisode = it) }
                                        showToast(if (it) "Auto-play enabled" else "Auto-play disabled")
                                    }
                                )
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                        Text("Stream Pre-Buffer Depth", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "Higher buffer prevents stutter on high-bitrate 4K files.",
                                            color = ClotubeStudioTokens.TextSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                    StudioSegmentedControl(
                                        items = listOf(1500, 3000, 5000),
                                        selectedItem = settings.bufferDepthMs,
                                        onItemSelected = { ms ->
                                            DesktopAppSettings.update { copy(bufferDepthMs = ms) }
                                            val label = when (ms) {
                                                1500 -> "1.5s"
                                                3000 -> "3.0s"
                                                5000 -> "5.0s"
                                                else -> "${ms}ms"
                                            }
                                            showToast("Buffer depth set to $label")
                                        },
                                        labelProvider = { ms ->
                                            when (ms) {
                                                1500 -> "1.5s (Fast)"
                                                3000 -> "3.0s (Normal)"
                                                5000 -> "5.0s (Smooth)"
                                                else -> "${ms}ms"
                                            }
                                        }
                                    )
                                }
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                        Text("Video Engine", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "Takes effect on next playback. libmpv uses GPU HDR10 tone-mapping (OpenGL) with automatic software fallback; falls back to LibVLC if libmpv-2.dll is absent.",
                                            color = ClotubeStudioTokens.TextSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                    StudioSegmentedControl(
                                        items = listOf(VideoEngineType.LIBVLC, VideoEngineType.LIBMPV),
                                        selectedItem = settings.videoEngine,
                                        onItemSelected = { engine ->
                                            DesktopAppSettings.update { copy(videoEngine = engine) }
                                            val label = if (engine == VideoEngineType.LIBMPV) "libmpv (Preview)" else "LibVLC"
                                            showToast("Video engine set to $label")
                                        },
                                        labelProvider = { engine ->
                                            if (engine == VideoEngineType.LIBMPV) "libmpv (Preview)" else "LibVLC"
                                        }
                                    )
                                }
                            }
                        }

                        SettingsTab.DISPLAY -> {
                            SettingsCard {
                                SettingsToggleRow(
                                    title = "Hardware Acceleration (Direct3D 11 / NVDEC)",
                                    subtitle = "Use GPU hardware decoding (--avcodec-hw=any) to offload video processing from CPU. Takes effect on next media play.",
                                    checked = settings.hardwareAcceleration,
                                    onCheckedChange = {
                                        DesktopAppSettings.update { copy(hardwareAcceleration = it) }
                                        showToast(
                                            if (it) "GPU decoding enabled (active on next video)"
                                            else "Software decoding fallback enabled"
                                        )
                                    }
                                )
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                SettingsToggleRow(
                                    title = "Cinema Color & Dynamic Range Optimization",
                                    subtitle = "Expands 16-235 limited range to 0-255 full PC levels and enriches saturation for 4K HDR and BluRay streams.",
                                    checked = settings.cinemaColorEnhancement,
                                    onCheckedChange = {
                                        DesktopAppSettings.update { copy(cinemaColorEnhancement = it) }
                                        showToast(
                                            if (it) "Cinema Color Optimization enabled"
                                            else "Cinema Color Optimization disabled (Flat raw output)"
                                        )
                                    }
                                )
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                SettingsToggleRow(
                                    title = "Background Eco Mode",
                                    subtitle = "Freeze Compose render cycles and drop GPU usage when the app window is minimized.",
                                    checked = settings.backgroundEcoMode,
                                    onCheckedChange = {
                                        DesktopAppSettings.update { copy(backgroundEcoMode = it) }
                                    }
                                )
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                SettingsToggleRow(
                                    title = "Global Always-On-Top Miniplayer",
                                    subtitle = "When you click the miniplayer button, keep the video floating above other windows even while Clotube is minimized.",
                                    checked = settings.globalMiniplayerEnabled,
                                    onCheckedChange = {
                                        DesktopAppSettings.update { copy(globalMiniplayerEnabled = it) }
                                        showToast(
                                            if (it) "Global miniplayer enabled"
                                            else "Global miniplayer disabled (in-app only)"
                                        )
                                    }
                                )
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                SettingsToggleRow(
                                    title = "Battery Saver (Cap at 60 FPS)",
                                    subtitle = "Restrict Compose UI frame pacing to 60 FPS on high refresh displays (120Hz-165Hz+).",
                                    checked = settings.batterySaver60Fps,
                                    onCheckedChange = {
                                        DesktopAppSettings.update { copy(batterySaver60Fps = it) }
                                    }
                                )
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                SettingsToggleRow(
                                    title = "Group Movies by Language",
                                    subtitle = "Separate movies into OTT-style language shelves (Bengali, Hindi, English) across the Movies catalog.",
                                    checked = settings.groupMoviesByLanguage,
                                    onCheckedChange = {
                                        DesktopAppSettings.update { copy(groupMoviesByLanguage = it) }
                                        showToast(
                                            if (it) "Grouping movies by language enabled"
                                            else "Unified movies catalog enabled"
                                        )
                                    }
                                )
                            }
                        }

                        SettingsTab.AUDIO_SUBS -> {
                            SettingsCard {
                                SettingsToggleRow(
                                    title = "Sticky Volume Persistence",
                                    subtitle = "Preserve the master volume across consecutive media items and app restarts.",
                                    checked = settings.rememberVolume,
                                    onCheckedChange = {
                                        DesktopAppSettings.update { copy(rememberVolume = it) }
                                        showToast(if (it) "Volume persistence enabled" else "Volume resets to 100% on start")
                                    }
                                )
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                        Text("Default Subtitles State", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "Initial subtitle track selection when starting playback.",
                                            color = ClotubeStudioTokens.TextSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                    StudioSegmentedControl(
                                        items = listOf("Off", "English", "Auto-Detect"),
                                        selectedItem = settings.defaultSubtitleState,
                                        onItemSelected = { opt ->
                                            DesktopAppSettings.update { copy(defaultSubtitleState = opt) }
                                            showToast("Default subtitles: $opt")
                                        },
                                        labelProvider = { it }
                                    )
                                }
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                        Text(
                                            text = "Subtitle Size",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        val scaleNote = if (settings.subtitleScalePercent !in listOf(50, 100, 150)) {
                                            "Current: ${settings.subtitleScalePercent}% (adjusted via Ctrl + Scroll in player)."
                                        } else {
                                            "Small (50%), Normal (100%), or Large (150%). Fine-tune in player with Ctrl + Scroll."
                                        }
                                        Text(
                                            text = scaleNote,
                                            color = ClotubeStudioTokens.TextSecondary,
                                            fontSize = 11.sp,
                                            style = ClotubeStudioTokens.TabularNumericStyle
                                        )
                                    }
                                    StudioSegmentedControl(
                                        items = listOf(50, 100, 150),
                                        selectedItem = settings.subtitleScalePercent,
                                        onItemSelected = { percent ->
                                            DesktopAppSettings.update { copy(subtitleScalePercent = percent) }
                                            val label = when (percent) {
                                                50 -> "Small (50%)"
                                                100 -> "Normal (100%)"
                                                150 -> "Large (150%)"
                                                else -> "$percent%"
                                            }
                                            showToast("Subtitle size set to $label")
                                        },
                                        labelProvider = { percent ->
                                            when (percent) {
                                                50 -> "Small"
                                                100 -> "Normal"
                                                150 -> "Large"
                                                else -> "$percent%"
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        SettingsTab.STORAGE -> {
                            SettingsCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                        Text("Disk Cache Consumption", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        val mb = "%.2f MB".format(cacheSizeBytes / (1024.0 * 1024.0))
                                        Text(
                                            text = "Local poster thumbnails and series episode data: $mb",
                                            color = ClotubeStudioTokens.TextSecondary,
                                            fontSize = 11.sp,
                                            style = ClotubeStudioTokens.TabularNumericStyle
                                        )
                                    }
                                    val canClearCache = !isCacheClearing && cacheSizeBytes > 0L
                                    SettingsGlassActionButton(
                                        label = if (isCacheClearing) "Purging..." else "Clear Image Cache",
                                        enabled = canClearCache,
                                        horizontalPadding = 12.dp,
                                        verticalPadding = 7.dp,
                                        leadingContent = {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteSweep,
                                                contentDescription = null,
                                                tint = if (canClearCache) ClotubeStudioTokens.TextSecondary else ClotubeStudioTokens.TextMuted,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        },
                                        onClick = { showClearCacheDialog = true }
                                    )
                                }
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                                        Text("Local Playback History", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "Erase local resume marks from this device without affecting Google Drive.",
                                            color = ClotubeStudioTokens.TextSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                    SettingsGlassActionButton(
                                        label = "Clear History",
                                        variant = SettingsButtonVariant.DESTRUCTIVE_SOFT,
                                        verticalPadding = 7.dp,
                                        onClick = { showClearHistoryDialog = true }
                                    )
                                }
                            }
                        }

                        SettingsTab.ABOUT -> {
                            SoftwareUpdateSettingsCard()
                            SettingsCard {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Application Version", color = ClotubeStudioTokens.TextSecondary, fontSize = 12.sp)
                                    Text(
                                        text = "Clotube Windows v${DesktopUpdateManager.getCurrentAppVersion()}",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 10.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Decoding Engine", color = ClotubeStudioTokens.TextSecondary, fontSize = 12.sp)
                                    val engineText = if (settings.hardwareAcceleration) {
                                        "GPU Hardware Accelerated (D3D11VA / DXVA2)"
                                    } else {
                                        "CPU Multi-threaded Software (avcodec)"
                                    }
                                    Text(
                                        text = engineText,
                                        color = if (settings.hardwareAcceleration) ClotubeStudioTokens.SoftIce else SettingsGlassPalette.WarningAmber,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 10.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("UI Pipeline", color = ClotubeStudioTokens.TextSecondary, fontSize = 12.sp)
                                    Text(
                                        text = "Jetpack Compose Multiplatform (Skia D3D)",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 10.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Local Stream Daemon", color = ClotubeStudioTokens.TextSecondary, fontSize = 12.sp)
                                    Text(
                                        text = "127.0.0.1 (LocalStreamServer)",
                                        color = ClotubeStudioTokens.SoftIce,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }
                                HorizontalDivider(color = SettingsGlassPalette.Divider, modifier = Modifier.padding(vertical = 12.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(SettingsGlassPalette.TrackFill.copy(alpha = 0.72f))
                                        .border(
                                            width = 1.dp,
                                            brush = Brush.verticalGradient(
                                                colors = listOf(
                                                    Color.White.copy(alpha = 0.10f * glassConfig.rimIntensity),
                                                    Color.White.copy(alpha = 0.03f * glassConfig.rimIntensity)
                                                )
                                            ),
                                            shape = RoundedCornerShape(12.dp)
                                        )
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "Made by",
                                            color = ClotubeStudioTokens.TextSecondary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = "Angshuman Mondal",
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }

                                    SettingsGlassActionButton(
                                        label = "github.com/theagent36",
                                        cornerRadius = 9.dp,
                                        horizontalPadding = 10.dp,
                                        verticalPadding = 5.dp,
                                        fontSizeSp = 11.5f,
                                        trailingContent = {
                                            Icon(
                                                imageVector = Icons.Rounded.OpenInNew,
                                                contentDescription = "Open GitHub Profile",
                                                tint = ClotubeStudioTokens.SoftIce,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        },
                                        onClick = {
                                            runCatching {
                                                if (java.awt.Desktop.isDesktopSupported()) {
                                                    java.awt.Desktop.getDesktop().browse(java.net.URI("https://github.com/theagent36"))
                                                }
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

        // FLOATING TOAST NOTIFICATION (Frosted Liquid Glass Capsule)
        AnimatedVisibility(
            visible = toastMessage != null,
            enter = slideInVertically(
                initialOffsetY = { it + 24 },
                animationSpec = tween(durationMillis = 280, easing = FluidMotionKit.CinemaDecel)
            ) + fadeIn(animationSpec = tween(200, easing = FluidMotionKit.CinemaDecel)) + scaleIn(
                initialScale = 0.92f,
                animationSpec = FluidMotionKit.SilkSpring
            ),
            exit = slideOutVertically(
                targetOffsetY = { it + 24 },
                animationSpec = tween(170, easing = FastOutLinearInEasing)
            ) + fadeOut(animationSpec = tween(140)) + scaleOut(
                targetScale = 0.94f,
                animationSpec = tween(170, easing = FastOutLinearInEasing)
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 24.dp)
                .zIndex(35f)
        ) {
            Row(
                modifier = Modifier
                    .settingsGlassSurface(
                        cornerRadius = 999.dp,
                        fillAlpha = 0.88f,
                        sheenTopAlpha = 0.08f,
                        sheenBottomAlpha = 0.03f,
                        rimTopAlpha = 0.28f,
                        rimMidAlpha = 0.10f,
                        rimBottomAlpha = 0.20f,
                        includeOuterHalo = true
                    )
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = ClotubeStudioTokens.CinemaCobalt,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = toastMessage ?: "",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = ClotubeStudioTokens.TabularNumericStyle
                )
            }
        }

        // CONFIRMATION DIALOG: Clear History
        AnimatedSettingsModal(
            visible = showClearHistoryDialog,
            onDismissRequest = { showClearHistoryDialog = false }
        ) {
            DestructiveConfirmationDialog(
                title = "Clear Local Watch History?",
                description = "This will remove all resume progress and timestamps saved locally on this computer. Progress stored on Google Drive will remain untouched.",
                confirmButtonText = "Clear Local History",
                onConfirm = {
                    showClearHistoryDialog = false
                    onClearWatchHistory()
                    showToast("Local watch history cleared")
                },
                onDismiss = { showClearHistoryDialog = false }
            )
        }

        // CONFIRMATION DIALOG: Sign Out
        AnimatedSettingsModal(
            visible = showSignOutDialog,
            onDismissRequest = { showSignOutDialog = false }
        ) {
            DestructiveConfirmationDialog(
                title = "Sign Out of Clotube?",
                description = "You will be signed out of your Google account and returned to the authentication screen. Cached offline media tokens will be cleared.",
                confirmButtonText = "Sign Out",
                onConfirm = {
                    showSignOutDialog = false
                    onSignOut()
                },
                onDismiss = { showSignOutDialog = false }
            )
        }

        // CONFIRMATION DIALOG: Clear Cache
        AnimatedSettingsModal(
            visible = showClearCacheDialog,
            onDismissRequest = { showClearCacheDialog = false }
        ) {
            DestructiveConfirmationDialog(
                title = "Clear Image & Poster Cache?",
                description = "This will delete locally cached movie and TV show artwork (${"%.2f MB".format(cacheSizeBytes / (1024.0 * 1024.0))}). Artwork will be re-downloaded on demand as you browse.",
                confirmButtonText = "Clear Cache",
                onConfirm = {
                    showClearCacheDialog = false
                    scope.launch {
                        isCacheClearing = true
                        val bytesBefore = cacheSizeBytes
                        DesktopAppSettings.clearThumbnailCache(userEmail)
                        cacheSizeBytes = DesktopAppSettings.calculateCacheSizeBytes(userEmail)
                        val freedMb = "%.2f MB".format((bytesBefore - cacheSizeBytes).coerceAtLeast(0L) / (1024.0 * 1024.0))
                        isCacheClearing = false
                        showToast("Thumbnail cache cleared ($freedMb freed)")
                    }
                },
                onDismiss = { showClearCacheDialog = false }
            )
        }
    }
}

@Composable
fun StudioToggleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val glassConfig = LocalAmbientGlassConfig.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()

    val thumbProgress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "switch_thumb_progress"
    )
    val thumbScaleX by animateFloatAsState(
        targetValue = if (pressed) 1.18f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "switch_thumb_scale_x"
    )
    val thumbScaleY by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = FluidMotionKit.TactilePress,
        label = "switch_thumb_scale_y"
    )
    val trackColor by animateColorAsState(
        targetValue = when {
            checked && hovered -> Color(0xFF6DA8FA)
            checked -> ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.88f)
            hovered -> Color.White.copy(alpha = 0.14f)
            else -> Color.White.copy(alpha = 0.08f)
        },
        animationSpec = tween(durationMillis = 200, easing = FluidMotionKit.CinemaDecel),
        label = "switch_track_color"
    )
    val borderTop by animateColorAsState(
        targetValue = if (checked) {
            Color.White.copy(alpha = 0.42f * glassConfig.rimIntensity)
        } else {
            Color.White.copy(alpha = 0.20f * glassConfig.rimIntensity)
        },
        animationSpec = tween(durationMillis = 200),
        label = "switch_border_top"
    )
    val borderBottom by animateColorAsState(
        targetValue = if (checked) {
            ClotubeStudioTokens.SoftIce.copy(alpha = 0.34f * glassConfig.rimIntensity)
        } else {
            Color.White.copy(alpha = 0.06f * glassConfig.rimIntensity)
        },
        animationSpec = tween(durationMillis = 200),
        label = "switch_border_bottom"
    )
    val trackShape = remember { RoundedCornerShape(999.dp) }

    Box(
        modifier = modifier
            .width(44.dp)
            .height(24.dp)
            .clip(trackShape)
            .background(SettingsGlassPalette.GlassBase.copy(alpha = 0.65f))
            .background(trackColor)
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(listOf(borderTop, borderBottom)),
                shape = trackShape
            )
            .clickable(
                interactionSource = interaction,
                indication = null
            ) { onCheckedChange(!checked) }
            .pointerHoverIcon(PointerIcon.Hand),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 3.dp)
                .size(18.dp)
                .graphicsLayer {
                    translationX = thumbProgress * 20.dp.toPx()
                    scaleX = thumbScaleX
                    scaleY = thumbScaleY
                }
                .shadow(elevation = 3.dp, shape = CircleShape)
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.White, Color(0xFFE8EEF8))
                    )
                )
        )
    }
}

@Composable
fun <T> StudioSegmentedControl(
    items: List<T>,
    selectedItem: T,
    onItemSelected: (T) -> Unit,
    labelProvider: (T) -> String,
    modifier: Modifier = Modifier
) {
    val glassConfig = LocalAmbientGlassConfig.current
    val boundsState = remember { SlidingBoundsState() }
    val selectedIndex = items.indexOf(selectedItem)
    var hoveredIndex by remember { mutableIntStateOf(-1) }
    val rimBoost = glassConfig.rimIntensity
    val trackShape = remember { RoundedCornerShape(10.dp) }

    Box(
        modifier = modifier
            .clip(trackShape)
            .background(SettingsGlassPalette.TrackFill.copy(alpha = 0.72f))
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (0.12f * rimBoost).coerceIn(0f, 1f)),
                        Color.White.copy(alpha = (0.04f * rimBoost).coerceIn(0f, 1f)),
                        ClotubeStudioTokens.SoftIce.copy(alpha = (0.08f * rimBoost).coerceIn(0f, 1f))
                    )
                ),
                shape = trackShape
            )
    ) {
        Row(
            modifier = Modifier
                .padding(3.dp)
                .slidingGlassIndicator(
                    boundsState = boundsState,
                    selectedIndex = selectedIndex,
                    hoveredIndex = hoveredIndex,
                    cornerRadius = 7.dp,
                    activeFillTop = Color.White.copy(alpha = 0.17f),
                    activeFillBottom = ClotubeStudioTokens.CinemaCobalt.copy(alpha = 0.14f),
                    activeRimTop = Color.White.copy(alpha = (0.42f * rimBoost).coerceIn(0f, 1f)),
                    activeRimMid = Color.White.copy(alpha = (0.12f * rimBoost).coerceIn(0f, 1f)),
                    activeRimBottom = ClotubeStudioTokens.SoftIce.copy(alpha = (0.30f * rimBoost).coerceIn(0f, 1f)),
                    hoverFillColor = Color.White.copy(alpha = 0.055f),
                    hoverRimColor = Color.White.copy(alpha = (0.16f * rimBoost).coerceIn(0f, 1f)),
                    shadowColor = Color(0x52000000)
                ),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { index, item ->
                val isSelected = index == selectedIndex
                val interactionSource = remember { MutableInteractionSource() }
                val isHovered by interactionSource.collectIsHoveredAsState()

                LaunchedEffect(isHovered) {
                    if (isHovered) {
                        hoveredIndex = index
                    } else if (hoveredIndex == index) {
                        hoveredIndex = -1
                    }
                }

                val textColor by animateColorAsState(
                    targetValue = when {
                        isSelected -> Color.White
                        isHovered -> Color(0xFFE2E8F0)
                        else -> ClotubeStudioTokens.TextSecondary
                    },
                    animationSpec = tween(durationMillis = 180, easing = FluidMotionKit.CinemaDecel),
                    label = "segmented_label_color"
                )

                Box(
                    modifier = Modifier
                        .onGloballyPositioned { coords ->
                            val pos = coords.positionInParent()
                            val sz = coords.size
                            boundsState.itemRects[index] = Rect(
                                left = pos.x,
                                top = pos.y,
                                right = pos.x + sz.width,
                                bottom = pos.y + sz.height
                            )
                        }
                        .clip(RoundedCornerShape(7.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null
                        ) { onItemSelected(item) }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = labelProvider(item),
                        color = textColor,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        style = ClotubeStudioTokens.TabularNumericStyle,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun DestructiveConfirmationDialog(
    title: String,
    description: String,
    confirmButtonText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val glassConfig = LocalAmbientGlassConfig.current
    val rimBoost = glassConfig.rimIntensity
    val destructiveRim = remember(rimBoost) {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = (0.22f * rimBoost).coerceIn(0f, 1f)),
                Color(0xFFFDA4AF).copy(alpha = 0.24f),
                Color(0xFFE11D48).copy(alpha = 0.34f)
            )
        )
    }

    Column(
        modifier = Modifier
            .width(428.dp)
            .settingsGlassSurface(
                cornerRadius = 18.dp,
                fillAlpha = 0.96f,
                sheenTopAlpha = 0.06f,
                sheenBottomAlpha = 0.045f,
                includeOuterHalo = true,
                accentRimOverride = destructiveRim,
                tintBottomColor = Color(0xFFE11D48)
            )
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color(0x22E11D48))
                    .border(1.dp, SettingsGlassPalette.DestructiveBorder, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = SettingsGlassPalette.DestructiveText,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = title,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Text(
            text = description,
            color = ClotubeStudioTokens.TextSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            style = ClotubeStudioTokens.TabularNumericStyle
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SettingsGlassActionButton(
                label = "Cancel",
                variant = SettingsButtonVariant.SECONDARY_GLASS,
                horizontalPadding = 14.dp,
                verticalPadding = 8.dp,
                onClick = onDismiss
            )
            Spacer(modifier = Modifier.width(10.dp))
            SettingsGlassActionButton(
                label = confirmButtonText,
                variant = SettingsButtonVariant.DESTRUCTIVE_SOLID,
                horizontalPadding = 14.dp,
                verticalPadding = 8.dp,
                onClick = onConfirm
            )
        }
    }
}

@Composable
private fun TmdbApiKeySettingsCard(
    pulseGlow: Float,
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val savedCred by DesktopTmdbKeyManager.credentialState.collectAsState()
    val authError by DesktopTmdbKeyManager.authErrorState.collectAsState()
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val glassConfig = LocalAmbientGlassConfig.current

    var keyInput by remember { mutableStateOf(savedCred) }
    var lastSyncedSavedCred by remember { mutableStateOf(savedCred) }
    var showKeyText by remember { mutableStateOf(false) }
    var isInputFocused by remember { mutableStateOf(false) }
    var isTesting by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var feedbackIsSuccess by remember { mutableStateOf(false) }
    var keyBounceTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(savedCred) {
        if (savedCred != lastSyncedSavedCred) {
            keyInput = savedCred
            lastSyncedSavedCred = savedCred
        }
    }

    val sanitizedInput = remember(keyInput) { DesktopTmdbKeyManager.sanitizeCredential(keyInput) }
    val inputIsBearer = remember(sanitizedInput) { DesktopTmdbKeyManager.isBearerToken(sanitizedInput) }
    val testSpinAngle = rememberFocusGatedRotation(active = isTesting, periodMs = 850)
    val focusProgress by animateFloatAsState(
        targetValue = if (isInputFocused) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FluidMotionKit.CinemaDecel),
        label = "tmdb_input_focus_rim"
    )

    val cardShape = remember { RoundedCornerShape(16.dp) }
    val borderBrush = when {
        pulseGlow > 0.01f -> Brush.linearGradient(
            colors = listOf(
                TmdbGlassPalette.CobaltStart.copy(alpha = (0.35f + 0.65f * pulseGlow).coerceIn(0f, 1f)),
                TmdbGlassPalette.SoftIce.copy(alpha = (0.28f + 0.62f * pulseGlow).coerceIn(0f, 1f)),
                TmdbGlassPalette.CobaltEnd.copy(alpha = (0.35f + 0.65f * pulseGlow).coerceIn(0f, 1f))
            )
        )
        !authError.isNullOrBlank() -> Brush.linearGradient(
            colors = listOf(
                TmdbGlassPalette.WarningBorder,
                Color.White.copy(alpha = 0.12f * glassConfig.rimIntensity),
                TmdbGlassPalette.WarningBorder.copy(alpha = 0.55f)
            )
        )
        else -> null
    }

    val (statusLabel, statusAccent) = when {
        savedCred.isNotBlank() && authError.isNullOrBlank() -> {
            val modeLabel = if (DesktopTmdbKeyManager.isBearerToken(savedCred)) "Connected (v4)" else "Connected (v3)"
            modeLabel to TmdbGlassPalette.Emerald
        }
        !authError.isNullOrBlank() -> "Key Rejected (401)" to TmdbGlassPalette.WarningAmber
        else -> "Not Set" to ClotubeStudioTokens.TextMuted
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (pulseGlow > 0.01f) {
                    Modifier.shadow(
                        elevation = (10f * pulseGlow).dp,
                        shape = cardShape,
                        ambientColor = TmdbGlassPalette.CobaltStart.copy(alpha = 0.45f * pulseGlow),
                        spotColor = TmdbGlassPalette.CobaltEnd.copy(alpha = 0.55f * pulseGlow)
                    )
                } else {
                    Modifier
                }
            )
            .settingsGlassSurface(
                cornerRadius = 16.dp,
                fillAlpha = 0.78f,
                sheenTopAlpha = 0.055f,
                sheenBottomAlpha = 0.035f + 0.05f * pulseGlow,
                rimTopAlpha = 0.16f,
                rimMidAlpha = 0.04f,
                rimBottomAlpha = 0.10f,
                includeOuterHalo = true,
                accentRimOverride = borderBrush,
                borderWidth = (1f + 0.75f * pulseGlow).dp,
                tintBottomColor = ClotubeStudioTokens.CinemaCobalt
            )
            .padding(20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .symbolBounce(trigger = keyBounceTrigger, peakScale = 1.2f, durationMs = 340)
                            .clip(RoundedCornerShape(11.dp))
                            .background(statusAccent.copy(alpha = 0.14f))
                            .border(1.dp, statusAccent.copy(alpha = 0.34f), RoundedCornerShape(11.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = statusAccent,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "TMDB API Key",
                            color = ClotubeStudioTokens.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Bring your own v3 API Key or v4 Read Access Token",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 11.5.sp
                        )
                    }
                }
                TmdbStatusPill(label = statusLabel, accentColor = statusAccent)
            }

            // 2. Helper caption
            Text(
                text = "Required for Discover feeds, full global search, ratings, cast portraits, trailers, and recommendations. Stored locally on this PC only (never synced to Drive).",
                color = ClotubeStudioTokens.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )

            // 3. Auth error callout
            if (!authError.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(TmdbGlassPalette.WarningFill)
                        .border(1.dp, TmdbGlassPalette.WarningBorder, RoundedCornerShape(11.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = TmdbGlassPalette.WarningAmber,
                        modifier = Modifier.padding(top = 1.dp).size(15.dp)
                    )
                    Text(
                        text = authError!!,
                        color = SettingsGlassPalette.WarningText,
                        fontSize = 12.sp,
                        lineHeight = 16.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 4. Masked input glass well with smooth animated Cobalt specular focus outline
            val inputShape = remember { RoundedCornerShape(13.dp) }
            val inputBorderBrush = Brush.linearGradient(
                colors = listOf(
                    lerp(Color.White.copy(alpha = 0.16f), TmdbGlassPalette.CobaltStart, focusProgress),
                    lerp(Color.White.copy(alpha = 0.08f), ClotubeStudioTokens.CinemaCobalt, focusProgress),
                    lerp(Color.White.copy(alpha = 0.06f), ClotubeStudioTokens.SoftIce, focusProgress)
                )
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(inputShape)
                    .background(SettingsGlassPalette.TrackFill.copy(alpha = 0.82f))
                    .border(
                        width = (1f + 0.35f * focusProgress).dp,
                        brush = inputBorderBrush,
                        shape = inputShape
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (keyInput.isEmpty()) {
                        Text(
                            text = "Paste TMDB v3 API Key or v4 Bearer Token...",
                            color = ClotubeStudioTokens.TextMuted,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    BasicTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        singleLine = true,
                        visualTransformation = if (showKeyText) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        textStyle = TextStyle(
                            color = ClotubeStudioTokens.TextPrimary,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum"
                        ),
                        cursorBrush = SolidColor(TmdbGlassPalette.SoftIce),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { state -> isInputFocused = state.isFocused }
                    )
                }

                val eyeInteraction = remember { MutableInteractionSource() }
                val eyeHovered by eyeInteraction.collectIsHoveredAsState()
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(if (eyeHovered) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                        .clickable(
                            interactionSource = eyeInteraction,
                            indication = null
                        ) { showKeyText = !showKeyText }
                        .pointerHoverIcon(PointerIcon.Hand),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (showKeyText) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (showKeyText) "Hide credential" else "Show credential",
                        tint = if (eyeHovered) ClotubeStudioTokens.TextPrimary else ClotubeStudioTokens.TextMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // 5. Live detected format pill
            if (sanitizedInput.isNotBlank()) {
                LiquidGlassPill(cornerRadius = 999.dp) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(TmdbGlassPalette.SoftIce)
                        )
                        Text(
                            text = if (inputIsBearer) "Detected: v4 Bearer Token" else "Detected: v3 API Key",
                            color = TmdbGlassPalette.SoftIce,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = ClotubeStudioTokens.TabularNumericStyle
                        )
                    }
                }
            }

            // 6. Action buttons row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TmdbPrimaryCobaltButton(
                    label = "Save Key",
                    onClick = {
                        val cleaned = DesktopTmdbKeyManager.sanitizeCredential(keyInput)
                        when {
                            cleaned.isBlank() -> {
                                feedbackIsSuccess = false
                                feedbackMessage = "Enter a TMDB v3 API Key or v4 Bearer Token first."
                            }
                            cleaned.any { it.isWhitespace() } || cleaned.length < 16 -> {
                                feedbackIsSuccess = false
                                feedbackMessage = "Credential looks malformed — remove spaces and check that you copied the full key."
                            }
                            else -> {
                                DesktopTmdbKeyManager.saveCredential(cleaned)
                                keyInput = cleaned
                                lastSyncedSavedCred = cleaned
                                keyBounceTrigger++
                                feedbackIsSuccess = true
                                feedbackMessage = "Saved locally. Discover, Search & Movie Details are refreshing automatically."
                                onShowToast("TMDB API key saved locally")
                            }
                        }
                    }
                )

                TmdbSecondaryGlassButton(
                    label = if (isTesting) "Testing..." else "Test Key",
                    enabled = !isTesting,
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = if (isTesting) TmdbGlassPalette.SoftIce else ClotubeStudioTokens.TextSecondary,
                            modifier = Modifier
                                .size(14.dp)
                                .graphicsLayer { rotationZ = testSpinAngle }
                        )
                    },
                    onClick = {
                        val candidate = sanitizedInput.ifBlank { savedCred }
                        scope.launch {
                            isTesting = true
                            val result = DesktopTmdbKeyManager.testCredential(candidate)
                            isTesting = false
                            feedbackIsSuccess = result.isSuccess
                            feedbackMessage = result.message
                            if (result.isSuccess &&
                                candidate.isNotBlank() &&
                                candidate == savedCred &&
                                authError != null
                            ) {
                                DesktopTmdbKeyManager.clearAuthError()
                            }
                        }
                    }
                )

                if (savedCred.isNotBlank()) {
                    SettingsGlassActionButton(
                        label = "Clear",
                        variant = SettingsButtonVariant.DESTRUCTIVE_SOFT,
                        horizontalPadding = 14.dp,
                        verticalPadding = 9.dp,
                        fontSizeSp = 12.5f,
                        onClick = {
                            DesktopTmdbKeyManager.clearCredential()
                            keyInput = ""
                            lastSyncedSavedCred = ""
                            feedbackMessage = null
                            keyBounceTrigger++
                            onShowToast("TMDB API key cleared")
                        }
                    )
                }
            }

            // 7. Inline feedback banner
            AnimatedVisibility(
                visible = !feedbackMessage.isNullOrBlank(),
                enter = fadeIn(tween(200, easing = FluidMotionKit.CinemaDecel)),
                exit = fadeOut(tween(150, easing = FastOutLinearInEasing))
            ) {
                val msg = feedbackMessage.orEmpty()
                val bg = if (feedbackIsSuccess) SettingsGlassPalette.EmeraldFill else TmdbGlassPalette.WarningFill
                val border = if (feedbackIsSuccess) SettingsGlassPalette.EmeraldBorder else TmdbGlassPalette.WarningBorder
                val tint = if (feedbackIsSuccess) TmdbGlassPalette.Emerald else TmdbGlassPalette.WarningAmber
                val textColor = if (feedbackIsSuccess) SettingsGlassPalette.EmeraldText else SettingsGlassPalette.WarningText
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(bg)
                        .border(1.dp, border, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (feedbackIsSuccess) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = msg,
                        color = textColor,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(color = SettingsGlassPalette.Divider)

            // 8. Get key link & guidance
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val tmdbKeyUrl = "https://www.themoviedb.org/settings/api"
                SettingsGlassActionButton(
                    label = "Get a free TMDB API Key ↗",
                    cornerRadius = 10.dp,
                    horizontalPadding = 12.dp,
                    verticalPadding = 7.dp,
                    fontSizeSp = 12f,
                    onClick = {
                        val opened = runCatching {
                            if (java.awt.Desktop.isDesktopSupported()) {
                                java.awt.Desktop.getDesktop().browse(java.net.URI(tmdbKeyUrl))
                                true
                            } else {
                                false
                            }
                        }.getOrDefault(false)
                        if (!opened) {
                            runCatching { uriHandler.openUri(tmdbKeyUrl) }
                        }
                    }
                )

                Text(
                    text = "Free for personal non-commercial use. Verify your TMDB account email before generating a key.",
                    color = ClotubeStudioTokens.TextSecondary,
                    fontSize = 11.5.sp
                )
            }

            // 9. Required TMDB attribution
            Text(
                text = "This product uses the TMDB API but is not endorsed or certified by TMDB.",
                color = ClotubeStudioTokens.TextMuted,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .settingsGlassSurface(
                cornerRadius = 16.dp,
                fillAlpha = 0.74f,
                sheenTopAlpha = 0.055f,
                sheenBottomAlpha = 0.015f,
                rimTopAlpha = 0.16f,
                rimMidAlpha = 0.04f,
                rimBottomAlpha = 0.10f,
                includeOuterHalo = true
            )
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            content = content
        )
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(text = title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtitle, color = ClotubeStudioTokens.TextSecondary, fontSize = 11.sp)
        }
        StudioToggleSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
fun SoftwareUpdateSettingsCard() {
    val isChecking by DesktopUpdateManager.isCheckingManually.collectAsState()
    val statusMessage by DesktopUpdateManager.statusBannerMessage.collectAsState()
    val currentVersion = remember { DesktopUpdateManager.getCurrentAppVersion() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .settingsGlassSurface(
                cornerRadius = 16.dp,
                fillAlpha = 0.76f,
                sheenTopAlpha = 0.055f,
                sheenBottomAlpha = 0.02f,
                rimTopAlpha = 0.16f,
                rimMidAlpha = 0.04f,
                rimBottomAlpha = 0.10f,
                includeOuterHalo = true
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Software Updates",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Installed version: v$currentVersion • Source: GitHub Releases",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 12.sp,
                        style = ClotubeStudioTokens.TabularNumericStyle
                    )
                }

                SettingsGlassActionButton(
                    label = if (isChecking) "Checking…" else "Check for Updates",
                    variant = SettingsButtonVariant.PRIMARY_STUDIO,
                    enabled = !isChecking,
                    horizontalPadding = 16.dp,
                    verticalPadding = 9.dp,
                    leadingContent = if (isChecking) {
                        {
                            PacedLoadingSpinner(
                                color = ClotubeStudioTokens.CinemaCobalt,
                                strokeWidth = 2.dp,
                                size = 14.dp
                            )
                        }
                    } else null,
                    onClick = { DesktopUpdateManager.checkForUpdatesManually() }
                )
            }

            if (!statusMessage.isNullOrBlank()) {
                val isError = statusMessage!!.startsWith("Unable")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (isError) SettingsGlassPalette.DestructiveFill
                            else SettingsGlassPalette.EmeraldFill
                        )
                        .border(
                            1.dp,
                            if (isError) SettingsGlassPalette.DestructiveBorder
                            else SettingsGlassPalette.EmeraldBorder,
                            RoundedCornerShape(10.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = statusMessage!!,
                        color = if (isError) Color(0xFFFDA4AF)
                        else SettingsGlassPalette.EmeraldText,
                        fontSize = 12.sp,
                        style = ClotubeStudioTokens.TabularNumericStyle
                    )
                }
            }

            HorizontalDivider(color = SettingsGlassPalette.Divider)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Release Notes",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        LiquidGlassPill(cornerRadius = 999.dp) {
                            Text(
                                text = "v$currentVersion",
                                color = ClotubeStudioTokens.SoftIce,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                style = ClotubeStudioTokens.TabularNumericStyle,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "View new features, performance upgrades, and fixes introduced in recent builds.",
                        color = ClotubeStudioTokens.TextSecondary,
                        fontSize = 12.sp
                    )
                }

                SettingsGlassActionButton(
                    label = "What's New",
                    horizontalPadding = 14.dp,
                    verticalPadding = 9.dp,
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = ClotubeStudioTokens.CinemaCobalt,
                            modifier = Modifier.size(15.dp)
                        )
                    },
                    onClick = { DesktopUpdateManager.openReleaseNotes(currentVersion) }
                )
            }
        }
    }
}

@Composable
private fun AnimatedSettingsModal(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit
) {
    var isMounted by remember { mutableStateOf(visible) }
    val scrimAlpha = remember { Animatable(0f) }
    val modalScale = remember { Animatable(0.84f) }
    val modalAlpha = remember { Animatable(0f) }
    val modalTiltX = remember { Animatable(7f) }
    val modalOffsetY = remember { Animatable(20f) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(visible) {
        if (visible) {
            isMounted = true
            scrimAlpha.snapTo(0f)
            modalScale.snapTo(0.84f)
            modalAlpha.snapTo(0f)
            modalTiltX.snapTo(7f)
            modalOffsetY.snapTo(20f)

            launch {
                scrimAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(220, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f))
                )
            }
            launch {
                modalAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(200, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f))
                )
            }
            launch {
                modalTiltX.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.76f, stiffness = 360f)
                )
            }
            launch {
                modalOffsetY.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.76f, stiffness = 360f)
                )
            }
            modalScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.74f, stiffness = 360f)
            )
            try {
                focusRequester.requestFocus()
            } catch (_: Throwable) {}
        } else if (isMounted) {
            launch {
                scrimAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(170, easing = FastOutLinearInEasing)
                )
            }
            launch {
                modalScale.animateTo(
                    targetValue = 0.90f,
                    animationSpec = tween(170, easing = FastOutLinearInEasing)
                )
            }
            launch {
                modalTiltX.animateTo(
                    targetValue = -4f,
                    animationSpec = tween(170, easing = FastOutLinearInEasing)
                )
            }
            launch {
                modalOffsetY.animateTo(
                    targetValue = 14f,
                    animationSpec = tween(170, easing = FastOutLinearInEasing)
                )
            }
            modalAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(150, easing = FastOutLinearInEasing)
            )
            isMounted = false
        }
    }

    if (!isMounted) return

    val scrimInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(50f)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onDismissRequest()
                    true
                } else {
                    false
                }
            }
            .graphicsLayer { alpha = scrimAlpha.value }
            .background(Color(0xB804060B))
            .clickable(
                interactionSource = scrimInteraction,
                indication = null,
                onClick = onDismissRequest
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = modalScale.value
                    scaleY = modalScale.value
                    rotationX = modalTiltX.value
                    translationY = modalOffsetY.value * density
                    cameraDistance = 14f * density
                    alpha = modalAlpha.value
                }
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = { /* Consume clicks on modal card */ }
                )
        ) {
            content()
        }
    }
}

@Composable
private fun AnimatedSettingsPopover(
    expanded: Boolean,
    transformOrigin: TransformOrigin = TransformOrigin(1f, 0f),
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var isMounted by remember { mutableStateOf(expanded) }
    val scaleAnim = remember { Animatable(0.80f) }
    val alphaAnim = remember { Animatable(0f) }
    val offsetYAnim = remember { Animatable(-10f) }

    LaunchedEffect(expanded) {
        if (expanded) {
            isMounted = true
            scaleAnim.snapTo(0.80f)
            alphaAnim.snapTo(0f)
            offsetYAnim.snapTo(-10f)

            launch {
                alphaAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(180, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f))
                )
            }
            launch {
                offsetYAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.76f, stiffness = 440f)
                )
            }
            scaleAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.74f, stiffness = 460f)
            )
        } else if (isMounted) {
            launch {
                scaleAnim.animateTo(
                    targetValue = 0.88f,
                    animationSpec = tween(130, easing = FastOutLinearInEasing)
                )
            }
            launch {
                offsetYAnim.animateTo(
                    targetValue = -6f,
                    animationSpec = tween(130, easing = FastOutLinearInEasing)
                )
            }
            alphaAnim.animateTo(
                targetValue = 0f,
                animationSpec = tween(120, easing = FastOutLinearInEasing)
            )
            isMounted = false
        }
    }

    if (!isMounted) return

    Box(
        modifier = modifier
            .zIndex(45f)
            .graphicsLayer {
                this.transformOrigin = transformOrigin
                scaleX = scaleAnim.value
                scaleY = scaleAnim.value
                translationY = offsetYAnim.value * density
                alpha = alphaAnim.value
            }
            .settingsGlassSurface(
                cornerRadius = 15.dp,
                fillAlpha = 0.94f,
                sheenTopAlpha = 0.065f,
                sheenBottomAlpha = 0.025f,
                rimTopAlpha = 0.24f,
                rimMidAlpha = 0.08f,
                rimBottomAlpha = 0.16f,
                includeOuterHalo = true
            )
    ) {
        content()
    }
}
