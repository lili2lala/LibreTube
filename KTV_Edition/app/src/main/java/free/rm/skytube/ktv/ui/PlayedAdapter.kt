package free.rm.skytube.ktv.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import free.rm.skytube.R
import free.rm.skytube.databinding.ItemKtvQueuePlayedBinding
import free.rm.skytube.ktv.model.KtvVideoItem
import free.rm.skytube.ktv.playback.PlayedEntry

/**
 * Adapter for the right-side 已播 (Played) chronological list with manual Replay action.
 */
class PlayedAdapter(
    private val onReplayClick: (KtvVideoItem) -> Unit
) : ListAdapter<PlayedEntry, PlayedAdapter.PlayedViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PlayedViewHolder {
        val binding = ItemKtvQueuePlayedBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return PlayedViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PlayedViewHolder, position: Int) {
        holder.bind(getItem(position), position + 1)
    }

    inner class PlayedViewHolder(
        private val binding: ItemKtvQueuePlayedBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(entry: PlayedEntry, chronologicalOrder: Int) {
            val video = entry.video
            binding.tvPlayedIndex.text = chronologicalOrder.toString()
            binding.tvPlayedTitle.text = video.title
            binding.tvPlayedMeta.text = buildString {
                if (video.durationText.isNotEmpty()) {
                    append(video.durationText)
                }
                if (video.channelName.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(video.channelName)
                }
            }

            binding.btnReplay.setOnClickListener {
                onReplayClick(video)
            }

            Glide.with(binding.ivPlayedThumbnail.context)
                .load(video.thumbnailUrl)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .placeholder(R.color.ktv_thumbnail_placeholder)
                .error(R.color.ktv_thumbnail_placeholder)
                .centerCrop()
                .into(binding.ivPlayedThumbnail)
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<PlayedEntry>() {
        override fun areItemsTheSame(oldItem: PlayedEntry, newItem: PlayedEntry): Boolean {
            return oldItem.entryId == newItem.entryId
        }

        override fun areContentsTheSame(oldItem: PlayedEntry, newItem: PlayedEntry): Boolean {
            return oldItem == newItem
        }
    }
}
