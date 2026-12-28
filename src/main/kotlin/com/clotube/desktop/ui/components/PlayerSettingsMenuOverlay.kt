package com.clotube.desktop.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import com.clotube.desktop.data.DesktopAppSettings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clotube.desktop.media.VideoPlayer
import com.clotube.desktop.ui.motion.BlockTabBarMinimize
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import com.clotube.desktop.ui.utils.SubtitleFilePicker
import kotlin.math.PI
import kotlin.math.sin

enum class PlayerSettingsPage {
    ROOT,
    CAPTIONS,
    AUDIO,
    SPEED,
    WATCH_PARTY,
    INFO
}

private val MenuDividerColor = Color(0x14FFFFFF)
private val LiquidGlassBaseFill = Color(0xFA101522)
private val LiquidGlassHaloDark = Color(0x66000000)
private val LiquidGlassHaloSoft = Color(0x33000000)

/**
 * Transport-bar gear button that smoothly rotates and scales using FluidMotionKit GPU tokens.
 */
@Composable
fun SettingsGearButton(
    isOpen: Boolean,
    onClick: () -> Unit,
    size: Dp = 30.dp,
    iconSize: Dp = 19.dp,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.88f
            isHovered -> 1.14f
            else -> 1.0f
        },
        animationSpec = if (isPressed) FluidMotionKit.TactilePress else FluidMotionKit.SilkSpring,
        label = "settings_gear_scale"
    )
    val rotation by animateFloatAsState(
        targetValue = if (isOpen) 60f else 0f,
        animationSpec = FluidMotionKit.SilkSpring,
        label = "settings_gear_rotation"
    )

    // Rotate and scale directly on the Icon inside a fixed-size Box so the pivot is always
    // the exact center of the gear glyph (Material IconButton adds min-touch-target offsets).
    Box(
        modifier = modifier
            .size(size)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.Settings,
            contentDescription = if (isOpen) "Close Settings" else "Settings",
            tint = when {
                isOpen -> ClotubeStudioTokens.CinemaCobalt
                isHovered -> Color(0xFFF1F5F9)
                else -> ClotubeStudioTokens.TextSecondary
            },
            modifier = Modifier
                .size(iconSize)
                .graphicsLayer {
                    transformOrigin = TransformOrigin.Center
                    scaleX = scale
                    scaleY = scale
                    rotationZ = rotation
                }
        )
    }
}

/**
 * Unified frosted-obsidian video player settings overlay using an iOS 26/27 Liquid Glass morph:
 * - Zero layout re-measurement: the inner menu stays at crisp 1:1 scale (324.dp) while a single
 *   GPU-composited RoundRect clipPath morphs from a 30.dp droplet anchored above the gear icon
 *   into the 14.dp rounded glass panel with surface-tension spring physics.
 * - Content materializes at unstretched 1:1 scale only after the bubble expands past ~35%, and
 *   fades out first before the empty glass shell drains cleanly back into the gear button.
 * - Submenu navigation uses Direction-Aware Horizon Slide (64px) + depth cross-dissolve.
 */
@Composable
fun PlayerSettingsMenuOverlay(
    visible: Boolean,
    activePage: PlayerSettingsPage,
    onNavigatePage: (PlayerSettingsPage) -> Unit,
    player: VideoPlayer?,
    ambientEnabled: Boolean,
    onToggleAmbient: () -> Unit,
    currentSubtitleId: Int,
    currentAudioId: Int,
    currentSpeed: Float,
    onSelectSubtitle: (Int) -> Unit,
    onSelectAudio: (trackId: Int, description: String) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    watchPartyActive: Boolean = false,
    watchPartyGuestCount: Int = 0,
    watchPartyContent: (@Composable () -> Unit)? = null,
    infoContent: @Composable () -> Unit,
    maxHeight: Dp = 460.dp,
    transformOrigin: TransformOrigin = TransformOrigin(0.72f, 1.0f),
    modifier: Modifier = Modifier
) {
    // Content-retention buffer so the entire close/drain animation plays before unmounting.
    val menuTransitionState = remember { MutableTransitionState(visible) }
    menuTransitionState.targetState = visible
    var cachedPage by remember { mutableStateOf(PlayerSettingsPage.ROOT) }
    if (visible) {
        cachedPage = activePage
    }
    val displayPage = if (visible) activePage else cachedPage

    if (!menuTransitionState.currentState && !menuTransitionState.targetState) {
        return
    }

    BlockTabBarMinimize(active = true)

    val transition = rememberTransition(menuTransitionState, label = "settings_liquid_glass_transition")

    // Vertical liquid surge shoots upward first with subtle under-damped surface-tension overshoot.
    val heightProgress by transition.animateFloat(
        transitionSpec = {
            if (targetState) spring(dampingRatio = 0.70f, stiffness = 360f)
            else tween(durationMillis = 235, easing = FastOutLinearInEasing)
        },
        label = "liquid_height_progress"
    ) { isOpen -> if (isOpen) 1f else 0f }

    // Width blooms smoothly behind height like liquid tension expanding, then pinches tightly back on close.
    val widthProgress by transition.animateFloat(
        transitionSpec = {
            if (targetState) spring(dampingRatio = 0.72f, stiffness = 265f)
            else tween(durationMillis = 205, easing = FastOutLinearInEasing)
        },
        label = "liquid_width_progress"
    ) { isOpen -> if (isOpen) 1f else 0f }

    // Corner radius morphs from full circular droplet (seed/2) to crisp panel radius (14.dp).
    val cornerMorph by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 320, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 210, easing = FastOutLinearInEasing)
        },
        label = "liquid_corner_morph"
    ) { isOpen -> if (isOpen) 1f else 0f }

    // Glass shell opacity snaps up quickly so the liquid droplet reads cleanly from the very first frames.
    val shellAlpha by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 120, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 190, delayMillis = 55, easing = FastOutLinearInEasing)
        },
        label = "liquid_shell_alpha"
    ) { isOpen -> if (isOpen) 1f else 0f }

    // Content fades in ONLY after the glass bubble has opened enough so text is never clipped harshly.
    // On close, content fades out first before the empty glass shell finishes draining into the gear icon.
    val contentAlpha by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 210, delayMillis = 90, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 95, easing = FastOutLinearInEasing)
        },
        label = "liquid_content_alpha"
    ) { isOpen -> if (isOpen) 1f else 0f }

    // Subtle 1:1 vertical glide for items as they materialize inside the expanding glass.
    val contentRiseY by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 260, delayMillis = 70, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 110, easing = FastOutLinearInEasing)
        },
        label = "liquid_content_rise_y"
    ) { isOpen -> if (isOpen) 0f else 10f }

    // Tiny vertical lift detaching the droplet slightly from the gear button rim.
    val dropletLiftY by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(durationMillis = 280, easing = FluidMotionKit.CinemaDecel)
            else tween(durationMillis = 210, easing = FastOutLinearInEasing)
        },
        label = "liquid_droplet_lift_y"
    ) { isOpen -> if (isOpen) 0f else 12f }

    val speedLabel = if (currentSpeed % 1.0f == 0f) {
        "${currentSpeed.toInt()}.0x"
    } else {
        "${currentSpeed}x"
    }

    val morphPath = remember { Path() }

    Box(
        modifier = modifier
            .graphicsLayer {
                translationY = dropletLiftY * density
            }
            .drawWithContent {
                val safeShellAlpha = shellAlpha.coerceIn(0f, 1f)
                if (safeShellAlpha <= 0.005f || size.width <= 1f || size.height <= 1f) {
                    return@drawWithContent
                }

                val seedSizePx = 30.dp.toPx().coerceAtMost(minOf(size.width, size.height))
                val targetCornerPx = 14.dp.toPx().coerceAtMost(minOf(size.width, size.height) * 0.5f)
                val anchorX = size.width * transformOrigin.pivotFractionX
                val anchorY = size.height * transformOrigin.pivotFractionY

                // Allow slight organic spring overshoot while keeping bounds non-inverted.
                val startLeft = anchorX - seedSizePx * 0.5f
                val startRight = anchorX + seedSizePx * 0.5f
                val startTop = anchorY - seedSizePx
                val startBottom = anchorY

                val curLeft = startLeft + (0f - startLeft) * widthProgress
                val curRight = startRight + (size.width - startRight) * widthProgress
                val curTop = startTop + (0f - startTop) * heightProgress
                val curBottom = startBottom + (size.height - startBottom) * heightProgress

                val finalLeft = minOf(curLeft, curRight - 4f)
                val finalRight = maxOf(curRight, finalLeft + seedSizePx * 0.5f)
                val finalTop = minOf(curTop, curBottom - 4f)
                val finalBottom = maxOf(curBottom, finalTop + seedSizePx * 0.5f)
                val curW = finalRight - finalLeft
                val curH = finalBottom - finalTop

                val maxRadius = minOf(curW, curH) * 0.5f
                val cornerBase = seedSizePx * 0.5f + (targetCornerPx - seedSizePx * 0.5f) * cornerMorph.coerceIn(0f, 1f)
                val radiusPx = cornerBase.coerceIn(targetCornerPx.coerceAtMost(maxRadius), maxRadius)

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

                // Soft dynamic halo shadow that morphs in exact sync with the liquid shape.
                drawPath(
                    path = morphPath,
                    color = LiquidGlassHaloSoft.copy(alpha = LiquidGlassHaloSoft.alpha * safeShellAlpha),
                    style = Stroke(width = 10.dp.toPx())
                )
                drawPath(
                    path = morphPath,
                    color = LiquidGlassHaloDark.copy(alpha = LiquidGlassHaloDark.alpha * safeShellAlpha),
                    style = Stroke(width = 4.dp.toPx())
                )

                // Peak refractive sheen boost while the liquid surface is actively stretching.
                val avgProgress = ((widthProgress + heightProgress) * 0.5f).coerceIn(0f, 1f)
                val motionSheen = sin(avgProgress * PI).toFloat().coerceIn(0f, 1f)

                clipPath(morphPath) {
                    // Frosted obsidian glass base fill
                    drawRect(
                        color = LiquidGlassBaseFill.copy(alpha = LiquidGlassBaseFill.alpha * safeShellAlpha),
                        topLeft = Offset(finalLeft, finalTop),
                        size = Size(curW, curH)
                    )
                    // Subtle top-left-to-bottom-right liquid glass surface sheen
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = (0.045f + 0.08f * motionSheen) * safeShellAlpha),
                                Color.White.copy(alpha = 0.01f * safeShellAlpha),
                                ClotubeStudioTokens.CinemaCobalt.copy(alpha = (0.045f + 0.07f * motionSheen) * safeShellAlpha)
                            ),
                            start = Offset(finalLeft, finalTop),
                            end = Offset(finalRight, finalBottom)
                        ),
                        topLeft = Offset(finalLeft, finalTop),
                        size = Size(curW, curH)
                    )

                    // Render crisp unscaled 1:1 content inside the expanding glass clip.
                    if (contentAlpha > 0.01f) {
                        this@drawWithContent.drawContent()
                    }
                }

                // Dynamic specular glass rim that brightens during morph and settles into a hairline edge.
                val rimWidth = (1.0f + 0.5f * motionSheen).dp.toPx()
                drawPath(
                    path = morphPath,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = (0.24f + 0.24f * motionSheen) * safeShellAlpha),
                            Color.White.copy(alpha = (0.10f + 0.08f * motionSheen) * safeShellAlpha),
                            ClotubeStudioTokens.SoftIce.copy(alpha = (0.16f + 0.20f * motionSheen) * safeShellAlpha)
                        ),
                        start = Offset(finalLeft, finalTop),
                        end = Offset(finalRight, finalBottom)
                    ),
                    style = Stroke(width = rimWidth)
                )
            }
    ) {
        Box(
            modifier = Modifier
                .width(324.dp)
                .heightIn(max = maxHeight)
                .graphicsLayer {
                    alpha = contentAlpha.coerceIn(0f, 1f)
                    translationY = contentRiseY * density
                }
                .then(
                    if (visible) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { /* Consume clicks so menu stays open */ }
                    } else {
                        Modifier
                    }
                )
        ) {
            AnimatedContent(
                targetState = displayPage,
                transitionSpec = {
                    val isEnteringSubmenu = targetState != PlayerSettingsPage.ROOT && initialState == PlayerSettingsPage.ROOT
                    val slideOffset = if (isEnteringSubmenu) 64 else -64
                    (slideInHorizontally(
                        initialOffsetX = { slideOffset },
                        animationSpec = tween(durationMillis = 300, easing = FluidMotionKit.CinemaDecel)
                    ) + fadeIn(
                        animationSpec = tween(durationMillis = 240, easing = FluidMotionKit.CinemaDecel)
                    ) + scaleIn(
                        initialScale = 0.985f,
                        animationSpec = tween(durationMillis = 300, easing = FluidMotionKit.CinemaDecel)
                    )) togetherWith (slideOutHorizontally(
                        targetOffsetX = { -slideOffset },
                        animationSpec = tween(durationMillis = 220, easing = FastOutLinearInEasing)
                    ) + fadeOut(
                        animationSpec = tween(durationMillis = 160, easing = FastOutLinearInEasing)
                    )) using SizeTransform(clip = true) { _, _ ->
                        tween(durationMillis = 240, easing = FluidMotionKit.CinemaDecel)
                    }
                },
                label = "player_settings_horizon_slide"
            ) { page ->
                when (page) {
                    PlayerSettingsPage.ROOT -> {
                        SettingsRootPage(
                            player = player,
                            ambientEnabled = ambientEnabled,
                            onToggleAmbient = onToggleAmbient,
                            currentSubtitleId = currentSubtitleId,
                            currentAudioId = currentAudioId,
                            speedLabel = speedLabel,
                            showWatchParty = watchPartyContent != null,
                            watchPartyActive = watchPartyActive,
                            watchPartyGuestCount = watchPartyGuestCount,
                            onNavigatePage = onNavigatePage
                        )
                    }

                    PlayerSettingsPage.CAPTIONS -> {
                        SettingsSubmenuScaffold(
                            title = "CAPTIONS",
                            onBack = { onNavigatePage(PlayerSettingsPage.ROOT) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val activePlayer = player ?: return@clickable
                                        SubtitleFilePicker.openSubtitleDialog { path ->
                                            if (activePlayer.loadExternalSubtitle(path)) {
                                                onSelectSubtitle(-99)
                                                onNavigatePage(PlayerSettingsPage.ROOT)
                                            }
                                        }
                                    }
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "Add Subtitle File",
                                    tint = ClotubeStudioTokens.CinemaCobalt,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Add Subtitle File...",
                                    color = ClotubeStudioTokens.CinemaCobalt,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            SettingsHairline()

                            // Live Subtitle Size selector (synced with DesktopAppSettings & Ctrl+Scroll)
                            val currentScalePercent = DesktopAppSettings.state.subtitleScalePercent
                            val applyScale: (Int) -> Unit = { target ->
                                val clamped = target.coerceIn(25, 300)
                                DesktopAppSettings.update { copy(subtitleScalePercent = clamped) }
                                player?.applySubtitleScale(clamped)
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "SUBTITLE SIZE",
                                        color = ClotubeStudioTokens.TextMuted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.0.sp
                                    )
                                    Text(
                                        text = "$currentScalePercent%",
                                        color = ClotubeStudioTokens.SoftIce,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = ClotubeStudioTokens.TabularNumericStyle
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    val canDecrease = currentScalePercent > 25
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (canDecrease) ClotubeStudioTokens.ElevatedSurface else Color(0x0DFFFFFF))
                                            .clickable(enabled = canDecrease) { applyScale(currentScalePercent - 10) }
                                            .pointerHoverIcon(if (canDecrease) PointerIcon.Hand else PointerIcon.Default),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Remove,
                                            contentDescription = "Decrease subtitle size",
                                            tint = if (canDecrease) Color.White else ClotubeStudioTokens.TextMuted,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }

                                    listOf(75, 100, 125, 150).forEach { preset ->
                                        val isSelected = currentScalePercent == preset
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(26.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(
                                                    if (isSelected) ClotubeStudioTokens.StudioWhite
                                                    else ClotubeStudioTokens.ElevatedSurface
                                                )
                                                .clickable { applyScale(preset) }
                                                .pointerHoverIcon(PointerIcon.Hand),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "$preset%",
                                                color = if (isSelected) ClotubeStudioTokens.StudioWhiteInk else Color(0xFFCBD5E1),
                                                fontSize = 10.5.sp,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                style = ClotubeStudioTokens.TabularNumericStyle
                                            )
                                        }
                                    }

                                    val canIncrease = currentScalePercent < 300
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (canIncrease) ClotubeStudioTokens.ElevatedSurface else Color(0x0DFFFFFF))
                                            .clickable(enabled = canIncrease) { applyScale(currentScalePercent + 10) }
                                            .pointerHoverIcon(if (canIncrease) PointerIcon.Hand else PointerIcon.Default),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = "Increase subtitle size",
                                            tint = if (canIncrease) Color.White else ClotubeStudioTokens.TextMuted,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                            SettingsHairline()

                            player?.externalSubtitleName?.let { extName ->
                                SettingsOptionRow(
                                    label = "[External] $extName",
                                    isSelected = currentSubtitleId == -99,
                                    onClick = {
                                        onSelectSubtitle(-99)
                                        onNavigatePage(PlayerSettingsPage.ROOT)
                                    }
                                )
                            }

                            SettingsOptionRow(
                                label = "Off",
                                isSelected = currentSubtitleId == -1,
                                onClick = {
                                    onSelectSubtitle(-1)
                                    onNavigatePage(PlayerSettingsPage.ROOT)
                                }
                            )

                            val spuTracks = player?.getSubtitleTracks().orEmpty().filter { it.first != -1 }
                            spuTracks.forEach { (id, desc) ->
                                SettingsOptionRow(
                                    label = desc,
                                    isSelected = currentSubtitleId == id,
                                    onClick = {
                                        onSelectSubtitle(id)
                                        onNavigatePage(PlayerSettingsPage.ROOT)
                                    }
                                )
                            }
                        }
                    }

                    PlayerSettingsPage.AUDIO -> {
                        SettingsSubmenuScaffold(
                            title = "AUDIO TRACK",
                            onBack = { onNavigatePage(PlayerSettingsPage.ROOT) }
                        ) {
                            val audioTracks = player?.getAudioTracks().orEmpty()
                            if (audioTracks.isEmpty()) {
                                SettingsOptionRow(
                                    label = "Default Audio",
                                    isSelected = true,
                                    onClick = { onNavigatePage(PlayerSettingsPage.ROOT) }
                                )
                            } else {
                                audioTracks.forEach { (id, desc) ->
                                    SettingsOptionRow(
                                        label = desc,
                                        isSelected = id == currentAudioId,
                                        onClick = {
                                            onSelectAudio(id, desc)
                                            onNavigatePage(PlayerSettingsPage.ROOT)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    PlayerSettingsPage.SPEED -> {
                        SettingsSubmenuScaffold(
                            title = "PLAYBACK SPEED",
                            onBack = { onNavigatePage(PlayerSettingsPage.ROOT) }
                        ) {
                            listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                                val label = if (speed == 1.0f) "1.0x (Normal)" else "${speed}x"
                                SettingsOptionRow(
                                    label = label,
                                    isSelected = currentSpeed == speed,
                                    onClick = {
                                        onSelectSpeed(speed)
                                        onNavigatePage(PlayerSettingsPage.ROOT)
                                    }
                                )
                            }
                        }
                    }

                    PlayerSettingsPage.WATCH_PARTY -> {
                        SettingsSubmenuScaffold(
                            title = "WATCH TOGETHER",
                            onBack = { onNavigatePage(PlayerSettingsPage.ROOT) },
                            trailingHeader = if (watchPartyActive) {
                                {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0x1A10B981)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF10B981))
                                            )
                                            Text(
                                                text = "$watchPartyGuestCount joined",
                                                color = Color(0xFF6EE7B7),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                style = ClotubeStudioTokens.TabularNumericStyle
                                            )
                                        }
                                    }
                                }
                            } else null
                        ) {
                            watchPartyContent?.invoke()
                        }
                    }

                    PlayerSettingsPage.INFO -> {
                        SettingsSubmenuScaffold(
                            title = "PLAYBACK STATS",
                            onBack = { onNavigatePage(PlayerSettingsPage.ROOT) }
                        ) {
                            infoContent()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsRootPage(
    player: VideoPlayer?,
    ambientEnabled: Boolean,
    onToggleAmbient: () -> Unit,
    currentSubtitleId: Int,
    currentAudioId: Int,
    speedLabel: String,
    showWatchParty: Boolean,
    watchPartyActive: Boolean,
    watchPartyGuestCount: Int,
    onNavigatePage: (PlayerSettingsPage) -> Unit
) {
    val subtitleSummary = remember(player, currentSubtitleId, player?.externalSubtitleName) {
        when {
            currentSubtitleId == -99 && !player?.externalSubtitleName.isNullOrBlank() -> "External"
            currentSubtitleId == -1 -> "Off"
            else -> player?.getSubtitleTracks()?.firstOrNull { it.first == currentSubtitleId }?.second
                ?.takeIf { it.isNotBlank() } ?: "On"
        }
    }
    val audioSummary = remember(player, currentAudioId) {
        player?.getAudioTracks()?.firstOrNull { it.first == currentAudioId }?.second
            ?.takeIf { it.isNotBlank() } ?: "Default"
    }

    Column(modifier = Modifier.padding(vertical = 8.dp)) {
        Text(
            text = "SETTINGS",
            color = ClotubeStudioTokens.TextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.1.sp,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
        )
        Spacer(modifier = Modifier.height(4.dp))
        SettingsHairline()

        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            // 1. Ambient Mode (Inline GPU-animated switch)
            SettingsToggleRow(
                label = "Ambient Mode",
                icon = {
                    AmbientModeIcon(
                        tint = if (ambientEnabled) ClotubeStudioTokens.CinemaCobalt else ClotubeStudioTokens.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                checked = ambientEnabled,
                onClick = onToggleAmbient
            )

            // 2. Captions
            SettingsMenuLinkRow(
                label = "Captions",
                value = subtitleSummary,
                icon = {
                    Icon(
                        imageVector = Icons.Default.ClosedCaption,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = { onNavigatePage(PlayerSettingsPage.CAPTIONS) }
            )

            // 3. Audio Track
            SettingsMenuLinkRow(
                label = "Audio Track",
                value = audioSummary,
                icon = {
                    Icon(
                        imageVector = Icons.Default.Audiotrack,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = { onNavigatePage(PlayerSettingsPage.AUDIO) }
            )

            // 4. Playback Speed
            SettingsMenuLinkRow(
                label = "Playback Speed",
                value = speedLabel,
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = { onNavigatePage(PlayerSettingsPage.SPEED) }
            )

            // 5. Watch Party (Host Movie Player)
            if (showWatchParty) {
                SettingsMenuLinkRow(
                    label = "Watch Party",
                    value = if (watchPartyActive) "Live · $watchPartyGuestCount" else "Off",
                    valueAccent = watchPartyActive,
                    showLiveDot = watchPartyActive,
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = null,
                            tint = if (watchPartyActive) ClotubeStudioTokens.CinemaCobalt else ClotubeStudioTokens.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = { onNavigatePage(PlayerSettingsPage.WATCH_PARTY) }
                )
            }

            SettingsHairline()

            // 6. Info (Playback Stats)
            SettingsMenuLinkRow(
                label = "Info",
                value = "Stats",
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = ClotubeStudioTokens.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = { onNavigatePage(PlayerSettingsPage.INFO) }
            )
        }
    }
}

@Composable
private fun SettingsSubmenuScaffold(
    title: String,
    onBack: () -> Unit,
    trailingHeader: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Column(modifier = Modifier.padding(vertical = 8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onBack)
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = "Back to Settings",
                    tint = ClotubeStudioTokens.TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = title,
                    color = ClotubeStudioTokens.TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.9.sp
                )
            }
            trailingHeader?.invoke()
        }
        Spacer(modifier = Modifier.height(4.dp))
        SettingsHairline()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    label: String,
    icon: @Composable () -> Unit,
    checked: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val trackColor by animateColorAsState(
        targetValue = if (checked) ClotubeStudioTokens.CinemaCobalt else Color(0xFF283244),
        animationSpec = tween(durationMillis = 200, easing = FluidMotionKit.CinemaDecel),
        label = "ambient_switch_track"
    )
    val thumbProgress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = FluidMotionKit.SilkSpring,
        label = "ambient_switch_thumb"
    )
    val density = LocalDensity.current
    val thumbTravelPx = remember(density) { with(density) { 14.dp.toPx() } }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isHovered) ClotubeStudioTokens.ElevatedHover else Color.Transparent)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            icon()
            Text(
                text = label,
                color = ClotubeStudioTokens.TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Box(
            modifier = Modifier
                .width(34.dp)
                .height(20.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(trackColor),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .padding(start = 3.dp)
                    .size(14.dp)
                    .graphicsLayer {
                        translationX = thumbProgress * thumbTravelPx
                    }
                    .clip(CircleShape)
                    .background(ClotubeStudioTokens.StudioWhite)
            )
        }
    }
}

@Composable
private fun SettingsMenuLinkRow(
    label: String,
    value: String,
    icon: @Composable () -> Unit,
    valueAccent: Boolean = false,
    showLiveDot: Boolean = false,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isHovered) ClotubeStudioTokens.ElevatedHover else Color.Transparent)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            icon()
            Text(
                text = label,
                color = ClotubeStudioTokens.TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Row(
            modifier = Modifier.padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (showLiveDot) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF10B981))
                )
            }
            Text(
                text = value,
                color = if (valueAccent) Color(0xFF6EE7B7) else ClotubeStudioTokens.TextMuted,
                fontSize = 11.5.sp,
                fontWeight = if (valueAccent) FontWeight.SemiBold else FontWeight.Normal,
                style = ClotubeStudioTokens.TabularNumericStyle,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(96.dp)
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = ClotubeStudioTokens.TextMuted,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun SettingsOptionRow(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                when {
                    isSelected -> Color(0x1F5B9BF8)
                    isHovered -> ClotubeStudioTokens.ElevatedHover
                    else -> Color.Transparent
                }
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = if (isSelected) ClotubeStudioTokens.CinemaCobalt else ClotubeStudioTokens.TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (isSelected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "Selected",
                tint = ClotubeStudioTokens.CinemaCobalt,
                modifier = Modifier.padding(start = 8.dp).size(16.dp)
            )
        }
    }
}

@Composable
private fun SettingsHairline() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MenuDividerColor)
    )
}
