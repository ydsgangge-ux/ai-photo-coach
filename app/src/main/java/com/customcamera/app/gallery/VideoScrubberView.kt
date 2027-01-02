package com.customcamera.app.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import com.customcamera.app.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Editing-style video timeline: a filmstrip of thumbnails with a draggable playhead.
 *
 * At 1x the whole clip fits the track and touches map directly to a position. When
 * zoomed in (pinch or the +/- buttons) the timeline scrolls under a centered playhead,
 * like a desktop editor; dragging the filmstrip left advances in time.
 */
class VideoScrubberView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var onScrubStart: (() -> Unit)? = null
    var onScrub: ((Float) -> Unit)? = null
    var onScrubEnd: ((Float) -> Unit)? = null
    var onZoomChanged: ((Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val trackHeight = 52f * density
    private val sidePad = 12f * density
    private val corner = 10f * density
    private val trackRect = RectF()
    private val clipPath = Path()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.surface_container_high)
    }
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(46, 255, 255, 255)
        strokeWidth = 1f * density
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dimPaint = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.argb(52, 255, 255, 255)
    }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 2.5f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        setShadowLayer(3f * density, 0f, 1f * density, 0x66000000)
    }
    private val handleCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent)
    }

    private var thumbnails: List<Bitmap> = emptyList()
    private var srcRect = Rect()
    private var dstRect = RectF()

    var progress: Float = 0f
        private set
    var zoom: Float = 1f
        private set
    var isDragging: Boolean = false
        private set

    private var scrubbing = false
    private var pinching = false
    private var hadMultiTouch = false
    private var moved = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downProgress = 0f

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                pinching = true
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                setZoom(zoom * detector.scaleFactor)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                pinching = false
            }
        },
    )

    init {
        isFocusable = true
        isClickable = true
        contentDescription = context.getString(R.string.viewer_video_timeline)
    }

    fun setProgress(fraction: Float) {
        if (scrubbing) return
        val clamped = fraction.coerceIn(0f, 1f)
        if (clamped == progress) return
        progress = clamped
        invalidate()
    }

    fun setThumbnails(frames: List<Bitmap>) {
        if (frames === thumbnails) return
        val old = thumbnails
        thumbnails = frames
        old.forEach { if (!it.isRecycled && it !in frames) it.recycle() }
        invalidate()
    }

    fun setZoom(value: Float) {
        val clamped = value.coerceIn(1f, MAX_ZOOM)
        if (clamped == zoom) return
        zoom = clamped
        onZoomChanged?.invoke(zoom)
        invalidate()
    }

    fun zoomIn() {
        setZoom(ZOOM_STEPS.firstOrNull { it > zoom + 0.01f } ?: MAX_ZOOM)
    }

    fun zoomOut() {
        setZoom(ZOOM_STEPS.lastOrNull { it < zoom - 0.01f } ?: 1f)
    }

    fun resetZoom() = setZoom(1f)

    fun reset() {
        recycleThumbnails()
        parent?.requestDisallowInterceptTouchEvent(false)
        progress = 0f
        zoom = 1f
        isDragging = false
        scrubbing = false
        pinching = false
        hadMultiTouch = false
        moved = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
        invalidate()
    }

    private fun recycleThumbnails() {
        val old = thumbnails
        thumbnails = emptyList()
        old.forEach { if (!it.isRecycled) it.recycle() }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        recycleThumbnails()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val top = (h - trackHeight) / 2f
        trackRect.set(sidePad, top, w - sidePad, top + trackHeight)
        clipPath.reset()
        clipPath.addRoundRect(trackRect, corner, corner, Path.Direction.CW)
    }

    private fun contentWidth(): Float = trackRect.width() * zoom

    private fun contentOriginX(): Float {
        if (zoom <= 1.001f) return trackRect.left
        // Zoomed-in editor mode: the playhead stays centered and the filmstrip
        // scrolls underneath it, with blank track before/after the clip at the ends.
        return trackRect.centerX() - progress * contentWidth()
    }

    private fun playheadX(): Float = contentOriginX() + progress * contentWidth()

    private fun progressForTrackX(x: Float): Float {
        if (trackRect.width() <= 0f) return 0f
        return ((x - trackRect.left) / trackRect.width()).coerceIn(0f, 1f)
    }

    private fun progressForContentX(x: Float): Float {
        val cw = contentWidth()
        if (cw <= 0f) return 0f
        return ((x - contentOriginX()) / cw).coerceIn(0f, 1f)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (trackRect.width() <= 0f) return super.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                activePointerId = event.getPointerId(0)
                downX = event.x
                downProgress = progress
                moved = false
                hadMultiTouch = false
                pinching = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                hadMultiTouch = true
                pinching = true
                if (scrubbing) finishScrub()
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (hadMultiTouch || pinching || scaleDetector.isInProgress) return true
                val index = event.findPointerIndex(activePointerId)
                if (index < 0) return true
                val x = event.getX(index)
                if (!scrubbing) {
                    if (abs(x - downX) <= touchSlop) return true
                    downX = x
                    downProgress = progress
                    moved = true
                    beginScrub()
                }
                val dx = x - downX
                val next = if (zoom <= 1.001f) {
                    progressForTrackX(x)
                } else {
                    (downProgress - dx / contentWidth()).coerceIn(0f, 1f)
                }
                if (next != progress) {
                    progress = next
                    onScrub?.invoke(progress)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (hadMultiTouch || pinching) {
                    if (scrubbing) finishScrub()
                    resetTouchState()
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                if (scrubbing) {
                    finishScrub()
                } else if (!moved) {
                    val index = event.findPointerIndex(activePointerId)
                    val x = if (index >= 0) event.getX(index) else event.x
                    progress = progressForContentX(x)
                    onScrubStart?.invoke()
                    onScrub?.invoke(progress)
                    onScrubEnd?.invoke(progress)
                    performClick()
                    invalidate()
                }
                resetTouchState()
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> {
                if (scrubbing) finishScrub()
                resetTouchState()
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_POINTER_UP -> Unit
        }
        return true
    }

    private fun beginScrub() {
        scrubbing = true
        isDragging = true
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onScrubStart?.invoke()
    }

    private fun finishScrub() {
        if (!scrubbing) return
        scrubbing = false
        isDragging = false
        onScrubEnd?.invoke(progress)
    }

    private fun resetTouchState() {
        moved = false
        hadMultiTouch = false
        pinching = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (trackRect.width() <= 0f) return
        val originX = contentOriginX()
        val cw = contentWidth()
        val headX = playheadX()

        canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(trackRect, trackPaint)
        if (thumbnails.isEmpty()) {
            val ticks = (12 * zoom).roundToInt().coerceAtLeast(2)
            for (i in 1 until ticks) {
                val x = originX + cw * i / ticks
                if (x <= trackRect.left || x >= trackRect.right) continue
                canvas.drawLine(x, trackRect.top + 12f * density, x, trackRect.bottom - 12f * density, placeholderPaint)
            }
        } else {
            val count = thumbnails.size
            val cellW = cw / count
            for (i in 0 until count) {
                val x0 = originX + i * cellW
                val x1 = originX + (i + 1) * cellW
                if (x1 <= trackRect.left || x0 >= trackRect.right) continue
                val bmp = thumbnails[i]
                if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) continue
                val cellAspect = cellW / trackRect.height()
                val bmpAspect = bmp.width.toFloat() / bmp.height
                if (bmpAspect > cellAspect) {
                    val cropW = (bmp.height * cellAspect).toInt().coerceAtLeast(1)
                    val left = ((bmp.width - cropW) / 2).coerceAtLeast(0)
                    srcRect.set(left, 0, left + cropW, bmp.height)
                } else {
                    val cropH = (bmp.width / cellAspect).toInt().coerceAtLeast(1)
                    val top = ((bmp.height - cropH) / 2).coerceAtLeast(0)
                    srcRect.set(0, top, bmp.width, top + cropH)
                }
                dstRect.set(x0, trackRect.top, x1 + 1f, trackRect.bottom)
                canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint)
            }
        }
        if (progress < 1f) {
            canvas.drawRect(headX, trackRect.top, trackRect.right, trackRect.bottom, dimPaint)
        }
        canvas.restore()

        canvas.drawRoundRect(trackRect, corner, corner, borderPaint)

        val top = trackRect.top - 5f * density
        val bottom = trackRect.bottom + 5f * density
        canvas.drawLine(headX, top, headX, bottom, playheadPaint)

        val cy = trackRect.centerY()
        val radius = 8.5f * density
        canvas.drawCircle(headX, cy, radius, handlePaint)
        canvas.drawCircle(headX, cy, radius * 0.42f, handleCorePaint)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = android.widget.SeekBar::class.java.name
        val value = (progress * 1000).toInt()
        @Suppress("DEPRECATION")
        val range = AccessibilityNodeInfo.RangeInfo.obtain(
            AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,
            0f,
            1000f,
            value.toFloat(),
        )
        info.rangeInfo = range
        if (progress < 1f) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (progress > 0f) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { accessibilityStep(0.05f); true }
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { accessibilityStep(-0.05f); true }
        else -> super.performAccessibilityAction(action, arguments)
    }

    private fun accessibilityStep(delta: Float) {
        if (scrubbing) return
        val next = (progress + delta).coerceIn(0f, 1f)
        progress = next
        onScrubStart?.invoke()
        onScrub?.invoke(progress)
        onScrubEnd?.invoke(progress)
        invalidate()
    }

    companion object {
        private const val MAX_ZOOM = 12f
        private val ZOOM_STEPS = floatArrayOf(1f, 2f, 4f, 8f, 12f)
    }
}
