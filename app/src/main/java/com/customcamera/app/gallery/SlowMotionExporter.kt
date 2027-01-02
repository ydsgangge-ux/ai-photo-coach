package com.customcamera.app.gallery

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.Build
import com.customcamera.app.core.SlowMotionTiming
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Software slow motion: rewrites an MP4's video track with timestamps multiplied
 * by the factor passed to [export]. Samples are copied untouched (no re-encode); audio is dropped
 * because this app records slow motion silently. Output plays back as a normal
 * 30/60 fps clip whose duration is stretched by the factor.
 */
object SlowMotionExporter {

    private const val DEFAULT_BUFFER_SIZE = 1 shl 20

    @Throws(IOException::class)
    fun export(input: File, output: File, factor: Int) {
        val slowFactor = factor.coerceAtLeast(1)
        if (!input.exists() || input.length() == 0L) throw IOException("Missing input clip: ${input.name}")
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            extractor.setDataSource(input.absolutePath)
            var videoTrack = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME)
                if (mime?.startsWith("video/") == true) {
                    videoTrack = i
                    inputFormat = format
                    break
                }
            }
            if (videoTrack < 0 || inputFormat == null) throw IOException("No video track in ${input.name}")
            extractor.selectTrack(videoTrack)

            val rotation = readRotation(inputFormat, input)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                inputFormat.removeKey(MediaFormat.KEY_ROTATION)
            }

            if (output.exists()) output.delete()
            val m = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            if (rotation != 0) m.setOrientationHint(rotation)
            val outTrack = m.addTrack(inputFormat)
            m.start()
            started = true

            val maxInput = if (inputFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                inputFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                0
            }
            val buffer = ByteBuffer.allocateDirect(maxOf(DEFAULT_BUFFER_SIZE, maxInput))
            val info = MediaCodec.BufferInfo()
            var basePtsUs: Long? = null
            var lastPtsUs = -1L
            var wroteSample = false
            while (true) {
                if (Thread.currentThread().isInterrupted) throw IOException("Slow-motion export cancelled")
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val sampleTime = extractor.sampleTime
                if (sampleTime < 0) break
                val base = basePtsUs ?: sampleTime.also { basePtsUs = it }
                var ptsUs = SlowMotionTiming.scaledPtsUs(sampleTime, base, slowFactor)
                if (wroteSample && ptsUs <= lastPtsUs) ptsUs = lastPtsUs + 1
                val sampleFlags = extractor.sampleFlags
                var codecFlags = 0
                if (sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                    codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                }
                if (sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0) {
                    codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                }
                info.set(0, size, ptsUs, codecFlags)
                m.writeSampleData(outTrack, buffer, info)
                wroteSample = true
                lastPtsUs = ptsUs
                if (!extractor.advance()) break
            }
            if (!wroteSample) throw IOException("No video samples in ${input.name}")
        } catch (e: Exception) {
            if (muxer != null) {
                runCatching { if (started) muxer.stop() }
                started = false
            }
            runCatching { if (output.exists()) output.delete() }
            throw if (e is IOException) e else IOException("Slow-motion export failed", e)
        } finally {
            if (muxer != null) {
                runCatching { if (started) muxer.stop() }
                runCatching { muxer.release() }
            }
            extractor.release()
        }
    }

    private fun readRotation(format: MediaFormat, input: File): Int {
        if (format.containsKey(MediaFormat.KEY_ROTATION)) {
            val fromFormat = runCatching { format.getInteger(MediaFormat.KEY_ROTATION) }.getOrDefault(0)
            if (fromFormat != 0) return fromFormat
        }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(input.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } catch (e: Exception) {
            0
        } finally {
            runCatching { retriever.release() }
        }
    }
}
