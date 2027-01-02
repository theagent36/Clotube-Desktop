package com.clotube.desktop.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

enum class PlayPauseFeedbackAction {
    PLAY,
    PAUSE
}

@Composable
fun PlayPauseBezelOverlay(
    action: PlayPauseFeedbackAction?,
    triggerKey: Int,
    isCompact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val progress = remember { Animatable(0f) }
    var isAnimating by remember { mutableStateOf(false) }

    LaunchedEffect(triggerKey) {
        if (action == null || triggerKey <= 0) {
            isAnimating = false
            return@LaunchedEffect
        }
        isAnimating = true
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 480, easing = LinearEasing)
        )
        isAnimating = false
    }

    if (!isAnimating || action == null || triggerKey <= 0) return

    val bezelSize = if (isCompact) 56.dp else 72.dp
    val iconSize = if (isCompact) 28.dp else 36.dp

    Box(
        modifier = modifier
            .size(bezelSize)
            .graphicsLayer {
                val t = progress.value
                val easedOut = 1f - (1f - t) * (1f - t)
                val scale = 0.78f + (0.70f * easedOut)
                scaleX = scale
                scaleY = scale
                alpha = if (t < 0.12f) {
                    (t / 0.12f) * 0.90f
                } else {
                    ((1f - t) / 0.88f).coerceIn(0f, 1f) * 0.90f
                }
            }
            .background(color = Color(0x8C000000), shape = CircleShape)
            .border(BorderStroke(1.dp, Color(0x1FFFFFFF)), shape = CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = when (action) {
                PlayPauseFeedbackAction.PLAY -> Icons.Rounded.PlayArrow
                PlayPauseFeedbackAction.PAUSE -> Icons.Rounded.Pause
            },
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(iconSize)
        )
    }
}
