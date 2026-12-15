package com.clotube.desktop.media

import com.clotube.desktop.auth.DesktopAuthManager
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object LocalStreamServer {
    private var server: HttpServer? = null
    private var workerExecutor: java.util.concurrent.ExecutorService? = null
    private val shutdownHookRegistered = AtomicBoolean(false)
    var serverPort: Int = 0
        private set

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

    private fun openDriveConnection(
        fileId: String,
        token: String,
        rangeHeader: String?,
        requestMethod: String
    ): HttpURLConnection {
        var currentUrl = "https://www.googleapis.com/drive/v3/files/$fileId?alt=media&supportsAllDrives=true&acknowledgeAbuse=true"
        var conn: HttpURLConnection
        var redirectCount = 0

        val effectiveRange = if (!rangeHeader.isNullOrBlank()) rangeHeader else "bytes=0-"
        val effectiveMethod = if (requestMethod.equals("HEAD", ignoreCase = true)) "GET" else requestMethod

        while (true) {
            @Suppress("DEPRECATION")
            conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                this.requestMethod = effectiveMethod
                if (currentUrl.contains("googleapis.com")) {
                    setRequestProperty("Authorization", "Bearer $token")
                }
                setRequestProperty("User-Agent", "Clotube-Windows/1.0")
                setRequestProperty("Range", effectiveRange)
                setRequestProperty("Accept-Encoding", "identity") // Prevent gzip compression from corrupting byte ranges
                connectTimeout = 12000
                readTimeout = 20000
                instanceFollowRedirects = false
            }

            val status = try {
                conn.responseCode
            } catch (e: Exception) {
                try { conn.disconnect() } catch (_: Exception) {}
                throw e
            }
            if (status in listOf(301, 302, 303, 307, 308) && redirectCount < 5) {
                val newLocation = conn.getHeaderField("Location")
                conn.disconnect()
                if (!newLocation.isNullOrBlank()) {
                    currentUrl = newLocation
                    redirectCount++
                    continue
                }
            }
            break
        }
        return conn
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

        var conn: HttpURLConnection? = null
        var currentInput: InputStream? = null
        var output: OutputStream? = null

        try {
            conn = openDriveConnection(fileId, freshToken, clientRange, exchange.requestMethod)
            val responseCode = conn.responseCode

            // Always announce byte-range support to LibVLC
            exchange.responseHeaders.set("Accept-Ranges", "bytes")

            conn.getHeaderField("Content-Range")?.let { cr ->
                exchange.responseHeaders.set("Content-Range", cr)
            }
            conn.getHeaderField("Content-Type")?.let { ct ->
                exchange.responseHeaders.set("Content-Type", ct)
            }

            val contentLength = conn.contentLengthLong

            if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
                exchange.sendResponseHeaders(if (responseCode in 200..299) 200 else responseCode, -1)
                exchange.close()
                conn.disconnect()
                return
            }

            val responseStatus = if (responseCode in 200..299 && !clientRange.isNullOrBlank()) 206 else responseCode
            exchange.sendResponseHeaders(responseStatus, if (contentLength > 0) contentLength else 0)

            output = exchange.responseBody
            currentInput = if (responseCode in 200..299) conn.inputStream else conn.errorStream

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
                    try {
                        output.write(buffer, 0, read)
                        bytesWritten += read
                    } catch (e: java.io.IOException) {
                        // Client closed connection (player switched episodes / closed old stream). Abort immediately.
                        break
                    } catch (_: Exception) {
                        break
                    }
                } else if (read == -2) {
                    // Try to reconnect if network dropped mid-stream
                    try { currentInput?.close() } catch (_: Exception) {}
                    val retryToken = try {
                        DesktopAuthManager.getCredential()?.accessToken?.takeIf { it.isNotBlank() }
                            ?: queryToken
                    } catch (_: Exception) {
                        queryToken
                    }
                    val startOffset = if (!clientRange.isNullOrBlank()) {
                        val start = clientRange.removePrefix("bytes=").substringBefore('-').toLongOrNull() ?: 0L
                        start + bytesWritten
                    } else {
                        bytesWritten
                    }
                    val resumeRange = "bytes=$startOffset-"

                    var reconnected = false
                    for (attempt in 1..20) {
                        if (server == null || Thread.currentThread().isInterrupted) break
                        var retryConn: HttpURLConnection? = null
                        try {
                            Thread.sleep(1500L)
                            retryConn = openDriveConnection(fileId, retryToken, resumeRange, exchange.requestMethod)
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
        } catch (e: java.io.IOException) {
            // Client closed connection (e.g. player switched episodes / closed old stream)
        } catch (e: Exception) {
            // Client closed connection during scrub or network dropped
        } finally {
            try { currentInput?.close() } catch (_: Exception) {}
            try { output?.close() } catch (_: Exception) {}
            try { conn?.disconnect() } catch (_: Exception) {}
            try { exchange.close() } catch (_: Exception) {}
        }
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
