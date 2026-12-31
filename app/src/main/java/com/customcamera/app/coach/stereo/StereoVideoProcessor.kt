package com.customcamera.app.coach.stereo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.media.Image
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.net.Uri
import android.opengl.GLUtils
import android.util.Log
import androidx.annotation.WorkerThread
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Turns a short motion-photo clip into a side-by-side (SBS) pseudo-3D clip.
 *
 * Frames are sampled from the clip, uploaded to a GLES texture and warped by a
 * fragment shader: foreground pixels (a soft ellipse around the detected face)
 * shift in opposite directions for the left/right eye, while the background
 * stays put. The shader renders straight into a MediaCodec encoder surface.
 */
object StereoVideoProcessor {

    const val DEFAULT_PARALLAX = 0.012f
    const val MIN_PARALLAX = 0.004f
    const val MAX_PARALLAX = 0.03f

    private const val OUTPUT_FPS = 20
    private const val MAX_DIM = 720
    private const val MAX_FRAMES = 45
    private const val BIT_RATE = 3_500_000
    private const val LONG_MAX_DIM = 960
    private const val LONG_BIT_RATE = 6_000_000
    private const val LONG_FPS = 24
    private const val MIME = "video/avc"
    private const val TAG = "StereoVideoProcessor"
    private const val INNER_R2 = 0.45f * 0.45f

    private const val VERTEX_SHADER = """
        attribute vec4 aPos;
        attribute vec2 aUv;
        varying vec2 vUv;
        void main() {
            gl_Position = aPos;
            vUv = aUv;
        }
    """

    private const val FRAGMENT_SHADER = """
        precision mediump float;
        varying vec2 vUv;
        uniform sampler2D uTex;
        uniform float uDir;
        uniform float uShift;
        uniform float uCrop;
        uniform vec2 uCenter;
        uniform vec2 uRadius;
        void main() {
            vec2 p = (vUv - uCenter) / uRadius;
            float r2 = dot(p, p);
            float depth = 1.0 - smoothstep(0.2025, 1.0, r2);
            vec2 uv = mix(vec2(uCrop), vec2(1.0 - uCrop), vUv);
            uv.x += uDir * uShift * depth;
            gl_FragColor = texture2D(uTex, clamp(uv, 0.0, 1.0));
        }
    """

    class StereoVideoException(message: String, cause: Throwable? = null) : Exception(message, cause)

    private class MuxState {
        var trackIndex = -1
        var started = false
    }

    /**
     * Processes [source] into [output] (an H.264 MP4, no audio). Returns true when
     * at least one frame was encoded. Safe to call from a worker thread.
     */
    @WorkerThread
    fun process(source: File, output: File, parallaxFraction: Float = DEFAULT_PARALLAX): Boolean = try {
        processOrThrow(source, output, parallaxFraction)
        true
    } catch (e: Exception) {
        Log.w(TAG, "SBS video generation failed", e)
        runCatching { output.delete() }
        false
    }

    /** Same as [process] but throws a [StereoVideoException] with the failing stage for diagnostics. */
    @WorkerThread
    fun processOrThrow(source: File, output: File, parallaxFraction: Float = DEFAULT_PARALLAX) {
        if (!source.isFile || source.length() < 1024) throw StereoVideoException("clip missing or empty")
        val retriever = MediaMetadataRetriever()
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var egl: EglEnv? = null
        var first: Bitmap? = null
        var completed = false
        try {
            stage("read clip") {
                retriever.setDataSource(source.absolutePath)
            }
            val rotationMeta = runCatching {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            }.getOrDefault(0)
            val metaW = runCatching {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            }.getOrDefault(0)
            val metaH = runCatching {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            }.getOrDefault(0)
            val durationMs = runCatching {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            }.getOrNull()?.takeIf { it > 0 } ?: 1500L
            val rawFirst = stage("first frame") {
                retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: retriever.getFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.frameAtTime
                    ?: throw IllegalStateException("decoder returned no frame")
            }
            // Some devices return raw sensor frames, others already rotate them; avoid double rotation.
            val rotation = effectiveRotation(rawFirst, metaW, metaH, rotationMeta)
            first = rotateIfNeeded(rawFirst, rotation)
            if (first.width <= 0 || first.height <= 0) throw StereoVideoException("invalid frame size")

            val scale = min(1f, MAX_DIM.toFloat() / max(first.width, first.height))
            val viewW = align16((first.width * scale).roundToInt().coerceAtLeast(16))
            val viewH = align16((first.height * scale).roundToInt().coerceAtLeast(16))
            val outW = viewW * 2
            val outH = viewH
            val frac = parallaxFraction.coerceIn(MIN_PARALLAX, MAX_PARALLAX)

            val face = detectLargestFace(first)
            val cx = face?.let { ((it.left + it.right) / 2f) / first.width } ?: 0.5f
            val cy = face?.let { (it.bottom + it.height() * 1.2f) / first.height } ?: 0.5f
            val rx = face?.let { max(it.width() * 2.2f, first.width * 0.22f) / first.width } ?: 0.38f
            val ry = face?.let { max(it.height() * 3.2f, first.height * 0.30f) / first.height } ?: 0.48f

            val frameCount = ((durationMs * OUTPUT_FPS + 999) / 1000).toInt().coerceIn(1, MAX_FRAMES)

            val format = MediaFormat.createVideoFormat(MIME, outW, outH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_FRAME_RATE, OUTPUT_FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val enc = stage("encoder configure " + outW + "x" + outH) {
                MediaCodec.createEncoderByType(MIME).also {
                    encoder = it
                    it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
            }
            val inputSurface = stage("encoder input surface") { enc.createInputSurface() }
            stage("encoder start") { enc.start() }
            val mux = stage("muxer create") {
                MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            }
            val state = MuxState()
            egl = stage("egl setup") { EglEnv.create(inputSurface) }
            val program = stage("shader build") { buildProgram() }
            val textureId = stage("texture create") { createTexture() }
            // GLES requires direct, native-order buffers for vertex attributes.
            fun directFloats(vararg values: Float): FloatBuffer {
                val buffer = ByteBuffer.allocateDirect(values.size * 4)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer()
                buffer.put(values).position(0)
                return buffer
            }
            // Full-screen quad; v=0 is the bitmap's top row, so the image is upright.
            val positions = directFloats(
                -1f, -1f,
                1f, -1f,
                -1f, 1f,
                1f, 1f,
            )
            val uvs = directFloats(
                0f, 1f,
                1f, 1f,
                0f, 0f,
                1f, 0f,
            )
            val aPos = GLES20.glGetAttribLocation(program, "aPos")
            val aUv = GLES20.glGetAttribLocation(program, "aUv")
            val uTex = GLES20.glGetUniformLocation(program, "uTex")
            val uDir = GLES20.glGetUniformLocation(program, "uDir")
            val uShift = GLES20.glGetUniformLocation(program, "uShift")
            val uCrop = GLES20.glGetUniformLocation(program, "uCrop")
            val uCenter = GLES20.glGetUniformLocation(program, "uCenter")
            val uRadius = GLES20.glGetUniformLocation(program, "uRadius")
            if (aPos < 0 || aUv < 0) throw StereoVideoException("shader attribute missing")

            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glUseProgram(program)
            GLES20.glUniform1i(uTex, 0)
            GLES20.glUniform1f(uShift, frac)
            GLES20.glUniform1f(uCrop, frac + 0.002f)
            GLES20.glUniform2f(uCenter, cx, cy)
            GLES20.glUniform2f(uRadius, rx, ry)

            for (i in 0 until frameCount) {
                val timeUs = i * 1_000_000L / OUTPUT_FPS
                val frame = if (i == 0) {
                    first
                } else {
                    val raw = stage("frame " + i) {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                            ?: throw IllegalStateException("decoder returned null")
                    }
                    rotateIfNeeded(raw, rotation)
                }
                stage("render frame " + i) {
                    GLES20.glClearColor(0f, 0f, 0f, 1f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, frame, 0)
                    GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 8, positions)
                    GLES20.glEnableVertexAttribArray(aPos)
                    GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 8, uvs)
                    GLES20.glEnableVertexAttribArray(aUv)

                    GLES20.glViewport(0, 0, viewW, viewH)
                    GLES20.glUniform1f(uDir, -1f)
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                    GLES20.glViewport(viewW, 0, viewW, viewH)
                    GLES20.glUniform1f(uDir, 1f)
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    if (i == 0) {
                        val glError = GLES20.glGetError()
                        if (glError != GLES20.GL_NO_ERROR) {
                            throw IllegalStateException("GL error 0x" + Integer.toHexString(glError))
                        }
                    }
                    egl.setPresentationTime(timeUs * 1000L)
                    if (!egl.swapBuffers()) throw IllegalStateException("eglSwapBuffers failed")
                }
                stage("drain frame " + i) { drainEncoder(enc, mux, state, endOfStream = false) }
                if (i > 0 && frame !== first) frame.recycle()
            }
            stage("encoder finish") {
                enc.signalEndOfInputStream()
                val eos = drainEncoder(enc, mux, state, endOfStream = true)
                if (!state.started || !eos) throw IllegalStateException("encoder did not finish (started=" + state.started + ", eos=" + eos + ")")
                mux.stop()
            }
            completed = true
        } finally {
            runCatching { egl?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { muxer?.release() }
            runCatching { retriever.release() }
            runCatching { first?.recycle() }
            if (!completed) runCatching { output.delete() }
        }
    }

    /**
     * Long-video path: sequential MediaExtractor + MediaCodec decode (no per-frame
     * seeking), GPU SBS warp, hardware H.264 encode and compressed audio passthrough.
     */
    @WorkerThread
    fun processLongVideo(
        context: Context,
        uri: Uri,
        output: File,
        parallaxFraction: Float = DEFAULT_PARALLAX,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ) {
        val videoExtractor = MediaExtractor()
        var audioExtractor: MediaExtractor? = null
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var egl: EglEnv? = null
        var completed = false
        try {
            stage("open video") { videoExtractor.setDataSource(context, uri, null) }
            var videoTrack = -1
            var audioTrack = -1
            var videoFormat: MediaFormat? = null
            for (i in 0 until videoExtractor.trackCount) {
                val f = videoExtractor.getTrackFormat(i)
                val trackMime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (trackMime.startsWith("video/") && videoTrack < 0) {
                    videoTrack = i
                    videoFormat = f
                } else if (trackMime.startsWith("audio/") && audioTrack < 0) {
                    audioTrack = i
                }
            }
            val sourceFormat = videoFormat ?: throw StereoVideoException("no video track")
            val sourceMime = sourceFormat.getString(MediaFormat.KEY_MIME) ?: throw StereoVideoException("no video mime")
            val srcW = sourceFormat.getInteger(MediaFormat.KEY_WIDTH)
            val srcH = sourceFormat.getInteger(MediaFormat.KEY_HEIGHT)
            val rotation = runCatching { sourceFormat.getInteger("rotation-degrees") }.getOrDefault(0)
            val normRotation = ((rotation % 360) + 360) % 360
            val uprightW = if (normRotation == 90 || normRotation == 270) srcH else srcW
            val uprightH = if (normRotation == 90 || normRotation == 270) srcW else srcH
            val durationUs = runCatching { sourceFormat.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)

            val scale = min(1f, LONG_MAX_DIM.toFloat() / max(uprightW, uprightH))
            val viewW = align16((uprightW * scale).roundToInt().coerceAtLeast(16))
            val viewH = align16((uprightH * scale).roundToInt().coerceAtLeast(16))
            val outW = viewW * 2
            val outH = viewH
            val frac = parallaxFraction.coerceIn(MIN_PARALLAX, MAX_PARALLAX)

            val format = MediaFormat.createVideoFormat(MIME, outW, outH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, LONG_BIT_RATE)
                setInteger(MediaFormat.KEY_FRAME_RATE, LONG_FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val enc = stage("encoder configure " + outW + "x" + outH) {
                MediaCodec.createEncoderByType(MIME).also {
                    encoder = it
                    it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
            }
            val inputSurface = stage("encoder input surface") { enc.createInputSurface() }
            stage("encoder start") { enc.start() }
            val mux = stage("muxer create") {
                MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            }
            val state = MuxState()
            var audioMuxTrack = -1
            if (audioTrack >= 0) {
                runCatching {
                    val ae = MediaExtractor()
                    audioExtractor = ae
                    ae.setDataSource(context, uri, null)
                    ae.selectTrack(audioTrack)
                    audioMuxTrack = mux.addTrack(ae.getTrackFormat(audioTrack))
                }.onFailure { Log.w(TAG, "audio track unavailable", it) }
            }
            egl = stage("egl setup") { EglEnv.create(inputSurface) }
            val program = stage("shader build") { buildProgram() }
            val textureId = stage("texture create") { createTexture() }
            fun directFloats(vararg values: Float): FloatBuffer {
                val buffer = ByteBuffer.allocateDirect(values.size * 4)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer()
                buffer.put(values).position(0)
                return buffer
            }
            val positions = directFloats(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
            val uvs = directFloats(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)
            val aPos = GLES20.glGetAttribLocation(program, "aPos")
            val aUv = GLES20.glGetAttribLocation(program, "aUv")
            val uTex = GLES20.glGetUniformLocation(program, "uTex")
            val uDir = GLES20.glGetUniformLocation(program, "uDir")
            val uShift = GLES20.glGetUniformLocation(program, "uShift")
            val uCrop = GLES20.glGetUniformLocation(program, "uCrop")
            val uCenter = GLES20.glGetUniformLocation(program, "uCenter")
            val uRadius = GLES20.glGetUniformLocation(program, "uRadius")
            if (aPos < 0 || aUv < 0) throw StereoVideoException("shader attribute missing")

            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glUseProgram(program)
            GLES20.glUniform1i(uTex, 0)
            GLES20.glUniform1f(uShift, frac)
            GLES20.glUniform1f(uCrop, frac + 0.002f)

            val dec = stage("decoder configure") {
                MediaCodec.createDecoderByType(sourceMime).also {
                    decoder = it
                    it.configure(sourceFormat, null, null, 0)
                    it.start()
                }
            }
            videoExtractor.selectTrack(videoTrack)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var firstFrame = true
            var lastRenderedPts = -1L
            val minIntervalUs = 1_000_000L / LONG_FPS
            while (!outputDone) {
                if (isCancelled()) throw StereoVideoException("cancelled")
                if (!inputDone) {
                    val inIndex = dec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buf = dec.getInputBuffer(inIndex)
                        if (buf == null) {
                            dec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            buf.clear()
                            val sampleSize = videoExtractor.readSampleData(buf, 0)
                            if (sampleSize < 0) {
                                dec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(inIndex, 0, sampleSize, videoExtractor.sampleTime, 0)
                                videoExtractor.advance()
                            }
                        }
                    }
                }
                val outIndex = dec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                    outIndex >= 0 -> {
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val hasFrame = info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                        if (hasFrame) {
                            val pts = info.presentationTimeUs
                            val shouldRender = firstFrame || (pts > lastRenderedPts && pts - lastRenderedPts >= minIntervalUs)
                            if (shouldRender) {
                                val image = dec.getOutputImage(outIndex)
                                if (image == null) {
                                    dec.releaseOutputBuffer(outIndex, false)
                                    throw StereoVideoException("decoder returned no image")
                                }
                                val raw = yuvToBitmap(image)
                                image.close()
                                val bitmap = rotateIfNeeded(raw, normRotation)
                                if (firstFrame) {
                                    val face = detectLargestFace(bitmap)
                                    val cx = face?.let { ((it.left + it.right) / 2f) / bitmap.width } ?: 0.5f
                                    val cy = face?.let { (it.bottom + it.height() * 1.2f) / bitmap.height } ?: 0.5f
                                    val rx = face?.let { max(it.width() * 2.2f, bitmap.width * 0.22f) / bitmap.width } ?: 0.38f
                                    val ry = face?.let { max(it.height() * 3.2f, bitmap.height * 0.30f) / bitmap.height } ?: 0.48f
                                    GLES20.glUniform2f(uCenter, cx, cy)
                                    GLES20.glUniform2f(uRadius, rx, ry)
                                    firstFrame = false
                                }
                                stage("render frame") {
                                    GLES20.glClearColor(0f, 0f, 0f, 1f)
                                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
                                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
                                    GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 8, positions)
                                    GLES20.glEnableVertexAttribArray(aPos)
                                    GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 8, uvs)
                                    GLES20.glEnableVertexAttribArray(aUv)
                                    GLES20.glViewport(0, 0, viewW, viewH)
                                    GLES20.glUniform1f(uDir, -1f)
                                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                                    GLES20.glViewport(viewW, 0, viewW, viewH)
                                    GLES20.glUniform1f(uDir, 1f)
                                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                                    val glError = GLES20.glGetError()
                                    if (glError != GLES20.GL_NO_ERROR) throw IllegalStateException("GL error 0x" + Integer.toHexString(glError))
                                    egl.setPresentationTime(pts * 1000L)
                                    if (!egl.swapBuffers()) throw IllegalStateException("eglSwapBuffers failed")
                                }
                                drainEncoder(enc, mux, state, endOfStream = false)
                                lastRenderedPts = pts
                                if (durationUs > 0) onProgress((pts.toFloat() / durationUs).coerceIn(0f, 1f))
                                bitmap.recycle()
                            }
                        }
                        dec.releaseOutputBuffer(outIndex, false)
                        if (eos) outputDone = true
                    }
                }
            }
            if (firstFrame) throw StereoVideoException("decoder produced no frames")
            stage("encoder finish") {
                enc.signalEndOfInputStream()
                val eos = drainEncoder(enc, mux, state, endOfStream = true)
                if (!state.started || !eos) {
                    throw IllegalStateException("encoder did not finish (started=" + state.started + ", eos=" + eos + ")")
                }
            }
            if (audioExtractor != null && audioMuxTrack >= 0 && state.started) {
                try {
                    val ae = audioExtractor!!
                    val buf = ByteBuffer.allocate(256 * 1024)
                    val bi = MediaCodec.BufferInfo()
                    while (true) {
                        if (isCancelled()) throw StereoVideoException("cancelled")
                        buf.clear()
                        val size = ae.readSampleData(buf, 0)
                        if (size < 0) break
                        bi.offset = 0
                        bi.size = size
                        bi.presentationTimeUs = ae.sampleTime
                        bi.flags = 0
                        mux.writeSampleData(audioMuxTrack, buf, bi)
                        ae.advance()
                    }
                } catch (e: StereoVideoException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "audio copy failed", e)
                }
            }
            stage("muxer finish") { mux.stop() }
            onProgress(1f)
            completed = true
        } finally {
            runCatching { egl?.release() }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor?.release() }
            if (!completed) runCatching { output.delete() }
        }
    }

    private fun yuvToBitmap(image: Image): Bitmap {
        val crop = image.cropRect
        val left = crop.left
        val top = crop.top
        val w = crop.width()
        val h = crop.height()
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val yRow = yPlane.rowStride
        val uRow = uPlane.rowStride
        val vRow = vPlane.rowStride
        val yPix = yPlane.pixelStride
        val uPix = uPlane.pixelStride
        val vPix = vPlane.pixelStride
        val pixels = IntArray(w * h)
        var idx = 0
        for (row in 0 until h) {
            var yPos = (top + row) * yRow + left * yPix
            val uvRow = (top + row) / 2
            var uPos = uvRow * uRow + (left / 2) * uPix
            var vPos = uvRow * vRow + (left / 2) * vPix
            for (col in 0 until w) {
                val y = yBuf.get(yPos).toInt() and 0xFF
                val u = (uBuf.get(uPos).toInt() and 0xFF) - 128
                val v = (vBuf.get(vPos).toInt() and 0xFF) - 128
                var r = y + ((1436 * v) shr 10)
                var g = y - ((352 * u + 731 * v) shr 10)
                var b = y + ((1815 * u) shr 10)
                if (r < 0) r = 0 else if (r > 255) r = 255
                if (g < 0) g = 0 else if (g > 255) g = 255
                if (b < 0) b = 0 else if (b > 255) b = 255
                pixels[idx++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                yPos += yPix
                if ((col and 1) == 1) {
                    uPos += uPix
                    vPos += vPix
                }
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private inline fun <T> stage(name: String, block: () -> T): T = try {
        block()
    } catch (e: StereoVideoException) {
        throw e
    } catch (e: Exception) {
        throw StereoVideoException(name + ": " + (e.message ?: e.javaClass.simpleName), e)
    }

    private fun effectiveRotation(frame: Bitmap, metaW: Int, metaH: Int, metadataRotation: Int): Int {
        val norm = ((metadataRotation % 360) + 360) % 360
        if (norm == 0) return 0
        if (norm == 180) return 180
        // For 90/270, metadata width/height describe the encoded (raw) frame.
        if (metaW > 0 && metaH > 0 && metaW != metaH) {
            if (frame.width == metaW && frame.height == metaH) return norm
            if (frame.width == metaH && frame.height == metaW) return 0
        }
        // Fallback: portrait recordings are raw landscape; an upright frame is already rotated.
        return if (frame.width > frame.height) norm else 0
    }

    /** Hardware encoders generally require 16-pixel alignment. */
    private fun align16(value: Int): Int = (((value + 8) / 16) * 16).coerceAtLeast(16)

    private fun rotateIfNeeded(bitmap: Bitmap, rotation: Int): Bitmap {
        val normalized = ((rotation % 360) + 360) % 360
        if (normalized == 0) return bitmap
        val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    private fun detectLargestFace(bitmap: Bitmap): Rect? {
        val detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
                .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                .build(),
        )
        return try {
            val faces = Tasks.await(detector.process(InputImage.fromBitmap(bitmap, 0)))
            faces.maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height() }?.boundingBox
        } catch (e: Exception) {
            null
        } finally {
            runCatching { detector.close() }
        }
    }

    private fun buildProgram(): Int {
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw IllegalStateException("GL program link failed: $log")
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("GL shader compile failed: $log")
        }
        return shader
    }

    private fun createTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val id = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return id
    }

    private fun drainEncoder(encoder: MediaCodec, muxer: MediaMuxer, state: MuxState, endOfStream: Boolean): Boolean {
        val info = MediaCodec.BufferInfo()
        val deadline = System.currentTimeMillis() + 10_000L
        while (true) {
            val timeout = if (endOfStream) 10_000L else 0L
            val index = encoder.dequeueOutputBuffer(info, timeout)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) return false
                    if (System.currentTimeMillis() > deadline) return false
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!state.started) {
                        state.trackIndex = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        state.started = true
                    }
                }
                index >= 0 -> {
                    val buffer: ByteBuffer? = encoder.getOutputBuffer(index)
                    if (buffer != null) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && state.started) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            muxer.writeSampleData(state.trackIndex, buffer, info)
                        }
                    }
                    encoder.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                }
            }
        }
    }

    private class EglEnv(
        private val display: EGLDisplay,
        private val context: EGLContext,
        private val surface: EGLSurface,
    ) {
        fun setPresentationTime(nanos: Long) {
            EGLExt.eglPresentationTimeANDROID(display, surface, nanos)
        }

        fun swapBuffers(): Boolean = EGL14.eglSwapBuffers(display, surface)

        fun release() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(display)
        }

        companion object {
            fun create(windowSurface: android.view.Surface): EglEnv {
                val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                if (display == EGL14.EGL_NO_DISPLAY) throw IllegalStateException("no EGL display")
                val version = IntArray(2)
                if (!EGL14.eglInitialize(display, version, 0, version, 1)) throw IllegalStateException("eglInitialize failed")
                // Prefer a recordable config (required by some GPU/encoder pairs), fall back without it.
                val recordable = 0x3142 // EGL_RECORDABLE_ANDROID
                val configs = arrayOfNulls<EGLConfig>(1)
                val count = IntArray(1)
                fun choose(withRecordable: Boolean): Boolean {
                    val attribs = intArrayOf(
                        EGL14.EGL_RED_SIZE, 8,
                        EGL14.EGL_GREEN_SIZE, 8,
                        EGL14.EGL_BLUE_SIZE, 8,
                        EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                        EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                        *if (withRecordable) intArrayOf(recordable, 1) else intArrayOf(),
                        EGL14.EGL_NONE,
                    )
                    return EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0
                }
                if (!choose(true) && !choose(false)) throw IllegalStateException("no EGL config")
                val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
                val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
                if (context == EGL14.EGL_NO_CONTEXT) throw IllegalStateException("eglCreateContext failed")
                val surface = EGL14.eglCreateWindowSurface(display, configs[0], windowSurface, intArrayOf(EGL14.EGL_NONE), 0)
                if (surface == EGL14.EGL_NO_SURFACE) throw IllegalStateException("eglCreateWindowSurface failed")
                if (!EGL14.eglMakeCurrent(display, surface, surface, context)) throw IllegalStateException("eglMakeCurrent failed")
                return EglEnv(display, context, surface)
            }
        }
    }
}