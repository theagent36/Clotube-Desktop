package com.clotube.desktop.data

import com.clotube.desktop.media.LocalStreamServer
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.ui.components.SubtitleCue
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

data class BatchSeriesMetadata(
    val title: String,
    val synopsis: String,
    val genres: String,
    val releaseYear: String,
    val posterUrl: String,
    val episodesBySeasonAndNum: Map<Pair<Int, Int>, BatchEpisodeMetadata>
)

data class BatchEpisodeMetadata(
    val title: String,
    val synopsis: String,
    val durationMs: Long,
    val thumbnailUrl: String
)

data class MovieMetadata(
    val officialTitle: String,
    val posterUrl: String = "",
    val releaseYear: String = "",
    val genre: String = "Drama",
    val language: String = "English",
    val imdbId: String = ""
)

data class MovieCastMember(
    val id: String = "",
    val name: String = "",
    val character: String = "",
    val photoUrl: String = ""
)

data class MovieRichDetails(
    val imdbId: String = "",
    val officialTitle: String = "",
    val releaseYear: String = "",
    val ratingValue: String = "",
    val ratingCount: String = "",
    val genres: String = "",
    val director: String = "",
    val plotSummary: String = "",
    val posterUrl: String = "",
    val cast: List<MovieCastMember> = emptyList()
)

data class SeriesOnlineMeta(
    val officialTitle: String,
    val tvMazeId: Long = -1L,
    val genres: String = "Series",
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val releaseYear: String = "",
    val ageRating: String = "",
    val tagline: String = "",
    val synopsis: String = "",
    val creators: String = "",
    val cast: String = ""
)

data class EpisodeOnlineMeta(
    val officialTitle: String,
    val durationMinutes: Long = 45L,
    val synopsis: String = "",
    val thumbnailUrl: String = "",
    val seasonNumber: Int = 1,
    val episodeNumber: Int = 1
) {
    val title: String get() = officialTitle
    val durationMs: Long get() = durationMinutes * 60_000L
}

data class PosterPair(
    val primaryUrl: String?,
    val fallbackUrl: String?
)

data class ImdbCastCredit(
    val name: String,
    val character: String = "",
    val photoUrl: String = ""
)

data class ImdbRelatedTitle(
    val imdbId: String = "",
    val tmdbId: Long = -1L,
    val title: String,
    val year: String = "",
    val rating: Double = 0.0,
    val posterUrl: String = "",
    val fallbackPosterUrl: String = "",
    val isSeries: Boolean = false
)

data class TrailerQualityOption(
    val label: String,
    val streamUrl: String,
    val heightPx: Int = 0,
    val audioUrl: String? = null
)

data class TrailerInfo(
    val title: String = "Official Trailer",
    val durationFormatted: String = "",
    val imdbVideoId: String = "",
    val directStreamUrl: String = "",
    val youtubeKey: String = "",
    val thumbnailUrl: String = "",
    val typeLabel: String = "Trailer",
    val isOfficial: Boolean = true
) {
    val isAvailable: Boolean
        get() = directStreamUrl.isNotBlank() || imdbVideoId.isNotBlank() || youtubeKey.isNotBlank()

    val youtubeWatchUrl: String
        get() = if (youtubeKey.isNotBlank()) "https://www.youtube.com/watch?v=$youtubeKey" else ""

    val effectiveThumbnailUrl: String
        get() = when {
            thumbnailUrl.isNotBlank() -> thumbnailUrl
            youtubeKey.isNotBlank() -> "https://i.ytimg.com/vi/$youtubeKey/hqdefault.jpg"
            else -> ""
        }

    val heroThumbnailUrl: String
        get() = when {
            youtubeKey.isNotBlank() -> "https://i.ytimg.com/vi/$youtubeKey/maxresdefault.jpg"
            thumbnailUrl.isNotBlank() -> thumbnailUrl
            else -> ""
        }
}

data class ImdbPageDetail(
    val imdbId: String = "",
    val tmdbId: Long = -1L,
    val title: String,
    val originalTitle: String = "",
    val year: String = "",
    val releaseDateFormatted: String = "",
    val certification: String = "",
    val runtimeFormatted: String = "",
    val imdbRating: String = "",
    val imdbVoteCount: String = "",
    val posterUrl: String = "",
    val fallbackPosterUrl: String = "",
    val backdropUrl: String = "",
    val genres: List<String> = emptyList(),
    val overview: String = "",
    val directors: List<String> = emptyList(),
    val writers: List<String> = emptyList(),
    val stars: List<String> = emptyList(),
    val castCredits: List<ImdbCastCredit> = emptyList(),
    val relatedTitles: List<ImdbRelatedTitle> = emptyList(),
    val trailer: TrailerInfo? = null,
    val trailers: List<TrailerInfo> = emptyList(),
    val isSeries: Boolean = false,
    val ratingFromImdb: Boolean = false
)

data class PauseScreenMetadata(
    val title: String,
    val logoUrl: String? = null,
    val fallbackLogoUrl: String? = null,
    val episodeTitle: String = "",
    val year: String = "",
    val rating: Double = 0.0,
    val contentRating: String = "",
    val seasonNumber: Int = 0,
    val episodeNumber: Int = 0,
    val synopsis: String = "",
    val isSeries: Boolean = false
)

typealias SeriesMetadata = SeriesOnlineMeta
typealias EpisodeMetadata = EpisodeOnlineMeta

object DesktopOnlineMetadataResolver {

    private val movieCache = ConcurrentHashMap<String, MovieMetadata>()
    private val seriesCache = ConcurrentHashMap<String, SeriesOnlineMeta>()
    private val episodeCache = ConcurrentHashMap<String, EpisodeOnlineMeta>()
    private val showEpisodesCache = ConcurrentHashMap<Long, Map<Pair<Int, Int>, EpisodeOnlineMeta>>()
    private val bulletproofPosterCache = ConcurrentHashMap<String, PosterPair>()
    private val imdbPageDetailCache = ConcurrentHashMap<String, ImdbPageDetail>()
    private val imdbPageDetailResolvedAtMs = ConcurrentHashMap<String, Long>()
    private val trailerCheckedCacheKeys = ConcurrentHashMap.newKeySet<String>()
    private val releaseDateCheckedCacheKeys = ConcurrentHashMap.newKeySet<String>()
    private val resolvedTrailerStreamCache = ConcurrentHashMap<String, String>()
    private val resolvedTrailerQualityCache = ConcurrentHashMap<String, List<TrailerQualityOption>>()
    private val youtubeLookupAttemptedCacheKeys = ConcurrentHashMap.newKeySet<String>()
    private val trailerCaptionsCache = ConcurrentHashMap<String, List<SubtitleCue>>()
    private val pauseMetadataCache = ConcurrentHashMap<String, PauseScreenMetadata>()
    @Volatile
    private var cachedYoutubeVisitorData: String? = null
    @Volatile
    private var cachedYoutubeVisitorDataTimestampMs: Long = 0L
    private const val YOUTUBE_VISITOR_DATA_TTL_MS = 10L * 60L * 1000L

    private val UNOFFICIAL_TRAILER_TITLE_REGEX = Regex(
        "(?i)\\b(fan[-\\s]?made|concept|parody|reaction|breakdown|explained|recap|tribute|mashup|edit|spoof|fake|review|interview|featurette)\\b"
    )
    private val OFFICIAL_STUDIO_CHANNEL_REGEX = Regex(
        "(?i)\\b(marvel|dc|disney|pixar|lucasfilm|warner|universal|paramount|sony|columbia|20th century|searchlight|lionsgate|a24|mgm|metro-goldwyn|dreamworks|illumination|netflix|prime video|amazon|hbo|max|apple tv|hulu|fx|amc|peacock|showtime|starz|bbc|itv|yrf|yash raj|red chillies|dharma|t-series|zee studios|eros|viacom18|jiostudios|jio studios|hombale|mythri|lyca|sun pictures|svf|hoichoi|chorki|pictures|studios|entertainment|films|productions|animation)\\b"
    )
    private val gson = Gson()

    private const val TMDB_IMAGE_BASE = "https://image.tmdb.org/t/p/w780"
    private const val TMDB_CACHE_SCHEMA_VERSION = 2
    private const val SPARSE_ENTRY_RETRY_TTL_MS = 7L * 60 * 1000L
    private const val CAST_HEADSHOT_TIMEOUT_MS = 4_000L
    private const val MAX_CAST_HEADSHOT_BACKFILL = 10
    private const val WIKIMEDIA_USER_AGENT = "ClotubeDesktop/2.4 (Windows; personal media client)"

    private val headshotHttpClient: OkHttpClient by lazy {
        LocalStreamServer.sharedHttpClient().newBuilder()
            .connectTimeout(CAST_HEADSHOT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(CAST_HEADSHOT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(CAST_HEADSHOT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    // -------------------------------------------------------------------------
    // PERSISTENT TMDB & ONLINE METADATA DISK CACHE
    // -------------------------------------------------------------------------
    private val metadataCacheDir: File by lazy {
        File(DesktopProfileManager.appDataRoot, "cache").apply {
            if (!exists()) mkdirs()
        }
    }
    private val tmdbCacheFile: File by lazy {
        File(metadataCacheDir, "tmdb_metadata_cache.json")
    }
    private val onlineMetadataCacheFile: File by lazy {
        File(metadataCacheDir, "metadata.json")
    }
    private val tmdbGson = com.google.gson.GsonBuilder().setPrettyPrinting().create()

    private const val METADATA_TTL_MS = 7L * 24 * 60 * 60 * 1000L

    private data class TimedMovieMetadata(
        val meta: MovieMetadata,
        val resolvedAtMs: Long
    )
    private data class TimedSeriesMetadata(
        val meta: SeriesOnlineMeta,
        val resolvedAtMs: Long
    )
    private data class PersistentOnlineMetadataCache(
        val schemaVersion: Int = 1,
        val movies: Map<String, TimedMovieMetadata> = emptyMap(),
        val series: Map<String, TimedSeriesMetadata> = emptyMap()
    )

    private val movieResolvedAtMs = ConcurrentHashMap<String, Long>()
    private val seriesResolvedAtMs = ConcurrentHashMap<String, Long>()
    private val metadataPersistLock = Any()
    private val metadataFileWriteLock = Any()
    private var metadataPersistJob: Job? = null

    private fun isSparseMovieMeta(meta: MovieMetadata): Boolean {
        return meta.officialTitle.isBlank() ||
            meta.posterUrl.isBlank() ||
            isGenericGenre(meta.genre) ||
            meta.imdbId.isBlank()
    }

    private fun isSparseSeriesMeta(meta: SeriesOnlineMeta): Boolean {
        return meta.officialTitle.isBlank() ||
            meta.posterUrl.isBlank() ||
            meta.backdropUrl.isBlank() ||
            meta.synopsis.isBlank() ||
            meta.tvMazeId <= 0L
    }

    private fun isSparseImdbPageDetail(detail: ImdbPageDetail): Boolean {
        if (detail.tmdbId <= 0L) return true
        if (detail.overview.isBlank() || detail.genres.isEmpty() || detail.posterUrl.isBlank()) return true
        if (detail.posterUrl == detail.backdropUrl) return true
        if (detail.castCredits.isEmpty()) return true
        if (detail.castCredits.take(MAX_CAST_HEADSHOT_BACKFILL).any { it.photoUrl.isBlank() }) return true
        if (detail.relatedTitles.isEmpty()) return true
        if (detail.trailer == null && detail.trailers.isEmpty()) return true
        val isReleased = detail.year.toIntOrNull()?.let { it <= java.time.Year.now().value } ?: true
        if (isReleased && detail.imdbRating.isBlank()) return true
        return false
    }

    private fun isSparseRichDetails(details: MovieRichDetails): Boolean {
        if (details.officialTitle.isBlank() || details.plotSummary.isBlank()) return true
        if (details.plotSummary.equals("No plot summary available for this title.", ignoreCase = true)) return true
        if (details.posterUrl.isBlank() || details.director.isBlank() || details.ratingValue.isBlank()) return true
        if (details.cast.isEmpty()) return true
        if (details.cast.take(MAX_CAST_HEADSHOT_BACKFILL).any { it.photoUrl.isBlank() }) return true
        return false
    }

    private fun writeFileAtomically(targetFile: File, content: String) {
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmpFile = File(parent, "${targetFile.name}.tmp")
        try {
            val bytes = content.toByteArray(Charsets.UTF_8)
            FileOutputStream(tmpFile).use { fos ->
                fos.write(bytes)
                fos.flush()
                try {
                    fos.fd.sync()
                } catch (_: Exception) {
                }
            }
            try {
                Files.move(
                    tmpFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmpFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: Exception) {
                try {
                    Files.move(
                        tmpFile.toPath(),
                        targetFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING
                    )
                } catch (_: Exception) {
                    if (targetFile.exists()) {
                        targetFile.delete()
                    }
                    if (!tmpFile.renameTo(targetFile)) {
                        Files.copy(
                            tmpFile.toPath(),
                            targetFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING
                        )
                        tmpFile.delete()
                    }
                }
            }
        } catch (_: Exception) {
            try {
                if (tmpFile.exists()) tmpFile.delete()
            } catch (_: Exception) {
            }
        }
    }

    init {
        try {
            if (onlineMetadataCacheFile.exists() && onlineMetadataCacheFile.length() > 0L) {
                val json = onlineMetadataCacheFile.readText(Charsets.UTF_8)
                val parsed = tmdbGson.fromJson(json, PersistentOnlineMetadataCache::class.java)
                val isLegacySchema = (parsed?.schemaVersion ?: 1) < TMDB_CACHE_SCHEMA_VERSION
                val now = System.currentTimeMillis()
                parsed?.movies?.forEach { (key, entry) ->
                    val meta = entry?.meta
                    if (key.isNotBlank() && meta != null && !isGenericGenre(meta.genre)) {
                        val sparse = isSparseMovieMeta(meta)
                        val ttl = if (sparse) SPARSE_ENTRY_RETRY_TTL_MS else METADATA_TTL_MS
                        val ageMs = now - entry.resolvedAtMs
                        val allowEntry = when {
                            isLegacySchema && sparse -> false
                            ageMs <= ttl -> true
                            else -> false
                        }
                        if (allowEntry) {
                            movieCache[key] = meta
                            movieResolvedAtMs[key] = entry.resolvedAtMs
                        }
                    }
                }
                parsed?.series?.forEach { (key, entry) ->
                    val meta = entry?.meta
                    if (key.isNotBlank() && meta != null) {
                        val sparse = isSparseSeriesMeta(meta)
                        val ttl = if (sparse) SPARSE_ENTRY_RETRY_TTL_MS else METADATA_TTL_MS
                        val ageMs = now - entry.resolvedAtMs
                        val allowEntry = when {
                            isLegacySchema && sparse -> false
                            ageMs <= ttl -> true
                            else -> false
                        }
                        if (allowEntry) {
                            seriesCache[key] = meta
                            seriesResolvedAtMs[key] = entry.resolvedAtMs
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        DesktopTmdbKeyManager.registerCacheInvalidator {
            invalidateTmdbBackedCaches(purgeDiskSparseEntries = true)
        }
    }

    private data class TmdbPersistentCache(
        val schemaVersion: Int = 1,
        val showIds: MutableMap<String, Long> = mutableMapOf(),
        val seasonStills: MutableMap<String, Map<Int, String>> = mutableMapOf()
    )

    private val persistentTmdbCache: TmdbPersistentCache = run {
        try {
            if (tmdbCacheFile.exists() && tmdbCacheFile.length() > 0) {
                val json = tmdbCacheFile.readText(Charsets.UTF_8)
                val parsed = tmdbGson.fromJson(json, TmdbPersistentCache::class.java) ?: TmdbPersistentCache()
                if (parsed.schemaVersion < TMDB_CACHE_SCHEMA_VERSION) {
                    TmdbPersistentCache(
                        schemaVersion = TMDB_CACHE_SCHEMA_VERSION,
                        showIds = parsed.showIds.filterValues { it > 0L }.toMutableMap(),
                        seasonStills = parsed.seasonStills.filterValues { it.isNotEmpty() }.toMutableMap()
                    )
                } else {
                    parsed
                }
            } else {
                TmdbPersistentCache(schemaVersion = TMDB_CACHE_SCHEMA_VERSION)
            }
        } catch (_: Exception) {
            TmdbPersistentCache(schemaVersion = TMDB_CACHE_SCHEMA_VERSION)
        }
    }

    private val tmdbShowIdCache = ConcurrentHashMap<String, Long>(persistentTmdbCache.showIds)
    private val tmdbSeasonStillsCache = ConcurrentHashMap<Pair<Long, Int>, Map<Int, String>>().apply {
        persistentTmdbCache.seasonStills.forEach { (key, map) ->
            val parts = key.split(":")
            if (parts.size == 2) {
                val sId = parts[0].toLongOrNull()
                val sNum = parts[1].toIntOrNull()
                if (sId != null && sNum != null) {
                    put(Pair(sId, sNum), map)
                }
            }
        }
    }

    private val metadataIoScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun persistTmdbCacheAsync() {
        metadataIoScope.launch {
            try {
                synchronized(metadataFileWriteLock) {
                    val export = TmdbPersistentCache(
                        schemaVersion = TMDB_CACHE_SCHEMA_VERSION,
                        showIds = tmdbShowIdCache.filterValues { it > 0L }.toMutableMap(),
                        seasonStills = tmdbSeasonStillsCache
                            .filterValues { it.isNotEmpty() }
                            .mapKeys { "${it.key.first}:${it.key.second}" }
                            .toMutableMap()
                    )
                    writeFileAtomically(tmdbCacheFile, tmdbGson.toJson(export))
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun persistOnlineMetadataCacheAsync() {
        synchronized(metadataPersistLock) {
            metadataPersistJob?.cancel()
            metadataPersistJob = metadataIoScope.launch {
                delay(500L)
                try {
                    val now = System.currentTimeMillis()
                    val moviesSnapshot = buildMap {
                        movieCache.forEach { (key, meta) ->
                            if (!isGenericGenre(meta.genre)) {
                                val resolvedAt = movieResolvedAtMs[key] ?: now
                                val ttl = if (isSparseMovieMeta(meta)) SPARSE_ENTRY_RETRY_TTL_MS else METADATA_TTL_MS
                                if (now - resolvedAt <= ttl) {
                                    put(key, TimedMovieMetadata(meta = meta, resolvedAtMs = resolvedAt))
                                }
                            }
                        }
                    }
                    val seriesSnapshot = buildMap {
                        seriesCache.forEach { (key, meta) ->
                            if (meta.tvMazeId > 0L || meta.posterUrl.isNotBlank()) {
                                val resolvedAt = seriesResolvedAtMs[key] ?: now
                                val ttl = if (isSparseSeriesMeta(meta)) SPARSE_ENTRY_RETRY_TTL_MS else METADATA_TTL_MS
                                if (now - resolvedAt <= ttl) {
                                    put(key, TimedSeriesMetadata(meta = meta, resolvedAtMs = resolvedAt))
                                }
                            }
                        }
                    }

                    synchronized(metadataFileWriteLock) {
                        val payload = PersistentOnlineMetadataCache(
                            schemaVersion = TMDB_CACHE_SCHEMA_VERSION,
                            movies = moviesSnapshot,
                            series = seriesSnapshot
                        )
                        writeFileAtomically(onlineMetadataCacheFile, tmdbGson.toJson(payload))
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    /**
     * Clears TMDB-backed in-memory caches (and negative/empty ID or still entries),
     * and optionally purges sparse/legacy entries from `metadata.json` and
     * `tmdb_metadata_cache.json` so re-opened titles heal immediately after a key change.
     */
    fun invalidateTmdbBackedCaches(purgeDiskSparseEntries: Boolean = true) {
        movieCache.clear()
        seriesCache.clear()
        movieResolvedAtMs.clear()
        seriesResolvedAtMs.clear()
        episodeCache.clear()
        showEpisodesCache.clear()
        richDetailsCache.clear()
        imdbPageDetailCache.clear()
        imdbPageDetailResolvedAtMs.clear()
        trailerCheckedCacheKeys.clear()
        releaseDateCheckedCacheKeys.clear()
        resolvedTrailerStreamCache.clear()
        resolvedTrailerQualityCache.clear()
        pauseMetadataCache.clear()

        tmdbShowIdCache.entries.removeIf { it.value <= 0L }
        tmdbSeasonStillsCache.entries.removeIf { it.value.isEmpty() }

        if (purgeDiskSparseEntries) {
            synchronized(metadataPersistLock) {
                metadataPersistJob?.cancel()
            }
            metadataIoScope.launch {
                synchronized(metadataFileWriteLock) {
                    try {
                        if (onlineMetadataCacheFile.exists() && onlineMetadataCacheFile.length() > 0L) {
                            val parsed = tmdbGson.fromJson(
                                onlineMetadataCacheFile.readText(Charsets.UTF_8),
                                PersistentOnlineMetadataCache::class.java
                            )
                            val cleanMovies = parsed?.movies
                                ?.filterValues { entry -> entry?.meta != null && !isSparseMovieMeta(entry.meta) }
                                .orEmpty()
                            val cleanSeries = parsed?.series
                                ?.filterValues { entry -> entry?.meta != null && !isSparseSeriesMeta(entry.meta) }
                                .orEmpty()
                            val rewritten = PersistentOnlineMetadataCache(
                                schemaVersion = TMDB_CACHE_SCHEMA_VERSION,
                                movies = cleanMovies,
                                series = cleanSeries
                            )
                            writeFileAtomically(onlineMetadataCacheFile, tmdbGson.toJson(rewritten))
                        }
                    } catch (_: Exception) {
                    }
                    try {
                        if (tmdbCacheFile.exists() && tmdbCacheFile.length() > 0L) {
                            val parsed = tmdbGson.fromJson(
                                tmdbCacheFile.readText(Charsets.UTF_8),
                                TmdbPersistentCache::class.java
                            )
                            val cleanShowIds = parsed?.showIds
                                ?.filterValues { it > 0L }
                                ?.toMutableMap()
                                ?: mutableMapOf()
                            val cleanStills = parsed?.seasonStills
                                ?.filterValues { it.isNotEmpty() }
                                ?.toMutableMap()
                                ?: mutableMapOf()
                            val rewritten = TmdbPersistentCache(
                                schemaVersion = TMDB_CACHE_SCHEMA_VERSION,
                                showIds = cleanShowIds,
                                seasonStills = cleanStills
                            )
                            writeFileAtomically(tmdbCacheFile, tmdbGson.toJson(rewritten))
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    // TMDB Movie Genre ID Map
    private val TMDB_GENRE_MAP = mapOf(
        28 to "Action",
        12 to "Adventure",
        16 to "Animation",
        35 to "Comedy",
        80 to "Crime",
        99 to "Documentary",
        18 to "Drama",
        10751 to "Family",
        14 to "Fantasy",
        36 to "History",
        27 to "Horror",
        10402 to "Music",
        9648 to "Mystery",
        10749 to "Romance",
        878 to "Sci-Fi",
        10770 to "TV Movie",
        53 to "Thriller",
        10752 to "War",
        37 to "Western"
    )

    /**
     * Resolves the entire TV series catalog and all episode metadata in a SINGLE HTTP query (~300ms)
     * instead of firing 150+ sequential HTTP requests.
     */
    fun resolveSeriesBatch(seriesTitle: String): BatchSeriesMetadata {
        val sanitized = seriesTitle
            .replace(Regex("(?i)\\b(season|s[0-9]+|complete|1080p|720p|hevc|x264|x265)\\b.*"), "")
            .trim()
        val encoded = URLEncoder.encode(sanitized, "UTF-8")
        val endpoint = "https://api.tvmaze.com/singlesearch/shows?q=$encoded&embed=episodes"

        var conn: HttpURLConnection? = null
        try {
            val url = URI(endpoint).toURL()
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4000
                readTimeout = 4000
                setRequestProperty("User-Agent", "Clotube-Windows/1.0")
            }

            if (conn.responseCode == 200) {
                val json = conn.inputStream.bufferedReader().use { it.readText() }
                val root = gson.fromJson(json, JsonObject::class.java)

                val officialTitle = root.get("name")?.asString ?: seriesTitle
                val rawSummary = root.get("summary")?.asString ?: ""
                val cleanSummary = rawSummary.replace(Regex("<.*?>"), "").trim()

                val genresArray = root.getAsJsonArray("genres")
                val genres = genresArray?.mapNotNull { it.asString }?.joinToString(", ") ?: ""

                val premiered = root.get("premiered")?.asString ?: ""
                val releaseYear = premiered.take(4)

                val imageElement = root.get("image")
                val imageObj = if (imageElement != null && !imageElement.isJsonNull && imageElement.isJsonObject) {
                    imageElement.asJsonObject
                } else null
                var posterUrl = imageObj?.get("original")?.takeIf { !it.isJsonNull }?.asString
                    ?: imageObj?.get("medium")?.takeIf { !it.isJsonNull }?.asString
                    ?: ""
                if (posterUrl.startsWith("http://")) {
                    posterUrl = posterUrl.replace("http://", "https://")
                }

                val episodeMap = mutableMapOf<Pair<Int, Int>, BatchEpisodeMetadata>()
                val embeddedElement = root.get("_embedded")
                val embedded = if (embeddedElement != null && !embeddedElement.isJsonNull && embeddedElement.isJsonObject) {
                    embeddedElement.asJsonObject
                } else null
                val episodesArray = embedded?.getAsJsonArray("episodes")

                episodesArray?.forEach { epElem ->
                    if (epElem.isJsonObject) {
                        val epObj = epElem.asJsonObject
                        val season = epObj.get("season")?.takeIf { !it.isJsonNull }?.asInt ?: 1
                        val number = epObj.get("number")?.takeIf { !it.isJsonNull }?.asInt ?: 1
                        val epName = epObj.get("name")?.takeIf { !it.isJsonNull }?.asString ?: "Episode $number"
                        val epSummary = (epObj.get("summary")?.takeIf { !it.isJsonNull }?.asString ?: "").replace(Regex("<.*?>"), "").trim()
                        val runtimeMin = epObj.get("runtime")?.takeIf { !it.isJsonNull }?.asLong ?: 45L
                        
                        // Safe JsonNull guard: prevents ClassCastException when TVMaze has no episode still
                        val epImageElement = epObj.get("image")
                        val epImageObj = if (epImageElement != null && !epImageElement.isJsonNull && epImageElement.isJsonObject) {
                            epImageElement.asJsonObject
                        } else null
                        var epThumb = epImageObj?.get("original")?.takeIf { !it.isJsonNull }?.asString
                            ?: epImageObj?.get("medium")?.takeIf { !it.isJsonNull }?.asString
                            ?: ""
                        if (epThumb.startsWith("http://")) {
                            epThumb = epThumb.replace("http://", "https://")
                        }

                        episodeMap[Pair(season, number)] = BatchEpisodeMetadata(
                            title = epName,
                            synopsis = epSummary,
                            durationMs = runtimeMin * 60_000L,
                            thumbnailUrl = epThumb
                        )
                    }
                }

                return BatchSeriesMetadata(
                    title = officialTitle,
                    synopsis = cleanSummary,
                    genres = genres,
                    releaseYear = releaseYear,
                    posterUrl = posterUrl,
                    episodesBySeasonAndNum = episodeMap
                )
            }
        } catch (e: Exception) {
            System.err.println("[MetadataResolver] Batch lookup error for $seriesTitle: ${e.message}")
        } finally {
            conn?.disconnect()
        }

        return BatchSeriesMetadata(
            title = seriesTitle,
            synopsis = "",
            genres = "Series",
            releaseYear = "",
            posterUrl = "",
            episodesBySeasonAndNum = emptyMap()
        )
    }

    fun parseSeasonNumber(name: String, fallback: Int = 1): Int {
        val match = Regex("(?i)(?:season|s)\\s*([0-9]{1,2})").find(name)
        return match?.groupValues?.get(1)?.toIntOrNull() ?: fallback
    }

    fun parseEpisodeNumber(name: String, fallback: Int = 1): Int {
        val sXe = Regex("(?i)(?:s[0-9]{1,2}[. _-]*e|ep|episode|[0-9]{1,2}x)([0-9]{1,3})").find(name)
        if (sXe != null) return sXe.groupValues[1].toIntOrNull() ?: fallback
        val numMatch = Regex("(?<![0-9])([0-9]{1,3})(?![0-9])").find(name)
        return numMatch?.groupValues?.get(1)?.toIntOrNull() ?: fallback
    }

    // Curated title, genre, and language registry (posters are fetched dynamically from live APIs)
    private val CURATED_TITLES = mapOf(
        "dune" to MovieMetadata(
            officialTitle = "Dune: Part One",
            posterUrl = "",
            releaseYear = "2021",
            genre = "Sci-Fi • Adventure • Action",
            language = "English"
        ),
        "dune part one" to MovieMetadata(
            officialTitle = "Dune: Part One",
            posterUrl = "",
            releaseYear = "2021",
            genre = "Sci-Fi • Adventure • Action",
            language = "English"
        ),
        "dune part 1" to MovieMetadata(
            officialTitle = "Dune: Part One",
            posterUrl = "",
            releaseYear = "2021",
            genre = "Sci-Fi • Adventure • Action",
            language = "English"
        ),
        "dune 2021" to MovieMetadata(
            officialTitle = "Dune: Part One",
            posterUrl = "",
            releaseYear = "2021",
            genre = "Sci-Fi • Adventure • Action",
            language = "English"
        ),
        "dune part two" to MovieMetadata(
            officialTitle = "Dune: Part Two",
            posterUrl = "",
            releaseYear = "2024",
            genre = "Sci-Fi • Adventure • Action",
            language = "English"
        ),
        "dune part 2" to MovieMetadata(
            officialTitle = "Dune: Part Two",
            posterUrl = "",
            releaseYear = "2024",
            genre = "Sci-Fi • Adventure • Action",
            language = "English"
        ),
        "top gun maverick" to MovieMetadata("Top Gun: Maverick", "", "2022", "Action • Drama", "English"),
        "top gun" to MovieMetadata("Top Gun: Maverick", "", "2022", "Action • Drama", "English"),
        "crime 101" to MovieMetadata("Crime 101", "", "2026", "Crime • Thriller", "English"),
        "12th fail" to MovieMetadata("12th Fail", "", "2023", "Biography • Drama", "Hindi"),
        "batman begins" to MovieMetadata("Batman Begins", "", "2005", "Action • Crime • Drama", "English"),
        "dhurandhar" to MovieMetadata("Dhurandhar", "", "2025", "Action • Thriller", "Hindi"),
        "dhurandhar the revenge" to MovieMetadata("Dhurandhar: The Revenge", "", "2025", "Action • Thriller", "Hindi"),
        "the vast of night" to MovieMetadata("The Vast of Night", "", "2019", "Sci-Fi • Mystery • Drama", "English"),
        "the endless" to MovieMetadata("The Endless", "", "2017", "Sci-Fi • Horror • Mystery", "English"),
        "jack reacher" to MovieMetadata("Jack Reacher", "", "2012", "Action • Mystery • Thriller", "English"),
        "glass onion" to MovieMetadata("Glass Onion: A Knives Out Mystery", "", "2022", "Mystery • Comedy • Crime", "English"),
        "6 underground" to MovieMetadata("6 Underground", "", "2019", "Action • Thriller", "English"),
        "deadpool and wolverine" to MovieMetadata("Deadpool & Wolverine", "", "2024", "Action • Comedy • Sci-Fi", "English"),
        "deadpool wolverine" to MovieMetadata("Deadpool & Wolverine", "", "2024", "Action • Comedy • Sci-Fi", "English"),
        "sanju" to MovieMetadata("Sanju", "", "2018", "Biography • Comedy • Drama", "Hindi"),
        "special 26" to MovieMetadata("Special 26", "", "2013", "Crime • Thriller • Drama", "Hindi"),
        "phantom" to MovieMetadata("Phantom", "", "2015", "Action • Thriller • Drama", "Hindi"),
        "agent vinod" to MovieMetadata("Agent Vinod", "", "2012", "Action • Thriller • Spy", "Hindi"),
        "atrangi re" to MovieMetadata("Atrangi Re", "", "2021", "Romance • Fantasy • Drama", "Hindi"),
        "dunki" to MovieMetadata("Dunki", "", "2023", "Comedy • Drama", "Hindi"),
        "half girlfriend" to MovieMetadata("Half Girlfriend", "", "2017", "Romance • Drama", "Hindi"),
        "kalki 2898 ad" to MovieMetadata("Kalki 2898 AD", "", "2024", "Sci-Fi • Action • Fantasy", "Hindi"),
        "rustom" to MovieMetadata("Rustom", "", "2016", "Crime • Drama • Thriller", "Hindi"),
        "bade miyan chote miyan" to MovieMetadata("Bade Miyan Chote Miyan", "", "2024", "Action • Comedy", "Hindi"),
        "now you see me" to MovieMetadata("Now You See Me", "", "2013", "Crime • Mystery • Thriller", "English"),
        "oppenheimer" to MovieMetadata("Oppenheimer", "", "2023", "Biography • Drama • History", "English"),
        "inception" to MovieMetadata("Inception", "", "2010", "Sci-Fi • Action • Thriller", "English"),
        "mission impossible" to MovieMetadata("Mission: Impossible", "", "1996", "Action • Adventure • Thriller", "English"),
        "dwitiyo purush" to MovieMetadata("Dwitiyo Purush", "", "2020", "Crime • Mystery • Thriller", "Bengali"),
        "alinagarer golokdhadha" to MovieMetadata("Alinagarer Golokdhadha", "", "2018", "Adventure • Mystery", "Bengali"),
        "asche abar shabor" to MovieMetadata("Asche Abar Shabor", "", "2018", "Crime • Mystery • Thriller", "Bengali"),
        "atthoi" to MovieMetadata("Atthoi", "", "2024", "Drama • Thriller", "Bengali"),
        "murder by the sea" to MovieMetadata("Murder by the Sea", "", "2022", "Crime • Mystery • Thriller", "Bengali"),
        "eagoler chokh" to MovieMetadata("Eagoler Chokh", "", "2016", "Crime • Mystery • Thriller", "Bengali"),
        "killbill society" to MovieMetadata("Killbill Society", "", "2023", "Thriller • Drama", "Bengali"),
        "sonar kella" to MovieMetadata("Sonar Kella", "", "1974", "Adventure • Mystery • Family", "Bengali"),
        "shri swapankumarer badami hydrarer kobor" to MovieMetadata("Shri Swapankumarer Badami Hydrarer Kobor", "", "2024", "Mystery • Comedy", "Bengali"),
        "bhagwat chapter one raakshas" to MovieMetadata("Bhagwat: Chapter One - Raakshas", "", "2024", "Crime • Thriller", "Hindi"),
        "bhool chuk maaf" to MovieMetadata("Bhool Chuk Maaf", "", "2024", "Comedy • Drama", "Hindi"),
        "madras cafe" to MovieMetadata("Madras Cafe", "", "2013", "Action • Thriller • Drama", "Hindi")
    )

    val CURATED_MOVIES: Map<String, MovieMetadata> get() = CURATED_TITLES

    fun isGenericGenre(genre: String?): Boolean {
        if (genre.isNullOrBlank()) return true
        val normalized = genre.trim().lowercase()
        return normalized == "drama • cinema" ||
            normalized == "movie • cinema" ||
            normalized == "action • cinema" ||
            normalized == "cinema"
    }

    fun clearCache() {
        movieCache.clear()
        seriesCache.clear()
        movieResolvedAtMs.clear()
        seriesResolvedAtMs.clear()
        episodeCache.clear()
        showEpisodesCache.clear()
        richDetailsCache.clear()
        bulletproofPosterCache.clear()
        imdbPageDetailCache.clear()
        imdbPageDetailResolvedAtMs.clear()
        trailerCheckedCacheKeys.clear()
        releaseDateCheckedCacheKeys.clear()
        resolvedTrailerStreamCache.clear()
        resolvedTrailerQualityCache.clear()
        trailerCaptionsCache.clear()
        pauseMetadataCache.clear()
    }

    // -------------------------------------------------------------------------
    // BULLETPROOF 6-SOURCE POSTER RESOLVER
    // -------------------------------------------------------------------------

    suspend fun resolveBulletproofPoster(
        rawTitle: String,
        year: String? = null,
        isSeries: Boolean = false
    ): PosterPair = withContext(Dispatchers.IO) {
        val (normalizedTitle, extractedYear) = normalizeTitleAndYearForPoster(rawTitle, year)
        if (normalizedTitle.isBlank()) return@withContext PosterPair(null, null)

        val cacheKey = "${normalizedTitle.lowercase()}|${extractedYear ?: ""}|$isSeries"
        bulletproofPosterCache[cacheKey]?.let { return@withContext it }

        val collectedUrls = LinkedHashSet<String>()

        fun collectHttpsUrl(candidate: String?) {
            val trimmed = candidate?.trim().orEmpty()
            if (trimmed.isBlank()) return
            val httpsUrl = if (trimmed.startsWith("http://", ignoreCase = true)) {
                "https://" + trimmed.substring(7)
            } else {
                trimmed
            }
            if (httpsUrl.startsWith("https://", ignoreCase = true)) {
                collectedUrls.add(httpsUrl)
            }
        }

        // Source 1 (PRIMARY — IMDb Suggestion API)
        collectHttpsUrl(fetchBulletproofPosterFromImdb(normalizedTitle, extractedYear, isSeries))

        // Source 2 (SECONDARY — TMDb v3 API)
        if (collectedUrls.size < 2) {
            collectHttpsUrl(fetchBulletproofPosterFromTmdb(normalizedTitle, extractedYear, isSeries))
        }

        // Source 3 (FALLBACK 1 — Cinemeta / Metahub)
        if (collectedUrls.size < 2) {
            collectHttpsUrl(fetchBulletproofPosterFromCinemeta(normalizedTitle, extractedYear, isSeries))
        }

        // Source 4 (FALLBACK 2 — iTunes Search API)
        if (collectedUrls.size < 2) {
            collectHttpsUrl(fetchBulletproofPosterFromItunes(normalizedTitle, extractedYear, isSeries))
        }

        // Source 5 (FALLBACK 3 — TVMaze API, when isSeries or previous sources empty)
        if (collectedUrls.size < 2 && (isSeries || collectedUrls.isEmpty())) {
            collectHttpsUrl(fetchBulletproofPosterFromTvMaze(normalizedTitle))
        }

        // Source 6 (FALLBACK 4 — Wikipedia REST Summary API)
        if (collectedUrls.size < 2) {
            collectHttpsUrl(fetchBulletproofPosterFromWikipedia(normalizedTitle))
        }

        val distinctList = collectedUrls.toList()
        val pair = PosterPair(
            primaryUrl = distinctList.getOrNull(0),
            fallbackUrl = distinctList.getOrNull(1)
        )
        if (pair.primaryUrl != null || pair.fallbackUrl != null) {
            bulletproofPosterCache[cacheKey] = pair
        }
        pair
    }

    private fun normalizeTitleAndYearForPoster(rawTitle: String, explicitYear: String?): Pair<String, String?> {
        val trimmedRaw = rawTitle.trim()
        if (trimmedRaw.isBlank()) return Pair("", explicitYear?.trim()?.takeIf { it.isNotBlank() })

        val yearPattern = Regex("(19[2-9]\\d|20[0-3]\\d)")
        var extractedYear = explicitYear?.trim()?.let { yr ->
            yearPattern.find(yr)?.groupValues?.getOrNull(1)
        }

        // Remove file extension first
        var text = trimmedRaw.replace(Regex("(?i)\\.(mkv|mp4|avi|mov|wmv|flv|webm|m4v|ts|m2ts)$"), "")

        // Extract year before stripping bracketed/parenthesized tags if explicit year was absent
        if (extractedYear == null) {
            val allYears = Regex("(?<=^|[\\s._(\\[\\-])(19[2-9]\\d|20[0-3]\\d)(?=$|[\\s._)\\]\\-])")
                .findAll(text)
                .toList()
            val candidateYear = allYears.lastOrNull()
            if (candidateYear != null) {
                val prefixBeforeYear = text.substring(0, candidateYear.range.first)
                    .replace(Regex("[\\[\\]()\\s._-]+"), "")
                if (prefixBeforeYear.isNotBlank()) {
                    extractedYear = candidateYear.groupValues[1]
                }
            }
        }

        // Strip bracketed and parenthesized tags
        text = text.replace(Regex("\\[[^\\]]*]"), " ")
        text = text.replace(Regex("\\([^)]*\\)"), " ")

        // Replace dots/underscores used as separators while preserving decimal numbers like 5.1 before token stripping
        text = text.replace('_', ' ')
        text = text.replace(Regex("(?<=\\D)\\.|\\.(?=\\D)"), " ")

        // Strip release/codec/resolution/audio tokens
        text = text.replace(
            Regex(
                "(?i)(?<![\\p{L}\\p{N}])(" +
                    "2160p|1080p|1080i|720p|480p|360p|4k|uhd|fhd|hdtv|" +
                    "web[-_\\s]*dl|web[-_\\s]*rip|webrip|bluray|blu[-_\\s]*ray|bdrip|brrip|dvdrip|remux|imax|extended|unrated|" +
                    "x264|x265|h\\.?264|h\\.?265|hevc|avc|av1|10bit|8bit|hdr10\\+?|hdr|dovi|dv|" +
                    "aac\\d*|ac3|eac3|ddp?\\d*(?:\\.\\d)?|dts[-_\\s]?hd|dts|truehd|atmos|flac|opus|" +
                    "dual[-_\\s]*audio|multi[-_\\s]*audio|esubs?|msubs?|hindi|english|bengali|tamil|telugu|" +
                    "s\\d{1,2}e\\d{1,3}|s\\d{1,2}|season\\s*\\d{1,2}" +
                    ")(?![\\p{L}\\p{N}])"
            ),
            " "
        )

        text = text.replace(Regex("\\s+"), " ").trim()

        // Strip trailing year tokens if title content precedes them
        while (true) {
            val trailingYear = Regex("\\s+(19[2-9]\\d|20[0-3]\\d)$").find(text) ?: break
            val before = text.substring(0, trailingYear.range.first).trim()
            if (before.isNotBlank()) {
                if (extractedYear == null) {
                    extractedYear = trailingYear.groupValues[1]
                }
                text = before
            } else {
                break
            }
        }

        text = text.replace(Regex("^[-–—:\\s]+|[-–—:\\s]+$"), "").replace(Regex("\\s+"), " ").trim()
        return Pair(text, extractedYear)
    }

    private fun executeBulletproofHttpGet(endpoint: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            val url = URI(endpoint).toURL()
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3500
                readTimeout = 4000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ClotubeDesktop/2.1")
                setRequestProperty("Accept", "application/json")
            }
            if (connection.responseCode in 200..299) {
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun fetchBulletproofPosterFromImdb(
        cleanTitle: String,
        targetYear: String?,
        isSeries: Boolean
    ): String? {
        return try {
            val encodedPath = URLEncoder.encode(cleanTitle, "UTF-8").replace("+", "%20")
            val primaryEndpoint = "https://v3.sg.media-imdb.com/suggestion/x/$encodedPath.json"
            var jsonArray = parseImdbSuggestionArray(executeBulletproofHttpGet(primaryEndpoint))

            if (jsonArray == null || jsonArray.size() == 0) {
                val slug = cleanTitle.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
                if (slug.isNotBlank()) {
                    val firstAlphaNumLower = slug.first().let { ch ->
                        if (ch in 'a'..'z' || ch in '0'..'9') ch else 'x'
                    }
                    val fallbackEndpoint = "https://v3.sg.media-imdb.com/suggestion/$firstAlphaNumLower/$slug.json"
                    jsonArray = parseImdbSuggestionArray(executeBulletproofHttpGet(fallbackEndpoint))
                }
            }

            if (jsonArray == null || jsonArray.size() == 0) return null

            val seriesQids = setOf("tvseries", "tvminiseries")
            val movieQids = setOf("movie", "tvmovie")
            val allowedQids = seriesQids + movieQids

            var bestImageUrl: String? = null
            var bestScore = Int.MIN_VALUE

            for (i in 0 until jsonArray.size()) {
                val item = jsonArray.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val qid = item.get("qid")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase() ?: continue
                if (qid !in allowedQids) continue

                val imgObj = item.get("i")?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val rawUrl = imgObj.get("imageUrl")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: continue
                if (rawUrl.isBlank()) continue

                val imgW = imgObj.get("width")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                    runCatching { it.asInt }.getOrNull()
                } ?: 0
                val imgH = imgObj.get("height")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                    runCatching { it.asInt }.getOrNull()
                } ?: 0
                // Reject obvious widescreen stills
                if (imgW > 0 && imgH > 0 && imgW > imgH * 1.15) continue

                val itemTitle = item.get("l")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                val itemYear = item.get("y")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                    runCatching { it.asInt.toString() }.getOrNull()
                }.orEmpty()

                var score = 0
                if (itemTitle.equals(cleanTitle, ignoreCase = true)) {
                    score += 100
                } else if (isTitleSimilar(cleanTitle, itemTitle)) {
                    score += 50
                }
                val matchesType = if (isSeries) qid in seriesQids else qid in movieQids
                if (matchesType) score += 40
                if (!targetYear.isNullOrBlank() && itemYear == targetYear) score += 30
                if (imgH >= imgW && imgH > 0) score += 35
                score -= i

                if (score > bestScore) {
                    bestScore = score
                    bestImageUrl = rawUrl
                }
            }

            bestImageUrl?.let { url ->
                upgradeImdbPosterUrl(url).first
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseImdbSuggestionArray(jsonText: String?): JsonArray? {
        if (jsonText.isNullOrBlank()) return null
        return try {
            val root = JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject ?: return null
            root.get("d")?.takeIf { it.isJsonArray }?.asJsonArray
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchBulletproofPosterFromTmdb(
        cleanTitle: String,
        targetYear: String?,
        isSeries: Boolean
    ): String? {
        return try {
            val encoded = URLEncoder.encode(cleanTitle, "UTF-8").replace("+", "%20")
            val endpoint = "/3/search/multi?query=$encoded&include_adult=false&language=en-US&page=1"
            val jsonText = DesktopTmdbKeyManager.executeTmdbGet(endpoint) ?: return null
            val root = JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val results = root.get("results")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null

            var bestPosterPath: String? = null
            var bestScore = Int.MIN_VALUE

            for (i in 0 until results.size()) {
                val item = results.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val mediaType = item.get("media_type")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase() ?: continue
                if (mediaType != "movie" && mediaType != "tv") continue

                val posterPath = item.get("poster_path")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: continue
                if (posterPath.isBlank()) continue

                val itemTitle = if (mediaType == "movie") {
                    item.get("title")?.takeIf { !it.isJsonNull }?.asString
                        ?: item.get("original_title")?.takeIf { !it.isJsonNull }?.asString
                        ?: ""
                } else {
                    item.get("name")?.takeIf { !it.isJsonNull }?.asString
                        ?: item.get("original_name")?.takeIf { !it.isJsonNull }?.asString
                        ?: ""
                }.trim()

                val dateStr = if (mediaType == "movie") {
                    item.get("release_date")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                } else {
                    item.get("first_air_date")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                }

                var score = 0
                if (itemTitle.equals(cleanTitle, ignoreCase = true)) {
                    score += 100
                } else if (isTitleSimilar(cleanTitle, itemTitle)) {
                    score += 50
                }
                val matchesType = if (isSeries) mediaType == "tv" else mediaType == "movie"
                if (matchesType) score += 40
                if (!targetYear.isNullOrBlank() && dateStr.startsWith(targetYear)) score += 30
                score -= i

                if (score > bestScore) {
                    bestScore = score
                    bestPosterPath = posterPath
                }
            }

            bestPosterPath?.let { path ->
                val normalizedPath = if (path.startsWith("/")) path else "/$path"
                "https://image.tmdb.org/t/p/w500$normalizedPath"
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchBulletproofPosterFromCinemeta(
        cleanTitle: String,
        targetYear: String?,
        isSeries: Boolean
    ): String? {
        return try {
            val primaryType = if (isSeries) "series" else "movie"
            val secondaryType = if (isSeries) "movie" else "series"

            queryCinemetaCatalogPoster(cleanTitle, targetYear, primaryType)
                ?: queryCinemetaCatalogPoster(cleanTitle, targetYear, secondaryType)
        } catch (_: Exception) {
            null
        }
    }

    private fun queryCinemetaCatalogPoster(
        cleanTitle: String,
        targetYear: String?,
        catalogType: String
    ): String? {
        val encoded = URLEncoder.encode(cleanTitle, "UTF-8").replace("+", "%20")
        val endpoint = "https://v3-cinemeta.strem.io/catalog/$catalogType/top/search=$encoded.json"
        val jsonText = executeBulletproofHttpGet(endpoint) ?: return null
        val root = JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val metas = root.get("metas")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        if (metas.size() == 0) return null

        var bestPoster: String? = null
        var bestScore = Int.MIN_VALUE

        for (i in 0 until metas.size().coerceAtMost(10)) {
            val meta = metas.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val poster = meta.get("poster")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: continue
            if (poster.isBlank()) continue

            val name = meta.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val releaseInfo = meta.get("releaseInfo")?.takeIf { !it.isJsonNull }?.asString
                ?: meta.get("year")?.takeIf { !it.isJsonNull }?.asString
                ?: ""

            var score = 0
            if (name.equals(cleanTitle, ignoreCase = true)) {
                score += 100
            } else if (isTitleSimilar(cleanTitle, name)) {
                score += 50
            }
            if (!targetYear.isNullOrBlank() && releaseInfo.contains(targetYear)) score += 30
            score -= i

            if (score > bestScore) {
                bestScore = score
                bestPoster = poster
            }
        }
        return bestPoster
    }

    private fun fetchBulletproofPosterFromItunes(
        cleanTitle: String,
        targetYear: String?,
        isSeries: Boolean
    ): String? {
        return try {
            val encoded = URLEncoder.encode(cleanTitle, "UTF-8")
            val mediaParam = if (isSeries) "tvShow" else "movie"
            val endpoint = "https://itunes.apple.com/search?term=$encoded&media=$mediaParam&limit=5"
            val jsonText = executeBulletproofHttpGet(endpoint) ?: return null
            val root = JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val results = root.get("results")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null

            var bestArt: String? = null
            var bestScore = Int.MIN_VALUE

            for (i in 0 until results.size()) {
                val item = results.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val artwork = item.get("artworkUrl100")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: continue
                if (artwork.isBlank()) continue

                val itemTitle = (item.get("trackName")?.takeIf { !it.isJsonNull }?.asString
                    ?: item.get("collectionName")?.takeIf { !it.isJsonNull }?.asString
                    ?: "").trim()
                val releaseDate = item.get("releaseDate")?.takeIf { !it.isJsonNull }?.asString.orEmpty()

                var score = 0
                if (itemTitle.equals(cleanTitle, ignoreCase = true)) {
                    score += 100
                } else if (isTitleSimilar(cleanTitle, itemTitle)) {
                    score += 50
                }
                if (!targetYear.isNullOrBlank() && releaseDate.startsWith(targetYear)) score += 30
                score -= i

                if (score > bestScore) {
                    bestScore = score
                    bestArt = artwork
                }
            }

            bestArt?.replace("100x100bb", "600x900bb")
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchBulletproofPosterFromTvMaze(cleanTitle: String): String? {
        return try {
            val encoded = URLEncoder.encode(cleanTitle, "UTF-8")
            val endpoint = "https://api.tvmaze.com/singlesearch/shows?q=$encoded"
            val jsonText = executeBulletproofHttpGet(endpoint) ?: return null
            val root = JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val imageObj = root.get("image")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val raw = imageObj.get("original")?.takeIf { !it.isJsonNull }?.asString?.trim()
                ?: imageObj.get("medium")?.takeIf { !it.isJsonNull }?.asString?.trim()
                ?: return null
            raw.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchBulletproofPosterFromWikipedia(cleanTitle: String): String? {
        return try {
            val encoded = URLEncoder.encode(cleanTitle.replace(' ', '_'), "UTF-8").replace("+", "%20")
            val endpoint = "https://en.wikipedia.org/api/rest_v1/page/summary/$encoded"
            val jsonText = executeBulletproofHttpGet(endpoint) ?: return null
            val root = JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val pageType = root.get("type")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            if (pageType.equals("disambiguation", ignoreCase = true)) return null

            val origUrl = root.get("originalimage")?.takeIf { it.isJsonObject }?.asJsonObject
                ?.get("source")?.takeIf { !it.isJsonNull }?.asString?.trim()
            val thumbUrl = root.get("thumbnail")?.takeIf { it.isJsonObject }?.asJsonObject
                ?.get("source")?.takeIf { !it.isJsonNull }?.asString?.trim()
            origUrl?.takeIf { it.isNotBlank() } ?: thumbUrl?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    fun resolveMovieSync(rawFileName: String): MovieMetadata {
        val (cleanTitle, releaseYear) = extractMovieQueryAndYear(rawFileName)
        val lowerKey = cleanTitle.lowercase().replace(Regex("[^a-z0-9]"), " ").replace(Regex("\\s+"), " ").trim()

        CURATED_TITLES[lowerKey]?.let { return it }

        // Sort by key length descending so specific titles like "dune part two" match before generic "dune"
        val sortedCurated = CURATED_TITLES.entries.sortedByDescending { it.key.length }
        for ((key, meta) in sortedCurated) {
            if (lowerKey == key || (key.length > 3 && lowerKey.contains(key))) {
                return meta
            }
        }

        // Match partial titles where lowerKey is a significant prefix (at least 8 chars) of a curated title
        for ((key, meta) in sortedCurated) {
            if (lowerKey.length >= 8 && key.startsWith(lowerKey)) {
                return meta
            }
        }

        return MovieMetadata(
            officialTitle = cleanTitle,
            releaseYear = releaseYear ?: "",
            genre = "",
            language = deduceLanguageFromTitle(cleanTitle)
        )
    }

    /**
     * Actively tests whether a remote poster image URL is reachable and serves an image payload (HTTP 200..299).
     * Uses a lightweight HTTP byte-range request with a 3-second timeout.
     */
    fun isPosterUrlReachable(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        var connection: HttpURLConnection? = null
        return try {
            val targetUrl = URI(url).toURL()
            connection = (targetUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3000
                readTimeout = 3000
                instanceFollowRedirects = true
                setRequestProperty("Range", "bytes=0-0")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                setRequestProperty("Accept", "image/*,*/*;q=0.8")
            }
            val code = connection.responseCode
            val contentType = connection.contentType ?: ""
            (code in 200..299) && (contentType.startsWith("image/", ignoreCase = true) || contentType.isBlank() || code == 206)
        } catch (_: Exception) {
            false
        } finally {
            connection?.disconnect()
        }
    }

    suspend fun resolveMovie(rawFileName: String): MovieMetadata = withContext(Dispatchers.IO) {
        val trimmed = rawFileName.trim()
        movieCache[trimmed]?.takeIf { !isGenericGenre(it.genre) }?.let { return@withContext it }

        val syncMeta = resolveMovieSync(trimmed)
        val isCurated = CURATED_TITLES.values.any { it.officialTitle == syncMeta.officialTitle }
        if (isCurated && syncMeta.posterUrl.isNotBlank() && isPosterUrlReachable(syncMeta.posterUrl)) {
            movieCache[trimmed] = syncMeta
            if (!isGenericGenre(syncMeta.genre)) {
                movieResolvedAtMs[trimmed] = System.currentTimeMillis()
                persistOnlineMetadataCacheAsync()
            }
            return@withContext syncMeta
        }

        val (cleanQuery, releaseYear) = extractMovieQueryAndYear(trimmed)
        val searchCandidates = generateCandidateQueries(syncMeta.officialTitle.ifBlank { cleanQuery })

        var matchedTitle: String? = syncMeta.officialTitle.ifBlank { null }
        var matchedPoster = if (isPosterUrlReachable(syncMeta.posterUrl)) syncMeta.posterUrl else ""
        var matchedYear = syncMeta.releaseYear.ifBlank { releaseYear ?: "" }
        var matchedGenre: String? = if (!isGenericGenre(syncMeta.genre)) syncMeta.genre else null
        var matchedLanguage: String? = if (syncMeta.language.isNotBlank() && syncMeta.language != "Unknown") syncMeta.language else null
        var matchedImdbId: String = ""

        // 1. Step A: Query IMDb Suggestion API for official title, canonical IMDb ID ("tt..."), and theatrical poster
        for (candidate in searchCandidates) {
            val imdb = fetchFromImdb(candidate, matchedYear)
            if (imdb != null) {
                if (matchedTitle == null) matchedTitle = imdb.officialTitle
                if (imdb.imdbId.isNotBlank() && matchedImdbId.isBlank()) matchedImdbId = imdb.imdbId
                if (imdb.posterUrl.isNotBlank() && matchedPoster.isBlank() && isPosterUrlReachable(imdb.posterUrl)) {
                    matchedPoster = imdb.posterUrl
                }
                if (imdb.releaseYear.isNotBlank() && matchedYear.isBlank()) matchedYear = imdb.releaseYear
                if (matchedImdbId.isNotBlank() && matchedPoster.isNotBlank()) break
            }
        }

        // 2. Step B1: TMDB exact /find/{imdb_id} (if IMDb ID found)
        if (matchedImdbId.startsWith("tt")) {
            val tmdbByImdb = fetchFromTmdbByImdbId(matchedImdbId)
            if (tmdbByImdb != null) {
                if (matchedTitle == null) matchedTitle = tmdbByImdb.officialTitle
                if (tmdbByImdb.language.isNotBlank() && (matchedLanguage == null || matchedLanguage == "Unknown")) {
                    matchedLanguage = tmdbByImdb.language
                }
                if (matchedPoster.isBlank() && tmdbByImdb.posterUrl.isNotBlank() && isPosterUrlReachable(tmdbByImdb.posterUrl)) {
                    matchedPoster = tmdbByImdb.posterUrl
                }
                if (matchedYear.isBlank() && tmdbByImdb.releaseYear.isNotBlank()) matchedYear = tmdbByImdb.releaseYear
                if (matchedGenre.isNullOrBlank() && tmdbByImdb.genre.isNotBlank()) {
                    matchedGenre = tmdbByImdb.genre
                }
            }
        }

        // Step B2: Stremio Cinemeta — Direct IMDb Genres
        if (matchedGenre.isNullOrBlank() && matchedImdbId.startsWith("tt")) {
            val meta = fetchFromCinemeta(matchedImdbId)
            if (meta?.genres?.isNotBlank() == true) {
                val normalized = meta.genres
                    .split("•", ",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .take(3)
                    .joinToString(" • ")
                    .replace(Regex("(?i)\\s*•\\s*cinema\\b"), "")
                    .trim()
                if (normalized.isNotBlank() && !isGenericGenre(normalized)) {
                    matchedGenre = normalized
                }
            }
        }

        // Step B3: TMDB /search/movie
        if (matchedGenre.isNullOrBlank() || matchedLanguage.isNullOrBlank() || matchedLanguage == "Unknown" || matchedPoster.isBlank()) {
            for (candidate in searchCandidates) {
                val tmdb = fetchFromTmdbMovie(candidate, releaseYear ?: matchedYear)
                if (tmdb != null) {
                    if (matchedTitle == null) matchedTitle = tmdb.officialTitle
                    if (tmdb.language.isNotBlank() && (matchedLanguage == null || matchedLanguage == "Unknown")) {
                        matchedLanguage = tmdb.language
                    }
                    if (matchedPoster.isBlank() && tmdb.posterUrl.isNotBlank() && isPosterUrlReachable(tmdb.posterUrl)) {
                        matchedPoster = tmdb.posterUrl
                    }
                    if (matchedYear.isBlank() && tmdb.releaseYear.isNotBlank()) matchedYear = tmdb.releaseYear
                    if (matchedGenre.isNullOrBlank() && tmdb.genre.isNotBlank()) {
                        matchedGenre = tmdb.genre
                    }
                    if (!matchedGenre.isNullOrBlank() && matchedLanguage != null && matchedPoster.isNotBlank()) break
                }
            }
        }

        val queryForWiki = matchedTitle ?: searchCandidates.firstOrNull() ?: cleanQuery

        // 3. Step C: Wikipedia REST API Backup if original language, poster or genre is missing
        if (matchedLanguage.isNullOrBlank() || matchedLanguage == "Unknown" || matchedPoster.isBlank() || matchedGenre.isNullOrBlank()) {
            val wiki = fetchFromWikipedia(queryForWiki)
            if (wiki != null) {
                if (matchedTitle == null) matchedTitle = wiki.officialTitle
                if (wiki.language.isNotBlank() && wiki.language != "Unknown" && (matchedLanguage == null || matchedLanguage == "Unknown")) {
                    matchedLanguage = wiki.language
                }
                if (matchedPoster.isBlank() && wiki.posterUrl.isNotBlank() && isPosterUrlReachable(wiki.posterUrl)) {
                    matchedPoster = wiki.posterUrl
                }
                if (matchedYear.isBlank() && wiki.releaseYear.isNotBlank()) matchedYear = wiki.releaseYear
                val cleanWikiGenre = wiki.genre.replace(Regex("(?i)\\s*•\\s*cinema\\b"), "").trim()
                if (matchedGenre.isNullOrBlank() && cleanWikiGenre.isNotBlank() && !isGenericGenre(cleanWikiGenre)) {
                    matchedGenre = cleanWikiGenre
                }
            }
        }

        // 4. iTunes API as fallback for poster/genre
        if (matchedPoster.isBlank() || matchedGenre.isNullOrBlank()) {
            val itunes = fetchFromItunes(queryForWiki, matchedYear)
            if (itunes != null) {
                if (matchedTitle == null) matchedTitle = itunes.officialTitle
                if (matchedPoster.isBlank() && itunes.posterUrl.isNotBlank() && isPosterUrlReachable(itunes.posterUrl)) {
                    matchedPoster = itunes.posterUrl
                }
                if (matchedYear.isBlank() && itunes.releaseYear.isNotBlank()) matchedYear = itunes.releaseYear
                val cleanItunesGenre = itunes.genre.replace(Regex("(?i)\\s*•\\s*cinema\\b"), "").trim()
                if (matchedGenre.isNullOrBlank() && cleanItunesGenre.isNotBlank() && !isGenericGenre(cleanItunesGenre)) {
                    matchedGenre = cleanItunesGenre
                }
            }
        }

        val finalTitle = matchedTitle ?: cleanQuery
        val finalGenre = matchedGenre?.ifBlank { null }
            ?: syncMeta.genre.takeIf { !isGenericGenre(it) }
            ?: ""
        val finalLanguage = matchedLanguage?.takeIf { it != "Unknown" } ?: deduceLanguageFromTitle(finalTitle)

        val result = MovieMetadata(
            officialTitle = finalTitle,
            posterUrl = matchedPoster,
            releaseYear = matchedYear,
            genre = finalGenre,
            language = finalLanguage,
            imdbId = matchedImdbId
        )
        movieCache[trimmed] = result
        if (!isGenericGenre(result.genre)) {
            movieResolvedAtMs[trimmed] = System.currentTimeMillis()
            persistOnlineMetadataCacheAsync()
        }
        result
    }

    private fun fetchFromImdb(query: String, targetYear: String?): MovieMetadata? {
        var connection: HttpURLConnection? = null
        try {
            val slug = query.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
            if (slug.isBlank()) return null
            val firstChar = slug.first()

            val endpoint = "https://v3.sg.media-imdb.com/suggestion/$firstChar/$slug.json"
            connection = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4000
                readTimeout = 4000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            }

            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                val jsonText = connection.inputStream.bufferedReader().use { it.readText() }
                val root = JsonParser.parseString(jsonText).asJsonObject
                val results = root.getAsJsonArray("d") ?: return null

                val movieQids = setOf("movie", "tvMovie", "short")
                var bestObj: com.google.gson.JsonObject? = null

                for (i in 0 until results.size()) {
                    val item = results.get(i).asJsonObject
                    val title = item.get("l")?.asString ?: ""
                    val year = item.get("y")?.asInt?.toString() ?: ""
                    val qid = item.get("qid")?.asString ?: ""

                    if (isTitleSimilar(query, title)) {
                        if (!targetYear.isNullOrBlank() && year == targetYear && qid in movieQids) {
                            bestObj = item
                            break
                        }
                        if (bestObj == null) {
                            bestObj = item
                        } else if (qid in movieQids && (bestObj.get("qid")?.asString ?: "") !in movieQids) {
                            bestObj = item
                        }
                    }
                }

                if (bestObj != null) {
                    val officialTitle = bestObj.get("l")?.asString?.trim() ?: query
                    val year = bestObj.get("y")?.asInt?.toString() ?: ""
                    val imageObj = bestObj.getAsJsonObject("i")
                    var posterUrl = imageObj?.get("imageUrl")?.asString ?: ""

                    if (posterUrl.contains("._V1_")) {
                        posterUrl = posterUrl.replace(Regex("(?i)\\._V1_.*(\\.[a-zA-Z0-9]+)$"), "._V1_UX780_$1")
                    }

                    val validatedPoster = if (isPosterUrlReachable(posterUrl)) posterUrl else ""
                    val canonicalImdbId = bestObj.get("id")?.asString?.takeIf { it.startsWith("tt") } ?: ""

                    return MovieMetadata(
                        officialTitle = officialTitle,
                        posterUrl = validatedPoster,
                        releaseYear = year,
                        genre = "",
                        imdbId = canonicalImdbId
                    )
                }
            }
        } catch (e: Exception) {
            System.err.println("[IMDb] Movie lookup failed for $query: ${e.message}")
        } finally {
            connection?.disconnect()
        }
        return null
    }

    private data class CachedRichDetails(
        val details: MovieRichDetails,
        val cachedAtMs: Long = System.currentTimeMillis()
    ) {
        fun isExpired(): Boolean {
            val isComplete = !isSparseRichDetails(details)
            return if (isComplete) {
                false
            } else {
                System.currentTimeMillis() - cachedAtMs > SPARSE_ENTRY_RETRY_TTL_MS
            }
        }
    }

    private val richDetailsCache = ConcurrentHashMap<String, CachedRichDetails>()

    /**
     * Read-only in-memory lookup returning cached actor and director names from [richDetailsCache]
     * for normalized matching titles. Performs zero network or disk I/O.
     */
    fun getCachedCastNamesForTitle(title: String): List<String> {
        if (title.isBlank() || richDetailsCache.isEmpty()) return emptyList()

        fun normalizeLookupTitle(raw: String): String {
            return raw.lowercase()
                .replace(Regex("[^a-z0-9]+"), " ")
                .trim()
        }

        val targetNorms = LinkedHashSet<String>(2)
        val rawNorm = normalizeLookupTitle(title)
        if (rawNorm.isNotBlank()) targetNorms.add(rawNorm)
        val cleanNorm = normalizeLookupTitle(cleanTitleQuick(title))
        if (cleanNorm.isNotBlank()) targetNorms.add(cleanNorm)
        if (targetNorms.isEmpty()) return emptyList()

        val collectedNames = LinkedHashSet<String>()
        for ((cacheKey, cached) in richDetailsCache) {
            if (cached.isExpired()) continue
            val details = cached.details
            val keyTitleNorm = normalizeLookupTitle(cacheKey.substringBefore(':'))
            val officialNorm = normalizeLookupTitle(details.officialTitle)
            if (keyTitleNorm !in targetNorms && officialNorm !in targetNorms) continue

            if (details.director.isNotBlank()) {
                for (dirPart in details.director.split(',')) {
                    val trimmedDir = dirPart.trim()
                    if (trimmedDir.isNotBlank()) collectedNames.add(trimmedDir)
                }
            }
            for (member in details.cast) {
                val memberName = member.name.trim()
                if (memberName.isNotBlank()) collectedNames.add(memberName)
            }
        }
        return collectedNames.toList()
    }

    private data class CinemetaMovieMeta(
        val plotSummary: String = "",
        val imdbRating: String = "",
        val releaseYear: String = "",
        val posterUrl: String = "",
        val director: String = "",
        val genres: String = "",
        val tmdbId: Long = -1L,
        val cast: List<MovieCastMember> = emptyList()
    )

    private fun normalizePersonName(name: String): String {
        return name.lowercase().replace(Regex("[^a-z0-9]"), "")
    }

    private fun mergeCastLists(
        primary: List<MovieCastMember>,
        additional: List<MovieCastMember>,
        maxCast: Int = 20
    ): List<MovieCastMember> {
        val merged = primary.toMutableList()
        for (candidate in additional) {
            if (candidate.name.isBlank()) continue
            val norm = normalizePersonName(candidate.name)
            if (norm.isBlank()) continue

            val existingIdx = merged.indexOfFirst { normalizePersonName(it.name) == norm }
            if (existingIdx >= 0) {
                val existing = merged[existingIdx]
                val updatedPhoto = if (existing.photoUrl.isBlank() && candidate.photoUrl.isNotBlank()) candidate.photoUrl else existing.photoUrl
                val updatedChar = if (existing.character.isBlank() && candidate.character.isNotBlank()) candidate.character else existing.character
                val updatedId = if (existing.id.isBlank() && candidate.id.isNotBlank()) candidate.id else existing.id
                merged[existingIdx] = existing.copy(
                    id = updatedId,
                    character = updatedChar,
                    photoUrl = updatedPhoto
                )
            } else if (merged.size < maxCast) {
                merged.add(candidate)
            }
        }
        return merged.take(maxCast)
    }

    private fun fetchFromCinemeta(imdbId: String): CinemetaMovieMeta? {
        if (!imdbId.startsWith("tt")) return null
        var conn: HttpURLConnection? = null
        try {
            val endpoint = "https://v3-cinemeta.strem.io/meta/movie/$imdbId.json"
            conn = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4000
                readTimeout = 4000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode == 200) {
                val json = conn.inputStream.bufferedReader().use { it.readText() }
                val root = JsonParser.parseString(json).asJsonObject
                val meta = root.getAsJsonObject("meta") ?: return null
                val desc = meta.get("description")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: ""
                val rating = meta.get("imdbRating")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: ""
                val year = meta.get("year")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: ""
                val poster = meta.get("poster")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: ""
                val tmdbId = meta.get("moviedb_id")?.takeIf { !it.isJsonNull }?.asLong ?: -1L

                val directorStr = when {
                    meta.has("director") && meta.get("director").isJsonArray -> {
                        meta.getAsJsonArray("director").mapNotNull { if (!it.isJsonNull) it.asString.trim() else null }.filter { it.isNotBlank() }.joinToString(", ")
                    }
                    meta.has("director") && meta.get("director").isJsonPrimitive -> {
                        meta.get("director").asString.trim()
                    }
                    else -> ""
                }

                val genresStr = when {
                    meta.has("genres") && meta.get("genres").isJsonArray -> {
                        meta.getAsJsonArray("genres").mapNotNull { if (!it.isJsonNull) it.asString.trim() else null }.filter { it.isNotBlank() }.joinToString(" • ")
                    }
                    meta.has("genres") && meta.get("genres").isJsonPrimitive -> {
                        meta.get("genres").asString.trim()
                    }
                    else -> ""
                }

                val cinemetaCast = mutableListOf<MovieCastMember>()
                if (meta.has("credits_cast") && meta.get("credits_cast").isJsonArray) {
                    val array = meta.getAsJsonArray("credits_cast")
                    for (i in 0 until array.size()) {
                        val obj = array.get(i)
                        if (obj.isJsonObject) {
                            val cObj = obj.asJsonObject
                            val name = cObj.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: ""
                            val character = cObj.get("character")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: ""
                            val photo = cObj.get("profile_path")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: ""
                            val formattedPhoto = if (photo.isNotBlank()) "https://image.tmdb.org/t/p/w185$photo" else ""
                            if (name.isNotBlank()) {
                                cinemetaCast.add(MovieCastMember(name = name, character = character, photoUrl = formattedPhoto))
                            }
                        }
                    }
                }

                if (cinemetaCast.isEmpty() && meta.has("cast") && meta.get("cast").isJsonArray) {
                    val array = meta.getAsJsonArray("cast")
                    for (i in 0 until array.size()) {
                        val elem = array.get(i)
                        if (elem.isJsonPrimitive) {
                            val name = elem.asString.trim()
                            if (name.isNotBlank()) {
                                cinemetaCast.add(MovieCastMember(name = name))
                            }
                        } else if (elem.isJsonObject) {
                            val cObj = elem.asJsonObject
                            val name = cObj.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: ""
                            val character = cObj.get("character")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: ""
                            if (name.isNotBlank()) {
                                cinemetaCast.add(MovieCastMember(name = name, character = character))
                            }
                        }
                    }
                }

                if (cinemetaCast.isEmpty() && meta.has("links") && meta.get("links").isJsonArray) {
                    val links = meta.getAsJsonArray("links")
                    for (i in 0 until links.size()) {
                        val lObj = links.get(i)
                        if (lObj.isJsonObject) {
                            val cat = lObj.asJsonObject.get("category")?.takeIf { !it.isJsonNull }?.asString ?: ""
                            if (cat.equals("Cast", ignoreCase = true)) {
                                val name = lObj.asJsonObject.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: ""
                                if (name.isNotBlank()) {
                                    cinemetaCast.add(MovieCastMember(name = name))
                                }
                            }
                        }
                    }
                }

                return CinemetaMovieMeta(
                    plotSummary = desc,
                    imdbRating = rating,
                    releaseYear = year,
                    posterUrl = poster,
                    director = directorStr,
                    genres = genresStr,
                    tmdbId = tmdbId,
                    cast = cinemetaCast
                )
            }
        } catch (e: Exception) {
            System.err.println("[Cinemeta] Meta fetch failed for $imdbId: ${e.message}")
        } finally {
            conn?.disconnect()
        }
        return null
    }

    private fun fetchWikipediaPlotSummary(officialTitle: String, releaseYear: String = ""): String {
        val candidates = mutableListOf<String>()
        val cleanTitle = cleanHtml(officialTitle).trim()
        if (cleanTitle.isBlank()) return ""

        var searchConn: HttpURLConnection? = null
        try {
            val encodedQuery = URLEncoder.encode(cleanTitle, "UTF-8")
            val searchUrl = "https://en.wikipedia.org/w/api.php?action=opensearch&search=$encodedQuery&limit=5&namespace=0&format=json"
            searchConn = (URI(searchUrl).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4000
                readTimeout = 4000
                setRequestProperty("User-Agent", "Clotube-Windows/1.0 (contact@clotube.app)")
            }
            if (searchConn.responseCode == 200) {
                val jsonText = searchConn.inputStream.bufferedReader().use { it.readText() }
                val rootArray = JsonParser.parseString(jsonText).asJsonArray
                if (rootArray.size() >= 2) {
                    val titlesArray = rootArray.get(1).asJsonArray
                    for (i in 0 until titlesArray.size()) {
                        val articleTitle = titlesArray.get(i).asString
                        if (articleTitle.contains("film", ignoreCase = true) ||
                            articleTitle.contains("movie", ignoreCase = true) ||
                            isTitleSimilar(cleanTitle, articleTitle)
                        ) {
                            candidates.add(articleTitle)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            searchConn?.disconnect()
        }

        if (releaseYear.isNotBlank()) {
            candidates.add("$cleanTitle ($releaseYear film)")
        }
        candidates.add("$cleanTitle (film)")
        candidates.add(cleanTitle)

        for (candidate in candidates.distinct()) {
            var conn: HttpURLConnection? = null
            try {
                val encodedArticle = URLEncoder.encode(candidate.replace(" ", "_"), "UTF-8")
                val summaryUrl = "https://en.wikipedia.org/api/rest_v1/page/summary/$encodedArticle"
                conn = (URI(summaryUrl).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4000
                    readTimeout = 4000
                    setRequestProperty("User-Agent", "Clotube-Windows/1.0 (contact@clotube.app)")
                    setRequestProperty("Accept", "application/json")
                }
                if (conn.responseCode == 200) {
                    val jsonText = conn.inputStream.bufferedReader().use { it.readText() }
                    val summaryJson = JsonParser.parseString(jsonText).asJsonObject
                    val type = summaryJson.get("type")?.asString ?: ""
                    if (type.equals("disambiguation", ignoreCase = true)) {
                        continue
                    }
                    val extract = summaryJson.get("extract")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: ""
                    if (extract.isNotBlank() && !extract.contains("may refer to:", ignoreCase = true)) {
                        return extract
                    }
                }
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }
        return ""
    }

    /**
     * Resolves rich details for a movie across a 4-provider progressive enrichment chain:
     * 1. IMDb Suggestion API + IMDb Title Page scraping
     * 2. TMDB v3 Full Details & Credits (/find, /search/movie, /movie/{id}?append_to_response=credits,external_ids)
     * 3. Stremio Cinemeta Meta API (https://v3-cinemeta.strem.io/meta/movie/{imdbId}.json)
     * 4. Wikipedia REST Summary API (https://en.wikipedia.org/api/rest_v1/page/summary/...)
     * With concurrent cast headshot hydration and smart TTL caching (60s for partial results).
     */
    suspend fun resolveMovieRichDetails(rawTitle: String, fallbackYear: String = ""): MovieRichDetails = withContext(Dispatchers.IO) {
        val (cleanQuery, extractedYear) = extractMovieQueryAndYear(rawTitle)
        val targetYear = fallbackYear.ifBlank { extractedYear ?: "" }
        val cacheKey = "$cleanQuery:$targetYear".lowercase()
        richDetailsCache[cacheKey]?.let { cached ->
            if (!cached.isExpired()) {
                return@withContext cached.details
            } else {
                richDetailsCache.remove(cacheKey)
            }
        }

        var imdbId = ""
        var officialTitle = cleanQuery
        var releaseYear = targetYear
        var posterUrl = ""
        var topActorsFromSuggestion: List<String> = emptyList()

        // -------------------------------------------------------------
        // Provider 1: IMDb Suggestion API + IMDb Title Page scraping
        // -------------------------------------------------------------
        var suggestionConn: HttpURLConnection? = null
        try {
            val slug = cleanQuery.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
            if (slug.isNotBlank()) {
                val firstChar = slug.first()
                val endpoint = "https://v3.sg.media-imdb.com/suggestion/$firstChar/$slug.json"
                suggestionConn = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4000
                    readTimeout = 4000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                }
                if (suggestionConn.responseCode == HttpURLConnection.HTTP_OK) {
                    val jsonText = suggestionConn.inputStream.bufferedReader().use { it.readText() }
                    val root = JsonParser.parseString(jsonText).asJsonObject
                    val results = root.getAsJsonArray("d")
                    if (results != null && results.size() > 0) {
                        val movieQids = setOf("movie", "tvMovie", "short")
                        var bestItem: JsonObject? = null
                        for (i in 0 until results.size()) {
                            val item = results.get(i).asJsonObject
                            val title = item.get("l")?.asString ?: ""
                            val year = item.get("y")?.asInt?.toString() ?: ""
                            val qid = item.get("qid")?.asString ?: ""
                            if (isTitleSimilar(cleanQuery, title)) {
                                if (targetYear.isNotBlank() && year == targetYear && qid in movieQids) {
                                    bestItem = item
                                    break
                                }
                                if (bestItem == null) {
                                    bestItem = item
                                } else if (qid in movieQids && (bestItem.get("qid")?.asString ?: "") !in movieQids) {
                                    bestItem = item
                                }
                            }
                        }
                        bestItem?.let { item ->
                            imdbId = item.get("id")?.asString ?: ""
                            officialTitle = item.get("l")?.asString?.trim() ?: cleanQuery
                            val y = item.get("y")?.asInt?.toString() ?: ""
                            if (y.isNotBlank()) releaseYear = y
                            val img = item.getAsJsonObject("i")?.get("imageUrl")?.asString ?: ""
                            if (img.isNotBlank()) {
                                posterUrl = if (img.contains("._V1_")) {
                                    img.replace(Regex("(?i)\\._V1_.*(\\.[a-zA-Z0-9]+)$"), "._V1_UX780_$1")
                                } else img
                            }
                            val stars = item.get("s")?.asString ?: ""
                            if (stars.isNotBlank()) {
                                topActorsFromSuggestion = stars.split(",").map { it.trim() }.filter { it.isNotBlank() }
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            System.err.println("[IMDb Details] Suggestion lookup failed: ${e.message}")
        } finally {
            suggestionConn?.disconnect()
        }

        var ratingValue = ""
        var ratingCount = ""
        var genres = ""
        var director = ""
        var plotSummary = ""
        var castList = mutableListOf<MovieCastMember>()

        if (imdbId.startsWith("tt")) {
            var pageConn: HttpURLConnection? = null
            try {
                val pageUrl = "https://www.imdb.com/title/$imdbId/"
                pageConn = (URI(pageUrl).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                }
                if (pageConn.responseCode == HttpURLConnection.HTTP_OK) {
                    val html = pageConn.inputStream.bufferedReader().use { it.readText() }

                    // 1. Parse <script type="application/ld+json">
                    val ldJsonMatcher = Pattern.compile("<script\\s+type=[\"']application/ld\\+json[\"']>(.*?)</script>", Pattern.DOTALL).matcher(html)
                    while (ldJsonMatcher.find()) {
                        val snippet = ldJsonMatcher.group(1).trim()
                        try {
                            val parsed = JsonParser.parseString(snippet)
                            val ldObj = when {
                                parsed.isJsonObject -> parsed.asJsonObject
                                parsed.isJsonArray -> parsed.asJsonArray.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }.firstOrNull { it.has("@type") && (it.get("@type").asString == "Movie" || it.has("aggregateRating")) }
                                else -> null
                            }
                            if (ldObj != null) {
                                val name = ldObj.get("name")?.takeIf { !it.isJsonNull }?.asString
                                if (!name.isNullOrBlank()) officialTitle = cleanHtml(name)

                                val desc = ldObj.get("description")?.takeIf { !it.isJsonNull }?.asString
                                if (!desc.isNullOrBlank()) plotSummary = cleanHtml(desc)

                                if (ldObj.has("aggregateRating")) {
                                    val agg = ldObj.getAsJsonObject("aggregateRating")
                                    val rVal = agg.get("ratingValue")?.takeIf { !it.isJsonNull }?.asDouble
                                    if (rVal != null) {
                                        ratingValue = "%.1f".format(rVal)
                                    }
                                    val rCnt = agg.get("ratingCount")?.takeIf { !it.isJsonNull }?.asLong
                                    if (rCnt != null) {
                                        ratingCount = formatCompactVotes(rCnt)
                                    }
                                }

                                if (ldObj.has("genre")) {
                                    val gElem = ldObj.get("genre")
                                    genres = when {
                                        gElem.isJsonArray -> gElem.asJsonArray.mapNotNull { it.asString }.take(3).joinToString(" • ")
                                        gElem.isJsonPrimitive -> gElem.asString
                                        else -> ""
                                    }
                                }

                                if (ldObj.has("director")) {
                                    val dElem = ldObj.get("director")
                                    director = when {
                                        dElem.isJsonArray -> dElem.asJsonArray.mapNotNull { if (it.isJsonObject) it.asJsonObject.get("name")?.asString else null }.joinToString(", ")
                                        dElem.isJsonObject -> dElem.asJsonObject.get("name")?.asString ?: ""
                                        else -> ""
                                    }
                                }

                                if (ldObj.has("actor") && castList.isEmpty()) {
                                    val aElem = ldObj.get("actor")
                                    if (aElem.isJsonArray) {
                                        aElem.asJsonArray.forEach { actorElem ->
                                            if (actorElem.isJsonObject) {
                                                val aObj = actorElem.asJsonObject
                                                val aName = aObj.get("name")?.takeIf { !it.isJsonNull }?.asString ?: ""
                                                val aUrl = aObj.get("url")?.takeIf { !it.isJsonNull }?.asString ?: ""
                                                val aId = Regex("(nm\\d+)").find(aUrl)?.groupValues?.get(1) ?: ""
                                                if (aName.isNotBlank()) {
                                                    castList.add(MovieCastMember(id = aId, name = aName, character = "", photoUrl = ""))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                    }

                    // 2. Extract rich cast with photos & characters from __NEXT_DATA__
                    val nextDataMatcher = Pattern.compile("<script\\s+id=[\"']__NEXT_DATA__[\"']\\s+type=[\"']application/json[\"']>(.*?)</script>", Pattern.DOTALL).matcher(html)
                    if (nextDataMatcher.find()) {
                        try {
                            val nextJson = JsonParser.parseString(nextDataMatcher.group(1)).asJsonObject
                            val props = nextJson.getAsJsonObject("props")?.getAsJsonObject("pageProps")
                            val above = props?.getAsJsonObject("aboveTheFoldData")
                            val main = props?.getAsJsonObject("mainColumnData")

                            val castEdges = above?.getAsJsonObject("castPageTitle")?.getAsJsonArray("edges")
                                ?: main?.getAsJsonObject("cast")?.getAsJsonArray("edges")

                            if (castEdges != null && castEdges.size() > 0) {
                                val nextCast = mutableListOf<MovieCastMember>()
                                for (i in 0 until castEdges.size().coerceAtMost(20)) {
                                    val node = castEdges.get(i).asJsonObject.getAsJsonObject("node") ?: continue
                                    val personId = node.get("id")?.asString ?: ""
                                    val personName = node.getAsJsonObject("name")?.getAsJsonObject("nameText")?.get("text")?.asString ?: ""
                                    val rawPhoto = node.getAsJsonObject("name")?.getAsJsonObject("primaryImage")?.get("url")?.asString ?: ""
                                    val photoUrlFormatted = if (rawPhoto.contains("._V1_")) {
                                        rawPhoto.replace(Regex("(?i)\\._V1_.*(\\.[a-zA-Z0-9]+)$"), "._V1_UX300_$1")
                                    } else rawPhoto

                                    var charName = ""
                                    val charArray = node.getAsJsonArray("characters")
                                    if (charArray != null && charArray.size() > 0) {
                                        charName = charArray.get(0).asJsonObject.get("name")?.asString ?: ""
                                    }

                                    if (personName.isNotBlank()) {
                                        nextCast.add(
                                            MovieCastMember(
                                                id = personId,
                                                name = personName,
                                                character = charName,
                                                photoUrl = photoUrlFormatted
                                            )
                                        )
                                    }
                                }
                                if (nextCast.isNotEmpty()) {
                                    castList = nextCast
                                }
                            }
                        } catch (_: Exception) {}
                    }
                }
            } catch (e: Exception) {
                System.err.println("[IMDb Details] HTML extraction failed: ${e.message}")
            } finally {
                pageConn?.disconnect()
            }
        }

        if (castList.isEmpty() && topActorsFromSuggestion.isNotEmpty()) {
            topActorsFromSuggestion.take(10).forEach { actorName ->
                castList.add(MovieCastMember(name = actorName))
            }
        }

        // -------------------------------------------------------------
        // Provider 2: TMDB v3 Full Details & Credits
        // Always query TMDB whenever cast.size < 12, or any cast member lacks a character name,
        // or plotSummary/rating/director is missing
        // -------------------------------------------------------------
        var tmdbMovieId = -1L
        val shouldQueryTmdb = plotSummary.isBlank() ||
            castList.size < 12 ||
            castList.any { it.character.isBlank() } ||
            ratingValue.isBlank() ||
            director.isBlank()

        if (shouldQueryTmdb) {
            try {
                if (imdbId.startsWith("tt")) {
                    val text = DesktopTmdbKeyManager.executeTmdbGet(
                        "/3/find/$imdbId?external_source=imdb_id",
                        readTimeoutMs = 4000L
                    )
                    if (!text.isNullOrBlank()) {
                        val root = JsonParser.parseString(text).asJsonObject
                        val mResults = root.getAsJsonArray("movie_results")
                        if (mResults != null && mResults.size() > 0) {
                            tmdbMovieId = mResults.get(0).asJsonObject.get("id")?.asLong ?: -1L
                        }
                    }
                }

                if (tmdbMovieId <= 0L && targetYear.isNotBlank()) {
                    val sQuery = URLEncoder.encode(officialTitle.ifBlank { cleanQuery }, "UTF-8")
                    val text = DesktopTmdbKeyManager.executeTmdbGet(
                        "/3/search/movie?query=$sQuery&primary_release_year=$targetYear",
                        readTimeoutMs = 4000L
                    )
                    if (!text.isNullOrBlank()) {
                        val root = JsonParser.parseString(text).asJsonObject
                        val results = root.getAsJsonArray("results")
                        if (results != null && results.size() > 0) {
                            tmdbMovieId = results.get(0).asJsonObject.get("id")?.asLong ?: -1L
                        }
                    }
                }

                if (tmdbMovieId <= 0L) {
                    val sQuery = URLEncoder.encode(officialTitle.ifBlank { cleanQuery }, "UTF-8")
                    val text = DesktopTmdbKeyManager.executeTmdbGet(
                        "/3/search/movie?query=$sQuery",
                        readTimeoutMs = 4000L
                    )
                    if (!text.isNullOrBlank()) {
                        val root = JsonParser.parseString(text).asJsonObject
                        val results = root.getAsJsonArray("results")
                        if (results != null && results.size() > 0) {
                            tmdbMovieId = results.get(0).asJsonObject.get("id")?.asLong ?: -1L
                        }
                    }
                }

                if (tmdbMovieId > 0L) {
                    val text = DesktopTmdbKeyManager.executeTmdbGet(
                        "/3/movie/$tmdbMovieId?append_to_response=credits,external_ids,release_dates,videos,images,recommendations",
                        readTimeoutMs = 5000L
                    )
                    if (!text.isNullOrBlank()) {
                        val root = JsonParser.parseString(text).asJsonObject

                            val overview = root.get("overview")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: ""
                            if (plotSummary.isBlank() && overview.isNotBlank()) {
                                plotSummary = overview
                            }

                            val voteAvg = root.get("vote_average")?.takeIf { !it.isJsonNull }?.asDouble ?: 0.0
                            val voteCnt = root.get("vote_count")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
                            if (ratingValue.isBlank() && voteAvg > 0.0) {
                                ratingValue = "%.1f".format(voteAvg)
                                if (voteCnt > 0L) {
                                    ratingCount = formatCompactVotes(voteCnt)
                                }
                            }

                            val rDate = root.get("release_date")?.takeIf { !it.isJsonNull }?.asString ?: ""
                            if (releaseYear.isBlank() && rDate.length >= 4) {
                                releaseYear = rDate.take(4)
                            }

                            if (genres.isBlank() && root.has("genres")) {
                                val gArray = root.getAsJsonArray("genres")
                                if (gArray != null) {
                                    genres = gArray.mapNotNull {
                                        if (it.isJsonObject) it.asJsonObject.get("name")?.asString else null
                                    }.take(3).joinToString(" • ")
                                }
                            }

                            if (posterUrl.isBlank()) {
                                val pPath = root.get("poster_path")?.takeIf { !it.isJsonNull }?.asString ?: ""
                                if (pPath.isNotBlank()) {
                                    posterUrl = "$TMDB_IMAGE_BASE$pPath"
                                }
                            }

                            val extIds = root.getAsJsonObject("external_ids")
                            val extImdb = extIds?.get("imdb_id")?.takeIf { !it.isJsonNull }?.asString ?: ""
                            if (imdbId.isBlank() && extImdb.startsWith("tt")) {
                                imdbId = extImdb
                            }

                            val credits = root.getAsJsonObject("credits")
                            if (credits != null) {
                                if (director.isBlank() && credits.has("crew")) {
                                    val crewArray = credits.getAsJsonArray("crew")
                                    if (crewArray != null) {
                                        val directors = mutableListOf<String>()
                                        for (i in 0 until crewArray.size()) {
                                            val member = crewArray.get(i).asJsonObject
                                            val job = member.get("job")?.asString ?: ""
                                            if (job.equals("Director", ignoreCase = true)) {
                                                val dName = member.get("name")?.asString ?: ""
                                                if (dName.isNotBlank() && dName !in directors) {
                                                    directors.add(dName)
                                                }
                                            }
                                        }
                                        if (directors.isNotEmpty()) {
                                            director = directors.joinToString(", ")
                                        }
                                    }
                                }

                                if (credits.has("cast")) {
                                    val cArray = credits.getAsJsonArray("cast")
                                    if (cArray != null) {
                                        val sortedCast = (0 until cArray.size())
                                            .map { cArray.get(it).asJsonObject }
                                            .sortedBy { it.get("order")?.asInt ?: 999 }
                                            .take(20)

                                        val tmdbCast = mutableListOf<MovieCastMember>()
                                        for (cObj in sortedCast) {
                                            val cName = cObj.get("name")?.asString ?: ""
                                            val cChar = cObj.get("character")?.asString ?: ""
                                            val cPath = cObj.get("profile_path")?.takeIf { !it.isJsonNull }?.asString ?: ""
                                            val cPhoto = if (cPath.isNotBlank()) "https://image.tmdb.org/t/p/w185$cPath" else ""
                                            val cId = cObj.get("id")?.asString ?: ""
                                            if (cName.isNotBlank()) {
                                                tmdbCast.add(
                                                    MovieCastMember(
                                                        id = cId,
                                                        name = cName,
                                                        character = cChar,
                                                        photoUrl = cPhoto
                                                    )
                                                )
                                            }
                                        }
                                        if (tmdbCast.isNotEmpty()) {
                                            castList = mergeCastLists(castList, tmdbCast, maxCast = 20).toMutableList()
                                        }
                                    }
                                }
                            }
                    }
                }
            } catch (e: Exception) {
                System.err.println("[TMDB Fallback] Failed for $officialTitle: ${e.javaClass.simpleName}")
            }
        }

        // -------------------------------------------------------------
        // Provider 3: Stremio Cinemeta Meta API
        // Query Cinemeta whenever cast.size < 12, or any cast member lacks character,
        // or plotSummary/rating/director is missing
        // -------------------------------------------------------------
        val shouldQueryCinemeta = imdbId.startsWith("tt") && (
            plotSummary.isBlank() ||
            castList.size < 12 ||
            castList.any { it.character.isBlank() } ||
            ratingValue.isBlank() ||
            director.isBlank()
        )

        if (shouldQueryCinemeta) {
            val meta = fetchFromCinemeta(imdbId)
            if (meta != null) {
                if (plotSummary.isBlank() && meta.plotSummary.isNotBlank()) {
                    plotSummary = meta.plotSummary
                }
                if (ratingValue.isBlank() && meta.imdbRating.isNotBlank()) {
                    ratingValue = meta.imdbRating
                }
                if (releaseYear.isBlank() && meta.releaseYear.isNotBlank()) {
                    releaseYear = meta.releaseYear
                }
                if (director.isBlank() && meta.director.isNotBlank()) {
                    director = meta.director
                }
                if (genres.isBlank() && meta.genres.isNotBlank()) {
                    genres = meta.genres
                }
                if (posterUrl.isBlank() && meta.posterUrl.isNotBlank()) {
                    posterUrl = meta.posterUrl
                }
                if (meta.cast.isNotEmpty()) {
                    castList = mergeCastLists(castList, meta.cast, maxCast = 20).toMutableList()
                }
            }
        }

        // -------------------------------------------------------------
        // Provider 4: Wikipedia REST Summary API
        // Trigger if plotSummary.isBlank() after IMDb, TMDB, and Cinemeta
        // -------------------------------------------------------------
        if (plotSummary.isBlank()) {
            val wikiSummary = fetchWikipediaPlotSummary(officialTitle.ifBlank { cleanQuery }, releaseYear)
            if (wikiSummary.isNotBlank()) {
                plotSummary = wikiSummary
            }
        }

        if (plotSummary.isBlank()) {
            plotSummary = "No plot summary available for this title."
        }

        val missingRichPortraitIndices = castList
            .take(MAX_CAST_HEADSHOT_BACKFILL)
            .mapIndexedNotNull { idx, member ->
                if (member.photoUrl.isBlank() && member.name.isNotBlank()) idx else null
            }
        if (missingRichPortraitIndices.isNotEmpty()) {
            val backfilled = coroutineScope {
                missingRichPortraitIndices.map { idx ->
                    val member = castList[idx]
                    async(Dispatchers.IO) {
                        val photo = withTimeoutOrNull(CAST_HEADSHOT_TIMEOUT_MS) {
                            fetchActorHeadshotWithFallback(member.name, member.id)
                        }.orEmpty()
                        idx to photo
                    }
                }.awaitAll()
            }
            for ((idx, photo) in backfilled) {
                if (photo.isNotBlank()) {
                    castList[idx] = castList[idx].copy(photoUrl = photo)
                }
            }
        }

        val result = MovieRichDetails(
            imdbId = imdbId,
            officialTitle = officialTitle,
            releaseYear = releaseYear,
            ratingValue = ratingValue,
            ratingCount = ratingCount,
            genres = genres,
            director = director,
            plotSummary = plotSummary,
            posterUrl = posterUrl,
            cast = castList
        )
        richDetailsCache[cacheKey] = CachedRichDetails(result)
        result
    }

    private fun formatCompactVotes(count: Long): String {
        return when {
            count >= 1_000_000 -> "%.1fM".format(count / 1_000_000.0)
            count >= 1_000 -> "${count / 1_000}K"
            else -> count.toString()
        }
    }

    fun mapTmdbLanguageCode(code: String?): String {
        if (code.isNullOrBlank()) return ""
        return when (code.lowercase().trim()) {
            "en" -> "English"
            "hi" -> "Hindi"
            "bn" -> "Bengali"
            "ta" -> "Tamil"
            "te" -> "Telugu"
            "ml" -> "Malayalam"
            "kn" -> "Kannada"
            "mr" -> "Marathi"
            "pa" -> "Punjabi"
            "gu" -> "Gujarati"
            "ko" -> "Korean"
            "ja" -> "Japanese"
            "es" -> "Spanish"
            "fr" -> "French"
            "de" -> "German"
            else -> {
                try {
                    val display = java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.ENGLISH)
                    if (display.isNotBlank()) display.replaceFirstChar { it.uppercase() } else "English"
                } catch (_: Exception) {
                    "English"
                }
            }
        }
    }

    /**
     * Resolves canonical movie metadata directly by IMDb ID using TMDB /find endpoint.
     */
    fun fetchFromTmdbByImdbId(imdbId: String): MovieMetadata? {
        if (!imdbId.startsWith("tt")) return null
        try {
            val jsonText = DesktopTmdbKeyManager.executeTmdbGet(
                "/3/find/$imdbId?external_source=imdb_id",
                readTimeoutMs = 6000L
            ) ?: return null
            val root = JsonParser.parseString(jsonText).asJsonObject
            val movieResults = root.getAsJsonArray("movie_results")
            if (movieResults != null && movieResults.size() > 0) {
                val match = movieResults.get(0).asJsonObject
                val officialTitle = match.get("title")?.takeIf { !it.isJsonNull }?.asString?.trim()
                    ?: match.get("original_title")?.takeIf { !it.isJsonNull }?.asString?.trim()
                    ?: ""
                val posterPath = match.get("poster_path")?.takeIf { !it.isJsonNull }?.asString ?: ""
                val posterUrl = if (posterPath.isNotBlank()) "$TMDB_IMAGE_BASE$posterPath" else ""
                val releaseYear = match.get("release_date")?.takeIf { !it.isJsonNull }?.asString?.take(4) ?: ""
                val origLang = match.get("original_language")?.takeIf { !it.isJsonNull }?.asString ?: ""
                val lang = mapTmdbLanguageCode(origLang)

                val genreIds = match.getAsJsonArray("genre_ids")
                val genresList = mutableListOf<String>()
                genreIds?.forEach { idElement ->
                    if (!idElement.isJsonNull) {
                        TMDB_GENRE_MAP[idElement.asInt]?.let { genresList.add(it) }
                    }
                }
                val cleanGenre = if (genresList.isNotEmpty()) genresList.take(3).joinToString(" • ") else ""

                return MovieMetadata(
                    officialTitle = officialTitle,
                    posterUrl = posterUrl,
                    releaseYear = releaseYear,
                    genre = cleanGenre,
                    language = lang,
                    imdbId = imdbId
                )
            }
        } catch (e: Exception) {
            System.err.println("[TMDB] Find by IMDb ID failed for $imdbId (${e.javaClass.simpleName})")
        }
        return null
    }

    /**
     * Resolves movie title, high-res poster (w780), release year, genres, and original language from TMDB.
     */
    private fun fetchFromTmdbMovie(query: String, targetYear: String?): MovieMetadata? {
        try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val yearParam = if (!targetYear.isNullOrBlank()) "&primary_release_year=$targetYear" else ""
            val jsonText = DesktopTmdbKeyManager.executeTmdbGet(
                "/3/search/movie?query=$encoded$yearParam",
                readTimeoutMs = 6000L
            ) ?: return null
            run {
                val root = JsonParser.parseString(jsonText).asJsonObject
                val results = root.getAsJsonArray("results") ?: return null

                var bestMatch: com.google.gson.JsonObject? = null

                for (i in 0 until results.size()) {
                    val item = results.get(i).asJsonObject
                    val title = item.get("title")?.takeIf { !it.isJsonNull }?.asString 
                        ?: item.get("original_title")?.takeIf { !it.isJsonNull }?.asString 
                        ?: ""
                    val releaseDate = item.get("release_date")?.takeIf { !it.isJsonNull }?.asString ?: ""

                    if (isTitleSimilar(query, title)) {
                        if (!targetYear.isNullOrBlank() && releaseDate.startsWith(targetYear)) {
                            bestMatch = item
                            break
                        }
                        if (bestMatch == null) {
                            bestMatch = item
                        }
                    }
                }

                // Fallback to top result if title is sufficiently similar
                if (bestMatch == null && results.size() > 0) {
                    val first = results.get(0).asJsonObject
                    val firstTitle = first.get("title")?.takeIf { !it.isJsonNull }?.asString ?: ""
                    if (isTitleSimilar(query, firstTitle)) {
                        bestMatch = first
                    }
                }

                if (bestMatch != null) {
                    val officialTitle = bestMatch.get("title")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: query
                    val posterPath = bestMatch.get("poster_path")?.takeIf { !it.isJsonNull }?.asString ?: ""
                    val posterUrl = if (posterPath.isNotBlank()) "$TMDB_IMAGE_BASE$posterPath" else ""
                    val releaseYear = bestMatch.get("release_date")?.takeIf { !it.isJsonNull }?.asString?.take(4) ?: ""
                    val origLang = bestMatch.get("original_language")?.takeIf { !it.isJsonNull }?.asString ?: ""
                    val lang = mapTmdbLanguageCode(origLang)

                    val genreIds = bestMatch.getAsJsonArray("genre_ids")
                    val genresList = mutableListOf<String>()
                    genreIds?.forEach { idElement ->
                        if (!idElement.isJsonNull) {
                            TMDB_GENRE_MAP[idElement.asInt]?.let { genresList.add(it) }
                        }
                    }
                    val cleanGenre = if (genresList.isNotEmpty()) genresList.take(3).joinToString(" • ") else ""

                    return MovieMetadata(
                        officialTitle = officialTitle,
                        posterUrl = posterUrl,
                        releaseYear = releaseYear,
                        genre = cleanGenre,
                        language = lang
                    )
                }
            }
        } catch (e: Exception) {
            System.err.println("[TMDB] Movie lookup failed for $query (${e.javaClass.simpleName})")
        }
        return null
    }

    private fun fetchFromWikipedia(query: String): MovieMetadata? {
        var connection: HttpURLConnection? = null
        try {
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val searchUrl = "https://en.wikipedia.org/w/api.php?action=opensearch&search=$encodedQuery&limit=5&namespace=0&format=json"

            connection = (URI(searchUrl).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("User-Agent", "Clotube-Windows/1.0 (contact@clotube.app)")
            }

            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                val jsonText = connection.inputStream.bufferedReader().use { it.readText() }
                val rootArray = JsonParser.parseString(jsonText).asJsonArray
                if (rootArray.size() >= 2) {
                    val titlesArray = rootArray.get(1).asJsonArray
                    var matchedArticle: String? = null

                    for (i in 0 until titlesArray.size()) {
                        val candidate = titlesArray.get(i).asString
                        val cleanCandidate = candidate.replace(Regex("(?i)\\s*\\((film|bengali film|hindi film|movie|\\d{4} film)\\)"), "").trim()
                        if (isTitleSimilar(query, cleanCandidate)) {
                            matchedArticle = candidate
                            break
                        }
                    }

                    if (matchedArticle != null) {
                        connection.disconnect()

                        val summaryUrl = "https://en.wikipedia.org/api/rest_v1/page/summary/" + URLEncoder.encode(matchedArticle, "UTF-8")
                        connection = (URI(summaryUrl).toURL().openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 5000
                            readTimeout = 5000
                            setRequestProperty("User-Agent", "Clotube-Windows/1.0 (contact@clotube.app)")
                        }

                        if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                            val summaryText = connection.inputStream.bufferedReader().use { it.readText() }
                            val summaryJson = JsonParser.parseString(summaryText).asJsonObject

                            val displayTitle = summaryJson.get("title")?.asString
                                ?.replace(Regex("(?i)\\s*\\((film|bengali film|hindi film|movie|\\d{4} film)\\)"), "")
                                ?.trim() ?: query

                            val thumbObj = summaryJson.getAsJsonObject("thumbnail")
                            val origObj = summaryJson.getAsJsonObject("originalimage")
                            val posterUrl = origObj?.get("source")?.asString ?: thumbObj?.get("source")?.asString ?: ""

                            val extract = summaryJson.get("extract")?.asString ?: ""
                            val description = summaryJson.get("description")?.asString ?: ""
                            val fullText = "$description $extract"

                            val yearPattern = Pattern.compile("\\b(19\\d{2}|20\\d{2})\\b").matcher(extract)
                            val releaseYear = if (yearPattern.find()) yearPattern.group(1) else ""

                            val parsedGenre = extractGenresFromText(fullText)

                            val parsedLanguage = detectLanguageFromWikiText(fullText) ?: "Unknown"

                            return MovieMetadata(
                                officialTitle = displayTitle,
                                posterUrl = posterUrl,
                                releaseYear = releaseYear,
                                genre = parsedGenre,
                                language = parsedLanguage
                            )
                        }
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            connection?.disconnect()
        }
        return null
    }

    private fun fetchFromItunes(query: String, targetYear: String?): MovieMetadata? {
        var connection: HttpURLConnection? = null
        try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val endpoint = "https://itunes.apple.com/search?term=$encoded&entity=movie&limit=8"
            connection = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("User-Agent", "Clotube-Windows/1.0")
            }

            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                val jsonText = connection.inputStream.bufferedReader().use { it.readText() }
                val root = JsonParser.parseString(jsonText).asJsonObject
                val results = root.getAsJsonArray("results") ?: return null

                var bestMatch: com.google.gson.JsonObject? = null

                for (i in 0 until results.size()) {
                    val item = results.get(i).asJsonObject
                    val title = item.get("trackName")?.asString ?: ""
                    val releaseDate = item.get("releaseDate")?.asString ?: ""

                    if (isTitleSimilar(query, title)) {
                        if (!targetYear.isNullOrBlank() && releaseDate.startsWith(targetYear)) {
                            bestMatch = item
                            break
                        }
                        if (bestMatch == null) {
                            bestMatch = item
                        }
                    }
                }

                if (bestMatch != null) {
                    val officialTitle = bestMatch.get("trackName")?.asString?.trim() ?: query
                    val rawThumb = bestMatch.get("artworkUrl100")?.asString ?: ""
                    val highResPoster = rawThumb.replace("100x100bb.jpg", "600x600bb.jpg")
                    val rawGenre = bestMatch.get("primaryGenreName")?.asString ?: ""
                    val cleanGenre = rawGenre.replace("&", "•").replace("/", "•").trim()
                    val year = bestMatch.get("releaseDate")?.asString?.take(4) ?: ""

                    return MovieMetadata(
                        officialTitle = officialTitle,
                        posterUrl = highResPoster,
                        releaseYear = year,
                        genre = cleanGenre
                    )
                }
            }
        } catch (_: Exception) {
        } finally {
            connection?.disconnect()
        }
        return null
    }

    fun extractMovieQueryAndYear(raw: String): Pair<String, String?> {
        var text = raw.trim()
        text = text.replace(Regex("(?i)\\.(mkv|mp4|avi|mov|wmv|flv|webm|m4v|ts|m2ts)$"), "")
        text = text.replace(Regex("(?i)@[\\w._-]+"), " ")
        text = text.replace(Regex("(?i)\\b(https?://)?(www\\.)?[a-z0-9_-]+\\.(org|com|net|in|top|xyz|me|io|co|info|biz|club|site|online|tv|ru|cc|to|shop|buzz)\\b"), " ")
        text = normalizeIndicDigits(text)
        text = text.replace(Regex("[\\[\\](){}_+~\\-–—|]"), " ")
        text = text.replace(Regex("(?<=\\D)\\.|\\.(?=\\D)"), " ")
        text = text.replace(Regex("\\s+"), " ").trim()

        // Strip leading release group / uploader tags (e.g. "Cebray", "CBR", "YTS", etc.)
        val leadingTagRegex = Regex(
            "(?i)^\\s*(cebray\\w*|cbr\\w*|1337x\\w*|mlsbd\\w*|hub4u\\w*|filmy\\w*|fbm\\w*|wmr\\w*|vegamovies\\w*|hdhub4u\\w*|" +
            "bolly\\w*|katmovie\\w*|skymovies\\w*|cinevood\\w*|9xmovies\\w*|worldfree4u\\w*|" +
            "mkvcinemas\\w*|uindex\\w*|yts\\w*|yify\\w*|rarbg\\w*|psa\\w*|pahe\\w*|galaxytv\\w*|" +
            "galaxyrg\\w*|tgx\\w*|qxr\\w*|1[-_]?world\\w*|levelbook\\w*|t[-_]?series\\w*|" +
            "shop|all|new|the\\s+complete|full\\s+movie|movie|film|cinema|hd|hq|exclusive)\\b[\\s:-]*"
        )
        while (true) {
            val m = leadingTagRegex.find(text)
            if (m != null && m.range.first == 0) {
                text = text.substring(m.range.last + 1).trim()
            } else {
                break
            }
        }

        var year: String? = null
        val yearRegex = Regex("(?<!kalki\\s)\\b(19\\d{2}|20[0-2]\\d)\\b", RegexOption.IGNORE_CASE)
        val yearMatch = yearRegex.find(text)

        val cutoffPattern = Regex(
            "(?i)\\b(" +
            "cebray\\w*|cbr\\w*|" +
            "2160p|1080p|1080i|720p|480p|360p|4k|uhd|fhd|hdtv|hdr\\d*|dovi|dv|" +
            "bluray|blu-ray|brrip|bdrip|dvdrip|dvd|hdrip|web[-_]?dl|web[-_]?rip|webri|web|" +
            "imax|remux|untouched|proper|repack|extended|unrated|" +
            "x264|x265|h\\.?264|h\\.?265|hevc|avc|10bit|8bit|" +
            "aac\\d*|ddp?\\d*|dd\\d*|ac3|eac3|dts[-_]?hd|dts|truehd|atmos|mp3|flac|opus|" +
            "dual[-_\\s]*audio|multi[-_\\s]*audio|hindi[-_\\s]*dubbed|eng[-_\\s]*subbed|dubbed|esubs?|msubs?|subbed|subs?|" +
            "1337x\\w*|mlsbd\\w*|hub4u\\w*|filmy\\w*|fbm\\w*|wmr\\w*|vegamovies\\w*|hdhub4u\\w*|" +
            "bolly\\w*|katmovie\\w*|skymovies\\w*|cinevood\\w*|9xmovies\\w*|worldfree4u\\w*|" +
            "mkvcinemas\\w*|uindex\\w*|yts\\w*|yify\\w*|rarbg\\w*|psa\\w*|pahe\\w*|galaxytv\\w*|" +
            "galaxyrg\\w*|tgx\\w*|qxr\\w*|1[-_]?world\\w*|levelbook\\w*|t[-_]?series\\w*|" +
            "amzn|amazon|netflix|nf|hulu|dsnp|atvp|apple[-_]?tv|zee5|hotstar|hoichoi|chorki|addatimes|klikk|svf|" +
            "hq\\s*s\\s*print|camrip|telesync|predvd|upmix|s0\\d|e0\\d|season\\s*\\d|episode\\s*\\d" +
            ")\\b"
        )

        var cutoffIndex = -1
        if (yearMatch != null) {
            year = yearMatch.groupValues[1]
            cutoffIndex = yearMatch.range.first
        }

        val tagMatch = cutoffPattern.find(text)
        if (tagMatch != null) {
            if (cutoffIndex == -1 || tagMatch.range.first < cutoffIndex) {
                cutoffIndex = tagMatch.range.first
            }
        }

        var cleanTitle = if (cutoffIndex > 0) {
            text.substring(0, cutoffIndex)
        } else {
            text
        }

        val latinOnly = cleanTitle.replace(Regex("[^a-zA-Z0-9\\s-]"), " ").replace(Regex("\\s+"), " ").trim()
        if (latinOnly.length >= 3) {
            cleanTitle = latinOnly
        }

        cleanTitle = cleanTitle.replace(Regex("(?i)^\\s*(cebray|cbr|shop|all|new|the\\s+complete|full\\s+movie|movie|film|cinema|hd|hq|exclusive)\\s+"), " ")
        cleanTitle = cleanTitle.replace(Regex("(?i)\\s+(bollywood\\s+movie|full\\s+movie|movie|film|cinema|exclusive|latest|trailer|teaser|bengali|hindi|english)\\s*$"), " ")
        cleanTitle = cleanTitle.replace(Regex("(^\\s*[-–—:]+\\s*|\\s*[-–—:]+\\s*$)"), " ")
        cleanTitle = cleanTitle.replace(Regex("\\s+"), " ").trim()

        return Pair(toTitleCase(cleanTitle), year)
    }

    fun cleanTitleQuick(raw: String): String {
        return extractMovieQueryAndYear(raw).first
    }

    private fun generateCandidateQueries(query: String): List<String> {
        val candidates = mutableListOf<String>()
        candidates.add(query)

        val words = query.split(" ").filter { it.isNotBlank() }
        if (words.size > 1) {
            val leadingIgnored = setOf("cebray", "cbr", "shop", "all", "new", "top", "hd", "the", "a")
            if (words.first().lowercase() in leadingIgnored) {
                candidates.add(words.drop(1).joinToString(" "))
            }
            if (words.size >= 3) {
                candidates.add(words.take(words.size - 1).joinToString(" "))
            }
        }
        return candidates.distinct()
    }

    private fun normalizeIndicDigits(input: String): String {
        val bengaliDigits = "০১২৩৪৫৬৭৮৯"
        val devanagariDigits = "०१२३४५६७८९"
        val sb = StringBuilder()
        for (ch in input) {
            val bIdx = bengaliDigits.indexOf(ch)
            val dIdx = devanagariDigits.indexOf(ch)
            when {
                bIdx != -1 -> sb.append(bIdx)
                dIdx != -1 -> sb.append(dIdx)
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun isTitleSimilar(query: String, candidate: String): Boolean {
        val stopWords = setOf("the", "a", "an", "of", "and", "in", "on", "at", "to", "for", "with", "by", "film", "movie", "part")
        val qTokens = query.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() && it !in stopWords }
        val cTokens = candidate.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() && it !in stopWords }

        if (qTokens.isEmpty() || cTokens.isEmpty()) return false

        var matches = 0
        for (q in qTokens) {
            if (cTokens.any { c -> c == q || (c.length > 3 && q.length > 3 && (c.contains(q) || q.contains(c))) }) {
                matches++
            }
        }
        return (matches.toDouble() / qTokens.size.toDouble()) >= 0.35
    }

    fun isTitleDirty(title: String?): Boolean {
        if (title.isNullOrBlank()) return false
        val lower = title.lowercase()
        val dirtyMarkers = listOf(
            "cebray", "cbr", "1080p", "720p", "2160p", "480p", "bluray", "imax", "10bit", "8bit",
            "x265", "x264", "hevc", "web-dl", "webrip", "webri", "amzn", "aac",
            "1-world", "galaxyrg", "1400mb", "hindi", "bengali", "bollywood",
            "yts", "yify", "rarbg", "hub4u", "mlsbd", "1337x", "fbm", "wmr",
            "s01", "e01", "upmix", "print"
        )
        return dirtyMarkers.any { lower.contains(it) } || lower.contains("@")
    }

    fun detectMovieLanguage(item: DesktopMediaItem?): String {
        if (item == null) return "English"
        val lang = item.language ?: ""
        if (lang.isNotBlank() && lang in listOf("Hindi", "Bengali", "English")) {
            return lang
        }
        return deduceLanguageFromTitle(item.title ?: "")
    }

    fun detectLanguageFromWikiText(text: String): String? {
        val lower = text.lowercase()
        return when {
            Regex("(?i)\\b(bengali-language|bengali film|bengali cinema)\\b").containsMatchIn(lower) -> "Bengali"
            Regex("(?i)\\b(hindi-language|hindi film|hindi cinema|bollywood)\\b").containsMatchIn(lower) -> "Hindi"
            Regex("(?i)\\b(tamil-language|tamil film|tamil cinema|kollywood)\\b").containsMatchIn(lower) -> "Tamil"
            Regex("(?i)\\b(telugu-language|telugu film|telugu cinema|tollywood)\\b").containsMatchIn(lower) -> "Telugu"
            Regex("(?i)\\b(malayalam-language|malayalam film|malayalam cinema|mollywood)\\b").containsMatchIn(lower) -> "Malayalam"
            Regex("(?i)\\b(kannada-language|kannada film|sandalwood)\\b").containsMatchIn(lower) -> "Kannada"
            Regex("(?i)\\b(marathi-language|marathi film)\\b").containsMatchIn(lower) -> "Marathi"
            Regex("(?i)\\b(english-language|american film|british film|hollywood|canadian film|australian film)\\b").containsMatchIn(lower) -> "English"
            else -> null
        }
    }

    fun deduceLanguageFromTitle(title: String?): String {
        if (title.isNullOrBlank()) return "English"
        val lower = title.lowercase().trim()

        if (Regex("[\\u0980-\\u09FF]").containsMatchIn(title)) return "Bengali"
        if (Regex("[\\u0900-\\u097F]").containsMatchIn(title)) return "Hindi"

        val bengaliTitles = setOf(
            "dwitiyo purush", "alinagarer golokdhadha", "asche abar shabor", "atthoi",
            "murder by the sea", "eagoler chokh", "killbill society", "sonar kella",
            "shri swapankumarer badami hydrarer kobor", "bhooter bhabishyat", "chander pahar",
            "baishe srabon", "dawshom awbotaar", "tekka", "kishmish", "ballabhpurer roopkotha"
        )
        if (bengaliTitles.contains(lower)) return "Bengali"

        val hindiTitles = setOf(
            "12th fail", "sanju", "special 26", "phantom", "agent vinod", "atrangi re",
            "dunki", "half girlfriend", "kalki 2898 ad", "rustom", "bade miyan chote miyan",
            "bhagwat chapter one raakshas", "bhool chuk maaf", "madras cafe", "dhurandhar",
            "dhamaal", "dhamaal 4", "total dhamaal", "double dhamaal", "ikka", "raees",
            "stree", "stree 2", "pushpa", "pushpa 2", "animal", "jawan", "pathaan",
            "war", "war 2", "kabir singh", "uri", "article 15", "andhadhun", "badhaai ho",
            "chhichhore", "kesari", "brahmastra", "rocky aur rani", "jogi", "heropanti",
            "baaghi", "baaghi 2", "baaghi 3", "tiger zinda hai", "sultan", "dangal",
            "pk", "3 idiots", "dil dhadakne do", "dilwale", "kapoor and sons",
            "shershaah", "bhuj", "bell bottom", "sooryavanshi", "simba", "simmba"
        )
        if (hindiTitles.contains(lower)) return "Hindi"

        val englishTitles = setOf(
            "dune", "dune: part one", "dune part one", "dune: part two", "dune part two",
            "top gun maverick", "top gun: maverick", "crime 101", "batman begins",
            "the vast of night", "the endless", "jack reacher", "glass onion",
            "6 underground", "deadpool and wolverine", "deadpool & wolverine",
            "now you see me", "oppenheimer", "inception", "mission impossible",
            "mission: impossible"
        )
        if (englishTitles.contains(lower)) return "English"

        return "English"
    }

    fun extractGenresFromText(text: String): String {
        if (text.isBlank()) return ""
        val lead = text.take(380).lowercase()

        val matched = LinkedHashSet<String>()
        if (lead.contains("biographical") || lead.contains("biopic") || lead.contains("biography")) matched.add("Biography")
        if (lead.contains("heist") || lead.contains("gangster") || lead.contains("neo-noir") || lead.contains("crime")) matched.add("Crime")
        if (lead.contains("mystery") || lead.contains("detective") || lead.contains("whodunit")) matched.add("Mystery")
        if (lead.contains("psychological") || lead.contains("suspense") || lead.contains("thriller")) matched.add("Thriller")
        if (lead.contains("sci-fi") || lead.contains("science fiction")) matched.add("Sci-Fi")
        if (lead.contains("horror") || lead.contains("slasher")) matched.add("Horror")
        if (lead.contains("fantasy") || lead.contains("mytholog")) matched.add("Fantasy")
        if (lead.contains("comedy") || lead.contains("satir")) matched.add("Comedy")
        if (lead.contains("romantic") || lead.contains("romance")) matched.add("Romance")
        if (lead.contains("action") || lead.contains("martial arts") || lead.contains("superhero") || lead.contains("spy")) matched.add("Action")
        if (lead.contains("adventure") || lead.contains("survival")) matched.add("Adventure")
        if (lead.contains("historical") || lead.contains("period") || lead.contains("war")) matched.add("History")
        if (lead.contains("drama")) matched.add("Drama")

        return if (matched.isNotEmpty()) matched.take(3).joinToString(" • ") else ""
    }

    private fun cleanHtml(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace(Regex("<[^>]*>"), "")
            .replace("&amp;", "&")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&apos;", "'")
            .replace("&#x2F;", "/")
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .trim()
    }

    private fun cleanSeriesQuery(rawTitle: String): String {
        var text = rawTitle.substringBeforeLast('.')
        val noiseTags = listOf(
            "(?i)\\b(2160p|1080p|720p|480p|4K|UHD|FHD|WEB-?DL|WEBRip|BluRay|BRRip|HDR|DV|IMAX)\\b",
            "(?i)\\b(x264|x265|HEVC|AVC|10bit|8bit|AAC|AC3|EAC3|DDP?5\\.1|Atmos|DTS)\\b",
            "(?i)\\b(Hindi|English|Tamil|Telugu|Dual\\s*Audio|Multi\\s*Audio|ESubs?|Sub|Dubbed)\\b",
            "(?i)\\b(MoviesMod|MoviesVerse|VegaMovies|Pahe|YTS|YIFY|PSA|GalaxyTV|KatmovieHD|MkvCinemas)\\b",
            "(?i)\\b(s\\d+|season\\s*\\d+|complete)\\b.*",
            "(?i)\\[[^\\]]*\\]", "(?i)\\([^\\)]*\\)"
        )
        for (tag in noiseTags) {
            text = text.replace(Regex(tag), "")
        }
        return text.replace('.', ' ').replace('_', ' ').replace('-', ' ').replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Resolves TV Series metadata using TVMaze search with smart disambiguation.
     * Prevents picking old miniseries (e.g. 1990 BBC House of Cards) when the user has modern series (2013 Netflix).
     */
    suspend fun resolveSeries(rawTitle: String, episodeCountHint: Int = 0): SeriesOnlineMeta = withContext(Dispatchers.IO) {
        val cleanQuery = cleanSeriesQuery(rawTitle)
        if (cleanQuery.isBlank()) return@withContext fallbackSeries(rawTitle)

        seriesCache[cleanQuery.lowercase()]?.let { return@withContext it }

        var conn: HttpURLConnection? = null
        try {
            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            val endpoint = "https://api.tvmaze.com/search/shows?q=$encoded"
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "Clotube-Windows/1.0")
            }

            if (conn.responseCode in 200..299) {
                val json = conn.inputStream.bufferedReader().use { it.readText() }
                val rootArray = JsonParser.parseString(json).asJsonArray

                if (rootArray.size() > 0) {
                    var bestShowObj: JsonObject? = null
                    var highestScore = -1000.0

                    for (elem in rootArray) {
                        val item = elem.asJsonObject
                        val show = item.getAsJsonObject("show") ?: continue
                        val showName = show.get("name")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        val weight = show.get("weight")?.takeIf { !it.isJsonNull }?.asDouble ?: 0.0
                        val premiered = show.get("premiered")?.takeIf { !it.isJsonNull }?.asString ?: ""

                        var score = weight

                        // Exact title match bonus
                        if (showName.equals(cleanQuery, ignoreCase = true)) {
                            score += 50.0
                        }

                        // Check year hint if folder has year (e.g. "House of Cards 2013")
                        val yearMatcher = Pattern.compile("\\b(19\\d\\d|20\\d\\d)\\b").matcher(rawTitle)
                        if (yearMatcher.find()) {
                            val year = yearMatcher.group()
                            if (premiered.startsWith(year)) {
                                score += 100.0
                            }
                        }

                        // Disambiguation for episode count hint:
                        // If episodeCountHint > 4 and show premiered in the 1990s without explicit year hint in title,
                        // penalize older miniseries in favor of modern long-running shows
                        if (episodeCountHint > 4) {
                            if (premiered.startsWith("19") && !rawTitle.contains("19")) {
                                score -= 40.0
                            }
                            val webChannel = show.get("webChannel")?.takeIf { !it.isJsonNull }
                            if (webChannel != null) {
                                score += 20.0
                            }
                        }

                        if (score > highestScore) {
                            highestScore = score
                            bestShowObj = show
                        }
                    }

                    val chosenShow = bestShowObj ?: rootArray[0].asJsonObject.getAsJsonObject("show")
                    if (chosenShow != null) {
                        val id = chosenShow.get("id")?.takeIf { !it.isJsonNull }?.asLong ?: -1L
                        val title = chosenShow.get("name")?.takeIf { !it.isJsonNull }?.asString ?: cleanQuery
                        val genresArr = chosenShow.getAsJsonArray("genres")
                        val genres = if (genresArr != null && genresArr.size() > 0) {
                            genresArr.joinToString(" • ") { it.asString }
                        } else "Drama • Thriller"

                        val imageElement = chosenShow.get("image")
                        val imageObj = if (imageElement != null && !imageElement.isJsonNull && imageElement.isJsonObject) {
                            imageElement.asJsonObject
                        } else null
                        var poster = imageObj?.get("original")?.takeIf { !it.isJsonNull }?.asString 
                            ?: imageObj?.get("medium")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        if (poster.startsWith("http://")) {
                            poster = poster.replace("http://", "https://")
                        }
                        val premiered = chosenShow.get("premiered")?.takeIf { !it.isJsonNull }?.asString?.take(4) ?: "2024"

                        // Fallback to IMDb or Wikipedia if TVMaze has no poster image
                        if (poster.isBlank()) {
                            val yearHint = premiered.takeIf { it.isNotBlank() && it != "2024" }
                            val imdb = fetchFromImdb(title, yearHint) ?: fetchFromImdb(cleanQuery, null)
                            if (imdb != null && imdb.posterUrl.isNotBlank()) {
                                poster = imdb.posterUrl
                            } else {
                                val wiki = fetchFromWikipedia("$title (TV series)")
                                    ?: fetchFromWikipedia(title)
                                    ?: fetchFromWikipedia(cleanQuery)
                                if (wiki != null && wiki.posterUrl.isNotBlank()) {
                                    poster = wiki.posterUrl
                                }
                            }
                        }

                        val summaryRaw = chosenShow.get("summary")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        val synopsis = cleanHtml(summaryRaw)

                        val meta = SeriesOnlineMeta(
                            officialTitle = title,
                            tvMazeId = id,
                            posterUrl = poster,
                            backdropUrl = poster,
                            releaseYear = premiered,
                            genres = genres,
                            synopsis = synopsis
                        )
                        seriesCache[cleanQuery.lowercase()] = meta
                        seriesResolvedAtMs[cleanQuery.lowercase()] = System.currentTimeMillis()
                        persistOnlineMetadataCacheAsync()
                        return@withContext meta
                    }
                }
            }
        } catch (e: Exception) {
            System.err.println("[DesktopOnlineMetadataResolver] Failed to resolve series for $rawTitle: ${e.message}")
        } finally {
            conn?.disconnect()
        }

        val fallback = fallbackSeries(cleanQuery)
        val resolvedFallback = if (fallback.posterUrl.isBlank()) {
            val imdb = fetchFromImdb(cleanQuery, null)
            if (imdb != null && imdb.posterUrl.isNotBlank()) {
                fallback.copy(
                    posterUrl = imdb.posterUrl,
                    backdropUrl = imdb.posterUrl,
                    officialTitle = imdb.officialTitle.ifBlank { fallback.officialTitle }
                )
            } else {
                val wiki = fetchFromWikipedia("$cleanQuery (TV series)")
                    ?: fetchFromWikipedia(cleanQuery)
                if (wiki != null && wiki.posterUrl.isNotBlank()) {
                    fallback.copy(
                        posterUrl = wiki.posterUrl,
                        backdropUrl = wiki.posterUrl,
                        officialTitle = wiki.officialTitle.ifBlank { fallback.officialTitle }
                    )
                } else {
                    fallback
                }
            }
        } else {
            fallback
        }
        val seriesKey = cleanQuery.lowercase()
        seriesCache[seriesKey] = resolvedFallback
        if (resolvedFallback.tvMazeId > 0L || resolvedFallback.posterUrl.isNotBlank()) {
            seriesResolvedAtMs[seriesKey] = System.currentTimeMillis()
            persistOnlineMetadataCacheAsync()
        }
        resolvedFallback
    }

    suspend fun resolveSeries(rawTitle: String): SeriesOnlineMeta = resolveSeries(rawTitle, 0)

    /**
     * Downloads the entire episode guide for a series in a single network request.
     */
    suspend fun fetchShowEpisodesBulk(tvMazeShowId: Long): Map<Pair<Int, Int>, EpisodeOnlineMeta> = withContext(Dispatchers.IO) {
        if (tvMazeShowId <= 0L) return@withContext emptyMap()
        showEpisodesCache[tvMazeShowId]?.let { return@withContext it }

        val map = mutableMapOf<Pair<Int, Int>, EpisodeOnlineMeta>()
        var conn: HttpURLConnection? = null
        try {
            val endpoint = "https://api.tvmaze.com/shows/$tvMazeShowId/episodes?specials=1"
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("User-Agent", "Clotube-Windows/1.0")
            }

            if (conn.responseCode in 200..299) {
                val json = conn.inputStream.bufferedReader().use { it.readText() }
                val array = JsonParser.parseString(json).asJsonArray

                for (elem in array) {
                    val epObj = elem.asJsonObject
                    val season = epObj.get("season")?.takeIf { !it.isJsonNull }?.asInt ?: 1
                    val number = epObj.get("number")?.takeIf { !it.isJsonNull }?.asInt ?: 1
                    val epName = epObj.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: "Episode $number"
                    val runtime = epObj.get("runtime")?.takeIf { !it.isJsonNull }?.asLong ?: 45L
                    
                    // Safe JsonNull guard: prevents ClassCastException when TVMaze has no episode still
                    val imageElement = epObj.get("image")
                    val imageObj = if (imageElement != null && !imageElement.isJsonNull && imageElement.isJsonObject) {
                        imageElement.asJsonObject
                    } else {
                        null
                    }
                    var thumb = imageObj?.get("original")?.takeIf { !it.isJsonNull }?.asString 
                        ?: imageObj?.get("medium")?.takeIf { !it.isJsonNull }?.asString 
                        ?: ""
                    
                    // Upgrade HTTP to HTTPS for secure CDN retrieval
                    if (thumb.startsWith("http://")) {
                        thumb = thumb.replace("http://", "https://")
                    }

                    val summaryRaw = epObj.get("summary")?.takeIf { !it.isJsonNull }?.asString ?: ""
                    val synopsis = cleanHtml(summaryRaw)

                    if (season > 0 && number > 0 && epName.isNotBlank()) {
                        map[Pair(season, number)] = EpisodeOnlineMeta(
                            officialTitle = epName,
                            thumbnailUrl = thumb,
                            durationMinutes = runtime,
                            synopsis = synopsis,
                            seasonNumber = season,
                            episodeNumber = number
                        )
                    }
                }
                println("[DesktopOnlineMetadataResolver] Bulk-indexed ${map.size} official episodes from TVMaze (Show ID: $tvMazeShowId).")
            }
        } catch (e: Exception) {
            System.err.println("[DesktopOnlineMetadataResolver] Failed bulk episode fetch for show $tvMazeShowId: ${e.message}")
        } finally {
            conn?.disconnect()
        }

        showEpisodesCache[tvMazeShowId] = map
        map
    }

    suspend fun fetchAllEpisodesForShow(tvMazeShowId: Long): Map<Pair<Int, Int>, EpisodeOnlineMeta> =
        fetchShowEpisodesBulk(tvMazeShowId)

    /**
     * Aggressively scrubs torrent/scene tags from raw filenames so ugly tags NEVER appear on screen.
     */
    fun cleanEpisodeFallbackTitle(rawFileName: String, episodeNumber: Int, seriesTitle: String): String {
        var text = rawFileName.substringBeforeLast('.')

        val garbagePatterns = listOf(
            "(?i)\\b(2160p|1080p|720p|480p|4K|UHD|FHD|WEB-?DL|WEBRip|BluRay|BRRip|HDR|DV|IMAX)\\b",
            "(?i)\\b(x264|x265|HEVC|AVC|10bit|8bit|AAC|AC3|EAC3|DDP?5\\.1|Atmos|DTS)\\b",
            "(?i)\\b(Hindi|English|Tamil|Telugu|Dual\\s*Audio|Multi\\s*Audio|ESubs?|Sub|Dubbed)\\b",
            "(?i)\\b(MoviesMod|MoviesVerse|VegaMovies|Pahe|YTS|YIFY|PSA|GalaxyTV|KatmovieHD|MkvCinemas)\\b",
            "(?i)\\[[^\\]]*\\]", "(?i)\\([^\\)]*\\)",
            "(?i)\\bS\\d{1,2}\\s*E\\d{1,3}\\b", "(?i)\\b\\d{1,2}x\\d{1,3}\\b", "(?i)\\bEpisode\\s*\\d+\\b", "(?i)\\bEp\\s*\\d+\\b"
        )

        for (pattern in garbagePatterns) {
            text = text.replace(Regex(pattern), "")
        }

        // Remove the series title if repeated in filename
        if (seriesTitle.isNotBlank()) {
            text = text.replace(Regex("(?i)" + Pattern.quote(seriesTitle)), "")
        }

        text = text.replace('.', ' ')
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()

        // If nothing clean is left, return "Episode X"
        return if (text.isBlank() || text.length <= 1) {
            "Episode $episodeNumber"
        } else {
            text
        }
    }

    /**
     * Resolves authentic episode title, duration, synopsis, and poster artwork from TVMaze.
     */
    suspend fun resolveEpisode(
        seriesTitle: String,
        seasonNumber: Int,
        episodeNumber: Int,
        rawFileName: String,
        forceRefresh: Boolean = false
    ): EpisodeMetadata = resolveEpisode(
        seriesName = seriesTitle,
        tvMazeSeriesId = -1L,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        rawFileName = rawFileName,
        forceRefresh = forceRefresh
    )

    suspend fun resolveEpisode(
        seriesName: String = "",
        tvMazeSeriesId: Long = -1L,
        seasonNumber: Int,
        episodeNumber: Int,
        rawFileName: String,
        seriesTitle: String = seriesName,
        tvMazeId: Long = tvMazeSeriesId,
        forceRefresh: Boolean = false
    ): EpisodeMetadata = withContext(Dispatchers.IO) {
        val effectiveTitle = seriesName.ifBlank { seriesTitle }
        val effectiveShowId = if (tvMazeSeriesId > 0L) tvMazeSeriesId else if (tvMazeId > 0L) tvMazeId else resolveSeries(effectiveTitle).tvMazeId
        val cacheKey = "$effectiveShowId:S${seasonNumber}E${episodeNumber}"
        if (!forceRefresh) {
            episodeCache[cacheKey]?.let { return@withContext it }
        }

        var tvMazeMeta: EpisodeMetadata? = null

        if (effectiveShowId > 0L) {
            var episodesMap = showEpisodesCache[effectiveShowId]
            if (episodesMap == null || (forceRefresh && episodesMap.isEmpty())) {
                episodesMap = fetchAllEpisodesForShow(effectiveShowId)
                if (episodesMap.isNotEmpty() || !forceRefresh) {
                    showEpisodesCache[effectiveShowId] = episodesMap
                }
            }
            tvMazeMeta = episodesMap[Pair(seasonNumber, episodeNumber)]

            // If bulk map didn't have it, try single episode by number
            if (tvMazeMeta == null) {
                var conn: HttpURLConnection? = null
                try {
                    val endpoint = "https://api.tvmaze.com/shows/$effectiveShowId/episodebynumber?season=$seasonNumber&number=$episodeNumber"
                    conn = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 5000
                        setRequestProperty("User-Agent", "Clotube-Desktop/1.0")
                    }
                    if (conn.responseCode in 200..299) {
                        val json = conn.inputStream.bufferedReader().use { it.readText() }
                        val root = JsonParser.parseString(json).asJsonObject

                        val epName = root.get("name")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        val runtime = root.get("runtime")?.takeIf { !it.isJsonNull }?.asLong ?: 45L
                        val rawSummary = root.get("summary")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        val synopsis = cleanHtml(rawSummary)

                        val imageElement = root.get("image")
                        val imageObj = if (imageElement != null && !imageElement.isJsonNull && imageElement.isJsonObject) {
                            imageElement.asJsonObject
                        } else null
                        var thumbUrl = imageObj?.get("original")?.takeIf { !it.isJsonNull }?.asString
                            ?: imageObj?.get("medium")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        if (thumbUrl.startsWith("http://")) {
                            thumbUrl = thumbUrl.replace("http://", "https://")
                        }

                        if (epName.isNotBlank() || thumbUrl.isNotBlank()) {
                            tvMazeMeta = EpisodeMetadata(
                                officialTitle = epName.ifBlank { cleanEpisodeTitleFromFileName(rawFileName, seasonNumber, episodeNumber) },
                                durationMinutes = runtime,
                                synopsis = synopsis,
                                thumbnailUrl = thumbUrl,
                                seasonNumber = seasonNumber,
                                episodeNumber = episodeNumber
                            )
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    conn?.disconnect()
                }
            }
        }

        // Check if TVMaze already provided a valid, non-blank thumbnail still
        if (tvMazeMeta != null && tvMazeMeta.thumbnailUrl.isNotBlank()) {
            episodeCache[cacheKey] = tvMazeMeta
            return@withContext tvMazeMeta
        }

        // ====================================================================
        // SECONDARY FALLBACK: Resolve Episode Still from TMDB
        // ====================================================================
        val tmdbStill = fetchTmdbEpisodeStill(effectiveTitle, seasonNumber, episodeNumber, forceRefresh = forceRefresh)
        if (tmdbStill.isNotBlank()) {
            val resolved = (tvMazeMeta ?: EpisodeMetadata(
                officialTitle = cleanEpisodeTitleFromFileName(rawFileName, seasonNumber, episodeNumber),
                thumbnailUrl = tmdbStill,
                durationMinutes = 0L,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber
            )).copy(thumbnailUrl = tmdbStill)
            episodeCache[cacheKey] = resolved
            return@withContext resolved
        }

        // Return TVMaze metadata (or filename fallback) if TMDB also has no still
        val fallbackTitle = cleanEpisodeTitleFromFileName(rawFileName, seasonNumber, episodeNumber)
        val finalMeta = tvMazeMeta ?: EpisodeMetadata(
            officialTitle = fallbackTitle,
            thumbnailUrl = "",
            durationMinutes = 0L,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber
        )
        episodeCache[cacheKey] = finalMeta
        finalMeta
    }

    /**
     * Resolves an episode still from TMDB, caching show IDs and entire seasons in memory.
     */
    fun fetchTmdbEpisodeStill(
        seriesName: String,
        seasonNumber: Int,
        episodeNumber: Int,
        forceRefresh: Boolean = false
    ): String {
        try {
            val cleanTitle = cleanSeriesTitle(seriesName)
            val showId = if (forceRefresh && (tmdbShowIdCache[cleanTitle.lowercase()] ?: 0L) <= 0L) {
                fetchTmdbShowId(cleanTitle).also { fetched ->
                    if (fetched > 0L) {
                        tmdbShowIdCache[cleanTitle.lowercase()] = fetched
                        persistTmdbCacheAsync()
                    }
                }
            } else {
                tmdbShowIdCache.computeIfAbsent(cleanTitle.lowercase()) {
                    val fetched = fetchTmdbShowId(cleanTitle)
                    if (fetched > 0L) persistTmdbCacheAsync()
                    fetched
                }
            }
            if (showId <= 0L) return ""

            val seasonKey = Pair(showId, seasonNumber)
            val seasonStills = if (forceRefresh && tmdbSeasonStillsCache[seasonKey].isNullOrEmpty()) {
                fetchTmdbSeasonStills(showId, seasonNumber).also { fetched ->
                    if (fetched.isNotEmpty()) {
                        tmdbSeasonStillsCache[seasonKey] = fetched
                        persistTmdbCacheAsync()
                    }
                }
            } else {
                tmdbSeasonStillsCache.computeIfAbsent(seasonKey) {
                    val fetched = fetchTmdbSeasonStills(showId, seasonNumber)
                    if (fetched.isNotEmpty()) persistTmdbCacheAsync()
                    fetched
                }
            }

            return seasonStills[episodeNumber] ?: ""
        } catch (e: Exception) {
            return ""
        }
    }

    /**
     * Finds the TMDB Show ID via /search/tv.
     */
    fun fetchTmdbShowId(seriesTitle: String): Long {
        try {
            val encoded = URLEncoder.encode(seriesTitle, "UTF-8")
            val jsonText = DesktopTmdbKeyManager.executeTmdbGet(
                "/3/search/tv?query=$encoded",
                readTimeoutMs = 5000L
            ) ?: return -1L
            val root = JsonParser.parseString(jsonText).asJsonObject
            val results = root.getAsJsonArray("results")
            if (results != null && results.size() > 0) {
                for (i in 0 until results.size()) {
                    val item = results.get(i).asJsonObject
                    val name = item.get("name")?.asString ?: ""
                    if (isTitleSimilar(seriesTitle, name)) {
                        return item.get("id")?.asLong ?: -1L
                    }
                }
                return results.get(0).asJsonObject.get("id")?.asLong ?: -1L
            }
        } catch (_: Exception) {
        }
        return -1L
    }

    /**
     * Batch-fetches all episode stills for an entire season in a single request.
     */
    fun fetchTmdbSeasonStills(showId: Long, seasonNumber: Int): Map<Int, String> {
        val resultMap = mutableMapOf<Int, String>()
        try {
            val jsonText = DesktopTmdbKeyManager.executeTmdbGet(
                "/3/tv/$showId/season/$seasonNumber",
                readTimeoutMs = 6000L
            ) ?: return emptyMap()
            val root = JsonParser.parseString(jsonText).asJsonObject
            val episodesArray = root.getAsJsonArray("episodes") ?: return emptyMap()

            for (i in 0 until episodesArray.size()) {
                val epObj = episodesArray.get(i).asJsonObject
                val epNum = epObj.get("episode_number")?.asInt ?: -1
                val stillPath = epObj.get("still_path")?.takeIf { !it.isJsonNull }?.asString ?: ""

                if (epNum > 0 && stillPath.isNotBlank()) {
                    resultMap[epNum] = "$TMDB_IMAGE_BASE$stillPath"
                }
            }
        } catch (_: Exception) {
        }
        return resultMap
    }

    private fun cleanEpisodeFileName(fileName: String, episodeNumber: Int): String {
        return cleanEpisodeFallbackTitle(fileName, episodeNumber, "")
    }

    fun cleanSeriesTitle(raw: String): String = cleanSeriesQuery(raw)

    fun cleanEpisodeTitleFromFileName(rawFileName: String, seasonNumber: Int, episodeNumber: Int): String {
        return cleanEpisodeFallbackTitle(rawFileName, episodeNumber, "")
    }

    private fun fallbackSeries(rawTitle: String) = SeriesOnlineMeta(
        officialTitle = cleanSeriesQuery(rawTitle).ifBlank { rawTitle },
        tvMazeId = -1L,
        posterUrl = "",
        backdropUrl = "",
        releaseYear = "2024",
        genres = "Series",
        synopsis = "Streamed directly from your private Google Drive collection."
    )

    fun parseSeasonAndEpisodeNumbers(fileName: String): Pair<Int, Int>? {
        val pattern = Pattern.compile("(?i)s(\\d{1,2})e(\\d{1,2})")
        val matcher = pattern.matcher(fileName)
        if (matcher.find()) {
            return Pair(matcher.group(1)?.toIntOrNull() ?: 1, matcher.group(2)?.toIntOrNull() ?: 1)
        }
        val altPattern = Pattern.compile("(?i)(\\d{1,2})x(\\d{1,2})")
        val altMatcher = altPattern.matcher(fileName)
        if (altMatcher.find()) {
            return Pair(altMatcher.group(1)?.toIntOrNull() ?: 1, altMatcher.group(2)?.toIntOrNull() ?: 1)
        }
        return null
    }

    /**
     * Extracts the integer season number from a season folder name.
     * Handles patterns: "Season 1", "Season 02", "S1", "S03", "Season - 2", "Series 2", "Specials" (0).
     */
    fun parseSeasonNumberFromFolder(folderName: String): Int {
        val clean = folderName.trim()
        if (clean.contains("special", ignoreCase = true) || clean.contains("extra", ignoreCase = true)) {
            return 0
        }

        val pattern = java.util.regex.Pattern.compile("""(?i)(?:season|series|s)[\s._-]*(\d{1,2})""")
        val matcher = pattern.matcher(clean)
        if (matcher.find()) {
            return matcher.group(1).toIntOrNull() ?: 1
        }

        val standaloneDigits = java.util.regex.Pattern.compile("""\b\d{1,2}\b""").matcher(clean)
        if (standaloneDigits.find()) {
            return standaloneDigits.group().toIntOrNull() ?: 1
        }

        return 1
    }

    /**
     * Extracts the episode number from an episode video filename.
     * Handles patterns:
     * - S01E05 / s1e5
     * - 1x05 / 01x05
     * - Episode 05 / Ep 5 / Ep.05
     * - Leading/trailing numbers: "01 - Pilot.mkv", "01.mkv", "Pilot - 05.mp4"
     */
    fun parseEpisodeNumberFromFileName(fileName: String, seasonNumber: Int = 1): Int {
        val nameWithoutExt = fileName.substringBeforeLast('.')
        // Strip out common resolution and codec noise tags
        val stripped = nameWithoutExt.replace(
            Regex("""(?i)\b(2160p|1080p|720p|480p|x264|x265|hevc|web-dl|bluray|aac|ac3|dts|remux|h264|hdr|uhd)\b"""),
            ""
        )

        // 1. Check for standard SxxExx or s1e01
        val seMatch = Regex("""(?i)s\d{1,2}[\s._-]*e(\d{1,3})""").find(stripped)
        if (seMatch != null) {
            return seMatch.groupValues[1].toIntOrNull() ?: 1
        }

        // 2. Check for 1x05 or 01x05
        val crossMatch = Regex("""(?i)\b\d{1,2}x(\d{1,3})\b""").find(stripped)
        if (crossMatch != null) {
            return crossMatch.groupValues[1].toIntOrNull() ?: 1
        }

        // 3. Check for "Episode 05", "Ep 05", "EP.05"
        val epWordMatch = Regex("""(?i)\b(?:episode|ep|e)[\s._-]*(\d{1,3})\b""").find(stripped)
        if (epWordMatch != null) {
            return epWordMatch.groupValues[1].toIntOrNull() ?: 1
        }

        // 4. Check for leading track/episode number like "01 - Pilot" or "01. Pilot"
        val leadingMatch = Regex("""^\s*(\d{1,3})\s*[-._\s]""").find(stripped)
        if (leadingMatch != null) {
            return leadingMatch.groupValues[1].toIntOrNull() ?: 1
        }

        // 5. Check for trailing episode number like "Pilot - 01"
        val trailingMatch = Regex("""[-._\s](\d{1,3})\s*$""").find(stripped)
        if (trailingMatch != null) {
            return trailingMatch.groupValues[1].toIntOrNull() ?: 1
        }

        return 1
    }

    private fun toTitleCase(input: String): String {
        val minorWords = setOf("a", "an", "the", "and", "but", "or", "for", "nor", "on", "at", "to", "from", "by", "of", "in")
        return input.split(" ").filter { it.isNotBlank() }.mapIndexed { index, word ->
            val lower = word.lowercase()
            if (index == 0 || lower !in minorWords) {
                lower.replaceFirstChar { it.uppercase() }
            } else {
                lower
            }
        }.joinToString(" ")
    }

    // -------------------------------------------------------------------------
    // MULTI-SOURCE IMDb-LAYOUT DETAIL RESOLVER
    // -------------------------------------------------------------------------

    suspend fun resolveImdbPageDetail(
        title: String,
        year: String? = null,
        isSeries: Boolean = false,
        knownImdbId: String? = null,
        knownTmdbId: Long? = null,
        seedPosterUrl: String? = null,
        seedFallbackPosterUrl: String? = null,
        seedBackdropUrl: String? = null,
        seedOverview: String? = null,
        seedRating: Double = 0.0
    ): ImdbPageDetail = withContext(Dispatchers.IO) {
        val (normalizedTitle, normalizedYear) = normalizeTitleAndYearForPoster(title, year)
        val cleanTitle = normalizedTitle.ifBlank { title.trim() }
        val cleanYear = normalizedYear?.trim().orEmpty()
        val cleanKnownImdbId = knownImdbId?.trim().orEmpty()
        val tmdbKeyPart = knownTmdbId?.takeIf { it > 0L }?.toString().orEmpty()
        val cacheKey = "${title.lowercase().trim()}|$cleanYear|$isSeries|$cleanKnownImdbId|$tmdbKeyPart"

        imdbPageDetailCache[cacheKey]?.let { cached ->
            val resolvedAt = imdbPageDetailResolvedAtMs[cacheKey] ?: 0L
            val sparse = isSparseImdbPageDetail(cached)
            val sparseExpired = sparse && (System.currentTimeMillis() - resolvedAt > SPARSE_ENTRY_RETRY_TTL_MS)
            if (!sparseExpired &&
                cached.overview.isNotBlank() &&
                cached.genres.isNotEmpty() &&
                cached.castCredits.isNotEmpty() &&
                cached.posterUrl.isNotBlank() &&
                cached.posterUrl != cached.backdropUrl &&
                (cached.releaseDateFormatted.isNotBlank() || cached.year.isBlank() || cacheKey in releaseDateCheckedCacheKeys) &&
                ((cached.trailer != null && cached.trailers.isNotEmpty()) || (cached.trailer == null && cacheKey in trailerCheckedCacheKeys))
            ) {
                return@withContext cached
            }
        }

        var imdbId = cleanKnownImdbId.takeIf { it.startsWith("tt") }.orEmpty()
        var tmdbId = knownTmdbId ?: -1L
        var resolvedTitle = title.trim().ifBlank { cleanTitle }
        var originalTitle = ""
        var resolvedYear = cleanYear
        var rawReleaseDate = ""
        var certification = ""
        var runtimeFormatted = ""
        var imdbRating = if (seedRating > 0.0) String.format(java.util.Locale.US, "%.1f", seedRating) else ""
        var ratingFromImdb = false
        var imdbVoteCount = ""
        var imdbPosterUrl = ""
        var imdbRawPosterUrl = ""
        var tmdbPosterUrl = ""
        var cinemetaPosterUrl = ""
        val seedPoster = seedPosterUrl?.trim().orEmpty()
        val seedFallbackPoster = seedFallbackPosterUrl?.trim().orEmpty()
        var backdropUrl = seedBackdropUrl?.trim().orEmpty()
        val genres = mutableListOf<String>()
        var overview = seedOverview?.trim().orEmpty()
        val directors = mutableListOf<String>()
        val writers = mutableListOf<String>()
        val stars = mutableListOf<String>()
        var castCredits = mutableListOf<ImdbCastCredit>()
        var relatedTitles = listOf<ImdbRelatedTitle>()
        var trailerTitle = ""
        var trailerDurationFormatted = ""
        var trailerImdbVideoId = ""
        var trailerYoutubeKey = ""
        var trailerDirectStreamUrl = ""
        val collectedTrailers = mutableListOf<TrailerInfo>()

        fun addUnique(target: MutableList<String>, candidate: String?, maxCount: Int = 10) {
            val trimmed = candidate?.let { cleanHtml(it) }?.trim().orEmpty()
            if (trimmed.isNotBlank() && target.size < maxCount && target.none { it.equals(trimmed, ignoreCase = true) }) {
                target.add(trimmed)
            }
        }

        fun updateRawReleaseDate(candidate: String?) {
            val clean = candidate?.trim()?.substringBefore('T')?.trim().orEmpty()
            if (clean.isBlank() || formatReleaseDateHuman(clean).isBlank()) return
            if (rawReleaseDate.length < 10 && (clean.length >= 10 || rawReleaseDate.isBlank())) {
                rawReleaseDate = clean
            }
        }

        // Step A — Resolve Canonical IDs: prefer knownTmdbId external_ids over title-only IMDb Suggestion
        if (imdbId.isBlank() && tmdbId > 0L) {
            val extType = if (isSeries) "tv" else "movie"
            val extJson = DesktopTmdbKeyManager.executeTmdbGet("/3/$extType/$tmdbId/external_ids")
            if (!extJson.isNullOrBlank()) {
                runCatching {
                    val resolvedImdb = JsonParser.parseString(extJson).asJsonObject
                        .get("imdb_id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    if (resolvedImdb.startsWith("tt")) {
                        imdbId = resolvedImdb
                    }
                }
            }
        }

        if (imdbId.isBlank() && tmdbId <= 0L) {
            val slug = cleanTitle.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
            val suggestionEndpoints = buildList {
                val encodedPath = URLEncoder.encode(cleanTitle, "UTF-8").replace("+", "%20")
                add("https://v3.sg.media-imdb.com/suggestion/x/$encodedPath.json")
                if (slug.isNotBlank()) {
                    add("https://v3.sg.media-imdb.com/suggestion/x/$slug.json")
                }
            }
            val targetQids = if (isSeries) setOf("tvseries", "tvminiseries") else setOf("movie", "tvmovie")
            for (endpoint in suggestionEndpoints) {
                if (imdbId.isNotBlank()) break
                val jsonText = executeBulletproofHttpGet(endpoint) ?: continue
                val results = parseImdbSuggestionArray(jsonText) ?: continue
                var bestItem: JsonObject? = null
                var bestScore = Int.MIN_VALUE
                for (i in 0 until results.size()) {
                    val item = results.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val itemId = item.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    if (!itemId.startsWith("tt")) continue
                    val itemTitle = item.get("l")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    val itemYear = item.get("y")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                        runCatching { it.asInt.toString() }.getOrNull()
                    }.orEmpty()
                    val qid = item.get("qid")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase().orEmpty()
                    val imgObj = item.getAsJsonObject("i")
                    val imgW = imgObj?.get("width")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                        runCatching { it.asInt }.getOrNull()
                    } ?: 0
                    val imgH = imgObj?.get("height")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                        runCatching { it.asInt }.getOrNull()
                    } ?: 0

                    var score = 0
                    if (itemTitle.equals(cleanTitle, ignoreCase = true)) score += 100
                    else if (isTitleSimilar(cleanTitle, itemTitle)) score += 50
                    if (qid in targetQids) score += 40
                    if (cleanYear.isNotBlank() && itemYear == cleanYear) score += 30
                    if (imgH >= imgW && imgH > 0) score += 35
                    else if (imgW > 0 && imgH > 0 && imgW > imgH * 1.15) score -= 50
                    score -= i

                    if (score > bestScore) {
                        bestScore = score
                        bestItem = item
                    }
                }
                bestItem?.let { item ->
                    imdbId = item.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    val lTitle = item.get("l")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    if (lTitle.isNotBlank()) resolvedTitle = lTitle
                    val y = item.get("y")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                        runCatching { it.asInt.toString() }.getOrNull()
                    }.orEmpty()
                    if (resolvedYear.isBlank() && y.isNotBlank()) resolvedYear = y
                    val imgObj = item.getAsJsonObject("i")
                    val rawImg = imgObj?.get("imageUrl")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    val imgW = imgObj?.get("width")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                        runCatching { it.asInt }.getOrNull()
                    } ?: 0
                    val imgH = imgObj?.get("height")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                        runCatching { it.asInt }.getOrNull()
                    } ?: 0
                    val isWidescreenStill = imgW > 0 && imgH > 0 && imgW > imgH * 1.15
                    if (rawImg.isNotBlank() && !isWidescreenStill) {
                        val (upgraded, rawFallback) = upgradeImdbPosterUrl(rawImg)
                        imdbPosterUrl = upgraded
                        if (!rawFallback.isNullOrBlank()) imdbRawPosterUrl = rawFallback
                    }
                    val sText = item.get("s")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    if (sText.isNotBlank()) {
                        sText.split(",").forEach { actor -> addUnique(stars, actor, maxCount = 4) }
                    }
                }
            }
        }

        // Step B — IMDb Title Page JSON-LD
        if (imdbId.startsWith("tt")) {
            var pageConn: HttpURLConnection? = null
            try {
                pageConn = (URI("https://www.imdb.com/title/$imdbId/").toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4000
                    readTimeout = 4500
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                }
                if (pageConn.responseCode in 200..299) {
                    val html = pageConn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val ldJsonMatcher = Pattern.compile(
                        "<script\\s+type=[\"']application/ld\\+json[\"']>(.*?)</script>",
                        Pattern.DOTALL
                    ).matcher(html)
                    while (ldJsonMatcher.find()) {
                        val snippet = ldJsonMatcher.group(1).trim()
                        try {
                            val parsed = JsonParser.parseString(snippet)
                            val ldObj = when {
                                parsed.isJsonObject -> parsed.asJsonObject
                                parsed.isJsonArray -> parsed.asJsonArray
                                    .mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
                                    .firstOrNull { it.has("@type") || it.has("aggregateRating") }
                                else -> null
                            } ?: continue

                            ldObj.get("name")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.let {
                                val cleaned = cleanHtml(it)
                                if (cleaned.isNotBlank()) resolvedTitle = cleaned
                            }
                            ldObj.get("alternateName")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.let {
                                val cleaned = cleanHtml(it)
                                if (cleaned.isNotBlank()) originalTitle = cleaned
                            }
                            ldObj.get("datePublished")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.let { pub ->
                                updateRawReleaseDate(pub)
                                if (resolvedYear.isBlank()) {
                                    val y = pub.trim().take(4)
                                    if (y.length == 4 && y.all { ch -> ch.isDigit() }) resolvedYear = y
                                }
                            }
                            ldObj.get("contentRating")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.let {
                                if (certification.isBlank() && it.isNotBlank()) certification = it.trim()
                            }
                            ldObj.get("duration")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.let { iso ->
                                val parsedDur = formatIsoDuration(iso)
                                if (runtimeFormatted.isBlank() && parsedDur.isNotBlank()) runtimeFormatted = parsedDur
                            }
                            if (imdbPosterUrl.isBlank()) {
                                ldObj.get("image")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()?.let { img ->
                                    if (img.isNotBlank() && img != backdropUrl && !isBackdropLikeUrl(img)) {
                                        val (upgraded, rawFallback) = upgradeImdbPosterUrl(img)
                                        imdbPosterUrl = upgraded
                                        if (imdbRawPosterUrl.isBlank() && !rawFallback.isNullOrBlank()) {
                                            imdbRawPosterUrl = rawFallback
                                        }
                                    }
                                }
                            }
                            if (ldObj.has("aggregateRating") && ldObj.get("aggregateRating").isJsonObject) {
                                val agg = ldObj.getAsJsonObject("aggregateRating")
                                agg.get("ratingValue")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let { elem ->
                                    runCatching { elem.asDouble }.getOrNull()?.let { r ->
                                        if (r > 0.0) {
                                            imdbRating = String.format(java.util.Locale.US, "%.1f", r)
                                            ratingFromImdb = true
                                        }
                                    }
                                }
                                agg.get("ratingCount")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let { elem ->
                                    runCatching { elem.asLong }.getOrNull()?.let { cnt ->
                                        if (cnt > 0L) imdbVoteCount = formatCompactVotes(cnt)
                                    }
                                }
                            }
                            if (ldObj.has("genre")) {
                                val gElem = ldObj.get("genre")
                                when {
                                    gElem.isJsonArray -> gElem.asJsonArray.forEach { el ->
                                        if (el.isJsonPrimitive) addUnique(genres, el.asString, maxCount = 5)
                                    }
                                    gElem.isJsonPrimitive -> addUnique(genres, gElem.asString, maxCount = 5)
                                }
                            }
                            ldObj.get("description")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.let { desc ->
                                val cleaned = cleanHtml(desc)
                                if (cleaned.isNotBlank()) overview = cleaned
                            }
                            extractLdJsonPersonNames(ldObj.get("director")).forEach { addUnique(directors, it, maxCount = 3) }
                            extractLdJsonPersonNames(ldObj.get("creator")).forEach { addUnique(writers, it, maxCount = 3) }
                            val ldActors = extractLdJsonPersonNames(ldObj.get("actor"))
                            if (ldActors.isNotEmpty()) {
                                stars.clear()
                                ldActors.take(4).forEach { addUnique(stars, it, maxCount = 4) }
                            }
                            // Source A — IMDb Title Page JSON-LD trailer object
                            if (ldObj.has("trailer") && ldObj.get("trailer").isJsonObject) {
                                val tObj = ldObj.getAsJsonObject("trailer")
                                val rawVideoUrl = tObj.get("embedUrl")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString
                                    ?: tObj.get("url")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString
                                    ?: ""
                                val viMatch = Regex("(vi\\d+)").find(rawVideoUrl)
                                val ldViId = viMatch?.groupValues?.getOrNull(1).orEmpty()
                                val ldTrailerTitle = tObj.get("name")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString
                                    ?.let { cleanHtml(it) }?.trim().orEmpty()
                                val ldTrailerDuration = tObj.get("duration")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString
                                    ?.let { formatIsoTrailerDuration(it) }.orEmpty()
                                val ldThumbUrl = tObj.get("thumbnailUrl")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                                    ?: tObj.getAsJsonObject("thumbnail")?.get("contentUrl")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                                    ?: ""
                                val looksUnofficial = UNOFFICIAL_TRAILER_TITLE_REGEX.containsMatchIn(ldTrailerTitle) ||
                                    Regex("(?i)\\b(clip|scene|interview|behind the scenes|bloopers)\\b").containsMatchIn(ldTrailerTitle)
                                if (ldViId.isNotBlank() && !looksUnofficial) {
                                    if (trailerImdbVideoId.isBlank()) trailerImdbVideoId = ldViId
                                    if (ldTrailerTitle.isNotBlank() && trailerTitle.isBlank()) trailerTitle = ldTrailerTitle
                                    if (ldTrailerDuration.isNotBlank() && trailerDurationFormatted.isBlank()) {
                                        trailerDurationFormatted = ldTrailerDuration
                                    }
                                    val isTeaser = ldTrailerTitle.contains("teaser", ignoreCase = true)
                                    collectedTrailers.add(
                                        TrailerInfo(
                                            title = ldTrailerTitle.ifBlank { "Official Trailer" },
                                            durationFormatted = ldTrailerDuration,
                                            imdbVideoId = ldViId,
                                            thumbnailUrl = ldThumbUrl,
                                            typeLabel = if (isTeaser) "Teaser" else "Official Trailer",
                                            isOfficial = true
                                        )
                                    )
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }

                    // Source A.2 — IMDb Title Page __NEXT_DATA__ aboveTheFoldData.primaryVideos.edges
                    extractImdbNextDataTrailers(html).forEach { nextTrailer ->
                        collectedTrailers.add(nextTrailer)
                        if (trailerImdbVideoId.isBlank() && nextTrailer.imdbVideoId.isNotBlank()) {
                            trailerImdbVideoId = nextTrailer.imdbVideoId
                        }
                        if (trailerTitle.isBlank() && nextTrailer.title.isNotBlank()) {
                            trailerTitle = nextTrailer.title
                        }
                        if (trailerDurationFormatted.isBlank() && nextTrailer.durationFormatted.isNotBlank()) {
                            trailerDurationFormatted = nextTrailer.durationFormatted
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                pageConn?.disconnect()
            }
        }

        // Step B.2 — IMDb GraphQL Primary Trailers Discovery & playbackURLs (immune to HTML WAF)
        if (imdbId.startsWith("tt") && collectedTrailers.none { it.imdbVideoId.isNotBlank() }) {
            val gqlVideos = fetchImdbPrimaryVideosViaGraphql(imdbId)
            gqlVideos.forEach { gqlVideo ->
                val isTeaser = gqlVideo.typeLabel.equals("Teaser", ignoreCase = true) ||
                    gqlVideo.title.contains("teaser", ignoreCase = true)
                collectedTrailers.add(
                    TrailerInfo(
                        title = gqlVideo.title.ifBlank { if (isTeaser) "Teaser" else "Official Trailer" },
                        durationFormatted = gqlVideo.durationFormatted,
                        imdbVideoId = gqlVideo.videoId,
                        directStreamUrl = gqlVideo.playbackUrl,
                        thumbnailUrl = gqlVideo.thumbnailUrl,
                        typeLabel = gqlVideo.typeLabel.ifBlank { if (isTeaser) "Teaser" else "Official Trailer" },
                        isOfficial = !isTeaser
                    )
                )
            }
            gqlVideos.firstOrNull()?.let { primary ->
                if (trailerImdbVideoId.isBlank() && primary.videoId.isNotBlank()) {
                    trailerImdbVideoId = primary.videoId
                }
                if (trailerTitle.isBlank() && primary.title.isNotBlank()) {
                    trailerTitle = primary.title
                }
                if (trailerDurationFormatted.isBlank() && primary.durationFormatted.isNotBlank()) {
                    trailerDurationFormatted = primary.durationFormatted
                }
                if (trailerDirectStreamUrl.isBlank() && primary.playbackUrl.isNotBlank()) {
                    trailerDirectStreamUrl = primary.playbackUrl
                }
            }
        }

        // Step C — TMDb v3 Full Details + Credits + Release Dates / Content Ratings
        val needsTmdb = tmdbId <= 0L ||
            overview.isBlank() ||
            backdropUrl.isBlank() ||
            runtimeFormatted.isBlank() ||
            certification.isBlank() ||
            rawReleaseDate.length < 10 ||
            directors.isEmpty() ||
            writers.isEmpty() ||
            stars.isEmpty() ||
            genres.isEmpty() ||
            castCredits.isEmpty() ||
            castCredits.take(MAX_CAST_HEADSHOT_BACKFILL).any { it.photoUrl.isBlank() } ||
            relatedTitles.isEmpty() ||
            trailerYoutubeKey.isBlank()

        if (needsTmdb) {
            if (tmdbId <= 0L && imdbId.startsWith("tt")) {
                val findJson = DesktopTmdbKeyManager.executeTmdbGet(
                    "/3/find/$imdbId?external_source=imdb_id"
                )
                if (!findJson.isNullOrBlank()) {
                    runCatching {
                        val root = JsonParser.parseString(findJson).asJsonObject
                        val primaryKey = if (isSeries) "tv_results" else "movie_results"
                        val secondaryKey = if (isSeries) "movie_results" else "tv_results"
                        val arr = root.getAsJsonArray(primaryKey)?.takeIf { it.size() > 0 }
                            ?: root.getAsJsonArray(secondaryKey)?.takeIf { it.size() > 0 }
                        tmdbId = arr?.get(0)?.asJsonObject?.get("id")?.asLong ?: -1L
                    }
                }
            }

            if (tmdbId <= 0L) {
                val encodedTitle = URLEncoder.encode(resolvedTitle.ifBlank { cleanTitle }, "UTF-8")
                val searchType = if (isSeries) "tv" else "movie"
                val yearParam = if (resolvedYear.isNotBlank()) {
                    if (isSeries) "&first_air_date_year=$resolvedYear" else "&primary_release_year=$resolvedYear"
                } else ""
                val searchUrls = buildList {
                    if (yearParam.isNotBlank()) {
                        add("/3/search/$searchType?query=$encodedTitle$yearParam")
                    }
                    add("/3/search/$searchType?query=$encodedTitle")
                }
                for (searchUrl in searchUrls) {
                    if (tmdbId > 0L) break
                    val searchJson = DesktopTmdbKeyManager.executeTmdbGet(searchUrl) ?: continue
                    runCatching {
                        val results = JsonParser.parseString(searchJson).asJsonObject.getAsJsonArray("results")
                        if (results != null && results.size() > 0) {
                            tmdbId = results.get(0).asJsonObject.get("id")?.asLong ?: -1L
                        }
                    }
                }
            }

            if (tmdbId > 0L) {
                val tmdbUrl = if (isSeries) {
                    "/3/tv/$tmdbId?append_to_response=credits,content_ratings,videos,images,recommendations,external_ids"
                } else {
                    "/3/movie/$tmdbId?append_to_response=credits,release_dates,videos,images,recommendations,external_ids"
                }
                val tmdbJson = DesktopTmdbKeyManager.executeTmdbGet(tmdbUrl)
                var pendingTmdbStudios: List<String> = emptyList()
                var pendingTmdbVideosArr: JsonArray? = null
                if (!tmdbJson.isNullOrBlank()) {
                    runCatching {
                        val obj = JsonParser.parseString(tmdbJson).asJsonObject
                        val tmdbTitle = obj.get(if (isSeries) "name" else "title")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                        if (resolvedTitle.isBlank() && tmdbTitle.isNotBlank()) resolvedTitle = tmdbTitle
                        val tmdbOrig = obj.get(if (isSeries) "original_name" else "original_title")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                        if (originalTitle.isBlank() && tmdbOrig.isNotBlank()) originalTitle = tmdbOrig
                        val rawTmdbDate = obj.get(if (isSeries) "first_air_date" else "release_date")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                        updateRawReleaseDate(rawTmdbDate)
                        val dateStr = rawTmdbDate.take(4)
                        if (resolvedYear.isBlank() && dateStr.isNotBlank()) resolvedYear = dateStr

                        if (imdbId.isBlank()) {
                            val topLevelImdb = obj.get("imdb_id")?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.startsWith("tt") }
                            val extImdb = obj.getAsJsonObject("external_ids")
                                ?.get("imdb_id")?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.startsWith("tt") }
                            (topLevelImdb ?: extImdb)?.let { imdbId = it }
                        }

                        val tmdbOverview = obj.get("overview")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                        if (tmdbOverview.isNotBlank() && (overview.isBlank() || tmdbOverview.length > overview.length)) {
                            overview = tmdbOverview
                        }

                        if (imdbRating.isBlank()) {
                            obj.get("vote_average")?.takeIf { !it.isJsonNull }?.let {
                                val v = it.asDouble
                                if (v > 0.0) imdbRating = String.format(java.util.Locale.US, "%.1f", v)
                            }
                        }
                        if (imdbVoteCount.isBlank()) {
                            obj.get("vote_count")?.takeIf { !it.isJsonNull }?.let {
                                val c = it.asLong
                                if (c > 0L) imdbVoteCount = formatCompactVotes(c)
                            }
                        }

                        obj.getAsJsonArray("genres")?.forEach { g ->
                            val gName = g.takeIf { it.isJsonObject }?.asJsonObject?.get("name")?.takeIf { !it.isJsonNull }?.asString
                            addUnique(genres, gName, maxCount = 5)
                        }

                        obj.get("poster_path")?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }?.let { path ->
                            tmdbPosterUrl = "https://image.tmdb.org/t/p/w500$path"
                        }
                        if (backdropUrl.isBlank()) {
                            obj.get("backdrop_path")?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }?.let { path ->
                                backdropUrl = "https://image.tmdb.org/t/p/w1280$path"
                            }
                        }

                        if (isSeries) {
                            if (runtimeFormatted.isBlank()) {
                                val seasons = obj.get("number_of_seasons")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                                if (seasons > 0) {
                                    runtimeFormatted = if (seasons == 1) "1 Season" else "$seasons Seasons"
                                }
                            }
                            if (certification.isBlank()) {
                                val crResults = obj.getAsJsonObject("content_ratings")?.getAsJsonArray("results")
                                certification = extractTmdbSeriesCertification(crResults)
                            }
                            if (directors.isEmpty()) {
                                obj.getAsJsonArray("created_by")?.forEach { c ->
                                    val cName = c.takeIf { it.isJsonObject }?.asJsonObject?.get("name")?.takeIf { !it.isJsonNull }?.asString
                                    addUnique(directors, cName, maxCount = 3)
                                }
                            }
                        } else {
                            if (runtimeFormatted.isBlank()) {
                                val mins = obj.get("runtime")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                                if (mins > 0) {
                                    val h = mins / 60
                                    val m = mins % 60
                                    runtimeFormatted = when {
                                        h > 0 && m > 0 -> "${h}h ${m}m"
                                        h > 0 -> "${h}h"
                                        else -> "${m}m"
                                    }
                                }
                            }
                            if (certification.isBlank()) {
                                val rdResults = obj.getAsJsonObject("release_dates")?.getAsJsonArray("results")
                                certification = extractTmdbMovieCertification(rdResults)
                            }
                        }

                        val credits = obj.getAsJsonObject("credits")
                        val crew = credits?.getAsJsonArray("crew")
                        if (crew != null) {
                            val writingJobs = setOf("Writer", "Screenplay", "Story")
                            for (i in 0 until crew.size()) {
                                val member = crew.get(i).takeIf { it.isJsonObject }?.asJsonObject ?: continue
                                val name = member.get("name")?.takeIf { !it.isJsonNull }?.asString ?: continue
                                val job = member.get("job")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                                val dept = member.get("department")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                                if (!isSeries && job.equals("Director", ignoreCase = true)) {
                                    addUnique(directors, name, maxCount = 3)
                                }
                                if (dept.equals("Writing", ignoreCase = true) || job in writingJobs) {
                                    addUnique(writers, name, maxCount = 3)
                                }
                            }
                        }

                        val cast = credits?.getAsJsonArray("cast")
                        if (cast != null && cast.size() > 0) {
                            val sortedCastObjects = (0 until cast.size())
                                .mapNotNull { idx ->
                                    val cObj = cast.get(idx).takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                                    val ord = cObj.get("order")?.takeIf { !it.isJsonNull }?.let { runCatching { it.asInt }.getOrNull() } ?: idx
                                    ord to cObj
                                }
                                .sortedBy { it.first }
                                .map { it.second }
                                .take(12)

                            val parsedCast = mutableListOf<ImdbCastCredit>()
                            for (actorObj in sortedCastObjects) {
                                val actorName = actorObj.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                if (actorName.isBlank()) continue
                                val rawChar = actorObj.get("character")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                val cleanedChar = rawChar
                                    .replace(Regex("""\s*\(uncredited\)\s*$""", RegexOption.IGNORE_CASE), "")
                                    .trim()
                                val profilePath = actorObj.get("profile_path")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                val photoUrl = if (profilePath.isNotBlank()) "https://image.tmdb.org/t/p/w185$profilePath" else ""
                                parsedCast.add(
                                    ImdbCastCredit(
                                        name = actorName,
                                        character = cleanedChar,
                                        photoUrl = photoUrl
                                    )
                                )
                            }

                            if (parsedCast.isNotEmpty()) {
                                castCredits = parsedCast
                                stars.clear()
                                parsedCast.take(4).forEach { addUnique(stars, it.name, maxCount = 4) }
                            }
                        }

                        val studios = mutableListOf<String>()
                        obj.getAsJsonArray("production_companies")?.forEach { pc ->
                            val pcName = pc.takeIf { it.isJsonObject }?.asJsonObject
                                ?.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                            if (pcName.isNotBlank()) studios.add(pcName)
                        }
                        if (isSeries) {
                            obj.getAsJsonArray("networks")?.forEach { net ->
                                val netName = net.takeIf { it.isJsonObject }?.asJsonObject
                                    ?.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                if (netName.isNotBlank()) studios.add(netName)
                            }
                        }
                        pendingTmdbStudios = studios.distinct()
                        pendingTmdbVideosArr = obj.getAsJsonObject("videos")?.getAsJsonArray("results")
                    }
                }
                // Source B — Strict Official Studio Verification on TMDb v3 Videos via YouTube oEmbed
                if (pendingTmdbVideosArr != null) {
                    val tmdbTrailers = extractAndVerifyOfficialTmdbTrailers(
                        videosArr = pendingTmdbVideosArr,
                        officialStudios = pendingTmdbStudios
                    )
                    collectedTrailers.addAll(tmdbTrailers)
                    tmdbTrailers.firstOrNull()?.let { primaryTmdb ->
                        if (trailerYoutubeKey.isBlank()) trailerYoutubeKey = primaryTmdb.youtubeKey
                        if (trailerTitle.isBlank() && primaryTmdb.title.isNotBlank()) trailerTitle = primaryTmdb.title
                    }
                }
            }
        }

        // Step D — Stremio Cinemeta & Wikipedia Fallbacks (metadata only, never unverified trailers)
        val needsCinemeta = (overview.isBlank() || backdropUrl.isBlank() || runtimeFormatted.isBlank() ||
            rawReleaseDate.length < 10 ||
            genres.isEmpty() || directors.isEmpty() || stars.isEmpty()) && imdbId.startsWith("tt")

        if (needsCinemeta) {
            val metaType = if (isSeries) "series" else "movie"
            val cinemetaJson = executeBulletproofHttpGet("https://v3-cinemeta.strem.io/meta/$metaType/$imdbId.json")
            if (!cinemetaJson.isNullOrBlank()) {
                runCatching {
                    val meta = JsonParser.parseString(cinemetaJson).asJsonObject.getAsJsonObject("meta")
                    if (meta != null) {
                        if (overview.isBlank()) {
                            meta.get("description")?.takeIf { !it.isJsonNull }?.asString?.trim()?.let {
                                if (it.isNotBlank()) overview = it
                            }
                        }
                        if (backdropUrl.isBlank()) {
                            meta.get("background")?.takeIf { !it.isJsonNull }?.asString?.trim()?.let {
                                if (it.isNotBlank()) backdropUrl = it
                            }
                        }
                        if (cinemetaPosterUrl.isBlank()) {
                            meta.get("poster")?.takeIf { !it.isJsonNull }?.asString?.trim()?.let { p ->
                                if (p.isNotBlank() && p != backdropUrl) cinemetaPosterUrl = p
                            }
                        }
                        if (runtimeFormatted.isBlank()) {
                            meta.get("runtime")?.takeIf { !it.isJsonNull }?.asString?.trim()?.let {
                                if (it.isNotBlank()) runtimeFormatted = it
                            }
                        }
                        meta.get("released")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.let { rel ->
                            updateRawReleaseDate(rel)
                            if (resolvedYear.isBlank()) {
                                val y = rel.trim().take(4)
                                if (y.length == 4 && y.all { ch -> ch.isDigit() }) resolvedYear = y
                            }
                        }
                        if (imdbRating.isBlank()) {
                            meta.get("imdbRating")?.takeIf { !it.isJsonNull }?.asString?.trim()?.let {
                                if (it.isNotBlank()) {
                                    imdbRating = it
                                    ratingFromImdb = true
                                }
                            }
                        }
                        if (genres.isEmpty()) {
                            meta.getAsJsonArray("genres")?.forEach { g ->
                                if (g.isJsonPrimitive) addUnique(genres, g.asString, maxCount = 5)
                            }
                        }
                        if (directors.isEmpty()) {
                            meta.get("director")?.let { d ->
                                when {
                                    d.isJsonArray -> d.asJsonArray.forEach { if (it.isJsonPrimitive) addUnique(directors, it.asString, 3) }
                                    d.isJsonPrimitive -> addUnique(directors, d.asString, 3)
                                }
                            }
                        }
                        if (writers.isEmpty()) {
                            meta.get("writer")?.let { w ->
                                when {
                                    w.isJsonArray -> w.asJsonArray.forEach { if (it.isJsonPrimitive) addUnique(writers, it.asString, 3) }
                                    w.isJsonPrimitive -> addUnique(writers, w.asString, 3)
                                }
                            }
                        }
                        if (stars.isEmpty()) {
                            meta.getAsJsonArray("cast")?.forEach { c ->
                                if (c.isJsonPrimitive) addUnique(stars, c.asString, maxCount = 4)
                            }
                        }
                    }
                }
            }
        }

        if (overview.isBlank()) {
            val wikiTitle = URLEncoder.encode(resolvedTitle.ifBlank { cleanTitle }.replace(' ', '_'), "UTF-8")
            val wikiJson = executeBulletproofHttpGet("https://en.wikipedia.org/api/rest_v1/page/summary/$wikiTitle")
            if (!wikiJson.isNullOrBlank()) {
                runCatching {
                    val obj = JsonParser.parseString(wikiJson).asJsonObject
                    val type = obj.get("type")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    if (!type.equals("disambiguation", ignoreCase = true)) {
                        obj.get("extract")?.takeIf { !it.isJsonNull }?.asString?.trim()?.let { ext ->
                            if (ext.isNotBlank()) overview = ext
                        }
                    }
                }
            }
        }

        // Seed castCredits from stars if TMDb returned fewer than 4 or none
        if (castCredits.size < 4 && stars.isNotEmpty()) {
            stars.forEach { starName ->
                if (castCredits.size < 12 && castCredits.none { it.name.equals(starName, ignoreCase = true) }) {
                    castCredits.add(ImdbCastCredit(name = starName))
                }
            }
        }

        // Concurrent Cast Headshot Backfill (up to 10 missing portraits) & Related Titles
        val missingHeadshotIndices = castCredits
            .take(MAX_CAST_HEADSHOT_BACKFILL)
            .mapIndexedNotNull { idx, member ->
                if (member.photoUrl.isBlank() && member.name.isNotBlank()) idx else null
            }

        coroutineScope {
            val castBackfillJob = if (missingHeadshotIndices.isNotEmpty()) {
                missingHeadshotIndices.map { idx ->
                    val member = castCredits[idx]
                    async(Dispatchers.IO) {
                        val headshot = withTimeoutOrNull(CAST_HEADSHOT_TIMEOUT_MS) {
                            fetchActorHeadshotWithFallback(member.name)
                        }.orEmpty()
                        idx to headshot
                    }
                }
            } else {
                emptyList()
            }

            val relatedJob = if (tmdbId > 0L) {
                async(Dispatchers.IO) {
                    fetchTmdbRelatedTitles(tmdbId = tmdbId, isSeries = isSeries)
                }
            } else {
                null
            }

            if (castBackfillJob.isNotEmpty()) {
                for ((idx, headshot) in castBackfillJob.awaitAll()) {
                    if (headshot.isNotBlank()) {
                        castCredits[idx] = castCredits[idx].copy(photoUrl = headshot)
                    }
                }
            }
            if (relatedJob != null) {
                relatedTitles = relatedJob.await()
            }
        }

        val validSeedPoster = seedPoster.takeIf {
            it.isNotBlank() && it != backdropUrl && !isBackdropLikeUrl(it)
        }.orEmpty()
        val validSeedFallback = seedFallbackPoster.takeIf {
            it.isNotBlank() && it != backdropUrl && !isBackdropLikeUrl(it)
        }.orEmpty()
        val metahubFallback = if (imdbId.startsWith("tt")) {
            "https://images.metahub.space/poster/medium/$imdbId/img"
        } else {
            ""
        }

        val portraitCandidates = buildList {
            if (imdbPosterUrl.isNotBlank()) add(imdbPosterUrl)
            if (validSeedPoster.isNotBlank()) add(validSeedPoster)
            if (imdbRawPosterUrl.isNotBlank()) add(imdbRawPosterUrl)
            if (tmdbPosterUrl.isNotBlank()) add(tmdbPosterUrl)
            if (cinemetaPosterUrl.isNotBlank()) add(cinemetaPosterUrl)
            if (metahubFallback.isNotBlank()) add(metahubFallback)
            if (validSeedFallback.isNotBlank()) add(validSeedFallback)
        }.distinct().toMutableList()

        if (portraitCandidates.size < 2) {
            fetchBulletproofPosterFromItunes(
                cleanTitle = resolvedTitle.ifBlank { cleanTitle },
                targetYear = resolvedYear.ifBlank { null },
                isSeries = isSeries
            )?.takeIf { it.isNotBlank() && it != backdropUrl }?.let { itunesPoster ->
                if (itunesPoster !in portraitCandidates) portraitCandidates.add(itunesPoster)
            }
        }

        val resolvedPoster = portraitCandidates.getOrNull(0).orEmpty()
        val resolvedFallbackPoster = portraitCandidates.getOrNull(1).orEmpty()
        val safePoster = resolvedPoster.takeIf { it.isNotBlank() && it != backdropUrl } ?: ""
        val safeFallback = resolvedFallbackPoster.takeIf {
            it.isNotBlank() && it != backdropUrl && it != safePoster
        } ?: ""

        // Apple iTunes Search Fallback for full movie release date when still missing
        if (!isSeries && rawReleaseDate.length < 10) {
            fetchItunesMovieReleaseDate(
                title = resolvedTitle.ifBlank { cleanTitle },
                year = resolvedYear
            )?.let { itunesDate ->
                updateRawReleaseDate(itunesDate)
            }
        }

        val finalTrailers = deduplicateCollectedTrailers(collectedTrailers).take(8)
        val trailerInfo = finalTrailers.firstOrNull()

        val releaseDateFormatted = formatReleaseDateHuman(rawReleaseDate)

        val result = ImdbPageDetail(
            imdbId = imdbId,
            tmdbId = tmdbId,
            title = resolvedTitle.ifBlank { title },
            originalTitle = originalTitle,
            year = resolvedYear,
            releaseDateFormatted = releaseDateFormatted,
            certification = certification,
            runtimeFormatted = runtimeFormatted,
            imdbRating = imdbRating,
            imdbVoteCount = imdbVoteCount,
            posterUrl = safePoster,
            fallbackPosterUrl = safeFallback,
            backdropUrl = backdropUrl,
            genres = genres.toList(),
            overview = overview,
            directors = directors.toList(),
            writers = writers.toList(),
            stars = stars.toList(),
            castCredits = castCredits.toList(),
            relatedTitles = relatedTitles,
            trailer = trailerInfo,
            trailers = finalTrailers,
            isSeries = isSeries,
            ratingFromImdb = ratingFromImdb
        )
        trailerCheckedCacheKeys.add(cacheKey)
        releaseDateCheckedCacheKeys.add(cacheKey)
        imdbPageDetailResolvedAtMs[cacheKey] = System.currentTimeMillis()
        imdbPageDetailCache[cacheKey] = result
        result
    }

    private fun formatReleaseDateHuman(rawDate: String?): String {
        val clean = rawDate?.trim()?.substringBefore('T')?.trim().orEmpty()
        if (clean.isBlank()) return ""
        return try {
            when {
                Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(clean) -> {
                    val parsed = java.time.LocalDate.parse(clean)
                    parsed.format(java.time.format.DateTimeFormatter.ofPattern("MMMM d, yyyy", java.util.Locale.ENGLISH))
                }
                Regex("^\\d{4}-\\d{2}$").matches(clean) -> {
                    val parsed = java.time.YearMonth.parse(clean)
                    parsed.format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.ENGLISH))
                }
                else -> ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun fetchItunesMovieReleaseDate(title: String, year: String): String? {
        val clean = title
            .replace(Regex("""\((?:19|20)\d{2}\)"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (clean.isBlank()) return null
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val jsonText = executeBulletproofHttpGet("https://itunes.apple.com/search?term=$encoded&entity=movie&limit=5")
            ?: return null
        val targetYearInt = year.trim().toIntOrNull()
        return runCatching {
            val results = JsonParser.parseString(jsonText).asJsonObject.getAsJsonArray("results") ?: return null
            var bestDate: String? = null
            var bestScore = Int.MIN_VALUE
            for (i in 0 until results.size()) {
                val item = results.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val relDate = item.get("releaseDate")?.takeIf { !it.isJsonNull }?.asString
                    ?.trim()?.substringBefore('T')?.trim().orEmpty()
                if (formatReleaseDateHuman(relDate).isBlank()) continue

                val trackName = item.get("trackName")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                val overlap = computeTokenOverlap(clean, trackName)
                if (overlap < 0.6) continue

                val relYearInt = relDate.take(4).toIntOrNull()
                if (targetYearInt != null && relYearInt != null && kotlin.math.abs(relYearInt - targetYearInt) > 1) {
                    continue
                }

                var score = (overlap * 100.0).toInt()
                if (targetYearInt != null && relYearInt != null) {
                    score += if (relYearInt == targetYearInt) 40 else 10
                }
                if (relDate.length >= 10) score += 20
                score -= i
                if (score > bestScore) {
                    bestScore = score
                    bestDate = relDate
                }
            }
            bestDate
        }.getOrNull()
    }

    fun invalidateTrailerStreamCache(trailer: TrailerInfo) {
        val cacheKey = "${trailer.imdbVideoId}|${trailer.youtubeKey}|${trailer.directStreamUrl}"
        resolvedTrailerStreamCache.remove(cacheKey)
        resolvedTrailerQualityCache.remove(cacheKey)
        youtubeLookupAttemptedCacheKeys.remove(cacheKey)
    }

    suspend fun resolveTrailerOriginalCaptions(trailer: TrailerInfo): List<SubtitleCue> = withContext(Dispatchers.IO) {
        val youtubeKey = trailer.youtubeKey.trim()
        if (youtubeKey.isBlank()) return@withContext emptyList()
        trailerCaptionsCache[youtubeKey]?.let { return@withContext it }

        val visitorData = fetchYoutubeVisitorData(youtubeKey).orEmpty()
        var captionTracks = fetchYoutubeCaptionTracksViaInnerTube(youtubeKey, visitorData)
        if (captionTracks == null || captionTracks.size() == 0) {
            captionTracks = fetchYoutubeCaptionTracksFromPage(youtubeKey)
        }
        if (captionTracks == null || captionTracks.size() == 0) {
            return@withContext emptyList()
        }

        val selectedBaseUrl = selectPreferredCaptionTrackUrl(captionTracks) ?: return@withContext emptyList()
        val vttUrl = when {
            selectedBaseUrl.contains("fmt=", ignoreCase = true) -> selectedBaseUrl
            selectedBaseUrl.contains("?") -> "$selectedBaseUrl&fmt=vtt"
            else -> "$selectedBaseUrl?fmt=vtt"
        }

        var conn: HttpURLConnection? = null
        val parsedCues = try {
            conn = (URI(vttUrl).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4500
                readTimeout = 5000
                instanceFollowRedirects = true
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                )
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            }
            if (conn.responseCode in 200..299) {
                val vttText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseWebVttCues(vttText)
            } else {
                emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }

        if (parsedCues.isNotEmpty()) {
            trailerCaptionsCache[youtubeKey] = parsedCues
        }
        parsedCues
    }

    private fun fetchYoutubeCaptionTracksViaInnerTube(youtubeKey: String, visitorData: String): JsonArray? {
        val clients = listOf(
            "TVHTML5_SIMPLY_EMBEDDED_PLAYER" to "2.0",
            "ANDROID_VR" to "1.60.19",
            "IOS" to "19.45.4"
        )
        for ((clientName, clientVersion) in clients) {
            var conn: HttpURLConnection? = null
            try {
                val clientObj = JsonObject().apply {
                    addProperty("clientName", clientName)
                    addProperty("clientVersion", clientVersion)
                    addProperty("hl", "en")
                    addProperty("gl", "US")
                    if (visitorData.isNotBlank()) {
                        addProperty("visitorData", visitorData)
                    }
                }
                val contextObj = JsonObject().apply {
                    add("client", clientObj)
                    if (clientName == "TVHTML5_SIMPLY_EMBEDDED_PLAYER") {
                        add(
                            "thirdParty",
                            JsonObject().apply {
                                addProperty("embedUrl", "https://www.youtube.com/embed/$youtubeKey")
                            }
                        )
                    }
                }
                val payload = JsonObject().apply {
                    addProperty("videoId", youtubeKey)
                    add("context", contextObj)
                }.toString()

                conn = (URI("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 4000
                    readTimeout = 4500
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                    )
                    if (visitorData.isNotBlank()) {
                        setRequestProperty("X-Goog-Visitor-Id", visitorData)
                    }
                }
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) continue
                val jsonText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = JsonParser.parseString(jsonText).asJsonObject
                val tracks = root.getAsJsonObject("captions")
                    ?.getAsJsonObject("playerCaptionsTracklistRenderer")
                    ?.getAsJsonArray("captionTracks")
                if (tracks != null && tracks.size() > 0) return tracks
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    private fun fetchYoutubeCaptionTracksFromPage(youtubeKey: String): JsonArray? {
        val urls = listOf(
            "https://www.youtube.com/watch?v=$youtubeKey",
            "https://www.youtube.com/embed/$youtubeKey"
        )
        val chromeUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        for (pageUrl in urls) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URI(pageUrl).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4000
                    readTimeout = 4500
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", chromeUa)
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                }
                if (conn.responseCode !in 200..299) continue
                val html = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val marker = "\"captionTracks\":"
                val idx = html.indexOf(marker)
                if (idx < 0) continue
                val arrStart = html.indexOf('[', idx + marker.length)
                if (arrStart < 0) continue
                var depth = 0
                var inString = false
                var escaped = false
                var arrEnd = -1
                for (i in arrStart until html.length) {
                    val ch = html[i]
                    if (escaped) {
                        escaped = false
                        continue
                    }
                    if (ch == '\\' && inString) {
                        escaped = true
                        continue
                    }
                    if (ch == '"') {
                        inString = !inString
                        continue
                    }
                    if (!inString) {
                        if (ch == '[') depth++
                        else if (ch == ']') {
                            depth--
                            if (depth == 0) {
                                arrEnd = i
                                break
                            }
                        }
                    }
                }
                if (arrEnd > arrStart) {
                    val jsonArrStr = html.substring(arrStart, arrEnd + 1)
                    val arr = JsonParser.parseString(jsonArrStr).asJsonArray
                    if (arr.size() > 0) return arr
                }
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    private fun selectPreferredCaptionTrackUrl(tracks: JsonArray): String? {
        var bestUrl: String? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until tracks.size()) {
            val track = tracks.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val baseUrl = track.get("baseUrl")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                .replace("\\u0026", "&")
            if (!baseUrl.startsWith("https://", ignoreCase = true)) continue
            val lang = track.get("languageCode")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase().orEmpty()
            val kind = track.get("kind")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase().orEmpty()
            val isAsr = kind == "asr"
            val score = when {
                lang == "en" && !isAsr -> 100
                lang.startsWith("en") && !isAsr -> 90
                lang == "en" -> 70
                lang.startsWith("en") -> 60
                !isAsr -> 30
                else -> 10
            } - i
            if (score > bestScore) {
                bestScore = score
                bestUrl = baseUrl
            }
        }
        return bestUrl
    }

    private fun parseWebVttCues(vttContent: String): List<SubtitleCue> {
        val normalized = vttContent.removePrefix("\uFEFF").replace("\r\n", "\n").replace("\r", "\n")
        val blocks = normalized.split(Regex("""\n{2,}"""))
        val timeRegex = Regex("""(?:(\d{1,2}):)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(?:(\d{1,2}):)?(\d{2}):(\d{2})[.,](\d{3})""")
        val tagRegex = Regex("""<[^>]+>""")
        val cues = mutableListOf<SubtitleCue>()

        for (block in blocks) {
            val lines = block.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val firstUpper = lines.first().uppercase()
            if (firstUpper.startsWith("WEBVTT") || firstUpper.startsWith("NOTE") ||
                firstUpper.startsWith("STYLE") || firstUpper.startsWith("REGION")
            ) {
                continue
            }
            val timeIdx = lines.indexOfFirst { timeRegex.containsMatchIn(it) }
            if (timeIdx < 0) continue
            val m = timeRegex.find(lines[timeIdx]) ?: continue

            val startMs = ((m.groupValues[1].toLongOrNull() ?: 0L) * 3600_000L) +
                (m.groupValues[2].toLong() * 60_000L) +
                (m.groupValues[3].toLong() * 1000L) +
                m.groupValues[4].toLong()
            val endMs = ((m.groupValues[5].toLongOrNull() ?: 0L) * 3600_000L) +
                (m.groupValues[6].toLong() * 60_000L) +
                (m.groupValues[7].toLong() * 1000L) +
                m.groupValues[8].toLong()

            val rawText = lines.drop(timeIdx + 1).joinToString("\n")
                .replace(tagRegex, "")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&nbsp;", " ")
                .trim()

            if (rawText.isNotEmpty() && endMs > startMs) {
                cues.add(SubtitleCue(startMs = startMs, endMs = endMs, text = rawText))
            }
        }
        return cues.sortedBy { it.startMs }
    }

    suspend fun resolveTrailerQualityStreams(
        trailer: TrailerInfo,
        title: String,
        year: String = "",
        isSeries: Boolean = false,
        forceRefresh: Boolean = false
    ): List<TrailerQualityOption> = withContext(Dispatchers.IO) {
        val cacheKey = "${trailer.imdbVideoId}|${trailer.youtubeKey}|${trailer.directStreamUrl}"
        if (!forceRefresh) {
            resolvedTrailerQualityCache[cacheKey]?.takeIf { it.isNotEmpty() }?.let { cached ->
                val maxCachedHeight = cached.maxOfOrNull { it.heightPx } ?: 0
                if (maxCachedHeight >= 1440 || trailer.youtubeKey.isBlank() || cacheKey in youtubeLookupAttemptedCacheKeys) {
                    return@withContext cached
                }
            }
        } else {
            resolvedTrailerQualityCache.remove(cacheKey)
            youtubeLookupAttemptedCacheKeys.remove(cacheKey)
        }

        // Priority 1 — Already Direct (only short-circuit if no IMDb/YouTube IDs can yield multi-quality options)
        if (!forceRefresh &&
            trailer.directStreamUrl.isNotBlank() &&
            trailer.imdbVideoId.isBlank() &&
            trailer.youtubeKey.isBlank()
        ) {
            val directVerified = filterPlayableQualityOptions(listOf(inferDirectQualityOption(trailer.directStreamUrl)))
            if (directVerified.isNotEmpty()) {
                println("[TrailerResolver] Verified playable qualities for '$title': ${directVerified.map { it.label }}")
                resolvedTrailerQualityCache[cacheKey] = directVerified
                return@withContext directVerified
            }
        }

        // Resolve IMDb Direct playbackURLs and verified YouTube official streams strictly from trailer's own IDs
        val exactYoutubeKey = trailer.youtubeKey.trim()
        val (verifiedImdbOptions, verifiedYtOptions) = coroutineScope {
            val imdbDeferred = if (trailer.imdbVideoId.isNotBlank()) {
                async(Dispatchers.IO) {
                    fetchImdbDirectTrailerStreams(trailer.imdbVideoId)
                }
            } else {
                null
            }
            val ytDeferred = if (exactYoutubeKey.isNotBlank()) {
                async(Dispatchers.IO) {
                    val ytVerified = fetchYoutubeTrailerQualityOptions(exactYoutubeKey)
                    if (ytVerified.isNotEmpty()) {
                        youtubeLookupAttemptedCacheKeys.add(cacheKey)
                    }
                    ytVerified
                }
            } else {
                null
            }
            (imdbDeferred?.await() ?: emptyList()) to (ytDeferred?.await() ?: emptyList())
        }

        if (verifiedImdbOptions.isNotEmpty() || verifiedYtOptions.isNotEmpty()) {
            val mergedCandidates = mutableListOf<Pair<TrailerQualityOption, Long>>()
            for (opt in verifiedYtOptions) {
                val hasAudioBoost = if (!opt.audioUrl.isNullOrBlank()) 2_000_000_000L else 1_000_000_000L
                val priority = if (opt.heightPx > 0) hasAudioBoost + opt.heightPx else 150L
                mergedCandidates.add(opt to priority)
            }
            for (opt in verifiedImdbOptions) {
                val priority = if (opt.heightPx > 0) 500_000_000L + opt.heightPx else 100L
                mergedCandidates.add(opt to priority)
            }
            val verified = deduplicateAndSortQualityOptions(
                candidates = mergedCandidates,
                ensureMuxedFallback = true
            )
            if (verified.isNotEmpty()) {
                println("[TrailerResolver] Verified playable qualities for '$title': ${verified.map { it.label }}")
                resolvedTrailerQualityCache[cacheKey] = verified
                return@withContext verified
            }
        }

        // Fallback to any directStreamUrl already attached to this TrailerInfo if verified playable
        if (trailer.directStreamUrl.isNotBlank()) {
            val verifiedFallback = filterPlayableQualityOptions(listOf(inferDirectQualityOption(trailer.directStreamUrl)))
            if (verifiedFallback.isNotEmpty()) {
                println("[TrailerResolver] Verified playable qualities for '$title': ${verifiedFallback.map { it.label }}")
                resolvedTrailerQualityCache[cacheKey] = verifiedFallback
                return@withContext verifiedFallback
            }
        }

        emptyList()
    }

    private fun extractStudioTokens(officialStudios: List<String>): List<String> {
        val ignoredLegalSuffixes = setOf("corp", "corporation", "company", "limited", "incorporated", "group")
        return officialStudios
            .flatMap { studio ->
                studio.lowercase().split(Regex("[^a-z0-9]+"))
            }
            .map { it.trim() }
            .filter { it.length >= 4 && it !in ignoredLegalSuffixes }
            .distinct()
    }

    private fun verifyOfficialYoutubeOembed(
        youtubeKey: String,
        studioTokens: List<String>
    ): Boolean {
        val endpoint = "https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$youtubeKey&format=json"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2500
                readTimeout = 2500
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                )
            }
            if (conn.responseCode !in 200..299) return false
            val jsonText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val obj = JsonParser.parseString(jsonText).asJsonObject
            val videoTitle = obj.get("title")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val authorName = obj.get("author_name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (videoTitle.isNotBlank() && UNOFFICIAL_TRAILER_TITLE_REGEX.containsMatchIn(videoTitle)) {
                return false
            }
            if (authorName.isBlank()) return false
            val authorLower = authorName.lowercase()
            val matchesProductionCompany = studioTokens.any { token -> authorLower.contains(token) }
            val matchesKnownStudio = OFFICIAL_STUDIO_CHANNEL_REGEX.containsMatchIn(authorLower)
            matchesProductionCompany || matchesKnownStudio
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun extractAndVerifyOfficialTmdbTrailers(
        videosArr: JsonArray?,
        officialStudios: List<String>
    ): List<TrailerInfo> {
        if (videosArr == null || videosArr.size() == 0) return emptyList()
        val candidates = mutableListOf<Pair<Int, TrailerInfo>>()
        for (i in 0 until videosArr.size()) {
            val vObj = videosArr.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val site = vObj.get("site")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val key = vObj.get("key")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (!site.equals("YouTube", ignoreCase = true) || key.isBlank()) continue

            val official = vObj.get("official")?.takeIf { !it.isJsonNull }?.let {
                runCatching { it.asBoolean }.getOrDefault(false)
            } ?: false
            if (!official) continue

            val type = vObj.get("type")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val isTrailer = type.equals("Trailer", ignoreCase = true)
            val isTeaser = type.equals("Teaser", ignoreCase = true)
            if (!isTrailer && !isTeaser) continue

            val rawName = vObj.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (rawName.isNotBlank() && UNOFFICIAL_TRAILER_TITLE_REGEX.containsMatchIn(rawName)) {
                continue
            }

            val normalizedType = if (isTeaser) "Teaser" else "Trailer"
            val label = "Official $normalizedType"
            val priority = if (isTrailer) 2 else 1
            candidates.add(
                priority to TrailerInfo(
                    title = rawName.ifBlank { label },
                    youtubeKey = key,
                    thumbnailUrl = "https://i.ytimg.com/vi/$key/hqdefault.jpg",
                    typeLabel = label,
                    isOfficial = true
                )
            )
        }
        if (candidates.isEmpty()) return emptyList()

        val studioTokens = extractStudioTokens(officialStudios)
        val verified = coroutineScope {
            candidates.map { (priority, info) ->
                async(Dispatchers.IO) {
                    if (verifyOfficialYoutubeOembed(info.youtubeKey, studioTokens)) {
                        priority to info
                    } else {
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }

        return verified
            .sortedByDescending { it.first }
            .map { it.second }
    }

    private fun extractImdbNextDataTrailers(html: String): List<TrailerInfo> {
        return runCatching {
            val nextDataMatcher = Pattern.compile(
                "<script\\s+id=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>",
                Pattern.DOTALL
            ).matcher(html)
            if (!nextDataMatcher.find()) return emptyList()
            val root = JsonParser.parseString(nextDataMatcher.group(1)).asJsonObject
            val edges = root.getAsJsonObject("props")
                ?.getAsJsonObject("pageProps")
                ?.getAsJsonObject("aboveTheFoldData")
                ?.getAsJsonObject("primaryVideos")
                ?.getAsJsonArray("edges")
                ?: return emptyList()

            val results = mutableListOf<TrailerInfo>()
            for (i in 0 until edges.size()) {
                if (results.size >= 6) break
                val node = edges.get(i)?.takeIf { it.isJsonObject }?.asJsonObject
                    ?.get("node")?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val videoId = node.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (!videoId.startsWith("vi")) continue

                val contentTypeText = node.getAsJsonObject("contentType")
                    ?.getAsJsonObject("displayName")
                    ?.get("value")?.takeIf { !it.isJsonNull }?.asString?.trim()
                    ?: node.get("contentType")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()
                    ?: ""
                val isStrictTrailer = contentTypeText.equals("Trailer", ignoreCase = true)
                val isStrictTeaser = contentTypeText.equals("Teaser", ignoreCase = true)
                if (!isStrictTrailer && !isStrictTeaser) continue

                val rawTitle = node.getAsJsonObject("name")
                    ?.get("value")?.takeIf { !it.isJsonNull }?.asString?.trim()
                    ?.let { cleanHtml(it) }.orEmpty()
                if (rawTitle.isNotBlank() && UNOFFICIAL_TRAILER_TITLE_REGEX.containsMatchIn(rawTitle)) {
                    continue
                }

                val runtimeSecs = node.getAsJsonObject("runtime")
                    ?.get("value")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                    ?.let { runCatching { it.asLong }.getOrDefault(0L) } ?: 0L
                val durationFormatted = if (runtimeSecs > 0L) {
                    "%d:%02d".format(runtimeSecs / 60L, runtimeSecs % 60L)
                } else {
                    ""
                }
                val thumbUrl = node.getAsJsonObject("slate")
                    ?.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()

                val typeLabel = if (isStrictTeaser) "Teaser" else "Official Trailer"
                results.add(
                    TrailerInfo(
                        title = rawTitle.ifBlank { typeLabel },
                        durationFormatted = durationFormatted,
                        imdbVideoId = videoId,
                        thumbnailUrl = thumbUrl,
                        typeLabel = typeLabel,
                        isOfficial = true
                    )
                )
            }
            results
        }.getOrDefault(emptyList())
    }

    private fun deduplicateCollectedTrailers(candidates: List<TrailerInfo>): List<TrailerInfo> {
        if (candidates.isEmpty()) return emptyList()
        fun normalizeKeyTitle(raw: String): String =
            raw.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

        val merged = mutableListOf<TrailerInfo>()
        for (candidate in candidates) {
            if (!candidate.isAvailable) continue
            val candImdb = candidate.imdbVideoId.trim()
            val candYt = candidate.youtubeKey.trim()
            val candTitle = normalizeKeyTitle(candidate.title)
            val candDuration = candidate.durationFormatted.trim()

            val existingIndex = merged.indexOfFirst { existing ->
                (candImdb.isNotBlank() && existing.imdbVideoId.equals(candImdb, ignoreCase = true)) ||
                    (candYt.isNotBlank() && existing.youtubeKey.equals(candYt, ignoreCase = true)) ||
                    (candTitle.isNotBlank() && normalizeKeyTitle(existing.title) == candTitle) ||
                    (candDuration.isNotBlank() &&
                        existing.durationFormatted.trim() == candDuration &&
                        existing.typeLabel.equals(candidate.typeLabel, ignoreCase = true))
            }
            if (existingIndex >= 0) {
                val existing = merged[existingIndex]
                merged[existingIndex] = existing.copy(
                    title = existing.title.ifBlank { candidate.title },
                    durationFormatted = existing.durationFormatted.ifBlank { candDuration },
                    imdbVideoId = existing.imdbVideoId.ifBlank { candImdb },
                    directStreamUrl = existing.directStreamUrl.ifBlank { candidate.directStreamUrl },
                    youtubeKey = existing.youtubeKey.ifBlank { candYt },
                    thumbnailUrl = existing.thumbnailUrl.ifBlank { candidate.thumbnailUrl }
                )
            } else {
                merged.add(candidate)
            }
        }
        return merged
    }

    suspend fun resolvePlayableTrailerStream(
        trailer: TrailerInfo,
        title: String,
        year: String = "",
        isSeries: Boolean = false,
        forceRefresh: Boolean = false
    ): String? = resolveTrailerQualityStreams(
        trailer = trailer,
        title = title,
        year = year,
        isSeries = isSeries,
        forceRefresh = forceRefresh
    ).firstOrNull()?.streamUrl

    private fun inferDirectQualityOption(streamUrl: String): TrailerQualityOption {
        val isHls = streamUrl.contains(".m3u8", ignoreCase = true)
        return if (isHls) {
            TrailerQualityOption(label = "Auto", streamUrl = streamUrl, heightPx = 0)
        } else {
            val heightMatch = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE).find(streamUrl)
                ?.groupValues?.getOrNull(1)?.toIntOrNull()
            val (bucketHeight, label) = normalizeQualityBucket(heightMatch ?: 720, 0)
            TrailerQualityOption(label = label, streamUrl = streamUrl, heightPx = bucketHeight)
        }
    }

    private fun normalizeQualityBucket(height: Int, width: Int): Pair<Int, String> {
        return when {
            height >= 2160 || width >= 3840 -> 2160 to "2160p"
            height >= 1440 || width >= 2560 -> 1440 to "1440p"
            height >= 1080 || height >= 1000 || width >= 1900 -> 1080 to "1080p"
            height >= 720 || height >= 680 || width >= 1260 -> 720 to "720p"
            height >= 480 || height >= 440 || width >= 840 -> 480 to "480p"
            height >= 360 || height >= 320 || width >= 600 -> 360 to "360p"
            height > 0 -> height to "${height}p"
            else -> 0 to "Auto"
        }
    }

    private fun isSupportedVideoCodec(codecOrMime: String): Boolean {
        val lower = codecOrMime.lowercase()
        return lower.contains("avc1") ||
            lower.contains("av01") ||
            lower.contains("vp9") ||
            lower.contains("vp09") ||
            lower.contains("h264") ||
            lower.contains("hevc") ||
            lower.contains("hvc1") ||
            lower.contains("hev1")
    }

    private fun computeVideoQualityPriority(
        mime: String,
        codec: String,
        bitrate: Long,
        isMuxed: Boolean
    ): Long {
        val lower = "$mime $codec".lowercase()
        val safeBitrate = bitrate.coerceAtLeast(10_000L)
        val isAv1 = lower.contains("av01") || Regex("""\bav1\b""").containsMatchIn(lower)
        val isMp4OrH264OrHevc = !isAv1 && (
            lower.contains("avc1") ||
                lower.contains("h264") ||
                lower.contains("hevc") ||
                lower.contains("hvc1") ||
                lower.contains("hev1") ||
                lower.contains("video/mp4")
            )
        val isVp9 = !isAv1 && (lower.contains("vp9") || lower.contains("vp09"))

        val codecWeighted = when {
            isMp4OrH264OrHevc -> 2_000_000_000L + safeBitrate
            isVp9 -> 1_500_000_000L + safeBitrate
            else -> safeBitrate
        }
        return if (isMuxed) codecWeighted + 50_000L else codecWeighted
    }

    private fun computeAudioTier(mime: String, codec: String, format: String = "", itag: Int = 0): Int {
        val lower = "$mime $codec $format".lowercase()
        return when {
            lower.contains("audio/mp4") ||
                lower.contains("mp4a") ||
                lower.contains("m4a") ||
                itag in setOf(139, 140, 141) -> 2
            lower.contains("audio/webm") ||
                lower.contains("opus") ||
                itag in setOf(249, 250, 251) -> 1
            else -> 0
        }
    }

    private fun deduplicateAndSortQualityOptions(
        candidates: List<Pair<TrailerQualityOption, Long>>,
        ensureMuxedFallback: Boolean = false
    ): List<TrailerQualityOption> {
        if (candidates.isEmpty()) return emptyList()
        val bestByLabel = LinkedHashMap<String, Pair<TrailerQualityOption, Long>>()
        for ((option, priority) in candidates) {
            val existing = bestByLabel[option.label]
            if (existing == null || priority > existing.second) {
                bestByLabel[option.label] = option to priority
            }
        }
        if (ensureMuxedFallback && bestByLabel.values.none { it.first.audioUrl == null && it.first.heightPx > 0 }) {
            val fallbackMuxed = candidates
                .filter { it.first.audioUrl == null && it.first.heightPx > 0 }
                .sortedWith(compareBy<Pair<TrailerQualityOption, Long>> { it.first.heightPx }.thenByDescending { it.second })
                .firstOrNull()
            if (fallbackMuxed != null) {
                bestByLabel[fallbackMuxed.first.label] = fallbackMuxed
            }
        }
        return bestByLabel.values
            .map { it.first }
            .sortedByDescending { it.heightPx }
    }

    private data class ImdbGraphqlVideoResult(
        val videoId: String,
        val title: String,
        val durationFormatted: String,
        val playbackUrl: String,
        val thumbnailUrl: String = "",
        val typeLabel: String = "Official Trailer"
    )

    private fun executeImdbGraphqlQuery(query: String, variables: JsonObject): JsonObject? {
        var conn: HttpURLConnection? = null
        return try {
            val payload = JsonObject().apply {
                addProperty("query", query)
                add("variables", variables)
            }.toString()
            conn = (URI("https://caching.graphql.imdb.com/").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 4500
                readTimeout = 5000
                instanceFollowRedirects = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-imdb-client-name", "imdb-web-next")
                setRequestProperty("Accept", "application/json")
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                )
            }
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            val jsonText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JsonParser.parseString(jsonText).asJsonObject.getAsJsonObject("data")
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun fetchImdbPrimaryVideosViaGraphql(imdbId: String): List<ImdbGraphqlVideoResult> {
        val query = """
            query PrimaryVideos(${'$'}id: ID!) {
              title(id: ${'$'}id) {
                primaryVideos(first: 8) {
                  edges {
                    node {
                      id
                      name {
                        value
                      }
                      contentType {
                        displayName {
                          value
                        }
                      }
                      thumbnail {
                        url
                      }
                      runtime {
                        value
                      }
                      playbackURLs {
                        displayName {
                          value
                        }
                        videoMimeType
                        videoDefinition
                        url
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val variables = JsonObject().apply { addProperty("id", imdbId) }
        val data = executeImdbGraphqlQuery(query, variables) ?: return emptyList()
        return runCatching {
            val edges = data.getAsJsonObject("title")
                ?.getAsJsonObject("primaryVideos")
                ?.getAsJsonArray("edges")
                ?: return@runCatching emptyList()

            val scored = mutableListOf<Pair<Int, ImdbGraphqlVideoResult>>()

            for (i in 0 until edges.size()) {
                val node = edges.get(i)?.takeIf { it.isJsonObject }?.asJsonObject
                    ?.get("node")?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val videoId = node.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (!videoId.startsWith("vi")) continue

                val videoTitle = node.get("name")?.takeIf { it.isJsonObject }?.asJsonObject
                    ?.get("value")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                val contentTypeText = node.get("contentType")?.takeIf { it.isJsonObject }?.asJsonObject
                    ?.get("displayName")?.takeIf { it.isJsonObject }?.asJsonObject
                    ?.get("value")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()

                val isStrictTrailer = contentTypeText.equals("Trailer", ignoreCase = true)
                val isStrictTeaser = contentTypeText.equals("Teaser", ignoreCase = true)
                if (!isStrictTrailer && !isStrictTeaser) {
                    continue
                }
                if (videoTitle.isNotBlank() && UNOFFICIAL_TRAILER_TITLE_REGEX.containsMatchIn(videoTitle)) {
                    continue
                }

                val runtimeSecs = node.get("runtime")?.takeIf { it.isJsonObject }?.asJsonObject
                    ?.get("value")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                        runCatching { it.asLong }.getOrDefault(0L)
                    } ?: 0L
                val durationFormatted = if (runtimeSecs > 0L) {
                    "%d:%02d".format(runtimeSecs / 60L, runtimeSecs % 60L)
                } else {
                    ""
                }

                val thumbnailUrl = node.get("thumbnail")?.takeIf { it.isJsonObject }?.asJsonObject
                    ?.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()

                val playbackArr = node.get("playbackURLs")?.takeIf { it.isJsonArray }?.asJsonArray
                val playbackUrl = if (playbackArr != null) {
                    selectBestImdbPlaybackUrl(listOf(playbackArr)).orEmpty()
                } else {
                    ""
                }

                val typeLabel = if (isStrictTeaser) "Teaser" else "Official Trailer"

                var score = 0
                if (playbackUrl.isNotBlank()) score += 50
                if (isStrictTrailer) score += 30
                if (videoTitle.contains("official", ignoreCase = true)) score += 10
                if (isStrictTeaser) score -= 5
                score -= i

                scored.add(
                    score to ImdbGraphqlVideoResult(
                        videoId = videoId,
                        title = videoTitle,
                        durationFormatted = durationFormatted,
                        playbackUrl = playbackUrl,
                        thumbnailUrl = thumbnailUrl,
                        typeLabel = typeLabel
                    )
                )
            }
            scored.sortedByDescending { it.first }.map { it.second }.take(6)
        }.getOrDefault(emptyList())
    }

    private fun fetchImdbVideoPlaybackArraysViaGraphql(imdbVideoId: String): List<JsonArray> {
        val query = """
            query VideoPlayback(${'$'}id: ID!) {
              video(id: ${'$'}id) {
                id
                playbackURLs {
                  displayName {
                    value
                  }
                  videoMimeType
                  videoDefinition
                  url
                }
              }
            }
        """.trimIndent()
        val variables = JsonObject().apply { addProperty("id", imdbVideoId) }
        val data = executeImdbGraphqlQuery(query, variables) ?: return emptyList()
        val playbackArr = data.getAsJsonObject("video")
            ?.get("playbackURLs")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: return emptyList()
        return listOf(playbackArr)
    }

    private fun collectImdbPlaybackQualityOptions(playbackArrays: List<JsonArray>): List<TrailerQualityOption> {
        val candidates = mutableListOf<Pair<TrailerQualityOption, Long>>()
        for (arr in playbackArrays) {
            for (i in 0 until arr.size()) {
                val obj = arr.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val url = obj.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (!url.startsWith("https://", ignoreCase = true)) continue
                val mime = obj.get("videoMimeType")?.takeIf { !it.isJsonNull }?.asString?.trim()?.uppercase().orEmpty()
                val def = obj.get("displayName")?.takeIf { !it.isJsonNull }?.asJsonObject
                    ?.get("value")?.takeIf { !it.isJsonNull }?.asString?.trim()?.uppercase()
                    ?: obj.get("videoDefinition")?.takeIf { !it.isJsonNull }?.asString?.trim()?.uppercase().orEmpty()

                val isMp4 = mime == "MP4" || mime.contains("MP4")
                val isHls = mime.contains("M3U8") || mime.contains("HLS") || url.contains(".m3u8", ignoreCase = true)
                when {
                    isMp4 && def.contains("1080") ->
                        candidates.add(TrailerQualityOption("1080p", url, 1080) to 1000L)
                    isMp4 && def.contains("720") ->
                        candidates.add(TrailerQualityOption("720p", url, 720) to 900L)
                    isMp4 && (def.contains("480") || def.contains("SD")) ->
                        candidates.add(TrailerQualityOption("480p", url, 480) to 800L)
                    isMp4 && def.contains("360") ->
                        candidates.add(TrailerQualityOption("360p", url, 360) to 700L)
                    isMp4 && !def.contains("AUTO") ->
                        candidates.add(TrailerQualityOption("720p", url, 720) to 650L)
                    isHls ->
                        candidates.add(TrailerQualityOption("Auto", url, 0) to 500L)
                    isMp4 ->
                        candidates.add(TrailerQualityOption("Auto", url, 0) to 400L)
                }
            }
        }
        return deduplicateAndSortQualityOptions(candidates)
    }

    private fun selectBestImdbPlaybackUrl(playbackArrays: List<JsonArray>): String? {
        return collectImdbPlaybackQualityOptions(playbackArrays).firstOrNull()?.streamUrl
    }

    private suspend fun fetchImdbDirectTrailerStreams(imdbVideoId: String): List<TrailerQualityOption> {
        val allPlaybackArrays = mutableListOf<JsonArray>()
        val gqlArrays = fetchImdbVideoPlaybackArraysViaGraphql(imdbVideoId)
        allPlaybackArrays.addAll(gqlArrays)

        val gqlOptions = if (gqlArrays.isNotEmpty()) {
            collectImdbPlaybackQualityOptions(gqlArrays)
        } else {
            emptyList()
        }

        if (gqlOptions.none { it.heightPx >= 1080 }) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URI("https://www.imdb.com/video/$imdbVideoId/").toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4500
                    readTimeout = 5000
                    instanceFollowRedirects = true
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                    )
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                }
                if (conn.responseCode in 200..299) {
                    val html = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val nextDataMatcher = Pattern.compile(
                        "<script\\s+id=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>",
                        Pattern.DOTALL
                    ).matcher(html)
                    if (nextDataMatcher.find()) {
                        val root = JsonParser.parseString(nextDataMatcher.group(1))
                        collectJsonArraysByKey(root, "playbackURLs", allPlaybackArrays)
                    }
                }
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }

        val combined = collectImdbPlaybackQualityOptions(allPlaybackArrays)
        return filterPlayableQualityOptions(combined)
    }

    private fun collectJsonArraysByKey(
        element: com.google.gson.JsonElement?,
        targetKey: String,
        out: MutableList<JsonArray>
    ) {
        if (element == null || element.isJsonNull) return
        when {
            element.isJsonObject -> {
                val obj = element.asJsonObject
                for ((key, value) in obj.entrySet()) {
                    if (key == targetKey && value.isJsonArray) {
                        out.add(value.asJsonArray)
                    } else {
                        collectJsonArraysByKey(value, targetKey, out)
                    }
                }
            }
            element.isJsonArray -> {
                element.asJsonArray.forEach { child ->
                    collectJsonArraysByKey(child, targetKey, out)
                }
            }
        }
    }

    private fun normalizeItunesTokens(text: String): Set<String> {
        return text.lowercase()
            .replace(Regex("[^\\p{L}\\p{N}\\s]+"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .toSet()
    }

    private fun computeTokenOverlap(query: String, candidate: String): Double {
        val qTokens = normalizeItunesTokens(query)
        val cTokens = normalizeItunesTokens(candidate)
        if (qTokens.isEmpty() || cTokens.isEmpty()) return 0.0
        val intersection = qTokens.count { it in cTokens }
        return intersection.toDouble() / maxOf(qTokens.size, cTokens.size).toDouble()
    }

    private fun fetchItunesMoviePreviewUrl(title: String, year: String): String? {
        val baseTitle = normalizeTitleAndYearForPoster(title, year).first.ifBlank { title.trim() }
        val clean = baseTitle
            .replace(Regex("[^\\p{L}\\p{N}\\s]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (clean.isBlank()) return null
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val jsonText = executeBulletproofHttpGet("https://itunes.apple.com/search?term=$encoded&entity=movie&limit=8")
            ?: return null
        val targetYearInt = year.trim().toIntOrNull()
        return runCatching {
            val results = JsonParser.parseString(jsonText).asJsonObject.getAsJsonArray("results") ?: return null
            var bestUrl: String? = null
            var bestScore = Int.MIN_VALUE
            for (i in 0 until results.size()) {
                val item = results.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val preview = item.get("previewUrl")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (!preview.startsWith("https://", ignoreCase = true)) continue
                val trackName = item.get("trackName")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                val overlap = computeTokenOverlap(clean, trackName)
                if (overlap < 0.6) continue

                val relYear = item.get("releaseDate")?.takeIf { !it.isJsonNull }?.asString?.take(4).orEmpty()
                val relYearInt = relYear.toIntOrNull()
                if (targetYearInt != null && relYearInt != null && kotlin.math.abs(relYearInt - targetYearInt) > 1) {
                    continue
                }

                var score = (overlap * 100.0).toInt()
                if (targetYearInt != null && relYearInt != null) {
                    score += if (relYearInt == targetYearInt) 40 else 10
                }
                score -= i
                if (score > bestScore) {
                    bestScore = score
                    bestUrl = preview
                }
            }
            bestUrl
        }.getOrNull()
    }

    private fun fetchYoutubeVisitorData(youtubeKey: String): String? {
        val now = System.currentTimeMillis()
        val cached = cachedYoutubeVisitorData
        if (!cached.isNullOrBlank() && (now - cachedYoutubeVisitorDataTimestampMs) < YOUTUBE_VISITOR_DATA_TTL_MS) {
            return cached
        }

        val chromeUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        val visitorRegex = Regex(""""visitorData"\s*:\s*"([^"]+)"""")

        fun fetchText(endpoint: String): String? {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4000
                    readTimeout = 4000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", chromeUa)
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                }
                if (conn.responseCode in 200..299) {
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            } finally {
                conn?.disconnect()
            }
        }

        fun cacheAndReturn(token: String): String {
            cachedYoutubeVisitorData = token
            cachedYoutubeVisitorDataTimestampMs = System.currentTimeMillis()
            return token
        }

        val swData = fetchText("https://www.youtube.com/sw.js_data")
        if (!swData.isNullOrBlank()) {
            visitorRegex.find(swData)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let {
                return cacheAndReturn(it)
            }
            Regex(""""(Cg[A-Za-z0-9_%-]{10,})"""").find(swData)
                ?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let {
                    return cacheAndReturn(it)
                }
        }

        val embedHtml = fetchText("https://www.youtube.com/embed/$youtubeKey")
        if (!embedHtml.isNullOrBlank()) {
            visitorRegex.find(embedHtml)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let {
                return cacheAndReturn(it)
            }
        }

        return null
    }

    private fun isStreamUrlPlayable(url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        val chromeUserAgent =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        var currentUrl = trimmed
        var redirectCount = 0

        while (redirectCount <= 5) {
            val isGooglevideo = currentUrl.contains("googlevideo.com", ignoreCase = true)
            val isHls = currentUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true) ||
                currentUrl.substringBefore('?').endsWith(".m3u", ignoreCase = true)
            var conn: HttpURLConnection? = null
            try {
                conn = (URI(currentUrl).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 3000
                    readTimeout = 3000
                    instanceFollowRedirects = false
                    if (isGooglevideo) {
                        when {
                            currentUrl.contains("c=ANDROID_VR", ignoreCase = true) -> {
                                setRequestProperty(
                                    "User-Agent",
                                    "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
                                )
                            }
                            currentUrl.contains("c=IOS", ignoreCase = true) -> {
                                setRequestProperty(
                                    "User-Agent",
                                    "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_1 like Mac OS X)"
                                )
                            }
                            currentUrl.contains("c=ANDROID", ignoreCase = true) -> {
                                setRequestProperty(
                                    "User-Agent",
                                    "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
                                )
                            }
                            else -> {
                                setRequestProperty("User-Agent", chromeUserAgent)
                                setRequestProperty("Referer", "https://www.youtube.com/")
                                setRequestProperty("Origin", "https://www.youtube.com")
                            }
                        }
                    } else {
                        setRequestProperty("User-Agent", chromeUserAgent)
                    }
                    if (!isHls) {
                        setRequestProperty("Range", "bytes=0-1")
                    }
                    setRequestProperty("Accept", "*/*")
                    setRequestProperty("Accept-Encoding", "identity")
                }

                val status = conn.responseCode
                if (status in listOf(301, 302, 303, 307, 308) && redirectCount < 5) {
                    val location = conn.getHeaderField("Location")
                    if (!location.isNullOrBlank()) {
                        currentUrl = runCatching { URI(currentUrl).resolve(location).toString() }
                            .getOrDefault(location)
                        redirectCount++
                        continue
                    }
                    return false
                }

                if (isHls) {
                    if (status !in 200..299) return false
                    val buf = ByteArray(16)
                    val readCount = conn.inputStream.use { it.read(buf) }
                    return readCount > 0
                } else {
                    if (status !in listOf(200, 206)) return false
                    val buf = ByteArray(2)
                    val readCount = conn.inputStream.use { it.read(buf) }
                    return readCount > 0
                }
            } catch (_: Exception) {
                return false
            } finally {
                conn?.disconnect()
            }
        }
        return false
    }

    private suspend fun filterPlayableQualityOptions(
        options: List<TrailerQualityOption>
    ): List<TrailerQualityOption> {
        if (options.isEmpty()) return emptyList()
        val distinctUrls = buildSet {
            for (opt in options) {
                if (opt.streamUrl.isNotBlank()) add(opt.streamUrl)
                if (!opt.audioUrl.isNullOrBlank()) add(opt.audioUrl)
            }
        }
        val probeResults = coroutineScope {
            distinctUrls.map { url ->
                async(Dispatchers.IO) {
                    url to isStreamUrlPlayable(url)
                }
            }.awaitAll().toMap()
        }
        return options.filter { opt ->
            val videoOk = probeResults[opt.streamUrl] == true
            val audioOk = opt.audioUrl.isNullOrBlank() || probeResults[opt.audioUrl] == true
            videoOk && audioOk
        }
    }

    private suspend fun fetchYoutubeTrailerQualityOptions(youtubeKey: String): List<TrailerQualityOption> {
        // Tier 2 — Piped Server-Proxied Streams
        val pipedVerified = queryPipedQualityOptions(youtubeKey)
        if (pipedVerified.isNotEmpty()) return pipedVerified

        // Tier 3 — Invidious Server-Proxied Streams (local=true)
        val invidiousVerified = queryInvidiousLocalQualityOptions(youtubeKey)
        if (invidiousVerified.isNotEmpty()) return invidiousVerified

        // Tier 4 — YouTube InnerTube (with visitorData & X-Goog-Visitor-Id), probed for non-403 playback
        val visitorData = fetchYoutubeVisitorData(youtubeKey).orEmpty()
        val clients = listOf(
            "ANDROID_VR" to "1.61.48",
            "IOS" to "20.10.4",
            "ANDROID" to "20.10.38",
            "TVHTML5_SIMPLY_EMBEDDED_PLAYER" to "2.0"
        )
        var bestVerified: List<TrailerQualityOption> = emptyList()
        var bestMaxHeight = -1
        for ((clientName, clientVersion) in clients) {
            val rawOptions = queryYoutubeInnerTubeQualityOptions(
                youtubeKey = youtubeKey,
                clientName = clientName,
                clientVersion = clientVersion,
                visitorData = visitorData
            )
            val verified = filterPlayableQualityOptions(rawOptions)
            if (verified.isNotEmpty()) {
                val maxHeight = verified.maxOfOrNull { it.heightPx } ?: 0
                if (bestVerified.isEmpty() ||
                    maxHeight > bestMaxHeight ||
                    (maxHeight == bestMaxHeight && verified.size > bestVerified.size)
                ) {
                    bestVerified = verified
                    bestMaxHeight = maxHeight
                }
                if (maxHeight >= 1440) {
                    return bestVerified
                }
            }
        }
        if (bestVerified.isNotEmpty()) return bestVerified

        // Tier 5 — Local yt-dlp Fallback (if installed on Windows PATH or %LOCALAPPDATA%)
        return resolveYoutubeViaYtDlp(youtubeKey)
    }

    private fun queryYoutubeInnerTubeQualityOptions(
        youtubeKey: String,
        clientName: String,
        clientVersion: String,
        visitorData: String
    ): List<TrailerQualityOption> {
        var conn: HttpURLConnection? = null
        return try {
            val clientObj = JsonObject().apply {
                addProperty("clientName", clientName)
                addProperty("clientVersion", clientVersion)
                addProperty("hl", "en")
                addProperty("gl", "US")
                if (visitorData.isNotBlank()) {
                    addProperty("visitorData", visitorData)
                }
                when (clientName) {
                    "IOS" -> {
                        addProperty("deviceMake", "Apple")
                        addProperty("deviceModel", "iPhone16,2")
                        addProperty("osName", "iPhone")
                        addProperty("osVersion", "18.3.1")
                    }
                    "ANDROID_VR" -> {
                        addProperty("deviceMake", "Oculus")
                        addProperty("deviceModel", "Quest 3")
                        addProperty("osName", "Android")
                        addProperty("osVersion", "12L")
                        addProperty("androidSdkVersion", 32)
                    }
                    "ANDROID" -> {
                        addProperty("osName", "Android")
                        addProperty("osVersion", "14")
                        addProperty("androidSdkVersion", 34)
                    }
                }
            }

            val contextObj = JsonObject().apply {
                add("client", clientObj)
                if (clientName == "TVHTML5_SIMPLY_EMBEDDED_PLAYER") {
                    add(
                        "thirdParty",
                        JsonObject().apply {
                            addProperty("embedUrl", "https://www.imdb.com/")
                        }
                    )
                }
            }

            val payload = JsonObject().apply {
                addProperty("videoId", youtubeKey)
                add("context", contextObj)
            }.toString()

            val (userAgent, xClientName) = when (clientName) {
                "IOS" -> "com.google.ios.youtube/$clientVersion (iPhone16,2; U; CPU iOS 18_3_1 like Mac OS X)" to "5"
                "ANDROID_VR" -> "com.google.android.apps.youtube.vr.oculus/$clientVersion (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip" to "28"
                "ANDROID" -> "com.google.android.youtube/$clientVersion (Linux; U; Android 14) gzip" to "3"
                else -> "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36" to "85"
            }

            conn = (URI("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 4000
                readTimeout = 4500
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("X-YouTube-Client-Name", xClientName)
                setRequestProperty("X-YouTube-Client-Version", clientVersion)
                if (visitorData.isNotBlank()) {
                    setRequestProperty("X-Goog-Visitor-Id", visitorData)
                }
                if (clientName == "TVHTML5_SIMPLY_EMBEDDED_PLAYER") {
                    setRequestProperty("Origin", "https://www.youtube.com")
                    setRequestProperty("Referer", "https://www.imdb.com/")
                }
            }
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val responseCode = conn.responseCode
            if (responseCode !in 200..299) {
                println("[TrailerResolver] InnerTube ($clientName) for $youtubeKey -> HTTP $responseCode")
                return emptyList()
            }
            val jsonText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val rootObj = JsonParser.parseString(jsonText).asJsonObject
            val playabilityStatus = rootObj.getAsJsonObject("playabilityStatus")
                ?.get("status")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                .ifBlank { "UNKNOWN" }
            val streamingData = rootObj.getAsJsonObject("streamingData")
            val hls = streamingData?.get("hlsManifestUrl")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                .takeIf { it.startsWith("https://", ignoreCase = true) }.orEmpty()
            val formats = streamingData?.getAsJsonArray("formats")
            val adaptiveFormats = streamingData?.getAsJsonArray("adaptiveFormats")
            println(
                "[TrailerResolver] InnerTube ($clientName) for $youtubeKey -> " +
                    "status=$playabilityStatus, adaptive=${adaptiveFormats?.size() ?: 0}, " +
                    "formats=${formats?.size() ?: 0}, hls=${hls.isNotBlank()}"
            )
            if (streamingData == null) return emptyList()

            val candidates = mutableListOf<Pair<TrailerQualityOption, Long>>()

            if (hls.isNotBlank()) {
                candidates.add(TrailerQualityOption(label = "Auto", streamUrl = hls, heightPx = 0) to 1L)
            }

            if (formats != null) {
                for (i in 0 until formats.size()) {
                    val f = formats.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val mime = f.get("mimeType")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    val url = f.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    if (!mime.contains("video/mp4", ignoreCase = true) || !url.startsWith("https://", ignoreCase = true)) {
                        continue
                    }
                    val height = f.get("height")?.takeIf { !it.isJsonNull }?.let {
                        runCatching { it.asInt }.getOrDefault(0)
                    } ?: 0
                    val width = f.get("width")?.takeIf { !it.isJsonNull }?.let {
                        runCatching { it.asInt }.getOrDefault(0)
                    } ?: 0
                    val qualityLabelVal = f.get("qualityLabel")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    val labeledHeight = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE)
                        .find(qualityLabelVal)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    val (bucketHeight, label) = normalizeQualityBucket(labeledHeight ?: height, width)
                    if (bucketHeight < 360) continue
                    val bitrate = f.get("bitrate")?.takeIf { !it.isJsonNull }?.let {
                        runCatching { it.asLong }.getOrDefault(0L)
                    } ?: 0L
                    candidates.add(
                        TrailerQualityOption(label = label, streamUrl = url, heightPx = bucketHeight) to
                            computeVideoQualityPriority(mime = mime, codec = mime, bitrate = bitrate, isMuxed = true)
                    )
                }
            }

            if (adaptiveFormats != null) {
                var bestAudioUrl: String? = null
                var bestAudioIsDefault = false
                var bestAudioTier = -1
                var bestAudioBitrate = -1L

                for (i in 0 until adaptiveFormats.size()) {
                    val f = adaptiveFormats.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val mime = f.get("mimeType")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    if (!mime.contains("audio/", ignoreCase = true)) continue
                    val url = f.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    if (!url.startsWith("https://", ignoreCase = true)) continue
                    val itag = f.get("itag")?.takeIf { !it.isJsonNull }?.let {
                        runCatching { it.asInt }.getOrDefault(0)
                    } ?: 0
                    val bitrate = (f.get("bitrate") ?: f.get("averageBitrate"))
                        ?.takeIf { !it.isJsonNull }
                        ?.let { runCatching { it.asLong }.getOrDefault(0L) } ?: 0L
                    val audioTrackObj = f.get("audioTrack")?.takeIf { it.isJsonObject }?.asJsonObject
                    val isDefaultAudio = audioTrackObj == null ||
                        audioTrackObj.get("audioIsDefault")?.takeIf { !it.isJsonNull }?.let {
                            runCatching { it.asBoolean }.getOrDefault(true)
                        } != false
                    val tier = computeAudioTier(mime = mime, codec = mime, itag = itag)
                    if (tier == 0 && bestAudioTier > 0) continue

                    val isBetter = bestAudioUrl == null ||
                        (isDefaultAudio && !bestAudioIsDefault) ||
                        (isDefaultAudio == bestAudioIsDefault && (tier > bestAudioTier || (tier == bestAudioTier && bitrate > bestAudioBitrate)))
                    if (isBetter) {
                        bestAudioUrl = url
                        bestAudioIsDefault = isDefaultAudio
                        bestAudioTier = tier
                        bestAudioBitrate = bitrate
                    }
                }

                if (!bestAudioUrl.isNullOrBlank()) {
                    for (i in 0 until adaptiveFormats.size()) {
                        val f = adaptiveFormats.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                        val mime = f.get("mimeType")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        if (!mime.contains("video/", ignoreCase = true)) continue
                        val url = f.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                        if (!url.startsWith("https://", ignoreCase = true)) continue
                        if (!isSupportedVideoCodec(mime)) continue

                        val height = f.get("height")?.takeIf { !it.isJsonNull }?.let {
                            runCatching { it.asInt }.getOrDefault(0)
                        } ?: 0
                        val width = f.get("width")?.takeIf { !it.isJsonNull }?.let {
                            runCatching { it.asInt }.getOrDefault(0)
                        } ?: 0
                        val qualityLabelVal = f.get("qualityLabel")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val labeledHeight = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE)
                            .find(qualityLabelVal)?.groupValues?.getOrNull(1)?.toIntOrNull()
                        val (bucketHeight, label) = normalizeQualityBucket(labeledHeight ?: height, width)
                        if (bucketHeight < 360) continue

                        val bitrate = (f.get("bitrate") ?: f.get("averageBitrate"))
                            ?.takeIf { !it.isJsonNull }
                            ?.let { runCatching { it.asLong }.getOrDefault(0L) } ?: 0L
                        candidates.add(
                            TrailerQualityOption(
                                label = label,
                                streamUrl = url,
                                heightPx = bucketHeight,
                                audioUrl = bestAudioUrl
                            ) to computeVideoQualityPriority(mime = mime, codec = mime, bitrate = bitrate, isMuxed = false)
                        )
                    }
                }
            }

            deduplicateAndSortQualityOptions(candidates, ensureMuxedFallback = true)
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun queryPipedQualityOptions(youtubeKey: String): List<TrailerQualityOption> {
        val endpoints = listOf(
            "https://pipedapi.kavin.rocks/streams/$youtubeKey",
            "https://pipedapi.adminforge.de/streams/$youtubeKey",
            "https://api.piped.private.coffee/streams/$youtubeKey",
            "https://pipedapi.moomoo.me/streams/$youtubeKey"
        )

        for (endpoint in endpoints) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4000
                    readTimeout = 4000
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                    )
                }
                if (conn.responseCode !in 200..299) continue
                val jsonText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = JsonParser.parseString(jsonText).asJsonObject
                val candidates = mutableListOf<Pair<TrailerQualityOption, Long>>()

                val hls = root.get("hls")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (hls.startsWith("https://", ignoreCase = true)) {
                    candidates.add(TrailerQualityOption(label = "Auto", streamUrl = hls, heightPx = 0) to 1L)
                }

                val audioStreams = root.getAsJsonArray("audioStreams")
                var bestAudioUrl: String? = null
                var bestAudioTier = -1
                var bestAudioBitrate = -1L
                if (audioStreams != null) {
                    for (i in 0 until audioStreams.size()) {
                        val s = audioStreams.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                        val url = s.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                        if (!url.startsWith("https://", ignoreCase = true)) continue
                        val mime = s.get("mimeType")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val format = s.get("format")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val codec = s.get("codec")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val itag = s.get("itag")?.takeIf { !it.isJsonNull }?.let {
                            runCatching { it.asInt }.getOrDefault(0)
                        } ?: 0
                        val bitrate = s.get("bitrate")?.takeIf { !it.isJsonNull }?.let {
                            runCatching { it.asLong }.getOrDefault(0L)
                        } ?: 0L
                        val tier = computeAudioTier(mime = mime, codec = codec, format = format, itag = itag)
                        if (bestAudioUrl == null || tier > bestAudioTier || (tier == bestAudioTier && bitrate > bestAudioBitrate)) {
                            bestAudioUrl = url
                            bestAudioTier = tier
                            bestAudioBitrate = bitrate
                        }
                    }
                }

                val videoStreams = root.getAsJsonArray("videoStreams")
                if (videoStreams != null) {
                    for (i in 0 until videoStreams.size()) {
                        val s = videoStreams.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                        val videoOnly = s.get("videoOnly")?.takeIf { !it.isJsonNull }?.let {
                            runCatching { it.asBoolean }.getOrDefault(true)
                        } ?: true
                        val url = s.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                        if (!url.startsWith("https://", ignoreCase = true)) continue
                        val mime = s.get("mimeType")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val format = s.get("format")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val codec = s.get("codec")?.takeIf { !it.isJsonNull }?.asString.orEmpty()

                        val width = s.get("width")?.takeIf { !it.isJsonNull }?.let {
                            runCatching { it.asInt }.getOrDefault(0)
                        } ?: 0
                        val height = s.get("height")?.takeIf { !it.isJsonNull }?.let {
                            runCatching { it.asInt }.getOrDefault(0)
                        } ?: 0
                        val qualityNum = Regex("(\\d{3,4})").find(
                            s.get("quality")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        )?.groupValues?.get(1)?.toIntOrNull()
                        val (bucketHeight, label) = normalizeQualityBucket(qualityNum ?: height, width)
                        if (bucketHeight < 360) continue

                        val bitrate = s.get("bitrate")?.takeIf { !it.isJsonNull }?.let {
                            runCatching { it.asLong }.getOrDefault(0L)
                        } ?: 0L

                        if (videoOnly) {
                            if (bestAudioUrl.isNullOrBlank()) continue
                            if (!isSupportedVideoCodec("$mime $codec")) continue
                            candidates.add(
                                TrailerQualityOption(
                                    label = label,
                                    streamUrl = url,
                                    heightPx = bucketHeight,
                                    audioUrl = bestAudioUrl
                                ) to computeVideoQualityPriority(mime = mime, codec = codec, bitrate = bitrate, isMuxed = false)
                            )
                        } else {
                            val isMp4 = mime.contains("mp4", ignoreCase = true) || format.contains("MPEG_4", ignoreCase = true)
                            if (mime.isNotBlank() && !isMp4) continue
                            candidates.add(
                                TrailerQualityOption(label = label, streamUrl = url, heightPx = bucketHeight) to
                                    computeVideoQualityPriority(mime = mime, codec = codec, bitrate = bitrate, isMuxed = true)
                            )
                        }
                    }
                }

                val sorted = deduplicateAndSortQualityOptions(candidates, ensureMuxedFallback = true)
                val verified = filterPlayableQualityOptions(sorted)
                if (verified.isNotEmpty()) return verified
            } catch (_: Exception) {
                // Try next Piped instance
            } finally {
                conn?.disconnect()
            }
        }
        return emptyList()
    }

    private suspend fun queryInvidiousLocalQualityOptions(youtubeKey: String): List<TrailerQualityOption> {
        val endpoints = listOf(
            "https://inv.nadeko.net/api/v1/videos/$youtubeKey",
            "https://yt.artemislena.eu/api/v1/videos/$youtubeKey",
            "https://invidious.nerdvpn.de/api/v1/videos/$youtubeKey",
            "https://invidious.jing.rocks/api/v1/videos/$youtubeKey"
        )

        fun resolveItag(obj: JsonObject): String {
            val directItag = obj.get("itag")?.takeIf { !it.isJsonNull }?.let { el ->
                runCatching { if (el.isJsonPrimitive) el.asString.trim() else "" }.getOrDefault("")
            }.orEmpty()
            if (directItag.isNotBlank() && directItag.all(Char::isDigit)) return directItag
            val rawUrl = obj.get("url")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            return Regex("""[?&]itag=(\d+)""").find(rawUrl)?.groupValues?.getOrNull(1).orEmpty()
        }

        for (endpoint in endpoints) {
            var conn: HttpURLConnection? = null
            try {
                val parsedEndpoint = URI(endpoint)
                val instanceBase = "${parsedEndpoint.scheme}://${parsedEndpoint.authority}"
                conn = (parsedEndpoint.toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4000
                    readTimeout = 4000
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                    )
                }
                if (conn.responseCode !in 200..299) continue
                val jsonText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = JsonParser.parseString(jsonText).asJsonObject
                val candidates = mutableListOf<Pair<TrailerQualityOption, Long>>()

                val hlsUrl = root.get("hlsUrl")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (hlsUrl.startsWith("https://", ignoreCase = true)) {
                    candidates.add(TrailerQualityOption(label = "Auto", streamUrl = hlsUrl, heightPx = 0) to 1L)
                }

                val formatStreams = root.getAsJsonArray("formatStreams")
                if (formatStreams != null) {
                    for (i in 0 until formatStreams.size()) {
                        val s = formatStreams.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                        val type = s.get("type")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val container = s.get("container")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        if (!type.contains("video/mp4", ignoreCase = true) && !container.equals("mp4", ignoreCase = true)) {
                            continue
                        }
                        val itag = resolveItag(s)
                        val proxiedUrl = if (itag.isNotBlank()) {
                            "$instanceBase/latest_version?id=$youtubeKey&itag=$itag&local=true"
                        } else {
                            s.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                .takeIf { it.startsWith("https://", ignoreCase = true) }.orEmpty()
                        }
                        if (proxiedUrl.isBlank()) continue
                        val bitrate = s.get("bitrate")?.takeIf { !it.isJsonNull }?.let {
                            runCatching { it.asString.toLongOrNull() ?: it.asLong }.getOrDefault(0L)
                        } ?: 0L
                        val resText = s.get("resolution")?.takeIf { !it.isJsonNull }?.asString
                            ?: s.get("qualityLabel")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val qualityNum = Regex("(\\d{3,4})").find(resText)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        val (bucketHeight, label) = normalizeQualityBucket(qualityNum, 0)
                        if (bucketHeight < 360) continue
                        candidates.add(
                            TrailerQualityOption(label = label, streamUrl = proxiedUrl, heightPx = bucketHeight) to
                                computeVideoQualityPriority(mime = type, codec = container, bitrate = bitrate, isMuxed = true)
                        )
                    }
                }

                val adaptiveFormats = root.getAsJsonArray("adaptiveFormats")
                if (adaptiveFormats != null) {
                    var bestAudioUrl: String? = null
                    var bestAudioTier = -1
                    var bestAudioBitrate = -1L
                    for (i in 0 until adaptiveFormats.size()) {
                        val s = adaptiveFormats.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                        val type = s.get("type")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val encoding = s.get("encoding")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val container = s.get("container")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        if (!type.contains("audio/", ignoreCase = true) &&
                            !encoding.equals("aac", ignoreCase = true) &&
                            !encoding.equals("opus", ignoreCase = true)
                        ) continue
                        val itagStr = resolveItag(s)
                        val proxiedAudio = if (itagStr.isNotBlank()) {
                            "$instanceBase/latest_version?id=$youtubeKey&itag=$itagStr&local=true"
                        } else {
                            s.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                .takeIf { it.startsWith("https://", ignoreCase = true) }.orEmpty()
                        }
                        if (proxiedAudio.isBlank()) continue
                        val itagNum = itagStr.toIntOrNull() ?: 0
                        val bitrate = s.get("bitrate")?.takeIf { !it.isJsonNull }?.let {
                            runCatching { it.asString.toLongOrNull() ?: it.asLong }.getOrDefault(0L)
                        } ?: 0L
                        val tier = computeAudioTier(mime = type, codec = encoding, format = container, itag = itagNum)
                        if (bestAudioUrl == null || tier > bestAudioTier || (tier == bestAudioTier && bitrate > bestAudioBitrate)) {
                            bestAudioUrl = proxiedAudio
                            bestAudioTier = tier
                            bestAudioBitrate = bitrate
                        }
                    }

                    if (!bestAudioUrl.isNullOrBlank()) {
                        for (i in 0 until adaptiveFormats.size()) {
                            val s = adaptiveFormats.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                            val type = s.get("type")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                            val encoding = s.get("encoding")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                            if (!type.contains("video/", ignoreCase = true)) continue
                            if (!isSupportedVideoCodec("$type $encoding")) continue

                            val itagStr = resolveItag(s)
                            val proxiedVideo = if (itagStr.isNotBlank()) {
                                "$instanceBase/latest_version?id=$youtubeKey&itag=$itagStr&local=true"
                            } else {
                                s.get("url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                    .takeIf { it.startsWith("https://", ignoreCase = true) }.orEmpty()
                            }
                            if (proxiedVideo.isBlank()) continue

                            val sizeText = s.get("size")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                            val sizeParts = sizeText.lowercase().split('x')
                            val parsedW = sizeParts.getOrNull(0)?.toIntOrNull() ?: 0
                            val parsedH = sizeParts.getOrNull(1)?.toIntOrNull() ?: 0
                            val resText = s.get("qualityLabel")?.takeIf { !it.isJsonNull }?.asString
                                ?: s.get("resolution")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                            val labeledHeight = Regex("(\\d{3,4})").find(resText)?.groupValues?.get(1)?.toIntOrNull()
                            val (bucketHeight, label) = normalizeQualityBucket(labeledHeight ?: parsedH, parsedW)
                            if (bucketHeight < 360) continue

                            val bitrate = s.get("bitrate")?.takeIf { !it.isJsonNull }?.let {
                                runCatching { it.asString.toLongOrNull() ?: it.asLong }.getOrDefault(0L)
                            } ?: 0L
                            candidates.add(
                                TrailerQualityOption(
                                    label = label,
                                    streamUrl = proxiedVideo,
                                    heightPx = bucketHeight,
                                    audioUrl = bestAudioUrl
                                ) to computeVideoQualityPriority(mime = type, codec = encoding, bitrate = bitrate, isMuxed = false)
                            )
                        }
                    }
                }

                val sorted = deduplicateAndSortQualityOptions(candidates, ensureMuxedFallback = true)
                val verified = filterPlayableQualityOptions(sorted)
                if (verified.isNotEmpty()) return verified
            } catch (_: Exception) {
                // Try next Invidious instance
            } finally {
                conn?.disconnect()
            }
        }
        return emptyList()
    }

    private fun findYtDlpExecutable(): String? {
        val localAppData = System.getenv("LOCALAPPDATA").orEmpty()
        val userProfile = System.getenv("USERPROFILE").orEmpty()
        val directCandidates = buildList {
            if (localAppData.isNotBlank()) {
                add("$localAppData\\Microsoft\\WinGet\\Links\\yt-dlp.exe")
                add("$localAppData\\Programs\\yt-dlp\\yt-dlp.exe")
                add("$localAppData\\yt-dlp\\yt-dlp.exe")
            }
            if (userProfile.isNotBlank()) {
                add("$userProfile\\scoop\\shims\\yt-dlp.exe")
            }
        }
        for (path in directCandidates) {
            if (File(path).isFile) return path
        }
        val pathDirs = System.getenv("PATH")?.split(File.pathSeparatorChar).orEmpty()
        for (dir in pathDirs) {
            if (dir.isBlank()) continue
            val exe = File(dir, "yt-dlp.exe")
            if (exe.isFile) return exe.absolutePath
            val bin = File(dir, "yt-dlp")
            if (bin.isFile) return bin.absolutePath
        }
        return null
    }

    private fun inferHeightFromYoutubeItag(url: String): Int? {
        val itag = Regex("""[?&]itag=(\d+)""").find(url)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return null
        return when (itag) {
            313, 315, 401, 138, 266, 272 -> 2160
            271, 308, 400, 264 -> 1440
            137, 248, 299, 303, 399 -> 1080
            22, 136, 247, 298, 302, 398 -> 720
            135, 244, 397 -> 480
            18, 134, 243, 396 -> 360
            else -> null
        }
    }

    private suspend fun resolveYoutubeViaYtDlp(youtubeKey: String): List<TrailerQualityOption> {
        val ytDlpExe = findYtDlpExecutable() ?: return emptyList()
        var process: Process? = null
        return try {
            process = ProcessBuilder(
                ytDlpExe,
                "--no-warnings",
                "--no-playlist",
                "-f",
                "bestvideo[height<=2160][ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best",
                "-g",
                "https://www.youtube.com/watch?v=$youtubeKey"
            ).redirectErrorStream(true).start()

            val outputLines = mutableListOf<String>()
            val readerThread = Thread({
                runCatching {
                    process.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                        outputLines.add(line.trim())
                    }
                }
            }, "Clotube-yt-dlp-reader").apply {
                isDaemon = true
                start()
            }

            val completed = process.waitFor(6L, java.util.concurrent.TimeUnit.SECONDS)
            if (!completed) {
                process.destroyForcibly()
                return emptyList()
            }
            readerThread.join(500L)
            if (process.exitValue() != 0) return emptyList()

            val urls = outputLines.filter {
                it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
            }
            val candidates = when {
                urls.size >= 2 -> {
                    val videoUrl = urls[0]
                    val audioUrl = urls[1]
                    val (heightPx, label) = normalizeQualityBucket(inferHeightFromYoutubeItag(videoUrl) ?: 1080, 0)
                    listOf(
                        TrailerQualityOption(
                            label = label,
                            streamUrl = videoUrl,
                            heightPx = heightPx,
                            audioUrl = audioUrl
                        )
                    )
                }
                urls.size == 1 -> {
                    val muxedUrl = urls[0]
                    val (heightPx, label) = normalizeQualityBucket(inferHeightFromYoutubeItag(muxedUrl) ?: 720, 0)
                    listOf(
                        TrailerQualityOption(
                            label = label,
                            streamUrl = muxedUrl,
                            heightPx = heightPx
                        )
                    )
                }
                else -> emptyList()
            }
            filterPlayableQualityOptions(candidates)
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { process?.destroyForcibly() }
        }
    }

    private fun formatIsoTrailerDuration(iso: String): String {
        val match = Regex("""PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?""", RegexOption.IGNORE_CASE).find(iso.trim()) ?: return ""
        val hours = match.groupValues[1].toIntOrNull() ?: 0
        val mins = match.groupValues[2].toIntOrNull() ?: 0
        val secs = match.groupValues[3].toIntOrNull() ?: 0
        val totalMins = hours * 60 + mins
        return if (totalMins > 0 || secs > 0) {
            "%d:%02d".format(totalMins, secs)
        } else {
            ""
        }
    }

    private fun upgradeImdbPosterUrl(rawUrl: String): Pair<String, String?> {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return "" to null
        val upgraded = if (trimmed.contains("._V1_", ignoreCase = true)) {
            val regex = Regex("\\._V1_.*(\\.[a-zA-Z0-9]+)$", RegexOption.IGNORE_CASE)
            if (regex.containsMatchIn(trimmed)) {
                trimmed.replace(regex, "._V1_UX600_$1")
            } else {
                trimmed
            }
        } else {
            trimmed
        }
        val rawFallback = trimmed.takeIf { it != upgraded }
        return upgraded to rawFallback
    }

    private fun isBackdropLikeUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("/w780/") || lower.contains("/w1280/") || lower.contains("/original/")
    }

    private fun executeHeadshotGet(
        url: String,
        userAgent: String = "Mozilla/5.0 (Windows NT 10.0; Win64; x64)"
    ): String? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .get()
                .build()
            headshotHttpClient.newCall(request).execute().use { response ->
                if (response.code == 200) response.body?.string() else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun upgradeImdbHeadshotUrl(rawUrl: String): String {
        return if (rawUrl.contains("._V1_", ignoreCase = true)) {
            rawUrl.replace(Regex("\\._V1_.*(\\.[a-zA-Z0-9]+)$", RegexOption.IGNORE_CASE), "._V1_SX300.jpg")
        } else {
            rawUrl
        }
    }

    private fun fetchImdbActorHeadshot(actorName: String, imdbPersonId: String = ""): String? {
        val actorSlug = actorName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
        if (actorSlug.isBlank()) return null
        val firstChar = actorSlug.first().let { ch -> if (ch in 'a'..'z' || ch in '0'..'9') ch else 'x' }
        val jsonText = executeHeadshotGet("https://v3.sg.media-imdb.com/suggestion/$firstChar/$actorSlug.json")
            ?: return null
        val results = parseImdbSuggestionArray(jsonText) ?: return null
        val targetNmId = imdbPersonId.trim().takeIf { it.startsWith("nm", ignoreCase = true) }
        val targetNormName = actorName.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

        var bestUrl: String? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until results.size()) {
            val item = results.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val id = item.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (!id.startsWith("nm")) continue
            val imgObj = item.get("i")?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val rawUrl = imgObj.get("imageUrl")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim().orEmpty()
            if (rawUrl.isBlank()) continue

            val label = item.get("l")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val normLabel = label.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
            val score = when {
                targetNmId != null && id.equals(targetNmId, ignoreCase = true) -> 1000
                normLabel == targetNormName -> 500
                normLabel.contains(targetNormName) || targetNormName.contains(normLabel) -> 200
                else -> 50
            } - i
            if (score > bestScore) {
                bestScore = score
                bestUrl = rawUrl
            }
        }
        return bestUrl?.let { upgradeImdbHeadshotUrl(it) }
    }

    private fun fetchWikipediaActorHeadshot(actorName: String): String? {
        val cleanName = actorName.trim()
        if (cleanName.isBlank()) return null
        val encodedTitle = URLEncoder.encode(cleanName.replace(' ', '_'), "UTF-8")
        val jsonText = executeHeadshotGet(
            url = "https://en.wikipedia.org/api/rest_v1/page/summary/$encodedTitle",
            userAgent = WIKIMEDIA_USER_AGENT
        ) ?: return null
        return runCatching {
            val root = JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val pageType = root.get("type")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            if (pageType.equals("disambiguation", ignoreCase = true)) return null
            val thumb = root.getAsJsonObject("thumbnail")
                ?.get("source")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (thumb.isNotBlank()) return thumb
            root.getAsJsonObject("originalimage")
                ?.get("source")?.takeIf { !it.isJsonNull }?.asString?.trim()
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun fetchActorHeadshotWithFallback(actorName: String, imdbPersonId: String = ""): String? {
        val cleanName = actorName.trim()
        if (cleanName.isBlank()) return null
        val imdbHeadshot = fetchImdbActorHeadshot(cleanName, imdbPersonId)
        if (!imdbHeadshot.isNullOrBlank()) return imdbHeadshot
        return fetchWikipediaActorHeadshot(cleanName)
    }

    private fun fetchTmdbRelatedTitles(tmdbId: Long, isSeries: Boolean): List<ImdbRelatedTitle> {
        val typeSegment = if (isSeries) "tv" else "movie"
        val recUrl = "/3/$typeSegment/$tmdbId/recommendations?language=en-US&page=1"
        val simUrl = "/3/$typeSegment/$tmdbId/similar?language=en-US&page=1"

        fun parseRelatedFromEndpoint(endpoint: String): List<ImdbRelatedTitle> {
            val json = DesktopTmdbKeyManager.executeTmdbGet(endpoint) ?: return emptyList()
            return runCatching {
                val results = JsonParser.parseString(json).asJsonObject.getAsJsonArray("results") ?: return emptyList()
                val items = mutableListOf<ImdbRelatedTitle>()
                for (i in 0 until results.size()) {
                    if (items.size >= 8) break
                    val obj = results.get(i).takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val posterPath = obj.get("poster_path")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    if (posterPath.isBlank()) continue
                    val id = obj.get("id")?.takeIf { !it.isJsonNull }?.asLong ?: -1L
                    val titleStr = obj.get(if (isSeries) "name" else "title")
                        ?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    if (titleStr.isBlank()) continue
                    val dateStr = obj.get(if (isSeries) "first_air_date" else "release_date")
                        ?.takeIf { !it.isJsonNull }?.asString?.take(4).orEmpty()
                    val ratingVal = obj.get("vote_average")?.takeIf { !it.isJsonNull }?.let {
                        runCatching { it.asDouble }.getOrDefault(0.0)
                    } ?: 0.0
                    items.add(
                        ImdbRelatedTitle(
                            tmdbId = id,
                            title = titleStr,
                            year = dateStr,
                            rating = ratingVal,
                            posterUrl = "https://image.tmdb.org/t/p/w500$posterPath",
                            isSeries = isSeries
                        )
                    )
                }
                items
            }.getOrDefault(emptyList())
        }

        val recs = parseRelatedFromEndpoint(recUrl)
        return if (recs.isNotEmpty()) recs else parseRelatedFromEndpoint(simUrl)
    }

    private fun extractLdJsonPersonNames(element: com.google.gson.JsonElement?): List<String> {
        if (element == null || element.isJsonNull) return emptyList()
        val names = mutableListOf<String>()
        fun collectFromObj(obj: JsonObject) {
            val type = obj.get("@type")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString.orEmpty()
            if (type.equals("Organization", ignoreCase = true)) return
            obj.get("name")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim()?.let {
                if (it.isNotBlank()) names.add(cleanHtml(it))
            }
        }
        when {
            element.isJsonObject -> collectFromObj(element.asJsonObject)
            element.isJsonArray -> element.asJsonArray.forEach { item ->
                if (item.isJsonObject) collectFromObj(item.asJsonObject)
            }
        }
        return names
    }

    private fun formatIsoDuration(iso: String): String {
        val match = Regex("""PT(?:(\d+)H)?(?:(\d+)M)?""", RegexOption.IGNORE_CASE).find(iso.trim()) ?: return ""
        val hours = match.groupValues[1].toIntOrNull() ?: 0
        val mins = match.groupValues[2].toIntOrNull() ?: 0
        return when {
            hours > 0 && mins > 0 -> "${hours}h ${mins}m"
            hours > 0 -> "${hours}h"
            mins > 0 -> "${mins}m"
            else -> ""
        }
    }

    private fun extractTmdbMovieCertification(results: JsonArray?): String {
        if (results == null || results.size() == 0) return ""
        val priorityCountries = listOf("US", "IN")
        for (country in priorityCountries) {
            for (i in 0 until results.size()) {
                val entry = results.get(i).takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val iso = entry.get("iso_3166_1")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                if (!iso.equals(country, ignoreCase = true)) continue
                val releases = entry.getAsJsonArray("release_dates") ?: continue
                for (j in 0 until releases.size()) {
                    val cert = releases.get(j).takeIf { it.isJsonObject }?.asJsonObject
                        ?.get("certification")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    if (cert.isNotBlank()) return cert
                }
            }
        }
        return ""
    }

    private fun extractTmdbSeriesCertification(results: JsonArray?): String {
        if (results == null || results.size() == 0) return ""
        val priorityCountries = listOf("US", "IN")
        for (country in priorityCountries) {
            for (i in 0 until results.size()) {
                val entry = results.get(i).takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val iso = entry.get("iso_3166_1")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                if (!iso.equals(country, ignoreCase = true)) continue
                val rating = entry.get("rating")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (rating.isNotBlank()) return rating
            }
        }
        return ""
    }

    // -------------------------------------------------------------------------
    // NETFLIX-STYLE PAUSE OVERLAY METADATA RESOLVER
    // -------------------------------------------------------------------------

    private suspend fun fetchPauseJsonWithTimeout(endpoint: String): String? =
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(4500L) {
                executeBulletproofHttpGet(endpoint)
            }
        }

    private suspend fun fetchPauseTmdbWithTimeout(pathAndQuery: String): String? =
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(4500L) {
                DesktopTmdbKeyManager.executeTmdbGet(pathAndQuery, readTimeoutMs = 4500L)
            }
        }

    private fun extractFourDigitYear(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return Regex("\\b(19\\d{2}|20\\d{2})\\b").find(raw)?.groupValues?.getOrNull(1).orEmpty()
    }

    suspend fun resolvePauseMetadata(
        cacheKey: String,
        title: String,
        isSeries: Boolean,
        seasonNumber: Int = 0,
        episodeNumber: Int = 0,
        fallbackEpisodeTitle: String = "",
        fallbackSynopsis: String = "",
        imdbIdHint: String? = null
    ): PauseScreenMetadata {
        val fullCacheKey = "${cacheKey}_${seasonNumber}_${episodeNumber}"
        pauseMetadataCache[fullCacheKey]?.let { return it }

        return withContext(Dispatchers.IO) {
            pauseMetadataCache[fullCacheKey]?.let { return@withContext it }

            val (normalizedTitle, extractedYear) = normalizeTitleAndYearForPoster(title, null)
            val cleanTitle = normalizedTitle.ifBlank { title.trim() }
            val cleanYearHint = extractedYear?.trim().orEmpty()

            var imdbId = imdbIdHint?.trim()?.takeIf { it.startsWith("tt") }.orEmpty()
            var tmdbId = -1L

            if (imdbId.isBlank() && cleanTitle.isNotBlank()) {
                val slug = cleanTitle.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
                val encodedPath = URLEncoder.encode(cleanTitle, "UTF-8").replace("+", "%20")
                val suggestionEndpoints = buildList {
                    add("https://v3.sg.media-imdb.com/suggestion/x/$encodedPath.json")
                    if (slug.isNotBlank()) {
                        add("https://v3.sg.media-imdb.com/suggestion/x/$slug.json")
                    }
                }
                val targetQids = if (isSeries) setOf("tvseries", "tvminiseries") else setOf("movie", "tvmovie")
                for (endpoint in suggestionEndpoints) {
                    if (imdbId.isNotBlank()) break
                    val jsonText = fetchPauseJsonWithTimeout(endpoint) ?: continue
                    val results = parseImdbSuggestionArray(jsonText) ?: continue
                    var bestId = ""
                    var bestScore = Int.MIN_VALUE
                    for (i in 0 until results.size()) {
                        val item = results.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                        val itemId = item.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                        if (!itemId.startsWith("tt")) continue
                        val itemTitle = item.get("l")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                        val itemYear = item.get("y")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                            runCatching { it.asInt.toString() }.getOrNull()
                        }.orEmpty()
                        val qid = item.get("qid")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase().orEmpty()
                        var score = 0
                        if (itemTitle.equals(cleanTitle, ignoreCase = true)) score += 100
                        else if (isTitleSimilar(cleanTitle, itemTitle)) score += 50
                        if (qid in targetQids) score += 40
                        if (cleanYearHint.isNotBlank() && itemYear == cleanYearHint) score += 30
                        score -= i
                        if (score > bestScore) {
                            bestScore = score
                            bestId = itemId
                        }
                    }
                    if (bestId.startsWith("tt")) {
                        imdbId = bestId
                    }
                }
            }

            if (imdbId.startsWith("tt")) {
                val findJson = fetchPauseTmdbWithTimeout(
                    "/3/find/$imdbId?external_source=imdb_id"
                )
                if (!findJson.isNullOrBlank()) {
                    runCatching {
                        val root = JsonParser.parseString(findJson).asJsonObject
                        val primaryKey = if (isSeries) "tv_results" else "movie_results"
                        val secondaryKey = if (isSeries) "movie_results" else "tv_results"
                        val arr = root.getAsJsonArray(primaryKey)?.takeIf { it.size() > 0 }
                            ?: root.getAsJsonArray(secondaryKey)?.takeIf { it.size() > 0 }
                        tmdbId = arr?.get(0)?.asJsonObject?.get("id")?.asLong ?: -1L
                    }
                }
            }

            if (tmdbId <= 0L && cleanTitle.isNotBlank()) {
                val encodedTitle = URLEncoder.encode(cleanTitle, "UTF-8")
                val searchType = if (isSeries) "tv" else "movie"
                val yearParam = if (cleanYearHint.isNotBlank()) {
                    if (isSeries) "&first_air_date_year=$cleanYearHint" else "&primary_release_year=$cleanYearHint"
                } else ""
                val searchUrls = buildList {
                    if (yearParam.isNotBlank()) {
                        add("/3/search/$searchType?query=$encodedTitle$yearParam")
                    }
                    add("/3/search/$searchType?query=$encodedTitle")
                }
                for (searchUrl in searchUrls) {
                    if (tmdbId > 0L) break
                    val searchJson = fetchPauseTmdbWithTimeout(searchUrl) ?: continue
                    runCatching {
                        val results = JsonParser.parseString(searchJson).asJsonObject.getAsJsonArray("results")
                        if (results != null && results.size() > 0) {
                            tmdbId = results.get(0).asJsonObject.get("id")?.asLong ?: -1L
                        }
                    }
                }
            }

            if (tmdbId > 0L && imdbId.isBlank()) {
                val extType = if (isSeries) "tv" else "movie"
                val extJson = fetchPauseTmdbWithTimeout(
                    "/3/$extType/$tmdbId/external_ids"
                )
                if (!extJson.isNullOrBlank()) {
                    runCatching {
                        val resolvedImdb = JsonParser.parseString(extJson).asJsonObject
                            .get("imdb_id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                        if (resolvedImdb.startsWith("tt")) {
                            imdbId = resolvedImdb
                        }
                    }
                }
            }

            var resolvedTitle = title.trim().ifBlank { cleanTitle }
            var logoUrl: String? = if (imdbId.startsWith("tt")) {
                "https://images.metahub.space/logo/medium/$imdbId/img"
            } else {
                null
            }
            var fallbackLogoUrl: String? = null
            var resolvedYear = cleanYearHint
            var resolvedRating = 0.0
            var resolvedContentRating = ""
            var resolvedEpisodeTitle = ""
            var resolvedEpisodeSynopsis = ""
            var resolvedSeriesOrMovieSynopsis = ""

            val metaType = if (isSeries) "series" else "movie"
            val tmdbType = if (isSeries) "tv" else "movie"

            val (cinemetaJson, tmdbDetailsJson, tmdbImagesJson) = coroutineScope {
                val cinemetaDeferred = async {
                    if (imdbId.startsWith("tt")) {
                        fetchPauseJsonWithTimeout("https://v3-cinemeta.strem.io/meta/$metaType/$imdbId.json")
                    } else {
                        null
                    }
                }
                val tmdbDetailsDeferred = async {
                    if (tmdbId > 0L) {
                        val append = if (isSeries) "content_ratings" else "release_dates"
                        fetchPauseTmdbWithTimeout(
                            "/3/$tmdbType/$tmdbId?append_to_response=$append"
                        )
                    } else {
                        null
                    }
                }
                val tmdbImagesDeferred = async {
                    if (tmdbId > 0L) {
                        fetchPauseTmdbWithTimeout(
                            "/3/$tmdbType/$tmdbId/images?include_image_language=en,null"
                        )
                    } else {
                        null
                    }
                }
                Triple(cinemetaDeferred.await(), tmdbDetailsDeferred.await(), tmdbImagesDeferred.await())
            }

            if (!tmdbImagesJson.isNullOrBlank()) {
                runCatching {
                    val logos = JsonParser.parseString(tmdbImagesJson).asJsonObject.getAsJsonArray("logos")
                    if (logos != null && logos.size() > 0) {
                        var bestPath: String? = null
                        var bestIsEn = false
                        var bestVoteAvg = -1.0
                        var bestVoteCount = -1
                        for (i in 0 until logos.size()) {
                            val entry = logos.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                            val filePath = entry.get("file_path")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                            if (filePath.isBlank()) continue
                            val lang = entry.get("iso_639_1")?.takeIf { !it.isJsonNull }?.asString?.trim()
                            val isEn = lang.equals("en", ignoreCase = true)
                            val voteAvg = entry.get("vote_average")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                                runCatching { it.asDouble }.getOrNull()
                            } ?: 0.0
                            val voteCount = entry.get("vote_count")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                                runCatching { it.asInt }.getOrNull()
                            } ?: 0
                            val isBetter = bestPath == null ||
                                (isEn && !bestIsEn) ||
                                (isEn == bestIsEn && (voteAvg > bestVoteAvg || (voteAvg == bestVoteAvg && voteCount > bestVoteCount)))
                            if (isBetter) {
                                bestPath = filePath
                                bestIsEn = isEn
                                bestVoteAvg = voteAvg
                                bestVoteCount = voteCount
                            }
                        }
                        if (!bestPath.isNullOrBlank()) {
                            fallbackLogoUrl = "https://image.tmdb.org/t/p/w500$bestPath"
                        }
                    }
                }
            }

            if (!cinemetaJson.isNullOrBlank()) {
                runCatching {
                    val meta = JsonParser.parseString(cinemetaJson).asJsonObject.getAsJsonObject("meta")
                    if (meta != null) {
                        meta.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotBlank() }?.let {
                            if (resolvedTitle.isBlank()) resolvedTitle = it
                        }
                        if (logoUrl.isNullOrBlank()) {
                            meta.get("logo")?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotBlank() }?.let {
                                logoUrl = it
                            }
                        }
                        val cinemetaYear = extractFourDigitYear(
                            meta.get("releaseInfo")?.takeIf { !it.isJsonNull }?.asString
                        ).ifBlank {
                            extractFourDigitYear(meta.get("released")?.takeIf { !it.isJsonNull }?.asString)
                        }
                        if (cinemetaYear.isNotBlank()) {
                            resolvedYear = cinemetaYear
                        }
                        val imdbRating = meta.get("imdbRating")?.takeIf { !it.isJsonNull }?.let { el ->
                            when {
                                el.isJsonPrimitive && el.asJsonPrimitive.isNumber -> el.asDouble
                                el.isJsonPrimitive && el.asJsonPrimitive.isString -> el.asString.trim().toDoubleOrNull() ?: 0.0
                                else -> 0.0
                            }
                        } ?: 0.0
                        if (imdbRating > 0.0) {
                            resolvedRating = imdbRating
                        }
                        val desc = meta.get("description")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                        if (desc.isNotBlank()) {
                            resolvedSeriesOrMovieSynopsis = desc
                        }
                        if (isSeries) {
                            val videos = meta.getAsJsonArray("videos")
                            if (videos != null) {
                                for (i in 0 until videos.size()) {
                                    val video = videos.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                                    val s = video.get("season")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                                        runCatching { it.asInt }.getOrNull()
                                    } ?: -1
                                    val e = video.get("episode")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                                        runCatching { it.asInt }.getOrNull()
                                    } ?: -1
                                    if (s == seasonNumber && e == episodeNumber) {
                                        val epTitle = video.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                            .ifBlank {
                                                video.get("title")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                            }
                                        if (epTitle.isNotBlank()) {
                                            resolvedEpisodeTitle = epTitle
                                        }
                                        val epOverview = video.get("overview")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                        if (epOverview.isNotBlank()) {
                                            resolvedEpisodeSynopsis = epOverview
                                        }
                                        break
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (!tmdbDetailsJson.isNullOrBlank()) {
                runCatching {
                    val obj = JsonParser.parseString(tmdbDetailsJson).asJsonObject
                    val tmdbName = obj.get(if (isSeries) "name" else "title")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    if (resolvedTitle.isBlank() && tmdbName.isNotBlank()) {
                        resolvedTitle = tmdbName
                    }
                    val tmdbYear = extractFourDigitYear(
                        obj.get(if (isSeries) "first_air_date" else "release_date")?.takeIf { !it.isJsonNull }?.asString
                    )
                    if (resolvedYear.isBlank() && tmdbYear.isNotBlank()) {
                        resolvedYear = tmdbYear
                    }
                    if (resolvedRating <= 0.0) {
                        val voteAverage = obj.get("vote_average")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                            runCatching { it.asDouble }.getOrNull()
                        } ?: 0.0
                        if (voteAverage > 0.0) {
                            resolvedRating = voteAverage
                        }
                    }
                    val tmdbOverview = obj.get("overview")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    if (resolvedSeriesOrMovieSynopsis.isBlank() && tmdbOverview.isNotBlank()) {
                        resolvedSeriesOrMovieSynopsis = tmdbOverview
                    }
                    if (isSeries) {
                        val crResults = obj.getAsJsonObject("content_ratings")?.getAsJsonArray("results")
                        val cert = extractTmdbSeriesCertification(crResults)
                        if (cert.isNotBlank()) {
                            resolvedContentRating = cert
                        }
                    } else {
                        val rdResults = obj.getAsJsonObject("release_dates")?.getAsJsonArray("results")
                        val cert = extractTmdbMovieCertification(rdResults)
                        if (cert.isNotBlank()) {
                            resolvedContentRating = cert
                        }
                    }
                }
            }

            if (isSeries && tmdbId > 0L && seasonNumber >= 0 && episodeNumber > 0 &&
                (resolvedEpisodeTitle.isBlank() || resolvedEpisodeSynopsis.isBlank())
            ) {
                val seasonJson = fetchPauseTmdbWithTimeout(
                    "/3/tv/$tmdbId/season/$seasonNumber"
                )
                if (!seasonJson.isNullOrBlank()) {
                    runCatching {
                        val episodes = JsonParser.parseString(seasonJson).asJsonObject.getAsJsonArray("episodes")
                        if (episodes != null) {
                            for (i in 0 until episodes.size()) {
                                val epObj = episodes.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                                val epNum = epObj.get("episode_number")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
                                    runCatching { it.asInt }.getOrNull()
                                } ?: -1
                                if (epNum == episodeNumber) {
                                    if (resolvedEpisodeTitle.isBlank()) {
                                        val name = epObj.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                        if (name.isNotBlank()) resolvedEpisodeTitle = name
                                    }
                                    if (resolvedEpisodeSynopsis.isBlank()) {
                                        val overview = epObj.get("overview")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                                        if (overview.isNotBlank()) resolvedEpisodeSynopsis = overview
                                    }
                                    break
                                }
                            }
                        }
                    }
                }
            }

            val finalEpisodeTitle = if (isSeries) {
                resolvedEpisodeTitle.ifBlank { fallbackEpisodeTitle.trim() }
            } else {
                ""
            }
            val finalSynopsis = if (isSeries) {
                resolvedEpisodeSynopsis
                    .ifBlank { resolvedSeriesOrMovieSynopsis }
                    .ifBlank { fallbackSynopsis.trim() }
            } else {
                resolvedSeriesOrMovieSynopsis.ifBlank { fallbackSynopsis.trim() }
            }

            val result = PauseScreenMetadata(
                title = resolvedTitle.ifBlank { title.trim() },
                logoUrl = logoUrl?.takeIf { it.isNotBlank() },
                fallbackLogoUrl = fallbackLogoUrl?.takeIf { it.isNotBlank() },
                episodeTitle = finalEpisodeTitle,
                year = resolvedYear,
                rating = resolvedRating,
                contentRating = resolvedContentRating,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                synopsis = finalSynopsis,
                isSeries = isSeries
            )
            pauseMetadataCache[fullCacheKey] = result
            result
        }
    }
}
