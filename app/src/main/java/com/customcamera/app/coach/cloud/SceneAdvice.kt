package com.customcamera.app.coach.cloud

import com.customcamera.app.coach.ai.CameraMove
import com.customcamera.app.coach.effects.EffectLibrary
import com.customcamera.app.coach.steps.StepCheck

/** One step of a [PhotoIdea]; [check] is what the phone can verify about it. */
data class IdeaStep(val text: String, val check: StepCheck = StepCheck.NONE)

/** A photo the user could take of what is in front of them, and how to get there. */
data class PhotoIdea(
    val title: String,
    val why: String?,
    val steps: List<IdeaStep>,
    /** Look id from the effect library that suits the idea, or null. */
    val lookId: String? = null,
)

/** One coaching suggestion from a cloud AI scan. */
data class SceneAdvice(
    /** What to do. Empty when the answer is [ideas] instead. */
    val advice: String,
    /** The photographic reason behind the advice, in a few words. */
    val why: String? = null,
    /** Scene name the model saw. */
    val scene: String? = null,
    /** How the camera should move. */
    val move: CameraMove? = null,
    /** Absolute zoom ratio, or null to leave zoom alone. */
    val zoomRatio: Float? = null,
    /** Absolute exposure-compensation target in EV stops, or null. */
    val evStops: Float? = null,
    /** Effect library id ("none" clears the filter), or null. */
    val filterId: String? = null,
    /** Photos to choose from. */
    val ideas: List<PhotoIdea> = emptyList(),
    val model: String? = null,
)

/** Parses the model's JSON answer. Tolerates thinking blocks, code fences and stray text. */
object SceneAdviceParser {

    private val thinkBlock = Regex(
        "<(think|thinking|thought)>.*?</(think|thinking|thought)>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    fun parse(text: String): SceneAdvice? {
        for (json in extractJsonCandidates(stripThinking(text))) {
            val advice = fromJson(json) ?: continue
            if (advice.advice.isNotEmpty() || advice.ideas.isNotEmpty()) return advice
        }
        return null
    }

    private fun fromJson(json: String): SceneAdvice? = try {
        val node = MiniJson.parse(json) as? Map<*, *> ?: return null
        val ideas = (node["ideas"] as? List<*>).orEmpty()
            .take(MAX_IDEAS)
            .mapNotNull { parseIdea(it as? Map<*, *>) }
        val advice = node.str("advice").trim()
        val zoom = node.dbl("zoom_ratio")
        val ev = node.dbl("ev")
        val filter = node.str("filter").trim().lowercase()
        SceneAdvice(
            advice = advice,
            why = node.str("why").trim().takeIf { it.isNotEmpty() },
            scene = node.str("scene").trim().takeIf { it.isNotEmpty() },
            move = CameraMove.fromId(node.str("camera_move").ifBlank { node.str("move") }),
            zoomRatio = zoom?.takeIf { it.isFinite() && it > 0.0 }?.toFloat(),
            evStops = ev?.takeIf { it.isFinite() && kotlin.math.abs(it) <= 10.0 }?.toFloat(),
            filterId = filter.takeIf { it.isNotEmpty() && EffectLibrary.isValidChoice(it) },
            ideas = ideas,
        )
    } catch (_: Exception) {
        null
    }

    private fun parseIdea(node: Map<*, *>?): PhotoIdea? {
        if (node == null) return null
        val stepsRaw = node["steps"] as? List<*> ?: return null
        val steps = stepsRaw.take(MAX_STEPS).mapNotNull { raw ->
            when (raw) {
                is Map<*, *> -> {
                    val action = raw.str("do").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val check = StepCheck.fromId(raw.str("check").trim().lowercase())
                    IdeaStep(action, check)
                }
                is String -> raw.trim().takeIf { it.isNotEmpty() }?.let { IdeaStep(it) }
                else -> null
            }
        }
        if (steps.isEmpty()) return null
        val title = node.str("title").trim().takeIf { it.isNotEmpty() } ?: return null
        val look = node.str("look").trim().lowercase().takeIf { EffectLibrary.byId(it) != null }
        return PhotoIdea(
            title = title,
            why = node.str("why").trim().takeIf { it.isNotEmpty() },
            steps = steps,
            lookId = look,
        )
    }

    private fun Map<*, *>.str(key: String): String = this[key] as? String ?: ""

    private fun Map<*, *>.dbl(key: String): Double? = (this[key] as? Number)?.toDouble()

    /** Drops chain-of-thought blocks, including one still open at the end. */
    fun stripThinking(text: String): String {
        val closed = thinkBlock.replace(text, "")
        val open = listOf("<think", "<thought")
            .map { closed.indexOf(it, ignoreCase = true) }
            .filter { it >= 0 }
            .minOrNull()
        return if (open != null) closed.substring(0, open) else closed
    }

    /** All balanced JSON objects in [text], skipping code fences and stray prose. */
    private fun extractJsonCandidates(text: String): List<String> {
        val out = ArrayList<String>()
        var cursor = 0
        while (cursor < text.length) {
            val start = text.indexOf('{', cursor)
            if (start < 0) break
            val end = balancedEnd(text, start)
            if (end != null) {
                out += text.substring(start, end + 1)
                cursor = end + 1
            } else {
                closeTruncated(text.substring(start))?.let { out += it }
                break
            }
        }
        return out
    }

    private fun balancedEnd(text: String, start: Int): Int? {
        var depth = 0
        var quoted = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (quoted) {
                if (c == '\\') escaped = true else if (c == '"') quoted = false
                continue
            }
            when (c) {
                '"' -> quoted = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    /** Closes an answer truncated mid-JSON so a usable prefix can still parse. */
    private fun closeTruncated(text: String): String? {
        val open = ArrayDeque<Char>()
        var inString = false
        var esc = false
        for (c in text) {
            if (esc) {
                esc = false
                continue
            }
            if (inString) {
                if (c == '\\') esc = true else if (c == '"') inString = false
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> open.addLast('}')
                '[' -> open.addLast(']')
                '}', ']' -> open.removeLastOrNull()
            }
        }
        if (inString) return null
        return text + open.reversed().joinToString("")
    }

    private const val MAX_IDEAS = 3
    private const val MAX_STEPS = 5
}
