package com.pitchpulse.app

import com.pitchpulse.app.data.model.HrCalibrationSource
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.data.model.UserSettings
import com.pitchpulse.app.domain.algorithm.MatchStatsCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HeartRateCalibrationTest {

    private fun pt(sec: Int, hr: Int, phase: Int = 1): TrackPoint =
        TrackPoint(t = sec * 1_000L, lat = 22.5431, lng = 113.9420, hr = hr, p = phase)

    @Test
    fun `detectSustainedPeakHr detects 10s sustained sprint peak`() {
        val points = buildList {
            for (s in 0..5) add(pt(s, 160))
            for (s in 6..15) add(pt(s, 195))
            for (s in 16..20) add(pt(s, 165))
        }
        assertEquals(195, MatchStatsCalculator.detectSustainedPeakHr(points))
    }

    @Test
    fun `detectSustainedPeakHr rejects brief 2s optical spike`() {
        val points = (0..20).map { s ->
            val hr = if (s == 10 || s == 11) 216 else 160
            pt(s, hr)
        }
        assertEquals(160, MatchStatsCalculator.detectSustainedPeakHr(points))
    }

    @Test
    fun `detectSustainedPeakHr ignores paused points and large gaps`() {
        val pausedOnlyHigh = buildList {
            for (s in 0..12) add(pt(s, 155, phase = 1))
            for (s in 13..25) add(pt(s, 198, phase = TrackPoint.PHASE_PAUSED))
        }
        assertEquals(155, MatchStatsCalculator.detectSustainedPeakHr(pausedOnlyHigh))

        val gappedHigh = listOf(0, 10, 20, 30, 40, 50).map { s -> pt(s, 198) }
        assertNull(MatchStatsCalculator.detectSustainedPeakHr(gappedHigh))
    }

    @Test
    fun `autoCalibratedMaxHr updates estimated and observed, respects manual, and enforces age upper cap`() {
        val estimated = UserSettings(
            age = 28,
            maxHr = 188,
            restingHr = 60,
            maxHrSource = HrCalibrationSource.ESTIMATED,
        )
        assertNull(estimated.autoCalibratedMaxHr(185))

        val observed1 = estimated.autoCalibratedMaxHr(196)
        assertNotNull(observed1)
        assertEquals(196, observed1!!.maxHr)
        assertEquals(HrCalibrationSource.OBSERVED, observed1.maxHrSource)

        val observed2 = observed1.autoCalibratedMaxHr(199)
        assertNotNull(observed2)
        assertEquals(199, observed2!!.maxHr)
        assertEquals(HrCalibrationSource.OBSERVED, observed2.maxHrSource)

        val capped = estimated.autoCalibratedMaxHr(250)
        assertNotNull(capped)
        assertEquals(218, capped!!.maxHr)

        val manual = estimated.copy(maxHr = 182, maxHrSource = HrCalibrationSource.MANUAL)
        assertNull(manual.autoCalibratedMaxHr(200))
    }

    @Test
    fun `Karvonen HRR and percent MaxHR zone boundaries align with zoneIndex`() {
        val pctSettings = UserSettings(maxHr = 200, restingHr = 60, useKarvonenHrr = false)
        assertEquals(listOf(100, 120, 140, 160, 180), (0..4).map { pctSettings.zoneLowerBoundBpm(it) })
        val pctCalc = MatchStatsCalculator(MatchStatsCalculator.Config.from(pctSettings))
        assertEquals(-1, pctCalc.zoneIndex(99))
        assertEquals(0, pctCalc.zoneIndex(100))
        assertEquals(2, pctCalc.zoneIndex(159))
        assertEquals(3, pctCalc.zoneIndex(160))
        assertEquals(4, pctCalc.zoneIndex(180))

        val hrrSettings = UserSettings(maxHr = 200, restingHr = 60, useKarvonenHrr = true)
        assertEquals(listOf(130, 144, 158, 172, 186), (0..4).map { hrrSettings.zoneLowerBoundBpm(it) })
        val hrrCalc = MatchStatsCalculator(MatchStatsCalculator.Config.from(hrrSettings))
        assertEquals(-1, hrrCalc.zoneIndex(129))
        assertEquals(0, hrrCalc.zoneIndex(130))
        assertEquals(0, hrrCalc.zoneIndex(143))
        assertEquals(1, hrrCalc.zoneIndex(144))
        assertEquals(2, hrrCalc.zoneIndex(158))
        assertEquals(3, hrrCalc.zoneIndex(172))
        assertEquals(4, hrrCalc.zoneIndex(186))
    }
}
