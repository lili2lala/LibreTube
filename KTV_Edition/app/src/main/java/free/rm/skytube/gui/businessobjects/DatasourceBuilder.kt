/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2020 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.gui.businessobjects

import android.content.Context
import android.net.Uri
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.Format
import com.google.android.exoplayer2.source.ExtractorMediaSource
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.source.MergingMediaSource
import com.google.android.exoplayer2.source.SingleSampleMediaSource
import com.google.android.exoplayer2.upstream.DefaultBandwidthMeter
import com.google.android.exoplayer2.upstream.DefaultDataSourceFactory
import com.google.android.exoplayer2.upstream.DefaultLoadErrorHandlingPolicy
import free.rm.skytube.businessobjects.Logger
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.SubtitlesStream

/**
 * Builds ExoPlayer MediaSource pipelines (progressive or merged video+audio+subtitles)
 * compatible with ExoPlayer r2.9.6 on Android 5–9 ARMv7 boxes.
 */
class DatasourceBuilder(
    context: Context,
    private val player: ExoPlayer
) {
    private val dataSourceFactory = DefaultDataSourceFactory(context, "ST. Agent", DefaultBandwidthMeter())
    private val singleSampleSourceFactory = SingleSampleMediaSource.Factory(dataSourceFactory)
    private val extMediaSourceFactory = ExtractorMediaSource.Factory(dataSourceFactory)
        .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(MINIMUM_LOADABLE_RETRY_COUNT))

    fun play(videoUri: Uri, audioUri: Uri?) {
        preparePlayer(createSources(videoUri, audioUri, null))
    }

    fun play(videoUri: Uri, audioUri: Uri?, streamInfo: StreamInfo?) {
        val subtitleSources = streamInfo?.subtitles?.mapNotNull { convert(it) }
        val sources = createSources(videoUri, audioUri, subtitleSources)
        preparePlayer(sources)
    }

    @Suppress("DEPRECATION")
    private fun convert(subtitlesStream: SubtitlesStream): MediaSource? {
        val format = subtitlesStream.format ?: return null
        val url = subtitlesStream.content
        if (url.isNullOrEmpty()) return null
        val language = subtitlesStream.locale?.language
        Logger.i(this, "convert %s -> %s %s", url, format, language)
        val exoFormat = Format.createTextSampleFormat(
            null,
            format.mimeType,
            C.SELECTION_FLAG_AUTOSELECT,
            language
        )
        return singleSampleSourceFactory.createMediaSource(
            Uri.parse(url),
            exoFormat,
            C.TIME_UNSET
        )
    }

    private fun createSources(
        videoUri: Uri,
        audioUri: Uri?,
        subtitles: List<MediaSource>?
    ): List<MediaSource> {
        Logger.i(this, "Create datasources for video=%s audio=%s subtitles=%s", videoUri, audioUri, subtitles?.size ?: 0)
        val sources = ArrayList<MediaSource>()
        sources.add(createSource(videoUri))
        if (audioUri != null) {
            sources.add(createSource(audioUri))
        }
        if (!subtitles.isNullOrEmpty()) {
            sources.addAll(subtitles)
        }
        return sources
    }

    private fun createSource(uri: Uri): ExtractorMediaSource =
        extMediaSourceFactory.createMediaSource(uri)

    private fun preparePlayer(sources: List<MediaSource>) {
        Logger.i(this, "Prepare player with sources: %s", sources.size)
        if (sources.isEmpty()) return
        if (sources.size == 1) {
            player.prepare(sources[0])
        } else {
            val merged = MergingMediaSource(*sources.toTypedArray())
            player.prepare(merged)
        }
    }

    companion object {
        private const val MINIMUM_LOADABLE_RETRY_COUNT = 10
    }
}
