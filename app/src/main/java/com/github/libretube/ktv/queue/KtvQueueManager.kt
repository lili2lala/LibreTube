package com.github.libretube.ktv.queue

import com.github.libretube.ktv.model.KtvEnqueueResult
import com.github.libretube.ktv.model.KtvVideo
import com.github.libretube.ktv.repo.KtvPlaybackRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thread-safe KTV queue manager owning [currentVideo], [upNextQueue], local persistence,
 * reordering, removal, clearing, skipping, and duplicate prevention.
 */
class KtvQueueManager(
    private val repository: KtvPlaybackRepository
) {
    data class QueueSnapshot(
        val currentVideo: KtvVideo? = null,
        val upNextQueue: List<KtvVideo> = emptyList(),
        val preventDuplicates: Boolean = false
    )

    private val lock = Any()

    private val _snapshot = MutableStateFlow(
        QueueSnapshot(
            currentVideo = null,
            upNextQueue = repository.loadUpNextQueue().take(MAX_QUEUE_ITEMS),
            preventDuplicates = repository.isPreventDuplicatesEnabled()
        )
    )
    val snapshot: StateFlow<QueueSnapshot> = _snapshot.asStateFlow()

    private fun totalQueueSize(snapshot: QueueSnapshot): Int =
        (if (snapshot.currentVideo != null) 1 else 0) + snapshot.upNextQueue.size

    /**
     * Handles clicking a video card:
     * - If nothing is currently playing ([currentVideo] == null): sets [currentVideo] and returns
     *   [KtvEnqueueResult.StartedImmediately].
     * - Otherwise: appends to [upNextQueue] without interrupting current playback (subject to
     *   [preventDuplicates] and the [MAX_QUEUE_ITEMS] cap).
     */
    fun enqueueOrPlay(video: KtvVideo): KtvEnqueueResult = synchronized(lock) {
        val current = _snapshot.value
        if (current.currentVideo == null) {
            _snapshot.value = current.copy(currentVideo = video)
            return KtvEnqueueResult.StartedImmediately(video)
        }

        if (current.preventDuplicates) {
            val isDuplicate = current.currentVideo.videoId == video.videoId ||
                current.upNextQueue.any { it.videoId == video.videoId }
            if (isDuplicate) {
                return KtvEnqueueResult.DuplicateIgnored(video)
            }
        }

        if (totalQueueSize(current) >= MAX_QUEUE_ITEMS) {
            return KtvEnqueueResult.QueueFull(MAX_QUEUE_ITEMS)
        }

        val updatedQueue = current.upNextQueue + video
        _snapshot.value = current.copy(upNextQueue = updatedQueue)
        repository.saveUpNextQueue(updatedQueue)
        return KtvEnqueueResult.Enqueued(video, updatedQueue.size)
    }

    /**
     * Called when ExoPlayer reports [androidx.media3.common.Player.STATE_ENDED] or when the user
     * skips the current song. Pops the first item from [upNextQueue], promotes it to [currentVideo],
     * persists the queue, and returns the next video (or null if queue is empty).
     */
    fun popNextToCurrent(): KtvVideo? = synchronized(lock) {
        val current = _snapshot.value
        val next = current.upNextQueue.firstOrNull()
        val remaining = if (next != null) current.upNextQueue.drop(1) else emptyList()
        _snapshot.value = current.copy(
            currentVideo = next,
            upNextQueue = remaining
        )
        repository.saveUpNextQueue(remaining)
        return next
    }

    /**
     * Updates metadata (title/uploader/thumbnail) of [currentVideo] once stream extraction completes.
     */
    fun updateCurrentMetadata(enriched: KtvVideo) = synchronized(lock) {
        val current = _snapshot.value
        if (current.currentVideo?.queueEntryId == enriched.queueEntryId) {
            _snapshot.value = current.copy(currentVideo = enriched)
        }
    }

    /**
     * Clears [currentVideo] without clearing [upNextQueue] (e.g. manual stop).
     */
    fun clearCurrent() = synchronized(lock) {
        _snapshot.value = _snapshot.value.copy(currentVideo = null)
    }

    /**
     * Removes a queued video at [index] from [upNextQueue] and persists the change.
     */
    fun removeAt(index: Int): Boolean = synchronized(lock) {
        val current = _snapshot.value
        if (index !in current.upNextQueue.indices) return false
        val updated = current.upNextQueue.toMutableList().apply { removeAt(index) }
        _snapshot.value = current.copy(upNextQueue = updated)
        repository.saveUpNextQueue(updated)
        return true
    }

    /**
     * Removes a queued video matching [queueEntryId] from [upNextQueue] and persists the change.
     */
    fun removeByEntryId(queueEntryId: String): Boolean = synchronized(lock) {
        val current = _snapshot.value
        val index = current.upNextQueue.indexOfFirst { it.queueEntryId == queueEntryId }
        if (index < 0) return false
        val updated = current.upNextQueue.toMutableList().apply { removeAt(index) }
        _snapshot.value = current.copy(upNextQueue = updated)
        repository.saveUpNextQueue(updated)
        return true
    }

    /**
     * Reorders an item within [upNextQueue] from [fromIndex] to [toIndex] and persists.
     */
    fun moveItem(fromIndex: Int, toIndex: Int): Boolean = synchronized(lock) {
        val current = _snapshot.value
        val list = current.upNextQueue
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) {
            return false
        }
        val updated = list.toMutableList().apply {
            val item = removeAt(fromIndex)
            add(toIndex, item)
        }
        _snapshot.value = current.copy(upNextQueue = updated)
        repository.saveUpNextQueue(updated)
        return true
    }

    /**
     * Moves the queued song at [index] to the very front (index 0) of [upNextQueue] ("Pin to Top").
     */
    fun moveToTop(index: Int): KtvVideo? = synchronized(lock) {
        val current = _snapshot.value
        val list = current.upNextQueue
        if (index !in list.indices) return null
        val target = list[index]
        if (index == 0) return target
        val updated = list.toMutableList().apply {
            removeAt(index)
            add(0, target)
        }
        _snapshot.value = current.copy(upNextQueue = updated)
        repository.saveUpNextQueue(updated)
        return target
    }

    /**
     * Pins a waiting song matching [queueEntryId] to index 0 of [upNextQueue].
     */
    fun pinByEntryId(queueEntryId: String): KtvVideo? = synchronized(lock) {
        val index = _snapshot.value.upNextQueue.indexOfFirst { it.queueEntryId == queueEntryId }
        if (index <= 0) return null
        moveToTop(index)
    }

    /**
     * Moves a waiting song matching [queueEntryId] one slot earlier in [upNextQueue].
     */
    fun moveUpByEntryId(queueEntryId: String): Boolean = synchronized(lock) {
        val index = _snapshot.value.upNextQueue.indexOfFirst { it.queueEntryId == queueEntryId }
        if (index <= 0) return false
        moveItem(index, index - 1)
    }

    /**
     * Moves a waiting song matching [queueEntryId] one slot later in [upNextQueue].
     */
    fun moveDownByEntryId(queueEntryId: String): Boolean = synchronized(lock) {
        val list = _snapshot.value.upNextQueue
        val index = list.indexOfFirst { it.queueEntryId == queueEntryId }
        if (index < 0 || index >= list.lastIndex) return false
        moveItem(index, index + 1)
    }

    /**
     * Promotes [previousVideo] to [currentVideo] and pushes the displaced [currentVideo] back to
     * the very front of [upNextQueue] so no queued song is lost when pressing Previous.
     */
    fun playPreviousVideo(previousVideo: KtvVideo): KtvVideo = synchronized(lock) {
        val current = _snapshot.value
        val freshEntry = previousVideo.copy(queueEntryId = java.util.UUID.randomUUID().toString())
        val maxWaiting = (MAX_QUEUE_ITEMS - 1).coerceAtLeast(0)
        val updatedQueue = if (current.currentVideo != null) {
            (listOf(current.currentVideo) + current.upNextQueue).take(maxWaiting)
        } else {
            current.upNextQueue.take(maxWaiting)
        }
        _snapshot.value = current.copy(
            currentVideo = freshEntry,
            upNextQueue = updatedQueue
        )
        repository.saveUpNextQueue(updatedQueue)
        return freshEntry
    }

    /**
     * Inserts [video] directly at the front (index 0) of [upNextQueue], or starts immediately
     * if nothing is currently playing. If [preventDuplicates] is enabled and the song is already
     * queued, promotes that existing queue entry to index 0 instead of duplicating it.
     */
    fun enqueueNext(video: KtvVideo): KtvEnqueueResult = synchronized(lock) {
        val current = _snapshot.value
        if (current.currentVideo == null) {
            _snapshot.value = current.copy(currentVideo = video)
            return KtvEnqueueResult.StartedImmediately(video)
        }

        if (current.preventDuplicates) {
            if (current.currentVideo.videoId == video.videoId) {
                return KtvEnqueueResult.DuplicateIgnored(video)
            }
            val existingIdx = current.upNextQueue.indexOfFirst { it.videoId == video.videoId }
            if (existingIdx >= 0) {
                val target = current.upNextQueue[existingIdx]
                val updated = current.upNextQueue.toMutableList().apply {
                    removeAt(existingIdx)
                    add(0, target)
                }
                _snapshot.value = current.copy(upNextQueue = updated)
                repository.saveUpNextQueue(updated)
                return KtvEnqueueResult.Enqueued(target, 1)
            }
        }

        if (totalQueueSize(current) >= MAX_QUEUE_ITEMS) {
            return KtvEnqueueResult.QueueFull(MAX_QUEUE_ITEMS)
        }

        val updatedQueue = listOf(video) + current.upNextQueue
        _snapshot.value = current.copy(upNextQueue = updatedQueue)
        repository.saveUpNextQueue(updatedQueue)
        return KtvEnqueueResult.Enqueued(video, 1)
    }

    /**
     * Randomly shuffles [upNextQueue] without interrupting the currently playing song.
     */
    fun shuffleUpNextQueue(): Boolean = synchronized(lock) {
        val current = _snapshot.value
        if (current.upNextQueue.size < 2) return false
        val shuffled = current.upNextQueue.shuffled()
        _snapshot.value = current.copy(upNextQueue = shuffled)
        repository.saveUpNextQueue(shuffled)
        return true
    }

    data class BatchEnqueueResult(
        val startedNow: KtvVideo?,
        val queuedCount: Int,
        val skippedDuplicates: Int
    ) {
        val totalAdded: Int
            get() = (if (startedNow != null) 1 else 0) + queuedCount
    }

    /**
     * Atomically enqueues a batch of songs (e.g. from a playlist or KTV songbook).
     * Starts the first song immediately if idle and appends remaining items while honoring
     * [preventDuplicates].
     */
    fun enqueueBatch(videos: List<KtvVideo>): BatchEnqueueResult = synchronized(lock) {
        if (videos.isEmpty()) return BatchEnqueueResult(null, 0, 0)
        val current = _snapshot.value
        var activeCurrent = current.currentVideo
        var startedNow: KtvVideo? = null
        val updatedQueue = current.upNextQueue.toMutableList()
        val seenIds = HashSet<String>().apply {
            activeCurrent?.let { add(it.videoId) }
            updatedQueue.forEach { add(it.videoId) }
        }

        var queuedCount = 0
        var skippedDuplicates = 0

        for (rawVideo in videos) {
            val currentTotal = (if (activeCurrent != null) 1 else 0) + updatedQueue.size
            if (currentTotal >= MAX_QUEUE_ITEMS) break

            val entry = rawVideo.copy(queueEntryId = java.util.UUID.randomUUID().toString())
            if (current.preventDuplicates && entry.videoId in seenIds) {
                skippedDuplicates++
                continue
            }
            seenIds.add(entry.videoId)
            if (activeCurrent == null) {
                activeCurrent = entry
                startedNow = entry
            } else {
                updatedQueue.add(entry)
                queuedCount++
            }
        }

        _snapshot.value = current.copy(
            currentVideo = activeCurrent,
            upNextQueue = updatedQueue
        )
        repository.saveUpNextQueue(updatedQueue)
        return BatchEnqueueResult(startedNow, queuedCount, skippedDuplicates)
    }

    /**
     * Replaces [upNextQueue] (e.g. during backup restore) without interrupting [currentVideo].
     */
    fun replaceUpNextQueue(videos: List<KtvVideo>) = synchronized(lock) {
        val current = _snapshot.value
        val maxWaiting = (MAX_QUEUE_ITEMS - if (current.currentVideo != null) 1 else 0).coerceAtLeast(0)
        val refreshed = videos
            .take(maxWaiting)
            .map { it.copy(queueEntryId = java.util.UUID.randomUUID().toString()) }
        _snapshot.value = current.copy(upNextQueue = refreshed)
        repository.saveUpNextQueue(refreshed)
    }

    /**
     * Empties [upNextQueue] without interrupting the currently playing video.
     */
    fun clearUpNextQueue() = synchronized(lock) {
        val current = _snapshot.value
        if (current.upNextQueue.isEmpty()) return
        _snapshot.value = current.copy(upNextQueue = emptyList())
        repository.saveUpNextQueue(emptyList())
    }

    /**
     * Toggles the persisted "prevent duplicate additions" setting.
     */
    fun setPreventDuplicates(enabled: Boolean) = synchronized(lock) {
        repository.setPreventDuplicatesEnabled(enabled)
        _snapshot.value = _snapshot.value.copy(preventDuplicates = enabled)
    }

    companion object {
        const val MAX_QUEUE_ITEMS = 99
    }
}
