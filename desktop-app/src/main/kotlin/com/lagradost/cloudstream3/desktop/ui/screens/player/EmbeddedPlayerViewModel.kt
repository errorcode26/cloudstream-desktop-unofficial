package com.lagradost.cloudstream3.desktop.ui.screens.player

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.di.AppContainerHolder
import com.lagradost.cloudstream3.desktop.domain.player.interactor.SavePlaybackProgress
import com.lagradost.cloudstream3.desktop.metadata.isMovieResponse
import com.lagradost.cloudstream3.desktop.player.PlaybackCompletionGuard
import com.lagradost.cloudstream3.desktop.player.PlayerConfig
import com.lagradost.cloudstream3.desktop.player.QualityDataHelper
import com.lagradost.cloudstream3.desktop.torrent.DesktopTorrentEngine
import com.lagradost.cloudstream3.desktop.domain.tracking.repository.TrackingRepository
import com.lagradost.cloudstream3.desktop.tracking.SyncCompletionRequest
import com.lagradost.cloudstream3.desktop.tracking.SyncExecutionResult
import com.lagradost.cloudstream3.desktop.tracking.TrackerSyncEngine
import com.lagradost.cloudstream3.desktop.ui.VideoLaunchData
import com.lagradost.cloudstream3.desktop.ui.base.BaseMviViewModel
import com.lagradost.cloudstream3.desktop.ui.screens.details.EnrichedDetailsCache
import com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerPhase
import com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiEffect
import com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiState
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.WatchHistory
import com.lagradost.runtime.executor.SafePluginInvoker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class EmbeddedPlayerViewModel(
    private val savePlaybackProgress: SavePlaybackProgress = SavePlaybackProgress(),
    private val trackerSyncEngine: TrackerSyncEngine? = runCatching { AppContainerHolder.container.trackerSyncEngine }.getOrNull(),
    private val trackingRepository: TrackingRepository? = runCatching { AppContainerHolder.container.trackingRepository }.getOrNull(),
    clockMs: () -> Long = { System.currentTimeMillis() },
) : BaseMviViewModel<PlayerUiState, PlayerUiEvent, PlayerUiEffect>(
    initialState = PlayerUiState(),
) {
    val playerState = PlayerState()
    private var saveJob: Job? = null
    private var flushJob: Job? = null
    private var timeoutJob: Job? = null
    private var countdownJob: Job? = null
    private val historyPersistenceMutex = Mutex()
    private val scraper = PlayerStreamScraper(viewModelScope)

    private val linkRetries = mutableMapOf<String, Int>()
    private enum class AutoSyncAttemptState {
        IN_FLIGHT,
        RETRYABLE,
        SETTLED,
    }

    private val completionGuard = PlaybackCompletionGuard(clockMs)
    private val autoSyncStates = ConcurrentHashMap<String, AutoSyncAttemptState>()
    private val completedEpisodeKeysInSession = ConcurrentHashMap.newKeySet<String>()
    private val hasShownNowPlayingToast = AtomicBoolean(false)
    @Volatile
    private var playbackGeneration = 0L
    @Volatile
    private var lastSavedPositionSec = 0L
    private var autoPlayTimeoutMs: Long = 20_000L
    private var inactivityLimit: Int = 3
    private var scrapeFlowControl: String? = null

    private val scrapeCoordinator = PlayerScrapeCoordinator(
        scope = viewModelScope,
        scraper = scraper,
        getState = { uiState.value },
        updateState = { updater -> updateState(updater) },
        updatePhase = { phase, failed -> updatePhase(phase, failed) },
        onPlaybackError = { url, reason -> handlePlaybackError(url, reason) },
        getScrapeFlowControl = { scrapeFlowControl },
        onNewEpisodeLaunchCommitted = { newLaunch ->
            playbackGeneration++
            lastSavedPositionSec = newLaunch.startPositionMs / 1000L
            resetCompletionGuard(newLaunch)
            prepareEpisodeMetadataHelpers(newLaunch)
        },
    )

    private val sleepTimer = PlayerSleepTimer(
        scope = viewModelScope,
        onTick = { remaining -> updateState { copy(sleepTimerRemainingSec = remaining) } },
        onModeChanged = { mode, remaining -> updateState { copy(sleepTimerMode = mode, sleepTimerRemainingSec = remaining) } },
        onSyncUi = { modeValue -> sendEffect(PlayerUiEffect.SyncSleepTimer(modeValue)) },
        onTimerExpired = {
            flushCurrentEpisodeProgress(markCompletedIfNearEnd = false)
            playerState.pause()
            sendEffect(PlayerUiEffect.ShowToast("Playback paused: Sleep timer expired"))
        },
    )

    companion object {
        private const val MAX_PROBE_RETRIES = 0
        private const val MAX_PLAYING_RETRIES = 2
    }

    init {
        PlayerDiagnosticsHolder.register(playerState)
        playerState.observeSubtitlePreferences(viewModelScope)

        trackerSyncEngine?.let { engine ->
            viewModelScope.launch {
                engine.playerNotices.collect { msg ->
                    sendEffect(PlayerUiEffect.ShowToast(msg))
                }
            }
        }

        viewModelScope.launch {
            playerState.engineReloadRequested.collect {
                reloadEngineForDriverChange()
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            val autoPlay = DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_AUTO_PLAY) ?: true
            val timeoutStr = DesktopDataStore.getKey<String>(PlayerConfig.PREF_AUTO_PLAY_TIMEOUT) ?: "20000"
            autoPlayTimeoutMs = timeoutStr.toLongOrNull() ?: 20_000L
            inactivityLimit = DesktopDataStore.getKey<Int>(PlayerConfig.PREF_INACTIVITY_EPISODE_LIMIT)
                ?: DesktopDataStore.getKey<String>(PlayerConfig.PREF_INACTIVITY_EPISODE_LIMIT)?.toIntOrNull()
                ?: 3
            scrapeFlowControl = DesktopDataStore.getKey<String>(PlayerConfig.PREF_SCRAPE_FLOW_CONTROL)
            updateState { copy(autoPlayEnabled = autoPlay) }
        }

        viewModelScope.launch(Dispatchers.IO) {
            playerState.positionMs.collect { posMs ->
                val activeGen = playbackGeneration
                val currentPosSec = posMs / 1000L
                val durSec = playerState.durationMs.value / 1000L
                val isPaused = playerState.isPaused.value
                val currentData = uiState.value.launchData
                val currentPhase = uiState.value.phase
                val isPlayingPhase = currentPhase is PlayerPhase.Playing
                val pendingSeek = playerState.targetSeekMs != -1L

                if (currentPosSec <= 0L && lastSavedPositionSec > 0L) {
                    return@collect
                }
                if (!isPlayingPhase) {
                    return@collect
                }

                completionGuard.recordTick(
                    posSec = currentPosSec,
                    durSec = durSec,
                    isPaused = isPaused,
                    isBuffering = playerState.isBuffering.value || pendingSeek,
                    isPlayingPhase = true,
                )

                // An optimistic seek target is not playback progress until mpv
                // has delivered a confirmed position for it.
                if (pendingSeek) return@collect

                if (kotlin.math.abs(currentPosSec - lastSavedPositionSec) >= 5) {
                    lastSavedPositionSec = currentPosSec
                    if (currentData != null && durSec > 0L && activeGen == playbackGeneration) {
                        buildSafeProgressUpdate(
                            baseHistory = currentData.history,
                            posSec = currentPosSec,
                            durSec = durSec,
                            completionThreshold = 0.85f,
                        )?.let { (safeHistory, allowCompletion) ->
                            savePosition(
                                history = safeHistory,
                                forceNotify = allowCompletion,
                                allowCompletion = allowCompletion,
                                expectedGeneration = activeGen,
                            )
                        }
                        dispatchAutoTrackerCompletionIfEligible(currentData, currentPosSec, durSec)
                    }
                }

                val percentage = if (durSec > 0) currentPosSec.toFloat() / durSec.toFloat() else 0f
                if (
                    percentage >= 0.88f &&
                    completionGuard.isDurationValidForCompletion(durSec) &&
                    completionGuard.hasMinimumActivePlayback(durSec) &&
                    uiState.value.hasNextEpisode &&
                    uiState.value.autoPlayEnabled
                ) {
                    triggerBackgroundPreScrape()
                } else if (percentage < 0.85f && scraper.isPreScrapeActive) {
                    scraper.cancelPreScrape()
                }

                DiscordRpcCoordinator.updatePlaying(
                    launchData = currentData,
                    positionSeconds = currentPosSec,
                    durationSeconds = durSec,
                    isPaused = isPaused,
                )
            }
        }

        DiscordRpcCoordinator.attachObservers(
            scope = viewModelScope,
            playerState = playerState,
            launchDataFlow = uiState.map { it.launchData },
            getLaunchData = { uiState.value.launchData },
        )

        viewModelScope.launch(Dispatchers.IO) {
            playerState.isPaused.collect { paused ->
                if (paused) {
                    val currentData = uiState.value.launchData ?: return@collect
                    val currentPosSec = playerState.positionMs.value / 1000L
                    val durSec = playerState.durationMs.value / 1000L
                    buildSafeProgressUpdate(
                        baseHistory = currentData.history,
                        posSec = currentPosSec,
                        durSec = durSec,
                        completionThreshold = 0.85f,
                    )?.let { (safeHistory, allowCompletion) ->
                        savePosition(safeHistory, forceNotify = true, allowCompletion = allowCompletion)
                    }
                    if (durSec > 0L) {
                        dispatchAutoTrackerCompletionIfEligible(currentData, currentPosSec, durSec)
                    }
                }
            }
        }
    }

    override fun dispose() {
        scraper.cancelPreScrape()
        countdownJob?.cancel()
        timeoutJob?.cancel()
        com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.onPlayerStopped()
        PlayerDiagnosticsHolder.unregister(playerState)
        val currentData = uiState.value.launchData
        val currentDurSec = playerState.durationMs.value / 1000L
        val currentPosSec = playerState.positionMs.value / 1000L
        val showName = currentData?.history?.showName?.trim().orEmpty()
        val isValidName = showName.isNotBlank() && !showName.equals("Unknown Channel", ignoreCase = true) && !showName.equals("Unknown", ignoreCase = true)
        val pendingFlushJob = flushJob
        if (currentData != null && isValidName && currentDurSec > 0 && currentPosSec > 0) {
            dispatchAutoTrackerCompletionIfEligible(
                data = currentData,
                posSec = currentPosSec,
                durSec = currentDurSec,
                isMilestone = true,
            )
            val screenshotPath = "${com.lagradost.common.platform.PlatformPaths.appDataDir.absolutePath}/screenshots/history_${currentData.history.parentId}.jpg"
            val hasNextEpisode = uiState.value.hasNextEpisode
            val nextEpisodeData = uiState.value.nextEpisodeData
            val safeUpdate = buildSafeProgressUpdate(
                baseHistory = currentData.history,
                posSec = currentPosSec,
                durSec = currentDurSec,
                completionThreshold = 0.85f,
                screenshotUrl = "file:///$screenshotPath",
            )
            if (safeUpdate != null) {
                val (updatedHistory, allowCompletion) = safeUpdate
                val epKey = episodeSessionKey(updatedHistory)
                val shouldSkipDowngrade = !allowCompletion && completedEpisodeKeysInSession.contains(epKey)
                if (!shouldSkipDowngrade) {
                    if (allowCompletion) {
                        completedEpisodeKeysInSession.add(epKey)
                    }
                    com.lagradost.cloudstream3.desktop.utils.appScope.launch(Dispatchers.IO) {
                        try {
                            File(screenshotPath).parentFile?.mkdirs()
                            playerState.takeScreenshot(screenshotPath)
                            pendingFlushJob?.join()
                            historyPersistenceMutex.withLock {
                                WatchHistoryCoordinator.saveWithNextEpisodeQueue(
                                    history = updatedHistory,
                                    hasNextEpisode = hasNextEpisode,
                                    nextEpisode = nextEpisodeData,
                                    saveProgress = savePlaybackProgress,
                                    forceNotify = true,
                                    allowCompletion = allowCompletion,
                                )
                            }
                        } catch (e: Exception) {
                            AppLogger.e("EmbeddedPlayerViewModel", "Failed to save history or screenshot on dispose", e)
                        }
                    }
                }
            }
        }

        val currentLinksToCache = (uiState.value.nextEpisodeLinks.ifEmpty { currentData?.links.orEmpty() }).distinctBy { it.url }
        val currentSubsToCache = (uiState.value.nextEpisodeSubtitles.ifEmpty { currentData?.subtitles.orEmpty() }).distinctBy { it.url }
        if (currentData != null && currentLinksToCache.isNotEmpty()) {
            val epId = currentData.history.episodeId
            val showUrl = currentData.loadResponse?.url ?: currentData.history.showUrl
            val keys = buildList {
                epId?.takeIf { it.isNotBlank() }?.let { add(it) }
                if (isEmpty()) {
                    showUrl.takeIf { it.isNotBlank() }?.let { add(it) }
                    currentData.history.parentId.takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }.distinct()
            LinkCache.addLinks(keys, currentLinksToCache, currentSubsToCache)
        }

        playerState.detachMpv()
        sleepTimer.cancel()
        scrapeCoordinator.cancelAll()
        playbackGeneration++
        saveJob?.cancel()
        countdownJob?.cancel()
        timeoutJob?.cancel()
        scraper.cancelPreScrape()
        updateState { copy(launchData = null, phase = PlayerPhase.Idle, failedLinks = emptyMap()) }
        super.dispose()
    }

    override fun handleEvent(event: PlayerUiEvent) {
        when (event) {
            is PlayerUiEvent.OnInit -> init(event.launchData)
            is PlayerUiEvent.OnLoadEpisode -> loadEpisode(event.episode)
            is PlayerUiEvent.OnLoadNextEpisode -> loadNextEpisode()
            is PlayerUiEvent.OnLoadPrevEpisode -> loadPrevEpisode()
            is PlayerUiEvent.OnPlayLoadedEpisode -> playLoadedEpisode()
            is PlayerUiEvent.OnCancelLoading -> cancelLoading()
            is PlayerUiEvent.OnCancelScraping -> cancelScraping()
            is PlayerUiEvent.OnSavePosition -> savePosition(event.history)
            is PlayerUiEvent.OnSelectShader -> selectShader(event.shaderName)
            is PlayerUiEvent.OnPlaybackError -> handlePlaybackError(event.failedUrl, event.reason)
            is PlayerUiEvent.OnSystemPlaybackError -> handleSystemPlaybackError(event.reason)
            is PlayerUiEvent.OnLinkChange -> handleLinkChange(event.url)
            is PlayerUiEvent.OnPlaybackReady -> handlePlaybackReady()
            is PlayerUiEvent.OnPlaybackFinished -> handlePlaybackFinished()
            is PlayerUiEvent.OnCancelCountdown -> cancelCountdown()
            is PlayerUiEvent.OnUserInteraction -> onUserInteraction()
            is PlayerUiEvent.OnSetSleepTimer -> sleepTimer.setSleepTimer(event.mode)
            is PlayerUiEvent.OnContinueFromInactivity -> continueFromInactivity()
            is PlayerUiEvent.OnDismissInactivity -> dismissInactivity()
            is PlayerUiEvent.OnRetryPlayback -> retryPlayback()
            is PlayerUiEvent.OnReplayEpisode -> replayEpisode()
        }
    }

    private fun reloadEngineForDriverChange() {
        val currentState = uiState.value
        val currentLink = currentState.activeLink
        val resumePos = playerState.positionMs.value.takeIf { it > 0L }
            ?: currentState.launchData?.startPositionMs ?: 0L
        updateState {
            copy(
                launchData = launchData?.copy(startPositionMs = resumePos),
                reloadNonce = reloadNonce + 1,
                engineReloadNonce = engineReloadNonce + 1,
            )
        }
        if (currentLink != null) {
            updatePhase(
                PlayerPhase.Probing(currentLink, currentState.isScrapingLinks, isInitial = false, isRetry = true),
                currentState.failedLinks,
            )
        }
    }

    private fun onUserInteraction() {
        if (uiState.value.consecutiveAutoplayCount != 0) {
            updateState { copy(consecutiveAutoplayCount = 0) }
        }
    }

    private fun continueFromInactivity() {
        updateState { copy(consecutiveAutoplayCount = 0, showInactivityPrompt = false) }
        sendEffect(PlayerUiEffect.HideInactivityPrompt)
        loadNextEpisode()
    }

    private fun dismissInactivity() {
        updateState { copy(showInactivityPrompt = false) }
        sendEffect(PlayerUiEffect.HideInactivityPrompt)
        sendEffect(PlayerUiEffect.ClosePlayer)
    }

    private fun replayEpisode() {
        val currentState = uiState.value
        val launch = currentState.launchData ?: return
        val currentEp = currentState.episodes.find { it.data == launch.history.episodeId }
        if (currentEp != null) {
            loadEpisode(currentEp)
        } else {
            playerState.pause()
            init(launch.copy(startPositionMs = 0L))
        }
    }

    private fun retryPlayback() {
        linkRetries.clear()
        val currentData = uiState.value.launchData ?: return
        val epId = currentData.history.episodeId
        if (epId != null) {
            LinkCache.remove(epId)
        }
        updateState {
            copy(
                failedLinks = emptyMap(),
                nextEpisodeError = null,
            )
        }
        val apiName = currentData.loadResponse?.apiName ?: currentData.history.apiName
        val provider = APIHolder.getApiFromNameNull(apiName)
        val targetEp = currentData.episodes.find { it.data == epId }
        if (provider != null && epId != null) {
            updatePhase(PlayerPhase.Scraping, emptyMap())
            scrapeCoordinator.startScrape(provider, epId, currentData, targetEp)
        } else if (currentData.links.isNotEmpty()) {
            val best = PlayerStreamSelector.pickBestActiveLink(currentData.links, emptySet(), currentData.startPositionMs)
            if (best != null) {
                updatePhase(PlayerPhase.Probing(best, false), emptyMap())
            } else {
                updatePhase(PlayerPhase.Idle, emptyMap())
            }
        }
    }

    private fun updatePhase(phase: PlayerPhase, newFailedLinks: Map<String, String>? = null) {
        countdownJob?.cancel()

        if (phase is PlayerPhase.Probing) {
            val isNewProbing = uiState.value.phase !is PlayerPhase.Probing ||
                (uiState.value.phase as? PlayerPhase.Probing)?.link?.url != phase.link.url ||
                phase.isRetry
            if (isNewProbing) {
                hasShownNowPlayingToast.set(false)
                timeoutJob?.cancel()
                val timedOutUrl = phase.link.url
                val baseTimeoutMs = autoPlayTimeoutMs
                val isP2p = DesktopTorrentEngine.isTorrentLink(phase.link) || phase.link.url.contains("127.0.0.1:8091")
                val isLocalLoopback = (phase.link.url.contains("127.0.0.1") || phase.link.url.contains("localhost")) &&
                    !phase.link.url.contains("/proxy") && !phase.link.url.contains("/dash")
                val isProxied = phase.link.url.contains("/proxy") || phase.link.url.contains("/dash")
                val isTimeoutDisabled = baseTimeoutMs <= 0L && !phase.isRetry && !isP2p
                val timeoutMs = when {
                    phase.isRetry -> if (isProxied) 12_000L else 10_000L
                    isP2p || isLocalLoopback -> 45_000L
                    isProxied -> if (baseTimeoutMs > 0L) maxOf(20_000L, baseTimeoutMs) else 0L
                    else -> baseTimeoutMs
                }
                if (!isTimeoutDisabled) timeoutJob = viewModelScope.launch {
                    var lastObservedBufferMs = playerState.bufferMs.value
                    var stalledMs = 0L
                    val stepMs = 1_000L
                    while (stalledMs < timeoutMs) {
                        delay(stepMs)
                        val phaseSnapshot = uiState.value.phase
                        if (phaseSnapshot !is PlayerPhase.Probing || phaseSnapshot.link.url != timedOutUrl) {
                            return@launch
                        }
                        val currentBufferMs = playerState.bufferMs.value
                        if (currentBufferMs > lastObservedBufferMs) {
                            // Stream is actively pre-buffering toward the 5s start gate; reset stall budget.
                            lastObservedBufferMs = currentBufferMs
                            stalledMs = 0L
                        } else {
                            stalledMs += stepMs
                        }
                    }
                    if (uiState.value.phase is PlayerPhase.Probing && (uiState.value.phase as? PlayerPhase.Probing)?.link?.url == timedOutUrl) {
                        AppLogger.w("EmbeddedPlayerViewModel", "Stream connection stalled for ${timeoutMs}ms, advancing to next candidate: ${timedOutUrl.take(80)}")
                        handlePlaybackError(timedOutUrl, "Connection Timed Out (${timeoutMs / 1000}s)")
                    }
                }
            }
        } else {
            timeoutJob?.cancel()
        }

        updateState {
            val links = launchData?.links.orEmpty()
            val newLaunch = if (phase is PlayerPhase.Probing) {
                launchData?.copy(initialIndex = links.indexOf(phase.link).coerceAtLeast(0))
            } else {
                launchData
            }
            copy(
                phase = phase,
                launchData = newLaunch,
                countdownToNextEpisode = null,
                failedLinks = newFailedLinks ?: failedLinks,
            )
        }
    }

    private fun handlePlaybackReady() {
        timeoutJob?.cancel()
        completionGuard.clearError()
        val currentState = uiState.value
        val currentPhase = currentState.phase
        if (currentPhase is PlayerPhase.Probing && !currentPhase.isInitial) {
            if (hasShownNowPlayingToast.compareAndSet(false, true)) {
                val qualStr = if (currentPhase.link.quality > 0) " (${QualityDataHelper.formatQuality(currentPhase.link.quality)})" else ""
                sendEffect(PlayerUiEffect.ShowToast("Now playing: ${currentPhase.link.name}$qualStr"))
            }
        }
        updateState {
            if (currentPhase is PlayerPhase.Probing) {
                copy(phase = PlayerPhase.Playing(currentPhase.link, currentPhase.stillScraping))
            } else {
                this
            }
        }
        val launch = currentState.launchData
        if (launch != null && playerState.skipIntervals.value.isEmpty()) {
            loadSkipIntervalsForLaunch(launch, durationSeconds = playerState.durationMs.value / 1000.0)
        }
    }

    private fun handlePlaybackFinished() {
        timeoutJob?.cancel()
        val state = uiState.value
        val durSec = playerState.durationMs.value / 1000L
        val posSec = playerState.positionMs.value / 1000L
        val currentUrl = when (val p = state.phase) {
            is PlayerPhase.Playing -> p.link.url
            is PlayerPhase.Probing -> p.link.url
            else -> null
        }

        val effectiveThreshold = minOf(0.85f, autoSyncThresholdRatio())
        // Declared durations can exceed the playable content, so use a permissive near-end
        // ratio to decide whether the stream actually finished. The completion decision
        // itself is delegated to the guard, which treats a verified EOF as authoritative.
        val nearEndThreshold = minOf(0.75f, effectiveThreshold)
        val isPremature = !completionGuard.isDurationValidForCompletion(durSec) ||
            (durSec > 0L && posSec < (durSec * nearEndThreshold).toLong())
        if (isPremature) {
            if (currentUrl != null) {
                val candidateLinks = state.nextEpisodeLinks.ifEmpty { state.launchData?.links ?: emptyList() }
                val remainingCandidates = candidateLinks.filter { it.url != currentUrl && it.url !in state.failedLinks }
                if (remainingCandidates.isNotEmpty()) {
                    AppLogger.w("EmbeddedPlayerViewModel", "Premature or invalid stream termination at ${posSec}s (dur=${durSec}s). Failing over to remaining candidate streams...")
                    handlePlaybackError(currentUrl, "Stream ended prematurely at ${posSec}s")
                    return
                } else {
                    AppLogger.e("EmbeddedPlayerViewModel", "Stream terminated prematurely at ${posSec}s of ${durSec}s with no candidate streams remaining.")
                    handlePlaybackError(currentUrl, "Stream interrupted prematurely (${posSec}s / ${durSec}s)")
                    return
                }
            }
        }

        val isVerifiedCompletion = completionGuard.canMarkCompleted(
            posSec = posSec,
            durSec = durSec,
            completionThreshold = effectiveThreshold,
            atEof = true,
        )
        flushCurrentEpisodeProgress(
            markCompletedIfNearEnd = isVerifiedCompletion,
            atEof = true,
            completionThresholdOverride = effectiveThreshold,
        )
        state.launchData?.let { data ->
            dispatchAutoTrackerCompletionIfEligible(
                data = data,
                posSec = posSec,
                durSec = durSec,
                atEof = true,
                isMilestone = true,
            )
        }
        if (!isVerifiedCompletion) {
            AppLogger.i(
                "EmbeddedPlayerViewModel",
                "EOF reached at ${posSec}s/${durSec}s without verified watch coverage (unique=${completionGuard.uniqueWatchedSeconds()}s, active=${completionGuard.activeWatchedSeconds()}s); suppressing auto-completion and auto-next.",
            )
            return
        }
        if (state.sleepTimerMode == "END_OF_EPISODE") {
            playerState.pause()
            updateState { copy(sleepTimerMode = "OFF", sleepTimerRemainingSec = null) }
            sendEffect(PlayerUiEffect.SyncSleepTimer("off"))
            sendEffect(PlayerUiEffect.CancelCountdown)
            sendEffect(PlayerUiEffect.ShowToast("Playback paused: Sleep timer reached end of episode"))
            return
        }

        val autoPlay = state.autoPlayEnabled
        val hasNext = state.hasNextEpisode
        val isOffline = state.launchData?.history?.apiName in listOf("Offline", "Local")
        val episodesUnknown = !isOffline && state.episodes.isEmpty() && state.launchData?.history?.episode != null
        if ((hasNext || episodesUnknown) && autoPlay) {
            val limit = inactivityLimit
            if (limit > 0 && state.consecutiveAutoplayCount >= limit) {
                playerState.pause()
                updateState { copy(showInactivityPrompt = true, countdownToNextEpisode = null) }
                sendEffect(PlayerUiEffect.ShowInactivityPrompt)
                return
            }
            updateState { copy(consecutiveAutoplayCount = consecutiveAutoplayCount + 1) }
            triggerBackgroundPreScrape()
        }
        sendEffect(PlayerUiEffect.ShowVideoEnded(hasNextEpisode = hasNext, autoPlayEnabled = autoPlay))
    }

    private fun cancelCountdown() {
        countdownJob?.cancel()
        scraper.cancelPreScrape()
        updateState { copy(countdownToNextEpisode = null) }
    }

    private fun startCountdown() {
        countdownJob?.cancel()
        triggerBackgroundPreScrape()
        countdownJob = viewModelScope.launch {
            var ticks = 5L

            while (ticks > 0) {
                updateState { copy(countdownToNextEpisode = ticks.toInt()) }
                delay(1000)
                ticks--
            }
            updateState { copy(countdownToNextEpisode = null) }
            handleEvent(PlayerUiEvent.OnLoadNextEpisode)
        }
    }

    private fun triggerBackgroundPreScrape() {
        val state = uiState.value
        if (!state.autoPlayEnabled || !state.hasNextEpisode) return
        val nextEp = state.nextEpisodeData ?: return
        scraper.preScrapeNextEpisode(nextEp, state.launchData)
    }

    private fun enterExhaustedFailureState(
        reason: String,
        failedLinksMap: Map<String, String>,
    ) {
        val currentState = uiState.value
        val links = currentState.nextEpisodeLinks.ifEmpty { currentState.launchData?.links ?: emptyList() }
        val showName = currentState.launchData?.history?.showName ?: "Media"
        val epNum = currentState.launchData?.history?.episode?.let { "E$it" } ?: ""
        val providerName = currentState.launchData?.loadResponse?.apiName ?: currentState.launchData?.history?.apiName ?: "Provider"
        val totalCandidates = links.size
        val runtimeSummary = buildRuntimeDiagnosticSummary()
        val diagReport = PlayerErrorDiagnostics.buildDiagnosticsReport(
            showName = showName,
            epNum = epNum,
            providerName = providerName,
            reason = reason,
            links = links,
            failedLinks = failedLinksMap,
            runtimeSummary = runtimeSummary,
        )
        val reasonHeader = if (totalCandidates > 0) {
            "All $totalCandidates sources failed ($reason)"
        } else {
            reason
        }
        updatePhase(
            PlayerPhase.Exhausted(
                reason = reasonHeader,
                failedLinks = failedLinksMap,
                diagnostics = diagReport,
            ),
            failedLinksMap,
        )
        if (playerState.positionMs.value <= 0L) {
            saveJob?.cancel()
        }
    }

    private fun buildRuntimeDiagnosticSummary(): String? {
        if (com.lagradost.common.platform.PlatformPaths.currentOS != com.lagradost.common.platform.PlatformPaths.OS.LINUX) {
            return null
        }
        val parts = mutableListOf<String>()
        val display = System.getenv("DISPLAY")?.takeIf { it.isNotBlank() } ?: "<unset>"
        val wayland = System.getenv("WAYLAND_DISPLAY")?.takeIf { it.isNotBlank() } ?: "<unset>"
        val session = System.getenv("XDG_SESSION_TYPE")?.takeIf { it.isNotBlank() } ?: "<unset>"
        parts += "DISPLAY=$display, WAYLAND_DISPLAY=$wayland, XDG_SESSION_TYPE=$session"
        com.lagradost.cloudstream3.desktop.player.MpvLibrary.lastLoadError?.let {
            parts += "libmpv=$it"
        }
        com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current.overlayBridgeError?.let {
            parts += "overlayBridge=$it"
        }
        val missingDeps = com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current
            .inspectRuntimeDiagnostics()
            .dependencies
            .filterNot { it.isAvailable }
        if (missingDeps.isNotEmpty()) {
            parts += "missingDeps=" + missingDeps.joinToString("; ") { "${it.name}: ${it.detail}" }
        }
        return parts.joinToString(" | ")
    }

    private fun handleSystemPlaybackError(reason: String) {
        val currentUrl = uiState.value.activeLink?.url
        val isHostError = PlayerErrorDiagnostics.isHostEnvironmentError(reason)
        if (!currentUrl.isNullOrBlank() && !isHostError) {
            handlePlaybackError(currentUrl, reason)
            return
        }
        AppLogger.e("EmbeddedPlayerViewModel", "System playback failure (hostError=$isHostError): $reason")
        timeoutJob?.cancel()
        if (isHostError) {
            scrapeCoordinator.cancelAll()
        }
        completionGuard.markError()
        val currentState = uiState.value
        val links = currentState.nextEpisodeLinks.ifEmpty { currentState.launchData?.links ?: emptyList() }
        val failedMap = if (links.isEmpty()) {
            currentState.failedLinks
        } else {
            currentState.failedLinks + links.associate { it.url to reason }
        }
        enterExhaustedFailureState(reason, failedMap)
    }

    private fun handlePlaybackError(failedUrl: String, reason: String) {
        val currentState = uiState.value
        val currentPhase = currentState.phase

        val currentLink = when (currentPhase) {
            is PlayerPhase.Probing -> currentPhase.link
            is PlayerPhase.Playing -> currentPhase.link
            else -> null
        }
        if (currentLink != null && currentLink.url != failedUrl) {
            AppLogger.d("EmbeddedPlayerViewModel", "Ignoring error for stale link: $failedUrl (current is ${currentLink.url})")
            return
        }
        completionGuard.markError()

        val isFatal = PlayerErrorDiagnostics.isFatalPlaybackError(reason)
        val isInitialProbe = currentPhase is PlayerPhase.Probing && !currentPhase.isRetry
        val maxRetries = if (isInitialProbe) MAX_PROBE_RETRIES else MAX_PLAYING_RETRIES

        val retries = linkRetries.getOrDefault(failedUrl, 0)
        if (!isFatal && retries < maxRetries) {
            linkRetries[failedUrl] = retries + 1
            AppLogger.w("EmbeddedPlayerViewModel", "Retrying link ($retries/$maxRetries): $failedUrl")
            if (currentLink != null) {
                sendEffect(PlayerUiEffect.ShowToast("Stream error ($reason). Reconnecting (${retries + 1}/$maxRetries)..."))
                val startPos = playerState.positionMs.value.takeIf { it > 0L }
                    ?: currentState.launchData?.startPositionMs ?: 0L
                updateState {
                    copy(
                        launchData = launchData?.copy(startPositionMs = startPos),
                        reloadNonce = reloadNonce + 1,
                    )
                }
                updatePhase(PlayerPhase.Probing(currentLink, currentState.isScrapingLinks, isInitial = false, isRetry = true), currentState.failedLinks)
                return
            }
        }

        AppLogger.e("EmbeddedPlayerViewModel", "Playback error on $failedUrl: $reason (fatal=$isFatal)")
        val newFailed = currentState.failedLinks + (failedUrl to reason)
        val links = currentState.nextEpisodeLinks.ifEmpty { currentState.launchData?.links ?: emptyList() }
        val currentPos = playerState.positionMs.value
        val startPos = if (currentPos > 0L) currentPos else (currentState.launchData?.startPositionMs ?: 0L)
        val next = PlayerStreamSelector.pickBestActiveLink(links, newFailed.keys, startPos)

        if (next != null) {
            val failedGeneration = playbackGeneration
            val failedAttempt = currentState.reloadNonce
            val failedLinkObj = links.find { it.url == failedUrl }
            val cleanReason = PlayerErrorDiagnostics.sanitizePlaybackErrorReason(reason)
            val rawName = failedLinkObj?.name?.trim() ?: "Source"
            val cleanName = if (rawName.length > 36) rawName.take(34) + "…" else rawName
            val nextIndex = links.indexOf(next) + 1
            val totalLinks = links.size
            sendEffect(PlayerUiEffect.ShowToast("$cleanName failed ($cleanReason). Trying mirror candidate $nextIndex of $totalLinks..."))

            updateState {
                copy(
                    launchData = launchData?.copy(startPositionMs = startPos),
                    failedLinks = newFailed,
                )
            }
            viewModelScope.launch {
                delay(1000L)
                val latest = uiState.value
                if (playbackGeneration != failedGeneration || latest.reloadNonce != failedAttempt ||
                    latest.activeLink?.url != failedUrl || failedUrl !in latest.failedLinks
                ) return@launch
                updatePhase(PlayerPhase.Probing(next, latest.isScrapingLinks, isInitial = false), latest.failedLinks)
            }
        } else if (currentState.isScrapingLinks) {
            updatePhase(PlayerPhase.Scraping, newFailed)
        } else {
            AppLogger.e("EmbeddedPlayerViewModel", "All sources exhausted ($reason). Entering in-player diagnostic failure state.")
            enterExhaustedFailureState(reason, newFailed)
        }
    }

    private fun handleLinkChange(url: String) {
        val currentState = uiState.value
        val link = currentState.launchData?.links?.find { it.url == url }
        if (link != null) {
            linkRetries.clear()
            playerState.pause()
            val qualStr = if (link.quality > 0) " (${QualityDataHelper.formatQuality(link.quality)})" else ""
            sendEffect(PlayerUiEffect.ShowToast("Switching to ${link.name}$qualStr..."))
            val currentPos = playerState.positionMs.value
            val startPos = if (currentPos > 0L) currentPos else currentState.launchData.startPositionMs
            updateState {
                copy(
                    launchData = launchData?.copy(startPositionMs = startPos),
                    reloadNonce = if (currentState.activeLink?.url == url) reloadNonce + 1 else reloadNonce,
                )
            }
            updatePhase(PlayerPhase.Probing(link, currentState.isScrapingLinks, isInitial = false), emptyMap())
        }
    }

    private fun selectShader(shaderName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            DesktopDataStore.setKey(
                PlayerConfig.PREF_ACTIVE_SHADER,
                shaderName,
            )
        }
    }

    private fun episodeSessionKey(history: WatchHistory): String =
        "${history.parentId}:${history.episodeId ?: ""}"

    private fun isMovieLaunch(data: VideoLaunchData): Boolean {
        val resp = data.loadResponse
        return when {
            resp != null -> resp.isMovieResponse()
            data.episodes.size > 1 -> false
            else -> data.history.episode == null
        }
    }

    private fun resetCompletionGuard(data: VideoLaunchData) {
        val isMovie = isMovieLaunch(data)
        val expectedMinutes = if (isMovie) {
            data.loadResponse?.duration
        } else {
            val matchingEp = data.episodes.find { it.data == data.history.episodeId }
                ?: when (val resp = data.loadResponse) {
                    is com.lagradost.cloudstream3.TvSeriesLoadResponse -> resp.episodes.find { it.data == data.history.episodeId }
                    is com.lagradost.cloudstream3.AnimeLoadResponse -> resp.episodes.values.flatten().find { it.data == data.history.episodeId }
                    else -> null
                }
            matchingEp?.runTime?.takeIf { it > 0 }?.let { raw ->
                if (raw > 300) (raw + 30) / 60 else raw
            }
        }
        completionGuard.reset(
            isMovie = isMovie,
            expectedDurationMinutes = expectedMinutes,
            priorPositionSec = data.startPositionMs / 1000L,
            priorDurationSec = data.history.duration,
        )
    }

    private fun buildSafeProgressUpdate(
        baseHistory: WatchHistory,
        posSec: Long,
        durSec: Long,
        completionThreshold: Float,
        screenshotUrl: String? = baseHistory.screenshotUrl,
        atEof: Boolean = false,
        allowNearEndNextTransition: Boolean = false,
    ): Pair<WatchHistory, Boolean>? {
        if (!completionGuard.isDurationValidForPersistence(durSec)) return null
        if (!completionGuard.hasMinimumActivePlayback(durSec, atEof = atEof)) return null
        val canComplete = completionGuard.canMarkCompleted(
            posSec = posSec,
            durSec = durSec,
            completionThreshold = completionThreshold,
            atEof = atEof,
            allowNearEndNextTransition = allowNearEndNextTransition,
        )
        val safePosSec = if (canComplete) {
            durSec
        } else {
            completionGuard.clampPersistablePosition(
                posSec = posSec,
                durSec = durSec,
                completionThreshold = completionThreshold,
                atEof = atEof,
                allowNearEndNextTransition = allowNearEndNextTransition,
            )
        }
        if (safePosSec <= 0L) return null
        return baseHistory.copy(
            position = safePosSec,
            duration = durSec,
            screenshotUrl = screenshotUrl,
            updateTime = System.currentTimeMillis(),
        ) to canComplete
    }

    private fun savePosition(
        history: WatchHistory,
        forceNotify: Boolean = false,
        allowCompletion: Boolean = false,
        expectedGeneration: Long = playbackGeneration,
    ) {
        val name = history.showName.trim()
        if (name.isBlank() || name.equals("Unknown Channel", ignoreCase = true) || name.equals("Unknown", ignoreCase = true)) {
            return
        }
        if (!completionGuard.isDurationValidForPersistence(history.duration) || history.position <= 0L) {
            return
        }
        val activeState = uiState.value
        val activeEpisodeId = activeState.launchData?.history?.episodeId
        if (expectedGeneration != playbackGeneration || (activeEpisodeId != null && history.episodeId != null && activeEpisodeId != history.episodeId)) {
            return
        }
        val epKey = episodeSessionKey(history)
        if (!allowCompletion && completedEpisodeKeysInSession.contains(epKey)) {
            return
        }
        if (allowCompletion) {
            completedEpisodeKeysInSession.add(epKey)
        }
        saveJob?.cancel()
        saveJob = viewModelScope.launch(Dispatchers.IO) {
            val previousFlush = flushJob
            if (previousFlush != null && previousFlush.isActive) {
                previousFlush.join()
            }
            historyPersistenceMutex.withLock {
                if (expectedGeneration != playbackGeneration) return@withLock
                if (!allowCompletion && completedEpisodeKeysInSession.contains(epKey)) return@withLock
                val latestState = uiState.value
                val latestEpId = latestState.launchData?.history?.episodeId
                if (latestEpId != null && history.episodeId != null && latestEpId != history.episodeId) {
                    return@withLock
                }
                WatchHistoryCoordinator.saveWithNextEpisodeQueue(
                    history = history,
                    hasNextEpisode = latestState.hasNextEpisode,
                    nextEpisode = latestState.nextEpisodeData,
                    saveProgress = savePlaybackProgress,
                    forceNotify = forceNotify,
                    allowCompletion = allowCompletion,
                )
            }
        }
    }

    private fun flushCurrentEpisodeProgress(
        markCompletedIfNearEnd: Boolean = false,
        atEof: Boolean = false,
        allowNearEndNextTransition: Boolean = false,
        completionThresholdOverride: Float? = null,
    ) {
        val activeState = uiState.value
        val currentData = activeState.launchData ?: return
        val currentDurSec = playerState.durationMs.value / 1000L
        val currentPosSec = playerState.positionMs.value / 1000L
        if (currentDurSec <= 0 && currentData.history.duration <= 0) return

        val durSec = if (currentDurSec > 0) currentDurSec else currentData.history.duration
        val posSec = if (currentPosSec > 0) currentPosSec else currentData.history.position
        val threshold = completionThresholdOverride ?: if (markCompletedIfNearEnd) 0.80f else 0.85f
        val isTerminalMilestone = atEof || allowNearEndNextTransition
        val (updatedHistory, allowCompletion) = buildSafeProgressUpdate(
            baseHistory = currentData.history,
            posSec = posSec,
            durSec = durSec,
            completionThreshold = threshold,
            atEof = atEof,
            allowNearEndNextTransition = allowNearEndNextTransition,
        ) ?: run {
            if (isTerminalMilestone) {
                dispatchAutoTrackerCompletionIfEligible(
                    data = currentData,
                    posSec = posSec,
                    durSec = durSec,
                    atEof = atEof,
                    allowNearEndNextTransition = allowNearEndNextTransition,
                    isMilestone = true,
                )
            }
            return
        }
        val epKey = episodeSessionKey(updatedHistory)
        if (!allowCompletion && completedEpisodeKeysInSession.contains(epKey)) {
            dispatchAutoTrackerCompletionIfEligible(
                data = currentData,
                posSec = posSec,
                durSec = durSec,
                atEof = atEof,
                allowNearEndNextTransition = allowNearEndNextTransition,
                isMilestone = isTerminalMilestone,
            )
            return
        }
        if (allowCompletion) {
            completedEpisodeKeysInSession.add(epKey)
        }

        val capturedHasNext = activeState.hasNextEpisode
        val capturedNextEp = activeState.nextEpisodeData
        saveJob?.cancel()
        saveJob = null
        val previousFlush = flushJob
        flushJob = viewModelScope.launch(Dispatchers.IO + NonCancellable) {
            previousFlush?.join()
            historyPersistenceMutex.withLock {
                WatchHistoryCoordinator.saveWithNextEpisodeQueue(
                    history = updatedHistory,
                    hasNextEpisode = capturedHasNext,
                    nextEpisode = capturedNextEp,
                    saveProgress = savePlaybackProgress,
                    forceNotify = true,
                    allowCompletion = allowCompletion,
                )
            }
        }
        dispatchAutoTrackerCompletionIfEligible(
            data = currentData,
            posSec = posSec,
            durSec = durSec,
            atEof = atEof,
            allowNearEndNextTransition = allowNearEndNextTransition,
            isMilestone = isTerminalMilestone,
        )
    }

    private fun autoSyncThresholdRatio(): Float =
        ((trackingRepository?.getAutoSyncThresholdPercent() ?: 80).coerceIn(80, 90)) / 100f

    private fun dispatchAutoTrackerCompletionIfEligible(
        data: VideoLaunchData,
        posSec: Long,
        durSec: Long,
        atEof: Boolean = false,
        allowNearEndNextTransition: Boolean = false,
        isMilestone: Boolean = atEof || allowNearEndNextTransition,
    ) {
        val engine = trackerSyncEngine ?: return
        val thresholdPct = autoSyncThresholdRatio()
        if (!completionGuard.canAutoTrackCompleted(
                posSec = posSec,
                durSec = durSec,
                completionThreshold = thresholdPct,
                atEof = atEof,
                allowNearEndNextTransition = allowNearEndNextTransition,
            )
        ) {
            return
        }

        val showUrl = data.loadResponse?.url?.takeIf { it.isNotBlank() } ?: data.history.showUrl
        val cachedState = if (showUrl.isNotBlank()) EnrichedDetailsCache.get(showUrl) else null
        val isMovieType = data.loadResponse is com.lagradost.cloudstream3.MovieLoadResponse ||
            data.loadResponse?.type in setOf(TvType.Movie, TvType.AnimeMovie)
        val epNum = data.history.episode ?: if (isMovieType) 1 else null
        if (epNum == null || epNum <= 0) return

        val seasonNum = (data.history.season ?: cachedState?.selectedSeason ?: 1).coerceAtLeast(1)
        val sessionKey = "${data.history.parentId}:$seasonNum:$epNum"
        var claimedDispatch = false
        autoSyncStates.compute(sessionKey) { _, existing ->
            val canClaim = existing == null || (isMilestone && existing == AutoSyncAttemptState.RETRYABLE)
            if (canClaim) {
                claimedDispatch = true
                AutoSyncAttemptState.IN_FLIGHT
            } else {
                existing
            }
        }
        if (!claimedDispatch) return

        val tvType = data.loadResponse?.type
            ?: cachedState?.response?.type
            ?: if (isMovieType) TvType.Movie else TvType.Anime

        engine.enqueueCompletionForConnectedTrackers(
            baseRequest = SyncCompletionRequest(
                apiName = data.loadResponse?.apiName?.takeIf { it.isNotBlank() } ?: data.history.apiName,
                showUrl = showUrl,
                showTitle = data.loadResponse?.name?.takeIf { it.isNotBlank() } ?: data.history.showName,
                mappedSeason = seasonNum,
                episodeNum = epNum,
                year = data.resolvedYear ?: cachedState?.enrichedYear ?: data.loadResponse?.year,
                tvType = tvType,
                completionVerified = true,
                canonicalSeed = data.canonicalSeed ?: cachedState?.canonicalSeed,
                resolvedAnilistId = data.resolvedAnilistId ?: cachedState?.anilistId,
                resolvedMalId = data.resolvedMalId ?: cachedState?.malId,
                resolvedTmdbId = cachedState?.tmdbId,
                resolvedImdbId = cachedState?.imdbId,
                hasMultipleSeasons = data.hasMultipleSeasons,
            ),
            onBatchComplete = { batchResults ->
                val anyFailed = batchResults.values.any { it is SyncExecutionResult.Failed }
                val anyTerminalOutcome = batchResults.values.any {
                    it is SyncExecutionResult.Synced ||
                        it is SyncExecutionResult.AlreadySynced ||
                        it is SyncExecutionResult.Cancelled ||
                        it is SyncExecutionResult.Blocked
                }
                val nextState = if (anyFailed || batchResults.isEmpty() || !anyTerminalOutcome) {
                    AutoSyncAttemptState.RETRYABLE
                } else {
                    AutoSyncAttemptState.SETTLED
                }
                autoSyncStates.compute(sessionKey) { _, current ->
                    if (current == AutoSyncAttemptState.IN_FLIGHT) nextState else current
                }
            },
        )
    }

    private fun init(initialData: VideoLaunchData) {
        playbackGeneration++
        linkRetries.clear()
        lastSavedPositionSec = initialData.startPositionMs / 1000L
        scrapeCoordinator.cancelAll()
        countdownJob?.cancel()
        timeoutJob?.cancel()
        scraper.cancelPreScrape()

        resetRuntimeForNewEpisode()
        val isFinished = initialData.history.duration > 0 && initialData.history.position >= initialData.history.duration - 15
        val adjustedData = if (isFinished) {
            initialData.copy(
                startPositionMs = 0L,
                history = initialData.history.copy(position = 0L),
            )
        } else {
            initialData
        }
        resetCompletionGuard(adjustedData)

        val showUrl = adjustedData.loadResponse?.url ?: adjustedData.history.showUrl
        val cachedState = if (showUrl.isNotBlank()) EnrichedDetailsCache.get(showUrl) else null
        val hydratedData = if (cachedState != null) {
            adjustedData.copy(
                enrichedLogoUrl = adjustedData.enrichedLogoUrl?.takeIf { it.isNotBlank() } ?: cachedState.enrichedLogoUrl,
                enrichedBackdropUrl = adjustedData.enrichedBackdropUrl?.takeIf { it.isNotBlank() } ?: cachedState.enrichedBackdropUrl,
                enrichedActors = adjustedData.enrichedActors?.takeIf { it.isNotEmpty() } ?: cachedState.enrichedActors,
                loadResponse = adjustedData.loadResponse ?: cachedState.response,
            )
        } else {
            adjustedData
        }

        updateState { copy(launchData = hydratedData, phase = PlayerPhase.Idle, failedLinks = emptyMap()) }
        prepareEpisodeMetadataHelpers(hydratedData)

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val currentLaunch = uiState.value.launchData ?: hydratedData
                val currentShowUrl = currentLaunch.loadResponse?.url ?: currentLaunch.history.showUrl
                if (currentShowUrl.isBlank()) return@launch

                var effectiveResp = currentLaunch.loadResponse
                if (effectiveResp == null) {
                    val apiName = currentLaunch.history.apiName
                    val provider = APIHolder.allProviders.firstOrNull {
                        it.name == apiName && it.mainUrl.isNotBlank() && currentShowUrl.startsWith(it.mainUrl)
                    } ?: APIHolder.getApiFromNameNull(apiName)

                    if (provider != null) {
                        val res = SafePluginInvoker.invokeOrNull(
                            tag = "HistoryLaunch:${provider.name}",
                            timeoutMs = SafePluginInvoker.TIMEOUT_LOAD_MS,
                        ) {
                            provider.load(currentShowUrl)
                        }
                        if (res is LoadResponse) {
                            com.lagradost.cloudstream3.desktop.utils.ArchivePackFilter.sanitizeLoadResponse(res)
                            effectiveResp = res
                            updateState {
                                val curr = launchData
                                if (curr != null) {
                                    copy(launchData = curr.copy(loadResponse = res))
                                } else {
                                    this
                                }
                            }
                        }
                    }
                }

                if (effectiveResp != null) {
                    val activeLaunch = uiState.value.launchData ?: hydratedData
                    val missingLogo = activeLaunch.enrichedLogoUrl.isNullOrBlank() && effectiveResp.logoUrl.isNullOrBlank()
                    val missingCast = activeLaunch.enrichedActors.isNullOrEmpty() && effectiveResp.actors.isNullOrEmpty()
                    val missingBackdrop = activeLaunch.enrichedBackdropUrl.isNullOrBlank() && effectiveResp.backgroundPosterUrl.isNullOrBlank()

                    if (missingLogo || missingCast || missingBackdrop) {
                        com.lagradost.cloudstream3.desktop.metadata.MetadataPipeline.enrich(
                            loaded = effectiveResp,
                            url = currentShowUrl,
                            fetchCast = true,
                            callbacks = com.lagradost.cloudstream3.desktop.metadata.MetadataEnrichmentCallbacks(
                                onLogoLoaded = { logo ->
                                    updateState {
                                        val curr = launchData
                                        if (curr != null && (curr.enrichedLogoUrl.isNullOrBlank() || curr.enrichedLogoUrl != logo)) {
                                            copy(launchData = curr.copy(enrichedLogoUrl = logo))
                                        } else {
                                            this
                                        }
                                    }
                                },
                                onBackdropLoaded = { backdrop ->
                                    updateState {
                                        val curr = launchData
                                        if (curr != null && (curr.enrichedBackdropUrl.isNullOrBlank() || curr.enrichedBackdropUrl != backdrop)) {
                                            copy(launchData = curr.copy(enrichedBackdropUrl = backdrop))
                                        } else {
                                            this
                                        }
                                    }
                                },
                                onActorsLoaded = { actors ->
                                    updateState {
                                        val curr = launchData
                                        if (curr != null && (curr.enrichedActors.isNullOrEmpty() || curr.enrichedActors != actors)) {
                                            copy(launchData = curr.copy(enrichedActors = actors))
                                        } else {
                                            this
                                        }
                                    }
                                },
                                onMetadataLoaded = { _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, duration, _, actors, _, _ ->
                                    if (duration != null && duration > 0 && isMovieLaunch(activeLaunch)) {
                                        completionGuard.updateExpectedDurationMinutes(duration)
                                    }
                                    if (!actors.isNullOrEmpty()) {
                                        updateState {
                                            val curr = launchData
                                            if (curr != null && curr.enrichedActors.isNullOrEmpty()) {
                                                copy(launchData = curr.copy(enrichedActors = actors))
                                            } else {
                                                this
                                            }
                                        }
                                    }
                                },
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.w("EmbeddedPlayerViewModel", "Background metadata hydration failed: ${e.message}")
            }
        }

        val epId = hydratedData.history.episodeId
        if (hydratedData.links.isEmpty() && epId != null) {
            val apiName = hydratedData.loadResponse?.apiName ?: hydratedData.history.apiName
            val showUrl = hydratedData.loadResponse?.url ?: hydratedData.history.showUrl
            val provider = APIHolder.allProviders.firstOrNull {
                it.name == apiName && it.mainUrl.isNotBlank() && showUrl.startsWith(it.mainUrl)
            } ?: APIHolder.getApiFromNameNull(apiName)
            if (provider != null) {
                val targetEp = provider.newEpisode(epId) {
                    this.name = hydratedData.history.episodeName ?: hydratedData.history.showName
                    this.posterUrl = hydratedData.history.episodeThumbnailUrl ?: hydratedData.history.posterUrl
                    this.description = hydratedData.history.episodeDescription
                    this.season = hydratedData.history.season
                    this.episode = hydratedData.history.episode
                }
                updateState {
                    copy(
                        phase = PlayerPhase.Scraping,
                        targetEpisodeData = targetEp,
                        nextEpisodeLinks = emptyList(),
                        nextEpisodeSubtitles = hydratedData.subtitles,
                    )
                }
                scrapeCoordinator.startScrape(provider, epId, hydratedData, targetEp)
            } else {
                AppLogger.e("EmbeddedPlayerViewModel", "Provider not found for apiName='$apiName'. Cannot scrape links.")
                sendEffect(PlayerUiEffect.ShowError("Plugin not found — cannot load video."))
                sendEffect(PlayerUiEffect.ClosePlayer)
            }
        } else if (hydratedData.links.isNotEmpty()) {
            val selected = hydratedData.links.getOrNull(hydratedData.initialIndex)
                ?: PlayerStreamSelector.pickBestActiveLink(hydratedData.links, emptySet(), hydratedData.startPositionMs)
            if (selected != null) {
                updatePhase(PlayerPhase.Probing(selected, false))
            } else {
                updatePhase(PlayerPhase.Idle)
            }
        }
    }

    private fun loadEpisode(episode: Episode, isNextEpisodeTransition: Boolean = false) {
        val currentTarget = uiState.value.targetEpisodeData
        val currentPhase = uiState.value.phase
        if (currentTarget?.data == episode.data && (currentPhase is PlayerPhase.Scraping || currentPhase is PlayerPhase.Probing)) {
            AppLogger.d("EmbeddedPlayerViewModel", "loadEpisode: already loading episode ${episode.data}, ignoring redundant dispatch")
            return
        }
        linkRetries.clear()
        val activeState = uiState.value
        val currentData = activeState.launchData ?: return

        val lockUnreleased = AppearanceConfig.lockUnreleasedEpisodes.value
        val hasCachedLinks = LinkCache.get(episode.data) != null
        val resolvedApiName = currentData.loadResponse?.apiName ?: currentData.history.apiName
        val lockStatus = PlayerEpisodeNavigator.checkEpisodeLock(
            episode = episode,
            resolvedApiName = resolvedApiName,
            lockUnreleased = lockUnreleased,
            hasCachedLinks = hasCachedLinks,
        )
        if (lockStatus.isLocked) {
            sendEffect(PlayerUiEffect.ShowToast(lockStatus.message ?: "Episode is locked."))
            return
        }

        val isAdvancingToNext = isNextEpisodeTransition ||
            (activeState.nextEpisodeData?.data == episode.data && episode.data != currentData.history.episodeId)
        flushCurrentEpisodeProgress(
            markCompletedIfNearEnd = true,
            allowNearEndNextTransition = isAdvancingToNext,
            completionThresholdOverride = if (isAdvancingToNext) minOf(0.85f, autoSyncThresholdRatio()) else null,
        )
        playbackGeneration++
        lastSavedPositionSec = 0L

        countdownJob?.cancel()
        scrapeCoordinator.cancelAll()
        playerState.pause()
        resetRuntimeForNewEpisode()

        val isOffline = currentData.history.apiName in listOf("Offline", "Local") || File(episode.data).exists()
        if (isOffline) {
            val file = File(episode.data)
            if (file.exists()) {
                viewModelScope.launch(Dispatchers.IO) {
                    val offlineLink = newExtractorLink(
                        source = "Downloaded (Offline)",
                        name = episode.name ?: file.name,
                        url = file.absolutePath,
                        type = if (file.name.contains(".m3u8", ignoreCase = true)) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO,
                    ) {
                        this.referer = ""
                        this.quality = Qualities.Unknown.value
                    }
                    val newLaunchData = currentData.copy(
                        links = listOf(offlineLink),
                        initialIndex = 0,
                        title = episode.name ?: file.name,
                        startPositionMs = 0L,
                        history = currentData.history.copy(
                            showUrl = file.absolutePath,
                            episodeId = file.absolutePath,
                            episode = episode.episode,
                            season = episode.season,
                            position = 0L,
                            duration = 0L,
                            updateTime = System.currentTimeMillis(),
                            episodeName = episode.name,
                        ),
                    )
                    resetCompletionGuard(newLaunchData)
                    prepareEpisodeMetadataHelpers(newLaunchData)
                    updateState {
                        copy(
                            launchData = newLaunchData,
                            phase = PlayerPhase.Probing(offlineLink, stillScraping = false),
                            targetEpisodeData = null,
                            nextEpisodeLinks = listOf(offlineLink),
                            nextEpisodeError = null,
                        )
                    }
                }
                return
            }
        }

        updateState {
            copy(
                phase = PlayerPhase.Scraping,
                nextEpisodeError = null,
                nextEpisodeLinks = emptyList(),
                nextEpisodeSubtitles = emptyList(),
                targetEpisodeData = episode,
                failedLinks = emptyMap(),
            )
        }

        val isTorbox = currentData.history.apiName.equals("Torbox", ignoreCase = true)
        if (isTorbox) {
            viewModelScope.launch(Dispatchers.IO) {
                loadTorboxEpisode(episode, currentData)
            }
            return
        }

        val apiName = currentData.loadResponse?.apiName ?: currentData.history.apiName
        val provider = APIHolder.getApiFromNameNull(apiName)

        if (provider != null) {
            scrapeCoordinator.startScrape(provider, episode.data, currentData, episode)
        } else {
            updateState {
                copy(
                    targetEpisodeData = null,
                    phase = PlayerPhase.Idle,
                )
            }
        }
    }

    private suspend fun loadTorboxEpisode(episode: Episode, currentData: VideoLaunchData) {
        val apiKey = DesktopDataStore.getKey<String>(DesktopDataStore.PREF_TORBOX_API_KEY)?.trim().orEmpty()
        if (apiKey.isBlank()) {
            AppLogger.e("EmbeddedPlayerViewModel", "Torbox API key not configured")
            sendEffect(PlayerUiEffect.ShowToast("Torbox API key not configured"))
            updateState { copy(targetEpisodeData = null, phase = PlayerPhase.Idle) }
            return
        }

        val resolved = PlayerEpisodeNavigator.resolveTorboxStream(apiKey, episode, currentData)
        if (resolved != null) {
            val (activeLink, videoTitle) = resolved
            val pastHistory = DesktopDataStore.getEpisodeWatched(
                parentId = currentData.history.parentId,
                episodeId = episode.data,
            )
            val startPos = if (pastHistory != null && pastHistory.duration > 0 && pastHistory.position < pastHistory.duration - 15) {
                pastHistory.position * 1000L
            } else {
                0L
            }
            val newHistory = currentData.history.copy(
                showUrl = activeLink.url,
                episodeId = episode.data,
                episode = episode.episode,
                season = episode.season,
                position = startPos / 1000L,
                duration = pastHistory?.duration ?: 0L,
                updateTime = System.currentTimeMillis(),
                episodeName = videoTitle,
            )
            val newLaunchData = currentData.copy(
                links = listOf(activeLink),
                initialIndex = 0,
                title = videoTitle,
                startPositionMs = startPos,
                history = newHistory,
            )
            resetCompletionGuard(newLaunchData)
            prepareEpisodeMetadataHelpers(newLaunchData)
            updateState {
                copy(
                    launchData = newLaunchData,
                    phase = PlayerPhase.Probing(activeLink, stillScraping = false),
                    targetEpisodeData = null,
                    nextEpisodeLinks = listOf(activeLink),
                    nextEpisodeError = null,
                    failedLinks = emptyMap(),
                )
            }
        } else {
            AppLogger.e("EmbeddedPlayerViewModel", "Failed to resolve Torbox stream for episode ${episode.data}")
            sendEffect(PlayerUiEffect.ShowToast("Failed to resolve stream for ${episode.name ?: "episode"}"))
            updateState {
                copy(
                    targetEpisodeData = null,
                    phase = PlayerPhase.Idle,
                )
            }
        }
    }

    private fun cancelLoading() {
        scrapeCoordinator.cancelLoading()
    }

    private fun cancelScraping() {
        scrapeCoordinator.cancelScraping()
    }

    private fun playLoadedEpisode() {
        linkRetries.clear()
        viewModelScope.launch(Dispatchers.IO) {
            val currentData = uiState.value.launchData ?: return@launch
            val epData = uiState.value.targetEpisodeData ?: return@launch
            val currentLinks = uiState.value.nextEpisodeLinks
            if (currentLinks.isEmpty()) return@launch

            val pastHistory = DesktopDataStore.getEpisodeWatched(
                parentId = currentData.history.parentId,
                episodeId = epData.data,
            )

            val startPos = if (pastHistory != null && pastHistory.duration > 0 && pastHistory.position < pastHistory.duration - 15) {
                pastHistory.position * 1000L
            } else {
                0L
            }

            val newHistory = currentData.history.copy(
                episodeId = epData.data,
                episode = epData.episode,
                season = epData.season,
                position = startPos / 1000L,
                duration = pastHistory?.duration ?: 0L,
                episodeName = epData.name,
                episodeThumbnailUrl = epData.posterUrl ?: currentData.history.posterUrl,
                episodeDescription = epData.description ?: currentData.history.episodeDescription,
            )

            val newLaunchData = currentData.copy(
                links = currentLinks,
                subtitles = uiState.value.nextEpisodeSubtitles,
                history = newHistory,
                initialIndex = 0,
                startPositionMs = startPos,
                title = buildString {
                    append(newHistory.showName)
                    if (newHistory.season != null && newHistory.episode != null) {
                        append(" - S${newHistory.season}E${newHistory.episode}")
                    } else if (newHistory.episode != null) {
                        append(" - E${newHistory.episode}")
                    }
                },
            )
            resetCompletionGuard(newLaunchData)

            val best = PlayerStreamSelector.pickBestActiveLink(currentLinks, uiState.value.failedLinks.keys, startPos)

            updateState {
                copy(
                    nextEpisodeError = null,
                    targetEpisodeData = null,
                    nextEpisodeLinks = emptyList(),
                    nextEpisodeSubtitles = emptyList(),
                    launchData = newLaunchData,
                )
            }
            if (best != null) {
                updatePhase(PlayerPhase.Probing(best, false))
            } else {
                updatePhase(PlayerPhase.Idle)
            }
        }
    }

    private fun loadNextEpisode() {
        if (uiState.value.showInactivityPrompt) return
        linkRetries.clear()
        val episodes = uiState.value.episodes
        val currentData = uiState.value.launchData ?: return
        val currentEpId = currentData.history.episodeId
        val currentEpNum = currentData.history.episode
        val currentSeasonNum = currentData.history.season

        val nextEpisode = PlayerEpisodeNavigator.findNextEpisode(
            episodes = episodes,
            currentEpId = currentEpId,
            currentEpNum = currentEpNum,
            currentSeasonNum = currentSeasonNum,
        )

        if (nextEpisode != null) {
            val lockUnreleased = AppearanceConfig.lockUnreleasedEpisodes.value
            val apiName = currentData.loadResponse?.apiName ?: currentData.history.apiName
            val hasCachedLinks = LinkCache.get(nextEpisode.data) != null
            val lockStatus = PlayerEpisodeNavigator.checkEpisodeLock(
                episode = nextEpisode,
                resolvedApiName = apiName,
                lockUnreleased = lockUnreleased,
                hasCachedLinks = hasCachedLinks,
            )
            if (lockStatus.isLocked) {
                updateState {
                    copy(
                        phase = PlayerPhase.Idle,
                        countdownToNextEpisode = null,
                    )
                }
                sendEffect(PlayerUiEffect.ShowToast(lockStatus.message ?: "Next episode is locked."))
                return
            }
            loadEpisode(nextEpisode, isNextEpisodeTransition = true)
        } else {
            updateState {
                copy(
                    phase = PlayerPhase.Idle,
                    countdownToNextEpisode = null,
                )
            }
            sendEffect(PlayerUiEffect.ShowToast("No next episode found"))
        }
    }

    private fun loadPrevEpisode() {
        linkRetries.clear()
        val episodes = uiState.value.episodes
        val currentData = uiState.value.launchData ?: return
        val currentEpId = currentData.history.episodeId
        val currentEpNum = currentData.history.episode
        val currentSeasonNum = currentData.history.season

        val prevEpisode = PlayerEpisodeNavigator.findPrevEpisode(
            episodes = episodes,
            currentEpId = currentEpId,
            currentEpNum = currentEpNum,
            currentSeasonNum = currentSeasonNum,
        )

        if (prevEpisode != null) {
            loadEpisode(prevEpisode)
        } else {
            updateState {
                copy(
                    phase = PlayerPhase.Idle,
                    countdownToNextEpisode = null,
                )
            }
            sendEffect(PlayerUiEffect.ShowToast("No previous episode found"))
        }
    }

    private fun resetRuntimeForNewEpisode() {
        playerState.reset()
        com.lagradost.player.impl.proxy.LocalStreamProxyState.loadingStatus.value = null
    }

    private fun loadSkipIntervalsForLaunch(data: VideoLaunchData, durationSeconds: Double) {
        val currentEp = uiState.value.episodes.find { it.data == data.history.episodeId }
        val epNum = data.history.episode ?: currentEp?.episode ?: 1
        val seasonNum = data.history.season ?: currentEp?.season ?: 1
        val showTitle = data.history.showName.ifBlank { data.loadResponse?.name ?: data.title.orEmpty() }
        val isOffline = data.history.apiName in listOf("Offline", "Local")
        if (showTitle.isNotBlank() && !isOffline) {
            playerState.loadSkipIntervals(
                title = showTitle,
                episode = epNum,
                season = seasonNum,
                durationSeconds = durationSeconds,
            )
        }
    }

    private fun prepareEpisodeMetadataHelpers(data: VideoLaunchData) {
        loadSkipIntervalsForLaunch(data, durationSeconds = 0.0)
        val currentEp = uiState.value.episodes.find { it.data == data.history.episodeId }
        val season = data.history.season ?: currentEp?.season
        val episode = data.history.episode ?: currentEp?.episode
        val parentId = data.history.parentId
        val episodeId = data.history.episodeId
        val imdbId = parentId.takeIf { it.startsWith("tt", ignoreCase = true) }
            ?: episodeId?.takeIf { it.startsWith("tt", ignoreCase = true) }?.substringBefore(":")
        val displayTitle = data.title ?: data.history.showName
        playerState.autoFetchSubtitles(
            title = displayTitle,
            parentId = parentId,
            season = season,
            episode = episode,
            year = data.loadResponse?.year ?: data.resolvedYear,
            imdbId = imdbId,
        )
    }
}
