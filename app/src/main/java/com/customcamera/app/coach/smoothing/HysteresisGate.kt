package com.customcamera.app.coach.smoothing

/** Opens after the condition holds for [framesToOpen] consecutive frames; a miss resets the streak. */
class HysteresisGate(private val framesToOpen: Int) {
    private var count = 0

    fun update(winning: Boolean): Boolean {
        count = if (winning) count + 1 else 0
        return count >= framesToOpen
    }

    fun reset() {
        count = 0
    }
}

