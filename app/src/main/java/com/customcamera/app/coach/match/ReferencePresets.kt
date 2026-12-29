package com.customcamera.app.coach.match

import com.customcamera.app.R
import com.customcamera.app.coach.model.Box
import com.customcamera.app.coach.model.SubjectKind

/**
 * A bundled example photo with a composition lesson. Photos are generated locally and compressed;
 * the box is only a fallback if on-device face detection finds nothing in the preset.
 */
data class ReferencePreset(
    val id: String,
    val asset: String,
    val nameRes: Int,
    val tipRes: Int,
    /** Normalized subject box in the photo (0..1). */
    val fallbackSubject: Box,
    val kind: SubjectKind = SubjectKind.FACE,
)

/** Portrait photography presets that show an ordinary person how a good frame is built. */
object ReferencePresets {

    val all: List<ReferencePreset> = listOf(
        ReferencePreset(
            id = "park_smile",
            asset = "presets/portrait_park_smile.jpg",
            nameRes = R.string.preset_park_smile,
            tipRes = R.string.preset_park_smile_tip,
            fallbackSubject = Box(0.36f, 0.13f, 0.60f, 0.28f),
        ),
        ReferencePreset(
            id = "center_closeup",
            asset = "presets/portrait_center_closeup.jpg",
            nameRes = R.string.preset_center_closeup,
            tipRes = R.string.preset_center_closeup_tip,
            fallbackSubject = Box(0.34f, 0.07f, 0.74f, 0.38f),
        ),
        ReferencePreset(
            id = "lowangle_full",
            asset = "presets/portrait_lowangle_full.jpg",
            nameRes = R.string.preset_lowangle_full,
            tipRes = R.string.preset_lowangle_full_tip,
            fallbackSubject = Box(0.44f, 0.08f, 0.58f, 0.17f),
        ),
        ReferencePreset(
            id = "window_backlight",
            asset = "presets/portrait_window_backlight.jpg",
            nameRes = R.string.preset_window_backlight,
            tipRes = R.string.preset_window_backlight_tip,
            fallbackSubject = Box(0.26f, 0.10f, 0.58f, 0.34f),
        ),
        ReferencePreset(
            id = "lookback",
            asset = "presets/portrait_lookback.jpg",
            nameRes = R.string.preset_lookback,
            tipRes = R.string.preset_lookback_tip,
            fallbackSubject = Box(0.32f, 0.10f, 0.68f, 0.35f),
        ),
        ReferencePreset(
            id = "cafe_window",
            asset = "presets/portrait_cafe_window.jpg",
            nameRes = R.string.preset_cafe_window,
            tipRes = R.string.preset_cafe_window_tip,
            fallbackSubject = Box(0.30f, 0.13f, 0.52f, 0.30f),
        ),
        ReferencePreset(
            id = "bench_seated",
            asset = "presets/portrait_bench_seated.jpg",
            nameRes = R.string.preset_bench_seated,
            tipRes = R.string.preset_bench_seated_tip,
            fallbackSubject = Box(0.41f, 0.08f, 0.57f, 0.19f),
        ),
        ReferencePreset(
            id = "neon_night",
            asset = "presets/portrait_neon_night.jpg",
            nameRes = R.string.preset_neon_night,
            tipRes = R.string.preset_neon_night_tip,
            fallbackSubject = Box(0.40f, 0.12f, 0.60f, 0.27f),
        ),
        ReferencePreset(
            id = "trench_street",
            asset = "presets/portrait_trench_street.jpg",
            nameRes = R.string.preset_trench_street,
            tipRes = R.string.preset_trench_street_tip,
            fallbackSubject = Box(0.44f, 0.08f, 0.58f, 0.18f),
        ),
        ReferencePreset(
            id = "pose_hands_hips",
            asset = "presets/pose_hands_hips.jpg",
            nameRes = R.string.preset_pose_hands_hips,
            tipRes = R.string.preset_pose_hands_hips_tip,
            fallbackSubject = Box(0.38f, 0.10f, 0.54f, 0.20f),
        ),
        ReferencePreset(
            id = "pose_arms_crossed",
            asset = "presets/pose_arms_crossed.jpg",
            nameRes = R.string.preset_pose_arms_crossed,
            tipRes = R.string.preset_pose_arms_crossed_tip,
            fallbackSubject = Box(0.40f, 0.08f, 0.56f, 0.18f),
        ),
        ReferencePreset(
            id = "pose_pockets",
            asset = "presets/pose_pockets.jpg",
            nameRes = R.string.preset_pose_pockets,
            tipRes = R.string.preset_pose_pockets_tip,
            fallbackSubject = Box(0.40f, 0.08f, 0.56f, 0.18f),
        ),
        ReferencePreset(
            id = "pose_hoodie_kick",
            asset = "presets/pose_hoodie_kick.jpg",
            nameRes = R.string.preset_pose_hoodie_kick,
            tipRes = R.string.preset_pose_hoodie_kick_tip,
            fallbackSubject = Box(0.52f, 0.08f, 0.70f, 0.20f),
        ),
        ReferencePreset(
            id = "pose_bag_stretch",
            asset = "presets/pose_bag_stretch.jpg",
            nameRes = R.string.preset_pose_bag_stretch,
            tipRes = R.string.preset_pose_bag_stretch_tip,
            fallbackSubject = Box(0.55f, 0.08f, 0.74f, 0.20f),
        ),
        ReferencePreset(
            id = "pose_wave",
            asset = "presets/pose_wave.jpg",
            nameRes = R.string.preset_pose_wave,
            tipRes = R.string.preset_pose_wave_tip,
            fallbackSubject = Box(0.42f, 0.08f, 0.58f, 0.18f),
        ),
        ReferencePreset(
            id = "pose_bag_wave",
            asset = "presets/pose_bag_wave.jpg",
            nameRes = R.string.preset_pose_bag_wave,
            tipRes = R.string.preset_pose_bag_wave_tip,
            fallbackSubject = Box(0.34f, 0.10f, 0.52f, 0.21f),
        ),
        ReferencePreset(
            id = "pose_purple_side",
            asset = "presets/pose_purple_side.jpg",
            nameRes = R.string.preset_pose_purple_side,
            tipRes = R.string.preset_pose_purple_side_tip,
            fallbackSubject = Box(0.36f, 0.08f, 0.54f, 0.19f),
        ),
    )

    fun byId(id: String): ReferencePreset? = all.firstOrNull { it.id == id }
}
