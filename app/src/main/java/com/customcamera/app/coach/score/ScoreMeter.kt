package com.customcamera.app.coach.score

import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.scene.FrameStats
import com.customcamera.app.coach.smoothing.Ema1D
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A [ShotScore] calm enough to read: smoothed, moving in visible steps, and held through short
 * detection gaps.
 */
class ScoreMeter {
    private val smooth = Ema1D(TuningParams.SCORE_EMA_ALPHA)
    private var shown: ShotScore? = null
    private var seenAtMs = 0L

    fun update(f: FrameFacts, stats: FrameStats?): ShotScore? {
        val now = FrameScorer.score(f, stats)
        if (now == null) {
            if (f.timestampMs - seenAtMs > TuningParams.SCORE_LINGER_MS) reset()
            return shown
        }
        seenAtMs = f.timestampMs
        val total = smooth.filter(now.total.toFloat()).roundToInt()
        val before = shown
        if (before == null || abs(total - before.total) >= TuningParams.SCORE_MIN_STEP) {
            shown = now.copy(total = total)
        }
        return shown
    }

    fun reset() {
        smooth.reset()
        shown = null
    }
}

