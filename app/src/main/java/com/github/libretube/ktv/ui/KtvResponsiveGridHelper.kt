package com.github.libretube.ktv.ui

import android.content.Context
import android.widget.ImageView
import com.github.libretube.R
import com.github.libretube.helpers.ImageHelper
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Responsive grid and KTV formatting utilities supporting 1280x720, 1280x800, 1920x1080,
 * and portrait/landscape touchscreens.
 */
object KtvResponsiveGridHelper {

    /**
     * Computes optimal column count for the full-width video card grid based on
     * container pixel width and device density.
     */
    fun calculateSpanCount(context: Context, containerWidthPx: Int): Int {
        val dm = context.resources.displayMetrics
        val widthPx = if (containerWidthPx > 0) containerWidthPx else dm.widthPixels
        val widthDp = widthPx / dm.density
        val minCardDp = context.resources.getDimension(R.dimen.ktv_card_min_width) / dm.density
        val raw = (widthDp / minCardDp).toInt()
        return max(2, min(6, raw))
    }

    /**
     * Formats duration in seconds into "m:ss" or "h:mm:ss". Returns empty string for live/unknown.
     */
    fun formatDurationSeconds(durationSeconds: Long?): String {
        val sec = durationSeconds ?: return ""
        if (sec <= 0L) return ""
        val hours = sec / 3600L
        val minutes = (sec % 3600L) / 60L
        val seconds = sec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    /**
     * Formats playback position/duration in milliseconds into "m:ss" or "h:mm:ss".
     */
    fun formatTimeMs(ms: Long): String {
        val safeMs = max(0L, ms)
        val totalSeconds = safeMs / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    /**
     * Safely loads a video thumbnail via Coil while clearing recycled ImageViews cleanly.
     */
    fun loadThumbnail(url: String?, target: ImageView) {
        if (url.isNullOrBlank()) {
            target.setImageDrawable(null)
            return
        }
        ImageHelper.loadImage(url, target)
    }
}
