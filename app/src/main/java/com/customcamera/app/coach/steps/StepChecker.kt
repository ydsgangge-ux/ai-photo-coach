package com.customcamera.app.coach.steps

import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.model.FrameFacts
import kotlin.math.abs

/** What the phone can verify by itself about a step. [id] is the AI's word for it. */
enum class StepCheck(val id: String) {
    NONE("none"),
    LEVEL("level"),
    LEFT_THIRD("left_third"),
    RIGHT_THIRD("right_third"),
    CENTER("center"),
    CLOSER("closer"),
    FARTHER("farther"),
    ;

    companion object {
        fun fromId(id: String?): StepCheck = entries.firstOrNull { it.id == id } ?: NONE
    }
}

/**
 * Watches one step of an idea: its condition must hold for [holdMs] without a break. Create a new
 * one for every step.
 */
class StepChecker(
    val check: StepCheck,
    private val holdMs: Long = TuningParams.STEP_HOLD_MS,
) {
    private var since = -1L
    private var startArea: Float? = null

    /** How far through the hold we are, 0..1. 1 = done. */
    fun update(f: FrameFacts): Float {
        if (!met(f)) {
            since = -1L
            return 0f
        }
        if (since < 0) since = f.timestampMs
        return ((f.timestampMs - since).toFloat() / holdMs).coerceIn(0f, 1f)
    }

    private fun met(f: FrameFacts): Boolean {
        if (check == StepCheck.NONE || f.viewSize.isEmpty) return false
        if (check == StepCheck.LEVEL) return abs(f.rollDegrees) <= TuningParams.STEP_LEVEL_DEG
        val box = f.subject?.box ?: return false
        val x = box.center.x / f.viewSize.width
        val area = box.area / f.viewSize.area
        return when (check) {
            StepCheck.LEFT_THIRD -> near(x, 1f / 3f)
            StepCheck.RIGHT_THIRD -> near(x, 2f / 3f)
            StepCheck.CENTER -> near(x, 0.5f)
            StepCheck.CLOSER, StepCheck.FARTHER -> {
                // The first sighting is what "closer" is measured from.
                val start = startArea ?: area.also { startArea = it }
                if (start <= 0f) return false
                if (check == StepCheck.CLOSER) {
                    area / start >= TuningParams.STEP_CLOSER_RATIO
                } else {
                    area / start <= TuningParams.STEP_FARTHER_RATIO
                }
            }
            StepCheck.NONE, StepCheck.LEVEL -> false
        }
    }

    private fun near(x: Float, wanted: Float) =
        abs(x - wanted) <= TuningParams.STEP_PLACE_TOLERANCE
}
