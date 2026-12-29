package com.customcamera.app.coach.sensors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Quaternions are (x, y, z, w), Hamilton, device -> world, as in ROTATION_VECTOR. */
class RollMathTest {

    private fun qAxisAngle(ax: Float, ay: Float, az: Float, deg: Float): FloatArray {
        val half = Math.toRadians(deg.toDouble()) / 2.0
        val s = sin(half).toFloat()
        val n = sqrt(ax * ax + ay * ay + az * az)
        return floatArrayOf(ax / n * s, ay / n * s, az / n * s, cos(half).toFloat())
    }

    private fun qMul(a: FloatArray, b: FloatArray): FloatArray {
        val (x1, y1, z1, w1) = a
        val (x2, y2, z2, w2) = b
        return floatArrayOf(
            w1 * x2 + x1 * w2 + y1 * z2 - z1 * y2,
            w1 * y2 - x1 * z2 + y1 * w2 + z1 * x2,
            w1 * z2 + x1 * y2 - y1 * x2 + z1 * w2,
            w1 * w2 - x1 * x2 - y1 * y2 - z1 * z2,
        )
    }

    private operator fun FloatArray.component4(): Float = this[3]

    /** Device upright in portrait: rotated +90° about world/device x-axis. */
    private val uprightPortrait = qAxisAngle(1f, 0f, 0f, 90f)

    /** Physically tilt the device clockwise (as the user sees it) by [deg]. */
    private fun tiltedRight(base: FloatArray, deg: Float): FloatArray =
        qMul(base, qAxisAngle(0f, 0f, 1f, -deg))

    private val EPS = 0.05f

    @Test
    fun uprightPortrait_isLevel() {
        assertEquals(0f, RollMath.rollDegrees(uprightPortrait, 0)!!, EPS)
    }

    @Test
    fun tiltRight10_returnsPlus10() {
        val q = tiltedRight(uprightPortrait, 10f)
        assertEquals(10f, RollMath.rollDegrees(q, 0)!!, EPS)
    }

    @Test
    fun tiltLeft10_returnsMinus10() {
        val q = tiltedRight(uprightPortrait, -10f)
        assertEquals(-10f, RollMath.rollDegrees(q, 0)!!, EPS)
    }

    @Test
    fun landscape_deviceRotatedCcw_isLevelUnderRotation90() {
        // Device rotated 90° CCW -> display reports ROTATION_90.
        val q = tiltedRight(uprightPortrait, -90f)
        assertEquals(0f, RollMath.rollDegrees(q, 1)!!, EPS)
    }

    @Test
    fun landscape_extraTilt_isReportedRelativeToScreen() {
        // CCW 90° into ROTATION_90 landscape, then 10° further right tilt.
        val q = tiltedRight(uprightPortrait, -80f)
        assertEquals(10f, RollMath.rollDegrees(q, 1)!!, EPS)
    }

    @Test
    fun upsideDown_isLevelUnderRotation180() {
        val q = tiltedRight(uprightPortrait, 180f)
        assertEquals(0f, RollMath.rollDegrees(q, 2)!!, EPS)
    }

    @Test
    fun landscape_deviceRotatedCw_isLevelUnderRotation270() {
        // Device rotated 90° CW -> display reports ROTATION_270.
        val q = tiltedRight(uprightPortrait, 90f)
        assertEquals(0f, RollMath.rollDegrees(q, 3)!!, EPS)
    }

    @Test
    fun ignoringDisplayRotation_wouldBeWrong() {
        // Landscape device read with rotation 0.
        val q = tiltedRight(uprightPortrait, 90f)
        assertEquals(90f, RollMath.rollDegrees(q, 0)!!, EPS)
    }

    @Test
    fun flatOnTable_returnsNull() {
        // Identity = flat, screen up.
        assertNull(RollMath.rollDegrees(floatArrayOf(0f, 0f, 0f, 1f), 0))
    }

    @Test
    fun threeComponentVector_reconstructsW() {
        val q = tiltedRight(uprightPortrait, 10f)
        val noW = floatArrayOf(q[0], q[1], q[2])
        val roll = RollMath.rollDegrees(noW, 0)
        assertNotNull(roll)
        assertEquals(10f, roll!!, EPS)
    }

    @Test
    fun pitchedBack30_stillMeasuresRoll() {
        // Pitched back 30°, then rolled 5° right.
        val pitchedBack = qMul(uprightPortrait, qAxisAngle(1f, 0f, 0f, -30f))
        val q = qMul(pitchedBack, qAxisAngle(0f, 0f, 1f, -5f))
        val roll = RollMath.rollDegrees(q, 0)
        assertNotNull(roll)
        // Projected roll is close to physical roll at moderate pitch.
        assertEquals(5f, roll!!, 1.5f)
    }
}
