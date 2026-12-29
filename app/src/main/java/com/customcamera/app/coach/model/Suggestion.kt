package com.customcamera.app.coach.model

sealed interface Suggestion {
    /** Move the subject from its current center toward a thirds power point. */
    data class MoveSubject(val from: Pt, val to: Pt) : Suggestion

    data class LevelHorizon(val rollDegrees: Float) : Suggestion

    /** Zoom to [ratio]; [targetCrop] is the view region that will fill the frame. */
    data class ZoomTo(val ratio: Float, val targetCrop: Box) : Suggestion

    /** Something about how a person is framed. */
    data class PortraitFraming(val issue: PortraitIssue) : Suggestion

    /** Light is working against the shot (too dark, too bright or backlit). */
    data class Lighting(val issue: LightIssue) : Suggestion

    /** Subject cut off by the frame edge or filling more than ~85% of it. */
    data object TooTight : Suggestion

    /** Matching a photo: nothing like its subject is in the picture. */
    data class MatchSubject(val kind: SubjectKind) : Suggestion

    /**
     * Matching a photo: the subject should look larger or smaller. [zoom] does it without a step;
     * null when the lens can't.
     */
    data class MatchSize(val closer: Boolean, val zoom: Float?) : Suggestion

    /** Matching a photo: bring the subject from where it is to where it was there. */
    data class MatchPlace(val from: Pt, val to: Pt) : Suggestion

    /** Matching a photo: brighter (+) or darker (-) by this many exposure steps. */
    data class MatchLight(val evStops: Float) : Suggestion

    /** Shown briefly when a suggestion was just satisfied or nothing needs fixing. */
    data object WellComposed : Suggestion

    /** The same suggestion with its positions moved by ([dx], [dy]). */
    fun offsetBy(dx: Float, dy: Float): Suggestion = when (this) {
        is MoveSubject -> MoveSubject(Pt(from.x + dx, from.y + dy), Pt(to.x + dx, to.y + dy))
        is ZoomTo -> copy(targetCrop = targetCrop.offsetBy(dx, dy))
        is MatchPlace -> MatchPlace(Pt(from.x + dx, from.y + dy), Pt(to.x + dx, to.y + dy))
        is LevelHorizon, is PortraitFraming, is Lighting, is MatchSubject, is MatchSize, is MatchLight,
        TooTight, WellComposed,
        -> this
    }
}

enum class LightIssue {
    TOO_DARK,
    TOO_BRIGHT,
    BACKLIT,
}

enum class PortraitIssue {
    /** A lot of empty space above the head. */
    TOO_MUCH_HEADROOM,

    /** The head nearly touches the top edge. */
    HEAD_AT_EDGE,

    /** The bottom edge cuts through the knees. */
    CUT_AT_KNEES,

    /** The bottom edge cuts through the ankles. */
    CUT_AT_FEET,
}

