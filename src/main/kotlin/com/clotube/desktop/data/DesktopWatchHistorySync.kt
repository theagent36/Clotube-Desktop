package com.clotube.desktop.data

import com.clotube.desktop.auth.DesktopAuthManager
import com.clotube.desktop.network.DesktopNetworkMonitor
import com.clotube.desktop.ui.state.HeroSlotStateMachine
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport
import com.google.api.client.googleapis.json.GoogleJsonResponseException
import com.google.api.client.http.ByteArrayContent
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

enum class DesktopSyncPriority(val level: Int) {
    CRITICAL_WATCH_STATE(1),
    TIMESTAMPS_AND_SEEK(2),
    BACKGROUND_SYNC(3)
}

object DesktopWatchHistorySync {
    private const val ACTIVE_SYNC_FILE = "clotube_active_sync.json"
    private const val ARCHIVE_SYNC_FILE = "clotube_archive.json"
    private const val HISTORY_V3_FILE = DesktopHistoryLedgerV3.CLOUD_FILE_NAME
    private const val CLOUD_PULL_COOLDOWN_MS = 3_000L
    private const val PROGRESS_UPLOAD_INTERVAL_MS = 8_000L
    private const val MAX_V2_PAYLOAD_BYTES = 28 * 1024

    private val sharedHttpTransport by lazy { GoogleNetHttpTransport.newTrustedTransport() }
    private val sharedJsonFactory by lazy { GsonFactory.getDefaultInstance() }
    private val gson = GsonBuilder().disableHtmlEscaping().create()

    val syncScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val cachedV3FileId = AtomicReference<String?>(null)
    private val cachedActiveFileId = AtomicReference<String?>(null)
    private val cachedArchiveFileId = AtomicReference<String?>(null)
    private val cachedHistoryFolderId = AtomicReference<String?>(null)
    private val uploadMutex = Mutex()
    private val initialSyncMutex = Mutex()
    private val latchLock = Any()
    private var initialSyncDeferred = CompletableDeferred<Boolean>()
    @Volatile
    private var isInitialSyncInFlight = false
    @Volatile
    private var configuredEmailForSync = ""
    val hasCompletedInitialSyncFlow = MutableStateFlow(false)
    val hasCompletedInitialSync: Boolean get() = hasCompletedInitialSyncFlow.value
    private val lastUploadTime = AtomicLong(0L)
    private val isPullingFromCloud = AtomicBoolean(false)
    private val activeUploadCount = AtomicInteger(0)
    private val exitFlushExecuted = AtomicBoolean(false)
    private val lastCloudPullTimeMs = AtomicLong(0L)
    @Volatile
    private var debouncedProgressJob: Job? = null
    @Volatile
    private var backgroundPullJob: Job? = null

    fun isCloudHistorySyncEnabled(): Boolean = DesktopAppSettings.state.autoSyncHistory

    internal fun hasActiveUpload(): Boolean =
        activeUploadCount.get() > 0 || debouncedProgressJob?.isActive == true

    fun onAutoSyncToggled(enabled: Boolean) {
        if (!enabled) {
            debouncedProgressJob?.cancel()
            debouncedProgressJob = null
            stopAutoRecoveryWorker()
        } else if (activeUserEmail.isNotBlank() && DesktopNetworkMonitor.isOnline.value) {
            syncScope.launch {
                syncFromCloud(force = true)
            }
            startAutoRecoveryWorker(activeUserEmail) {
                DesktopAuthManager.getCredential(activeUserEmail)?.accessToken ?: activeAccessToken
            }
        }
    }

    @Volatile
    private var activeAccessToken: String = ""

    @Volatile
    private var activeUserEmail: String = ""

    fun configure(userEmail: String, accessToken: String) {
        val normalizedEmail = userEmail.trim()
        synchronized(latchLock) {
            if (!normalizedEmail.equals(configuredEmailForSync, ignoreCase = true)) {
                configuredEmailForSync = normalizedEmail
                initialSyncDeferred = CompletableDeferred()
                isInitialSyncInFlight = false
                hasCompletedInitialSyncFlow.value = false
            }
        }
        if (!normalizedEmail.equals(activeUserEmail, ignoreCase = true)) {
            invalidateCache()
            DesktopWatchHistoryManager.bindProfile(normalizedEmail)
        }
        activeUserEmail = normalizedEmail
        if (accessToken.isNotBlank()) {
            activeAccessToken = accessToken
        }
        DesktopWatchHistoryManager.purgeAllLocalDiskCaches()
    }

    suspend fun awaitOrTriggerInitialSync(
        email: String,
        accessToken: String,
        timeoutMs: Long = 4500L
    ): Boolean {
        val normalizedEmail = email.trim()
        if (normalizedEmail.isBlank()) return false
        if (!isCloudHistorySyncEnabled()) return false

        if (hasCompletedInitialSyncFlow.value && configuredEmailForSync.equals(normalizedEmail, ignoreCase = true)) {
            return true
        }

        if (!DesktopNetworkMonitor.isOnline.value) {
            return false
        }

        val currentProfileToken = if (activeUserEmail.equals(normalizedEmail, ignoreCase = true)) {
            activeAccessToken
        } else {
            ""
        }
        val credentialFallback = if (accessToken.isBlank() && currentProfileToken.isBlank()) {
            DesktopAuthManager.getCredential(normalizedEmail)
                ?: if (activeUserEmail.equals(normalizedEmail, ignoreCase = true)) {
                    DesktopAuthManager.getCredential()
                } else {
                    null
                }
        } else {
            null
        }
        val resolvedToken = accessToken.ifBlank { currentProfileToken }
            .ifBlank { credentialFallback?.accessToken.orEmpty() }
        if (resolvedToken.isBlank() && credentialFallback == null) {
            return false
        }

        var fastPathCompleted = false
        val deferredToAwait = initialSyncMutex.withLock {
            if (hasCompletedInitialSyncFlow.value && configuredEmailForSync.equals(normalizedEmail, ignoreCase = true)) {
                fastPathCompleted = true
                null
            } else {
                if (!configuredEmailForSync.equals(normalizedEmail, ignoreCase = true) ||
                    !activeUserEmail.equals(normalizedEmail, ignoreCase = true) ||
                    (resolvedToken.isNotBlank() && resolvedToken != activeAccessToken)
                ) {
                    configure(normalizedEmail, resolvedToken)
                }
                synchronized(latchLock) {
                    if (hasCompletedInitialSyncFlow.value && configuredEmailForSync.equals(normalizedEmail, ignoreCase = true)) {
                        fastPathCompleted = true
                        null
                    } else {
                        if (!isInitialSyncInFlight) {
                            if (initialSyncDeferred.isCompleted) {
                                initialSyncDeferred = CompletableDeferred()
                            }
                            isInitialSyncInFlight = true
                            val launchedDeferred = initialSyncDeferred
                            syncScope.launch {
                                try {
                                    while (isPullingFromCloud.get() && !launchedDeferred.isCompleted) {
                                        delay(50)
                                    }
                                    if (!launchedDeferred.isCompleted) {
                                        syncFromCloud(force = true, overrideToken = resolvedToken)
                                    }
                                } finally {
                                    synchronized(latchLock) {
                                        if (configuredEmailForSync.equals(normalizedEmail, ignoreCase = true) &&
                                            initialSyncDeferred === launchedDeferred &&
                                            !launchedDeferred.isCompleted
                                        ) {
                                            isInitialSyncInFlight = false
                                            launchedDeferred.complete(false)
                                        }
                                    }
                                }
                            }
                        }
                        initialSyncDeferred
                    }
                }
            }
        }

        if (fastPathCompleted || deferredToAwait == null) return true
        return withTimeoutOrNull(timeoutMs) { deferredToAwait.await() } ?: false
    }

    fun invalidateCache() {
        cachedV3FileId.set(null)
        cachedActiveFileId.set(null)
        cachedArchiveFileId.set(null)
        cachedHistoryFolderId.set(null)
        lastCloudPullTimeMs.set(0L)
    }

    fun isInternetAvailable(): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("8.8.8.8", 53), 1200)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun normalizeTimestampMs(raw: Long): Long {
        if (raw <= 0L) return 0L
        return DesktopContinueWatchingSnapshotStore.normalizeEpochMs(raw)
    }

    private fun buildDriveService(
        overrideToken: String = "",
        expectedEmail: String = activeUserEmail
    ): Drive? {
        return try {
            val credential = if (expectedEmail.isNotBlank()) {
                DesktopAuthManager.getCredential(expectedEmail)
            } else {
                null
            }
            val token = overrideToken.ifBlank { activeAccessToken }
            when {
                credential != null -> {
                    Drive.Builder(sharedHttpTransport, sharedJsonFactory, credential)
                        .setApplicationName("Clotube-Desktop")
                        .build()
                }
                token.isNotBlank() -> {
                    Drive.Builder(sharedHttpTransport, sharedJsonFactory) { request ->
                        request.headers.authorization = "Bearer $token"
                    }.setApplicationName("Clotube-Desktop").build()
                }
                else -> null
            }
        } catch (e: Exception) {
            println("[ClotubeSync] Failed building Drive client: ${e.message}")
            null
        }
    }

    private suspend fun resolveHistoryFolderId(drive: Drive): String {
        cachedHistoryFolderId.get()?.takeIf { it.isNotBlank() }?.let { return it }

        val hierarchyId = runCatching {
            DesktopDriveDirectoryManager.resolveHierarchy(drive).historyFolderId
        }.getOrNull()?.takeIf { it.isNotBlank() }

        val resolved = hierarchyId ?: findOrCreateHistoryFolderFallback(drive)
        cachedHistoryFolderId.set(resolved)
        return resolved
    }

    private fun findOrCreateHistoryFolderFallback(drive: Drive): String {
        val rootRes = drive.files().list()
            .setQ("mimeType = 'application/vnd.google-apps.folder' and (name = 'clotube' or name = 'Clotube') and trashed = false")
            .setFields("files(id)")
            .setSupportsAllDrives(true)
            .setIncludeItemsFromAllDrives(true)
            .setPageSize(5)
            .execute()
        val rootId = rootRes.files?.firstOrNull()?.id ?: run {
            val meta = com.google.api.services.drive.model.File().apply {
                name = "clotube"
                mimeType = "application/vnd.google-apps.folder"
            }
            drive.files().create(meta).setFields("id").setSupportsAllDrives(true).execute().id
        }

        val histRes = drive.files().list()
            .setQ("'$rootId' in parents and mimeType = 'application/vnd.google-apps.folder' and (name = 'History' or name = 'history') and trashed = false")
            .setFields("files(id)")
            .setSupportsAllDrives(true)
            .setIncludeItemsFromAllDrives(true)
            .setPageSize(5)
            .execute()
        return histRes.files?.firstOrNull()?.id ?: run {
            val meta = com.google.api.services.drive.model.File().apply {
                name = "History"
                mimeType = "application/vnd.google-apps.folder"
                parents = listOf(rootId)
            }
            drive.files().create(meta).setFields("id").setSupportsAllDrives(true).execute().id
        }
    }

    private fun findFileInHistoryFolder(drive: Drive, historyFolderId: String, fileName: String): String? {
        val scopedRes = drive.files().list()
            .setQ("'$historyFolderId' in parents and name = '$fileName' and trashed = false")
            .setOrderBy("modifiedTime desc")
            .setFields("files(id, parents, modifiedTime)")
            .setSupportsAllDrives(true)
            .setIncludeItemsFromAllDrives(true)
            .setPageSize(5)
            .execute()

        val scopedId = scopedRes.files?.firstOrNull()?.id
        if (!scopedId.isNullOrBlank()) return scopedId

        val globalRes = drive.files().list()
            .setQ("name = '$fileName' and trashed = false")
            .setOrderBy("modifiedTime desc")
            .setFields("files(id, parents, modifiedTime)")
            .setSupportsAllDrives(true)
            .setIncludeItemsFromAllDrives(true)
            .setPageSize(5)
            .execute()

        val globalMatch = globalRes.files?.firstOrNull()
        if (globalMatch != null && !globalMatch.id.isNullOrBlank()) {
            globalMatch.parents?.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                cachedHistoryFolderId.set(it)
            }
            return globalMatch.id
        }
        return null
    }

    private fun findAllFilesInHistoryFolder(drive: Drive, historyFolderId: String, fileName: String): List<String> {
        val scopedRes = drive.files().list()
            .setQ("'$historyFolderId' in parents and name = '$fileName' and trashed = false")
            .setOrderBy("modifiedTime desc")
            .setFields("files(id, parents, modifiedTime)")
            .setSupportsAllDrives(true)
            .setIncludeItemsFromAllDrives(true)
            .setPageSize(20)
            .execute()

        val scopedIds = scopedRes.files?.mapNotNull { it.id?.takeIf { id -> id.isNotBlank() } }.orEmpty()
        if (scopedIds.isNotEmpty()) return scopedIds.distinct()

        val globalRes = drive.files().list()
            .setQ("name = '$fileName' and trashed = false")
            .setOrderBy("modifiedTime desc")
            .setFields("files(id, parents, modifiedTime)")
            .setSupportsAllDrives(true)
            .setIncludeItemsFromAllDrives(true)
            .setPageSize(20)
            .execute()

        val globalFiles = globalRes.files.orEmpty()
        globalFiles.firstOrNull()?.parents?.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
            cachedHistoryFolderId.set(it)
        }
        return globalFiles.mapNotNull { it.id?.takeIf { id -> id.isNotBlank() } }.distinct()
    }

    private fun downloadAndMergeArchiveFiles(drive: Drive, historyFolderId: String): Pair<String?, ParsedArchiveSync> {
        val discoveredIds = linkedSetOf<String>()
        cachedArchiveFileId.get()?.takeIf { it.isNotBlank() }?.let { discoveredIds.add(it) }
        discoveredIds.addAll(findAllFilesInHistoryFolder(drive, historyFolderId, ARCHIVE_SYNC_FILE))

        val parsedList = mutableListOf<ParsedArchiveSync>()
        var primaryFileId: String? = null
        for (id in discoveredIds) {
            val raw = downloadJsonFile(drive, id)
            if (raw != null) {
                if (primaryFileId == null) primaryFileId = id
                parsedList.add(parseArchiveJson(raw))
            } else if (id == cachedArchiveFileId.get()) {
                cachedArchiveFileId.set(null)
            }
        }
        if (primaryFileId != null) {
            cachedArchiveFileId.set(primaryFileId)
        }
        return primaryFileId to mergeParsedArchives(parsedList)
    }

    private fun downloadRawBytes(drive: Drive, fileId: String): ByteArray? {
        return try {
            val out = ByteArrayOutputStream()
            drive.files().get(fileId)
                .setSupportsAllDrives(true)
                .executeMediaAndDownloadTo(out)
            out.toByteArray().takeIf { it.isNotEmpty() }
        } catch (e: GoogleJsonResponseException) {
            if (e.statusCode == 404) null else throw e
        }
    }

    private data class RemoteV3FetchResult(
        val primaryFileId: String?,
        val fileCount: Int,
        val mergedLedger: HistoryLedgerPayloadV3?
    )

    private fun downloadAndMergeV3Files(drive: Drive, historyFolderId: String): RemoteV3FetchResult {
        val discoveredIds = linkedSetOf<String>()
        cachedV3FileId.get()?.takeIf { it.isNotBlank() }?.let { discoveredIds.add(it) }
        discoveredIds.addAll(findAllFilesInHistoryFolder(drive, historyFolderId, HISTORY_V3_FILE))

        var primaryId: String? = null
        var validCount = 0
        var merged: HistoryLedgerPayloadV3? = null
        for (id in discoveredIds) {
            val bytes = downloadRawBytes(drive, id)
            if (bytes == null) {
                if (id == cachedV3FileId.get()) cachedV3FileId.set(null)
                continue
            }
            val parsed = runCatching { DesktopHistoryLedgerV3.decodeAuto(bytes) }.getOrNull() ?: continue
            if (primaryId == null) primaryId = id
            validCount++
            merged = if (merged == null) parsed else DesktopHistoryLedgerV3.mergeLedgers(merged, parsed)
        }
        if (primaryId != null) {
            cachedV3FileId.set(primaryId)
        }
        return RemoteV3FetchResult(primaryId, validCount, merged)
    }

    private fun migrateLegacyV2FromDrive(drive: Drive, historyFolderId: String): HistoryLedgerPayloadV3? {
        val activeFileId = cachedActiveFileId.get()
            ?: findFileInHistoryFolder(drive, historyFolderId, ACTIVE_SYNC_FILE)?.also {
                cachedActiveFileId.set(it)
            }
        val (_, parsedArchive) = downloadAndMergeArchiveFiles(drive, historyFolderId)
        val activeJson = activeFileId?.let { downloadJsonFile(drive, it) }
        val parsedActive = if (activeJson != null) parseActiveSyncJson(activeJson) else ParsedActiveSync(emptyMap(), 0L)
        if (parsedActive.entries.isEmpty() && parsedArchive.watchedIds.isEmpty() && parsedArchive.items.isEmpty()) {
            return null
        }
        return DesktopHistoryLedgerV3.fromV2Sources(
            activeEntries = parsedActive.entries,
            archiveIds = parsedArchive.watchedIds,
            archiveItems = parsedArchive.items,
            fallbackDeviceId = DesktopWatchHistoryManager.getLocalDeviceId()
        )
    }

    private fun downloadJsonFile(drive: Drive, fileId: String): String? {
        return try {
            val out = ByteArrayOutputStream()
            drive.files().get(fileId)
                .setSupportsAllDrives(true)
                .executeMediaAndDownloadTo(out)
            out.toString("UTF-8").takeIf { it.isNotBlank() }
        } catch (e: GoogleJsonResponseException) {
            if (e.statusCode == 404) null else throw e
        }
    }

    /**
     * Compatibility alias for existing callers (DesktopMoviePlayerScreen, DesktopSeriesDetailScreen, App).
     */
    suspend fun pullAndMerge(email: String, accessToken: String, force: Boolean = true): Boolean {
        if (email.isNotBlank() || accessToken.isNotBlank()) {
            configure(email, accessToken)
        }
        return syncFromCloud(force = force)
    }

    internal data class ParsedActiveSync(
        val entries: Map<String, DesktopTypedEntry>,
        val latestTimestampMs: Long
    )

    internal data class ParsedArchiveSync(
        val watchedIds: Set<String>,
        val items: Map<String, DesktopArchivedHistoryEntry>,
        val latestTimestampMs: Long,
        val latestItemTimestampMs: Long = 0L
    )

    internal data class BuiltActivePayload(
        val json: String,
        val activeIds: Set<String>,
        val overflowItems: List<DesktopArchivedHistoryEntry>,
        val overflowWatchedIds: Set<String>
    )

    /**
     * Phase 2 V3 Conflict-Free Item-Level LWW Sync against `clotube/History/clotube_history_v3.json.gz`.
     *
     * - Unions duplicate V3 files on Drive if multiple clients created one concurrently.
     * - Performs a one-time lossless migration from legacy V2 (`clotube_active_sync.json` +
     *   `clotube_archive.json`) when V3 does not yet exist on Drive (leaving V2 files intact as backup).
     * - Merges per item by `(ts, del, dev)` + `clearedAt` watermark so watching Show A on Desktop and
     *   Show B on Android never overwrites either device's history.
     * - Uploads back to Drive only when local state differs from Drive (or on first migration/dedup).
     */
    suspend fun syncFromCloud(force: Boolean = false, overrideToken: String = ""): Boolean = withContext(Dispatchers.IO) {
        if (!isCloudHistorySyncEnabled()) {
            return@withContext false
        }
        if (overrideToken.isNotBlank()) {
            activeAccessToken = overrideToken
        }
        val now = System.currentTimeMillis()
        if (!force && (now - lastCloudPullTimeMs.get() < CLOUD_PULL_COOLDOWN_MS)) {
            return@withContext true
        }
        if (!isPullingFromCloud.compareAndSet(false, true)) {
            return@withContext false
        }

        val (syncStartEmail, syncStartDeferred) = synchronized(latchLock) {
            configuredEmailForSync to initialSyncDeferred
        }
        var succeeded = false
        try {
            val email = activeUserEmail.ifBlank { DesktopProfileManager.getActiveEmail().orEmpty() }
            DesktopWatchHistoryManager.ensureLedgerLoaded(email)
            val startSessionGen = DesktopWatchHistoryManager.getProfileSessionGeneration()

            val drive = buildDriveService(overrideToken, expectedEmail = email) ?: return@withContext false
            val historyFolderId = resolveHistoryFolderId(drive)

            val v3Fetch = downloadAndMergeV3Files(drive, historyFolderId)
            val remoteV3Exists = v3Fetch.mergedLedger != null
            val remoteLedger = v3Fetch.mergedLedger ?: migrateLegacyV2FromDrive(drive, historyFolderId) ?: HistoryLedgerPayloadV3()

            // Recover newer cold-boot Hero snapshot if local ledger predates it
            val localSnap = if (email.isNotBlank()) DesktopContinueWatchingSnapshotStore.readSnapshot(email) else null
            val localSnapTs = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(localSnap?.updatedAt ?: 0L)
            val preMergeSnapshot = DesktopWatchHistoryManager.snapshotLedgerV3()

            if (localSnap != null &&
                !localSnap.confirmedEmpty &&
                localSnap.mediaId.isNotBlank() &&
                localSnapTs > maxOf(preMergeSnapshot.effectiveUpdatedAt(), remoteLedger.clearedAt)
            ) {
                val recovered = DesktopWatchHistoryManager.applySnapshotRecovery(
                    email = email,
                    snapshot = localSnap,
                    persistShelfSnapshot = false,
                    expectedProfileSessionGeneration = startSessionGen
                )
                if (!recovered) return@withContext false
            }

            val mergeResult = DesktopWatchHistoryManager.mergeAndApplyLedgerV3(
                email = email,
                remoteLedger = remoteLedger,
                expectedProfileSessionGeneration = startSessionGen,
                markDirtyIf = { _, _ -> !remoteV3Exists },
                persistIfChanged = true
            ) ?: return@withContext false

            val merged = mergeResult.merged
            val shouldUpload = !remoteV3Exists ||
                v3Fetch.fileCount > 1 ||
                mergeResult.wasDirty ||
                merged.differsFrom(remoteLedger)

            if (DesktopWatchHistoryManager.getProfileSessionGeneration() != startSessionGen) {
                return@withContext false
            }

            // Persist Continue Watching snapshots & Hero state from merged V3 table
            val cwItem = DesktopWatchHistoryManager.resolveLatestContinueWatching(email)
            val resolvedTs = merged.effectiveUpdatedAt()
            if (email.isNotBlank()) {
                val snapshotPayload = cwItem ?: ContinueWatchingDisplayData(
                    mediaId = "",
                    confirmedEmpty = true,
                    updatedAt = resolvedTs
                )
                DesktopContinueWatchingSnapshotStore.writeSnapshot(email, snapshotPayload)
                val cachedLib = DesktopLibraryCache.loadSync(email)
                val shelfItems = DesktopWatchHistoryManager.getContinueWatching(
                    email,
                    cachedLib?.movies.orEmpty(),
                    cachedLib?.series.orEmpty()
                )
                DesktopContinueWatchingSnapshotStore.writeShelfSnapshot(
                    userEmail = email,
                    items = shelfItems,
                    updatedAt = resolvedTs,
                    confirmedEmpty = shelfItems.isEmpty()
                )
            }
            HeroSlotStateMachine.onContinueWatchingResolved(
                item = cwItem,
                explicitClear = (cwItem == null)
            )

            if (shouldUpload && isCloudHistorySyncEnabled()) {
                val uploaded = uploadV3LedgerLockedSafe(
                    drive = drive,
                    historyFolderId = historyFolderId,
                    payload = merged,
                    priority = DesktopSyncPriority.CRITICAL_WATCH_STATE
                )
                if (uploaded) {
                    DesktopWatchHistoryManager.markLedgerUploaded(
                        email = email,
                        uploadedGeneration = mergeResult.genAtMerge,
                        expectedProfileSessionGeneration = startSessionGen
                    )
                }
            } else if (!mergeResult.wasDirty && !mergeResult.changedLocal) {
                DesktopWatchHistoryManager.markLedgerUploaded(
                    email = email,
                    uploadedGeneration = mergeResult.genAtMerge,
                    expectedProfileSessionGeneration = startSessionGen
                )
            }

            lastCloudPullTimeMs.set(System.currentTimeMillis())
            println("[ClotubeSync] V3 LWW sync ok: items=${merged.items.size}, remoteV3=$remoteV3Exists, uploaded=$shouldUpload, clearedAt=${merged.clearedAt}")
            succeeded = true
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("[ClotubeSync] V3 Drive sync failed: ${e.message}")
            false
        } finally {
            isPullingFromCloud.set(false)
            synchronized(latchLock) {
                if (configuredEmailForSync.equals(syncStartEmail, ignoreCase = true)) {
                    isInitialSyncInFlight = false
                    if (succeeded) {
                        hasCompletedInitialSyncFlow.value = true
                    }
                    syncStartDeferred.complete(succeeded)
                } else {
                    syncStartDeferred.complete(false)
                }
            }
        }
    }

    internal fun parseActiveSyncJson(remoteJson: String): ParsedActiveSync {
        val result = mutableMapOf<String, DesktopTypedEntry>()
        val root = JsonParser.parseString(remoteJson).asJsonObject
        val updatedAt = normalizeTimestampMs(optLong(root, "updatedAt") ?: 0L)
        var maxTs = updatedAt

        // 1. Parse watchedIds
        root.get("watchedIds")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { el ->
            if (el != null && !el.isJsonNull && el.isJsonPrimitive) {
                val wid = el.asString.trim()
                if (wid.isNotBlank()) {
                    result["${wid}_is_watched"] = DesktopTypedEntry("boolean", true)
                    result["${wid}_fraction"] = DesktopTypedEntry("float", 1.0f)
                }
            }
        }

        // 2. Parse active items (supports both compact keys t/p/d/ts/w/sid/sn/en and verbose keys)
        val activeTitlesById = mutableMapOf<String, String>()
        root.get("active")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { el ->
            if (el == null || !el.isJsonObject) return@forEach
            val obj = el.asJsonObject
            val id = optString(obj, "id")?.trim().orEmpty()
            if (id.isBlank()) return@forEach

            val title = optString(obj, "t") ?: optString(obj, "title") ?: ""
            val pos = optLong(obj, "p") ?: optLong(obj, "positionMs") ?: 0L
            val dur = optLong(obj, "d") ?: optLong(obj, "durationMs") ?: 0L
            val rawTs = optLong(obj, "ts") ?: optLong(obj, "timestamp") ?: optLong(obj, "timestampMs") ?: 0L
            val ts = normalizeTimestampMs(rawTs)
            if (ts > maxTs) maxTs = ts

            val isWatched = optBoolean(obj, "w") ?: optBoolean(obj, "isWatched") ?: false
            val seriesId = (optString(obj, "sid") ?: optString(obj, "seriesId"))?.trim()?.ifBlank { null }
            val sNum = optInt(obj, "sn") ?: optInt(obj, "s") ?: optInt(obj, "seasonNumber") ?: 0
            val eNum = optInt(obj, "en") ?: optInt(obj, "e") ?: optInt(obj, "episodeNumber") ?: 0
            val isSeries = !seriesId.isNullOrBlank() || sNum > 0 || eNum > 0
            val frac = if (isWatched) 1.0f else if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f

            if (title.isNotBlank()) activeTitlesById[id] = title

            result["${id}_title"] = DesktopTypedEntry("string", title)
            result["${id}_pos"] = DesktopTypedEntry("long", pos)
            result["${id}_dur"] = DesktopTypedEntry("long", dur)
            result["${id}_fraction"] = DesktopTypedEntry("float", frac)
            result["${id}_timestamp"] = DesktopTypedEntry("long", ts)
            result["${id}_is_watched"] = DesktopTypedEntry("boolean", isWatched)
            result["${id}_is_series"] = DesktopTypedEntry("boolean", isSeries)
            if (!seriesId.isNullOrBlank()) result["${id}_series_id"] = DesktopTypedEntry("string", seriesId)
            if (sNum > 0) result["${id}_season_num"] = DesktopTypedEntry("int", sNum)
            if (eNum > 0) result["${id}_episode_num"] = DesktopTypedEntry("int", eNum)
        }

        // 3. Parse resume pointers ("resume" map) and link directly onto target episodeId
        root.get("resume")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (seriesId, valEl) ->
            if (seriesId.isBlank() || valEl == null || !valEl.isJsonObject) return@forEach
            val obj = valEl.asJsonObject
            val epId = (optString(obj, "id") ?: optString(obj, "episodeId"))?.trim().orEmpty()
            if (epId.isBlank()) return@forEach

            val sNum = optInt(obj, "s") ?: optInt(obj, "sn") ?: optInt(obj, "seasonNumber") ?: 1
            val eNum = optInt(obj, "e") ?: optInt(obj, "en") ?: optInt(obj, "episodeNumber") ?: 1
            val pos = optLong(obj, "p") ?: optLong(obj, "positionMs") ?: 0L
            val dur = optLong(obj, "d") ?: optLong(obj, "durationMs") ?: 0L
            val ts = normalizeTimestampMs(
                optLong(obj, "ts") ?: optLong(obj, "timestamp") ?: optLong(obj, "timestampMs") ?: 0L
            )
            if (ts > maxTs) maxTs = ts

            val frac = if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
            val epTitle = activeTitlesById[epId].orEmpty()

            val p = "series_resume_${seriesId}"
            result["${p}_episode_id"] = DesktopTypedEntry("string", epId)
            result["${p}_season_num"] = DesktopTypedEntry("int", sNum)
            result["${p}_episode_num"] = DesktopTypedEntry("int", eNum)
            result["${p}_pos_ms"] = DesktopTypedEntry("long", pos)
            result["${p}_dur_ms"] = DesktopTypedEntry("long", dur)
            result["${p}_fraction"] = DesktopTypedEntry("float", frac)
            result["${p}_timestamp"] = DesktopTypedEntry("long", ts)
            if (epTitle.isNotBlank()) result["${p}_episode_title"] = DesktopTypedEntry("string", epTitle)

            val existingEpTs = (result["${epId}_timestamp"]?.value as? Number)?.toLong() ?: 0L
            if (ts >= existingEpTs) {
                val existingWatched = (result["${epId}_is_watched"]?.value as? Boolean) == true
                result["${epId}_timestamp"] = DesktopTypedEntry("long", ts)
                result["${epId}_pos"] = DesktopTypedEntry("long", pos)
                result["${epId}_dur"] = DesktopTypedEntry("long", dur)
                result["${epId}_fraction"] = DesktopTypedEntry("float", frac)
                val isCompleted = dur > 0L && pos >= (dur * 0.90f)
                result["${epId}_is_watched"] = DesktopTypedEntry("boolean", existingWatched || isCompleted)
            }
            result["${epId}_is_series"] = DesktopTypedEntry("boolean", true)
            result["${epId}_series_id"] = DesktopTypedEntry("string", seriesId)
            if (sNum > 0) result["${epId}_season_num"] = DesktopTypedEntry("int", sNum)
            if (eNum > 0) result["${epId}_episode_num"] = DesktopTypedEntry("int", eNum)
            if (epTitle.isNotBlank() && !result.containsKey("${epId}_title")) {
                result["${epId}_title"] = DesktopTypedEntry("string", epTitle)
            }
        }

        if (maxTs > 0L) {
            result["global_latest_timestamp"] = DesktopTypedEntry("long", maxTs)
        }

        return ParsedActiveSync(entries = result, latestTimestampMs = maxTs)
    }

    internal fun mergeParsedArchives(archives: List<ParsedArchiveSync>): ParsedArchiveSync {
        val mergedIds = LinkedHashSet<String>()
        val mergedItems = LinkedHashMap<String, DesktopArchivedHistoryEntry>()
        var maxRootTs = 0L
        var maxItemTs = 0L

        for (archive in archives) {
            maxRootTs = maxOf(maxRootTs, archive.latestTimestampMs)
            maxItemTs = maxOf(maxItemTs, archive.latestItemTimestampMs)
            mergedIds.addAll(archive.watchedIds)
            for ((id, item) in archive.items) {
                val existing = mergedItems[id]
                val itemTs = normalizeTimestampMs(item.timestamp)
                val existingTs = normalizeTimestampMs(existing?.timestamp ?: 0L)
                if (existing == null || itemTs >= existingTs) {
                    mergedItems[id] = item
                }
            }
        }
        for (item in mergedItems.values) {
            if (item.isWatched) {
                mergedIds.add(item.id)
            } else {
                mergedIds.remove(item.id)
            }
        }
        return ParsedArchiveSync(
            watchedIds = mergedIds,
            items = mergedItems,
            latestTimestampMs = maxOf(maxRootTs, maxItemTs),
            latestItemTimestampMs = maxItemTs
        )
    }

    internal fun parseArchiveJson(archiveJson: String): ParsedArchiveSync {
        val ids = mutableSetOf<String>()
        val items = mutableMapOf<String, DesktopArchivedHistoryEntry>()
        var rootUpdatedAt = 0L
        var maxItemTs = 0L
        try {
            val root = JsonParser.parseString(archiveJson).asJsonObject
            rootUpdatedAt = normalizeTimestampMs(optLong(root, "updatedAt") ?: 0L)

            root.get("watchedIds")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { el ->
                if (el != null && !el.isJsonNull && el.isJsonPrimitive) {
                    val id = el.asString.trim()
                    if (id.isNotBlank()) ids.add(id)
                }
            }
            root.get("items")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { el ->
                if (el == null || !el.isJsonObject) return@forEach
                val obj = el.asJsonObject
                val id = optString(obj, "id")?.trim().orEmpty()
                if (id.isBlank()) return@forEach

                val title = optString(obj, "t") ?: optString(obj, "title") ?: ""
                val pos = optLong(obj, "p") ?: optLong(obj, "positionMs") ?: 0L
                val dur = optLong(obj, "d") ?: optLong(obj, "durationMs") ?: 0L
                val ts = normalizeTimestampMs(
                    optLong(obj, "ts") ?: optLong(obj, "timestamp") ?: optLong(obj, "timestampMs") ?: 0L
                )
                if (ts > maxItemTs) maxItemTs = ts

                val isWatched = optBoolean(obj, "w") ?: optBoolean(obj, "isWatched") ?: true
                val seriesId = (optString(obj, "sid") ?: optString(obj, "seriesId"))?.trim()?.ifBlank { null }
                val sNum = optInt(obj, "sn") ?: optInt(obj, "s") ?: optInt(obj, "seasonNumber") ?: 0
                val eNum = optInt(obj, "en") ?: optInt(obj, "e") ?: optInt(obj, "episodeNumber") ?: 0

                if (isWatched) ids.add(id)
                items[id] = DesktopArchivedHistoryEntry(
                    id = id,
                    title = title,
                    positionMs = pos,
                    durationMs = dur,
                    timestamp = ts,
                    isWatched = isWatched,
                    seriesId = seriesId,
                    seasonNumber = sNum,
                    episodeNumber = eNum
                )
            }
        } catch (e: Exception) {
            println("[ClotubeSync] Could not parse $ARCHIVE_SYNC_FILE: ${e.message}")
        }
        return ParsedArchiveSync(
            watchedIds = ids,
            items = items,
            latestTimestampMs = if (items.isNotEmpty()) maxItemTs else maxOf(rootUpdatedAt, maxItemTs),
            latestItemTimestampMs = maxItemTs
        )
    }

    private fun optString(obj: JsonObject, key: String): String? {
        val el: JsonElement = obj.get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        return runCatching { el.asString }.getOrNull()
    }

    private fun optLong(obj: JsonObject, key: String): Long? {
        val el: JsonElement = obj.get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        return runCatching { el.asLong }.getOrNull()
    }

    private fun optInt(obj: JsonObject, key: String): Int? {
        val el: JsonElement = obj.get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        return runCatching { el.asInt }.getOrNull()
    }

    private fun optBoolean(obj: JsonObject, key: String): Boolean? {
        val el: JsonElement = obj.get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        return runCatching { el.asBoolean }.getOrNull()
    }

    internal fun buildActiveSyncPayload(
        entries: Map<String, DesktopTypedEntry>,
        maxPayloadBytes: Int = MAX_V2_PAYLOAD_BYTES
    ): BuiltActivePayload {
        val itemSuffixes = listOf(
            "_title", "_pos", "_dur", "_fraction", "_timestamp",
            "_is_watched", "_is_series", "_series_id", "_season_num", "_episode_num"
        )
        val itemIds = linkedSetOf<String>()
        val seriesResumeIds = linkedSetOf<String>()

        for (key in entries.keys) {
            if (key.startsWith("series_resume_") && key.endsWith("_episode_id")) {
                val sid = key.removePrefix("series_resume_").removeSuffix("_episode_id")
                if (sid.isNotBlank()) seriesResumeIds.add(sid)
                continue
            }
            if (key.startsWith("series_resume_") || key.startsWith("global_")) continue
            val suffix = itemSuffixes.firstOrNull { key.endsWith(it) } ?: continue
            val id = key.removeSuffix(suffix)
            if (id.isNotBlank()) itemIds.add(id)
        }

        val watchedArr = JsonArray()
        val activeArr = JsonArray()
        val includedActiveIds = LinkedHashSet<String>()
        val overflowItems = mutableListOf<DesktopArchivedHistoryEntry>()
        val overflowWatchedIds = LinkedHashSet<String>()
        var maxPayloadTs = normalizeTimestampMs(
            (entries["global_latest_timestamp"]?.value as? Number)?.toLong() ?: 0L
        )

        data class PreparedItem(
            val id: String,
            val ts: Long,
            val entry: DesktopArchivedHistoryEntry,
            val jsonObj: JsonObject
        )

        val sortedItems = itemIds.mapNotNull { id ->
            val title = (entries["${id}_title"]?.value as? String).orEmpty()
            val pos = (entries["${id}_pos"]?.value as? Number)?.toLong() ?: 0L
            val dur = (entries["${id}_dur"]?.value as? Number)?.toLong() ?: 0L
            val frac = (entries["${id}_fraction"]?.value as? Number)?.toFloat() ?: 0f
            val ts = normalizeTimestampMs((entries["${id}_timestamp"]?.value as? Number)?.toLong() ?: 0L)
            if (ts > maxPayloadTs) maxPayloadTs = ts

            val explicitWatched = entries["${id}_is_watched"]?.value as? Boolean
            val isWatched = explicitWatched ?: (frac >= 0.90f)
            val seriesId = (entries["${id}_series_id"]?.value as? String)?.ifBlank { null }
            val sNum = (entries["${id}_season_num"]?.value as? Number)?.toInt() ?: 0
            val eNum = (entries["${id}_episode_num"]?.value as? Number)?.toInt() ?: 0

            if (ts <= 0L && pos <= 0L && dur <= 0L && !isWatched) return@mapNotNull null

            val archivedCopy = DesktopArchivedHistoryEntry(
                id = id,
                title = title,
                positionMs = pos,
                durationMs = dur,
                timestamp = ts,
                isWatched = isWatched,
                seriesId = seriesId,
                seasonNumber = sNum,
                episodeNumber = eNum
            )
            val jsonObj = JsonObject().apply {
                addProperty("id", id)
                addProperty("t", title)
                addProperty("p", pos)
                addProperty("d", dur)
                addProperty("ts", ts)
                addProperty("w", isWatched)
                if (!seriesId.isNullOrBlank()) addProperty("sid", seriesId)
                if (sNum > 0) addProperty("sn", sNum)
                if (eNum > 0) addProperty("en", eNum)
            }
            PreparedItem(id, ts, archivedCopy, jsonObj)
        }.sortedByDescending { it.ts }

        var payloadFull = false
        for (item in sortedItems) {
            if (!payloadFull) {
                activeArr.add(item.jsonObj)
                if (gson.toJson(activeArr).toByteArray(Charsets.UTF_8).size > maxPayloadBytes) {
                    activeArr.remove(activeArr.size() - 1)
                    payloadFull = true
                } else {
                    includedActiveIds.add(item.id)
                    if (item.entry.isWatched) watchedArr.add(item.id)
                    continue
                }
            }
            overflowItems.add(item.entry)
            if (item.entry.isWatched) {
                overflowWatchedIds.add(item.id)
            }
        }

        val resumeObj = JsonObject()
        for (sid in seriesResumeIds) {
            val prefix = "series_resume_$sid"
            val epId = (entries["${prefix}_episode_id"]?.value as? String)?.trim().orEmpty()
            if (epId.isBlank()) continue
            val sNum = (entries["${prefix}_season_num"]?.value as? Number)?.toInt() ?: 1
            val eNum = (entries["${prefix}_episode_num"]?.value as? Number)?.toInt() ?: 1
            val posMs = (entries["${prefix}_pos_ms"]?.value as? Number)?.toLong() ?: 0L
            val durMs = (entries["${prefix}_dur_ms"]?.value as? Number)?.toLong() ?: 0L
            val ts = normalizeTimestampMs((entries["${prefix}_timestamp"]?.value as? Number)?.toLong() ?: 0L)
            if (ts > maxPayloadTs) maxPayloadTs = ts

            resumeObj.add(sid, JsonObject().apply {
                addProperty("id", epId)
                addProperty("s", sNum)
                addProperty("e", eNum)
                addProperty("p", posMs)
                addProperty("d", durMs)
                addProperty("ts", ts)
            })
        }

        val effectiveUpdatedAt = if (maxPayloadTs > 0L) maxPayloadTs else System.currentTimeMillis()
        val root = JsonObject().apply {
            addProperty("v", 2)
            addProperty("updatedAt", effectiveUpdatedAt)
            add("active", activeArr)
            add("resume", resumeObj)
            add("watchedIds", watchedArr)
        }
        return BuiltActivePayload(
            json = gson.toJson(root),
            activeIds = includedActiveIds,
            overflowItems = overflowItems,
            overflowWatchedIds = overflowWatchedIds
        )
    }

    internal fun mergeArchiveState(
        remoteParsed: ParsedArchiveSync,
        localArchivedItems: Map<String, DesktopArchivedHistoryEntry>,
        localArchivedIds: Set<String>,
        activeSnapshot: Map<String, DesktopTypedEntry>,
        overflowItems: List<DesktopArchivedHistoryEntry>,
        overflowWatchedIds: Set<String>,
        pendingArchiveDeletes: Set<String>
    ): Pair<Set<String>, Map<String, DesktopArchivedHistoryEntry>> {
        val mergedItems = LinkedHashMap<String, DesktopArchivedHistoryEntry>()
        for ((id, remoteItem) in remoteParsed.items) {
            if (id in pendingArchiveDeletes) continue
            mergedItems[id] = remoteItem
        }

        fun upsertItem(item: DesktopArchivedHistoryEntry) {
            if (item.id in pendingArchiveDeletes) return
            val existing = mergedItems[item.id]
            val itemTs = normalizeTimestampMs(item.timestamp)
            val existingTs = normalizeTimestampMs(existing?.timestamp ?: 0L)
            if (existing == null || itemTs >= existingTs) {
                mergedItems[item.id] = item
            }
        }

        localArchivedItems.values.forEach(::upsertItem)
        overflowItems.forEach(::upsertItem)

        // Mirror currently watched active items into archive as a durable backup so
        // truncations or single-file overwrites never lose completed episodes.
        val activeWatchedSuffix = "_is_watched"
        val unwatchedOverrides = mutableSetOf<String>()
        val activeIds = activeSnapshot.keys
            .filter { it.endsWith(activeWatchedSuffix) && !it.startsWith("series_resume_") && !it.startsWith("global_") }
            .map { it.removeSuffix(activeWatchedSuffix) }
            .distinct()

        for (id in activeIds) {
            if (id in pendingArchiveDeletes) continue
            val isWatched = activeSnapshot["${id}_is_watched"]?.value as? Boolean ?: continue
            val ts = normalizeTimestampMs((activeSnapshot["${id}_timestamp"]?.value as? Number)?.toLong() ?: 0L)
            if (isWatched) {
                upsertItem(
                    DesktopArchivedHistoryEntry(
                        id = id,
                        title = (activeSnapshot["${id}_title"]?.value as? String).orEmpty(),
                        positionMs = (activeSnapshot["${id}_pos"]?.value as? Number)?.toLong() ?: 0L,
                        durationMs = (activeSnapshot["${id}_dur"]?.value as? Number)?.toLong() ?: 0L,
                        timestamp = ts,
                        isWatched = true,
                        seriesId = (activeSnapshot["${id}_series_id"]?.value as? String)?.ifBlank { null },
                        seasonNumber = (activeSnapshot["${id}_season_num"]?.value as? Number)?.toInt() ?: 0,
                        episodeNumber = (activeSnapshot["${id}_episode_num"]?.value as? Number)?.toInt() ?: 0
                    )
                )
            } else {
                val remoteTs = normalizeTimestampMs(mergedItems[id]?.timestamp ?: 0L)
                if (ts >= remoteTs) {
                    mergedItems.remove(id)
                    unwatchedOverrides.add(id)
                }
            }
        }

        val mergedIds = LinkedHashSet<String>()
        remoteParsed.watchedIds.filterTo(mergedIds) { it !in pendingArchiveDeletes && it !in unwatchedOverrides }
        localArchivedIds.filterTo(mergedIds) { it !in pendingArchiveDeletes && it !in unwatchedOverrides }
        overflowWatchedIds.filterTo(mergedIds) { it !in pendingArchiveDeletes }
        for (item in mergedItems.values) {
            if (item.isWatched) {
                mergedIds.add(item.id)
            } else {
                mergedIds.remove(item.id)
            }
        }
        return mergedIds to mergedItems
    }

    internal fun buildArchiveJsonString(
        archiveIds: Set<String>,
        archivedItems: Map<String, DesktopArchivedHistoryEntry>
    ): String {
        val arr = JsonArray()
        archiveIds.sorted().forEach { arr.add(it) }

        val itemsArr = JsonArray()
        var maxItemTs = 0L
        archivedItems.values.sortedByDescending { it.timestamp }.forEach { item ->
            val normalizedTs = normalizeTimestampMs(item.timestamp)
            if (normalizedTs > maxItemTs) maxItemTs = normalizedTs
            itemsArr.add(JsonObject().apply {
                addProperty("id", item.id)
                addProperty("t", item.title)
                addProperty("p", item.positionMs)
                addProperty("d", item.durationMs)
                addProperty("ts", normalizedTs)
                addProperty("w", item.isWatched)
                if (!item.seriesId.isNullOrBlank()) addProperty("sid", item.seriesId)
                if (item.seasonNumber > 0) addProperty("sn", item.seasonNumber)
                if (item.episodeNumber > 0) addProperty("en", item.episodeNumber)
            })
        }

        val root = JsonObject().apply {
            addProperty("v", 2)
            addProperty("updatedAt", maxItemTs)
            add("watchedIds", arr)
            add("items", itemsArr)
        }
        return gson.toJson(root)
    }

    private suspend fun uploadV3LedgerLockedSafe(
        drive: Drive,
        historyFolderId: String,
        payload: HistoryLedgerPayloadV3,
        priority: DesktopSyncPriority
    ): Boolean {
        activeUploadCount.incrementAndGet()
        try {
            return uploadMutex.withLock {
                upsertBinaryHistoryFile(
                    drive = drive,
                    historyFolderId = historyFolderId,
                    fileName = HISTORY_V3_FILE,
                    cachedIdRef = cachedV3FileId,
                    mimeType = "application/gzip",
                    bytes = DesktopHistoryLedgerV3.encodeGzip(payload),
                    priority = priority
                )
            }
        } finally {
            activeUploadCount.decrementAndGet()
        }
    }

    suspend fun pushClearedLedgerNow(email: String = ""): Boolean {
        val effectiveEmail = email.ifBlank { activeUserEmail }.ifBlank { DesktopProfileManager.getActiveEmail().orEmpty() }
        if (effectiveEmail.isNotBlank() && effectiveEmail != activeUserEmail) {
            configure(effectiveEmail, activeAccessToken)
        }
        if (!isCloudHistorySyncEnabled()) return false
        val ok = executeDirectUpload(DesktopSyncPriority.CRITICAL_WATCH_STATE, updateArchive = true)
        if (ok) {
            // Delete legacy V2 files so fresh devices don't re-migrate pre-clear history
            runCatching {
                val drive = buildDriveService(expectedEmail = effectiveEmail) ?: return@runCatching
                val historyFolderId = resolveHistoryFolderId(drive)
                listOf(
                    ACTIVE_SYNC_FILE to cachedActiveFileId,
                    ARCHIVE_SYNC_FILE to cachedArchiveFileId
                ).forEach { (fileName, ref) ->
                    val id = ref.get() ?: findFileInHistoryFolder(drive, historyFolderId, fileName)
                    if (id != null) {
                        runCatching {
                            drive.files().delete(id).setSupportsAllDrives(true).execute()
                            println("[ClotubeSync] Deleted legacy $fileName after V3 clear ($id)")
                        }
                    }
                }
                cachedActiveFileId.set(null)
                cachedArchiveFileId.set(null)
            }
        }
        return ok
    }

    suspend fun executeDirectUpload(
        priority: DesktopSyncPriority = DesktopSyncPriority.CRITICAL_WATCH_STATE,
        @Suppress("UNUSED_PARAMETER") updateArchive: Boolean = false,
        overrideToken: String = ""
    ): Boolean {
        activeUploadCount.incrementAndGet()
        try {
            return uploadMutex.withLock {
                withContext(NonCancellable + Dispatchers.IO) {
                    val email = activeUserEmail.ifBlank { DesktopProfileManager.getActiveEmail().orEmpty() }
                    val startSessionGen = DesktopWatchHistoryManager.getProfileSessionGeneration()
                    DesktopWatchHistoryManager.flushLocalLedgerBlocking(
                        email = email,
                        expectedProfileSessionGeneration = startSessionGen
                    )
                    if (!isCloudHistorySyncEnabled()) return@withContext false
                    try {
                        val drive = buildDriveService(overrideToken, expectedEmail = email) ?: return@withContext false
                        val historyFolderId = resolveHistoryFolderId(drive)

                        // Pre-pull & CRDT merge atomically against the current local ledger so concurrent
                        // local writes while downloading are never overwritten or acknowledged as uploaded.
                        val v3Fetch = downloadAndMergeV3Files(drive, historyFolderId)
                        val remoteV3Exists = v3Fetch.mergedLedger != null
                        val remoteLedger = v3Fetch.mergedLedger ?: migrateLegacyV2FromDrive(drive, historyFolderId) ?: HistoryLedgerPayloadV3()
                        val mergeResult = DesktopWatchHistoryManager.mergeAndApplyLedgerV3(
                            email = email,
                            remoteLedger = remoteLedger,
                            expectedProfileSessionGeneration = startSessionGen,
                            persistIfChanged = true
                        ) ?: return@withContext false
                        val merged = mergeResult.merged

                        if (remoteV3Exists && v3Fetch.fileCount == 1 && !merged.differsFrom(remoteLedger)) {
                            val acked = DesktopWatchHistoryManager.markLedgerUploaded(
                                email = email,
                                uploadedGeneration = mergeResult.genAtMerge,
                                expectedProfileSessionGeneration = startSessionGen
                            )
                            if (acked) {
                                lastUploadTime.set(System.currentTimeMillis())
                            }
                            return@withContext acked
                        }

                        val gzippedBytes = DesktopHistoryLedgerV3.encodeGzip(merged)
                        val ok = upsertBinaryHistoryFile(
                            drive = drive,
                            historyFolderId = historyFolderId,
                            fileName = HISTORY_V3_FILE,
                            cachedIdRef = cachedV3FileId,
                            mimeType = "application/gzip",
                            bytes = gzippedBytes,
                            priority = priority
                        )
                        if (ok) {
                            val acked = DesktopWatchHistoryManager.markLedgerUploaded(
                                email = email,
                                uploadedGeneration = mergeResult.genAtMerge,
                                expectedProfileSessionGeneration = startSessionGen
                            )
                            if (acked) {
                                lastUploadTime.set(System.currentTimeMillis())
                                println("[ClotubeSync] V3 upload ok (${gzippedBytes.size} bytes gzipped, ${merged.items.size} items)")
                            }
                        }
                        ok
                    } catch (e: Exception) {
                        println("[ClotubeSync] Direct V3 Drive upload failed: ${e.message}")
                        false
                    }
                }
            }
        } finally {
            activeUploadCount.decrementAndGet()
        }
    }

    private fun upsertBinaryHistoryFile(
        drive: Drive,
        historyFolderId: String,
        fileName: String,
        cachedIdRef: AtomicReference<String?>,
        mimeType: String,
        bytes: ByteArray,
        priority: DesktopSyncPriority
    ): Boolean {
        val mediaContent = ByteArrayContent(mimeType, bytes)
        var fileId = cachedIdRef.get() ?: findFileInHistoryFolder(drive, historyFolderId, fileName)
        if (fileId != null) {
            try {
                drive.files().update(fileId, null, mediaContent)
                    .setSupportsAllDrives(true)
                    .execute()
                cachedIdRef.set(fileId)
                println("[ClotubeSync] SUCCESS! [${priority.name}] Updated $fileName directly on Drive ($fileId)")
                return true
            } catch (e: GoogleJsonResponseException) {
                if (e.statusCode == 404 || e.statusCode == 403) {
                    cachedIdRef.set(null)
                    fileId = null
                } else {
                    throw e
                }
            }
        }

        val metadata = com.google.api.services.drive.model.File().apply {
            name = fileName
            this.mimeType = mimeType
            parents = listOf(historyFolderId)
        }
        val created = drive.files().create(metadata, mediaContent)
            .setSupportsAllDrives(true)
            .execute()
        cachedIdRef.set(created.id)
        println("[ClotubeSync] SUCCESS! [${priority.name}] Created $fileName directly on Drive (${created.id})")
        return true
    }

    private fun upsertHistoryFile(
        drive: Drive,
        historyFolderId: String,
        fileName: String,
        cachedIdRef: AtomicReference<String?>,
        mediaContent: ByteArrayContent,
        priority: DesktopSyncPriority
    ): Boolean {
        var fileId = cachedIdRef.get() ?: findFileInHistoryFolder(drive, historyFolderId, fileName)
        if (fileId != null) {
            try {
                drive.files().update(fileId, null, mediaContent)
                    .setSupportsAllDrives(true)
                    .execute()
                cachedIdRef.set(fileId)
                println("[ClotubeSync] SUCCESS! [${priority.name}] Updated $fileName directly on Drive ($fileId)")
                return true
            } catch (e: GoogleJsonResponseException) {
                if (e.statusCode == 404 || e.statusCode == 403) {
                    cachedIdRef.set(null)
                    fileId = null
                } else {
                    throw e
                }
            }
        }

        val metadata = com.google.api.services.drive.model.File().apply {
            name = fileName
            mimeType = "application/json"
            parents = listOf(historyFolderId)
        }
        val created = drive.files().create(metadata, mediaContent)
            .setSupportsAllDrives(true)
            .execute()
        cachedIdRef.set(created.id)
        println("[ClotubeSync] SUCCESS! [${priority.name}] Created $fileName directly on Drive (${created.id})")
        return true
    }

    /**
     * Compatibility alias for existing Desktop callers.
     */
    suspend fun pushLocalHistory(email: String, accessToken: String, force: Boolean = false): Boolean {
        if (email.isNotBlank() || accessToken.isNotBlank()) {
            configure(email, accessToken)
        }
        if (!isCloudHistorySyncEnabled()) return false
        return executeDirectUpload(
            priority = if (force) DesktopSyncPriority.CRITICAL_WATCH_STATE else DesktopSyncPriority.TIMESTAMPS_AND_SEEK,
            updateArchive = DesktopWatchHistoryManager.isArchiveDirty(),
            overrideToken = accessToken
        )
    }

    fun pushHistoryAsync(force: Boolean = false, updateArchive: Boolean = false) {
        if (updateArchive) {
            DesktopWatchHistoryManager.markArchiveDirty()
        }
        if (!isCloudHistorySyncEnabled()) {
            debouncedProgressJob?.cancel()
            debouncedProgressJob = null
            return
        }
        if (force) {
            debouncedProgressJob?.cancel()
            activeUploadCount.incrementAndGet()
            syncScope.launch {
                try {
                    executeDirectUpload(
                        DesktopSyncPriority.CRITICAL_WATCH_STATE,
                        updateArchive = updateArchive || DesktopWatchHistoryManager.isArchiveDirty()
                    )
                } finally {
                    activeUploadCount.decrementAndGet()
                }
            }
        } else {
            val now = System.currentTimeMillis()
            if (now - lastUploadTime.get() >= PROGRESS_UPLOAD_INTERVAL_MS) {
                debouncedProgressJob?.cancel()
                activeUploadCount.incrementAndGet()
                syncScope.launch {
                    try {
                        executeDirectUpload(
                            DesktopSyncPriority.TIMESTAMPS_AND_SEEK,
                            updateArchive = DesktopWatchHistoryManager.isArchiveDirty()
                        )
                    } finally {
                        activeUploadCount.decrementAndGet()
                    }
                }
                return
            }
            if (debouncedProgressJob?.isActive == true) return
            debouncedProgressJob = syncScope.launch {
                delay(PROGRESS_UPLOAD_INTERVAL_MS)
                executeDirectUpload(
                    DesktopSyncPriority.TIMESTAMPS_AND_SEEK,
                    updateArchive = DesktopWatchHistoryManager.isArchiveDirty()
                )
            }
        }
    }

    fun flushBlockingOnWindowClose(isProcessExit: Boolean = false) {
        if (isProcessExit && !exitFlushExecuted.compareAndSet(false, true)) return
        debouncedProgressJob?.cancel()
        val email = activeUserEmail.ifBlank { DesktopProfileManager.getActiveEmail().orEmpty() }
        if (email.isNotBlank()) {
            DesktopWatchHistoryManager.flushLocalLedgerBlocking(email)
            val latestTs = DesktopWatchHistoryManager.getLatestTimestampMs()
            val cachedLib = DesktopLibraryCache.loadSync(email)
            val cachedMovies = cachedLib?.movies.orEmpty()
            val cachedSeries = cachedLib?.series.orEmpty()
            val latestCw = DesktopWatchHistoryManager.resolveLatestContinueWatching(email, cachedMovies, cachedSeries)
            val snapshotPayload = latestCw ?: ContinueWatchingDisplayData(
                mediaId = "",
                confirmedEmpty = true,
                updatedAt = latestTs
            )
            DesktopContinueWatchingSnapshotStore.writeSnapshotBlocking(email, snapshotPayload)

            val shelfItems = DesktopWatchHistoryManager.getContinueWatching(email, cachedMovies, cachedSeries)
            DesktopContinueWatchingSnapshotStore.writeShelfSnapshotBlocking(
                userEmail = email,
                items = shelfItems,
                updatedAt = latestTs,
                confirmedEmpty = shelfItems.isEmpty()
            )
        }

        val hasHistoryToUpload = isCloudHistorySyncEnabled() && (
            DesktopWatchHistoryManager.snapshotEntries().isNotEmpty() ||
                DesktopWatchHistoryManager.getLatestTimestampMs() > 0L
            )
        val hasWatchlistToUpload = email.isNotBlank() && DesktopWatchlistSync.hasPendingPush()
        if (!hasHistoryToUpload && !hasWatchlistToUpload) return
        if (!isInternetAvailable()) return

        val timeoutMs = if (isProcessExit) 2000L else 4500L
        runCatching {
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(timeoutMs) {
                    coroutineScope {
                        if (hasHistoryToUpload) {
                            launch {
                                executeDirectUpload(
                                    DesktopSyncPriority.CRITICAL_WATCH_STATE,
                                    updateArchive = DesktopWatchHistoryManager.isArchiveDirty()
                                )
                            }
                        }
                        if (hasWatchlistToUpload) {
                            launch {
                                DesktopWatchlistSync.pushLocalWatchlist(email, "")
                            }
                        }
                    }
                }
            }
        }
    }

    fun startAutoRecoveryWorker(
        email: String = "",
        accessToken: String = "",
        tokenProvider: (() -> String)? = null
    ) {
        val effectiveToken = if (accessToken.isNotBlank()) accessToken else tokenProvider?.invoke().orEmpty()
        if (email.isNotBlank() || effectiveToken.isNotBlank()) {
            configure(email, effectiveToken)
        }
        if (!isCloudHistorySyncEnabled()) {
            stopAutoRecoveryWorker()
            return
        }
        if (backgroundPullJob?.isActive == true) return
        backgroundPullJob = syncScope.launch {
            while (isActive) {
                delay(30_000L)
                if (!isCloudHistorySyncEnabled()) {
                    continue
                }
                val currentToken = tokenProvider?.invoke().orEmpty()
                if (currentToken.isNotBlank()) {
                    activeAccessToken = currentToken
                }
                if (activeUserEmail.isNotBlank() && isInternetAvailable()) {
                    syncFromCloud(force = false)
                }
            }
        }
    }

    fun stopAutoRecoveryWorker() {
        backgroundPullJob?.cancel()
        backgroundPullJob = null
    }

    suspend fun deleteRemoteHistoryFiles(): Boolean = uploadMutex.withLock {
        withContext(NonCancellable + Dispatchers.IO) {
            if (!isCloudHistorySyncEnabled()) return@withContext false
            try {
                val email = activeUserEmail.ifBlank { DesktopProfileManager.getActiveEmail().orEmpty() }
                val drive = buildDriveService(expectedEmail = email) ?: return@withContext false
                val historyFolderId = resolveHistoryFolderId(drive)
                listOf(
                    HISTORY_V3_FILE to cachedV3FileId,
                    ACTIVE_SYNC_FILE to cachedActiveFileId,
                    ARCHIVE_SYNC_FILE to cachedArchiveFileId
                ).forEach { (fileName, ref) ->
                    val id = ref.get() ?: findFileInHistoryFolder(drive, historyFolderId, fileName)
                    if (id != null) {
                        runCatching {
                            drive.files().delete(id).setSupportsAllDrives(true).execute()
                            println("[ClotubeSync] Deleted $fileName from Drive ($id)")
                        }
                    }
                }
                invalidateCache()
                true
            } catch (e: Exception) {
                println("[ClotubeSync] Failed deleting Drive history files: ${e.message}")
                false
            }
        }
    }
}
