/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2018 Ramon Mifsud), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.POJOs

import free.rm.skytube.businessobjects.YouTube.newpipe.ChannelId
import java.io.Serializable

/**
 * Lightweight uploader/channel metadata attached to a YouTube video.
 */
class YouTubeChannel() : CardData(), Serializable {

    constructor(id: String?, title: String?) : this() {
        this.id = id
        this.title = title
    }

    val channelId: ChannelId?
        get() = id?.let { ChannelId(it) }

    val channelUrl: String
        get() = channelId?.toURL().orEmpty()
}
