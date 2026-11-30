package com.github.libretube.ktv.ui

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.github.libretube.R

/**
 * Manages in-app KTV language selection and persistence using AndroidX [AppCompatDelegate]
 * per-app locales, ensuring instant localized UI updates across Android versions without
 * interrupting active playback or HDMI dual-screen output.
 */
object KtvLanguageManager {

    private const val PREFS_NAME = "libretube_ktv_prefs"
    private const val KEY_APP_LANGUAGE_TAG = "ktv_app_language_tag"

    const val TAG_SYSTEM = ""

    data class LanguageOption(
        val languageTag: String,
        val nativeLabel: String,
        val secondaryLabel: String,
        @DrawableRes val flagResId: Int,
        val isSystemDefault: Boolean = false
    )

    fun getSupportedLanguages(context: Context): List<LanguageOption> = listOf(
        LanguageOption(
            languageTag = TAG_SYSTEM,
            nativeLabel = context.getString(R.string.ktv_language_system),
            secondaryLabel = "Auto",
            flagResId = R.drawable.ic_ktv_language,
            isSystemDefault = true
        ),
        LanguageOption("zh-CN", "简体中文", "Chinese (Simplified)", R.drawable.ic_flag_cn),
        LanguageOption("zh-TW", "繁體中文", "Chinese (Traditional)", R.drawable.ic_flag_tw),
        LanguageOption("en", "English", "English", R.drawable.ic_flag_us),
        LanguageOption("ja", "日本語", "Japanese", R.drawable.ic_flag_jp),
        LanguageOption("ko", "한국어", "Korean", R.drawable.ic_flag_kr),
        LanguageOption("ms", "Bahasa Melayu", "Malay", R.drawable.ic_flag_my),
        LanguageOption("th", "ไทย", "Thai", R.drawable.ic_flag_th),
        LanguageOption("vi", "Tiếng Việt", "Vietnamese", R.drawable.ic_flag_vn),
        LanguageOption("es", "Español", "Spanish", R.drawable.ic_flag_es),
        LanguageOption("fr", "Français", "French", R.drawable.ic_flag_fr),
        LanguageOption("de", "Deutsch", "German", R.drawable.ic_flag_de)
    )

    fun getSavedLanguageTag(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_APP_LANGUAGE_TAG, TAG_SYSTEM).orEmpty()
    }

    fun applySavedLanguage(context: Context) {
        val savedTag = getSavedLanguageTag(context)
        val desired = if (savedTag.isBlank()) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(savedTag)
        }
        val current = AppCompatDelegate.getApplicationLocales()
        if (current.toLanguageTags() != desired.toLanguageTags()) {
            AppCompatDelegate.setApplicationLocales(desired)
        }
    }

    fun setLanguage(context: Context, languageTag: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_APP_LANGUAGE_TAG, languageTag).apply()

        val desired = if (languageTag.isBlank()) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(languageTag)
        }
        AppCompatDelegate.setApplicationLocales(desired)
    }
}
