package com.customcamera.app.coach.ai

import com.customcamera.app.coach.model.PanAngles
import com.customcamera.app.coach.TuningParams
import com.customcamera.app.coach.model.FrameFacts
import java.util.Locale
import kotlin.math.atan

/**
 * The camera move an advice asks for. [dx] and [dy] point the way the camera goes on screen; both
 * are 0 for a change of distance.
 */
enum class CameraMove(
    private val words: List<String>,
    val dx: Int,
    val dy: Int,
) {
    AIM_UP(listOf("aim_up", "aim_higher", "tilt_up", "up"), 0, -1),
    AIM_DOWN(listOf("aim_down", "aim_lower", "tilt_down", "down"), 0, 1),
    AIM_LEFT(listOf("aim_left", "turn_left", "left"), -1, 0),
    AIM_RIGHT(listOf("aim_right", "turn_right", "right"), 1, 0),
    LOWER(listOf("lower"), 0, 1),
    HIGHER(listOf("higher"), 0, -1),
    STEP_LEFT(listOf("step_left"), -1, 0),
    STEP_RIGHT(listOf("step_right"), 1, 0),
    CLOSER(listOf("closer"), 0, 0),
    BACK(listOf("back", "wider", "farther", "further"), 0, 0),
    ;

    /** Closer or back: the zoom can do much the same. */
    val changesDistance: Boolean get() = dx == 0 && dy == 0

    companion object {
        private val notLetters = Regex("[^a-z]+")

        /** Longest first, because "step_left" contains "left". */
        private val names = entries.flatMap { move -> move.words.map { it to move } }
            .sortedByDescending { it.first.length }

        /** Lenient parse of a move name ("Aim down.", "aim-down"). Null for "none" or several moves. */
        fun fromId(text: String?): CameraMove? = allIn(text).singleOrNull()

        /** Every move named: "aim slightly lower and move closer" are two. */
        fun allIn(text: String?): Set<CameraMove> {
            val words = text?.lowercase(Locale.ROOT)?.split(notLetters)
                ?.filter { it.isNotEmpty() && it !in SOFTLY } ?: return emptySet()
            if (words.any { it in REFUSALS }) return emptySet()
            var said = "_${words.joinToString("_")}_"
            val found = mutableSetOf<CameraMove>()
            for ((name, move) in names) {
                if ("_${name}_" !in said) continue
                said = said.replace("_${name}_", "_")
                found += move
            }
            return found
        }

        private val SOFTLY = setOf("slightly", "a", "bit", "little")
        private val REFUSALS = setOf("none", "no", "not", "null", "good", "stay")
    }
}

/**
 * How much of a move such as "lower the phone" is done. The phone's tilt plus the subject's shift
 * in the picture give the angle by which the view of the subject changed. "Closer" and "back" are
 * measured by the subject's size. Create a new one for every arrow.
 */
class MoveProgress(private val move: CameraMove) {
    private var startPan: PanAngles? = null
    private var trackId: Int? = null
    private var startX = 0f
    private var startY = 0f
    private var startArea = 0f
    private var wanderedX = 0f
    private var wanderedY = 0f
    private var grown = 1f

    /**
     * @param focalPx focal length of the displayed picture in view px.
     * @return 0..1; 1 = far enough.
     */
    fun update(pan: PanAngles, facts: FrameFacts?, focalPx: Float): Float {
        val start = startPan ?: pan.also { startPan = it }
        if (facts != null && focalPx > 0f) follow(facts, focalPx)
        val done = when (move) {
            CameraMove.CLOSER -> (grown - 1f) / (TuningParams.STEP_CLOSER_RATIO - 1f)
            CameraMove.BACK -> (1f - grown) / (1f - TuningParams.STEP_FARTHER_RATIO)
            else -> {
                val x = pan.xRad - start.xRad - wanderedX
                val y = pan.yRad - start.yRad - wanderedY
                (x * move.dx + y * move.dy) / TuningParams.MOVE_VIEW_CHANGE_RAD
            }
        }
        return done.coerceIn(0f, 1f)
    }

    private fun follow(facts: FrameFacts, focalPx: Float) {
        val subject = facts.subject ?: return
        val centre = facts.viewSize.center
        val x = atan((subject.box.center.x - centre.x) / focalPx)
        val y = atan((subject.box.center.y - centre.y) / focalPx)
        // Size as an angle, so that zooming is not taken for coming closer.
        val area = subject.box.area / (focalPx * focalPx)
        if (area <= 0f) return
        if (startArea <= 0f) {
            trackId = subject.trackId
            startX = x
            startY = y
            startArea = area
            return
        }
        // Another object says nothing about the first; keep what is known.
        if (subject.trackId != trackId) return
        wanderedX = x - startX
        wanderedY = y - startY
        grown = area / startArea
    }
}
