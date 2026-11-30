/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2023 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.newpipe

import free.rm.skytube.app.Utils

class ChannelId(rawInput: String) {
    val rawId: String = Utils.removeChannelIdPrefix(rawInput)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || javaClass != other.javaClass) return false
        other as ChannelId
        return rawId == other.rawId
    }

    override fun hashCode(): Int = rawId.hashCode()

    override fun toString(): String = "ChannelId{'$rawId'}"

    fun toURL(): String = "https://www.youtube.com/channel/$rawId"
}
