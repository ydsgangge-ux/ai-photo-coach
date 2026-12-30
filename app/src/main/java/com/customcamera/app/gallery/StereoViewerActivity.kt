package com.customcamera.app.gallery

import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.customcamera.app.R
import com.customcamera.app.coach.stereo.StereoGenerator
import com.customcamera.app.databinding.ActivityStereoViewerBinding
import com.customcamera.app.util.BitmapDecoding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Date

/**
 * Shows a side-by-side pseudo-stereo version of one photo. The user can adjust the
 * parallax, swap the halves for cross-eye viewing and save the SBS image.
 */
class StereoViewerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStereoViewerBinding
    private var source: Bitmap? = null
    private var sbs: Bitmap? = null
    private var swapped = false
    private var chromeVisible = true
    private var generateJob: Job? = null
    private var fraction = StereoGenerator.DEFAULT_PARALLAX

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data ?: run {
            finish()
            return
        }
        binding = ActivityStereoViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            binding.topBar.updatePadding(top = bars.top, left = bars.left, right = bars.right)
            binding.bottomBar.updatePadding(left = 20.dp + bars.left, right = 20.dp + bars.right, bottom = bars.bottom + 12.dp)
            insets
        }

        binding.backButton.setOnClickListener { finish() }
        binding.parallaxSlider.value = (fraction * 1000f).coerceIn(4f, 35f)
        binding.parallaxSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                fraction = value / 1000f
                scheduleGenerate()
            }
        }
        binding.swapButton.setOnClickListener { toggleSwap() }
        binding.saveButton.setOnClickListener { saveSbs() }
        // Tap the image or the text/empty parts of the bars to hide the controls for viewing.
        binding.stereoImage.setOnClickListener { toggleChrome() }
        binding.topBar.setOnClickListener { toggleChrome() }
        binding.bottomBar.setOnClickListener { toggleChrome() }

        binding.stereoLoading.isVisible = true
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) { BitmapDecoding.decode(contentResolver, uri, 1600) }
            if (bitmap == null) {
                Toast.makeText(this@StereoViewerActivity, R.string.stereo_failed, Toast.LENGTH_LONG).show()
                finish()
                return@launch
            }
            source = bitmap
            scheduleGenerate()
        }
    }

    /** Hides the title, hint and sliders so the SBS image can use the whole screen. */
    private fun toggleChrome() {
        chromeVisible = !chromeVisible
        listOf(binding.topBar, binding.bottomBar).forEach { bar ->
            bar.animate().cancel()
            if (chromeVisible) {
                bar.isVisible = true
                bar.animate().alpha(1f).setDuration(160).start()
            } else {
                bar.animate().alpha(0f).setDuration(160).withEndAction {
                    if (!chromeVisible) bar.isVisible = false
                }.start()
            }
        }
        WindowInsetsControllerCompat(window, binding.root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (chromeVisible) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun scheduleGenerate() {
        generateJob?.cancel()
        generateJob = lifecycleScope.launch {
            delay(100)
            val bitmap = source ?: return@launch
            binding.stereoLoading.isVisible = true
            val out = withContext(Dispatchers.IO) { StereoGenerator.generate(bitmap, fraction) }
            if (isFinishing || isDestroyed) {
                out?.recycle()
                return@launch
            }
            if (out == null) {
                binding.stereoLoading.isVisible = false
                Toast.makeText(this@StereoViewerActivity, R.string.stereo_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            showSbs(out)
        }
    }

    private fun showSbs(generated: Bitmap) {
        val shown = if (swapped) {
            StereoGenerator.swapHalves(generated).also { if (it !== generated) generated.recycle() }
        } else {
            generated
        }
        val previous = sbs
        sbs = shown
        binding.stereoImage.setImageBitmap(shown)
        binding.stereoLoading.isVisible = false
        if (previous != null && previous !== shown) previous.recycle()
    }

    private fun toggleSwap() {
        swapped = !swapped
        val current = sbs
        if (current != null) {
            val swappedBitmap = StereoGenerator.swapHalves(current)
            sbs = swappedBitmap
            binding.stereoImage.setImageBitmap(swappedBitmap)
            current.recycle()
        }
        binding.swapButton.setText(if (swapped) R.string.stereo_swap_back else R.string.stereo_swap)
    }

    private fun saveSbs() {
        val bitmap = sbs ?: return
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val target = MediaStoreHelper.stereoTarget(Date())
                    MediaStoreHelper.publish(contentResolver, target) { out ->
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                            throw IOException("JPEG encoding failed")
                        }
                    }
                    true
                } catch (e: Exception) {
                    false
                }
            }
            Toast.makeText(
                this@StereoViewerActivity,
                if (ok) R.string.stereo_saved else R.string.stereo_save_failed,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        generateJob?.cancel()
        if (::binding.isInitialized) binding.stereoImage.setImageDrawable(null)
        sbs?.recycle()
        sbs = null
        // The source may still be read by an in-flight generator on the IO dispatcher; let GC reclaim it.
        source = null
    }

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()

    companion object {
        fun intent(context: android.content.Context, uri: android.net.Uri): android.content.Intent =
            android.content.Intent(context, StereoViewerActivity::class.java).setData(uri)
    }
}
