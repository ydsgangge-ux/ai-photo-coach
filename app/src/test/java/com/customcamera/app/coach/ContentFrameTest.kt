package com.customcamera.app.coach

import com.customcamera.app.coach.model.ContentFrame
import com.customcamera.app.coach.model.Pt
import com.customcamera.app.coach.model.Suggestion
import com.customcamera.app.coach.model.ViewSize
import com.customcamera.app.coach.rules.MoveSubjectRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentFrameTest {

    private val phone = ViewSize(1440f, 3200f)

    @Test
    fun fit_excludesTheBlackBars() {
        val c = ContentFrame.visible(phone, aspect = 3f / 4f, fit = true)
        assertEquals(0f, c.left, 0.01f)
        assertEquals(1440f, c.right, 0.01f)
        assertEquals(640f, c.top, 0.01f)
        assertEquals(2560f, c.bottom, 0.01f)
    }

    @Test
    fun fit_landscapeHasSideBars() {
        val c = ContentFrame.visible(ViewSize(3200f, 1440f), aspect = 4f / 3f, fit = true)
        assertEquals(1920f, c.width, 0.01f)
        assertEquals(1440f, c.height, 0.01f)
    }

    @Test
    fun fill_isTheWholeView() {
        val c = ContentFrame.visible(phone, aspect = 3f / 4f, fit = false)
        assertEquals(1440f, c.width, 0f)
        assertEquals(3200f, c.height, 0f)
    }

    @Test
    fun rulesJudgeThePhoto_notTheBlackBars() {
        // Regression: in FIT mode, thirds belong to the photo, not the screen.
        val content = ContentFrame.visible(phone, aspect = 3f / 4f, fit = true)
        val onPhotoThird = Pt(480f, 640f + 640f)
        val f = facts(
            subject = subjectAt(onPhotoThird.x, onPhotoThird.y, 300f), view = phone,
        )
        assertNull(MoveSubjectRule().evaluate(ContentFrame.relativeTo(content, f)))

        val off = facts(subject = subjectAt(720f, 1600f, 300f), view = phone)
        val move = MoveSubjectRule().evaluate(ContentFrame.relativeTo(content, off))!!
            .offsetBy(content.left, content.top) as Suggestion.MoveSubject
        assertEquals(1600f, move.from.y, 0.01f)
        assertTrue(move.to.y == 1280f || move.to.y == 1920f)
    }

    @Test
    fun mappingRoundTrips() {
        val c = ContentFrame.visible(phone, aspect = 3f / 4f, fit = true)
        val p = ContentFrame.toView(Pt(0.5f, 0.25f), c)
        assertEquals(720f, p.x, 0.01f)
        assertEquals(640f + 480f, p.y, 0.01f)
        val back = ContentFrame.toNormalized(p, c)
        assertEquals(0.5f, back.x, 1e-4f)
        assertEquals(0.25f, back.y, 1e-4f)
    }
}
