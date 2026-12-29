package com.customcamera.app.coach.burst

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BurstScorerTest {

    @Test
    fun `empty burst picks nothing`() {
        assertNull(ShotScorer.best(emptyList()))
    }

    @Test
    fun `sharpest shot wins when everything else is equal`() {
        val shots = listOf(
            ShotMetrics(sharpness = 100f, clipped = 0.05f),
            ShotMetrics(sharpness = 260f, clipped = 0.05f),
            ShotMetrics(sharpness = 180f, clipped = 0.05f),
        )
        val best = ShotScorer.best(shots)!!
        assertEquals(1, best.index)
        assertEquals(PickReason.SHARPEST, best.reason)
    }

    @Test
    fun `open eyes beat a blink`() {
        val shots = listOf(
            ShotMetrics(sharpness = 200f, clipped = 0.02f, faces = listOf(FaceLook(eyesOpen = 0.05f, smile = 0.2f))),
            ShotMetrics(sharpness = 195f, clipped = 0.02f, faces = listOf(FaceLook(eyesOpen = 0.95f, smile = 0.3f))),
        )
        val best = ShotScorer.best(shots)!!
        assertEquals(1, best.index)
        assertEquals(PickReason.EYES_OPEN, best.reason)
    }

    @Test
    fun `losing a face costs`() {
        val shots = listOf(
            ShotMetrics(sharpness = 200f, clipped = 0.02f, faces = emptyList()),
            ShotMetrics(sharpness = 195f, clipped = 0.02f, faces = listOf(FaceLook(eyesOpen = 0.9f, smile = 0.1f))),
        )
        assertEquals(1, ShotScorer.best(shots)!!.index)
    }

    @Test
    fun `smile breaks a tie between open eyes`() {
        val shots = listOf(
            ShotMetrics(sharpness = 200f, clipped = 0.02f, faces = listOf(FaceLook(eyesOpen = 0.95f, smile = 0.1f))),
            ShotMetrics(sharpness = 200f, clipped = 0.02f, faces = listOf(FaceLook(eyesOpen = 0.95f, smile = 0.8f))),
        )
        val best = ShotScorer.best(shots)!!
        assertEquals(1, best.index)
        assertEquals(PickReason.SMILE, best.reason)
    }

    @Test
    fun `pixel stats separate sharp from blurry`() {
        val w = 16
        val h = 16
        val flat = IntArray(w * h) { 0xFF808080.toInt() }
        val checker = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if ((x + y) % 2 == 0) 0xFF202020.toInt() else 0xFFE0E0E0.toInt()
        }
        val blurry = PixelStats.of(flat, w, h)
        val sharp = PixelStats.of(checker, w, h)
        assertEquals(0f, blurry.sharpness, 0.001f)
        assertEquals(0f, blurry.clipped, 0.001f)
        org.junit.Assert.assertTrue(sharp.sharpness > 1000f)
    }
}
