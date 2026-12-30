package com.customcamera.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.customcamera.app.R
import com.customcamera.app.core.ZoomMath
import kotlin.math.ln
import kotlin.math.pow

/**
 * Horizontal zoom wheel with continuous (stepless) control. Ticks scroll under a fixed
 * centre marker; dragging left/right changes the zoom ratio on a logarithmic scale so
 * 0.6x→1x feels the same as 1x→2x. Preset chips stay available below it.
 */
class ZoomWheelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var onZoomChanged: ((Float) -> Unit)? = null
    var onZoomFinished: ((Float) -> Unit)? = null

    private var minZoom = 0.5f
    private var maxZoom = 10f
    private var currentZoom = 1f
    private var dragging = false
    private var downX = 0f
    private var downT = 0f

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density
    private val accent = ContextCompat.getColor(context, R.color.accent)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(165, 0, 0, 0)
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(190, 255, 255, 255)
    }
    private val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(240, 255, 255, 255)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(9f)
        color = Color.argb(220, 255, 255, 255)
        textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(12f)
        color = accent
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        strokeCap = Paint.Cap.ROUND
        color = accent
    }
    private val rect = RectF()

    private val majorValues = floatArrayOf(0.5f, 0.6f, 0.8f, 1f, 1.5f, 2f, 3f, 5f, 10f)

    init {
        isClickable = true
        contentDescription = context.getString(R.string.cd_zoom_wheel)
    }

    fun setRange(min: Float, max: Float) {
        if (min <= 0f || max <= min) return
        if (min == minZoom && max == maxZoom) return
        minZoom = min
        maxZoom = max
        currentZoom = currentZoom.coerceIn(minZoom, maxZoom)
        invalidate()
    }

    /** Syncs from the camera state; ignored while the user is dragging. */
    fun setZoom(ratio: Float) {
        val clamped = ratio.coerceIn(minZoom, maxZoom)
        if (dragging || clamped == currentZoom) return
        currentZoom = clamped
        invalidate()
    }

    private fun tOf(zoom: Float): Float {
        val span = ln(maxZoom / minZoom)
        if (span <= 0f) return 0f
        return (ln(zoom.coerceIn(minZoom, maxZoom) / minZoom) / span).coerceIn(0f, 1f)
    }

    private fun zoomOf(t: Float): Float {
        val span = ln(maxZoom / minZoom)
        if (span <= 0f) return minZoom
        return (minZoom * (maxZoom / minZoom).pow(t.coerceIn(0f, 1f))).coerceIn(minZoom, maxZoom)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, h / 2f, h / 2f, bgPaint)

        val cx = w / 2f
        val currentT = tOf(currentZoom)
        val pixelsPerT = w
        val baseY = dp(31f)
        val topY = dp(22f)
        val labelY = dp(45f)

        // Minor ticks across the whole log range.
        tickPaint.strokeWidth = dp(1f)
        val minorCount = 44
        for (i in 0..minorCount) {
            val t = i / minorCount.toFloat()
            val x = cx + (t - currentT) * pixelsPerT
            if (x < dp(6f) || x > w - dp(6f)) continue
            val isMajor = majorValues.any { abs(tOf(it) - t) < 0.006f }
            if (isMajor) continue
            canvas.drawLine(x, baseY - dp(4f), x, baseY, tickPaint)
        }

        // Major ticks with labels.
        majorTickPaint.strokeWidth = dp(1.6f)
        for (value in majorValues) {
            if (value < minZoom - 0.001f || value > maxZoom + 0.001f) continue
            val x = cx + (tOf(value) - currentT) * pixelsPerT
            if (x < dp(12f) || x > w - dp(12f)) continue
            canvas.drawLine(x, topY, x, baseY, majorTickPaint)
            canvas.drawText(ZoomMath.format(value), x, labelY, labelPaint)
        }

        // Fixed centre marker and current value.
        canvas.drawLine(cx, dp(6f), cx, baseY, markerPaint)
        canvas.drawText(ZoomMath.format(currentZoom), cx, dp(17f), valuePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = true
                downX = event.x
                downT = tOf(currentZoom)
                parent?.requestDisallowInterceptTouchEvent(true)
                isPressed = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                val delta = (event.x - downX) / width.coerceAtLeast(1)
                val next = zoomOf(downT + delta)
                if (next != currentZoom) {
                    currentZoom = next
                    invalidate()
                    onZoomChanged?.invoke(next)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return false
                dragging = false
                isPressed = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                onZoomFinished?.invoke(currentZoom)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun abs(v: Float) = kotlin.math.abs(v)
}
