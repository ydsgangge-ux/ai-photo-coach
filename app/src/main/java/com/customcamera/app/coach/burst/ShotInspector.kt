package com.customcamera.app.coach.burst

import android.graphics.Bitmap
import com.customcamera.app.coach.effects.PhotoLoader
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** Measures a burst photo for [ShotScorer]. Create one per burst and close it afterwards. */
class ShotInspector {

    /** Unlike the live detector this one may take its time and judges eyes and smiles. */
    private val faces by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .build(),
        )
    }

    /** Blocking; never on the main thread. */
    fun measure(open: () -> InputStream?): ShotMetrics {
        val bitmap = PhotoLoader.load(open, LONG_EDGE)
        try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return PixelStats.of(pixels, bitmap.width, bitmap.height)
                .copy(faces = looks(bitmap))
        } finally {
            bitmap.recycle()
        }
    }

    /** Without an answer the shot is judged by its pixels alone. */
    private fun looks(bitmap: Bitmap): List<FaceLook> = runCatching {
        Tasks.await(faces.process(InputImage.fromBitmap(bitmap, 0)), 4, TimeUnit.SECONDS)
            .map { face ->
                val left = face.leftEyeOpenProbability
                val right = face.rightEyeOpenProbability
                FaceLook(
                    eyesOpen = if (left == null || right == null) null else minOf(left, right),
                    smile = face.smilingProbability,
                )
            }
    }.getOrDefault(emptyList())

    fun close() {
        runCatching { faces.close() }
    }

    private companion object {
        const val LONG_EDGE = 1280
    }
}
