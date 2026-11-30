package com.github.libretube.ktv.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.R
import com.github.libretube.databinding.ItemKtvVideoCardBinding
import com.github.libretube.ktv.model.KtvVideo

/**
 * Multi-column video card adapter for the left KTV search & browsing grid.
 */
class KtvSearchResultAdapter(
    private val onVideoClick: (KtvVideo) -> Unit
) : RecyclerView.Adapter<KtvSearchResultAdapter.VideoCardViewHolder>() {

    private val items = ArrayList<KtvVideo>()
    private var playingVideoId: String? = null

    fun setItems(newItems: List<KtvVideo>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun appendItems(moreItems: List<KtvVideo>) {
        if (moreItems.isEmpty()) return
        val existingIds = items.mapTo(HashSet()) { it.videoId }
        val filtered = moreItems.filter { existingIds.add(it.videoId) }
        if (filtered.isEmpty()) return
        val startPos = items.size
        items.addAll(filtered)
        notifyItemRangeInserted(startPos, filtered.size)
    }

    fun setPlayingVideoId(videoId: String?) {
        if (playingVideoId == videoId) return
        val oldId = playingVideoId
        playingVideoId = videoId
        for (i in items.indices) {
            val id = items[i].videoId
            if (id == oldId || id == videoId) {
                notifyItemChanged(i)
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
        val item = items[position]
        holder.bind(item, item.videoId == playingVideoId)
    }

    override fun getItemCount(): Int = items.size

    inner class VideoCardViewHolder(
        private val binding: ItemKtvVideoCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(video: KtvVideo, isCurrentlyPlaying: Boolean) {
            val context = binding.root.context

            binding.tvTitle.text = video.title
            binding.tvChannelName.text = video.uploaderName.ifBlank { context.getString(R.string.ktv_brand_short) }

            val isLive = video.durationSeconds == null || video.durationSeconds <= 0L
            if (isLive) {
                binding.tvDuration.isVisible = true
                binding.tvDuration.text = context.getString(R.string.ktv_ed_live_badge)
                binding.tvDuration.setBackgroundResource(R.drawable.bg_ktv_badge_live)
            } else {
                val formatted = KtvResponsiveGridHelper.formatDurationSeconds(video.durationSeconds)
                binding.tvDuration.isVisible = formatted.isNotEmpty()
                binding.tvDuration.text = formatted
                binding.tvDuration.setBackgroundResource(R.drawable.bg_ktv_badge_duration)
            }

            val cardBgColor = ContextCompat.getColor(
                context,
                if (isCurrentlyPlaying) R.color.ktv_bg_card_stroke else R.color.ktv_bg_card
            )
            binding.cardRoot.setCardBackgroundColor(cardBgColor)

            KtvResponsiveGridHelper.loadThumbnail(video.thumbnailUrl, binding.ivThumbnail)

            binding.cardRoot.setOnClickListener {
                onVideoClick(video)
            }
        }
    }
}
