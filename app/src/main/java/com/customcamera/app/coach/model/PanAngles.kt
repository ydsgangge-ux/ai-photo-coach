package com.customcamera.app.coach.model

/** Accumulated camera pan in radians; positive x = turned right, positive y = tilted down. */
data class PanAngles(val xRad: Float = 0f, val yRad: Float = 0f) {
    companion object {
        val ZERO = PanAngles()
    }
}
