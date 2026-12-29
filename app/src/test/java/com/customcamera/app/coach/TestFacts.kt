package com.customcamera.app.coach

import com.customcamera.app.coach.model.Box
import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.model.Pt
import com.customcamera.app.coach.model.Subject
import com.customcamera.app.coach.model.SubjectKind
import com.customcamera.app.coach.model.ViewSize

val TEST_VIEW = ViewSize(1000f, 1000f)

fun subjectAt(cx: Float, cy: Float, w: Float, h: Float = w, kind: SubjectKind = SubjectKind.FACE) =
    Subject(Box.fromCenter(Pt(cx, cy), w, h), kind, 1f)

fun facts(
    ts: Long = 0L,
    subject: Subject? = null,
    roll: Float = 0f,
    zoom: Float = 1f,
    maxZoom: Float = 5f,
    view: ViewSize = TEST_VIEW,
) = FrameFacts(
    timestampMs = ts,
    viewSize = view,
    subject = subject,
    rollDegrees = roll,
    zoomRatio = zoom,
    maxZoomRatio = maxZoom,
)
