package com.clotube.desktop.media

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibMpvTrackSwitchTest {

    @Test
    fun internalTrackSwitchSeekSuppressesSpinnerUnlessPausedForCacheOrUserSeek() {
        // Cached audio/subtitle switch triggers internal MPV_EVENT_SEEK with no pending user seek -> silent
        assertFalse(
            shouldShowBufferingOnMpvSeek(
                pendingSeekTargetMs = -1L,
                elapsedSinceTrackSwitchMs = 180L,
                pausedForCache = false
            )
        )
        // Real cache stall during track switch still shows spinner honestly
        assertTrue(
            shouldShowBufferingOnMpvSeek(
                pendingSeekTargetMs = -1L,
                elapsedSinceTrackSwitchMs = 180L,
                pausedForCache = true
            )
        )
        // Explicit user seek right after switching tracks still shows spinner
        assertTrue(
            shouldShowBufferingOnMpvSeek(
                pendingSeekTargetMs = 120_000L,
                elapsedSinceTrackSwitchMs = 180L,
                pausedForCache = false
            )
        )
        // Normal seek outside track-switch window shows spinner
        assertTrue(
            shouldShowBufferingOnMpvSeek(
                pendingSeekTargetMs = -1L,
                elapsedSinceTrackSwitchMs = MPV_TRACK_SWITCH_SPINNER_SUPPRESS_MS + 100L,
                pausedForCache = false
            )
        )
    }
}
