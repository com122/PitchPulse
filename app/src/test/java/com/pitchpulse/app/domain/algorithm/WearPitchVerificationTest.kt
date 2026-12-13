package com.pitchpulse.app.domain.algorithm

import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.protocol.PitchFixResult
import com.pitchpulse.protocol.verifyPitchFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WearPitchVerificationTest {
    private val pitch = PitchConfig("field", "测试球场", 7, 30.3, 120.1, 60f, 40f, 47f)
    private val projector = PitchProjector(pitch)

    @Test
    fun rotatedPitchDistinguishesInsideOutsideAndUncertainFixes() {
        fun verify(x: Double, y: Double, accuracy: Float): PitchFixResult {
            val (lat, lng) = projector.denormalize(x, y)
            return verifyPitchFix(pitch, lat, lng, accuracy)
        }
        assertEquals(PitchFixResult.INSIDE, verify(0.72, 0.34, 4f))
        assertEquals(PitchFixResult.OUTSIDE, verify(0.62, 1.4, 4f))
        assertEquals(PitchFixResult.UNCERTAIN, verify(0.49, 1.03, 4f))
        assertEquals(PitchFixResult.UNCERTAIN, verify(0.5, 0.5, 20f))
        assertEquals(PitchFixResult.OUTSIDE, verify(1.06, 1.09, 4f))
    }

    @Test
    fun perimeterRequiresReturningToStartEvenWhenAllFourCornersWereVisited() {
        fun sample(x: Double, y: Double): PitchGpsFix {
            val (lat, lng) = projector.denormalize(x, y)
            return PitchGpsFix(lat, lng, 3f)
        }
        val threeSides = listOf(
            sample(0.0, 0.0), sample(0.25, 0.0), sample(0.5, 0.0), sample(0.75, 0.0),
            sample(1.0, 0.0), sample(1.0, 0.5), sample(1.0, 1.0), sample(0.5, 1.0), sample(0.0, 1.0),
        )
        assertNull(solvePerimeterCorners(threeSides))
        val solution = solvePerimeterCorners(threeSides + sample(0.0, 0.5) + sample(0.0, 0.0))
            ?.let(PitchCornerSolver::solve)
        assertNotNull(solution)
        assertEquals(60f, solution!!.lengthMeters, 0.05f)
        assertEquals(40f, solution.widthMeters, 0.05f)
    }
}
