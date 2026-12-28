package com.clotube.desktop.media

import androidx.compose.runtime.Immutable
import com.clotube.desktop.auth.DesktopAuthManager
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

enum class HdrDetectionState {
    UNKNOWN,
    DETECTING,
    HDR,
    SDR
}

@Immutable
data class HdrInfo(
    val state: HdrDetectionState = HdrDetectionState.UNKNOWN,
    val format: String = "",
    val primaries: String = "",
    val transfer: String = "",
    val toneMapped: Boolean = false
) {
    fun detailSummary(cinemaColorFilterActive: Boolean): String {
        val parts = mutableListOf<String>()
        if (format.isNotBlank()) parts.add(format)
        val colorParts = listOfNotNull(
            transfer.takeIf { it.isNotBlank() },
            primaries.takeIf { it.isNotBlank() }
        )
        if (colorParts.isNotEmpty()) {
            parts.add(colorParts.joinToString(" • "))
        }
        val base = parts.joinToString(" • ")
        return when (state) {
            HdrDetectionState.HDR -> {
                val processing = when {
                    toneMapped -> "GPU tone-mapped"
                    cinemaColorFilterActive -> "Cinema filter"
                    else -> ""
                }
                when {
                    base.isNotBlank() && processing.isNotBlank() -> "$base • $processing"
                    base.isNotBlank() -> base
                    processing.isNotBlank() -> processing
                    else -> "HDR stream detected"
                }
            }
            HdrDetectionState.SDR -> base.ifBlank { "Standard dynamic range" }
            HdrDetectionState.DETECTING -> "Scanning stream header..."
            HdrDetectionState.UNKNOWN -> "Color metadata unavailable"
        }
    }
}

@Immutable
data class EnginePlaybackStats(
    val engineName: String = "",
    val videoCodec: String = "",
    val codecRaw: String = "",
    val decoderMode: String = "",
    val bitDepth: Int = 0,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val sourceFps: Double = 0.0,
    val renderedFps: Double = 0.0,
    val droppedFrames: Long = -1L,
    val inputBitrateBytesPerSec: Double = 0.0,
    val hdrInfo: HdrInfo = HdrInfo(),
    val containerHdrProbeNeeded: Boolean = false
)

@Immutable
data class DriveFileMetadata(
    val fileId: String,
    val fileName: String,
    val sizeBytes: Long = -1L,
    val mimeType: String = "",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val durationMs: Long = 0L
)

@Immutable
data class ConnectionSpeedSnapshot(
    val currentBytesPerSec: Double = 0.0,
    val lastActiveBytesPerSec: Double = 0.0,
    val isActivelyTransferring: Boolean = false,
    val recentMbpsSamples: List<Float> = emptyList(),
    val fromLocalStreamServer: Boolean = false
)

/**
 * Lock-minimal rolling rendered frame-rate meter safe for single producer / arbitrary reader threads.
 */
internal class FrameRateMeter(windowCapacity: Int = 60) {
    private val timestampsNs = LongArray(windowCapacity.coerceAtLeast(8))
    private var writeIndex = 0
    private var count = 0
    private val lock = Any()

    fun markFrame(nowNs: Long = System.nanoTime()) {
        synchronized(lock) {
            timestampsNs[writeIndex] = nowNs
            writeIndex = (writeIndex + 1) % timestampsNs.size
            if (count < timestampsNs.size) count++
        }
    }

    fun reset() {
        synchronized(lock) {
            writeIndex = 0
            count = 0
        }
    }

    fun getFps(nowNs: Long = System.nanoTime(), staleAfterNs: Long = 1_500_000_000L): Double {
        synchronized(lock) {
            if (count < 2) return 0.0
            val newestIdx = (writeIndex - 1 + timestampsNs.size) % timestampsNs.size
            val newestNs = timestampsNs[newestIdx]
            if (nowNs - newestNs > staleAfterNs) return 0.0

            val cutoffNs = nowNs - 1_500_000_000L
            var oldestNs = newestNs
            var samplesInWindow = 0
            for (i in 0 until count) {
                val idx = (newestIdx - i + timestampsNs.size) % timestampsNs.size
                val ts = timestampsNs[idx]
                if (ts < cutoffNs && samplesInWindow >= 2) break
                oldestNs = ts
                samplesInWindow++
            }
            val spanNs = newestNs - oldestNs
            if (samplesInWindow < 2 || spanNs <= 10_000_000L) return 0.0
            val fps = ((samplesInWindow - 1).toDouble() * 1_000_000_000.0) / spanNs.toDouble()
            return if (fps.isFinite() && fps in 0.1..480.0) fps else 0.0
        }
    }
}

/**
 * Rolling download throughput tracker fed by [LocalStreamServer] while reading Google Drive bytes.
 * Uses fixed-size primitive bucket arrays so streaming reads perform zero heap allocations.
 */
object ConnectionSpeedTracker {
    private const val BUCKET_DURATION_MS = 250L
    private const val WINDOW_BUCKETS = 12 // 3.0s rolling throughput window
    private const val HISTORY_SAMPLES = 24 // 12s sparkline at 500ms display polling
    private const val ACTIVE_GRACE_MS = 1_500L

    private class StreamMeter {
        val bucketEpoch = LongArray(WINDOW_BUCKETS)
        val bucketBytes = LongArray(WINDOW_BUCKETS)
        var lastReadAtMs: Long = 0L
        var lastActiveBytesPerSec: Double = 0.0
        val sparklineMbps = FloatArray(HISTORY_SAMPLES)
        var sparklineWriteIdx: Int = 0
        var sparklineCount: Int = 0
        var lastSparklineSampleMs: Long = 0L
    }

    private val meters = ConcurrentHashMap<String, StreamMeter>()

    fun recordBytes(fileId: String, byteCount: Int, nowMs: Long = System.currentTimeMillis()) {
        if (fileId.isBlank() || byteCount <= 0) return
        val meter = meters.computeIfAbsent(fileId) { StreamMeter() }
        val epoch = nowMs / BUCKET_DURATION_MS
        val slot = (epoch % WINDOW_BUCKETS).toInt()
        synchronized(meter) {
            if (meter.bucketEpoch[slot] != epoch) {
                meter.bucketEpoch[slot] = epoch
                meter.bucketBytes[slot] = byteCount.toLong()
            } else {
                meter.bucketBytes[slot] += byteCount.toLong()
            }
            meter.lastReadAtMs = nowMs
        }
    }

    fun snapshot(fileId: String, nowMs: Long = System.currentTimeMillis()): ConnectionSpeedSnapshot {
        if (fileId.isBlank()) return ConnectionSpeedSnapshot()
        val meter = meters[fileId] ?: return ConnectionSpeedSnapshot()
        val currentEpoch = nowMs / BUCKET_DURATION_MS
        val minEpoch = currentEpoch - (WINDOW_BUCKETS - 1)

        synchronized(meter) {
            var totalBytes = 0L
            var oldestValidEpoch = Long.MAX_VALUE
            for (i in 0 until WINDOW_BUCKETS) {
                val e = meter.bucketEpoch[i]
                if (e in minEpoch..currentEpoch) {
                    totalBytes += meter.bucketBytes[i]
                    if (e < oldestValidEpoch) oldestValidEpoch = e
                }
            }

            val isActive = meter.lastReadAtMs > 0L && (nowMs - meter.lastReadAtMs) <= ACTIVE_GRACE_MS
            val windowBytesPerSec = if (totalBytes > 0L && oldestValidEpoch != Long.MAX_VALUE) {
                val spannedBuckets = (currentEpoch - oldestValidEpoch + 1L).coerceIn(2L, WINDOW_BUCKETS.toLong())
                val windowSeconds = (spannedBuckets * BUCKET_DURATION_MS) / 1000.0
                totalBytes.toDouble() / windowSeconds
            } else {
                0.0
            }

            val effectiveCurrent = if (isActive) windowBytesPerSec else 0.0
            if (effectiveCurrent > 0.0) {
                meter.lastActiveBytesPerSec = effectiveCurrent
            }

            if (nowMs - meter.lastSparklineSampleMs >= 450L) {
                val mbps = ((effectiveCurrent * 8.0) / 1_000_000.0).toFloat().coerceAtLeast(0f)
                meter.sparklineMbps[meter.sparklineWriteIdx] = mbps
                meter.sparklineWriteIdx = (meter.sparklineWriteIdx + 1) % HISTORY_SAMPLES
                if (meter.sparklineCount < HISTORY_SAMPLES) meter.sparklineCount++
                meter.lastSparklineSampleMs = nowMs
            }

            val samples = ArrayList<Float>(meter.sparklineCount)
            val start = (meter.sparklineWriteIdx - meter.sparklineCount + HISTORY_SAMPLES) % HISTORY_SAMPLES
            for (i in 0 until meter.sparklineCount) {
                samples.add(meter.sparklineMbps[(start + i) % HISTORY_SAMPLES])
            }

            return ConnectionSpeedSnapshot(
                currentBytesPerSec = effectiveCurrent,
                lastActiveBytesPerSec = meter.lastActiveBytesPerSec,
                isActivelyTransferring = isActive && effectiveCurrent > 0.0,
                recentMbpsSamples = samples,
                fromLocalStreamServer = true
            )
        }
    }

    fun extractStreamFileId(mediaUrl: String): String? {
        if (!mediaUrl.contains("/stream?", ignoreCase = true)) return null
        if (!mediaUrl.startsWith("http://127.0.0.1:", ignoreCase = true) &&
            !mediaUrl.startsWith("http://localhost:", ignoreCase = true)
        ) {
            return null
        }
        val query = mediaUrl.substringAfter('?', "")
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val key = pair.substring(0, idx)
            if (key == "id") {
                val raw = pair.substring(idx + 1)
                return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw).takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    fun clear(fileId: String) {
        if (fileId.isNotBlank()) meters.remove(fileId)
    }
}

/**
 * Fetches and caches the exact raw Drive filename (and optional size/video metadata) for playback stats.
 * Never logs OAuth tokens or Drive file IDs.
 */
object DriveFileNameResolver {
    private const val MAX_CACHE_ENTRIES = 200
    private val cache = ConcurrentHashMap<String, DriveFileMetadata>()

    private val httpClient: OkHttpClient by lazy {
        LocalStreamServer.sharedHttpClient().newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun getCached(fileId: String): DriveFileMetadata? = if (fileId.isBlank()) null else cache[fileId]

    fun resolve(fileId: String, fallbackToken: String = ""): DriveFileMetadata? {
        if (fileId.isBlank()) return null
        cache[fileId]?.let { return it }

        val token = try {
            DesktopAuthManager.getCredential()?.accessToken?.takeIf { it.isNotBlank() } ?: fallbackToken
        } catch (_: Throwable) {
            fallbackToken
        }
        if (token.isBlank()) return null

        val url = "https://www.googleapis.com/drive/v3/files/$fileId" +
            "?fields=id,name,size,mimeType,videoMediaMetadata(width,height,durationMillis)&supportsAllDrives=true"
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Authorization", "Bearer $token")
            .header("User-Agent", "Clotube-Windows/1.0")
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string()?.takeIf { it.isNotBlank() } ?: return null
                val root = JsonParser.parseString(body).asJsonObject
                val name = root.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (name.isBlank()) return null
                val sizeBytes = root.get("size")?.takeIf { !it.isJsonNull }?.asString?.toLongOrNull() ?: -1L
                val mimeType = root.get("mimeType")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                val vMeta = root.getAsJsonObject("videoMediaMetadata")
                val width = vMeta?.get("width")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                val height = vMeta?.get("height")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                val durationMs = vMeta?.get("durationMillis")?.takeIf { !it.isJsonNull }?.asString?.toLongOrNull() ?: 0L
                DriveFileMetadata(
                    fileId = fileId,
                    fileName = name,
                    sizeBytes = sizeBytes,
                    mimeType = mimeType,
                    videoWidth = width,
                    videoHeight = height,
                    durationMs = durationMs
                ).also {
                    if (cache.size >= MAX_CACHE_ENTRIES) {
                        cache.keys.firstOrNull()?.let { cache.remove(it) }
                    }
                    cache[fileId] = it
                }
            }
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * Bounded binary container probe used when the active engine (e.g. LibVLC 3.x / vlcj 4.8.3)
 * does not expose color primaries, transfer characteristics, or Dolby Vision configuration boxes.
 */
object ContainerHdrProbe {
    data class ProbeResult(
        val hdrInfo: HdrInfo,
        val bitDepth: Int = 0
    )

    private const val HEAD_PROBE_BYTES = 512L * 1024L
    private const val SEEK_PROBE_BYTES = 256L * 1024L
    private const val TAIL_PROBE_BYTES = 512L * 1024L
    private const val MAX_READ_BYTES = 512 * 1024

    private const val MAX_CACHE_ENTRIES = 200
    private val cache = ConcurrentHashMap<String, ProbeResult>()

    private val httpClient: OkHttpClient by lazy {
        LocalStreamServer.sharedHttpClient().newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(false)
            .build()
    }

    fun probe(mediaUrl: String, fileId: String = "", fallbackToken: String = ""): ProbeResult {
        val cacheKey = fileId.takeIf { it.isNotBlank() }?.let { "drive:$it" } ?: "url:$mediaUrl"
        cache[cacheKey]?.let { return it }

        val effectiveDriveId = fileId.takeIf { it.isNotBlank() }
            ?: ConnectionSpeedTracker.extractStreamFileId(mediaUrl)

        val (headBytes, totalSize) = readRange(
            mediaUrl = mediaUrl,
            driveFileId = effectiveDriveId,
            fallbackToken = fallbackToken,
            startOffset = 0L,
            endInclusive = HEAD_PROBE_BYTES - 1L
        ) ?: return ProbeResult(HdrInfo(state = HdrDetectionState.UNKNOWN))

        val result = when {
            isMatroska(headBytes) -> {
                var parsed = parseMatroskaBytes(headBytes)
                if (parsed.hdrInfo.state == HdrDetectionState.UNKNOWN) {
                    val tracksFileOffset = findMatroskaTracksFileOffset(headBytes)
                    if (tracksFileOffset != null && tracksFileOffset >= headBytes.size.toLong() && tracksFileOffset > 0L) {
                        val (tracksBytes, _) = readRange(
                            mediaUrl = mediaUrl,
                            driveFileId = effectiveDriveId,
                            fallbackToken = fallbackToken,
                            startOffset = tracksFileOffset,
                            endInclusive = tracksFileOffset + SEEK_PROBE_BYTES - 1L
                        ) ?: (null to -1L)
                        if (tracksBytes != null && tracksBytes.isNotEmpty()) {
                            parsed = parseMatroskaBytes(tracksBytes)
                        }
                    }
                }
                parsed
            }
            looksLikeMp4(headBytes) -> {
                var parsed = parseMp4Bytes(headBytes)
                if (parsed.hdrInfo.state == HdrDetectionState.UNKNOWN && totalSize > headBytes.size.toLong()) {
                    val tailStart = (totalSize - TAIL_PROBE_BYTES).coerceAtLeast(0L)
                    val (tailBytes, _) = readRange(
                        mediaUrl = mediaUrl,
                        driveFileId = effectiveDriveId,
                        fallbackToken = fallbackToken,
                        startOffset = tailStart,
                        endInclusive = totalSize - 1L
                    ) ?: (null to -1L)
                    if (tailBytes != null && tailBytes.isNotEmpty()) {
                        parsed = parseMp4Bytes(tailBytes)
                    }
                }
                parsed
            }
            else -> ProbeResult(HdrInfo(state = HdrDetectionState.UNKNOWN))
        }

        if (result.hdrInfo.state != HdrDetectionState.UNKNOWN || result.bitDepth > 0) {
            if (cache.size >= MAX_CACHE_ENTRIES) {
                cache.keys.firstOrNull()?.let { cache.remove(it) }
            }
            cache[cacheKey] = result
        }
        return result
    }

    private fun readRange(
        mediaUrl: String,
        driveFileId: String?,
        fallbackToken: String,
        startOffset: Long,
        endInclusive: Long
    ): Pair<ByteArray, Long>? {
        if (!driveFileId.isNullOrBlank()) {
            val driveStream = try {
                LocalStreamServer.openDriveRangeStream(
                    fileId = driveFileId,
                    startOffset = startOffset,
                    endInclusive = endInclusive,
                    fallbackToken = fallbackToken
                )
            } catch (_: Throwable) {
                null
            }
            if (driveStream != null) {
                driveStream.use { stream ->
                    val bytes = readBounded(stream, MAX_READ_BYTES)
                    if (bytes.isNotEmpty()) return bytes to stream.totalSize
                }
            }
        }

        if (!mediaUrl.startsWith("http://", ignoreCase = true) &&
            !mediaUrl.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }

        val req = Request.Builder()
            .url(mediaUrl)
            .get()
            .header("Range", "bytes=$startOffset-$endInclusive")
            .header("Accept-Encoding", "identity")
            .header("User-Agent", "Clotube-Windows/1.0")
            .build()

        return try {
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code !in 200..299) return null
                val body = resp.body ?: return null
                val total = parseContentRangeTotal(resp.header("Content-Range"))
                    .takeIf { it > 0L }
                    ?: if (resp.code == 200 && body.contentLength() > 0L) body.contentLength() else -1L
                val bytes = readBounded(body.byteStream(), MAX_READ_BYTES)
                if (bytes.isEmpty()) null else (bytes to total)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 65536))
        val buf = ByteArray(16384)
        var total = 0
        while (total < maxBytes) {
            val toRead = minOf(buf.size, maxBytes - total)
            val read = try { stream.read(buf, 0, toRead) } catch (_: Throwable) { -1 }
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    private fun parseContentRangeTotal(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val slash = header.indexOf('/')
        if (slash < 0 || slash + 1 >= header.length) return -1L
        val raw = header.substring(slash + 1).trim()
        return if (raw == "*") -1L else (raw.toLongOrNull() ?: -1L)
    }

    // ------------------------------------------------------------------
    // Matroska / MKV / WebM (EBML) parser
    // ------------------------------------------------------------------

    internal fun isMatroska(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            (bytes[0].toInt() and 0xFF) == 0x1A &&
            (bytes[1].toInt() and 0xFF) == 0x45 &&
            (bytes[2].toInt() and 0xFF) == 0xDF &&
            (bytes[3].toInt() and 0xFF) == 0xA3

    internal fun parseMatroskaBytes(bytes: ByteArray): ProbeResult {
        var pos = 0
        var segmentEnd = bytes.size
        if (isMatroska(bytes)) {
            val ebmlHeader = readEbmlElement(bytes, pos, bytes.size) ?: return ProbeResult(HdrInfo())
            pos = ebmlHeader.dataEnd.coerceAtMost(bytes.size)
            val seg = readEbmlElement(bytes, pos, bytes.size)
            if (seg != null && seg.id == 0x18538067L) {
                pos = seg.dataStart
                segmentEnd = if (seg.unknownSize) bytes.size else seg.dataEnd.coerceAtMost(bytes.size)
            }
        }

        // Handle either starting inside Segment or directly on a Tracks element (from SeekHead jump).
        var tracksStart = -1
        var tracksEnd = -1
        var cursor = pos
        while (cursor < segmentEnd) {
            val el = readEbmlElement(bytes, cursor, segmentEnd) ?: break
            if (el.id == 0x1654AE6BL) {
                tracksStart = el.dataStart
                tracksEnd = if (el.unknownSize) segmentEnd else el.dataEnd.coerceAtMost(segmentEnd)
                break
            }
            if (el.unknownSize || el.dataEnd <= cursor) break
            cursor = el.dataEnd
        }

        if (tracksStart < 0) return ProbeResult(HdrInfo())
        return parseMatroskaTracks(bytes, tracksStart, tracksEnd)
    }

    internal fun findMatroskaTracksFileOffset(bytes: ByteArray): Long? {
        if (!isMatroska(bytes)) return null
        val ebmlHeader = readEbmlElement(bytes, 0, bytes.size) ?: return null
        val seg = readEbmlElement(bytes, ebmlHeader.dataEnd.coerceAtMost(bytes.size), bytes.size) ?: return null
        if (seg.id != 0x18538067L) return null
        val segDataStart = seg.dataStart.toLong()
        val segEnd = if (seg.unknownSize) bytes.size else seg.dataEnd.coerceAtMost(bytes.size)

        var cursor = seg.dataStart
        while (cursor < segEnd) {
            val el = readEbmlElement(bytes, cursor, segEnd) ?: break
            if (el.id == 0x114D9B74L) { // SeekHead
                val shEnd = if (el.unknownSize) segEnd else el.dataEnd.coerceAtMost(segEnd)
                var sc = el.dataStart
                while (sc < shEnd) {
                    val seek = readEbmlElement(bytes, sc, shEnd) ?: break
                    if (seek.id == 0x4DBBL) { // Seek entry
                        val seekEnd = if (seek.unknownSize) shEnd else seek.dataEnd.coerceAtMost(shEnd)
                        var entryId = -1L
                        var entryPos = -1L
                        var ec = seek.dataStart
                        while (ec < seekEnd) {
                            val sub = readEbmlElement(bytes, ec, seekEnd) ?: break
                            val subEnd = if (sub.unknownSize) seekEnd else sub.dataEnd.coerceAtMost(seekEnd)
                            when (sub.id) {
                                0x53ABL -> entryId = readUnsignedInt(bytes, sub.dataStart, subEnd)
                                0x53ACL -> entryPos = readUnsignedInt(bytes, sub.dataStart, subEnd)
                            }
                            if (sub.unknownSize || subEnd <= ec) break
                            ec = subEnd
                        }
                        if (entryId == 0x1654AE6BL && entryPos >= 0L) {
                            return segDataStart + entryPos
                        }
                    }
                    if (seek.unknownSize || seek.dataEnd <= sc) break
                    sc = seek.dataEnd
                }
            }
            if (el.unknownSize || el.dataEnd <= cursor) break
            cursor = el.dataEnd
        }
        return null
    }

    private fun parseMatroskaTracks(bytes: ByteArray, start: Int, end: Int): ProbeResult {
        var cursor = start
        while (cursor < end) {
            val entry = readEbmlElement(bytes, cursor, end) ?: break
            val entryEnd = if (entry.unknownSize) end else entry.dataEnd.coerceAtMost(end)
            if (entry.id == 0xAEL) { // TrackEntry
                var trackType = -1L
                var codecId = ""
                var codecPrivateStart = -1
                var codecPrivateEnd = -1
                var hasColour = false
                var primaries = -1L
                var transfer = -1L
                var matrix = -1L
                var hasMastering = false
                var hasDolbyVision = false
                var bitDepth = 0

                var tc = entry.dataStart
                while (tc < entryEnd) {
                    val field = readEbmlElement(bytes, tc, entryEnd) ?: break
                    val fieldEnd = if (field.unknownSize) entryEnd else field.dataEnd.coerceAtMost(entryEnd)
                    when (field.id) {
                        0x83L -> trackType = readUnsignedInt(bytes, field.dataStart, fieldEnd)
                        0x86L -> codecId = readAscii(bytes, field.dataStart, fieldEnd)
                        0x63A2L -> { // CodecPrivate
                            codecPrivateStart = field.dataStart
                            codecPrivateEnd = fieldEnd
                        }
                        0x41E4L -> { // BlockAdditionMapping (Dolby Vision in MKV)
                            var bc = field.dataStart
                            while (bc < fieldEnd) {
                                val sub = readEbmlElement(bytes, bc, fieldEnd) ?: break
                                val subEnd = if (sub.unknownSize) fieldEnd else sub.dataEnd.coerceAtMost(fieldEnd)
                                if (sub.id == 0x41E7L) { // BlockAddIDType
                                    val addType = readUnsignedInt(bytes, sub.dataStart, subEnd)
                                    // 'dvcC' = 0x64766343, 'dvvC' = 0x64767643
                                    if (addType == 0x64766343L || addType == 0x64767643L) {
                                        hasDolbyVision = true
                                    }
                                }
                                if (sub.unknownSize || subEnd <= bc) break
                                bc = subEnd
                            }
                        }
                        0xE0L -> { // Video settings
                            var vc = field.dataStart
                            while (vc < fieldEnd) {
                                val vSub = readEbmlElement(bytes, vc, fieldEnd) ?: break
                                val vSubEnd = if (vSub.unknownSize) fieldEnd else vSub.dataEnd.coerceAtMost(fieldEnd)
                                if (vSub.id == 0x55B0L) { // Colour
                                    hasColour = true
                                    var cc = vSub.dataStart
                                    while (cc < vSubEnd) {
                                        val cSub = readEbmlElement(bytes, cc, vSubEnd) ?: break
                                        val cSubEnd = if (cSub.unknownSize) vSubEnd else cSub.dataEnd.coerceAtMost(vSubEnd)
                                        when (cSub.id) {
                                            0x55B1L -> matrix = readUnsignedInt(bytes, cSub.dataStart, cSubEnd)
                                            0x55BAL -> transfer = readUnsignedInt(bytes, cSub.dataStart, cSubEnd)
                                            0x55BBL -> primaries = readUnsignedInt(bytes, cSub.dataStart, cSubEnd)
                                            0x55D0L -> hasMastering = true
                                        }
                                        if (cSub.unknownSize || cSubEnd <= cc) break
                                        cc = cSubEnd
                                    }
                                }
                                if (vSub.unknownSize || vSubEnd <= vc) break
                                vc = vSubEnd
                            }
                        }
                    }
                    if (field.unknownSize || fieldEnd <= tc) break
                    tc = fieldEnd
                }

                if (trackType == 1L) { // First video track
                    if (codecPrivateStart >= 0 && codecPrivateEnd > codecPrivateStart &&
                        (codecId.contains("HEVC", ignoreCase = true) || codecId.contains("H265", ignoreCase = true))
                    ) {
                        bitDepth = maxOf(bitDepth, parseHevcConfigBitDepth(bytes, codecPrivateStart, codecPrivateEnd))
                    }
                    val hdrInfo = buildHdrInfoFromIsoCodes(
                        primariesCode = primaries.toInt(),
                        transferCode = transfer.toInt(),
                        matrixCode = matrix.toInt(),
                        hasDolbyVision = hasDolbyVision,
                        hasMasteringMetadata = hasMastering,
                        hasColourBox = hasColour,
                        bitDepth = bitDepth
                    )
                    return ProbeResult(hdrInfo = hdrInfo, bitDepth = bitDepth)
                }
            }
            if (entry.unknownSize || entryEnd <= cursor) break
            cursor = entryEnd
        }
        return ProbeResult(HdrInfo())
    }

    private data class EbmlElement(
        val id: Long,
        val dataStart: Int,
        val dataEnd: Int,
        val unknownSize: Boolean
    )

    private fun readEbmlElement(bytes: ByteArray, offset: Int, limit: Int): EbmlElement? {
        if (offset >= limit) return null
        val idVint = readEbmlVint(bytes, offset, limit, maskMarker = false) ?: return null
        val sizeVint = readEbmlVint(bytes, idVint.nextOffset, limit, maskMarker = true) ?: return null
        val dataStart = sizeVint.nextOffset
        val unknown = sizeVint.allOnes
        val dataEnd = if (unknown) {
            limit
        } else {
            val endLong = dataStart.toLong() + sizeVint.value
            if (endLong < dataStart || endLong > Int.MAX_VALUE.toLong()) limit else endLong.toInt()
        }
        return EbmlElement(idVint.value, dataStart, dataEnd, unknown)
    }

    private data class VintResult(val value: Long, val nextOffset: Int, val allOnes: Boolean)

    private fun readEbmlVint(bytes: ByteArray, offset: Int, limit: Int, maskMarker: Boolean): VintResult? {
        if (offset >= limit) return null
        val first = bytes[offset].toInt() and 0xFF
        if (first == 0) return null
        var mask = 0x80
        var length = 1
        while (length <= 8 && (first and mask) == 0) {
            mask = mask ushr 1
            length++
        }
        if (length > 8 || offset + length > limit) return null
        val firstValue = if (maskMarker) (first and (mask - 1)) else first
        var value = firstValue.toLong()
        var allOnes = maskMarker && (firstValue == (mask - 1))
        for (i in 1 until length) {
            val b = bytes[offset + i].toInt() and 0xFF
            value = (value shl 8) or b.toLong()
            if (maskMarker && b != 0xFF) allOnes = false
        }
        return VintResult(value, offset + length, allOnes)
    }

    private fun readUnsignedInt(bytes: ByteArray, start: Int, end: Int): Long {
        if (start >= end || end > bytes.size || (end - start) > 8) return -1L
        var value = 0L
        for (i in start until end) {
            value = (value shl 8) or (bytes[i].toInt() and 0xFF).toLong()
        }
        return value
    }

    private fun readAscii(bytes: ByteArray, start: Int, end: Int): String {
        if (start >= end || end > bytes.size) return ""
        return String(bytes, start, end - start, Charsets.US_ASCII)
    }

    // ------------------------------------------------------------------
    // MP4 / MOV / M4V (ISO-BMFF) parser
    // ------------------------------------------------------------------

    internal fun looksLikeMp4(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val type = readAscii(bytes, 4, 8)
        return type == "ftyp" || type == "moov" || type == "mdat" || type == "free" || type == "wide"
    }

    internal fun parseMp4Bytes(bytes: ByteArray): ProbeResult {
        var foundPrimaries = -1
        var foundTransfer = -1
        var foundMatrix = -1
        var hasColr = false
        var hasDolbyVision = false
        var bitDepth = 0

        fun scanContainer(start: Int, end: Int, depth: Int) {
            if (depth > 8) return
            var pos = start
            while (pos + 8 <= end) {
                var boxSize = readUInt32(bytes, pos)
                val boxType = readAscii(bytes, pos + 4, pos + 8)
                var headerSize = 8
                if (boxSize == 1L) {
                    if (pos + 16 > end) break
                    boxSize = readUInt64(bytes, pos + 8)
                    headerSize = 16
                } else if (boxSize == 0L) {
                    boxSize = (end - pos).toLong()
                }
                if (boxSize < headerSize) break
                val boxEnd = minOf(end.toLong(), pos.toLong() + boxSize).toInt()
                val payloadStart = pos + headerSize

                when (boxType) {
                    "moov", "trak", "mdia", "minf", "stbl" -> scanContainer(payloadStart, boxEnd, depth + 1)
                    "stsd" -> {
                        if (payloadStart + 8 <= boxEnd) {
                            scanContainer(payloadStart + 8, boxEnd, depth + 1)
                        }
                    }
                    "dvh1", "dvhe" -> {
                        hasDolbyVision = true
                        if (payloadStart + 78 <= boxEnd) {
                            scanContainer(payloadStart + 78, boxEnd, depth + 1)
                        }
                    }
                    "avc1", "avc3", "hvc1", "hev1", "av01", "vp09" -> {
                        if (payloadStart + 78 <= boxEnd) {
                            scanContainer(payloadStart + 78, boxEnd, depth + 1)
                        }
                    }
                    "dvcC", "dvvC" -> hasDolbyVision = true
                    "hvcC" -> bitDepth = maxOf(bitDepth, parseHevcConfigBitDepth(bytes, payloadStart, boxEnd))
                    "colr" -> {
                        if (payloadStart + 10 <= boxEnd) {
                            val colorType = readAscii(bytes, payloadStart, payloadStart + 4)
                            if (colorType == "nclx" || colorType == "nclc") {
                                hasColr = true
                                foundPrimaries = readUInt16(bytes, payloadStart + 4)
                                foundTransfer = readUInt16(bytes, payloadStart + 6)
                                foundMatrix = readUInt16(bytes, payloadStart + 8)
                            }
                        }
                    }
                }
                if (boxEnd <= pos) break
                pos = boxEnd
            }
        }

        scanContainer(0, bytes.size, 0)
        if (!hasColr && !hasDolbyVision && bitDepth == 0) {
            return ProbeResult(HdrInfo())
        }
        return ProbeResult(
            hdrInfo = buildHdrInfoFromIsoCodes(
                primariesCode = foundPrimaries,
                transferCode = foundTransfer,
                matrixCode = foundMatrix,
                hasDolbyVision = hasDolbyVision,
                hasMasteringMetadata = false,
                hasColourBox = hasColr,
                bitDepth = bitDepth
            ),
            bitDepth = bitDepth
        )
    }

    // HEVCDecoderConfigurationRecord byte offset 17 holds bitDepthLumaMinus8 in low 3 bits.
    private fun parseHevcConfigBitDepth(bytes: ByteArray, start: Int, end: Int): Int {
        if (start + 18 > end || end > bytes.size) return 0
        val minus8 = bytes[start + 17].toInt() and 0x07
        val depth = minus8 + 8
        return if (depth in 8..16) depth else 0
    }

    private fun readUInt16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    private fun readUInt32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFFL) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 8) or
            (bytes[offset + 3].toLong() and 0xFFL)

    private fun readUInt64(bytes: ByteArray, offset: Int): Long {
        var v = 0L
        for (i in 0 until 8) {
            v = (v shl 8) or (bytes[offset + i].toLong() and 0xFFL)
        }
        return v
    }

    internal fun buildHdrInfoFromIsoCodes(
        primariesCode: Int,
        transferCode: Int,
        matrixCode: Int,
        hasDolbyVision: Boolean,
        hasMasteringMetadata: Boolean,
        hasColourBox: Boolean,
        bitDepth: Int
    ): HdrInfo {
        val primariesLabel = when (primariesCode) {
            1 -> "BT.709"
            5, 6 -> "BT.601"
            9 -> "BT.2020"
            12 -> "Display P3"
            else -> ""
        }
        val transferLabel = when (transferCode) {
            1 -> "BT.709"
            6, 14, 15 -> "SDR"
            13 -> "sRGB"
            16 -> "PQ"
            18 -> "HLG"
            else -> ""
        }
        val isPq = transferCode == 16
        val isHlg = transferCode == 18
        val isBt2020 = primariesCode == 9 || matrixCode == 9 || matrixCode == 10

        return when {
            hasDolbyVision && isPq -> HdrInfo(
                state = HdrDetectionState.HDR,
                format = "Dolby Vision / HDR10",
                primaries = primariesLabel.ifBlank { "BT.2020" },
                transfer = "PQ"
            )
            hasDolbyVision -> HdrInfo(
                state = HdrDetectionState.HDR,
                format = "Dolby Vision",
                primaries = primariesLabel,
                transfer = transferLabel
            )
            isPq -> HdrInfo(
                state = HdrDetectionState.HDR,
                format = "HDR10",
                primaries = primariesLabel.ifBlank { if (isBt2020) "BT.2020" else "" },
                transfer = "PQ"
            )
            isHlg -> HdrInfo(
                state = HdrDetectionState.HDR,
                format = "HLG",
                primaries = primariesLabel.ifBlank { if (isBt2020) "BT.2020" else "" },
                transfer = "HLG"
            )
            hasMasteringMetadata && isBt2020 -> HdrInfo(
                state = HdrDetectionState.HDR,
                format = "HDR10",
                primaries = "BT.2020",
                transfer = transferLabel
            )
            hasColourBox && transferCode in setOf(1, 4, 5, 6, 7, 8, 13, 14, 15) -> HdrInfo(
                state = HdrDetectionState.SDR,
                format = "SDR",
                primaries = primariesLabel,
                transfer = transferLabel
            )
            !hasColourBox && bitDepth == 8 -> HdrInfo(
                state = HdrDetectionState.SDR,
                format = "SDR"
            )
            else -> HdrInfo(state = HdrDetectionState.UNKNOWN)
        }
    }
}

object VideoStatsFormatter {
    fun formatConnectionSpeed(snapshot: ConnectionSpeedSnapshot, engineFallbackBytesPerSec: Double): String {
        val activeBytesPerSec = if (snapshot.fromLocalStreamServer) {
            snapshot.currentBytesPerSec
        } else {
            engineFallbackBytesPerSec
        }
        return when {
            activeBytesPerSec >= 1_000.0 -> {
                val mbps = (activeBytesPerSec * 8.0) / 1_000_000.0
                val mbPerSec = activeBytesPerSec / 1_000_000.0
                String.format(Locale.US, "%.1f Mbps (%.2f MB/s)", mbps, mbPerSec)
            }
            snapshot.fromLocalStreamServer && snapshot.lastActiveBytesPerSec >= 1_000.0 -> {
                val lastMbps = (snapshot.lastActiveBytesPerSec * 8.0) / 1_000_000.0
                String.format(Locale.US, "Buffered (last %.1f Mbps)", lastMbps)
            }
            else -> "Measuring..."
        }
    }

    fun formatCodec(rawCodec: String, description: String = "", bitDepth: Int = 0): String {
        val combined = "$rawCodec $description".lowercase(Locale.US)
        val friendly = when {
            combined.contains("hevc") || combined.contains("h265") || combined.contains("h.265") -> "HEVC (H.265)"
            combined.contains("avc") || combined.contains("h264") || combined.contains("h.264") -> "H.264 (AVC)"
            combined.contains("av01") || combined.contains("av1") -> "AV1"
            combined.contains("vp90") || combined.contains("vp9") -> "VP9"
            combined.contains("vp80") || combined.contains("vp8") -> "VP8"
            combined.contains("mpeg4") || combined.contains("mp4v") -> "MPEG-4"
            combined.contains("mpeg2") || combined.contains("mp2v") -> "MPEG-2"
            description.isNotBlank() -> description.trim()
            rawCodec.isNotBlank() -> rawCodec.trim().uppercase(Locale.US)
            else -> "Detecting..."
        }
        return if (bitDepth > 0) "$friendly • ${bitDepth}-bit" else friendly
    }

    fun formatFps(sourceFps: Double, renderedFps: Double): String {
        fun cleanFps(value: Double): String {
            val rounded = kotlin.math.round(value)
            return if (abs(value - rounded) < 0.01) {
                String.format(Locale.US, "%.0f fps", rounded)
            } else if (abs(value * 10.0 - kotlin.math.round(value * 10.0)) < 0.05) {
                String.format(Locale.US, "%.1f fps", value)
            } else {
                String.format(Locale.US, "%.3f fps", value)
            }
        }
        return when {
            sourceFps > 0.1 && renderedFps > 0.1 -> "${cleanFps(sourceFps)} (Live ${String.format(Locale.US, "%.1f", renderedFps)})"
            sourceFps > 0.1 -> cleanFps(sourceFps)
            renderedFps > 0.1 -> "${String.format(Locale.US, "%.1f", renderedFps)} fps"
            else -> "Detecting..."
        }
    }

    fun detectBitDepthFromPixelFormat(pixelFormat: String): Int {
        val pf = pixelFormat.lowercase(Locale.US)
        return when {
            pf.isBlank() -> 0
            pf.contains("p16") || pf.contains("16le") || pf.contains("16be") -> 16
            pf.contains("p12") || pf.contains("12le") || pf.contains("12be") -> 12
            pf.contains("p10") || pf.contains("10le") || pf.contains("10be") || pf.contains("p010") || pf.contains("y210") -> 10
            pf.contains("nv12") || pf.contains("yuv420p") || pf.contains("yuv422p") || pf.contains("yuv444p") || pf.contains("bgra") || pf.contains("rgba") -> 8
            else -> 0
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) {
            String.format(Locale.US, "%.2f GB", gb)
        } else {
            val mb = bytes / (1024.0 * 1024.0)
            String.format(Locale.US, "%.0f MB", mb)
        }
    }

    fun buildMpvHdrInfo(
        primaries: String,
        gamma: String,
        colorMatrix: String,
        sigPeak: Double,
        toneMapped: Boolean
    ): HdrInfo {
        val p = primaries.trim().lowercase(Locale.US)
        val g = gamma.trim().lowercase(Locale.US)
        val m = colorMatrix.trim().lowercase(Locale.US)
        val pLabel = when (p) {
            "bt.2020" -> "BT.2020"
            "bt.709" -> "BT.709"
            "dci-p3", "display-p3" -> "Display P3"
            "bt.601-525", "bt.601-625" -> "BT.601"
            else -> p.uppercase(Locale.US)
        }
        val gLabel = when (g) {
            "pq" -> "PQ"
            "hlg" -> "HLG"
            "bt.1886" -> "BT.1886"
            "srgb" -> "sRGB"
            else -> g.uppercase(Locale.US)
        }
        val isDoVi = m.contains("dolby")
        val isPq = g == "pq"
        val isHlg = g == "hlg"
        val isPeakHdr = sigPeak.isFinite() && sigPeak > 1.05

        return when {
            isDoVi && isPq -> HdrInfo(HdrDetectionState.HDR, "Dolby Vision / HDR10", pLabel.ifBlank { "BT.2020" }, "PQ", toneMapped)
            isDoVi -> HdrInfo(HdrDetectionState.HDR, "Dolby Vision", pLabel, gLabel, toneMapped)
            isPq -> HdrInfo(HdrDetectionState.HDR, "HDR10", pLabel, "PQ", toneMapped)
            isHlg -> HdrInfo(HdrDetectionState.HDR, "HLG", pLabel, "HLG", toneMapped)
            isPeakHdr -> HdrInfo(HdrDetectionState.HDR, "HDR", pLabel, gLabel, toneMapped)
            p.isNotBlank() || g.isNotBlank() -> HdrInfo(HdrDetectionState.SDR, "SDR", pLabel, gLabel, false)
            else -> HdrInfo(HdrDetectionState.UNKNOWN)
        }
    }
}
