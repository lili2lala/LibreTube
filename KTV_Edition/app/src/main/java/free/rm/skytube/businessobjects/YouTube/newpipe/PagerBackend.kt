/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2019 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.newpipe

import org.schabi.newpipe.extractor.Page

interface PagerBackend<I> {
    val lastException: Exception?
    val isHasNextPage: Boolean
    val nextPageInfo: Page?

    fun getSafeNextPage(): List<I>

    @Throws(NewPipeException::class)
    fun getPageAndExtract(page: Page): List<I>
}
