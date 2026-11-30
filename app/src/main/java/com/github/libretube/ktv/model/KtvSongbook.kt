package com.github.libretube.ktv.model

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Named local KTV preset playlist (songbook) that can be saved from the active queue
 * and re-queued with a single tap during KTV sessions.
 */
@Serializable
data class KtvSongbook(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val songs: List<KtvVideo>,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
)

/**
 * Portable JSON backup bundle for exporting and restoring KTV Queue, Favorites, and Songbooks
 * via Android Storage Access Framework (SAF) with zero storage permissions.
 */
@Serializable
data class KtvBackupBundle(
    val version: Int = 1,
    val upNextQueue: List<KtvVideo> = emptyList(),
    val favorites: List<KtvVideo> = emptyList(),
    val songbooks: List<KtvSongbook> = emptyList()
)
