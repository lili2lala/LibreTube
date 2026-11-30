package free.rm.skytube.ktv.source

import android.net.Uri
import free.rm.skytube.ktv.model.KtvVideoItem

/**
 * Pure KTV models decoupled from NewPipeExtractor and upstream SkyTube POJOs.
 * Neither KTV UI nor PlaybackManager depends on any org.schabi.newpipe.* type.
 */

data class KtvSubtitleTrack(
    val url: String,
    val mimeType: String,
    val language: String?
)

data class KtvResolvedStream(
    val videoId: String,
    val videoUri: Uri,
    val audioUri: Uri?,
    val resolutionLabel: String,
    val subtitles: List<KtvSubtitleTrack> = emptyList()
)

data class KtvSearchPage(
    val query: String,
    val items: List<KtvVideoItem>,
    val hasNextPage: Boolean,
    val isFirstPage: Boolean
)

class KtvStreamResolveException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)
