package com.github.libretube.ktv.ui

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.github.libretube.R
import com.github.libretube.ktv.audio.KtvAudioChannelMode
import com.github.libretube.ktv.model.KtvHdmiResizeMode
import com.github.libretube.ktv.model.KtvPlaybackState
import com.github.libretube.ktv.model.KtvPlayerStatus
import java.util.Locale

/**
 * Shared formatting helpers for KTV touchscreen controls (time, audio mode, HDMI scaling, status).
 */
object KtvUiFormatters {

    fun formatTimeMs(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    @StringRes
    fun audioModeLabelRes(mode: KtvAudioChannelMode): Int = when (mode) {
        KtvAudioChannelMode.STEREO -> R.string.ktv_audio_stereo
        KtvAudioChannelMode.VOCAL_REDUCE -> R.string.ktv_audio_vocal_reduce
        KtvAudioChannelMode.LEFT_ONLY -> R.string.ktv_audio_left_only
        KtvAudioChannelMode.RIGHT_ONLY -> R.string.ktv_audio_right_only
    }

    @StringRes
    fun hdmiScaleLabelRes(mode: KtvHdmiResizeMode): Int = when (mode) {
        KtvHdmiResizeMode.FIT -> R.string.ktv_hdmi_fit
        KtvHdmiResizeMode.ZOOM -> R.string.ktv_hdmi_zoom
    }

    @DrawableRes
    fun hdmiScaleIconRes(mode: KtvHdmiResizeMode): Int = when (mode) {
        KtvHdmiResizeMode.FIT -> R.drawable.ic_resize_mode_fit
        KtvHdmiResizeMode.ZOOM -> R.drawable.ic_resize_mode_zoom
    }

    fun formatMetaStatus(context: Context, state: KtvPlaybackState): String {
        val current = state.currentVideo
        return when (state.playerStatus) {
            KtvPlayerStatus.LOADING -> context.getString(R.string.ktv_status_loading)
            KtvPlayerStatus.PLAYING -> current?.uploaderName?.ifBlank {
                context.getString(R.string.ktv_status_playing)
            } ?: context.getString(R.string.ktv_status_playing)
            KtvPlayerStatus.PAUSED -> context.getString(R.string.ktv_status_paused)
            KtvPlayerStatus.ERROR -> {
                val errText = state.errorMessage ?: context.getString(R.string.unknown_error)
                val countdown = state.errorCountdownSeconds
                if (countdown != null) {
                    context.getString(R.string.ktv_error_auto_skip_countdown, errText, countdown)
                } else {
                    context.getString(R.string.ktv_status_error, errText)
                }
            }
            KtvPlayerStatus.IDLE, KtvPlayerStatus.ENDED -> context.getString(R.string.ktv_tap_video_to_start)
        }
    }

    fun formatPitchSemitones(context: Context, semitones: Int): String = when {
        semitones > 0 -> context.getString(R.string.ktv_pitch_positive, semitones)
        semitones < 0 -> context.getString(R.string.ktv_pitch_negative, semitones)
        else -> context.getString(R.string.ktv_pitch_original)
    }

    fun formatSpeed(speed: Float): String {
        val raw = String.format(Locale.US, "%.2fx", speed)
        return when {
            raw.endsWith(".00x") -> raw.replace(".00x", ".0x")
            raw.endsWith("0x") -> raw.replace("0x", "x")
            else -> raw
        }
    }
}
