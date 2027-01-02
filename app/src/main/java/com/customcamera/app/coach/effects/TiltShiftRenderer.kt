package com.customcamera.app.coach.effects

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import com.customcamera.app.core.EditTransform
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns a [TiltShiftEdit] into bitmaps for the editor preview and the full-resolution
 * save. Only the blurred overlay is computed in Kotlin ([TiltShiftEngine]); grading,
 * the color look, alpha blending and the vignette are composited natively.
 */
object TiltShiftRenderer {

    /** Longest side of the preview overlay bitmap (the sharp band stays full-res). */
    const val PREVIEW_EFFECT_MAX_DIM = 720

    /** Longest side of the preview blur layers. */
    const val PREVIEW_LAYER_MAX_DIM = 384

    /** Longest side of the saved overlay bitmap. */
    const val SAVE_EFFECT_MAX_DIM = 1024

    /** Longest side of the saved blur layers. */
    const val SAVE_LAYER_MAX_DIM = 448

    /**
     * Blurred overlay for the preview, in the raw preview's orientation (the view's
     * image matrix applies rotation/mirror). RGB = blurred, alpha = blur mask.
     */
    fun renderPreviewEffect(rawPreview: Bitmap, transform: EditTransform, edit: TiltShiftEdit): Bitmap {
        val (ew, eh) = fitWithin(rawPreview.width, rawPreview.height, PREVIEW_EFFECT_MAX_DIM)
        val scaled = scaleDown(rawPreview, ew, eh)
        try {
            val pixels = IntArray(ew * eh)
            scaled.getPixels(pixels, 0, ew, 0, 0, ew, eh)
            val geometry = TiltShiftMath.geometryForPreview(
                effectWidth = ew,
                effectHeight = eh,
                rawWidth = rawPreview.width,
                rawHeight = rawPreview.height,
                transform = transform,
                edit = edit,
            )
            val overlay = TiltShiftEngine.renderOverlay(pixels, ew, eh, geometry, edit.strength, PREVIEW_LAYER_MAX_DIM)
            return Bitmap.createBitmap(overlay, ew, eh, Bitmap.Config.ARGB_8888)
        } finally {
            if (scaled !== rawPreview) scaled.recycle()
        }
    }

    /**
     * Full-resolution result for the saved copy: [cropped] is the rotated/cropped
     * output whose top-left sits at ([offsetX], [offsetY]) in the full displayed image.
     * Grade and [lookMatrix] are applied through a native ColorMatrix while compositing.
     */
    fun renderForSave(
        cropped: Bitmap,
        offsetX: Int,
        offsetY: Int,
        fullDisplayWidth: Int,
        fullDisplayHeight: Int,
        edit: TiltShiftEdit,
        lookMatrix: FloatArray?,
    ): Bitmap {
        val outW = cropped.width
        val outH = cropped.height
        val (ew, eh) = fitWithin(outW, outH, SAVE_EFFECT_MAX_DIM)
        val overlayBitmap: Bitmap = run {
            val scaled = scaleDown(cropped, ew, eh)
            try {
                val pixels = IntArray(ew * eh)
                scaled.getPixels(pixels, 0, ew, 0, 0, ew, eh)
                val geometry = TiltShiftMath.geometryForOutput(
                    effectWidth = ew,
                    effectHeight = eh,
                    outputWidth = outW,
                    outputHeight = outH,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    fullDisplayWidth = fullDisplayWidth,
                    fullDisplayHeight = fullDisplayHeight,
                    edit = edit,
                )
                val overlay = TiltShiftEngine.renderOverlay(pixels, ew, eh, geometry, edit.strength, SAVE_LAYER_MAX_DIM)
                Bitmap.createBitmap(overlay, ew, eh, Bitmap.Config.ARGB_8888)
            } finally {
                if (scaled !== cropped) scaled.recycle()
            }
        }
        try {
            val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(ColorMatrix(TiltShiftMath.combinedMatrix(edit.strength, lookMatrix)))
            }
            canvas.drawBitmap(cropped, 0f, 0f, paint)
            canvas.drawBitmap(overlayBitmap, Rect(0, 0, ew, eh), Rect(0, 0, outW, outH), paint)
            if (edit.strength > 0f) {
                canvas.save()
                canvas.scale(outW.toFloat(), outH.toFloat())
                canvas.drawRect(0f, 0f, 1f, 1f, vignettePaint(edit.strength))
                canvas.restore()
            }
            return out
        } finally {
            overlayBitmap.recycle()
        }
    }

    /**
     * Vignette overlay in normalized 0..1 space: the caller scales the canvas to the
     * output rect before drawing a unit square with this paint. Shared by preview and save.
     */
    fun vignettePaint(strength: Float): Paint {
        val s = strength.coerceIn(0f, 1f)
        val steps = 16
        val positions = FloatArray(steps + 1)
        val colors = IntArray(steps + 1)
        for (i in 0..steps) {
            val p = i.toFloat() / steps
            positions[i] = p
            val r2 = p * p
            val alpha = (TiltShiftMath.vignetteAlphaForR2(r2, s) * 255f + 0.5f).toInt().coerceIn(0, 255)
            colors[i] = Color.argb(alpha, 0, 0, 0)
        }
        val shader = RadialGradient(0.5f, 0.5f, 0.70710677f, colors, positions, Shader.TileMode.CLAMP)
        return Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
    }

    private fun fitWithin(w: Int, h: Int, maxDim: Int): Pair<Int, Int> {
        val largest = max(w, h)
        if (largest <= maxDim) return w to h
        val scale = maxDim.toFloat() / largest
        return max(1, (w * scale).roundToInt()) to max(1, (h * scale).roundToInt())
    }

    /** Bilinear downscale in halving steps when shrinking a lot, to avoid aliasing. */
    private fun scaleDown(source: Bitmap, targetW: Int, targetH: Int): Bitmap {
        if (source.width == targetW && source.height == targetH) return source
        var current = source
        var owned = false
        while (max(current.width.toFloat() / targetW, current.height.toFloat() / targetH) > 2f) {
            val next = Bitmap.createScaledBitmap(current, max(1, current.width / 2), max(1, current.height / 2), true)
            if (owned) current.recycle()
            current = next
            owned = true
        }
        if (current.width == targetW && current.height == targetH) return current
        val result = Bitmap.createScaledBitmap(current, targetW, targetH, true)
        if (owned) current.recycle()
        return result
    }
}
