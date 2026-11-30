package com.github.libretube.ktv.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.Window
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.R
import com.github.libretube.databinding.DialogKtvLanguagePickerBinding
import com.github.libretube.databinding.ItemKtvLanguageOptionBinding

/**
 * Popup dialog showing country flags for all supported in-app KTV languages.
 */
object KtvLanguagePickerDialog {

    fun show(activity: Activity) {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val binding = DialogKtvLanguagePickerBinding.inflate(LayoutInflater.from(activity))
        dialog.setContentView(binding.root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val maxWidthPx = (activity.resources.displayMetrics.widthPixels * 0.88f).toInt()
                .coerceAtMost((620 * activity.resources.displayMetrics.density).toInt())
            setLayout(maxWidthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        val currentTag = KtvLanguageManager.getSavedLanguageTag(activity)
        val options = KtvLanguageManager.getSupportedLanguages(activity)
        val spanCount = if (activity.resources.configuration.screenWidthDp >= 600) 2 else 1

        binding.rvLanguageOptions.layoutManager = GridLayoutManager(activity, spanCount)
        binding.rvLanguageOptions.adapter = LanguageOptionAdapter(
            options = options,
            selectedTag = currentTag,
            onOptionSelected = { option ->
                dialog.dismiss()
                if (option.languageTag != currentTag) {
                    KtvLanguageManager.setLanguage(activity, option.languageTag)
                }
            }
        )

        binding.btnCloseLanguageDialog.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private class LanguageOptionAdapter(
        private val options: List<KtvLanguageManager.LanguageOption>,
        private val selectedTag: String,
        private val onOptionSelected: (KtvLanguageManager.LanguageOption) -> Unit
    ) : RecyclerView.Adapter<LanguageOptionAdapter.ViewHolder>() {

        class ViewHolder(val binding: ItemKtvLanguageOptionBinding) :
            RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemKtvLanguageOptionBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return ViewHolder(binding)
        }

        override fun getItemCount(): Int = options.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = options[position]
            val context = holder.binding.root.context
            val isSelected = item.languageTag.equals(selectedTag, ignoreCase = true)

            holder.binding.ivLanguageFlag.setImageResource(item.flagResId)
            if (item.isSystemDefault) {
                holder.binding.ivLanguageFlag.setColorFilter(
                    ContextCompat.getColor(context, R.color.ktv_accent_secondary)
                )
            } else {
                holder.binding.ivLanguageFlag.clearColorFilter()
            }

            holder.binding.tvLanguageNative.text = item.nativeLabel
            holder.binding.tvLanguageSecondary.text = item.secondaryLabel
            holder.binding.tvLanguageSelectedBadge.isVisible = isSelected
            holder.binding.cardLanguageOption.setBackgroundResource(
                if (isSelected) R.drawable.bg_ktv_queue_item_playing else R.drawable.bg_ktv_queue_item
            )

            holder.binding.cardLanguageOption.setOnClickListener {
                onOptionSelected(item)
            }
        }
    }
}
