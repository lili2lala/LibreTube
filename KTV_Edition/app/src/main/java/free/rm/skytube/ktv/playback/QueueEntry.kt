package free.rm.skytube.ktv.playback

import free.rm.skytube.ktv.model.KtvVideoItem

/**
 * A single queued playback instance. Each enqueue/replay gets a unique [entryId]
 * so the same video can be queued multiple times and duplicate callbacks for the
 * same playback session can be reliably deduplicated.
 */
data class QueueEntry(
    val entryId: Long,
    val video: KtvVideoItem
)

/**
 * Display model for the Pending (待播) tab combining the currently active song
 * (pinned at top, cannot be re-pinned) and waiting upcoming songs.
 */
data class PendingDisplayItem(
    val entry: QueueEntry,
    val isCurrentlyPlaying: Boolean,
    /** 1-based order among waiting songs; 0 when [isCurrentlyPlaying] is true. */
    val waitingIndex: Int,
    /** True when the user can pin this item to become the next song to play. */
    val canPinToTop: Boolean,
    /** True when this waiting item can move up one position in the waiting queue. */
    val canMoveUp: Boolean = false,
    /** True when this waiting item can move down one position in the waiting queue. */
    val canMoveDown: Boolean = false
)

/**
 * Immutable record in the Played (已播) chronological history list.
 */
data class PlayedEntry(
    val entryId: Long,
    val video: KtvVideoItem,
    val playedAtEpochMs: Long
)

/**
 * Immutable snapshot of the full playlist state for reactive UI rendering.
 */
data class PlaylistSnapshot(
    val currentSong: QueueEntry?,
    val waitingQueue: List<QueueEntry>,
    val playedHistory: List<PlayedEntry>
) {
    /** Items rendered in the 待播 (Pending) tab: active song (if any) followed by waiting songs. */
    val pendingDisplayItems: List<PendingDisplayItem>
        get() {
            val result = ArrayList<PendingDisplayItem>(
                (if (currentSong != null) 1 else 0) + waitingQueue.size
            )
            if (currentSong != null) {
                result.add(
                    PendingDisplayItem(
                        entry = currentSong,
                        isCurrentlyPlaying = true,
                        waitingIndex = 0,
                        canPinToTop = false,
                        canMoveUp = false,
                        canMoveDown = false
                    )
                )
            }
            val lastWaitingIdx = waitingQueue.lastIndex
            waitingQueue.forEachIndexed { idx, entry ->
                result.add(
                    PendingDisplayItem(
                        entry = entry,
                        isCurrentlyPlaying = false,
                        waitingIndex = idx + 1,
                        canPinToTop = idx > 0,
                        canMoveUp = idx > 0,
                        canMoveDown = idx < lastWaitingIdx
                    )
                )
            }
            return result
        }

    val pendingTotalCount: Int
        get() = (if (currentSong != null) 1 else 0) + waitingQueue.size

    val playedCount: Int
        get() = playedHistory.size

    val hasNextOrCurrent: Boolean
        get() = currentSong != null || waitingQueue.isNotEmpty()

    val canGoPrevious: Boolean
        get() {
            if (playedHistory.isEmpty()) return false
            val activeId = currentSong?.entryId
            return if (activeId != null && playedHistory.last().entryId == activeId) {
                playedHistory.size >= 2
            } else {
                true
            }
        }
}

/**
 * Result of adding or replaying a song into [PlaylistManager].
 */
data class EnqueueOutcome(
    val entry: QueueEntry,
    val playImmediately: Boolean
)
