package com.customcamera.app.coach.rules

import com.customcamera.app.coach.facts
import com.customcamera.app.coach.model.Suggestion
import com.customcamera.app.coach.subjectAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoveSubjectRuleTest {

    private val rule = MoveSubjectRule(
        fireFraction = 0.12f,
        clearFraction = 0.07f,
        targetStickyFraction = 0.03f,
    )

    // View 1000x1000: diagonal ≈ 1414, power points at (333/667, 333/667).

    @Test
    fun noSubject_noSuggestion() {
        assertNull(rule.evaluate(facts(subject = null)))
    }

    @Test
    fun deadCenterSubject_firesTowardAPowerPoint() {
        // Center is ~236 px (16.7% of diagonal) from every power point.
        val s = rule.evaluate(facts(subject = subjectAt(500f, 500f, 200f)))
        assertNotNull(s)
        val move = s as Suggestion.MoveSubject
        assertEquals(500f, move.from.x, 0.01f)
        val onThirds = (move.to.x in 333f..334f || move.to.x in 666f..667f) &&
            (move.to.y in 333f..334f || move.to.y in 666f..667f)
        assertTrue("target must be a power point, was ${move.to}", onThirds)
    }

    @Test
    fun subjectNearThird_stayQuiet() {
        // ~94 px (6.7%) from the nearest power point, below the 12% fire threshold.
        assertNull(rule.evaluate(facts(subject = subjectAt(400f, 400f, 200f))))
    }

    @Test
    fun hysteresis_persistsBetweenClearAndFire() {
        rule.evaluate(facts(subject = subjectAt(500f, 500f, 200f)))
        // ~117 px (8.3%): inside the 7..12% band, stays active.
        assertNotNull(rule.evaluate(facts(subject = subjectAt(450f, 333f, 200f))))
        // ~17 px (1.2%): below clear.
        assertNull(rule.evaluate(facts(subject = subjectAt(350f, 335f, 200f))))
        // Back in the band: no re-fire until above 12%.
        assertNull(rule.evaluate(facts(subject = subjectAt(450f, 333f, 200f))))
    }

    @Test
    fun targetIsStickyWhileActive() {
        val first = rule.evaluate(facts(subject = subjectAt(500f, 480f, 200f))) as Suggestion.MoveSubject
        // Another power point is now marginally nearer; target must not change.
        val second = rule.evaluate(facts(subject = subjectAt(500f, 520f, 200f))) as Suggestion.MoveSubject
        assertEquals(first.to, second.to)
    }

    @Test
    fun losingSubject_resets() {
        rule.evaluate(facts(subject = subjectAt(500f, 500f, 200f)))
        assertNull(rule.evaluate(facts(subject = null)))
        // Inside the band after reset: stays quiet.
        assertNull(rule.evaluate(facts(subject = subjectAt(450f, 333f, 200f))))
    }
}
