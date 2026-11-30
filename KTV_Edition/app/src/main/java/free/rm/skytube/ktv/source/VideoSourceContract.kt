package free.rm.skytube.ktv.source

import free.rm.skytube.ktv.model.KtvVideoItem
import io.reactivex.rxjava3.core.Single

/**
 * Clear, segregated service interfaces for video search, metadata resolution, and stream resolution.
 *
 * Architectural boundary:
 * - KTV UI depends ONLY on [VideoSearchService].
 * - PlaybackManager depends ONLY on [VideoStreamService] (never performs search or NewPipe calls).
 * - Upstream NewPipeExtractor upgrades only affect [VideoSourceManager].
 */
interface VideoSearchService {
    val currentQuery: String
    fun hasNextPage(): Boolean
    fun isLoadingNextPage(): Boolean
    fun searchFirstPage(query: String): Single<KtvSearchPage>
    fun loadNextPage(): Single<KtvSearchPage>
}

interface VideoDetailService {
    fun getVideoDetails(videoId: String): Single<KtvVideoItem>
}

interface VideoStreamService {
    fun resolvePlayableStream(videoId: String): Single<KtvResolvedStream>
}

interface VideoSourceProvider : VideoSearchService, VideoDetailService, VideoStreamService
