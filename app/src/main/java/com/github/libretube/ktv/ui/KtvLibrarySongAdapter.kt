package com.github.libretube.ktv.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.R
import com.github.libretube.databinding.ItemKtvLibrarySongBinding
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.ktv.model.KtvVideo

/**
 * RecyclerView adapter for KTV Favorites and Sung History lists, supporting one-tap enqueue,
 * insert-next (插播), and favorite toggling.
 */
class KtvLibrarySongAdapter(
    private val onEnqueue: (KtvVideo) -> Unit,
    private val onInsertNext: (KtvVideo) -> Unit,
    private val onToggleFavorite: (KtvVideo) -> Unit
) : ListAdapter<KtvLibrarySongAdapter.LibrarySongUiItem, KtvLibrarySongAdapter.LibrarySongViewHolder>(
    DiffCallback
) {

    data class LibrarySongUiItem(
        val video: KtvVideo,
        val isFavorite: Boolean
    )

    class LibrarySongViewHolder(val binding: ItemKtvLibrarySongBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LibrarySongViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return LibrarySongViewHolder(ItemKtvLibrarySongBinding.inflate(inflater, parent, false))
    }

    override fun onBindViewHolder(holder: LibrarySongViewHolder, position: Int) {
        val item = getItem(position)
        val video = item.video

        with(holder.binding) {
            ktvLibTitle.text = video.title
            ktvLibUploader.text = video.uploaderName
            ImageHelper.loadImage(video.thumbnailUrl, ktvLibThumbnail)
            ktvLibFavoriteBtn.setImageResource(
                if (item.isFavorite) R.drawable.ic_bookmark else R.drawable.ic_bookmark_outlined
            )

            root.setOnClickListener { onEnqueue(video) }
            ktvLibEnqueueBtn.setOnClickListener { onEnqueue(video) }
            ktvLibInsertNextBtn.setOnClickListener { onInsertNext(video) }
            ktvLibFavoriteBtn.setOnClickListener { onToggleFavorite(video) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<LibrarySongUiItem>() {
        override fun areItemsTheSame(
            oldItem: LibrarySongUiItem,
            newItem: LibrarySongUiItem
        ): Boolean = oldItem.video.videoId == newItem.video.videoId

        override fun areContentsTheSame(
            oldItem: LibrarySongUiItem,
            newItem: LibrarySongUiItem
        ): Boolean = oldItem == newItem
    }
}
