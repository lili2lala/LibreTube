package com.github.libretube.ktv.presentation

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Display
import android.view.Surface
import android.view.TextureView
import android.view.Window
import androidx.core.view.isVisible
import androidx.media3.common.text.Cue
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.github.libretube.R
import com.github.libretube.databinding.LayoutKtvPresentationBinding
import com.github.libretube.ktv.compat.KtvPlatformCompat
import com.github.libretube.ktv.compat.KtvPlatformCompatFactory
import com.github.libretube.ktv.manager.KtvPlaybackManager
import com.github.libretube.ktv.model.KtvDisplayResolution
import com.github.libretube.ktv.model.KtvPlaybackState
import com.github.libretube.ktv.model.KtvPlayerStatus
import com.github.libretube.ktv.video.KtvDualSurfaceVideoBroadcaster
import kotlin.math.roundToInt

/**
 * Fullscreen HDMI presentation bound to an independent external [Display].
 *
 * Receives synchronized hardware video frames via [KtvDualSurfaceVideoBroadcaster] simultaneously
 * with the main VGA touchscreen (mini-window or fullscreen) — so expanding or minimizing on the
 * touchscreen NEVER interrupts HDMI fullscreen playback.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackPresentation(
    outerContext: Context,
    display: Display,
    private val platformCompat: KtvPlatformCompat = KtvPlatformCompatFactory.create()
) : Presentation(outerContext, display) {

    private var binding: LayoutKtvPresentationBinding? = null
    private var pendingState: KtvPlaybackState? = null
    private var currentResolution: KtvDisplayResolution = platformCompat.getDisplayResolution(display)

    private val hdmiSurfaceListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
            val resizeMode = pendingState?.hdmiResizeMode ?: KtvPlaybackManager.state.value.hdmiResizeMode
            KtvPlaybackManager.registerVideoSurface(
                target = KtvDualSurfaceVideoBroadcaster.VideoTarget.HDMI,
                surface = Surface(surfaceTexture),
                width = width,
                height = height,
                resizeMode = resizeMode,
                active = true
            )
        }

        override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
            KtvPlaybackManager.updateVideoSurfaceSize(
                target = KtvDualSurfaceVideoBroadcaster.VideoTarget.HDMI,
                width = width,
                height = height
            )
        }

        override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
            KtvPlaybackManager.unregisterVideoSurfaceBlocking(
                KtvDualSurfaceVideoBroadcaster.VideoTarget.HDMI
            )
            return true
        }

        override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)

        val inflated = LayoutKtvPresentationBinding.inflate(layoutInflater)
        binding = inflated
        setContentView(inflated.root)

        window?.let {
            it.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            platformCompat.applyFullscreenPresentationWindow(it)
        }

        inflated.ktvHdmiTextureView.keepScreenOn = true
        inflated.ktvHdmiTextureView.surfaceTextureListener = hdmiSurfaceListener
        if (inflated.ktvHdmiTextureView.isAvailable) {
            inflated.ktvHdmiTextureView.surfaceTexture?.let { st ->
                hdmiSurfaceListener.onSurfaceTextureAvailable(
                    st,
                    inflated.ktvHdmiTextureView.width,
                    inflated.ktvHdmiTextureView.height
                )
            }
        }

        configureKtvSubtitleStyle(inflated.ktvHdmiSubtitleView)
        renderCues(KtvPlaybackManager.currentCues.value)
        applyDisplayResolution(currentResolution)

        pendingState?.let { renderState(it) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            window?.let { platformCompat.applyFullscreenPresentationWindow(it) }
        }
    }

    fun applyDisplayResolution(resolution: KtvDisplayResolution) {
        currentResolution = resolution
        window?.let { platformCompat.applyFullscreenPresentationWindow(it) }

        val viewBinding = binding ?: return
        val scaleFactor = (resolution.heightPx / 1080f).coerceIn(0.65f, 1.85f)
        viewBinding.ktvOverlayStatus.setTextSize(TypedValue.COMPLEX_UNIT_PX, 44f * scaleFactor)
        viewBinding.ktvOverlaySubtitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, 24f * scaleFactor)
        viewBinding.ktvHdmiOsdBanner.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f * scaleFactor)
        viewBinding.ktvHdmiUpNextCorner.setTextSize(TypedValue.COMPLEX_UNIT_PX, 19f * scaleFactor)
        viewBinding.ktvHdmiUpNextCorner.maxWidth = (resolution.widthPx * 0.38f).roundToInt()

        val iconPx = (96f * scaleFactor).roundToInt()
        viewBinding.ktvOverlayIcon.layoutParams = viewBinding.ktvOverlayIcon.layoutParams.apply {
            width = iconPx
            height = iconPx
        }
        configureKtvSubtitleStyle(viewBinding.ktvHdmiSubtitleView)
        viewBinding.ktvOverlayContainer.requestLayout()

        pendingState?.let { renderState(it) }
    }

    private fun configureKtvSubtitleStyle(subtitleView: SubtitleView?) {
        subtitleView ?: return
        subtitleView.setApplyEmbeddedStyles(false)
        subtitleView.setApplyEmbeddedFontSizes(false)
        subtitleView.setStyle(
            CaptionStyleCompat(
                Color.WHITE,
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                Color.BLACK,
                Typeface.DEFAULT_BOLD
            )
        )
        subtitleView.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.15f)
        subtitleView.setBottomPaddingFraction(0.06f)
    }

    fun renderCues(cues: List<Cue>) {
        binding?.ktvHdmiSubtitleView?.setCues(cues)
    }

    fun detachSurface() {
        binding?.ktvHdmiTextureView?.surfaceTextureListener = null
        KtvPlaybackManager.unregisterVideoSurfaceBlocking(
            KtvDualSurfaceVideoBroadcaster.VideoTarget.HDMI
        )
    }

    fun renderState(state: KtvPlaybackState) {
        pendingState = state
        val viewBinding = binding ?: return

        // Show or hide rendered subtitles/lyrics cleanly on the HDMI output.
        viewBinding.ktvHdmiSubtitleView.isVisible = state.subtitlesEnabled

        // Non-interactive top OSD banner for transient KTV alerts.
        val osdText = state.osdBannerText
        val hasOsd = !osdText.isNullOrBlank()
        viewBinding.ktvHdmiOsdBanner.isVisible = hasOsd
        if (hasOsd) {
            viewBinding.ktvHdmiOsdBanner.text = osdText
        }

        // Optional subtle top-right Up-Next corner badge during active playback (hidden while OSD banner is shown).
        val isPlaybackVisible = state.playerStatus == KtvPlayerStatus.PLAYING ||
            state.playerStatus == KtvPlayerStatus.PAUSED
        val nextSong = state.upNextQueue.firstOrNull()
        val showCornerNext = isPlaybackVisible && !hasOsd && state.showHdmiUpNextOverlay && nextSong != null
        viewBinding.ktvHdmiUpNextCorner.isVisible = showCornerNext
        if (showCornerNext && nextSong != null) {
            val remaining = state.upNextQueue.size - 1
            viewBinding.ktvHdmiUpNextCorner.text = if (remaining > 0) {
                context.getString(R.string.ktv_hdmi_corner_next_more, nextSong.title, remaining)
            } else {
                context.getString(R.string.ktv_hdmi_corner_next_single, nextSong.title)
            }
        }

        when (state.playerStatus) {
            KtvPlayerStatus.PLAYING, KtvPlayerStatus.PAUSED -> {
                viewBinding.ktvOverlayContainer.isVisible = false
                viewBinding.ktvLoadingIndicator.isVisible = false
            }

            KtvPlayerStatus.LOADING -> {
                viewBinding.ktvOverlayContainer.isVisible = true
                viewBinding.ktvLoadingIndicator.isVisible = true
                viewBinding.ktvOverlayStatus.text =
                    context.getString(R.string.ktv_presentation_loading_title)
                viewBinding.ktvOverlaySubtitle.text =
                    state.currentVideo?.title.orEmpty()
            }

            KtvPlayerStatus.ERROR -> {
                viewBinding.ktvOverlayContainer.isVisible = true
                viewBinding.ktvLoadingIndicator.isVisible = false
                viewBinding.ktvOverlayStatus.text =
                    context.getString(R.string.ktv_presentation_error_title)
                val baseError = state.errorMessage ?: context.getString(R.string.unknown_error)
                val countdown = state.errorCountdownSeconds
                viewBinding.ktvOverlaySubtitle.text = if (countdown != null) {
                    context.getString(R.string.ktv_error_auto_skip_countdown, baseError, countdown)
                } else {
                    baseError
                }
            }

            KtvPlayerStatus.IDLE, KtvPlayerStatus.ENDED -> {
                viewBinding.ktvOverlayContainer.isVisible = true
                viewBinding.ktvLoadingIndicator.isVisible = false
                viewBinding.ktvOverlayStatus.text =
                    context.getString(R.string.ktv_brand_short)
                viewBinding.ktvOverlaySubtitle.text = if (state.upNextQueue.isNotEmpty()) {
                    context.getString(
                        R.string.ktv_presentation_idle_with_queue,
                        currentResolution.formatWithRefreshRate(),
                        state.upNextQueue.size
                    )
                } else {
                    context.getString(R.string.ktv_hdmi_standby_hint)
                }
            }
        }
    }

    override fun onStop() {
        detachSurface()
        super.onStop()
    }
}
