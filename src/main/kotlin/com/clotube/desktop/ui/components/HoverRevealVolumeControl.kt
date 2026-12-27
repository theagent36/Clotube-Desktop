package com.clotube.desktop.ui.components

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.clotube.desktop.ui.motion.FluidMotionKit
import com.clotube.desktop.ui.motion.symbolBounce
import kotlinx.coroutines.delay

/**
 * GPU-composited hover-reveal volume control following Clotube Motion rules:
 * - Zero layout re-measurement: slider reveal uses drawWithContent(clipRect) + graphicsLayer.
 * - Trailing content (timecode / guest pill) glides smoothly right via graphicsLayer translationX.
 * - Slider ONLY opens when hovering the volume icon itself; stays open while hovering/dragging the slider.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HoverRevealVolumeControl(
    volume: Int,
    isMuted: Boolean,
    showSlider: Boolean,
    onToggleMute: () -> Unit,
    sliderWidth: Dp = 80.dp,
    iconSize: Dp = 28.dp,
    iconGlyphSize: Dp = 19.dp,
    sliderContent: @Composable (
        onHoverChange: (Boolean) -> Unit,
        onDragStateChange: (Boolean) -> Unit
    ) -> Unit,
    trailingContent: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val iconInteraction = remember { MutableInteractionSource() }
    val isIconHovered by iconInteraction.collectIsHoveredAsState()
    var isSliderHovered by remember { mutableStateOf(false) }
    var isSliderDragging by remember { mutableStateOf(false) }
    var isExpanded by remember { mutableStateOf(false) }
    var muteBounceTrigger by remember { mutableIntStateOf(0) }

    // Open strictly on volume-icon hover; keep open while pointer rests on or drags the revealed slider.
    LaunchedEffect(showSlider, isIconHovered, isSliderHovered, isSliderDragging) {
        if (!showSlider) {
            isExpanded = false
            isSliderHovered = false
            isSliderDragging = false
            return@LaunchedEffect
        }
        when {
            isIconHovered -> isExpanded = true
            isExpanded && (isSliderHovered || isSliderDragging) -> Unit
            isExpanded -> {
                delay(180L)
                isExpanded = false
                isSliderHovered = false
            }
        }
    }

    LaunchedEffect(isExpanded) {
        if (!isExpanded) {
            isSliderHovered = false
            isSliderDragging = false
        }
    }

    // Spring-driven reveal for organic slide-out; crisp decel-free collapse on exit.
    val revealProgress by animateFloatAsState(
        targetValue = if (showSlider && isExpanded) 1f else 0f,
        animationSpec = if (isExpanded) FluidMotionKit.SilkSpring
        else tween(durationMillis = 190, easing = FastOutLinearInEasing),
        label = "volume_slider_reveal"
    )
    val revealAlpha by animateFloatAsState(
        targetValue = if (showSlider && isExpanded) 1f else 0f,
        animationSpec = if (isExpanded) tween(durationMillis = 200, easing = FluidMotionKit.CinemaDecel)
        else tween(durationMillis = 150, easing = FastOutLinearInEasing),
        label = "volume_slider_alpha"
    )
    val iconHoverScale by animateFloatAsState(
        targetValue = if (isIconHovered) 1.12f else 1.0f,
        animationSpec = FluidMotionKit.SilkSpring,
        label = "volume_icon_scale"
    )

    val density = LocalDensity.current
    val slideAdvancePx = remember(sliderWidth, density) {
        with(density) { (sliderWidth + 14.dp).toPx() }
    }
    val sliderSlideOffsetPx = remember(density) {
        with(density) { 18.dp.toPx() }
    }
    val effectiveMuted = isMuted || volume <= 0

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        IconButton(
            onClick = {
                muteBounceTrigger++
                onToggleMute()
            },
            interactionSource = iconInteraction,
            modifier = Modifier
                .size(iconSize)
                .graphicsLayer {
                    scaleX = iconHoverScale
                    scaleY = iconHoverScale
                }
                .pointerHoverIcon(PointerIcon.Hand)
        ) {
            Icon(
                imageVector = when {
                    effectiveMuted -> Icons.AutoMirrored.Filled.VolumeMute
                    volume < 50 -> Icons.AutoMirrored.Filled.VolumeDown
                    else -> Icons.AutoMirrored.Filled.VolumeUp
                },
                contentDescription = "Volume",
                tint = if (isIconHovered || isExpanded) Color(0xFFF1F5F9) else Color(0xFFCBD5E1),
                modifier = Modifier
                    .size(iconGlyphSize)
                    .symbolBounce(muteBounceTrigger, peakScale = 1.24f)
            )
        }

        // Fixed anchor box: neither slider nor trailing timecode ever triggers layout re-measurement.
        Box(contentAlignment = Alignment.CenterStart) {
            if (showSlider && (isExpanded || revealProgress > 0.01f)) {
                Box(
                    modifier = Modifier
                        .padding(start = 2.dp)
                        .width(sliderWidth)
                        .height(26.dp)
                        .graphicsLayer {
                            alpha = revealAlpha.coerceIn(0f, 1f)
                            translationX = (revealProgress - 1f) * sliderSlideOffsetPx
                        }
                        .drawWithContent {
                            val clipFraction = revealProgress.coerceIn(0f, 1f)
                            if (clipFraction > 0.005f) {
                                clipRect(right = size.width * clipFraction) {
                                    this@drawWithContent.drawContent()
                                }
                            }
                        }
                        .then(
                            if (isExpanded) {
                                Modifier.pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            when (event.type) {
                                                PointerEventType.Enter,
                                                PointerEventType.Move -> isSliderHovered = true
                                                PointerEventType.Exit -> isSliderHovered = false
                                                else -> Unit
                                            }
                                        }
                                    }
                                }
                            } else {
                                Modifier
                            }
                        ),
                    contentAlignment = Alignment.CenterStart
                ) {
                    sliderContent(
                        { hovered -> isSliderHovered = hovered },
                        { dragging -> isSliderDragging = dragging }
                    )
                }
            }

            Box(
                modifier = Modifier.graphicsLayer {
                    translationX = revealProgress.coerceIn(0f, 1.05f) * slideAdvancePx
                },
                contentAlignment = Alignment.CenterStart
            ) {
                trailingContent()
            }
        }
    }
}
