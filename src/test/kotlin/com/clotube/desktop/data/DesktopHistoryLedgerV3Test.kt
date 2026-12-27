package com.clotube.desktop.data

import com.clotube.desktop.model.DesktopEpisode
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopHistoryLedgerV3Test {
    private val testEmail = "v3-unit-test-only@example.com"
    private var previousAutoSyncHistory = true

    @BeforeTest
    fun setUp() {
        previousAutoSyncHistory = DesktopAppSettings.state.autoSyncHistory
        DesktopAppSettings.update(persist = false) { copy(autoSyncHistory = false) }
        DesktopWatchHistorySync.onAutoSyncToggled(false)
        DesktopHistoryLedgerDiskStore.delete(testEmail)
        DesktopWatchHistoryManager.bindProfile(testEmail)
        DesktopWatchHistoryManager.clearInMemory(testEmail)
    }

    @AfterTest
    fun tearDown() {
        try {
            assertFalse(
                DesktopWatchHistorySync.hasActiveUpload(),
                "Expected no background history upload to remain active after teardown"
            )
            DesktopWatchHistoryManager.clearInMemory(testEmail)
            DesktopContinueWatchingSnapshotStore.clearMemoryForProfileSwitch(testEmail)
            DesktopHistoryLedgerDiskStore.delete(testEmail)
            runCatching {
                DesktopProfileManager.getProfileDir(testEmail).deleteRecursively()
            }
        } finally {
            DesktopAppSettings.update(persist = false) { copy(autoSyncHistory = previousAutoSyncHistory) }
        }
    }

    @Test
    fun gzipRoundTripAndAutoDecodeSupportThousandEpisodesCompactly() {
        val baseTs = 1_766_500_000_000L
        val items = LinkedHashMap<String, HistoryRecordV3>()
        for (i in 1..1000) {
            items["1DriveFileIdPaddingString_${i.toString().padStart(5, '0')}"] = HistoryRecordV3(
                p = 2_400_000L,
                d = 2_400_000L,
                w = true,
                ts = baseTs + i * 1000L,
                sid = "series_homeland_${i / 12}",
                sn = (i % 8) + 1,
                en = (i % 12) + 1,
                t = "Episode $i",
                pc = 1,
                dev = "d_test0001"
            )
        }
        val payload = HistoryLedgerPayloadV3(updatedAt = baseTs + 1_000_000L, items = items)
        val gzipped = DesktopHistoryLedgerV3.encodeGzip(payload)
        assertTrue(DesktopHistoryLedgerV3.isGzip(gzipped))
        assertTrue(
            gzipped.size < 45 * 1024,
            "Expected 1,000 episodes gzipped < 45 KB, got ${gzipped.size} bytes"
        )

        val decodedGzip = DesktopHistoryLedgerV3.decodeAuto(gzipped)
        assertEquals(1000, decodedGzip.items.size)
        assertFalse(payload.differsFrom(decodedGzip))

        val decodedPlain = DesktopHistoryLedgerV3.decodeAuto(payload.toJsonString().toByteArray(Charsets.UTF_8))
        assertEquals(1000, decodedPlain.items.size)
        assertFalse(payload.differsFrom(decodedPlain))
    }

    @Test
    fun concurrentEditsAcrossDesktopAndAndroidMergeWithoutDataLoss() {
        val baseTs = 1_766_500_000_000L
        val desktop = HistoryLedgerPayloadV3(
            items = mapOf(
                "homeland_s1e1" to HistoryRecordV3(
                    p = 2_800_000L, d = 2_800_000L, w = true, ts = baseTs + 1_000L,
                    sid = "homeland", sn = 1, en = 1, t = "Pilot", pc = 1, dev = "d_desktop"
                ),
                "show_a_e1" to HistoryRecordV3(
                    p = 900_000L, d = 2_400_000L, w = false, ts = baseTs + 5_000L,
                    sid = "show_a", sn = 1, en = 1, t = "Show A Ep 1", dev = "d_desktop"
                )
            )
        )
        val android = HistoryLedgerPayloadV3(
            items = mapOf(
                "homeland_s1e1" to HistoryRecordV3(
                    p = 2_800_000L, d = 2_800_000L, w = true, ts = baseTs + 2_000L,
                    dev = "a_android" // missing metadata, should inherit from desktop loser
                ),
                "show_b_e1" to HistoryRecordV3(
                    p = 1_200_000L, d = 3_000_000L, w = false, ts = baseTs + 6_000L,
                    sid = "show_b", sn = 1, en = 1, t = "Show B Ep 1", dev = "a_android"
                )
            )
        )

        val merged1 = DesktopHistoryLedgerV3.mergeLedgers(desktop, android)
        val merged2 = DesktopHistoryLedgerV3.mergeLedgers(android, desktop)

        assertFalse(merged1.differsFrom(merged2), "CRDT merge must be commutative")
        assertEquals(3, merged1.items.size)
        assertTrue(merged1.items["homeland_s1e1"]!!.isWatchedEffective)
        assertEquals("homeland", merged1.items["homeland_s1e1"]!!.sid)
        assertEquals("Pilot", merged1.items["homeland_s1e1"]!!.t)
        assertEquals(900_000L, merged1.items["show_a_e1"]!!.p)
        assertEquals(1_200_000L, merged1.items["show_b_e1"]!!.p)
    }

    @Test
    fun sameTimestampTieBreakPrefersTombstoneThenDeviceId() {
        val ts = 1_766_500_000_000L
        val alive = HistoryRecordV3(w = true, ts = ts, del = false, dev = "z_device")
        val deleted = HistoryRecordV3(w = false, ts = ts, del = true, dev = "a_device")

        val merged = DesktopHistoryLedgerV3.mergeRecords(alive, deleted)
        assertTrue(merged.del)
        assertFalse(merged.isWatchedEffective)

        val devA = HistoryRecordV3(p = 100L, d = 1000L, ts = ts, dev = "a_dev")
        val devB = HistoryRecordV3(p = 200L, d = 1000L, ts = ts, dev = "b_dev")
        assertEquals(200L, DesktopHistoryLedgerV3.mergeRecords(devA, devB).p)
    }

    @Test
    fun clearedAtWatermarkSuppressesOldHistoryAndPreservesNewerWatches() {
        val baseTs = 1_766_500_000_000L
        val local = HistoryLedgerPayloadV3(
            clearedAt = baseTs + 5_000L,
            items = mapOf(
                "new_ep" to HistoryRecordV3(w = true, ts = baseTs + 6_000L, sid = "s2", sn = 1, en = 1, dev = "d_1")
            )
        )
        val staleRemote = HistoryLedgerPayloadV3(
            clearedAt = 0L,
            items = mapOf(
                "old_ep" to HistoryRecordV3(w = true, ts = baseTs + 4_000L, sid = "s1", sn = 1, en = 1, dev = "a_1"),
                "exact_ep" to HistoryRecordV3(w = true, ts = baseTs + 5_000L, sid = "s1", sn = 1, en = 2, dev = "a_1")
            )
        )

        val merged = DesktopHistoryLedgerV3.mergeLedgers(local, staleRemote)
        assertEquals(baseTs + 5_000L, merged.clearedAt)
        assertNull(merged.items["old_ep"])
        assertNull(merged.items["exact_ep"])
        assertNotNull(merged.items["new_ep"])
    }

    @Test
    fun losslessV2ToV3MigrationPreservesHomelandActiveAndArchivedEpisodes() {
        val baseTs = 1_766_500_000_000L
        val activeEntries = mapOf(
            "homeland_s2e1_timestamp" to DesktopTypedEntry("long", baseTs + 10_000L),
            "homeland_s2e1_pos" to DesktopTypedEntry("long", 1_500_000L),
            "homeland_s2e1_dur" to DesktopTypedEntry("long", 3_000_000L),
            "homeland_s2e1_is_watched" to DesktopTypedEntry("boolean", false),
            "homeland_s2e1_series_id" to DesktopTypedEntry("string", "homeland"),
            "homeland_s2e1_season_num" to DesktopTypedEntry("int", 2),
            "homeland_s2e1_episode_num" to DesktopTypedEntry("int", 1),
            "homeland_s2e1_title" to DesktopTypedEntry("string", "The Smile")
        )
        val archiveItems = (1..12).associate { ep ->
            val id = "homeland_s1e$ep"
            id to DesktopArchivedHistoryEntry(
                id = id, title = "S1 Ep $ep", positionMs = 3_000_000L, durationMs = 3_000_000L,
                timestamp = baseTs + ep * 100L, isWatched = true,
                seriesId = "homeland", seasonNumber = 1, episodeNumber = ep
            )
        }
        val migrated = DesktopHistoryLedgerV3.fromV2Sources(
            activeEntries = activeEntries,
            archiveIds = archiveItems.keys + "legacy_watched_only_id",
            archiveItems = archiveItems,
            fallbackDeviceId = "d_mig"
        )

        assertEquals(14, migrated.items.size)
        for (ep in 1..12) {
            assertTrue(migrated.items["homeland_s1e$ep"]!!.isWatchedEffective)
        }
        assertTrue(migrated.items["legacy_watched_only_id"]!!.isWatchedEffective)
        val resume = DesktopHistoryLedgerV3.resolveSeriesResume(migrated.items, "homeland")
        assertNotNull(resume)
        assertEquals("homeland_s2e1", resume.first)
        assertEquals(1_500_000L, resume.second.p)
    }

    @Test
    fun mergeRecordsIsAssociativeForInheritedMetadataAndWatchedState() {
        val a = HistoryRecordV3(p = 0L, d = 1_000L, w = false, ts = 1_766_500_001_000L, dev = "a_dev")
        val b = HistoryRecordV3(p = 950L, d = 0L, w = false, ts = 1_766_500_003_000L, dev = "b_dev")
        val c = HistoryRecordV3(p = 0L, d = 2_000L, w = false, ts = 1_766_500_002_000L, dev = "c_dev")

        val abThenC = DesktopHistoryLedgerV3.mergeRecords(
            DesktopHistoryLedgerV3.mergeRecords(a, b),
            c
        )
        val aThenBc = DesktopHistoryLedgerV3.mergeRecords(
            a,
            DesktopHistoryLedgerV3.mergeRecords(b, c)
        )

        assertEquals(2_000L, abThenC.d)
        assertEquals(2_000L, aThenBc.d)
        assertFalse(abThenC.isWatchedEffective)
        assertFalse(aThenBc.isWatchedEffective)
        assertTrue(abThenC.semanticallyEquals(aThenBc))

        // Verify JSON round-trip preserves inherited metadata provenance and merge associativity
        val roundTrippedAb = DesktopHistoryLedgerV3.decodeAuto(
            DesktopHistoryLedgerV3.encodeGzip(HistoryLedgerPayloadV3(items = mapOf("ep" to DesktopHistoryLedgerV3.mergeRecords(a, b))))
        ).items["ep"]!!
        val roundTrippedThenC = DesktopHistoryLedgerV3.mergeRecords(roundTrippedAb, c)
        assertTrue(roundTrippedThenC.semanticallyEquals(aThenBc))
        assertFalse(roundTrippedThenC.isWatchedEffective)

        // Tombstones must also suppress older metadata consistently regardless of merge order
        val deleted = HistoryRecordV3(del = true, ts = 1_766_500_002_000L, dev = "d_del")
        val postDeleteNoDur = HistoryRecordV3(p = 950L, d = 0L, w = false, ts = 1_766_500_003_000L, dev = "d_new")
        val adThenN = DesktopHistoryLedgerV3.mergeRecords(
            DesktopHistoryLedgerV3.mergeRecords(a, deleted),
            postDeleteNoDur
        )
        val aThenDn = DesktopHistoryLedgerV3.mergeRecords(
            a,
            DesktopHistoryLedgerV3.mergeRecords(deleted, postDeleteNoDur)
        )
        assertEquals(0L, adThenN.d)
        assertEquals(0L, aThenDn.d)
        assertFalse(adThenN.isWatchedEffective)
        assertFalse(aThenDn.isWatchedEffective)
        assertTrue(adThenN.semanticallyEquals(aThenDn))
    }

    @Test
    fun staleProfileSessionGenerationRejectsApplyAcknowledgeAndPersist() {
        val baseTs = 1_766_500_000_000L
        val sessionGenA = DesktopWatchHistoryManager.getProfileSessionGeneration()
        val staleLedger = HistoryLedgerPayloadV3(
            items = mapOf(
                "ep_profile_a" to HistoryRecordV3(
                    p = 1_000L, d = 2_000L, w = true, ts = baseTs + 1_000L,
                    sid = "show_a", sn = 1, en = 1, t = "A Ep 1", dev = "d_a"
                )
            )
        )
        assertTrue(
            DesktopWatchHistoryManager.applyMergedLedgerV3(
                email = testEmail,
                ledger = staleLedger,
                expectedProfileSessionGeneration = sessionGenA,
                markDirty = true,
                persistNow = true
            )
        )
        val genA = DesktopWatchHistoryManager.getLedgerGeneration()

        // Switch to a different profile session
        val otherEmail = "v3-unit-test-other@example.com"
        try {
            DesktopWatchHistoryManager.bindProfile(otherEmail)
            DesktopWatchHistoryManager.clearInMemory(otherEmail)
            val otherDirtyGen = DesktopWatchHistoryManager.markLedgerDirty()

            assertFalse(
                DesktopWatchHistoryManager.applyMergedLedgerV3(
                    email = testEmail,
                    ledger = staleLedger,
                    expectedProfileSessionGeneration = sessionGenA,
                    markDirty = false,
                    persistNow = true
                )
            )
            assertFalse(
                DesktopWatchHistoryManager.markLedgerUploaded(
                    email = testEmail,
                    uploadedGeneration = maxOf(genA, otherDirtyGen),
                    expectedProfileSessionGeneration = sessionGenA
                )
            )
            assertFalse(
                DesktopWatchHistoryManager.persistLedgerNow(
                    email = testEmail,
                    expectedProfileSessionGeneration = sessionGenA
                )
            )

            assertFalse(DesktopWatchHistoryManager.isEpisodeWatched(otherEmail, "ep_profile_a"))
            assertTrue(DesktopWatchHistoryManager.isLedgerDirty())
            assertNull(DesktopHistoryLedgerDiskStore.load(otherEmail))
        } finally {
            DesktopWatchHistoryManager.clearInMemory(otherEmail)
            DesktopHistoryLedgerDiskStore.delete(otherEmail)
            runCatching { DesktopProfileManager.getProfileDir(otherEmail).deleteRecursively() }
            DesktopWatchHistoryManager.bindProfile(testEmail)
            DesktopWatchHistoryManager.clearInMemory(testEmail)
        }
    }

    @Test
    fun mergeAndApplyPreservesNewerLocalMutationAndKeepsPostMergeMutationDirty() {
        val baseTs = 1_766_500_000_000L
        val sessionGen = DesktopWatchHistoryManager.getProfileSessionGeneration()

        // Local mutation recorded while a remote fetch is conceptually in flight
        val localEp = DesktopEpisode(
            id = "ep_local_new",
            seriesId = "show_local",
            seriesTitle = "Show Local",
            seasonNumber = 1,
            episodeNumber = 1,
            title = "Local New",
            durationMs = 2_400_000L
        )
        DesktopWatchHistoryManager.setSeasonEpisodesWatched(
            email = testEmail,
            episodes = listOf(localEp),
            isWatched = true,
            seriesId = "show_local"
        )

        val remoteLedger = HistoryLedgerPayloadV3(
            items = mapOf(
                "ep_remote" to HistoryRecordV3(
                    p = 2_000_000L, d = 2_000_000L, w = true, ts = baseTs + 2_000L,
                    sid = "show_remote", sn = 1, en = 1, t = "Remote Ep", dev = "a_android"
                )
            )
        )

        val mergeResult = DesktopWatchHistoryManager.mergeAndApplyLedgerV3(
            email = testEmail,
            remoteLedger = remoteLedger,
            expectedProfileSessionGeneration = sessionGen,
            persistIfChanged = true
        )
        assertNotNull(mergeResult)
        assertTrue(mergeResult.changedLocal)
        assertTrue(mergeResult.merged.items.containsKey("ep_local_new"))
        assertTrue(mergeResult.merged.items.containsKey("ep_remote"))

        // Mutation made after the merged snapshot must remain dirty when genAtMerge is acknowledged
        val postMergeEp = localEp.copy(id = "ep_post_merge", episodeNumber = 2, title = "Post Merge")
        DesktopWatchHistoryManager.setSeasonEpisodesWatched(
            email = testEmail,
            episodes = listOf(postMergeEp),
            isWatched = true,
            seriesId = "show_local"
        )
        assertTrue(
            DesktopWatchHistoryManager.markLedgerUploaded(
                email = testEmail,
                uploadedGeneration = mergeResult.genAtMerge,
                expectedProfileSessionGeneration = sessionGen
            )
        )
        assertTrue(DesktopWatchHistoryManager.isLedgerDirty())

        // Reload from disk to verify persisted envelope retained dirty=true and all three episodes
        DesktopWatchHistoryManager.clearInMemory(testEmail)
        DesktopWatchHistoryManager.ensureLedgerLoaded(testEmail)
        assertTrue(DesktopWatchHistoryManager.isLedgerDirty())
        assertTrue(DesktopWatchHistoryManager.isEpisodeWatched(testEmail, "ep_local_new"))
        assertTrue(DesktopWatchHistoryManager.isEpisodeWatched(testEmail, "ep_remote"))
        assertTrue(DesktopWatchHistoryManager.isEpisodeWatched(testEmail, "ep_post_merge"))
    }

    @Test
    fun managerPersistsOver70EpisodesLocallyWithoutEvictionAcrossRestart() {
        assertFalse(DesktopWatchHistorySync.isCloudHistorySyncEnabled())
        val episodes = (1..75).map { i ->
            DesktopEpisode(
                id = "homeland_ep_$i",
                seriesId = "homeland",
                seriesTitle = "Homeland",
                seasonNumber = ((i - 1) / 12) + 1,
                episodeNumber = ((i - 1) % 12) + 1,
                title = "Episode $i",
                durationMs = 3_000_000L
            )
        }
        DesktopWatchHistoryManager.setSeasonEpisodesWatched(
            email = testEmail,
            episodes = episodes,
            isWatched = true,
            seriesId = "homeland"
        )
        assertFalse(DesktopWatchHistorySync.hasActiveUpload())

        // Simulate full process restart: clear RAM and reload purely from history_v3_ledger.json
        DesktopWatchHistoryManager.clearInMemory(testEmail)
        DesktopWatchHistoryManager.ensureLedgerLoaded(testEmail)

        assertEquals(75, DesktopWatchHistoryManager.getWatchedEpisodeIds(testEmail).size)
        assertTrue(DesktopWatchHistoryManager.isEpisodeWatched(testEmail, "homeland_ep_1"))
        assertTrue(DesktopWatchHistoryManager.isEpisodeWatched(testEmail, "homeland_ep_75"))
    }
}
