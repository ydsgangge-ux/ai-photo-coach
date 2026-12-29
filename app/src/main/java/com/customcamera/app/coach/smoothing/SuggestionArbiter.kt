package com.customcamera.app.coach.smoothing

import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.model.Suggestion

/**
 * Decides the single visible suggestion. All timing comes from [FrameFacts.timestampMs].
 * - Priority: TooTight > LevelHorizon > PortraitFraming > MoveSubject > ZoomTo > WellComposed.
 *   While matching a photo: subject > size > place > light > WellComposed.
 * - A candidate must be the top choice for [surfaceFrames] consecutive frames to surface.
 * - It persists until its rule stays quiet for [clearFrames] frames, or a higher-priority candidate
 *   wins its own gate.
 * - Clearing shows WellComposed for [wellComposedMs], then nothing for [cooldownMs].
 * - The idle WellComposed shows once, and re-arms after the subject is lost or another suggestion
 *   has surfaced.
 */
class SuggestionArbiter(
    private val surfaceFrames: Int = TuningParams.ARBITER_SURFACE_FRAMES,
    private val clearFrames: Int = TuningParams.ARBITER_CLEAR_FRAMES,
    private val wellComposedMs: Long = TuningParams.WELL_COMPOSED_SHOW_MS,
    private val cooldownMs: Long = TuningParams.SUGGESTION_COOLDOWN_MS,
) {
    private enum class Kind {
        WELL_COMPOSED,
        MATCH_LIGHT, MATCH_PLACE, MATCH_SIZE, MATCH_SUBJECT,
        ZOOM, MOVE, PORTRAIT, LIGHTING, LEVEL, TOO_TIGHT,
    }

    private var active: Suggestion? = null
    private var pendingKind: Kind? = null
    private var pendingCount = 0
    private var clearCount = 0
    private var showingWellUntil = -1L
    private var cooldownUntil = -1L
    private var wellConsumed = false

    fun update(f: FrameFacts, candidates: List<Suggestion>): Suggestion? {
        val now = f.timestampMs

        // Losing the subject re-arms idle WellComposed.
        if (f.subject == null) wellConsumed = false

        if (showingWellUntil >= 0) {
            if (now < showingWellUntil) return Suggestion.WellComposed
            showingWellUntil = -1
            wellConsumed = true
            cooldownUntil = now + cooldownMs
        }
        if (cooldownUntil >= 0) {
            if (now < cooldownUntil) {
                resetPending()
                return null
            }
            cooldownUntil = -1
        }

        val top = candidates.maxByOrNull { kindOf(it).ordinal }
        val current = active

        if (current == null) {
            return gateAndSurface(now, top)
        }

        // Refresh the active payload, or count a quiet frame.
        val activeKind = kindOf(current)
        val refreshed = candidates.firstOrNull { kindOf(it) == activeKind }
        if (refreshed != null) {
            active = refreshed
            clearCount = 0
        } else {
            clearCount++
            if (clearCount >= clearFrames) {
                active = null
                clearCount = 0
                // Success only if the subject is still there (except LevelHorizon) and no other rule fires.
                val achieved = activeKind == Kind.LEVEL || f.subject != null
                val nothingElseFiring = candidates.none { kindOf(it) != Kind.WELL_COMPOSED }
                if (achieved && nothingElseFiring) {
                    resetPending()
                    showingWellUntil = now + wellComposedMs
                    return Suggestion.WellComposed
                }
                // Silent clear: keep the pending count, another rule may be mid-gate.
                return gateAndSurface(now, top)
            }
        }

        // A strictly higher-priority candidate can take over through its own gate.
        val challenger = top?.takeIf { kindOf(it).ordinal > kindOf(active!!).ordinal }
        if (challenger == null) {
            resetPending()
        } else if (gate(kindOf(challenger))) {
            resetPending()
            active = challenger
            wellConsumed = false
            clearCount = 0
        }

        return active
    }

    fun reset() {
        active = null
        clearCount = 0
        showingWellUntil = -1
        cooldownUntil = -1
        wellConsumed = false
        resetPending()
    }

    /** Used when nothing is active: gates the top candidate and surfaces it once it passes. */
    private fun gateAndSurface(now: Long, top: Suggestion?): Suggestion? {
        val candidate = top?.takeIf { !(it is Suggestion.WellComposed && wellConsumed) }
        if (candidate == null) {
            resetPending()
            return null
        }
        if (gate(kindOf(candidate))) {
            resetPending()
            if (candidate is Suggestion.WellComposed) {
                showingWellUntil = now + wellComposedMs
            } else {
                active = candidate
                wellConsumed = false
                clearCount = 0
            }
            return candidate
        }
        return null
    }

    /** True once [kind] has been the top candidate for [surfaceFrames] consecutive frames. */
    private fun gate(kind: Kind): Boolean {
        if (kind == pendingKind) {
            pendingCount++
        } else {
            pendingKind = kind
            pendingCount = 1
        }
        return pendingCount >= surfaceFrames
    }

    private fun resetPending() {
        pendingKind = null
        pendingCount = 0
    }

    private fun kindOf(s: Suggestion): Kind = when (s) {
        is Suggestion.TooTight -> Kind.TOO_TIGHT
        is Suggestion.LevelHorizon -> Kind.LEVEL
        is Suggestion.PortraitFraming -> Kind.PORTRAIT
        is Suggestion.Lighting -> Kind.LIGHTING
        is Suggestion.MoveSubject -> Kind.MOVE
        is Suggestion.ZoomTo -> Kind.ZOOM
        is Suggestion.MatchSubject -> Kind.MATCH_SUBJECT
        is Suggestion.MatchSize -> Kind.MATCH_SIZE
        is Suggestion.MatchPlace -> Kind.MATCH_PLACE
        is Suggestion.MatchLight -> Kind.MATCH_LIGHT
        is Suggestion.WellComposed -> Kind.WELL_COMPOSED
    }
}

