package com.customcamera.app.coach.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BeautyTest {

    @Test
    fun defaultBeautyChangesNothing() {
        assertTrue(BeautyEdit().changesNothing)
        assertFalse(BeautyEdit.AUTO.changesNothing)
    }

    @Test
    fun skinMaskKeepsOnlySkinTones() {
        assertEquals(1f, BeautyMath.skinMask(220, 170, 150), 0.001f)
        assertEquals(0f, BeautyMath.skinMask(240, 240, 240), 0.001f) // white wall
        assertEquals(0f, BeautyMath.skinMask(25, 22, 20), 0.001f) // hair
        assertEquals(0f, BeautyMath.skinMask(40, 80, 200), 0.001f) // blue clothes
        assertEquals(0f, BeautyMath.skinMask(200, 70, 90), 0.001f) // lips
    }

    @Test
    fun zeroBeautyLeavesPixelUntouched() {
        val out = BeautyMath.adjust(180, 130, 110, 120, 100, 90, 0f, 0f, 0f)
        assertEquals((0xFF shl 24) or (180 shl 16) or (130 shl 8) or 110, out)
    }

    @Test
    fun whitenBrightensSkinOnly() {
        val skin = BeautyMath.adjust(180, 130, 110, 180, 130, 110, 0f, 0.5f, 0f)
        val r = (skin ushr 16) and 0xFF
        val g = (skin ushr 8) and 0xFF
        val b = skin and 0xFF
        assertTrue(r > 180 && g > 130 && b > 110)
        val blue = BeautyMath.adjust(40, 80, 200, 40, 80, 200, 0f, 0.5f, 0f)
        assertEquals((0xFF shl 24) or (40 shl 16) or (80 shl 8) or 200, blue)
    }

    @Test
    fun rosyRaisesRedOnSkin() {
        val out = BeautyMath.adjust(180, 130, 110, 180, 130, 110, 0f, 0f, 0.5f)
        val r = (out ushr 16) and 0xFF
        val g = (out ushr 8) and 0xFF
        assertTrue(r > 180)
        assertTrue(g >= 130)
    }

    @Test
    fun smoothPullsSkinTowardBlurredValue() {
        val out = BeautyMath.adjust(200, 150, 130, 150, 120, 110, 0.5f, 0f, 0f)
        val r = (out ushr 16) and 0xFF
        assertTrue(r in 151..199)
    }
}
