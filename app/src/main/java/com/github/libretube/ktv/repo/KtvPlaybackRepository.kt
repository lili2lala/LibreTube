package com.github.libretube.ktv.repo

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import com.github.libretube.api.JsonHelper
import com.github.libretube.api.obj.Streams
import com.github.libretube.extensions.setMetadata
import com.github.libretube.helpers.DashHelper
import com.github.libretube.helpers.PlayerHelper
import com.github.libretube.ktv.audio.KtvAudioChannelMode
import com.github.libretube.ktv.compat.KtvPlatformCompat
import com.github.libretube.ktv.model.KtvBackupBundle
import com.github.libretube.ktv.model.KtvHdmiResizeMode
import com.github.libretube.ktv.model.KtvOrientationMode
import com.github.libretube.ktv.model.KtvSongbook
import com.github.libretube.ktv.model.KtvVideo
import com.github.libretube.ktv.resolver.KtvStreamResolverChain
import com.github.libretube.ktv.resolver.LibreTubePrimaryStreamResolver
import com.github.libretube.ktv.resolver.NewPipeFallbackStreamResolver
import com.github.libretube.util.YoutubeHlsPlaylistParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

/**
 * Reuses LibreTube's existing [MediaServiceRepository] / [DashHelper] / [YoutubeHlsPlaylistParser]
 * stream extraction pipeline, backed by [NewPipeFallbackStreamResolver] as a resilient fallback,
 * and handles local persistence for the KTV queue and settings.
 */
class KtvPlaybackRepository(
    private val appContext: Context,
    private val platformCompat: KtvPlatformCompat,
    private val streamResolverChain: KtvStreamResolverChain = KtvStreamResolverChain(
        primaryResolver = LibreTubePrimaryStreamResolver(),
        fallbackResolvers = listOf(NewPipeFallbackStreamResolver())
    )
) {
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    data class ResolvedKtvStream(
        val video: KtvVideo,
        val streams: Streams,
        val mediaSource: MediaSource,
        val resolverName: String,
        val usedFallback: Boolean
    )

    fun loadUpNextQueue(): List<KtvVideo> {
        val raw = prefs.getString(KEY_UP_NEXT_QUEUE, null) ?: return emptyList()
        return runCatching {
            JsonHelper.json.decodeFromString<List<KtvVideo>>(raw)
        }.onFailure {
            Log.w(TAG, "Failed to deserialize persisted KTV queue", it)
        }.getOrDefault(emptyList())
    }

    fun saveUpNextQueue(queue: List<KtvVideo>) {
        runCatching {
            val encoded = JsonHelper.json.encodeToString(queue)
            prefs.edit().putString(KEY_UP_NEXT_QUEUE, encoded).apply()
        }.onFailure {
            Log.w(TAG, "Failed to persist KTV queue", it)
        }
    }

    fun isPreventDuplicatesEnabled(): Boolean =
        prefs.getBoolean(KEY_PREVENT_DUPLICATES, false)

    fun setPreventDuplicatesEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PREVENT_DUPLICATES, enabled).apply()
    }

    fun isKtvModeEnabled(): Boolean =
        prefs.getBoolean(KEY_KTV_MODE_ENABLED, true)

    fun setKtvModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_KTV_MODE_ENABLED, enabled).apply()
    }

    fun getVgaOrientationMode(): KtvOrientationMode {
        return KtvOrientationMode.fromStoredName(
            prefs.getString(KEY_VGA_ORIENTATION_MODE, KtvOrientationMode.AUTO.name)
        )
    }

    fun setVgaOrientationMode(mode: KtvOrientationMode) {
        prefs.edit().putString(KEY_VGA_ORIENTATION_MODE, mode.name).apply()
    }

    fun getAudioChannelMode(): KtvAudioChannelMode {
        return KtvAudioChannelMode.fromStoredName(
            prefs.getString(KEY_AUDIO_CHANNEL_MODE, KtvAudioChannelMode.STEREO.name)
        )
    }

    fun setAudioChannelMode(mode: KtvAudioChannelMode) {
        prefs.edit().putString(KEY_AUDIO_CHANNEL_MODE, mode.name).apply()
    }

    fun getHdmiResizeMode(): KtvHdmiResizeMode {
        return KtvHdmiResizeMode.fromStoredName(
            prefs.getString(KEY_HDMI_RESIZE_MODE, KtvHdmiResizeMode.FIT.name)
        )
    }

    fun setHdmiResizeMode(mode: KtvHdmiResizeMode) {
        prefs.edit().putString(KEY_HDMI_RESIZE_MODE, mode.name).apply()
    }

    fun isSubtitlesEnabled(): Boolean =
        prefs.getBoolean(KEY_SUBTITLES_ENABLED, true)

    fun setSubtitlesEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SUBTITLES_ENABLED, enabled).apply()
    }

    fun isAutoSkipOnErrorEnabled(): Boolean =
        prefs.getBoolean(KEY_AUTO_SKIP_ON_ERROR, true)

    fun setAutoSkipOnErrorEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SKIP_ON_ERROR, enabled).apply()
    }

    fun isResetPitchOnNextSongEnabled(): Boolean =
        prefs.getBoolean(KEY_RESET_PITCH_ON_NEXT, true)

    fun setResetPitchOnNextSongEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_RESET_PITCH_ON_NEXT, enabled).apply()
    }

    fun loadFavorites(): List<KtvVideo> {
        val raw = prefs.getString(KEY_FAVORITES, null) ?: return emptyList()
        return runCatching {
            JsonHelper.json.decodeFromString<List<KtvVideo>>(raw)
        }.onFailure {
            Log.w(TAG, "Failed to deserialize persisted KTV favorites", it)
        }.getOrDefault(emptyList())
    }

    fun saveFavorites(favorites: List<KtvVideo>) {
        runCatching {
            val encoded = JsonHelper.json.encodeToString(favorites)
            prefs.edit().putString(KEY_FAVORITES, encoded).apply()
        }.onFailure {
            Log.w(TAG, "Failed to persist KTV favorites", it)
        }
    }

    fun loadHistory(): List<KtvVideo> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            JsonHelper.json.decodeFromString<List<KtvVideo>>(raw)
        }.onFailure {
            Log.w(TAG, "Failed to deserialize persisted KTV history", it)
        }.getOrDefault(emptyList())
    }

    fun saveHistory(history: List<KtvVideo>) {
        runCatching {
            val encoded = JsonHelper.json.encodeToString(history)
            prefs.edit().putString(KEY_HISTORY, encoded).apply()
        }.onFailure {
            Log.w(TAG, "Failed to persist KTV history", it)
        }
    }

    fun isHdmiUpNextOverlayEnabled(): Boolean =
        prefs.getBoolean(KEY_HDMI_UP_NEXT_OVERLAY, true)

    fun setHdmiUpNextOverlayEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HDMI_UP_NEXT_OVERLAY, enabled).apply()
    }

    fun isNewPipeFallbackEnabled(): Boolean =
        prefs.getBoolean(KEY_NEWPIPE_FALLBACK_ENABLED, true)

    fun setNewPipeFallbackEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NEWPIPE_FALLBACK_ENABLED, enabled).apply()
    }

    fun isBackgroundAudioEnabled(): Boolean =
        prefs.getBoolean(KEY_BACKGROUND_AUDIO_ENABLED, true)

    fun setBackgroundAudioEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BACKGROUND_AUDIO_ENABLED, enabled).apply()
    }

    fun loadSongbooks(): List<KtvSongbook> {
        val raw = prefs.getString(KEY_SONGBOOKS, null) ?: return emptyList()
        return runCatching {
            JsonHelper.json.decodeFromString<List<KtvSongbook>>(raw)
        }.onFailure {
            Log.w(TAG, "Failed to deserialize persisted KTV songbooks", it)
        }.getOrDefault(emptyList())
    }

    fun saveSongbooks(songbooks: List<KtvSongbook>) {
        runCatching {
            val encoded = JsonHelper.json.encodeToString(songbooks)
            prefs.edit().putString(KEY_SONGBOOKS, encoded).apply()
        }.onFailure {
            Log.w(TAG, "Failed to persist KTV songbooks", it)
        }
    }

    fun encodeBackupBundle(bundle: KtvBackupBundle): String {
        return JsonHelper.json.encodeToString(bundle)
    }

    fun decodeBackupBundle(rawJson: String): KtvBackupBundle? {
        return runCatching {
            JsonHelper.json.decodeFromString<KtvBackupBundle>(rawJson)
        }.onFailure {
            Log.w(TAG, "Failed to decode KTV backup JSON", it)
        }.getOrNull()
    }

    /**
     * Resolves video metadata and playable Media3 [MediaSource] through [streamResolverChain].
     *
     * When [forceFallback] is true (e.g. after a runtime ExoPlayer error on the primary stream),
     * resolves directly via [NewPipeFallbackStreamResolver] and prefers direct muxed progressive
     * or HLS streams before falling back to synthesized DASH.
     */
    @OptIn(UnstableApi::class)
    suspend fun resolveStream(
        video: KtvVideo,
        forceFallback: Boolean = false
    ): ResolvedKtvStream = withContext(Dispatchers.IO) {
        val resolved = streamResolverChain.resolve(
            video = video,
            allowFallback = isNewPipeFallbackEnabled(),
            forceFallback = forceFallback
        )
        val mediaSource = buildMediaSource(
            videoId = resolved.video.videoId,
            streams = resolved.streams,
            preferDirectStream = forceFallback || resolved.isFallback
        )
        ResolvedKtvStream(
            video = resolved.video,
            streams = resolved.streams,
            mediaSource = mediaSource,
            resolverName = resolved.resolverName,
            usedFallback = resolved.isFallback
        )
    }

    @OptIn(UnstableApi::class)
    private fun buildMediaSource(
        videoId: String,
        streams: Streams,
        preferDirectStream: Boolean
    ): MediaSource {
        val dataSourceFactory = DefaultDataSource.Factory(appContext)
        val subtitleConfigs = streams.subtitles.mapNotNull { subtitle ->
            val url = subtitle.url ?: return@mapNotNull null
            MediaItem.SubtitleConfiguration.Builder(url.toUri())
                .setRoleFlags(PlayerHelper.getSubtitleRoleFlags(subtitle))
                .setLanguage(subtitle.code)
                .setMimeType(subtitle.mimeType)
                .build()
        }

        fun createMediaItem(uri: Uri, mimeType: String?): MediaItem {
            return MediaItem.Builder()
                .setUri(uri)
                .apply {
                    if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                }
                .setSubtitleConfigurations(subtitleConfigs)
                .setMetadata(streams, videoId)
                .build()
        }

        val usableVideoStreams = streams.videoStreams.filter { stream ->
            val streamUrl = stream.url
            !streamUrl.isNullOrBlank() && !streamUrl.startsWith("sabr://")
        }
        val usableAudioStreams = streams.audioStreams.filter { stream ->
            val streamUrl = stream.url
            !streamUrl.isNullOrBlank() && !streamUrl.startsWith("sabr://")
        }

        // Only streams with valid byte-range segment indices and codecs can be assembled by DashHelper.
        val dashVideoStreams = usableVideoStreams.filter { stream ->
            stream.videoOnly == true &&
                (stream.indexEnd ?: 0) > 0 &&
                !stream.mimeType.isNullOrBlank() &&
                !stream.codec.isNullOrBlank()
        }
        val dashAudioStreams = usableAudioStreams.filter { stream ->
            (stream.indexEnd ?: 0) > 0 &&
                !stream.mimeType.isNullOrBlank() &&
                !stream.codec.isNullOrBlank()
        }

        // Direct muxed video+audio stream (highest compatible resolution first).
        val bestProgressiveStream = usableVideoStreams
            .filter { it.videoOnly != true }
            .sortedWith(
                compareByDescending<com.github.libretube.api.obj.PipedStream> {
                    it.mimeType.orEmpty().contains("mp4", ignoreCase = true)
                }
                    .thenByDescending { (it.height ?: 0).coerceAtMost(1080) }
                    .thenByDescending { it.bitrate ?: 0 }
            )
            .firstOrNull()

        fun buildSynthesizedDashSource(): MediaSource? {
            if (streams.isLive || dashVideoStreams.isEmpty()) return null
            return runCatching {
                val dashUri = createCompatDashUri(
                    streams.copy(
                        videoStreams = dashVideoStreams,
                        audioStreams = dashAudioStreams
                    )
                )
                val mediaItem = createMediaItem(dashUri, MimeTypes.APPLICATION_MPD)
                DefaultMediaSourceFactory(dataSourceFactory).createMediaSource(mediaItem)
            }.onFailure {
                Log.w(TAG, "DashHelper manifest assembly failed for videoId=$videoId", it)
            }.getOrNull()
        }

        fun buildHlsSource(): MediaSource? {
            val hlsUrl = streams.hls?.takeIf { it.isNotBlank() } ?: return null
            val hlsFactory = HlsMediaSource.Factory(dataSourceFactory)
                .setPlaylistParserFactory(YoutubeHlsPlaylistParser.Factory())
            val mediaItem = createMediaItem(hlsUrl.toUri(), MimeTypes.APPLICATION_M3U8)
            return hlsFactory.createMediaSource(mediaItem)
        }

        fun buildDirectDashSource(): MediaSource? {
            val dashUrl = streams.dash?.takeIf { it.isNotBlank() } ?: return null
            val mediaItem = createMediaItem(dashUrl.toUri(), MimeTypes.APPLICATION_MPD)
            return DefaultMediaSourceFactory(dataSourceFactory).createMediaSource(mediaItem)
        }

        fun buildProgressiveSource(): MediaSource? {
            val stream = bestProgressiveStream ?: return null
            val url = stream.url?.takeIf { it.isNotBlank() } ?: return null
            val mediaItem = createMediaItem(url.toUri(), stream.mimeType)
            return DefaultMediaSourceFactory(dataSourceFactory).createMediaSource(mediaItem)
        }

        fun buildAudioOnlySource(): MediaSource? {
            val stream = usableAudioStreams.firstOrNull() ?: return null
            val url = stream.url?.takeIf { it.isNotBlank() } ?: return null
            val mediaItem = createMediaItem(url.toUri(), stream.mimeType)
            return DefaultMediaSourceFactory(dataSourceFactory).createMediaSource(mediaItem)
        }

        if (preferDirectStream) {
            // Fallback priority: Direct muxed progressive -> HLS -> Direct DASH -> Synthesized DASH -> Audio
            buildProgressiveSource()?.let { return it }
            buildHlsSource()?.let { return it }
            buildDirectDashSource()?.let { return it }
            buildSynthesizedDashSource()?.let { return it }
            buildAudioOnlySource()?.let { return it }
        } else {
            // Primary priority (matching LibreTube OnlinePlayerService): Synthesized DASH -> HLS -> Direct DASH -> Progressive -> Audio
            buildSynthesizedDashSource()?.let { return it }
            buildHlsSource()?.let { return it }
            buildDirectDashSource()?.let { return it }
            buildProgressiveSource()?.let { return it }
            buildAudioOnlySource()?.let { return it }
        }

        throw IllegalStateException("No playable stream found for videoId=$videoId")
    }

    private fun createCompatDashUri(streams: Streams): Uri {
        val manifest = DashHelper.createManifest(
            streams,
            platformCompat.supportsHdr(appContext)
        )
        val encoded = Base64.encodeToString(manifest.toByteArray(), Base64.DEFAULT)
        return "data:application/dash+xml;charset=utf-8;base64,$encoded".toUri()
    }

    companion object {
        private const val TAG = "KtvPlaybackRepository"
        private const val PREFS_NAME = "libretube_ktv_prefs"
        private const val KEY_UP_NEXT_QUEUE = "ktv_up_next_queue_json"
        private const val KEY_PREVENT_DUPLICATES = "ktv_prevent_duplicates"
        private const val KEY_KTV_MODE_ENABLED = "ktv_mode_enabled"
        private const val KEY_VGA_ORIENTATION_MODE = "ktv_vga_orientation_mode"
        private const val KEY_AUDIO_CHANNEL_MODE = "ktv_audio_channel_mode"
        private const val KEY_HDMI_RESIZE_MODE = "ktv_hdmi_resize_mode"
        private const val KEY_SUBTITLES_ENABLED = "ktv_subtitles_enabled"
        private const val KEY_AUTO_SKIP_ON_ERROR = "ktv_auto_skip_on_error"
        private const val KEY_RESET_PITCH_ON_NEXT = "ktv_reset_pitch_on_next"
        private const val KEY_FAVORITES = "ktv_favorites_json"
        private const val KEY_HISTORY = "ktv_history_json"
        private const val KEY_SONGBOOKS = "ktv_songbooks_json"
        private const val KEY_HDMI_UP_NEXT_OVERLAY = "ktv_hdmi_up_next_overlay"
        private const val KEY_NEWPIPE_FALLBACK_ENABLED = "ktv_newpipe_fallback_enabled"
        private const val KEY_BACKGROUND_AUDIO_ENABLED = "ktv_background_audio_enabled"
    }
}
