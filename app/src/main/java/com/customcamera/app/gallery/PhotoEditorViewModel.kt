package com.customcamera.app.gallery

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.customcamera.app.coach.effects.EffectLibrary
import com.customcamera.app.coach.effects.LookEdit
import com.customcamera.app.coach.effects.TiltShiftEdit
import com.customcamera.app.coach.effects.TiltShiftRenderer
import com.customcamera.app.core.CropAspect
import com.customcamera.app.core.CropRect
import com.customcamera.app.core.EditTransform
import com.customcamera.app.core.PhotoEdit
import com.customcamera.app.util.BitmapDecoding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * State for [PhotoEditorActivity] that must survive configuration changes: the
 * decoded preview, the in-progress save, and the edit itself (also kept in
 * [SavedStateHandle] so it survives process death).
 */
class PhotoEditorViewModel(
    application: Application,
    private val state: SavedStateHandle,
) : AndroidViewModel(application) {

    sealed interface Preview {
        data object Loading : Preview
        data class Ready(val bitmap: Bitmap) : Preview
        data object Failed : Preview
    }

    sealed interface SaveState {
        data object Idle : SaveState
        data object Saving : SaveState
        data class Saved(val uri: Uri) : SaveState
        data object Failed : SaveState
    }

    private val _preview = MutableStateFlow<Preview>(Preview.Loading)
    val preview: StateFlow<Preview> = _preview.asStateFlow()

    private val _saveState = MutableStateFlow<SaveState>(SaveState.Idle)
    val saveState: StateFlow<SaveState> = _saveState.asStateFlow()

    private val saver = PhotoEditSaver(application)
    private var source: Uri? = null
    private var previewBitmap: Bitmap? = null
    private var tiltRenderJob: Job? = null
    private val tiltRenderMutex = Mutex()

    /** The current edit, persisted field by field in the saved-state bundle. */
    var edit: PhotoEdit
        get() = PhotoEdit(
            transform = EditTransform(state[KEY_ROTATION] ?: 0, state[KEY_FLIPPED] ?: false),
            crop = state.get<FloatArray>(KEY_CROP)?.takeIf { it.size == 4 }
                ?.let { CropRect(it[0], it[1], it[2], it[3]) } ?: CropRect.FULL,
            aspect = CropAspect.fromKey(state[KEY_ASPECT]),
        )
        set(value) {
            state[KEY_ROTATION] = value.transform.rotation
            state[KEY_FLIPPED] = value.transform.flipped
            state[KEY_CROP] = floatArrayOf(value.crop.left, value.crop.top, value.crop.right, value.crop.bottom)
            state[KEY_ASPECT] = value.aspect.key
        }

    /** The color look applied to the photo, persisted with the edit. */
    var look: LookEdit
        get() {
            val effect = state.get<String>(KEY_LOOK_ID)?.let { EffectLibrary.byId(it) }
            return LookEdit(effect, state[KEY_LOOK_STRENGTH] ?: 1f)
        }
        set(value) {
            state[KEY_LOOK_ID] = value.look?.id
            state[KEY_LOOK_STRENGTH] = value.strength
        }

    /** The tilt-shift edit, persisted with the edit. */
    var tilt: TiltShiftEdit
        get() = TiltShiftEdit(
            enabled = state[KEY_TILT_ENABLED] ?: false,
            centerY = state[KEY_TILT_CENTER_Y] ?: TiltShiftEdit.DEFAULT_CENTER_Y,
            angleDeg = state[KEY_TILT_ANGLE] ?: TiltShiftEdit.DEFAULT_ANGLE_DEG,
            bandWidth = state[KEY_TILT_BAND_WIDTH] ?: TiltShiftEdit.DEFAULT_BAND_WIDTH,
            strength = state[KEY_TILT_STRENGTH] ?: TiltShiftEdit.DEFAULT_STRENGTH,
        )
        set(value) {
            state[KEY_TILT_ENABLED] = value.enabled
            state[KEY_TILT_CENTER_Y] = value.centerY
            state[KEY_TILT_ANGLE] = value.angleDeg
            state[KEY_TILT_BAND_WIDTH] = value.bandWidth
            state[KEY_TILT_STRENGTH] = value.strength
        }

    /** Whether the tilt-shift controls (and the band guide) are open. */
    var tiltPanelOpen: Boolean
        get() = state[KEY_TILT_PANEL_OPEN] ?: false
        set(value) {
            state[KEY_TILT_PANEL_OPEN] = value
        }

    private val _tiltEffect = MutableStateFlow<Bitmap?>(null)

    /** Blurred overlay for the current preview, or null while tilt-shift is off or loading. */
    val tiltEffect: StateFlow<Bitmap?> = _tiltEffect.asStateFlow()

    /** Decodes a screen-sized preview of [uri] once; later calls (after rotation) are no-ops. */
    fun load(uri: Uri, maxDimension: Int) {
        if (source != null) return
        source = uri
        viewModelScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                BitmapDecoding.decode(getApplication<Application>().contentResolver, uri, maxDimension)
            }
            previewBitmap = bitmap
            _preview.value = bitmap?.let { Preview.Ready(it) } ?: Preview.Failed
        }
    }

    /**
     * Re-renders the preview tilt-shift overlay for the current preview, edit and tilt
     * settings. Rapid calls are debounced; [immediate] skips the delay (e.g. at the end
     * of a drag or slider change). Call from the main thread.
     */
    fun requestTiltPreview(immediate: Boolean = false) {
        tiltRenderJob?.cancel()
        val bitmap = previewBitmap
        val tiltSnapshot = tilt
        if (bitmap == null || tiltSnapshot.changesNothing) {
            _tiltEffect.value = null
            return
        }
        val transform = edit.transform
        tiltRenderJob = viewModelScope.launch {
            if (!immediate) delay(TILT_PREVIEW_DEBOUNCE_MS)
            val effect = withContext(Dispatchers.Default) {
                tiltRenderMutex.withLock {
                    TiltShiftRenderer.renderPreviewEffect(bitmap, transform, tiltSnapshot)
                }
            }
            _tiltEffect.value = effect
        }
    }

    /**
     * Moves the tilt-shift clear band onto the main subject of the preview (largest
     * face, else largest object). Returns false when nothing was found or the band was
     * changed meanwhile; the caller should then refresh the UI and preview.
     */
    suspend fun autoAlignTiltShift(): Boolean {
        val bitmap = previewBitmap ?: return false
        val editSnapshot = edit
        val tiltSnapshot = tilt
        if (!tiltSnapshot.enabled) return false
        val centerY = withContext(Dispatchers.Default) {
            TiltShiftAutoFocus.findCenterY(bitmap, editSnapshot.transform, editSnapshot.crop)
        } ?: return false
        if (!tilt.enabled || tilt.centerY != tiltSnapshot.centerY) return false
        tilt = tilt.copy(centerY = centerY)
        return true
    }

    /** Renders and saves the current edit as a new photo. Ignored while a save is running. */
    fun save() {
        val uri = source ?: return
        if (_saveState.value == SaveState.Saving) return
        _saveState.value = SaveState.Saving
        val snapshot = edit
        val lookSnapshot = look
        val tiltSnapshot = tilt
        viewModelScope.launch {
            _saveState.value = try {
                SaveState.Saved(withContext(Dispatchers.IO) { saver.save(uri, snapshot, lookSnapshot, tiltSnapshot) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                // An Error, not an Exception: without this the coroutine would crash the process.
                Log.w(TAG, "Out of memory saving edited copy of $uri", e)
                SaveState.Failed
            } catch (e: Exception) {
                // Decode/encode/MediaStore failures (including OOM-adjacent decode nulls) end here.
                Log.w(TAG, "Saving edited copy of $uri failed", e)
                SaveState.Failed
            }
        }
    }

    /** Acknowledges a failure once the UI has reported it. */
    fun clearFailure() {
        if (_saveState.value == SaveState.Failed) _saveState.value = SaveState.Idle
    }

    private companion object {
        const val TAG = "PhotoEditor"
        const val KEY_ROTATION = "edit_rotation"
        const val KEY_FLIPPED = "edit_flipped"
        const val KEY_CROP = "edit_crop"
        const val KEY_ASPECT = "edit_aspect"
        const val KEY_LOOK_ID = "edit_look_id"
        const val KEY_LOOK_STRENGTH = "edit_look_strength"
        const val KEY_TILT_ENABLED = "edit_tilt_enabled"
        const val KEY_TILT_CENTER_Y = "edit_tilt_center_y"
        const val KEY_TILT_ANGLE = "edit_tilt_angle"
        const val KEY_TILT_BAND_WIDTH = "edit_tilt_band_width"
        const val KEY_TILT_STRENGTH = "edit_tilt_strength"
        const val KEY_TILT_PANEL_OPEN = "edit_tilt_panel_open"
        const val TILT_PREVIEW_DEBOUNCE_MS = 80L
    }
}
