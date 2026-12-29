package com.customcamera.app.coach.style

import androidx.annotation.StringRes
import com.customcamera.app.R

/** Guide lines drawn on the viewfinder for a shooting style. */
enum class StyleGuide { THIRDS, GOLDEN, CENTER, CINEMATIC }

/** Where the primary subject should sit. */
enum class TargetPlace { THIRDS, GOLDEN, CENTER }

/**
 * A local photography "shooting recipe": where to place the subject, how large it should be,
 * which composition guide to show and a few creative tips that rotate while shooting.
 */
data class ShootingStyle(
    val key: String,
    @StringRes val nameRes: Int,
    val guide: StyleGuide,
    val placement: TargetPlace,
    /** Desired subject area as a fraction of the frame. */
    val targetArea: Float,
    @StringRes val tipRes: List<Int>,
)

object ShootingStyles {
    val AUTO = ShootingStyle(
        key = "auto",
        nameRes = R.string.style_auto,
        guide = StyleGuide.THIRDS,
        placement = TargetPlace.THIRDS,
        targetArea = 0.15f,
        tipRes = listOf(R.string.tip_auto_1, R.string.tip_auto_2, R.string.tip_auto_3, R.string.tip_auto_4),
    )
    val CINEMATIC = ShootingStyle(
        key = "cinematic",
        nameRes = R.string.style_cinematic,
        guide = StyleGuide.CINEMATIC,
        placement = TargetPlace.THIRDS,
        targetArea = 0.12f,
        tipRes = listOf(R.string.tip_cine_1, R.string.tip_cine_2, R.string.tip_cine_3, R.string.tip_cine_4),
    )
    val PORTRAIT = ShootingStyle(
        key = "portrait",
        nameRes = R.string.style_portrait,
        guide = StyleGuide.GOLDEN,
        placement = TargetPlace.THIRDS,
        targetArea = 0.18f,
        tipRes = listOf(R.string.tip_portrait_1, R.string.tip_portrait_2, R.string.tip_portrait_3, R.string.tip_portrait_4),
    )
    val FASHION = ShootingStyle(
        key = "fashion",
        nameRes = R.string.style_fashion,
        guide = StyleGuide.CENTER,
        placement = TargetPlace.CENTER,
        targetArea = 0.22f,
        tipRes = listOf(R.string.tip_fashion_1, R.string.tip_fashion_2, R.string.tip_fashion_3, R.string.tip_fashion_4),
    )
    val CLASSICAL = ShootingStyle(
        key = "classical",
        nameRes = R.string.style_classical,
        guide = StyleGuide.GOLDEN,
        placement = TargetPlace.GOLDEN,
        targetArea = 0.16f,
        tipRes = listOf(R.string.tip_classical_1, R.string.tip_classical_2, R.string.tip_classical_3, R.string.tip_classical_4),
    )
    val ARCHITECTURE = ShootingStyle(
        key = "architecture",
        nameRes = R.string.style_architecture,
        guide = StyleGuide.THIRDS,
        placement = TargetPlace.CENTER,
        targetArea = 0.20f,
        tipRes = listOf(R.string.tip_arch_1, R.string.tip_arch_2, R.string.tip_arch_3, R.string.tip_arch_4),
    )
    val STILL_LIFE = ShootingStyle(
        key = "still_life",
        nameRes = R.string.style_still_life,
        guide = StyleGuide.GOLDEN,
        placement = TargetPlace.CENTER,
        targetArea = 0.20f,
        tipRes = listOf(R.string.tip_still_1, R.string.tip_still_2, R.string.tip_still_3, R.string.tip_still_4),
    )
    val NIGHT = ShootingStyle(
        key = "night",
        nameRes = R.string.style_night,
        guide = StyleGuide.THIRDS,
        placement = TargetPlace.THIRDS,
        targetArea = 0.14f,
        tipRes = listOf(R.string.tip_night_1, R.string.tip_night_2, R.string.tip_night_3, R.string.tip_night_4),
    )

    val all: List<ShootingStyle> = listOf(
        AUTO, CINEMATIC, PORTRAIT, FASHION, CLASSICAL, ARCHITECTURE, STILL_LIFE, NIGHT,
    )

    fun fromKey(key: String?): ShootingStyle = all.firstOrNull { it.key == key } ?: AUTO
}
