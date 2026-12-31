package com.customcamera.app.coach.stereo

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.customcamera.app.R
import com.customcamera.app.gallery.MediaStoreHelper
import com.customcamera.app.gallery.MediaViewerActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground service that turns a video into a side-by-side 3D MP4 in the
 * background. Progress and cancel are exposed through an ongoing notification.
 */
class StereoExportService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val cancelled = AtomicBoolean(false)
    @Volatile private var lastNotifyAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val uri = intent.getParcelableExtra<Uri>(EXTRA_URI) ?: run {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startExport(uri)
            }
            ACTION_CANCEL -> {
                cancelled.set(true)
                job?.cancel()
                stopForegroundCompat(remove = true)
                stopSelf()
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startExport(uri: Uri) {
        job?.cancel()
        cancelled.set(false)
        val preparing = buildNotification(null, getString(R.string.stereo_export_preparing), ongoing = true, cancel = true)
        startForegroundCompat(preparing)
        job = scope.launch {
            val temp = File(cacheDir, "sbs_video_" + System.currentTimeMillis() + ".mp4")
            try {
                StereoVideoProcessor.processLongVideo(
                    context = applicationContext,
                    uri = uri,
                    output = temp,
                    onProgress = { progress -> updateProgress(progress) },
                    isCancelled = { cancelled.get() || !isActive },
                )
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(this@StereoExportService, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                ) {
                    runCatching {
                        NotificationManagerCompat.from(this@StereoExportService).notify(
                            NOTIF_ID,
                            buildNotification(
                                100,
                                getString(R.string.stereo_export_saving),
                                ongoing = true,
                                cancel = false,
                            ),
                        )
                    }
                }
                val saved = MediaStoreHelper.publish(
                    contentResolver,
                    MediaStoreHelper.stereoVideoTarget(Date()),
                ) { out ->
                    temp.inputStream().use { it.copyTo(out) }
                }
                finishWithNotification(
                    buildNotification(
                        null,
                        getString(R.string.stereo_export_done),
                        ongoing = false,
                        contentUri = saved,
                        cancel = false,
                    ),
                )
            } catch (e: CancellationException) {
                Log.d(TAG, "export cancelled")
                stopForegroundCompat(remove = true)
                stopSelf()
            } catch (e: Exception) {
                if (cancelled.get() || e.message == "cancelled") {
                    Log.d(TAG, "export cancelled")
                    stopForegroundCompat(remove = true)
                    stopSelf()
                } else {
                    Log.w(TAG, "video 3D export failed", e)
                    finishWithNotification(
                        buildNotification(
                            null,
                            getString(R.string.stereo_export_failed, e.message ?: e.javaClass.simpleName),
                            ongoing = false,
                            cancel = false,
                        ),
                    )
                }
            } finally {
                runCatching { temp.delete() }
            }
        }
    }

    private fun updateProgress(progress: Float) {
        val pct = (progress.coerceIn(0f, 1f) * 100f).toInt()
        val now = System.currentTimeMillis()
        if (pct < 100 && now - lastNotifyAt < 400L) return
        lastNotifyAt = now
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            runCatching {
                NotificationManagerCompat.from(this).notify(
                    NOTIF_ID,
                    buildNotification(pct, getString(R.string.stereo_export_progress, pct), ongoing = true, cancel = true),
                )
            }
        }
    }

    private fun finishWithNotification(notification: Notification) {
        // Detach first so the foreground progress bar is replaced by the final notification.
        stopForegroundCompat(remove = false)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { NotificationManagerCompat.from(this).notify(NOTIF_ID, notification) }
        }
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.stereo_export_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.stereo_export_channel_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(
        progress: Int?,
        text: String,
        ongoing: Boolean,
        contentUri: Uri? = null,
        cancel: Boolean,
    ): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stereo)
            .setContentTitle(getString(R.string.stereo_export_title))
            .setContentText(text)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        when {
            progress != null -> builder.setProgress(100, progress, false)
            ongoing -> builder.setProgress(0, 0, true)
            else -> builder.setProgress(0, 0, false)
        }
        if (cancel) {
            val cancelIntent = PendingIntent.getService(
                this,
                1,
                Intent(this, StereoExportService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, getString(R.string.stereo_export_cancel), cancelIntent)
        }
        if (contentUri != null) {
            val open = Intent(this, MediaViewerActivity::class.java)
                .setData(contentUri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pending = PendingIntent.getActivity(
                this,
                2,
                open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(pending).setAutoCancel(true)
        }
        return builder.build()
    }

    private fun startForegroundCompat(notification: Notification) {
        val type = when {
            Build.VERSION.SDK_INT >= 35 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            else -> 0
        }
        runCatching { ServiceCompat.startForeground(this, NOTIF_ID, notification, type) }
            .onFailure { Log.w(TAG, "startForeground failed", it) }
    }

    private fun stopForegroundCompat(remove: Boolean) {
        val mode = if (remove) ServiceCompat.STOP_FOREGROUND_REMOVE else ServiceCompat.STOP_FOREGROUND_DETACH
        runCatching { ServiceCompat.stopForeground(this, mode) }
    }

    override fun onDestroy() {
        job?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "StereoExportService"
        private const val CHANNEL_ID = "stereo_export"
        private const val NOTIF_ID = 4201
        private const val ACTION_START = "com.customcamera.app.action.STEREO_EXPORT_START"
        private const val ACTION_CANCEL = "com.customcamera.app.action.STEREO_EXPORT_CANCEL"
        private const val EXTRA_URI = "uri"

        fun start(context: Context, uri: Uri) {
            val intent = Intent(context, StereoExportService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_URI, uri)
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, StereoExportService::class.java).setAction(ACTION_CANCEL))
        }
    }
}
