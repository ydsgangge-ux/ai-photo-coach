package com.customcamera.app.coach.detectors

import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.model.Subject
import com.customcamera.app.coach.model.SubjectKind
import com.customcamera.app.coach.model.ViewSize

/**
 * Sticky primary-subject selection. Faces beat objects, then larger area wins. The incumbent is
 * replaced only after a better candidate (face over object, or same kind by [challengerAreaRatio])
 * wins [challengerFrames] frames in a row, and is held [missFramesToDrop] frames when missing.
 */
class PrimarySubjectSelector(
    private val minConfidence: Float = TuningParams.SUBJECT_MIN_CONFIDENCE,
    private val minAreaFraction: Float = TuningParams.SUBJECT_MIN_AREA_FRACTION,
    private val challengerAreaRatio: Float = TuningParams.SUBJECT_CHALLENGER_AREA_RATIO,
    private val challengerFrames: Int = TuningParams.SUBJECT_CHALLENGER_FRAMES,
    private val missFramesToDrop: Int = TuningParams.SUBJECT_MISS_FRAMES_TO_DROP,
    private val matchMinIou: Float = TuningParams.SUBJECT_MATCH_MIN_IOU,
) {
    private var current: Subject? = null
    private var missCount = 0
    private var challengerCount = 0
    private var lastChallenger: Subject? = null
    private var nextTrackId = 1

    fun select(candidates: List<Subject>, viewSize: ViewSize): Subject? {
        if (viewSize.isEmpty) return null
        val eligible = candidates.filter {
            it.confidence >= minConfidence && it.box.area >= minAreaFraction * viewSize.area
        }

        val incumbent = current
        if (incumbent == null) {
            current = bestOf(eligible)?.asNewTrack()
            missCount = 0
            challengerCount = 0
            lastChallenger = null
            return current
        }

        // Match the incumbent by best IoU among same-kind candidates.
        val match = eligible
            .filter { it.kind == incumbent.kind }
            .maxByOrNull { it.box.iou(incumbent.box) }
            ?.takeIf { it.box.iou(incumbent.box) >= matchMinIou }

        if (match == null) {
            challengerCount = 0
            lastChallenger = null
            missCount++
            if (missCount >= missFramesToDrop) {
                current = bestOf(eligible)?.asNewTrack()
                missCount = 0
            }
            return current
        }

        missCount = 0
        current = match.copy(trackId = incumbent.trackId)

        val challenger = bestOf(eligible.filter { it !== match })
        val challengerWins = challenger != null && (
            rank(challenger.kind) > rank(match.kind) ||
                (rank(challenger.kind) == rank(match.kind) &&
                    challenger.box.area >= challengerAreaRatio * match.box.area)
            )
        if (challengerWins) {
            // Streak continues only if this is the same challenger as last frame (kind + IoU).
            val sameChallenger = lastChallenger?.let {
                challenger!!.kind == it.kind && challenger.box.iou(it.box) >= matchMinIou
            } ?: false
            challengerCount = if (sameChallenger) challengerCount + 1 else 1
            lastChallenger = challenger
            if (challengerCount >= challengerFrames) {
                current = challenger?.asNewTrack()
                challengerCount = 0
                lastChallenger = null
            }
        } else {
            challengerCount = 0
            lastChallenger = null
        }
        return current
    }

    fun reset() {
        current = null
        missCount = 0
        challengerCount = 0
        lastChallenger = null
    }

    /** [reset] keeps the counter, so an old ID can never match a new subject. */
    private fun Subject.asNewTrack(): Subject = copy(trackId = nextTrackId++)

    private fun bestOf(candidates: List<Subject>): Subject? =
        candidates.maxWithOrNull(compareBy({ rank(it.kind) }, { it.box.area }))

    private fun rank(kind: SubjectKind): Int = when (kind) {
        SubjectKind.FACE -> 1
        SubjectKind.OBJECT -> 0
    }
}

