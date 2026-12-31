package com.customcamera.app.gallery

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.customcamera.app.R
import com.customcamera.app.core.MediaNaming
import com.customcamera.app.core.TimeFormat
import com.customcamera.app.databinding.ActivityGalleryBinding
import com.customcamera.app.databinding.ItemGalleryBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.DateFormat
import java.util.Date

/** Grid of the app's own captures, newest first. */
class GalleryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGalleryBinding
    private val repository by lazy { MediaRepository.get(this) }
    private lateinit var adapter: GalleryAdapter
    private var importing = false

    private val importVideoLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importVideo(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGalleryBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.inflateMenu(R.menu.menu_gallery)
        binding.toolbar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.action_import_video -> {
                    importVideoLauncher.launch(arrayOf("video/*"))
                    true
                }
                else -> false
            }
        }

        val minCell = resources.displayMetrics.density * MIN_CELL_DP
        val span = (resources.displayMetrics.widthPixels / minCell).toInt().coerceIn(3, 8)
        val thumbPx = resources.displayMetrics.widthPixels / span
        adapter = GalleryAdapter(repository, thumbPx, lifecycleScope) { item ->
            startActivity(Intent(this, MediaViewerActivity::class.java).setData(item.uri))
        }
        binding.grid.layoutManager = GridLayoutManager(this, span)
        binding.grid.adapter = adapter
        binding.grid.setHasFixedSize(true)
        // Edge-to-edge (enforced at targetSdk 35+): the app bar takes the top inset via
        // fitsSystemWindows; side insets (landscape nav bar, cutout) go to the toolbar and
        // grid, the bottom one to the grid so the last row scrolls clear of the nav bar.
        val basePadding = binding.grid.paddingBottom
        // On the grid, not the root: CoordinatorLayout installs its own root listener to
        // dispatch insets to the fitsSystemWindows app bar.
        ViewCompat.setOnApplyWindowInsetsListener(binding.grid) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            binding.toolbar.updatePadding(left = bars.left, right = bars.right)
            binding.grid.updatePadding(
                left = basePadding + bars.left, right = basePadding + bars.right, bottom = basePadding + bars.bottom,
            )
            insets
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                reload()
                @OptIn(kotlinx.coroutines.FlowPreview::class)
                repository.changes().debounce(300).collect { reload() }
            }
        }
    }

    private fun importVideo(uri: android.net.Uri) {
        if (importing) return
        importing = true
        Toast.makeText(this, R.string.gallery_importing, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    MediaStoreHelper.publish(
                        contentResolver,
                        MediaStoreHelper.target(MediaNaming.Kind.VIDEO, Date()),
                    ) { out ->
                        contentResolver.openInputStream(uri)?.use { it.copyTo(out) }
                            ?: throw IOException("Cannot open " + uri)
                    }
                }
            }
            importing = false
            val saved = result.getOrNull()
            if (saved != null) {
                Toast.makeText(this@GalleryActivity, R.string.gallery_import_done, Toast.LENGTH_SHORT).show()
                startActivity(Intent(this@GalleryActivity, MediaViewerActivity::class.java).setData(saved))
            } else {
                Toast.makeText(this@GalleryActivity, R.string.gallery_import_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private suspend fun reload() {
        val items = repository.loadAll()
        adapter.submitList(items)
        binding.emptyState.isVisible = items.isEmpty()
        binding.toolbar.subtitle = if (items.isEmpty()) null else resources.getQuantityString(R.plurals.gallery_count, items.size, items.size)
    }

    companion object {
        private const val MIN_CELL_DP = 110
    }
}

/** FrameLayout that is always as tall as it is wide (grid cells). */
class SquareFrameLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = super.onMeasure(widthMeasureSpec, widthMeasureSpec)
}

private class GalleryAdapter(
    private val repository: MediaRepository,
    private val thumbPx: Int,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val onClick: (MediaItem) -> Unit,
) : ListAdapter<MediaItem, GalleryAdapter.Holder>(Diff) {

    inner class Holder(val binding: ItemGalleryBinding) : RecyclerView.ViewHolder(binding.root) {
        var job: Job? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemGalleryBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = getItem(position)
        val b = holder.binding
        b.image.setImageDrawable(null)
        b.videoBadge.isVisible = item.isVideo
        b.duration.text = TimeFormat.videoBadge(item.durationMs)
        b.root.contentDescription = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.dateTaken))
        b.root.setOnClickListener { onClick(item) }
        holder.job?.cancel()
        holder.job = scope.launch {
            repository.thumbnail(item, thumbPx)?.let { b.image.setImageBitmap(it) }
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.job?.cancel()
        holder.binding.image.setImageDrawable(null)
    }

    private object Diff : DiffUtil.ItemCallback<MediaItem>() {
        override fun areItemsTheSame(a: MediaItem, b: MediaItem) = a.uri == b.uri
        override fun areContentsTheSame(a: MediaItem, b: MediaItem) = a == b
    }
}
