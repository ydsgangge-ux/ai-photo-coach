package com.customcamera.app.camera

import com.customcamera.app.core.LensMath.LensCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LensDiscoveryTest {

    /** 6.4 x 4.8 mm sensor (8 mm diagonal): equivalent = focal * 5.4083. */
    private fun probe(
        focal: Float,
        sensorW: Float = 6.4f,
        sensorH: Float = 4.8f,
        front: Boolean = false,
        multi: Boolean = false,
        physicalIds: List<String> = emptyList(),
        minFocus: Float? = null,
        pixels: Long? = 12_000_000L,
        manual: Boolean = true,
    ) = CameraProbe(
        isFront = front,
        focalLengthsMm = listOf(focal),
        sensorWidthMm = sensorW,
        sensorHeightMm = sensorH,
        minimumFocusDistance = minFocus,
        sensorPixelCount = pixels,
        manualSensorSupported = manual,
        isLogicalMultiCamera = multi,
        physicalCameraIds = physicalIds,
    )

    @Test
    fun `standalone cameras are discovered as independent lenses`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 34,
            cameraManagerIds = listOf("0", "1"),
            cameraXIds = setOf("0", "1"),
            probes = mapOf(
                "0" to probe(4.4f),
                "1" to probe(4.8f, sensorW = 5.0f, sensorH = 3.75f, front = true),
            ),
        )
        val back = inv.lenses.first { it.key == "0" }
        assertEquals("0", back.standaloneCameraId)
        assertEquals("0", back.logicalCameraId)
        assertNull(back.physicalCameraId)
        assertFalse(back.isPhysicalLens)
        assertTrue(back.selectable)
        assertEquals(LensCategory.MAIN, back.category)
        assertEquals(24, back.equivalentFocalMm)
        assertTrue(back.manualSensorSupported)
        val front = inv.lenses.first { it.key == "1" }
        assertTrue(front.isFront)
        assertEquals(LensCategory.FRONT, front.category)
        assertNull(front.opticalZoom)
        assertEquals(listOf("0", "1"), inv.cameraManagerIds)
        assertEquals(listOf("0", "1"), inv.cameraXIds)
        assertEquals(2, inv.logicalCameras.size)
    }

    @Test
    fun `hidden camera candidates skip public ids and stay numeric`() {
        val candidates = HiddenCameraSupport.candidateIds(setOf("0", "1"), minId = 2, maxId = 5)
        assertEquals(listOf("2", "3", "4", "5"), candidates)
        assertTrue(HiddenCameraSupport.candidateIds(setOf("0", "2"), minId = 2, maxId = 4) == listOf("3", "4"))
    }

    @Test
    fun `hidden standalone camera id only exposed by CameraX is classified as a real lens`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 35,
            cameraManagerIds = listOf("0", "1"),
            cameraXIds = setOf("0", "1", "2"),
            probes = mapOf(
                "0" to probe(9.92f, sensorW = 9.81f, sensorH = 7.35f),
                "1" to probe(3.54f, sensorW = 4.62f, sensorH = 3.47f, front = true),
                "2" to probe(2.0f, sensorW = 6.4f, sensorH = 4.8f),
            ),
        )
        val hidden = inv.lenses.single { it.key == "2" }
        assertEquals("2", hidden.standaloneCameraId)
        assertTrue(hidden.selectable)
        assertEquals(LensCategory.ULTRA_WIDE, hidden.category)
        assertTrue(inv.cameraXIds.contains("2"))
        assertTrue(inv.cameraManagerIds.contains("2").not())
    }

    @Test
    fun `physical ids are discovered even when the multi-camera capability flag is missing`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 35,
            cameraManagerIds = listOf("0"),
            cameraXIds = setOf("0"),
            probes = mapOf("0" to probe(4.4f, multi = false, physicalIds = listOf("0", "2"))),
            physicalProbes = mapOf("2" to probe(2.4f)),
        )
        val physical = inv.lenses.single { it.key == "0#2" }
        assertEquals(listOf("2"), inv.logicalCameras.single { it.cameraId == "0" }.physicalCameraIds)
        assertTrue(physical.selectable)
        assertEquals(LensCategory.ULTRA_WIDE, physical.category)
    }

    @Test
    fun `one logical camera exposes three physical lenses`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 34,
            cameraManagerIds = listOf("0", "1"),
            cameraXIds = setOf("0", "1"),
            probes = mapOf(
                "0" to probe(4.4f, multi = true, physicalIds = listOf("2", "3", "4")),
                "1" to probe(4.8f, sensorW = 5.0f, sensorH = 3.75f, front = true),
            ),
            physicalProbes = mapOf(
                "2" to probe(2.4f),   // 13mm ultra-wide
                "3" to probe(4.4f),   // 24mm main
                "4" to probe(13.3f),  // 72mm telephoto
            ),
        )
        val container = inv.lenses.first { it.key == "0" }
        assertTrue(container.isLogicalContainer)
        assertEquals(listOf("2", "3", "4"), container.physicalCameraIds)
        assertTrue(container.selectable)

        val uw = inv.lenses.first { it.key == "0#2" }
        assertEquals("0", uw.logicalCameraId)
        assertEquals("2", uw.physicalCameraId)
        assertNull(uw.standaloneCameraId)
        assertTrue(uw.isPhysicalLens)
        assertTrue(uw.selectable)
        assertEquals(LensCategory.ULTRA_WIDE, uw.category)
        assertEquals(13, uw.equivalentFocalMm)
        assertEquals(0.54f, uw.opticalZoom!!, 0.01f)

        val main = inv.lenses.first { it.key == "0#3" }
        assertEquals(LensCategory.MAIN, main.category)
        assertEquals(1f, main.opticalZoom!!, 0.001f)

        val tele = inv.lenses.first { it.key == "0#4" }
        assertEquals(LensCategory.TELEPHOTO, tele.category)
        assertEquals(72, tele.equivalentFocalMm)
        assertEquals(3f, tele.opticalZoom!!, 0.01f)
    }

    @Test
    fun `duplicate physical lenses across logical cameras are deduplicated`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 34,
            cameraManagerIds = listOf("0", "2"),
            cameraXIds = setOf("0", "2"),
            probes = mapOf(
                "0" to probe(4.4f, multi = true, physicalIds = listOf("3", "4")),
                "2" to probe(4.4f, multi = true, physicalIds = listOf("3", "4")),
            ),
            physicalProbes = mapOf("3" to probe(2.4f), "4" to probe(13.3f)),
        )
        assertEquals(1, inv.lenses.count { it.physicalCameraId == "3" })
        assertEquals(1, inv.lenses.count { it.physicalCameraId == "4" })
        assertEquals(listOf("0#3", "0#4"), inv.lenses.filter { it.physicalCameraId != null }.map { it.key }.sorted())
    }

    @Test
    fun `standalone camera that is also a physical id is represented once`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 34,
            cameraManagerIds = listOf("0", "2"),
            cameraXIds = setOf("0", "2"),
            probes = mapOf(
                "0" to probe(4.4f, multi = true, physicalIds = listOf("2")),
                "2" to probe(2.4f),
            ),
        )
        val lens = inv.lenses.single { it.equivalentFocalMm == 13 }
        assertEquals("2", lens.key)
        assertEquals("0", lens.logicalCameraId)
        assertEquals("2", lens.standaloneCameraId)
        assertNull(lens.physicalCameraId)
        assertTrue(lens.isPhysicalLens)
        assertTrue(lens.selectable)
        assertEquals(0, inv.lenses.count { it.key.contains("#") })
    }

    @Test
    fun `physical lens without readable metadata is unknown and not selectable`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 34,
            cameraManagerIds = listOf("0"),
            cameraXIds = setOf("0"),
            probes = mapOf("0" to probe(4.4f, multi = true, physicalIds = listOf("2"))),
            physicalProbes = emptyMap(),
        )
        val lens = inv.lenses.single { it.key == "0#2" }
        assertEquals(LensCategory.UNKNOWN, lens.category)
        assertNull(lens.equivalentFocalMm)
        assertNull(lens.focalLengthMm)
        assertNull(lens.opticalZoom)
        assertFalse(lens.selectable)
        assertNotNull(lens.unavailableReason)
    }

    @Test
    fun `physical lens is not selectable when its logical camera is not exposed by CameraX`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 34,
            cameraManagerIds = listOf("0"),
            cameraXIds = emptySet(),
            probes = mapOf("0" to probe(4.4f, multi = true, physicalIds = listOf("2"))),
            physicalProbes = mapOf("2" to probe(2.4f)),
        )
        val lens = inv.lenses.single { it.key == "0#2" }
        assertFalse(lens.selectable)
        assertEquals(13, lens.equivalentFocalMm)
        assertTrue(lens.unavailableReason!!.contains("not exposed by CameraX"))
    }

    @Test
    fun `api 28 physical ids must be standalone to be selectable`() {
        val inList = LensDiscovery.buildInventory(
            apiLevel = 28,
            cameraManagerIds = listOf("0", "2"),
            cameraXIds = setOf("0", "2"),
            probes = mapOf(
                "0" to probe(4.4f, multi = true, physicalIds = listOf("2")),
                "2" to probe(2.4f),
            ),
        )
        val standalone = inList.lenses.single { it.key == "2" }
        assertTrue(standalone.selectable)
        assertTrue(standalone.isPhysicalLens)
        assertEquals("0", standalone.logicalCameraId)
        assertEquals(13, standalone.equivalentFocalMm)

        val notInList = LensDiscovery.buildInventory(
            apiLevel = 28,
            cameraManagerIds = listOf("0"),
            cameraXIds = setOf("0"),
            probes = mapOf("0" to probe(4.4f, multi = true, physicalIds = listOf("2"))),
            physicalProbes = mapOf("2" to probe(2.4f)),
        )
        val hidden = notInList.lenses.single { it.key == "0#2" }
        assertFalse(hidden.selectable)
        assertEquals(LensCategory.UNKNOWN, hidden.category)
        assertNull(hidden.focalLengthMm)
    }

    @Test
    fun `telephoto periscope and macro categories come from real metadata`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 34,
            cameraManagerIds = listOf("0"),
            cameraXIds = setOf("0"),
            probes = mapOf("0" to probe(4.4f, multi = true, physicalIds = listOf("2", "3", "4"))),
            physicalProbes = mapOf(
                "2" to probe(13.3f), // 72mm telephoto
                "3" to probe(22.2f), // 120mm periscope
                "4" to probe(4.8f, sensorW = 3.2f, sensorH = 2.4f, minFocus = 20f, pixels = 2_000_000L),
            ),
        )
        assertEquals(LensCategory.TELEPHOTO, inv.lenses.first { it.key == "0#2" }.category)
        assertEquals(LensCategory.PERISCOPE_TELEPHOTO, inv.lenses.first { it.key == "0#3" }.category)
        assertEquals(LensCategory.MACRO, inv.lenses.first { it.key == "0#4" }.category)
    }

    @Test
    fun `user requested lens and actual bound lens mismatch is detected`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 34,
            cameraManagerIds = listOf("0", "1"),
            cameraXIds = setOf("0", "1"),
            probes = mapOf(
                "0" to probe(4.4f, multi = true, physicalIds = listOf("2", "3")),
                "1" to probe(4.8f, sensorW = 5.0f, sensorH = 3.75f, front = true),
            ),
            physicalProbes = mapOf("2" to probe(2.4f), "3" to probe(13.3f)),
        )
        val requested = LensSelection.Physical("0", "3")
        // Physical bind failed: the owning logical camera was actually bound.
        val actual = LensBinding.resolveDescriptor(inv, LensSelection.Standalone("0"), "0", null)
        assertEquals("0", actual!!.key)
        assertTrue(LensBinding.isMismatch(requested, actual))
        val matched = LensBinding.resolveDescriptor(inv, requested, "0", "3")
        assertEquals("0#3", matched!!.key)
        assertFalse(LensBinding.isMismatch(requested, matched))

        // Physical failure falls back to its logical parent first and never to the front camera.
        val candidates = LensBinding.candidates(requested, inv, facing = false, allowOtherFacing = true)
        assertEquals(requested, candidates[0])
        assertEquals(LensSelection.Standalone("0"), candidates[1])
        assertTrue(candidates.none { it is LensSelection.Default && it.front })
        assertTrue(candidates.none { it is LensSelection.Standalone && it.cameraId == "1" })
        assertFalse(candidates.contains(null))

        // A normal standalone camera may still fall back to the other facing.
        val standalone = LensSelection.Standalone("0")
        val fallback = LensBinding.candidates(standalone, inv, facing = false, allowOtherFacing = true)
        assertTrue(fallback.contains(LensSelection.Default(true)))
    }

    @Test
    fun `physical camera id hidden by CameraX binds through its logical parent`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 34,
            cameraManagerIds = listOf("0", "2"),
            cameraXIds = setOf("0"),
            probes = mapOf(
                "0" to probe(4.4f, multi = true, physicalIds = listOf("2")),
                "2" to probe(2.4f),
            ),
        )
        val lens = inv.lenses.single { it.key == "0#2" }
        assertEquals("0", lens.logicalCameraId)
        assertEquals("2", lens.physicalCameraId)
        assertNull(lens.standaloneCameraId)
        assertTrue(lens.selectable)
        assertEquals(LensSelection.Physical("0", "2"), lens.selection)
        assertEquals(13, lens.equivalentFocalMm)
    }

    @Test
    fun `failed physical lens does not fall back to another physical lens`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 34,
            cameraManagerIds = listOf("0", "1"),
            cameraXIds = setOf("0", "1"),
            probes = mapOf(
                "0" to probe(4.4f, multi = true, physicalIds = listOf("2", "3")),
                "1" to probe(4.8f, sensorW = 5.0f, sensorH = 3.75f, front = true),
            ),
            physicalProbes = mapOf("2" to probe(2.4f), "3" to probe(13.3f)),
        )
        val candidates = LensBinding.candidates(
            LensSelection.Physical("0", "3"), inv, facing = false, allowOtherFacing = true,
        )
        assertEquals(
            listOf(LensSelection.Physical("0", "3"), LensSelection.Standalone("0"), LensSelection.Default(false)),
            candidates,
        )
    }

    @Test
    fun `active lens mode distinguishes locked physical system auto and digital zoom`() {
        assertEquals(ActiveLensMode.LOCKED_PHYSICAL, computeActiveLensMode("3", "3", 1f))
        assertEquals(ActiveLensMode.LOCKED_PHYSICAL, computeActiveLensMode("3", null, 1f))
        assertEquals(ActiveLensMode.SYSTEM_AUTO, computeActiveLensMode("3", "4", 1f))
        assertEquals(ActiveLensMode.SYSTEM_AUTO, computeActiveLensMode(null, "2", 1f))
        assertEquals(ActiveLensMode.DIGITAL_ZOOM, computeActiveLensMode(null, null, 2f))
        assertEquals(ActiveLensMode.UNKNOWN, computeActiveLensMode(null, null, 1f))
    }

    @Test
    fun `diagnostics report includes discovery binding and failure details`() {
        val inv = LensDiscovery.buildInventory(
            apiLevel = 34,
            cameraManagerIds = listOf("0"),
            cameraXIds = setOf("0"),
            probes = mapOf("0" to probe(4.4f, multi = true, physicalIds = listOf("2"))),
            physicalProbes = mapOf("2" to probe(2.4f)),
        )
        val report = LensDiagnostics(
            apiLevel = 34,
            cameraManagerIds = inv.cameraManagerIds,
            cameraXIds = inv.cameraXIds,
            logicalCameras = inv.logicalCameras,
            lenses = inv.lenses,
            requestedLensKey = "0#2",
            boundLensKey = "0",
            boundLogicalCameraId = "0",
            selectorType = "camera-id-filter",
            lastSwitchFailure = "physical bind rejected",
        ).format("Test Device")
        assertTrue(report.contains("CameraManager camera IDs: 0"))
        assertTrue(report.contains("CameraX availableCameraInfos IDs: 0"))
        assertTrue(report.contains("physicalIds=[2]"))
        assertTrue(report.contains("key=0#2"))
        assertTrue(report.contains("Requested lens: 0#2"))
        assertTrue(report.contains("Bound lens: 0"))
        assertTrue(report.contains("physical bind rejected"))
    }
}