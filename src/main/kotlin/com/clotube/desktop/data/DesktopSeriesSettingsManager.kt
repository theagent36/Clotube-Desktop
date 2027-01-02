package com.clotube.desktop.data

import androidx.compose.runtime.mutableIntStateOf
import com.google.gson.GsonBuilder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class SeriesIntroSetting(
    val skipSeconds: Int = DesktopSeriesSettingsManager.DEFAULT_INTRO_SKIP_SECONDS,
    val updatedAt: Long = System.currentTimeMillis()
)

data class SeriesSettingsEnvelope(
    val version: Int = 1,
    val introSkipBySeriesId: MutableMap<String, SeriesIntroSetting> = mutableMapOf(),
    val maxPlayedMsByEpisodeId: MutableMap<String, Long> = mutableMapOf()
)

object DesktopSeriesSettingsManager {
    const val DEFAULT_INTRO_SKIP_SECONDS = 85
    const val MIN_INTRO_SKIP_SECONDS = 0
    const val MAX_INTRO_SKIP_SECONDS = 600

    private const val SETTINGS_FILE_NAME = "series_settings.json"

    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val memoryCache = ConcurrentHashMap<String, SeriesSettingsEnvelope>()
    private val profileLocks = ConcurrentHashMap<String, Any>()

    val settingsRevision = mutableIntStateOf(0)

    private fun getProfileLock(email: String): Any =
        profileLocks.computeIfAbsent(DesktopProfileManager.sanitizeEmail(email)) { Any() }

    private fun getFile(email: String): File {
        val dir = DesktopProfileManager.getProfileDir(email)
        return File(dir, SETTINGS_FILE_NAME)
    }

    private fun clampIntroSkip(seconds: Int): Int =
        seconds.coerceIn(MIN_INTRO_SKIP_SECONDS, MAX_INTRO_SKIP_SECONDS)

    private fun loadEnvelope(email: String): SeriesSettingsEnvelope {
        if (email.isBlank()) return SeriesSettingsEnvelope()
        val sanitized = DesktopProfileManager.sanitizeEmail(email)
        memoryCache[sanitized]?.let { return it }

        return synchronized(getProfileLock(email)) {
            memoryCache[sanitized]?.let { return@synchronized it }

            val file = getFile(email)
            val normalizedMap = mutableMapOf<String, SeriesIntroSetting>()
            val normalizedMaxPlayedMap = mutableMapOf<String, Long>()
            var version = 1

            if (file.exists() && file.length() > 0L) {
                try {
                    val json = file.readText(Charsets.UTF_8)
                    val parsed = gson.fromJson(json, SeriesSettingsEnvelope::class.java)
                    if (parsed != null) {
                        version = if (parsed.version > 0) parsed.version else 1
                        @Suppress("USELESS_ELVIS")
                        val rawMap: Map<String, SeriesIntroSetting?> = parsed.introSkipBySeriesId ?: emptyMap()
                        for ((key, value) in rawMap) {
                            if (key.isNotBlank() && value != null) {
                                normalizedMap[key] = value.copy(skipSeconds = clampIntroSkip(value.skipSeconds))
                            }
                        }
                        @Suppress("USELESS_ELVIS")
                        val rawMaxPlayedMap: Map<String, Long?> = parsed.maxPlayedMsByEpisodeId ?: emptyMap()
                        for ((key, value) in rawMaxPlayedMap) {
                            if (key.isNotBlank() && value != null && value > 0L) {
                                normalizedMaxPlayedMap[key] = value
                            }
                        }
                    }
                } catch (e: Exception) {
                    System.err.println("[DesktopSeriesSettingsManager] Failed to read $SETTINGS_FILE_NAME: ${e.message}")
                }
            }

            val envelope = SeriesSettingsEnvelope(
                version = version,
                introSkipBySeriesId = normalizedMap,
                maxPlayedMsByEpisodeId = normalizedMaxPlayedMap
            )
            memoryCache[sanitized] = envelope
            envelope
        }
    }

    private fun writeAtomically(email: String, envelope: SeriesSettingsEnvelope): Boolean {
        if (email.isBlank()) return false
        val liveFile = getFile(email)
        val parentDir = liveFile.parentFile
        var tempFile: File? = null
        return try {
            if (parentDir != null && !parentDir.exists()) {
                parentDir.mkdirs()
            }
            val payload = gson.toJson(envelope)
            tempFile = File(parentDir, "${liveFile.name}.tmp.${UUID.randomUUID()}")
            tempFile.writeText(payload, Charsets.UTF_8)
            try {
                Files.move(
                    tempFile.toPath(),
                    liveFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: IOException) {
                Files.move(
                    tempFile.toPath(),
                    liveFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
            true
        } catch (e: Exception) {
            System.err.println("[DesktopSeriesSettingsManager] Failed to save $SETTINGS_FILE_NAME: ${e.message}")
            false
        } finally {
            if (tempFile != null && tempFile.exists()) {
                runCatching { tempFile.delete() }
            }
        }
    }

    fun getIntroSkipSeconds(email: String, seriesId: String): Int {
        if (email.isBlank() || seriesId.isBlank()) return DEFAULT_INTRO_SKIP_SECONDS
        val envelope = loadEnvelope(email)
        val raw = synchronized(getProfileLock(email)) {
            envelope.introSkipBySeriesId[seriesId]?.skipSeconds
        }
        return clampIntroSkip(raw ?: DEFAULT_INTRO_SKIP_SECONDS)
    }

    fun hasCustomIntroSkip(email: String, seriesId: String): Boolean {
        if (email.isBlank() || seriesId.isBlank()) return false
        val envelope = loadEnvelope(email)
        return synchronized(getProfileLock(email)) {
            envelope.introSkipBySeriesId.containsKey(seriesId)
        }
    }

    fun setIntroSkipSeconds(email: String, seriesId: String, seconds: Int) {
        if (email.isBlank() || seriesId.isBlank()) return
        val sanitized = DesktopProfileManager.sanitizeEmail(email)
        val clamped = clampIntroSkip(seconds)
        val updated = synchronized(getProfileLock(email)) {
            val envelope = loadEnvelope(email)
            envelope.introSkipBySeriesId[seriesId] = SeriesIntroSetting(
                skipSeconds = clamped,
                updatedAt = System.currentTimeMillis()
            )
            memoryCache[sanitized] = envelope
            writeAtomically(email, envelope)
        }
        if (updated) {
            settingsRevision.intValue++
        }
    }

    fun resetIntroSkipSeconds(email: String, seriesId: String) {
        if (email.isBlank() || seriesId.isBlank()) return
        val sanitized = DesktopProfileManager.sanitizeEmail(email)
        val changed = synchronized(getProfileLock(email)) {
            val envelope = loadEnvelope(email)
            val removed = envelope.introSkipBySeriesId.remove(seriesId)
            if (removed != null) {
                memoryCache[sanitized] = envelope
                writeAtomically(email, envelope)
            } else {
                false
            }
        }
        if (changed) {
            settingsRevision.intValue++
        }
    }

    fun getEpisodeMaxPlayedMs(email: String, episodeId: String): Long {
        if (email.isBlank() || episodeId.isBlank()) return 0L
        val envelope = loadEnvelope(email)
        return synchronized(getProfileLock(email)) {
            @Suppress("USELESS_ELVIS")
            val map = envelope.maxPlayedMsByEpisodeId ?: return@synchronized 0L
            (map[episodeId] ?: 0L).coerceAtLeast(0L)
        }
    }

    fun recordEpisodePosition(
        email: String,
        episodeId: String,
        positionMs: Long,
        introSkipSeconds: Int,
        forcePersist: Boolean = false
    ) {
        if (email.isBlank() || episodeId.isBlank() || positionMs <= 0L) return
        val sanitized = DesktopProfileManager.sanitizeEmail(email)
        val skipMs = introSkipSeconds.coerceAtLeast(0) * 1000L
        val crossedThresholdNow = synchronized(getProfileLock(email)) {
            val envelope = loadEnvelope(email)
            val existing = envelope.maxPlayedMsByEpisodeId[episodeId] ?: 0L
            if (positionMs <= existing) return@synchronized false

            envelope.maxPlayedMsByEpisodeId[episodeId] = positionMs
            memoryCache[sanitized] = envelope

            val crossed = skipMs > 0L && existing <= skipMs && positionMs > skipMs
            if (forcePersist || crossed) {
                writeAtomically(email, envelope)
            }
            crossed
        }
        if (crossedThresholdNow) {
            settingsRevision.intValue++
        }
    }

    fun hasPassedIntro(
        email: String,
        episodeId: String,
        introSkipSeconds: Int,
        historySavedPosMs: Long
    ): Boolean {
        if (introSkipSeconds <= 0) return true
        val skipMs = introSkipSeconds * 1000L
        val bestKnownMs = maxOf(
            historySavedPosMs.coerceAtLeast(0L),
            getEpisodeMaxPlayedMs(email, episodeId)
        )
        return bestKnownMs > skipMs
    }
}
