package com.customcamera.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import com.customcamera.app.core.LensMath
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure metadata snapshot read from Camera2 characteristics for one camera or physical lens. */
data class CameraProbe(
    val isFront: Boolean = false,
    val hasFlash: Boolean = false,
    val focalLengthsMm: List<Float> = emptyList(),
    val sensorWidthMm: Float? = null,
    val sensorHeightMm: Float? = null,
    val apertures: List<Float> = emptyList(),
    val minimumFocusDistance: Float? = null,
    val sensorPixelCount: Long? = null,
    val manualSensorSupported: Boolean = false,
    val isLogicalMultiCamera: Boolean = false,
    val physicalCameraIds: List<String> = emptyList(),
)

/** Diagnostics summary of one CameraManager-visible logical camera id. */
data class LogicalCameraSummary(
    val cameraId: String,
    val isFront: Boolean,
    val isLogicalMultiCamera: Boolean,
    val physicalCameraIds: List<String>,
    val inCameraX: Boolean,
    val focalLengthMm: Float?,
    val sensorWidthMm: Float?,
    val sensorHeightMm: Float?,
    val equivalentFocalMm: Int?,
)

/** Result of one discovery pass: every real lens plus the raw ids behind it. */
data class LensInventory(
    val lenses: List<LensDescriptor> = emptyList(),
    val cameraManagerIds: List<String> = emptyList(),
    val cameraXIds: List<String> = emptyList(),
    val logicalCameras: List<LogicalCameraSummary> = emptyList(),
    val apiLevel: Int = 0,
    /** Auxiliary camera ids injected into CameraX although CameraManager hides them. */
    val hiddenCameraIds: List<String> = emptyList(),
    /** Readability/acceptance summary for the hidden-id probe. */
    val hiddenProbe: List<String> = emptyList(),
) {
    companion object {
        val EMPTY = LensInventory()
    }
}

/** Converts discovery output into the initial diagnostics snapshot. */
fun LensInventory.toDiagnostics(): LensDiagnostics = LensDiagnostics(
    apiLevel = apiLevel,
    cameraManagerIds = cameraManagerIds,
    cameraXIds = cameraXIds,
    logicalCameras = logicalCameras,
    lenses = lenses,
    hiddenCameraIds = hiddenCameraIds,
    hiddenProbe = hiddenProbe,
)

/** How the currently bound lens relates to the physical cameras the system uses. */
enum class ActiveLensMode { LOCKED_PHYSICAL, SYSTEM_AUTO, DIGITAL_ZOOM, UNKNOWN }

/** Snapshot used by the developer diagnostics screen and logcat. */
data class LensDiagnostics(
    val apiLevel: Int = 0,
    val cameraManagerIds: List<String> = emptyList(),
    val cameraXIds: List<String> = emptyList(),
    val logicalCameras: List<LogicalCameraSummary> = emptyList(),
    val lenses: List<LensDescriptor> = emptyList(),
    val hiddenCameraIds: List<String> = emptyList(),
    val hiddenProbe: List<String> = emptyList(),
    val requestedLensKey: String? = null,
    val boundLensKey: String? = null,
    val boundLogicalCameraId: String? = null,
    val boundPhysicalCameraId: String? = null,
    val selectorType: String? = null,
    val activePhysicalCameraId: String? = null,
    val activeLensMode: ActiveLensMode = ActiveLensMode.UNKNOWN,
    val lastSwitchFailure: String? = null,
) {
    fun format(device: String = ""): String = buildString {
        appendLine("=== Camera / Lens Diagnostics ===")
        if (device.isNotBlank()) appendLine("Device: $device")
        appendLine("API level: $apiLevel")
        appendLine("CameraManager camera IDs: ${cameraManagerIds.joinToString().ifBlank { "(none)" }}")
        appendLine("CameraX availableCameraInfos IDs: ${cameraXIds.joinToString().ifBlank { "(none)" }}")
        appendLine("Hidden camera IDs injected: ${hiddenCameraIds.joinToString().ifBlank { "(none)" }}")
        if (hiddenProbe.isNotEmpty()) appendLine("Hidden camera probe: ${hiddenProbe.joinToString("; ")}")
        appendLine("Logical cameras (${logicalCameras.size}):")
        if (logicalCameras.isEmpty()) appendLine("  (none)")
        logicalCameras.forEach { c ->
            appendLine("  - ${c.cameraId} ${if (c.isFront) "front" else "back"} multi=${c.isLogicalMultiCamera} inCameraX=${c.inCameraX}")
            appendLine("    physicalIds=[${c.physicalCameraIds.joinToString()}]")
            appendLine("    focal=${formatMm(c.focalLengthMm)} sensor=${formatSensor(c.sensorWidthMm, c.sensorHeightMm)} eq=${c.equivalentFocalMm?.let { "${it}mm" } ?: "unknown"}")
        }
        appendLine("Lenses (${lenses.size}):")
        if (lenses.isEmpty()) appendLine("  (none)")
        lenses.forEach { l ->
            appendLine("  - key=${l.key} logical=${l.logicalCameraId} physical=${l.physicalCameraId ?: "-"} standalone=${l.standaloneCameraId ?: "-"} front=${l.isFront} physicalLens=${l.isPhysicalLens} selectable=${l.selectable}")
            appendLine("    focal=${formatMm(l.focalLengthMm)} sensor=${formatSensor(l.sensorWidthMm, l.sensorHeightMm)} eq=${l.equivalentFocalMm?.let { "${it}mm" } ?: "unknown"} category=${l.category} opticalZoom=${l.opticalZoom?.let { String.format(Locale.US, "%.2fx", it) } ?: "unknown"}")
            appendLine("    selector=${l.selectorType} apertures=${l.availableApertures} minFocus=${l.minimumFocusDistance ?: "unknown"} manualSensor=${l.manualSensorSupported}${l.unavailableReason?.let { " unavailable=$it" } ?: ""}")
        }
        appendLine("Requested lens: ${requestedLensKey ?: "(default)"}")
        appendLine("Bound lens: ${boundLensKey ?: "(none)"} logical=${boundLogicalCameraId ?: "-"} physical=${boundPhysicalCameraId ?: "-"} selector=${selectorType ?: "-"}")
        appendLine("System active physical ID: ${activePhysicalCameraId ?: "(not reported)"}")
        appendLine("Active lens mode: $activeLensMode")
        appendLine("Last lens switch failure: ${lastSwitchFailure ?: "(none)"}")
    }
}

private fun formatMm(value: Float?): String =
    value?.let { String.format(Locale.US, "%.2fmm", it) } ?: "unknown"

private fun formatSensor(width: Float?, height: Float?): String =
    if (width != null && height != null) String.format(Locale.US, "%.2fx%.2fmm", width, height) else "unknown"

/** Latest diagnostics report, shared between the controller and the Settings screen. */
object CameraDiagnosticsStore {
    @Volatile
    var report: String? = null
        private set

    fun update(value: String) {
        report = value
    }
}

/**
 * Pure selection/fallback helpers shared by the controller and unit tests.
 * Keeping this Android-free makes the fallback ordering testable on the JVM.
 */
object LensBinding {
    /** First fallback for a failed physical lens is its owning logical camera, never the other facing. */
    fun fallbackFor(selection: LensSelection): LensSelection? = when (selection) {
        is LensSelection.Physical -> LensSelection.Standalone(selection.logicalCameraId)
        else -> null
    }

    /**
     * Ordered bind candidates: the request, its logical parent (for a physical lens),
     * every selectable lens of the same facing, the facing default, and — except for
     * a failed physical lens — the other facing as the original last-resort fallback.
     */
    fun candidates(
        requested: LensSelection?,
        inventory: LensInventory,
        facing: Boolean,
        allowOtherFacing: Boolean,
    ): List<LensSelection?> {
        val out = mutableListOf<LensSelection?>()
        out += requested
        if (requested is LensSelection.Physical) {
            // A failed physical lens falls back to its owning logical camera's default lens,
            // never to another physical lens or the other facing.
            out += fallbackFor(requested)
            out += LensSelection.Default(facing)
            return out.distinct()
        }
        out += inventory.lenses.filter { it.selectable && it.isFront == facing }.map { it.selection }
        if (requested != null) out += LensSelection.Default(facing)
        if (allowOtherFacing) {
            out += inventory.lenses.filter { it.selectable && it.isFront != facing }.map { it.selection }
            out += LensSelection.Default(!facing)
        }
        return out.distinct()
    }

    /** Restores a persisted key ("0" or "0#2") into a selection. */
    fun selectionFor(key: String?, inventory: LensInventory): LensSelection? {
        if (key.isNullOrBlank()) return null
        inventory.lenses.firstOrNull { it.key == key }?.let { return it.selection }
        val sep = key.indexOf('#')
        return if (sep > 0) LensSelection.Physical(key.substring(0, sep), key.substring(sep + 1)) else LensSelection.Standalone(key)
    }

    /** Maps the actual Camera2 bind result back to the descriptor that really got bound. */
    fun resolveDescriptor(
        inventory: LensInventory,
        selection: LensSelection?,
        boundLogicalId: String,
        boundPhysicalId: String?,
    ): LensDescriptor? {
        if (boundPhysicalId != null) {
            inventory.lenses.firstOrNull { it.logicalCameraId == boundLogicalId && it.physicalCameraId == boundPhysicalId }?.let { return it }
            inventory.lenses.firstOrNull { it.physicalCameraId == boundPhysicalId }?.let { return it }
        }
        val standaloneId = (selection as? LensSelection.Standalone)?.cameraId ?: boundLogicalId
        return inventory.lenses.firstOrNull { it.standaloneCameraId == standaloneId && it.physicalCameraId == null }
            ?: inventory.lenses.firstOrNull { it.logicalCameraId == boundLogicalId && it.physicalCameraId == null }
    }

    /** True when the lens that was actually bound is not the one the user asked for. */
    fun isMismatch(requested: LensSelection?, bound: LensDescriptor?): Boolean {
        if (requested == null) return false
        val requestedKey = requested.key ?: return false
        return bound?.key != requestedKey
    }
}

/** Distinguishes a user-locked physical lens, system auto switching and digital-only zoom. */
fun computeActiveLensMode(boundPhysicalId: String?, activePhysicalId: String?, zoomRatio: Float): ActiveLensMode = when {
    boundPhysicalId != null && activePhysicalId != null && activePhysicalId != boundPhysicalId -> ActiveLensMode.SYSTEM_AUTO
    boundPhysicalId != null -> ActiveLensMode.LOCKED_PHYSICAL
    activePhysicalId != null -> ActiveLensMode.SYSTEM_AUTO
    zoomRatio > 1.01f -> ActiveLensMode.DIGITAL_ZOOM
    else -> ActiveLensMode.UNKNOWN
}

/**
 * Discovers every real lens from CameraManager (Camera2) and CameraX together.
 *
 * Supports both device layouts:
 * A. multiple rear cameras exposed as separate camera ids;
 * B. multiple rear cameras merged into one logical camera id whose physical
 *    lenses are listed by CameraCharacteristics.getPhysicalCameraIds().
 *
 * API 28 physical ids are independently openable ids in cameraIdList; API 29+
 * also allows getCameraCharacteristics(physicalId) for physical-only ids.
 * Unreadable metadata stays unknown and is never turned into a fake focal length
 * or a fake switchable lens.
 */
@OptIn(ExperimentalCamera2Interop::class)
object LensDiscovery {

    /** Android entry point: reads Camera2 + CameraX and builds the inventory. */
    fun discover(context: Context, provider: ProcessCameraProvider): LensInventory {
        val apiLevel = Build.VERSION.SDK_INT
        val manager = runCatching { context.getSystemService(CameraManager::class.java) }.getOrNull()
        val cameraIds = runCatching { manager?.cameraIdList?.toList() }.getOrNull().orEmpty()
        val cameraXInfos = provider.availableCameraInfos
        val cameraXIds = cameraXInfos.mapNotNull { info ->
            runCatching { Camera2CameraInfo.from(info).cameraId }.getOrNull()
        }.toSet()

        val probes = linkedMapOf<String, CameraProbe>()
        val physicalProbes = linkedMapOf<String, CameraProbe>()

        (cameraIds + cameraXIds).distinct().forEach { id ->
            val chars = if (manager != null) runCatching { manager.getCameraCharacteristics(id) }.getOrNull() else null
            if (chars != null) probes[id] = probeOf(chars)
        }
        // CameraX may expose a camera whose CameraManager characteristics query failed.
        cameraXInfos.forEach { info ->
            val id = runCatching { Camera2CameraInfo.from(info).cameraId }.getOrNull() ?: return@forEach
            if (id !in probes) probeOfInfo(info)?.let { probes[id] = it }
        }

        // Physical camera metadata. API 29+ can query physical-only ids directly.
        val physicalIds = probes.values.flatMap { it.physicalCameraIds }.distinct()
        if (apiLevel >= Build.VERSION_CODES.Q && manager != null) {
            physicalIds.forEach { pid ->
                if (pid !in probes && pid !in physicalProbes) {
                    runCatching { manager.getCameraCharacteristics(pid) }.getOrNull()?.let { physicalProbes[pid] = probeOf(it) }
                }
            }
        }
        // Fallback: CameraX physical CameraInfo carries the same Camera2 characteristics.
        cameraXInfos.forEach { info ->
            runCatching { info.physicalCameraInfos }.getOrDefault(emptySet()).forEach { physicalInfo ->
                val pid = runCatching { Camera2CameraInfo.from(physicalInfo).cameraId }.getOrNull() ?: return@forEach
                if (pid !in probes && pid !in physicalProbes) probeOfInfo(physicalInfo)?.let { physicalProbes[pid] = it }
            }
        }
        return buildInventory(apiLevel, cameraIds, cameraXIds, probes, physicalProbes).copy(
            hiddenCameraIds = HiddenCameraSupport.injectedIds,
            hiddenProbe = HiddenCameraSupport.probeSummary,
        )
    }

    /**
     * Pure discovery over a device snapshot. No Android calls, so every rule
     * (dedup, API 28/29 differences, unknown metadata, selectability) is unit-tested.
     */
    fun buildInventory(
        apiLevel: Int,
        cameraManagerIds: List<String>,
        cameraXIds: Set<String>,
        probes: Map<String, CameraProbe>,
        physicalProbes: Map<String, CameraProbe> = emptyMap(),
    ): LensInventory {
        val standaloneIds = (cameraManagerIds + cameraXIds).distinct()
        val physicalIdsByLogical = linkedMapOf<String, List<String>>()
        standaloneIds.forEach { id ->
            val probe = probes[id] ?: physicalProbes[id]
            val physicalIds = if (apiLevel >= Build.VERSION_CODES.P && probe != null) {
                probe.physicalCameraIds.filter { it.isNotBlank() && it != id }.distinct()
            } else emptyList()
            physicalIdsByLogical[id] = physicalIds
        }

        // A physical id that is also an independently openable camera id is represented once,
        // by the standalone entry, annotated with its owning logical camera.
        val standaloneOwner = linkedMapOf<String, String>()
        physicalIdsByLogical.forEach { (logicalId, pids) ->
            pids.forEach { pid ->
                if (pid in standaloneIds && pid !in standaloneOwner) standaloneOwner[pid] = logicalId
            }
        }

        val result = mutableListOf<LensDescriptor>()
        standaloneIds.forEach { id ->
            val probe = probes[id] ?: physicalProbes[id]
            val owner = standaloneOwner[id]
            val standaloneAvailable = id in cameraXIds
            val metadataComplete = probe != null &&
                probe.focalLengthsMm.isNotEmpty() &&
                probe.sensorWidthMm != null && probe.sensorWidthMm > 0f &&
                probe.sensorHeightMm != null && probe.sensorHeightMm > 0f
            // CameraX may hide a camera id that CameraManager still lists (typically a physical id).
            // If its owning logical camera is exposed, bind it through the logical parent instead.
            val viaParent = !standaloneAvailable && owner != null && owner in cameraXIds &&
                apiLevel >= Build.VERSION_CODES.P && metadataComplete
            val descriptor = if (viaParent) {
                descriptorOf(
                    key = "$owner#$id",
                    logicalCameraId = owner,
                    physicalCameraId = id,
                    standaloneCameraId = null,
                    isPhysicalLens = true,
                    isFront = probe?.isFront ?: false,
                    probe = probe,
                    selectable = true,
                    isLogicalMultiCamera = false,
                    hasFlash = probe?.hasFlash ?: false,
                    physicalCameraIds = emptyList(),
                    unavailableReason = null,
                )
            } else {
                descriptorOf(
                    key = id,
                    logicalCameraId = owner ?: id,
                    physicalCameraId = null,
                    standaloneCameraId = id,
                    isPhysicalLens = owner != null,
                    isFront = probe?.isFront ?: false,
                    probe = probe,
                    selectable = standaloneAvailable,
                    isLogicalMultiCamera = probe?.isLogicalMultiCamera ?: false,
                    hasFlash = probe?.hasFlash ?: false,
                    physicalCameraIds = physicalIdsByLogical[id].orEmpty(),
                    unavailableReason = when {
                        !standaloneAvailable -> "not exposed by CameraX"
                        probe == null -> "metadata unavailable"
                        else -> null
                    },
                )
            }
            result += descriptor
        }

        val seenPhysicalIds = mutableSetOf<String>()
        physicalIdsByLogical.forEach { (logicalId, pids) ->
            if (pids.isEmpty()) return@forEach
            val parent = probes[logicalId] ?: physicalProbes[logicalId]
            val parentInCameraX = logicalId in cameraXIds
            val front = parent?.isFront ?: false
            pids.forEach { pid ->
                if (pid in standaloneIds) return@forEach
                if (!seenPhysicalIds.add(pid)) return@forEach
                // API 28 physical ids are in cameraIdList; API 29+ allows querying physical-only ids.
                val probe = if (apiLevel >= Build.VERSION_CODES.Q) physicalProbes[pid] ?: probes[pid] else null
                val metadataComplete = probe != null &&
                    probe.focalLengthsMm.isNotEmpty() &&
                    probe.sensorWidthMm != null && probe.sensorWidthMm > 0f &&
                    probe.sensorHeightMm != null && probe.sensorHeightMm > 0f
                val selectable = apiLevel >= Build.VERSION_CODES.Q && parentInCameraX && metadataComplete && parent != null
                val reason = when {
                    selectable -> null
                    apiLevel < Build.VERSION_CODES.Q -> "physical camera only exposed through logical camera (API $apiLevel)"
                    !parentInCameraX -> "logical camera $logicalId not exposed by CameraX"
                    probe == null -> "metadata unavailable"
                    !metadataComplete -> "incomplete metadata"
                    else -> "not selectable"
                }
                result += descriptorOf(
                    key = "$logicalId#$pid",
                    logicalCameraId = logicalId,
                    physicalCameraId = pid,
                    standaloneCameraId = null,
                    isPhysicalLens = true,
                    isFront = front,
                    probe = probe,
                    selectable = selectable,
                    isLogicalMultiCamera = false,
                    hasFlash = probe?.hasFlash ?: false,
                    physicalCameraIds = emptyList(),
                    unavailableReason = reason,
                )
            }
        }

        // Optical zoom relative to the main rear lens (closest to 24mm equivalent).
        val backWithFocal = result.filter { !it.isFront && it.equivalentFocalMm != null }
        val main = backWithFocal
            .filter { it.category == LensMath.LensCategory.MAIN }
            .sortedWith(
                compareBy(
                    { abs((it.equivalentFocalMm ?: 24) - 24) },
                    { if (it.isPhysicalLens) 0 else 1 },
                    { it.key },
                ),
            )
            .firstOrNull()
            ?: backWithFocal.minByOrNull { abs((it.equivalentFocalMm ?: 24) - 24) }
        val mainEquivalent = main?.equivalentFocalMm
        val withZoom = result.map { lens ->
            lens.copy(
                opticalZoom = if (lens.isFront) null else LensMath.opticalZoom(lens.equivalentFocalMm, mainEquivalent),
            )
        }
        val sorted = withZoom.sortedWith(
            compareBy<LensDescriptor>(
                { it.isFront },
                { it.equivalentFocalMm ?: Int.MAX_VALUE },
                { if (it.isLogicalContainer) 0 else if (it.isPhysicalLens) 1 else 2 },
                { it.key },
            ),
        )

        val summaries = standaloneIds.map { id ->
            val probe = probes[id] ?: physicalProbes[id]
            val focal = probe?.focalLengthsMm?.firstOrNull()
            val eq = if (focal != null && probe?.sensorWidthMm != null && probe.sensorHeightMm != null) {
                LensMath.equivalentFocalLength(focal, probe.sensorWidthMm, probe.sensorHeightMm)
            } else null
            LogicalCameraSummary(
                cameraId = id,
                isFront = probe?.isFront ?: false,
                isLogicalMultiCamera = probe?.isLogicalMultiCamera ?: false,
                physicalCameraIds = physicalIdsByLogical[id].orEmpty(),
                inCameraX = id in cameraXIds,
                focalLengthMm = focal,
                sensorWidthMm = probe?.sensorWidthMm,
                sensorHeightMm = probe?.sensorHeightMm,
                equivalentFocalMm = eq,
            )
        }
        return LensInventory(
            lenses = sorted,
            cameraManagerIds = cameraManagerIds,
            cameraXIds = cameraXIds.toList(),
            logicalCameras = summaries,
            apiLevel = apiLevel,
        )
    }

    private fun descriptorOf(
        key: String,
        logicalCameraId: String,
        physicalCameraId: String?,
        standaloneCameraId: String?,
        isPhysicalLens: Boolean,
        isFront: Boolean,
        probe: CameraProbe?,
        selectable: Boolean,
        isLogicalMultiCamera: Boolean,
        hasFlash: Boolean,
        physicalCameraIds: List<String>,
        unavailableReason: String?,
    ): LensDescriptor {
        val focal = probe?.focalLengthsMm?.firstOrNull()
        val width = probe?.sensorWidthMm
        val height = probe?.sensorHeightMm
        val equivalent = if (focal != null && width != null && height != null) {
            LensMath.equivalentFocalLength(focal, width, height)
        } else null
        return LensDescriptor(
            key = key,
            logicalCameraId = logicalCameraId,
            physicalCameraId = physicalCameraId,
            standaloneCameraId = standaloneCameraId,
            isFront = isFront,
            equivalentFocalMm = equivalent,
            category = LensMath.classify(equivalent, isFront, probe?.minimumFocusDistance, probe?.sensorPixelCount),
            isPhysicalLens = isPhysicalLens,
            selectable = selectable,
            focalLengthMm = focal,
            sensorWidthMm = width,
            sensorHeightMm = height,
            availableApertures = probe?.apertures.orEmpty(),
            minimumFocusDistance = probe?.minimumFocusDistance,
            manualSensorSupported = probe?.manualSensorSupported ?: false,
            isLogicalMultiCamera = isLogicalMultiCamera,
            hasFlash = hasFlash,
            physicalCameraIds = physicalCameraIds,
            opticalZoom = null,
            unavailableReason = unavailableReason,
        )
    }

    @SuppressLint("InlinedApi")
    private fun probeOf(chars: CameraCharacteristics): CameraProbe {
        val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val pixel = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        return CameraProbe(
            isFront = chars.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT,
            hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) ?: false,
            focalLengthsMm = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList().orEmpty(),
            sensorWidthMm = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width,
            sensorHeightMm = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.height,
            apertures = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList().orEmpty(),
            minimumFocusDistance = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE),
            sensorPixelCount = pixel?.let { it.width.toLong() * it.height.toLong() },
            manualSensorSupported = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps,
            isLogicalMultiCamera = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in caps,
            physicalCameraIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { chars.physicalCameraIds.toList() }.getOrDefault(emptyList())
            } else emptyList(),
        )
    }

    @SuppressLint("InlinedApi")
    private fun probeOfInfo(info: CameraInfo): CameraProbe? = runCatching {
        val c2 = Camera2CameraInfo.from(info)
        val caps = c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val sensor = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val pixel = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        CameraProbe(
            isFront = info.lensFacing == CameraSelector.LENS_FACING_FRONT,
            hasFlash = runCatching { info.hasFlashUnit() }.getOrDefault(false),
            focalLengthsMm = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList().orEmpty(),
            sensorWidthMm = sensor?.width,
            sensorHeightMm = sensor?.height,
            apertures = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList().orEmpty(),
            minimumFocusDistance = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE),
            sensorPixelCount = pixel?.let { it.width.toLong() * it.height.toLong() },
            manualSensorSupported = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps,
            isLogicalMultiCamera = runCatching { info.isLogicalMultiCameraSupported }.getOrDefault(false),
            physicalCameraIds = runCatching {
                info.physicalCameraInfos.mapNotNull { physical -> Camera2CameraInfo.from(physical).cameraId }
            }.getOrDefault(emptyList()),
        )
    }.getOrNull()
}
