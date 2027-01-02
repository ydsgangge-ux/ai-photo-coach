package com.customcamera.app.gallery

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.view.SurfaceHolder
import android.view.SurfaceView

/**
 * Minimal MediaPlayer-backed surface with frame-accurate seeking (SEEK_CLOSEST,
 * API 26+). Seeks requested while another seek is decoding are coalesced so the
 * picture always catches up to the latest playhead position instead of lagging.
 */
class FrameVideoView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {

    var onPrepared: (() -> Unit)? = null
    var onCompletion: (() -> Unit)? = null
    var onError: ((Int, Int) -> Boolean)? = null
    var onSeekComplete: ((Int) -> Unit)? = null

    private var player: MediaPlayer? = null
    private var prepared = false
    private var surfaceReady = false
    private var videoUri: Uri? = null
    private var playWhenReady = false
    private var pendingSeekMs: Int? = null
    private var pendingSeekAccurate = true
    private var seekInProgress = false
    private var positionMs = 0
    private var durationMs = 0

    init {
        holder.addCallback(this)
    }

    fun setVideoURI(uri: Uri) {
        videoUri = uri
        playWhenReady = true
        pendingSeekMs = null
        positionMs = 0
        if (surfaceReady) openPlayer(uri)
    }

    fun start() {
        playWhenReady = true
        if (!prepared) return
        val mp = player ?: return
        runCatching { mp.start() }
    }

    fun pause() {
        playWhenReady = false
        if (!prepared) return
        val mp = player ?: return
        runCatching { if (mp.isPlaying) mp.pause() }
    }

    val isPlaying: Boolean
        get() {
            if (!prepared) return false
            val mp = player ?: return false
            return runCatching { mp.isPlaying }.getOrDefault(false)
        }

    val currentPosition: Int
        get() {
            val mp = player
            if (prepared && mp != null && !seekInProgress) {
                runCatching { mp.currentPosition }.getOrNull()?.let { positionMs = it }
            }
            return positionMs
        }

    val duration: Int
        get() = if (prepared) durationMs else 0

    /**
     * Seek to [msec]. With [accurate] true MediaPlayer decodes to the closest frame
     * (SEEK_CLOSEST); false uses the faster sync-frame seek.
     */
    fun seekTo(msec: Int, accurate: Boolean = true) {
        val clamped = if (durationMs > 0) msec.coerceIn(0, durationMs) else msec.coerceAtLeast(0)
        positionMs = clamped
        pendingSeekMs = clamped
        pendingSeekAccurate = accurate
        if (prepared) issuePendingSeek()
    }

    private fun issuePendingSeek() {
        if (seekInProgress || !prepared) return
        val mp = player ?: return
        val target = pendingSeekMs ?: return
        pendingSeekMs = null
        seekInProgress = true
        val mode = if (pendingSeekAccurate) MediaPlayer.SEEK_CLOSEST else MediaPlayer.SEEK_PREVIOUS_SYNC
        runCatching { mp.seekTo(target.toLong(), mode) }.onFailure { seekInProgress = false }
    }

    private fun openPlayer(uri: Uri) {
        releasePlayer()
        val mp = MediaPlayer()
        player = mp
        prepared = false
        seekInProgress = false
        positionMs = 0
        durationMs = 0
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            mp.setDataSource(context, uri)
            mp.setSurface(holder.surface)
            mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            mp.setOnPreparedListener { onPlayerPrepared(it) }
            mp.setOnCompletionListener {
                if (player !== it) return@setOnCompletionListener
                playWhenReady = false
                positionMs = durationMs
                onCompletion?.invoke()
            }
            mp.setOnSeekCompleteListener {
                if (player !== it) return@setOnSeekCompleteListener
                seekInProgress = false
                if (pendingSeekMs != null) {
                    issuePendingSeek()
                } else {
                    runCatching { it.currentPosition }.getOrNull()?.let { actual -> positionMs = actual }
                    onSeekComplete?.invoke(positionMs)
                }
            }
            mp.setOnErrorListener { _, what, extra ->
                if (player !== null) {
                    playWhenReady = false
                    onError?.invoke(what, extra) ?: true
                } else {
                    true
                }
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            player = null
            runCatching { mp.release() }
            prepared = false
            playWhenReady = false
            onError?.invoke(0, 0)
        }
    }

    private fun onPlayerPrepared(mp: MediaPlayer) {
        if (player !== mp) return
        prepared = true
        durationMs = runCatching { mp.duration }.getOrDefault(0).coerceAtLeast(0)
        if (pendingSeekMs != null) issuePendingSeek()
        if (playWhenReady) runCatching { mp.start() }
        onPrepared?.invoke()
    }

    fun stopPlayback() {
        playWhenReady = false
        videoUri = null
        pendingSeekMs = null
        prepared = false
        positionMs = 0
        durationMs = 0
        releasePlayer()
    }

    private fun releasePlayer() {
        val mp = player ?: return
        player = null
        prepared = false
        seekInProgress = false
        runCatching {
            mp.setOnPreparedListener(null)
            mp.setOnCompletionListener(null)
            mp.setOnSeekCompleteListener(null)
            mp.setOnErrorListener(null)
        }
        runCatching { if (mp.isPlaying) mp.stop() }
        runCatching { mp.release() }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        videoUri?.let { if (player == null) openPlayer(it) }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        releasePlayer()
    }

    override fun onDetachedFromWindow() {
        releasePlayer()
        super.onDetachedFromWindow()
    }
}
