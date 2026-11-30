package free.rm.skytube.ktv.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.google.android.exoplayer2.ExoPlaybackException
import com.google.android.exoplayer2.ExoPlayerFactory
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.SimpleExoPlayer
import com.google.android.exoplayer2.trackselection.AdaptiveTrackSelection
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector
import com.google.android.exoplayer2.ui.PlayerView
import com.google.android.exoplayer2.upstream.DefaultBandwidthMeter
import free.rm.skytube.R
import free.rm.skytube.businessobjects.Logger
import free.rm.skytube.ktv.model.KtvVideoItem
import free.rm.skytube.ktv.source.VideoStreamService
import io.reactivex.rxjava3.disposables.Disposable

/**
 * Immutable UI snapshot combining playback state, playlist queues, and error context.
 */
data class PlaybackUiState(
    val playbackState: PlaybackState,
    val playlist: PlaylistSnapshot,
    val errorMessage: String? = null
)

/**
 * Unified KTV Playback Controller owning the single shared [SimpleExoPlayer] instance.
 *
 * Responsibilities:
 * - Coordinates [PlaylistManager], [VideoStreamService], and [KtvMediaSourceFactory]
 * - Drives the strict state machine (IDLE / RESOLVING / PREPARING / PLAYING / PAUSED / ERROR / ENDED)
 * - Records played history ONLY when playback actually reaches PLAYING (deduplicated by entryId)
 * - Auto-advances to the next pending song on STATE_ENDED (with re-entrancy guard)
 * - Manages Android 5–9 Audio Focus compatibly (API 21–25 legacy vs API 26+ AudioFocusRequest)
 * - Supports seamless [attachPlayerView] surface switching for VGA ↔ HDMI dual-screen output
 * - Never performs video search or directly depends on NewPipeExtractor internal classes
 */
class PlaybackManager(
    context: Context,
    private val streamService: VideoStreamService,
    val playlistManager: PlaylistManager = PlaylistManager()
) {
    interface Listener {
        fun onPlaybackUiStateChanged(state: PlaybackUiState)
        fun onPlaybackToast(message: String)
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var player: SimpleExoPlayer? = null
    private var mediaSourceFactory: KtvMediaSourceFactory? = null
    private var attachedPlayerView: PlayerView? = null
    private var listener: Listener? = null

    private var resolveDisposable: Disposable? = null
    private var state: PlaybackState = PlaybackState.IDLE
    private var lastErrorMessage: String? = null
    private var activeEntry: QueueEntry? = null
    private var endedHandledEntryId: Long = -1L
    private var pendingAutoSkipRunnable: Runnable? = null

    private var audioFocusRequestObj: Any? = null

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                player?.volume = 0.25f
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                player?.volume = 1.0f
            }
        }
    }

    init {
        initExoPlayer()
    }

    private fun initExoPlayer() {
        val bandwidthMeter = DefaultBandwidthMeter()
        val trackSelectionFactory = AdaptiveTrackSelection.Factory(bandwidthMeter)
        val trackSelector = DefaultTrackSelector(trackSelectionFactory)
        val exoPlayer = ExoPlayerFactory.newSimpleInstance(appContext, trackSelector)
        exoPlayer.playWhenReady = false
        exoPlayer.addListener(object : Player.EventListener {
            override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) {
                handleExoPlayerStateChanged(playWhenReady, playbackState)
            }

            override fun onPlayerError(error: ExoPlaybackException) {
                Logger.e(this@PlaybackManager, "ExoPlayer error: ${error.message}", error)
                val message = error.cause?.message ?: error.message ?: appContext.getString(R.string.error)
                handlePlaybackFailure(message)
            }
        })
        player = exoPlayer
        mediaSourceFactory = KtvMediaSourceFactory(appContext, exoPlayer)
    }

    fun setListener(listener: Listener?) {
        this.listener = listener
        if (listener != null) {
            listener.onPlaybackUiStateChanged(currentUiState())
        }
    }

    fun currentUiState(): PlaybackUiState {
        return PlaybackUiState(
            playbackState = state,
            playlist = playlistManager.snapshot(),
            errorMessage = lastErrorMessage
        )
    }

    /**
     * Switches the video rendering target without recreating or stopping the single [SimpleExoPlayer].
     * Used in Phase 3/4 for VGA preview and in Phase 5 for seamless VGA ↔ HDMI Presentation handoff.
     */
    fun attachPlayerView(targetView: PlayerView?) {
        if (attachedPlayerView === targetView) {
            if (targetView != null && targetView.player !== player) {
                targetView.player = player
            }
            return
        }
        attachedPlayerView?.player = null
        attachedPlayerView = targetView
        targetView?.player = player
    }

    fun getCurrentPositionMs(): Long = player?.currentPosition ?: 0L

    fun getDurationMs(): Long = player?.duration ?: 0L

    fun seekTo(positionMs: Long) {
        val exo = player ?: return
        val duration = exo.duration
        if (duration > 0L) {
            exo.seekTo(positionMs.coerceIn(0L, duration))
        }
    }

    // ==================== User Actions ====================

    /**
     * Tapping a search result card:
     * - Plays immediately if IDLE/ENDED/ERROR with no active song
     * - Otherwise appends to the pending queue without interrupting playback
     */
    fun onVideoCardClicked(video: KtvVideoItem): EnqueueOutcome {
        val outcome = playlistManager.enqueueOrPlay(video)
        if (outcome.playImmediately) {
            listener?.onPlaybackToast(appContext.getString(R.string.ktv_toast_playing_now, video.title))
            startEntry(outcome.entry)
        } else {
            listener?.onPlaybackToast(appContext.getString(R.string.ktv_toast_added_to_queue, video.title))
            notifyStateChanged()
        }
        return outcome
    }

    fun replayFromHistory(video: KtvVideoItem): EnqueueOutcome {
        val outcome = playlistManager.replay(video)
        if (outcome.playImmediately) {
            listener?.onPlaybackToast(appContext.getString(R.string.ktv_toast_playing_now, video.title))
            startEntry(outcome.entry)
        } else {
            listener?.onPlaybackToast(appContext.getString(R.string.ktv_toast_replayed, video.title))
            notifyStateChanged()
        }
        return outcome
    }

    fun pinPendingToTop(entryId: Long) {
        val pinned = playlistManager.pinToTop(entryId)
        if (pinned != null) {
            listener?.onPlaybackToast(appContext.getString(R.string.ktv_toast_pinned_top, pinned.video.title))
            notifyStateChanged()
        }
    }

    fun movePendingItem(fromWaitingIndex: Int, toWaitingIndex: Int): Boolean {
        val moved = playlistManager.moveWaitingItem(fromWaitingIndex, toWaitingIndex)
        if (moved) {
            notifyStateChanged()
        }
        return moved
    }

    fun movePendingUp(entryId: Long): Boolean {
        val moved = playlistManager.moveWaitingUp(entryId)
        if (moved) {
            notifyStateChanged()
        }
        return moved
    }

    fun movePendingDown(entryId: Long): Boolean {
        val moved = playlistManager.moveWaitingDown(entryId)
        if (moved) {
            notifyStateChanged()
        }
        return moved
    }

    fun deletePending(entryId: Long) {
        when (val result = playlistManager.removePending(entryId)) {
            is PlaylistManager.DeleteResult.NotFound -> Unit
            is PlaylistManager.DeleteResult.RemovedFromWaiting -> {
                notifyStateChanged()
            }
            is PlaylistManager.DeleteResult.RemovedCurrentSong -> {
                cancelPendingAutoSkip()
                if (result.nextEntry != null) {
                    startEntry(result.nextEntry)
                } else {
                    stopToIdle()
                }
            }
        }
    }

    fun clearPlayedHistory() {
        playlistManager.clearPlayedHistory()
        listener?.onPlaybackToast(appContext.getString(R.string.ktv_toast_played_cleared))
        notifyStateChanged()
    }

    fun togglePlayPause() {
        val exo = player ?: return
        if (activeEntry == null) return
        when (state) {
            PlaybackState.PLAYING -> pause()
            PlaybackState.PAUSED -> resume()
            PlaybackState.ERROR -> activeEntry?.let { startEntry(it) }
            else -> Unit
        }
    }

    fun pause() {
        val exo = player ?: return
        if (exo.playWhenReady) {
            exo.playWhenReady = false
        }
        if (state == PlaybackState.PLAYING) {
            state = PlaybackState.PAUSED
            notifyStateChanged()
        }
    }

    fun resume() {
        val exo = player ?: return
        if (activeEntry == null) return
        requestAudioFocus()
        exo.playWhenReady = true
    }

    fun playNext() {
        cancelPendingAutoSkip()
        val next = playlistManager.advanceToNext()
        if (next != null) {
            startEntry(next)
        } else {
            stopToIdle()
        }
    }

    fun playPrevious() {
        cancelPendingAutoSkip()
        val prev = playlistManager.stepToPrevious()
        if (prev != null) {
            startEntry(prev)
        }
    }

    // ==================== Internal Playback State Machine ====================

    private fun startEntry(entry: QueueEntry) {
        cancelPendingAutoSkip()
        resolveDisposable?.dispose()

        activeEntry = entry
        endedHandledEntryId = -1L
        lastErrorMessage = null
        state = PlaybackState.RESOLVING
        player?.stop(true)
        notifyStateChanged()

        resolveDisposable = streamService.resolvePlayableStream(entry.video.videoId)
            .subscribe({ resolvedStream ->
                if (activeEntry?.entryId != entry.entryId) {
                    return@subscribe
                }
                requestAudioFocus()
                state = PlaybackState.PREPARING
                notifyStateChanged()
                mediaSourceFactory?.prepare(resolvedStream)
                player?.playWhenReady = true
            }, { error ->
                if (activeEntry?.entryId != entry.entryId) {
                    return@subscribe
                }
                Logger.e(this, "Stream resolve error for ${entry.video.videoId}: ${error.message}", error)
                val msg = error.message ?: appContext.getString(R.string.error)
                handlePlaybackFailure(msg)
            })
    }

    private fun handleExoPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) {
        val current = activeEntry ?: return

        when (playbackState) {
            Player.STATE_BUFFERING -> {
                if (state != PlaybackState.PLAYING) {
                    state = PlaybackState.PREPARING
                    notifyStateChanged()
                }
            }
            Player.STATE_READY -> {
                if (playWhenReady) {
                    state = PlaybackState.PLAYING
                    // Record into 已播 ONLY when actually entering PLAYING (idempotent by entryId)
                    playlistManager.markStartedPlaying(current)
                } else {
                    state = PlaybackState.PAUSED
                }
                notifyStateChanged()
            }
            Player.STATE_ENDED -> {
                // Re-entrancy guard against duplicate STATE_ENDED callbacks
                if (endedHandledEntryId == current.entryId) {
                    return
                }
                endedHandledEntryId = current.entryId
                state = PlaybackState.ENDED
                notifyStateChanged()

                // Auto-advance to next waiting song (or return to IDLE if none)
                val next = playlistManager.advanceToNext()
                if (next != null) {
                    startEntry(next)
                } else {
                    stopToIdle()
                }
            }
            Player.STATE_IDLE -> Unit
        }
    }

    private fun handlePlaybackFailure(message: String) {
        val failedEntry = activeEntry
        lastErrorMessage = message
        state = PlaybackState.ERROR
        player?.stop(true)
        notifyStateChanged()

        // Failed video is NEVER recorded in 已播.
        // If waiting songs remain, auto-skip gracefully after 2s so the KTV queue never stalls.
        val snapshot = playlistManager.snapshot()
        if (snapshot.waitingQueue.isNotEmpty()) {
            listener?.onPlaybackToast(appContext.getString(R.string.ktv_toast_skipping_error))
            val skipRunnable = Runnable {
                if (activeEntry?.entryId == failedEntry?.entryId && state == PlaybackState.ERROR) {
                    playNext()
                }
            }
            pendingAutoSkipRunnable = skipRunnable
            mainHandler.postDelayed(skipRunnable, 2000L)
        } else {
            if (failedEntry != null) {
                playlistManager.clearCurrentIfMatches(failedEntry.entryId)
            }
            activeEntry = null
            notifyStateChanged()
        }
    }

    private fun stopToIdle() {
        cancelPendingAutoSkip()
        resolveDisposable?.dispose()
        activeEntry = null
        lastErrorMessage = null
        state = PlaybackState.IDLE
        player?.stop(true)
        abandonAudioFocus()
        notifyStateChanged()
    }

    private fun cancelPendingAutoSkip() {
        pendingAutoSkipRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingAutoSkipRunnable = null
    }

    private fun notifyStateChanged() {
        listener?.onPlaybackUiStateChanged(currentUiState())
    }

    // ==================== Android 5–9 Compatible Audio Focus ====================

    @Suppress("DEPRECATION")
    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()
            audioFocusRequestObj = req
            audioManager.requestAudioFocus(req)
        } else {
            audioManager.requestAudioFocus(
                audioFocusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (audioFocusRequestObj as? AudioFocusRequest)?.let {
                audioManager.abandonAudioFocusRequest(it)
            }
            audioFocusRequestObj = null
        } else {
            audioManager.abandonAudioFocus(audioFocusChangeListener)
        }
    }

    fun release() {
        cancelPendingAutoSkip()
        resolveDisposable?.dispose()
        listener = null
        attachedPlayerView?.player = null
        attachedPlayerView = null
        abandonAudioFocus()
        player?.release()
        player = null
        mediaSourceFactory = null
    }
}
