package com.customcamera.app.coach.rules

import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.model.LightIssue
import com.customcamera.app.coach.model.Suggestion

/**
 * Flags light that is fighting the shot: backlit (bright background, dark foreground), too dark
 * or too bright. Uses a short hysteresis so changing exposure does not flicker the tip.
 */
class LightingRule(
    private val fireFrames: Int = 10,
    private val clearFrames: Int = 8,
) : Rule {

    private var active: LightIssue? = null
    private var pending: LightIssue? = null
    private var pendingCount = 0
    private var clearCount = 0

    override fun evaluate(f: FrameFacts): Suggestion? {
        val stats = f.stats ?: run {
            reset()
            return null
        }
        val issue = when {
            stats.brightFraction >= 0.12f && stats.darkFraction >= 0.35f -> LightIssue.BACKLIT
            stats.meanLuma < 0.16f -> LightIssue.TOO_DARK
            stats.meanLuma > 0.82f || stats.brightFraction > 0.45f -> LightIssue.TOO_BRIGHT
            else -> null
        }
        val current = active
        if (current == null) {
            if (issue == null) {
                pending = null
                pendingCount = 0
                return null
            }
            if (issue == pending) pendingCount++ else {
                pending = issue
                pendingCount = 1
            }
            if (pendingCount >= fireFrames) {
                active = issue
                clearCount = 0
                return Suggestion.Lighting(issue)
            }
            return null
        }
        if (issue == current) {
            clearCount = 0
            return Suggestion.Lighting(current)
        }
        clearCount++
        if (clearCount >= clearFrames) {
            active = null
            clearCount = 0
            pending = null
            pendingCount = 0
        }
        return active?.let { Suggestion.Lighting(it) }
    }

    override fun reset() {
        active = null
        pending = null
        pendingCount = 0
        clearCount = 0
    }
}
