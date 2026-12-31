package com.clotube.desktop.data

import com.clotube.desktop.chat.WatchPartyChatSoundPlayer
import com.clotube.desktop.media.VideoEngineType
import com.clotube.desktop.ui.components.KillfeedAction
import com.clotube.desktop.ui.components.KillfeedScheduler
import com.clotube.desktop.ui.components.WatchPartyViewerNotification
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AccessibilityWatchPartySettingsTest {

    @Test
    fun resetWatchPartyDefaultsPreservesOtherSettingsTabs() {
        val original = DesktopAppSettings.state
        try {
            DesktopAppSettings.update(persist = false) {
                copy(
                    autoSyncHistory = false,
                    videoEngine = VideoEngineType.LIBMPV,
                    hardwareAcceleration = false,
                    subtitleScalePercent = 150,
                    watchPartyNickname = "CinemaFan",
                    chatDisplayMode = ChatDisplayMode.COMPACT,
                    chatGroupSpacingDp = 16,
                    chatTextScalePercent = 200,
                    chatBackdropOpacity = ChatBackdropOpacity.HIGH_CONTRAST,
                    chatShowTimestampBadges = false,
                    chatNotificationMode = ChatNotificationMode.MENTIONS_ONLY,
                    chatPlaybackTelemetryToasts = false,
                    chatToastDurationSec = 15,
                    chatNotificationSound = ChatNotificationSound.MUTED,
                    chatCustomSoundPath = "C:\\temp\\custom.wav",
                    chatCustomSoundName = "custom.wav",
                    chatShowTypingIndicator = false,
                    chatAutoConvertShortcodes = false,
                    chatAutoOpenOnJoin = true,
                    chatPreferredAdapter = "100.64.0.10",
                    chatHeapCapMb = 1024,
                    chatMediaQuotaMb = 500,
                    chatRequireApprovalDefault = false,
                    chatKeepHistoryOnExit = true,
                    chatKeepMediaOnExit = true,
                    chatNotificationsEnabled = true,
                    chatSoundMuted = true
                )
            }

            DesktopAppSettings.resetWatchPartyDefaults(persist = false)
            val after = DesktopAppSettings.state

            // Non-Watch-Party settings must stay untouched
            assertFalse(after.autoSyncHistory)
            assertEquals(VideoEngineType.LIBMPV, after.videoEngine)
            assertFalse(after.hardwareAcceleration)
            assertEquals(150, after.subtitleScalePercent)

            // Watch Party / Accessibility defaults must be restored
            assertEquals("", after.watchPartyNickname)
            assertEquals(ChatDisplayMode.DEFAULT, after.chatDisplayMode)
            assertEquals(8, after.chatGroupSpacingDp)
            assertEquals(100, after.chatTextScalePercent)
            assertEquals(ChatBackdropOpacity.BALANCED, after.chatBackdropOpacity)
            assertTrue(after.chatShowTimestampBadges)
            assertEquals(ChatNotificationMode.ALL_MESSAGES, after.chatNotificationMode)
            assertTrue(after.chatPlaybackTelemetryToasts)
            assertEquals(5, after.chatToastDurationSec)
            assertEquals(ChatNotificationSound.DEFAULT_CHIME, after.chatNotificationSound)
            assertEquals("", after.chatCustomSoundPath)
            assertEquals("", after.chatCustomSoundName)
            assertTrue(after.chatShowTypingIndicator)
            assertTrue(after.chatAutoConvertShortcodes)
            assertFalse(after.chatAutoOpenOnJoin)
            assertEquals("", after.chatPreferredAdapter)
            assertEquals(500, after.chatHeapCapMb)
            assertEquals(100, after.chatMediaQuotaMb)
            assertTrue(after.chatRequireApprovalDefault)
            assertFalse(after.chatKeepHistoryOnExit)
            assertFalse(after.chatKeepMediaOnExit)
            assertTrue(after.chatNotificationsEnabled)
            assertFalse(after.chatSoundMuted)
        } finally {
            DesktopAppSettings.update(persist = false) { original }
        }
    }

    @Test
    fun sanitizePreferredAdapterRejectsWildcardAndWhitespace() {
        assertEquals("", DesktopAppSettings.sanitizePreferredAdapter(null))
        assertEquals("", DesktopAppSettings.sanitizePreferredAdapter(""))
        assertEquals("", DesktopAppSettings.sanitizePreferredAdapter("   "))
        assertEquals("", DesktopAppSettings.sanitizePreferredAdapter("0.0.0.0"))
        assertEquals("", DesktopAppSettings.sanitizePreferredAdapter("::"))
        assertEquals("", DesktopAppSettings.sanitizePreferredAdapter("192.168.1.5 extra"))
        assertEquals("192.168.1.42", DesktopAppSettings.sanitizePreferredAdapter(" 192.168.1.42 "))
        assertEquals("100.88.12.3", DesktopAppSettings.sanitizePreferredAdapter("100.88.12.3"))
    }

    @Test
    fun shouldEmitChatNotificationRespectsAllThreeModes() {
        assertTrue(DesktopAppSettings.shouldEmitChatNotification(ChatNotificationMode.ALL_MESSAGES, taggedForMe = false))
        assertTrue(DesktopAppSettings.shouldEmitChatNotification(ChatNotificationMode.ALL_MESSAGES, taggedForMe = true))
        assertFalse(DesktopAppSettings.shouldEmitChatNotification(ChatNotificationMode.MENTIONS_ONLY, taggedForMe = false))
        assertTrue(DesktopAppSettings.shouldEmitChatNotification(ChatNotificationMode.MENTIONS_ONLY, taggedForMe = true))
        assertFalse(DesktopAppSettings.shouldEmitChatNotification(ChatNotificationMode.OFF, taggedForMe = false))
        assertFalse(DesktopAppSettings.shouldEmitChatNotification(ChatNotificationMode.OFF, taggedForMe = true))
    }

    @Test
    fun killfeedSchedulerUpdateHoldDurationAppliesToSubsequentSpawns() {
        val scheduler = KillfeedScheduler(
            enterSlideDurationMs = 300L,
            enterStaggerMs = 50L,
            holdDurationMs = 3000L,
            holdBurstDurationMs = 1500L
        )
        scheduler.updateHoldDuration(holdMs = 10_000L)
        scheduler.enqueue(WatchPartyViewerNotification(1L, "Maya", isJoin = true))

        val spawn = scheduler.tick(1000L)
        assertTrue(spawn.singleOrNull() is KillfeedAction.Spawn)

        // Should still be visible past the old 3s hold + 300ms enter slide (4300ms)
        assertTrue(scheduler.tick(5000L).isEmpty())
        assertTrue(scheduler.tick(11_299L).isEmpty())

        // Should begin exiting once 1000 + 300 + 10000 = 11300ms is reached
        val exit = scheduler.tick(11_300L)
        assertEquals(listOf(KillfeedAction.BeginExit(1L)), exit)
    }

    @Test
    fun textScaleSupportsFull20To200PercentBounds() {
        val original = DesktopAppSettings.state
        try {
            DesktopAppSettings.update(persist = false) { copy(chatTextScalePercent = 20) }
            assertEquals(20, DesktopAppSettings.state.chatTextScalePercent)

            DesktopAppSettings.update(persist = false) { copy(chatTextScalePercent = 200) }
            assertEquals(200, DesktopAppSettings.state.chatTextScalePercent)
        } finally {
            DesktopAppSettings.update(persist = false) { original }
        }
    }

    @Test
    fun customNotificationSoundValidatesInstallsAndClearsSafely() {
        val tempRoot = Files.createTempDirectory("clotube-sound-test").toFile()
        val managedDir = File(tempRoot, "managed-sounds")
        try {
            // 1. Valid 0.25s PCM WAV installs cleanly into managedDir
            val goodWav = File(tempRoot, "my_ping.wav")
            writeTestWav(goodWav, durationSec = 0.25)
            val installOk = WatchPartyChatSoundPlayer.installCustomSoundFile(goodWav, targetDir = managedDir)
            assertTrue(installOk is WatchPartyChatSoundPlayer.CustomSoundInstallResult.Success)
            val success = installOk as WatchPartyChatSoundPlayer.CustomSoundInstallResult.Success
            assertEquals("my_ping.wav", success.displayName)
            assertTrue(File(success.managedPath).exists())
            assertTrue(success.durationMs in 200L..350L)
            assertTrue(WatchPartyChatSoundPlayer.isCustomSoundFileAvailable(success.managedPath))

            // 2. Unsupported extension rejected
            val badMp3 = File(tempRoot, "alert.mp3").apply { writeBytes(ByteArray(32)) }
            val mp3Res = WatchPartyChatSoundPlayer.installCustomSoundFile(badMp3, targetDir = managedDir)
            assertTrue(mp3Res is WatchPartyChatSoundPlayer.CustomSoundInstallResult.Error)

            // 3. Corrupt WAV rejected
            val corruptWav = File(tempRoot, "corrupt.wav").apply { writeText("not a wav file") }
            val corruptRes = WatchPartyChatSoundPlayer.installCustomSoundFile(corruptWav, targetDir = managedDir)
            assertTrue(corruptRes is WatchPartyChatSoundPlayer.CustomSoundInstallResult.Error)

            // 4. Too-long WAV (> 10s) rejected
            val longWav = File(tempRoot, "long.wav")
            writeTestWav(longWav, durationSec = 10.5, sampleRate = 8000f)
            val longRes = WatchPartyChatSoundPlayer.installCustomSoundFile(longWav, targetDir = managedDir)
            assertTrue(longRes is WatchPartyChatSoundPlayer.CustomSoundInstallResult.Error)

            // 5. clearCustomSoundFile deletes managed copy but NEVER deletes external files
            WatchPartyChatSoundPlayer.clearCustomSoundFile(success.managedPath, targetDir = managedDir)
            assertFalse(File(success.managedPath).exists())
            assertFalse(WatchPartyChatSoundPlayer.isCustomSoundFileAvailable(success.managedPath))

            WatchPartyChatSoundPlayer.clearCustomSoundFile(goodWav.absolutePath, targetDir = managedDir)
            assertTrue(goodWav.exists(), "clearCustomSoundFile must never delete files outside managedDir")
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun writeTestWav(file: File, durationSec: Double, sampleRate: Float = 22050f) {
        val frames = (sampleRate * durationSec).toInt()
        val format = AudioFormat(sampleRate, 16, 1, true, false)
        val pcm = ByteArray(frames * 2)
        for (i in 0 until frames) {
            val sample = (sin(2.0 * PI * 440.0 * i / sampleRate) * 12000.0).toInt().toShort()
            pcm[i * 2] = (sample.toInt() and 0xFF).toByte()
            pcm[i * 2 + 1] = ((sample.toInt() ushr 8) and 0xFF).toByte()
        }
        AudioInputStream(ByteArrayInputStream(pcm), format, frames.toLong()).use { ais ->
            AudioSystem.write(ais, AudioFileFormat.Type.WAVE, file)
        }
    }
}
