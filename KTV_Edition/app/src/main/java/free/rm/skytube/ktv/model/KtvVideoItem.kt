package free.rm.skytube.ktv.model

/**
 * Pure immutable KTV video model with zero dependencies on upstream SkyTube POJOs
 * or NewPipeExtractor classes.
 */
data class KtvVideoItem(
    val videoId: String,
    val title: String,
    val thumbnailUrl: String,
    val durationText: String,
    val durationSeconds: Int,
    val channelName: String,
    val isLiveStream: Boolean
)
