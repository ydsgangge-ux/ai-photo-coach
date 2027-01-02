package com.customcamera.app.coach.effects

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin pixel engine for the tilt-shift effect (JVM-testable, no Android types).
 *
 * Pipeline (matching the approved prototype):
 *  1. Downscale the source to a working resolution for the blur layers.
 *  2. Build four disk-blurred levels with a soft highlight bloom (bokeh).
 *  3. At effect resolution, blend adjacent levels by the smoothstep distance mask and
 *     return an overlay bitmap: RGB = blurred result (ungraded), alpha = mask.
 * The clear band never enters the overlay, so callers keep the full-resolution source
 * there and composite the overlay on top with normal alpha blending.
 */
object TiltShiftEngine {

    private const val BLOOM_THRESHOLD = 0.78f
    private const val BLOOM_RANGE = 0.22f
    private const val BLOOM_GAIN = 0.35f
    private const val BLOOM_RADIUS_SCALE = 1.6f

    /**
     * Renders the blurred overlay for [src] ([w] x [h] ARGB, non-premultiplied, opaque).
     * [geometry] is expressed in this bitmap's pixels. Returns ARGB pixels with
     * alpha = blur mask (0 inside the clear band, 255 where blur is full).
     */
    fun renderOverlay(
        src: IntArray,
        w: Int,
        h: Int,
        geometry: TiltGeometry,
        strength: Float,
        layerMaxDim: Int,
    ): IntArray {
        require(w > 0 && h > 0 && src.size >= w * h)
        val s = strength.coerceIn(0f, 1f)
        val effectRadii = FloatArray(TiltShiftMath.RADII_FRACTIONS.size) {
            TiltShiftMath.RADII_FRACTIONS[it] * s * geometry.displayedHeightPx
        }

        // Blur layers at a reduced resolution: blur is low-frequency, so this is
        // visually equivalent and keeps the disk convolution cheap.
        val layerMax = max(1, layerMaxDim)
        val largest = max(w, h)
        val scale = if (largest > layerMax) layerMax.toFloat() / largest else 1f
        val lw = max(1, (w * scale).roundToInt())
        val lh = max(1, (h * scale).roundToInt())
        val layerScale = ((lw.toFloat() / w) + (lh.toFloat() / h)) * 0.5f
        val baseLayer = if (lw == w && lh == h) src.copyOf() else downsample(src, w, h, lw, lh)
        val levels = Array(effectRadii.size) { i ->
            val radius = (effectRadii[i] * layerScale).roundToInt()
            if (radius < 1) {
                baseLayer.copyOf()
            } else {
                val blurred = diskBlur(baseLayer, lw, lh, radius)
                val bloomRadius = (radius * BLOOM_RADIUS_SCALE * 0.5f).roundToInt().coerceAtLeast(1)
                applyBloom(blurred, lw, lh, bloomRadius)
                blurred
            }
        }

        val out = IntArray(w * h)
        val sx = lw.toFloat() / w
        val sy = lh.toFloat() / h
        val x0 = IntArray(w)
        val x1 = IntArray(w)
        val wx = FloatArray(w)
        for (x in 0 until w) {
            val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, (lw - 1).toFloat())
            val i0 = fx.toInt().coerceAtMost(lw - 1)
            x0[x] = i0
            x1[x] = min(i0 + 1, lw - 1)
            wx[x] = fx - i0
        }
        val y0 = IntArray(h)
        val y1 = IntArray(h)
        val wy = FloatArray(h)
        for (y in 0 until h) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, (lh - 1).toFloat())
            val i0 = fy.toInt().coerceAtMost(lh - 1)
            y0[y] = i0
            y1[y] = min(i0 + 1, lh - 1)
            wy[y] = fy - i0
        }

        val levelCount = levels.size
        val half = geometry.halfBand
        val edge = half + geometry.falloff
        val ax = geometry.ax
        val ay = geometry.ay
        val c = geometry.c
        val sample0 = FloatArray(3)
        val sample1 = FloatArray(3)
        var idx = 0
        for (y in 0 until h) {
            val row0 = y0[y] * lw
            val row1 = y1[y] * lw
            val wyf = wy[y]
            val dRow = ay * y + c
            for (x in 0 until w) {
                val ad = abs(ax * x + dRow)
                if (ad <= half) {
                    idx++
                    continue
                }
                val t = TiltShiftMath.smoothstep(half, edge, ad)
                if (t <= 0f) {
                    idx++
                    continue
                }
                val pos = t * (levelCount - 1)
                val k0 = pos.toInt().coerceAtMost(levelCount - 2)
                val frac = pos - k0
                val xa = x0[x]
                val xb = x1[x]
                val wxf = wx[x]
                val w00 = (1f - wxf) * (1f - wyf)
                val w01 = wxf * (1f - wyf)
                val w10 = (1f - wxf) * wyf
                val w11 = wxf * wyf
                val p00 = row0 + xa
                val p01 = row0 + xb
                val p10 = row1 + xa
                val p11 = row1 + xb
                var r: Float
                var g: Float
                var b: Float
                if (frac <= 0f) {
                    sampleBilinear(levels[k0], p00, p01, p10, p11, w00, w01, w10, w11, sample0)
                    r = sample0[0]; g = sample0[1]; b = sample0[2]
                } else if (frac >= 1f) {
                    sampleBilinear(levels[k0 + 1], p00, p01, p10, p11, w00, w01, w10, w11, sample0)
                    r = sample0[0]; g = sample0[1]; b = sample0[2]
                } else {
                    sampleBilinear(levels[k0], p00, p01, p10, p11, w00, w01, w10, w11, sample0)
                    sampleBilinear(levels[k0 + 1], p00, p01, p10, p11, w00, w01, w10, w11, sample1)
                    r = sample0[0] * (1f - frac) + sample1[0] * frac
                    g = sample0[1] * (1f - frac) + sample1[1] * frac
                    b = sample0[2] * (1f - frac) + sample1[2] * frac
                }
                val a = (t * 255f + 0.5f).toInt().coerceIn(0, 255)
                out[idx++] = (a shl 24) or
                    (r.roundToInt().coerceIn(0, 255) shl 16) or
                    (g.roundToInt().coerceIn(0, 255) shl 8) or
                    b.roundToInt().coerceIn(0, 255)
            }
        }
        return out
    }

    private fun sampleBilinear(
        layer: IntArray,
        p00: Int, p01: Int, p10: Int, p11: Int,
        w00: Float, w01: Float, w10: Float, w11: Float,
        out: FloatArray,
    ) {
        val c00 = layer[p00]
        val c01 = layer[p01]
        val c10 = layer[p10]
        val c11 = layer[p11]
        out[0] = ((c00 ushr 16) and 0xFF) * w00 + ((c01 ushr 16) and 0xFF) * w01 +
            ((c10 ushr 16) and 0xFF) * w10 + ((c11 ushr 16) and 0xFF) * w11
        out[1] = ((c00 ushr 8) and 0xFF) * w00 + ((c01 ushr 8) and 0xFF) * w01 +
            ((c10 ushr 8) and 0xFF) * w10 + ((c11 ushr 8) and 0xFF) * w11
        out[2] = (c00 and 0xFF) * w00 + (c01 and 0xFF) * w01 +
            (c10 and 0xFF) * w10 + (c11 and 0xFF) * w11
    }

    /** Disk convolution in O((2r+1) * w * h) using a sliding horizontal window per row offset. */
    private fun diskBlur(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        if (radius <= 0) return src.copyOf()
        val r = min(radius, max(w, h))
        val halfWidths = IntArray(2 * r + 1)
        var taps = 0
        for (dy in -r..r) {
            val hw = floor(sqrt((r * r - dy * dy).toDouble()) + 1e-6).toInt()
            halfWidths[dy + r] = hw
            taps += 2 * hw + 1
        }
        val out = IntArray(w * h)
        val accR = IntArray(w)
        val accG = IntArray(w)
        val accB = IntArray(w)
        for (y in 0 until h) {
            java.util.Arrays.fill(accR, 0)
            java.util.Arrays.fill(accG, 0)
            java.util.Arrays.fill(accB, 0)
            for (dy in -r..r) {
                val hw = halfWidths[dy + r]
                var sy = y + dy
                if (sy < 0) sy = -sy
                if (sy >= h) sy = 2 * h - 2 - sy
                sy = sy.coerceIn(0, h - 1)
                val rowBase = sy * w
                var sr = 0
                var sg = 0
                var sb = 0
                for (dx in -hw..hw) {
                    val p = src[rowBase + dx.coerceIn(0, w - 1)]
                    sr += (p ushr 16) and 0xFF
                    sg += (p ushr 8) and 0xFF
                    sb += p and 0xFF
                }
                accR[0] += sr
                accG[0] += sg
                accB[0] += sb
                for (x in 1 until w) {
                    val pAdd = src[rowBase + min(x + hw, w - 1)]
                    val pSub = src[rowBase + max(x - hw - 1, 0)]
                    sr += ((pAdd ushr 16) and 0xFF) - ((pSub ushr 16) and 0xFF)
                    sg += ((pAdd ushr 8) and 0xFF) - ((pSub ushr 8) and 0xFF)
                    sb += (pAdd and 0xFF) - (pSub and 0xFF)
                    accR[x] += sr
                    accG[x] += sg
                    accB[x] += sb
                }
            }
            val outBase = y * w
            val halfTaps = taps / 2
            for (x in 0 until w) {
                val rr = ((accR[x] + halfTaps) / taps).coerceIn(0, 255)
                val gg = ((accG[x] + halfTaps) / taps).coerceIn(0, 255)
                val bb = ((accB[x] + halfTaps) / taps).coerceIn(0, 255)
                out[outBase + x] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
            }
        }
        return out
    }

    /** Box-average downscale (area filter) so the blur layers stay alias-free. */
    private fun downsample(src: IntArray, sw: Int, sh: Int, dw: Int, dh: Int): IntArray {
        val out = IntArray(dw * dh)
        val sx = sw.toFloat() / dw
        val sy = sh.toFloat() / dh
        for (y in 0 until dh) {
            val yStart = floor(y * sy).toInt().coerceIn(0, sh - 1)
            val yEnd = max(yStart + 1, floor((y + 1) * sy).toInt().coerceAtMost(sh))
            for (x in 0 until dw) {
                val xStart = floor(x * sx).toInt().coerceIn(0, sw - 1)
                val xEnd = max(xStart + 1, floor((x + 1) * sx).toInt().coerceAtMost(sw))
                var r = 0
                var g = 0
                var b = 0
                var n = 0
                for (yy in yStart until yEnd) {
                    val row = yy * sw
                    for (xx in xStart until xEnd) {
                        val p = src[row + xx]
                        r += (p ushr 16) and 0xFF
                        g += (p ushr 8) and 0xFF
                        b += p and 0xFF
                        n++
                    }
                }
                out[y * dw + x] = (0xFF shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
            }
        }
        return out
    }

    /** Adds the soft highlight bloom that gives out-of-focus lights a bokeh feel. */
    private fun applyBloom(level: IntArray, w: Int, h: Int, bloomRadius: Int) {
        val bw = (w + 1) / 2
        val bh = (h + 1) / 2
        val highlights = IntArray(bw * bh)
        for (by in 0 until bh) {
            val y0 = by * 2
            val y1 = min(y0 + 1, h - 1)
            for (bx in 0 until bw) {
                val x0 = bx * 2
                val x1 = min(x0 + 1, w - 1)
                val p00 = level[y0 * w + x0]
                val p01 = level[y0 * w + x1]
                val p10 = level[y1 * w + x0]
                val p11 = level[y1 * w + x1]
                val r = (((p00 ushr 16) and 0xFF) + ((p01 ushr 16) and 0xFF) + ((p10 ushr 16) and 0xFF) + ((p11 ushr 16) and 0xFF)) shr 2
                val g = (((p00 ushr 8) and 0xFF) + ((p01 ushr 8) and 0xFF) + ((p10 ushr 8) and 0xFF) + ((p11 ushr 8) and 0xFF)) shr 2
                val b = ((p00 and 0xFF) + (p01 and 0xFF) + (p10 and 0xFF) + (p11 and 0xFF)) shr 2
                val lum = max(r, max(g, b)) / 255f
                val k = ((lum - BLOOM_THRESHOLD) / BLOOM_RANGE).coerceIn(0f, 1f)
                highlights[by * bw + bx] = (0xFF shl 24) or
                    ((r * k + 0.5f).toInt().coerceIn(0, 255) shl 16) or
                    ((g * k + 0.5f).toInt().coerceIn(0, 255) shl 8) or
                    (b * k + 0.5f).toInt().coerceIn(0, 255)
            }
        }
        val glow = diskBlur(highlights, bw, bh, bloomRadius)
        for (y in 0 until h) {
            val fy = ((y + 0.5f) * 0.5f - 0.5f).coerceIn(0f, (bh - 1).toFloat())
            val iy0 = fy.toInt().coerceAtMost(bh - 1)
            val iy1 = min(iy0 + 1, bh - 1)
            val wy = fy - iy0
            for (x in 0 until w) {
                val fx = ((x + 0.5f) * 0.5f - 0.5f).coerceIn(0f, (bw - 1).toFloat())
                val ix0 = fx.toInt().coerceAtMost(bw - 1)
                val ix1 = min(ix0 + 1, bw - 1)
                val wx = fx - ix0
                val g00 = glow[iy0 * bw + ix0]
                val g01 = glow[iy0 * bw + ix1]
                val g10 = glow[iy1 * bw + ix0]
                val g11 = glow[iy1 * bw + ix1]
                val w00 = (1f - wx) * (1f - wy)
                val w01 = wx * (1f - wy)
                val w10 = (1f - wx) * wy
                val w11 = wx * wy
                val gr = ((g00 ushr 16) and 0xFF) * w00 + ((g01 ushr 16) and 0xFF) * w01 +
                    ((g10 ushr 16) and 0xFF) * w10 + ((g11 ushr 16) and 0xFF) * w11
                val gg = ((g00 ushr 8) and 0xFF) * w00 + ((g01 ushr 8) and 0xFF) * w01 +
                    ((g10 ushr 8) and 0xFF) * w10 + ((g11 ushr 8) and 0xFF) * w11
                val gb = (g00 and 0xFF) * w00 + (g01 and 0xFF) * w01 +
                    (g10 and 0xFF) * w10 + (g11 and 0xFF) * w11
                val p = level[y * w + x]
                val r = (((p ushr 16) and 0xFF) + gr * BLOOM_GAIN).roundToInt().coerceIn(0, 255)
                val g = (((p ushr 8) and 0xFF) + gg * BLOOM_GAIN).roundToInt().coerceIn(0, 255)
                val b = ((p and 0xFF) + gb * BLOOM_GAIN).roundToInt().coerceIn(0, 255)
                level[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }
}
