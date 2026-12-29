package com.customcamera.app.coach.rules

import com.customcamera.app.coach.facts
import com.customcamera.app.coach.model.BodyPose
import com.customcamera.app.coach.model.Joint
import com.customcamera.app.coach.model.PortraitIssue
import com.customcamera.app.coach.model.Pt
import com.customcamera.app.coach.model.SubjectKind
import com.customcamera.app.coach.model.Suggestion
import com.customcamera.app.coach.subjectAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The test view is 1000 x 1000. */
class PortraitRuleTest {

    private val rule = PortraitRule()

    private fun issue(faceY: Float, size: Float = 100f, vararg joints: Pair<Joint, Float>) =
        (
            rule.evaluate(
                facts(subject = subjectAt(500f, faceY, size)).copy(
                    pose = BodyPose(joints.associate { (j, y) -> j to Pt(500f, y) }),
                ),
            ) as Suggestion.PortraitFraming?
            )?.issue

    @Test
    fun faceOnTheUpperThird_isFine() = assertNull(issue(333f))

    @Test
    fun faceInTheMiddle_leavesTooMuchHeadroom_untilClearlyFixed() {
        assertEquals(PortraitIssue.TOO_MUCH_HEADROOM, issue(520f))
        assertEquals(PortraitIssue.TOO_MUCH_HEADROOM, issue(420f)) // holds inside the band
        assertNull(issue(370f))
        assertNull(issue(420f)) // and doesn't come back inside it
    }

    @Test
    fun headTouchingTheTop() = assertEquals(PortraitIssue.HEAD_AT_EDGE, issue(90f))

    @Test
    fun closeUp_mayCropTheHair() = assertNull(issue(260f, size = 480f))

    @Test
    fun cutThroughTheKnees() {
        assertEquals(PortraitIssue.CUT_AT_KNEES, issue(333f, 100f, Joint.LEFT_KNEE to 970f))
        assertNull(issue(333f, 100f, Joint.LEFT_KNEE to 800f))
    }

    @Test
    fun visibleAnkles_meanTheKneesAreFine() = assertNull(
        issue(333f, 100f, Joint.LEFT_KNEE to 970f, Joint.LEFT_ANKLE to 900f),
    )

    @Test
    fun cutThroughTheAnkles() =
        assertEquals(PortraitIssue.CUT_AT_FEET, issue(333f, 100f, Joint.RIGHT_ANKLE to 980f))

    @Test
    fun objectsHaveNoHeadroom() = assertNull(
        rule.evaluate(facts(subject = subjectAt(500f, 700f, 100f, kind = SubjectKind.OBJECT))),
    )
}
