package com.customcamera.app.coach.effects

import com.customcamera.app.core.CropMath
import com.customcamera.app.core.CropRect
import com.customcamera.app.core.EditTransform
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class TiltShiftTest {

    private fun alpha(pixel: Int): Int = (pixel ushr 24) and 0xFF
    private fun red(pixel: Int): Int = (pixel ushr 16) and 0xFF
    private fun green(pixel: Int): Int = (pixel ushr 8) and 0xFF
    private fun blue(pixel: Int): Int = pixel and 0xFF
    private fun gray(v: Int): Int = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    @Test
    fun `edit flags and first-enable defaults`() {
        assertTrue(TiltShiftEdit().changesNothing)
        assertFalse(TiltShiftEdit(enabled = true).changesNothing)
        assertTrue(TiltShiftEdit(enabled = true, strength = 0f).changesNothing)

        val crop = CropRect(0.1f, 0.4f, 0.9f, 0.8f)
        val edit = TiltShiftEdit.forCrop(crop)
        assertTrue(edit.enabled)
        assertEquals(0.6f, edit.centerY, 1e-5f)
        assertEquals(TiltShiftEdit.DEFAULT_BAND_WIDTH * crop.height, edit.bandWidth, 1e-5f)
        assertEquals(edit.bandWidth * TiltShiftEdit.FALLOFF_RATIO, edit.falloff, 1e-6f)
    }

    @Test
    fun `output geometry is horizontal band centred at centerY`() {
        val edit = TiltShiftEdit(enabled = true, centerY = 0.5f, angleDeg = 0f, bandWidth = 0.1f)
        val g = TiltShiftMath.geometryForOutput(100, 200, 100, 200, 0, 0, 100, 200, edit)
        assertEquals(0f, g.ax, 1e-5f)
        assertEquals(1f, g.ay, 1e-5f)
        assertEquals(-100f, g.c, 1e-3f)
        assertEquals(10f, g.halfBand, 1e-3f)
        assertEquals(0.32f * 200f, g.falloff, 1e-3f)
        assertEquals(200f, g.displayedHeightPx, 1e-3f)

        assertEquals(0f, TiltShiftMath.maskWeight(g, 50f, 100f), 1e-4f)
        assertEquals(0f, TiltShiftMath.maskWeight(g, 50f, 110f), 1e-4f)
        assertEquals(0.5f, TiltShiftMath.maskWeight(g, 50f, 142f), 1e-3f)
        assertEquals(1f, TiltShiftMath.maskWeight(g, 50f, 190f), 1e-4f)
    }

    @Test
    fun `output geometry accounts for crop offset and tilt angle`() {
        val edit = TiltShiftEdit(enabled = true, centerY = 0.5f, angleDeg = 0f, bandWidth = 0.1f)
        // Bottom half of a 100x200 image: the band centre (y=100) is at output y=0.
        val cropped = TiltShiftMath.geometryForOutput(100, 100, 100, 100, 0, 100, 100, 200, edit)
        assertEquals(0f, TiltShiftMath.maskWeight(cropped, 50f, 0f), 1e-4f)
        assertEquals(1f, TiltShiftMath.maskWeight(cropped, 50f, 99f), 1e-4f)

        val tilted = TiltShiftEdit(enabled = true, centerY = 0.5f, angleDeg = 30f, bandWidth = 0.1f)
        val g = TiltShiftMath.geometryForOutput(200, 200, 200, 200, 0, 0, 200, 200, tilted)
        val cx = 100f
        val cy = 100f
        val rad = Math.toRadians(30.0)
        val ux = cos(rad).toFloat()
        val uy = -sin(rad).toFloat()
        val nx = sin(rad).toFloat()
        val ny = cos(rad).toFloat()
        // Along the band direction d stays 0; along the normal it grows.
        assertEquals(0f, TiltShiftMath.maskWeight(g, cx + ux * 60f, cy + uy * 60f), 1e-3f)
        assertEquals(1f, TiltShiftMath.maskWeight(g, cx + nx * 100f, cy + ny * 100f), 1e-4f)
        assertEquals(1f, TiltShiftMath.maskWeight(g, cx - nx * 100f, cy - ny * 100f), 1e-4f)
    }

    @Test
    fun `preview geometry matches output geometry for an untransformed preview`() {
        val edit = TiltShiftEdit(enabled = true, centerY = 0.4f, angleDeg = -12f, bandWidth = 0.2f)
        val preview = TiltShiftMath.geometryForPreview(200, 100, 200, 100, EditTransform(), edit)
        val output = TiltShiftMath.geometryForOutput(200, 100, 200, 100, 0, 0, 200, 100, edit)
        assertEquals(output.ax, preview.ax, 1e-4f)
        assertEquals(output.ay, preview.ay, 1e-4f)
        assertEquals(output.c, preview.c, 1e-3f)
        assertEquals(output.halfBand, preview.halfBand, 1e-3f)
        assertEquals(output.falloff, preview.falloff, 1e-3f)
        assertEquals(output.displayedHeightPx, preview.displayedHeightPx, 1e-3f)
    }

    @Test
    fun `preview geometry follows rotation and scale`() {
        // Raw 200x100 rotated 90 degrees becomes 100x200 in display space.
        val edit = TiltShiftEdit(enabled = true, centerY = 0.25f, angleDeg = 0f, bandWidth = 0.2f)
        val g = TiltShiftMath.geometryForPreview(200, 100, 200, 100, EditTransform(rotation = 90), edit)
        // Display Y = raw x for a 90 degree clockwise rotation, so the band runs along
        // raw/effect x and sits at raw x = 50: d = x - 50.
        assertEquals(1f, g.ax, 1e-4f)
        assertEquals(0f, g.ay, 1e-4f)
        assertEquals(-50f, g.ax * 0f + g.ay * 0f + g.c, 1e-3f)
        assertEquals(50f, g.ax * 100f + g.ay * 0f + g.c, 1e-3f)
        assertEquals(200f, g.displayedHeightPx, 1e-3f)
        assertEquals(20f, g.halfBand, 1e-3f)
        assertEquals(0f, TiltShiftMath.maskWeight(g, 50f, 10f), 1e-4f)

        // Half-scale effect bitmap keeps the same relative geometry: the band moves to
        // effect x = 25, distances halve with the displayed height and band width.
        val half = TiltShiftMath.geometryForPreview(100, 50, 200, 100, EditTransform(rotation = 90), edit)
        assertEquals(100f, half.displayedHeightPx, 1e-3f)
        assertEquals(10f, half.halfBand, 1e-3f)
        assertEquals(1f, half.ax, 1e-4f)
        assertEquals(-25f, half.ax * 0f + half.ay * 0f + half.c, 1e-3f)
        assertEquals(0f, TiltShiftMath.maskWeight(half, 25f, 10f), 1e-4f)
        assertEquals(1f, TiltShiftMath.maskWeight(half, 99f, 10f), 1e-4f)
    }

    @Test
    fun `raw and display mappings are inverse for every transform`() {
        val rawW = 200
        val rawH = 100
        for (rotation in listOf(0, 90, 180, 270)) {
            for (flipped in listOf(false, true)) {
                val t = EditTransform(rotation = rotation, flipped = flipped)
                val (dw, dh) = t.displaySize(rawW, rawH)
                for ((x, y) in listOf(0f to 0f, 17f to 33f, rawW.toFloat() to rawH.toFloat())) {
                    val d = TiltShiftMath.rawToDisplay(x, y, rawW, rawH, t)
                    assertTrue("display x in range", d[0] >= -1e-3f && d[0] <= dw + 1e-3f)
                    assertTrue("display y in range", d[1] >= -1e-3f && d[1] <= dh + 1e-3f)
                    val r = TiltShiftMath.displayToRaw(d[0], d[1], rawW, rawH, t)
                    assertEquals(x, r[0], 1e-3f)
                    assertEquals(y, r[1], 1e-3f)
                }
            }
        }
    }

    @Test
    fun `centerY for subject is clamped to the crop`() {
        val crop = CropRect(0f, 0.2f, 1f, 0.6f)
        assertEquals(0.4f, TiltShiftMath.centerYForDisplayY(0.4f, crop), 1e-5f)
        assertEquals(0.2f, TiltShiftMath.centerYForDisplayY(0.05f, crop), 1e-5f)
        assertEquals(0.6f, TiltShiftMath.centerYForDisplayY(0.9f, crop), 1e-5f)
    }

    @Test
    fun `grade matrix and vignette scale with strength`() {
        assertArrayEquals(ColorMatrices.IDENTITY, TiltShiftMath.gradeMatrix(0f), 1e-5f)
        val look = EffectLibrary.byId("clarendon")!!.matrix
        assertArrayEquals(look, TiltShiftMath.combinedMatrix(0f, look), 1e-5f)
        assertArrayEquals(ColorMatrices.IDENTITY, TiltShiftMath.combinedMatrix(0f, null), 1e-5f)
        assertArrayEquals(
            ColorMatrices.chain(TiltShiftMath.gradeMatrix(1f), look),
            TiltShiftMath.combinedMatrix(1f, look),
            1e-5f,
        )

        // Saturation boost makes a muted color more vivid; contrast deepens darks.
        val muted = ColorMatrices.transform(TiltShiftMath.gradeMatrix(1f), 140f, 120f, 100f)
        val original = floatArrayOf(140f, 120f, 100f)
        val spreadBefore = original.max() - original.min()
        val spreadAfter = muted.max() - muted.min()
        assertTrue(spreadAfter > spreadBefore)
        val dark = ColorMatrices.transform(TiltShiftMath.gradeMatrix(1f), 40f, 40f, 40f)
        assertTrue(dark[1] < 40f)

        assertEquals(0f, TiltShiftMath.vignetteAlpha(0.5f, 0.5f, 1f), 1e-5f)
        assertEquals(0.10f, TiltShiftMath.vignetteAlpha(0f, 0f, 1f), 1e-4f)
        assertEquals(0.05f, TiltShiftMath.vignetteAlpha(0f, 0f, 0.5f), 1e-4f)
        assertTrue(TiltShiftMath.vignetteAlpha(0.2f, 0.2f, 1f) < TiltShiftMath.vignetteAlpha(0.05f, 0.05f, 1f))
    }

    @Test
    fun `engine mask is clear inside the band and opaque outside the falloff`() {
        val w = 80
        val h = 80
        val src = IntArray(w * h) { gray(128) }
        val geometry = TiltGeometry(ax = 0f, ay = 1f, c = -40f, halfBand = 8f, falloff = 24f, displayedHeightPx = 80f)
        val out = TiltShiftEngine.renderOverlay(src, w, h, geometry, strength = 1f, layerMaxDim = 80)

        assertEquals(0, alpha(out[40 * w + 10]))
        assertEquals(0, alpha(out[48 * w + 10]))
        assertEquals(0, alpha(out[32 * w + 10]))
        // d = 20 -> t = 0.5 -> alpha 128.
        assertEquals(128, alpha(out[60 * w + 10]))
        // Fully blurred beyond halfBand + falloff = 32.
        assertEquals(255, alpha(out[72 * w + 10]))
        assertEquals(255, alpha(out[5 * w + 10]))
        assertEquals(255, alpha(out[0 * w + 10]))
        // Inside the falloff the alpha follows smoothstep: d = 30 is ~98 % blurred.
        assertEquals(250, alpha(out[10 * w + 10]))
    }

    @Test
    fun `engine follows a tilted band`() {
        val w = 96
        val h = 96
        val src = IntArray(w * h) { gray(200) }
        val angle = Math.toRadians(25.0)
        val ax = sin(angle).toFloat()
        val ay = cos(angle).toFloat()
        val cx = 48f
        val cy = 48f
        val c = -(ax * cx + ay * cy)
        val geometry = TiltGeometry(ax, ay, c, halfBand = 6f, falloff = 12f, displayedHeightPx = 96f)
        val out = TiltShiftEngine.renderOverlay(src, w, h, geometry, 1f, 96)

        val ux = cos(angle).toFloat()
        val uy = -sin(angle).toFloat()
        val nx = sin(angle).toFloat()
        val ny = cos(angle).toFloat()
        val along = ((cx + ux * 30f).toInt()) + ((cy + uy * 30f).toInt()) * w
        assertEquals(0, alpha(out[along]))
        val farX = (cx + nx * 40f).toInt()
        val farY = (cy + ny * 40f).toInt()
        assertEquals(255, alpha(out[farY * w + farX]))
        val nearX = (cx - nx * 40f).toInt()
        val nearY = (cy - ny * 40f).toInt()
        assertEquals(255, alpha(out[nearY * w + nearX]))
    }

    @Test
    fun `engine blurs and blooms outside the band while leaving the band transparent`() {
        val w = 96
        val h = 96
        // A white block far from the band (band centred at y=8).
        val src = IntArray(w * h) { 0xFF000000.toInt() }
        for (y in 60 until 80) for (x in 40 until 60) src[y * w + x] = gray(255)
        val geometry = TiltGeometry(ax = 0f, ay = 1f, c = -8f, halfBand = 4f, falloff = 16f, displayedHeightPx = 384f)
        val out = TiltShiftEngine.renderOverlay(src, w, h, geometry, strength = 1f, layerMaxDim = 96)

        // Band is transparent and untouched.
        assertEquals(0, alpha(out[8 * w + 48]))
        // Inside the white block: fully opaque, near white.
        val inside = out[70 * w + 50]
        assertEquals(255, alpha(inside))
        assertTrue(red(inside) >= 250)
        // Just outside the block, inside the strongest disk radius (~7 px): blurred gray.
        val edge = out[70 * w + 36]
        assertEquals(255, alpha(edge))
        assertTrue("blur should spread past the block: " + red(edge), red(edge) in 1..254)
        assertTrue(green(edge) == blue(edge))
        // Disk blur preserves total energy; the highlight bloom adds glow, so the
        // blurred result carries more red energy than the source.
        var sourceSum = 0L
        var overlaySum = 0L
        for (i in src.indices) {
            sourceSum += red(src[i])
            overlaySum += red(out[i])
        }
        assertTrue("bloom should add highlight energy: $overlaySum vs $sourceSum", overlaySum > sourceSum + sourceSum / 20)
    }

    @Test
    fun `engine handles downscaled layers and tiny images`() {
        val w = 64
        val h = 64
        val src = IntArray(w * h) { i -> if (i % 2 == 0) gray(220) else gray(30) }
        val geometry = TiltGeometry(ax = 0f, ay = 1f, c = -32f, halfBand = 4f, falloff = 12f, displayedHeightPx = 256f)
        val out = TiltShiftEngine.renderOverlay(src, w, h, geometry, 1f, layerMaxDim = 16)
        assertEquals(w * h, out.size)
        assertEquals(0, alpha(out[32 * w + 32]))
        assertEquals(255, alpha(out[2 * w + 32]))

        val tiny = IntArray(4) { gray(100) }
        val tinyGeometry = TiltGeometry(0f, 1f, -1f, halfBand = 0.25f, falloff = 0.5f, displayedHeightPx = 4f)
        val tinyOut = TiltShiftEngine.renderOverlay(tiny, 2, 2, tinyGeometry, 1f, layerMaxDim = 2)
        assertEquals(4, tinyOut.size)
        assertEquals(255, alpha(tinyOut[0]))
        assertEquals(0, alpha(tinyOut[2]))
    }

    @Test
    fun `display pixels helper snaps crop rect in display orientation`() {
        val rect = CropMath.toDisplayPixels(
            normalized = CropRect(0.25f, 0.25f, 0.75f, 0.75f),
            transform = EditTransform(rotation = 90),
            sourceWidth = 400,
            sourceHeight = 200,
            ratio = 1f,
        )
        // Display is 200x400: 100x200 region snapped to a 100x100 square from its top-left.
        assertEquals(50, rect.left)
        assertEquals(100, rect.top)
        assertEquals(100, rect.width)
        assertEquals(100, rect.height)
    }
}
