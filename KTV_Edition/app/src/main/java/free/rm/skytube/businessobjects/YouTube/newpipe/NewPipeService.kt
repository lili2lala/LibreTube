/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2019 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.newpipe

import android.util.Log
import com.github.skytube.components.httpclient.OkHttpDownloader
import free.rm.skytube.BuildConfig
import free.rm.skytube.app.Settings
import free.rm.skytube.app.SkyTubeApp
import free.rm.skytube.businessobjects.Logger
import free.rm.skytube.businessobjects.YouTube.POJOs.YouTubeChannel
import free.rm.skytube.businessobjects.YouTube.POJOs.YouTubeVideo
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.linkhandler.LinkHandlerFactory
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.utils.Utils
import java.io.IOException
import java.net.MalformedURLException
import java.net.URL
import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * Core service for YouTube search and video stream extraction via NewPipeExtractor.
 */
class NewPipeService(
    private val streamingService: StreamingService,
    private val settings: Settings
) {
    @Throws(ParsingException::class)
    fun getVideoId(url: String?): ContentId? {
        if (url == null) return null
        return parse(streamingService.streamLHFactory, url, StreamingService.LinkType.STREAM)
    }

    fun getContentId(url: String?): ContentId? {
        if (url == null) return null
        return parse(streamingService.streamLHFactory, url, StreamingService.LinkType.STREAM)
    }

    private fun parse(
        handlerFactory: LinkHandlerFactory?,
        url: String,
        type: StreamingService.LinkType
    ): ContentId? {
        if (handlerFactory == null) return null
        return try {
            val id = handlerFactory.getId(url)
            val canonicalUrl = handlerFactory.getUrl(id)
            if (type == StreamingService.LinkType.STREAM) {
                VideoId(id, canonicalUrl, parseTimeStamp(url))
            } else {
                ContentId(id, canonicalUrl, type)
            }
        } catch (_: ParsingException) {
            null
        }
    }

    private fun parseTimeStamp(url: String): Int? {
        return try {
            Utils.getQueryValue(URL(url), "t")?.toIntOrNull()
        } catch (_: MalformedURLException) {
            null
        }
    }

    /**
     * Extracts playable video/audio stream metadata for a given YouTube video ID.
     */
    @Throws(ExtractionException::class, IOException::class)
    fun getStreamInfoByVideoId(videoId: String): StreamInfo {
        SkyTubeApp.nonUiThread()
        val linkHandler = streamingService.streamLHFactory.fromId(videoId)
        val streamExtractor = streamingService.getStreamExtractor(linkHandler)
        return StreamInfo.getInfo(streamExtractor)
    }

    /**
     * Returns a pager for default trending YouTube videos.
     */
    @Throws(NewPipeException::class)
    fun getTrending(): VideoPager {
        SkyTubeApp.nonUiThread()
        return try {
            val kiosks = streamingService.kioskList
            val kex = kiosks.defaultKioskExtractor
            kex.fetchPage()
            VideoPager(streamingService, kex)
        } catch (e: ExtractionException) {
            throw NewPipeException("Unable to get trending list: ${e.message}", e)
        } catch (e: IOException) {
            throw NewPipeException("Unable to get trending list: ${e.message}", e)
        }
    }

    /**
     * Returns detailed metadata for a single video ID.
     */
    @Throws(ExtractionException::class, IOException::class)
    fun getDetails(videoId: String): YouTubeVideo {
        SkyTubeApp.nonUiThread()
        val url = streamingService.streamLHFactory.fromId(videoId)
        val extractor = streamingService.getStreamExtractor(url)
        extractor.fetchPage()

        val uploadDate = DateInfo(extractor.uploadDate)
        val viewCount = try {
            extractor.viewCount
        } catch (e: NumberFormatException) {
            Logger.e(this, "Unable to get view count for ${url.url}, error: ${e.message}", e)
            0L
        } catch (e: ParsingException) {
            Logger.e(this, "Unable to get view count for ${url.url}, error: ${e.message}", e)
            0L
        }

        return YouTubeVideo(
            id = extractor.id,
            title = extractor.name,
            description = NewPipeUtils.filterHtml(extractor.description),
            durationInSeconds = extractor.length,
            channel = YouTubeChannel(extractor.uploaderUrl, extractor.uploaderName),
            viewCount = viewCount,
            publishDate = uploadDate.instant,
            publishDateExact = uploadDate.exact,
            thumbnailUrl = NewPipeUtils.getThumbnailUrl(extractor.thumbnails)
        )
    }

    /**
     * Searches YouTube for videos matching the query and returns a VideoPager.
     */
    @Throws(NewPipeException::class)
    fun getSearchResult(query: String): VideoPager {
        SkyTubeApp.nonUiThread()
        return try {
            val extractor = streamingService.getSearchExtractor(query)
            extractor.fetchPage()
            VideoPager(streamingService, extractor)
        } catch (e: ExtractionException) {
            throw NewPipeException("Getting search result for $query fails: ${e.message}", e)
        } catch (e: IOException) {
            throw NewPipeException("Getting search result for $query fails: ${e.message}", e)
        } catch (e: RuntimeException) {
            throw NewPipeException("Getting search result for $query fails: ${e.message}", e)
        }
    }

    internal class DateInfo(uploadDate: DateWrapper?) {
        val exact: Boolean = uploadDate != null && !uploadDate.isApproximation
        val instant: Instant? = uploadDate?.offsetDateTime()?.toInstant()

        override fun toString(): String {
            return try {
                "[time=${if (instant != null) dtf.format(instant) else "null"}, exact=$exact]"
            } catch (_: Exception) {
                "[time=$instant, exact=$exact]"
            }
        }

        companion object {
            private val dtf: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        }
    }

    companion object {
        internal const val DEBUG_LOG: Boolean = false

        @Volatile
        private var instance: NewPipeService? = null

        @JvmStatic
        internal fun getThumbnailUrl(id: String): String =
            "https://i.ytimg.com/vi/$id/hqdefault.jpg"

        @JvmStatic
        @Synchronized
        fun get(): NewPipeService {
            val existing = instance
            if (existing != null) return existing
            getHttpDownloader()
            val created = NewPipeService(ServiceList.YouTube, SkyTubeApp.getSettings())
            instance = created
            return created
        }

        @JvmStatic
        fun getHttpDownloader(): OkHttpDownloader {
            val downloader = OkHttpDownloader.getInstance()
            downloader.setApiUserAgent("SkyTube-KTV-Android-${BuildConfig.VERSION_CODE}")
            if (NewPipe.getDownloader() == null) {
                NewPipe.init(
                    downloader,
                    Localization.DEFAULT,
                    toContentCountry(SkyTubeApp.getSettings().preferredContentCountry)
                )
            }
            return downloader
        }

        private fun toContentCountry(countryCode: String?): ContentCountry {
            return if (countryCode.isNullOrEmpty()) {
                ContentCountry.DEFAULT
            } else {
                ContentCountry(countryCode)
            }
        }

        @JvmStatic
        fun setCountry(countryCodeStr: String?) {
            getHttpDownloader()
            val contentCountry = toContentCountry(countryCodeStr)
            Log.i("NewPipeService", "set preferred content country to $contentCountry")
            NewPipe.setPreferredContentCountry(contentCountry)
        }
    }
}
