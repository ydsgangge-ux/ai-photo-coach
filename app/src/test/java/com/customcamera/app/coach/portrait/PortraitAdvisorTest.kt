package com.customcamera.app.coach.portrait

import com.customcamera.app.coach.scene.FrameStats
import com.customcamera.app.coach.scene.SceneCondition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortraitAdvisorTest {

    private fun stats(
        meanLuma: Float = 0.5f,
        darkFraction: Float = 0.1f,
        brightFraction: Float = 0.1f,
        contrast: Float = 0.18f,
        leftLuma: Float = 0.5f,
        rightLuma: Float = 0.5f,
        topLuma: Float = 0.5f,
        bottomLuma: Float = 0.5f,
    ) = FrameStats(
        meanLuma = meanLuma,
        darkFraction = darkFraction,
        brightFraction = brightFraction,
        warmth = 0f,
        contrast = contrast,
        leftLuma = leftLuma,
        rightLuma = rightLuma,
        topLuma = topLuma,
        bottomLuma = bottomLuma,
    )

    @Test
    fun distanceFromFaceWidthAndFocalLength() {
        assertEquals(1.0f, PortraitAdvisor.estimateDistance(0.1f, 24f)!!, 0.05f)
        assertEquals(2.0f, PortraitAdvisor.estimateDistance(0.1f, 48f)!!, 0.05f)
        assertNull(PortraitAdvisor.estimateDistance(0f, 24f))
        assertNull(PortraitAdvisor.estimateDistance(0.1f, 0f))
    }

    @Test
    fun lightDirectionReadsSpatialBrightness() {
        assertEquals(LightDirection.SOFT, PortraitAdvisor.lightOf(stats(), SceneCondition.PORTRAIT))
        assertEquals(LightDirection.SIDE_LEFT, PortraitAdvisor.lightOf(stats(leftLuma = 0.62f, rightLuma = 0.48f), SceneCondition.PORTRAIT))
        assertEquals(LightDirection.SIDE_RIGHT, PortraitAdvisor.lightOf(stats(leftLuma = 0.44f, rightLuma = 0.60f), SceneCondition.PORTRAIT))
        assertEquals(LightDirection.TOP, PortraitAdvisor.lightOf(stats(topLuma = 0.62f, bottomLuma = 0.46f), SceneCondition.PORTRAIT))
        assertEquals(LightDirection.BACKLIT, PortraitAdvisor.lightOf(stats(brightFraction = 0.2f, darkFraction = 0.4f), SceneCondition.PORTRAIT))
        assertEquals(LightDirection.DARK, PortraitAdvisor.lightOf(stats(meanLuma = 0.1f), SceneCondition.PORTRAIT))
        assertEquals(LightDirection.BRIGHT, PortraitAdvisor.lightOf(stats(meanLuma = 0.9f), SceneCondition.PORTRAIT))
    }

    @Test
    fun backgroundClassifiesSceneAndContrast() {
        assertEquals(BackgroundKind.SCENIC, PortraitAdvisor.backgroundOf(stats(), SceneCondition.NATURE))
        assertEquals(BackgroundKind.BUSY, PortraitAdvisor.backgroundOf(stats(contrast = 0.3f), SceneCondition.PORTRAIT))
        assertEquals(BackgroundKind.DARK, PortraitAdvisor.backgroundOf(stats(meanLuma = 0.15f), SceneCondition.PORTRAIT))
        assertEquals(BackgroundKind.CLEAN, PortraitAdvisor.backgroundOf(stats(contrast = 0.12f), SceneCondition.PORTRAIT))
    }

    @Test
    fun fillNeedFollowsLightDirection() {
        assertEquals(FillNeed.NONE, PortraitAdvisor.fillFor(LightDirection.SOFT))
        assertEquals(FillNeed.STRONG, PortraitAdvisor.fillFor(LightDirection.BACKLIT))
        assertEquals(FillNeed.STRONG, PortraitAdvisor.fillFor(LightDirection.DARK))
        assertEquals(FillNeed.SOFT, PortraitAdvisor.fillFor(LightDirection.SIDE_LEFT))
        assertEquals(FillNeed.NONE, PortraitAdvisor.fillFor(LightDirection.BRIGHT))
    }

    @Test
    fun halfBodyUsesTelephotoAndAsksToStepBack() {
        val d = PortraitAdvisor.advise(
            PortraitInput(
                shot = PortraitShot.HALF,
                distanceMeters = 1.5f,
                currentZoom = 1f,
                minZoom = 0.6f,
                maxZoom = 3f,
                background = BackgroundKind.CLEAN,
                light = LightDirection.SOFT,
            ),
        )
        assertEquals(LensRole.TELE_2X, d.recommendedRole)
        assertEquals(2f, d.recommendedZoom, 0.001f)
        assertTrue(d.needsSwitch)
        assertEquals(1.5f, d.stepBackMeters!!, 0.05f)
        assertEquals(FillNeed.NONE, d.fill)
    }

    @Test
    fun closeUpWithoutTelephotoWarnsAboutWideDistortion() {
        val d = PortraitAdvisor.advise(
            PortraitInput(
                shot = PortraitShot.CLOSEUP,
                distanceMeters = 0.7f,
                currentZoom = 1f,
                minZoom = 1f,
                maxZoom = 1f,
                background = BackgroundKind.CLEAN,
                light = LightDirection.SOFT,
            ),
        )
        assertEquals(LensRole.MAIN, d.recommendedRole)
        assertFalse(d.needsSwitch)
        assertEquals(PortraitWarning.WIDE_CLOSEUP, d.warning)
    }

    @Test
    fun fullBodyInScenicPlaceUsesUltraWide() {
        val d = PortraitAdvisor.advise(
            PortraitInput(
                shot = PortraitShot.FULL,
                distanceMeters = 2.5f,
                currentZoom = 1f,
                minZoom = 0.6f,
                maxZoom = 3f,
                background = BackgroundKind.SCENIC,
                light = LightDirection.SOFT,
            ),
        )
        assertEquals(LensRole.ULTRA_WIDE, d.recommendedRole)
        assertEquals(0.6f, d.recommendedZoom, 0.001f)
        assertEquals(PortraitWarning.ULTRA_WIDE_EDGE, d.warning)
    }

    @Test
    fun lowLightPrefersMainLensOverTelephoto() {
        val d = PortraitAdvisor.advise(
            PortraitInput(
                shot = PortraitShot.HALF,
                distanceMeters = 2.0f,
                currentZoom = 1f,
                minZoom = 0.6f,
                maxZoom = 5f,
                background = BackgroundKind.DARK,
                light = LightDirection.DARK,
            ),
        )
        assertEquals(LensRole.MAIN, d.recommendedRole)
        assertEquals(FillNeed.STRONG, d.fill)
        assertNotNull(d)
    }

    @Test
    fun busyBackgroundPushesLongerLensForHalfBody() {
        val d = PortraitAdvisor.advise(
            PortraitInput(
                shot = PortraitShot.HALF,
                distanceMeters = 2.5f,
                currentZoom = 2f,
                minZoom = 0.6f,
                maxZoom = 3f,
                background = BackgroundKind.BUSY,
                light = LightDirection.SIDE_LEFT,
            ),
        )
        assertEquals(LensRole.TELE_3X, d.recommendedRole)
        assertTrue(d.needsSwitch)
        assertEquals(FillNeed.SOFT, d.fill)
    }

    @Test
    fun realLensesDrivePortraitRecommendationAndSwitchKey() {
        val lenses = listOf(
            PortraitLens("0#uw", equivalentFocalMm = 13, opticalZoom = 0.54f),
            PortraitLens("0#main", equivalentFocalMm = 24, opticalZoom = 1f),
            PortraitLens("0#tele", equivalentFocalMm = 72, opticalZoom = 3f),
        )
        val d = PortraitAdvisor.advise(
            PortraitInput(
                shot = PortraitShot.HALF,
                distanceMeters = 2.5f,
                currentZoom = 1f,
                minZoom = 1f,
                maxZoom = 5f,
                background = BackgroundKind.BUSY,
                light = LightDirection.SOFT,
                availableLenses = lenses,
                currentLensKey = "0#main",
                currentFocalMm = 24f,
            ),
        )
        assertEquals(LensRole.TELE_3X, d.recommendedRole)
        assertEquals("0#tele", d.recommendedLensKey)
        assertTrue(d.needsSwitch)
        assertEquals(3f, d.recommendedZoom, 0.01f)
        assertNotNull(d.stepBackMeters)
    }

    @Test
    fun realLensesWithoutTelephotoDoNotUseDigitalZoomAsLens() {
        val lenses = listOf(
            PortraitLens("0#main", equivalentFocalMm = 24, opticalZoom = 1f),
            PortraitLens("0#uw", equivalentFocalMm = 13, opticalZoom = 0.54f),
        )
        val d = PortraitAdvisor.advise(
            PortraitInput(
                shot = PortraitShot.CLOSEUP,
                distanceMeters = 1.2f,
                currentZoom = 1f,
                minZoom = 0.6f,
                maxZoom = 8f,
                background = BackgroundKind.CLEAN,
                light = LightDirection.SOFT,
                availableLenses = lenses,
                currentLensKey = "0#main",
                currentFocalMm = 24f,
            ),
        )
        assertEquals(LensRole.MAIN, d.recommendedRole)
        assertEquals("0#main", d.recommendedLensKey)
        assertFalse(d.needsSwitch)
    }
}
