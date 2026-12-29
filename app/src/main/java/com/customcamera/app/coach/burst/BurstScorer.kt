package com.customcamera.app.coach.burst

import com.customcamera.app.coach.TuningParams

/** Sharpness and exposure of one still, from its ARGB pixels. */
object PixelStats {

    /** Luma this close to an end of 0..255 holds no detail any more. */
    private const val BLACK = 4
    private const val WHITE = 251

    /** Sharpness is the variance of the Laplacian. */
    fun of(argb: IntArray, width: Int, height: Int): ShotMetrics {
        require(argb.size >= width * height)
        if (width < 3 || height < 3) return ShotMetrics(0f, 0f)
        val luma = IntArray(width * height) { i ->
            val p = argb[i]
            (77 * (p shr 16 and 0xFF) + 150 * (p shr 8 and 0xFF) + 29 * (p and 0xFF)) shr 8
        }
        var sum = 0.0
        var squares = 0.0
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val i = y * width + x
                val d = (
                    4 * luma[i] - luma[i - 1] - luma[i + 1] - luma[i - width] - luma[i + width]
                    ).toDouble()
                sum += d
                squares += d * d
            }
        }
        val n = (width - 2).toDouble() * (height - 2)
        val mean = sum / n
        return ShotMetrics(
            sharpness = (squares / n - mean * mean).toFloat(),
            clipped = luma.count { it <= BLACK || it >= WHITE } / luma.size.toFloat(),
        )
    }
}

/** One face in a burst shot; null = the detector couldn't tell. */
data class FaceLook(val eyesOpen: Float?, val smile: Float?)

/** What was measured in one shot of a burst. */
data class ShotMetrics(
    /** Fine detail, any unit; only compared within the same burst. */
    val sharpness: Float,
    /** Share of the picture that is pure black or pure white, 0..1. */
    val clipped: Float,
    val faces: List<FaceLook> = emptyList(),
)

enum class PickReason { SHARPEST, EYES_OPEN, SMILE }

/** [index] of the shot to keep and what set it apart. */
data class BestShot(val index: Int, val reason: PickReason)

/**
 * Chooses the best photo of a burst: sharpness first, then open eyes, smiles and exposure. The
 * worst face counts.
 */
object ShotScorer {

    fun best(shots: List<ShotMetrics>): BestShot? {
        if (shots.isEmpty()) return null
        val sharpest = shots.maxOf { it.sharpness }
        // Losing a face altogether is as bad as a blink.
        val mostFaces = shots.maxOf { it.faces.size }
        val scores = shots.map { score(it, sharpest, mostFaces) }
        val best = scores.indices.maxBy { scores[it] }
        return BestShot(best, reason(shots, best))
    }

    private fun score(shot: ShotMetrics, sharpest: Float, mostFaces: Int): Float {
        val sharp = if (sharpest > 0f) shot.sharpness / sharpest else 1f
        return TuningParams.BURST_WEIGHT_SHARP * sharp +
            TuningParams.BURST_WEIGHT_EYES * eyes(shot, mostFaces) +
            TuningParams.BURST_WEIGHT_SMILE * smile(shot) -
            TuningParams.BURST_WEIGHT_CLIPPED * shot.clipped
    }

    private fun eyes(shot: ShotMetrics, mostFaces: Int): Float = when {
        mostFaces == 0 -> 0f
        shot.faces.size < mostFaces -> 0f
        else -> shot.faces.minOf { it.eyesOpen ?: 0.5f }
    }

    private fun smile(shot: ShotMetrics): Float =
        shot.faces.mapNotNull { it.smile }.takeIf { it.isNotEmpty() }?.average()?.toFloat() ?: 0f

    private fun reason(shots: List<ShotMetrics>, best: Int): PickReason {
        val kept = shots[best]
        val someoneBlinked = shots.any { shot ->
            shot.faces.any { (it.eyesOpen ?: 1f) < TuningParams.BURST_EYE_CLOSED }
        }
        val allOpen = kept.faces.isNotEmpty() &&
            kept.faces.all { (it.eyesOpen ?: 0f) >= TuningParams.BURST_EYE_CLOSED }
        val keptSmile = kept.faces.mapNotNull { it.smile }.maxOrNull()
        val bestSmile = shots.maxOf { shot -> shot.faces.mapNotNull { it.smile }.maxOrNull() ?: 0f }
        val smiledMore = keptSmile != null && keptSmile >= TuningParams.BURST_SMILE_MIN &&
            keptSmile >= bestSmile && shots.any { shot ->
                (shot.faces.mapNotNull { it.smile }.maxOrNull() ?: 0f) < keptSmile
            }
        return when {
            someoneBlinked && allOpen -> PickReason.EYES_OPEN
            smiledMore -> PickReason.SMILE
            shots.maxOf { it.sharpness } == kept.sharpness -> PickReason.SHARPEST
            kept.faces.isNotEmpty() -> PickReason.SMILE
            else -> PickReason.SHARPEST
        }
    }
}
