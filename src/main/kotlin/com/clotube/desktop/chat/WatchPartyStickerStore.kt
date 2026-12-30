package com.clotube.desktop.chat

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.clotube.desktop.data.DesktopProfileManager
import com.google.gson.Gson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jetbrains.skia.Image as SkiaImage
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import javax.imageio.ImageIO

/**
 * Pure local metadata record for a user-saved custom sticker on this computer.
 * Stored exclusively in `%APPDATA%\Clotube\stickers\manifest.json`.
 */
data class LocalCustomSticker(
    val id: String = "",
    val name: String = "",
    val mime: String = "",
    val fileName: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val byteSize: Long = 0L,
    val sha256: String = "",
    val addedAt: Long = 0L
)

private data class StickerManifestFile(
    val version: Int = 1,
    val stickers: List<LocalCustomSticker> = emptyList()
)

sealed class SaveStickerResult {
    data class Saved(val sticker: LocalCustomSticker) : SaveStickerResult()
    data class AlreadyExists(val existing: LocalCustomSticker) : SaveStickerResult()
    data class Error(val message: String) : SaveStickerResult()
}

/**
 * Injectable local custom sticker storage engine.
 * - Strictly isolated from temp chat cleanup (`temp/watchparty-chat/`), saved room archives
 *   (`chat-history/`), and cloud sync.
 * - Validates real magic bytes (`PNG`, `JPEG`, `WebP`, `GIF`), checks header dimensions prior
 *   to decoding, strips metadata by re-encoding static images to clean ARGB PNG, preserves raw
 *   validated GIF bytes (`<= 2 MB`), deduplicates via SHA-256, and enforces canonical path bounds.
 * - Bounds preview RAM cache to at most 48 decoded `128 px` max-side `ImageBitmap` entries.
 */
open class LocalStickerStore(val stickersDir: File) {
    private val gson = Gson()
    private val ioLock = Any()
    private val previewLock = Any()

    @Volatile
    private var loaded: Boolean = false
    private val entries = ArrayList<LocalCustomSticker>()

    private val _stickers = MutableStateFlow<List<LocalCustomSticker>>(emptyList())
    val stickers: StateFlow<List<LocalCustomSticker>> = _stickers.asStateFlow()

    private val previewLru = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean {
            return size > PREVIEW_LRU_MAX_ENTRIES
        }
    }

    private val manifestFile: File
        get() = File(stickersDir, MANIFEST_FILE_NAME)

    /**
     * Lazy manifest hydration — safe to invoke off-EDT without incurring boot-time I/O.
     */
    fun ensureLoaded() {
        if (loaded) return
        synchronized(ioLock) {
            ensureLoadedLocked()
        }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        entries.clear()
        val mf = manifestFile
        if (mf.exists() && mf.isFile) {
            try {
                val raw = mf.readText(StandardCharsets.UTF_8)
                val parsed = gson.fromJson(raw, StickerManifestFile::class.java)
                val valid = parsed?.stickers.orEmpty().filter { item ->
                    item.id.isNotBlank() &&
                        item.fileName.isNotBlank() &&
                        resolveSafeStickerFile(item.fileName)?.isFile == true
                }.sortedByDescending { it.addedAt }
                entries.addAll(valid)
            } catch (_: Exception) {
                // Corrupt manifest degrades safely to an empty list rather than crashing startup.
                entries.clear()
            }
        }
        loaded = true
        _stickers.value = entries.toList()
    }

    fun saveStickerFromFile(file: File, suggestedName: String? = null): SaveStickerResult {
        if (!file.exists() || !file.isFile) {
            return SaveStickerResult.Error("Sticker file not found.")
        }
        val fileLen = file.length()
        if (fileLen <= 0L) {
            return SaveStickerResult.Error("Sticker file is empty.")
        }
        if (fileLen > MAX_PRE_DECODE_BYTES) {
            return SaveStickerResult.Error("Image is too large (max 25 MB).")
        }
        val bytes = try {
            file.readBytes()
        } catch (_: Exception) {
            return SaveStickerResult.Error("Unable to read sticker file.")
        }
        val fallbackName = suggestedName?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
        return saveStickerFromBytes(bytes, fallbackName)
    }

    fun saveStickerFromBytes(bytes: ByteArray, suggestedName: String? = null): SaveStickerResult {
        if (bytes.isEmpty()) {
            return SaveStickerResult.Error("Sticker data is empty.")
        }
        if (bytes.size > MAX_PRE_DECODE_BYTES) {
            return SaveStickerResult.Error("Image is too large (max 25 MB).")
        }
        val headerLen = minOf(bytes.size, 32)
        val header = bytes.copyOf(headerLen)
        val format = ChatMediaStore.detectMagicFormat(header)
        if (format == null || format.kind != "image" || format.mimeType !in ALLOWED_STICKER_MIMES) {
            return SaveStickerResult.Error("Unsupported sticker format (allowed: PNG, JPEG, WebP, GIF).")
        }

        val normalized = when (format.mimeType) {
            "image/gif" -> normalizeGif(bytes)
            else -> normalizeStaticToPng(bytes, format.mimeType)
        }
        val payload = when (normalized) {
            is NormalizedSticker.Failure -> return SaveStickerResult.Error(normalized.message)
            is NormalizedSticker.Success -> normalized
        }

        val digestHex = computeSha256Hex(payload.bytes)
        val cleanName = sanitizeStickerName(suggestedName)

        synchronized(ioLock) {
            ensureLoadedLocked()

            entries.firstOrNull { it.sha256 == digestHex }?.let { existing ->
                return SaveStickerResult.AlreadyExists(existing)
            }

            if (entries.size >= MAX_CUSTOM_STICKERS) {
                return SaveStickerResult.Error("Maximum $MAX_CUSTOM_STICKERS custom stickers reached. Delete one to add more.")
            }

            val currentTotalBytes = entries.sumOf { it.byteSize }
            if (currentTotalBytes + payload.bytes.size.toLong() > MAX_STICKER_DIR_BYTES) {
                return SaveStickerResult.Error("Custom sticker storage is full (100 MB limit). Delete one to add more.")
            }

            if (!stickersDir.exists()) {
                stickersDir.mkdirs()
            }

            val id = UUID.randomUUID().toString()
            val fileName = "$id.${payload.extension}"
            val targetFile = resolveSafeStickerFile(fileName)
                ?: return SaveStickerResult.Error("Invalid sticker destination path.")

            try {
                writeBytesAtomically(targetFile, payload.bytes)
            } catch (_: Exception) {
                return SaveStickerResult.Error("Failed to save sticker file to disk.")
            }

            val sticker = LocalCustomSticker(
                id = id,
                name = cleanName,
                mime = payload.mime,
                fileName = fileName,
                width = payload.width,
                height = payload.height,
                byteSize = payload.bytes.size.toLong(),
                sha256 = digestHex,
                addedAt = System.currentTimeMillis()
            )
            entries.add(0, sticker)
            entries.sortByDescending { it.addedAt }
            return try {
                persistManifestLocked()
                _stickers.value = entries.toList()
                SaveStickerResult.Saved(sticker)
            } catch (_: Exception) {
                entries.removeAll { it.id == id }
                try { targetFile.delete() } catch (_: Exception) {}
                SaveStickerResult.Error("Failed to update sticker manifest.")
            }
        }
    }

    fun renameSticker(id: String, newName: String): LocalCustomSticker? {
        val cleanName = sanitizeStickerName(newName)
        synchronized(ioLock) {
            ensureLoadedLocked()
            val idx = entries.indexOfFirst { it.id == id }
            if (idx < 0) return null
            val updated = entries[idx].copy(name = cleanName)
            val previous = entries[idx]
            entries[idx] = updated
            return try {
                persistManifestLocked()
                _stickers.value = entries.toList()
                updated
            } catch (_: Exception) {
                entries[idx] = previous
                null
            }
        }
    }

    fun deleteSticker(id: String): Boolean {
        synchronized(ioLock) {
            ensureLoadedLocked()
            val idx = entries.indexOfFirst { it.id == id }
            if (idx < 0) return false
            val target = entries[idx]
            val diskFile = resolveSafeStickerFile(target.fileName)
            if (diskFile != null && diskFile.exists()) {
                try { diskFile.delete() } catch (_: Exception) {}
            }
            entries.removeAt(idx)
            synchronized(previewLock) {
                previewLru.remove(id)
            }
            try {
                persistManifestLocked()
            } catch (_: Exception) {
                // Keep in-memory state consistent with the deleted file.
            }
            _stickers.value = entries.toList()
            return true
        }
    }

    fun loadStickerBytes(id: String): ByteArray? {
        val target = synchronized(ioLock) {
            ensureLoadedLocked()
            entries.firstOrNull { it.id == id }
        } ?: return null
        val file = resolveSafeStickerFile(target.fileName) ?: return null
        if (!file.exists() || !file.isFile) return null
        return try {
            val len = file.length()
            if (len <= 0L || len > MAX_STICKER_GIF_BYTES.toLong()) null
            else file.readBytes()
        } catch (_: Exception) {
            null
        }
    }

    fun search(query: String): List<LocalCustomSticker> {
        ensureLoaded()
        val trimmed = query.trim().lowercase()
        val snapshot = _stickers.value
        if (trimmed.isEmpty()) return snapshot
        val prefix = ArrayList<LocalCustomSticker>()
        val substring = ArrayList<LocalCustomSticker>()
        for (item in snapshot) {
            val lower = item.name.lowercase()
            when {
                lower.startsWith(trimmed) -> prefix.add(item)
                lower.contains(trimmed) -> substring.add(item)
            }
        }
        return prefix + substring
    }

    /**
     * Returns a bounded `128 px` max-side preview `ImageBitmap` from the 48-entry LRU cache.
     * Safe to call off-EDT when prewarming thumbnails; never retains full `512 px` bitmaps in RAM.
     */
    fun getPreviewBitmap(id: String): ImageBitmap? {
        synchronized(previewLock) {
            previewLru[id]?.let { return it }
        }
        val raw = loadStickerBytes(id) ?: return null
        var src: BufferedImage? = null
        var scaled: BufferedImage? = null
        return try {
            src = ImageIO.read(ByteArrayInputStream(raw)) ?: return null
            val maxSide = maxOf(src.width, src.height)
            val scale = minOf(1.0, PREVIEW_MAX_SIDE.toDouble() / maxOf(1, maxSide).toDouble())
            val tw = maxOf(1, (src.width * scale).toInt())
            val th = maxOf(1, (src.height * scale).toInt())
            scaled = BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB)
            val g = scaled.createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                g.drawImage(src, 0, 0, tw, th, null)
            } finally {
                g.dispose()
            }
            val baos = ByteArrayOutputStream()
            ImageIO.write(scaled, "png", baos)
            val pngBytes = baos.toByteArray()
            val bmp = SkiaImage.makeFromEncoded(pngBytes).toComposeImageBitmap()
            synchronized(previewLock) {
                previewLru[id] = bmp
            }
            bmp
        } catch (_: Throwable) {
            null
        } finally {
            src?.flush()
            scaled?.flush()
        }
    }

    /**
     * Clears the bounded preview bitmap LRU cache to minimize idle heap footprint.
     */
    fun trimForIdle() {
        synchronized(previewLock) {
            previewLru.clear()
        }
    }

    private sealed class NormalizedSticker {
        data class Success(
            val bytes: ByteArray,
            val mime: String,
            val extension: String,
            val width: Int,
            val height: Int
        ) : NormalizedSticker()

        data class Failure(val message: String) : NormalizedSticker()
    }

    private fun normalizeGif(bytes: ByteArray): NormalizedSticker {
        if (bytes.size > MAX_STICKER_GIF_BYTES) {
            return NormalizedSticker.Failure("Sticker GIFs must be 2 MB or smaller.")
        }
        val dims = readHeaderDimensions(bytes) ?: readGifHeaderDimensionsFallback(bytes)
            ?: return NormalizedSticker.Failure("Malformed or unreadable GIF header.")
        val (w, h) = dims
        if (w <= 0 || h <= 0) {
            return NormalizedSticker.Failure("Malformed GIF dimensions.")
        }
        if (w > MAX_GIF_DIM || h > MAX_GIF_DIM) {
            return NormalizedSticker.Failure("Sticker GIF dimensions must be ${MAX_GIF_DIM}×${MAX_GIF_DIM} or smaller.")
        }
        return NormalizedSticker.Success(
            bytes = bytes,
            mime = "image/gif",
            extension = "gif",
            width = w,
            height = h
        )
    }

    private fun normalizeStaticToPng(bytes: ByteArray, mimeType: String): NormalizedSticker {
        val dims = readHeaderDimensions(bytes)
        if (dims == null) {
            return if (mimeType == "image/webp") {
                NormalizedSticker.Failure("WebP decoding is unavailable on this system. Please use PNG, JPEG, or GIF.")
            } else {
                NormalizedSticker.Failure("Malformed or unreadable image header.")
            }
        }
        val (headerW, headerH) = dims
        if (headerW <= 0 || headerH <= 0) {
            return NormalizedSticker.Failure("Malformed image dimensions.")
        }
        if (headerW > MAX_PRE_DECODE_DIM || headerH > MAX_PRE_DECODE_DIM) {
            return NormalizedSticker.Failure("Image dimensions exceed ${MAX_PRE_DECODE_DIM}×${MAX_PRE_DECODE_DIM} limit.")
        }

        val src = try {
            ImageIO.read(ByteArrayInputStream(bytes))
        } catch (_: Throwable) {
            null
        } ?: return if (mimeType == "image/webp") {
            NormalizedSticker.Failure("WebP decoding is unavailable on this system. Please use PNG, JPEG, or GIF.")
        } else {
            NormalizedSticker.Failure("Unable to decode image data.")
        }

        try {
            val srcMax = maxOf(src.width, src.height)
            val initialDim = minOf(srcMax, MAX_STICKER_STATIC_DIM)
            val dimSteps = buildList {
                add(initialDim)
                for (step in STATIC_DOWNSCALE_STEPS) {
                    if (step < initialDim) add(step)
                }
            }

            for (maxDim in dimSteps) {
                val scale = minOf(1.0, maxDim.toDouble() / maxOf(1, srcMax).toDouble())
                val tw = maxOf(1, Math.round(src.width * scale).toInt())
                val th = maxOf(1, Math.round(src.height * scale).toInt())
                val argb = BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB)
                try {
                    val g = argb.createGraphics()
                    try {
                        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                        g.drawImage(src, 0, 0, tw, th, null)
                    } finally {
                        g.dispose()
                    }
                    val baos = ByteArrayOutputStream()
                    if (ImageIO.write(argb, "png", baos)) {
                        val pngBytes = baos.toByteArray()
                        if (pngBytes.isNotEmpty() && pngBytes.size <= MAX_STICKER_STATIC_BYTES) {
                            return NormalizedSticker.Success(
                                bytes = pngBytes,
                                mime = "image/png",
                                extension = "png",
                                width = tw,
                                height = th
                            )
                        }
                    }
                } finally {
                    argb.flush()
                }
            }
            return NormalizedSticker.Failure("Sticker PNG could not be compressed under 1 MB.")
        } catch (_: Throwable) {
            return NormalizedSticker.Failure("Failed to normalize sticker image.")
        } finally {
            src.flush()
        }
    }

    private fun readHeaderDimensions(bytes: ByteArray): Pair<Int, Int>? {
        return try {
            ImageIO.createImageInputStream(ByteArrayInputStream(bytes))?.use { iis ->
                val readers = ImageIO.getImageReaders(iis)
                if (!readers.hasNext()) return null
                val reader = readers.next()
                try {
                    reader.setInput(iis, true, true)
                    val w = reader.getWidth(0)
                    val h = reader.getHeight(0)
                    if (w > 0 && h > 0) w to h else null
                } finally {
                    reader.dispose()
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readGifHeaderDimensionsFallback(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size < 10) return null
        val w = (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8)
        val h = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
        return if (w > 0 && h > 0) w to h else null
    }

    private fun persistManifestLocked() {
        if (!stickersDir.exists()) stickersDir.mkdirs()
        val json = gson.toJson(StickerManifestFile(version = 1, stickers = entries.toList()))
        writeBytesAtomically(manifestFile, json.toByteArray(StandardCharsets.UTF_8))
    }

    private fun writeBytesAtomically(target: File, data: ByteArray) {
        val parent = target.parentFile ?: stickersDir
        if (!parent.exists()) parent.mkdirs()
        val tmp = File(parent, "${target.name}.${UUID.randomUUID().toString().take(8)}.tmp")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(data)
                fos.flush()
                fos.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) {
                try { tmp.delete() } catch (_: Exception) {}
            }
        }
    }

    private fun resolveSafeStickerFile(fileName: String): File? {
        if (fileName.isBlank() ||
            fileName.contains('/') ||
            fileName.contains('\\') ||
            fileName.contains("..") ||
            fileName.contains('\u0000')
        ) {
            return null
        }
        return try {
            val baseCanonical = stickersDir.canonicalFile.toPath()
            val targetCanonical = File(stickersDir, fileName).canonicalFile.toPath()
            if (targetCanonical.startsWith(baseCanonical) && targetCanonical.parent == baseCanonical) {
                targetCanonical.toFile()
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun computeSha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(bytes)
        val hex = CharArray(digest.size * 2)
        val digits = "0123456789abcdef"
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hex)
    }

    companion object {
        const val MANIFEST_FILE_NAME = "manifest.json"
        const val MAX_CUSTOM_STICKERS = 120
        const val MAX_STICKER_DIR_BYTES = 100L * 1024L * 1024L
        const val MAX_STICKER_STATIC_DIM = 512
        const val MAX_STICKER_STATIC_BYTES = 1024 * 1024 // 1 MB
        const val MAX_STICKER_GIF_BYTES = 2 * 1024 * 1024 // 2 MB
        const val MAX_PRE_DECODE_BYTES = 25 * 1024 * 1024 // 25 MB
        const val MAX_PRE_DECODE_DIM = 4096
        const val MAX_GIF_DIM = 1024
        const val MAX_NAME_LENGTH = 32
        const val PREVIEW_MAX_SIDE = 128
        const val PREVIEW_LRU_MAX_ENTRIES = 48

        private val STATIC_DOWNSCALE_STEPS = intArrayOf(384, 288, 256)
        private val ALLOWED_STICKER_MIMES = setOf("image/png", "image/jpeg", "image/webp", "image/gif")
        private val FORBIDDEN_NAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")
        private val MULTI_SPACE_REGEX = Regex("\\s+")

        /**
         * Strips path separators, Windows-reserved characters, and control characters,
         * collapses whitespace, and clamps length to 32 characters.
         */
        fun sanitizeStickerName(raw: String?): String {
            val cleaned = raw.orEmpty()
                .replace(FORBIDDEN_NAME_CHARS, " ")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
                .take(MAX_NAME_LENGTH)
                .trim()
            return cleaned.ifEmpty { "sticker" }
        }
    }
}

/**
 * Default singleton store rooted at `%APPDATA%\Clotube\stickers\` (`~/.clotube/stickers/` fallback).
 */
object WatchPartyStickerStore : LocalStickerStore(File(DesktopProfileManager.appDataRoot, "stickers"))
