package free.rm.skytube.ktv.ui

import kotlin.math.floor

/**
 * Pure responsive layout & formatting helpers for multi-resolution VGA touchscreens
 * (1280x720, 1280x800, 1920x1080 across mdpi/tvdpi/hdpi/xhdpi).
 */
object ResponsiveGridHelper {

    const val MIN_SPAN_COUNT = 2
    const val MAX_SPAN_COUNT = 4

    /**
     * Computes an optimal grid column count from the RecyclerView's actual measured pixel width
     * so cards never clip horizontally or stretch awkwardly on any screen resolution/DPI.
     */
    fun calculateSpanCount(
        containerWidthPx: Int,
        density: Float,
        minCardWidthDp: Float
    ): Int {
        if (containerWidthPx <= 0 || density <= 0f || minCardWidthDp <= 0f) {
            return 3
        }
        val availableWidthDp = containerWidthPx / density
        val rawColumns = floor(availableWidthDp / minCardWidthDp).toInt()
        return rawColumns.coerceIn(MIN_SPAN_COUNT, MAX_SPAN_COUNT)
    }

    /**
     * Formats playback milliseconds into human-readable "m:ss" or "h:mm:ss".
     */
    fun formatTimeMs(timeMs: Long): String {
        if (timeMs <= 0L) return "0:00"
        val totalSeconds = timeMs / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%d:%02d", minutes, seconds)
        }
    }
}
