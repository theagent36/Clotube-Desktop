package com.clotube.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.clotube.desktop.image.DesktopCanonicalImageCache
import com.clotube.desktop.media.VideoEngineType
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class ClotubeSettings(
    // 1. Account & Drive
    val autoSyncHistory: Boolean = true,
    val deltaScanOnStartup: Boolean = true,

    // 2. Playback Engine
    val videoEngine: VideoEngineType = VideoEngineType.LIBVLC,
    val bufferDepthMs: Int = 3000,
    val autoPlayNextEpisode: Boolean = true,
    val resumePlayback: Boolean = true,
    val seekStepSeconds: Int = 10,
    val defaultSpeed: Float = 1.0f,

    // 3. Display & Performance
    val hardwareAcceleration: Boolean = true,
    val cinemaColorEnhancement: Boolean = true,
    val batterySaver60Fps: Boolean = false,
    val backgroundEcoMode: Boolean = true,
    val launchMaximized: Boolean = true,
    val groupMoviesByLanguage: Boolean = true,
    val ambientModeEnabled: Boolean = true,
    val globalMiniplayerEnabled: Boolean = true,

    // 4. Audio & Subtitles
    val rememberVolume: Boolean = true,
    val defaultSubtitleState: String = "Off",
    val subtitleScalePercent: Int = 100, // 50 = Small, 100 = Normal, 150 = Large
    val preferredAudioLanguage: String = "Original",

    // 5. Watch Party
    val watchPartyNickname: String = "",

    // 6. Watch Party Chat
    val chatHeapCapMb: Int = 500,
    val chatMediaQuotaMb: Int = 100,
    val chatKeepHistoryOnExit: Boolean = false,
    val chatKeepMediaOnExit: Boolean = false,
    val chatSoundMuted: Boolean = false,
    val chatNotificationsEnabled: Boolean = true
)

object DesktopAppSettings {
    private val scope = CoroutineScope(Dispatchers.IO)
    private var saveJob: Job? = null
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    private val settingsFile: File by lazy {
        File(DesktopProfileManager.appDataRoot, "settings.json")
    }

    var state by mutableStateOf(load())
        private set

    private fun load(): ClotubeSettings {
        return try {
            if (settingsFile.exists() && settingsFile.length() > 0) {
                val json = settingsFile.readText(Charsets.UTF_8)
                val parsed = gson.fromJson(json, ClotubeSettings::class.java) ?: ClotubeSettings()
                val jsonObj = JsonParser.parseString(json).asJsonObject

                val migratedScale = if (!jsonObj.has("subtitleScalePercent") && jsonObj.has("subtitleFontSizeSp")) {
                    when (jsonObj.get("subtitleFontSizeSp").asInt) {
                        14 -> 50
                        24 -> 150
                        else -> 100
                    }
                } else {
                    parsed.subtitleScalePercent.coerceIn(25, 300)
                }

                val ambientEnabled = if (jsonObj.has("ambientModeEnabled")) {
                    jsonObj.get("ambientModeEnabled").asBoolean
                } else {
                    true
                }

                val globalMiniplayerEnabled = if (jsonObj.has("globalMiniplayerEnabled")) {
                    jsonObj.get("globalMiniplayerEnabled").asBoolean
                } else {
                    true
                }

                val resolvedEngine = jsonObj.get("videoEngine")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
                    ?.let { raw -> VideoEngineType.entries.firstOrNull { it.name == raw } }
                    ?: VideoEngineType.LIBVLC

                val resolvedNickname = jsonObj.get("watchPartyNickname")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
                    .orEmpty()

                val resolvedChatHeap = if (jsonObj.has("chatHeapCapMb")) {
                    jsonObj.get("chatHeapCapMb").asInt.coerceIn(128, 1024)
                } else 500
                val resolvedChatQuota = if (jsonObj.has("chatMediaQuotaMb")) {
                    jsonObj.get("chatMediaQuotaMb").asInt.coerceIn(50, 500)
                } else 100

                val resolvedChatNotifications = if (jsonObj.has("chatNotificationsEnabled")) {
                    jsonObj.get("chatNotificationsEnabled").asBoolean
                } else true

                parsed.copy(
                    videoEngine = resolvedEngine,
                    subtitleScalePercent = migratedScale,
                    ambientModeEnabled = ambientEnabled,
                    globalMiniplayerEnabled = globalMiniplayerEnabled,
                    watchPartyNickname = resolvedNickname,
                    chatHeapCapMb = resolvedChatHeap,
                    chatMediaQuotaMb = resolvedChatQuota,
                    chatNotificationsEnabled = resolvedChatNotifications
                )
            } else {
                ClotubeSettings()
            }
        } catch (_: Exception) {
            ClotubeSettings()
        }
    }

    fun update(persist: Boolean = true, transform: ClotubeSettings.() -> ClotubeSettings) {
        state = state.transform()
        saveJob?.cancel()
        if (!persist) return
        saveJob = scope.launch {
            delay(400L)
            try {
                settingsFile.writeText(gson.toJson(state), Charsets.UTF_8)
            } catch (e: Exception) {
                System.err.println("[DesktopAppSettings] Failed to write settings: ${e.message}")
            }
        }
    }

    suspend fun calculateCacheSizeBytes(userEmail: String): Long = withContext(Dispatchers.IO) {
        var total = 0L
        try {
            val thumbDir = DesktopProfileManager.getThumbnailsDir(userEmail)
            if (thumbDir.exists()) {
                thumbDir.walkTopDown().filter { it.isFile }.forEach { total += it.length() }
            }
            val seriesDir = DesktopProfileManager.getSeriesDir(userEmail)
            if (seriesDir.exists()) {
                seriesDir.walkTopDown().filter { it.isFile }.forEach { total += it.length() }
            }
            total += DesktopCanonicalImageCache.calculateDiskCacheBytes()
        } catch (_: Exception) {}
        total
    }

    suspend fun clearThumbnailCache(userEmail: String) = withContext(Dispatchers.IO) {
        try {
            val thumbDir = DesktopProfileManager.getThumbnailsDir(userEmail)
            if (thumbDir.exists()) {
                thumbDir.deleteRecursively()
                thumbDir.mkdirs()
            }
            DesktopCanonicalImageCache.clearDiskCache()
        } catch (_: Exception) {}
    }
}
