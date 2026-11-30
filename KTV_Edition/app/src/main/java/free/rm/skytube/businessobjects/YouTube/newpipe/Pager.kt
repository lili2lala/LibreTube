/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2019 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.newpipe

import free.rm.skytube.businessobjects.Logger
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.linkhandler.LinkHandlerFactory
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory
import java.io.IOException

/**
 * Abstract paginated extractor wrapper for NewPipeExtractor list feeds and search queries.
 */
abstract class Pager<I : InfoItem, O>(
    internal val streamingService: StreamingService,
    private val listExtractor: ListExtractor<out I>?
) : PagerBackend<O> {

    private var nextPage: Page? = null
    private var hasNextPageFlag: Boolean = true
    private var lastError: Exception? = null

    protected val streamLinkHandler: LinkHandlerFactory = streamingService.streamLHFactory
    protected val playlistLinkHandler: ListLinkHandlerFactory = streamingService.playlistLHFactory
    protected val channelLinkHandler: LinkHandlerFactory = streamingService.channelLHFactory

    override val isHasNextPage: Boolean
        get() = hasNextPageFlag

    override val lastException: Exception?
        get() = lastError

    override val nextPageInfo: Page?
        get() = nextPage

    @Throws(NewPipeException::class)
    fun getNextPage(): List<O> {
        val extractor = listExtractor
        if (!hasNextPageFlag || extractor == null) {
            if (extractor == null) {
                Logger.e(this, "listExtractor is null, returning empty list")
            }
            return emptyList()
        }
        return try {
            val currentNextPage = nextPage
            if (currentNextPage == null) {
                extractor.fetchPage()
                process(extractor.initialPage)
            } else {
                process(extractor.getPage(currentNextPage))
            }
        } catch (e: IOException) {
            throw wrapError(e, nextPage, "nextPage")
        } catch (e: ExtractionException) {
            throw wrapError(e, nextPage, "nextPage")
        } catch (e: RuntimeException) {
            throw wrapError(e, nextPage, "nextPage")
        }
    }

    @Throws(NewPipeException::class)
    override fun getPageAndExtract(page: Page): List<O> {
        val extractor = listExtractor ?: return emptyList()
        return try {
            extract(extractor.getPage(page))
        } catch (e: IOException) {
            throw wrapError(e, page, "page")
        } catch (e: ExtractionException) {
            throw wrapError(e, page, "page")
        } catch (e: RuntimeException) {
            throw wrapError(e, page, "page")
        }
    }

    override fun getSafeNextPage(): List<O> {
        return try {
            getNextPage()
        } catch (e: NewPipeException) {
            lastError = e
            Logger.e(this, "Error: ${e.message}", e)
            emptyList()
        }
    }

    @Throws(NewPipeException::class, ExtractionException::class)
    protected open fun process(page: InfoItemsPage<out I>): List<O> {
        nextPage = page.nextPage
        hasNextPageFlag = page.hasNextPage()
        return extract(page)
    }

    @Throws(NewPipeException::class, ExtractionException::class)
    protected abstract fun extract(page: InfoItemsPage<out I>): List<O>

    private fun wrapError(e: Exception, page: Page?, label: String): NewPipeException {
        val suffix = if (page != null) " ($label=${page.url},ids=${page.ids})" else ""
        return NewPipeException("Error:${e.message}$suffix", e)
    }
}
