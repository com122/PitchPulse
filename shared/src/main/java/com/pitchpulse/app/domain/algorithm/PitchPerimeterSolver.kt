package com.pitchpulse.app.domain.algorithm

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class PitchGpsFix(val lat: Double, val lng: Double, val accuracyMeters: Float)

private data class LocalPt(val x: Double, val y: Double)

/**
 * Fits an oriented minimum-area bounding rectangle around a closed high-accuracy perimeter walk,
 * returning 4 WGS-84 corner points `(lat, lng)` ready for `PitchCornerSolver`.
 */
fun solvePerimeterCorners(samples: List<PitchGpsFix>): List<DoubleArray>? {
    val usable = samples.filter { it.accuracyMeters in 0.1f..15f && it.lat in -90.0..90.0 && it.lng in -180.0..180.0 }
    if (usable.size < 8) return null

    var walkLen = 0.0
    for (i in 1 until usable.size) {
        walkLen += GeoMath.distanceMeters(usable[i - 1].lat, usable[i - 1].lng, usable[i].lat, usable[i].lng)
    }
    if (walkLen < 40.0) return null
    val closureDist = GeoMath.distanceMeters(
        usable.first().lat,
        usable.first().lng,
        usable.last().lat,
        usable.last().lng,
    )
    if (closureDist > (0.12 * walkLen).coerceIn(8.0, 18.0)) return null

    val lat0 = usable.sumOf { it.lat } / usable.size
    val lng0 = usable.sumOf { it.lng } / usable.size

    val localSamples = usable.map { s ->
        val en = GeoMath.toLocal(s.lat, s.lng, lat0, lng0)
        LocalPt(en[0], en[1])
    }
    val pts = localSamples.distinct()

    if (pts.size < 4) return null
    val hull = convexHull(pts)
    if (hull.size < 4) return null

    var bestArea = Double.MAX_VALUE
    var bestTheta = 0.0
    var bestMinX = 0.0
    var bestMaxX = 0.0
    var bestMinY = 0.0
    var bestMaxY = 0.0

    for (i in hull.indices) {
        val a = hull[i]
        val b = hull[(i + 1) % hull.size]
        val theta = atan2(b.y - a.y, b.x - a.x)
        val c = cos(-theta)
        val s = sin(-theta)

        var minX = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY

        for (p in hull) {
            val rx = p.x * c - p.y * s
            val ry = p.x * s + p.y * c
            if (rx < minX) minX = rx
            if (rx > maxX) maxX = rx
            if (ry < minY) minY = ry
            if (ry > maxY) maxY = ry
        }

        val area = (maxX - minX) * (maxY - minY)
        if (area < bestArea) {
            bestArea = area
            bestTheta = theta
            bestMinX = minX
            bestMaxX = maxX
            bestMinY = minY
            bestMaxY = maxY
        }
    }

    val spanX = bestMaxX - bestMinX
    val spanY = bestMaxY - bestMinY
    if (max(spanX, spanY) < 15.0 || min(spanX, spanY) < 10.0) return null

    // Verify the walk actually visited all 4 corners (rejects open L-shapes or back-and-forth lines).
    val cBest = cos(-bestTheta)
    val sBest = sin(-bestTheta)
    val rectCorners = listOf(
        LocalPt(bestMinX, bestMinY),
        LocalPt(bestMaxX, bestMinY),
        LocalPt(bestMaxX, bestMaxY),
        LocalPt(bestMinX, bestMaxY),
    )
    val cornerTol = max(6.0, 0.35 * min(spanX, spanY))
    val rotated = localSamples.map { p -> LocalPt(p.x * cBest - p.y * sBest, p.x * sBest + p.y * cBest) }
    val visitedAllCorners = rectCorners.all { corner ->
        rotated.any { p -> kotlin.math.hypot(p.x - corner.x, p.y - corner.y) <= cornerTol }
    }
    if (!visitedAllCorners) return null

    val cosB = cos(bestTheta)
    val sinB = sin(bestTheta)

    return rectCorners.map { rp ->
        val e = rp.x * cosB - rp.y * sinB
        val n = rp.x * sinB + rp.y * cosB
        GeoMath.fromLocal(e, n, lat0, lng0)
    }
}

private fun convexHull(points: List<LocalPt>): List<LocalPt> {
    val sorted = points.sortedWith(compareBy<LocalPt> { it.x }.thenBy { it.y })
    if (sorted.size <= 2) return sorted

    fun cross(o: LocalPt, a: LocalPt, b: LocalPt): Double =
        (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)

    val lower = ArrayList<LocalPt>()
    for (p in sorted) {
        while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0.0) {
            lower.removeAt(lower.lastIndex)
        }
        lower.add(p)
    }

    val upper = ArrayList<LocalPt>()
    for (p in sorted.asReversed()) {
        while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0.0) {
            upper.removeAt(upper.lastIndex)
        }
        upper.add(p)
    }

    lower.removeAt(lower.lastIndex)
    upper.removeAt(upper.lastIndex)
    return lower + upper
}
