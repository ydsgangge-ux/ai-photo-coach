package com.customcamera.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Log
import androidx.camera.camera2.Camera2Config
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraXConfig
import androidx.camera.core.impl.CameraFactory
import androidx.camera.core.impl.CameraInternal
import androidx.camera.core.impl.CameraThreadConfig
import androidx.camera.core.internal.StreamSpecsCalculator
import androidx.annotation.OptIn
import androidx.camera.lifecycle.ExperimentalCameraProviderConfiguration
import androidx.camera.lifecycle.ProcessCameraProvider
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Some Qualcomm-based OEM builds truncate CameraManager.getCameraIdList() to the front and back
 * cameras for apps that are not whitelisted in vendor.camera.aux.packagelist. The auxiliary rear
 * cameras are still reachable through Camera2 by numeric id, but CameraX only enumerates
 * getCameraIdList(), so those lenses never appear in availableCameraInfos.
 *
 * This wraps CameraX's CameraFactory and adds numeric ids only when both
 * CameraManager.getCameraCharacteristics(id) succeeds and CameraX can construct a CameraInternal
 * for that id. If anything fails the id is ignored, so devices without hidden cameras behave
 * exactly as before.
 */
@SuppressLint("RestrictedApi")
object HiddenCameraSupport {
    internal const val TAG = "HiddenCameraSupport"
    private const val MIN_PROBE_ID = 2
    private const val MAX_PROBE_ID = 15

    private val configured = AtomicBoolean(false)

    @Volatile
    var injectedIds: List<String> = emptyList()
        private set

    /** Human-readable probe results for the diagnostics report. */
    @Volatile
    var probeSummary: List<String> = emptyList()
        private set

    @OptIn(ExperimentalCameraProviderConfiguration::class)
    fun configure(context: Context) {
        if (!configured.compareAndSet(false, true)) return
        try {
            val defaultConfig = Camera2Config.defaultConfig()
            val baseProvider = defaultConfig.getCameraFactoryProvider(null) ?: return
            val config = CameraXConfig.Builder.fromConfig(defaultConfig)
                .setCameraFactoryProvider(object : CameraFactory.Provider {
                    override fun newInstance(
                        context: Context,
                        threadConfig: CameraThreadConfig,
                        availableCamerasLimiter: CameraSelector?,
                        cameraOpenRetryMaxTimeoutInMillisWhileResuming: Long,
                        cameraXConfig: CameraXConfig?,
                        streamSpecsCalculator: StreamSpecsCalculator,
                    ): CameraFactory {
                        val base = baseProvider.newInstance(
                            context,
                            threadConfig,
                            availableCamerasLimiter,
                            cameraOpenRetryMaxTimeoutInMillisWhileResuming,
                            cameraXConfig,
                            streamSpecsCalculator,
                        )
                        return HiddenCameraFactory(base, context.applicationContext)
                    }
                })
                .build()
            ProcessCameraProvider.configureInstance(config)
        } catch (t: Throwable) {
            Log.w(TAG, "CameraX hidden-camera configuration failed", t)
        }
    }

    internal fun recordProbe(injected: List<String>, summary: List<String>) {
        injectedIds = injected
        probeSummary = summary
    }

    /** Pure candidate generation: numeric ids not present in the public list. */
    internal fun candidateIds(publicIds: Set<String>, minId: Int = MIN_PROBE_ID, maxId: Int = MAX_PROBE_ID): List<String> =
        (minId..maxId).map { it.toString() }.filter { it !in publicIds }
}

@SuppressLint("RestrictedApi")
private class HiddenCameraFactory(
    private val delegate: CameraFactory,
    context: Context,
) : CameraFactory {
    private val verified = ConcurrentHashMap<String, CameraInternal>()

    init {
        val manager = runCatching { context.getSystemService(CameraManager::class.java) }.getOrNull()
        val publicIds = runCatching { manager?.cameraIdList?.toSet() }.getOrNull().orEmpty()
        // Only probe when the public list looks truncated (typically front + back only).
        if (manager != null && publicIds.size <= 2) {
            // Physical-only ids of a logical camera are queried by CameraManager but cannot be
            // opened standalone; they are already handled through setPhysicalCameraId.
            val logicalPhysicalIds = publicIds.flatMap { publicId ->
                runCatching {
                    manager.getCameraCharacteristics(publicId).physicalCameraIds.toList()
                }.getOrDefault(emptyList())
            }.toSet()
            val found = mutableListOf<String>()
            val summary = mutableListOf<String>()
            for (id in HiddenCameraSupport.candidateIds(publicIds)) {
                if (id in logicalPhysicalIds) {
                    summary += "$id=physical-of-logical(skip)"
                    continue
                }
                val chars = try {
                    manager.getCameraCharacteristics(id)
                } catch (t: Throwable) {
                    summary += "$id=unreadable(${t.javaClass.simpleName})"
                    continue
                }
                val focal = runCatching {
                    chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                }.getOrNull()
                val hasFacing = runCatching { chars.get(CameraCharacteristics.LENS_FACING) != null }.getOrDefault(false)
                if (!hasFacing) {
                    summary += "$id=no-facing"
                    continue
                }
                val camera = runCatching { delegate.getCamera(id) }.getOrNull()
                if (camera == null) {
                    summary += "$id=readable(focal=${focal ?: "?"}) but CameraX rejected"
                    continue
                }
                verified[id] = camera
                found += id
                summary += "$id=readable(focal=${focal ?: "?"}) accepted"
            }
            HiddenCameraSupport.recordProbe(found, summary)
            if (found.isNotEmpty()) Log.i(HiddenCameraSupport.TAG, "Injected hidden camera ids: $found")
        } else {
            HiddenCameraSupport.recordProbe(emptyList(), listOf("skipped(public=${publicIds.size})"))
        }
    }

    override fun getCamera(cameraId: String): CameraInternal =
        verified[cameraId] ?: delegate.getCamera(cameraId)

    override fun getAvailableCameraIds(): Set<String> {
        val base = delegate.availableCameraIds
        if (verified.isEmpty()) return base
        return LinkedHashSet<String>(base.size + verified.size).apply {
            addAll(base)
            addAll(verified.keys)
        }
    }

    override fun getCameraCoordinator() = delegate.cameraCoordinator

    override fun getCameraManager(): Any? = delegate.cameraManager

    override fun getCameraPresenceSource() = delegate.cameraPresenceSource

    override fun shutdown() = delegate.shutdown()

    override fun onCameraIdsUpdated(cameraIds: List<String>) = delegate.onCameraIdsUpdated(cameraIds)
}
