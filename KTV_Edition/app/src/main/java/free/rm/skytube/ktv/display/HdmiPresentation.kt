package free.rm.skytube.ktv.display

import android.app.Presentation
import android.content.Context
import android.os.Bundle
import android.view.Display
import android.view.View
import android.view.WindowManager
import com.google.android.exoplayer2.ui.PlayerView
import free.rm.skytube.databinding.PresentationHdmiVideoBinding
import free.rm.skytube.ktv.playback.PlaybackState

/**
 * Dedicated HDMI Secondary Display Presentation.
 *
 * Design rules:
 * - Renders ONLY fullscreen video on the HDMI screen (no menus, no lists, no search bar, no controls).
 * - Never alters system display resolution, DPI, or framebuffer; adapts natively to whatever
 *   resolution the HDMI display reports (720p / 1080p / 4K).
 * - Uses API 21–28 compatible immersive fullscreen flags (SYSTEM_UI_FLAG_*) so it works
 *   consistently from Android 5 (RK3288) through Android 9 (S905D3).
 */
class HdmiPresentation(
    outerContext: Context,
    display: Display
) : Presentation(outerContext, display) {

    private var binding: PresentationHdmiVideoBinding? = null
    private var lastPlaybackState: PlaybackState = PlaybackState.IDLE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val viewBinding = PresentationHdmiVideoBinding.inflate(layoutInflater)
        binding = viewBinding
        setContentView(viewBinding.root)

        setCancelable(false)
        setCanceledOnTouchOutside(false)

        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersiveFullscreen()
        applyPlaybackStateUi(lastPlaybackState)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveFullscreen()
        }
    }

    fun getPlayerView(): PlayerView? = binding?.playerViewHdmi

    fun updatePlaybackState(playbackState: PlaybackState) {
        lastPlaybackState = playbackState
        applyPlaybackStateUi(playbackState)
    }

    private fun applyPlaybackStateUi(playbackState: PlaybackState) {
        val viewBinding = binding ?: return
        val showStandby = playbackState == PlaybackState.IDLE
        viewBinding.layoutHdmiStandby.visibility = if (showStandby) View.VISIBLE else View.GONE
        viewBinding.playerViewHdmi.visibility = if (showStandby) View.INVISIBLE else View.VISIBLE
    }

    @Suppress("DEPRECATION")
    private fun applyImmersiveFullscreen() {
        val decorView = window?.decorView ?: return
        decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
    }
}
