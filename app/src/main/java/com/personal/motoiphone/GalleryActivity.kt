package com.personal.motoiphone

import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.personal.motoiphone.databinding.ActivityGalleryBinding
import com.personal.motoiphone.databinding.ItemThumbBinding
import java.util.concurrent.Executors

/** Grid of everything the app has saved. Tap an item to open it. */
class GalleryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGalleryBinding
    private val loader = Executors.newFixedThreadPool(3)
    private val adapter = Adapter()
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGalleryBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.backButton.setOnClickListener { finish() }
        binding.grid.layoutManager = GridLayoutManager(this, 3)
        binding.grid.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onDestroy() {
        loader.shutdownNow()
        super.onDestroy()
    }

    private fun reload() {
        loader.execute {
            val items = MotoMedia.list(this)
            runOnUiThread {
                adapter.submit(items)
                binding.emptyText.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    /** Thumbnail for one item: a cached bitmap, or a fresh decode (photo) or first frame (video). */
    private fun thumbnail(item: MediaItem): Bitmap? {
        val key = item.uri.toString()
        cache.get(key)?.let { return it }
        val bmp = try {
            if (item.isVideo) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(this, item.uri)
                    retriever.getFrameAtTime(0)
                } finally {
                    retriever.release()
                }
            } else {
                MotoMedia.decodeSampled(this, item.uri, 256)
            }
        } catch (e: Exception) {
            null
        }
        bmp?.let { cache.put(key, it) }
        return bmp
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        private var items: List<MediaItem> = emptyList()

        fun submit(list: List<MediaItem>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(ItemThumbBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            val key = item.uri.toString()
            holder.image.setImageBitmap(null)
            holder.image.tag = key
            holder.badge.text = if (item.isVideo) "VIDEO" else "LIVE"
            holder.badge.visibility = if (item.isVideo || item.liveVideo != null) View.VISIBLE else View.GONE
            holder.itemView.setOnClickListener {
                startActivity(
                    Intent(this@GalleryActivity, ViewerActivity::class.java)
                        .putExtra(ViewerActivity.EXTRA_URI, key)
                        .putExtra(ViewerActivity.EXTRA_IS_VIDEO, item.isVideo)
                        .putExtra(ViewerActivity.EXTRA_LIVE_URI, item.liveVideo?.toString())
                )
            }
            loader.execute {
                val bmp = thumbnail(item)
                runOnUiThread {
                    // Only set it if this holder still shows the same item (views get recycled).
                    if (holder.image.tag == key) holder.image.setImageBitmap(bmp)
                }
            }
        }
    }

    class Holder(binding: ItemThumbBinding) : RecyclerView.ViewHolder(binding.root) {
        val image: ImageView = binding.thumb
        val badge: TextView = binding.videoBadge
    }
}
