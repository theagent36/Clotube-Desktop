package com.clotube.desktop.data

import androidx.compose.runtime.mutableIntStateOf
import com.clotube.desktop.image.ArtworkProvenance
import com.clotube.desktop.image.DesktopCanonicalImageCache
import com.clotube.desktop.model.DesktopEpisode
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.ui.state.HeroSlotStateMachine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class DesktopContinueWatchingItem(
    val mediaId: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String,
    val fallbackThumbnailUrl: String = "",
    val positionMs: Long,
    val durationMs: Long,
    val progressFraction: Float,
    val isSeries: Boolean,
    val seriesId: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val episodeTitle: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

typealias DesktopWatchHistoryItem = DesktopContinueWatchingItem

data class SeriesResumeState(
    val seriesId: String,
    val lastEpisodeId: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val positionMs: Long,
    val durationMs: Long,
    val lastWatchedTimestamp: Long
)

data class DesktopTypedEntry(
    val type: String,
    val value: Any
)

data class DesktopArchivedHistoryEntry(
    val id: String,
    val title: String,
    val positionMs: Long,
    val durationMs: Long,
    val timestamp: Long,
    val isWatched: Boolean,
    val seriesId: String? = null,
    val seasonNumber: Int = 0,
    val episodeNumber: Int = 0
)

/**
 * Watch history state holder backed by the persistent profile-scoped V3 CRDT LWW ledger
 * (`history_v3_ledger.json`) with zero 50-item eviction window, paired with Layer 1
 * `cw_hero_snapshot.json` and Layer 2 `HeroSlotStateMachine`.
 *
 * Legacy `volatileEntries` / `archivedItems` / `archivedWatchedIds` maps remain populated
 * in RAM as read-through projections so existing UI/Watchlist callers stay compatible without
 * ever evicting watched or in-progress episodes.
 */
object DesktopWatchHistoryManager {
    private val stateLock = Any()
    private val ledgerPersistLock = Any()
    private val profileSessionGeneration = AtomicLong(0L)
    private val v3Items = ConcurrentHashMap<String, HistoryRecordV3>()
    private val clearedAtMs = AtomicLong(0L)
    private val lastIssuedTsMs = AtomicLong(0L)
    private val ledgerDiskScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile
    private var debouncedLedgerDiskSaveJob: Job? = null
    @Volatile
    private var localDeviceId: String = DesktopHistoryLedgerV3.generateDeviceId("d")
    @Volatile
    private var loadedLedgerProfileSanitized: String = ""

    private data class LedgerPersistSnapshot(
        val email: String,
        val deviceId: String,
        val dirty: Boolean,
        val ledger: HistoryLedgerPayloadV3
    )

    data class MergedLedgerApplyResultV3(
        val localBefore: HistoryLedgerPayloadV3,
        val merged: HistoryLedgerPayloadV3,
        val genAtMerge: Long,
        val wasDirty: Boolean,
        val changedLocal: Boolean
    )

    private val volatileEntries = ConcurrentHashMap<String, DesktopTypedEntry>()
    private val archivedWatchedIds = ConcurrentHashMap.newKeySet<String>()
    private val archivedItems = ConcurrentHashMap<String, DesktopArchivedHistoryEntry>()
    private val archiveGeneration = AtomicLong(0L)
    private val lastUploadedArchiveGeneration = AtomicLong(0L)
    private val pendingArchiveDeletes = ConcurrentHashMap<String, Long>()

    private fun nextMutationTimestampMs(): Long {
        val base = maxOf(System.currentTimeMillis(), clearedAtMs.get() + 1L)
        return lastIssuedTsMs.updateAndGet { prev -> maxOf(base, prev + 1L) }
    }

    fun getLocalDeviceId(): String = localDeviceId

    fun getClearedAtMs(): Long = clearedAtMs.get()

    fun getArchiveGeneration(): Long = archiveGeneration.get()

    fun getLedgerGeneration(): Long = getArchiveGeneration()

    fun getProfileSessionGeneration(): Long = profileSessionGeneration.get()

    private fun isLedgerDirtyLocked(): Boolean = archiveGeneration.get() > lastUploadedArchiveGeneration.get()

    fun isArchiveDirty(): Boolean = synchronized(stateLock) { isLedgerDirtyLocked() }

    fun isLedgerDirty(): Boolean = isArchiveDirty()

    private fun markArchiveDirtyLocked(): Long = archiveGeneration.incrementAndGet()

    fun markArchiveDirty(): Long = synchronized(stateLock) { markArchiveDirtyLocked() }

    fun markLedgerDirty(): Long = markArchiveDirty()

    fun recordPendingArchiveDelete(mediaId: String) {
        if (mediaId.isBlank()) return
        synchronized(stateLock) {
            val gen = markArchiveDirtyLocked()
            pendingArchiveDeletes[mediaId] = gen
        }
    }

    fun clearPendingArchiveDelete(mediaId: String) {
        if (mediaId.isBlank()) return
        pendingArchiveDeletes.remove(mediaId)
    }

    fun snapshotPendingArchiveDeletes(): Map<String, Long> = HashMap(pendingArchiveDeletes)

    private fun markArchiveUploadedLocked(
        uploadedGeneration: Long,
        acknowledgedDeletes: Map<String, Long> = emptyMap()
    ) {
        lastUploadedArchiveGeneration.updateAndGet { current -> maxOf(current, uploadedGeneration) }
        for ((id, gen) in acknowledgedDeletes) {
            pendingArchiveDeletes.remove(id, gen)
        }
    }

    fun markArchiveUploaded(uploadedGeneration: Long, acknowledgedDeletes: Map<String, Long> = emptyMap()) {
        synchronized(stateLock) {
            markArchiveUploadedLocked(uploadedGeneration, acknowledgedDeletes)
        }
    }

    fun markLedgerUploaded(
        email: String,
        uploadedGeneration: Long,
        expectedProfileSessionGeneration: Long
    ): Boolean {
        val effectiveEmail = synchronized(stateLock) {
            if (profileSessionGeneration.get() != expectedProfileSessionGeneration) {
                return@synchronized null
            }
            val resolved = resolveEffectiveEmail(email)
            if (resolved.isNotBlank() && !matchesActiveProfileLocked(resolved)) {
                return@synchronized null
            }
            markArchiveUploadedLocked(uploadedGeneration)
            resolved
        } ?: return false

        if (effectiveEmail.isNotBlank()) {
            persistLedgerNow(
                email = effectiveEmail,
                expectedProfileSessionGeneration = expectedProfileSessionGeneration
            )
        }
        return true
    }

    private fun snapshotLedgerV3Locked(): HistoryLedgerPayloadV3 {
        val itemsCopy = HashMap<String, HistoryRecordV3>(v3Items)
        val cleared = clearedAtMs.get()
        val maxTs = itemsCopy.values.maxOfOrNull { DesktopHistoryLedgerV3.normalizeEpochMs(it.ts) } ?: 0L
        return HistoryLedgerPayloadV3(
            v = DesktopHistoryLedgerV3.SCHEMA_VERSION,
            schema = DesktopHistoryLedgerV3.SCHEMA_NAME,
            updatedAt = maxOf(cleared, maxTs),
            clearedAt = cleared,
            items = itemsCopy
        )
    }

    private fun capturePersistSnapshotLocked(email: String): LedgerPersistSnapshot {
        return LedgerPersistSnapshot(
            email = email,
            deviceId = localDeviceId,
            dirty = isLedgerDirtyLocked(),
            ledger = snapshotLedgerV3Locked()
        )
    }

    private fun matchesActiveProfileLocked(effectiveEmail: String): Boolean {
        val activeSanitized = activeProfileSanitized
        if (activeSanitized.isBlank()) return true
        val targetSanitized = DesktopProfileManager.sanitizeEmail(effectiveEmail)
        return targetSanitized.isNotBlank() && targetSanitized == activeSanitized
    }

    fun snapshotLedgerV3(): HistoryLedgerPayloadV3 = synchronized(stateLock) {
        snapshotLedgerV3Locked()
    }

    fun ensureLedgerLoaded(email: String = "") {
        val effectiveEmail = resolveEffectiveEmail(email)
        if (effectiveEmail.isBlank()) return
        val sanitized = DesktopProfileManager.sanitizeEmail(effectiveEmail)
        synchronized(stateLock) {
            if (loadedLedgerProfileSanitized == sanitized) return
            val envelope = DesktopHistoryLedgerDiskStore.load(effectiveEmail)
            if (envelope != null) {
                localDeviceId = envelope.deviceId
                applyLedgerLocked(envelope.ledger, bumpRevision = false)
                if (envelope.dirty) {
                    val dirtyGen = archiveGeneration.incrementAndGet()
                    lastUploadedArchiveGeneration.set(dirtyGen - 1L)
                } else {
                    lastUploadedArchiveGeneration.set(archiveGeneration.get())
                }
            } else {
                localDeviceId = DesktopHistoryLedgerV3.generateDeviceId("d")
            }
            loadedLedgerProfileSanitized = sanitized
        }
        notifyMutation()
    }

    private fun mirrorRecordToLegacyMapsLocked(id: String, record: HistoryRecordV3) {
        if (id.isBlank()) return
        if (record.del) {
            archivedWatchedIds.remove(id)
            archivedItems.remove(id)
            volatileEntries.keys.filter { it.startsWith("${id}_") }.forEach { volatileEntries.remove(it) }
            return
        }
        val ts = DesktopHistoryLedgerV3.normalizeEpochMs(record.ts)
        val dur = record.d.coerceAtLeast(0L)
        val pos = record.p.coerceAtLeast(0L)
        val frac = if (record.w) 1.0f else if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
        val isWatched = record.w || frac >= 0.90f
        val isSeries = record.isSeries

        volatileEntries["${id}_title"] = DesktopTypedEntry("string", record.t)
        volatileEntries["${id}_pos"] = DesktopTypedEntry("long", pos)
        volatileEntries["${id}_dur"] = DesktopTypedEntry("long", dur)
        volatileEntries["${id}_fraction"] = DesktopTypedEntry("float", frac)
        volatileEntries["${id}_timestamp"] = DesktopTypedEntry("long", ts)
        volatileEntries["${id}_is_watched"] = DesktopTypedEntry("boolean", isWatched)
        volatileEntries["${id}_is_series"] = DesktopTypedEntry("boolean", isSeries)
        if (isSeries) {
            if (!record.sid.isNullOrBlank()) {
                volatileEntries["${id}_series_id"] = DesktopTypedEntry("string", record.sid)
            }
            if (record.sn > 0) volatileEntries["${id}_season_num"] = DesktopTypedEntry("int", record.sn)
            if (record.en > 0) volatileEntries["${id}_episode_num"] = DesktopTypedEntry("int", record.en)
        }
        if (isWatched) {
            archivedWatchedIds.add(id)
        } else {
            archivedWatchedIds.remove(id)
        }
        archivedItems.remove(id)
    }

    private fun refreshSeriesResumeProjectionLocked(seriesId: String?) {
        if (seriesId.isNullOrBlank()) return
        val prefix = "series_resume_${seriesId}_"
        volatileEntries.keys.filter { it.startsWith(prefix) }.forEach { volatileEntries.remove(it) }
        val resolved = DesktopHistoryLedgerV3.resolveSeriesResume(v3Items, seriesId) ?: return
        val (epId, rec) = resolved
        val frac = if (rec.d > 0L) (rec.p.toFloat() / rec.d.toFloat()).coerceIn(0f, 1f) else 0f
        volatileEntries["${prefix}episode_id"] = DesktopTypedEntry("string", epId)
        volatileEntries["${prefix}season_num"] = DesktopTypedEntry("int", rec.sn.coerceAtLeast(1))
        volatileEntries["${prefix}episode_num"] = DesktopTypedEntry("int", rec.en.coerceAtLeast(1))
        volatileEntries["${prefix}pos_ms"] = DesktopTypedEntry("long", rec.p)
        volatileEntries["${prefix}dur_ms"] = DesktopTypedEntry("long", rec.d)
        volatileEntries["${prefix}fraction"] = DesktopTypedEntry("float", frac)
        volatileEntries["${prefix}timestamp"] = DesktopTypedEntry("long", DesktopHistoryLedgerV3.normalizeEpochMs(rec.ts))
        if (rec.t.isNotBlank()) {
            volatileEntries["${prefix}episode_title"] = DesktopTypedEntry("string", rec.t)
        }
    }

    private fun applyLedgerLocked(ledger: HistoryLedgerPayloadV3, bumpRevision: Boolean = true) {
        clearedAtMs.set(DesktopHistoryLedgerV3.normalizeEpochMs(ledger.clearedAt))
        v3Items.clear()
        volatileEntries.clear()
        archivedWatchedIds.clear()
        archivedItems.clear()

        val touchedSeriesIds = LinkedHashSet<String>()
        var maxTs = clearedAtMs.get()
        for ((id, rec) in ledger.items) {
            if (id.isBlank()) continue
            val normTs = DesktopHistoryLedgerV3.normalizeEpochMs(rec.ts)
            if (clearedAtMs.get() > 0L && normTs <= clearedAtMs.get()) continue
            val normalized = rec.copy(ts = normTs)
            v3Items[id] = normalized
            if (normTs > maxTs) maxTs = normTs
            mirrorRecordToLegacyMapsLocked(id, normalized)
            if (!normalized.del && !normalized.sid.isNullOrBlank()) {
                touchedSeriesIds.add(normalized.sid)
            }
        }
        for (sid in touchedSeriesIds) {
            refreshSeriesResumeProjectionLocked(sid)
        }
        if (maxTs > 0L) {
            volatileEntries["global_latest_timestamp"] = DesktopTypedEntry("long", maxTs)
            lastIssuedTsMs.updateAndGet { prev -> maxOf(prev, maxTs) }
        }
        if (bumpRevision) {
            notifyMutation()
        }
    }

    fun applyMergedLedgerV3(
        email: String,
        ledger: HistoryLedgerPayloadV3,
        expectedProfileSessionGeneration: Long,
        markDirty: Boolean = false,
        persistNow: Boolean = true
    ): Boolean {
        if (!persistNow) {
            return synchronized(stateLock) {
                if (profileSessionGeneration.get() != expectedProfileSessionGeneration) {
                    return@synchronized false
                }
                val effectiveEmail = resolveEffectiveEmail(email)
                if (effectiveEmail.isNotBlank() && !matchesActiveProfileLocked(effectiveEmail)) {
                    return@synchronized false
                }
                applyLedgerLocked(ledger, bumpRevision = true)
                if (markDirty) {
                    markArchiveDirtyLocked()
                }
                if (effectiveEmail.isNotBlank()) {
                    loadedLedgerProfileSanitized = DesktopProfileManager.sanitizeEmail(effectiveEmail)
                }
                true
            }
        }

        return synchronized(ledgerPersistLock) {
            var applied = false
            val snapshot = synchronized(stateLock) {
                if (profileSessionGeneration.get() != expectedProfileSessionGeneration) {
                    return@synchronized null
                }
                val effectiveEmail = resolveEffectiveEmail(email)
                if (effectiveEmail.isNotBlank() && !matchesActiveProfileLocked(effectiveEmail)) {
                    return@synchronized null
                }
                applyLedgerLocked(ledger, bumpRevision = true)
                if (markDirty) {
                    markArchiveDirtyLocked()
                }
                if (effectiveEmail.isNotBlank()) {
                    loadedLedgerProfileSanitized = DesktopProfileManager.sanitizeEmail(effectiveEmail)
                }
                applied = true
                if (effectiveEmail.isNotBlank()) {
                    debouncedLedgerDiskSaveJob?.cancel()
                    debouncedLedgerDiskSaveJob = null
                    capturePersistSnapshotLocked(effectiveEmail)
                } else {
                    null
                }
            }
            if (snapshot != null) {
                DesktopHistoryLedgerDiskStore.saveAtomic(
                    email = snapshot.email,
                    deviceId = snapshot.deviceId,
                    dirty = snapshot.dirty,
                    ledger = snapshot.ledger
                )
            }
            applied
        }
    }

    fun mergeAndApplyLedgerV3(
        email: String,
        remoteLedger: HistoryLedgerPayloadV3,
        expectedProfileSessionGeneration: Long,
        markDirtyIf: (merged: HistoryLedgerPayloadV3, wasDirty: Boolean) -> Boolean = { _, _ -> false },
        persistIfChanged: Boolean = true,
        alwaysPersist: Boolean = false
    ): MergedLedgerApplyResultV3? {
        return synchronized(ledgerPersistLock) {
            var result: MergedLedgerApplyResultV3? = null
            val snapshot = synchronized(stateLock) {
                if (profileSessionGeneration.get() != expectedProfileSessionGeneration) {
                    return@synchronized null
                }
                val effectiveEmail = resolveEffectiveEmail(email)
                if (effectiveEmail.isNotBlank() && !matchesActiveProfileLocked(effectiveEmail)) {
                    return@synchronized null
                }
                val localBefore = snapshotLedgerV3Locked()
                val wasDirty = isLedgerDirtyLocked()
                val merged = DesktopHistoryLedgerV3.mergeLedgers(localBefore, remoteLedger)
                val changedLocal = merged.differsFrom(localBefore)

                if (changedLocal) {
                    applyLedgerLocked(merged, bumpRevision = true)
                }
                val markedDirty = markDirtyIf(merged, wasDirty)
                if (markedDirty) {
                    markArchiveDirtyLocked()
                }
                if (effectiveEmail.isNotBlank()) {
                    loadedLedgerProfileSanitized = DesktopProfileManager.sanitizeEmail(effectiveEmail)
                }
                val genAtMerge = archiveGeneration.get()
                result = MergedLedgerApplyResultV3(
                    localBefore = localBefore,
                    merged = merged,
                    genAtMerge = genAtMerge,
                    wasDirty = wasDirty,
                    changedLocal = changedLocal
                )
                val shouldPersist = effectiveEmail.isNotBlank() &&
                    (alwaysPersist || (persistIfChanged && (changedLocal || markedDirty)))
                if (shouldPersist) {
                    debouncedLedgerDiskSaveJob?.cancel()
                    debouncedLedgerDiskSaveJob = null
                    capturePersistSnapshotLocked(effectiveEmail)
                } else {
                    null
                }
            }
            if (snapshot != null) {
                DesktopHistoryLedgerDiskStore.saveAtomic(
                    email = snapshot.email,
                    deviceId = snapshot.deviceId,
                    dirty = snapshot.dirty,
                    ledger = snapshot.ledger
                )
            }
            result
        }
    }

    private fun scheduleLedgerDiskSave(
        email: String,
        expectedProfileSessionGeneration: Long
    ) {
        synchronized(stateLock) {
            if (profileSessionGeneration.get() != expectedProfileSessionGeneration) return
            val effectiveEmail = resolveEffectiveEmail(email)
            if (effectiveEmail.isBlank() || !matchesActiveProfileLocked(effectiveEmail)) return
            debouncedLedgerDiskSaveJob?.cancel()
            debouncedLedgerDiskSaveJob = ledgerDiskScope.launch {
                delay(800L)
                persistLedgerNow(
                    email = effectiveEmail,
                    expectedProfileSessionGeneration = expectedProfileSessionGeneration
                )
            }
        }
    }

    fun persistLedgerNow(
        email: String = "",
        expectedProfileSessionGeneration: Long? = null
    ): Boolean {
        return synchronized(ledgerPersistLock) {
            val snapshot = synchronized(stateLock) {
                if (expectedProfileSessionGeneration != null &&
                    profileSessionGeneration.get() != expectedProfileSessionGeneration
                ) {
                    return@synchronized null
                }
                val effectiveEmail = resolveEffectiveEmail(email)
                if (effectiveEmail.isBlank() || !matchesActiveProfileLocked(effectiveEmail)) {
                    return@synchronized null
                }
                debouncedLedgerDiskSaveJob?.cancel()
                debouncedLedgerDiskSaveJob = null
                capturePersistSnapshotLocked(effectiveEmail)
            } ?: return@synchronized false

            DesktopHistoryLedgerDiskStore.saveAtomic(
                email = snapshot.email,
                deviceId = snapshot.deviceId,
                dirty = snapshot.dirty,
                ledger = snapshot.ledger
            )
            true
        }
    }

    fun flushLocalLedgerBlocking(
        email: String = "",
        expectedProfileSessionGeneration: Long? = null
    ) {
        persistLedgerNow(
            email = email,
            expectedProfileSessionGeneration = expectedProfileSessionGeneration
        )
    }

    private fun upsertV3RecordLocked(
        id: String,
        record: HistoryRecordV3,
        previousSeriesId: String? = null
    ) {
        if (id.isBlank()) return
        val normalized = record.copy(ts = DesktopHistoryLedgerV3.normalizeEpochMs(record.ts))
        v3Items[id] = normalized
        mirrorRecordToLegacyMapsLocked(id, normalized)
        if (!previousSeriesId.isNullOrBlank() && previousSeriesId != normalized.sid) {
            refreshSeriesResumeProjectionLocked(previousSeriesId)
        }
        if (!normalized.sid.isNullOrBlank()) {
            refreshSeriesResumeProjectionLocked(normalized.sid)
        }
        val currentGlobal = (volatileEntries["global_latest_timestamp"]?.value as? Number)?.toLong() ?: 0L
        if (normalized.ts >= currentGlobal) {
            volatileEntries["global_latest_timestamp"] = DesktopTypedEntry("long", normalized.ts)
        }
    }

    @Volatile
    private var activeProfileSanitized: String = ""

    @Volatile
    private var activeProfileRawEmail: String = ""

    // Observable Compose state that notifies Home, Movies, Series, and Recents screens immediately
    val historyRevision = mutableIntStateOf(0)

    fun notifyMutation() {
        historyRevision.intValue++
    }

    fun bindProfile(email: String) {
        val trimmed = email.trim()
        val sanitized = DesktopProfileManager.sanitizeEmail(trimmed)
        var switched = false
        synchronized(stateLock) {
            if (trimmed.isNotBlank()) {
                activeProfileRawEmail = trimmed
            }
            if (sanitized != activeProfileSanitized) {
                activeProfileSanitized = sanitized
                clearInMemoryLocked()
                archiveGeneration.set(0L)
                lastUploadedArchiveGeneration.set(0L)
                pendingArchiveDeletes.clear()
                loadedLedgerProfileSanitized = ""
                switched = true
            }
        }
        if (switched && trimmed.isBlank()) {
            notifyMutation()
        }
        ensureLedgerLoaded(trimmed)
    }

    private fun resolveEffectiveEmail(email: String = ""): String {
        return email.trim()
            .ifBlank { activeProfileRawEmail }
            .ifBlank { DesktopProfileManager.getActiveEmail().orEmpty() }
    }

    /**
     * One-time cleanup of all legacy local watch history JSON files under
     * %APPDATA%\Clotube\profiles\ so stale cached history can never resurrect
     * or conflict with Google Drive.
     *
     * Explicitly spares:
     * - `cw_hero_snapshot.json`
     * - `cw_shelf_snapshot.json`
     * - `local_recent_searches.json`
     * - `clotube_watchlist.json` and `watchlist.json`
     * - `tokens/`, `staged_tokens/`, `auth_state.json`, `client_secrets.json`
     */
    fun purgeAllLocalDiskCaches() {
        try {
            val appData = DesktopProfileManager.appDataRoot

            val legacyHistoryTargets = setOf(
                "watch_history.json",
                "watch_history_archive.json",
                "clotube_watch_history.json",
                "clotube_active_sync.json",
                "clotube_archive.json",
                "clotube_history.json"
            )

            val protectedDirs = setOf("tokens", "staged_tokens")
            val protectedFiles = setOf(
                DesktopContinueWatchingSnapshotStore.SNAPSHOT_FILE_NAME,
                "${DesktopContinueWatchingSnapshotStore.SNAPSHOT_FILE_NAME}.tmp",
                DesktopContinueWatchingSnapshotStore.SHELF_SNAPSHOT_FILE_NAME,
                "${DesktopContinueWatchingSnapshotStore.SHELF_SNAPSHOT_FILE_NAME}.tmp",
                "local_recent_searches.json",
                "local_recent_searches.json.tmp",
                DesktopHistoryLedgerV3.LOCAL_FILE_NAME,
                "${DesktopHistoryLedgerV3.LOCAL_FILE_NAME}.tmp",
                "clotube_watchlist.json",
                "watchlist.json",
                "auth_state.json",
                "client_secrets.json",
                "staged_client_secrets.json"
            )

            if (appData.exists() && appData.isDirectory) {
                appData.walkTopDown()
                    .onEnter { dir -> dir.name !in protectedDirs }
                    .forEach { file ->
                        if (file.isFile &&
                            file.name in legacyHistoryTargets &&
                            file.name !in protectedFiles
                        ) {
                            file.delete()
                        }
                    }
            }
            println("[ClotubeSync] Purged legacy full watch history caches (protected files preserved)")
        } catch (e: Exception) {
            println("[ClotubeSync] Warning purging legacy local history files: ${e.message}")
        }
    }

    fun snapshotEntries(): Map<String, DesktopTypedEntry> = synchronized(stateLock) {
        HashMap(volatileEntries)
    }

    fun snapshotArchivedIds(): Set<String> = synchronized(stateLock) {
        HashSet(archivedWatchedIds)
    }

    fun snapshotArchivedItems(): Map<String, DesktopArchivedHistoryEntry> = synchronized(stateLock) {
        HashMap(archivedItems)
    }

    fun getLatestTimestampMs(): Long = synchronized(stateLock) {
        var latest = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(clearedAtMs.get())
        val globalTs = (volatileEntries["global_latest_timestamp"]?.value as? Number)?.toLong() ?: 0L
        latest = maxOf(latest, DesktopContinueWatchingSnapshotStore.normalizeEpochMs(globalTs))

        for (rec in v3Items.values) {
            latest = maxOf(latest, DesktopContinueWatchingSnapshotStore.normalizeEpochMs(rec.ts))
        }
        for ((k, v) in volatileEntries) {
            if (k.endsWith("_timestamp")) {
                val ts = (v.value as? Number)?.toLong() ?: 0L
                latest = maxOf(latest, DesktopContinueWatchingSnapshotStore.normalizeEpochMs(ts))
            }
        }
        for (arch in archivedItems.values) {
            latest = maxOf(latest, DesktopContinueWatchingSnapshotStore.normalizeEpochMs(arch.timestamp))
        }
        latest
    }

    fun replaceAllFromDrive(
        activeEntries: Map<String, DesktopTypedEntry>,
        archiveIds: Set<String>,
        archiveMetadata: Map<String, DesktopArchivedHistoryEntry> = emptyMap(),
        remoteLatestTs: Long = 0L
    ): Boolean {
        return synchronized(stateLock) {
            volatileEntries.clear()
            volatileEntries.putAll(activeEntries)

            val normalizedRemoteTs = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(remoteLatestTs)
            if (normalizedRemoteTs > 0L) {
                val existingGlobal = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(
                    (volatileEntries["global_latest_timestamp"]?.value as? Number)?.toLong() ?: 0L
                )
                if (normalizedRemoteTs >= existingGlobal) {
                    volatileEntries["global_latest_timestamp"] = DesktopTypedEntry("long", normalizedRemoteTs)
                }
            }

            archivedWatchedIds.clear()
            archivedWatchedIds.addAll(archiveIds)

            archivedItems.clear()
            archivedItems.putAll(archiveMetadata)

            // Self-healing promotion: restore any genuinely in-progress items that were previously evicted to archive
            var promotedAny = false
            val toPromote = archivedItems.values.filter { arch ->
                !arch.isWatched &&
                    arch.positionMs >= 3000L &&
                    (arch.durationMs <= 0L || arch.positionMs < arch.durationMs * 0.90f)
            }
            if (toPromote.isNotEmpty()) {
                val working = HashMap<String, DesktopTypedEntry?>(volatileEntries)
                for (arch in toPromote) {
                    val effDur = arch.durationMs.coerceAtLeast(0L)
                    val frac = if (effDur > 0L) (arch.positionMs.toFloat() / effDur.toFloat()).coerceIn(0f, 1f) else 0f
                    val ts = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(arch.timestamp)
                        .takeIf { it > 0L } ?: System.currentTimeMillis()
                    if (arch.title.isNotBlank()) {
                        working["${arch.id}_title"] = DesktopTypedEntry("string", arch.title)
                    }
                    working["${arch.id}_pos"] = DesktopTypedEntry("long", arch.positionMs)
                    working["${arch.id}_dur"] = DesktopTypedEntry("long", effDur)
                    working["${arch.id}_fraction"] = DesktopTypedEntry("float", frac)
                    working["${arch.id}_timestamp"] = DesktopTypedEntry("long", ts)
                    working["${arch.id}_is_watched"] = DesktopTypedEntry("boolean", false)
                    val isSeries = !arch.seriesId.isNullOrBlank()
                    working["${arch.id}_is_series"] = DesktopTypedEntry("boolean", isSeries)
                    if (isSeries) {
                        working["${arch.id}_series_id"] = DesktopTypedEntry("string", arch.seriesId!!)
                        if (arch.seasonNumber > 0) working["${arch.id}_season_num"] = DesktopTypedEntry("int", arch.seasonNumber)
                        if (arch.episodeNumber > 0) working["${arch.id}_episode_num"] = DesktopTypedEntry("int", arch.episodeNumber)
                    }
                    archivedItems.remove(arch.id)
                    archivedWatchedIds.remove(arch.id)
                    promotedAny = true
                }
                val evictedDuringPromote = pruneOverflowToVolatileArchive(working)
                if (evictedDuringPromote) markArchiveDirty()
                volatileEntries.clear()
                working.forEach { (k, v) ->
                    if (v != null) volatileEntries[k] = v
                }
            }
            if (promotedAny) {
                markArchiveDirty()
            }

            // Keep V3 ledger synchronized with Drive hydration
            val converted = DesktopHistoryLedgerV3.fromV2Sources(
                activeEntries = volatileEntries,
                archiveIds = archivedWatchedIds,
                archiveItems = archivedItems,
                fallbackDeviceId = localDeviceId,
                clearedAt = clearedAtMs.get()
            )
            v3Items.clear()
            v3Items.putAll(converted.items)

            notifyMutation()
            val effectiveEmail = resolveEffectiveEmail()
            if (effectiveEmail.isNotBlank()) {
                val cachedLib = DesktopLibraryCache.loadSync(effectiveEmail)
                val shelfItems = getContinueWatching(
                    effectiveEmail,
                    cachedLib?.movies.orEmpty(),
                    cachedLib?.series.orEmpty()
                ).let { preservePriorShelfArtwork(effectiveEmail, it) }
                val effectiveTs = getLatestTimestampMs().takeIf { it > 0L } ?: normalizedRemoteTs
                val hydrated = hasHydratedMediaInRam()
                if (shelfItems.isNotEmpty() || hydrated) {
                    DesktopContinueWatchingSnapshotStore.writeShelfSnapshotAsync(
                        userEmail = effectiveEmail,
                        items = shelfItems,
                        updatedAt = effectiveTs,
                        confirmedEmpty = shelfItems.isEmpty() && hydrated
                    )
                }
            }
            promotedAny
        }
    }

    fun mergeArchiveFromDrive(
        archiveIds: Set<String>,
        archiveMetadata: Map<String, DesktopArchivedHistoryEntry>
    ): Boolean {
        return synchronized(stateLock) {
            var changed = false
            for ((id, remoteItem) in archiveMetadata) {
                if (pendingArchiveDeletes.containsKey(id)) continue
                if (volatileEntries.containsKey("${id}_is_watched") || volatileEntries.containsKey("${id}_timestamp")) {
                    continue
                }
                val existing = archivedItems[id]
                val remoteTs = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(remoteItem.timestamp)
                val existingTs = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(existing?.timestamp ?: 0L)
                if (existing == null || remoteTs > existingTs) {
                    archivedItems[id] = remoteItem
                    if (remoteItem.isWatched) {
                        archivedWatchedIds.add(id)
                    } else {
                        archivedWatchedIds.remove(id)
                    }
                    changed = true
                }
            }
            for (id in archiveIds) {
                if (pendingArchiveDeletes.containsKey(id)) continue
                if (volatileEntries.containsKey("${id}_is_watched") || volatileEntries.containsKey("${id}_timestamp")) {
                    continue
                }
                if (archivedWatchedIds.add(id)) {
                    changed = true
                }
            }
            if (changed) {
                notifyMutation()
            }
            changed
        }
    }

    /**
     * Cold-boot recovery helper when `cw_hero_snapshot.json` has a newer local timestamp than Drive.
     * Overlays the newer local Continue Watching snapshot onto Drive's historical entries so neither
     * older watched items nor the newest local playback position is lost.
     */
    fun applySnapshotRecovery(
        email: String,
        snapshot: ContinueWatchingDisplayData,
        persistShelfSnapshot: Boolean = true,
        expectedProfileSessionGeneration: Long? = null
    ): Boolean {
        val nowTs = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(snapshot.updatedAt)
            .takeIf { it > 0L } ?: System.currentTimeMillis()

        if (snapshot.confirmedEmpty && snapshot.mediaId.isBlank()) {
            val resolvedEmail = synchronized(stateLock) {
                if (expectedProfileSessionGeneration != null &&
                    profileSessionGeneration.get() != expectedProfileSessionGeneration
                ) {
                    return@synchronized null
                }
                val resolved = resolveEffectiveEmail(email)
                if (resolved.isNotBlank() && !matchesActiveProfileLocked(resolved)) {
                    return@synchronized null
                }
                volatileEntries.clear()
                volatileEntries["global_latest_timestamp"] = DesktopTypedEntry("long", nowTs)
                notifyMutation()
                resolved
            } ?: return false
            if (persistShelfSnapshot && resolvedEmail.isNotBlank()) {
                DesktopContinueWatchingSnapshotStore.writeShelfSnapshotAsync(
                    userEmail = resolvedEmail,
                    items = emptyList(),
                    updatedAt = nowTs,
                    confirmedEmpty = true
                )
            }
            return true
        }

        if (snapshot.mediaId.isBlank() || snapshot.confirmedEmpty) return true

        val effectiveDur = if (snapshot.durationMs > 0L) snapshot.durationMs else 45L * 60000L
        val effectiveFrac = if (effectiveDur > 0L) {
            (snapshot.currentPositionMs.toFloat() / effectiveDur.toFloat()).coerceIn(0f, 1f)
        } else {
            snapshot.progressFraction.coerceIn(0f, 1f)
        }

        val effectiveTitle = snapshot.episodeTitle?.takeIf { it.isNotBlank() }
            ?: snapshot.displayTitle.ifBlank { snapshot.seriesTitle.orEmpty() }
        var effectiveEmail = ""
        var capturedSessionGen = 0L
        var mutated = false
        val accepted = synchronized(stateLock) {
            if (expectedProfileSessionGeneration != null &&
                profileSessionGeneration.get() != expectedProfileSessionGeneration
            ) {
                return@synchronized false
            }
            effectiveEmail = resolveEffectiveEmail(email)
            if (effectiveEmail.isNotBlank() && !matchesActiveProfileLocked(effectiveEmail)) {
                return@synchronized false
            }
            capturedSessionGen = profileSessionGeneration.get()
            if (clearedAtMs.get() >= nowTs) {
                return@synchronized true
            }
            val id = snapshot.mediaId
            val existing = v3Items[id]
            if (existing != null && DesktopHistoryLedgerV3.normalizeEpochMs(existing.ts) >= nowTs) {
                return@synchronized true
            }
            val wasAlreadyWatched = when {
                existing != null && !existing.del -> existing.isWatchedEffective
                volatileEntries["${id}_is_watched"]?.value is Boolean -> volatileEntries["${id}_is_watched"]?.value as Boolean
                else -> archivedWatchedIds.contains(id) || (archivedItems[id]?.isWatched == true)
            }
            val removedId = archivedWatchedIds.remove(id)
            val removedItem = archivedItems.remove(id) != null
            if (removedId || removedItem) markArchiveDirtyLocked()
            clearPendingArchiveDelete(id)

            val sid = if (snapshot.isSeries) snapshot.seriesId?.takeIf { it.isNotBlank() } else null
            val sNum = if (snapshot.isSeries) (snapshot.seasonNumber ?: 1).coerceAtLeast(1) else 0
            val eNum = if (snapshot.isSeries) (snapshot.episodeNumber ?: 1).coerceAtLeast(1) else 0
            val rec = HistoryRecordV3(
                p = snapshot.currentPositionMs.coerceAtLeast(0L),
                d = effectiveDur.coerceAtLeast(0L),
                w = wasAlreadyWatched,
                ts = nowTs,
                del = false,
                sid = sid ?: existing?.sid,
                sn = if (sNum > 0) sNum else (existing?.sn ?: 0),
                en = if (eNum > 0) eNum else (existing?.en ?: 0),
                t = effectiveTitle.ifBlank { existing?.t.orEmpty() },
                st = snapshot.seriesTitle?.takeIf { it.isNotBlank() } ?: existing?.st.orEmpty(),
                thumb = existing?.thumb.orEmpty(),
                pc = existing?.pc ?: if (wasAlreadyWatched) 1 else 0,
                dev = localDeviceId
            )
            upsertV3RecordLocked(id, rec, previousSeriesId = existing?.sid)
            markArchiveDirtyLocked()
            mutated = true
            notifyMutation()
            true
        }
        if (!accepted) return false
        if (mutated) {
            persistLedgerNow(effectiveEmail, expectedProfileSessionGeneration = capturedSessionGen)
        }

        if (persistShelfSnapshot && effectiveEmail.isNotBlank()) {
            val cachedLib = DesktopLibraryCache.loadSync(effectiveEmail)
            val shelfItems = getContinueWatching(
                effectiveEmail,
                cachedLib?.movies.orEmpty(),
                cachedLib?.series.orEmpty()
            )
            DesktopContinueWatchingSnapshotStore.writeShelfSnapshotAsync(
                userEmail = effectiveEmail,
                items = shelfItems,
                updatedAt = getLatestTimestampMs().takeIf { it > 0L } ?: nowTs,
                confirmedEmpty = shelfItems.isEmpty()
            )
        }
        return true
    }

    fun updateEntries(mutations: MutableMap<String, DesktopTypedEntry?>.() -> Unit) {
        synchronized(stateLock) {
            val working = HashMap(volatileEntries)
            working.mutations()
            if (pruneOverflowToVolatileArchive(working)) {
                markArchiveDirty()
            }
            volatileEntries.clear()
            working.forEach { (k, v) ->
                if (v != null) volatileEntries[k] = v
            }
            notifyMutation()
        }
    }

    /**
     * Phase 2 V3: No 50-item active-window eviction. Kept as a no-op returning `false` so
     * existing callers never lose older episodes out of RAM or disk.
     */
    private fun pruneOverflowToVolatileArchive(@Suppress("UNUSED_PARAMETER") working: MutableMap<String, DesktopTypedEntry?>): Boolean {
        return false
    }

    private fun clearInMemoryLocked() {
        debouncedLedgerDiskSaveJob?.cancel()
        debouncedLedgerDiskSaveJob = null
        profileSessionGeneration.incrementAndGet()
        v3Items.clear()
        clearedAtMs.set(0L)
        volatileEntries.clear()
        archivedWatchedIds.clear()
        archivedItems.clear()
        loadedLedgerProfileSanitized = ""
    }

    fun clearInMemory(email: String = "") {
        synchronized(stateLock) {
            clearInMemoryLocked()
            notifyMutation()
        }
    }

    fun recordPlaybackProgress(
        email: String,
        fileId: String,
        title: String,
        positionMs: Long,
        durationMs: Long,
        isSeries: Boolean,
        seriesId: String = "",
        seasonNumber: Int = 1,
        episodeNumber: Int = 1,
        allowZeroOverwrite: Boolean = false,
        accessToken: String = ""
    ) {
        if (fileId.isBlank()) return
        val effectiveEmail = resolveEffectiveEmail(email)

        // Guard: Never overwrite an active resume position (>5s, <90%) with an un-seeked <3s position
        // unless explicitly requested by a user scrubber gesture or episode completion.
        if (!allowZeroOverwrite && positionMs < 3000L) {
            val existingPos = (volatileEntries["${fileId}_pos"]?.value as? Number)?.toLong() ?: 0L
            val existingFrac = (volatileEntries["${fileId}_fraction"]?.value as? Number)?.toFloat() ?: 0f
            if (existingPos > 5000L && existingFrac < 0.90f) {
                return
            }
        }

        val now = nextMutationTimestampMs()
        val effectiveDur = if (durationMs > 0L) durationMs else 45L * 60000L
        val fraction = (positionMs.toFloat() / effectiveDur.toFloat()).coerceIn(0f, 1f)
        val reachedCompletionNow = fraction >= 0.90f

        var wasArchived = false
        val sessionGen: Long

        synchronized(stateLock) {
            sessionGen = profileSessionGeneration.get()
            val existing = v3Items[fileId]
            val wasAlreadyWatched = when {
                existing != null && !existing.del -> existing.isWatchedEffective
                volatileEntries["${fileId}_is_watched"]?.value is Boolean -> volatileEntries["${fileId}_is_watched"]?.value as Boolean
                else -> archivedWatchedIds.contains(fileId) || (archivedItems[fileId]?.isWatched == true)
            }
            val removedId = archivedWatchedIds.remove(fileId)
            val removedItem = archivedItems.remove(fileId) != null
            wasArchived = removedId || removedItem
            val isWatched = wasAlreadyWatched || reachedCompletionNow
            clearPendingArchiveDelete(fileId)
            markArchiveDirtyLocked()

            val sid = if (isSeries) seriesId.trim().ifBlank { existing?.sid } else existing?.sid
            val sNum = if (isSeries && !sid.isNullOrBlank()) seasonNumber.coerceAtLeast(1) else (existing?.sn ?: 0)
            val eNum = if (isSeries && !sid.isNullOrBlank()) episodeNumber.coerceAtLeast(1) else (existing?.en ?: 0)
            val newPlayCount = (existing?.pc ?: 0) + if (reachedCompletionNow && !wasAlreadyWatched) 1 else 0
            val rec = HistoryRecordV3(
                p = positionMs.coerceAtLeast(0L),
                d = effectiveDur.coerceAtLeast(0L),
                w = isWatched,
                ts = now,
                del = false,
                sid = if (isSeries) sid else null,
                sn = if (isSeries) sNum else 0,
                en = if (isSeries) eNum else 0,
                t = title.ifBlank { existing?.t.orEmpty() },
                st = existing?.st.orEmpty(),
                thumb = existing?.thumb.orEmpty(),
                pc = newPlayCount,
                dev = localDeviceId
            )
            upsertV3RecordLocked(fileId, rec, previousSeriesId = existing?.sid)
            notifyMutation()
        }

        if (reachedCompletionNow) {
            persistLedgerNow(effectiveEmail, expectedProfileSessionGeneration = sessionGen)
        } else {
            scheduleLedgerDiskSave(effectiveEmail, expectedProfileSessionGeneration = sessionGen)
        }

        if (reachedCompletionNow && !isSeries && effectiveEmail.isNotBlank() && title.isNotBlank()) {
            runCatching {
                DesktopWatchHistorySync.syncScope.launch {
                    val mutated = DesktopWatchlistManager.autoMarkWatchedIfEligible(
                        email = effectiveEmail,
                        title = title,
                        mediaType = WatchlistMediaType.MOVIE,
                        driveId = fileId,
                        completionTimestampMs = now
                    )
                    if (mutated) {
                        DesktopWatchlistSync.markPendingPush()
                        DesktopWatchlistSync.pushLocalWatchlistNonCancellable(effectiveEmail, accessToken)
                    }
                }
            }
        }

        syncContinueWatchingSnapshotAndHero(effectiveEmail, mutationTs = now)

        DesktopWatchHistorySync.pushHistoryAsync(
            force = reachedCompletionNow,
            updateArchive = wasArchived || isArchiveDirty()
        )
    }

    fun getPlaybackPosition(email: String, fileId: String): Long = getPlaybackPosition(fileId)

    fun getRawSavedPositionMs(email: String, fileId: String): Long {
        if (email.isBlank() || fileId.isBlank()) return 0L
        return synchronized(stateLock) {
            v3Items[fileId]?.let { rec ->
                return@synchronized if (rec.del) 0L else rec.p.coerceAtLeast(0L)
            }
            if (volatileEntries.containsKey("${fileId}_pos")) {
                return@synchronized ((volatileEntries["${fileId}_pos"]?.value as? Number)?.toLong() ?: 0L)
                    .coerceAtLeast(0L)
            }
            archivedItems[fileId]?.positionMs?.coerceAtLeast(0L) ?: 0L
        }
    }

    fun getPlaybackPosition(fileId: String): Long {
        if (fileId.isBlank()) return 0L

        val hasVolatile = volatileEntries.containsKey("${fileId}_pos") ||
            volatileEntries.containsKey("${fileId}_fraction")

        if (hasVolatile) {
            val pos = (volatileEntries["${fileId}_pos"]?.value as? Number)?.toLong() ?: 0L
            val dur = (volatileEntries["${fileId}_dur"]?.value as? Number)?.toLong() ?: 0L
            val fraction = (volatileEntries["${fileId}_fraction"]?.value as? Number)?.toFloat()
                ?: if (dur > 0L) (pos.toFloat() / dur.toFloat()) else 0f

            if (fraction >= 0.90f || (dur > 0L && pos >= (dur * 0.90f))) return 0L
            return if (pos > 1500L) pos else 0L
        }

        val arch = archivedItems[fileId] ?: return 0L
        if (arch.isWatched) return 0L
        val archFraction = if (arch.durationMs > 0L) {
            (arch.positionMs.toFloat() / arch.durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        if (archFraction >= 0.90f || (arch.durationMs > 0L && arch.positionMs >= (arch.durationMs * 0.90f))) {
            return 0L
        }
        return if (arch.positionMs > 1500L) arch.positionMs else 0L
    }

    fun getPlaybackDuration(email: String, fileId: String): Long = getPlaybackDuration(fileId)

    fun getPlaybackDuration(fileId: String): Long {
        if (fileId.isBlank()) return 0L
        val dur = (volatileEntries["${fileId}_dur"]?.value as? Number)?.toLong() ?: 0L
        if (dur > 0L) return dur
        return archivedItems[fileId]?.durationMs?.coerceAtLeast(0L) ?: 0L
    }

    fun getEpisodeTimestamp(email: String, fileId: String): Long = getEpisodeTimestamp(fileId)

    fun getEpisodeTimestamp(fileId: String): Long {
        if (fileId.isBlank()) return 0L
        val activeTs = (volatileEntries["${fileId}_timestamp"]?.value as? Number)?.toLong() ?: 0L
        if (activeTs > 0L) return activeTs
        return archivedItems[fileId]?.timestamp ?: 0L
    }

    fun formatRemainingTime(remainingMs: Long): String {
        if (remainingMs <= 0L) return ""
        val totalSec = remainingMs / 1000L
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        return when {
            hours > 0L -> "${hours}h ${minutes}m left"
            minutes > 0L -> "${minutes}m left"
            else -> "< 1m left"
        }
    }

    fun hasSavedWatchProgress(email: String, fileId: String): Boolean {
        return getPlaybackPosition(email, fileId) > 1500L
    }

    fun isEpisodeWatched(email: String, fileId: String): Boolean = isEpisodeWatched(fileId)

    fun isEpisodeWatched(fileId: String): Boolean {
        if (fileId.isBlank()) return false
        val explicit = volatileEntries["${fileId}_is_watched"]?.value as? Boolean
        if (explicit != null) return explicit
        if (archivedWatchedIds.contains(fileId)) return true
        if (archivedItems[fileId]?.isWatched == true) return true
        val fraction = (volatileEntries["${fileId}_fraction"]?.value as? Number)?.toFloat() ?: 0f
        return fraction >= 0.90f
    }

    fun isMediaWatched(email: String, mediaId: String): Boolean = isEpisodeWatched(mediaId)

    fun getWatchedEpisodeIds(email: String = ""): Set<String> {
        val watched = HashSet(archivedWatchedIds)
        for (arch in archivedItems.values) {
            if (arch.isWatched) watched.add(arch.id)
        }
        for ((key, entry) in volatileEntries) {
            if (key.endsWith("_is_watched")) {
                val id = key.removeSuffix("_is_watched")
                if ((entry.value as? Boolean) == true) {
                    watched.add(id)
                } else {
                    watched.remove(id)
                }
            } else if (key.endsWith("_fraction")) {
                val id = key.removeSuffix("_fraction")
                val explicit = volatileEntries["${id}_is_watched"]?.value as? Boolean
                val frac = (entry.value as? Number)?.toFloat() ?: 0f
                if (explicit == null && frac >= 0.90f) {
                    watched.add(id)
                }
            }
        }
        return watched
    }

    fun setEpisodeWatched(
        email: String,
        fileId: String,
        isWatched: Boolean,
        seriesId: String = "",
        seasonNumber: Int = 1,
        episodeNumber: Int = 1,
        title: String = "",
        durationMs: Long = 0L
    ) {
        if (email.isNotBlank()) activeProfileRawEmail = email.trim()
        setEpisodeWatched(
            fileId = fileId,
            isWatched = isWatched,
            title = title,
            durationMs = durationMs,
            isSeries = seriesId.isNotBlank(),
            seriesId = seriesId.ifBlank { null },
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber
        )
    }

    fun setEpisodeWatched(
        fileId: String,
        isWatched: Boolean,
        title: String = "",
        durationMs: Long = 0L,
        isSeries: Boolean = false,
        seriesId: String? = null,
        seasonNumber: Int = 0,
        episodeNumber: Int = 0
    ) {
        if (fileId.isBlank()) return
        val effectiveEmail = resolveEffectiveEmail()
        val now = nextMutationTimestampMs()
        val wasArchived: Boolean
        val sessionGen: Long
        synchronized(stateLock) {
            sessionGen = profileSessionGeneration.get()
            val existing = v3Items[fileId]
            val removedId = archivedWatchedIds.remove(fileId)
            val removedItem = archivedItems.remove(fileId) != null
            wasArchived = removedId || removedItem
            clearPendingArchiveDelete(fileId)
            markArchiveDirtyLocked()

            val effectiveSeriesId = seriesId?.takeIf { it.isNotBlank() }
                ?: existing?.sid
                ?: (volatileEntries["${fileId}_series_id"]?.value as? String)?.takeIf { it.isNotBlank() }
            val effectiveDur = if (durationMs > 0L) durationMs else (existing?.d ?: 0L)
            val effectivePos = if (isWatched) {
                if (effectiveDur > 0L) effectiveDur else (existing?.p ?: 0L)
            } else {
                0L
            }
            val effectivePlayCount = if (isWatched && (existing == null || !existing.isWatchedEffective)) {
                (existing?.pc ?: 0) + 1
            } else {
                existing?.pc ?: 0
            }
            val rec = HistoryRecordV3(
                p = effectivePos.coerceAtLeast(0L),
                d = effectiveDur.coerceAtLeast(0L),
                w = isWatched,
                ts = now,
                del = false,
                sid = if (isSeries || !effectiveSeriesId.isNullOrBlank()) effectiveSeriesId else null,
                sn = if (seasonNumber > 0) seasonNumber else (existing?.sn ?: 0),
                en = if (episodeNumber > 0) episodeNumber else (existing?.en ?: 0),
                t = title.ifBlank { existing?.t.orEmpty() },
                st = existing?.st.orEmpty(),
                thumb = existing?.thumb.orEmpty(),
                pc = effectivePlayCount,
                dev = localDeviceId
            )
            upsertV3RecordLocked(fileId, rec, previousSeriesId = existing?.sid)
            notifyMutation()
        }
        persistLedgerNow(effectiveEmail, expectedProfileSessionGeneration = sessionGen)

        syncContinueWatchingSnapshotAndHero(effectiveEmail, mutationTs = now)

        DesktopWatchHistorySync.pushHistoryAsync(
            force = true,
            updateArchive = wasArchived || isArchiveDirty()
        )
    }

    fun setSeasonEpisodesWatched(
        email: String,
        episodes: List<DesktopEpisode>,
        isWatched: Boolean,
        seriesId: String
    ) {
        if (episodes.isEmpty()) return
        val effectiveEmail = resolveEffectiveEmail(email)
        val now = nextMutationTimestampMs()
        var touchedArchive = false
        val sessionGen: Long

        synchronized(stateLock) {
            sessionGen = profileSessionGeneration.get()
            for (ep in episodes) {
                val existing = v3Items[ep.id]
                if (archivedWatchedIds.remove(ep.id)) touchedArchive = true
                if (archivedItems.remove(ep.id) != null) touchedArchive = true
                clearPendingArchiveDelete(ep.id)
                markArchiveDirtyLocked()

                val effectiveDur = if (ep.durationMs > 0L) ep.durationMs else (existing?.d ?: 0L)
                val effectivePos = if (isWatched) {
                    if (effectiveDur > 0L) effectiveDur else (existing?.p ?: 0L)
                } else {
                    0L
                }
                val effectivePlayCount = if (isWatched && (existing == null || !existing.isWatchedEffective)) {
                    (existing?.pc ?: 0) + 1
                } else {
                    existing?.pc ?: 0
                }
                val rec = HistoryRecordV3(
                    p = effectivePos.coerceAtLeast(0L),
                    d = effectiveDur.coerceAtLeast(0L),
                    w = isWatched,
                    ts = now,
                    del = false,
                    sid = seriesId.ifBlank { existing?.sid },
                    sn = if (ep.seasonNumber > 0) ep.seasonNumber else (existing?.sn ?: 0),
                    en = if (ep.episodeNumber > 0) ep.episodeNumber else (existing?.en ?: 0),
                    t = ep.title.ifBlank { existing?.t.orEmpty() },
                    st = existing?.st.orEmpty(),
                    thumb = existing?.thumb.orEmpty(),
                    pc = effectivePlayCount,
                    dev = localDeviceId
                )
                upsertV3RecordLocked(ep.id, rec, previousSeriesId = existing?.sid)
            }
            notifyMutation()
        }
        persistLedgerNow(effectiveEmail, expectedProfileSessionGeneration = sessionGen)

        syncContinueWatchingSnapshotAndHero(effectiveEmail, mutationTs = now)

        DesktopWatchHistorySync.pushHistoryAsync(
            force = true,
            updateArchive = touchedArchive || isArchiveDirty()
        )
    }

    fun getSeriesResumeState(email: String, seriesId: String): SeriesResumeState? {
        if (seriesId.isBlank()) return null
        val v3Resolved = synchronized(stateLock) {
            DesktopHistoryLedgerV3.resolveSeriesResume(v3Items, seriesId)
        }
        if (v3Resolved != null) {
            val (epId, rec) = v3Resolved
            return SeriesResumeState(
                seriesId = seriesId,
                lastEpisodeId = epId,
                seasonNumber = rec.sn.coerceAtLeast(1),
                episodeNumber = rec.en.coerceAtLeast(1),
                positionMs = rec.p,
                durationMs = rec.d.coerceAtLeast(0L),
                lastWatchedTimestamp = DesktopHistoryLedgerV3.normalizeEpochMs(rec.ts)
            )
        }
        return null
    }

    private fun hasHydratedMediaInRam(): Boolean = synchronized(stateLock) {
        archivedItems.isNotEmpty() ||
            volatileEntries.keys.any { key ->
                (key.endsWith("_timestamp") && !key.startsWith("series_resume_") && !key.startsWith("global_")) ||
                    (key.startsWith("series_resume_") && key.endsWith("_episode_id"))
            }
    }

    private fun heroSnapshotToContinueWatchingItem(heroSnap: ContinueWatchingDisplayData): DesktopContinueWatchingItem {
        return DesktopContinueWatchingItem(
            mediaId = heroSnap.mediaId,
            title = heroSnap.seriesTitle?.takeIf { it.isNotBlank() && heroSnap.isSeries }
                ?: heroSnap.displayTitle.ifBlank { heroSnap.episodeTitle ?: "Resume Watching" },
            subtitle = if (heroSnap.isSeries && heroSnap.seasonNumber != null && heroSnap.episodeNumber != null) {
                val code = "S${heroSnap.seasonNumber}E${heroSnap.episodeNumber}"
                val epName = heroSnap.episodeTitle?.takeIf { it.isNotBlank() }
                if (epName != null) "$code • $epName" else code
            } else {
                "Movie"
            },
            thumbnailUrl = heroSnap.canonicalArtworkUrl,
            fallbackThumbnailUrl = heroSnap.canonicalArtworkUrl,
            positionMs = heroSnap.currentPositionMs,
            durationMs = heroSnap.durationMs,
            progressFraction = heroSnap.progressFraction.coerceIn(0.02f, 1f),
            isSeries = heroSnap.isSeries,
            seriesId = heroSnap.seriesId,
            seasonNumber = heroSnap.seasonNumber,
            episodeNumber = heroSnap.episodeNumber,
            episodeTitle = heroSnap.episodeTitle.orEmpty(),
            timestamp = heroSnap.updatedAt
        )
    }

    private fun preservePriorShelfArtwork(
        email: String,
        shelfItems: List<DesktopContinueWatchingItem>
    ): List<DesktopContinueWatchingItem> {
        if (shelfItems.isEmpty() || email.isBlank()) return shelfItems
        val prior = DesktopContinueWatchingSnapshotStore.readShelfSnapshot(email) ?: return shelfItems
        val byMediaId = prior.items.associateBy { it.mediaId }
        val bySeriesId = prior.items.filter { !it.seriesId.isNullOrBlank() }.associateBy { it.seriesId!! }
        return shelfItems.map { item ->
            val prev = byMediaId[item.mediaId] ?: item.seriesId?.let { bySeriesId[it] }
            val mergedThumb = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                candidateUrl = item.thumbnailUrl,
                existingUrl = prev?.thumbnailUrl
            )
            val mergedFallback = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                candidateUrl = item.fallbackThumbnailUrl,
                existingUrl = prev?.fallbackThumbnailUrl
            )
            item.copy(thumbnailUrl = mergedThumb, fallbackThumbnailUrl = mergedFallback)
        }
    }

    fun getContinueWatching(
        email: String,
        movies: List<DesktopMediaItem>,
        series: List<DesktopMediaItem>
    ): List<DesktopContinueWatchingItem> {
        // Cold-boot Frame-1 fallback: only treat RAM as hydrated when actual media/resume keys exist
        if (!hasHydratedMediaInRam() && email.isNotBlank()) {
            val shelfSnap = DesktopContinueWatchingSnapshotStore.readShelfSnapshot(email)
            val heroSnap = DesktopContinueWatchingSnapshotStore.readSnapshot(email)
            if (shelfSnap != null && shelfSnap.items.isNotEmpty()) {
                val filteredItems = shelfSnap.items.filterNot { item ->
                    if (item.progressFraction >= 0.90f) return@filterNot true
                    val watchlistLookupId = if (!item.isSeries) (item.seriesId ?: item.mediaId) else item.mediaId
                    val isExplicitWatchedInList = DesktopWatchlistManager.getStatusForMedia(
                        email = email,
                        title = item.title,
                        driveId = watchlistLookupId
                    ) == WatchlistStatus.WATCHED
                    val isActiveHeroRewatch = heroSnap != null &&
                        !heroSnap.confirmedEmpty &&
                        heroSnap.mediaId == item.mediaId &&
                        heroSnap.progressFraction < 0.90f
                    isExplicitWatchedInList && !isActiveHeroRewatch
                }
                if (filteredItems.isNotEmpty()) {
                    return enrichShelfSnapshotItems(email, filteredItems, movies, series).take(20)
                }
            }
            if (heroSnap != null && !heroSnap.confirmedEmpty && heroSnap.mediaId.isNotBlank()) {
                val singleItem = heroSnapshotToContinueWatchingItem(heroSnap)
                return enrichShelfSnapshotItems(email, listOf(singleItem), movies, series)
            }
            if (shelfSnap?.confirmedEmpty == true) {
                return emptyList()
            }
        }

        val items = mutableListOf<DesktopContinueWatchingItem>()
        val movieIds = movies.map { it.id }.toSet()

        // 1. In-Progress Movies from volatile RAM or archivedItems fallback (zero fallback to unwatched catalog items)
        for (movie in movies) {
            val volatileWatched = volatileEntries["${movie.id}_is_watched"]?.value as? Boolean
            if (volatileWatched == true || isEpisodeWatched(movie.id)) continue
            val hasVolatile = volatileEntries.containsKey("${movie.id}_pos") ||
                volatileEntries.containsKey("${movie.id}_fraction")
            val pos: Long
            val dur: Long
            val fraction: Float
            val ts: Long
            if (hasVolatile) {
                pos = (volatileEntries["${movie.id}_pos"]?.value as? Number)?.toLong() ?: 0L
                dur = (volatileEntries["${movie.id}_dur"]?.value as? Number)?.toLong() ?: movie.durationMs
                fraction = (volatileEntries["${movie.id}_fraction"]?.value as? Number)?.toFloat()
                    ?: if (dur > 0L) (pos.toFloat() / dur.toFloat()) else 0f
                ts = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(
                    (volatileEntries["${movie.id}_timestamp"]?.value as? Number)?.toLong() ?: 0L
                )
            } else {
                val arch = archivedItems[movie.id]
                if (arch == null || arch.isWatched) continue
                pos = arch.positionMs
                dur = if (arch.durationMs > 0L) arch.durationMs else movie.durationMs
                fraction = if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
                ts = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(arch.timestamp)
            }

            if (pos >= 3000L && fraction in 0.01f..0.90f && ts > 0L) {
                items.add(
                    DesktopContinueWatchingItem(
                        mediaId = movie.id,
                        title = movie.title,
                        subtitle = movie.genre.ifBlank { "Movie" },
                        thumbnailUrl = movie.thumbnailUrl.orEmpty(),
                        fallbackThumbnailUrl = movie.fallbackThumbnailUrl.orEmpty(),
                        positionMs = pos,
                        durationMs = dur,
                        progressFraction = fraction.coerceIn(0.02f, 1f),
                        isSeries = false,
                        timestamp = ts
                    )
                )
            }
        }

        // 2. In-Progress / Up-Next TV Series from validated series_resume pointers
        for (s in series) {
            val resume = getSeriesResumeState(email, s.id) ?: continue
            val epId = resume.lastEpisodeId
            if (epId.isBlank() || isEpisodeWatched(epId)) continue

            val isMarkedMovie = volatileEntries["${epId}_is_series"]?.value == false
            if (movieIds.contains(epId) || isMarkedMovie) continue

            val pos = resume.positionMs
            val dur = resume.durationMs
            val ts = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(resume.lastWatchedTimestamp)

            val cachedSeries = DesktopSeriesCache.get(email, s.id)
            val allEpisodes = cachedSeries?.seasons?.flatMap { it.episodes } ?: emptyList()
            val targetEp = allEpisodes.find { it.id == epId }

            val sNum = resume.seasonNumber
            val eNum = resume.episodeNumber
            val epTitle = targetEp?.title ?: volatileEntries["${epId}_title"]?.value as? String ?: "Episode $eNum"
            val epThumb = targetEp?.thumbnailUrl ?: s.thumbnailUrl
            val effectiveDur = when {
                dur > 0L -> dur
                (targetEp?.durationMs ?: 0L) > 0L -> targetEp!!.durationMs
                else -> 45L * 60000L
            }
            val fraction = (pos.toFloat() / effectiveDur.toFloat()).coerceIn(0f, 1f)

            val code = "S${sNum}E${eNum}"
            val subtitle = if (epTitle.isNotBlank()) "$code • $epTitle" else code

            val isOngoing = fraction in 0.005f..0.899f || (pos >= 3000L && fraction < 0.90f)
            val isQueuedNext = (pos == 0L && fraction == 0f)
            if (ts > 0L && (isOngoing || isQueuedNext)) {
                items.add(
                    DesktopContinueWatchingItem(
                        mediaId = epId,
                        title = s.title,
                        subtitle = subtitle,
                        thumbnailUrl = (epThumb?.ifBlank { s.thumbnailUrl } ?: s.thumbnailUrl).orEmpty(),
                        fallbackThumbnailUrl = s.fallbackThumbnailUrl.orEmpty(),
                        positionMs = pos,
                        durationMs = effectiveDur,
                        progressFraction = if (pos > 0L) fraction.coerceIn(0.04f, 1f) else 0.02f,
                        isSeries = true,
                        seriesId = s.id,
                        seasonNumber = sNum,
                        episodeNumber = eNum,
                        episodeTitle = epTitle,
                        timestamp = ts
                    )
                )
            }
        }

        // 3. Catalog-independent RAM/archive fallback for in-progress items not yet in movies/series
        val coveredMediaIds = items.map { it.mediaId }.toMutableSet()
        val coveredSeriesIds = items.mapNotNull { it.seriesId }.toMutableSet()
        val priorShelf = if (email.isNotBlank()) DesktopContinueWatchingSnapshotStore.readShelfSnapshot(email) else null
        val priorByMediaId = priorShelf?.items?.associateBy { it.mediaId }.orEmpty()
        val priorBySeriesId = priorShelf?.items?.filter { !it.seriesId.isNullOrBlank() }?.associateBy { it.seriesId!! }.orEmpty()

        val entries = snapshotEntries()
        val rawSeriesIds = entries.keys
            .filter { it.startsWith("series_resume_") && it.endsWith("_episode_id") }
            .map { it.removePrefix("series_resume_").removeSuffix("_episode_id") }
            .distinct()

        for (sid in rawSeriesIds) {
            if (sid in coveredSeriesIds) continue
            val prefix = "series_resume_$sid"
            val epId = (entries["${prefix}_episode_id"]?.value as? String)?.trim().orEmpty()
            if (epId.isBlank() || epId in coveredMediaIds || isEpisodeWatched(epId)) continue

            val sNum = (entries["${prefix}_season_num"]?.value as? Number)?.toInt() ?: 1
            val eNum = (entries["${prefix}_episode_num"]?.value as? Number)?.toInt() ?: 1
            val pos = (entries["${prefix}_pos_ms"]?.value as? Number)?.toLong() ?: 0L
            val dur = (entries["${prefix}_dur_ms"]?.value as? Number)?.toLong() ?: 0L
            val ts = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(
                (entries["${prefix}_timestamp"]?.value as? Number)?.toLong() ?: 0L
            )
            val effDur = if (dur > 0L) dur else 45L * 60000L
            val frac = (pos.toFloat() / effDur.toFloat()).coerceIn(0f, 1f)
            val isOngoing = frac in 0.005f..0.899f || (pos >= 3000L && frac < 0.90f)
            val isQueuedNext = (pos == 0L && frac == 0f)
            if (ts <= 0L || (!isOngoing && !isQueuedNext)) continue

            val cachedShow = if (email.isNotBlank()) DesktopSeriesCache.get(email, sid) else null
            val epObj = cachedShow?.seasons?.flatMap { it.episodes }?.find { it.id == epId }
            val epTitle = epObj?.title
                ?: (entries["${prefix}_episode_title"]?.value as? String)
                ?: (entries["${epId}_title"]?.value as? String)
                ?: "Episode $eNum"
            val showTitle = cachedShow?.title?.takeIf { it.isNotBlank() } ?: priorBySeriesId[sid]?.title ?: epTitle
            val prior = priorByMediaId[epId] ?: priorBySeriesId[sid]
            val officialArt = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                candidateUrl = epObj?.thumbnailUrl
                    ?: DesktopCanonicalImageCache.getCanonicalUrl(DesktopCanonicalImageCache.heroKey(epId))
                    ?: cachedShow?.backdropUrl
                    ?: cachedShow?.posterUrl
                    ?: DesktopCanonicalImageCache.getCanonicalUrl(DesktopCanonicalImageCache.seriesPosterKey(sid)),
                existingUrl = prior?.thumbnailUrl
            )
            val officialFallback = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                candidateUrl = cachedShow?.posterUrl
                    ?: DesktopCanonicalImageCache.getCanonicalUrl(DesktopCanonicalImageCache.seriesPosterKey(sid)),
                existingUrl = prior?.fallbackThumbnailUrl
            )
            coveredMediaIds.add(epId)
            coveredSeriesIds.add(sid)
            items.add(
                DesktopContinueWatchingItem(
                    mediaId = epId,
                    title = showTitle,
                    subtitle = "S${sNum}E${eNum} • $epTitle",
                    thumbnailUrl = officialArt,
                    fallbackThumbnailUrl = officialFallback,
                    positionMs = pos,
                    durationMs = effDur,
                    progressFraction = if (pos > 0L) frac.coerceIn(0.04f, 1f) else 0.02f,
                    isSeries = true,
                    seriesId = sid,
                    seasonNumber = sNum,
                    episodeNumber = eNum,
                    episodeTitle = epTitle,
                    timestamp = ts
                )
            )
        }

        val rawFileIds = entries.keys
            .filter { it.endsWith("_timestamp") && !it.startsWith("series_resume_") && !it.startsWith("global_") }
            .map { it.removeSuffix("_timestamp") }
            .distinct()

        for (fileId in rawFileIds) {
            if (fileId in coveredMediaIds || isEpisodeWatched(fileId)) continue
            val isSeries = (entries["${fileId}_is_series"]?.value as? Boolean) == true
            val sid = (entries["${fileId}_series_id"]?.value as? String)?.trim()?.ifBlank { null }
            if (isSeries && !sid.isNullOrBlank() && sid in coveredSeriesIds) continue

            val pos = (entries["${fileId}_pos"]?.value as? Number)?.toLong() ?: 0L
            val dur = (entries["${fileId}_dur"]?.value as? Number)?.toLong() ?: 0L
            val frac = (entries["${fileId}_fraction"]?.value as? Number)?.toFloat()
                ?: if (dur > 0L) (pos.toFloat() / dur.toFloat()) else 0f
            val ts = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(
                (entries["${fileId}_timestamp"]?.value as? Number)?.toLong() ?: 0L
            )
            if (pos < 3000L || frac !in 0.01f..0.90f || ts <= 0L) continue

            val sNum = (entries["${fileId}_season_num"]?.value as? Number)?.toInt() ?: 1
            val eNum = (entries["${fileId}_episode_num"]?.value as? Number)?.toInt() ?: 1
            val rawTitle = (entries["${fileId}_title"]?.value as? String).orEmpty().ifBlank { "Resume Watching" }
            val prior = priorByMediaId[fileId] ?: sid?.let { priorBySeriesId[it] }
            val officialArt = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                candidateUrl = DesktopCanonicalImageCache.getCanonicalUrl(DesktopCanonicalImageCache.heroKey(fileId))
                    ?: DesktopCanonicalImageCache.getCanonicalUrl(DesktopCanonicalImageCache.moviePosterKey(fileId))
                    ?: sid?.let { DesktopCanonicalImageCache.getCanonicalUrl(DesktopCanonicalImageCache.seriesPosterKey(it)) },
                existingUrl = prior?.thumbnailUrl
            )
            coveredMediaIds.add(fileId)
            if (sid != null) coveredSeriesIds.add(sid)
            items.add(
                DesktopContinueWatchingItem(
                    mediaId = fileId,
                    title = if (isSeries) (prior?.title ?: rawTitle) else rawTitle,
                    subtitle = if (isSeries) "S${sNum}E${eNum} • $rawTitle" else "Movie",
                    thumbnailUrl = officialArt,
                    fallbackThumbnailUrl = prior?.fallbackThumbnailUrl.orEmpty(),
                    positionMs = pos,
                    durationMs = dur,
                    progressFraction = frac.coerceIn(0.02f, 1f),
                    isSeries = isSeries,
                    seriesId = sid,
                    seasonNumber = sNum.takeIf { isSeries },
                    episodeNumber = eNum.takeIf { isSeries },
                    episodeTitle = if (isSeries) rawTitle else "",
                    timestamp = ts
                )
            )
        }

        for (arch in snapshotArchivedItems().values) {
            if (arch.id in coveredMediaIds || arch.isWatched || isEpisodeWatched(arch.id)) continue
            if (!arch.seriesId.isNullOrBlank() && arch.seriesId in coveredSeriesIds) continue
            val effDur = arch.durationMs.coerceAtLeast(0L)
            val frac = if (effDur > 0L) (arch.positionMs.toFloat() / effDur.toFloat()).coerceIn(0f, 1f) else 0f
            val ts = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(arch.timestamp)
            if (arch.positionMs < 3000L || frac >= 0.90f || ts <= 0L) continue

            val isSeries = !arch.seriesId.isNullOrBlank()
            val prior = priorByMediaId[arch.id] ?: arch.seriesId?.let { priorBySeriesId[it] }
            val officialArt = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                candidateUrl = DesktopCanonicalImageCache.getCanonicalUrl(DesktopCanonicalImageCache.heroKey(arch.id))
                    ?: DesktopCanonicalImageCache.getCanonicalUrl(DesktopCanonicalImageCache.moviePosterKey(arch.id)),
                existingUrl = prior?.thumbnailUrl
            )
            coveredMediaIds.add(arch.id)
            if (arch.seriesId != null) coveredSeriesIds.add(arch.seriesId)
            items.add(
                DesktopContinueWatchingItem(
                    mediaId = arch.id,
                    title = arch.title.ifBlank { prior?.title ?: "Resume Watching" },
                    subtitle = if (isSeries) "S${arch.seasonNumber.coerceAtLeast(1)}E${arch.episodeNumber.coerceAtLeast(1)}" else "Movie",
                    thumbnailUrl = officialArt,
                    fallbackThumbnailUrl = prior?.fallbackThumbnailUrl.orEmpty(),
                    positionMs = arch.positionMs,
                    durationMs = effDur,
                    progressFraction = frac.coerceIn(0.02f, 1f),
                    isSeries = isSeries,
                    seriesId = arch.seriesId,
                    seasonNumber = arch.seasonNumber.takeIf { it > 0 },
                    episodeNumber = arch.episodeNumber.takeIf { it > 0 },
                    timestamp = ts
                )
            )
        }

        return items.sortedByDescending { it.timestamp }.take(20)
    }

    private fun enrichShelfSnapshotItems(
        email: String,
        snapshotItems: List<DesktopContinueWatchingItem>,
        movies: List<DesktopMediaItem>,
        series: List<DesktopMediaItem>
    ): List<DesktopContinueWatchingItem> {
        return snapshotItems.map { item ->
            if (item.isSeries) {
                val matchedShow = series.find { it.id == item.seriesId }
                val cachedShow = if (!item.seriesId.isNullOrBlank()) DesktopSeriesCache.get(email, item.seriesId) else null
                val targetEp = cachedShow?.seasons?.flatMap { it.episodes }?.find { it.id == item.mediaId }

                val upgradedThumb = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                    candidateUrl = targetEp?.thumbnailUrl ?: matchedShow?.thumbnailUrl ?: cachedShow?.backdropUrl ?: cachedShow?.posterUrl,
                    existingUrl = item.thumbnailUrl
                )
                val upgradedFallback = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                    candidateUrl = matchedShow?.fallbackThumbnailUrl ?: matchedShow?.thumbnailUrl ?: cachedShow?.posterUrl,
                    existingUrl = item.fallbackThumbnailUrl.ifBlank { item.thumbnailUrl }
                )
                val officialHeroUrl = upgradedThumb.ifBlank { upgradedFallback }
                if (DesktopCanonicalImageCache.classifyProvenance(officialHeroUrl) == ArtworkProvenance.OFFICIAL_CATALOG) {
                    DesktopCanonicalImageCache.registerOfficialArtworkUrl(
                        canonicalKey = DesktopCanonicalImageCache.heroKey(item.mediaId),
                        officialUrl = officialHeroUrl,
                        linkedMediaId = item.mediaId
                    )
                    if (!item.seriesId.isNullOrBlank()) {
                        val seriesUrl = upgradedFallback.ifBlank { officialHeroUrl }
                        if (DesktopCanonicalImageCache.classifyProvenance(seriesUrl) == ArtworkProvenance.OFFICIAL_CATALOG) {
                            DesktopCanonicalImageCache.registerOfficialArtworkUrl(
                                canonicalKey = DesktopCanonicalImageCache.seriesPosterKey(item.seriesId),
                                officialUrl = seriesUrl,
                                linkedMediaId = item.seriesId
                            )
                        }
                    }
                }
                item.copy(
                    title = matchedShow?.title?.takeIf { it.isNotBlank() } ?: item.title,
                    thumbnailUrl = upgradedThumb,
                    fallbackThumbnailUrl = upgradedFallback
                )
            } else {
                val matchedMovie = movies.find { it.id == item.mediaId }
                val upgradedThumb = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                    candidateUrl = matchedMovie?.thumbnailUrl,
                    existingUrl = item.thumbnailUrl
                )
                val upgradedFallback = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                    candidateUrl = matchedMovie?.fallbackThumbnailUrl,
                    existingUrl = item.fallbackThumbnailUrl.ifBlank { upgradedThumb }
                )
                val officialUrl = upgradedThumb.ifBlank { upgradedFallback }
                if (DesktopCanonicalImageCache.classifyProvenance(officialUrl) == ArtworkProvenance.OFFICIAL_CATALOG) {
                    DesktopCanonicalImageCache.registerOfficialArtworkUrl(
                        canonicalKey = DesktopCanonicalImageCache.heroKey(item.mediaId),
                        officialUrl = officialUrl,
                        linkedMediaId = item.mediaId
                    )
                    DesktopCanonicalImageCache.registerOfficialArtworkUrl(
                        canonicalKey = DesktopCanonicalImageCache.moviePosterKey(item.mediaId),
                        officialUrl = officialUrl,
                        linkedMediaId = item.mediaId
                    )
                }
                item.copy(
                    title = matchedMovie?.title?.takeIf { it.isNotBlank() } ?: item.title,
                    thumbnailUrl = upgradedThumb,
                    fallbackThumbnailUrl = upgradedFallback
                )
            }
        }.sortedByDescending { it.timestamp }
    }

    /**
     * Resolves the authoritative Hero [ContinueWatchingDisplayData] from current RAM state,
     * falling back to `DesktopLibraryCache`, `DesktopSeriesCache`, and raw `volatileEntries`
     * so Continue Watching still renders even before the Drive library scan finishes.
     *
     * Strictly guarantees [ContinueWatchingDisplayData.canonicalArtworkUrl] contains ONLY
     * official catalog artwork (or blank) — NEVER raw Drive frame URLs.
     */
    fun resolveLatestContinueWatching(
        email: String = "",
        movies: List<DesktopMediaItem> = emptyList(),
        series: List<DesktopMediaItem> = emptyList()
    ): ContinueWatchingDisplayData? {
        val effectiveEmail = resolveEffectiveEmail(email)
        val cachedLibrary = if ((movies.isEmpty() || series.isEmpty()) && effectiveEmail.isNotBlank()) {
            DesktopLibraryCache.loadSync(effectiveEmail)
        } else null

        val effectiveMovies = if (movies.isNotEmpty()) movies else cachedLibrary?.movies.orEmpty()
        val effectiveSeries = if (series.isNotEmpty()) series else cachedLibrary?.series.orEmpty()

        val catalogMatch = getContinueWatching(effectiveEmail, effectiveMovies, effectiveSeries).firstOrNull()
        val rawFallbackMatch = findNewestRawInProgressItem(effectiveEmail, effectiveMovies, effectiveSeries)

        val winner = when {
            catalogMatch != null && rawFallbackMatch != null ->
                if (rawFallbackMatch.timestamp > catalogMatch.timestamp) rawFallbackMatch else catalogMatch
            catalogMatch != null -> catalogMatch
            else -> rawFallbackMatch
        } ?: return null

        val matchedMovie = if (!winner.isSeries) effectiveMovies.find { it.id == winner.mediaId } else null
        val matchedSeries = if (winner.isSeries && !winner.seriesId.isNullOrBlank()) {
            effectiveSeries.find { it.id == winner.seriesId }
        } else null
        val cachedSeries = if (winner.isSeries && !winner.seriesId.isNullOrBlank() && effectiveEmail.isNotBlank()) {
            DesktopSeriesCache.get(effectiveEmail, winner.seriesId)
        } else null
        val cachedEpisode = cachedSeries?.seasons?.flatMap { it.episodes }?.find { it.id == winner.mediaId }

        val candidateHeroOfficial = DesktopCanonicalImageCache.getCanonicalUrl(
            DesktopCanonicalImageCache.heroKey(winner.mediaId)
        )
        val candidatePosterOfficial = if (winner.isSeries && !winner.seriesId.isNullOrBlank()) {
            DesktopCanonicalImageCache.getCanonicalUrl(DesktopCanonicalImageCache.seriesPosterKey(winner.seriesId))
        } else {
            DesktopCanonicalImageCache.getCanonicalUrl(DesktopCanonicalImageCache.moviePosterKey(winner.mediaId))
        }

        val catalogArtwork = if (winner.isSeries) {
            DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                candidateUrl = candidateHeroOfficial
                    ?: cachedEpisode?.thumbnailUrl
                    ?: winner.thumbnailUrl,
                existingUrl = candidatePosterOfficial
                    ?: cachedSeries?.backdropUrl?.takeIf { it.isNotBlank() }
                    ?: cachedSeries?.posterUrl?.takeIf { it.isNotBlank() }
                    ?: matchedSeries?.thumbnailUrl
            )
        } else {
            DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                candidateUrl = candidateHeroOfficial
                    ?: candidatePosterOfficial
                    ?: matchedMovie?.thumbnailUrl
                    ?: winner.thumbnailUrl
            )
        }

        if (catalogArtwork.isNotBlank() &&
            DesktopCanonicalImageCache.classifyProvenance(catalogArtwork) == ArtworkProvenance.OFFICIAL_CATALOG
        ) {
            DesktopCanonicalImageCache.registerOfficialArtworkUrl(
                canonicalKey = DesktopCanonicalImageCache.heroKey(winner.mediaId),
                officialUrl = catalogArtwork,
                linkedMediaId = winner.mediaId
            )
        }

        val resolvedSeriesTitle = if (winner.isSeries) {
            matchedSeries?.title?.takeIf { it.isNotBlank() }
                ?: cachedSeries?.title?.takeIf { it.isNotBlank() }
                ?: winner.title.takeIf { it.isNotBlank() }
        } else null

        val resolvedEpisodeTitle = if (winner.isSeries) {
            cachedEpisode?.title?.takeIf { it.isNotBlank() }
                ?: winner.episodeTitle.takeIf { it.isNotBlank() }
        } else null

        val resolvedDisplayTitle = if (winner.isSeries) {
            resolvedSeriesTitle ?: winner.title
        } else {
            matchedMovie?.title?.takeIf { it.isNotBlank() } ?: winner.title
        }

        return ContinueWatchingDisplayData(
            mediaId = winner.mediaId,
            seriesId = winner.seriesId,
            isSeries = winner.isSeries,
            displayHeader = "CONTINUE WATCHING",
            displayTitle = resolvedDisplayTitle,
            seriesTitle = resolvedSeriesTitle,
            seasonNumber = winner.seasonNumber,
            episodeNumber = winner.episodeNumber,
            episodeTitle = resolvedEpisodeTitle,
            canonicalArtworkUrl = catalogArtwork,
            progressFraction = winner.progressFraction.coerceIn(0f, 1f),
            currentPositionMs = winner.positionMs,
            durationMs = winner.durationMs,
            updatedAt = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(winner.timestamp),
            confirmedEmpty = false
        )
    }

    private fun findNewestRawInProgressItem(
        email: String,
        movies: List<DesktopMediaItem>,
        series: List<DesktopMediaItem>
    ): DesktopContinueWatchingItem? {
        val entries = snapshotEntries()
        if (entries.isEmpty()) return null

        val candidates = mutableListOf<DesktopContinueWatchingItem>()

        // 1. Raw series_resume pointers (covers fresh installs before library scan completes)
        val resumeSeriesIds = entries.keys
            .filter { it.startsWith("series_resume_") && it.endsWith("_episode_id") }
            .map { it.removePrefix("series_resume_").removeSuffix("_episode_id") }
            .distinct()

        for (sid in resumeSeriesIds) {
            val prefix = "series_resume_$sid"
            val epId = (entries["${prefix}_episode_id"]?.value as? String)?.trim().orEmpty()
            if (epId.isBlank() || isEpisodeWatched(epId)) continue

            val sNum = (entries["${prefix}_season_num"]?.value as? Number)?.toInt() ?: 1
            val eNum = (entries["${prefix}_episode_num"]?.value as? Number)?.toInt() ?: 1
            val pos = (entries["${prefix}_pos_ms"]?.value as? Number)?.toLong() ?: 0L
            val dur = (entries["${prefix}_dur_ms"]?.value as? Number)?.toLong() ?: 0L
            val ts = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(
                (entries["${prefix}_timestamp"]?.value as? Number)?.toLong() ?: 0L
            )
            val effDur = if (dur > 0L) dur else 45L * 60000L
            val frac = (pos.toFloat() / effDur.toFloat()).coerceIn(0f, 1f)
            val isOngoing = frac in 0.005f..0.899f || (pos >= 3000L && frac < 0.90f)
            val isQueuedNext = (pos == 0L && frac == 0f)
            if (ts <= 0L || (!isOngoing && !isQueuedNext)) continue

            val matchedShow = series.find { it.id == sid }
            val cachedShow = if (email.isNotBlank()) DesktopSeriesCache.get(email, sid) else null
            val epObj = cachedShow?.seasons?.flatMap { it.episodes }?.find { it.id == epId }
            val epTitle = epObj?.title
                ?: (entries["${prefix}_episode_title"]?.value as? String)
                ?: (entries["${epId}_title"]?.value as? String)
                ?: "Episode $eNum"
            val showTitle = matchedShow?.title ?: cachedShow?.title ?: epTitle
            val safeThumb = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                candidateUrl = epObj?.thumbnailUrl ?: matchedShow?.thumbnailUrl,
                existingUrl = cachedShow?.backdropUrl ?: cachedShow?.posterUrl
            )

            candidates.add(
                DesktopContinueWatchingItem(
                    mediaId = epId,
                    title = showTitle,
                    subtitle = "S${sNum}E${eNum} • $epTitle",
                    thumbnailUrl = safeThumb,
                    fallbackThumbnailUrl = "",
                    positionMs = pos,
                    durationMs = effDur,
                    progressFraction = if (pos > 0L) frac.coerceIn(0.04f, 1f) else 0.02f,
                    isSeries = true,
                    seriesId = sid,
                    seasonNumber = sNum,
                    episodeNumber = eNum,
                    episodeTitle = epTitle,
                    timestamp = ts
                )
            )
        }

        // 2. Raw non-series / uncataloged items in volatileEntries
        val rawFileIds = entries.keys
            .filter { it.endsWith("_timestamp") && !it.startsWith("series_resume_") && !it.startsWith("global_") }
            .map { it.removeSuffix("_timestamp") }
            .distinct()

        for (fileId in rawFileIds) {
            if (isEpisodeWatched(fileId)) continue
            val isSeries = (entries["${fileId}_is_series"]?.value as? Boolean) == true
            val sid = (entries["${fileId}_series_id"]?.value as? String)?.takeIf { it.isNotBlank() }
            if (isSeries && !sid.isNullOrBlank()) continue // handled via series_resume or catalog

            val pos = (entries["${fileId}_pos"]?.value as? Number)?.toLong() ?: 0L
            val dur = (entries["${fileId}_dur"]?.value as? Number)?.toLong() ?: 0L
            val frac = (entries["${fileId}_fraction"]?.value as? Number)?.toFloat()
                ?: if (dur > 0L) (pos.toFloat() / dur.toFloat()) else 0f
            val ts = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(
                (entries["${fileId}_timestamp"]?.value as? Number)?.toLong() ?: 0L
            )
            if (pos < 3000L || frac !in 0.01f..0.90f || ts <= 0L) continue

            val matchedMovie = movies.find { it.id == fileId }
            val title = matchedMovie?.title ?: (entries["${fileId}_title"]?.value as? String).orEmpty().ifBlank { "Resume Watching" }
            val safeThumb = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                matchedMovie?.thumbnailUrl
            )
            candidates.add(
                DesktopContinueWatchingItem(
                    mediaId = fileId,
                    title = title,
                    subtitle = matchedMovie?.genre?.ifBlank { "Movie" } ?: "Movie",
                    thumbnailUrl = safeThumb,
                    fallbackThumbnailUrl = "",
                    positionMs = pos,
                    durationMs = if (dur > 0L) dur else (matchedMovie?.durationMs ?: 0L),
                    progressFraction = frac.coerceIn(0.02f, 1f),
                    isSeries = false,
                    timestamp = ts
                )
            )
        }

        // 3. In-progress fallback from archivedItems (for items evicted before priority protection)
        val seenCandidateIds = candidates.map { it.mediaId }.toSet()
        for (arch in snapshotArchivedItems().values) {
            if (arch.id in seenCandidateIds || arch.isWatched || isEpisodeWatched(arch.id)) continue
            val effDur = if (arch.durationMs > 0L) arch.durationMs else 0L
            val frac = if (effDur > 0L) (arch.positionMs.toFloat() / effDur.toFloat()).coerceIn(0f, 1f) else 0f
            val ts = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(arch.timestamp)
            if (arch.positionMs < 3000L || frac >= 0.90f || ts <= 0L) continue

            val matchedMovie = movies.find { it.id == arch.id }
            val matchedShow = arch.seriesId?.let { sid -> series.find { it.id == sid } }
            val title = matchedMovie?.title
                ?: matchedShow?.title
                ?: arch.title.ifBlank { "Resume Watching" }
            val safeThumb = DesktopContinueWatchingSnapshotStore.sanitizeCanonicalArtworkUrl(
                matchedMovie?.thumbnailUrl ?: matchedShow?.thumbnailUrl
            )
            candidates.add(
                DesktopContinueWatchingItem(
                    mediaId = arch.id,
                    title = title,
                    subtitle = if (!arch.seriesId.isNullOrBlank()) {
                        "S${arch.seasonNumber.coerceAtLeast(1)}E${arch.episodeNumber.coerceAtLeast(1)}"
                    } else {
                        matchedMovie?.genre?.ifBlank { "Movie" } ?: "Movie"
                    },
                    thumbnailUrl = safeThumb,
                    fallbackThumbnailUrl = "",
                    positionMs = arch.positionMs,
                    durationMs = if (effDur > 0L) effDur else (matchedMovie?.durationMs ?: 0L),
                    progressFraction = frac.coerceIn(0.02f, 1f),
                    isSeries = !arch.seriesId.isNullOrBlank(),
                    seriesId = arch.seriesId,
                    seasonNumber = arch.seasonNumber.takeIf { it > 0 },
                    episodeNumber = arch.episodeNumber.takeIf { it > 0 },
                    timestamp = ts
                )
            )
        }

        return candidates.maxByOrNull { it.timestamp }
    }

    private fun removeSeriesResumeKeys(working: MutableMap<String, DesktopTypedEntry?>, seriesId: String) {
        val prefix = "series_resume_${seriesId}_"
        working.keys.filter { it.startsWith(prefix) }.forEach { working.remove(it) }
    }

    private fun syncContinueWatchingSnapshotAndHero(
        email: String,
        mutationTs: Long = System.currentTimeMillis(),
        explicitClearIfEmpty: Boolean = true
    ) {
        val effectiveEmail = resolveEffectiveEmail(email)
        val cachedLibrary = if (effectiveEmail.isNotBlank()) DesktopLibraryCache.loadSync(effectiveEmail) else null
        val cachedMovies = cachedLibrary?.movies.orEmpty()
        val cachedSeries = cachedLibrary?.series.orEmpty()

        val cwData = resolveLatestContinueWatching(effectiveEmail, cachedMovies, cachedSeries)
        if (effectiveEmail.isNotBlank()) {
            val snapshotPayload = cwData ?: ContinueWatchingDisplayData(
                mediaId = "",
                confirmedEmpty = true,
                updatedAt = mutationTs
            )
            DesktopContinueWatchingSnapshotStore.writeSnapshotAsync(effectiveEmail, snapshotPayload)

            val shelfItems = getContinueWatching(effectiveEmail, cachedMovies, cachedSeries)
                .let { preservePriorShelfArtwork(effectiveEmail, it) }
            val shelfTs = getLatestTimestampMs().takeIf { it > 0L } ?: mutationTs
            val hydrated = hasHydratedMediaInRam()
            if (shelfItems.isNotEmpty() || hydrated) {
                DesktopContinueWatchingSnapshotStore.writeShelfSnapshotAsync(
                    userEmail = effectiveEmail,
                    items = shelfItems,
                    updatedAt = shelfTs,
                    confirmedEmpty = shelfItems.isEmpty() && hydrated
                )
            }
        }
        HeroSlotStateMachine.onContinueWatchingResolved(
            item = cwData,
            explicitClear = (cwData == null && explicitClearIfEmpty)
        )
    }

    fun getLastWatchedMovie(
        email: String,
        movies: List<DesktopMediaItem>
    ): DesktopContinueWatchingItem? {
        return getContinueWatching(email, movies, emptyList()).firstOrNull()
    }

    fun getLastWatchedSeries(
        email: String,
        series: List<DesktopMediaItem>
    ): DesktopContinueWatchingItem? {
        return getContinueWatching(email, emptyList(), series).firstOrNull()
    }

    fun getAllHistory(email: String): List<DesktopContinueWatchingItem> {
        return getAllWatchHistory(email, emptyList(), emptyList())
    }

    fun getAllWatchHistory(
        email: String,
        movies: List<DesktopMediaItem>,
        series: List<DesktopMediaItem>
    ): List<DesktopContinueWatchingItem> {
        val itemsById = LinkedHashMap<String, DesktopContinueWatchingItem>()

        // 1. Active RAM items from clotube_active_sync.json
        val fileIds = volatileEntries.keys
            .filter { it.endsWith("_timestamp") && !it.startsWith("series_resume_") && !it.startsWith("global_") }
            .map { it.removeSuffix("_timestamp") }
            .distinct()

        for (fileId in fileIds) {
            val title = volatileEntries["${fileId}_title"]?.value as? String ?: ""
            val pos = (volatileEntries["${fileId}_pos"]?.value as? Number)?.toLong() ?: 0L
            val dur = (volatileEntries["${fileId}_dur"]?.value as? Number)?.toLong() ?: 0L
            val rawFraction = (volatileEntries["${fileId}_fraction"]?.value as? Number)?.toFloat()
                ?: if (dur > 0L) (pos.toFloat() / dur.toFloat()) else 0f
            val ts = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(
                (volatileEntries["${fileId}_timestamp"]?.value as? Number)?.toLong() ?: 0L
            )
            val isWatched = (volatileEntries["${fileId}_is_watched"]?.value as? Boolean) == true
            val isSeries = (volatileEntries["${fileId}_is_series"]?.value as? Boolean) == true
            val seriesId = volatileEntries["${fileId}_series_id"]?.value as? String
            val sNum = (volatileEntries["${fileId}_season_num"]?.value as? Number)?.toInt()
            val eNum = (volatileEntries["${fileId}_episode_num"]?.value as? Number)?.toInt()

            if (ts <= 0L) continue
            if (!isWatched && pos < 2000L && rawFraction < 0.01f) continue

            itemsById[fileId] = buildHistoryCardItem(
                email = email,
                fileId = fileId,
                rawTitle = title,
                pos = pos,
                dur = dur,
                rawFraction = if (isWatched) 1.0f else rawFraction,
                ts = ts,
                isSeries = isSeries,
                seriesId = seriesId,
                sNum = sNum,
                eNum = eNum,
                movies = movies,
                series = series
            )
        }

        // 2. Archived RAM items from clotube_archive.json (beyond the 50-item active window)
        for ((fileId, arch) in archivedItems) {
            if (itemsById.containsKey(fileId)) continue
            val isSeries = !arch.seriesId.isNullOrBlank() || arch.seasonNumber > 0 || arch.episodeNumber > 0
            val rawFraction = if (arch.isWatched) 1.0f
            else if (arch.durationMs > 0L) (arch.positionMs.toFloat() / arch.durationMs.toFloat())
            else 1.0f

            itemsById[fileId] = buildHistoryCardItem(
                email = email,
                fileId = fileId,
                rawTitle = arch.title,
                pos = arch.positionMs,
                dur = arch.durationMs,
                rawFraction = rawFraction,
                ts = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(arch.timestamp),
                isSeries = isSeries,
                seriesId = arch.seriesId,
                sNum = arch.seasonNumber.takeIf { it > 0 },
                eNum = arch.episodeNumber.takeIf { it > 0 },
                movies = movies,
                series = series
            )
        }

        return itemsById.values.sortedByDescending { it.timestamp }
    }

    private fun buildHistoryCardItem(
        email: String,
        fileId: String,
        rawTitle: String,
        pos: Long,
        dur: Long,
        rawFraction: Float,
        ts: Long,
        isSeries: Boolean,
        seriesId: String?,
        sNum: Int?,
        eNum: Int?,
        movies: List<DesktopMediaItem>,
        series: List<DesktopMediaItem>
    ): DesktopContinueWatchingItem {
        val fraction = rawFraction.coerceIn(0f, 1f)
        return if (isSeries) {
            val matchedSeries = series.find { it.id == seriesId }
            val seriesTitle = matchedSeries?.title ?: rawTitle.ifBlank { "Series" }
            val cachedSeries = if (email.isNotBlank() && !seriesId.isNullOrBlank()) {
                DesktopSeriesCache.get(email, seriesId)
            } else {
                null
            }
            val targetEp = cachedSeries?.seasons?.flatMap { it.episodes }?.find { it.id == fileId }

            val epTitle = targetEp?.title ?: rawTitle.ifBlank { "Episode ${eNum ?: 1}" }
            val epThumb = targetEp?.thumbnailUrl ?: matchedSeries?.thumbnailUrl.orEmpty()
            val effectiveDur = if (dur > 0L) dur else targetEp?.durationMs ?: 0L

            val code = if (sNum != null && eNum != null) "S${sNum}E${eNum}" else ""
            val subtitle = when {
                code.isNotBlank() && epTitle.isNotBlank() -> "$code • $epTitle"
                code.isNotBlank() -> code
                else -> epTitle
            }

            DesktopContinueWatchingItem(
                mediaId = fileId,
                title = seriesTitle,
                subtitle = subtitle,
                thumbnailUrl = epThumb,
                fallbackThumbnailUrl = matchedSeries?.fallbackThumbnailUrl.orEmpty(),
                positionMs = pos,
                durationMs = effectiveDur,
                progressFraction = fraction,
                isSeries = true,
                seriesId = seriesId,
                seasonNumber = sNum,
                episodeNumber = eNum,
                episodeTitle = epTitle,
                timestamp = ts
            )
        } else {
            val matchedMovie = movies.find { it.id == fileId }
            val movieTitle = matchedMovie?.title ?: rawTitle.ifBlank { "Movie" }
            val movieThumb = matchedMovie?.thumbnailUrl.orEmpty()
            val effectiveDur = if (dur > 0L) dur else matchedMovie?.durationMs ?: 0L
            val subtitle = matchedMovie?.genre?.ifBlank { "Movie" } ?: "Movie"

            DesktopContinueWatchingItem(
                mediaId = fileId,
                title = movieTitle,
                subtitle = subtitle,
                thumbnailUrl = movieThumb,
                fallbackThumbnailUrl = matchedMovie?.fallbackThumbnailUrl.orEmpty(),
                positionMs = pos,
                durationMs = effectiveDur,
                progressFraction = fraction,
                isSeries = false,
                timestamp = ts
            )
        }
    }

    fun removeEntriesForMedia(mediaId: String, seriesId: String?): Boolean {
        val now = nextMutationTimestampMs()
        val removedFromArchive = synchronized(stateLock) {
            val existing = v3Items[mediaId]
            val removedId = archivedWatchedIds.remove(mediaId)
            val removedItem = archivedItems.remove(mediaId) != null
            val effectiveSid = seriesId?.takeIf { it.isNotBlank() } ?: existing?.sid
            upsertV3RecordLocked(
                mediaId,
                HistoryRecordV3(
                    p = 0L,
                    d = 0L,
                    w = false,
                    ts = now,
                    del = true,
                    sid = effectiveSid,
                    dev = localDeviceId
                ),
                previousSeriesId = existing?.sid
            )
            val gen = markArchiveDirtyLocked()
            pendingArchiveDeletes[mediaId] = gen
            notifyMutation()
            removedId || removedItem
        }
        return removedFromArchive
    }

    fun removeHistoryItem(email: String, mediaId: String) {
        if (mediaId.isBlank()) return
        val effectiveEmail = resolveEffectiveEmail(email)
        val (seriesId, sessionGen) = synchronized(stateLock) {
            val sid = v3Items[mediaId]?.sid
                ?: volatileEntries["${mediaId}_series_id"]?.value as? String
                ?: archivedItems[mediaId]?.seriesId
            sid to profileSessionGeneration.get()
        }
        val archiveChanged = removeEntriesForMedia(mediaId, seriesId)
        persistLedgerNow(effectiveEmail, expectedProfileSessionGeneration = sessionGen)
        syncContinueWatchingSnapshotAndHero(effectiveEmail, mutationTs = nextMutationTimestampMs())
        DesktopWatchHistorySync.pushHistoryAsync(force = true, updateArchive = archiveChanged || isArchiveDirty())
    }

    fun clearMediaWatchedFlag(email: String, mediaId: String) {
        if (mediaId.isBlank()) return
        val effectiveEmail = resolveEffectiveEmail(email)
        val now = nextMutationTimestampMs()
        val sessionGen: Long
        val archiveChanged = synchronized(stateLock) {
            sessionGen = profileSessionGeneration.get()
            val existing = v3Items[mediaId]
            val removedId = archivedWatchedIds.remove(mediaId)
            val removedItem = archivedItems.remove(mediaId) != null
            val rec = HistoryRecordV3(
                p = 0L,
                d = existing?.d ?: 0L,
                w = false,
                ts = now,
                del = false,
                sid = existing?.sid,
                sn = existing?.sn ?: 0,
                en = existing?.en ?: 0,
                t = existing?.t.orEmpty(),
                st = existing?.st.orEmpty(),
                thumb = existing?.thumb.orEmpty(),
                pc = existing?.pc ?: 0,
                dev = localDeviceId
            )
            upsertV3RecordLocked(mediaId, rec, previousSeriesId = existing?.sid)
            markArchiveDirtyLocked()
            notifyMutation()
            removedId || removedItem
        }
        clearPendingArchiveDelete(mediaId)
        persistLedgerNow(effectiveEmail, expectedProfileSessionGeneration = sessionGen)
        syncContinueWatchingSnapshotAndHero(effectiveEmail, mutationTs = now)
        DesktopWatchHistorySync.pushHistoryAsync(force = true, updateArchive = archiveChanged || isArchiveDirty())
    }

    suspend fun clearAllHistory(email: String = "") {
        val effectiveEmail = resolveEffectiveEmail(email)
        val now = nextMutationTimestampMs()
        val sessionGen = synchronized(stateLock) {
            val gen = profileSessionGeneration.get()
            v3Items.clear()
            clearedAtMs.set(now)
            volatileEntries.clear()
            archivedWatchedIds.clear()
            archivedItems.clear()
            pendingArchiveDeletes.clear()
            volatileEntries["global_latest_timestamp"] = DesktopTypedEntry("long", now)
            markArchiveDirtyLocked()
            notifyMutation()
            gen
        }
        persistLedgerNow(effectiveEmail, expectedProfileSessionGeneration = sessionGen)
        if (effectiveEmail.isNotBlank()) {
            DesktopContinueWatchingSnapshotStore.writeSnapshot(
                effectiveEmail,
                ContinueWatchingDisplayData(
                    mediaId = "",
                    confirmedEmpty = true,
                    updatedAt = now
                )
            )
            DesktopContinueWatchingSnapshotStore.writeShelfSnapshot(
                userEmail = effectiveEmail,
                items = emptyList(),
                updatedAt = now,
                confirmedEmpty = true
            )
        }
        HeroSlotStateMachine.onContinueWatchingResolved(null, explicitClear = true)
        DesktopWatchHistorySync.pushClearedLedgerNow(effectiveEmail)
    }

    fun clearLocalHistory(email: String = "") {
        val effectiveEmail = resolveEffectiveEmail(email)
        val now = System.currentTimeMillis()
        clearInMemory(effectiveEmail)
        if (effectiveEmail.isNotBlank()) {
            synchronized(ledgerPersistLock) {
                DesktopHistoryLedgerDiskStore.delete(effectiveEmail)
            }
        }
        purgeAllLocalDiskCaches()
        synchronized(stateLock) {
            volatileEntries["global_latest_timestamp"] = DesktopTypedEntry("long", now)
            loadedLedgerProfileSanitized = DesktopProfileManager.sanitizeEmail(effectiveEmail)
            notifyMutation()
        }
        if (effectiveEmail.isNotBlank()) {
            DesktopContinueWatchingSnapshotStore.writeSnapshotAsync(
                effectiveEmail,
                ContinueWatchingDisplayData(
                    mediaId = "",
                    confirmedEmpty = true,
                    updatedAt = now
                )
            )
            DesktopContinueWatchingSnapshotStore.writeShelfSnapshotAsync(
                userEmail = effectiveEmail,
                items = emptyList(),
                updatedAt = now,
                confirmedEmpty = true
            )
        }
        HeroSlotStateMachine.onContinueWatchingResolved(null, explicitClear = true)
        // Intentionally local-only: do NOT push clearLocalHistory to Google Drive.
    }
}
