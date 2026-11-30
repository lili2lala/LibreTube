package com.github.libretube.ktv.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.databinding.ItemKtvQueuePlayedBinding
import com.github.libretube.ktv.model.KtvVideo

/**
 * Adapter for the right-side "Played" (已播) tab displaying songs in chronological playback order
 * with a one-tap Replay (重播) button.
 */
class KtvPlayedQueueAdapter(
    private val onReplay: (KtvVideo) -> Unit
) : RecyclerView.Adapter<KtvPlayedQueueAdapter.PlayedViewHolder>() {

    private val items = ArrayList<KtvVideo>()

    fun submitList(newItems: List<KtvVideo>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PlayedViewHolder {
        val binding = ItemKtvQueuePlayedBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return PlayedViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PlayedViewHolder, position: Int) {
        holder.bind(items[position], position + 1)
    }

    override fun getItemCount(): Int = items.size

    inner class PlayedViewHolder(
        private val binding: ItemKtvQueuePlayedBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(video: KtvVideo, displayIndex: Int) {
            binding.tvPlayedIndex.text = displayIndex.toString()
            binding.tvPlayedTitle.text = video.title

            val durationText = KtvResponsiveGridHelper.formatDurationSeconds(video.durationSeconds)
            val metaText = buildString {
                if (video.uploaderName.isNotBlank()) append(video.uploaderName)
                if (durationText.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(durationText)
                }
            }
            binding.tvPlayedMeta.text = metaText

            KtvResponsiveGridHelper.loadThumbnail(video.thumbnailUrl, binding.ivPlayedThumbnail)

            binding.btnReplay.setOnClickListener {
                onReplay(video)
            }
        }
    }
}
