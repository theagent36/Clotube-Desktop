package com.clotube.desktop.media

import androidx.compose.ui.geometry.Rect
import com.clotube.desktop.ui.components.KillfeedAction
import com.clotube.desktop.ui.components.KillfeedScheduler
import com.clotube.desktop.ui.components.WatchPartyViewerNotification
import com.clotube.desktop.ui.components.computeContrastRatio
import com.clotube.desktop.ui.components.computeRelativeLuminance
import com.clotube.desktop.ui.components.computeRenderedVideoRect
import com.clotube.desktop.ui.components.formatWatchPartyActionLabel
import com.clotube.desktop.ui.components.formatWatchPartyActionTime
import com.clotube.desktop.ui.components.pickBestContrastTextColor
import com.clotube.desktop.ui.components.shouldUseDarkText
import com.clotube.desktop.ui.theme.ClotubeStudioTokens
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WatchPartyViewerNotificationTest {

    @Test
    fun sanitizeViewerNameHandlesControlCharsWhitespaceTruncationAndUnicode() {
        assertEquals("Guest", WatchPartySyncController.sanitizeViewerName(""))
        assertEquals("Guest", WatchPartySyncController.sanitizeViewerName("   \n\t  "))
        assertEquals("Alice Smith", WatchPartySyncController.sanitizeViewerName("  Alice\r\n  Smith\t"))
        assertEquals("José García", WatchPartySyncController.sanitizeViewerName("José García"))
        val overlong = "A".repeat(80)
        assertEquals(WatchPartySyncController.MAX_VIEWER_NAME_CHARS, WatchPartySyncController.sanitizeViewerName(overlong).length)
        assertEquals("", WatchPartySyncController.sanitizeViewerName("   ", fallback = ""))
    }

    @Test
    fun viewerEventMessagesRoundTripThroughJsonWithEscapesAndUnicode() {
        val joinMsg = WatchPartySyncController.SyncMessage(
            type = WatchPartySyncController.MessageType.VIEWER_JOINED,
            posMs = 0L,
            seq = 7L,
            origin = WatchPartySyncController.ORIGIN_HOST,
            viewerName = "Riya \"R\"\\José",
            peerId = "guest-3"
        )
        val encodedJoin = WatchPartySyncController.encodeMessage(joinMsg)
        val decodedJoin = WatchPartySyncController.decodeMessage(encodedJoin)
        assertNotNull(decodedJoin)
        assertEquals(WatchPartySyncController.MessageType.VIEWER_JOINED, decodedJoin.type)
        assertEquals("Riya \"R\"\\José", decodedJoin.viewerName)
        assertEquals("guest-3", decodedJoin.peerId)
        assertEquals(7L, decodedJoin.seq)

        val leaveMsg = WatchPartySyncController.SyncMessage(
            type = WatchPartySyncController.MessageType.VIEWER_LEFT,
            posMs = 0L,
            seq = 8L,
            origin = WatchPartySyncController.ORIGIN_HOST,
            viewerName = "Angshuman",
            peerId = "guest-4"
        )
        val decodedLeave = WatchPartySyncController.decodeMessage(WatchPartySyncController.encodeMessage(leaveMsg))
        assertNotNull(decodedLeave)
        assertEquals(WatchPartySyncController.MessageType.VIEWER_LEFT, decodedLeave.type)
        assertEquals("Angshuman", decodedLeave.viewerName)
        assertEquals("guest-4", decodedLeave.peerId)
    }

    @Test
    fun notificationDisplayTextMatchesJoinAndLeaveFormat() {
        assertEquals("Alice joined", WatchPartyViewerNotification(1L, "Alice", isJoin = true).displayText)
        assertEquals("Alice left", WatchPartyViewerNotification(2L, "Alice", isJoin = false).displayText)
        assertEquals("Alice paused", WatchPartyViewerNotification(3L, "Alice", actionText = "paused").displayText)
        assertEquals("Alice played", WatchPartyViewerNotification(4L, "Alice", actionText = "played").displayText)
        assertEquals(
            "Alice seeked to 02:05",
            WatchPartyViewerNotification(5L, "Alice", actionText = formatWatchPartyActionLabel("SEEK", 125_000L)!!).displayText
        )
        assertEquals("1:02:05", formatWatchPartyActionTime(3_725_000L))
        assertEquals(null, formatWatchPartyActionLabel("VOLUME", 50L))
        assertEquals(null, formatWatchPartyActionLabel("SUBTITLE", 1L))
        assertEquals(null, formatWatchPartyActionLabel("AUDIO", 2L))
    }

    @Test
    fun hostAndGuestPlayPauseSeekEmitAuthoritativeActionNotificationsWithoutDuplicates() {
        val hostActions = CopyOnWriteArrayList<String>()
        val guest1Actions = CopyOnWriteArrayList<String>()
        val guest2Actions = CopyOnWriteArrayList<String>()
        val hostLatch = CountDownLatch(3) // host pause, guest1 seek, guest2 play
        val g1Latch = CountDownLatch(3)
        val g2Latch = CountDownLatch(3)

        val host = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onViewerAction(viewerName: String, action: String, posMs: Long, peerId: String) {
                    hostActions.add("$viewerName:$action:$posMs")
                    hostLatch.countDown()
                }
            },
            stateProvider = { WatchPartySyncController.PlaybackSnapshot(posMs = 30_000L, isPlaying = true, isFrameReady = true) }
        )
        val g1 = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onViewerAction(viewerName: String, action: String, posMs: Long, peerId: String) {
                    guest1Actions.add("$viewerName:$action:$posMs")
                    g1Latch.countDown()
                }
            },
            stateProvider = { WatchPartySyncController.PlaybackSnapshot(posMs = 30_000L, isPlaying = true, isFrameReady = true) }
        )
        val g2 = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onViewerAction(viewerName: String, action: String, posMs: Long, peerId: String) {
                    guest2Actions.add("$viewerName:$action:$posMs")
                    g2Latch.countDown()
                }
            },
            stateProvider = { WatchPartySyncController.PlaybackSnapshot(posMs = 30_000L, isPlaying = true, isFrameReady = true) }
        )

        val endpoint = host.startHost("127.0.0.1", "tok-actions-test", hostViewerName = "Angshu")
        assertNotNull(endpoint)
        try {
            assertTrue(g1.connectGuest("127.0.0.1", endpoint.port, "tok-actions-test", viewerName = "Riya"))
            assertTrue(g2.connectGuest("127.0.0.1", endpoint.port, "tok-actions-test", viewerName = "Dev"))
            Thread.sleep(150L)

            host.sendLocalPlayState(isPlaying = false, posMs = 45_000L)
            g1.sendSeek(posMs = 120_000L, isFinal = true)
            g2.sendLocalPlayState(isPlaying = true, posMs = 120_000L)

            assertTrue(hostLatch.await(3, TimeUnit.SECONDS))
            assertTrue(g1Latch.await(3, TimeUnit.SECONDS))
            assertTrue(g2Latch.await(3, TimeUnit.SECONDS))

            val expectedHost = "Angshu:PAUSE:45000"
            val expectedSeek = "Riya:SEEK:120000"
            // Uses the newly anchored seek target (120000), never the stale pre-seek 30000.
            val expectedPlay = "Dev:PLAY:120000"
            assertEquals(setOf(expectedHost, expectedSeek, expectedPlay), hostActions.toSet())
            assertEquals(setOf(expectedHost, expectedSeek, expectedPlay), guest1Actions.toSet())
            assertEquals(setOf(expectedHost, expectedSeek, expectedPlay), guest2Actions.toSet())
            assertEquals(3, hostActions.size)
            assertEquals(3, guest1Actions.size)
            assertEquals(3, guest2Actions.size)
        } finally {
            g1.stop(broadcastEnd = false)
            g2.stop(broadcastEnd = false)
            host.stop(broadcastEnd = false)
        }
    }

    @Test
    fun killfeedStacksSimultaneousJoinsAndSlidesSurvivorsUpOnSpacedDismissals() {
        val scheduler = KillfeedScheduler(
            maxVisible = 5,
            maxPending = 20,
            enterSlideDurationMs = 340L,
            enterStaggerMs = 55L,
            holdDurationMs = 3000L,
            holdBurstDurationMs = 1500L,
            exitLeadBeforeCollapseMs = 60L,
            minExitSpacingMs = 380L,
            removeAfterExitMs = 340L
        )
        scheduler.enqueue(WatchPartyViewerNotification(1L, "Alice", isJoin = true))
        scheduler.enqueue(WatchPartyViewerNotification(2L, "Bob", isJoin = true))
        scheduler.enqueue(WatchPartyViewerNotification(3L, "Charlie", isJoin = false))

        // Simultaneous arrivals stagger cleanly into slots 0, 1, 2 (each beneath the previous).
        assertEquals(
            listOf(KillfeedAction.Spawn(WatchPartyViewerNotification(1L, "Alice", true), 0)),
            scheduler.tick(1000L)
        )
        assertTrue(scheduler.tick(1020L).isEmpty())
        assertEquals(
            listOf(KillfeedAction.Spawn(WatchPartyViewerNotification(2L, "Bob", true), 1)),
            scheduler.tick(1055L)
        )
        assertEquals(
            listOf(KillfeedAction.Spawn(WatchPartyViewerNotification(3L, "Charlie", false), 2)),
            scheduler.tick(1110L)
        )

        // Alice expires first at 1000 + 340 + 3000 = 4340ms -> slides right.
        assertEquals(listOf(KillfeedAction.BeginExit(1L)), scheduler.tick(4340L))

        // After 60ms clearance lead, Bob and Charlie shift upward to slots 0 and 1.
        assertTrue(scheduler.tick(4399L).isEmpty())
        assertEquals(
            listOf(KillfeedAction.MoveSlot(2L, 0), KillfeedAction.MoveSlot(3L, 1)),
            scheduler.tick(4400L)
        )

        // Alice unmounts after exit slide completes.
        assertEquals(listOf(KillfeedAction.Remove(1L)), scheduler.tick(4680L))

        // Bob waits for minExitSpacingMs (4340 + 380 = 4720ms) instead of exiting right on top of Alice.
        assertTrue(scheduler.tick(4719L).isEmpty())
        assertEquals(listOf(KillfeedAction.BeginExit(2L)), scheduler.tick(4720L))
        assertEquals(listOf(KillfeedAction.MoveSlot(3L, 0)), scheduler.tick(4780L))
        assertEquals(listOf(KillfeedAction.Remove(2L)), scheduler.tick(5060L))

        // Charlie waits for 4720 + 380 = 5100ms, then exits cleanly.
        assertEquals(listOf(KillfeedAction.BeginExit(3L)), scheduler.tick(5100L))
        assertEquals(listOf(KillfeedAction.Remove(3L)), scheduler.tick(5440L))
        assertTrue(scheduler.isEmpty())
        assertEquals(null, scheduler.nextWaitMs(5500L))
    }

    @Test
    fun killfeedCapsVisibleRowsAcceleratesOverflowAndDeliversEveryViewerInOrder() {
        val scheduler = KillfeedScheduler(
            maxVisible = 5,
            maxPending = 20,
            enterSlideDurationMs = 340L,
            enterStaggerMs = 55L,
            holdDurationMs = 3000L,
            holdBurstDurationMs = 1500L,
            exitLeadBeforeCollapseMs = 60L,
            minExitSpacingMs = 380L,
            removeAfterExitMs = 340L
        )
        for (i in 1..7) {
            scheduler.enqueue(WatchPartyViewerNotification(i.toLong(), "User$i", isJoin = true))
        }

        val spawned = mutableListOf<Pair<Long, Int>>()
        val exited = mutableListOf<Long>()
        val removed = mutableListOf<Long>()
        var now = 0L
        var safetySteps = 0
        while (!scheduler.isEmpty() && safetySteps < 200) {
            val actions = scheduler.tick(now)
            for (action in actions) {
                when (action) {
                    is KillfeedAction.Spawn -> {
                        assertTrue(action.slotIndex in 0..4, "Slot ${action.slotIndex} must stay within maxVisible")
                        spawned.add(action.notification.id to action.slotIndex)
                    }
                    is KillfeedAction.BeginExit -> exited.add(action.id)
                    is KillfeedAction.Remove -> removed.add(action.id)
                    is KillfeedAction.MoveSlot -> Unit
                }
            }
            val wait = scheduler.nextWaitMs(now) ?: break
            now += wait
            safetySteps++
        }

        assertTrue(scheduler.isEmpty())
        assertEquals(listOf(1L to 0, 2L to 1, 3L to 2, 4L to 3, 5L to 4, 6L to 4, 7L to 4), spawned)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L), exited)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L), removed)

        // Verify overflow user 6 entered after accelerated burst exit (~1840 + 60 = 1900), well before 3340ms hold.
        assertTrue(now < 6000L, "Expected burst drain < 6000ms, got ${now}ms")
    }

    @Test
    fun killfeedClearResetsPendingAndStartsNextNotificationAtTopSlot() {
        val scheduler = KillfeedScheduler()
        scheduler.enqueue(WatchPartyViewerNotification(1L, "Alice", isJoin = true))
        scheduler.enqueue(WatchPartyViewerNotification(2L, "Bob", isJoin = true))
        assertEquals(
            listOf(KillfeedAction.Spawn(WatchPartyViewerNotification(1L, "Alice", true), 0)),
            scheduler.tick(2000L)
        )
        scheduler.clear()
        assertTrue(scheduler.isEmpty())
        assertEquals(null, scheduler.nextWaitMs(2000L))

        scheduler.enqueue(WatchPartyViewerNotification(3L, "Charlie", isJoin = true))
        assertEquals(
            listOf(KillfeedAction.Spawn(WatchPartyViewerNotification(3L, "Charlie", true), 0)),
            scheduler.tick(2100L)
        )
    }

    @Test
    fun contrastPickerSelectsOptimalInkAndAppliesHysteresis() {
        val blackLum = computeRelativeLuminance(0f, 0f, 0f)
        val whiteLum = computeRelativeLuminance(1f, 1f, 1f)
        assertEquals(ClotubeStudioTokens.StudioWhite, pickBestContrastTextColor(blackLum, previouslyDarkText = false))
        assertEquals(ClotubeStudioTokens.StudioWhiteInk, pickBestContrastTextColor(whiteLum, previouslyDarkText = false))

        val lightLum = computeRelativeLuminance(
            ClotubeStudioTokens.StudioWhite.red,
            ClotubeStudioTokens.StudioWhite.green,
            ClotubeStudioTokens.StudioWhite.blue
        )
        val darkLum = computeRelativeLuminance(
            ClotubeStudioTokens.StudioWhiteInk.red,
            ClotubeStudioTokens.StudioWhiteInk.green,
            ClotubeStudioTokens.StudioWhiteInk.blue
        )
        assertTrue(computeContrastRatio(lightLum, blackLum) > 18f)
        assertTrue(computeContrastRatio(darkLum, whiteLum) > 18f)

        // Bright green & yellow scenes pick dark ink; deep navy picks light ink.
        assertTrue(shouldUseDarkText(computeRelativeLuminance(0f, 1f, 0f), previouslyDarkText = false))
        assertTrue(shouldUseDarkText(computeRelativeLuminance(1f, 0.95f, 0.2f), previouslyDarkText = false))
        assertFalse(shouldUseDarkText(computeRelativeLuminance(0.05f, 0.1f, 0.35f), previouslyDarkText = true))

        // Near the ~0.181 crossover point, keep previous polarity to avoid flicker.
        assertFalse(shouldUseDarkText(0.185f, previouslyDarkText = false))
        assertTrue(shouldUseDarkText(0.175f, previouslyDarkText = true))
    }

    @Test
    fun renderedVideoRectAccountsForLetterboxAndPillarbox() {
        // 2.39:1 movie inside 16:9 (1920x1080) viewport -> top/bottom letterbox bars.
        val letterbox = computeRenderedVideoRect(
            viewportWidth = 1920f,
            viewportHeight = 1080f,
            frameWidth = 1920,
            frameHeight = 804,
            videoAspectRatio = 1920f / 804f
        )
        assertEquals(0f, letterbox.left, 0.5f)
        assertEquals(1920f, letterbox.right, 0.5f)
        assertTrue(letterbox.top > 130f && letterbox.top < 145f)
        assertTrue(abs((1080f - letterbox.bottom) - letterbox.top) < 1f)

        // 4:3 video inside 16:9 viewport -> left/right pillarbox bars.
        val pillarbox = computeRenderedVideoRect(
            viewportWidth = 1920f,
            viewportHeight = 1080f,
            frameWidth = 1440,
            frameHeight = 1080,
            videoAspectRatio = 4f / 3f
        )
        assertEquals(0f, pillarbox.top, 0.5f)
        assertEquals(1080f, pillarbox.bottom, 0.5f)
        assertTrue(pillarbox.left > 235f && pillarbox.left < 245f)
        assertTrue(abs((1920f - pillarbox.right) - pillarbox.left) < 1f)

        // Exact aspect match fills viewport.
        assertEquals(
            Rect(0f, 0f, 1920f, 1080f),
            computeRenderedVideoRect(1920f, 1080f, 1920, 1080, 16f / 9f)
        )
    }

    @Test
    fun hostAndGuestsReceiveJoinAndLeaveEventsExactlyOnceWithoutHostShutdownNoise() {
        val hostEvents = CopyOnWriteArrayList<String>()
        val guest1Events = CopyOnWriteArrayList<String>()
        val guest2Events = CopyOnWriteArrayList<String>()

        val hostSawAliceJoin = CountDownLatch(1)
        val hostSawBobJoin = CountDownLatch(1)
        val hostSawDefaultJoin = CountDownLatch(1)
        val guest1SawBobJoin = CountDownLatch(1)
        val guest1SawBobLeave = CountDownLatch(1)
        val hostSawBobLeave = CountDownLatch(1)
        val hostSawAliceLeave = CountDownLatch(1)
        val hostSawDefaultLeave = CountDownLatch(1)

        val snapshot = { WatchPartySyncController.PlaybackSnapshot(posMs = 12_000L, isPlaying = true) }

        val host = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onViewerJoined(viewerName: String, peerId: String) {
                    hostEvents.add("JOIN:$viewerName")
                    when (viewerName) {
                        "Alice" -> hostSawAliceJoin.countDown()
                        "Bob" -> hostSawBobJoin.countDown()
                        "Guest" -> hostSawDefaultJoin.countDown()
                    }
                }

                override fun onViewerLeft(viewerName: String, peerId: String) {
                    hostEvents.add("LEAVE:$viewerName")
                    when (viewerName) {
                        "Bob" -> hostSawBobLeave.countDown()
                        "Alice" -> hostSawAliceLeave.countDown()
                        "Guest" -> hostSawDefaultLeave.countDown()
                    }
                }
            },
            stateProvider = snapshot
        )

        val guest1 = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onViewerJoined(viewerName: String, peerId: String) {
                    guest1Events.add("JOIN:$viewerName")
                    if (viewerName == "Bob") guest1SawBobJoin.countDown()
                }

                override fun onViewerLeft(viewerName: String, peerId: String) {
                    guest1Events.add("LEAVE:$viewerName")
                    if (viewerName == "Bob") guest1SawBobLeave.countDown()
                }
            },
            stateProvider = snapshot
        )

        val guest2 = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onViewerJoined(viewerName: String, peerId: String) {
                    guest2Events.add("JOIN:$viewerName")
                }

                override fun onViewerLeft(viewerName: String, peerId: String) {
                    guest2Events.add("LEAVE:$viewerName")
                }
            },
            stateProvider = snapshot
        )

        val guest3NoName = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {},
            stateProvider = snapshot
        )

        try {
            val endpoint = host.startHost(
                bindAddress = "127.0.0.1",
                sessionToken = "tok-test-123",
                port = 0,
                hostViewerName = "HostUser"
            )
            assertNotNull(endpoint)

            assertTrue(guest1.connectGuest("127.0.0.1", endpoint.port, "tok-test-123", viewerName = "Alice"))
            assertTrue(hostSawAliceJoin.await(3, TimeUnit.SECONDS))

            assertTrue(guest2.connectGuest("127.0.0.1", endpoint.port, "tok-test-123", viewerName = "Bob"))
            assertTrue(hostSawBobJoin.await(3, TimeUnit.SECONDS))
            assertTrue(guest1SawBobJoin.await(3, TimeUnit.SECONDS))

            // Joining guest must not receive a self-join event.
            Thread.sleep(150L)
            assertFalse(guest2Events.contains("JOIN:Bob"))
            assertFalse(guest1Events.contains("JOIN:Alice"))

            // Guest 2 leaves -> Host and Guest 1 receive LEAVE:Bob exactly once.
            guest2.stop()
            assertTrue(hostSawBobLeave.await(3, TimeUnit.SECONDS))
            assertTrue(guest1SawBobLeave.await(3, TimeUnit.SECONDS))
            Thread.sleep(150L)
            assertEquals(1, hostEvents.count { it == "LEAVE:Bob" })
            assertEquals(1, guest1Events.count { it == "LEAVE:Bob" })

            // Guest 3 connects with blank viewer name -> falls back to "Guest".
            assertTrue(guest3NoName.connectGuest("127.0.0.1", endpoint.port, "tok-test-123", viewerName = ""))
            assertTrue(hostSawDefaultJoin.await(3, TimeUnit.SECONDS))
            guest3NoName.stop()
            assertTrue(hostSawDefaultLeave.await(3, TimeUnit.SECONDS))

            // Guest 1 leaves -> Host receives LEAVE:Alice exactly once.
            guest1.stop()
            assertTrue(hostSawAliceLeave.await(3, TimeUnit.SECONDS))
            Thread.sleep(150L)
            assertEquals(1, hostEvents.count { it == "LEAVE:Alice" })

            // Host stops cleanly with a connected guest -> no spurious host LEAVE event.
            val guest4 = WatchPartySyncController(
                listener = object : WatchPartySyncController.Listener {},
                stateProvider = snapshot
            )
            try {
                val hostCountBeforeStop = hostEvents.size
                assertTrue(guest4.connectGuest("127.0.0.1", endpoint.port, "tok-test-123", viewerName = "Charlie"))
                val deadline = System.currentTimeMillis() + 3000L
                while (hostEvents.size == hostCountBeforeStop && System.currentTimeMillis() < deadline) {
                    Thread.sleep(20L)
                }
                assertTrue(hostEvents.contains("JOIN:Charlie"))
                host.stop(broadcastEnd = true)
                Thread.sleep(250L)
                assertFalse(hostEvents.contains("LEAVE:Charlie"))
            } finally {
                guest4.stop()
            }
        } finally {
            guest1.stop()
            guest2.stop()
            guest3NoName.stop()
            host.stop(broadcastEnd = false)
        }
    }
}
