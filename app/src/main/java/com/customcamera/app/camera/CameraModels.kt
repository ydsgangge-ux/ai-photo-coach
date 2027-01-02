package com.customcamera.app.camera

import android.graphics.Matrix
import android.graphics.RectF
import android.net.Uri
import com.customcamera.app.core.AspectOption
import com.customcamera.app.core.CaptureMode
import com.customcamera.app.core.FlashOption
import com.customcamera.app.core.LensMath
import com.customcamera.app.core.PeakingMask
import com.customcamera.app.core.PipCorner
import com.customcamera.app.core.ScanContent
import com.customcamera.app.core.SlowMotionOption

/**
 * One real lens the user can pick. A logical multi-camera container and a
 * physical sub-lens are separate entries: [physicalCameraId] is set only when
 * the lens must be bound through its owning logical camera, while
 * [standaloneCameraId] is set when the lens is an independently openable
 * Camera2 camera id.
 */
data class LensDescriptor(
    /** Globally unique lens key: standalone id or "logical#physical". */
    val key: String,
    /** Owning logical camera id (the camera itself for a standalone camera). */
    val logicalCameraId: String,
    /** Physical camera id inside [logicalCameraId]; null for standalone binding. */
    val physicalCameraId: String? = null,
    /** Independently openable camera id; null for logical-only physical lenses. */
    val standaloneCameraId: String? = null,
    val isFront: Boolean = false,
    val equivalentFocalMm: Int? = null,
    val category: LensMath.LensCategory = LensMath.LensCategory.UNKNOWN,
    val isPhysicalLens: Boolean = false,
    val selectable: Boolean = false,
    val focalLengthMm: Float? = null,
    val sensorWidthMm: Float? = null,
    val sensorHeightMm: Float? = null,
    val availableApertures: List<Float> = emptyList(),
    val minimumFocusDistance: Float? = null,
    val manualSensorSupported: Boolean = false,
    /** True when the logical camera exposes physical sub-cameras. */
    val isLogicalMultiCamera: Boolean = false,
    val hasFlash: Boolean = false,
    /** Physical camera ids reported by this logical camera. */
    val physicalCameraIds: List<String> = emptyList(),
    /** Optical zoom relative to the main camera, only when both focal lengths are known. */
    val opticalZoom: Float? = null,
    /** Why the lens cannot be selected, or why its metadata is incomplete. */
    val unavailableReason: String? = null,
) {
    /** How the camera is bound: standalone id filter or logical + physical id. */
    val selection: LensSelection
        get() = when {
            standaloneCameraId != null -> LensSelection.Standalone(standaloneCameraId)
            physicalCameraId != null -> LensSelection.Physical(logicalCameraId, physicalCameraId)
            else -> LensSelection.Standalone(logicalCameraId)
        }

    /** True for a logical multi-camera container that has physical children. */
    val isLogicalContainer: Boolean
        get() = !isPhysicalLens && physicalCameraId == null && physicalCameraIds.isNotEmpty()

    /** Selector type reported in diagnostics. */
    val selectorType: String
        get() = when {
            standaloneCameraId != null -> "camera-id-filter"
            physicalCameraId != null -> "camera-id-filter+physical-id"
            else -> "default-facing"
        }

    /** Kept for callers that still read the logical camera id. */
    val cameraId: String get() = logicalCameraId

    /** Stable key persisted by the lens picker. */
    val selectionId: String get() = key
}

/** What the user asked the camera to bind. */
sealed interface LensSelection {
    val key: String?
        get() = when (this) {
            is Default -> null
            is Standalone -> cameraId
            is Physical -> "$logicalCameraId#$physicalCameraId"
        }

    data class Default(val front: Boolean) : LensSelection
    data class Standalone(val cameraId: String) : LensSelection
    data class Physical(val logicalCameraId: String, val physicalCameraId: String) : LensSelection
}

/** Hardware limits for Pro mode, read from Camera2 characteristics. */
data class ManualCapabilities(
    val manualSensor: Boolean,
    val isoRange: IntRange?,
    val exposureRangeNs: LongRange?,
    /** Closest focus distance in diopters; 0 means fixed focus. */
    val minFocusDiopters: Float,
    val awbModes: List<Int>,
) {
    val manualFocus: Boolean get() = minFocusDiopters > 0f

    companion object {
        val NONE = ManualCapabilities(false, null, null, 0f, emptyList())
    }
}

/** User-chosen Pro-mode values; null fields stay on auto. */
data class ManualSettings(
    val iso: Int? = null,
    val exposureNs: Long? = null,
    /** CaptureRequest.CONTROL_AWB_MODE_* value. */
    val awbMode: Int = AWB_AUTO,
    val focusDiopters: Float? = null,
) {
    val isAllAuto: Boolean get() = iso == null && exposureNs == null && awbMode == AWB_AUTO && focusDiopters == null

    companion object {
        /** CaptureRequest.CONTROL_AWB_MODE_AUTO */
        const val AWB_AUTO = 1
    }
}

/** Live auto-exposure readings from the preview stream. */
data class LiveExposure(val iso: Int, val exposureNs: Long, val focusDiopters: Float)

enum class RecordingStatus { IDLE, RECORDING, PAUSED }

/** Snapshot of everything the viewfinder UI renders. */
data class CameraState(
    val ready: Boolean = false,
    val mode: CaptureMode = CaptureMode.PHOTO,
    val availableModes: List<CaptureMode> = CaptureMode.available(emptySet()),
    val lenses: List<LensDescriptor> = emptyList(),
    val currentCameraId: String? = null,
    /** Actual bound logical Camera2 id (the parent logical camera for a physical lens). */
    val currentLogicalCameraId: String? = null,
    /** Physical camera id passed to CameraX when a physical lens is locked; null otherwise. */
    val currentPhysicalCameraId: String? = null,
    /** Key of the lens that is actually bound. */
    val currentLensKey: String? = null,
    /** Physical camera id reported by CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID. */
    val activePhysicalCameraId: String? = null,
    val activeLensMode: ActiveLensMode = ActiveLensMode.UNKNOWN,
    val diagnostics: LensDiagnostics = LensDiagnostics(),
    val isFront: Boolean = false,
    val hasFlashUnit: Boolean = false,
    val flash: FlashOption = FlashOption.OFF,
    val aspect: AspectOption = AspectOption.RATIO_4_3,
    val hdrAvailable: Boolean = false,
    val hdrEnabled: Boolean = false,
    val zoomRatio: Float = 1f,
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    val evIndex: Int = 0,
    val evMin: Int = 0,
    val evMax: Int = 0,
    val evStep: Float = 0f,
    val manualCapabilities: ManualCapabilities = ManualCapabilities.NONE,
    val manual: ManualSettings = ManualSettings(),
    val recording: RecordingStatus = RecordingStatus.IDLE,
    val recordingNanos: Long = 0L,
    val focusLocked: Boolean = false,
    /** Highest torch strength level of the bound camera; 0 when strength is not adjustable. */
    val torchStrengthMax: Int = 0,
    /** Current torch strength level (1..[torchStrengthMax]); meaningful only when adjustable. */
    val torchStrength: Int = 0,
    /** DUAL mode layout. */
    val pipCorner: PipCorner = PipCorner.DEFAULT,
    val dualFrontMain: Boolean = false,
    /** The binding includes the focus-peaking analyzer (false e.g. with RAW or after a fallback). */
    val peakingAvailable: Boolean = false,
    /** The binding includes the live photography coach analyzer. */
    val coachAvailable: Boolean = false,
    /** VIDEO binding includes a still-capture stream, so photos can be taken while recording. */
    val snapshotAvailable: Boolean = false,
    /** The bound still capture writes RAW (DNG) + JPEG. */
    val rawActive: Boolean = false,
    /** The bound still capture writes Ultra HDR (JPEG_R) photos. */
    val ultraHdrActive: Boolean = false,
    /** Shots started in the running burst; 0 when no burst is running. */
    val burstShots: Int = 0,
    /** Selectable slow-motion recipes for the bound camera (hardware rates + software fallback). */
    val slowMotionOptions: List<SlowMotionOption> = emptyList(),
    /** Active slow-motion recipe; null outside SLOWMO mode. */
    val slowMotionOption: SlowMotionOption? = null,
    /** True when the current SLOWMO binding uses a CameraX high-speed session. */
    val slowMotionHardware: Boolean = false,
    /** True while a software slow-motion clip is being re-timed and published. */
    val slowMotionExporting: Boolean = false,
) {
    val evSupported: Boolean get() = evMax > evMin
    val torchStrengthAdjustable: Boolean get() = torchStrengthMax > 1
}

/** One-shot notifications from the controller to the UI. */
sealed class CameraEvent {
    /** Sensor exposure started; the UI plays the shutter animation/sound now. */
    /** The sensor started exposing a still; [burst] marks shots of a long-press burst. */
    data class CaptureStarted(val burst: Boolean = false) : CameraEvent()
    data class PhotoSaved(val uri: Uri?) : CameraEvent()
    data class VideoSaved(val uri: Uri) : CameraEvent()
    data class Error(val message: String, val cause: Throwable? = null) : CameraEvent()
    data class FocusResult(val success: Boolean) : CameraEvent()

    /** Barcodes found in the latest frame, with boxes in PreviewView coordinates. */
    data class BarcodesDetected(val results: List<DetectedCode>) : CameraEvent()
    data class HistogramUpdated(val histogram: com.customcamera.app.core.Histogram) : CameraEvent()

    /**
     * In-focus edges of the latest analysis frame. [mask] is upright; [toPreview]
     * maps mask cell coordinates onto PreviewView coordinates.
     */
    data class FocusPeakingUpdated(val mask: PeakingMask, val toPreview: Matrix) : CameraEvent()

    /** Fallback happened: the requested camera failed and another was bound. */
    data class CameraFallback(val failedCameraId: String?, val boundCameraId: String) : CameraEvent()

    /** A requested physical lens could not be bound; the owning logical camera was used instead. */
    data class LensFallback(val requestedKey: String, val boundKey: String, val reason: String?) : CameraEvent()

    /** Hardware high-speed slow motion was unavailable or failed to bind; software fallback is active. */
    data object SlowMotionFallback : CameraEvent()
}

data class DetectedCode(val content: ScanContent, val box: RectF?)
