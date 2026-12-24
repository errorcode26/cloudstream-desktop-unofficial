package com.lagradost.cloudstream3.desktop.ui.screens.player

import com.lagradost.cloudstream3.desktop.player.DesktopMpvEngine
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PlayerState {
    internal val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()
    internal val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()
    internal val _bufferMs = MutableStateFlow(0L)
    val bufferMs: StateFlow<Long> = _bufferMs.asStateFlow()
    internal val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()
    internal val _isBuffering = MutableStateFlow(true)
    val isBuffering: StateFlow<Boolean> = _isBuffering.asStateFlow()
    internal val _isProbing = MutableStateFlow(false)
    val isProbing: StateFlow<Boolean> = _isProbing.asStateFlow()
    internal val _volume = MutableStateFlow(com.lagradost.common.storage.DesktopDataStore.getKey<Float>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUDIO_VOLUME) ?: 100f)
    val volume: StateFlow<Float> = _volume.asStateFlow()
    internal val _isMuted = MutableStateFlow(com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUDIO_MUTED) ?: false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()
    internal val _playbackSpeed = MutableStateFlow(com.lagradost.common.storage.DesktopDataStore.getKey<Float>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_PLAYBACK_SPEED) ?: 1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()
    internal val _showControls = MutableStateFlow(true)
    val showControls: StateFlow<Boolean> = _showControls.asStateFlow()
    internal val _subtitleDelayMs = MutableStateFlow(0L)
    val subtitleDelayMs: StateFlow<Long> = _subtitleDelayMs.asStateFlow()
    internal val _isInterpolationEnabled = MutableStateFlow(
        com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_INTERPOLATION) ?: false,
    )
    val isInterpolationEnabled: StateFlow<Boolean> = _isInterpolationEnabled.asStateFlow()
    internal val _isAmbientModeEnabled = MutableStateFlow(
        com.lagradost.cloudstream3.desktop.player.PlayerConfig.isAmbientModeEnabled(),
    )
    val isAmbientModeEnabled: StateFlow<Boolean> = _isAmbientModeEnabled.asStateFlow()

    internal val _engineReloadRequested = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val engineReloadRequested: SharedFlow<Unit> = _engineReloadRequested.asSharedFlow()

    internal val _isSeekable = MutableStateFlow(true)
    val isSeekable: StateFlow<Boolean> = _isSeekable.asStateFlow()

    internal val _isLiveStream = MutableStateFlow(false)
    val isLiveStream: StateFlow<Boolean> = _isLiveStream.asStateFlow()

    internal val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    fun showToast(message: String) {
        com.lagradost.cloudstream3.desktop.utils.appScope.launch {
            _toastMessage.value = message
            kotlinx.coroutines.delay(4000)
            _toastMessage.compareAndSet(message, null)
        }
    }

    data class VideoTrack(
        val id: Int,
        val name: String,
        val isSelected: Boolean,
    )

    data class Chapter(
        val index: Int,
        val title: String,
        val timeMs: Long,
    )

    internal val _subtitleTracks = MutableStateFlow<List<VideoTrack>>(emptyList())
    val subtitleTracks: StateFlow<List<VideoTrack>> = _subtitleTracks.asStateFlow()
    internal val _audioTracks = MutableStateFlow<List<VideoTrack>>(emptyList())
    val audioTracks: StateFlow<List<VideoTrack>> = _audioTracks.asStateFlow()
    internal val _videoTracks = MutableStateFlow<List<VideoTrack>>(emptyList()) // New State for Qualities
    val videoTracks: StateFlow<List<VideoTrack>> = _videoTracks.asStateFlow()
    internal val _isAudioOnlyStream = MutableStateFlow(false)
    val isAudioOnlyStream: StateFlow<Boolean> = _isAudioOnlyStream.asStateFlow()
    internal val _isAudioMode = MutableStateFlow(false)
    val isAudioMode: StateFlow<Boolean> = _isAudioMode.asStateFlow()
    internal val _chapters = MutableStateFlow<List<Chapter>>(emptyList())
    val chapters: StateFlow<List<Chapter>> = _chapters.asStateFlow()
    internal val _currentChapterIndex = MutableStateFlow<Int>(-1)
    val currentChapterIndex: StateFlow<Int> = _currentChapterIndex.asStateFlow()
    internal val _activeLazyVideoTrackUrl = MutableStateFlow<String?>(null)
    val activeLazyVideoTrackUrl: StateFlow<String?> = _activeLazyVideoTrackUrl.asStateFlow()

    internal val _skipIntervals = MutableStateFlow<List<com.lagradost.cloudstream3.desktop.player.skip.SkipInterval>>(emptyList())
    val skipIntervals: StateFlow<List<com.lagradost.cloudstream3.desktop.player.skip.SkipInterval>> = _skipIntervals.asStateFlow()

    internal val _activeSkipInterval = MutableStateFlow<com.lagradost.cloudstream3.desktop.player.skip.SkipInterval?>(null)
    val activeSkipInterval: StateFlow<com.lagradost.cloudstream3.desktop.player.skip.SkipInterval?> = _activeSkipInterval.asStateFlow()
    internal val _autoFetchedSubtitles = MutableStateFlow<List<LazyTrack>>(emptyList())
    val autoFetchedSubtitles: StateFlow<List<LazyTrack>> = _autoFetchedSubtitles.asStateFlow()
    private var lastAutoFetchKey: String? = null

    internal val _activeShader = MutableStateFlow<String>(
        com.lagradost.common.storage.DesktopDataStore.getKey<String>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_ACTIVE_SHADER) ?: "None",
    )
    val activeShader: StateFlow<String> = _activeShader.asStateFlow()

    private val _subtitleOverrideEnabled = MutableStateFlow(
        com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(
            com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_ENABLE_SUB_OVERRIDE,
        ) ?: true,
    )
    val subtitleOverrideEnabled: StateFlow<Boolean> = _subtitleOverrideEnabled.asStateFlow()

    private val _subtitleSettingsVersion = MutableStateFlow(0L)
    val subtitleSettingsVersion: StateFlow<Long> = _subtitleSettingsVersion.asStateFlow()

    private val subtitlePrefsObserved = java.util.concurrent.atomic.AtomicBoolean(false)

    fun observeSubtitlePreferences(scope: kotlinx.coroutines.CoroutineScope) {
        if (!subtitlePrefsObserved.compareAndSet(false, true)) return
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.keyUpdates.collect { key ->
                applySubtitlePreferenceKey(key)
            }
        }
    }

    private fun applySubtitlePreferenceKey(key: String) {
        val cfg = com.lagradost.cloudstream3.desktop.player.PlayerConfig
        if (!key.startsWith("player_sub_") && key != cfg.PREF_ENABLE_SUB_OVERRIDE) return
        val store = com.lagradost.common.storage.DesktopDataStore
        when (key) {
            cfg.PREF_ENABLE_SUB_OVERRIDE -> {
                val enabled = store.getKey<Boolean>(key) ?: true
                _subtitleOverrideEnabled.value = enabled
                setSubtitleOverrideEnabled(enabled)
            }
            cfg.PREF_SUB_COLOR -> setMpvProperty("sub-color", store.getKey<String>(key) ?: "#FFFFFF")
            cfg.PREF_SUB_SIZE -> setMpvProperty("sub-font-size", store.getKey<String>(key) ?: "45")
            cfg.PREF_SUB_FONT -> setSubtitleFont(store.getKey<String>(key))
            cfg.PREF_SUB_BG -> setSubtitleBackground(store.getKey<String>(key) ?: "#00000000")
            cfg.PREF_SUB_BORDER_COLOR -> setMpvProperty("sub-border-color", store.getKey<String>(key) ?: "#000000")
            cfg.PREF_SUB_BORDER_SIZE -> setMpvProperty("sub-border-size", store.getKey<String>(key) ?: "3")
            cfg.PREF_SUB_SHADOW_COLOR -> setMpvProperty("sub-shadow-color", store.getKey<String>(key) ?: "#00000000")
            cfg.PREF_SUB_SHADOW_OFFSET -> setMpvProperty("sub-shadow-offset", store.getKey<String>(key) ?: "0")
            cfg.PREF_SUB_BLUR -> setMpvProperty("sub-blur", store.getKey<String>(key) ?: "0")
            cfg.PREF_SUB_BOLD -> setMpvProperty("sub-bold", store.getKey<String>(key) ?: "no")
            cfg.PREF_SUB_ITALIC -> setMpvProperty("sub-italic", store.getKey<String>(key) ?: "no")
            cfg.PREF_SUB_POS -> setSubtitlePosition((store.getKey<String>(key) ?: "100").toIntOrNull() ?: 100)
            cfg.PREF_SUB_REMOVE_CAPTIONS -> setSubFilterSdh(store.getKey<Boolean>(key) ?: false)
            cfg.PREF_SUB_REMOVE_BLOAT -> setSubFilterBloat(store.getKey<Boolean>(key) ?: true)
            cfg.PREF_SUB_UPPERCASE -> setSubUppercase(store.getKey<Boolean>(key) ?: false)
        }
        _subtitleSettingsVersion.value += 1L
    }

    // Video Stats
    internal val _videoCodec = MutableStateFlow("")
    val videoCodec: StateFlow<String> = _videoCodec.asStateFlow()
    internal val _audioCodec = MutableStateFlow("")
    val audioCodec: StateFlow<String> = _audioCodec.asStateFlow()
    internal val _hwdecCurrent = MutableStateFlow("")
    val hwdecCurrent: StateFlow<String> = _hwdecCurrent.asStateFlow()
    internal val _droppedFrames = MutableStateFlow(0L)
    val droppedFrames: StateFlow<Long> = _droppedFrames.asStateFlow()
    internal val _fps = MutableStateFlow(0.0)
    val fps: StateFlow<Double> = _fps.asStateFlow()
    internal val _resolution = MutableStateFlow("")
    val resolution: StateFlow<String> = _resolution.asStateFlow()
    internal val _videoBitrate = MutableStateFlow(0L)
    val videoBitrate: StateFlow<Long> = _videoBitrate.asStateFlow()
    internal val _audioBitrate = MutableStateFlow(0L)
    val audioBitrate: StateFlow<Long> = _audioBitrate.asStateFlow()
    internal val _fileSize = MutableStateFlow(0L)
    val fileSize: StateFlow<Long> = _fileSize.asStateFlow()
    internal val _showStats = MutableStateFlow(false)
    val showStats: StateFlow<Boolean> = _showStats.asStateFlow()

    private var engine: DesktopMpvEngine? = null
    val attachedEngine: DesktopMpvEngine? get() = engine

    @Volatile internal var lastSeekTime = 0L
    @Volatile internal var targetSeekMs = -1L

    fun isSeekingInProgress(): Boolean {
        val now = System.currentTimeMillis()
        return targetSeekMs != -1L || (now - lastSeekTime < 2000L)
    }

    fun attachEngine(engine: DesktopMpvEngine) {
        this.engine = engine
        engine.playerState = this
    }

    fun detachEngine() {
        lazyTrackScope.coroutineContext[kotlinx.coroutines.Job]?.let { job ->
            job.children.forEach { it.cancel() }
        }
        if (this.engine?.playerState == this) {
            this.engine?.playerState = null
        }
        this.engine = null
    }

    fun refreshTracksNow() {
        engine?.refreshTracksNow()
    }

    fun setShowStats(visible: Boolean?) {
        val next = visible ?: !_showStats.value
        _showStats.value = next
        if (next) {
            engine?.refreshStatsNow()
        }
    }

    fun attachMpv(handle: com.sun.jna.Pointer) {
        // Kept for backward compatibility during migration
    }

    fun detachMpv() {
        // Kept for backward compatibility during migration
    }

    fun getNativeHandleValue(): Long? = engine?.nativeHandleValue

    /**
     * Resets all playback state for a new stream load.
     * Call this before ComposeMpvPlayer loads a new URL so the UI shows correct initial state.
     */
    internal val _activeLazyAudioTrackUrl = MutableStateFlow<String?>(null)
    val activeLazyAudioTrackUrl: StateFlow<String?> = _activeLazyAudioTrackUrl.asStateFlow()

    private val lazyTrackScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )

    private val processedAutoSkipIntervals = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    @Volatile var hasUserManuallyChangedSub = false

    fun reset(preserveEpisodeMetadata: Boolean = false) {
        hasUserManuallyChangedSub = false
        _positionMs.value = 0L
        _durationMs.value = 0L
        _bufferMs.value = 0L
        _isPaused.value = false
        _isBuffering.value = true
        _isProbing.value = false
        _isMuted.value = com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(
            com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUDIO_MUTED,
        ) ?: _isMuted.value
        _isSeekable.value = true
        _isLiveStream.value = false
        lastSeekTime = 0L
        targetSeekMs = -1L
        processedAutoSkipIntervals.clear()
        _activeLazyVideoTrackUrl.value = null
        _activeLazyAudioTrackUrl.value = null
        _audioTracks.value = emptyList()
        _subtitleTracks.value = emptyList()
        _videoTracks.value = emptyList()
        _isAudioOnlyStream.value = false
        _isAudioMode.value = false
        if (!preserveEpisodeMetadata) {
            _skipIntervals.value = emptyList()
            _activeSkipInterval.value = null
            _autoFetchedSubtitles.value = emptyList()
            lastAutoFetchKey = null
        }
        engine?.setPropertyString("video-crop", "")
        com.lagradost.player.impl.proxy.LocalStreamProxyState.reset()
    }

    /** Restores verified playback coordinates before completion or failed-seek recovery. */
    fun syncFinalPositionAtEof(posMs: Long, durMs: Long) {
        targetSeekMs = -1L
        if (durMs > 0L) {
            _durationMs.value = durMs
        }
        if (posMs >= 0L) {
            val effectiveDur = _durationMs.value
            val clampedPos = if (effectiveDur > 0L) minOf(posMs, effectiveDur) else posMs
            _positionMs.value = clampedPos
        }
    }

    fun togglePlayPause() {
        engine?.togglePause()
        _isPaused.value = !isPaused.value
    }

    fun pause() {
        engine?.pause()
        _isPaused.value = true
    }

    fun play() {
        engine?.play()
        _isPaused.value = false
    }

    fun seekTo(positionMs: Long) {
        if (!_isSeekable.value) {
            showToast("Stream does not support seeking")
            return
        }
        val target = clampSeekPosition(positionMs)
        notifySeekTo(target)
        engine?.seekTo(target)
    }

    private fun clampSeekPosition(positionMs: Long): Long {
        val nonNegative = positionMs.coerceAtLeast(0L)
        val duration = _durationMs.value
        return if (duration > 0 && !_isLiveStream.value) minOf(nonNegative, duration) else nonNegative
    }

    /**
     * Updates internal tracking state when a seek was already executed by the native bridge fast-path.
     */
    fun notifySeekTo(positionMs: Long) {
        lastSeekTime = System.currentTimeMillis()
        val target = clampSeekPosition(positionMs)
        targetSeekMs = target
        val currentIntervals = _skipIntervals.value
        currentIntervals.forEach { inv ->
            if (target >= inv.startMs && target < inv.endMs) {
                processedAutoSkipIntervals.add("${inv.startMs}_${inv.endMs}_${inv.type}")
            }
        }
        this._positionMs.value = target
    }

    fun seekBy(offsetMs: Long) {
        if (!_isSeekable.value) {
            showToast("Stream does not support seeking")
            return
        }
        notifySeekBy(offsetMs)
        engine?.seekBy(offsetMs)
    }

    /**
     * Updates internal tracking state when a relative seek was already executed by the native bridge fast-path.
     */
    fun notifySeekBy(offsetMs: Long) {
        notifySeekTo(this.positionMs.value + offsetMs)
    }

    fun setVolume(volume: Float) {
        val isVolumeMaxOn = com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUDIO_VOLUME_MAX) ?: false
        val maxVol = if (isVolumeMaxOn) 200f else 100f
        val coerced = volume.coerceIn(0f, maxVol)
        _volume.value = coerced
        engine?.setVolume(coerced.toDouble())
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.setKey(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUDIO_VOLUME, coerced)
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        _playbackSpeed.value = speed
        engine?.setSpeed(speed.toDouble())
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.setKey(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_PLAYBACK_SPEED, speed)
        }
    }

    fun setSpeed(speed: Float) = setPlaybackSpeed(speed)

    // Called by the native event observer loop.
    // Suppresses brief pre-seek stale frames without dropping keyframe-snapped or EOF-clamped playback ticks.
    fun updatePositionFromPlayer(posMs: Long) {
        val now = System.currentTimeMillis()
        if (targetSeekMs != -1L) {
            val durMs = _durationMs.value
            val elapsedSinceSeekMs = now - lastSeekTime
            val diffMs = kotlin.math.abs(posMs - targetSeekMs)
            val isNearEof = durMs > 0L && posMs >= durMs - 2000L
            // A seek to the middle of a file must never be acknowledged by a
            // synthetic EOF position. The engine verifies EOF separately.
            if (isNearEof && targetSeekMs < durMs - 5000L) return
            val isKeyframeSettled = elapsedSinceSeekMs >= 400L && diffMs < 5000L
            if (diffMs < 2000L || isNearEof || isKeyframeSettled || elapsedSinceSeekMs >= 2500L) {
                targetSeekMs = -1L
            } else {
                return
            }
        }

        this._positionMs.value = posMs

        // Evaluate active skip interval & auto-skip
        val intervals = _skipIntervals.value
        if (intervals.isNotEmpty()) {
            val matching = intervals.firstOrNull { posMs >= it.startMs && posMs < it.endMs }
            _activeSkipInterval.value = matching

            if (matching != null && !isSeekingInProgress()) {
                val autoSkipIntro = com.lagradost.cloudstream3.desktop.metadata.MetadataConfig.autoSkipIntro.value ||
                    (com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUTO_SKIP_INTRO) ?: false)
                val autoSkipOutro = com.lagradost.cloudstream3.desktop.metadata.MetadataConfig.autoSkipOutro.value ||
                    (com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUTO_SKIP_OUTRO) ?: false)

                val shouldAutoSkip = when (matching.type) {
                    com.lagradost.cloudstream3.desktop.player.skip.SkipType.OPENING,
                    com.lagradost.cloudstream3.desktop.player.skip.SkipType.INTRO,
                    com.lagradost.cloudstream3.desktop.player.skip.SkipType.RECAP,
                    com.lagradost.cloudstream3.desktop.player.skip.SkipType.MIXED_OP,
                    -> autoSkipIntro

                    com.lagradost.cloudstream3.desktop.player.skip.SkipType.ENDING,
                    com.lagradost.cloudstream3.desktop.player.skip.SkipType.OUTRO,
                    com.lagradost.cloudstream3.desktop.player.skip.SkipType.PREVIEW,
                    com.lagradost.cloudstream3.desktop.player.skip.SkipType.MIXED_ED,
                    -> autoSkipOutro
                }

                val intervalKey = "${matching.startMs}_${matching.endMs}_${matching.type}"
                if (shouldAutoSkip && !processedAutoSkipIntervals.contains(intervalKey)) {
                    processedAutoSkipIntervals.add(intervalKey)
                    com.lagradost.common.logging.AppLogger.i("PlayerState", "Auto-skipping ${matching.label} to ${matching.endMs}ms")
                    skipCurrentInterval()
                }
            }
        } else {
            _activeSkipInterval.value = null
        }
    }

    fun skipCurrentInterval() {
        val currentPos = _positionMs.value
        val interval = _activeSkipInterval.value
            ?: _skipIntervals.value.firstOrNull { currentPos >= it.startMs && currentPos < it.endMs }
            ?: return
        val target = interval.endMs + 100L
        val dur = _durationMs.value
        val safeTarget = if (dur > 0) kotlin.math.min(target, dur - 1000L) else target
        seekTo(safeTarget)
        showToast("Skipped ${interval.label}")
    }

    fun loadSkipIntervals(
        title: String,
        episode: Int = 1,
        season: Int = 1,
        durationSeconds: Double = 0.0,
        malId: Int? = null,
        tmdbId: Int? = null,
        imdbId: String? = null,
    ) {
        com.lagradost.cloudstream3.desktop.utils.appScope.launch {
            try {
                val query = com.lagradost.cloudstream3.desktop.player.skip.SkipQuery(
                    title = title,
                    episode = episode,
                    season = season,
                    durationSeconds = durationSeconds,
                    malId = malId,
                    tmdbId = tmdbId,
                    imdbId = imdbId,
                )
                val intervals = com.lagradost.cloudstream3.desktop.player.skip.SkipManager.resolveSkipIntervals(
                    query = query,
                    chapters = _chapters.value,
                    totalDurationMs = _durationMs.value,
                )
                _skipIntervals.value = intervals
                val currentPos = _positionMs.value
                _activeSkipInterval.value = intervals.firstOrNull { currentPos >= it.startMs && currentPos < it.endMs }
                com.lagradost.common.logging.AppLogger.i("PlayerState", "Skip intervals updated: ${intervals.size} intervals active for '$title'")
            } catch (e: Exception) {
                com.lagradost.common.logging.AppLogger.i("PlayerState", "Failed to load skip intervals: ${e.message}")
            }
        }
    }

    fun updateChaptersFromPlayer(chapters: List<Chapter>) {
        this._chapters.value = chapters
        if (_skipIntervals.value.isEmpty() && chapters.isNotEmpty()) {
            val chapterIntervals = com.lagradost.cloudstream3.desktop.player.skip.ChapterSkipProvider.parseChapters(chapters, _durationMs.value)
            if (chapterIntervals.isNotEmpty()) {
                _skipIntervals.value = chapterIntervals
                val currentPos = _positionMs.value
                _activeSkipInterval.value = chapterIntervals.firstOrNull { currentPos >= it.startMs && currentPos < it.endMs }
            }
        }
    }

    fun updateDurationFromPlayer(durMs: Long) {
        if (durMs > 0 && this.durationMs.value != durMs) {
            this._durationMs.value = durMs
            if (_skipIntervals.value.isEmpty() && _chapters.value.isNotEmpty()) {
                val chapterIntervals = com.lagradost.cloudstream3.desktop.player.skip.ChapterSkipProvider.parseChapters(_chapters.value, durMs)
                if (chapterIntervals.isNotEmpty()) {
                    _skipIntervals.value = chapterIntervals
                    val currentPos = _positionMs.value
                    _activeSkipInterval.value = chapterIntervals.firstOrNull { currentPos >= it.startMs && currentPos < it.endMs }
                }
            }
        }
    }

    fun cycleSubtitles() {
        engine?.executeCommand("cycle sub")
    }

    fun toggleSubtitleVisibility() {
        engine?.executeCommand("cycle sub-visibility")
    }

    fun seekLive() {
        engine?.executeCommand("seek 100 absolute-percent")
        play()
    }

    fun executeCommand(command: String) {
        engine?.executeCommand(command)
    }

    fun executeCommandArray(args: Array<String?>) {
        engine?.executeCommandArray(args)
    }

    fun takeScreenshot(filepath: String) {
        // "screenshot-to-file" takes two arguments: <filename> [subtitles/video/window]
        // We use 'window' to get exactly what the user sees (or 'video' for raw frames).
        engine?.executeCommandArray(arrayOf("screenshot-to-file", filepath, "window", null))
    }

    fun toggleMute() {
        val nextMuted = !isMuted.value
        _isMuted.value = nextMuted
        engine?.setMute(nextMuted)
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.setKey(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUDIO_MUTED, nextMuted)
        }
    }

    fun setMute(isMuted: Boolean) {
        _isMuted.value = isMuted
        engine?.setMute(isMuted)
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.setKey(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUDIO_MUTED, isMuted)
        }
    }

    fun setInterpolation(enabled: Boolean) {
        _isInterpolationEnabled.value = enabled
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.setKey(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_INTERPOLATION, enabled)
        }
        if (enabled) {
            engine?.setPropertyString("video-sync", "display-resample")
            engine?.setPropertyString("interpolation", "yes")
            engine?.setPropertyString("tscale", "oversample")
        } else {
            engine?.setPropertyString("video-sync", "audio")
            engine?.setPropertyString("interpolation", "no")
        }
    }

    suspend fun applyAmbientMode(enabled: Boolean) {
        _isAmbientModeEnabled.value = enabled
        com.lagradost.common.storage.DesktopDataStore.setKey(
            com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AMBIENT_MODE,
            enabled,
        )
        val eng = engine ?: return
        val activeVo = eng.getPropertyString("current-vo")?.trim()
        if (activeVo == "gpu-next") {
            if (enabled) {
                eng.setPropertyString("border-background", "blur")
                eng.setPropertyString(
                    "background-blur-radius",
                    com.lagradost.cloudstream3.desktop.player.PlayerConfig.resolveAmbientBlurRadius(),
                )
            } else {
                eng.setPropertyString("border-background", "color")
            }
        } else if (enabled && eng.isHandleValid()) {
            // MPV cannot change `vo` dynamically on a live handle; trigger an in-place engine reinit.
            showToast("Switching video driver to gpu-next for Ambient Mode...")
            _engineReloadRequested.tryEmit(Unit)
        }
    }

    suspend fun applyAmbientBlurRadius(radius: String) {
        val sanitized = com.lagradost.cloudstream3.desktop.player.PlayerConfig.sanitizeAmbientBlurRadius(radius)
        com.lagradost.common.storage.DesktopDataStore.setKey(
            com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AMBIENT_BLUR_RADIUS,
            sanitized,
        )
        if (engine?.getPropertyString("current-vo")?.trim() == "gpu-next") {
            engine?.setPropertyString("background-blur-radius", sanitized)
        }
    }

    fun setAmbientMode(enabled: Boolean) {
        _isAmbientModeEnabled.value = enabled
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            applyAmbientMode(enabled)
        }
    }

    fun setAmbientBlurRadius(radius: String) {
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            applyAmbientBlurRadius(radius)
        }
    }

    fun applyLetterboxCrop(mode: String): String {
        val eng = engine ?: return "off"
        val normalized = mode.trim().lowercase()
        if (normalized == "off" || normalized.isBlank()) {
            eng.setPropertyString("video-crop", "")
            return "off"
        }

        if (normalized == "auto") {
            return detectAndApplyLetterboxCrop(eng)
        }

        val targetRatio = when (normalized) {
            "1.85" -> 1.85
            "2.00" -> 2.00
            "2.35" -> 2.35
            "2.39" -> 2.39
            else -> return "off"
        }

        val srcW = eng.getPropertyDouble("width", 0.0).toInt().takeIf { it > 0 }
            ?: eng.getPropertyDouble("video-params/w", 0.0).toInt()
        val srcH = eng.getPropertyDouble("height", 0.0).toInt().takeIf { it > 0 }
            ?: eng.getPropertyDouble("video-params/h", 0.0).toInt()
        if (srcW <= 0 || srcH <= 0) {
            showToast("Video dimensions unavailable yet")
            return "off"
        }

        val srcRatio = srcW.toDouble() / srcH.toDouble()
        val cropRect = if (srcRatio < targetRatio) {
            val rawH = kotlin.math.round(srcW / targetRatio).toInt()
            val evenH = (rawH and 1.inv()).coerceIn(2, srcH)
            "${srcW}x$evenH"
        } else {
            val rawW = kotlin.math.round(srcH * targetRatio).toInt()
            val evenW = (rawW and 1.inv()).coerceIn(2, srcW)
            "${evenW}x$srcH"
        }
        eng.setPropertyString("video-crop", cropRect)
        showToast("Cropped to $normalized:1 ($cropRect)")
        return normalized
    }

    private fun detectAndApplyLetterboxCrop(eng: DesktopMpvEngine): String {
        val tempFile = java.io.File(
            System.getProperty("java.io.tmpdir"),
            "cs3_crop_probe_${System.nanoTime()}.jpg",
        )
        val prevFormat = eng.getPropertyString("screenshot-format")
        val prevCrop = eng.getPropertyString("video-crop")
        var formatSwitched = false
        try {
            if (!prevCrop.isNullOrBlank()) {
                eng.setPropertyString("video-crop", "")
            }
            if (prevFormat != "jpg" && prevFormat != "jpeg") {
                eng.setPropertyString("screenshot-format", "jpg")
                formatSwitched = true
            }
            val pathArg = tempFile.absolutePath.replace("\\", "/")
            val res = eng.executeCommandArray(arrayOf("screenshot-to-file", pathArg, "video", null))
            if (res < 0 || !tempFile.exists() || tempFile.length() == 0L) {
                showToast("Could not sample current frame for crop detection")
                return "off"
            }

            val img = javax.imageio.ImageIO.read(tempFile) ?: run {
                showToast("Failed to decode frame sample")
                return "off"
            }
            val cropRect = findSymmetricBlackBarCrop(img)
            if (cropRect == null) {
                eng.setPropertyString("video-crop", "")
                showToast("No hardcoded black bars detected on current frame")
                return "off"
            }
            eng.setPropertyString("video-crop", cropRect)
            showToast("Auto-cropped black bars ($cropRect)")
            return "auto"
        } catch (t: Throwable) {
            com.lagradost.common.logging.AppLogger.w("PlayerState", "Auto letterbox crop failed: ${t.message}")
            showToast("Auto black-bar detection failed")
            return "off"
        } finally {
            if (formatSwitched && !prevFormat.isNullOrBlank()) {
                eng.setPropertyString("screenshot-format", prevFormat)
            }
            runCatching { tempFile.delete() }
        }
    }

    private fun isSampleLineBlack(
        coords: IntArray,
        fixedIndex: Int,
        horizontal: Boolean,
        img: java.awt.image.BufferedImage,
    ): Boolean {
        val lumaLimit = 24
        var brightCount = 0
        for (c in coords) {
            val rgb = if (horizontal) img.getRGB(c, fixedIndex) else img.getRGB(fixedIndex, c)
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            if (maxOf(r, g, b) > lumaLimit) {
                brightCount++
                if (brightCount > 1) return false
            }
        }
        return true
    }

    private fun measureSymmetricBars(
        span: Int,
        orthogonalSpan: Int,
        horizontal: Boolean,
        img: java.awt.image.BufferedImage,
    ): Pair<Int, Int>? {
        val sampleCount = 24
        val start = (orthogonalSpan * 0.08).toInt()
        val end = (orthogonalSpan * 0.92).toInt().coerceAtLeast(start + 1)
        val coords = IntArray(sampleCount) { idx ->
            start + (idx * (end - start)) / (sampleCount - 1)
        }

        var leadBar = 0
        while (leadBar < span && isSampleLineBlack(coords, leadBar, horizontal, img)) leadBar++
        var trailBar = 0
        while (trailBar < span - leadBar && isSampleLineBlack(coords, span - 1 - trailBar, horizontal, img)) trailBar++

        val minBar = maxOf(8, (span * 0.02).toInt())
        val tolerance = maxOf(8, (span * 0.03).toInt())
        val activeSpan = span - leadBar - trailBar
        if (leadBar < minBar ||
            trailBar < minBar ||
            kotlin.math.abs(leadBar - trailBar) > tolerance ||
            activeSpan < (span * 0.45).toInt()
        ) {
            return null
        }

        val offset = leadBar and 1.inv()
        val cropped = (activeSpan and 1.inv()).coerceIn(2, span - offset)
        return offset to cropped
    }

    private fun findSymmetricBlackBarCrop(img: java.awt.image.BufferedImage): String? {
        val w = img.width
        val h = img.height
        if (w < 64 || h < 64) return null

        measureSymmetricBars(span = h, orthogonalSpan = w, horizontal = true, img = img)?.let { (y, cropH) ->
            return "${w}x$cropH+0+$y"
        }
        measureSymmetricBars(span = w, orthogonalSpan = h, horizontal = false, img = img)?.let { (x, cropW) ->
            return "${cropW}x$h+$x+0"
        }
        return null
    }

    fun setSubtitleDelay(delayMs: Long) {
        val delaySec = delayMs / 1000.0
        engine?.setPropertyString("sub-delay", delaySec.toString())
        _subtitleDelayMs.value = delayMs
    }

    fun setSubtitleFont(fontName: String?) {
        val finalFont = fontName?.takeIf { it.isNotBlank() } ?: "Inter"
        engine?.setPropertyString("sub-font", finalFont)

        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.setKey(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_SUB_FONT, finalFont)
        }
    }

    fun setSubtitleOverrideEnabled(enabled: Boolean) {
        _subtitleOverrideEnabled.value = enabled
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.setKey(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_ENABLE_SUB_OVERRIDE, enabled)
        }
        if (enabled) {
            engine?.setPropertyString("sub-ass-override", "force")
        } else {
            engine?.setPropertyString("sub-ass-override", "no")
        }
    }

    fun setSubtitleBackground(backgroundKey: String) {
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.setKey(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_SUB_BG, backgroundKey)
        }
        val (mpvBgColor, borderStyle) = com.lagradost.cloudstream3.desktop.player.PlayerConfig.toMpvBackgroundColor(backgroundKey)
        engine?.setPropertyString("sub-back-color", mpvBgColor)
        engine?.setPropertyString("sub-border-style", borderStyle)
    }

    fun setSubtitlePosition(pos: Int) {
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.setKey(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_SUB_POS, pos.toString())
        }
        engine?.setPropertyString("sub-pos", pos.toString())
    }

    fun setSubFilterSdh(enabled: Boolean) {
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.setKey(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_SUB_REMOVE_CAPTIONS, enabled)
        }
        if (enabled) {
            engine?.setPropertyString("sub-filter-sdh", "yes")
            engine?.setPropertyString("sub-filter-sdh-harder", "yes")
            engine?.setPropertyString("sub-filter-sdh-enclosures", "(),[],{}")
        } else {
            engine?.setPropertyString("sub-filter-sdh", "no")
        }
    }

    fun setSubFilterBloat(enabled: Boolean) {
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.setKey(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_SUB_REMOVE_BLOAT, enabled)
        }
        if (enabled) {
            engine?.setPropertyString("sub-filter-regex", com.lagradost.cloudstream3.desktop.player.PlayerConfig.SUB_FILTER_BLOAT_REGEX)
        } else {
            engine?.setPropertyString("sub-filter-regex", "")
        }
    }

    private val subUppercaseMutex = kotlinx.coroutines.sync.Mutex()

    @Volatile private var currentSubUppercase: Boolean? = null

    fun setSubUppercase(enabled: Boolean) {
        if (currentSubUppercase == enabled) return
        currentSubUppercase = enabled
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (!subUppercaseMutex.tryLock()) return@launch
            try {
                com.lagradost.common.storage.DesktopDataStore.setKey(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_SUB_UPPERCASE, enabled)
                val reloaded = com.lagradost.cloudstream3.desktop.player.SubtitleExtractionService.reloadActiveTracksWithUppercase(enabled)
                if (reloaded) {
                    engine?.executeCommand("sub-reload")
                    // sub-reload is often ignored for API-injected subs, so we force a re-read by toggling the track
                    val currentSid = engine?.getPropertyString("sid")
                    if (currentSid != null && currentSid != "no") {
                        engine?.setPropertyString("sid", "no")
                        kotlinx.coroutines.delay(100)
                        engine?.setPropertyString("sid", currentSid)
                    }
                }
            } finally {
                subUppercaseMutex.unlock()
            }
        }
    }

    fun setSubtitleTrack(id: Int?) {
        hasUserManuallyChangedSub = true
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (id == null) {
                engine?.setPropertyString("sid", "no")
            } else {
                engine?.setPropertyString("sid", id.toString())
                engine?.setPropertyString("sub-visibility", "yes")
            }
        }
    }

    fun setAudioTrack(id: Int?) {
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (id == null) {
                engine?.setPropertyString("aid", "no")
            } else {
                engine?.setPropertyString("aid", id.toString())
            }
        }
    }

    fun setVideoTrack(id: Int?) {
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (id == null) {
                engine?.setPropertyString("vid", "auto")
                // Reset HLS bitrate for streams
                engine?.setPropertyString("hls-bitrate", "max")
            } else {
                engine?.setPropertyString("vid", id.toString())
            }
        }
    }

    fun toggleAudioMode(forcedState: Boolean? = null) {
        val next = forcedState ?: !_isAudioMode.value
        _isAudioMode.value = next
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (next) {
                engine?.setPropertyString("vid", "no")
            } else {
                engine?.setPropertyString("vid", "auto")
            }
        }
    }

    fun setShader(shaderName: String) {
        _activeShader.value = shaderName
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.setKey(
                com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_ACTIVE_SHADER,
                shaderName,
            )
        }

        if (shaderName.isBlank() || shaderName == "None") {
            engine?.setPropertyString("glsl-shaders", "")
            com.lagradost.common.logging.AppLogger.i("PlayerState: Cleared active shaders")
        } else {
            val shaderFile = java.io.File(com.lagradost.common.platform.PlatformPaths.shadersDir, shaderName)
            if (shaderFile.exists()) {
                engine?.setPropertyString("glsl-shaders", shaderFile.absolutePath)
                com.lagradost.common.logging.AppLogger.i("PlayerState: Applied shader ${shaderFile.absolutePath}")
            } else {
                com.lagradost.common.logging.AppLogger.w("PlayerState: Shader file not found: ${shaderFile.absolutePath}")
            }
        }
    }

    data class LazyTrack(
        val url: String,
        val name: String,
        val language: String,
        val bitrate: Int? = null,
    )

    fun loadLazyAudioTrack(track: LazyTrack) {
        val safeUrl = track.url.replace("\\", "\\\\").replace("\"", "\\\"")
        val safeName = track.name.replace("\\", "\\\\").replace("\"", "\\\"")
        val safeLang = track.language.replace("\\", "\\\\").replace("\"", "\\\"")
        // MPV command: audio-add <url> select <title> <lang>
        val cmd = "audio-add \"$safeUrl\" select \"$safeName\" \"$safeLang\""
        engine?.executeCommand(cmd)
        _activeLazyAudioTrackUrl.value = track.url
    }

    fun loadLazySubtitleTrack(track: LazyTrack) {
        lazyTrackScope.launch {
            try {
                val cleanPath = if (track.url.startsWith("http", ignoreCase = true)) {
                    com.lagradost.cloudstream3.desktop.player.SubtitleExtractionService.downloadAndExtractSubtitle(
                        idPrefix = "stream_extractor",
                        data = track.url,
                        name = track.name,
                        lang = track.language,
                        source = "Stream",
                    )
                } else {
                    com.lagradost.cloudstream3.desktop.player.SubtitleExtractionService.normalizeSubtitleForPlayback(
                        url = track.url,
                        title = track.name,
                        lang = track.language,
                    ) ?: track.url.replace("\\", "/")
                }

                if (cleanPath == null || !java.io.File(cleanPath).exists() || java.io.File(cleanPath).length() == 0L) {
                    com.lagradost.common.logging.AppLogger.w("PlayerState", "Failed to extract lazy subtitle: ${track.name}")
                    showToast("Failed to load subtitle: ${track.name}")
                    return@launch
                }

                val safePath = cleanPath.replace("\\", "\\\\").replace("\"", "\\\"")
                val safeName = track.name.replace("\\", "\\\\").replace("\"", "").trim()
                val safeLang = track.language.replace("\\", "\\\\").replace("\"", "").trim()
                val cmd = "sub-add \"$safePath\" select \"$safeName\" \"$safeLang\""
                engine?.executeCommand(cmd)
                engine?.setPropertyString("sub-visibility", "yes")
                engine?.refreshTracksNow()

                val proxyState = com.lagradost.player.impl.proxy.LocalStreamProxyState
                proxyState.lazySubtitleTracks.value = proxyState.lazySubtitleTracks.value.filter { t -> t.url != track.url }
                showToast("Loaded subtitle: $safeName")
            } catch (e: Exception) {
                com.lagradost.common.logging.AppLogger.e("PlayerState", "Failed to load lazy subtitle: ${e.message}", e)
                showToast("Failed to load subtitle: ${track.name}")
            }
        }
    }



    fun autoFetchSubtitles(
        title: String?,
        parentId: String?,
        season: Int?,
        episode: Int?,
        year: Int?,
        imdbId: String?,
    ) {
        val cleanTitle = title?.trim()?.ifBlank { null } ?: return
        val fetchKey = "${parentId ?: "none"}|$cleanTitle|$season|$episode"
        if (fetchKey == lastAutoFetchKey) return
        lastAutoFetchKey = fetchKey

        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val effectiveQuery = if (season == null && episode == null && year != null && !cleanTitle.contains(year.toString())) {
                    "$cleanTitle $year"
                } else {
                    cleanTitle
                }
                com.lagradost.common.logging.AppLogger.i("PlayerState", "Auto-fetching subtitles for '$effectiveQuery' (s=$season, e=$episode, imdb=$imdbId)")
                val prefLang = com.lagradost.common.storage.DesktopDataStore.getKey<String>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_PREFERRED_SUB_LANG) ?: "en"

                val results = kotlinx.coroutines.withTimeoutOrNull(6000L) {
                    com.lagradost.cloudstream3.desktop.player.SubtitleExtractionService.searchSubtitles(
                        query = effectiveQuery,
                        lang = null,
                        season = season,
                        episode = episode,
                        imdbId = imdbId,
                    )
                } ?: emptyList()

                if (results.isNotEmpty()) {
                    val payloads = results.mapNotNull { map ->
                        val dataUrl = map["data"] as? String ?: return@mapNotNull null
                        val rawNameRaw = map["name"] as? String ?: "Subtitle"
                        if (season == null && episode == null && year != null) {
                            val foundYear = Regex("""\b(19\d{2}|20\d{2})\b""").find(rawNameRaw)?.value?.toIntOrNull()
                            if (foundYear != null && kotlin.math.abs(foundYear - year) > 1) {
                                return@mapNotNull null
                            }
                        }
                        val rawName = rawNameRaw.replace(Regex("""[\r\n]+"""), " | ").trim().let { if (it.length > 150) it.take(147) + "..." else it }
                        val lang = map["lang"] as? String ?: "en"
                        val source = map["source"] as? String ?: "Addon"
                        val cleanLabel = if (rawName.startsWith("[$source]")) rawName else "[$source] $rawName"
                        LazyTrack(
                            url = dataUrl,
                            name = cleanLabel,
                            language = lang,
                        )
                    }
                    _autoFetchedSubtitles.value = payloads
                    com.lagradost.common.logging.AppLogger.i("PlayerState", "Auto-fetched ${payloads.size} external subtitle tracks")

                    val hasActiveSub = _subtitleTracks.value.any { it.isSelected }
                    val autoSubEnabled = com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>("cs_desktop_auto_select_subtitles") ?: true
                    if (!hasActiveSub && autoSubEnabled) {
                        val match = payloads.firstOrNull {
                            com.lagradost.cloudstream3.desktop.subtitles.LanguageNormalizer.isMatch(prefLang, it.language)
                        }
                        if (match != null) {
                            com.lagradost.common.logging.AppLogger.i("PlayerState", "Auto-selecting preferred subtitle track: ${match.name}")
                            loadLazySubtitleTrack(
                                LazyTrack(
                                    url = match.url,
                                    name = match.name,
                                    language = match.language,
                                ),
                            )
                        }
                    }
                }
            } catch (t: kotlinx.coroutines.CancellationException) {
            } catch (t: Throwable) {
                com.lagradost.common.logging.AppLogger.w("PlayerState", "Failed auto-fetching subtitles: ${t.message}")
            }
        }
    }
    fun loadLazyVideoTrack(track: LazyTrack) {
        val currentPos = _positionMs.value / 1000.0
        val currentAudioUrl = _activeLazyAudioTrackUrl.value
        val currentLazyAudio = com.lagradost.player.impl.proxy.LocalStreamProxyState.lazyAudioTracks.value.find { it.url == currentAudioUrl }
            ?: com.lagradost.player.impl.proxy.LocalStreamProxyState.lazyAudioTracks.value.firstOrNull()

        try {
            engine?.setPropertyString("start", currentPos.toString())
            engine?.executeCommandArray(arrayOf("loadfile", track.url, "replace", null))
            _activeLazyVideoTrackUrl.value = track.url

            if (currentLazyAudio != null) {
                val safeAudioUrl = currentLazyAudio.url.replace("\\", "\\\\").replace("\"", "\\\"")
                val safeAudioName = currentLazyAudio.name.replace("\\", "\\\\").replace("\"", "\\\"")
                val safeAudioLang = currentLazyAudio.language.replace("\\", "\\\\").replace("\"", "\\\"")
                val audioCmd = "audio-add \"$safeAudioUrl\" select \"$safeAudioName\" \"$safeAudioLang\""
                engine?.executeCommand(audioCmd)
                _activeLazyAudioTrackUrl.value = currentLazyAudio.url
            }
        } catch (e: Exception) {
            com.lagradost.common.logging.AppLogger.e("PlayerState", "Failed to switch video track: ${e.message}", e)
        }
    }

    fun loadExternalSubtitle(url: String) {
        val safeUrl = url.replace("\\", "/").replace("\"", "\\\"")
        val cmd = "sub-add \"$safeUrl\" select"
        engine?.executeCommand(cmd)
    }

    internal val _aspectRatioMode = MutableStateFlow(0) // 0=Fit, 1=Fill, 2=Crop
    val aspectRatioMode: StateFlow<Int> = _aspectRatioMode.asStateFlow()

    fun cycleAspectRatio() {
        val nextMode = (aspectRatioMode.value + 1) % 3
        _aspectRatioMode.value = nextMode
        when (nextMode) {
            0 -> { // Fit
                engine?.setPropertyString("video-aspect-override", "no")
                engine?.setPropertyString("panscan", "0.0")
            }
            1 -> { // Fill/Stretch
                engine?.setPropertyString("video-aspect-override", "window")
                engine?.setPropertyString("panscan", "0.0")
            }
            2 -> { // Crop
                engine?.setPropertyString("video-aspect-override", "no")
                engine?.setPropertyString("panscan", "1.0")
            }
        }
    }

    fun nextChapter() {
        engine?.executeCommand("add chapter 1")
    }

    fun previousChapter() {
        engine?.executeCommand("add chapter -1")
    }

    fun seekToChapter(index: Int) {
        engine?.executeCommand("set chapter $index")
    }

    fun setMpvProperty(property: String, value: String) {
        engine?.setPropertyString(property, value)
    }

    fun updateAudioFilters() {
        com.lagradost.cloudstream3.desktop.utils.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val filters = mutableListOf<String>()

            val audioNorm = com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUDIO_NORMALIZATION) ?: false
            if (audioNorm) {
                val strength = com.lagradost.common.storage.DesktopDataStore.getKey<String>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUDIO_NORM_STRENGTH) ?: "Medium"
                when (strength) {
                    "Low" -> {
                        // Subtle Studio Compression: Broadcast RMS compressor with lookahead safety limiter
                        filters.add("lavfi=[acompressor=threshold=-20dB:ratio=3:attack=20:release=250:makeup=2,alimiter=limit=0.9:attack=5:release=50:asc=1:level=disabled]")
                    }
                    "Aggressive" -> {
                        // Night Mode: Elevates quiet dialogue while strictly clamping explosions & gunshots
                        filters.add("lavfi=[dynaudnorm=f=150:g=15:p=0.9:m=10:r=0.9:b=1:c=1,alimiter=limit=0.65:attack=5:release=50:asc=1:level=disabled]")
                    }
                    else -> {
                        // Balanced Leveling: Smooth dynamic leveling with coupled stereo channels and lookahead peak limiter
                        filters.add("lavfi=[dynaudnorm=f=200:g=21:p=0.95:m=6:r=0.9:b=1:c=1,alimiter=limit=0.8:attack=5:release=50:asc=1:level=disabled]")
                    }
                }
            }

            val spatialAudio = com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUDIO_SPATIAL) ?: false
            if (spatialAudio) {
                // Psychoacoustic stereo widener that preserves phantom center dialogue
                filters.add("lavfi=[stereowiden=crossfeed=0.3:feedback=0.4]")
            }

            val eqPreset = com.lagradost.common.storage.DesktopDataStore.getKey<String>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUDIO_EQ_PRESET) ?: "Flat"
            when (eqPreset) {
                "Bass Boost" -> filters.add("lavfi=[bass=g=6:f=75:width_type=h:width=45]")
                "Vocal Boost" -> filters.add("lavfi=[highpass=f=85,equalizer=f=3000:width_type=q:width=1.2:g=5]")
                "Cinematic" -> filters.add("lavfi=[bass=g=4:f=70:width_type=h:width=40,equalizer=f=3200:width_type=q:width=1.5:g=2.5,treble=g=3:f=9000]")
            }

            engine?.setPropertyString("af", filters.joinToString(","))
        }
    }
}
