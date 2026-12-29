package com.customcamera.app.coach.rules

import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.model.Joint
import com.customcamera.app.coach.model.PortraitIssue
import com.customcamera.app.coach.model.SubjectKind
import com.customcamera.app.coach.model.Suggestion

/**
 * Space above the head, and joints cut by the bottom edge. Needs a face as the subject; the body is
 * optional. Each issue has its own fire and clear limits.
 */
class PortraitRule : Rule {

    private var active: PortraitIssue? = null

    override fun evaluate(f: FrameFacts): Suggestion? {
        val face = f.subject?.takeIf { it.kind == SubjectKind.FACE }
        if (face == null || f.viewSize.isEmpty) {
            reset()
            return null
        }
        active = PortraitIssue.entries.firstOrNull { applies(it, f, holding = it == active) }
        return active?.let { Suggestion.PortraitFraming(it) }
    }

    private fun applies(issue: PortraitIssue, f: FrameFacts, holding: Boolean): Boolean {
        val face = f.subject!!.box
        val height = f.viewSize.height
        val headroom =
            (face.top - TuningParams.HAIR_ABOVE_FACE_FRACTION * face.height) / height
        return when (issue) {
            PortraitIssue.TOO_MUCH_HEADROOM -> headroom > if (holding) {
                TuningParams.HEADROOM_MUCH_CLEAR
            } else {
                TuningParams.HEADROOM_MUCH_FIRE
            }
            PortraitIssue.HEAD_AT_EDGE ->
                face.area / f.viewSize.area < TuningParams.HEADROOM_CLOSE_UP_AREA &&
                    headroom < if (holding) {
                        TuningParams.HEADROOM_LITTLE_CLEAR
                    } else {
                        TuningParams.HEADROOM_LITTLE_FIRE
                    }
            // Ankles in view mean the knees are not the problem.
            PortraitIssue.CUT_AT_KNEES ->
                f.joint(Joint.LEFT_ANKLE, Joint.RIGHT_ANKLE) == null &&
                    cutAt(f, holding, Joint.LEFT_KNEE, Joint.RIGHT_KNEE)
            PortraitIssue.CUT_AT_FEET ->
                cutAt(f, holding, Joint.LEFT_ANKLE, Joint.RIGHT_ANKLE)
        }
    }

    /** True when the lower of the two joints sits right on the bottom edge. */
    private fun cutAt(f: FrameFacts, holding: Boolean, left: Joint, right: Joint): Boolean {
        val y = f.joint(left, right) ?: return false
        val margin = if (holding) TuningParams.JOINT_CUT_CLEAR else TuningParams.JOINT_CUT_FIRE
        return y > f.viewSize.height * (1f - margin)
    }

    private fun FrameFacts.joint(left: Joint, right: Joint): Float? {
        val joints = pose?.joints ?: return null
        return listOfNotNull(joints[left]?.y, joints[right]?.y).maxOrNull()
    }

    override fun reset() {
        active = null
    }
}

