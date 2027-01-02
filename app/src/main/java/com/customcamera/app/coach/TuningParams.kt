package com.customcamera.app.coach

/** All tuning constants for the analysis pipeline. FIRE/CLEAR pairs are hysteresis thresholds. */
object TuningParams {
    // --- Tilt / level ---
    /** EMA smoothing factor for the roll angle stream. */
    const val ROLL_EMA_ALPHA = 0.15f

    /** |roll| in degrees below which the level indicator turns green. */
    const val LEVEL_GREEN_DEG = 1.0f

    /** Min length of world-up projected onto the screen plane. Below it the device is flat and roll is undefined. */
    const val ROLL_MIN_HORIZONTAL_MAGNITUDE = 0.25f

    /** Once flat, roll counts again only above this. */
    const val ROLL_LEAVE_FLAT_MAGNITUDE = 0.35f

    // Subject selection
    const val SUBJECT_MIN_CONFIDENCE = 0.5f

    /** Min candidate box area, fraction of view area. */
    const val SUBJECT_MIN_AREA_FRACTION = 0.01f

    /** Area ratio a same-kind challenger needs over the incumbent to take over. */
    const val SUBJECT_CHALLENGER_AREA_RATIO = 1.25f

    /** Consecutive frames a challenger must win before it replaces the incumbent. */
    const val SUBJECT_CHALLENGER_FRAMES = 10

    /** Frames a missing subject is held before it is dropped. */
    const val SUBJECT_MISS_FRAMES_TO_DROP = 5

    /** Min IoU to match a candidate to last frame's subject. */
    const val SUBJECT_MATCH_MIN_IOU = 0.2f

    const val BOX_CENTER_EMA_ALPHA = 0.25f
    const val BOX_SIZE_EMA_ALPHA = 0.2f

    // --- Scene conditions ---
    /** Label the scene about this often; labelling borrows one coaching frame. */
    const val SCENE_INTERVAL_MS = 900L

    /** A new condition must win this many rounds in a row to be published. */
    const val SCENE_CONFIRM_ROUNDS = 2

    /** Evidence weaker than this leaves the scene "everyday". */
    const val SCENE_MIN_SCORE = 0.6f

    /** A face at least this large (fraction of the view) makes it a portrait. */
    const val SCENE_FACE_AREA_FRACTION = 0.02f

    /** Darker than this is a covered lens, not a night scene. */
    const val SCENE_COVERED_LUMA = 0.03f

    const val SCENE_NIGHT_LUMA = 0.2f
    const val SCENE_NIGHT_DARK_FRACTION = 0.5f
    const val SCENE_BACKLIT_BRIGHT_FRACTION = 0.12f
    const val SCENE_BACKLIT_DARK_FRACTION = 0.35f
    const val SCENE_SUNSET_WARMTH = 0.12f

    /** A sample counts as sky blue from this brightness and blueness (0..255). */
    const val SKY_BLUE_MIN_LUMA = 70
    const val SKY_BLUE_MIN_CHROMA = 14

    /** This much of the picture must be sky blue to believe the label "Sky". */
    const val SKY_BLUE_FRACTION = 0.2f

    /** Measure light and colour this often: about 1000 samples, no bitmap. */
    const val STATS_INTERVAL_MS = 300L

    // --- Analysis pacing ---
    /** Run the live coach's ML detectors at most this often; preview keeps its own frame rate. */
    const val COACH_DETECT_INTERVAL_MS = 100L

    /** Object labelling changes slowly and is only used for scene/subject hints, so run it less often than face detection. */
    const val OBJECT_INTERVAL_MS = 300L

    // --- Shot score ---
    /** What each part counts for. */
    const val SCORE_WEIGHT_LEVEL = 0.25f
    const val SCORE_WEIGHT_PLACE = 0.35f
    const val SCORE_WEIGHT_SIZE = 0.2f
    const val SCORE_WEIGHT_LIGHT = 0.2f

    /** The worst part limits the total to this plus its own share of the rest. */
    const val SCORE_FLAW_FLOOR = 0.4f

    /** |roll| that scores zero. Full marks start where the level tip clears. */
    const val SCORE_LEVEL_ZERO_DEG = 10f

    /** Distance to a power point that scores zero, fraction of the diagonal. */
    const val SCORE_PLACE_ZERO = 0.3f

    /** Subject size that scores zero. Full marks start where the zoom tip fires. */
    const val SCORE_SIZE_ZERO = 0.005f
    const val SCORE_SIZE_LARGE = 0.6f

    /** A subject cut by the edge can't score better than this on size. */
    const val SCORE_SIZE_CLIPPED = 0.3f

    /** Average brightness: zero, full marks from, full marks to, zero again. */
    const val SCORE_DARK_ZERO = 0.08f
    const val SCORE_DARK_GOOD = 0.32f
    const val SCORE_BRIGHT_GOOD = 0.7f
    const val SCORE_BRIGHT_ZERO = 0.95f

    /** Share of burnt-out samples: harmless up to, zero from. */
    const val SCORE_BURNT_GOOD = 0.15f
    const val SCORE_BURNT_ZERO = 0.6f

    const val SCORE_EMA_ALPHA = 0.15f

    /** The number on screen changes only by at least this much. */
    const val SCORE_MIN_STEP = 3

    /** Keep the score this long after the subject was last seen. */
    const val SCORE_LINGER_MS = 700L

    /** From here on there is nothing left worth fixing. */
    const val SCORE_GOOD = 85

    // --- "A scan would help" ---
    /** The phone counts as aimed while it stays within this angle (rad). */
    const val SCAN_HINT_STILL_RAD = 0.10f

    /** Aimed at the same thing, without a tip of our own, for this long. */
    const val SCAN_HINT_AFTER_MS = 2000L

    /** Below this score a scan is worth suggesting. */
    const val SCAN_HINT_MAX_SCORE = 70

    /** Flatter than this is a blank wall or a covered lens: nothing to scan. */
    const val SCAN_HINT_MIN_CONTRAST = 0.06f

    // --- Rules ---
    /** LevelHorizonRule fires at ≥ this |roll| … */
    const val LEVEL_FIRE_DEG = 2.5f

    const val LEVEL_CLEAR_DEG = 1.5f

    /** MoveSubjectRule thresholds: subject-to-power-point distance as a fraction of the view diagonal. */
    const val MOVE_FIRE_FRACTION = 0.12f

    const val MOVE_CLEAR_FRACTION = 0.07f

    /** Switch target power point only if another is closer by more than this fraction of the diagonal. */
    const val MOVE_TARGET_STICKY_FRACTION = 0.15f

    /** ZoomRule thresholds, subject area as a fraction of view area. */
    const val ZOOM_FIRE_AREA_FRACTION = 0.08f

    const val ZOOM_CLEAR_AREA_FRACTION = 0.10f

    /** Subject area fraction a zoom suggestion aims for. */
    const val ZOOM_TARGET_AREA_FRACTION = 0.15f

    /** Max zoom factor proposed in a single suggestion. */
    const val ZOOM_MAX_STEP = 2.0f

    /** Zoom gains below this are not suggested. */
    const val ZOOM_MIN_GAIN = 1.05f

    /** TooTight thresholds, subject area fraction. */
    const val TOO_TIGHT_AREA_FRACTION = 0.85f

    const val TOO_TIGHT_CLEAR_AREA_FRACTION = 0.80f

    /** Box within this fraction of a view edge counts as clipped. */
    const val EDGE_CLIP_EPS_FRACTION = 0.01f

    // --- People: headroom and crop ---
    /** A face box stops at the forehead; hair adds about this much of its height. */
    const val HAIR_ABOVE_FACE_FRACTION = 0.35f

    /** Empty space above the head, as a fraction of the frame height, that fires
     *  the tip … */
    const val HEADROOM_MUCH_FIRE = 0.38f

    /** … and that clears it. */
    const val HEADROOM_MUCH_CLEAR = 0.30f

    /** Less space than this above the head fires the tip … */
    const val HEADROOM_LITTLE_FIRE = 0.03f

    /** … and this much clears it. */
    const val HEADROOM_LITTLE_CLEAR = 0.06f

    /** A face larger than this (fraction of the frame) is a close-up; cropped hair is fine. */
    const val HEADROOM_CLOSE_UP_AREA = 0.18f

    /** A joint this close to the bottom edge (fraction of the height) is cut. */
    const val JOINT_CUT_FIRE = 0.05f
    const val JOINT_CUT_CLEAR = 0.09f

    /** ML Kit's own confidence that a joint is inside the picture. */
    const val POSE_MIN_LIKELIHOOD = 0.6f

    /** Look for a body this often, and only while a face is in the picture. */
    const val POSE_INTERVAL_MS = 700L

    /** A body found longer ago than this no longer describes the picture. */
    const val POSE_MAX_AGE_MS = 1600L

    // --- Step-by-step ideas ---
    /** A step's condition must hold this long before it is ticked. */
    const val STEP_HOLD_MS = 800L

    /** Time to read a step before it can tick itself: it may be true already. */
    const val STEP_READ_MS = 1300L

    /** How far from the wanted line the subject may be, fraction of the width. */
    const val STEP_PLACE_TOLERANCE = 0.09f
    const val STEP_LEVEL_DEG = 1.5f

    /** "Closer" / "farther": subject size compared with the start of the step. */
    const val STEP_CLOSER_RATIO = 1.35f
    const val STEP_FARTHER_RATIO = 0.74f

    // --- Burst ---
    const val BURST_SHOTS = 5

    /** Night and HDR shots take seconds each, so fewer of them. */
    const val BURST_SHOTS_SLOW_MODE = 3

    /** What each quality counts for when choosing the best shot of a burst. */
    const val BURST_WEIGHT_SHARP = 1.0f
    const val BURST_WEIGHT_EYES = 0.9f
    const val BURST_WEIGHT_SMILE = 0.35f
    const val BURST_WEIGHT_CLIPPED = 0.5f

    /** Below this ML Kit eye-open probability an eye counts as closed. */
    const val BURST_EYE_CLOSED = 0.35f

    /** A smile this strong is worth naming as the reason for the pick. */
    const val BURST_SMILE_MIN = 0.5f

    // --- Match a photo ---
    /**
     * Distance of the subject from its place, fraction of the diagonal: tip fires, tip clears, zero
     * marks.
     */
    const val MATCH_PLACE_FIRE = 0.08f
    const val MATCH_PLACE_CLEAR = 0.045f
    const val MATCH_PLACE_ZERO = 0.25f

    /** The same for its size, as a factor in width and height, up or down. */
    const val MATCH_SIZE_FIRE = 1.28f
    const val MATCH_SIZE_CLEAR = 1.15f
    const val MATCH_SIZE_ZERO = 2.2f

    /** The same for the light, in exposure steps. */
    const val MATCH_LIGHT_FIRE_EV = 1.0f
    const val MATCH_LIGHT_CLEAR_EV = 0.5f
    const val MATCH_LIGHT_ZERO_EV = 3f

    /** Light counts least: the framing can match in any light. */
    const val MATCH_WEIGHT_PLACE = 0.45f
    const val MATCH_WEIGHT_SIZE = 0.4f
    const val MATCH_WEIGHT_LIGHT = 0.15f

    /** From this score on it is a match, until it falls below the lower one. */
    const val MATCH_GOOD = 80f
    const val MATCH_LOST = 72f

    // --- Guided scan ---
    /** The point counts as on target within this fraction of the view diagonal
     *  from the centre … */
    const val GUIDED_SCAN_LOCK_CENTER_FRACTION = 0.05f

    /** … and stays on target until it leaves this wider ring (hysteresis). */
    const val GUIDED_SCAN_RELEASE_FRACTION = 0.075f

    /** Auto-zoom is armed only once the point has been at least this far off centre. */
    const val GUIDED_SCAN_ARM_FRACTION = 0.085f

    /**
     * How far off centre "tilt down a bit" puts its point, fraction of the diagonal. Must exceed
     * [GUIDED_SCAN_ARM_FRACTION].
     */
    const val GUIDED_SCAN_AIM_FRACTION = 0.10f

    /** "Lower the camera" is done when the view of the subject has changed by this angle. */
    const val MOVE_VIEW_CHANGE_RAD = 0.21f

    /** An arrow nobody follows goes away after this time. */
    const val MOVE_ARROW_MS = 20_000L

    /** Zoom offered for "move closer" or "step back" when nothing says how far. */
    const val DISTANCE_ZOOM_STEP = 1.5f

    /** Beyond this many times the longest lens a zoomed picture gets soft. */
    const val SHARP_ZOOM_PAST_LENS = 2f

    /** How long the point must be held on target before the zoom applies. */
    const val GUIDED_SCAN_HOLD_MS = 700f

    /** Grace period after the advice appears before a hold may start. */
    const val GUIDED_SCAN_MIN_AIM_MS = 900L

    /** Turning faster than this is sweeping past, not holding (rad/s). */
    const val GUIDED_SCAN_STEADY_RAD_PER_S = 0.35f

    /** Time constant of the marker's smoothing. */
    const val GUIDED_SCAN_SMOOTH_TAU_MS = 55f

    /** Share of the vision-vs-gyro error corrected per analysis frame. */
    const val GUIDED_SCAN_VISION_GAIN = 0.06f

    /** Vision that disagrees with the gyro by more than this is ignored (rad). */
    const val GUIDED_SCAN_VISION_GATE_RAD = 0.07f

    /** Consecutive ignored frames before the subject is dropped as a landmark. */
    const val GUIDED_SCAN_VISION_MAX_OUTLIERS = 10

    /** Per-frame gain when there is no gyroscope. */
    const val GUIDED_SCAN_NO_GYRO_GAIN = 0.35f

    /** Most a single scan may zoom in, relative to the zoom it was taken at. */
    const val GUIDED_SCAN_MAX_ZOOM_GAIN = 3f

    /** Below this gain a zoom isn't worth guiding the user to. */
    const val GUIDED_SCAN_MIN_ZOOM_GAIN = 1.08f

    /** Horizontal FOV in degrees (view orientation) for devices that don't report focal length or sensor size. */
    const val PAN_FALLBACK_FOV_DEG = 50f

    // --- Arbitration ---
    // Arbitration
     /** Consecutive frames a candidate must win before it is surfaced. */
    const val ARBITER_SURFACE_FRAMES = 15

    /** Quiet frames before a surfaced suggestion clears. */
    const val ARBITER_CLEAR_FRAMES = 10

    const val WELL_COMPOSED_SHOW_MS = 1200L

    /** No suggestions for this long after a success. */
    const val SUGGESTION_COOLDOWN_MS = 2000L
}

