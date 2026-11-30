package com.github.libretube.ktv.ui

import com.github.libretube.api.MediaServiceRepository
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.ktv.model.KtvVideo
import com.github.libretube.ktv.model.toKtvVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lightweight YouTube video search repository for LibreTube KTV Edition.
 *
 * Uses LibreTube's built-in [MediaServiceRepository] (NewPipeExtractor) directly so users can
 * search and stream ad-free YouTube videos with zero account login or third-party server setup.
 */
class KtvYouTubeSearchRepository {

    data class SearchPage(
        val query: String,
        val items: List<KtvVideo>,
        val nextPageToken: String?
    ) {
        val hasMore: Boolean get() = !nextPageToken.isNullOrBlank()
    }

    suspend fun search(query: String): SearchPage = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return@withContext SearchPage(trimmed, emptyList(), null)
        }
        val result = MediaServiceRepository.instance.getSearchResults(trimmed, FILTER_VIDEOS)
        val videos = result.items
            .asSequence()
            .filter { it.type == StreamItem.TYPE_STREAM && it.url.isNotBlank() }
            .map { it.toKtvVideo() }
            .filter { it.videoId.isNotBlank() }
            .distinctBy { it.videoId }
            .toList()
        SearchPage(
            query = trimmed,
            items = videos,
            nextPageToken = result.nextpage
        )
    }

    suspend fun loadNextPage(query: String, nextPageToken: String): SearchPage =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            val result = MediaServiceRepository.instance.getSearchResultsNextPage(
                searchQuery = trimmed,
                filter = FILTER_VIDEOS,
                nextPage = nextPageToken
            )
            val videos = result.items
                .asSequence()
                .filter { it.type == StreamItem.TYPE_STREAM && it.url.isNotBlank() }
                .map { it.toKtvVideo() }
                .filter { it.videoId.isNotBlank() }
                .distinctBy { it.videoId }
                .toList()
            SearchPage(
                query = trimmed,
                items = videos,
                nextPageToken = result.nextpage
            )
        }

    companion object {
        private const val FILTER_VIDEOS = "videos"
    }
}
