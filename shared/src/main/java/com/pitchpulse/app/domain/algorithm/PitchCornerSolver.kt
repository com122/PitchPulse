package com.pitchpulse.app.domain.algorithm

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Solves pitch centre / size / bearing from the 4 corner flags (WGS-84).
 *
 * Corners may be tapped in any order: they are first sorted by angle around their centroid,
 * which yields a proper perimeter order. Opposite sides are averaged to absorb tapping error.
 * The long pair of sides defines the length and the bearing.
 */
object PitchCornerSolver {

    data class Solution(
        val centerLat: Double,
        val centerLng: Double,
        val lengthMeters: Float,
        val widthMeters: Float,
        /** Clockwise from north, 0..180 (a pitch is symmetric, so 180° apart is the same pitch). */
        val bearingDegrees: Float,
        val maxCornerResidualMeters: Float = 0f,
        val aspectRatioDiffMeters: Float = 0f,
        val skewDegrees: Float = 0f,
    ) {
        val hasWarning: Boolean
            get() = maxCornerResidualMeters > 1.5f || skewDegrees > 4f
    }

    /** @param corners exactly 4 (lat, lng) pairs in WGS-84. */
    fun solve(corners: List<DoubleArray>): Solution {
        require(corners.size == 4) { "需要 4 个角点" }
        val lat0 = corners.sumOf { it[0] } / 4
        val lng0 = corners.sumOf { it[1] } / 4
        val local = corners.map { GeoMath.toLocal(it[0], it[1], lat0, lng0) }
            .sortedBy { atan2(it[1], it[0]) }

        fun vec(from: Int, to: Int) =
            doubleArrayOf(local[to][0] - local[from][0], local[to][1] - local[from][1])
        fun len(v: DoubleArray) = hypot(v[0], v[1])

        val s01 = vec(0, 1); val s32 = vec(3, 2) // one pair of opposite sides (same direction)
        val s12 = vec(1, 2); val s03 = vec(0, 3) // the other pair
        val len01 = len(s01); val len32 = len(s32)
        val len12 = len(s12); val len03 = len(s03)
        val pairA = (len01 + len32) / 2
        val pairB = (len12 + len03) / 2

        val (longA, longB, length, width) = if (pairA >= pairB) {
            Quad(s01, s32, pairA, pairB)
        } else {
            Quad(s12, s03, pairB, pairA)
        }
        val axisE = longA[0] + longB[0]
        val axisN = longA[1] + longB[1]
        var bearing = GeoMath.normalizeDegrees(Math.toDegrees(atan2(axisE, axisN)))
        if (bearing >= 180.0) bearing -= 180.0

        val aspectDiff = max(abs(len01 - len32), abs(len12 - len03)).toFloat()

        val rad = Math.toRadians(bearing)
        val uE = sin(rad)
        val uN = cos(rad)
        val vE = cos(rad)
        val vN = -sin(rad)
        val halfL = length / 2.0
        val halfW = width / 2.0
        val idealCorners = listOf(
            doubleArrayOf(-halfL * uE - halfW * vE, -halfL * uN - halfW * vN),
            doubleArrayOf(halfL * uE - halfW * vE, halfL * uN - halfW * vN),
            doubleArrayOf(halfL * uE + halfW * vE, halfL * uN + halfW * vN),
            doubleArrayOf(-halfL * uE + halfW * vE, -halfL * uN + halfW * vN),
        )
        val maxResidual = local.maxOf { p ->
            idealCorners.minOf { c -> hypot(p[0] - c[0], p[1] - c[1]) }
        }.toFloat()

        val maxSkew = (0 until 4).maxOf { i ->
            val prev = vec(i, (i + 3) % 4)
            val next = vec(i, (i + 1) % 4)
            val denom = (len(prev) * len(next)).coerceAtLeast(1e-9)
            val cosTheta = ((prev[0] * next[0] + prev[1] * next[1]) / denom).coerceIn(-1.0, 1.0)
            val angleDeg = Math.toDegrees(acos(cosTheta))
            abs(angleDeg - 90.0)
        }.toFloat()

        // Centre = centroid of the 4 corners (already the local origin).
        return Solution(
            centerLat = lat0,
            centerLng = lng0,
            lengthMeters = length.toFloat(),
            widthMeters = width.toFloat(),
            bearingDegrees = bearing.toFloat(),
            maxCornerResidualMeters = maxResidual,
            aspectRatioDiffMeters = aspectDiff,
            skewDegrees = maxSkew,
        )
    }

    private data class Quad(val a: DoubleArray, val b: DoubleArray, val length: Double, val width: Double)
}
