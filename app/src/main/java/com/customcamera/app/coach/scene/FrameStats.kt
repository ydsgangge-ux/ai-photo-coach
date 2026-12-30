package com.customcamera.app.coach.scene

import com.customcamera.app.coach.TuningParams
import java.nio.ByteBuffer
import kotlin.math.sqrt

/** One plane of a YUV_420_888 frame, described without Android types. */
class YuvPlane(val buffer: ByteBuffer, val rowStride: Int, val pixelStride: Int)

/** Light and colour of a frame, from a sparse grid of samples. No bitmaps. */
data class FrameStats(
    /** Average brightness, 0..1. */
    val meanLuma: Float,
    /** Share of samples that are near black. */
    val darkFraction: Float,
    /** Share of samples that are near white. */
    val brightFraction: Float,
    /** Red minus blue balance: positive = warm light, roughly -0.5..0.5. */
    val warmth: Float,
    /** Share of samples that are bright and clearly blue, like open sky or sea. */
    val blueFraction: Float = 0f,
    /** Spread of the brightness, 0..0.5. Near 0 = a blank wall. */
    val contrast: Float = 0.2f,
    /** Average brightness of each half of the frame, 0..1; used for light direction. */
    val leftLuma: Float = meanLuma,
    val rightLuma: Float = meanLuma,
    val topLuma: Float = meanLuma,
    val bottomLuma: Float = meanLuma,
) {
    companion object {
        private const val GRID = 32
        private const val DARK = 40
        private const val BRIGHT = 235
        private const val NEUTRAL = 128

        /** ~1000 samples: well under a millisecond, whatever the resolution. */
        fun of(width: Int, height: Int, y: YuvPlane, u: YuvPlane, v: YuvPlane): FrameStats? {
            if (width < GRID || height < GRID) return null
            var luma = 0L
            var dark = 0
            var bright = 0
            var warm = 0L
            var squares = 0L
            var blue = 0
            var leftSum = 0L
            var rightSum = 0L
            var topSum = 0L
            var bottomSum = 0L
            for (gy in 0 until GRID) {
                val py = (gy * height + height / 2) / GRID
                for (gx in 0 until GRID) {
                    val px = (gx * width + width / 2) / GRID
                    val l = y.at(px, py)
                    luma += l
                    if (gx < GRID / 2) leftSum += l else rightSum += l
                    if (gy < GRID / 2) topSum += l else bottomSum += l
                    if (l < DARK) dark++
                    if (l > BRIGHT) bright++
                    // V carries red-difference, U blue-difference.
                    val cr = v.at(px / 2, py / 2)
                    val cb = u.at(px / 2, py / 2)
                    warm += cr - cb
                    squares += l * l
                    // White walls under cool light are slightly blue too, but
                    // stay well under this.
                    if (l >= TuningParams.SKY_BLUE_MIN_LUMA && cr < NEUTRAL &&
                        cb - NEUTRAL >= TuningParams.SKY_BLUE_MIN_CHROMA
                    ) {
                        blue++
                    }
                }
            }
            val n = (GRID * GRID).toFloat()
            val mean = luma / n
            return FrameStats(
                meanLuma = mean / 255f,
                darkFraction = dark / n,
                brightFraction = bright / n,
                warmth = warm / n / 255f,
                blueFraction = blue / n,
                contrast = sqrt((squares / n - mean * mean).coerceAtLeast(0f)) / 255f,
                leftLuma = leftSum / (n / 2f) / 255f,
                rightLuma = rightSum / (n / 2f) / 255f,
                topLuma = topSum / (n / 2f) / 255f,
                bottomLuma = bottomSum / (n / 2f) / 255f,
            )
        }

        /** Light and colour of a decoded bitmap, sampled on the same sparse grid. */
        fun ofBitmap(bitmap: android.graphics.Bitmap): FrameStats? {
            val w = bitmap.width
            val h = bitmap.height
            if (w < GRID || h < GRID) return null
            var luma = 0L
            var dark = 0
            var bright = 0
            var warm = 0L
            var squares = 0L
            var blue = 0
            var leftSum = 0L
            var rightSum = 0L
            var topSum = 0L
            var bottomSum = 0L
            val row = IntArray(GRID)
            for (gy in 0 until GRID) {
                val py = (gy * h + h / 2) / GRID
                bitmap.getPixels(row, 0, GRID, 0, py, GRID, 1)
                for (gx in 0 until GRID) {
                    val p = row[gx]
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    val l = ((77 * r + 150 * g + 29 * b) shr 8).coerceIn(0, 255)
                    luma += l
                    if (gx < GRID / 2) leftSum += l else rightSum += l
                    if (gy < GRID / 2) topSum += l else bottomSum += l
                    if (l < DARK) dark++
                    if (l > BRIGHT) bright++
                    // Approximate the YUV chroma from RGB: Cr ~ (R-Y), Cb ~ (B-Y).
                    val cr = NEUTRAL + ((r - l) * 0.7f).toInt()
                    val cb = NEUTRAL + ((b - l) * 0.7f).toInt()
                    warm += cr - cb
                    squares += l * l
                    if (l >= TuningParams.SKY_BLUE_MIN_LUMA && cr < NEUTRAL &&
                        cb - NEUTRAL >= TuningParams.SKY_BLUE_MIN_CHROMA
                    ) {
                        blue++
                    }
                }
            }
            val n = (GRID * GRID).toFloat()
            val mean = luma / n
            return FrameStats(
                meanLuma = mean / 255f,
                darkFraction = dark / n,
                brightFraction = bright / n,
                warmth = warm / n / 255f,
                blueFraction = blue / n,
                contrast = sqrt((squares / n - mean * mean).coerceAtLeast(0f)) / 255f,
                leftLuma = leftSum / (n / 2f) / 255f,
                rightLuma = rightSum / (n / 2f) / 255f,
                topLuma = topSum / (n / 2f) / 255f,
                bottomLuma = bottomSum / (n / 2f) / 255f,
            )
        }

        /** Absolute reads only: the buffer's position belongs to ML Kit. */
        private fun YuvPlane.at(x: Int, y: Int): Int {
            val i = (y * rowStride + x * pixelStride).coerceIn(0, buffer.limit() - 1)
            return buffer.get(i).toInt() and 0xFF
        }
    }
}

