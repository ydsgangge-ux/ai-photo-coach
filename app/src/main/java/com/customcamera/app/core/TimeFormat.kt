package com.customcamera.app.core

import java.util.Locale
import kotlin.math.roundToInt

/** Formatting for recording durations and video lengths. */
object TimeFormat {

    /** "00:07", "12:34", "1:02:03" from a duration in nanoseconds. */
    fun recording(nanos: Long): String = clock(nanos / 1_000_000_000L)

    /** Frame index (zero-based) nearest to [millis] for a clip at [fps]. */
    fun frameIndex(millis: Long, fps: Double): Int {
        val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 30.0
        return ((millis.coerceAtLeast(0L) * safeFps) / 1000.0).roundToInt().coerceAtLeast(0)
    }

    /**
     * Editor-style frame timecode: "MM:SS:FF" (or "H:MM:SS:FF" past an hour), where
     * FF is the frame within the current second at [fps].
     */
    fun frameTimecode(millis: Long, fps: Double): String {
        val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 30.0
        val nominal = safeFps.roundToInt().coerceAtLeast(1)
        val frame = frameIndex(millis, safeFps)
        val totalSeconds = frame / nominal
        val ff = frame % nominal
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d:%02d", h, m, s, ff)
        else String.format(Locale.US, "%02d:%02d:%02d", m, s, ff)
    }

    /** "0:07", "12:34", "1:02:03" for gallery video badges (milliseconds input). */
    fun videoBadge(millis: Long): String {
        val total = (millis / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    private fun clock(totalSeconds: Long): String {
        val t = totalSeconds.coerceAtLeast(0)
        val h = t / 3600
        val m = (t % 3600) / 60
        val s = t % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    /** Human-readable byte size: "812 KB", "4.2 MB". */
    fun fileSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
    }
}
