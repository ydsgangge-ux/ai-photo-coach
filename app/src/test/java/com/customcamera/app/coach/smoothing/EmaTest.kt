package com.customcamera.app.coach.smoothing

import com.customcamera.app.coach.model.Pt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EmaTest {

    @Test
    fun firstSample_passesThrough() {
        assertEquals(42f, Ema1D(0.1f).filter(42f), 0f)
    }

    @Test
    fun secondSample_movesByAlpha() {
        val ema = Ema1D(0.25f)
        ema.filter(0f)
        assertEquals(2.5f, ema.filter(10f), 1e-4f)
    }

    @Test
    fun convergesToConstantInput() {
        val ema = Ema1D(0.15f)
        var v = 0f
        repeat(200) { v = ema.filter(100f) }
        assertEquals(100f, v, 0.01f)
    }

    @Test
    fun reset_startsFresh() {
        val ema = Ema1D(0.1f)
        ema.filter(100f)
        ema.reset()
        assertEquals(7f, ema.filter(7f), 0f)
    }

    @Test
    fun angle_smoothsWithoutWrap() {
        val ema = EmaAngleDeg(0.25f)
        ema.filter(170f)
        assertEquals(175f, ema.filter(-170f), 1e-3f)
    }

    @Test
    fun angle_convergesAcrossSeam() {
        val ema = EmaAngleDeg(0.25f)
        var v = ema.filter(170f)
        var lastDist = angularDistance(v, -170f)
        repeat(60) {
            v = ema.filter(-170f)
            val dist = angularDistance(v, -170f)
            assertTrue("distance must shrink every step", dist <= lastDist + 1e-4f)
            lastDist = dist
        }
        assertTrue(lastDist < 0.1f)
    }

    @Test
    fun angle_outputAlwaysNormalized() {
        val ema = EmaAngleDeg(0.5f)
        ema.filter(179f)
        val v = ema.filter(-179f)
        assertTrue(v in -180f..180f)
    }

    @Test
    fun ema2d_smoothsBothComponents() {
        val ema = Ema2D(0.5f)
        ema.filter(Pt(0f, 0f))
        val p = ema.filter(Pt(10f, -10f))
        assertEquals(5f, p.x, 1e-4f)
        assertEquals(-5f, p.y, 1e-4f)
    }

    private fun angularDistance(a: Float, b: Float): Float {
        var d = abs(a - b) % 360f
        if (d > 180f) d = 360f - d
        return d
    }
}
