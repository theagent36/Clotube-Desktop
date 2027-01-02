package com.clotube.desktop.media

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.clotube.desktop.ui.components.SubtitleCue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class VideoEngineType {
    LIBVLC,
    LIBMPV
}

data class VideoPlayerConfig(
    val mediaUrl: String,
    val initialSeekMs: Long = 0L,
    val boundMediaId: String = "",
    val audioStreamUrl: String? = null,
    val backBufferMb: Int = 128,
    val onFirstFrame: () -> Unit = {}
)

interface VideoPlayerEventListener {
    fun onPlaying() {}
    fun onPaused() {}
    fun onStopped() {}
    fun onFinished() {}
    fun onBuffering(percent: Float) {}
    fun onError(message: String) {}
}

interface VideoPlayer {
    val engineType: VideoEngineType
    val handlesNativeHdrToneMapping: Boolean
        get() = false

    val mediaUrl: String
    val initialSeekMs: Long
    val boundMediaId: String
    val audioStreamUrl: String?

    val playbackSpeed: Float
    val externalSubtitleName: String?
    val externalSubtitlePath: String?
    val externalSubtitleCues: List<SubtitleCue>
    val currentSubtitleScalePercent: Int

    val currentFrame: ImageBitmap?
    val frameTick: Int
    val videoAspectRatio: Float
    val hasDetectedAspectRatio: Boolean

    var isPlaying: Boolean
    var isBuffering: Boolean
    val hasPlaybackError: Boolean
    var isFirstFrameRendered: Boolean

    var currentTimeMs: Long
    var totalDurationMs: Long
    var positionFraction: Float

    val isResumeSeekSettled: Boolean
    val isTargetFrameReady: Boolean
    val isPlaybackFrameReady: Boolean
    val isDisposed: Boolean
    val intendedPlayingState: Boolean?

    val volume: Int
    val isMuted: Boolean

    val lastTrackSwitchEpochMs: Long
    var onUserTogglePlayPause: ((targetIsPlaying: Boolean, posMs: Long) -> Unit)?
    var onLocalTrackSwitchStart: (() -> Unit)?

    fun setPlaybackRate(rate: Float)
    fun applyTemporarySyncRate(rate: Float) {
        setPlaybackRate(rate)
    }

    fun seekToFraction(fraction: Float, isUserScrub: Boolean = true)
    fun seekToTime(timeMs: Long, isUserScrub: Boolean = true)
    fun seekToTime(timeMs: Long, isUserScrub: Boolean, exact: Boolean) {
        seekToTime(timeMs, isUserScrub)
    }

    fun seekRelative(deltaMs: Long) {
        val total = totalDurationMs
        val target = if (total > 0L) {
            (currentTimeMs + deltaMs).coerceIn(0L, total)
        } else {
            (currentTimeMs + deltaMs).coerceAtLeast(0L)
        }
        seekToTime(target, isUserScrub = true)
    }

    fun play()
    fun pause()
    fun stop() {
        pause()
    }

    fun togglePlayPauseAndReturnTarget(notifyCallback: Boolean = false): Boolean
    fun togglePlayPause()

    fun setMuted(muted: Boolean)
    fun toggleMute()
    fun adjustVolume(delta: Int)
    fun setVolumeLevel(vol: Int)

    fun getAudioTracks(): List<Pair<Int, String>>
    fun getSubtitleTracks(): List<Pair<Int, String>>
    fun getActiveAudioTrackId(): Int
    fun getActiveSubtitleTrackId(): Int
    fun setAudioTrack(trackId: Int, description: String = "")
    fun setSubtitleTrack(trackId: Int, description: String = "", isOff: Boolean = (trackId == -1))

    fun loadExternalSubtitle(filePath: String): Boolean
    fun reactivateExternalSubtitle(): Boolean
    fun applySubtitleScale(newScalePercent: Int)
    fun setSubtitleDelayMs(delayMs: Long) {}

    fun addPlaybackListener(listener: VideoPlayerEventListener): Boolean
    fun removePlaybackListener(listener: VideoPlayerEventListener)

    fun restartStream(
        newMediaUrl: String,
        seekMs: Long = 0L,
        newAudioStreamUrl: String? = audioStreamUrl
    )

    fun release()

    fun sampleAmbientFrame(width: Int = 24, height: Int = 14): ImageBitmap? = currentFrame

    fun getPlaybackStats(): EnginePlaybackStats = EnginePlaybackStats()

    @Composable
    fun RenderVideoContent(
        modifier: Modifier,
        contentScale: ContentScale,
        applyColorFilter: ColorFilter?
    ) {
        Canvas(modifier = modifier) {
            val tick = frameTick
            val frame = if (tick >= 0) currentFrame else null
            if (frame == null || frame.width <= 0 || frame.height <= 0 || size.width <= 0f || size.height <= 0f) {
                return@Canvas
            }

            val canvasRatio = size.width / size.height
            val frameRatio = videoAspectRatio
                .takeIf { it.isFinite() && it > 0.1f }
                ?: (frame.width.toFloat() / frame.height.toFloat())

            if (contentScale == ContentScale.FillBounds || abs(canvasRatio - frameRatio) < 0.02f) {
                drawImage(
                    image = frame,
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)),
                    colorFilter = applyColorFilter
                )
            } else {
                val scale = if (contentScale == ContentScale.Crop) {
                    max(size.width / frameRatio, size.height)
                } else {
                    min(size.width / frameRatio, size.height)
                }
                val targetW = (frameRatio * scale).roundToInt().coerceAtLeast(1)
                val targetH = scale.roundToInt().coerceAtLeast(1)
                val offsetX = ((size.width - targetW) / 2f).roundToInt()
                val offsetY = ((size.height - targetH) / 2f).roundToInt()

                drawImage(
                    image = frame,
                    dstOffset = IntOffset(offsetX, offsetY),
                    dstSize = IntSize(targetW, targetH),
                    colorFilter = applyColorFilter
                )
            }
        }
    }
}

@Composable
fun VideoPlayer.RenderVideo(
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    applyColorFilter: ColorFilter? = null
) {
    RenderVideoContent(
        modifier = modifier,
        contentScale = contentScale,
        applyColorFilter = applyColorFilter
    )
}
