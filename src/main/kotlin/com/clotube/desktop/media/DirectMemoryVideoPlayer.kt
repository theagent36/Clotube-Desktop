package com.clotube.desktop.media

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.lifecycle.MemoryTrimManager
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.PointerType
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import uk.co.caprica.vlcj.binding.support.runtime.RuntimeUtil
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.base.MediaPlayerEventListener
import uk.co.caprica.vlcj.player.embedded.EmbeddedMediaPlayer
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormat
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormatCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.RenderCallback
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private fun MediaPlayer.subtitles() = this.subpictures()

class DirectMemoryVideoPlayer(
    override val mediaUrl: String,
    override val initialSeekMs: Long = 0L,
    override val boundMediaId: String = "",
    val onFirstFrame: () -> Unit = {},
    override val audioStreamUrl: String? = null
) : VideoPlayer {
    override val engineType: VideoEngineType = VideoEngineType.LIBVLC

    val settings = DesktopAppSettings.state

    override var playbackSpeed by mutableFloatStateOf(settings.defaultSpeed)
        private set

    override var externalSubtitleName by mutableStateOf<String?>(null)
        private set
    override var externalSubtitlePath: String? = null
        private set
    override var externalSubtitleCues by mutableStateOf<List<com.clotube.desktop.ui.components.SubtitleCue>>(emptyList())
        private set

    override var currentSubtitleScalePercent by mutableIntStateOf(settings.subtitleScalePercent.coerceIn(25, 300))
        private set

    private val factory: MediaPlayerFactory by lazy {
        val isHwEnabled = settings.hardwareAcceleration
        val hwFlag = if (isHwEnabled) "--avcodec-hw=any" else "--avcodec-hw=none"

        println("[DirectMemoryVideoPlayer] Initializing LibVLC Engine: HW = $isHwEnabled ($hwFlag), Subtitle Scale = ${currentSubtitleScalePercent}%")

        MediaPlayerFactory(
            "--no-video-title-show",
            "--no-sub-autodetect-file",
            "--drop-late-frames",
            "--skip-frames",
            "--clock-jitter=0",
            "--clock-synchro=0",
            "--quiet",
            "--sub-text-scale=$currentSubtitleScalePercent",
            hwFlag
        )
    }

    val mediaPlayer: EmbeddedMediaPlayer = factory.mediaPlayers().newEmbeddedMediaPlayer()

    override var currentFrame by mutableStateOf<ImageBitmap?>(null)
        private set
    override var videoAspectRatio by mutableFloatStateOf(16f / 9f)
        private set
    override var hasDetectedAspectRatio by mutableStateOf(false)
        private set
    override var isPlaying by mutableStateOf(false)
    override var isBuffering by mutableStateOf(true)
    override var hasPlaybackError by mutableStateOf(false)
        private set
    override var isFirstFrameRendered by mutableStateOf(false)
    override var currentTimeMs by mutableLongStateOf(initialSeekMs.coerceAtLeast(0L))
    override var totalDurationMs by mutableLongStateOf(0L)
    override var positionFraction by mutableFloatStateOf(0f)

    private val targetResumeMs: Long = initialSeekMs.coerceAtLeast(0L)
    override var isResumeSeekSettled by mutableStateOf(targetResumeMs <= 1500L)
        private set
    private var postSeekFramePainted by mutableStateOf(false)

    /**
     * Strictly false while connecting, seeking to initialSeekMs, or buffering the initial frame.
     * Becomes true ONLY after:
     * 1. Native player is active (!isDisposed)
     * 2. Any initial resume seek (targetResumeMs > 1500ms) has settled at the target timestamp
     * 3. At least one decoded video frame (currentFrame != null) has painted at/after that timestamp
     * 4. LibVLC is not actively buffering the initial stream (!isBuffering || hasEverReachedReady)
     */
    private var hasEverReachedReady by mutableStateOf(false)

    override val isTargetFrameReady: Boolean
        get() {
            if (isDisposed) return false
            if (hasEverReachedReady) return true
            val readyNow = isFirstFrameRendered &&
                isResumeSeekSettled &&
                postSeekFramePainted &&
                currentFrame != null &&
                !isBuffering
            if (readyNow) {
                hasEverReachedReady = true
            }
            return readyNow
        }

    override val isPlaybackFrameReady: Boolean
        get() = isTargetFrameReady

    override var volume by mutableIntStateOf(
        if (settings.rememberVolume) DesktopTrackPreferences.stickyVolume else 100
    )

    private var _isMuted by mutableStateOf(false)
    override val isMuted: Boolean
        get() = _isMuted

    override var frameTick by mutableIntStateOf(0)
        private set

    private val frameRateMeter = FrameRateMeter()

    private val frameLock = Any()
    private var pixelBufferA: ByteArray? = null
    private var pixelBufferB: ByteArray? = null
    private var skiaBitmapA: Bitmap? = null
    private var skiaBitmapB: Bitmap? = null
    private var composeBitmapA: ImageBitmap? = null
    private var composeBitmapB: ImageBitmap? = null
    private var useBufferA: Boolean = true
    private var imageInfo: ImageInfo? = null
    private var nativePitch: Int = 0

    private val nativeLifecycleLock = Any()
    private val isReleased = AtomicBoolean(false)

    override val isDisposed: Boolean
        get() = isReleased.get()
    private val hasAppliedPreferences = AtomicBoolean(false)
    private val hasAppliedInitialSeek = AtomicBoolean(false)
    @Volatile
    private var desiredPlayingState: Boolean? = null
    override val intendedPlayingState: Boolean?
        get() = desiredPlayingState
    @Volatile
    override var onUserTogglePlayPause: ((targetIsPlaying: Boolean, posMs: Long) -> Unit)? = null
    @Volatile
    private var userSelectedAudioTrackId: Int = -1
    @Volatile
    private var selectedAudioTrackId: Int = -1
    @Volatile
    private var pendingSeekTargetMs: Long = -1L
    @Volatile
    private var pendingSeekFromMs: Long = -1L
    @Volatile
    private var pendingSeekSetAtMonoMs: Long = 0L
    @Volatile
    override var lastTrackSwitchEpochMs: Long = 0L
        private set
    @Volatile
    override var onLocalTrackSwitchStart: (() -> Unit)? = null
    private val eventBridges = ConcurrentHashMap<VideoPlayerEventListener, MediaPlayerEventListener>()
    private val asyncExecutor = Executors.newScheduledThreadPool(2) { r ->
        Thread(r, "Clotube-VLC-Async").apply { isDaemon = true }
    }

    private val pendingSubtitleScalePercent = java.util.concurrent.atomic.AtomicInteger(currentSubtitleScalePercent)
    private var pendingScaleFuture: java.util.concurrent.ScheduledFuture<*>? = null
    private val subScaleExecutor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "Clotube-SubScale").apply { isDaemon = true }
    }

    private fun updatePlayingState(playing: Boolean) {
        isPlaying = playing
        synchronized(nativeLifecycleLock) {
            WindowsScreenWakeLock.setPlaybackActive(this, playing && !isReleased.get())
        }
    }

    private fun updateVideoAspectRatio(rawWidth: Int, rawHeight: Int) {
        if (isDisposed || rawWidth <= 0 || rawHeight <= 0) return

        var displayRatio = rawWidth.toFloat() / rawHeight.toFloat()
        var hasValidSar = false

        // Adjust for non-square anamorphic pixels (SAR) when LibVLC track metadata exposes them.
        try {
            val vTrack = mediaPlayer.media().info()?.videoTracks()?.firstOrNull()
            if (vTrack != null) {
                val sarNum = vTrack.sampleAspectRatio()
                val sarDen = vTrack.sampleAspectRatioBase()
                if (sarNum > 0 && sarDen > 0) {
                    val sar = sarNum.toFloat() / sarDen.toFloat()
                    if (sar.isFinite() && sar in 0.5f..2.5f) {
                        displayRatio = (rawWidth.toFloat() * sar) / rawHeight.toFloat()
                        hasValidSar = true
                    }
                }
            }
        } catch (_: Throwable) {
            // Fallback to raw pixel ratio if track info is not yet ready
        }

        // Also check LibVLC's dimension helper if available and non-zero (ignore if it contradicts valid SAR)
        if (!hasValidSar) {
            try {
                val dim = mediaPlayer.video().videoDimension()
                if (dim != null && dim.width > 0 && dim.height > 0) {
                    val dimRatio = dim.width.toFloat() / dim.height.toFloat()
                    if (dimRatio.isFinite() && dimRatio in 0.5f..3.0f) {
                        displayRatio = dimRatio
                    }
                }
            } catch (_: Throwable) {}
        }

        if (!displayRatio.isFinite() || displayRatio <= 0f) return

        val clamped = displayRatio.coerceIn(0.5f, 3.0f)
        if (!hasDetectedAspectRatio || kotlin.math.abs(clamped - videoAspectRatio) > 0.01f) {
            videoAspectRatio = clamped
            hasDetectedAspectRatio = true
        }
    }

    private fun refreshAspectRatioFromPlayer(mp: MediaPlayer) {
        if (isDisposed) return
        val info = synchronized(frameLock) { imageInfo }
        if (info != null && info.width > 0 && info.height > 0) {
            updateVideoAspectRatio(info.width, info.height)
            return
        }
        try {
            val vTrack = mp.media().info()?.videoTracks()?.firstOrNull()
            if (vTrack != null && vTrack.width() > 0 && vTrack.height() > 0) {
                updateVideoAspectRatio(vTrack.width(), vTrack.height())
                return
            }
            val dim = mp.video().videoDimension()
            if (dim != null && dim.width > 0 && dim.height > 0) {
                updateVideoAspectRatio(dim.width, dim.height)
            }
        } catch (_: Throwable) {}
    }

    private fun checkAndApplyInitialSeek(mp: MediaPlayer) {
        if (initialSeekMs <= 1500L) return
        if (!hasAppliedInitialSeek.compareAndSet(false, true)) return

        asyncExecutor.schedule({
            try {
                if (isDisposed) return@schedule
                var attempts = 0
                while (attempts < 35 && (!mp.status().isPlayable || !mp.status().isSeekable)) {
                    Thread.sleep(100)
                    attempts++
                }
                if (isDisposed) return@schedule

                mp.controls().setTime(initialSeekMs)
                println("[DirectMemoryVideoPlayer] Engine-level resume applied successfully at ${initialSeekMs}ms")
            } catch (t: Throwable) {
                System.err.println("[DirectMemoryVideoPlayer] Resume seek error: ${t.message}")
            }
        }, 150, TimeUnit.MILLISECONDS)
    }

    private val watchdogStarted = AtomicBoolean(false)
    private fun ensureWatchdogStarted() {
        if (targetResumeMs <= 1500L || isResumeSeekSettled) return
        if (!watchdogStarted.compareAndSet(false, true)) return

        asyncExecutor.schedule({
            try {
                var attempts = 0
                val startTime = System.currentTimeMillis()
                while (!isDisposed && !isResumeSeekSettled) {
                    val elapsed = System.currentTimeMillis() - startTime
                    val currentNativeTime = try { mediaPlayer.status().time() } catch (_: Throwable) { -1L }
                    val minAcceptable = (targetResumeMs - 3000L).coerceAtLeast(1500L)

                    if (currentNativeTime >= minAcceptable) {
                        isResumeSeekSettled = true
                        postSeekFramePainted = true
                        currentTimeMs = currentNativeTime
                        break
                    }

                    if (attempts < 3 && mediaPlayer.status().isPlayable) {
                        try {
                            mediaPlayer.controls().setTime(targetResumeMs)
                            attempts++
                        } catch (_: Throwable) {}
                    }

                    if (elapsed >= 3500L) {
                        println("[DirectMemoryVideoPlayer] Watchdog latch released after 3.5s timeout (target: ${targetResumeMs}ms, actual: ${currentNativeTime}ms)")
                        isResumeSeekSettled = true
                        postSeekFramePainted = true
                        break
                    }
                    Thread.sleep(250)
                }
            } catch (t: Throwable) {
                isResumeSeekSettled = true
                postSeekFramePainted = true
            }
        }, 200, TimeUnit.MILLISECONDS)
    }

    init {
        val callbackSurface = factory.videoSurfaces().newVideoSurface(
            object : BufferFormatCallback {
                override fun getBufferFormat(sourceWidth: Int, sourceHeight: Int): BufferFormat {
                    val pitch = sourceWidth * 4
                    val byteCount = pitch * sourceHeight

                    // Enforce OPAQUE to prevent alpha dilution of video colors
                    val info = ImageInfo(
                        width = sourceWidth,
                        height = sourceHeight,
                        colorType = ColorType.BGRA_8888,
                        alphaType = ColorAlphaType.OPAQUE
                    )

                    synchronized(frameLock) {
                        nativePitch = pitch
                        imageInfo = info

                        pixelBufferA = ByteArray(byteCount)
                        pixelBufferB = ByteArray(byteCount)

                        val bmpA = Bitmap().apply { allocPixels(info) }
                        val bmpB = Bitmap().apply { allocPixels(info) }

                        skiaBitmapA = bmpA
                        skiaBitmapB = bmpB
                        composeBitmapA = bmpA.asComposeImageBitmap()
                        composeBitmapB = bmpB.asComposeImageBitmap()
                    }

                    if (sourceWidth > 0 && sourceHeight > 0) {
                        updateVideoAspectRatio(sourceWidth, sourceHeight)
                    }

                    return BufferFormat(
                        "RV32",
                        sourceWidth,
                        sourceHeight,
                        intArrayOf(pitch),
                        intArrayOf(sourceHeight)
                    )
                }

                override fun allocatedBuffers(buffers: Array<out ByteBuffer>) {}
            },
            object : RenderCallback {
                override fun display(mp: MediaPlayer, nativeBuffers: Array<out ByteBuffer>, bufferFormat: BufferFormat) {
                    if (isReleased.get() || isDisposed || nativeBuffers.isEmpty()) return
                    val directBuf = nativeBuffers[0]

                    synchronized(frameLock) {
                        if (isReleased.get() || isDisposed) return
                        val info = imageInfo ?: return
                        val writeBytes = if (useBufferA) pixelBufferA else pixelBufferB
                        val writeBmp = if (useBufferA) skiaBitmapA else skiaBitmapB
                        val targetComposeBmp = if (useBufferA) composeBitmapA else composeBitmapB

                        if (writeBytes == null || writeBmp == null || targetComposeBmp == null) return

                        directBuf.rewind()
                        val remaining = directBuf.remaining().coerceAtMost(writeBytes.size)
                        directBuf.get(writeBytes, 0, remaining)

                        writeBmp.installPixels(info, writeBytes, nativePitch)
                        writeBmp.notifyPixelsChanged()

                        currentFrame = targetComposeBmp
                        useBufferA = !useBufferA
                    }

                    if (!hasDetectedAspectRatio) {
                        val info = synchronized(frameLock) { imageInfo }
                        if (info != null && info.width > 0 && info.height > 0) {
                            updateVideoAspectRatio(info.width, info.height)
                        } else if (bufferFormat.width > 0 && bufferFormat.height > 0) {
                            updateVideoAspectRatio(bufferFormat.width, bufferFormat.height)
                        }
                    }

                    if (!isFirstFrameRendered) {
                        isFirstFrameRendered = true
                        isBuffering = false
                        onFirstFrame()
                    }

                    if (isResumeSeekSettled && currentFrame != null) {
                        postSeekFramePainted = true
                        if (!isBuffering) {
                            hasEverReachedReady = true
                        }
                    } else {
                        ensureWatchdogStarted()
                    }

                    frameRateMeter.markFrame()
                    frameTick++
                }
            },
            true
        )

        mediaPlayer.videoSurface().set(callbackSurface)

        try {
            mediaPlayer.audio().setMute(false)
            mediaPlayer.audio().setVolume(volume)
        } catch (_: Throwable) {}

        val isReleasedFlag = isReleased
        fun syncDurationFromPlayer(mp: MediaPlayer) {
            if (isReleasedFlag.get() || totalDurationMs > 0L) return
            try {
                val statusLen = mp.status()?.length() ?: 0L
                if (statusLen > 0L) {
                    totalDurationMs = statusLen
                    return
                }
                val mediaDur = mp.media()?.info()?.duration() ?: 0L
                if (mediaDur > 0L) {
                    totalDurationMs = mediaDur
                }
            } catch (_: Throwable) {}
        }

        mediaPlayer.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mp: MediaPlayer) {
                if (isReleased.get()) return
                if (desiredPlayingState == false) {
                    updatePlayingState(false)
                    try {
                        asyncExecutor.execute {
                            if (isReleased.get() || desiredPlayingState != false) return@execute
                            synchronized(nativeLifecycleLock) {
                                if (isReleased.get() || desiredPlayingState != false) return@synchronized
                                try { mp.controls().setPause(true) } catch (_: Throwable) {}
                            }
                        }
                    } catch (_: Throwable) {}
                    return
                }
                syncDurationFromPlayer(mp)
                refreshAspectRatioFromPlayer(mp)
                updatePlayingState(true)
                isBuffering = false

                val startupRate = settings.defaultSpeed
                playbackSpeed = startupRate
                try {
                    if (mp.status().rate() != startupRate) {
                        mp.controls().setRate(startupRate)
                    }
                } catch (_: Throwable) {}

                if (hasAppliedPreferences.compareAndSet(false, true)) {
                    try {
                        asyncExecutor.schedule({
                            if (!isDisposed && userSelectedAudioTrackId == -1) {
                                DesktopTrackPreferences.applyStickyPreferences(this@DirectMemoryVideoPlayer)
                            } else if (!isDisposed && userSelectedAudioTrackId != -1) {
                                restoreAudioTrackIfReverted(userSelectedAudioTrackId)
                            }
                        }, 400, TimeUnit.MILLISECONDS)
                    } catch (_: Throwable) {}
                }

                val preScaleAudio = if (userSelectedAudioTrackId != -1) userSelectedAudioTrackId else -1
                LibVlcLiveSubScale.applyLiveScale(mp, currentSubtitleScalePercent)
                if (preScaleAudio != -1) {
                    schedulePostSubtitleAudioGuard(preScaleAudio)
                }

                checkAndApplyInitialSeek(mp)
            }

            override fun videoOutput(mp: MediaPlayer, newCount: Int) {
                if (isReleased.get()) return
                syncDurationFromPlayer(mp)
                if (newCount > 0) {
                    refreshAspectRatioFromPlayer(mp)
                    LibVlcLiveSubScale.applyLiveScale(mp, currentSubtitleScalePercent)
                }
            }

            override fun buffering(mp: MediaPlayer, newCache: Float) {
                if (isReleased.get()) return
                isBuffering = newCache < 100.0f
            }

            override fun paused(mp: MediaPlayer) {
                if (isReleased.get()) return
                updatePlayingState(false)
            }

            override fun stopped(mp: MediaPlayer) {
                if (isReleased.get()) return
                desiredPlayingState = null
                updatePlayingState(false)
            }

            override fun finished(mp: MediaPlayer) {
                if (isReleased.get()) return
                desiredPlayingState = null
                updatePlayingState(false)
            }

            override fun error(mp: MediaPlayer) {
                if (isReleased.get()) return
                desiredPlayingState = null
                hasPlaybackError = true
                isBuffering = false
                updatePlayingState(false)
            }

            override fun timeChanged(mp: MediaPlayer, newTime: Long) {
                if (isReleased.get()) return
                syncDurationFromPlayer(mp)
                if (!isResumeSeekSettled && targetResumeMs > 1500L) {
                    val minAcceptableMs = (targetResumeMs - 3000L).coerceAtLeast(1500L)
                    if (newTime >= minAcceptableMs) {
                        isResumeSeekSettled = true
                        currentTimeMs = newTime
                    } else {
                        // Keep currentTimeMs pinned to targetResumeMs until seek completes; never flash 00:00
                        currentTimeMs = targetResumeMs
                    }
                } else {
                    val pendingTarget = pendingSeekTargetMs
                    if (pendingTarget >= 0L) {
                        val accept = shouldAcceptSeekTimeTick(
                            newTimeMs = newTime,
                            pendingTargetMs = pendingTarget,
                            pendingFromMs = pendingSeekFromMs,
                            elapsedSinceSeekMs = (System.nanoTime() / 1_000_000L) - pendingSeekSetAtMonoMs
                        )
                        if (accept) {
                            pendingSeekTargetMs = -1L
                            currentTimeMs = newTime
                        } else {
                            // Ignore stale pre-seek LibVLC tick (e.g. old forward timestamp after seeking back).
                            currentTimeMs = pendingTarget
                        }
                    } else {
                        currentTimeMs = newTime
                    }
                }
                if (newTime in 0L..1500L && targetResumeMs > 2000L && !isResumeSeekSettled) {
                    checkAndApplyInitialSeek(mp)
                }
            }

            override fun lengthChanged(mp: MediaPlayer, newLength: Long) {
                if (isReleased.get()) return
                if (newLength > 0L) {
                    totalDurationMs = newLength
                    if (!isResumeSeekSettled && targetResumeMs > 1500L) {
                        positionFraction = (targetResumeMs.toFloat() / newLength.toFloat()).coerceIn(0f, 1f)
                    }
                    checkAndApplyInitialSeek(mp)
                } else {
                    syncDurationFromPlayer(mp)
                }
            }

            override fun positionChanged(mp: MediaPlayer, newPosition: Float) {
                if (isReleased.get()) return
                if (!isResumeSeekSettled && targetResumeMs > 1500L) {
                    if (totalDurationMs > 0L) {
                        positionFraction = (targetResumeMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
                    }
                } else if (pendingSeekTargetMs >= 0L && totalDurationMs > 0L) {
                    val impliedTimeMs = (newPosition.coerceIn(0f, 1f) * totalDurationMs).toLong()
                    val accept = shouldAcceptSeekTimeTick(
                        newTimeMs = impliedTimeMs,
                        pendingTargetMs = pendingSeekTargetMs,
                        pendingFromMs = pendingSeekFromMs,
                        elapsedSinceSeekMs = (System.nanoTime() / 1_000_000L) - pendingSeekSetAtMonoMs
                    )
                    if (accept) {
                        pendingSeekTargetMs = -1L
                        if (kotlin.math.abs(newPosition - positionFraction) >= 0.001f) {
                            positionFraction = newPosition
                        }
                    } else {
                        positionFraction = (pendingSeekTargetMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
                    }
                } else {
                    if (kotlin.math.abs(newPosition - positionFraction) >= 0.001f) {
                        positionFraction = newPosition
                    }
                }
            }
        })

        val options = buildMediaOptions(
            targetUrl = mediaUrl,
            seekMs = initialSeekMs,
            audioSlaveUrl = audioStreamUrl
        )
        mediaPlayer.media().play(mediaUrl, *options)
        MemoryTrimManager.onPlayerCreated(this)
    }

    private fun buildMediaOptions(
        targetUrl: String,
        seekMs: Long,
        audioSlaveUrl: String?,
        forceHttpReconnect: Boolean = false
    ): Array<String> {
        val isHttpStream = forceHttpReconnect ||
            targetUrl.startsWith("http://", ignoreCase = true) ||
            targetUrl.startsWith("https://", ignoreCase = true)
        val bufferMs = if (isHttpStream) 2500 else settings.bufferDepthMs
        val fileCacheMs = (bufferMs * 0.6).toInt()
        val mediaArgs = mutableListOf(
            ":network-caching=$bufferMs",
            ":file-caching=$fileCacheMs",
            ":sub-text-scale=$currentSubtitleScalePercent"
        )
        if (isHttpStream) {
            mediaArgs.add(":http-reconnect")
        }
        if (seekMs > 1500L) {
            mediaArgs.add(":start-time=${seekMs / 1000L}")
        }
        val cleanAudioSlave = audioSlaveUrl?.trim()?.takeIf { it.isNotBlank() }
        if (cleanAudioSlave != null && mediaArgs.none { it.startsWith(":input-slave=", ignoreCase = true) }) {
            mediaArgs.add(":input-slave=$cleanAudioSlave")
            println("[DirectMemoryVideoPlayer] Attached external audio slave")
        }
        return mediaArgs.toTypedArray()
    }

    override fun setPlaybackRate(rate: Float) {
        if (isDisposed) return
        playbackSpeed = rate
        try {
            mediaPlayer.controls().setRate(rate)
        } catch (_: Throwable) {}
    }

    /**
     * Applies a transient rate directly to LibVLC (e.g., Watch Party PLL drift nudging)
     * without mutating [playbackSpeed] or persisted `DesktopAppSettings.state.defaultSpeed`.
     */
    override fun applyTemporarySyncRate(rate: Float) {
        if (isDisposed) return
        val clamped = rate.coerceIn(0.5f, 2.0f)
        try {
            mediaPlayer.controls().setRate(clamped)
        } catch (_: Throwable) {}
    }

    override fun seekToFraction(fraction: Float, isUserScrub: Boolean) {
        if (isDisposed || !isFirstFrameRendered) return
        isResumeSeekSettled = true
        if (isUserScrub) {
            postSeekFramePainted = true
            hasEverReachedReady = true
        }
        try {
            if (!mediaPlayer.status().isPlayable) return
            val totalMs = if (totalDurationMs > 0L) totalDurationMs else mediaPlayer.status().length()
            if (totalMs > 0L) {
                val safeFrac = fraction.coerceIn(0f, 1f)
                val targetMs = (safeFrac * totalMs).toLong()
                pendingSeekFromMs = currentTimeMs
                pendingSeekTargetMs = targetMs
                pendingSeekSetAtMonoMs = System.nanoTime() / 1_000_000L
                mediaPlayer.controls().setTime(targetMs)
                currentTimeMs = targetMs
                positionFraction = safeFrac
            }
        } catch (_: Throwable) {}
    }

    override fun seekToTime(timeMs: Long, isUserScrub: Boolean) {
        if (isDisposed || !isFirstFrameRendered) return
        isResumeSeekSettled = true
        if (isUserScrub) {
            postSeekFramePainted = true
            hasEverReachedReady = true
        }
        try {
            if (!mediaPlayer.status().isPlayable) return
            val totalMs = if (totalDurationMs > 0L) totalDurationMs else mediaPlayer.status().length()
            val clamped = if (totalMs > 0L) timeMs.coerceIn(0L, totalMs) else timeMs.coerceAtLeast(0L)
            pendingSeekFromMs = currentTimeMs
            pendingSeekTargetMs = clamped
            pendingSeekSetAtMonoMs = System.nanoTime() / 1_000_000L
            mediaPlayer.controls().setTime(clamped)
            currentTimeMs = clamped
            if (totalMs > 0L) {
                positionFraction = (clamped.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
            }
        } catch (_: Throwable) {}
    }

    override fun play() {
        if (isDisposed) return
        desiredPlayingState = true
        updatePlayingState(true)
        try {
            asyncExecutor.execute {
                if (isReleased.get()) return@execute
                synchronized(nativeLifecycleLock) {
                    if (isReleased.get() || desiredPlayingState != true) return@synchronized
                    try {
                        if (!mediaPlayer.status().isPlaying) {
                            mediaPlayer.controls().setPause(false)
                            val stateName = mediaPlayer.status().state().name
                            if (!mediaPlayer.status().isPlaying &&
                                (stateName == "STOPPED" || stateName == "NOTHING_SPECIAL" || stateName == "ENDED")
                            ) {
                                mediaPlayer.controls().play()
                            }
                        }
                    } catch (_: Throwable) {
                        try { mediaPlayer.controls().play() } catch (_: Throwable) {}
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    override fun pause() {
        if (isDisposed) return
        desiredPlayingState = false
        updatePlayingState(false)
        try {
            asyncExecutor.execute {
                if (isReleased.get()) return@execute
                synchronized(nativeLifecycleLock) {
                    if (isReleased.get() || desiredPlayingState != false) return@synchronized
                    try {
                        // Unconditional setPause(true) — never gate behind status().isPlaying because
                        // opening/buffering streams report false and then auto-resume playing.
                        mediaPlayer.controls().setPause(true)
                    } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {}
    }

    override fun stop() {
        if (isDisposed) return
        desiredPlayingState = null
        updatePlayingState(false)
        try {
            asyncExecutor.execute {
                if (isReleased.get()) return@execute
                synchronized(nativeLifecycleLock) {
                    if (isReleased.get()) return@synchronized
                    try {
                        mediaPlayer.controls().stop()
                    } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {}
    }

    override fun togglePlayPauseAndReturnTarget(notifyCallback: Boolean): Boolean {
        if (isDisposed) return false
        val targetPlay = !(desiredPlayingState ?: isPlaying)
        val curPos = currentTimeMs
        if (targetPlay) play() else pause()
        if (notifyCallback) {
            onUserTogglePlayPause?.invoke(targetPlay, curPos)
        }
        return targetPlay
    }

    override fun togglePlayPause() {
        togglePlayPauseAndReturnTarget(notifyCallback = true)
    }

    override fun setMuted(muted: Boolean) {
        if (isDisposed) return
        _isMuted = muted
        try {
            mediaPlayer.audio().setMute(muted)
        } catch (_: Throwable) {}
    }

    override fun toggleMute() {
        if (isDisposed) return
        if (isMuted || volume == 0) {
            setMuted(false)
            if (volume == 0) setVolumeLevel(100)
        } else {
            setMuted(true)
        }
    }

    override fun adjustVolume(delta: Int) {
        if (isDisposed) return
        val nextVol = ((if (isMuted) 0 else volume) + delta).coerceIn(0, 100)
        setVolumeLevel(nextVol)
    }

    override fun setVolumeLevel(vol: Int) {
        if (isDisposed) return
        volume = vol.coerceIn(0, 100)
        DesktopTrackPreferences.saveVolume(volume)
        try {
            mediaPlayer.audio().setVolume(volume)
            if (volume > 0) {
                mediaPlayer.audio().setMute(false)
                _isMuted = false
            } else {
                mediaPlayer.audio().setMute(true)
                _isMuted = true
            }
        } catch (_: Throwable) {}
    }

    override fun getAudioTracks(): List<Pair<Int, String>> {
        if (isDisposed) return emptyList()
        return try {
            mediaPlayer.audio().trackDescriptions()?.map { it.id() to it.description() } ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    override fun getSubtitleTracks(): List<Pair<Int, String>> {
        if (isDisposed) return emptyList()
        return try {
            mediaPlayer.subtitles().trackDescriptions()?.map { it.id() to it.description() } ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun markTrackSwitchStarting() {
        lastTrackSwitchEpochMs = System.currentTimeMillis()
        try {
            onLocalTrackSwitchStart?.invoke()
        } catch (_: Throwable) {}
    }

    private fun restoreAudioTrackIfReverted(targetAudioId: Int) {
        if (isDisposed || targetAudioId == -1) return
        try {
            val actual = mediaPlayer.audio().track()
            if (actual != -1 && actual != targetAudioId) {
                mediaPlayer.audio().setTrack(targetAudioId)
                selectedAudioTrackId = targetAudioId
                println("[DirectMemoryVideoPlayer] Restored audio track $targetAudioId after silent LibVLC revert (was $actual)")
            }
        } catch (_: Throwable) {}
    }

    private fun schedulePostSubtitleAudioGuard(targetAudioId: Int) {
        if (isDisposed || targetAudioId == -1) return
        try {
            asyncExecutor.schedule({
                restoreAudioTrackIfReverted(targetAudioId)
            }, 200L, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {}
    }

    override fun setAudioTrack(trackId: Int, description: String) {
        if (isDisposed) return
        try {
            val currentNative = if (selectedAudioTrackId != -1) selectedAudioTrackId else getActiveAudioTrackId()
            userSelectedAudioTrackId = trackId
            if (trackId == currentNative) {
                if (description.isNotBlank()) {
                    DesktopTrackPreferences.saveAudioTrack(description)
                }
                return
            }
            selectedAudioTrackId = trackId
            markTrackSwitchStarting()
            mediaPlayer.audio().setTrack(trackId)
            if (description.isNotBlank()) {
                DesktopTrackPreferences.saveAudioTrack(description)
            }
            // Defer track verification so we do not compete while LibVLC flushes audio buffers.
            asyncExecutor.schedule({
                if (!isDisposed && userSelectedAudioTrackId == trackId) {
                    selectedAudioTrackId = getActiveAudioTrackId().takeIf { it != -1 } ?: trackId
                }
            }, 250L, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {}
    }

    override fun setSubtitleTrack(trackId: Int, description: String, isOff: Boolean) {
        if (isDisposed) return
        try {
            val targetAudio = if (userSelectedAudioTrackId != -1) userSelectedAudioTrackId else getActiveAudioTrackId()
            markTrackSwitchStarting()
            externalSubtitleCues = emptyList()
            externalSubtitleName = null
            mediaPlayer.subtitles().setTrack(trackId)
            schedulePostSubtitleAudioGuard(targetAudio)
            DesktopTrackPreferences.saveSubtitleTrack(description, isOff)
        } catch (_: Throwable) {}
    }

    override fun loadExternalSubtitle(filePath: String): Boolean {
        if (isDisposed) return false
        return try {
            val file = java.io.File(filePath)
            if (!file.exists()) return false

            val parsedCues = com.clotube.desktop.ui.components.SubtitleParser.parseFile(file)
            val targetAudio = if (userSelectedAudioTrackId != -1) userSelectedAudioTrackId else getActiveAudioTrackId()
            if (parsedCues.isNotEmpty()) {
                markTrackSwitchStarting()
                externalSubtitleCues = parsedCues
                externalSubtitlePath = file.absolutePath
                externalSubtitleName = file.name
                try {
                    mediaPlayer.subpictures().setTrack(-1)
                } catch (_: Throwable) {}
                schedulePostSubtitleAudioGuard(targetAudio)
                println("[DirectMemoryVideoPlayer] Loaded external subtitle (Compose canvas overlay): ${file.name} (${parsedCues.size} cues)")
                true
            } else {
                markTrackSwitchStarting()
                val success = mediaPlayer.subpictures().setSubTitleFile(file.absolutePath)
                externalSubtitlePath = file.absolutePath
                externalSubtitleName = file.name
                externalSubtitleCues = emptyList()
                schedulePostSubtitleAudioGuard(targetAudio)
                println("[DirectMemoryVideoPlayer] Loaded external subtitle (LibVLC fallback): ${file.name} (success=$success)")
                success
            }
        } catch (_: Throwable) {
            System.err.println("[DirectMemoryVideoPlayer] Failed to load subtitle file: $filePath")
            false
        }
    }

    override fun reactivateExternalSubtitle(): Boolean {
        if (isDisposed) return false
        val path = externalSubtitlePath ?: return false
        return loadExternalSubtitle(path)
    }

    override fun getActiveAudioTrackId(): Int = try {
        mediaPlayer?.audio()?.track() ?: -1
    } catch (_: Throwable) {
        -1
    }

    override fun getActiveSubtitleTrackId(): Int = try {
        mediaPlayer?.subtitles()?.track() ?: -1
    } catch (_: Throwable) {
        -1
    }

    override fun applySubtitleScale(newScalePercent: Int) {
        val clamped = newScalePercent.coerceIn(25, 300)
        currentSubtitleScalePercent = clamped
        pendingSubtitleScalePercent.set(clamped)
        if (isDisposed) return

        pendingScaleFuture?.cancel(false)
        pendingScaleFuture = try {
            subScaleExecutor.schedule({
                val targetScale = pendingSubtitleScalePercent.get()
                if (!isDisposed) {
                    val targetAudio = if (userSelectedAudioTrackId != -1) userSelectedAudioTrackId else getActiveAudioTrackId()
                    LibVlcLiveSubScale.applyLiveScale(mediaPlayer, targetScale)
                    if (targetAudio != -1) {
                        schedulePostSubtitleAudioGuard(targetAudio)
                    }
                }
            }, 30L, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            null
        }
    }

    override fun addPlaybackListener(listener: VideoPlayerEventListener): Boolean {
        if (isReleased.get()) return false
        if (eventBridges.containsKey(listener)) return true
        val adapter = object : MediaPlayerEventAdapter() {
            override fun playing(mp: MediaPlayer) {
                if (!isReleased.get()) listener.onPlaying()
            }

            override fun paused(mp: MediaPlayer) {
                if (!isReleased.get()) listener.onPaused()
            }

            override fun stopped(mp: MediaPlayer) {
                if (!isReleased.get()) listener.onStopped()
            }

            override fun finished(mp: MediaPlayer) {
                if (!isReleased.get()) listener.onFinished()
            }

            override fun buffering(mp: MediaPlayer, newCache: Float) {
                if (!isReleased.get()) listener.onBuffering(newCache)
            }

            override fun error(mp: MediaPlayer) {
                if (!isReleased.get()) listener.onError("Playback error")
            }
        }
        val existing = eventBridges.putIfAbsent(listener, adapter)
        if (existing != null) return true
        val attached = addSafeEventListener(adapter)
        if (!attached) {
            eventBridges.remove(listener, adapter)
        }
        return attached
    }

    override fun removePlaybackListener(listener: VideoPlayerEventListener) {
        val adapter = eventBridges.remove(listener) ?: return
        removeSafeEventListener(adapter)
    }

    fun addSafeEventListener(listener: uk.co.caprica.vlcj.player.base.MediaPlayerEventListener): Boolean {
        synchronized(nativeLifecycleLock) {
            if (isReleased.get()) return false
            return try {
                mediaPlayer.events().addMediaPlayerEventListener(listener)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun removeSafeEventListener(listener: uk.co.caprica.vlcj.player.base.MediaPlayerEventListener) {
        synchronized(nativeLifecycleLock) {
            if (isReleased.get()) return
            try {
                mediaPlayer.events().removeMediaPlayerEventListener(listener)
            } catch (_: Throwable) {}
        }
    }

    override fun release() {
        if (!isReleased.compareAndSet(false, true)) return
        desiredPlayingState = null
        synchronized(nativeLifecycleLock) {
            WindowsScreenWakeLock.setPlaybackActive(this, false)
        }
        synchronized(frameLock) {
            currentFrame = null
        }
        pendingScaleFuture?.cancel(false)
        subScaleExecutor.shutdownNow()
        asyncExecutor.shutdownNow()
        externalSubtitleName = null
        externalSubtitlePath = null
        externalSubtitleCues = emptyList()

        Thread({
            synchronized(nativeLifecycleLock) {
                try {
                    mediaPlayer.audio().setMute(true)
                } catch (_: Throwable) {}
                try {
                    mediaPlayer.controls().stop()
                } catch (_: Throwable) {}
                try {
                    mediaPlayer.release()
                } catch (_: Throwable) {}
                try {
                    factory.release()
                } catch (_: Throwable) {}
            }

            val oldBmpA: Bitmap?
            val oldBmpB: Bitmap?
            synchronized(frameLock) {
                currentFrame = null
                composeBitmapA = null
                composeBitmapB = null
                oldBmpA = skiaBitmapA
                oldBmpB = skiaBitmapB
                skiaBitmapA = null
                skiaBitmapB = null
                pixelBufferA = null
                pixelBufferB = null
            }
            try { oldBmpA?.close() } catch (_: Throwable) {}
            try { oldBmpB?.close() } catch (_: Throwable) {}
            MemoryTrimManager.onPlayerReleased(this)
        }, "Clotube-VLC-Release").apply {
            isDaemon = true
            start()
        }
    }

    override fun restartStream(newMediaUrl: String, seekMs: Long, newAudioStreamUrl: String?) {
        if (isReleased.get()) return
        frameRateMeter.reset()
        try {
            if (mediaPlayer.status().isPlaying) {
                mediaPlayer.controls().stop()
            }
        } catch (_: Throwable) {}

        hasPlaybackError = false
        isBuffering = true
        if (newMediaUrl != mediaUrl) {
            videoAspectRatio = 16f / 9f
            hasDetectedAspectRatio = false
        }
        val options = buildMediaOptions(
            targetUrl = newMediaUrl,
            seekMs = seekMs,
            audioSlaveUrl = newAudioStreamUrl,
            forceHttpReconnect = true
        )
        try {
            mediaPlayer.media().play(newMediaUrl, *options)
        } catch (t: Throwable) {
            System.err.println("[DirectMemoryVideoPlayer] restartStream failed: ${t.message}")
        }
    }

    override fun getPlaybackStats(): EnginePlaybackStats {
        if (isReleased.get()) return EnginePlaybackStats(engineName = "LibVLC")
        val renderedFps = frameRateMeter.getFps()
        val fallbackDim = synchronized(frameLock) {
            val info = imageInfo
            if (info != null && info.width > 0 && info.height > 0) info.width to info.height else 0 to 0
        }
        val decoderMode = if (settings.hardwareAcceleration) "Hardware (Auto)" else "Software"

        var rawCodec = ""
        var codecDesc = ""
        var videoW = fallbackDim.first
        var videoH = fallbackDim.second
        var sourceFps = 0.0
        var droppedFrames = -1L
        var inputBytesPerSec = 0.0

        synchronized(nativeLifecycleLock) {
            if (!isReleased.get()) {
                try {
                    val infoApi = mediaPlayer.media().info()
                    val vTrack = infoApi?.videoTracks()?.firstOrNull()
                    if (vTrack != null) {
                        rawCodec = vTrack.codecName().orEmpty().ifBlank { vTrack.originalCodecName().orEmpty() }
                        codecDesc = vTrack.codecDescription().orEmpty()
                        if (vTrack.width() > 0 && vTrack.height() > 0) {
                            videoW = vTrack.width()
                            videoH = vTrack.height()
                        }
                        val num = vTrack.frameRate()
                        val den = vTrack.frameRateBase()
                        if (num > 0 && den > 0) {
                            val calc = num.toDouble() / den.toDouble()
                            if (calc.isFinite() && calc in 1.0..240.0) {
                                sourceFps = calc
                            }
                        }
                    }
                    if (videoW <= 0 || videoH <= 0) {
                        val dim = mediaPlayer.video().videoDimension()
                        if (dim != null && dim.width > 0 && dim.height > 0) {
                            videoW = dim.width
                            videoH = dim.height
                        }
                    }
                    val stats = infoApi?.statistics()
                    if (stats != null) {
                        droppedFrames = stats.picturesLost().toLong().coerceAtLeast(0L)
                        // LibVLC f_input_bitrate is bytes per microsecond (MB/s).
                        val rawBitrate = stats.inputBitrate().toDouble()
                        if (rawBitrate.isFinite() && rawBitrate > 0.0) {
                            inputBytesPerSec = rawBitrate * 1_000_000.0
                        }
                    }
                } catch (_: Throwable) {}
            }
        }

        return EnginePlaybackStats(
            engineName = "LibVLC",
            videoCodec = VideoStatsFormatter.formatCodec(rawCodec, codecDesc),
            codecRaw = rawCodec,
            decoderMode = decoderMode,
            videoWidth = videoW,
            videoHeight = videoH,
            sourceFps = sourceFps,
            renderedFps = renderedFps,
            droppedFrames = droppedFrames,
            inputBitrateBytesPerSec = inputBytesPerSec,
            hdrInfo = HdrInfo(state = HdrDetectionState.UNKNOWN),
            containerHdrProbeNeeded = true
        )
    }

    private object LibVlcLiveSubScale {
        private const val VLC_VAR_TYPE_MASK = 0x00F0
        private const val VLC_VAR_INTEGER = 0x0030

        private val vlcCore: NativeLibrary? by lazy {
            try {
                NativeLibrary.getInstance("libvlccore")
            } catch (_: Throwable) {
                null
            }
        }

        private val isBadReadPtrFn: com.sun.jna.Function? by lazy {
            try {
                NativeLibrary.getInstance("kernel32").getFunction("IsBadReadPtr")
            } catch (_: Throwable) {
                null
            }
        }

        private fun isReadable(ptr: Pointer?, bytes: Long = 16L): Boolean {
            if (ptr == null || ptr == Pointer.NULL) return false
            val addr = Pointer.nativeValue(ptr)
            if (addr < 0x10000L || (addr and 0x7L) != 0L) return false
            val fn = isBadReadPtrFn ?: return true
            return try {
                fn.invokeInt(arrayOf<Any>(ptr, com.sun.jna.platform.win32.BaseTSD.SIZE_T(bytes))) == 0
            } catch (_: Throwable) {
                false
            }
        }

        fun applyLiveScale(mediaPlayer: MediaPlayer, scalePercent: Int) {
            val core = vlcCore ?: return
            val clamped = scalePercent.coerceIn(25, 300)

            try {
                val configPutInt = core.getFunction("config_PutInt")
                configPutInt.invokeVoid(arrayOf<Any>("sub-text-scale", clamped.toLong()))
            } catch (_: Throwable) {}

            val varTypeFn = try {
                core.getFunction("var_Type")
            } catch (_: Throwable) {
                return
            }

            val varSetChecked = try {
                core.getFunction("var_SetChecked")
            } catch (_: Throwable) {
                return
            }

            val mpPtr = try {
                mediaPlayer.mediaPlayerInstance()?.pointer
            } catch (_: Throwable) {
                null
            } ?: return
            if (!isReadable(mpPtr, 160L)) return

            var updatedCount = 0

            fun getObjectType(obj: Pointer?): String? {
                if (!isReadable(obj, 40L)) return null
                return try {
                    val typeStrPtr = obj!!.getPointer(0L)
                    if (!isReadable(typeStrPtr, 16L)) null else typeStrPtr.getString(0L)
                } catch (_: Throwable) {
                    null
                }
            }

            fun applyToObjectIfHasVar(obj: Pointer?) {
                if (!isReadable(obj, 40L)) return
                val target = obj ?: return
                try {
                    val existingType = varTypeFn.invokeInt(arrayOf<Any>(target, "sub-text-scale"))
                    if ((existingType and VLC_VAR_TYPE_MASK) == VLC_VAR_INTEGER) {
                        varSetChecked.invokeInt(
                            arrayOf<Any>(target, "sub-text-scale", VLC_VAR_INTEGER, clamped.toLong())
                        )
                        updatedCount++
                    }
                } catch (_: Throwable) {}
            }

            try {
                val findNameFn = core.getFunction("vlc_object_find_name")
                val releaseFn = core.getFunction("vlc_object_release")
                val vmemPtr = findNameFn.invokePointer(arrayOf<Any>(mpPtr, "vmem"))
                if (isReadable(vmemPtr, 40L) && vmemPtr != null) {
                    try {
                        applyToObjectIfHasVar(vmemPtr)
                        val parentVout = vmemPtr.getPointer(24L)
                        if (isReadable(parentVout, 40L) && parentVout != null) {
                            applyToObjectIfHasVar(parentVout)
                            val grandParent = parentVout.getPointer(24L)
                            applyToObjectIfHasVar(grandParent)
                        }
                    } finally {
                        releaseFn.invokeVoid(arrayOf<Any>(vmemPtr))
                    }
                }
            } catch (_: Throwable) {}

            if (updatedCount == 0) {
                try {
                    for (mpOffset in 40L..224L step 8L) {
                        val resPtr = mpPtr.getPointer(mpOffset)
                        if (!isReadable(resPtr, 224L)) continue
                        if (resPtr.getPointer(8L) != mpPtr) continue

                        for (resOffset in 104L..224L step 8L) {
                            val entryPtr = resPtr.getPointer(resOffset)
                            if (!isReadable(entryPtr, 40L)) continue

                            if (getObjectType(entryPtr) == "video output") {
                                applyToObjectIfHasVar(entryPtr)
                            } else {
                                val firstVout = entryPtr.getPointer(0L)
                                if (getObjectType(firstVout) == "video output") {
                                    applyToObjectIfHasVar(firstVout)
                                }
                            }
                        }
                        break
                    }
                } catch (_: Throwable) {}
            }
        }
    }
}

internal const val VLC_PENDING_SEEK_TOLERANCE_MS = 6_000L
internal const val VLC_PENDING_SEEK_SETTLE_TIMEOUT_MS = 3_500L

internal fun shouldAcceptSeekTimeTick(
    newTimeMs: Long,
    pendingTargetMs: Long,
    pendingFromMs: Long,
    elapsedSinceSeekMs: Long
): Boolean {
    if (pendingTargetMs < 0L) return true
    if (elapsedSinceSeekMs >= VLC_PENDING_SEEK_SETTLE_TIMEOUT_MS) return true
    val distToTarget = kotlin.math.abs(newTimeMs - pendingTargetMs)
    if (distToTarget <= VLC_PENDING_SEEK_TOLERANCE_MS) return true
    // If decoder clearly moved away from the old timestamp onto a keyframe closer to the target
    // (common with 8-12s GOP spacing on 4K HEVC streams), accept immediately instead of pinning.
    val distToFrom = kotlin.math.abs(newTimeMs - pendingFromMs)
    if (distToFrom > VLC_PENDING_SEEK_TOLERANCE_MS && distToTarget < distToFrom) return true
    // After seeking backward, reject queued forward timestamps from before the seek settled.
    if (pendingTargetMs < pendingFromMs && newTimeMs > pendingTargetMs + VLC_PENDING_SEEK_TOLERANCE_MS) {
        return false
    }
    // After seeking forward, reject queued backward timestamps from before the seek settled.
    if (pendingTargetMs > pendingFromMs && newTimeMs < pendingTargetMs - VLC_PENDING_SEEK_TOLERANCE_MS) {
        return false
    }
    return true
}
