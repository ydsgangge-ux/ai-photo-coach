package com.customcamera.app.coach

import com.customcamera.app.coach.smoothing.Ema1D

/** EMA-smoothed fps of the analysis stream. */
class FpsCounter(alpha: Float = 0.2f) {
    private val ema = Ema1D(alpha)
    private var lastTsMs = 0L

    fun tick(tsMs: Long): Float {
        val prev = lastTsMs
        lastTsMs = tsMs
        if (prev == 0L || tsMs <= prev) return 0f
        return ema.filter(1000f / (tsMs - prev))
    }

    fun reset() {
        ema.reset()
        lastTsMs = 0L
    }
}

