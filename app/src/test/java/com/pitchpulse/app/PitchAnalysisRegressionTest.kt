package com.pitchpulse.app

import com.pitchpulse.app.data.model.AttackSection
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.data.model.resumeAttackSection
import com.pitchpulse.app.data.model.withInitialAttack
import com.pitchpulse.app.domain.algorithm.MatchStatsCalculator
import com.pitchpulse.app.domain.algorithm.PitchOccupancy
import com.pitchpulse.app.domain.algorithm.PitchProjector
import com.pitchpulse.app.domain.algorithm.ProjectedPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PitchAnalysisRegressionTest {
    private val pitch = PitchConfig("test", "测试球场", 5, 30.0, 110.0, 40f, 20f, 90f)
    private val projector = PitchProjector(pitch)
    private val calculator = MatchStatsCalculator()

    @Test
    fun reliableZeroSpeedRejectsStationaryPositionJitter() {
        val points = (0..60).map { index ->
            point(index * 1000L, if (index % 2 == 0) 0.4 else 0.425, 0.5, speedValid = true)
        }
        assertEquals(0f, calculator.analyze(points, pitch = pitch).stats.totalDistanceMeters, 0f)
        val withoutSpeed = points.map { it.copy(spdValid = false) }
        assertTrue(calculator.analyze(withoutSpeed, pitch = pitch).stats.totalDistanceMeters > 50f)
    }

    @Test
    fun leavingThePitchBreaksDistanceAndHeatmapTime() {
        val points = listOf(point(1000, 0.4, 0.01), point(2000, 0.45, -0.075), point(10000, 0.4, 0.01))
        val analysis = calculator.analyze(points, pitch = pitch)
        assertEquals(2, analysis.clean.size)
        assertTrue(analysis.clean.last().segmentStart)
        assertEquals(0f, analysis.stats.totalDistanceMeters, 0f)
        val unbounded = calculator.clean(points)
        val clippedAfterEnhancement = calculator.keepOnPitch(unbounded, pitch)
        assertEquals(0f, calculator.analyzeFromClean(points, clippedAfterEnhancement).stats.totalDistanceMeters, 0f)
        for (clean in listOf(analysis.clean, unbounded, clippedAfterEnhancement)) {
            val last = projector.project(clean, false).last()
            assertTrue(last.breakBefore)
            assertEquals(1f, last.weight, 0f)
        }
    }

    @Test
    fun arbitrarySectionsAlignByTheirSelectedDirections() {
        val points = listOf(
            point(1000, 0.8, 0.7),
            point(5000, 0.2, 0.3),
            point(9000, 0.8, 0.7),
        )
        val sections = listOf(AttackSection(1000, false), AttackSection(5000, true), AttackSection(9000, false))
        val aligned = projector.project(calculator.clean(points, pitch), false, attackSections = sections)
        assertEquals(3, aligned.size)
        for (p in aligned) {
            assertEquals(0.8f, p.nx, 1e-5f)
            assertEquals(0.7f, p.ny, 1e-5f)
            assertTrue(p.breakBefore)
        }
        val occupancy = requireNotNull(PitchOccupancy.from(aligned))
        assertEquals(1f, occupancy.rows[2][4], 0f)
        assertEquals(1f, occupancy.thirds.last(), 0f)
        assertEquals(1f, occupancy.lanes.last(), 0f)
    }

    @Test
    fun pitchOccupancyUsesSecondsAndExcludesNearLineOutsidePoints() {
        val points = listOf(
            projected(0f, 0f, 1f),
            projected(0.5f, 0.5f, 4f),
            projected(1f, 1f, 5f),
            projected(0.8f, -0.01f, 9f),
            projected(1.05f, 0.5f, 5f),
        )
        val occupancy = requireNotNull(PitchOccupancy.from(points))
        assertEquals(listOf(0.1f, 0.4f, 0.5f), occupancy.thirds)
        assertEquals(listOf(0.1f, 0.4f, 0.5f), occupancy.lanes)
        assertEquals(0.1f, occupancy.rows[0][0], 0f)
        assertEquals(0.4f, occupancy.rows[1][3], 0f)
        assertEquals(0.5f, occupancy.rows[2][5], 0f)
        assertEquals(1f, occupancy.rows.sumOf { it.sum().toDouble() }.toFloat(), 1e-6f)
    }

    @Test
    fun pitchOccupancyHasNoResultWithoutValidTime() {
        assertNull(PitchOccupancy.from(emptyList()))
        assertNull(PitchOccupancy.from(listOf(
            projected(0.5f, 1.01f, 1f),
            projected(0.5f, 0.5f, 0f),
            projected(0.5f, 0.5f, Float.NaN),
        )))
        assertNotNull(PitchOccupancy.from(listOf(projected(0.5f, 0.5f, 1f))))
    }

    @Test
    fun deferredPitchUsesTheKickoffEndAndEveryRecordedSwitch() {
        val relative = listOf(AttackSection(1000, false))
            .resumeAttackSection(2500, switchedEnds = true)
            .resumeAttackSection(4500, switchedEnds = false)
            .resumeAttackSection(6500, switchedEnds = true)
        val sections = relative.withInitialAttack(true, start = 3000, secondHalfStart = 6500, swappedSides = false)
        assertEquals(listOf(1000L, 2500L, 4500L, 6500L), sections.map { it.startTimeMs })
        assertEquals(listOf(true, false, false, true), sections.map { it.attackLeft })
        // The first useful GPS point can arrive after a switch. Rebinding the field preserves that switch.
        val gps = listOf(point(3000, 0.7, 0.7), point(7000, 0.3, 0.3))
        val projected = projector.project(calculator.clean(gps, pitch), false, attackSections = sections)
        assertEquals(2, projected.size)
        projected.forEach {
            assertEquals(0.7f, it.nx, 1e-5f)
            assertEquals(0.7f, it.ny, 1e-5f)
        }
        assertEquals(1f, requireNotNull(PitchOccupancy.from(projected)).rows[2][4], 0f)
        assertEquals(relative, sections.withInitialAttack(false, start = 3000, secondHalfStart = 6500, swappedSides = false))
    }

    @Test
    fun assigningLegacyTrackUsesItsRecordedHalfAndSwapSetting() {
        val sections = emptyList<AttackSection>()
        assertEquals(listOf(AttackSection(1000, true), AttackSection(2000, false)),
            sections.withInitialAttack(true, start = 1000, secondHalfStart = 2000, swappedSides = true))
        assertEquals(listOf(AttackSection(1000, true)),
            sections.withInitialAttack(true, start = 1000, secondHalfStart = 2000, swappedSides = false))
    }

    private fun projected(nx: Float, ny: Float, seconds: Float) =
        ProjectedPoint(nx, ny, TrackPoint.PHASE_FIRST_HALF, 0f, 0, false, seconds)

    private fun point(time: Long, nx: Double, ny: Double, speedValid: Boolean = false): TrackPoint {
        val (lat, lng) = projector.denormalize(nx, ny)
        return TrackPoint(t = time, lat = lat, lng = lng, acc = 2f, spd = 0f, spdValid = speedValid)
    }
}
