package com.customcamera.app.coach.effects

import com.customcamera.app.coach.scene.SceneCondition
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookEditTest {

    @Test
    fun `untouched edit is identity`() {
        val edit = LookEdit()
        assertTrue(edit.changesNothing)
        assertArrayEquals(ColorMatrices.IDENTITY, edit.matrix, 0.0001f)
    }

    @Test
    fun `strength zero is identity and full strength is the look`() {
        val look = EffectLibrary.byId("clarendon")!!
        assertArrayEquals(ColorMatrices.IDENTITY, LookEdit(look, strength = 0f).matrix, 0.0001f)
        assertArrayEquals(look.matrix, LookEdit(look, strength = 1f).matrix, 0.0001f)
        val half = LookEdit(look, strength = 0.5f).matrix
        for (i in 0 until ColorMatrices.SIZE) {
            assertEquals((ColorMatrices.IDENTITY[i] + look.matrix[i]) / 2f, half[i], 0.0001f)
        }
    }

    @Test
    fun `matrix chain composes in application order`() {
        val brighten = ColorMatrices.brightness(2f)
        val saturate = ColorMatrices.saturate(0f)
        // Brighten first, then grayscale: gray value doubles.
        val chain = ColorMatrices.chain(brighten, saturate)
        val out = ColorMatrices.transform(chain, 50f, 100f, 150f)
        val gray = ColorMatrices.transform(saturate, 50f, 100f, 150f)
        assertEquals(gray[0] * 2f, out[0], 0.5f)
        assertEquals(gray[1] * 2f, out[1], 0.5f)
        assertEquals(gray[2] * 2f, out[2], 0.5f)
    }

    @Test
    fun `temperature warms reds and cools blues`() {
        val warm = ColorMatrices.transform(ColorMatrices.temperature(0.2f), 100f, 100f, 100f)
        assertTrue(warm[0] > warm[2])
        val cool = ColorMatrices.transform(ColorMatrices.temperature(-0.2f), 100f, 100f, 100f)
        assertTrue(cool[2] > cool[0])
    }

    @Test
    fun `grayscale output has equal channels`() {
        val out = ColorMatrices.transform(ColorMatrices.grayscale(1f), 200f, 50f, 10f)
        assertEquals(out[0], out[1], 0.01f)
        assertEquals(out[1], out[2], 0.01f)
    }

    @Test
    fun `look advisor maps scenes to valid effects`() {
        for (scene in SceneCondition.entries) {
            val looks = LookAdvisor.looksFor(scene)
            for (look in looks) {
                assertNotNull(EffectLibrary.byId(look.id))
                assertEquals(20, look.matrix.size)
            }
        }
        assertEquals("goldenhour", LookAdvisor.bestFor(SceneCondition.SUNSET)?.id)
        assertTrue(LookAdvisor.looksFor(SceneCondition.EVERYDAY).isEmpty())
    }

    @Test
    fun `library ids are unique and valid`() {
        val ids = EffectLibrary.effects.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(EffectLibrary.isValidChoice(EffectLibrary.NONE_ID))
        assertFalse(EffectLibrary.isValidChoice("bogus"))
        assertNotNull(EffectLibrary.promptCatalog())
    }
}
