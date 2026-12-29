package com.customcamera.app.coach.match

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.customcamera.app.coach.detectors.PrimarySubjectSelector
import com.customcamera.app.coach.effects.PhotoLoader
import com.customcamera.app.coach.model.Box
import com.customcamera.app.coach.model.ContentFrame
import com.customcamera.app.coach.model.Subject
import com.customcamera.app.coach.model.SubjectKind
import com.customcamera.app.coach.model.ViewSize
import com.customcamera.app.coach.scene.FrameStats
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions

/** Loads a picked photo or bundled preset, finds its main subject and measures its light. Blocking. */
object MatchReferenceLoader {

    data class Loaded(val reference: MatchReference, val bitmap: Bitmap)

    private const val LONG_EDGE = 1280
    private const val TAG = "MatchReference"

    fun load(context: Context, uri: Uri): Loaded? {
        val resolver = context.contentResolver
        val bitmap = runCatching {
            PhotoLoader.load({ resolver.openInputStream(uri) }, LONG_EDGE)
        }.onFailure { Log.w(TAG, "Reference photo could not be decoded", it) }.getOrNull() ?: return null
        return analyze(bitmap)
    }

    /** Loads a bundled portrait preset; falls back to its stored subject box if detection fails. */
    fun loadPreset(context: Context, preset: ReferencePreset): Loaded? {
        val bitmap = runCatching {
            PhotoLoader.load({ context.assets.open(preset.asset) }, LONG_EDGE)
        }.onFailure { Log.w(TAG, "Preset ${preset.id} could not be decoded", it) }.getOrNull() ?: return null
        return analyze(bitmap, fallbackSubject = preset.fallbackSubject, fallbackKind = preset.kind)
    }

    private fun analyze(
        bitmap: Bitmap,
        fallbackSubject: Box? = null,
        fallbackKind: SubjectKind = SubjectKind.FACE,
    ): Loaded {
        val view = ViewSize(bitmap.width.toFloat(), bitmap.height.toFloat())
        val candidates = ArrayList<Subject>()

        val faceDetector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
                .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                .build(),
        )
        val objectDetector = ObjectDetection.getClient(
            ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
                .build(),
        )
        try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val faces = runCatching { Tasks.await(faceDetector.process(image)) }.getOrElse {
                Log.w(TAG, "Reference face detection failed", it)
                emptyList()
            }
            faces.forEach { face ->
                val r = face.boundingBox
                candidates += Subject(
                    box = Box(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat()),
                    kind = SubjectKind.FACE,
                    confidence = 1f,
                )
            }
            val objects = runCatching { Tasks.await(objectDetector.process(image)) }.getOrElse {
                Log.w(TAG, "Reference object detection failed", it)
                emptyList()
            }
            objects.forEach { obj ->
                val r = obj.boundingBox
                candidates += Subject(
                    box = Box(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat()),
                    kind = SubjectKind.OBJECT,
                    confidence = obj.labels.maxOfOrNull { it.confidence } ?: 1f,
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Reference analysis failed", e)
        } finally {
            runCatching { faceDetector.close() }
            runCatching { objectDetector.close() }
        }

        val subject = PrimarySubjectSelector().select(candidates, view)
        val reference = if (subject != null) {
            val whole = Box(0f, 0f, view.width, view.height)
            MatchReference(
                aspect = view.width / view.height,
                subject = ContentFrame.toNormalized(subject.box, whole),
                kind = subject.kind,
                light = FrameStats.ofBitmap(bitmap),
            )
        } else {
            MatchReference(
                aspect = view.width / view.height,
                subject = fallbackSubject,
                kind = fallbackSubject?.let { fallbackKind },
                light = FrameStats.ofBitmap(bitmap),
            )
        }
        return Loaded(reference, bitmap)
    }
}
