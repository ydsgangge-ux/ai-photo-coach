package com.customcamera.app.coach.scene

import com.customcamera.app.coach.scene.SceneCondition.BACKLIT
import com.customcamera.app.coach.scene.SceneCondition.CITY
import com.customcamera.app.coach.scene.SceneCondition.EVERYDAY
import com.customcamera.app.coach.scene.SceneCondition.FOOD
import com.customcamera.app.coach.scene.SceneCondition.NIGHT
import com.customcamera.app.coach.scene.SceneCondition.PORTRAIT
import com.customcamera.app.coach.scene.SceneCondition.SUNSET
import com.customcamera.app.coach.scene.SceneCondition.WATER
import org.junit.Assert.assertEquals
import org.junit.Test

class SceneClassifierTest {

    private fun stats(
        luma: Float = 0.5f,
        dark: Float = 0.1f,
        bright: Float = 0.1f,
        warmth: Float = 0f,
        blue: Float = 0f,
    ) = FrameStats(luma, dark, bright, warmth, blue, 0.2f)

    @Test
    fun `covered lens is everyday not night`() {
        val e = SceneEvidence(emptyMap(), stats(luma = 0.01f, dark = 0.99f), 0f)
        assertEquals(EVERYDAY, SceneClassifier.best(e))
    }

    @Test
    fun `dark frame is night`() {
        val e = SceneEvidence(emptyMap(), stats(luma = 0.12f, dark = 0.7f), 0f)
        assertEquals(NIGHT, SceneClassifier.best(e))
    }

    @Test
    fun `large face is portrait`() {
        val e = SceneEvidence(emptyMap(), stats(), 0.2f)
        assertEquals(PORTRAIT, SceneClassifier.best(e))
    }

    @Test
    fun `confident food label beats a small face`() {
        val e = SceneEvidence(mapOf("Food" to 0.9f), stats(), 0.03f)
        assertEquals(FOOD, SceneClassifier.best(e))
    }

    @Test
    fun `backlit needs bright and dark areas together`() {
        val e = SceneEvidence(emptyMap(), stats(bright = 0.2f, dark = 0.5f), 0f)
        assertEquals(BACKLIT, SceneClassifier.best(e))
    }

    @Test
    fun `warm low light is sunset`() {
        val e = SceneEvidence(emptyMap(), stats(warmth = 0.2f), 0f)
        assertEquals(SUNSET, SceneClassifier.best(e))
    }

    @Test
    fun `blue sky fraction is water and sky`() {
        val e = SceneEvidence(emptyMap(), stats(blue = 0.3f), 0f)
        assertEquals(WATER, SceneClassifier.best(e))
    }

    @Test
    fun `sky label is ignored indoors`() {
        val e = SceneEvidence(mapOf("Sky" to 0.9f, "Couch" to 0.8f), stats(), 0f)
        assertEquals(EVERYDAY, SceneClassifier.best(e))
    }

    @Test
    fun `sky label with outdoor label is believed`() {
        val e = SceneEvidence(mapOf("Sky" to 0.9f, "Beach" to 0.8f), stats(), 0f)
        assertEquals(WATER, SceneClassifier.best(e))
    }

    @Test
    fun `city label maps to city`() {
        val e = SceneEvidence(mapOf("Skyline" to 0.85f), stats(), 0f)
        assertEquals(CITY, SceneClassifier.best(e))
    }

    @Test
    fun `new condition needs confirmation rounds`() {
        val classifier = SceneClassifier()
        val night = SceneEvidence(emptyMap(), stats(luma = 0.12f, dark = 0.7f), 0f)
        assertEquals(EVERYDAY, classifier.update(night))
        assertEquals(NIGHT, classifier.update(night))
        assertEquals(NIGHT, classifier.update(night))
    }

    @Test
    fun `one noisy round does not switch`() {
        val classifier = SceneClassifier()
        val night = SceneEvidence(emptyMap(), stats(luma = 0.12f, dark = 0.7f), 0f)
        classifier.update(night)
        classifier.update(night)
        assertEquals(NIGHT, classifier.current)
        val face = SceneEvidence(emptyMap(), stats(), 0.2f)
        assertEquals(NIGHT, classifier.update(face))
        assertEquals(NIGHT, classifier.update(night))
    }
}
