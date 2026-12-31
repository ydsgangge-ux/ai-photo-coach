package com.customcamera.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.customcamera.app.R
import com.customcamera.app.coach.CoachUiState
import com.customcamera.app.coach.ai.CameraMove
import com.customcamera.app.coach.effects.EffectLibrary
import com.customcamera.app.coach.match.MatchPart
import com.customcamera.app.coach.match.MatchScore
import com.customcamera.app.coach.model.Box
import com.customcamera.app.coach.model.LightIssue
import com.customcamera.app.coach.model.PortraitIssue
import com.customcamera.app.coach.model.Pt
import com.customcamera.app.coach.model.Suggestion
import com.customcamera.app.coach.portrait.PortraitCard
import com.customcamera.app.coach.scene.SceneCondition
import com.customcamera.app.coach.score.ScorePart
import com.customcamera.app.coach.style.ShootingStyle
import com.customcamera.app.coach.style.ShootingStyles
import com.customcamera.app.coach.style.StyleGuide
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws the live coach on top of the camera preview: style guide lines, subject box,
 * move/zoom/level guidance, the active shooting style, a rotating creative tip, a single
 * plain-language fix and the current framing score.
 *
 * All geometry in [CoachUiState] is in upright analysis-image pixels; this view maps it to the
 * preview with the same center-crop the PreviewView uses, mirroring x for the front camera.
 */
class CoachOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var uiState: CoachUiState? = null
        set(value) {
            field = value
            invalidate()
        }

    var style: ShootingStyle = ShootingStyles.AUTO
        set(value) {
            field = value
            invalidate()
        }

    /** False when the coach could not be bound into the current camera session. */
    var available: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    /** Faint copy of the reference photo drawn over the live picture while matching. */
    var matchThumb: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private val accent = ContextCompat.getColor(context, R.color.accent)
    private val goodColor = Color.parseColor("#4CD964")

    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = Color.argb(105, 255, 255, 255)
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(125, 0, 0, 0)
    }
    private val lineUnderlay = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(7f)
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(90, 0, 0, 0)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3.5f)
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(125, 0, 0, 0)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(14f)
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(12f)
        color = Color.argb(235, 255, 255, 255)
        textAlign = Paint.Align.CENTER
    }
    private val scorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(13f)
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(12f)
        color = Color.WHITE
        textAlign = Paint.Align.LEFT
        isFakeBoldText = true
    }
    private val anglePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(12f)
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(185, 0, 0, 0)
    }
    private val cardTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(12f)
        color = accent
        textAlign = Paint.Align.LEFT
        isFakeBoldText = true
    }
    private val cardTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(11f)
        color = Color.argb(235, 255, 255, 255)
        textAlign = Paint.Align.LEFT
    }
    @SuppressLint("Range") // Paint.alpha is 0..255, not the View alpha 0..1 the lint check assumes.
    private val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        alpha = 64
    }
    private val barBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(70, 255, 255, 255)
    }
    private val scoreBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val partLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(9f)
        color = Color.argb(230, 255, 255, 255)
        textAlign = Paint.Align.LEFT
    }
    private val path = Path()
    private val rect = RectF()

    init {
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        if (!available) {
            drawStatusPill(canvas, context.getString(R.string.coach_unavailable))
            return
        }
        val state = uiState
        if (state == null || !state.active || state.sourceWidth <= 0 || state.sourceHeight <= 0) {
            drawGuide(canvas, style.guide)
            drawStatusPill(canvas, context.getString(R.string.coach_starting))
            return
        }

        if (!state.matchActive) drawGuide(canvas, state.style.guide)

        val scale = maxOf(width.toFloat() / state.sourceWidth, height.toFloat() / state.sourceHeight)
        val offX = (width - state.sourceWidth * scale) / 2f
        val offY = (height - state.sourceHeight * scale) / 2f
        val mapX: (Float) -> Float = { x ->
            val v = offX + x * scale
            if (state.mirrored) width - v else v
        }
        val mapY: (Float) -> Float = { y -> offY + y * scale }

        val score = state.score
        val scoreGood = score?.good == true
        if (state.matchActive) drawMatchGhost(canvas, state, mapX, mapY)
        val box = state.subjectBox
        if (box != null) drawSubjectBox(canvas, box, mapX, mapY, scoreGood || state.matchMatched)
        if (state.matchActive) drawMatchTarget(canvas, state, mapX, mapY)

        when (val s = state.suggestion) {
            is Suggestion.MoveSubject -> drawMove(canvas, s.from, s.to, mapX, mapY)
            is Suggestion.MatchPlace -> drawMove(canvas, s.from, s.to, mapX, mapY)
            is Suggestion.ZoomTo -> drawTargetCrop(canvas, s, mapX, mapY)
            is Suggestion.LevelHorizon -> drawHorizon(canvas, state.rollDegrees)
            else -> Unit
        }

        drawStatusPill(canvas, context.getString(R.string.coach_hud_prefix, context.getString(state.style.nameRes)))
        if (!state.matchActive && (state.scene != SceneCondition.EVERYDAY || state.suggestedLook != null)) {
            drawScenePill(canvas, state.scene, state.suggestedLook)
        }
        if (!state.matchActive) state.portraitCard?.let { drawPortraitCard(canvas, it) }
        if (state.matchActive) {
            drawMatchScore(canvas, state.matchScore, state.matchMatched)
        } else if (score != null && box != null) {
            drawScore(canvas, score.total, scoreGood)
            drawScoreParts(canvas, score.parts)
        }

        state.aiMove?.let { drawAiMoveArrow(canvas, it, state.aiMoveProgress) }
        if (state.aiIdea != null) drawIdeaCard(canvas, state)

        val primaryTip = when {
            state.matchActive -> when {
                state.suggestion != null -> tipFor(state.suggestion)
                state.subjectBox == null || state.matchTarget == null -> context.getString(R.string.coach_match_no_subject)
                else -> null
            }
            state.aiIdea != null -> null
            state.aiAdvice != null -> state.aiAdvice
            state.suggestion != null -> tipFor(state.suggestion)
            state.subjectBox == null -> context.getString(R.string.coach_no_subject)
            else -> null
        }
        val secondaryTip = if (state.aiIdea != null) null else state.styleTip?.takeIf { it != primaryTip }
        var slot = 0
        if (primaryTip != null) {
            val positive = state.suggestion is Suggestion.WellComposed || state.matchMatched ||
                (state.aiMove != null && state.aiMoveProgress >= 0.999f)
            drawTip(canvas, primaryTip, positive, slot)
            slot++
        }
        if (secondaryTip != null) drawSecondaryTip(canvas, secondaryTip, slot)

        if (state.suggestion is Suggestion.MoveSubject || state.suggestion is Suggestion.MatchPlace ||
            state.aiMove != null || state.aiIdea != null
        ) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawAiMoveArrow(canvas: Canvas, move: CameraMove, progress: Float) {
        val cx = width / 2f
        val cy = height / 2f
        val len = dp(96f)
        val head = dp(18f)
        val done = progress >= 0.999f
        val color = if (done) goodColor else Color.WHITE
        if (move.dx != 0 || move.dy != 0) {
            val angle = atan2(move.dy.toFloat(), move.dx.toFloat())
            val sx = cx - cos(angle) * len / 2f
            val sy = cy - sin(angle) * len / 2f
            drawProgressArrow(canvas, sx, sy, angle, len, head, color, progress)
        } else {
            val near = dp(38f)
            val total = dp(56f)
            for (i in 0 until 4) {
                val out = (PI.toFloat() * (0.25f + 0.5f * i))
                if (move == CameraMove.CLOSER) {
                    val sx = cx + cos(out) * (near + total)
                    val sy = cy + sin(out) * (near + total)
                    drawProgressArrow(canvas, sx, sy, out + PI.toFloat(), total, head, color, progress)
                } else {
                    val sx = cx + cos(out) * near
                    val sy = cy + sin(out) * near
                    drawProgressArrow(canvas, sx, sy, out, total, head, color, progress)
                }
            }
        }
    }

    private fun drawProgressArrow(
        canvas: Canvas,
        sx: Float,
        sy: Float,
        angle: Float,
        length: Float,
        head: Float,
        color: Int,
        progress: Float,
    ) {
        val ex = sx + cos(angle) * length
        val ey = sy + sin(angle) * length
        linePaint.color = Color.argb(95, 0, 0, 0)
        linePaint.strokeWidth = dp(7f)
        canvas.drawLine(sx, sy, ex, ey, linePaint)
        linePaint.color = Color.argb(150, 255, 255, 255)
        linePaint.strokeWidth = dp(3.5f)
        canvas.drawLine(sx, sy, ex, ey, linePaint)
        path.rewind()
        path.moveTo(ex, ey)
        path.lineTo(ex - cos(angle - 0.5f) * head, ey - sin(angle - 0.5f) * head)
        path.lineTo(ex - cos(angle + 0.5f) * head, ey - sin(angle + 0.5f) * head)
        path.close()
        fillPaint.color = color
        canvas.drawPath(path, fillPaint)
        if (progress > 0.02f) {
            val px = sx + cos(angle) * length * progress.coerceIn(0f, 1f)
            val py = sy + sin(angle) * length * progress.coerceIn(0f, 1f)
            linePaint.color = goodColor
            linePaint.strokeWidth = dp(5f)
            canvas.drawLine(sx, sy, px, py, linePaint)
        }
        linePaint.color = Color.WHITE
        linePaint.strokeWidth = dp(3.5f)
    }

    private fun drawIdeaCard(canvas: Canvas, state: CoachUiState) {
        val idea = state.aiIdea ?: return
        val cardW = min(width - dp(28f), dp(340f))
        val cardH = dp(78f)
        val left = (width - cardW) / 2f
        val bottom = height - dp(64f) - dp(44f)
        val top = bottom - cardH
        rect.set(left, top, left + cardW, bottom)
        canvas.drawRoundRect(rect, dp(12f), dp(12f), pillPaint)
        hudPaint.textAlign = Paint.Align.LEFT
        hudPaint.textSize = dp(11f)
        hudPaint.color = accent
        canvas.drawText(
            context.getString(R.string.ai_idea_title, idea.title),
            left + dp(12f), top + dp(18f), hudPaint,
        )
        hudPaint.textAlign = Paint.Align.RIGHT
        hudPaint.textSize = dp(10f)
        hudPaint.color = if (state.aiStepsDone) goodColor else Color.argb(220, 255, 255, 255)
        val count = if (state.aiStepsDone) {
            context.getString(R.string.ai_idea_done)
        } else {
            context.getString(R.string.ai_step_count, min(state.aiStepIndex + 1, idea.steps.size), idea.steps.size)
        }
        canvas.drawText(count, left + cardW - dp(12f), top + dp(18f), hudPaint)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(12.5f)
        textPaint.color = Color.WHITE
        val stepText = if (state.aiStepsDone) {
            context.getString(R.string.ai_idea_done_hint)
        } else {
            idea.steps.getOrNull(state.aiStepIndex)?.text.orEmpty()
        }
        val lines = wrapText(stepText, textPaint, cardW - dp(24f), 2)
        var ty = top + dp(36f)
        for (line in lines) {
            canvas.drawText(line, left + dp(12f), ty, textPaint)
            ty += dp(15f)
        }
        val barLeft = left + dp(12f)
        val barRight = left + cardW - dp(12f)
        val barY = bottom - dp(12f)
        canvas.drawRoundRect(barLeft, barY - dp(2f), barRight, barY + dp(2f), dp(2f), dp(2f), barBgPaint)
        val p = if (state.aiStepsDone) 1f else state.aiStepProgress.coerceIn(0f, 1f)
        scoreBarPaint.color = if (state.aiStepsDone) goodColor else accent
        if (p > 0.01f) {
            canvas.drawRoundRect(barLeft, barY - dp(2f), barLeft + (barRight - barLeft) * p, barY + dp(2f), dp(2f), dp(2f), scoreBarPaint)
        }
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = dp(14f)
        hudPaint.textAlign = Paint.Align.LEFT
        hudPaint.textSize = dp(12f)
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var start = 0
        while (start < text.length && out.size < maxLines) {
            var count = paint.breakText(text, start, text.length, true, maxWidth, null)
            if (count <= 0) count = 1
            if (out.size == maxLines - 1 && start + count < text.length) {
                var end = start + count
                while (end > start && paint.measureText(text.substring(start, end) + "…") > maxWidth) end--
                out += text.substring(start, end) + "…"
                return out
            }
            out += text.substring(start, start + count)
            start += count
        }
        return out
    }

    private fun drawMatchGhost(canvas: Canvas, state: CoachUiState, mapX: (Float) -> Float, mapY: (Float) -> Float) {
        val thumb = matchThumb ?: return
        val place = state.matchPlace ?: return
        val left = min(mapX(place.left), mapX(place.right))
        val right = maxOf(mapX(place.left), mapX(place.right))
        val top = mapY(place.top)
        val bottom = mapY(place.bottom)
        rect.set(left, top, right, bottom)
        canvas.drawBitmap(thumb, null, rect, ghostPaint)
    }

    private fun drawMatchTarget(canvas: Canvas, state: CoachUiState, mapX: (Float) -> Float, mapY: (Float) -> Float) {
        val target = state.matchTarget ?: return
        val left = min(mapX(target.left), mapX(target.right))
        val right = maxOf(mapX(target.left), mapX(target.right))
        val top = mapY(target.top)
        val bottom = mapY(target.bottom)
        rect.set(left, top, right, bottom)
        val radius = dp(12f)
        // Dark underlay keeps the outline readable on bright scenes.
        boxPaint.color = Color.argb(110, 0, 0, 0)
        boxPaint.strokeWidth = dp(5f)
        canvas.drawRoundRect(rect, radius, radius, boxPaint)
        boxPaint.color = if (state.matchMatched) goodColor else Color.argb(235, 255, 255, 255)
        boxPaint.strokeWidth = dp(2.5f)
        canvas.drawRoundRect(rect, radius, radius, boxPaint)
        boxPaint.strokeWidth = dp(2f)
    }

    private fun drawMatchScore(canvas: Canvas, score: MatchScore?, matched: Boolean) {
        val label = when {
            score == null -> context.getString(R.string.coach_match_looking)
            matched -> context.getString(R.string.coach_match_ready, score.total)
            else -> context.getString(R.string.coach_match_score, score.total)
        }
        val textWidth = scorePaint.measureText(label)
        val padH = dp(12f)
        val padV = dp(7f)
        val pillW = textWidth + padH * 2
        val pillH = dp(13f) + padV * 2
        val left = width - pillW - dp(14f)
        val top = dp(84f)
        rect.set(left, top, left + pillW, top + pillH)
        canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, pillPaint)
        scorePaint.color = if (matched) goodColor else accent
        canvas.drawText(label, rect.centerX(), rect.centerY() - (scorePaint.descent() + scorePaint.ascent()) / 2f, scorePaint)
        if (score != null) drawMatchParts(canvas, score, top + pillH + dp(6f))
    }

    private fun drawMatchParts(canvas: Canvas, score: MatchScore, top: Float) {
        val parts = score.parts.entries.toList()
        if (parts.isEmpty()) return
        val rowH = dp(11f)
        val barW = dp(60f)
        val labelW = dp(26f)
        val padH = dp(8f)
        val pillW = padH * 2 + labelW + barW + dp(16f)
        val pillH = parts.size * rowH + dp(10f)
        val left = width - pillW - dp(14f)
        rect.set(left, top, left + pillW, top + pillH)
        canvas.drawRoundRect(rect, dp(8f), dp(8f), pillPaint)
        parts.forEachIndexed { i, (part, value) ->
            val cy = top + dp(5f) + rowH * i + rowH / 2f
            val label = context.getString(
                when (part) {
                    MatchPart.PLACE -> R.string.coach_part_place
                    MatchPart.SIZE -> R.string.coach_part_size
                    else -> R.string.coach_part_light
                },
            )
            canvas.drawText(label, left + padH, cy - (partLabelPaint.descent() + partLabelPaint.ascent()) / 2f, partLabelPaint)
            val barLeft = left + padH + labelW
            val barRight = barLeft + barW
            canvas.drawRoundRect(barLeft, cy - dp(2f), barRight, cy + dp(2f), dp(2f), dp(2f), barBgPaint)
            scoreBarPaint.color = if (value >= 85) goodColor else accent
            val fillRight = barLeft + (barRight - barLeft) * (value.coerceIn(0, 100) / 100f)
            if (fillRight > barLeft) {
                canvas.drawRoundRect(barLeft, cy - dp(2f), fillRight, cy + dp(2f), dp(2f), dp(2f), scoreBarPaint)
            }
            scorePaint.textSize = dp(9f)
            scorePaint.textAlign = Paint.Align.RIGHT
            scorePaint.color = Color.argb(220, 255, 255, 255)
            canvas.drawText(value.toString(), left + pillW - dp(6f), cy - (scorePaint.descent() + scorePaint.ascent()) / 2f, scorePaint)
            scorePaint.textSize = dp(13f)
            scorePaint.textAlign = Paint.Align.CENTER
        }
    }

    private fun drawScoreParts(canvas: Canvas, parts: Map<ScorePart, Int>) {
        if (parts.isEmpty()) return
        val rowH = dp(11f)
        val barW = dp(56f)
        val labelW = dp(24f)
        val padH = dp(8f)
        val pillW = padH * 2 + labelW + barW + dp(14f)
        val pillH = parts.size * rowH + dp(10f)
        val left = width - pillW - dp(14f)
        val top = dp(84f) + dp(13f) + dp(14f) + dp(6f)
        rect.set(left, top, left + pillW, top + pillH)
        canvas.drawRoundRect(rect, dp(8f), dp(8f), pillPaint)
        parts.entries.toList().forEachIndexed { i, (part, value) ->
            val cy = top + dp(5f) + rowH * i + rowH / 2f
            val label = context.getString(
                when (part) {
                    ScorePart.LEVEL -> R.string.coach_part_level
                    ScorePart.PLACE -> R.string.coach_part_place
                    ScorePart.SIZE -> R.string.coach_part_size
                    else -> R.string.coach_part_light
                },
            )
            canvas.drawText(label, left + padH, cy - (partLabelPaint.descent() + partLabelPaint.ascent()) / 2f, partLabelPaint)
            val barLeft = left + padH + labelW
            val barRight = barLeft + barW
            canvas.drawRoundRect(barLeft, cy - dp(2f), barRight, cy + dp(2f), dp(2f), dp(2f), barBgPaint)
            scoreBarPaint.color = if (value >= 85) goodColor else accent
            val fillRight = barLeft + (barRight - barLeft) * (value.coerceIn(0, 100) / 100f)
            if (fillRight > barLeft) {
                canvas.drawRoundRect(barLeft, cy - dp(2f), fillRight, cy + dp(2f), dp(2f), dp(2f), scoreBarPaint)
            }
        }
    }

    private fun drawGuide(canvas: Canvas, guide: StyleGuide) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        when (guide) {
            StyleGuide.THIRDS -> {
                canvas.drawLine(w / 3f, 0f, w / 3f, h, guidePaint)
                canvas.drawLine(2f * w / 3f, 0f, 2f * w / 3f, h, guidePaint)
                canvas.drawLine(0f, h / 3f, w, h / 3f, guidePaint)
                canvas.drawLine(0f, 2f * h / 3f, w, 2f * h / 3f, guidePaint)
            }
            StyleGuide.GOLDEN -> {
                canvas.drawLine(w * 0.382f, 0f, w * 0.382f, h, guidePaint)
                canvas.drawLine(w * 0.618f, 0f, w * 0.618f, h, guidePaint)
                canvas.drawLine(0f, h * 0.382f, w, h * 0.382f, guidePaint)
                canvas.drawLine(0f, h * 0.618f, w, h * 0.618f, guidePaint)
            }
            StyleGuide.CENTER -> {
                canvas.drawLine(w / 2f, 0f, w / 2f, h, guidePaint)
                canvas.drawLine(0f, h / 2f, w, h / 2f, guidePaint)
                canvas.drawCircle(w / 2f, h / 2f, min(w, h) * 0.16f, guidePaint)
            }
            StyleGuide.CINEMATIC -> {
                val visible = w / 2.39f
                if (h > visible) {
                    val bar = (h - visible) / 2f
                    canvas.drawRect(0f, 0f, w, bar, barPaint)
                    canvas.drawRect(0f, h - bar, w, h, barPaint)
                    val top = bar
                    val bottom = h - bar
                    val band = bottom - top
                    canvas.drawLine(w / 3f, top, w / 3f, bottom, guidePaint)
                    canvas.drawLine(2f * w / 3f, top, 2f * w / 3f, bottom, guidePaint)
                    canvas.drawLine(0f, top + band / 3f, w, top + band / 3f, guidePaint)
                    canvas.drawLine(0f, top + 2f * band / 3f, w, top + 2f * band / 3f, guidePaint)
                }
            }
        }
    }

    private fun drawStatusPill(canvas: Canvas, text: String) {
        hudPaint.textSize = dp(12f)
        val padH = dp(10f)
        val padV = dp(6f)
        val pillW = hudPaint.measureText(text) + padH * 2
        val pillH = dp(12f) + padV * 2
        val left = dp(14f)
        val top = dp(84f)
        rect.set(left, top, left + pillW, top + pillH)
        canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, pillPaint)
        hudPaint.color = accent
        canvas.drawText(text, rect.left + padH, rect.centerY() - (hudPaint.descent() + hudPaint.ascent()) / 2f, hudPaint)
    }

    private fun drawScenePill(canvas: Canvas, scene: SceneCondition, lookId: String?) {
        val sceneName = context.getString(
            when (scene) {
                SceneCondition.PORTRAIT -> R.string.scene_portrait
                SceneCondition.FOOD -> R.string.scene_food
                SceneCondition.PET -> R.string.scene_pet
                SceneCondition.SUNSET -> R.string.scene_sunset
                SceneCondition.NIGHT -> R.string.scene_night
                SceneCondition.BACKLIT -> R.string.scene_backlit
                SceneCondition.NATURE -> R.string.scene_nature
                SceneCondition.WATER -> R.string.scene_water
                SceneCondition.SNOW -> R.string.scene_snow
                SceneCondition.CITY -> R.string.scene_city
                else -> R.string.scene_everyday
            },
        )
        val lookName = lookId?.let { context.getString(EffectLibrary.nameRes(it)) }
        val text = if (lookName != null) {
            context.getString(R.string.scene_pill_look, sceneName, lookName)
        } else {
            context.getString(R.string.scene_pill, sceneName)
        }
        hudPaint.textSize = dp(11f)
        val padH = dp(9f)
        val padV = dp(5f)
        val pillW = hudPaint.measureText(text) + padH * 2
        val pillH = dp(11f) + padV * 2
        val left = dp(14f)
        val top = dp(114f)
        rect.set(left, top, left + pillW, top + pillH)
        canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, pillPaint)
        hudPaint.color = Color.argb(240, 255, 255, 255)
        canvas.drawText(text, rect.left + padH, rect.centerY() - (hudPaint.descent() + hudPaint.ascent()) / 2f, hudPaint)
        hudPaint.textSize = dp(12f)
    }

    /** Live portrait lens + light recommendation under the scene pill. */
    private fun drawPortraitCard(canvas: Canvas, card: PortraitCard) {
        val left = dp(14f)
        val top = dp(146f)
        val cardW = min(width - dp(28f), dp(330f))
        val pad = dp(10f)
        val innerW = cardW - pad * 2f
        val lines = ArrayList<Pair<String, Paint>>(8)
        wrapText(card.title, cardTitlePaint, innerW, 2).forEach { lines += it to cardTitlePaint }
        if (card.detail.isNotBlank()) {
            wrapText(card.detail, cardTextPaint, innerW, 2).forEach { lines += it to cardTextPaint }
        }
        if (card.lightLine.isNotBlank()) {
            wrapText(card.lightLine, cardTextPaint, innerW, 2).forEach { lines += it to cardTextPaint }
        }
        card.action?.takeIf { it.isNotBlank() }?.let { action ->
            wrapText(action, cardTextPaint, innerW, 2).forEach { lines += it to cardTextPaint }
        }
        if (lines.isEmpty()) return
        val lineGap = dp(4f)
        var cardH = pad * 2f
        lines.forEach { (_, paint) -> cardH += paint.textSize + lineGap }
        cardH -= lineGap
        rect.set(left, top, left + cardW, top + cardH)
        canvas.drawRoundRect(rect, dp(10f), dp(10f), pillPaint)
        var y = top + pad
        lines.forEach { (line, paint) ->
            canvas.drawText(line, left + pad, y - paint.ascent(), paint)
            y += paint.textSize + lineGap
        }
    }

    private fun drawSubjectBox(
        canvas: Canvas,
        box: Box,
        mapX: (Float) -> Float,
        mapY: (Float) -> Float,
        good: Boolean,
    ) {
        val x1 = min(mapX(box.left), mapX(box.right))
        val x2 = maxOf(mapX(box.left), mapX(box.right))
        val y1 = mapY(box.top)
        val y2 = mapY(box.bottom)
        val length = min(dp(22f), min(x2 - x1, y2 - y1) * 0.35f)
        boxPaint.color = if (good) goodColor else Color.argb(230, 255, 255, 255)
        // Four corner brackets.
        canvas.drawLine(x1, y1, x1 + length, y1, boxPaint)
        canvas.drawLine(x1, y1, x1, y1 + length, boxPaint)
        canvas.drawLine(x2, y1, x2 - length, y1, boxPaint)
        canvas.drawLine(x2, y1, x2, y1 + length, boxPaint)
        canvas.drawLine(x1, y2, x1 + length, y2, boxPaint)
        canvas.drawLine(x1, y2, x1, y2 - length, boxPaint)
        canvas.drawLine(x2, y2, x2 - length, y2, boxPaint)
        canvas.drawLine(x2, y2, x2, y2 - length, boxPaint)
    }

    private fun drawMove(canvas: Canvas, from: Pt, to: Pt, mapX: (Float) -> Float, mapY: (Float) -> Float) {
        val fx = mapX(from.x)
        val fy = mapY(from.y)
        val tx = mapX(to.x)
        val ty = mapY(to.y)
        val angle = atan2(ty - fy, tx - fx)
        val headLength = dp(16f)
        val tipDist = kotlin.math.hypot((tx - fx).toDouble(), (ty - fy).toDouble()).toFloat()
        if (tipDist > headLength * 1.2f) {
            val endX = tx - cos(angle) * headLength
            val endY = ty - sin(angle) * headLength
            canvas.drawLine(fx, fy, endX, endY, lineUnderlay)
            canvas.drawLine(fx, fy, endX, endY, linePaint)
            // Arrow head.
            path.rewind()
            path.moveTo(tx, ty)
            path.lineTo(tx - cos(angle - 0.5f) * headLength, ty - sin(angle - 0.5f) * headLength)
            path.lineTo(tx - cos(angle + 0.5f) * headLength, ty - sin(angle + 0.5f) * headLength)
            path.close()
            canvas.drawPath(path, fillPaint.apply { color = Color.WHITE })
        }
        // Destination dot with a pulsing ring.
        val pulse = (SystemClock.uptimeMillis() % 1200L) / 1200f
        fillPaint.color = goodColor
        canvas.drawCircle(tx, ty, dp(6f), fillPaint)
        boxPaint.color = Color.argb(((1f - pulse) * 150).toInt(), 76, 217, 100)
        canvas.drawCircle(tx, ty, dp(6f) + pulse * dp(18f), boxPaint)
    }

    private fun drawTargetCrop(canvas: Canvas, s: Suggestion.ZoomTo, mapX: (Float) -> Float, mapY: (Float) -> Float) {
        val left = min(mapX(s.targetCrop.left), mapX(s.targetCrop.right))
        val right = maxOf(mapX(s.targetCrop.left), mapX(s.targetCrop.right))
        val top = mapY(s.targetCrop.top)
        val bottom = mapY(s.targetCrop.bottom)
        rect.set(left, top, right, bottom)
        path.rewind()
        path.fillType = Path.FillType.EVEN_ODD
        path.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        path.addRoundRect(rect, dp(10f), dp(10f), Path.Direction.CCW)
        canvas.drawPath(path, dimPaint)
        boxPaint.color = Color.argb(235, 255, 255, 255)
        canvas.drawRoundRect(rect, dp(10f), dp(10f), boxPaint)
    }

    private fun drawHorizon(canvas: Canvas, rollDegrees: Float) {
        val cx = width / 2f
        val cy = height / 2f
        val len = min(width, height) * 0.34f
        val tick = min(width, height) * 0.06f
        val gap = min(width, height) * 0.04f
        val color = if (abs(rollDegrees) < 1f) goodColor else Color.argb(220, 255, 255, 255)
        linePaint.color = Color.argb(110, 255, 255, 255)
        canvas.drawLine(cx - len / 2f - gap - tick, cy, cx - len / 2f - gap, cy, linePaint)
        canvas.drawLine(cx + len / 2f + gap, cy, cx + len / 2f + gap + tick, cy, linePaint)
        linePaint.color = color
        canvas.save()
        canvas.rotate(-rollDegrees, cx, cy)
        canvas.drawLine(cx - len / 2f, cy, cx + len / 2f, cy, linePaint)
        canvas.restore()
        anglePaint.color = color
        val sign = if (rollDegrees >= 0f) "+" else "−"
        canvas.drawText("%s%.1f°".format(sign, abs(rollDegrees)), cx, cy - dp(18f), anglePaint)
    }

    private fun drawScore(canvas: Canvas, total: Int, good: Boolean) {
        val label = context.getString(R.string.coach_score, total)
        val textWidth = scorePaint.measureText(label)
        val padH = dp(12f)
        val padV = dp(7f)
        val pillW = textWidth + padH * 2
        val pillH = dp(13f) + padV * 2
        val left = width - pillW - dp(14f)
        val top = dp(84f)
        rect.set(left, top, left + pillW, top + pillH)
        canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, pillPaint)
        scorePaint.color = if (good) goodColor else accent
        canvas.drawText(label, rect.centerX(), rect.centerY() - (scorePaint.descent() + scorePaint.ascent()) / 2f, scorePaint)
    }

    private fun drawTip(canvas: Canvas, text: String, positive: Boolean, slot: Int) {
        val maxWidth = width - dp(40f)
        var size = dp(14f)
        textPaint.textSize = size
        while (textPaint.measureText(text) > maxWidth - dp(28f) && size > dp(11f)) {
            size -= dp(0.5f)
            textPaint.textSize = size
        }
        val textWidth = textPaint.measureText(text)
        val padH = dp(14f)
        val padV = dp(9f)
        val pillW = textWidth + padH * 2
        val pillH = size + padV * 2
        val left = (width - pillW) / 2f
        val top = height - dp(64f) - pillH - slot * (pillH + dp(8f))
        rect.set(left, top, left + pillW, top + pillH)
        canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, pillPaint)
        textPaint.color = if (positive) goodColor else Color.WHITE
        canvas.drawText(text, rect.centerX(), rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)
    }

    private fun drawSecondaryTip(canvas: Canvas, text: String, slot: Int) {
        val maxWidth = width - dp(56f)
        var size = dp(12f)
        subTextPaint.textSize = size
        while (subTextPaint.measureText(text) > maxWidth - dp(24f) && size > dp(10f)) {
            size -= dp(0.5f)
            subTextPaint.textSize = size
        }
        val textWidth = subTextPaint.measureText(text)
        val padH = dp(12f)
        val padV = dp(7f)
        val pillW = textWidth + padH * 2
        val pillH = size + padV * 2
        val left = (width - pillW) / 2f
        val bottomTipHeight = dp(14f) + dp(9f) * 2
        val baseTop = height - dp(64f) - bottomTipHeight - dp(8f)
        val top = if (slot > 0) baseTop - pillH else height - dp(64f) - pillH
        rect.set(left, top, left + pillW, top + pillH)
        canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, pillPaint)
        subTextPaint.color = Color.argb(235, 255, 255, 255)
        canvas.drawText(text, rect.centerX(), rect.centerY() - (subTextPaint.descent() + subTextPaint.ascent()) / 2f, subTextPaint)
    }

    private fun tipFor(suggestion: Suggestion?): String? = when (suggestion) {
        is Suggestion.MoveSubject -> {
            val dx = suggestion.to.x - suggestion.from.x
            val dy = suggestion.to.y - suggestion.from.y
            val state = uiState
            val horizontal = state != null && abs(dx) > state.sourceWidth * 0.06f
            val vertical = state != null && abs(dy) > state.sourceHeight * 0.06f
            val left = dx < 0f
            val up = dy < 0f
            when {
                horizontal && vertical && left && up -> context.getString(R.string.coach_tip_move_up_left)
                horizontal && vertical && !left && up -> context.getString(R.string.coach_tip_move_up_right)
                horizontal && vertical && left && !up -> context.getString(R.string.coach_tip_move_down_left)
                horizontal && vertical && !left && !up -> context.getString(R.string.coach_tip_move_down_right)
                horizontal && left -> context.getString(R.string.coach_tip_move_left)
                horizontal -> context.getString(R.string.coach_tip_move_right)
                up -> context.getString(R.string.coach_tip_move_up)
                else -> context.getString(R.string.coach_tip_move_down)
            }
        }
        is Suggestion.LevelHorizon -> context.getString(R.string.coach_tip_level, abs(suggestion.rollDegrees))
        is Suggestion.ZoomTo -> context.getString(R.string.coach_tip_zoom, suggestion.ratio)
        is Suggestion.PortraitFraming -> context.getString(
            when (suggestion.issue) {
                PortraitIssue.TOO_MUCH_HEADROOM -> R.string.coach_tip_headroom_much
                PortraitIssue.HEAD_AT_EDGE -> R.string.coach_tip_headroom_little
                PortraitIssue.CUT_AT_KNEES -> R.string.coach_tip_cut_knees
                PortraitIssue.CUT_AT_FEET -> R.string.coach_tip_cut_feet
            },
        )
        is Suggestion.Lighting -> context.getString(
            when (suggestion.issue) {
                LightIssue.TOO_DARK -> R.string.coach_tip_dark
                LightIssue.TOO_BRIGHT -> R.string.coach_tip_bright
                LightIssue.BACKLIT -> R.string.coach_tip_backlit
            },
        )
        is Suggestion.TooTight -> context.getString(R.string.coach_tip_too_tight)
        is Suggestion.WellComposed -> context.getString(R.string.coach_tip_well)
        is Suggestion.MatchSubject -> context.getString(R.string.coach_match_tip_subject)
        is Suggestion.MatchSize -> context.getString(
            if (suggestion.closer) R.string.coach_match_tip_closer else R.string.coach_match_tip_farther,
        )
        is Suggestion.MatchPlace -> {
            val dx = suggestion.to.x - suggestion.from.x
            val dy = suggestion.to.y - suggestion.from.y
            val state = uiState
            val horizontal = state != null && abs(dx) > state.sourceWidth * 0.06f
            val vertical = state != null && abs(dy) > state.sourceHeight * 0.06f
            val left = dx < 0f
            val up = dy < 0f
            when {
                horizontal && vertical && left && up -> context.getString(R.string.coach_tip_move_up_left)
                horizontal && vertical && !left && up -> context.getString(R.string.coach_tip_move_up_right)
                horizontal && vertical && left && !up -> context.getString(R.string.coach_tip_move_down_left)
                horizontal && vertical && !left && !up -> context.getString(R.string.coach_tip_move_down_right)
                horizontal && left -> context.getString(R.string.coach_tip_move_left)
                horizontal -> context.getString(R.string.coach_tip_move_right)
                up -> context.getString(R.string.coach_tip_move_up)
                else -> context.getString(R.string.coach_tip_move_down)
            }
        }
        is Suggestion.MatchLight -> context.getString(
            if (suggestion.evStops > 0f) R.string.coach_match_tip_light_brighter else R.string.coach_match_tip_light_darker,
            abs(suggestion.evStops),
        )
        else -> null
    }
}
