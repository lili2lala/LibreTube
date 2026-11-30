package free.rm.skytube.ktv.source

import free.rm.skytube.businessobjects.YouTube.POJOs.YouTubeVideo
import free.rm.skytube.ktv.model.KtvVideoItem
import org.schabi.newpipe.extractor.stream.SubtitlesStream

/**
 * Isolates upstream SkyTube/NewPipe data-structure mapping inside the ktv.source adapter layer.
 */
object SkyTubeVideoMapper {

    fun fromYouTubeVideo(video: YouTubeVideo): KtvVideoItem {
        return KtvVideoItem(
            videoId = video.id.orEmpty(),
            title = video.title.orEmpty(),
            thumbnailUrl = video.thumbnailUrl.orEmpty(),
            durationText = video.duration.orEmpty(),
            durationSeconds = video.durationInSeconds,
            channelName = video.safeChannelName,
            isLiveStream = video.isLiveStream
        )
    }

    @Suppress("DEPRECATION")
    fun toSubtitleTrack(stream: SubtitlesStream): KtvSubtitleTrack? {
        val format = stream.format ?: return null
        val url = stream.content
        if (url.isNullOrEmpty()) return null
        return KtvSubtitleTrack(
            url = url,
            mimeType = format.mimeType,
            language = stream.locale?.language
        )
    }
}
