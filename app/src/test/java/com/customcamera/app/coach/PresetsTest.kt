package com.customcamera.app.coach

import com.customcamera.app.coach.cloud.CloudPresets
import com.customcamera.app.coach.match.ReferencePresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetsTest {

    @Test
    fun `reference presets are unique and normalized`() {
        val all = ReferencePresets.all
        assertTrue(all.size >= 6)
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(all.size, all.map { it.asset }.toSet().size)
        for (preset in all) {
            assertTrue(preset.asset.startsWith("presets/") && preset.asset.endsWith(".jpg"))
            val box = preset.fallbackSubject
            assertTrue("${preset.id} left", box.left in 0f..1f)
            assertTrue("${preset.id} top", box.top in 0f..1f)
            assertTrue("${preset.id} right", box.right > box.left && box.right <= 1f)
            assertTrue("${preset.id} bottom", box.bottom > box.top && box.bottom <= 1f)
            assertNotNull(ReferencePresets.byId(preset.id))
        }
        assertNull(ReferencePresets.byId("missing"))
    }

    @Test
    fun `cloud presets are complete and current`() {
        val all = CloudPresets.all
        assertTrue(all.size >= 6)
        assertEquals(all.size, all.map { it.id }.toSet().size)
        for (preset in all) {
            assertTrue(preset.baseUrl.startsWith("https://"))
            assertTrue(preset.model.isNotBlank())
            assertTrue(preset.vision)
            assertNotNull(CloudPresets.byId(preset.id))
        }
        assertEquals("qwen3-vl-plus", CloudPresets.byId("qwen")?.model)
        assertEquals("deepseek-flash", CloudPresets.byId("deepseek")?.model)
        assertNull(CloudPresets.byId("custom"))
    }
}
