package com.clotube.desktop.data

import com.clotube.desktop.auth.DesktopAuthManager
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport
import com.google.api.client.googleapis.json.GoogleJsonResponseException
import com.google.api.client.http.ByteArrayContent
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.google.api.services.drive.model.File as DriveFile
import com.google.auth.http.HttpCredentialsAdapter
import com.google.auth.oauth2.AccessToken
import com.google.auth.oauth2.GoogleCredentials
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

object DesktopWatchlistSync {
    private const val WATCHLIST_FILENAME = "clotube_watchlist.json"
    private const val PULL_COOLDOWN_MS = 5_000L

    private val syncMutex = Mutex()
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + NonCancellable)
    private val httpTransport by lazy { GoogleNetHttpTransport.newTrustedTransport() }
    private val jsonFactory by lazy { GsonFactory.getDefaultInstance() }
    private val lastPullTimeMs = AtomicLong(0L)
    private val hasPendingLocalPush = AtomicBoolean(false)
    private val cachedWatchlistFileId = AtomicReference<String?>(null)
    private val cachedHistoryFolderId = AtomicReference<String?>(null)

    @Volatile
    private var lastConfiguredEmail: String = ""

    private fun ensureScopeForEmail(email: String) {
        val normalized = email.trim()
        if (!normalized.equals(lastConfiguredEmail, ignoreCase = true)) {
            lastConfiguredEmail = normalized
            cachedWatchlistFileId.set(null)
            cachedHistoryFolderId.set(null)
            lastPullTimeMs.set(0L)
        }
    }

    private suspend fun resolveHistoryFolderId(drive: Drive): String {
        cachedHistoryFolderId.get()?.takeIf { it.isNotBlank() }?.let { return it }
        val resolved = DesktopDriveDirectoryManager.resolveHierarchy(drive).historyFolderId
        if (resolved.isNotBlank()) {
            cachedHistoryFolderId.set(resolved)
        }
        return resolved
    }

    private fun buildDriveService(email: String, accessToken: String = ""): Drive? {
        return try {
            val credential = DesktopAuthManager.getCredential(email.ifBlank { null })
            when {
                credential != null && !credential.accessToken.isNullOrBlank() -> {
                    Drive.Builder(httpTransport, jsonFactory, credential)
                        .setApplicationName("Clotube Desktop")
                        .build()
                }
                accessToken.isNotBlank() -> {
                    val credentials = GoogleCredentials.create(AccessToken(accessToken, null))
                    Drive.Builder(httpTransport, jsonFactory, HttpCredentialsAdapter(credentials))
                        .setApplicationName("Clotube Desktop")
                        .build()
                }
                else -> null
            }
        } catch (e: Exception) {
            System.err.println("[DesktopWatchlistSync] Failed to build Drive service: ${e.message}")
            null
        }
    }

    fun markPendingPush() {
        hasPendingLocalPush.set(true)
    }

    fun hasPendingPush(): Boolean = hasPendingLocalPush.get()

    private fun findRemoteWatchlistFile(drive: Drive, historyFolderId: String): DriveFile? {
        val query = "name = '$WATCHLIST_FILENAME' and '$historyFolderId' in parents and trashed = false"
        val result = drive.files().list()
            .setQ(query)
            .setOrderBy("modifiedTime desc")
            .setFields("files(id, name, modifiedTime)")
            .setSupportsAllDrives(true)
            .setIncludeItemsFromAllDrives(true)
            .setPageSize(1)
            .execute()
        return result.files?.firstOrNull()
    }

    private fun downloadRemoteWatchlistJson(drive: Drive, fileId: String): String? {
        val out = ByteArrayOutputStream()
        drive.files().get(fileId)
            .setSupportsAllDrives(true)
            .executeMediaAndDownloadTo(out)
        return out.toString(Charsets.UTF_8.name())
    }

    private fun uploadWatchlistJson(
        drive: Drive,
        historyFolderId: String,
        existingFileId: String?,
        payloadJson: String
    ) {
        val payloadBytes = payloadJson.toByteArray(Charsets.UTF_8)
        val content = ByteArrayContent("application/json", payloadBytes)

        if (!existingFileId.isNullOrBlank()) {
            try {
                drive.files().update(existingFileId, null, content)
                    .setSupportsAllDrives(true)
                    .execute()
                cachedWatchlistFileId.set(existingFileId)
                return
            } catch (e: GoogleJsonResponseException) {
                if (e.statusCode == 404) {
                    cachedWatchlistFileId.set(null)
                    val refreshed = findRemoteWatchlistFile(drive, historyFolderId)
                    if (refreshed != null) {
                        drive.files().update(refreshed.id, null, content)
                            .setSupportsAllDrives(true)
                            .execute()
                        cachedWatchlistFileId.set(refreshed.id)
                        return
                    }
                } else {
                    throw e
                }
            }
        }
        val metadata = DriveFile().apply {
            name = WATCHLIST_FILENAME
            parents = listOf(historyFolderId)
            mimeType = "application/json"
        }
        val created = drive.files().create(metadata, content)
            .setFields("id")
            .setSupportsAllDrives(true)
            .execute()
        created.id?.takeIf { it.isNotBlank() }?.let { cachedWatchlistFileId.set(it) }
    }

    private suspend fun downloadWith404Retry(
        drive: Drive,
        requireFolderId: Boolean
    ): Triple<String, String?, String?> {
        var historyFolderId = cachedHistoryFolderId.get().orEmpty()
        var fileId = cachedWatchlistFileId.get()

        if (fileId.isNullOrBlank()) {
            historyFolderId = resolveHistoryFolderId(drive)
            if (historyFolderId.isBlank()) return Triple("", null, null)
            fileId = findRemoteWatchlistFile(drive, historyFolderId)?.id
            if (!fileId.isNullOrBlank()) {
                cachedWatchlistFileId.set(fileId)
            }
        }

        if (fileId.isNullOrBlank()) {
            return Triple(historyFolderId, null, null)
        }

        return try {
            val json = downloadRemoteWatchlistJson(drive, fileId)
            if (requireFolderId && historyFolderId.isBlank()) {
                historyFolderId = resolveHistoryFolderId(drive)
            }
            Triple(historyFolderId, fileId, json)
        } catch (e: GoogleJsonResponseException) {
            if (e.statusCode == 404) {
                cachedWatchlistFileId.set(null)
                cachedHistoryFolderId.set(null)
                val resolvedFolderId = resolveHistoryFolderId(drive)
                if (resolvedFolderId.isBlank()) return Triple("", null, null)
                val refreshed = findRemoteWatchlistFile(drive, resolvedFolderId)
                if (refreshed != null) {
                    cachedWatchlistFileId.set(refreshed.id)
                    Triple(resolvedFolderId, refreshed.id, downloadRemoteWatchlistJson(drive, refreshed.id))
                } else {
                    Triple(resolvedFolderId, null, null)
                }
            } else {
                throw e
            }
        }
    }

    /**
     * Manual Watchlist-only refresh directly from `clotube/History/clotube_watchlist.json`.
     * Bypasses pull cooldowns, recovers once from stale 404 file IDs, merges via LWW + tombstones,
     * and triggers background off-Drive poster resolution if needed.
     */
    suspend fun refreshWatchlistFromDrive(
        userEmail: String,
        accessToken: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        if (userEmail.isBlank()) return@withContext false
        ensureScopeForEmail(userEmail)
        syncMutex.withLock {
            try {
                val drive = buildDriveService(userEmail, accessToken) ?: return@withLock false
                val (historyFolderId, fileId, remoteJson) = downloadWith404Retry(drive, requireFolderId = false)
                if (fileId.isNullOrBlank() && historyFolderId.isBlank()) return@withLock false

                if (!remoteJson.isNullOrBlank()) {
                    DesktopWatchlistManager.mergeRemotePayload(userEmail, remoteJson)
                }

                lastPullTimeMs.set(System.currentTimeMillis())

                val hasMissingPosters = DesktopWatchlistManager.getVisibleEntries(userEmail)
                    .any { it.posterUrl.isNullOrBlank() && it.title.isNotBlank() }
                if (hasMissingPosters) {
                    val cachedLib = DesktopLibraryCache.loadSync(userEmail)
                    val effectiveToken = accessToken.ifBlank {
                        DesktopAuthManager.getCredential(userEmail)?.accessToken.orEmpty()
                    }
                    syncScope.launch {
                        runCatching {
                            DesktopWatchlistManager.resolveMissingOffDrivePosters(
                                email = userEmail,
                                accessToken = effectiveToken,
                                driveMovies = cachedLib?.movies.orEmpty(),
                                driveSeries = cachedLib?.series.orEmpty()
                            )
                        }
                    }
                }

                true
            } catch (e: Exception) {
                System.err.println("[DesktopWatchlistSync] Manual refresh failed: ${e.message}")
                false
            }
        }
    }

    /**
     * Immediately launches a non-cancellable cloud push to `clotube/History/clotube_watchlist.json`
     * so Watchlist mutations survive modal dismissal or app exit.
     */
    fun pushLocalWatchlistNonCancellable(email: String, accessToken: String = "") {
        if (email.isBlank()) return
        ensureScopeForEmail(email)
        hasPendingLocalPush.set(true)
        syncScope.launch(Dispatchers.IO + NonCancellable) {
            pushLocalWatchlist(email, accessToken)
        }
    }

    suspend fun pullRemoteWatchlist(
        email: String,
        accessToken: String = "",
        force: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (email.isBlank()) return@withContext false
        ensureScopeForEmail(email)
        val now = System.currentTimeMillis()
        if (!force && (now - lastPullTimeMs.get() < PULL_COOLDOWN_MS)) {
            return@withContext false
        }
        syncMutex.withLock {
            val lockedNow = System.currentTimeMillis()
            if (!force && (lockedNow - lastPullTimeMs.get() < PULL_COOLDOWN_MS)) {
                return@withLock false
            }
            try {
                val drive = buildDriveService(email, accessToken) ?: return@withLock false
                val (historyFolderId, fileId, remoteJson) = downloadWith404Retry(drive, requireFolderId = false)
                if (fileId.isNullOrBlank() && historyFolderId.isBlank()) return@withLock false

                lastPullTimeMs.set(System.currentTimeMillis())
                if (remoteJson.isNullOrBlank()) return@withLock false

                DesktopWatchlistManager.mergeRemotePayload(email, remoteJson)
            } catch (e: Exception) {
                System.err.println("[DesktopWatchlistSync] Pull failed: ${e.message}")
                false
            }
        }
    }

    suspend fun pushLocalWatchlist(
        email: String,
        accessToken: String = ""
    ) = withContext(Dispatchers.IO + NonCancellable) {
        if (email.isBlank()) return@withContext
        ensureScopeForEmail(email)
        hasPendingLocalPush.set(true)
        syncMutex.withLock {
            try {
                val drive = buildDriveService(email, accessToken) ?: return@withLock
                val (historyFolderId, existingFileId, remoteJson) = downloadWith404Retry(drive, requireFolderId = true)
                if (historyFolderId.isBlank()) return@withLock

                // Pre-pull to merge any concurrent cross-device changes before uploading
                if (!remoteJson.isNullOrBlank()) {
                    DesktopWatchlistManager.mergeRemotePayload(email, remoteJson)
                }

                val payloadJson = DesktopWatchlistManager.getLocalPayloadJson(email)
                uploadWatchlistJson(
                    drive = drive,
                    historyFolderId = historyFolderId,
                    existingFileId = existingFileId,
                    payloadJson = payloadJson
                )
                hasPendingLocalPush.set(false)
            } catch (e: Exception) {
                System.err.println("[DesktopWatchlistSync] Push failed: ${e.message}")
            }
        }
    }

    suspend fun syncBidirectional(
        email: String,
        accessToken: String = "",
        force: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (email.isBlank()) return@withContext false
        ensureScopeForEmail(email)
        syncMutex.withLock {
            try {
                val drive = buildDriveService(email, accessToken) ?: return@withLock false
                val (historyFolderId, existingFileId, remoteJson) = downloadWith404Retry(drive, requireFolderId = true)
                if (historyFolderId.isBlank()) return@withLock false

                if (!remoteJson.isNullOrBlank()) {
                    DesktopWatchlistManager.mergeRemotePayload(email, remoteJson)
                }

                val reconciledFromHistory = DesktopWatchlistManager.reconcileCompletedMoviesFromHistory(email)
                val hasPending = hasPendingLocalPush.get()
                val localNewerThanRemote = if (!remoteJson.isNullOrBlank()) {
                    DesktopWatchlistManager.hasLocalEntriesNewerThanRemote(email, remoteJson)
                } else {
                    DesktopWatchlistManager.loadLocalSync(email).isNotEmpty()
                }
                val remoteMissingOrDiffersOnForce = force && (
                    existingFileId.isNullOrBlank() ||
                        remoteJson.isNullOrBlank() ||
                        DesktopWatchlistManager.hasDifferencesWithRemote(email, remoteJson)
                    )

                if (reconciledFromHistory || hasPending || localNewerThanRemote || remoteMissingOrDiffersOnForce) {
                    val payloadJson = DesktopWatchlistManager.getLocalPayloadJson(email)
                    uploadWatchlistJson(
                        drive = drive,
                        historyFolderId = historyFolderId,
                        existingFileId = existingFileId,
                        payloadJson = payloadJson
                    )
                    hasPendingLocalPush.set(false)
                }

                lastPullTimeMs.set(System.currentTimeMillis())
                true
            } catch (e: Exception) {
                System.err.println("[DesktopWatchlistSync] Bidirectional sync failed: ${e.message}")
                false
            }
        }
    }

    fun flushBlockingOnWindowClose(email: String) {
        if (email.isBlank() || !hasPendingLocalPush.get() || !DesktopWatchHistorySync.isInternetAvailable()) {
            return
        }
        runCatching {
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(3500L) {
                    pushLocalWatchlist(email, "")
                }
            }
        }
    }
}
