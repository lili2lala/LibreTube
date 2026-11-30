/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2020 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.newpipe

import org.schabi.newpipe.extractor.StreamingService.LinkType

open class ContentId(
    val id: String,
    val canonicalUrl: String,
    val type: LinkType
) {
    init {
        require(type != LinkType.NONE) {
            "LinkType.NONE for id=$id, url=$canonicalUrl"
        }
    }

    fun isSameContent(contentId: ContentId): Boolean {
        return id == contentId.id && type == contentId.type
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || javaClass != other.javaClass) return false
        other as ContentId
        return id == other.id && canonicalUrl == other.canonicalUrl && type == other.type
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + canonicalUrl.hashCode()
        result = 31 * result + type.hashCode()
        return result
    }

    override fun toString(): String {
        return "ContentId{id='$id', canonicalUrl='$canonicalUrl', type=$type}"
    }
}
