package com.customcamera.app.coach.portrait

import com.customcamera.app.coach.scene.FrameStats
import com.customcamera.app.coach.scene.SceneCondition
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the user is framing: full body, half body or a close-up portrait. */
enum class PortraitShot(val key: String) {
    FULL("full"),
    HALF("half"),
    CLOSEUP("closeup");

    companion object {
        fun fromKey(key: String?): PortraitShot = entries.firstOrNull { it.key == key } ?: HALF
    }
}

/** What the background in front of the camera looks like. */
enum class BackgroundKind { CLEAN, BUSY, SCENIC, DARK }

/** Which way the light is coming from, relative to the screen. */
enum class LightDirection { SOFT, SIDE_LEFT, SIDE_RIGHT, TOP, BACKLIT, DARK, BRIGHT }

/** How much fill light the shot needs. */
enum class FillNeed { NONE, SOFT, STRONG }

/** Lens family recommended for the shot. */
enum class LensRole {
    ULTRA_WIDE, MAIN, TELE_2X, TELE_3X, TELE_5X,
}

/** A real, selectable rear lens passed to the advisor from the discovered inventory. */
data class PortraitLens(
    val key: String,
    val equivalentFocalMm: Int? = null,
    /** Optical zoom relative to the main camera, when reliably known. */
    val opticalZoom: Float? = null,
    val isFront: Boolean = false,
)

enum class PortraitWarning { WIDE_CLOSEUP, ULTRA_WIDE_EDGE, STEP_BACK }

data class PortraitInput(
    val shot: PortraitShot,
    /** Estimated subject distance in metres, or null when no face is measured. */
    val distanceMeters: Float?,
    val currentZoom: Float,
    val minZoom: Float,
    val maxZoom: Float,
    val background: BackgroundKind,
    val light: LightDirection,
    /** Real selectable lenses on the device; empty keeps the legacy zoom-range heuristic. */
    val availableLenses: List<PortraitLens> = emptyList(),
    val currentLensKey: String? = null,
    /** Equivalent focal length of the currently bound lens (before digital zoom). */
    val currentFocalMm: Float? = null,
)

data class PortraitDecision(
    val shot: PortraitShot,
    val recommendedRole: LensRole,
    val recommendedZoom: Float,
    val currentZoom: Float,
    val needsSwitch: Boolean,
    val distanceMeters: Float?,
    val stepBackMeters: Float?,
    val background: BackgroundKind,
    val light: LightDirection,
    val fill: FillNeed,
    val warning: PortraitWarning?,
    /** Real lens key to switch to, or null when the recommendation is zoom-only. */
    val recommendedLensKey: String? = null,
)

/** Text ready for the coach overlay. */
data class PortraitCard(
    val title: String,
    val detail: String,
    val lightLine: String,
    val action: String?,
    val recommendedZoom: Float,
    val needsSwitch: Boolean,
    /** Real lens key to switch to, or null when the recommendation is zoom-only. */
    val recommendedLensKey: String? = null,
)

/**
 * Pure portrait lens + light advice. No Android types, so the decisions are unit-tested.
 *
 * Distance is a rough monocular estimate from face width and the effective focal length;
 * it is good enough to pick a lens and tell the user to step back, not to report exact metres.
 */
object PortraitAdvisor {

    /** Typical adult face width, metres. */
    private const val FACE_WIDTH_METERS = 0.15f

    /** Full-frame sensor width, millimetres, for the 35 mm-equivalent focal length. */
    private const val FULL_FRAME_WIDTH_MM = 36f

    /** Approximate 35 mm-equivalent focal length of a phone main camera. */
    const val BASE_FOCAL_MM = 24f

    private val SCENIC_SCENES = setOf(
        SceneCondition.NATURE,
        SceneCondition.WATER,
        SceneCondition.CITY,
        SceneCondition.SUNSET,
        SceneCondition.SNOW,
    )

    /**
     * Rough distance from the fraction of the frame width a face occupies.
     * Returns null when the face is too small/large to trust.
     */
    fun estimateDistance(faceWidthFraction: Float?, effectiveFocalMm: Float): Float? {
        if (faceWidthFraction == null || faceWidthFraction <= 0.001f || effectiveFocalMm <= 0f) return null
        val d = FACE_WIDTH_METERS * effectiveFocalMm / (FULL_FRAME_WIDTH_MM * faceWidthFraction)
        if (d !in 0.15f..30f) return null
        return (d * 10f).roundToInt() / 10f
    }

    fun backgroundOf(stats: FrameStats?, scene: SceneCondition): BackgroundKind {
        if (scene == SceneCondition.NIGHT || (stats != null && stats.meanLuma < 0.22f)) return BackgroundKind.DARK
        if (scene in SCENIC_SCENES) return BackgroundKind.SCENIC
        if (stats != null && stats.contrast >= 0.24f) return BackgroundKind.BUSY
        return BackgroundKind.CLEAN
    }

    fun lightOf(stats: FrameStats?, scene: SceneCondition): LightDirection {
        if (stats == null) return LightDirection.SOFT
        if (scene == SceneCondition.BACKLIT ||
            (stats.brightFraction >= 0.12f && stats.darkFraction >= 0.35f)
        ) {
            return LightDirection.BACKLIT
        }
        if (stats.meanLuma < 0.16f) return LightDirection.DARK
        if (stats.meanLuma > 0.82f || stats.brightFraction > 0.45f) return LightDirection.BRIGHT
        val side = stats.leftLuma - stats.rightLuma
        if (abs(side) >= 0.08f) {
            return if (side > 0f) LightDirection.SIDE_LEFT else LightDirection.SIDE_RIGHT
        }
        if (stats.topLuma - stats.bottomLuma >= 0.10f) return LightDirection.TOP
        return LightDirection.SOFT
    }

    fun fillFor(light: LightDirection): FillNeed = when (light) {
        LightDirection.BACKLIT, LightDirection.DARK -> FillNeed.STRONG
        LightDirection.SIDE_LEFT, LightDirection.SIDE_RIGHT, LightDirection.TOP -> FillNeed.SOFT
        LightDirection.BRIGHT, LightDirection.SOFT -> FillNeed.NONE
    }

    fun advise(input: PortraitInput): PortraitDecision {
        val real = input.availableLenses.filter { !it.isFront && roleOf(it) != null }
        val useReal = real.isNotEmpty()
        val realUltra = pickLens(real, LensRole.ULTRA_WIDE)
        val realMain = pickLens(real, LensRole.MAIN)
        val real2 = pickLens(real, LensRole.TELE_2X)
        val real3 = pickLens(real, LensRole.TELE_3X)
        val real5 = pickLens(real, LensRole.TELE_5X)

        val ultraZoom = if (useReal) realUltra?.let { it.opticalZoom ?: 0.5f } else input.minZoom.takeIf { it < 0.95f }
        val has2 = if (useReal) real2 != null else input.maxZoom >= 1.9f
        val has3 = if (useReal) real3 != null else input.maxZoom >= 2.9f
        val has5 = if (useReal) real5 != null else input.maxZoom >= 4.9f
        val dark = input.light == LightDirection.DARK || input.background == BackgroundKind.DARK

        var role = LensRole.MAIN
        var zoom = 1f
        if (dark) {
            role = LensRole.MAIN
            zoom = 1f
        } else {
            when (input.shot) {
                PortraitShot.FULL -> when {
                    input.background == BackgroundKind.SCENIC && ultraZoom != null -> {
                        role = LensRole.ULTRA_WIDE
                        zoom = ultraZoom
                    }
                    input.background == BackgroundKind.BUSY && has2 && (input.distanceMeters ?: 3f) >= 2.5f -> {
                        role = LensRole.TELE_2X
                        zoom = 2f
                    }
                    input.distanceMeters != null && input.distanceMeters < 1.2f && ultraZoom != null -> {
                        role = LensRole.ULTRA_WIDE
                        zoom = ultraZoom
                    }
                    else -> {
                        role = LensRole.MAIN
                        zoom = 1f
                    }
                }
                PortraitShot.HALF -> when {
                    has3 && (input.background == BackgroundKind.BUSY || (input.distanceMeters ?: 0f) >= 2.2f) -> {
                        role = LensRole.TELE_3X
                        zoom = 3f
                    }
                    has2 -> {
                        role = LensRole.TELE_2X
                        zoom = 2f
                    }
                    else -> {
                        role = LensRole.MAIN
                        zoom = 1f
                    }
                }
                PortraitShot.CLOSEUP -> when {
                    has5 && (input.distanceMeters ?: 0f) >= 4.0f -> {
                        role = LensRole.TELE_5X
                        zoom = 5f
                    }
                    has3 -> {
                        role = LensRole.TELE_3X
                        zoom = 3f
                    }
                    has2 -> {
                        role = LensRole.TELE_2X
                        zoom = 2f
                    }
                    else -> {
                        role = LensRole.MAIN
                        zoom = 1f
                    }
                }
            }
        }
        val recommendedLens = when (role) {
            LensRole.ULTRA_WIDE -> realUltra
            LensRole.MAIN -> realMain
            LensRole.TELE_2X -> real2
            LensRole.TELE_3X -> real3
            LensRole.TELE_5X -> real5
        }
        if (useReal && recommendedLens != null) {
            zoom = recommendedLens.opticalZoom ?: zoom
        }
        // With real lenses the value is the optical ratio shown to the user; with the legacy
        // fallback it is a digital zoom ratio clamped to the current camera's range.
        zoom = if (useReal) zoom else zoom.coerceIn(input.minZoom, input.maxZoom)
        val recommendedLensKey = recommendedLens?.key
        val needsSwitch = if (useReal && recommendedLensKey != null) {
            input.currentLensKey != recommendedLensKey
        } else {
            abs(input.currentZoom - zoom) >= 0.25f
        }
        val stepBack = if (useReal && recommendedLens != null) {
            val distance = input.distanceMeters
            val currentFocal = (input.currentFocalMm ?: BASE_FOCAL_MM) * input.currentZoom
            val targetFocal = recommendedLens.equivalentFocalMm?.toFloat()
                ?: (currentFocal * (zoom / input.currentZoom))
            if (distance != null && currentFocal > 0f && targetFocal > currentFocal + 0.5f) {
                val required = distance * targetFocal / currentFocal
                (required - distance).takeIf { it >= 0.3f }
            } else null
        } else if (zoom > input.currentZoom + 0.2f && input.distanceMeters != null) {
            val required = input.distanceMeters * zoom / input.currentZoom
            (required - input.distanceMeters).takeIf { it >= 0.3f }
        } else {
            null
        }
        val warning = when {
            role == LensRole.MAIN && input.shot == PortraitShot.CLOSEUP &&
                (input.distanceMeters ?: 9f) < 1.0f -> PortraitWarning.WIDE_CLOSEUP
            role == LensRole.ULTRA_WIDE -> PortraitWarning.ULTRA_WIDE_EDGE
            stepBack != null -> PortraitWarning.STEP_BACK
            else -> null
        }
        return PortraitDecision(
            shot = input.shot,
            recommendedRole = role,
            recommendedZoom = zoom,
            currentZoom = input.currentZoom,
            needsSwitch = needsSwitch,
            distanceMeters = input.distanceMeters,
            stepBackMeters = stepBack,
            background = input.background,
            light = input.light,
            fill = fillFor(input.light),
            warning = warning,
            recommendedLensKey = recommendedLensKey,
        )
    }

    /** Maps a real rear lens to the portrait role it can fill, using optical zoom relative to the main lens. */
    fun roleOf(lens: PortraitLens): LensRole? {
        if (lens.isFront) return null
        val zoom = lens.opticalZoom ?: lens.equivalentFocalMm?.let { it / BASE_FOCAL_MM }
        if (zoom == null || zoom <= 0f) return null
        return when {
            zoom < 0.85f -> LensRole.ULTRA_WIDE
            zoom < 1.35f -> LensRole.MAIN
            zoom < 2.5f -> LensRole.TELE_2X
            zoom < 4.0f -> LensRole.TELE_3X
            else -> LensRole.TELE_5X
        }
    }

    private fun pickLens(lenses: List<PortraitLens>, role: LensRole): PortraitLens? {
        val target = when (role) {
            LensRole.ULTRA_WIDE -> 0.5f
            LensRole.MAIN -> 1f
            LensRole.TELE_2X -> 2f
            LensRole.TELE_3X -> 3f
            LensRole.TELE_5X -> 5f
        }
        return lenses.filter { roleOf(it) == role }
            .minByOrNull { abs((it.opticalZoom ?: 1f) - target) }
    }
}
