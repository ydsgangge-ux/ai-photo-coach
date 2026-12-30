package com.customcamera.app.coach.stereo

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.annotation.WorkerThread
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Builds a side-by-side (left | right) pseudo-stereo image from ONE photo.
 *
 * A face (when present) anchors a soft elliptical depth mask around the subject.
 * Foreground pixels are shifted in opposite directions in the two views while the
 * background stays put, which gives the pair a parallax pop for parallel/cross-eye
 * viewing without needing two exposures. The image is cropped slightly so the
 * shifts never expose empty edges.
 */
object StereoGenerator {

    private const val WORK_MAX = 1600
    private const val INNER_R2 = 0.45f * 0.45f

    /** Width fraction range that stays comfortable to fuse. */
    const val MIN_PARALLAX = 0.004f
    const val MAX_PARALLAX = 0.035f
    const val DEFAULT_PARALLAX = 0.015f

    @WorkerThread
    fun generate(source: Bitmap, parallaxFraction: Float = DEFAULT_PARALLAX): Bitmap? {
        if (source.width <= 0 || source.height <= 0) return null
        val scale = min(1f, WORK_MAX.toFloat() / max(source.width, source.height))
        val w = (source.width * scale).roundToInt().coerceAtLeast(16)
        val h = (source.height * scale).roundToInt().coerceAtLeast(16)
        val work = if (w != source.width || h != source.height) {
            Bitmap.createScaledBitmap(source, w, h, true)
        } else {
            source
        }
        try {
            val face = detectLargestFace(work)
            val frac = parallaxFraction.coerceIn(MIN_PARALLAX, MAX_PARALLAX)
            val margin = ceil(w * frac).toInt() + 2
            val viewW = w - margin * 2
            if (viewW <= 0) return null
            val maxDisp = w * frac

            val cx = face?.let { (it.left + it.right) / 2f } ?: (w / 2f)
            val cy = face?.let { it.bottom + it.height() * 1.2f } ?: (h * 0.5f)
            val rx = face?.let { max(it.width() * 2.2f, w * 0.22f) } ?: (w * 0.38f)
            val ry = face?.let { max(it.height() * 3.2f, h * 0.30f) } ?: (h * 0.48f)
            val xTerm = FloatArray(w) { x ->
                val dx = (x - cx) / rx
                dx * dx
            }
            val yTerm = FloatArray(h) { y ->
                val dy = (y - cy) / ry
                dy * dy
            }

            val src = IntArray(w * h)
            work.getPixels(src, 0, w, 0, 0, w, h)
            val outW = viewW * 2
            val out = IntArray(outW * h)

            for (y in 0 until h) {
                val srcRow = y * w
                val outRow = y * outW
                val yt = yTerm[y]
                for (x in 0 until viewW) {
                    val baseX = x + margin
                    val r2 = xTerm[baseX] + yt
                    val depth = when {
                        r2 >= 1f -> 0f
                        r2 <= INNER_R2 -> 1f
                        else -> {
                            val t = (1f - r2) / (1f - INNER_R2)
                            t * t * (3f - 2f * t)
                        }
                    }
                    val d = maxDisp * depth
                    // Left eye view: foreground moves right; right eye view: foreground moves left.
                    val lx = (baseX - d).coerceIn(0f, (w - 1).toFloat())
                    val rxPos = (baseX + d).coerceIn(0f, (w - 1).toFloat())
                    out[outRow + x] = sampleRow(src, srcRow, w, lx)
                    out[outRow + viewW + x] = sampleRow(src, srcRow, w, rxPos)
                }
            }

            val bitmap = Bitmap.createBitmap(outW, h, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(out, 0, outW, 0, 0, outW, h)
            return bitmap
        } finally {
            if (work !== source) work.recycle()
        }
    }

    /** Swaps the left/right halves, turning a parallel-eye pair into a cross-eye pair. */
    fun swapHalves(sbs: Bitmap): Bitmap {
        val half = sbs.width / 2
        val out = Bitmap.createBitmap(sbs.width, sbs.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        val left = Rect(0, 0, half, sbs.height)
        val right = Rect(half, 0, sbs.width, sbs.height)
        val dstLeft = Rect(0, 0, half, sbs.height)
        val dstRight = Rect(half, 0, sbs.width, sbs.height)
        canvas.drawBitmap(sbs, right, dstLeft, null)
        canvas.drawBitmap(sbs, left, dstRight, null)
        return out
    }

    private fun sampleRow(px: IntArray, row: Int, w: Int, x: Float): Int {
        val x0 = x.toInt().coerceIn(0, w - 1)
        val x1 = (x0 + 1).coerceAtMost(w - 1)
        val f = (x - x0).coerceIn(0f, 1f)
        if (f <= 0.001f) return px[row + x0]
        val c0 = px[row + x0]
        val c1 = px[row + x1]
        val r = (((c0 ushr 16) and 0xFF) + ((((c1 ushr 16) and 0xFF) - ((c0 ushr 16) and 0xFF)) * f)).roundToInt()
        val g = (((c0 ushr 8) and 0xFF) + ((((c1 ushr 8) and 0xFF) - ((c0 ushr 8) and 0xFF)) * f)).roundToInt()
        val b = ((c0 and 0xFF) + (((c1 and 0xFF) - (c0 and 0xFF)) * f)).roundToInt()
        return (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    }

    private fun detectLargestFace(bitmap: Bitmap): Rect? {
        val detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
                .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                .build(),
        )
        return try {
            val faces = Tasks.await(detector.process(InputImage.fromBitmap(bitmap, 0)))
            faces.maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height() }?.boundingBox
        } catch (e: Exception) {
            null
        } finally {
            runCatching { detector.close() }
        }
    }
}
