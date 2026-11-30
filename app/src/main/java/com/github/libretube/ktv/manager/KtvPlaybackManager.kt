package com.github.libretube.ktv.manager

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.github.libretube.R
import com.github.libretube.ktv.audio.KtvAudioChannelMode
import com.github.libretube.ktv.compat.KtvPlatformCompat
import com.github.libretube.ktv.compat.KtvPlatformCompatFactory
import com.github.libretube.ktv.model.KtvBackupBundle
import com.github.libretube.ktv.model.KtvDisplayResolution
import com.github.libretube.ktv.model.KtvDisplayStatus
import com.github.libretube.ktv.model.KtvEnqueueResult
import com.github.libretube.ktv.model.KtvHdmiResizeMode
import com.github.libretube.ktv.model.KtvOrientationMode
import com.github.libretube.ktv.model.KtvPlaybackState
import com.github.libretube.ktv.model.KtvPlayerStatus
import com.github.libretube.ktv.model.KtvSongbook
import com.github.libretube.ktv.model.KtvVgaScreenProfile
import com.github.libretube.ktv.model.KtvVideo
import com.github.libretube.ktv.queue.KtvQueueManager
import com.github.libretube.ktv.repo.KtvPlaybackRepository
import com.github.libretube.ktv.service.KtvPlaybackService
import com.github.libretube.ktv.video.KtvDualSurfaceVideoBroadcaster
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Application-scoped coordinator uniting [KtvQueueManager], [KtvPlaybackRepository],
 * [KtvPlaybackService], and HDMI display/OSD state into a single reactive [StateFlow].
 */
@OptIn(UnstableApi::class)
object KtvPlaybackManager {
    private const val TAG = "KtvPlaybackManager"
    private const val DEFAULT_OSD_DURATION_MS = 4500L
    private const val UP_NEXT_REMINDER_WINDOW_MS = 15_000L
    private const val ERROR_AUTO_SKIP_SECONDS = 5
    private const val MAX_HISTORY_SIZE = 99
    private const val MIN_PITCH_SEMITONES = -6
    private const val MAX_PITCH_SEMITONES = 6
    private val SPEED_PRESETS = listOf(1.0f, 1.10f, 1.20f, 0.85f, 0.90f)

    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var appContext: Context
    private lateinit var platformCompat: KtvPlatformCompat
    private lateinit var repository: KtvPlaybackRepository
    private lateinit var queueManager: KtvQueueManager

    @Volatile
    private var initialized = false

    private var boundService: KtvPlaybackService? = null
    private var isBindingService = false
    private var pendingVideoToPlay: KtvVideo? = null

    private var osdClearJob: Job? = null
    private var errorSkipJob: Job? = null
    private var upNextRemindedEntryId: String? = null
    private val recordedPlayedEntryIds = HashSet<String>()
    private var isAppInForeground: Boolean = true
    private var pausedByBackground: Boolean = false
    private var videoBroadcaster: KtvDualSurfaceVideoBroadcaster? = null

    private val _state = MutableStateFlow(KtvPlaybackState())
    val state: StateFlow<KtvPlaybackState> = _state.asStateFlow()

    private val _currentCues = MutableStateFlow<List<Cue>>(emptyList())
    val currentCues: StateFlow<List<Cue>> = _currentCues.asStateFlow()

    private val serviceCallback = object : KtvPlaybackService.PlaybackCallback {
        override fun onPlayerStatusChanged(status: KtvPlayerStatus, errorMessage: String?) {
            if (status != KtvPlayerStatus.ERROR) {
                cancelErrorSkipCountdown()
            }

            _state.update { current ->
                current.copy(
                    playerStatus = status,
                    errorMessage = if (status == KtvPlayerStatus.ERROR) errorMessage else null,
                    errorCountdownSeconds = if (status == KtvPlayerStatus.ERROR) current.errorCountdownSeconds else null
                )
            }

            if (status == KtvPlayerStatus.PLAYING) {
                _state.value.currentVideo?.let { video ->
                    recordPlayedHistoryIfNeeded(video)
                    if (upNextRemindedEntryId == null) {
                        showOsdBanner(
                            appContext.getString(R.string.ktv_osd_now_playing, video.title)
                        )
                    }
                }
            } else if (status == KtvPlayerStatus.ERROR) {
                maybeStartErrorAutoSkipCountdown()
            }
        }

        override fun onVideoMetadataResolved(
            enrichedVideo: KtvVideo,
            resolverName: String,
            usedFallback: Boolean
        ) {
            queueManager.updateCurrentMetadata(enrichedVideo)
            updateStoredMetadata(enrichedVideo)
            _state.update {
                it.copy(
                    activeStreamResolverName = resolverName,
                    usingFallbackResolver = usedFallback
                )
            }
        }

        override fun onFallbackEngaged(video: KtvVideo, reason: String) {
            _state.update { it.copy(usingFallbackResolver = true) }
            showOsdBanner(
                appContext.getString(R.string.ktv_osd_newpipe_fallback),
                durationMs = 5000L
            )
        }

        override fun onProgressChanged(positionMs: Long, durationMs: Long) {
            _state.update { current ->
                if (current.currentPositionMs == positionMs && current.durationMs == durationMs) {
                    current
                } else {
                    current.copy(
                        currentPositionMs = positionMs,
                        durationMs = durationMs
                    )
                }
            }

            // Show a gentle HDMI "Up Next" OSD alert ~15s before the current song finishes.
            val currentState = _state.value
            val currentVideo = currentState.currentVideo ?: return
            val nextVideo = currentState.upNextQueue.firstOrNull() ?: return
            if (
                currentState.playerStatus == KtvPlayerStatus.PLAYING &&
                durationMs > UP_NEXT_REMINDER_WINDOW_MS &&
                durationMs - positionMs in 1..UP_NEXT_REMINDER_WINDOW_MS &&
                upNextRemindedEntryId != currentVideo.queueEntryId
            ) {
                upNextRemindedEntryId = currentVideo.queueEntryId
                showOsdBanner(
                    appContext.getString(R.string.ktv_osd_up_next, nextVideo.title),
                    durationMs = 6000L
                )
            }
        }

        override fun onPlaybackEnded() {
            advanceToNextTrack()
        }

        override fun onPlayerAvailable(player: ExoPlayer) {
            val surface = videoBroadcaster?.getPlayerSurface()
            if (surface != null) {
                boundService?.setVideoOutputSurface(surface)
            }
            _state.update { it.copy() }
        }

        override fun onVideoSizeChanged(width: Int, height: Int, pixelWidthHeightRatio: Float) {
            videoBroadcaster?.setVideoSize(width, height, pixelWidthHeightRatio)
        }

        override fun onCuesChanged(cues: List<Cue>) {
            _currentCues.value = cues
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            isBindingService = false
            val localBinder = service as? KtvPlaybackService.LocalBinder ?: return
            val ktvService = localBinder.getService()
            boundService = ktvService
            ktvService.setCallback(serviceCallback)

            // Sync current runtime settings to service on connect.
            val current = _state.value
            ktvService.setAudioChannelMode(current.audioChannelMode)
            ktvService.setSubtitlesEnabled(current.subtitlesEnabled)
            ktvService.setVolume(current.volumeLevel)
            ktvService.setMuted(current.isMuted)
            ktvService.setPlaybackSpeedAndPitch(current.playbackSpeed, current.pitchSemitones)
            ktvService.setVideoOutputSurface(videoBroadcaster?.getPlayerSurface())

            val pending = pendingVideoToPlay
            pendingVideoToPlay = null
            if (!isAppInForeground && !current.backgroundAudioEnabled) {
                ktvService.pauseForBackground()
            }
            if (pending != null) {
                ktvService.playVideo(pending)
            } else {
                _state.update { it.copy() }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBindingService = false
            boundService = null
        }
    }

    fun initialize(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        platformCompat = KtvPlatformCompatFactory.create()
        repository = KtvPlaybackRepository(appContext, platformCompat)
        queueManager = KtvQueueManager(repository)
        videoBroadcaster = KtvDualSurfaceVideoBroadcaster(
            onFallbackDirectSurfaceChanged = { fallbackSurface ->
                managerScope.launch {
                    boundService?.setVideoOutputSurface(fallbackSurface)
                }
            }
        )
        initialized = true

        _state.update { current ->
            current.copy(
                ktvModeEnabled = repository.isKtvModeEnabled(),
                vgaOrientationMode = repository.getVgaOrientationMode(),
                audioChannelMode = repository.getAudioChannelMode(),
                hdmiResizeMode = repository.getHdmiResizeMode(),
                subtitlesEnabled = repository.isSubtitlesEnabled(),
                autoSkipOnError = repository.isAutoSkipOnErrorEnabled(),
                showHdmiUpNextOverlay = repository.isHdmiUpNextOverlayEnabled(),
                newPipeFallbackEnabled = repository.isNewPipeFallbackEnabled(),
                backgroundAudioEnabled = repository.isBackgroundAudioEnabled(),
                resetPitchOnNextSong = repository.isResetPitchOnNextSongEnabled(),
                favorites = repository.loadFavorites(),
                history = repository.loadHistory().takeLast(MAX_HISTORY_SIZE),
                songbooks = repository.loadSongbooks(),
                currentVideo = queueManager.snapshot.value.currentVideo,
                upNextQueue = queueManager.snapshot.value.upNextQueue,
                preventDuplicates = queueManager.snapshot.value.preventDuplicates,
                displayLimitationMessage = appContext.getString(R.string.ktv_display_mirroring_limitation)
            )
        }

        managerScope.launch {
            queueManager.snapshot.collect { snapshot ->
                _state.update { current ->
                    current.copy(
                        currentVideo = snapshot.currentVideo,
                        upNextQueue = snapshot.upNextQueue,
                        preventDuplicates = snapshot.preventDuplicates
                    )
                }
            }
        }
    }

    fun isKtvModeEnabled(): Boolean = if (initialized) _state.value.ktvModeEnabled else false

    fun setKtvModeEnabled(enabled: Boolean) {
        if (!initialized) return
        repository.setKtvModeEnabled(enabled)
        _state.update { it.copy(ktvModeEnabled = enabled) }
    }

    fun getActivePlayer(): Player? = boundService?.getPlayer()

    fun registerVideoSurface(
        target: KtvDualSurfaceVideoBroadcaster.VideoTarget,
        surface: Surface?,
        width: Int,
        height: Int,
        resizeMode: KtvHdmiResizeMode = KtvHdmiResizeMode.FIT,
        active: Boolean = true
    ) {
        if (!initialized) return
        val broadcaster = videoBroadcaster ?: return
        broadcaster.setOutputSurface(
            target = target,
            surface = surface,
            width = width,
            height = height,
            resizeMode = resizeMode,
            active = active
        )
        boundService?.setVideoOutputSurface(broadcaster.getPlayerSurface())
    }

    fun updateVideoSurfaceSize(
        target: KtvDualSurfaceVideoBroadcaster.VideoTarget,
        width: Int,
        height: Int
    ) {
        videoBroadcaster?.updateOutputSize(target, width, height)
    }

    fun setVideoSurfaceActive(
        target: KtvDualSurfaceVideoBroadcaster.VideoTarget,
        active: Boolean
    ) {
        videoBroadcaster?.setTargetActive(target, active)
    }

    fun unregisterVideoSurfaceBlocking(target: KtvDualSurfaceVideoBroadcaster.VideoTarget) {
        videoBroadcaster?.removeOutputSurfaceBlocking(target)
    }

    fun onVideoCardClicked(context: Context, video: KtvVideo): KtvEnqueueResult {
        if (!initialized) initialize(context)

        val freshVideo = video.copy(queueEntryId = java.util.UUID.randomUUID().toString())
        val result = queueManager.enqueueOrPlay(freshVideo)
        when (result) {
            is KtvEnqueueResult.StartedImmediately -> {
                startPlaybackInService(result.video)
                Toast.makeText(
                    context,
                    context.getString(R.string.ktv_ed_toast_playing, result.video.title),
                    Toast.LENGTH_SHORT
                ).show()
            }

            is KtvEnqueueResult.Enqueued -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.ktv_ed_toast_queued, result.video.title),
                    Toast.LENGTH_SHORT
                ).show()
            }

            is KtvEnqueueResult.DuplicateIgnored -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.ktv_toast_duplicate_ignored),
                    Toast.LENGTH_SHORT
                ).show()
            }

            is KtvEnqueueResult.QueueFull -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.ktv_toast_queue_full, result.maxItems),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        return result
    }

    /**
     * Replays a song from the "Played" (已播) list: starts immediately if idle, or appends to Pending.
     */
    fun replayFromHistory(context: Context, video: KtvVideo): KtvEnqueueResult {
        if (!initialized) initialize(context)
        val freshVideo = video.copy(queueEntryId = java.util.UUID.randomUUID().toString())
        val result = queueManager.enqueueOrPlay(freshVideo)
        when (result) {
            is KtvEnqueueResult.StartedImmediately -> {
                startPlaybackInService(result.video)
                Toast.makeText(
                    context,
                    context.getString(R.string.ktv_ed_toast_playing, result.video.title),
                    Toast.LENGTH_SHORT
                ).show()
            }

            is KtvEnqueueResult.Enqueued -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.ktv_toast_replayed, result.video.title),
                    Toast.LENGTH_SHORT
                ).show()
            }

            is KtvEnqueueResult.DuplicateIgnored -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.ktv_toast_duplicate_ignored),
                    Toast.LENGTH_SHORT
                ).show()
            }

            is KtvEnqueueResult.QueueFull -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.ktv_toast_queue_full, result.maxItems),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        return result
    }

    fun onVideoIdClicked(context: Context, videoId: String) {
        onVideoCardClicked(context, KtvVideo(videoId = videoId, title = videoId))
    }

    fun enqueueNext(context: Context, video: KtvVideo): KtvEnqueueResult {
        if (!initialized) initialize(context)
        val freshEntry = video.copy(queueEntryId = java.util.UUID.randomUUID().toString())
        val result = queueManager.enqueueNext(freshEntry)
        when (result) {
            is KtvEnqueueResult.StartedImmediately -> {
                startPlaybackInService(result.video)
                Toast.makeText(
                    context,
                    context.getString(R.string.ktv_toast_playing_now, result.video.title),
                    Toast.LENGTH_SHORT
                ).show()
            }

            is KtvEnqueueResult.Enqueued -> {
                showOsdBanner(appContext.getString(R.string.ktv_osd_pinned_next, result.video.title))
                Toast.makeText(
                    context,
                    context.getString(R.string.ktv_toast_inserted_next, result.video.title),
                    Toast.LENGTH_SHORT
                ).show()
            }

            is KtvEnqueueResult.DuplicateIgnored -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.ktv_toast_duplicate_ignored),
                    Toast.LENGTH_SHORT
                ).show()
            }

            is KtvEnqueueResult.QueueFull -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.ktv_toast_queue_full, result.maxItems),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        return result
    }

    fun enqueueBatch(context: Context, videos: List<KtvVideo>): Int {
        if (!initialized) initialize(context)
        if (videos.isEmpty()) return 0

        val result = queueManager.enqueueBatch(videos)
        result.startedNow?.let { first ->
            startPlaybackInService(first)
        }

        val added = result.totalAdded
        if (added > 0) {
            showOsdBanner(appContext.getString(R.string.ktv_osd_batch_added, added))
            Toast.makeText(
                context,
                context.getString(R.string.ktv_toast_batch_enqueued, added),
                Toast.LENGTH_SHORT
            ).show()
        } else if (result.skippedDuplicates > 0) {
            Toast.makeText(
                context,
                context.getString(R.string.ktv_toast_duplicate_ignored),
                Toast.LENGTH_SHORT
            ).show()
        }
        return added
    }

    fun togglePlayPause() {
        if (!initialized) return
        cancelErrorSkipCountdown()
        pausedByBackground = false
        val current = _state.value.currentVideo
        if (current == null) {
            val next = queueManager.popNextToCurrent() ?: return
            startPlaybackInService(next)
            return
        }
        boundService?.togglePlayPause() ?: startPlaybackInService(current)
    }

    fun replayCurrent() {
        if (!initialized) return
        cancelErrorSkipCountdown()
        val current = _state.value.currentVideo ?: return
        upNextRemindedEntryId = null
        boundService?.replayCurrent() ?: startPlaybackInService(current)
        showOsdBanner(appContext.getString(R.string.ktv_osd_replaying, current.title))
    }

    fun retryCurrent() {
        if (!initialized) return
        cancelErrorSkipCountdown()
        val current = _state.value.currentVideo ?: return
        startPlaybackInService(current)
    }

    fun retryCurrentWithFallback() {
        if (!initialized) return
        cancelErrorSkipCountdown()
        val current = _state.value.currentVideo ?: return
        val service = boundService
        if (service != null) {
            service.retryCurrentWithFallback()
        } else {
            startPlaybackInService(current)
        }
    }

    fun seekTo(positionMs: Long) {
        if (!initialized) return
        boundService?.seekTo(positionMs)
    }

    fun skipCurrent() {
        if (!initialized) return
        cancelErrorSkipCountdown()
        advanceToNextTrack()
    }

    fun stopPlayback() {
        if (!initialized) return
        cancelErrorSkipCountdown()
        pausedByBackground = false
        pendingVideoToPlay = null
        upNextRemindedEntryId = null
        queueManager.clearCurrent()
        boundService?.stopPlayback()
        videoBroadcaster?.clearFrames()
        _currentCues.value = emptyList()
        _state.update {
            it.copy(
                playerStatus = KtvPlayerStatus.IDLE,
                currentPositionMs = 0L,
                durationMs = 0L,
                activeStreamResolverName = null,
                usingFallbackResolver = false,
                errorMessage = null,
                errorCountdownSeconds = null,
                osdBannerText = null
            )
        }
    }

    fun removeFromQueue(index: Int) {
        if (!initialized) return
        queueManager.removeAt(index)
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        if (!initialized) return
        queueManager.moveItem(fromIndex, toIndex)
    }

    fun pinToTop(index: Int) {
        if (!initialized) return
        val pinned = queueManager.moveToTop(index) ?: return
        showOsdBanner(appContext.getString(R.string.ktv_osd_pinned_next, pinned.title))
    }

    fun pinPendingByEntryId(queueEntryId: String): KtvVideo? {
        if (!initialized) return null
        val pinned = queueManager.pinByEntryId(queueEntryId) ?: return null
        showOsdBanner(appContext.getString(R.string.ktv_osd_pinned_next, pinned.title))
        return pinned
    }

    /**
     * Deletes a song from the Pending (待播) list by [queueEntryId].
     * - If it is the currently playing song: automatically advances to the next pending song
     *   (or enters IDLE if the queue is empty).
     * - If it is a waiting song: removes it silently without interrupting current playback.
     */
    fun deletePendingByEntryId(queueEntryId: String): Boolean {
        if (!initialized) return false
        val current = _state.value.currentVideo
        if (current?.queueEntryId == queueEntryId) {
            skipCurrent()
            return true
        }
        return queueManager.removeByEntryId(queueEntryId)
    }

    fun movePendingUpByEntryId(queueEntryId: String): Boolean {
        if (!initialized) return false
        return queueManager.moveUpByEntryId(queueEntryId)
    }

    fun movePendingDownByEntryId(queueEntryId: String): Boolean {
        if (!initialized) return false
        return queueManager.moveDownByEntryId(queueEntryId)
    }

    /**
     * Steps back to the most recently played song prior to the current track while preserving the
     * current song at the front of the waiting queue.
     */
    fun playPrevious(): Boolean {
        if (!initialized) return false
        val currentEntryId = _state.value.currentVideo?.queueEntryId
        val previous = _state.value.history.lastOrNull { it.queueEntryId != currentEntryId } ?: return false
        cancelErrorSkipCountdown()
        val promoted = queueManager.playPreviousVideo(previous)
        startPlaybackInService(promoted)
        return true
    }

    fun shuffleQueue() {
        if (!initialized) return
        if (queueManager.shuffleUpNextQueue()) {
            showOsdBanner(appContext.getString(R.string.ktv_osd_shuffled))
        }
    }

    fun clearQueue() {
        if (!initialized) return
        queueManager.clearUpNextQueue()
    }

    fun setPreventDuplicates(enabled: Boolean) {
        if (!initialized) return
        queueManager.setPreventDuplicates(enabled)
    }

    fun setAutoSkipOnError(enabled: Boolean) {
        if (!initialized) return
        repository.setAutoSkipOnErrorEnabled(enabled)
        _state.update { it.copy(autoSkipOnError = enabled) }
        if (!enabled) {
            cancelErrorSkipCountdown()
        }
    }

    fun cycleAudioChannelMode(): KtvAudioChannelMode {
        val next = _state.value.audioChannelMode.next()
        setAudioChannelMode(next)
        return next
    }

    fun setAudioChannelMode(mode: KtvAudioChannelMode) {
        if (!initialized) return
        repository.setAudioChannelMode(mode)
        boundService?.setAudioChannelMode(mode)
        _state.update { it.copy(audioChannelMode = mode) }

        val label = when (mode) {
            KtvAudioChannelMode.STEREO -> appContext.getString(R.string.ktv_audio_stereo)
            KtvAudioChannelMode.VOCAL_REDUCE -> appContext.getString(R.string.ktv_audio_vocal_reduce)
            KtvAudioChannelMode.LEFT_ONLY -> appContext.getString(R.string.ktv_audio_left_only)
            KtvAudioChannelMode.RIGHT_ONLY -> appContext.getString(R.string.ktv_audio_right_only)
        }
        showOsdBanner(appContext.getString(R.string.ktv_osd_audio_mode, label))
    }

    fun toggleSubtitles(): Boolean {
        val next = !_state.value.subtitlesEnabled
        setSubtitlesEnabled(next)
        return next
    }

    fun setSubtitlesEnabled(enabled: Boolean) {
        if (!initialized) return
        repository.setSubtitlesEnabled(enabled)
        boundService?.setSubtitlesEnabled(enabled)
        _state.update { it.copy(subtitlesEnabled = enabled) }
        showOsdBanner(
            appContext.getString(
                if (enabled) R.string.ktv_osd_subtitles_on else R.string.ktv_osd_subtitles_off
            )
        )
    }

    fun toggleMute(): Boolean {
        val next = !_state.value.isMuted
        setMuted(next)
        return next
    }

    fun setMuted(muted: Boolean) {
        if (!initialized) return
        boundService?.setMuted(muted)
        _state.update { it.copy(isMuted = muted) }
        showOsdBanner(
            appContext.getString(if (muted) R.string.ktv_osd_muted else R.string.ktv_osd_unmuted)
        )
    }

    fun setVolume(volume: Float) {
        if (!initialized) return
        val clamped = volume.coerceIn(0f, 1f)
        boundService?.setVolume(clamped)
        _state.update { it.copy(volumeLevel = clamped, isMuted = clamped == 0f) }
    }

    fun shiftPitch(deltaSemitones: Int) {
        if (!initialized) return
        setPitchSemitones(_state.value.pitchSemitones + deltaSemitones)
    }

    fun resetPitch() {
        if (!initialized) return
        setPitchSemitones(0)
    }

    fun setPitchSemitones(semitones: Int) {
        if (!initialized) return
        val clamped = semitones.coerceIn(MIN_PITCH_SEMITONES, MAX_PITCH_SEMITONES)
        if (_state.value.pitchSemitones == clamped) return
        _state.update { it.copy(pitchSemitones = clamped) }
        boundService?.setPlaybackSpeedAndPitch(_state.value.playbackSpeed, clamped)
        val pitchLabel = when {
            clamped > 0 -> appContext.getString(R.string.ktv_pitch_positive, clamped)
            clamped < 0 -> appContext.getString(R.string.ktv_pitch_negative, clamped)
            else -> appContext.getString(R.string.ktv_pitch_original)
        }
        showOsdBanner(appContext.getString(R.string.ktv_osd_pitch, pitchLabel))
    }

    fun cyclePlaybackSpeed(): Float {
        if (!initialized) return 1.0f
        val current = _state.value.playbackSpeed
        val idx = SPEED_PRESETS.indexOfFirst { kotlin.math.abs(it - current) < 0.02f }
        val next = SPEED_PRESETS[(idx + 1) % SPEED_PRESETS.size]
        setPlaybackSpeed(next)
        return next
    }

    fun setPlaybackSpeed(speed: Float) {
        if (!initialized) return
        val clamped = speed.coerceIn(0.5f, 2.0f)
        _state.update { it.copy(playbackSpeed = clamped) }
        boundService?.setPlaybackSpeedAndPitch(clamped, _state.value.pitchSemitones)
        val formatted = String.format(java.util.Locale.US, "%.2fx", clamped)
            .replace(".00x", ".0x")
            .replace("0x", "x")
        showOsdBanner(appContext.getString(R.string.ktv_osd_speed, formatted))
    }

    fun setResetPitchOnNextSong(enabled: Boolean) {
        if (!initialized) return
        repository.setResetPitchOnNextSongEnabled(enabled)
        _state.update { it.copy(resetPitchOnNextSong = enabled) }
    }

    fun toggleCurrentFavorite() {
        if (!initialized) return
        val current = _state.value.currentVideo ?: return
        toggleFavorite(current)
    }

    fun toggleFavorite(video: KtvVideo): Boolean {
        if (!initialized) return false
        val currentFavorites = _state.value.favorites
        val exists = currentFavorites.any { it.videoId == video.videoId }
        val updated = if (exists) {
            currentFavorites.filterNot { it.videoId == video.videoId }
        } else {
            listOf(video) + currentFavorites
        }
        repository.saveFavorites(updated)
        _state.update { it.copy(favorites = updated) }
        showOsdBanner(
            appContext.getString(
                if (exists) R.string.ktv_osd_favorite_removed else R.string.ktv_osd_favorite_added,
                video.title
            )
        )
        return !exists
    }

    fun clearHistory() {
        if (!initialized) return
        if (_state.value.history.isEmpty()) return
        recordedPlayedEntryIds.clear()
        repository.saveHistory(emptyList())
        _state.update { it.copy(history = emptyList()) }
    }

    fun setShowHdmiUpNextOverlay(enabled: Boolean) {
        if (!initialized) return
        repository.setHdmiUpNextOverlayEnabled(enabled)
        _state.update { it.copy(showHdmiUpNextOverlay = enabled) }
    }

    fun setNewPipeFallbackEnabled(enabled: Boolean) {
        if (!initialized) return
        repository.setNewPipeFallbackEnabled(enabled)
        _state.update { it.copy(newPipeFallbackEnabled = enabled) }
    }

    fun setBackgroundAudioEnabled(enabled: Boolean) {
        if (!initialized) return
        repository.setBackgroundAudioEnabled(enabled)
        _state.update { it.copy(backgroundAudioEnabled = enabled) }
        if (enabled && pausedByBackground) {
            pausedByBackground = false
            boundService?.resumeFromBackground(shouldResume = false)
        }
    }

    fun onAppMovedToBackground() {
        isAppInForeground = false
        if (!initialized) return
        val current = _state.value
        if (!current.backgroundAudioEnabled) {
            if (current.playerStatus == KtvPlayerStatus.PLAYING ||
                current.playerStatus == KtvPlayerStatus.LOADING
            ) {
                pausedByBackground = true
            }
            boundService?.pauseForBackground()
        }
    }

    fun onAppReturnedToForeground() {
        isAppInForeground = true
        if (!initialized) return
        val shouldResume = pausedByBackground && _state.value.currentVideo != null
        pausedByBackground = false
        boundService?.resumeFromBackground(shouldResume)
    }

    fun saveCurrentAsSongbook(rawName: String): KtvSongbook? {
        if (!initialized) return null
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) return null

        val currentState = _state.value
        val songs = buildList {
            currentState.currentVideo?.let { add(it) }
            addAll(currentState.upNextQueue)
        }
        if (songs.isEmpty()) return null

        val book = KtvSongbook(name = trimmed, songs = songs)
        val updated = listOf(book) + currentState.songbooks.filterNot {
            it.name.equals(trimmed, ignoreCase = true)
        }
        repository.saveSongbooks(updated)
        _state.update { it.copy(songbooks = updated) }
        return book
    }

    fun loadSongbook(context: Context, songbookId: String): Int {
        if (!initialized) initialize(context)
        val book = _state.value.songbooks.firstOrNull { it.id == songbookId } ?: return 0
        return enqueueBatch(context, book.songs)
    }

    fun deleteSongbook(songbookId: String) {
        if (!initialized) return
        val updated = _state.value.songbooks.filterNot { it.id == songbookId }
        repository.saveSongbooks(updated)
        _state.update { it.copy(songbooks = updated) }
    }

    fun exportBackupJson(): String {
        val currentState = _state.value
        val bundle = KtvBackupBundle(
            upNextQueue = buildList {
                currentState.currentVideo?.let { add(it) }
                addAll(currentState.upNextQueue)
            },
            favorites = currentState.favorites,
            songbooks = currentState.songbooks
        )
        return repository.encodeBackupBundle(bundle)
    }

    fun importBackupJson(rawJson: String): KtvBackupBundle? {
        if (!initialized) return null
        val decoded = repository.decodeBackupBundle(rawJson) ?: return null

        if (decoded.upNextQueue.isNotEmpty()) {
            queueManager.replaceUpNextQueue(decoded.upNextQueue)
        }
        val mergedFavorites = (decoded.favorites + _state.value.favorites)
            .distinctBy { it.videoId }
        val mergedSongbooks = (decoded.songbooks + _state.value.songbooks)
            .distinctBy { it.id }

        repository.saveFavorites(mergedFavorites)
        repository.saveSongbooks(mergedSongbooks)
        _state.update {
            it.copy(
                favorites = mergedFavorites,
                songbooks = mergedSongbooks
            )
        }
        return decoded
    }

    fun toggleHdmiResizeMode(): KtvHdmiResizeMode {
        val next = _state.value.hdmiResizeMode.toggle()
        if (!initialized) return next
        repository.setHdmiResizeMode(next)
        videoBroadcaster?.updateOutputResizeMode(
            KtvDualSurfaceVideoBroadcaster.VideoTarget.HDMI,
            next
        )
        _state.update { it.copy(hdmiResizeMode = next) }
        val label = appContext.getString(
            if (next == KtvHdmiResizeMode.ZOOM) R.string.ktv_hdmi_zoom else R.string.ktv_hdmi_fit
        )
        showOsdBanner(appContext.getString(R.string.ktv_osd_hdmi_mode, label))
        return next
    }

    fun setVgaOrientationMode(mode: KtvOrientationMode) {
        if (!initialized) return
        repository.setVgaOrientationMode(mode)
        _state.update { it.copy(vgaOrientationMode = mode) }
    }

    fun cycleVgaOrientationMode(): KtvOrientationMode {
        val next = _state.value.vgaOrientationMode.next()
        setVgaOrientationMode(next)
        return next
    }

    fun updateVgaScreenProfile(profile: KtvVgaScreenProfile) {
        _state.update { current ->
            if (current.vgaScreenProfile == profile) current else current.copy(vgaScreenProfile = profile)
        }
    }

    fun updateDisplayStatus(
        status: KtvDisplayStatus,
        displayName: String?,
        resolution: KtvDisplayResolution?,
        limitationMessage: String?
    ) {
        _state.update { current ->
            current.copy(
                displayStatus = status,
                externalDisplayName = displayName,
                externalDisplayResolution = resolution,
                displayLimitationMessage = limitationMessage
            )
        }
    }

    fun setHdmiOutputEnabled(enabled: Boolean) {
        _state.update { current ->
            if (current.hdmiOutputEnabled == enabled) current else current.copy(hdmiOutputEnabled = enabled)
        }
    }

    private fun showOsdBanner(text: String, durationMs: Long = DEFAULT_OSD_DURATION_MS) {
        osdClearJob?.cancel()
        _state.update { it.copy(osdBannerText = text) }
        osdClearJob = managerScope.launch {
            delay(durationMs)
            _state.update { current ->
                if (current.osdBannerText == text) current.copy(osdBannerText = null) else current
            }
        }
    }

    private fun maybeStartErrorAutoSkipCountdown() {
        val current = _state.value
        if (!current.autoSkipOnError || current.upNextQueue.isEmpty()) return

        cancelErrorSkipCountdown()
        errorSkipJob = managerScope.launch {
            for (remaining in ERROR_AUTO_SKIP_SECONDS downTo 1) {
                _state.update { it.copy(errorCountdownSeconds = remaining) }
                delay(1000L)
            }
            _state.update { it.copy(errorCountdownSeconds = null) }
            advanceToNextTrack()
        }
    }

    private fun cancelErrorSkipCountdown() {
        errorSkipJob?.cancel()
        errorSkipJob = null
        if (_state.value.errorCountdownSeconds != null) {
            _state.update { it.copy(errorCountdownSeconds = null) }
        }
    }

    private fun advanceToNextTrack() {
        cancelErrorSkipCountdown()
        upNextRemindedEntryId = null
        val nextVideo = queueManager.popNextToCurrent()
        if (nextVideo != null) {
            startPlaybackInService(nextVideo)
        } else {
            boundService?.stopPlayback()
            videoBroadcaster?.clearFrames()
            _currentCues.value = emptyList()
            _state.update {
                it.copy(
                    currentVideo = null,
                    playerStatus = KtvPlayerStatus.IDLE,
                    currentPositionMs = 0L,
                    durationMs = 0L,
                    activeStreamResolverName = null,
                    usingFallbackResolver = false,
                    errorMessage = null,
                    errorCountdownSeconds = null
                )
            }
        }
    }

    private fun startPlaybackInService(video: KtvVideo) {
        cancelErrorSkipCountdown()
        pausedByBackground = false
        upNextRemindedEntryId = null

        // Reset key/tempo cleanly between singers when enabled (standard KTV console behavior).
        val currentState = _state.value
        if (currentState.resetPitchOnNextSong &&
            (currentState.pitchSemitones != 0 || currentState.playbackSpeed != 1.0f)
        ) {
            _state.update { it.copy(pitchSemitones = 0, playbackSpeed = 1.0f) }
            boundService?.setPlaybackSpeedAndPitch(1.0f, 0)
        }

        val service = boundService
        if (service != null) {
            service.playVideo(video)
            return
        }

        pendingVideoToPlay = video
        _state.update {
            it.copy(
                playerStatus = KtvPlayerStatus.LOADING,
                currentPositionMs = 0L,
                durationMs = (video.durationSeconds ?: 0L) * 1000L,
                errorMessage = null,
                errorCountdownSeconds = null
            )
        }
        ensureServiceStartedAndBound()
    }

    /**
     * Records a song into the chronological "Played" (已播) list once actual playback starts.
     * Deduplicated by [KtvVideo.queueEntryId] so pause/resume/seek never creates duplicate rows,
     * while replaying a song creates a new entry at the chronological tail.
     */
    private fun recordPlayedHistoryIfNeeded(video: KtvVideo) {
        if (!recordedPlayedEntryIds.add(video.queueEntryId)) return
        val currentHistory = _state.value.history
        val updated = (currentHistory + video).takeLast(MAX_HISTORY_SIZE)
        repository.saveHistory(updated)
        _state.update { it.copy(history = updated) }
    }

    private fun updateStoredMetadata(enriched: KtvVideo) {
        var historyChanged = false
        val updatedHistory = _state.value.history.map { item ->
            if (item.videoId == enriched.videoId && item != enriched) {
                historyChanged = true
                item.copy(
                    title = enriched.title.ifBlank { item.title },
                    uploaderName = enriched.uploaderName.ifBlank { item.uploaderName },
                    thumbnailUrl = enriched.thumbnailUrl ?: item.thumbnailUrl,
                    durationSeconds = enriched.durationSeconds ?: item.durationSeconds
                )
            } else {
                item
            }
        }
        var favoritesChanged = false
        val updatedFavorites = _state.value.favorites.map { item ->
            if (item.videoId == enriched.videoId && item != enriched) {
                favoritesChanged = true
                item.copy(
                    title = enriched.title.ifBlank { item.title },
                    uploaderName = enriched.uploaderName.ifBlank { item.uploaderName },
                    thumbnailUrl = enriched.thumbnailUrl ?: item.thumbnailUrl,
                    durationSeconds = enriched.durationSeconds ?: item.durationSeconds
                )
            } else {
                item
            }
        }
        if (historyChanged) repository.saveHistory(updatedHistory)
        if (favoritesChanged) repository.saveFavorites(updatedFavorites)
        if (historyChanged || favoritesChanged) {
            _state.update {
                it.copy(
                    history = if (historyChanged) updatedHistory else it.history,
                    favorites = if (favoritesChanged) updatedFavorites else it.favorites
                )
            }
        }
    }

    private fun ensureServiceStartedAndBound() {
        if (!initialized) return
        val intent = KtvPlaybackService.createIntent(this, appContext)
        try {
            platformCompat.startKtvService(appContext, intent)
        } catch (e: Exception) {
            Log.e(TAG, "Unable to start KtvPlaybackService", e)
        }

        if (boundService == null && !isBindingService) {
            isBindingService = true
            appContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }
}
