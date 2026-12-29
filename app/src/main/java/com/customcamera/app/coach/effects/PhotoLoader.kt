package com.customcamera.app.coach.effects

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.InputStream

/** Loads a saved photo the right way up and no larger than needed. Blocking. */
object PhotoLoader {

    /** [open] is called a few times and must return a new stream each time. */
    fun load(open: () -> InputStream?, longEdge: Int): Bitmap {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, size) }
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(size.outWidth, size.outHeight) / (inSampleSize * 2) >= longEdge) {
                inSampleSize *= 2
            }
        }
        val raw = checkNotNull(
            open()?.use { BitmapFactory.decodeStream(it, null, options) },
        ) { "Couldn't read the photo" }

        val exif = open()?.use { ExifInterface(it) }
        val scale = (longEdge.toFloat() / maxOf(raw.width, raw.height)).coerceAtMost(1f)
        val matrix = Matrix().apply {
            setScale(scale, scale)
            // EXIF says: flip first, then turn.
            if (exif?.isFlipped == true) postScale(-1f, 1f)
            postRotate(exif?.rotationDegrees?.toFloat() ?: 0f)
        }
        if (matrix.isIdentity) return raw
        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (upright !== raw) raw.recycle()
        return upright
    }
}
