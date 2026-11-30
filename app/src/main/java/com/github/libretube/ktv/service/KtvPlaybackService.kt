package com.github.libretube.ktv.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.PendingIntentCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import com.github.libretube.R
import com.github.libretube.extensions.updateParameters
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.helpers.PlayerHelper.loadPlaybackParams
import com.github.libretube.ktv.audio.KtvAudioChannelMode
import com.github.libretube.ktv.audio.KtvAudioChannelProcessor
import com.github.libretube.ktv.compat.KtvPlatformCompat
import com.github.libretube.ktv.compat.KtvPlatformCompatFactory
import com.github.libretube.ktv.manager.KtvPlaybackManager
import com.github.libretube.ktv.model.KtvPlayerStatus
import com.github.libretube.ktv.model.KtvVideo
import com.github.libretube.ktv.repo.KtvPlaybackRepository
import com.github.libretube.ktv.ui.KtvMainActivity
import com.github.libretube.util.DefaultTrackSelectorWithAudioQualitySupport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.pow

/**
 * Independent playback service that owns the single [ExoPlayer] engine for LibreTube KTV.
 *
 * Includes an inline [KtvAudioChannelProcessor] for zero-latency stereo/left/right/vocal-reduce
 * switching, live subtitle track toggling, replay/seek/mute/volume controls, and periodic
 * progress reporting — all strictly decoupled from [MainActivity] and [com.github.libretube.ktv.presentation.PlaybackPresentation].
 */
@OptIn(UnstableApi::class)
class KtvPlaybackService : Service() {

    interface PlaybackCallback {
        fun onPlayerStatusChanged(status: KtvPlayerStatus, errorMessage: String? = null)
        fun onVideoMetadataResolved(enrichedVideo: KtvVideo, resolverName: String, usedFallback: Boolean)
        fun onFallbackEngaged(video: KtvVideo, reason: String)
        fun onProgressChanged(positionMs: Long, durationMs: Long)
        fun onPlaybackEnded()
        fun onPlayerAvailable(player: ExoPlayer)
        fun onVideoSizeChanged(width: Int, height: Int, pixelWidthHeightRatio: Float)
        fun onCuesChanged(cues: List<Cue>)
    }

    inner class LocalBinder : Binder() {
        fun getService(): KtvPlaybackService = this@KtvPlaybackService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var platformCompat: KtvPlatformCompat
    private lateinit var repository: KtvPlaybackRepository

    private val audioChannelProcessor = KtvAudioChannelProcessor()
    private var trackSelector: DefaultTrackSelectorWithAudioQualitySupport? = null
    private var exoPlayer: ExoPlayer? = null
    private var loadJob: Job? = null
    private var progressJob: Job? = null
    private var activeVideo: KtvVideo? = null
    private var callback: PlaybackCallback? = null
    private var isForeground = false

    private var subtitlesEnabled: Boolean = true
    private var isMuted: Boolean = false
    private var volumeLevel: Float = 1.0f
    private var pitchSemitones: Int = 0
    private var playbackSpeed: Float = 1.0f
    private var currentResolvedWithFallback: Boolean = false
    private var runtimeFallbackAttemptedEntryId: String? = null
    private var backgroundPlaybackBlocked: Boolean = false
    private var pendingOutputSurface: Surface? = null

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = exoPlayer ?: return
            when (playbackState) {
                Player.STATE_IDLE -> {
                    stopProgressTicker()
                    if (activeVideo == null) {
                        callback?.onPlayerStatusChanged(KtvPlayerStatus.IDLE)
                        callback?.onProgressChanged(0L, 0L)
                    }
                }

                Player.STATE_BUFFERING -> {
                    callback?.onPlayerStatusChanged(KtvPlayerStatus.LOADING)
                }

                Player.STATE_READY -> {
                    val status = if (player.playWhenReady) {
                        KtvPlayerStatus.PLAYING
                    } else {
                        KtvPlayerStatus.PAUSED
                    }
                    callback?.onPlayerStatusChanged(status)
                    emitCurrentProgress()
                    startProgressTicker()
                    updateForegroundNotification()
                }

                Player.STATE_ENDED -> {
                    stopProgressTicker()
                    emitCurrentProgress()
                    callback?.onPlayerStatusChanged(KtvPlayerStatus.ENDED)
                    callback?.onPlaybackEnded()
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            val player = exoPlayer ?: return
            if (player.playbackState == Player.STATE_READY) {
                val status = if (playWhenReady) KtvPlayerStatus.PLAYING else KtvPlayerStatus.PAUSED
                callback?.onPlayerStatusChanged(status)
                updateForegroundNotification()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "KTV ExoPlayer playback error", error)
            stopProgressTicker()

            val current = activeVideo
            if (
                current != null &&
                !currentResolvedWithFallback &&
                repository.isNewPipeFallbackEnabled() &&
                runtimeFallbackAttemptedEntryId != current.queueEntryId
            ) {
                runtimeFallbackAttemptedEntryId = current.queueEntryId
                val reason = error.localizedMessage ?: error.errorCodeName
                Log.w(
                    TAG,
                    "Primary stream playback failed for videoId=${current.videoId} ($reason); " +
                        "retrying with NewPipeExtractor fallback."
                )
                callback?.onFallbackEngaged(current, reason)
                playVideo(current, forceFallback = true)
                return
            }

            val message = error.localizedMessage ?: getString(R.string.unknown_error)
            callback?.onPlayerStatusChanged(KtvPlayerStatus.ERROR, message)
            updateForegroundNotification()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                callback?.onVideoSizeChanged(
                    videoSize.width,
                    videoSize.height,
                    videoSize.pixelWidthHeightRatio
                )
            }
        }

        override fun onCues(cueGroup: CueGroup) {
            callback?.onCuesChanged(cueGroup.cues)
        }
    }

    override fun onCreate() {
        super.onCreate()
        platformCompat = KtvPlatformCompatFactory.create()
        repository = KtvPlaybackRepository(applicationContext, platformCompat)

        audioChannelProcessor.channelMode = repository.getAudioChannelMode()
        subtitlesEnabled = repository.isSubtitlesEnabled()

        platformCompat.ensureNotificationChannel(
            context = applicationContext,
            channelId = NOTIFICATION_CHANNEL_ID,
            name = getString(R.string.ktv_service_channel_name),
            description = getString(R.string.ktv_service_channel_desc)
        )

        ensurePlayerInitialized()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promoteToForeground()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        stopProgressTicker()
        loadJob?.cancel()
        exoPlayer?.removeListener(playerListener)
        exoPlayer?.release()
        exoPlayer = null
        trackSelector = null
        serviceScope.cancel()
        super.onDestroy()
    }

    fun setCallback(playbackCallback: PlaybackCallback?) {
        this.callback = playbackCallback
        exoPlayer?.let { playbackCallback?.onPlayerAvailable(it) }
    }

    fun setVideoOutputSurface(surface: Surface?) {
        pendingOutputSurface = surface
        exoPlayer?.setVideoSurface(surface)
    }

    fun getPlayer(): ExoPlayer = ensurePlayerInitialized()

    fun playVideo(video: KtvVideo, forceFallback: Boolean = false) {
        promoteToForeground()
        val player = ensurePlayerInitialized()
        activeVideo = video
        currentResolvedWithFallback = forceFallback
        if (!forceFallback) {
            runtimeFallbackAttemptedEntryId = null
        }

        stopProgressTicker()
        loadJob?.cancel()
        callback?.onProgressChanged(0L, (video.durationSeconds ?: 0L) * 1000L)
        callback?.onPlayerStatusChanged(KtvPlayerStatus.LOADING)
        updateForegroundNotification()

        loadJob = serviceScope.launch {
            val resolved = runCatching {
                repository.resolveStream(video, forceFallback = forceFallback)
            }.getOrElse { throwable ->
                Log.e(TAG, "Failed to resolve KTV video stream for ${video.videoId}", throwable)
                val message = throwable.localizedMessage ?: getString(R.string.unknown_error)
                callback?.onPlayerStatusChanged(KtvPlayerStatus.ERROR, message)
                updateForegroundNotification()
                return@launch
            }

            // Ensure this request wasn't superseded by a newer skip/play command.
            if (activeVideo?.queueEntryId != video.queueEntryId) return@launch

            activeVideo = resolved.video
            currentResolvedWithFallback = resolved.usedFallback
            if (resolved.usedFallback && !forceFallback) {
                callback?.onFallbackEngaged(resolved.video, resolved.resolverName)
            }
            callback?.onVideoMetadataResolved(
                enrichedVideo = resolved.video,
                resolverName = resolved.resolverName,
                usedFallback = resolved.usedFallback
            )

            withContext(Dispatchers.Main.immediate) {
                applyTrackAndAudioSettings(player)
                player.stop()
                player.clearMediaItems()
                player.setMediaSource(resolved.mediaSource)
                player.playWhenReady = !backgroundPlaybackBlocked
                player.prepare()
                updateForegroundNotification()
            }
        }
    }

    fun retryCurrent() {
        val current = activeVideo ?: return
        playVideo(current, forceFallback = false)
    }

    fun retryCurrentWithFallback() {
        val current = activeVideo ?: return
        runtimeFallbackAttemptedEntryId = current.queueEntryId
        callback?.onFallbackEngaged(current, "Manual fallback")
        playVideo(current, forceFallback = true)
    }

    fun replayCurrent() {
        val player = exoPlayer ?: return
        if (activeVideo == null) return
        if (player.playbackState == Player.STATE_IDLE) {
            retryCurrent()
            return
        }
        player.seekTo(0L)
        player.playWhenReady = true
        emitCurrentProgress()
    }

    fun seekTo(positionMs: Long) {
        val player = exoPlayer ?: return
        if (activeVideo == null) return
        val duration = player.duration.takeIf { it > 0L && it != C.TIME_UNSET }
        val clamped = if (duration != null) positionMs.coerceIn(0L, duration) else positionMs.coerceAtLeast(0L)
        player.seekTo(clamped)
        emitCurrentProgress()
    }

    fun setAudioChannelMode(mode: KtvAudioChannelMode) {
        audioChannelProcessor.channelMode = mode
    }

    fun setSubtitlesEnabled(enabled: Boolean) {
        subtitlesEnabled = enabled
        trackSelector?.updateParameters {
            setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
        }
    }

    fun setMuted(muted: Boolean) {
        isMuted = muted
        exoPlayer?.volume = if (muted) 0f else volumeLevel
    }

    fun setVolume(volume: Float) {
        volumeLevel = volume.coerceIn(0f, 1f)
        if (!isMuted) {
            exoPlayer?.volume = volumeLevel
        }
    }

    fun setPlaybackSpeedAndPitch(speed: Float, semitones: Int) {
        playbackSpeed = speed.coerceIn(0.5f, 2.0f)
        pitchSemitones = semitones.coerceIn(-6, 6)
        exoPlayer?.let { applyPlaybackParameters(it) }
    }

    fun togglePlayPause() {
        val player = exoPlayer ?: return
        if (activeVideo == null) return
        backgroundPlaybackBlocked = false
        player.playWhenReady = !player.playWhenReady
    }

    fun pausePlayback() {
        exoPlayer?.playWhenReady = false
    }

    fun resumePlayback() {
        val player = exoPlayer ?: return
        if (activeVideo != null) {
            backgroundPlaybackBlocked = false
            player.playWhenReady = true
        }
    }

    fun pauseForBackground() {
        backgroundPlaybackBlocked = true
        exoPlayer?.playWhenReady = false
    }

    fun resumeFromBackground(shouldResume: Boolean) {
        backgroundPlaybackBlocked = false
        if (shouldResume && activeVideo != null) {
            exoPlayer?.playWhenReady = true
        }
    }

    fun stopPlayback() {
        stopProgressTicker()
        loadJob?.cancel()
        activeVideo = null
        currentResolvedWithFallback = false
        runtimeFallbackAttemptedEntryId = null
        backgroundPlaybackBlocked = false
        exoPlayer?.apply {
            playWhenReady = false
            stop()
            clearMediaItems()
        }
        callback?.onProgressChanged(0L, 0L)
        callback?.onPlayerStatusChanged(KtvPlayerStatus.IDLE)
        updateForegroundNotification()
    }

    private fun startProgressTicker() {
        if (progressJob?.isActive == true) return
        progressJob = serviceScope.launch {
            while (isActive) {
                emitCurrentProgress()
                delay(PROGRESS_POLL_INTERVAL_MS)
            }
        }
    }

    private fun stopProgressTicker() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun emitCurrentProgress() {
        val player = exoPlayer ?: return
        val position = player.currentPosition.coerceAtLeast(0L)
        val rawDuration = player.duration
        val duration = if (rawDuration != C.TIME_UNSET && rawDuration > 0L) {
            rawDuration
        } else {
            (activeVideo?.durationSeconds ?: 0L) * 1000L
        }
        callback?.onProgressChanged(position, duration)
    }

    private fun ensurePlayerInitialized(): ExoPlayer {
        exoPlayer?.let { return it }

        val selector = DefaultTrackSelectorWithAudioQualitySupport(applicationContext)
        trackSelector = selector

        val dataSourceFactory = DefaultDataSource.Factory(applicationContext)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val renderersFactory = object : DefaultRenderersFactory(applicationContext) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(audioChannelProcessor))
                    .setEnableFloatOutput(false) // Keep 16-bit PCM so KtvAudioChannelProcessor is always engaged.
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
            }

            override fun buildTextRenderers(
                context: Context,
                output: TextOutput,
                outputLooper: Looper,
                extensionRendererMode: Int,
                out: ArrayList<Renderer>
            ) {
                super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out)
                @Suppress("DEPRECATION")
                (out.lastOrNull() as? TextRenderer)?.experimentalSetLegacyDecodingEnabled(true)
            }
        }

        val created = ExoPlayer.Builder(applicationContext)
            .setUsePlatformDiagnostics(false)
            .setRenderersFactory(renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setTrackSelector(selector)
            .setHandleAudioBecomingNoisy(true)
            .setLoadControl(PlayerHelper.getLoadControl())
            .setAudioAttributes(audioAttributes, true)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                addListener(playerListener)
            }

        applyTrackAndAudioSettings(created)
        pendingOutputSurface?.let { created.setVideoSurface(it) }
        exoPlayer = created
        callback?.onPlayerAvailable(created)
        return created
    }

    private fun applyTrackAndAudioSettings(player: ExoPlayer) {
        player.volume = if (isMuted) 0f else volumeLevel
        applyPlaybackParameters(player)
        trackSelector?.updateParameters {
            setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesEnabled)
        }
    }

    private fun applyPlaybackParameters(player: ExoPlayer) {
        val pitchFactor = 2.0.pow(pitchSemitones / 12.0).toFloat()
        player.playbackParameters = PlaybackParameters(playbackSpeed, pitchFactor)
    }

    private fun promoteToForeground() {
        val notification = buildNotification()
        platformCompat.startForegroundPlayback(this, NOTIFICATION_ID, notification)
        isForeground = true
    }

    private fun updateForegroundNotification() {
        if (!isForeground) return
        val notification = buildNotification()
        platformCompat.startForegroundPlayback(this, NOTIFICATION_ID, notification)
    }

    private fun buildNotification(): Notification {
        val launchIntent = Intent(this, KtvMainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntentCompat.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT,
            false
        )

        val contentText = activeVideo?.title
            ?: getString(R.string.ktv_service_notification_idle)

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_lockscreen)
            .setContentTitle(getString(R.string.ktv_service_notification_title))
            .setContentText(contentText)
            .setContentIntent(contentIntent)
            .setOngoing(activeVideo != null)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()
    }

    companion object {
        private const val TAG = "KtvPlaybackService"
        private const val NOTIFICATION_CHANNEL_ID = "ktv_hdmi_playback_channel"
        private const val NOTIFICATION_ID = 4102
        private const val PROGRESS_POLL_INTERVAL_MS = 500L

        fun createIntent(manager: KtvPlaybackManager, context: Context): Intent {
            return Intent(context, KtvPlaybackService::class.java)
        }
    }
}
