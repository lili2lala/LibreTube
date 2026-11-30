package free.rm.skytube.ktv.ui

import android.view.View
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import free.rm.skytube.R
import free.rm.skytube.databinding.ActivityKtvMainBinding
import free.rm.skytube.ktv.playback.PlaybackManager
import free.rm.skytube.ktv.playback.PlaybackUiState

/**
 * Self-contained controller managing the floating KTV Playback Queue Overlay
 * (accessible from both the top bar and main-touchscreen fullscreen playback).
 *
 * Strictly interacts only with [PlaybackManager] and view bindings — zero NewPipe dependencies.
 */
class QueueOverlayController(
    private val binding: ActivityKtvMainBinding,
    private val playbackManager: PlaybackManager
) {
    private lateinit var itemTouchHelper: ItemTouchHelper
    private val adapter: QueueOverlayAdapter

    val isShowing: Boolean
        get() = binding.layoutQueueOverlay.visibility == View.VISIBLE

    init {
        adapter = QueueOverlayAdapter(
            onStartDrag = { holder -> itemTouchHelper.startDrag(holder) },
            onMoveWaitingItem = { fromIdx, toIdx ->
                playbackManager.movePendingItem(fromIdx, toIdx)
            },
            onMoveUpClick = { entryId -> playbackManager.movePendingUp(entryId) },
            onMoveDownClick = { entryId -> playbackManager.movePendingDown(entryId) },
            onPinTopClick = { entryId -> playbackManager.pinPendingToTop(entryId) },
            onDeleteClick = { entryId -> playbackManager.deletePending(entryId) }
        )

        val callback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            override fun isLongPressDragEnabled(): Boolean = true

            override fun getDragDirs(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int {
                val pos = viewHolder.bindingAdapterPosition
                return if (adapter.isPositionDraggable(pos)) {
                    ItemTouchHelper.UP or ItemTouchHelper.DOWN
                } else {
                    0
                }
            }

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    adapter.onDragStarted(viewHolder)
                }
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val fromPos = viewHolder.bindingAdapterPosition
                val toPos = target.bindingAdapterPosition
                return adapter.onItemMoved(fromPos, toPos)
            }

            override fun clearView(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ) {
                super.clearView(recyclerView, viewHolder)
                adapter.onDragFinished(viewHolder)
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit
        }

        itemTouchHelper = ItemTouchHelper(callback)
        binding.rvQueueOverlay.layoutManager = LinearLayoutManager(binding.root.context)
        binding.rvQueueOverlay.adapter = adapter
        itemTouchHelper.attachToRecyclerView(binding.rvQueueOverlay)

        // Open triggers (top bar + fullscreen floating pill)
        binding.layoutQueueOverlayTrigger.setOnClickListener { show() }
        binding.layoutFullscreenQueueTrigger.setOnClickListener { show() }

        // Close triggers (scrim tap, header close icon, footer close button)
        binding.layoutQueueOverlay.setOnClickListener { hide() }
        binding.btnCloseQueueOverlay.setOnClickListener { hide() }
        binding.btnOverlayDismiss.setOnClickListener { hide() }

        // Footer Next Song button
        binding.btnOverlayNext.setOnClickListener {
            playbackManager.playNext()
        }

        // Initial empty labels before first state emission
        val context = binding.root.context
        val initialLabel = context.getString(R.string.ktv_queue_overlay_button, 0)
        binding.tvQueueOverlayTrigger.text = initialLabel
        binding.tvFullscreenQueueTrigger.text = initialLabel
        binding.tvQueueOverlayTitle.text = context.getString(R.string.ktv_queue_overlay_title, 0)
    }

    fun show() {
        binding.layoutQueueOverlay.visibility = View.VISIBLE
        binding.layoutQueueOverlay.bringToFront()
    }

    fun hide() {
        if (isShowing) {
            binding.layoutQueueOverlay.visibility = View.GONE
        }
    }

    fun updateState(state: PlaybackUiState) {
        val context = binding.root.context
        val playlist = state.playlist
        val total = playlist.pendingTotalCount

        val triggerText = context.getString(R.string.ktv_queue_overlay_button, total)
        binding.tvQueueOverlayTrigger.text = triggerText
        binding.tvFullscreenQueueTrigger.text = triggerText
        binding.tvQueueOverlayTitle.text =
            context.getString(R.string.ktv_queue_overlay_title, total)

        adapter.submitItems(playlist.pendingDisplayItems)

        if (total > 0) {
            binding.rvQueueOverlay.visibility = View.VISIBLE
            binding.tvQueueOverlayEmpty.visibility = View.GONE
        } else {
            binding.rvQueueOverlay.visibility = View.GONE
            binding.tvQueueOverlayEmpty.visibility = View.VISIBLE
        }

        val canNext = playlist.hasNextOrCurrent
        binding.btnOverlayNext.isEnabled = canNext
        binding.btnOverlayNext.isClickable = canNext
        binding.btnOverlayNext.alpha = if (canNext) 1.0f else 0.45f
    }
}
