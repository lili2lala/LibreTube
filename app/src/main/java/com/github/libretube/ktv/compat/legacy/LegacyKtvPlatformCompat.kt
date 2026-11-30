package com.github.libretube.ktv.compat.legacy

import android.app.Activity
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Point
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.view.View
import android.view.Window
import android.view.WindowManager
import com.github.libretube.ktv.compat.KtvPlatformCompat
import com.github.libretube.ktv.model.KtvDisplayResolution

/**
 * Android 5.0–7.0 (API 21–25 "legacy") implementation of [KtvPlatformCompat].
 */
class LegacyKtvPlatformCompat : KtvPlatformCompat {
    override val variantLabel: String = "legacy (API ${Build.VERSION.SDK_INT})"

    override fun ensureNotificationChannel(
        context: Context,
        channelId: String,
        name: String,
        description: String
    ) {
        // Notification channels do not exist prior to Android 8.0 (API 26).
    }

    override fun startKtvService(context: Context, intent: Intent) {
        context.startService(intent)
    }

    override fun startForegroundPlayback(
        service: Service,
        notificationId: Int,
        notification: Notification
    ) {
        service.startForeground(notificationId, notification)
    }

    override fun findIndependentPresentationDisplay(displayManager: DisplayManager): Display? {
        val presentationDisplays =
            displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        return presentationDisplays.firstOrNull { display ->
            display.displayId != Display.DEFAULT_DISPLAY && display.isValid
        }
    }

    @Suppress("DEPRECATION")
    override fun supportsHdr(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        return runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            wm?.defaultDisplay?.isHdr == true
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    override fun getDisplayResolution(display: Display): KtvDisplayResolution {
        val metrics = DisplayMetrics()
        display.getRealMetrics(metrics)
        val size = Point()
        display.getRealSize(size)

        val widthPx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            display.mode?.physicalWidth?.takeIf { it > 0 } ?: size.x
        } else {
            size.x
        }
        val heightPx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            display.mode?.physicalHeight?.takeIf { it > 0 } ?: size.y
        } else {
            size.y
        }
        val refreshRate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            display.mode?.refreshRate?.takeIf { it > 0f } ?: display.refreshRate
        } else {
            display.refreshRate
        }

        return KtvDisplayResolution(
            widthPx = widthPx.takeIf { it > 0 } ?: metrics.widthPixels,
            heightPx = heightPx.takeIf { it > 0 } ?: metrics.heightPixels,
            refreshRateHz = refreshRate,
            densityDpi = metrics.densityDpi.takeIf { it > 0 } ?: DisplayMetrics.DENSITY_DEFAULT
        )
    }

    @Suppress("DEPRECATION")
    override fun getActivityWindowResolution(activity: Activity): KtvDisplayResolution {
        val wm = activity.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val display = wm?.defaultDisplay
        if (display != null) {
            return getDisplayResolution(display)
        }
        val resMetrics = activity.resources.displayMetrics
        return KtvDisplayResolution(
            widthPx = resMetrics.widthPixels,
            heightPx = resMetrics.heightPixels,
            refreshRateHz = 60f,
            densityDpi = resMetrics.densityDpi.takeIf { it > 0 } ?: DisplayMetrics.DENSITY_DEFAULT
        )
    }

    @Suppress("DEPRECATION")
    override fun applyFullscreenPresentationWindow(window: Window) {
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_FULLSCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        )
        window.attributes = window.attributes.apply {
            width = WindowManager.LayoutParams.MATCH_PARENT
            height = WindowManager.LayoutParams.MATCH_PARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                // 0 = honor the HDMI display's system-default resolution/mode.
                preferredDisplayModeId = 0
            }
        }
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
    }
}
