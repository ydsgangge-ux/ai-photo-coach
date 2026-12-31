package com.customcamera.app.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Lens description helpers for the camera picker.
 */
object LensMath {

    /** Diagonal of a 36×24 mm full-frame sensor. */
    private const val FULL_FRAME_DIAGONAL_MM = 43.2666f

    /** Common optical ratios phones advertise, used to snap near values for display. */
    private val COMMON_ZOOM_STEPS = floatArrayOf(0.5f, 0.6f, 0.7f, 0.8f, 1f, 1.5f, 2f, 2.5f, 3f, 3.5f, 4f, 5f, 10f)

    /**
     * 35 mm-equivalent focal length from the physical focal length and sensor size.
     * Returns null when the sensor size is unknown/invalid.
     */
    fun equivalentFocalLength(focalMm: Float, sensorWidthMm: Float, sensorHeightMm: Float): Int? {
        if (focalMm <= 0f || sensorWidthMm <= 0f || sensorHeightMm <= 0f) return null
        val diagonal = sqrt(sensorWidthMm * sensorWidthMm + sensorHeightMm * sensorHeightMm)
        return (focalMm * FULL_FRAME_DIAGONAL_MM / diagonal).roundToInt()
    }

    /**
     * Coarse lens category from a 35 mm-equivalent focal length only.
     * Unknown focal length is never guessed as a standard lens.
     */
    fun category(equivalentMm: Int?): LensCategory = classify(equivalentMm, isFront = false, minimumFocusDistance = null, sensorPixelCount = null)

    /**
     * Lens category using the real characteristics of the lens: front facing,
     * equivalent focal length, close-focus capability and sensor resolution.
     * A macro category is only returned for a dedicated close-focus, low-resolution
     * lens, so a normal main camera with close focus is not relabelled as macro.
     */
    fun classify(
        equivalentMm: Int?,
        isFront: Boolean,
        minimumFocusDistance: Float?,
        sensorPixelCount: Long?,
    ): LensCategory {
        if (isFront) return LensCategory.FRONT
        if (equivalentMm == null) return LensCategory.UNKNOWN
        if (isMacro(minimumFocusDistance, sensorPixelCount)) return LensCategory.MACRO
        return when {
            equivalentMm < 20 -> LensCategory.ULTRA_WIDE
            equivalentMm < 40 -> LensCategory.MAIN
            equivalentMm < 100 -> LensCategory.TELEPHOTO
            else -> LensCategory.PERISCOPE_TELEPHOTO
        }
    }

    private fun isMacro(minFocusDiopters: Float?, pixelCount: Long?): Boolean {
        if (minFocusDiopters == null || minFocusDiopters < 12f) return false
        if (pixelCount == null) return minFocusDiopters >= 20f
        return pixelCount <= 8_000_000L
    }

    /** Optical zoom relative to the main camera's equivalent focal length. */
    fun opticalZoom(equivalentMm: Int?, mainEquivalentMm: Int?): Float? {
        if (equivalentMm == null || mainEquivalentMm == null || equivalentMm <= 0 || mainEquivalentMm <= 0) return null
        return ((equivalentMm.toFloat() / mainEquivalentMm) * 100f).roundToInt() / 100f
    }

    /** Formats an optical ratio, snapping values close to common phone lens steps (0.5x, 1x, 2x, 3x, 5x). */
    fun formatOpticalZoom(ratio: Float): String {
        val snapped = COMMON_ZOOM_STEPS.minByOrNull { abs(it - ratio) }?.takeIf { abs(it - ratio) <= 0.12f } ?: ratio
        return ZoomMath.format(snapped)
    }

    enum class LensCategory { ULTRA_WIDE, MAIN, TELEPHOTO, PERISCOPE_TELEPHOTO, MACRO, FRONT, UNKNOWN }
}
