package com.customcamera.app.coach.model

import com.customcamera.app.coach.scene.FrameStats

enum class SubjectKind { FACE, OBJECT }

data class Subject(
    val box: Box,               // view coordinates
    val kind: SubjectKind,
    val confidence: Float,
    /** Identity across frames, assigned by PrimarySubjectSelector. */
    val trackId: Int = 0,
)

/** Body joints the portrait tips care about. */
enum class Joint { NOSE, LEFT_KNEE, RIGHT_KNEE, LEFT_ANKLE, RIGHT_ANKLE }

/** The joints found with enough confidence, same coordinates as the subject box. */
data class BodyPose(val joints: Map<Joint, Pt>) {
    fun offsetBy(dx: Float, dy: Float): BodyPose =
        BodyPose(joints.mapValues { (_, p) -> Pt(p.x + dx, p.y + dy) })
}

data class FrameFacts(
    val timestampMs: Long,
    val viewSize: ViewSize,     // preview-view coordinate space
    val subject: Subject?,      // primary subject, smoothed, view coordinates
    val rollDegrees: Float,     // screen-relative, positive = tilted right
    val zoomRatio: Float = 1f,
    val maxZoomRatio: Float = 1f,
    val minZoomRatio: Float = 1f,
    /** The person's body, or null when unknown. Never drawn, only judged. */
    val pose: BodyPose? = null,
    /** Light and colour of the frame, or null when not sampled yet. */
    val stats: FrameStats? = null,
)

