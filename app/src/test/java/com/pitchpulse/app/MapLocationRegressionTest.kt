package com.pitchpulse.app

import com.pitchpulse.app.ui.pitches.LiveMapLocation
import com.pitchpulse.app.ui.pitches.isUsableCalibrationFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapLocationRegressionTest {
    @Test
    fun markerUsesNewerFixAndExpires() {
        val first = LiveMapLocation(22.0, 113.0, 4f, 1_000L)
        val moved = first.copy(lat = 22.0001, elapsedRealtimeMs = 2_000L)
        assertTrue(moved.shouldReplace(first, 2_100L))
        assertFalse(first.shouldReplace(moved, 2_100L))
        assertEquals(1L, first.remainingMs(15_999L))
        assertEquals(0L, first.remainingMs(16_000L))
        assertFalse(first.shouldReplace(null, 16_000L))
    }

    @Test
    fun recentAccurateFixResistsACoarseJump() {
        val first = LiveMapLocation(22.0, 113.0, 4f, 1_000L)
        val coarse = first.copy(accuracyMeters = 38.9f, elapsedRealtimeMs = 2_000L)
        assertFalse(coarse.shouldReplace(first, 2_100L))
        assertTrue(coarse.copy(elapsedRealtimeMs = 6_000L).shouldReplace(first, 6_100L))
    }

    @Test
    fun calibrationRequiresFreshAndSufficientlyAccurateFixes() {
        val startedAt = 1_000L
        assertTrue(isUsableCalibrationFix(15f, 1_001L, startedAt))
        assertFalse(isUsableCalibrationFix(38.9f, 1_001L, startedAt))
        assertFalse(isUsableCalibrationFix(5f, 999L, startedAt))
        assertFalse(isUsableCalibrationFix(Float.NaN, 1_001L, startedAt))
        assertFalse(isUsableCalibrationFix(0f, 1_001L, startedAt))
    }
}
