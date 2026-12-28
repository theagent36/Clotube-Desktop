package com.clotube.desktop.lifecycle

import com.clotube.desktop.data.DesktopProfileManager
import com.clotube.desktop.image.ArtworkProvenance
import com.clotube.desktop.image.DesktopCanonicalImageCache
import com.clotube.desktop.media.VideoPlayerFactory
import com.clotube.desktop.ui.components.ThumbnailSize
import com.clotube.desktop.ui.components.clearThumbnailMemoryCache
import com.clotube.desktop.ui.components.trimThumbnailMemoryCacheToBytes
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MemoryOptimizationTest {

    @AfterTest
    fun tearDown() {
        DesktopCanonicalImageCache.clearMemory()
        clearThumbnailMemoryCache()
    }

    @Test
    fun testCanonicalCacheTrimPreservesProvenanceAndEvictsBitmaps() {
        val officialUrl = "https://image.tmdb.org/t/p/w780/test_mem_opt.jpg"
        val key = DesktopCanonicalImageCache.heroKey("mem_opt_hero_1")

        // Write a tiny valid PNG inside the isolated test APPDATA canonical_art cache
        val artDir = File(File(DesktopProfileManager.appDataRoot, "cache"), "canonical_art").apply { mkdirs() }
        val binFile = File(artDir, "$key.bin")
        val provFile = File(artDir, "$key.prov")
        val pngBytes = Surface.makeRasterN32Premul(64, 36).use { surface ->
            surface.makeImageSnapshot().use { img ->
                img.encodeToData(EncodedImageFormat.PNG)!!.bytes
            }
        }
        try {
            binFile.writeBytes(pngBytes)
            provFile.writeText(ArtworkProvenance.OFFICIAL_CATALOG.name, Charsets.UTF_8)

            DesktopCanonicalImageCache.registerOfficialArtworkUrl(key, officialUrl)
            val loaded = DesktopCanonicalImageCache.getCachedOrDiskBitmapSync(key, officialUrl)
            assertNotNull(loaded)
            assertNotNull(DesktopCanonicalImageCache.getCachedBitmap(key))

            // Trimming to 0 bytes must evict the decoded bitmap while keeping provenance & URL intact
            DesktopCanonicalImageCache.trimMemoryToBytes(0L)
            assertNull(DesktopCanonicalImageCache.getCachedBitmap(key))
            assertEquals(officialUrl, DesktopCanonicalImageCache.getCanonicalUrl(key))

            // Drive frame URL must still be rejected by the provenance lock after bitmap eviction
            DesktopCanonicalImageCache.registerOfficialArtworkUrl(key, "https://lh3.googleusercontent.com/drive/x")
            assertEquals(officialUrl, DesktopCanonicalImageCache.getCanonicalUrl(key))

            // Bitmap reloads cleanly from disk cache afterwards
            assertNotNull(DesktopCanonicalImageCache.getCachedOrDiskBitmapSync(key, officialUrl))
        } finally {
            binFile.delete()
            provFile.delete()
        }
    }

    @Test
    fun testCanonicalCacheDownsamplesOversizedDiskArtwork() {
        val key = DesktopCanonicalImageCache.moviePosterKey("mem_opt_big_poster")
        val artDir = File(File(DesktopProfileManager.appDataRoot, "cache"), "canonical_art").apply { mkdirs() }
        val binFile = File(artDir, "$key.bin")
        val provFile = File(artDir, "$key.prov")
        val pngBytes = Surface.makeRasterN32Premul(900, 1200).use { surface ->
            surface.makeImageSnapshot().use { img ->
                img.encodeToData(EncodedImageFormat.PNG)!!.bytes
            }
        }
        try {
            binFile.writeBytes(pngBytes)
            provFile.writeText(ArtworkProvenance.OFFICIAL_CATALOG.name, Charsets.UTF_8)

            val decoded = DesktopCanonicalImageCache.getCachedOrDiskBitmapSync(key)
            assertNotNull(decoded)
            assertTrue(decoded.width <= 560 && decoded.height <= 560, "Expected <=560px poster, got ${decoded.width}x${decoded.height}")
        } finally {
            binFile.delete()
            provFile.delete()
        }
    }

    @Test
    fun testThumbnailSizeBoundsAndSafeTrim() {
        assertEquals(560, ThumbnailSize.CARD.maxDimension)
        assertEquals(1280, ThumbnailSize.HERO.maxDimension)
        trimThumbnailMemoryCacheToBytes(0L)
    }

    @Test
    fun testBackBufferBoundsAndMemoryTrimManagerLifecycle() {
        val backBufferMb = VideoPlayerFactory.computeSafeBackBufferMb()
        assertTrue(backBufferMb in listOf(48, 64, 96, 128), "Unexpected back-buffer size: $backBufferMb MiB")

        val fakePlayer = Any()
        MemoryTrimManager.onPlayerCreated(fakePlayer)
        MemoryTrimManager.onPlayerReleased(fakePlayer)
        MemoryTrimManager.onPlayerReleased(fakePlayer) // Idempotent
    }
}
