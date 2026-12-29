package com.customcamera.app.gallery

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.customcamera.app.R
import com.customcamera.app.coach.effects.BeautyEdit
import com.customcamera.app.coach.effects.BeautyProcessor
import com.customcamera.app.coach.effects.EffectLibrary
import com.customcamera.app.coach.effects.LookEdit
import com.customcamera.app.core.CropAspect
import com.customcamera.app.core.PhotoEdit
import com.customcamera.app.databinding.ActivityPhotoEditorBinding
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.EnumMap
import kotlin.math.roundToInt

/**
 * Non-destructive crop / rotate / flip editor for one photo. Launch with
 * [intent] (the photo's content Uri as data). On success the activity finishes
 * with RESULT_OK and the NEW photo's Uri as result data; the original is never
 * modified.
 */
class PhotoEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPhotoEditorBinding
    private val viewModel: PhotoEditorViewModel by viewModels()
    private val chips = EnumMap<CropAspect, Chip>(CropAspect::class.java)
    private val lookChips = mutableListOf<Chip>()
    private var previewSource: Bitmap? = null
    private var previewBeautyBitmap: Bitmap? = null
    private var beautyJob: Job? = null

    /** Confirms before throwing away a non-trivial edit; swallows Back while saving. */
    private val backGuard = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (viewModel.saveState.value == PhotoEditorViewModel.SaveState.Saving) return
            MaterialAlertDialogBuilder(this@PhotoEditorActivity)
                .setTitle(R.string.editor_discard_title)
                .setMessage(R.string.editor_discard_body)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.editor_discard) { _, _ -> finish() }
                .show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = intent.data ?: run {
            finish()
            return
        }
        binding = ActivityPhotoEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyInsets()

        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        onBackPressedDispatcher.addCallback(this, backGuard)
        binding.saveButton.setOnClickListener { viewModel.save() }
        binding.rotateButton.setOnClickListener { binding.cropView.rotateClockwise() }
        binding.flipButton.setOnClickListener { binding.cropView.flipHorizontally() }
        binding.resetButton.setOnClickListener {
            binding.cropView.reset()
            viewModel.look = LookEdit()
            viewModel.beauty = BeautyEdit()
            applyLookToPreview()
            syncBeautySliders()
            renderBeautyPreview()
            syncControls(binding.cropView.edit)
        }
        buildAspectChips()
        buildLookChips()
        setupCompare()
        setupLookStrength()
        setupBeauty()

        binding.cropView.edit = viewModel.edit
        binding.cropView.onEditChanged = { edit ->
            viewModel.edit = edit
            syncControls(edit)
        }
        applyLookToPreview()
        syncControls(viewModel.edit)

        val metrics = resources.displayMetrics
        viewModel.load(source, maxOf(metrics.widthPixels, metrics.heightPixels))
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.preview.collect(::renderPreview) }
                launch { viewModel.saveState.collect(::renderSaveState) }
            }
        }
    }

    /**
     * Edge-to-edge: the toolbar takes the status bar / cutout. Portrait: the tools
     * below the photo take the nav bar. Landscape (`layout-land`, tools in a column
     * on the end side): the crop area takes the start and bottom edges, the column
     * the end and bottom edges.
     */
    private fun applyInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val sidePanel = resources.getBoolean(R.bool.editor_side_panel)
        val rtl = binding.root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val cropPadding = resources.getDimensionPixelSize(R.dimen.editor_crop_padding)
        val panel = binding.bottomPanel
        val panelBase = intArrayOf(panel.paddingLeft, panel.paddingRight, panel.paddingBottom)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            binding.toolbar.updatePadding(top = bars.top, left = bars.left, right = bars.right)
            if (sidePanel) {
                // The panel sits on the end side: right in LTR, left in RTL.
                val cropLeft = if (rtl) 0 else bars.left
                val cropRight = if (rtl) bars.right else 0
                binding.cropView.updatePadding(
                    left = cropPadding + cropLeft, right = cropPadding + cropRight, bottom = cropPadding + bars.bottom,
                )
                panel.updatePadding(
                    left = panelBase[0] + (bars.left - cropLeft), right = panelBase[1] + (bars.right - cropRight),
                    bottom = panelBase[2] + bars.bottom,
                )
            } else {
                binding.cropView.updatePadding(left = cropPadding + bars.left, right = cropPadding + bars.right)
                panel.updatePadding(left = bars.left, right = bars.right, bottom = panelBase[2] + bars.bottom)
            }
            insets
        }
    }

    private fun buildAspectChips() {
        val inflater = LayoutInflater.from(this)
        for (aspect in CropAspect.entries) {
            val chip = inflater.inflate(R.layout.item_aspect_chip, binding.aspectChips, false) as Chip
            chip.id = View.generateViewId()
            chip.tag = aspect
            chip.text = when (aspect) {
                CropAspect.FREE -> getString(R.string.editor_aspect_free)
                CropAspect.ORIGINAL -> getString(R.string.editor_aspect_original)
                else -> aspect.key
            }
            chip.contentDescription = getString(R.string.cd_aspect, chip.text)
            binding.aspectChips.addView(chip)
            chips[aspect] = chip
        }
        binding.aspectChips.setOnCheckedStateChangeListener { group, checkedIds ->
            val aspect = checkedIds.firstOrNull()?.let { group.findViewById<Chip>(it)?.tag as? CropAspect }
                ?: return@setOnCheckedStateChangeListener
            // Rotation updates the chip to match the edit; only a user choice refits the crop.
            if (aspect != binding.cropView.edit.aspect) binding.cropView.setAspect(aspect)
        }
    }

    private fun buildLookChips() {
        val inflater = LayoutInflater.from(this)
        binding.lookChips.setSingleSelection(true)
        binding.lookChips.setSelectionRequired(true)
        val ids = listOf(EffectLibrary.NONE_ID) + EffectLibrary.effects.map { it.id }
        for (id in ids) {
            val chip = inflater.inflate(R.layout.item_aspect_chip, binding.lookChips, false) as Chip
            chip.id = View.generateViewId()
            chip.tag = id
            chip.text = getString(EffectLibrary.nameRes(id))
            chip.contentDescription = chip.text
            binding.lookChips.addView(chip)
            lookChips += chip
        }
        binding.lookChips.setOnCheckedStateChangeListener { group, checkedIds ->
            val id = checkedIds.firstOrNull()?.let { group.findViewById<Chip>(it)?.tag as? String }
                ?: return@setOnCheckedStateChangeListener
            selectLook(id)
        }
    }

    private fun selectLook(id: String) {
        val effect = EffectLibrary.byId(id)
        val current = viewModel.look
        if (current.look?.id == effect?.id) return
        viewModel.look = current.copy(look = effect)
        applyLookToPreview()
        syncControls(binding.cropView.edit)
    }

    /** Shows the current look on the preview, in the strength slider and in the chips. */
    private fun applyLookToPreview() {
        val look = viewModel.look
        binding.cropView.setLook(if (look.changesNothing) null else look.matrix)
        binding.lookStrengthRow.isVisible = look.look != null
        if (look.look != null) {
            val pct = (look.strength * 100f).roundToInt().coerceIn(0, 100)
            if (binding.lookStrengthSlider.value.toInt() != pct) {
                binding.lookStrengthSlider.value = pct.toFloat()
            }
        }
        val checkedId = look.look?.id ?: EffectLibrary.NONE_ID
        for (chip in lookChips) {
            val checked = chip.tag == checkedId
            if (chip.isChecked != checked) chip.isChecked = checked
        }
    }

    private fun setupLookStrength() {
        binding.lookStrengthSlider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            viewModel.look = viewModel.look.copy(strength = value / 100f)
            binding.cropView.setLook(viewModel.look.takeIf { !it.changesNothing }?.matrix)
            syncControls(binding.cropView.edit)
        }
    }

    /** Hold to see the photo without its beauty retouch or color look. */
    private fun setupCompare() {
        binding.compareButton.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val source = previewSource ?: return@setOnTouchListener false
                    beautyJob?.cancel()
                    binding.cropView.setImage(source)
                    binding.cropView.showOriginal = true
                    v.isPressed = true
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    binding.cropView.showOriginal = false
                    binding.cropView.setImage(previewBeautyBitmap ?: previewSource)
                    v.isPressed = false
                    if (event.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                    true
                }
                else -> false
            }
        }
    }

    private fun setupBeauty() {
        binding.beautyPanel.isVisible = false
        binding.beautyToggle.setOnClickListener {
            val show = !binding.beautyPanel.isVisible
            binding.beautyPanel.isVisible = show
            binding.beautyToggle.setText(if (show) R.string.editor_beauty_hide else R.string.editor_beauty)
        }
        binding.beautyAutoButton.setOnClickListener {
            viewModel.beauty = BeautyEdit.AUTO
            syncBeautySliders()
            renderBeautyPreview()
            syncControls(binding.cropView.edit)
        }
        bindBeautySlider(binding.smoothSlider) { b, v -> b.copy(smooth = v) }
        bindBeautySlider(binding.whitenSlider) { b, v -> b.copy(whiten = v) }
        bindBeautySlider(binding.rosySlider) { b, v -> b.copy(rosy = v) }
        syncBeautySliders()
    }

    private fun bindBeautySlider(slider: Slider, update: (BeautyEdit, Float) -> BeautyEdit) {
        slider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            viewModel.beauty = update(viewModel.beauty, value / 100f)
            renderBeautyPreview()
            syncControls(binding.cropView.edit)
        }
    }

    private fun syncBeautySliders() {
        val b = viewModel.beauty
        setBeautySlider(binding.smoothSlider, b.smooth)
        setBeautySlider(binding.whitenSlider, b.whiten)
        setBeautySlider(binding.rosySlider, b.rosy)
    }

    private fun setBeautySlider(slider: Slider, value: Float) {
        val pct = (value * 100f).roundToInt().coerceIn(0, 100)
        if (slider.value.toInt() != pct) slider.value = pct.toFloat()
    }

    /** Re-renders the preview bitmap with the current beauty settings (debounced while dragging). */
    private fun renderBeautyPreview() {
        val source = previewSource ?: return
        val beauty = viewModel.beauty
        beautyJob?.cancel()
        if (beauty.changesNothing) {
            showBeautyPreview(source)
            return
        }
        beautyJob = lifecycleScope.launch {
            delay(70)
            val processed = withContext(Dispatchers.Default) { BeautyProcessor.apply(source, beauty) }
            if (!isActive) {
                if (processed !== source) processed.recycle()
                return@launch
            }
            showBeautyPreview(processed)
        }
    }

    private fun showBeautyPreview(bitmap: Bitmap) {
        val previous = previewBeautyBitmap
        binding.cropView.setImage(bitmap)
        previewBeautyBitmap = if (bitmap === previewSource) null else bitmap
        if (previous != null && previous !== previewBeautyBitmap && previous !== previewSource) {
            previous.recycle()
        }
    }

    /** Reflects [edit] in the chips, Reset/Save enablement and the back guard. */
    private fun syncControls(edit: PhotoEdit) {
        chips[edit.aspect]?.takeUnless { it.isChecked }?.isChecked = true
        val saving = viewModel.saveState.value == PhotoEditorViewModel.SaveState.Saving
        val lookChanged = !viewModel.look.changesNothing || !viewModel.beauty.changesNothing
        val changed = !edit.isNoOp || edit.aspect != CropAspect.FREE || lookChanged
        binding.resetButton.isEnabled = changed && !saving
        binding.saveButton.isEnabled = (!edit.isNoOp || lookChanged) && binding.cropView.hasImage && !saving
        binding.compareButton.isEnabled = lookChanged && !saving
        backGuard.isEnabled = saving || !edit.isNoOp || lookChanged
    }

    private fun renderPreview(preview: PhotoEditorViewModel.Preview) {
        binding.loading.isVisible = preview == PhotoEditorViewModel.Preview.Loading
        when (preview) {
            is PhotoEditorViewModel.Preview.Ready -> {
                previewSource = preview.bitmap
                showBeautyPreview(preview.bitmap)
                renderBeautyPreview()
                applyLookToPreview()
                syncControls(binding.cropView.edit)
            }
            PhotoEditorViewModel.Preview.Failed -> {
                Toast.makeText(this, R.string.editor_load_failed, Toast.LENGTH_SHORT).show()
                finish()
            }
            PhotoEditorViewModel.Preview.Loading -> Unit
        }
    }

    private fun renderSaveState(state: PhotoEditorViewModel.SaveState) {
        val saving = state == PhotoEditorViewModel.SaveState.Saving
        binding.savingOverlay.isVisible = saving
        listOf(
            binding.rotateButton, binding.flipButton, binding.aspectChips, binding.cropView,
            binding.lookChips, binding.compareButton, binding.lookStrengthSlider,
            binding.beautyToggle, binding.beautyAutoButton, binding.smoothSlider,
            binding.whitenSlider, binding.rosySlider,
        ).forEach { it.isEnabled = !saving }
        syncControls(binding.cropView.edit)
        when (state) {
            is PhotoEditorViewModel.SaveState.Saved -> {
                setResult(RESULT_OK, Intent().setData(state.uri))
                finish()
            }
            PhotoEditorViewModel.SaveState.Failed -> {
                Toast.makeText(this, R.string.editor_save_failed, Toast.LENGTH_LONG).show()
                viewModel.clearFailure()
            }
            else -> Unit
        }
    }

    /** True once the preview is decoded and shown, i.e. the editor accepts edits. */
    @get:VisibleForTesting
    val isPreviewReady: Boolean
        get() = binding.cropView.hasImage

    /** Picks an aspect preset through the same chip path a tap uses. */
    @VisibleForTesting
    fun selectAspectForTest(aspect: CropAspect) {
        chips.getValue(aspect).isChecked = true
    }

    companion object {
        /** Intent that opens the editor on the photo at [uri]. */
        fun intent(context: Context, uri: Uri): Intent =
            Intent(context, PhotoEditorActivity::class.java).setData(uri)
    }
}
