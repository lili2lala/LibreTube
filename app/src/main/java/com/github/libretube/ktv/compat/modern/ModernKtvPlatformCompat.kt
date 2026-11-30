package com.github.libretube.ktv.compat.modern

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.github.libretube.ktv.compat.KtvPlatformCompat
import com.github.libretube.ktv.model.KtvDisplayResolution

/**
 * Android 8.0+ (API 26–28+ "modern") implementation of [KtvPlatformCompat].
 */
@RequiresApi(Build.VERSION_CODES.O)
class ModernKtvPlatformCompat : KtvPlatformCompat {
    override val variantLabel: String = "modern (API ${Build.VERSION.SDK_INT})"

    override fun ensureNotificationChannel(
        context: Context,
        channelId: String,
        name: String,
        description: String
    ) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (manager.getNotificationChannel(channelId) != null) return

        val channel = NotificationChannel(
            channelId,
            name,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            this.description = description
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    override fun startKtvService(context: Context, intent: Intent) {
        ContextCompat.startForegroundService(context, intent)
    }

    override fun startForegroundPlayback(
        service: Service,
        notificationId: Int,
        notification: Notification
    ) {
        val foregroundType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(service, notificationId, notification, foregroundType)
    }

    override fun findIndependentPresentationDisplay(displayManager: DisplayManager): Display? {
        val presentationDisplays =
            displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        return presentationDisplays.firstOrNull { display ->
            display.displayId != Display.DEFAULT_DISPLAY && display.isValid
        }
    }

    override fun supportsHdr(context: Context): Boolean {
        return runCatching {
            ContextCompat.getDisplayOrDefault(context).isHdr
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    override fun getDisplayResolution(display: Display): KtvDisplayResolution {
        val metrics = DisplayMetrics()
        display.getRealMetrics(metrics)

        val mode = display.mode
        val widthPx = mode?.physicalWidth?.takeIf { it > 0 } ?: metrics.widthPixels
        val heightPx = mode?.physicalHeight?.takeIf { it > 0 } ?: metrics.heightPixels
        val refreshRate = mode?.refreshRate?.takeIf { it > 0f } ?: display.refreshRate
        val densityDpi = metrics.densityDpi.takeIf { it > 0 } ?: DisplayMetrics.DENSITY_DEFAULT

        return KtvDisplayResolution(
            widthPx = widthPx,
            heightPx = heightPx,
            refreshRateHz = refreshRate,
            densityDpi = densityDpi
        )
    }

    @Suppress("DEPRECATION")
    override fun getActivityWindowResolution(activity: Activity): KtvDisplayResolution {
        val resMetrics = activity.resources.displayMetrics
        val densityDpi = resMetrics.densityDpi.takeIf { it > 0 } ?: DisplayMetrics.DENSITY_DEFAULT

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = activity.windowManager.currentWindowMetrics.bounds
            val refreshRate = runCatching { activity.display?.refreshRate ?: 60f }.getOrDefault(60f)
            if (bounds.width() > 0 && bounds.height() > 0) {
                return KtvDisplayResolution(
                    widthPx = bounds.width(),
                    heightPx = bounds.height(),
                    refreshRateHz = refreshRate,
                    densityDpi = densityDpi
                )
            }
        }

        val display = ContextCompat.getDisplayOrDefault(activity)
        val realMetrics = DisplayMetrics()
        display.getRealMetrics(realMetrics)
        return KtvDisplayResolution(
            widthPx = realMetrics.widthPixels.takeIf { it > 0 } ?: resMetrics.widthPixels,
            heightPx = realMetrics.heightPixels.takeIf { it > 0 } ?: resMetrics.heightPixels,
            refreshRateHz = display.refreshRate,
            densityDpi = realMetrics.densityDpi.takeIf { it > 0 } ?: densityDpi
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
            // 0 = honor the external HDMI display's system-default resolution and refresh mode.
            preferredDisplayModeId = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsControllerCompat(window, window.decorView).apply {
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        } else {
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
}
