package com.customcamera.app.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.RectF
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.location.Location
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Rational
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState as XCameraState
import androidx.camera.core.CompositionSettings
import androidx.camera.core.ConcurrentCamera
import androidx.camera.core.DynamicRange
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ExperimentalZeroShutterLag
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.MirrorMode
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.ExperimentalPersistentRecording
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.HighSpeedVideoSessionConfig
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.PendingRecording
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.camera.view.TransformExperimental
import androidx.camera.view.transform.CoordinateTransform
import androidx.camera.view.transform.ImageProxyTransformFactory
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import com.customcamera.app.BuildConfig
import com.customcamera.app.R
import com.customcamera.app.coach.CoachEngine
import com.customcamera.app.coach.portrait.PortraitLens
import com.customcamera.app.core.AspectOption
import com.customcamera.app.core.BarcodeDecoder
import com.customcamera.app.core.CaptureMode
import com.customcamera.app.core.Composition
import com.customcamera.app.core.ExtensionIds
import com.customcamera.app.core.FlashOption
import com.customcamera.app.core.FocusPeaking
import com.customcamera.app.core.Histogram
import com.customcamera.app.core.LensMath
import com.customcamera.app.core.MediaNaming
import com.customcamera.app.core.PhotoQualityOption
import com.customcamera.app.core.PipCorner
import com.customcamera.app.core.PipLayout
import com.customcamera.app.core.ScanContent
import com.customcamera.app.core.SlowMotionOption
import com.customcamera.app.core.VideoQualityOption
import com.customcamera.app.gallery.MediaStoreHelper
import com.customcamera.app.gallery.SlowMotionExporter
import com.customcamera.app.settings.AppSettings
import com.customcamera.app.util.await
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.Date
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Owns the CameraX session for the viewfinder.
 *
 * Responsibilities: provider/extension initialisation, choosing and binding a
 * camera (with automatic fallback to other cameras when one fails — the
 * original purpose of this project), per-mode use-case composition, manual
 * Camera2 controls, still capture, recording and frame analysis.
 *
 * All public methods must be called on the main thread.
 */
@OptIn(
    ExperimentalCamera2Interop::class,
    TransformExperimental::class,
    ExperimentalZeroShutterLag::class,
    ExperimentalGetImage::class,
    ExperimentalPersistentRecording::class,
)
class CameraController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
    private val settings: AppSettings,
) {
    private val _state = MutableStateFlow(CameraState())
    val state: StateFlow<CameraState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<CameraEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<CameraEvent> = _events.asSharedFlow()

    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val ioExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var provider: ProcessCameraProvider? = null
    private var extensions: ExtensionsManager? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var videoConfig: VideoConfig? = null
    private var analysis: ImageAnalysis? = null
    private var recording: Recording? = null

    /** Software slow-motion source clip (cache file) while recording / before export. */
    private var slowMoRecordingFile: File? = null
    @Volatile private var slowMoExportInput: File? = null
    @Volatile private var slowMoExportOutput: File? = null
    /** User's slow-motion choice within the session; null = hardware if available, else software. */
    private var preferredSlowMoFps: Int? = null
    private var lastSlowMoFallbackKey: String? = null
    @Volatile private var released = false

    private var zoomObserver: Observer<ZoomState>? = null
    private var cameraStateObserver: Observer<XCameraState>? = null
    private var observedInfo: CameraInfo? = null

    /** Explicit lens from the lens picker; null = platform default for the facing. */
    private var requestedLens: LensSelection? = null
    /** Latest discovered inventory (real lenses + diagnostics source). */
    private var inventory: LensInventory = LensInventory.EMPTY
    /** Actual bound lens descriptor and selector type (truth for UI/diagnostics). */
    private var boundLens: LensDescriptor? = null
    private var boundSelectorType: String? = null
    private var lastRequestedLensKey: String? = null
    private var lastSwitchFailure: String? = null
    @Volatile private var activePhysicalId: String? = null
    private var targetRotation: Int = Surface.ROTATION_0

    /**
     * True while the viewfinder window is wider than tall (large screens, landscape
     * multi-window). The ViewPort ratio is expressed in display coordinates, so a
     * landscape window needs the long side horizontal or the crop comes out portrait.
     */
    private var landscapeWindow = false

    /** Owner of the current DUAL session; replaced on every DUAL bind (see [SessionLifecycleOwner]). */
    private var dualOwner: SessionLifecycleOwner? = null

    /** Display rotation (Surface.ROTATION_*) at the last bind; the DUAL composition is laid out in display orientation. */
    private var displayRotation = Surface.ROTATION_0
    private val liveExposure = AtomicReference<LiveExposure?>()

    /** Screen-flash implementation supplied by the activity (front cameras without a flash unit). */
    var screenFlash: ImageCapture.ScreenFlash? = null

    /** On-device live photography coach (ML Kit subject detection + framing rules). */
    val coach = CoachEngine(context)

    /** Whether the live coach was bound into the current camera session. */
    private var boundCoach = false

    /**
     * Whether the histogram analyzer should run in photo/pro modes. Takes effect
     * on the next bind; callers follow a change with [refreshFromSettings].
     */
    var histogramEnabled: Boolean = false

    /** Whether Pro mode binds frame analysis for focus peaking (the setting); see [histogramEnabled]. */
    var focusPeakingEnabled: Boolean = false

    /** Whether the current binding includes peaking analysis (set while building use cases). */
    private var boundPeaking = false

    /** Facing to restore when leaving DUAL (DUAL reports the main camera's facing). */
    private var nonDualFront = false
    private var insetCameraInfo: CameraInfo? = null
    private var insetStateObserver: Observer<XCameraState>? = null
    /**
     * Read on the analysis thread: peaking is only computed while focus is
     * manual, so the analysis use case can stay bound as focus switches modes.
     */
    @Volatile private var peakingActive = false

    /** Front/back cameras the device can stream concurrently (DUAL mode), or null. */
    private var dualPair: DualPair? = null

    private data class DualPair(val back: CameraInfo, val front: CameraInfo)

    /** Actual Camera2 result of one bind attempt. */
    private data class BindResult(
        val logicalCameraId: String,
        val physicalCameraId: String?,
        val lensKey: String?,
        val selectorType: String,
        val lens: LensDescriptor?,
    )

    /** Identifies a VideoCapture configuration so it is only rebuilt when it changes. */
    private data class VideoConfig(
        val quality: VideoQualityOption,
        val hdr: Boolean,
        val stabilization: Boolean,
        val mirror: Boolean,
        val dual: Boolean,
        val physicalId: String?,
        val targetFps: Int? = null,
    )

    /** High-speed capabilities and the software fallback for one camera/lens. */
    private data class SlowMotionPlan(
        val options: List<SlowMotionOption>,
        val hardwareQualities: Map<String, Quality>,
        val supports60: Boolean,
    )

    /** Slow-motion fields published into [CameraState] by [publishBound]. */
    private data class SlowMotionUi(
        val options: List<SlowMotionOption>,
        val option: SlowMotionOption?,
        val hardware: Boolean,
    )

    /**
     * Initialises CameraX and binds the first camera.
     *
     * @return false if no camera could be bound at all.
     */
    suspend fun start(mode: CaptureMode, front: Boolean, cameraId: String?, flash: FlashOption, aspect: AspectOption, hdr: Boolean): Boolean {
        HiddenCameraSupport.configure(context)
        val p = ProcessCameraProvider.getInstance(context).await()
        provider = p
        loadExtensionsInBackground(p)
        val discovered = LensDiscovery.discover(context, p)
        inventory = discovered
        lastSwitchFailure = null
        // Restore a saved lens key only when discovery still reports it as a selectable real lens.
        val savedLens = cameraId?.let { key -> discovered.lenses.firstOrNull { it.key == key && it.selectable } }
        requestedLens = savedLens?.selection
        dualPair = findDualPair(p)
        nonDualFront = front
        _state.update {
            it.copy(
                mode = mode,
                isFront = front,
                // The saved flash is the photo setting; video/scan start with the torch off.
                flash = flashFor(mode, flash),
                aspect = aspect,
                hdrEnabled = hdr,
                lenses = discovered.lenses,
                diagnostics = discovered.toDiagnostics(),
                pipCorner = settings.pipCorner,
                dualFrontMain = settings.dualFrontMain,
                manual = savedManual(),
            )
        }
        return bind()
    }

    /** A back + front pair from the platform's concurrent-camera combinations, if any. */
    private fun findDualPair(p: ProcessCameraProvider): DualPair? = runCatching {
        p.availableConcurrentCameraInfos.firstNotNullOfOrNull { combo ->
            val back = combo.firstOrNull { it.lensFacing == CameraSelector.LENS_FACING_BACK }
            val front = combo.firstOrNull { it.lensFacing == CameraSelector.LENS_FACING_FRONT }
            if (back != null && front != null) DualPair(back, front) else null
        }
    }.onFailure { Log.w(TAG, "Concurrent camera query failed", it) }.getOrNull()

    /** Modes offered for a camera with [supported] extensions. */
    private fun modesFor(supported: Set<Int>) = CaptureMode.available(supported, dualSupported = dualPair != null)

    /** Pro values saved by a previous session ([persistManual]). */
    private fun savedManual() = ManualSettings(
        iso = settings.proIso,
        exposureNs = settings.proExposureNs,
        awbMode = settings.proAwb ?: ManualSettings.AWB_AUTO,
        focusDiopters = settings.proFocusDiopters,
    )

    private fun persistManual(m: ManualSettings) {
        settings.proIso = m.iso
        settings.proExposureNs = m.exposureNs
        settings.proAwb = m.awbMode.takeIf { it != ManualSettings.AWB_AUTO }
        settings.proFocusDiopters = m.focusDiopters
    }

    /**
     * Extension discovery can block for tens of seconds (on some Samsung builds
     * the framework extension proxy times out ~2 s per query), and both
     * ExtensionsManager initialisation and isExtensionAvailable() block their
     * calling thread. All of it therefore runs on a background thread, results
     * are cached per camera, and the main thread only ever reads the cache.
     */
    private fun loadExtensionsInBackground(p: ProcessCameraProvider) {
        val selectors: Map<String, CameraSelector> = buildMap {
            put(DEFAULT_BACK_KEY, CameraSelector.DEFAULT_BACK_CAMERA)
            put(DEFAULT_FRONT_KEY, CameraSelector.DEFAULT_FRONT_CAMERA)
            p.availableCameraInfos.forEach { info -> idOf(info).let { id -> put(id, selectorForId(id)) } }
        }
        extensionExecutor.execute {
            val manager = runCatching { ExtensionsManager.getInstanceAsync(context, p).get(EXTENSION_INIT_TIMEOUT_S, TimeUnit.SECONDS) }
                .onFailure { Log.w(TAG, "Extensions unavailable", it) }
                .getOrNull() ?: return@execute
            val cache = selectors.mapValues { (_, selector) ->
                listOf(ExtensionIds.NIGHT, ExtensionIds.BOKEH, ExtensionIds.HDR).filter { mode ->
                    runCatching { manager.isExtensionAvailable(selector, mode) }.getOrDefault(false)
                }.toSet()
            }
            if (BuildConfig.DEBUG) Log.d(TAG, "Extension availability: $cache")
            mainExecutor.execute {
                extensions = manager
                extensionCache = cache
                refreshExtensionAvailability()
            }
        }
    }

    /** Recomputes extension-backed modes for the bound camera without rebinding it. */
    private fun refreshExtensionAvailability() {
        val supported = supportedExtensions(boundExtensionKey ?: return)
        _state.update {
            it.copy(
                availableModes = modesFor(supported),
                hdrAvailable = ExtensionIds.HDR in supported && it.mode == CaptureMode.PHOTO,
            )
        }
        // HDR was requested before extensions were known: rebind once so it takes effect.
        val st = _state.value
        if (st.hdrEnabled && st.hdrAvailable && recording == null) rebind()
    }

    /**
     * Cached extension modes for a camera key (Camera2 id or default-facing key); never blocks.
     * Physical sub-lens keys are never cached: CameraX extensions bind to the logical camera,
     * so selecting a physical lens hides extension modes instead of breaking normal capture.
     */
    private fun supportedExtensions(key: String): Set<Int> =
        if (key.contains('#')) emptySet() else extensionCache[key].orEmpty()

    private fun selectorForId(cameraId: String): CameraSelector =
        CameraSelector.Builder().addCameraFilter { list -> list.filter { idOf(it) == cameraId } }.build()

    private val extensionExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var extensionCache: Map<String, Set<Int>> = emptyMap()

    /** Extension-cache key of the currently bound camera. */
    private var boundExtensionKey: String? = null

    // ---------------------------------------------------------------------
    // Binding
    // ---------------------------------------------------------------------

    private fun rebind(): Boolean = provider?.let { bind() } ?: false

    /**
     * Binds the requested camera, falling back to a reduced configuration and
     * then to every other camera (same facing first) if binding fails.
     */
    private fun bind(): Boolean {
        val p = provider ?: return false
        // A rebind replaces the ImageCapture a running burst is chained to.
        if (burstRunning) {
            burstRunning = false
            _state.update { it.copy(burstShots = 0) }
        }
        val st = _state.value
        val infos = p.availableCameraInfos
        if (infos.isEmpty()) {
            emit(CameraEvent.Error(context.getString(R.string.error_no_camera)))
            return false
        }
        if (st.mode == CaptureMode.DUAL) {
            try {
                bindDual(p, st)
                return true
            } catch (e: Exception) {
                // Concurrent streaming is advertised but failed (camera busy, unsupported
                // stream combination…): drop to single-camera video rather than show nothing.
                Log.w(TAG, "Dual camera bind failed", e)
                emit(CameraEvent.Error(context.getString(R.string.error_dual_unavailable), e))
                _state.update { it.copy(mode = CaptureMode.VIDEO) }
                return bind()
            }
        }
        val requested = requestedLens
        val requestedDescriptor = requested?.let { sel -> inventory.lenses.firstOrNull { it.selection == sel } }
        val facing = requestedDescriptor?.isFront ?: when (requested) {
            is LensSelection.Default -> requested.front
            else -> st.isFront
        }
        val requestedKey = requested?.key ?: if (requested is LensSelection.Default) "default-${requested.front}" else "default-$facing"
        lastRequestedLensKey = requestedKey
        // Never filter physical ids through availableCameraInfos: candidates come from the
        // discovered inventory and physical selections are resolved by bindTo().
        val candidates = LensBinding.candidates(requested, inventory, facing, allowOtherFacing = recording == null)

        var lastError: Throwable? = null
        val failures = mutableListOf<String>()
        for (selection in candidates) {
            // Full config, then without frame analysis (an extra YUV stream is the most common
            // reason a combination is rejected, e.g. Pro + RAW + peaking), then safe mode.
            for ((safeMode, allowAnalysis) in listOf(false to true, false to false, true to false)) {
                try {
                    val result = bindTo(p, selection, st, safeMode, allowAnalysis)
                    if (selection != requested || LensBinding.isMismatch(requested, result.lens)) {
                        val boundKey = result.lens?.key ?: result.logicalCameraId
                        val reason = failures.lastOrNull() ?: lastError?.message
                        lastSwitchFailure = reason
                        // The fallback becomes the effective selection so the UI, persistence and
                        // the next rebind all reflect the lens that is really bound.
                        requestedLens = selection
                        _state.update {
                            it.copy(
                                diagnostics = it.diagnostics.copy(
                                    requestedLensKey = requestedKey,
                                    lastSwitchFailure = reason,
                                ),
                            )
                        }
                        updateDiagnostics(_state.value.diagnostics)
                        if (requested is LensSelection.Physical) {
                            emit(CameraEvent.LensFallback(requestedKey, boundKey, reason))
                        } else {
                            emit(CameraEvent.CameraFallback(requested?.key, boundKey))
                        }
                    }
                    return true
                } catch (e: Exception) {
                    lastError = e
                    if (st.mode == CaptureMode.SLOWMO) {
                        slowMoDiag("bind fail safe=$safeMode analysis=$allowAnalysis: " + e)
                    }
                    if (selection == requested) {
                        failures += "${selection?.key ?: "default"} failed: ${e.message ?: e.javaClass.simpleName}"
                    }
                    Log.w(TAG, "Bind failed for camera=${selection?.key ?: "default"} safe=$safeMode analysis=$allowAnalysis", e)
                }
            }
        }
        val failure = failures.lastOrNull() ?: lastError?.message
        lastSwitchFailure = failure
        _state.update {
            it.copy(
                ready = false,
                diagnostics = it.diagnostics.copy(requestedLensKey = requestedKey, lastSwitchFailure = failure),
            )
        }
        updateDiagnostics(_state.value.diagnostics)
        emit(CameraEvent.Error(context.getString(R.string.error_camera_open_failed), lastError))
        return false
    }

    /**
     * Binds one lens selection. In [safeMode] optional features (analysis, Ultra HDR,
     * RAW, ZSL, extensions, HDR video) are dropped to maximise compatibility.
     */
    private fun bindTo(
        p: ProcessCameraProvider,
        selection: LensSelection?,
        st: CameraState,
        safeMode: Boolean,
        allowAnalysis: Boolean,
    ): BindResult {
        val physicalId: String?
        val facingFront: Boolean
        val baseSelector: CameraSelector
        val selectorType: String
        val extensionKey: String
        var parentInfo: CameraInfo? = null
        when (selection) {
            null, is LensSelection.Default -> {
                facingFront = (selection as? LensSelection.Default)?.front ?: st.isFront
                physicalId = null
                baseSelector = CameraSelector.Builder()
                    .requireLensFacing(if (facingFront) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK)
                    .build()
                selectorType = "default-facing"
                extensionKey = if (facingFront) DEFAULT_FRONT_KEY else DEFAULT_BACK_KEY
            }
            is LensSelection.Standalone -> {
                val cameraId = selection.cameraId
                val info = p.availableCameraInfos.firstOrNull { idOf(it) == cameraId }
                    ?: throw IllegalStateException("Camera $cameraId not exposed by CameraX")
                parentInfo = info
                physicalId = null
                facingFront = isFront(info)
                baseSelector = CameraSelector.Builder()
                    .addCameraFilter { list -> list.filter { idOf(it) == cameraId } }
                    .build()
                selectorType = "camera-id-filter"
                extensionKey = cameraId
            }
            is LensSelection.Physical -> {
                val logicalId = selection.logicalCameraId
                val info = p.availableCameraInfos.firstOrNull { idOf(it) == logicalId }
                    ?: throw IllegalStateException("Logical camera $logicalId not exposed by CameraX")
                parentInfo = info
                physicalId = selection.physicalCameraId
                facingFront = isFront(info)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                    throw IllegalStateException("Physical camera binding requires API 28+")
                }
                baseSelector = CameraSelector.Builder()
                    .addCameraFilter { list -> list.filter { idOf(it) == logicalId } }
                    .setPhysicalCameraId(selection.physicalCameraId)
                    .build()
                selectorType = "camera-id-filter+physical-id"
                extensionKey = selection.key ?: logicalId
            }
        }
        // For a physical lens baseInfo must be the owning logical CameraInfo.
        val baseInfo = parentInfo ?: baseSelector.filter(p.availableCameraInfos).firstOrNull()
            ?: throw IllegalStateException("No camera matches ${selection?.key ?: "default facing"}")

        val ext = extensions
        val supportedExtensions = supportedExtensions(extensionKey)

        // Extension modes that disappeared on this camera fall back to PHOTO.
        var mode = st.mode
        if (mode.extensionMode != null && mode.extensionMode !in supportedExtensions) mode = CaptureMode.PHOTO
        val extensionMode: Int? = when {
            // CameraX extensions do not support binding a physical sub-camera directly.
            safeMode || physicalId != null -> null
            mode.extensionMode != null -> mode.extensionMode
            mode == CaptureMode.PHOTO && st.hdrEnabled && ExtensionIds.HDR in supportedExtensions -> ExtensionIds.HDR
            else -> null
        }
        val selector = if (extensionMode != null && ext != null) ext.getExtensionEnabledCameraSelector(baseSelector, extensionMode) else baseSelector

        val slowMoPlan = if (mode == CaptureMode.SLOWMO) slowMotionPlan(baseInfo, physicalId) else null
        val slowMoSelected = slowMoPlan?.let { SlowMotionOption.select(it.options, preferredSlowMoFps) }
        val forceSoftwareSlowMo = mode == CaptureMode.SLOWMO && (safeMode || !allowAnalysis)
        val hardwareOption = slowMoSelected?.takeIf { it.hardware && !forceSoftwareSlowMo }
        if (mode == CaptureMode.SLOWMO && slowMoPlan != null && hardwareOption != null) {
            val quality = slowMoPlan.hardwareQualities[hardwareOption.id]
                ?: throw IllegalStateException("Missing high-speed quality for ${hardwareOption.id}")
            p.unbindAll()
            closeDualOwner()
            coach.clearOutputs()
            // High-speed sessions forbid resolution selectors/frame rates on Preview and
            // mirror/frame-rate settings on VideoCapture, so build both minimally.
            val previewBuilder = Preview.Builder()
            if (physicalId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Camera2Interop.Extender(previewBuilder).setPhysicalCameraId(physicalId)
            }
            val preview = previewBuilder.build().also {
                it.surfaceProvider = previewView.surfaceProvider
                if (physicalId != null) it.setPhysicalCameraId(physicalId)
            }
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(quality, FallbackStrategy.lowerQualityOrHigherThan(quality)))
                .build()
            val videoBuilder = VideoCapture.Builder(recorder).setTargetRotation(targetRotation)
            if (physicalId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Camera2Interop.Extender(videoBuilder).setPhysicalCameraId(physicalId)
            }
            val video = videoBuilder.build().also { if (physicalId != null) it.setPhysicalCameraId(physicalId) }
            val sessionConfig = HighSpeedVideoSessionConfig.Builder(video)
                .setPreview(preview)
                .setFrameRateRange(Range(hardwareOption.fps, hardwareOption.fps))
                .setSlowMotionEnabled(true)
                .build()
            val bound = p.bindToLifecycle(lifecycleOwner, selector, sessionConfig)
            boundExtensionKey = extensionKey
            videoCapture = video
            videoConfig = null
            imageCapture = null
            analysis = null
            boundPeaking = false
            boundCoach = false
            val logicalId = idOf(baseInfo)
            val lens = LensBinding.resolveDescriptor(inventory, selection, logicalId, physicalId)
            val result = BindResult(logicalId, physicalId, lens?.key, selectorType, lens)
            publishBound(
                bound, baseInfo, mode, facingFront, supportedExtensions,
                manualAllowed = false, result = result,
                slowMotion = SlowMotionUi(slowMoPlan.options, hardwareOption, hardware = true),
            )
            lastSlowMoFallbackKey = null
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "Bound high-speed camera=$logicalId lens=${result.lensKey} physical=$physicalId fps=${hardwareOption.fps} quality=$quality")
            }
            return result
        }

        var slowMoSoftwareTargetFps: Int? = null
        var slowMoActiveOption: SlowMotionOption? = null
        if (mode == CaptureMode.SLOWMO && slowMoPlan != null) {
            val selectedHardware = slowMoSelected?.hardware == true
            val attempt0 = !safeMode && allowAnalysis
            slowMoSoftwareTargetFps = when {
                safeMode -> null
                selectedHardware -> if (slowMoPlan.supports60) 60 else null
                attempt0 -> if (slowMoPlan.supports60) 60 else null
                else -> null
            }
            slowMoActiveOption = SlowMotionOption.software(slowMoSoftwareTargetFps ?: 30)
        }

        // A persistent recording keeps running across unbind/rebind of its VideoCapture.
        p.unbindAll()
        closeDualOwner()
        coach.clearOutputs()

        val useCases = buildUseCases(
            mode, baseInfo, extensionMode, baseSelector, facingFront, safeMode, allowAnalysis, physicalId,
            slowMotion = mode == CaptureMode.SLOWMO, slowMotionTargetFps = slowMoSoftwareTargetFps,
        )
        val (shortSide, longSide) = if (mode == CaptureMode.VIDEO || mode == CaptureMode.MOTION || mode == CaptureMode.SLOWMO) 9 to 16 else st.aspect.width to st.aspect.height
        val ratio = if (landscapeWindow) Rational(longSide, shortSide) else Rational(shortSide, longSide)
        val viewPort = ViewPort.Builder(ratio, previewView.display?.rotation ?: Surface.ROTATION_0)
            .setScaleType(ViewPort.FILL_CENTER)
            .build()
        val group = UseCaseGroup.Builder().setViewPort(viewPort).apply { useCases.forEach { addUseCase(it) } }.build()
        val bound = p.bindToLifecycle(lifecycleOwner, selector, group)
        boundExtensionKey = extensionKey

        val logicalId = idOf(baseInfo)
        val lens = LensBinding.resolveDescriptor(inventory, selection, logicalId, physicalId)
        val result = BindResult(logicalId, physicalId, lens?.key, selectorType, lens)
        publishBound(
            bound, baseInfo, mode, facingFront, supportedExtensions,
            manualAllowed = extensionMode == null, result = result,
            slowMotion = if (mode == CaptureMode.SLOWMO && slowMoPlan != null) {
                SlowMotionUi(slowMoPlan.options, slowMoActiveOption, hardware = false)
            } else null,
        )
        if (mode == CaptureMode.SLOWMO && slowMoPlan != null) {
            notifySlowMotionFallback(slowMoPlan, slowMoActiveOption, logicalId, physicalId)
        }
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "Bound camera=$logicalId lens=${result.lensKey} physical=$physicalId selector=$selectorType mode=$mode ext=$extensionMode safe=$safeMode uses=${useCases.size}")
        }
        return result
    }

    /** Records a successful bind in [state] and applies flash/manual settings to it. */
    private fun publishBound(
        bound: Camera,
        info: CameraInfo,
        mode: CaptureMode,
        facingFront: Boolean,
        supportedExtensions: Set<Int>,
        manualAllowed: Boolean,
        result: BindResult,
        slowMotion: SlowMotionUi? = null,
    ): String {
        camera = bound
        val boundId = idOf(info)
        boundLens = result.lens
        boundSelectorType = result.selectorType
        activePhysicalId = null
        observeCamera(bound.cameraInfo)
        val exposure = bound.cameraInfo.exposureState
        val torchMax = runCatching {
            if (bound.cameraInfo.isTorchStrengthSupported) bound.cameraInfo.maxTorchStrengthLevel else 0
        }.getOrDefault(0)
        // Until the user picks a level, show (and keep) the device's default torch strength.
        val deviceTorch = runCatching { bound.cameraInfo.torchStrengthLevel.value }.getOrNull() ?: torchMax
        val zoomState = runCatching { bound.cameraInfo.zoomState.value }.getOrNull()
        val lockedPhysicalId = result.physicalCameraId
            ?: result.lens?.takeIf { it.isPhysicalLens }?.standaloneCameraId
        val activeMode = computeActiveLensMode(lockedPhysicalId, null, zoomState?.zoomRatio ?: _state.value.zoomRatio)
        val diagnostics = LensDiagnostics(
            apiLevel = inventory.apiLevel,
            cameraManagerIds = inventory.cameraManagerIds,
            cameraXIds = inventory.cameraXIds,
            logicalCameras = inventory.logicalCameras,
            lenses = inventory.lenses,
            hiddenCameraIds = inventory.hiddenCameraIds,
            hiddenProbe = inventory.hiddenProbe,
            requestedLensKey = lastRequestedLensKey ?: result.lensKey,
            boundLensKey = result.lensKey ?: result.logicalCameraId,
            boundLogicalCameraId = result.logicalCameraId,
            boundPhysicalCameraId = result.physicalCameraId,
            selectorType = result.selectorType,
            activePhysicalCameraId = null,
            activeLensMode = activeMode,
            lastSwitchFailure = lastSwitchFailure,
        )
        _state.update {
            it.copy(
                ready = true,
                mode = mode,
                availableModes = modesFor(supportedExtensions),
                currentCameraId = boundId,
                currentLogicalCameraId = result.logicalCameraId,
                currentPhysicalCameraId = result.physicalCameraId,
                currentLensKey = result.lensKey ?: result.logicalCameraId,
                activePhysicalCameraId = null,
                activeLensMode = activeMode,
                diagnostics = diagnostics,
                isFront = facingFront,
                hasFlashUnit = bound.cameraInfo.hasFlashUnit(),
                hdrAvailable = ExtensionIds.HDR in supportedExtensions && mode == CaptureMode.PHOTO,
                evIndex = exposure.exposureCompensationIndex,
                evMin = if (exposure.isExposureCompensationSupported) exposure.exposureCompensationRange.lower else 0,
                evMax = if (exposure.isExposureCompensationSupported) exposure.exposureCompensationRange.upper else 0,
                evStep = exposure.exposureCompensationStep.toFloat(),
                manualCapabilities = if (manualAllowed) manualCapabilitiesFor(info, result.physicalCameraId) else ManualCapabilities.NONE,
                focusLocked = false,
                torchStrengthMax = torchMax,
                torchStrength = (settings.torchLevel ?: deviceTorch).coerceIn(0, torchMax),
                peakingAvailable = boundPeaking,
                coachAvailable = boundCoach,
                snapshotAvailable = (mode == CaptureMode.VIDEO || mode == CaptureMode.MOTION) && imageCapture != null,
                rawActive = imageCapture?.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG,
                ultraHdrActive = imageCapture?.outputFormat == ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR,
                slowMotionOptions = slowMotion?.options ?: emptyList(),
                slowMotionOption = slowMotion?.option,
                slowMotionHardware = slowMotion?.hardware ?: false,
            )
        }
        updateDiagnostics(diagnostics)
        applyFlash()
        applyManual()
        coach.setMirrored(facingFront)
        coach.setLensInfo(
            focalMm = result.lens?.equivalentFocalMm,
            lensKey = result.lensKey,
            lenses = inventory.lenses
                .filter { it.selectable && !it.isFront }
                .map { PortraitLens(key = it.key, equivalentFocalMm = it.equivalentFocalMm, opticalZoom = it.opticalZoom, isFront = it.isFront) },
        )
        zoomState?.let {
            coach.setZoom(it.zoomRatio, it.maxZoomRatio, it.minZoomRatio)
        }
        coach.setEnabled(settings.coachEnabled)
        return boundId
    }

    /**
     * DUAL mode: both cameras of [dualPair] stream into one Preview and one
     * VideoCapture, composited by CameraX (OpenGL) with the second camera as an
     * inset. Recordings therefore contain the picture-in-picture at stream
     * resolution, not a screenshot of the viewfinder.
     */
    private fun bindDual(p: ProcessCameraProvider, st: CameraState) {
        val pair = dualPair ?: throw IllegalStateException("No concurrent camera pair")
        val (mainInfo, insetInfo) = if (st.dualFrontMain) pair.front to pair.back else pair.back to pair.front
        p.unbindAll()
        closeDualOwner()
        val owner = SessionLifecycleOwner(lifecycleOwner).also { dualOwner = it }
        val preview = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY).build())
            .build()
            .also { it.surfaceProvider = previewView.surfaceProvider }
        imageCapture = null
        analysis = null
        boundPeaking = false
        boundCoach = false
        coach.clearOutputs()
        val video = obtainVideoCapture(mainInfo, front = st.dualFrontMain, safeMode = true, dual = true)
        // The same UseCaseGroup goes to both cameras; CameraX composes them per CompositionSettings.
        val group = UseCaseGroup.Builder().addUseCase(preview).addUseCase(video).build()
        val configs = listOf(
            ConcurrentCamera.SingleCameraConfig(mainInfo.cameraSelector, group, PipLayout.FULL.toCameraX(), owner),
            ConcurrentCamera.SingleCameraConfig(
                insetInfo.cameraSelector, group,
                PipLayout.inset(st.pipCorner).toCameraX(), owner,
            ),
        )
        val concurrent = p.bindToLifecycle(configs)
        // Zoom, focus and torch act on the main (full-frame) camera.
        val main = concurrent.cameras.first()
        boundExtensionKey = idOf(mainInfo)
        val dualInfoId = idOf(mainInfo)
        val dualResult = BindResult(
            logicalCameraId = dualInfoId,
            physicalCameraId = null,
            lensKey = dualInfoId,
            selectorType = "concurrent-default",
            lens = inventory.lenses.firstOrNull { it.standaloneCameraId == dualInfoId && it.physicalCameraId == null },
        )
        val boundId = publishBound(main, mainInfo, CaptureMode.DUAL, st.dualFrontMain, supportedExtensions(dualInfoId), manualAllowed = false, result = dualResult)
        concurrent.cameras.getOrNull(1)?.let { observeInsetCamera(it.cameraInfo) }
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "Bound dual main=$boundId inset=${idOf(insetInfo)} corner=${st.pipCorner} rotation=$displayRotation")
        }
    }

    private fun Composition.toCameraX(): CompositionSettings = CompositionSettings.Builder()
        .setAlpha(1f)
        .setOffset(offsetX, offsetY)
        .setScale(scale, scale)
        .build()

    private fun buildUseCases(
        mode: CaptureMode,
        info: CameraInfo,
        extensionMode: Int?,
        baseSelector: CameraSelector,
        front: Boolean,
        safeMode: Boolean,
        allowAnalysis: Boolean,
        physicalId: String?,
        slowMotion: Boolean = false,
        slowMotionTargetFps: Int? = null,
    ): List<UseCase> {
        val st = _state.value
        val aspectStrategy = when {
            mode == CaptureMode.VIDEO || mode == CaptureMode.MOTION || mode == CaptureMode.SLOWMO || st.aspect == AspectOption.RATIO_16_9 -> AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
            else -> AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        }

        val previewBuilder = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(aspectStrategy).build())
        if (physicalId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Camera2Interop.Extender(previewBuilder).setPhysicalCameraId(physicalId)
        }
        if (extensionMode == null) {
            Camera2Interop.Extender(previewBuilder).setSessionCaptureCallback(liveExposureCallback)
        }
        val preview = previewBuilder.build().also {
            it.surfaceProvider = previewView.surfaceProvider
            if (physicalId != null) it.setPhysicalCameraId(physicalId)
        }
        val useCases = mutableListOf<UseCase>(preview)

        imageCapture = null
        analysis = null
        boundPeaking = false
        boundCoach = false
        when (mode) {
            CaptureMode.VIDEO, CaptureMode.MOTION, CaptureMode.SLOWMO -> {
                useCases += obtainVideoCapture(
                    info, front, safeMode, dual = false, motion = mode == CaptureMode.MOTION, physicalId = physicalId,
                    slowMotion = slowMotion, targetFps = if (mode == CaptureMode.SLOWMO) slowMotionTargetFps else null,
                )
                // Still capture while recording is an extra stream (PRIV preview + PRIV record +
                // JPEG is guaranteed from LIMITED up, but not next to 10-bit HDR everywhere), so
                // it is dropped with the other optional streams on the bind fallback ladder.
                if (mode != CaptureMode.SLOWMO && allowAnalysis && !safeMode) useCases += buildSnapshotCapture(physicalId)
            }
            CaptureMode.DUAL -> error("DUAL is bound by bindDual()")
            CaptureMode.SCAN -> useCases += buildBarcodeAnalysis(physicalId)
            else -> {
                val capture = buildImageCapture(mode, info, extensionMode, front, safeMode, physicalId)
                useCases += capture
                val analysisAllowed = allowAnalysis && !safeMode &&
                    // RAW + JPEG already uses three streams; a fourth (YUV) is not guaranteed, and
                    // RAW is the explicit choice, so analysis features yield to it.
                    capture.outputFormat != ImageCapture.OUTPUT_FORMAT_RAW_JPEG &&
                    (extensionMode == null ||
                        runCatching { extensions?.isImageAnalysisSupported(baseSelector, extensionMode) == true }.getOrDefault(false))
                val peaking = mode == CaptureMode.PRO && focusPeakingEnabled && extensionMode == null
                val coachWanted = settings.coachEnabled && analysisAllowed &&
                    (mode == CaptureMode.PHOTO || mode == CaptureMode.PRO)
                if (analysisAllowed && (histogramEnabled || peaking || coachWanted)) {
                    useCases += buildFrameAnalysis(aspectStrategy, histogramEnabled, peaking, coachWanted, physicalId)
                    boundPeaking = peaking
                    boundCoach = coachWanted
                }
            }
        }
        if (mode != CaptureMode.VIDEO && mode != CaptureMode.MOTION && mode != CaptureMode.SLOWMO && recording != null) {
            // Never drop an active persistent recording when switching mode.
            videoCapture?.let { useCases += it }
        }
        return useCases
    }

    private fun buildImageCapture(mode: CaptureMode, info: CameraInfo, extensionMode: Int?, front: Boolean, safeMode: Boolean, physicalId: String?): ImageCapture {
        val captureMode = when {
            safeMode -> ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            else -> when (settings.photoQuality) {
                PhotoQualityOption.QUALITY -> ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                PhotoQualityOption.LATENCY -> ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                PhotoQualityOption.ZERO_SHUTTER_LAG ->
                    if (info.isZslSupported && extensionMode == null) ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
                    else ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
            }
        }
        val formats = if (extensionMode == null && !safeMode) {
            runCatching { ImageCapture.getImageCaptureCapabilities(info).supportedOutputFormats }.getOrDefault(emptySet())
        } else emptySet()
        val outputFormat = when {
            mode == CaptureMode.PRO && settings.raw && ImageCapture.OUTPUT_FORMAT_RAW_JPEG in formats -> ImageCapture.OUTPUT_FORMAT_RAW_JPEG
            settings.ultraHdr && ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR in formats -> ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR
            else -> ImageCapture.OUTPUT_FORMAT_JPEG
        }
        val strategy = if (_state.value.aspect == AspectOption.RATIO_16_9) {
            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        } else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        val builder = ImageCapture.Builder()
            .setCaptureMode(captureMode)
            .setJpegQuality(settings.jpegQuality)
            .setOutputFormat(outputFormat)
            .setTargetRotation(targetRotation)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(strategy)
                    .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                    .build()
            )
        if (physicalId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Camera2Interop.Extender(builder).setPhysicalCameraId(physicalId)
        }
        return builder
            .build()
            .also {
                if (physicalId != null) it.setPhysicalCameraId(physicalId)
                if (front) it.screenFlash = screenFlash
                imageCapture = it
            }
    }

    /**
     * JPEG capture bound next to VideoCapture in VIDEO mode. Shares the video's 9:16
     * ViewPort, so snapshots frame exactly what is being recorded; CameraX picks a size
     * the session supports (typically the recording size).
     */
    private fun buildSnapshotCapture(physicalId: String?): ImageCapture {
        val builder = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setJpegQuality(settings.jpegQuality)
            .setTargetRotation(targetRotation)
            .setResolutionSelector(
                ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY).build(),
            )
        if (physicalId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Camera2Interop.Extender(builder).setPhysicalCameraId(physicalId)
        return builder.build().also {
            if (physicalId != null) it.setPhysicalCameraId(physicalId)
            imageCapture = it
        }
    }

    /** Reuses the existing VideoCapture when possible so persistent recordings survive rebinds. */
    private fun obtainVideoCapture(
        info: CameraInfo,
        front: Boolean,
        safeMode: Boolean,
        dual: Boolean,
        motion: Boolean = false,
        physicalId: String? = null,
        slowMotion: Boolean = false,
        targetFps: Int? = null,
    ): VideoCapture<Recorder> {
        val caps = Recorder.getVideoCapabilities(info)
        val config = VideoConfig(
            // Concurrent streams are limited to 720p/1440p by the platform; ask for at most FHD.
            // Motion photos keep the clip small (720p) because it is embedded in the JPEG.
            // Software slow motion also caps at FHD so 60 fps is easier to sustain.
            quality = when {
                motion -> VideoQualityOption.HD
                slowMotion && settings.videoQuality == VideoQualityOption.UHD -> VideoQualityOption.FHD
                dual && settings.videoQuality == VideoQualityOption.UHD -> VideoQualityOption.FHD
                else -> settings.videoQuality
            },
            hdr = !safeMode && !motion && !slowMotion && settings.videoHdr && DynamicRange.HLG_10_BIT in caps.supportedDynamicRanges,
            stabilization = !safeMode && !slowMotion && settings.videoStabilization && caps.isStabilizationSupported,
            mirror = settings.mirrorFront,
            dual = dual,
            physicalId = physicalId,
            targetFps = targetFps,
        )
        // DUAL takes a fresh VideoCapture on every (idle) bind: each DUAL bind is a new
        // LifecycleCamera, and a reused Recorder could still hold the previous session's
        // encoder surface and ignore the new SurfaceRequest ("configured with a persistent
        // in-progress recording"), giving ERROR_NO_VALID_DATA after quick corner/swap rebinds.
        videoCapture?.let { existing -> if (recording != null || (config == videoConfig && !dual)) return existing }

        val preferred = qualityOf(config.quality)
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(preferred, FallbackStrategy.lowerQualityOrHigherThan(preferred)))
            .build()
        val builder = VideoCapture.Builder(recorder)
            .setDynamicRange(if (config.hdr) DynamicRange.HLG_10_BIT else DynamicRange.SDR)
            .setVideoStabilizationEnabled(config.stabilization)
            // In DUAL the composited output is not a front-camera stream, so mirroring is left off.
            .setMirrorMode(if (config.mirror && !config.dual) MirrorMode.MIRROR_MODE_ON_FRONT_ONLY else MirrorMode.MIRROR_MODE_OFF)
            .setTargetRotation(targetRotation)
        if (config.targetFps != null) builder.setTargetFrameRate(Range(config.targetFps, config.targetFps))
        if (physicalId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Camera2Interop.Extender(builder).setPhysicalCameraId(physicalId)
        }
        return builder
            .build()
            .also {
                if (physicalId != null) it.setPhysicalCameraId(physicalId)
                videoCapture = it
                videoConfig = config
            }
    }

    /**
     * Probes CameraX high-speed capabilities for the camera/lens. Hardware options need
     * a fixed frame rate >= 120 that is a multiple of 30 (the playback rate CameraX uses
     * when slow motion is enabled); the software 2x option is always appended.
     */
    private fun slowMoDiag(text: String) {
        if (!BuildConfig.DEBUG) return
        runCatching { File(context.filesDir, "slowmo_diag.txt").appendText(text + "\n") }
    }

    private fun slowMotionPlan(info: CameraInfo, physicalId: String?): SlowMotionPlan {
        val hwInfo = if (physicalId != null) {
            runCatching { info.physicalCameraInfos.firstOrNull { idOf(it) == physicalId } }.getOrNull() ?: info
        } else {
            info
        }
        HighSpeedProfiles.install(info)
        if (hwInfo !== info) HighSpeedProfiles.install(hwInfo)
        val diag = StringBuilder("=== plan t=" + SystemClock.elapsedRealtime() +
            " info=" + idOf(info) + " hw=" + idOf(hwInfo) + " physical=" + physicalId + "\n")
        val hardware = mutableListOf<SlowMotionOption>()
        val qualities = mutableMapOf<String, Quality>()
        val c2 = runCatching { Camera2CameraInfo.from(hwInfo) }.getOrNull()
        val c2Caps = runCatching {
            c2?.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        }.getOrNull()
        val c2HighSpeed = c2Caps?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO) == true
        val streamMap = runCatching {
            c2?.getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        }.getOrNull()
        diag.appendLine("c2HighSpeed=" + c2HighSpeed)
        if (c2HighSpeed && streamMap != null) {
            val sizes = runCatching { streamMap.highSpeedVideoSizes }.getOrNull().orEmpty()
            diag.appendLine("hsSizes=" + sizes.joinToString { it.width.toString() + "x" + it.height })
            val candidates = sizes.mapNotNull { size ->
                val mapped = highSpeedQualityFor(size) ?: return@mapNotNull null
                Triple(mapped.first, mapped.second, size)
            }.sortedWith(compareBy({ highSpeedQualityRank(it.first) }, { -it.third.width * it.third.height }))
            for ((quality, tag, size) in candidates) {
                val ranges = runCatching { streamMap.getHighSpeedVideoFpsRangesFor(size) }
                    .getOrElse { emptyArray() }
                diag.appendLine("hsFps " + size.width + "x" + size.height + "=" + ranges.joinToString())
                for (range in ranges) {
                    val fps = range.upper
                    if (range.lower != fps) continue
                    val option = SlowMotionOption.hardware("hw_" + tag + "_" + fps, fps, size.width, size.height) ?: continue
                    if (hardware.none { it.fps == fps }) {
                        hardware += option
                        qualities[option.id] = quality
                    }
                }
            }
        }
        if (hardware.isEmpty()) {
            // Fallback: CameraX's own high-speed capability query (needs high-speed CamcorderProfile).
            val caps = runCatching { Recorder.getHighSpeedVideoCapabilities(hwInfo) }.getOrNull()
                ?: if (hwInfo !== info) runCatching { Recorder.getHighSpeedVideoCapabilities(info) }.getOrNull() else null
            diag.appendLine("caps=" + (caps?.javaClass?.simpleName ?: "null"))
            if (caps != null) {
                val supported = runCatching { caps.getSupportedQualities(DynamicRange.SDR) }.getOrNull().orEmpty()
                diag.appendLine("supported=" + supported.joinToString { it.toString() })
                for ((quality, tag) in listOf(Quality.UHD to "uhd", Quality.FHD to "fhd", Quality.HD to "hd", Quality.SD to "sd")) {
                    if (quality !in supported) continue
                    val size = runCatching { caps.getResolution(quality, DynamicRange.SDR) }.getOrNull() ?: continue
                    val ranges = runCatching { probeHighSpeedRanges(hwInfo, quality) }
                        .onFailure { diag.appendLine("probe $tag ERR " + it) }
                        .getOrNull().orEmpty()
                    diag.appendLine("probe $tag size=" + size + " ranges=" + ranges.joinToString())
                    for (range in ranges) {
                        val fps = range.upper
                        if (range.lower != fps) continue
                        val option = SlowMotionOption.hardware("hw_" + tag + "_" + fps, fps, size.width, size.height) ?: continue
                        if (hardware.none { it.fps == fps }) {
                            hardware += option
                            qualities[option.id] = quality
                        }
                    }
                }
            }
        }
        diag.appendLine("stdFps=" + runCatching { hwInfo.getSupportedFrameRateRanges().joinToString() }.getOrElse { "ERR" })
        diag.appendLine("hwOptions=" + hardware.joinToString { it.id + "@" + it.fps })
        slowMoDiag(diag.toString())
        val sortedHardware = hardware.sortedBy { it.fps }
        val supports60 = runCatching { hwInfo.getSupportedFrameRateRanges().any { it.upper >= 60 } }.getOrDefault(false) ||
            (hwInfo !== info && runCatching { info.getSupportedFrameRateRanges().any { it.upper >= 60 } }.getOrDefault(false))
        val software = SlowMotionOption.software(if (supports60) 60 else 30)
        return SlowMotionPlan(sortedHardware + software, qualities, supports60)
    }

    /** Maps a Camera2 high-speed video size to the CameraX quality used for binding. */
    private fun highSpeedQualityFor(size: Size): Pair<Quality, String>? = when {
        size.width >= 3840 || size.height >= 2160 -> Quality.UHD to "uhd"
        size.width >= 1920 || size.height >= 1080 -> Quality.FHD to "fhd"
        size.width >= 1280 || size.height >= 720 -> Quality.HD to "hd"
        size.width >= 640 && size.height >= 480 -> Quality.SD to "sd"
        else -> null
    }

    /** Prefer 1080p high-speed (safer encoding) over 4K, then 720p, then SD. */
    private fun highSpeedQualityRank(quality: Quality): Int = when (quality) {
        Quality.FHD -> 0
        Quality.UHD -> 1
        Quality.HD -> 2
        Quality.SD -> 3
        else -> 9
    }

    /** Queries the high-speed frame-rate ranges for one quality via an unbound probe config. */
    private fun probeHighSpeedRanges(info: CameraInfo, quality: Quality): Set<Range<Int>> {
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(quality, FallbackStrategy.lowerQualityOrHigherThan(quality)))
            .build()
        val video = VideoCapture.Builder(recorder).setTargetRotation(targetRotation).build()
        val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
        val probe = HighSpeedVideoSessionConfig.Builder(video)
            .setPreview(preview)
            .setSlowMotionEnabled(true)
            .build()
        return info.getSupportedFrameRateRanges(probe)
    }

    /** Tells the UI once per camera/fallback when hardware high speed was not used. */
    private fun notifySlowMotionFallback(plan: SlowMotionPlan, active: SlowMotionOption?, logicalId: String, physicalId: String?) {
        val explicitSoftware = preferredSlowMoFps != null && plan.options.any { !it.hardware && it.fps == preferredSlowMoFps }
        if (explicitSoftware) {
            lastSlowMoFallbackKey = null
            return
        }
        val key = logicalId + "#" + physicalId.orEmpty() + ":" + (active?.fps ?: 0)
        if (key == lastSlowMoFallbackKey) return
        lastSlowMoFallbackKey = key
        emit(CameraEvent.SlowMotionFallback)
    }

    /**
     * One ImageAnalysis feeding the live histogram and/or focus peaking, so Pro
     * mode never needs more than three use cases (preview, capture, analysis).
     * Peaking only runs while [peakingActive] (manual focus), throttled to
     * [PEAKING_INTERVAL_MS]; the mask is rotated upright and mapped onto the
     * preview with the same transform pipeline as barcode boxes.
     */
    private fun buildFrameAnalysis(aspect: AspectRatioStrategy, histogram: Boolean, peaking: Boolean, withCoach: Boolean, physicalId: String?): ImageAnalysis {
        var lastHistogram = 0L
        var lastPeaking = 0L
        val transformFactory = ImageProxyTransformFactory().apply { isUsingRotationDegrees = true }
        val peakingScratch = FocusPeaking.Scratch()
        // Peaking needs more detail than a histogram; 1280x960 with step 2 is ~300k cells.
        val target = if (peaking) Size(1280, 960) else Size(640, 480)
        val builder = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setTargetRotation(targetRotation)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(aspect)
                    .setResolutionStrategy(ResolutionStrategy(target, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                    .build()
            )
        if (physicalId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Camera2Interop.Extender(builder).setPhysicalCameraId(physicalId)
        return builder
            .build()
            .also { a ->
                if (physicalId != null) a.setPhysicalCameraId(physicalId)
                a.setAnalyzer(analysisExecutor) { proxy ->
                    try {
                        val now = SystemClock.uptimeMillis()
                        val plane = proxy.planes[0]
                        if (histogram && now - lastHistogram >= HISTOGRAM_INTERVAL_MS) {
                            lastHistogram = now
                            emit(CameraEvent.HistogramUpdated(Histogram.fromLuma(plane.buffer, proxy.width, proxy.height, plane.rowStride, plane.pixelStride)))
                        }
                        if (peaking && peakingActive && now - lastPeaking >= PEAKING_INTERVAL_MS) {
                            lastPeaking = now
                            val mask = FocusPeaking.detect(plane.buffer, proxy.width, proxy.height, plane.rowStride, plane.pixelStride, scratch = peakingScratch)
                                .rotated(proxy.imageInfo.rotationDegrees)
                            val source = transformFactory.getOutputTransform(proxy)
                            mainExecutor.execute {
                                // previewView.outputTransform is main-thread only.
                                val previewTransform = previewView.outputTransform ?: return@execute
                                val matrix = Matrix()
                                CoordinateTransform(source, previewTransform).transform(matrix)
                                matrix.preScale(mask.step.toFloat(), mask.step.toFloat())
                                emit(CameraEvent.FocusPeakingUpdated(mask, matrix))
                            }
                        }
                        if (withCoach && settings.coachEnabled) {
                            coach.analyzeFrame(proxy)
                        }
                    } finally {
                        proxy.close()
                    }
                }
                analysis = a
            }
    }

    /**
     * SCAN: decodes each frame's luminance plane with ZXing ([BarcodeDecoder]) on
     * [analysisExecutor] and maps the upright boxes onto the preview. Decoding is
     * synchronous, so with KEEP_ONLY_LATEST a slow frame simply skips the next ones.
     */
    private fun buildBarcodeAnalysis(physicalId: String?): ImageAnalysis {
        val decoder = BarcodeDecoder()
        var frames = 0
        val transformFactory = ImageProxyTransformFactory().apply { isUsingRotationDegrees = true }
        val builder = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build()
            )
        if (physicalId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Camera2Interop.Extender(builder).setPhysicalCameraId(physicalId)
        return builder
            .build()
            .also { a ->
                if (physicalId != null) a.setPhysicalCameraId(physicalId)
                a.setAnalyzer(analysisExecutor) { proxy ->
                    try {
                        val plane = proxy.planes[0]
                        val started = SystemClock.elapsedRealtime()
                        val codes = decoder.decode(
                            plane.buffer, proxy.width, proxy.height, plane.rowStride, plane.pixelStride,
                            proxy.imageInfo.rotationDegrees,
                        )
                        if (BuildConfig.DEBUG && frames++ % 30 == 0) {
                            Log.d(TAG, "Scan ${proxy.width}x${proxy.height}: ${codes.size} code(s) in ${SystemClock.elapsedRealtime() - started} ms")
                        }
                        if (codes.isEmpty()) return@setAnalyzer
                        val sourceTransform = transformFactory.getOutputTransform(proxy)
                        mainExecutor.execute {
                            // previewView.outputTransform is main-thread only.
                            val mapper = previewView.outputTransform?.let { CoordinateTransform(sourceTransform, it) }
                            val results = codes.map { code ->
                                val box = code.box?.let { b -> RectF(b.left, b.top, b.right, b.bottom).also { mapper?.mapRect(it) } }
                                DetectedCode(ScanContent.parse(code.text), box)
                            }
                            emit(CameraEvent.BarcodesDetected(results))
                        }
                    } finally {
                        proxy.close()
                    }
                }
                analysis = a
            }
    }

    private val liveExposureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            // Some devices report which physical lens the system actually activated; others do not.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val active = runCatching { result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) }.getOrNull()
                if (!active.isNullOrBlank() && active != activePhysicalId) {
                    val snapshot = _state.value
                    val known = snapshot.currentLogicalCameraId?.let { logical ->
                        inventory.logicalCameras.any { it.cameraId == logical && (active == logical || active in it.physicalCameraIds) }
                    } ?: false
                    if (known) {
                        activePhysicalId = active
                        val mode = activeModeFor(snapshot, snapshot.zoomRatio)
                        val diag = snapshot.diagnostics.copy(activePhysicalCameraId = active, activeLensMode = mode)
                        _state.update {
                            it.copy(
                                activePhysicalCameraId = active,
                                activeLensMode = activeModeFor(it, it.zoomRatio),
                                diagnostics = it.diagnostics.copy(activePhysicalCameraId = active, activeLensMode = mode),
                            )
                        }
                        updateDiagnostics(diag)
                    }
                }
            }
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: return
            val exposure = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: return
            val focus = result.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: 0f
            liveExposure.set(LiveExposure(iso, exposure, focus))
        }
    }

    /**
     * DUAL: the inset camera can fail on its own (e.g. taken by another app); only
     * the main camera is observed by [observeCamera], so report the inset's errors too.
     */
    private fun observeInsetCamera(info: CameraInfo) {
        clearInsetObserver()
        val observer = Observer<XCameraState> { s ->
            if (s.error != null) emit(CameraEvent.Error(context.getString(R.string.error_dual_inset), s.error?.cause))
        }
        info.cameraState.observe(lifecycleOwner, observer)
        insetCameraInfo = info
        insetStateObserver = observer
    }

    private fun clearInsetObserver() {
        insetStateObserver?.let { o -> insetCameraInfo?.cameraState?.removeObserver(o) }
        insetCameraInfo = null
        insetStateObserver = null
    }

    private fun observeCamera(info: CameraInfo) {
        clearInsetObserver()
        observedInfo?.let { old ->
            zoomObserver?.let { old.zoomState.removeObserver(it) }
            cameraStateObserver?.let { old.cameraState.removeObserver(it) }
        }
        val zoom = Observer<ZoomState> { z ->
            _state.update {
                it.copy(
                    zoomRatio = z.zoomRatio,
                    minZoom = z.minZoomRatio,
                    maxZoom = z.maxZoomRatio,
                    activeLensMode = activeModeFor(it, z.zoomRatio),
                )
            }
            coach.setZoom(z.zoomRatio, z.maxZoomRatio, z.minZoomRatio)
        }
        val cameraState = Observer<XCameraState> { s ->
            val error = s.error ?: return@Observer
            val message = when (error.code) {
                XCameraState.ERROR_CAMERA_IN_USE, XCameraState.ERROR_MAX_CAMERAS_IN_USE -> R.string.error_camera_busy
                XCameraState.ERROR_CAMERA_DISABLED -> R.string.error_camera_disabled
                XCameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> R.string.error_camera_dnd
                XCameraState.ERROR_CAMERA_FATAL_ERROR -> R.string.error_camera_stopped
                else -> null
            }?.let(context::getString) ?: context.getString(R.string.error_camera_code, error.code)
            emit(CameraEvent.Error(message, error.cause))
        }
        info.zoomState.observe(lifecycleOwner, zoom)
        info.cameraState.observe(lifecycleOwner, cameraState)
        observedInfo = info
        zoomObserver = zoom
        cameraStateObserver = cameraState
    }

    // ---------------------------------------------------------------------
    // Mode, lens and setting changes
    // ---------------------------------------------------------------------

    fun setMode(mode: CaptureMode) {
        val st = _state.value
        if (st.mode == mode) return
        // A recording (or software slow-motion export) is tied to the current binding.
        if (recording != null || st.slowMotionExporting) return
        // Video and scan only have a torch; photo modes never keep it on. Leaving Pro restores auto
        // exposure because applyManual() clears Camera2 options outside PRO.
        val flash = flashFor(mode, st.flash)
        // DUAL reports the main camera's facing; restore the user's own facing on the way out.
        if (mode == CaptureMode.DUAL) nonDualFront = st.isFront
        val front = if (st.mode == CaptureMode.DUAL) nonDualFront else st.isFront
        val leavingSlowMo = mode != CaptureMode.SLOWMO
        if (leavingSlowMo) lastSlowMoFallbackKey = null
        _state.update {
            it.copy(
                mode = mode,
                flash = flash,
                isFront = front,
                slowMotionOptions = if (leavingSlowMo) emptyList() else it.slowMotionOptions,
                slowMotionOption = if (leavingSlowMo) null else it.slowMotionOption,
                slowMotionHardware = if (leavingSlowMo) false else it.slowMotionHardware,
            )
        }
        rebind()
    }

    /** Selects one slow-motion recipe (hardware fps or software 2x); rebinds unless recording. */
    fun setSlowMotionOption(option: SlowMotionOption) {
        val st = _state.value
        if (st.mode != CaptureMode.SLOWMO || recording != null || st.slowMotionExporting) return
        if (st.slowMotionOptions.none { it.id == option.id }) return
        if (st.slowMotionOption?.id == option.id && st.slowMotionHardware == option.hardware) return
        preferredSlowMoFps = option.fps
        lastSlowMoFallbackKey = null
        rebind()
    }

    /** DUAL mode: swaps which camera fills the frame. Not allowed while recording. */
    fun swapDualCameras() {
        val st = _state.value
        if (st.mode != CaptureMode.DUAL || recording != null) return
        settings.dualFrontMain = !st.dualFrontMain
        _state.update { it.copy(dualFrontMain = !it.dualFrontMain) }
        rebind()
    }

    /** DUAL mode: moves the inset to [corner] (rebinds; not allowed while recording). */
    fun setPipCorner(corner: PipCorner) {
        val st = _state.value
        if (st.pipCorner == corner || recording != null) return
        settings.pipCorner = corner
        _state.update { it.copy(pipCorner = corner) }
        if (st.mode == CaptureMode.DUAL) rebind()
    }

    /** Sets the torch brightness (1..torchStrengthMax) on devices that support it. */
    fun setTorchStrength(level: Int) {
        val st = _state.value
        if (!st.torchStrengthAdjustable) return
        val clamped = level.coerceIn(1, st.torchStrengthMax)
        settings.torchLevel = clamped
        _state.update { it.copy(torchStrength = clamped) }
        applyFlash()
    }

    /** Toggles front/back, returning to the platform default camera for that facing. */
    fun switchFacing() {
        val st = _state.value
        if (st.slowMotionExporting) return
        val targetFront = !st.isFront
        if (st.recording != RecordingStatus.IDLE && !canSwitchDuringRecording(targetFront = targetFront, mode = st.mode)) {
            emit(CameraEvent.Error(context.getString(recordingSwitchError(st.mode))))
            return
        }
        val previousLens = requestedLens
        val previousFront = st.isFront
        requestedLens = null
        lastSwitchFailure = null
        _state.update { it.copy(isFront = targetFront, flash = if (it.flash == FlashOption.TORCH) FlashOption.OFF else it.flash) }
        if (!rebind()) {
            requestedLens = previousLens
            _state.update { it.copy(isFront = previousFront) }
            rebind()
        }
    }

    /** Binds a specific real lens chosen in the lens picker. */
    fun selectCamera(selectionId: String) {
        val st = _state.value
        if (st.slowMotionExporting) return
        val lens = st.lenses.firstOrNull { it.key == selectionId || it.selectionId == selectionId } ?: return
        if (!lens.selectable) {
            emit(CameraEvent.Error(context.getString(R.string.error_lens_unavailable, lens.unavailableReason ?: "")))
            return
        }
        if (requestedLens == lens.selection) return
        if (st.recording != RecordingStatus.IDLE && !canSwitchDuringRecording(targetLens = lens, mode = st.mode)) {
            emit(CameraEvent.Error(context.getString(recordingSwitchError(st.mode, targetLens = lens))))
            return
        }
        val previousLens = requestedLens
        val previousFront = st.isFront
        requestedLens = lens.selection
        lastSwitchFailure = null
        _state.update { it.copy(isFront = lens.isFront) }
        if (!rebind()) {
            requestedLens = previousLens
            _state.update { it.copy(isFront = previousFront) }
            rebind()
        }
    }

    /** Returns to the platform default camera for the given facing. */
    fun selectCameraDefault(front: Boolean) {
        val st = _state.value
        if (st.slowMotionExporting) return
        if (requestedLens == null && st.isFront == front) return
        if (st.recording != RecordingStatus.IDLE && !canSwitchDuringRecording(targetFront = front, mode = st.mode)) {
            emit(CameraEvent.Error(context.getString(recordingSwitchError(st.mode))))
            return
        }
        val previousLens = requestedLens
        val previousFront = st.isFront
        requestedLens = null
        lastSwitchFailure = null
        _state.update { it.copy(isFront = front) }
        if (!rebind()) {
            requestedLens = previousLens
            _state.update { it.copy(isFront = previousFront) }
            rebind()
        }
    }

    /**
     * Recording keeps a persistent VideoCapture bound to its original camera streams.
     * Logical/standalone camera switches can rebind that capture, but a physical
     * sub-lens selection is fixed into the capture's session options and cannot change
     * mid-recording; reject it with a clear message instead of recording the old lens.
     */
    private fun canSwitchDuringRecording(
        targetLens: LensDescriptor? = null,
        targetFront: Boolean? = null,
        mode: CaptureMode,
    ): Boolean {
        if (mode != CaptureMode.VIDEO) return false
        if (boundLens?.physicalCameraId != null || videoConfig?.physicalId != null) return false
        if (targetLens != null) {
            if (targetLens.physicalCameraId != null) return false
            return canRecordWithLens(targetLens)
        }
        return canRecordWithFacing(targetFront ?: return false, mode)
    }

    private fun recordingSwitchError(mode: CaptureMode, targetLens: LensDescriptor? = null): Int = when {
        mode != CaptureMode.VIDEO -> R.string.error_recording_lens_unsupported
        targetLens?.physicalCameraId != null || boundLens?.physicalCameraId != null || videoConfig?.physicalId != null ->
            R.string.error_recording_physical_lens
        else -> R.string.error_recording_lens_unsupported
    }

    private fun canRecordWithFacing(front: Boolean, mode: CaptureMode): Boolean {
        if (mode != CaptureMode.VIDEO) return false
        val info = provider?.availableCameraInfos?.firstOrNull { isFront(it) == front } ?: return false
        return canRecordWith(info)
    }

    private fun canRecordWithLens(lens: LensDescriptor): Boolean {
        if (lens.physicalCameraId != null) return false
        val id = lens.standaloneCameraId ?: lens.logicalCameraId
        val info = provider?.availableCameraInfos?.firstOrNull { idOf(it) == id } ?: return false
        return canRecordWith(info)
    }

    /** While recording, a lens switch must support the active persistent recording quality. */
    private fun canRecordWith(info: CameraInfo): Boolean {
        val config = videoConfig ?: return true
        val caps = runCatching { Recorder.getVideoCapabilities(info) }.getOrNull() ?: return false
        val dr = if (config.hdr && DynamicRange.HLG_10_BIT in caps.supportedDynamicRanges) {
            DynamicRange.HLG_10_BIT
        } else {
            DynamicRange.SDR
        }
        return runCatching { caps.isQualitySupported(qualityOf(config.quality), dr) }.getOrDefault(false)
    }

    private fun qualityOf(option: VideoQualityOption): Quality = when (option) {
        VideoQualityOption.UHD -> Quality.UHD
        VideoQualityOption.FHD -> Quality.FHD
        VideoQualityOption.HD -> Quality.HD
        VideoQualityOption.SD -> Quality.SD
    }

    /** Explicitly selected lens key ("logical" or "logical#physical"), or null for the default. */
    val selectedCameraId: String? get() = requestedLens?.key

    fun setAspect(aspect: AspectOption) {
        if (_state.value.aspect == aspect) return
        _state.update { it.copy(aspect = aspect) }
        if (!_state.value.mode.isVideo) rebind()
    }

    /**
     * Called by the activity when the window shape or display rotation changes.
     * Single-camera modes rebind when the shape flips so the ViewPort crop follows (a
     * persistent recording survives that). DUAL has no ViewPort, but CameraX lays the
     * composition out for the display rotation at bind time, so it rebinds on any
     * rotation change to keep the inset in the chosen screen corner — except while
     * recording, where a rebind would end the clip.
     */
    fun onWindowChanged(landscape: Boolean, rotation: Int) {
        // Never re-crop a running clip: the stale values make the activity's call after the
        // recording ends (and any later one) detect the change and rebind then.
        if (recording != null) return
        val shapeChanged = landscapeWindow != landscape
        val rotationChanged = displayRotation != rotation
        landscapeWindow = landscape
        displayRotation = rotation
        val dual = _state.value.mode == CaptureMode.DUAL
        if (if (dual) rotationChanged else shapeChanged) rebind()
    }

    fun setHdr(enabled: Boolean) {
        if (_state.value.hdrEnabled == enabled) return
        _state.update { it.copy(hdrEnabled = enabled) }
        if (_state.value.mode == CaptureMode.PHOTO) rebind()
    }

    /** [flash] adjusted for [mode]: torch modes know only OFF/TORCH, photo modes never keep the torch. */
    private fun flashFor(mode: CaptureMode, flash: FlashOption): FlashOption = when {
        mode.usesTorch -> if (flash == FlashOption.TORCH) FlashOption.TORCH else FlashOption.OFF
        flash == FlashOption.TORCH -> FlashOption.OFF
        else -> flash
    }

    fun setFlash(option: FlashOption) {
        _state.update { it.copy(flash = option) }
        applyFlash()
    }

    /** Re-reads capture-affecting preferences (called when returning from Settings). */
    fun refreshFromSettings() = rebind()

    private fun applyFlash() {
        val st = _state.value
        val cam = camera ?: return
        val torch = st.mode.usesTorch && st.flash == FlashOption.TORCH && cam.cameraInfo.hasFlashUnit()
        cam.cameraControl.enableTorch(torch)
        if (torch && st.torchStrengthAdjustable && settings.torchLevel != null) {
            // Only once the user has chosen a level; otherwise the device default stays in effect.
            cam.cameraControl.setTorchStrengthLevel(st.torchStrength)
        }
        val ic = imageCapture ?: return
        // The VIDEO snapshot capture must never fire the flash into the recording.
        if (st.mode.usesTorch) {
            ic.flashMode = ImageCapture.FLASH_MODE_OFF
            return
        }
        ic.flashMode = when (st.flash) {
            FlashOption.OFF, FlashOption.TORCH -> ImageCapture.FLASH_MODE_OFF
            FlashOption.AUTO -> if (st.hasFlashUnit) ImageCapture.FLASH_MODE_AUTO else ImageCapture.FLASH_MODE_OFF
            FlashOption.ON -> when {
                st.hasFlashUnit -> ImageCapture.FLASH_MODE_ON
                st.isFront && ic.screenFlash != null -> ImageCapture.FLASH_MODE_SCREEN
                else -> ImageCapture.FLASH_MODE_OFF
            }
        }
    }

    // ---------------------------------------------------------------------
    // Zoom, focus, exposure
    // ---------------------------------------------------------------------

    fun setZoomRatio(ratio: Float) {
        val st = _state.value
        camera?.cameraControl?.setZoomRatio(ratio.coerceIn(st.minZoom, st.maxZoom))
    }

    fun setExposureIndex(index: Int) {
        val st = _state.value
        if (!st.evSupported) return
        val clamped = index.coerceIn(st.evMin, st.evMax)
        camera?.cameraControl?.setExposureCompensationIndex(clamped)
        _state.update { it.copy(evIndex = clamped) }
    }

    /**
     * Focuses and meters at a PreviewView coordinate.
     * @param lock keep focus/exposure locked until [unlockFocus] (long-press).
     */
    fun focusAt(x: Float, y: Float, lock: Boolean) {
        val cam = camera ?: return
        val st = _state.value
        val point = previewView.meteringPointFactory.createPoint(x, y)
        var flags = FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB
        if (!(st.mode == CaptureMode.PRO && st.manual.focusDiopters != null)) flags = flags or FocusMeteringAction.FLAG_AF
        val action = FocusMeteringAction.Builder(point, flags).apply {
            if (lock) disableAutoCancel() else setAutoCancelDuration(AUTO_CANCEL_SECONDS, TimeUnit.SECONDS)
        }.build()
        val future = cam.cameraControl.startFocusAndMetering(action)
        _state.update { it.copy(focusLocked = lock) }
        future.addListener({
            val success = runCatching { future.get().isFocusSuccessful }.getOrDefault(false)
            emit(CameraEvent.FocusResult(success))
        }, mainExecutor)
    }

    fun unlockFocus() {
        camera?.cameraControl?.cancelFocusAndMetering()
        _state.update { it.copy(focusLocked = false) }
    }

    // ---------------------------------------------------------------------
    // Pro mode
    // ---------------------------------------------------------------------

    fun setManual(manual: ManualSettings) {
        _state.update { it.copy(manual = manual) }
        persistManual(manual)
        applyManual()
    }

    /** Most recent auto-exposure values from the preview stream (null until the first frame). */
    fun liveExposure(): LiveExposure? = liveExposure.get()

    private fun applyManual() {
        val cam = camera ?: return
        val st = _state.value
        val control = Camera2CameraControl.from(cam.cameraControl)
        val m = st.manual
        peakingActive = st.mode == CaptureMode.PRO && m.focusDiopters != null && st.manualCapabilities.manualFocus
        if (st.mode != CaptureMode.PRO || m.isAllAuto) {
            control.clearCaptureRequestOptions()
            return
        }
        val caps = st.manualCapabilities
        val builder = CaptureRequestOptions.Builder()
        if (caps.manualSensor && (m.iso != null || m.exposureNs != null)) {
            // Camera2 has no shutter/ISO priority: with AE off both must be set, so the
            // auto side is frozen at its last metered value.
            val live = liveExposure.get()
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            // Values may come from a previous session on another camera: clamp to this one.
            val iso = (m.iso ?: live?.iso ?: DEFAULT_ISO).let { v -> caps.isoRange?.let { v.coerceIn(it) } ?: v }
            val exposure = (m.exposureNs ?: live?.exposureNs ?: DEFAULT_EXPOSURE_NS).let { v -> caps.exposureRangeNs?.let { v.coerceIn(it) } ?: v }
            builder.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
            builder.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure)
        }
        if (m.awbMode != ManualSettings.AWB_AUTO && m.awbMode in caps.awbModes) {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, m.awbMode)
        }
        if (caps.manualFocus && m.focusDiopters != null) {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            builder.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, m.focusDiopters.coerceIn(0f, caps.minFocusDiopters))
        }
        control.setCaptureRequestOptions(builder.build())
    }

    // ---------------------------------------------------------------------
    // Capture
    // ---------------------------------------------------------------------

    fun setTargetRotation(rotation: Int) {
        targetRotation = rotation
        imageCapture?.targetRotation = rotation
        analysis?.targetRotation = rotation
        // VideoCapture rotation is latched when a recording starts; never change it mid-recording.
        if (recording == null) videoCapture?.targetRotation = rotation
    }

    // ---------------------------------------------------------------------
    // Burst
    // ---------------------------------------------------------------------

    private var burstRunning = false
    private var burstLocation: Location? = null

    /** A burst may run: a JPEG-only still capture outside extension modes. */
    val burstAllowed: Boolean
        get() {
            val st = _state.value
            // PHOTO with HDR on is bound through the HDR extension (multi-frame captures).
            val hdrExtension = st.mode == CaptureMode.PHOTO && st.hdrEnabled && st.hdrAvailable
            return imageCapture != null && st.ready && st.mode.isPhotoLike && !st.mode.usesExtension && !hdrExtension &&
                !st.rawActive && recording == null
        }

    /**
     * Starts a burst. Each shot is requested when the previous one has started
     * exposing, so the rate follows the capture pipeline instead of queueing
     * requests that would keep firing after release. Flash is held off for the
     * burst. Runs until [stopBurst] or [MAX_BURST] shots.
     *
     * @return false when a burst is not possible right now.
     */
    fun startBurst(location: Location?): Boolean {
        if (burstRunning || !burstAllowed) return false
        burstRunning = true
        burstLocation = location
        imageCapture?.flashMode = ImageCapture.FLASH_MODE_OFF
        _state.update { it.copy(burstShots = 0) }
        takeBurstShot()
        return true
    }

    fun stopBurst() {
        if (!burstRunning) return
        burstRunning = false
        _state.update { it.copy(burstShots = 0) }
        applyFlash()
    }

    private fun takeBurstShot() {
        takePhoto(burstLocation, burstShot = true) {
            if (!burstRunning) return@takePhoto
            val shots = _state.value.burstShots + 1
            _state.update { it.copy(burstShots = shots) }
            if (shots >= MAX_BURST) stopBurst() else takeBurstShot()
        }
    }

    /**
     * Saves a photo to MediaStore (DCIM/CustomCamera). Results arrive as [CameraEvent]s.
     * [onStarted] runs on the main thread when the sensor starts the exposure; [burstShot]
     * is passed through on [CameraEvent.CaptureStarted] so the UI clicks for every burst shot.
     */
    fun takePhoto(location: Location?, burstShot: Boolean = false, onStarted: (() -> Unit)? = null) {
        val ic = imageCapture ?: return emit(CameraEvent.Error(context.getString(R.string.error_camera_not_ready)))
        val time = Date()
        val metadata = ImageCapture.Metadata().apply {
            isReversedHorizontal = _state.value.isFront && settings.mirrorFront
            this.location = location
        }
        val jpeg = MediaStoreHelper.target(MediaNaming.Kind.PHOTO, time)
        val jpegOptions = ImageCapture.OutputFileOptions.Builder(context.contentResolver, jpeg.collection, jpeg.values)
            .setMetadata(metadata)
            .build()
        val callback = savedCallback(burstShot, onStarted)
        if (ic.outputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG) {
            val raw = MediaStoreHelper.target(MediaNaming.Kind.RAW, time)
            val rawOptions = ImageCapture.OutputFileOptions.Builder(context.contentResolver, raw.collection, raw.values)
                .setMetadata(metadata)
                .build()
            ic.takePicture(rawOptions, jpegOptions, mainExecutor, callback)
        } else {
            ic.takePicture(jpegOptions, mainExecutor, callback)
        }
    }

    /** Captures into a private file (used for ACTION_IMAGE_CAPTURE review). */
    fun takePhotoToFile(file: File) {
        val ic = imageCapture ?: return emit(CameraEvent.Error(context.getString(R.string.error_camera_not_ready)))
        val metadata = ImageCapture.Metadata().apply { isReversedHorizontal = _state.value.isFront && settings.mirrorFront }
        val options = ImageCapture.OutputFileOptions.Builder(file).setMetadata(metadata).build()
        ic.takePicture(options, mainExecutor, savedCallback())
    }

    /** Captures the current frame to [file] without gallery events; used for AI analysis. */
    fun captureFrameToFile(file: File, onResult: (Boolean) -> Unit) {
        val ic = imageCapture ?: run { onResult(false); return }
        val metadata = ImageCapture.Metadata().apply { isReversedHorizontal = _state.value.isFront && settings.mirrorFront }
        val options = ImageCapture.OutputFileOptions.Builder(file).setMetadata(metadata).build()
        try {
            ic.takePicture(options, mainExecutor, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) = onResult(true)
                override fun onError(exception: ImageCaptureException) = onResult(false)
            })
        } catch (e: Exception) {
            onResult(false)
        }
    }

    private fun savedCallback(burstShot: Boolean = false, onStarted: (() -> Unit)? = null) = object : ImageCapture.OnImageSavedCallback {
        override fun onCaptureStarted() {
            emit(CameraEvent.CaptureStarted(burstShot))
            onStarted?.invoke()
        }
        override fun onImageSaved(output: ImageCapture.OutputFileResults) = emit(CameraEvent.PhotoSaved(output.savedUri))
        override fun onError(exception: ImageCaptureException) {
            // A failed shot ends the burst rather than retrying into the same failure.
            if (burstRunning) stopBurst()
            emit(CameraEvent.Error(context.getString(R.string.error_photo_failed, exception.message ?: exception.imageCaptureError.toString()), exception))
        }
    }

    val isRecording: Boolean get() = recording != null

    /**
     * Starts a recording. Normal video records persistently (survives camera switches);
     * slow motion never records audio and is silent in both hardware and software paths.
     * Software slow motion records to a cache file that is re-timed and published on finalize.
     */
    @SuppressLint("MissingPermission") // Checked explicitly below.
    fun startRecording(withAudio: Boolean, location: Location?) {
        val vc = videoCapture ?: return emit(CameraEvent.Error(context.getString(R.string.error_video_not_ready)))
        val st = _state.value
        if (recording != null || st.slowMotionExporting) return
        if (st.mode == CaptureMode.SLOWMO) {
            if (st.slowMotionHardware) {
                val target = MediaStoreHelper.target(MediaNaming.Kind.VIDEO, Date())
                val options = MediaStoreOutputOptions.Builder(context.contentResolver, target.collection)
                    .setContentValues(target.values)
                    .apply { location?.let { setLocation(it) } }
                    .build()
                val pending = vc.output.prepareRecording(context, options)
                startRecordingWith(pending, withAudio = false)
            } else {
                val file = File(context.cacheDir, "slowmo_src_" + System.currentTimeMillis() + ".mp4")
                file.parentFile?.mkdirs()
                val options = FileOutputOptions.Builder(file).build()
                val pending = vc.output.prepareRecording(context, options)
                slowMoRecordingFile = file
                try {
                    startRecordingWith(pending, withAudio = false)
                } catch (e: Exception) {
                    slowMoRecordingFile = null
                    runCatching { file.delete() }
                    throw e
                }
            }
            return
        }
        val target = MediaStoreHelper.target(MediaNaming.Kind.VIDEO, Date())
        val options = MediaStoreOutputOptions.Builder(context.contentResolver, target.collection)
            .setContentValues(target.values)
            .apply { location?.let { setLocation(it) } }
            .build()
        val pending = vc.output.prepareRecording(context, options).asPersistentRecording()
        startRecordingWith(pending, withAudio)
    }

    /** Records a clip into a private file (used by motion photos, never shown in the gallery). */
    @SuppressLint("MissingPermission") // Checked explicitly below.
    fun startRecordingToFile(file: File, withAudio: Boolean) {
        val vc = videoCapture ?: return emit(CameraEvent.Error(context.getString(R.string.error_video_not_ready)))
        if (recording != null || _state.value.slowMotionExporting) return
        val options = FileOutputOptions.Builder(file).build()
        val pending = vc.output.prepareRecording(context, options).asPersistentRecording()
        startRecordingWith(pending, withAudio)
    }

    @SuppressLint("MissingPermission") // Checked explicitly below.
    private fun startRecordingWith(pending: PendingRecording, withAudio: Boolean) {
        var prepared = pending
        val slowMotion = _state.value.mode == CaptureMode.SLOWMO
        val audioGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!slowMotion && withAudio && audioGranted) prepared = prepared.withAudioEnabled()
        recording = prepared.start(mainExecutor) { event -> onRecordEvent(event) }
    }

    private fun onRecordEvent(event: VideoRecordEvent) {
        if (released) return
        val nanos = event.recordingStats.recordedDurationNanos
        when (event) {
            is VideoRecordEvent.Start -> _state.update { it.copy(recording = RecordingStatus.RECORDING, recordingNanos = 0) }
            is VideoRecordEvent.Pause -> _state.update { it.copy(recording = RecordingStatus.PAUSED, recordingNanos = nanos) }
            is VideoRecordEvent.Resume -> _state.update { it.copy(recording = RecordingStatus.RECORDING, recordingNanos = nanos) }
            is VideoRecordEvent.Status -> _state.update { it.copy(recordingNanos = nanos) }
            is VideoRecordEvent.Finalize -> {
                recording = null
                val slowMoFile = slowMoRecordingFile
                slowMoRecordingFile = null
                _state.update { it.copy(recording = RecordingStatus.IDLE, recordingNanos = 0) }
                val uri = event.outputResults.outputUri
                val failed = event.hasError() && event.error != VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE
                if (slowMoFile != null) {
                    // Software slow motion: finalize wrote a cache clip; re-time it off the main thread.
                    if (failed) {
                        runCatching { slowMoFile.delete() }
                        val message = if (event.error == VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA) {
                            context.getString(R.string.error_recording_empty)
                        } else {
                            context.getString(R.string.error_recording_stopped, event.error)
                        }
                        emit(CameraEvent.Error(message, event.cause))
                    } else if (!slowMoFile.exists() || slowMoFile.length() == 0L) {
                        runCatching { slowMoFile.delete() }
                        emit(CameraEvent.Error(context.getString(R.string.error_recording_empty)))
                    } else {
                        val factor = _state.value.slowMotionOption?.takeIf { !it.hardware }?.factor ?: SlowMotionOption.SOFTWARE_FACTOR
                        startSlowMotionExport(slowMoFile, factor)
                    }
                } else if (failed) {
                    if (uri != android.net.Uri.EMPTY) emit(CameraEvent.VideoSaved(uri))
                    val message = if (event.error == VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA) {
                        // Stopped before the first frame reached the encoder (e.g. right after a camera swap).
                        context.getString(R.string.error_recording_empty)
                    } else {
                        context.getString(R.string.error_recording_stopped, event.error)
                    }
                    emit(CameraEvent.Error(message, event.cause))
                } else if (uri != android.net.Uri.EMPTY) {
                    emit(CameraEvent.VideoSaved(uri))
                }
                // Apply any rotation change that happened while recording.
                videoCapture?.targetRotation = targetRotation
            }
        }
    }

    /** Re-times the software slow-motion clip and publishes it to the gallery. */
    private fun startSlowMotionExport(input: File, factor: Int) {
        val output = File(context.cacheDir, "slowmo_out_" + System.currentTimeMillis() + ".mp4")
        slowMoExportInput = input
        slowMoExportOutput = output
        _state.update { it.copy(slowMotionExporting = true) }
        ioExecutor.execute {
            var publishedUri: android.net.Uri? = null
            var failure: Throwable? = null
            try {
                SlowMotionExporter.export(input, output, factor)
                if (!released) {
                    val target = MediaStoreHelper.target(MediaNaming.Kind.VIDEO, Date())
                    publishedUri = MediaStoreHelper.publish(context.contentResolver, target) { os ->
                        output.inputStream().use { it.copyTo(os) }
                    }
                }
            } catch (e: Exception) {
                failure = e
            } finally {
                runCatching { input.delete() }
                runCatching { output.delete() }
                slowMoExportInput = null
                slowMoExportOutput = null
                val uri = publishedUri
                val error = failure
                mainExecutor.execute {
                    if (released) return@execute
                    _state.update { it.copy(slowMotionExporting = false) }
                    if (uri != null) {
                        emit(CameraEvent.VideoSaved(uri))
                    } else {
                        val reason = error?.message ?: error?.javaClass?.simpleName ?: "unknown"
                        emit(CameraEvent.Error(context.getString(R.string.error_slow_motion_failed, reason), error))
                    }
                }
            }
        }
    }

    fun pauseRecording() {
        if (_state.value.mode == CaptureMode.SLOWMO) return
        recording?.pause()
    }

    fun resumeRecording() {
        if (_state.value.mode == CaptureMode.SLOWMO) return
        recording?.resume()
    }

    fun stopRecording() = recording?.stop()

    private fun closeDualOwner() {
        dualOwner?.close()
        dualOwner = null
    }

    /** Releases resources that outlive the lifecycle-bound use cases. */
    fun release() {
        released = true
        burstRunning = false
        recording?.stop()
        recording = null
        slowMoRecordingFile?.let { runCatching { it.delete() } }
        slowMoRecordingFile = null
        slowMoExportInput?.let { runCatching { it.delete() } }
        slowMoExportOutput?.let { runCatching { it.delete() } }
        slowMoExportInput = null
        slowMoExportOutput = null
        closeDualOwner()
        coach.shutdown()
        analysisExecutor.shutdown()
        extensionExecutor.shutdownNow()
        ioExecutor.shutdownNow()
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private fun emit(event: CameraEvent) {
        if (!_events.tryEmit(event)) Log.w(TAG, "Dropped event $event")
    }

    private fun idOf(info: CameraInfo): String = Camera2CameraInfo.from(info).cameraId

    private fun isFront(info: CameraInfo): Boolean = info.lensFacing == CameraSelector.LENS_FACING_FRONT

    /** Active mode using the bound physical id, or the standalone physical lens key when bound directly. */
    private fun activeModeFor(state: CameraState, zoomRatio: Float = state.zoomRatio): ActiveLensMode {
        val locked = state.currentPhysicalCameraId
            ?: state.lenses.firstOrNull { it.key == state.currentLensKey }?.takeIf { it.isPhysicalLens }?.standaloneCameraId
        return computeActiveLensMode(locked, state.activePhysicalCameraId, zoomRatio)
    }

    private fun updateDiagnostics(diagnostics: LensDiagnostics) {
        val device = "${Build.MANUFACTURER} ${Build.MODEL} · Android API ${Build.VERSION.SDK_INT}"
        val report = diagnostics.format(device)
        CameraDiagnosticsStore.update(report)
        if (BuildConfig.DEBUG) Log.d("LensDiagnostics", report)
    }

    private fun manualCapabilitiesFor(baseInfo: CameraInfo, physicalId: String?): ManualCapabilities {
        if (physicalId == null) return manualCapabilities(baseInfo)
        // Prefer the selected physical lens's own characteristics; never copy the logical
        // camera's full capabilities onto every physical lens.
        val physicalInfo = runCatching {
            baseInfo.physicalCameraInfos.firstOrNull { Camera2CameraInfo.from(it).cameraId == physicalId }
        }.getOrNull()
        if (physicalInfo != null) {
            val caps = manualCapabilities(physicalInfo)
            if (caps != ManualCapabilities.NONE) return caps
        }
        val manager = runCatching { context.getSystemService(CameraManager::class.java) }.getOrNull()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && manager != null) {
            runCatching { manager.getCameraCharacteristics(physicalId) }.getOrNull()?.let {
                return manualCapabilitiesFromCharacteristics(it)
            }
        }
        return ManualCapabilities.NONE
    }

    private fun manualCapabilities(info: CameraInfo): ManualCapabilities = runCatching {
        val c2 = Camera2CameraInfo.from(info)
        buildManualCapabilities(
            caps = c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0),
            iso = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE),
            exposure = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE),
            awb = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: IntArray(0),
            minFocus = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
        )
    }.getOrDefault(ManualCapabilities.NONE)

    private fun manualCapabilitiesFromCharacteristics(chars: CameraCharacteristics): ManualCapabilities = runCatching {
        buildManualCapabilities(
            caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0),
            iso = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE),
            exposure = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE),
            awb = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: IntArray(0),
            minFocus = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
        )
    }.getOrDefault(ManualCapabilities.NONE)

    private fun buildManualCapabilities(
        caps: IntArray,
        iso: android.util.Range<Int>?,
        exposure: android.util.Range<Long>?,
        awb: IntArray,
        minFocus: Float,
    ): ManualCapabilities {
        val manualSensor = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps
        return ManualCapabilities(
            manualSensor = manualSensor,
            isoRange = iso?.let { it.lower..it.upper }?.takeIf { manualSensor },
            exposureRangeNs = exposure?.let { it.lower..minOf(it.upper, MAX_EXPOSURE_NS) }?.takeIf { manualSensor },
            minFocusDiopters = if (manualSensor) minFocus else 0f,
            awbModes = awb.filter { it != CameraMetadata.CONTROL_AWB_MODE_OFF }.toList(),
        )
    }

    companion object {
        private const val TAG = "CameraController"
        private const val DEFAULT_BACK_KEY = "default-back"
        private const val DEFAULT_FRONT_KEY = "default-front"
        private const val EXTENSION_INIT_TIMEOUT_S = 60L
        private const val AUTO_CANCEL_SECONDS = 5L
        private const val HISTOGRAM_INTERVAL_MS = 125L
        private const val PEAKING_INTERVAL_MS = 100L

        /** Upper bound on one burst, so a stuck finger cannot fill the storage. */
        const val MAX_BURST = 30
        private const val DEFAULT_ISO = 100
        private const val DEFAULT_EXPOSURE_NS = 16_666_666L

        /** Longer exposures stall the preview for seconds per frame; cap the UI at 4 s. */
        private const val MAX_EXPOSURE_NS = 4_000_000_000L

        init {
            // ExtensionIds mirrors ExtensionMode so the core layer stays Android-free.
            check(ExtensionIds.NIGHT == ExtensionMode.NIGHT && ExtensionIds.BOKEH == ExtensionMode.BOKEH && ExtensionIds.HDR == ExtensionMode.HDR) {
                "ExtensionIds out of sync with androidx.camera.extensions.ExtensionMode"
            }
        }
    }
}
