package com.github.libretube.ktv.resolver

import android.util.Log
import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.obj.Streams
import com.github.libretube.ktv.model.KtvVideo
import com.github.libretube.util.DeArrowUtil
import kotlinx.coroutines.CancellationException

/**
 * Resolved stream payload returned by a [KtvStreamResolver], tagged with [resolverName]
 * and [isFallback] so playback and UI diagnostics identify which extractor succeeded.
 */
data class KtvResolvedStreams(
    val video: KtvVideo,
    val streams: Streams,
    val resolverName: String,
    val isFallback: Boolean = false
)

/**
 * Pluggable strategy interface for extracting playable streams for a [KtvVideo].
 */
interface KtvStreamResolver {
    val name: String
    suspend fun resolve(video: KtvVideo): KtvResolvedStreams
}

/**
 * Checks whether [Streams] contains at least one usable, non-`sabr://` playable URL
 * (progressive muxed video, adaptive video-only, HLS, DASH manifest, or audio fallback).
 */
fun Streams.hasPlayableKtvStream(): Boolean {
    if (!hls.isNullOrBlank()) return true
    if (!dash.isNullOrBlank()) return true
    val hasVideo = videoStreams.any { stream ->
        val url = stream.url
        !url.isNullOrBlank() && !url.startsWith("sabr://")
    }
    if (hasVideo) return true
    return audioStreams.any { stream ->
        val url = stream.url
        !url.isNullOrBlank() && !url.startsWith("sabr://")
    }
}

/**
 * Primary resolver backed by LibreTube's existing [MediaServiceRepository] + [DeArrowUtil] pipeline.
 */
class LibreTubePrimaryStreamResolver : KtvStreamResolver {
    override val name: String = RESOLVER_NAME

    override suspend fun resolve(video: KtvVideo): KtvResolvedStreams {
        val fetched = MediaServiceRepository.instance.getStreams(video.videoId)
        val streams = runCatching {
            DeArrowUtil.deArrowStreams(fetched, video.videoId)
        }.getOrDefault(fetched)

        if (!streams.hasPlayableKtvStream()) {
            throw IllegalStateException(
                "Primary LibreTube extractor returned no playable stream URL for videoId=${video.videoId}"
            )
        }

        val enrichedVideo = video.copy(
            title = video.title.ifBlank { streams.title },
            uploaderName = video.uploaderName.ifBlank { streams.uploader },
            thumbnailUrl = video.thumbnailUrl ?: streams.thumbnailUrl.ifBlank { null },
            durationSeconds = video.durationSeconds ?: streams.duration.takeIf { it > 0L }
        )
        return KtvResolvedStreams(
            video = enrichedVideo,
            streams = streams,
            resolverName = name,
            isFallback = false
        )
    }

    companion object {
        const val RESOLVER_NAME = "LibreTubePrimary"
    }
}

/**
 * Executes [primaryResolver] first and automatically falls back to [fallbackResolvers]
 * (e.g. [NewPipeFallbackStreamResolver]) when primary extraction fails, yields no playable
 * streams, or when [forceFallback] is requested after a runtime ExoPlayer error.
 */
class KtvStreamResolverChain(
    private val primaryResolver: KtvStreamResolver,
    private val fallbackResolvers: List<KtvStreamResolver> = emptyList()
) {
    suspend fun resolve(
        video: KtvVideo,
        allowFallback: Boolean = true,
        forceFallback: Boolean = false
    ): KtvResolvedStreams {
        val candidates = when {
            forceFallback -> fallbackResolvers
            allowFallback -> listOf(primaryResolver) + fallbackResolvers
            else -> listOf(primaryResolver)
        }
        if (candidates.isEmpty()) {
            throw IllegalStateException("No KTV fallback stream resolver is configured.")
        }

        val errors = mutableListOf<String>()
        var lastException: Throwable? = null

        for (resolver in candidates) {
            try {
                val result = resolver.resolve(video)
                return result.copy(isFallback = resolver !== primaryResolver)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                lastException = t
                val msg = "${resolver.name}: ${t.localizedMessage ?: t.javaClass.simpleName}"
                errors += msg
                Log.w(TAG, "Stream resolver failed for videoId=${video.videoId} -> $msg", t)
            }
        }

        throw IllegalStateException(
            "All KTV stream resolvers failed (${errors.joinToString("; ")})",
            lastException
        )
    }

    companion object {
        private const val TAG = "KtvStreamResolverChain"
    }
}
