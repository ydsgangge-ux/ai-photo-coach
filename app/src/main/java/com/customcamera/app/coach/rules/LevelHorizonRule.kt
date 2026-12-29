package com.customcamera.app.coach.rules

import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.model.Suggestion
import kotlin.math.abs

/** Fires when |roll| ≥ [fireDeg], clears once |roll| drops below [clearDeg]. */
class LevelHorizonRule(
    private val fireDeg: Float = TuningParams.LEVEL_FIRE_DEG,
    private val clearDeg: Float = TuningParams.LEVEL_CLEAR_DEG,
) : Rule {

    private var active = false

    override fun evaluate(f: FrameFacts): Suggestion? {
        val tilt = abs(f.rollDegrees)
        if (!active && tilt >= fireDeg) {
            active = true
        } else if (active && tilt < clearDeg) {
            active = false
        }
        return if (active) Suggestion.LevelHorizon(f.rollDegrees) else null
    }

    override fun reset() {
        active = false
    }
}

