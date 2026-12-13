package com.pitchpulse.app

import com.pitchpulse.app.data.model.EnhancementSettings
import com.pitchpulse.app.data.model.RefPlacement
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.data.model.UserSettings
import com.pitchpulse.app.domain.algorithm.AccuracyEnhancer
import com.pitchpulse.app.domain.algorithm.EnhancementLayer
import com.pitchpulse.app.domain.algorithm.EvaluationMode
import com.pitchpulse.app.domain.algorithm.MatchStatsCalculator
import com.pitchpulse.app.domain.simulation.GnssErrorSimulator
import com.pitchpulse.app.sim.Scenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Section 4.6: protocol metrics and automatic layer switching. */
class AccuracyEnhancerTest {

    @Test
    fun `protocol run with known point improves sideline and static metrics`() {
        val sc = Scenario.protocol("proto", 11, GnssErrorSimulator.Model.shared(Random(11)))
        val out = sc.run()
        val r = out.report
        println("protocol layers: " + r.layers.joinToString { "${it.layer}=${it.kept} (${it.reason})" })
        println("raw   : ${r.raw}")
        println("final : ${r.final}")
        assertEquals(EvaluationMode.PROTOCOL, r.mode)
        // 7-a-side lap ≈ 200 m ≈ 70 s of jogging; corners and turns are excluded from the labels.
        assertTrue(r.raw.sidelineCount > 40)
        assertTrue(r.raw.halfwayCount > 15)
        assertTrue(r.raw.zoneDwells >= 4)
        assertNotNull(r.final.sidelineP90)
        assertTrue("sideline P90 ${r.raw.sidelineP90} -> ${r.final.sidelineP90}", r.final.sidelineP90!! < r.raw.sidelineP90!! * 0.8)
        assertTrue("abs CEP95 ${r.raw.staticAbsCep95} -> ${r.final.staticAbsCep95}", r.final.staticAbsCep95!! < r.raw.staticAbsCep95!! * 0.8)
        assertTrue(EnhancementLayer.A_BIAS in r.activeLayers)
        assertTrue(EnhancementLayer.C in r.activeLayers)
    }

    @Test
    fun `slightly misplaced phone - protocol metrics switch the bias layer off`() {
        // Phone 2.7 m from the declared point (passes the plausibility gate), shared bias only 0.5 m.
        val model = GnssErrorSimulator.Model.shared(Random(12), rmsRange = 0.5..0.8, biasRange = 0.4..0.6)
        val sc = Scenario.protocol("misplaced", 12, model, phoneOffsetMeters = doubleArrayOf(1.9, 1.9))
        val r = sc.run().report
        val bias = r.layers.first { it.layer == EnhancementLayer.A_BIAS }
        println("misplaced 2.7 m: ${bias.reason}")
        assertFalse("bias layer must be switched off", bias.kept)
        assertTrue(bias.reason.startsWith("自动关闭"))
        assertTrue("final must not be worse than raw", r.final.sidelineP90!! <= r.raw.sidelineP90!! * 1.05)
    }

    @Test
    fun `grossly misplaced phone in a match - plausibility gate blocks the bias layer`() {
        val model = GnssErrorSimulator.Model.shared(Random(27), biasRange = 0.4..0.6)
        val sc = Scenario.match("misplaced-match", 27, model, phoneOffsetMeters = doubleArrayOf(3.0, 2.8))
        val out = sc.run()
        val bias = out.report.layers.first { it.layer == EnhancementLayer.A_BIAS }
        val raw = sc.rmse(sc.run(layers = emptySet()).track)
        val auto = sc.rmse(out.track)
        println("misplaced 4.1 m (match): ${bias.reason}; RMSE raw=%.2f auto=%.2f".format(raw, auto))
        assertFalse(bias.kept)
        assertTrue(bias.reason.contains("可能没放在"))
        assertTrue("auto $auto must not be worse than raw $raw", auto <= raw * 1.05)
    }

    @Test
    fun `unknown placement never applies an absolute shift from the reference`() {
        val sc = Scenario.match("unknown", 13, GnssErrorSimulator.Model.shared(Random(13)), placement = RefPlacement.UNKNOWN_POINT)
        val r = sc.run().report
        assertEquals(0.0, r.tierA!!.kB, 0.0)
        assertFalse(EnhancementLayer.A_BIAS in r.activeLayers)
    }

    @Test
    fun `tier D recovers a large offset without a reference and stays off when unnecessary`() {
        // 6 m shared bias pointing across the pitch, no reference station: winger hugs the touchline.
        val model = GnssErrorSimulator.Model(biasE = 0.0, biasN = 0.0)
        val base = Scenario.match("d-none", 14, model, placement = null, position = com.pitchpulse.app.data.model.PlayerPosition.WINGER)
        val noShift = base.run(layers = setOf(EnhancementLayer.C, EnhancementLayer.D)).report.tierD!!
        println("tier D, unbiased: ${noShift.reason}")
        assertFalse("no shift needed on an unbiased track", noShift.adopted)

        val frame = base.frame
        val across = frame.toEn(0.0, 6.0)
        val biased = GnssErrorSimulator.Model(biasE = across[0], biasN = across[1])
        val sc = Scenario.match("d-bias", 14, biased, placement = null, position = com.pitchpulse.app.data.model.PlayerPosition.WINGER)
        val c = sc.rmse(sc.run(layers = setOf(EnhancementLayer.C)).track)
        val out = sc.run(layers = setOf(EnhancementLayer.C, EnhancementLayer.D))
        val cd = sc.rmse(out.track)
        println("tier D, 6 m bias: ${out.report.tierD!!.reason}; RMSE C=${"%.2f".format(c)} C+D=${"%.2f".format(cd)}")
        assertTrue(out.report.tierD!!.adopted)
        assertTrue(cd < c)
    }

    @Test
    fun `gpx points without measured speed avoid zero-velocity collapse`() {
        val sc = Scenario.match("gpx", 15, GnssErrorSimulator.Model.shared(Random(15)), placement = null)
        val gpxPoints = sc.watch.map { p ->
            p.copy(spd = 0f, acc = 10f, spdValid = false, accEstimated = true)
        }
        val calc = MatchStatsCalculator()
        val out = AccuracyEnhancer(EnhancementSettings(), calc).run(gpxPoints, sc.pitch, null)
        assertEquals("平滑状态速度（无设备速度）", out.report.tierC?.speedSource)
        assertTrue("moving points must keep non-zero speed", out.clean.count { it.speedMs > 1.0f } > out.clean.size / 3)
        val stats = calc.analyzeFromClean(gpxPoints, out.clean).stats
        assertTrue("distance ${stats.totalDistanceMeters} m should not collapse", stats.totalDistanceMeters > 1000f)
    }

    @Test
    fun `short or low-coverage reference blocks A_BIAS`() {
        val sc = Scenario.match("short-ref", 16, GnssErrorSimulator.Model.shared(Random(16)))
        val fullRef = sc.reference!!
        val shortFixes = fullRef.fixes.take(60)
        val shortRef = fullRef.copy(
            meta = fullRef.meta.copy(
                fixCount = shortFixes.size,
                firstFixAt = shortFixes.first().t,
                lastFixAt = shortFixes.last().t,
            ),
            fixes = shortFixes,
        )
        val out = AccuracyEnhancer(EnhancementSettings(), MatchStatsCalculator())
            .run(sc.watch, sc.pitch, shortRef)
        assertFalse(EnhancementLayer.A_BIAS in out.report.activeLayers)
    }

    @Test
    fun `calories via Keytel or di Prampero fallback and paused SpO2 extraction work`() {
        val sc = Scenario.match("calories-spo2", 21, GnssErrorSimulator.Model.shared(Random(21)), placement = null)
        val pausedIdx = sc.watch.indexOfFirst { it.p == TrackPoint.PHASE_PAUSED }
        assertTrue("scenario must contain halftime pause samples", pausedIdx >= 0)
        val withSpo2 = sc.watch.mapIndexed { i, pt ->
            when (i) {
                pausedIdx -> pt.copy(spo2 = 97)
                pausedIdx + 1 -> pt.copy(spo2 = 99)
                else -> pt
            }
        }
        val calc = MatchStatsCalculator(MatchStatsCalculator.Config.from(UserSettings(age = 28, weightKg = 72f, isMale = true)))
        val hrStats = calc.analyze(withSpo2).stats
        assertTrue("Keytel kcal=${hrStats.caloriesKcal} expected in 500..1600", hrStats.caloriesKcal in 500..1600)
        assertEquals(98, hrStats.avgSpo2)
        assertEquals(97, hrStats.minSpo2)

        val noHrPoints = withSpo2.map { it.copy(hr = 0) }
        val powerStats = calc.analyze(noHrPoints).stats
        assertTrue("di Prampero kcal=${powerStats.caloriesKcal} expected > 300", powerStats.caloriesKcal > 300)
    }
}
