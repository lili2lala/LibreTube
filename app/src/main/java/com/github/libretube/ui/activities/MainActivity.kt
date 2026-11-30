package com.github.libretube.ui.activities

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.SeekBar
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.widget.SearchView
import androidx.constraintlayout.motion.widget.Key
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.allViews
import androidx.core.view.children
import androidx.core.view.doOnPreDraw
import androidx.core.view.get
import androidx.core.view.isNotEmpty
import androidx.core.view.isVisible
import androidx.core.view.size
import androidx.core.view.updateLayoutParams
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.onNavDestinationSelected
import androidx.navigation.ui.setupWithNavController
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.BuildConfig
import com.github.libretube.NavDirections
import com.github.libretube.R
import com.github.libretube.compat.PictureInPictureCompat
import com.github.libretube.constants.IntentData
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.databinding.ActivityMainBinding
import com.github.libretube.db.DatabaseHelper
import com.github.libretube.db.obj.SearchHistoryItem
import com.github.libretube.enums.ImportFormat
import com.github.libretube.enums.SearchType
import com.github.libretube.enums.TopLevelDestination
import com.github.libretube.extensions.anyChildFocused
import com.github.libretube.helpers.ImportHelper
import com.github.libretube.helpers.IntentHelper
import com.github.libretube.helpers.NavBarHelper
import com.github.libretube.helpers.NavigationHelper
import com.github.libretube.helpers.NetworkHelper
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.helpers.ThemeHelper
import com.github.libretube.ktv.compat.KtvPlatformCompatFactory
import com.github.libretube.ktv.display.KtvDisplayController
import com.github.libretube.ktv.manager.KtvPlaybackManager
import com.github.libretube.ktv.model.KtvDisplayStatus
import com.github.libretube.ktv.model.KtvLayoutMetrics
import com.github.libretube.ktv.model.KtvOrientationMode
import com.github.libretube.ktv.model.KtvPlaybackState
import com.github.libretube.ktv.model.KtvPlayerStatus
import com.github.libretube.ktv.model.KtvVgaScreenProfile
import com.github.libretube.ktv.ui.KtvLibrarySongAdapter
import com.github.libretube.ktv.ui.KtvQueueAdapter
import com.github.libretube.ktv.ui.KtvQueueBottomSheet
import com.github.libretube.ktv.ui.KtvQuickSearchDialog
import com.github.libretube.ktv.ui.KtvUiFormatters
import com.github.libretube.obj.ChannelIdentifier
import com.github.libretube.parcelable.PlayerData
import com.github.libretube.ui.dialogs.ErrorDialog
import com.github.libretube.ui.dialogs.ImportTempPlaylistDialog
import com.github.libretube.ui.extensions.onSystemInsets
import com.github.libretube.ui.fragments.DownloadsFragment
import com.github.libretube.ui.models.DownloadsViewModel
import com.github.libretube.ui.models.PlaylistViewModel
import com.github.libretube.ui.models.SearchViewModel
import com.github.libretube.ui.models.SubscriptionsViewModel
import com.github.libretube.ui.preferences.BackupRestoreSettings
import com.github.libretube.ui.preferences.BackupRestoreSettings.Companion.FILETYPE_ANY
import com.github.libretube.util.UpdateChecker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationBarMenuView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class MainActivity : AbstractPlayerHostActivity() {
    private lateinit var binding: ActivityMainBinding

    lateinit var navController: NavController
    private var startFragmentId = R.id.homeFragment

    private val subscriptionsViewModel: SubscriptionsViewModel by viewModels()

    // KTV dual-screen HDMI presentation controller (ExoPlayer lifecycle stays in KtvPlaybackService)
    private val ktvPlatformCompat by lazy { KtvPlatformCompatFactory.create() }
    private var ktvDisplayController: KtvDisplayController? = null
    private var suppressKtvModeSwitchCallback = false
    private var suppressSideDuplicatesSwitchCallback = false
    private enum class SideDockTab {
        QUEUE,
        FAVORITES,
        HISTORY
    }

    private var sideQueueAdapter: KtvQueueAdapter? = null
    private var sideLibraryAdapter: KtvLibrarySongAdapter? = null
    private var sideQueueTouchHelper: ItemTouchHelper? = null
    private var activeSideDockTab: SideDockTab = SideDockTab.QUEUE
    private var lastAppliedVgaProfile: KtvVgaScreenProfile? = null
    private var isSideUserSeeking = false
    private var latestSideDurationMs = 0L

    // search related stuff
    private lateinit var searchView: SearchView
    private lateinit var searchItem: MenuItem
    private var savedSearchQuery: String? = null
    private var shouldOpenSuggestions = true
    private var currentSearchType: SearchType = SearchType.ONLINE
    private val searchViewModel: SearchViewModel by viewModels()
    private val downloadViewModel: DownloadsViewModel by viewModels()
    private val playlistViewModel: PlaylistViewModel by viewModels()
    // registering for activity results is only possible, this here should have been part of
    // PlaylistOptionsBottomSheet instead if Android allowed us to
    private var playlistExportFormat: ImportFormat = ImportFormat.NEWPIPE
    private var exportPlaylistId: String? = null
    private val createPlaylistsFile = registerForActivityResult(
        ActivityResultContracts.CreateDocument(FILETYPE_ANY)
    ) { uri ->
        if (uri == null) return@registerForActivityResult

        lifecycleScope.launch(Dispatchers.IO) {
            ImportHelper.exportPlaylists(
                this@MainActivity,
                uri,
                playlistExportFormat,
                selectedPlaylistIds = listOf(exportPlaylistId!!)
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        // show welcome activity on first app startup (or after the update to prospectively v32)
        if (!PreferenceHelper.getBoolean(PreferenceKeys.WELCOME_ACTIVITY_FINISHED, false)) {
            val welcomeIntent = Intent(this, WelcomeActivity::class.java)
            startActivity(welcomeIntent)
            finish()
            return
        }

        // show noInternet Activity if no internet available on app startup
        if (!NetworkHelper.isNetworkAvailable(this)) {
            val noInternetIntent = Intent(this, NoInternetActivity::class.java)
            startActivity(noInternetIntent)
            finish()
            return
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // manually apply additional padding for edge-to-edge compatibility
        // see https://developer.android.com/develop/ui/views/layout/edge-to-edge
        binding.root.onSystemInsets { _, systemBarInsets ->
            // there's a possibility that the paddings are not being applied properly when
            // exiting from player's fullscreen. Adding OnGlobalLayoutListener serves as
            // a workaround for this issue
            binding.root.viewTreeObserver.addOnGlobalLayoutListener(object :
                ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    with(binding.appBarLayout) {
                        setPadding(
                            paddingLeft,
                            systemBarInsets.top,
                            paddingRight,
                            paddingBottom
                        )
                    }
                    with(binding.bottomNav) {
                        setPadding(
                            paddingLeft,
                            paddingTop,
                            paddingRight,
                            systemBarInsets.bottom
                        )
                    }
                    binding.root.viewTreeObserver.removeOnGlobalLayoutListener(this)
                }
            })
        }
        // manually update the bottom bar height in the mini player transition
        binding.bottomNav.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val transition = binding.root.getTransition(R.id.bottom_bar_transition)
            transition.keyFrameList.forEach { keyFrame ->
                // These frame positions are hardcoded in activity_main_scene.xml!
                for (key in keyFrame.getKeyFramesForView(binding.bottomNav.id)) {
                    if (key.framePosition == 1) key.setValue(
                        Key.TRANSLATION_Y,
                        binding.bottomNav.height
                    )
                }
                for (key in keyFrame.getKeyFramesForView(binding.container.id)) {
                    if (key.framePosition == 100) key.setValue(
                        Key.TRANSLATION_Y,
                        -binding.bottomNav.height
                    )
                }
            }
            binding.root.scene.setTransition(transition)
        }

        // Check update automatically
        if (PreferenceHelper.getBoolean(PreferenceKeys.AUTOMATIC_UPDATE_CHECKS, false)) {
            lifecycleScope.launch(Dispatchers.IO) {
                UpdateChecker(this@MainActivity).checkUpdate(false)
            }
        }

        // set the action bar for the activity
        setSupportActionBar(binding.toolbar)

        val navHostFragment = binding.fragment.getFragment<NavHostFragment>()
        navController = navHostFragment.navController
        binding.bottomNav.setupWithNavController(navController)

        // save start tab fragment id and apply navbar style
        startFragmentId = try {
            NavBarHelper.applyNavBarStyle(binding.bottomNav)
        } catch (_: Exception) {
            R.id.homeFragment
        }

        // set default tab as start fragment
        navController.graph = navController.navInflater.inflate(R.navigation.nav).also {
            it.setStartDestination(startFragmentId)
        }

        // Prevent duplicate entries into backstack, if selected item and current
        // visible fragment is different, then navigate to selected item.
        binding.bottomNav.setOnItemReselectedListener {
            if (it.itemId != navController.currentDestination?.id) {
                navigateToBottomSelectedItem(it)
            } else {
                // get the current fragment
                val fragment = navHostFragment.childFragmentManager.fragments.firstOrNull()
                tryScrollToTop(fragment?.requireView())
            }
        }

        binding.bottomNav.setOnItemSelectedListener {
            if (resources.configuration.smallestScreenWidthDp >= MINIMUM_SCREEN_SIZE_TABLET) {
                fixBottomNavSelectionIndicatorWidth()
            }
            navigateToBottomSelectedItem(it)
        }

        if (binding.bottomNav.menu.children.none { it.itemId == startFragmentId }) deselectBottomBarItems()

        binding.toolbar.title = ThemeHelper.getStyledAppName(this)

        // handle error logs
        PreferenceHelper.getErrorLog().ifBlank { null }?.let {
            if (!BuildConfig.DEBUG)
                ErrorDialog().show(supportFragmentManager, null)
        }

        setupSubscriptionsBadge()

        loadIntentData()

        showUserInfoDialogIfNeeded()

        setupKtvDualScreenUi()
    }

    override fun requestOrientationChange() {
        val state = KtvPlaybackManager.state.value
        requestedOrientation = if (state.ktvModeEnabled) {
            state.vgaOrientationMode.toRequestedOrientation()
        } else {
            screenOrientationPref
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::binding.isInitialized) {
            refreshVgaScreenAdaptation()
            ktvDisplayController?.refreshPresentation()
        }
    }

    override fun onStart() {
        super.onStart()
        ktvDisplayController?.start()
        refreshVgaScreenAdaptation()
    }

    override fun onStop() {
        ktvDisplayController?.stop()
        super.onStop()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_ktv_queue) {
            openKtvQueueSheet()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun setupKtvDualScreenUi() {
        ktvDisplayController = KtvDisplayController(this, ktvPlatformCompat)

        val ktvBar = binding.ktvControlBar
        ktvBar.ktvModeSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressKtvModeSwitchCallback) {
                KtvPlaybackManager.setKtvModeEnabled(isChecked)
                requestOrientationChange()
                refreshVgaScreenAdaptation()
            }
        }
        ktvBar.ktvQuickSearchBtn.setOnClickListener {
            if (supportFragmentManager.findFragmentByTag(KtvQuickSearchDialog.TAG) == null) {
                KtvQuickSearchDialog().show(supportFragmentManager, KtvQuickSearchDialog.TAG)
            }
        }
        ktvBar.ktvOrientationBtn.setOnClickListener {
            KtvPlaybackManager.cycleVgaOrientationMode()
            requestOrientationChange()
        }
        ktvBar.ktvReplayBtn.setOnClickListener {
            KtvPlaybackManager.replayCurrent()
        }
        ktvBar.ktvPlayPauseBtn.setOnClickListener {
            KtvPlaybackManager.togglePlayPause()
        }
        ktvBar.ktvSkipBtn.setOnClickListener {
            KtvPlaybackManager.skipCurrent()
        }
        ktvBar.ktvOpenQueueBtn.setOnClickListener {
            openKtvQueueSheet()
        }
        ktvBar.ktvNowPlayingRow.setOnClickListener {
            openKtvQueueSheet()
        }
        ktvBar.ktvAudioModeBtn.setOnClickListener {
            KtvPlaybackManager.cycleAudioChannelMode()
        }
        ktvBar.ktvMuteBtn.setOnClickListener {
            KtvPlaybackManager.toggleMute()
        }
        ktvBar.ktvSubtitleBtn.setOnClickListener {
            KtvPlaybackManager.toggleSubtitles()
        }
        ktvBar.ktvHdmiScaleBtn.setOnClickListener {
            KtvPlaybackManager.toggleHdmiResizeMode()
        }

        setupSideQueuePanel()

        // Re-evaluate adaptive VGA layout whenever window dimensions change (e.g. 1280x720, 1280x800, 1920x1080 or rotation).
        binding.root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val widthChanged = (right - left) != (oldRight - oldLeft)
            val heightChanged = (bottom - top) != (oldBottom - oldTop)
            if (widthChanged || heightChanged) {
                refreshVgaScreenAdaptation()
            }
        }

        requestOrientationChange()
        refreshVgaScreenAdaptation()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                KtvPlaybackManager.state.collect { state ->
                    updateKtvKeepScreenOn(state)
                    renderKtvControlBar(state)
                    renderSideQueuePanel(state)
                    ktvDisplayController?.onPlaybackStateUpdated(state)
                }
            }
        }
    }

    private fun updateKtvKeepScreenOn(state: KtvPlaybackState) {
        if (state.ktvModeEnabled && state.hasActivePlayback) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun setupSideQueuePanel() {
        val sidePanel = binding.ktvSideQueuePanel
        val touchCallback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                KtvPlaybackManager.moveQueueItem(from, to)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}
        }
        val touchHelper = ItemTouchHelper(touchCallback)
        sideQueueTouchHelper = touchHelper

        val adapter = KtvQueueAdapter(
            onPinToTop = { index -> KtvPlaybackManager.pinToTop(index) },
            onMoveUp = { index -> KtvPlaybackManager.moveQueueItem(index, index - 1) },
            onMoveDown = { index -> KtvPlaybackManager.moveQueueItem(index, index + 1) },
            onRemove = { index -> KtvPlaybackManager.removeFromQueue(index) },
            onStartDrag = { holder -> touchHelper.startDrag(holder) }
        )
        sideQueueAdapter = adapter

        sidePanel.ktvSideQueueRecycler.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            this.adapter = adapter
        }
        touchHelper.attachToRecyclerView(sidePanel.ktvSideQueueRecycler)

        val libAdapter = KtvLibrarySongAdapter(
            onEnqueue = { video -> KtvPlaybackManager.onVideoCardClicked(this, video) },
            onInsertNext = { video -> KtvPlaybackManager.enqueueNext(this, video) },
            onToggleFavorite = { video -> KtvPlaybackManager.toggleFavorite(video) }
        )
        sideLibraryAdapter = libAdapter
        sidePanel.ktvSideLibraryRecycler.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            this.adapter = libAdapter
        }

        sidePanel.ktvSideReplayBtn.setOnClickListener {
            KtvPlaybackManager.replayCurrent()
        }
        sidePanel.ktvSidePlayPauseBtn.setOnClickListener {
            KtvPlaybackManager.togglePlayPause()
        }
        sidePanel.ktvSideSkipBtn.setOnClickListener {
            KtvPlaybackManager.skipCurrent()
        }
        sidePanel.ktvSideStopBtn.setOnClickListener {
            KtvPlaybackManager.stopPlayback()
        }
        sidePanel.ktvSideMuteBtn.setOnClickListener {
            KtvPlaybackManager.toggleMute()
        }
        sidePanel.ktvSideRetryBtn.setOnClickListener {
            KtvPlaybackManager.retryCurrent()
        }
        sidePanel.ktvSidePitchDownBtn.setOnClickListener {
            KtvPlaybackManager.shiftPitch(-1)
        }
        sidePanel.ktvSidePitchResetBtn.setOnClickListener {
            KtvPlaybackManager.resetPitch()
        }
        sidePanel.ktvSidePitchUpBtn.setOnClickListener {
            KtvPlaybackManager.shiftPitch(+1)
        }
        sidePanel.ktvSideSpeedBtn.setOnClickListener {
            KtvPlaybackManager.cyclePlaybackSpeed()
        }
        sidePanel.ktvSideFavoriteBtn.setOnClickListener {
            KtvPlaybackManager.toggleCurrentFavorite()
        }
        sidePanel.ktvSideAudioModeBtn.setOnClickListener {
            KtvPlaybackManager.cycleAudioChannelMode()
        }
        sidePanel.ktvSideSubtitleBtn.setOnClickListener {
            KtvPlaybackManager.toggleSubtitles()
        }
        sidePanel.ktvSideHdmiScaleBtn.setOnClickListener {
            KtvPlaybackManager.toggleHdmiResizeMode()
        }
        sidePanel.ktvSideShuffleBtn.setOnClickListener {
            KtvPlaybackManager.shuffleQueue()
        }
        sidePanel.ktvSideSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && latestSideDurationMs > 0L) {
                    val previewMs = (latestSideDurationMs * progress) / SIDE_SEEK_BAR_MAX
                    sidePanel.ktvSideCurrentTime.text = KtvUiFormatters.formatTimeMs(previewMs)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isSideUserSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isSideUserSeeking = false
                val progress = seekBar?.progress ?: return
                if (latestSideDurationMs > 0L) {
                    val targetMs = (latestSideDurationMs * progress) / SIDE_SEEK_BAR_MAX
                    KtvPlaybackManager.seekTo(targetMs)
                }
            }
        })
        sidePanel.ktvSidePreventDuplicatesSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressSideDuplicatesSwitchCallback) {
                KtvPlaybackManager.setPreventDuplicates(isChecked)
            }
        }
        sidePanel.ktvSideClearQueueBtn.setOnClickListener {
            if (activeSideDockTab == SideDockTab.HISTORY) {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.ktv_clear_history)
                    .setMessage(R.string.ktv_clear_history_confirm)
                    .setPositiveButton(R.string.okay) { _, _ -> KtvPlaybackManager.clearHistory() }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            } else {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.ktv_clear_queue)
                    .setMessage(R.string.ktv_clear_queue_confirm)
                    .setPositiveButton(R.string.okay) { _, _ -> KtvPlaybackManager.clearQueue() }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }
        sidePanel.ktvSideTabGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            activeSideDockTab = when (checkedId) {
                R.id.ktvSideTabFavoritesBtn -> SideDockTab.FAVORITES
                R.id.ktvSideTabHistoryBtn -> SideDockTab.HISTORY
                else -> SideDockTab.QUEUE
            }
            renderSideDockList(KtvPlaybackManager.state.value)
        }
    }

    private fun refreshVgaScreenAdaptation() {
        if (!::binding.isInitialized) return
        val ktvEnabled = KtvPlaybackManager.state.value.ktvModeEnabled
        val profile = KtvLayoutMetrics.resolveVgaProfile(this, ktvPlatformCompat, ktvEnabled)
        KtvPlaybackManager.updateVgaScreenProfile(profile)

        if (profile == lastAppliedVgaProfile) return
        lastAppliedVgaProfile = profile

        val sidePanelView = binding.ktvSideQueuePanel.root
        sidePanelView.isVisible = profile.useSideQueuePanel
        if (profile.useSideQueuePanel) {
            val density = resources.displayMetrics.density
            val targetWidthPx = (profile.sideQueuePanelWidthDp * density).toInt()
            if (sidePanelView.layoutParams.width != targetWidthPx) {
                sidePanelView.updateLayoutParams {
                    width = targetWidthPx
                }
            }
        }

        // In wide landscape with docked side queue panel, collapse the duplicate now-playing & tool rows
        // in the top bar to preserve vertical space for video cards (especially on 1280x720).
        binding.ktvControlBar.ktvNowPlayingRow.isVisible = !profile.useSideQueuePanel
        binding.ktvControlBar.ktvCompactToolsRow.isVisible = !profile.useSideQueuePanel

        val verticalPaddingPx = ((if (profile.compactControlBar) 4 else 8) * resources.displayMetrics.density).toInt()
        val horizontalPaddingPx = (12 * resources.displayMetrics.density).toInt()
        binding.ktvControlBar.ktvControlBarContent.setPadding(
            horizontalPaddingPx,
            verticalPaddingPx,
            horizontalPaddingPx,
            verticalPaddingPx
        )
    }

    private fun renderKtvControlBar(state: KtvPlaybackState) {
        val ktvBar = binding.ktvControlBar

        suppressKtvModeSwitchCallback = true
        ktvBar.ktvModeSwitch.isChecked = state.ktvModeEnabled
        suppressKtvModeSwitchCallback = false

        ktvBar.ktvOrientationBtn.text = when (state.vgaOrientationMode) {
            KtvOrientationMode.AUTO -> getString(R.string.ktv_orientation_auto)
            KtvOrientationMode.LANDSCAPE -> getString(R.string.ktv_orientation_landscape)
            KtvOrientationMode.PORTRAIT -> getString(R.string.ktv_orientation_portrait)
        }

        if (state.displayStatus == KtvDisplayStatus.INDEPENDENT_HDMI_CONNECTED) {
            ktvBar.ktvDisplayStatusIcon.setImageResource(R.drawable.ic_device)
            val displayName = state.externalDisplayName.orEmpty()
            val resolution = state.externalDisplayResolution?.formatWithRefreshRate()
            ktvBar.ktvDisplayStatusText.text = if (resolution != null) {
                getString(R.string.ktv_display_hdmi_connected_with_res, displayName, resolution)
            } else {
                getString(R.string.ktv_display_hdmi_connected, displayName)
            }
        } else {
            ktvBar.ktvDisplayStatusIcon.setImageResource(R.drawable.ic_warning)
            ktvBar.ktvDisplayStatusText.text =
                state.displayLimitationMessage ?: getString(R.string.ktv_display_mirroring_limitation)
        }

        val vgaProfile = state.vgaScreenProfile
        if (vgaProfile != null) {
            val orientationLabel = if (vgaProfile.isLandscape) {
                getString(R.string.ktv_orientation_landscape)
            } else {
                getString(R.string.ktv_orientation_portrait)
            }
            ktvBar.ktvVgaResolutionText.isVisible = true
            ktvBar.ktvVgaResolutionText.text = getString(
                R.string.ktv_vga_status_format,
                vgaProfile.resolution.formatCompact(),
                orientationLabel
            )
        } else {
            ktvBar.ktvVgaResolutionText.isVisible = false
        }

        val current = state.currentVideo
        ktvBar.ktvCurrentTitle.text = current?.title ?: getString(R.string.ktv_idle_now_playing)
        ktvBar.ktvCurrentSubtitle.text = KtvUiFormatters.formatMetaStatus(this, state)

        ktvBar.ktvReplayBtn.isEnabled = current != null
        ktvBar.ktvReplayBtn.alpha = if (current != null) 1f else 0.35f
        ktvBar.ktvPlayPauseBtn.setImageResource(
            if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )
        ktvBar.ktvSkipBtn.isEnabled = current != null || state.upNextQueue.isNotEmpty()
        ktvBar.ktvOpenQueueBtn.text = getString(R.string.ktv_queue_button_format, state.upNextQueue.size)

        ktvBar.ktvAudioModeBtn.setText(KtvUiFormatters.audioModeLabelRes(state.audioChannelMode))
        ktvBar.ktvMuteBtn.setImageResource(
            if (state.isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up
        )
        ktvBar.ktvSubtitleBtn.setText(
            if (state.subtitlesEnabled) R.string.ktv_subtitles_on else R.string.ktv_subtitles_off
        )
        ktvBar.ktvHdmiScaleBtn.setText(KtvUiFormatters.hdmiScaleLabelRes(state.hdmiResizeMode))
        ktvBar.ktvHdmiScaleBtn.setIconResource(KtvUiFormatters.hdmiScaleIconRes(state.hdmiResizeMode))
    }

    private fun renderSideQueuePanel(state: KtvPlaybackState) {
        val sidePanel = binding.ktvSideQueuePanel
        if (state.displayStatus == KtvDisplayStatus.INDEPENDENT_HDMI_CONNECTED) {
            sidePanel.ktvSideHdmiIcon.setImageResource(R.drawable.ic_device)
            val displayName = state.externalDisplayName.orEmpty()
            val resolution = state.externalDisplayResolution?.formatWithRefreshRate()
            sidePanel.ktvSideHdmiStatus.text = if (resolution != null) {
                getString(R.string.ktv_display_hdmi_connected_with_res, displayName, resolution)
            } else {
                getString(R.string.ktv_display_hdmi_connected, displayName)
            }
        } else {
            sidePanel.ktvSideHdmiIcon.setImageResource(R.drawable.ic_warning)
            sidePanel.ktvSideHdmiStatus.text =
                state.displayLimitationMessage ?: getString(R.string.ktv_display_mirroring_limitation)
        }

        val current = state.currentVideo
        sidePanel.ktvSideCurrentTitle.text = current?.title ?: getString(R.string.ktv_idle_now_playing)
        sidePanel.ktvSideCurrentMeta.text = KtvUiFormatters.formatMetaStatus(this, state)

        latestSideDurationMs = state.durationMs
        sidePanel.ktvSideTotalTime.text = KtvUiFormatters.formatTimeMs(state.durationMs)
        sidePanel.ktvSideSeekBar.isEnabled = current != null && state.durationMs > 0L
        if (!isSideUserSeeking) {
            sidePanel.ktvSideCurrentTime.text = KtvUiFormatters.formatTimeMs(state.currentPositionMs)
            val progress = if (state.durationMs > 0L) {
                ((state.currentPositionMs * SIDE_SEEK_BAR_MAX) / state.durationMs).toInt()
                    .coerceIn(0, SIDE_SEEK_BAR_MAX)
            } else {
                0
            }
            sidePanel.ktvSideSeekBar.progress = progress
        }

        sidePanel.ktvSideReplayBtn.isEnabled = current != null
        sidePanel.ktvSideReplayBtn.alpha = if (current != null) 1f else 0.35f
        sidePanel.ktvSidePlayPauseBtn.setImageResource(
            if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )
        sidePanel.ktvSideSkipBtn.isEnabled = current != null || state.upNextQueue.isNotEmpty()
        sidePanel.ktvSideStopBtn.isEnabled = current != null
        sidePanel.ktvSideRetryBtn.isVisible = current != null && state.playerStatus == KtvPlayerStatus.ERROR
        sidePanel.ktvSideMuteBtn.setImageResource(
            if (state.isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up
        )

        sidePanel.ktvSidePitchResetBtn.text =
            KtvUiFormatters.formatPitchSemitones(this, state.pitchSemitones)
        sidePanel.ktvSideSpeedBtn.text = KtvUiFormatters.formatSpeed(state.playbackSpeed)
        sidePanel.ktvSideFavoriteBtn.isEnabled = current != null
        sidePanel.ktvSideFavoriteBtn.alpha = if (current != null) 1f else 0.35f
        sidePanel.ktvSideFavoriteBtn.setImageResource(
            if (state.isCurrentFavorite) R.drawable.ic_bookmark else R.drawable.ic_bookmark_outlined
        )

        sidePanel.ktvSideAudioModeBtn.setText(KtvUiFormatters.audioModeLabelRes(state.audioChannelMode))
        sidePanel.ktvSideSubtitleBtn.setText(
            if (state.subtitlesEnabled) R.string.ktv_subtitles_on else R.string.ktv_subtitles_off
        )
        sidePanel.ktvSideHdmiScaleBtn.setText(KtvUiFormatters.hdmiScaleLabelRes(state.hdmiResizeMode))
        sidePanel.ktvSideHdmiScaleBtn.setIconResource(KtvUiFormatters.hdmiScaleIconRes(state.hdmiResizeMode))

        suppressSideDuplicatesSwitchCallback = true
        sidePanel.ktvSidePreventDuplicatesSwitch.isChecked = state.preventDuplicates
        suppressSideDuplicatesSwitchCallback = false

        sidePanel.ktvSideShuffleBtn.isEnabled = state.upNextQueue.size >= 2
        sidePanel.ktvSideShuffleBtn.alpha = if (state.upNextQueue.size >= 2) 1f else 0.35f
        sidePanel.ktvSideTabQueueBtn.text = getString(R.string.ktv_tab_queue, state.upNextQueue.size)
        sidePanel.ktvSideTabFavoritesBtn.text = getString(R.string.ktv_tab_favorites, state.favorites.size)
        sidePanel.ktvSideTabHistoryBtn.text = getString(R.string.ktv_tab_history, state.history.size)

        renderSideDockList(state)
    }

    private fun renderSideDockList(state: KtvPlaybackState) {
        val sidePanel = binding.ktvSideQueuePanel
        val favoriteIds = state.favorites.mapTo(HashSet()) { it.videoId }
        when (activeSideDockTab) {
            SideDockTab.QUEUE -> {
                sidePanel.ktvSideClearQueueBtn.isEnabled = state.upNextQueue.isNotEmpty()
                sidePanel.ktvSideClearQueueBtn.alpha = if (state.upNextQueue.isNotEmpty()) 1f else 0.35f
                sidePanel.ktvSideLibraryRecycler.isVisible = false
                sidePanel.ktvSideQueueRecycler.isVisible = state.upNextQueue.isNotEmpty()
                sidePanel.ktvSideEmptyQueueText.isVisible = state.upNextQueue.isEmpty()
                sidePanel.ktvSideEmptyQueueText.setText(R.string.ktv_queue_empty)
                sideQueueAdapter?.submitList(state.upNextQueue)
            }

            SideDockTab.FAVORITES -> {
                sidePanel.ktvSideClearQueueBtn.isEnabled = false
                sidePanel.ktvSideClearQueueBtn.alpha = 0.35f
                sidePanel.ktvSideQueueRecycler.isVisible = false
                sidePanel.ktvSideLibraryRecycler.isVisible = state.favorites.isNotEmpty()
                sidePanel.ktvSideEmptyQueueText.isVisible = state.favorites.isEmpty()
                sidePanel.ktvSideEmptyQueueText.setText(R.string.ktv_favorites_empty)
                sideLibraryAdapter?.submitList(
                    state.favorites.map { KtvLibrarySongAdapter.LibrarySongUiItem(it, isFavorite = true) }
                )
            }

            SideDockTab.HISTORY -> {
                sidePanel.ktvSideClearQueueBtn.isEnabled = state.history.isNotEmpty()
                sidePanel.ktvSideClearQueueBtn.alpha = if (state.history.isNotEmpty()) 1f else 0.35f
                sidePanel.ktvSideQueueRecycler.isVisible = false
                sidePanel.ktvSideLibraryRecycler.isVisible = state.history.isNotEmpty()
                sidePanel.ktvSideEmptyQueueText.isVisible = state.history.isEmpty()
                sidePanel.ktvSideEmptyQueueText.setText(R.string.ktv_history_empty)
                sideLibraryAdapter?.submitList(
                    state.history.map {
                        KtvLibrarySongAdapter.LibrarySongUiItem(it, isFavorite = it.videoId in favoriteIds)
                    }
                )
            }
        }
    }

    private fun openKtvQueueSheet() {
        if (supportFragmentManager.findFragmentByTag(KtvQueueBottomSheet.TAG) == null) {
            KtvQueueBottomSheet().show(supportFragmentManager, KtvQueueBottomSheet.TAG)
        }
    }

    fun submitKtvQuickSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        if (this::searchItem.isInitialized && searchItem.isActionViewExpanded) {
            searchItem.collapseActionView()
        }
        navController.navigate(NavDirections.showSearchResults(trimmed))
        addSearchQueryToHistory(trimmed)
    }

    /**
     * Works around a bug in the material design library that causes the
     * selection indicator to be too small on large-screen devices.
     */
    private fun fixBottomNavSelectionIndicatorWidth() {
        val menuView =
            binding.bottomNav.getChildAt(0) as? ViewGroup ?: return

        val selectedId = binding.bottomNav.selectedItemId
        val selectedIndex = (0 until binding.bottomNav.menu.size)
            .firstOrNull { binding.bottomNav.menu[it].itemId == selectedId }
            ?: return

        val selectedChild = menuView.getChildAt(selectedIndex) ?: return
        selectedChild.doOnPreDraw {
            // trigger a re-draw of the highlight indicator
            @SuppressLint("RestrictedApi")
            (menuView as NavigationBarMenuView).itemActiveIndicatorEnabled = true
        }
    }

    /**
     * Deselect all bottom bar items
     */
    private fun deselectBottomBarItems() {
        binding.bottomNav.menu.setGroupCheckable(0, true, false)
        for (child in binding.bottomNav.menu.children) {
            child.isChecked = false
        }
        binding.bottomNav.menu.setGroupCheckable(0, true, true)
    }

    /**
     * Try to find a scroll or recycler view and scroll it back to the top
     */
    private fun tryScrollToTop(view: View?) {
        val scrollView = view?.allViews
            ?.firstOrNull { it is ScrollView || it is NestedScrollView || it is RecyclerView }
        when (scrollView) {
            is ScrollView -> scrollView.smoothScrollTo(0, 0)
            is NestedScrollView -> scrollView.smoothScrollTo(0, 0)
            is RecyclerView -> scrollView.smoothScrollToPosition(0)
        }
    }

    /**
     * Initialize the notification badge showing the amount of new videos
     */
    private fun setupSubscriptionsBadge() {
        if (!PreferenceHelper.getBoolean(
                PreferenceKeys.NEW_VIDEOS_BADGE,
                false
            )
        ) {
            return
        }

        subscriptionsViewModel.fetchSubscriptions(this)

        subscriptionsViewModel.videoFeed.observe(this) { feed ->
            val lastCheckedFeedTime = PreferenceHelper.getLastCheckedFeedTime(seenByUser = true)
            val lastSeenVideoIndex = feed.orEmpty()
                .filter { !it.isUpcoming }
                .indexOfFirst { it.uploaded <= lastCheckedFeedTime }
            if (lastSeenVideoIndex < 1) return@observe

            binding.bottomNav.getOrCreateBadge(R.id.subscriptionsFragment).apply {
                number = lastSeenVideoIndex
                backgroundColor = ThemeHelper.getThemeColor(
                    this@MainActivity,
                    androidx.appcompat.R.attr.colorPrimary
                )
                badgeTextColor = ThemeHelper.getThemeColor(
                    this@MainActivity,
                    com.google.android.material.R.attr.colorOnPrimary
                )
            }
        }
    }

    private fun isSearchInProgress(): Boolean {
        if (!this::navController.isInitialized) return false
        val id = navController.currentDestination?.id ?: return false

        return id in listOf(
            R.id.searchFragment,
            R.id.searchResultFragment,
            R.id.channelFragment,
            R.id.playlistFragment
        )
    }

    private fun addSearchQueryToHistory(query: String) {
        val searchHistoryEnabled =
            PreferenceHelper.getBoolean(PreferenceKeys.SEARCH_HISTORY_TOGGLE, true)
        if (searchHistoryEnabled && query.isNotEmpty()) {
            lifecycleScope.launch(Dispatchers.IO) {
                val newItem = SearchHistoryItem(query.trim())
                DatabaseHelper.addToSearchHistory(newItem)
            }
        }
    }

    override fun invalidateMenu() {
        // Don't invalidate menu when in search in progress
        // this is a workaround as there is bug in android code
        // details of bug: https://issuetracker.google.com/issues/244336571
        if (isSearchInProgress()) {
            return
        }
        super.invalidateMenu()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        // Inflate the menu; this adds items to the action bar if it is present.
        menuInflater.inflate(R.menu.action_bar, menu)

        // stuff for the search in the topBar
        val searchItem = menu.findItem(R.id.action_search)
        this.searchItem = searchItem
        searchView = searchItem.actionView as SearchView

        // automatically set a different search icon in the playlists
        navController.addOnDestinationChangedListener { _, destination, _ ->
            currentSearchType = when (destination.id) {
                R.id.downloadsFragment -> SearchType.DOWNLOADS
                R.id.playlistFragment -> SearchType.PLAYLIST
                else -> SearchType.ONLINE
            }
            // clear query in unused page so that they're reset when visiting the page the next time
            if (currentSearchType != SearchType.DOWNLOADS) downloadViewModel.setQuery(null)
            if (currentSearchType != SearchType.PLAYLIST) playlistViewModel.setQuery(null)

            val searchIconResource = when (currentSearchType) {
                SearchType.DOWNLOADS -> R.drawable.ic_download_search
                SearchType.PLAYLIST -> R.drawable.ic_playlist_search
                SearchType.ONLINE -> R.drawable.ic_search
            }

            searchItem.setIcon(searchIconResource)
        }

        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String): Boolean {
                searchView.clearFocus()

                // playlist and download search don't do anything on submit
                // as they search while typing
                if (currentSearchType != SearchType.ONLINE) return true

                // handle inserted YouTube-like URLs and directly open the referenced
                // channel, playlist or video instead of showing search results
                if (query.toHttpUrlOrNull() != null) {
                    val queryIntent = IntentHelper.resolveType(query.toUri())

                    val didNavigate = navigateToMediaByIntent(queryIntent) {
                        navController.popBackStack(R.id.searchFragment, true)
                        searchItem.collapseActionView()
                    }
                    if (didNavigate) return true
                }

                navController.navigate(NavDirections.showSearchResults(query))

                addSearchQueryToHistory(query)

                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                when (currentSearchType) {
                    SearchType.ONLINE -> {
                        if (!shouldOpenSuggestions) return true

                        // Prevent navigation when search view is collapsed
                        if (searchView.isIconified ||
                            binding.bottomNav.menu.children.any {
                                it.itemId == navController.currentDestination?.id
                            }
                        ) {
                            return true
                        }

                        // prevent malicious navigation when the search view is getting collapsed
                        if (navController.currentDestination?.id == R.id.searchResultFragment && newText == null) {
                            return false
                        }

                        if (navController.currentDestination?.id != R.id.searchFragment) {
                            navController.navigate(
                                R.id.searchFragment,
                                bundleOf(IntentData.query to newText)
                            )
                        } else {
                            searchViewModel.setQuery(newText)
                        }
                    }

                    SearchType.PLAYLIST -> {
                        playlistViewModel.setQuery(newText)
                    }

                    SearchType.DOWNLOADS -> {
                        downloadViewModel.setQuery(newText)
                    }
                }

                return true
            }
        })

        searchItem.setOnActionExpandListener(object : MenuItem.OnActionExpandListener {
            override fun onMenuItemActionExpand(item: MenuItem): Boolean {
                if (currentSearchType == SearchType.ONLINE && navController.currentDestination?.id != R.id.searchResultFragment) {
                    searchViewModel.setQuery(null)
                    navController.navigate(R.id.openSearch)
                }
                item.setShowAsAction(
                    MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW
                )
                return true
            }

            override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
                // Handover back press to `BackPressedDispatcher` if not on a root destination
                if (navController.previousBackStackEntry != null) {
                    this@MainActivity.onBackPressedDispatcher.onBackPressed()
                }

                // Suppress collapsing of search when search in progress.
                return !isSearchInProgress()
            }
        })

        // handle search queries passed by the intent
        if (savedSearchQuery != null) {
            searchItem.expandActionView()
            searchView.setQuery(savedSearchQuery, true)
            savedSearchQuery = null
        }

        return super.onCreateOptionsMenu(menu)
    }

    /**
     * Update the query text in the search bar without opening the search suggestions
     */
    fun setQuerySilent(query: String) {
        if (!this::searchView.isInitialized) return

        shouldOpenSuggestions = false
        searchView.setQuery(query, false)
        shouldOpenSuggestions = true
    }

    /**
     * Update the query text in the search bar and load the search suggestions
     * @param submit whether to immediately load the search results (not suggestions)
     */
    fun setQuery(query: String, submit: Boolean) {
        if (::searchView.isInitialized) searchView.setQuery(query, submit)
    }

    private fun loadIntentData() {
        // If activity is running in PiP mode, then start it in front.
        if (PictureInPictureCompat.isInPictureInPictureMode(this)) {
            val nIntent = Intent(this, MainActivity::class.java)
            nIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(nIntent)
        }

        if (intent?.getBooleanExtra(IntentData.maximizePlayer, false) == true) {
            // attempt to open the current video player fragment
            if (intent?.getBooleanExtra(IntentData.audioOnly, false) == false) {
                runOnPlayerFragment { binding.playerMotionLayout.transitionToStart(); true }
                return
            }

            // if it's an audio only session, attempt to maximize the audio player or create a new one
            if (runOnAudioPlayerFragment { binding.playerMotionLayout.transitionToStart(); true }) return

            val offlinePlayer = intent!!.getBooleanExtra(IntentData.offlinePlayer, false)
            NavigationHelper.openAudioPlayerFragment(this, offlinePlayer = offlinePlayer)
            return
        }

        // navigate to (temporary) playlist or channel if available
        if (navigateToMediaByIntent(intent)) return

        // Get saved search query if available
        intent?.getStringExtra(IntentData.query)?.let {
            savedSearchQuery = it
        }

        // Open the Downloads screen if requested
        if (intent?.getBooleanExtra(IntentData.OPEN_DOWNLOADS, false) == true) {
            navController.navigate(R.id.downloadsFragment)
            return
        }

        // Handle navigation from app shortcuts (Home, Trends, etc.)
        intent?.getStringExtra(IntentData.fragmentToOpen)?.let {
            ShortcutManagerCompat.reportShortcutUsed(this, it)
            when (it) {
                TopLevelDestination.Home.route -> navController.navigate(R.id.homeFragment)
                TopLevelDestination.Trends.route -> navController.navigate(R.id.trendsFragment)
                TopLevelDestination.Subscriptions.route -> navController.navigate(R.id.subscriptionsFragment)
                TopLevelDestination.Library.route -> navController.navigate(R.id.libraryFragment)
            }
        }

        // Rebind the download service if the user is currently downloading
        if (intent?.getBooleanExtra(IntentData.downloading, false) == true) {
            (supportFragmentManager.fragments.find { it is NavHostFragment })
                ?.childFragmentManager?.fragments?.forEach { fragment ->
                    (fragment as? DownloadsFragment)?.bindDownloadService()
                }
        }
    }

    /**
     * Navigates to the channel, video or playlist provided in the [Intent] if available
     *
     * @return Whether the method handled the event and triggered the navigation to a new fragment
     */
    fun navigateToMediaByIntent(intent: Intent, actionBefore: () -> Unit = {}): Boolean {
        intent.getParcelableExtra<ChannelIdentifier>(IntentData.channelIdentifier)?.let {
            actionBefore()
            navController.navigate(NavDirections.openChannel(it))
            return true
        }
        intent.getStringExtra(IntentData.playlistId)?.let {
            actionBefore()
            navController.navigate(NavDirections.openPlaylist(playlistId = it))
            return true
        }
        intent.getStringArrayExtra(IntentData.videoIds)?.let {
            actionBefore()
            ImportTempPlaylistDialog()
                .apply {
                    arguments = bundleOf(
                        IntentData.playlistName to intent.getStringExtra(IntentData.playlistName),
                        IntentData.videoIds to it
                    )
                }
                .show(supportFragmentManager, null)
            return true
        }

        intent.getStringExtra(IntentData.videoId)?.let {
            // the below explained work around only seems to work on Android 11 and above
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && binding.bottomNav.menu.isNotEmpty()) {
                // the bottom navigation bar has to be created before opening the video
                // otherwise the player layout measures aren't calculated properly
                // and the miniplayer is opened at a closed state and overlapping the navigation bar
                binding.bottomNav.viewTreeObserver.addOnGlobalLayoutListener(object :
                    ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        navigationVideo(it)

                        binding.bottomNav.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    }
                })
            } else {
                navigationVideo(it)
            }

            return true
        }

        return false
    }

    private fun navigationVideo(videoId: String) {
        NavigationHelper.navigateVideo(
            context = this@MainActivity,
            playerData = PlayerData(
                videoId = videoId,
                timestamp = intent.getLongExtra(IntentData.timeStamp, 0L)
            ),
        )
    }

    private fun navigateToBottomSelectedItem(item: MenuItem): Boolean {
        if (item.itemId == R.id.subscriptionsFragment) {
            binding.bottomNav.removeBadge(R.id.subscriptionsFragment)
        }

        // Remove focus from search view when navigating to bottom view.
        searchItem.collapseActionView()

        return item.onNavDestinationSelected(navController)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()

        runOnPlayerFragment {
            onUserLeaveHint()
            true
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        this.intent = intent
        loadIntentData()
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        // don't forward key events to the player while the search text input is used
        if (this::searchItem.isInitialized && searchItem.isActionViewExpanded) return false

        if (KtvPlaybackManager.isKtvModeEnabled() && handleKtvRemoteKey(keyCode)) {
            return true
        }

        if (runOnPlayerFragment { this@runOnPlayerFragment.onKeyUp(keyCode, event) }) {
            return true
        }

        return super.onKeyUp(keyCode, event)
    }

    private fun handleKtvRemoteKey(keyCode: Int): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                KtvPlaybackManager.togglePlayPause()
                true
            }

            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                KtvPlaybackManager.skipCurrent()
                true
            }

            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                KtvPlaybackManager.replayCurrent()
                true
            }

            KeyEvent.KEYCODE_MEDIA_STOP -> {
                KtvPlaybackManager.stopPlayback()
                true
            }

            KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_MUTE -> {
                KtvPlaybackManager.toggleMute()
                true
            }

            KeyEvent.KEYCODE_CAPTIONS -> {
                KtvPlaybackManager.toggleSubtitles()
                true
            }

            KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> {
                KtvPlaybackManager.cycleAudioChannelMode()
                true
            }

            else -> false
        }
    }

    fun startPlaylistExport(
        playlistId: String,
        playlistName: String,
        format: ImportFormat,
        includeTimestamp: Boolean
    ) {
        playlistExportFormat = format
        exportPlaylistId = playlistId

        val fileName =
            BackupRestoreSettings.getExportFileName(this, format, playlistName, includeTimestamp)
        createPlaylistsFile.launch(fileName)
    }

    private fun showUserInfoDialogIfNeeded() {
        // don't show the update information dialog for debug builds
        if (BuildConfig.DEBUG) return

        val lastShownVersionCode =
            PreferenceHelper.getInt(PreferenceKeys.LAST_SHOWN_INFO_MESSAGE_VERSION_CODE, -1)

        // mapping of version code to info message
        val infoMessages = emptyList<Pair<Int, String>>()

        val message =
            infoMessages.lastOrNull { (versionCode, _) -> versionCode > lastShownVersionCode }?.second
                ?: return

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.update_information)
            .setMessage(message)
            .setNegativeButton(R.string.okay, null)
            .setPositiveButton(R.string.never_show_again) { _, _ ->
                PreferenceHelper.putInt(
                    PreferenceKeys.LAST_SHOWN_INFO_MESSAGE_VERSION_CODE,
                    BuildConfig.VERSION_CODE
                )
            }
            .show()
    }

    override fun minimizePlayerContainerLayout() {
        binding.mainMotionLayout.transitionToEnd()
    }

    override fun maximizePlayerContainerLayout() {
        binding.mainMotionLayout.transitionToStart()
    }

    override fun setPlayerContainerProgress(progress: Float) {
        if (!NavBarHelper.hasTabs()) return

        binding.mainMotionLayout.progress = progress
    }

    /**
     * @return whether the search view focus was cleared successfully
     */
    override fun clearSearchViewFocus(): Boolean {
        if (!this::searchView.isInitialized || !searchView.anyChildFocused()) return false

        searchView.clearFocus()
        return true
    }

    companion object {
        const val MINIMUM_SCREEN_SIZE_TABLET = 600
        private const val SIDE_SEEK_BAR_MAX = 1000
    }
}
