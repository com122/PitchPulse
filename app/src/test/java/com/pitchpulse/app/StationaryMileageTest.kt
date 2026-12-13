package com.pitchpulse.app

import com.pitchpulse.app.data.model.EnhancementSettings
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.domain.algorithm.AccuracyEnhancer
import com.pitchpulse.app.domain.algorithm.EnhancementLayer
import com.pitchpulse.app.domain.algorithm.GeoMath
import com.pitchpulse.app.domain.algorithm.MatchStatsCalculator
import com.pitchpulse.app.domain.algorithm.PitchProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StationaryMileageTest {
    private val calculator = MatchStatsCalculator()
    private val pitch = PitchConfig("stationary-test", "Test pitch", 7, 22.5431, 113.9420, 60f, 40f, 0f)

    private fun fix(second: Int, east: Double, speed: Float = 0.2f, valid: Boolean? = true): TrackPoint {
        val ll = GeoMath.fromLocal(east, 0.0, pitch.centerLat, pitch.centerLng)
        return TrackPoint(1_700_000_000_000L + second * 1_000L, ll[0], ll[1], acc = 5f, spd = speed, spdValid = valid)
    }

    @Test
    fun `confirmed stop removes jitter from raw and enhanced mileage but keeps heatmap time`() {
        val recorded = (0..44).map { i -> fix(i, if (i % 2 == 0) -1.0 else 1.0) }
        val raw = calculator.analyze(recorded, pitch = pitch)
        assertTrue(raw.clean.sumOf { it.rawStepMeters.toDouble() } > 50.0)
        assertEquals(0f, raw.stats.totalDistanceMeters, 1e-5f)
        val enhanced = AccuracyEnhancer(EnhancementSettings(), calculator)
            .run(recorded, pitch, reference = null, forceLayers = setOf(EnhancementLayer.C))
        for (clean in listOf(raw.clean, enhanced.clean)) {
            assertEquals(45, clean.size)
            assertTrue(clean.all { it.countedStepMeters == 0f })
            assertEquals(44_000L, clean.sumOf { it.dtMs })
            val heatmapPoints = PitchProjector(pitch).project(clean, swapSecondHalf = false)
            assertEquals(45, heatmapPoints.size)
            assertEquals(44.0, heatmapPoints.drop(1).sumOf { it.weight.toDouble() }, 1e-5)
        }
    }

    @Test
    fun `slow but sustained progress keeps mileage even below the low speed threshold`() {
        val reported = (0..20).map { i -> fix(i, i * 0.4 + (if (i % 2 == 0) -0.5 else 0.5), 0.4f) }
        val clean = calculator.clean(reported)
        val baseline = calculator.clean(reported.map { it.copy(spdValid = false) })
        assertTrue(clean.any { it.countedStepMeters > 0f })
        assertEquals(baseline.map { it.countedStepMeters }, clean.map { it.countedStepMeters })
    }

    @Test
    fun `missing device speed leaves jitter to the existing step filter`() {
        for (valid in listOf(null, false)) {
            val recorded = (0..24).map { i -> fix(i, if (i % 2 == 0) -1.0 else 1.0, 0f, valid) }
            val clean = calculator.clean(recorded)
            assertTrue(clean.drop(1).all { it.countedStepMeters > 1f })
        }
    }

    @Test
    fun `stops cannot bridge a pause or a GPS gap`() {
        fun jitter(second: Int) = fix(second, if (second % 2 == 0) -1.0 else 1.0)
        val early = (0..9).map(::jitter)
        val paused = jitter(10).copy(p = TrackPoint.PHASE_PAUSED)
        val resumed = (11..20).map(::jitter)
        val afterGap = (24..33).map(::jitter)
        val clean = calculator.clean(early + paused + resumed + afterGap)
        assertTrue("Each short stretch must retain mileage", clean.filter { it.dtMs == 1_000L }.all { it.countedStepMeters > 1f })
        val afterPause = clean.first { it.point.t == resumed.first().t }
        assertTrue(afterPause.segmentStart)
        assertEquals(0L, afterPause.dtMs)
    }
}
