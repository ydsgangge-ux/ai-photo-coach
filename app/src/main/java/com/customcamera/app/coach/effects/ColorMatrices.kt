package com.customcamera.app.coach.effects

import kotlin.math.cos
import kotlin.math.sin

/**
 * W3C Filter Effects primitives as 4x5 matrices in Android ColorMatrix layout:
 * row-major `[a, b, c, d, offset]` per output channel, offsets in 0..255.
 */
object ColorMatrices {

    const val SIZE = 20

    /** W3C luminance weights. */
    private const val LR = 0.213f
    private const val LG = 0.715f
    private const val LB = 0.072f

    val IDENTITY: FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    /** Linear channel scale; 1 = unchanged, >1 brighter. */
    fun brightness(amount: Float): FloatArray = floatArrayOf(
        amount, 0f, 0f, 0f, 0f,
        0f, amount, 0f, 0f, 0f,
        0f, 0f, amount, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    /** Scales around mid-gray (127.5); 1 = unchanged. */
    fun contrast(amount: Float): FloatArray {
        val offset = 127.5f * (1f - amount)
        return floatArrayOf(
            amount, 0f, 0f, 0f, offset,
            0f, amount, 0f, 0f, offset,
            0f, 0f, amount, 0f, offset,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** 1 = unchanged, 0 = luminance grayscale, >1 oversaturated. */
    fun saturate(amount: Float): FloatArray = floatArrayOf(
        LR + (1f - LR) * amount, LG - LG * amount, LB - LB * amount, 0f, 0f,
        LR - LR * amount, LG + (1f - LG) * amount, LB - LB * amount, 0f, 0f,
        LR - LR * amount, LG - LG * amount, LB + (1f - LB) * amount, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    /** 0 = unchanged, 1 = full luminance grayscale. */
    fun grayscale(amount: Float): FloatArray = saturate(1f - amount)

    /** 0 = unchanged, 1 = full sepia toning (W3C matrix). */
    fun sepia(amount: Float): FloatArray {
        fun mix(full: Float, identity: Float) = identity + (full - identity) * amount
        return floatArrayOf(
            mix(0.393f, 1f), mix(0.769f, 0f), mix(0.189f, 0f), 0f, 0f,
            mix(0.349f, 0f), mix(0.686f, 1f), mix(0.168f, 0f), 0f, 0f,
            mix(0.272f, 0f), mix(0.534f, 0f), mix(0.131f, 1f), 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** Rotates hue by [degrees] around the luminance axis (W3C matrix). */
    fun hueRotate(degrees: Float): FloatArray {
        val rad = degrees * (Math.PI / 180.0)
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return floatArrayOf(
            LR + c * (1f - LR) - s * LR, LG - c * LG - s * LG, LB - c * LB + s * (1f - LB), 0f, 0f,
            LR - c * LR + s * 0.143f, LG + c * (1f - LG) + s * 0.140f, LB - c * LB - s * 0.283f, 0f, 0f,
            LR - c * LR - s * (1f - LR), LG - c * LG + s * LG, LB + c * (1f - LB) + s * LB, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** Positive = warmer (red up, blue down), negative = cooler; 0 = unchanged. */
    fun temperature(amount: Float): FloatArray = floatArrayOf(
        1f + amount, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f - amount, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    /** [matrix] at partial strength: 0 = untouched image, 1 = the full look. */
    fun atStrength(matrix: FloatArray, strength: Float): FloatArray {
        require(matrix.size == SIZE)
        val t = strength.coerceIn(0f, 1f)
        return FloatArray(SIZE) { IDENTITY[it] + (matrix[it] - IDENTITY[it]) * t }
    }

    /** The matrix that applies [first], then [second] on its output. */
    fun concat(second: FloatArray, first: FloatArray): FloatArray {
        require(second.size == SIZE && first.size == SIZE)
        val out = FloatArray(SIZE)
        for (row in 0 until 4) {
            for (col in 0 until 4) {
                var v = 0f
                for (k in 0 until 4) {
                    v += second[row * 5 + k] * first[k * 5 + col]
                }
                out[row * 5 + col] = v
            }
            var offset = second[row * 5 + 4]
            for (k in 0 until 4) {
                offset += second[row * 5 + k] * first[k * 5 + 4]
            }
            out[row * 5 + 4] = offset
        }
        return out
    }

    /** Composes [steps] in application order, like a CSS filter chain. */
    fun chain(vararg steps: FloatArray): FloatArray =
        steps.fold(IDENTITY) { acc, step -> concat(step, acc) }

    /** Runs one RGB pixel (0..255, alpha 255) through [matrix]. Output is not clamped. */
    fun transform(matrix: FloatArray, r: Float, g: Float, b: Float): FloatArray {
        require(matrix.size == SIZE)
        val input = floatArrayOf(r, g, b, 255f)
        return FloatArray(3) { row ->
            var v = matrix[row * 5 + 4]
            for (k in 0 until 4) {
                v += matrix[row * 5 + k] * input[k]
            }
            v
        }
    }
}
