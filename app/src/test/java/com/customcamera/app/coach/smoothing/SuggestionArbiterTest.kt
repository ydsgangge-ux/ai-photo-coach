package com.customcamera.app.coach.smoothing

import com.customcamera.app.coach.facts
import com.customcamera.app.coach.model.Pt
import com.customcamera.app.coach.model.Subject
import com.customcamera.app.coach.model.Suggestion
import com.customcamera.app.coach.subjectAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestionArbiterTest {

    private val arbiter = SuggestionArbiter(
        surfaceFrames = 15,
        clearFrames = 10,
        wellComposedMs = 1200L,
        cooldownMs = 2000L,
    )

    private val defaultSubject = subjectAt(500f, 500f, 200f)
    private var ts = 0L
    private val dt = 33L

    private fun step(
        candidates: List<Suggestion>,
        subject: Subject? = defaultSubject,
    ): Suggestion? {
        ts += dt
        return arbiter.update(facts(ts = ts, subject = subject), candidates)
    }

    private val level = Suggestion.LevelHorizon(3f)
    private val move = Suggestion.MoveSubject(Pt(500f, 500f), Pt(333f, 333f))
    private val zoom = Suggestion.ZoomTo(2f, com.customcamera.app.coach.model.Box(250f, 250f, 750f, 750f))

    @Test
    fun surfacesAfterExactly15WinningFrames() {
        repeat(14) {
            assertNull("frame ${it + 1} must be quiet", step(listOf(level)))
        }
        assertEquals(level, step(listOf(level)))
    }

    @Test
    fun flickeringCandidatesNeverSurface() {
        repeat(100) {
            val c = if (it % 2 == 0) listOf(level) else listOf(move)
            assertNull(step(c))
        }
    }

    @Test
    fun persistsThroughBriefQuietThenCelebratesAndCoolsDown() {
        repeat(15) { step(listOf(level)) }

        // 9 quiet frames keep it up.
        repeat(9) {
            assertEquals(level, step(emptyList()))
        }
        // 10th quiet frame clears it -> WellComposed.
        assertEquals(Suggestion.WellComposed, step(emptyList()))
        val celebrationStart = ts

        // Celebration holds ~1.2 s.
        var out: Suggestion? = Suggestion.WellComposed
        var guard = 0
        while (out == Suggestion.WellComposed && guard++ < 100) {
            out = step(emptyList())
        }
        assertNull(out)
        val celebrationLen = ts - dt - celebrationStart
        assertTrue("celebration was $celebrationLen ms", celebrationLen in 1100..1400)

        // Cooldown ~2 s, then a fresh 15-frame gate.
        val cooldownStart = ts
        var reSurfaced: Suggestion? = null
        guard = 0
        while (reSurfaced == null && guard++ < 200) {
            reSurfaced = step(listOf(level))
        }
        assertEquals(level, reSurfaced)
        val silentMs = ts - cooldownStart
        assertTrue(
            "resurfaced after $silentMs ms, expected ≥ cooldown + gate",
            silentMs >= 2000 + 14 * dt,
        )
    }

    @Test
    fun higherPriorityTakesOverThroughItsOwnGate() {
        repeat(15) { step(listOf(move)) }
        assertEquals(move, step(listOf(move)))

        repeat(14) {
            assertEquals("still move at frame $it", move, step(listOf(move, Suggestion.TooTight)))
        }
        assertEquals(Suggestion.TooTight, step(listOf(move, Suggestion.TooTight)))
    }

    @Test
    fun lowerPriorityNeverInterrupts() {
        repeat(15) { step(listOf(level)) }
        repeat(50) {
            assertEquals(level, step(listOf(level, zoom)))
        }
    }

    @Test
    fun activePayloadRefreshesEveryFrame() {
        repeat(15) { step(listOf(move)) }
        val updated = Suggestion.MoveSubject(Pt(480f, 490f), Pt(333f, 333f))
        assertEquals(updated, step(listOf(updated)))
    }

    @Test
    fun idleWellComposedShowsOnceUntilSubjectLost() {
        // Nothing to fix, subject present -> checkmark after the gate.
        repeat(14) { assertNull(step(listOf(Suggestion.WellComposed))) }
        assertEquals(Suggestion.WellComposed, step(listOf(Suggestion.WellComposed)))

        // Wait out celebration and cooldown.
        repeat(120) { step(listOf(Suggestion.WellComposed)) }

        // Consumed: stays quiet.
        repeat(100) {
            assertNull(step(listOf(Suggestion.WellComposed)))
        }

        // Losing the subject re-arms it.
        step(emptyList(), subject = null)
        repeat(14) { assertNull(step(listOf(Suggestion.WellComposed))) }
        assertEquals(Suggestion.WellComposed, step(listOf(Suggestion.WellComposed)))
    }

    @Test
    fun losingSubjectClearsSilently() {
        repeat(15) { step(listOf(move)) }
        // Subject gone: holds 9 frames, then clears with no WellComposed.
        repeat(9) {
            assertEquals(move, step(emptyList(), subject = null))
        }
        assertNull(step(emptyList(), subject = null))
        assertNull(step(emptyList(), subject = null))
    }

    @Test
    fun noFalseCelebrationWhenActiveClearsWhileAnotherRuleFires() {
        // ZoomTo active, then TooTight replaces it: no WellComposed, TooTight after 15 total wins.
        repeat(15) { step(listOf(zoom)) }
        repeat(9) {
            assertEquals(zoom, step(listOf(Suggestion.TooTight)))
        }
        // Clear frame: silent (no WellComposed), TooTight gate at 10/15.
        assertNull(step(listOf(Suggestion.TooTight)))
        repeat(4) {
            assertNull(step(listOf(Suggestion.TooTight)))
        }
        assertEquals(Suggestion.TooTight, step(listOf(Suggestion.TooTight)))
    }

    @Test
    fun exactlyOneSuggestionVisibleAtAllTimes() {
        // All candidates at once: TooTight wins once surfaced.
        val all = listOf(move, level, zoom, Suggestion.TooTight, Suggestion.WellComposed)
        repeat(14) { assertNull(step(all)) }
        repeat(50) {
            assertEquals(Suggestion.TooTight, step(all))
        }
    }
}
