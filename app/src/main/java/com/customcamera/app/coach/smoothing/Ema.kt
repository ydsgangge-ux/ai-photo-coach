package com.customcamera.app.coach.smoothing

import com.customcamera.app.coach.model.Pt
import kotlin.math.exp

/** Exponential moving average over a scalar. First sample passes through unchanged. */
class Ema1D(private val alpha: Float) {
    private var initialized = false
    private var value = 0f

    fun filter(sample: Float): Float {
        value = if (!initialized) {
            initialized = true
            sample
        } else {
            value + alpha * (sample - value)
        }
        return value
    }

    fun reset() {
        initialized = false
        value = 0f
    }
}

/** EMA over an angle in degrees, wrapping at ±180°. */
class EmaAngleDeg(private val alpha: Float) {
    private var initialized = false
    private var value = 0f

    fun filter(sample: Float): Float {
        if (!initialized) {
            initialized = true
            value = normalize(sample)
            return value
        }
        val delta = normalize(sample - value)
        value = normalize(value + alpha * delta)
        return value
    }

    fun reset() {
        initialized = false
        value = 0f
    }

    private fun normalize(deg: Float): Float {
        var d = (deg + 180f) % 360f
        if (d < 0f) d += 360f
        return d - 180f
    }
}

/** EMA over a 2D point with a single alpha for both components. */
class Ema2D(alpha: Float) {
    private val x = Ema1D(alpha)
    private val y = Ema1D(alpha)

    fun filter(sample: Pt): Pt = Pt(x.filter(sample.x), y.filter(sample.y))

    fun reset() {
        x.reset()
        y.reset()
    }
}

/** EMA over a 2D point based on elapsed time, so [tauMs] looks the same at any frame rate. */
class TimeEma2D(private val tauMs: Float) {
    private var value: Pt? = null
    private var lastMs = 0L

    fun filter(sample: Pt, nowMs: Long): Pt {
        val prev = value
        val next = if (prev == null) {
            sample
        } else {
            val a = 1f - exp(-(nowMs - lastMs).coerceAtLeast(0L) / tauMs)
            Pt(prev.x + a * (sample.x - prev.x), prev.y + a * (sample.y - prev.y))
        }
        value = next
        lastMs = nowMs
        return next
    }

    fun reset() {
        value = null
    }
}

