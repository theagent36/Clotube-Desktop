package com.clotube.desktop.data

import com.clotube.desktop.media.LocalStreamServer
import com.google.gson.GsonBuilder
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

object DesktopTmdbKeyManager {
    const val PRIMARY_TMDB_HOST = "https://api.tmdb.org"
    const val FALLBACK_TMDB_HOST = "https://api.themoviedb.org"

    private const val PREFS_FILE_NAME = "clotube_tmdb_prefs.json"
    private const val DEFAULT_CONNECT_TIMEOUT_MS = 5_000L
    private const val DEFAULT_READ_TIMEOUT_MS = 6_000L
    private const val DEFAULT_CALL_TIMEOUT_MS = 10_000L
    private const val CONFIGURATION_ENDPOINT = "/3/configuration"

    data class TmdbTestResult(
        val isSuccess: Boolean,
        val authMode: String,
        val message: String,
        val statusCode: Int?
    )

    private data class TmdbPrefsPayload(
        val tmdbCredential: String = "",
        val dontAskPopup: Boolean = false
    )

    private data class TmdbErrorPayload(
        @SerializedName("status_code")
        val statusCode: Int? = null,
        @SerializedName("status_message")
        val statusMessage: String? = null
    )

    private data class TmdbParsedError(
        val statusCode: Int?,
        val statusMessage: String?
    )

    private sealed class AttemptOutcome {
        data class Success(val body: String) : AttemptOutcome()
        data class Unauthorized(val error: TmdbParsedError) : AttemptOutcome()
        data class ClientError(val statusCode: Int) : AttemptOutcome()
        data class RetryableHttpError(val statusCode: Int) : AttemptOutcome()
        data class NetworkFailure(val exception: IOException) : AttemptOutcome()
        data class UnexpectedFailure(val exceptionClassName: String) : AttemptOutcome()
    }

    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val stateLock = Any()
    private val fileLock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bearerPrefixRegex = Regex("(?i)^bearer\\s+")
    private val cacheInvalidators = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    private var initialized = false

    private val _credentialState = MutableStateFlow("")
    val credentialState: StateFlow<String> = _credentialState.asStateFlow()

    private val _dontAskState = MutableStateFlow(false)
    val dontAskState: StateFlow<Boolean> = _dontAskState.asStateFlow()

    private val _authErrorState = MutableStateFlow<String?>(null)
    val authErrorState: StateFlow<String?> = _authErrorState.asStateFlow()

    private val _credentialRevision = MutableStateFlow(0)
    val credentialRevision: StateFlow<Int> = _credentialRevision.asStateFlow()

    @Volatile
    var lastAuthErrorCode: Int? = null
        private set

    /**
     * Device-local path strictly under `%APPDATA%\Clotube\` (fallback `~/.clotube/`),
     * outside `profiles/<email>/` and never synced to Google Drive.
     */
    private val prefsFile: File by lazy {
        val rootDir = DesktopProfileManager.appDataRoot
        if (!rootDir.exists()) {
            rootDir.mkdirs()
        }
        File(rootDir, PREFS_FILE_NAME)
    }

    private val baseHttpClient: OkHttpClient by lazy {
        LocalStreamServer.sharedHttpClient().newBuilder()
            .connectTimeout(DEFAULT_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(DEFAULT_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(DEFAULT_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    fun registerCacheInvalidator(listener: () -> Unit) {
        cacheInvalidators.addIfAbsent(listener)
    }

    fun init() {
        if (initialized) return
        synchronized(stateLock) {
            if (initialized) return
            loadFromDiskLocked()
            initialized = true
        }
    }

    private fun ensureLoaded() {
        if (!initialized) {
            init()
        }
    }

    fun sanitizeCredential(raw: String): String {
        var cleaned = raw.trim()
        while (bearerPrefixRegex.containsMatchIn(cleaned)) {
            cleaned = cleaned.replaceFirst(bearerPrefixRegex, "").trim()
        }
        return cleaned
    }

    fun isBearerToken(cred: String): Boolean {
        return cred.contains('.') || cred.length > 40
    }

    fun hasAnyKey(): Boolean {
        ensureLoaded()
        return _credentialState.value.isNotBlank()
    }

    fun hasValidConfiguredKey(): Boolean {
        ensureLoaded()
        return _credentialState.value.isNotBlank() && _authErrorState.value == null
    }

    fun saveCredential(raw: String) {
        ensureLoaded()
        val sanitized = sanitizeCredential(raw)
        synchronized(stateLock) {
            _credentialState.value = sanitized
            _authErrorState.value = null
            lastAuthErrorCode = null
            if (sanitized.isNotBlank()) {
                _dontAskState.value = false
            }
        }
        schedulePersist()
        notifyCacheInvalidators()
        _credentialRevision.update { it + 1 }
    }

    fun clearCredential() {
        ensureLoaded()
        synchronized(stateLock) {
            _credentialState.value = ""
            _authErrorState.value = null
            lastAuthErrorCode = null
        }
        schedulePersist()
        notifyCacheInvalidators()
        _credentialRevision.update { it + 1 }
    }

    fun setDontAskAgain(dontAsk: Boolean) {
        ensureLoaded()
        synchronized(stateLock) {
            _dontAskState.value = dontAsk
        }
        schedulePersist()
    }

    fun reportAuthError(code: Int?, message: String?) {
        val activeCred = _credentialState.value
        lastAuthErrorCode = code
        _authErrorState.value = formatAuthErrorMessage(code, message, activeCred)
    }

    fun clearAuthError() {
        lastAuthErrorCode = null
        _authErrorState.value = null
    }

    fun buildTmdbRequest(
        baseHost: String,
        pathAndQuery: String,
        overrideCredential: String? = null
    ): Pair<String, Map<String, String>>? {
        ensureLoaded()
        val cred = if (overrideCredential != null) {
            sanitizeCredential(overrideCredential)
        } else {
            _credentialState.value
        }
        if (cred.isBlank()) return null

        val normalizedHost = baseHost.trim().trimEnd('/')
        val trimmedPathAndQuery = pathAndQuery.trim()
        val queryStart = trimmedPathAndQuery.indexOf('?')
        val rawPath = if (queryStart >= 0) {
            trimmedPathAndQuery.substring(0, queryStart)
        } else {
            trimmedPathAndQuery
        }
        val rawQuery = if (queryStart >= 0) {
            trimmedPathAndQuery.substring(queryStart + 1)
        } else {
            ""
        }

        val normalizedPath = if (rawPath.startsWith('/')) rawPath else "/$rawPath"
        val filteredParams = rawQuery
            .split('&')
            .filter { segment ->
                if (segment.isBlank()) return@filter false
                val key = segment.substringBefore('=')
                !key.equals("api_key", ignoreCase = true)
            }
            .toMutableList()

        return if (isBearerToken(cred)) {
            val queryString = filteredParams.joinToString("&")
            val fullUrl = if (queryString.isNotEmpty()) {
                "$normalizedHost$normalizedPath?$queryString"
            } else {
                "$normalizedHost$normalizedPath"
            }
            fullUrl to mapOf(
                "Authorization" to "Bearer $cred",
                "Accept" to "application/json"
            )
        } else {
            val encodedKey = URLEncoder.encode(cred, StandardCharsets.UTF_8.name())
            filteredParams.add("api_key=$encodedKey")
            val queryString = filteredParams.joinToString("&")
            val fullUrl = "$normalizedHost$normalizedPath?$queryString"
            fullUrl to mapOf("Accept" to "application/json")
        }
    }

    fun executeTmdbGet(pathAndQuery: String, readTimeoutMs: Long = DEFAULT_READ_TIMEOUT_MS): String? {
        ensureLoaded()
        val activeCred = _credentialState.value
        if (activeCred.isBlank()) return null

        val sanitizedPath = sanitizeLogPath(pathAndQuery)
        val client = clientForReadTimeout(readTimeoutMs)

        val primaryRequest = buildTmdbRequest(
            baseHost = PRIMARY_TMDB_HOST,
            pathAndQuery = pathAndQuery,
            overrideCredential = activeCred
        ) ?: return null

        return when (val primaryOutcome = executeSingleGet(client, primaryRequest.first, primaryRequest.second)) {
            is AttemptOutcome.Success -> {
                clearAuthError()
                primaryOutcome.body
            }
            is AttemptOutcome.Unauthorized -> {
                reportAuthError(primaryOutcome.error.statusCode, primaryOutcome.error.statusMessage)
                System.err.println(
                    "[TMDB] HTTP 401 on path=$sanitizedPath code=${primaryOutcome.error.statusCode}"
                )
                null
            }
            is AttemptOutcome.ClientError -> {
                System.err.println("[TMDB] HTTP ${primaryOutcome.statusCode} on path=$sanitizedPath")
                null
            }
            is AttemptOutcome.RetryableHttpError -> {
                System.err.println(
                    "[TMDB] HTTP ${primaryOutcome.statusCode} on path=$sanitizedPath host=primary; retrying fallback"
                )
                executeFallbackGet(client, pathAndQuery, sanitizedPath, activeCred)
            }
            is AttemptOutcome.NetworkFailure -> {
                System.err.println(
                    "[TMDB] Network error (${primaryOutcome.exception.javaClass.simpleName}) on path=$sanitizedPath host=primary; retrying fallback"
                )
                executeFallbackGet(client, pathAndQuery, sanitizedPath, activeCred)
            }
            is AttemptOutcome.UnexpectedFailure -> {
                System.err.println(
                    "[TMDB] Request error (${primaryOutcome.exceptionClassName}) on path=$sanitizedPath"
                )
                null
            }
        }
    }

    suspend fun testCredential(raw: String): TmdbTestResult = withContext(Dispatchers.IO) {
        ensureLoaded()
        val sanitized = sanitizeCredential(raw)
        if (sanitized.isBlank()) {
            return@withContext TmdbTestResult(
                isSuccess = false,
                authMode = "None",
                message = "Enter a TMDB v3 API Key or v4 Bearer Token first.",
                statusCode = null
            )
        }

        val authMode = if (isBearerToken(sanitized)) "v4" else "v3"
        val isTestingSaved = sanitized == _credentialState.value
        val client = clientForReadTimeout(DEFAULT_READ_TIMEOUT_MS)

        val primaryRequest = buildTmdbRequest(
            baseHost = PRIMARY_TMDB_HOST,
            pathAndQuery = CONFIGURATION_ENDPOINT,
            overrideCredential = sanitized
        ) ?: return@withContext TmdbTestResult(
            isSuccess = false,
            authMode = authMode,
            message = "Enter a TMDB v3 API Key or v4 Bearer Token first.",
            statusCode = null
        )

        val primaryOutcome = executeSingleGet(client, primaryRequest.first, primaryRequest.second)
        val finalOutcome = when (primaryOutcome) {
            is AttemptOutcome.RetryableHttpError -> {
                System.err.println(
                    "[TMDB] testCredential HTTP ${primaryOutcome.statusCode} on path=$CONFIGURATION_ENDPOINT host=primary; retrying fallback"
                )
                val fallbackRequest = buildTmdbRequest(
                    baseHost = FALLBACK_TMDB_HOST,
                    pathAndQuery = CONFIGURATION_ENDPOINT,
                    overrideCredential = sanitized
                )
                if (fallbackRequest != null) {
                    executeSingleGet(client, fallbackRequest.first, fallbackRequest.second)
                } else {
                    primaryOutcome
                }
            }
            is AttemptOutcome.NetworkFailure -> {
                System.err.println(
                    "[TMDB] testCredential network error (${primaryOutcome.exception.javaClass.simpleName}) on path=$CONFIGURATION_ENDPOINT host=primary; retrying fallback"
                )
                val fallbackRequest = buildTmdbRequest(
                    baseHost = FALLBACK_TMDB_HOST,
                    pathAndQuery = CONFIGURATION_ENDPOINT,
                    overrideCredential = sanitized
                )
                if (fallbackRequest != null) {
                    executeSingleGet(client, fallbackRequest.first, fallbackRequest.second)
                } else {
                    primaryOutcome
                }
            }
            else -> primaryOutcome
        }

        when (finalOutcome) {
            is AttemptOutcome.Success -> {
                if (isTestingSaved) {
                    clearAuthError()
                }
                TmdbTestResult(
                    isSuccess = true,
                    authMode = authMode,
                    message = if (authMode == "v4") {
                        "Connected via TMDB v4 Bearer Token"
                    } else {
                        "Connected via TMDB v3 API Key"
                    },
                    statusCode = 200
                )
            }
            is AttemptOutcome.Unauthorized -> {
                val msg = formatAuthErrorMessage(
                    code = finalOutcome.error.statusCode,
                    message = finalOutcome.error.statusMessage,
                    credentialToRedact = sanitized
                )
                if (isTestingSaved) {
                    reportAuthError(finalOutcome.error.statusCode, finalOutcome.error.statusMessage)
                }
                System.err.println(
                    "[TMDB] testCredential HTTP 401 on path=$CONFIGURATION_ENDPOINT mode=$authMode code=${finalOutcome.error.statusCode}"
                )
                TmdbTestResult(
                    isSuccess = false,
                    authMode = authMode,
                    message = msg,
                    statusCode = 401
                )
            }
            is AttemptOutcome.ClientError -> {
                System.err.println(
                    "[TMDB] testCredential HTTP ${finalOutcome.statusCode} on path=$CONFIGURATION_ENDPOINT mode=$authMode"
                )
                TmdbTestResult(
                    isSuccess = false,
                    authMode = authMode,
                    message = "TMDB returned HTTP ${finalOutcome.statusCode} for this credential.",
                    statusCode = finalOutcome.statusCode
                )
            }
            is AttemptOutcome.RetryableHttpError -> {
                System.err.println(
                    "[TMDB] testCredential HTTP ${finalOutcome.statusCode} on path=$CONFIGURATION_ENDPOINT mode=$authMode host=fallback"
                )
                TmdbTestResult(
                    isSuccess = false,
                    authMode = authMode,
                    message = "TMDB service unavailable (HTTP ${finalOutcome.statusCode}). Please try again shortly.",
                    statusCode = finalOutcome.statusCode
                )
            }
            is AttemptOutcome.NetworkFailure -> {
                val isTimeout = finalOutcome.exception is SocketTimeoutException ||
                    finalOutcome.exception is InterruptedIOException
                System.err.println(
                    "[TMDB] testCredential network error (${finalOutcome.exception.javaClass.simpleName}) on path=$CONFIGURATION_ENDPOINT mode=$authMode"
                )
                TmdbTestResult(
                    isSuccess = false,
                    authMode = authMode,
                    message = if (isTimeout) {
                        "Connection to TMDB timed out. Check your network and try again."
                    } else {
                        "Could not reach TMDB. Check your internet connection and try again."
                    },
                    statusCode = null
                )
            }
            is AttemptOutcome.UnexpectedFailure -> {
                System.err.println(
                    "[TMDB] testCredential error (${finalOutcome.exceptionClassName}) on path=$CONFIGURATION_ENDPOINT mode=$authMode"
                )
                TmdbTestResult(
                    isSuccess = false,
                    authMode = authMode,
                    message = "Failed to verify TMDB credential (${finalOutcome.exceptionClassName}).",
                    statusCode = null
                )
            }
        }
    }

    private fun executeFallbackGet(
        client: OkHttpClient,
        pathAndQuery: String,
        sanitizedPath: String,
        activeCred: String
    ): String? {
        val fallbackRequest = buildTmdbRequest(
            baseHost = FALLBACK_TMDB_HOST,
            pathAndQuery = pathAndQuery,
            overrideCredential = activeCred
        ) ?: return null

        return when (val outcome = executeSingleGet(client, fallbackRequest.first, fallbackRequest.second)) {
            is AttemptOutcome.Success -> {
                clearAuthError()
                outcome.body
            }
            is AttemptOutcome.Unauthorized -> {
                reportAuthError(outcome.error.statusCode, outcome.error.statusMessage)
                System.err.println(
                    "[TMDB] HTTP 401 on path=$sanitizedPath host=fallback code=${outcome.error.statusCode}"
                )
                null
            }
            is AttemptOutcome.ClientError -> {
                System.err.println("[TMDB] HTTP ${outcome.statusCode} on path=$sanitizedPath host=fallback")
                null
            }
            is AttemptOutcome.RetryableHttpError -> {
                System.err.println("[TMDB] HTTP ${outcome.statusCode} on path=$sanitizedPath host=fallback")
                null
            }
            is AttemptOutcome.NetworkFailure -> {
                System.err.println(
                    "[TMDB] Network error (${outcome.exception.javaClass.simpleName}) on path=$sanitizedPath host=fallback"
                )
                null
            }
            is AttemptOutcome.UnexpectedFailure -> {
                System.err.println(
                    "[TMDB] Request error (${outcome.exceptionClassName}) on path=$sanitizedPath host=fallback"
                )
                null
            }
        }
    }

    private fun executeSingleGet(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String>
    ): AttemptOutcome {
        return try {
            val builder = Request.Builder().url(url).get()
            for ((name, value) in headers) {
                builder.header(name, value)
            }
            client.newCall(builder.build()).execute().use { response ->
                val code = response.code
                when {
                    code == 200 -> {
                        val body = response.body?.string().orEmpty()
                        AttemptOutcome.Success(body)
                    }
                    code == 401 -> {
                        val errorBody = try {
                            response.body?.string()
                        } catch (_: IOException) {
                            null
                        }
                        AttemptOutcome.Unauthorized(parseTmdbError(errorBody))
                    }
                    code == 400 || code == 403 || code == 404 -> {
                        AttemptOutcome.ClientError(code)
                    }
                    code == 429 || code in 500..599 -> {
                        AttemptOutcome.RetryableHttpError(code)
                    }
                    else -> {
                        AttemptOutcome.ClientError(code)
                    }
                }
            }
        } catch (e: IOException) {
            AttemptOutcome.NetworkFailure(e)
        } catch (e: Exception) {
            AttemptOutcome.UnexpectedFailure(e.javaClass.simpleName)
        }
    }

    private fun clientForReadTimeout(readTimeoutMs: Long): OkHttpClient {
        val clampedReadMs = readTimeoutMs.coerceAtLeast(1_000L)
        return if (clampedReadMs == DEFAULT_READ_TIMEOUT_MS) {
            baseHttpClient
        } else {
            val callTimeoutMs = (clampedReadMs + 4_000L).coerceAtLeast(DEFAULT_CALL_TIMEOUT_MS)
            baseHttpClient.newBuilder()
                .readTimeout(clampedReadMs, TimeUnit.MILLISECONDS)
                .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
                .build()
        }
    }

    private fun parseTmdbError(body: String?): TmdbParsedError {
        if (body.isNullOrBlank()) return TmdbParsedError(null, null)
        return try {
            val payload = gson.fromJson(body, TmdbErrorPayload::class.java)
            TmdbParsedError(
                statusCode = payload?.statusCode,
                statusMessage = payload?.statusMessage?.trim()?.ifBlank { null }
            )
        } catch (_: Exception) {
            TmdbParsedError(null, null)
        }
    }

    private fun formatAuthErrorMessage(
        code: Int?,
        message: String?,
        credentialToRedact: String
    ): String {
        return when (code) {
            7 -> "Invalid API key or wrong auth format — check for typos or extra spaces."
            32 -> "TMDB email not verified yet. Verify your email on themoviedb.org first."
            3 -> "Authentication failed — malformed credential."
            else -> {
                val cleaned = message
                    ?.replace(Regex("[\\r\\n]+"), " ")
                    ?.trim()
                    ?.let { text ->
                        if (credentialToRedact.isNotBlank()) {
                            text.replace(credentialToRedact, "[REDACTED]")
                        } else {
                            text
                        }
                    }
                    ?.ifBlank { null }
                cleaned ?: "TMDB rejected this credential (HTTP 401)."
            }
        }
    }

    private fun sanitizeLogPath(pathAndQuery: String): String {
        val trimmed = pathAndQuery.trim()
        val pathOnly = trimmed.substringBefore('?')
        return if (pathOnly.isBlank()) "/" else pathOnly
    }

    private fun notifyCacheInvalidators() {
        for (listener in cacheInvalidators) {
            try {
                listener()
            } catch (e: Exception) {
                System.err.println("[TMDB] Cache invalidator error (${e.javaClass.simpleName})")
            }
        }
    }

    private fun loadFromDiskLocked() {
        synchronized(fileLock) {
            try {
                val target = prefsFile
                if (!target.exists() || target.length() == 0L) {
                    return
                }
                val rawJson = target.readText(StandardCharsets.UTF_8)
                val parsed = gson.fromJson(rawJson, TmdbPrefsPayload::class.java) ?: return
                _credentialState.value = sanitizeCredential(parsed.tmdbCredential)
                _dontAskState.value = parsed.dontAskPopup
            } catch (e: Exception) {
                System.err.println(
                    "[TMDB] Failed to load prefs (${e.javaClass.simpleName}); using defaults."
                )
            }
        }
    }

    private fun schedulePersist() {
        ioScope.launch {
            persistLatestAtomically()
        }
    }

    private fun persistLatestAtomically() {
        val payload = synchronized(stateLock) {
            TmdbPrefsPayload(
                tmdbCredential = _credentialState.value,
                dontAskPopup = _dontAskState.value
            )
        }
        synchronized(fileLock) {
            val target = prefsFile
            val parent = target.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val tmpFile = File(parent, "${target.name}.tmp")
            try {
                val bytes = gson.toJson(payload).toByteArray(StandardCharsets.UTF_8)
                FileOutputStream(tmpFile).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                    try {
                        fos.fd.sync()
                    } catch (_: Exception) {
                        // Some filesystems do not support fsync on individual files
                    }
                }
                moveTempFileOverTarget(tmpFile, target)
            } catch (e: Exception) {
                System.err.println("[TMDB] Failed to persist prefs (${e.javaClass.simpleName})")
                try {
                    if (tmpFile.exists()) {
                        tmpFile.delete()
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun moveTempFileOverTarget(tmpFile: File, target: File) {
        val tmpPath = tmpFile.toPath()
        val targetPath = target.toPath()
        try {
            Files.move(
                tmpPath,
                targetPath,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmpPath, targetPath, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            // Windows fallback when target is momentarily locked or atomic move is rejected
            try {
                Files.move(tmpPath, targetPath, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                if (target.exists()) {
                    target.delete()
                }
                if (!tmpFile.renameTo(target)) {
                    Files.copy(tmpPath, targetPath, StandardCopyOption.REPLACE_EXISTING)
                    tmpFile.delete()
                }
            }
        }
    }
}
