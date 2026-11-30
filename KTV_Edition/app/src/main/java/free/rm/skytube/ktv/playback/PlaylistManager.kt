package free.rm.skytube.ktv.playback

import free.rm.skytube.ktv.model.KtvVideoItem
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure in-memory KTV Playlist Manager handling:
 * - Current active song + Waiting pending queue (待播)
 * - Chronological played history (已播) with strict duplicate-callback prevention
 * - Pin-to-top (置顶, excluding currently playing), Delete (删除), Next (切歌),
 *   Previous (上一首), Replay (重播), and Clear Played (清空已播).
 *
 * Pure Kotlin (no Android framework dependencies) so all queue rules are covered by JVM JUnit 5 tests.
 */
class PlaylistManager(
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val idGenerator = AtomicLong(1L)
    private val lock = Any()

    private var currentSong: QueueEntry? = null
    private val waitingQueue = ArrayList<QueueEntry>()
    private val playedHistory = ArrayList<PlayedEntry>()
    private val recordedPlayedEntryIds = HashSet<Long>()

    fun snapshot(): PlaylistSnapshot = synchronized(lock) {
        PlaylistSnapshot(
            currentSong = currentSong,
            waitingQueue = waitingQueue.toList(),
            playedHistory = playedHistory.toList()
        )
    }

    /**
     * Tapping a search video card:
     * - If idle (no current song), immediately promotes [video] to [currentSong].
     * - If already playing/resolving/paused, appends to tail of waiting queue without interrupting.
     */
    fun enqueueOrPlay(video: KtvVideoItem): EnqueueOutcome = synchronized(lock) {
        val entry = QueueEntry(idGenerator.getAndIncrement(), video)
        if (currentSong == null) {
            currentSong = entry
            EnqueueOutcome(entry = entry, playImmediately = true)
        } else {
            waitingQueue.add(entry)
            EnqueueOutcome(entry = entry, playImmediately = false)
        }
    }

    /**
     * Replays a previously played song manually:
     * - Creates a brand-new [QueueEntry] (new entryId so it can be recorded again when played).
     * - If idle, plays immediately; otherwise appends to pending queue without interrupting.
     */
    fun replay(video: KtvVideoItem): EnqueueOutcome {
        return enqueueOrPlay(video)
    }

    /**
     * Pins a waiting song to the very front of the waiting queue (next up after currently playing).
     * Explicitly refuses to pin the currently playing song.
     *
     * @return The pinned [QueueEntry] if moved, or null if not found / already first / currently playing.
     */
    fun pinToTop(entryId: Long): QueueEntry? = synchronized(lock) {
        if (currentSong?.entryId == entryId) {
            return null
        }
        val index = waitingQueue.indexOfFirst { it.entryId == entryId }
        if (index <= 0) {
            return null
        }
        val item = waitingQueue.removeAt(index)
        waitingQueue.add(0, item)
        item
    }

    /**
     * Moves a waiting song from [fromWaitingIndex] to [toWaitingIndex] (0-based indices inside
     * [waitingQueue]). Never touches [currentSong].
     *
     * @return True if the waiting queue order changed, false if indices are invalid or identical.
     */
    fun moveWaitingItem(fromWaitingIndex: Int, toWaitingIndex: Int): Boolean = synchronized(lock) {
        if (fromWaitingIndex == toWaitingIndex) return false
        if (fromWaitingIndex !in waitingQueue.indices || toWaitingIndex !in waitingQueue.indices) {
            return false
        }
        val item = waitingQueue.removeAt(fromWaitingIndex)
        waitingQueue.add(toWaitingIndex, item)
        true
    }

    /**
     * Moves a waiting song one position earlier in [waitingQueue].
     * Explicitly refuses to move [currentSong] or the already-first waiting song.
     */
    fun moveWaitingUp(entryId: Long): Boolean = synchronized(lock) {
        if (currentSong?.entryId == entryId) return false
        val index = waitingQueue.indexOfFirst { it.entryId == entryId }
        if (index <= 0) return false
        val item = waitingQueue.removeAt(index)
        waitingQueue.add(index - 1, item)
        true
    }

    /**
     * Moves a waiting song one position later in [waitingQueue].
     * Explicitly refuses to move [currentSong] or the last waiting song.
     */
    fun moveWaitingDown(entryId: Long): Boolean = synchronized(lock) {
        if (currentSong?.entryId == entryId) return false
        val index = waitingQueue.indexOfFirst { it.entryId == entryId }
        if (index < 0 || index >= waitingQueue.lastIndex) return false
        val item = waitingQueue.removeAt(index)
        waitingQueue.add(index + 1, item)
        true
    }

    /**
     * Deletes an entry from the pending list.
     * - If it is in the waiting queue, removes it silently and returns [DeleteResult.RemovedFromWaiting].
     * - If it is the currently playing song, promotes the next waiting song (or null if empty)
     *   and returns [DeleteResult.RemovedCurrentSong].
     */
    fun removePending(entryId: Long): DeleteResult = synchronized(lock) {
        if (currentSong?.entryId == entryId) {
            val next = if (waitingQueue.isNotEmpty()) waitingQueue.removeAt(0) else null
            currentSong = next
            return DeleteResult.RemovedCurrentSong(nextEntry = next)
        }
        val index = waitingQueue.indexOfFirst { it.entryId == entryId }
        if (index >= 0) {
            val removed = waitingQueue.removeAt(index)
            return DeleteResult.RemovedFromWaiting(removed)
        }
        DeleteResult.NotFound
    }

    /**
     * Advances to the next waiting song (triggered by user clicking Next or ExoPlayer STATE_ENDED).
     * Never auto-requeues played history when the waiting queue becomes empty.
     *
     * @return Next [QueueEntry] to play, or null if queue is now empty (IDLE).
     */
    fun advanceToNext(): QueueEntry? = synchronized(lock) {
        val next = if (waitingQueue.isNotEmpty()) waitingQueue.removeAt(0) else null
        currentSong = next
        next
    }

    /**
     * Steps back to the previous song from played history (triggered by bottom Prev button).
     * Re-creates a fresh [QueueEntry] for playback while keeping the waiting queue intact.
     *
     * @return The previous [QueueEntry] to play now, or null if no previous played song exists.
     */
    fun stepToPrevious(): QueueEntry? = synchronized(lock) {
        if (playedHistory.isEmpty()) return null
        val activeId = currentSong?.entryId
        val targetPlayed = if (activeId != null && playedHistory.last().entryId == activeId) {
            if (playedHistory.size >= 2) playedHistory[playedHistory.size - 2] else null
        } else {
            playedHistory.last()
        } ?: return null

        val replayEntry = QueueEntry(idGenerator.getAndIncrement(), targetPlayed.video)
        currentSong = replayEntry
        replayEntry
    }

    /**
     * Records [entry] into the chronological Played (已播) list ONLY when it genuinely starts playing.
     * Deduplicated by [QueueEntry.entryId] so repeated ExoPlayer READY callbacks (pause/resume,
     * seek, rebuffer) never create duplicate history entries.
     *
     * @return True if newly added, false if already recorded or no longer the active entry.
     */
    fun markStartedPlaying(entry: QueueEntry): Boolean = synchronized(lock) {
        if (currentSong?.entryId != entry.entryId) {
            return false
        }
        if (!recordedPlayedEntryIds.add(entry.entryId)) {
            return false
        }
        playedHistory.add(
            PlayedEntry(
                entryId = entry.entryId,
                video = entry.video,
                playedAtEpochMs = clock()
            )
        )
        true
    }

    /**
     * Clears the played history list without interrupting the current song or pending queue.
     */
    fun clearPlayedHistory() = synchronized(lock) {
        playedHistory.clear()
    }

    /**
     * Clears current song if playback stopped/errored out with no pending songs left.
     */
    fun clearCurrentIfMatches(entryId: Long) = synchronized(lock) {
        if (currentSong?.entryId == entryId) {
            currentSong = null
        }
    }

    sealed class DeleteResult {
        object NotFound : DeleteResult()
        data class RemovedFromWaiting(val removed: QueueEntry) : DeleteResult()
        data class RemovedCurrentSong(val nextEntry: QueueEntry?) : DeleteResult()
    }
}
