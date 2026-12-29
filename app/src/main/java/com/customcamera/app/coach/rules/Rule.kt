package com.customcamera.app.coach.rules

import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.model.Suggestion
import com.customcamera.app.coach.style.ShootingStyle

/** Composition rule. May keep hysteresis state across frames; returns its suggestion while it applies. */
interface Rule {
    fun evaluate(f: FrameFacts): Suggestion?
    fun reset()
}

/** Runs every rule on a frame. SuggestionArbiter picks what to show. */
class RuleEngine(
    private val rules: List<Rule> = listOf(
        LevelHorizonRule(),
        LightingRule(),
        PortraitRule(),
        MoveSubjectRule(),
        ZoomRule(),
        WellComposedRule(),
    ),
) {
    fun evaluate(f: FrameFacts): List<Suggestion> = rules.mapNotNull { it.evaluate(f) }

    /** Applies the shooting style's subject placement and target size to the framing rules. */
    fun applyStyle(style: ShootingStyle) {
        rules.forEach { rule ->
            when (rule) {
                is MoveSubjectRule -> rule.placement = style.placement
                is ZoomRule -> rule.setTargetArea(style.targetArea)
                else -> Unit
            }
        }
        reset()
    }

    fun reset() = rules.forEach { it.reset() }
}
