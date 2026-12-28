package com.clotube.desktop.media

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Opt-in, token-gated LAN HTTP listener for same-LAN Watch Together streaming.
 *
 * Security & Isolation:
 * - Strictly separate from `LocalStreamServer`'s private `127.0.0.1:0` loopback socket so
 *   Google OAuth tokens and raw Drive `fileId`s are never exposed on the LAN or in logs.
 * - Exposes only `GET`/`HEAD /share/<ephemeralSessionToken>` bound to one active media item.
 * - Validates tokens in constant time and serves exact RFC 9110 single byte-range HTTP `206`
 *   responses directly from [SharedFanOutBuffer].
 */
object LanShareServer {

    enum class InterfaceKind(val priority: Int) {
        ETHERNET(0),
        HOTSPOT(1),
        WIFI(2),
        TAILSCALE(3),
        OTHER(4)
    }

    data class LanInterface(
        val interfaceName: String,
        val displayName: String,
        val address: String,
        val kind: InterfaceKind
    )

    data class ShareSession(
        val bindAddress: String,
        val port: Int,
        val sessionToken: String,
        val shareUrl: String,
        val buffer: SharedFanOutBuffer?,
        val mediaEpoch: Long = 1L
    )

    data class StreamMetadata(
        val totalSize: Long,
        val contentType: String?
    )

    /**
     * Optional callback invoked when a Guest requests a byte range missing from the fan-out
     * buffer (e.g., mid-movie header/footer probes) or when file metadata is not yet known.
     * Return null to keep sharing strictly 1x without upstream fallback.
     */
    fun interface RangeFallbackProvider {
        fun openRange(startOffset: Long, endInclusive: Long): InputStream?
        fun probeMetadata(): StreamMetadata? = null
    }

    sealed class ByteRangeResult {
        data class Full(val start: Long, val endInclusive: Long) : ByteRangeResult()
        data class Partial(val start: Long, val endInclusive: Long) : ByteRangeResult()
        data object UnknownSizeFull : ByteRangeResult()
        data object Unsatisfiable : ByteRangeResult()
    }

    private const val SHARE_ROUTE_PREFIX = "/share/"
    private const val TOKEN_NUM_BYTES = 24 // 192-bit CSPRNG -> 32 URL-safe Base64 chars
    private const val STREAM_CHUNK_BYTES = 64 * 1024
    private const val PRE_HEADER_WAIT_TIMEOUT_MS = 1_500L
    private const val READ_WAIT_TIMEOUT_MS = 2_500L
    private const val MAX_CONSECUTIVE_READ_TIMEOUTS = 2

    private val secureRandom = SecureRandom()
    private val shutdownHookRegistered = AtomicBoolean(false)
    private val consumerSeq = AtomicLong(0L)
    private val mediaEpochCounter = AtomicLong(0L)
    private val activeExchanges = ConcurrentHashMap<HttpExchange, Long>()
    private val metadataProbeAttempted = AtomicBoolean(false)

    @Volatile
    private var server: HttpServer? = null

    @Volatile
    private var workerExecutor: ExecutorService? = null

    @Volatile
    private var activeSession: ShareSession? = null

    @Volatile
    private var activeTokenBytes: ByteArray? = null

    @Volatile
    private var activeFallbackProvider: RangeFallbackProvider? = null

    /**
     * Generates a high-entropy URL-safe session token (192 bits from [SecureRandom]).
     */
    fun generateSessionToken(): String {
        val bytes = ByteArray(TOKEN_NUM_BYTES)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /**
     * Enumerates active non-loopback IPv4 LAN/Hotspot interfaces ordered with Ethernet
     * preferred over Windows Mobile Hotspot and Wi-Fi.
     */
    fun listLanInterfaces(): List<LanInterface> {
        val discovered = ArrayList<LanInterface>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.let { Collections.list(it) }.orEmpty()
        } catch (_: Exception) {
            return emptyList()
        }

        for (nic in interfaces) {
            try {
                if (!nic.isUp || nic.isLoopback || nic.isVirtual) continue
                val combined = "${nic.name} ${nic.displayName}".lowercase()
                if (isExcludedVirtualAdapter(combined)) continue
                val kind = classifyInterface(combined)
                val isTailscaleAdapter = kind == InterfaceKind.TAILSCALE
                for (addr in Collections.list(nic.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val hostAddress = addr.hostAddress ?: continue
                        val allowedAddress = isPrivateLanIpv4(addr) ||
                            (isTailscaleAdapter && isTailscaleCgnatIpv4(addr))
                        if (allowedAddress) {
                            val label = if (isTailscaleAdapter && !nic.displayName.contains("tailscale", ignoreCase = true)) {
                                "Tailscale VPN"
                            } else {
                                nic.displayName
                            }
                            discovered.add(
                                LanInterface(
                                    interfaceName = nic.name,
                                    displayName = label,
                                    address = hostAddress,
                                    kind = kind
                                )
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                continue
            }
        }

        return discovered.sortedWith(
            compareBy<LanInterface> { it.kind.priority }.thenBy { it.displayName.lowercase() }
        )
    }

    fun selectPreferredInterface(): LanInterface? = listLanInterfaces().firstOrNull()

    /**
     * Starts a new isolated LAN share session bound to [bindAddress] (or the preferred LAN
     * interface when null) and backed by [buffer]. Any prior active session is stopped first.
     */
    @Synchronized
    fun startSession(
        buffer: SharedFanOutBuffer,
        bindAddress: String? = null,
        port: Int = 0,
        fallbackProvider: RangeFallbackProvider? = null
    ): ShareSession? {
        stop()

        val resolvedIp = bindAddress?.trim()?.takeIf { it.isNotEmpty() }
            ?: selectPreferredInterface()?.address
            ?: run {
                System.err.println("[LanShareServer] No eligible private IPv4 LAN interface found.")
                return null
            }

        val token = generateSessionToken()
        var createdServer: HttpServer? = null
        var createdExecutor: ExecutorService? = null

        return try {
            val httpServer = HttpServer.create(InetSocketAddress(resolvedIp, port), 0)
            createdServer = httpServer

            val executor = Executors.newCachedThreadPool { runnable ->
                Thread(runnable, "LanShareServer-Worker").apply {
                    isDaemon = true
                }
            }
            createdExecutor = executor
            httpServer.executor = executor
            httpServer.createContext(SHARE_ROUTE_PREFIX) { exchange ->
                handleShareRequest(exchange)
            }
            httpServer.createContext("/") { exchange ->
                sendEmptyResponse(exchange, 404)
            }
            httpServer.start()

            val actualPort = httpServer.address.port
            val shareUrl = "http://$resolvedIp:$actualPort$SHARE_ROUTE_PREFIX$token"
            val epoch = mediaEpochCounter.incrementAndGet()
            val session = ShareSession(
                bindAddress = resolvedIp,
                port = actualPort,
                sessionToken = token,
                shareUrl = shareUrl,
                buffer = buffer,
                mediaEpoch = epoch
            )

            server = httpServer
            workerExecutor = executor
            activeTokenBytes = token.toByteArray(Charsets.UTF_8)
            activeFallbackProvider = fallbackProvider
            activeSession = session
            metadataProbeAttempted.set(false)

            if (shutdownHookRegistered.compareAndSet(false, true)) {
                try {
                    Runtime.getRuntime().addShutdownHook(
                        Thread({ stop() }, "LanShareServer-ShutdownHook")
                    )
                } catch (_: IllegalStateException) {
                    stop()
                    return null
                }
            }

            println("[LanShareServer] Sharing enabled on http://$resolvedIp:$actualPort$SHARE_ROUTE_PREFIX<token>")
            session
        } catch (e: Exception) {
            try { createdServer?.stop(0) } catch (_: Exception) {}
            try { createdExecutor?.shutdownNow() } catch (_: Exception) {}
            System.err.println("[LanShareServer] Failed to start on $resolvedIp:$port: ${e.message}")
            null
        }
    }

    /**
     * Convenience overload that allocates a new RAM-scaled [SharedFanOutBuffer] for [fileId]
     * and binds a fresh token-gated LAN listener to serve it.
     */
    @Synchronized
    fun startSession(
        fileId: String,
        totalSize: Long = -1L,
        contentType: String = "application/octet-stream",
        bindAddress: String? = null,
        strictSync: Boolean = true,
        fallbackProvider: RangeFallbackProvider? = null
    ): ShareSession? {
        val buffer = try {
            SharedFanOutBuffer(
                fileId = fileId,
                initialTotalSize = totalSize,
                initialContentType = contentType,
                strictSync = strictSync
            )
        } catch (e: Exception) {
            System.err.println("[LanShareServer] Failed to allocate fan-out buffer: ${e.message}")
            return null
        }

        val session = startSession(
            buffer = buffer,
            bindAddress = bindAddress,
            port = 0,
            fallbackProvider = fallbackProvider
        )
        if (session == null) {
            buffer.close()
        }
        return session
    }

    fun isActive(): Boolean = server != null && activeSession != null

    fun currentShareUrl(): String? = activeSession?.shareUrl

    fun currentBuffer(): SharedFanOutBuffer? = activeSession?.buffer

    fun currentMediaEpoch(): Long = activeSession?.mediaEpoch ?: 0L

    /**
     * Atomically replaces the active media buffer and Drive fallback provider while keeping
     * the existing LAN HTTP socket, port, bind address, and session token alive.
     *
     * Increments `mediaEpoch` and closes any in-flight HTTP exchanges still reading from the
     * previous epoch so stale byte-range requests can never mix into the new movie/episode.
     */
    @Synchronized
    fun switchSessionMedia(
        newBuffer: SharedFanOutBuffer,
        newFallbackProvider: RangeFallbackProvider? = null
    ): ShareSession? {
        val current = activeSession ?: return null
        if (server == null) return null

        val previousBuffer = current.buffer
        val previousEpoch = current.mediaEpoch
        val nextEpoch = mediaEpochCounter.incrementAndGet()
        val updated = current.copy(
            buffer = newBuffer,
            mediaEpoch = nextEpoch
        )

        activeSession = updated
        activeFallbackProvider = newFallbackProvider
        metadataProbeAttempted.set(false)

        abortExchangesForEpoch(previousEpoch)
        if (previousBuffer != null && previousBuffer !== newBuffer) {
            try { previousBuffer.close() } catch (_: Exception) {}
        }

        println("[LanShareServer] Switched active share media to epoch=$nextEpoch (session preserved)")
        return updated
    }

    /**
     * Places the active share session into idle (lobby) mode without closing the listening
     * socket or invalidating the invite token. Any Guest HTTP probes receive `503` until
     * [switchSessionMedia] installs the next movie or episode buffer.
     */
    @Synchronized
    fun clearSessionMediaForIdle(): ShareSession? {
        val current = activeSession ?: return null
        if (server == null) return null

        val previousBuffer = current.buffer
        val previousEpoch = current.mediaEpoch
        val nextEpoch = mediaEpochCounter.incrementAndGet()
        val updated = current.copy(
            buffer = null,
            mediaEpoch = nextEpoch
        )

        activeSession = updated
        activeFallbackProvider = null
        metadataProbeAttempted.set(false)

        abortExchangesForEpoch(previousEpoch)
        if (previousBuffer != null) {
            try { previousBuffer.close() } catch (_: Exception) {}
        }

        println("[LanShareServer] Share session entered idle mode at epoch=$nextEpoch (listener preserved)")
        return updated
    }

    private fun abortExchangesForEpoch(targetEpoch: Long) {
        val iter = activeExchanges.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value == targetEpoch) {
                try { entry.key.close() } catch (_: Exception) {}
                iter.remove()
            }
        }
    }

    @Synchronized
    fun stop() {
        val previousServer = server
        val previousExecutor = workerExecutor
        val previousBuffer = activeSession?.buffer

        server = null
        workerExecutor = null
        activeSession = null
        activeTokenBytes = null
        activeFallbackProvider = null
        metadataProbeAttempted.set(false)

        // Unblock any HTTP handlers waiting on buffer reads before shutting down the socket pool.
        try { previousBuffer?.close() } catch (_: Exception) {}

        // Force-close active exchanges so stuck sockets terminate promptly.
        for (exchange in activeExchanges.keys) {
            try { exchange.close() } catch (_: Exception) {}
        }
        activeExchanges.clear()

        if (previousServer != null) {
            try { previousServer.stop(0) } catch (_: Exception) {}
            println("[LanShareServer] Stopped successfully.")
        }
        if (previousExecutor != null) {
            try { previousExecutor.shutdownNow() } catch (_: Exception) {}
        }
    }

    /**
     * Parses a single RFC 9110 `Range` header against [totalSize].
     *
     * Exact inclusive/exclusive math is critical for Matroska (`.mkv`) seeking in LibVLC.
     */
    fun parseByteRange(rangeHeader: String?, totalSize: Long): ByteRangeResult {
        if (totalSize <= 0L) {
            return ByteRangeResult.UnknownSizeFull
        }
        if (rangeHeader.isNullOrBlank()) {
            return ByteRangeResult.Full(0L, totalSize - 1L)
        }

        val trimmed = rangeHeader.trim()
        val equalsIdx = trimmed.indexOf('=')
        if (equalsIdx <= 0) {
            return ByteRangeResult.Unsatisfiable
        }
        val unit = trimmed.substring(0, equalsIdx).trim()
        if (!unit.equals("bytes", ignoreCase = true)) {
            return ByteRangeResult.Full(0L, totalSize - 1L)
        }

        val spec = trimmed.substring(equalsIdx + 1).trim()
        if (spec.isEmpty() || spec.contains(',')) {
            return ByteRangeResult.Unsatisfiable
        }
        val dashIdx = spec.indexOf('-')
        if (dashIdx < 0) {
            return ByteRangeResult.Unsatisfiable
        }

        val startStr = spec.substring(0, dashIdx).trim()
        val endStr = spec.substring(dashIdx + 1).trim()

        return if (startStr.isEmpty()) {
            // Suffix range: bytes=-N (last N bytes)
            val suffixLen = endStr.toLongOrNull() ?: return ByteRangeResult.Unsatisfiable
            if (suffixLen <= 0L) return ByteRangeResult.Unsatisfiable
            val start = maxOf(0L, totalSize - suffixLen)
            ByteRangeResult.Partial(start, totalSize - 1L)
        } else {
            val start = startStr.toLongOrNull() ?: return ByteRangeResult.Unsatisfiable
            if (start < 0L || start >= totalSize) return ByteRangeResult.Unsatisfiable
            if (endStr.isEmpty()) {
                // Open-ended range: bytes=start-
                ByteRangeResult.Partial(start, totalSize - 1L)
            } else {
                val requestedEnd = endStr.toLongOrNull() ?: return ByteRangeResult.Unsatisfiable
                if (requestedEnd < start) return ByteRangeResult.Unsatisfiable
                val clampedEnd = minOf(requestedEnd, totalSize - 1L)
                ByteRangeResult.Partial(start, clampedEnd)
            }
        }
    }

    private data class PreparedStream(
        val sourceLabel: String,
        val prefixBytes: ByteArray? = null,
        val prefixLength: Int = 0,
        val fallbackStream: InputStream? = null
    )

    private data class StreamStats(
        var sourceLabel: String = "none",
        var bytesSent: Long = 0L,
        var errorReason: String? = null
    )

    private fun handleShareRequest(exchange: HttpExchange) {
        val initialSession = activeSession
        val requestEpoch = initialSession?.mediaEpoch ?: 0L
        activeExchanges[exchange] = requestEpoch
        val consumerId = "lan-guest-${consumerSeq.incrementAndGet()}"
        val method = exchange.requestMethod.uppercase()
        val rangeHeader = exchange.requestHeaders.getFirst("Range")
        var registeredBuffer: SharedFanOutBuffer? = null
        var preOpenedFallback: InputStream? = null
        var output: OutputStream? = null
        var resolvedTotalSize = -1L
        var sentStatus = 0
        val stats = StreamStats()

        try {
            val session = activeSession
            val expectedToken = activeTokenBytes
            if (session == null || expectedToken == null || server == null) {
                sentStatus = 404
                stats.errorReason = "no-active-session"
                sendEmptyResponse(exchange, 404)
                return
            }

            // Strip any query string (e.g., ?sync=<syncPort> or ?m=<mediaEpoch>) before matching /share/<sessionToken>.
            val rawPath = (exchange.requestURI.rawPath ?: "").substringBefore('?')
            if (!rawPath.startsWith(SHARE_ROUTE_PREFIX)) {
                sentStatus = 404
                stats.errorReason = "invalid-path"
                sendEmptyResponse(exchange, 404)
                return
            }
            val providedToken = rawPath.removePrefix(SHARE_ROUTE_PREFIX)
            if (providedToken.isEmpty() || providedToken.contains('/') || providedToken.contains('?') ||
                !MessageDigest.isEqual(providedToken.toByteArray(Charsets.UTF_8), expectedToken)
            ) {
                sentStatus = 403
                stats.errorReason = "invalid-token"
                sendEmptyResponse(exchange, 403)
                return
            }

            if (method != "GET" && method != "HEAD") {
                exchange.responseHeaders.set("Allow", "GET, HEAD")
                sentStatus = 405
                stats.errorReason = "method-not-allowed"
                sendEmptyResponse(exchange, 405)
                return
            }

            // Reject stale epoch requests cleanly so old movie/episode probes never mix into new media.
            val requestedEpoch = parseQueryParamLong(exchange.requestURI.rawQuery, "m")
            if (requestedEpoch != null && requestedEpoch != session.mediaEpoch) {
                sentStatus = 409
                stats.errorReason = "stale-media-epoch"
                sendEmptyResponse(exchange, 409)
                return
            }

            val buffer = session.buffer
            if (buffer == null) {
                sentStatus = 503
                stats.errorReason = "host-idle"
                sendEmptyResponse(exchange, 503)
                return
            }
            val fallbackProvider = activeFallbackProvider
            resolvedTotalSize = buffer.getTotalSize()
            var contentType = buffer.getContentType()

            // Always resolve file metadata BEFORE committing any HTTP response headers.
            val needsContentTypeProbe = contentType == "application/octet-stream" &&
                metadataProbeAttempted.compareAndSet(false, true)
            if (resolvedTotalSize <= 0L || needsContentTypeProbe) {
                val probed = try {
                    fallbackProvider?.probeMetadata()
                } catch (_: Exception) {
                    null
                }
                if (probed != null && (probed.totalSize > 0L || !probed.contentType.isNullOrBlank())) {
                    buffer.updateMetadata(probed.totalSize, probed.contentType)
                    resolvedTotalSize = buffer.getTotalSize()
                    contentType = buffer.getContentType()
                }
            }

            // Never reply 200 OK + chunked transfer encoding for a Range request or unknown size without bytes.
            if (resolvedTotalSize <= 0L) {
                sentStatus = 503
                stats.errorReason = "metadata-unavailable"
                sendEmptyResponse(exchange, 503)
                return
            }

            val parsedRange = parseByteRange(rangeHeader, resolvedTotalSize)

            exchange.responseHeaders.set("Accept-Ranges", "bytes")
            exchange.responseHeaders.set("Cache-Control", "no-store")
            exchange.responseHeaders.set("X-Content-Type-Options", "nosniff")
            exchange.responseHeaders.set("Content-Type", contentType)

            when (parsedRange) {
                ByteRangeResult.Unsatisfiable -> {
                    exchange.responseHeaders.set("Content-Range", "bytes */$resolvedTotalSize")
                    sentStatus = 416
                    stats.errorReason = "range-unsatisfiable"
                    exchange.sendResponseHeaders(416, -1L)
                    return
                }
                is ByteRangeResult.Partial -> {
                    val length = parsedRange.endInclusive - parsedRange.start + 1L
                    exchange.responseHeaders.set(
                        "Content-Range",
                        "bytes ${parsedRange.start}-${parsedRange.endInclusive}/$resolvedTotalSize"
                    )
                    if (method == "HEAD") {
                        exchange.responseHeaders.set("Content-Length", length.toString())
                        sentStatus = 206
                        stats.sourceLabel = "metadata"
                        exchange.sendResponseHeaders(206, -1L)
                        return
                    }

                    val prepared = prepareRangeSource(
                        buffer = buffer,
                        consumerId = consumerId,
                        startOffset = parsedRange.start,
                        endInclusive = parsedRange.endInclusive,
                        fallbackProvider = fallbackProvider
                    )
                    if (prepared == null) {
                        sentStatus = 503
                        stats.errorReason = "range-unavailable"
                        sendEmptyResponse(exchange, 503)
                        return
                    }
                    preOpenedFallback = prepared.fallbackStream
                    stats.sourceLabel = prepared.sourceLabel
                    sentStatus = 206
                    exchange.sendResponseHeaders(206, length)
                    output = exchange.responseBody
                    registeredBuffer = buffer
                    buffer.registerConsumer(consumerId, parsedRange.start)
                    preOpenedFallback = null
                    streamRange(
                        buffer = buffer,
                        consumerId = consumerId,
                        startOffset = parsedRange.start,
                        endInclusive = parsedRange.endInclusive,
                        output = output,
                        prepared = prepared,
                        fallbackProvider = fallbackProvider,
                        stats = stats
                    )
                }
                is ByteRangeResult.Full -> {
                    val length = parsedRange.endInclusive - parsedRange.start + 1L
                    if (method == "HEAD") {
                        exchange.responseHeaders.set("Content-Length", length.toString())
                        sentStatus = 200
                        stats.sourceLabel = "metadata"
                        exchange.sendResponseHeaders(200, -1L)
                        return
                    }

                    val prepared = prepareRangeSource(
                        buffer = buffer,
                        consumerId = consumerId,
                        startOffset = parsedRange.start,
                        endInclusive = parsedRange.endInclusive,
                        fallbackProvider = fallbackProvider
                    )
                    if (prepared == null) {
                        sentStatus = 503
                        stats.errorReason = "range-unavailable"
                        sendEmptyResponse(exchange, 503)
                        return
                    }
                    preOpenedFallback = prepared.fallbackStream
                    stats.sourceLabel = prepared.sourceLabel
                    sentStatus = 200
                    exchange.sendResponseHeaders(200, length)
                    output = exchange.responseBody
                    registeredBuffer = buffer
                    buffer.registerConsumer(consumerId, parsedRange.start)
                    preOpenedFallback = null
                    streamRange(
                        buffer = buffer,
                        consumerId = consumerId,
                        startOffset = parsedRange.start,
                        endInclusive = parsedRange.endInclusive,
                        output = output,
                        prepared = prepared,
                        fallbackProvider = fallbackProvider,
                        stats = stats
                    )
                }
                ByteRangeResult.UnknownSizeFull -> {
                    sentStatus = 503
                    stats.errorReason = "metadata-unavailable"
                    sendEmptyResponse(exchange, 503)
                    return
                }
            }
        } catch (_: InterruptedException) {
            stats.errorReason = "interrupted"
            Thread.currentThread().interrupt()
        } catch (_: IOException) {
            stats.errorReason = "client-io-closed"
        } catch (e: Exception) {
            stats.errorReason = e.javaClass.simpleName
        } finally {
            try { preOpenedFallback?.close() } catch (_: Exception) {}
            try { registeredBuffer?.unregisterConsumer(consumerId) } catch (_: Exception) {}
            try { output?.close() } catch (_: Exception) {}
            activeExchanges.remove(exchange)
            try { exchange.close() } catch (_: Exception) {}
            val reasonPart = stats.errorReason?.let { " reason=$it" }.orEmpty()
            println(
                "[LanShareServer] $method range=${rangeHeader ?: "none"} source=${stats.sourceLabel} " +
                    "total=$resolvedTotalSize status=$sentStatus bytes=${stats.bytesSent}$reasonPart"
            )
        }
    }

    @Throws(InterruptedException::class)
    private fun prepareRangeSource(
        buffer: SharedFanOutBuffer,
        consumerId: String,
        startOffset: Long,
        endInclusive: Long,
        fallbackProvider: RangeFallbackProvider?
    ): PreparedStream? {
        // 1. Immediate hit in header cache, footer cache, or active ring window.
        val probeCap = minOf(STREAM_CHUNK_BYTES.toLong(), endInclusive - startOffset + 1L).toInt().coerceAtLeast(1)
        val probeBuf = ByteArray(probeCap)
        when (val immediate = buffer.read(consumerId, startOffset, probeBuf, 0, probeCap)) {
            is SharedFanOutBuffer.ReadResult.Data -> {
                return PreparedStream(
                    sourceLabel = immediate.source,
                    prefixBytes = probeBuf,
                    prefixLength = immediate.bytesRead
                )
            }
            SharedFanOutBuffer.ReadResult.EOF -> {
                return PreparedStream(sourceLabel = "eof")
            }
            SharedFanOutBuffer.ReadResult.Closed -> return null
            SharedFanOutBuffer.ReadResult.Evicted,
            SharedFanOutBuffer.ReadResult.AheadOfWindow,
            SharedFanOutBuffer.ReadResult.Timeout -> Unit
        }

        // 2. Miss: prefer direct Drive fallback immediately (especially mid-movie header/footer probes)
        // so paused Hosts never stall Guest probes.
        val openedFallback = try {
            fallbackProvider?.openRange(startOffset, endInclusive)
        } catch (_: Exception) {
            null
        }
        if (openedFallback != null) {
            return PreparedStream(sourceLabel = "fallback", fallbackStream = openedFallback)
        }

        // 3. Strict 1x mode with no fallback: bounded short wait before committing HTTP headers.
        return when (val waited = buffer.readBlocking(
            consumerId = consumerId,
            fileOffset = startOffset,
            dst = probeBuf,
            dstOffset = 0,
            maxLen = probeCap,
            timeoutMs = PRE_HEADER_WAIT_TIMEOUT_MS
        )) {
            is SharedFanOutBuffer.ReadResult.Data -> PreparedStream(
                sourceLabel = waited.source,
                prefixBytes = probeBuf,
                prefixLength = waited.bytesRead
            )
            SharedFanOutBuffer.ReadResult.EOF -> PreparedStream(sourceLabel = "eof")
            else -> null
        }
    }

    @Throws(InterruptedException::class, IOException::class)
    private fun streamRange(
        buffer: SharedFanOutBuffer,
        consumerId: String,
        startOffset: Long,
        endInclusive: Long,
        output: OutputStream,
        prepared: PreparedStream,
        fallbackProvider: RangeFallbackProvider?,
        stats: StreamStats
    ) {
        val chunk = ByteArray(STREAM_CHUNK_BYTES)
        var currentOffset = startOffset
        var consecutiveTimeouts = 0
        var activeFallback: InputStream? = prepared.fallbackStream

        try {
            if (prepared.prefixBytes != null && prepared.prefixLength > 0) {
                output.write(prepared.prefixBytes, 0, prepared.prefixLength)
                currentOffset += prepared.prefixLength.toLong()
                stats.bytesSent += prepared.prefixLength.toLong()
            }

            while (server != null && !Thread.currentThread().isInterrupted && currentOffset <= endInclusive) {
                val remaining = if (endInclusive == Long.MAX_VALUE) {
                    STREAM_CHUNK_BYTES
                } else {
                    minOf(STREAM_CHUNK_BYTES.toLong(), endInclusive - currentOffset + 1L).toInt()
                }
                if (remaining <= 0) break

                val fallback = activeFallback
                if (fallback != null) {
                    val read = fallback.read(chunk, 0, remaining)
                    if (read == -1) break
                    if (read > 0) {
                        // Cache header/footer slices fetched via fallback so repeat Guest probes hit RAM.
                        buffer.writeSideCache(currentOffset, chunk, 0, read)
                        output.write(chunk, 0, read)
                        currentOffset += read.toLong()
                        stats.bytesSent += read.toLong()
                    }
                    continue
                }

                when (val result = buffer.readBlocking(
                    consumerId = consumerId,
                    fileOffset = currentOffset,
                    dst = chunk,
                    dstOffset = 0,
                    maxLen = remaining,
                    timeoutMs = READ_WAIT_TIMEOUT_MS
                )) {
                    is SharedFanOutBuffer.ReadResult.Data -> {
                        consecutiveTimeouts = 0
                        if (stats.sourceLabel == "none") stats.sourceLabel = result.source
                        if (result.bytesRead > 0) {
                            output.write(chunk, 0, result.bytesRead)
                            currentOffset += result.bytesRead.toLong()
                            stats.bytesSent += result.bytesRead.toLong()
                        }
                    }
                    SharedFanOutBuffer.ReadResult.EOF,
                    SharedFanOutBuffer.ReadResult.Closed -> break
                    SharedFanOutBuffer.ReadResult.Evicted,
                    SharedFanOutBuffer.ReadResult.Timeout,
                    SharedFanOutBuffer.ReadResult.AheadOfWindow -> {
                        val opened = try {
                            fallbackProvider?.openRange(currentOffset, endInclusive)
                        } catch (_: Exception) {
                            null
                        }
                        if (opened != null) {
                            stats.sourceLabel = "fallback"
                            activeFallback = opened
                            consecutiveTimeouts = 0
                        } else {
                            consecutiveTimeouts++
                            if (result == SharedFanOutBuffer.ReadResult.Evicted ||
                                consecutiveTimeouts >= MAX_CONSECUTIVE_READ_TIMEOUTS
                            ) {
                                stats.errorReason = "buffer-miss"
                                break
                            }
                        }
                    }
                }
            }
        } finally {
            try { activeFallback?.close() } catch (_: Exception) {}
        }
    }

    private fun parseQueryParamLong(rawQuery: String?, key: String): Long? {
        if (rawQuery.isNullOrEmpty()) return null
        for (pair in rawQuery.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            if (pair.substring(0, idx) == key) {
                return pair.substring(idx + 1).toLongOrNull()
            }
        }
        return null
    }

    private fun sendEmptyResponse(exchange: HttpExchange, statusCode: Int) {
        try {
            exchange.responseHeaders.set("Cache-Control", "no-store")
            exchange.responseHeaders.set("X-Content-Type-Options", "nosniff")
            exchange.sendResponseHeaders(statusCode, -1L)
        } catch (_: IOException) {
        }
    }

    private fun isExcludedVirtualAdapter(combinedLower: String): Boolean {
        return combinedLower.contains("vethernet") ||
            combinedLower.contains("hyper-v") ||
            combinedLower.contains("vmware") ||
            combinedLower.contains("virtualbox") ||
            combinedLower.contains("vbox") ||
            combinedLower.contains("docker") ||
            combinedLower.contains("wsl") ||
            combinedLower.contains("npcap") ||
            combinedLower.contains("bluetooth") ||
            combinedLower.contains("loopback") ||
            combinedLower.contains("teredo") ||
            combinedLower.contains("isatap")
    }

    private fun classifyInterface(combinedLower: String): InterfaceKind {
        return when {
            combinedLower.contains("tailscale") -> InterfaceKind.TAILSCALE
            combinedLower.contains("local area connection*") ||
                combinedLower.contains("wi-fi direct") ||
                combinedLower.contains("hosted network") ||
                combinedLower.contains("hotspot") -> InterfaceKind.HOTSPOT
            combinedLower.contains("wlan") ||
                combinedLower.contains("wi-fi") ||
                combinedLower.contains("wifi") ||
                combinedLower.contains("wireless") ||
                combinedLower.contains("802.11") -> InterfaceKind.WIFI
            combinedLower.contains("ethernet") ||
                combinedLower.contains("eth") ||
                combinedLower.contains("en0") ||
                combinedLower.contains("en1") ||
                combinedLower.contains("lan") -> InterfaceKind.ETHERNET
            else -> InterfaceKind.OTHER
        }
    }

    private fun isPrivateLanIpv4(addr: Inet4Address): Boolean {
        val b = addr.address
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        return b0 == 10 ||
            (b0 == 172 && b1 in 16..31) ||
            (b0 == 192 && b1 == 168)
    }

    private fun isTailscaleCgnatIpv4(addr: Inet4Address): Boolean {
        val b = addr.address
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        return b0 == 100 && b1 in 64..127
    }
}
