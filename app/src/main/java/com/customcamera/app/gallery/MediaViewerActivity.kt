package com.customcamera.app.gallery

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.customcamera.app.R
import com.customcamera.app.coach.stereo.StereoExportService
import com.customcamera.app.coach.stereo.StereoVideoProcessor
import com.customcamera.app.core.ExposureMath
import com.customcamera.app.core.TimeFormat
import com.customcamera.app.databinding.ActivityViewerBinding
import com.customcamera.app.databinding.ItemViewerPageBinding
import com.customcamera.app.util.BitmapDecoding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Full-screen swipeable viewer for the app's captures, with share, edit,
 * details and delete. Launch with the item's content Uri as intent data.
 */
class MediaViewerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityViewerBinding
    private val repository by lazy { MediaRepository.get(this) }
    private val items = mutableListOf<MediaItem>()
    private lateinit var adapter: PageAdapter
    private var chromeVisible = true
    private var stereoMotionBusy = false
    private var pendingVideoExport: MediaItem? = null
    private var bottomInsetPx = 0

    private val notificationPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingVideoExport?.let { startVideoExport(it) }
        pendingVideoExport = null
    }

    /** In-app crop & rotate: on success, reload and show the new copy. */
    private val editorLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val saved = result.data?.data
        if (result.resultCode == RESULT_OK && saved != null) {
            Toast.makeText(this, R.string.editor_saved, Toast.LENGTH_SHORT).show()
            load(saved)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            bottomInsetPx = bars.bottom
            binding.toolbar.updatePadding(top = bars.top, left = bars.left, right = bars.right)
            binding.bottomBar.updatePadding(bottom = bars.bottom + BOTTOM_PAD_PX, left = bars.left, right = bars.right)
            if (::adapter.isInitialized) adapter.setBottomInset(bars.bottom)
            insets
        }

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.action_gallery -> {
                    startActivity(Intent(this, GalleryActivity::class.java))
                    true
                }
                R.id.action_stereo -> {
                    current()?.let(::openStereo)
                    true
                }
                else -> false
            }
        }
        adapter = PageAdapter()
        adapter.setBottomInset(bottomInsetPx)
        binding.pager.adapter = adapter
        binding.pager.offscreenPageLimit = 1
        binding.pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updateTitle()
                adapter.stopVideos()
            }
        })
        binding.shareButton.setOnClickListener { current()?.let(::share) }
        binding.cropButton.setOnClickListener {
            current()?.takeUnless { it.isVideo }?.let { editorLauncher.launch(PhotoEditorActivity.intent(this, it.uri)) }
        }
        binding.editButton.setOnClickListener { current()?.let(::edit) }
        binding.infoButton.setOnClickListener { current()?.let(::showDetails) }
        binding.deleteButton.setOnClickListener { current()?.let(::confirmDelete) }

        load(intent.data)
    }

    override fun onPause() {
        adapter.stopVideos()
        super.onPause()
    }

    /**
     * Static photos open the SBS viewer; motion photos are turned into an animated
     * 3D SBS motion photo on the GPU and saved beside the original.
     */
    private fun openStereo(item: MediaItem) {
        if (item.isVideo) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                pendingVideoExport = item
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                startVideoExport(item)
            }
            return
        }
        if (stereoMotionBusy) return
        lifecycleScope.launch {
            val motion = withContext(Dispatchers.IO) { MotionPhoto.isMotionPhoto(contentResolver, item.uri) }
            if (!motion) {
                startActivity(StereoViewerActivity.intent(this@MediaViewerActivity, item.uri))
                return@launch
            }
            stereoMotionBusy = true
            Toast.makeText(this@MediaViewerActivity, R.string.stereo_motion_working, Toast.LENGTH_SHORT).show()
            var failure: String? = null
            val saved = withContext(Dispatchers.IO) {
                val source = MotionPhoto.extractVideo(contentResolver, item.uri, cacheDir)
                if (source == null) {
                    failure = "clip extraction failed"
                    return@withContext null
                }
                val out = File(cacheDir, "sbs_motion_" + System.currentTimeMillis() + ".mp4")
                try {
                    StereoVideoProcessor.processOrThrow(source, out)
                    MotionPhoto.combine(contentResolver, null, out, stereo = true)
                } catch (e: Exception) {
                    failure = e.message ?: e.javaClass.simpleName
                    null
                } finally {
                    source.delete()
                    out.delete()
                }
            }
            stereoMotionBusy = false
            if (saved != null) {
                Toast.makeText(this@MediaViewerActivity, R.string.stereo_motion_saved, Toast.LENGTH_SHORT).show()
                load(saved)
            } else {
                val detail = failure ?: ""
                Toast.makeText(
                    this@MediaViewerActivity,
                    getString(R.string.stereo_motion_failed_detail, detail),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    /** (Re)loads the album and shows [start] (or the newest item if it is not found). */
    private fun load(start: android.net.Uri?) {
        lifecycleScope.launch {
            val loaded = repository.loadAll()
            val previous = items.size
            items.clear()
            if (previous > 0) adapter.notifyItemRangeRemoved(0, previous)
            items += loaded
            adapter.notifyItemRangeInserted(0, loaded.size)
            val index = items.indexOfFirst { it.uri == start }.coerceAtLeast(0)
            binding.pager.setCurrentItem(index, false)
            updateEmptyState()
            updateTitle()
        }
    }

    private fun current(): MediaItem? = items.getOrNull(binding.pager.currentItem)

    private fun startVideoExport(item: MediaItem) {
        StereoExportService.start(this, item.uri)
        Toast.makeText(this, R.string.stereo_video_started, Toast.LENGTH_SHORT).show()
    }

    private fun updateTitle() {
        val item = current()
        binding.toolbar.title = item?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it.dateTaken)) }
        binding.toolbar.subtitle = item?.let { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it.dateTaken)) }
        binding.editButton.isVisible = item?.isVideo == false
        binding.cropButton.isVisible = item?.isVideo == false
        binding.toolbar.menu.findItem(R.id.action_stereo)?.isVisible = item != null
    }

    private fun updateEmptyState() {
        val empty = items.isEmpty()
        binding.emptyState.isVisible = empty
        refreshBottomBar()
    }

    /** The action bar steps aside while a video's own timeline controls are showing. */
    private fun refreshBottomBar() {
        val videoActive = ::adapter.isInitialized && adapter.hasActiveVideo()
        val show = items.isNotEmpty() && chromeVisible && !videoActive
        binding.bottomBar.isVisible = show
        if (show) binding.bottomBar.alpha = 1f
    }

    private fun toggleChrome() {
        chromeVisible = !chromeVisible
        val alpha = if (chromeVisible) 1f else 0f
        binding.toolbar.animate().alpha(alpha).setDuration(150).withEndAction { binding.toolbar.isVisible = chromeVisible }.start()
        if (chromeVisible) binding.toolbar.isVisible = true
        refreshBottomBar()
        WindowInsetsControllerCompat(window, binding.root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (chromeVisible) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun share(item: MediaItem) {
        val send = Intent(Intent.ACTION_SEND)
            .setType(item.mimeType.ifEmpty { if (item.isVideo) "video/*" else "image/*" })
            .putExtra(Intent.EXTRA_STREAM, item.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, null))
    }

    private fun edit(item: MediaItem) {
        val intent = Intent(Intent.ACTION_EDIT)
            .setDataAndType(item.uri, item.mimeType.ifEmpty { "image/*" })
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(intent, null))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_app_for_action, Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmDelete(item: MediaItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_title)
            .setMessage(R.string.delete_body)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete_confirm) { _, _ ->
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { repository.delete(item) }
                    if (ok) {
                        val index = items.indexOf(item)
                        if (index >= 0) {
                            items.removeAt(index)
                            adapter.notifyItemRemoved(index)
                        }
                        Toast.makeText(this@MediaViewerActivity, R.string.deleted, Toast.LENGTH_SHORT).show()
                        updateEmptyState()
                        updateTitle()
                    } else {
                        Toast.makeText(this@MediaViewerActivity, R.string.delete_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun showDetails(item: MediaItem) {
        lifecycleScope.launch {
            val rows = mutableListOf<Pair<Int, String>>()
            rows += R.string.details_name to item.displayName
            rows += R.string.details_date to DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.MEDIUM).format(Date(item.dateTaken))
            if (item.width > 0 && item.height > 0) rows += R.string.details_resolution to "${item.width} × ${item.height}"
            rows += R.string.details_size to TimeFormat.fileSize(item.sizeBytes)
            if (item.isVideo) rows += R.string.details_duration to TimeFormat.videoBadge(item.durationMs)
            if (!item.isVideo) rows += withContext(Dispatchers.IO) { exifRows(item) }
            val message = rows.joinToString("\n") { (label, value) -> "${getString(label)}: $value" }
            MaterialAlertDialogBuilder(this@MediaViewerActivity)
                .setTitle(R.string.viewer_info)
                .setMessage(message)
                .setPositiveButton(R.string.close, null)
                .show()
        }
    }

    // The stream is closed by `?.use {}`; lint's Recycle check misreads the safe call.
    @SuppressLint("Recycle")
    private fun exifRows(item: MediaItem): List<Pair<Int, String>> = runCatching {
        contentResolver.openInputStream(item.uri)?.use { stream ->
            val exif = ExifInterface(stream)
            buildList {
                val model = listOfNotNull(exif.getAttribute(ExifInterface.TAG_MAKE), exif.getAttribute(ExifInterface.TAG_MODEL)).joinToString(" ")
                if (model.isNotBlank()) add(R.string.details_camera to model)
                val parts = mutableListOf<String>()
                exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let {
                    parts += ExposureMath.formatShutter((it * 1_000_000_000).toLong())
                }
                exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.toDoubleOrNull()?.let { parts += "f/$it" }
                exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0).takeIf { it > 0 }?.let { parts += "ISO $it" }
                exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { parts += "${"%.1f".format(it)}mm" }
                if (parts.isNotEmpty()) add(R.string.details_exposure to parts.joinToString(" · "))
                exif.latLong?.let { add(R.string.details_location to "%.5f, %.5f".format(it[0], it[1])) }
            }
        }
    }.getOrNull().orEmpty()

    private inner class PageAdapter : RecyclerView.Adapter<PageAdapter.Holder>() {

        private val bound = mutableSetOf<Holder>()
        private var bottomInsetPx = 0
        private val controlsPadPx get() = (12 * resources.displayMetrics.density).roundToInt()

        inner class Holder(val binding: ItemViewerPageBinding) : RecyclerView.ViewHolder(binding.root) {
            var job: Job? = null
            var motionJob: Job? = null
            var motionFile: File? = null
            var videoView: FrameVideoView? = null
            var isVideoItem = false
            var filmstripJob: Job? = null
            var progressRunnable: Runnable? = null
            var wasPlayingBeforeScrub = false
            var lastScrubSeekAt = 0L
            var fallbackDurationMs = 0L
            var fps = DEFAULT_FPS
            var frameCount = 0
        }

        fun setBottomInset(px: Int) {
            bottomInsetPx = px
            bound.forEach { it.binding.videoControls.updatePadding(bottom = px + controlsPadPx) }
        }

        fun hasActiveVideo(): Boolean = bound.any { it.videoView != null }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemViewerPageBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            val b = holder.binding
            bound += holder
            holder.job?.cancel()
            holder.motionJob?.cancel()
            resetVideo(holder)
            b.videoControls.updatePadding(bottom = bottomInsetPx + controlsPadPx)
            b.image.isVisible = true
            b.image.setImageDrawable(null)
            b.image.onSingleTap = { toggleChrome() }
            b.image.onLongPress = { playMotionPhoto(holder, item) }
            b.playButton.isVisible = item.isVideo
            b.image.contentDescription = item.displayName
            b.playButton.setOnClickListener { play(holder, item) }
            holder.isVideoItem = item.isVideo
            val maxPx = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
            holder.job = lifecycleScope.launch {
                val bitmap = if (item.isVideo) {
                    repository.thumbnail(item, maxPx / 2)
                } else {
                    withContext(Dispatchers.IO) { BitmapDecoding.decode(contentResolver, item.uri, maxPx) }
                }
                b.image.setImageBitmap(bitmap)
            }
        }

        /** Fresh player surface per playback avoids stale MediaPlayer state on repeated plays. */
        private fun attachVideoView(holder: Holder): FrameVideoView {
            val b = holder.binding
            val vv = FrameVideoView(this@MediaViewerActivity)
            // Overlay the video exactly on the still image's displayed rect so the
            // picture does not jump or shrink when playback starts.
            val d = b.image.drawable
            val lp = if (d != null && d.intrinsicWidth > 0 && d.intrinsicHeight > 0 && b.image.width > 0 && b.image.height > 0) {
                val rect = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
                b.image.imageMatrix.mapRect(rect)
                FrameLayout.LayoutParams(
                    rect.width().roundToInt().coerceAtLeast(1),
                    rect.height().roundToInt().coerceAtLeast(1),
                ).apply {
                    leftMargin = rect.left.roundToInt()
                    topMargin = rect.top.roundToInt()
                }
            } else {
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER,
                )
            }
            b.videoHost.addView(vv, lp)
            holder.videoView = vv
            b.playButton.isVisible = false
            b.videoControls.isVisible = true
            b.videoControls.updatePadding(bottom = bottomInsetPx + controlsPadPx)
            b.videoPlayPause.setIconResource(R.drawable.ic_pause)
            b.videoPlayPause.contentDescription = getString(R.string.viewer_pause)
            b.videoPosition.text = TimeFormat.frameTimecode(0L, DEFAULT_FPS)
            b.videoDuration.text = TimeFormat.videoBadge(0L)
            b.videoFrameCounter.text = getString(R.string.viewer_frame_counter, 1, 1)
            b.videoScrubber.setProgress(0f)
            refreshBottomBar()
            vv.onCompletion = { resetVideo(holder) }
            vv.onError = { _, _ ->
                resetVideo(holder)
                Toast.makeText(this@MediaViewerActivity, R.string.motion_play_failed, Toast.LENGTH_SHORT).show()
                true
            }
            return vv
        }

        private fun play(holder: Holder, item: MediaItem) {
            resetVideo(holder)
            val vv = attachVideoView(holder)
            setupPlayback(holder, vv, item.uri, item.durationMs)
        }

        /** Long-pressing a motion photo plays its embedded clip once, then returns to the still. */
        private fun playMotionPhoto(holder: Holder, item: MediaItem) {
            if (item.isVideo) return
            if (holder.videoView != null) {
                resetVideo(holder)
                return
            }
            holder.motionJob?.cancel()
            holder.motionJob = lifecycleScope.launch {
                val file = withContext(Dispatchers.IO) { MotionPhoto.extractVideo(contentResolver, item.uri, cacheDir) }
                    ?: return@launch
                holder.motionFile = file
                val vv = attachVideoView(holder)
                // MediaPlayer cannot open app-private cache paths directly; serve via FileProvider.
                val videoUri = FileProvider.getUriForFile(
                    this@MediaViewerActivity,
                    packageName + ".fileprovider",
                    file,
                )
                setupPlayback(holder, vv, videoUri, 0L)
            }
        }

        private fun setupPlayback(holder: Holder, vv: FrameVideoView, uri: Uri, fallbackDurationMs: Long) {
            val b = holder.binding
            holder.fallbackDurationMs = fallbackDurationMs
            holder.fps = DEFAULT_FPS
            holder.frameCount = 0
            b.videoDuration.text = TimeFormat.videoBadge(fallbackDurationMs)
            updatePositionUi(holder, 0L)
            updateZoomLabel(holder)
            bindScrubber(holder, vv)
            b.videoPlayPause.setOnClickListener { togglePlayback(holder) }
            b.videoPrevFrame.setOnClickListener { stepFrame(holder, -1) }
            b.videoNextFrame.setOnClickListener { stepFrame(holder, 1) }
            b.zoomOutButton.setOnClickListener { b.videoScrubber.zoomOut() }
            b.zoomResetButton.setOnClickListener { b.videoScrubber.resetZoom() }
            b.zoomInButton.setOnClickListener { b.videoScrubber.zoomIn() }
            b.videoScrubber.onZoomChanged = { updateZoomLabel(holder) }
            vv.onPrepared = {
                val duration = vv.duration.takeIf { it > 0 }?.toLong() ?: fallbackDurationMs
                val startPosition = vv.currentPosition.toLong().coerceIn(0L, duration.coerceAtLeast(0L))
                b.videoDuration.text = TimeFormat.videoBadge(duration)
                b.videoScrubber.setProgress(if (duration > 0) startPosition.toFloat() / duration.toFloat() else 0f)
                updatePositionUi(holder, startPosition)
                updatePlayPause(holder, true)
                startProgressTicker(holder)
                vv.start()
            }
            vv.onSeekComplete = { position ->
                if (holder.videoView === vv && !b.videoScrubber.isDragging) {
                    val duration = videoDurationMs(holder)
                    if (duration > 0) b.videoScrubber.setProgress(position.toFloat() / duration.toFloat())
                    updatePositionUi(holder, position.toLong())
                }
            }
            vv.setVideoURI(uri)
            startFilmstrip(holder, uri, fallbackDurationMs)
        }

        private fun bindScrubber(holder: Holder, vv: FrameVideoView) {
            val b = holder.binding
            b.videoScrubber.onScrubStart = {
                holder.wasPlayingBeforeScrub = vv.isPlaying
                if (vv.isPlaying) vv.pause()
                updatePlayPause(holder, false)
                stopProgressTicker(holder)
            }
            b.videoScrubber.onScrub = { fraction ->
                val duration = videoDurationMs(holder)
                val position = scrubPosition(fraction, duration)
                updatePositionUi(holder, position.toLong())
                val now = SystemClock.uptimeMillis()
                if (now - holder.lastScrubSeekAt >= SCRUB_SEEK_INTERVAL_MS) {
                    holder.lastScrubSeekAt = now
                    vv.seekTo(position, accurate = true)
                }
            }
            b.videoScrubber.onScrubEnd = { fraction ->
                val duration = videoDurationMs(holder)
                val position = scrubPosition(fraction, duration)
                vv.seekTo(position, accurate = true)
                updatePositionUi(holder, position.toLong())
                if (holder.wasPlayingBeforeScrub) {
                    vv.start()
                    updatePlayPause(holder, true)
                    startProgressTicker(holder, SCRUB_SETTLE_MS)
                } else {
                    updatePlayPause(holder, false)
                }
                holder.wasPlayingBeforeScrub = false
            }
        }

        private fun scrubPosition(fraction: Float, durationMs: Long): Int {
            val max = durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (max <= 0) return 0
            return (fraction.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
        }

        private fun stepFrame(holder: Holder, delta: Int) {
            val vv = holder.videoView ?: return
            val b = holder.binding
            if (vv.isPlaying) {
                vv.pause()
                updatePlayPause(holder, false)
                stopProgressTicker(holder)
            }
            val duration = videoDurationMs(holder)
            val fps = holder.fps.takeIf { it > 0.0 } ?: DEFAULT_FPS
            val total = totalFrames(holder, duration)
            if (duration <= 0 || total <= 0) return
            val current = TimeFormat.frameIndex(vv.currentPosition.toLong(), fps).coerceIn(0, total - 1)
            val target = (current + delta).coerceIn(0, total - 1)
            val targetMs = ((target * 1000.0) / fps).roundToLong().coerceIn(0L, duration)
            b.videoScrubber.setProgress(targetMs.toFloat() / duration.toFloat())
            updatePositionUi(holder, targetMs)
            vv.seekTo(targetMs.toInt(), accurate = true)
            holder.wasPlayingBeforeScrub = false
            b.videoScrubber.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }

        private fun togglePlayback(holder: Holder) {
            val vv = holder.videoView ?: return
            val b = holder.binding
            if (vv.isPlaying) {
                vv.pause()
                updatePlayPause(holder, false)
                stopProgressTicker(holder)
            } else {
                val duration = videoDurationMs(holder)
                if (duration > 0 && vv.currentPosition >= duration - 100) {
                    vv.seekTo(0, accurate = true)
                    b.videoScrubber.setProgress(0f)
                    updatePositionUi(holder, 0L)
                }
                vv.start()
                updatePlayPause(holder, true)
                startProgressTicker(holder)
            }
        }

        private fun updatePlayPause(holder: Holder, playing: Boolean) {
            val b = holder.binding
            b.videoPlayPause.setIconResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
            b.videoPlayPause.contentDescription = getString(if (playing) R.string.viewer_pause else R.string.viewer_play)
        }

        private fun updatePositionUi(holder: Holder, positionMs: Long) {
            val b = holder.binding
            val duration = videoDurationMs(holder)
            val fps = holder.fps.takeIf { it > 0.0 } ?: DEFAULT_FPS
            val total = totalFrames(holder, duration)
            val frame = TimeFormat.frameIndex(positionMs, fps).coerceIn(0, (total - 1).coerceAtLeast(0))
            b.videoPosition.text = TimeFormat.frameTimecode(positionMs, fps)
            b.videoFrameCounter.text = getString(R.string.viewer_frame_counter, frame + 1, total.coerceAtLeast(1))
        }

        private fun updateZoomLabel(holder: Holder) {
            val zoom = holder.binding.videoScrubber.zoom
            val rounded = zoom.roundToInt()
            holder.binding.zoomResetButton.text =
                if (abs(zoom - rounded) < 0.05f) "$rounded×" else String.format(Locale.US, "%.1f×", zoom)
        }

        private fun totalFrames(holder: Holder, durationMs: Long): Int {
            if (holder.frameCount > 0) return holder.frameCount
            if (durationMs <= 0) return 0
            val fps = holder.fps.takeIf { it > 0.0 } ?: DEFAULT_FPS
            return (durationMs * fps / 1000.0).roundToInt().coerceAtLeast(1)
        }

        private fun videoDurationMs(holder: Holder): Long {
            val actual = holder.videoView?.duration ?: 0
            return if (actual > 0) actual.toLong() else holder.fallbackDurationMs.coerceAtLeast(0L)
        }

        private fun startProgressTicker(holder: Holder, initialDelayMs: Long = 0L) {
            stopProgressTicker(holder)
            val root = holder.binding.root
            val runnable = object : Runnable {
                override fun run() {
                    val vv = holder.videoView ?: return
                    val b = holder.binding
                    if (!b.videoScrubber.isDragging && vv.isPlaying) {
                        val duration = videoDurationMs(holder)
                        if (duration > 0) {
                            val max = duration.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                            val position = vv.currentPosition.coerceIn(0, max)
                            b.videoScrubber.setProgress(position.toFloat() / duration.toFloat())
                            updatePositionUi(holder, position.toLong())
                        }
                    }
                    if (holder.videoView != null) root.postDelayed(this, PROGRESS_TICK_MS)
                }
            }
            holder.progressRunnable = runnable
            root.postDelayed(runnable, initialDelayMs)
        }

        private fun stopProgressTicker(holder: Holder) {
            holder.progressRunnable?.let { holder.binding.root.removeCallbacks(it) }
            holder.progressRunnable = null
        }

        private fun startFilmstrip(holder: Holder, uri: Uri, fallbackDurationMs: Long) {
            holder.filmstripJob?.cancel()
            holder.filmstripJob = lifecycleScope.launch {
                var frames: List<Bitmap> = emptyList()
                try {
                    val meta = withContext(Dispatchers.IO) { readVideoMeta(uri, fallbackDurationMs) }
                    if (holder.videoView == null) return@launch
                    holder.fps = meta.fps
                    holder.frameCount = meta.frameCount
                    if (meta.durationMs > 0) holder.fallbackDurationMs = meta.durationMs
                    val duration = videoDurationMs(holder)
                    holder.binding.videoDuration.text = TimeFormat.videoBadge(duration)
                    updatePositionUi(holder, holder.videoView?.currentPosition?.toLong() ?: 0L)
                    frames = withContext(Dispatchers.IO) { decodeFilmstripFrames(uri, meta) }
                    if (holder.videoView != null) {
                        holder.binding.videoScrubber.setThumbnails(frames)
                        frames = emptyList()
                    }
                } finally {
                    frames.forEach { if (!it.isRecycled) it.recycle() }
                }
            }
        }

        private fun resetVideo(holder: Holder) {
            val b = holder.binding
            stopProgressTicker(holder)
            holder.filmstripJob?.cancel()
            holder.filmstripJob = null
            holder.videoView?.let { vv ->
                runCatching { vv.stopPlayback() }
                (vv.parent as? ViewGroup)?.removeView(vv)
            }
            holder.videoView = null
            holder.wasPlayingBeforeScrub = false
            holder.fallbackDurationMs = 0L
            holder.fps = DEFAULT_FPS
            holder.frameCount = 0
            holder.lastScrubSeekAt = 0L
            b.videoScrubber.onScrubStart = null
            b.videoScrubber.onScrub = null
            b.videoScrubber.onScrubEnd = null
            b.videoScrubber.onZoomChanged = null
            b.videoScrubber.reset()
            b.videoPlayPause.setOnClickListener(null)
            b.videoPrevFrame.setOnClickListener(null)
            b.videoNextFrame.setOnClickListener(null)
            b.zoomOutButton.setOnClickListener(null)
            b.zoomResetButton.setOnClickListener(null)
            b.zoomInButton.setOnClickListener(null)
            b.videoControls.isVisible = false
            b.image.isVisible = true
            b.playButton.isVisible = holder.isVideoItem
            holder.motionFile?.delete()
            holder.motionFile = null
            refreshBottomBar()
        }

        fun stopVideos() {
            bound.filter { it.videoView != null }.forEach { resetVideo(it) }
        }

        override fun onViewRecycled(holder: Holder) {
            holder.job?.cancel()
            holder.motionJob?.cancel()
            holder.filmstripJob?.cancel()
            if (holder.videoView != null) resetVideo(holder)
            holder.motionFile?.delete()
            holder.motionFile = null
            bound -= holder
        }
    }

    private data class VideoMeta(
        val durationMs: Long,
        val fps: Double,
        val frameCount: Int,
        val rotation: Int,
        val width: Int,
        val height: Int,
    )

    /** Reads clip metadata quickly so frame stepping is accurate before thumbnails finish. */
    private fun readVideoMeta(uri: Uri, fallbackDurationMs: Long): VideoMeta {
        val retriever = MediaMetadataRetriever()
        var durationMs = fallbackDurationMs
        var fps = DEFAULT_FPS
        var frameCount = 0
        var rotation = 0
        var width = 0
        var height = 0
        try {
            retriever.setDataSource(this, uri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.takeIf { it > 0 } ?: fallbackDurationMs
            val frameCountMeta = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
                    ?.toIntOrNull()?.takeIf { it > 0 }
            } else {
                null
            }
            val captureFps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull()
            fps = computeFps(durationMs, frameCountMeta, captureFps)
            frameCount = frameCountMeta
                ?: if (durationMs > 0) (durationMs * fps / 1000.0).roundToInt().coerceAtLeast(1) else 0
            rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        } catch (_: Exception) {
            frameCount = if (frameCount == 0 && durationMs > 0) {
                (durationMs * fps / 1000.0).roundToInt().coerceAtLeast(1)
            } else {
                frameCount
            }
        } finally {
            runCatching { retriever.release() }
        }
        return VideoMeta(durationMs, fps, frameCount, rotation, width, height)
    }

    /**
     * Decodes evenly spaced frames for the timeline filmstrip. Uses the same raw-vs-rotated
     * detection as the stereo processor because MediaMetadataRetriever applies rotation
     * on some devices and returns raw sensor frames on others.
     */
    private fun decodeFilmstripFrames(uri: Uri, meta: VideoMeta): List<Bitmap> {
        val frames = mutableListOf<Bitmap>()
        if (meta.durationMs <= 0) return frames
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, uri)
            val targetH = (72 * resources.displayMetrics.density).roundToInt().coerceAtLeast(64)
            for (i in 0 until FILMSTRIP_FRAMES) {
                val timeUs = (meta.durationMs * 1000L * i / FILMSTRIP_FRAMES).coerceAtLeast(0L)
                val raw = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: continue
                val rotation = effectiveRotation(raw, meta.width, meta.height, meta.rotation)
                var bmp = raw
                if (rotation != 0) {
                    val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                    bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
                    if (bmp !== raw) raw.recycle()
                }
                if (bmp.height > targetH) {
                    val scale = targetH.toFloat() / bmp.height
                    val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).roundToInt().coerceAtLeast(1), targetH, true)
                    if (scaled !== bmp) bmp.recycle()
                    bmp = scaled
                }
                frames += bmp
            }
        } catch (_: Exception) {
            // Keep whatever frames decoded before a codec/IO failure.
        } finally {
            runCatching { retriever.release() }
        }
        return frames
    }

    private fun computeFps(durationMs: Long, frameCount: Int?, captureFps: Float?): Double {
        if (frameCount != null && frameCount > 0 && durationMs > 0) {
            val fromCount = frameCount * 1000.0 / durationMs
            if (fromCount.isFinite() && fromCount in 1.0..1000.0) return fromCount
        }
        if (captureFps != null && captureFps.isFinite() && captureFps > 0f && captureFps <= 1000f) {
            return captureFps.toDouble()
        }
        return DEFAULT_FPS
    }

    private fun effectiveRotation(frame: Bitmap, metaW: Int, metaH: Int, metadataRotation: Int): Int {
        val norm = ((metadataRotation % 360) + 360) % 360
        if (norm == 0) return 0
        if (norm == 180) return 180
        if (metaW > 0 && metaH > 0 && metaW != metaH) {
            if (frame.width == metaW && frame.height == metaH) return norm
            if (frame.width == metaH && frame.height == metaW) return 0
        }
        return if (frame.width > frame.height) norm else 0
    }

    companion object {
        private const val BOTTOM_PAD_PX = 12
        private const val FILMSTRIP_FRAMES = 24
        private const val DEFAULT_FPS = 30.0
        private const val PROGRESS_TICK_MS = 50L
        private const val SCRUB_SEEK_INTERVAL_MS = 60L
        private const val SCRUB_SETTLE_MS = 80L
    }
}
