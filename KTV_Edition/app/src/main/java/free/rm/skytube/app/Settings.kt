/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2019 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.app

import android.content.Context
import android.content.SharedPreferences
import free.rm.skytube.businessobjects.Logger
import free.rm.skytube.businessobjects.YouTube.VideoStream.VideoQuality
import free.rm.skytube.businessobjects.YouTube.VideoStream.VideoResolution
import java.util.Locale

/**
 * Lightweight KTV settings backed by standard Android SharedPreferences
 * (decoupled from androidx.preference).
 */
class Settings internal constructor(private val app: SkyTubeApp) {

    private fun getSharedPreferences(): SharedPreferences =
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getStr(stringResId: Int): String = app.getString(stringResId)

    val preferredContentCountry: String
        get() {
            val defaultCountryCode = Locale.getDefault().country
            val code = getSharedPreferences().getString(KEY_CONTENT_COUNTRY, "")
            Logger.i(this, "Default country code is %s - app selection: %s", defaultCountryCode, code)
            return if (!code.isNullOrEmpty()) code else defaultCountryCode
        }

    /**
     * Returns the stream selection policy tuned for KTV playback on ARMv7 set-top boxes:
     * allows video-only + audio merging up to 1080p, preferring best quality (H.264/MPEG-4 first).
     */
    val desiredVideoResolution: StreamSelectionPolicy
        get() {
            val prefs = getSharedPreferences()
            val maxResId = prefs.getString(KEY_MAX_RESOLUTION, VideoResolution.RES_1080P.id.toString())
            val minResId = prefs.getString(KEY_MIN_RESOLUTION, VideoResolution.RES_360P.id.toString())

            val maxResolution = VideoResolution.videoResIdToVideoResolution(maxResId)
            val minResolution = VideoResolution.videoResIdToVideoResolution(minResId)

            return StreamSelectionPolicy(true, maxResolution, minResolution, VideoQuality.BEST_QUALITY)
        }

    fun getDesiredVideoResolution(ignoredForDownload: Boolean): StreamSelectionPolicy =
        desiredVideoResolution

    companion object {
        private const val PREFS_NAME = "skytube_ktv_prefs"
        private const val KEY_CONTENT_COUNTRY = "ktv_content_country"
        private const val KEY_MAX_RESOLUTION = "ktv_max_resolution"
        private const val KEY_MIN_RESOLUTION = "ktv_min_resolution"
    }
}
