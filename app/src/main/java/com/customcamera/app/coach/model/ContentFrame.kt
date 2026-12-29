package com.customcamera.app.coach.model

/** Where the camera image sits inside the preview view, without letterbox bars. */
object ContentFrame {

    /**
     * The part of the view covered by camera image, in view px.
     *
     * @param aspect width / height of the camera image as displayed.
     * @param fit true when the preview letterboxes, false when it crops to cover.
     */
    fun visible(view: ViewSize, aspect: Float, fit: Boolean): Box {
        val full = Box(0f, 0f, view.width, view.height)
        if (!fit || view.isEmpty || aspect <= 0f) return full
        return if (aspect < view.width / view.height) {
            Box.fromCenter(view.center, view.height * aspect, view.height)
        } else {
            Box.fromCenter(view.center, view.width, view.width / aspect)
        }
    }

    /** The whole camera image in view px, including parts cut off by cropping or [zoom]. */
    fun whole(view: ViewSize, aspect: Float, fit: Boolean, zoom: Float): Box {
        val byHeight = (aspect < view.width / view.height) == fit
        val height = if (byHeight) view.height else view.width / aspect
        return Box.fromCenter(view.center, height * aspect * zoom, height * zoom)
    }

    /**
     * [facts] relative to [content], so rules judge the photo and not its black bars. Shift the
     * resulting suggestion back with [Suggestion.offsetBy].
     */
    fun relativeTo(content: Box, facts: FrameFacts): FrameFacts = facts.copy(
        viewSize = ViewSize(content.width, content.height),
        subject = facts.subject?.let {
            it.copy(box = it.box.offsetBy(-content.left, -content.top))
        },
        pose = facts.pose?.offsetBy(-content.left, -content.top),
    )

    /** A point given as 0..1 fractions of [content], in view px. */
    fun toView(normalized: Pt, content: Box): Pt = Pt(
        content.left + normalized.x * content.width,
        content.top + normalized.y * content.height,
    )

    /** A view-px box as fractions of [content], cut to the image. */
    fun toNormalized(box: Box, content: Box): Box {
        val a = toNormalized(Pt(box.left, box.top), content)
        val b = toNormalized(Pt(box.right, box.bottom), content)
        return Box(
            a.x.coerceIn(0f, 1f), a.y.coerceIn(0f, 1f),
            b.x.coerceIn(0f, 1f), b.y.coerceIn(0f, 1f),
        )
    }

    /** A view-px point as fractions of [content] (outside 0..1 = off image). */
    fun toNormalized(p: Pt, content: Box): Pt = Pt(
        (p.x - content.left) / content.width.coerceAtLeast(1f),
        (p.y - content.top) / content.height.coerceAtLeast(1f),
    )
}

