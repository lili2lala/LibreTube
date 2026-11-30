package free.rm.skytube.ktv.playback

/**
 * Unified KTV playback state machine.
 */
enum class PlaybackState {
    IDLE,
    RESOLVING,
    PREPARING,
    PLAYING,
    PAUSED,
    ERROR,
    ENDED
}
