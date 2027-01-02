package com.customcamera.app.coach.effects

import com.customcamera.app.core.CropRect
import com.customcamera.app.core.EditTransform
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Tilt-shift (miniature) settings for the photo editor.
 *
 * Geometry is defined on the *full displayed image* (after rotation/mirror, before
 * crop), normalized to its height, so the band stays attached to the photo content
 * when the crop changes:
 *  - [centerY]   centre of the clear focal band, 0 (top) .. 1 (bottom)
 *  - [angleDeg]  band tilt; the band rises to the right for negative values
 *  - [bandWidth] width of the fully sharp band, fraction of the image height
 *  - [strength]  0 = off .. 1 = full blur radii and color grade
 * The blur transition width is [falloff] = [bandWidth] * [FALLOFF_RATIO], matching
 * the approved prototype (band 0.105 H, falloff 0.34 H).
 */
data class TiltShiftEdit(
    val enabled: Boolean = false,
    val centerY: Float = DEFAULT_CENTER_Y,
    val angleDeg: Float = DEFAULT_ANGLE_DEG,
    val bandWidth: Float = DEFAULT_BAND_WIDTH,
    val strength: Float = DEFAULT_STRENGTH,
) {
    /** Width of the blur transition on each side of the clear band, fraction of image height. */
    val falloff: Float get() = bandWidth * FALLOFF_RATIO

    /** True when rendering would leave the photo untouched. */
    val changesNothing: Boolean get() = !enabled || strength <= 0f

    companion object {
        const val DEFAULT_CENTER_Y = 0.5f
        const val DEFAULT_ANGLE_DEG = 0f
        const val DEFAULT_BAND_WIDTH = 0.12f
        const val DEFAULT_STRENGTH = 1f
        const val FALLOFF_RATIO = 3.2f
        const val MIN_ANGLE_DEG = -45f
        const val MAX_ANGLE_DEG = 45f
        const val MIN_BAND_WIDTH = 0.02f
        const val MAX_BAND_WIDTH = 0.8f

        /**
         * First-enable defaults sized to the current crop (fractions of the displayed
         * image): band centred on the crop, 12 % of the crop height wide.
         */
        fun forCrop(crop: CropRect): TiltShiftEdit = TiltShiftEdit(
            enabled = true,
            centerY = crop.top + crop.height / 2f,
            bandWidth = (DEFAULT_BAND_WIDTH * crop.height).coerceIn(MIN_BAND_WIDTH, MAX_BAND_WIDTH),
        )
    }
}

/**
 * Signed distance to the focal band centre line in the pixel space the effect is
 * rendered in: d(x, y) = ax*x + ay*y + c. All distances ([halfBand], [falloff],
 * [displayedHeightPx]) are in the same pixel units, so the engine never needs to
 * know about rotation, crop or preview scale.
 */
data class TiltGeometry(
    val ax: Float,
    val ay: Float,
    val c: Float,
    val halfBand: Float,
    val falloff: Float,
    val displayedHeightPx: Float,
)

/** Pure geometry, grading and mapping math for the tilt-shift effect (JVM-testable). */
object TiltShiftMath {

    /** Blur radii of the four disk-blur levels as a fraction of the image height (from the prototype). */
    val RADII_FRACTIONS: FloatArray = floatArrayOf(0.001875f, 0.005f, 0.01015625f, 0.0171875f)

    /** Saturation / contrast / warmth boost of the miniature look at strength 1. */
    const val SATURATION_GAIN = 0.13f
    const val CONTRAST_GAIN = 0.055f
    const val WARMTH_GAIN = 0.025f
    const val VIGNETTE_GAIN = 0.10f

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x < edge0) 0f else 1f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Blur mask at ([x], [y]): 0 in the clear band, 1 where blur is at full strength. */
    fun maskWeight(geometry: TiltGeometry, x: Float, y: Float): Float {
        val d = abs(geometry.ax * x + geometry.ay * y + geometry.c)
        return smoothstep(geometry.halfBand, geometry.halfBand + geometry.falloff, d)
    }

    /** Color-matrix grade of the miniature look; 0 returns the identity. */
    fun gradeMatrix(strength: Float): FloatArray {
        val s = strength.coerceIn(0f, 1f)
        return ColorMatrices.chain(
            ColorMatrices.saturate(1f + SATURATION_GAIN * s),
            ColorMatrices.contrast(1f + CONTRAST_GAIN * s),
            ColorMatrices.temperature(WARMTH_GAIN * s),
        )
    }

    /** Grade first, then the user's color look (if any). */
    fun combinedMatrix(strength: Float, look: FloatArray?): FloatArray {
        val grade = gradeMatrix(strength)
        return if (look == null) grade else ColorMatrices.chain(grade, look)
    }

    /** Vignette darkening (alpha 0..1) for normalized radius squared r2 = ((u-0.5)^2+(v-0.5)^2)/0.5. */
    fun vignetteAlphaForR2(r2: Float, strength: Float): Float =
        VIGNETTE_GAIN * strength.coerceIn(0f, 1f) * smoothstep(0.35f, 1f, r2)

    /** Vignette darkening (alpha 0..1) at normalized output coordinates ([u], [v]). */
    fun vignetteAlpha(u: Float, v: Float, strength: Float): Float {
        val r2 = ((u - 0.5f) * (u - 0.5f) + (v - 0.5f) * (v - 0.5f)) / 0.5f
        return vignetteAlphaForR2(r2, strength)
    }

    /**
     * Geometry for the effect bitmap rendered from the cropped output.
     *
     * [effectWidth] x [effectHeight] is the working resolution (a uniform scale of the
     * [outputWidth] x [outputHeight] cropped bitmap); [offsetX]/[offsetY] place that
     * cropped bitmap inside the full displayed image ([fullDisplayWidth] x [fullDisplayHeight]).
     */
    fun geometryForOutput(
        effectWidth: Int,
        effectHeight: Int,
        outputWidth: Int,
        outputHeight: Int,
        offsetX: Int,
        offsetY: Int,
        fullDisplayWidth: Int,
        fullDisplayHeight: Int,
        edit: TiltShiftEdit,
    ): TiltGeometry {
        require(effectWidth > 0 && effectHeight > 0 && outputWidth > 0 && outputHeight > 0)
        require(fullDisplayWidth > 0 && fullDisplayHeight > 0)
        val k = effectWidth.toFloat() / outputWidth
        val rad = Math.toRadians(edit.angleDeg.toDouble())
        val cos = cos(rad).toFloat()
        val sin = sin(rad).toFloat()
        val cxFull = fullDisplayWidth * 0.5f
        val cyFull = fullDisplayHeight * edit.centerY
        val c = k * ((offsetY - cyFull) * cos + (offsetX - cxFull) * sin)
        val displayHeightPx = fullDisplayHeight * k
        return TiltGeometry(
            ax = sin,
            ay = cos,
            c = c,
            halfBand = edit.bandWidth * displayHeightPx * 0.5f,
            falloff = edit.falloff * displayHeightPx,
            displayedHeightPx = displayHeightPx,
        )
    }

    /**
     * Geometry for the preview effect bitmap: [effectWidth] x [effectHeight] is a scaled
     * copy of the raw preview bitmap ([rawWidth] x [rawHeight]) before [transform].
     */
    fun geometryForPreview(
        effectWidth: Int,
        effectHeight: Int,
        rawWidth: Int,
        rawHeight: Int,
        transform: EditTransform,
        edit: TiltShiftEdit,
    ): TiltGeometry {
        require(effectWidth > 0 && effectHeight > 0 && rawWidth > 0 && rawHeight > 0)
        val k = effectWidth.toFloat() / rawWidth
        val (dw, dh) = transform.displaySize(rawWidth, rawHeight)
        val rad = Math.toRadians(edit.angleDeg.toDouble())
        val cos = cos(rad).toFloat()
        val sin = sin(rad).toFloat()
        val cxDisp = dw * 0.5f
        val cyDisp = dh * edit.centerY

        fun distanceAt(ex: Float, ey: Float): Float {
            val display = rawToDisplay(ex / k, ey / k, rawWidth, rawHeight, transform)
            return k * ((display[1] - cyDisp) * cos + (display[0] - cxDisp) * sin)
        }

        val c = distanceAt(0f, 0f)
        val ax = distanceAt(1f, 0f) - c
        val ay = distanceAt(0f, 1f) - c
        val displayHeightPx = dh * k
        return TiltGeometry(
            ax = ax,
            ay = ay,
            c = c,
            halfBand = edit.bandWidth * displayHeightPx * 0.5f,
            falloff = edit.falloff * displayHeightPx,
            displayedHeightPx = displayHeightPx,
        )
    }

    /**
     * Maps a point in raw (untransformed) bitmap pixels to displayed pixels, matching
     * [EditTransform]: rotate clockwise by `rotation`, then mirror left-right if flipped.
     */
    fun rawToDisplay(
        x: Float,
        y: Float,
        rawWidth: Int,
        rawHeight: Int,
        transform: EditTransform,
    ): FloatArray {
        var dx: Float
        var dy: Float
        when (transform.rotation) {
            90 -> { dx = rawHeight - y; dy = x }
            180 -> { dx = rawWidth - x; dy = rawHeight - y }
            270 -> { dx = y; dy = rawWidth - x }
            else -> { dx = x; dy = y }
        }
        if (transform.flipped) {
            val (dw, _) = transform.displaySize(rawWidth, rawHeight)
            dx = dw - dx
        }
        return floatArrayOf(dx, dy)
    }

    /** Maps a point in displayed pixels back to raw bitmap pixels (inverse of [rawToDisplay]). */
    fun displayToRaw(
        x: Float,
        y: Float,
        rawWidth: Int,
        rawHeight: Int,
        transform: EditTransform,
    ): FloatArray {
        var dx = x
        if (transform.flipped) {
            val (dw, _) = transform.displaySize(rawWidth, rawHeight)
            dx = dw - dx
        }
        return when (transform.rotation) {
            90 -> floatArrayOf(y, rawHeight - dx)
            180 -> floatArrayOf(rawWidth - dx, rawHeight - y)
            270 -> floatArrayOf(rawWidth - y, dx)
            else -> floatArrayOf(dx, y)
        }
    }

    /** CenterY that puts the band through displayed normalized height [v], clamped to [crop]. */
    fun centerYForDisplayY(v: Float, crop: CropRect): Float =
        v.coerceIn(crop.top, crop.bottom)
}
