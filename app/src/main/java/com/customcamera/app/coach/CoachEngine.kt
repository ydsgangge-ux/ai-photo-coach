package com.customcamera.app.coach

import android.content.Context
import android.hardware.SensorManager
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import com.customcamera.app.R
import com.customcamera.app.coach.ai.CameraMove
import com.customcamera.app.coach.ai.MoveProgress
import com.customcamera.app.coach.cloud.PhotoIdea
import com.customcamera.app.coach.cloud.SceneAdvice
import com.customcamera.app.coach.detectors.PrimarySubjectSelector
import com.customcamera.app.coach.effects.EffectLibrary
import com.customcamera.app.coach.effects.LookAdvisor
import com.customcamera.app.coach.match.MatchCoach
import com.customcamera.app.coach.match.MatchReference
import com.customcamera.app.coach.match.MatchScore
import com.customcamera.app.coach.model.Box
import com.customcamera.app.coach.model.BodyPose
import com.customcamera.app.coach.model.FrameFacts
import com.customcamera.app.coach.model.Joint
import com.customcamera.app.coach.model.PanAngles
import com.customcamera.app.coach.model.Pt
import com.customcamera.app.coach.model.Subject
import com.customcamera.app.coach.model.SubjectKind
import com.customcamera.app.coach.model.Suggestion
import com.customcamera.app.coach.model.ViewSize
import com.customcamera.app.coach.portrait.BackgroundKind
import com.customcamera.app.coach.portrait.FillNeed
import com.customcamera.app.coach.portrait.LensRole
import com.customcamera.app.coach.portrait.LightDirection
import com.customcamera.app.coach.portrait.PortraitAdvisor
import com.customcamera.app.coach.portrait.PortraitCard
import com.customcamera.app.coach.portrait.PortraitDecision
import com.customcamera.app.coach.portrait.PortraitInput
import com.customcamera.app.coach.portrait.PortraitLens
import com.customcamera.app.coach.portrait.PortraitShot
import com.customcamera.app.coach.portrait.PortraitWarning
import com.customcamera.app.coach.rules.RuleEngine
import com.customcamera.app.coach.scene.FrameStats
import com.customcamera.app.coach.scene.SceneClassifier
import com.customcamera.app.coach.scene.SceneCondition
import com.customcamera.app.coach.scene.SceneEvidence
import com.customcamera.app.coach.scene.YuvPlane
import com.customcamera.app.coach.score.ScoreMeter
import com.customcamera.app.coach.score.ShotScore
import com.customcamera.app.coach.sensors.TiltProvider
import com.customcamera.app.coach.style.ShootingStyle
import com.customcamera.app.coach.style.ShootingStyles
import com.customcamera.app.coach.smoothing.BoxSmoother
import com.customcamera.app.coach.smoothing.SuggestionArbiter
import com.customcamera.app.coach.steps.StepCheck
import com.customcamera.app.coach.steps.StepChecker
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.ObjectDetector
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.tan

/** Everything the viewfinder overlay needs to draw the live coach. */
data class CoachUiState(
    val active: Boolean = false,
    /** Upright analysis image size; boxes/points below are in these pixel coordinates. */
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val mirrored: Boolean = false,
    val subjectBox: Box? = null,
    val subjectKind: SubjectKind? = null,
    val suggestion: Suggestion? = null,
    val score: ShotScore? = null,
    val rollDegrees: Float = 0f,
    val fps: Float = 0f,
    val style: ShootingStyle = ShootingStyles.AUTO,
    /** Rotating creative tip for the active style (or light advice). */
    val styleTip: String? = null,
    /** Portrait framing the user asked for (full body / half body / close-up). */
    val shotType: PortraitShot = PortraitShot.HALF,
    /** Live lens + light recommendation while a face is in frame. */
    val portraitCard: PortraitCard? = null,
    /** True while guiding towards a reference photo. */
    val matchActive: Boolean = false,
    /** Match closeness and per-part scores, null while the subject isn't in frame. */
    val matchScore: MatchScore? = null,
    val matchMatched: Boolean = false,
    /** Where the reference photo fits in analysis px, and where its subject belongs. */
    val matchPlace: Box? = null,
    val matchTarget: Box? = null,
    /** What kind of shot is in front of the camera. */
    val scene: SceneCondition = SceneCondition.EVERYDAY,
    /** Look id from [EffectLibrary] that suits the scene, or null. */
    val suggestedLook: String? = null,
    /** Cloud AI advice for the frame that was scanned, or null. */
    val aiAdvice: String? = null,
    val aiWhy: String? = null,
    /** Direction arrow the AI asked for, and how much of it is done (0..1). */
    val aiMove: CameraMove? = null,
    val aiMoveProgress: Float = 0f,
    /** Selected photo idea and the step being verified. */
    val aiIdea: PhotoIdea? = null,
    val aiStepIndex: Int = 0,
    val aiStepProgress: Float = 0f,
    val aiStepsDone: Boolean = false,
    /** Look id suggested by the AI (advice or idea), or null. */
    val aiFilterId: String? = null,
)

/**
 * On-device live photography coach.
 *
 * Analysis core ported from PhotoCoach-Android (MIT, TanKKH): primary subject selection, framing
 * rules (level, thirds placement, headroom/crop, subject size, too tight), suggestion arbitration,
 * shot score and device roll. Frames are analysed synchronously on the camera's analysis executor;
 * results are published as immutable [CoachUiState] for the overlay.
 */
@OptIn(ExperimentalGetImage::class)
class CoachEngine(context: Context) {

    private val appContext: Context = context.applicationContext

    val tilt = TiltProvider(context.getSystemService(Context.SENSOR_SERVICE) as SensorManager)

    private val faceDetector: FaceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .build(),
    )

    private val objectDetector: ObjectDetector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .build(),
    )

    private val poseDetector: PoseDetector = PoseDetection.getClient(
        PoseDetectorOptions.Builder()
            .setDetectorMode(PoseDetectorOptions.SINGLE_IMAGE_MODE)
            .build(),
    )

    private val selector = PrimarySubjectSelector()
    private val boxSmoother = BoxSmoother()
    private val ruleEngine = RuleEngine()
    private val arbiter = SuggestionArbiter()
    private val scoreMeter = ScoreMeter()
    private val fpsCounter = FpsCounter()
    private val sceneClassifier = SceneClassifier()
    private var scene = SceneCondition.EVERYDAY
    private var sceneAtMs = 0L

    private var aiAdviceText: String? = null
    private var aiWhyText: String? = null
    private var aiMove: CameraMove? = null
    private var aiMoveTracker: MoveProgress? = null
    private var aiMoveProgress = 0f
    private var aiFilterId: String? = null
    private var aiIdea: PhotoIdea? = null
    private var aiStepIndex = 0
    private var aiStepProgress = 0f
    private var aiStepsDone = false
    private var aiStepChecker: StepChecker? = null
    private var aiStepNoneSinceMs = 0L

    @Volatile
    private var matchReference: MatchReference? = null
    private var matchCoach: MatchCoach? = null

    @Volatile
    private var enabled: Boolean = true

    @Volatile
    private var mirrored: Boolean = false

    @Volatile
    private var zoomRatio: Float = 1f

    @Volatile
    private var maxZoomRatio: Float = 1f

    @Volatile
    private var minZoomRatio: Float = 1f

    /** Equivalent focal length of the lens that is actually bound (before digital zoom). */
    @Volatile
    private var lensFocalMm: Float = PortraitAdvisor.BASE_FOCAL_MM

    @Volatile
    private var currentLensKey: String? = null

    @Volatile
    private var availableLenses: List<PortraitLens> = emptyList()

    @Volatile
    private var style: ShootingStyle = ShootingStyles.AUTO

    @Volatile
    private var shotType: PortraitShot = PortraitShot.HALF
    private var tipIndex = 0
    private var tipAtMs = 0L

    private var pose: BodyPose? = null
    private var poseAtMs: Long = 0L
    private var lastPoseAtMs: Long = 0L
    private var lastAnalyzeAtMs: Long = 0L
    private var lastObjectAtMs: Long = 0L
    private var cachedObjectSubjects: List<Subject> = emptyList()
    private var cachedSceneLabels: Map<String, Float> = emptyMap()
    private var stats: FrameStats? = null
    private var statsAtMs: Long = 0L

    private val _state = MutableStateFlow(CoachUiState())
    val state: StateFlow<CoachUiState> = _state.asStateFlow()

    fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        resetTransient()
    }

    fun setMirrored(value: Boolean) {
        mirrored = value
    }

    fun setZoom(ratio: Float, max: Float, min: Float) {
        zoomRatio = ratio
        maxZoomRatio = max
        minZoomRatio = min
    }

    /** Updates the real lens context: bound equivalent focal, lens key and selectable rear lenses. */
    fun setLensInfo(focalMm: Int?, lensKey: String?, lenses: List<PortraitLens>) {
        lensFocalMm = (focalMm?.toFloat() ?: PortraitAdvisor.BASE_FOCAL_MM).coerceAtLeast(1f)
        currentLensKey = lensKey
        availableLenses = lenses
    }

    /** Switches the shooting style: composition guide, subject placement, target size and tips. */
    fun setStyle(value: ShootingStyle) {
        if (style.key == value.key) return
        style = value
        ruleEngine.applyStyle(value)
        arbiter.reset()
        scoreMeter.reset()
        tipIndex = 0
        tipAtMs = 0L
        _state.value = _state.value.copy(style = value)
    }

    /** Chooses the portrait framing the lens/light advice is based on. */
    fun setShotType(value: PortraitShot) {
        if (shotType == value) return
        shotType = value
        _state.value = _state.value.copy(shotType = value)
    }

    /** Starts guiding towards [reference]; null stops matching and returns to normal coaching. */
    fun setMatch(reference: MatchReference?) {
        matchReference = reference
        matchCoach = reference?.let { MatchCoach(it) }
        ruleEngine.reset()
        arbiter.reset()
        val current = _state.value
        _state.value = current.copy(
            matchActive = reference != null,
            matchScore = null,
            matchMatched = false,
            matchPlace = null,
            matchTarget = null,
            suggestion = null,
        )
    }

    fun matchReference(): MatchReference? = matchReference

    /** Shows one-shot AI advice: text plus an optional camera-move arrow. */
    fun setAiAdvice(advice: SceneAdvice) {
        aiAdviceText = advice.advice.takeIf { it.isNotBlank() }
        aiWhyText = advice.why
        aiMove = advice.move
        aiMoveTracker = advice.move?.let { MoveProgress(it) }
        aiMoveProgress = 0f
        aiFilterId = advice.filterId
        aiIdea = null
        aiStepChecker = null
        aiStepIndex = 0
        aiStepProgress = 0f
        aiStepsDone = false
        aiStepNoneSinceMs = 0L
        _state.value = _state.value.copy(
            aiAdvice = aiAdviceText,
            aiWhy = aiWhyText,
            aiMove = aiMove,
            aiMoveProgress = 0f,
            aiIdea = null,
            aiStepIndex = 0,
            aiStepProgress = 0f,
            aiStepsDone = false,
            aiFilterId = aiFilterId,
        )
    }

    /** Switches the live guidance to a chosen idea: its steps tick as the user follows them. */
    fun startAiIdea(idea: PhotoIdea) {
        aiIdea = idea
        aiStepIndex = 0
        aiStepProgress = 0f
        aiStepsDone = false
        aiStepNoneSinceMs = 0L
        aiStepChecker = idea.steps.firstOrNull()?.let { StepChecker(it.check) }
        aiAdviceText = null
        aiWhyText = null
        aiMove = null
        aiMoveTracker = null
        aiMoveProgress = 0f
        aiFilterId = idea.lookId
        _state.value = _state.value.copy(
            aiAdvice = null,
            aiWhy = null,
            aiMove = null,
            aiMoveProgress = 0f,
            aiIdea = idea,
            aiStepIndex = 0,
            aiStepProgress = 0f,
            aiStepsDone = false,
            aiFilterId = aiFilterId,
        )
    }

    fun clearAi() {
        resetAiFields()
        _state.value = _state.value.copy(
            aiAdvice = null,
            aiWhy = null,
            aiMove = null,
            aiMoveProgress = 0f,
            aiIdea = null,
            aiStepIndex = 0,
            aiStepProgress = 0f,
            aiStepsDone = false,
            aiFilterId = null,
        )
    }

    private fun resetAiFields() {
        aiAdviceText = null
        aiWhyText = null
        aiMove = null
        aiMoveTracker = null
        aiMoveProgress = 0f
        aiFilterId = null
        aiIdea = null
        aiStepChecker = null
        aiStepIndex = 0
        aiStepProgress = 0f
        aiStepsDone = false
        aiStepNoneSinceMs = 0L
    }

    /** Clears all smoothing/rule/arbiter state; call on camera rebind or mode change. */
    fun clearOutputs() {
        resetTransient()
        stats = null
        statsAtMs = 0L
        pose = null
        poseAtMs = 0L
        lastPoseAtMs = 0L
        cachedObjectSubjects = emptyList()
        cachedSceneLabels = emptyMap()
        lastObjectAtMs = 0L
    }

    private fun resetTransient() {
        selector.reset()
        boxSmoother.reset()
        fpsCounter.reset()
        ruleEngine.reset()
        arbiter.reset()
        scoreMeter.reset()
        matchCoach?.reset()
        sceneClassifier.reset()
        scene = SceneCondition.EVERYDAY
        sceneAtMs = 0L
        lastAnalyzeAtMs = 0L
        lastObjectAtMs = 0L
        cachedObjectSubjects = emptyList()
        cachedSceneLabels = emptyMap()
        resetAiFields()
        tipIndex = 0
        tipAtMs = 0L
        _state.value = CoachUiState(style = style, shotType = shotType, matchActive = matchCoach != null)
    }

    fun startTilt() = tilt.start()

    fun stopTilt() = tilt.stop()

    fun shutdown() {
        stopTilt()
        runCatching { faceDetector.close() }
        runCatching { objectDetector.close() }
        runCatching { poseDetector.close() }
    }

    /** Called from the camera analysis executor for every coaching frame. */
    @ExperimentalGetImage
    fun analyzeFrame(proxy: ImageProxy) {
        if (!enabled) return
        val media = proxy.image ?: return
        val rotation = proxy.imageInfo.rotationDegrees
        val uprightW = if (rotation == 90 || rotation == 270) proxy.height else proxy.width
        val uprightH = if (rotation == 90 || rotation == 270) proxy.width else proxy.height
        if (uprightW <= 0 || uprightH <= 0) return
        val now = SystemClock.elapsedRealtime()
        // The preview runs at 30-60 fps, but ML Kit detection only needs ~10 fps for
        // live guidance. Skipping frames here cuts continuous CPU/GPU load and heat.
        if (now - lastAnalyzeAtMs < TuningParams.COACH_DETECT_INTERVAL_MS) return
        lastAnalyzeAtMs = now
        try {
            val faces = runCatching {
                Tasks.await(faceDetector.process(InputImage.fromMediaImage(media, rotation)))
            }.getOrElse {
                Log.w(TAG, "face detection failed", it)
                emptyList()
            }
            // Object labels drive the slowly-changing scene pill; re-running that
            // detector every frame adds heat without visible benefit.
            if (now - lastObjectAtMs >= TuningParams.OBJECT_INTERVAL_MS) {
                lastObjectAtMs = now
                val objects = runCatching {
                    Tasks.await(objectDetector.process(InputImage.fromMediaImage(media, rotation)))
                }.getOrNull()
                if (objects != null) {
                    val subjects = ArrayList<Subject>(objects.size)
                    val labels = HashMap<String, Float>()
                    objects.forEach { obj ->
                        val r = obj.boundingBox
                        subjects += Subject(
                            box = Box(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat()),
                            kind = SubjectKind.OBJECT,
                            confidence = obj.labels.maxOfOrNull { it.confidence } ?: 1f,
                        )
                        obj.labels.forEach { label ->
                            labels[label.text] = maxOf(labels[label.text] ?: 0f, label.confidence)
                        }
                    }
                    cachedObjectSubjects = subjects
                    cachedSceneLabels = labels
                }
            }

            val candidates = ArrayList<Subject>(faces.size + cachedObjectSubjects.size)
            faces.forEach { face ->
                val r = face.boundingBox
                candidates += Subject(
                    box = Box(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat()),
                    kind = SubjectKind.FACE,
                    confidence = 1f,
                )
            }
            candidates += cachedObjectSubjects

            if (now - statsAtMs >= TuningParams.STATS_INTERVAL_MS) {
                statsAtMs = now
                stats = statsOf(proxy)
            }

            val vs = ViewSize(uprightW.toFloat(), uprightH.toFloat())
            val raw = selector.select(candidates, vs)
            val smoothed = if (raw == null) {
                boxSmoother.reset()
                null
            } else {
                raw.copy(box = boxSmoother.smooth(raw.box))
            }

            if (smoothed?.kind == SubjectKind.FACE && now - lastPoseAtMs >= TuningParams.POSE_INTERVAL_MS) {
                lastPoseAtMs = now
                val detected = runCatching {
                    Tasks.await(poseDetector.process(InputImage.fromMediaImage(media, rotation)))
                }.getOrNull()
                pose = BodyPose(jointsOf(detected))
                poseAtMs = now
            }

            if (now - sceneAtMs >= TuningParams.SCENE_INTERVAL_MS) {
                sceneAtMs = now
                val faceArea = smoothed?.takeIf { it.kind == SubjectKind.FACE }
                    ?.let { it.box.area / vs.area } ?: 0f
                scene = sceneClassifier.update(SceneEvidence(cachedSceneLabels, stats, faceArea))
            }

            val facts = FrameFacts(
                timestampMs = now,
                viewSize = vs,
                subject = smoothed,
                rollDegrees = tilt.roll.value,
                zoomRatio = zoomRatio,
                maxZoomRatio = maxZoomRatio,
                minZoomRatio = minZoomRatio,
                pose = pose?.takeIf { now - poseAtMs <= TuningParams.POSE_MAX_AGE_MS },
                stats = stats,
            )
            val match = matchCoach
            val matchState = match?.update(facts, stats, maxZoomRatio)
            val suggestion = if (match != null) {
                matchState?.tip
            } else {
                arbiter.update(facts, ruleEngine.evaluate(facts))
            }
            val score = scoreMeter.update(facts, stats)
            val fps = fpsCounter.tick(now)
            val reference = matchReference

            val faceBox = smoothed?.takeIf { it.kind == SubjectKind.FACE }?.box
            val portraitDecision = faceBox?.let { box ->
                val faceWidthFraction = box.width / vs.width
                val effectiveFocal = lensFocalMm * zoomRatio
                val distance = PortraitAdvisor.estimateDistance(faceWidthFraction, effectiveFocal)
                val background = PortraitAdvisor.backgroundOf(stats, scene)
                val light = PortraitAdvisor.lightOf(stats, scene)
                PortraitAdvisor.advise(
                    PortraitInput(
                        shot = shotType,
                        distanceMeters = distance,
                        currentZoom = zoomRatio,
                        minZoom = minZoomRatio,
                        maxZoom = maxZoomRatio,
                        background = background,
                        light = light,
                        availableLenses = availableLenses,
                        currentLensKey = currentLensKey,
                        currentFocalMm = lensFocalMm,
                    ),
                )
            }

            // AI arrow progress and idea step checks run on the same facts.
            aiMoveTracker?.let { tracker ->
                val focalPx = vs.width / (2f * tan(Math.toRadians((TuningParams.PAN_FALLBACK_FOV_DEG / 2f).toDouble())).toFloat())
                aiMoveProgress = tracker.update(PanAngles.ZERO, facts, focalPx)
            }
            val idea = aiIdea
            if (idea != null && !aiStepsDone) {
                val step = idea.steps.getOrNull(aiStepIndex)
                if (step != null) {
                    if (step.check == StepCheck.NONE) {
                        if (aiStepNoneSinceMs == 0L) aiStepNoneSinceMs = now
                        aiStepProgress = ((now - aiStepNoneSinceMs) / AI_READ_STEP_MS.toFloat()).coerceIn(0f, 1f)
                    } else {
                        val checker = aiStepChecker ?: StepChecker(step.check).also { aiStepChecker = it }
                        aiStepProgress = checker.update(facts)
                    }
                    if (aiStepProgress >= 1f) advanceAiStep(idea)
                }
            }

            _state.value = CoachUiState(
                active = true,
                sourceWidth = uprightW,
                sourceHeight = uprightH,
                mirrored = mirrored,
                subjectBox = smoothed?.box,
                subjectKind = smoothed?.kind,
                suggestion = suggestion,
                score = score,
                rollDegrees = facts.rollDegrees,
                fps = fps,
                style = style,
                styleTip = creativeTip(now, stats),
                shotType = shotType,
                portraitCard = portraitDecision?.let(::portraitCard),
                matchActive = match != null,
                matchScore = matchState?.score,
                matchMatched = matchState?.matched ?: false,
                matchPlace = if (match != null) reference?.place(vs) else null,
                matchTarget = if (match != null) reference?.target(vs) else null,
                scene = scene,
                suggestedLook = LookAdvisor.bestFor(scene)?.id,
                aiAdvice = aiAdviceText,
                aiWhy = aiWhyText,
                aiMove = aiMove,
                aiMoveProgress = aiMoveProgress,
                aiIdea = idea,
                aiStepIndex = aiStepIndex,
                aiStepProgress = aiStepProgress,
                aiStepsDone = aiStepsDone,
                aiFilterId = aiFilterId,
            )
        } catch (e: Exception) {
            Log.w(TAG, "coach frame failed", e)
        }
    }

    private fun advanceAiStep(idea: PhotoIdea) {
        val next = aiStepIndex + 1
        if (next >= idea.steps.size) {
            aiStepsDone = true
            aiStepIndex = idea.steps.size
            aiStepProgress = 1f
        } else {
            aiStepIndex = next
            aiStepProgress = 0f
            aiStepNoneSinceMs = 0L
            aiStepChecker = StepChecker(idea.steps[next].check)
        }
    }

    /** Turns the pure portrait decision into localized text for the overlay card. */
    private fun portraitCard(d: PortraitDecision): PortraitCard {
        val shot = appContext.getString(
            when (d.shot) {
                PortraitShot.FULL -> R.string.portrait_shot_full
                PortraitShot.HALF -> R.string.portrait_shot_half
                PortraitShot.CLOSEUP -> R.string.portrait_shot_closeup
            },
        )
        val role = appContext.getString(
            when (d.recommendedRole) {
                LensRole.ULTRA_WIDE -> R.string.portrait_role_ultra
                LensRole.MAIN -> R.string.portrait_role_main
                LensRole.TELE_2X -> R.string.portrait_role_2x
                LensRole.TELE_3X -> R.string.portrait_role_3x
                LensRole.TELE_5X -> R.string.portrait_role_5x
            },
        )
        val background = appContext.getString(
            when (d.background) {
                BackgroundKind.CLEAN -> R.string.portrait_bg_clean
                BackgroundKind.BUSY -> R.string.portrait_bg_busy
                BackgroundKind.SCENIC -> R.string.portrait_bg_scenic
                BackgroundKind.DARK -> R.string.portrait_bg_dark
            },
        )
        val light = appContext.getString(
            when (d.light) {
                LightDirection.SOFT -> R.string.portrait_light_soft
                LightDirection.SIDE_LEFT -> R.string.portrait_light_side_left
                LightDirection.SIDE_RIGHT -> R.string.portrait_light_side_right
                LightDirection.TOP -> R.string.portrait_light_top
                LightDirection.BACKLIT -> R.string.portrait_light_backlit
                LightDirection.DARK -> R.string.portrait_light_dark
                LightDirection.BRIGHT -> R.string.portrait_light_bright
            },
        )
        val fill = appContext.getString(
            when (d.fill) {
                FillNeed.NONE -> if (d.light == LightDirection.BRIGHT) R.string.portrait_fill_bright else R.string.portrait_fill_none
                FillNeed.SOFT -> R.string.portrait_fill_soft
                FillNeed.STRONG -> R.string.portrait_fill_strong
            },
        )
        val distance = d.distanceMeters?.let {
            appContext.getString(R.string.portrait_distance, String.format(Locale.US, "%.1f", it))
        }
        val detail = listOfNotNull(distance, background).joinToString(" · ")
        val action = when {
            d.needsSwitch && d.stepBackMeters != null -> appContext.getString(
                R.string.portrait_action_step_back,
                role,
                ceil(d.stepBackMeters / 0.6f).toInt().coerceAtLeast(1),
            )
            d.needsSwitch -> appContext.getString(R.string.portrait_action_switch, role)
            d.warning == PortraitWarning.WIDE_CLOSEUP -> appContext.getString(R.string.portrait_warn_wide_closeup)
            d.warning == PortraitWarning.ULTRA_WIDE_EDGE -> appContext.getString(R.string.portrait_warn_ultra_wide)
            else -> appContext.getString(R.string.portrait_action_ok)
        }
        return PortraitCard(
            title = appContext.getString(R.string.portrait_title, shot, role),
            detail = detail,
            lightLine = appContext.getString(R.string.portrait_light_line, light, fill),
            action = action,
            recommendedZoom = d.recommendedZoom,
            needsSwitch = d.needsSwitch,
            recommendedLensKey = d.recommendedLensKey,
        )
    }

    /** Contextual light advice when light is poor, otherwise a rotating tip for the active style. */
    private fun creativeTip(now: Long, stats: FrameStats?): String? {
        val contextual = when {
            stats == null -> null
            stats.brightFraction >= 0.12f && stats.darkFraction >= 0.35f -> R.string.coach_lighting_backlit
            stats.meanLuma < 0.16f -> R.string.coach_lighting_dark
            stats.meanLuma > 0.82f || stats.brightFraction > 0.45f -> R.string.coach_lighting_bright
            else -> null
        }
        if (contextual != null) return appContext.getString(contextual)
        val tips = style.tipRes
        if (tips.isEmpty()) return null
        if (tipAtMs == 0L) {
            tipAtMs = now
        } else if (now - tipAtMs >= TIP_ROTATE_MS) {
            tipAtMs = now
            tipIndex = (tipIndex + 1) % tips.size
        }
        return appContext.getString(tips[tipIndex % tips.size])
    }

    private fun statsOf(proxy: ImageProxy): FrameStats? {
        if (proxy.planes.size < 3) return null
        val (y, u, v) = proxy.planes.map { YuvPlane(it.buffer, it.rowStride, it.pixelStride) }
        return FrameStats.of(proxy.width, proxy.height, y, u, v)
    }

    private fun jointsOf(pose: Pose?): Map<Joint, Pt> {
        if (pose == null) return emptyMap()
        return LANDMARKS.mapNotNull { (joint, type) ->
            pose.getPoseLandmark(type)
                ?.takeIf { it.inFrameLikelihood >= TuningParams.POSE_MIN_LIKELIHOOD }
                ?.let { joint to Pt(it.position.x, it.position.y) }
        }.toMap()
    }

    private companion object {
        const val TAG = "CoachEngine"
        const val TIP_ROTATE_MS = 4000L
        const val AI_READ_STEP_MS = 1600L
        val LANDMARKS = mapOf(
            Joint.NOSE to PoseLandmark.NOSE,
            Joint.LEFT_KNEE to PoseLandmark.LEFT_KNEE,
            Joint.RIGHT_KNEE to PoseLandmark.RIGHT_KNEE,
            Joint.LEFT_ANKLE to PoseLandmark.LEFT_ANKLE,
            Joint.RIGHT_ANKLE to PoseLandmark.RIGHT_ANKLE,
        )
    }
}
