package com.clotube.desktop.data

import com.clotube.desktop.model.DesktopMediaItem
import com.clotube.desktop.model.GlobalSearchResult
import com.clotube.desktop.model.SearchMediaType
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchlistSameNameCollisionTest {

    @Test
    fun extractYearHandlesExplicitTagsWithoutFalsePositives() {
        assertEquals(2008, DesktopWatchlistManager.extractYear("2008"))
        assertEquals(2002, DesktopWatchlistManager.extractYear("2002–2003"))
        assertEquals(2008, DesktopWatchlistManager.extractYear("Taken (2008).mkv"))
        assertEquals(1999, DesktopWatchlistManager.extractYear("Taken [1999] 1080p.mkv"))
        assertEquals(null, DesktopWatchlistManager.extractYear("Blade Runner 2049"))
        assertEquals(2017, DesktopWatchlistManager.extractYear("Blade Runner 2049 (2017).mkv"))
    }

    @Test
    fun sameNameMoviesDoNotCollideOrOverwriteInWatchlist() = runBlocking {
        val testEmail = "test_taken_${System.nanoTime()}@clotube.test"
        try {
            val driveTaken2008 = GlobalSearchResult(
                id = "drive_file_taken_2008",
                title = "Taken",
                mediaType = SearchMediaType.MOVIE,
                isInDrive = true,
                year = "2008",
                imdbId = "tt0936501",
                externalSource = "DRIVE",
                externalId = "tt0936501",
                matchedProviderIds = setOf("tt0936501", "tmdb_movie_8681"),
                driveMediaItem = DesktopMediaItem(
                    id = "drive_file_taken_2008",
                    title = "Taken (2008).mkv",
                    releaseYear = "2008",
                    isSeries = false
                )
            )
            val cloudTaken1999 = GlobalSearchResult(
                id = "tt0164192",
                title = "Taken",
                mediaType = SearchMediaType.MOVIE,
                isInDrive = false,
                year = "1999",
                imdbId = "tt0164192",
                externalSource = "IMDB",
                externalId = "tt0164192",
                matchedProviderIds = setOf("tt0164192")
            )
            val cloudTaken2005 = GlobalSearchResult(
                id = "tmdb_movie_999005",
                title = "Taken",
                mediaType = SearchMediaType.MOVIE,
                isInDrive = false,
                year = "2005",
                externalSource = "TMDB",
                externalId = "tmdb_movie_999005",
                matchedProviderIds = setOf("tmdb_movie_999005")
            )
            val cloudTakenSeries2002 = GlobalSearchResult(
                id = "tt0289830",
                title = "Taken",
                mediaType = SearchMediaType.TV_SERIES,
                isInDrive = false,
                year = "2002",
                imdbId = "tt0289830",
                externalSource = "IMDB",
                externalId = "tt0289830"
            )

            // 1. Mark Taken (2008) Watched -> 1999, 2005, and 2002 series must stay null
            assertTrue(
                DesktopWatchlistManager.setSearchResultWatchlistStatus(
                    email = testEmail,
                    result = driveTaken2008,
                    newStatus = WatchlistStatus.WATCHED
                )
            )
            assertEquals(WatchlistStatus.WATCHED, DesktopWatchlistManager.getStatusForSearchResult(testEmail, driveTaken2008))
            assertNull(DesktopWatchlistManager.getStatusForSearchResult(testEmail, cloudTaken1999))
            assertNull(DesktopWatchlistManager.getStatusForSearchResult(testEmail, cloudTaken2005))
            assertNull(DesktopWatchlistManager.getStatusForSearchResult(testEmail, cloudTakenSeries2002))

            // 2. Mark Taken (1999) Watch Later -> both entries coexist independently
            assertTrue(
                DesktopWatchlistManager.setSearchResultWatchlistStatus(
                    email = testEmail,
                    result = cloudTaken1999,
                    newStatus = WatchlistStatus.WATCH_LATER
                )
            )
            assertEquals(WatchlistStatus.WATCHED, DesktopWatchlistManager.getStatusForSearchResult(testEmail, driveTaken2008))
            assertEquals(WatchlistStatus.WATCH_LATER, DesktopWatchlistManager.getStatusForSearchResult(testEmail, cloudTaken1999))
            assertNull(DesktopWatchlistManager.getStatusForSearchResult(testEmail, cloudTaken2005))

            // 3. Remove Taken (1999) -> Taken (2008) must NOT be deleted and tombstone stays scoped to 1999
            assertTrue(DesktopWatchlistManager.removeSearchResultFromWatchlist(testEmail, cloudTaken1999))
            assertNull(DesktopWatchlistManager.getStatusForSearchResult(testEmail, cloudTaken1999))
            assertEquals(WatchlistStatus.WATCHED, DesktopWatchlistManager.getStatusForSearchResult(testEmail, driveTaken2008))
            assertTrue(
                DesktopWatchlistManager.isExplicitlyRemovedFromWatchlist(
                    email = testEmail,
                    title = "Taken",
                    driveId = null,
                    year = "1999",
                    externalId = "tt0164192"
                )
            )
            assertFalse(
                DesktopWatchlistManager.isExplicitlyRemovedFromWatchlist(
                    email = testEmail,
                    title = "Taken",
                    driveId = "drive_file_taken_2008",
                    year = "2008",
                    externalId = "tt0936501"
                )
            )

            // 4. Drive-bound entry without externalId yet must still NOT leak onto Not-in-Drive external results
            val driveOnlyNoExt = GlobalSearchResult(
                id = "drive_file_taken_unmatched",
                title = "Taken",
                mediaType = SearchMediaType.MOVIE,
                isInDrive = true,
                year = "",
                externalSource = "DRIVE",
                externalId = "drive_file_taken_unmatched",
                driveMediaItem = DesktopMediaItem(
                    id = "drive_file_taken_unmatched",
                    title = "Taken",
                    isSeries = false
                )
            )
            DesktopWatchlistManager.upsertEntry(
                email = testEmail,
                title = "Taken",
                mediaType = WatchlistMediaType.MOVIE,
                status = WatchlistStatus.WATCHED,
                driveId = "drive_file_taken_unmatched"
            )
            assertEquals(WatchlistStatus.WATCHED, DesktopWatchlistManager.getStatusForSearchResult(testEmail, driveOnlyNoExt))
            assertNull(DesktopWatchlistManager.getStatusForSearchResult(testEmail, cloudTaken2005))
        } finally {
            DesktopProfileManager.getProfileDir(testEmail).deleteRecursively()
        }
    }

    @Test
    fun autoMarkWatchedBackfillsYearAndExternalIdWithoutTouchingRemake() = runBlocking {
        val testEmail = "test_automark_${System.nanoTime()}@clotube.test"
        try {
            DesktopWatchlistManager.upsertEntry(
                email = testEmail,
                title = "Taken",
                mediaType = WatchlistMediaType.MOVIE,
                status = WatchlistStatus.WATCH_LATER,
                driveId = "tt0164192",
                year = "1999",
                externalId = "tt0164192"
            )

            // Finish Drive file for Taken (2008) -> creates/updates 2008 entry, leaves 1999 WATCH_LATER untouched
            val mutated = DesktopWatchlistManager.autoMarkWatchedIfEligible(
                email = testEmail,
                title = "Taken (2008).mkv",
                mediaType = WatchlistMediaType.MOVIE,
                driveId = "drive_2008_file",
                year = "2008",
                externalId = "tt0936501"
            )
            assertTrue(mutated)
            assertEquals(
                WatchlistStatus.WATCH_LATER,
                DesktopWatchlistManager.getStatusForMedia(testEmail, "Taken", year = "1999", externalId = "tt0164192")
            )
            assertEquals(
                WatchlistStatus.WATCHED,
                DesktopWatchlistManager.getStatusForMedia(testEmail, "Taken", driveId = "drive_2008_file", year = "2008", externalId = "tt0936501")
            )
        } finally {
            DesktopProfileManager.getProfileDir(testEmail).deleteRecursively()
        }
    }
}
