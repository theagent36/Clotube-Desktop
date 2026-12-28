package com.clotube.desktop.media

import androidx.compose.ui.graphics.ImageBitmap
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.ui.components.MoviePipSession
import com.clotube.desktop.ui.components.SubtitleCue
import com.clotube.desktop.ui.components.performPipSeek
import com.clotube.desktop.ui.components.performPipTogglePlayPause
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WatchPartyPipAndPlaySyncTest {

    private class FakeVideoPlayer(
        initialPlaying: Boolean = true,
        initialTimeMs: Long = 30_000L,
        initialDurationMs: Long = 300_000L,
        initialFirstFrameRendered: Boolean = true
    ) : VideoPlayer {
        override val engineType: VideoEngineType = VideoEngineType.LIBMPV
        override val mediaUrl: String = "http://127.0.0.1/fake"
        override val initialSeekMs: Long = 0L
        override val boundMediaId: String = "movie-1"
        override val audioStreamUrl: String? = null
        override val playbackSpeed: Float = 1.0f
        override val externalSubtitleName: String? = null
        override val externalSubtitlePath: String? = null
        override val externalSubtitleCues: List<SubtitleCue> = emptyList()
        override val currentSubtitleScalePercent: Int = 100
        override val currentFrame: ImageBitmap? = null
        override val frameTick: Int = 0
        override val videoAspectRatio: Float = 16f / 9f
        override val hasDetectedAspectRatio: Boolean = true
        override var isPlaying: Boolean = initialPlaying
        override var isBuffering: Boolean = false
        override val hasPlaybackError: Boolean = false
        override var isFirstFrameRendered: Boolean = initialFirstFrameRendered
        override var currentTimeMs: Long = initialTimeMs
        override var totalDurationMs: Long = initialDurationMs
        override var positionFraction: Float = if (initialDurationMs > 0L) initialTimeMs.toFloat() / initialDurationMs else 0f
        override val isResumeSeekSettled: Boolean = true
        override val isTargetFrameReady: Boolean = initialFirstFrameRendered
        override val isPlaybackFrameReady: Boolean = initialFirstFrameRendered
        override val isDisposed: Boolean = false
        override var intendedPlayingState: Boolean? = initialPlaying
        override val volume: Int = 100
        override val isMuted: Boolean = false
        override val lastTrackSwitchEpochMs: Long = 0L
        override var onUserTogglePlayPause: ((targetIsPlaying: Boolean, posMs: Long) -> Unit)? = null
        override var onLocalTrackSwitchStart: (() -> Unit)? = null

        var togglePlayPauseCalls = 0
        var lastSeekFraction: Float? = null
        val seekTimes = mutableListOf<Long>()

        override fun setPlaybackRate(rate: Float) {}

        override fun seekToFraction(fraction: Float, isUserScrub: Boolean) {
            lastSeekFraction = fraction
            if (totalDurationMs > 0L) {
                currentTimeMs = (fraction.coerceIn(0f, 1f) * totalDurationMs).toLong()
                positionFraction = fraction.coerceIn(0f, 1f)
            }
        }

        override fun seekToTime(timeMs: Long, isUserScrub: Boolean) {
            seekTimes.add(timeMs)
            currentTimeMs = timeMs
            if (totalDurationMs > 0L) {
                positionFraction = (timeMs.toFloat() / totalDurationMs).coerceIn(0f, 1f)
            }
        }

        override fun play() {
            intendedPlayingState = true
            isPlaying = true
        }

        override fun pause() {
            intendedPlayingState = false
            isPlaying = false
        }

        override fun togglePlayPauseAndReturnTarget(notifyCallback: Boolean): Boolean {
            val target = !(intendedPlayingState ?: isPlaying)
            val curPos = currentTimeMs
            if (target) play() else pause()
            if (notifyCallback) {
                onUserTogglePlayPause?.invoke(target, curPos)
            }
            return target
        }

        override fun togglePlayPause() {
            togglePlayPauseCalls++
            togglePlayPauseAndReturnTarget(notifyCallback = true)
        }

        override fun setMuted(muted: Boolean) {}
        override fun toggleMute() {}
        override fun adjustVolume(delta: Int) {}
        override fun setVolumeLevel(vol: Int) {}
        override fun getAudioTracks(): List<Pair<Int, String>> = emptyList()
        override fun getSubtitleTracks(): List<Pair<Int, String>> = emptyList()
        override fun getActiveAudioTrackId(): Int = -1
        override fun getActiveSubtitleTrackId(): Int = -1
        override fun setAudioTrack(trackId: Int, description: String) {}
        override fun setSubtitleTrack(trackId: Int, description: String, isOff: Boolean) {}
        override fun loadExternalSubtitle(filePath: String): Boolean = false
        override fun reactivateExternalSubtitle(): Boolean = false
        override fun applySubtitleScale(newScalePercent: Int) {}
        override fun addPlaybackListener(listener: VideoPlayerEventListener): Boolean = true
        override fun removePlaybackListener(listener: VideoPlayerEventListener) {}
        override fun restartStream(newMediaUrl: String, seekMs: Long, newAudioStreamUrl: String?) {}
        override fun release() {}
    }

    @Test
    fun guestMiniplayerControlsSyncPlayPauseAndSeekWithHostAndNotifications() {
        val hostPlayer = FakeVideoPlayer(initialPlaying = true, initialTimeMs = 45_000L, initialDurationMs = 300_000L)
        val guestPlayer = FakeVideoPlayer(initialPlaying = true, initialTimeMs = 45_000L, initialDurationMs = 300_000L)

        val hostPauseLatch = CountDownLatch(1)
        val hostPlayLatch = CountDownLatch(1)
        val hostSeekLatch = CountDownLatch(1)
        val guestActionLatch = CountDownLatch(3)

        val hostActions = CopyOnWriteArrayList<String>()
        val guestActions = CopyOnWriteArrayList<String>()
        val hostSeeks = CopyOnWriteArrayList<Long>()
        val guestEchoSeeks = CopyOnWriteArrayList<Long>()

        val host = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onRemotePause(posMs: Long, seq: Long, origin: String) {
                    hostPlayer.pause()
                    hostPauseLatch.countDown()
                }

                override fun onRemotePlay(posMs: Long, seq: Long, origin: String) {
                    hostPlayer.play()
                    hostPlayLatch.countDown()
                }

                override fun onRemoteSeek(posMs: Long, seq: Long, origin: String) {
                    hostPlayer.seekToTime(posMs)
                    hostSeeks.add(posMs)
                    hostSeekLatch.countDown()
                }

                override fun onViewerAction(viewerName: String, action: String, posMs: Long, peerId: String) {
                    hostActions.add("$viewerName:$action")
                }
            },
            stateProvider = {
                WatchPartySyncController.PlaybackSnapshot(
                    posMs = hostPlayer.currentTimeMs,
                    isPlaying = hostPlayer.intendedPlayingState ?: hostPlayer.isPlaying,
                    durationMs = hostPlayer.totalDurationMs,
                    isFrameReady = true
                )
            }
        )

        val guest = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onRemoteSeek(posMs: Long, seq: Long, origin: String) {
                    guestEchoSeeks.add(posMs)
                }

                override fun onViewerAction(viewerName: String, action: String, posMs: Long, peerId: String) {
                    guestActions.add("$viewerName:$action")
                    guestActionLatch.countDown()
                }
            },
            stateProvider = {
                WatchPartySyncController.PlaybackSnapshot(
                    posMs = guestPlayer.currentTimeMs,
                    isPlaying = guestPlayer.intendedPlayingState ?: guestPlayer.isPlaying,
                    durationMs = guestPlayer.totalDurationMs,
                    isFrameReady = true
                )
            }
        )

        val endpoint = host.startHost("127.0.0.1", "tok-pip-guest-sync", hostViewerName = "HostUser")
        assertNotNull(endpoint)
        try {
            assertTrue(guest.connectGuest("127.0.0.1", endpoint.port, "tok-pip-guest-sync", viewerName = "ViewerUser"))
            Thread.sleep(150L)

            val guestPipSession = MoviePipSession(
                movie = DesktopMediaItem(id = "movie-1", title = "Inception"),
                player = guestPlayer,
                guestWatchPartySession = Any(),
                watchPartySyncController = guest,
                isManualPip = true
            )

            // 1. Pause from Guest miniplayer
            performPipTogglePlayPause(guestPipSession)
            assertFalse(guestPlayer.isPlaying)
            assertTrue(hostPauseLatch.await(3, TimeUnit.SECONDS))
            assertFalse(hostPlayer.isPlaying)

            // 2. Play from Guest miniplayer
            performPipTogglePlayPause(guestPipSession)
            assertTrue(guestPlayer.isPlaying)
            assertTrue(hostPlayLatch.await(3, TimeUnit.SECONDS))
            assertTrue(hostPlayer.isPlaying)

            // 3. Seek to 50% (150,000ms) from Guest miniplayer
            performPipSeek(guestPipSession, 0.5f)
            assertTrue(hostSeekLatch.await(3, TimeUnit.SECONDS))
            assertEquals(listOf(150_000L), guestPlayer.seekTimes)
            assertEquals(listOf(150_000L), hostSeeks.toList())
            assertTrue(guestActionLatch.await(3, TimeUnit.SECONDS))

            assertTrue(guestEchoSeeks.isEmpty(), "Expected no self-echo seek on Guest, got $guestEchoSeeks")
            assertEquals(listOf("ViewerUser:PAUSE", "ViewerUser:PLAY", "ViewerUser:SEEK"), hostActions.toList())
            assertEquals(listOf("ViewerUser:PAUSE", "ViewerUser:PLAY", "ViewerUser:SEEK"), guestActions.toList())
        } finally {
            guest.stop(broadcastEnd = false)
            host.stop(broadcastEnd = false)
        }
    }

    @Test
    fun hostMiniplayerControlsAndFallbackWithoutControllerWorkProperly() {
        val hostPlayer = FakeVideoPlayer(initialPlaying = true, initialTimeMs = 60_000L, initialDurationMs = 200_000L)
        val guestPauseLatch = CountDownLatch(1)
        val guestPlayLatch = CountDownLatch(1)
        val guestSeekLatch = CountDownLatch(1)
        val guestEvents = CopyOnWriteArrayList<String>()

        val host = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {},
            stateProvider = {
                WatchPartySyncController.PlaybackSnapshot(
                    posMs = hostPlayer.currentTimeMs,
                    isPlaying = hostPlayer.intendedPlayingState ?: hostPlayer.isPlaying,
                    durationMs = hostPlayer.totalDurationMs,
                    isFrameReady = true
                )
            }
        )
        val guest = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onRemotePause(posMs: Long, seq: Long, origin: String) {
                    guestEvents.add("REMOTE_PAUSE")
                    guestPauseLatch.countDown()
                }

                override fun onRemotePlay(posMs: Long, seq: Long, origin: String) {
                    guestEvents.add("REMOTE_PLAY")
                    guestPlayLatch.countDown()
                }

                override fun onRemoteSeek(posMs: Long, seq: Long, origin: String) {
                    guestEvents.add("REMOTE_SEEK:$posMs")
                    guestSeekLatch.countDown()
                }

                override fun onViewerAction(viewerName: String, action: String, posMs: Long, peerId: String) {
                    guestEvents.add("ACTION:$viewerName:$action")
                }
            },
            stateProvider = {
                WatchPartySyncController.PlaybackSnapshot(posMs = 60_000L, isPlaying = true, isFrameReady = true)
            }
        )

        val endpoint = host.startHost("127.0.0.1", "tok-pip-host-sync", hostViewerName = "HostUser")
        assertNotNull(endpoint)
        try {
            assertTrue(guest.connectGuest("127.0.0.1", endpoint.port, "tok-pip-host-sync", viewerName = "ViewerUser"))
            Thread.sleep(150L)

            val hostPipSession = MoviePipSession(
                movie = DesktopMediaItem(id = "movie-1", title = "Dune"),
                player = hostPlayer,
                watchPartySyncController = host,
                isWatchPartyHost = true
            )

            performPipTogglePlayPause(hostPipSession)
            assertTrue(guestPauseLatch.await(3, TimeUnit.SECONDS))
            performPipTogglePlayPause(hostPipSession)
            assertTrue(guestPlayLatch.await(3, TimeUnit.SECONDS))
            performPipSeek(hostPipSession, 0.25f)
            assertTrue(guestSeekLatch.await(3, TimeUnit.SECONDS))

            assertTrue(guestEvents.contains("ACTION:HostUser:PAUSE"))
            assertTrue(guestEvents.contains("ACTION:HostUser:PLAY"))
            assertTrue(guestEvents.contains("ACTION:HostUser:SEEK"))
            assertTrue(guestEvents.contains("REMOTE_SEEK:50000"))

            // Without a controller, miniplayer falls back cleanly to local toggle / seekToFraction.
            val localPlayer = FakeVideoPlayer(initialPlaying = true, initialDurationMs = 0L, initialFirstFrameRendered = false)
            val localSession = MoviePipSession(
                movie = DesktopMediaItem(id = "movie-2", title = "Local"),
                player = localPlayer,
                watchPartySyncController = null
            )
            performPipTogglePlayPause(localSession)
            assertFalse(localPlayer.isPlaying)
            assertEquals(1, localPlayer.togglePlayPauseCalls)
            performPipSeek(localSession, 0.4f)
            assertEquals(0.4f, localPlayer.lastSeekFraction)
            assertTrue(localPlayer.seekTimes.isEmpty())
        } finally {
            guest.stop(broadcastEnd = false)
            host.stop(broadcastEnd = false)
        }
    }

    @Test
    fun hostHeartbeatRefreshesCanonicalStateBeforeFirstExplicitToggle() {
        // Simulate WatchPartyHostManager.startHostSession calling startHost before bindPlayerBridge,
        // so the initial stateProvider returns isPlaying = false, and later reports isPlaying = true.
        val hostBoundPlaying = AtomicBoolean(false)
        val hostPos = AtomicLong(10_000L)
        val guestPlaying = AtomicBoolean(false)
        val guestReconciledPlay = CountDownLatch(1)

        val host = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {},
            stateProvider = {
                WatchPartySyncController.PlaybackSnapshot(
                    posMs = hostPos.get(),
                    isPlaying = hostBoundPlaying.get(),
                    isFrameReady = true
                )
            },
            heartbeatIntervalMs = 500L
        )
        val guest = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onJoinState(posMs: Long, isPlaying: Boolean, seq: Long) {
                    guestPlaying.set(isPlaying)
                }

                override fun onRemotePlay(posMs: Long, seq: Long, origin: String) {
                    guestPlaying.set(true)
                    guestReconciledPlay.countDown()
                }
            },
            stateProvider = {
                WatchPartySyncController.PlaybackSnapshot(
                    posMs = hostPos.get(),
                    isPlaying = guestPlaying.get(),
                    isFrameReady = true
                )
            },
            heartbeatIntervalMs = 500L
        )

        val endpoint = host.startHost("127.0.0.1", "tok-hb-refresh", hostViewerName = "HostUser")
        assertNotNull(endpoint)
        try {
            assertTrue(guest.connectGuest("127.0.0.1", endpoint.port, "tok-hb-refresh", viewerName = "ViewerUser"))
            Thread.sleep(150L)
            assertFalse(guestPlaying.get())

            // Host player finishes loading / binds and begins playing with canonicalPlayStateSeq still 0.
            hostBoundPlaying.set(true)
            assertTrue(
                guestReconciledPlay.await(3, TimeUnit.SECONDS),
                "Expected Guest to reconcile to playing once Host heartbeat refreshed canonicalIsPlaying"
            )
            assertTrue(guestPlaying.get())
        } finally {
            guest.stop(broadcastEnd = false)
            host.stop(broadcastEnd = false)
        }
    }
}
