package com.customcamera.app.coach.match

import com.customcamera.app.coach.TEST_VIEW
import com.customcamera.app.coach.facts
import com.customcamera.app.coach.model.Box
import com.customcamera.app.coach.model.ContentFrame
import com.customcamera.app.coach.model.Pt
import com.customcamera.app.coach.model.SubjectKind
import com.customcamera.app.coach.model.Suggestion
import com.customcamera.app.coach.model.ViewSize
import com.customcamera.app.coach.scene.FrameStats
import com.customcamera.app.coach.subjectAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchTest {

    private val stats = FrameStats(meanLuma = 0.5f, darkFraction = 0.1f, brightFraction = 0.1f, warmth = 0f, blueFraction = 0f, contrast = 0.2f)

    @Test
    fun `place fits the photo inside the frame keeping aspect`() {
        val square = MatchReference(aspect = 1f, subject = null, kind = null, light = null)
        val place = square.place(ViewSize(1000f, 500f))
        assertEquals(500f, place.width, 0.01f)
        assertEquals(500f, place.height, 0.01f)
        assertEquals(250f, place.left, 0.01f)

        val tall = MatchReference(aspect = 0.5f, subject = null, kind = null, light = null)
        val tallPlace = tall.place(ViewSize(1000f, 1000f))
        assertEquals(500f, tallPlace.width, 0.01f)
        assertEquals(1000f, tallPlace.height, 0.01f)
    }

    @Test
    fun `target maps the normalized subject into the fitted photo`() {
        val ref = MatchReference(
            aspect = 1f,
            subject = Box(0.25f, 0.25f, 0.75f, 0.75f),
            kind = SubjectKind.FACE,
            light = null,
        )
        val target = ref.target(ViewSize(1000f, 500f))!!
        assertEquals(375f, target.left, 0.01f)
        assertEquals(625f, target.right, 0.01f)
        assertEquals(125f, target.top, 0.01f)
        assertEquals(375f, target.bottom, 0.01f)
    }

    @Test
    fun `needsTurn detects a wide photo in an upright frame`() {
        val wide = MatchReference(aspect = 1.5f, subject = null, kind = null, light = null)
        assertTrue(wide.needsTurn(ViewSize(900f, 1600f)))
        assertFalse(wide.needsTurn(ViewSize(1600f, 900f)))
        val square = MatchReference(aspect = 1f, subject = null, kind = null, light = null)
        assertFalse(square.needsTurn(ViewSize(900f, 1600f)))
    }

    @Test
    fun `measure offset and size`() {
        val subject = Box(100f, 100f, 300f, 300f)
        val target = Box(300f, 300f, 500f, 500f)
        // Centres (200,200) and (400,400): distance 282.8, diagonal 1414.2.
        assertEquals(0.2f, MatchMeasure.offset(subject, target, TEST_VIEW), 0.001f)
        assertEquals(1f, MatchMeasure.size(subject, target), 0.001f)
        val twice = Box(100f, 100f, 500f, 500f)
        assertEquals(2f, MatchMeasure.size(twice, subject), 0.001f)
    }

    @Test
    fun `ev stops follow luminance ratio with gamma`() {
        val bright = stats.copy(meanLuma = 0.4f)
        val dark = stats.copy(meanLuma = 0.2f)
        val stops = MatchMeasure.evStops(dark, bright)
        assertEquals(2.2f, stops, 0.01f)
        assertEquals(-2.2f, MatchMeasure.evStops(bright, dark), 0.01f)
        // Extreme differences are clamped to +-4 EV.
        assertEquals(4f, MatchMeasure.evStops(stats.copy(meanLuma = 0.05f), stats.copy(meanLuma = 0.9f)), 0.01f)
    }

    @Test
    fun `score is full when everything matches and drops with distance`() {
        val ref = MatchReference(1f, Box(0.25f, 0.25f, 0.75f, 0.75f), SubjectKind.FACE, stats)
        val target = ref.target(TEST_VIEW)!!
        val perfect = MatchMeasure.score(facts(subject = subjectAt(500f, 500f, 500f)), target, stats, stats)!!
        assertTrue(perfect.total >= 99)
        val far = MatchMeasure.score(facts(subject = subjectAt(100f, 100f, 500f)), target, stats, stats)!!
        assertTrue(far.total < perfect.total)
        assertNull(MatchMeasure.score(facts(subject = null), target, stats, stats))
    }

    @Test
    fun `coach asks for size first then place`() {
        val ref = MatchReference(1f, Box(0.25f, 0.25f, 0.75f, 0.75f), SubjectKind.FACE, stats)
        val coach = MatchCoach(ref)
        val small = subjectAt(500f, 500f, 150f)
        var tip: Suggestion? = null
        for (i in 0 until 40) {
            tip = coach.update(facts(ts = i * 33L, subject = small), stats, 5f).tip
        }
        assertTrue("expected MatchSize but was $tip", tip is Suggestion.MatchSize)
        val place = MatchCoach(ref)
        val offCenter = subjectAt(150f, 500f, 500f)
        var tip2: Suggestion? = null
        for (i in 0 until 40) {
            tip2 = place.update(facts(ts = i * 33L, subject = offCenter), stats, 5f).tip
        }
        assertTrue("expected MatchPlace but was $tip2", tip2 is Suggestion.MatchPlace)
    }

    @Test
    fun `coach reports matched for a matching frame`() {
        val ref = MatchReference(1f, Box(0.25f, 0.25f, 0.75f, 0.75f), SubjectKind.FACE, stats)
        val coach = MatchCoach(ref)
        var state: MatchState? = null
        for (i in 0 until 30) {
            state = coach.update(facts(ts = i * 33L, subject = subjectAt(500f, 500f, 500f)), stats, 5f)
        }
        assertNotNull(state)
        assertTrue(state!!.matched)
        assertTrue(state.score!!.total >= 95)
    }

    @Test
    fun `missing subject asks for the reference kind`() {
        val ref = MatchReference(1f, Box(0.25f, 0.25f, 0.75f, 0.75f), SubjectKind.OBJECT, stats)
        val coach = MatchCoach(ref)
        var tip: Suggestion? = null
        for (i in 0 until 30) {
            tip = coach.update(facts(ts = i * 33L, subject = null), stats, 5f).tip
        }
        assertEquals(Suggestion.MatchSubject(SubjectKind.OBJECT), tip)
    }

    @Test
    fun `content frame fit helper stays centered`() {
        val place = ContentFrame.visible(ViewSize(800f, 600f), 1f, fit = true)
        assertEquals(600f, place.width, 0.01f)
        assertEquals(600f, place.height, 0.01f)
        assertEquals(100f, place.left, 0.01f)
        assertEquals(0f, place.top, 0.01f)
    }
}
