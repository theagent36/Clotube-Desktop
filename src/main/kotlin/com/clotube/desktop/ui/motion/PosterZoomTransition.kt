package com.clotube.desktop.ui.motion

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize

data class PosterLaunchSpec(
    val mediaId: String,
    val sourceBounds: Rect,
    val posterUrl: String?,
    val fallbackPosterUrl: String?,
    val timestampMs: Long = System.currentTimeMillis()
)

class PosterTransitionState {
    var activeSpec by mutableStateOf<PosterLaunchSpec?>(null)
        private set

    var viewportSize by mutableStateOf(IntSize.Zero)

    fun launchFrom(
        mediaId: String,
        bounds: Rect?,
        posterUrl: String?,
        fallbackPosterUrl: String? = null
    ) {
        if (bounds != null && bounds.width > 1f && bounds.height > 1f) {
            activeSpec = PosterLaunchSpec(
                mediaId = mediaId,
                sourceBounds = bounds,
                posterUrl = posterUrl,
                fallbackPosterUrl = fallbackPosterUrl
            )
        }
    }

    fun clear() {
        activeSpec = null
    }

    fun computeOriginTransform(spec: PosterLaunchSpec?): Pair<Float, TransformOrigin> {
        val rootW = viewportSize.width.toFloat()
        val rootH = viewportSize.height.toFloat()
        if (spec == null || rootW <= 1f || rootH <= 1f) {
            return 0.90f to TransformOrigin.Center
        }

        val bounds = spec.sourceBounds
        val initialScale = (bounds.width / rootW).coerceIn(0.12f, 0.32f)
        val denom = (1f - initialScale).coerceAtLeast(0.05f)

        val pivotPxX = (bounds.center.x - 0.5f * initialScale * rootW) / denom
        val pivotX = (pivotPxX / rootW).coerceIn(0f, 1f)
        val pivotPxY = (bounds.center.y - 0.5f * initialScale * rootH) / denom
        val pivotY = (pivotPxY / rootH).coerceIn(0f, 1f)

        return initialScale to TransformOrigin(pivotX, pivotY)
    }
}

val LocalPosterTransitionState = compositionLocalOf<PosterTransitionState?> { null }

fun Modifier.trackPosterBounds(
    onBoundsChanged: (Rect) -> Unit
): Modifier = composed {
    this.onGloballyPositioned { coordinates ->
        if (coordinates.isAttached) {
            val rect = coordinates.boundsInRoot()
            if (rect.width > 0f && rect.height > 0f) {
                onBoundsChanged(rect)
            }
        }
    }
}
