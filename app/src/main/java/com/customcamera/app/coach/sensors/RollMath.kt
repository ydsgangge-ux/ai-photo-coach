package com.customcamera.app.coach.sensors

import com.customcamera.app.coach.TuningParams
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

/** ROTATION_VECTOR to roll relative to the display rotation. Positive = tilted clockwise as seen by the user. */
object RollMath {

    /**
     * @param rotationVector unit quaternion (x, y, z[, w]); w is reconstructed if absent.
     * @param displayRotation Surface.ROTATION_0/90/180/270 as 0..3.
     * @return roll in degrees, or null when the device is too flat (up-vector nearly normal to the screen).
     */
    fun rollDegrees(
        rotationVector: FloatArray,
        displayRotation: Int,
        minHorizontalMagnitude: Float = TuningParams.ROLL_MIN_HORIZONTAL_MAGNITUDE,
    ): Float? {
        if (rotationVector.size < 3) return null
        var x = rotationVector[0]
        var y = rotationVector[1]
        var z = rotationVector[2]
        var w = if (rotationVector.size >= 4) {
            rotationVector[3]
        } else {
            sqrt(max(0f, 1f - x * x - y * y - z * z))
        }
        val norm = sqrt(x * x + y * y + z * z + w * w)
        if (norm < 1e-6f) return null
        x /= norm; y /= norm; z /= norm; w /= norm

        // World-up in device coords: in-plane part of the third row of the device->world matrix.
        val ux = 2f * (x * z - w * y)
        val uy = 2f * (y * z + w * x)

        // Device to screen axes: rotate by -90° * displayRotation.
        val (cosA, sinA) = when (displayRotation and 3) {
            0 -> 1f to 0f
            1 -> 0f to -1f
            2 -> -1f to 0f
            else -> 0f to 1f
        }
        val usx = ux * cosA + uy * sinA
        val usy = -ux * sinA + uy * cosA

        if (sqrt(usx * usx + usy * usy) < minHorizontalMagnitude) return null

        return Math.toDegrees(-atan2(usx.toDouble(), usy.toDouble())).toFloat()
    }
}

