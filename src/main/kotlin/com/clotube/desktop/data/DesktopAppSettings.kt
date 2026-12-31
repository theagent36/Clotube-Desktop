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

enum class ChatDisplayMode {
    DEFAULT,
    COMPACT
}

enum class ChatBackdropOpacity(val label: String, val edgeAlpha: Float) {
    SUBTLE("Subtle", 0.75f),
    BALANCED("Balanced", 0.90f),
    HIGH_CONTRAST("High Contrast", 0.97f)
}

enum class ChatNotificationMode(val label: String) {
    ALL_MESSAGES("All Messages"),
    MENTIONS_ONLY("Mentions Only"),
    OFF("Off")
}

enum class ChatNotificationSound(val label: String) {
    MUTED("Muted"),
    DEFAULT_CHIME("Default Chime"),
    CUSTOM("Custom")
}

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

    // 6. Watch Party Chat / Accessibility
    val chatHeapCapMb: Int = 500,
    val chatMediaQuotaMb: Int = 100,
    val chatKeepHistoryOnExit: Boolean = false,
    val chatKeepMediaOnExit: Boolean = false,
    val chatSoundMuted: Boolean = false,
    val chatNotificationsEnabled: Boolean = true,
    // Appearance & Readability
    val chatDisplayMode: ChatDisplayMode = ChatDisplayMode.DEFAULT,
    val chatGroupSpacingDp: Int = 8,
    val chatTextScalePercent: Int = 100,
    val chatBackdropOpacity: ChatBackdropOpacity = ChatBackdropOpacity.BALANCED,
    val chatShowTimestampBadges: Boolean = true,
    // Notifications & Sounds
    val chatNotificationMode: ChatNotificationMode = ChatNotificationMode.ALL_MESSAGES,
    val chatPlaybackTelemetryToasts: Boolean = true,
    val chatToastDurationSec: Int = 5,
    val chatNotificationSound: ChatNotificationSound = ChatNotificationSound.DEFAULT_CHIME,
    val chatCustomSoundPath: String = "",
    val chatCustomSoundName: String = "",
    // Identity & Composer Behavior
    val chatShowTypingIndicator: Boolean = true,
    val chatAutoConvertShortcodes: Boolean = true,
    val chatAutoOpenOnJoin: Boolean = false,
    // Host Server Defaults (never store PINs, E2EE keys, passphrases, or tokens!)
    val chatPreferredAdapter: String = "",
    val chatRequireApprovalDefault: Boolean = true,
    val chatOpenToWatchPartyDefault: Boolean = false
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

                val resolvedChatSoundMuted = if (jsonObj.has("chatSoundMuted")) {
                    jsonObj.get("chatSoundMuted").asBoolean
                } else false

                val resolvedDisplayMode = jsonObj.get("chatDisplayMode")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
                    ?.let { raw -> ChatDisplayMode.entries.firstOrNull { it.name == raw } }
                    ?: ChatDisplayMode.DEFAULT

                val resolvedGroupSpacing = if (jsonObj.has("chatGroupSpacingDp")) {
                    jsonObj.get("chatGroupSpacingDp").asInt.coerceIn(0, 24)
                } else 8

                val resolvedTextScale = if (jsonObj.has("chatTextScalePercent")) {
                    jsonObj.get("chatTextScalePercent").asInt.coerceIn(20, 200)
                } else 100

                val resolvedBackdropOpacity = jsonObj.get("chatBackdropOpacity")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
                    ?.let { raw -> ChatBackdropOpacity.entries.firstOrNull { it.name == raw } }
                    ?: ChatBackdropOpacity.BALANCED

                val resolvedShowTimestampBadges = if (jsonObj.has("chatShowTimestampBadges")) {
                    jsonObj.get("chatShowTimestampBadges").asBoolean
                } else true

                val resolvedNotificationMode = jsonObj.get("chatNotificationMode")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
                    ?.let { raw -> ChatNotificationMode.entries.firstOrNull { it.name == raw } }
                    ?: if (!resolvedChatNotifications) ChatNotificationMode.OFF else ChatNotificationMode.ALL_MESSAGES

                val resolvedTelemetryToasts = if (jsonObj.has("chatPlaybackTelemetryToasts")) {
                    jsonObj.get("chatPlaybackTelemetryToasts").asBoolean
                } else true

                val resolvedToastDurationSec = if (jsonObj.has("chatToastDurationSec")) {
                    jsonObj.get("chatToastDurationSec").asInt.coerceIn(3, 15)
                } else 5

                val resolvedNotificationSound = jsonObj.get("chatNotificationSound")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
                    ?.let { raw -> ChatNotificationSound.entries.firstOrNull { it.name == raw } }
                    ?: if (resolvedChatSoundMuted) ChatNotificationSound.MUTED else ChatNotificationSound.DEFAULT_CHIME

                val resolvedCustomSoundPath = jsonObj.get("chatCustomSoundPath")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
                    ?.trim()
                    .orEmpty()

                val resolvedCustomSoundName = jsonObj.get("chatCustomSoundName")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
                    ?.trim()
                    .orEmpty()

                val resolvedShowTypingIndicator = if (jsonObj.has("chatShowTypingIndicator")) {
                    jsonObj.get("chatShowTypingIndicator").asBoolean
                } else true

                val resolvedAutoConvertShortcodes = if (jsonObj.has("chatAutoConvertShortcodes")) {
                    jsonObj.get("chatAutoConvertShortcodes").asBoolean
                } else true

                val resolvedAutoOpenOnJoin = if (jsonObj.has("chatAutoOpenOnJoin")) {
                    jsonObj.get("chatAutoOpenOnJoin").asBoolean
                } else false

                val resolvedPreferredAdapter = jsonObj.get("chatPreferredAdapter")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() && it != "0.0.0.0" && !it.contains(' ') }
                    .orEmpty()

                val resolvedRequireApprovalDefault = if (jsonObj.has("chatRequireApprovalDefault")) {
                    jsonObj.get("chatRequireApprovalDefault").asBoolean
                } else true

                val resolvedOpenToWatchPartyDefault = if (jsonObj.has("chatOpenToWatchPartyDefault")) {
                    jsonObj.get("chatOpenToWatchPartyDefault").asBoolean
                } else false

                parsed.copy(
                    videoEngine = resolvedEngine,
                    subtitleScalePercent = migratedScale,
                    ambientModeEnabled = ambientEnabled,
                    globalMiniplayerEnabled = globalMiniplayerEnabled,
                    watchPartyNickname = resolvedNickname,
                    chatHeapCapMb = resolvedChatHeap,
                    chatMediaQuotaMb = resolvedChatQuota,
                    chatSoundMuted = resolvedNotificationSound == ChatNotificationSound.MUTED,
                    chatNotificationsEnabled = resolvedNotificationMode != ChatNotificationMode.OFF,
                    chatDisplayMode = resolvedDisplayMode,
                    chatGroupSpacingDp = resolvedGroupSpacing,
                    chatTextScalePercent = resolvedTextScale,
                    chatBackdropOpacity = resolvedBackdropOpacity,
                    chatShowTimestampBadges = resolvedShowTimestampBadges,
                    chatNotificationMode = resolvedNotificationMode,
                    chatPlaybackTelemetryToasts = resolvedTelemetryToasts,
                    chatToastDurationSec = resolvedToastDurationSec,
                    chatNotificationSound = resolvedNotificationSound,
                    chatCustomSoundPath = resolvedCustomSoundPath,
                    chatCustomSoundName = resolvedCustomSoundName,
                    chatShowTypingIndicator = resolvedShowTypingIndicator,
                    chatAutoConvertShortcodes = resolvedAutoConvertShortcodes,
                    chatAutoOpenOnJoin = resolvedAutoOpenOnJoin,
                    chatPreferredAdapter = resolvedPreferredAdapter,
                    chatRequireApprovalDefault = resolvedRequireApprovalDefault,
                    chatOpenToWatchPartyDefault = resolvedOpenToWatchPartyDefault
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

    /**
     * Resets only Watch Party / Accessibility chat defaults without affecting
     * Account, Playback Engine, Display & Power, or Audio & Subtitles settings.
     */
    fun resetWatchPartyDefaults(persist: Boolean = true) {
        update(persist = persist) {
            copy(
                watchPartyNickname = "",
                chatHeapCapMb = 500,
                chatMediaQuotaMb = 100,
                chatKeepHistoryOnExit = false,
                chatKeepMediaOnExit = false,
                chatSoundMuted = false,
                chatNotificationsEnabled = true,
                chatDisplayMode = ChatDisplayMode.DEFAULT,
                chatGroupSpacingDp = 8,
                chatTextScalePercent = 100,
                chatBackdropOpacity = ChatBackdropOpacity.BALANCED,
                chatShowTimestampBadges = true,
                chatNotificationMode = ChatNotificationMode.ALL_MESSAGES,
                chatPlaybackTelemetryToasts = true,
                chatToastDurationSec = 5,
                chatNotificationSound = ChatNotificationSound.DEFAULT_CHIME,
                chatCustomSoundPath = "",
                chatCustomSoundName = "",
                chatShowTypingIndicator = true,
                chatAutoConvertShortcodes = true,
                chatAutoOpenOnJoin = false,
                chatPreferredAdapter = "",
                chatRequireApprovalDefault = true,
                chatOpenToWatchPartyDefault = false
            )
        }
    }

    internal fun sanitizePreferredAdapter(address: String?): String {
        val clean = address?.trim().orEmpty()
        if (clean.isEmpty() || clean == "0.0.0.0" || clean == "::" || clean.any { it.isWhitespace() }) {
            return ""
        }
        return clean
    }

    internal fun shouldEmitChatNotification(
        mode: ChatNotificationMode,
        taggedForMe: Boolean
    ): Boolean = when (mode) {
        ChatNotificationMode.ALL_MESSAGES -> true
        ChatNotificationMode.MENTIONS_ONLY -> taggedForMe
        ChatNotificationMode.OFF -> false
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
