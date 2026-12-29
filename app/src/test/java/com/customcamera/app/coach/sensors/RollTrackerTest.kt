package com.customcamera.app.coach.sensors

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RollTrackerTest {

    /** 0° lies on the table, 90° stands upright. */
    private fun raised(deg: Double): FloatArray {
        val half = Math.toRadians(deg) / 2
        return floatArrayOf(sin(half).toFloat(), 0f, 0f, cos(half).toFloat())
    }

    /** Upright, turned [deg] like a steering wheel. */
    private fun leaning(deg: Double): FloatArray {
        val a = raised(90.0)
        val half = Math.toRadians(deg) / 2
        val z = sin(half).toFloat()
        val w = cos(half).toFloat()
        return floatArrayOf(a[0] * w, -a[0] * z, a[3] * z, a[3] * w)
    }

    @Test
    fun lyingFlat_forgetsTheLastAngle() {
        val tracker = RollTracker()
        tracker.update(leaning(20.0), 0)
        assertEquals(20f, kotlin.math.abs(tracker.roll), 0.5f)
        tracker.update(raised(5.0), 0)
        assertTrue(tracker.flat)
        assertEquals(0f, tracker.roll, 0f)
    }

    @Test
    fun atTheLimit_doesNotFlicker() {
        val tracker = RollTracker()
        tracker.update(raised(10.0), 0)
        // sin 17° = 0.29: enough to stay raised, not enough to leave the table.
        tracker.update(raised(17.0), 0)
        assertTrue(tracker.flat)
        tracker.update(raised(25.0), 0)
        assertFalse(tracker.flat)
        tracker.update(raised(17.0), 0)
        assertFalse(tracker.flat)
    }
}
