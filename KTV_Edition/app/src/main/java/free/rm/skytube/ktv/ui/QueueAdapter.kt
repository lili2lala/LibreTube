package free.rm.skytube.ktv.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import free.rm.skytube.R
import free.rm.skytube.databinding.ItemKtvQueuePendingBinding
import free.rm.skytube.ktv.playback.PendingDisplayItem

/**
 * Adapter for the right-side 待播 (Pending) queue list.
 * Supports Pin-to-top (excluding currently playing song) and Delete actions.
 */
class QueueAdapter(
    private val onPinTopClick: (Long) -> Unit,
    private val onDeleteClick: (Long) -> Unit
) : ListAdapter<PendingDisplayItem, QueueAdapter.PendingViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PendingViewHolder {
        val binding = ItemKtvQueuePendingBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return PendingViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PendingViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class PendingViewHolder(
        private val binding: ItemKtvQueuePendingBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: PendingDisplayItem) {
            val context = binding.root.context
            val video = item.entry.video

            binding.tvQueueTitle.text = video.title
            binding.tvQueueMeta.text = buildString {
                if (video.durationText.isNotEmpty()) {
                    append(video.durationText)
                }
                if (video.channelName.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(video.channelName)
                }
            }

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

            // Pin-to-top strictly excluded for currently playing song and already-#1 waiting song
            binding.btnPinTop.visibility = if (item.canPinToTop) View.VISIBLE else View.GONE
            binding.btnPinTop.setOnClickListener {
                onPinTopClick(item.entry.entryId)
            }

            binding.btnDelete.setOnClickListener {
                onDeleteClick(item.entry.entryId)
            }

            Glide.with(binding.ivQueueThumbnail.context)
                .load(video.thumbnailUrl)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .placeholder(R.color.ktv_thumbnail_placeholder)
                .error(R.color.ktv_thumbnail_placeholder)
                .centerCrop()
                .into(binding.ivQueueThumbnail)
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<PendingDisplayItem>() {
        override fun areItemsTheSame(oldItem: PendingDisplayItem, newItem: PendingDisplayItem): Boolean {
            return oldItem.entry.entryId == newItem.entry.entryId
        }

        override fun areContentsTheSame(oldItem: PendingDisplayItem, newItem: PendingDisplayItem): Boolean {
            return oldItem == newItem
        }
    }
}
