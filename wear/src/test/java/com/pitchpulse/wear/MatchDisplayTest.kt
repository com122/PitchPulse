package com.pitchpulse.wear

import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.domain.algorithm.GeoMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchDisplayTest {
    @Test
    fun usesExistingHeartZoneBoundariesAndLeavesMissingValuesUnknown() {
        assertEquals(HeartIntensity.UNKNOWN, heartIntensity(0))
        assertEquals(HeartIntensity.UNKNOWN, heartIntensity(241))
        assertEquals(HeartIntensity.LOW, heartIntensity(93))
        assertEquals(HeartIntensity.Z1, heartIntensity(94))
        assertEquals(HeartIntensity.Z1, heartIntensity(112))
        assertEquals(HeartIntensity.Z2, heartIntensity(113))
        assertEquals(HeartIntensity.Z2, heartIntensity(131))
        assertEquals(HeartIntensity.Z3, heartIntensity(132))
        assertEquals(HeartIntensity.Z3, heartIntensity(150))
        assertEquals(HeartIntensity.Z4, heartIntensity(151))
        assertEquals(HeartIntensity.Z4, heartIntensity(169))
        assertEquals(HeartIntensity.Z5, heartIntensity(170))
    }

    @Test
    fun pauseRequiresADeliberateRightwardSlide() {
        assertFalse(completesPauseSwipe(0f, 0f, 100f))
        assertFalse(completesPauseSwipe(77f, 0f, 100f))
        assertFalse(completesPauseSwipe(-100f, 0f, 100f))
        assertFalse(completesPauseSwipe(95f, 56f, 100f))
        assertFalse(completesPauseSwipe(95f, -56f, 100f))
        assertFalse(completesPauseSwipe(95f, 0f, 0f))
        assertTrue(completesPauseSwipe(78f, 0f, 100f))
        assertTrue(completesPauseSwipe(95f, 30f, 100f))
    }

    @Test
    fun liveDistanceSkipsStationaryJitterJumpsAndMovementBetweenSegments() {
        val distance = LiveMatchDistance()
        fun fix(t: Long, east: Double, speed: Float, accuracy: Float = 4f): TrackPoint {
            val position = GeoMath.fromLocal(east, 0.0, 30.0, 120.0)
            return TrackPoint(t, position[0], position[1], accuracy, speed, spdValid = true)
        }
        distance.add(fix(1000, 0.0, 0f, 30f), 1000)
        assertNull(distance.meters)
        distance.add(fix(2000, 0.0, 0f), 1000)
        distance.add(fix(3000, 2.0, 0.1f), 1000)
        assertEquals(0.0, distance.meters!!, 0.001)
        distance.add(fix(4000, 5.0, 2f), 1000)
        val afterRunning = distance.meters!!
        assertEquals(3.0, afterRunning, 0.02)
        distance.add(fix(5000, 30.0, 2f), 5000)
        distance.add(fix(6000, 90.0, 2f), 5000)
        distance.add(fix(17000, 95.0, 2f), 5000)
        assertEquals(afterRunning, distance.meters!!, 0.0)
        distance.reset()
        assertNull(distance.meters)
    }
}
