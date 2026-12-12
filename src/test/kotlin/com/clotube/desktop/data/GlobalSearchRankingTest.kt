package com.clotube.desktop.data

import com.clotube.desktop.model.GlobalSearchResult
import com.clotube.desktop.model.SearchMediaType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlobalSearchRankingTest {

    @Test
    fun popularMoviesAndSequelsOutrankObscureExactMatches() {
        val extraction2020 = DesktopGlobalSearchEngine.computeOnlineRelevanceScore(
            query = "extraction",
            title = "Extraction",
            year = "2020",
            posterUrl = "https://image.tmdb.org/t/p/w500/extraction2020.jpg",
            candidatePosterUrls = listOf("https://image.tmdb.org/t/p/w500/extraction2020.jpg"),
            rating = 7.3,
            popularity = 65.0,
            voteCount = 6300,
            imdbRank = 140
        )

        val extraction2 = DesktopGlobalSearchEngine.computeOnlineRelevanceScore(
            query = "extraction",
            title = "Extraction 2",
            year = "2023",
            posterUrl = "https://image.tmdb.org/t/p/w500/extraction2.jpg",
            candidatePosterUrls = listOf("https://image.tmdb.org/t/p/w500/extraction2.jpg"),
            rating = 7.5,
            popularity = 55.0,
            voteCount = 4100,
            imdbRank = 260
        )

        val obscureExact = DesktopGlobalSearchEngine.computeOnlineRelevanceScore(
            query = "extraction",
            title = "Extraction",
            year = "2013",
            posterUrl = "https://image.tmdb.org/t/p/w500/obscure.jpg",
            candidatePosterUrls = listOf("https://image.tmdb.org/t/p/w500/obscure.jpg"),
            rating = 10.0,
            popularity = 0.6,
            voteCount = 1,
            imdbRank = Int.MAX_VALUE
        )

        val posterlessNoYear = DesktopGlobalSearchEngine.computeOnlineRelevanceScore(
            query = "extraction",
            title = "Extraction",
            year = "",
            posterUrl = "",
            candidatePosterUrls = emptyList(),
            rating = 10.0,
            popularity = 0.0,
            voteCount = 0,
            imdbRank = Int.MAX_VALUE
        )

        assertTrue(extraction2020.relevanceScore > extraction2.relevanceScore)
        assertTrue(extraction2.relevanceScore > obscureExact.relevanceScore)
        assertTrue(obscureExact.relevanceScore > posterlessNoYear.relevanceScore)
        // 1-vote 10.0 without tt... IMDb ID must not earn rating bonus
        assertEquals(35, obscureExact.popularityScore)
    }

    @Test
    fun leetspeakMatchesSevenAndSe7en() {
        val se7enScore = DesktopGlobalSearchEngine.computeOnlineRelevanceScore(
            query = "se7en",
            title = "Se7en",
            year = "1995",
            posterUrl = "https://image.tmdb.org/t/p/w500/se7en.jpg",
            candidatePosterUrls = listOf("https://image.tmdb.org/t/p/w500/se7en.jpg"),
            rating = 8.4,
            popularity = 50.0,
            voteCount = 21000,
            imdbRank = 90
        )
        val sevenNormalizedScore = DesktopGlobalSearchEngine.computeOnlineRelevanceScore(
            query = "se7en",
            title = "Seven",
            year = "1995",
            posterUrl = "https://image.tmdb.org/t/p/w500/seven.jpg",
            candidatePosterUrls = listOf("https://image.tmdb.org/t/p/w500/seven.jpg"),
            rating = 8.4,
            popularity = 50.0,
            voteCount = 21000,
            imdbRank = 90
        )

        assertEquals(260, se7enScore.titleMatchScore)
        assertEquals(260, sevenNormalizedScore.titleMatchScore)
    }

    @Test
    fun mergeCombinesSameTitleDifferentYearsAndOrdersIspResilientPosters() {
        val imdb2020 = GlobalSearchResult(
            id = "tt8936646",
            title = "Extraction",
            originalTitle = "Extraction",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "2020",
            posterUrl = "https://m.media-amazon.com/images/M/imdb2020._V1_UX600_.jpg",
            candidatePosterUrls = listOf(
                "https://m.media-amazon.com/images/M/imdb2020._V1_UX600_.jpg",
                "https://images.metahub.space/poster/medium/tt8936646/img",
                "https://m.media-amazon.com/images/M/imdb2020._V1_.jpg"
            ),
            castSubtitle = "Chris Hemsworth, Rudhraksh Jaiswal",
            imdbId = "tt8936646",
            externalSource = "IMDB",
            externalId = "tt8936646",
            imdbRank = 140
        )
        val imdb2015 = GlobalSearchResult(
            id = "tt4382872",
            title = "Extraction",
            originalTitle = "Extraction",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "2015",
            posterUrl = "https://m.media-amazon.com/images/M/imdb2015._V1_UX600_.jpg",
            castSubtitle = "Kellan Lutz, Bruce Willis",
            imdbId = "tt4382872",
            externalSource = "IMDB",
            externalId = "tt4382872",
            imdbRank = 4200
        )
        val cinemeta2020 = GlobalSearchResult(
            id = "tt8936646",
            title = "Extraction",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "2020",
            posterUrl = "https://cinemeta.example/extraction2020.jpg",
            imdbId = "tt8936646",
            externalSource = "CINEMETA",
            externalId = "tt8936646"
        )
        val tmdb2020 = GlobalSearchResult(
            id = "tmdb_movie_545609",
            title = "Extraction",
            originalTitle = "Extraction",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "2020",
            overview = "A black-market mercenary...",
            rating = 7.3,
            posterUrl = "https://image.tmdb.org/t/p/w500/tmdb2020.jpg",
            backdropUrl = "https://image.tmdb.org/t/p/w780/backdrop2020.jpg",
            externalSource = "TMDB",
            externalId = "tmdb_movie_545609",
            popularity = 60.0,
            voteCount = 6300
        )
        val itunes2020 = GlobalSearchResult(
            id = "itunes_movie_545609",
            title = "Extraction",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "2020",
            posterUrl = "https://is1-ssl.mzstatic.com/image/thumb/extraction/600x600bb.jpg",
            externalSource = "ITUNES",
            externalId = "itunes_movie_545609"
        )
        val tmdb2015 = GlobalSearchResult(
            id = "tmdb_movie_326425",
            title = "Extraction",
            originalTitle = "Extraction",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "2015",
            overview = "A former CIA operative...",
            rating = 4.6,
            posterUrl = "https://image.tmdb.org/t/p/w500/tmdb2015.jpg",
            backdropUrl = "https://image.tmdb.org/t/p/w780/backdrop2015.jpg",
            externalSource = "TMDB",
            externalId = "tmdb_movie_326425",
            popularity = 12.0,
            voteCount = 450
        )

        val merged = DesktopGlobalSearchEngine.mergeOnlineProviderResults(
            query = "extraction",
            imdbHits = listOf(imdb2020, imdb2015),
            tmdbHits = listOf(tmdb2020, tmdb2015),
            cinemetaHits = listOf(cinemeta2020),
            itunesHits = listOf(itunes2020)
        )

        assertEquals(2, merged.size)
        val top = merged.first()
        assertEquals("2020", top.year)
        assertEquals("tt8936646", top.imdbId)
        assertEquals(6300, top.voteCount)
        assertEquals(140, top.imdbRank)
        assertEquals("Chris Hemsworth, Rudhraksh Jaiswal", top.castSubtitle)
        assertEquals("A black-market mercenary...", top.overview)
        assertEquals(
            listOf(
                "https://m.media-amazon.com/images/M/imdb2020._V1_UX600_.jpg",
                "https://images.metahub.space/poster/medium/tt8936646/img",
                "https://cinemeta.example/extraction2020.jpg",
                "https://image.tmdb.org/t/p/w500/tmdb2020.jpg",
                "https://is1-ssl.mzstatic.com/image/thumb/extraction/600x600bb.jpg",
                "https://m.media-amazon.com/images/M/imdb2020._V1_.jpg"
            ),
            top.candidatePosterUrls
        )
    }

    @Test
    fun franchiseSequelsRemainDistinctWhileDeadReckoningAndRomanNumeralsMerge() {
        val mi1 = GlobalSearchResult(
            id = "tt0117060",
            title = "Mission: Impossible",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "1996",
            imdbId = "tt0117060",
            externalSource = "CINEMETA",
            externalId = "tt0117060",
            posterUrl = "https://cinemeta.example/mi1.jpg"
        )
        val mi2Cinemeta = GlobalSearchResult(
            id = "tt0120755",
            title = "Mission: Impossible II",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "2000",
            imdbId = "tt0120755",
            externalSource = "CINEMETA",
            externalId = "tt0120755",
            posterUrl = "https://cinemeta.example/mi2.jpg"
        )
        val mi2Itunes = GlobalSearchResult(
            id = "itunes_movie_mi2",
            title = "Mission: Impossible 2",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "2000",
            externalSource = "ITUNES",
            externalId = "itunes_movie_mi2",
            posterUrl = "https://itunes.example/mi2_600x600bb.jpg"
        )
        val mi3 = GlobalSearchResult(
            id = "tt0317919",
            title = "Mission: Impossible III",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "2006",
            imdbId = "tt0317919",
            externalSource = "CINEMETA",
            externalId = "tt0317919",
            posterUrl = "https://cinemeta.example/mi3.jpg"
        )
        val miDeadReckoningTmdb = GlobalSearchResult(
            id = "tmdb_movie_575264",
            title = "Mission: Impossible - Dead Reckoning Part One",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "2023",
            voteCount = 4100,
            popularity = 70.0,
            rating = 7.6,
            externalSource = "TMDB",
            externalId = "tmdb_movie_575264",
            posterUrl = "https://image.tmdb.org/t/p/w500/mi7.jpg"
        )
        val miDeadReckoningImdb = GlobalSearchResult(
            id = "tt9603212",
            title = "Mission: Impossible - Dead Reckoning",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "2023",
            imdbId = "tt9603212",
            imdbRank = 180,
            externalSource = "IMDB",
            externalId = "tt9603212",
            posterUrl = "https://m.media-amazon.com/images/M/mi7._V1_UX600_.jpg"
        )
        val miFinalReckoning = GlobalSearchResult(
            id = "tt9603208",
            title = "Mission: Impossible - The Final Reckoning",
            mediaType = SearchMediaType.MOVIE,
            isInDrive = false,
            year = "2025",
            imdbId = "tt9603208",
            externalSource = "IMDB",
            externalId = "tt9603208",
            posterUrl = "https://m.media-amazon.com/images/M/mi8._V1_UX600_.jpg"
        )

        val merged = DesktopGlobalSearchEngine.mergeOnlineProviderResults(
            query = "mission impossible",
            imdbHits = listOf(miDeadReckoningImdb, miFinalReckoning),
            tmdbHits = listOf(miDeadReckoningTmdb),
            cinemetaHits = listOf(mi1, mi2Cinemeta, mi3),
            itunesHits = listOf(mi2Itunes)
        )

        // MI1 (1996), MI2 (2000 merged), MI3 (2006), Dead Reckoning (2023 merged), Final Reckoning (2025) = 5 distinct cards
        assertEquals(5, merged.size)
        val dr = merged.first { it.imdbId == "tt9603212" }
        assertEquals(4100, dr.voteCount)
        assertEquals(180, dr.imdbRank)
        val mi2 = merged.first { it.imdbId == "tt0120755" }
        assertTrue(mi2.candidatePosterUrls.contains("https://itunes.example/mi2_600x600bb.jpg"))
    }
}
