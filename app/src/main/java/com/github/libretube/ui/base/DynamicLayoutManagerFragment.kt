package com.github.libretube.ui.base

import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import androidx.annotation.LayoutRes
import androidx.fragment.app.Fragment
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.ktv.manager.KtvPlaybackManager
import com.github.libretube.ktv.model.KtvLayoutMetrics

abstract class DynamicLayoutManagerFragment(@LayoutRes layoutResId: Int) : Fragment(layoutResId) {
    private var lastAppliedGridItems: Int = -1
    private var layoutChangeListener: View.OnLayoutChangeListener? = null

    abstract fun setLayoutManagers(gridItems: Int)

    private fun getGridItemsCount(orientation: Int, availableWidthPx: Int = 0): Int {
        val prefKey = when (orientation) {
            Configuration.ORIENTATION_PORTRAIT -> PreferenceKeys.GRID_COLUMNS_PORTRAIT
            else -> PreferenceKeys.GRID_COLUMNS_LANDSCAPE
        }

        // Honor explicit numeric user overrides in Appearance settings; otherwise auto-adapt
        // smoothly to VGA resolution (1280x720, 1280x800, 1920x1080) and side-pane width.
        val configured = PreferenceHelper.getString(prefKey, "auto").toIntOrNull()
        if (configured != null && configured > 0) {
            return configured
        }

        val isLandscape = orientation == Configuration.ORIENTATION_LANDSCAPE
        val density = resources.displayMetrics.density.coerceAtLeast(0.75f)
        val widthDp = when {
            availableWidthPx > 0 -> availableWidthPx / density
            KtvPlaybackManager.state.value.vgaScreenProfile != null ->
                KtvPlaybackManager.state.value.vgaScreenProfile!!.browseContentWidthDp
            else -> resources.configuration.screenWidthDp.toFloat()
        }

        return KtvLayoutMetrics.calculateGridColumnsForWidthDp(widthDp, isLandscape)
    }

    private fun applyGridColumnsIfChanged(orientation: Int, availableWidthPx: Int) {
        val columns = getGridItemsCount(orientation, availableWidthPx)
        if (columns != lastAppliedGridItems) {
            lastAppliedGridItems = columns
            setLayoutManagers(columns)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        val widthPx = view?.width ?: 0
        applyGridColumnsIfChanged(newConfig.orientation, widthPx)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        lastAppliedGridItems = -1
        applyGridColumnsIfChanged(resources.configuration.orientation, view.width)

        val listener = View.OnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ ->
            val newWidth = right - left
            val oldWidth = oldRight - oldLeft
            if (newWidth > 0 && newWidth != oldWidth) {
                applyGridColumnsIfChanged(resources.configuration.orientation, newWidth)
            }
        }
        layoutChangeListener = listener
        view.addOnLayoutChangeListener(listener)
    }

    override fun onDestroyView() {
        layoutChangeListener?.let { view?.removeOnLayoutChangeListener(it) }
        layoutChangeListener = null
        lastAppliedGridItems = -1
        super.onDestroyView()
    }
}
