package com.github.libretube.ktv.ui

import android.app.Dialog
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import androidx.fragment.app.DialogFragment
import com.github.libretube.R
import com.github.libretube.databinding.DialogKtvQuickSearchBinding
import com.github.libretube.ui.activities.MainActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Touchscreen-optimized KTV song search dialog that appends karaoke/accompaniment suffixes
 * or launches curated KTV category queries directly into LibreTube's existing search results.
 */
class KtvQuickSearchDialog : DialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val binding = DialogKtvQuickSearchBinding.inflate(layoutInflater)

        fun launchSearch(suffix: String) {
            val base = binding.ktvQuickSearchInput.text?.toString()?.trim().orEmpty()
            val finalQuery = when {
                base.isNotEmpty() && suffix.isNotEmpty() -> "$base $suffix"
                base.isNotEmpty() -> base
                suffix.isNotEmpty() -> suffix
                else -> return
            }
            (activity as? MainActivity)?.submitKtvQuickSearch(finalQuery)
            dismiss()
        }

        fun launchPreset(query: String) {
            (activity as? MainActivity)?.submitKtvQuickSearch(query)
            dismiss()
        }

        binding.ktvQuickSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                launchSearch("KTV 伴奏")
                true
            } else {
                false
            }
        }

        binding.ktvSearchKtvBtn.setOnClickListener { launchSearch("KTV 伴奏") }
        binding.ktvSearchKaraokeBtn.setOnClickListener { launchSearch("Karaoke") }
        binding.ktvSearchMvBtn.setOnClickListener { launchSearch("") }
        binding.ktvSearchLiveBtn.setOnClickListener { launchSearch("Live") }

        binding.ktvPresetHotChip.setOnClickListener { launchPreset("热门 KTV 伴奏") }
        binding.ktvPresetMandarinChip.setOnClickListener { launchPreset("华语经典 KTV 伴奏") }
        binding.ktvPresetCantoneseChip.setOnClickListener { launchPreset("粤语金曲 KTV 伴奏") }
        binding.ktvPresetEnglishChip.setOnClickListener { launchPreset("Top Karaoke Hits Instrumental") }

        return MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ktv_quick_search_title)
            .setView(binding.root)
            .setNegativeButton(R.string.cancel, null)
            .create()
    }

    companion object {
        const val TAG = "KtvQuickSearchDialog"
    }
}
