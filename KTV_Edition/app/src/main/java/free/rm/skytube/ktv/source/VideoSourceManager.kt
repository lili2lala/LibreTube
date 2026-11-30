package free.rm.skytube.ktv.source

import android.content.Context
import free.rm.skytube.R
import free.rm.skytube.app.SkyTubeApp
import free.rm.skytube.businessobjects.YouTube.newpipe.NewPipeService
import free.rm.skytube.businessobjects.YouTube.newpipe.VideoPager
import free.rm.skytube.ktv.model.KtvVideoItem
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sole adapter layer bridging upstream SkyTube / NewPipeExtractor into the KTV system.
 *
 * Responsibilities:
 * 1. Video search & pagination ([VideoSearchService])
 * 2. Video detail lookup ([VideoDetailService])
 * 3. Playable video/audio/subtitle stream resolution & policy selection ([VideoStreamService])
 *
 * Upstream maintainability guarantee:
 * All org.schabi.newpipe.* and NewPipeService interactions are strictly confined to this package.
 * Neither KtvMainActivity nor PlaybackManager imports or references NewPipeExtractor directly.
 */
class VideoSourceManager(
    context: Context
) : VideoSourceProvider {

    private val appContext = context.applicationContext
    private val lock = Any()
    private var activePager: VideoPager? = null
    private var activeQuery: String = ""
    private val loadingNextPage = AtomicBoolean(false)

    override val currentQuery: String
        get() = synchronized(lock) { activeQuery }

    override fun hasNextPage(): Boolean = synchronized(lock) {
        activePager?.isHasNextPage == true
    }

    override fun isLoadingNextPage(): Boolean = loadingNextPage.get()

    override fun searchFirstPage(query: String): Single<KtvSearchPage> {
        val trimmed = query.trim()
        loadingNextPage.set(false)
        return Single.fromCallable {
            val pager = NewPipeService.get().getSearchResult(trimmed)
            val videos = pager.getNextPageAsVideos()
            val ktvItems = videos.map { SkyTubeVideoMapper.fromYouTubeVideo(it) }
            synchronized(lock) {
                activePager = pager
                activeQuery = trimmed
            }
            KtvSearchPage(
                query = trimmed,
                items = ktvItems,
                hasNextPage = pager.isHasNextPage,
                isFirstPage = true
            )
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
    }

    override fun loadNextPage(): Single<KtvSearchPage> {
        val pagerSnapshot: VideoPager?
        val querySnapshot: String
        synchronized(lock) {
            pagerSnapshot = activePager
            querySnapshot = activeQuery
        }

        if (pagerSnapshot == null || !pagerSnapshot.isHasNextPage) {
            return Single.just(
                KtvSearchPage(
                    query = querySnapshot,
                    items = emptyList(),
                    hasNextPage = false,
                    isFirstPage = false
                )
            )
        }

        if (!loadingNextPage.compareAndSet(false, true)) {
            return Single.just(
                KtvSearchPage(
                    query = querySnapshot,
                    items = emptyList(),
                    hasNextPage = pagerSnapshot.isHasNextPage,
                    isFirstPage = false
                )
            )
        }

        return Single.fromCallable {
            val videos = pagerSnapshot.getNextPageAsVideos()
            val ktvItems = videos.map { SkyTubeVideoMapper.fromYouTubeVideo(it) }
            KtvSearchPage(
                query = querySnapshot,
                items = ktvItems,
                hasNextPage = pagerSnapshot.isHasNextPage,
                isFirstPage = false
            )
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .doFinally { loadingNextPage.set(false) }
    }

    override fun getVideoDetails(videoId: String): Single<KtvVideoItem> {
        return Single.fromCallable {
            val video = NewPipeService.get().getDetails(videoId)
            SkyTubeVideoMapper.fromYouTubeVideo(video)
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
    }

    override fun resolvePlayableStream(videoId: String): Single<KtvResolvedStream> {
        return Single.fromCallable {
            val streamInfo = NewPipeService.get().getStreamInfoByVideoId(videoId)
            val policy = SkyTubeApp.getSettings().desiredVideoResolution
            val selection = policy.select(streamInfo)
            val videoUri = selection?.videoStreamUri
                ?: throw KtvStreamResolveException(policy.getErrorMessage(appContext))

            val subtitles = streamInfo.subtitles
                ?.mapNotNull { SkyTubeVideoMapper.toSubtitleTrack(it) }
                .orEmpty()

            KtvResolvedStream(
                videoId = videoId,
                videoUri = videoUri,
                audioUri = selection.audioStreamUri,
                resolutionLabel = selection.resolution.toString(),
                subtitles = subtitles
            )
        }
            .onErrorResumeNext { error ->
                if (error is KtvStreamResolveException) {
                    Single.error(error)
                } else {
                    val msg = if (error.message?.contains("resolve host", ignoreCase = true) == true) {
                        appContext.getString(R.string.ktv_error_no_network)
                    } else {
                        error.message ?: appContext.getString(R.string.error)
                    }
                    Single.error(KtvStreamResolveException(msg, error))
                }
            }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
    }
}
