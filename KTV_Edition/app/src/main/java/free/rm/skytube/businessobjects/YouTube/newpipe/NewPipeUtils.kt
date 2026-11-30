/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2021 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.newpipe

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.safety.Safelist
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.stream.Description

object NewPipeUtils {

    @JvmStatic
    fun filterHtml(content: String?): String {
        if (content == null) return ""
        return Jsoup.clean(content, "", Safelist.basic(), Document.OutputSettings().prettyPrint(false))
    }

    @JvmStatic
    fun filterHtml(description: Description): String {
        return if (description.type == Description.Type.HTML) {
            filterHtml(description.content)
        } else {
            description.content.orEmpty()
        }
    }

    @JvmStatic
    fun getThumbnailUrl(images: List<Image>?): String? {
        return images?.maxByOrNull { it.width }?.url
    }

    @JvmStatic
    fun getThumbnailUrl(item: InfoItem): String? {
        return getThumbnailUrl(item.thumbnails)
    }
}
