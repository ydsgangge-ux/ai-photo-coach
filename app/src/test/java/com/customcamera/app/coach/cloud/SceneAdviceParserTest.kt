package com.customcamera.app.coach.cloud

import com.customcamera.app.coach.ai.CameraMove
import com.customcamera.app.coach.steps.StepCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneAdviceParserTest {

    @Test
    fun `parses advice ideas and moves`() {
        val json = """
            {"scene":"night street","advice":"Lower the phone and include the reflections",
             "why":"reflections add depth","camera_move":"aim_down","ev":-0.7,"filter":"nightcity",
             "ideas":[{"title":"Neon symmetry","why":"lead lines","look":"lofi",
               "steps":[{"do":"Level the horizon","check":"level"},
                        {"do":"Put the sign on the left third","check":"left_third"},
                        {"do":"Tap to expose for the lights","check":"none"}]}]}
        """.trimIndent()
        val advice = SceneAdviceParser.parse(json)!!
        assertEquals("Lower the phone and include the reflections", advice.advice)
        assertEquals(CameraMove.AIM_DOWN, advice.move)
        assertEquals(-0.7f, advice.evStops!!, 0.001f)
        assertEquals("nightcity", advice.filterId)
        assertEquals(1, advice.ideas.size)
        val idea = advice.ideas[0]
        assertEquals("Neon symmetry", idea.title)
        assertEquals("lofi", idea.lookId)
        assertEquals(3, idea.steps.size)
        assertEquals(StepCheck.LEVEL, idea.steps[0].check)
        assertEquals(StepCheck.LEFT_THIRD, idea.steps[1].check)
        assertEquals(StepCheck.NONE, idea.steps[2].check)
    }

    @Test
    fun `strips thinking blocks and code fences`() {
        val text = """
            <think>Let me look at the image...</think>
            ```json
            {"advice":"Step closer","camera_move":"closer"}
            ```
        """.trimIndent()
        val advice = SceneAdviceParser.parse(text)!!
        assertEquals("Step closer", advice.advice)
        assertEquals(CameraMove.CLOSER, advice.move)
        assertNull(advice.evStops)
    }

    @Test
    fun `skips prose and template braces before the real json`() {
        val text = """
            We need to provide one JSON object for the camera coach.
            Example format: {}
            Now the answer:
            {"scene":"room","advice":"Step back a little","ideas":[{"title":"Wider","steps":[{"do":"Move back","check":"farther"}]}]}
        """.trimIndent()
        val advice = SceneAdviceParser.parse(text)!!
        assertEquals("Step back a little", advice.advice)
        assertEquals("room", advice.scene)
        assertEquals(1, advice.ideas.size)
        assertEquals(StepCheck.FARTHER, advice.ideas[0].steps[0].check)
    }

    @Test
    fun `strips an unclosed thinking block`() {
        assertEquals("hello", SceneAdviceParser.stripThinking("hello <think>unfinished reasoning").trim())
        assertEquals("ok", SceneAdviceParser.stripThinking("<think>x</think>ok").trim())
    }

    @Test
    fun `unknown filter is dropped and invalid check becomes none`() {
        val json = """{"advice":"Try this","filter":"nonexistent","ideas":[{"title":"A","steps":[{"do":"Move","check":"teleport"}]}]}"""
        val advice = SceneAdviceParser.parse(json)!!
        assertNull(advice.filterId)
        assertEquals(StepCheck.NONE, advice.ideas[0].steps[0].check)
    }

    @Test
    fun `returns null for garbage or empty answer`() {
        assertNull(SceneAdviceParser.parse("I cannot help with that"))
        assertNull(SceneAdviceParser.parse("{}"))
    }

    @Test
    fun `closes a truncated json answer`() {
        val truncated = """{"advice":"Move closer","ideas":[{"title":"Tight","steps":[{"do":"Step in","check":"closer"}"""
        val advice = SceneAdviceParser.parse(truncated)
        assertNotNull(advice)
        assertEquals("Move closer", advice!!.advice)
    }

    @Test
    fun `camera move parser handles phrases and refusals`() {
        assertEquals(CameraMove.AIM_UP, CameraMove.fromId("Aim up a bit"))
        assertEquals(CameraMove.STEP_LEFT, CameraMove.fromId("step_left"))
        assertEquals(CameraMove.BACK, CameraMove.fromId("farther"))
        assertNull(CameraMove.fromId("none"))
        assertNull(CameraMove.fromId("do not move"))
        assertEquals(setOf(CameraMove.AIM_DOWN, CameraMove.CLOSER), CameraMove.allIn("aim slightly down and move closer"))
        assertTrue(CameraMove.CLOSER.changesDistance)
        assertTrue(!CameraMove.AIM_LEFT.changesDistance)
    }
}
