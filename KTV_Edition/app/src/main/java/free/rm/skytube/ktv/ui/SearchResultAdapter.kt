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
import free.rm.skytube.databinding.ItemKtvVideoCardBinding
import free.rm.skytube.ktv.model.KtvVideoItem

/**
 * Responsive KTV search result card adapter using DiffUtil and Glide.
 */
class SearchResultAdapter(
    private val onVideoClicked: (KtvVideoItem) -> Unit
) : ListAdapter<KtvVideoItem, SearchResultAdapter.VideoCardViewHolder>(DiffCallback) {

    private var activeVideoId: String? = null

    fun setActiveVideoId(videoId: String?) {
        val previous = activeVideoId
        if (previous == videoId) return
        activeVideoId = videoId
        currentList.forEachIndexed { index, item ->
            if (item.videoId == previous || item.videoId == videoId) {
                notifyItemChanged(index)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoCardViewHolder {
        val binding = ItemKtvVideoCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return VideoCardViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VideoCardViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class VideoCardViewHolder(
        private val binding: ItemKtvVideoCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: KtvVideoItem) {
            val context = binding.root.context
            binding.tvTitle.text = item.title
            binding.tvChannelName.text = item.channelName

            if (item.durationText.isNotEmpty()) {
                binding.tvDuration.visibility = View.VISIBLE
                binding.tvDuration.text = item.durationText
                binding.tvDuration.setBackgroundResource(
                    if (item.isLiveStream) R.drawable.bg_ktv_badge_live
                    else R.drawable.bg_ktv_badge_duration
                )
            } else {
                binding.tvDuration.visibility = View.GONE
            }

            val isPlayingThis = item.videoId.isNotEmpty() && item.videoId == activeVideoId
            binding.cardRoot.setCardBackgroundColor(
                ContextCompat.getColor(
                    context,
                    if (isPlayingThis) R.color.ktv_bg_card_stroke else R.color.ktv_bg_card
                )
            )

            Glide.with(binding.ivThumbnail.context)
                .load(item.thumbnailUrl)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .placeholder(R.color.ktv_thumbnail_placeholder)
                .error(R.color.ktv_thumbnail_placeholder)
                .centerCrop()
                .into(binding.ivThumbnail)

            binding.cardRoot.setOnClickListener {
                onVideoClicked(item)
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<KtvVideoItem>() {
        override fun areItemsTheSame(oldItem: KtvVideoItem, newItem: KtvVideoItem): Boolean {
            return oldItem.videoId == newItem.videoId
        }

        override fun areContentsTheSame(oldItem: KtvVideoItem, newItem: KtvVideoItem): Boolean {
            return oldItem == newItem
        }
    }
}
