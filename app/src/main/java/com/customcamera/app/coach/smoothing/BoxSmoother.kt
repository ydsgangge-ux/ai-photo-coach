package com.customcamera.app.coach.smoothing

import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.model.Box
import com.customcamera.app.coach.model.Pt

/** Smooths a subject box with separate EMAs on center and size. */
class BoxSmoother(
    alphaCenter: Float = TuningParams.BOX_CENTER_EMA_ALPHA,
    alphaSize: Float = TuningParams.BOX_SIZE_EMA_ALPHA,
) {
    private val center = Ema2D(alphaCenter)
    private val size = Ema2D(alphaSize)

    fun smooth(box: Box): Box {
        val c = center.filter(box.center)
        val s = size.filter(Pt(box.width, box.height))
        return Box.fromCenter(c, s.x, s.y)
    }

    fun reset() {
        center.reset()
        size.reset()
    }
}

