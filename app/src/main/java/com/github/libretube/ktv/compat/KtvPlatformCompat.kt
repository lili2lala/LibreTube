package com.github.libretube.ktv.compat

import android.app.Activity
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Window
import com.github.libretube.ktv.compat.legacy.LegacyKtvPlatformCompat
import com.github.libretube.ktv.compat.modern.ModernKtvPlatformCompat
import com.github.libretube.ktv.model.KtvDisplayResolution

/**
 * Platform compatibility contract isolating Android 8.0+ (API 26+, "modern") and
 * Android 5.0–7.0 (API 21–25, "legacy") system API differences for KTV dual-screen playback,
 * VGA window sizing, and HDMI fullscreen system-default resolution adaptation.
 */
interface KtvPlatformCompat {
    val variantLabel: String

    fun ensureNotificationChannel(context: Context, channelId: String, name: String, description: String)

    fun startKtvService(context: Context, intent: Intent)

    fun startForegroundPlayback(service: Service, notificationId: Int, notification: Notification)

    fun findIndependentPresentationDisplay(displayManager: DisplayManager): Display?

    fun supportsHdr(context: Context): Boolean

    /**
     * Reads the native/system-default physical resolution and refresh rate of a [Display] (HDMI or VGA).
     */
    fun getDisplayResolution(display: Display): KtvDisplayResolution

    /**
     * Reads the current window dimensions and DPI for the VGA touchscreen [Activity].
     */
    fun getActivityWindowResolution(activity: Activity): KtvDisplayResolution

    /**
     * Configures an HDMI [android.app.Presentation] window for true edge-to-edge fullscreen output
     * while honoring the external display's system-default mode/resolution (`preferredDisplayModeId = 0`).
     */
    fun applyFullscreenPresentationWindow(window: Window)
}

object KtvPlatformCompatFactory {
    fun create(): KtvPlatformCompat {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ModernKtvPlatformCompat()
        } else {
            LegacyKtvPlatformCompat()
        }
    }
}
