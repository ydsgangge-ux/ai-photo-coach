package com.customcamera.app.coach.effects

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.customcamera.app.coach.scene.SceneCondition

/** Which looks suit which conditions, best first. */
object LookAdvisor {

    private val picks: Map<SceneCondition, List<String>> = mapOf(
        SceneCondition.PORTRAIT to listOf("softskin", "valencia", "gingham", "moon"),
        SceneCondition.FOOD to listOf("appetite", "valencia", "clarendon"),
        SceneCondition.PET to listOf("softskin", "gingham", "clarendon"),
        SceneCondition.SUNSET to listOf("goldenhour", "nashville", "walden"),
        SceneCondition.NIGHT to listOf("nightcity", "lofi", "moon"),
        SceneCondition.BACKLIT to listOf("lift", "hudson", "aden"),
        SceneCondition.NATURE to listOf("verdant", "clarendon", "reyes"),
        SceneCondition.WATER to listOf("azure", "hudson", "clarendon"),
        SceneCondition.SNOW to listOf("snowlight", "hudson", "moon"),
        SceneCondition.CITY to listOf("street", "lofi", "willow"),
    )

    /** Suggested looks for [condition], best first; empty for everyday scenes. */
    fun looksFor(condition: SceneCondition): List<PhotoEffect> =
        picks[condition].orEmpty().mapNotNull(EffectLibrary::byId)

    fun bestFor(condition: SceneCondition): PhotoEffect? = looksFor(condition).firstOrNull()
}

/**
 * What the editor does to a saved photo: a look plus three corrections, each -1..1 with 0 =
 * untouched. One matrix for both preview and saved copy.
 */
data class LookEdit(
    val look: PhotoEffect? = null,
    val strength: Float = 1f,
    val light: Float = 0f,
    val contrast: Float = 0f,
    val warmth: Float = 0f,
) {
    val changesNothing: Boolean
        get() = (look == null || strength == 0f) && light == 0f && contrast == 0f && warmth == 0f

    /** Corrections first, as if the photo had been taken that way, then the look. */
    val matrix: FloatArray by lazy {
        ColorMatrices.chain(
            ColorMatrices.brightness(1f + LIGHT_RANGE * light),
            ColorMatrices.contrast(1f + CONTRAST_RANGE * this.contrast),
            ColorMatrices.temperature(WARMTH_RANGE * warmth),
            look?.let { ColorMatrices.atStrength(it.matrix, strength) } ?: ColorMatrices.IDENTITY,
        )
    }

    private companion object {
        const val LIGHT_RANGE = 0.5f
        const val CONTRAST_RANGE = 0.35f
        const val WARMTH_RANGE = 0.18f
    }
}

/** Bakes a color look into a saved photo. Call off the main thread. */
object EffectBaker {

    private const val JPEG_QUALITY = 95

    /** Returns a new bitmap with [matrix] applied; [source] is left untouched. */
    fun render(source: Bitmap, matrix: FloatArray): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(matrix))
        }
        Canvas(out).drawBitmap(source, 0f, 0f, paint)
        return out
    }

    /** Writes [source] with [matrix] applied to [target] as JPEG. Throws on failure. */
    fun bake(context: Context, source: Uri, target: Uri, matrix: FloatArray) {
        val resolver = context.contentResolver
        val original = resolver.openInputStream(source)?.use(BitmapFactory::decodeStream)
            ?: error("Couldn't reopen the captured photo")
        val baked = try {
            render(original, matrix)
        } finally {
            original.recycle()
        }
        try {
            val written = resolver.openOutputStream(target, "wt")?.use { output ->
                baked.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            }
            check(written == true) { "Couldn't write the photo" }
        } finally {
            baked.recycle()
        }
    }
}
