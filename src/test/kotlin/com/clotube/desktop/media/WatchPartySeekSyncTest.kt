package com.clotube.desktop.media

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WatchPartySeekSyncTest {

    @Test
    fun shouldAcceptSeekTimeTickRejectsStaleForwardTicksAfterSeekBack() {
        // Seeking backward from 30:00 (1,800,000 ms) to 10:00 (600,000 ms)
        assertFalse(
            shouldAcceptSeekTimeTick(
                newTimeMs = 1_800_000L,
                pendingTargetMs = 600_000L,
                pendingFromMs = 1_800_000L,
                elapsedSinceSeekMs = 400L
            )
        )
        // Still rejects slightly progressed old forward timestamp while LibVLC flushes
        assertFalse(
            shouldAcceptSeekTimeTick(
                newTimeMs = 1_801_200L,
                pendingTargetMs = 600_000L,
                pendingFromMs = 1_800_000L,
                elapsedSinceSeekMs = 1_500L
            )
        )
        // Accepts once LibVLC lands near the target (keyframe tolerance)
        assertTrue(
            shouldAcceptSeekTimeTick(
                newTimeMs = 598_500L,
                pendingTargetMs = 600_000L,
                pendingFromMs = 1_800_000L,
                elapsedSinceSeekMs = 500L
            )
        )
        // Accepts 4K HEVC keyframe landing 9s away from target since it clearly left 30:00
        assertTrue(
            shouldAcceptSeekTimeTick(
                newTimeMs = 609_000L,
                pendingTargetMs = 600_000L,
                pendingFromMs = 1_800_000L,
                elapsedSinceSeekMs = 500L
            )
        )
        // Accepts after safety timeout so playback can never stall pinned
        assertTrue(
            shouldAcceptSeekTimeTick(
                newTimeMs = 1_800_000L,
                pendingTargetMs = 600_000L,
                pendingFromMs = 1_800_000L,
                elapsedSinceSeekMs = VLC_PENDING_SEEK_SETTLE_TIMEOUT_MS
            )
        )
        // Seeking forward from 10:00 to 30:00 rejects stale 10:00 tick
        assertFalse(
            shouldAcceptSeekTimeTick(
                newTimeMs = 601_000L,
                pendingTargetMs = 1_800_000L,
                pendingFromMs = 600_000L,
                elapsedSinceSeekMs = 300L
            )
        )
    }

    @Test
    fun backwardSeekDoesNotTriggerForwardDriftCorrectionFromStaleHostPosition() {
        // Host player still reports stale pre-seek 30:00 for a moment after backward seek to 10:00.
        val hostReportedPosMs = AtomicLong(1_800_000L)
        val guestPosMs = AtomicLong(1_800_000L)
        val guestDriftCorrections = CopyOnWriteArrayList<Long>()
        val guestRemoteSeeks = CopyOnWriteArrayList<Long>()
        val hostRemoteSeeks = CopyOnWriteArrayList<Long>()
        val hostReceivedSeek = CountDownLatch(1)
        val guestActionLatch = CountDownLatch(1)

        val host = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onRemoteSeek(posMs: Long, seq: Long, origin: String) {
                    hostRemoteSeeks.add(posMs)
                    hostReceivedSeek.countDown()
                }
            },
            stateProvider = {
                WatchPartySyncController.PlaybackSnapshot(
                    posMs = hostReportedPosMs.get(),
                    isPlaying = true,
                    isFrameReady = true
                )
            },
            heartbeatIntervalMs = 500L
        )
        val guest = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onRemoteSeek(posMs: Long, seq: Long, origin: String) {
                    guestRemoteSeeks.add(posMs)
                    guestPosMs.set(posMs)
                }

                override fun onViewerAction(viewerName: String, action: String, posMs: Long, peerId: String) {
                    if (action == "SEEK") guestActionLatch.countDown()
                }

                override fun onDriftCorrection(targetPosMs: Long, hostIsPlaying: Boolean, driftMs: Long) {
                    guestDriftCorrections.add(targetPosMs)
                }
            },
            stateProvider = {
                WatchPartySyncController.PlaybackSnapshot(
                    posMs = guestPosMs.get(),
                    isPlaying = true,
                    isFrameReady = true
                )
            },
            heartbeatIntervalMs = 500L
        )

        val endpoint = host.startHost("127.0.0.1", "tok-seek-back-fix", hostViewerName = "Angshu")
        assertNotNull(endpoint)
        try {
            assertTrue(guest.connectGuest("127.0.0.1", endpoint.port, "tok-seek-back-fix", viewerName = "Riya"))
            Thread.sleep(150L)

            // Guest seeks backward from 30:00 to 10:00 while Host decoder still reports 30:00!
            guestPosMs.set(600_000L)
            guest.sendSeek(posMs = 600_000L, isFinal = true)
            assertTrue(hostReceivedSeek.await(3, TimeUnit.SECONDS))
            assertTrue(guestActionLatch.await(3, TimeUnit.SECONDS))
            assertEquals(listOf(600_000L), hostRemoteSeeks.toList())
            // Sender must NOT receive a double-seek echo that snaps playback back to 10:00 after 1-3s!
            assertTrue(
                guestRemoteSeeks.isEmpty(),
                "Expected sender's echoed SEEK not to re-seek Guest, got $guestRemoteSeeks"
            )

            // Wait through multiple 500ms heartbeats while Host player still reports stale 1,800,000 ms.
            Thread.sleep(1_300L)

            assertTrue(
                guestDriftCorrections.isEmpty(),
                "Expected zero forward drift corrections after backward seek, got $guestDriftCorrections"
            )
            // Host's authoritative position resolver must clamp stale 30:00 back to 10:00 during seek holdoff.
            assertEquals(600_000L, host.resolveAuthoritativeHostPosMs(1_800_000L))
        } finally {
            guest.stop(broadcastEnd = false)
            host.stop(broadcastEnd = false)
        }
    }

    @Test
    fun resolveAuthoritativeHostPosMsUnlocksOnceDecoderLandsNearTarget() {
        val host = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {},
            stateProvider = { WatchPartySyncController.PlaybackSnapshot(posMs = 1_800_000L, isPlaying = true, isFrameReady = true) }
        )
        val endpoint = host.startHost("127.0.0.1", "tok-seek-unlock")
        assertNotNull(endpoint)
        try {
            host.sendSeek(posMs = 600_000L, isFinal = true)
            // Still reporting old forward timestamp -> anchored at 600,000 ms
            assertEquals(600_000L, host.resolveAuthoritativeHostPosMs(1_800_000L))
            // Decoder lands on 4K keyframe 9s past target -> unlocked immediately (never snaps back to 600,000!)
            assertEquals(609_000L, host.resolveAuthoritativeHostPosMs(609_000L))
            // Subsequent progression flows freely
            assertEquals(615_000L, host.resolveAuthoritativeHostPosMs(615_000L))
        } finally {
            host.stop(broadcastEnd = false)
        }
    }
}
