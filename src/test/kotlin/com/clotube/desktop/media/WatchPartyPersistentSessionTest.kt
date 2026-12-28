package com.clotube.desktop.media

import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WatchPartyPersistentSessionTest {

    @Test
    fun mediaSwitchMessageRoundTripsWithEpochAndKind() {
        val meta = WatchPartyMediaMetadata(
            title = "Interstellar",
            durationMs = 10_140_000L,
            releaseYear = "2014",
            genre = "Sci-Fi",
            plotSummary = "A team of explorers travel through a wormhole."
        )
        val msg = WatchPartySyncController.SyncMessage(
            type = WatchPartySyncController.MessageType.MEDIA_SWITCH,
            posMs = 12_500L,
            seq = 19L,
            origin = WatchPartySyncController.ORIGIN_HOST,
            isPlaying = true,
            durationMs = meta.durationMs,
            metadata = meta,
            playStateSeq = 7L,
            mediaEpoch = 4L,
            mediaKind = WatchPartySyncController.MEDIA_KIND_EPISODE
        )
        val encoded = WatchPartySyncController.encodeMessage(msg)
        val decoded = WatchPartySyncController.decodeMessage(encoded)
        assertNotNull(decoded)
        assertEquals(WatchPartySyncController.MessageType.MEDIA_SWITCH, decoded.type)
        assertEquals(4L, decoded.mediaEpoch)
        assertEquals(WatchPartySyncController.MEDIA_KIND_EPISODE, decoded.mediaKind)
        assertEquals("Interstellar", decoded.metadata?.title)
        assertEquals("2014", decoded.metadata?.releaseYear)
        assertEquals(12_500L, decoded.posMs)
        assertEquals(7L, decoded.playStateSeq)
    }

    @Test
    fun appendMediaEpochToStreamUrlReplacesOrAddsCleanly() {
        assertEquals(
            "http://192.168.1.10:5000/share/tok?m=3",
            WatchPartyHostManager.appendMediaEpochToStreamUrl("http://192.168.1.10:5000/share/tok", 3L)
        )
        assertEquals(
            "http://192.168.1.10:5000/share/tok?sync=5001&m=4",
            WatchPartyHostManager.appendMediaEpochToStreamUrl("http://192.168.1.10:5000/share/tok?sync=5001&m=2", 4L)
        )
    }

    @Test
    fun lanShareServerSwapsMediaEpochPreservesTokenAndRejectsStaleEpochRequests() {
        val buf1 = SharedFanOutBuffer(
            fileId = "movie-a",
            initialTotalSize = 100L,
            initialContentType = "video/mp4",
            windowCapacityBytes = SharedFanOutBuffer.MIN_WINDOW_BYTES,
            headerCacheCapacityBytes = 0,
            footerCacheCapacityBytes = 0
        )
        val payload1 = ByteArray(100) { 'A'.code.toByte() }
        buf1.write(0L, payload1, 0, payload1.size)

        val session1 = LanShareServer.startSession(buffer = buf1, bindAddress = "127.0.0.1", port = 0)
        assertNotNull(session1)
        try {
            val epoch1 = session1.mediaEpoch
            val baseUrl = session1.shareUrl
            val token1 = session1.sessionToken

            // Epoch 1 request succeeds.
            val conn1 = URI("$baseUrl?m=$epoch1").toURL().openConnection() as HttpURLConnection
            conn1.setRequestProperty("Range", "bytes=0-9")
            assertEquals(206, conn1.responseCode)
            assertEquals("AAAAAAAAAA", conn1.inputStream.readBytes().toString(Charsets.UTF_8))
            conn1.disconnect()

            // Switch to Movie B without restarting the HTTP listener.
            val buf2 = SharedFanOutBuffer(
                fileId = "movie-b",
                initialTotalSize = 100L,
                initialContentType = "video/mp4",
                windowCapacityBytes = SharedFanOutBuffer.MIN_WINDOW_BYTES,
                headerCacheCapacityBytes = 0,
                footerCacheCapacityBytes = 0
            )
            val payload2 = ByteArray(100) { 'B'.code.toByte() }
            buf2.write(0L, payload2, 0, payload2.size)

            val session2 = LanShareServer.switchSessionMedia(buf2)
            assertNotNull(session2)
            assertEquals(token1, session2.sessionToken)
            assertEquals(baseUrl, session2.shareUrl)
            assertNotEquals(epoch1, session2.mediaEpoch)
            assertTrue(buf1.isClosed())

            // Stale epoch 1 request is rejected with 409 Conflict (prevents cross-movie byte mixing).
            val staleConn = URI("$baseUrl?m=$epoch1").toURL().openConnection() as HttpURLConnection
            staleConn.setRequestProperty("Range", "bytes=0-9")
            assertEquals(409, staleConn.responseCode)
            staleConn.disconnect()

            // Epoch 2 serves Movie B cleanly.
            val conn2 = URI("$baseUrl?m=${session2.mediaEpoch}").toURL().openConnection() as HttpURLConnection
            conn2.setRequestProperty("Range", "bytes=0-9")
            assertEquals(206, conn2.responseCode)
            assertEquals("BBBBBBBBBB", conn2.inputStream.readBytes().toString(Charsets.UTF_8))
            conn2.disconnect()

            // Idle lobby returns 503 while preserving the listener and token.
            val idleSession = LanShareServer.clearSessionMediaForIdle()
            assertNotNull(idleSession)
            assertEquals(token1, idleSession.sessionToken)
            assertTrue(buf2.isClosed())

            val idleConn = URI("$baseUrl?m=${idleSession.mediaEpoch}").toURL().openConnection() as HttpURLConnection
            assertEquals(503, idleConn.responseCode)
            idleConn.disconnect()
        } finally {
            LanShareServer.stop()
        }
    }

    @Test
    fun syncControllerKeepsGuestsConnectedAcrossMediaSwitchAndIdleTransitions() {
        val host = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {},
            stateProvider = { WatchPartySyncController.PlaybackSnapshot(posMs = 1000L, isPlaying = true, isFrameReady = true) }
        )
        val joinedLatch = CountDownLatch(1)
        val idleLatch = CountDownLatch(1)
        val switchedLatch = CountDownLatch(1)
        val events = CopyOnWriteArrayList<String>()

        val guest = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onJoinMediaContext(mediaEpoch: Long, mediaKind: String, metadata: WatchPartyMediaMetadata?) {
                    events.add("join:$mediaEpoch:$mediaKind:${metadata?.title.orEmpty()}")
                    joinedLatch.countDown()
                }

                override fun onMediaSwitch(
                    mediaEpoch: Long,
                    mediaKind: String,
                    metadata: WatchPartyMediaMetadata,
                    posMs: Long,
                    isPlaying: Boolean,
                    seq: Long
                ) {
                    events.add("switch:$mediaEpoch:$mediaKind:${metadata.title}")
                    if (mediaKind == WatchPartySyncController.MEDIA_KIND_IDLE) {
                        idleLatch.countDown()
                    } else {
                        switchedLatch.countDown()
                    }
                }
            },
            stateProvider = { WatchPartySyncController.PlaybackSnapshot(posMs = 0L, isPlaying = false, isFrameReady = false) }
        )

        val endpoint = host.startHost(
            bindAddress = "127.0.0.1",
            sessionToken = "test-persistent-token-12345",
            initialMetadata = WatchPartyMediaMetadata(title = "Movie One", durationMs = 100_000L),
            initialMediaEpoch = 1L,
            initialMediaKind = WatchPartySyncController.MEDIA_KIND_MOVIE
        )
        assertNotNull(endpoint)
        try {
            assertTrue(guest.connectGuest("127.0.0.1", endpoint.port, "test-persistent-token-12345"))
            assertTrue(joinedLatch.await(3, TimeUnit.SECONDS))

            // Host exits player to pick another title -> enters idle lobby without disconnecting guest.
            host.enterHostIdle(mediaEpoch = 2L)
            assertTrue(idleLatch.await(3, TimeUnit.SECONDS))
            assertTrue(guest.isRunning())
            assertEquals(1, host.connectedGuestCount())

            // Host starts Series Episode 1 -> guest receives fresh metadata and epoch 3 (zero leakage from Movie One).
            host.switchHostMedia(
                mediaEpoch = 3L,
                mediaKind = WatchPartySyncController.MEDIA_KIND_EPISODE,
                metadata = WatchPartyMediaMetadata(title = "Show · S01E01", durationMs = 2_400_000L),
                posMs = 0L,
                isPlaying = false
            )
            assertTrue(switchedLatch.await(3, TimeUnit.SECONDS))
            assertTrue(guest.isRunning())
            assertEquals(1, host.connectedGuestCount())
            assertEquals(
                listOf(
                    "join:1:movie:Movie One",
                    "switch:2:idle:",
                    "switch:3:episode:Show · S01E01"
                ),
                events.toList()
            )
        } finally {
            guest.stop(broadcastEnd = false)
            host.stop(broadcastEnd = false)
        }
    }

    @Test
    fun connectedParticipantsSnapshotMarksHostFirstAndViewersSorted() {
        val leftLatch = CountDownLatch(1)
        val joinedLatch = CountDownLatch(2)
        val host = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onViewerJoined(viewerName: String, peerId: String) {
                    joinedLatch.countDown()
                }
                override fun onViewerLeft(viewerName: String, peerId: String) {
                    leftLatch.countDown()
                }
            },
            stateProvider = { WatchPartySyncController.PlaybackSnapshot(posMs = 0L, isPlaying = false, isFrameReady = true) }
        )
        val viewerB = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {},
            stateProvider = { WatchPartySyncController.PlaybackSnapshot(posMs = 0L, isPlaying = false, isFrameReady = false) }
        )
        val viewerA = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {},
            stateProvider = { WatchPartySyncController.PlaybackSnapshot(posMs = 0L, isPlaying = false, isFrameReady = false) }
        )

        val endpoint = host.startHost("127.0.0.1", "tok-participants-123", hostViewerName = "Angshu")
        assertNotNull(endpoint)
        try {
            assertEquals(
                listOf(WatchPartySyncController.WatchPartyParticipant("host", "Angshu", isHost = true)),
                host.connectedParticipantsSnapshot()
            )
            assertTrue(viewerB.connectGuest("127.0.0.1", endpoint.port, "tok-participants-123", viewerName = "Zara"))
            assertTrue(viewerA.connectGuest("127.0.0.1", endpoint.port, "tok-participants-123", viewerName = "Aarav"))
            assertTrue(joinedLatch.await(3, TimeUnit.SECONDS))

            val snapshot = host.connectedParticipantsSnapshot()
            assertEquals(3, snapshot.size)
            assertEquals("Angshu", snapshot[0].viewerName)
            assertTrue(snapshot[0].isHost)
            assertEquals("Aarav", snapshot[1].viewerName)
            assertEquals(false, snapshot[1].isHost)
            assertEquals("Zara", snapshot[2].viewerName)
            assertEquals(false, snapshot[2].isHost)

            viewerB.stop(broadcastEnd = false)
            assertTrue(leftLatch.await(3, TimeUnit.SECONDS))
            assertEquals(listOf("Angshu", "Aarav"), host.connectedParticipantsSnapshot().map { it.viewerName })
        } finally {
            viewerA.stop(broadcastEnd = false)
            viewerB.stop(broadcastEnd = false)
            host.stop(broadcastEnd = false)
        }
    }

    @Test
    fun nicknameDisplaysPubliclyWhileCanonicalAccountUsernameRemainsTracked() {
        val joinLatch = CountDownLatch(1)
        val broadcastNames = CopyOnWriteArrayList<String>()
        val host = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onViewerJoined(viewerName: String, peerId: String) {
                    broadcastNames.add(viewerName)
                    joinLatch.countDown()
                }
            },
            stateProvider = { WatchPartySyncController.PlaybackSnapshot(posMs = 0L, isPlaying = false, isFrameReady = true) }
        )
        val guest = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {},
            stateProvider = { WatchPartySyncController.PlaybackSnapshot(posMs = 0L, isPlaying = false, isFrameReady = false) }
        )

        val endpoint = host.startHost(
            bindAddress = "127.0.0.1",
            sessionToken = "tok-nickname-123",
            hostViewerName = "CinemaBoss",
            hostAccountUsername = "angshu.real"
        )
        assertNotNull(endpoint)
        try {
            assertTrue(
                guest.connectGuest(
                    hostAddress = "127.0.0.1",
                    port = endpoint.port,
                    sessionToken = "tok-nickname-123",
                    viewerName = "NightOwl",
                    accountUsername = "riya.real"
                )
            )
            assertTrue(joinLatch.await(3, TimeUnit.SECONDS))

            // Public UI notification & viewerName carry ONLY nicknames.
            assertEquals(listOf("NightOwl"), broadcastNames.toList())
            val snapshot = host.connectedParticipantsSnapshot()
            assertEquals(2, snapshot.size)
            assertEquals("CinemaBoss", snapshot[0].viewerName)
            assertEquals("angshu.real", snapshot[0].accountUsername)
            assertEquals("NightOwl", snapshot[1].viewerName)
            assertEquals("riya.real", snapshot[1].accountUsername)

            // Blank nickname falls back cleanly to canonical accountUsername.
            assertEquals("alex.real", WatchPartySyncController.resolveDisplayName("   ", "alex.real"))
            assertEquals("Spark", WatchPartySyncController.resolveDisplayName("Spark", "alex.real"))
        } finally {
            guest.stop(broadcastEnd = false)
            host.stop(broadcastEnd = false)
        }
    }
}
