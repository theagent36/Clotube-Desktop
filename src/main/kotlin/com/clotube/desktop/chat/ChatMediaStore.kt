package com.clotube.desktop.chat

import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.FileImageOutputStream

/**
 * Disk-backed temporary media storage for Watch Party Chat:
 * - Magic-byte validation (`JPEG`, `PNG`, `WebP`, `GIF`, `MP4`, `WebM`, `MOV`) — never trusts extensions.
 * - Hard 10 MB streaming byte cap enforced on the actual byte stream (never trusts `Content-Length`).
 * - Random UUID filenames (zero path traversal).
 * - Rolling FIFO/LRU temp-disk quota (`50 / 100 / 250 / 500 MB`).
 * - Startup orphan sweep ONLY cleans `%APPDATA%\Clotube\temp\watchparty-chat\` — never touches
 *   `%APPDATA%\Clotube\chat-history\`.
 */
class ChatMediaStore(
    val mediaDir: File,
    @Volatile var quotaMb: Int = ChatProtocolConstants.DEFAULT_MEDIA_QUOTA_MB
) {
    private val lock = Any()
    private val entries = LinkedHashMap<String, StoredMediaEntry>(16, 0.75f, true) // access-order LRU
    private val lastAccessById = HashMap<String, Long>()
    val thumbsDir: File = File(mediaDir.parentFile ?: mediaDir, "thumbs").apply { mkdirs() }
    @Volatile var quotaBytesOverride: Long? = null

    init {
        mediaDir.mkdirs()
        thumbsDir.mkdirs()
        hydrateExistingFiles()
    }

    fun effectiveQuotaBytes(): Long = quotaBytesOverride ?: (quotaMb.coerceIn(50, 500) * 1024L * 1024L)

    data class StoredMediaEntry(
        val mediaId: String,
        val file: File,
        val thumbFile: File?,
        val fileName: String,
        val mimeType: String,
        val kind: String,
        val sizeBytes: Long,
        val width: Int,
        val height: Int,
        val createdAtMs: Long
    )

    data class MagicFormat(
        val mimeType: String,
        val extension: String,
        val kind: String // "image" | "video"
    )

    class UnsupportedMediaTypeException(message: String) : Exception(message)

    fun totalDiskBytes(): Long = synchronized(lock) {
        entries.values.sumOf { it.sizeBytes + (it.thumbFile?.takeIf { f -> f.exists() }?.length() ?: 0L) }
    }

    fun getEntry(mediaId: String): StoredMediaEntry? = synchronized(lock) {
        val safe = sanitizeMediaId(mediaId) ?: return null
        val entry = entries[safe] ?: return null
        if (!entry.file.exists()) {
            entries.remove(safe)
            lastAccessById.remove(safe)
            return null
        }
        lastAccessById[safe] = System.currentTimeMillis()
        entry
    }

    /**
     * Stores an already client-encrypted opaque media or thumbnail blob (`*.enc` / `*.thumb.enc`).
     * The server NEVER decrypts, sniffs magic bytes, parses dimensions, or decodes pixels for E2EE blobs.
     */
    fun storeEncryptedBlob(
        decryptedTransportSource: InputStream,
        decryptTransportStreamFn: ((InputStream, java.io.OutputStream, Long) -> Long)? = null,
        existingMediaId: String? = null,
        isThumbnail: Boolean = false
    ): ChatAttachment {
        val maxEncryptedBytes = ChatProtocolConstants.MAX_UPLOAD_BYTES + 256L * 1024L
        val mediaId = if (isThumbnail && !existingMediaId.isNullOrBlank()) {
            sanitizeMediaId(existingMediaId) ?: throw UnsupportedMediaTypeException("Invalid mediaId")
        } else {
            UUID.randomUUID().toString().replace("-", "")
        }
        val destDir = if (isThumbnail) thumbsDir else mediaDir
        val destFile = File(destDir, if (isThumbnail) "$mediaId.thumb.enc" else "$mediaId.enc")
        val tmpFile = File(destDir, "${destFile.name}.tmp")
        var totalBytes = 0L

        try {
            FileOutputStream(tmpFile).use { fos ->
                if (decryptTransportStreamFn != null) {
                    val boundedOut = object : java.io.OutputStream() {
                        override fun write(b: Int) {
                            totalBytes++
                            if (totalBytes > maxEncryptedBytes) {
                                throw WatchPartyChatCrypto.UploadTooLargeException("Encrypted blob exceeds max limit")
                            }
                            fos.write(b)
                        }

                        override fun write(b: ByteArray, off: Int, len: Int) {
                            totalBytes += len
                            if (totalBytes > maxEncryptedBytes) {
                                throw WatchPartyChatCrypto.UploadTooLargeException("Encrypted blob exceeds max limit")
                            }
                            fos.write(b, off, len)
                        }
                    }
                    decryptTransportStreamFn(decryptedTransportSource, boundedOut, maxEncryptedBytes)
                } else {
                    val buf = ByteArray(ChatProtocolConstants.STREAM_CHUNK_BYTES)
                    while (true) {
                        val read = decryptedTransportSource.read(buf)
                        if (read == -1) break
                        totalBytes += read
                        if (totalBytes > maxEncryptedBytes) {
                            throw WatchPartyChatCrypto.UploadTooLargeException("Encrypted blob exceeds max limit")
                        }
                        fos.write(buf, 0, read)
                    }
                    buf.fill(0)
                }
                fos.flush()
                fos.fd.sync()
            }
            if (totalBytes <= 0L) {
                throw UnsupportedMediaTypeException("Empty encrypted upload rejected")
            }
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }

            synchronized(lock) {
                if (isThumbnail) {
                    val prev = entries[mediaId]
                    if (prev != null) {
                        entries[mediaId] = prev.copy(thumbFile = destFile)
                    }
                } else {
                    entries[mediaId] = StoredMediaEntry(
                        mediaId = mediaId,
                        file = destFile,
                        thumbFile = File(thumbsDir, "$mediaId.thumb.enc").takeIf { it.exists() },
                        fileName = "$mediaId.enc",
                        mimeType = "application/octet-stream",
                        kind = "encrypted",
                        sizeBytes = destFile.length(),
                        width = 0,
                        height = 0,
                        createdAtMs = System.currentTimeMillis()
                    )
                    lastAccessById[mediaId] = System.currentTimeMillis()
                    evictOverQuotaLocked()
                }
            }

            return ChatAttachment(
                mediaId = mediaId,
                fileName = "",
                mimeType = "application/octet-stream",
                kind = "encrypted",
                sizeBytes = destFile.length(),
                hasThumb = isThumbnail || File(thumbsDir, "$mediaId.thumb.enc").exists(),
                expired = false
            )
        } catch (t: Throwable) {
            tmpFile.delete()
            destFile.delete()
            throw t
        }
    }

    /**
     * Legacy plaintext store used by unit tests; live E2EE uploads use [storeEncryptedBlob].
     */
    fun storeUpload(
        originalFileName: String,
        decryptedSource: InputStream,
        decryptStreamFn: ((InputStream, java.io.OutputStream, Long) -> Long)? = null
    ): ChatAttachment {
        val mediaId = UUID.randomUUID().toString().replace("-", "")
        val tmpFile = File(mediaDir, "$mediaId.upload.tmp")
        var finalFile: File? = null
        var thumbFile: File? = null
        var format: MagicFormat? = null

        try {
            val headerProbe = ByteArrayOutputStream(32)
            var totalBytes = 0L

            FileOutputStream(tmpFile).use { fos ->
                if (decryptStreamFn != null) {
                    val capturingOut = object : java.io.OutputStream() {
                        override fun write(b: Int) {
                            totalBytes++
                            if (totalBytes > ChatProtocolConstants.MAX_UPLOAD_BYTES) {
                                throw WatchPartyChatCrypto.UploadTooLargeException("File exceeds 10 MB limit")
                            }
                            if (headerProbe.size() < 32) {
                                headerProbe.write(b)
                            }
                            fos.write(b)
                        }

                        override fun write(b: ByteArray, off: Int, len: Int) {
                            totalBytes += len
                            if (totalBytes > ChatProtocolConstants.MAX_UPLOAD_BYTES) {
                                throw WatchPartyChatCrypto.UploadTooLargeException("File exceeds 10 MB limit")
                            }
                            val need = 32 - headerProbe.size()
                            if (need > 0 && len > 0) {
                                headerProbe.write(b, off, minOf(need, len))
                            }
                            fos.write(b, off, len)
                        }
                    }
                    decryptStreamFn(decryptedSource, capturingOut, ChatProtocolConstants.MAX_UPLOAD_BYTES)
                } else {
                    val buf = ByteArray(ChatProtocolConstants.STREAM_CHUNK_BYTES)
                    while (true) {
                        val read = decryptedSource.read(buf)
                        if (read == -1) break
                        totalBytes += read
                        if (totalBytes > ChatProtocolConstants.MAX_UPLOAD_BYTES) {
                            throw WatchPartyChatCrypto.UploadTooLargeException("File exceeds 10 MB limit")
                        }
                        val need = 32 - headerProbe.size()
                        if (need > 0 && read > 0) {
                            headerProbe.write(buf, 0, minOf(need, read))
                        }
                        fos.write(buf, 0, read)
                    }
                }
            }

            if (totalBytes <= 0L) {
                throw UnsupportedMediaTypeException("Empty upload rejected")
            }

            format = detectMagicFormat(headerProbe.toByteArray())
                ?: throw UnsupportedMediaTypeException("Unsupported file format (allowed: JPEG, PNG, WebP, GIF, MP4, WebM, MOV)")

            val dest = File(mediaDir, "$mediaId.${format.extension}")
            if (!tmpFile.renameTo(dest)) {
                tmpFile.copyTo(dest, overwrite = true)
                tmpFile.delete()
            }
            finalFile = dest

            var width = 0
            var height = 0
            if (format.kind == "image" && format.extension != "webp") {
                try {
                    val img = ImageIO.read(dest)
                    if (img != null) {
                        width = img.width
                        height = img.height
                        thumbFile = writeThumbnail(mediaId, img)
                    }
                } catch (_: Exception) {}
            }

            val cleanName = sanitizeDisplayFileName(originalFileName, fallback = "${format.kind}.${format.extension}")
            val entry = StoredMediaEntry(
                mediaId = mediaId,
                file = dest,
                thumbFile = thumbFile,
                fileName = cleanName,
                mimeType = format.mimeType,
                kind = format.kind,
                sizeBytes = dest.length(),
                width = width,
                height = height,
                createdAtMs = System.currentTimeMillis()
            )
            synchronized(lock) {
                entries[mediaId] = entry
                lastAccessById[mediaId] = entry.createdAtMs
                evictOverQuotaLocked()
            }

            return ChatAttachment(
                mediaId = mediaId,
                fileName = cleanName,
                mimeType = format.mimeType,
                kind = format.kind,
                sizeBytes = entry.sizeBytes,
                width = width,
                height = height,
                hasThumb = thumbFile?.exists() == true,
                expired = false
            )
        } catch (t: Throwable) {
            tmpFile.delete()
            finalFile?.delete()
            thumbFile?.delete()
            throw t
        }
    }

    /**
     * Permanently deletes a media asset and its 320px thumbnail from temp disk (and from any
     * saved archive `media/` directory), retrying briefly if a stream handle just closed.
     */
    fun deleteMedia(mediaId: String, archiveMediaDir: File? = null): Boolean {
        val safe = sanitizeMediaId(mediaId) ?: return false
        var deletedAny = false
        synchronized(lock) {
            lastAccessById.remove(safe)
            val entry = entries.remove(safe)
            if (entry != null) {
                deletedAny = deleteWithRetry(entry.file) || deletedAny
                entry.thumbFile?.let { deletedAny = deleteWithRetry(it) || deletedAny }
            }
            mediaDir.listFiles()?.forEach { f ->
                if (f.isFile && (f.nameWithoutExtension.equals(safe, ignoreCase = true) || f.name.startsWith("$safe.", ignoreCase = true))) {
                    deletedAny = deleteWithRetry(f) || deletedAny
                }
            }
            thumbsDir.listFiles()?.forEach { f ->
                if (f.isFile && (f.nameWithoutExtension.equals(safe, ignoreCase = true) || f.name.startsWith("$safe.", ignoreCase = true))) {
                    deletedAny = deleteWithRetry(f) || deletedAny
                }
            }
            archiveMediaDir?.takeIf { it.exists() && it.isDirectory }?.listFiles()?.forEach { f ->
                if (f.isFile && (f.nameWithoutExtension.equals(safe, ignoreCase = true) || f.name.startsWith("$safe.", ignoreCase = true))) {
                    deletedAny = deleteWithRetry(f) || deletedAny
                }
            }
            val archiveThumbsDir = archiveMediaDir?.parentFile?.let { File(it, "thumbs") }
            archiveThumbsDir?.takeIf { it.exists() && it.isDirectory }?.listFiles()?.forEach { f ->
                if (f.isFile && (f.nameWithoutExtension.equals(safe, ignoreCase = true) || f.name.startsWith("$safe.", ignoreCase = true))) {
                    deletedAny = deleteWithRetry(f) || deletedAny
                }
            }
        }
        return deletedAny
    }

    fun deleteAllMedia(mediaIds: Collection<String>, archiveMediaDir: File? = null): Int {
        var count = 0
        for (id in mediaIds) {
            if (deleteMedia(id, archiveMediaDir = archiveMediaDir)) count++
        }
        return count
    }

    /**
     * Immediately purges every `*.enc` blob and associated `*.thumb.enc` thumbnail for [ids].
     * Used during live-transfer delta reconciliation so hard-deleted multi-image messages
     * copied during bulk transfer leave zero files behind on the target host.
     */
    fun purgeMediaIds(ids: Collection<String>, archiveMediaDir: File? = null): Int {
        return deleteAllMedia(ids, archiveMediaDir = archiveMediaDir)
    }

    data class MediaTransferSnapshot(
        val snapshotDir: File,
        val entries: List<TransferMediaFileEntry>
    )

    data class QuotaImportPlan(
        val accepted: List<TransferMediaFileEntry>,
        val dropped: List<TransferMediaFileEntry>,
        val acceptedBytes: Long,
        val droppedBytes: Long
    )

    /**
     * Creates an immutable hard-link/copy snapshot of stored `*.enc` media + thumbnails and
     * computes streaming SHA-256 digests outside the store lock (constant memory footprint).
     */
    fun createTransferMediaSnapshot(snapshotDir: File): MediaTransferSnapshot {
        val snapMediaDir = File(snapshotDir, "media").apply { mkdirs() }
        val snapThumbsDir = File(snapshotDir, "thumbs").apply { mkdirs() }
        data class PendingItem(
            val mediaId: String,
            val fileName: String,
            val thumbFileName: String?,
            val snapFile: File,
            val snapThumbFile: File?,
            val lastAccessTs: Long
        )
        val pending = ArrayList<PendingItem>()
        synchronized(lock) {
            for ((id, entry) in entries) {
                if (!entry.file.exists() || !entry.file.isFile) continue
                if (sanitizeMediaId(id) == null) continue
                val fileName = entry.file.name
                if (!SAFE_ENC_MEDIA_FILE_REGEX.matches(fileName)) continue
                val dstFile = File(snapMediaDir, fileName)
                ChatHistorySpillStore.linkOrCopyFile(entry.file, dstFile)

                val thumbSrc = entry.thumbFile?.takeIf { it.exists() && it.isFile && SAFE_ENC_THUMB_FILE_REGEX.matches(it.name) }
                val dstThumb = if (thumbSrc != null) {
                    File(snapThumbsDir, thumbSrc.name).also { ChatHistorySpillStore.linkOrCopyFile(thumbSrc, it) }
                } else {
                    null
                }
                pending.add(
                    PendingItem(
                        mediaId = id,
                        fileName = fileName,
                        thumbFileName = dstThumb?.name,
                        snapFile = dstFile,
                        snapThumbFile = dstThumb,
                        lastAccessTs = lastAccessById[id] ?: entry.createdAtMs
                    )
                )
            }
        }
        val manifestEntries = pending.map { item ->
            TransferMediaFileEntry(
                mediaId = item.mediaId,
                fileName = item.fileName,
                thumbFileName = item.thumbFileName,
                sizeBytes = item.snapFile.length(),
                thumbSizeBytes = item.snapThumbFile?.length() ?: 0L,
                sha256Hex = ChatHistorySpillStore.computeFileSha256Hex(item.snapFile),
                thumbSha256Hex = item.snapThumbFile?.let { ChatHistorySpillStore.computeFileSha256Hex(it) },
                lastAccessTs = item.lastAccessTs
            )
        }
        return MediaTransferSnapshot(snapshotDir = snapshotDir, entries = manifestEntries)
    }

    fun resolveSnapshotMediaFile(snapshotDir: File, fileName: String, isThumbnail: Boolean): File? {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) return null
        val regex = if (isThumbnail) SAFE_ENC_THUMB_FILE_REGEX else SAFE_ENC_MEDIA_FILE_REGEX
        if (!regex.matches(fileName)) return null
        val dir = File(snapshotDir, if (isThumbnail) "thumbs" else "media")
        val candidate = File(dir, File(fileName).name)
        return try {
            val canonicalDir = dir.canonicalFile
            val canonicalFile = candidate.canonicalFile
            if (canonicalFile.parentFile == canonicalDir && canonicalFile.exists() && canonicalFile.isFile) {
                canonicalFile
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun streamFileTo(file: File, output: OutputStream): Long {
        val buf = ByteArray(ChatProtocolConstants.STREAM_CHUNK_BYTES)
        var total = 0L
        try {
            file.inputStream().use { fis ->
                while (true) {
                    val read = fis.read(buf)
                    if (read == -1) break
                    output.write(buf, 0, read)
                    total += read
                }
            }
            output.flush()
        } finally {
            buf.fill(0)
        }
        return total
    }

    /**
     * Plans LRU-ordered quota enforcement for incoming media before bulk download.
     * Drops oldest-by-LRU items first until total accepted bytes fit within [maxQuotaBytes].
     */
    fun planQuotaForImport(
        incoming: List<TransferMediaFileEntry>,
        maxQuotaBytes: Long = effectiveQuotaBytes()
    ): QuotaImportPlan {
        val sortedOldestFirst = incoming.sortedWith(compareBy<TransferMediaFileEntry> { it.lastAccessTs }.thenBy { it.mediaId })
        var total = sortedOldestFirst.sumOf { (it.sizeBytes + it.thumbSizeBytes).coerceAtLeast(0L) }
        val dropped = ArrayList<TransferMediaFileEntry>()
        val accepted = ArrayList<TransferMediaFileEntry>()
        var droppedBytes = 0L
        for (entry in sortedOldestFirst) {
            val entryBytes = (entry.sizeBytes + entry.thumbSizeBytes).coerceAtLeast(0L)
            if (total > maxQuotaBytes) {
                dropped.add(entry)
                droppedBytes += entryBytes
                total -= entryBytes
            } else {
                accepted.add(entry)
            }
        }
        return QuotaImportPlan(
            accepted = accepted,
            dropped = dropped,
            acceptedBytes = total.coerceAtLeast(0L),
            droppedBytes = droppedBytes
        )
    }

    /**
     * Streams an opaque `*.enc` media blob or `*.thumb.enc` thumbnail to disk with constant memory,
     * strict canonical path-traversal validation, exact byte-size enforcement, and SHA-256 check.
     */
    fun importEncryptedMediaFile(
        entry: TransferMediaFileEntry,
        input: InputStream,
        isThumbnail: Boolean,
        maxBytes: Long = ChatProtocolConstants.MAX_UPLOAD_BYTES + 256L * 1024L
    ): File {
        val safeId = sanitizeMediaId(entry.mediaId) ?: throw SecurityException("Invalid mediaId in transfer manifest")
        val rawFileName = if (isThumbnail) entry.thumbFileName.orEmpty() else entry.fileName
        val expectedSize = if (isThumbnail) entry.thumbSizeBytes else entry.sizeBytes
        val expectedSha = (if (isThumbnail) entry.thumbSha256Hex else entry.sha256Hex).orEmpty()
        val regex = if (isThumbnail) SAFE_ENC_THUMB_FILE_REGEX else SAFE_ENC_MEDIA_FILE_REGEX

        if (rawFileName.isBlank() ||
            rawFileName.contains('/') ||
            rawFileName.contains('\\') ||
            rawFileName.contains("..") ||
            File(rawFileName).name != rawFileName ||
            !regex.matches(rawFileName)
        ) {
            throw SecurityException("Rejected unsafe media filename: $rawFileName")
        }
        if (expectedSize <= 0L || expectedSize > maxBytes || expectedSha.length != 64) {
            throw SecurityException("Rejected invalid media size/digest for $rawFileName")
        }
        val destDir = if (isThumbnail) thumbsDir else mediaDir
        val destFile = File(destDir, rawFileName)
        if (destFile.canonicalFile.parentFile != destDir.canonicalFile) {
            throw SecurityException("Media path traversal blocked: $rawFileName")
        }
        val tmpFile = File(destDir, "$rawFileName.tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(ChatProtocolConstants.STREAM_CHUNK_BYTES)
        var totalBytes = 0L
        try {
            FileOutputStream(tmpFile).use { fos ->
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    totalBytes += read
                    if (totalBytes > expectedSize || totalBytes > maxBytes) {
                        throw SecurityException("Media stream exceeded declared limit: $rawFileName")
                    }
                    digest.update(buf, 0, read)
                    fos.write(buf, 0, read)
                }
                fos.flush()
                fos.fd.sync()
            }
            if (totalBytes != expectedSize) {
                throw SecurityException("Media byte size mismatch for $rawFileName (expected $expectedSize, got $totalBytes)")
            }
            val actualSha = ChatHistorySpillStore.bytesToHex(digest.digest())
            if (!WatchPartyChatCrypto.constantTimeEquals(actualSha, expectedSha.lowercase())) {
                throw SecurityException("Media SHA-256 mismatch for $rawFileName")
            }
            try {
                Files.move(tmpFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmpFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        } finally {
            buf.fill(0)
        }

        synchronized(lock) {
            val accessTs = entry.lastAccessTs.takeIf { it > 0L } ?: System.currentTimeMillis()
            lastAccessById[safeId] = accessTs
            if (isThumbnail) {
                val prev = entries[safeId]
                if (prev != null) {
                    entries[safeId] = prev.copy(thumbFile = destFile)
                }
            } else {
                entries[safeId] = StoredMediaEntry(
                    mediaId = safeId,
                    file = destFile,
                    thumbFile = File(thumbsDir, "$safeId.thumb.enc").takeIf { it.exists() },
                    fileName = rawFileName,
                    mimeType = "application/octet-stream",
                    kind = "encrypted",
                    sizeBytes = totalBytes,
                    width = 0,
                    height = 0,
                    createdAtMs = accessTs
                )
            }
        }
        return destFile
    }

    /**
     * Rebuilds the access-order LRU map sorted by `lastAccessTs` ascending after bulk import
     * so future evictions drop the oldest-accessed imported blob first.
     */
    fun reorderLruByAccessTime() {
        synchronized(lock) {
            val snapshot = entries.values.sortedWith(
                compareBy<StoredMediaEntry> { lastAccessById[it.mediaId] ?: it.createdAtMs }.thenBy { it.mediaId }
            )
            entries.clear()
            for (e in snapshot) {
                entries[e.mediaId] = e
            }
        }
    }

    fun setLastAccessForTests(mediaId: String, lastAccessTs: Long) {
        synchronized(lock) {
            val safe = sanitizeMediaId(mediaId) ?: return
            lastAccessById[safe] = lastAccessTs
        }
    }

    private fun deleteWithRetry(file: File, attempts: Int = 3, delayMs: Long = 25L): Boolean {
        if (!file.exists()) return false
        repeat(attempts) { attempt ->
            if (file.delete() || !file.exists()) return true
            if (attempt < attempts - 1) {
                try { Thread.sleep(delayMs) } catch (_: InterruptedException) { return false }
            }
        }
        return !file.exists()
    }

    fun clearAllMedia() {
        synchronized(lock) {
            entries.values.forEach { entry ->
                entry.file.delete()
                entry.thumbFile?.delete()
            }
            entries.clear()
            lastAccessById.clear()
            mediaDir.listFiles()?.forEach { if (it.isFile) it.delete() }
            thumbsDir.listFiles()?.forEach { if (it.isFile) it.delete() }
        }
    }

    private fun hydrateExistingFiles() {
        synchronized(lock) {
            mediaDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }?.sortedBy { it.lastModified() }?.forEach { file ->
                val id = file.nameWithoutExtension
                if (sanitizeMediaId(id) == null) return@forEach
                val ext = file.extension.lowercase()
                val (mime, kind) = when (ext) {
                    "enc" -> "application/octet-stream" to "encrypted"
                    "jpg", "jpeg" -> "image/jpeg" to "image"
                    "png" -> "image/png" to "image"
                    "webp" -> "image/webp" to "image"
                    "gif" -> "image/gif" to "image"
                    "mp4" -> "video/mp4" to "video"
                    "webm" -> "video/webm" to "video"
                    "mov" -> "video/quicktime" to "video"
                    else -> return@forEach
                }
                val thumb = File(thumbsDir, "$id.thumb.enc").takeIf { it.exists() }
                    ?: File(thumbsDir, "$id.jpg").takeIf { it.exists() }
                entries[id] = StoredMediaEntry(
                    mediaId = id,
                    file = file,
                    thumbFile = thumb,
                    fileName = file.name,
                    mimeType = mime,
                    kind = kind,
                    sizeBytes = file.length(),
                    width = 0,
                    height = 0,
                    createdAtMs = file.lastModified()
                )
                lastAccessById[id] = file.lastModified()
            }
            evictOverQuotaLocked()
        }
    }

    private fun evictOverQuotaLocked() {
        val maxBytes = effectiveQuotaBytes()
        var total = entries.values.sumOf { it.sizeBytes + (it.thumbFile?.takeIf { f -> f.exists() }?.length() ?: 0L) }
        val iterator = entries.entries.iterator()
        while (total > maxBytes && iterator.hasNext()) {
            val victim = iterator.next().value
            total -= victim.sizeBytes + (victim.thumbFile?.takeIf { f -> f.exists() }?.length() ?: 0L)
            victim.file.delete()
            victim.thumbFile?.delete()
            lastAccessById.remove(victim.mediaId)
            iterator.remove()
        }
    }

    private fun writeThumbnail(mediaId: String, src: BufferedImage): File? {
        return try {
            val maxDim = 320.0
            val scale = minOf(1.0, maxDim / maxOf(src.width, src.height).toDouble())
            val w = maxOf(1, (src.width * scale).toInt())
            val h = maxOf(1, (src.height * scale).toInt())
            val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            val g = out.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(src, 0, 0, w, h, null)
            g.dispose()
            val file = File(thumbsDir, "$mediaId.jpg")
            ImageIO.write(out, "jpg", file)
            file
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val IMAGE_COMPRESS_TARGET_BYTES = (9.5 * 1024 * 1024).toLong()
        const val IMAGE_PRE_DECODE_MAX_BYTES = 60L * 1024L * 1024L
        const val VIDEO_TOO_LARGE_ERROR = "Videos must be 10 MB or smaller."
        private val COMPRESS_QUALITIES = floatArrayOf(0.90f, 0.80f, 0.70f, 0.60f, 0.50f)
        private val COMPRESS_MAX_DIMS = intArrayOf(4096, 3072, 2560, 2048, 1600, 1280)
        private val SAFE_MEDIA_ID_REGEX = Regex("^[a-fA-F0-9]{16,64}$")
        private val SAFE_ENC_MEDIA_FILE_REGEX = Regex("^[a-fA-F0-9]{16,64}\\.enc$")
        private val SAFE_ENC_THUMB_FILE_REGEX = Regex("^[a-fA-F0-9]{16,64}\\.thumb\\.enc$")

        /**
         * Pure JDK 21 client-side iterative JPEG compression + aspect-preserving downscaling so
         * images over 10 MB fit cleanly under [targetBytes] (9.5 MB default headroom) BEFORE
         * Layer-2 E2EE encryption. Flushes intermediate bitmaps promptly for `-Xmx768m` safety.
         * Returns null for non-image files, animated/undecodable GIFs, or files > 60 MB.
         */
        fun compressImageToFitLimit(
            sourceFile: File,
            targetBytes: Long = IMAGE_COMPRESS_TARGET_BYTES
        ): File? {
            if (!sourceFile.exists() || !sourceFile.isFile) return null
            if (sourceFile.length() > IMAGE_PRE_DECODE_MAX_BYTES) {
                throw WatchPartyChatCrypto.UploadTooLargeException("Image exceeds safe 60 MB pre-compression limit.")
            }
            val header = ByteArray(32)
            sourceFile.inputStream().use { it.read(header) }
            val format = detectMagicFormat(header) ?: return null
            if (format.kind != "image" || format.extension == "gif") return null

            val src = try {
                ImageIO.read(sourceFile)
            } catch (_: Throwable) {
                null
            } ?: return null

            val tempOut = File.createTempFile("clotube_opt_", ".jpg")
            try {
                val srcMax = maxOf(src.width, src.height)
                val dimCandidates = buildList {
                    if (srcMax <= COMPRESS_MAX_DIMS.first()) add(srcMax)
                    for (d in COMPRESS_MAX_DIMS) {
                        if (d < srcMax || isEmpty()) add(d)
                    }
                }.distinct()

                for (maxDim in dimCandidates) {
                    val scale = minOf(1.0, maxDim.toDouble() / maxOf(1, srcMax).toDouble())
                    val targetW = maxOf(1, (src.width * scale).toInt())
                    val targetH = maxOf(1, (src.height * scale).toInt())

                    val rgbCanvas = BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB)
                    val g = rgbCanvas.createGraphics()
                    try {
                        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                        if (src.colorModel.hasAlpha()) {
                            g.color = Color(0x0B, 0x0F, 0x17) // Obsidian backdrop for transparent PNG/WebP
                            g.fillRect(0, 0, targetW, targetH)
                        }
                        g.drawImage(src, 0, 0, targetW, targetH, null)
                    } finally {
                        g.dispose()
                    }

                    try {
                        for (quality in COMPRESS_QUALITIES) {
                            if (writeJpegWithQuality(rgbCanvas, tempOut, quality) && tempOut.length() in 1..targetBytes) {
                                return tempOut
                            }
                        }
                    } finally {
                        rgbCanvas.flush()
                    }
                }
                // Return best-effort smallest output only if it is strictly under the 10 MB hard cap.
                return tempOut.takeIf { it.exists() && it.length() in 1..ChatProtocolConstants.MAX_UPLOAD_BYTES }
                    ?: run {
                        tempOut.delete()
                        null
                    }
            } catch (_: Throwable) {
                tempOut.delete()
                return null
            } finally {
                src.flush()
            }
        }

        private fun writeJpegWithQuality(image: BufferedImage, targetFile: File, quality: Float): Boolean {
            val writers = ImageIO.getImageWritersByFormatName("jpeg")
            if (!writers.hasNext()) return false
            val writer = writers.next()
            return try {
                FileImageOutputStream(targetFile).use { out ->
                    writer.output = out
                    val param = writer.defaultWriteParam
                    if (param.canWriteCompressed()) {
                        param.compressionMode = ImageWriteParam.MODE_EXPLICIT
                        param.compressionQuality = quality.coerceIn(0.1f, 1.0f)
                    }
                    writer.write(null, IIOImage(image, null, null), param)
                    out.flush()
                }
                true
            } catch (_: Exception) {
                false
            } finally {
                writer.dispose()
            }
        }

        fun sanitizeMediaId(raw: String): String? {
            val trimmed = raw.trim()
            return if (SAFE_MEDIA_ID_REGEX.matches(trimmed)) trimmed else null
        }

        fun sanitizeDisplayFileName(raw: String, fallback: String): String {
            val base = File(raw.replace('\\', '/')).name
            val cleaned = base.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().take(80)
            return cleaned.ifEmpty { fallback }
        }

        /**
         * Detects allowed media types strictly from magic bytes (never from filename extension).
         */
        fun detectMagicFormat(header: ByteArray): MagicFormat? {
            if (header.size < 4) return null
            // JPEG: FF D8 FF
            if (byteEq(header, 0, 0xFF) && byteEq(header, 1, 0xD8) && byteEq(header, 2, 0xFF)) {
                return MagicFormat("image/jpeg", "jpg", "image")
            }
            // PNG: 89 50 4E 47 0D 0A 1A 0A
            if (header.size >= 8 &&
                byteEq(header, 0, 0x89) && byteEq(header, 1, 0x50) &&
                byteEq(header, 2, 0x4E) && byteEq(header, 3, 0x47) &&
                byteEq(header, 4, 0x0D) && byteEq(header, 5, 0x0A) &&
                byteEq(header, 6, 0x1A) && byteEq(header, 7, 0x0A)
            ) {
                return MagicFormat("image/png", "png", "image")
            }
            // GIF: "GIF87a" or "GIF89a"
            if (header.size >= 6 &&
                header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() && header[3] == '8'.code.toByte() &&
                (header[4] == '7'.code.toByte() || header[4] == '9'.code.toByte()) &&
                header[5] == 'a'.code.toByte()
            ) {
                return MagicFormat("image/gif", "gif", "image")
            }
            // WebP: "RIFF"...."WEBP"
            if (header.size >= 12 &&
                asciiAt(header, 0, "RIFF") && asciiAt(header, 8, "WEBP")
            ) {
                return MagicFormat("image/webp", "webp", "image")
            }
            // WebM / Matroska EBML header: 1A 45 DF A3
            if (byteEq(header, 0, 0x1A) && byteEq(header, 1, 0x45) &&
                byteEq(header, 2, 0xDF) && byteEq(header, 3, 0xA3)
            ) {
                return MagicFormat("video/webm", "webm", "video")
            }
            // ISO BMFF (MP4 / MOV): "ftyp" at offset 4
            if (header.size >= 12 && asciiAt(header, 4, "ftyp")) {
                val brand = String(header, 8, 4, Charsets.US_ASCII)
                return if (brand.equals("qt  ", ignoreCase = true)) {
                    MagicFormat("video/quicktime", "mov", "video")
                } else {
                    MagicFormat("video/mp4", "mp4", "video")
                }
            }
            return null
        }

        /**
         * Cleans ONLY `%APPDATA%\Clotube\temp\watchparty-chat\` — never touches saved archives
         * under `%APPDATA%\Clotube\chat-history\`.
         */
        fun sweepOrphanTempDirs(tempRootDir: File) {
            try {
                if (!tempRootDir.exists()) return
                tempRootDir.listFiles()?.forEach { child ->
                    try {
                        child.deleteRecursively()
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }

        fun saveMediaCopy(sourceFile: File, targetFile: File): Boolean {
            return try {
                targetFile.parentFile?.mkdirs()
                sourceFile.copyTo(targetFile, overwrite = true)
                true
            } catch (_: Exception) {
                false
            }
        }

        private fun byteEq(arr: ByteArray, idx: Int, expected: Int): Boolean {
            return (arr[idx].toInt() and 0xFF) == expected
        }

        private fun asciiAt(arr: ByteArray, offset: Int, text: String): Boolean {
            if (offset + text.length > arr.size) return false
            for (i in text.indices) {
                if (arr[offset + i] != text[i].code.toByte()) return false
            }
            return true
        }
    }
}
