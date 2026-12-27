package com.clotube.desktop.data

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WatchHistoryArchiveRegressionTest {

    @BeforeTest
    fun setUp() {
        DesktopWatchHistoryManager.bindProfile("archive-test-a@example.com")
        DesktopWatchHistoryManager.clearInMemory()
    }

    @AfterTest
    fun tearDown() {
        DesktopWatchHistoryManager.bindProfile("archive-test-b@example.com")
        DesktopWatchHistoryManager.clearInMemory()
    }

    @Test
    fun episodesEvictedPastActiveWindowSurviveRestartViaDirtyArchive() {
        // Simulate watching Homeland S1E1..S2E1 (15 episodes) followed by 50 newer items (total 65 > MAX_ACTIVE_WINDOW=50)
        val baseTs = 1_766_500_000_000L
        DesktopWatchHistoryManager.updateEntries {
            for (idx in 1..65) {
                val id = if (idx <= 15) "homeland_ep_$idx" else "newer_item_$idx"
                val sid = if (idx <= 15) "series_homeland" else "series_other"
                val sNum = if (idx <= 12) 1 else 2
                val eNum = if (idx <= 12) idx else (idx - 12)
                this["${id}_title"] = DesktopTypedEntry("string", "Episode $idx")
                this["${id}_pos"] = DesktopTypedEntry("long", 3_000_000L)
                this["${id}_dur"] = DesktopTypedEntry("long", 3_000_000L)
                this["${id}_fraction"] = DesktopTypedEntry("float", 1.0f)
                this["${id}_timestamp"] = DesktopTypedEntry("long", baseTs + idx * 1000L)
                this["${id}_is_watched"] = DesktopTypedEntry("boolean", true)
                this["${id}_is_series"] = DesktopTypedEntry("boolean", true)
                this["${id}_series_id"] = DesktopTypedEntry("string", sid)
                this["${id}_season_num"] = DesktopTypedEntry("int", sNum)
                this["${id}_episode_num"] = DesktopTypedEntry("int", eNum)
            }
            this["global_latest_timestamp"] = DesktopTypedEntry("long", baseTs + 65_000L)
        }

        // Phase 2 V3: No 50-item active-window eviction occurs during updateEntries.
        assertEquals(65, DesktopWatchHistoryManager.getWatchedEpisodeIds().size)

        val genBeforeUpload = DesktopWatchHistoryManager.getArchiveGeneration()
        val activeSnap = DesktopWatchHistoryManager.snapshotEntries()
        val builtActive = DesktopWatchHistorySync.buildActiveSyncPayload(activeSnap)
        val (mergedIds, mergedItems) = DesktopWatchHistorySync.mergeArchiveState(
            remoteParsed = DesktopWatchHistorySync.ParsedArchiveSync(emptySet(), emptyMap(), 0L),
            localArchivedItems = DesktopWatchHistoryManager.snapshotArchivedItems(),
            localArchivedIds = DesktopWatchHistoryManager.snapshotArchivedIds(),
            activeSnapshot = activeSnap,
            overflowItems = builtActive.overflowItems,
            overflowWatchedIds = builtActive.overflowWatchedIds,
            pendingArchiveDeletes = emptySet()
        )
        val archiveJson = DesktopWatchHistorySync.buildArchiveJsonString(mergedIds, mergedItems)
        DesktopWatchHistoryManager.markArchiveUploaded(genBeforeUpload)
        assertFalse(DesktopWatchHistoryManager.isArchiveDirty())

        // Simulate cold restart: clear RAM and re-hydrate purely from serialized Drive payloads
        DesktopWatchHistoryManager.clearInMemory()
        val parsedActive = DesktopWatchHistorySync.parseActiveSyncJson(builtActive.json)
        val parsedArchive = DesktopWatchHistorySync.parseArchiveJson(archiveJson)
        DesktopWatchHistoryManager.replaceAllFromDrive(
            activeEntries = parsedActive.entries,
            archiveIds = parsedArchive.watchedIds,
            archiveMetadata = parsedArchive.items,
            remoteLatestTs = maxOf(parsedActive.latestTimestampMs, parsedArchive.latestItemTimestampMs)
        )

        for (idx in 1..15) {
            assertTrue(
                DesktopWatchHistoryManager.isEpisodeWatched("homeland_ep_$idx"),
                "Expected homeland_ep_$idx to remain watched after restart"
            )
        }
        assertEquals(65, DesktopWatchHistoryManager.getWatchedEpisodeIds().size)
    }

    @Test
    fun concurrentEvictionDuringUploadKeepsArchiveDirty() {
        val gen1 = DesktopWatchHistoryManager.markArchiveDirty()
        assertTrue(DesktopWatchHistoryManager.isArchiveDirty())

        // Another dirty mutation occurs before in-flight upload finishes
        DesktopWatchHistoryManager.markArchiveDirty()

        // Finishing the older snapshot upload must NOT clear the newer dirty generation
        DesktopWatchHistoryManager.markArchiveUploaded(gen1)
        assertTrue(DesktopWatchHistoryManager.isArchiveDirty())

        val latestGen = DesktopWatchHistoryManager.getArchiveGeneration()
        DesktopWatchHistoryManager.markArchiveUploaded(latestGen)
        assertFalse(DesktopWatchHistoryManager.isArchiveDirty())
    }

    @Test
    fun activePayloadByteCapOverflowRoutesItemsToArchiveWithoutLoss() {
        val baseTs = 1_766_500_000_000L
        val entries = mutableMapOf<String, DesktopTypedEntry>()
        for (idx in 1..12) {
            val id = "overflow_ep_$idx"
            entries["${id}_title"] = DesktopTypedEntry("string", "A Very Long Episode Title Number $idx For Byte Cap Testing")
            entries["${id}_pos"] = DesktopTypedEntry("long", 1_800_000L)
            entries["${id}_dur"] = DesktopTypedEntry("long", 2_400_000L)
            entries["${id}_fraction"] = DesktopTypedEntry("float", 1.0f)
            entries["${id}_timestamp"] = DesktopTypedEntry("long", baseTs + idx * 1000L)
            entries["${id}_is_watched"] = DesktopTypedEntry("boolean", true)
            entries["${id}_is_series"] = DesktopTypedEntry("boolean", true)
            entries["${id}_series_id"] = DesktopTypedEntry("string", "series_homeland")
            entries["${id}_season_num"] = DesktopTypedEntry("int", 1)
            entries["${id}_episode_num"] = DesktopTypedEntry("int", idx)
        }

        // Tight cap forces older entries to spill out of activeArr
        val builtActive = DesktopWatchHistorySync.buildActiveSyncPayload(entries, maxPayloadBytes = 420)
        assertTrue(builtActive.activeIds.isNotEmpty())
        assertTrue(builtActive.overflowItems.isNotEmpty())
        assertEquals(12, builtActive.activeIds.size + builtActive.overflowItems.size)

        val (mergedIds, mergedItems) = DesktopWatchHistorySync.mergeArchiveState(
            remoteParsed = DesktopWatchHistorySync.ParsedArchiveSync(emptySet(), emptyMap(), 0L),
            localArchivedItems = emptyMap(),
            localArchivedIds = emptySet(),
            activeSnapshot = entries,
            overflowItems = builtActive.overflowItems,
            overflowWatchedIds = builtActive.overflowWatchedIds,
            pendingArchiveDeletes = emptySet()
        )
        assertEquals(12, mergedIds.size)
        val oldestOverflow = builtActive.overflowItems.minByOrNull { it.timestamp }!!
        assertEquals("series_homeland", mergedItems[oldestOverflow.id]?.seriesId)
        assertEquals(1, mergedItems[oldestOverflow.id]?.seasonNumber)
        assertEquals(oldestOverflow.episodeNumber, mergedItems[oldestOverflow.id]?.episodeNumber)
    }

    @Test
    fun pendingDeletesPreventResurrectionFromRemoteArchiveAndAcknowledgeByGeneration() {
        val remoteItem = DesktopArchivedHistoryEntry(
            id = "ep_removed",
            title = "Removed Ep",
            positionMs = 2_400_000L,
            durationMs = 2_400_000L,
            timestamp = 1_766_500_001_000L,
            isWatched = true,
            seriesId = "series_homeland",
            seasonNumber = 1,
            episodeNumber = 1
        )
        val keptItem = remoteItem.copy(id = "ep_kept", episodeNumber = 2)
        val remoteParsed = DesktopWatchHistorySync.ParsedArchiveSync(
            watchedIds = setOf("ep_removed", "ep_kept"),
            items = mapOf("ep_removed" to remoteItem, "ep_kept" to keptItem),
            latestTimestampMs = remoteItem.timestamp,
            latestItemTimestampMs = remoteItem.timestamp
        )

        DesktopWatchHistoryManager.recordPendingArchiveDelete("ep_removed")
        val genSnap = DesktopWatchHistoryManager.getArchiveGeneration()
        val deleteSnap = DesktopWatchHistoryManager.snapshotPendingArchiveDeletes()

        val (mergedIds, mergedItems) = DesktopWatchHistorySync.mergeArchiveState(
            remoteParsed = remoteParsed,
            localArchivedItems = emptyMap(),
            localArchivedIds = emptySet(),
            activeSnapshot = emptyMap(),
            overflowItems = emptyList(),
            overflowWatchedIds = emptySet(),
            pendingArchiveDeletes = deleteSnap.keys
        )

        assertFalse("ep_removed" in mergedIds)
        assertFalse("ep_removed" in mergedItems)
        assertTrue("ep_kept" in mergedIds)

        // Simulate a newer delete of ep_removed before upload completes: old snapshot must not clear it
        DesktopWatchHistoryManager.recordPendingArchiveDelete("ep_removed")
        DesktopWatchHistoryManager.markArchiveUploaded(genSnap, deleteSnap)
        assertTrue("ep_removed" in DesktopWatchHistoryManager.snapshotPendingArchiveDeletes())
    }

    @Test
    fun mergeArchiveFromDriveHydratesPartialRamWithoutOverwritingActiveState() {
        val baseTs = 1_766_500_000_000L
        DesktopWatchHistoryManager.updateEntries {
            this["ep_active_timestamp"] = DesktopTypedEntry("long", baseTs + 5000L)
            this["ep_active_is_watched"] = DesktopTypedEntry("boolean", false)
        }

        val remoteMeta = mapOf(
            "ep_active" to DesktopArchivedHistoryEntry("ep_active", "Active", 1000L, 2000L, baseTs, true),
            "ep_arch" to DesktopArchivedHistoryEntry("ep_arch", "Archived", 2000L, 2000L, baseTs, true, "series_homeland", 1, 3)
        )
        val changed = DesktopWatchHistoryManager.mergeArchiveFromDrive(
            archiveIds = setOf("ep_active", "ep_arch"),
            archiveMetadata = remoteMeta
        )

        assertTrue(changed)
        assertFalse(DesktopWatchHistoryManager.isEpisodeWatched("ep_active"))
        assertTrue(DesktopWatchHistoryManager.isEpisodeWatched("ep_arch"))
    }

    @Test
    fun parseArchiveJsonUsesItemTimestampsOverInflatedRootUpdatedAt() {
        val inflatedRootTs = 1_799_999_999_000L
        val realItemTs = 1_766_500_000_000L
        val json = """
            {
              "v": 2,
              "updatedAt": $inflatedRootTs,
              "watchedIds": ["ep_1"],
              "items": [
                {"id":"ep_1","t":"Pilot","p":2400000,"d":2400000,"ts":$realItemTs,"w":true,"sid":"homeland","sn":1,"en":1}
              ]
            }
        """.trimIndent()

        val parsed = DesktopWatchHistorySync.parseArchiveJson(json)
        assertEquals(realItemTs, parsed.latestItemTimestampMs)
        assertEquals(realItemTs, parsed.latestTimestampMs)
    }

    @Test
    fun mergeParsedArchivesUnionsDuplicateFilesByLatestTimestamp() {
        val older = DesktopWatchHistorySync.ParsedArchiveSync(
            watchedIds = setOf("ep_1", "ep_2"),
            items = mapOf(
                "ep_1" to DesktopArchivedHistoryEntry("ep_1", "Old 1", 1000L, 2000L, 1_766_500_001_000L, true),
                "ep_2" to DesktopArchivedHistoryEntry("ep_2", "Old 2", 2000L, 2000L, 1_766_500_002_000L, true)
            ),
            latestTimestampMs = 1_766_500_002_000L,
            latestItemTimestampMs = 1_766_500_002_000L
        )
        val newer = DesktopWatchHistorySync.ParsedArchiveSync(
            watchedIds = setOf("ep_3"),
            items = mapOf(
                "ep_2" to DesktopArchivedHistoryEntry("ep_2", "New 2", 0L, 2000L, 1_766_500_009_000L, false),
                "ep_3" to DesktopArchivedHistoryEntry("ep_3", "New 3", 2000L, 2000L, 1_766_500_005_000L, true)
            ),
            latestTimestampMs = 1_766_500_009_000L,
            latestItemTimestampMs = 1_766_500_009_000L
        )

        val merged = DesktopWatchHistorySync.mergeParsedArchives(listOf(older, newer))
        assertTrue("ep_1" in merged.watchedIds)
        assertFalse("ep_2" in merged.watchedIds)
        assertTrue("ep_3" in merged.watchedIds)
        assertEquals(1_766_500_009_000L, merged.latestItemTimestampMs)
    }
}
