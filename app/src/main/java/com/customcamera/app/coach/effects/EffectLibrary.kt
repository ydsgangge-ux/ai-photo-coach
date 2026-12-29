package com.customcamera.app.coach.effects

import com.customcamera.app.R
import com.customcamera.app.coach.effects.ColorMatrices.brightness
import com.customcamera.app.coach.effects.ColorMatrices.chain
import com.customcamera.app.coach.effects.ColorMatrices.contrast
import com.customcamera.app.coach.effects.ColorMatrices.grayscale
import com.customcamera.app.coach.effects.ColorMatrices.hueRotate
import com.customcamera.app.coach.effects.ColorMatrices.saturate
import com.customcamera.app.coach.effects.ColorMatrices.sepia
import com.customcamera.app.coach.effects.ColorMatrices.temperature

/** A named color effect. [hint] is also what the AI scan model sees, so keep it short. */
class PhotoEffect(
    val id: String,
    val label: String,
    val hint: String,
    /** 4x5 color matrix, Android ColorMatrix layout ([ColorMatrices]). */
    val matrix: FloatArray,
)

/**
 * The built-in filter pack:
 * - [sceneLooks]: gentle looks tuned per shooting condition, suggested by [LookAdvisor].
 * - [classics]: adapted from CSSgram (github.com/una/CSSgram, MIT © Una Kravets), W3C filter chains
 *   translated into single color matrices.
 */
object EffectLibrary {

    /** Id meaning "no filter". Not part of [effects]. */
    const val NONE_ID = "none"

    val sceneLooks: List<PhotoEffect> = listOf(
        PhotoEffect(
            id = "goldenhour",
            label = "Golden Hour",
            hint = "rich warm glow for sunsets and low sun",
            matrix = chain(temperature(0.09f), saturate(1.18f), contrast(1.06f)),
        ),
        PhotoEffect(
            id = "nightcity",
            label = "Night City",
            hint = "crisp cool contrast for night and neon",
            matrix = chain(brightness(1.06f), contrast(1.14f), temperature(-0.05f), saturate(1.15f)),
        ),
        PhotoEffect(
            id = "appetite",
            label = "Appetite",
            hint = "fresh bright color for food",
            matrix = chain(brightness(1.06f), temperature(0.03f), saturate(1.2f), contrast(1.04f)),
        ),
        PhotoEffect(
            id = "softskin",
            label = "Soft Portrait",
            hint = "gentle flattering tone for people and pets",
            matrix = chain(contrast(0.94f), brightness(1.05f), temperature(0.03f), saturate(0.97f)),
        ),
        PhotoEffect(
            id = "verdant",
            label = "Verdant",
            hint = "deep lively greens for nature",
            matrix = chain(saturate(1.25f), contrast(1.08f)),
        ),
        PhotoEffect(
            id = "azure",
            label = "Azure",
            hint = "clean deep blues for sea and sky",
            matrix = chain(temperature(-0.05f), saturate(1.2f), contrast(1.05f)),
        ),
        PhotoEffect(
            id = "snowlight",
            label = "Snowlight",
            hint = "bright clean whites for snow",
            matrix = chain(brightness(1.08f), temperature(-0.02f), contrast(1.05f)),
        ),
        PhotoEffect(
            id = "lift",
            label = "Backlight Lift",
            hint = "softened contrast for backlit subjects",
            matrix = chain(contrast(0.86f), brightness(1.12f), saturate(1.08f)),
        ),
        PhotoEffect(
            id = "street",
            label = "Street",
            hint = "muted gritty contrast for city and architecture",
            matrix = chain(saturate(0.78f), contrast(1.18f)),
        ),
    )

    val classics: List<PhotoEffect> = listOf(
        PhotoEffect(
            id = "clarendon",
            label = "Clarendon",
            hint = "vivid, punchy contrast and saturated color",
            matrix = chain(contrast(1.2f), saturate(1.35f)),
        ),
        PhotoEffect(
            id = "gingham",
            label = "Gingham",
            hint = "bright, clean everyday look",
            matrix = chain(brightness(1.05f), hueRotate(-10f)),
        ),
        PhotoEffect(
            id = "valencia",
            label = "Valencia",
            hint = "subtle warm glow",
            matrix = chain(contrast(1.08f), brightness(1.08f), sepia(0.08f)),
        ),
        PhotoEffect(
            id = "reyes",
            label = "Reyes",
            hint = "faded warm vintage",
            matrix = chain(sepia(0.22f), brightness(1.1f), contrast(0.85f), saturate(0.75f)),
        ),
        PhotoEffect(
            id = "walden",
            label = "Walden",
            hint = "washed golden vintage",
            matrix = chain(brightness(1.1f), hueRotate(-10f), sepia(0.3f), saturate(1.6f)),
        ),
        PhotoEffect(
            id = "nashville",
            label = "Nashville",
            hint = "warm retro peach tint",
            matrix = chain(sepia(0.2f), contrast(1.2f), brightness(1.05f), saturate(1.2f)),
        ),
        PhotoEffect(
            id = "hudson",
            label = "Hudson",
            hint = "airy and bright with a cool tone",
            matrix = chain(brightness(1.2f), contrast(0.9f), saturate(1.1f)),
        ),
        PhotoEffect(
            id = "aden",
            label = "Aden",
            hint = "soft muted pastel",
            matrix = chain(hueRotate(-20f), contrast(0.9f), saturate(0.85f), brightness(1.2f)),
        ),
        PhotoEffect(
            id = "slumber",
            label = "Slumber",
            hint = "moody desaturated calm",
            matrix = chain(saturate(0.66f), brightness(1.05f)),
        ),
        PhotoEffect(
            id = "toaster",
            label = "Toaster",
            hint = "dark burnt high-contrast drama",
            matrix = chain(contrast(1.5f), brightness(0.9f)),
        ),
        PhotoEffect(
            id = "lofi",
            label = "Lo-Fi",
            hint = "bold deep shadows and rich color",
            matrix = chain(saturate(1.1f), contrast(1.5f)),
        ),
        PhotoEffect(
            id = "moon",
            label = "Moon",
            hint = "bright black and white",
            matrix = chain(grayscale(1f), contrast(1.1f), brightness(1.1f)),
        ),
        PhotoEffect(
            id = "willow",
            label = "Willow",
            hint = "soft faded monochrome",
            matrix = chain(grayscale(1f), contrast(0.95f), brightness(0.9f)),
        ),
    )

    val effects: List<PhotoEffect> = sceneLooks + classics

    private val byId = effects.associateBy { it.id }

    fun byId(id: String): PhotoEffect? = byId[id]

    /** True for any id the AI scan may return, including [NONE_ID]. */
    fun isValidChoice(id: String): Boolean = id == NONE_ID || id in byId

    /** Filter list for the AI system prompt: "id (hint), id (hint), ...". */
    fun promptCatalog(): String =
        effects.joinToString(", ") { "${it.id} (${it.hint})" }

    /** Localized display name of a look. */
    fun nameRes(id: String): Int = when (id) {
        "goldenhour" -> R.string.look_goldenhour
        "nightcity" -> R.string.look_nightcity
        "appetite" -> R.string.look_appetite
        "softskin" -> R.string.look_softskin
        "verdant" -> R.string.look_verdant
        "azure" -> R.string.look_azure
        "snowlight" -> R.string.look_snowlight
        "lift" -> R.string.look_lift
        "street" -> R.string.look_street
        "clarendon" -> R.string.look_clarendon
        "gingham" -> R.string.look_gingham
        "valencia" -> R.string.look_valencia
        "reyes" -> R.string.look_reyes
        "walden" -> R.string.look_walden
        "nashville" -> R.string.look_nashville
        "hudson" -> R.string.look_hudson
        "aden" -> R.string.look_aden
        "slumber" -> R.string.look_slumber
        "toaster" -> R.string.look_toaster
        "lofi" -> R.string.look_lofi
        "moon" -> R.string.look_moon
        "willow" -> R.string.look_willow
        else -> R.string.look_none
    }
}
