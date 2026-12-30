package com.clotube.desktop.chat

import com.google.gson.Gson
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchPartyStickerStoreTest {
    private lateinit var tempDir: File
    private lateinit var store: LocalStickerStore

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("clotube_sticker_test_").toFile()
        store = LocalStickerStore(tempDir)
    }

    @AfterTest
    fun tearDown() {
        try { tempDir.deleteRecursively() } catch (_: Exception) {}
    }

    @Test
    fun staticPngWithAlphaDownscalesAndPreservesTransparencyAndManifest() {
        val src = BufferedImage(1024, 512, BufferedImage.TYPE_INT_ARGB)
        try {
            val g = src.createGraphics()
            try {
                // Leave background fully transparent (alpha 0); paint opaque cyan rectangle in center.
                g.color = Color(0x38, 0xBD, 0xF8, 0xFF)
                g.fillRect(256, 128, 512, 256)
            } finally {
                g.dispose()
            }
            val baos = ByteArrayOutputStream()
            assertTrue(ImageIO.write(src, "png", baos))
            val result = store.saveStickerFromBytes(baos.toByteArray(), "Cool Wave")
            val saved = assertIs<SaveStickerResult.Saved>(result).sticker

            assertEquals(512, saved.width)
            assertEquals(256, saved.height)
            assertEquals("image/png", saved.mime)
            assertEquals("Cool Wave", saved.name)
            assertTrue(saved.fileName.endsWith(".png"))

            val manifestFile = File(tempDir, LocalStickerStore.MANIFEST_FILE_NAME)
            val diskFile = File(tempDir, saved.fileName)
            assertTrue(manifestFile.isFile)
            assertTrue(diskFile.isFile)

            // Reload fresh store instance to prove manifest persistence.
            val reloaded = LocalStickerStore(tempDir)
            reloaded.ensureLoaded()
            assertEquals(1, reloaded.stickers.value.size)
            val reloadedBytes = reloaded.loadStickerBytes(saved.id)
            assertNotNull(reloadedBytes)

            val decoded = ImageIO.read(ByteArrayInputStream(reloadedBytes))
            try {
                assertEquals(512, decoded.width)
                assertEquals(256, decoded.height)
                val cornerAlpha = (decoded.getRGB(0, 0) ushr 24) and 0xFF
                val centerAlpha = (decoded.getRGB(256, 128) ushr 24) and 0xFF
                assertEquals(0, cornerAlpha, "Transparent corner alpha must be preserved")
                assertEquals(255, centerAlpha, "Opaque center alpha must be preserved")
            } finally {
                decoded.flush()
            }
        } finally {
            src.flush()
        }
    }

    @Test
    fun rejectsSpoofedExtensionsWithSvgOrPlainTextOrExe() {
        val svgFile = File(tempDir, "spoof.png").apply {
            writeText("<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"10\" height=\"10\"/></svg>", StandardCharsets.UTF_8)
        }
        val textFile = File(tempDir, "fake.gif").apply {
            writeText("not really a gif image", StandardCharsets.UTF_8)
        }
        val exeBytes = byteArrayOf('M'.code.toByte(), 'Z'.code.toByte(), 0x90.toByte(), 0x00, 0x03, 0x00, 0x00, 0x00)

        assertIs<SaveStickerResult.Error>(store.saveStickerFromFile(svgFile))
        assertIs<SaveStickerResult.Error>(store.saveStickerFromFile(textFile))
        assertIs<SaveStickerResult.Error>(store.saveStickerFromBytes(exeBytes, "program.png"))
        assertIs<SaveStickerResult.Error>(store.saveStickerFromBytes("<html><body>hi</body></html>".toByteArray(), "page.jpg"))

        assertTrue(store.stickers.value.isEmpty())
        assertFalse(File(tempDir, LocalStickerStore.MANIFEST_FILE_NAME).exists())
    }

    @Test
    fun deduplicatesBySha256WithoutWritingDuplicateFile() {
        val pngBytes = makeSolidPng(64, 64, Color(255, 80, 120))
        val first = assertIs<SaveStickerResult.Saved>(store.saveStickerFromBytes(pngBytes, "First")).sticker
        val duplicate = assertIs<SaveStickerResult.AlreadyExists>(store.saveStickerFromBytes(pngBytes, "Second Name"))

        assertEquals(first.id, duplicate.existing.id)
        assertEquals(1, store.stickers.value.size)
        val pngFiles = tempDir.listFiles { f -> f.isFile && f.extension == "png" }.orEmpty()
        assertEquals(1, pngFiles.size)
    }

    @Test
    fun renameSanitizesAndClampsSearchIsCaseInsensitiveAndDeleteRemovesFileAndManifest() {
        val first = assertIs<SaveStickerResult.Saved>(
            store.saveStickerFromBytes(makeSolidPng(32, 32, Color(10, 200, 100)), "Alpha")
        ).sticker
        val second = assertIs<SaveStickerResult.Saved>(
            store.saveStickerFromBytes(makeSolidPng(32, 32, Color(20, 100, 240)), "BetaCat")
        ).sticker

        val nasty = "a/b\\c:d*e?f\"g<h>i|j\u0007_123456789012345678901234567890"
        val renamed = store.renameSticker(first.id, nasty)
        assertNotNull(renamed)
        assertTrue(renamed.name.length <= LocalStickerStore.MAX_NAME_LENGTH)
        assertFalse(renamed.name.any { it in "\\/:*?\"<>|\u0007" })
        assertTrue(renamed.name.startsWith("a b c d"))

        // Case-insensitive search (prefix + substring)
        assertEquals(listOf(first.id), store.search("A B C").map { it.id })
        assertEquals(listOf(second.id), store.search("cat").map { it.id })

        // Delete removes disk file and manifest record
        val diskFile = File(tempDir, first.fileName)
        assertTrue(diskFile.isFile)
        assertTrue(store.deleteSticker(first.id))
        assertFalse(diskFile.exists())
        assertEquals(listOf(second.id), store.stickers.value.map { it.id })

        val reloaded = LocalStickerStore(tempDir)
        reloaded.ensureLoaded()
        assertEquals(listOf(second.id), reloaded.stickers.value.map { it.id })
        assertNull(reloaded.loadStickerBytes(first.id))
    }

    @Test
    fun rejectsOversizedGifOver2Mb() {
        val oversized = ByteArray(LocalStickerStore.MAX_STICKER_GIF_BYTES + 128)
        // Valid GIF89a 10x10 little-endian header
        oversized[0] = 'G'.code.toByte()
        oversized[1] = 'I'.code.toByte()
        oversized[2] = 'F'.code.toByte()
        oversized[3] = '8'.code.toByte()
        oversized[4] = '9'.code.toByte()
        oversized[5] = 'a'.code.toByte()
        oversized[6] = 10
        oversized[7] = 0
        oversized[8] = 10
        oversized[9] = 0

        val err = assertIs<SaveStickerResult.Error>(store.saveStickerFromBytes(oversized, "huge.gif"))
        assertEquals("Sticker GIFs must be 2 MB or smaller.", err.message)
        assertTrue(store.stickers.value.isEmpty())
    }

    @Test
    fun enforcesMaxCustomStickersCap() {
        for (i in 0 until LocalStickerStore.MAX_CUSTOM_STICKERS) {
            val r = (i * 2) and 0xFF
            val g = (i * 5) and 0xFF
            val b = (i * 11) and 0xFF
            val bytes = makeSolidPng(16, 16, Color(r, g, b))
            val res = store.saveStickerFromBytes(bytes, "s$i")
            assertIs<SaveStickerResult.Saved>(res, "Sticker #$i should save cleanly")
        }
        assertEquals(LocalStickerStore.MAX_CUSTOM_STICKERS, store.stickers.value.size)

        val extra = makeSolidPng(16, 16, Color(255, 255, 254))
        val overflow = assertIs<SaveStickerResult.Error>(store.saveStickerFromBytes(extra, "overflow"))
        assertTrue(overflow.message.contains(LocalStickerStore.MAX_CUSTOM_STICKERS.toString()))
        assertEquals(LocalStickerStore.MAX_CUSTOM_STICKERS, store.stickers.value.size)
    }

    @Test
    fun legacyChatMessageJsonWithoutIsStickerDeserializesSafely() {
        val gson = Gson()
        val legacyMsgJson = """{"msgId":"m1","msgSeq":5,"senderPeerId":"p1","text":"old message"}"""
        val msg = gson.fromJson(legacyMsgJson, ChatMessageRecord::class.java)
        assertFalse(msg.isSticker)
        assertNull(msg.stickerName)

        val legacyPayloadJson = """{"displayName":"Alex","text":"hi"}"""
        val payload = gson.fromJson(legacyPayloadJson, ChatE2eeContentPayload::class.java)
        assertFalse(payload.isSticker)
        assertNull(payload.stickerName)
    }

    private fun makeSolidPng(width: Int, height: Int, color: Color): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        try {
            val g = img.createGraphics()
            try {
                g.color = color
                g.fillRect(0, 0, width, height)
            } finally {
                g.dispose()
            }
            val baos = ByteArrayOutputStream()
            assertTrue(ImageIO.write(img, "png", baos))
            return baos.toByteArray()
        } finally {
            img.flush()
        }
    }
}
