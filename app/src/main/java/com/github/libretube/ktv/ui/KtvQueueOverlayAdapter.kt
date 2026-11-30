package com.github.libretube.ktv.ui

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.R
import com.github.libretube.databinding.ItemKtvQueueOverlayBinding
import com.github.libretube.ktv.model.KtvPendingDisplayItem

/**
 * Adapter for the Floating Reorderable Queue Overlay.
 *
 * Supports touch drag-handle reordering via [androidx.recyclerview.widget.ItemTouchHelper]
 * (with index 0 locked when a song is currently playing), plus ↑/↓, Pin-to-Top, and Delete controls.
 */
class KtvQueueOverlayAdapter(
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit,
    private val onMoveUp: (KtvPendingDisplayItem) -> Unit,
    private val onMoveDown: (KtvPendingDisplayItem) -> Unit,
    private val onPinTop: (KtvPendingDisplayItem) -> Unit,
    private val onDelete: (KtvPendingDisplayItem) -> Unit
) : RecyclerView.Adapter<KtvQueueOverlayAdapter.OverlayViewHolder>() {

    private val items = ArrayList<KtvPendingDisplayItem>()

    fun submitList(newItems: List<KtvPendingDisplayItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun getItemAt(position: Int): KtvPendingDisplayItem? = items.getOrNull(position)

    fun swapItemsLocally(fromPos: Int, toPos: Int): Boolean {
        if (fromPos !in items.indices || toPos !in items.indices || fromPos == toPos) return false
        if (items[fromPos].isCurrentlyPlaying || items[toPos].isCurrentlyPlaying) return false
        val moved = items.removeAt(fromPos)
        items.add(toPos, moved)
        notifyItemMoved(fromPos, toPos)
        return true
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): OverlayViewHolder {
        val binding = ItemKtvQueueOverlayBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return OverlayViewHolder(binding)
    }

    override fun onBindViewHolder(holder: OverlayViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class OverlayViewHolder(
        private val binding: ItemKtvQueueOverlayBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        @SuppressLint("ClickableViewAccessibility")
        fun bind(item: KtvPendingDisplayItem) {
            val context = binding.root.context
            val video = item.video

            binding.tvOverlayTitle.text = video.title

            val durationText = KtvResponsiveGridHelper.formatDurationSeconds(video.durationSeconds)
            val metaText = buildString {
                if (video.uploaderName.isNotBlank()) append(video.uploaderName)
                if (durationText.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(durationText)
                }
            }
            binding.tvOverlayMeta.text = metaText

            if (item.isCurrentlyPlaying) {
                binding.overlayQueueItemRoot.setBackgroundResource(R.drawable.bg_ktv_queue_item_playing)
                binding.tvOverlayOrderBadge.text = context.getString(R.string.ktv_queue_badge_now)
                binding.tvOverlayOrderBadge.setTextColor(
                    ContextCompat.getColor(context, R.color.ktv_accent_playing)
                )
                binding.ivDragHandle.visibility = View.INVISIBLE
                binding.ivDragHandle.setOnTouchListener(null)
            } else {
                binding.overlayQueueItemRoot.setBackgroundResource(R.drawable.bg_ktv_queue_item)
                binding.tvOverlayOrderBadge.text = item.waitingIndex.toString()
                binding.tvOverlayOrderBadge.setTextColor(
                    ContextCompat.getColor(context, R.color.ktv_accent_secondary)
                )
                binding.ivDragHandle.visibility = View.VISIBLE
                binding.ivDragHandle.setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        onStartDrag(this)
                    }
                    false
                }
            }

            val showReorderControls = !item.isCurrentlyPlaying
            binding.btnOverlayMoveUp.isVisible = showReorderControls
            binding.btnOverlayMoveUp.isEnabled = item.canMoveUp
            binding.btnOverlayMoveUp.alpha = if (item.canMoveUp) 1.0f else 0.30f
            binding.btnOverlayMoveUp.setOnClickListener {
                if (item.canMoveUp) onMoveUp(item)
            }

            binding.btnOverlayMoveDown.isVisible = showReorderControls
            binding.btnOverlayMoveDown.isEnabled = item.canMoveDown
            binding.btnOverlayMoveDown.alpha = if (item.canMoveDown) 1.0f else 0.30f
            binding.btnOverlayMoveDown.setOnClickListener {
                if (item.canMoveDown) onMoveDown(item)
            }

            binding.btnOverlayPinTop.isVisible = showReorderControls
            binding.btnOverlayPinTop.isEnabled = item.canPinToTop
            binding.btnOverlayPinTop.alpha = if (item.canPinToTop) 1.0f else 0.30f
            binding.btnOverlayPinTop.setOnClickListener {
                if (item.canPinToTop) onPinTop(item)
            }

            binding.btnOverlayDelete.setOnClickListener {
                onDelete(item)
            }

            KtvResponsiveGridHelper.loadThumbnail(video.thumbnailUrl, binding.ivOverlayThumbnail)
        }
    }
}
