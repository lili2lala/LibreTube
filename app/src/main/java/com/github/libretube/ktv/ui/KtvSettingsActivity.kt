package com.github.libretube.ktv.ui

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.github.libretube.BuildConfig
import com.github.libretube.R
import com.github.libretube.databinding.ActivityKtvSettingsBinding
import com.github.libretube.ktv.manager.KtvPlaybackManager
import com.github.libretube.ktv.model.KtvPlaybackState
import kotlinx.coroutines.launch

/**
 * Lightweight dark-neon KTV Settings screen providing quick toggles for background audio
 * playback, duplicate-song prevention, error auto-skip, and NewPipeExtractor fallback.
 */
class KtvSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityKtvSettingsBinding
    private var isSyncingUi = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        KtvPlaybackManager.initialize(applicationContext)

        binding = ActivityKtvSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.ktvSettingsRoot) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        setupControls()
        observeState()
    }

    private fun setupControls() {
        binding.btnSettingsBack.setOnClickListener {
            finish()
        }

        binding.rowBackgroundAudio.setOnClickListener {
            binding.switchBackgroundAudio.toggle()
        }
        binding.switchBackgroundAudio.setOnCheckedChangeListener { _, isChecked ->
            if (!isSyncingUi) {
                KtvPlaybackManager.setBackgroundAudioEnabled(isChecked)
            }
        }

        binding.rowPreventDuplicates.setOnClickListener {
            binding.switchPreventDuplicates.toggle()
        }
        binding.switchPreventDuplicates.setOnCheckedChangeListener { _, isChecked ->
            if (!isSyncingUi) {
                KtvPlaybackManager.setPreventDuplicates(isChecked)
            }
        }

        binding.rowAutoSkipError.setOnClickListener {
            binding.switchAutoSkipError.toggle()
        }
        binding.switchAutoSkipError.setOnCheckedChangeListener { _, isChecked ->
            if (!isSyncingUi) {
                KtvPlaybackManager.setAutoSkipOnError(isChecked)
            }
        }

        binding.rowNewPipeFallback.setOnClickListener {
            binding.switchNewPipeFallback.toggle()
        }
        binding.switchNewPipeFallback.setOnCheckedChangeListener { _, isChecked ->
            if (!isSyncingUi) {
                KtvPlaybackManager.setNewPipeFallbackEnabled(isChecked)
            }
        }

        binding.tvSettingsVersionInfo.text = getString(
            R.string.ktv_settings_version_footer,
            getString(R.string.app_name),
            BuildConfig.VERSION_NAME
        )
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                KtvPlaybackManager.state.collect { state ->
                    renderState(state)
                }
            }
        }
    }

    private fun renderState(state: KtvPlaybackState) {
        isSyncingUi = true
        try {
            if (binding.switchBackgroundAudio.isChecked != state.backgroundAudioEnabled) {
                binding.switchBackgroundAudio.isChecked = state.backgroundAudioEnabled
            }
            binding.tvBackgroundAudioSummary.setText(
                if (state.backgroundAudioEnabled) {
                    R.string.ktv_settings_bg_audio_summary_on
                } else {
                    R.string.ktv_settings_bg_audio_summary_off
                }
            )

            if (binding.switchPreventDuplicates.isChecked != state.preventDuplicates) {
                binding.switchPreventDuplicates.isChecked = state.preventDuplicates
            }
            if (binding.switchAutoSkipError.isChecked != state.autoSkipOnError) {
                binding.switchAutoSkipError.isChecked = state.autoSkipOnError
            }
            if (binding.switchNewPipeFallback.isChecked != state.newPipeFallbackEnabled) {
                binding.switchNewPipeFallback.isChecked = state.newPipeFallbackEnabled
            }
        } finally {
            isSyncingUi = false
        }
    }
}
