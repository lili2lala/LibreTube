package com.github.libretube.ktv.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.R
import com.github.libretube.databinding.ItemKtvQueuePendingBinding
import com.github.libretube.ktv.model.KtvPendingDisplayItem

/**
 * Adapter for the right-side "Pending" (待播) tab.
 *
 * Displays the currently playing song at index 0 (green highlight, "播放"/"NOW" badge, pin hidden)
 * followed by waiting songs (1, 2, 3...) with Pin-to-Top (置顶) and Delete (删除) actions.
 */
class KtvPendingQueueAdapter(
    private val onPinTop: (KtvPendingDisplayItem) -> Unit,
    private val onDelete: (KtvPendingDisplayItem) -> Unit
) : RecyclerView.Adapter<KtvPendingQueueAdapter.PendingViewHolder>() {

    private val items = ArrayList<KtvPendingDisplayItem>()

    fun submitList(newItems: List<KtvPendingDisplayItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PendingViewHolder {
        val binding = ItemKtvQueuePendingBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return PendingViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PendingViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class PendingViewHolder(
        private val binding: ItemKtvQueuePendingBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: KtvPendingDisplayItem) {
            val context = binding.root.context
            val video = item.video

            binding.tvQueueTitle.text = video.title

            val durationText = KtvResponsiveGridHelper.formatDurationSeconds(video.durationSeconds)
            val metaText = buildString {
                if (video.uploaderName.isNotBlank()) append(video.uploaderName)
                if (durationText.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(durationText)
                }
            }
            binding.tvQueueMeta.text = metaText

            if (item.isCurrentlyPlaying) {
                binding.queueItemRoot.setBackgroundResource(R.drawable.bg_ktv_queue_item_playing)
                binding.tvOrderBadge.text = context.getString(R.string.ktv_queue_badge_now)
                binding.tvOrderBadge.setTextColor(
                    ContextCompat.getColor(context, R.color.ktv_accent_playing)
                )
            } else {
                binding.queueItemRoot.setBackgroundResource(R.drawable.bg_ktv_queue_item)
                binding.tvOrderBadge.text = item.waitingIndex.toString()
                binding.tvOrderBadge.setTextColor(
                    ContextCompat.getColor(context, R.color.ktv_accent_secondary)
                )
            }

            // Pin-to-top only shown for waiting songs (hidden on currently playing item).
            binding.btnPinTop.isVisible = !item.isCurrentlyPlaying
            binding.btnPinTop.isEnabled = item.canPinToTop
            binding.btnPinTop.alpha = if (item.canPinToTop) 1.0f else 0.30f
            binding.btnPinTop.setOnClickListener {
                if (item.canPinToTop) onPinTop(item)
            }

            binding.btnDelete.setOnClickListener {
                onDelete(item)
            }

            KtvResponsiveGridHelper.loadThumbnail(video.thumbnailUrl, binding.ivQueueThumbnail)
        }
    }
}
