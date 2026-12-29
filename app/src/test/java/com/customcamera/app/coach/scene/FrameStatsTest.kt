package com.customcamera.app.coach.scene

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameStatsTest {

    private val w = 64
    private val h = 48

    private fun plane(width: Int, height: Int, stride: Int, value: (Int, Int) -> Int): YuvPlane {
        val row = width * stride + 8 // padded, like real camera buffers
        val b = ByteBuffer.allocateDirect(row * height)
        for (y in 0 until height) {
            for (x in 0 until width) b.put(y * row + x * stride, value(x, y).toByte())
        }
        return YuvPlane(b, row, stride)
    }

    private fun stats(luma: (Int, Int) -> Int, u: Int = 128, v: Int = 128) = FrameStats.of(
        w, h, plane(w, h, 1, luma),
        plane(w / 2, h / 2, 2) { _, _ -> u }, plane(w / 2, h / 2, 2) { _, _ -> v },
    )!!

    @Test
    fun uniformGray() {
        val s = stats({ _, _ -> 128 })
        assertEquals(0.5f, s.meanLuma, 0.01f)
        assertEquals(0f, s.darkFraction, 0f)
        assertEquals(0f, s.brightFraction, 0f)
        assertEquals(0f, s.warmth, 0f)
    }

    @Test
    fun valuesAbove127AreNotReadAsNegative() {
        val s = stats({ _, _ -> 250 })
        assertTrue(s.meanLuma > 0.95f)
        assertEquals(1f, s.brightFraction, 0f)
    }

    @Test
    fun halfBlackHalfWhite() {
        val s = stats({ x, _ -> if (x < w / 2) 0 else 255 })
        assertEquals(0.5f, s.darkFraction, 0.01f)
        assertEquals(0.5f, s.brightFraction, 0.01f)
    }

    @Test
    fun warmthFollowsRedVersusBlue() {
        assertTrue(stats({ _, _ -> 128 }, u = 100, v = 160).warmth > 0.2f)
        assertTrue(stats({ _, _ -> 128 }, u = 160, v = 100).warmth < -0.2f)
    }

    @Test
    fun leavesTheBufferPositionAlone() {
        val y = plane(w, h, 1) { _, _ -> 1 }
        val c = plane(w / 2, h / 2, 2) { _, _ -> 128 }
        FrameStats.of(w, h, y, c, c)
        assertEquals(0, y.buffer.position())
    }

    @Test
    fun tinyFrameIsRejected() {
        val p = plane(16, 16, 1) { _, _ -> 0 }
        assertNull(FrameStats.of(16, 16, p, p, p))
    }
}
