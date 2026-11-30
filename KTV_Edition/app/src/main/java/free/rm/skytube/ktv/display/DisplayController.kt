package free.rm.skytube.ktv.display

import android.app.Activity
import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.WindowManager
import com.google.android.exoplayer2.ui.PlayerView
import free.rm.skytube.businessobjects.Logger
import free.rm.skytube.ktv.playback.PlaybackState

/**
 * Dual-screen VGA + HDMI Display Controller for Android 5–9 (API 21–28) set-top boxes.
 *
 * Responsibilities:
 * - Discovers secondary HDMI displays via DisplayManager (with fallback for older box ROMs).
 * - Safely reads display resolution on API 21–22 (getRealSize) and API 23+ (Display.getMode)
 *   without ever modifying system resolution.
 * - Listens to HDMI hot-plug events (add / remove / change) and seamlessly switches the
 *   ExoPlayer video output target between HdmiPresentation and VGA single-screen mode without
 *   crashing or interrupting playback.
 */
class DisplayController(
    private val activity: Activity,
    private val listener: Listener
) {
    sealed class OutputMode {
        data class VgaSingleScreen(
            val primaryResolution: String
        ) : OutputMode()

        data class HdmiDualScreen(
            val displayId: Int,
            val displayName: String,
            val hdmiResolution: String,
            val hdmiPlayerView: PlayerView
        ) : OutputMode()
    }

    interface Listener {
        fun onOutputModeChanged(mode: OutputMode, isHotPlugEvent: Boolean)
    }

    private val displayManager = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var activePresentation: HdmiPresentation? = null
    private var activeHdmiDisplayId: Int = Display.INVALID_DISPLAY
    private var currentMode: OutputMode? = null
    private var latestPlaybackState: PlaybackState = PlaybackState.IDLE
    private var isStarted: Boolean = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            Logger.i(this@DisplayController, "Display added: id=$displayId")
            refreshDisplays(isHotPlugEvent = true)
        }

        override fun onDisplayRemoved(displayId: Int) {
            Logger.i(this@DisplayController, "Display removed: id=$displayId")
            refreshDisplays(isHotPlugEvent = true)
        }

        override fun onDisplayChanged(displayId: Int) {
            Logger.d(this@DisplayController, "Display changed: id=$displayId")
            refreshDisplays(isHotPlugEvent = false)
        }
    }

    fun start() {
        if (isStarted) {
            refreshDisplays(isHotPlugEvent = false)
            return
        }
        isStarted = true
        displayManager.registerDisplayListener(displayListener, mainHandler)
        refreshDisplays(isHotPlugEvent = false)
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        try {
            displayManager.unregisterDisplayListener(displayListener)
        } catch (e: Exception) {
            Logger.e(this, "Error unregistering DisplayListener: ${e.message}", e)
        }
        dismissActivePresentation()
        currentMode = null
    }

    fun updatePlaybackState(playbackState: PlaybackState) {
        latestPlaybackState = playbackState
        activePresentation?.updatePlaybackState(playbackState)
    }

    fun manualRescan(): OutputMode {
        refreshDisplays(isHotPlugEvent = true)
        return currentMode ?: OutputMode.VgaSingleScreen(readPrimaryResolution())
    }

    private fun refreshDisplays(isHotPlugEvent: Boolean) {
        if (!isStarted || activity.isFinishing || activity.isDestroyed) {
            return
        }

        val primaryDisplayId = resolvePrimaryDisplayId()
        val presentationDisplays = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        val allDisplays = displayManager.displays

        val presentationDescriptors = presentationDisplays.map { toDescriptor(it, isPresentationCategory = true) }
        val allDescriptors = allDisplays.map { toDescriptor(it, isPresentationCategory = false) }

        val selectedDescriptor = DisplaySelectionHelper.selectSecondaryDisplay(
            presentationDisplays = presentationDescriptors,
            allDisplays = allDescriptors,
            primaryDisplayId = primaryDisplayId
        )

        if (selectedDescriptor == null) {
            fallbackToVgaSingleScreen(isHotPlugEvent)
            return
        }

        val targetDisplay = allDisplays.firstOrNull { it.displayId == selectedDescriptor.displayId }
            ?: presentationDisplays.firstOrNull { it.displayId == selectedDescriptor.displayId }

        if (targetDisplay == null || !targetDisplay.isValid) {
            fallbackToVgaSingleScreen(isHotPlugEvent)
            return
        }

        // Reuse existing Presentation if same HDMI display is still active and showing
        val existing = activePresentation
        if (existing != null && existing.isShowing && activeHdmiDisplayId == targetDisplay.displayId) {
            val playerView = existing.getPlayerView()
            if (playerView != null) {
                val updatedMode = OutputMode.HdmiDualScreen(
                    displayId = targetDisplay.displayId,
                    displayName = selectedDescriptor.name,
                    hdmiResolution = selectedDescriptor.resolutionText,
                    hdmiPlayerView = playerView
                )
                if (currentMode != updatedMode) {
                    currentMode = updatedMode
                    listener.onOutputModeChanged(updatedMode, isHotPlugEvent)
                }
                return
            }
        }

        // Switch to new HDMI Presentation safely
        dismissActivePresentation()
        val presentation = HdmiPresentation(activity, targetDisplay)
        presentation.setOnDismissListener {
            if (activePresentation === presentation) {
                activePresentation = null
                activeHdmiDisplayId = Display.INVALID_DISPLAY
                if (isStarted && !activity.isFinishing && !activity.isDestroyed) {
                    mainHandler.post {
                        refreshDisplays(isHotPlugEvent = true)
                    }
                }
            }
        }

        try {
            presentation.show()
            presentation.updatePlaybackState(latestPlaybackState)
            val hdmiPlayerView = presentation.getPlayerView()
            if (hdmiPlayerView == null) {
                Logger.e(this, "HdmiPresentation showed but PlayerView was null; falling back to VGA.")
                presentation.dismiss()
                fallbackToVgaSingleScreen(isHotPlugEvent)
                return
            }
            activePresentation = presentation
            activeHdmiDisplayId = targetDisplay.displayId

            val hdmiMode = OutputMode.HdmiDualScreen(
                displayId = targetDisplay.displayId,
                displayName = selectedDescriptor.name,
                hdmiResolution = selectedDescriptor.resolutionText,
                hdmiPlayerView = hdmiPlayerView
            )
            val changed = currentMode != hdmiMode
            currentMode = hdmiMode
            if (changed) {
                listener.onOutputModeChanged(hdmiMode, isHotPlugEvent)
            }
        } catch (e: WindowManager.InvalidDisplayException) {
            Logger.e(this, "Invalid HDMI display on show(): ${e.message}", e)
            safeDismiss(presentation)
            fallbackToVgaSingleScreen(isHotPlugEvent)
        } catch (e: WindowManager.BadTokenException) {
            Logger.e(this, "BadTokenException showing HdmiPresentation: ${e.message}", e)
            safeDismiss(presentation)
            fallbackToVgaSingleScreen(isHotPlugEvent)
        } catch (e: Exception) {
            Logger.e(this, "Unexpected error showing HdmiPresentation: ${e.message}", e)
            safeDismiss(presentation)
            fallbackToVgaSingleScreen(isHotPlugEvent)
        }
    }

    private fun fallbackToVgaSingleScreen(isHotPlugEvent: Boolean) {
        dismissActivePresentation()
        val vgaMode = OutputMode.VgaSingleScreen(readPrimaryResolution())
        val changed = currentMode !is OutputMode.VgaSingleScreen || currentMode != vgaMode
        currentMode = vgaMode
        if (changed) {
            listener.onOutputModeChanged(vgaMode, isHotPlugEvent)
        }
    }

    private fun dismissActivePresentation() {
        val presentation = activePresentation
        activePresentation = null
        activeHdmiDisplayId = Display.INVALID_DISPLAY
        if (presentation != null) {
            safeDismiss(presentation)
        }
    }

    private fun safeDismiss(presentation: HdmiPresentation) {
        try {
            presentation.getPlayerView()?.player = null
            if (presentation.isShowing) {
                presentation.dismiss()
            }
        } catch (e: Exception) {
            Logger.e(this, "Error dismissing HdmiPresentation: ${e.message}", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolvePrimaryDisplayId(): Int {
        return try {
            activity.windowManager?.defaultDisplay?.displayId ?: Display.DEFAULT_DISPLAY
        } catch (_: Exception) {
            Display.DEFAULT_DISPLAY
        }
    }

    @Suppress("DEPRECATION")
    private fun readPrimaryResolution(): String {
        return try {
            val display = activity.windowManager?.defaultDisplay ?: return ""
            val (w, h) = readDisplaySize(display)
            DisplaySelectionHelper.formatResolution(w, h)
        } catch (_: Exception) {
            ""
        }
    }

    private fun toDescriptor(display: Display, isPresentationCategory: Boolean): DisplayDescriptor {
        val (width, height) = readDisplaySize(display)
        val isPrivate = (display.flags and Display.FLAG_PRIVATE) != 0
        val isStateOff = display.state == Display.STATE_OFF
        return DisplayDescriptor(
            displayId = display.displayId,
            name = display.name ?: "Display ${display.displayId}",
            widthPx = width,
            heightPx = height,
            isValid = display.isValid,
            isStateOff = isStateOff,
            isPrivate = isPrivate,
            isPresentationCategory = isPresentationCategory
        )
    }

    /**
     * Reads display physical resolution compatibly across Android 5–9:
     * - API 23+ (Android 6–9): uses Display.getMode() physical dimensions
     * - API 21–22 (Android 5, e.g. RK3288): uses Display.getRealSize()
     */
    @Suppress("DEPRECATION")
    private fun readDisplaySize(display: Display): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val mode = display.mode
                if (mode != null && mode.physicalWidth > 0 && mode.physicalHeight > 0) {
                    return Pair(mode.physicalWidth, mode.physicalHeight)
                }
            } catch (_: Exception) {
                // Fall through to getRealSize
            }
        }
        val size = Point()
        try {
            display.getRealSize(size)
            if (size.x > 0 && size.y > 0) {
                return Pair(size.x, size.y)
            }
        } catch (_: Exception) {
            // Fall through to getSize
        }
        try {
            display.getSize(size)
        } catch (_: Exception) {
            return Pair(0, 0)
        }
        return Pair(size.x, size.y)
    }
}
