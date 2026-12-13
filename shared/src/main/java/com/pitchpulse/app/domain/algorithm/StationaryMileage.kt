package com.pitchpulse.app.domain.algorithm

import com.pitchpulse.app.data.model.TrackPoint
import kotlin.math.hypot

/** Flags steps whose distance is GPS jitter during a sustained stop. */
internal object StationaryMileage {
    private const val MAX_SPEED = 0.45f
    private const val MIN_DURATION_MS = 15_000L
    private const val MAX_GAP_MS = 2_500L
    private const val MIN_POINTS = 12
    private const val CLUSTER_RADIUS_METERS = 4.0
    private const val MAX_MOVEMENT_METERS = 2.0
    private const val ENDPOINT_POINTS = 5

    fun steps(
        size: Int,
        maxAccuracyMeters: Float,
        pointAt: (Int) -> TrackPoint,
        startsSegment: (Int) -> Boolean,
    ): BooleanArray {
        val stationary = BooleanArray(size)
        var start = 0
        while (start < size) {
            val first = pointAt(start)
            if (!canCheck(first, maxAccuracyMeters)) {
                start++
                continue
            }
            var end = start + 1
            var previous = first
            while (end < size) {
                val next = pointAt(end)
                if (startsSegment(end) || next.p != first.p ||
                    next.t - previous.t !in 1L..MAX_GAP_MS || !canCheck(next, maxAccuracyMeters)) break
                previous = next
                end++
            }
            if (end - start >= MIN_POINTS && previous.t - first.t >= MIN_DURATION_MS &&
                staysInPlace(start, end, first, pointAt)) {
                // Keep elapsed time and positions. The step into the stop belongs to the prior motion.
                stationary.fill(true, start + 1, end)
            }
            start = end
        }
        return stationary
    }

    private fun canCheck(point: TrackPoint, maxAccuracyMeters: Float): Boolean =
        point.p != TrackPoint.PHASE_PAUSED && (point.spdValid ?: (point.spd > 0f)) &&
            point.spd in 0f..MAX_SPEED && point.acc in 0.1f..maxAccuracyMeters &&
            point.lat in -90.0..90.0 && point.lng in -180.0..180.0

    private fun staysInPlace(start: Int, end: Int, first: TrackPoint, pointAt: (Int) -> TrackPoint): Boolean {
        val east = DoubleArray(end - start)
        val north = DoubleArray(end - start)
        for (i in east.indices) {
            val point = pointAt(start + i)
            val en = GeoMath.toLocal(point.lat, point.lng, first.lat, first.lng)
            east[i] = en[0]
            north[i] = en[1]
        }
        fun movement(axis: DoubleArray): Double =
            median(axis, axis.size - ENDPOINT_POINTS, axis.size) - median(axis, 0, ENDPOINT_POINTS)
        if (hypot(movement(east), movement(north)) > MAX_MOVEMENT_METERS) return false
        val centerE = median(east, 0, east.size)
        val centerN = median(north, 0, north.size)
        val clustered = east.indices.count {
            hypot(east[it] - centerE, north[it] - centerN) <= CLUSTER_RADIUS_METERS
        }
        return clustered.toDouble() / east.size >= 0.90
    }

    private fun median(values: DoubleArray, from: Int, until: Int): Double {
        val sorted = values.copyOfRange(from, until).apply { sort() }
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
    }
}
