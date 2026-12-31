package com.clotube.desktop.chat

import com.clotube.desktop.data.ChatNotificationSound
import com.clotube.desktop.data.DesktopProfileManager
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import kotlin.math.PI
import kotlin.math.sin

/**
 * Pure JDK 21 notification sound player for Watch Party Chat.
 *
 * - Supports user-selected custom lossless notification sounds (`.wav`, `.aiff`, `.aif`, `.au`)
 *   validated and copied into `%APPDATA%\Clotube\sounds\`.
 * - Falls back automatically to the bundled `/sounds/chat_message.wav` whenever a custom sound
 *   is missing, unreadable, unsupported, or unset — and falls back to a synthesized chime if
 *   even the bundled WAV cannot be played.
 * - Reopens the reusable [Clip] cleanly whenever the active source key/format changes.
 * - Never calls any OS/mixer mute control (`BooleanControl.Type.MUTE`) so Windows WASAPI
 *   volume-mixer state for `Clotube.exe` / `java.exe` is never altered.
 */
internal object WatchPartyChatSoundPlayer {

    internal const val DEFAULT_RESOURCE_PATH = "/sounds/chat_message.wav"
    internal const val MAX_CUSTOM_SOUND_BYTES = 5L * 1024L * 1024L
    internal const val MAX_CUSTOM_SOUND_MS = 10_000L
    private const val MAX_DECODED_PCM_BYTES = 20 * 1024 * 1024
    private const val COOLDOWN_MS = 350L
    private const val DEFAULT_CACHE_KEY = "bundled:default"
    private const val MANAGED_FILE_PREFIX = "custom_notification"

    internal val SUPPORTED_EXTENSIONS = setOf("wav", "aiff", "aif", "au")

    sealed interface CustomSoundInstallResult {
        data class Success(
            val managedPath: String,
            val displayName: String,
            val durationMs: Long
        ) : CustomSoundInstallResult

        data class Error(val message: String) : CustomSoundInstallResult
    }

    sealed interface SoundValidationResult {
        data class Valid(
            internal val pcm: LoadedPcm,
            val durationMs: Long
        ) : SoundValidationResult

        data class Invalid(val message: String) : SoundValidationResult
    }

    internal class LoadedPcm(
        val format: AudioFormat,
        val bytes: ByteArray
    )

    private val lock = Any()
    private var defaultLoadAttempted: Boolean = false
    private var cachedDefaultPcm: LoadedPcm? = null

    private var cachedCustomPath: String? = null
    private var cachedCustomLastModified: Long = -1L
    private var cachedCustomLength: Long = -1L
    private var cachedCustomPcm: LoadedPcm? = null

    private var clip: Clip? = null
    private var activeClipSourceKey: String? = null

    @Volatile
    private var lastPlayMs: Long = 0L

    /** Managed local folder storing validated copies of user-chosen notification sounds. */
    internal fun managedSoundsDir(baseDir: File = DesktopProfileManager.appDataRoot): File =
        File(baseDir, "sounds")

    /** Returns `true` when [path] points to an existing readable non-empty audio file. */
    fun isCustomSoundFileAvailable(path: String?): Boolean {
        val clean = path?.trim().orEmpty()
        if (clean.isEmpty()) return false
        val file = File(clean)
        return file.exists() && file.isFile && file.canRead() && file.length() in 1L..MAX_CUSTOM_SOUND_BYTES
    }

    /**
     * Validates and copies a user-selected sound file into [targetDir] (defaults to
     * `%APPDATA%\Clotube\sounds\`). Safe to run off the UI thread (`Dispatchers.IO`).
     */
    fun installCustomSoundFile(
        source: File,
        targetDir: File = managedSoundsDir()
    ): CustomSoundInstallResult {
        val validation = validateCustomSoundFile(source)
        if (validation is SoundValidationResult.Invalid) {
            return CustomSoundInstallResult.Error(validation.message)
        }
        val valid = validation as SoundValidationResult.Valid
        val ext = source.extension.lowercase(Locale.ROOT)
        val displayName = source.name.trim().ifBlank { "custom_sound.$ext" }

        return try {
            if (!targetDir.exists()) {
                targetDir.mkdirs()
            }
            val destination = File(targetDir, "$MANAGED_FILE_PREFIX.$ext")
            val tempFile = File(targetDir, "$MANAGED_FILE_PREFIX.$ext.tmp")
            Files.copy(source.toPath(), tempFile.toPath(), StandardCopyOption.REPLACE_EXISTING)

            // Remove any prior managed custom files with a different extension.
            targetDir.listFiles()?.forEach { existing ->
                if (existing.isFile &&
                    existing.name.startsWith("$MANAGED_FILE_PREFIX.") &&
                    existing.name != destination.name &&
                    existing.name != tempFile.name
                ) {
                    runCatching { existing.delete() }
                }
            }

            try {
                Files.move(
                    tempFile.toPath(),
                    destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: Throwable) {
                Files.move(tempFile.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }

            synchronized(lock) {
                cachedCustomPath = destination.absolutePath
                cachedCustomLastModified = destination.lastModified()
                cachedCustomLength = destination.length()
                cachedCustomPcm = valid.pcm
                if (activeClipSourceKey?.startsWith("custom:") == true) {
                    closeClipQuietlyLocked()
                }
            }
            CustomSoundInstallResult.Success(
                managedPath = destination.absolutePath,
                displayName = displayName,
                durationMs = valid.durationMs
            )
        } catch (t: Throwable) {
            CustomSoundInstallResult.Error(t.message?.takeIf { it.isNotBlank() } ?: "Could not save custom notification sound.")
        }
    }

    /**
     * Deletes [path] strictly if it resides inside [targetDir] (`%APPDATA%\Clotube\sounds\`)
     * and clears cached custom PCM/clip state. Never deletes arbitrary user files outside Clotube.
     */
    fun clearCustomSoundFile(
        path: String?,
        targetDir: File = managedSoundsDir()
    ) {
        val clean = path?.trim().orEmpty()
        try {
            val dirCanonical = targetDir.canonicalPath
            if (clean.isNotEmpty()) {
                val target = File(clean)
                val targetCanonical = target.canonicalPath
                if (target.isFile && targetCanonical.startsWith(dirCanonical + File.separator)) {
                    target.delete()
                }
            }
            // Also clean any leftover managed custom_notification.* files in targetDir.
            if (targetDir.exists()) {
                targetDir.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.startsWith("$MANAGED_FILE_PREFIX.")) {
                        runCatching { f.delete() }
                    }
                }
            }
        } catch (_: Throwable) {}

        synchronized(lock) {
            cachedCustomPath = null
            cachedCustomLastModified = -1L
            cachedCustomLength = -1L
            cachedCustomPcm = null
            if (activeClipSourceKey?.startsWith("custom:") == true) {
                closeClipQuietlyLocked()
            }
        }
    }

    /**
     * Validates format, size, and duration of a candidate custom notification sound.
     */
    fun validateCustomSoundFile(file: File): SoundValidationResult {
        if (!file.exists() || !file.isFile) {
            return SoundValidationResult.Invalid("Selected file does not exist.")
        }
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext !in SUPPORTED_EXTENSIONS) {
            return SoundValidationResult.Invalid("Unsupported format (.$ext). Choose a WAV, AIFF, or AU file.")
        }
        val len = file.length()
        if (len <= 0L) {
            return SoundValidationResult.Invalid("Selected audio file is empty.")
        }
        if (len > MAX_CUSTOM_SOUND_BYTES) {
            return SoundValidationResult.Invalid("Audio file is too large (max 5 MB).")
        }

        val loaded = try {
            FileInputStream(file).use { fis -> loadPcmFromStream(fis) }
        } catch (_: Throwable) {
            null
        } ?: return SoundValidationResult.Invalid("Could not decode audio file. Try a standard PCM WAV file.")

        val durationMs = computeDurationMs(loaded.format, loaded.bytes.size)
        if (durationMs <= 0L) {
            return SoundValidationResult.Invalid("Audio file contains no playable samples.")
        }
        if (durationMs > MAX_CUSTOM_SOUND_MS) {
            val sec = "%.1f".format(Locale.US, durationMs / 1000.0)
            return SoundValidationResult.Invalid("Sound is too long (${sec}s). Maximum duration is 10s.")
        }
        return SoundValidationResult.Valid(pcm = loaded, durationMs = durationMs)
    }

    /**
     * Plays the chat notification sound if not within the burst cooldown.
     * Must be invoked off the EDT/UI thread (e.g. from `Dispatchers.IO`).
     */
    fun playIfAllowed(isMuted: () -> Boolean) {
        playIfAllowed(
            sound = ChatNotificationSound.DEFAULT_CHIME,
            customSoundPath = "",
            isMuted = isMuted
        )
    }

    /**
     * Plays the selected notification sound (custom file with automatic fallback to bundled
     * `/sounds/chat_message.wav`, then synthesized chime) if not muted or within cooldown.
     */
    fun playIfAllowed(
        sound: ChatNotificationSound,
        customSoundPath: String = "",
        isMuted: () -> Boolean
    ) {
        if (sound == ChatNotificationSound.MUTED || isMuted()) return
        val now = System.currentTimeMillis()
        val played = synchronized(lock) {
            if (isMuted()) return
            if (now - lastPlayMs < COOLDOWN_MS) return
            lastPlayMs = now
            tryPlayWithFallbackLocked(sound, customSoundPath)
        }
        // Synthesized fallback outside the lock so playback never blocks release()/re-entry.
        if (!played && !isMuted()) {
            playFallbackSynthesizedChime()
        }
    }

    /**
     * Plays an immediate preview for Settings UI (bypasses burst cooldown).
     * Returns `true` if a custom sound actually played, `false` if it fell back or was muted.
     */
    fun playPreview(
        sound: ChatNotificationSound,
        customSoundPath: String = ""
    ): Boolean {
        if (sound == ChatNotificationSound.MUTED) return false
        var playedCustom = false
        val playedClip = synchronized(lock) {
            lastPlayMs = System.currentTimeMillis()
            if (sound == ChatNotificationSound.CUSTOM) {
                val customOk = tryPlayCustomLocked(customSoundPath)
                if (customOk) {
                    playedCustom = true
                    true
                } else {
                    // Seamless fallback to the current bundled sound.
                    tryPlayDefaultLocked()
                }
            } else {
                tryPlayDefaultLocked()
            }
        }
        if (!playedClip) {
            playFallbackSynthesizedChime()
        }
        return playedCustom
    }

    /**
     * Releases the reusable [Clip] cleanly. Safe to call multiple times.
     */
    fun release() {
        synchronized(lock) {
            closeClipQuietlyLocked()
        }
    }

    private fun tryPlayWithFallbackLocked(
        sound: ChatNotificationSound,
        customSoundPath: String
    ): Boolean {
        if (sound == ChatNotificationSound.CUSTOM && tryPlayCustomLocked(customSoundPath)) {
            return true
        }
        return tryPlayDefaultLocked()
    }

    private fun tryPlayCustomLocked(customSoundPath: String): Boolean {
        val cleanPath = customSoundPath.trim()
        if (cleanPath.isEmpty()) return false
        val file = File(cleanPath)
        if (!file.exists() || !file.isFile || !file.canRead() || file.length() !in 1L..MAX_CUSTOM_SOUND_BYTES) {
            return false
        }
        val modified = file.lastModified()
        val length = file.length()
        val pcm = if (
            cachedCustomPath == cleanPath &&
            cachedCustomLastModified == modified &&
            cachedCustomLength == length &&
            cachedCustomPcm != null
        ) {
            cachedCustomPcm
        } else {
            val loaded = try {
                FileInputStream(file).use { fis -> loadPcmFromStream(fis) }
            } catch (_: Throwable) {
                null
            }
            val durationOk = loaded != null && computeDurationMs(loaded.format, loaded.bytes.size) in 1L..MAX_CUSTOM_SOUND_MS
            val validPcm = if (durationOk) loaded else null
            cachedCustomPath = cleanPath
            cachedCustomLastModified = modified
            cachedCustomLength = length
            cachedCustomPcm = validPcm
            validPcm
        } ?: return false

        val sourceKey = "custom:$cleanPath:$modified:$length"
        return playPcmOnClipLocked(sourceKey, pcm)
    }

    private fun tryPlayDefaultLocked(): Boolean {
        val pcm = getOrLoadDefaultPcmLocked() ?: return false
        return playPcmOnClipLocked(DEFAULT_CACHE_KEY, pcm)
    }

    private fun playPcmOnClipLocked(sourceKey: String, pcm: LoadedPcm): Boolean {
        val activeClip = ensureOpenClipLocked(sourceKey, pcm) ?: return false
        return try {
            if (activeClip.isRunning) {
                activeClip.stop()
            }
            activeClip.framePosition = 0
            activeClip.start()
            true
        } catch (_: Throwable) {
            closeClipQuietlyLocked()
            false
        }
    }

    private fun getOrLoadDefaultPcmLocked(): LoadedPcm? {
        if (!defaultLoadAttempted) {
            defaultLoadAttempted = true
            cachedDefaultPcm = loadPcmFromResource(DEFAULT_RESOURCE_PATH)
        }
        return cachedDefaultPcm
    }

    private fun ensureOpenClipLocked(sourceKey: String, pcm: LoadedPcm): Clip? {
        val existing = clip
        if (existing != null && existing.isOpen && activeClipSourceKey == sourceKey) {
            return existing
        }
        closeClipQuietlyLocked()
        return try {
            val created = AudioSystem.getClip()
            created.open(pcm.format, pcm.bytes, 0, pcm.bytes.size)
            clip = created
            activeClipSourceKey = sourceKey
            created
        } catch (_: Throwable) {
            closeClipQuietlyLocked()
            null
        }
    }

    private fun closeClipQuietlyLocked() {
        val active = clip
        clip = null
        activeClipSourceKey = null
        if (active != null) {
            try {
                if (active.isRunning) active.stop()
            } catch (_: Throwable) {}
            try {
                active.close()
            } catch (_: Throwable) {}
        }
    }

    private fun loadPcmFromResource(resourcePath: String): LoadedPcm? {
        val rawResource = WatchPartyChatSoundPlayer::class.java.getResourceAsStream(resourcePath)
            ?: return null
        return try {
            rawResource.use { loadPcmFromStream(it) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadPcmFromStream(rawStreamInput: InputStream): LoadedPcm? {
        BufferedInputStream(rawStreamInput).use { buffered ->
            AudioSystem.getAudioInputStream(buffered).use { rawStream ->
                val sourceFormat = rawStream.format
                val needsConversion = sourceFormat.encoding != AudioFormat.Encoding.PCM_SIGNED ||
                    sourceFormat.sampleSizeInBits != 16
                return if (needsConversion) {
                    val channels = sourceFormat.channels.coerceAtLeast(1)
                    val sampleRate = sourceFormat.sampleRate.takeIf { it.isFinite() && it > 0f } ?: return null
                    val targetFormat = AudioFormat(
                        AudioFormat.Encoding.PCM_SIGNED,
                        sampleRate,
                        16,
                        channels,
                        channels * 2,
                        sampleRate,
                        false
                    )
                    AudioSystem.getAudioInputStream(targetFormat, rawStream).use { converted ->
                        val data = readCappedBytes(converted) ?: return null
                        if (data.isEmpty()) null else LoadedPcm(converted.format, data)
                    }
                } else {
                    val data = readCappedBytes(rawStream) ?: return null
                    if (data.isEmpty()) null else LoadedPcm(sourceFormat, data)
                }
            }
        }
    }

    private fun readCappedBytes(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > MAX_DECODED_PCM_BYTES) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    internal fun computeDurationMs(format: AudioFormat, pcmByteLength: Int): Long {
        if (pcmByteLength <= 0) return 0L
        val frameSize = format.frameSize
        val frameRate = format.frameRate.takeIf { it.isFinite() && it > 0f }
            ?: format.sampleRate.takeIf { it.isFinite() && it > 0f }
            ?: return 0L
        if (frameSize <= 0) return 0L
        val frames = pcmByteLength.toDouble() / frameSize.toDouble()
        return ((frames / frameRate.toDouble()) * 1000.0).toLong().coerceAtLeast(0L)
    }

    private fun playFallbackSynthesizedChime() {
        try {
            val sampleRate = 22050f
            val format = AudioFormat(sampleRate, 8, 1, true, false)
            val samples = (sampleRate * 0.085f).toInt()
            val buf = ByteArray(samples)
            for (i in 0 until samples) {
                val env = 1.0 - (i.toDouble() / samples)
                buf[i] = (sin(2.0 * PI * 660.0 * i / sampleRate) * 28.0 * env).toInt().toByte()
            }
            AudioSystem.getSourceDataLine(format).use { line ->
                line.open(format)
                line.start()
                line.write(buf, 0, buf.size)
                line.drain()
            }
        } catch (_: Throwable) {}
    }
}
