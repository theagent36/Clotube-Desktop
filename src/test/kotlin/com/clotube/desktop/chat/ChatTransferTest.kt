package com.clotube.desktop.chat

import com.google.gson.Gson
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatTransferTest {
    private val gson = Gson()
    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("clotube_chat_transfer_test").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private class TestWsClient(
        val port: Int,
        val token: String,
        val gson: Gson = Gson()
    ) : AutoCloseable {
        val socket = Socket("127.0.0.1", port).apply { soTimeout = 5_000 }
        val inp = BufferedInputStream(socket.getInputStream())
        val out = BufferedOutputStream(socket.getOutputStream())
        lateinit var sessionKey: ByteArray
        lateinit var hello: ChatEnvelope
        lateinit var authResult: ChatEnvelope

        fun upgradeAndReadHello(): ChatEnvelope {
            val wsKey = Base64.getEncoder().encodeToString(ByteArray(16) { (it + 7).toByte() })
            out.write(
                (
                    "GET ${ChatProtocolConstants.WS_PATH} HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:$port\r\n" +
                        "Upgrade: websocket\r\n" +
                        "Connection: Upgrade\r\n" +
                        "Sec-WebSocket-Key: $wsKey\r\n" +
                        "Sec-WebSocket-Version: 13\r\n\r\n"
                    ).toByteArray(StandardCharsets.US_ASCII)
            )
            out.flush()
            val hdr = StringBuilder()
            while (!hdr.endsWith("\r\n\r\n")) {
                val c = inp.read()
                if (c < 0) throw IllegalStateException("Unexpected EOF during WS upgrade: $hdr")
                hdr.append(c.toChar())
            }
            assertTrue(hdr.startsWith("HTTP/1.1 101"), "Expected 101 upgrade, got: $hdr")
            hello = gson.fromJson(ChatServerEngine.readWsTextFrame(inp), ChatEnvelope::class.java)
            return hello
        }

        fun authenticate(
            accountUsername: String,
            displayName: String,
            pin: String? = null,
            reconnectKey: String? = null,
            reconnectTicket: String? = null,
            supportsChatTransfer: Boolean = true
        ): ChatEnvelope {
            upgradeAndReadHello()
            val clientKp = WatchPartyChatCrypto.generateX25519KeyPair()
            val serverPub = WatchPartyChatCrypto.decodeX25519PublicKey(hello.serverX25519Pub!!)
            val shared = WatchPartyChatCrypto.computeSharedSecret(clientKp.private, serverPub)
            sessionKey = WatchPartyChatCrypto.deriveSessionKey(shared, token)
            val innerAuth = ChatEnvelope(
                token = token,
                pin = pin,
                accountUsername = accountUsername,
                displayName = displayName,
                reconnectKey = reconnectKey,
                reconnectTicket = reconnectTicket,
                supportsChatTransfer = supportsChatTransfer
            )
            val authBlob = WatchPartyChatCrypto.encryptText(sessionKey, gson.toJson(innerAuth), aad = "clotube-chat-auth-v1")
            ChatServerEngine.writeWsTextFrame(
                out,
                gson.toJson(
                    ChatEnvelope(
                        type = ChatProtocolConstants.TYPE_AUTH,
                        clientX25519Pub = WatchPartyChatCrypto.encodePublicKey(clientKp.public),
                        iv = authBlob.ivBase64,
                        ciphertext = authBlob.ciphertextBase64
                    )
                ),
                masked = true
            )
            authResult = readEncrypted()
            return authResult
        }

        fun sendEncrypted(env: ChatEnvelope) {
            val blob = WatchPartyChatCrypto.encryptText(sessionKey, gson.toJson(env))
            ChatServerEngine.writeWsTextFrame(
                out,
                gson.toJson(ChatEnvelope(type = env.type, iv = blob.ivBase64, ciphertext = blob.ciphertextBase64)),
                masked = true
            )
        }

        fun readEncrypted(): ChatEnvelope {
            val outer = gson.fromJson(ChatServerEngine.readWsTextFrame(inp), ChatEnvelope::class.java)
            return gson.fromJson(
                WatchPartyChatCrypto.decryptText(sessionKey, outer.iv!!, outer.ciphertext!!),
                ChatEnvelope::class.java
            )
        }

        fun awaitType(expectedType: String, maxFrames: Int = 16): ChatEnvelope {
            repeat(maxFrames) {
                val env = readEncrypted()
                if (env.type == expectedType) return env
            }
            throw AssertionError("Did not receive expected frame type: $expectedType")
        }

        override fun close() {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun newEngine(
        label: String,
        token: String = WatchPartyChatCrypto.generateRandomToken(24),
        hostAccount: String = "host@example.com",
        hostDisplay: String = "Host",
        pin: String = "",
        requireApproval: Boolean = false,
        bootstrapSecret: String = WatchPartyChatCrypto.generateRandomToken(24),
        stagingMode: Boolean = false,
        transferToken: String = "",
        transferEpoch: Long = 0L,
        transferOfferId: String = "",
        mediaQuotaMb: Int = 50
    ): ChatServerEngine {
        val root = File(tempDir, label)
        return ChatServerEngine(
            config = ChatServerStartConfig(
                bindAddress = "127.0.0.1",
                port = 0,
                sessionToken = token,
                roomTitle = "Transfer Test Room",
                hostAccountUsername = hostAccount,
                hostDisplayName = hostDisplay,
                pin = pin,
                requireApproval = requireApproval,
                heapCapMb = 256,
                mediaQuotaMb = mediaQuotaMb,
                keepHistoryOnExit = false,
                keepMediaOnExit = false,
                tempRootDir = File(root, "temp/watchparty-chat").absolutePath,
                historyRootDir = File(root, "chat-history").absolutePath,
                hostBootstrapSecret = bootstrapSecret,
                stagingMode = stagingMode,
                transferToken = transferToken,
                transferEpoch = transferEpoch,
                transferOfferId = transferOfferId
            ),
            mode = "in-process-fallback",
            onEvent = {}
        )
    }

    private fun makeOpaqueE2eeRecord(
        roomKey: ByteArray,
        msgId: String,
        senderPeerId: String,
        senderAccount: String,
        text: String,
        displayName: String = "Display",
        seq: Long,
        attachments: List<ChatAttachment> = emptyList(),
        sentAtMs: Long = 1_000L + seq * 10L
    ): ChatMessageRecord {
        val aad = WatchPartyChatCrypto.buildE2eeAad(msgId = msgId, senderPeerId = senderPeerId)
        val payload = gson.toJson(ChatE2eeContentPayload(displayName = displayName, text = text, attachments = attachments))
        val blob = WatchPartyChatCrypto.encryptText(roomKey, payload, aad = aad)
        return ChatMessageRecord(
            recordType = ChatProtocolConstants.RECORD_MESSAGE,
            msgSeq = seq,
            msgId = msgId,
            senderPeerId = senderPeerId,
            senderAccountUsername = senderAccount,
            senderDisplayName = "",
            sentAtMs = sentAtMs,
            text = "",
            attachment = attachments.firstOrNull(),
            attachments = attachments,
            e2eeVersion = 2,
            e2eeIv = blob.ivBase64,
            e2eePayload = blob.ciphertextBase64,
            e2eeAad = aad
        )
    }

    private fun rawHttpStatus(port: Int, path: String): Int {
        val conn = (URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 2_000
            readTimeout = 2_000
        }
        return try {
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    @Test
    fun bulkAndDeltaCopyAcrossSpilledAndRamResumesStrictlyAtFinalLastSeqPlusOne() {
        val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
        val tokenB = WatchPartyChatCrypto.generateRandomToken(24)
        val tokenC = WatchPartyChatCrypto.generateRandomToken(24)
        val transferTokenC = WatchPartyChatCrypto.generateRandomToken(32)
        val epoch = 101L
        val offerId = "offer_bulk_delta_1"

        val sourceB = newEngine(label = "src_bulk", token = tokenB, hostAccount = "bob@example.com", hostDisplay = "Bob")
        val targetC = newEngine(
            label = "dst_bulk",
            token = tokenC,
            hostAccount = "charlie@example.com",
            hostDisplay = "Charlie",
            stagingMode = true,
            transferToken = transferTokenC,
            transferEpoch = epoch,
            transferOfferId = offerId
        )

        try {
            val portB = sourceB.start()
            val portC = targetC.start()

            // Staging C rejects regular client joins until promoted.
            assertEquals(503, rawHttpStatus(portC, ChatProtocolConstants.WS_PATH))

            // Populate spilled segments + hot RAM messages on B.
            for (i in 1..40) {
                sourceB.spillStore.appendRecord({ seq ->
                    makeOpaqueE2eeRecord(roomKey, "bulk_m_$i", "p_1", "alice@example.com", "Bulk msg $i", "Alice", seq)
                })
            }
            sourceB.spillStore.forceSpillBatch(25)
            // Keep 15 messages in hot RAM before snapshot cut.
            assertEquals(40L, sourceB.spillStore.currentLastSeq())

            val (offer, sourceTransferToken) = sourceB.prepareTransferOffer(
                targetPeerId = "p_charlie",
                transferEpoch = epoch,
                offerId = offerId
            )
            assertEquals(40L, offer.messageCount)

            // Bulk copy runs on C while B accepts live delta messages (seq 41..48).
            val importRes = targetC.importTransferBundleFromSource(
                sourceBaseUrl = "http://127.0.0.1:$portB",
                transferToken = sourceTransferToken,
                transferEpoch = epoch,
                offerId = offerId
            )
            assertEquals(40L, importRes.cutSeq)

            for (i in 41..48) {
                sourceB.spillStore.appendRecord({ seq ->
                    makeOpaqueE2eeRecord(roomKey, "delta_m_$i", "p_1", "alice@example.com", "Delta msg $i", "Alice", seq)
                })
            }
            assertEquals(48L, sourceB.spillStore.currentLastSeq())

            val ack = sourceB.executeTransferCutover(
                offerId = offerId,
                targetEndpointUrl = "http://127.0.0.1:$portC",
                targetTransferToken = transferTokenC,
                newHostDisplayName = "Charlie",
                scheduleShutdownGraceMs = null
            )
            assertTrue(ack.ok)
            assertEquals(48L, ack.finalLastSeq)
            assertEquals(48L, targetC.spillStore.currentLastSeq())

            targetC.promoteFromStaging()
            assertFalse(targetC.isStaging())

            val allMsgs = targetC.spillStore.queryHistoryPage(beforeSeq = null, limit = 100).messages
            assertEquals(48, allMsgs.size)
            assertEquals((1L..48L).toList(), allMsgs.map { it.msgSeq })
            assertEquals((1..40).map { "bulk_m_$it" } + (41..48).map { "delta_m_$it" }, allMsgs.map { it.msgId })

            // Subsequent message on C continues strictly at finalLastSeq + 1 = 49.
            val next = targetC.spillStore.appendRecord({ seq ->
                makeOpaqueE2eeRecord(roomKey, "post_m_49", "p_2", "charlie@example.com", "After transfer", "Charlie", seq)
            })
            assertEquals(49L, next.msgSeq)
        } finally {
            WatchPartyChatCrypto.zeroize(roomKey)
            sourceB.shutdown("cleanup")
            targetC.shutdown("cleanup")
        }
    }

    @Test
    fun concurrentSendDuringWriteFreezeReturnsTransferInProgressWithoutCorruptingSeq() {
        val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
        val tokenB = WatchPartyChatCrypto.generateRandomToken(24)
        val sourceB = newEngine(label = "src_freeze", token = tokenB, hostAccount = "bob@example.com", requireApproval = false)

        try {
            val portB = sourceB.start()
            TestWsClient(portB, tokenB).use { alice ->
                val ok = alice.authenticate("alice@example.com", "Alice", supportsChatTransfer = true)
                assertEquals(ChatProtocolConstants.TYPE_AUTH_OK, ok.type)

                // Send message 1 normally.
                val m1Aad = WatchPartyChatCrypto.buildE2eeAad("freeze_m_1", ok.peerId!!)
                val m1Blob = WatchPartyChatCrypto.encryptText(roomKey, """{"displayName":"Alice","text":"Before freeze"}""", m1Aad)
                alice.sendEncrypted(
                    ChatEnvelope(
                        type = ChatProtocolConstants.TYPE_MSG_SEND,
                        reqId = "r1",
                        targetMsgId = "freeze_m_1",
                        e2eeVersion = 2,
                        e2eeIv = m1Blob.ivBase64,
                        e2eePayload = m1Blob.ciphertextBase64,
                        e2eeAad = m1Aad
                    )
                )
                val b1 = alice.awaitType(ChatProtocolConstants.TYPE_MSG_BROADCAST)
                assertEquals(1L, b1.message?.msgSeq)

                val offerId = "offer_freeze_1"
                val (offer, _) = sourceB.prepareTransferOffer(targetPeerId = ok.peerId!!, transferEpoch = 7L, offerId = offerId)
                assertEquals(offerId, offer.offerId)
                val manifestSha = ChatHistorySpillStore.computeManifestSha256(
                    TransferBundleManifest(roomArchiveId = sourceB.spillStore.roomArchiveId, cutSeq = 1L)
                )
                // Enter write-freeze directly under chatStateLock.
                sourceB.spillStore.freezeForTransferAndExportDelta(offerId, manifestSha)
                assertTrue(sourceB.spillStore.isTransferFrozen())

                // Attempt concurrent send during freeze -> must receive TRANSFER_IN_PROGRESS without bumping msgSeq!
                val m2Aad = WatchPartyChatCrypto.buildE2eeAad("freeze_m_2", ok.peerId!!)
                val m2Blob = WatchPartyChatCrypto.encryptText(roomKey, """{"displayName":"Alice","text":"During freeze"}""", m2Aad)
                alice.sendEncrypted(
                    ChatEnvelope(
                        type = ChatProtocolConstants.TYPE_MSG_SEND,
                        reqId = "r_frozen",
                        targetMsgId = "freeze_m_2",
                        e2eeVersion = 2,
                        e2eeIv = m2Blob.ivBase64,
                        e2eePayload = m2Blob.ciphertextBase64,
                        e2eeAad = m2Aad
                    )
                )
                val err = alice.awaitType(ChatProtocolConstants.TYPE_ERROR)
                assertEquals(ChatProtocolConstants.CODE_TRANSFER_IN_PROGRESS, err.code)
                assertEquals("r_frozen", err.reqId)
                assertEquals(1L, sourceB.spillStore.currentLastSeq())

                // Cancel unfreezes immediately -> retry gets seq 2 cleanly!
                sourceB.cancelTransfer(offerId, "test_unfreeze")
                assertFalse(sourceB.spillStore.isTransferFrozen())
                val cancelled = alice.awaitType(ChatProtocolConstants.TYPE_TRANSFER_CANCELLED)
                assertEquals(offerId, cancelled.transferCancelled?.offerId)

                alice.sendEncrypted(
                    ChatEnvelope(
                        type = ChatProtocolConstants.TYPE_MSG_SEND,
                        reqId = "r_retry",
                        targetMsgId = "freeze_m_2",
                        e2eeVersion = 2,
                        e2eeIv = m2Blob.ivBase64,
                        e2eePayload = m2Blob.ciphertextBase64,
                        e2eeAad = m2Aad
                    )
                )
                val b2 = alice.awaitType(ChatProtocolConstants.TYPE_MSG_BROADCAST)
                assertEquals(2L, b2.message?.msgSeq)
                assertEquals("freeze_m_2", b2.message?.msgId)
            }
        } finally {
            WatchPartyChatCrypto.zeroize(roomKey)
            sourceB.shutdown("cleanup")
        }
    }

    @Test
    fun editAndHardDeleteMultiBlobMessageDuringBulkCopyPurgesAllZeroTraceOnTarget() {
        val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
        val transferTokenC = WatchPartyChatCrypto.generateRandomToken(32)
        val epoch = 202L
        val offerId = "offer_tombstones_1"

        val sourceB = newEngine(label = "src_tomb")
        val targetC = newEngine(
            label = "dst_tomb",
            stagingMode = true,
            transferToken = transferTokenC,
            transferEpoch = epoch,
            transferOfferId = offerId
        )

        try {
            val portB = sourceB.start()
            val portC = targetC.start()

            // Store 2 opaque encrypted blobs + 2 thumbnails for a multi-image message.
            val blob1 = sourceB.mediaStore.storeEncryptedBlob(ByteArrayInputStream(ByteArray(4096) { 0x11 }))
            sourceB.mediaStore.storeEncryptedBlob(
                ByteArrayInputStream(ByteArray(512) { 0x22 }),
                existingMediaId = blob1.mediaId,
                isThumbnail = true
            )
            val blob2 = sourceB.mediaStore.storeEncryptedBlob(ByteArrayInputStream(ByteArray(4096) { 0x33 }))
            sourceB.mediaStore.storeEncryptedBlob(
                ByteArrayInputStream(ByteArray(512) { 0x44 }),
                existingMediaId = blob2.mediaId,
                isThumbnail = true
            )
            val keepBlob = sourceB.mediaStore.storeEncryptedBlob(ByteArrayInputStream(ByteArray(2048) { 0x55 }))

            // Seed base messages: one to edit twice during bulk copy, one multi-blob to edit & hard-delete during bulk copy, one to keep.
            sourceB.spillStore.appendRecord({ seq ->
                makeOpaqueE2eeRecord(roomKey, "msg_edit_live", "p_1", "alice@example.com", "Original v0", "Alice", seq)
            })
            val targetDelRec = sourceB.spillStore.appendRecord({ seq ->
                makeOpaqueE2eeRecord(
                    roomKey,
                    "msg_del_multi",
                    "p_1",
                    "alice@example.com",
                    "Secret multi media caption",
                    "Alice",
                    seq,
                    attachments = listOf(blob1, blob2)
                )
            })
            // Pre-existing edit tombstone BEFORE bulk snapshot so it gets copied inside bulk segments too!
            val preEdit = sourceB.spillStore.commitEditAtomic(
                targetMsgId = targetDelRec.msgId,
                requestingPeerId = "p_1",
                requestingAccountUsername = "alice@example.com",
                requestedEditRevision = 1,
                e2eeVersion = 2,
                e2eeIv = "PRE_DEL_EDIT_IV",
                e2eePayload = "PRE_DEL_EDIT_CT_ZZZ",
                e2eeAad = "pre_del_aad"
            )
            assertTrue(preEdit is ChatHistorySpillStore.EditCommitResult.Committed)

            sourceB.spillStore.appendRecord({ seq ->
                makeOpaqueE2eeRecord(
                    roomKey,
                    "msg_keeper",
                    "p_2",
                    "bob@example.com",
                    "Keeper",
                    "Bob",
                    seq,
                    attachments = listOf(keepBlob)
                )
            })
            sourceB.spillStore.forceSpillBatch(2)

            val (_, sourceTransferToken) = sourceB.prepareTransferOffer("p_2", epoch, offerId)
            targetC.importTransferBundleFromSource("http://127.0.0.1:$portB", sourceTransferToken, epoch, offerId)

            // Confirm bulk copy temporarily placed blob1 & blob2 on C BEFORE delta arrives.
            assertNotNull(targetC.mediaStore.getEntry(blob1.mediaId))
            assertNotNull(targetC.mediaStore.getEntry(blob2.mediaId))

            // DURING bulk copy window:
            // 1. Edit msg_edit_live to revision 1 then revision 2.
            val e1 = sourceB.spillStore.commitEditAtomic(
                targetMsgId = "msg_edit_live",
                requestingPeerId = "p_1",
                requestingAccountUsername = "alice@example.com",
                requestedEditRevision = 1,
                e2eeVersion = 2,
                e2eeIv = "EDIT_REV1_IV",
                e2eePayload = "EDIT_REV1_PAYLOAD",
                e2eeAad = "aad_r1"
            )
            val e2 = sourceB.spillStore.commitEditAtomic(
                targetMsgId = "msg_edit_live",
                requestingPeerId = "p_1",
                requestingAccountUsername = "alice@example.com",
                requestedEditRevision = 2,
                e2eeVersion = 2,
                e2eeIv = "EDIT_REV2_IV",
                e2eePayload = "EDIT_REV2_PAYLOAD",
                e2eeAad = "aad_r2"
            )
            assertTrue(e1 is ChatHistorySpillStore.EditCommitResult.Committed)
            assertTrue(e2 is ChatHistorySpillStore.EditCommitResult.Committed)

            // 2. Edit msg_del_multi to rev 2 AND then hard-delete it (purging media on B too).
            val delPre2 = sourceB.spillStore.commitEditAtomic(
                targetMsgId = "msg_del_multi",
                requestingPeerId = "p_1",
                requestingAccountUsername = "alice@example.com",
                requestedEditRevision = 2,
                e2eeVersion = 2,
                e2eeIv = "DEL_REV2_IV",
                e2eePayload = "DEL_REV2_CT_YYY",
                e2eeAad = "del_r2"
            )
            assertTrue(delPre2 is ChatHistorySpillStore.EditCommitResult.Committed)
            val hardDel = sourceB.spillStore.hardDeleteMessage("msg_del_multi")
            assertNotNull(hardDel)
            assertEquals(setOf(blob1.mediaId, blob2.mediaId), hardDel.mediaIds.toSet())
            sourceB.mediaStore.purgeMediaIds(hardDel.mediaIds)

            val expectedFinalSeq = sourceB.spillStore.currentLastSeq()

            // Push delta & reconcile on C!
            val ack = sourceB.executeTransferCutover(
                offerId = offerId,
                targetEndpointUrl = "http://127.0.0.1:$portC",
                targetTransferToken = transferTokenC,
                newHostDisplayName = "Target",
                scheduleShutdownGraceMs = null
            )
            assertTrue(ack.ok)
            assertEquals(expectedFinalSeq, ack.finalLastSeq)
            assertEquals(expectedFinalSeq, targetC.spillStore.currentLastSeq())

            // Verify C reflects editRevision = 2 on msg_edit_live.
            val msgsC = targetC.spillStore.queryHistoryPage(beforeSeq = null, limit = 50).messages
            val editedMsg = msgsC.first { it.msgId == "msg_edit_live" }
            assertEquals(2, editedMsg.editRevision)
            assertEquals("EDIT_REV2_PAYLOAD", editedMsg.e2eePayload)

            // Verify ZERO occurrences of msg_del_multi, its edit tombstones, or its media/thumb blobs on C!
            assertTrue(msgsC.none { it.msgId == "msg_del_multi" })
            assertNull(targetC.mediaStore.getEntry(blob1.mediaId))
            assertNull(targetC.mediaStore.getEntry(blob2.mediaId))
            assertNotNull(targetC.mediaStore.getEntry(keepBlob.mediaId))

            val targetSessionDir = targetC.spillStore.sessionRootDir
            targetSessionDir.walkTopDown().filter { it.isFile }.forEach { f ->
                if (f.name.endsWith(".jsonl") || f.name.endsWith(".json")) {
                    val txt = f.readText(StandardCharsets.UTF_8)
                    assertFalse(txt.contains("msg_del_multi"), "Deleted msgId leaked in ${f.name}")
                    assertFalse(txt.contains("PRE_DEL_EDIT_CT_ZZZ"), "Pre-snapshot edit tombstone leaked in ${f.name}")
                    assertFalse(txt.contains("DEL_REV2_CT_YYY"), "In-flight edit tombstone leaked in ${f.name}")
                    assertFalse(txt.contains(blob1.mediaId), "Purged mediaId 1 leaked in ${f.name}")
                    assertFalse(txt.contains(blob2.mediaId), "Purged mediaId 2 leaked in ${f.name}")
                } else {
                    assertFalse(f.name.startsWith(blob1.mediaId), "Leftover blob 1 file: ${f.name}")
                    assertFalse(f.name.startsWith(blob2.mediaId), "Leftover blob 2 file: ${f.name}")
                }
            }
        } finally {
            WatchPartyChatCrypto.zeroize(roomKey)
            sourceB.shutdown("cleanup")
            targetC.shutdown("cleanup")
        }
    }

    @Test
    fun quotaMismatchDropsOldestLruMediaAndReportsExactDelta() {
        val transferTokenC = WatchPartyChatCrypto.generateRandomToken(32)
        val epoch = 303L
        val offerId = "offer_quota_1"
        val sourceB = newEngine(label = "src_quota", mediaQuotaMb = 100)
        val targetC = newEngine(
            label = "dst_quota",
            stagingMode = true,
            transferToken = transferTokenC,
            transferEpoch = epoch,
            transferOfferId = offerId,
            mediaQuotaMb = 50
        )

        try {
            val portB = sourceB.start()
            val portC = targetC.start()

            // Create 3 encrypted blobs of 10 KB each (total 30 KB) with explicit LRU timestamps.
            val mOld = sourceB.mediaStore.storeEncryptedBlob(ByteArrayInputStream(ByteArray(10_240) { 1 }))
            val mMid = sourceB.mediaStore.storeEncryptedBlob(ByteArrayInputStream(ByteArray(10_240) { 2 }))
            val mNew = sourceB.mediaStore.storeEncryptedBlob(ByteArrayInputStream(ByteArray(10_240) { 3 }))
            sourceB.mediaStore.setLastAccessForTests(mOld.mediaId, 1_000L)
            sourceB.mediaStore.setLastAccessForTests(mMid.mediaId, 2_000L)
            sourceB.mediaStore.setLastAccessForTests(mNew.mediaId, 3_000L)

            // Cap C strictly at 21 KB so ONLY oldest (mOld, 10 KB) is dropped!
            targetC.mediaStore.quotaBytesOverride = 21_000L

            val (_, srcTok) = sourceB.prepareTransferOffer("p_2", epoch, offerId)
            val res = targetC.importTransferBundleFromSource("http://127.0.0.1:$portB", srcTok, epoch, offerId)

            assertEquals(1, res.droppedMediaCount)
            assertEquals(10_240L, res.droppedMediaBytes)
            assertEquals(2, res.importedMediaCount)
            assertEquals(20_480L, res.importedMediaBytes)

            assertNull(targetC.mediaStore.getEntry(mOld.mediaId))
            assertNotNull(targetC.mediaStore.getEntry(mMid.mediaId))
            assertNotNull(targetC.mediaStore.getEntry(mNew.mediaId))

            val ack = sourceB.executeTransferCutover(
                offerId = offerId,
                targetEndpointUrl = "http://127.0.0.1:$portC",
                targetTransferToken = transferTokenC,
                scheduleShutdownGraceMs = null
            )
            assertEquals(1, ack.droppedMediaCount)
            assertEquals(10_240L, ack.droppedMediaBytes)
        } finally {
            sourceB.shutdown("cleanup")
            targetC.shutdown("cleanup")
        }
    }

    @Test
    fun probeFailureRollbackUnfreezesSourceAndCleansStagingDirectory() {
        val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
        val transferTokenC = WatchPartyChatCrypto.generateRandomToken(32)
        val epoch = 404L
        val offerId = "offer_rollback_1"

        val sourceB = newEngine(label = "src_rollback")
        val targetC = newEngine(
            label = "dst_rollback",
            stagingMode = true,
            transferToken = transferTokenC,
            transferEpoch = epoch,
            transferOfferId = offerId
        )

        try {
            sourceB.start()
            val portC = targetC.start()
            val stagingDir = targetC.spillStore.sessionRootDir
            assertTrue(stagingDir.exists())

            sourceB.spillStore.appendRecord({ seq ->
                makeOpaqueE2eeRecord(roomKey, "rb_1", "p_1", "alice@example.com", "Keep me", "Alice", seq)
            })
            sourceB.prepareTransferOffer("p_2", epoch, offerId)

            // Wrong probe token causes health probe failure -> cutover must cancel & leave B unfrozen!
            assertFailsWith<IllegalStateException> {
                sourceB.executeTransferCutover(
                    offerId = offerId,
                    targetEndpointUrl = "http://127.0.0.1:$portC",
                    targetTransferToken = "WRONG_TRANSFER_TOKEN",
                    scheduleShutdownGraceMs = null
                )
            }
            assertFalse(sourceB.spillStore.isTransferFrozen())

            // B keeps accepting messages seamlessly with zero loss.
            val m2 = sourceB.spillStore.appendRecord({ seq ->
                makeOpaqueE2eeRecord(roomKey, "rb_2", "p_1", "alice@example.com", "Still alive", "Alice", seq)
            })
            assertEquals(2L, m2.msgSeq)

            // Discarding C deletes its staging directory cleanly.
            targetC.discardStaging()
            assertFalse(stagingDir.exists())
        } finally {
            WatchPartyChatCrypto.zeroize(roomKey)
            sourceB.shutdown("cleanup")
            targetC.shutdown("cleanup")
        }
    }

    @Test
    fun reconnectTicketBypassesPinAndKnockRejectsReplayExpiredTamperedAndPreservesSenderOwnership() {
        val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
        val tokenB = WatchPartyChatCrypto.generateRandomToken(24)
        val tokenC = WatchPartyChatCrypto.generateRandomToken(24)
        val bootstrapC = WatchPartyChatCrypto.generateRandomToken(24)
        val transferTokenC = WatchPartyChatCrypto.generateRandomToken(32)
        val epoch = 505L
        val offerId = "offer_ticket_auth_1"

        val sourceB = newEngine(
            label = "src_ticket",
            token = tokenB,
            hostAccount = "bob@example.com",
            hostDisplay = "Bob",
            pin = "4829",
            requireApproval = true
        )
        val targetC = newEngine(
            label = "dst_ticket",
            token = tokenC,
            hostAccount = "charlie@example.com",
            hostDisplay = "Charlie",
            bootstrapSecret = bootstrapC,
            stagingMode = true,
            transferToken = transferTokenC,
            transferEpoch = epoch,
            transferOfferId = offerId
        )

        try {
            val portB = sourceB.start()
            val portC = targetC.start()

            // Connect Alice (p_1) on B with PIN + manual Knock approval.
            val aliceKnockLatch = CountDownLatch(1)
            val aliceOnB = TestWsClient(portB, tokenB)
            val knockResp = aliceOnB.authenticate("alice@example.com", "Alice", pin = "4829", supportsChatTransfer = true)
            assertEquals(ChatProtocolConstants.TYPE_AUTH_PENDING, knockResp.type)
            sourceB.handleControlCommand(ChatControlCommand(cmd = "APPROVE", knockId = knockResp.knockId))
            val aliceOkOnB = aliceOnB.readEncrypted()
            assertEquals(ChatProtocolConstants.TYPE_AUTH_OK, aliceOkOnB.type)
            val aliceOrigPeerId = aliceOkOnB.peerId!!

            // Connect Charlie (p_2) on B (supports transfer).
            val charlieOnB = TestWsClient(portB, tokenB)
            val charlieKnock = charlieOnB.authenticate("charlie@example.com", "Charlie", pin = "4829", supportsChatTransfer = true)
            assertEquals(ChatProtocolConstants.TYPE_AUTH_PENDING, charlieKnock.type)
            sourceB.handleControlCommand(ChatControlCommand(cmd = "APPROVE", knockId = charlieKnock.knockId))
            val charlieOkOnB = charlieOnB.readEncrypted()
            assertEquals(ChatProtocolConstants.TYPE_AUTH_OK, charlieOkOnB.type)

            // Alice sends a pre-transfer message on B.
            val msgId = "msg_alice_pre_transfer"
            val aad = WatchPartyChatCrypto.buildE2eeAad(msgId, aliceOrigPeerId)
            val blob = WatchPartyChatCrypto.encryptText(roomKey, """{"displayName":"Alice","text":"Alice original"}""", aad)
            aliceOnB.sendEncrypted(
                ChatEnvelope(
                    type = ChatProtocolConstants.TYPE_MSG_SEND,
                    targetMsgId = msgId,
                    e2eeVersion = 2,
                    e2eeIv = blob.ivBase64,
                    e2eePayload = blob.ciphertextBase64,
                    e2eeAad = aad
                )
            )
            val bcast = aliceOnB.awaitType(ChatProtocolConstants.TYPE_MSG_BROADCAST)
            assertEquals(1L, bcast.message?.msgSeq)

            // Run bulk + cutover transfer B -> C.
            val (_, srcTok) = sourceB.prepareTransferOffer(charlieOkOnB.peerId!!, epoch, offerId)
            targetC.importTransferBundleFromSource("http://127.0.0.1:$portB", srcTok, epoch, offerId)
            val ack = sourceB.executeTransferCutover(
                offerId = offerId,
                targetEndpointUrl = "http://127.0.0.1:$portC",
                targetTransferToken = transferTokenC,
                newHostDisplayName = "Charlie",
                scheduleShutdownGraceMs = null
            )

            // Verify per-peer delivery: Alice receives ONLY her own ticket; Charlie receives ONLY his own!
            val aliceCommit = aliceOnB.awaitType(ChatProtocolConstants.TYPE_TRANSFER_COMMIT).transferCommit!!
            val aliceTransferred = aliceOnB.awaitType(ChatProtocolConstants.TYPE_CHAT_TRANSFERRED)
            val charlieCommit = charlieOnB.awaitType(ChatProtocolConstants.TYPE_TRANSFER_COMMIT).transferCommit!!
            assertNotNull(aliceTransferred.chatTransferred)
            assertNotEquals(aliceCommit.reconnectTicket, charlieCommit.reconnectTicket)
            assertEquals(ack.reconnectTickets[aliceOrigPeerId], aliceCommit.reconnectTicket)
            assertEquals(ack.reconnectTickets[charlieOkOnB.peerId!!], charlieCommit.reconnectTicket)
            aliceOnB.close()
            charlieOnB.close()

            targetC.promoteFromStaging()

            // 1. Tampered ticket MUST be rejected with TICKET_INVALID.
            val tampered = aliceCommit.reconnectTicket.dropLast(1) + if (aliceCommit.reconnectTicket.endsWith("A")) "B" else "A"
            TestWsClient(portC, tokenC).use { bad ->
                val res = bad.authenticate("alice@example.com", "Alice", reconnectTicket = tampered)
                assertEquals(ChatProtocolConstants.TYPE_AUTH_ERROR, res.type)
                assertEquals(ChatProtocolConstants.CODE_TICKET_INVALID, res.code)
            }

            // 2. Non-ticket join without PIN is STILL rejected (proving transferred PIN policy stayed active!).
            TestWsClient(portC, tokenC).use { noPin ->
                val res = noPin.authenticate("stranger@example.com", "Stranger", pin = "")
                assertEquals(ChatProtocolConstants.TYPE_AUTH_ERROR, res.type)
                assertEquals("INVALID_PIN", res.code)
            }

            // 3. Alice's valid single-use reconnectTicket BYPASSES BOTH PIN AND Knock-to-Join and preserves exact peerId + accountUsername!
            val aliceOnC = TestWsClient(portC, tokenC)
            val aliceOkOnC = aliceOnC.authenticate("spoof@evil.com", "Ignored", pin = "", reconnectTicket = aliceCommit.reconnectTicket)
            assertEquals(ChatProtocolConstants.TYPE_AUTH_OK, aliceOkOnC.type)
            assertEquals(aliceOrigPeerId, aliceOkOnC.peerId)
            assertEquals("alice@example.com", aliceOkOnC.accountUsername)
            assertEquals(false, aliceOkOnC.isHost)

            // 4. Replaying Alice's ticket MUST be rejected with TICKET_REPLAYED.
            TestWsClient(portC, tokenC).use { replay ->
                val res = replay.authenticate("alice@example.com", "Alice", reconnectTicket = aliceCommit.reconnectTicket)
                assertEquals(ChatProtocolConstants.TYPE_AUTH_ERROR, res.type)
                assertEquals(ChatProtocolConstants.CODE_TICKET_REPLAYED, res.code)
            }

            // 5. New Host C connects via hostBootstrapSecret (using transferred PIN) -> isHost = true,
            //    yet attempting to delete Alice's pre-transfer message MUST be blocked with FORBIDDEN_NOT_SENDER!
            val hostC = TestWsClient(portC, tokenC)
            val hostCOk = hostC.authenticate("charlie@example.com", "Charlie", pin = "4829", reconnectKey = bootstrapC)
            assertEquals(ChatProtocolConstants.TYPE_AUTH_OK, hostCOk.type)
            assertEquals(true, hostCOk.isHost)

            hostC.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_MSG_DELETE, reqId = "host_del_try", targetMsgId = msgId))
            val delErr = hostC.awaitType(ChatProtocolConstants.TYPE_ERROR)
            assertEquals("FORBIDDEN_NOT_SENDER", delErr.code)

            // 6. Alice CAN edit AND hard-delete her own pre-transfer message after cutover!
            val editBlob = WatchPartyChatCrypto.encryptText(roomKey, """{"displayName":"Alice","text":"Alice edited"}""", "edit_aad")
            aliceOnC.sendEncrypted(
                ChatEnvelope(
                    type = ChatProtocolConstants.TYPE_MSG_EDIT,
                    reqId = "alice_edit_1",
                    targetMsgId = msgId,
                    editRevision = 1,
                    e2eeVersion = 2,
                    e2eeIv = editBlob.ivBase64,
                    e2eePayload = editBlob.ciphertextBase64,
                    e2eeAad = "edit_aad"
                )
            )
            val edited = aliceOnC.awaitType(ChatProtocolConstants.TYPE_MSG_EDITED)
            assertEquals(1, edited.message?.editRevision)

            aliceOnC.sendEncrypted(ChatEnvelope(type = ChatProtocolConstants.TYPE_MSG_DELETE, targetMsgId = msgId))
            val deleted = aliceOnC.awaitType(ChatServerEngine.TYPE_MSG_HARD_DELETED)
            assertEquals(msgId, deleted.targetMsgId)

            aliceOnC.close()
            hostC.close()
            aliceKnockLatch.countDown()
        } finally {
            WatchPartyChatCrypto.zeroize(roomKey)
            sourceB.shutdown("cleanup")
            targetC.shutdown("cleanup")
        }

        // 7. Expired ticket test using a tiny TTL on a real cutover.
        val expTokB = WatchPartyChatCrypto.generateRandomToken(24)
        val expTokC = WatchPartyChatCrypto.generateRandomToken(24)
        val expTransferTok = WatchPartyChatCrypto.generateRandomToken(32)
        val srcExp = newEngine(label = "src_exp", token = expTokB, requireApproval = false)
        val dstExp = newEngine(
            label = "dst_exp",
            token = expTokC,
            stagingMode = true,
            transferToken = expTransferTok,
            transferEpoch = 606L,
            transferOfferId = "offer_exp_1"
        )
        dstExp.reconnectTicketTtlMs = 150L
        try {
            val pB = srcExp.start()
            val pC = dstExp.start()
            TestWsClient(pB, expTokB).use { alice ->
                val ok = alice.authenticate("alice@example.com", "Alice", supportsChatTransfer = true)
                val (_, sTok) = srcExp.prepareTransferOffer(ok.peerId!!, 606L, "offer_exp_1")
                dstExp.importTransferBundleFromSource("http://127.0.0.1:$pB", sTok, 606L, "offer_exp_1")
                val ack = srcExp.executeTransferCutover("offer_exp_1", "http://127.0.0.1:$pC", expTransferTok, scheduleShutdownGraceMs = null)
                val ticket = ack.reconnectTickets[ok.peerId!!]!!
                dstExp.promoteFromStaging()
                Thread.sleep(250L)
                TestWsClient(pC, expTokC).use { late ->
                    val res = late.authenticate("alice@example.com", "Alice", reconnectTicket = ticket)
                    assertEquals(ChatProtocolConstants.TYPE_AUTH_ERROR, res.type)
                    assertEquals(ChatProtocolConstants.CODE_TICKET_EXPIRED, res.code)
                }
            }
        } finally {
            srcExp.shutdown("cleanup")
            dstExp.shutdown("cleanup")
        }
    }

    @Test
    fun targetDiskRemainsOpaqueWithZeroTokensPinsOrKeysPersisted() {
        val roomKey = WatchPartyChatCrypto.generateRoomContentKey()
        val roomKeyB64 = WatchPartyChatCrypto.encodeKeyBase64(roomKey)
        val tokenB = "ROOM_TOK_SECRET_B_9876543210"
        val tokenC = "ROOM_TOK_SECRET_C_1234567890"
        val pinSecret = "739152"
        val transferTokenC = "TRANSFER_TOK_SECRET_C_ABCDEF123456"
        val bootstrapC = "BOOTSTRAP_SECRET_C_ZYXWVU987654"
        val epoch = 707L
        val offerId = "offer_opaque_1"

        val sourceB = newEngine(label = "src_opaque", token = tokenB, pin = pinSecret, requireApproval = true)
        val targetC = newEngine(
            label = "dst_opaque",
            token = tokenC,
            bootstrapSecret = bootstrapC,
            stagingMode = true,
            transferToken = transferTokenC,
            transferEpoch = epoch,
            transferOfferId = offerId
        )

        try {
            val portB = sourceB.start()
            val portC = targetC.start()

            val media = sourceB.mediaStore.storeEncryptedBlob(ByteArrayInputStream("OPAQUE_CIPHERTEXT_PAYLOAD_BYTES".repeat(20).toByteArray()))
            sourceB.spillStore.appendRecord({ seq ->
                makeOpaqueE2eeRecord(
                    roomKey,
                    "opaque_m_1",
                    "p_1",
                    "alice@example.com",
                    "TOP_SECRET_CHAT_TEXT_4455",
                    "SecretNickname",
                    seq,
                    attachments = listOf(media)
                )
            })

            val (_, srcTok) = sourceB.prepareTransferOffer("p_2", epoch, offerId)
            targetC.importTransferBundleFromSource("http://127.0.0.1:$portB", srcTok, epoch, offerId)
            sourceB.executeTransferCutover(offerId, "http://127.0.0.1:$portC", transferTokenC, scheduleShutdownGraceMs = null)
            targetC.promoteFromStaging()

            val targetDir = targetC.spillStore.sessionRootDir
            var sawSegment = false
            var sawMedia = false
            targetDir.walkTopDown().filter { it.isFile }.forEach { file ->
                if (file.name.endsWith(".jsonl") || file.name.endsWith(".json")) {
                    if (file.name.startsWith("msg_")) sawSegment = true
                    val text = file.readText(StandardCharsets.UTF_8)
                    assertFalse(text.contains("TOP_SECRET_CHAT_TEXT_4455"), "Plaintext leaked in ${file.name}")
                    assertFalse(text.contains("SecretNickname"), "Nickname leaked in ${file.name}")
                    assertFalse(text.contains(roomKeyB64), "Room key leaked in ${file.name}")
                    assertFalse(text.contains(tokenB), "Source token leaked in ${file.name}")
                    assertFalse(text.contains(tokenC), "Target token leaked in ${file.name}")
                    assertFalse(text.contains(srcTok), "Source transfer token leaked in ${file.name}")
                    assertFalse(text.contains(transferTokenC), "Target transfer token leaked in ${file.name}")
                    assertFalse(text.contains(bootstrapC), "Bootstrap secret leaked in ${file.name}")
                    assertFalse(text.contains(pinSecret), "PIN leaked in ${file.name}")
                } else if (file.name.endsWith(".enc")) {
                    sawMedia = true
                    assertTrue(file.length() > 0L)
                }
            }
            assertTrue(sawSegment)
            assertTrue(sawMedia)
        } finally {
            WatchPartyChatCrypto.zeroize(roomKey)
            sourceB.shutdown("cleanup")
            targetC.shutdown("cleanup")
        }
    }

    @Test
    fun privateNetworkGuardAndBackwardCompatibilityAndChildJvmStagingIpc() {
        // 1. Private network guard checks (RFC 1918 + Tailscale CGNAT 100.64/10).
        assertFalse(ChatServerEngine.validateTransferHost("0.0.0.0", "192.168.1.10"))
        assertFalse(ChatServerEngine.validateTransferHost("0.0.0.0", "127.0.0.1"))
        assertFalse(ChatServerEngine.validateTransferHost("127.0.0.1", "192.168.1.10"))
        assertFalse(ChatServerEngine.validateTransferHost("127.0.0.1", "100.64.0.5"))
        assertFalse(ChatServerEngine.validateTransferHost("8.8.8.8", "192.168.1.10"))
        assertFalse(ChatServerEngine.validateTransferHost("8.8.8.8", "127.0.0.1"))
        assertTrue(ChatServerEngine.validateTransferHost("192.168.1.25", "192.168.1.10"))
        assertTrue(ChatServerEngine.validateTransferHost("10.0.0.4", "10.0.0.9"))
        assertTrue(ChatServerEngine.validateTransferHost("172.16.2.5", "172.16.8.9"))
        assertTrue(ChatServerEngine.validateTransferHost("100.90.1.2", "100.64.0.5"))
        assertNull(ChatServerEngine.validateTransferEndpointUrl("http://0.0.0.0:9000", "192.168.1.10"))
        assertNull(ChatServerEngine.validateTransferEndpointUrl("http://8.8.8.8:9000", "192.168.1.10"))
        assertNotNull(ChatServerEngine.validateTransferEndpointUrl("http://192.168.1.25:9000", "192.168.1.10"))

        // 2. Older clients omitting supportsChatTransfer default strictly to false.
        val legacyAuth = gson.fromJson("""{"token":"abc","accountUsername":"old@example.com"}""", ChatEnvelope::class.java)
        assertFalse(legacyAuth.supportsChatTransfer)

        // 3. Child JVM staging launch -> READY (staging=true) -> TRANSFER_PROMOTE -> TRANSFER_PROMOTED -> clean exit.
        val events = CopyOnWriteArrayList<ChatControlEvent>()
        val promotedLatch = CountDownLatch(1)
        val handle = ChatServerLauncher.launchStaging(
            bindAddress = "127.0.0.1",
            roomTitle = "Staging Child JVM",
            hostAccountUsername = "charlie@example.com",
            hostDisplayName = "Charlie",
            heapCapMb = 128,
            mediaQuotaMb = 50,
            tempRootDir = File(tempDir, "child_stage/temp").absolutePath,
            historyRootDir = File(tempDir, "child_stage/history").absolutePath,
            hostBootstrapSecret = WatchPartyChatCrypto.generateRandomToken(24),
            transferToken = WatchPartyChatCrypto.generateRandomToken(32),
            transferEpoch = 808L,
            transferOfferId = "offer_child_1",
            onEvent = { ev ->
                events.add(ev)
                if (ev.event == "TRANSFER_PROMOTED") promotedLatch.countDown()
            }
        )
        try {
            assertEquals("child-jvm", handle.mode)
            assertTrue(handle.isStaging)
            assertTrue(handle.serverX25519Pub.isNotBlank())
            assertEquals(503, rawHttpStatus(handle.port, ChatProtocolConstants.WS_PATH))

            handle.sendCommand(ChatControlCommand(cmd = "TRANSFER_PROMOTE"))
            assertTrue(promotedLatch.await(5L, TimeUnit.SECONDS))
            assertFalse(handle.isStaging)
            assertTrue(handle.inviteUrl.contains("http://127.0.0.1:${handle.port}"))
        } finally {
            handle.shutdownAndAwait("test_done")
            assertFalse(handle.isAlive())
        }
    }
}
