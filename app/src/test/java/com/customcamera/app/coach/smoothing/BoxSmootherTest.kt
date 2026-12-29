package com.customcamera.app.coach.smoothing

import com.customcamera.app.coach.model.Box
import com.customcamera.app.coach.model.Pt
import org.junit.Assert.assertEquals
import org.junit.Test

class BoxSmootherTest {

    @Test
    fun firstBoxPassesThrough() {
        val smoother = BoxSmoother(alphaCenter = 0.25f, alphaSize = 0.2f)
        val box = Box.fromCenter(Pt(100f, 100f), 50f, 80f)
        assertEquals(box, smoother.smooth(box))
    }

    @Test
    fun centerAndSizeSmoothedWithTheirOwnAlphas() {
        val smoother = BoxSmoother(alphaCenter = 0.25f, alphaSize = 0.2f)
        smoother.smooth(Box.fromCenter(Pt(100f, 100f), 100f, 100f))
        val out = smoother.smooth(Box.fromCenter(Pt(200f, 100f), 200f, 100f))
        // Center moved 25% of the way, size 20% of the way.
        assertEquals(125f, out.center.x, 1e-3f)
        assertEquals(100f, out.center.y, 1e-3f)
        assertEquals(120f, out.width, 1e-3f)
        assertEquals(100f, out.height, 1e-3f)
    }

    @Test
    fun resetForgetsHistory() {
        val smoother = BoxSmoother(alphaCenter = 0.25f, alphaSize = 0.2f)
        smoother.smooth(Box.fromCenter(Pt(100f, 100f), 100f, 100f))
        smoother.reset()
        val box = Box.fromCenter(Pt(900f, 900f), 40f, 40f)
        assertEquals(box, smoother.smooth(box))
    }
}
