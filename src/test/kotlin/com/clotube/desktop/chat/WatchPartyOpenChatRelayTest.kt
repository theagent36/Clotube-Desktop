package com.clotube.desktop.chat

import com.clotube.desktop.media.WatchPartySyncController
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchPartyOpenChatRelayTest {

    private fun idleSnapshot(): WatchPartySyncController.PlaybackSnapshot {
        return WatchPartySyncController.PlaybackSnapshot(posMs = 0L, isPlaying = false)
    }

    @Test
    fun openChatMessagesRoundTripAsFlatJson() {
        val announce = WatchPartySyncController.SyncMessage(
            type = WatchPartySyncController.MessageType.CHAT_ANNOUNCE,
            posMs = 0L,
            origin = WatchPartySyncController.ORIGIN_HOST,
            viewerName = "Bob",
            peerId = "guest-2",
            chatSessionId = "chat_abc123",
            chatRoomTitle = "Late Night \"Scifi\"",
            requirePin = true
        )
        val decAnnounce = WatchPartySyncController.decodeMessage(WatchPartySyncController.encodeMessage(announce))
        assertNotNull(decAnnounce)
        assertEquals(WatchPartySyncController.MessageType.CHAT_ANNOUNCE, decAnnounce.type)
        assertEquals("chat_abc123", decAnnounce.chatSessionId)
        assertEquals("Late Night \"Scifi\"", decAnnounce.chatRoomTitle)
        assertEquals("guest-2", decAnnounce.peerId)
        assertEquals("Bob", decAnnounce.viewerName)
        assertTrue(decAnnounce.requirePin)

        val grant = WatchPartySyncController.SyncMessage(
            type = WatchPartySyncController.MessageType.CHAT_JOIN_GRANT,
            posMs = 0L,
            origin = WatchPartySyncController.ORIGIN_GUEST,
            chatSessionId = "chat_abc123",
            reqId = "jr_999",
            targetPeerId = "guest-4",
            serverPubKey = "srvPub==",
            encIv = "iv==",
            encPayload = "ct==",
            error = ""
        )
        val decGrant = WatchPartySyncController.decodeMessage(WatchPartySyncController.encodeMessage(grant))
        assertNotNull(decGrant)
        assertEquals(WatchPartySyncController.MessageType.CHAT_JOIN_GRANT, decGrant.type)
        assertEquals("jr_999", decGrant.reqId)
        assertEquals("guest-4", decGrant.targetPeerId)
        assertEquals("srvPub==", decGrant.serverPubKey)
        assertEquals("iv==", decGrant.encIv)
        assertEquals("ct==", decGrant.encPayload)
    }

    @Test
    fun sealedInviteCryptoBindsSessionReqAndTargetPeerId() {
        val inviteUrl = "http://100.64.0.10:54321/chat-join#tok_1234567890abcdef&rk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&pin=1"
        val clientKp = WatchPartyChatCrypto.generateX25519KeyPair()
        val clientPub = WatchPartyChatCrypto.encodePublicKey(clientKp.public)

        val sealed = WatchPartyChatCrypto.sealOpenChatInvite(
            inviteUrl = inviteUrl,
            clientPubKeyBase64 = clientPub,
            chatSessionId = "chat_s1",
            reqId = "jr_r1",
            targetPeerId = "guest-4"
        )
        val opened = WatchPartyChatCrypto.openSealedOpenChatInvite(
            clientPrivateKey = clientKp.private,
            serverPubKeyBase64 = sealed.serverPubKey,
            ivBase64 = sealed.ivBase64,
            ciphertextBase64 = sealed.ciphertextBase64,
            chatSessionId = "chat_s1",
            reqId = "jr_r1",
            expectedLocalPeerId = "guest-4"
        )
        assertEquals(inviteUrl, opened)

        // Wrong peerId, wrong reqId, or wrong chatSessionId must all fail GCM auth.
        assertFailsWith<Exception> {
            WatchPartyChatCrypto.openSealedOpenChatInvite(
                clientKp.private, sealed.serverPubKey, sealed.ivBase64, sealed.ciphertextBase64,
                "chat_s1", "jr_r1", "guest-3"
            )
        }
        assertFailsWith<Exception> {
            WatchPartyChatCrypto.openSealedOpenChatInvite(
                clientKp.private, sealed.serverPubKey, sealed.ivBase64, sealed.ciphertextBase64,
                "chat_s1", "jr_other", "guest-4"
            )
        }
        assertFailsWith<Exception> {
            WatchPartyChatCrypto.openSealedOpenChatInvite(
                clientKp.private, sealed.serverPubKey, sealed.ivBase64, sealed.ciphertextBase64,
                "chat_other", "jr_r1", "guest-4"
            )
        }
    }

    @Test
    fun fourPeerWatchPartyOpenChatEnforcesFirstWinsBlindSealedRelayAndAutoCleanup() {
        val token = "wp_token_test_1234567890"
        val secretInviteUrl = "http://127.0.0.1:49999/chat-join#secretChatToken1234567890&rk=${
            WatchPartyChatCrypto.encodeKeyBase64(WatchPartyChatCrypto.generateRoomContentKey())
        }"

        val hostSawAnnounce = CountDownLatch(1)
        val hostSawUpdate = CountDownLatch(1)
        val hostSawUnannounce = CountDownLatch(1)
        val hostAnnouncements = CopyOnWriteArrayList<WatchPartySyncController.OpenChatAnnouncement>()
        val hostUnannouncements = CopyOnWriteArrayList<String>()
        val hostJoinRequests = CopyOnWriteArrayList<String>()
        val hostA = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onOpenChatAnnounced(announcement: WatchPartySyncController.OpenChatAnnouncement) {
                    hostAnnouncements.add(announcement)
                    if (!announcement.requirePin) hostSawAnnounce.countDown()
                    else hostSawUpdate.countDown()
                }

                override fun onOpenChatUnannounced(chatSessionId: String) {
                    hostUnannouncements.add(chatSessionId)
                    hostSawUnannounce.countDown()
                }

                override fun onOpenChatJoinRequest(
                    chatSessionId: String,
                    reqId: String,
                    requesterPeerId: String,
                    requesterName: String,
                    clientPubKey: String
                ) {
                    hostJoinRequests.add(reqId)
                }
            },
            stateProvider = ::idleSnapshot
        )

        val endpoint = hostA.startHost(
            bindAddress = "127.0.0.1",
            sessionToken = token,
            port = 0,
            hostViewerName = "Alice"
        )
        assertNotNull(endpoint)

        var guestB: WatchPartySyncController? = null
        var guestC: WatchPartySyncController? = null
        var guestD: WatchPartySyncController? = null

        try {
            // Peer B = Chat Host
            val bRef = AtomicReference<WatchPartySyncController?>()
            val bReceivedJoinReq = CountDownLatch(1)
            guestB = WatchPartySyncController(
                listener = object : WatchPartySyncController.Listener {
                    override fun onOpenChatJoinRequest(
                        chatSessionId: String,
                        reqId: String,
                        requesterPeerId: String,
                        requesterName: String,
                        clientPubKey: String
                    ) {
                        val sealed = WatchPartyChatCrypto.sealOpenChatInvite(
                            inviteUrl = secretInviteUrl,
                            clientPubKeyBase64 = clientPubKey,
                            chatSessionId = chatSessionId,
                            reqId = reqId,
                            targetPeerId = requesterPeerId
                        )
                        bRef.get()?.sendOpenChatJoinGrant(
                            chatSessionId = chatSessionId,
                            reqId = reqId,
                            targetPeerId = requesterPeerId,
                            serverPubKey = sealed.serverPubKey,
                            encIv = sealed.ivBase64,
                            encPayload = sealed.ciphertextBase64
                        )
                        bReceivedJoinReq.countDown()
                    }
                },
                stateProvider = ::idleSnapshot
            )
            bRef.set(guestB)
            assertTrue(guestB.connectGuest("127.0.0.1", endpoint.port, token, viewerName = "Bob"))

            // Peer C = Existing viewer
            val cSawB = CountDownLatch(1)
            val cRejected = CountDownLatch(1)
            val cSawPinUpdate = CountDownLatch(1)
            val cSawUnannounce = CountDownLatch(1)
            val cSawCsOwnAfterBLeft = CountDownLatch(1)
            val cGrants = CopyOnWriteArrayList<String>()
            val cRejectedExisting = AtomicReference<WatchPartySyncController.OpenChatAnnouncement?>(null)
            guestC = WatchPartySyncController(
                listener = object : WatchPartySyncController.Listener {
                    override fun onOpenChatAnnounced(announcement: WatchPartySyncController.OpenChatAnnouncement) {
                        if (announcement.chatSessionId == "chat_bob") {
                            if (!announcement.requirePin) cSawB.countDown()
                            else cSawPinUpdate.countDown()
                        }
                    }

                    override fun onOpenChatAnnounceRejected(
                        existingAnnouncement: WatchPartySyncController.OpenChatAnnouncement?,
                        reason: String
                    ) {
                        cRejectedExisting.set(existingAnnouncement)
                        cRejected.countDown()
                    }

                    override fun onOpenChatUnannounced(chatSessionId: String) {
                        if (chatSessionId == "chat_bob") cSawUnannounce.countDown()
                    }

                    override fun onOpenChatJoinGrant(
                        chatSessionId: String,
                        reqId: String,
                        serverPubKey: String,
                        encIv: String,
                        encPayload: String,
                        error: String
                    ) {
                        cGrants.add(reqId)
                    }
                },
                stateProvider = ::idleSnapshot
            )
            assertTrue(guestC.connectGuest("127.0.0.1", endpoint.port, token, viewerName = "Charlie"))
            Thread.sleep(150L)

            // 1. B announces open party chat -> A and C receive announcement with NO secrets.
            assertTrue(guestB.announceOpenChat("chat_bob", "Movie Night Chat", requirePin = false))
            assertTrue(hostSawAnnounce.await(3, TimeUnit.SECONDS))
            assertTrue(cSawB.await(3, TimeUnit.SECONDS))
            assertEquals("Bob", hostAnnouncements.first().hostDisplayName)
            assertEquals("Movie Night Chat", hostAnnouncements.first().roomTitle)
            assertFalse(hostAnnouncements.first().requirePin)

            // 2. First-wins: C attempts to announce a second open chat -> rejected naming Bob.
            assertTrue(guestC.announceOpenChat("chat_charlie", "Competing Chat", requirePin = false))
            assertTrue(cRejected.await(3, TimeUnit.SECONDS))
            assertEquals("chat_bob", cRejectedExisting.get()?.chatSessionId)
            assertEquals("Bob", cRejectedExisting.get()?.hostDisplayName)
            assertEquals("chat_bob", hostA.currentOpenChatAnnouncement()?.chatSessionId)

            // 3. Same owner B updates requirePin = true -> accepted in place (no conflict).
            assertTrue(guestB.announceOpenChat("chat_bob", "Movie Night Chat", requirePin = true))
            assertTrue(hostSawUpdate.await(3, TimeUnit.SECONDS))
            assertTrue(cSawPinUpdate.await(3, TimeUnit.SECONDS))
            assertTrue(hostA.currentOpenChatAnnouncement()?.requirePin == true)

            // 4. Unauthorized C tries to unannounce B's chat -> ignored.
            guestC.unannounceOpenChat("chat_bob")
            Thread.sleep(150L)
            assertEquals("chat_bob", hostA.currentOpenChatAnnouncement()?.chatSessionId)

            // 5. D joins late -> receives active CHAT_ANNOUNCE immediately after JOIN_STATE.
            val dSawB = CountDownLatch(1)
            val dGotGrant = CountDownLatch(1)
            val dSawUnannounce = CountDownLatch(1)
            val dClientKp = WatchPartyChatCrypto.generateX25519KeyPair()
            val dDecryptedInvite = AtomicReference<String?>(null)
            val dRef = AtomicReference<WatchPartySyncController?>()
            guestD = WatchPartySyncController(
                listener = object : WatchPartySyncController.Listener {
                    override fun onOpenChatAnnounced(announcement: WatchPartySyncController.OpenChatAnnouncement) {
                        if (announcement.chatSessionId == "chat_bob") dSawB.countDown()
                    }

                    override fun onOpenChatJoinGrant(
                        chatSessionId: String,
                        reqId: String,
                        serverPubKey: String,
                        encIv: String,
                        encPayload: String,
                        error: String
                    ) {
                        val localId = dRef.get()?.currentLocalPeerId().orEmpty()
                        val invite = WatchPartyChatCrypto.openSealedOpenChatInvite(
                            clientPrivateKey = dClientKp.private,
                            serverPubKeyBase64 = serverPubKey,
                            ivBase64 = encIv,
                            ciphertextBase64 = encPayload,
                            chatSessionId = chatSessionId,
                            reqId = reqId,
                            expectedLocalPeerId = localId
                        )
                        dDecryptedInvite.set(invite)
                        dGotGrant.countDown()
                    }

                    override fun onOpenChatUnannounced(chatSessionId: String) {
                        if (chatSessionId == "chat_bob") dSawUnannounce.countDown()
                    }
                },
                stateProvider = ::idleSnapshot
            )
            dRef.set(guestD)
            assertTrue(guestD.connectGuest("127.0.0.1", endpoint.port, token, viewerName = "Dana"))
            assertTrue(dSawB.await(3, TimeUnit.SECONDS))

            // 6. D clicks Join -> Option B X25519 sealed relay delivers invite ONLY to D.
            assertTrue(
                guestD.requestOpenChatJoin(
                    chatSessionId = "chat_bob",
                    reqId = "jr_dana_1",
                    clientPubKey = WatchPartyChatCrypto.encodePublicKey(dClientKp.public)
                )
            )
            assertTrue(bReceivedJoinReq.await(3, TimeUnit.SECONDS))
            assertTrue(dGotGrant.await(3, TimeUnit.SECONDS))
            assertEquals(secretInviteUrl, dDecryptedInvite.get())
            assertTrue(cGrants.isEmpty(), "Grant must be unicast strictly to D, never leaked to C")
            assertTrue(hostJoinRequests.isEmpty(), "Host A must not process B's join request locally")

            // 7. Unauthorized C tries to spoof a CHAT_JOIN_GRANT to D -> ignored by Host A.
            guestC.sendOpenChatJoinGrant(
                chatSessionId = "chat_bob",
                reqId = "jr_spoof",
                targetPeerId = guestD.currentLocalPeerId(),
                serverPubKey = "bad",
                encIv = "bad",
                encPayload = "bad"
            )
            Thread.sleep(100L)
            assertEquals(secretInviteUrl, dDecryptedInvite.get())

            // 8. B disconnects -> Host A auto-clears open chat and broadcasts CHAT_UNANNOUNCE.
            guestB.stop(broadcastEnd = false)
            guestB = null
            assertTrue(hostSawUnannounce.await(3, TimeUnit.SECONDS))
            assertTrue(cSawUnannounce.await(3, TimeUnit.SECONDS))
            assertTrue(dSawUnannounce.await(3, TimeUnit.SECONDS))
            assertNull(hostA.currentOpenChatAnnouncement())

            // 9. Slot is now free -> C can announce a new open chat (and A sees it).
            val hostSawC = CountDownLatch(1)
            val dSawC = CountDownLatch(1)
            assertTrue(guestC.announceOpenChat("chat_charlie_2", "Afterparty Chat", requirePin = false))
            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline) {
                if (hostA.currentOpenChatAnnouncement()?.chatSessionId == "chat_charlie_2") {
                    hostSawC.countDown()
                    dSawC.countDown()
                    cSawCsOwnAfterBLeft.countDown()
                    break
                }
                Thread.sleep(30L)
            }
            assertTrue(hostSawC.await(1, TimeUnit.SECONDS))
            assertTrue(dSawC.await(1, TimeUnit.SECONDS))
            assertTrue(cSawCsOwnAfterBLeft.await(1, TimeUnit.SECONDS))
        } finally {
            try { guestB?.stop(broadcastEnd = false) } catch (_: Exception) {}
            try { guestC?.stop(broadcastEnd = false) } catch (_: Exception) {}
            try { guestD?.stop(broadcastEnd = false) } catch (_: Exception) {}
            try { hostA.stop(broadcastEnd = false) } catch (_: Exception) {}
        }
    }

    @Test
    fun hostCanOwnOpenChatAndGuestDecryptsDirectGrant() {
        val token = "wp_token_host_chat_1234"
        val hostInvite = "http://127.0.0.1:48888/chat-join#hostTok1234567890abcdef&rk=${
            WatchPartyChatCrypto.encodeKeyBase64(WatchPartyChatCrypto.generateRoomContentKey())
        }"

        val hostRef = AtomicReference<WatchPartySyncController?>()
        val hostA = WatchPartySyncController(
            listener = object : WatchPartySyncController.Listener {
                override fun onOpenChatJoinRequest(
                    chatSessionId: String,
                    reqId: String,
                    requesterPeerId: String,
                    requesterName: String,
                    clientPubKey: String
                ) {
                    val sealed = WatchPartyChatCrypto.sealOpenChatInvite(
                        inviteUrl = hostInvite,
                        clientPubKeyBase64 = clientPubKey,
                        chatSessionId = chatSessionId,
                        reqId = reqId,
                        targetPeerId = requesterPeerId
                    )
                    hostRef.get()?.sendOpenChatJoinGrant(
                        chatSessionId = chatSessionId,
                        reqId = reqId,
                        targetPeerId = requesterPeerId,
                        serverPubKey = sealed.serverPubKey,
                        encIv = sealed.ivBase64,
                        encPayload = sealed.ciphertextBase64
                    )
                }
            },
            stateProvider = ::idleSnapshot
        )
        hostRef.set(hostA)
        val endpoint = hostA.startHost("127.0.0.1", token, port = 0, hostViewerName = "Alice")
        assertNotNull(endpoint)
        assertTrue(hostA.announceOpenChat("chat_alice", "Host Room", requirePin = false))

        var guestD: WatchPartySyncController? = null
        try {
            val dSawAnnounce = CountDownLatch(1)
            val dGotGrant = CountDownLatch(1)
            val kp = WatchPartyChatCrypto.generateX25519KeyPair()
            val decrypted = AtomicReference<String?>(null)
            val dRef = AtomicReference<WatchPartySyncController?>()
            guestD = WatchPartySyncController(
                listener = object : WatchPartySyncController.Listener {
                    override fun onOpenChatAnnounced(announcement: WatchPartySyncController.OpenChatAnnouncement) {
                        if (announcement.chatSessionId == "chat_alice" && announcement.hostDisplayName == "Alice") {
                            dSawAnnounce.countDown()
                        }
                    }

                    override fun onOpenChatJoinGrant(
                        chatSessionId: String,
                        reqId: String,
                        serverPubKey: String,
                        encIv: String,
                        encPayload: String,
                        error: String
                    ) {
                        val invite = WatchPartyChatCrypto.openSealedOpenChatInvite(
                            clientPrivateKey = kp.private,
                            serverPubKeyBase64 = serverPubKey,
                            ivBase64 = encIv,
                            ciphertextBase64 = encPayload,
                            chatSessionId = chatSessionId,
                            reqId = reqId,
                            expectedLocalPeerId = dRef.get()?.currentLocalPeerId().orEmpty()
                        )
                        decrypted.set(invite)
                        dGotGrant.countDown()
                    }
                },
                stateProvider = ::idleSnapshot
            )
            dRef.set(guestD)
            assertTrue(guestD.connectGuest("127.0.0.1", endpoint.port, token, viewerName = "Dana"))
            assertTrue(dSawAnnounce.await(3, TimeUnit.SECONDS))
            assertTrue(
                guestD.requestOpenChatJoin(
                    "chat_alice",
                    "jr_host_1",
                    WatchPartyChatCrypto.encodePublicKey(kp.public)
                )
            )
            assertTrue(dGotGrant.await(3, TimeUnit.SECONDS))
            assertEquals(hostInvite, decrypted.get())
        } finally {
            try { guestD?.stop(broadcastEnd = false) } catch (_: Exception) {}
            try { hostA.stop(broadcastEnd = false) } catch (_: Exception) {}
        }
    }
}
