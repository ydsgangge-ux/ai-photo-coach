package com.customcamera.app.coach.detectors

import com.customcamera.app.coach.model.Box
import com.customcamera.app.coach.model.Pt
import com.customcamera.app.coach.model.Subject
import com.customcamera.app.coach.model.SubjectKind
import com.customcamera.app.coach.model.ViewSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrimarySubjectSelectorTest {

    private val view = ViewSize(1000f, 1000f)

    private fun selector() = PrimarySubjectSelector(
        minConfidence = 0.5f,
        minAreaFraction = 0.01f,
        challengerAreaRatio = 1.25f,
        challengerFrames = 10,
        missFramesToDrop = 5,
        matchMinIou = 0.2f,
    )

    private fun face(cx: Float, cy: Float, side: Float, conf: Float = 1f) =
        Subject(Box.fromCenter(Pt(cx, cy), side, side), SubjectKind.FACE, conf)

    private fun obj(cx: Float, cy: Float, side: Float, conf: Float = 1f) =
        Subject(Box.fromCenter(Pt(cx, cy), side, side), SubjectKind.OBJECT, conf)

    @Test
    fun prefersFaceOverLargerObject() {
        val s = selector()
        val picked = s.select(listOf(obj(500f, 500f, 400f), face(200f, 200f, 120f)), view)
        assertEquals(SubjectKind.FACE, picked!!.kind)
    }

    @Test
    fun picksLargestFace() {
        val s = selector()
        val big = face(700f, 700f, 200f)
        val picked = s.select(listOf(face(200f, 200f, 120f), big), view)
        assertEquals(big.box, picked!!.box)
    }

    @Test
    fun filtersLowConfidenceAndTinyCandidates() {
        val s = selector()
        assertNull(s.select(listOf(obj(500f, 500f, 300f, conf = 0.4f)), view))
        assertNull(s.select(listOf(face(500f, 500f, 50f)), view)) // 2500 px² < 1% of view
    }

    @Test
    fun sticky_slightlyLargerCandidateNeverSteals() {
        val s = selector()
        val a = face(200f, 200f, 120f)
        assertEquals(a.box, s.select(listOf(a), view)!!.box)
        // 1.1x side = 1.21x area, below the 1.25x challenger threshold.
        val b = face(700f, 700f, 132f)
        repeat(50) {
            assertEquals(a.box, s.select(listOf(a, b), view)!!.box)
        }
    }

    @Test
    fun challengerTakesOverAfterTenConsecutiveFrames() {
        val s = selector()
        val a = face(200f, 200f, 120f)
        val b = face(700f, 700f, 160f) // 1.78x area
        s.select(listOf(a), view)
        repeat(9) {
            assertEquals("frame $it must still be A", a.box, s.select(listOf(a, b), view)!!.box)
        }
        assertEquals(b.box, s.select(listOf(a, b), view)!!.box)
    }

    @Test
    fun challengerCountResetsWhenItDisappears() {
        val s = selector()
        val a = face(200f, 200f, 120f)
        val b = face(700f, 700f, 160f)
        s.select(listOf(a), view)
        repeat(9) { s.select(listOf(a, b), view) }
        // Challenger missing for one frame resets the streak.
        assertEquals(a.box, s.select(listOf(a), view)!!.box)
        repeat(9) {
            assertEquals(a.box, s.select(listOf(a, b), view)!!.box)
        }
        assertEquals(b.box, s.select(listOf(a, b), view)!!.box)
    }

    @Test
    fun briefDropoutKeepsSubject() {
        val s = selector()
        val a = face(500f, 500f, 120f)
        s.select(listOf(a), view)
        repeat(4) {
            assertEquals(a.box, s.select(emptyList(), view)!!.box)
        }
        assertEquals(a.box, s.select(listOf(a), view)!!.box)
        // Miss counter was reset, so another 4-frame dropout still holds.
        repeat(4) {
            assertEquals(a.box, s.select(emptyList(), view)!!.box)
        }
    }

    @Test
    fun droppedAfterFiveConsecutiveMisses() {
        val s = selector()
        s.select(listOf(face(500f, 500f, 120f)), view)
        repeat(4) { s.select(emptyList(), view) }
        assertNull(s.select(emptyList(), view))
    }

    @Test
    fun fallsBackToObjectWhenFaceGoneForGood() {
        val s = selector()
        val o = obj(600f, 600f, 200f)
        s.select(listOf(face(200f, 200f, 120f)), view)
        repeat(4) { s.select(listOf(o), view) }
        assertEquals(o.box, s.select(listOf(o), view)!!.box)
    }

    @Test
    fun faceChallengerBeatsObjectIncumbentAfterTenFrames() {
        val s = selector()
        val o = obj(600f, 600f, 200f)
        val f = face(300f, 300f, 120f) // smaller, but faces outrank objects
        s.select(listOf(o), view)
        repeat(9) {
            assertEquals(SubjectKind.OBJECT, s.select(listOf(o, f), view)!!.kind)
        }
        assertEquals(SubjectKind.FACE, s.select(listOf(o, f), view)!!.kind)
    }

    @Test
    fun challengerIdentitySwapRestartsStreak() {
        val s = selector()
        val a = face(200f, 200f, 120f)
        val b = face(700f, 700f, 160f)
        s.select(listOf(a), view)
        repeat(9) { s.select(listOf(a, b), view) }
        // Frame 10: B replaced by an unrelated D elsewhere; D starts its own streak.
        val d = face(700f, 150f, 160f)
        assertEquals(a.box, s.select(listOf(a, d), view)!!.box)
        repeat(8) {
            assertEquals(a.box, s.select(listOf(a, d), view)!!.box)
        }
        assertEquals(d.box, s.select(listOf(a, d), view)!!.box)
    }

    @Test
    fun followsMovingSubject() {
        val s = selector()
        var cx = 500f
        s.select(listOf(face(cx, 500f, 200f)), view)
        repeat(20) {
            cx += 20f // 10% of box per frame, IoU stays high
            val picked = s.select(listOf(face(cx, 500f, 200f)), view)!!
            assertEquals(cx, picked.box.center.x, 0.01f)
        }
    }

    @Test
    fun trackId_staysWithOneSubjectAndChangesOnSwitch() {
        val s = selector()
        val a = face(200f, 200f, 120f)
        val b = face(700f, 700f, 160f)
        val first = s.select(listOf(a), view)!!.trackId
        repeat(9) { assertEquals(first, s.select(listOf(a, b), view)!!.trackId) }
        val second = s.select(listOf(a, b), view)!!.trackId
        assertNotEquals(first, second)
        assertEquals(second, s.select(listOf(a, b), view)!!.trackId)
    }

    @Test
    fun trackId_isNeverReusedAfterReset() {
        val s = selector()
        val a = face(200f, 200f, 120f)
        val first = s.select(listOf(a), view)!!.trackId
        s.reset()
        assertNotEquals(first, s.select(listOf(a), view)!!.trackId)
    }
}
