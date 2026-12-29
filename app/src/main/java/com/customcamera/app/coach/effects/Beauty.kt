package com.customcamera.app.coach.effects

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Skin retouching controls for the editor; each value is 0..1 and 0 leaves the photo untouched. */
data class BeautyEdit(
    val smooth: Float = 0f,
    val whiten: Float = 0f,
    val rosy: Float = 0f,
) {
    val changesNothing: Boolean
        get() = smooth <= 0.001f && whiten <= 0.001f && rosy <= 0.001f

    companion object {
        /** A natural-looking starting point for the one-tap beauty button. */
        val AUTO = BeautyEdit(smooth = 0.55f, whiten = 0.25f, rosy = 0.20f)
    }
}

/** Pure per-pixel beauty math, kept separate from Android bitmaps so it can be unit-tested. */
internal object BeautyMath {

    /** Soft skin-tone mask in 0..1; rejects hair, eyes, teeth, white walls and strongly red lips. */
    fun skinMask(r: Int, g: Int, b: Int): Float {
        if (r < 65 || g < 35 || b < 20) return 0f
        if (r <= g || r <= b) return 0f
        if (b > g + 5) return 0f
        if (r - b < 10) return 0f
        val maxc = max(r, max(g, b))
        val minc = min(r, min(g, b))
        val sat = (maxc - minc).toFloat() / maxc
        if (sat > 0.62f) return 0f
        val lum = 0.299f * r + 0.587f * g + 0.114f * b
        if (lum < 35f || lum > 246f) return 0f
        return 1f
    }

    /**
     * Applies smoothing (pulling skin toward [blurR]/[blurG]/[blurB]), whitening and a rosy tint.
     * Returns an opaque ARGB pixel.
     */
    fun adjust(
        r: Int,
        g: Int,
        b: Int,
        blurR: Int,
        blurG: Int,
        blurB: Int,
        smooth: Float,
        whiten: Float,
        rosy: Float,
    ): Int {
        val mask = skinMask(r, g, b)
        if (mask <= 0f) return opaque(r, g, b)
        var nr = r.toFloat()
        var ng = g.toFloat()
        var nb = b.toFloat()
        if (smooth > 0f) {
            val k = smooth.coerceIn(0f, 1f) * MAX_SMOOTH * mask
            nr += (blurR - nr) * k
            ng += (blurG - ng) * k
            nb += (blurB - nb) * k
        }
        if (whiten > 0f) {
            val k = whiten.coerceIn(0f, 1f) * MAX_WHITEN * mask
            nr += (255f - nr) * k
            ng += (255f - ng) * k
            nb += (255f - nb) * k
        }
        if (rosy > 0f) {
            val k = rosy.coerceIn(0f, 1f) * mask
            nr += ROSY_RED * k
            ng += ROSY_GREEN * k
            nb += ROSY_BLUE * k
        }
        return opaque(nr.roundToInt(), ng.roundToInt(), nb.roundToInt())
    }

    private fun opaque(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or
            (r.coerceIn(0, 255) shl 16) or
            (g.coerceIn(0, 255) shl 8) or
            b.coerceIn(0, 255)

    private const val MAX_SMOOTH = 0.78f
    private const val MAX_WHITEN = 0.24f
    private const val ROSY_RED = 16f
    private const val ROSY_GREEN = 4f
    private const val ROSY_BLUE = 6f
}

/** Applies [BeautyEdit] to a bitmap, keeping non-skin areas untouched. Call off the main thread. */
object BeautyProcessor {

    /** Returns a new bitmap with beauty applied; [source] is left untouched. */
    fun apply(source: Bitmap, beauty: BeautyEdit): Bitmap {
        if (beauty.changesNothing) return source
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source
        val smooth = beauty.smooth.coerceIn(0f, 1f)
        val whiten = beauty.whiten.coerceIn(0f, 1f)
        val rosy = beauty.rosy.coerceIn(0f, 1f)

        var blurred: IntArray? = null
        var bw = 0
        var bh = 0
        if (smooth > 0.001f) {
            bw = max(8, (w / 10f).roundToInt()).coerceAtMost(w)
            bh = max(8, (h / 10f).roundToInt()).coerceAtMost(h)
            val small = Bitmap.createScaledBitmap(source, bw, bh, true)
            val pixels = IntArray(bw * bh)
            small.getPixels(pixels, 0, bw, 0, 0, bw, bh)
            if (small !== source) small.recycle()
            boxBlur(pixels, bw, bh, max(1, min(bw, bh) / 40))
            blurred = pixels
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val srcRow = IntArray(w)
        val outRow = IntArray(w)
        val x0 = IntArray(w)
        val x1 = IntArray(w)
        val wx = FloatArray(w)
        if (blurred != null) {
            for (x in 0 until w) {
                val fx = ((x + 0.5f) * bw / w - 0.5f).coerceIn(0f, (bw - 1).toFloat())
                val ix = fx.toInt()
                x0[x] = ix
                x1[x] = min(ix + 1, bw - 1)
                wx[x] = fx - ix
            }
        }

        for (y in 0 until h) {
            source.getPixels(srcRow, 0, w, 0, y, w, 1)
            val pixels = blurred
            if (pixels == null) {
                for (x in 0 until w) {
                    val c = srcRow[x]
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    outRow[x] = BeautyMath.adjust(r, g, b, r, g, b, 0f, whiten, rosy)
                }
            } else {
                val fy = ((y + 0.5f) * bh / h - 0.5f).coerceIn(0f, (bh - 1).toFloat())
                val iy = fy.toInt()
                val ny = min(iy + 1, bh - 1)
                val wy = fy - iy
                val row0 = iy * bw
                val row1 = ny * bw
                for (x in 0 until w) {
                    val c = srcRow[x]
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    val ix0 = x0[x]
                    val ix1 = x1[x]
                    val wxx = wx[x]
                    val c00 = pixels[row0 + ix0]
                    val c10 = pixels[row0 + ix1]
                    val c01 = pixels[row1 + ix0]
                    val c11 = pixels[row1 + ix1]
                    val br = bilinear(c00, c10, c01, c11, 16, wxx, wy)
                    val bg = bilinear(c00, c10, c01, c11, 8, wxx, wy)
                    val bb = bilinear(c00, c10, c01, c11, 0, wxx, wy)
                    outRow[x] = BeautyMath.adjust(r, g, b, br, bg, bb, smooth, whiten, rosy)
                }
            }
            out.setPixels(outRow, 0, w, 0, y, w, 1)
        }
        return out
    }

    private fun bilinear(c00: Int, c10: Int, c01: Int, c11: Int, shift: Int, wx: Float, wy: Float): Int {
        val a = ((c00 ushr shift) and 0xFF).toFloat()
        val b = ((c10 ushr shift) and 0xFF).toFloat()
        val c = ((c01 ushr shift) and 0xFF).toFloat()
        val d = ((c11 ushr shift) and 0xFF).toFloat()
        val top = a + (b - a) * wx
        val bottom = c + (d - c) * wx
        return (top + (bottom - top) * wy).roundToInt().coerceIn(0, 255)
    }

    /** Small separable box blur used on the downscaled skin-smoothing reference image. */
    private fun boxBlur(pixels: IntArray, w: Int, h: Int, radius: Int) {
        if (radius <= 0) return
        val tmp = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var sr = 0
                var sg = 0
                var sb = 0
                var n = 0
                val from = max(0, x - radius)
                val to = min(w - 1, x + radius)
                for (i in from..to) {
                    val c = pixels[row + i]
                    sr += (c ushr 16) and 0xFF
                    sg += (c ushr 8) and 0xFF
                    sb += c and 0xFF
                    n++
                }
                tmp[row + x] = (0xFF shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
            }
        }
        for (y in 0 until h) {
            val from = max(0, y - radius)
            val to = min(h - 1, y + radius)
            for (x in 0 until w) {
                var sr = 0
                var sg = 0
                var sb = 0
                var n = 0
                for (i in from..to) {
                    val c = tmp[i * w + x]
                    sr += (c ushr 16) and 0xFF
                    sg += (c ushr 8) and 0xFF
                    sb += c and 0xFF
                    n++
                }
                pixels[y * w + x] = (0xFF shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
            }
        }
    }
}
