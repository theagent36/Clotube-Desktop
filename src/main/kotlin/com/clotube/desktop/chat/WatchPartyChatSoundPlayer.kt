package com.clotube.desktop.chat

import java.io.BufferedInputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import kotlin.math.PI
import kotlin.math.sin

/**
 * Pure JDK 21 notification sound player for Watch Party Chat.
 *
 * - Lazily pre-loads `/sounds/chat_message.wav` once into raw PCM bytes using a
 *   [BufferedInputStream] (required for `mark`/`reset` inside a packaged JAR) and
 *   closes the stream immediately so no JAR file handle remains locked.
 * - Reuses a single synchronized [Clip] opened from the cached PCM buffer.
 * - Never calls any OS/mixer mute control (`BooleanControl.Type.MUTE`) so Windows
 *   WASAPI volume-mixer state for `Clotube.exe` / `java.exe` is never altered.
 * - Falls back silently to the synthesized chime if the resource is missing,
 *   unreadable, unsupported, or no audio output device is available.
 */
internal object WatchPartyChatSoundPlayer {

    private const val RESOURCE_PATH = "/sounds/chat_message.wav"
    private const val COOLDOWN_MS = 350L

    private class LoadedPcm(
        val format: AudioFormat,
        val bytes: ByteArray
    )

    private val lock = Any()
    private var loadAttempted: Boolean = false
    private var cachedPcm: LoadedPcm? = null
    private var clip: Clip? = null
    @Volatile
    private var lastPlayMs: Long = 0L

    /**
     * Plays the chat notification sound if not within the burst cooldown.
     * Must be invoked off the EDT/UI thread (e.g. from `Dispatchers.IO`).
     */
    fun playIfAllowed(isMuted: () -> Boolean) {
        if (isMuted()) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (isMuted()) return
            if (now - lastPlayMs < COOLDOWN_MS) return
            lastPlayMs = now

            if (tryPlayCachedClipLocked()) {
                return
            }
        }
        // Fallback outside the lock so synthesized playback never blocks release()/re-entry.
        if (!isMuted()) {
            playFallbackSynthesizedChime()
        }
    }

    /**
     * Releases the reusable [Clip] cleanly. Safe to call multiple times.
     * Cached PCM bytes remain valid if playback is ever invoked again in the same process.
     */
    fun release() {
        synchronized(lock) {
            val active = clip
            clip = null
            if (active != null) {
                try {
                    if (active.isRunning) active.stop()
                } catch (_: Throwable) {}
                try {
                    active.close()
                } catch (_: Throwable) {}
            }
        }
    }

    private fun tryPlayCachedClipLocked(): Boolean {
        val pcm = getOrLoadPcmLocked() ?: return false
        val activeClip = ensureOpenClipLocked(pcm) ?: return false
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

    private fun getOrLoadPcmLocked(): LoadedPcm? {
        if (!loadAttempted) {
            loadAttempted = true
            cachedPcm = loadPcmFromResource()
        }
        return cachedPcm
    }

    private fun ensureOpenClipLocked(pcm: LoadedPcm): Clip? {
        val existing = clip
        if (existing != null && existing.isOpen) {
            return existing
        }
        closeClipQuietlyLocked()
        return try {
            val created = AudioSystem.getClip()
            created.open(pcm.format, pcm.bytes, 0, pcm.bytes.size)
            clip = created
            created
        } catch (_: Throwable) {
            closeClipQuietlyLocked()
            null
        }
    }

    private fun closeClipQuietlyLocked() {
        val active = clip
        clip = null
        if (active != null) {
            try {
                if (active.isRunning) active.stop()
            } catch (_: Throwable) {}
            try {
                active.close()
            } catch (_: Throwable) {}
        }
    }

    private fun loadPcmFromResource(): LoadedPcm? {
        val rawResource = WatchPartyChatSoundPlayer::class.java.getResourceAsStream(RESOURCE_PATH)
            ?: return null
        return try {
            BufferedInputStream(rawResource).use { buffered ->
                AudioSystem.getAudioInputStream(buffered).use { rawStream ->
                    val sourceFormat = rawStream.format
                    val needsConversion = sourceFormat.encoding != AudioFormat.Encoding.PCM_SIGNED ||
                        sourceFormat.sampleSizeInBits != 16
                    if (needsConversion) {
                        val targetFormat = AudioFormat(
                            AudioFormat.Encoding.PCM_SIGNED,
                            sourceFormat.sampleRate,
                            16,
                            sourceFormat.channels,
                            sourceFormat.channels * 2,
                            sourceFormat.sampleRate,
                            false
                        )
                        AudioSystem.getAudioInputStream(targetFormat, rawStream).use { converted ->
                            val data = converted.readBytes()
                            if (data.isEmpty()) null else LoadedPcm(converted.format, data)
                        }
                    } else {
                        val data = rawStream.readBytes()
                        if (data.isEmpty()) null else LoadedPcm(sourceFormat, data)
                    }
                }
            }
        } catch (_: Throwable) {
            null
        }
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
