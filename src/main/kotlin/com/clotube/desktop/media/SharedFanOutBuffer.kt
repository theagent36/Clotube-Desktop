package com.clotube.desktop.media

import com.sun.management.OperatingSystemMXBean
import java.lang.management.ManagementFactory
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Ephemeral off-heap sliding-window fan-out buffer for same-LAN Watch Together streaming.
 *
 * Keeps JVM heap flat (safe under `-Xmx960m`) by storing media bytes exclusively inside
 * `ByteBuffer.allocateDirect` buffers that are allocated only for an active share session
 * and immediately released on [close].
 *
 * Architecture:
 * - Single writer (Host upstream Google Drive stream) tees incoming 64 KB chunks into the
 *   sliding ring window while automatically populating the ~2 MB header and ~2 MB footer
 *   side caches for instant `.mkv` (`Cues`) and `.mp4` (`moov`) join/seek probes.
 * - Multiple decoupled readers (Host loopback + LAN Guest HTTP handlers) read independently
 *   by absolute byte offset with zero cross-thread socket coupling.
 */
class SharedFanOutBuffer(
    val fileId: String,
    initialTotalSize: Long = -1L,
    initialContentType: String = "application/octet-stream",
    val windowCapacityBytes: Int = recommendedWindowCapacityBytes(),
    val headerCacheCapacityBytes: Int = DEFAULT_SIDE_CACHE_BYTES,
    val footerCacheCapacityBytes: Int = DEFAULT_SIDE_CACHE_BYTES,
    val strictSync: Boolean = false,
    val strictSyncMaxWaitMs: Long = DEFAULT_STRICT_SYNC_WAIT_MS
) : AutoCloseable {

    init {
        require(fileId.isNotBlank()) { "fileId must not be blank" }
        require(windowCapacityBytes >= MIN_WINDOW_BYTES) {
            "windowCapacityBytes must be >= $MIN_WINDOW_BYTES, got $windowCapacityBytes"
        }
        require(windowCapacityBytes <= MAX_WINDOW_BYTES) {
            "windowCapacityBytes must be <= $MAX_WINDOW_BYTES, got $windowCapacityBytes"
        }
        require(headerCacheCapacityBytes in 0..MAX_SIDE_CACHE_BYTES) {
            "headerCacheCapacityBytes must be in 0..$MAX_SIDE_CACHE_BYTES, got $headerCacheCapacityBytes"
        }
        require(footerCacheCapacityBytes in 0..MAX_SIDE_CACHE_BYTES) {
            "footerCacheCapacityBytes must be in 0..$MAX_SIDE_CACHE_BYTES, got $footerCacheCapacityBytes"
        }
        require(strictSyncMaxWaitMs > 0L) {
            "strictSyncMaxWaitMs must be > 0, got $strictSyncMaxWaitMs"
        }
    }

    enum class WriteStatus {
        WRITTEN,
        SUPERSEDED,
        BACKPRESSURE_TIMEOUT,
        CLOSED
    }

    sealed class ReadResult {
        data class Data(
            val bytesRead: Int,
            val fromSideCache: Boolean,
            val source: String = if (fromSideCache) "header-cache" else "ring"
        ) : ReadResult()
        data object EOF : ReadResult()
        data object Evicted : ReadResult()
        data object AheadOfWindow : ReadResult()
        data object Timeout : ReadResult()
        data object Closed : ReadResult()
    }

    data class Snapshot(
        val windowCapacityBytes: Int,
        val totalSize: Long,
        val contentType: String,
        val windowStart: Long,
        val windowEnd: Long,
        val headerCachedBytes: Int,
        val footerCachedBytes: Long,
        val activeRingConsumerCount: Int,
        val strictSync: Boolean,
        val closed: Boolean
    )

    private data class Span(val start: Long, val end: Long) {
        val length: Long get() = end - start
    }

    private data class ConsumerCursor(
        var offset: Long,
        var activeOnRing: Boolean,
        var lastAccessNanos: Long
    )

    private val lock = ReentrantLock()
    private val dataAvailable = lock.newCondition()
    private val spaceAvailable = lock.newCondition()

    private var ringBuffer: ByteBuffer? = allocateDirectChecked(windowCapacityBytes, "ring window")
    private var headerCache: ByteBuffer? = if (headerCacheCapacityBytes > 0) {
        val cap = if (initialTotalSize > 0L) {
            minOf(headerCacheCapacityBytes.toLong(), initialTotalSize).toInt()
        } else {
            headerCacheCapacityBytes
        }
        if (cap > 0) allocateDirectChecked(cap, "header cache") else null
    } else {
        null
    }
    private var footerCache: ByteBuffer? = null
    private var footerStartOffset: Long = -1L

    private var totalSize: Long = if (initialTotalSize > 0L) initialTotalSize else -1L
    private var contentType: String = sanitizeContentType(initialContentType)
    private var closed: Boolean = false

    // Sliding ring window covers exact half-open byte range [windowStart, windowEnd).
    private var windowStart: Long = 0L
    private var windowEnd: Long = 0L

    // Header cache covers exact contiguous half-open range [0, headerValidEnd).
    private var headerValidEnd: Int = 0

    // Footer cache tracks exact written spans inside [footerStartOffset, totalSize).
    private val footerSpans = ArrayList<Span>(4)

    // Registered consumers keyed by caller-supplied ID.
    private val consumers = HashMap<String, ConsumerCursor>()

    // Monotonic producer generation prevents overlapping scrub requests from thrashing the ring window.
    private val producerGenSeq = AtomicLong(0L)
    private var activeProducerGen: Long = 0L

    init {
        if (totalSize > 0L) {
            ensureFooterBufferLocked(totalSize)
        }
    }

    fun getTotalSize(): Long = lock.withLock { totalSize }

    fun getContentType(): String = lock.withLock { contentType }

    fun isClosed(): Boolean = lock.withLock { closed }

    fun updateMetadata(totalSizeBytes: Long, mimeType: String?) {
        lock.withLock {
            if (closed) return
            if (totalSizeBytes > 0L && totalSizeBytes != totalSize) {
                totalSize = totalSizeBytes
                ensureFooterBufferLocked(totalSizeBytes)
            }
            if (!mimeType.isNullOrBlank()) {
                contentType = sanitizeContentType(mimeType)
            }
            dataAvailable.signalAll()
        }
    }

    fun registerConsumer(consumerId: String, initialOffset: Long = 0L) {
        require(consumerId.isNotBlank()) { "consumerId must not be blank" }
        val safeOffset = maxOf(0L, initialOffset)
        lock.withLock {
            if (closed) return
            consumers[consumerId] = ConsumerCursor(
                offset = safeOffset,
                activeOnRing = false,
                lastAccessNanos = System.nanoTime()
            )
            spaceAvailable.signalAll()
        }
    }

    fun unregisterConsumer(consumerId: String) {
        lock.withLock {
            if (consumers.remove(consumerId) != null) {
                spaceAvailable.signalAll()
            }
        }
    }

    /**
     * Claims ownership of the active sliding ring window for a new main playback stream.
     * Any earlier stream holding a smaller generation will be treated as superseded and
     * skipped during ring writes so overlapping scrub sockets never thrash `[windowStart, windowEnd)`.
     */
    fun claimProducerGeneration(): Long = lock.withLock {
        val next = producerGenSeq.incrementAndGet()
        activeProducerGen = next
        next
    }

    fun isCurrentProducer(generation: Long): Boolean = lock.withLock {
        !closed && generation > 0L && generation == activeProducerGen
    }

    /**
     * Writes a chunk fetched from the upstream source at absolute [fileOffset].
     *
     * Automatically mirrors overlapping bytes into the header/footer side caches so future
     * mid-movie Guest probes hit off-heap RAM without evicting the active playhead window.
     *
     * Strictly non-blocking for producers by default ([allowBackpressure] = `false`) so a
     * lagging/paused Guest cursor can never stall the Host's Google Drive loop. When
     * [producerGeneration] is positive and does not match the latest claimed generation,
     * ring mutation is skipped and [WriteStatus.SUPERSEDED] is returned.
     *
     * Propagates [InterruptedException] if interrupted while waiting when [allowBackpressure] is enabled.
     */
    @Throws(InterruptedException::class)
    fun write(
        fileOffset: Long,
        data: ByteArray,
        dataOffset: Int = 0,
        length: Int = data.size - dataOffset,
        producerGeneration: Long = -1L,
        allowBackpressure: Boolean = false
    ): WriteStatus {
        require(fileOffset >= 0L) { "fileOffset must be >= 0, got $fileOffset" }
        require(dataOffset >= 0 && length >= 0 && dataOffset + length <= data.size) {
            "Invalid array slice: dataOffset=$dataOffset, length=$length, size=${data.size}"
        }
        if (length == 0) {
            return lock.withLock { if (closed) WriteStatus.CLOSED else WriteStatus.WRITTEN }
        }

        val deadlineNanos = if (allowBackpressure && strictSync) {
            System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(strictSyncMaxWaitMs)
        } else {
            0L
        }

        lock.withLock {
            if (closed) return WriteStatus.CLOSED

            // Always cache header/footer slices immediately so probes never stall on playhead sync.
            writeHeaderOverlapLocked(fileOffset, data, dataOffset, length)
            writeFooterOverlapLocked(fileOffset, data, dataOffset, length)

            // Superseded producer streams must never reset or overwrite the newer scrub window.
            if (producerGeneration > 0L && producerGeneration != activeProducerGen) {
                dataAvailable.signalAll()
                return WriteStatus.SUPERSEDED
            }

            val ring = ringBuffer ?: return WriteStatus.CLOSED
            val capacityLong = windowCapacityBytes.toLong()
            val writeEnd = fileOffset + length.toLong()

            // Determine whether this write extends the ring contiguously/overlapping or resets it.
            val isDisjoint = windowEnd > windowStart &&
                (fileOffset > windowEnd || writeEnd < windowStart)

            if (allowBackpressure && strictSync && !isDisjoint && length.toLong() <= capacityLong) {
                val projectedStart = maxOf(windowStart, writeEnd - capacityLong)
                while (!closed &&
                    (producerGeneration <= 0L || producerGeneration == activeProducerGen) &&
                    projectedStart > earliestActiveLaggingCursorLocked(writeEnd, capacityLong)
                ) {
                    val remainingNanos = deadlineNanos - System.nanoTime()
                    if (remainingNanos <= 0L) {
                        return WriteStatus.BACKPRESSURE_TIMEOUT
                    }
                    spaceAvailable.awaitNanos(remainingNanos)
                }
                if (closed) return WriteStatus.CLOSED
                if (producerGeneration > 0L && producerGeneration != activeProducerGen) {
                    return WriteStatus.SUPERSEDED
                }
            }

            if (isDisjoint || windowEnd == windowStart) {
                val keepLen = minOf(length.toLong(), capacityLong).toInt()
                val skip = length - keepLen
                val startOffset = fileOffset + skip.toLong()
                writeRingBytesLocked(ring, startOffset, data, dataOffset + skip, keepLen)
                windowStart = startOffset
                windowEnd = startOffset + keepLen.toLong()
            } else if (length.toLong() >= capacityLong) {
                val skip = length - windowCapacityBytes
                val startOffset = fileOffset + skip.toLong()
                writeRingBytesLocked(ring, startOffset, data, dataOffset + skip, windowCapacityBytes)
                windowStart = startOffset
                windowEnd = writeEnd
            } else {
                writeRingBytesLocked(ring, fileOffset, data, dataOffset, length)
                if (fileOffset < windowStart) {
                    windowStart = fileOffset
                }
                if (writeEnd > windowEnd) {
                    windowEnd = writeEnd
                }
                val currentSpan = windowEnd - windowStart
                if (currentSpan > capacityLong) {
                    windowStart = windowEnd - capacityLong
                }
            }

            // Unpin any consumer outside the updated window so it wakes immediately as Evicted/AheadOfWindow.
            for (cursor in consumers.values) {
                if (cursor.activeOnRing && (cursor.offset < windowStart || cursor.offset >= windowEnd)) {
                    cursor.activeOnRing = false
                }
            }

            dataAvailable.signalAll()
            spaceAvailable.signalAll()
            return WriteStatus.WRITTEN
        }
    }

    /**
     * Returns true if the byte at [fileOffset] is immediately readable from header cache,
     * footer cache, or the active sliding ring window without blocking.
     */
    fun hasImmediateByte(fileOffset: Long): Boolean {
        if (fileOffset < 0L) return false
        lock.withLock {
            if (closed) return false
            if (totalSize > 0L && fileOffset >= totalSize) return true
            if (headerCache != null && fileOffset < headerValidEnd.toLong()) return true
            if (footerCache != null && footerStartOffset >= 0L && fileOffset >= footerStartOffset) {
                if (footerSpans.any { fileOffset >= it.start && fileOffset < it.end }) return true
            }
            return windowEnd > windowStart && fileOffset in windowStart until windowEnd
        }
    }

    /**
     * Populates only the header (~2 MB) and/or footer (~2 MB) side caches from a fallback
     * range fetch without disturbing or evicting the Host's active sliding ring window.
     */
    fun writeSideCache(
        fileOffset: Long,
        data: ByteArray,
        dataOffset: Int = 0,
        length: Int = data.size - dataOffset
    ) {
        if (fileOffset < 0L || length <= 0) return
        require(dataOffset >= 0 && dataOffset + length <= data.size) {
            "Invalid array slice: dataOffset=$dataOffset, length=$length, size=${data.size}"
        }
        lock.withLock {
            if (closed) return
            val prevHeaderValid = headerValidEnd
            val prevFooterCount = footerSpans.size
            val prevFooterLen = footerSpans.sumOf { it.length }
            writeHeaderOverlapLocked(fileOffset, data, dataOffset, length)
            writeFooterOverlapLocked(fileOffset, data, dataOffset, length)
            if (headerValidEnd != prevHeaderValid ||
                footerSpans.size != prevFooterCount ||
                footerSpans.sumOf { it.length } != prevFooterLen
            ) {
                dataAvailable.signalAll()
            }
        }
    }

    /**
     * Reads up to [maxLen] bytes starting at [fileOffset] without blocking.
     * Checks header cache first, then footer cache, then the active sliding ring window.
     */
    fun read(
        consumerId: String?,
        fileOffset: Long,
        dst: ByteArray,
        dstOffset: Int = 0,
        maxLen: Int = dst.size - dstOffset
    ): ReadResult {
        require(fileOffset >= 0L) { "fileOffset must be >= 0, got $fileOffset" }
        require(dstOffset >= 0 && maxLen >= 0 && dstOffset + maxLen <= dst.size) {
            "Invalid destination slice: dstOffset=$dstOffset, maxLen=$maxLen, size=${dst.size}"
        }
        if (maxLen == 0) return ReadResult.Data(0, fromSideCache = false)

        lock.withLock {
            return readLocked(consumerId, fileOffset, dst, dstOffset, maxLen)
        }
    }

    /**
     * Reads up to [maxLen] bytes starting at [fileOffset], blocking up to [timeoutMs] when
     * [fileOffset] is currently ahead of the writer's ring head.
     *
     * Propagates [InterruptedException] cleanly so socket shutdowns terminate immediately.
     */
    @Throws(InterruptedException::class)
    fun readBlocking(
        consumerId: String?,
        fileOffset: Long,
        dst: ByteArray,
        dstOffset: Int = 0,
        maxLen: Int = dst.size - dstOffset,
        timeoutMs: Long = DEFAULT_READ_WAIT_MS
    ): ReadResult {
        require(fileOffset >= 0L) { "fileOffset must be >= 0, got $fileOffset" }
        require(dstOffset >= 0 && maxLen >= 0 && dstOffset + maxLen <= dst.size) {
            "Invalid destination slice: dstOffset=$dstOffset, maxLen=$maxLen, size=${dst.size}"
        }
        require(timeoutMs >= 0L) { "timeoutMs must be >= 0, got $timeoutMs" }
        if (maxLen == 0) return ReadResult.Data(0, fromSideCache = false)

        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)

        lock.withLock {
            while (true) {
                val result = readLocked(consumerId, fileOffset, dst, dstOffset, maxLen)
                if (result != ReadResult.AheadOfWindow) {
                    return result
                }
                val remainingNanos = deadlineNanos - System.nanoTime()
                if (remainingNanos <= 0L) {
                    return ReadResult.Timeout
                }
                dataAvailable.awaitNanos(remainingNanos)
            }
        }
    }

    fun snapshot(): Snapshot = lock.withLock {
        val footerBytes = footerSpans.sumOf { it.length }
        val activeRingCount = consumers.values.count { it.activeOnRing }
        Snapshot(
            windowCapacityBytes = windowCapacityBytes,
            totalSize = totalSize,
            contentType = contentType,
            windowStart = windowStart,
            windowEnd = windowEnd,
            headerCachedBytes = headerValidEnd,
            footerCachedBytes = footerBytes,
            activeRingConsumerCount = activeRingCount,
            strictSync = strictSync,
            closed = closed
        )
    }

    override fun close() {
        lock.withLock {
            if (closed) return
            closed = true
            // Drop all strong references so the JDK Cleaner immediately reclaims off-heap memory.
            ringBuffer = null
            headerCache = null
            footerCache = null
            footerStartOffset = -1L
            headerValidEnd = 0
            footerSpans.clear()
            windowStart = 0L
            windowEnd = 0L
            activeProducerGen = 0L
            consumers.clear()
            dataAvailable.signalAll()
            spaceAvailable.signalAll()
        }
    }

    private fun readLocked(
        consumerId: String?,
        fileOffset: Long,
        dst: ByteArray,
        dstOffset: Int,
        maxLen: Int
    ): ReadResult {
        if (closed) return ReadResult.Closed
        if (totalSize > 0L && fileOffset >= totalSize) return ReadResult.EOF

        val effectiveMaxLen = if (totalSize > 0L) {
            minOf(maxLen.toLong(), totalSize - fileOffset).toInt()
        } else {
            maxLen
        }
        if (effectiveMaxLen <= 0) return ReadResult.EOF

        val nowNanos = System.nanoTime()

        // 1. Header side cache hit (never pins the ring window cursor).
        val header = headerCache
        if (header != null && fileOffset < headerValidEnd.toLong()) {
            val avail = headerValidEnd - fileOffset.toInt()
            val toRead = minOf(effectiveMaxLen, avail)
            header.position(fileOffset.toInt())
            header.get(dst, dstOffset, toRead)
            updateConsumerLocked(consumerId, fileOffset + toRead.toLong(), activeOnRing = false, nowNanos)
            return ReadResult.Data(toRead, fromSideCache = true, source = "header-cache")
        }

        // 2. Footer side cache hit (never pins the ring window cursor).
        val footer = footerCache
        if (footer != null && footerStartOffset >= 0L && fileOffset >= footerStartOffset) {
            val hitSpan = footerSpans.firstOrNull { fileOffset >= it.start && fileOffset < it.end }
            if (hitSpan != null) {
                val avail = minOf(effectiveMaxLen.toLong(), hitSpan.end - fileOffset).toInt()
                val relPos = (fileOffset - footerStartOffset).toInt()
                footer.position(relPos)
                footer.get(dst, dstOffset, avail)
                updateConsumerLocked(consumerId, fileOffset + avail.toLong(), activeOnRing = false, nowNanos)
                return ReadResult.Data(avail, fromSideCache = true, source = "footer-cache")
            }
        }

        // 3. Sliding ring window lookup.
        val ring = ringBuffer ?: return ReadResult.Closed
        if (windowEnd == windowStart || fileOffset >= windowEnd) {
            updateConsumerLocked(consumerId, fileOffset, activeOnRing = false, nowNanos)
            return ReadResult.AheadOfWindow
        }
        if (fileOffset < windowStart) {
            updateConsumerLocked(consumerId, fileOffset, activeOnRing = false, nowNanos)
            return ReadResult.Evicted
        }

        val toRead = minOf(effectiveMaxLen.toLong(), windowEnd - fileOffset).toInt()
        readRingBytesLocked(ring, fileOffset, dst, dstOffset, toRead)
        val nextOffset = fileOffset + toRead.toLong()
        updateConsumerLocked(consumerId, nextOffset, activeOnRing = nextOffset < windowEnd, nowNanos)
        spaceAvailable.signalAll()
        return ReadResult.Data(toRead, fromSideCache = false, source = "ring")
    }

    private fun updateConsumerLocked(
        consumerId: String?,
        newOffset: Long,
        activeOnRing: Boolean,
        nowNanos: Long
    ) {
        if (consumerId.isNullOrBlank()) return
        val existing = consumers[consumerId]
        if (existing != null) {
            existing.offset = newOffset
            existing.activeOnRing = activeOnRing
            existing.lastAccessNanos = nowNanos
        } else {
            consumers[consumerId] = ConsumerCursor(newOffset, activeOnRing, nowNanos)
        }
    }

    private fun earliestActiveLaggingCursorLocked(writeEnd: Long, capacityLong: Long): Long {
        var earliest = Long.MAX_VALUE
        val staleCutoffNanos = System.nanoTime() - TimeUnit.MILLISECONDS.toNanos(STALE_CONSUMER_TIMEOUT_MS)
        for (cursor in consumers.values) {
            if (!cursor.activeOnRing) continue
            if (cursor.lastAccessNanos < staleCutoffNanos) {
                cursor.activeOnRing = false
                continue
            }
            if (cursor.offset in windowStart until windowEnd && cursor.offset < earliest) {
                earliest = cursor.offset
            }
        }
        // When no active lagging consumer exists inside the ring, never block the writer.
        return if (earliest == Long.MAX_VALUE) writeEnd - capacityLong else earliest
    }

    private fun writeRingBytesLocked(
        ring: ByteBuffer,
        startOffset: Long,
        src: ByteArray,
        srcOffset: Int,
        length: Int
    ) {
        val capacityLong = windowCapacityBytes.toLong()
        val slot = (startOffset % capacityLong).toInt()
        val firstPart = minOf(length, windowCapacityBytes - slot)
        ring.position(slot)
        ring.put(src, srcOffset, firstPart)
        val secondPart = length - firstPart
        if (secondPart > 0) {
            ring.position(0)
            ring.put(src, srcOffset + firstPart, secondPart)
        }
    }

    private fun readRingBytesLocked(
        ring: ByteBuffer,
        startOffset: Long,
        dst: ByteArray,
        dstOffset: Int,
        length: Int
    ) {
        val capacityLong = windowCapacityBytes.toLong()
        val slot = (startOffset % capacityLong).toInt()
        val firstPart = minOf(length, windowCapacityBytes - slot)
        ring.position(slot)
        ring.get(dst, dstOffset, firstPart)
        val secondPart = length - firstPart
        if (secondPart > 0) {
            ring.position(0)
            ring.get(dst, dstOffset + firstPart, secondPart)
        }
    }

    private fun writeHeaderOverlapLocked(fileOffset: Long, src: ByteArray, srcOffset: Int, length: Int) {
        val header = headerCache ?: return
        val headerCap = header.capacity().toLong()
        if (fileOffset >= headerCap) return
        val writeEnd = minOf(fileOffset + length.toLong(), headerCap)
        val overlapLen = (writeEnd - fileOffset).toInt()
        if (overlapLen <= 0) return

        // Only advance contiguous coverage from byte 0 (or fill gaps strictly inside already cached prefix).
        val targetPos = fileOffset.toInt()
        header.position(targetPos)
        header.put(src, srcOffset, overlapLen)
        if (targetPos <= headerValidEnd && targetPos + overlapLen > headerValidEnd) {
            headerValidEnd = targetPos + overlapLen
        }
    }

    private fun ensureFooterBufferLocked(sizeBytes: Long) {
        if (footerCacheCapacityBytes <= 0 || sizeBytes <= 0L) return
        val headerCap = headerCache?.capacity()?.toLong() ?: 0L
        if (sizeBytes <= headerCap) {
            // Entire file fits inside the header side cache; avoid duplicating memory.
            footerCache = null
            footerStartOffset = -1L
            footerSpans.clear()
            return
        }
        val desiredStart = maxOf(headerCap, sizeBytes - footerCacheCapacityBytes.toLong())
        val desiredCap = (sizeBytes - desiredStart).toInt()
        if (desiredCap <= 0) return

        if (footerCache == null || footerStartOffset != desiredStart || footerCache?.capacity() != desiredCap) {
            footerCache = allocateDirectChecked(desiredCap, "footer cache")
            footerStartOffset = desiredStart
            footerSpans.clear()
        }
    }

    private fun writeFooterOverlapLocked(fileOffset: Long, src: ByteArray, srcOffset: Int, length: Int) {
        val footer = footerCache ?: return
        if (footerStartOffset < 0L || totalSize <= 0L) return
        val chunkEnd = fileOffset + length.toLong()
        val overlapStart = maxOf(fileOffset, footerStartOffset)
        val overlapEnd = minOf(chunkEnd, totalSize)
        if (overlapEnd <= overlapStart) return

        val copyLen = (overlapEnd - overlapStart).toInt()
        val srcSkip = (overlapStart - fileOffset).toInt()
        val relPos = (overlapStart - footerStartOffset).toInt()
        footer.position(relPos)
        footer.put(src, srcOffset + srcSkip, copyLen)
        recordFooterSpanLocked(overlapStart, overlapEnd)
    }

    private fun recordFooterSpanLocked(start: Long, end: Long) {
        var mergedStart = start
        var mergedEnd = end
        var i = 0
        while (i < footerSpans.size) {
            val s = footerSpans[i]
            if (s.end >= mergedStart && s.start <= mergedEnd) {
                mergedStart = minOf(mergedStart, s.start)
                mergedEnd = maxOf(mergedEnd, s.end)
                footerSpans.removeAt(i)
            } else {
                i++
            }
        }
        footerSpans.add(Span(mergedStart, mergedEnd))
        footerSpans.sortBy { it.start }
        while (footerSpans.size > MAX_FOOTER_SPANS) {
            // Retain the trailing spans closest to EOF (where Matroska Cues / MP4 moov reside).
            footerSpans.removeAt(0)
        }
    }

    companion object {
        const val MIB = 1024 * 1024
        const val DEFAULT_SIDE_CACHE_BYTES = 2 * MIB
        const val MIN_WINDOW_BYTES = 256 * 1024
        const val MAX_WINDOW_BYTES = 256 * MIB
        const val MAX_SIDE_CACHE_BYTES = 8 * MIB
        const val DEFAULT_STRICT_SYNC_WAIT_MS = 10_000L
        const val DEFAULT_READ_WAIT_MS = 2_500L

        private const val STALE_CONSUMER_TIMEOUT_MS = 30_000L
        private const val MAX_FOOTER_SPANS = 8
        private const val GIB = 1024L * 1024L * 1024L

        /**
         * Auto-scales the off-heap sliding window using physical host RAM:
         * - <= 4 GB RAM: 32 MB
         * - <= 8 GB RAM: 64 MB
         * - 16 GB RAM: 128 MB
         * - 24 GB RAM: 160 MB
         * - >= 32 GB RAM: 192 MB
         */
        fun recommendedWindowCapacityBytes(): Int {
            val totalBytes = readTotalPhysicalMemoryBytes()
            return when {
                totalBytes <= 0L -> 64 * MIB
                totalBytes <= (4.5 * GIB).toLong() -> 32 * MIB
                totalBytes <= (9.0 * GIB).toLong() -> 64 * MIB
                totalBytes <= (18.0 * GIB).toLong() -> 128 * MIB
                totalBytes < (28.0 * GIB).toLong() -> 160 * MIB
                else -> 192 * MIB
            }
        }

        private fun readTotalPhysicalMemoryBytes(): Long {
            return try {
                val bean = ManagementFactory.getOperatingSystemMXBean()
                if (bean is OperatingSystemMXBean) bean.totalMemorySize else -1L
            } catch (_: Throwable) {
                -1L
            }
        }

        private fun allocateDirectChecked(sizeBytes: Int, label: String): ByteBuffer {
            return try {
                ByteBuffer.allocateDirect(sizeBytes)
            } catch (oom: OutOfMemoryError) {
                throw IllegalStateException(
                    "Unable to allocate $sizeBytes bytes off-heap for $label",
                    oom
                )
            }
        }

        private fun sanitizeContentType(raw: String): String {
            val trimmed = raw.trim()
            return if (trimmed.isEmpty()) "application/octet-stream" else trimmed
        }
    }
}
