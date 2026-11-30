package com.github.libretube.ktv.ui

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.databinding.ItemKtvQueueBinding
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.ktv.model.KtvVideo

/**
 * RecyclerView adapter for the KTV Up-Next queue supporting drag-and-drop, move-up/down buttons,
 * and single-item removal.
 */
class KtvQueueAdapter(
    private val onPinToTop: (Int) -> Unit,
    private val onMoveUp: (Int) -> Unit,
    private val onMoveDown: (Int) -> Unit,
    private val onRemove: (Int) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit
) : ListAdapter<KtvVideo, KtvQueueAdapter.KtvQueueViewHolder>(DiffCallback) {

    class KtvQueueViewHolder(val binding: ItemKtvQueueBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): KtvQueueViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return KtvQueueViewHolder(ItemKtvQueueBinding.inflate(inflater, parent, false))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onBindViewHolder(holder: KtvQueueViewHolder, position: Int) {
        val item = getItem(position)
        val count = itemCount

        with(holder.binding) {
            ktvQueuePosition.text = (position + 1).toString()
            ktvItemTitle.text = item.title
            ktvItemUploader.text = item.uploaderName
            ImageHelper.loadImage(item.thumbnailUrl, ktvItemThumbnail)

            ktvPinTopBtn.isEnabled = position > 0
            ktvPinTopBtn.alpha = if (position > 0) 1f else 0.35f
            ktvPinTopBtn.setOnClickListener {
                val adapterPos = holder.bindingAdapterPosition
                if (adapterPos > 0) onPinToTop(adapterPos)
            }

            ktvMoveUpBtn.isEnabled = position > 0
            ktvMoveUpBtn.alpha = if (position > 0) 1f else 0.35f
            ktvMoveUpBtn.setOnClickListener {
                val adapterPos = holder.bindingAdapterPosition
                if (adapterPos > 0) onMoveUp(adapterPos)
            }

            ktvMoveDownBtn.isEnabled = position < count - 1
            ktvMoveDownBtn.alpha = if (position < count - 1) 1f else 0.35f
            ktvMoveDownBtn.setOnClickListener {
                val adapterPos = holder.bindingAdapterPosition
                if (adapterPos in 0 until itemCount - 1) onMoveDown(adapterPos)
            }

            ktvRemoveBtn.setOnClickListener {
                val adapterPos = holder.bindingAdapterPosition
                if (adapterPos != RecyclerView.NO_POSITION) onRemove(adapterPos)
            }

            ktvDragHandle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    onStartDrag(holder)
                }
                false
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<KtvVideo>() {
        override fun areItemsTheSame(oldItem: KtvVideo, newItem: KtvVideo): Boolean =
            oldItem.queueEntryId == newItem.queueEntryId

        override fun areContentsTheSame(oldItem: KtvVideo, newItem: KtvVideo): Boolean =
            oldItem == newItem
    }
}
