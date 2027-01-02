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
import com.customcamera.app.coach.effects.EffectLibrary
import com.customcamera.app.coach.effects.LookEdit
import com.customcamera.app.coach.effects.TiltShiftEdit
import com.customcamera.app.core.CropAspect
import com.customcamera.app.core.PhotoEdit
import com.customcamera.app.databinding.ActivityPhotoEditorBinding
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import kotlinx.coroutines.launch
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
        binding.flipButton.setOnClickListener { flipPhoto() }
        binding.resetButton.setOnClickListener {
            binding.cropView.reset()
            viewModel.look = LookEdit()
            viewModel.tilt = TiltShiftEdit()
            viewModel.tiltPanelOpen = false
            applyLookToPreview()
            applyTiltToUi()
            viewModel.requestTiltPreview(immediate = true)
            syncControls(binding.cropView.edit)
        }
        buildAspectChips()
        buildLookChips()
        setupCompare()
        setupLookStrength()
        setupTilt()

        binding.cropView.edit = viewModel.edit
        binding.cropView.onEditChanged = { edit ->
            viewModel.edit = edit
            syncControls(edit)
            viewModel.requestTiltPreview()
        }
        binding.cropView.onTiltChanged = { tilt ->
            viewModel.tilt = tilt
            syncControls(binding.cropView.edit)
            viewModel.requestTiltPreview()
        }
        binding.cropView.onTiltChangeFinished = {
            applyTiltToUi()
            viewModel.requestTiltPreview(immediate = true)
        }
        applyLookToPreview()
        applyTiltToUi()
        syncControls(viewModel.edit)

        val metrics = resources.displayMetrics
        viewModel.load(source, maxOf(metrics.widthPixels, metrics.heightPixels))
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.preview.collect(::renderPreview) }
                launch { viewModel.saveState.collect(::renderSaveState) }
                launch { viewModel.tiltEffect.collect(::renderTiltEffect) }
            }
        }
    }

    /** Mirrors the photo; the tilt-shift band angle mirrors with it so it stays on the content. */
    private fun flipPhoto() {
        val tilt = viewModel.tilt
        binding.cropView.flipHorizontally()
        if (tilt.enabled) {
            viewModel.tilt = tilt.copy(angleDeg = -tilt.angleDeg)
            applyTiltToUi()
            viewModel.requestTiltPreview()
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

    private fun setupTilt() {
        binding.tiltShiftButton.setOnClickListener { onTiltShiftClicked() }
        binding.tiltAutoFocusButton.setOnClickListener {
            lifecycleScope.launch {
                val aligned = viewModel.autoAlignTiltShift()
                if (aligned) {
                    applyTiltToUi()
                    viewModel.requestTiltPreview(immediate = true)
                } else {
                    Toast.makeText(this@PhotoEditorActivity, R.string.editor_tilt_no_subject, Toast.LENGTH_SHORT).show()
                }
            }
        }
        binding.tiltRemoveButton.setOnClickListener {
            viewModel.tilt = TiltShiftEdit()
            viewModel.tiltPanelOpen = false
            applyTiltToUi()
            viewModel.requestTiltPreview(immediate = true)
            syncControls(binding.cropView.edit)
        }
        binding.tiltStrengthSlider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            viewModel.tilt = viewModel.tilt.copy(strength = value / 100f)
            binding.cropView.setTilt(viewModel.tilt)
            viewModel.requestTiltPreview()
            syncControls(binding.cropView.edit)
        }
        binding.tiltWidthSlider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val crop = viewModel.edit.crop
            val width = (value / 100f * crop.height).coerceIn(TiltShiftEdit.MIN_BAND_WIDTH, TiltShiftEdit.MAX_BAND_WIDTH)
            viewModel.tilt = viewModel.tilt.copy(bandWidth = width)
            binding.cropView.setTilt(viewModel.tilt)
            viewModel.requestTiltPreview()
            syncControls(binding.cropView.edit)
        }
        binding.tiltAngleSlider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            viewModel.tilt = viewModel.tilt.copy(angleDeg = value)
            binding.cropView.setTilt(viewModel.tilt)
            viewModel.requestTiltPreview()
            syncControls(binding.cropView.edit)
        }
        for (slider in listOf(binding.tiltStrengthSlider, binding.tiltWidthSlider, binding.tiltAngleSlider)) {
            slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) = Unit
                override fun onStopTrackingTouch(slider: Slider) {
                    viewModel.requestTiltPreview(immediate = true)
                }
            })
        }
    }

    private fun onTiltShiftClicked() {
        if (viewModel.tiltPanelOpen) {
            viewModel.tiltPanelOpen = false
            applyTiltToUi()
        } else {
            viewModel.tiltPanelOpen = true
            if (!viewModel.tilt.enabled) {
                viewModel.tilt = TiltShiftEdit.forCrop(viewModel.edit.crop)
                applyTiltToUi()
                viewModel.requestTiltPreview()
                // Align to the main subject once on first enable; keep the crop centre if none.
                lifecycleScope.launch {
                    if (viewModel.autoAlignTiltShift()) {
                        applyTiltToUi()
                        viewModel.requestTiltPreview(immediate = true)
                    }
                }
            } else {
                applyTiltToUi()
            }
        }
        syncControls(binding.cropView.edit)
    }

    /** Reflects the tilt state in the preview view, panel visibility, button label and sliders. */
    private fun applyTiltToUi() {
        val tilt = viewModel.tilt
        val open = viewModel.tiltPanelOpen && tilt.enabled
        binding.cropView.setTilt(tilt)
        binding.cropView.setTiltGuideVisible(open)
        binding.tiltShiftButton.text = getString(if (open) R.string.editor_tilt_done else R.string.editor_tilt)
        binding.tiltPanel.isVisible = open
        binding.aspectChips.isVisible = !open
        if (tilt.enabled) {
            setSliderValue(binding.tiltStrengthSlider, (tilt.strength * 100f).roundToInt().coerceIn(0, 100).toFloat(), 5f)
            val crop = viewModel.edit.crop
            val widthPct = if (crop.height > 0f) tilt.bandWidth / crop.height * 100f else 12f
            setSliderValue(binding.tiltWidthSlider, widthPct.coerceIn(4f, 60f), 1f)
            setSliderValue(binding.tiltAngleSlider, tilt.angleDeg.coerceIn(-45f, 45f), 1f)
        }
    }

    /** Sets a slider without firing its user-change logic, snapping to [step]. */
    private fun setSliderValue(slider: Slider, value: Float, step: Float) {
        val snapped = (slider.valueFrom + ((value - slider.valueFrom) / step).roundToInt() * step)
            .coerceIn(slider.valueFrom, slider.valueTo)
        if (slider.value != snapped) slider.value = snapped
    }

    /** Hold to see the photo without its color look or tilt-shift effect. */
    private fun setupCompare() {
        binding.compareButton.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    previewSource ?: return@setOnTouchListener false
                    binding.cropView.showOriginal = true
                    v.isPressed = true
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    binding.cropView.showOriginal = false
                    v.isPressed = false
                    if (event.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                    true
                }
                else -> false
            }
        }
    }

    /** Reflects [edit] in the chips, Reset/Save enablement and the back guard. */
    private fun syncControls(edit: PhotoEdit) {
        chips[edit.aspect]?.takeUnless { it.isChecked }?.isChecked = true
        val saving = viewModel.saveState.value == PhotoEditorViewModel.SaveState.Saving
        val visualChanged = !viewModel.look.changesNothing || !viewModel.tilt.changesNothing
        val changed = !edit.isNoOp || edit.aspect != CropAspect.FREE || visualChanged || viewModel.tilt.enabled
        binding.resetButton.isEnabled = changed && !saving
        binding.saveButton.isEnabled = (!edit.isNoOp || visualChanged) && binding.cropView.hasImage && !saving
        binding.compareButton.isEnabled = visualChanged && !saving
        backGuard.isEnabled = saving || !edit.isNoOp || visualChanged || viewModel.tilt.enabled
    }

    private fun renderPreview(preview: PhotoEditorViewModel.Preview) {
        binding.loading.isVisible = preview == PhotoEditorViewModel.Preview.Loading
        when (preview) {
            is PhotoEditorViewModel.Preview.Ready -> {
                previewSource = preview.bitmap
                binding.cropView.setImage(preview.bitmap)
                applyLookToPreview()
                applyTiltToUi()
                viewModel.requestTiltPreview(immediate = true)
                syncControls(binding.cropView.edit)
            }
            PhotoEditorViewModel.Preview.Failed -> {
                Toast.makeText(this, R.string.editor_load_failed, Toast.LENGTH_SHORT).show()
                finish()
            }
            PhotoEditorViewModel.Preview.Loading -> Unit
        }
    }

    private fun renderTiltEffect(effect: Bitmap?) {
        binding.cropView.setTiltEffect(effect)
    }

    private fun renderSaveState(state: PhotoEditorViewModel.SaveState) {
        val saving = state == PhotoEditorViewModel.SaveState.Saving
        binding.savingOverlay.isVisible = saving
        listOf(
            binding.rotateButton, binding.flipButton, binding.aspectChips, binding.cropView,
            binding.lookChips, binding.compareButton, binding.lookStrengthSlider,
            binding.tiltShiftButton, binding.tiltPanel, binding.tiltAutoFocusButton,
            binding.tiltRemoveButton, binding.tiltStrengthSlider, binding.tiltWidthSlider,
            binding.tiltAngleSlider,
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
