package com.clotube.desktop.data

import androidx.compose.runtime.mutableIntStateOf
import com.clotube.desktop.image.ArtworkProvenance
import com.clotube.desktop.image.DesktopCanonicalImageCache
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.model.GlobalSearchResult
import com.clotube.desktop.model.SearchMediaType
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class WatchlistStatus(val label: String) {
    WATCHED("Watched"),
    WATCH_LATER("Watch Later"),
    REWATCH("Rewatch"),
    UNWATCHED("Unwatched");

    companion object {
        val selectableStatuses: List<WatchlistStatus> = listOf(WATCHED, WATCH_LATER, REWATCH)

        fun fromRaw(raw: String?): WatchlistStatus {
            if (raw.isNullOrBlank()) return UNWATCHED
            val normalized = raw.trim().lowercase().replace(" ", "_").replace("-", "_")
            return when (normalized) {
                "watched" -> WATCHED
                "watch_later", "watchlater" -> WATCH_LATER
                "rewatch" -> REWATCH
                "unwatched" -> UNWATCHED
                else -> entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: UNWATCHED
            }
        }
    }
}

enum class WatchlistMediaType(val label: String) {
    MOVIE("Movie"),
    SERIES("Series");

    companion object {
        fun fromRaw(raw: String?): WatchlistMediaType {
            if (raw.isNullOrBlank()) return MOVIE
            return when (raw.trim().lowercase()) {
                "series", "tv", "show", "tv_series" -> SERIES
                else -> MOVIE
            }
        }
    }
}

data class WatchlistEntry(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val normalizedTitle: String = "",
    val mediaType: WatchlistMediaType = WatchlistMediaType.MOVIE,
    val status: WatchlistStatus = WatchlistStatus.WATCHED,
    val driveId: String? = null,
    val externalId: String? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val year: String = "",
    val genre: String = "",
    val addedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val isDeleted: Boolean = false,
    val providerAliases: List<String> = emptyList()
)

data class WatchlistEnvelope(
    val version: Int = 1,
    val updatedAt: Long = System.currentTimeMillis(),
    val entries: MutableList<WatchlistEntry> = mutableListOf()
)

object DesktopWatchlistManager {
    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val memoryCache = ConcurrentHashMap<String, MutableList<WatchlistEntry>>()
    private val profileLocks = ConcurrentHashMap<String, Any>()
    private val attemptedPosterKeys = ConcurrentHashMap.newKeySet<String>()

    private fun getProfileLock(email: String): Any =
        profileLocks.computeIfAbsent(DesktopProfileManager.sanitizeEmail(email)) { Any() }

    private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val PURE_OR_RANGE_YEAR_REGEX = Regex("^(19\\d{2}|20\\d{2})(?:\\s*[–\\-].*)?$")
    private val TAGGED_YEAR_REGEX = Regex("(?:\\(|\\[)\\s*(19\\d{2}|20\\d{2})\\s*(?:\\)|\\])")

    // Observable Compose revision counter to recompose search results, cards, and Watchlist tab
    val watchlistRevision = mutableIntStateOf(0)

    fun notifyMutation() {
        watchlistRevision.intValue++
    }

    /**
     * Extracts a valid 4-digit release year (`1900..2099`) from an explicit year string
     * or parenthesized/bracketed year tag in a title (e.g., `"Taken (2008).mkv"` -> `2008`).
     */
    fun extractYear(raw: String?): Int? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        PURE_OR_RANGE_YEAR_REGEX.matchEntire(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { y ->
            if (y in 1900..2099) return y
        }
        TAGGED_YEAR_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { y ->
            if (y in 1900..2099) return y
        }
        return null
    }

    private fun normalizeCanonicalExternalToken(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        val lower = trimmed.lowercase()
        return when {
            lower.startsWith("imdb_tt") -> lower.removePrefix("imdb_")
            lower.startsWith("cinemeta_tt") -> lower.removePrefix("cinemeta_")
            else -> lower
        }
    }

    fun extractCanonicalExternalIds(entry: WatchlistEntry): Set<String> {
        val ids = LinkedHashSet<String>()
        normalizeCanonicalExternalToken(entry.externalId)?.let { ids.add(it) }
        if (isExternalCanonicalId(entry.driveId)) {
            normalizeCanonicalExternalToken(entry.driveId)?.let { ids.add(it) }
        }
        if (isExternalCanonicalId(entry.id)) {
            normalizeCanonicalExternalToken(entry.id)?.let { ids.add(it) }
        }
        for (alias in entry.providerAliases) {
            val trimmed = alias.trim()
            if (trimmed.startsWith("tt", ignoreCase = true) ||
                trimmed.startsWith("tmdb_", ignoreCase = true) ||
                isExternalCanonicalId(trimmed)
            ) {
                normalizeCanonicalExternalToken(trimmed)?.let { ids.add(it) }
            }
        }
        return ids
    }

    fun extractCanonicalExternalIds(result: GlobalSearchResult): Set<String> {
        val ids = LinkedHashSet<String>()
        normalizeCanonicalExternalToken(result.imdbId)?.let { ids.add(it) }
        val ext = result.externalId.trim()
        if (ext.isNotBlank() && (isExternalCanonicalId(ext) || !result.isInDrive || ext != result.id)) {
            normalizeCanonicalExternalToken(ext)?.let { ids.add(it) }
        }
        if (isExternalCanonicalId(result.id)) {
            normalizeCanonicalExternalToken(result.id)?.let { ids.add(it) }
        }
        for (pid in result.matchedProviderIds) {
            val trimmed = pid.trim()
            if (trimmed.startsWith("tt", ignoreCase = true) ||
                trimmed.startsWith("tmdb_", ignoreCase = true) ||
                isExternalCanonicalId(trimmed)
            ) {
                normalizeCanonicalExternalToken(trimmed)?.let { ids.add(it) }
            }
        }
        return ids
    }

    fun normalizeTitle(rawTitle: String): String {
        return rawTitle
            .substringBeforeLast('.')
            .replace(Regex("""\[[^\]]*]|\([^)]*\)"""), " ")
            .replace(Regex("""\b(1080p|720p|2160p|4k|hdr|bluray|webrip|web-dl|x264|x265|hevc|aac|dual audio)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""[^a-zA-Z0-9\s]"""), " ")
            .trim()
            .replace(Regex("""\s+"""), " ")
            .lowercase()
    }

    private fun foldCrossDeviceKey(raw: String): String {
        val norm = normalizeTitle(raw)
        if (norm.isBlank()) return ""
        return norm
            .replace("aa", "a")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("ii", "i")
    }

    private fun collectEntryCanonicalKeys(entry: WatchlistEntry): Set<String> {
        val keys = LinkedHashSet<String>()
        fun addAlias(raw: String?) {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isBlank()) return
            keys.add(trimmed)
            if (trimmed.startsWith("tt")) {
                keys.add("imdb_$trimmed")
                keys.add("cinemeta_$trimmed")
            } else if (trimmed.startsWith("imdb_tt")) {
                keys.add(trimmed.removePrefix("imdb_"))
            } else if (trimmed.startsWith("cinemeta_tt")) {
                keys.add(trimmed.removePrefix("cinemeta_"))
            }
        }
        if (entry.id.isNotBlank() && !UUID_REGEX.matches(entry.id.trim())) {
            addAlias(entry.id)
        }
        addAlias(entry.driveId)
        addAlias(entry.externalId)
        for (alias in entry.providerAliases) {
            addAlias(alias)
        }
        return keys
    }

    private fun entryExternalCanonicalKeys(entry: WatchlistEntry): Set<String> {
        val keys = LinkedHashSet<String>()
        fun addIfExternal(raw: String?) {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isBlank()) return
            if (isExternalCanonicalId(trimmed)) {
                keys.add(trimmed)
                if (trimmed.startsWith("tt")) {
                    keys.add("imdb_$trimmed")
                    keys.add("cinemeta_$trimmed")
                } else if (trimmed.startsWith("imdb_tt")) {
                    keys.add(trimmed.removePrefix("imdb_"))
                } else if (trimmed.startsWith("cinemeta_tt")) {
                    keys.add(trimmed.removePrefix("cinemeta_"))
                }
            }
        }
        addIfExternal(entry.externalId)
        addIfExternal(entry.driveId)
        for (alias in entry.providerAliases) {
            addIfExternal(alias)
        }
        return keys
    }

    private fun isCrossDeviceTitleCompatible(a: WatchlistEntry, b: WatchlistEntry): Boolean {
        if (a.mediaType != b.mediaType) return false

        val aExtKeys = entryExternalCanonicalKeys(a)
        val bExtKeys = entryExternalCanonicalKeys(b)
        if (aExtKeys.isNotEmpty() && bExtKeys.isNotEmpty() && aExtKeys.none { it in bExtKeys }) {
            return false
        }

        val aDrive = a.driveId?.trim().orEmpty()
        val bDrive = b.driveId?.trim().orEmpty()
        if (aDrive.isNotBlank() && bDrive.isNotBlank() &&
            !isExternalCanonicalId(aDrive) && !isExternalCanonicalId(bDrive) &&
            aDrive != bDrive
        ) {
            return false
        }

        val aYear = extractYear(a.year) ?: extractYear(a.title)
        val bYear = extractYear(b.year) ?: extractYear(b.title)
        if (aYear != null && bYear != null && kotlin.math.abs(aYear - bYear) > 1) {
            return false
        }

        val aNorm = a.normalizedTitle.ifBlank { normalizeTitle(a.title) }
        val bNorm = b.normalizedTitle.ifBlank { normalizeTitle(b.title) }
        if (aNorm.isNotBlank() && aNorm == bNorm) return true

        val aCatalog = DesktopDriveCatalogMatcher.normalizeTitle(a.title.ifBlank { aNorm })
        val bCatalog = DesktopDriveCatalogMatcher.normalizeTitle(b.title.ifBlank { bNorm })
        if (aCatalog.isNotBlank() && aCatalog == bCatalog) return true

        val aFolded = foldCrossDeviceKey(a.title.ifBlank { aNorm })
        val bFolded = foldCrossDeviceKey(b.title.ifBlank { bNorm })
        return aFolded.isNotBlank() && aFolded == bFolded
    }

    private fun entriesHaveExactCanonicalIdMatch(a: WatchlistEntry, b: WatchlistEntry): Boolean {
        if (a.id == b.id) return true
        val aKeys = collectEntryCanonicalKeys(a)
        val bKeys = collectEntryCanonicalKeys(b)
        return aKeys.isNotEmpty() && bKeys.isNotEmpty() && aKeys.any { it in bKeys }
    }

    private fun findCrossDeviceMatchIndices(list: List<WatchlistEntry>, target: WatchlistEntry): List<Int> {
        // Prefer exact canonical ID / verified provider alias matches across the entire list first
        val exactIndices = list.indices.filter { entriesHaveExactCanonicalIdMatch(list[it], target) }
        if (exactIndices.isNotEmpty()) {
            return exactIndices.sortedByDescending { list[it].updatedAt }
        }
        // Fall back to strict compatible title matches only when no exact ID match exists
        return list.indices
            .filter { isCrossDeviceTitleCompatible(list[it], target) }
            .sortedByDescending { list[it].updatedAt }
    }

    private fun findCrossDeviceMatchIndex(list: List<WatchlistEntry>, target: WatchlistEntry): Int {
        return findCrossDeviceMatchIndices(list, target).firstOrNull() ?: -1
    }

    private fun findCrossDeviceMatches(list: List<WatchlistEntry>, target: WatchlistEntry): List<WatchlistEntry> {
        return findCrossDeviceMatchIndices(list, target).map { list[it] }
    }

    /**
     * Returns true when [id] is a canonical external catalog identifier (TMDB, Cinemeta, or IMDb)
     * rather than a Google Drive file/folder ID.
     */
    fun isExternalCanonicalId(id: String?): Boolean {
        if (id.isNullOrBlank()) return false
        val lower = id.trim().lowercase()
        return lower.startsWith("tmdb_movie_") ||
            lower.startsWith("tmdb_tv_") ||
            lower.startsWith("cinemeta_") ||
            lower.startsWith("imdb_") ||
            lower.startsWith("itunes_") ||
            (lower.startsWith("tt") && lower.length >= 7 && lower.drop(2).all { it.isDigit() })
    }

    private fun getFile(email: String): File {
        val dir = DesktopProfileManager.getProfileDir(email)
        return File(dir, "watchlist.json")
    }

    fun loadLocalSync(email: String): MutableList<WatchlistEntry> {
        if (email.isBlank()) return mutableListOf()
        val sanitized = DesktopProfileManager.sanitizeEmail(email)
        memoryCache[sanitized]?.let { return it }

        synchronized(getProfileLock(email)) {
            memoryCache[sanitized]?.let { return it }
            val file = getFile(email)
            val loaded = mutableListOf<WatchlistEntry>()
            if (file.exists() && file.length() > 0L) {
                try {
                    val json = file.readText(Charsets.UTF_8)
                    val parsed = parseEntriesFromJson(json)
                    val cutoff = System.currentTimeMillis() - (30L * 24 * 60 * 60 * 1000)
                    loaded.addAll(parsed.filter { !it.isDeleted || it.updatedAt > cutoff })
                } catch (e: Exception) {
                    System.err.println("[DesktopWatchlistManager] Failed to read watchlist.json: ${e.message}")
                }
            }
            memoryCache[sanitized] = loaded
            return loaded
        }
    }

    private fun writeLocalAtomically(email: String, entries: List<WatchlistEntry>): Boolean {
        if (email.isBlank()) return false
        val liveFile = getFile(email)
        val parentDir = liveFile.parentFile
        var tempFile: File? = null
        return try {
            if (parentDir != null && !parentDir.exists()) {
                parentDir.mkdirs()
            }
            val payload = serializePayloadJson(entries)
            tempFile = File(parentDir, "${liveFile.name}.tmp.${UUID.randomUUID()}")
            tempFile.writeText(payload, Charsets.UTF_8)
            try {
                Files.move(
                    tempFile.toPath(),
                    liveFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: IOException) {
                Files.move(
                    tempFile.toPath(),
                    liveFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
            true
        } catch (e: Exception) {
            System.err.println("[DesktopWatchlistManager] Failed to save watchlist.json: ${e.message}")
            false
        } finally {
            if (tempFile != null && tempFile.exists()) {
                runCatching { tempFile.delete() }
            }
        }
    }

    private fun commitCandidateListLocked(
        email: String,
        list: MutableList<WatchlistEntry>,
        candidateList: List<WatchlistEntry>
    ): Boolean {
        if (!writeLocalAtomically(email, candidateList)) return false
        list.clear()
        list.addAll(candidateList)
        notifyMutation()
        return true
    }

    fun getLocalPayloadJson(email: String): String {
        val entries = loadLocalSync(email)
        val snapshot = synchronized(getProfileLock(email)) { entries.toList() }
        return serializePayloadJson(snapshot)
    }

    fun getVisibleEntries(email: String): List<WatchlistEntry> {
        if (email.isBlank()) return emptyList()
        val list = loadLocalSync(email)
        return synchronized(getProfileLock(email)) {
            list.filter { !it.isDeleted }
                .sortedByDescending { it.updatedAt }
        }
    }

    /**
     * Resolves status for a Drive item or title query.
     * Matches by driveId/externalId/id first, falling back to normalizedTitle only when
     * release year and external canonical IDs are compatible.
     */
    fun getStatusForMedia(
        email: String,
        title: String,
        driveId: String? = null,
        year: String? = null,
        externalId: String? = null
    ): WatchlistStatus? {
        if (email.isBlank()) return null
        val list = loadLocalSync(email)
        val norm = normalizeTitle(title)
        val catalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(title)
        val foldedNorm = foldCrossDeviceKey(title)
        val cleanDriveId = driveId?.trim()?.takeIf { it.isNotBlank() }
        val queryYear = extractYear(year) ?: extractYear(title)
        val queryExtIds = linkedSetOf<String>().apply {
            normalizeCanonicalExternalToken(externalId)?.let { add(it) }
            if (isExternalCanonicalId(cleanDriveId)) {
                normalizeCanonicalExternalToken(cleanDriveId)?.let { add(it) }
            }
        }

        val match = synchronized(getProfileLock(email)) {
            list.filter { entry ->
                !entry.isDeleted && (
                    (cleanDriveId != null && (entry.driveId == cleanDriveId || entry.externalId == cleanDriveId || entry.id == cleanDriveId)) ||
                        (queryExtIds.isNotEmpty() && extractCanonicalExternalIds(entry).any { it in queryExtIds })
                    )
            }.maxByOrNull { it.updatedAt } ?: list.filter { entry ->
                if (entry.isDeleted) return@filter false
                val entryNorm = entry.normalizedTitle.ifBlank { normalizeTitle(entry.title) }
                val titleMatched = (norm.isNotBlank() && entryNorm == norm) ||
                    (catalogNorm.isNotBlank() && DesktopDriveCatalogMatcher.normalizeTitle(entry.title) == catalogNorm) ||
                    (foldedNorm.isNotBlank() && foldCrossDeviceKey(entry.title.ifBlank { entry.normalizedTitle }) == foldedNorm)
                if (!titleMatched) return@filter false

                val entryExtIds = extractCanonicalExternalIds(entry)
                if (entryExtIds.isNotEmpty() && queryExtIds.isNotEmpty() && entryExtIds.none { it in queryExtIds }) {
                    return@filter false
                }
                val entryYear = extractYear(entry.year) ?: extractYear(entry.title)
                if (entryYear != null && queryYear != null && kotlin.math.abs(entryYear - queryYear) > 1) {
                    return@filter false
                }
                true
            }.maxByOrNull { it.updatedAt }
        }
        return match?.status
    }

    fun isWatched(
        email: String,
        title: String,
        driveId: String? = null,
        year: String? = null,
        externalId: String? = null
    ): Boolean {
        return getStatusForMedia(email, title, driveId, year, externalId) == WatchlistStatus.WATCHED
    }

    fun hasActiveEntryForMedia(
        email: String,
        title: String,
        driveId: String? = null,
        year: String? = null,
        externalId: String? = null
    ): Boolean {
        return getStatusForMedia(email, title, driveId, year, externalId) != null
    }

    /**
     * Returns true if the user has explicitly deleted/removed this title from their Watchlist
     * (an active `isDeleted == true` tombstone exists with no newer active entry).
     */
    fun isExplicitlyRemovedFromWatchlist(
        email: String,
        title: String,
        driveId: String? = null,
        year: String? = null,
        externalId: String? = null
    ): Boolean {
        if (email.isBlank()) return false
        val list = loadLocalSync(email)
        val norm = normalizeTitle(title)
        val catalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(title)
        val foldedNorm = foldCrossDeviceKey(title)
        val cleanDriveId = driveId?.trim()?.takeIf { it.isNotBlank() }
        val queryYear = extractYear(year) ?: extractYear(title)
        val queryExtIds = linkedSetOf<String>().apply {
            normalizeCanonicalExternalToken(externalId)?.let { add(it) }
            if (isExternalCanonicalId(cleanDriveId)) {
                normalizeCanonicalExternalToken(cleanDriveId)?.let { add(it) }
            }
        }

        val latestMatch = synchronized(getProfileLock(email)) {
            val idMatches = list.filter { entry ->
                (cleanDriveId != null && (entry.driveId == cleanDriveId || entry.externalId == cleanDriveId || entry.id == cleanDriveId)) ||
                    (queryExtIds.isNotEmpty() && extractCanonicalExternalIds(entry).any { it in queryExtIds })
            }
            if (idMatches.isNotEmpty()) {
                idMatches.maxByOrNull { it.updatedAt }
            } else {
                list.filter { entry ->
                    val entryNorm = entry.normalizedTitle.ifBlank { normalizeTitle(entry.title) }
                    val titleMatched = (norm.isNotBlank() && entryNorm == norm) ||
                        (catalogNorm.isNotBlank() && DesktopDriveCatalogMatcher.normalizeTitle(entry.title) == catalogNorm) ||
                        (foldedNorm.isNotBlank() && foldCrossDeviceKey(entry.title.ifBlank { entry.normalizedTitle }) == foldedNorm)
                    if (!titleMatched) return@filter false

                    val entryExtIds = extractCanonicalExternalIds(entry)
                    if (entryExtIds.isNotEmpty() && queryExtIds.isNotEmpty() && entryExtIds.none { it in queryExtIds }) {
                        return@filter false
                    }
                    val entryYear = extractYear(entry.year) ?: extractYear(entry.title)
                    if (entryYear != null && queryYear != null && kotlin.math.abs(entryYear - queryYear) > 1) {
                        return@filter false
                    }
                    true
                }.maxByOrNull { it.updatedAt }
            }
        }
        return latestMatch?.isDeleted == true
    }

    /**
     * Marks the active Watchlist entry matching [driveId] or year/ID-compatible normalized [title]
     * as a deleted tombstone (`isDeleted = true` with fresh `updatedAt`) so it stays removed across Google Drive syncs.
     */
    suspend fun removeMediaFromWatchlist(
        email: String,
        title: String,
        driveId: String? = null,
        year: String? = null,
        externalId: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (email.isBlank() || (title.isBlank() && driveId.isNullOrBlank() && externalId.isNullOrBlank())) return@withContext false
        val list = loadLocalSync(email)
        val norm = normalizeTitle(title)
        val catalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(title)
        val cleanDriveId = driveId?.trim()?.takeIf { it.isNotBlank() }
        val queryYear = extractYear(year) ?: extractYear(title)
        val queryExtIds = linkedSetOf<String>().apply {
            normalizeCanonicalExternalToken(externalId)?.let { add(it) }
            if (isExternalCanonicalId(cleanDriveId)) {
                normalizeCanonicalExternalToken(cleanDriveId)?.let { add(it) }
            }
        }
        var modified = false
        var removedEntry: WatchlistEntry? = null

        synchronized(getProfileLock(email)) {
            val baseNow = System.currentTimeMillis()
            val idxById = list.indexOfFirst { entry ->
                !entry.isDeleted && (
                    (cleanDriveId != null && (entry.driveId == cleanDriveId || entry.externalId == cleanDriveId || entry.id == cleanDriveId)) ||
                        (queryExtIds.isNotEmpty() && extractCanonicalExternalIds(entry).any { it in queryExtIds })
                    )
            }
            val idx = if (idxById >= 0) {
                idxById
            } else {
                list.indexOfFirst { entry ->
                    if (entry.isDeleted) return@indexOfFirst false
                    val entryNorm = entry.normalizedTitle.ifBlank { normalizeTitle(entry.title) }
                    val titleMatched = (norm.isNotBlank() && entryNorm == norm) ||
                        (catalogNorm.isNotBlank() && DesktopDriveCatalogMatcher.normalizeTitle(entry.title) == catalogNorm)
                    if (!titleMatched) return@indexOfFirst false

                    val entryExtIds = extractCanonicalExternalIds(entry)
                    if (entryExtIds.isNotEmpty() && queryExtIds.isNotEmpty() && entryExtIds.none { it in queryExtIds }) {
                        return@indexOfFirst false
                    }
                    val entryYear = extractYear(entry.year) ?: extractYear(entry.title)
                    if (entryYear != null && queryYear != null && kotlin.math.abs(entryYear - queryYear) > 1) {
                        return@indexOfFirst false
                    }
                    true
                }
            }
            if (idx >= 0) {
                val target = list[idx]
                val candidateList = list.toMutableList()
                candidateList[idx] = target.copy(
                    isDeleted = true,
                    updatedAt = maxOf(baseNow, target.updatedAt + 1L)
                )
                if (commitCandidateListLocked(email, list, candidateList)) {
                    removedEntry = target
                    modified = true
                }
            }
        }

        if (modified) {
            if (removedEntry?.mediaType == WatchlistMediaType.MOVIE) {
                DesktopWatchHistoryManager.clearMediaWatchedFlag(email, driveId ?: removedEntry?.driveId ?: removedEntry?.id ?: "")
            }
        }
        modified
    }

    // -------------------------------------------------------------------------
    // CROSS-DEVICE GLOBAL SEARCH WATCHLIST HELPERS
    // -------------------------------------------------------------------------

    /**
     * Finds the active (non-deleted) [WatchlistEntry] matching [result] using canonical cross-device keying:
     * 1. Canonical ID match (`driveId`, `externalId`, or `id`) checking both `result.id` and `result.externalId`.
     * 2. Fallback match by `normalizedTitle` + `mediaType` so an external title marked Watch Later / Rewatch
     *    retains its status automatically after being uploaded to Google Drive.
     */
    fun findEntryForSearchResult(email: String, result: GlobalSearchResult): WatchlistEntry? {
        if (email.isBlank()) return null
        val list = loadLocalSync(email)
        return synchronized(getProfileLock(email)) {
            findEntryIndexLocked(list, result, includeDeleted = false)?.let { list[it] }
        }
    }

    /**
     * Resolves the Watchlist status for any [GlobalSearchResult] (In-Drive or Not-in-Drive).
     * Returns active non-deleted status (WATCHED, WATCH_LATER, or REWATCH), or null if not in Watchlist.
     */
    fun getStatusForSearchResult(email: String, result: GlobalSearchResult): WatchlistStatus? {
        return findEntryForSearchResult(email, result)
            ?.status
            ?.takeIf { it != WatchlistStatus.UNWATCHED }
    }

    /**
     * Atomically updates or inserts a Watchlist status mutation for [result] locally,
     * storing canonical driveId/externalId, title, normalizedTitle, mediaType, status,
     * and posterUrl (with fallbackPosterUrl), and immediately increments [watchlistRevision].
     */
    fun setSearchResultWatchlistStatus(
        email: String,
        result: GlobalSearchResult,
        newStatus: WatchlistStatus
    ): Boolean {
        if (email.isBlank()) return false

        val effectiveTitle = resolveSearchResultTitle(result)
        if (effectiveTitle.isBlank()) return false

        val mediaType = resolveSearchResultMediaType(result)
        val canonicalKey = resolveCanonicalDriveIdKey(result)
        val externalKey = resolveCanonicalExternalKey(result)
        val normTitle = normalizeTitle(effectiveTitle)
        val resolvedPoster = result.posterUrl.takeIf { it.isNotBlank() }
            ?: result.fallbackPosterUrl?.takeIf { it.isNotBlank() }
        val resolvedYear = result.year.trim().ifBlank {
            result.driveMediaItem?.releaseYear?.trim().orEmpty()
        }.ifBlank {
            extractYear(effectiveTitle)?.toString().orEmpty()
        }
        val list = loadLocalSync(email)

        val saved = synchronized(getProfileLock(email)) {
            val baseNow = System.currentTimeMillis()
            val candidateList = list.toMutableList()
            val existingIdx = findEntryIndexLocked(candidateList, result, includeDeleted = true)
            val newAliases = (result.matchedProviderIds + listOfNotNull(
                canonicalKey,
                externalKey,
                result.imdbId.takeIf { it.isNotBlank() }
            )).map { it.trim() }.filter { it.isNotBlank() }
            if (existingIdx != null) {
                val existing = candidateList[existingIdx]
                val nextUpdatedAt = maxOf(baseNow, existing.updatedAt + 1L)
                val mergedAliases = (existing.providerAliases + newAliases).distinct()
                candidateList[existingIdx] = existing.copy(
                    title = effectiveTitle,
                    normalizedTitle = normTitle,
                    mediaType = mediaType,
                    status = newStatus,
                    driveId = resolvePreferredDriveId(canonicalKey, existing.driveId),
                    externalId = externalKey ?: existing.externalId,
                    posterUrl = resolvedPoster ?: existing.posterUrl,
                    backdropUrl = result.backdropUrl.takeIf { it.isNotBlank() } ?: existing.backdropUrl,
                    year = resolvedYear.ifBlank { existing.year },
                    genre = result.genre.ifBlank { existing.genre },
                    updatedAt = nextUpdatedAt,
                    isDeleted = false,
                    providerAliases = mergedAliases
                )
            } else {
                val entryId = if (!canonicalKey.isNullOrBlank()) canonicalKey else UUID.randomUUID().toString()
                candidateList.add(
                    WatchlistEntry(
                        id = entryId,
                        title = effectiveTitle,
                        normalizedTitle = normTitle,
                        mediaType = mediaType,
                        status = newStatus,
                        driveId = canonicalKey,
                        externalId = externalKey,
                        posterUrl = resolvedPoster,
                        backdropUrl = result.backdropUrl.takeIf { it.isNotBlank() },
                        year = resolvedYear,
                        genre = result.genre,
                        addedAt = baseNow,
                        updatedAt = baseNow,
                        isDeleted = false,
                        providerAliases = newAliases.distinct()
                    )
                )
            }
            commitCandidateListLocked(email, list, candidateList)
        }

        if (saved) {
            DesktopWatchlistSync.markPendingPush()
        }
        return saved
    }

    /**
     * Immediately persists a Watchlist status mutation for a [GlobalSearchResult] locally (< 5 ms),
     * increments [watchlistRevision], and dispatches a non-cancellable cloud sync to
     * `clotube/History/clotube_watchlist.json`.
     */
    fun setSearchResultWatchlistStatus(
        email: String,
        accessToken: String,
        result: GlobalSearchResult,
        status: WatchlistStatus
    ): Boolean {
        val saved = setSearchResultWatchlistStatus(email = email, result = result, newStatus = status)
        if (saved) {
            DesktopWatchlistSync.pushLocalWatchlistNonCancellable(email, accessToken)
        }
        return saved
    }

    /**
     * Atomically marks any active Watchlist entry matching [result] (by canonical driveId/externalId
     * OR normalizedTitle + mediaType) with a tombstone (`isDeleted = true`, `updatedAt = now`),
     * persists locally, and increments [watchlistRevision] so Drive sync deletes instead of resurrecting.
     */
    fun removeSearchResultFromWatchlist(
        email: String,
        result: GlobalSearchResult
    ): Boolean {
        if (email.isBlank()) return false
        val list = loadLocalSync(email)
        var modified = false
        val removedEntries = mutableListOf<WatchlistEntry>()

        synchronized(getProfileLock(email)) {
            val baseNow = System.currentTimeMillis()
            val indicesToRemove = findMatchingIndicesForRemovalLocked(list, result)
            if (indicesToRemove.isNotEmpty()) {
                val candidateList = list.toMutableList()
                for (idx in indicesToRemove) {
                    val current = candidateList[idx]
                    removedEntries.add(current)
                    candidateList[idx] = current.copy(
                        isDeleted = true,
                        updatedAt = maxOf(baseNow, current.updatedAt + 1L)
                    )
                }
                if (commitCandidateListLocked(email, list, candidateList)) {
                    modified = true
                } else {
                    removedEntries.clear()
                }
            }
        }

        if (modified) {
            DesktopWatchlistSync.markPendingPush()
            if (result.mediaType == SearchMediaType.MOVIE) {
                val clearTargets = linkedSetOf<String>()
                (result.driveMediaItem?.id?.takeIf { it.isNotBlank() } ?: result.id)
                    .takeIf { it.isNotBlank() }
                    ?.let { clearTargets.add(it) }
                for (removed in removedEntries) {
                    removed.driveId?.trim()
                        ?.takeIf { it.isNotBlank() && !isExternalCanonicalId(it) }
                        ?.let { clearTargets.add(it) }
                }
                for (targetId in clearTargets) {
                    DesktopWatchHistoryManager.clearMediaWatchedFlag(email, targetId)
                }
            }
        }
        return modified
    }

    /**
     * Marks the Watchlist entry matching [result] as a deleted tombstone (`isDeleted = true` with fresh
     * `updatedAt`) locally (< 5 ms) and launches non-cancellable cloud sync so Google Drive propagates
     * the deletion across Desktop and Android instead of resurrecting it on the next pull.
     */
    fun removeSearchResultFromWatchlist(
        email: String,
        accessToken: String,
        result: GlobalSearchResult
    ) {
        val modified = removeSearchResultFromWatchlist(email = email, result = result)
        if (modified) {
            DesktopWatchlistSync.pushLocalWatchlistNonCancellable(email, accessToken)
            if (result.mediaType == SearchMediaType.MOVIE && accessToken.isNotBlank()) {
                CoroutineScope(Dispatchers.IO + NonCancellable).launch {
                    DesktopWatchHistorySync.pushLocalHistory(email, accessToken, force = true)
                }
            }
        }
    }

    private fun resolveSearchResultTitle(result: GlobalSearchResult): String {
        return if (result.mediaType == SearchMediaType.EPISODE) {
            result.parentSeriesItem?.title?.takeIf { it.isNotBlank() }
                ?: result.originalTitle.ifBlank { result.title }
        } else {
            result.title
        }.trim()
    }

    private fun resolveSearchResultMediaType(result: GlobalSearchResult): WatchlistMediaType {
        return when (result.mediaType) {
            SearchMediaType.MOVIE -> WatchlistMediaType.MOVIE
            SearchMediaType.TV_SERIES, SearchMediaType.EPISODE -> WatchlistMediaType.SERIES
        }
    }

    private fun resolveCanonicalDriveIdKey(result: GlobalSearchResult): String? {
        return if (result.isInDrive) {
            when (result.mediaType) {
                SearchMediaType.EPISODE -> result.parentSeriesItem?.id?.takeIf { it.isNotBlank() } ?: result.id.takeIf { it.isNotBlank() }
                else -> result.driveMediaItem?.id?.takeIf { it.isNotBlank() } ?: result.id.takeIf { it.isNotBlank() }
            }
        } else {
            resolveCanonicalExternalKey(result)
        }
    }

    private fun resolveCanonicalExternalKey(result: GlobalSearchResult): String? {
        val rawExternal = result.externalId.trim()
        if (rawExternal.isNotBlank()) {
            if (!result.isInDrive) return normalizeFallbackExternalId(rawExternal, result.externalSource)
            if (rawExternal != result.id) return normalizeFallbackExternalId(rawExternal, result.externalSource)
        }
        val rawImdb = result.imdbId.trim()
        if (rawImdb.startsWith("tt")) {
            return rawImdb
        }
        return if (!result.isInDrive && result.id.isNotBlank()) {
            normalizeFallbackExternalId(result.id.trim(), result.externalSource)
        } else {
            null
        }
    }

    private fun normalizeFallbackExternalId(rawId: String, source: String): String {
        val lower = rawId.lowercase()
        if (lower.startsWith("tmdb_movie_") ||
            lower.startsWith("tmdb_tv_") ||
            lower.startsWith("cinemeta_") ||
            lower.startsWith("imdb_") ||
            lower.startsWith("itunes_") ||
            (lower.startsWith("tt") && lower.length >= 7 && lower.drop(2).all { it.isDigit() })
        ) {
            return rawId
        }
        return when (source.uppercase()) {
            "CINEMETA" -> "cinemeta_$rawId"
            "IMDB" -> "imdb_$rawId"
            else -> rawId
        }
    }

    private fun findMatchingIndicesForRemovalLocked(
        list: List<WatchlistEntry>,
        result: GlobalSearchResult
    ): List<Int> {
        val resultDriveId = if (result.isInDrive) {
            resolveCanonicalDriveIdKey(result)?.takeIf { !isExternalCanonicalId(it) }
        } else {
            null
        }
        val resultExtIds = extractCanonicalExternalIds(result)

        // Phase 1: Exact canonical ID match (Drive ID or intersecting external IDs)
        val exactIdIndices = mutableListOf<Int>()
        list.forEachIndexed { idx, entry ->
            if (entry.isDeleted) return@forEachIndexed
            val driveMatch = resultDriveId != null && (entry.driveId == resultDriveId || entry.id == resultDriveId)
            val extMatch = resultExtIds.isNotEmpty() && extractCanonicalExternalIds(entry).any { it in resultExtIds }
            if (driveMatch || extMatch) {
                exactIdIndices.add(idx)
            }
        }

        // Phase 2: Guarded normalizedTitle + mediaType fallback (never crosses disjoint external IDs, Drive-vs-Cloud, or years)
        val targetTitle = resolveSearchResultTitle(result)
        val targetMediaType = resolveSearchResultMediaType(result)
        val targetNorm = normalizeTitle(targetTitle)
        val targetCatalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(targetTitle)
        val origCatalogNorm = if (result.originalTitle.isNotBlank()) {
            DesktopDriveCatalogMatcher.normalizeTitle(result.originalTitle)
        } else {
            ""
        }
        val resultYear = extractYear(result.year)
            ?: extractYear(result.driveMediaItem?.releaseYear)
            ?: extractYear(targetTitle)

        val legacyAliasIndices = mutableListOf<Int>()
        list.forEachIndexed { idx, entry ->
            if (entry.isDeleted || idx in exactIdIndices) return@forEachIndexed
            val entryExtIds = extractCanonicalExternalIds(entry)
            if (!passesPhase2TitleGuards(
                    entry = entry,
                    result = result,
                    targetMediaType = targetMediaType,
                    targetNorm = targetNorm,
                    targetCatalogNorm = targetCatalogNorm,
                    origCatalogNorm = origCatalogNorm,
                    entryExtIds = entryExtIds,
                    resultExtIds = resultExtIds,
                    resultYear = resultYear
                )
            ) {
                return@forEachIndexed
            }

            // If exact ID matches already exist, only remove legacy aliases that lack a conflicting canonical ID
            val entryDrive = entry.driveId?.trim().orEmpty()
            if (exactIdIndices.isNotEmpty() && (entryExtIds.isNotEmpty() || (entryDrive.isNotBlank() && isExternalCanonicalId(entryDrive)))) {
                return@forEachIndexed
            }

            legacyAliasIndices.add(idx)
        }

        return (exactIdIndices + legacyAliasIndices).distinct()
    }

    private fun passesPhase2TitleGuards(
        entry: WatchlistEntry,
        result: GlobalSearchResult,
        targetMediaType: WatchlistMediaType,
        targetNorm: String,
        targetCatalogNorm: String,
        origCatalogNorm: String,
        entryExtIds: Set<String>,
        resultExtIds: Set<String>,
        resultYear: Int?
    ): Boolean {
        if (entry.mediaType != targetMediaType) return false

        val entryNorm = entry.normalizedTitle.ifBlank { normalizeTitle(entry.title) }
        val entryCatalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(entry.title)
        val titleMatches = (targetNorm.isNotBlank() && entryNorm == targetNorm) ||
            (targetCatalogNorm.isNotBlank() && entryCatalogNorm == targetCatalogNorm) ||
            (origCatalogNorm.isNotBlank() && entryCatalogNorm == origCatalogNorm)
        if (!titleMatches) return false

        // Guard A: Disjoint External IDs — block cross-movie leakage (e.g., Taken 2008 tt0936501 vs Taken 1999 tt0164192)
        if (entryExtIds.isNotEmpty() && resultExtIds.isNotEmpty() && entryExtIds.none { it in resultExtIds }) {
            return false
        }

        // Guard B: Drive-bound entry must not match a separate Not-in-Drive external result via bare title
        val entryIsDriveBound = !entry.driveId.isNullOrBlank() && !isExternalCanonicalId(entry.driveId)
        if (entryIsDriveBound && !result.isInDrive && resultExtIds.isNotEmpty()) {
            return false
        }

        // Guard C: Release year compatibility (tolerance <= 1 year when both years are known)
        val entryYear = extractYear(entry.year) ?: extractYear(entry.title)
        if (entryYear != null && resultYear != null && kotlin.math.abs(entryYear - resultYear) > 1) {
            return false
        }

        return true
    }

    private fun findEntryIndexLocked(
        list: List<WatchlistEntry>,
        result: GlobalSearchResult,
        includeDeleted: Boolean
    ): Int? {
        val resultDriveId = if (result.isInDrive) {
            resolveCanonicalDriveIdKey(result)?.takeIf { !isExternalCanonicalId(it) }
        } else {
            null
        }
        val resultExtIds = extractCanonicalExternalIds(result)

        // Phase 1: Exact Canonical ID Match (Drive file ID or intersecting external canonical IDs), newest per LWW
        if (resultDriveId != null || resultExtIds.isNotEmpty()) {
            val idIdx = list.indices
                .filter { idx ->
                    val entry = list[idx]
                    if (!includeDeleted && entry.isDeleted) return@filter false
                    val driveMatch = resultDriveId != null && (entry.driveId == resultDriveId || entry.id == resultDriveId)
                    val extMatch = resultExtIds.isNotEmpty() && extractCanonicalExternalIds(entry).any { it in resultExtIds }
                    driveMatch || extMatch
                }
                .maxByOrNull { list[it].updatedAt }
            if (idIdx != null) return idIdx
        }

        // Phase 2: Guarded normalizedTitle + mediaType fallback (ONLY when Phase 1 finds no match)
        val targetTitle = resolveSearchResultTitle(result)
        val targetMediaType = resolveSearchResultMediaType(result)
        val targetNorm = normalizeTitle(targetTitle)
        val targetCatalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(targetTitle)
        val origCatalogNorm = if (result.originalTitle.isNotBlank()) {
            DesktopDriveCatalogMatcher.normalizeTitle(result.originalTitle)
        } else {
            ""
        }
        val resultYear = extractYear(result.year)
            ?: extractYear(result.driveMediaItem?.releaseYear)
            ?: extractYear(targetTitle)

        return list.indices
            .filter { idx ->
                val entry = list[idx]
                (includeDeleted || !entry.isDeleted) && passesPhase2TitleGuards(
                    entry = entry,
                    result = result,
                    targetMediaType = targetMediaType,
                    targetNorm = targetNorm,
                    targetCatalogNorm = targetCatalogNorm,
                    origCatalogNorm = origCatalogNorm,
                    entryExtIds = extractCanonicalExternalIds(entry),
                    resultExtIds = resultExtIds,
                    resultYear = resultYear
                )
            }
            .maxByOrNull { list[it].updatedAt }
    }

    /**
     * Adds a new custom or Drive-linked entry, or updates an existing match by canonical ID or
     * year/ID-compatible normalizedTitle + mediaType.
     */
    suspend fun upsertEntry(
        email: String,
        title: String,
        mediaType: WatchlistMediaType,
        status: WatchlistStatus,
        driveId: String? = null,
        posterUrl: String? = null,
        year: String = "",
        externalId: String? = null
    ) = withContext(Dispatchers.IO) {
        if (email.isBlank() || title.isBlank()) return@withContext
        val list = loadLocalSync(email)
        val cleanTitle = title.trim()
        val norm = normalizeTitle(cleanTitle)
        val cleanDriveId = driveId?.trim()?.takeIf { it.isNotBlank() }
        val cleanExternalId = externalId?.trim()?.takeIf { it.isNotBlank() }
            ?: cleanDriveId?.takeIf { isExternalCanonicalId(it) }
        val incomingYear = year.trim().ifBlank { extractYear(cleanTitle)?.toString().orEmpty() }
        val incomingYearInt = extractYear(incomingYear) ?: extractYear(cleanTitle)
        val queryExtIds = linkedSetOf<String>().apply {
            normalizeCanonicalExternalToken(cleanExternalId)?.let { add(it) }
            if (isExternalCanonicalId(cleanDriveId)) {
                normalizeCanonicalExternalToken(cleanDriveId)?.let { add(it) }
            }
        }

        synchronized(getProfileLock(email)) {
            val baseNow = System.currentTimeMillis()
            val candidateList = list.toMutableList()
            val idMatchIdx = if (cleanDriveId != null || queryExtIds.isNotEmpty()) {
                candidateList.indices
                    .filter { idx ->
                        val entry = candidateList[idx]
                        (cleanDriveId != null && (entry.driveId == cleanDriveId || entry.externalId == cleanDriveId || entry.id == cleanDriveId)) ||
                            (queryExtIds.isNotEmpty() && extractCanonicalExternalIds(entry).any { it in queryExtIds })
                    }
                    .maxByOrNull { candidateList[it].updatedAt }
            } else {
                null
            }

            val existingIdx = idMatchIdx ?: candidateList.indices
                .filter { idx ->
                    val entry = candidateList[idx]
                    if (entry.mediaType != mediaType) return@filter false
                    val entryNorm = entry.normalizedTitle.ifBlank { normalizeTitle(entry.title) }
                    if (norm.isBlank() || entryNorm != norm) return@filter false

                    val entryExtIds = extractCanonicalExternalIds(entry)
                    if (entryExtIds.isNotEmpty() && queryExtIds.isNotEmpty() && entryExtIds.none { it in queryExtIds }) {
                        return@filter false
                    }
                    val entryYearInt = extractYear(entry.year) ?: extractYear(entry.title)
                    if (entryYearInt != null && incomingYearInt != null && kotlin.math.abs(entryYearInt - incomingYearInt) > 1) {
                        return@filter false
                    }
                    true
                }
                .maxByOrNull { candidateList[it].updatedAt }

            if (existingIdx != null) {
                val existing = candidateList[existingIdx]
                val resolvedPoster = posterUrl?.takeIf { it.isNotBlank() } ?: existing.posterUrl
                val resolvedDriveId = resolvePreferredDriveId(cleanDriveId, existing.driveId)
                val resolvedExternalId = cleanExternalId ?: existing.externalId
                val resolvedYear = incomingYear.ifBlank { existing.year }
                val mergedAliases = (existing.providerAliases + listOfNotNull(cleanDriveId, cleanExternalId))
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                candidateList[existingIdx] = existing.copy(
                    title = cleanTitle,
                    normalizedTitle = norm,
                    mediaType = mediaType,
                    status = status,
                    driveId = resolvedDriveId,
                    externalId = resolvedExternalId,
                    posterUrl = resolvedPoster,
                    year = resolvedYear,
                    updatedAt = maxOf(baseNow, existing.updatedAt + 1L),
                    isDeleted = false,
                    providerAliases = mergedAliases
                )
            } else {
                val initialAliases = listOfNotNull(cleanDriveId, cleanExternalId)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                candidateList.add(
                    WatchlistEntry(
                        id = cleanDriveId ?: cleanExternalId ?: UUID.randomUUID().toString(),
                        title = cleanTitle,
                        normalizedTitle = norm,
                        mediaType = mediaType,
                        status = status,
                        driveId = cleanDriveId,
                        externalId = cleanExternalId,
                        posterUrl = posterUrl?.takeIf { it.isNotBlank() },
                        year = incomingYear,
                        addedAt = baseNow,
                        updatedAt = baseNow,
                        isDeleted = false,
                        providerAliases = initialAliases
                    )
                )
            }
            commitCandidateListLocked(email, list, candidateList)
        }
    }

    /**
     * Updates an existing watchlist item by its permanent UUID/ID.
     */
    suspend fun updateEntryById(
        email: String,
        entryId: String,
        newTitle: String? = null,
        newStatus: WatchlistStatus? = null,
        newMediaType: WatchlistMediaType? = null
    ) = withContext(Dispatchers.IO) {
        if (email.isBlank() || entryId.isBlank()) return@withContext
        val list = loadLocalSync(email)

        synchronized(getProfileLock(email)) {
            val baseNow = System.currentTimeMillis()
            val idx = list.indexOfFirst { it.id == entryId }
            if (idx >= 0) {
                val current = list[idx]
                val updatedTitle = newTitle?.trim()?.takeIf { it.isNotBlank() } ?: current.title
                val updatedNorm = normalizeTitle(updatedTitle)
                val updatedType = newMediaType ?: current.mediaType
                val titleOrTypeChanged = updatedNorm != current.normalizedTitle || updatedType != current.mediaType

                val candidateList = list.toMutableList()
                candidateList[idx] = current.copy(
                    title = updatedTitle,
                    normalizedTitle = updatedNorm,
                    status = newStatus ?: current.status,
                    mediaType = updatedType,
                    posterUrl = if (titleOrTypeChanged) null else current.posterUrl,
                    updatedAt = maxOf(baseNow, current.updatedAt + 1L),
                    isDeleted = false
                )
                if (commitCandidateListLocked(email, list, candidateList) && titleOrTypeChanged) {
                    attemptedPosterKeys.remove("${updatedType.name}:$updatedNorm")
                }
            }
        }
    }

    /**
     * Marks an entry as deleted via tombstone so it stays removed across Google Drive syncs.
     */
    suspend fun deleteEntryById(email: String, entryId: String) = withContext(Dispatchers.IO) {
        if (email.isBlank() || entryId.isBlank()) return@withContext
        val list = loadLocalSync(email)
        var removedEntry: WatchlistEntry? = null

        synchronized(getProfileLock(email)) {
            val baseNow = System.currentTimeMillis()
            val idx = list.indexOfFirst { it.id == entryId }
            if (idx >= 0) {
                val target = list[idx]
                val candidateList = list.toMutableList()
                candidateList[idx] = target.copy(
                    isDeleted = true,
                    updatedAt = maxOf(baseNow, target.updatedAt + 1L)
                )
                if (commitCandidateListLocked(email, list, candidateList)) {
                    removedEntry = target
                }
            }
        }
        if (removedEntry?.mediaType == WatchlistMediaType.MOVIE) {
            DesktopWatchHistoryManager.clearMediaWatchedFlag(email, removedEntry?.driveId ?: removedEntry?.id ?: "")
        }
    }

    /**
     * Called automatically when playback reaches >= 90% completion or during history reconciliation.
     * Promotes Watch Later / unmarked titles to WATCHED and links [driveId], while respecting
     * newer manual deletions or Rewatch selections.
     * Returns true if the Watchlist was mutated and should be pushed to Google Drive.
     */
    suspend fun autoMarkWatchedIfEligible(
        email: String,
        title: String,
        mediaType: WatchlistMediaType,
        driveId: String?,
        completionTimestampMs: Long = System.currentTimeMillis(),
        posterUrl: String? = null,
        year: String = "",
        externalId: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (email.isBlank() || title.isBlank()) return@withContext false
        val list = loadLocalSync(email)
        val cleanTitle = title.trim()
        val norm = normalizeTitle(cleanTitle)
        val catalogNorm = DesktopDriveCatalogMatcher.normalizeTitle(cleanTitle)
        val foldedNorm = foldCrossDeviceKey(cleanTitle)
        val cleanDriveId = driveId?.trim()?.takeIf { it.isNotBlank() }
        val cleanExternalId = externalId?.trim()?.takeIf { it.isNotBlank() }
            ?: cleanDriveId?.takeIf { isExternalCanonicalId(it) }
        val incomingYear = year.trim().ifBlank { extractYear(cleanTitle)?.toString().orEmpty() }
        val incomingYearInt = extractYear(incomingYear) ?: extractYear(cleanTitle)
        val queryExtIds = linkedSetOf<String>().apply {
            normalizeCanonicalExternalToken(cleanExternalId)?.let { add(it) }
            if (isExternalCanonicalId(cleanDriveId)) {
                normalizeCanonicalExternalToken(cleanDriveId)?.let { add(it) }
            }
        }

        var mutated = false
        synchronized(getProfileLock(email)) {
            val idMatchIdx = if (cleanDriveId != null || queryExtIds.isNotEmpty()) {
                list.indices
                    .filter { idx ->
                        val entry = list[idx]
                        (cleanDriveId != null && (entry.driveId == cleanDriveId || entry.externalId == cleanDriveId || entry.id == cleanDriveId)) ||
                            (queryExtIds.isNotEmpty() && extractCanonicalExternalIds(entry).any { it in queryExtIds })
                    }
                    .maxByOrNull { list[it].updatedAt }
            } else {
                null
            }

            val existingIdx = idMatchIdx ?: list.indices
                .filter { idx ->
                    val entry = list[idx]
                    if (entry.mediaType != mediaType) return@filter false
                    val titleMatches = (norm.isNotBlank() && entry.normalizedTitle == norm) ||
                        (catalogNorm.isNotBlank() && DesktopDriveCatalogMatcher.normalizeTitle(entry.title) == catalogNorm) ||
                        (foldedNorm.isNotBlank() && foldCrossDeviceKey(entry.title.ifBlank { entry.normalizedTitle }) == foldedNorm)
                    if (!titleMatches) return@filter false

                    val entryExtIds = extractCanonicalExternalIds(entry)
                    if (entryExtIds.isNotEmpty() && queryExtIds.isNotEmpty() && entryExtIds.none { it in queryExtIds }) {
                        return@filter false
                    }
                    val entryYearInt = extractYear(entry.year) ?: extractYear(entry.title)
                    if (entryYearInt != null && incomingYearInt != null && kotlin.math.abs(entryYearInt - incomingYearInt) > 1) {
                        return@filter false
                    }
                    true
                }
                .maxByOrNull { list[it].updatedAt }

            val existing = existingIdx?.let { list[it] }
            val candidateList = list.toMutableList()
            var candidateChanged = false

            if (existing != null) {
                if (existing.isDeleted && existing.updatedAt >= completionTimestampMs) {
                    return@synchronized
                }
                if (existing.status == WatchlistStatus.REWATCH && existing.updatedAt >= completionTimestampMs) {
                    return@synchronized
                }

                val resolvedDriveId = resolvePreferredDriveId(cleanDriveId, existing.driveId)
                val preservedExternalId = cleanExternalId
                    ?: existing.externalId?.takeIf { it.isNotBlank() }
                    ?: existing.driveId?.takeIf { isExternalCanonicalId(it) && it != resolvedDriveId }
                val resolvedTitle = existing.title.takeIf { it.isNotBlank() } ?: cleanTitle
                val resolvedNorm = normalizeTitle(resolvedTitle).ifBlank { norm }
                val resolvedPoster = posterUrl?.takeIf { it.isNotBlank() } ?: existing.posterUrl
                val resolvedYear = existing.year.ifBlank { incomingYear }
                val mergedAliases = (existing.providerAliases + listOfNotNull(cleanDriveId, preservedExternalId))
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()

                val alreadyWatchedSameDrive = !existing.isDeleted &&
                    existing.status == WatchlistStatus.WATCHED &&
                    (cleanDriveId == null || existing.driveId == cleanDriveId)
                val metadataBackfilled = resolvedYear != existing.year ||
                    preservedExternalId != existing.externalId ||
                    mergedAliases != existing.providerAliases ||
                    resolvedPoster != existing.posterUrl

                if (alreadyWatchedSameDrive && !metadataBackfilled) {
                    return@synchronized
                }

                val nextUpdatedAt = maxOf(completionTimestampMs, existing.updatedAt + 1L)
                candidateList[existingIdx] = existing.copy(
                    title = resolvedTitle,
                    normalizedTitle = resolvedNorm,
                    mediaType = mediaType,
                    status = WatchlistStatus.WATCHED,
                    driveId = resolvedDriveId,
                    externalId = preservedExternalId,
                    posterUrl = resolvedPoster,
                    year = resolvedYear,
                    updatedAt = nextUpdatedAt,
                    isDeleted = false,
                    providerAliases = mergedAliases
                )
                candidateChanged = true
            } else {
                val entryId = cleanDriveId ?: cleanExternalId ?: UUID.randomUUID().toString()
                val initialAliases = listOfNotNull(cleanDriveId, cleanExternalId)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                candidateList.add(
                    WatchlistEntry(
                        id = entryId,
                        title = cleanTitle,
                        normalizedTitle = norm,
                        mediaType = mediaType,
                        status = WatchlistStatus.WATCHED,
                        driveId = cleanDriveId,
                        externalId = cleanExternalId,
                        posterUrl = posterUrl?.takeIf { it.isNotBlank() },
                        year = incomingYear,
                        addedAt = completionTimestampMs,
                        updatedAt = completionTimestampMs,
                        isDeleted = false,
                        providerAliases = initialAliases
                    )
                )
                candidateChanged = true
            }
            if (candidateChanged) {
                mutated = commitCandidateListLocked(email, list, candidateList)
            }
        }

        mutated
    }

    /**
     * Reconciles already-completed standalone movies from active & archived watch history into
     * the Watchlist so cross-device Watched badges stay accurate.
     */
    suspend fun reconcileCompletedMoviesFromHistory(email: String): Boolean = withContext(Dispatchers.IO) {
        if (email.isBlank()) return@withContext false

        val catalogById = DesktopLibraryCache.loadSync(email)?.movies.orEmpty().associateBy { it.id }
        val entries = DesktopWatchHistoryManager.snapshotEntries()
        val archivedItems = DesktopWatchHistoryManager.snapshotArchivedItems()

        data class CompletedMovieCandidate(
            val fileId: String,
            val title: String,
            val timestamp: Long
        )

        val candidatesById = LinkedHashMap<String, CompletedMovieCandidate>()

        val activeIds = entries.keys
            .filter { it.endsWith("_timestamp") && !it.startsWith("series_resume_") && !it.startsWith("global_") }
            .map { it.removeSuffix("_timestamp") }
            .distinct()

        for (fileId in activeIds) {
            val isSeriesFlag = (entries["${fileId}_is_series"]?.value as? Boolean) == true
            val seriesId = (entries["${fileId}_series_id"]?.value as? String)?.trim().orEmpty()
            val seasonNum = (entries["${fileId}_season_num"]?.value as? Number)?.toInt() ?: 0
            val episodeNum = (entries["${fileId}_episode_num"]?.value as? Number)?.toInt() ?: 0
            val isSeries = isSeriesFlag || seriesId.isNotBlank() || seasonNum > 0 || episodeNum > 0
            if (isSeries) continue

            val pos = (entries["${fileId}_pos"]?.value as? Number)?.toLong() ?: 0L
            val dur = (entries["${fileId}_dur"]?.value as? Number)?.toLong() ?: 0L
            val frac = (entries["${fileId}_fraction"]?.value as? Number)?.toFloat()
                ?: if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
            val explicitWatched = entries["${fileId}_is_watched"]?.value as? Boolean
            val isWatched = explicitWatched ?: (frac >= 0.90f)
            val timestamp = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(
                (entries["${fileId}_timestamp"]?.value as? Number)?.toLong() ?: 0L
            )
            if (!isWatched || timestamp <= 0L) continue

            val historyTitle = (entries["${fileId}_title"]?.value as? String).orEmpty().trim()
            candidatesById[fileId] = CompletedMovieCandidate(
                fileId = fileId,
                title = historyTitle,
                timestamp = timestamp
            )
        }

        for ((fileId, arch) in archivedItems) {
            val isSeries = !arch.seriesId.isNullOrBlank() || arch.seasonNumber > 0 || arch.episodeNumber > 0
            if (isSeries || !arch.isWatched) continue
            val timestamp = DesktopContinueWatchingSnapshotStore.normalizeEpochMs(arch.timestamp)
            if (timestamp <= 0L) continue

            val existing = candidatesById[fileId]
            if (existing == null || timestamp > existing.timestamp) {
                candidatesById[fileId] = CompletedMovieCandidate(
                    fileId = fileId,
                    title = existing?.title?.takeIf { it.isNotBlank() } ?: arch.title.trim(),
                    timestamp = timestamp
                )
            }
        }

        var anyMutated = false
        for (candidate in candidatesById.values) {
            val catalogMovie = catalogById[candidate.fileId]
            val resolvedTitle = catalogMovie?.title?.trim()?.takeIf { it.isNotBlank() }
                ?: candidate.title.trim()
            if (resolvedTitle.isBlank()) continue

            val resolvedPoster = catalogMovie?.thumbnailUrl?.trim()?.takeIf {
                DesktopCanonicalImageCache.classifyProvenance(it) == ArtworkProvenance.OFFICIAL_CATALOG
            } ?: DesktopCanonicalImageCache.getCanonicalUrl(
                DesktopCanonicalImageCache.moviePosterKey(candidate.fileId)
            )?.takeIf {
                DesktopCanonicalImageCache.classifyProvenance(it) == ArtworkProvenance.OFFICIAL_CATALOG
            }

            val mutated = autoMarkWatchedIfEligible(
                email = email,
                title = resolvedTitle,
                mediaType = WatchlistMediaType.MOVIE,
                driveId = candidate.fileId,
                completionTimestampMs = candidate.timestamp,
                posterUrl = resolvedPoster,
                year = catalogMovie?.releaseYear.orEmpty()
            )
            if (mutated) {
                anyMutated = true
            }
        }

        anyMutated
    }

    fun hasLocalEntriesNewerThanRemote(email: String, remoteJson: String): Boolean {
        if (email.isBlank()) return false
        val local = loadLocalSync(email)
        val localSnapshot = synchronized(getProfileLock(email)) { local.toList() }
        if (localSnapshot.isEmpty()) return false
        if (remoteJson.isBlank()) return true

        val remoteEntries = parseEntriesFromJson(remoteJson)
        if (remoteEntries.isEmpty()) return true

        return localSnapshot.any { localEntry ->
            val matchingRemote = findCrossDeviceMatches(remoteEntries, localEntry)
                .maxByOrNull { it.updatedAt }
            matchingRemote == null || localEntry.updatedAt > matchingRemote.updatedAt
        }
    }

    fun hasDifferencesWithRemote(email: String, remoteJson: String): Boolean {
        if (email.isBlank()) return false
        if (hasLocalEntriesNewerThanRemote(email, remoteJson)) return true
        val local = loadLocalSync(email)
        val localSnapshot = synchronized(getProfileLock(email)) { local.toList() }
        val remoteEntries = parseEntriesFromJson(remoteJson)
        if (localSnapshot.size != remoteEntries.size) return true

        return remoteEntries.any { remoteEntry ->
            val matchIdx = findCrossDeviceMatchIndex(localSnapshot, remoteEntry)
            val matchingLocal = if (matchIdx >= 0) localSnapshot[matchIdx] else null
            matchingLocal == null ||
                matchingLocal.status != remoteEntry.status ||
                matchingLocal.isDeleted != remoteEntry.isDeleted ||
                matchingLocal.driveId != remoteEntry.driveId
        }
    }

    /**
     * Merges remote Google Drive `clotube_watchlist.json` entries (from either Desktop or Android)
     * using Last-Write-Wins per canonical ID / normalizedTitle + mediaType, preserving deletion tombstones.
     */
    fun mergeRemotePayload(email: String, remoteJson: String): Boolean {
        if (email.isBlank() || remoteJson.isBlank()) return false
        val local = loadLocalSync(email)
        var changed = false

        try {
            val remoteEntries = parseEntriesFromJson(remoteJson)
            if (remoteEntries.isEmpty()) return false

            synchronized(getProfileLock(email)) {
                val candidateList = local.toMutableList()
                var candidateChanged = false
                for (remoteEntry in remoteEntries) {
                    val matchedIndices = findCrossDeviceMatchIndices(candidateList, remoteEntry)
                    if (matchedIndices.isEmpty()) {
                        candidateList.add(remoteEntry)
                        candidateChanged = true
                    } else {
                        val primaryIdx = matchedIndices.first()
                        val matchedEntries = matchedIndices.map { candidateList[it] }
                        val localEntry = matchedEntries.maxBy { it.updatedAt }
                        val mergedAliases = (matchedEntries.flatMap { entry ->
                            entry.providerAliases + listOfNotNull(
                                entry.externalId,
                                entry.driveId?.takeIf { isExternalCanonicalId(it) }
                            )
                        } + remoteEntry.providerAliases + listOfNotNull(
                            remoteEntry.externalId,
                            remoteEntry.driveId?.takeIf { isExternalCanonicalId(it) }
                        )).map { it.trim() }.filter { it.isNotBlank() }.distinct()
                        val mergedDriveId = matchedEntries.fold(remoteEntry.driveId) { acc, e ->
                            resolvePreferredDriveId(acc, e.driveId)
                        }
                        val mergedExternalId = matchedEntries.firstNotNullOfOrNull { it.externalId?.takeIf { s -> s.isNotBlank() } }
                            ?: remoteEntry.externalId?.takeIf { it.isNotBlank() }
                        val mergedPoster = (listOf(localEntry.posterUrl, remoteEntry.posterUrl) + matchedEntries.map { it.posterUrl })
                            .firstOrNull { !it.isNullOrBlank() }
                        val mergedBackdrop = (listOf(localEntry.backdropUrl, remoteEntry.backdropUrl) + matchedEntries.map { it.backdropUrl })
                            .firstOrNull { !it.isNullOrBlank() }
                        val minAddedAt = minOf(matchedEntries.minOf { it.addedAt }, remoteEntry.addedAt)

                        if (remoteEntry.updatedAt > localEntry.updatedAt) {
                            candidateList[primaryIdx] = remoteEntry.copy(
                                id = localEntry.id,
                                driveId = mergedDriveId,
                                externalId = remoteEntry.externalId?.takeIf { it.isNotBlank() } ?: mergedExternalId,
                                posterUrl = remoteEntry.posterUrl?.takeIf { it.isNotBlank() } ?: mergedPoster,
                                backdropUrl = remoteEntry.backdropUrl?.takeIf { it.isNotBlank() } ?: mergedBackdrop,
                                year = remoteEntry.year.ifBlank { localEntry.year },
                                genre = remoteEntry.genre.ifBlank { localEntry.genre },
                                addedAt = minAddedAt,
                                providerAliases = mergedAliases
                            )
                            candidateChanged = true
                        } else {
                            // Backfill missing metadata even when newest local write wins LWW
                            val patched = localEntry.copy(
                                driveId = resolvePreferredDriveId(localEntry.driveId, mergedDriveId),
                                externalId = localEntry.externalId?.takeIf { it.isNotBlank() } ?: mergedExternalId,
                                posterUrl = localEntry.posterUrl?.takeIf { it.isNotBlank() } ?: mergedPoster,
                                backdropUrl = localEntry.backdropUrl?.takeIf { it.isNotBlank() } ?: mergedBackdrop,
                                year = localEntry.year.ifBlank { remoteEntry.year },
                                genre = localEntry.genre.ifBlank { remoteEntry.genre },
                                addedAt = minAddedAt,
                                providerAliases = mergedAliases
                            )
                            if (patched != candidateList[primaryIdx]) {
                                candidateList[primaryIdx] = patched
                                candidateChanged = true
                            }
                        }

                        // Consolidate any older duplicate rows sharing the same canonical identity group
                        if (matchedIndices.size > 1) {
                            val duplicateSet = matchedIndices.drop(1).toSet()
                            val deduplicated = candidateList.filterIndexed { index, _ -> index !in duplicateSet }
                            candidateList.clear()
                            candidateList.addAll(deduplicated)
                            candidateChanged = true
                        }
                    }
                }
                if (candidateChanged) {
                    changed = commitCandidateListLocked(email, local, candidateList)
                }
            }
        } catch (e: Exception) {
            System.err.println("[DesktopWatchlistManager] Error merging remote watchlist: ${e.message}")
        }
        return changed
    }

    private fun resolvePreferredDriveId(primary: String?, secondary: String?): String? {
        val p = primary?.takeIf { it.isNotBlank() }
        val s = secondary?.takeIf { it.isNotBlank() }
        return when {
            p != null && !isExternalCanonicalId(p) -> p
            s != null && !isExternalCanonicalId(s) -> s
            else -> p ?: s
        }
    }

    suspend fun updateEntryPoster(
        email: String,
        entryId: String,
        posterUrl: String,
        expectedNormalizedTitle: String? = null,
        expectedMediaType: WatchlistMediaType? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (email.isBlank() || entryId.isBlank() || posterUrl.isBlank()) return@withContext false
        val list = loadLocalSync(email)
        synchronized(getProfileLock(email)) {
            val baseNow = System.currentTimeMillis()
            val idx = list.indexOfFirst { it.id == entryId }
            if (idx < 0) return@synchronized false
            val target = list[idx]
            if (expectedNormalizedTitle != null && target.normalizedTitle != expectedNormalizedTitle) {
                return@synchronized false
            }
            if (expectedMediaType != null && target.mediaType != expectedMediaType) {
                return@synchronized false
            }
            if (!target.posterUrl.isNullOrBlank()) {
                return@synchronized false
            }
            val candidateList = list.toMutableList()
            candidateList[idx] = target.copy(
                posterUrl = posterUrl,
                updatedAt = maxOf(baseNow, target.updatedAt + 1L)
            )
            commitCandidateListLocked(email, list, candidateList)
        }
    }

    /**
     * Derives official poster thumbnails from the movie/series name for all off-Drive
     * Watchlist entries that do not yet have a cached posterUrl.
     */
    suspend fun resolveMissingOffDrivePosters(
        email: String,
        accessToken: String,
        driveMovies: List<DesktopMediaItem> = emptyList(),
        driveSeries: List<DesktopMediaItem> = emptyList()
    ) = withContext(Dispatchers.IO) {
        if (email.isBlank()) return@withContext

        val driveMovieByNorm = driveMovies.associateBy { normalizeTitle(it.title) }
        val driveSeriesByNorm = driveSeries.associateBy { normalizeTitle(it.title) }

        val candidates = getVisibleEntries(email).filter { entry ->
            entry.posterUrl.isNullOrBlank() &&
                entry.title.isNotBlank() &&
                !attemptedPosterKeys.contains("${entry.mediaType.name}:${entry.normalizedTitle}")
        }

        if (candidates.isEmpty()) return@withContext

        var anyUpdated = false
        for (entry in candidates) {
            val attemptKey = "${entry.mediaType.name}:${entry.normalizedTitle}"
            attemptedPosterKeys.add(attemptKey)

            val matchedDrivePoster = when (entry.mediaType) {
                WatchlistMediaType.MOVIE -> driveMovieByNorm[entry.normalizedTitle]?.thumbnailUrl
                WatchlistMediaType.SERIES -> driveSeriesByNorm[entry.normalizedTitle]?.thumbnailUrl
            }?.takeIf { it.isNotBlank() && !it.contains("drive.google.com/thumbnail") }

            val derivedPoster = matchedDrivePoster ?: when (entry.mediaType) {
                WatchlistMediaType.MOVIE -> {
                    DesktopOnlineMetadataResolver.resolveMovie(entry.title).posterUrl
                }
                WatchlistMediaType.SERIES -> {
                    DesktopOnlineMetadataResolver.resolveSeries(entry.title).posterUrl.ifBlank {
                        DesktopOnlineMetadataResolver.resolveMovie(entry.title).posterUrl
                    }
                }
            }

            if (derivedPoster.isNotBlank()) {
                val saved = updateEntryPoster(
                    email = email,
                    entryId = entry.id,
                    posterUrl = derivedPoster,
                    expectedNormalizedTitle = entry.normalizedTitle,
                    expectedMediaType = entry.mediaType
                )
                if (saved) {
                    if (accessToken.isNotBlank()) {
                        DesktopThumbnailPrefetcher.enqueueSingle(derivedPoster, null, accessToken)
                    }
                    anyUpdated = true
                } else {
                    attemptedPosterKeys.remove(attemptKey)
                }
            }
        }

        if (anyUpdated && accessToken.isNotBlank()) {
            try {
                DesktopWatchlistSync.pushLocalWatchlist(email, accessToken)
            } catch (_: Exception) {}
        }
    }

    // -------------------------------------------------------------------------
    // CROSS-DEVICE JSON SERIALIZATION / DESERIALIZATION (DESKTOP <-> ANDROID)
    // -------------------------------------------------------------------------

    private fun serializePayloadJson(entries: List<WatchlistEntry>): String {
        val now = System.currentTimeMillis()
        val root = JsonObject().apply {
            addProperty("version", 1)
            addProperty("updatedAt", now)
        }

        val entriesArray = JsonArray()
        entries.sortedWith(compareBy<WatchlistEntry> { it.normalizedTitle }.thenBy { it.id })
            .forEach { entry ->
                val obj = JsonObject().apply {
                    addProperty("id", entry.id)
                    addProperty("title", entry.title)
                    addProperty("normalizedTitle", entry.normalizedTitle)
                    addProperty("mediaType", entry.mediaType.name)
                    addProperty("status", entry.status.name)
                    if (!entry.driveId.isNullOrBlank()) addProperty("driveId", entry.driveId)
                    if (!entry.externalId.isNullOrBlank()) addProperty("externalId", entry.externalId)
                    if (!entry.posterUrl.isNullOrBlank()) addProperty("posterUrl", entry.posterUrl)
                    if (!entry.backdropUrl.isNullOrBlank()) addProperty("backdropUrl", entry.backdropUrl)
                    if (entry.year.isNotBlank()) addProperty("year", entry.year)
                    if (entry.genre.isNotBlank()) addProperty("genre", entry.genre)
                    addProperty("addedAt", entry.addedAt)
                    addProperty("updatedAt", entry.updatedAt)
                    addProperty("isDeleted", entry.isDeleted)
                    if (entry.providerAliases.isNotEmpty()) {
                        val aliasArray = JsonArray()
                        entry.providerAliases.distinct().forEach { aliasArray.add(it) }
                        add("providerAliases", aliasArray)
                    }
                }
                entriesArray.add(obj)
            }

        // Emit both `entries` (Desktop legacy) and `items` (Android WatchlistPayload) for seamless two-way sync
        root.add("entries", entriesArray)
        root.add("items", entriesArray)
        return gson.toJson(root)
    }

    private fun parseEntriesFromJson(rawJson: String): List<WatchlistEntry> {
        if (rawJson.isBlank()) return emptyList()
        val parsed = try {
            JsonParser.parseString(rawJson.trim())
        } catch (_: Exception) {
            return emptyList()
        }

        val array: JsonArray? = when {
            parsed.isJsonArray -> parsed.asJsonArray
            parsed.isJsonObject -> {
                val root = parsed.asJsonObject
                root.get("items")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?: root.get("entries")?.takeIf { it.isJsonArray }?.asJsonArray
            }
            else -> null
        }

        if (array == null) return emptyList()

        val result = ArrayList<WatchlistEntry>(array.size())
        for (i in 0 until array.size()) {
            val elem = array.get(i)
            if (elem == null || !elem.isJsonObject) continue
            parseEntryObject(elem.asJsonObject)?.let { result.add(it) }
        }
        return result
    }

    private fun parseEntryObject(obj: JsonObject): WatchlistEntry? {
        val rawId = safeString(obj, "id").trim()
        val rawTitle = safeString(obj, "title").trim()
        val rawNorm = safeString(obj, "normalizedTitle").ifBlank { safeString(obj, "normalized_title") }.trim()

        val title = rawTitle.ifBlank { rawNorm }
        if (title.isBlank() && rawId.isBlank()) return null

        val effectiveId = rawId.ifBlank { UUID.randomUUID().toString() }
        val effectiveTitle = title.ifBlank { effectiveId }
        val effectiveNorm = rawNorm.ifBlank { normalizeTitle(effectiveTitle) }

        val rawMediaType = safeString(obj, "mediaType").ifBlank { safeString(obj, "type") }
        val mediaType = WatchlistMediaType.fromRaw(rawMediaType)

        val rawStatus = safeString(obj, "status")
        val status = WatchlistStatus.fromRaw(rawStatus.ifBlank { "WATCHED" })

        val rawDriveId = safeString(obj, "driveId").ifBlank { safeString(obj, "drive_id") }.trim().ifBlank { null }
        val rawExternalId = safeString(obj, "externalId").ifBlank { safeString(obj, "external_id") }.trim().ifBlank { null }

        // Interop with Android entries where canonical Drive/TMDB ID is stored directly in `id`
        val inferredDriveId = rawDriveId ?: if (!UUID_REGEX.matches(effectiveId)) effectiveId else null
        val inferredExternalId = rawExternalId ?: when {
            isExternalCanonicalId(inferredDriveId) -> inferredDriveId
            isExternalCanonicalId(effectiveId) -> effectiveId
            else -> null
        }

        val posterUrl = safeString(obj, "posterUrl").ifBlank { safeString(obj, "poster_url") }.trim().ifBlank { null }
        val backdropUrl = safeString(obj, "backdropUrl").ifBlank { safeString(obj, "backdrop_url") }.trim().ifBlank { null }
        val year = safeString(obj, "year").trim()
        val genre = safeString(obj, "genre").trim()

        val now = System.currentTimeMillis()
        val updatedAt = normalizeTimestampMs(
            safeLong(obj, "updatedAt") ?: safeLong(obj, "updated_at") ?: now
        )
        val addedAt = normalizeTimestampMs(
            safeLong(obj, "addedAt") ?: safeLong(obj, "added_at") ?: updatedAt
        )
        val isDeleted = safeBoolean(obj, "isDeleted") ?: safeBoolean(obj, "is_deleted") ?: false
        val providerAliases = (obj.get("providerAliases") ?: obj.get("provider_aliases"))
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.mapNotNull { elem ->
                elem?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                    ?.let { runCatching { it.asString?.trim() }.getOrNull() }
                    ?.takeIf { it.isNotBlank() }
            }
            ?.distinct()
            ?: emptyList()

        return WatchlistEntry(
            id = effectiveId,
            title = effectiveTitle,
            normalizedTitle = effectiveNorm,
            mediaType = mediaType,
            status = status,
            driveId = inferredDriveId,
            externalId = inferredExternalId,
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            year = year,
            genre = genre,
            addedAt = addedAt,
            updatedAt = updatedAt,
            isDeleted = isDeleted,
            providerAliases = providerAliases
        )
    }

    private fun normalizeTimestampMs(value: Long): Long {
        return if (value in 1_000_000_000L..9_999_999_999L) value * 1000L else value
    }

    private fun safeString(obj: JsonObject, key: String): String {
        val elem: JsonElement = obj.get(key) ?: return ""
        return if (!elem.isJsonNull && elem.isJsonPrimitive) {
            try { elem.asString ?: "" } catch (_: Exception) { "" }
        } else ""
    }

    private fun safeLong(obj: JsonObject, key: String): Long? {
        val elem: JsonElement = obj.get(key) ?: return null
        if (elem.isJsonNull || !elem.isJsonPrimitive) return null
        return try { elem.asLong } catch (_: Exception) { null }
    }

    private fun safeBoolean(obj: JsonObject, key: String): Boolean? {
        val elem: JsonElement = obj.get(key) ?: return null
        if (elem.isJsonNull || !elem.isJsonPrimitive) return null
        return try { elem.asBoolean } catch (_: Exception) { null }
    }
}
