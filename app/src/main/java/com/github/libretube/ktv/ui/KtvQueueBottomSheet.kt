package com.github.libretube.ktv.ui

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.R
import com.github.libretube.databinding.SheetKtvQueueBinding
import com.github.libretube.ktv.manager.KtvPlaybackManager
import com.github.libretube.ktv.model.KtvDisplayStatus
import com.github.libretube.ktv.model.KtvPlaybackState
import com.github.libretube.ktv.model.KtvPlayerStatus
import com.github.libretube.ui.sheets.ExpandedBottomSheet
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Full touchscreen KTV console bottom sheet:
 * - HDMI display / mirroring status banner
 * - Now Playing transport, live progress seek, Key/Pitch shift (-6..+6), Tempo, independent volume
 * - Audio channel / vocal reduction, Subtitles, HDMI Fit/Fill, Favorite current song
 * - Tabbed list switching between reorderable Up-Next Queue, KTV Favorites, and Sung History
 */
class KtvQueueBottomSheet : ExpandedBottomSheet(R.layout.sheet_ktv_queue) {

    private enum class SheetTab {
        QUEUE,
        FAVORITES,
        HISTORY
    }

    private var _binding: SheetKtvQueueBinding? = null
    private val binding get() = _binding!!

    private lateinit var queueAdapter: KtvQueueAdapter
    private lateinit var libraryAdapter: KtvLibrarySongAdapter
    private lateinit var itemTouchHelper: ItemTouchHelper

    private var activeTab: SheetTab = SheetTab.QUEUE
    private var suppressSwitchCallbacks = false
    private var isUserSeeking = false
    private var isUserAdjustingVolume = false
    private var latestDurationMs = 0L
    private var latestState: KtvPlaybackState = KtvPlaybackManager.state.value

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val targetUri = uri ?: return@registerForActivityResult
        val jsonPayload = KtvPlaybackManager.exportBackupJson()
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                requireContext().contentResolver.openOutputStream(targetUri)?.bufferedWriter()?.use {
                    it.write(jsonPayload)
                } != null
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    requireContext(),
                    if (ok) R.string.ktv_backup_export_success else R.string.ktv_backup_error,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val targetUri = uri ?: return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val rawJson = runCatching {
                requireContext().contentResolver.openInputStream(targetUri)?.bufferedReader()?.use {
                    it.readText()
                }
            }.getOrNull()
            withContext(Dispatchers.Main) {
                val restored = rawJson?.let { KtvPlaybackManager.importBackupJson(it) }
                if (restored != null) {
                    Toast.makeText(
                        requireContext(),
                        getString(
                            R.string.ktv_backup_import_success,
                            restored.upNextQueue.size,
                            restored.favorites.size,
                            restored.songbooks.size
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(requireContext(), R.string.ktv_backup_error, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        _binding = SheetKtvQueueBinding.bind(view)
        super.onViewCreated(view, savedInstanceState)

        setupRecyclerViews()
        setupControls()
        observeKtvState()
    }

    private fun setupRecyclerViews() {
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

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                // Removal is handled explicitly via the remove button to avoid accidental swipes on touchscreens.
            }
        }
        itemTouchHelper = ItemTouchHelper(touchCallback)

        queueAdapter = KtvQueueAdapter(
            onPinToTop = { index -> KtvPlaybackManager.pinToTop(index) },
            onMoveUp = { index -> KtvPlaybackManager.moveQueueItem(index, index - 1) },
            onMoveDown = { index -> KtvPlaybackManager.moveQueueItem(index, index + 1) },
            onRemove = { index -> KtvPlaybackManager.removeFromQueue(index) },
            onStartDrag = { holder -> itemTouchHelper.startDrag(holder) }
        )

        binding.ktvQueueRecycler.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = queueAdapter
        }
        itemTouchHelper.attachToRecyclerView(binding.ktvQueueRecycler)

        libraryAdapter = KtvLibrarySongAdapter(
            onEnqueue = { video -> KtvPlaybackManager.onVideoCardClicked(requireContext(), video) },
            onInsertNext = { video -> KtvPlaybackManager.enqueueNext(requireContext(), video) },
            onToggleFavorite = { video -> KtvPlaybackManager.toggleFavorite(video) }
        )

        binding.ktvLibraryRecycler.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = libraryAdapter
        }
    }

    private fun setupControls() {
        binding.ktvSheetCloseBtn.setOnClickListener { dismiss() }
        binding.ktvSheetReplayBtn.setOnClickListener { KtvPlaybackManager.replayCurrent() }
        binding.ktvSheetPlayPauseBtn.setOnClickListener { KtvPlaybackManager.togglePlayPause() }
        binding.ktvSheetSkipBtn.setOnClickListener { KtvPlaybackManager.skipCurrent() }
        binding.ktvSheetStopBtn.setOnClickListener { KtvPlaybackManager.stopPlayback() }
        binding.ktvSheetRetryBtn.setOnClickListener { KtvPlaybackManager.retryCurrent() }
        binding.ktvSheetFallbackRetryBtn.setOnClickListener {
            KtvPlaybackManager.retryCurrentWithFallback()
        }

        binding.ktvSheetPitchDownBtn.setOnClickListener { KtvPlaybackManager.shiftPitch(-1) }
        binding.ktvSheetPitchResetBtn.setOnClickListener { KtvPlaybackManager.resetPitch() }
        binding.ktvSheetPitchUpBtn.setOnClickListener { KtvPlaybackManager.shiftPitch(+1) }
        binding.ktvSheetSpeedBtn.setOnClickListener { KtvPlaybackManager.cyclePlaybackSpeed() }
        binding.ktvSheetFavoriteBtn.setOnClickListener { KtvPlaybackManager.toggleCurrentFavorite() }

        binding.ktvSheetAudioModeBtn.setOnClickListener { KtvPlaybackManager.cycleAudioChannelMode() }
        binding.ktvSheetMuteBtn.setOnClickListener { KtvPlaybackManager.toggleMute() }
        binding.ktvSheetSubtitleBtn.setOnClickListener { KtvPlaybackManager.toggleSubtitles() }
        binding.ktvSheetHdmiScaleBtn.setOnClickListener { KtvPlaybackManager.toggleHdmiResizeMode() }
        binding.ktvShuffleQueueBtn.setOnClickListener { KtvPlaybackManager.shuffleQueue() }

        binding.ktvSheetSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && latestDurationMs > 0L) {
                    val previewMs = (latestDurationMs * progress) / SEEK_BAR_MAX
                    binding.ktvSheetCurrentTime.text = KtvUiFormatters.formatTimeMs(previewMs)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = false
                val progress = seekBar?.progress ?: return
                if (latestDurationMs > 0L) {
                    val targetMs = (latestDurationMs * progress) / SEEK_BAR_MAX
                    KtvPlaybackManager.seekTo(targetMs)
                }
            }
        })

        binding.ktvSheetVolumeBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    binding.ktvSheetVolumeText.text = getString(R.string.ktv_volume_percent, progress)
                    KtvPlaybackManager.setVolume(progress / 100f)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserAdjustingVolume = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserAdjustingVolume = false
            }
        })

        binding.ktvPreventDuplicatesSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressSwitchCallbacks) KtvPlaybackManager.setPreventDuplicates(isChecked)
        }

        binding.ktvAutoSkipErrorSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressSwitchCallbacks) KtvPlaybackManager.setAutoSkipOnError(isChecked)
        }

        binding.ktvResetPitchSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressSwitchCallbacks) KtvPlaybackManager.setResetPitchOnNextSong(isChecked)
        }

        binding.ktvHdmiNextCornerSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressSwitchCallbacks) KtvPlaybackManager.setShowHdmiUpNextOverlay(isChecked)
        }

        binding.ktvNewPipeFallbackSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressSwitchCallbacks) KtvPlaybackManager.setNewPipeFallbackEnabled(isChecked)
        }

        binding.ktvSongbooksBtn.setOnClickListener {
            showSongbooksDialog()
        }

        binding.ktvBackupBtn.setOnClickListener {
            showBackupDialog()
        }

        binding.ktvClearQueueBtn.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ktv_clear_queue)
                .setMessage(R.string.ktv_clear_queue_confirm)
                .setPositiveButton(R.string.okay) { _, _ -> KtvPlaybackManager.clearQueue() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        binding.ktvClearHistoryBtn.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ktv_clear_history)
                .setMessage(R.string.ktv_clear_history_confirm)
                .setPositiveButton(R.string.okay) { _, _ -> KtvPlaybackManager.clearHistory() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        binding.ktvSheetTabGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            activeTab = when (checkedId) {
                R.id.ktvTabFavoritesBtn -> SheetTab.FAVORITES
                R.id.ktvTabHistoryBtn -> SheetTab.HISTORY
                else -> SheetTab.QUEUE
            }
            renderActiveTabList(latestState)
        }
    }

    private fun observeKtvState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                KtvPlaybackManager.state.collect { state ->
                    latestState = state
                    renderState(state)
                }
            }
        }
    }

    private fun renderState(state: KtvPlaybackState) {
        // 1. Display / mirroring status banner
        if (state.displayStatus == KtvDisplayStatus.INDEPENDENT_HDMI_CONNECTED) {
            binding.ktvDisplayBannerIcon.setImageResource(R.drawable.ic_device)
            val displayName = state.externalDisplayName.orEmpty()
            val resolution = state.externalDisplayResolution?.formatWithRefreshRate()
            binding.ktvDisplayBannerText.text = if (resolution != null) {
                getString(R.string.ktv_display_hdmi_connected_with_res, displayName, resolution)
            } else {
                getString(R.string.ktv_display_hdmi_connected, displayName)
            }
        } else {
            binding.ktvDisplayBannerIcon.setImageResource(R.drawable.ic_warning)
            binding.ktvDisplayBannerText.text =
                state.displayLimitationMessage ?: getString(R.string.ktv_display_mirroring_limitation)
        }

        // 2. Current playing video + live progress
        val current = state.currentVideo
        binding.ktvSheetCurrentTitle.text = current?.title ?: getString(R.string.ktv_idle_now_playing)
        binding.ktvSheetCurrentMeta.text = KtvUiFormatters.formatMetaStatus(requireContext(), state)

        latestDurationMs = state.durationMs
        binding.ktvSheetTotalTime.text = KtvUiFormatters.formatTimeMs(state.durationMs)
        binding.ktvSheetSeekBar.isEnabled = current != null && state.durationMs > 0L
        if (!isUserSeeking) {
            binding.ktvSheetCurrentTime.text = KtvUiFormatters.formatTimeMs(state.currentPositionMs)
            val progress = if (state.durationMs > 0L) {
                ((state.currentPositionMs * SEEK_BAR_MAX) / state.durationMs).toInt().coerceIn(0, SEEK_BAR_MAX)
            } else {
                0
            }
            binding.ktvSheetSeekBar.progress = progress
        }

        binding.ktvSheetReplayBtn.isEnabled = current != null
        binding.ktvSheetReplayBtn.alpha = if (current != null) 1f else 0.35f
        binding.ktvSheetPlayPauseBtn.setImageResource(
            if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )
        binding.ktvSheetSkipBtn.isEnabled = current != null || state.upNextQueue.isNotEmpty()
        binding.ktvSheetStopBtn.isEnabled = current != null
        binding.ktvSheetRetryBtn.isVisible = current != null && state.playerStatus == KtvPlayerStatus.ERROR
        binding.ktvSheetFallbackRetryBtn.isVisible =
            current != null &&
                state.playerStatus == KtvPlayerStatus.ERROR &&
                state.newPipeFallbackEnabled

        // 3. Key/Pitch, Tempo, Favorite, Audio Mode, Subtitles, HDMI Scaling, Volume
        binding.ktvSheetPitchResetBtn.text =
            KtvUiFormatters.formatPitchSemitones(requireContext(), state.pitchSemitones)
        binding.ktvSheetSpeedBtn.text = KtvUiFormatters.formatSpeed(state.playbackSpeed)
        binding.ktvSheetFavoriteBtn.isEnabled = current != null
        binding.ktvSheetFavoriteBtn.alpha = if (current != null) 1f else 0.35f
        binding.ktvSheetFavoriteBtn.setImageResource(
            if (state.isCurrentFavorite) R.drawable.ic_bookmark else R.drawable.ic_bookmark_outlined
        )

        binding.ktvSheetAudioModeBtn.setText(KtvUiFormatters.audioModeLabelRes(state.audioChannelMode))
        binding.ktvSheetMuteBtn.setImageResource(
            if (state.isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up
        )
        if (!isUserAdjustingVolume) {
            val volPercent = if (state.isMuted) 0 else (state.volumeLevel * 100f).roundToInt().coerceIn(0, 100)
            binding.ktvSheetVolumeBar.progress = volPercent
            binding.ktvSheetVolumeText.text = getString(R.string.ktv_volume_percent, volPercent)
        }

        binding.ktvSheetSubtitleBtn.setText(
            if (state.subtitlesEnabled) R.string.ktv_subtitles_on else R.string.ktv_subtitles_off
        )
        binding.ktvSheetHdmiScaleBtn.setText(KtvUiFormatters.hdmiScaleLabelRes(state.hdmiResizeMode))
        binding.ktvSheetHdmiScaleBtn.setIconResource(KtvUiFormatters.hdmiScaleIconRes(state.hdmiResizeMode))

        // 4. Switches, Resolver Status & Queue Actions
        suppressSwitchCallbacks = true
        binding.ktvPreventDuplicatesSwitch.isChecked = state.preventDuplicates
        binding.ktvAutoSkipErrorSwitch.isChecked = state.autoSkipOnError
        binding.ktvResetPitchSwitch.isChecked = state.resetPitchOnNextSong
        binding.ktvHdmiNextCornerSwitch.isChecked = state.showHdmiUpNextOverlay
        binding.ktvNewPipeFallbackSwitch.isChecked = state.newPipeFallbackEnabled
        suppressSwitchCallbacks = false

        binding.ktvResolverStatusText.setText(
            when {
                state.usingFallbackResolver -> R.string.ktv_resolver_status_fallback
                !state.activeStreamResolverName.isNullOrBlank() -> R.string.ktv_resolver_status_primary
                state.newPipeFallbackEnabled -> R.string.ktv_resolver_status_idle_enabled
                else -> R.string.ktv_resolver_status_idle_disabled
            }
        )

        binding.ktvShuffleQueueBtn.isEnabled = state.upNextQueue.size >= 2
        binding.ktvClearQueueBtn.isEnabled = state.upNextQueue.isNotEmpty()

        // 5. Tab badges & Active List
        binding.ktvTabQueueBtn.text = getString(R.string.ktv_tab_queue, state.upNextQueue.size)
        binding.ktvTabFavoritesBtn.text = getString(R.string.ktv_tab_favorites, state.favorites.size)
        binding.ktvTabHistoryBtn.text = getString(R.string.ktv_tab_history, state.history.size)

        renderActiveTabList(state)
    }

    private fun renderActiveTabList(state: KtvPlaybackState) {
        val favoriteIds = state.favorites.mapTo(HashSet()) { it.videoId }
        when (activeTab) {
            SheetTab.QUEUE -> {
                binding.ktvClearHistoryBtn.isVisible = false
                binding.ktvLibraryRecycler.isVisible = false
                binding.ktvQueueRecycler.isVisible = state.upNextQueue.isNotEmpty()
                binding.ktvEmptyQueueText.isVisible = state.upNextQueue.isEmpty()
                binding.ktvEmptyQueueText.setText(R.string.ktv_queue_empty)
                queueAdapter.submitList(state.upNextQueue)
            }

            SheetTab.FAVORITES -> {
                binding.ktvClearHistoryBtn.isVisible = false
                binding.ktvQueueRecycler.isVisible = false
                binding.ktvLibraryRecycler.isVisible = state.favorites.isNotEmpty()
                binding.ktvEmptyQueueText.isVisible = state.favorites.isEmpty()
                binding.ktvEmptyQueueText.setText(R.string.ktv_favorites_empty)
                libraryAdapter.submitList(
                    state.favorites.map { KtvLibrarySongAdapter.LibrarySongUiItem(it, isFavorite = true) }
                )
            }

            SheetTab.HISTORY -> {
                binding.ktvClearHistoryBtn.isVisible = state.history.isNotEmpty()
                binding.ktvQueueRecycler.isVisible = false
                binding.ktvLibraryRecycler.isVisible = state.history.isNotEmpty()
                binding.ktvEmptyQueueText.isVisible = state.history.isEmpty()
                binding.ktvEmptyQueueText.setText(R.string.ktv_history_empty)
                libraryAdapter.submitList(
                    state.history.map {
                        KtvLibrarySongAdapter.LibrarySongUiItem(it, isFavorite = it.videoId in favoriteIds)
                    }
                )
            }
        }
    }

    private fun showSongbooksDialog() {
        val books = latestState.songbooks
        val items = mutableListOf(getString(R.string.ktv_songbook_save_current))
        books.forEach { book ->
            items.add(getString(R.string.ktv_songbook_item_format, book.name, book.songs.size))
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ktv_songbooks_title)
            .setItems(items.toTypedArray()) { _, which ->
                if (which == 0) {
                    promptSaveCurrentSongbook()
                } else {
                    val selected = books.getOrNull(which - 1) ?: return@setItems
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(selected.name)
                        .setMessage(getString(R.string.ktv_songbook_item_format, selected.name, selected.songs.size))
                        .setPositiveButton(R.string.ktv_songbook_load) { _, _ ->
                            KtvPlaybackManager.loadSongbook(requireContext(), selected.id)
                        }
                        .setNegativeButton(R.string.ktv_songbook_delete) { _, _ ->
                            KtvPlaybackManager.deleteSongbook(selected.id)
                        }
                        .setNeutralButton(R.string.cancel, null)
                        .show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun promptSaveCurrentSongbook() {
        if (latestState.currentVideo == null && latestState.upNextQueue.isEmpty()) {
            Toast.makeText(requireContext(), R.string.ktv_songbook_nothing_to_save, Toast.LENGTH_SHORT).show()
            return
        }
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.ktv_songbook_name_hint)
            setSingleLine(true)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ktv_songbook_save_current)
            .setView(input)
            .setPositiveButton(R.string.okay) { _, _ ->
                val saved = KtvPlaybackManager.saveCurrentAsSongbook(input.text?.toString().orEmpty())
                if (saved != null) {
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.ktv_songbook_saved, saved.name, saved.songs.size),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showBackupDialog() {
        val options = arrayOf(
            getString(R.string.ktv_backup_export),
            getString(R.string.ktv_backup_import)
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ktv_backup_dialog_title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> exportBackupLauncher.launch("libretube_ktv_backup.json")
                    1 -> importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "KtvQueueBottomSheet"
        private const val SEEK_BAR_MAX = 1000
    }
}
