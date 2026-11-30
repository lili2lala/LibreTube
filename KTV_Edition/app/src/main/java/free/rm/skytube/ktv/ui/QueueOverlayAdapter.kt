package free.rm.skytube.ktv.ui

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import free.rm.skytube.R
import free.rm.skytube.databinding.ItemKtvQueueOverlayBinding
import free.rm.skytube.ktv.playback.PendingDisplayItem

/**
 * Reorderable RecyclerView adapter for the floating KTV Playback Queue overlay.
 *
 * Supports both:
 * - Immediate drag-and-drop via [ivDragHandle] + ItemTouchHelper (commits atomically on drop to
 *   prevent DiffUtil glitches mid-drag on Android 5–7 devices)
 * - Touch-friendly Up / Down / Pin-to-Top / Delete buttons for resistive screens & remotes.
 *
 * Strictly locks the currently playing song (index 0) from being dragged or reordered.
 */
class QueueOverlayAdapter(
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit,
    private val onMoveWaitingItem: (fromWaitingIndex: Int, toWaitingIndex: Int) -> Unit,
    private val onMoveUpClick: (Long) -> Unit,
    private val onMoveDownClick: (Long) -> Unit,
    private val onPinTopClick: (Long) -> Unit,
    private val onDeleteClick: (Long) -> Unit
) : RecyclerView.Adapter<QueueOverlayAdapter.OverlayViewHolder>() {

    private val items = ArrayList<PendingDisplayItem>()
    private var isDragging = false
    private var dragStartWaitingIndex = -1
    private var dragCurrentWaitingIndex = -1
    private var deferredItemsWhileDragging: List<PendingDisplayItem>? = null

    fun submitItems(newItems: List<PendingDisplayItem>) {
        if (isDragging) {
            deferredItemsWhileDragging = newItems
            return
        }
        applyItems(newItems)
    }

    private fun applyItems(newItems: List<PendingDisplayItem>) {
        val oldCopy = items.toList()
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldCopy.size
            override fun getNewListSize(): Int = newItems.size

            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return oldCopy[oldItemPosition].entry.entryId ==
                    newItems[newItemPosition].entry.entryId
            }

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return oldCopy[oldItemPosition] == newItems[newItemPosition]
            }
        })
        items.clear()
        items.addAll(newItems)
        diff.dispatchUpdatesTo(this)
    }

    fun isPositionDraggable(position: Int): Boolean {
        return position in items.indices && !items[position].isCurrentlyPlaying
    }

    fun onDragStarted(viewHolder: RecyclerView.ViewHolder) {
        val pos = viewHolder.bindingAdapterPosition
        if (!isPositionDraggable(pos)) return
        isDragging = true
        val waitingIndex = adapterPosToWaitingIndex(pos)
        dragStartWaitingIndex = waitingIndex
        dragCurrentWaitingIndex = waitingIndex
        viewHolder.itemView.alpha = 0.90f
        viewHolder.itemView.scaleX = 1.02f
        viewHolder.itemView.scaleY = 1.02f
    }

    fun onItemMoved(fromPos: Int, toPos: Int): Boolean {
        if (!isPositionDraggable(fromPos) || !isPositionDraggable(toPos)) {
            return false
        }
        val moved = items.removeAt(fromPos)
        items.add(toPos, moved)
        dragCurrentWaitingIndex = adapterPosToWaitingIndex(toPos)
        notifyItemMoved(fromPos, toPos)
        return true
    }

    fun onDragFinished(viewHolder: RecyclerView.ViewHolder) {
        viewHolder.itemView.alpha = 1.0f
        viewHolder.itemView.scaleX = 1.0f
        viewHolder.itemView.scaleY = 1.0f

        val start = dragStartWaitingIndex
        val end = dragCurrentWaitingIndex
        val deferred = deferredItemsWhileDragging

        isDragging = false
        dragStartWaitingIndex = -1
        dragCurrentWaitingIndex = -1
        deferredItemsWhileDragging = null

        if (start >= 0 && end >= 0 && start != end) {
            onMoveWaitingItem(start, end)
        } else if (deferred != null) {
            applyItems(deferred)
        }
    }

    private fun adapterPosToWaitingIndex(adapterPos: Int): Int {
        val offset = if (items.firstOrNull()?.isCurrentlyPlaying == true) 1 else 0
        return (adapterPos - offset).coerceAtLeast(0)
    }

    override fun getItemCount(): Int = items.size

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

    inner class OverlayViewHolder(
        private val binding: ItemKtvQueueOverlayBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        @SuppressLint("ClickableViewAccessibility")
        fun bind(item: PendingDisplayItem) {
            val context = binding.root.context
            val video = item.entry.video

            binding.tvOverlayTitle.text = video.title
            binding.tvOverlayMeta.text = buildString {
                if (video.durationText.isNotEmpty()) {
                    append(video.durationText)
                }
                if (video.channelName.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(video.channelName)
                }
            }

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

            // Up / Down / Pin controls: hidden or disabled cleanly according to waiting position
            if (item.isCurrentlyPlaying) {
                binding.btnOverlayMoveUp.visibility = View.GONE
                binding.btnOverlayMoveDown.visibility = View.GONE
                binding.btnOverlayPinTop.visibility = View.GONE
            } else {
                binding.btnOverlayMoveUp.visibility = View.VISIBLE
                binding.btnOverlayMoveUp.isEnabled = item.canMoveUp
                binding.btnOverlayMoveUp.alpha = if (item.canMoveUp) 1.0f else 0.30f
                binding.btnOverlayMoveUp.setOnClickListener {
                    if (item.canMoveUp) onMoveUpClick(item.entry.entryId)
                }

                binding.btnOverlayMoveDown.visibility = View.VISIBLE
                binding.btnOverlayMoveDown.isEnabled = item.canMoveDown
                binding.btnOverlayMoveDown.alpha = if (item.canMoveDown) 1.0f else 0.30f
                binding.btnOverlayMoveDown.setOnClickListener {
                    if (item.canMoveDown) onMoveDownClick(item.entry.entryId)
                }

                binding.btnOverlayPinTop.visibility = if (item.canPinToTop) View.VISIBLE else View.INVISIBLE
                binding.btnOverlayPinTop.isEnabled = item.canPinToTop
                binding.btnOverlayPinTop.setOnClickListener {
                    if (item.canPinToTop) onPinTopClick(item.entry.entryId)
                }
            }

            binding.btnOverlayDelete.setOnClickListener {
                onDeleteClick(item.entry.entryId)
            }

            Glide.with(binding.ivOverlayThumbnail.context)
                .load(video.thumbnailUrl)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .placeholder(R.color.ktv_thumbnail_placeholder)
                .error(R.color.ktv_thumbnail_placeholder)
                .centerCrop()
                .into(binding.ivOverlayThumbnail)
        }
    }
}
