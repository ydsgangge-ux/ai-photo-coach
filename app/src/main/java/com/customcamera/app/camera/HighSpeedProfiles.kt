package com.customcamera.app.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.MediaCodecInfo
import android.media.MediaMuxer
import android.util.Log
import android.util.Size
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.CameraInfo
import androidx.camera.core.impl.CameraInfoInternal
import androidx.camera.core.impl.EncoderProfilesProvider
import androidx.camera.core.impl.EncoderProfilesProxy
import java.lang.reflect.Field

/**
 * Some devices (e.g. Nubia) expose standard Camera2 high-speed video configs but omit the
 * high-speed entries from CamcorderProfile, so CameraX reports no high-speed capabilities and
 * refuses to bind a high-speed session. Wrapping the CameraInfo's EncoderProfilesProvider with
 * synthetic profiles derived from Camera2's StreamConfigurationMap lets CameraX's Recorder
 * configure the encoder for those already-advertised high-speed streams.
 */
internal object HighSpeedProfiles {
    private const val TAG = "HighSpeedProfiles"
    private const val Q_HS_480P = 2002
    private const val Q_HS_720P = 2003
    private const val Q_HS_1080P = 2004
    private const val Q_HS_2160P = 2005

    private class Provider(
        private val delegate: EncoderProfilesProvider,
        private val synthetic: Map<Int, EncoderProfilesProxy>,
    ) : EncoderProfilesProvider {
        override fun hasProfile(quality: Int): Boolean = synthetic.containsKey(quality) || delegate.hasProfile(quality)
        override fun getAll(quality: Int): EncoderProfilesProxy? = synthetic[quality] ?: delegate.getAll(quality)
    }

    /** Installs the wrapper on the CameraX CameraInfo behind [info]. Safe to call repeatedly. */
    fun install(info: CameraInfo): Boolean = runCatching {
        val adapter = unwrap(info) ?: return@runCatching false
        val field = findField(adapter.javaClass, "encoderProfilesProvider") ?: return@runCatching false
        field.isAccessible = true
        val current = field.get(adapter) as? EncoderProfilesProvider ?: return@runCatching false
        if (current is Provider) return@runCatching true
        val map = Camera2CameraInfo.from(info)
            .getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: return@runCatching false
        val synthetic = buildProfiles(map)
        if (synthetic.isEmpty()) return@runCatching false
        field.set(adapter, Provider(current, synthetic))
        if (com.customcamera.app.BuildConfig.DEBUG) {
            Log.d(TAG, "Installed synthetic high-speed profiles: " + synthetic.keys)
        }
        true
    }.getOrElse { e ->
        Log.w(TAG, "Unable to install high-speed profiles", e)
        false
    }

    private fun unwrap(info: CameraInfo): Any? {
        var current: Any = info
        repeat(6) {
            if (current.javaClass.name == "androidx.camera.camera2.adapter.CameraInfoAdapter") return current
            if (current is CameraInfoInternal) {
                val internal: CameraInfoInternal = current
                val next = runCatching<CameraInfoInternal?> { internal.getImplementation() }.getOrNull()
                if (next != null && next !== current) {
                    current = next
                    return@repeat
                }
            }
            return null
        }
        return current.takeIf { it.javaClass.name == "androidx.camera.camera2.adapter.CameraInfoAdapter" }
    }

    private fun findField(cls: Class<*>, name: String): Field? {
        var c: Class<*>? = cls
        while (c != null) {
            runCatching { c!!.getDeclaredField(name) }.getOrNull()?.let { return it }
            c = c.superclass
        }
        return null
    }

    private fun buildProfiles(map: StreamConfigurationMap): Map<Int, EncoderProfilesProxy> {
        val sizes = runCatching { map.highSpeedVideoSizes }.getOrNull() ?: return emptyMap()
        val result = mutableMapOf<Int, EncoderProfilesProxy>()
        fun add(code: Int, target: Size, bitrate: Int) {
            val size = sizes.firstOrNull { it.width == target.width && it.height == target.height } ?: return
            buildProfile(map, size, bitrate)?.let { result[code] = it }
        }
        add(Q_HS_2160P, Size(3840, 2160), 80_000_000)
        add(Q_HS_1080P, Size(1920, 1080), 30_000_000)
        add(Q_HS_720P, Size(1280, 720), 18_000_000)
        val sd = sizes.firstOrNull { it.width == 720 && it.height == 480 }
            ?: sizes.firstOrNull { it.width == 640 && it.height == 480 }
        if (sd != null) buildProfile(map, sd, 12_000_000)?.let { result[Q_HS_480P] = it }
        return result
    }

    private fun buildProfile(map: StreamConfigurationMap, size: Size, bitrate: Int): EncoderProfilesProxy? {
        val ranges = runCatching { map.getHighSpeedVideoFpsRangesFor(size) }.getOrNull() ?: return null
        val fps = ranges.filter { it.lower == it.upper && it.upper >= 120 && it.upper % 30 == 0 }
            .maxOfOrNull { it.upper } ?: return null
        val video = EncoderProfilesProxy.VideoProfileProxy.create(
            2, // MediaRecorder.VideoEncoder.H264
            "video/avc",
            bitrate,
            fps,
            size.width,
            size.height,
            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
            8,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            0,
        )
        return EncoderProfilesProxy.ImmutableEncoderProfilesProxy.create(
            30,
            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
            emptyList<EncoderProfilesProxy.AudioProfileProxy>(),
            listOf(video),
        )
    }
}
