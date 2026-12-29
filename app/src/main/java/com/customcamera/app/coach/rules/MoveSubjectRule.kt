package com.customcamera.app.coach.rules

import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.model.Pt
import com.customcamera.app.coach.model.Suggestion
import com.customcamera.app.coach.model.ViewSize
import com.customcamera.app.coach.style.TargetPlace

/**
 * Suggests moving the subject to the nearest thirds power point. Fire/clear distances are
 * fractions of the view diagonal; the target stays fixed while active unless another point is much closer.
 */
class MoveSubjectRule(
    private val fireFraction: Float = TuningParams.MOVE_FIRE_FRACTION,
    private val clearFraction: Float = TuningParams.MOVE_CLEAR_FRACTION,
    private val targetStickyFraction: Float = TuningParams.MOVE_TARGET_STICKY_FRACTION,
) : Rule {

    private var active = false
    private var target: Pt? = null

    /** Subject placement target; changed by the active shooting style. */
    var placement: TargetPlace = TargetPlace.THIRDS

    override fun evaluate(f: FrameFacts): Suggestion? {
        val subject = f.subject ?: run {
            reset()
            return null
        }
        val center = subject.box.center
        val diag = f.viewSize.diagonal
        val nearest = targets(f.viewSize).minByOrNull { it.distanceTo(center) } ?: return null
        val nearestDist = nearest.distanceTo(center)

        if (!active && nearestDist > fireFraction * diag) {
            active = true
            target = nearest
        } else if (active && nearestDist < clearFraction * diag) {
            active = false
            target = null
        }
        if (!active) return null

        // Keep the previous target unless the nearest is closer by more than the sticky margin.
        val sticky = target?.takeIf {
            it.distanceTo(center) <= nearestDist + targetStickyFraction * diag
        } ?: nearest
        target = sticky
        return Suggestion.MoveSubject(from = center, to = sticky)
    }

    override fun reset() {
        active = false
        target = null
    }

    private fun targets(view: ViewSize): List<Pt> = when (placement) {
        TargetPlace.THIRDS -> view.powerPoints()
        TargetPlace.GOLDEN -> GOLDEN_POINTS.map { (fx, fy) -> Pt(view.width * fx, view.height * fy) }
        TargetPlace.CENTER -> listOf(view.center)
    }

    private companion object {
        val GOLDEN_POINTS = listOf(
            0.382f to 0.382f,
            0.618f to 0.382f,
            0.382f to 0.618f,
            0.618f to 0.618f,
        )
    }
}

