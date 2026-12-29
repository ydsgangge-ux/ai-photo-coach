package com.customcamera.app.coach.match

import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.model.Box
import com.customcamera.app.coach.model.ContentFrame
import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.model.Pt
import com.customcamera.app.coach.model.SubjectKind
import com.customcamera.app.coach.model.Suggestion
import com.customcamera.app.coach.model.ViewSize
import com.customcamera.app.coach.scene.FrameStats
import com.customcamera.app.coach.smoothing.Ema1D
import com.customcamera.app.coach.smoothing.SuggestionArbiter
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What the phone found in the photo the user wants to match. */
data class MatchReference(
    /** Width / height of the photo. */
    val aspect: Float,
    /** Fractions of the photo; null = nothing clear enough to follow. */
    val subject: Box?,
    val kind: SubjectKind?,
    val light: FrameStats?,
) {
    /** Where the whole photo lies in a picture of [frame], as large as fits. */
    fun place(frame: ViewSize): Box = ContentFrame.visible(frame, aspect, fit = true)

    /** Where the subject belongs in a picture of [frame]. */
    fun target(frame: ViewSize): Box? {
        val box = subject?.takeIf { !frame.isEmpty } ?: return null
        val photo = place(frame)
        val a = ContentFrame.toView(Pt(box.left, box.top), photo)
        val b = ContentFrame.toView(Pt(box.right, box.bottom), photo)
        return Box(a.x, a.y, b.x, b.y)
    }

    /** A wide photo in an upright picture, or the other way round. */
    fun needsTurn(frame: ViewSize): Boolean {
        if (frame.isEmpty) return false
        val picture = frame.width / frame.height
        return (aspect > WIDE && picture < 1f) || (aspect < 1f / WIDE && picture > 1f)
    }

    private companion object {
        /** Nearly square photos fit either way. */
        const val WIDE = 1.15f
    }
}

enum class MatchPart { PLACE, SIZE, LIGHT }

/** How close the picture is to the photo, 0..100, and each part of it. */
data class MatchScore(val total: Int, val parts: Map<MatchPart, Int>)

/** The differences between the live picture and the photo. */
object MatchMeasure {

    /** Distance between the subject and its place, as a fraction of the diagonal. */
    fun offset(subject: Box, target: Box, frame: ViewSize): Float =
        subject.center.distanceTo(target.center) / frame.diagonal

    /** Subject size relative to the photo's: 0.5 = half as wide and high. Measured by area. */
    fun size(subject: Box, target: Box): Float =
        if (target.area <= 0f) 1f else sqrt(subject.area / target.area)

    /** Exposure steps (EV) that would make the picture as bright as the photo. */
    fun evStops(live: FrameStats, photo: FrameStats): Float {
        val ratio = max(photo.meanLuma, DARKEST) / max(live.meanLuma, DARKEST)
        // Pixel values are gamma-encoded, light is not.
        return (GAMMA * log2(ratio)).coerceIn(-MAX_EV, MAX_EV)
    }

    /** Null while the subject isn't in the picture. [f] and [target] in picture px. */
    fun score(f: FrameFacts, target: Box, live: FrameStats?, photo: FrameStats?): MatchScore? {
        val subject = f.subject?.box?.takeIf { it.area > 0f } ?: return null
        if (f.viewSize.isEmpty) return null
        val parts = buildMap {
            put(
                MatchPart.PLACE,
                closeness(
                    offset(subject, target, f.viewSize),
                    TuningParams.MATCH_PLACE_CLEAR, TuningParams.MATCH_PLACE_ZERO,
                ),
            )
            // As a logarithm, twice as large is as wrong as half as large.
            put(
                MatchPart.SIZE,
                closeness(
                    abs(ln(size(subject, target))),
                    ln(TuningParams.MATCH_SIZE_CLEAR), ln(TuningParams.MATCH_SIZE_ZERO),
                ),
            )
            if (live != null && photo != null) {
                put(
                    MatchPart.LIGHT,
                    closeness(
                        abs(evStops(live, photo)),
                        TuningParams.MATCH_LIGHT_CLEAR_EV, TuningParams.MATCH_LIGHT_ZERO_EV,
                    ),
                )
            }
        }
        val total = parts.entries.sumOf { (it.value * weight(it.key)).toDouble() } /
            parts.keys.sumOf { weight(it).toDouble() }
        return MatchScore(
            (total * 100).roundToInt(), parts.mapValues { (it.value * 100).roundToInt() },
        )
    }

    /** 1 up to [good], falling to 0 at [zero]. */
    private fun closeness(difference: Float, good: Float, zero: Float): Float =
        ((zero - difference) / (zero - good)).coerceIn(0f, 1f)

    private fun weight(part: MatchPart): Float = when (part) {
        MatchPart.PLACE -> TuningParams.MATCH_WEIGHT_PLACE
        MatchPart.SIZE -> TuningParams.MATCH_WEIGHT_SIZE
        MatchPart.LIGHT -> TuningParams.MATCH_WEIGHT_LIGHT
    }

    private const val GAMMA = 2.2f
    private const val DARKEST = 0.02f
    private const val MAX_EV = 4f
}

/** On at [fire], off again only below [clear], so that a tip never flickers. */
private class Threshold(private val fire: Float, private val clear: Float) {
    private var on = false

    fun update(value: Float): Boolean {
        on = value > if (on) clear else fire
        return on
    }

    fun reset() {
        on = false
    }
}

/**
 * Every way in which the picture still differs from the photo. The arbiter picks the one to show:
 * subject, size, place, then light.
 */
class MatchRules(private val reference: MatchReference) {
    private val place = Threshold(TuningParams.MATCH_PLACE_FIRE, TuningParams.MATCH_PLACE_CLEAR)
    private val size = Threshold(TuningParams.MATCH_SIZE_FIRE, TuningParams.MATCH_SIZE_CLEAR)
    private val light = Threshold(TuningParams.MATCH_LIGHT_FIRE_EV, TuningParams.MATCH_LIGHT_CLEAR_EV)

    /**
     * @param f in px of the picture, like [target].
     * @param maxZoom beyond it the picture gets soft.
     */
    fun evaluate(f: FrameFacts, target: Box, live: FrameStats?, maxZoom: Float): List<Suggestion> {
        val subject = f.subject?.box?.takeIf { it.area > 0f }
        if (subject == null) {
            reset()
            return listOfNotNull(reference.kind?.let(Suggestion::MatchSubject))
        }
        val ratio = MatchMeasure.size(subject, target)
        val wrongSize = size.update(max(ratio, 1f / ratio))
        val wrongPlace = place.update(MatchMeasure.offset(subject, target, f.viewSize))
        val stops = if (live != null && reference.light != null) {
            MatchMeasure.evStops(live, reference.light)
        } else {
            0f
        }
        return listOfNotNull(
            Suggestion.MatchSize(ratio < 1f, zoomInstead(f, ratio, maxZoom))
                .takeIf { wrongSize && (ratio > 1f || staysInside(f, subject, ratio)) },
            Suggestion.MatchPlace(subject.center, target.center).takeIf { wrongPlace },
            Suggestion.MatchLight(stops).takeIf { light.update(abs(stops)) },
        ).ifEmpty { listOf(Suggestion.WellComposed) }
    }

    fun reset() {
        place.reset()
        size.reset()
        light.reset()
    }

    /** The zoom that corrects the size without a step, or null when the lens has nothing left. */
    private fun zoomInstead(f: FrameFacts, ratio: Float, maxZoom: Float): Float? {
        val most = max(f.minZoomRatio, minOf(maxZoom, f.maxZoomRatio))
        val zoom = (f.zoomRatio / ratio).coerceIn(f.minZoomRatio, most)
        val gain = if (ratio < 1f) zoom / f.zoomRatio else f.zoomRatio / zoom
        return zoom.takeIf { gain >= TuningParams.ZOOM_MIN_GAIN }
    }

    /** Coming closer pushes everything outwards; a subject near the edge would be lost. */
    private fun staysInside(f: FrameFacts, subject: Box, ratio: Float): Boolean {
        val middle = f.viewSize.center
        val x = middle.x + (subject.center.x - middle.x) / ratio
        val y = middle.y + (subject.center.y - middle.y) / ratio
        return x in 0f..f.viewSize.width && y in 0f..f.viewSize.height
    }
}

/** What to show while matching a photo. */
data class MatchState(
    /** The one thing to do next, positions in px of the picture. */
    val tip: Suggestion? = null,
    /** Null while the subject isn't in the picture. */
    val score: MatchScore? = null,
    /** Close enough: take the photo. */
    val matched: Boolean = false,
)

/**
 * Guides the live picture towards [reference], one tip at a time. Create a new one for every photo;
 * use it from one thread.
 */
class MatchCoach(private val reference: MatchReference) {
    private val rules = MatchRules(reference)
    private val arbiter = SuggestionArbiter()
    private val smooth = Ema1D(TuningParams.SCORE_EMA_ALPHA)
    private var shown: MatchScore? = null
    private var seenAtMs = 0L
    private var matched = false

    fun update(f: FrameFacts, live: FrameStats?, maxZoom: Float): MatchState {
        val target = reference.target(f.viewSize) ?: return MatchState()
        val tip = arbiter.update(f, rules.evaluate(f, target, live, maxZoom))
        val now = MatchMeasure.score(f, target, live, reference.light)
        if (now != null) {
            seenAtMs = f.timestampMs
            val total = smooth.filter(now.total.toFloat())
            val framed = tip !is Suggestion.MatchSize && tip !is Suggestion.MatchPlace
            matched = framed &&
                total >= if (matched) TuningParams.MATCH_LOST else TuningParams.MATCH_GOOD
            val rounded = total.roundToInt()
            // The number moves in visible steps only.
            val before = shown?.total?.takeIf { abs(rounded - it) < TuningParams.SCORE_MIN_STEP }
            shown = now.copy(total = before ?: rounded)
        } else if (f.timestampMs - seenAtMs > TuningParams.SCORE_LINGER_MS) {
            // The detector may miss the subject for a frame or two.
            forgetScore()
        }
        return MatchState(tip, shown, matched)
    }

    fun reset() {
        rules.reset()
        arbiter.reset()
        forgetScore()
    }

    private fun forgetScore() {
        smooth.reset()
        shown = null
        matched = false
    }
}
