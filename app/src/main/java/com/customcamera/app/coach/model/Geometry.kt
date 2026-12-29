package com.customcamera.app.coach.model

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Plain-JVM geometry types used by the analysis code in place of android.graphics. */
data class Pt(val x: Float, val y: Float) {
    fun distanceTo(other: Pt): Float {
        val dx = x - other.x
        val dy = y - other.y
        return sqrt(dx * dx + dy * dy)
    }
}

data class ViewSize(val width: Float, val height: Float) {
    val area: Float get() = width * height
    val diagonal: Float get() = sqrt(width * width + height * height)
    val center: Pt get() = Pt(width / 2f, height / 2f)

    val isEmpty: Boolean get() = width <= 0f || height <= 0f

    /** The four rule-of-thirds intersection ("power") points. */
    fun powerPoints(): List<Pt> = listOf(
        Pt(width / 3f, height / 3f),
        Pt(2f * width / 3f, height / 3f),
        Pt(width / 3f, 2f * height / 3f),
        Pt(2f * width / 3f, 2f * height / 3f),
    )
}

data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val area: Float get() = max(0f, width) * max(0f, height)
    val center: Pt get() = Pt((left + right) / 2f, (top + bottom) / 2f)

    operator fun contains(p: Pt): Boolean = p.x in left..right && p.y in top..bottom

    fun iou(other: Box): Float {
        val ix = max(0f, min(right, other.right) - max(left, other.left))
        val iy = max(0f, min(bottom, other.bottom) - max(top, other.top))
        val inter = ix * iy
        val union = area + other.area - inter
        return if (union <= 0f) 0f else inter / union
    }

    fun offsetBy(dx: Float, dy: Float): Box = Box(left + dx, top + dy, right + dx, bottom + dy)

    companion object {
        fun fromCenter(center: Pt, width: Float, height: Float): Box = Box(
            left = center.x - width / 2f,
            top = center.y - height / 2f,
            right = center.x + width / 2f,
            bottom = center.y + height / 2f,
        )
    }
}

