package com.customcamera.app.coach.steps

import com.customcamera.app.coach.TEST_VIEW
import com.customcamera.app.coach.ai.CameraMove
import com.customcamera.app.coach.ai.MoveProgress
import com.customcamera.app.coach.facts
import com.customcamera.app.coach.model.PanAngles
import com.customcamera.app.coach.subjectAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StepAndMoveTest {

    @Test
    fun `level step ticks after the hold time`() {
        val checker = StepChecker(StepCheck.LEVEL, holdMs = 800)
        assertEquals(0f, checker.update(facts(ts = 0, roll = 0.5f)), 0.001f)
        assertEquals(0.5f, checker.update(facts(ts = 400, roll = 0.5f)), 0.001f)
        assertEquals(1f, checker.update(facts(ts = 900, roll = 0.5f)), 0.001f)
    }

    @Test
    fun `level step resets when tilted too far`() {
        val checker = StepChecker(StepCheck.LEVEL, holdMs = 800)
        checker.update(facts(ts = 0, roll = 0.5f))
        assertEquals(0f, checker.update(facts(ts = 300, roll = 5f)), 0.001f)
        assertEquals(0f, checker.update(facts(ts = 500, roll = 0.5f)), 0.001f)
    }

    @Test
    fun `third placement checks subject x`() {
        val checker = StepChecker(StepCheck.LEFT_THIRD, holdMs = 100)
        // x = 333 / 1000 is within tolerance of one third.
        assertEquals(0f, checker.update(facts(ts = 0, subject = subjectAt(333f, 500f, 200f))), 0.001f)
        assertEquals(1f, checker.update(facts(ts = 200, subject = subjectAt(333f, 500f, 200f))), 0.001f)
    }

    @Test
    fun `closer step measures growth from first sighting`() {
        val checker = StepChecker(StepCheck.CLOSER, holdMs = 100)
        assertEquals(0f, checker.update(facts(ts = 0, subject = subjectAt(500f, 500f, 200f))), 0.001f)
        // 250/200 wide = 1.56x area, above the 1.35 ratio; the hold starts here.
        assertEquals(0f, checker.update(facts(ts = 50, subject = subjectAt(500f, 500f, 250f))), 0.001f)
        assertEquals(0.5f, checker.update(facts(ts = 100, subject = subjectAt(500f, 500f, 250f))), 0.001f)
        assertEquals(1f, checker.update(facts(ts = 200, subject = subjectAt(500f, 500f, 250f))), 0.001f)
    }

    @Test
    fun `none step never verifies`() {
        val checker = StepChecker(StepCheck.NONE, holdMs = 100)
        assertEquals(0f, checker.update(facts(ts = 1000, roll = 0f)), 0.001f)
    }

    @Test
    fun `move arrow fills as the view changes`() {
        val progress = MoveProgress(CameraMove.AIM_RIGHT)
        val focalPx = 1000f
        // Subject starts centered; as the phone turns right the subject slides left.
        val start = facts(ts = 0, subject = subjectAt(500f, 500f, 200f))
        val moved = facts(ts = 100, subject = subjectAt(200f, 500f, 200f))
        assertEquals(0f, progress.update(PanAngles.ZERO, start, focalPx), 0.001f)
        val p = progress.update(PanAngles.ZERO, moved, focalPx)
        assertTrue("progress should grow, was $p", p > 0.5f)
        val wrongWay = MoveProgress(CameraMove.AIM_LEFT)
        wrongWay.update(PanAngles.ZERO, start, focalPx)
        assertEquals(0f, wrongWay.update(PanAngles.ZERO, moved, focalPx), 0.001f)
    }

    @Test
    fun `closer move fills from growth`() {
        val progress = MoveProgress(CameraMove.CLOSER)
        val focalPx = 1000f
        val start = facts(ts = 0, subject = subjectAt(500f, 500f, 200f))
        val close = facts(ts = 100, subject = subjectAt(500f, 500f, 260f))
        progress.update(PanAngles.ZERO, start, focalPx)
        val p = progress.update(PanAngles.ZERO, close, focalPx)
        assertEquals(1f, p, 0.001f)
    }
}
