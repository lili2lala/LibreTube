package com.github.libretube.ktv.ui

import android.content.Context
import android.view.View
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.R
import com.github.libretube.databinding.ActivityKtvMainBinding
import com.github.libretube.ktv.manager.KtvPlaybackManager
import com.github.libretube.ktv.model.KtvPlaybackState

/**
 * Manages the Floating Queue Overlay upgraded to a 2-tab drawer:
 *  - Tab 1: "播放队列 (N)" — drag-handle reorderable queue + ↑↓ + Pin-to-Top + Delete + Next Song.
 *  - Tab 2: "已播 (M)" — chronological played history + one-tap Replay + Clear Played.
 */
class KtvQueueOverlayController(
    private val context: Context,
    private val binding: ActivityKtvMainBinding
) {
    private enum class OverlayTab {
        PLAY_QUEUE,
        PLAYED
    }

    private var activeTab: OverlayTab = OverlayTab.PLAY_QUEUE
    private var latestState: KtvPlaybackState = KtvPlaybackManager.state.value
    private var isDragging = false

    private val queueAdapter: KtvQueueOverlayAdapter
    private val playedAdapter: KtvPlayedQueueAdapter
    private val itemTouchHelper: ItemTouchHelper

    val isVisible: Boolean
        get() = binding.layoutQueueOverlay.isVisible

    init {
        lateinit var helperRef: ItemTouchHelper

        queueAdapter = KtvQueueOverlayAdapter(
            onStartDrag = { viewHolder -> helperRef.startDrag(viewHolder) },
            onMoveUp = { item ->
                KtvPlaybackManager.movePendingUpByEntryId(item.video.queueEntryId)
            },
            onMoveDown = { item ->
                KtvPlaybackManager.movePendingDownByEntryId(item.video.queueEntryId)
            },
            onPinTop = { item ->
                val pinned = KtvPlaybackManager.pinPendingByEntryId(item.video.queueEntryId)
                if (pinned != null) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.ktv_toast_pinned_top, pinned.title),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onDelete = { item ->
                KtvPlaybackManager.deletePendingByEntryId(item.video.queueEntryId)
            }
        )

        playedAdapter = KtvPlayedQueueAdapter(
            onReplay = { video ->
                KtvPlaybackManager.replayFromHistory(context, video)
            }
        )

        val callback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            private var dragStartWaitingIdx = -1
            private var dragCurrentWaitingIdx = -1

            override fun isLongPressDragEnabled(): Boolean = false

            override fun getDragDirs(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int {
                val pos = viewHolder.bindingAdapterPosition
                val item = queueAdapter.getItemAt(pos) ?: return 0
                return if (item.isCurrentlyPlaying) 0 else super.getDragDirs(recyclerView, viewHolder)
            }

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    isDragging = true
                    val hasPlaying = latestState.currentVideo != null
                    val pos = viewHolder.bindingAdapterPosition
                    val waitingIdx = if (hasPlaying) pos - 1 else pos
                    dragStartWaitingIdx = waitingIdx
                    dragCurrentWaitingIdx = waitingIdx
                    viewHolder.itemView.alpha = 0.92f
                    viewHolder.itemView.scaleX = 1.02f
                    viewHolder.itemView.scaleY = 1.02f
                }
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val fromPos = viewHolder.bindingAdapterPosition
                val toPos = target.bindingAdapterPosition
                if (fromPos == RecyclerView.NO_POSITION || toPos == RecyclerView.NO_POSITION) return false
                val swapped = queueAdapter.swapItemsLocally(fromPos, toPos)
                if (swapped) {
                    val hasPlaying = latestState.currentVideo != null
                    dragCurrentWaitingIdx = if (hasPlaying) toPos - 1 else toPos
                }
                return swapped
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun clearView(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ) {
                super.clearView(recyclerView, viewHolder)
                viewHolder.itemView.alpha = 1.0f
                viewHolder.itemView.scaleX = 1.0f
                viewHolder.itemView.scaleY = 1.0f
                isDragging = false

                if (dragStartWaitingIdx >= 0 &&
                    dragCurrentWaitingIdx >= 0 &&
                    dragStartWaitingIdx != dragCurrentWaitingIdx
                ) {
                    KtvPlaybackManager.moveQueueItem(dragStartWaitingIdx, dragCurrentWaitingIdx)
                }
                dragStartWaitingIdx = -1
                dragCurrentWaitingIdx = -1
                render(latestState)
            }
        }

        helperRef = ItemTouchHelper(callback)
        itemTouchHelper = helperRef

        binding.rvQueueOverlay.layoutManager = LinearLayoutManager(context)
        binding.rvQueueOverlay.adapter = queueAdapter
        itemTouchHelper.attachToRecyclerView(binding.rvQueueOverlay)

        binding.rvQueueOverlayPlayed.layoutManager = LinearLayoutManager(context)
        binding.rvQueueOverlayPlayed.adapter = playedAdapter

        binding.tabOverlayQueueContainer.setOnClickListener { selectTab(OverlayTab.PLAY_QUEUE) }
        binding.tabOverlayPlayedContainer.setOnClickListener { selectTab(OverlayTab.PLAYED) }

        // Backdrop tap dismisses overlay; inner card intercepts clicks.
        binding.layoutQueueOverlay.setOnClickListener { dismiss() }
        binding.cardQueueOverlay.setOnClickListener { /* consume */ }
        binding.btnCloseQueueOverlay.setOnClickListener { dismiss() }
        binding.btnOverlayDismiss.setOnClickListener { dismiss() }

        binding.btnOverlayNext.setOnClickListener {
            KtvPlaybackManager.skipCurrent()
        }
        binding.btnOverlayClearPlayed.setOnClickListener {
            KtvPlaybackManager.clearHistory()
            Toast.makeText(
                context,
                context.getString(R.string.ktv_toast_played_cleared),
                Toast.LENGTH_SHORT
            ).show()
        }

        updateTabVisuals()
    }

    private fun selectTab(tab: OverlayTab) {
        if (activeTab == tab) return
        activeTab = tab
        updateTabVisuals()
        render(latestState)
    }

    private fun updateTabVisuals() {
        val isQueue = activeTab == OverlayTab.PLAY_QUEUE
        val activeColor = ContextCompat.getColor(context, R.color.ktv_text_primary)
        val inactiveColor = ContextCompat.getColor(context, R.color.ktv_text_secondary)

        binding.tvTabOverlayQueue.setTextColor(if (isQueue) activeColor else inactiveColor)
        binding.tvTabOverlayPlayed.setTextColor(if (!isQueue) activeColor else inactiveColor)
        binding.indicatorTabOverlayQueue.visibility = if (isQueue) View.VISIBLE else View.INVISIBLE
        binding.indicatorTabOverlayPlayed.visibility = if (!isQueue) View.VISIBLE else View.INVISIBLE

        binding.tvQueueOverlayHint.isVisible = isQueue
        binding.btnOverlayNext.isVisible = isQueue
        binding.btnOverlayClearPlayed.isVisible = !isQueue
    }

    fun show() {
        binding.layoutQueueOverlay.isVisible = true
        binding.layoutQueueOverlay.bringToFront()
        render(latestState)
    }

    fun dismiss() {
        binding.layoutQueueOverlay.isVisible = false
    }

    fun render(state: KtvPlaybackState) {
        latestState = state
        val pendingItems = state.pendingDisplayItems
        val playedItems = state.history
        val queueCount = state.pendingTotalCount

        val pillLabel = context.getString(R.string.ktv_queue_overlay_button, queueCount)
        binding.tvQueueOverlayTrigger.text = pillLabel
        binding.tvFullscreenQueueTrigger.text = pillLabel

        binding.tvTabOverlayQueue.text = context.getString(R.string.ktv_tab_play_queue, queueCount)
        binding.tvTabOverlayPlayed.text = context.getString(R.string.ktv_tab_played, playedItems.size)

        val canNext = state.hasNextOrCurrent
        binding.btnOverlayNext.isEnabled = canNext
        binding.btnOverlayNext.isClickable = canNext
        binding.btnOverlayNext.alpha = if (canNext) 1.0f else 0.45f

        val canClearPlayed = playedItems.isNotEmpty()
        binding.btnOverlayClearPlayed.isEnabled = canClearPlayed
        binding.btnOverlayClearPlayed.isClickable = canClearPlayed
        binding.btnOverlayClearPlayed.alpha = if (canClearPlayed) 1.0f else 0.45f

        if (!isDragging) {
            queueAdapter.submitList(pendingItems)
        }
        playedAdapter.submitList(playedItems)

        val isQueueTab = activeTab == OverlayTab.PLAY_QUEUE
        if (isQueueTab) {
            binding.rvQueueOverlayPlayed.isVisible = false
            binding.rvQueueOverlay.isVisible = pendingItems.isNotEmpty()
            binding.tvQueueOverlayEmpty.isVisible = pendingItems.isEmpty()
            binding.tvQueueOverlayEmpty.text = context.getString(R.string.ktv_queue_empty_pending)
        } else {
            binding.rvQueueOverlay.isVisible = false
            binding.rvQueueOverlayPlayed.isVisible = playedItems.isNotEmpty()
            binding.tvQueueOverlayEmpty.isVisible = playedItems.isEmpty()
            binding.tvQueueOverlayEmpty.text = context.getString(R.string.ktv_queue_empty_played)
        }
    }
}
