package com.customcamera.app.coach.rules

import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.model.Box
import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.model.Suggestion
import kotlin.math.min
import kotlin.math.sqrt

/**
 * [Suggestion.TooTight] when the subject is too large or touches an edge, else [Suggestion.ZoomTo]
 * when it is too small. Zoom targets [targetAreaFraction], capped by max zoom and [maxStep].
 */
class ZoomRule(
    private var fireAreaFraction: Float = TuningParams.ZOOM_FIRE_AREA_FRACTION,
    private var clearAreaFraction: Float = TuningParams.ZOOM_CLEAR_AREA_FRACTION,
    private var targetAreaFraction: Float = TuningParams.ZOOM_TARGET_AREA_FRACTION,
    private val maxStep: Float = TuningParams.ZOOM_MAX_STEP,
    private val minGain: Float = TuningParams.ZOOM_MIN_GAIN,
    private val tooTightAreaFraction: Float = TuningParams.TOO_TIGHT_AREA_FRACTION,
    private val tooTightClearAreaFraction: Float = TuningParams.TOO_TIGHT_CLEAR_AREA_FRACTION,
    private val edgeClipEpsFraction: Float = TuningParams.EDGE_CLIP_EPS_FRACTION,
) : Rule {

    private var tooTightActive = false
    private var zoomActive = false

    override fun evaluate(f: FrameFacts): Suggestion? {
        val subject = f.subject ?: run {
            reset()
            return null
        }
        val view = f.viewSize
        val box = subject.box
        val areaFraction = box.area / view.area
        val epsX = edgeClipEpsFraction * view.width
        val epsY = edgeClipEpsFraction * view.height
        val clipped = box.left <= epsX || box.top <= epsY ||
            box.right >= view.width - epsX || box.bottom >= view.height - epsY

        if (!tooTightActive && (areaFraction > tooTightAreaFraction || clipped)) {
            tooTightActive = true
        } else if (tooTightActive && areaFraction < tooTightClearAreaFraction && !clipped) {
            tooTightActive = false
        }
        if (tooTightActive) {
            zoomActive = false
            return Suggestion.TooTight
        }

        if (!zoomActive && areaFraction < fireAreaFraction) {
            zoomActive = true
        } else if (zoomActive && areaFraction >= clearAreaFraction) {
            zoomActive = false
        }
        if (!zoomActive) return null

        val growth = sqrt(targetAreaFraction / areaFraction)
        val ratio = min(min(f.zoomRatio * growth, f.zoomRatio * maxStep), f.maxZoomRatio)
        if (ratio < f.zoomRatio * minGain) return null

        val k = ratio / f.zoomRatio
        val crop = Box.fromCenter(view.center, view.width / k, view.height / k)
        return Suggestion.ZoomTo(ratio = ratio, targetCrop = crop)
    }

    override fun reset() {
        tooTightActive = false
        zoomActive = false
    }

    /** Re-targets the preferred subject size for a shooting style. */
    fun setTargetArea(fraction: Float) {
        targetAreaFraction = fraction
        fireAreaFraction = fraction * 0.55f
        clearAreaFraction = fraction * 0.68f
    }
}

