package com.clotube.desktop.media

import com.clotube.desktop.data.DesktopAppSettings
import com.sun.management.OperatingSystemMXBean
import java.lang.management.ManagementFactory

object VideoPlayerFactory {
    private const val GIB = 1024L * 1024L * 1024L

    fun computeSafeBackBufferMb(): Int {
        return try {
            val bean = ManagementFactory.getOperatingSystemMXBean()
            val totalBytes = if (bean is OperatingSystemMXBean) bean.totalMemorySize else -1L
            when {
                totalBytes <= 0L -> 128
                totalBytes <= 8L * GIB -> 64
                totalBytes <= 16L * GIB -> 192
                else -> 256
            }
        } catch (_: Throwable) {
            128
        }
    }

    fun create(
        mediaUrl: String,
        initialSeekMs: Long = 0L,
        boundMediaId: String = "",
        onFirstFrame: () -> Unit = {},
        audioStreamUrl: String? = null,
        engine: VideoEngineType = DesktopAppSettings.state.videoEngine
    ): VideoPlayer {
        if (engine == VideoEngineType.LIBMPV) {
            if (LibMpvLoader.isAvailable()) {
                val config = VideoPlayerConfig(
                    mediaUrl = mediaUrl,
                    initialSeekMs = initialSeekMs,
                    boundMediaId = boundMediaId,
                    audioStreamUrl = audioStreamUrl,
                    backBufferMb = computeSafeBackBufferMb(),
                    onFirstFrame = onFirstFrame
                )
                try {
                    val mpvPlayer = LibMpvVideoPlayer(config)
                    println("[VideoPlayerFactory] Using libmpv (SW preview) with ${config.backBufferMb} MiB back-buffer")
                    return mpvPlayer
                } catch (t: Throwable) {
                    val reason = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                    System.err.println("[VideoPlayerFactory] libmpv unavailable ($reason); falling back to LIBVLC")
                }
            } else {
                println("[VideoPlayerFactory] libmpv unavailable (libmpv-2.dll not found); falling back to LIBVLC")
            }
        }
        return DirectMemoryVideoPlayer(
            mediaUrl = mediaUrl,
            initialSeekMs = initialSeekMs,
            boundMediaId = boundMediaId,
            onFirstFrame = onFirstFrame,
            audioStreamUrl = audioStreamUrl
        )
    }
}
