package com.customcamera.app.coach.score

import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.scene.FrameStats
import kotlin.math.abs
import kotlin.math.roundToInt

enum class ScorePart { LEVEL, PLACE, SIZE, LIGHT }

/** How good a shot is, 0..100, and what each part of it scored. */
data class ShotScore(val total: Int, val parts: Map<ScorePart, Int>) {
    /** What costs the most right now. */
    val weakest: ScorePart get() = parts.minBy { it.value }.key
    val good: Boolean get() = total >= TuningParams.SCORE_GOOD
}

/**
 * Scores one frame (level, placement, size, light) with the same limits the live tips use, so the
 * two never contradict each other.
 */
object FrameScorer {

    /** Null without a subject. */
    fun score(f: FrameFacts, stats: FrameStats?): ShotScore? {
        val box = f.subject?.box ?: return null
        if (f.viewSize.isEmpty) return null
        val parts = buildMap {
            put(
                ScorePart.LEVEL,
                ramp(
                    abs(f.rollDegrees),
                    TuningParams.SCORE_LEVEL_ZERO_DEG, TuningParams.LEVEL_CLEAR_DEG,
                ),
            )
            val off = f.viewSize.powerPoints().minOf { it.distanceTo(box.center) }
            put(
                ScorePart.PLACE,
                ramp(
                    off / f.viewSize.diagonal,
                    TuningParams.SCORE_PLACE_ZERO, TuningParams.MOVE_CLEAR_FRACTION,
                ),
            )
            put(ScorePart.SIZE, size(f))
            stats?.let { put(ScorePart.LIGHT, light(it)) }
        }
        val average = parts.entries.sumOf { (it.value * weight(it.key)).toDouble() } /
            parts.keys.sumOf { weight(it).toDouble() }
        val floor = TuningParams.SCORE_FLAW_FLOOR
        val limit = floor + (1f - floor) * parts.values.min()
        return ShotScore(
            total = percent(minOf(average.toFloat(), limit)),
            parts = parts.mapValues { percent(it.value) },
        )
    }

    private fun size(f: FrameFacts): Float {
        val box = f.subject!!.box
        val view = f.viewSize
        val area = box.area / view.area
        val fit = if (area < TuningParams.SCORE_SIZE_LARGE) {
            ramp(area, TuningParams.SCORE_SIZE_ZERO, TuningParams.ZOOM_FIRE_AREA_FRACTION)
        } else {
            ramp(area, 1f, TuningParams.SCORE_SIZE_LARGE)
        }
        val edgeX = TuningParams.EDGE_CLIP_EPS_FRACTION * view.width
        val edgeY = TuningParams.EDGE_CLIP_EPS_FRACTION * view.height
        val clipped = box.left <= edgeX || box.top <= edgeY ||
            box.right >= view.width - edgeX || box.bottom >= view.height - edgeY
        return if (clipped) minOf(fit, TuningParams.SCORE_SIZE_CLIPPED) else fit
    }

    private fun light(s: FrameStats): Float = minOf(
        ramp(s.meanLuma, TuningParams.SCORE_DARK_ZERO, TuningParams.SCORE_DARK_GOOD),
        ramp(s.meanLuma, TuningParams.SCORE_BRIGHT_ZERO, TuningParams.SCORE_BRIGHT_GOOD),
        ramp(s.brightFraction, TuningParams.SCORE_BURNT_ZERO, TuningParams.SCORE_BURNT_GOOD),
    )

    private fun weight(part: ScorePart): Float = when (part) {
        ScorePart.LEVEL -> TuningParams.SCORE_WEIGHT_LEVEL
        ScorePart.PLACE -> TuningParams.SCORE_WEIGHT_PLACE
        ScorePart.SIZE -> TuningParams.SCORE_WEIGHT_SIZE
        ScorePart.LIGHT -> TuningParams.SCORE_WEIGHT_LIGHT
    }

    /** 0 at [zero], 1 at [full] and beyond; either may be the larger one. */
    private fun ramp(x: Float, zero: Float, full: Float): Float =
        ((x - zero) / (full - zero)).coerceIn(0f, 1f)

    private fun percent(x: Float) = (x * 100f).roundToInt()
}

