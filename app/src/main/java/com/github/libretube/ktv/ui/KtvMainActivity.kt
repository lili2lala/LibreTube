package com.github.libretube.ktv.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.Surface
import android.view.TextureView
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.R
import com.github.libretube.databinding.ActivityKtvMainBinding
import com.github.libretube.ktv.display.KtvDisplayController
import com.github.libretube.ktv.manager.KtvPlaybackManager
import com.github.libretube.ktv.model.KtvDisplayStatus
import com.github.libretube.ktv.model.KtvPlaybackState
import com.github.libretube.ktv.model.KtvPlayerStatus
import com.github.libretube.ktv.video.KtvDualSurfaceVideoBroadcaster
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Lightweight KTV Song-Ordering Console Activity for K! Tube (KTV Tube).
 *
 * Core layout:
 *  - Top bar: Brand ("K! Tube"), Search input, quick KTV category chips, 2-tab Queue Overlay pill, HDMI/VGA status pill.
 *  - Main area (100% full width): Responsive multi-column video cards grid with infinite-scroll pagination.
 *  - Floating Queue Overlay: "播放队列 / 已播" dual-tab drawer (reorderable queue & played history).
 *  - Bottom fixed media control bar: Bottom-left mini playback window (always retained on touchscreen, even with HDMI connected),
 *    Prev / Play-Pause / Next, Now Playing title + SeekBar, and system STREAM_MUSIC volume.
 *  - Fullscreen playback overlay: Tap screen to toggle custom bottom media control bar (Minimize-to-Left, Play/Pause, Seek, Skip, Volume, Queue);
 *    HDMI external display remains pure fullscreen uninterrupted whenever connected.
 */
class KtvMainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityKtvMainBinding
    private lateinit var displayController: KtvDisplayController
    private lateinit var queueOverlayController: KtvQueueOverlayController
    private lateinit var searchRepository: KtvYouTubeSearchRepository
    private lateinit var searchAdapter: KtvSearchResultAdapter
    private lateinit var gridLayoutManager: GridLayoutManager
    private lateinit var audioManager: AudioManager

    private var isVgaFullscreen: Boolean = false
    private var isFullscreenControlsVisible: Boolean = false
    private var isUserSeeking: Boolean = false
    private var isAdjustingVolume: Boolean = false
    private var lastDisplayStatus: KtvDisplayStatus? = null
    private var lastPosterUrl: String? = null

    private val fullscreenControlsHandler = Handler(Looper.getMainLooper())
    private val autoHideFullscreenControlsRunnable = Runnable {
        hideFullscreenControls()
    }

    private var currentSearchQuery: String = ""
    private var nextPageToken: String? = null
    private var isSearching: Boolean = false
    private var isLoadingMore: Boolean = false
    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null

    private val volumeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (!isAdjustingVolume) {
                syncSystemVolumeToSeekBars()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        KtvPlaybackManager.initialize(applicationContext)

        binding = ActivityKtvMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySafeSystemInsets()

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        searchRepository = KtvYouTubeSearchRepository()
        displayController = KtvDisplayController(this)
        queueOverlayController = KtvQueueOverlayController(this, binding)

        setupTopSearchAndChips()
        setupSearchGrid()
        setupBottomMediaControls()
        setupVideoTextureViews()
        setupFullscreenAndOverlayControls()
        setupBackHandler()
        observePlaybackState()

        val initialQuery = getString(R.string.ktv_chip_karaoke)
        binding.etSearchQuery.setText(initialQuery)
        binding.etSearchQuery.setSelection(initialQuery.length)
        performSearch(initialQuery)
    }

    override fun onStart() {
        super.onStart()
        displayController.start()
        contentResolver.registerContentObserver(
            Settings.System.CONTENT_URI,
            true,
            volumeObserver
        )
        syncSystemVolumeToSeekBars()
        syncVideoSurfaces(KtvPlaybackManager.state.value)
    }

    override fun onStop() {
        contentResolver.unregisterContentObserver(volumeObserver)
        // Pause Activity-bound VGA surface updates cleanly without stopping KtvPlaybackService or HDMI playback.
        KtvPlaybackManager.setVideoSurfaceActive(
            KtvDualSurfaceVideoBroadcaster.VideoTarget.VGA_MINI,
            false
        )
        KtvPlaybackManager.setVideoSurfaceActive(
            KtvDualSurfaceVideoBroadcaster.VideoTarget.VGA_FULLSCREEN,
            false
        )
        displayController.stop()
        super.onStop()
    }

    override fun onDestroy() {
        cancelFullscreenControlsAutoHide()
        searchJob?.cancel()
        loadMoreJob?.cancel()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        binding.layoutSearchPane.post { updateGridSpanCount() }
        displayController.refreshPresentation()
    }

    private fun applySafeSystemInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.ktvRootLayout) { view, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            if (isVgaFullscreen) {
                view.setPadding(0, 0, 0, 0)
            } else {
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            windowInsets
        }
    }

    // ==================== 1. TOP SEARCH BAR & QUICK CHIPS ====================

    private fun setupTopSearchAndChips() {
        binding.etSearchQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                binding.btnClearSearch.isVisible = !s.isNullOrEmpty()
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.etSearchQuery.setOnEditorActionListener { _, actionId, event ->
            val isSearchAction = actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isSearchAction) {
                triggerSearchFromInput()
                true
            } else {
                false
            }
        }

        binding.btnClearSearch.setOnClickListener {
            binding.etSearchQuery.setText("")
            binding.etSearchQuery.requestFocus()
        }

        binding.btnSearch.setOnClickListener {
            triggerSearchFromInput()
        }

        binding.btnRetrySearch.setOnClickListener {
            val query = currentSearchQuery.ifBlank { binding.etSearchQuery.text?.toString().orEmpty() }
            if (query.isNotBlank()) {
                performSearch(query)
            }
        }

        val quickChips = listOf(
            binding.chipKaraoke to R.string.ktv_chip_karaoke,
            binding.chipChinese to R.string.ktv_chip_chinese,
            binding.chipCantonese to R.string.ktv_chip_cantonese,
            binding.chipTrending to R.string.ktv_chip_trending,
            binding.chipEnglish to R.string.ktv_chip_english
        )
        quickChips.forEach { (chipView, stringRes) ->
            chipView.setOnClickListener {
                val query = getString(stringRes)
                binding.etSearchQuery.setText(query)
                binding.etSearchQuery.setSelection(query.length)
                hideKeyboard()
                performSearch(query)
            }
        }

        binding.layoutQueueOverlayTrigger.setOnClickListener {
            queueOverlayController.show()
        }

        binding.layoutDisplayBadge.setOnClickListener {
            displayController.refreshPresentation()
            val current = KtvPlaybackManager.state.value
            if (current.displayStatus == KtvDisplayStatus.INDEPENDENT_HDMI_CONNECTED) {
                showHdmiScreenToggleMenu(current)
            } else {
                Toast.makeText(
                    this,
                    getString(R.string.ktv_toast_display_rescan_single),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        binding.btnLanguage.setOnClickListener {
            KtvLanguagePickerDialog.show(this)
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, KtvSettingsActivity::class.java))
        }
    }

    private fun showHdmiScreenToggleMenu(state: KtvPlaybackState) {
        val popup = PopupMenu(this, binding.layoutDisplayBadge)
        val groupId = 1
        val itemOn = popup.menu.add(groupId, MENU_ID_HDMI_ON, 0, R.string.ktv_hdmi_menu_on)
        val itemOff = popup.menu.add(groupId, MENU_ID_HDMI_OFF, 1, R.string.ktv_hdmi_menu_off)
        popup.menu.setGroupCheckable(groupId, true, true)
        itemOn.isChecked = state.hdmiOutputEnabled
        itemOff.isChecked = !state.hdmiOutputEnabled

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_ID_HDMI_ON -> {
                    KtvPlaybackManager.setHdmiOutputEnabled(true)
                    displayController.refreshPresentation()
                    syncVideoSurfaces(KtvPlaybackManager.state.value)
                    Toast.makeText(this, R.string.ktv_toast_hdmi_turned_on, Toast.LENGTH_SHORT).show()
                    true
                }

                MENU_ID_HDMI_OFF -> {
                    KtvPlaybackManager.setHdmiOutputEnabled(false)
                    displayController.refreshPresentation()
                    syncVideoSurfaces(KtvPlaybackManager.state.value)
                    Toast.makeText(this, R.string.ktv_toast_hdmi_turned_off, Toast.LENGTH_SHORT).show()
                    true
                }

                else -> false
            }
        }
        popup.show()
    }

    private fun triggerSearchFromInput() {
        val query = binding.etSearchQuery.text?.toString()?.trim().orEmpty()
        if (query.isEmpty()) return
        hideKeyboard()
        performSearch(query)
    }

    private fun hideKeyboard() {
        currentFocus?.let { focused ->
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(focused.windowToken, 0)
            focused.clearFocus()
        }
    }

    // ==================== 2. LEFT 70% VIDEO CARDS GRID ====================

    private fun setupSearchGrid() {
        searchAdapter = KtvSearchResultAdapter { video ->
            KtvPlaybackManager.onVideoCardClicked(this, video)
        }

        val initialSpan = KtvResponsiveGridHelper.calculateSpanCount(this, 0)
        gridLayoutManager = GridLayoutManager(this, initialSpan)
        binding.rvSearchResults.layoutManager = gridLayoutManager
        binding.rvSearchResults.adapter = searchAdapter
        binding.rvSearchResults.setHasFixedSize(false)

        binding.layoutSearchPane.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if ((right - left) != (oldRight - oldLeft)) {
                updateGridSpanCount()
            }
        }

        binding.rvSearchResults.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                super.onScrolled(recyclerView, dx, dy)
                if (dy <= 0) return
                val totalCount = gridLayoutManager.itemCount
                val lastVisible = gridLayoutManager.findLastVisibleItemPosition()
                if (totalCount > 0 && lastVisible >= totalCount - 4) {
                    loadMoreSearchResults()
                }
            }
        })
    }

    private fun updateGridSpanCount() {
        val widthPx = binding.layoutSearchPane.width
        if (widthPx <= 0) return
        val newSpan = KtvResponsiveGridHelper.calculateSpanCount(this, widthPx)
        if (gridLayoutManager.spanCount != newSpan) {
            gridLayoutManager.spanCount = newSpan
        }
    }

    private fun performSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return

        currentSearchQuery = trimmed
        nextPageToken = null
        isSearching = true
        isLoadingMore = false
        searchJob?.cancel()
        loadMoreJob?.cancel()

        binding.tvLoadMoreStatus.isVisible = false
        binding.layoutSearchEmpty.isVisible = false
        binding.btnRetrySearch.isVisible = false
        binding.layoutSearchLoading.isVisible = true
        binding.rvSearchResults.isVisible = false

        if (!isNetworkAvailable()) {
            isSearching = false
            binding.layoutSearchLoading.isVisible = false
            binding.layoutSearchEmpty.isVisible = true
            binding.tvSearchEmptyMessage.text = getString(R.string.ktv_error_no_network)
            binding.btnRetrySearch.isVisible = true
            return
        }

        searchJob = lifecycleScope.launch {
            runCatching {
                searchRepository.search(trimmed)
            }.onSuccess { page ->
                if (currentSearchQuery != trimmed) return@onSuccess
                isSearching = false
                nextPageToken = page.nextPageToken
                binding.layoutSearchLoading.isVisible = false

                if (page.items.isEmpty()) {
                    searchAdapter.setItems(emptyList())
                    binding.rvSearchResults.isVisible = false
                    binding.layoutSearchEmpty.isVisible = true
                    binding.tvSearchEmptyMessage.text = getString(R.string.ktv_status_no_results)
                    binding.btnRetrySearch.isVisible = false
                } else {
                    binding.layoutSearchEmpty.isVisible = false
                    binding.rvSearchResults.isVisible = true
                    searchAdapter.setItems(page.items)
                    binding.rvSearchResults.scrollToPosition(0)
                }
            }.onFailure { error ->
                if (currentSearchQuery != trimmed) return@onFailure
                isSearching = false
                binding.layoutSearchLoading.isVisible = false
                binding.rvSearchResults.isVisible = false
                binding.layoutSearchEmpty.isVisible = true
                binding.tvSearchEmptyMessage.text =
                    error.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: getString(R.string.ktv_error_no_network)
                binding.btnRetrySearch.isVisible = true
            }
        }
    }

    private fun loadMoreSearchResults() {
        val token = nextPageToken
        if (isSearching || isLoadingMore || token.isNullOrBlank() || currentSearchQuery.isBlank()) return

        val queryAtStart = currentSearchQuery
        isLoadingMore = true
        binding.tvLoadMoreStatus.text = getString(R.string.ktv_load_more)
        binding.tvLoadMoreStatus.isVisible = true

        loadMoreJob = lifecycleScope.launch {
            runCatching {
                searchRepository.loadNextPage(queryAtStart, token)
            }.onSuccess { page ->
                if (currentSearchQuery != queryAtStart) return@onSuccess
                isLoadingMore = false
                nextPageToken = page.nextPageToken
                if (page.items.isNotEmpty()) {
                    searchAdapter.appendItems(page.items)
                }
                binding.tvLoadMoreStatus.isVisible = false
            }.onFailure {
                if (currentSearchQuery != queryAtStart) return@onFailure
                isLoadingMore = false
                binding.tvLoadMoreStatus.isVisible = false
            }
        }
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } else {
            @Suppress("DEPRECATION")
            cm.activeNetworkInfo?.isConnected == true
        }
    }

    // ==================== 3. BOTTOM MEDIA CONTROL BAR ====================

    private fun setupBottomMediaControls() {
        binding.btnPrev.setOnClickListener { KtvPlaybackManager.playPrevious() }
        binding.btnPlayPause.setOnClickListener { KtvPlaybackManager.togglePlayPause() }
        binding.btnNext.setOnClickListener { KtvPlaybackManager.skipCurrent() }

        val seekListener = createProgressSeekListener()
        binding.seekBarProgress.setOnSeekBarChangeListener(seekListener)

        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        binding.seekBarVolume.max = maxVol
        binding.seekBarFullscreenVolume.max = maxVol
        syncSystemVolumeToSeekBars()

        val volumeListener = createVolumeSeekListener()
        binding.seekBarVolume.setOnSeekBarChangeListener(volumeListener)
        binding.seekBarFullscreenVolume.setOnSeekBarChangeListener(volumeListener)
    }

    private fun createProgressSeekListener() = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (!fromUser) return
            val durationMs = KtvPlaybackManager.state.value.durationMs
            if (durationMs > 0L) {
                val previewMs = (durationMs * progress) / 1000L
                val formatted = KtvResponsiveGridHelper.formatTimeMs(previewMs)
                binding.tvCurrentTime.text = formatted
                binding.tvFullscreenCurrentTime.text = formatted
                if (seekBar !== binding.seekBarProgress) {
                    binding.seekBarProgress.progress = progress
                }
                if (seekBar !== binding.seekBarFullscreenProgress) {
                    binding.seekBarFullscreenProgress.progress = progress
                }
            }
        }

        override fun onStartTrackingTouch(seekBar: SeekBar?) {
            isUserSeeking = true
            cancelFullscreenControlsAutoHide()
        }

        override fun onStopTrackingTouch(seekBar: SeekBar?) {
            val durationMs = KtvPlaybackManager.state.value.durationMs
            if (durationMs > 0L && seekBar != null) {
                val targetMs = (durationMs * seekBar.progress) / 1000L
                KtvPlaybackManager.seekTo(targetMs)
            }
            isUserSeeking = false
            scheduleFullscreenControlsAutoHide()
        }
    }

    private fun createVolumeSeekListener() = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (!fromUser) return
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
            if (seekBar !== binding.seekBarVolume) {
                binding.seekBarVolume.progress = progress
            }
            if (seekBar !== binding.seekBarFullscreenVolume) {
                binding.seekBarFullscreenVolume.progress = progress
            }
        }

        override fun onStartTrackingTouch(seekBar: SeekBar?) {
            isAdjustingVolume = true
            cancelFullscreenControlsAutoHide()
        }

        override fun onStopTrackingTouch(seekBar: SeekBar?) {
            isAdjustingVolume = false
            scheduleFullscreenControlsAutoHide()
        }
    }

    private fun syncSystemVolumeToSeekBars() {
        val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (binding.seekBarVolume.progress != currentVol) {
            binding.seekBarVolume.progress = currentVol
        }
        if (binding.seekBarFullscreenVolume.progress != currentVol) {
            binding.seekBarFullscreenVolume.progress = currentVol
        }
    }

    // ==================== 5. DUAL-SCREEN VIDEO SURFACES & FULLSCREEN CONTROLS ====================

    private fun setupVideoTextureViews() {
        binding.textureViewVgaMini.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                KtvPlaybackManager.registerVideoSurface(
                    target = KtvDualSurfaceVideoBroadcaster.VideoTarget.VGA_MINI,
                    surface = Surface(surfaceTexture),
                    width = width,
                    height = height,
                    active = !isVgaFullscreen
                )
            }

            override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                KtvPlaybackManager.updateVideoSurfaceSize(
                    target = KtvDualSurfaceVideoBroadcaster.VideoTarget.VGA_MINI,
                    width = width,
                    height = height
                )
            }

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                KtvPlaybackManager.unregisterVideoSurfaceBlocking(
                    KtvDualSurfaceVideoBroadcaster.VideoTarget.VGA_MINI
                )
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }

        binding.textureViewVgaFullscreen.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                KtvPlaybackManager.registerVideoSurface(
                    target = KtvDualSurfaceVideoBroadcaster.VideoTarget.VGA_FULLSCREEN,
                    surface = Surface(surfaceTexture),
                    width = width,
                    height = height,
                    active = isVgaFullscreen
                )
            }

            override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                KtvPlaybackManager.updateVideoSurfaceSize(
                    target = KtvDualSurfaceVideoBroadcaster.VideoTarget.VGA_FULLSCREEN,
                    width = width,
                    height = height
                )
            }

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                KtvPlaybackManager.unregisterVideoSurfaceBlocking(
                    KtvDualSurfaceVideoBroadcaster.VideoTarget.VGA_FULLSCREEN
                )
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }
    }

    private fun setupFullscreenAndOverlayControls() {
        // Bottom-left mini-player tap expands video to fullscreen on main touchscreen (while HDMI stays fullscreen in sync).
        binding.viewMiniPlayerClickOverlay.setOnClickListener {
            val state = KtvPlaybackManager.state.value
            if (state.hasActivePlayback) {
                enterVgaFullscreen()
            }
        }

        // Tapping the fullscreen video area shows the media control bar (auto-hides after 10s of inactivity)
        // and does NOT minimize back to the bottom-left window.
        binding.viewVgaFullscreenClickOverlay.setOnClickListener {
            showFullscreenControls()
        }

        // Custom bottom bar intercepts touches and resets the 10-second auto-hide countdown.
        binding.layoutFullscreenControlBar.setOnClickListener {
            scheduleFullscreenControlsAutoHide()
        }

        binding.btnFullscreenMinimize.setOnClickListener {
            exitVgaFullscreen()
        }
        binding.btnFullscreenPrev.setOnClickListener {
            KtvPlaybackManager.playPrevious()
            scheduleFullscreenControlsAutoHide()
        }
        binding.btnFullscreenPlayPause.setOnClickListener {
            KtvPlaybackManager.togglePlayPause()
            scheduleFullscreenControlsAutoHide()
        }
        binding.btnFullscreenNext.setOnClickListener {
            KtvPlaybackManager.skipCurrent()
            scheduleFullscreenControlsAutoHide()
        }
        binding.seekBarFullscreenProgress.setOnSeekBarChangeListener(createProgressSeekListener())

        binding.layoutFullscreenQueueTrigger.setOnClickListener {
            scheduleFullscreenControlsAutoHide()
            queueOverlayController.show()
        }
    }

    private fun showFullscreenControls() {
        if (!isVgaFullscreen) return
        isFullscreenControlsVisible = true
        binding.layoutFullscreenControlBar.isVisible = true
        scheduleFullscreenControlsAutoHide()
    }

    private fun hideFullscreenControls() {
        cancelFullscreenControlsAutoHide()
        isFullscreenControlsVisible = false
        binding.layoutFullscreenControlBar.isVisible = false
    }

    private fun scheduleFullscreenControlsAutoHide() {
        cancelFullscreenControlsAutoHide()
        if (isVgaFullscreen && isFullscreenControlsVisible && !isUserSeeking && !isAdjustingVolume) {
            fullscreenControlsHandler.postDelayed(
                autoHideFullscreenControlsRunnable,
                FULLSCREEN_CONTROLS_AUTO_HIDE_MS
            )
        }
    }

    private fun cancelFullscreenControlsAutoHide() {
        fullscreenControlsHandler.removeCallbacks(autoHideFullscreenControlsRunnable)
    }

    private fun enterVgaFullscreen() {
        if (isVgaFullscreen) return
        isVgaFullscreen = true
        binding.ktvRootLayout.setPadding(0, 0, 0, 0)
        binding.layoutVgaFullscreen.isVisible = true
        binding.layoutVgaFullscreen.bringToFront()
        showFullscreenControls()
        setImmersiveSystemBars(true)
        syncVideoSurfaces(KtvPlaybackManager.state.value)
    }

    private fun exitVgaFullscreen() {
        if (!isVgaFullscreen) return
        cancelFullscreenControlsAutoHide()
        isVgaFullscreen = false
        isFullscreenControlsVisible = false
        binding.layoutFullscreenControlBar.isVisible = false
        binding.layoutVgaFullscreen.isVisible = false
        setImmersiveSystemBars(false)
        ViewCompat.requestApplyInsets(binding.ktvRootLayout)
        syncVideoSurfaces(KtvPlaybackManager.state.value)
    }

    private fun setImmersiveSystemBars(immersive: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (immersive) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    when {
                        queueOverlayController.isVisible -> queueOverlayController.dismiss()
                        isVgaFullscreen -> exitVgaFullscreen()
                        else -> finish()
                    }
                }
            }
        )
    }

    // ==================== 6. REACTIVE STATE RENDERING ====================

    private fun observePlaybackState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    KtvPlaybackManager.state.collect { state ->
                        renderState(state)
                    }
                }
                launch {
                    KtvPlaybackManager.currentCues.collect { cues ->
                        displayController.onCuesUpdated(cues)
                    }
                }
            }
        }
    }

    private fun renderState(state: KtvPlaybackState) {
        displayController.onPlaybackStateUpdated(state)
        renderDisplayBadgeAndToasts(state)
        syncVideoSurfaces(state)
        searchAdapter.setPlayingVideoId(state.currentVideo?.videoId)
        queueOverlayController.render(state)
        renderMediaControlBars(state)
    }

    private fun renderDisplayBadgeAndToasts(state: KtvPlaybackState) {
        val previous = lastDisplayStatus
        lastDisplayStatus = state.displayStatus

        if (state.displayStatus == KtvDisplayStatus.INDEPENDENT_HDMI_CONNECTED) {
            binding.tvDisplayStatus.text = getString(R.string.ktv_display_label_hdmi)
            val tintColor = ContextCompat.getColor(
                this,
                if (state.hdmiOutputEnabled) R.color.ktv_accent_playing else R.color.ktv_text_secondary
            )
            binding.tvDisplayStatus.setTextColor(tintColor)
            binding.ivDisplayIcon.setColorFilter(tintColor)

            if (!hasShownHdmiConnectedToast && state.hdmiOutputEnabled) {
                hasShownHdmiConnectedToast = true
                val toastLabel = state.externalDisplayResolution?.formatWithRefreshRate()
                    ?: state.externalDisplayName
                    ?: "HDMI"
                Toast.makeText(
                    this,
                    getString(R.string.ktv_toast_hdmi_connected, toastLabel),
                    Toast.LENGTH_SHORT
                ).show()
            }
        } else {
            binding.tvDisplayStatus.text = getString(R.string.ktv_display_label_single)
            binding.tvDisplayStatus.setTextColor(
                ContextCompat.getColor(this, R.color.ktv_accent_secondary)
            )
            binding.ivDisplayIcon.setColorFilter(
                ContextCompat.getColor(this, R.color.ktv_accent_secondary)
            )

            if (previous == KtvDisplayStatus.INDEPENDENT_HDMI_CONNECTED) {
                Toast.makeText(
                    this,
                    getString(R.string.ktv_toast_hdmi_disconnected),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun syncVideoSurfaces(state: KtvPlaybackState) {
        val isHdmiDual = state.isHdmiOutputActive

        // Bottom-left mini preview window stays visible and plays synchronized live video in both
        // single-screen and HDMI dual-screen modes.
        binding.layoutMiniPlayer.isVisible = true
        binding.tvMiniPlayerHdmiBadge.isVisible = isHdmiDual

        val showPosterPlaceholder = state.currentVideo != null &&
            (state.playerStatus == KtvPlayerStatus.LOADING || state.playerStatus == KtvPlayerStatus.IDLE)
        binding.ivMiniPlayerPoster.isVisible = showPosterPlaceholder
        if (showPosterPlaceholder) {
            updatePosterThumbnails(state.currentVideo?.thumbnailUrl)
        }

        if (isVgaFullscreen && !state.hasActivePlayback) {
            exitVgaFullscreen()
            return
        }

        // Toggle active VGA broadcast target without touching HDMI Presentation (HDMI stays fullscreen continuously).
        KtvPlaybackManager.setVideoSurfaceActive(
            KtvDualSurfaceVideoBroadcaster.VideoTarget.VGA_FULLSCREEN,
            isVgaFullscreen
        )
        KtvPlaybackManager.setVideoSurfaceActive(
            KtvDualSurfaceVideoBroadcaster.VideoTarget.VGA_MINI,
            !isVgaFullscreen
        )
    }

    private fun updatePosterThumbnails(url: String?) {
        if (lastPosterUrl == url) return
        lastPosterUrl = url
        KtvResponsiveGridHelper.loadThumbnail(url, binding.ivMiniPlayerPoster)
    }

    private fun renderMediaControlBars(state: KtvPlaybackState) {
        val currentVideo = state.currentVideo
        val titleText = currentVideo?.title ?: getString(R.string.ktv_now_playing_idle)

        binding.tvNowPlayingTitle.text = titleText
        binding.tvFullscreenNowPlayingTitle.text = titleText

        val statusText = when (state.playerStatus) {
            KtvPlayerStatus.IDLE -> ""
            KtvPlayerStatus.LOADING -> getString(R.string.ktv_status_preparing)
            KtvPlayerStatus.PLAYING -> getString(R.string.ktv_ed_status_playing)
            KtvPlayerStatus.PAUSED -> getString(R.string.ktv_status_paused)
            KtvPlayerStatus.ENDED -> getString(R.string.ktv_status_ended)
            KtvPlayerStatus.ERROR -> getString(
                R.string.ktv_status_error,
                state.errorMessage ?: getString(R.string.unknown_error)
            )
        }
        val statusColor = ContextCompat.getColor(
            this,
            when (state.playerStatus) {
                KtvPlayerStatus.PLAYING -> R.color.ktv_accent_playing
                KtvPlayerStatus.ERROR -> R.color.ktv_live_badge_bg
                KtvPlayerStatus.LOADING -> R.color.ktv_accent_secondary
                else -> R.color.ktv_text_secondary
            }
        )
        binding.tvPlaybackState.text = statusText
        binding.tvPlaybackState.setTextColor(statusColor)
        binding.tvFullscreenPlaybackState.text = statusText
        binding.tvFullscreenPlaybackState.setTextColor(statusColor)

        val playPauseIcon = if (state.isPlaying) R.drawable.ic_ktv_pause else R.drawable.ic_ktv_play
        binding.btnPlayPause.setImageResource(playPauseIcon)
        binding.btnFullscreenPlayPause.setImageResource(playPauseIcon)

        val canPrev = state.canGoPrevious
        val prevAlpha = if (canPrev) 1.0f else 0.40f
        binding.btnPrev.isEnabled = canPrev
        binding.btnPrev.alpha = prevAlpha
        binding.btnFullscreenPrev.isEnabled = canPrev
        binding.btnFullscreenPrev.alpha = prevAlpha

        val canNext = state.hasNextOrCurrent
        val nextAlpha = if (canNext) 1.0f else 0.40f
        binding.btnNext.isEnabled = canNext
        binding.btnNext.alpha = nextAlpha
        binding.btnFullscreenNext.isEnabled = canNext
        binding.btnFullscreenNext.alpha = nextAlpha

        val durationMs = state.durationMs
        val positionMs = state.currentPositionMs
        if (!isUserSeeking) {
            val currentFormatted = KtvResponsiveGridHelper.formatTimeMs(positionMs)
            val totalFormatted = KtvResponsiveGridHelper.formatTimeMs(durationMs)
            val progress = if (durationMs > 0L) {
                ((positionMs * 1000L) / durationMs).toInt().coerceIn(0, 1000)
            } else {
                0
            }
            binding.tvCurrentTime.text = currentFormatted
            binding.tvTotalTime.text = totalFormatted
            binding.seekBarProgress.progress = progress

            binding.tvFullscreenCurrentTime.text = currentFormatted
            binding.tvFullscreenTotalTime.text = totalFormatted
            binding.seekBarFullscreenProgress.progress = progress
        }
        val seekEnabled = durationMs > 0L && currentVideo != null
        binding.seekBarProgress.isEnabled = seekEnabled
        binding.seekBarFullscreenProgress.isEnabled = seekEnabled
    }

    companion object {
        private const val MENU_ID_HDMI_ON = 1001
        private const val MENU_ID_HDMI_OFF = 1002
        private const val FULLSCREEN_CONTROLS_AUTO_HIDE_MS = 10_000L

        @Volatile
        private var hasShownHdmiConnectedToast: Boolean = false
    }
}
