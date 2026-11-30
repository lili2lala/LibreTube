/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2018 Ramon Mifsud), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.POJOs

import free.rm.skytube.R
import free.rm.skytube.app.SkyTubeApp
import free.rm.skytube.businessobjects.YouTube.newpipe.NewPipeUtils
import free.rm.skytube.businessobjects.YouTube.newpipe.VideoId
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.Serializable
import java.time.Instant

/**
 * Represents a YouTube video item used for KTV search, queuing, and playback.
 */
class YouTubeVideo(
    id: String?,
    title: String?,
    description: String?,
    durationInSeconds: Long,
    var channel: YouTubeChannel?,
    viewCount: Long,
    publishDate: Instant?,
    publishDateExact: Boolean,
    thumbnailUrl: String?
) : CardData(), Serializable {

    var duration: String? = null
        private set

    var durationInSeconds: Int = -1
        set(value) {
            field = value
            if (value < 0) {
                isLiveStream = true
                duration = SkyTubeApp.getStr(R.string.LIVE)
            } else {
                isLiveStream = false
                duration = VideoDuration.toHumanReadableString(value)
            }
        }

    var viewsCountInt: Long? = null
        private set

    var thumbnailMaxResUrl: String? = null
        private set

    var isLiveStream: Boolean = false
        private set

    init {
        this.id = id
        this.title = title
        this.description = description
        this.durationInSeconds = durationInSeconds.toInt()
        if (viewCount >= 0) {
            this.viewsCountInt = viewCount
        }
        if (publishDate != null) {
            this.publishTimestamp = publishDate.toEpochMilli()
        }
        this.publishTimestampExact = publishDateExact
        this.thumbnailMaxResUrl = thumbnailUrl
        this.thumbnailUrl = thumbnailUrl
    }

    val videoId: VideoId
        get() = VideoId(id.orEmpty(), videoUrl, null)

    val safeChannelName: String
        get() = channel?.title.orEmpty()

    val videoUrl: String
        get() = "https://youtu.be/$id"

    fun updateFromStreamInfo(streamInfo: StreamInfo?) {
        if (streamInfo == null) return
        if (streamInfo.viewCount >= 0) {
            viewsCountInt = streamInfo.viewCount
        }
        if (streamInfo.description != null) {
            description = NewPipeUtils.filterHtml(streamInfo.description)
        }
        if (streamInfo.duration > 0 && durationInSeconds <= 0) {
            durationInSeconds = streamInfo.duration.toInt()
        }
    }
}
