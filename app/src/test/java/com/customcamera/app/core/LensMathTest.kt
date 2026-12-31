package com.customcamera.app.core

import com.customcamera.app.core.LensMath.LensCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LensMathTest {

    @Test
    fun `full frame sensor equals physical focal length`() {
        assertEquals(50, LensMath.equivalentFocalLength(50f, 36f, 24f))
    }

    @Test
    fun `phone main camera is roughly 24mm equivalent`() {
        // 6.3 mm lens on a ~9.8 x 7.4 mm (1/1.3") sensor.
        assertEquals(22, LensMath.equivalentFocalLength(6.3f, 9.8f, 7.4f))
    }

    @Test
    fun `invalid input yields null`() {
        assertNull(LensMath.equivalentFocalLength(0f, 5f, 4f))
        assertNull(LensMath.equivalentFocalLength(4f, 0f, 4f))
    }

    @Test
    fun `categories`() {
        assertEquals(LensCategory.ULTRA_WIDE, LensMath.category(13))
        assertEquals(LensCategory.MAIN, LensMath.category(24))
        assertEquals(LensCategory.TELEPHOTO, LensMath.category(50))
        assertEquals(LensCategory.PERISCOPE_TELEPHOTO, LensMath.category(120))
        assertEquals(LensCategory.UNKNOWN, LensMath.category(null))
    }

    @Test
    fun `classify uses front and macro capability`() {
        assertEquals(LensCategory.FRONT, LensMath.classify(24, isFront = true, minimumFocusDistance = null, sensorPixelCount = null))
        assertEquals(LensCategory.MACRO, LensMath.classify(28, isFront = false, minimumFocusDistance = 20f, sensorPixelCount = 2_000_000L))
        assertEquals(LensCategory.MAIN, LensMath.classify(24, isFront = false, minimumFocusDistance = 20f, sensorPixelCount = 12_000_000L))
        assertEquals(LensCategory.UNKNOWN, LensMath.classify(null, isFront = false, minimumFocusDistance = null, sensorPixelCount = null))
    }

    @Test
    fun `optical zoom relative to main`() {
        assertEquals(0.54f, LensMath.opticalZoom(13, 24)!!, 0.001f)
        assertEquals(3f, LensMath.opticalZoom(72, 24)!!, 0.001f)
        assertNull(LensMath.opticalZoom(null, 24))
        assertNull(LensMath.opticalZoom(24, null))
    }

    @Test
    fun `optical zoom labels snap to common phone ratios`() {
        assertEquals("0.5x", LensMath.formatOpticalZoom(0.54f))
        assertEquals("1x", LensMath.formatOpticalZoom(1f))
        assertEquals("2x", LensMath.formatOpticalZoom(2.08f))
        assertEquals("3x", LensMath.formatOpticalZoom(3f))
        assertEquals("5x", LensMath.formatOpticalZoom(5f))
    }
}
