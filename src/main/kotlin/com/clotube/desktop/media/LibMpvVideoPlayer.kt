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
import com.clotube.desktop.lifecycle.AppLifecycleManager
import com.clotube.desktop.lifecycle.MemoryTrimManager
import com.clotube.desktop.ui.components.SubtitleCue
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

class LibMpvVideoPlayer(
    private val config: VideoPlayerConfig
) : VideoPlayer {

    companion object {
        private const val PROP_TIME_POS = 1L
        private const val PROP_DURATION = 2L
        private const val PROP_PAUSE = 3L
        private const val PROP_PAUSED_FOR_CACHE = 4L
        private const val PROP_WIDTH = 5L
        private const val PROP_HEIGHT = 6L
        private const val PROP_VIDEO_ASPECT = 7L
        private const val PROP_CORE_IDLE = 8L
        private const val PROP_EOF_REACHED = 9L
        private const val PROP_VOLUME = 10L
        private const val PROP_MUTE = 11L
        private const val PROP_SPEED = 12L
        private const val PROP_DWIDTH = 13L
        private const val PROP_DHEIGHT = 14L
        private const val PROP_VIDEO_PARAMS_W = 15L
        private const val PROP_VIDEO_PARAMS_H = 16L
        private const val PROP_HWDEC_CURRENT = 17L
        private const val RESUME_SETTLE_TOLERANCE_MS = 3000L
        private const val RESUME_WATCHDOG_TIMEOUT_MS = 3500L
        private const val SEEK_COALESCE_DELAY_MS = 200L
        private const val SEEK_COALESCE_MAX_WAIT_MS = 600L
        private const val SHORT_EXACT_SEEK_THRESHOLD_MS = 60_000L
        private const val SEEK_STALE_TIMEOUT_MS = 6000L
    }

    private val settings = DesktopAppSettings.state
    private val lib: LibMpvLibrary = LibMpvLoader.loadOrNull()
        ?: throw IllegalStateException("libmpv-2.dll is unavailable or failed to load")

    private val nativeLifecycleLock = Any()
    private val frameLock = Any()
    private val disposedFlag = AtomicBoolean(false)
    private val frameDirty = AtomicBoolean(false)
    private val renderSemaphore = Semaphore(0)
    private val hasAppliedPreferences = AtomicBoolean(false)
    private val watchdogStarted = AtomicBoolean(false)
    private val listeners = CopyOnWriteArraySet<VideoPlayerEventListener>()

    @Volatile
    private var mpvCtx: Pointer? = null

    @Volatile
    private var renderCtx: Pointer? = null

    @Volatile
    private var wglContext: WglOffscreenContext? = null

    private var glHdrActive by mutableStateOf(false)

    private val renderInitLatch = CountDownLatch(1)

    @Volatile
    private var renderInitError: Throwable? = null

    private val loggedGlStructSizes = AtomicBoolean(false)

    private var glInitParamsRef: MpvOpenGlInitParams? = null
    private var glFboStruct: MpvOpenGlFbo? = null
    private var glParamsArray: Array<MpvRenderParam>? = null
    private var swParamsArray: Array<MpvRenderParam>? = null

    @Volatile
    private var flipYMem: Memory? = null

    @Volatile
    private var apiTypeMem: Memory? = null

    @Volatile
    private var swFormatMem: Memory? = null

    @Volatile
    private var swSizeMem: Memory? = null

    @Volatile
    private var swStrideMem: Memory? = null

    @Volatile
    private var nativePixelBuf: Memory? = null

    private var pixelBufferA: ByteArray? = null
    private var pixelBufferB: ByteArray? = null
    private var skiaBitmapA: Bitmap? = null
    private var skiaBitmapB: Bitmap? = null
    private var composeBitmapA: ImageBitmap? = null
    private var composeBitmapB: ImageBitmap? = null
    private var useBufferA: Boolean = true
    private var imageInfo: ImageInfo? = null
    private var allocatedW: Int = 0
    private var allocatedH: Int = 0
    private var nativePitch: Int = 0

    private val updateCallbackCount = AtomicLong(0L)
    private val loggedFirstRender = AtomicBoolean(false)
    private val loggedFirstNonBlackFrame = AtomicBoolean(false)
    private val loggedResumeReady = AtomicBoolean(false)
    private val fallbackInitialSeekAttempted = AtomicBoolean(false)
    private val seenAnyNonBlackFrame = AtomicBoolean(false)
    private val hwdecFallbackAttempted = AtomicBoolean(false)
    private val postRestartZeroRgbCount = AtomicInteger(0)
    private val currentHwdec = AtomicReference(if (settings.hardwareAcceleration) "d3d11va-copy" else "no")

    @Volatile
    private var observedWidth: Int = 0

    @Volatile
    private var observedHeight: Int = 0

    @Volatile
    private var observedDWidth: Int = 0

    @Volatile
    private var observedDHeight: Int = 0

    @Volatile
    private var observedVideoParamsW: Int = 0

    @Volatile
    private var observedVideoParamsH: Int = 0

    @Volatile
    private var observedHwdecCurrent: String = ""

    @Volatile
    private var observedLiveTimeMs: Long = -1L

    @Volatile
    private var pendingRenderForDims: Boolean = false

    @Volatile
    private var needsPostRestartFrameRender: Boolean = false

    @Volatile
    private var pendingAudioStreamUrl: String? = config.audioStreamUrl?.trim()?.takeIf { it.isNotBlank() }

    @Volatile
    private var desiredPlayingState: Boolean? = null

    @Volatile
    private var userSelectedAudioTrackId: Int = -1

    @Volatile
    private var cachedAudioTracks: List<Pair<Int, String>> = emptyList()

    @Volatile
    private var cachedSubtitleTracks: List<Pair<Int, String>> = emptyList()

    @Volatile
    private var activeAudioTrackId: Int = -1

    @Volatile
    private var activeSubtitleTrackId: Int = -1

    @Volatile
    private var targetResumeMs: Long = config.initialSeekMs.coerceAtLeast(0L)

    @Volatile
    private var pendingSeekTargetMs: Long = if (config.initialSeekMs > 1000L) config.initialSeekMs else -1L

    @Volatile
    private var pendingSeekSetAtMs: Long = if (config.initialSeekMs > 1000L) System.currentTimeMillis() else 0L

    @Volatile
    private var isSeekInFlight: Boolean = config.initialSeekMs > 1000L

    @Volatile
    private var hasPlaybackRestartedAfterInitialSeek: Boolean = false

    @Volatile
    private var playbackRestartedAtMs: Long = 0L

    @Volatile
    private var firstPostRestartFrameMs: Long = 0L

    @Volatile
    private var postRestartFrameCount: Int = 0

    @Volatile
    private var coreIdleFlag: Boolean = true

    @Volatile
    private var mpvPausedFlag: Boolean = false

    @Volatile
    private var pausedForCacheFlag: Boolean = false

    @Volatile
    private var eofReachedFlag: Boolean = false

    @Volatile
    private var fileLoadedAtLeastOnce: Boolean = false

    @Volatile
    private var fileLoadedAtMs: Long = 0L

    // Strong reference so GC never collects the native callback passed to mpv_render_context_set_update_callback
    private val renderUpdateCallback: MpvRenderUpdateFn = object : MpvRenderUpdateFn {
        override fun invoke(cbCtx: Pointer?) {
            updateCallbackCount.incrementAndGet()
            frameDirty.set(true)
            if (renderSemaphore.availablePermits() == 0) {
                renderSemaphore.release()
            }
        }
    }

    private val seekLock = Any()
    private val seekGeneration = AtomicLong(0L)
    private val pendingTapCount = AtomicInteger(0)

    @Volatile
    private var pendingCoalescedTargetMs: Long = -1L

    @Volatile
    private var pendingBurstStartMs: Long = 0L

    @Volatile
    private var pendingBurstOriginMs: Long = -1L

    @Volatile
    private var dispatchedSeekGeneration: Long = 0L

    @Volatile
    private var dispatchedSeekTargetMs: Long = -1L

    @Volatile
    private var scheduledSeekFuture: ScheduledFuture<*>? = null

    private val seekDispatchExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "Clotube-MpvSeek").apply { isDaemon = true }
    }

    private val controlExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "Clotube-MPV-Control").apply { isDaemon = true }
    }

    private val subScaleExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "Clotube-MPV-SubScale").apply { isDaemon = true }
    }

    private val pendingSubtitleScalePercent = AtomicInteger(settings.subtitleScalePercent.coerceIn(25, 300))
    private var pendingScaleFuture: ScheduledFuture<*>? = null

    @Volatile
    private var eventThread: Thread? = null
    @Volatile
    private var renderThread: Thread? = null

    override val engineType: VideoEngineType = VideoEngineType.LIBMPV
    override val handlesNativeHdrToneMapping: Boolean
        get() = glHdrActive

    override val mediaUrl: String = config.mediaUrl
    override val initialSeekMs: Long = config.initialSeekMs
    override val boundMediaId: String = config.boundMediaId
    override val audioStreamUrl: String? = config.audioStreamUrl

    override var playbackSpeed by mutableFloatStateOf(settings.defaultSpeed.coerceIn(0.25f, 4.0f))
        private set

    override var externalSubtitleName by mutableStateOf<String?>(null)
        private set
    override var externalSubtitlePath: String? = null
        private set
    override var externalSubtitleCues by mutableStateOf<List<SubtitleCue>>(emptyList())
        private set

    override var currentSubtitleScalePercent by mutableIntStateOf(settings.subtitleScalePercent.coerceIn(25, 300))
        private set

    override var currentFrame by mutableStateOf<ImageBitmap?>(null)
        private set
    override var frameTick by mutableIntStateOf(0)
        private set
    private val frameRateMeter = FrameRateMeter()
    override var videoAspectRatio by mutableFloatStateOf(16f / 9f)
        private set
    override var hasDetectedAspectRatio by mutableStateOf(false)
        private set

    override var isPlaying by mutableStateOf(false)
    override var isBuffering by mutableStateOf(true)
    override var hasPlaybackError by mutableStateOf(false)
        private set
    override var isFirstFrameRendered by mutableStateOf(false)

    override var currentTimeMs by mutableLongStateOf(config.initialSeekMs.coerceAtLeast(0L))
    override var totalDurationMs by mutableLongStateOf(0L)
    override var positionFraction by mutableFloatStateOf(0f)

    override var isResumeSeekSettled by mutableStateOf(targetResumeMs <= 1000L)
        private set

    private var postSeekFramePainted by mutableStateOf(false)
    private var hasEverReachedReady by mutableStateOf(false)

    override val isTargetFrameReady: Boolean
        get() {
            if (isDisposed) return false
            if (hasEverReachedReady) return true
            val readyNow = hasPlaybackRestartedAfterInitialSeek &&
                isFirstFrameRendered &&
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

    override val isDisposed: Boolean
        get() = disposedFlag.get()

    override val intendedPlayingState: Boolean?
        get() = desiredPlayingState

    override var volume by mutableIntStateOf(
        if (settings.rememberVolume) DesktopTrackPreferences.stickyVolume.coerceIn(0, 100) else 100
    )
        private set

    private var _isMuted by mutableStateOf(false)
    override val isMuted: Boolean
        get() = _isMuted

    @Volatile
    override var lastTrackSwitchEpochMs: Long = 0L
        private set

    @Volatile
    override var onUserTogglePlayPause: ((targetIsPlaying: Boolean, posMs: Long) -> Unit)? = null

    @Volatile
    override var onLocalTrackSwitchStart: (() -> Unit)? = null

    init {
        val ctx = lib.mpv_create()
            ?: throw IllegalStateException("mpv_create() returned null")
        mpvCtx = ctx
        MemoryTrimManager.onPlayerCreated(this)

        try {
            val safeBackBufferMb = config.backBufferMb.coerceIn(32, 256)
            val hwdec = if (settings.hardwareAcceleration) "d3d11va-copy" else "no"
            val initialScale = currentSubtitleScalePercent / 100.0
            val initialSpeed = playbackSpeed.toDouble()

            setOption(ctx, "vo", "libmpv")
            setOption(ctx, "osc", "no")
            setOption(ctx, "osd-level", "0")
            setOption(ctx, "sub-auto", "no")
            setOption(ctx, "ytdl", "no")
            setOption(ctx, "keep-open", "no")
            setOption(ctx, "hwdec", hwdec)
            setOption(ctx, "fbo-format", "rgba16f")
            setOption(ctx, "tone-mapping", "bt.2390")
            setOption(ctx, "target-prim", "bt.709")
            setOption(ctx, "target-trc", "srgb")
            setOption(ctx, "hdr-compute-peak", "yes")
            setOption(ctx, "target-colorspace-hint", "no")
            setOption(ctx, "dither-depth", "auto")
            setOption(ctx, "cache", "yes")
            setOption(ctx, "cache-on-disk", "no")
            setOption(ctx, "demuxer-max-back-bytes", "${safeBackBufferMb}MiB")
            setOption(ctx, "demuxer-max-bytes", "48MiB")
            setOption(ctx, "stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5")
            setOption(ctx, "audio-pitch-correction", "yes")
            setOption(ctx, "sub-scale", formatDouble(initialScale))
            setOption(ctx, "volume", volume.toString())
            setOption(ctx, "mute", "no")
            setOption(ctx, "speed", formatDouble(initialSpeed))
            applyStartupLanguageOptionsLocked(ctx, isPreInit = true)
            if (targetResumeMs > 1000L) {
                setOption(ctx, "start", formatDouble(targetResumeMs / 1000.0))
            }

            val initCode = lib.mpv_initialize(ctx)
            if (initCode < 0) {
                throw IllegalStateException("mpv_initialize failed: ${formatError(initCode)}")
            }

            observeProperties(ctx)

            // All WGL/OpenGL and mpv_render_context calls are strictly confined to Clotube-MPV-Render.
            renderThread = Thread(::runRenderLoop, "Clotube-MPV-Render").apply {
                isDaemon = true
                priority = (Thread.NORM_PRIORITY + 1).coerceAtMost(Thread.MAX_PRIORITY)
                start()
            }
            val initCompleted = renderInitLatch.await(3000L, TimeUnit.MILLISECONDS)
            val initErr = renderInitError
            if (!initCompleted) {
                throw IllegalStateException("Timed out waiting for Clotube-MPV-Render initialization")
            }
            if (initErr != null || renderCtx == null) {
                throw IllegalStateException(
                    "mpv_render_context initialization failed: ${initErr?.message ?: "null renderCtx"}",
                    initErr
                )
            }

            eventThread = Thread(::runEventLoop, "Clotube-MPV-Events").apply {
                isDaemon = true
                start()
            }

            val backendLabel = if (glHdrActive) "GL HDR" else "SW"
            println(
                "[LibMpvVideoPlayer] Initialized $backendLabel engine: hwdec=$hwdec, backBuffer=${safeBackBufferMb}MiB, subScale=${currentSubtitleScalePercent}%"
            )

            applyStartupLanguageOptionsLocked(ctx, isPreInit = false)
            if (targetResumeMs > 1000L) {
                lib.mpv_set_property_string(ctx, "start", formatDouble(targetResumeMs / 1000.0))
            }
            enqueueCommand("loadfile", config.mediaUrl, "replace")
        } catch (t: Throwable) {
            cleanupFailedInit()
            throw t
        }
    }

    private fun cleanupFailedInit() {
        disposedFlag.set(true)
        cancelPendingCoalescedSeek()
        seekDispatchExecutor.shutdownNow()
        controlExecutor.shutdownNow()
        subScaleExecutor.shutdownNow()
        startDestroySequence(blockBrieflyOnCaller = true)
    }

    private fun awaitThreadExit(thread: Thread?, label: String, warnAfterMs: Long = 2000L) {
        if (thread == null || !thread.isAlive) return
        if (thread === Thread.currentThread()) {
            System.err.println("[LibMpvVideoPlayer] Refusing to self-join $label")
            return
        }
        val startMs = System.currentTimeMillis()
        var warned = false
        var interrupted = false
        try {
            while (thread.isAlive) {
                try {
                    thread.join(250L)
                } catch (_: InterruptedException) {
                    interrupted = true
                }
                if (thread.isAlive && !warned && (System.currentTimeMillis() - startMs) >= warnAfterMs) {
                    warned = true
                    System.err.println(
                        "[LibMpvVideoPlayer] Still waiting for $label to exit before mpv_terminate_destroy"
                    )
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun startDestroySequence(blockBrieflyOnCaller: Boolean) {
        val rdThread = renderThread
        val evThread = eventThread
        renderSemaphore.release()
        rdThread?.interrupt()

        val finishDestroy = {
            // Immediately mute & pause before waiting for render/event threads so audio stops right away.
            synchronized(nativeLifecycleLock) { mpvCtx }?.let { ctx ->
                try {
                    Memory(4L).use { mem ->
                        mem.setInt(0L, 1)
                        lib.mpv_set_property(ctx, "mute", MpvConst.MPV_FORMAT_FLAG, mem)
                        lib.mpv_set_property(ctx, "pause", MpvConst.MPV_FORMAT_FLAG, mem)
                    }
                } catch (_: Throwable) {}
                try { lib.mpv_wakeup(ctx) } catch (_: Throwable) {}
            }
            // Confirm Clotube-MPV-Render has completely exited FIRST so render context init/free
            // never races with mpv_terminate_destroy and mpv_render_context_free runs before core teardown.
            awaitThreadExit(rdThread, "Clotube-MPV-Render")
            synchronized(nativeLifecycleLock) { mpvCtx }?.let { ctx ->
                try { lib.mpv_wakeup(ctx) } catch (_: Throwable) {}
            }
            awaitThreadExit(evThread, "Clotube-MPV-Events")

            synchronized(nativeLifecycleLock) {
                mpvCtx?.let { ctx ->
                    try { lib.mpv_terminate_destroy(ctx) } catch (_: Throwable) {}
                }
                mpvCtx = null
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
            closeNativeMemories()
            MemoryTrimManager.onPlayerReleased(this)
        }

        if (blockBrieflyOnCaller) {
            var interrupted = false
            try {
                if (rdThread != null && rdThread !== Thread.currentThread()) {
                    try { rdThread.join(2000L) } catch (_: InterruptedException) { interrupted = true }
                }
                if (evThread != null && evThread !== Thread.currentThread()) {
                    synchronized(nativeLifecycleLock) { mpvCtx }?.let { ctx ->
                        try { lib.mpv_wakeup(ctx) } catch (_: Throwable) {}
                    }
                    try { evThread.join(1000L) } catch (_: InterruptedException) { interrupted = true }
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt()
                }
            }
            val rdExited = rdThread == null || !rdThread.isAlive
            val evExited = evThread == null || !evThread.isAlive
            if (rdExited && evExited) {
                finishDestroy()
                return
            }
            System.err.println(
                "[LibMpvVideoPlayer] Render/event thread still alive during cleanupFailedInit; deferring mpv_terminate_destroy to Clotube-MPV-Disposer"
            )
        }

        Thread(finishDestroy, "Clotube-MPV-Disposer").apply {
            isDaemon = true
            start()
        }
    }

    private fun observeProperties(ctx: Pointer) {
        lib.mpv_observe_property(ctx, PROP_TIME_POS, "time-pos", MpvConst.MPV_FORMAT_DOUBLE)
        lib.mpv_observe_property(ctx, PROP_DURATION, "duration", MpvConst.MPV_FORMAT_DOUBLE)
        lib.mpv_observe_property(ctx, PROP_PAUSE, "pause", MpvConst.MPV_FORMAT_FLAG)
        lib.mpv_observe_property(ctx, PROP_PAUSED_FOR_CACHE, "paused-for-cache", MpvConst.MPV_FORMAT_FLAG)
        lib.mpv_observe_property(ctx, PROP_WIDTH, "width", MpvConst.MPV_FORMAT_INT64)
        lib.mpv_observe_property(ctx, PROP_HEIGHT, "height", MpvConst.MPV_FORMAT_INT64)
        lib.mpv_observe_property(ctx, PROP_DWIDTH, "dwidth", MpvConst.MPV_FORMAT_INT64)
        lib.mpv_observe_property(ctx, PROP_DHEIGHT, "dheight", MpvConst.MPV_FORMAT_INT64)
        lib.mpv_observe_property(ctx, PROP_VIDEO_PARAMS_W, "video-params/w", MpvConst.MPV_FORMAT_INT64)
        lib.mpv_observe_property(ctx, PROP_VIDEO_PARAMS_H, "video-params/h", MpvConst.MPV_FORMAT_INT64)
        lib.mpv_observe_property(ctx, PROP_VIDEO_ASPECT, "video-params/aspect", MpvConst.MPV_FORMAT_DOUBLE)
        lib.mpv_observe_property(ctx, PROP_CORE_IDLE, "core-idle", MpvConst.MPV_FORMAT_FLAG)
        lib.mpv_observe_property(ctx, PROP_EOF_REACHED, "eof-reached", MpvConst.MPV_FORMAT_FLAG)
        lib.mpv_observe_property(ctx, PROP_VOLUME, "volume", MpvConst.MPV_FORMAT_DOUBLE)
        lib.mpv_observe_property(ctx, PROP_MUTE, "mute", MpvConst.MPV_FORMAT_FLAG)
        lib.mpv_observe_property(ctx, PROP_SPEED, "speed", MpvConst.MPV_FORMAT_DOUBLE)
        lib.mpv_observe_property(ctx, PROP_HWDEC_CURRENT, "hwdec-current", MpvConst.MPV_FORMAT_STRING)
    }

    private fun runEventLoop() {
        while (!disposedFlag.get()) {
            val ctx = mpvCtx ?: break
            val event = try {
                lib.mpv_wait_event(ctx, 0.25)
            } catch (_: Throwable) {
                break
            } ?: continue

            when (event.event_id) {
                MpvConst.MPV_EVENT_NONE -> continue
                MpvConst.MPV_EVENT_SHUTDOWN -> break
                MpvConst.MPV_EVENT_FILE_LOADED -> handleFileLoaded(ctx)
                MpvConst.MPV_EVENT_END_FILE -> handleEndFile(event.data)
                MpvConst.MPV_EVENT_SEEK -> {
                    val elapsedSinceTrackSwitch = if (lastTrackSwitchEpochMs > 0L) {
                        System.currentTimeMillis() - lastTrackSwitchEpochMs
                    } else {
                        Long.MAX_VALUE
                    }
                    if (pendingCoalescedTargetMs < 0L) {
                        isBuffering = shouldShowBufferingOnMpvSeek(
                            pendingSeekTargetMs = pendingSeekTargetMs,
                            elapsedSinceTrackSwitchMs = elapsedSinceTrackSwitch,
                            pausedForCache = pausedForCacheFlag
                        )
                    }
                    isSeekInFlight = true
                }
                MpvConst.MPV_EVENT_PLAYBACK_RESTART -> {
                    val wasSeeking = isSeekInFlight
                    val now = System.currentTimeMillis()
                    val liveTimeMs = synchronized(nativeLifecycleLock) {
                        mpvCtx?.let { readDoubleProperty(it, "time-pos") }?.let { sec ->
                            if (sec.isFinite() && sec >= 0.0) (sec * 1000.0).toLong() else -1L
                        } ?: -1L
                    }
                    val dispatchedGen = dispatchedSeekGeneration
                    val latestGen = seekGeneration.get()
                    val hasQueuedCoalesced = pendingCoalescedTargetMs >= 0L
                    val isLatestSeekRestart = !hasQueuedCoalesced && (dispatchedGen == 0L || dispatchedGen == latestGen)
                    val pendingTarget = if (dispatchedSeekTargetMs >= 0L) dispatchedSeekTargetMs else pendingSeekTargetMs
                    val initialToleranceMs = 15_000L
                    val nearInitialTarget = targetResumeMs > 1000L && liveTimeMs >= 0L && abs(liveTimeMs - targetResumeMs) <= initialToleranceMs
                    val initialTimedOut = fileLoadedAtMs > 0L && (now - fileLoadedAtMs) >= 8000L
                    val nearPending = pendingTarget >= 0L && liveTimeMs >= 0L && abs(liveTimeMs - pendingTarget) <= (if (!hasPlaybackRestartedAfterInitialSeek) initialToleranceMs else 2500L)
                    val pendingExpired = if (!hasPlaybackRestartedAfterInitialSeek) {
                        initialTimedOut
                    } else {
                        pendingSeekSetAtMs > 0L && (now - pendingSeekSetAtMs) >= SEEK_STALE_TIMEOUT_MS
                    }

                    if (wasSeeking) {
                        val logTarget = if (pendingTarget >= 0L) pendingTarget else liveTimeMs
                        val deltaMs = if (liveTimeMs >= 0L && logTarget >= 0L) liveTimeMs - logTarget else 0L
                        println(
                            "[LibMpvVideoPlayer] seek complete gen=$dispatchedGen liveTimeMs=$liveTimeMs targetMs=$logTarget deltaMs=$deltaMs"
                        )
                    }

                    var settledThisRestart = false
                    if (!hasPlaybackRestartedAfterInitialSeek) {
                        val initialArrived = targetResumeMs <= 1000L || nearInitialTarget || initialTimedOut
                        if (initialArrived) {
                            hasPlaybackRestartedAfterInitialSeek = true
                            playbackRestartedAtMs = now
                            if (pendingTarget >= 0L) {
                                pendingSeekTargetMs = -1L
                                dispatchedSeekTargetMs = -1L
                                isSeekInFlight = false
                            }
                            if (targetResumeMs > 1000L && liveTimeMs >= 0L) {
                                isResumeSeekSettled = true
                                currentTimeMs = liveTimeMs
                                updatePositionFraction()
                            }
                            if (targetResumeMs > 1000L && postRestartFrameCount == 0) {
                                needsPostRestartFrameRender = true
                            }
                            settledThisRestart = true
                        }
                    } else if (isLatestSeekRestart && (pendingTarget < 0L || nearPending || pendingExpired || dispatchedGen == 0L)) {
                        pendingSeekTargetMs = -1L
                        dispatchedSeekTargetMs = -1L
                        isSeekInFlight = false
                        settledThisRestart = true
                    }

                    if (settledThisRestart) {
                        isBuffering = pausedForCacheFlag
                    }
                    syncPlayingStateFromFlags()
                    nudgeRenderWorker()
                    if (isPlaying) {
                        listeners.forEach { it.onPlaying() }
                    } else if (mpvPausedFlag) {
                        listeners.forEach { it.onPaused() }
                    }
                }
                MpvConst.MPV_EVENT_PROPERTY_CHANGE -> handlePropertyChange(event.reply_userdata, event.data)
            }
        }
    }

    private fun handleFileLoaded(ctx: Pointer) {
        if (disposedFlag.get()) return
        fileLoadedAtLeastOnce = true
        fileLoadedAtMs = System.currentTimeMillis()
        eofReachedFlag = false
        hasPlaybackError = false

        val audioToAttach = pendingAudioStreamUrl
        pendingAudioStreamUrl = null
        if (!audioToAttach.isNullOrBlank()) {
            enqueueCommand("audio-add", audioToAttach, "select")
        }

        // Enforce explicit pause lock if pause() was called before FILE_LOADED
        if (desiredPlayingState == false) {
            setPropertyFlagAsync("pause", true)
        }

        if (targetResumeMs > 1000L && fallbackInitialSeekAttempted.compareAndSet(false, true)) {
            val loadedTimeSec = synchronized(nativeLifecycleLock) { readDoubleProperty(ctx, "time-pos") }
            if (!loadedTimeSec.isFinite() || loadedTimeSec < 2.0) {
                seekToTime(targetResumeMs, isUserScrub = false, exact = false)
            }
        }

        setPropertyStringAsync("sub-scale", formatDouble(currentSubtitleScalePercent / 100.0))
        refreshTracksLocked(ctx)
        nudgeRenderWorker()
        ensureResumeWatchdogStarted()

        if (hasAppliedPreferences.compareAndSet(false, true)) {
            controlExecutor.schedule({
                if (!disposedFlag.get() && userSelectedAudioTrackId == -1) {
                    DesktopTrackPreferences.applyStickyPreferences(this@LibMpvVideoPlayer)
                    refreshTracksAsync()
                }
            }, 300L, TimeUnit.MILLISECONDS)
        }
    }

    private fun handleEndFile(dataPtr: Pointer?) {
        if (disposedFlag.get()) return
        val endFile = dataPtr?.let { MpvEventEndFile(it) }
        val reason = endFile?.reason ?: MpvConst.MPV_END_FILE_REASON_EOF
        if (isSeekInFlight || pendingSeekTargetMs >= 0L) {
            System.err.println(
                "[LibMpvVideoPlayer] END_FILE during seek: reason=$reason error=${endFile?.error ?: 0} pendingSeekTargetMs=$pendingSeekTargetMs"
            )
            isSeekInFlight = false
            pendingSeekTargetMs = -1L
            dispatchedSeekTargetMs = -1L
        }
        when (reason) {
            MpvConst.MPV_END_FILE_REASON_ERROR -> {
                desiredPlayingState = null
                hasPlaybackError = true
                isBuffering = false
                updatePlayingState(false)
                val errMsg = endFile?.let { formatError(it.error) } ?: "libmpv playback error"
                listeners.forEach { it.onError(errMsg) }
            }
            MpvConst.MPV_END_FILE_REASON_EOF -> {
                desiredPlayingState = null
                eofReachedFlag = true
                isBuffering = false
                updatePlayingState(false)
                listeners.forEach { it.onFinished() }
            }
            else -> {
                updatePlayingState(false)
                listeners.forEach { it.onStopped() }
            }
        }
    }

    private fun handlePropertyChange(replyUserdata: Long, dataPtr: Pointer?) {
        if (disposedFlag.get() || dataPtr == null) return
        val prop = MpvEventProperty(dataPtr)
        val valPtr = prop.data ?: return

        when (replyUserdata) {
            PROP_TIME_POS -> if (prop.format == MpvConst.MPV_FORMAT_DOUBLE) {
                val sec = valPtr.getDouble(0L)
                if (sec.isFinite() && sec >= 0.0) {
                    val timeMs = (sec * 1000.0).toLong()
                    observedLiveTimeMs = timeMs
                    if (pendingCoalescedTargetMs >= 0L) {
                        // Coalesced arrow burst is still accumulating; keep optimistic target visible.
                        return
                    }
                    val pendingTarget = pendingSeekTargetMs
                    if (pendingTarget >= 0L) {
                        val ageMs = System.currentTimeMillis() - pendingSeekSetAtMs
                        val diffMs = abs(timeMs - pendingTarget)
                        val latestSeekActive = dispatchedSeekGeneration == 0L || dispatchedSeekGeneration == seekGeneration.get()
                        if ((latestSeekActive && diffMs <= 2500L) || ageMs >= SEEK_STALE_TIMEOUT_MS) {
                            pendingSeekTargetMs = -1L
                            dispatchedSeekTargetMs = -1L
                            isSeekInFlight = false
                            currentTimeMs = timeMs
                        } else if (ageMs < SEEK_STALE_TIMEOUT_MS) {
                            // Ignore stale pre-seek time-pos / transient 0.0 while HTTP 206 seek is in flight
                            return
                        }
                    } else if (!isResumeSeekSettled && targetResumeMs > 1000L) {
                        val minAcceptable = (targetResumeMs - RESUME_SETTLE_TOLERANCE_MS).coerceAtLeast(1000L)
                        if (timeMs >= minAcceptable) {
                            isResumeSeekSettled = true
                            currentTimeMs = timeMs
                        } else {
                            currentTimeMs = targetResumeMs
                        }
                    } else {
                        currentTimeMs = timeMs
                    }
                    updatePositionFraction()
                }
            }
            PROP_DURATION -> if (prop.format == MpvConst.MPV_FORMAT_DOUBLE) {
                val sec = valPtr.getDouble(0L)
                if (sec.isFinite() && sec > 0.0) {
                    totalDurationMs = (sec * 1000.0).toLong()
                    updatePositionFraction()
                }
            }
            PROP_PAUSE -> if (prop.format == MpvConst.MPV_FORMAT_FLAG) {
                val paused = valPtr.getInt(0L) != 0
                mpvPausedFlag = paused
                if (desiredPlayingState == false && !paused) {
                    setPropertyFlagAsync("pause", true)
                    updatePlayingState(false)
                } else {
                    syncPlayingStateFromFlags()
                    if (paused) listeners.forEach { it.onPaused() } else if (isPlaying) listeners.forEach { it.onPlaying() }
                }
            }
            PROP_PAUSED_FOR_CACHE -> if (prop.format == MpvConst.MPV_FORMAT_FLAG) {
                val buffering = valPtr.getInt(0L) != 0
                pausedForCacheFlag = buffering
                isBuffering = buffering
                if (buffering) {
                    listeners.forEach { it.onBuffering(0f) }
                } else {
                    listeners.forEach { it.onBuffering(100f) }
                }
                syncPlayingStateFromFlags()
            }
            PROP_WIDTH -> if (prop.format == MpvConst.MPV_FORMAT_INT64) {
                val w = valPtr.getLong(0L).toInt()
                if (w > 0) {
                    val changed = w != observedWidth
                    observedWidth = w
                    updateAspectFromObservedDims()
                    if (changed && pendingRenderForDims) nudgeRenderWorker()
                }
            }
            PROP_HEIGHT -> if (prop.format == MpvConst.MPV_FORMAT_INT64) {
                val h = valPtr.getLong(0L).toInt()
                if (h > 0) {
                    val changed = h != observedHeight
                    observedHeight = h
                    updateAspectFromObservedDims()
                    if (changed && pendingRenderForDims) nudgeRenderWorker()
                }
            }
            PROP_DWIDTH -> if (prop.format == MpvConst.MPV_FORMAT_INT64) {
                val dw = valPtr.getLong(0L).toInt()
                if (dw > 0) {
                    val changed = dw != observedDWidth
                    observedDWidth = dw
                    if (changed && pendingRenderForDims) nudgeRenderWorker()
                }
            }
            PROP_DHEIGHT -> if (prop.format == MpvConst.MPV_FORMAT_INT64) {
                val dh = valPtr.getLong(0L).toInt()
                if (dh > 0) {
                    val changed = dh != observedDHeight
                    observedDHeight = dh
                    if (changed && pendingRenderForDims) nudgeRenderWorker()
                }
            }
            PROP_VIDEO_PARAMS_W -> if (prop.format == MpvConst.MPV_FORMAT_INT64) {
                val pw = valPtr.getLong(0L).toInt()
                if (pw > 0) {
                    val changed = pw != observedVideoParamsW
                    observedVideoParamsW = pw
                    if (changed && pendingRenderForDims) nudgeRenderWorker()
                }
            }
            PROP_VIDEO_PARAMS_H -> if (prop.format == MpvConst.MPV_FORMAT_INT64) {
                val ph = valPtr.getLong(0L).toInt()
                if (ph > 0) {
                    val changed = ph != observedVideoParamsH
                    observedVideoParamsH = ph
                    if (changed && pendingRenderForDims) nudgeRenderWorker()
                }
            }
            PROP_HWDEC_CURRENT -> if (prop.format == MpvConst.MPV_FORMAT_STRING) {
                val strPtr = runCatching { valPtr.getPointer(0L) }.getOrNull()
                observedHwdecCurrent = strPtr?.getString(0L, "UTF-8").orEmpty()
            }
            PROP_VIDEO_ASPECT -> if (prop.format == MpvConst.MPV_FORMAT_DOUBLE) {
                val aspect = valPtr.getDouble(0L).toFloat()
                if (aspect.isFinite() && aspect in 0.5f..3.0f) {
                    if (!hasDetectedAspectRatio || abs(aspect - videoAspectRatio) > 0.01f) {
                        videoAspectRatio = aspect
                        hasDetectedAspectRatio = true
                    }
                }
            }
            PROP_CORE_IDLE -> if (prop.format == MpvConst.MPV_FORMAT_FLAG) {
                coreIdleFlag = valPtr.getInt(0L) != 0
                if (coreIdleFlag && pendingCoalescedTargetMs < 0L && pendingSeekTargetMs >= 0L && (System.currentTimeMillis() - pendingSeekSetAtMs) >= SEEK_STALE_TIMEOUT_MS) {
                    pendingSeekTargetMs = -1L
                    dispatchedSeekTargetMs = -1L
                    isSeekInFlight = false
                }
                syncPlayingStateFromFlags()
            }
            PROP_EOF_REACHED -> if (prop.format == MpvConst.MPV_FORMAT_FLAG) {
                eofReachedFlag = valPtr.getInt(0L) != 0
                syncPlayingStateFromFlags()
            }
            PROP_VOLUME -> if (prop.format == MpvConst.MPV_FORMAT_DOUBLE) {
                val v = valPtr.getDouble(0L)
                if (v.isFinite()) {
                    volume = v.toInt().coerceIn(0, 100)
                }
            }
            PROP_MUTE -> if (prop.format == MpvConst.MPV_FORMAT_FLAG) {
                _isMuted = valPtr.getInt(0L) != 0
            }
            PROP_SPEED -> if (prop.format == MpvConst.MPV_FORMAT_DOUBLE) {
                // Intentionally do not overwrite playbackSpeed here so Watch Party PLL nudges never alter UI speed.
            }
        }
    }

    private fun initRenderContextOnRenderThread(): Boolean {
        val ctx = synchronized(nativeLifecycleLock) {
            if (disposedFlag.get()) null else mpvCtx
        } ?: run {
            renderInitError = IllegalStateException(
                if (disposedFlag.get()) "Player disposed before render context init" else "mpvCtx is null"
            )
            renderInitLatch.countDown()
            return false
        }

        // 1. Try off-screen WGL OpenGL + GPU HDR10 tone-mapping first
        var wgl: WglOffscreenContext? = null
        var glInitReason: String? = null
        try {
            if (loggedGlStructSizes.compareAndSet(false, true)) {
                val initSize = MpvOpenGlInitParams.nativeSize()
                val fboSize = MpvOpenGlFbo.nativeSize()
                if (initSize != 16 || fboSize != 16) {
                    throw IllegalStateException("Unexpected GL struct sizes: init=${initSize}B fbo=${fboSize}B (expected 16B each)")
                }
            }

            wgl = WglOffscreenContext.create()
            if (disposedFlag.get()) {
                throw IllegalStateException("Player disposed before GL render context init")
            }
            val glApiTypeMem = Memory((MpvConst.MPV_RENDER_API_TYPE_OPENGL.length + 1).toLong()).apply {
                setString(0L, MpvConst.MPV_RENDER_API_TYPE_OPENGL, "UTF-8")
            }
            apiTypeMem = glApiTypeMem

            val initParams = MpvOpenGlInitParams().apply {
                get_proc_address = wgl.mpvGetProcAddressFn
                get_proc_address_ctx = null
                write()
            }
            glInitParamsRef = initParams

            val createParams = MpvRenderParam.createArray(
                listOf(
                    MpvConst.MPV_RENDER_PARAM_API_TYPE to glApiTypeMem,
                    MpvConst.MPV_RENDER_PARAM_OPENGL_INIT_PARAMS to initParams.pointer
                )
            )
            val renderRef = PointerByReference()
            val rc = lib.mpv_render_context_create(renderRef, ctx, createParams[0])
            if (rc == 0 && renderRef.value != null) {
                val rCtx = renderRef.value
                wglContext = wgl
                renderCtx = rCtx
                glHdrActive = true
                // FLIP_Y = 0 so OpenGL glReadPixels row 0 matches Skia's top-left origin right-side-up.
                val localFlipY = Memory(4L).apply { setInt(0L, 0) }
                val localFbo = MpvOpenGlFbo()
                flipYMem = localFlipY
                glFboStruct = localFbo
                glParamsArray = MpvRenderParam.createArray(
                    listOf(
                        MpvConst.MPV_RENDER_PARAM_OPENGL_FBO to localFbo.pointer,
                        MpvConst.MPV_RENDER_PARAM_FLIP_Y to localFlipY
                    )
                )
                lib.mpv_render_context_set_update_callback(rCtx, renderUpdateCallback, null)
                println(
                    "[LibMpvVideoPlayer] GL HDR backend active (renderer='${wgl.rendererName}', gl='${wgl.glVersion}', pbo=${wgl.isUsingPbo}, toneMapping=bt.2390)"
                )
                renderInitLatch.countDown()
                return true
            }
            glInitReason = "mpv_render_context_create(opengl) rc=$rc (${formatError(rc)})"
        } catch (t: Throwable) {
            glInitReason = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
        }

        // Clean up any partial GL context on this owning render thread before SW fallback
        renderCtx?.let { rCtx ->
            try { lib.mpv_render_context_set_update_callback(rCtx, null, null) } catch (_: Throwable) {}
            try { lib.mpv_render_context_free(rCtx) } catch (_: Throwable) {}
        }
        renderCtx = null
        try { wgl?.close() } catch (_: Throwable) {}
        wglContext = null
        glInitParamsRef = null
        glFboStruct = null
        glParamsArray = null
        try { flipYMem?.close() } catch (_: Throwable) {}
        flipYMem = null
        try { apiTypeMem?.close() } catch (_: Throwable) {}
        apiTypeMem = null
        glHdrActive = false

        if (disposedFlag.get()) {
            renderInitError = IllegalStateException("Player disposed during render context init: $glInitReason")
            renderInitLatch.countDown()
            return false
        }

        System.err.println("[LibMpvVideoPlayer] OpenGL HDR backend unavailable ($glInitReason); falling back to SW render")

        // 2. Automatic fallback to MPV_RENDER_API_TYPE_SW on the same thread
        return try {
            val swApiMem = Memory((MpvConst.MPV_RENDER_API_TYPE_SW.length + 1).toLong()).apply {
                setString(0L, MpvConst.MPV_RENDER_API_TYPE_SW, "UTF-8")
            }
            apiTypeMem = swApiMem

            val fmtMem = Memory(5L).apply {
                write(0L, byteArrayOf('b'.code.toByte(), 'g'.code.toByte(), 'r'.code.toByte(), 'a'.code.toByte(), 0), 0, 5)
            }
            swFormatMem = fmtMem
            swSizeMem = Memory(8L)
            swStrideMem = Memory(Native.SIZE_T_SIZE.toLong())

            val createParams = MpvRenderParam.createArray(
                listOf(MpvConst.MPV_RENDER_PARAM_API_TYPE to swApiMem)
            )
            if (disposedFlag.get()) {
                throw IllegalStateException("Player disposed before SW render context init")
            }
            val renderRef = PointerByReference()
            val renderCode = lib.mpv_render_context_create(renderRef, ctx, createParams[0])
            val structSize = MpvRenderParam.nativeSize()
            println(
                "[LibMpvVideoPlayer] render_context_create(sw) rc=$renderCode (${formatError(renderCode)}) structSize=$structSize hwdec-current='$observedHwdecCurrent'"
            )
            if (renderCode < 0 || renderRef.value == null) {
                throw IllegalStateException("mpv_render_context_create(sw) failed: ${formatError(renderCode)}")
            }
            val rCtx = renderRef.value
            renderCtx = rCtx
            lib.mpv_render_context_set_update_callback(rCtx, renderUpdateCallback, null)
            renderInitLatch.countDown()
            true
        } catch (t: Throwable) {
            renderInitError = t
            renderInitLatch.countDown()
            false
        }
    }

    private fun promoteFirstFrameReadiness(now: Long = System.currentTimeMillis()) {
        if (disposedFlag.get() || !hasPlaybackRestartedAfterInitialSeek || currentFrame == null) return
        if (firstPostRestartFrameMs <= 0L) return

        if (loggedResumeReady.compareAndSet(false, true)) {
            val liveMs = observedLiveTimeMs.takeIf { it >= 0L } ?: currentTimeMs
            println(
                "[LibMpvVideoPlayer] Resume frame ready liveTimeMs=$liveMs targetMs=${config.initialSeekMs} hwdec=${currentHwdec.get()} paused=${mpvPausedFlag || desiredPlayingState == false}"
            )
        }
        if (!isFirstFrameRendered) {
            isFirstFrameRendered = true
            if (!pausedForCacheFlag) {
                isBuffering = false
            }
            config.onFirstFrame()
        }
        if (isResumeSeekSettled) {
            postSeekFramePainted = true
            if (!isBuffering) {
                hasEverReachedReady = true
            }
        } else {
            ensureResumeWatchdogStarted()
        }
    }

    private fun checkDeferredFirstFrameReadiness() {
        if (disposedFlag.get()) return
        val now = System.currentTimeMillis()
        if (targetResumeMs > 1000L && !hasPlaybackRestartedAfterInitialSeek) {
            if (fileLoadedAtMs > 0L && (now - fileLoadedAtMs) >= 8000L) {
                hasPlaybackRestartedAfterInitialSeek = true
                playbackRestartedAtMs = now
                isResumeSeekSettled = true
                pendingSeekTargetMs = -1L
                isSeekInFlight = false
                needsPostRestartFrameRender = true
                nudgeRenderWorker()
            }
            return
        }
        if (!hasPlaybackRestartedAfterInitialSeek || firstPostRestartFrameMs <= 0L) return
        if (isFirstFrameRendered && postSeekFramePainted) return
        if (currentFrame == null) return
        val isPausedNow = mpvPausedFlag || desiredPlayingState == false
        if (isPausedNow || (now - firstPostRestartFrameMs) >= 2500L) {
            promoteFirstFrameReadiness(now)
        }
    }

    private fun runRenderLoop() {
        var lastBgPerfLogMs = 0L
        try {
            if (!initRenderContextOnRenderThread()) {
                return
            }

            while (!disposedFlag.get()) {
                try {
                    if (!renderSemaphore.tryAcquire(250L, TimeUnit.MILLISECONDS)) {
                        checkDeferredFirstFrameReadiness()
                        continue
                    }
                } catch (_: InterruptedException) {
                    break
                }
                if (disposedFlag.get()) break
                if (!frameDirty.getAndSet(false)) {
                    checkDeferredFirstFrameReadiness()
                    continue
                }

                // Per libmpv render.h, Clotube-MPV-Render never acquires nativeLifecycleLock or invokes
                // blocking core APIs; renderCtx is exclusively owned by this thread and mpvCtx stays alive
                // until this thread has exited.
                val rCtx = renderCtx ?: continue
                // Set before reading dimensions so a concurrent eventThread update cannot slip past.
                pendingRenderForDims = true
                val (w, h) = resolveObservedVideoDimensions()
                if (w !in 16..8192 || h !in 16..8192) {
                    frameDirty.set(true)
                    checkDeferredFirstFrameReadiness()
                    continue
                }
                pendingRenderForDims = false

                if (targetResumeMs > 1000L && !hasPlaybackRestartedAfterInitialSeek) {
                    val nowPre = System.currentTimeMillis()
                    if (fileLoadedAtMs <= 0L || (nowPre - fileLoadedAtMs) < 8000L) {
                        // Do not consume updateFlags or paint/latch 00:00 frames while initial resume seek
                        // is still settling; request a post-restart redraw even if libmpv later reports flags=0.
                        needsPostRestartFrameRender = true
                        continue
                    }
                    hasPlaybackRestartedAfterInitialSeek = true
                    playbackRestartedAtMs = nowPre
                    isResumeSeekSettled = true
                    pendingSeekTargetMs = -1L
                    isSeekInFlight = false
                    needsPostRestartFrameRender = true
                }

                val updateFlags = try {
                    lib.mpv_render_context_update(rCtx)
                } catch (_: Throwable) {
                    0L
                }
                val hasFrameFlag = (updateFlags and MpvConst.MPV_RENDER_UPDATE_FRAME) != 0L
                val allowPostRestartRedraw = hasPlaybackRestartedAfterInitialSeek &&
                    needsPostRestartFrameRender &&
                    postRestartFrameCount == 0
                if (!hasFrameFlag && !allowPostRestartRedraw) {
                    checkDeferredFirstFrameReadiness()
                    continue
                }

                val stride = w * 4
                val byteCount = stride * h
                if (!ensureDoubleBuffersLocked(w, h, allocateSwNative = !glHdrActive)) continue

                val writeSlotA = synchronized(frameLock) {
                    if (disposedFlag.get()) return@synchronized null
                    useBufferA
                } ?: continue
                val info = imageInfo ?: continue
                val writeBytes = (if (writeSlotA) pixelBufferA else pixelBufferB) ?: continue
                val writeBmp = (if (writeSlotA) skiaBitmapA else skiaBitmapB) ?: continue
                val targetComposeBmp = (if (writeSlotA) composeBitmapA else composeBitmapB) ?: continue

                var renderedFrame = false
                var readyToMarkFirstFrame = false
                var shouldFallbackHwdec = false
                var renderSucceeded = true
                var renderMs = 0L
                var readbackMs = 0L

                if (glHdrActive) {
                    val wgl = wglContext ?: continue
                    val fboObj = glFboStruct ?: continue
                    val glParams = glParamsArray ?: continue
                    if (!wgl.makeCurrent()) continue

                    val fboId = try {
                        wgl.ensureTarget(w, h)
                    } catch (t: Throwable) {
                        System.err.println("[LibMpvVideoPlayer] WGL ensureTarget(${w}x${h}) failed: ${t.message}")
                        continue
                    }
                    fboObj.fbo = fboId
                    fboObj.w = w
                    fboObj.h = h
                    fboObj.internal_format = 0
                    fboObj.write()

                    val renderStartNs = System.nanoTime()
                    val rc = try {
                        lib.mpv_render_context_render(rCtx, glParams[0])
                    } catch (t: Throwable) {
                        System.err.println("[LibMpvVideoPlayer] mpv_render_context_render(gl) exception: ${t.message}")
                        -1
                    }
                    renderMs = (System.nanoTime() - renderStartNs) / 1_000_000L
                    if (rc < 0) {
                        System.err.println(
                            "[LibMpvVideoPlayer] mpv_render_context_render(gl) failed rc=$rc (${formatError(rc)}) ${w}x${h}"
                        )
                        if (currentHwdec.get() != "no") {
                            shouldFallbackHwdec = true
                        }
                        renderSucceeded = false
                    } else {
                        val readStartNs = System.nanoTime()
                        val readOk = wgl.readBgraInto(writeBytes, w, h)
                        readbackMs = (System.nanoTime() - readStartNs) / 1_000_000L
                        if (!readOk) {
                            renderSucceeded = false
                        }
                    }
                } else {
                    val buf = nativePixelBuf ?: continue
                    val swParams = swParamsArray ?: continue

                    val renderStartNs = System.nanoTime()
                    val rc = try {
                        lib.mpv_render_context_render(rCtx, swParams[0])
                    } catch (t: Throwable) {
                        System.err.println("[LibMpvVideoPlayer] mpv_render_context_render exception: ${t.message}")
                        -1
                    }
                    renderMs = (System.nanoTime() - renderStartNs) / 1_000_000L

                    if (rc < 0) {
                        System.err.println(
                            "[LibMpvVideoPlayer] mpv_render_context_render failed rc=$rc (${formatError(rc)}) ${w}x${h} stride=$stride"
                        )
                        if (currentHwdec.get() != "no") {
                            shouldFallbackHwdec = true
                        }
                        renderSucceeded = false
                    } else {
                        val readStartNs = System.nanoTime()
                        buf.read(0L, writeBytes, 0, byteCount)
                        readbackMs = (System.nanoTime() - readStartNs) / 1_000_000L
                    }
                }

                if (renderSucceeded) {
                    val now = System.currentTimeMillis()
                    if (!AppLifecycleManager.isAppActive) {
                        val totalMs = renderMs + readbackMs
                        if (totalMs >= 45L && (now - lastBgPerfLogMs) >= 5000L) {
                            lastBgPerfLogMs = now
                            println(
                                "[LibMpvVideoPlayer][BgPerf] renderMs=$renderMs readbackMs=$readbackMs totalMs=$totalMs fps=${String.format(Locale.US, "%.1f", frameRateMeter.getFps())} hwdec=${currentHwdec.get()} pbo=${wglContext?.isUsingPbo == true} glHdr=$glHdrActive"
                            )
                        }
                    }
                    val hasNonZeroRgb = hasNonZeroSampleRgb(writeBytes, byteCount)
                    val hasVisibleRgb = hasVisibleSampleRgb(writeBytes, byteCount)
                    if (loggedFirstRender.compareAndSet(false, true)) {
                        val samples = formatSamplePixelsHex(writeBytes, byteCount)
                        println(
                            "[LibMpvVideoPlayer] First render backend=${if (glHdrActive) "GL" else "SW"} rc=0 ${w}x${h} stride=$stride updateCallbacks=${updateCallbackCount.get()} updateFlags=$updateFlags nonZeroRgb=$hasNonZeroRgb samples=$samples"
                        )
                    }

                    val isPausedNow = mpvPausedFlag || desiredPlayingState == false
                    if (hasPlaybackRestartedAfterInitialSeek) {
                        needsPostRestartFrameRender = false
                        postRestartFrameCount++
                        if (firstPostRestartFrameMs == 0L) {
                            firstPostRestartFrameMs = now
                        }
                        if (hasVisibleRgb && loggedFirstNonBlackFrame.compareAndSet(false, true)) {
                            println(
                                "[LibMpvVideoPlayer] First non-black frame rendered ${w}x${h} hwdec-current='$observedHwdecCurrent' postRestartFrames=$postRestartFrameCount"
                            )
                        }
                        if (hasNonZeroRgb) {
                            seenAnyNonBlackFrame.set(true)
                            postRestartZeroRgbCount.set(0)
                        } else if (!coreIdleFlag && !isPausedNow && !seenAnyNonBlackFrame.get() && currentHwdec.get() != "no") {
                            val zeroCount = postRestartZeroRgbCount.incrementAndGet()
                            val elapsedSinceRestart = if (playbackRestartedAtMs > 0L) now - playbackRestartedAtMs else 0L
                            if (zeroCount >= 90 || elapsedSinceRestart >= 5000L) {
                                shouldFallbackHwdec = true
                            }
                        }

                        val elapsedFirstPostRestart = now - firstPostRestartFrameMs
                        readyToMarkFirstFrame = hasVisibleRgb ||
                            isPausedNow ||
                            postRestartFrameCount >= 12 ||
                            elapsedFirstPostRestart >= 2500L
                    }

                    synchronized(frameLock) {
                        if (!disposedFlag.get()) {
                            writeBmp.installPixels(info, writeBytes, nativePitch)
                            writeBmp.notifyPixelsChanged()
                            currentFrame = targetComposeBmp
                            useBufferA = !useBufferA
                            renderedFrame = true
                        }
                    }
                }

                if (shouldFallbackHwdec && hwdecFallbackAttempted.compareAndSet(false, true)) {
                    val previous = currentHwdec.getAndSet("no")
                    System.err.println("[LibMpvVideoPlayer] Falling back hwdec=$previous -> no")
                    setPropertyStringAsync("hwdec", "no")
                    nudgeRenderWorker()
                }

                if (renderedFrame) {
                    if (readyToMarkFirstFrame) {
                        promoteFirstFrameReadiness()
                    } else if (hasPlaybackRestartedAfterInitialSeek && !isResumeSeekSettled) {
                        ensureResumeWatchdogStarted()
                    }
                    frameRateMeter.markFrame()
                    frameTick++
                }
            }
        } finally {
            renderInitLatch.countDown()
            // Free mpv_render_context while WGL context is still current on this owning thread, then close WGL.
            val activeWgl = wglContext
            if (glHdrActive) {
                try { activeWgl?.makeCurrent() } catch (_: Throwable) {}
            }
            renderCtx?.let { rCtx ->
                try { lib.mpv_render_context_set_update_callback(rCtx, null, null) } catch (_: Throwable) {}
                try { lib.mpv_render_context_free(rCtx) } catch (_: Throwable) {}
            }
            renderCtx = null
            try { activeWgl?.close() } catch (_: Throwable) {}
            wglContext = null
            glHdrActive = false
            glInitParamsRef = null
            glFboStruct = null
            glParamsArray = null
            swParamsArray = null
        }
    }

    private fun resolveObservedVideoDimensions(): Pair<Int, Int> {
        val dw = observedDWidth
        val dh = observedDHeight
        if (dw > 0 && dh > 0) return dw to dh
        val pw = observedVideoParamsW
        val ph = observedVideoParamsH
        if (pw > 0 && ph > 0) return pw to ph
        return observedWidth to observedHeight
    }

    private fun hasNonZeroSampleRgb(bytes: ByteArray, byteCount: Int): Boolean {
        val pixelCount = byteCount / 4
        if (pixelCount <= 0) return false
        val step = (pixelCount / 64).coerceAtLeast(1)
        var p = 0
        while (p < pixelCount) {
            val idx = p * 4
            if (bytes[idx] != 0.toByte() || bytes[idx + 1] != 0.toByte() || bytes[idx + 2] != 0.toByte()) {
                return true
            }
            p += step
        }
        return false
    }

    private fun formatSamplePixelsHex(bytes: ByteArray, byteCount: Int): String {
        val pixelCount = byteCount / 4
        if (pixelCount <= 0) return "[]"
        val positions = listOf(pixelCount / 4, pixelCount / 2, (pixelCount * 3) / 4)
        return positions.joinToString(prefix = "[", postfix = "]") { p ->
            val idx = (p.coerceIn(0, pixelCount - 1)) * 4
            val b = bytes[idx].toInt() and 0xFF
            val g = bytes[idx + 1].toInt() and 0xFF
            val r = bytes[idx + 2].toInt() and 0xFF
            String.format(Locale.US, "0x%02X%02X%02X", r, g, b)
        }
    }

    private fun nudgeRenderWorker() {
        if (disposedFlag.get()) return
        frameDirty.set(true)
        if (renderSemaphore.availablePermits() == 0) {
            renderSemaphore.release()
        }
    }

    private fun ensureDoubleBuffersLocked(width: Int, height: Int, allocateSwNative: Boolean): Boolean {
        val swReady = !allocateSwNative || (nativePixelBuf != null && swParamsArray != null)
        if (allocatedW == width && allocatedH == height && pixelBufferA != null && swReady) {
            return true
        }
        val pitch = width * 4
        val byteCountLong = pitch.toLong() * height.toLong()
        if (byteCountLong <= 0L || byteCountLong > Int.MAX_VALUE.toLong()) {
            return false
        }
        val byteCount = byteCountLong.toInt()
        val info = ImageInfo(
            width = width,
            height = height,
            colorType = ColorType.BGRA_8888,
            alphaType = ColorAlphaType.OPAQUE
        )

        val newBytesA = ByteArray(byteCount)
        val newBytesB = ByteArray(byteCount)
        val newBmpA = Bitmap().apply { allocPixels(info) }
        val newBmpB = Bitmap().apply { allocPixels(info) }
        val newComposeA = newBmpA.asComposeImageBitmap()
        val newComposeB = newBmpB.asComposeImageBitmap()

        val newNativeBuf: Memory?
        val newSwParams: Array<MpvRenderParam>?
        if (allocateSwNative) {
            val sizeMem = swSizeMem ?: return false
            val fmtMem = swFormatMem ?: return false
            val strideMem = swStrideMem ?: return false
            val nativeBuf = Memory(byteCountLong)
            sizeMem.setInt(0L, width)
            sizeMem.setInt(4L, height)
            writeSizeT(strideMem, pitch.toLong())
            newNativeBuf = nativeBuf
            newSwParams = MpvRenderParam.createArray(
                listOf(
                    MpvConst.MPV_RENDER_PARAM_SW_SIZE to sizeMem,
                    MpvConst.MPV_RENDER_PARAM_SW_FORMAT to fmtMem,
                    MpvConst.MPV_RENDER_PARAM_SW_STRIDE to strideMem,
                    MpvConst.MPV_RENDER_PARAM_SW_POINTER to nativeBuf
                )
            )
        } else {
            newNativeBuf = nativePixelBuf
            newSwParams = swParamsArray
        }

        val oldNativeBuf = if (allocateSwNative) nativePixelBuf else null
        val oldBmpA: Bitmap?
        val oldBmpB: Bitmap?
        synchronized(frameLock) {
            oldBmpA = skiaBitmapA
            oldBmpB = skiaBitmapB
            currentFrame = null
            nativePixelBuf = newNativeBuf
            swParamsArray = newSwParams
            pixelBufferA = newBytesA
            pixelBufferB = newBytesB
            skiaBitmapA = newBmpA
            skiaBitmapB = newBmpB
            composeBitmapA = newComposeA
            composeBitmapB = newComposeB
            useBufferA = true
            imageInfo = info
            nativePitch = pitch
            allocatedW = width
            allocatedH = height
        }

        try { oldNativeBuf?.close() } catch (_: Throwable) {}
        try { oldBmpA?.close() } catch (_: Throwable) {}
        try { oldBmpB?.close() } catch (_: Throwable) {}
        return true
    }

    private fun ensureResumeWatchdogStarted() {
        if (targetResumeMs <= 1000L || isResumeSeekSettled) return
        if (!watchdogStarted.compareAndSet(false, true)) return

        controlExecutor.schedule({
            val start = System.currentTimeMillis()
            while (!disposedFlag.get() && !isResumeSeekSettled) {
                val elapsed = System.currentTimeMillis() - start
                val minAcceptable = (targetResumeMs - RESUME_SETTLE_TOLERANCE_MS).coerceAtLeast(1000L)
                if (currentTimeMs >= minAcceptable && fileLoadedAtLeastOnce && isFirstFrameRendered) {
                    isResumeSeekSettled = true
                    postSeekFramePainted = true
                    break
                }
                if (elapsed >= RESUME_WATCHDOG_TIMEOUT_MS) {
                    isResumeSeekSettled = true
                    postSeekFramePainted = true
                    break
                }
                try {
                    Thread.sleep(200L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, 200L, TimeUnit.MILLISECONDS)
    }

    private fun syncPlayingStateFromFlags() {
        val target = desiredPlayingState
        val playingNow = when {
            isDisposed || eofReachedFlag -> false
            target == false -> false
            else -> !mpvPausedFlag && (!coreIdleFlag || fileLoadedAtLeastOnce)
        }
        updatePlayingState(playingNow)
    }

    private fun updatePlayingState(playing: Boolean) {
        isPlaying = playing
        val active = playing && !isDisposed
        WindowsScreenWakeLock.setPlaybackActive(this, active)
        WindowsPlaybackBoost.setPlaybackActive(this, active)
    }

    private fun updateAspectFromObservedDims() {
        if (hasDetectedAspectRatio) return
        val w = observedWidth
        val h = observedHeight
        if (w > 0 && h > 0) {
            val ratio = w.toFloat() / h.toFloat()
            if (ratio.isFinite() && ratio in 0.5f..3.0f) {
                videoAspectRatio = ratio
                hasDetectedAspectRatio = true
            }
        }
    }

    private fun updatePositionFraction() {
        val dur = totalDurationMs
        if (dur > 0L) {
            val next = (currentTimeMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            if (abs(next - positionFraction) >= 0.001f) {
                positionFraction = next
            }
        }
    }

    private fun refreshTracksAsync() {
        if (disposedFlag.get()) return
        try {
            controlExecutor.execute {
                if (disposedFlag.get()) return@execute
                synchronized(nativeLifecycleLock) {
                    val ctx = mpvCtx ?: return@synchronized
                    refreshTracksLocked(ctx)
                }
            }
        } catch (_: Throwable) {}
    }

    private fun refreshTracksLocked(ctx: Pointer) {
        if (disposedFlag.get()) return
        val count = readInt64Property(ctx, "track-list/count").toInt().coerceIn(0, 256)
        val audioList = mutableListOf<Pair<Int, String>>()
        val subList = mutableListOf<Pair<Int, String>>()
        var foundAudioId = -1
        var foundSubId = -1

        for (i in 0 until count) {
            val type = LibMpvLoader.getStringAndFree(lib, ctx, "track-list/$i/type") ?: continue
            val id = readInt64Property(ctx, "track-list/$i/id").toInt()
            if (id < 0) continue
            val title = LibMpvLoader.getStringAndFree(lib, ctx, "track-list/$i/title").orEmpty().trim()
            val lang = LibMpvLoader.getStringAndFree(lib, ctx, "track-list/$i/lang").orEmpty().trim()
            val selected = LibMpvLoader.getStringAndFree(lib, ctx, "track-list/$i/selected") == "yes"

            val label = when {
                title.isNotEmpty() && lang.isNotEmpty() && !title.contains(lang, ignoreCase = true) -> "$title ($lang)"
                title.isNotEmpty() -> title
                lang.isNotEmpty() -> lang.uppercase(Locale.US)
                else -> "Track $id"
            }

            when (type) {
                "audio" -> {
                    audioList.add(id to label)
                    if (selected) foundAudioId = id
                }
                "sub" -> {
                    subList.add(id to label)
                    if (selected) foundSubId = id
                }
            }
        }

        cachedAudioTracks = audioList
        cachedSubtitleTracks = subList
        activeAudioTrackId = foundAudioId
        activeSubtitleTrackId = foundSubId
    }

    override fun setPlaybackRate(rate: Float) {
        if (isDisposed) return
        val clamped = rate.coerceIn(0.25f, 4.0f)
        playbackSpeed = clamped
        setPropertyDoubleAsync("speed", clamped.toDouble())
    }

    override fun applyTemporarySyncRate(rate: Float) {
        if (isDisposed) return
        val clamped = rate.coerceIn(0.25f, 4.0f)
        setPropertyDoubleAsync("speed", clamped.toDouble())
    }

    private fun clampSeekTargetMs(targetMs: Long, totalMs: Long): Long {
        return if (totalMs > 1000L) {
            targetMs.coerceIn(0L, totalMs - 500L)
        } else {
            targetMs.coerceAtLeast(0L)
        }
    }

    private fun resolveTotalDurationMsForSeek(): Long {
        val cached = totalDurationMs
        if (cached > 0L) return cached
        val live = synchronized(nativeLifecycleLock) {
            mpvCtx?.let { ctx ->
                val sec = readDoubleProperty(ctx, "duration")
                if (sec.isFinite() && sec > 0.0) (sec * 1000.0).toLong() else 0L
            } ?: 0L
        }
        if (live > 0L) {
            totalDurationMs = live
        }
        return live
    }

    private fun cancelPendingCoalescedSeek() {
        synchronized(seekLock) {
            scheduledSeekFuture?.cancel(false)
            scheduledSeekFuture = null
            pendingCoalescedTargetMs = -1L
            pendingBurstStartMs = 0L
            pendingBurstOriginMs = -1L
            pendingTapCount.set(0)
        }
    }

    override fun seekRelative(deltaMs: Long) {
        if (disposedFlag.get() || !isFirstFrameRendered) return
        isResumeSeekSettled = true
        postSeekFramePainted = true
        hasEverReachedReady = true
        eofReachedFlag = false

        val totalMs = resolveTotalDurationMsForSeek()
        val now = System.currentTimeMillis()
        var immediateTargetMs = -1L
        var immediateOriginMs = -1L
        var immediateTaps = 0

        synchronized(seekLock) {
            val baseMs = when {
                pendingCoalescedTargetMs >= 0L -> pendingCoalescedTargetMs
                isSeekInFlight && pendingSeekTargetMs >= 0L -> pendingSeekTargetMs
                else -> currentTimeMs
            }
            if (pendingCoalescedTargetMs < 0L) {
                pendingBurstOriginMs = baseMs
                pendingBurstStartMs = now
            }
            val newTargetMs = clampSeekTargetMs(baseMs + deltaMs, totalMs)
            pendingCoalescedTargetMs = newTargetMs
            pendingSeekTargetMs = newTargetMs
            pendingSeekSetAtMs = now
            currentTimeMs = newTargetMs
            updatePositionFraction()

            val taps = pendingTapCount.incrementAndGet()
            scheduledSeekFuture?.cancel(false)
            scheduledSeekFuture = null

            val elapsedBurstMs = if (pendingBurstStartMs > 0L) now - pendingBurstStartMs else 0L
            if (taps > 1 && elapsedBurstMs >= SEEK_COALESCE_MAX_WAIT_MS) {
                immediateTargetMs = newTargetMs
                immediateOriginMs = pendingBurstOriginMs.takeIf { it >= 0L } ?: baseMs
                immediateTaps = pendingTapCount.getAndSet(0).coerceAtLeast(1)
                pendingCoalescedTargetMs = -1L
                pendingBurstStartMs = 0L
                pendingBurstOriginMs = -1L
            } else {
                scheduledSeekFuture = try {
                    seekDispatchExecutor.schedule(
                        { flushCoalescedSeek() },
                        SEEK_COALESCE_DELAY_MS,
                        TimeUnit.MILLISECONDS
                    )
                } catch (_: Throwable) {
                    null
                }
            }
        }

        if (immediateTargetMs >= 0L) {
            dispatchNativeSeek(
                targetMs = immediateTargetMs,
                originMs = immediateOriginMs,
                taps = immediateTaps,
                isRelativeBurst = true,
                explicitExact = false
            )
        }
    }

    private fun flushCoalescedSeek() {
        if (disposedFlag.get()) return
        val targetMs: Long
        val originMs: Long
        val taps: Int
        synchronized(seekLock) {
            targetMs = pendingCoalescedTargetMs
            if (targetMs < 0L) return
            originMs = pendingBurstOriginMs.takeIf { it >= 0L } ?: currentTimeMs
            taps = pendingTapCount.getAndSet(0).coerceAtLeast(1)
            pendingCoalescedTargetMs = -1L
            pendingBurstStartMs = 0L
            pendingBurstOriginMs = -1L
            scheduledSeekFuture = null
        }
        dispatchNativeSeek(
            targetMs = targetMs,
            originMs = originMs,
            taps = taps,
            isRelativeBurst = true,
            explicitExact = false
        )
    }

    private fun dispatchNativeSeek(
        targetMs: Long,
        originMs: Long,
        taps: Int,
        isRelativeBurst: Boolean,
        explicitExact: Boolean
    ) {
        if (disposedFlag.get()) return
        val gen = seekGeneration.incrementAndGet()
        val useExact = isRelativeBurst || explicitExact || abs(targetMs - originMs) <= SHORT_EXACT_SEEK_THRESHOLD_MS
        val flags = if (useExact) "absolute+exact" else "absolute+keyframes"
        val targetSec = formatDouble(targetMs / 1000.0)
        val now = System.currentTimeMillis()

        dispatchedSeekGeneration = gen
        dispatchedSeekTargetMs = targetMs
        pendingSeekTargetMs = targetMs
        pendingSeekSetAtMs = now
        isSeekInFlight = true
        eofReachedFlag = false

        try {
            seekDispatchExecutor.execute {
                if (disposedFlag.get() || gen != seekGeneration.get()) return@execute
                synchronized(nativeLifecycleLock) {
                    if (disposedFlag.get() || gen != seekGeneration.get()) return@synchronized
                    val ctx = mpvCtx ?: return@synchronized
                    val rc = try {
                        lib.mpv_command_async(ctx, gen, arrayOf("seek", targetSec, flags, null))
                    } catch (t: Throwable) {
                        System.err.println("[LibMpvVideoPlayer] seek exception gen=$gen: ${t.message}")
                        -1
                    }
                    println("[LibMpvVideoPlayer] seek dispatch gen=$gen taps=$taps targetMs=$targetMs flags=$flags rc=$rc")
                    if (rc < 0 && gen == seekGeneration.get() && pendingCoalescedTargetMs < 0L) {
                        isSeekInFlight = false
                        pendingSeekTargetMs = -1L
                        dispatchedSeekTargetMs = -1L
                        System.err.println("[LibMpvVideoPlayer] seek failed gen=$gen rc=$rc (${formatError(rc)})")
                    }
                }
            }
        } catch (_: Throwable) {
            if (gen == seekGeneration.get() && pendingCoalescedTargetMs < 0L) {
                isSeekInFlight = false
                pendingSeekTargetMs = -1L
                dispatchedSeekTargetMs = -1L
            }
        }
    }

    override fun seekToFraction(fraction: Float, isUserScrub: Boolean) {
        if (isDisposed || !isFirstFrameRendered) return
        val total = totalDurationMs
        if (total <= 0L) return
        val targetMs = (fraction.coerceIn(0f, 1f) * total).toLong()
        seekToTime(targetMs, isUserScrub = isUserScrub, exact = false)
    }

    override fun seekToTime(timeMs: Long, isUserScrub: Boolean) {
        seekToTime(timeMs, isUserScrub = isUserScrub, exact = false)
    }

    override fun seekToTime(timeMs: Long, isUserScrub: Boolean, exact: Boolean) {
        if (isDisposed || !isFirstFrameRendered) return
        if (isUserScrub) {
            isResumeSeekSettled = true
            postSeekFramePainted = true
            hasEverReachedReady = true
        }
        val originMs: Long
        synchronized(seekLock) {
            scheduledSeekFuture?.cancel(false)
            scheduledSeekFuture = null
            originMs = if (pendingBurstOriginMs >= 0L) pendingBurstOriginMs else currentTimeMs
            pendingCoalescedTargetMs = -1L
            pendingBurstStartMs = 0L
            pendingBurstOriginMs = -1L
            pendingTapCount.set(0)
        }
        val clampedMs = clampSeekTargetMs(timeMs, totalDurationMs)
        currentTimeMs = clampedMs
        updatePositionFraction()
        dispatchNativeSeek(
            targetMs = clampedMs,
            originMs = originMs,
            taps = 1,
            isRelativeBurst = false,
            explicitExact = exact
        )
    }

    override fun play() {
        if (isDisposed) return
        desiredPlayingState = true
        updatePlayingState(true)
        setPropertyFlagAsync("pause", false)
    }

    override fun pause() {
        if (isDisposed) return
        desiredPlayingState = false
        updatePlayingState(false)
        setPropertyFlagAsync("pause", true)
    }

    override fun stop() {
        if (isDisposed) return
        desiredPlayingState = null
        updatePlayingState(false)
        enqueueCommand("stop")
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
        setPropertyFlagAsync("mute", muted)
    }

    override fun toggleMute() {
        if (isDisposed) return
        if (_isMuted || volume == 0) {
            setMuted(false)
            if (volume == 0) setVolumeLevel(100)
        } else {
            setMuted(true)
        }
    }

    override fun adjustVolume(delta: Int) {
        if (isDisposed) return
        val nextVol = ((if (_isMuted) 0 else volume) + delta).coerceIn(0, 100)
        setVolumeLevel(nextVol)
    }

    override fun setVolumeLevel(vol: Int) {
        if (isDisposed) return
        val clamped = vol.coerceIn(0, 100)
        volume = clamped
        DesktopTrackPreferences.saveVolume(clamped)
        setPropertyDoubleAsync("volume", clamped.toDouble())
        if (clamped > 0) {
            setMuted(false)
        } else {
            setMuted(true)
        }
    }

    override fun getAudioTracks(): List<Pair<Int, String>> = if (isDisposed) emptyList() else cachedAudioTracks

    override fun getSubtitleTracks(): List<Pair<Int, String>> = if (isDisposed) emptyList() else cachedSubtitleTracks

    override fun getActiveAudioTrackId(): Int = if (isDisposed) -1 else activeAudioTrackId

    override fun getActiveSubtitleTrackId(): Int = if (isDisposed) -1 else activeSubtitleTrackId

    private fun markTrackSwitchStarting() {
        lastTrackSwitchEpochMs = System.currentTimeMillis()
        try {
            onLocalTrackSwitchStart?.invoke()
        } catch (_: Throwable) {}
    }

    override fun setAudioTrack(trackId: Int, description: String) {
        if (isDisposed) return
        userSelectedAudioTrackId = trackId
        activeAudioTrackId = trackId
        markTrackSwitchStarting()
        val effectiveDescription = description.ifBlank {
            cachedAudioTracks.firstOrNull { it.first == trackId }?.second.orEmpty()
        }
        if (effectiveDescription.isNotBlank()) {
            DesktopTrackPreferences.saveAudioTrack(effectiveDescription)
        }
        val value = if (trackId < 0) "no" else trackId.toString()
        setPropertyStringAsync("aid", value)
        controlExecutor.schedule({ refreshTracksAsync() }, 200L, TimeUnit.MILLISECONDS)
    }

    override fun setSubtitleTrack(trackId: Int, description: String, isOff: Boolean) {
        if (isDisposed) return
        markTrackSwitchStarting()
        externalSubtitleCues = emptyList()
        val effectiveOff = isOff || trackId < 0
        activeSubtitleTrackId = if (effectiveOff) -1 else trackId
        if (effectiveOff) {
            externalSubtitleName = null
        }
        setPropertyStringAsync("sid", if (effectiveOff) "no" else trackId.toString())
        DesktopTrackPreferences.saveSubtitleTrack(description, effectiveOff)
        controlExecutor.schedule({ refreshTracksAsync() }, 200L, TimeUnit.MILLISECONDS)
    }

    override fun loadExternalSubtitle(filePath: String): Boolean {
        if (isDisposed) return false
        val file = File(filePath)
        if (!file.exists() || !file.isFile) return false
        markTrackSwitchStarting()
        externalSubtitlePath = file.absolutePath
        externalSubtitleName = file.name
        externalSubtitleCues = emptyList()
        enqueueCommand("sub-add", file.absolutePath, "select")
        controlExecutor.schedule({ refreshTracksAsync() }, 250L, TimeUnit.MILLISECONDS)
        return true
    }

    override fun reactivateExternalSubtitle(): Boolean {
        if (isDisposed) return false
        val path = externalSubtitlePath ?: return false
        return loadExternalSubtitle(path)
    }

    override fun applySubtitleScale(newScalePercent: Int) {
        val clamped = newScalePercent.coerceIn(25, 300)
        currentSubtitleScalePercent = clamped
        pendingSubtitleScalePercent.set(clamped)
        if (isDisposed) return

        pendingScaleFuture?.cancel(false)
        pendingScaleFuture = try {
            subScaleExecutor.schedule({
                if (!disposedFlag.get()) {
                    val targetScale = pendingSubtitleScalePercent.get() / 100.0
                    synchronized(nativeLifecycleLock) {
                        val ctx = mpvCtx ?: return@synchronized
                        try {
                            lib.mpv_set_property_string(ctx, "sub-scale", formatDouble(targetScale))
                        } catch (_: Throwable) {}
                    }
                }
            }, 30L, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            null
        }
    }

    override fun setSubtitleDelayMs(delayMs: Long) {
        if (isDisposed) return
        setPropertyStringAsync("sub-delay", formatDouble(delayMs / 1000.0))
    }

    override fun addPlaybackListener(listener: VideoPlayerEventListener): Boolean {
        if (isDisposed) return false
        listeners.add(listener)
        return true
    }

    override fun removePlaybackListener(listener: VideoPlayerEventListener) {
        listeners.remove(listener)
    }

    override fun restartStream(newMediaUrl: String, seekMs: Long, newAudioStreamUrl: String?) {
        if (isDisposed) return
        frameRateMeter.reset()
        hasPlaybackError = false
        isBuffering = true
        isFirstFrameRendered = false
        hasEverReachedReady = false
        postSeekFramePainted = false
        fileLoadedAtLeastOnce = false
        fileLoadedAtMs = 0L
        fallbackInitialSeekAttempted.set(false)
        loggedResumeReady.set(false)
        eofReachedFlag = false
        targetResumeMs = seekMs.coerceAtLeast(0L)
        isResumeSeekSettled = targetResumeMs <= 1000L
        cancelPendingCoalescedSeek()
        seekGeneration.incrementAndGet()
        dispatchedSeekGeneration = 0L
        dispatchedSeekTargetMs = -1L
        pendingSeekTargetMs = if (targetResumeMs > 1000L) targetResumeMs else -1L
        pendingSeekSetAtMs = if (targetResumeMs > 1000L) System.currentTimeMillis() else 0L
        isSeekInFlight = targetResumeMs > 1000L
        hasPlaybackRestartedAfterInitialSeek = false
        playbackRestartedAtMs = 0L
        firstPostRestartFrameMs = 0L
        postRestartFrameCount = 0
        needsPostRestartFrameRender = false
        postRestartZeroRgbCount.set(0)
        seenAnyNonBlackFrame.set(false)
        loggedFirstNonBlackFrame.set(false)
        currentTimeMs = targetResumeMs
        totalDurationMs = 0L
        positionFraction = 0f
        watchdogStarted.set(false)
        hasAppliedPreferences.set(false)
        pendingAudioStreamUrl = newAudioStreamUrl?.trim()?.takeIf { it.isNotBlank() }

        if (newMediaUrl != mediaUrl) {
            videoAspectRatio = 16f / 9f
            hasDetectedAspectRatio = false
            observedWidth = 0
            observedHeight = 0
            observedDWidth = 0
            observedDHeight = 0
            observedVideoParamsW = 0
            observedVideoParamsH = 0
            pendingRenderForDims = false
        }
        observedLiveTimeMs = -1L

        val startArg = if (targetResumeMs > 1000L) formatDouble(targetResumeMs / 1000.0) else "none"
        try {
            controlExecutor.execute {
                if (disposedFlag.get()) return@execute
                synchronized(nativeLifecycleLock) {
                    val ctx = mpvCtx ?: return@synchronized
                    try {
                        applyStartupLanguageOptionsLocked(ctx, isPreInit = false)
                        lib.mpv_set_property_string(ctx, "start", startArg)
                        val rc = lib.mpv_command(ctx, arrayOf("loadfile", newMediaUrl, "replace", null))
                        if (rc < 0) {
                            System.err.println("[LibMpvVideoPlayer] restartStream loadfile failed rc=$rc (${formatError(rc)})")
                        }
                    } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {}
    }

    override fun sampleAmbientFrame(width: Int, height: Int): ImageBitmap? = currentFrame

    override fun getPlaybackStats(): EnginePlaybackStats {
        if (isDisposed) return EnginePlaybackStats(engineName = "libmpv")
        val renderedFps = frameRateMeter.getFps()

        var rawCodec = ""
        var hwdecNow = ""
        var videoW = observedWidth
        var videoH = observedHeight
        var pixelFormat = ""
        var primaries = ""
        var gamma = ""
        var colorMatrix = ""
        var sigPeak = Double.NaN
        var containerFps = 0.0
        var vfFps = 0.0
        var droppedFrames = -1L
        var cacheSpeedBytesPerSec = 0.0

        synchronized(nativeLifecycleLock) {
            val ctx = mpvCtx
            if (!disposedFlag.get() && ctx != null) {
                try {
                    rawCodec = LibMpvLoader.getStringAndFree(lib, ctx, "video-codec").orEmpty()
                    hwdecNow = LibMpvLoader.getStringAndFree(lib, ctx, "hwdec-current").orEmpty()
                    val pw = readInt64Property(ctx, "video-params/w").toInt()
                    val ph = readInt64Property(ctx, "video-params/h").toInt()
                    if (pw > 0 && ph > 0) {
                        videoW = pw
                        videoH = ph
                    }
                    pixelFormat = LibMpvLoader.getStringAndFree(lib, ctx, "video-params/hw-pixelformat")
                        ?.takeIf { it.isNotBlank() }
                        ?: LibMpvLoader.getStringAndFree(lib, ctx, "video-params/pixelformat").orEmpty()
                    primaries = LibMpvLoader.getStringAndFree(lib, ctx, "video-params/primaries").orEmpty()
                    gamma = LibMpvLoader.getStringAndFree(lib, ctx, "video-params/gamma").orEmpty()
                    colorMatrix = LibMpvLoader.getStringAndFree(lib, ctx, "video-params/colormatrix").orEmpty()
                    sigPeak = readDoubleProperty(ctx, "video-params/sig-peak")
                    val cFps = readDoubleProperty(ctx, "container-fps")
                    if (cFps.isFinite() && cFps in 1.0..240.0) containerFps = cFps
                    val eFps = readDoubleProperty(ctx, "estimated-vf-fps")
                    if (eFps.isFinite() && eFps in 1.0..240.0) vfFps = eFps
                    val voDrops = readInt64Property(ctx, "frame-drop-count").coerceAtLeast(0L)
                    val decDrops = readInt64Property(ctx, "decoder-frame-drop-count").coerceAtLeast(0L)
                    droppedFrames = voDrops + decDrops
                    val cs = readInt64Property(ctx, "cache-speed")
                    if (cs > 0L) cacheSpeedBytesPerSec = cs.toDouble()
                } catch (_: Throwable) {}
            }
        }

        val bitDepth = VideoStatsFormatter.detectBitDepthFromPixelFormat(pixelFormat)
        val decoderMode = if (hwdecNow.isNotBlank() && hwdecNow != "no") "HW ($hwdecNow)" else "Software"
        val hdrInfo = VideoStatsFormatter.buildMpvHdrInfo(
            primaries = primaries,
            gamma = gamma,
            colorMatrix = colorMatrix,
            sigPeak = sigPeak,
            toneMapped = glHdrActive
        )

        return EnginePlaybackStats(
            engineName = "libmpv",
            videoCodec = VideoStatsFormatter.formatCodec(rawCodec = rawCodec, bitDepth = bitDepth),
            codecRaw = rawCodec,
            decoderMode = decoderMode,
            bitDepth = bitDepth,
            videoWidth = videoW,
            videoHeight = videoH,
            sourceFps = if (containerFps > 0.1) containerFps else vfFps,
            renderedFps = renderedFps,
            droppedFrames = droppedFrames,
            inputBitrateBytesPerSec = cacheSpeedBytesPerSec,
            hdrInfo = hdrInfo,
            containerHdrProbeNeeded = hdrInfo.state == HdrDetectionState.UNKNOWN
        )
    }

    override fun release() {
        if (!disposedFlag.compareAndSet(false, true)) return
        desiredPlayingState = null
        WindowsScreenWakeLock.setPlaybackActive(this, false)
        WindowsPlaybackBoost.setPlaybackActive(this, false)
        listeners.clear()
        synchronized(frameLock) {
            currentFrame = null
        }
        externalSubtitleName = null
        externalSubtitlePath = null
        externalSubtitleCues = emptyList()
        pendingScaleFuture?.cancel(false)
        cancelPendingCoalescedSeek()
        seekDispatchExecutor.shutdownNow()
        subScaleExecutor.shutdownNow()
        controlExecutor.shutdownNow()
        startDestroySequence(blockBrieflyOnCaller = false)
    }

    private fun closeNativeMemories() {
        glParamsArray = null
        swParamsArray = null
        val memories = listOf(nativePixelBuf, swSizeMem, swFormatMem, swStrideMem, apiTypeMem, flipYMem)
        nativePixelBuf = null
        swSizeMem = null
        swFormatMem = null
        swStrideMem = null
        apiTypeMem = null
        flipYMem = null
        memories.forEach { mem ->
            try { mem?.close() } catch (_: Throwable) {}
        }
    }

    private fun enqueueCommand(vararg args: String) {
        if (disposedFlag.get()) return
        val cArgs = arrayOfNulls<String>(args.size + 1)
        args.forEachIndexed { idx, s -> cArgs[idx] = s }
        cArgs[args.size] = null
        try {
            controlExecutor.execute {
                if (disposedFlag.get()) return@execute
                synchronized(nativeLifecycleLock) {
                    val ctx = mpvCtx ?: return@synchronized
                    try {
                        val rc = lib.mpv_command(ctx, cArgs)
                        if (rc < 0) {
                            System.err.println("[LibMpvVideoPlayer] mpv_command(${args.firstOrNull()}) failed rc=$rc (${formatError(rc)})")
                        }
                    } catch (t: Throwable) {
                        System.err.println("[LibMpvVideoPlayer] mpv_command(${args.firstOrNull()}) exception: ${t.message}")
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    private fun setPropertyStringAsync(name: String, value: String) {
        if (disposedFlag.get()) return
        try {
            controlExecutor.execute {
                if (disposedFlag.get()) return@execute
                synchronized(nativeLifecycleLock) {
                    val ctx = mpvCtx ?: return@synchronized
                    try {
                        lib.mpv_set_property_string(ctx, name, value)
                    } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {}
    }

    private fun setPropertyFlagAsync(name: String, value: Boolean) {
        if (disposedFlag.get()) return
        try {
            controlExecutor.execute {
                if (disposedFlag.get()) return@execute
                synchronized(nativeLifecycleLock) {
                    val ctx = mpvCtx ?: return@synchronized
                    try {
                        Memory(4L).use { mem ->
                            mem.setInt(0L, if (value) 1 else 0)
                            lib.mpv_set_property(ctx, name, MpvConst.MPV_FORMAT_FLAG, mem)
                        }
                    } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {}
    }

    private fun setPropertyDoubleAsync(name: String, value: Double) {
        if (disposedFlag.get()) return
        try {
            controlExecutor.execute {
                if (disposedFlag.get()) return@execute
                synchronized(nativeLifecycleLock) {
                    val ctx = mpvCtx ?: return@synchronized
                    try {
                        Memory(8L).use { mem ->
                            mem.setDouble(0L, value)
                            lib.mpv_set_property(ctx, name, MpvConst.MPV_FORMAT_DOUBLE, mem)
                        }
                    } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {}
    }

    private fun readInt64Property(ctx: Pointer, name: String): Long {
        return try {
            Memory(8L).use { mem ->
                val rc = lib.mpv_get_property(ctx, name, MpvConst.MPV_FORMAT_INT64, mem)
                if (rc >= 0) mem.getLong(0L) else 0L
            }
        } catch (_: Throwable) {
            0L
        }
    }

    private fun readDoubleProperty(ctx: Pointer, name: String): Double {
        return try {
            Memory(8L).use { mem ->
                val rc = lib.mpv_get_property(ctx, name, MpvConst.MPV_FORMAT_DOUBLE, mem)
                if (rc >= 0) mem.getDouble(0L) else Double.NaN
            }
        } catch (_: Throwable) {
            Double.NaN
        }
    }

    private fun setOption(ctx: Pointer, name: String, value: String) {
        val rc = lib.mpv_set_option_string(ctx, name, value)
        if (rc < 0) {
            System.err.println("[LibMpvVideoPlayer] Option '$name=$value' warning: ${formatError(rc)}")
        }
    }

    private fun writeSizeT(mem: Memory, value: Long) {
        if (Native.SIZE_T_SIZE == 8) {
            mem.setLong(0L, value)
        } else {
            mem.setInt(0L, value.toInt())
        }
    }

    private fun formatDouble(value: Double): String = String.format(Locale.US, "%.4f", value)

    private fun hasVisibleSampleRgb(bytes: ByteArray, byteCount: Int): Boolean {
        val pixelCount = byteCount / 4
        if (pixelCount <= 0) return false
        val step = (pixelCount / 16).coerceAtLeast(1)
        var p = 0
        var sampled = 0
        while (p < pixelCount && sampled < 16) {
            val idx = p * 4
            val b = bytes[idx].toInt() and 0xFF
            val g = bytes[idx + 1].toInt() and 0xFF
            val r = bytes[idx + 2].toInt() and 0xFF
            if (r > 8 || g > 8 || b > 8) {
                return true
            }
            p += step
            sampled++
        }
        return false
    }

    private fun applyStartupLanguageOptionsLocked(ctx: Pointer, isPreInit: Boolean) {
        val prefAudio = if (settings.preferredAudioLanguage != "Original") {
            settings.preferredAudioLanguage
        } else {
            DesktopTrackPreferences.preferredAudioLanguage
        }
        mapLanguageToMpvCodes(prefAudio)?.let { alangCodes ->
            if (isPreInit) setOption(ctx, "alang", alangCodes)
            else lib.mpv_set_property_string(ctx, "alang", alangCodes)
        }
        val subsDisabled = DesktopTrackPreferences.isSubtitleExplicitlyDisabled || settings.defaultSubtitleState == "Off"
        if (subsDisabled) {
            if (isPreInit) setOption(ctx, "sid", "no")
            else lib.mpv_set_property_string(ctx, "sid", "no")
        } else {
            val prefSub = DesktopTrackPreferences.preferredSubtitleLanguage
                ?: settings.defaultSubtitleState.takeIf { it != "Auto-Detect" }
            mapLanguageToMpvCodes(prefSub)?.let { slangCodes ->
                if (isPreInit) setOption(ctx, "slang", slangCodes)
                else lib.mpv_set_property_string(ctx, "slang", slangCodes)
            }
        }
    }

    private fun mapLanguageToMpvCodes(raw: String?): String? {
        val clean = raw?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() && it != "original" } ?: return null
        return when {
            clean.startsWith("eng") || clean == "en" -> "en,eng,english"
            clean.startsWith("hin") || clean == "hi" -> "hi,hin,hindi"
            clean.startsWith("jpn") || clean.startsWith("jap") || clean == "ja" || clean == "jp" -> "ja,jpn,jp,japanese"
            clean.startsWith("spa") || clean == "es" -> "es,spa,spanish"
            clean.startsWith("fre") || clean.startsWith("fra") || clean == "fr" -> "fr,fre,fra,french"
            clean.startsWith("ger") || clean.startsWith("deu") || clean == "de" -> "de,ger,deu,german"
            clean.startsWith("kor") || clean == "ko" -> "ko,kor,korean"
            clean.startsWith("ben") || clean == "bn" -> "bn,ben,bengali"
            clean.startsWith("tam") || clean == "ta" -> "ta,tam,tamil"
            clean.startsWith("tel") || clean == "te" -> "te,tel,telugu"
            clean.startsWith("rus") || clean == "ru" -> "ru,rus,russian"
            clean.length in 2..3 && clean.all { it in 'a'..'z' } -> clean
            else -> null
        }
    }

    private fun formatError(code: Int): String = lib.mpv_error_string(code) ?: "code=$code"
}

internal const val MPV_TRACK_SWITCH_SPINNER_SUPPRESS_MS = 2_500L

internal fun shouldShowBufferingOnMpvSeek(
    pendingSeekTargetMs: Long,
    elapsedSinceTrackSwitchMs: Long,
    pausedForCache: Boolean
): Boolean {
    if (pausedForCache) return true
    // Explicit user/resume seek (seekToTime/seekToFraction) keeps the normal buffering spinner.
    if (pendingSeekTargetMs >= 0L) return true
    // Internal libmpv resync seek triggered by aid/sid track switching stays silent unless
    // paused-for-cache genuinely fires on a network stall.
    if (elapsedSinceTrackSwitchMs in 0L..MPV_TRACK_SWITCH_SPINNER_SUPPRESS_MS) return false
    return true
}

/**
 * Ref-counted playback-scoped Windows EcoQoS opt-out and 1 ms timer resolution boost
 * for smooth unfocused libmpv frame delivery (e.g. while screen-sharing via Discord).
 */
private object WindowsPlaybackBoost {
    private const val PROCESS_POWER_THROTTLING_CLASS = 4
    private const val PROCESS_POWER_THROTTLING_CURRENT_VERSION = 1
    private const val PROCESS_POWER_THROTTLING_EXECUTION_SPEED = 0x1
    private const val PROCESS_POWER_THROTTLING_IGNORE_TIMER_RESOLUTION = 0x4
    private const val ERROR_INVALID_PARAMETER = 87

    @Structure.FieldOrder("version", "controlMask", "stateMask")
    class ProcessPowerThrottlingState : Structure() {
        @JvmField var version: Int = PROCESS_POWER_THROTTLING_CURRENT_VERSION
        @JvmField var controlMask: Int = 0
        @JvmField var stateMask: Int = 0
    }

    private interface WinmmTimer : StdCallLibrary {
        fun timeBeginPeriod(uPeriod: Int): Int
        fun timeEndPeriod(uPeriod: Int): Int
    }

    private interface Kernel32Throttle : StdCallLibrary {
        fun GetCurrentProcess(): Pointer
        fun GetLastError(): Int
        fun SetProcessInformation(
            hProcess: Pointer,
            processInformationClass: Int,
            processInformation: ProcessPowerThrottlingState,
            processInformationSize: Int
        ): Boolean
    }

    private val isWindows: Boolean by lazy {
        System.getProperty("os.name").orEmpty().contains("Windows", ignoreCase = true)
    }

    private val winmm: WinmmTimer? by lazy {
        if (!isWindows) return@lazy null
        try {
            Native.load("winmm", WinmmTimer::class.java)
        } catch (_: Throwable) {
            null
        }
    }

    private val kernel32: Kernel32Throttle? by lazy {
        if (!isWindows) return@lazy null
        try {
            Native.load("kernel32", Kernel32Throttle::class.java)
        } catch (_: Throwable) {
            null
        }
    }

    private val activePlayers = Collections.newSetFromMap(WeakHashMap<Any, Boolean>())
    private val lock = Any()
    private var boostActive = false

    init {
        try {
            Runtime.getRuntime().addShutdownHook(Thread({
                clearAll()
            }, "Clotube-PlaybackBoost-Shutdown"))
        } catch (_: Throwable) {}
    }

    fun setPlaybackActive(playerOwner: Any, isPlaying: Boolean) {
        val transitionToActive: Boolean?
        synchronized(lock) {
            if (isPlaying) {
                activePlayers.add(playerOwner)
            } else {
                activePlayers.remove(playerOwner)
            }
            val shouldBoost = activePlayers.isNotEmpty()
            transitionToActive = when {
                shouldBoost && !boostActive -> {
                    boostActive = true
                    true
                }
                !shouldBoost && boostActive -> {
                    boostActive = false
                    false
                }
                else -> null
            }
        }
        when (transitionToActive) {
            true -> applyBoost(enable = true)
            false -> applyBoost(enable = false)
            null -> Unit
        }
    }

    fun clearAll() {
        val shouldRestore: Boolean
        synchronized(lock) {
            activePlayers.clear()
            shouldRestore = boostActive
            boostActive = false
        }
        if (shouldRestore) {
            applyBoost(enable = false)
        }
    }

    private fun applyBoost(enable: Boolean) {
        if (!isWindows) return
        try {
            if (enable) {
                winmm?.timeBeginPeriod(1)
            } else {
                winmm?.timeEndPeriod(1)
            }
        } catch (_: Throwable) {}

        try {
            val k32 = kernel32 ?: return
            val process = k32.GetCurrentProcess()
            val state = ProcessPowerThrottlingState().apply {
                version = PROCESS_POWER_THROTTLING_CURRENT_VERSION
                controlMask = if (enable) {
                    PROCESS_POWER_THROTTLING_EXECUTION_SPEED or PROCESS_POWER_THROTTLING_IGNORE_TIMER_RESOLUTION
                } else {
                    0
                }
                stateMask = 0
                write()
            }
            val ok = k32.SetProcessInformation(
                process,
                PROCESS_POWER_THROTTLING_CLASS,
                state,
                state.size()
            )
            if (!ok && k32.GetLastError() == ERROR_INVALID_PARAMETER && enable) {
                state.controlMask = PROCESS_POWER_THROTTLING_EXECUTION_SPEED
                state.stateMask = 0
                state.write()
                k32.SetProcessInformation(
                    process,
                    PROCESS_POWER_THROTTLING_CLASS,
                    state,
                    state.size()
                )
            }
        } catch (_: Throwable) {}
    }
}
