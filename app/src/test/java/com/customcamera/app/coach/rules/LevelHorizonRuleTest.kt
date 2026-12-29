package com.customcamera.app.coach.rules

import com.customcamera.app.coach.facts
import com.customcamera.app.coach.model.Suggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LevelHorizonRuleTest {

    private val rule = LevelHorizonRule(fireDeg = 2.5f, clearDeg = 1.5f)

    @Test
    fun quietBelowFireThreshold() {
        assertNull(rule.evaluate(facts(roll = 2.4f)))
        assertNull(rule.evaluate(facts(roll = -2.49f)))
    }

    @Test
    fun firesAtThresholdBothDirections() {
        assertNotNull(rule.evaluate(facts(roll = 2.5f)))
        rule.reset()
        assertNotNull(rule.evaluate(facts(roll = -2.6f)))
    }

    @Test
    fun staysActiveInsideHysteresisBand() {
        rule.evaluate(facts(roll = 3f))
        val s = rule.evaluate(facts(roll = 2.0f))
        assertEquals(2.0f, (s as Suggestion.LevelHorizon).rollDegrees, 0f)
    }

    @Test
    fun clearsBelowClearThreshold() {
        rule.evaluate(facts(roll = 3f))
        assertNull(rule.evaluate(facts(roll = 1.4f)))
        // Re-firing needs the full fire threshold.
        assertNull(rule.evaluate(facts(roll = 2.0f)))
        assertNotNull(rule.evaluate(facts(roll = 2.5f)))
    }
}
