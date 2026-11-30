package free.rm.skytube.ktv.display

/**
 * Pure Kotlin display descriptor decoupled from android.view.Display so display selection
 * and single/dual-screen fallback rules are fully testable on the JVM.
 */
data class DisplayDescriptor(
    val displayId: Int,
    val name: String,
    val widthPx: Int,
    val heightPx: Int,
    val isValid: Boolean,
    val isStateOff: Boolean,
    val isPrivate: Boolean,
    val isPresentationCategory: Boolean
) {
    val pixelArea: Long
        get() = widthPx.toLong() * heightPx.toLong()

    val resolutionText: String
        get() = if (widthPx > 0 && heightPx > 0) "${widthPx}×${heightPx}" else ""
}

/**
 * Selects the best secondary HDMI presentation display across Android 5–9 set-top box firmwares.
 *
 * Strategy:
 * 1. Prefer displays officially reported under DisplayManager.DISPLAY_CATEGORY_PRESENTATION
 *    (excluding the primary VGA display, invalid displays, and powered-off displays).
 * 2. Fallback for older RK3288 / HiSilicon / Allwinner Android 5–7 ROMs that omit
 *    FLAG_PRESENTATION on secondary HDMI displays: pick a valid, non-primary, non-private,
 *    powered-on display from the full display list (preferring the largest resolution).
 * 3. Return null if no secondary display is available so the app runs safely in VGA single-screen mode.
 */
object DisplaySelectionHelper {

    fun selectSecondaryDisplay(
        presentationDisplays: List<DisplayDescriptor>,
        allDisplays: List<DisplayDescriptor>,
        primaryDisplayId: Int
    ): DisplayDescriptor? {
        val presentationCandidate = presentationDisplays
            .filter { it.displayId != primaryDisplayId && it.isValid && !it.isStateOff }
            .maxByOrNull { it.pixelArea }
        if (presentationCandidate != null) {
            return presentationCandidate
        }

        // Secondary fallback for quirky ARMv7 box ROMs that omit DISPLAY_CATEGORY_PRESENTATION
        return allDisplays
            .filter {
                it.displayId != primaryDisplayId &&
                    it.isValid &&
                    !it.isStateOff &&
                    !it.isPrivate
            }
            .maxByOrNull { it.pixelArea }
    }

    fun formatResolution(widthPx: Int, heightPx: Int): String {
        return if (widthPx > 0 && heightPx > 0) "${widthPx}×${heightPx}" else ""
    }
}
