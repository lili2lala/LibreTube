package free.rm.skytube.ktv.playback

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
import free.rm.skytube.ktv.source.KtvResolvedStream
import free.rm.skytube.ktv.source.KtvSubtitleTrack

/**
 * Independent KTV ExoPlayer MediaSource assembler consuming [KtvResolvedStream].
 * Keeps upstream DatasourceBuilder untouched and eliminates all NewPipeExtractor imports from PlaybackManager.
 */
class KtvMediaSourceFactory(
    context: Context,
    private val player: ExoPlayer
) {
    private val dataSourceFactory =
        DefaultDataSourceFactory(context.applicationContext, "ST. Agent", DefaultBandwidthMeter())
    private val singleSampleSourceFactory = SingleSampleMediaSource.Factory(dataSourceFactory)
    private val extMediaSourceFactory = ExtractorMediaSource.Factory(dataSourceFactory)
        .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(MINIMUM_LOADABLE_RETRY_COUNT))

    fun prepare(resolvedStream: KtvResolvedStream) {
        val sources = ArrayList<MediaSource>()
        sources.add(extMediaSourceFactory.createMediaSource(resolvedStream.videoUri))
        if (resolvedStream.audioUri != null) {
            sources.add(extMediaSourceFactory.createMediaSource(resolvedStream.audioUri))
        }
        for (subtitle in resolvedStream.subtitles) {
            sources.add(createSubtitleSource(subtitle))
        }

        if (sources.size == 1) {
            player.prepare(sources[0])
        } else {
            player.prepare(MergingMediaSource(*sources.toTypedArray()))
        }
    }

    private fun createSubtitleSource(track: KtvSubtitleTrack): MediaSource {
        val exoFormat = Format.createTextSampleFormat(
            null,
            track.mimeType,
            C.SELECTION_FLAG_AUTOSELECT,
            track.language
        )
        return singleSampleSourceFactory.createMediaSource(
            Uri.parse(track.url),
            exoFormat,
            C.TIME_UNSET
        )
    }

    companion object {
        private const val MINIMUM_LOADABLE_RETRY_COUNT = 10
    }
}
