package com.customcamera.app.coach.sensors

import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.smoothing.EmaAngleDeg

/** Smoothed roll, reset while the phone points straight down or up, where roll is undefined. */
class RollTracker {

    private val ema = EmaAngleDeg(TuningParams.ROLL_EMA_ALPHA)

    /** Degrees, + to the right; 0 while [flat]. */
    var roll = 0f
        private set

    var flat = false
        private set

    fun update(rotationVector: FloatArray, displayRotation: Int) {
        val raw = RollMath.rollDegrees(
            rotationVector, displayRotation,
            // Harder to leave than to enter, so the level line doesn't flicker.
            if (flat) TuningParams.ROLL_LEAVE_FLAT_MAGNITUDE else TuningParams.ROLL_MIN_HORIZONTAL_MAGNITUDE,
        )
        flat = raw == null
        if (raw == null) {
            ema.reset()
            roll = 0f
        } else {
            roll = ema.filter(raw)
        }
    }

    fun reset() {
        ema.reset()
        flat = false
    }
}

