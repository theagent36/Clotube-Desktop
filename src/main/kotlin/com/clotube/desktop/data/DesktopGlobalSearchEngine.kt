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
import kotlinx.coroutines.async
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

    private const val PROVIDER_TIMEOUT_MS = 4500L
    private const val ENRICH_TIMEOUT_MS = 3500L
    private const val HTTP_CONNECT_TIMEOUT_MS = 3500
    private const val HTTP_READ_TIMEOUT_MS = 3500
    private const val ONLINE_DEBOUNCE_MS = 250L
    private const val MAX_ONLINE_CACHE_ENTRIES = 250
    private const val MAX_ENRICH_CACHE_ENTRIES = 300
    private const val SERIES_CACHE_TTL_MS = 30_000L
    private const val DISCOVER_CACHE_TTL_MS = 15 * 60_000L

    private const val USER_AGENT_DESKTOP = "Clotube-Desktop/1.0"
    private const val USER_AGENT_BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"

    data class DiscoverBrowseFeeds(
        val trendingNow: List<GlobalSearchResult>,
        val popularSeries: List<GlobalSearchResult>
    )

    private data class CachedOnlineSearch(
        val results: List<GlobalSearchResult>,
        val expiresAtMs: Long
    )

    private data class CachedDiscoverFeeds(
        val feeds: DiscoverBrowseFeeds,
        val expiresAtMs: Long
    )

    private val onlineSearchCache = ConcurrentHashMap<String, CachedOnlineSearch>()
    private val discoverFeedsCache = ConcurrentHashMap<String, CachedDiscoverFeeds>()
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
    private val QUERY_STOPWORDS = setOf("the", "a", "an", "and", "of", "in", "on", "at", "to", "for", "with")

    internal enum class SearchMediaHint {
        NONE,
        MOVIE_PREFERRED,
        SERIES_PREFERRED
    }

    internal data class GenreMapping(
        val cinemetaName: String,
        val tmdbMovieId: Int?,
        val tmdbTvId: Int?
    )

    internal data class ParsedSearchIntent(
        val rawQuery: String,
        val mediaHint: SearchMediaHint,
        val matchedGenres: List<GenreMapping>,
        val cleanedEntityQuery: String,
        val isPureGenreQuery: Boolean,
        val coreSubjectQuery: String
    )

    private val SERIES_HINT_TOKENS = setOf("series", "show", "shows", "tv", "webseries")
    private val MOVIE_HINT_TOKENS = setOf("movie", "movies", "film", "films")
    private val INTENT_STRIP_TOKENS = setOf(
        "movie", "movies", "series", "show", "shows", "tv", "webseries", "film", "films",
        "best", "top", "popular", "latest", "new", "all", "watch",
        "by", "of", "with", "starring", "actor", "actress", "director"
    )

    private val GENRE_ACTION = GenreMapping("Action", tmdbMovieId = 28, tmdbTvId = 10759)
    private val GENRE_ADVENTURE = GenreMapping("Adventure", tmdbMovieId = 12, tmdbTvId = 10759)
    private val GENRE_ANIMATION = GenreMapping("Animation", tmdbMovieId = 16, tmdbTvId = 16)
    private val GENRE_BIOGRAPHY = GenreMapping("Biography", tmdbMovieId = 36, tmdbTvId = null)
    private val GENRE_COMEDY = GenreMapping("Comedy", tmdbMovieId = 35, tmdbTvId = 35)
    private val GENRE_CRIME = GenreMapping("Crime", tmdbMovieId = 80, tmdbTvId = 80)
    private val GENRE_DOCUMENTARY = GenreMapping("Documentary", tmdbMovieId = 99, tmdbTvId = 99)
    private val GENRE_DRAMA = GenreMapping("Drama", tmdbMovieId = 18, tmdbTvId = 18)
    private val GENRE_FAMILY = GenreMapping("Family", tmdbMovieId = 10751, tmdbTvId = 10751)
    private val GENRE_FANTASY = GenreMapping("Fantasy", tmdbMovieId = 14, tmdbTvId = 10765)
    private val GENRE_HISTORY = GenreMapping("History", tmdbMovieId = 36, tmdbTvId = 10768)
    private val GENRE_HORROR = GenreMapping("Horror", tmdbMovieId = 27, tmdbTvId = null)
    private val GENRE_MYSTERY = GenreMapping("Mystery", tmdbMovieId = 9648, tmdbTvId = 9648)
    private val GENRE_ROMANCE = GenreMapping("Romance", tmdbMovieId = 10749, tmdbTvId = 10749)
    private val GENRE_SCI_FI = GenreMapping("Sci-Fi", tmdbMovieId = 878, tmdbTvId = 10765)
    private val GENRE_THRILLER = GenreMapping("Thriller", tmdbMovieId = 53, tmdbTvId = null)
    private val GENRE_WAR = GenreMapping("War", tmdbMovieId = 10752, tmdbTvId = 10768)
    private val GENRE_WESTERN = GenreMapping("Western", tmdbMovieId = 37, tmdbTvId = 37)

    private val TWO_TOKEN_GENRE_MAP = mapOf(
        ("sci" to "fi") to GENRE_SCI_FI,
        ("science" to "fiction") to GENRE_SCI_FI,
        ("rom" to "com") to GENRE_ROMANCE
    )

    private val SINGLE_TOKEN_GENRE_MAP = mapOf(
        "action" to GENRE_ACTION,
        "adventure" to GENRE_ADVENTURE,
        "animation" to GENRE_ANIMATION,
        "anime" to GENRE_ANIMATION,
        "animated" to GENRE_ANIMATION,
        "biography" to GENRE_BIOGRAPHY,
        "biopic" to GENRE_BIOGRAPHY,
        "comedy" to GENRE_COMEDY,
        "crime" to GENRE_CRIME,
        "documentary" to GENRE_DOCUMENTARY,
        "drama" to GENRE_DRAMA,
        "family" to GENRE_FAMILY,
        "fantasy" to GENRE_FANTASY,
        "history" to GENRE_HISTORY,
        "horror" to GENRE_HORROR,
        "mystery" to GENRE_MYSTERY,
        "romance" to GENRE_ROMANCE,
        "romcom" to GENRE_ROMANCE,
        "scifi" to GENRE_SCI_FI,
        "thriller" to GENRE_THRILLER,
        "suspense" to GENRE_THRILLER,
        "war" to GENRE_WAR,
        "western" to GENRE_WESTERN
    )

    internal fun parseSearchIntent(rawQuery: String): ParsedSearchIntent {
        val trimmed = rawQuery.trim()
        if (trimmed.isBlank()) {
            return ParsedSearchIntent(
                rawQuery = rawQuery,
                mediaHint = SearchMediaHint.NONE,
                matchedGenres = emptyList(),
                cleanedEntityQuery = "",
                isPureGenreQuery = false,
                coreSubjectQuery = ""
            )
        }

        val normalizedTokens = normalizeText(trimmed)
            .split(' ')
            .filter { it.isNotBlank() }

        val hasSeriesHint = normalizedTokens.any { it in SERIES_HINT_TOKENS }
        val hasMovieHint = normalizedTokens.any { it in MOVIE_HINT_TOKENS }
        val mediaHint = when {
            hasSeriesHint && !hasMovieHint -> SearchMediaHint.SERIES_PREFERRED
            hasMovieHint && !hasSeriesHint -> SearchMediaHint.MOVIE_PREFERRED
            hasSeriesHint -> SearchMediaHint.SERIES_PREFERRED
            else -> SearchMediaHint.NONE
        }

        val cleanedTokens = ArrayList<String>(normalizedTokens.size)
        for (i in normalizedTokens.indices) {
            val tok = normalizedTokens[i]
            val isWebBeforeSeries = tok == "web" && i + 1 < normalizedTokens.size && normalizedTokens[i + 1] == "series"
            if (tok !in INTENT_STRIP_TOKENS && !isWebBeforeSeries) {
                cleanedTokens.add(tok)
            }
        }

        val matchedGenres = ArrayList<GenreMapping>()
        val seenGenreNames = HashSet<String>()
        val genreTokenIndices = HashSet<Int>()

        var idx = 0
        while (idx < cleanedTokens.size) {
            val current = cleanedTokens[idx]
            val next = cleanedTokens.getOrNull(idx + 1)
            val twoWordMatch = if (next != null) TWO_TOKEN_GENRE_MAP[current to next] else null
            if (twoWordMatch != null) {
                if (seenGenreNames.add(twoWordMatch.cinemetaName)) {
                    matchedGenres.add(twoWordMatch)
                }
                genreTokenIndices.add(idx)
                genreTokenIndices.add(idx + 1)
                idx += 2
                continue
            }
            val oneWordMatch = SINGLE_TOKEN_GENRE_MAP[current]
            if (oneWordMatch != null) {
                if (seenGenreNames.add(oneWordMatch.cinemetaName)) {
                    matchedGenres.add(oneWordMatch)
                }
                genreTokenIndices.add(idx)
            }
            idx += 1
        }

        val isPureGenreQuery = matchedGenres.isNotEmpty() &&
            cleanedTokens.isNotEmpty() &&
            genreTokenIndices.size == cleanedTokens.size

        val cleanedEntityQuery = when {
            cleanedTokens.isEmpty() -> if (matchedGenres.isEmpty()) trimmed else ""
            cleanedTokens.size == normalizedTokens.size -> trimmed
            else -> cleanedTokens.joinToString(" ")
        }

        val coreSubjectQuery = if (isPureGenreQuery) {
            ""
        } else {
            cleanedTokens.filterIndexed { i, _ -> i !in genreTokenIndices }.joinToString(" ")
        }

        return ParsedSearchIntent(
            rawQuery = rawQuery,
            mediaHint = mediaHint,
            matchedGenres = matchedGenres,
            cleanedEntityQuery = cleanedEntityQuery,
            isPureGenreQuery = isPureGenreQuery,
            coreSubjectQuery = coreSubjectQuery
        )
    }

    private fun genreMatchesMapping(genreText: String, mapping: GenreMapping): Boolean {
        if (genreText.isBlank()) return false
        val genreNorm = normalizeFranchiseText(genreText)
        if (genreNorm.isBlank()) return false
        val targetNorm = normalizeFranchiseText(mapping.cinemetaName)
        if (genreNorm.contains(targetNorm)) return true
        return when (mapping.cinemetaName) {
            "Sci-Fi" -> genreNorm.contains("science fiction") || genreNorm.contains("scifi")
            "Thriller" -> genreNorm.contains("suspense")
            "Biography" -> genreNorm.contains("biopic")
            else -> false
        }
    }

    private fun countMatchedGenres(genreText: String, matchedGenres: List<GenreMapping>): Int {
        if (genreText.isBlank() || matchedGenres.isEmpty()) return 0
        var count = 0
        for (mapping in matchedGenres) {
            if (genreMatchesMapping(genreText, mapping)) {
                count++
            }
        }
        return count
    }

    private fun matchesSubjectInCast(subjectQuery: String, castText: String): Boolean {
        if (subjectQuery.isBlank() || castText.isBlank()) return false
        val subjectNorm = normalizeFranchiseText(subjectQuery)
        if (subjectNorm.length < 2) return false
        val subjectTokens = significantQueryTokens(subjectNorm)
        return matchesCastTokens(subjectTokens, subjectNorm, castText)
    }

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
        val intent = parseSearchIntent(trimmedQuery)
        val parsedEpisodeQuery = extractSeasonEpisodePair(trimmedQuery)

        val results = ArrayList<GlobalSearchResult>(movies.size.coerceAtMost(32) + series.size.coerceAtMost(32))
        val seenMovieIds = HashSet<String>()
        val seenSeriesIds = HashSet<String>()
        val seenEpisodeIds = HashSet<String>()

        // 1. Search In-Drive Movies
        for (movie in movies) {
            if (movie.id.isBlank() || !seenMovieIds.add(movie.id)) continue

            val cachedCastNames = DesktopOnlineMetadataResolver.getCachedCastNamesForTitle(movie.title)
            val moviePeopleText = cachedCastNames.takeIf { it.isNotEmpty() }?.joinToString(" ")

            val score = scoreMediaItem(
                item = movie,
                qLower = qLower,
                qNorm = qNorm,
                qTokens = qTokens,
                extraTitle = null,
                extraGenres = null,
                extraOverview = null,
                extraPeople = moviePeopleText,
                intent = intent,
                itemMediaType = SearchMediaType.MOVIE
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

            val cachedCastNames = buildList {
                addAll(DesktopOnlineMetadataResolver.getCachedCastNamesForTitle(resolvedTitle))
                if (!resolvedTitle.equals(seriesItem.title, ignoreCase = true)) {
                    addAll(DesktopOnlineMetadataResolver.getCachedCastNamesForTitle(seriesItem.title))
                }
            }.distinct()

            val peopleText = buildString {
                if (!cachedSeries?.creators.isNullOrBlank()) append(cachedSeries?.creators).append(' ')
                if (!cachedSeries?.cast.isNullOrBlank()) append(cachedSeries?.cast).append(' ')
                if (cachedCastNames.isNotEmpty()) append(cachedCastNames.joinToString(" "))
            }.trim()

            val seriesScore = scoreMediaItem(
                item = seriesItem,
                qLower = qLower,
                qNorm = qNorm,
                qTokens = qTokens,
                extraTitle = cachedSeries?.title,
                extraGenres = cachedSeries?.genres,
                extraOverview = cachedSeries?.synopsis,
                extraPeople = peopleText,
                intent = intent,
                itemMediaType = SearchMediaType.TV_SERIES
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
     * Concurrent, debounced (250 ms), thread-safe online catalog search across 4 providers:
     * 1. IMDb Suggestion API (`queryImdbSuggestion`)
     * 2. Stremio Cinemeta Movie + Series catalogs (`queryCinemetaFull`)
     * 3. TMDB Multi-Page Movie (p1+p2), TV, and Franchise Collection search (`queryTmdbComprehensive`)
     * 4. Apple iTunes Movie Catalog (`queryItunesCatalog`)
     *
     * All providers run concurrently inside [coroutineScope] with a per-provider 4500 ms timeout
     * so slow or ISP-blocked endpoints never delay fast ones.
     */
    suspend fun searchOnlineCatalog(
        query: String,
        debounce: Boolean = true
    ): List<GlobalSearchResult> = searchOnlineCatalogInternal(
        query = query,
        debounceMs = if (debounce) ONLINE_DEBOUNCE_MS else 0L
    )

    suspend fun searchOnlineCatalog(
        query: String,
        debounceMs: Long
    ): List<GlobalSearchResult> = searchOnlineCatalogInternal(
        query = query,
        debounceMs = debounceMs
    )

    private suspend fun searchOnlineCatalogInternal(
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

        val intent = parseSearchIntent(trimmed)
        val titleQuery = intent.cleanedEntityQuery
        val runTitleSearch = !intent.isPureGenreQuery && titleQuery.length >= 2
        val runActorSearch = !intent.isPureGenreQuery && intent.coreSubjectQuery.length >= 2
        val runGenreDiscovery = intent.matchedGenres.isNotEmpty()

        var cacheExpiryMs: Long? = null
        val finalResults: List<GlobalSearchResult> = coroutineScope {
            val imdbHadFailure = AtomicBoolean(false)
            val cinemetaHadFailure = AtomicBoolean(false)
            val tmdbHadFailure = AtomicBoolean(false)

            val imdbDeferred = async(Dispatchers.IO) {
                try {
                    if (!runTitleSearch && !runActorSearch) {
                        return@async ImdbSuggestionOutcome(emptyList(), emptyList())
                    }
                    val primaryOutcome = if (runTitleSearch) {
                        withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                            queryImdbSuggestionWithPeople(titleQuery, intent)
                        }
                    } else {
                        ImdbSuggestionOutcome(emptyList(), emptyList())
                    }
                    val actorOutcome = if (runActorSearch && !intent.coreSubjectQuery.equals(titleQuery, ignoreCase = true)) {
                        withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                            queryImdbSuggestionWithPeople(intent.coreSubjectQuery, intent)
                        }
                    } else {
                        null
                    }
                    if (runTitleSearch && primaryOutcome == null) imdbHadFailure.set(true)
                    val combinedHits = (primaryOutcome?.results.orEmpty() + actorOutcome?.results.orEmpty())
                        .distinctBy { it.imdbId.ifBlank { it.id } }
                    val combinedPeople = (primaryOutcome?.detectedPersonNames.orEmpty() + actorOutcome?.detectedPersonNames.orEmpty())
                        .distinct()
                    ImdbSuggestionOutcome(combinedHits, combinedPeople)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    imdbHadFailure.set(true)
                    ImdbSuggestionOutcome(emptyList(), emptyList())
                }
            }

            val cinemetaDeferred = async(Dispatchers.IO) {
                try {
                    val outcome = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                        queryCinemetaIntentWithStatus(
                            intent = intent,
                            titleQuery = titleQuery,
                            runTitleSearch = runTitleSearch,
                            runActorSearch = runActorSearch,
                            runGenreDiscovery = runGenreDiscovery
                        )
                    }
                    if (outcome == null || outcome.second) {
                        cinemetaHadFailure.set(true)
                    }
                    outcome?.first.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    cinemetaHadFailure.set(true)
                    emptyList()
                }
            }

            val tmdbTitleDeferred = async(Dispatchers.IO) {
                try {
                    if (!runTitleSearch) return@async emptyList()
                    val res = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                        queryTmdbComprehensive(titleQuery, intent)
                    }
                    if (res == null) tmdbHadFailure.set(true)
                    res.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    tmdbHadFailure.set(true)
                    emptyList()
                }
            }

            val tmdbActorDeferred = async(Dispatchers.IO) {
                try {
                    if (!runActorSearch) return@async emptyList()
                    val res = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                        queryTmdbPersonFilmography(intent.coreSubjectQuery, intent)
                    }
                    if (res == null) tmdbHadFailure.set(true)
                    res.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    tmdbHadFailure.set(true)
                    emptyList()
                }
            }

            val tmdbGenreDeferred = async(Dispatchers.IO) {
                try {
                    if (!runGenreDiscovery) return@async emptyList()
                    val res = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                        queryTmdbGenreDiscover(intent)
                    }
                    if (res == null) tmdbHadFailure.set(true)
                    res.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    tmdbHadFailure.set(true)
                    emptyList()
                }
            }

            val itunesDeferred = async(Dispatchers.IO) {
                try {
                    if (!runTitleSearch) {
                        return@async ItunesSearchOutcome(hits = emptyList(), hadFailure = false, nonRateLimitFailure = false)
                    }
                    withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                        queryItunesCatalogWithStatus(titleQuery)
                    } ?: ItunesSearchOutcome(hits = emptyList(), hadFailure = true, nonRateLimitFailure = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ItunesSearchOutcome(hits = emptyList(), hadFailure = true, nonRateLimitFailure = true)
                }
            }

            val imdbOutcome = imdbDeferred.await()
            val imdbHits = imdbOutcome.results
            val baseCinemetaHits = cinemetaDeferred.await()
            val tmdbTitleHits = tmdbTitleDeferred.await()
            val tmdbActorHits = tmdbActorDeferred.await()
            val tmdbGenreHits = tmdbGenreDeferred.await()
            val itunesOutcome = itunesDeferred.await()
            val itunesHits = itunesOutcome.hits

            // ISP-resilient IMDb nm... -> Cinemeta fallback if TMDB actor lookup was empty/blocked
            val resolvedPersonAlias = imdbOutcome.detectedPersonNames.firstOrNull { detectedName ->
                !detectedName.equals(intent.coreSubjectQuery, ignoreCase = true)
            }
            val cinemetaPersonFallbackHits = if (runActorSearch && tmdbActorHits.isEmpty() && resolvedPersonAlias != null) {
                withTimeoutOrNull(2000L) {
                    queryCinemetaActorWithStatus(resolvedPersonAlias, intent).first
                }.orEmpty()
            } else {
                emptyList()
            }

            val cinemetaHits = if (cinemetaPersonFallbackHits.isEmpty()) {
                baseCinemetaHits
            } else {
                deduplicateCinemetaResults(baseCinemetaHits + cinemetaPersonFallbackHits)
            }
            val tmdbHits = tmdbActorHits + tmdbTitleHits + tmdbGenreHits

            val allProvidersHealthy = !imdbHadFailure.get() &&
                !cinemetaHadFailure.get() &&
                !tmdbHadFailure.get() &&
                !itunesOutcome.hadFailure
            val fastImdbCinemetaHealthy = !imdbHadFailure.get() &&
                !cinemetaHadFailure.get() &&
                (imdbHits.isNotEmpty() || cinemetaHits.isNotEmpty())

            val observedNow = System.currentTimeMillis()
            cacheExpiryMs = when {
                allProvidersHealthy -> Long.MAX_VALUE
                fastImdbCinemetaHealthy -> observedNow + 5 * 60_000L
                else -> null
            }

            mergeOnlineProviderResults(
                query = trimmed,
                imdbHits = imdbHits,
                tmdbHits = tmdbHits,
                cinemetaHits = cinemetaHits,
                itunesHits = itunesHits,
                intent = intent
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
     * Builds browseable [GlobalSearchResult] entries for all local Drive movies and series,
     * enriched with cached series metadata when available.
     */
    fun buildDriveBrowseResults(
        userEmail: String,
        movies: List<DesktopMediaItem>,
        series: List<DesktopMediaItem>
    ): List<GlobalSearchResult> {
        val results = ArrayList<GlobalSearchResult>(movies.size + series.size)
        val seenIds = HashSet<String>()

        for (movie in movies) {
            if (movie.id.isBlank() || !seenIds.add("m_${movie.id}")) continue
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
                    externalSource = "DRIVE",
                    externalId = movie.id,
                    relevanceScore = 100
                )
            )
        }

        for (seriesItem in series) {
            if (seriesItem.id.isBlank() || !seenIds.add("s_${seriesItem.id}")) continue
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
            val fallbackPoster = listOfNotNull(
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
                    fallbackPosterUrl = fallbackPoster,
                    backdropUrl = resolvedBackdrop,
                    genre = resolvedGenre,
                    driveMediaItem = seriesItem,
                    externalSource = "DRIVE",
                    externalId = seriesItem.id,
                    relevanceScore = 100
                )
            )
        }

        return results
    }

    /**
     * Fetches Discover browse shelves (`Trending Now` and `Popular Series`) for [genre],
     * using TMDB trending/discover endpoints with Cinemeta top catalog fallback.
     */
    suspend fun fetchDiscoverFeeds(genre: String = "All"): DiscoverBrowseFeeds {
        val cleanGenre = genre.trim().ifBlank { "All" }
        val cacheKey = cleanGenre.lowercase()
        val now = System.currentTimeMillis()
        discoverFeedsCache[cacheKey]?.let { cached ->
            if (now <= cached.expiresAtMs) {
                return cached.feeds
            }
            discoverFeedsCache.remove(cacheKey, cached)
        }

        val fetched = supervisorScope {
            val trendingDeferred = async(Dispatchers.IO) {
                withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                    fetchDiscoverTrending(cleanGenre)
                }.orEmpty()
            }
            val popularSeriesDeferred = async(Dispatchers.IO) {
                withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                    fetchDiscoverPopularSeries(cleanGenre)
                }.orEmpty()
            }
            DiscoverBrowseFeeds(
                trendingNow = trendingDeferred.await(),
                popularSeries = popularSeriesDeferred.await()
            )
        }

        if (fetched.trendingNow.isNotEmpty() || fetched.popularSeries.isNotEmpty()) {
            discoverFeedsCache[cacheKey] = CachedDiscoverFeeds(
                feeds = fetched,
                expiresAtMs = System.currentTimeMillis() + DISCOVER_CACHE_TTL_MS
            )
        }
        return fetched
    }

    private suspend fun fetchDiscoverTrending(genre: String): List<GlobalSearchResult> {
        val tmdbMovieGenreId = tmdbDiscoverMovieGenreParam(genre)
        val endpoint = if (genre.equals("All", ignoreCase = true) || tmdbMovieGenreId == null) {
            "https://api.themoviedb.org/3/trending/all/week?api_key=$TMDB_API_KEY&language=en-US&page=1"
        } else {
            "https://api.themoviedb.org/3/discover/movie?api_key=$TMDB_API_KEY&with_genres=$tmdbMovieGenreId&sort_by=popularity.desc&include_adult=false&language=en-US&page=1"
        }
        val tmdbHits = fetchTmdbSearchList(
            endpoint = endpoint,
            query = "",
            mediaType = if (genre.equals("All", ignoreCase = true) || tmdbMovieGenreId == null) null else SearchMediaType.MOVIE
        ).orEmpty()
        if (tmdbHits.isNotEmpty()) {
            return tmdbHits.take(24)
        }

        val cinemetaHits = fetchFromCinemeta(query = "", isSeries = false, filterByQuery = false).orEmpty()
        return filterDiscoverByGenre(cinemetaHits, genre).take(24)
    }

    private suspend fun fetchDiscoverPopularSeries(genre: String): List<GlobalSearchResult> {
        val tmdbTvGenreId = tmdbDiscoverTvGenreParam(genre)
        val endpoint = if (genre.equals("All", ignoreCase = true) || tmdbTvGenreId == null) {
            "https://api.themoviedb.org/3/tv/popular?api_key=$TMDB_API_KEY&language=en-US&page=1"
        } else {
            "https://api.themoviedb.org/3/discover/tv?api_key=$TMDB_API_KEY&with_genres=$tmdbTvGenreId&sort_by=popularity.desc&include_adult=false&language=en-US&page=1"
        }
        val tmdbHits = fetchTmdbSearchList(
            endpoint = endpoint,
            query = "",
            mediaType = SearchMediaType.TV_SERIES
        ).orEmpty()
        if (tmdbHits.isNotEmpty()) {
            return tmdbHits.take(24)
        }

        val cinemetaHits = fetchFromCinemeta(query = "", isSeries = true, filterByQuery = false).orEmpty()
        return filterDiscoverByGenre(cinemetaHits, genre).take(24)
    }

    private fun tmdbDiscoverMovieGenreParam(genre: String): String? = when (genre.lowercase()) {
        "action" -> "28"
        "sci-fi" -> "878"
        "drama" -> "18"
        "thriller" -> "53"
        "comedy" -> "35"
        "animation" -> "16"
        "horror" -> "27"
        "documentary" -> "99"
        else -> null
    }

    private fun tmdbDiscoverTvGenreParam(genre: String): String? = when (genre.lowercase()) {
        "action" -> "10759"
        "sci-fi" -> "10765"
        "drama" -> "18"
        "thriller" -> "9648,80"
        "comedy" -> "35"
        "animation" -> "16"
        "horror" -> "9648,10765"
        "documentary" -> "99"
        else -> null
    }

    private fun filterDiscoverByGenre(items: List<GlobalSearchResult>, genre: String): List<GlobalSearchResult> {
        if (genre.equals("All", ignoreCase = true)) return items
        return items.filter { it.genre.contains(genre, ignoreCase = true) }
    }

    /**
     * Clears all in-memory online search, detail enrichment, and series cache entries
     * (call on profile switch or sign-out).
     */
    fun clearCache() {
        onlineSearchCache.clear()
        discoverFeedsCache.clear()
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
        extraPeople: String?,
        intent: ParsedSearchIntent? = null,
        itemMediaType: SearchMediaType? = null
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

        if (intent != null && !intent.isPureGenreQuery && intent.cleanedEntityQuery.isNotBlank()) {
            val cleanedLower = intent.cleanedEntityQuery.trim().lowercase()
            if (cleanedLower != qLower) {
                val cleanedNorm = normalizeText(intent.cleanedEntityQuery)
                val cleanedTokens = tokenize(cleanedNorm)
                if (cleanedNorm.isNotBlank()) {
                    bestScore = bestScore.coerceAtLeast(scorePrimaryTitle(item.title, cleanedLower, cleanedNorm, cleanedTokens))
                    if (!extraTitle.isNullOrBlank() && !extraTitle.equals(item.title, ignoreCase = true)) {
                        bestScore = bestScore.coerceAtLeast(scorePrimaryTitle(extraTitle, cleanedLower, cleanedNorm, cleanedTokens))
                    }
                    if (DesktopOnlineMetadataResolver.isTitleDirty(item.title)) {
                        val cleanedDriveTitle = DesktopOnlineMetadataResolver.cleanTitleQuick(item.title)
                        if (cleanedDriveTitle.isNotBlank()) {
                            val cleanedTitleScore = scorePrimaryTitle(cleanedDriveTitle, cleanedLower, cleanedNorm, cleanedTokens)
                            if (cleanedTitleScore > 0) {
                                bestScore = bestScore.coerceAtLeast((cleanedTitleScore - 20).coerceAtLeast(500))
                            }
                        }
                    }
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

        val matchedGenreCount = if (intent != null && intent.matchedGenres.isNotEmpty()) {
            countMatchedGenres(combinedGenres, intent.matchedGenres)
        } else {
            0
        }
        if (matchedGenreCount > 0 && intent != null && (intent.isPureGenreQuery || intent.coreSubjectQuery.isBlank())) {
            bestScore = bestScore.coerceAtLeast(if (matchedGenreCount >= 2) 380 else 350)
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

        // Secondary match against cached cast/creators or synopsis (raw query or coreSubjectQuery)
        if (!extraPeople.isNullOrBlank()) {
            val peopleNorm = normalizeText(extraPeople)
            if (bestScore == 0 && (peopleNorm.contains(qNorm) || (qTokens.size >= 2 && allTokensMatchText(qTokens, peopleNorm)))) {
                bestScore = 260
            }
            if (intent != null && !intent.isPureGenreQuery && intent.coreSubjectQuery.length >= 2) {
                val subjectNorm = normalizeText(intent.coreSubjectQuery)
                val subjectTokens = tokenize(subjectNorm)
                if (subjectNorm.isNotBlank() &&
                    (peopleNorm.contains(subjectNorm) || (subjectTokens.isNotEmpty() && allTokensMatchText(subjectTokens, peopleNorm)))
                ) {
                    val actorScore = if (matchedGenreCount > 0) 390 else 280
                    bestScore = bestScore.coerceAtLeast(actorScore)
                }
            }
        }
        if (bestScore == 0 && matchedGenreCount > 0) {
            bestScore = if (matchedGenreCount >= 2) 320 else 240
        }
        if (bestScore == 0 && qNorm.length >= 4 && !extraOverview.isNullOrBlank()) {
            val overviewNorm = normalizeText(extraOverview)
            if (overviewNorm.contains(qNorm)) {
                bestScore = 180
            }
        }

        if (bestScore > 0 && intent != null && itemMediaType != null) {
            bestScore = when (intent.mediaHint) {
                SearchMediaHint.MOVIE_PREFERRED -> if (itemMediaType == SearchMediaType.MOVIE) bestScore + 40 else (bestScore - 40).coerceAtLeast(1)
                SearchMediaHint.SERIES_PREFERRED -> if (itemMediaType == SearchMediaType.TV_SERIES) bestScore + 40 else (bestScore - 40).coerceAtLeast(1)
                SearchMediaHint.NONE -> bestScore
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
    // PROVIDER 1: KEYLESS IMDB SUGGESTION API
    // -------------------------------------------------------------------------

    private data class ImdbSuggestionOutcome(
        val results: List<GlobalSearchResult>,
        val detectedPersonNames: List<String>
    )

    private suspend fun queryImdbSuggestion(query: String): List<GlobalSearchResult>? =
        queryImdbSuggestionWithPeople(query = query, intent = null)?.results

    private suspend fun queryImdbSuggestionWithPeople(
        query: String,
        intent: ParsedSearchIntent?
    ): ImdbSuggestionOutcome? {
        val slug = query.trim()
            .lowercase()
            .replace(NON_ALNUM_REGEX, "_")
            .trim('_')

        if (slug.isNotBlank()) {
            val firstChar = slug.first().let { ch -> if (ch in 'a'..'z' || ch in '0'..'9') ch else 'x' }
            val canonicalEndpoint = "https://v3.sg.media-imdb.com/suggestion/$firstChar/$slug.json"
            val jsonText = executeHttpGet(
                endpoint = canonicalEndpoint,
                userAgent = USER_AGENT_BROWSER,
                acceptJson = true
            )
            val root = jsonText?.let { raw ->
                try {
                    JsonParser.parseString(raw).takeIf { it.isJsonObject }?.asJsonObject
                } catch (_: Exception) {
                    null
                }
            }
            val items = root?.get("d")?.takeIf { it.isJsonArray }?.asJsonArray
            if (items != null && items.size() > 0) {
                val parsed = parseImdbSuggestionItemsWithPeople(items, query, intent)
                if (parsed.results.isNotEmpty() || parsed.detectedPersonNames.isNotEmpty()) return parsed
            }
            if (root != null && slug.length >= 2) {
                // Canonical endpoint responded validly; also try /x/ if canonical returned 0 title/person hits
                val encodedTitle = encodeUrlComponent(query.trim())
                val xJson = executeHttpGet(
                    endpoint = "https://v3.sg.media-imdb.com/suggestion/x/$encodedTitle.json",
                    userAgent = USER_AGENT_BROWSER,
                    acceptJson = true
                ) ?: return ImdbSuggestionOutcome(emptyList(), emptyList())
                val xRoot = try {
                    JsonParser.parseString(xJson).takeIf { it.isJsonObject }?.asJsonObject
                } catch (_: Exception) {
                    null
                } ?: return ImdbSuggestionOutcome(emptyList(), emptyList())
                val xItems = xRoot.get("d")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?: return ImdbSuggestionOutcome(emptyList(), emptyList())
                return parseImdbSuggestionItemsWithPeople(xItems, query, intent)
            }
        }

        val encodedTitle = encodeUrlComponent(query.trim())
        val fallbackJson = executeHttpGet(
            endpoint = "https://v3.sg.media-imdb.com/suggestion/x/$encodedTitle.json",
            userAgent = USER_AGENT_BROWSER,
            acceptJson = true
        ) ?: return null
        val fallbackRoot = try {
            JsonParser.parseString(fallbackJson).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return null
        val fallbackItems = fallbackRoot.get("d")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: return ImdbSuggestionOutcome(emptyList(), emptyList())
        return parseImdbSuggestionItemsWithPeople(fallbackItems, query, intent)
    }

    private fun parseImdbSuggestionItems(
        items: com.google.gson.JsonArray,
        query: String
    ): List<GlobalSearchResult> = parseImdbSuggestionItemsWithPeople(items, query, intent = null).results

    private fun parseImdbSuggestionItemsWithPeople(
        items: com.google.gson.JsonArray,
        query: String,
        intent: ParsedSearchIntent?
    ): ImdbSuggestionOutcome {
        val results = ArrayList<GlobalSearchResult>(items.size())
        val detectedPeople = ArrayList<String>(4)
        val seenIds = HashSet<String>()
        val seenPeople = HashSet<String>()

        for (i in 0 until items.size()) {
            val elem = items.get(i)
            if (elem == null || !elem.isJsonObject) continue
            val item = elem.asJsonObject

            val imdbId = safeString(item, "id").trim()
            if (imdbId.startsWith("nm")) {
                val personName = safeString(item, "l").trim()
                if (personName.isNotBlank() && seenPeople.add(personName.lowercase())) {
                    detectedPeople.add(personName)
                }
                continue
            }
            // Strictly require canonical video title IDs for result cards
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
            val rawImageUrl = if (imageObj != null) safeString(imageObj, "imageUrl").trim() else ""
            val imdbUx600Url = when {
                rawImageUrl.isBlank() -> ""
                rawImageUrl.contains("._V1_") -> rawImageUrl.replace(IMDB_IMAGE_RESIZE_REGEX, "._V1_UX600_.jpg")
                else -> rawImageUrl
            }
            val imdbUncompressedUrl = when {
                rawImageUrl.isBlank() -> ""
                rawImageUrl.contains("._V1_") -> rawImageUrl.replace(IMDB_IMAGE_RESIZE_REGEX, "._V1_.jpg")
                else -> rawImageUrl
            }
            val metahubUrl = "https://images.metahub.space/poster/medium/$imdbId/img"

            val candidatePosters = listOfNotNull(
                imdbUx600Url.takeIf { it.isNotBlank() },
                metahubUrl,
                imdbUncompressedUrl.takeIf { it.isNotBlank() }
            ).distinct()
            val resolvedPoster = candidatePosters.firstOrNull().orEmpty()
            val resolvedFallback = candidatePosters.getOrNull(1)

            val rawRank = safeLong(item, "rank")
            val imdbRank = if (rawRank != null && rawRank in 1L..Int.MAX_VALUE.toLong()) {
                rawRank.toInt()
            } else {
                Int.MAX_VALUE
            }

            val scoreBreakdown = computeOnlineRelevanceScore(
                query = query,
                title = title,
                originalTitle = title,
                year = year,
                posterUrl = resolvedPoster,
                candidatePosterUrls = candidatePosters,
                rating = 0.0,
                popularity = 0.0,
                voteCount = 0,
                imdbRank = imdbRank,
                castSubtitle = castSubtitle,
                imdbId = imdbId,
                intent = intent,
                mediaType = mediaType
            )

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
                    posterUrl = resolvedPoster,
                    fallbackPosterUrl = resolvedFallback,
                    candidatePosterUrls = candidatePosters,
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
                    popularity = 0.0,
                    voteCount = 0,
                    imdbRank = imdbRank,
                    titleMatchScore = scoreBreakdown.titleMatchScore,
                    popularityScore = scoreBreakdown.popularityScore,
                    relevanceScore = scoreBreakdown.relevanceScore
                )
            )
        }

        val sortedResults = results.sortedWith(
            compareByDescending<GlobalSearchResult> { it.relevanceScore }
                .thenBy { it.imdbRank }
                .thenBy { it.title.lowercase() }
        )
        return ImdbSuggestionOutcome(results = sortedResults, detectedPersonNames = detectedPeople)
    }

    // -------------------------------------------------------------------------
    // PROVIDER 3: TMDB COMPREHENSIVE (MOVIE P1+P2 + TV + FRANCHISE COLLECTION)
    // -------------------------------------------------------------------------

    private suspend fun queryTmdbComprehensive(
        query: String,
        intent: ParsedSearchIntent? = null
    ): List<GlobalSearchResult>? = supervisorScope {
        val encodedQuery = encodeUrlComponent(query)

        val moviePage1Deferred = async(Dispatchers.IO) {
            fetchTmdbSearchList(
                endpoint = "https://api.themoviedb.org/3/search/movie?api_key=$TMDB_API_KEY&query=$encodedQuery&include_adult=false&language=en-US&page=1",
                query = query,
                mediaType = SearchMediaType.MOVIE,
                intent = intent
            )
        }
        val moviePage2Deferred = async(Dispatchers.IO) {
            fetchTmdbSearchList(
                endpoint = "https://api.themoviedb.org/3/search/movie?api_key=$TMDB_API_KEY&query=$encodedQuery&include_adult=false&language=en-US&page=2",
                query = query,
                mediaType = SearchMediaType.MOVIE,
                intent = intent
            )
        }
        val tvPage1Deferred = async(Dispatchers.IO) {
            fetchTmdbSearchList(
                endpoint = "https://api.themoviedb.org/3/search/tv?api_key=$TMDB_API_KEY&query=$encodedQuery&include_adult=false&language=en-US&page=1",
                query = query,
                mediaType = SearchMediaType.TV_SERIES,
                intent = intent
            )
        }
        val collectionDeferred = async(Dispatchers.IO) {
            fetchTmdbMatchingCollectionParts(query = query, encodedQuery = encodedQuery, intent = intent)
        }

        val movieP1 = runCatching { moviePage1Deferred.await() }.getOrNull()
        val movieP2 = runCatching { moviePage2Deferred.await() }.getOrNull()
        val tvP1 = runCatching { tvPage1Deferred.await() }.getOrNull()
        val collectionHits = runCatching { collectionDeferred.await() }.getOrNull()

        if (movieP1 == null && movieP2 == null && tvP1 == null && collectionHits == null) {
            return@supervisorScope null
        }

        val combined = LinkedHashMap<String, GlobalSearchResult>()
        for (hit in collectionHits.orEmpty() + movieP1.orEmpty() + movieP2.orEmpty() + tvP1.orEmpty()) {
            val existing = combined[hit.id]
            if (existing == null) {
                combined[hit.id] = hit
            } else {
                combined[hit.id] = existing.copy(
                    overview = existing.overview.ifBlank { hit.overview },
                    genre = existing.genre.ifBlank { hit.genre },
                    posterUrl = existing.posterUrl.ifBlank { hit.posterUrl },
                    backdropUrl = existing.backdropUrl.ifBlank { hit.backdropUrl },
                    candidatePosterUrls = (existing.candidatePosterUrls + hit.candidatePosterUrls).distinct(),
                    popularity = maxOf(existing.popularity, hit.popularity),
                    voteCount = maxOf(existing.voteCount, hit.voteCount),
                    rating = if (existing.rating > 0.0) existing.rating else hit.rating
                )
            }
        }

        combined.values.sortedWith(
            compareByDescending<GlobalSearchResult> { it.relevanceScore }
                .thenByDescending { it.voteCount }
                .thenByDescending { it.popularity }
                .thenByDescending { it.rating }
                .thenBy { it.title.lowercase() }
        )
    }

    private suspend fun queryTmdbPersonFilmography(
        personQuery: String,
        intent: ParsedSearchIntent
    ): List<GlobalSearchResult>? {
        val trimmedPerson = personQuery.trim()
        if (trimmedPerson.length < 2) return emptyList()

        val encodedPerson = encodeUrlComponent(trimmedPerson)
        val searchJson = executeHttpGet(
            endpoint = "https://api.themoviedb.org/3/search/person?api_key=$TMDB_API_KEY&query=$encodedPerson&include_adult=false",
            userAgent = USER_AGENT_DESKTOP,
            acceptJson = true
        ) ?: return null

        val searchRoot = try {
            JsonParser.parseString(searchJson).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return null

        val personResults = searchRoot.get("results")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: return emptyList()
        if (personResults.size() == 0) return emptyList()

        val qNorm = normalizeFranchiseText(trimmedPerson)
        val qTokens = significantQueryTokens(qNorm)
        if (qTokens.isEmpty()) return emptyList()

        var bestPersonId = -1L
        var bestPersonName = ""
        var bestPersonRank = Double.NEGATIVE_INFINITY

        for (i in 0 until personResults.size().coerceAtMost(8)) {
            val personObj = personResults.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val pid = safeLong(personObj, "id") ?: continue
            if (pid <= 0L) continue
            val pName = safeString(personObj, "name").trim()
            if (pName.isBlank()) continue

            val pNorm = normalizeFranchiseText(pName)
            val pTokens = tokenize(pNorm)
            val pPop = safeDouble(personObj, "popularity")

            val nameMatches = when {
                pNorm == qNorm -> true
                qTokens.all { qt -> pTokens.any { pt -> pt == qt || (qt.length >= 4 && pt.startsWith(qt)) } } -> true
                qTokens.size == 1 && qNorm.length >= 4 && pNorm.contains(qNorm) && pPop >= 4.0 -> true
                else -> false
            }
            if (!nameMatches) continue

            val matchQuality = when {
                pNorm == qNorm -> 1000.0
                qTokens.all { it in pTokens } -> 500.0
                else -> 100.0
            } + pPop.coerceAtLeast(0.0)

            if (matchQuality > bestPersonRank) {
                bestPersonRank = matchQuality
                bestPersonId = pid
                bestPersonName = pName
            }
        }

        if (bestPersonId <= 0L || bestPersonName.isBlank()) return emptyList()

        val creditsJson = executeHttpGet(
            endpoint = "https://api.themoviedb.org/3/person/$bestPersonId/combined_credits?api_key=$TMDB_API_KEY&language=en-US",
            userAgent = USER_AGENT_DESKTOP,
            acceptJson = true
        ) ?: return null

        val creditsRoot = try {
            JsonParser.parseString(creditsJson).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return null

        val seenCreditKeys = HashSet<Pair<SearchMediaType, Long>>()
        val mapped = ArrayList<GlobalSearchResult>()

        fun isTalkNewsOrSelfAppearance(item: JsonObject, character: String, voteCount: Int): Boolean {
            if (voteCount >= 200) return false
            val genreIdsEl = item.get("genre_ids")
            if (genreIdsEl != null && genreIdsEl.isJsonArray) {
                for (g in genreIdsEl.asJsonArray) {
                    val gid = g.asIntOrNull()
                    if (gid == 10767 || gid == 10763) return true
                }
            }
            val charNorm = character.trim().lowercase()
            if (charNorm.isBlank()) return false
            return charNorm == "self" ||
                charNorm == "himself" ||
                charNorm == "herself" ||
                charNorm == "host" ||
                charNorm == "guest" ||
                charNorm.startsWith("self ") ||
                charNorm.startsWith("self,") ||
                charNorm.contains("archive footage")
        }

        fun appendCredits(array: com.google.gson.JsonArray?, isCrewDirectorOnly: Boolean) {
            if (array == null) return
            for (i in 0 until array.size()) {
                val elem = array.get(i)
                if (elem == null || !elem.isJsonObject) continue
                val item = elem.asJsonObject

                if (isCrewDirectorOnly) {
                    val job = safeString(item, "job").trim()
                    if (!job.equals("Director", ignoreCase = true)) continue
                }

                val mediaType = when (safeString(item, "media_type").lowercase()) {
                    "movie" -> SearchMediaType.MOVIE
                    "tv" -> SearchMediaType.TV_SERIES
                    else -> continue
                }
                val isMovie = mediaType == SearchMediaType.MOVIE
                val tmdbId = safeLong(item, "id") ?: continue
                if (tmdbId <= 0L) continue

                val voteCount = (safeLong(item, "vote_count") ?: 0L)
                    .coerceIn(0L, Int.MAX_VALUE.toLong())
                    .toInt()
                val character = if (isCrewDirectorOnly) "" else safeString(item, "character").trim()
                if (!isCrewDirectorOnly && isTalkNewsOrSelfAppearance(item, character, voteCount)) {
                    continue
                }
                if (!seenCreditKeys.add(mediaType to tmdbId)) continue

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
                val rawDate = if (isMovie) safeString(item, "release_date") else safeString(item, "first_air_date")
                val year = extractFourDigitYear(rawDate)

                val posterPath = safeString(item, "poster_path")
                val posterUrl = if (posterPath.isNotBlank()) "$TMDB_POSTER_BASE$posterPath" else ""
                val candidatePosters = if (posterUrl.isNotBlank()) listOf(posterUrl) else emptyList()
                val backdropPath = safeString(item, "backdrop_path")
                val backdropUrl = if (backdropPath.isNotBlank()) "$TMDB_BACKDROP_BASE$backdropPath" else ""

                val overview = safeString(item, "overview").trim()
                val voteAverage = safeDouble(item, "vote_average")
                val rawPopularity = safeDouble(item, "popularity")
                val finitePopularity = if (rawPopularity.isFinite()) rawPopularity.coerceAtLeast(0.0) else 0.0
                val genre = extractTmdbGenres(item)
                val canonicalId = if (isMovie) "tmdb_movie_$tmdbId" else "tmdb_tv_$tmdbId"

                val castSubtitle = when {
                    isCrewDirectorOnly -> "$bestPersonName • Director"
                    character.isNotBlank() -> "$bestPersonName • as $character"
                    else -> bestPersonName
                }

                val scoreBreakdown = computeOnlineRelevanceScore(
                    query = intent.rawQuery,
                    title = title,
                    originalTitle = originalTitle,
                    year = year,
                    posterUrl = posterUrl,
                    candidatePosterUrls = candidatePosters,
                    rating = voteAverage,
                    popularity = finitePopularity,
                    voteCount = voteCount,
                    imdbRank = Int.MAX_VALUE,
                    castSubtitle = castSubtitle,
                    intent = intent,
                    genre = genre,
                    mediaType = mediaType,
                    actorMatch = true
                )

                mapped.add(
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
                        candidatePosterUrls = candidatePosters,
                        backdropUrl = backdropUrl,
                        genre = genre,
                        castSubtitle = castSubtitle,
                        imdbId = "",
                        driveMediaItem = null,
                        parentSeriesItem = null,
                        episodeId = null,
                        seasonNumber = null,
                        episodeNumber = null,
                        externalSource = "TMDB",
                        externalId = canonicalId,
                        popularity = finitePopularity,
                        voteCount = voteCount,
                        imdbRank = Int.MAX_VALUE,
                        titleMatchScore = scoreBreakdown.titleMatchScore,
                        popularityScore = scoreBreakdown.popularityScore,
                        relevanceScore = scoreBreakdown.relevanceScore
                    )
                )
            }
        }

        appendCredits(creditsRoot.get("cast")?.takeIf { it.isJsonArray }?.asJsonArray, isCrewDirectorOnly = false)
        appendCredits(creditsRoot.get("crew")?.takeIf { it.isJsonArray }?.asJsonArray, isCrewDirectorOnly = true)

        return mapped.sortedWith(
            compareByDescending<GlobalSearchResult> { it.relevanceScore }
                .thenByDescending { it.voteCount }
                .thenByDescending { it.popularity }
                .thenByDescending { it.rating }
        )
    }

    private suspend fun queryTmdbGenreDiscover(
        intent: ParsedSearchIntent
    ): List<GlobalSearchResult>? = supervisorScope {
        if (intent.matchedGenres.isEmpty()) return@supervisorScope emptyList()

        val movieGenreIds = intent.matchedGenres.mapNotNull { it.tmdbMovieId }.distinct().joinToString(",")
        val tvGenreIds = intent.matchedGenres.mapNotNull { it.tmdbTvId }.distinct().joinToString(",")
        if (movieGenreIds.isBlank() && tvGenreIds.isBlank()) return@supervisorScope emptyList()

        val movieDeferred = if (movieGenreIds.isNotBlank()) {
            async(Dispatchers.IO) {
                fetchTmdbSearchList(
                    endpoint = "https://api.themoviedb.org/3/discover/movie?api_key=$TMDB_API_KEY&with_genres=${encodeUrlComponent(movieGenreIds)}&sort_by=popularity.desc&vote_count.gte=150&include_adult=false&language=en-US&page=1",
                    query = intent.rawQuery,
                    mediaType = SearchMediaType.MOVIE,
                    intent = intent
                )
            }
        } else {
            null
        }

        val tvDeferred = if (tvGenreIds.isNotBlank()) {
            async(Dispatchers.IO) {
                fetchTmdbSearchList(
                    endpoint = "https://api.themoviedb.org/3/discover/tv?api_key=$TMDB_API_KEY&with_genres=${encodeUrlComponent(tvGenreIds)}&sort_by=popularity.desc&vote_count.gte=80&include_adult=false&language=en-US&page=1",
                    query = intent.rawQuery,
                    mediaType = SearchMediaType.TV_SERIES,
                    intent = intent
                )
            }
        } else {
            null
        }

        val movieHits = movieDeferred?.let { runCatching { it.await() }.getOrNull() }
        val tvHits = tvDeferred?.let { runCatching { it.await() }.getOrNull() }

        if ((movieDeferred != null && movieHits == null) && (tvDeferred != null && tvHits == null)) {
            return@supervisorScope null
        }

        (movieHits.orEmpty() + tvHits.orEmpty()).sortedWith(
            compareByDescending<GlobalSearchResult> { it.relevanceScore }
                .thenByDescending { it.voteCount }
                .thenByDescending { it.popularity }
        )
    }

    private suspend fun fetchTmdbSearchList(
        endpoint: String,
        query: String,
        mediaType: SearchMediaType?,
        intent: ParsedSearchIntent? = null
    ): List<GlobalSearchResult>? {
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
        return parseTmdbArrayItems(resultsArray, query = query, forcedMediaType = mediaType, intent = intent)
    }

    private suspend fun fetchTmdbMatchingCollectionParts(
        query: String,
        encodedQuery: String,
        intent: ParsedSearchIntent? = null
    ): List<GlobalSearchResult>? {
        val searchEndpoint =
            "https://api.themoviedb.org/3/search/collection?api_key=$TMDB_API_KEY&query=$encodedQuery&include_adult=false&language=en-US"
        val jsonText = executeHttpGet(
            endpoint = searchEndpoint,
            userAgent = USER_AGENT_DESKTOP,
            acceptJson = true
        ) ?: return null

        val root = try {
            JsonParser.parseString(jsonText).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return null

        val resultsArray = root.get("results")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        val matchingCollectionIds = ArrayList<Long>(2)

        for (i in 0 until resultsArray.size().coerceAtMost(5)) {
            val colObj = resultsArray.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val colId = safeLong(colObj, "id") ?: continue
            val colName = safeString(colObj, "name").trim()
            if (colId > 0L && collectionNameMatchesQuery(query, colName)) {
                matchingCollectionIds.add(colId)
                if (matchingCollectionIds.size >= 2) break
            }
        }

        if (matchingCollectionIds.isEmpty()) return emptyList()

        return supervisorScope {
            matchingCollectionIds.map { colId ->
                async(Dispatchers.IO) {
                    val colJson = executeHttpGet(
                        endpoint = "https://api.themoviedb.org/3/collection/$colId?api_key=$TMDB_API_KEY&language=en-US",
                        userAgent = USER_AGENT_DESKTOP,
                        acceptJson = true
                    ) ?: return@async emptyList()
                    val colRoot = try {
                        JsonParser.parseString(colJson).takeIf { it.isJsonObject }?.asJsonObject
                    } catch (_: Exception) {
                        null
                    } ?: return@async emptyList()
                    val partsArray = colRoot.get("parts")?.takeIf { it.isJsonArray }?.asJsonArray
                        ?: return@async emptyList()
                    parseTmdbArrayItems(partsArray, query = query, forcedMediaType = SearchMediaType.MOVIE, intent = intent)
                }
            }.flatMap { runCatching { it.await() }.getOrDefault(emptyList()) }
        }
    }

    private fun collectionNameMatchesQuery(query: String, collectionName: String): Boolean {
        if (collectionName.isBlank()) return false
        val qNorm = normalizeFranchiseText(query)
        val qLeet = normalizeLeetspeak(qNorm)
        val qSig = significantQueryTokens(qLeet.ifBlank { qNorm })
        if (qSig.isEmpty()) return false

        val strippedCol = collectionName
            .replace(Regex("(?i)\\b(collection|saga|trilogy|anthology|series)\\b"), " ")
            .trim()
        val colNorm = normalizeFranchiseText(strippedCol)
        val colLeet = normalizeLeetspeak(colNorm)
        val colTokens = tokenize(colLeet.ifBlank { colNorm })
        if (colTokens.isEmpty()) return false

        return colNorm == qNorm ||
            colLeet == qLeet ||
            colNorm.startsWith("$qNorm ") ||
            qNorm.startsWith("$colNorm ") ||
            qSig.all { qt -> colTokens.any { ct -> ct == qt || (qt.length >= 4 && ct.startsWith(qt)) } }
    }

    private fun parseTmdbArrayItems(
        resultsArray: com.google.gson.JsonArray,
        query: String,
        forcedMediaType: SearchMediaType?,
        intent: ParsedSearchIntent? = null
    ): List<GlobalSearchResult> {
        val parsed = ArrayList<GlobalSearchResult>(resultsArray.size())
        val seenCanonicalIds = HashSet<String>()

        for (i in 0 until resultsArray.size()) {
            val element = resultsArray.get(i)
            if (element == null || !element.isJsonObject) continue
            val item = element.asJsonObject

            val mediaType = forcedMediaType ?: when (safeString(item, "media_type").lowercase()) {
                "movie" -> SearchMediaType.MOVIE
                "tv" -> SearchMediaType.TV_SERIES
                else -> continue
            }
            val isMovie = mediaType == SearchMediaType.MOVIE

            val tmdbId = safeLong(item, "id") ?: continue
            if (tmdbId <= 0L) continue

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
            val candidatePosters = if (posterUrl.isNotBlank()) listOf(posterUrl) else emptyList()

            val backdropPath = safeString(item, "backdrop_path")
            val backdropUrl = if (backdropPath.isNotBlank()) "$TMDB_BACKDROP_BASE$backdropPath" else ""

            val overview = safeString(item, "overview").trim()
            val voteAverage = safeDouble(item, "vote_average")
            val voteCount = (safeLong(item, "vote_count") ?: 0L)
                .coerceIn(0L, Int.MAX_VALUE.toLong())
                .toInt()
            val rawPopularity = safeDouble(item, "popularity")
            val finitePopularity = if (rawPopularity.isFinite()) rawPopularity.coerceAtLeast(0.0) else 0.0

            val genre = extractTmdbGenres(item)

            val scoreBreakdown = computeOnlineRelevanceScore(
                query = query,
                title = title,
                originalTitle = originalTitle,
                year = year,
                posterUrl = posterUrl,
                candidatePosterUrls = candidatePosters,
                rating = voteAverage,
                popularity = finitePopularity,
                voteCount = voteCount,
                imdbRank = Int.MAX_VALUE,
                intent = intent,
                genre = genre,
                mediaType = mediaType
            )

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
                    candidatePosterUrls = candidatePosters,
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
                    popularity = finitePopularity,
                    voteCount = voteCount,
                    imdbRank = Int.MAX_VALUE,
                    titleMatchScore = scoreBreakdown.titleMatchScore,
                    popularityScore = scoreBreakdown.popularityScore,
                    relevanceScore = scoreBreakdown.relevanceScore
                )
            )
        }

        return parsed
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
        val mergedCandidates = (listOfNotNull(
            resolvedPoster.takeIf { it.isNotBlank() },
            resolvedFallback?.takeIf { it.isNotBlank() },
            enriched.posterUrl.takeIf { it.isNotBlank() }
        ) + item.candidatePosterUrls).distinct()

        return item.copy(
            overview = item.overview.ifBlank { enriched.overview },
            rating = if (item.rating > 0.0) item.rating else enriched.rating,
            backdropUrl = item.backdropUrl.ifBlank { enriched.backdropUrl },
            posterUrl = resolvedPoster,
            fallbackPosterUrl = resolvedFallback,
            candidatePosterUrls = mergedCandidates,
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
    // PROVIDER 2: STREMIO CINEMETA FULL MOVIE & SERIES CATALOGS
    // -------------------------------------------------------------------------

    private suspend fun queryCinemetaFull(query: String): List<GlobalSearchResult> =
        queryCinemetaFullWithStatus(query).first

    private suspend fun queryCinemetaFullWithStatus(
        query: String,
        intent: ParsedSearchIntent? = null,
        actorOnly: Boolean = false
    ): Pair<List<GlobalSearchResult>, Boolean> = supervisorScope {
        val cinemetaMoviesDeferred = async(Dispatchers.IO) {
            fetchFromCinemeta(query = query, isSeries = false, intent = intent, actorOnly = actorOnly)
        }
        val cinemetaSeriesDeferred = async(Dispatchers.IO) {
            fetchFromCinemeta(query = query, isSeries = true, intent = intent, actorOnly = actorOnly)
        }

        val moviesRes = runCatching { cinemetaMoviesDeferred.await() }.getOrNull()
        val seriesRes = runCatching { cinemetaSeriesDeferred.await() }.getOrNull()
        val hadFailure = moviesRes == null || seriesRes == null
        val combined = moviesRes.orEmpty() + seriesRes.orEmpty()
        deduplicateCinemetaResults(combined) to hadFailure
    }

    private suspend fun queryCinemetaActorWithStatus(
        actorQuery: String,
        intent: ParsedSearchIntent
    ): Pair<List<GlobalSearchResult>, Boolean> =
        queryCinemetaFullWithStatus(query = actorQuery, intent = intent, actorOnly = true)

    private suspend fun queryCinemetaIntentWithStatus(
        intent: ParsedSearchIntent,
        titleQuery: String,
        runTitleSearch: Boolean,
        runActorSearch: Boolean,
        runGenreDiscovery: Boolean
    ): Pair<List<GlobalSearchResult>, Boolean> = supervisorScope {
        val titleDeferred = if (runTitleSearch) {
            async(Dispatchers.IO) { queryCinemetaFullWithStatus(titleQuery, intent = intent) }
        } else {
            null
        }
        val actorDeferred = if (runActorSearch && !intent.coreSubjectQuery.equals(titleQuery, ignoreCase = true)) {
            async(Dispatchers.IO) { queryCinemetaActorWithStatus(intent.coreSubjectQuery, intent) }
        } else {
            null
        }
        val primaryGenre = intent.matchedGenres.firstOrNull()?.cinemetaName
        val genreMovieDeferred = if (runGenreDiscovery && !primaryGenre.isNullOrBlank()) {
            async(Dispatchers.IO) {
                fetchFromCinemeta(
                    query = intent.rawQuery,
                    isSeries = false,
                    filterByQuery = false,
                    genreFilter = primaryGenre,
                    intent = intent
                )
            }
        } else {
            null
        }
        val genreSeriesDeferred = if (runGenreDiscovery && !primaryGenre.isNullOrBlank()) {
            async(Dispatchers.IO) {
                fetchFromCinemeta(
                    query = intent.rawQuery,
                    isSeries = true,
                    filterByQuery = false,
                    genreFilter = primaryGenre,
                    intent = intent
                )
            }
        } else {
            null
        }

        val titleOutcome = titleDeferred?.let { runCatching { it.await() }.getOrNull() }
        val actorOutcome = actorDeferred?.let { runCatching { it.await() }.getOrNull() }
        val genreMovies = genreMovieDeferred?.let { runCatching { it.await() }.getOrNull() }
        val genreSeries = genreSeriesDeferred?.let { runCatching { it.await() }.getOrNull() }

        val hadFailure = (titleDeferred != null && (titleOutcome == null || titleOutcome.second)) ||
            (actorDeferred != null && (actorOutcome == null || actorOutcome.second)) ||
            (genreMovieDeferred != null && genreMovies == null) ||
            (genreSeriesDeferred != null && genreSeries == null)

        val combined = titleOutcome?.first.orEmpty() +
            actorOutcome?.first.orEmpty() +
            genreMovies.orEmpty() +
            genreSeries.orEmpty()

        deduplicateCinemetaResults(combined) to hadFailure
    }

    private suspend fun fetchFromCinemeta(
        query: String,
        isSeries: Boolean,
        filterByQuery: Boolean = true,
        genreFilter: String? = null,
        intent: ParsedSearchIntent? = null,
        actorOnly: Boolean = false
    ): List<GlobalSearchResult>? {
        val catalogType = if (isSeries) "series" else "movie"
        val mediaType = if (isSeries) SearchMediaType.TV_SERIES else SearchMediaType.MOVIE
        val endpoint = when {
            !genreFilter.isNullOrBlank() -> {
                val encodedGenre = encodeUrlComponent(genreFilter.trim())
                "https://v3-cinemeta.strem.io/catalog/$catalogType/top/genre=$encodedGenre.json"
            }
            filterByQuery && query.isNotBlank() -> {
                val encodedQuery = URLEncoder.encode(query.trim(), Charsets.UTF_8.name())
                "https://v3-cinemeta.strem.io/catalog/$catalogType/top/search=$encodedQuery.json"
            }
            else -> "https://v3-cinemeta.strem.io/catalog/$catalogType/top.json"
        }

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

        val limit = metas.size().coerceAtMost(40)
        val results = ArrayList<GlobalSearchResult>(limit)

        for (i in 0 until limit) {
            val elem = metas.get(i)
            if (elem == null || !elem.isJsonObject) continue
            val meta = elem.asJsonObject

            val title = safeString(meta, "name").trim()
            if (title.isBlank()) continue

            val rawCast = extractStringArrayOrCsv(meta, "cast", maxItems = 4, separator = ", ")
            val rawDirector = extractStringArrayOrCsv(meta, "director", maxItems = 2, separator = ", ")
            val combinedPeople = listOf(rawCast, rawDirector)
                .filter { it.isNotBlank() }
                .joinToString(", ")

            val directorMatched = rawDirector.isNotBlank() && matchesSubjectInCast(query, rawDirector)
            val castMatched = rawCast.isNotBlank() && matchesSubjectInCast(query, rawCast)
            if (actorOnly) {
                if (!castMatched && !directorMatched) continue
            } else if (filterByQuery && !matchesCatalogQuery(query = query, title = title, cast = combinedPeople)) {
                continue
            }

            val castSubtitle = when {
                directorMatched && rawCast.isNotBlank() -> "$rawDirector • Director, $rawCast"
                directorMatched -> "$rawDirector • Director"
                rawCast.isNotBlank() -> rawCast
                else -> rawDirector
            }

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
            val metahubPoster = if (resolvedImdbId.startsWith("tt")) {
                "https://images.metahub.space/poster/medium/$resolvedImdbId/img"
            } else {
                ""
            }
            val candidatePosters = listOfNotNull(
                posterUrl.takeIf { it.isNotBlank() },
                metahubPoster.takeIf { it.isNotBlank() }
            ).distinct()
            val effectivePoster = candidatePosters.firstOrNull().orEmpty()
            val effectiveFallback = candidatePosters.getOrNull(1)

            val rankPosition = i + 1
            val isActorCreditMatch = actorOnly || castMatched || directorMatched
            val scoreBreakdown = computeOnlineRelevanceScore(
                query = query,
                title = title,
                originalTitle = title,
                year = year,
                posterUrl = effectivePoster,
                candidatePosterUrls = candidatePosters,
                rating = rating,
                popularity = ((limit - i).coerceAtLeast(0) * 2).toDouble(),
                voteCount = 0,
                imdbRank = rankPosition * 150,
                castSubtitle = castSubtitle,
                imdbId = resolvedImdbId,
                intent = intent,
                genre = genre,
                mediaType = mediaType,
                actorMatch = isActorCreditMatch
            )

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
                    posterUrl = effectivePoster,
                    fallbackPosterUrl = effectiveFallback,
                    candidatePosterUrls = candidatePosters,
                    backdropUrl = backdropUrl,
                    genre = genre,
                    castSubtitle = castSubtitle,
                    imdbId = resolvedImdbId,
                    driveMediaItem = null,
                    parentSeriesItem = null,
                    episodeId = null,
                    seasonNumber = null,
                    episodeNumber = null,
                    externalSource = "CINEMETA",
                    externalId = canonicalId,
                    popularity = ((limit - i).coerceAtLeast(0) * 2).toDouble(),
                    voteCount = 0,
                    imdbRank = rankPosition * 150,
                    titleMatchScore = scoreBreakdown.titleMatchScore,
                    popularityScore = scoreBreakdown.popularityScore,
                    relevanceScore = scoreBreakdown.relevanceScore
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
                    castSubtitle = existing.castSubtitle.ifBlank { candidate.castSubtitle },
                    imdbId = existing.imdbId.ifBlank { candidate.imdbId },
                    candidatePosterUrls = (existing.candidatePosterUrls + candidate.candidatePosterUrls).distinct(),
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
    // PROVIDER 4: APPLE ITUNES MOVIE CATALOG + MULTI-PROVIDER MERGER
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

    private suspend fun queryItunesCatalog(query: String): List<GlobalSearchResult> =
        queryItunesCatalogWithStatus(query).hits

    private suspend fun queryItunesCatalogWithStatus(
        query: String
    ): ItunesSearchOutcome {
        val observedCooldownUntil = itunesRateLimitedUntilMs.get()
        if (System.currentTimeMillis() < observedCooldownUntil) {
            return ItunesSearchOutcome(
                hits = emptyList(),
                hadFailure = true,
                rateLimited = true,
                nonRateLimitFailure = false,
                rateLimitCooldownUntilMs = observedCooldownUntil
            )
        }

        val status = fetchFromItunesMovieCatalog(query)
        val hits = status.hits.orEmpty()
        return ItunesSearchOutcome(
            hits = hits,
            hadFailure = status.hits == null,
            rateLimited = status.rateLimited,
            nonRateLimitFailure = status.hits == null && !status.rateLimited,
            rateLimitCooldownUntilMs = status.cooldownUntilMs
        )
    }

    private suspend fun fetchFromItunesMovieCatalog(
        query: String
    ): ItunesFetchStatus {
        val encoded = URLEncoder.encode(query.trim(), Charsets.UTF_8.name())
        val endpoint = "https://itunes.apple.com/search?term=$encoded&entity=movie&limit=25"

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

        val parsed = ArrayList<GlobalSearchResult>(resultsArray.size())
        val seenKeys = HashSet<String>()

        for (i in 0 until resultsArray.size()) {
            val item = resultsArray.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val cleanTitle = safeString(item, "trackName")
                .ifBlank { safeString(item, "collectionName") }
                .trim()
            if (cleanTitle.isBlank()) continue

            if (!matchesCatalogQuery(query = query, title = cleanTitle, cast = "")) {
                continue
            }

            val titleNorm = normalizeText(cleanTitle)
            if (titleNorm.isBlank()) continue

            val rawArt = safeString(item, "artworkUrl100").trim()
            val posterUrl = if (rawArt.isNotBlank()) rawArt.replace("100x100bb", "600x600bb") else ""
            if (posterUrl.isBlank()) continue

            val releaseDate = safeString(item, "releaseDate")
            val year = extractFourDigitYear(releaseDate)
            val genre = safeString(item, "primaryGenreName").replace("&", "•").trim()
            val overview = safeString(item, "longDescription").ifBlank { safeString(item, "shortDescription") }.trim()
            val itunesId = safeLong(item, "trackId") ?: safeLong(item, "collectionId")
            val dedupeKey = if (itunesId != null && itunesId > 0L) {
                "movie|id|$itunesId"
            } else {
                "movie|title|$titleNorm|$year"
            }
            if (!seenKeys.add(dedupeKey)) continue

            val canonicalId = if (itunesId != null && itunesId > 0L) {
                "itunes_movie_$itunesId"
            } else {
                "itunes_movie_${titleNorm.replace(' ', '_')}_$i"
            }

            val candidatePosters = listOf(posterUrl)
            val scoreBreakdown = computeOnlineRelevanceScore(
                query = query,
                title = cleanTitle,
                originalTitle = cleanTitle,
                year = year,
                posterUrl = posterUrl,
                candidatePosterUrls = candidatePosters,
                rating = 0.0,
                popularity = (resultsArray.size() - i).coerceAtLeast(0).toDouble(),
                voteCount = 0,
                imdbRank = Int.MAX_VALUE
            )
            parsed.add(
                GlobalSearchResult(
                    id = canonicalId,
                    title = cleanTitle,
                    originalTitle = cleanTitle,
                    mediaType = SearchMediaType.MOVIE,
                    isInDrive = false,
                    year = year,
                    overview = overview,
                    rating = 0.0,
                    posterUrl = posterUrl,
                    candidatePosterUrls = candidatePosters,
                    backdropUrl = "",
                    genre = genre,
                    castSubtitle = "",
                    imdbId = "",
                    driveMediaItem = null,
                    parentSeriesItem = null,
                    episodeId = null,
                    seasonNumber = null,
                    episodeNumber = null,
                    externalSource = "ITUNES",
                    externalId = canonicalId,
                    popularity = (resultsArray.size() - i).coerceAtLeast(0).toDouble(),
                    voteCount = 0,
                    imdbRank = Int.MAX_VALUE,
                    titleMatchScore = scoreBreakdown.titleMatchScore,
                    popularityScore = scoreBreakdown.popularityScore,
                    relevanceScore = scoreBreakdown.relevanceScore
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

    internal fun mergeOnlineProviderResults(
        query: String,
        imdbHits: List<GlobalSearchResult>,
        tmdbHits: List<GlobalSearchResult>,
        cinemetaHits: List<GlobalSearchResult>,
        itunesHits: List<GlobalSearchResult>,
        intent: ParsedSearchIntent? = null
    ): List<GlobalSearchResult> {
        fun isActorHit(item: GlobalSearchResult): Boolean {
            if (intent != null && !intent.isPureGenreQuery && intent.coreSubjectQuery.length >= 2) {
                if (item.castSubtitle.isNotBlank() && matchesSubjectInCast(intent.coreSubjectQuery, item.castSubtitle)) {
                    return true
                }
            }
            return item.castSubtitle.contains(" • as ") || item.castSubtitle.contains(" • Director")
        }

        data class MergedBucket(
            var primary: GlobalSearchResult,
            var tmdbExternalId: String? = primary.externalId
                .takeIf { primary.externalSource.equals("TMDB", ignoreCase = true) && it.isNotBlank() },
            var imdbPosterUrl: String = "",
            var imdbFullPosterUrl: String = "",
            var cinemetaPosterUrl: String = "",
            var tmdbPosterUrl: String = "",
            var itunesPosterUrl: String = "",
            val otherPosterUrls: LinkedHashSet<String> = linkedSetOf(),
            val providerIds: LinkedHashSet<String> = collectProviderIds(primary),
            var actorMatch: Boolean = isActorHit(primary)
        )

        fun captureCandidatePosters(bucket: MergedBucket, candidate: GlobalSearchResult) {
            val allCandidateUrls = buildList {
                if (candidate.posterUrl.isNotBlank()) add(candidate.posterUrl.trim())
                candidate.fallbackPosterUrl?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
                for (u in candidate.candidatePosterUrls) {
                    val trimmed = u.trim()
                    if (trimmed.isNotBlank()) add(trimmed)
                }
            }.distinct()

            for (url in allCandidateUrls) {
                if (url.contains("images.metahub.space", ignoreCase = true)) continue
                when {
                    candidate.externalSource.equals("IMDB", ignoreCase = true) -> {
                        if (url.contains("_V1_UX600_", ignoreCase = true)) {
                            if (bucket.imdbPosterUrl.isBlank()) bucket.imdbPosterUrl = url
                        } else if (url.contains("._V1_.", ignoreCase = true)) {
                            if (bucket.imdbFullPosterUrl.isBlank()) bucket.imdbFullPosterUrl = url
                        } else {
                            if (bucket.imdbPosterUrl.isBlank()) bucket.imdbPosterUrl = url
                            else bucket.otherPosterUrls.add(url)
                        }
                    }
                    candidate.externalSource.equals("CINEMETA", ignoreCase = true) -> {
                        if (bucket.cinemetaPosterUrl.isBlank()) bucket.cinemetaPosterUrl = url
                        else bucket.otherPosterUrls.add(url)
                    }
                    candidate.externalSource.equals("TMDB", ignoreCase = true) -> {
                        if (bucket.tmdbPosterUrl.isBlank()) bucket.tmdbPosterUrl = url
                        else bucket.otherPosterUrls.add(url)
                    }
                    candidate.externalSource.equals("ITUNES", ignoreCase = true) -> {
                        if (bucket.itunesPosterUrl.isBlank()) bucket.itunesPosterUrl = url
                        else bucket.otherPosterUrls.add(url)
                    }
                    else -> bucket.otherPosterUrls.add(url)
                }
            }
        }

        val buckets = ArrayList<MergedBucket>()

        fun dedupeKeysFor(item: GlobalSearchResult): List<String> {
            val keys = ArrayList<String>(2)
            val k1 = normalizeDedupeKey(item.title)
            if (k1.isNotBlank()) keys.add(k1)
            val k2 = normalizeDedupeKey(item.originalTitle)
            if (k2.isNotBlank() && k2 !in keys) keys.add(k2)
            return keys
        }

        fun startsWithSequelNumber(suffix: String): Boolean {
            if (suffix.isBlank()) return false
            val firstTok = suffix.substringBefore(' ').trim()
            if (firstTok.all { it.isDigit() } && firstTok != "1") return true
            if (suffix.startsWith("part ") || suffix.startsWith("vol ") || suffix.startsWith("volume ") || suffix.startsWith("chapter ")) {
                val restTok = suffix.substringAfter(' ').trim().substringBefore(' ')
                if (restTok in setOf("2", "3", "4", "5", "6", "two", "three", "four", "five", "six")) {
                    return true
                }
            }
            return false
        }

        fun titlesMatchRuleC(bucket: MergedBucket, b: GlobalSearchResult): Boolean {
            val a = bucket.primary
            if (a.mediaType != b.mediaType) return false

            // Never merge two items with conflicting verified canonical IDs
            if (a.imdbId.startsWith("tt") && b.imdbId.startsWith("tt") && !a.imdbId.equals(b.imdbId, ignoreCase = true)) {
                return false
            }
            if (bucket.tmdbExternalId != null &&
                b.externalSource.equals("TMDB", ignoreCase = true) &&
                b.externalId.isNotBlank() &&
                !bucket.tmdbExternalId.equals(b.externalId, ignoreCase = true)
            ) {
                return false
            }

            val keysA = dedupeKeysFor(a)
            val keysB = dedupeKeysFor(b)
            if (keysA.isEmpty() || keysB.isEmpty()) return false

            val y1 = a.year.toIntOrNull()
            val y2 = b.year.toIntOrNull()
            val yearsWithinOneOrBlank = y1 == null || y2 == null || kotlin.math.abs(y1 - y2) <= 1
            if (!yearsWithinOneOrBlank) return false

            if (keysA.any { ka -> keysB.any { kb -> ka == kb } }) {
                return true
            }

            // Same-year title prefix match (e.g., "Dead Reckoning" and "Dead Reckoning Part One", both 2023)
            if (y1 != null && y2 != null && y1 == y2) {
                return keysA.any { ka ->
                    keysB.any { kb ->
                        when {
                            ka.startsWith("$kb ") -> !startsWithSequelNumber(ka.removePrefix(kb).trim())
                            kb.startsWith("$ka ") -> !startsWithSequelNumber(kb.removePrefix(ka).trim())
                            else -> false
                        }
                    }
                }
            }

            return false
        }

        fun providerTitlePriority(source: String): Int = when (source.uppercase()) {
            "IMDB" -> 4
            "TMDB" -> 3
            "CINEMETA" -> 2
            "ITUNES" -> 1
            else -> 0
        }

        fun mergeInto(bucket: MergedBucket, candidate: GlobalSearchResult) {
            val base = bucket.primary
            bucket.providerIds.addAll(collectProviderIds(candidate))
            captureCandidatePosters(bucket, candidate)

            val candIsTmdb = candidate.externalSource.equals("TMDB", ignoreCase = true)
            if (bucket.tmdbExternalId == null && candIsTmdb && candidate.externalId.isNotBlank()) {
                bucket.tmdbExternalId = candidate.externalId
            }

            val adoptCandidateTitle = candidate.title.isNotBlank() &&
                providerTitlePriority(candidate.externalSource) > providerTitlePriority(base.externalSource)
            val resolvedTitle = if (adoptCandidateTitle) candidate.title else base.title

            val resolvedOriginalTitle = when {
                base.originalTitle.isBlank() -> candidate.originalTitle
                base.originalTitle.equals(base.title, ignoreCase = true) &&
                    candidate.originalTitle.isNotBlank() &&
                    !candidate.originalTitle.equals(resolvedTitle, ignoreCase = true) -> candidate.originalTitle
                else -> base.originalTitle
            }

            val y1 = base.year.toIntOrNull()
            val y2 = candidate.year.toIntOrNull()
            val resolvedYear = when {
                y1 != null && y2 != null -> minOf(y1, y2).toString()
                base.year.isNotBlank() -> base.year
                else -> candidate.year
            }

            val baseConfidence = when {
                base.voteCount >= 50 -> 3
                base.imdbId.startsWith("tt") && base.rating > 0.0 -> 2
                base.rating > 0.0 -> 1
                else -> 0
            }
            val candConfidence = when {
                candidate.voteCount >= 50 -> 3
                candidate.imdbId.startsWith("tt") && candidate.rating > 0.0 -> 2
                candidate.rating > 0.0 -> 1
                else -> 0
            }
            val resolvedRating = when {
                candConfidence > baseConfidence -> candidate.rating
                baseConfidence > candConfidence -> base.rating
                candIsTmdb && candidate.rating > 0.0 -> candidate.rating
                base.rating > 0.0 -> base.rating
                else -> candidate.rating
            }

            if (isActorHit(candidate)) {
                bucket.actorMatch = true
            }
            val resolvedCastSubtitle = when {
                base.castSubtitle.isBlank() -> candidate.castSubtitle
                !base.castSubtitle.contains(" • ") && candidate.castSubtitle.contains(" • ") -> candidate.castSubtitle
                else -> base.castSubtitle
            }

            bucket.primary = base.copy(
                title = resolvedTitle,
                originalTitle = resolvedOriginalTitle,
                year = resolvedYear,
                overview = base.overview.ifBlank { candidate.overview },
                rating = resolvedRating,
                backdropUrl = base.backdropUrl.ifBlank { candidate.backdropUrl },
                genre = base.genre.ifBlank { candidate.genre },
                castSubtitle = resolvedCastSubtitle,
                imdbId = base.imdbId.ifBlank { candidate.imdbId },
                externalId = base.externalId.ifBlank { candidate.externalId },
                externalSource = if (adoptCandidateTitle) candidate.externalSource else base.externalSource,
                popularity = maxOf(base.popularity, candidate.popularity),
                voteCount = maxOf(base.voteCount, candidate.voteCount),
                imdbRank = minOf(base.imdbRank, candidate.imdbRank)
            )
        }

        fun findBestBucket(
            candidate: GlobalSearchResult,
            batchTitleYearCounts: Map<Triple<String, String, SearchMediaType>, Int>
        ): MergedBucket? {
            // Rule A: Exact imdbId + mediaType
            if (candidate.imdbId.startsWith("tt")) {
                val idMatch = buckets.firstOrNull {
                    it.primary.mediaType == candidate.mediaType &&
                        it.primary.imdbId.equals(candidate.imdbId, ignoreCase = true)
                }
                if (idMatch != null) return idMatch
            }
            // Rule B: Exact tmdbId + mediaType
            if (candidate.externalSource.equals("TMDB", ignoreCase = true) && candidate.externalId.isNotBlank()) {
                val tmdbMatch = buckets.firstOrNull {
                    it.primary.mediaType == candidate.mediaType &&
                        it.tmdbExternalId != null &&
                        it.tmdbExternalId.equals(candidate.externalId, ignoreCase = true)
                }
                if (tmdbMatch != null) return tmdbMatch
            }

            // Rule C: Normalized franchise-safe title + year (±1 or blank)
            val candBatchKey = Triple(normalizeDedupeKey(candidate.title), candidate.year.trim(), candidate.mediaType)
            val candTitleCount = batchTitleYearCounts[candBatchKey] ?: 0
            if (candTitleCount > 1) return null

            val titleMatches = buckets.filter { titlesMatchRuleC(it, candidate) }
            if (titleMatches.isEmpty()) return null
            if (titleMatches.size == 1) return titleMatches.first()

            // Disambiguate by exact year if candidate has a year
            val candYear = candidate.year.toIntOrNull() ?: return null
            val exactYearMatches = titleMatches.filter { it.primary.year.toIntOrNull() == candYear }
            return if (exactYearMatches.size == 1) exactYearMatches.first() else null
        }

        fun mergeBatch(
            hits: List<GlobalSearchResult>,
            allowNewBuckets: Boolean
        ) {
            val batchTitleYearCounts = hits.groupingBy {
                Triple(normalizeDedupeKey(it.title), it.year.trim(), it.mediaType)
            }.eachCount()
            for (hit in hits) {
                val existing = findBestBucket(hit, batchTitleYearCounts)
                if (existing != null) {
                    mergeInto(existing, hit)
                } else if (allowNewBuckets) {
                    val bucket = MergedBucket(primary = hit)
                    captureCandidatePosters(bucket, hit)
                    buckets.add(bucket)
                }
            }
        }

        // 1. Seed with IMDb (tt... ID, castSubtitle, imdbRank, IMDb posters)
        mergeBatch(imdbHits, allowNewBuckets = true)

        // 2. Merge TMDB (Movie p1+p2, TV, Collection parts)
        mergeBatch(tmdbHits, allowNewBuckets = true)

        // 3. Merge Cinemeta (Movie + Series catalogs up to 40 each)
        mergeBatch(cinemetaHits, allowNewBuckets = true)

        // 4. Merge iTunes Movie catalog
        val eligibleItunesHits = if (buckets.isEmpty()) {
            itunesHits
        } else {
            itunesHits.filterNot { it.externalSource.equals("ITUNES_SEASON", ignoreCase = true) }
        }
        mergeBatch(eligibleItunesHits, allowNewBuckets = true)

        return buckets.map { bucket ->
            val base = bucket.primary
            val resolvedImdbId = base.imdbId.trim()
            val metahubUrl = if (resolvedImdbId.startsWith("tt")) {
                "https://images.metahub.space/poster/medium/$resolvedImdbId/img"
            } else {
                ""
            }

            // ISP-resilient poster order:
            // IMDb ._V1_UX600_.jpg -> MetaHub -> Cinemeta poster -> TMDB w500 -> iTunes 600x600bb.jpg -> IMDb ._V1_.jpg
            val orderedCandidatePosters = buildList {
                if (bucket.imdbPosterUrl.isNotBlank()) add(bucket.imdbPosterUrl)
                if (metahubUrl.isNotBlank()) add(metahubUrl)
                if (bucket.cinemetaPosterUrl.isNotBlank()) add(bucket.cinemetaPosterUrl)
                if (bucket.tmdbPosterUrl.isNotBlank()) add(bucket.tmdbPosterUrl)
                if (bucket.itunesPosterUrl.isNotBlank()) add(bucket.itunesPosterUrl)
                if (bucket.imdbFullPosterUrl.isNotBlank()) add(bucket.imdbFullPosterUrl)
                for (extra in bucket.otherPosterUrls) {
                    if (extra.isNotBlank()) add(extra)
                }
            }.distinct()

            val primaryPoster = orderedCandidatePosters.firstOrNull().orEmpty()
            val fallbackPoster = orderedCandidatePosters.getOrNull(1)

            val scoreBreakdown = computeOnlineRelevanceScore(
                query = query,
                title = base.title,
                originalTitle = base.originalTitle,
                year = base.year,
                posterUrl = primaryPoster,
                candidatePosterUrls = orderedCandidatePosters,
                rating = base.rating,
                popularity = base.popularity,
                voteCount = base.voteCount,
                imdbRank = base.imdbRank,
                castSubtitle = base.castSubtitle,
                imdbId = resolvedImdbId,
                intent = intent,
                genre = base.genre,
                mediaType = base.mediaType,
                actorMatch = bucket.actorMatch
            )

            base.copy(
                posterUrl = primaryPoster,
                fallbackPosterUrl = fallbackPoster,
                candidatePosterUrls = orderedCandidatePosters,
                titleMatchScore = scoreBreakdown.titleMatchScore,
                popularityScore = scoreBreakdown.popularityScore,
                relevanceScore = scoreBreakdown.relevanceScore,
                matchedProviderIds = bucket.providerIds.toSet()
            )
        }.sortedWith(
            compareByDescending<GlobalSearchResult> { it.relevanceScore }
                .thenByDescending { it.voteCount }
                .thenByDescending { it.popularity }
                .thenByDescending { it.rating }
                .thenBy { it.title.lowercase() }
        )
    }

    internal data class OnlineScoreBreakdown(
        val titleMatchScore: Int,
        val popularityScore: Int,
        val relevanceScore: Int
    )

    internal fun computeOnlineRelevanceScore(
        query: String,
        title: String,
        originalTitle: String = "",
        year: String = "",
        posterUrl: String = "",
        candidatePosterUrls: List<String> = emptyList(),
        rating: Double = 0.0,
        popularity: Double = 0.0,
        voteCount: Int = 0,
        imdbRank: Int = Int.MAX_VALUE,
        castSubtitle: String = "",
        imdbId: String = "",
        intent: ParsedSearchIntent? = null,
        genre: String = "",
        mediaType: SearchMediaType? = null,
        actorMatch: Boolean = false
    ): OnlineScoreBreakdown {
        val effectiveQuery = if (intent != null && !intent.isPureGenreQuery && intent.cleanedEntityQuery.isNotBlank()) {
            intent.cleanedEntityQuery
        } else {
            query
        }
        val qLower = effectiveQuery.trim().lowercase()
        val qNorm = normalizeFranchiseText(effectiveQuery)
        val qLeet = normalizeLeetspeak(qNorm)
        val qTokens = tokenize(qNorm)
        val qLeetTokens = tokenize(qLeet)
        val qSigTokens = significantQueryTokens(qLeet.ifBlank { qNorm })

        val titleScore = if (intent?.isPureGenreQuery == true) {
            0
        } else {
            scoreOnlineTitleCandidate(
                qLower = qLower,
                qNorm = qNorm,
                qLeet = qLeet,
                qTokens = qTokens,
                qLeetTokens = qLeetTokens,
                qSigTokens = qSigTokens,
                candidate = title
            )
        }
        val origTitleScore = if (intent?.isPureGenreQuery != true &&
            originalTitle.isNotBlank() &&
            !originalTitle.equals(title, ignoreCase = true)
        ) {
            scoreOnlineTitleCandidate(
                qLower = qLower,
                qNorm = qNorm,
                qLeet = qLeet,
                qTokens = qTokens,
                qLeetTokens = qLeetTokens,
                qSigTokens = qSigTokens,
                candidate = originalTitle
            )
        } else {
            0
        }
        val isActorMatched = actorMatch || (
            intent != null &&
                !intent.isPureGenreQuery &&
                intent.coreSubjectQuery.length >= 2 &&
                castSubtitle.isNotBlank() &&
                matchesSubjectInCast(intent.coreSubjectQuery, castSubtitle)
            )
        val castBonus = when {
            isActorMatched -> 240
            titleScore == 0 && origTitleScore == 0 && castSubtitle.isNotBlank() &&
                matchesCastTokens(qSigTokens, qNorm, castSubtitle) -> 90
            else -> 0
        }
        val titleMatchScore = maxOf(titleScore, origTitleScore, castBonus).coerceIn(0, 280)

        val safeVotes = voteCount.coerceAtLeast(0)
        val safePopularity = if (popularity.isFinite()) popularity.coerceAtLeast(0.0) else 0.0
        val safeRating = if (rating.isFinite()) rating.coerceIn(0.0, 10.0) else 0.0

        val votePts = (ln((safeVotes + 1).toDouble()) * 36.0).toInt()
        val popPts = (ln(safePopularity + 1.0) * 24.0).toInt()
        val imdbPts = if (imdbRank in 1..50000) {
            maxOf(0, 200 - (ln(imdbRank.toDouble()) * 20.0).toInt())
        } else {
            0
        }
        val ratingPts = if (safeVotes >= 50 || (imdbId.startsWith("tt") && safeRating >= 5.0)) {
            (safeRating * 6.0).toInt()
        } else {
            0
        }

        val popularityScore = maxOf(
            votePts + popPts + ratingPts,
            imdbPts + (votePts / 2) + if (votePts == 0) ratingPts else 0
        ).coerceIn(0, 520)

        val hasAnyPoster = posterUrl.isNotBlank() || candidatePosterUrls.any { it.isNotBlank() }
        val posterPenalty = if (!hasAnyPoster) -120 else 0
        val yearPenalty = if (year.isBlank()) -40 else 0
        val metadataAdjustment = posterPenalty + yearPenalty

        val matchedGenreCount = if (intent != null && intent.matchedGenres.isNotEmpty()) {
            countMatchedGenres(genre, intent.matchedGenres)
        } else {
            0
        }
        val genreAdjustment = when {
            intent == null || intent.matchedGenres.isEmpty() -> 0
            isActorMatched && matchedGenreCount > 0 -> 90
            intent.isPureGenreQuery -> when {
                matchedGenreCount >= 2 -> 120
                matchedGenreCount == 1 -> 60
                else -> 0
            }
            titleScore == 0 && origTitleScore == 0 && !isActorMatched && intent.coreSubjectQuery.length >= 2 -> -120
            matchedGenreCount >= 2 -> 120
            matchedGenreCount == 1 -> 90
            else -> 0
        }

        val mediaHintAdjustment = if (intent != null && mediaType != null) {
            when (intent.mediaHint) {
                SearchMediaHint.MOVIE_PREFERRED -> when (mediaType) {
                    SearchMediaType.MOVIE -> 80
                    SearchMediaType.TV_SERIES -> -80
                    else -> 0
                }
                SearchMediaHint.SERIES_PREFERRED -> when (mediaType) {
                    SearchMediaType.TV_SERIES -> 80
                    SearchMediaType.MOVIE -> -80
                    else -> 0
                }
                SearchMediaHint.NONE -> 0
            }
        } else {
            0
        }

        val relevanceScore = titleMatchScore + popularityScore + metadataAdjustment + genreAdjustment + mediaHintAdjustment
        return OnlineScoreBreakdown(
            titleMatchScore = titleMatchScore,
            popularityScore = popularityScore,
            relevanceScore = relevanceScore
        )
    }

    private fun scoreOnlineTitleCandidate(
        qLower: String,
        qNorm: String,
        qLeet: String,
        qTokens: List<String>,
        qLeetTokens: List<String>,
        qSigTokens: List<String>,
        candidate: String
    ): Int {
        if (candidate.isBlank()) return 0
        val candLower = candidate.trim().lowercase()
        val candNorm = normalizeFranchiseText(candidate)
        if (candNorm.isBlank() && candLower.isBlank()) return 0
        val candLeet = normalizeLeetspeak(candNorm)
        val candTokens = tokenize(candNorm)
        val candLeetTokens = tokenize(candLeet)

        // 1. Exact normalized match (including leetspeak & '&'/'and')
        if (candLower == qLower ||
            (qNorm.isNotBlank() && candNorm == qNorm) ||
            (qLeet.isNotBlank() && candLeet == qLeet)
        ) {
            return 260
        }

        // 2. Direct franchise / subtitle prefix match (e.g., "Mission: Impossible - Rogue Nation")
        if ((qLower.isNotBlank() && (candLower.startsWith("$qLower ") || candLower.startsWith("$qLower:"))) ||
            (qNorm.isNotBlank() && candNorm.startsWith("$qNorm ")) ||
            (qLeet.isNotBlank() && candLeet.startsWith("$qLeet "))
        ) {
            return 245
        }

        // 3. All query tokens present in title
        if ((qTokens.isNotEmpty() && candTokens.isNotEmpty() && qTokens.all { it in candTokens }) ||
            (qLeetTokens.isNotEmpty() && candLeetTokens.isNotEmpty() && qLeetTokens.all { it in candLeetTokens }) ||
            (qSigTokens.isNotEmpty() && candLeetTokens.isNotEmpty() && qSigTokens.all { it in candLeetTokens })
        ) {
            return 200
        }

        // 4. Partial token / substring match
        if ((qLower.isNotBlank() && candLower.contains(qLower)) ||
            (qNorm.isNotBlank() && candNorm.contains(qNorm)) ||
            (qLeet.isNotBlank() && candLeet.contains(qLeet)) ||
            (qSigTokens.isNotEmpty() && qSigTokens.any { tok -> tok.length >= 3 && tok in candLeetTokens }) ||
            (qTokens.size > 1 && allTokensMatchText(qTokens, candNorm)) ||
            (qLeetTokens.size > 1 && allTokensMatchText(qLeetTokens, candLeet))
        ) {
            return 90
        }

        return 0
    }

    private fun matchesCastTokens(
        qSigTokens: List<String>,
        qNorm: String,
        castSubtitle: String
    ): Boolean {
        val castNorm = normalizeFranchiseText(castSubtitle)
        if (castNorm.isBlank()) return false
        if (qNorm.length >= 3 && castNorm.contains(qNorm)) return true
        val castTokens = tokenize(castNorm)
        return qSigTokens.isNotEmpty() && qSigTokens.all { it in castTokens }
    }

    private fun matchesCatalogQuery(
        query: String,
        title: String,
        cast: String
    ): Boolean {
        val qNorm = normalizeFranchiseText(query)
        val qLeet = normalizeLeetspeak(qNorm)
        val qSig = significantQueryTokens(qLeet.ifBlank { qNorm })
        if (qSig.isEmpty()) return true

        val tNorm = normalizeFranchiseText(title)
        val tLeet = normalizeLeetspeak(tNorm)
        val tTokens = tokenize(tLeet.ifBlank { tNorm })

        if (tNorm == qNorm || tLeet == qLeet || tNorm.startsWith("$qNorm ") || tLeet.startsWith("$qLeet ")) {
            return true
        }
        val titleMatchesTokens = qSig.all { qt ->
            tTokens.any { ct ->
                ct == qt || (qSig.size == 1 && qt.length >= 3 && ct.startsWith(qt))
            }
        }
        if (titleMatchesTokens) return true

        if (cast.isNotBlank() && matchesCastTokens(qSig, qNorm, cast)) {
            return true
        }
        return false
    }

    private fun significantQueryTokens(normalized: String): List<String> {
        val all = tokenize(normalized)
        if (all.isEmpty()) return emptyList()
        val filtered = all.filter { it !in QUERY_STOPWORDS }
        return filtered.ifEmpty { all }
    }

    private fun normalizeFranchiseText(text: String): String {
        if (text.isBlank()) return ""
        return text.lowercase()
            .replace("&", " and ")
            .replace(NON_ALNUM_REGEX, " ")
            .trim()
            .replace(Regex("\\s+"), " ")
    }

    private fun normalizeDedupeKey(raw: String): String {
        if (raw.isBlank()) return ""
        val base = raw.trim()
            .lowercase()
            .replace("&", " and ")
            .replace(Regex("[:–—\\-]+"), " ")
            .replace(UNICODE_NON_ALNUM_REGEX, " ")
            .trim()
        if (base.isBlank()) return ""
        return base.split(Regex("\\s+")).joinToString(" ") { rawToken ->
            val romanMapped = when (rawToken) {
                "ii" -> "2"
                "iii" -> "3"
                "iv" -> "4"
                "v" -> "5"
                "vi" -> "6"
                else -> rawToken
            }
            normalizeLeetspeak(romanMapped)
        }
    }

    private fun extractStringArrayOrCsv(
        obj: JsonObject,
        key: String,
        maxItems: Int,
        separator: String
    ): String {
        val elem = obj.get(key) ?: return ""
        if (elem.isJsonArray) {
            val arr = elem.asJsonArray
            val list = ArrayList<String>(maxItems)
            for (i in 0 until arr.size()) {
                val text = arr.get(i)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString?.trim().orEmpty()
                if (text.isNotBlank() && text !in list) {
                    list.add(text)
                    if (list.size >= maxItems) break
                }
            }
            return list.joinToString(separator)
        }
        if (elem.isJsonPrimitive) {
            return elem.asString?.trim().orEmpty()
        }
        return ""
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
