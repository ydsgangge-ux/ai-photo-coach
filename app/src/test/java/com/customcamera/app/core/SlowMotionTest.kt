package com.customcamera.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlowMotionTest {

    @Test
    fun `hardware options require high frame rate that divides into 30 fps playback`() {
        val hw120 = SlowMotionOption.hardware("hw_fhd_120", 120, 1920, 1080)
        assertEquals(4, hw120?.factor)
        assertTrue(hw120!!.hardware)
        assertEquals(8, SlowMotionOption.hardware("hw_hd_240", 240, 1280, 720)?.factor)
        assertEquals(16, SlowMotionOption.hardware("hw_hd_480", 480, 1280, 720)?.factor)
        assertEquals(32, SlowMotionOption.hardware("hw_sd_960", 960, 640, 480)?.factor)
        assertNull(SlowMotionOption.hardware("bad", 60, 1920, 1080))
        assertNull(SlowMotionOption.hardware("bad", 100, 1920, 1080))
        assertNull(SlowMotionOption.hardware("bad", 90, 1920, 1080))
    }

    @Test
    fun `software option records source frame rate and doubles duration`() {
        val sw60 = SlowMotionOption.software(60)
        assertFalse(sw60.hardware)
        assertEquals(60, sw60.fps)
        assertEquals(2, sw60.factor)
        val sw30 = SlowMotionOption.software(30)
        assertEquals(30, sw30.fps)
        assertEquals(2, sw30.factor)
        assertTrue(sw60.id != sw30.id)
    }

    @Test
    fun `select prefers requested fps then lowest hardware then software`() {
        val hw120 = SlowMotionOption.hardware("hw_fhd_120", 120, 1920, 1080)!!
        val hw240 = SlowMotionOption.hardware("hw_hd_240", 240, 1280, 720)!!
        val sw = SlowMotionOption.software(60)
        val options = listOf(hw240, sw, hw120)

        assertEquals(hw240, SlowMotionOption.select(options, 240))
        assertEquals(hw120, SlowMotionOption.select(options, null))
        assertEquals(sw, SlowMotionOption.select(options, 60))
        assertEquals(hw120, SlowMotionOption.select(options, 999))
        assertEquals(sw, SlowMotionOption.select(listOf(sw), null))
        val sw30 = SlowMotionOption.software(30)
        assertEquals(sw30, SlowMotionOption.select(listOf(hw120, sw30), 60))
        assertNull(SlowMotionOption.select(emptyList(), null))
    }

    @Test
    fun `scaled timestamps start at zero and stretch by the factor`() {
        assertEquals(0L, SlowMotionTiming.scaledPtsUs(1_000_000L, 1_000_000L, 2))
        assertEquals(2_000_000L, SlowMotionTiming.scaledPtsUs(2_000_000L, 1_000_000L, 2))
        assertEquals(15_000_000L, SlowMotionTiming.scaledPtsUs(6_000_000L, 1_000_000L, 3))
        assertEquals(0L, SlowMotionTiming.scaledPtsUs(500L, 1_000L, 2))
        assertEquals(1_000L, SlowMotionTiming.scaledPtsUs(1_500L, 1_000L, 2))
    }
}
