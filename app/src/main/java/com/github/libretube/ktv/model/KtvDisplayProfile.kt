package com.github.libretube.ktv.model

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import com.github.libretube.ktv.compat.KtvPlatformCompat
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * VGA touchscreen orientation policy.
 * Supports automatic sensor/system orientation as well as explicit landscape/portrait lock
 * for fixed industrial KTV touch panels that lack an accelerometer.
 */
enum class KtvOrientationMode {
    AUTO,
    LANDSCAPE,
    PORTRAIT;

    fun toRequestedOrientation(): Int = when (this) {
        AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }

    fun next(): KtvOrientationMode = when (this) {
        AUTO -> LANDSCAPE
        LANDSCAPE -> PORTRAIT
        PORTRAIT -> AUTO
    }

    companion object {
        fun fromStoredName(name: String?): KtvOrientationMode {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: AUTO
        }
    }
}

/**
 * Physical/window resolution metrics for either the VGA touchscreen or external HDMI display.
 */
data class KtvDisplayResolution(
    val widthPx: Int,
    val heightPx: Int,
    val refreshRateHz: Float,
    val densityDpi: Int
) {
    val isLandscape: Boolean
        get() = widthPx >= heightPx

    val density: Float
        get() = (densityDpi.coerceAtLeast(120)) / 160f

    val widthDp: Float
        get() = widthPx / density

    val heightDp: Float
        get() = heightPx / density

    fun formatCompact(): String = "${widthPx}×${heightPx}"

    fun formatWithRefreshRate(): String {
        val hz = refreshRateHz.roundToInt()
        return if (hz > 0) "${widthPx}×${heightPx} @ ${hz}Hz" else formatCompact()
    }
}

/**
 * Coarse resolution bucket tailored for common KTV VGA touch panels:
 * 1280×720, 1280×800, 1920×1080 (in both landscape and portrait orientations).
 */
enum class KtvResolutionClass {
    COMPACT_PORTRAIT,
    WIDE_PORTRAIT,
    HD_720P_800P_LANDSCAPE,
    FULL_HD_1080P_PLUS_LANDSCAPE
}

/**
 * Computed responsive layout profile for the VGA touchscreen [com.github.libretube.ui.activities.MainActivity].
 */
data class KtvVgaScreenProfile(
    val resolution: KtvDisplayResolution,
    val isLandscape: Boolean,
    val resolutionClass: KtvResolutionClass,
    val useSideQueuePanel: Boolean,
    val sideQueuePanelWidthDp: Int,
    val compactControlBar: Boolean,
    val browseContentWidthDp: Float,
    val recommendedGridColumns: Int,
    val recommendedHomeTrendingColumns: Int
)

/**
 * Resolution-adaptive layout calculator supporting portrait & landscape VGA touchscreens
 * across 1280×720, 1280×800, 1920×1080, and arbitrary DPIs without hardcoded pixel layouts.
 */
object KtvLayoutMetrics {

    fun resolveVgaProfile(
        activity: Activity,
        platformCompat: KtvPlatformCompat,
        ktvModeEnabled: Boolean
    ): KtvVgaScreenProfile {
        val windowRes = platformCompat.getActivityWindowResolution(activity)
        val config = activity.resources.configuration
        val isLandscape = when (config.orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> true
            Configuration.ORIENTATION_PORTRAIT -> false
            else -> windowRes.isLandscape
        }

        val longSidePx = maxOf(windowRes.widthPx, windowRes.heightPx)
        val shortSidePx = minOf(windowRes.widthPx, windowRes.heightPx)

        val resolutionClass = when {
            !isLandscape && windowRes.widthDp < 540f -> KtvResolutionClass.COMPACT_PORTRAIT
            !isLandscape -> KtvResolutionClass.WIDE_PORTRAIT
            longSidePx >= 1800 && shortSidePx >= 960 -> KtvResolutionClass.FULL_HD_1080P_PLUS_LANDSCAPE
            else -> KtvResolutionClass.HD_720P_800P_LANDSCAPE
        }

        // Dock the live Up-Next queue panel beside video browsing on widescreen landscape panels
        // (covers 1280x720, 1280x800, and 1920x1080 across mdpi/hdpi/xhdpi).
        val canShowSidePanel = ktvModeEnabled &&
            isLandscape &&
            windowRes.widthDp >= 620f &&
            windowRes.widthPx >= 1024

        val sidePanelWidthDp = if (canShowSidePanel) {
            val preferredDp = when (resolutionClass) {
                KtvResolutionClass.FULL_HD_1080P_PLUS_LANDSCAPE -> 360
                else -> 300
            }
            val maxByRatio = (windowRes.widthDp * 0.32f).roundToInt()
            min(preferredDp, maxByRatio).coerceAtLeast(240)
        } else {
            0
        }

        val browseWidthDp = (windowRes.widthDp - sidePanelWidthDp).coerceAtLeast(300f)

        // Compact the top KTV bar on landscape screens (especially 1280x720 where vertical space matters).
        val compactControlBar = isLandscape || windowRes.heightDp <= 520f

        val gridColumns = calculateGridColumnsForWidthDp(browseWidthDp, isLandscape)
        val homeTrendingColumns = calculateHomeTrendingColumnsForWidthDp(browseWidthDp, isLandscape)

        return KtvVgaScreenProfile(
            resolution = windowRes,
            isLandscape = isLandscape,
            resolutionClass = resolutionClass,
            useSideQueuePanel = canShowSidePanel,
            sideQueuePanelWidthDp = sidePanelWidthDp,
            compactControlBar = compactControlBar,
            browseContentWidthDp = browseWidthDp,
            recommendedGridColumns = gridColumns,
            recommendedHomeTrendingColumns = homeTrendingColumns
        )
    }

    /**
     * Computes optimal video-card grid columns from actual available container width in dp.
     * Targets ~260dp–320dp per video card so 1280x720, 1280x800, and 1920x1080 remain crisp and balanced.
     */
    fun calculateGridColumnsForWidthDp(contentWidthDp: Float, isLandscape: Boolean): Int {
        return when {
            !isLandscape -> when {
                contentWidthDp >= 780f -> 3
                contentWidthDp >= 480f -> 2
                else -> 1
            }

            else -> when {
                contentWidthDp >= 1240f -> 5
                contentWidthDp >= 920f -> 4
                contentWidthDp >= 600f -> 3
                contentWidthDp >= 400f -> 2
                else -> 1
            }
        }
    }

    /**
     * Home screen trending grid uses slightly denser 2-column minimum on portrait and scales up
     * smoothly to 3–5 columns on 1280x720, 1280x800, and 1920x1080 landscape screens.
     */
    fun calculateHomeTrendingColumnsForWidthDp(contentWidthDp: Float, isLandscape: Boolean): Int {
        val base = calculateGridColumnsForWidthDp(contentWidthDp, isLandscape)
        return base.coerceAtLeast(2)
    }
}
