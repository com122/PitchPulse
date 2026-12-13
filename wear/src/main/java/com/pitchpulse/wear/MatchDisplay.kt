package com.pitchpulse.wear

import com.pitchpulse.app.domain.algorithm.MatchStatsCalculator
import com.pitchpulse.app.domain.algorithm.GeoMath
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.protocol.WearProtocol
import kotlin.math.abs

internal enum class HeartIntensity(val label: String, val color: Int) {
    UNKNOWN("心率 · bpm", 0xFFCCD7CD.toInt()),
    LOW("心率 · bpm", 0xFFB5F59C.toInt()),
    Z1("Z1 · bpm", 0xFFB5F59C.toInt()),
    Z2("Z2 · bpm", 0xFF80DCA0.toInt()),
    Z3("Z3 · bpm", 0xFFFFDA78.toInt()),
    Z4("Z4 · bpm", 0xFFFFAE66.toInt()),
    Z5("Z5 · bpm", 0xFFFF7B88.toInt()),
}

private val heartZones = arrayOf(
    HeartIntensity.LOW, HeartIntensity.Z1, HeartIntensity.Z2, HeartIntensity.Z3,
    HeartIntensity.Z4, HeartIntensity.Z5,
)
private val zoneCalculator = MatchStatsCalculator()

internal fun heartIntensity(bpm: Int): HeartIntensity =
    if (bpm in 30..240) heartZones[zoneCalculator.zoneIndex(bpm) + 1] else HeartIntensity.UNKNOWN

internal const val PAUSE_SWIPE_FRACTION = .78f

internal fun completesPauseSwipe(dx: Float, dy: Float, travel: Float): Boolean =
    travel > 0f && dx >= travel * PAUSE_SWIPE_FRACTION && abs(dy) <= travel * .55f

/** Approximate live distance from the existing watch fixes. The saved track is analyzed separately. */
internal class LiveMatchDistance {
    private val calculator = MatchStatsCalculator()
    private var previous: TrackPoint? = null
    private var segmentStart = 0L
    var meters: Double? = null
        private set

    fun reset() {
        previous = null
        segmentStart = 0L
        meters = null
    }

    fun add(point: TrackPoint, activeSegmentStart: Long) {
        if (point.acc !in .1f..WearProtocol.MAX_FIX_ACCURACY_METERS) {
            previous = null
            return
        }
        val last = previous?.takeIf { segmentStart == activeSegmentStart }
        segmentStart = activeSegmentStart
        previous = point
        if (meters == null) meters = 0.0
        if (last == null) return
        val dt = point.t - last.t
        if (dt !in 1..10_000L) return
        val step = GeoMath.distanceMeters(last.lat, last.lng, point.lat, point.lng)
        if (step > calculator.maxPlausibleSpeedMs * dt / 1000.0) return
        val reportedStill = last.spdValid == true && point.spdValid == true &&
            last.spd in 0f..0.45f && point.spd in 0f..0.45f &&
            step <= maxOf(last.acc, point.acc)
        if (reportedStill) return
        meters = (meters ?: 0.0) + calculator.countedStep(step, dt, last, point)
    }
}
