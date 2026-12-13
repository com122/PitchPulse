package com.pitchpulse.app

import com.pitchpulse.app.data.file.TrackFileStore
import com.pitchpulse.app.data.local.MatchEntity
import com.pitchpulse.app.data.local.newMatchEntity
import com.pitchpulse.app.data.local.toStats
import com.pitchpulse.app.data.model.EnhancementSettings
import com.pitchpulse.app.data.model.MatchSource
import com.pitchpulse.app.data.model.MatchStats
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.data.model.UserSettings
import com.pitchpulse.app.domain.algorithm.AccuracyEnhancer
import com.pitchpulse.app.domain.algorithm.GeoMath
import com.pitchpulse.app.domain.algorithm.MatchStatsCalculator
import com.pitchpulse.app.domain.algorithm.PitchMarkings
import com.pitchpulse.app.domain.algorithm.ProjectedPoint
import com.pitchpulse.app.ui.detail.computePitchThirdShares
import com.pitchpulse.app.ui.pitches.GpsSample
import com.pitchpulse.app.ui.pitches.fitCornersFromPerimeter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AuditRegressionTest {

    @Test
    fun `#04 atomic TrackFileStore overwrites cleanly with zero leftover tmp files`() = runTest {
        val dir = Files.createTempDirectory("pp-atomic").toFile()
        val store = TrackFileStore(dir)
        val initial = (0 until 10).map { i ->
            TrackPoint(t = 1_700_000_000_000L + i * 1_000L, lat = 22.543 + i * 1e-5, lng = 113.942, p = 1)
        }
        val replacement = (0 until 20).map { i ->
            TrackPoint(t = 1_700_000_000_000L + i * 1_000L, lat = 22.544 + i * 1e-5, lng = 113.943, p = 1, spo2 = if (i == 5) 98 else null)
        }
        store.write("m1", initial)
        store.write("m1", replacement)

        val readBack = store.read("m1")
        assertEquals(20, readBack.size)
        assertEquals(98, readBack[5].spo2)
        val tracksDir = dir.resolve("tracks")
        val tmpFiles = tracksDir.listFiles { f -> f.name.endsWith(".tmp") }.orEmpty()
        assertTrue("expected zero leftover .tmp files, found ${tmpFiles.map { it.name }}", tmpFiles.isEmpty())
    }

    @Test
    fun `#07 pause within same half forces segmentStart and never bridges distance or sprints`() {
        val pitch = PitchConfig("p1", "Test", 7, 22.5431, 113.9420, 60f, 40f, 0f)
        val calc = MatchStatsCalculator(MatchStatsCalculator.Config.from(UserSettings()))
        val pts = ArrayList<TrackPoint>()
        val t0 = 1_700_000_000_000L
        // 15 seconds running north (10m..15m north)
        for (i in 0 until 15) {
            val ll = GeoMath.fromLocal(0.0, i * 3.0, pitch.centerLat, pitch.centerLng)
            pts += TrackPoint(t = t0 + i * 1_000L, lat = ll[0], lng = ll[1], acc = 3f, spd = 6.5f, spdValid = true, p = 1)
        }
        // 4 seconds short pause (under maxGapMs 10s, even with terrible accuracy acc=50f!)
        for (i in 15 until 19) {
            val ll = GeoMath.fromLocal(0.0, 42.0, pitch.centerLat, pitch.centerLng)
            pts += TrackPoint(t = t0 + i * 1_000L, lat = ll[0], lng = ll[1], acc = 50f, spd = 0f, spdValid = true, p = TrackPoint.PHASE_PAUSED)
        }
        // Resume same half p=1 20m away
        for (i in 19 until 35) {
            val ll = GeoMath.fromLocal(20.0, 42.0 + (i - 19) * 3.0, pitch.centerLat, pitch.centerLng)
            pts += TrackPoint(t = t0 + i * 1_000L, lat = ll[0], lng = ll[1], acc = 3f, spd = 6.5f, spdValid = true, p = 1)
        }

        val clean = calc.clean(pts)
        val resumeIdx = clean.indexOfFirst { it.point.t >= t0 + 19_000L }
        assertTrue(resumeIdx > 0)
        assertTrue("first point after same-half pause must be segmentStart", clean[resumeIdx].segmentStart)
        assertEquals(0f, clean[resumeIdx].countedStepMeters, 1e-6f)
        assertEquals(0L, clean[resumeIdx].dtMs)

        // Enhanced pipeline must also break cleanly across PHASE_PAUSED with bad acc
        val enhancer = AccuracyEnhancer(EnhancementSettings(tierA = false, tierC = true, tierD = false), calc)
        val enhanced = enhancer.run(pts, pitch, reference = null)
        val enhResumeIdx = enhanced.clean.indexOfFirst { it.point.t >= t0 + 19_000L }
        assertTrue(enhResumeIdx > 0)
        assertTrue("enhanced pipeline must break at pause", enhanced.clean[enhResumeIdx].segmentStart)
        assertEquals(0f, enhanced.clean[enhResumeIdx].countedStepMeters, 1e-6f)
    }

    @Test
    fun `#08 explicit zero speed spdValid=true preserves 0 while spdValid=false and null fall back to derived`() {
        val calc = MatchStatsCalculator(MatchStatsCalculator.Config.from(UserSettings()))
        val t0 = 1_700_000_000_000L
        val lat0 = 22.5431
        val lng0 = 113.9420

        // Explicit valid zero speed despite 2m GPS jitter between samples
        val validZeroPts = (0 until 10).map { i ->
            val eastJitter = if (i % 2 == 0) 0.0 else 2.0
            val ll = GeoMath.fromLocal(eastJitter, 0.0, lat0, lng0)
            TrackPoint(t = t0 + i * 1_000L, lat = ll[0], lng = ll[1], acc = 4f, spd = 0f, spdValid = true, p = 1)
        }
        val cleanValidZero = calc.clean(validZeroPts)
        assertTrue("spdValid=true with spd=0f must keep speedMs == 0", cleanValidZero.all { it.speedMs == 0f })

        // Explicit invalid device speed (spdValid=false) uses derived (> 0)
        val invalidSpdPts = (0 until 10).map { i ->
            val ll = GeoMath.fromLocal(i * 3.0, 0.0, lat0, lng0)
            TrackPoint(t = t0 + i * 1_000L, lat = ll[0], lng = ll[1], acc = 4f, spd = 0f, spdValid = false, p = 1)
        }
        val cleanInvalid = calc.clean(invalidSpdPts)
        assertTrue("spdValid=false must derive speed from positions", cleanInvalid[4].speedMs > 2.0f)

        // Legacy missing flag (spdValid=null, spd=0f) falls back to derived (> 0)
        val legacyPts = (0 until 10).map { i ->
            val ll = GeoMath.fromLocal(i * 3.0, 0.0, lat0, lng0)
            TrackPoint(t = t0 + i * 1_000L, lat = ll[0], lng = ll[1], acc = 4f, spd = 0f, spdValid = null, p = 1)
        }
        val cleanLegacy = calc.clean(legacyPts)
        assertTrue("legacy spdValid=null with spd=0f must derive speed", cleanLegacy[4].speedMs > 2.0f)
    }

    @Test
    fun `#09 half-match analysis scopes rawPointCount and SpO2 to selected phase`() {
        val calc = MatchStatsCalculator(MatchStatsCalculator.Config.from(UserSettings()))
        val t0 = 1_700_000_000_000L
        val pts = ArrayList<TrackPoint>()
        for (i in 0 until 20) {
            val ll = GeoMath.fromLocal(i * 2.0, 0.0, 22.5431, 113.9420)
            pts += TrackPoint(t = t0 + i * 1_000L, lat = ll[0], lng = ll[1], acc = 4f, spd = 2f, p = 1, spo2 = if (i == 5) 99 else null)
        }
        for (i in 20 until 32) {
            val ll = GeoMath.fromLocal(40.0 + (i - 20) * 2.0, 0.0, 22.5431, 113.9420)
            pts += TrackPoint(t = t0 + (i + 120) * 1_000L, lat = ll[0], lng = ll[1], acc = 4f, spd = 2f, p = 2, spo2 = if (i == 22) 95 else null)
        }

        val firstHalf = calc.analyze(pts, TrackPoint.PHASE_FIRST_HALF).stats
        val secondHalf = calc.analyze(pts, TrackPoint.PHASE_SECOND_HALF).stats
        assertEquals(20, firstHalf.rawPointCount)
        assertEquals(99, firstHalf.avgSpo2)
        assertEquals(99, firstHalf.minSpo2)

        assertEquals(12, secondHalf.rawPointCount)
        assertEquals(95, secondHalf.avgSpo2)
        assertEquals(95, secondHalf.minSpo2)
    }

    @Test
    fun `#10 penalty-box rectangle puts corner flanks in midfield and ignores out-of-bounds`() {
        val markings = PitchMarkings.forPitch(7, 60f, 40f) // penalty depth 12m (0.20), width 26m (0.65 -> ny in 0.175..0.825)
        val pts = listOf(
            ProjectedPoint(0.10f, 0.50f, 1, 2f, 0, breakBefore = false, weight = 1f), // own penalty box
            ProjectedPoint(0.10f, 0.05f, 1, 2f, 1, breakBefore = false, weight = 1f), // own corner flag outside box width -> midfield
            ProjectedPoint(0.90f, 0.95f, 1, 2f, 2, breakBefore = false, weight = 1f), // opp corner flag outside box width -> midfield
            ProjectedPoint(0.90f, 0.50f, 1, 2f, 3, breakBefore = false, weight = 1f), // opp penalty box
            ProjectedPoint(-0.10f, 0.50f, 1, 2f, 4, breakBefore = false, weight = 5f), // OOB -> ignored
            ProjectedPoint(0.50f, 1.15f, 1, 2f, 5, breakBefore = false, weight = 5f), // OOB -> ignored
        )
        val shares = computePitchThirdShares(pts, markings)
        assertTrue(shares.valid)
        assertEquals(0.25f, shares.own, 1e-4f)
        assertEquals(0.50f, shares.midfield, 1e-4f)
        assertEquals(0.25f, shares.attack, 1e-4f)
    }

    @Test
    fun `#12 fitCornersFromPerimeter accepts closed rectangle and rejects open lines or L-shapes`() {
        val lat0 = 22.5431
        val lng0 = 113.9420
        fun sampleAt(e: Double, n: Double, idx: Int, acc: Float = 4f): GpsSample {
            val ll = GeoMath.fromLocal(e, n, lat0, lng0)
            return GpsSample(ll[0], ll[1], acc, 1_700_000_000_000L + idx * 1_000L)
        }

        // Closed 40x25m perimeter walk
        val closedRect = listOf(
            sampleAt(0.0, 0.0, 0),
            sampleAt(20.0, 0.0, 1),
            sampleAt(40.0, 0.0, 2),
            sampleAt(40.0, 12.5, 3),
            sampleAt(40.0, 25.0, 4),
            sampleAt(20.0, 25.0, 5),
            sampleAt(0.0, 25.0, 6),
            sampleAt(0.0, 12.5, 7),
            sampleAt(1.0, 0.5, 8),
        )
        val fitted = fitCornersFromPerimeter(closedRect)
        assertNotNull("closed 40x25 perimeter must succeed", fitted)
        assertEquals(4, fitted!!.size)

        // Open L-shape (fails closure)
        val openL = listOf(
            sampleAt(0.0, 0.0, 0),
            sampleAt(15.0, 0.0, 1),
            sampleAt(30.0, 0.0, 2),
            sampleAt(40.0, 0.0, 3),
            sampleAt(40.0, 8.0, 4),
            sampleAt(40.0, 16.0, 5),
            sampleAt(40.0, 22.0, 6),
            sampleAt(40.0, 25.0, 7),
        )
        assertNull("open L-shape walk must be rejected", fitCornersFromPerimeter(openL))

        // Out-and-back boomerang along an L (closed at start, but missing 4th corner (0, 25))
        val lBoomerang = openL + openL.reversed().mapIndexed { k, s -> s.copy(timeMs = s.timeMs + (10 + k) * 1000L) }
        assertNull("L-shaped out-and-back missing 4th corner must be rejected", fitCornersFromPerimeter(lBoomerang))

        // Low-accuracy samples (>15m) rejected
        val lowAcc = closedRect.map { it.copy(accuracyMeters = 25f) }
        assertNull("low-accuracy walk >15m must be rejected", fitCornersFromPerimeter(lowAcc))
    }

    @Test
    fun `#14 final 5-minute segment preserves actual durationMs so speed avoids 300s underestimation`() {
        val calc = MatchStatsCalculator(MatchStatsCalculator.Config.from(UserSettings()))
        val t0 = 1_700_000_000_000L
        val pts = ArrayList<TrackPoint>()
        // 60 seconds running at 3 m/s (10.8 km/h) = 180m in a single partial bucket
        for (i in 0..60) {
            val ll = GeoMath.fromLocal(i * 3.0, 0.0, 22.5431, 113.9420)
            pts += TrackPoint(t = t0 + i * 1_000L, lat = ll[0], lng = ll[1], acc = 3f, spd = 3f, spdValid = true, p = 1)
        }
        val stats = calc.analyze(pts).stats
        assertEquals(1, stats.segments.size)
        val seg = stats.segments[0]
        assertEquals(60_000L, seg.durationMs)
        val avgSpeedKmh = (seg.distanceMeters / (seg.durationMs / 1000f)) * 3.6f
        assertTrue("expected ~10.8 km/h average speed, got $avgSpeedKmh", avgSpeedKmh in 9.5f..11.5f)
    }

    @Test
    fun `#15 persisted caloriesKcal in MatchEntity is preserved and legacy -1 falls back`() {
        val stats = MatchStats(
            totalDistanceMeters = 5000f,
            effectiveDurationMs = 3_600_000L,
            avgHr = 155,
            caloriesKcal = 912, // e.g. custom heavy user weight & older age
            avgSpo2 = 98,
            minSpo2 = 96,
        )
        val entity = newMatchEntity(
            id = "m1",
            pitchId = "p1",
            startTime = 1_000L,
            endTime = 3_601_000L,
            source = MatchSource.WATCH,
            position = null,
            trackFileName = "m1.jsonl",
            stats = stats,
        )
        val loadedStats = entity.toStats()
        assertEquals(912, loadedStats.caloriesKcal)
        assertEquals(98, loadedStats.avgSpo2)
        assertEquals(96, loadedStats.minSpo2)

        val legacy = entity.copy(caloriesKcal = -1)
        val legacyStats = legacy.toStats()
        assertTrue("legacy row (-1) must fall back to summary estimator", legacyStats.caloriesKcal > 0)
        assertTrue(legacyStats.caloriesKcal != 912)
    }
}
