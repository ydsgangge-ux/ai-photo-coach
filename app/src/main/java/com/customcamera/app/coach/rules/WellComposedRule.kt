package com.customcamera.app.coach.rules

import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.model.Suggestion

/** Fires whenever a subject exists. Lowest priority; show-once and cooldown live in the arbiter. */
class WellComposedRule : Rule {

    override fun evaluate(f: FrameFacts): Suggestion? =
        if (f.subject != null) Suggestion.WellComposed else null

    override fun reset() = Unit
}

