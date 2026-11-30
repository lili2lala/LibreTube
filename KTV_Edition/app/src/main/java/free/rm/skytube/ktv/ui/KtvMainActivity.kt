package free.rm.skytube.ktv.ui

import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.SeekBar
import android.widget.Toast
import android.content.res.ColorStateList
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import free.rm.skytube.R
import free.rm.skytube.businessobjects.Logger
import free.rm.skytube.databinding.ActivityKtvMainBinding
import free.rm.skytube.ktv.display.DisplayController
import free.rm.skytube.ktv.model.KtvVideoItem
import free.rm.skytube.ktv.playback.PlaybackManager
import free.rm.skytube.ktv.playback.PlaybackState
import free.rm.skytube.ktv.playback.PlaybackUiState
import free.rm.skytube.ktv.source.VideoSearchService
import free.rm.skytube.ktv.source.VideoSourceManager
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable

/**
 * VGA Landscape KTV Touchscreen Main Activity.
 *
 * - Top: Search input + quick karaoke category chips + display status badge
 * - Left (~70%): Responsive multi-resolution YouTube video cards grid with auto-pagination
 * - Right (~30%): Independent-scroll Pending (待播) / Played (已播) Tabs with Pin, Delete,
 *   fixed Next, Replay, and Clear Played controls
 * - Bottom: Fixed media control bar (Prev, Play/Pause, Next, SeekBar, System Volume, Now Playing)
 */
class KtvMainActivity : AppCompatActivity(), PlaybackManager.Listener, DisplayController.Listener {

    private enum class QueueTab { PENDING, PLAYED }

    private lateinit var binding: ActivityKtvMainBinding
    private lateinit var gridLayoutManager: GridLayoutManager
    private lateinit var searchAdapter: SearchResultAdapter
    private lateinit var pendingAdapter: QueueAdapter
    private lateinit var playedAdapter: PlayedAdapter
    private lateinit var audioManager: AudioManager
    private lateinit var videoSearchService: VideoSearchService
    private lateinit var playbackManager: PlaybackManager
    private lateinit var displayController: DisplayController
    private lateinit var queueOverlayController: QueueOverlayController

    private val searchItems = mutableListOf<KtvVideoItem>()
    private val disposables = CompositeDisposable()

    private var searchDisposable: Disposable? = null
    private var loadMoreDisposable: Disposable? = null

    private var activeQueueTab: QueueTab = QueueTab.PENDING
    private var latestUiState: PlaybackUiState? = null
    private var isUserSeeking = false
    private var isVgaFullscreen = false
    private var isHdmiDualScreen = false
    private var lastSubmittedQuery: String = ""

    private val progressHandler = Handler(Looper.getMainLooper())
    private val progressUpdater = object : Runnable {
        override fun run() {
            updatePlaybackProgress()
            progressHandler.postDelayed(this, 500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityKtvMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val videoSourceManager = VideoSourceManager(this)
        videoSearchService = videoSourceManager
        playbackManager = PlaybackManager(this, videoSourceManager)
        displayController = DisplayController(this, this)

        initSearchBarAndChips()
        initResponsiveVideoGrid()
        initQueuePanel()
        initBottomControlBar()
        queueOverlayController = QueueOverlayController(binding, playbackManager)

        binding.layoutDisplayBadge.setOnClickListener {
            val mode = displayController.manualRescan()
            if (mode is DisplayController.OutputMode.VgaSingleScreen) {
                Toast.makeText(this, R.string.ktv_toast_display_rescan_single, Toast.LENGTH_SHORT).show()
            }
        }

        binding.viewMiniPlayerClickOverlay.setOnClickListener {
            enterVgaFullscreenIfPlaying()
        }
        binding.viewVgaFullscreenClickOverlay.setOnClickListener {
            exitVgaFullscreen(reattachMiniPlayer = true)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    queueOverlayController.isShowing -> queueOverlayController.hide()
                    isVgaFullscreen -> exitVgaFullscreen(reattachMiniPlayer = true)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        playbackManager.setListener(this)

        // Default initial KTV search so the screen opens with ready-to-pick songs
        if (savedInstanceState == null) {
            triggerSearch(getString(R.string.ktv_chip_karaoke))
        }
    }

    override fun onStart() {
        super.onStart()
        displayController.start()
        syncVolumeSeekBar()
        progressHandler.removeCallbacks(progressUpdater)
        progressHandler.post(progressUpdater)
    }

    override fun onStop() {
        super.onStop()
        progressHandler.removeCallbacks(progressUpdater)
        queueOverlayController.hide()
        exitVgaFullscreen(reattachMiniPlayer = false)
        playbackManager.pause()
        playbackManager.attachPlayerView(null)
        displayController.stop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        try {
            Glide.get(this).trimMemory(level)
        } catch (_: Exception) {
            // Safe guard for low-memory edge cases
        }
    }

    override fun onDestroy() {
        progressHandler.removeCallbacks(progressUpdater)
        disposables.clear()
        displayController.stop()
        playbackManager.release()
        super.onDestroy()
    }

    // ==================== DisplayController.Listener (VGA ↔ HDMI) ====================

    override fun onOutputModeChanged(mode: DisplayController.OutputMode, isHotPlugEvent: Boolean) {
        when (mode) {
            is DisplayController.OutputMode.HdmiDualScreen -> {
                isHdmiDualScreen = true
                if (isVgaFullscreen) {
                    exitVgaFullscreen(reattachMiniPlayer = false)
                }
                // Move ExoPlayer surface seamlessly to HDMI fullscreen Presentation; hide VGA mini-player
                binding.layoutMiniPlayer.visibility = View.GONE
                binding.playerViewVga.visibility = View.GONE
                playbackManager.attachPlayerView(mode.hdmiPlayerView)

                val badgeText = if (mode.hdmiResolution.isNotEmpty()) {
                    getString(R.string.ktv_hdmi_dual_screen, mode.hdmiResolution)
                } else {
                    getString(R.string.ktv_hdmi_dual_screen_generic)
                }
                val activeColor = ContextCompat.getColor(this, R.color.ktv_accent_playing)
                binding.tvDisplayStatus.text = badgeText
                binding.tvDisplayStatus.setTextColor(activeColor)
                ImageViewCompat.setImageTintList(binding.ivDisplayIcon, ColorStateList.valueOf(activeColor))

                if (isHotPlugEvent) {
                    val resLabel = mode.hdmiResolution.ifEmpty { mode.displayName }
                    Toast.makeText(
                        this,
                        getString(R.string.ktv_toast_hdmi_connected, resLabel),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            is DisplayController.OutputMode.VgaSingleScreen -> {
                isHdmiDualScreen = false
                // Safe single-screen VGA fallback without losing playback or queue
                binding.layoutMiniPlayer.visibility = View.VISIBLE
                if (isVgaFullscreen) {
                    binding.playerViewVga.visibility = View.GONE
                    binding.layoutVgaFullscreen.visibility = View.VISIBLE
                    binding.playerViewVgaFullscreen.visibility = View.VISIBLE
                    playbackManager.attachPlayerView(binding.playerViewVgaFullscreen)
                } else {
                    binding.playerViewVga.visibility = View.VISIBLE
                    playbackManager.attachPlayerView(binding.playerViewVga)
                }

                val singleColor = ContextCompat.getColor(this, R.color.ktv_accent_secondary)
                binding.tvDisplayStatus.text = getString(R.string.ktv_hdmi_single_screen)
                binding.tvDisplayStatus.setTextColor(singleColor)
                ImageViewCompat.setImageTintList(binding.ivDisplayIcon, ColorStateList.valueOf(singleColor))

                if (isHotPlugEvent) {
                    Toast.makeText(this, R.string.ktv_toast_hdmi_disconnected, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // ==================== VGA Touchscreen Mini-Window ↔ Fullscreen Toggle ====================

    private fun enterVgaFullscreenIfPlaying() {
        if (isHdmiDualScreen || isVgaFullscreen) return
        val currentState = latestUiState?.playbackState
        val isActivelyPlaying =
            currentState == PlaybackState.PLAYING || currentState == PlaybackState.PREPARING
        if (!isActivelyPlaying) return

        hideKeyboard()
        isVgaFullscreen = true

        // Hide mini SurfaceView before showing fullscreen SurfaceView to prevent Z-order punch-through on Android 5–7
        playbackManager.attachPlayerView(null)
        binding.playerViewVga.visibility = View.GONE
        binding.layoutVgaFullscreen.visibility = View.VISIBLE
        binding.playerViewVgaFullscreen.visibility = View.VISIBLE
        playbackManager.attachPlayerView(binding.playerViewVgaFullscreen)
        applyMainWindowFullscreen(true)
    }

    private fun exitVgaFullscreen(reattachMiniPlayer: Boolean) {
        if (!isVgaFullscreen) return
        isVgaFullscreen = false

        playbackManager.attachPlayerView(null)
        binding.playerViewVgaFullscreen.visibility = View.GONE
        binding.layoutVgaFullscreen.visibility = View.GONE
        applyMainWindowFullscreen(false)

        if (reattachMiniPlayer && !isHdmiDualScreen) {
            binding.layoutMiniPlayer.visibility = View.VISIBLE
            binding.playerViewVga.visibility = View.VISIBLE
            playbackManager.attachPlayerView(binding.playerViewVga)
        }
    }

    @Suppress("DEPRECATION")
    private fun applyMainWindowFullscreen(fullscreen: Boolean) {
        val decorView = window?.decorView ?: return
        decorView.systemUiVisibility = if (fullscreen) {
            (View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        } else {
            View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    // ==================== PlaybackManager.Listener ====================

    override fun onPlaybackUiStateChanged(state: PlaybackUiState) {
        latestUiState = state
        displayController.updatePlaybackState(state.playbackState)
        if (state.playbackState == PlaybackState.IDLE && isVgaFullscreen) {
            exitVgaFullscreen(reattachMiniPlayer = !isHdmiDualScreen)
        }
        val playlist = state.playlist

        // Sync active highlight in search results
        searchAdapter.setActiveVideoId(playlist.currentSong?.video?.videoId)

        // Sync tab headers with live counts
        binding.tvTabPending.text = getString(R.string.ktv_tab_pending, playlist.pendingTotalCount)
        binding.tvTabPlayed.text = getString(R.string.ktv_tab_played, playlist.playedCount)

        // Sync independent Pending & Played lists + floating queue overlay
        pendingAdapter.submitList(playlist.pendingDisplayItems)
        playedAdapter.submitList(playlist.playedHistory)
        queueOverlayController.updateState(state)
        refreshQueueVisibility()

        // Sync bottom Now Playing info & state badge
        val currentTitle = playlist.currentSong?.video?.title
        binding.tvNowPlayingTitle.text = currentTitle ?: getString(R.string.ktv_now_playing_idle)
        binding.tvPlaybackState.text = when (state.playbackState) {
            PlaybackState.IDLE -> ""
            PlaybackState.RESOLVING -> getString(R.string.ktv_status_resolving)
            PlaybackState.PREPARING -> getString(R.string.ktv_status_preparing)
            PlaybackState.PLAYING -> getString(R.string.ktv_status_playing)
            PlaybackState.PAUSED -> getString(R.string.ktv_status_paused)
            PlaybackState.ENDED -> getString(R.string.ktv_status_ended)
            PlaybackState.ERROR -> getString(
                R.string.ktv_status_error,
                state.errorMessage ?: getString(R.string.error)
            )
        }
        binding.tvPlaybackState.setTextColor(
            ContextCompat.getColor(
                this,
                if (state.playbackState == PlaybackState.ERROR) R.color.ktv_live_badge_bg
                else R.color.ktv_accent_playing
            )
        )

        // Sync Play/Pause icon & transport enable states
        val isPlaying = state.playbackState == PlaybackState.PLAYING
        binding.btnPlayPause.setImageResource(
            if (isPlaying) R.drawable.ic_ktv_pause else R.drawable.ic_ktv_play
        )
        val hasCurrent = playlist.currentSong != null
        binding.btnPlayPause.isEnabled = hasCurrent
        binding.btnPlayPause.alpha = if (hasCurrent) 1.0f else 0.45f

        val canPrev = playlist.canGoPrevious
        binding.btnPrev.isEnabled = canPrev
        binding.btnPrev.alpha = if (canPrev) 1.0f else 0.4f

        val canNext = playlist.hasNextOrCurrent
        binding.btnNext.isEnabled = canNext
        binding.btnNext.alpha = if (canNext) 1.0f else 0.4f

        binding.btnQueueNext.isEnabled = canNext
        binding.btnQueueNext.isClickable = canNext
        binding.btnQueueNext.alpha = if (canNext) 1.0f else 0.45f

        val hasPlayed = playlist.playedCount > 0
        binding.btnClearPlayed.isEnabled = hasPlayed
        binding.btnClearPlayed.isClickable = hasPlayed
        binding.btnClearPlayed.alpha = if (hasPlayed) 1.0f else 0.45f

        if (state.playbackState == PlaybackState.IDLE) {
            binding.tvCurrentTime.text = "0:00"
            binding.tvTotalTime.text = "0:00"
            binding.seekBarProgress.progress = 0
        }
    }

    override fun onPlaybackToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    // ==================== 1. Top Search Bar & Quick Chips ====================

    private fun initSearchBarAndChips() {
        binding.etSearchQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                binding.btnClearSearch.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.btnClearSearch.setOnClickListener {
            binding.etSearchQuery.setText("")
            binding.etSearchQuery.requestFocus()
        }

        binding.btnSearch.setOnClickListener {
            val query = binding.etSearchQuery.text?.toString()?.trim().orEmpty()
            if (query.isNotEmpty()) {
                triggerSearch(query)
            }
        }

        binding.etSearchQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val query = binding.etSearchQuery.text?.toString()?.trim().orEmpty()
                if (query.isNotEmpty()) {
                    triggerSearch(query)
                }
                true
            } else {
                false
            }
        }

        val quickChips = listOf(
            binding.chipKaraoke,
            binding.chipChinese,
            binding.chipCantonese,
            binding.chipTrending,
            binding.chipEnglish
        )
        quickChips.forEach { chip ->
            chip.setOnClickListener {
                val keyword = chip.text.toString()
                binding.etSearchQuery.setText(keyword)
                binding.etSearchQuery.setSelection(keyword.length)
                triggerSearch(keyword)
            }
        }

        binding.btnRetrySearch.setOnClickListener {
            if (lastSubmittedQuery.isNotEmpty()) {
                triggerSearch(lastSubmittedQuery)
            }
        }
    }

    private fun triggerSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return

        lastSubmittedQuery = trimmed
        hideKeyboard()

        // Switching search keywords NEVER interrupts playback or pending/played queues
        searchDisposable?.dispose()
        loadMoreDisposable?.dispose()

        binding.layoutSearchLoading.visibility = View.VISIBLE
        binding.layoutSearchEmpty.visibility = View.GONE
        binding.tvLoadMoreStatus.visibility = View.GONE

        searchDisposable = videoSearchService.searchFirstPage(trimmed)
            .subscribe({ result ->
                binding.layoutSearchLoading.visibility = View.GONE
                searchItems.clear()
                searchItems.addAll(result.items)
                searchAdapter.submitList(searchItems.toList())
                binding.rvSearchResults.scrollToPosition(0)

                if (searchItems.isEmpty()) {
                    showSearchEmptyState(getString(R.string.ktv_status_no_results), showRetry = false)
                } else {
                    binding.layoutSearchEmpty.visibility = View.GONE
                }
            }, { error ->
                binding.layoutSearchLoading.visibility = View.GONE
                Logger.e(this, "Search error: ${error.message}", error)
                val message = if (error.message?.contains("resolve host", ignoreCase = true) == true) {
                    getString(R.string.ktv_error_no_network)
                } else {
                    error.message ?: getString(R.string.error)
                }
                showSearchEmptyState(message, showRetry = true)
            })
        searchDisposable?.let { disposables.add(it) }
    }

    private fun triggerLoadNextPage() {
        if (!videoSearchService.hasNextPage() || videoSearchService.isLoadingNextPage()) {
            return
        }
        binding.tvLoadMoreStatus.text = getString(R.string.ktv_load_more)
        binding.tvLoadMoreStatus.visibility = View.VISIBLE

        loadMoreDisposable = videoSearchService.loadNextPage()
            .subscribe({ result ->
                if (result.items.isNotEmpty()) {
                    val existingIds = searchItems.mapTo(HashSet()) { it.videoId }
                    val newUnique = result.items.filter { existingIds.add(it.videoId) }
                    if (newUnique.isNotEmpty()) {
                        searchItems.addAll(newUnique)
                        searchAdapter.submitList(searchItems.toList())
                    }
                }
                if (!result.hasNextPage) {
                    binding.tvLoadMoreStatus.text = getString(R.string.ktv_no_more_results)
                    binding.tvLoadMoreStatus.postDelayed({
                        binding.tvLoadMoreStatus.visibility = View.GONE
                    }, 1500L)
                } else {
                    binding.tvLoadMoreStatus.visibility = View.GONE
                }
            }, { error ->
                binding.tvLoadMoreStatus.visibility = View.GONE
                Logger.e(this, "Load more error: ${error.message}", error)
            })
        loadMoreDisposable?.let { disposables.add(it) }
    }

    private fun showSearchEmptyState(message: String, showRetry: Boolean) {
        binding.layoutSearchEmpty.visibility = View.VISIBLE
        binding.tvSearchEmptyMessage.text = message
        binding.btnRetrySearch.visibility = if (showRetry) View.VISIBLE else View.GONE
    }

    // ==================== 2. Left 70% Responsive Video Cards Grid ====================

    private fun initResponsiveVideoGrid() {
        searchAdapter = SearchResultAdapter { videoItem ->
            playbackManager.onVideoCardClicked(videoItem)
        }
        gridLayoutManager = GridLayoutManager(this, 3)
        binding.rvSearchResults.layoutManager = gridLayoutManager
        binding.rvSearchResults.adapter = searchAdapter
        binding.rvSearchResults.setHasFixedSize(false)

        binding.rvSearchResults.addOnLayoutChangeListener { view, left, _, right, _, oldLeft, _, oldRight, _ ->
            val newWidth = right - left
            val oldWidth = oldRight - oldLeft
            if (newWidth > 0 && newWidth != oldWidth) {
                updateResponsiveSpanCount(view.width)
            }
        }
        binding.rvSearchResults.post {
            updateResponsiveSpanCount(binding.rvSearchResults.width)
        }

        binding.rvSearchResults.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0) return
                val totalCount = gridLayoutManager.itemCount
                val lastVisible = gridLayoutManager.findLastVisibleItemPosition()
                if (totalCount > 0 && lastVisible >= totalCount - gridLayoutManager.spanCount * 2) {
                    triggerLoadNextPage()
                }
            }
        })
    }

    private fun updateResponsiveSpanCount(containerWidthPx: Int) {
        val density = resources.displayMetrics.density
        val minCardWidthDp = resources.getDimension(R.dimen.ktv_card_min_width) / density
        val targetSpan = ResponsiveGridHelper.calculateSpanCount(
            containerWidthPx = containerWidthPx,
            density = density,
            minCardWidthDp = minCardWidthDp
        )
        if (gridLayoutManager.spanCount != targetSpan) {
            gridLayoutManager.spanCount = targetSpan
        }
    }

    // ==================== 3. Right 30% Queue Panel (Pending / Played) ====================

    private fun initQueuePanel() {
        pendingAdapter = QueueAdapter(
            onPinTopClick = { entryId -> playbackManager.pinPendingToTop(entryId) },
            onDeleteClick = { entryId -> playbackManager.deletePending(entryId) }
        )
        playedAdapter = PlayedAdapter(
            onReplayClick = { video -> playbackManager.replayFromHistory(video) }
        )

        binding.rvPendingQueue.layoutManager = LinearLayoutManager(this)
        binding.rvPendingQueue.adapter = pendingAdapter

        binding.rvPlayedQueue.layoutManager = LinearLayoutManager(this)
        binding.rvPlayedQueue.adapter = playedAdapter

        binding.tabPendingContainer.setOnClickListener { selectQueueTab(QueueTab.PENDING) }
        binding.tabPlayedContainer.setOnClickListener { selectQueueTab(QueueTab.PLAYED) }

        binding.btnQueueNext.setOnClickListener {
            playbackManager.playNext()
        }
        binding.btnClearPlayed.setOnClickListener {
            playbackManager.clearPlayedHistory()
        }

        selectQueueTab(QueueTab.PENDING)
    }

    private fun selectQueueTab(tab: QueueTab) {
        activeQueueTab = tab
        val isPending = tab == QueueTab.PENDING

        binding.tvTabPending.setTextColor(
            ContextCompat.getColor(
                this,
                if (isPending) R.color.ktv_text_primary else R.color.ktv_text_secondary
            )
        )
        binding.tvTabPlayed.setTextColor(
            ContextCompat.getColor(
                this,
                if (!isPending) R.color.ktv_text_primary else R.color.ktv_text_secondary
            )
        )
        binding.indicatorTabPending.visibility = if (isPending) View.VISIBLE else View.INVISIBLE
        binding.indicatorTabPlayed.visibility = if (!isPending) View.VISIBLE else View.INVISIBLE

        binding.btnQueueNext.visibility = if (isPending) View.VISIBLE else View.GONE
        binding.btnClearPlayed.visibility = if (!isPending) View.VISIBLE else View.GONE

        refreshQueueVisibility()
    }

    private fun refreshQueueVisibility() {
        val snapshot = latestUiState?.playlist
        val pendingCount = snapshot?.pendingTotalCount ?: 0
        val playedCount = snapshot?.playedCount ?: 0

        if (activeQueueTab == QueueTab.PENDING) {
            binding.rvPlayedQueue.visibility = View.GONE
            if (pendingCount > 0) {
                binding.rvPendingQueue.visibility = View.VISIBLE
                binding.layoutQueueEmpty.visibility = View.GONE
            } else {
                binding.rvPendingQueue.visibility = View.GONE
                binding.layoutQueueEmpty.visibility = View.VISIBLE
                binding.tvQueueEmpty.text = getString(R.string.ktv_queue_empty_pending)
            }
        } else {
            binding.rvPendingQueue.visibility = View.GONE
            if (playedCount > 0) {
                binding.rvPlayedQueue.visibility = View.VISIBLE
                binding.layoutQueueEmpty.visibility = View.GONE
            } else {
                binding.rvPlayedQueue.visibility = View.GONE
                binding.layoutQueueEmpty.visibility = View.VISIBLE
                binding.tvQueueEmpty.text = getString(R.string.ktv_queue_empty_played)
            }
        }
    }

    // ==================== 4. Bottom Fixed Media Control Bar ====================

    private fun initBottomControlBar() {
        binding.btnPrev.setOnClickListener {
            playbackManager.playPrevious()
        }
        binding.btnPlayPause.setOnClickListener {
            playbackManager.togglePlayPause()
        }
        binding.btnNext.setOnClickListener {
            playbackManager.playNext()
        }

        binding.seekBarProgress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val duration = playbackManager.getDurationMs()
                if (duration > 0L) {
                    val targetMs = (duration * progress) / 1000L
                    binding.tvCurrentTime.text = ResponsiveGridHelper.formatTimeMs(targetMs)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = false
                val duration = playbackManager.getDurationMs()
                if (duration > 0L && seekBar != null) {
                    val targetMs = (duration * seekBar.progress) / 1000L
                    playbackManager.seekTo(targetMs)
                }
            }
        })

        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        binding.seekBarVolume.max = maxVol
        syncVolumeSeekBar()

        binding.seekBarVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    private fun syncVolumeSeekBar() {
        val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (binding.seekBarVolume.progress != currentVol) {
            binding.seekBarVolume.progress = currentVol
        }
    }

    private fun updatePlaybackProgress() {
        val duration = playbackManager.getDurationMs()
        val position = playbackManager.getCurrentPositionMs()
        if (duration > 0L && !isUserSeeking) {
            binding.tvTotalTime.text = ResponsiveGridHelper.formatTimeMs(duration)
            binding.tvCurrentTime.text = ResponsiveGridHelper.formatTimeMs(position)
            val progress = ((position * 1000L) / duration).toInt().coerceIn(0, 1000)
            binding.seekBarProgress.progress = progress
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val token = binding.etSearchQuery.windowToken
        if (imm != null && token != null) {
            imm.hideSoftInputFromWindow(token, 0)
        }
    }
}
