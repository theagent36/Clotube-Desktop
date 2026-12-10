package com.clotube.desktop.data

import com.clotube.desktop.model.DesktopEpisode
import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.model.DesktopSeries
import com.clotube.desktop.model.GlobalSearchResult
import com.clotube.desktop.model.SearchMediaType
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Hybrid global search engine combining:
 * 1. Instantaneous (0 ms) local Google Drive catalog search across movies, TV series, and cached episodes.
 * 2. Concurrent, debounced, thread-safe online catalog search with keyless IMDb Suggestion API as
 *    primary provider, TMDB v3 multi-search + Cinemeta as secondary fallback chain, and on-demand
 *    TMDB `/find/{imdb_id}` modal detail enrichment.
 */
object DesktopGlobalSearchEngine {

    private const val TMDB_API_KEY = "84148a68b492c79f33269f8323e0702e"
    private val httpExecutor = ThreadPoolExecutor(
        4,
        12,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(64)
    ) { r ->
        Thread(r, "Clotube-Search-HTTP").apply { isDaemon = true }
    }.apply {
        allowCoreThreadTimeOut(true)
    }
    private const val TMDB_POSTER_BASE = "https://image.tmdb.org/t/p/w500"
    private const val TMDB_BACKDROP_BASE = "https://image.tmdb.org/t/p/w780"

    private const val PROVIDER_TIMEOUT_MS = 4000L
    private const val ENRICH_TIMEOUT_MS = 3500L
    private const val HTTP_CONNECT_TIMEOUT_MS = 3500
    private const val HTTP_READ_TIMEOUT_MS = 3500
    private const val ONLINE_DEBOUNCE_MS = 250L
    private const val MAX_ONLINE_CACHE_ENTRIES = 250
    private const val MAX_ENRICH_CACHE_ENTRIES = 300
    private const val SERIES_CACHE_TTL_MS = 30_000L

    private const val USER_AGENT_DESKTOP = "Clotube-Desktop/1.0"
    private const val USER_AGENT_BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"

    private data class CachedOnlineSearch(
        val results: List<GlobalSearchResult>,
        val expiresAtMs: Long
    )

    private val onlineSearchCache = ConcurrentHashMap<String, CachedOnlineSearch>()
    private val detailEnrichmentCache = ConcurrentHashMap<String, GlobalSearchResult>()
    private val itunesRateLimitedUntilMs = AtomicLong(0L)

    private data class CachedSeriesEntry(
        val loadedAtMs: Long,
        val series: DesktopSeries
    )

    private val seriesMemoryCache = ConcurrentHashMap<String, CachedSeriesEntry>()

    // Unified TMDB Movie + TV Genre ID dictionary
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
        37 to "Western",
        10759 to "Action & Adventure",
        10762 to "Kids",
        10763 to "News",
        10764 to "Reality",
        10765 to "Sci-Fi & Fantasy",
        10766 to "Soap",
        10767 to "Talk",
        10768 to "War & Politics"
    )

    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
    private val UNICODE_NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{Nd}]+")
    private val FOUR_DIGIT_YEAR_REGEX = Regex("\\b(19\\d{2}|20\\d{2})\\b")
    private val EPISODE_CODE_REGEX = Regex("(?i)(?:s(\\d{1,2})[\\s._-]*e(\\d{1,3})|(\\d{1,2})x(\\d{1,3}))")
    private val IMDB_IMAGE_RESIZE_REGEX = Regex("\\._V1_.*(\\.[a-zA-Z]+)$")

    /**
     * Synchronous, zero-latency local Drive catalog search across movies, TV series, and all
     * cached episodes retrieved via [DesktopSeriesCache.get].
     *
     * Exact title and prefix matches are strictly ranked above substring, genre, and episode matches.
     */
    fun searchLocalDriveCatalog(
        query: String,
        userEmail: String,
        movies: List<DesktopMediaItem>,
        series: List<DesktopMediaItem>
    ): List<GlobalSearchResult> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isBlank()) return emptyList()

        val qLower = trimmedQuery.lowercase()
        val qNorm = normalizeText(trimmedQuery)
        if (qNorm.isBlank()) return emptyList()

        val qTokens = tokenize(qNorm)
        val parsedEpisodeQuery = extractSeasonEpisodePair(trimmedQuery)

        val results = ArrayList<GlobalSearchResult>(movies.size.coerceAtMost(32) + series.size.coerceAtMost(32))
        val seenMovieIds = HashSet<String>()
        val seenSeriesIds = HashSet<String>()
        val seenEpisodeIds = HashSet<String>()

        // 1. Search In-Drive Movies
        for (movie in movies) {
            if (movie.id.isBlank() || !seenMovieIds.add(movie.id)) continue

            val score = scoreMediaItem(
                item = movie,
                qLower = qLower,
                qNorm = qNorm,
                qTokens = qTokens,
                extraTitle = null,
                extraGenres = null,
                extraOverview = null,
                extraPeople = null
            )
            if (score > 0) {
                val resolvedPoster = movie.thumbnailUrl.orEmpty().ifBlank { movie.fallbackThumbnailUrl.orEmpty() }
                val fallbackPoster = movie.fallbackThumbnailUrl?.takeIf { it.isNotBlank() && it != resolvedPoster }
                results.add(
                    GlobalSearchResult(
                        id = movie.id,
                        title = movie.title,
                        originalTitle = movie.title,
                        mediaType = SearchMediaType.MOVIE,
                        isInDrive = true,
                        year = movie.releaseYear,
                        overview = "",
                        rating = 0.0,
                        posterUrl = resolvedPoster,
                        fallbackPosterUrl = fallbackPoster,
                        backdropUrl = movie.fallbackThumbnailUrl.orEmpty().ifBlank { movie.thumbnailUrl.orEmpty() },
                        genre = movie.genre,
                        driveMediaItem = movie,
                        parentSeriesItem = null,
                        episodeId = null,
                        seasonNumber = null,
                        episodeNumber = null,
                        externalSource = "DRIVE",
                        externalId = movie.id,
                        relevanceScore = score
                    )
                )
            }
        }

        // 2. Search In-Drive TV Series and their cached episodes
        for (seriesItem in series) {
            if (seriesItem.id.isBlank() || !seenSeriesIds.add(seriesItem.id)) continue

            val cachedSeries = getCachedSeries(userEmail, seriesItem.id)
            val resolvedTitle = cachedSeries?.title?.takeIf { it.isNotBlank() } ?: seriesItem.title
            val resolvedGenre = cachedSeries?.genres?.takeIf { it.isNotBlank() } ?: seriesItem.genre
            val resolvedYear = cachedSeries?.releaseYear?.takeIf { it.isNotBlank() } ?: seriesItem.releaseYear
            val resolvedPoster = seriesItem.thumbnailUrl.orEmpty()
                .ifBlank { cachedSeries?.posterUrl.orEmpty() }
                .ifBlank { seriesItem.fallbackThumbnailUrl.orEmpty() }
            val resolvedBackdrop = cachedSeries?.backdropUrl.orEmpty()
                .ifBlank { seriesItem.fallbackThumbnailUrl.orEmpty() }
                .ifBlank { seriesItem.thumbnailUrl.orEmpty() }

            val peopleText = buildString {
                if (!cachedSeries?.creators.isNullOrBlank()) append(cachedSeries?.creators).append(' ')
                if (!cachedSeries?.cast.isNullOrBlank()) append(cachedSeries?.cast)
            }.trim()

            val seriesScore = scoreMediaItem(
                item = seriesItem,
                qLower = qLower,
                qNorm = qNorm,
                qTokens = qTokens,
                extraTitle = cachedSeries?.title,
                extraGenres = cachedSeries?.genres,
                extraOverview = cachedSeries?.synopsis,
                extraPeople = peopleText
            )

            if (seriesScore > 0) {
                val seriesFallbackPoster = listOfNotNull(
                    cachedSeries?.posterUrl?.takeIf { it.isNotBlank() },
                    seriesItem.fallbackThumbnailUrl?.takeIf { it.isNotBlank() }
                ).firstOrNull { it != resolvedPoster }
                results.add(
                    GlobalSearchResult(
                        id = seriesItem.id,
                        title = resolvedTitle,
                        originalTitle = seriesItem.title,
                        mediaType = SearchMediaType.TV_SERIES,
                        isInDrive = true,
                        year = resolvedYear,
                        overview = cachedSeries?.synopsis.orEmpty(),
                        rating = 0.0,
                        posterUrl = resolvedPoster,
                        fallbackPosterUrl = seriesFallbackPoster,
                        backdropUrl = resolvedBackdrop,
                        genre = resolvedGenre,
                        driveMediaItem = seriesItem,
                        parentSeriesItem = null,
                        episodeId = null,
                        seasonNumber = null,
                        episodeNumber = null,
                        externalSource = "DRIVE",
                        externalId = seriesItem.id,
                        relevanceScore = seriesScore
                    )
                )
            }

            // 3. Search all cached episodes for this series
            if (cachedSeries != null && cachedSeries.seasons.isNotEmpty()) {
                val parentSeriesTitleMatch = scorePrimaryTitle(resolvedTitle, qLower, qNorm, qTokens)
                    .coerceAtLeast(scorePrimaryTitle(seriesItem.title, qLower, qNorm, qTokens))

                for (season in cachedSeries.seasons) {
                    for (episode in season.episodes) {
                        if (episode.id.isBlank() || !seenEpisodeIds.add(episode.id)) continue

                        val episodeScore = scoreCachedEpisode(
                            episode = episode,
                            parentSeriesTitle = resolvedTitle,
                            parentSeriesRawTitle = seriesItem.title,
                            parentTitleScore = parentSeriesTitleMatch,
                            qLower = qLower,
                            qNorm = qNorm,
                            qTokens = qTokens,
                            parsedEpisodeQuery = parsedEpisodeQuery
                        )

                        if (episodeScore > 0) {
                            val episodeDisplayTitle = episode.title.ifBlank {
                                "S%02dE%02d".format(episode.seasonNumber, episode.episodeNumber)
                            }
                            val episodePoster = episode.thumbnailUrl.ifBlank { resolvedPoster }
                            val episodeFallbackPoster = listOfNotNull(
                                resolvedPoster.takeIf { it.isNotBlank() },
                                cachedSeries.posterUrl.takeIf { it.isNotBlank() },
                                seriesItem.fallbackThumbnailUrl?.takeIf { it.isNotBlank() }
                            ).firstOrNull { it != episodePoster }
                            val episodeBackdrop = episode.thumbnailUrl.ifBlank { resolvedBackdrop }

                            results.add(
                                GlobalSearchResult(
                                    id = episode.id,
                                    title = episodeDisplayTitle,
                                    originalTitle = episode.seriesTitle.ifBlank { resolvedTitle },
                                    mediaType = SearchMediaType.EPISODE,
                                    isInDrive = true,
                                    year = resolvedYear,
                                    overview = episode.synopsis,
                                    rating = 0.0,
                                    posterUrl = episodePoster,
                                    fallbackPosterUrl = episodeFallbackPoster,
                                    backdropUrl = episodeBackdrop,
                                    genre = resolvedGenre,
                                    driveMediaItem = null,
                                    parentSeriesItem = seriesItem,
                                    episodeId = episode.id,
                                    seasonNumber = episode.seasonNumber,
                                    episodeNumber = episode.episodeNumber,
                                    externalSource = "DRIVE",
                                    externalId = episode.id,
                                    relevanceScore = episodeScore
                                )
                            )
                        }
                    }
                }
            }
        }

        return results.sortedWith(
            compareByDescending<GlobalSearchResult> { it.relevanceScore }
                .thenBy { mediaTypeSortOrder(it.mediaType) }
                .thenBy { it.seasonNumber ?: Int.MAX_VALUE }
                .thenBy { it.episodeNumber ?: Int.MAX_VALUE }
                .thenBy { it.title.lowercase() }
        )
    }

    /**
     * Concurrent, debounced (250 ms), thread-safe online catalog search.
     *
     * Queries the keyless IMDb Suggestion API as Primary provider (4 s timeout). If IMDb returns
     * empty, throws, or times out, falls back to TMDB v3 Multi-Search (4 s timeout), and if TMDB
     * also returns empty/fails, falls back to parallel Cinemeta (movie + series) catalogs.
     */
    suspend fun searchOnlineCatalog(query: String): List<GlobalSearchResult> =
        searchOnlineCatalog(query = query, debounceMs = ONLINE_DEBOUNCE_MS)

    private data class ProviderOutcome(
        val hits: List<GlobalSearchResult> = emptyList(),
        val completed: Boolean = false,
        val hadFailure: Boolean = false,
        val rateLimited: Boolean = false,
        val nonRateLimitFailure: Boolean = false,
        val rateLimitCooldownUntilMs: Long = 0L
    )

    suspend fun searchOnlineCatalog(
        query: String,
        debounceMs: Long
    ): List<GlobalSearchResult> {
        val trimmed = query.trim()
        if (trimmed.length < 2) return emptyList()

        val cacheKey = trimmed.lowercase()
        val nowMs = System.currentTimeMillis()
        onlineSearchCache[cacheKey]?.takeIf { nowMs < it.expiresAtMs }?.let { return it.results }

        if (debounceMs > 0L) {
            delay(debounceMs)
        }

        // Re-check cache after debounce window in case another coroutine resolved it concurrently
        val postDebounceMs = System.currentTimeMillis()
        onlineSearchCache[cacheKey]?.takeIf { postDebounceMs < it.expiresAtMs }?.let { return it.results }

        // Query IMDb (Primary), TMDb (Secondary), Cinemeta (Fallback 1), and iTunes (Fallback 2) concurrently
        // so every search result carries IMDb poster as posterUrl and TMDb/Cinemeta/iTunes as fallbackPosterUrl.
        var cacheExpiryMs: Long? = null
        val finalResults: List<GlobalSearchResult> = supervisorScope {
            val tmdbOutcomeRef = AtomicReference(ProviderOutcome())
            val cinemetaOutcomeRef = AtomicReference(ProviderOutcome())
            val itunesOutcomeRef = AtomicReference(ProviderOutcome())
            val imdbHadFailure = AtomicBoolean(false)

            val imdbDeferred = async(Dispatchers.IO) {
                try {
                    val res = searchImdbPrimary(trimmed)
                    if (res == null) imdbHadFailure.set(true)
                    res.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    imdbHadFailure.set(true)
                    emptyList()
                }
            }
            val tmdbDeferred = async(Dispatchers.IO) {
                try {
                    val fetched = searchTmdbSecondary(trimmed)
                    val outcome = ProviderOutcome(
                        hits = fetched.orEmpty(),
                        completed = true,
                        hadFailure = fetched == null
                    )
                    tmdbOutcomeRef.set(outcome)
                    outcome.hits
                } catch (e: CancellationException) {
                    tmdbOutcomeRef.updateAndGet { prev -> prev.copy(completed = false, hadFailure = true) }
                    throw e
                } catch (_: Exception) {
                    tmdbOutcomeRef.set(ProviderOutcome(hits = emptyList(), completed = true, hadFailure = true))
                    emptyList()
                }
            }
            val cinemetaDeferred = async(Dispatchers.IO) {
                try {
                    val (hits, failed) = fetchFromCinemetaFallbackWithStatus(trimmed) { partialHits ->
                        if (partialHits.isNotEmpty()) {
                            cinemetaOutcomeRef.updateAndGet { prev ->
                                if (prev.completed) prev else prev.copy(hits = partialHits)
                            }
                        }
                    }
                    val outcome = ProviderOutcome(
                        hits = hits,
                        completed = true,
                        hadFailure = failed
                    )
                    cinemetaOutcomeRef.set(outcome)
                    hits
                } catch (e: CancellationException) {
                    cinemetaOutcomeRef.updateAndGet { prev -> prev.copy(completed = false, hadFailure = true) }
                    throw e
                } catch (_: Exception) {
                    cinemetaOutcomeRef.updateAndGet { prev -> prev.copy(completed = true, hadFailure = true) }
                    emptyList()
                }
            }
            val itunesDeferred = async(Dispatchers.IO) {
                try {
                    val resOutcome = searchItunesFallbackWithStatus(trimmed) { partialHits ->
                        if (partialHits.isNotEmpty()) {
                            itunesOutcomeRef.updateAndGet { prev ->
                                if (prev.completed) prev else prev.copy(hits = partialHits)
                            }
                        }
                    }
                    val outcome = ProviderOutcome(
                        hits = resOutcome.hits,
                        completed = true,
                        hadFailure = resOutcome.hadFailure,
                        rateLimited = resOutcome.rateLimited,
                        nonRateLimitFailure = resOutcome.nonRateLimitFailure,
                        rateLimitCooldownUntilMs = resOutcome.rateLimitCooldownUntilMs
                    )
                    itunesOutcomeRef.set(outcome)
                    resOutcome.hits
                } catch (e: CancellationException) {
                    itunesOutcomeRef.updateAndGet { prev ->
                        prev.copy(completed = false, hadFailure = true, nonRateLimitFailure = true)
                    }
                    throw e
                } catch (_: Exception) {
                    itunesOutcomeRef.updateAndGet { prev ->
                        prev.copy(completed = true, hadFailure = true, nonRateLimitFailure = true)
                    }
                    emptyList()
                }
            }

            val imdbHits = imdbDeferred.await()
            val supplementalDeadlineMs = if (imdbHits.isNotEmpty()) 1200L else PROVIDER_TIMEOUT_MS
            val completedInTime = withTimeoutOrNull(supplementalDeadlineMs) {
                awaitAll(tmdbDeferred, cinemetaDeferred, itunesDeferred)
                true
            } ?: false
            if (!completedInTime) {
                tmdbDeferred.cancel()
                cinemetaDeferred.cancel()
                itunesDeferred.cancel()
            }

            val tmdbOutcome = tmdbOutcomeRef.get()
            val cinemetaOutcome = cinemetaOutcomeRef.get()
            val itunesOutcome = itunesOutcomeRef.get()

            val coreComplete = !imdbHadFailure.get() &&
                tmdbOutcome.completed && !tmdbOutcome.hadFailure &&
                cinemetaOutcome.completed && !cinemetaOutcome.hadFailure

            val observedNow = System.currentTimeMillis()
            cacheExpiryMs = when {
                coreComplete && itunesOutcome.completed && !itunesOutcome.hadFailure -> Long.MAX_VALUE
                coreComplete &&
                    itunesOutcome.rateLimited &&
                    !itunesOutcome.nonRateLimitFailure &&
                    itunesOutcome.rateLimitCooldownUntilMs > observedNow ->
                    itunesOutcome.rateLimitCooldownUntilMs
                else -> null
            }

            mergeOnlineProviderResults(
                imdbHits = imdbHits,
                tmdbHits = tmdbOutcome.hits,
                cinemetaHits = cinemetaOutcome.hits,
                itunesHits = itunesOutcome.hits
            )
        }

        val resolvedExpiry = cacheExpiryMs
        if (finalResults.isNotEmpty() && resolvedExpiry != null) {
            if (onlineSearchCache.size >= MAX_ONLINE_CACHE_ENTRIES) {
                onlineSearchCache.clear()
            }
            onlineSearchCache[cacheKey] = CachedOnlineSearch(results = finalResults, expiresAtMs = resolvedExpiry)
        }

        return finalResults
    }

    /**
     * On-demand TMDB `/find/{imdb_id}` detail enricher for external preview modals.
     * When [item.overview] is blank and [item.imdbId] starts with `"tt"`, fetches and backfills
     * full plot overview, TMDB rating, `w780` backdrop, `w500` poster (if missing), genre, and year.
     */
    suspend fun enrichExternalResult(item: GlobalSearchResult): GlobalSearchResult {
        val imdbId = item.imdbId.trim()
        if (item.overview.isNotBlank() || !imdbId.startsWith("tt")) {
            return item
        }

        detailEnrichmentCache[imdbId]?.let { cached ->
            return mergeEnrichedDetails(item, cached)
        }

        val fetched = withTimeoutOrNull(ENRICH_TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                fetchTmdbDetailsByImdbId(item, imdbId)
            }
        } ?: return item

        if (detailEnrichmentCache.size >= MAX_ENRICH_CACHE_ENTRIES) {
            detailEnrichmentCache.clear()
        }
        detailEnrichmentCache[imdbId] = fetched
        return mergeEnrichedDetails(item, fetched)
    }

    /**
     * Clears all in-memory online search, detail enrichment, and series cache entries
     * (call on profile switch or sign-out).
     */
    fun clearCache() {
        onlineSearchCache.clear()
        detailEnrichmentCache.clear()
        seriesMemoryCache.clear()
    }

    // -------------------------------------------------------------------------
    // LOCAL CATALOG SCORING & CACHING
    // -------------------------------------------------------------------------

    private fun getCachedSeries(userEmail: String, seriesId: String): DesktopSeries? {
        val now = System.currentTimeMillis()
        val key = "${userEmail.lowercase()}|$seriesId"
        val cached = seriesMemoryCache[key]
        if (cached != null && (now - cached.loadedAtMs) <= SERIES_CACHE_TTL_MS) {
            return cached.series
        }

        val loaded = DesktopSeriesCache.get(userEmail, seriesId) ?: return null
        seriesMemoryCache[key] = CachedSeriesEntry(loadedAtMs = now, series = loaded)
        return loaded
    }

    private fun scoreMediaItem(
        item: DesktopMediaItem,
        qLower: String,
        qNorm: String,
        qTokens: List<String>,
        extraTitle: String?,
        extraGenres: String?,
        extraOverview: String?,
        extraPeople: String?
    ): Int {
        var bestScore = scorePrimaryTitle(item.title, qLower, qNorm, qTokens)

        if (!extraTitle.isNullOrBlank() && !extraTitle.equals(item.title, ignoreCase = true)) {
            bestScore = bestScore.coerceAtLeast(scorePrimaryTitle(extraTitle, qLower, qNorm, qTokens))
        }

        // Match against cleaned title if the Drive filename/title carries raw scene tags
        if (DesktopOnlineMetadataResolver.isTitleDirty(item.title)) {
            val cleanedTitle = DesktopOnlineMetadataResolver.cleanTitleQuick(item.title)
            if (cleanedTitle.isNotBlank() && !cleanedTitle.equals(item.title, ignoreCase = true)) {
                val cleanedScore = scorePrimaryTitle(cleanedTitle, qLower, qNorm, qTokens)
                if (cleanedScore > 0) {
                    bestScore = bestScore.coerceAtLeast((cleanedScore - 20).coerceAtLeast(500))
                }
            }
        }

        // Inspect streamUrl path segment as a raw filename/path fallback
        val streamFileSegment = extractUrlFileSegment(item.streamUrl)
        if (streamFileSegment.isNotBlank()) {
            val segmentNorm = normalizeText(streamFileSegment)
            if (segmentNorm.contains(qNorm) || (qTokens.isNotEmpty() && allTokensMatchText(qTokens, segmentNorm))) {
                bestScore = bestScore.coerceAtLeast(520)
            }
        }

        // Match against genre(s)
        val combinedGenres = buildString {
            append(item.genre)
            if (!extraGenres.isNullOrBlank()) {
                append(' ')
                append(extraGenres)
            }
        }
        val genreNorm = normalizeText(combinedGenres)
        if (genreNorm.isNotBlank()) {
            if (genreNorm.contains(qNorm)) {
                bestScore = bestScore.coerceAtLeast(360)
            } else if (qTokens.isNotEmpty() && allTokensMatchText(qTokens, genreNorm)) {
                bestScore = bestScore.coerceAtLeast(340)
            }
        }

        // Match against language or release year
        val langNorm = normalizeText(item.language)
        if (langNorm.isNotBlank() && (langNorm == qNorm || (qNorm.length >= 3 && langNorm.startsWith(qNorm)))) {
            bestScore = bestScore.coerceAtLeast(320)
        }
        if (item.releaseYear.isNotBlank() && item.releaseYear == qNorm) {
            bestScore = bestScore.coerceAtLeast(310)
        }

        // Cross-field combined match (e.g., "Dune 2021" or "Hindi Thriller")
        if (qTokens.size >= 2 && bestScore < 420) {
            val combinedMetadata = normalizeText(
                listOfNotNull(
                    item.title,
                    extraTitle,
                    item.genre,
                    extraGenres,
                    item.language,
                    item.releaseYear
                ).joinToString(" ")
            )
            if (allTokensMatchText(qTokens, combinedMetadata)) {
                bestScore = bestScore.coerceAtLeast(420)
            }
        }

        // Secondary match against cached cast/creators or synopsis for TV series
        if (bestScore == 0 && !extraPeople.isNullOrBlank()) {
            val peopleNorm = normalizeText(extraPeople)
            if (peopleNorm.contains(qNorm) || (qTokens.size >= 2 && allTokensMatchText(qTokens, peopleNorm))) {
                bestScore = 260
            }
        }
        if (bestScore == 0 && qNorm.length >= 4 && !extraOverview.isNullOrBlank()) {
            val overviewNorm = normalizeText(extraOverview)
            if (overviewNorm.contains(qNorm)) {
                bestScore = 180
            }
        }

        return bestScore
    }

    private fun scorePrimaryTitle(
        title: String,
        qLower: String,
        qNorm: String,
        qTokens: List<String>
    ): Int {
        if (title.isBlank()) return 0
        val titleLower = title.trim().lowercase()
        val titleNorm = normalizeText(title)
        if (titleNorm.isBlank()) return 0

        if (titleLower == qLower || titleNorm == qNorm) return 1000
        if (titleLower.startsWith(qLower) || titleNorm.startsWith(qNorm)) return 860

        val titleWords = tokenize(titleNorm)
        if (titleWords.any { it.startsWith(qNorm) }) return 760

        if (qTokens.size > 1 && qTokens.all { qt -> titleWords.any { tw -> tw.startsWith(qt) } }) {
            return 720
        }

        if (titleLower.contains(qLower) || titleNorm.contains(qNorm)) return 640

        if (qTokens.size > 1 && allTokensMatchText(qTokens, titleNorm)) return 590

        return 0
    }

    private fun scoreCachedEpisode(
        episode: DesktopEpisode,
        parentSeriesTitle: String,
        parentSeriesRawTitle: String,
        parentTitleScore: Int,
        qLower: String,
        qNorm: String,
        qTokens: List<String>,
        parsedEpisodeQuery: Pair<Int, Int>?
    ): Int {
        var score = 0

        val s = episode.seasonNumber
        val e = episode.episodeNumber
        val paddedSe = "s%02de%02d".format(s, e)
        val compactSe = "s${s}e${e}"
        val paddedSCompactE = "s%02de%d".format(s, e)
        val compactSPaddedE = "s%de%02d".format(s, e)
        val xCompact = "${s}x${e}"
        val xZeroEp = "${s}x%02d".format(e)
        val xPadded = "%02dx%02d".format(s, e)
        val codes = listOf(paddedSe, compactSe, paddedSCompactE, compactSPaddedE, xCompact, xZeroEp, xPadded)

        val exactCodeMatched = (parsedEpisodeQuery != null &&
            parsedEpisodeQuery.first == s &&
            parsedEpisodeQuery.second == e) ||
            codes.any { it == qLower || it == qNorm }

        val prefixCodeMatched = !exactCodeMatched && qNorm.length >= 2 && codes.any { it.startsWith(qNorm) }

        val effectiveParentTitle = episode.seriesTitle.ifBlank { parentSeriesTitle }
        val parentNorm = normalizeText("$effectiveParentTitle $parentSeriesRawTitle")

        // 1. Direct episode code matching (e.g., "S01E08", "S01 E08", "1x08", or "Breaking Bad S01E08")
        if (exactCodeMatched) {
            val queryWithoutCode = EPISODE_CODE_REGEX.replace(qLower, " ")
            val remainingTokens = tokenize(normalizeText(queryWithoutCode))
            val epAndParentNorm = normalizeText("$effectiveParentTitle $parentSeriesRawTitle ${episode.title}")
            score = when {
                remainingTokens.isEmpty() -> 560
                allTokensMatchText(remainingTokens, parentNorm) || allTokensMatchText(remainingTokens, epAndParentNorm) -> 620
                else -> 0
            }
        } else if (prefixCodeMatched) {
            score = score.coerceAtLeast(470)
        }

        // 2. Episode title matching (kept strictly below Movie/Series exact & prefix tiers)
        val epTitle = episode.title.trim()
        if (epTitle.isNotBlank()) {
            val epLower = epTitle.lowercase()
            val epNorm = normalizeText(epTitle)
            if (epNorm.isNotBlank()) {
                val epWords = tokenize(epNorm)
                val titleScore = when {
                    epLower == qLower || epNorm == qNorm -> 560
                    epLower.startsWith(qLower) || epNorm.startsWith(qNorm) -> 490
                    epWords.any { it.startsWith(qNorm) } -> 450
                    epLower.contains(qLower) || epNorm.contains(qNorm) -> 410
                    qTokens.size > 1 && allTokensMatchText(qTokens, epNorm) -> 390
                    else -> 0
                }
                score = score.coerceAtLeast(titleScore)
            }
        }

        // 3. Combined parent series + episode title / code / season-episode text (e.g., "Dark Secrets" or "Dark season 1 episode 8")
        if (qTokens.size >= 2 && score < 520) {
            val combinedEpisodeSearchable = normalizeText(
                "$effectiveParentTitle $parentSeriesRawTitle $epTitle $paddedSe $compactSe $xZeroEp season $s episode $e ep $e"
            )
            if (allTokensMatchText(qTokens, combinedEpisodeSearchable)) {
                val hasNonParentToken = qTokens.any { token -> !parentNorm.contains(token) }
                if (hasNonParentToken) {
                    score = score.coerceAtLeast(520)
                }
            }
        }

        // 4. Parent series title match alone (ranked below the series itself and below direct title/genre hits)
        if (score == 0 && parentTitleScore >= 590) {
            val parentEpisodeTier = when {
                parentTitleScore >= 1000 -> 240
                parentTitleScore >= 850 -> 215
                parentTitleScore >= 720 -> 195
                else -> 175
            }
            score = parentEpisodeTier
        }

        return score
    }

    private fun extractSeasonEpisodePair(input: String): Pair<Int, Int>? {
        val match = EPISODE_CODE_REGEX.find(input) ?: return null
        val s1 = match.groupValues[1].toIntOrNull()
        val e1 = match.groupValues[2].toIntOrNull()
        if (s1 != null && e1 != null) return Pair(s1, e1)

        val s2 = match.groupValues[3].toIntOrNull()
        val e2 = match.groupValues[4].toIntOrNull()
        if (s2 != null && e2 != null) return Pair(s2, e2)

        return null
    }

    private fun extractUrlFileSegment(streamUrl: String): String {
        if (streamUrl.isBlank()) return ""
        val withoutQuery = streamUrl.substringBefore('?').substringBefore('#')
        val lastSegment = withoutQuery.substringAfterLast('/', missingDelimiterValue = "").trim()
        if (lastSegment.isBlank()) return ""
        return try {
            URLDecoder.decode(lastSegment, Charsets.UTF_8.name())
        } catch (_: Exception) {
            lastSegment
        }
    }

    private fun mediaTypeSortOrder(type: SearchMediaType): Int = when (type) {
        SearchMediaType.MOVIE -> 0
        SearchMediaType.TV_SERIES -> 1
        SearchMediaType.EPISODE -> 2
    }

    // -------------------------------------------------------------------------
    // PRIMARY ONLINE ENGINE: KEYLESS IMDB SUGGESTION API
    // -------------------------------------------------------------------------

    private suspend fun searchImdbPrimary(query: String): List<GlobalSearchResult>? {
        return withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                fetchFromImdbPrimary(query)
            }
        }
    }

    private fun parseImdbSuggestionItems(
        items: com.google.gson.JsonArray,
        query: String
    ): List<GlobalSearchResult> {
        val qLower = query.trim().lowercase()
        val qNorm = normalizeText(query)
        val qTokens = tokenize(qNorm)
        val qLeet = normalizeLeetspeak(qNorm)
        val qLeetTokens = tokenize(qLeet)

        val results = ArrayList<GlobalSearchResult>(items.size())
        val seenIds = HashSet<String>()

        for (i in 0 until items.size()) {
            val elem = items.get(i)
            if (elem == null || !elem.isJsonObject) continue
            val item = elem.asJsonObject

            val imdbId = safeString(item, "id").trim()
            // Strictly require canonical video title IDs (ignore actors nm*, companies co*, etc.)
            if (!imdbId.startsWith("tt") || !seenIds.add(imdbId)) continue

            // Strictly filter to movie, tvMovie, tvSeries, or tvMiniSeries
            val qid = safeString(item, "qid").trim()
            val mediaType = when (qid.lowercase()) {
                "movie", "tvmovie" -> SearchMediaType.MOVIE
                "tvseries", "tvminiseries" -> SearchMediaType.TV_SERIES
                else -> continue
            }

            val title = safeString(item, "l").trim()
            if (title.isBlank()) continue

            val yearInt = safeLong(item, "y")
            val year = if (yearInt != null && yearInt in 1880L..2100L) {
                yearInt.toString()
            } else {
                extractFourDigitYear(safeString(item, "yr"))
            }

            val castSubtitle = safeString(item, "s").trim()

            val imageObj = item.get("i")?.takeIf { it.isJsonObject }?.asJsonObject
            var posterUrl = if (imageObj != null) safeString(imageObj, "imageUrl").trim() else ""
            if (posterUrl.contains("._V1_")) {
                posterUrl = posterUrl.replace(IMDB_IMAGE_RESIZE_REGEX, "._V1_FMjpg_UX600_.jpg")
            }

            val directTitleScore = scorePrimaryTitle(title, qLower, qNorm, qTokens)
            val leetTitleNorm = normalizeLeetspeak(normalizeText(title))
            val leetTitleScore = if (qLeet.isNotBlank() && leetTitleNorm.isNotBlank()) {
                scorePrimaryTitle(leetTitleNorm, qLeet, qLeet, qLeetTokens)
            } else {
                0
            }
            val titleScore = maxOf(directTitleScore, leetTitleScore)

            // Inverse IMDb rank boost (lower rank = higher fame, e.g., Se7en 1995 always ranks #1)
            val imdbRank = safeLong(item, "rank") ?: 100_000L
            val rankBoost = maxOf(0, 300 - (ln(imdbRank.coerceAtLeast(1L).toDouble()) * 25.0).toInt())
            val posterBonus = if (posterUrl.isNotBlank()) 25 else 0

            results.add(
                GlobalSearchResult(
                    id = imdbId,
                    title = title,
                    originalTitle = title,
                    mediaType = mediaType,
                    isInDrive = false,
                    year = year,
                    overview = "",
                    rating = 0.0,
                    posterUrl = posterUrl,
                    backdropUrl = "",
                    genre = "",
                    castSubtitle = castSubtitle,
                    imdbId = imdbId,
                    driveMediaItem = null,
                    parentSeriesItem = null,
                    episodeId = null,
                    seasonNumber = null,
                    episodeNumber = null,
                    externalSource = "IMDB",
                    externalId = imdbId,
                    relevanceScore = titleScore + rankBoost + posterBonus
                )
            )
        }

        return results.sortedWith(
            compareByDescending<GlobalSearchResult> { it.relevanceScore }
                .thenBy { it.title.lowercase() }
        )
    }

    private suspend fun fetchFromImdbPrimary(query: String): List<GlobalSearchResult>? {
        val encodedTitle = encodeUrlComponent(query.trim())
        val primaryEndpoint = "https://v3.sg.media-imdb.com/suggestion/x/$encodedTitle.json"
        var jsonText = executeHttpGet(
            endpoint = primaryEndpoint,
            userAgent = USER_AGENT_BROWSER,
            acceptJson = true
        )

        var root = jsonText?.let { raw ->
            try {
                JsonParser.parseString(raw).takeIf { it.isJsonObject }?.asJsonObject
            } catch (_: Exception) {
                null
            }
        }
        var items = root?.get("d")?.takeIf { it.isJsonArray }?.asJsonArray
        val primaryParsed = if (items != null && items.size() > 0) {
            parseImdbSuggestionItems(items, query)
        } else {
            emptyList()
        }
        if (primaryParsed.isNotEmpty()) {
            return primaryParsed
        }

        val slug = query.trim()
            .lowercase()
            .replace(NON_ALNUM_REGEX, "_")
            .trim('_')
        if (slug.isBlank()) return if (root == null) null else emptyList()

        val firstChar = slug.first().let { ch -> if (ch in 'a'..'z' || ch in '0'..'9') ch else 'x' }
        val fallbackEndpoint = "https://v3.sg.media-imdb.com/suggestion/$firstChar/$slug.json"
        jsonText = executeHttpGet(
            endpoint = fallbackEndpoint,
            userAgent = USER_AGENT_BROWSER,
            acceptJson = true
        ) ?: return null

        root = try {
            JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return null

        items = root.get("d")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return parseImdbSuggestionItems(items, query)
    }

    // -------------------------------------------------------------------------
    // SECONDARY ONLINE PROVIDER: TMDB v3 MULTI-SEARCH
    // -------------------------------------------------------------------------

    private suspend fun searchTmdbSecondary(query: String): List<GlobalSearchResult>? {
        return withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                try {
                    fetchFromTmdbMultiSearch(query)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    System.err.println("[DesktopGlobalSearchEngine] TMDb secondary failed: ${e.message}")
                    null
                }
            }
        }
    }

    private suspend fun fetchFromTmdbMultiSearch(query: String): List<GlobalSearchResult>? {
        val encodedQuery = encodeUrlComponent(query)
        val endpoint =
            "https://api.themoviedb.org/3/search/multi?api_key=$TMDB_API_KEY&query=$encodedQuery&include_adult=false&language=en-US&page=1"

        val jsonText = executeHttpGet(
            endpoint = endpoint,
            userAgent = USER_AGENT_DESKTOP,
            acceptJson = true
        ) ?: return null

        val root = try {
            JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return null

        val resultsArray = root.get("results")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()

        val qLower = query.lowercase()
        val qNorm = normalizeText(query)
        val qTokens = tokenize(qNorm)
        val qLeet = normalizeLeetspeak(qNorm)
        val qLeetTokens = tokenize(qLeet)

        val parsed = ArrayList<GlobalSearchResult>(resultsArray.size())
        val seenCanonicalIds = HashSet<String>()

        for (i in 0 until resultsArray.size()) {
            val element = resultsArray.get(i)
            if (element == null || !element.isJsonObject) continue
            val item = element.asJsonObject

            val mediaTypeRaw = safeString(item, "media_type").lowercase()
            if (mediaTypeRaw != "movie" && mediaTypeRaw != "tv") continue

            val tmdbId = safeLong(item, "id") ?: continue
            if (tmdbId <= 0L) continue

            val isMovie = mediaTypeRaw == "movie"
            val mediaType = if (isMovie) SearchMediaType.MOVIE else SearchMediaType.TV_SERIES
            val canonicalId = if (isMovie) "tmdb_movie_$tmdbId" else "tmdb_tv_$tmdbId"
            if (!seenCanonicalIds.add(canonicalId)) continue

            val title = if (isMovie) {
                safeString(item, "title").ifBlank { safeString(item, "original_title") }
            } else {
                safeString(item, "name").ifBlank { safeString(item, "original_name") }
            }.trim()
            if (title.isBlank()) continue

            val originalTitle = if (isMovie) {
                safeString(item, "original_title")
            } else {
                safeString(item, "original_name")
            }.trim()

            val rawDate = if (isMovie) {
                safeString(item, "release_date")
            } else {
                safeString(item, "first_air_date")
            }
            val year = extractFourDigitYear(rawDate)

            val posterPath = safeString(item, "poster_path")
            val posterUrl = if (posterPath.isNotBlank()) "$TMDB_POSTER_BASE$posterPath" else ""

            val backdropPath = safeString(item, "backdrop_path")
            val backdropUrl = if (backdropPath.isNotBlank()) "$TMDB_BACKDROP_BASE$backdropPath" else ""

            val overview = safeString(item, "overview").trim()
            val voteAverage = safeDouble(item, "vote_average")
            val popularity = safeDouble(item, "popularity")

            val genre = extractTmdbGenres(item)

            val directScore = scorePrimaryTitle(title, qLower, qNorm, qTokens)
                .coerceAtLeast(scorePrimaryTitle(originalTitle, qLower, qNorm, qTokens))
            val leetScore = scorePrimaryTitle(normalizeLeetspeak(normalizeText(title)), qLeet, qLeet, qLeetTokens)
            val titleScore = maxOf(directScore, leetScore)
            val positionBonus = (resultsArray.size() - i).coerceAtLeast(0) * 5
            val finitePopularity = if (popularity.isFinite()) popularity else 0.0
            val popularityBonus = finitePopularity.coerceIn(0.0, 100.0).roundToInt()
            val posterBonus = if (posterUrl.isNotBlank()) 25 else 0
            val relevance = titleScore + positionBonus + popularityBonus + posterBonus

            parsed.add(
                GlobalSearchResult(
                    id = canonicalId,
                    title = title,
                    originalTitle = originalTitle,
                    mediaType = mediaType,
                    isInDrive = false,
                    year = year,
                    overview = overview,
                    rating = voteAverage,
                    posterUrl = posterUrl,
                    backdropUrl = backdropUrl,
                    genre = genre,
                    castSubtitle = "",
                    imdbId = "",
                    driveMediaItem = null,
                    parentSeriesItem = null,
                    episodeId = null,
                    seasonNumber = null,
                    episodeNumber = null,
                    externalSource = "TMDB",
                    externalId = canonicalId,
                    relevanceScore = relevance
                )
            )
        }

        return parsed.sortedWith(
            compareByDescending<GlobalSearchResult> { it.relevanceScore }
                .thenByDescending { it.rating }
                .thenBy { it.title.lowercase() }
        )
    }

    // -------------------------------------------------------------------------
    // ON-DEMAND DETAIL ENRICHER: TMDB /find/{imdb_id}
    // -------------------------------------------------------------------------

    private suspend fun fetchTmdbDetailsByImdbId(
        baseItem: GlobalSearchResult,
        imdbId: String
    ): GlobalSearchResult? {
        val encodedImdb = encodeUrlComponent(imdbId)
        val endpoint =
            "https://api.themoviedb.org/3/find/$encodedImdb?api_key=$TMDB_API_KEY&external_source=imdb_id"

        val jsonText = executeHttpGet(
            endpoint = endpoint,
            userAgent = USER_AGENT_DESKTOP,
            acceptJson = true
        ) ?: return null

        val root = try {
            JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return null

        val movieResults = root.get("movie_results")?.takeIf { it.isJsonArray }?.asJsonArray
        val tvResults = root.get("tv_results")?.takeIf { it.isJsonArray }?.asJsonArray

        val firstMovie = movieResults?.takeIf { it.size() > 0 }?.get(0)?.takeIf { it.isJsonObject }?.asJsonObject
        val firstTv = tvResults?.takeIf { it.size() > 0 }?.get(0)?.takeIf { it.isJsonObject }?.asJsonObject

        val matchedObj = when (baseItem.mediaType) {
            SearchMediaType.TV_SERIES -> firstTv ?: firstMovie
            else -> firstMovie ?: firstTv
        } ?: return null

        val overview = safeString(matchedObj, "overview").trim()
        val rating = safeDouble(matchedObj, "vote_average")
        val backdropPath = safeString(matchedObj, "backdrop_path")
        val backdropUrl = if (backdropPath.isNotBlank()) "$TMDB_BACKDROP_BASE$backdropPath" else ""
        val posterPath = safeString(matchedObj, "poster_path")
        val posterUrl = if (posterPath.isNotBlank()) "$TMDB_POSTER_BASE$posterPath" else ""
        val genre = extractTmdbGenres(matchedObj)
        val rawDate = safeString(matchedObj, "release_date").ifBlank { safeString(matchedObj, "first_air_date") }
        val year = extractFourDigitYear(rawDate)

        return baseItem.copy(
            overview = overview,
            rating = rating,
            backdropUrl = backdropUrl,
            posterUrl = posterUrl,
            genre = genre,
            year = year
        )
    }

    private fun mergeEnrichedDetails(
        item: GlobalSearchResult,
        enriched: GlobalSearchResult
    ): GlobalSearchResult {
        val resolvedPoster = item.posterUrl.ifBlank { enriched.posterUrl }
        val resolvedFallback = listOfNotNull(
            item.fallbackPosterUrl?.takeIf { it.isNotBlank() },
            enriched.posterUrl.takeIf { it.isNotBlank() }
        ).firstOrNull { it != resolvedPoster }

        return item.copy(
            overview = item.overview.ifBlank { enriched.overview },
            rating = if (item.rating > 0.0) item.rating else enriched.rating,
            backdropUrl = item.backdropUrl.ifBlank { enriched.backdropUrl },
            posterUrl = resolvedPoster,
            fallbackPosterUrl = resolvedFallback,
            genre = item.genre.ifBlank { enriched.genre },
            year = item.year.ifBlank { enriched.year }
        )
    }

    private fun extractTmdbGenres(item: JsonObject): String {
        val genreIds = item.get("genre_ids")?.takeIf { it.isJsonArray }?.asJsonArray ?: return ""
        val mapped = ArrayList<String>(3)
        for (idx in 0 until genreIds.size()) {
            val elem = genreIds.get(idx)
            val id = elem?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asIntOrNull() ?: continue
            val name = TMDB_GENRE_MAP[id] ?: continue
            if (name !in mapped) {
                mapped.add(name)
                if (mapped.size >= 3) break
            }
        }
        return mapped.joinToString(" • ")
    }

    // -------------------------------------------------------------------------
    // TERTIARY FALLBACK: PARALLEL CINEMETA (MOVIE + SERIES)
    // -------------------------------------------------------------------------

    private suspend fun fetchFromCinemetaFallback(query: String): List<GlobalSearchResult> =
        fetchFromCinemetaFallbackWithStatus(query).first

    private suspend fun fetchFromCinemetaFallbackWithStatus(
        query: String,
        onPartialHits: (List<GlobalSearchResult>) -> Unit = {}
    ): Pair<List<GlobalSearchResult>, Boolean> = supervisorScope {
        val moviesRef = AtomicReference<List<GlobalSearchResult>?>(null)
        val seriesRef = AtomicReference<List<GlobalSearchResult>?>(null)
        val partialLock = Any()

        fun publishPartial() {
            synchronized(partialLock) {
                val combined = moviesRef.get().orEmpty() + seriesRef.get().orEmpty()
                if (combined.isNotEmpty()) {
                    onPartialHits(deduplicateCinemetaResults(combined))
                }
            }
        }

        val cinemetaMoviesDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                fetchFromCinemeta(query = query, isSeries = false)
            }?.also {
                moviesRef.set(it)
                publishPartial()
            }
        }

        val cinemetaSeriesDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                fetchFromCinemeta(query = query, isSeries = true)
            }?.also {
                seriesRef.set(it)
                publishPartial()
            }
        }

        val moviesRes = runCatching { cinemetaMoviesDeferred.await() }.getOrNull()
        val seriesRes = runCatching { cinemetaSeriesDeferred.await() }.getOrNull()
        val hadFailure = moviesRes == null || seriesRes == null
        val combined = moviesRef.get().orEmpty() + seriesRef.get().orEmpty()
        deduplicateCinemetaResults(combined) to hadFailure
    }

    private suspend fun fetchFromCinemeta(
        query: String,
        isSeries: Boolean
    ): List<GlobalSearchResult>? {
        val catalogType = if (isSeries) "series" else "movie"
        val mediaType = if (isSeries) SearchMediaType.TV_SERIES else SearchMediaType.MOVIE
        val encodedQuery = encodeUrlComponent(query)
        val endpoint = "https://v3-cinemeta.strem.io/catalog/$catalogType/top/search=$encodedQuery.json"

        val jsonText = executeHttpGet(
            endpoint = endpoint,
            userAgent = USER_AGENT_DESKTOP,
            acceptJson = true
        ) ?: return null

        val root = try {
            JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return null

        val metas = root.get("metas")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()

        val qLower = query.lowercase()
        val qNorm = normalizeText(query)
        val qTokens = tokenize(qNorm)

        val results = ArrayList<GlobalSearchResult>(metas.size().coerceAtMost(25))
        val limit = metas.size().coerceAtMost(25)

        for (i in 0 until limit) {
            val elem = metas.get(i)
            if (elem == null || !elem.isJsonObject) continue
            val meta = elem.asJsonObject

            val title = safeString(meta, "name").trim()
            if (title.isBlank()) continue

            val rawId = safeString(meta, "id")
                .ifBlank { safeString(meta, "imdb_id") }
                .trim()
            val canonicalId = if (rawId.isNotBlank()) {
                rawId
            } else {
                "cinemeta_${catalogType}_${normalizeText(title).replace(' ', '_')}_$i"
            }

            val releaseRaw = safeString(meta, "releaseInfo").ifBlank { safeString(meta, "year") }
            val year = extractFourDigitYear(releaseRaw)
            val posterUrl = safeString(meta, "poster").trim()
            val backdropUrl = safeString(meta, "background").trim()
            val overview = safeString(meta, "description").trim()
            val rating = safeDouble(meta, "imdbRating")
            val genre = extractStringArrayGenres(meta)
            val resolvedImdbId = if (canonicalId.startsWith("tt")) canonicalId else ""

            val titleScore = scorePrimaryTitle(title, qLower, qNorm, qTokens)
            val rankBonus = (limit - i) * 4
            val metadataBonus = (if (posterUrl.isNotBlank()) 20 else 0) + (if (overview.isNotBlank()) 10 else 0)

            results.add(
                GlobalSearchResult(
                    id = canonicalId,
                    title = title,
                    originalTitle = title,
                    mediaType = mediaType,
                    isInDrive = false,
                    year = year,
                    overview = overview,
                    rating = rating,
                    posterUrl = posterUrl,
                    backdropUrl = backdropUrl,
                    genre = genre,
                    castSubtitle = "",
                    imdbId = resolvedImdbId,
                    driveMediaItem = null,
                    parentSeriesItem = null,
                    episodeId = null,
                    seasonNumber = null,
                    episodeNumber = null,
                    externalSource = "CINEMETA",
                    externalId = canonicalId,
                    relevanceScore = titleScore + rankBonus + metadataBonus
                )
            )
        }

        return results
    }

    private fun deduplicateCinemetaResults(hits: List<GlobalSearchResult>): List<GlobalSearchResult> {
        val byKey = LinkedHashMap<String, GlobalSearchResult>()

        for (candidate in hits) {
            val normTitle = normalizeText(candidate.title)
            if (normTitle.isBlank()) continue

            val canonicalExt = candidate.imdbId.trim().ifBlank {
                candidate.externalId.trim().takeIf { it.isNotBlank() && !it.startsWith("cinemeta_") }.orEmpty()
            }
            val dedupeKey = if (canonicalExt.isNotBlank()) {
                "${candidate.mediaType.name}|id|${canonicalExt.lowercase()}"
            } else {
                "${candidate.mediaType.name}|title|$normTitle|${candidate.year.trim()}"
            }

            val existing = byKey[dedupeKey]
            if (existing == null) {
                byKey[dedupeKey] = candidate
            } else {
                byKey[dedupeKey] = existing.copy(
                    year = existing.year.ifBlank { candidate.year },
                    overview = existing.overview.ifBlank { candidate.overview },
                    rating = if (existing.rating > 0.0) existing.rating else candidate.rating,
                    posterUrl = existing.posterUrl.ifBlank { candidate.posterUrl },
                    backdropUrl = existing.backdropUrl.ifBlank { candidate.backdropUrl },
                    genre = existing.genre.ifBlank { candidate.genre },
                    imdbId = existing.imdbId.ifBlank { candidate.imdbId },
                    relevanceScore = maxOf(existing.relevanceScore, candidate.relevanceScore)
                )
            }
        }

        return byKey.values.sortedWith(
            compareByDescending<GlobalSearchResult> { it.relevanceScore }
                .thenByDescending { it.rating }
                .thenBy { it.title.lowercase() }
        )
    }

    // -------------------------------------------------------------------------
    // QUATERNARY FALLBACK: ITUNES SEARCH API + MULTI-PROVIDER MERGER
    // -------------------------------------------------------------------------

    private data class ItunesSearchOutcome(
        val hits: List<GlobalSearchResult>,
        val hadFailure: Boolean,
        val rateLimited: Boolean = false,
        val nonRateLimitFailure: Boolean = false,
        val rateLimitCooldownUntilMs: Long = 0L
    )

    private data class ItunesFetchStatus(
        val hits: List<GlobalSearchResult>?,
        val rateLimited: Boolean = false,
        val cooldownUntilMs: Long = 0L
    )

    private suspend fun searchItunesFallback(query: String): List<GlobalSearchResult> =
        searchItunesFallbackWithStatus(query).hits

    private suspend fun searchItunesFallbackWithStatus(
        query: String,
        onPartialHits: (List<GlobalSearchResult>) -> Unit = {}
    ): ItunesSearchOutcome = supervisorScope {
        val observedCooldownUntil = itunesRateLimitedUntilMs.get()
        if (System.currentTimeMillis() < observedCooldownUntil) {
            return@supervisorScope ItunesSearchOutcome(
                hits = emptyList(),
                hadFailure = true,
                rateLimited = true,
                nonRateLimitFailure = false,
                rateLimitCooldownUntilMs = observedCooldownUntil
            )
        }

        val moviesRef = AtomicReference<List<GlobalSearchResult>?>(null)
        val seriesRef = AtomicReference<List<GlobalSearchResult>?>(null)
        val partialLock = Any()

        fun publishPartial() {
            synchronized(partialLock) {
                val combined = moviesRef.get().orEmpty() + seriesRef.get().orEmpty()
                if (combined.isNotEmpty()) {
                    onPartialHits(combined)
                }
            }
        }

        val moviesDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                fetchFromItunesWithStatus(query = query, isSeries = false)
            }?.also { status ->
                status.hits?.let {
                    moviesRef.set(it)
                    publishPartial()
                }
            }
        }
        val seriesDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                fetchFromItunesWithStatus(query = query, isSeries = true)
            }?.also { status ->
                status.hits?.let {
                    seriesRef.set(it)
                    publishPartial()
                }
            }
        }
        val moviesStatus = runCatching { moviesDeferred.await() }.getOrNull()
        val seriesStatus = runCatching { seriesDeferred.await() }.getOrNull()
        val moviesRes = moviesStatus?.hits
        val seriesRes = seriesStatus?.hits
        val moviesRateLimited = moviesStatus?.rateLimited == true
        val seriesRateLimited = seriesStatus?.rateLimited == true
        val rateLimited = moviesRateLimited || seriesRateLimited
        val moviesFailedOther = moviesRes == null && !moviesRateLimited
        val seriesFailedOther = seriesRes == null && !seriesRateLimited
        val nonRateLimitFailure = moviesFailedOther || seriesFailedOther
        val hadFailure = moviesRes == null || seriesRes == null
        val cooldownDeadline = maxOf(
            moviesStatus?.cooldownUntilMs ?: 0L,
            seriesStatus?.cooldownUntilMs ?: 0L
        )
        ItunesSearchOutcome(
            hits = moviesRef.get().orEmpty() + seriesRef.get().orEmpty(),
            hadFailure = hadFailure,
            rateLimited = rateLimited,
            nonRateLimitFailure = nonRateLimitFailure,
            rateLimitCooldownUntilMs = cooldownDeadline
        )
    }

    private suspend fun fetchFromItunesWithStatus(
        query: String,
        isSeries: Boolean
    ): ItunesFetchStatus {
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
        val mediaParam = if (isSeries) "tvShow" else "movie"
        val endpoint = "https://itunes.apple.com/search?term=$encoded&media=$mediaParam&limit=5"

        val httpRes = executeHttpGetWithStatus(
            endpoint = endpoint,
            userAgent = "ClotubeDesktop/2.1",
            acceptJson = true
        )
        if (httpRes.statusCode == 429) {
            val cooldownDeadline = System.currentTimeMillis() + 60_000L
            itunesRateLimitedUntilMs.set(cooldownDeadline)
            return ItunesFetchStatus(hits = null, rateLimited = true, cooldownUntilMs = cooldownDeadline)
        }
        val jsonText = httpRes.body ?: return ItunesFetchStatus(hits = null)

        val root = try {
            JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return ItunesFetchStatus(hits = null)

        val resultsArray = root.get("results")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: return ItunesFetchStatus(hits = null)
        val mediaType = if (isSeries) SearchMediaType.TV_SERIES else SearchMediaType.MOVIE

        val qLower = query.lowercase()
        val qNorm = normalizeText(query)
        val qTokens = tokenize(qNorm)

        val parsed = ArrayList<GlobalSearchResult>(resultsArray.size())
        val seenKeys = HashSet<String>()

        for (i in 0 until resultsArray.size()) {
            val item = resultsArray.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val rawTitle = if (isSeries) {
                safeString(item, "collectionName").ifBlank { safeString(item, "trackName") }
            } else {
                safeString(item, "trackName").ifBlank { safeString(item, "collectionName") }
            }.trim()
            if (rawTitle.isBlank()) continue

            val cleanTitle = if (isSeries) {
                rawTitle.replace(Regex("(?i),?\\s*(Season|Series|Complete)\\s*\\d+.*$"), "").trim()
            } else {
                rawTitle
            }
            if (cleanTitle.isBlank()) continue

            val titleNorm = normalizeText(cleanTitle)
            if (titleNorm.isBlank()) continue

            val rawArt = safeString(item, "artworkUrl100").trim()
            val posterUrl = if (rawArt.isNotBlank()) rawArt.replace("100x100bb", "600x900bb") else ""
            if (posterUrl.isBlank()) continue

            val isSeasonEntry = isSeries && rawTitle != cleanTitle
            val releaseDate = safeString(item, "releaseDate")
            val year = if (isSeries) "" else extractFourDigitYear(releaseDate)
            val genre = safeString(item, "primaryGenreName").replace("&", "•").trim()
            val overview = safeString(item, "longDescription").ifBlank { safeString(item, "shortDescription") }.trim()
            val itunesId = safeLong(item, if (isSeries) "collectionId" else "trackId")
                ?: safeLong(item, "trackId")
                ?: safeLong(item, "collectionId")
            val dedupeKey = if (isSeries) {
                "tv|$titleNorm"
            } else if (itunesId != null && itunesId > 0L) {
                "movie|id|$itunesId"
            } else {
                "movie|title|$titleNorm|$year"
            }
            if (!seenKeys.add(dedupeKey)) continue

            // For iTunes TV search, season-level collectionId/releaseDate must never act as verified series identity
            val canonicalId = if (isSeries) {
                if (isSeasonEntry) {
                    "itunes_tv_season_${itunesId ?: "${titleNorm.replace(' ', '_')}_$i"}"
                } else {
                    "itunes_tv_unverified_${itunesId ?: "${titleNorm.replace(' ', '_')}_$i"}"
                }
            } else if (itunesId != null && itunesId > 0L) {
                "itunes_movie_$itunesId"
            } else {
                "itunes_movie_${titleNorm.replace(' ', '_')}_$i"
            }

            val titleScore = scorePrimaryTitle(cleanTitle, qLower, qNorm, qTokens)
            parsed.add(
                GlobalSearchResult(
                    id = canonicalId,
                    title = cleanTitle,
                    originalTitle = cleanTitle,
                    mediaType = mediaType,
                    isInDrive = false,
                    year = year,
                    overview = overview,
                    rating = 0.0,
                    posterUrl = posterUrl,
                    backdropUrl = "",
                    genre = genre,
                    castSubtitle = "",
                    imdbId = "",
                    driveMediaItem = null,
                    parentSeriesItem = null,
                    episodeId = null,
                    seasonNumber = null,
                    episodeNumber = null,
                    externalSource = if (isSeries) "ITUNES_SEASON" else "ITUNES",
                    externalId = if (isSeries) "" else canonicalId,
                    relevanceScore = titleScore + (resultsArray.size() - i) * 3
                )
            )
        }

        return ItunesFetchStatus(hits = parsed)
    }

    private fun collectProviderIds(res: GlobalSearchResult): LinkedHashSet<String> {
        val ids = LinkedHashSet<String>()
        if (res.externalSource.equals("ITUNES_SEASON", ignoreCase = true)) {
            return ids
        }
        if (res.id.isNotBlank()) ids.add(res.id.trim())
        if (res.externalId.isNotBlank()) ids.add(res.externalId.trim())
        if (res.imdbId.isNotBlank()) ids.add(res.imdbId.trim())
        for (pid in res.matchedProviderIds) {
            if (pid.isNotBlank()) ids.add(pid.trim())
        }
        return ids
    }

    private fun mergeOnlineProviderResults(
        imdbHits: List<GlobalSearchResult>,
        tmdbHits: List<GlobalSearchResult>,
        cinemetaHits: List<GlobalSearchResult>,
        itunesHits: List<GlobalSearchResult>
    ): List<GlobalSearchResult> {
        data class MergedBucket(
            var primary: GlobalSearchResult,
            var tmdbExternalId: String? = primary.externalId
                .takeIf { primary.externalSource.equals("TMDB", ignoreCase = true) && it.isNotBlank() },
            val secondaryPosters: LinkedHashSet<String> = linkedSetOf(),
            val providerIds: LinkedHashSet<String> = collectProviderIds(primary)
        )

        val buckets = ArrayList<MergedBucket>()

        fun titlesMatchStrong(bucket: MergedBucket, b: GlobalSearchResult): Boolean {
            val a = bucket.primary
            if (a.mediaType != b.mediaType) return false
            if (a.imdbId.isNotBlank() && b.imdbId.isNotBlank()) {
                return a.imdbId.equals(b.imdbId, ignoreCase = true)
            }
            if (bucket.tmdbExternalId != null &&
                b.externalSource.equals("TMDB", ignoreCase = true) &&
                b.externalId.isNotBlank()
            ) {
                return bucket.tmdbExternalId.equals(b.externalId, ignoreCase = true)
            }
            val aNorm = normalizeIdentityTitle(a.title)
            val bNorm = normalizeIdentityTitle(b.title)
            val aOrigNorm = normalizeIdentityTitle(a.originalTitle)
            val bOrigNorm = normalizeIdentityTitle(b.originalTitle)
            val titleMatches = (aNorm.isNotBlank() && (aNorm == bNorm || aNorm == bOrigNorm)) ||
                (aOrigNorm.isNotBlank() && (aOrigNorm == bNorm || aOrigNorm == bOrigNorm))
            if (!titleMatches) return false

            // Require an exact 4-digit release year match before merging records without a shared canonical ID
            val y1 = a.year.toIntOrNull() ?: return false
            val y2 = b.year.toIntOrNull() ?: return false
            return y1 == y2
        }

        fun mergeInto(bucket: MergedBucket, candidate: GlobalSearchResult) {
            val base = bucket.primary
            bucket.providerIds.addAll(collectProviderIds(candidate))
            val primaryPoster = base.posterUrl.ifBlank { candidate.posterUrl }
            if (candidate.posterUrl.isNotBlank() && candidate.posterUrl != primaryPoster) {
                bucket.secondaryPosters.add(candidate.posterUrl)
            }
            candidate.fallbackPosterUrl?.takeIf { it.isNotBlank() && it != primaryPoster }?.let {
                bucket.secondaryPosters.add(it)
            }

            if (bucket.tmdbExternalId == null &&
                candidate.externalSource.equals("TMDB", ignoreCase = true) &&
                candidate.externalId.isNotBlank()
            ) {
                bucket.tmdbExternalId = candidate.externalId
            }

            bucket.primary = base.copy(
                originalTitle = base.originalTitle.ifBlank { candidate.originalTitle },
                year = base.year.ifBlank { candidate.year },
                overview = base.overview.ifBlank { candidate.overview },
                rating = if (base.rating > 0.0) base.rating else candidate.rating,
                posterUrl = primaryPoster,
                backdropUrl = base.backdropUrl.ifBlank { candidate.backdropUrl },
                genre = base.genre.ifBlank { candidate.genre },
                castSubtitle = base.castSubtitle.ifBlank { candidate.castSubtitle },
                imdbId = base.imdbId.ifBlank { candidate.imdbId },
                relevanceScore = maxOf(base.relevanceScore, candidate.relevanceScore)
            )
        }

        fun findBestBucket(
            candidate: GlobalSearchResult,
            batchTitleCounts: Map<Pair<String, SearchMediaType>, Int>
        ): MergedBucket? {
            if (candidate.imdbId.isNotBlank()) {
                val idMatch = buckets.firstOrNull {
                    it.primary.mediaType == candidate.mediaType &&
                        it.primary.imdbId.equals(candidate.imdbId, ignoreCase = true)
                }
                if (idMatch != null) return idMatch
            }
            if (candidate.externalSource.equals("TMDB", ignoreCase = true) && candidate.externalId.isNotBlank()) {
                val tmdbMatch = buckets.firstOrNull {
                    it.primary.mediaType == candidate.mediaType &&
                        it.tmdbExternalId != null &&
                        it.tmdbExternalId.equals(candidate.externalId, ignoreCase = true)
                }
                if (tmdbMatch != null) return tmdbMatch
            }

            // Reject title fallback when the current provider itself returned multiple hits with the same title
            val candTitleCount = batchTitleCounts[Pair(normalizeIdentityTitle(candidate.title), candidate.mediaType)] ?: 0
            if (candTitleCount > 1) return null

            val titleMatches = buckets.filter { titlesMatchStrong(it, candidate) }
            return if (titleMatches.size == 1) titleMatches.first() else null
        }

        fun mergeBatch(
            hits: List<GlobalSearchResult>,
            allowNewBuckets: Boolean
        ) {
            val batchTitleCounts = hits.groupingBy { Pair(normalizeIdentityTitle(it.title), it.mediaType) }.eachCount()
            for (hit in hits) {
                val existing = findBestBucket(hit, batchTitleCounts)
                if (existing != null) {
                    mergeInto(existing, hit)
                } else if (allowNewBuckets) {
                    buckets.add(MergedBucket(primary = hit))
                }
            }
        }

        // 1. Seed with IMDb (Primary)
        mergeBatch(imdbHits, allowNewBuckets = true)

        // 2. Merge TMDb (Secondary)
        mergeBatch(tmdbHits, allowNewBuckets = true)

        // 3. Merge Cinemeta (Fallback 1)
        mergeBatch(cinemetaHits, allowNewBuckets = true)

        // 4. Merge iTunes (Fallback 2): standalone fallback for all hits when primary providers returned nothing; otherwise exclude unverified TV season rows
        val standaloneFallbackOnly = buckets.isEmpty()
        val eligibleItunesHits = if (standaloneFallbackOnly) {
            itunesHits
        } else {
            itunesHits.filterNot { it.externalSource.equals("ITUNES_SEASON", ignoreCase = true) }
        }
        mergeBatch(eligibleItunesHits, allowNewBuckets = standaloneFallbackOnly)

        return buckets.map { bucket ->
            val base = bucket.primary
            val resolvedFallback = bucket.secondaryPosters.firstOrNull { it != base.posterUrl }
                ?: base.fallbackPosterUrl?.takeIf { it.isNotBlank() && it != base.posterUrl }
            base.copy(
                fallbackPosterUrl = resolvedFallback,
                matchedProviderIds = bucket.providerIds.toSet()
            )
        }.sortedWith(
            compareByDescending<GlobalSearchResult> { it.relevanceScore }
                .thenByDescending { it.rating }
                .thenBy { it.title.lowercase() }
        )
    }

    /**
     * Normalizes common cinematic leetspeak spellings (e.g. `se7en` <-> `seven`, `m3gan` <-> `megan`,
     * `fant4stic` <-> `fantastic`, `f1ght` <-> `fight`) so queries match iconic stylized titles.
     */
    private fun normalizeLeetspeak(normalized: String): String {
        if (normalized.isBlank()) return ""
        return normalized.split(' ').joinToString(" ") { token ->
            when (token) {
                "se7en" -> "seven"
                "fant4stic" -> "fantastic"
                "m3gan" -> "megan"
                "s1m0ne" -> "simone"
                "l33t" -> "leet"
                else -> {
                    val hasLetter = token.any { it in 'a'..'z' }
                    val hasDigit = token.any { it in '0'..'9' }
                    if (!hasLetter || !hasDigit) {
                        token
                    } else {
                        val sb = StringBuilder(token.length)
                        for (idx in token.indices) {
                            val c = token[idx]
                            val mapped = when (c) {
                                '0' -> 'o'
                                '1' -> 'i'
                                '3' -> 'e'
                                '4' -> 'a'
                                '5' -> 's'
                                '7' -> 't'
                                else -> c
                            }
                            sb.append(mapped)
                        }
                        sb.toString()
                    }
                }
            }
        }
    }

    private fun extractStringArrayGenres(obj: JsonObject): String {
        val genresElement = obj.get("genres") ?: obj.get("genre") ?: return ""
        if (!genresElement.isJsonArray) return ""
        val arr = genresElement.asJsonArray
        val list = ArrayList<String>(3)
        for (i in 0 until arr.size()) {
            val item = arr.get(i)
            val text = item?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim().orEmpty()
            if (text.isNotBlank() && text !in list) {
                list.add(text)
                if (list.size >= 3) break
            }
        }
        return list.joinToString(" • ")
    }

    // -------------------------------------------------------------------------
    // HTTP & JSON UTILITIES
    // -------------------------------------------------------------------------

    private data class HttpGetResponse(
        val body: String?,
        val statusCode: Int
    )

    private suspend fun executeHttpGet(
        endpoint: String,
        userAgent: String,
        acceptJson: Boolean
    ): String? = executeHttpGetWithStatus(endpoint, userAgent, acceptJson).body

    private suspend fun executeHttpGetWithStatus(
        endpoint: String,
        userAgent: String,
        acceptJson: Boolean
    ): HttpGetResponse = suspendCancellableCoroutine { cont ->
        val connRef = AtomicReference<HttpURLConnection?>(null)
        val taskRef = AtomicReference<FutureTask<Unit>?>(null)
        val task = FutureTask<Unit> {
            if (!cont.isActive) return@FutureTask
            try {
                val url = URI(endpoint).toURL()
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = HTTP_CONNECT_TIMEOUT_MS
                    readTimeout = HTTP_READ_TIMEOUT_MS
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", userAgent)
                    if (acceptJson) {
                        setRequestProperty("Accept", "application/json")
                    }
                }
                connRef.set(connection)
                if (!cont.isActive) {
                    return@FutureTask
                }

                val code = connection.responseCode
                val body = if (code in 200..299) {
                    connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } else {
                    null
                }
                if (cont.isActive) {
                    cont.resume(HttpGetResponse(body = body, statusCode = code))
                }
            } catch (e: Exception) {
                if (cont.isActive) {
                    val providerHost = runCatching { URI(endpoint).host }.getOrNull().orEmpty().ifBlank { "provider" }
                    System.err.println("[DesktopGlobalSearchEngine] HTTP GET failed ($providerHost: ${e::class.simpleName})")
                    cont.resume(HttpGetResponse(body = null, statusCode = -1))
                }
            } finally {
                runCatching { connRef.getAndSet(null)?.disconnect() }
            }
        }
        taskRef.set(task)
        cont.invokeOnCancellation {
            runCatching {
                taskRef.get()?.let { queued ->
                    queued.cancel(false)
                    httpExecutor.remove(queued)
                }
            }
            runCatching { connRef.get()?.disconnect() }
        }
        if (!cont.isActive) {
            return@suspendCancellableCoroutine
        }
        try {
            httpExecutor.execute(task)
        } catch (e: Exception) {
            if (cont.isActive) {
                System.err.println("[DesktopGlobalSearchEngine] HTTP dispatch failed (${e::class.simpleName})")
                cont.resume(HttpGetResponse(body = null, statusCode = -1))
            }
            return@suspendCancellableCoroutine
        }
        if (!cont.isActive) {
            runCatching {
                task.cancel(false)
                httpExecutor.remove(task)
                connRef.get()?.disconnect()
            }
        }
    }

    private fun encodeUrlComponent(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    private fun normalizeText(text: String): String {
        if (text.isBlank()) return ""
        return text.lowercase()
            .replace(NON_ALNUM_REGEX, " ")
            .trim()
    }

    private fun normalizeIdentityTitle(text: String): String {
        if (text.isBlank()) return ""
        return text.lowercase()
            .replace(UNICODE_NON_ALNUM_REGEX, " ")
            .trim()
    }

    private fun tokenize(normalized: String): List<String> {
        if (normalized.isBlank()) return emptyList()
        return normalized.split(' ').filter { it.isNotBlank() }
    }

    private fun allTokensMatchText(tokens: List<String>, normalizedText: String): Boolean {
        if (tokens.isEmpty() || normalizedText.isBlank()) return false
        return tokens.all { token -> normalizedText.contains(token) }
    }

    private fun extractFourDigitYear(raw: String): String {
        if (raw.isBlank()) return ""
        return FOUR_DIGIT_YEAR_REGEX.find(raw)?.groupValues?.getOrNull(1) ?: ""
    }

    private fun safeString(obj: JsonObject, key: String): String {
        val elem = obj.get(key) ?: return ""
        return if (!elem.isJsonNull && elem.isJsonPrimitive) {
            try {
                elem.asString ?: ""
            } catch (_: Exception) {
                ""
            }
        } else {
            ""
        }
    }

    private fun safeLong(obj: JsonObject, key: String): Long? {
        val elem = obj.get(key) ?: return null
        if (elem.isJsonNull || !elem.isJsonPrimitive) return null
        return try {
            elem.asLong
        } catch (_: Exception) {
            try {
                elem.asString?.trim()?.toLongOrNull()
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun safeDouble(obj: JsonObject, key: String): Double {
        val elem = obj.get(key) ?: return 0.0
        if (elem.isJsonNull || !elem.isJsonPrimitive) return 0.0
        val parsed = try {
            elem.asDouble
        } catch (_: Exception) {
            try {
                elem.asString?.trim()?.toDoubleOrNull() ?: 0.0
            } catch (_: Exception) {
                0.0
            }
        }
        return if (parsed.isFinite()) parsed else 0.0
    }

    private fun JsonElement.asIntOrNull(): Int? {
        return try {
            this.asInt
        } catch (_: Exception) {
            try {
                this.asString?.trim()?.toIntOrNull()
            } catch (_: Exception) {
                null
            }
        }
    }
}
