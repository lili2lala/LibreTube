/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2019 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.newpipe

import free.rm.skytube.businessobjects.Logger
import free.rm.skytube.businessobjects.YouTube.POJOs.CardData
import free.rm.skytube.businessobjects.YouTube.POJOs.YouTubeChannel
import free.rm.skytube.businessobjects.YouTube.POJOs.YouTubeVideo
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.linkhandler.LinkHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Paginated extractor that filters search/trending results down to deduplicated YouTubeVideo items.
 */
open class VideoPager(
    streamingService: StreamingService,
    extractor: ListExtractor<out InfoItem>
) : Pager<InfoItem, CardData>(streamingService, extractor) {

    private val seenVideos = HashSet<String>()

    @Throws(NewPipeException::class)
    override fun extract(page: ListExtractor.InfoItemsPage<out InfoItem>): List<CardData> {
        val items = page.items
        val result = ArrayList<CardData>(items.size)
        if (NewPipeService.DEBUG_LOG) {
            Logger.d(this, "extract from %s, items: %s", page, items.size)
        }

        for (infoItem in items) {
            if (infoItem is StreamInfoItem) {
                val id = getId(streamLinkHandler, infoItem.url)
                if (seenVideos.add(id)) {
                    result.add(convert(infoItem, id))
                }
            }
        }
        return result
    }

    @Throws(NewPipeException::class)
    private fun getId(handler: LinkHandlerFactory, url: String): String {
        return try {
            handler.getId(url)
        } catch (e: ParsingException) {
            throw NewPipeException("Unable to convert $url with $handler", e)
        }
    }

    @Throws(NewPipeException::class)
    fun getNextPageAsVideos(): List<YouTubeVideo> {
        val cards = getNextPage()
        val result = ArrayList<YouTubeVideo>(cards.size)
        for (cardData in cards) {
            if (cardData is YouTubeVideo) {
                result.add(cardData)
            }
        }
        return result
    }

    protected open fun convert(item: StreamInfoItem, id: String): YouTubeVideo {
        val date = NewPipeService.DateInfo(item.uploadDate)
        val ch = YouTubeChannel(item.uploaderUrl, item.uploaderName)
        var thumbnailUrl = NewPipeUtils.getThumbnailUrl(item)
        if (thumbnailUrl.isNullOrEmpty()) {
            thumbnailUrl = NewPipeService.getThumbnailUrl(id)
        }
        return YouTubeVideo(
            id = id,
            title = item.name,
            description = null,
            durationInSeconds = item.duration,
            channel = ch,
            viewCount = item.viewCount,
            publishDate = date.instant,
            publishDateExact = date.exact,
            thumbnailUrl = thumbnailUrl
        )
    }
}
