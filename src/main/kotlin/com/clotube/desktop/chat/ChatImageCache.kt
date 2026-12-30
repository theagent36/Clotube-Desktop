package com.clotube.desktop.chat

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Isolated 12 MB LRU memory cache for decoded Watch Party Chat thumbnails.
 * Kept strictly separate from `DesktopCanonicalImageCache` so browsing chat media never
 * evicts movie/series posters, and trimmed cleanly by [com.clotube.desktop.lifecycle.MemoryTrimManager].
 */
object ChatImageCache {
    private const val MAX_BYTES = 12L * 1024L * 1024L
    private const val IDLE_BYTES = 4L * 1024L * 1024L

    private data class Entry(
        val bitmap: ImageBitmap,
        val byteSize: Long
    )

    private val lock = Any()
    private val map = LinkedHashMap<String, Entry>(32, 0.75f, true)
    private var currentBytes: Long = 0L

    fun get(mediaId: String): ImageBitmap? = synchronized(lock) {
        map[mediaId]?.bitmap
    }

    fun evict(mediaId: String) = synchronized(lock) {
        map.remove(mediaId)?.let { currentBytes = (currentBytes - it.byteSize).coerceAtLeast(0L) }
    }

    fun evictAll(mediaIds: Collection<String>) = synchronized(lock) {
        for (id in mediaIds) {
            map.remove(id)?.let { currentBytes = (currentBytes - it.byteSize).coerceAtLeast(0L) }
        }
    }

    fun put(mediaId: String, bitmap: ImageBitmap) {
        val estimated = (bitmap.width.toLong() * bitmap.height.toLong() * 4L).coerceAtLeast(1024L)
        if (estimated > MAX_BYTES / 2L) return
        synchronized(lock) {
            map.remove(mediaId)?.let { currentBytes -= it.byteSize }
            map[mediaId] = Entry(bitmap, estimated)
            currentBytes += estimated
            trimLocked(MAX_BYTES)
        }
    }

    fun trimForIdle() = synchronized(lock) {
        trimLocked(IDLE_BYTES)
    }

    fun clear() = synchronized(lock) {
        map.clear()
        currentBytes = 0L
    }

    private fun trimLocked(targetBytes: Long) {
        val it = map.entries.iterator()
        while (currentBytes > targetBytes && it.hasNext()) {
            val victim = it.next().value
            currentBytes = (currentBytes - victim.byteSize).coerceAtLeast(0L)
            it.remove()
        }
    }
}
