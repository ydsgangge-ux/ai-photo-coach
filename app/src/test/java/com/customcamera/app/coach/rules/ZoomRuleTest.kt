package com.customcamera.app.coach.rules

import com.customcamera.app.coach.facts
import com.customcamera.app.coach.model.Suggestion
import com.customcamera.app.coach.subjectAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class ZoomRuleTest {

    private fun rule() = ZoomRule(
        fireAreaFraction = 0.08f,
        clearAreaFraction = 0.10f,
        targetAreaFraction = 0.15f,
        maxStep = 2.0f,
        minGain = 1.05f,
        tooTightAreaFraction = 0.85f,
        tooTightClearAreaFraction = 0.80f,
        edgeClipEpsFraction = 0.01f,
    )

    @Test
    fun smallSubject_proposesZoomTowardTargetArea() {
        // 200x200 in 1000x1000 = 4% -> ratio = sqrt(0.15 / 0.04) ≈ 1.94.
        val s = rule().evaluate(facts(subject = subjectAt(500f, 500f, 200f)))
        val zoom = s as Suggestion.ZoomTo
        assertEquals(sqrt(0.15f / 0.04f), zoom.ratio, 1e-3f)
        // Crop is the view shrunk by the zoom factor, centered.
        assertEquals(1000f / zoom.ratio, zoom.targetCrop.width, 0.1f)
        assertEquals(500f, zoom.targetCrop.center.x, 0.01f)
    }

    @Test
    fun zoomStepClampedToMax2x() {
        // 1% area would want sqrt(15) ≈ 3.87x.
        val s = rule().evaluate(facts(subject = subjectAt(500f, 500f, 100f)))
        assertEquals(2.0f, (s as Suggestion.ZoomTo).ratio, 1e-4f)
    }

    @Test
    fun clampedToCameraMaxZoom() {
        val s = rule().evaluate(facts(subject = subjectAt(500f, 500f, 200f), maxZoom = 1.5f))
        assertEquals(1.5f, (s as Suggestion.ZoomTo).ratio, 1e-4f)
    }

    @Test
    fun nearMaxZoom_tinyGainNotWorthSuggesting() {
        assertNull(rule().evaluate(facts(subject = subjectAt(500f, 500f, 200f), zoom = 4.8f, maxZoom = 5f)))
    }

    @Test
    fun mediumSubject_noSuggestion() {
        // 9% is between fire (8%) and clear (10%) with no prior state.
        assertNull(rule().evaluate(facts(subject = subjectAt(500f, 500f, 300f))))
    }

    @Test
    fun zoomHysteresis_clearsOnlyAtTenPercent() {
        val r = rule()
        assertTrue(r.evaluate(facts(subject = subjectAt(500f, 500f, 280f))) is Suggestion.ZoomTo) // 7.8%
        assertTrue(r.evaluate(facts(subject = subjectAt(500f, 500f, 310f))) is Suggestion.ZoomTo) // 9.6%
        assertNull(r.evaluate(facts(subject = subjectAt(500f, 500f, 320f)))) // 10.2%
    }

    @Test
    fun hugeSubject_tooTight() {
        val r = rule()
        assertEquals(Suggestion.TooTight, r.evaluate(facts(subject = subjectAt(500f, 500f, 930f)))) // 86.5%
        // 81% — inside the 80..85 hysteresis band, still too tight.
        assertEquals(Suggestion.TooTight, r.evaluate(facts(subject = subjectAt(500f, 500f, 900f))))
        // 77%: cleared.
        assertNull(r.evaluate(facts(subject = subjectAt(500f, 500f, 880f))))
    }

    @Test
    fun clippedSubject_tooTightEvenWhenSmall() {
        // 300x300 centered at (150,150): box left/top hit the frame edge.
        assertEquals(
            Suggestion.TooTight,
            rule().evaluate(facts(subject = subjectAt(150f, 150f, 300f))),
        )
    }

    @Test
    fun losingSubject_resets() {
        val r = rule()
        r.evaluate(facts(subject = subjectAt(500f, 500f, 930f)))
        assertNull(r.evaluate(facts(subject = null)))
        // 81% with fresh state is below the fire threshold.
        assertNull(r.evaluate(facts(subject = subjectAt(500f, 500f, 900f))))
    }
}
