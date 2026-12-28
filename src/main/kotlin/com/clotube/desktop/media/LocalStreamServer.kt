package com.clotube.desktop.media

import com.clotube.desktop.auth.DesktopAuthManager
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object LocalStreamServer {
    data class DriveStreamMetadata(
        val totalSize: Long,
        val contentType: String?
    )

    class DriveRangeInputStream(
        inputStream: InputStream,
        val statusCode: Int,
        val totalSize: Long,
        val contentType: String?,
        private val response: Response
    ) : FilterInputStream(inputStream) {
        private val closed = AtomicBoolean(false)

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try { super.close() } catch (_: Exception) {}
            try { response.close() } catch (_: Exception) {}
        }
    }

    private data class CachedStreamMetadata(
        val fileId: String,
        val totalSize: Long,
        val contentType: String?
    )

    private const val MAX_PROBE_TEE_BYTES = 2L * 1024L * 1024L

    private val driveHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(false)
            .followSslRedirects(false)
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .build()
    }

    /**
     * Exposes the shared OkHttpClient so auxiliary metadata/probe callers can derive
     * timeout-customized clients via `newBuilder()` while sharing one ConnectionPool and Dispatcher.
     */
    fun sharedHttpClient(): OkHttpClient = driveHttpClient

    private var server: HttpServer? = null
    private var workerExecutor: java.util.concurrent.ExecutorService? = null
    private val shutdownHookRegistered = AtomicBoolean(false)
    @Volatile
    private var fanOutBuffer: SharedFanOutBuffer? = null
    @Volatile
    private var lastStreamMetadata: CachedStreamMetadata? = null

    var serverPort: Int = 0
        private set

    /**
     * Attaches an externally owned [SharedFanOutBuffer] so incoming 64 KB Google Drive chunks
     * matching [SharedFanOutBuffer.fileId] are teed off-heap while sharing is active.
     * Immediately seeds known `totalSize`/`contentType` if playback for this file is already open.
     */
    fun attachFanOutBuffer(buffer: SharedFanOutBuffer) {
        if (buffer.isClosed()) return
        val cached = lastStreamMetadata
        if (cached != null && cached.fileId == buffer.fileId &&
            (cached.totalSize > 0L || !cached.contentType.isNullOrBlank())
        ) {
            buffer.updateMetadata(cached.totalSize, cached.contentType)
        }
        fanOutBuffer = buffer
    }

    /**
     * Performs a lightweight `Range: bytes=0-0` metadata probe against Google Drive using a
     * fresh OAuth credential so [LanShareServer] can commit exact HTTP `206` headers before
     * sending any body bytes. Never logs tokens or `fileId`.
     */
    fun probeDriveMetadata(fileId: String, fallbackToken: String = ""): DriveStreamMetadata? {
        if (fileId.isBlank()) return null
        val freshToken = resolveFreshAccessToken(fallbackToken)
        if (freshToken.isBlank()) return null

        return try {
            openDriveResponse(fileId, freshToken, "bytes=0-0", "GET").use { response ->
                val code = response.code
                if (code !in 200..299) {
                    return null
                }
                val contentRangeHeader = response.header("Content-Range")
                val contentTypeHeader = response.header("Content-Type")
                val contentLen = response.body?.contentLength() ?: -1L
                val (_, crTotal) = parseContentRangeBounds(contentRangeHeader)
                val totalSize = when {
                    crTotal > 0L -> crTotal
                    code == 200 && contentLen > 0L -> contentLen
                    else -> -1L
                }
                if (totalSize > 0L || !contentTypeHeader.isNullOrBlank()) {
                    lastStreamMetadata = CachedStreamMetadata(fileId, totalSize, contentTypeHeader)
                }
                DriveStreamMetadata(totalSize = totalSize, contentType = contentTypeHeader)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Opens a direct bounded Google Drive `Range` stream for Watch Together fallback probes
     * (e.g., mid-movie header/footer misses). The returned stream closes its underlying
     * OkHttp [Response] on `close()`. Never logs tokens or `fileId`.
     */
    fun openDriveRangeStream(
        fileId: String,
        startOffset: Long,
        endInclusive: Long,
        fallbackToken: String = ""
    ): DriveRangeInputStream? {
        if (fileId.isBlank() || startOffset < 0L) return null
        val freshToken = resolveFreshAccessToken(fallbackToken)
        if (freshToken.isBlank()) return null

        val rangeHeader = if (endInclusive in startOffset until Long.MAX_VALUE) {
            "bytes=$startOffset-$endInclusive"
        } else {
            "bytes=$startOffset-"
        }

        var response: Response? = null
        return try {
            response = openDriveResponse(fileId, freshToken, rangeHeader, "GET")
            val code = response.code
            if (code !in 200..299) {
                response.close()
                return null
            }
            val contentRangeHeader = response.header("Content-Range")
            val contentTypeHeader = response.header("Content-Type")
            val contentLen = response.body?.contentLength() ?: -1L
            val (crStart, crTotal) = parseContentRangeBounds(contentRangeHeader)
            // Guard against upstream ignoring Range header when a non-zero offset was requested.
            if (startOffset > 0L && ((crStart >= 0L && crStart != startOffset) || code == 200)) {
                response.close()
                return null
            }
            val totalSize = when {
                crTotal > 0L -> crTotal
                code == 200 && contentLen > 0L -> contentLen
                else -> -1L
            }
            if (totalSize > 0L || !contentTypeHeader.isNullOrBlank()) {
                lastStreamMetadata = CachedStreamMetadata(fileId, totalSize, contentTypeHeader)
            }
            val stream = response.body?.byteStream()
            if (stream == null) {
                response.close()
                return null
            }
            val wrapped = DriveRangeInputStream(
                inputStream = stream,
                statusCode = code,
                totalSize = totalSize,
                contentType = contentTypeHeader,
                response = response
            )
            response = null
            wrapped
        } catch (_: Exception) {
            try { response?.close() } catch (_: Exception) {}
            null
        }
    }

    private fun resolveFreshAccessToken(fallbackToken: String): String {
        return try {
            DesktopAuthManager.getCredential()?.accessToken?.takeIf { it.isNotBlank() }
                ?: fallbackToken
        } catch (_: Exception) {
            fallbackToken
        }
    }

    /**
     * Detaches the active fan-out buffer reference without closing it (ownership remains with
     * the share session / caller). When [expected] is non-null, detaches only if it matches.
     */
    fun detachFanOutBuffer(expected: SharedFanOutBuffer? = null) {
        if (expected == null || fanOutBuffer === expected) {
            fanOutBuffer = null
        }
    }

    fun attachedFanOutBuffer(): SharedFanOutBuffer? = fanOutBuffer

    @Synchronized
    fun start(): Int {
        if (server != null) return serverPort
        try {
            val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val executor = Executors.newCachedThreadPool { runnable ->
                Thread(runnable, "LocalStreamServer-Worker").apply {
                    isDaemon = true
                }
            }
            workerExecutor = executor
            s.executor = executor
            s.createContext("/stream") { exchange ->
                handleStream(exchange)
            }
            s.createContext("/proxy") { exchange ->
                handleProxy(exchange)
            }
            s.start()
            server = s
            serverPort = s.address.port
            if (shutdownHookRegistered.compareAndSet(false, true)) {
                try {
                    Runtime.getRuntime().addShutdownHook(
                        Thread({ stop() }, "LocalStreamServer-ShutdownHook")
                    )
                } catch (_: IllegalStateException) {
                    stop()
                    return 0
                }
            }
            println("[LocalStreamServer] Listening on http://127.0.0.1:$serverPort")
            return serverPort
        } catch (e: Exception) {
            workerExecutor?.shutdownNow()
            workerExecutor = null
            System.err.println("[LocalStreamServer] Failed to start: ${e.message}")
            return 0
        }
    }

    @Synchronized
    fun stop() {
        // Detach only; do not close SharedFanOutBuffer because ownership belongs to the share session.
        detachFanOutBuffer()
        try {
            val activeServer = server ?: return
            activeServer.stop(0)
            workerExecutor?.shutdownNow()
            workerExecutor = null
            server = null
            serverPort = 0
            println("[LocalStreamServer] Stopped successfully.")
        } catch (e: Exception) {
            System.err.println("[LocalStreamServer] Error stopping server: ${e.message}")
        }
    }

    fun getStreamUrl(fileId: String, token: String): String {
        val port = start()
        return "http://127.0.0.1:$port/stream?id=$fileId&token=$token"
    }

    fun buildProxyUrl(targetUrl: String, referer: String = ""): String {
        val trimmedUrl = targetUrl.trim()
        if (trimmedUrl.isBlank()) return trimmedUrl
        if (trimmedUrl.startsWith("http://127.0.0.1:", ignoreCase = true) ||
            trimmedUrl.startsWith("http://localhost:", ignoreCase = true)
        ) {
            return trimmedUrl
        }
        val port = if (server != null && serverPort > 0) serverPort else start()
        if (port <= 0) return targetUrl
        val encodedUrl = URLEncoder.encode(trimmedUrl, "UTF-8")
        val encodedRef = URLEncoder.encode(referer.trim(), "UTF-8")
        return "http://127.0.0.1:$port/proxy?url=$encodedUrl&ref=$encodedRef"
    }

    private fun openDriveResponse(
        fileId: String,
        token: String,
        rangeHeader: String?,
        requestMethod: String
    ): Response {
        var currentUrl = "https://www.googleapis.com/drive/v3/files/$fileId?alt=media&supportsAllDrives=true&acknowledgeAbuse=true"
        var redirectCount = 0

        val effectiveRange = if (!rangeHeader.isNullOrBlank()) rangeHeader else "bytes=0-"
        val effectiveMethod = if (requestMethod.equals("HEAD", ignoreCase = true)) "GET" else requestMethod

        while (true) {
            val reqBuilder = Request.Builder()
                .url(currentUrl)
                .method(effectiveMethod, null)
                .header("User-Agent", "Clotube-Windows/1.0")
                .header("Range", effectiveRange)
                .header("Accept-Encoding", "identity") // Prevent gzip compression from corrupting byte ranges
            if (currentUrl.contains("googleapis.com")) {
                reqBuilder.header("Authorization", "Bearer $token")
            }

            val response = driveHttpClient.newCall(reqBuilder.build()).execute()
            val status = response.code
            if (status in listOf(301, 302, 303, 307, 308) && redirectCount < 5) {
                val newLocation = response.header("Location")
                response.close()
                if (!newLocation.isNullOrBlank()) {
                    currentUrl = runCatching { URI(currentUrl).resolve(newLocation).toString() }
                        .getOrDefault(newLocation)
                    redirectCount++
                    continue
                }
            }
            return response
        }
    }

    private fun handleStream(exchange: HttpExchange) {
        val query = exchange.requestURI.query ?: ""
        val params = query.split("&").associate {
            val parts = it.split("=", limit = 2)
            parts[0] to (parts.getOrNull(1) ?: "")
        }
        val fileId = params["id"]
        val queryToken = params["token"] ?: ""

        if (fileId.isNullOrBlank()) {
            exchange.sendResponseHeaders(400, -1)
            exchange.close()
            return
        }

        val freshToken = try {
            DesktopAuthManager.getCredential()?.accessToken?.takeIf { it.isNotBlank() }
                ?: queryToken
        } catch (_: Exception) {
            queryToken
        }
        val clientRange = exchange.requestHeaders.getFirst("Range")

        var activeResponse: Response? = null
        var currentInput: InputStream? = null
        var output: OutputStream? = null

        try {
            activeResponse = openDriveResponse(fileId, freshToken, clientRange, exchange.requestMethod)
            val responseCode = activeResponse.code

            // Always announce byte-range support to media engine
            exchange.responseHeaders.set("Accept-Ranges", "bytes")

            val contentRangeHeader = activeResponse.header("Content-Range")
            contentRangeHeader?.let { cr ->
                exchange.responseHeaders.set("Content-Range", cr)
            }
            val contentTypeHeader = activeResponse.header("Content-Type")
            contentTypeHeader?.let { ct ->
                exchange.responseHeaders.set("Content-Type", ct)
            }

            val contentLength = activeResponse.body?.contentLength() ?: -1L
            val isHeadRequest = exchange.requestMethod.equals("HEAD", ignoreCase = true)

            if (isHeadRequest) {
                exchange.sendResponseHeaders(if (responseCode in 200..299) 200 else responseCode, -1)
                return
            }

            val isValidMediaResponse = responseCode in 200..299
            val (parsedRangeStart, parsedTotalSize) = parseContentRangeBounds(contentRangeHeader)
            val baseStartOffset = when {
                parsedRangeStart >= 0L -> parsedRangeStart
                !clientRange.isNullOrBlank() -> parseSimpleRangeStart(clientRange)
                else -> 0L
            }
            val resolvedTotalSize = when {
                parsedTotalSize > 0L -> parsedTotalSize
                responseCode == 200 && contentLength > 0L -> contentLength
                else -> -1L
            }
            if (isValidMediaResponse && (resolvedTotalSize > 0L || !contentTypeHeader.isNullOrBlank())) {
                lastStreamMetadata = CachedStreamMetadata(fileId, resolvedTotalSize, contentTypeHeader)
            }

            // Fast @Volatile lookup: zero overhead when Watch Party sharing is inactive.
            var teeAligned = isValidMediaResponse && baseStartOffset >= 0L
            var isSideCacheOnlyProbe = false
            var myProducerGen = -1L
            var activeTee: SharedFanOutBuffer? = if (teeAligned) {
                fanOutBuffer?.takeIf { !it.isClosed() && it.fileId == fileId }
            } else {
                null
            }
            if (activeTee != null) {
                activeTee.updateMetadata(resolvedTotalSize, contentTypeHeader)
                isSideCacheOnlyProbe = isSideCacheOnlyRequest(
                    buffer = activeTee,
                    baseStartOffset = baseStartOffset,
                    contentLength = contentLength,
                    totalSize = resolvedTotalSize,
                    hasRangeHeader = !clientRange.isNullOrBlank()
                )
                if (!isSideCacheOnlyProbe) {
                    myProducerGen = activeTee.claimProducerGeneration()
                }
            }

            val responseStatus = if (isValidMediaResponse && !clientRange.isNullOrBlank()) 206 else responseCode
            exchange.sendResponseHeaders(responseStatus, if (contentLength > 0) contentLength else 0)

            output = exchange.responseBody
            currentInput = activeResponse.body?.byteStream()

            val buffer = ByteArray(64 * 1024)
            var bytesWritten = 0L

            while (true) {
                if (contentLength > 0 && bytesWritten >= contentLength) break

                val read = try {
                    currentInput?.read(buffer) ?: -1
                } catch (e: Exception) {
                    -2 // Upstream read error
                }

                if (read == -1) {
                    break
                } else if (read > 0) {
                    val chunkStartOffset = baseStartOffset + bytesWritten
                    // Always flush to the Host's 127.0.0.1 loopback socket FIRST before teeing.
                    try {
                        output.write(buffer, 0, read)
                        bytesWritten += read
                        ConnectionSpeedTracker.recordBytes(fileId, read)
                    } catch (e: java.io.IOException) {
                        // Client closed connection (player switched episodes / closed old stream). Abort immediately.
                        break
                    } catch (_: Exception) {
                        break
                    }

                    // Support attaching Watch Together mid-stream on an already-open Host connection.
                    var tee = activeTee
                    if (tee == null && teeAligned) {
                        val candidate = fanOutBuffer
                        if (candidate != null && !candidate.isClosed() && candidate.fileId == fileId) {
                            candidate.updateMetadata(resolvedTotalSize, contentTypeHeader)
                            isSideCacheOnlyProbe = isSideCacheOnlyRequest(
                                buffer = candidate,
                                baseStartOffset = baseStartOffset,
                                contentLength = contentLength,
                                totalSize = resolvedTotalSize,
                                hasRangeHeader = !clientRange.isNullOrBlank()
                            )
                            if (!isSideCacheOnlyProbe) {
                                myProducerGen = candidate.claimProducerGeneration()
                            }
                            activeTee = candidate
                            tee = candidate
                        }
                    }
                    if (tee != null) {
                        if (tee.isClosed() || fanOutBuffer !== tee) {
                            activeTee = null
                            teeAligned = false
                        } else {
                            try {
                                if (isSideCacheOnlyProbe) {
                                    tee.writeSideCache(chunkStartOffset, buffer, 0, read)
                                } else {
                                    val writeStatus = tee.write(
                                        fileOffset = chunkStartOffset,
                                        data = buffer,
                                        dataOffset = 0,
                                        length = read,
                                        producerGeneration = myProducerGen,
                                        allowBackpressure = false
                                    )
                                    if (writeStatus == SharedFanOutBuffer.WriteStatus.CLOSED ||
                                        writeStatus == SharedFanOutBuffer.WriteStatus.SUPERSEDED
                                    ) {
                                        activeTee = null
                                        teeAligned = false
                                    }
                                }
                            } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                                break
                            } catch (_: Exception) {
                                // Never let tee failures disrupt Host loopback playback.
                                activeTee = null
                                teeAligned = false
                            }
                        }
                    }
                } else if (read == -2) {
                    // Try to reconnect if network dropped mid-stream
                    try { currentInput?.close() } catch (_: Exception) {}
                    try { activeResponse?.close() } catch (_: Exception) {}
                    activeResponse = null
                    currentInput = null
                    val retryToken = resolveFreshAccessToken(queryToken)
                    val resumeStartOffset = if (baseStartOffset >= 0L) baseStartOffset + bytesWritten else bytesWritten
                    val resumeRange = "bytes=$resumeStartOffset-"

                    var reconnected = false
                    for (attempt in 1..20) {
                        if (server == null || Thread.currentThread().isInterrupted) break
                        var retryResp: Response? = null
                        try {
                            Thread.sleep(1500L)
                            retryResp = openDriveResponse(fileId, retryToken, resumeRange, exchange.requestMethod)
                            val retryStatus = retryResp.code
                            if (retryStatus in 200..299) {
                                val (retryStart, _) = parseContentRangeBounds(retryResp.header("Content-Range"))
                                val retryAligned = when {
                                    retryStart >= 0L -> retryStart == resumeStartOffset
                                    retryStatus == 200 -> resumeStartOffset == 0L
                                    else -> true
                                }
                                if (!retryAligned) {
                                    // Avoid corrupting the shared ring window if upstream ignored the resume offset.
                                    teeAligned = false
                                    activeTee = null
                                }
                                val nextInput = retryResp.body?.byteStream()
                                if (nextInput != null) {
                                    currentInput = nextInput
                                    activeResponse = retryResp
                                    retryResp = null
                                    reconnected = true
                                    break
                                }
                            }
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            break
                        } catch (_: Exception) {
                        } finally {
                            try { retryResp?.close() } catch (_: Exception) {}
                        }
                    }
                    if (!reconnected) break
                }
            }
        } catch (e: java.io.IOException) {
            // Client closed connection (e.g. player switched episodes / closed old stream)
        } catch (e: Exception) {
            // Client closed connection during scrub or network dropped
        } finally {
            try { currentInput?.close() } catch (_: Exception) {}
            try { output?.close() } catch (_: Exception) {}
            try { activeResponse?.close() } catch (_: Exception) {}
            try { exchange.close() } catch (_: Exception) {}
        }
    }

    private fun isSideCacheOnlyRequest(
        buffer: SharedFanOutBuffer,
        baseStartOffset: Long,
        contentLength: Long,
        totalSize: Long,
        hasRangeHeader: Boolean
    ): Boolean {
        val headerCap = buffer.headerCacheCapacityBytes.toLong()
        val footerCap = buffer.footerCacheCapacityBytes.toLong()
        val endExclusive = if (contentLength > 0L) baseStartOffset + contentLength else -1L
        val strictlyInHeader = headerCap > 0L && baseStartOffset < headerCap && endExclusive in 1L..headerCap
        val strictlyInFooter = totalSize > 0L && footerCap > 0L && baseStartOffset >= maxOf(0L, totalSize - footerCap)
        val shortBoundedProbe = hasRangeHeader && contentLength in 1L..MAX_PROBE_TEE_BYTES
        return strictlyInHeader || strictlyInFooter || shortBoundedProbe
    }

    private fun parseContentRangeBounds(header: String?): Pair<Long, Long> {
        if (header.isNullOrBlank()) return -1L to -1L
        val trimmed = header.trim()
        if (!trimmed.startsWith("bytes ", ignoreCase = true)) return -1L to -1L
        val body = trimmed.substring(6).trim()
        val slashIdx = body.indexOf('/')
        val rangePart = if (slashIdx >= 0) body.substring(0, slashIdx).trim() else body
        val totalPart = if (slashIdx >= 0) body.substring(slashIdx + 1).trim() else "*"
        val total = if (totalPart == "*") -1L else (totalPart.toLongOrNull() ?: -1L)
        val start = if (rangePart == "*") {
            -1L
        } else {
            rangePart.substringBefore('-').trim().toLongOrNull() ?: -1L
        }
        return start to total
    }

    private fun parseSimpleRangeStart(rangeHeader: String): Long {
        val trimmed = rangeHeader.trim()
        if (!trimmed.startsWith("bytes=", ignoreCase = true)) return -1L
        val spec = trimmed.substring(6).trim()
        if (spec.startsWith("-")) return -1L // Suffix range requires upstream Content-Range
        return spec.substringBefore('-').trim().toLongOrNull() ?: -1L
    }

    private fun parseRawQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        for (pair in rawQuery.split("&")) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val rawKey = if (idx >= 0) pair.substring(0, idx) else pair
            val rawVal = if (idx >= 0) pair.substring(idx + 1) else ""
            val key = runCatching { URLDecoder.decode(rawKey, "UTF-8") }.getOrDefault(rawKey)
            val value = runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrDefault(rawVal)
            result[key] = value
        }
        return result
    }

    private fun openProxyConnection(
        targetUrl: String,
        referer: String,
        rangeHeader: String?,
        requestMethod: String
    ): Pair<HttpURLConnection, String> {
        var currentUrl = targetUrl
        var redirectCount = 0
        val effectiveMethod = if (requestMethod.equals("HEAD", ignoreCase = true)) "HEAD" else "GET"
        val chromeUserAgent =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        while (true) {
            val isGooglevideo = currentUrl.contains("googlevideo.com", ignoreCase = true)
            val isPlaylistUrl = currentUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true) ||
                currentUrl.substringBefore('?').endsWith(".m3u", ignoreCase = true)

            val conn = (URI(currentUrl).toURL().openConnection() as HttpURLConnection).apply {
                this.requestMethod = effectiveMethod
                if (isGooglevideo) {
                    when {
                        currentUrl.contains("c=ANDROID_VR", ignoreCase = true) -> {
                            setRequestProperty(
                                "User-Agent",
                                "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
                            )
                        }
                        currentUrl.contains("c=IOS", ignoreCase = true) -> {
                            setRequestProperty(
                                "User-Agent",
                                "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_1 like Mac OS X)"
                            )
                        }
                        currentUrl.contains("c=ANDROID", ignoreCase = true) -> {
                            setRequestProperty(
                                "User-Agent",
                                "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
                            )
                        }
                        else -> {
                            setRequestProperty("User-Agent", chromeUserAgent)
                            setRequestProperty("Referer", "https://www.youtube.com/")
                            setRequestProperty("Origin", "https://www.youtube.com")
                        }
                    }
                } else {
                    setRequestProperty("User-Agent", chromeUserAgent)
                    if (referer.isNotBlank()) {
                        setRequestProperty("Referer", referer)
                    }
                }
                if (!rangeHeader.isNullOrBlank() && !isPlaylistUrl) {
                    setRequestProperty("Range", rangeHeader)
                }
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Encoding", "identity")
                connectTimeout = 10000
                readTimeout = 20000
                instanceFollowRedirects = false
            }

            val status = try {
                conn.responseCode
            } catch (e: Exception) {
                try { conn.disconnect() } catch (_: Exception) {}
                throw e
            }

            if (status in listOf(301, 302, 303, 307, 308) && redirectCount < 8) {
                val newLocation = conn.getHeaderField("Location")
                conn.disconnect()
                if (!newLocation.isNullOrBlank()) {
                    currentUrl = runCatching { URI(currentUrl).resolve(newLocation).toString() }
                        .getOrDefault(newLocation)
                    redirectCount++
                    continue
                }
            }
            return conn to currentUrl
        }
    }

    private fun rewriteHlsManifest(manifestText: String, baseUrl: String, referer: String): String {
        val baseUri = runCatching { URI(baseUrl) }.getOrNull() ?: return manifestText
        val uriAttrRegex = Regex("""URI="([^"]+)"""")
        return manifestText.lineSequence().joinToString("\n") { line ->
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> line
                trimmed.startsWith("#") -> {
                    uriAttrRegex.replace(line) { match ->
                        val rawUri = match.groupValues[1]
                        val absUri = runCatching { baseUri.resolve(rawUri).toString() }.getOrDefault(rawUri)
                        val proxied = buildProxyUrl(absUri, referer)
                        """URI="$proxied""""
                    }
                }
                else -> {
                    val absUri = runCatching { baseUri.resolve(trimmed).toString() }.getOrDefault(trimmed)
                    buildProxyUrl(absUri, referer)
                }
            }
        }
    }

    private fun handleProxy(exchange: HttpExchange) {
        val params = parseRawQueryParams(exchange.requestURI.rawQuery)
        val targetUrl = params["url"]?.trim().orEmpty()
        val referer = params["ref"]?.trim().orEmpty()

        if (!targetUrl.startsWith("http://", ignoreCase = true) &&
            !targetUrl.startsWith("https://", ignoreCase = true)
        ) {
            exchange.sendResponseHeaders(400, -1)
            exchange.close()
            return
        }

        val clientRange = exchange.requestHeaders.getFirst("Range")
        var conn: HttpURLConnection? = null
        var currentInput: InputStream? = null
        var output: OutputStream? = null

        try {
            val (openedConn, finalUrl) = openProxyConnection(targetUrl, referer, clientRange, exchange.requestMethod)
            conn = openedConn
            val responseCode = conn.responseCode

            if (responseCode !in 200..299) {
                val host = runCatching { URI(finalUrl).host }.getOrNull() ?: "unknown"
                System.err.println("[LocalStreamServer] Proxy HTTP $responseCode for host=$host")
            }

            val acceptRanges = conn.getHeaderField("Accept-Ranges")
            if (!acceptRanges.isNullOrBlank()) {
                exchange.responseHeaders.set("Accept-Ranges", acceptRanges)
            } else if (responseCode in 200..299) {
                exchange.responseHeaders.set("Accept-Ranges", "bytes")
            }
            conn.getHeaderField("Content-Range")?.let { cr ->
                exchange.responseHeaders.set("Content-Range", cr)
            }
            val contentType = conn.getHeaderField("Content-Type")
            if (!contentType.isNullOrBlank()) {
                exchange.responseHeaders.set("Content-Type", contentType)
            }

            if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
                val headStatus = if (responseCode in 200..299) 200 else responseCode
                exchange.sendResponseHeaders(headStatus, -1)
                exchange.close()
                conn.disconnect()
                return
            }

            val isHlsPlaylist = responseCode in 200..299 && (
                (contentType?.contains("mpegurl", ignoreCase = true) == true) ||
                    finalUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true) ||
                    finalUrl.substringBefore('?').endsWith(".m3u", ignoreCase = true)
                )

            if (isHlsPlaylist) {
                val playlistText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val rewritten = rewriteHlsManifest(playlistText, finalUrl, referer)
                val bytes = rewritten.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.set("Content-Type", "application/vnd.apple.mpegurl; charset=utf-8")
                exchange.sendResponseHeaders(responseCode, bytes.size.toLong())
                output = exchange.responseBody
                output.write(bytes)
                output.flush()
                return
            }

            val contentLength = conn.contentLengthLong
            val hasContentRange = !conn.getHeaderField("Content-Range").isNullOrBlank()
            val responseStatus = if (responseCode == 200 && !clientRange.isNullOrBlank() && hasContentRange) {
                206
            } else {
                responseCode
            }
            val bodyLenHeader = if (responseCode in 200..299) {
                if (contentLength > 0L) contentLength else 0L
            } else {
                -1L
            }
            exchange.sendResponseHeaders(responseStatus, bodyLenHeader)
            if (bodyLenHeader < 0L) return

            output = exchange.responseBody
            currentInput = conn.inputStream

            val buffer = ByteArray(64 * 1024)
            var bytesWritten = 0L

            while (true) {
                if (contentLength > 0L && bytesWritten >= contentLength) break

                val read = try {
                    currentInput?.read(buffer) ?: -1
                } catch (_: Exception) {
                    -2
                }

                if (read == -1) {
                    break
                } else if (read > 0) {
                    try {
                        output.write(buffer, 0, read)
                        bytesWritten += read
                    } catch (_: java.io.IOException) {
                        break
                    } catch (_: Exception) {
                        break
                    }
                } else if (read == -2) {
                    try { currentInput?.close() } catch (_: Exception) {}
                    val startOffset = if (!clientRange.isNullOrBlank()) {
                        val start = clientRange.removePrefix("bytes=").substringBefore('-').toLongOrNull() ?: 0L
                        start + bytesWritten
                    } else {
                        bytesWritten
                    }
                    val resumeRange = "bytes=$startOffset-"

                    var reconnected = false
                    for (attempt in 1..5) {
                        if (server == null || Thread.currentThread().isInterrupted) break
                        var retryConn: HttpURLConnection? = null
                        try {
                            Thread.sleep(600L)
                            retryConn = openProxyConnection(finalUrl, referer, resumeRange, "GET").first
                            if (retryConn.responseCode in 200..299) {
                                val nextInput = retryConn.inputStream
                                try { conn?.disconnect() } catch (_: Exception) {}
                                currentInput = nextInput
                                conn = retryConn
                                retryConn = null
                                reconnected = true
                                break
                            }
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            break
                        } catch (_: Exception) {
                        } finally {
                            try { retryConn?.disconnect() } catch (_: Exception) {}
                        }
                    }
                    if (!reconnected) break
                }
            }
        } catch (_: java.io.IOException) {
            // Client closed connection or upstream aborted
        } catch (_: Exception) {
            // Unexpected proxy error
        } finally {
            try { currentInput?.close() } catch (_: Exception) {}
            try { output?.close() } catch (_: Exception) {}
            try { conn?.disconnect() } catch (_: Exception) {}
            try { exchange.close() } catch (_: Exception) {}
        }
    }
}
