package com.customcamera.app.gallery

import android.graphics.Bitmap
import com.customcamera.app.coach.effects.TiltShiftMath
import com.customcamera.app.core.CropRect
import com.customcamera.app.core.EditTransform
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import java.util.concurrent.TimeUnit

/**
 * Finds the main subject of a preview photo so the tilt-shift clear band can be
 * aligned to it: the largest face if there is one, otherwise the largest object.
 */
object TiltShiftAutoFocus {

    private const val TIMEOUT_SECONDS = 4L

    /**
     * Returns the band centre (fraction of the full displayed image height, clamped
     * to [crop]) that passes through the main subject, or null if none was found.
     * Blocking; call off the main thread.
     */
    fun findCenterY(preview: Bitmap, transform: EditTransform, crop: CropRect): Float? {
        val subject = detectSubjectCenter(preview) ?: return null
        val display = TiltShiftMath.rawToDisplay(subject[0], subject[1], preview.width, preview.height, transform)
        val displayHeight = transform.displaySize(preview.width, preview.height).second
        if (displayHeight <= 0) return null
        return TiltShiftMath.centerYForDisplayY(display[1] / displayHeight, crop)
    }

    /** Raw preview pixel coordinates of the main subject's centre, or null. */
    private fun detectSubjectCenter(bitmap: Bitmap): FloatArray? =
        detectLargestFace(bitmap) ?: detectLargestObject(bitmap)

    private fun detectLargestFace(bitmap: Bitmap): FloatArray? {
        val detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
                .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                .build(),
        )
        return try {
            val faces = Tasks.await(detector.process(InputImage.fromBitmap(bitmap, 0)), TIMEOUT_SECONDS, TimeUnit.SECONDS)
            val best = faces.maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height() } ?: return null
            floatArrayOf(best.boundingBox.exactCenterX(), best.boundingBox.exactCenterY())
        } catch (e: Exception) {
            null
        } finally {
            runCatching { detector.close() }
        }
    }

    private fun detectLargestObject(bitmap: Bitmap): FloatArray? {
        val detector = ObjectDetection.getClient(
            ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
                .build(),
        )
        return try {
            val objects = Tasks.await(detector.process(InputImage.fromBitmap(bitmap, 0)), TIMEOUT_SECONDS, TimeUnit.SECONDS)
            val best = objects.maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height() } ?: return null
            floatArrayOf(best.boundingBox.exactCenterX(), best.boundingBox.exactCenterY())
        } catch (e: Exception) {
            null
        } finally {
            runCatching { detector.close() }
        }
    }
}
