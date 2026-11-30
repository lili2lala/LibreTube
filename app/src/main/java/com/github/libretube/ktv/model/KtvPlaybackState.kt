package com.github.libretube.ktv.model

import com.github.libretube.ktv.audio.KtvAudioChannelMode

/**
 * Status of the secondary external HDMI display discovered via [android.hardware.display.DisplayManager].
 */
enum class KtvDisplayStatus {
    /** An independent presentation-capable external display (HDMI) is connected and active. */
    INDEPENDENT_HDMI_CONNECTED,

    /**
     * Secondary display output is absent or restricted to hardware screen mirroring
     * (no independent [android.hardware.display.DisplayManager.DISPLAY_CATEGORY_PRESENTATION] display).
     * We explicitly surface this hardware limitation instead of faking dual-screen output.
     */
    MIRRORING_ONLY_OR_UNAVAILABLE
}

/**
 * Playback lifecycle state emitted by [com.github.libretube.ktv.service.KtvPlaybackService].
 */
enum class KtvPlayerStatus {
    IDLE,
    LOADING,
    PLAYING,
    PAUSED,
    ENDED,
    ERROR
}

/**
 * Video aspect scaling mode on the fullscreen HDMI presentation.
 */
enum class KtvHdmiResizeMode {
    FIT,
    ZOOM;

    fun toggle(): KtvHdmiResizeMode = if (this == FIT) ZOOM else FIT

    companion object {
        fun fromStoredName(name: String?): KtvHdmiResizeMode {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: FIT
        }
    }
}

/**
 * Result of clicking a video card while KTV mode is active.
 */
sealed class KtvEnqueueResult {
    data class StartedImmediately(val video: KtvVideo) : KtvEnqueueResult()
    data class Enqueued(val video: KtvVideo, val queuePosition: Int) : KtvEnqueueResult()
    data class DuplicateIgnored(val video: KtvVideo) : KtvEnqueueResult()
    data class QueueFull(val maxItems: Int) : KtvEnqueueResult()
}

/**
 * Presentation model for a single row in the KTV "Pending" (待播) tab and Floating Queue Overlay.
 *
 * Index 0 is the currently playing/loading song ([isCurrentlyPlaying] = true, [waitingIndex] = 0).
 * Waiting items start at [waitingIndex] = 1 and support pin-to-top, move up/down, and deletion.
 */
data class KtvPendingDisplayItem(
    val video: KtvVideo,
    val isCurrentlyPlaying: Boolean,
    val waitingIndex: Int,
    val totalWaiting: Int
) {
    val canPinToTop: Boolean
        get() = !isCurrentlyPlaying && waitingIndex > 1

    val canMoveUp: Boolean
        get() = !isCurrentlyPlaying && waitingIndex > 1

    val canMoveDown: Boolean
        get() = !isCurrentlyPlaying && waitingIndex < totalWaiting
}

/**
 * Single source of truth for KTV dual-screen playback, queue, audio, subtitle, and display state.
 */
data class KtvPlaybackState(
    val ktvModeEnabled: Boolean = true,
    val currentVideo: KtvVideo? = null,
    val upNextQueue: List<KtvVideo> = emptyList(),
    val playerStatus: KtvPlayerStatus = KtvPlayerStatus.IDLE,
    val displayStatus: KtvDisplayStatus = KtvDisplayStatus.MIRRORING_ONLY_OR_UNAVAILABLE,
    val hdmiOutputEnabled: Boolean = true,
    val externalDisplayName: String? = null,
    val externalDisplayResolution: KtvDisplayResolution? = null,
    val displayLimitationMessage: String? = null,
    val vgaOrientationMode: KtvOrientationMode = KtvOrientationMode.AUTO,
    val vgaScreenProfile: KtvVgaScreenProfile? = null,
    val preventDuplicates: Boolean = false,
    val audioChannelMode: KtvAudioChannelMode = KtvAudioChannelMode.STEREO,
    val hdmiResizeMode: KtvHdmiResizeMode = KtvHdmiResizeMode.FIT,
    val subtitlesEnabled: Boolean = true,
    val isMuted: Boolean = false,
    val volumeLevel: Float = 1.0f,
    val pitchSemitones: Int = 0,
    val playbackSpeed: Float = 1.0f,
    val resetPitchOnNextSong: Boolean = true,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val autoSkipOnError: Boolean = true,
    val showHdmiUpNextOverlay: Boolean = true,
    val newPipeFallbackEnabled: Boolean = true,
    val backgroundAudioEnabled: Boolean = true,
    val errorCountdownSeconds: Int? = null,
    val osdBannerText: String? = null,
    val activeStreamResolverName: String? = null,
    val usingFallbackResolver: Boolean = false,
    val favorites: List<KtvVideo> = emptyList(),
    val history: List<KtvVideo> = emptyList(),
    val songbooks: List<KtvSongbook> = emptyList(),
    val errorMessage: String? = null
) {
    val isPlaying: Boolean
        get() = playerStatus == KtvPlayerStatus.PLAYING

    val isHdmiOutputActive: Boolean
        get() = displayStatus == KtvDisplayStatus.INDEPENDENT_HDMI_CONNECTED && hdmiOutputEnabled

    val hasActivePlayback: Boolean
        get() = currentVideo != null &&
            (playerStatus == KtvPlayerStatus.LOADING ||
                playerStatus == KtvPlayerStatus.PLAYING ||
                playerStatus == KtvPlayerStatus.PAUSED)

    val isCurrentFavorite: Boolean
        get() = currentVideo != null && favorites.any { it.videoId == currentVideo.videoId }

    val pendingDisplayItems: List<KtvPendingDisplayItem>
        get() = buildList(upNextQueue.size + if (currentVideo != null) 1 else 0) {
            val totalWaiting = upNextQueue.size
            currentVideo?.let { active ->
                add(
                    KtvPendingDisplayItem(
                        video = active,
                        isCurrentlyPlaying = true,
                        waitingIndex = 0,
                        totalWaiting = totalWaiting
                    )
                )
            }
            upNextQueue.forEachIndexed { idx, video ->
                add(
                    KtvPendingDisplayItem(
                        video = video,
                        isCurrentlyPlaying = false,
                        waitingIndex = idx + 1,
                        totalWaiting = totalWaiting
                    )
                )
            }
        }

    val pendingTotalCount: Int
        get() = upNextQueue.size + if (currentVideo != null) 1 else 0

    val hasNextOrCurrent: Boolean
        get() = currentVideo != null || upNextQueue.isNotEmpty()

    val canGoPrevious: Boolean
        get() = history.any { it.queueEntryId != currentVideo?.queueEntryId }
}
