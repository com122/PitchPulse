package com.pitchpulse.app.domain.algorithm

import com.pitchpulse.app.data.model.HrZoneDurations
import com.pitchpulse.app.data.model.MatchStats
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.SegmentDistance
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.data.model.UserSettings
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A track point that survived filtering, with derived kinematics. */
data class CleanPoint(
    val point: TrackPoint,
    /** Smoothed speed at this point, m/s. */
    val speedMs: Float,
    /** Geometric distance from the previous clean point; 0 at a segment start. */
    val rawStepMeters: Float,
    /** Distance counted towards mileage (0 when the step is below the anti-jitter threshold). */
    val countedStepMeters: Float,
    /** Time since the previous clean point; 0 at a segment start. */
    val dtMs: Long,
    /** True when this point starts a new continuous segment (first point, phase change, data gap). */
    val segmentStart: Boolean,
)

/** One sprint: consecutive steps at >= sprint speed lasting >= the minimum duration. */
data class SprintRun(
    /** Index (into the clean list) of the point where the sprint starts. */
    val startIndex: Int,
    /** Index (inclusive) of the last point of the sprint. */
    val endIndex: Int,
    val distanceMeters: Float,
    val durationMs: Long,
    val maxSpeedMs: Float,
)

data class MatchAnalysis(
    val clean: List<CleanPoint>,
    val stats: MatchStats,
    val sprints: List<SprintRun>,
)

/**
 * Football-specific distance / fitness engine.
 *
 * Pipeline:
 * 1. Drop points with `acc > 15 m` or phase `p == 0` (half-time / paused).
 * 2. Drop GPS jumps: a point whose implied speed from the last accepted point exceeds 11 m/s.
 *    If 5 consecutive points are rejected the anchor itself is assumed bad and the track re-anchors.
 * 3. Anti-jitter: omit sub-threshold steps and sustained GPS-confirmed stops from mileage.
 * 4. Derive per-point speed (device speed when plausible, else displacement speed), smooth it with
 *    a 3-sample centred mean, then compute the statistics.
 */
class MatchStatsCalculator(private val config: Config = Config()) {

    data class Config(
        val maxHr: Int = UserSettings.DEFAULT_MAX_HR,
        val restingHr: Int = UserSettings.DEFAULT_RESTING_HR,
        val useKarvonenHrr: Boolean = false,
        val sprintSpeedMs: Float = UserSettings.DEFAULT_SPRINT_SPEED,
        val sprintMinDurationMs: Long = (UserSettings.DEFAULT_SPRINT_MIN_DURATION * 1000).toLong(),
        val maxAccuracyMeters: Float = 15f,
        val maxPlausibleSpeedMs: Float = 11f,
        val minDisplacementPerSecond: Float = 0.5f,
        val maxGapMs: Long = 10_000,
        val maxConsecutiveRejects: Int = 5,
        /** "High intensity running" band, >= 14.4 km/h. */
        val highIntensitySpeedMs: Float = 4.0f,
        val segmentMinutes: Int = 5,
        val age: Int = UserSettings.DEFAULT_AGE,
        val weightKg: Float = UserSettings.DEFAULT_WEIGHT_KG,
        val isMale: Boolean = true,
    ) {
        companion object {
            fun from(settings: UserSettings) = Config(
                maxHr = settings.maxHr,
                restingHr = settings.restingHr,
                useKarvonenHrr = settings.useKarvonenHrr,
                sprintSpeedMs = settings.sprintSpeedMs,
                sprintMinDurationMs = (settings.sprintMinDurationSec * 1000).toLong(),
                age = settings.age,
                weightKg = settings.weightKg,
                isMale = settings.isMale,
            )
        }
    }

    /** Runs filtering only. Points are returned sorted by time. */
    fun clean(points: List<TrackPoint>, pitch: PitchConfig? = null): List<CleanPoint> {
        val sorted = points.sortedBy { it.t }
        if (sorted.isEmpty()) return emptyList()
        val projector = pitch?.let(::PitchProjector)

        // Pass 1: jump rejection, segment breaks (including PHASE_PAUSED within same half), distances.
        data class Accepted(val p: TrackPoint, val step: Double, val dt: Long, val start: Boolean)

        val accepted = ArrayList<Accepted>(sorted.size)
        var anchor: TrackPoint? = null
        var rejects = 0
        var breakBeforeNext = false
        for (p in sorted) {
            if (p.p == TrackPoint.PHASE_PAUSED || projector?.contains(p.lat, p.lng) == false) {
                breakBeforeNext = true
                continue
            }
            if (p.acc > config.maxAccuracyMeters) continue
            val a = anchor
            if (a == null) {
                accepted += Accepted(p, 0.0, 0, true)
                anchor = p
                breakBeforeNext = false
                continue
            }
            val dt = p.t - a.t
            if (dt <= 0) continue
            if (breakBeforeNext || p.p != a.p || dt > config.maxGapMs) {
                accepted += Accepted(p, 0.0, 0, true)
                anchor = p
                rejects = 0
                breakBeforeNext = false
                continue
            }
            val d = GeoMath.distanceMeters(a.lat, a.lng, p.lat, p.lng)
            val v = d / (dt / 1000.0)
            if (v > config.maxPlausibleSpeedMs) {
                rejects++
                if (rejects >= config.maxConsecutiveRejects) {
                    accepted += Accepted(p, 0.0, 0, true)
                    anchor = p
                    rejects = 0
                    breakBeforeNext = false
                }
                continue
            }
            rejects = 0
            accepted += Accepted(p, d, dt, false)
            anchor = p
            breakBeforeNext = false
        }
        if (accepted.isEmpty()) return emptyList()

        // Pass 2: raw per-point speed. Respect explicit valid 0-speed (`spdValid == true, spd == 0`).
        val rawSpeed = FloatArray(accepted.size)
        for (i in accepted.indices) {
            val a = accepted[i]
            val derived = when {
                !a.start && a.dt > 0 -> (a.step / (a.dt / 1000.0)).toFloat()
                i + 1 < accepted.size && !accepted[i + 1].start && accepted[i + 1].dt > 0 ->
                    (accepted[i + 1].step / (accepted[i + 1].dt / 1000.0)).toFloat()
                else -> 0f
            }
            rawSpeed[i] = when (a.p.spdValid) {
                true -> if (a.p.spd in 0f..config.maxPlausibleSpeedMs) a.p.spd else derived
                false -> derived
                null -> if (a.p.spd > 0f && a.p.spd <= config.maxPlausibleSpeedMs) a.p.spd else derived
            }
        }

        // Pass 3: 3-sample centred smoothing within segments, anti-jitter.
        val stationary = StationaryMileage.steps(accepted.size, config.maxAccuracyMeters,
            pointAt = { accepted[it].p }, startsSegment = { accepted[it].start })
        val out = ArrayList<CleanPoint>(accepted.size)
        for (i in accepted.indices) {
            val a = accepted[i]
            var sum = rawSpeed[i]
            var n = 1
            if (!a.start && i > 0) { sum += rawSpeed[i - 1]; n++ }
            if (i + 1 < accepted.size && !accepted[i + 1].start) { sum += rawSpeed[i + 1]; n++ }
            val counted = if (a.start || stationary[i]) 0.0 else countedStep(a.step, a.dt, accepted[i - 1].p, a.p)
            out += CleanPoint(
                point = a.p,
                speedMs = sum / n,
                rawStepMeters = a.step.toFloat(),
                countedStepMeters = counted.toFloat(),
                dtMs = a.dt,
                segmentStart = a.start,
            )
        }
        return out
    }

    /**
     * Full analysis. When [phase] is 1 or 2 only that half is analysed; null means the whole match.
     */
    fun analyze(points: List<TrackPoint>, phase: Int? = null, pitch: PitchConfig? = null): MatchAnalysis =
        analyzeFromClean(points, clean(points, pitch), phase)

    /** Clips an already-enhanced track without counting the leg crossing a missing or outside point. */
    fun keepOnPitch(clean: List<CleanPoint>, pitch: PitchConfig): List<CleanPoint> {
        val projector = PitchProjector(pitch)
        val result = ArrayList<CleanPoint>(clean.size)
        var previousKept = -2
        clean.forEachIndexed { index, item ->
            if (!projector.contains(item.point.lat, item.point.lng)) return@forEachIndexed
            result += if (previousKept != index - 1 && !item.segmentStart) {
                item.copy(rawStepMeters = 0f, countedStepMeters = 0f, dtMs = 0, segmentStart = true)
            } else item
            previousKept = index
        }
        return result
    }

    /**
     * Statistics from already-cleaned points (e.g. the Kalman-smoothed track). [raw] is only used
     * for the 5-minute block boundaries; [allClean] must be sorted by time and exclude p == 0.
     */
    fun analyzeFromClean(raw: List<TrackPoint>, allClean: List<CleanPoint>, phase: Int? = null): MatchAnalysis {
        val clean = if (phase == null) allClean else allClean.filter { it.point.p == phase }
            .mapIndexed { i, c -> if (i == 0 && !c.segmentStart) c.copy(segmentStart = true, rawStepMeters = 0f, countedStepMeters = 0f, dtMs = 0) else c }
        return analyzeClean(raw, clean, phase)
    }

    /** Distance counted for a step under the anti-jitter rule. */
    fun countedStep(stepMeters: Double, dtMs: Long, previous: TrackPoint? = null, current: TrackPoint? = null): Double {
        if (dtMs <= 0 || stepMeters / (dtMs / 1000.0) < config.minDisplacementPerSecond) return 0.0
        if (previous == null || current == null) return stepMeters
        val bothReportStationary = previous.spdValid == true && previous.spd == 0f &&
            current.spdValid == true && current.spd == 0f
        val uncertainty = max(
            previous.acc.takeUnless { previous.accEstimated == true } ?: 0f,
            current.acc.takeUnless { current.accEstimated == true } ?: 0f,
        )
        return if (bothReportStationary && uncertainty.isFinite() && stepMeters <= uncertainty) 0.0 else stepMeters
    }

    val sprintSpeedMs: Float get() = config.sprintSpeedMs
    val maxPlausibleSpeedMs: Float get() = config.maxPlausibleSpeedMs
    val sprintMinDurationMs: Long get() = config.sprintMinDurationMs
    val maxAccuracyMeters: Float get() = config.maxAccuracyMeters

    /** Sprint runs over clean points (same rule as [analyze]). */
    fun sprints(clean: List<CleanPoint>): List<SprintRun> = detectSprints(clean)

    private fun analyzeClean(raw: List<TrackPoint>, clean: List<CleanPoint>, phase: Int? = null): MatchAnalysis {
        var distance = 0.0
        var duration = 0L
        var hiDistance = 0.0
        var firstHalf = 0.0
        var secondHalf = 0.0
        var maxSpeed = 0f
        var hrSum = 0L
        var hrCount = 0
        var hrMax = 0
        var belowZ1 = 0L
        val zones = LongArray(5)
        var calories = 0.0
        var prevSpeed = 0f

        for (c in clean) {
            val hr = c.point.hr
            val hrValid = hr in 30..250
            if (hrValid) {
                hrSum += hr; hrCount++; hrMax = max(hrMax, hr)
            }
            if (c.speedMs > maxSpeed) maxSpeed = c.speedMs
            if (c.segmentStart) {
                prevSpeed = c.speedMs
                continue
            }
            distance += c.countedStepMeters
            duration += c.dtMs
            if (c.speedMs >= config.highIntensitySpeedMs) hiDistance += c.countedStepMeters
            when (c.point.p) {
                TrackPoint.PHASE_FIRST_HALF -> firstHalf += c.countedStepMeters
                TrackPoint.PHASE_SECOND_HALF -> secondHalf += c.countedStepMeters
            }
            if (hrValid) {
                val z = zoneIndex(hr)
                if (z < 0) belowZ1 += c.dtMs else zones[z] += c.dtMs
                calories += keytelKcalPerMin(hr, config.age, config.weightKg, config.isMale) * (c.dtMs / 60_000.0)
            } else if (c.dtMs > 0L) {
                val dtSec = c.dtMs / 1000.0
                val accel = ((c.speedMs - prevSpeed) / dtSec).coerceIn(-4.0, 4.0)
                val es = accel / 9.81
                val es2 = es * es
                val es3 = es2 * es
                val es4 = es2 * es2
                val es5 = es4 * es
                val em = sqrt(es2 + 1.0)
                val ecFlat = (155.4 * es5 - 30.4 * es4 - 43.3 * es3 + 46.3 * es2 + 19.5 * es + 3.6).coerceAtLeast(1.8)
                val ecGrass = ecFlat * em * 1.29
                val powerWkg = ecGrass * c.speedMs
                calories += (powerWkg * config.weightKg * dtSec / 4184.0).coerceAtLeast(1.2 * dtSec / 60.0)
            }
            prevSpeed = c.speedMs
        }

        // Blood oxygen (SpO2) and rawPointCount scoped to the selected half when phase != null.
        val scopedRaw = if (phase == null) raw else raw.filter { it.p == phase }
        var spo2Sum = 0
        var spo2Count = 0
        var spo2Min = Int.MAX_VALUE
        for (p in scopedRaw) {
            val s = p.spo2 ?: continue
            if (s in 70..100) {
                spo2Sum += s
                spo2Count++
                spo2Min = min(spo2Min, s)
            }
        }

        val sprints = detectSprints(clean)

        val stats = MatchStats(
            totalDistanceMeters = distance.toFloat(),
            effectiveDurationMs = duration,
            avgHr = if (hrCount == 0) 0 else (hrSum / hrCount).toInt(),
            maxHr = hrMax,
            maxSpeedKmh = maxSpeed * 3.6f,
            sprintCount = sprints.size,
            sprintDistanceMeters = sprints.sumOf { it.distanceMeters.toDouble() }.toFloat(),
            highIntensityDistanceMeters = hiDistance.toFloat(),
            firstHalfDistanceMeters = firstHalf.toFloat(),
            secondHalfDistanceMeters = secondHalf.toFloat(),
            hrZones = HrZoneDurations(belowZ1, zones.toList()),
            segments = segmentDistances(raw, clean),
            rawPointCount = scopedRaw.size,
            validPointCount = clean.size,
            caloriesKcal = calories.roundToInt(),
            avgSpo2 = if (spo2Count == 0) 0 else (spo2Sum.toDouble() / spo2Count).roundToInt(),
            minSpo2 = if (spo2Count == 0) 0 else spo2Min,
        )
        return MatchAnalysis(clean, stats, sprints)
    }

    companion object {
        private fun keytelKcalPerMin(hr: Int, age: Int, weightKg: Float, isMale: Boolean): Double {
            val kjPerMin = if (isMale) {
                -55.0969 + 0.6309 * hr + 0.1988 * weightKg + 0.2017 * age
            } else {
                -20.4022 + 0.4472 * hr - 0.1263 * weightKg + 0.074 * age
            }
            return (kjPerMin / 4.184).coerceAtLeast(1.2)
        }

        /** Summary calorie estimator for persisted MatchEntity rows (no DB schema migration). */
        fun estimateSummaryCalories(
            avgHr: Int,
            durationMs: Long,
            distanceMeters: Float,
            highIntensityMeters: Float,
            age: Int = UserSettings.DEFAULT_AGE,
            weightKg: Float = UserSettings.DEFAULT_WEIGHT_KG,
            isMale: Boolean = true,
        ): Int {
            if (durationMs <= 0L) return 0
            val mins = durationMs / 60_000.0
            if (avgHr in 30..250) {
                return (keytelKcalPerMin(avgHr, age, weightKg, isMale) * mins).roundToInt()
            }
            val grassKcal = (distanceMeters * 4.64 + highIntensityMeters * 1.15) * weightKg / 4184.0
            return maxOf(grassKcal, 1.2 * mins).roundToInt()
        }
        /**
         * Finds the highest sustained heart rate held over at least [minWindowMs] and [minSamples]
         * consecutive valid samples (ignoring paused points and brief optical single-sample spikes).
         */
        fun detectSustainedPeakHr(
            points: List<TrackPoint>,
            minWindowMs: Long = 8_000L,
            maxSampleGapMs: Long = 5_000L,
            minSamples: Int = 5,
        ): Int? {
            val valid = points
                .asSequence()
                .filter { it.p != TrackPoint.PHASE_PAUSED && it.hr in 40..225 }
                .sortedBy { it.t }
                .toList()
            if (valid.size < minSamples) return null

            var best = 0
            var segStart = 0
            fun scanSegment(from: Int, toExclusive: Int) {
                if (toExclusive - from < minSamples) return
                for (i in from until toExclusive) {
                    var j = i
                    while (j < toExclusive &&
                        (valid[j].t - valid[i].t < minWindowMs || (j - i + 1) < minSamples)
                    ) {
                        j++
                    }
                    if (j >= toExclusive) break
                    var windowMin = Int.MAX_VALUE
                    for (k in i..j) {
                        windowMin = min(windowMin, valid[k].hr)
                    }
                    best = max(best, windowMin)
                }
            }

            for (i in 1 until valid.size) {
                val gap = valid[i].t - valid[i - 1].t
                if (gap > maxSampleGapMs || gap < 0L) {
                    scanSegment(segStart, i)
                    segStart = i
                }
            }
            scanSegment(segStart, valid.size)
            return if (best >= 140) best else null
        }
    }

    /** -1 below 50 % of max HR (or Karvonen HRR), otherwise 0..4 for Z1..Z5. */
    fun zoneIndex(hr: Int): Int {
        val pct = if (config.useKarvonenHrr) {
            val reserve = (config.maxHr - config.restingHr).coerceAtLeast(20)
            (hr - config.restingHr).toFloat() / reserve
        } else {
            hr.toFloat() / config.maxHr
        }
        return when {
            pct < 0.5f -> -1
            pct < 0.6f -> 0
            pct < 0.7f -> 1
            pct < 0.8f -> 2
            pct < 0.9f -> 3
            else -> 4
        }
    }

    private fun detectSprints(clean: List<CleanPoint>): List<SprintRun> {
        val result = ArrayList<SprintRun>()
        var runStart = -1
        var runDist = 0.0
        var runDur = 0L
        var runMax = 0f

        fun close(endIndex: Int) {
            if (runStart >= 0 && runDur >= config.sprintMinDurationMs) {
                result += SprintRun(runStart, endIndex, runDist.toFloat(), runDur, runMax)
            }
            runStart = -1; runDist = 0.0; runDur = 0L; runMax = 0f
        }

        for (i in clean.indices) {
            val c = clean[i]
            if (c.segmentStart) { close(i - 1); continue }
            if (c.speedMs >= config.sprintSpeedMs) {
                if (runStart < 0) runStart = i - 1
                runDist += c.rawStepMeters
                runDur += c.dtMs
                if (c.speedMs > runMax) runMax = c.speedMs
            } else {
                close(i - 1)
            }
        }
        close(clean.lastIndex)
        return result
    }

    private fun segmentDistances(raw: List<TrackPoint>, clean: List<CleanPoint>): List<SegmentDistance> {
        val blockMs = config.segmentMinutes * 60_000L
        val phases = listOf(TrackPoint.PHASE_FIRST_HALF, TrackPoint.PHASE_SECOND_HALF)
        val starts = HashMap<Int, Long>()
        val ends = HashMap<Int, Long>()
        for (p in raw) {
            if (p.p !in phases) continue
            starts[p.p] = minOf(starts[p.p] ?: Long.MAX_VALUE, p.t)
            ends[p.p] = maxOf(ends[p.p] ?: Long.MIN_VALUE, p.t)
        }
        val phasesInClean = clean.map { it.point.p }.toSet()
        val result = ArrayList<SegmentDistance>()
        var indexOffset = 0
        var minuteOffset = 0
        for (phase in phases) {
            val start = starts[phase] ?: continue
            val end = ends[phase] ?: continue
            val blocks = max(1, ceil((end - start + 1).toDouble() / blockMs).toInt())
            if (phase in phasesInClean) {
                val dist = DoubleArray(blocks)
                val dur = LongArray(blocks)
                for (c in clean) {
                    if (c.point.p != phase || c.segmentStart) continue
                    val b = ((c.point.t - start) / blockMs).toInt().coerceIn(0, blocks - 1)
                    dist[b] = dist[b] + c.countedStepMeters.toDouble()
                    dur[b] = dur[b] + c.dtMs.coerceAtLeast(0L)
                }
                for (b in 0 until blocks) {
                    result += SegmentDistance(
                        index = indexOffset + b,
                        phase = phase,
                        startMinute = minuteOffset + b * config.segmentMinutes,
                        distanceMeters = dist[b].toFloat(),
                        durationMs = dur[b],
                    )
                }
            }
            indexOffset += blocks
            minuteOffset += blocks * config.segmentMinutes
        }
        return result
    }
}
