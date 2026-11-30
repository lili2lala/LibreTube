package com.github.libretube.ktv.display

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.WindowManager
import androidx.media3.common.text.Cue
import com.github.libretube.R
import com.github.libretube.ktv.compat.KtvPlatformCompat
import com.github.libretube.ktv.compat.KtvPlatformCompatFactory
import com.github.libretube.ktv.manager.KtvPlaybackManager
import com.github.libretube.ktv.model.KtvDisplayResolution
import com.github.libretube.ktv.model.KtvDisplayStatus
import com.github.libretube.ktv.model.KtvPlaybackState
import com.github.libretube.ktv.presentation.PlaybackPresentation

/**
 * Monitors external HDMI displays via [DisplayManager] and manages [PlaybackPresentation]
 * connect, disconnect, reconnect, and system-default resolution hot-change transitions.
 *
 * When the device exposes no independent [DisplayManager.DISPLAY_CATEGORY_PRESENTATION] display
 * (for example, single-screen devices or hardware locked to HDMI mirroring), this controller
 * explicitly reports [KtvDisplayStatus.MIRRORING_ONLY_OR_UNAVAILABLE] with a clear limitation
 * notice rather than faking independent dual-screen output.
 */
class KtvDisplayController(
    private val activity: Activity,
    private val platformCompat: KtvPlatformCompat = KtvPlatformCompatFactory.create()
) {
    private val displayManager: DisplayManager? =
        activity.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var presentation: PlaybackPresentation? = null
    private var activeDisplayId: Int = Display.INVALID_DISPLAY
    private var activeResolution: KtvDisplayResolution? = null
    private var isStarted = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            Log.i(TAG, "Display added: id=$displayId")
            refreshPresentation()
        }

        override fun onDisplayRemoved(displayId: Int) {
            Log.i(TAG, "Display removed: id=$displayId")
            if (displayId == activeDisplayId) {
                dismissPresentationKeepingPlaybackAlive()
            }
            refreshPresentation()
        }

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == activeDisplayId) {
                val updatedDisplay = displayManager?.getDisplay(displayId)
                if (updatedDisplay != null && updatedDisplay.isValid) {
                    val newResolution = platformCompat.getDisplayResolution(updatedDisplay)
                    if (newResolution != activeResolution) {
                        Log.i(
                            TAG,
                            "HDMI display resolution updated to ${newResolution.formatWithRefreshRate()}"
                        )
                        activeResolution = newResolution
                        presentation?.applyDisplayResolution(newResolution)
                        reportConnected(updatedDisplay, newResolution)
                    }
                    return
                }
            }
            refreshPresentation()
        }
    }

    fun start() {
        if (isStarted) return
        isStarted = true
        displayManager?.registerDisplayListener(displayListener, mainHandler)
        refreshPresentation()
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        displayManager?.unregisterDisplayListener(displayListener)
        // Dismiss the Presentation window bound to this Activity token without stopping KtvPlaybackService.
        dismissPresentationKeepingPlaybackAlive()
    }

    fun onPlaybackStateUpdated(state: KtvPlaybackState) {
        if (state.displayStatus == KtvDisplayStatus.INDEPENDENT_HDMI_CONNECTED) {
            if (!state.hdmiOutputEnabled) {
                if (presentation != null) {
                    dismissPresentationKeepingPlaybackAlive()
                }
                return
            } else if (presentation == null && isStarted) {
                refreshPresentation()
            }
        }
        presentation?.renderState(state)
    }

    fun onCuesUpdated(cues: List<Cue>) {
        presentation?.renderCues(cues)
    }

    fun refreshPresentation() {
        val manager = displayManager
        if (manager == null) {
            reportMirroringOrUnavailable()
            return
        }

        val targetDisplay = platformCompat.findIndependentPresentationDisplay(manager)
        if (targetDisplay == null) {
            dismissPresentationKeepingPlaybackAlive()
            reportMirroringOrUnavailable()
            return
        }

        val resolution = platformCompat.getDisplayResolution(targetDisplay)

        // External HDMI hardware is connected, but the user toggled HDMI screen output OFF.
        if (!KtvPlaybackManager.state.value.hdmiOutputEnabled) {
            dismissPresentationKeepingPlaybackAlive()
            reportConnected(targetDisplay, resolution)
            return
        }

        // Reuse existing Presentation if already showing on the same display.
        if (presentation != null && presentation?.isShowing == true && activeDisplayId == targetDisplay.displayId) {
            if (resolution != activeResolution) {
                activeResolution = resolution
                presentation?.applyDisplayResolution(resolution)
            }
            presentation?.renderState(KtvPlaybackManager.state.value)
            presentation?.renderCues(KtvPlaybackManager.currentCues.value)
            reportConnected(targetDisplay, resolution)
            return
        }

        dismissPresentationKeepingPlaybackAlive()

        if (activity.isFinishing || activity.isDestroyed) return

        try {
            val newPresentation = PlaybackPresentation(activity, targetDisplay, platformCompat)
            newPresentation.show()
            newPresentation.applyDisplayResolution(resolution)
            newPresentation.renderState(KtvPlaybackManager.state.value)
            newPresentation.renderCues(KtvPlaybackManager.currentCues.value)
            presentation = newPresentation
            activeDisplayId = targetDisplay.displayId
            activeResolution = resolution
            reportConnected(targetDisplay, resolution)
        } catch (e: WindowManager.InvalidDisplayException) {
            Log.w(TAG, "External HDMI display became invalid before Presentation could attach", e)
            dismissPresentationKeepingPlaybackAlive()
            reportMirroringOrUnavailable()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show HDMI PlaybackPresentation", e)
            dismissPresentationKeepingPlaybackAlive()
            reportMirroringOrUnavailable()
        }
    }

    private fun dismissPresentationKeepingPlaybackAlive() {
        presentation?.let { existing ->
            runCatching { existing.detachSurface() }
            runCatching {
                if (existing.isShowing) existing.dismiss()
            }
        }
        presentation = null
        activeDisplayId = Display.INVALID_DISPLAY
        activeResolution = null
    }

    private fun reportConnected(display: Display, resolution: KtvDisplayResolution) {
        val name = display.name?.takeIf { it.isNotBlank() } ?: "HDMI #${display.displayId}"
        KtvPlaybackManager.updateDisplayStatus(
            status = KtvDisplayStatus.INDEPENDENT_HDMI_CONNECTED,
            displayName = name,
            resolution = resolution,
            limitationMessage = null
        )
    }

    private fun reportMirroringOrUnavailable() {
        KtvPlaybackManager.updateDisplayStatus(
            status = KtvDisplayStatus.MIRRORING_ONLY_OR_UNAVAILABLE,
            displayName = null,
            resolution = null,
            limitationMessage = activity.getString(R.string.ktv_display_mirroring_limitation)
        )
    }

    companion object {
        private const val TAG = "KtvDisplayController"
    }
}
