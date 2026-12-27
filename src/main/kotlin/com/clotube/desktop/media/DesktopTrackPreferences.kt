package com.clotube.desktop.media

import com.clotube.desktop.data.DesktopAppSettings
import com.clotube.desktop.data.DesktopProfileManager
import java.io.File
import java.util.Properties
import java.util.concurrent.Executors

object DesktopTrackPreferences {
    private val prefsFile by lazy {
        File(DesktopProfileManager.appDataRoot, "playback_preferences.properties")
    }
    private val ioExecutor = Executors.newSingleThreadExecutor()

    var stickyVolume: Int = 100
        private set

    var preferredAudioLanguage: String? = null
        private set
    var preferredSubtitleLanguage: String? = null
        private set
    var isSubtitleExplicitlyDisabled: Boolean = false
        private set

    init {
        loadPreferences()
    }

    private fun loadPreferences() {
        try {
            if (prefsFile.exists() && prefsFile.length() > 0) {
                val props = Properties()
                prefsFile.inputStream().use { props.load(it) }

                stickyVolume = props.getProperty("volume", "100").toIntOrNull()?.coerceIn(0, 100) ?: 100
                preferredAudioLanguage = props.getProperty("preferredAudioLanguage")?.let { extractLanguageToken(it) }
                preferredSubtitleLanguage = props.getProperty("preferredSubtitleLanguage")?.let { extractLanguageToken(it) }
                isSubtitleExplicitlyDisabled = props.getProperty("isSubtitleExplicitlyDisabled", "false").toBoolean()
            }
        } catch (_: Throwable) {}

        // Fall back to general settings if user has not set specific track overrides
        val settings = DesktopAppSettings.state
        if (preferredAudioLanguage == null && settings.preferredAudioLanguage != "Original") {
            preferredAudioLanguage = settings.preferredAudioLanguage
        }
        if (preferredSubtitleLanguage == null && !isSubtitleExplicitlyDisabled) {
            when (settings.defaultSubtitleState) {
                "Off" -> isSubtitleExplicitlyDisabled = true
                "English" -> preferredSubtitleLanguage = "English"
                else -> isSubtitleExplicitlyDisabled = false
            }
        }
    }

    private fun savePreferencesAsync() {
        ioExecutor.submit {
            try {
                val props = Properties()
                props.setProperty("volume", stickyVolume.toString())
                preferredAudioLanguage?.let { props.setProperty("preferredAudioLanguage", it) }
                preferredSubtitleLanguage?.let { props.setProperty("preferredSubtitleLanguage", it) }
                props.setProperty("isSubtitleExplicitlyDisabled", isSubtitleExplicitlyDisabled.toString())

                prefsFile.outputStream().use { props.store(it, "Clotube Playback Preferences") }
            } catch (_: Throwable) {}
        }
    }

    fun saveVolume(vol: Int) {
        stickyVolume = vol.coerceIn(0, 100)
        if (DesktopAppSettings.state.rememberVolume) {
            savePreferencesAsync()
        }
    }

    fun extractLanguageToken(raw: String): String {
        val clean = raw.replace(Regex("[\\[\\]\\(\\)\\-_.]"), " ")
        val tokens = clean.split(Regex("\\s+")).map { it.trim() }.filter { it.isNotBlank() }

        val isoExactMap = mapOf(
            "en" to "English", "eng" to "English", "english" to "English",
            "hi" to "Hindi", "hin" to "Hindi", "hindi" to "Hindi",
            "ja" to "Japanese", "jp" to "Japanese", "jpn" to "Japanese", "japanese" to "Japanese",
            "es" to "Spanish", "spa" to "Spanish", "spanish" to "Spanish",
            "fr" to "French", "fre" to "French", "fra" to "French", "french" to "French",
            "de" to "German", "ger" to "German", "deu" to "German", "german" to "German",
            "ko" to "Korean", "kor" to "Korean", "korean" to "Korean",
            "bn" to "Bengali", "ben" to "Bengali", "bengali" to "Bengali",
            "ta" to "Tamil", "tam" to "Tamil", "tamil" to "Tamil",
            "te" to "Telugu", "tel" to "Telugu", "telugu" to "Telugu",
            "ru" to "Russian", "rus" to "Russian", "russian" to "Russian"
        )

        for (token in tokens) {
            val lower = token.lowercase()
            isoExactMap[lower]?.let { return it }
        }

        val prefixes = listOf(
            "english" to "English", "hindi" to "Hindi", "japanese" to "Japanese",
            "spanish" to "Spanish", "french" to "French", "german" to "German",
            "korean" to "Korean", "bengali" to "Bengali", "tamil" to "Tamil",
            "telugu" to "Telugu", "russian" to "Russian"
        )
        for (token in tokens) {
            val lower = token.lowercase()
            for ((prefix, canonical) in prefixes) {
                if (lower.startsWith(prefix)) return canonical
            }
        }
        return tokens.firstOrNull() ?: raw
    }

    fun matchesLanguage(trackLabel: String, preferred: String): Boolean {
        if (trackLabel.isBlank() || preferred.isBlank()) return false
        val canonicalTarget = extractLanguageToken(preferred).lowercase()
        val canonicalLabel = extractLanguageToken(trackLabel).lowercase()
        if (canonicalLabel == canonicalTarget) return true
        val tokens = trackLabel.replace(Regex("[\\[\\]\\(\\)\\-_.]"), " ")
            .split(Regex("\\s+"))
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
        if (tokens.any { extractLanguageToken(it).lowercase() == canonicalTarget }) return true
        return canonicalTarget.length >= 4 && trackLabel.lowercase().contains(canonicalTarget)
    }

    fun saveAudioTrack(description: String) {
        if (description.isBlank() || description.equals("Disable", ignoreCase = true)) return
        preferredAudioLanguage = extractLanguageToken(description)
        savePreferencesAsync()
    }

    fun saveSubtitleTrack(description: String, isOff: Boolean) {
        if (isOff || description.isBlank() || description.equals("Disable", ignoreCase = true) || description.equals("Off", ignoreCase = true)) {
            isSubtitleExplicitlyDisabled = true
            preferredSubtitleLanguage = null
        } else {
            isSubtitleExplicitlyDisabled = false
            preferredSubtitleLanguage = extractLanguageToken(description)
        }
        savePreferencesAsync()
    }

    fun applyStickyPreferences(player: VideoPlayer) {
        try {
            // Apply volume
            val settings = DesktopAppSettings.state
            val targetVolume = if (settings.rememberVolume) stickyVolume else 100
            player.setVolumeLevel(targetVolume)

            // Subtitle state check
            val shouldDisableSubtitles = isSubtitleExplicitlyDisabled || settings.defaultSubtitleState == "Off"
            if (shouldDisableSubtitles) {
                if (player.getActiveSubtitleTrackId() != -1) {
                    player.setSubtitleTrack(-1, "", isOff = true)
                }
            } else {
                val targetSub = preferredSubtitleLanguage ?: if (settings.defaultSubtitleState != "Auto-Detect") settings.defaultSubtitleState else null
                if (!targetSub.isNullOrBlank()) {
                    val subTracks = player.getSubtitleTracks()
                    val activeSubId = player.getActiveSubtitleTrackId()
                    val activeSub = subTracks.firstOrNull { it.first == activeSubId && it.first != -1 }
                    if (activeSub == null || !matchesLanguage(activeSub.second, targetSub)) {
                        val matched = subTracks.firstOrNull { it.first != -1 && matchesLanguage(it.second, targetSub) }
                        if (matched != null && activeSubId != matched.first) {
                            player.setSubtitleTrack(matched.first, matched.second, isOff = false)
                        }
                    }
                }
            }

            // 3. Apply Preferred Audio Track
            val targetAudio = if (settings.preferredAudioLanguage != "Original") {
                settings.preferredAudioLanguage
            } else {
                preferredAudioLanguage
            }

            if (!targetAudio.isNullOrBlank() && !targetAudio.equals("Original", ignoreCase = true)) {
                val audioTracks = player.getAudioTracks()
                val activeAudioId = player.getActiveAudioTrackId()
                val activeAudio = audioTracks.firstOrNull { it.first == activeAudioId && it.first != -1 }
                if (activeAudio == null || !matchesLanguage(activeAudio.second, targetAudio)) {
                    val matched = audioTracks.firstOrNull { it.first != -1 && matchesLanguage(it.second, targetAudio) }
                    if (matched != null && activeAudioId != matched.first) {
                        player.setAudioTrack(matched.first, matched.second)
                    }
                }
            }
        } catch (_: Throwable) {}
    }
}
