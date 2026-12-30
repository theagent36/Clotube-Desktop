package com.clotube.desktop.chat

import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ChatSpillStoreTest {
    private lateinit var tempRoot: File
    private lateinit var historyRoot: File
    private lateinit var sessionDir: File

    @BeforeTest
    fun setUp() {
        val base = Files.createTempDirectory("clotube_chat_spill_test").toFile()
        tempRoot = File(base, "temp/watchparty-chat").apply { mkdirs() }
        historyRoot = File(base, "chat-history").apply { mkdirs() }
        sessionDir = File(tempRoot, "sess_test").apply { mkdirs() }
    }

    @AfterTest
    fun tearDown() {
        tempRoot.parentFile?.parentFile?.deleteRecursively()
    }

    @Test
    fun spillsOldestRecordsToIndexedJsonlPreservingAccountUsernameAndOverlays() {
        val store = ChatHistorySpillStore(
            roomArchiveId = "room_alpha",
            roomTitle = "Movie Night",
            sessionRootDir = sessionDir,
            historyRootDir = historyRoot,
            heapCapMb = 500,
            spillTriggerBytesOverride = 100_000_000L,
            spillTargetRecordCountOverride = 20,
            runtimeUsedBytesProvider = { 0L }
        )

        val ids = mutableListOf<String>()
        for (i in 1..45) {
            val id = "m_$i"
            ids.add(id)
            store.appendRecord(
                builder = { seq ->
                    ChatMessageRecord(
                        recordType = ChatProtocolConstants.RECORD_MESSAGE,
                        msgSeq = seq,
                        msgId = id,
                        senderPeerId = if (i % 2 == 0) "p_2" else "p_1",
                        senderAccountUsername = if (i % 2 == 0) "real_alice@gmail.com" else "real_bob@gmail.com",
                        senderDisplayName = if (i % 2 == 0) "NightOwl" else "CinemaKing",
                        sentAtMs = 1_000L + i * 100L,
                        text = "Hello message #$i"
                    )
                }
            )
        }

        // Apply edit, delete, reaction, and pin to OLD spilled messages (m_1, m_2, m_3).
        store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_EDIT,
                msgSeq = seq,
                msgId = UUID.randomUUID().toString(),
                senderPeerId = "p_1",
                senderAccountUsername = "real_bob@gmail.com",
                senderDisplayName = "CinemaKing",
                sentAtMs = 9_000L,
                editedAtMs = 9_000L,
                targetMsgId = "m_1",
                text = "Edited m_1"
            )
        })
        store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_DELETE,
                msgSeq = seq,
                msgId = UUID.randomUUID().toString(),
                senderPeerId = "p_2",
                senderAccountUsername = "real_alice@gmail.com",
                senderDisplayName = "NightOwl",
                sentAtMs = 9_100L,
                editedAtMs = 9_100L,
                targetMsgId = "m_2",
                deleted = true
            )
        })
        store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_REACTION,
                msgSeq = seq,
                msgId = UUID.randomUUID().toString(),
                senderPeerId = "p_2",
                senderAccountUsername = "real_alice@gmail.com",
                senderDisplayName = "NightOwl",
                sentAtMs = 9_200L,
                targetMsgId = "m_3",
                reactionEmoji = "🔥",
                reactionAdded = true,
                reactionPeerId = "p_2"
            )
        })
        store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_PIN,
                msgSeq = seq,
                msgId = UUID.randomUUID().toString(),
                senderPeerId = "p_1",
                senderAccountUsername = "real_bob@gmail.com",
                senderDisplayName = "CinemaKing",
                sentAtMs = 9_300L,
                targetMsgId = "m_1",
                pinned = true
            )
        })

        // Verify disk index contains canonical account usernames (NOT nicknames).
        val indexFile = File(sessionDir, "segments/index.jsonl")
        assertTrue(indexFile.exists() && indexFile.length() > 0L)
        val indexText = indexFile.readText()
        assertTrue(indexText.contains("real_alice@gmail.com"))
        assertTrue(indexText.contains("real_bob@gmail.com"))
        assertFalse(indexText.contains("NightOwl"))
        assertFalse(indexText.contains("CinemaKing"))

        // Page 1 (latest 15) + scroll-up pages.
        val page1 = store.queryHistoryPage(beforeSeq = null, limit = 15)
        assertEquals(15, page1.messages.size)
        assertTrue(page1.hasMore)
        assertEquals(45L, page1.messages.last().msgSeq)

        val page2 = store.queryHistoryPage(beforeSeq = page1.oldestSeq, limit = 20)
        assertEquals(20, page2.messages.size)
        assertTrue(page2.hasMore)

        val page3 = store.queryHistoryPage(beforeSeq = page2.oldestSeq, limit = 20)
        assertEquals(10, page3.messages.size)
        assertFalse(page3.hasMore)

        val m1 = page3.messages.first { it.msgId == "m_1" }
        val m2 = page3.messages.first { it.msgId == "m_2" }
        val m3 = page3.messages.first { it.msgId == "m_3" }
        assertEquals("Edited m_1", m1.text)
        assertTrue(m1.pinned)
        assertTrue(m2.deleted)
        assertEquals("", m2.text)
        assertEquals(listOf("p_2"), m3.reactions["🔥"])

        // Persist archive, sweep orphan temp dir, and verify history survives and resumes at lastSeq + 1.
        val savedMeta = store.persistArchiveToHistoryDir(keepMedia = false)
        assertEquals(45L, savedMeta.totalMessages)
        ChatMediaStore.sweepOrphanTempDirs(tempRoot)
        assertFalse(sessionDir.exists())
        assertTrue(File(historyRoot, "room_alpha/meta.json").exists())

        val resumedDir = File(tempRoot, "sess_resumed").apply { mkdirs() }
        assertTrue(ChatHistorySpillStore.copySavedArchiveIntoSession(historyRoot, "room_alpha", resumedDir))
        val resumedStore = ChatHistorySpillStore(
            roomArchiveId = "room_alpha",
            roomTitle = "Movie Night",
            sessionRootDir = resumedDir,
            historyRootDir = historyRoot,
            heapCapMb = 500
        )
        assertEquals(savedMeta.lastSeq, resumedStore.currentLastSeq())
        val nextRec = resumedStore.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_MESSAGE,
                msgSeq = seq,
                msgId = "m_resumed",
                senderPeerId = "p_1",
                senderAccountUsername = "real_bob@gmail.com",
                senderDisplayName = "CinemaKing",
                sentAtMs = 20_000L,
                text = "After resume"
            )
        })
        assertEquals(savedMeta.lastSeq + 1L, nextRec.msgSeq)
        assertNotNull(resumedStore.queryHistoryPage(beforeSeq = null, limit = 5).messages.firstOrNull { it.msgId == "m_resumed" })
    }

    @Test
    fun concurrentAppendsEmitStrictlyMonotonicBroadcastOrder() {
        val store = ChatHistorySpillStore(
            roomArchiveId = "room_conc",
            roomTitle = "Stress",
            sessionRootDir = sessionDir,
            historyRootDir = historyRoot,
            heapCapMb = 500,
            spillTriggerBytesOverride = 100_000_000L,
            runtimeUsedBytesProvider = { 0L }
        )

        val observedSeqs = Collections.synchronizedList(mutableListOf<Long>())
        val threads = 8
        val perThread = 25
        val pool = Executors.newFixedThreadPool(threads)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(threads)

        repeat(threads) { t ->
            pool.execute {
                startLatch.await()
                repeat(perThread) { i ->
                    store.appendRecord(
                        builder = { seq ->
                            ChatMessageRecord(
                                msgSeq = seq,
                                msgId = "t${t}_$i",
                                senderPeerId = "p_$t",
                                senderAccountUsername = "user_$t",
                                senderDisplayName = "Nick_$t",
                                sentAtMs = System.currentTimeMillis(),
                                text = "msg $i"
                            )
                        },
                        onCommitted = { committed ->
                            observedSeqs.add(committed.msgSeq)
                        }
                    )
                }
                doneLatch.countDown()
            }
        }
        startLatch.countDown()
        assertTrue(doneLatch.await(10L, TimeUnit.SECONDS))
        pool.shutdownNow()

        val expected = (1L..(threads * perThread).toLong()).toList()
        assertEquals(expected, observedSeqs.toList())
    }

    @Test
    fun hardDeletePurgesSpilledTextAndMediaZeroTraceAcrossDiskAndResume() {
        val mediaStore = ChatMediaStore(mediaDir = File(sessionDir, "media"), quotaMb = 50)
        // Minimal valid 1x1 PNG so ImageIO generates a real 320px thumbnail file too.
        val pngBytes = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        )
        val storedImg = mediaStore.storeUpload("secret_photo.png", pngBytes.inputStream())
        assertTrue(storedImg.hasThumb)

        val store = ChatHistorySpillStore(
            roomArchiveId = "room_purge",
            roomTitle = "Purge Test",
            sessionRootDir = sessionDir,
            historyRootDir = historyRoot,
            heapCapMb = 500,
            spillTriggerBytesOverride = 100_000_000L,
            spillTargetRecordCountOverride = 6,
            runtimeUsedBytesProvider = { 0L }
        )

        store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_MESSAGE,
                msgSeq = seq,
                msgId = "msg_secret_text",
                senderPeerId = "p_1",
                senderAccountUsername = "alice@example.com",
                senderDisplayName = "Alice",
                sentAtMs = 1_000L,
                text = "SUPER_SECRET_TEXT_XYZ_987"
            )
        })
        store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_MESSAGE,
                msgSeq = seq,
                msgId = "msg_secret_media",
                senderPeerId = "p_1",
                senderAccountUsername = "alice@example.com",
                senderDisplayName = "Alice",
                sentAtMs = 1_100L,
                text = "MEDIA_CAPTION_SECRET_456",
                attachment = storedImg
            )
        })
        store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_PIN,
                msgSeq = seq,
                msgId = "pin_op_1",
                senderPeerId = "p_1",
                senderAccountUsername = "alice@example.com",
                senderDisplayName = "Alice",
                sentAtMs = 1_150L,
                targetMsgId = "msg_secret_text",
                pinned = true
            )
        })
        // Reply referencing deleted text message -> quoted snippet must be scrubbed!
        store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_MESSAGE,
                msgSeq = seq,
                msgId = "msg_reply_keeper",
                senderPeerId = "p_2",
                senderAccountUsername = "bob@example.com",
                senderDisplayName = "Bob",
                sentAtMs = 1_200L,
                text = "Keeping this reply",
                replyToMsgId = "msg_secret_text",
                replyToDisplayName = "Alice",
                replyToSnippet = "SUPER_SECRET_TEXT_XYZ_987"
            )
        })
        // Force all records to disk segments + persist saved archive WITH media enabled.
        store.flushHotTailToDisk()
        val preDeleteMeta = store.persistArchiveToHistoryDir(keepMedia = true, mediaSourceDir = mediaStore.mediaDir)
        val seqBeforeDelete = preDeleteMeta.lastSeq
        val archiveMediaDir = File(historyRoot, "room_purge/media")
        assertTrue(archiveMediaDir.listFiles()?.any { it.nameWithoutExtension == storedImg.mediaId } == true)

        // Hard delete both spilled text message and spilled media message.
        val delText = store.hardDeleteMessage("msg_secret_text")
        assertNotNull(delText)
        assertFalse(delText.pinnedMsgIds.contains("msg_secret_text"))

        val delMedia = store.hardDeleteMessage("msg_secret_media")
        assertNotNull(delMedia)
        assertEquals(storedImg.mediaId, delMedia.mediaId)
        assertTrue(mediaStore.deleteMedia(storedImg.mediaId, archiveMediaDir = archiveMediaDir))

        // Verify zero trace of deleted IDs, text, caption, or media files across session + archive + thumbs.
        val allDiskFiles = (sessionDir.walkTopDown() + File(historyRoot, "room_purge").walkTopDown())
            .filter { it.isFile }
            .toList()
        for (file in allDiskFiles) {
            if (file.name.endsWith(".jsonl") || file.name.endsWith(".json")) {
                val txt = file.readText(Charsets.UTF_8)
                assertFalse(txt.contains("msg_secret_text"), "Found msg_secret_text in ${file.name}")
                assertFalse(txt.contains("SUPER_SECRET_TEXT_XYZ_987"), "Found secret text in ${file.name}")
                assertFalse(txt.contains("msg_secret_media"), "Found msg_secret_media in ${file.name}")
                assertFalse(txt.contains("MEDIA_CAPTION_SECRET_456"), "Found secret caption in ${file.name}")
                assertFalse(txt.contains(storedImg.mediaId), "Found mediaId in ${file.name}")
            } else {
                assertFalse(file.nameWithoutExtension == storedImg.mediaId, "Found leftover media/thumb file: ${file.absolutePath}")
            }
        }

        // Verify HISTORY_PAGE omits deleted messages and scrubbed the reply quote.
        val page = store.queryHistoryPage(beforeSeq = null, limit = 20)
        assertEquals(1, page.messages.size)
        val keeper = page.messages.first()
        assertEquals("msg_reply_keeper", keeper.msgId)
        assertEquals(null, keeper.replyToMsgId)
        assertEquals(null, keeper.replyToSnippet)

        // Verify Resume Saved Room continues strictly at lastSeq + 1.
        val resumedDir = File(tempRoot, "sess_purge_resume").apply { mkdirs() }
        assertTrue(ChatHistorySpillStore.copySavedArchiveIntoSession(historyRoot, "room_purge", resumedDir))
        val resumed = ChatHistorySpillStore(
            roomArchiveId = "room_purge",
            roomTitle = "Purge Test",
            sessionRootDir = resumedDir,
            historyRootDir = historyRoot,
            heapCapMb = 500
        )
        assertEquals(seqBeforeDelete, resumed.currentLastSeq())
        val next = resumed.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_MESSAGE,
                msgSeq = seq,
                msgId = "msg_after_purge",
                senderPeerId = "p_1",
                senderAccountUsername = "alice@example.com",
                senderDisplayName = "Alice",
                sentAtMs = 5_000L,
                text = "Fresh message"
            )
        })
        assertEquals(seqBeforeDelete + 1L, next.msgSeq)
    }

    @Test
    fun compressesMultiLineUtf8EmojiPayloadsAndReportsAccurateChatDataBytes() {
        val store = ChatHistorySpillStore(
            roomArchiveId = "room_compact",
            roomTitle = "Compact",
            sessionRootDir = sessionDir,
            historyRootDir = historyRoot,
            heapCapMb = 500,
            // Simulate JDK 21 baseline ~22 MB process heap.
            runtimeUsedBytesProvider = { 22L * 1024L * 1024L }
        )

        var rawTotal = 0L
        var compressedTotal = 0L
        val sampleBody = "Watch party reaction line 1 🔥😂🎬\nWatch party reaction line 2 🔥😂🎬\nWatch party reaction line 3 — awesome scene! 🍿🍿"

        for (i in 1..1_000) {
            val raw = """{"displayName":"Viewer","text":"$sampleBody #$i"}""".toByteArray(Charsets.UTF_8)
            val packed = ChatHistorySpillStore.compressPayload(raw)
            val roundTrip = ChatHistorySpillStore.decompressPayload(packed)
            assertTrue(raw.contentEquals(roundTrip))
            rawTotal += raw.size
            compressedTotal += packed.size

            val b64 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(packed)
            store.appendRecord({ seq ->
                ChatMessageRecord(
                    msgSeq = seq,
                    msgId = "c_$i",
                    senderPeerId = "p_1",
                    senderAccountUsername = "alice@example.com",
                    sentAtMs = 1_000L + i,
                    e2eeVersion = 2,
                    e2eeIv = "0123456789ab",
                    e2eePayload = b64,
                    e2eeAad = "aad_$i"
                )
            })
        }

        // Verify DEFLATE genuinely compressed multi-line UTF-8 + emoji JSON significantly.
        assertTrue(compressedTotal < rawTotal, "Expected compressed ($compressedTotal) < raw ($rawTotal)")

        val stats = store.heapStats(mediaDiskBytes = 0L, mediaQuotaMb = 100, mode = "child-jvm")
        // Real Chat Data Size MUST be well under 1 MB despite 22 MB baseline JVM heap!
        assertTrue(stats.hotEstimatedBytes < 1L * 1024L * 1024L, "Expected Chat Data Size < 1 MB, got ${stats.hotEstimatedBytes}")
        assertEquals(22L * 1024L * 1024L, stats.usedBytes)
        assertFalse(stats.backpressureActive)

        // Verify bounded decompression refuses oversized payloads (zip-bomb defense).
        val hugeRaw = "A".repeat(ChatHistorySpillStore.MAX_DECOMPRESSED_PAYLOAD_BYTES + 4_000).toByteArray(Charsets.UTF_8)
        val hugeDeflated = ChatHistorySpillStore.compressPayload(hugeRaw)
        var rejected = false
        try {
            ChatHistorySpillStore.decompressPayload(hugeDeflated, maxBytes = ChatHistorySpillStore.MAX_DECOMPRESSED_PAYLOAD_BYTES)
        } catch (_: java.io.IOException) {
            rejected = true
        }
        assertTrue(rejected, "Expected oversized compressed payload to be rejected")
    }

    @Test
    fun editRevisionOverlaySpillsResumesAndHardDeletePurgesAllEditTombstones() {
        val store = ChatHistorySpillStore(
            roomArchiveId = "room_edit_purge",
            roomTitle = "Edit Spillover",
            sessionRootDir = sessionDir,
            historyRootDir = historyRoot,
            heapCapMb = 500,
            spillTriggerBytesOverride = 100_000_000L,
            spillTargetRecordCountOverride = 4,
            runtimeUsedBytesProvider = { 0L }
        )

        // Append system message + 6 regular messages so msg_edit_target spills to disk.
        val sysRec = store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_SYSTEM,
                msgSeq = seq,
                msgId = "sys_join_1",
                senderPeerId = "system",
                senderAccountUsername = "system",
                sentAtMs = 900L,
                text = "Alice joined"
            )
        })
        val targetRec = store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_MESSAGE,
                msgSeq = seq,
                msgId = "msg_edit_target",
                senderPeerId = "p_alice",
                senderAccountUsername = "alice@example.com",
                sentAtMs = 1_000L,
                e2eeVersion = 2,
                e2eeIv = "ORIG_IV_0001",
                e2eePayload = "ORIG_CIPHERTEXT_0001"
            )
        })
        for (i in 1..6) {
            store.appendRecord({ seq ->
                ChatMessageRecord(
                    recordType = ChatProtocolConstants.RECORD_MESSAGE,
                    msgSeq = seq,
                    msgId = "filler_$i",
                    senderPeerId = "p_bob",
                    senderAccountUsername = "bob@example.com",
                    sentAtMs = 1_100L + i * 50L,
                    e2eeVersion = 2,
                    e2eeIv = "FILLER_IV_$i",
                    e2eePayload = "FILLER_CT_$i"
                )
            })
        }
        store.flushHotTailToDisk()

        // Non-sender (even Host!) and system message edits MUST be rejected atomically.
        assertEquals(
            ChatHistorySpillStore.EditCommitResult.ForbiddenNotSender,
            store.commitEditAtomic(
                targetMsgId = targetRec.msgId,
                requestingPeerId = "p_host",
                requestingAccountUsername = "host@example.com",
                requestedEditRevision = 1,
                e2eeVersion = 2,
                e2eeIv = "BAD_IV",
                e2eePayload = "BAD_CT",
                e2eeAad = "bad"
            )
        )
        assertEquals(
            ChatHistorySpillStore.EditCommitResult.SystemMessage,
            store.commitEditAtomic(
                targetMsgId = sysRec.msgId,
                requestingPeerId = "system",
                requestingAccountUsername = "system",
                requestedEditRevision = 1,
                e2eeVersion = 2,
                e2eeIv = "BAD_IV",
                e2eePayload = "BAD_CT",
                e2eeAad = "bad"
            )
        )

        // Commit revision 1 and revision 2 by the original sender.
        val rev1 = store.commitEditAtomic(
            targetMsgId = targetRec.msgId,
            requestingPeerId = "p_alice",
            requestingAccountUsername = "alice@example.com",
            requestedEditRevision = 1,
            e2eeVersion = 2,
            e2eeIv = "REV1_IV_AAAA",
            e2eePayload = "REV1_CIPHERTEXT_AAAA",
            e2eeAad = "aad_rev1",
            serverTimestampMs = 2_000L
        )
        assertTrue(rev1 is ChatHistorySpillStore.EditCommitResult.Committed)
        val rev1Id = rev1.record.msgId

        // Conflict when passing stale requestedEditRevision = 1 again.
        val conflict = store.commitEditAtomic(
            targetMsgId = targetRec.msgId,
            requestingPeerId = "p_alice",
            requestingAccountUsername = "alice@example.com",
            requestedEditRevision = 1,
            e2eeVersion = 2,
            e2eeIv = "STALE_IV",
            e2eePayload = "STALE_CT",
            e2eeAad = "stale"
        )
        assertTrue(conflict is ChatHistorySpillStore.EditCommitResult.RevisionConflict)

        val rev2 = store.commitEditAtomic(
            targetMsgId = targetRec.msgId,
            requestingPeerId = "p_alice",
            requestingAccountUsername = "alice@example.com",
            requestedEditRevision = 2,
            e2eeVersion = 2,
            e2eeIv = "REV2_IV_BBBB",
            e2eePayload = "REV2_CIPHERTEXT_BBBB",
            e2eeAad = "aad_rev2",
            serverTimestampMs = 3_000L
        )
        assertTrue(rev2 is ChatHistorySpillStore.EditCommitResult.Committed)
        val rev2Id = rev2.record.msgId

        // Inject a later-seq stale lower revision tombstone directly to verify overlay rejects editRevision <= current.
        store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_EDIT,
                msgSeq = seq,
                msgId = "stale_tombstone_rev1",
                senderPeerId = "p_alice",
                senderAccountUsername = "alice@example.com",
                sentAtMs = 4_000L,
                editedAtMs = 4_000L,
                editRevision = 1,
                targetMsgId = targetRec.msgId,
                targetMsgSeq = targetRec.msgSeq,
                editSenderPeerId = "p_alice",
                e2eeVersion = 2,
                e2eeIv = "REPLAY_IV_OLD",
                e2eePayload = "REPLAY_CIPHERTEXT_OLD",
                e2eeAad = "aad_replay"
            )
        })

        // Verify HISTORY_PAGE returns revision 2 (ignoring stale rev 1 replay).
        val page = store.queryHistoryPage(beforeSeq = null, limit = 20)
        val overlaid = page.messages.first { it.msgId == targetRec.msgId }
        assertEquals(2, overlaid.editRevision)
        assertEquals("REV2_CIPHERTEXT_BBBB", overlaid.e2eePayload)
        assertEquals(targetRec.msgSeq, overlaid.msgSeq)

        // Persist archive & Resume Saved Room -> still shows revision 2!
        val metaBeforeDelete = store.persistArchiveToHistoryDir(keepMedia = false)
        val resumedDir = File(tempRoot, "sess_edit_resume").apply { mkdirs() }
        assertTrue(ChatHistorySpillStore.copySavedArchiveIntoSession(historyRoot, "room_edit_purge", resumedDir))
        val resumed = ChatHistorySpillStore(
            roomArchiveId = "room_edit_purge",
            roomTitle = "Edit Spillover",
            sessionRootDir = resumedDir,
            historyRootDir = historyRoot,
            heapCapMb = 500
        )
        val resumedMsg = resumed.queryHistoryPage(beforeSeq = null, limit = 20).messages.first { it.msgId == targetRec.msgId }
        assertEquals(2, resumedMsg.editRevision)
        assertEquals("REV2_CIPHERTEXT_BBBB", resumedMsg.e2eePayload)

        // Hard-delete the edited message -> ZERO occurrences of msgId, tombstones, or ANY ciphertexts remain on disk!
        val del = store.hardDeleteMessage(targetRec.msgId)
        assertNotNull(del)
        assertEquals(metaBeforeDelete.lastSeq, store.currentLastSeq())

        val allFiles = (sessionDir.walkTopDown() + File(historyRoot, "room_edit_purge").walkTopDown())
            .filter { it.isFile }
            .toList()
        for (f in allFiles) {
            val txt = f.readText(Charsets.UTF_8)
            assertFalse(txt.contains(targetRec.msgId), "targetMsgId leaked in ${f.name}")
            assertFalse(txt.contains(rev1Id), "rev1 tombstone id leaked in ${f.name}")
            assertFalse(txt.contains(rev2Id), "rev2 tombstone id leaked in ${f.name}")
            assertFalse(txt.contains("stale_tombstone_rev1"), "stale tombstone id leaked in ${f.name}")
            assertFalse(txt.contains("ORIG_CIPHERTEXT_0001"), "orig ciphertext leaked in ${f.name}")
            assertFalse(txt.contains("REV1_CIPHERTEXT_AAAA"), "rev1 ciphertext leaked in ${f.name}")
            assertFalse(txt.contains("REV2_CIPHERTEXT_BBBB"), "rev2 ciphertext leaked in ${f.name}")
            assertFalse(txt.contains("REPLAY_CIPHERTEXT_OLD"), "replay ciphertext leaked in ${f.name}")
        }

        // Next record continues strictly at lastSeq + 1.
        val afterDel = store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_MESSAGE,
                msgSeq = seq,
                msgId = "msg_after_edit_purge",
                senderPeerId = "p_bob",
                senderAccountUsername = "bob@example.com",
                sentAtMs = 5_000L,
                text = "Fresh"
            )
        })
        assertEquals(metaBeforeDelete.lastSeq + 1L, afterDel.msgSeq)
    }

    @Test
    fun legacyArchiveWithoutKeyCheckIsFlaggedUnrecoverableWithoutCorruptingIndex() {
        val legacyDir = File(historyRoot, "room_legacy_old").apply { mkdirs() }
        val legacySegDir = File(legacyDir, "segments").apply { mkdirs() }
        val indexContent = """{"fileName":"msg_1_1_abc.jsonl","firstSeq":1,"lastSeq":1,"firstTimestampMs":1000,"lastTimestampMs":1000,"senderAccountUsernames":["old@example.com"],"senderPeerIds":["p1"],"byteSize":42,"recordCount":1}""" + "\n"
        val indexFile = File(legacySegDir, "index.jsonl").apply { writeText(indexContent, Charsets.UTF_8) }
        File(legacyDir, "meta.json").writeText(
            """{"roomArchiveId":"room_legacy_old","roomTitle":"Old Room","createdAtMs":1000,"lastSavedAtMs":2000,"lastSeq":1,"totalMessages":1,"keepMedia":false,"segmentCount":1,"diskBytes":42}""",
            Charsets.UTF_8
        )

        val meta = ChatHistorySpillStore.readArchiveMeta(historyRoot, "room_legacy_old")
        assertNotNull(meta)
        assertFalse(meta.hasKeyCheck)
        assertTrue(meta.isLegacyUnrecoverable)
        assertTrue(ChatHistorySpillStore.listSavedArchives(historyRoot).any { it.roomArchiveId == "room_legacy_old" && it.isLegacyUnrecoverable })

        val randomKey = WatchPartyChatCrypto.generateRoomContentKey()
        try {
            assertFalse(WatchPartyChatCrypto.verifyArchiveRoomKey("room_legacy_old", randomKey, meta))
            assertEquals(null, WatchPartyChatCrypto.unlockArchiveRoomKeyWithSecret(WatchPartyChatCrypto.encodeKeyBase64(randomKey), meta))
        } finally {
            WatchPartyChatCrypto.zeroize(randomKey)
        }
        assertEquals(indexContent, indexFile.readText(Charsets.UTF_8))
    }

    @Test
    fun hardDeleteMultiImageMessagePurgesAllMediaIdsAndPreservesLastSeq() {
        val mediaStore = ChatMediaStore(mediaDir = File(sessionDir, "media"), quotaMb = 50)
        val pngBytes = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        )
        val imgs = (1..3).map { idx ->
            mediaStore.storeUpload("batch_$idx.png", pngBytes.inputStream())
        }
        assertTrue(imgs.all { it.hasThumb })

        val store = ChatHistorySpillStore(
            roomArchiveId = "room_multi_purge",
            roomTitle = "Multi Purge Test",
            sessionRootDir = sessionDir,
            historyRootDir = historyRoot,
            heapCapMb = 500,
            spillTriggerBytesOverride = 100_000_000L,
            spillTargetRecordCountOverride = 4,
            runtimeUsedBytesProvider = { 0L }
        )

        store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_MESSAGE,
                msgSeq = seq,
                msgId = "msg_multi_secret",
                senderPeerId = "p_1",
                senderAccountUsername = "alice@example.com",
                sentAtMs = 1_000L,
                text = "MULTI_CAPTION_SECRET",
                attachment = imgs.first(),
                attachments = imgs
            )
        })
        store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_MESSAGE,
                msgSeq = seq,
                msgId = "msg_multi_reply",
                senderPeerId = "p_2",
                senderAccountUsername = "bob@example.com",
                sentAtMs = 1_100L,
                text = "Reply to batch",
                replyToMsgId = "msg_multi_secret",
                replyToDisplayName = "Alice",
                replyToSnippet = "MULTI_CAPTION_SECRET"
            )
        })
        store.flushHotTailToDisk()
        val preMeta = store.persistArchiveToHistoryDir(keepMedia = true, mediaSourceDir = mediaStore.mediaDir)
        val archiveMediaDir = File(historyRoot, "room_multi_purge/media")

        val del = store.hardDeleteMessage("msg_multi_secret")
        assertNotNull(del)
        assertEquals(imgs.map { it.mediaId }.toSet(), del.mediaIds.toSet())
        mediaStore.deleteAllMedia(del.mediaIds, archiveMediaDir = archiveMediaDir)

        val allDiskFiles = (sessionDir.walkTopDown() + File(historyRoot, "room_multi_purge").walkTopDown())
            .filter { it.isFile }
            .toList()
        for (file in allDiskFiles) {
            if (file.name.endsWith(".jsonl") || file.name.endsWith(".json")) {
                val txt = file.readText(Charsets.UTF_8)
                assertFalse(txt.contains("msg_multi_secret"), "msgId leaked in ${file.name}")
                assertFalse(txt.contains("MULTI_CAPTION_SECRET"), "caption leaked in ${file.name}")
                imgs.forEach { a -> assertFalse(txt.contains(a.mediaId), "mediaId ${a.mediaId} leaked in ${file.name}") }
            } else {
                imgs.forEach { a ->
                    assertFalse(file.nameWithoutExtension == a.mediaId, "Leftover file ${file.absolutePath}")
                }
            }
        }

        val page = store.queryHistoryPage(beforeSeq = null, limit = 10)
        assertEquals(1, page.messages.size)
        assertEquals(null, page.messages.first().replyToMsgId)

        val next = store.appendRecord({ seq ->
            ChatMessageRecord(
                recordType = ChatProtocolConstants.RECORD_MESSAGE,
                msgSeq = seq,
                msgId = "msg_after_multi",
                senderPeerId = "p_1",
                senderAccountUsername = "alice@example.com",
                sentAtMs = 2_000L,
                text = "Next"
            )
        })
        assertEquals(preMeta.lastSeq + 1L, next.msgSeq)
    }
}
