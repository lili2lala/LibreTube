package com.github.libretube.ktv.model

import com.github.libretube.api.obj.ContentItem
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.extensions.toID
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Immutable data model representing a KTV song/video entry in the current slot or up-next queue.
 *
 * [queueEntryId] uniquely identifies a specific queue instance so the same [videoId] can exist
 * multiple times in the queue when duplicate prevention is disabled.
 */
@Serializable
data class KtvVideo(
    val videoId: String,
    val title: String,
    val uploaderName: String = "",
    val thumbnailUrl: String? = null,
    val durationSeconds: Long? = null,
    val queueEntryId: String = UUID.randomUUID().toString()
)

fun StreamItem.toKtvVideo(): KtvVideo {
    val id = url.orEmpty().toID()
    return KtvVideo(
        videoId = id,
        title = title.orEmpty().ifBlank { id },
        uploaderName = uploaderName.orEmpty(),
        thumbnailUrl = thumbnail,
        durationSeconds = duration?.takeIf { it > 0L }
    )
}

fun ContentItem.toKtvVideo(): KtvVideo {
    val id = url.toID()
    return KtvVideo(
        videoId = id,
        title = title.orEmpty().ifBlank { name.orEmpty().ifBlank { id } },
        uploaderName = uploaderName.orEmpty(),
        thumbnailUrl = thumbnail.ifBlank { null },
        durationSeconds = duration.takeIf { it > 0L }
    )
}
