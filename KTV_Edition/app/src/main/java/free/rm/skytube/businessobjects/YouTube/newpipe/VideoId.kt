/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2019 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.newpipe

import org.schabi.newpipe.extractor.StreamingService

class VideoId(
    id: String,
    canonicalUrl: String,
    val timestamp: Int?
) : ContentId(id, canonicalUrl, StreamingService.LinkType.STREAM) {

    override fun toString(): String {
        return "VideoId{id='$id', canonicalUrl='$canonicalUrl', timestamp=$timestamp}"
    }

    companion object {
        @JvmStatic
        fun create(id: String): VideoId = VideoId(id, "https://youtu.be/$id", null)
    }
}
