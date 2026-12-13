package com.pitchpulse.app

import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.domain.algorithm.CleanPoint
import com.pitchpulse.app.domain.algorithm.HeatmapGenerator
import com.pitchpulse.app.domain.algorithm.PitchFrame
import com.pitchpulse.app.domain.algorithm.PitchMarkings
import com.pitchpulse.app.domain.algorithm.PitchProjector
import com.pitchpulse.app.domain.algorithm.ProjectedPoint
import com.pitchpulse.app.ui.detail.computePitchThirdShares
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeatmapGeneratorTest {

    private fun pt(nx: Float, ny: Float, breakBefore: Boolean = false, weight: Float = 1f) =
        ProjectedPoint(nx = nx, ny = ny, phase = 1, speedMs = 3f, cleanIndex = 0, breakBefore = breakBefore, weight = weight)

    @Test
    fun `grid dimensions are 240x160`() {
        assertEquals(240, HeatmapGenerator.GRID_W)
        assertEquals(160, HeatmapGenerator.GRID_H)
    }

    @Test
    fun `empty points yield zero density and transparent LUT entry`() = runTest {
        val density = HeatmapGenerator.density(emptyList(), 2.5f)
        assertEquals(HeatmapGenerator.GRID_W * HeatmapGenerator.GRID_H, density.size)
        assertTrue(density.all { it == 0f })
        assertEquals(0, HeatmapGenerator.LUT[0])
    }

    @Test
    fun `short consecutive strides interpolate while distant points do not bridge unvisited turf`() = runTest {
        // 1. Short consecutive stride (~2.88 cells apart, <= 4 cells) connects midpoint when continuous
        val continuousStride = listOf(pt(0.500f, 0.50f), pt(0.512f, 0.50f))
        val disconnectedStride = listOf(pt(0.500f, 0.50f), pt(0.512f, 0.50f, breakBefore = true))
        val dCont = HeatmapGenerator.density(continuousStride, 1.0f)
        val dDisc = HeatmapGenerator.density(disconnectedStride, 1.0f)
        val strideMidIdx = (0.50f * HeatmapGenerator.GRID_H).toInt() * HeatmapGenerator.GRID_W +
            (0.506f * HeatmapGenerator.GRID_W).toInt()
        assertTrue(
            "expected short-stride midpoint (${dCont[strideMidIdx]}) > disconnected midpoint (${dDisc[strideMidIdx]})",
            dCont[strideMidIdx] > dDisc[strideMidIdx],
        )

        // 2. Distant jump (48 cells apart, > 4 cells) leaves unvisited midpoint turf strictly 0
        val distantJump = listOf(pt(0.25f, 0.50f), pt(0.45f, 0.50f))
        val dJump = HeatmapGenerator.density(distantJump, 1.0f)
        val unvisitedMidIdx = (0.50f * HeatmapGenerator.GRID_H).toInt() * HeatmapGenerator.GRID_W +
            (0.35f * HeatmapGenerator.GRID_W).toInt()
        assertEquals(0f, dJump[unvisitedMidIdx], 1e-6f)
    }

    @Test
    fun `LUT is green-dominant across low-mid intensity and peak reaches crimson`() {
        val zeroAlpha = (HeatmapGenerator.LUT[0] ushr 24) and 0xFF
        assertEquals(0, zeroAlpha)

        for (idx in listOf(40, 100)) {
            val argb = HeatmapGenerator.LUT[idx]
            val a = (argb ushr 24) and 0xFF
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            assertTrue("LUT[$idx] should be visible, alpha=$a", a > 100)
            assertTrue("LUT[$idx] should be green-dominant ($r, $g, $b)", g > r && g > b)
        }

        val peakArgb = HeatmapGenerator.LUT[255]
        val pa = (peakArgb ushr 24) and 0xFF
        val pr = (peakArgb ushr 16) and 0xFF
        val pg = (peakArgb ushr 8) and 0xFF
        val pb = peakArgb and 0xFF
        assertEquals(255, pa)
        assertTrue("LUT[255] should be deep red ($pr, $pg, $pb)", pr > pg && pr > pb)
    }

    @Test
    fun `normalize cuts off faint Gaussian tail below 0_030 and preserves hot spots`() {
        val grid = FloatArray(HeatmapGenerator.GRID_W * HeatmapGenerator.GRID_H)
        for (i in 0 until 200) grid[i] = 1.0f
        grid[200] = 0.01f
        grid[201] = 0.35f
        val norm = HeatmapGenerator.normalize(grid)
        assertEquals(0f, norm[200], 1e-6f)
        assertTrue("expected norm[201] in 0.30..0.45, got ${norm[201]}", norm[201] in 0.30f..0.45f)
    }

    @Test
    fun `computePitchThirdShares delimits by penalty box line and invertAttackDirection swaps shares`() {
        val markings = PitchMarkings.forPitch(11, 105f, 68f) // penaltyAreaDepth = 16.5m (~0.1571), width = 40.32m (~0.593 -> ny in 0.2035..0.7965)
        val pts = listOf(
            pt(0.10f, 0.50f, weight = 1f), // own penalty box
            pt(0.25f, 0.50f, weight = 2f), // outside box -> midfield (NOT own third)
            pt(0.05f, 0.05f, weight = 1f), // corner flag outside box width -> midfield (#10)
            pt(0.90f, 0.50f, weight = 1f), // opponent penalty box
            pt(1.05f, 0.50f, weight = 10f), // out-of-bounds -> excluded (#10)
        )
        val shares = computePitchThirdShares(pts, markings)
        assertTrue(shares.valid)
        assertEquals(0.20f, shares.own, 1e-4f)
        assertEquals(0.60f, shares.midfield, 1e-4f)
        assertEquals(0.20f, shares.attack, 1e-4f)

        val pitch = PitchConfig("p1", "11v11", 11, 22.5431, 113.9420, 105f, 68f, 35f)
        val frame = PitchFrame(pitch)
        val llOwn = frame.latLng(frame.normalizedToEn(0.10, 0.50)[0], frame.normalizedToEn(0.10, 0.50)[1])
        val llAtt = frame.latLng(frame.normalizedToEn(0.90, 0.50)[0], frame.normalizedToEn(0.90, 0.50)[1])
        val clean = listOf(
            CleanPoint(TrackPoint(1_000L, llOwn[0], llOwn[1], p = TrackPoint.PHASE_FIRST_HALF), 3f, 2f, 2f, 3_000L, true),
            CleanPoint(TrackPoint(4_000L, llAtt[0], llAtt[1], p = TrackPoint.PHASE_FIRST_HALF), 3f, 2f, 2f, 1_000L, false),
        )
        val projector = PitchProjector(pitch)
        val normalProj = projector.project(clean, swapSecondHalf = false, invertAttackDirection = false)
        val invertedProj = projector.project(clean, swapSecondHalf = false, invertAttackDirection = true)
        assertEquals(2, normalProj.size)
        assertEquals(2, invertedProj.size)
        for (i in normalProj.indices) {
            assertEquals(1f, normalProj[i].nx + invertedProj[i].nx, 1e-3f)
            assertEquals(1f, normalProj[i].ny + invertedProj[i].ny, 1e-3f)
        }
        val sNorm = computePitchThirdShares(normalProj, markings)
        val sInv = computePitchThirdShares(invertedProj, markings)
        assertEquals(sNorm.own, sInv.attack, 1e-3f)
        assertEquals(sNorm.attack, sInv.own, 1e-3f)
    }
}
