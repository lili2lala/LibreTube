package com.github.libretube.ktv.resolver

import android.util.Log
import com.github.libretube.api.obj.ChapterSegment
import com.github.libretube.api.obj.MetaInfo
import com.github.libretube.api.obj.PipedStream
import com.github.libretube.api.obj.PreviewFrames
import com.github.libretube.api.obj.Streams
import com.github.libretube.api.obj.Subtitle
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.NewPipeExtractorInstance
import com.github.libretube.ktv.model.KtvVideo
import com.github.libretube.ui.dialogs.ShareDialog.Companion.YOUTUBE_FRONTEND_URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

/**
 * Fallback KTV stream resolver backed directly by [NewPipeExtractorInstance] (`StreamInfo.getInfo`).
 *
 * Designed specifically as a resilient secondary extractor alongside LibreTube's primary pipeline:
 * 1. Extracts BOTH muxed progressive [StreamInfo.getVideoStreams] (`videoOnly = false`) AND
 *    adaptive [StreamInfo.getVideoOnlyStreams] (`videoOnly = true`), plus audio, HLS, DASH, and subtitles.
 *    LibreTube's default NewPipe repository omits muxed progressive streams, which are often the most
 *    reliable fallback when DASH/SABR fails or on legacy Android 5.0-7.0 hardware decoders.
 * 2. Uses defensive null-safe mapping for avatars, thumbnails, upload dates, and descriptions so
 *    incomplete YouTube metadata never triggers `NoSuchElementException` or `NullPointerException`.
 * 3. Validates that at least one usable non-`sabr://` playback URL was extracted before returning.
 */
class NewPipeFallbackStreamResolver : KtvStreamResolver {
    override val name: String = RESOLVER_NAME

    override suspend fun resolve(video: KtvVideo): KtvResolvedStreams = withContext(Dispatchers.IO) {
        ensureNewPipeInitialized()

        val watchUrl = "$YOUTUBE_FRONTEND_URL/watch?v=${video.videoId}"
        val info = StreamInfo.getInfo(NewPipeExtractorInstance.extractor, watchUrl)

        val muxedVideoStreams = info.videoStreams
            .orEmpty()
            .filter { !it.content.isNullOrBlank() }
            .sortedWith(
                compareByDescending<VideoStream> { it.isPreferredKtvCodec() }
                    .thenByDescending { it.height.coerceAtMost(MAX_KTV_PROGRESSIVE_HEIGHT) }
                    .thenByDescending { it.bitrate }
            )
            .map { it.toKtvPipedStream(videoOnly = false) }

        val adaptiveVideoStreams = info.videoOnlyStreams
            .orEmpty()
            .filter { !it.content.isNullOrBlank() }
            .map { it.toKtvPipedStream(videoOnly = true) }

        val audioStreams = info.audioStreams
            .orEmpty()
            .filter { !it.content.isNullOrBlank() }
            .sortedByDescending { it.averageBitrate }
            .map { it.toKtvPipedStream() }

        val hlsUrl = info.hlsUrl?.takeIf { it.isNotBlank() }
        val dashUrl = info.dashMpdUrl?.takeIf { it.isNotBlank() }
        val isLive = info.streamType == StreamType.LIVE_STREAM ||
            info.streamType == StreamType.AUDIO_LIVE_STREAM

        val streams = Streams(
            title = info.name.orEmpty().ifBlank { video.title },
            description = info.description?.content.orEmpty(),
            uploaded = runCatching {
                info.uploadDate?.offsetDateTime()?.toEpochSecond()?.times(1000L)
            }.getOrNull(),
            uploader = info.uploaderName.orEmpty().ifBlank { video.uploaderName },
            uploaderUrl = runCatching { info.uploaderUrl?.toID() }.getOrNull(),
            uploaderAvatar = info.uploaderAvatars.orEmpty().maxByOrNull { it.height }?.url,
            thumbnailUrl = info.thumbnails.orEmpty().maxByOrNull { it.height }?.url
                ?: video.thumbnailUrl.orEmpty(),
            category = info.category.orEmpty().ifBlank { Streams.CATEGORY_MUSIC },
            license = info.licence.orEmpty().ifBlank { "YouTube licence" },
            visibility = info.privacy?.name?.lowercase() ?: "public",
            tags = info.tags.orEmpty(),
            metaInfo = info.metaInfo.orEmpty().map { meta ->
                MetaInfo(
                    title = meta.title.orEmpty(),
                    description = meta.content?.content.orEmpty(),
                    urls = meta.urls.orEmpty().map { it.toString() },
                    urlTexts = meta.urlTexts.orEmpty()
                )
            },
            hls = hlsUrl,
            dash = dashUrl,
            uploaderVerified = info.isUploaderVerified,
            duration = info.duration.coerceAtLeast(0L),
            views = info.viewCount.coerceAtLeast(0L),
            likes = info.likeCount.coerceAtLeast(0L),
            dislikes = -1L,
            audioStreams = audioStreams,
            videoStreams = muxedVideoStreams + adaptiveVideoStreams,
            subtitles = info.subtitles.orEmpty().mapNotNull { sub ->
                val contentUrl = sub.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Subtitle(
                    url = contentUrl,
                    mimeType = sub.format?.mimeType,
                    name = sub.displayLanguageName,
                    code = sub.languageTag,
                    autoGenerated = sub.isAutoGenerated
                )
            },
            livestream = isLive,
            chapters = info.streamSegments.orEmpty().map { segment ->
                ChapterSegment(
                    title = segment.title.orEmpty(),
                    image = segment.previewUrl.orEmpty(),
                    start = segment.startTimeSeconds.toLong().coerceAtLeast(0L)
                )
            },
            uploaderSubscriberCount = info.uploaderSubscriberCount.coerceAtLeast(0L),
            previewFrames = info.previewFrames.orEmpty().map { frame ->
                PreviewFrames(
                    urls = frame.urls.orEmpty(),
                    frameWidth = frame.frameWidth,
                    frameHeight = frame.frameHeight,
                    totalCount = frame.totalCount,
                    durationPerFrame = frame.durationPerFrame.toLong(),
                    framesPerPageX = frame.framesPerPageX,
                    framesPerPageY = frame.framesPerPageY
                )
            },
            isShort = info.isShortFormContent
        )

        if (!streams.hasPlayableKtvStream()) {
            throw IllegalStateException(
                "NewPipeExtractor fallback found no playable stream URL for videoId=${video.videoId}"
            )
        }

        val enrichedVideo = video.copy(
            title = video.title.ifBlank { streams.title },
            uploaderName = video.uploaderName.ifBlank { streams.uploader },
            thumbnailUrl = video.thumbnailUrl ?: streams.thumbnailUrl.ifBlank { null },
            durationSeconds = video.durationSeconds ?: streams.duration.takeIf { it > 0L }
        )

        Log.i(
            TAG,
            "Resolved videoId=${video.videoId} via $RESOLVER_NAME " +
                "(muxed=${muxedVideoStreams.size}, videoOnly=${adaptiveVideoStreams.size}, " +
                "audio=${audioStreams.size}, hls=${hlsUrl != null}, dash=${dashUrl != null})"
        )

        KtvResolvedStreams(
            video = enrichedVideo,
            streams = streams,
            resolverName = name,
            isFallback = true
        )
    }

    private fun ensureNewPipeInitialized() {
        runCatching {
            NewPipeExtractorInstance.extractor
        }.onFailure {
            runCatching {
                NewPipeExtractorInstance.init()
            }.onFailure { initError ->
                Log.w(TAG, "NewPipeExtractorInstance fallback init warning", initError)
            }
        }
    }

    private fun VideoStream.isPreferredKtvCodec(): Boolean {
        val mime = format?.mimeType.orEmpty().lowercase()
        val codecStr = codec.orEmpty().lowercase()
        return mime.contains("mp4") || codecStr.startsWith("avc") || codecStr.contains("h264")
    }

    private fun VideoStream.toKtvPipedStream(videoOnly: Boolean): PipedStream = PipedStream(
        url = content,
        codec = codec,
        format = format?.toString(),
        height = height,
        width = width,
        quality = runCatching { getResolution() }.getOrNull(),
        mimeType = format?.mimeType,
        bitrate = bitrate,
        initStart = initStart,
        initEnd = initEnd,
        indexStart = indexStart,
        indexEnd = indexEnd,
        fps = fps,
        durationMs = itagItem?.approxDurationMs,
        contentLength = itagItem?.contentLength ?: 0L,
        videoOnly = videoOnly,
        itag = itagItem?.id,
        lastModified = itagItem?.lastModified,
        xtags = itagItem?.xtags
    )

    private fun AudioStream.toKtvPipedStream(): PipedStream = PipedStream(
        url = content,
        format = format?.toString(),
        quality = "$averageBitrate bits",
        bitrate = bitrate,
        mimeType = format?.mimeType,
        initStart = initStart,
        initEnd = initEnd,
        indexStart = indexStart,
        indexEnd = indexEnd,
        durationMs = itagItem?.approxDurationMs,
        contentLength = itagItem?.contentLength ?: 0L,
        codec = codec,
        audioTrackId = audioTrackId,
        audioTrackName = audioTrackName,
        audioTrackLocale = audioLocale?.toLanguageTag(),
        audioTrackType = audioTrackType?.name,
        videoOnly = false,
        itag = itagItem?.id,
        lastModified = itagItem?.lastModified,
        isDrc = itagItem?.isDrc,
        xtags = itagItem?.xtags
    )

    companion object {
        const val RESOLVER_NAME = "NewPipeExtractorFallback"
        private const val TAG = "NewPipeFallbackResolver"
        private const val MAX_KTV_PROGRESSIVE_HEIGHT = 1080
    }
}
