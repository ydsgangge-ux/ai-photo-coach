package com.customcamera.app.core

/**
 * One selectable slow-motion recipe. Hardware options come from CameraX high-speed
 * capture sessions (true high-frame-rate capture, played back at 30 fps); the
 * software option records at a normal frame rate and stretches timestamps on export.
 */
data class SlowMotionOption(
    val id: String,
    /** Capture frame rate: 120/240/480/960 for hardware, 30/60 for software. */
    val fps: Int,
    val width: Int,
    val height: Int,
    /** Playback slowdown relative to 30 fps. */
    val factor: Int,
    val hardware: Boolean,
) {
    companion object {
        const val PLAYBACK_FPS = 30
        const val SOFTWARE_FACTOR = 2

        /** Hardware high-speed option; null unless [fps] is a supported 30 fps multiple >= 120. */
        fun hardware(id: String, fps: Int, width: Int, height: Int): SlowMotionOption? {
            if (fps < 120 || fps % PLAYBACK_FPS != 0) return null
            return SlowMotionOption(id, fps, width, height, fps / PLAYBACK_FPS, hardware = true)
        }

        fun software(sourceFps: Int): SlowMotionOption =
            SlowMotionOption("software_${sourceFps}_${SOFTWARE_FACTOR}x", sourceFps, 0, 0, SOFTWARE_FACTOR, hardware = false)

        /**
         * Pick the active option: the user's preferred frame rate when still available,
         * otherwise the lowest hardware rate (closest to real time), else software.
         */
        fun select(options: List<SlowMotionOption>, preferredFps: Int?): SlowMotionOption? {
            if (options.isEmpty()) return null
            if (preferredFps != null) {
                options.firstOrNull { it.fps == preferredFps }?.let { return it }
                // A software preference (30/60) stays software if the exact source rate is unavailable.
                if (preferredFps < 120) options.firstOrNull { !it.hardware }?.let { return it }
            }
            return options.filter { it.hardware }.minByOrNull { it.fps } ?: options.firstOrNull { !it.hardware } ?: options.first()
        }
    }
}

/** Timestamp math for software slow motion (pure, unit-tested). */
object SlowMotionTiming {
    /**
     * Presentation time of a sample after slowing the clip by [factor]. Times are
     * relative to the first sample so playback starts at zero.
     */
    fun scaledPtsUs(samplePtsUs: Long, basePtsUs: Long, factor: Int): Long =
        (samplePtsUs - basePtsUs).coerceAtLeast(0L) * factor.coerceAtLeast(1)
}
