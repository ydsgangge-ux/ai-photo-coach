package com.customcamera.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.Insets
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.customcamera.app.R
import com.customcamera.app.camera.CameraController
import com.customcamera.app.camera.CameraEvent
import com.customcamera.app.camera.CameraState
import com.customcamera.app.camera.LensDescriptor
import com.customcamera.app.camera.RecordingStatus
import com.customcamera.app.coach.CoachUiState
import com.customcamera.app.coach.burst.PickReason
import com.customcamera.app.coach.burst.ShotInspector
import com.customcamera.app.coach.burst.ShotScorer
import com.customcamera.app.coach.cloud.CloudAdvisor
import com.customcamera.app.coach.cloud.CloudConfig
import com.customcamera.app.coach.cloud.CloudPresets
import com.customcamera.app.coach.cloud.SceneAdvice
import com.customcamera.app.coach.effects.EffectLibrary
import com.customcamera.app.coach.effects.PhotoLoader
import com.customcamera.app.coach.match.MatchReferenceLoader
import com.customcamera.app.coach.match.ReferencePreset
import com.customcamera.app.coach.match.ReferencePresets
import com.customcamera.app.coach.model.Suggestion
import com.customcamera.app.coach.portrait.PortraitShot
import com.customcamera.app.coach.score.ScorePart
import com.customcamera.app.coach.style.ShootingStyle
import com.customcamera.app.coach.style.ShootingStyles
import com.customcamera.app.core.AspectOption
import com.customcamera.app.core.CaptureMode
import com.customcamera.app.core.FlashOption
import com.customcamera.app.core.OrientationMath
import com.customcamera.app.core.PipLayout
import com.customcamera.app.core.ScanContent
import com.customcamera.app.core.SlowMotionOption
import com.customcamera.app.core.TimeFormat
import com.customcamera.app.core.TimerOption
import com.customcamera.app.core.VideoQualityOption
import com.customcamera.app.core.ViewfinderGeometry
import com.customcamera.app.core.VolumeKeyAction
import com.customcamera.app.core.LensMath
import com.customcamera.app.core.LensMath.LensCategory
import com.customcamera.app.core.ZoomMath
import com.customcamera.app.databinding.ActivityCameraBinding
import com.customcamera.app.gallery.MediaRepository
import com.customcamera.app.gallery.MediaViewerActivity
import com.customcamera.app.gallery.MotionPhoto
import com.customcamera.app.scan.ScanActions
import com.customcamera.app.settings.AppLanguage
import com.customcamera.app.settings.AppSettings
import com.customcamera.app.settings.SettingsActivity
import com.customcamera.app.util.AppShortcuts
import com.customcamera.app.util.BitmapDecoding
import com.customcamera.app.util.CaptureFeedback
import com.customcamera.app.util.LocationTracker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import androidx.activity.result.PickVisualMediaRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The viewfinder. Launcher entry point and handler for system camera intents
 * (IMAGE_CAPTURE, VIDEO_CAPTURE, STILL_IMAGE_CAMERA, VIDEO_CAMERA).
 */
class CameraActivity : AppCompatActivity() {

    /** How the activity was launched; capture intents return a result instead of saving to the gallery. */
    private enum class LaunchMode { NORMAL, IMAGE_CAPTURE, VIDEO_CAPTURE }

    private lateinit var binding: ActivityCameraBinding
    private lateinit var settings: AppSettings
    private lateinit var controller: CameraController
    private lateinit var proPanel: ProPanelController
    private lateinit var feedback: CaptureFeedback
    private lateinit var location: LocationTracker
    private lateinit var viewfinderLayout: ViewfinderLayout
    private val repository by lazy { MediaRepository.get(this) }

    private var launchMode = LaunchMode.NORMAL
    private var secureLaunch = false
    private var cameraStarted = false
    private var renderedModes: List<CaptureMode> = emptyList()
    private var renderedSlowMotionOptions: List<SlowMotionOption> = emptyList()
    private var renderedPresets: List<Float> = emptyList()
    private var lastRendered: CameraState? = null
    private var lastCoachState: CoachUiState? = null
    private var updatingTabs = false
    private var matchThumb: android.graphics.Bitmap? = null
    private var matchLoading = false
    private var matchChip: TextView? = null
    private var matchExitChip: TextView? = null
    private val styleChips = mutableListOf<TextView>()
    private val portraitChips = mutableMapOf<PortraitShot, TextView>()
    private var lensApplyChip: TextView? = null
    private var lastMatchEvAt = 0L
    private val burstUris = mutableListOf<Uri>()
    private var burstActive = false
    private var burstFinalizeJob: Job? = null
    private var aiChip: TextView? = null
    private var aiBusy = false

    private var deviceOrientation = 0

    /** Last system-bar / cutout insets, re-applied whenever the control arrangement changes. */
    private var systemBars = Insets.NONE
    private var cutoutTop = 0
    private var countdownJob: Job? = null
    private var liveLabelJob: Job? = null
    private var captureBusy = false
    private var motionBusy = false
    private var motionCombining = false
    private var motionVideoReady = false
    private var motionDiscardVideo = false
    private var motionJob: Job? = null
    private var motionCover: File? = null
    private var motionVideo: File? = null
    private var currentScan: ScanContent? = null
    private var lastCaptureUri: Uri? = null
    private var reviewFile: File? = null

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> settingsDirty = true }
    private var settingsDirty = false

    private val requiredPermissions: Array<String>
        get() = buildList {
            add(Manifest.permission.CAMERA)
            // Writing to MediaStore outside our own entries needs this before scoped storage.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }.toTypedArray()

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.CAMERA] == true || hasCameraPermission()) {
            binding.permissionPanel.isVisible = false
            startCamera()
        } else {
            showPermissionPanel()
        }
    }

    private val audioPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(this, R.string.permission_audio_denied, Toast.LENGTH_SHORT).show()
        beginRecording()
    }

    private val matchPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) loadMatchReference(uri)
    }

    // ---------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // Phones stay portrait (manifest); large screens follow the device, as Android 16+
        // enforces anyway, so tablets and unfolded foldables get the landscape layout.
        applyOrientationLock(resources.configuration)
        binding = ActivityCameraBinding.inflate(layoutInflater)
        setContentView(binding.root)
        viewfinderLayout = ViewfinderLayout(binding)

        settings = AppSettings(this)
        feedback = CaptureFeedback()
        location = LocationTracker(this)
        controller = CameraController(this, this, binding.previewView, settings)
        controller.coach.tilt.displayRotationProvider = { displayRotation() / 90 }
        // Best guess before the first layout; the root layout listener corrects it.
        controller.onWindowChanged(resources.configuration.let { it.screenWidthDp > it.screenHeightDp }, displayRotation())
        proPanel = ProPanelController(this, binding.proPanel, controller)

        parseLaunchIntent(intent)
        setupWindow()
        setupControls()
        setupStyleRow()
        setupGestures()
        setupOrientation()
        collectCamera()

        binding.screenFlashView.setScreenFlashWindow(window)
        controller.screenFlash = binding.screenFlashView.screenFlash
        settings.registerListener(prefListener)

        if (hasCameraPermission()) startCamera() else permissionLauncher.launch(requiredPermissions)
        if (savedInstanceState == null && launchMode == LaunchMode.NORMAL) AppShortcuts.publish(this)
    }

    /**
     * Folding or unfolding changes smallestScreenWidthDp without recreating the activity
     * (configChanges), so the lock is re-decided here as well as in onCreate.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientationLock(newConfig)
    }

    private fun applyOrientationLock(config: android.content.res.Configuration) {
        val wanted = if (config.smallestScreenWidthDp >= LARGE_SCREEN_DP) {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        if (requestedOrientation != wanted) requestedOrientation = wanted
    }

    override fun onResume() {
        super.onResume()
        controller.coach.tilt.displayRotationProvider = { displayRotation() / 90 }
        if (settings.coachEnabled) controller.coach.startTilt()
        applyViewSettings()
        if (settingsDirty && cameraStarted) {
            settingsDirty = false
            controller.histogramEnabled = histogramWanted()
            controller.focusPeakingEnabled = settings.focusPeaking
            controller.refreshFromSettings()
        }
        if (!cameraStarted && hasCameraPermission()) {
            binding.permissionPanel.isVisible = false
            startCamera()
        }
        if (settings.saveLocation) location.start()
        if (launchMode == LaunchMode.NORMAL && !secureLaunch) refreshThumbnail()
    }

    override fun onPause() {
        cancelCountdown()
        if (motionBusy) failMotionCapture()
        controller.coach.stopTilt()
        controller.stopBurst()
        location.stop()
        // A recording in progress is stopped when the viewfinder leaves the screen,
        // matching system camera behaviour and avoiding a background camera.
        if (controller.isRecording) controller.stopRecording()
        super.onPause()
    }

    override fun onDestroy() {
        motionJob?.cancel()
        if (motionBusy) {
            if (controller.isRecording) {
                motionDiscardVideo = true
                controller.stopRecording()
            }
            cleanupMotionFiles()
        }
        settings.unregisterListener(prefListener)
        orientationListener.disable()
        binding.root.removeCallbacks(deferredIconTurn)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        controller.release()
        feedback.release()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseLaunchIntent(intent)
        applyLaunchModeUi()
        // Force the mode tabs to rebuild for the new launch mode.
        renderedModes = emptyList()
        if (cameraStarted) {
            controller.setMode(initialMode())
            render(controller.state.value)
        }
    }

    /** Hides gallery/settings entry points for capture intents and lock-screen launches. */
    private fun applyLaunchModeUi() {
        val restricted = launchMode != LaunchMode.NORMAL || secureLaunch
        binding.thumbnail.isVisible = !restricted
        binding.settingsButton.isVisible = !secureLaunch
        if (launchMode == LaunchMode.NORMAL) binding.reviewPanel.isVisible = false
    }

    // ---------------------------------------------------------------------
    // Setup
    // ---------------------------------------------------------------------

    private fun parseLaunchIntent(intent: Intent) {
        launchMode = when (intent.action) {
            MediaStore.ACTION_IMAGE_CAPTURE, MediaStore.ACTION_IMAGE_CAPTURE_SECURE -> LaunchMode.IMAGE_CAPTURE
            MediaStore.ACTION_VIDEO_CAPTURE -> LaunchMode.VIDEO_CAPTURE
            else -> LaunchMode.NORMAL
        }
        intent.getStringExtra(AppShortcuts.EXTRA_SHORTCUT_ID)?.let { AppShortcuts.reportUsed(this, it) }
        secureLaunch = intent.action == MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE ||
            intent.action == MediaStore.ACTION_IMAGE_CAPTURE_SECURE
        if (secureLaunch && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            // Usable from the lock screen; gallery and settings stay locked away below.
            setShowWhenLocked(true)
        }
    }

    private fun initialMode(): CaptureMode = when {
        launchMode == LaunchMode.IMAGE_CAPTURE -> CaptureMode.PHOTO
        launchMode == LaunchMode.VIDEO_CAPTURE -> CaptureMode.VIDEO
        intent.action == MediaStore.INTENT_ACTION_VIDEO_CAMERA -> CaptureMode.VIDEO
        intent.action == MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA ||
            intent.action == MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE -> CaptureMode.PHOTO
        intent.hasExtra(EXTRA_MODE) -> CaptureMode.fromKey(intent.getStringExtra(EXTRA_MODE))
        else -> settings.lastMode
    }

    private fun setupWindow() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, binding.root).apply {
            hide(WindowInsetsCompat.Type.statusBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val types = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            systemBars = insets.getInsetsIgnoringVisibility(types)
            cutoutTop = insets.getInsets(WindowInsetsCompat.Type.displayCutout()).top
            applyInsetMargins()
            insets
        }
        binding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val landscape = ViewfinderGeometry.isLandscape(binding.root.width, binding.root.height)
            if (viewfinderLayout.landscape != landscape) {
                // Re-arranging inside a layout pass would be dropped; do it on the next frame.
                binding.root.post { applyArrangement(landscape) }
            } else {
                layoutPreview(controller.state.value)
            }
        }
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, null)
    }

    /** Switches the controls between portrait and landscape and rebinds the crop to match. */
    private fun applyArrangement(landscape: Boolean) {
        if (!viewfinderLayout.apply(landscape)) return
        applyInsetMargins()
        notifyWindowChanged()
        rotateIcons()
        renderTopBar(controller.state.value)
        layoutPreview(controller.state.value)
    }

    /**
     * Keeps controls clear of system bars and the cutout. Portrait: top bar under the
     * cutout, shutter row above the navigation bar. Landscape: the rail spans the
     * height, so both the rail and the mode tabs sit above the navigation bar.
     */
    private fun applyInsetMargins() {
        val bars = systemBars
        val landscape = viewfinderLayout.landscape == true
        val top = max(bars.top, cutoutTop)
        binding.topBar.updateLayoutParams<androidx.constraintlayout.widget.ConstraintLayout.LayoutParams> { topMargin = top }
        binding.bottomRow.updateLayoutParams<androidx.constraintlayout.widget.ConstraintLayout.LayoutParams> {
            topMargin = if (landscape) top else 0
            bottomMargin = bars.bottom
        }
        binding.modeTabs.updateLayoutParams<androidx.constraintlayout.widget.ConstraintLayout.LayoutParams> {
            bottomMargin = if (landscape) bars.bottom else 0
        }
        binding.controls.setPadding(bars.left, 0, bars.right, 0)
        binding.reviewActions.setPadding(24.dp + bars.left, 24.dp, 24.dp + bars.right, 24.dp + bars.bottom)
    }

    @Suppress("DEPRECATION") // Activity.display needs API 30; windowManager.defaultDisplay is the same display here.
    private fun displayRotation(): Int = (binding.root.display ?: windowManager.defaultDisplay)?.rotation ?: 0

    /** Tells the controller the current window shape and display rotation (it rebinds only on a change). */
    private fun notifyWindowChanged() {
        val landscape = viewfinderLayout.landscape ?: return
        controller.onWindowChanged(landscape, displayRotation())
    }

    /** A 180° turn (landscape ↔ reverse landscape) rotates the display without a configuration change. */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != binding.root.display?.displayId) return
            rotateIcons()
            notifyWindowChanged()
        }
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
    }

    private fun setupControls() {
        binding.shutterButton.setOnClickListener { onShutter() }
        // Hold for a burst (Photo/Pro); lifting the finger ends it.
        binding.shutterButton.setOnLongClickListener { startBurst() }
        binding.shutterButton.onRelease = { controller.stopBurst() }
        binding.snapshotButton.setOnClickListener { takeSnapshot() }
        binding.flipButton.setOnClickListener { flipCamera() }
        binding.thumbnail.setOnClickListener { openLastCapture() }
        binding.settingsButton.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        binding.coachButton.setOnClickListener { toggleCoach() }
        binding.lensButton.setOnClickListener { showLensPicker() }
        binding.flipButton.setOnLongClickListener { showLensPicker(); true }
        binding.zoomWheel.onZoomChanged = { ratio -> controller.setZoomRatio(ratio) }
        binding.zoomWheel.onZoomFinished = { ratio ->
            controller.setZoomRatio(ratio)
            feedback.haptic(binding.zoomWheel, settings.haptics)
        }
        binding.pauseButton.setOnClickListener {
            if (controller.state.value.recording == RecordingStatus.PAUSED) controller.resumeRecording() else controller.pauseRecording()
        }
        binding.flashButton.setOnClickListener {
            val st = controller.state.value
            var next = FlashOption.next(st.flash, st.mode.usesTorch)
            // Front cameras without a flash unit use the screen, which has no "auto".
            if (!st.mode.usesTorch && !st.hasFlashUnit && next == FlashOption.AUTO) next = FlashOption.ON
            controller.setFlash(next)
            if (!st.mode.usesTorch) settings.flash = next
            if (next == FlashOption.TORCH) showTorchBar()
        }
        // Long-press re-opens the torch brightness slider while the torch is on.
        binding.flashButton.setOnLongClickListener {
            val st = controller.state.value
            (st.mode.usesTorch && st.flash == FlashOption.TORCH && st.torchStrengthAdjustable).also { if (it) showTorchBar() }
        }
        binding.torchSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) controller.setTorchStrength(value.toInt())
        }
        binding.torchSlider.addOnSliderTouchListener(object : com.google.android.material.slider.Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: com.google.android.material.slider.Slider) {
                binding.torchBar.removeCallbacks(hideTorchBar)
            }
            override fun onStopTrackingTouch(slider: com.google.android.material.slider.Slider) {
                binding.torchBar.postDelayed(hideTorchBar, EV_HIDE_MS)
            }
        })
        binding.timerButton.setOnClickListener {
            settings.timer = settings.timer.next()
            renderTopBar(controller.state.value)
        }
        binding.aspectButton.setOnClickListener {
            val st = controller.state.value
            if (st.mode.isVideo) {
                cycleVideoQuality()
            } else {
                val next = st.aspect.next()
                settings.aspect = next
                controller.setAspect(next)
            }
        }
        binding.hdrButton.setOnClickListener {
            val enabled = !controller.state.value.hdrEnabled
            controller.setHdr(enabled)
            getPreferences(MODE_PRIVATE).edit { putBoolean(STATE_HDR, enabled) }
        }
        binding.permissionButton.setOnClickListener {
            if (permanentlyDenied()) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            } else {
                permissionLauncher.launch(requiredPermissions)
            }
        }
        binding.modeTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                if (updatingTabs) return
                val mode = tab.tag as? CaptureMode ?: return
                selectMode(mode)
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })

        // Scan result actions.
        binding.scanCard.scanDismiss.setOnClickListener { dismissScan() }
        binding.scanCard.scanCopy.setOnClickListener { currentScan?.let { ScanActions.copy(this, it.raw) } }
        binding.scanCard.scanShare.setOnClickListener { currentScan?.let { ScanActions.share(this, it.raw) } }
        binding.scanCard.scanPrimary.setOnClickListener { currentScan?.let { ScanActions.performPrimary(this, it) } }

        // Capture-intent review.
        binding.reviewRetake.setOnClickListener {
            reviewFile?.delete()
            reviewFile = null
            binding.reviewPanel.isVisible = false
        }
        binding.reviewUse.setOnClickListener { deliverImageResult() }

        binding.exposureSlider.onValueChanged = { index -> controller.setExposureIndex(index) }
        binding.exposureSlider.onInteraction = { dragging ->
            binding.exposureSlider.removeCallbacks(hideExposureSlider)
            if (!dragging) binding.exposureSlider.postDelayed(hideExposureSlider, EV_HIDE_MS)
        }

        applyLaunchModeUi()
    }

    private val hideExposureSlider = Runnable { binding.exposureSlider.isVisible = false }
    private val hideTorchBar = Runnable { binding.torchBar.isVisible = false }

    /** Shows the torch brightness slider briefly (only on devices with adjustable torch strength). */
    private fun showTorchBar() {
        val st = controller.state.value
        if (!st.torchStrengthAdjustable) return
        binding.torchSlider.valueTo = st.torchStrengthMax.toFloat()
        binding.torchSlider.value = st.torchStrength.coerceIn(1, st.torchStrengthMax).toFloat()
        binding.torchBar.isVisible = true
        binding.torchBar.removeCallbacks(hideTorchBar)
        binding.torchBar.postDelayed(hideTorchBar, EV_HIDE_MS)
    }

    // The listener calls performClick() on ACTION_UP, and the container carries a
    // content description, so accessibility services still see a clickable preview.
    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        var scaling = false
        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                scaling = true
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val st = controller.state.value
                controller.setZoomRatio(ZoomMath.applyPinch(st.zoomRatio, detector.scaleFactor, st.minZoom, st.maxZoom))
                return true
            }
        })
        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (scaling) return false
                onPreviewTap(e.x, e.y, lock = false)
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (scaling) return
                onPreviewTap(e.x, e.y, lock = true)
            }

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (scaling || e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                val threshold = 80.dp
                return when {
                    abs(dx) > abs(dy) && abs(dx) > threshold -> { stepMode(if (dx < 0) 1 else -1); true }
                    abs(dy) > threshold && abs(velocityY) > 600 -> { flipCamera(); true }
                    else -> false
                }
            }
        })
        binding.previewContainer.setOnTouchListener { view, event ->
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                if (event.actionMasked == MotionEvent.ACTION_UP && !scaling) view.performClick()
                scaling = false
            }
            true
        }
    }

    private val orientationListener by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                val snapped = OrientationMath.snap(degrees, deviceOrientation)
                if (snapped == deviceOrientation) return
                deviceOrientation = snapped
                controller.setTargetRotation(OrientationMath.surfaceRotation(snapped))
                binding.levelView.deviceOrientation = snapped
                // When the display can rotate too, turning the icons now would spin them
                // 90° and straight back once the display follows (the sensor fires first).
                if (displayMayFollowDevice()) {
                    binding.root.removeCallbacks(deferredIconTurn)
                    binding.root.postDelayed(deferredIconTurn, DISPLAY_FOLLOW_GRACE_MS)
                } else {
                    rotateIcons()
                }
            }
        }
    }

    /** Icon turn for a device rotation the display did not follow (see [orientationListener]). */
    private val deferredIconTurn = Runnable { rotateIcons() }

    /** True when the window rotates with the device: unlocked (large screens) and auto-rotate on. */
    private fun displayMayFollowDevice(): Boolean =
        requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED &&
            Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1

    private fun setupOrientation() {
        if (orientationListener.canDetectOrientation()) orientationListener.enable()
    }

    /** Device orientation relative to the display: how far icons must counter-rotate. */
    private fun uiOrientation(): Int = OrientationMath.uiOrientation(deviceOrientation, displayRotation())

    private fun rotateIcons() {
        binding.root.removeCallbacks(deferredIconTurn)
        val ui = uiOrientation()
        val views = listOf<View>(
            binding.settingsButton, binding.flashButton, binding.timerButton, binding.aspectButton, binding.hdrButton,
            binding.lensButton, binding.thumbnail, binding.flipButton, binding.pauseButton, binding.countdownText,
            binding.snapshotButton,
        ) + (0 until binding.zoomBar.childCount).map { binding.zoomBar.getChildAt(it) }
        views.forEach { v ->
            v.animate().rotation(OrientationMath.iconRotation(ui, v.rotation)).setDuration(220).start()
        }
    }

    // ---------------------------------------------------------------------
    // Camera start and state rendering
    // ---------------------------------------------------------------------

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun permanentlyDenied() =
        !hasCameraPermission() && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)

    private fun showPermissionPanel() {
        binding.permissionPanel.isVisible = true
        binding.permissionButton.setText(if (permanentlyDenied()) R.string.permission_settings else R.string.permission_grant)
    }

    private fun startCamera() {
        if (cameraStarted) return
        cameraStarted = true
        controller.histogramEnabled = histogramWanted()
        controller.focusPeakingEnabled = settings.focusPeaking
        val front = if (intent.hasExtra(EXTRA_FRONT)) intent.getBooleanExtra(EXTRA_FRONT, false) else settings.lastFacingFront
        val hdr = getPreferences(MODE_PRIVATE).getBoolean(STATE_HDR, false)
        lifecycleScope.launch {
            val ok = controller.start(initialMode(), front, settings.lastCameraId, settings.flash, settings.aspect, hdr)
            if (!ok) Toast.makeText(this@CameraActivity, R.string.error_no_camera, Toast.LENGTH_LONG).show()
        }
    }

    private fun collectCamera() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { controller.state.collect { render(it) } }
                launch { controller.events.collect { onCameraEvent(it) } }
                launch { controller.coach.state.collect { renderCoach(it) } }
            }
        }
    }

    private fun render(state: CameraState) {
        val previous = lastRendered
        lastRendered = state
        renderModes(state)
        renderTopBar(state)
        renderStyleRow(state)
        renderSlowMotion(state)
        renderZoom(state)
        renderRecording(state)
        updateCoachOverlay(state)
        updateBurstFinalize(state)

        val mode = state.mode
        // INVISIBLE (not GONE) keeps the thumbnail/flip positions anchored to the shutter.
        binding.shutterButton.isInvisible = mode == CaptureMode.SCAN
        binding.shutterButton.style = when {
            state.recording != RecordingStatus.IDLE -> ShutterButton.Style.RECORDING
            mode.isVideo -> ShutterButton.Style.VIDEO
            else -> ShutterButton.Style.PHOTO
        }
        binding.proPanel.root.isVisible = mode == CaptureMode.PRO
        if (mode == CaptureMode.PRO) proPanel.render(state)
        binding.barcodeOverlay.isVisible = mode == CaptureMode.SCAN
        if (mode != CaptureMode.SCAN) dismissScan()
        binding.statusText.isVisible = state.slowMotionExporting || mode == CaptureMode.SCAN && currentScan == null ||
            captureBusy || state.burstShots > 0
        if (state.slowMotionExporting) binding.statusText.setText(R.string.slow_motion_processing)
        if (mode == CaptureMode.SCAN && currentScan == null) binding.statusText.setText(R.string.scan_hint)
        if (state.burstShots > 0) binding.statusText.text = getString(R.string.burst_count, state.burstShots)
        binding.histogram.isVisible = controller.histogramEnabled && mode.isPhotoLike && !mode.usesExtension
        val peaking = mode == CaptureMode.PRO && state.peakingAvailable && state.manual.focusDiopters != null &&
            state.manualCapabilities.manualFocus
        if (binding.focusPeaking.isVisible && !peaking) binding.focusPeaking.clear()
        binding.focusPeaking.isVisible = peaking
        if (!(mode.usesTorch && state.flash == FlashOption.TORCH && state.torchStrengthAdjustable)) binding.torchBar.isVisible = false
        applyViewSettings()

        if (previous == null || previous.mode != mode || previous.aspect != state.aspect) layoutPreview(state)
        // A DUAL rotation change is deferred while recording; apply it once the clip ends.
        if (previous != null && previous.recording != RecordingStatus.IDLE && state.recording == RecordingStatus.IDLE) notifyWindowChanged()
        if (previous?.mode != mode) {
            settings.lastMode = mode
            binding.exposureSlider.isVisible = false
            binding.focusIndicator.clear()
            updateLiveLabelLoop(mode == CaptureMode.PRO)
            if (mode == CaptureMode.DUAL && previous != null) Toast.makeText(this, R.string.dual_hint, Toast.LENGTH_SHORT).show()
            if (mode == CaptureMode.SLOWMO) Toast.makeText(this, R.string.slowmo_hint, Toast.LENGTH_SHORT).show()
        }
        // DUAL reports its main camera; it must not overwrite the user's normal camera choice.
        val lensChanged = previous != null &&
            (previous.currentLensKey != state.currentLensKey || previous.currentCameraId != state.currentCameraId)
        if (lensChanged && state.currentCameraId != null && mode != CaptureMode.DUAL) {
            settings.lastFacingFront = state.isFront
            settings.lastCameraId = controller.selectedCameraId
        }
    }

    private fun renderModes(state: CameraState) {
        val captureIntent = launchMode != LaunchMode.NORMAL
        // INVISIBLE (not GONE) while recording: keeps the zoom bar in place and holds the snapshot button's slot.
        binding.modeTabs.visibility = when {
            captureIntent -> View.GONE
            state.recording != RecordingStatus.IDLE || state.slowMotionExporting -> View.INVISIBLE
            else -> View.VISIBLE
        }
        val modes = when (launchMode) {
            LaunchMode.IMAGE_CAPTURE -> listOf(CaptureMode.PHOTO)
            LaunchMode.VIDEO_CAPTURE -> listOf(CaptureMode.VIDEO)
            LaunchMode.NORMAL -> state.availableModes
        }
        updatingTabs = true
        if (modes != renderedModes) {
            renderedModes = modes
            binding.modeTabs.removeAllTabs()
            modes.forEach { mode ->
                binding.modeTabs.addTab(binding.modeTabs.newTab().setText(modeLabel(mode)).setTag(mode), false)
            }
        }
        val index = modes.indexOf(state.mode)
        if (index >= 0 && binding.modeTabs.selectedTabPosition != index) {
            binding.modeTabs.getTabAt(index)?.select()
            binding.modeTabs.post { binding.modeTabs.setScrollPosition(index, 0f, true) }
        }
        updatingTabs = false
    }

    private fun renderTopBar(state: CameraState) {
        val mode = state.mode
        val recording = state.recording != RecordingStatus.IDLE
        val locked = recording || state.slowMotionExporting
        val flashUsable = when {
            mode.usesTorch -> state.hasFlashUnit
            mode.usesExtension || mode == CaptureMode.DUAL -> false
            else -> state.hasFlashUnit || state.isFront
        }
        binding.flashButton.isVisible = flashUsable
        val (icon, description) = when {
            mode.usesTorch && state.flash == FlashOption.TORCH -> R.drawable.ic_torch to R.string.cd_torch_on
            mode.usesTorch -> R.drawable.ic_flash_off to R.string.cd_torch_off
            state.flash == FlashOption.AUTO -> R.drawable.ic_flash_auto to R.string.cd_flash_auto
            state.flash == FlashOption.ON -> R.drawable.ic_flash_on to R.string.cd_flash_on
            else -> R.drawable.ic_flash_off to R.string.cd_flash_off
        }
        binding.flashButton.setIconResource(icon)
        binding.flashButton.contentDescription = getString(description)
        binding.flashButton.iconTint = ContextCompat.getColorStateList(
            this, if (state.flash != FlashOption.OFF && flashUsable) R.color.accent else R.color.white,
        )

        val timer = settings.timer
        binding.timerButton.isVisible = mode != CaptureMode.SCAN && !locked
        binding.timerButton.text = if (timer == TimerOption.OFF) "" else getString(R.string.timer_seconds, timer.seconds)
        binding.timerButton.contentDescription = getString(
            R.string.cd_timer, if (timer == TimerOption.OFF) getString(R.string.timer_off) else getString(R.string.timer_seconds, timer.seconds),
        )
        binding.timerButton.iconTint = ContextCompat.getColorStateList(this, if (timer == TimerOption.OFF) R.color.white else R.color.accent)

        binding.aspectButton.isVisible = mode != CaptureMode.SCAN && mode != CaptureMode.MOTION && mode != CaptureMode.SLOWMO && !locked
        binding.aspectButton.text = when {
            // Concurrent streams top out below 4K; the controller records DUAL at most at FHD.
            mode == CaptureMode.DUAL && settings.videoQuality == VideoQualityOption.UHD -> VideoQualityOption.FHD.label
            mode.isVideo -> settings.videoQuality.label
            else -> state.aspect.label(landscape = viewfinderLayout.landscape == true)
        }
        binding.aspectButton.contentDescription = getString(R.string.cd_aspect, binding.aspectButton.text)

        binding.hdrButton.isVisible = state.hdrAvailable && mode == CaptureMode.PHOTO
        binding.hdrButton.setTextColor(ContextCompat.getColor(this, if (state.hdrEnabled) R.color.accent else R.color.white))
        binding.hdrButton.alpha = if (state.hdrEnabled) 1f else 0.7f

        val coachMode = mode == CaptureMode.PHOTO || mode == CaptureMode.PRO
        binding.coachButton.isVisible = coachMode && !locked
        binding.coachButton.setTextColor(
            ContextCompat.getColor(this, if (settings.coachEnabled) R.color.accent else R.color.white),
        )
        binding.coachButton.alpha = if (settings.coachEnabled) 1f else 0.65f

        val hasLensChoices = hasLensChoices(state)
        binding.lensButton.isVisible = hasLensChoices && mode != CaptureMode.DUAL && !state.slowMotionExporting &&
            !(recording && (mode == CaptureMode.MOTION || mode == CaptureMode.SLOWMO))
        binding.settingsButton.isVisible = !locked && !secureLaunch
        binding.flipButton.isVisible = state.lenses.any { it.isFront } && state.lenses.any { !it.isFront } &&
            !state.slowMotionExporting && !(recording && (mode == CaptureMode.DUAL || mode == CaptureMode.SLOWMO))
        binding.flipButton.contentDescription = getString(if (mode == CaptureMode.DUAL) R.string.cd_swap_dual else R.string.cd_flip)
    }

    private fun renderZoom(state: CameraState) {
        val showBar = state.mode != CaptureMode.PRO && state.mode != CaptureMode.SCAN && state.maxZoom > state.minZoom
        binding.zoomBar.isVisible = showBar
        binding.zoomWheel.isVisible = showBar
        if (!showBar) return
        binding.zoomWheel.setRange(state.minZoom, state.maxZoom)
        binding.zoomWheel.setZoom(state.zoomRatio)
        // Front cameras only offer digital zoom; chips beyond 2x are noise there (pinch still reaches max).
        val chipMax = if (state.isFront) min(state.maxZoom, FRONT_ZOOM_CHIP_MAX) else state.maxZoom
        val presets = ZoomMath.presets(state.minZoom, chipMax)
        if (presets != renderedPresets) {
            renderedPresets = presets
            binding.zoomBar.removeAllViews()
            presets.forEach { ratio ->
                val chip = TextView(this).apply {
                    layoutParams = android.widget.LinearLayout.LayoutParams(resources.getDimensionPixelSize(R.dimen.zoom_chip), resources.getDimensionPixelSize(R.dimen.zoom_chip)).apply {
                        marginStart = 2.dp
                        marginEnd = 2.dp
                    }
                    gravity = android.view.Gravity.CENTER
                    setBackgroundResource(R.drawable.bg_round_scrim)
                    setTextColor(ContextCompat.getColorStateList(this@CameraActivity, R.color.zoom_chip_text))
                    textSize = 12f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    rotation = OrientationMath.iconRotation(uiOrientation(), 0f)
                    setOnClickListener { controller.setZoomRatio(ratio); feedback.haptic(this, settings.haptics) }
                }
                binding.zoomBar.addView(chip)
            }
        }
        val active = ZoomMath.activePresetIndex(presets, state.zoomRatio)
        presets.forEachIndexed { i, ratio ->
            val chip = binding.zoomBar.getChildAt(i) as TextView
            val selected = i == active
            chip.isSelected = selected
            val label = if (selected) ZoomMath.format(state.zoomRatio) else ZoomMath.format(ratio)
            chip.text = label
            chip.contentDescription = getString(R.string.cd_zoom, ZoomMath.format(ratio))
        }
    }

    private fun renderRecording(state: CameraState) {
        val recording = state.recording != RecordingStatus.IDLE
        binding.recordingChip.isVisible = recording
        binding.recordingTime.text = if (state.recording == RecordingStatus.PAUSED) {
            getString(R.string.recording_paused_time, TimeFormat.recording(state.recordingNanos))
        } else {
            TimeFormat.recording(state.recordingNanos)
        }
        binding.recordingDot.alpha = if (state.recording == RecordingStatus.PAUSED) 0.4f else 1f
        binding.pauseButton.isVisible = recording && state.mode != CaptureMode.MOTION && state.mode != CaptureMode.SLOWMO
        binding.snapshotButton.isVisible = recording && state.mode == CaptureMode.VIDEO && state.snapshotAvailable &&
            launchMode == LaunchMode.NORMAL
        binding.thumbnail.isVisible = !recording && launchMode == LaunchMode.NORMAL && !secureLaunch
        binding.pauseButton.setIconResource(if (state.recording == RecordingStatus.PAUSED) R.drawable.ic_videocam else R.drawable.ic_pause)
        binding.pauseButton.contentDescription = getString(
            if (state.recording == RecordingStatus.PAUSED) R.string.cd_resume_recording else R.string.cd_pause_recording,
        )
    }


    /** Builds and updates the slow-motion recipe chips (hardware rates + software fallback). */
    private fun renderSlowMotion(state: CameraState) {
        val options = if (state.mode == CaptureMode.SLOWMO) state.slowMotionOptions else emptyList()
        val recording = state.recording != RecordingStatus.IDLE
        val show = options.isNotEmpty() && !recording && !state.slowMotionExporting
        binding.slowMotionScroll.isVisible = show
        if (options != renderedSlowMotionOptions) {
            renderedSlowMotionOptions = options
            binding.slowMotionRow.removeAllViews()
            options.forEach { option ->
                val label = if (option.hardware) {
                    getString(R.string.slowmo_option_hw, option.factor, option.fps)
                } else {
                    getString(R.string.slowmo_option_sw, option.factor)
                }
                val chip = TextView(this).apply {
                    setPadding(12.dp, 6.dp, 12.dp, 6.dp)
                    setBackgroundResource(R.drawable.bg_round_scrim)
                    setTextColor(ContextCompat.getColorStateList(this@CameraActivity, R.color.zoom_chip_text))
                    textSize = 12f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        marginStart = 2.dp
                        marginEnd = 2.dp
                    }
                    text = label
                    setOnClickListener {
                        controller.setSlowMotionOption(option)
                        feedback.haptic(this, settings.haptics)
                    }
                }
                binding.slowMotionRow.addView(chip)
            }
        }
        if (!show) return
        options.forEachIndexed { i, option ->
            val chip = binding.slowMotionRow.getChildAt(i) as? TextView ?: return@forEachIndexed
            val selected = if (option.hardware) {
                state.slowMotionHardware && state.slowMotionOption?.id == option.id
            } else {
                !state.slowMotionHardware && state.slowMotionOption != null
            }
            chip.isSelected = selected
            chip.alpha = if (selected) 1f else 0.72f
        }
    }

    /**
     * Sizes the preview to the capture aspect ratio: under the top bar in portrait,
     * centred beside the shutter rail in landscape ([ViewfinderGeometry]).
     */
    // Absolute LEFT on purpose: ViewfinderGeometry returns absolute pixel offsets for both directions.
    @SuppressLint("RtlHardcoded")
    private fun layoutPreview(state: CameraState) {
        val w = binding.root.width
        val h = binding.root.height
        if (w == 0 || h == 0) return
        val longOverShort = if (state.mode.isVideo || state.mode == CaptureMode.MOTION) 16f / 9f else state.aspect.heightOverWidth
        val rtl = binding.root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val railInset = if (rtl) binding.controls.paddingLeft else binding.controls.paddingRight
        val box = ViewfinderGeometry.preview(
            w, h, longOverShort,
            topBarBottom = binding.topBar.bottom,
            railWidth = resources.getDimensionPixelSize(R.dimen.bottom_row_height) + railInset,
            railOnLeft = rtl,
        )
        val width = if (viewfinderLayout.landscape == true) box.width else FrameLayout.LayoutParams.MATCH_PARENT
        val lp = binding.previewContainer.layoutParams as FrameLayout.LayoutParams
        if (lp.width != width || lp.height != box.height || lp.topMargin != box.top || lp.leftMargin != box.left ||
            lp.gravity != (android.view.Gravity.TOP or android.view.Gravity.LEFT)
        ) {
            lp.width = width
            lp.height = box.height
            lp.topMargin = box.top
            lp.leftMargin = box.left
            // Absolute gravity: under RTL the default START would pin the box right and ignore leftMargin.
            lp.gravity = android.view.Gravity.TOP or android.view.Gravity.LEFT
            binding.previewContainer.layoutParams = lp
        }
    }

    private fun applyViewSettings() {
        val mode = controller.state.value.mode
        binding.gridOverlay.option = if (mode == CaptureMode.SCAN) com.customcamera.app.core.GridOption.OFF else settings.grid
        binding.levelView.active = settings.showLevel && mode != CaptureMode.SCAN
    }

    private fun histogramWanted() = settings.showHistogram

    private fun renderCoach(state: CoachUiState) {
        lastCoachState = state
        maybeAutoMatchExposure(state)
        val camState = controller.state.value
        updateCoachOverlay(camState)
        renderStyleRow(camState)
    }

    /** Matching a photo: apply the exposure difference the reference asks for, once in a while. */
    private fun maybeAutoMatchExposure(state: CoachUiState) {
        if (!state.matchActive) return
        val light = state.suggestion as? Suggestion.MatchLight ?: return
        val st = controller.state.value
        if (!st.evSupported || st.evStep <= 0f) return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastMatchEvAt < 2500L) return
        val target = (light.evStops / st.evStep).roundToInt().coerceIn(st.evMin, st.evMax)
        if (target != st.evIndex) {
            lastMatchEvAt = now
            controller.setExposureIndex(target)
        }
    }

    private fun showReferenceChooser() {
        val presets = ReferencePresets.all
        lifecycleScope.launch {
            val thumbs = withContext(Dispatchers.IO) {
                presets.map { preset ->
                    runCatching { PhotoLoader.load({ assets.open(preset.asset) }, 256) }.getOrNull()
                }
            }
            val adapter = object : BaseAdapter() {
                override fun getCount(): Int = presets.size + 1
                override fun getItem(position: Int): Any = position
                override fun getItemId(position: Int): Long = position.toLong()
                override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                    val row = LinearLayout(this@CameraActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(20.dp, 8.dp, 20.dp, 8.dp)
                    }
                    val icon = ImageView(this@CameraActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(48.dp, 64.dp)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    val label = TextView(this@CameraActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { marginStart = 16.dp }
                        textSize = 16f
                    }
                    if (position == 0) {
                        icon.setPadding(8.dp, 8.dp, 8.dp, 8.dp)
                        icon.setImageResource(android.R.drawable.ic_menu_gallery)
                        label.text = getString(R.string.coach_match_pick_gallery)
                    } else {
                        val preset = presets[position - 1]
                        val thumb = thumbs[position - 1]
                        if (thumb != null) {
                            icon.setImageBitmap(thumb)
                        } else {
                            icon.setImageResource(android.R.drawable.ic_menu_report_image)
                        }
                        label.text = getString(preset.nameRes)
                    }
                    row.addView(icon)
                    row.addView(label)
                    return row
                }
            }
            MaterialAlertDialogBuilder(this@CameraActivity)
                .setTitle(R.string.coach_match_chooser_title)
                .setAdapter(adapter) { _, which ->
                    if (which == 0) {
                        matchPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } else {
                        presets.getOrNull(which - 1)?.let { loadPreset(it) }
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun loadMatchReference(uri: Uri) {
        if (matchLoading) return
        matchLoading = true
        Toast.makeText(this, R.string.coach_match_loading, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { MatchReferenceLoader.load(this@CameraActivity, uri) }
            matchLoading = false
            if (loaded == null) {
                Toast.makeText(this@CameraActivity, R.string.coach_match_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            applyMatch(loaded, getString(R.string.coach_match_ready_toast))
        }
    }

    private fun loadPreset(preset: ReferencePreset) {
        if (matchLoading) return
        matchLoading = true
        Toast.makeText(this, R.string.coach_match_loading, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                MatchReferenceLoader.loadPreset(this@CameraActivity, preset)
            }
            matchLoading = false
            if (loaded == null) {
                Toast.makeText(this@CameraActivity, R.string.coach_match_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            applyMatch(
                loaded,
                getString(
                    R.string.coach_match_preset_toast,
                    getString(preset.nameRes),
                    getString(preset.tipRes),
                ),
            )
        }
    }

    private fun applyMatch(loaded: MatchReferenceLoader.Loaded, toast: String) {
        if (!settings.coachEnabled) {
            settings.coachEnabled = true
            controller.coach.setEnabled(true)
            controller.coach.startTilt()
            controller.refreshFromSettings()
        }
        matchThumb = loaded.bitmap
        binding.coachOverlay.matchThumb = loaded.bitmap
        controller.coach.setMatch(loaded.reference)
        lastMatchEvAt = 0L
        Toast.makeText(this, toast, Toast.LENGTH_LONG).show()
        render(controller.state.value)
    }

    private fun clearMatch() {
        matchThumb = null
        binding.coachOverlay.matchThumb = null
        controller.coach.setMatch(null)
        lastCoachState = lastCoachState?.copy(
            matchActive = false,
            matchScore = null,
            matchMatched = false,
            matchPlace = null,
            matchTarget = null,
            suggestion = null,
        )
        render(controller.state.value)
    }

    private fun cloudConfig(): CloudConfig {
        val preset = CloudPresets.byId(settings.cloudProvider)
        return CloudConfig(
            providerId = settings.cloudProvider,
            baseUrl = settings.cloudBaseUrl.ifBlank { preset?.baseUrl.orEmpty() },
            model = settings.cloudModel.ifBlank { preset?.model.orEmpty() },
            apiKey = settings.cloudApiKey,
            vision = preset?.vision ?: true,
        )
    }

    /** Taps "AI ideas": sends one downscaled frame to the configured provider and shows advice. */
    private fun requestAiAdvice() {
        if (aiBusy) return
        val config = cloudConfig()
        if (!settings.cloudEnabled || !config.configured) {
            Toast.makeText(this, R.string.ai_not_configured, Toast.LENGTH_LONG).show()
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        val st = controller.state.value
        if (st.mode != CaptureMode.PHOTO && st.mode != CaptureMode.PRO) {
            Toast.makeText(this, R.string.ai_not_configured, Toast.LENGTH_SHORT).show()
            return
        }
        if (!settings.coachEnabled) {
            settings.coachEnabled = true
            controller.coach.setEnabled(true)
            controller.coach.startTilt()
            controller.refreshFromSettings()
        }
        aiBusy = true
        setCaptureBusy(true)
        binding.statusText.setText(R.string.ai_analyzing)
        binding.statusText.isVisible = true
        val file = File(cacheDir, "ai_frame.jpg")
        controller.captureFrameToFile(file) { ok ->
            if (!ok) {
                aiBusy = false
                setCaptureBusy(false)
                Toast.makeText(this, getString(R.string.ai_failed, "capture"), Toast.LENGTH_LONG).show()
                return@captureFrameToFile
            }
            val contextText = localContextForAi()
            val language = AppLanguage.currentLanguage(this)
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    val bytes = encodeForAi(file)
                    CloudAdvisor.analyze(config, bytes, contextText, language)
                }
                aiBusy = false
                setCaptureBusy(false)
                result.onSuccess { advice -> onAiAdvice(advice) }
                    .onFailure { error ->
                        Toast.makeText(
                            this@CameraActivity,
                            getString(R.string.ai_failed, error.message ?: "unknown"),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
            }
        }
    }

    /** Downscaled, upright JPEG for the vision model. */
    private fun encodeForAi(file: File): ByteArray? = runCatching {
        val bitmap = PhotoLoader.load({ java.io.FileInputStream(file) }, AI_FRAME_PX)
        try {
            val out = java.io.ByteArrayOutputStream()
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
            out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }.getOrNull()

    /** Short description of what on-device analysis saw, used when the model is text-only. */
    private fun localContextForAi(): String {
        val parts = ArrayList<String>()
        val st = lastCoachState
        if (st != null) {
            parts += "scene=${st.scene.name.lowercase()}"
            st.score?.let { score ->
                parts += "framing_score=${score.total}"
                parts += "level=${score.parts[ScorePart.LEVEL] ?: 0}, place=${score.parts[ScorePart.PLACE] ?: 0}, " +
                    "size=${score.parts[ScorePart.SIZE] ?: 0}, light=${score.parts[ScorePart.LIGHT] ?: 0}"
            }
            val box = st.subjectBox
            if (box != null && st.sourceWidth > 0 && st.sourceHeight > 0) {
                val cx = box.center.x / st.sourceWidth
                val cy = box.center.y / st.sourceHeight
                val area = box.area / (st.sourceWidth * st.sourceHeight)
                parts += "subject_kind=${st.subjectKind?.name?.lowercase() ?: "object"}"
                parts += "subject_center=(${"%.2f".format(cx)}, ${"%.2f".format(cy)}), subject_area=${"%.2f".format(area)}"
            } else {
                parts += "subject=none_detected"
            }
            parts += "roll_deg=${"%.1f".format(st.rollDegrees)}"
        }
        parts += "app_language=${AppLanguage.currentLanguage(this)}"
        return parts.joinToString("; ")
    }

    private fun onAiAdvice(advice: SceneAdvice) {
        val st = controller.state.value
        advice.zoomRatio?.let { ratio ->
            if (ratio in st.minZoom..st.maxZoom) controller.setZoomRatio(ratio)
        }
        advice.evStops?.let { ev ->
            if (st.evSupported && st.evStep > 0f) {
                val target = (ev / st.evStep).roundToInt().coerceIn(st.evMin, st.evMax)
                controller.setExposureIndex(target)
            }
        }
        if (matchThumb != null) clearMatch()
        controller.coach.setAiAdvice(advice)
        renderStyleRow(controller.state.value)
        val lines = ArrayList<String>()
        advice.why?.let { lines += it }
        advice.filterId?.takeIf { it != EffectLibrary.NONE_ID }?.let { id ->
            lines += getString(R.string.ai_look_line, getString(EffectLibrary.nameRes(id)))
        }
        advice.ideas.forEachIndexed { i, idea -> lines += "${i + 1}. ${idea.title}" }
        val message = getString(
            R.string.ai_dialog_message,
            advice.advice.ifBlank { getString(R.string.ai_ideas_title) },
            lines.joinToString("\n"),
        )
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ai_dialog_title)
            .setMessage(message)
            .setPositiveButton(R.string.ai_dialog_apply, null)
        if (advice.ideas.isNotEmpty()) {
            builder.setNeutralButton(R.string.ai_dialog_ideas) { _, _ -> showIdeaChooser(advice) }
        }
        builder.show()
    }

    private fun showIdeaChooser(advice: SceneAdvice) {
        val titles = advice.ideas.map { it.title }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ai_ideas_title)
            .setItems(titles) { _, which ->
                val idea = advice.ideas.getOrNull(which) ?: return@setItems
                controller.coach.startAiIdea(idea)
                renderStyleRow(controller.state.value)
                val lookId = idea.lookId
                if (lookId != null) {
                    Toast.makeText(
                        this,
                        getString(R.string.ai_idea_look, getString(EffectLibrary.nameRes(lookId))),
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    Toast.makeText(this, getString(R.string.ai_idea_selected, idea.title), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun updateCoachOverlay(state: CameraState) {
        val mode = state.mode
        val show = settings.coachEnabled && (mode == CaptureMode.PHOTO || mode == CaptureMode.PRO)
        binding.coachOverlay.style = ShootingStyles.fromKey(settings.styleKey)
        binding.coachOverlay.available = state.coachAvailable
        binding.coachOverlay.uiState = if (show) lastCoachState else null
        binding.coachOverlay.isVisible = show
    }

    private fun setupStyleRow() {
        val current = ShootingStyles.fromKey(settings.styleKey)
        controller.coach.setStyle(current)
        binding.coachOverlay.style = current
        binding.styleRow.removeAllViews()
        styleChips.clear()
        matchChip = styleChip(getString(R.string.coach_match_chip)) { showReferenceChooser() }
            .also { binding.styleRow.addView(it) }
        // Right next to the picker so it is visible without scrolling.
        matchExitChip = styleChip(getString(R.string.coach_match_exit)) { clearMatch() }.also {
            it.isVisible = false
            binding.styleRow.addView(it)
        }
        aiChip = styleChip(getString(R.string.coach_ai_chip)) { requestAiAdvice() }
            .also { binding.styleRow.addView(it) }
        ShootingStyles.all.forEach { style ->
            val chip = styleChip(getString(style.nameRes)) { selectStyle(style) }
            styleChips += chip
            binding.styleRow.addView(chip)
        }
        buildPortraitRow()
        renderStyleRow(controller.state.value)
    }

    private fun buildPortraitRow() {
        binding.portraitRow.removeAllViews()
        portraitChips.clear()
        val current = settings.portraitShot
        controller.coach.setShotType(current)
        PortraitShot.entries.forEach { shot ->
            val chip = styleChip(getString(portraitShotLabel(shot))) { selectPortraitShot(shot) }
            portraitChips[shot] = chip
            binding.portraitRow.addView(chip)
        }
        lensApplyChip = styleChip(getString(R.string.portrait_apply_lens, "2x")) {
            val card = lastCoachState?.portraitCard?.takeIf { it.needsSwitch } ?: return@styleChip
            val lensKey = card.recommendedLensKey
            if (lensKey != null) {
                controller.selectCamera(lensKey)
                controller.setZoomRatio(1f)
            } else {
                controller.setZoomRatio(card.recommendedZoom)
            }
            Toast.makeText(
                this,
                getString(R.string.portrait_apply_toast, LensMath.formatOpticalZoom(card.recommendedZoom)),
                Toast.LENGTH_SHORT,
            ).show()
        }.also {
            it.isVisible = false
            binding.portraitRow.addView(it)
        }
    }

    private fun portraitShotLabel(shot: PortraitShot): Int = when (shot) {
        PortraitShot.FULL -> R.string.portrait_shot_full
        PortraitShot.HALF -> R.string.portrait_shot_half
        PortraitShot.CLOSEUP -> R.string.portrait_shot_closeup
    }

    private fun selectPortraitShot(shot: PortraitShot) {
        if (settings.portraitShot == shot) return
        settings.portraitShot = shot
        controller.coach.setShotType(shot)
        Toast.makeText(this, getString(R.string.portrait_shot_toast, getString(portraitShotLabel(shot))), Toast.LENGTH_SHORT).show()
        renderStyleRow(controller.state.value)
    }

    private fun styleChip(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        gravity = android.view.Gravity.CENTER
        minHeight = 36.dp
        setPadding(12.dp, 6.dp, 12.dp, 6.dp)
        setBackgroundResource(R.drawable.bg_round_scrim)
        setTextColor(ContextCompat.getColorStateList(this@CameraActivity, R.color.zoom_chip_text))
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        layoutParams = android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = 6.dp }
        setOnClickListener { onClick() }
    }

    private fun renderStyleRow(state: CameraState) {
        val mode = state.mode
        val recording = state.recording != RecordingStatus.IDLE
        val show = settings.coachEnabled && !recording &&
            (mode == CaptureMode.PHOTO || mode == CaptureMode.PRO)
        binding.styleScroll.isVisible = show
        binding.portraitScroll.isVisible = show
        if (!show) return
        val shot = settings.portraitShot
        portraitChips.forEach { (type, chip) ->
            val selected = type == shot
            chip.isSelected = selected
            chip.alpha = if (selected) 1f else 0.72f
        }
        lensApplyChip?.let { chip ->
            val card = lastCoachState?.portraitCard
            val recommend = card != null && card.needsSwitch
            chip.isVisible = recommend
            if (recommend) {
                chip.text = getString(R.string.portrait_apply_lens, LensMath.formatOpticalZoom(card.recommendedZoom))
                chip.isSelected = true
                chip.alpha = 1f
            }
        }
        val matchActive = matchThumb != null || lastCoachState?.matchActive == true
        matchChip?.let { chip ->
            chip.text = getString(if (matchActive) R.string.coach_match_change else R.string.coach_match_chip)
            chip.isSelected = matchActive
            chip.alpha = if (matchActive) 1f else 0.72f
        }
        matchExitChip?.let { chip ->
            chip.isVisible = matchActive
            chip.alpha = 1f
        }
        val aiActive = lastCoachState?.let { it.aiAdvice != null || it.aiIdea != null } == true
        aiChip?.let { chip ->
            chip.isSelected = aiActive
            chip.alpha = if (aiActive) 1f else 0.72f
        }
        val current = ShootingStyles.fromKey(settings.styleKey)
        styleChips.forEach { chip ->
            val selected = chip.text.toString() == getString(current.nameRes)
            chip.isSelected = selected
            chip.alpha = if (selected) 1f else 0.72f
        }
    }

    private fun selectStyle(style: ShootingStyle) {
        if (settings.styleKey == style.key) return
        settings.styleKey = style.key
        controller.coach.setStyle(style)
        binding.coachOverlay.style = style
        if (!settings.coachEnabled) {
            settings.coachEnabled = true
            controller.coach.setEnabled(true)
            controller.coach.startTilt()
            controller.refreshFromSettings()
        }
        Toast.makeText(this, getString(R.string.style_toast, getString(style.nameRes)), Toast.LENGTH_SHORT).show()
        render(controller.state.value)
    }

    private fun toggleCoach() {
        val enabled = !settings.coachEnabled
        settings.coachEnabled = enabled
        controller.coach.setEnabled(enabled)
        if (enabled) {
            controller.coach.startTilt()
        } else {
            controller.coach.stopTilt()
            controller.coach.clearAi()
            if (matchThumb != null) clearMatch()
        }
        controller.refreshFromSettings()
        Toast.makeText(this, if (enabled) R.string.coach_on else R.string.coach_off, Toast.LENGTH_SHORT).show()
        renderTopBar(controller.state.value)
        render(controller.state.value)
    }

    private fun modeLabel(mode: CaptureMode) = getString(
        when (mode) {
            CaptureMode.NIGHT -> R.string.mode_night
            CaptureMode.PORTRAIT -> R.string.mode_portrait
            CaptureMode.PHOTO -> R.string.mode_photo
            CaptureMode.MOTION -> R.string.mode_motion
            CaptureMode.VIDEO -> R.string.mode_video
            CaptureMode.SLOWMO -> R.string.mode_slowmo
            CaptureMode.DUAL -> R.string.mode_dual
            CaptureMode.PRO -> R.string.mode_pro
            CaptureMode.SCAN -> R.string.mode_scan
        },
    )

    /** Polls live ISO/shutter readings for the Pro chips (CaptureResults arrive at frame rate). */
    private fun updateLiveLabelLoop(enabled: Boolean) {
        liveLabelJob?.cancel()
        if (!enabled) return
        liveLabelJob = lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    proPanel.refreshLabels()
                    delay(LIVE_LABEL_INTERVAL_MS)
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // Events
    // ---------------------------------------------------------------------

    private fun onCameraEvent(event: CameraEvent) {
        when (event) {
            // Burst shots click and blink as each exposure starts (single shots did so on press).
            is CameraEvent.CaptureStarted -> if (event.burst) {
                feedback.shutter(settings.shutterSound)
                blinkShutter()
            }
            is CameraEvent.PhotoSaved -> {
                setCaptureBusy(false)
                if (burstActive && event.uri != null) burstUris.add(event.uri)
                if (launchMode == LaunchMode.IMAGE_CAPTURE) {
                    showReview()
                } else {
                    event.uri?.let { onMediaSaved(it, isVideo = false) }
                }
            }
            is CameraEvent.VideoSaved -> {
                feedback.recordingStopped(settings.shutterSound)
                when {
                    motionDiscardVideo -> motionDiscardVideo = false
                    motionBusy -> {
                        motionVideoReady = true
                        maybeCompleteMotion()
                    }
                    launchMode == LaunchMode.VIDEO_CAPTURE -> deliverVideoResult(event.uri)
                    else -> onMediaSaved(event.uri, isVideo = true)
                }
            }
            is CameraEvent.Error -> {
                if (motionBusy) {
                    failMotionCapture()
                } else {
                    setCaptureBusy(false)
                    Toast.makeText(this, event.message, Toast.LENGTH_LONG).show()
                }
            }
            is CameraEvent.FocusResult -> binding.focusIndicator.onFocusResult(event.success)
            is CameraEvent.BarcodesDetected -> onBarcodes(event)
            is CameraEvent.HistogramUpdated -> if (binding.histogram.isVisible) binding.histogram.update(event.histogram)
            is CameraEvent.FocusPeakingUpdated -> if (binding.focusPeaking.isVisible) binding.focusPeaking.update(event.mask, event.toPreview)
            is CameraEvent.CameraFallback -> Toast.makeText(
                this, getString(R.string.camera_fallback, event.failedCameraId ?: "default", event.boundCameraId), Toast.LENGTH_LONG,
            ).show()
            is CameraEvent.LensFallback -> {
                val bound = controller.state.value.lenses.firstOrNull { it.key == event.boundKey }
                val label = bound?.let { lensDisplayLabel(it) } ?: event.boundKey
                Toast.makeText(this, getString(R.string.lens_fallback, label), Toast.LENGTH_LONG).show()
            }
            CameraEvent.SlowMotionFallback -> Toast.makeText(this, R.string.slowmo_software_hint, Toast.LENGTH_LONG).show()
        }
    }

    private fun onBarcodes(event: CameraEvent.BarcodesDetected) {
        if (controller.state.value.mode != CaptureMode.SCAN) return
        binding.barcodeOverlay.show(event.results.mapNotNull { it.box })
        val first = event.results.firstOrNull()?.content ?: return
        if (first.raw == currentScan?.raw) return
        currentScan = first
        feedback.haptic(binding.root, settings.haptics, strong = true)
        val p = ScanActions.present(this, first)
        with(binding.scanCard) {
            scanType.setText(p.typeLabel)
            scanIcon.setImageResource(p.icon)
            scanText.text = p.displayText
            scanPrimary.isVisible = p.primaryAction != null
            p.primaryAction?.let { scanPrimary.setText(it) }
            root.isVisible = true
        }
        binding.statusText.isVisible = false
    }

    private fun dismissScan() {
        currentScan = null
        binding.scanCard.root.isVisible = false
    }

    // ---------------------------------------------------------------------
    // Capture
    // ---------------------------------------------------------------------

    private fun onShutter() {
        val st = controller.state.value
        if (!st.ready || binding.reviewPanel.isVisible || motionBusy || st.slowMotionExporting) return
        when {
            st.mode == CaptureMode.SCAN -> Unit
            st.recording != RecordingStatus.IDLE -> controller.stopRecording()
            countdownJob?.isActive == true -> cancelCountdown()
            captureBusy -> Unit
            settings.timer != TimerOption.OFF -> startCountdown(settings.timer.seconds) { trigger(st.mode) }
            else -> trigger(st.mode)
        }
    }

    private fun trigger(mode: CaptureMode) {
        when {
            mode == CaptureMode.MOTION -> startMotionCapture()
            mode.isVideo -> startRecordingFlow()
            else -> capturePhoto()
        }
    }

    /**
     * Motion photo: records a ~1.5 s clip into a private file and grabs a cover
     * still while it records, then combines both into one Motion Photo JPEG.
     */
    private fun startMotionCapture() {
        val st = controller.state.value
        if (!st.ready || motionBusy || captureBusy || launchMode != LaunchMode.NORMAL) return
        val dir = File(cacheDir, "motion").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        val cover = File(dir, "cover_$stamp.jpg")
        val video = File(dir, "clip_$stamp.mp4")
        motionCover = cover
        motionVideo = video
        motionBusy = true
        motionCombining = false
        motionVideoReady = false
        motionDiscardVideo = false
        setCaptureBusy(true)
        binding.statusText.setText(R.string.motion_capturing)
        binding.statusText.isVisible = true
        feedback.shutter(settings.shutterSound)
        feedback.haptic(binding.shutterButton, settings.haptics)
        blinkShutter()
        controller.startRecordingToFile(video, withAudio = false)
        motionJob = lifecycleScope.launch {
            delay(MOTION_COVER_DELAY_MS)
            if (motionBusy) controller.captureFrameToFile(cover) { _ -> }
            delay(MOTION_CAPTURE_MS)
            if (motionBusy) controller.stopRecording()
            delay(MOTION_FINISH_TIMEOUT_MS)
            if (motionBusy) failMotionCapture()
        }
    }

    private fun maybeCompleteMotion() {
        if (!motionBusy || motionCombining || !motionVideoReady) return
        motionCombining = true
        motionJob?.cancel()
        val cover = motionCover
        val video = motionVideo
        lifecycleScope.launch {
            val uri = withContext(Dispatchers.IO) {
                runCatching { if (video != null) MotionPhoto.combine(contentResolver, cover, video) else null }.getOrNull()
            }
            if (uri != null) {
                motionBusy = false
                motionCombining = false
                setCaptureBusy(false)
                cleanupMotionFiles()
                onMediaSaved(uri, isVideo = false)
                Toast.makeText(this@CameraActivity, R.string.motion_saved, Toast.LENGTH_SHORT).show()
            } else {
                failMotionCapture()
            }
        }
    }

    private fun failMotionCapture() {
        if (!motionBusy) return
        motionJob?.cancel()
        motionJob = null
        motionBusy = false
        motionCombining = false
        if (controller.isRecording) {
            motionDiscardVideo = true
            controller.stopRecording()
        }
        setCaptureBusy(false)
        cleanupMotionFiles()
        Toast.makeText(this, R.string.motion_failed, Toast.LENGTH_SHORT).show()
    }

    private fun cleanupMotionFiles() {
        motionCover?.delete()
        motionVideo?.delete()
        motionCover = null
        motionVideo = null
    }

    private fun capturePhoto() {
        val st = controller.state.value
        feedback.shutter(settings.shutterSound)
        feedback.haptic(binding.shutterButton, settings.haptics)
        val screenFlash = st.isFront && !st.hasFlashUnit && st.flash == FlashOption.ON
        if (!screenFlash) blinkShutter()
        if (st.mode.usesExtension) setCaptureBusy(true)
        if (launchMode == LaunchMode.IMAGE_CAPTURE) {
            val file = File(cacheDir, "capture_review.jpg").also { reviewFile = it }
            controller.takePhotoToFile(file)
        } else {
            controller.takePhoto(if (settings.saveLocation) location.currentOrNull() else null)
        }
    }

    /**
     * Long-press burst. Not with a self-timer, capture intents, RAW or extension modes
     * (returning false lets the press fall through to a normal click on release).
     */
    private fun startBurst(): Boolean {
        val st = controller.state.value
        if (!binding.shutterButton.touchHeld) return false
        if (launchMode != LaunchMode.NORMAL || settings.timer != TimerOption.OFF || captureBusy || motionBusy || !st.ready) return false
        if (!controller.startBurst(if (settings.saveLocation) location.currentOrNull() else null)) return false
        burstUris.clear()
        burstActive = true
        burstFinalizeJob?.cancel()
        burstFinalizeJob = null
        // Clicks and blinks follow each exposure via CameraEvent.CaptureStarted.
        feedback.haptic(binding.shutterButton, settings.haptics, strong = true)
        return true
    }

    /** Once the burst has stopped and its last file landed, pick the best shot. */
    private fun updateBurstFinalize(state: CameraState) {
        if (!burstActive) return
        if (state.burstShots > 0) {
            burstFinalizeJob?.cancel()
            burstFinalizeJob = null
            return
        }
        if (burstFinalizeJob != null) return
        burstFinalizeJob = lifecycleScope.launch {
            delay(BURST_SETTLE_MS)
            burstFinalizeJob = null
            if (burstActive && controller.state.value.burstShots == 0) {
                burstActive = false
                finalizeBurst()
            }
        }
    }

    private fun finalizeBurst() {
        val uris = burstUris.toList()
        burstUris.clear()
        if (uris.size < 2) return
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val inspector = ShotInspector()
                try {
                    val metrics = uris.map { uri ->
                        runCatching { inspector.measure { contentResolver.openInputStream(uri) } }.getOrNull()
                    }
                    if (metrics.any { it == null }) return@withContext null
                    val list = metrics.filterNotNull()
                    ShotScorer.best(list)?.let { it to list.size }
                } finally {
                    inspector.close()
                }
            } ?: return@launch
            if (isFinishing || isDestroyed) return@launch
            val (pick, total) = result
            val reason = getString(
                when (pick.reason) {
                    PickReason.SHARPEST -> R.string.burst_reason_sharpest
                    PickReason.EYES_OPEN -> R.string.burst_reason_eyes
                    PickReason.SMILE -> R.string.burst_reason_smile
                },
            )
            val bestShotNumber = pick.index + 1
            MaterialAlertDialogBuilder(this@CameraActivity)
                .setTitle(getString(R.string.burst_best_title, total))
                .setMessage(getString(R.string.burst_best_body).format(java.util.Locale.getDefault(), bestShotNumber, reason))
                .setPositiveButton(R.string.burst_view) { _, _ ->
                    startActivity(Intent(this@CameraActivity, MediaViewerActivity::class.java).setData(uris[pick.index]))
                }
                .setNeutralButton(R.string.burst_delete_others) { _, _ -> deleteOtherBurstShots(uris, pick.index) }
                .setNegativeButton(R.string.burst_keep_all, null)
                .show()
        }
    }

    private fun deleteOtherBurstShots(uris: List<Uri>, bestIndex: Int) {
        lifecycleScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                var count = 0
                uris.forEachIndexed { i, uri ->
                    if (i != bestIndex && runCatching { contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)) {
                        count++
                    }
                }
                count
            }
            if (deleted > 0) refreshThumbnail()
            Toast.makeText(
                this@CameraActivity,
                getString(R.string.burst_deleted, deleted),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    /**
     * Still photo during a recording, from the extra ImageCapture bound in VIDEO mode.
     * No shutter sound: it would be recorded into the clip's audio.
     */
    private fun takeSnapshot() {
        val st = controller.state.value
        if (st.recording == RecordingStatus.IDLE || !st.snapshotAvailable) return
        feedback.haptic(binding.snapshotButton, settings.haptics)
        blinkShutter()
        controller.takePhoto(if (settings.saveLocation) location.currentOrNull() else null)
    }

    private fun setCaptureBusy(busy: Boolean) {
        captureBusy = busy
        binding.shutterButton.busy = busy
        if (busy) {
            binding.statusText.setText(R.string.hold_still)
            binding.statusText.isVisible = true
        } else if (controller.state.value.mode != CaptureMode.SCAN && !controller.state.value.slowMotionExporting) {
            binding.statusText.isVisible = false
        }
    }

    private fun blinkShutter() {
        binding.shutterBlink.animate().cancel()
        binding.shutterBlink.alpha = 0.85f
        binding.shutterBlink.animate().alpha(0f).setDuration(180).start()
    }

    private fun startRecordingFlow() {
        // Slow motion is always silent; never ask for the microphone permission in this mode.
        if (controller.state.value.mode == CaptureMode.SLOWMO) {
            beginRecording()
            return
        }
        val audioGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (settings.videoAudio && !audioGranted) {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            beginRecording()
        }
    }

    private fun beginRecording() {
        feedback.recordingStarted(settings.shutterSound)
        feedback.haptic(binding.shutterButton, settings.haptics)
        val withAudio = settings.videoAudio && controller.state.value.mode != CaptureMode.SLOWMO
        controller.startRecording(withAudio, if (settings.saveLocation) location.currentOrNull() else null)
    }

    private fun startCountdown(seconds: Int, action: () -> Unit) {
        cancelCountdown()
        countdownJob = lifecycleScope.launch {
            binding.countdownText.isVisible = true
            for (remaining in seconds downTo 1) {
                binding.countdownText.text = remaining.toString()
                binding.countdownText.scaleX = 1.4f
                binding.countdownText.scaleY = 1.4f
                binding.countdownText.animate().scaleX(1f).scaleY(1f).setDuration(300).start()
                feedback.haptic(binding.countdownText, settings.haptics)
                delay(1_000)
            }
            binding.countdownText.isVisible = false
            action()
        }
    }

    private fun cancelCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        binding.countdownText.isVisible = false
    }

    private fun onMediaSaved(uri: Uri, isVideo: Boolean) {
        lastCaptureUri = uri
        lifecycleScope.launch {
            repository.thumbnail(uri, isVideo, THUMB_PX)?.let { setThumbnail(it) }
        }
    }

    private fun refreshThumbnail() {
        lifecycleScope.launch {
            val latest = repository.latest()
            lastCaptureUri = latest?.uri
            val bitmap = latest?.let { repository.thumbnail(it, THUMB_PX) }
            if (bitmap != null) setThumbnail(bitmap) else binding.thumbnail.setImageResource(R.drawable.ic_gallery)
        }
    }

    private fun setThumbnail(bitmap: Bitmap) {
        binding.thumbnail.setImageBitmap(bitmap)
        binding.thumbnail.scaleX = 0.6f
        binding.thumbnail.scaleY = 0.6f
        binding.thumbnail.animate().scaleX(1f).scaleY(1f).setDuration(220).start()
    }

    private fun openLastCapture() {
        val uri = lastCaptureUri
        val intent = Intent(this, MediaViewerActivity::class.java)
        if (uri != null) intent.data = uri
        startActivity(intent)
    }

    // ---------------------------------------------------------------------
    // Camera selection / modes
    // ---------------------------------------------------------------------

    private fun selectMode(mode: CaptureMode) {
        if (motionBusy || controller.state.value.slowMotionExporting) return
        cancelCountdown()
        controller.setMode(mode)
        feedback.haptic(binding.modeTabs, settings.haptics)
    }

    private fun stepMode(direction: Int) {
        if (launchMode != LaunchMode.NORMAL || controller.isRecording) return
        val modes = renderedModes
        val i = modes.indexOf(controller.state.value.mode)
        val next = modes.getOrNull(i + direction) ?: return
        selectMode(next)
    }

    private fun flipCamera() {
        val st = controller.state.value
        if (!binding.flipButton.isVisible || st.slowMotionExporting) return
        binding.flipButton.animate().rotationBy(180f).setDuration(300).start()
        binding.focusIndicator.clear()
        binding.exposureSlider.isVisible = false
        if (st.mode == CaptureMode.DUAL) {
            controller.swapDualCameras()
            feedback.haptic(binding.flipButton, settings.haptics)
            return
        }
        controller.switchFacing()
        settings.lastFacingFront = !st.isFront
        feedback.haptic(binding.flipButton, settings.haptics)
    }

    private fun showLensPicker() {
        val st = controller.state.value
        if (st.lenses.isEmpty() || st.slowMotionExporting) return
        val recording = st.recording != RecordingStatus.IDLE
        // Video keeps a persistent recording across camera switches; other modes do not.
        if (recording && st.mode != CaptureMode.VIDEO) return
        val entries = mutableListOf<Pair<String?, String>>()
        val lensEntries = selectableLensEntries(st)
        appendLensSection(
            entries = entries,
            lenses = lensEntries.filter { !it.isFront },
            containers = st.lenses.filter { it.selectable && !it.isFront && it.isLogicalContainer },
            defaultKey = null,
            defaultLabel = getString(R.string.lens_default_back),
        )
        appendLensSection(
            entries = entries,
            lenses = lensEntries.filter { it.isFront },
            containers = st.lenses.filter { it.selectable && it.isFront && it.isLogicalContainer },
            defaultKey = FRONT_DEFAULT,
            defaultLabel = getString(R.string.lens_default_front),
        )
        if (entries.isEmpty()) return
        val currentKey = st.currentLensKey
        val currentIndex = entries.indexOfFirst { (id, _) -> id != null && id != FRONT_DEFAULT && id == currentKey }
        val checked = if (currentIndex >= 0) {
            currentIndex
        } else {
            entries.indexOfFirst { (id, _) -> if (st.isFront) id == FRONT_DEFAULT else id == null }.coerceAtLeast(0)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (recording) R.string.lens_picker_title_recording else R.string.lens_picker_title)
            .setSingleChoiceItems(entries.map { it.second }.toTypedArray(), checked) { dialog, which ->
                when (val id = entries[which].first) {
                    null -> controller.selectCameraDefault(front = false)
                    FRONT_DEFAULT -> controller.selectCameraDefault(front = true)
                    else -> controller.selectCamera(id)
                }
                settings.lastCameraId = controller.selectedCameraId
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** True only when at least one facing has a real lens choice (front/back alone is the flip button). */
    private fun hasLensChoices(state: CameraState): Boolean {
        val selectable = state.lenses.filter { it.selectable }
        return listOf(true, false).any { front ->
            val explicit = selectable.filter { it.isFront == front && !it.isLogicalContainer }
            val containers = selectable.filter { it.isFront == front && it.isLogicalContainer }
            val list = explicit.ifEmpty { containers }
            list.size > 1 || (explicit.isNotEmpty() && containers.isNotEmpty())
        }
    }

    /**
     * Adds one facing's options. The default/auto entry is only added when there is an actual choice;
     * with a single exposed lens it would duplicate the same lens.
     */
    private fun appendLensSection(
        entries: MutableList<Pair<String?, String>>,
        lenses: List<LensDescriptor>,
        containers: List<LensDescriptor>,
        defaultKey: String?,
        defaultLabel: String,
    ) {
        val list = lenses.ifEmpty { containers }
        if (list.isEmpty()) return
        val showDefault = list.size > 1 || (lenses.isNotEmpty() && containers.isNotEmpty())
        if (showDefault) entries += defaultKey to defaultLabel
        list.forEach { entries += it.key to lensDisplayLabel(it) }
    }

    /** Selectable non-container lenses; logical multi-camera containers are represented by the default option. */
    private fun selectableLensEntries(state: CameraState): List<LensDescriptor> {
        val selectable = state.lenses.filter { it.selectable }
        val entries = selectable.filter { !it.isLogicalContainer }
        return entries.ifEmpty { selectable }
    }

    /** Category + optical ratio + equivalent focal, keeping equivalent focal distinct from optical zoom. */
    private fun lensDisplayLabel(lens: LensDescriptor): String {
        val title = when (lens.category) {
            LensCategory.FRONT -> getString(R.string.lens_front)
            LensCategory.ULTRA_WIDE -> getString(R.string.lens_back) + " · " + getString(R.string.lens_ultra_wide)
            LensCategory.MAIN -> getString(R.string.lens_back) + " · " + getString(R.string.lens_main)
            LensCategory.TELEPHOTO -> getString(R.string.lens_back) + " · " + getString(R.string.lens_tele)
            LensCategory.PERISCOPE_TELEPHOTO -> getString(R.string.lens_back) + " · " + getString(R.string.lens_periscope)
            LensCategory.MACRO -> getString(R.string.lens_back) + " · " + getString(R.string.lens_macro)
            LensCategory.UNKNOWN -> getString(R.string.lens_back) + " · " + getString(R.string.lens_unknown)
        }
        val parts = mutableListOf(title)
        if (!lens.isFront) {
            lens.opticalZoom?.let { parts += LensMath.formatOpticalZoom(it) }
        }
        lens.equivalentFocalMm?.let { parts += getString(R.string.lens_equivalent_focal, it) }
        when {
            lens.equivalentFocalMm == null -> parts += getString(R.string.lens_focal_unknown)
            !lens.isFront && lens.opticalZoom == null -> parts += getString(R.string.lens_zoom_unknown)
        }
        if (lens.isPhysicalLens && lens.standaloneCameraId == null) parts += getString(R.string.lens_physical)
        return parts.joinToString(" · ")
    }


    private fun cycleVideoQuality() {
        val options = VideoQualityOption.entries.let { all ->
            // DUAL records at most FHD, so UHD would look like a no-op there.
            if (controller.state.value.mode == CaptureMode.DUAL) all - VideoQualityOption.UHD else all
        }
        val current = options.indexOf(settings.videoQuality).let { if (it < 0) options.indexOf(VideoQualityOption.FHD) else it }
        val next = options[(current + 1) % options.size]
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).edit {
            putString(AppSettings.Keys.VIDEO_QUALITY, next.key)
        }
        settingsDirty = false
        controller.refreshFromSettings()
        renderTopBar(controller.state.value)
    }

    private fun onPreviewTap(x: Float, y: Float, lock: Boolean) {
        val st = controller.state.value
        if (!st.ready || st.mode == CaptureMode.SCAN) return
        if (st.mode == CaptureMode.DUAL && !lock && st.recording == RecordingStatus.IDLE) {
            // Tapping the inset walks it to the next corner.
            val container = binding.previewContainer
            val inset = PipLayout.insetRect(PipLayout.inset(st.pipCorner))
            if (inset.contains(x / container.width, y / container.height)) {
                controller.setPipCorner(st.pipCorner.next())
                feedback.haptic(container, settings.haptics)
                return
            }
        }
        if (!lock && st.focusLocked) {
            controller.unlockFocus()
            binding.focusIndicator.clear()
            return
        }
        controller.focusAt(x, y, lock)
        binding.focusIndicator.show(x, y, lock)
        if (lock) feedback.haptic(binding.previewContainer, settings.haptics, strong = true)
        showExposureSlider(x, y, st)
    }

    private fun showExposureSlider(x: Float, y: Float, st: CameraState) {
        val manualExposure = st.mode == CaptureMode.PRO && (st.manual.iso != null || st.manual.exposureNs != null)
        if (!st.evSupported || manualExposure) return
        val slider = binding.exposureSlider
        slider.setRange(st.evMin, st.evMax, st.evIndex)
        val container = binding.previewContainer
        val sliderW = slider.layoutParams.width
        val sliderH = slider.layoutParams.height
        // Place to the right of the focus ring, or to the left near the edge.
        val offset = 56.dp
        val left = if (x + offset + sliderW < container.width) x + offset else x - offset - sliderW
        slider.x = left.coerceIn(0f, (container.width - sliderW).toFloat())
        slider.y = (y - sliderH / 2f).coerceIn(0f, (container.height - sliderH).toFloat())
        slider.isVisible = true
        slider.removeCallbacks(hideExposureSlider)
        slider.postDelayed(hideExposureSlider, EV_HIDE_MS)
    }

    // ---------------------------------------------------------------------
    // Keys
    // ---------------------------------------------------------------------

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_CAMERA, KeyEvent.KEYCODE_HEADSETHOOK -> {
                if (event.repeatCount == 0) onShutter()
                return true
            }
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> when (settings.volumeKeyAction) {
                VolumeKeyAction.SHUTTER -> {
                    if (event.repeatCount == 0) onShutter()
                    return true
                }
                VolumeKeyAction.ZOOM -> {
                    val st = controller.state.value
                    controller.setZoomRatio(ZoomMath.step(st.zoomRatio, keyCode == KeyEvent.KEYCODE_VOLUME_UP, st.minZoom, st.maxZoom))
                    return true
                }
                VolumeKeyAction.VOLUME -> Unit
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        // Swallow the matching key-up so the system volume panel does not appear.
        val volume = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (volume && settings.volumeKeyAction != VolumeKeyAction.VOLUME) return true
        if (keyCode == KeyEvent.KEYCODE_CAMERA || keyCode == KeyEvent.KEYCODE_HEADSETHOOK) return true
        return super.onKeyUp(keyCode, event)
    }

    // ---------------------------------------------------------------------
    // Capture-intent results
    // ---------------------------------------------------------------------

    private fun showReview() {
        val file = reviewFile ?: return
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) { BitmapDecoding.decode(file, REVIEW_MAX_PX) }
            binding.reviewImage.setImageBitmap(bitmap)
            binding.reviewPanel.isVisible = true
        }
    }

    private fun outputUri(): Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri::class.java)
    } else {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra(MediaStore.EXTRA_OUTPUT)
    }

    private fun deliverImageResult() {
        val file = reviewFile ?: return
        lifecycleScope.launch {
            val output = outputUri()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (output != null) {
                        contentResolver.openOutputStream(output, "w")?.use { out -> file.inputStream().use { it.copyTo(out) } }
                            ?: error("Cannot open $output")
                        Intent().setData(output)
                    } else {
                        // No EXTRA_OUTPUT: the contract is a small thumbnail in "data".
                        val thumb = BitmapDecoding.decode(file, RESULT_THUMB_PX)
                        Intent().putExtra("data", thumb)
                    }
                }
            }
            file.delete()
            result.onSuccess { setResult(RESULT_OK, it) }.onFailure {
                Toast.makeText(this@CameraActivity, getString(R.string.error_camera_generic, it.message), Toast.LENGTH_LONG).show()
                setResult(RESULT_CANCELED)
            }
            finish()
        }
    }

    private fun deliverVideoResult(saved: Uri) {
        lifecycleScope.launch {
            val output = outputUri()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (output != null) {
                        contentResolver.openOutputStream(output, "w")?.use { out ->
                            contentResolver.openInputStream(saved)?.use { it.copyTo(out) }
                        } ?: error("Cannot open $output")
                        Intent().setData(output)
                    } else {
                        Intent().setData(saved).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
            }
            result.onSuccess { setResult(RESULT_OK, it) }.onFailure { setResult(RESULT_CANCELED) }
            finish()
        }
    }

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()

    /** Current controller state, for instrumented tests. */
    @VisibleForTesting
    internal fun cameraStateForTest(): CameraState = controller.state.value

    /** Binds a specific Camera2 id as the lens picker would, for instrumented tests. */
    @VisibleForTesting
    internal fun selectCameraForTest(cameraId: String) = controller.selectCamera(cameraId)

    @VisibleForTesting
    internal fun setPipCornerForTest(corner: com.customcamera.app.core.PipCorner) = controller.setPipCorner(corner)

    /** Sets (or with null clears) manual focus as the Pro focus slider would. */
    @VisibleForTesting
    internal fun setManualFocusForTest(diopters: Float?) =
        controller.setManual(controller.state.value.manual.copy(focusDiopters = diopters))

    @VisibleForTesting
    internal fun setTorchStrengthForTest(level: Int) = controller.setTorchStrength(level)

    /** The fix a capture would be tagged with right now (null without one). */
    @VisibleForTesting
    internal fun locationFixForTest(): android.location.Location? = location.currentOrNull()

    companion object {
        /** Shortcut / deep-link extra: initial [CaptureMode] key. */
        const val EXTRA_MODE = "com.customcamera.app.extra.MODE"

        /** Shortcut extra: start on the front camera. */
        const val EXTRA_FRONT = "com.customcamera.app.extra.FRONT"

        private const val STATE_HDR = "hdr"
        private const val FRONT_DEFAULT = "__front_default__"
        private const val EV_HIDE_MS = 3_000L
        private const val FRONT_ZOOM_CHIP_MAX = 2f
        private const val LIVE_LABEL_INTERVAL_MS = 300L
        private const val THUMB_PX = 192
        private const val BURST_SETTLE_MS = 1200L
        private const val MOTION_CAPTURE_MS = 1500L
        private const val MOTION_COVER_DELAY_MS = 120L
        private const val MOTION_FINISH_TIMEOUT_MS = 5000L
        private const val AI_FRAME_PX = 768
        private const val REVIEW_MAX_PX = 2048
        private const val RESULT_THUMB_PX = 320

        /** smallestScreenWidthDp from which the viewfinder may rotate (Android's large-screen threshold). */
        private const val LARGE_SCREEN_DP = 600

        /**
         * How long a sensor-detected turn waits for the display to follow before the
         * icons counter-rotate. The window manager rotates the display a few hundred
         * milliseconds after the sensor settles.
         */
        private const val DISPLAY_FOLLOW_GRACE_MS = 700L
    }
}
