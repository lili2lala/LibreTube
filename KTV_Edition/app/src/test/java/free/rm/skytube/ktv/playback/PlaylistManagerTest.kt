package free.rm.skytube.ktv.playback

import free.rm.skytube.ktv.model.KtvVideoItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaylistManagerTest {

    private fun video(id: String, title: String = "Song $id") = KtvVideoItem(
        videoId = id,
        title = title,
        thumbnailUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
        durationText = "3:30",
        durationSeconds = 210,
        channelName = "KTV Channel",
        isLiveStream = false
    )

    @Test
    fun scenario1_idlePlaysImmediately_busyAppendsWithoutInterrupting() {
        val manager = PlaylistManager()

        val first = manager.enqueueOrPlay(video("A"))
        assertTrue(first.playImmediately)
        assertEquals("A", manager.snapshot().currentSong?.video?.videoId)
        assertEquals(0, manager.snapshot().waitingQueue.size)

        val second = manager.enqueueOrPlay(video("B"))
        val third = manager.enqueueOrPlay(video("C"))
        assertFalse(second.playImmediately)
        assertFalse(third.playImmediately)

        val snap = manager.snapshot()
        assertEquals("A", snap.currentSong?.video?.videoId)
        assertEquals(listOf("B", "C"), snap.waitingQueue.map { it.video.videoId })
        assertEquals(3, snap.pendingTotalCount)
    }

    @Test
    fun scenario2_pinToTopMovesWaitingSongToFront_excludesCurrentSong() {
        val manager = PlaylistManager()
        val a = manager.enqueueOrPlay(video("A")).entry
        val b = manager.enqueueOrPlay(video("B")).entry
        val c = manager.enqueueOrPlay(video("C")).entry
        val d = manager.enqueueOrPlay(video("D")).entry

        // Cannot pin currently playing song A or already-first waiting song B
        assertNull(manager.pinToTop(a.entryId))
        assertNull(manager.pinToTop(b.entryId))

        // Pin D to top of waiting queue -> order becomes [D, B, C]
        val pinned = manager.pinToTop(d.entryId)
        assertNotNull(pinned)
        assertEquals(listOf("D", "B", "C"), manager.snapshot().waitingQueue.map { it.video.videoId })

        // Verify display metadata: A cannot pin, D (waitingIndex=1) cannot pin, B & C can pin
        val display = manager.snapshot().pendingDisplayItems
        assertFalse(display[0].canPinToTop)
        assertTrue(display[0].isCurrentlyPlaying)
        assertFalse(display[1].canPinToTop)
        assertEquals(1, display[1].waitingIndex)
        assertTrue(display[2].canPinToTop)
        assertEquals(c.entryId, display[3].entry.entryId)
        assertTrue(display[3].canPinToTop)
    }

    @Test
    fun scenario3_deleteWaitingDoesNotInterruptCurrent_deleteCurrentAdvancesToNext() {
        val manager = PlaylistManager()
        val a = manager.enqueueOrPlay(video("A")).entry
        val b = manager.enqueueOrPlay(video("B")).entry
        val c = manager.enqueueOrPlay(video("C")).entry

        // Delete waiting song B -> current stays A, waiting becomes [C]
        val waitingDel = manager.removePending(b.entryId)
        assertTrue(waitingDel is PlaylistManager.DeleteResult.RemovedFromWaiting)
        assertEquals("A", manager.snapshot().currentSong?.video?.videoId)
        assertEquals(listOf("C"), manager.snapshot().waitingQueue.map { it.video.videoId })

        // Delete currently playing song A -> promotes C
        val currentDel = manager.removePending(a.entryId)
        assertTrue(currentDel is PlaylistManager.DeleteResult.RemovedCurrentSong)
        assertEquals(c.entryId, (currentDel as PlaylistManager.DeleteResult.RemovedCurrentSong).nextEntry?.entryId)
        assertEquals("C", manager.snapshot().currentSong?.video?.videoId)

        // Delete last song C -> returns to IDLE (null)
        val lastDel = manager.removePending(c.entryId)
        assertNull((lastDel as PlaylistManager.DeleteResult.RemovedCurrentSong).nextEntry)
        assertNull(manager.snapshot().currentSong)
    }

    @Test
    fun scenario4_playedHistoryOnlyRecordsOnPlaying_deduplicatesCallbacks_ignoresFailures_neverAutoRequeues() {
        var fakeTime = 1000L
        val manager = PlaylistManager(clock = { fakeTime += 100L; fakeTime })

        val a = manager.enqueueOrPlay(video("A")).entry
        val b = manager.enqueueOrPlay(video("B")).entry
        val c = manager.enqueueOrPlay(video("C")).entry

        // Before entering PLAYING, played list must be empty
        assertEquals(0, manager.snapshot().playedCount)

        // Enter PLAYING for A, simulate duplicate ExoPlayer READY callbacks (seek/pause-resume)
        assertTrue(manager.markStartedPlaying(a))
        assertFalse(manager.markStartedPlaying(a))
        assertFalse(manager.markStartedPlaying(a))
        assertEquals(1, manager.snapshot().playedCount)
        assertEquals("A", manager.snapshot().playedHistory[0].video.videoId)

        // Advance to B, simulate failure before PLAYING -> advance to C without calling markStartedPlaying(b)
        val nextB = manager.advanceToNext()
        assertEquals(b.entryId, nextB?.entryId)
        val nextC = manager.advanceToNext()
        assertEquals(c.entryId, nextC?.entryId)
        assertTrue(manager.markStartedPlaying(c))

        // Played history must contain [A, C] in chronological order — failed song B is NOT recorded
        assertEquals(listOf("A", "C"), manager.snapshot().playedHistory.map { it.video.videoId })

        // C finishes -> queue empty -> returns null (IDLE), NEVER auto-requeues played history
        assertNull(manager.advanceToNext())
        assertNull(manager.snapshot().currentSong)
        assertEquals(0, manager.snapshot().pendingTotalCount)
        assertEquals(2, manager.snapshot().playedCount)
    }

    @Test
    fun scenario5_replayClearAndPreviousSongBehavior() {
        val manager = PlaylistManager()

        val a = manager.enqueueOrPlay(video("A")).entry
        manager.markStartedPlaying(a)
        val b = manager.enqueueOrPlay(video("B")).entry
        val advancedB = manager.advanceToNext()
        assertEquals(b.entryId, advancedB?.entryId)
        manager.markStartedPlaying(b)

        // Currently playing B, played history is [A, B] -> canGoPrevious is true -> steps back to A
        assertTrue(manager.snapshot().canGoPrevious)
        val prev = manager.stepToPrevious()
        assertNotNull(prev)
        assertEquals("A", prev?.video?.videoId)
        assertNotEquals(a.entryId, prev?.entryId)

        // Replay while busy appends to waiting queue with fresh entryId
        val replayBusy = manager.replay(video("B"))
        assertFalse(replayBusy.playImmediately)
        assertEquals(1, manager.snapshot().waitingQueue.size)

        // Clear played history does NOT affect current song or waiting queue
        manager.clearPlayedHistory()
        assertEquals(0, manager.snapshot().playedCount)
        assertEquals("A", manager.snapshot().currentSong?.video?.videoId)
        assertEquals(1, manager.snapshot().waitingQueue.size)

        // Drain queue to idle, then replay plays immediately
        manager.advanceToNext() // B
        manager.advanceToNext() // idle
        val replayIdle = manager.replay(video("A"))
        assertTrue(replayIdle.playImmediately)
        assertEquals("A", manager.snapshot().currentSong?.video?.videoId)
    }

    @Test
    fun scenario6_reorderWaitingQueue_protectsCurrentSongAndValidatesBounds() {
        val manager = PlaylistManager()
        val a = manager.enqueueOrPlay(video("A")).entry
        val b = manager.enqueueOrPlay(video("B")).entry
        val c = manager.enqueueOrPlay(video("C")).entry
        val d = manager.enqueueOrPlay(video("D")).entry

        // Display flags check: A(locked), B(down only), C(up & down), D(up only)
        val initialDisplay = manager.snapshot().pendingDisplayItems
        assertFalse(initialDisplay[0].canMoveUp)
        assertFalse(initialDisplay[0].canMoveDown)
        assertFalse(initialDisplay[1].canMoveUp)
        assertTrue(initialDisplay[1].canMoveDown)
        assertTrue(initialDisplay[2].canMoveUp)
        assertTrue(initialDisplay[2].canMoveDown)
        assertTrue(initialDisplay[3].canMoveUp)
        assertFalse(initialDisplay[3].canMoveDown)

        // Cannot move current song or out-of-bounds
        assertFalse(manager.moveWaitingUp(a.entryId))
        assertFalse(manager.moveWaitingDown(a.entryId))
        assertFalse(manager.moveWaitingUp(b.entryId))
        assertFalse(manager.moveWaitingDown(d.entryId))
        assertFalse(manager.moveWaitingItem(-1, 1))
        assertFalse(manager.moveWaitingItem(0, 5))
        assertFalse(manager.moveWaitingItem(1, 1))

        // Move C up -> [C, B, D]
        assertTrue(manager.moveWaitingUp(c.entryId))
        assertEquals(listOf("C", "B", "D"), manager.snapshot().waitingQueue.map { it.video.videoId })
        assertEquals("A", manager.snapshot().currentSong?.video?.videoId)

        // Move C down -> [B, C, D]
        assertTrue(manager.moveWaitingDown(c.entryId))
        assertEquals(listOf("B", "C", "D"), manager.snapshot().waitingQueue.map { it.video.videoId })

        // Drag D from waiting index 2 to 0 -> [D, B, C]
        assertTrue(manager.moveWaitingItem(2, 0))
        assertEquals(listOf("D", "B", "C"), manager.snapshot().waitingQueue.map { it.video.videoId })

        // Drag D from waiting index 0 to 2 -> [B, C, D]
        assertTrue(manager.moveWaitingItem(0, 2))
        assertEquals(listOf("B", "C", "D"), manager.snapshot().waitingQueue.map { it.video.videoId })
        assertEquals("A", manager.snapshot().currentSong?.video?.videoId)
    }
}
