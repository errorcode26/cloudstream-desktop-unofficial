package com.lagradost.cloudstream3.desktop.ui.screens.details

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.desktop.core.preference.PreferenceKeys
import com.lagradost.cloudstream3.desktop.di.AppContainerHolder
import com.lagradost.cloudstream3.desktop.domain.bookmarks.interactor.GetBookmarks
import com.lagradost.cloudstream3.desktop.domain.bookmarks.repository.BookmarksRepository
import com.lagradost.cloudstream3.desktop.domain.history.interactor.GetWatchHistory
import com.lagradost.cloudstream3.desktop.domain.history.interactor.RemoveWatchHistory
import com.lagradost.cloudstream3.desktop.domain.history.interactor.UpsertWatchHistory
import com.lagradost.cloudstream3.desktop.domain.tracking.repository.TrackingRepository
import com.lagradost.cloudstream3.desktop.metadata.EpisodeRatingCoordinator
import com.lagradost.cloudstream3.desktop.metadata.MetadataConfig
import com.lagradost.cloudstream3.desktop.metadata.RatingSource
import com.lagradost.cloudstream3.desktop.metadata.hasDistinctMultipleSeasons
import com.lagradost.cloudstream3.desktop.metadata.isAnimeMedia
import com.lagradost.cloudstream3.desktop.metadata.isMovieResponse
import com.lagradost.cloudstream3.desktop.metadata.mergeEpisodeRatingSources
import com.lagradost.cloudstream3.desktop.metadata.providers.ImdbMetadataProvider
import com.lagradost.cloudstream3.desktop.ui.base.BaseMviViewModel
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEffect
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiState
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.WatchHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

class DetailsViewModel(
    val provider: MainAPI,
    val url: String,
    val preloadedName: String? = null,
    val preloadedPoster: String? = null,
    val preloadedBg: String? = null,
    val initialSeason: Int? = null,
    val targetEpisodeId: String? = null,
    val canonicalSeed: com.lagradost.cloudstream3.desktop.metadata.CanonicalMediaSeed? = null,
    cachedResponse: LoadResponse? = DetailsCache.get(url),
    cachedUiState: DetailsUiState? = EnrichedDetailsCache.get(url),
    private val getWatchHistory: GetWatchHistory = AppContainerHolder.container.getWatchHistory,
    private val upsertWatchHistory: UpsertWatchHistory = AppContainerHolder.container.upsertWatchHistory,
    private val removeWatchHistory: RemoveWatchHistory = AppContainerHolder.container.removeWatchHistory,
    private val getBookmarks: GetBookmarks = AppContainerHolder.container.getBookmarks,
    private val bookmarksRepository: BookmarksRepository = AppContainerHolder.container.bookmarksRepository,
    private val trackingRepository: TrackingRepository = AppContainerHolder.container.trackingRepository,
    private val trackerSyncEngine: com.lagradost.cloudstream3.desktop.tracking.TrackerSyncEngine? = runCatching {
        AppContainerHolder.container.trackerSyncEngine
    }.getOrNull(),
    private val enrichmentFlowProvider: (MainAPI, String, String?, String?, String?, com.lagradost.cloudstream3.desktop.metadata.CanonicalMediaSeed?) -> kotlinx.coroutines.flow.Flow<EnrichmentUpdate> =
        { p, u, n, pos, bg, seed -> GetEnrichedDetailsUseCase(p, u, n, pos, bg, seed) },
    private val stabilizationTimeoutMs: Long = 2_500L,
) : BaseMviViewModel<DetailsUiState, DetailsUiEvent, DetailsUiEffect>(
    initialState = cachedUiState?.copy(
        fetchFailed = false,
        error = null,
        watchHistory = emptyMap(),
        bookmarks = emptyMap(),
        episodeUserRatings = emptyMap(),
        selectedSeason = initialSeason ?: cachedUiState.selectedSeason,
        hasUserSelectedSeason = initialSeason != null,
        canonicalSeed = canonicalSeed ?: cachedUiState.canonicalSeed,
        tmdbId = canonicalSeed?.tmdbId ?: cachedUiState.tmdbId,
        imdbId = canonicalSeed?.imdbId ?: cachedUiState.imdbId,
        anilistId = canonicalSeed?.anilistId ?: cachedUiState.anilistId,
        malId = canonicalSeed?.malId ?: cachedUiState.malId,
    ) ?: DetailsUiState(
        preloadedName = preloadedName,
        response = cachedResponse,
        episodeRatingSources = cachedResponse?.let { EpisodeRatingCoordinator.snapshotFor(it) }.orEmpty(),
        tmdbId = canonicalSeed?.tmdbId,
        imdbId = canonicalSeed?.imdbId,
        anilistId = canonicalSeed?.anilistId,
        malId = canonicalSeed?.malId,
        canonicalSeed = canonicalSeed,
        selectedSeason = initialSeason,
        hasUserSelectedSeason = initialSeason != null,
        enrichedLogoUrl = cachedResponse?.logoUrl,
        enrichedBackdropUrl = cachedResponse?.backgroundPosterUrl,
        isLoading = cachedResponse == null,
        fakeData = if (cachedResponse == null) {
            @Suppress("DEPRECATION_ERROR", "DEPRECATION")
            MovieLoadResponse(
                name = preloadedName ?: "",
                url = url,
                apiName = provider.name,
                type = TvType.Movie,
                dataUrl = url,
                posterUrl = preloadedPoster,
            ).apply {
                this.backgroundPosterUrl = preloadedBg
            }
        } else {
            null
        },
    ),
) {

    private val trackerCoordinator = DetailsTrackerCoordinator(
        scope = viewModelScope,
        provider = provider,
        fallbackUrl = url,
        preloadedName = preloadedName,
        trackingRepository = trackingRepository,
        getState = { uiState.value },
        updateState = ::updateState,
        sendEffect = ::sendEffect,
    )

    @Volatile
    private var hasUserToggledRightColumnPin = false

    @Volatile
    private var hasUserChangedEpisodeLayout = false

    private var loadJob: Job? = null

    private class OptimisticSyncGate {
        private val lock = Any()
        private var seq = 0L
        private var pendingWrites = 0
        private var missedRefresh = false
        val refreshTrigger = MutableSharedFlow<Unit>(
            replay = 0,
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        fun snapshotSeqBeforeRead(): Long? = synchronized(lock) {
            if (pendingWrites > 0) {
                missedRefresh = true
                null
            } else {
                seq
            }
        }

        fun mutateOptimistically(apply: () -> Unit) {
            synchronized(lock) {
                pendingWrites++
                seq++
                apply()
            }
        }

        fun finishMutationWrite() {
            val shouldRefresh = synchronized(lock) {
                if (pendingWrites > 0) pendingWrites--
                val need = pendingWrites == 0 && missedRefresh
                if (need) missedRefresh = false
                need
            }
            if (shouldRefresh) {
                refreshTrigger.tryEmit(Unit)
            }
        }

        inline fun applyIfClean(readSeq: Long, apply: () -> Unit): Boolean {
            synchronized(lock) {
                return if (pendingWrites == 0 && seq == readSeq) {
                    apply()
                    true
                } else {
                    missedRefresh = true
                    false
                }
            }
        }
    }

    private val watchHistorySyncGate = OptimisticSyncGate()
    private val episodeRatingSyncGate = OptimisticSyncGate()

    private val fetchedEpisodeSeasons = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val preference = DesktopDataStore.PREF_ENABLE_DOWNLOAD_BUTTONS
            DesktopDataStore.keyUpdates.onSubscription { emit(preference) }.collect { key ->
                if (key == preference) {
                    val enabled = DesktopDataStore.getKey<Boolean>(preference) ?: true
                    updateState { copy(enableDownloadButtons = enabled) }
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val autoPlay = DesktopDataStore.getKey<Boolean>(com.lagradost.cloudstream3.desktop.player.PlayerConfig.PREF_AUTO_PLAY) ?: true
            val isStacked = DesktopDataStore.getKey<Boolean>(PreferenceKeys.PREF_EPISODES_STACKED_VIEW) ?: false
            val viewMode = DesktopDataStore.getKey<Int>(PreferenceKeys.PREF_EPISODES_VIEW_MODE) ?: if (isStacked) 1 else 0
            val isPinned = DesktopDataStore.getKey<Boolean>(PreferenceKeys.DETAILS_RIGHT_COLUMN_PINNED) ?: false
            updateState {
                copy(
                    autoPlayEnabled = autoPlay,
                    isEpisodesStackedView = if (hasUserChangedEpisodeLayout) isEpisodesStackedView else isStacked,
                    episodeViewMode = if (hasUserChangedEpisodeLayout) episodeViewMode else viewMode,
                    isRightColumnPinned = if (hasUserToggledRightColumnPin) isRightColumnPinned else isPinned,
                )
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            combine(
                getWatchHistory.subscribeAll(),
                uiState.map { Pair(it.response?.url, it.response?.apiName) }.distinctUntilChanged(),
                watchHistorySyncGate.refreshTrigger.onStart { emit(Unit) },
            ) { _, _, _ ->
                DetailsWatchCoordinator.resolveCandidateParentIds(
                    providerName = provider.name,
                    data = uiState.value.response,
                    fallbackUrl = url,
                )
            }.collectLatest { parentIds ->
                val readSeq = watchHistorySyncGate.snapshotSeqBeforeRead() ?: return@collectLatest
                val allRows = parentIds.flatMap { pid -> getWatchHistory.awaitByParent(pid) }
                val historyMap = DetailsWatchCoordinator.mergeWatchHistoryRows(allRows)

                val latestHistory = historyMap.values.maxByOrNull { it.updateTime }
                val resp = uiState.value.response
                val autoTarget = if (resp != null) {
                    DetailsWatchCoordinator.determineAutoPlayTarget(provider, resp, historyMap)
                } else {
                    null
                }
                val targetSeason = autoTarget?.season ?: latestHistory?.season

                val applied = watchHistorySyncGate.applyIfClean(readSeq) {
                    if (uiState.value.watchHistory == historyMap) return@applyIfClean
                    updateState {
                        val resolvedSeason = if (!hasUserSelectedSeason && targetSeason != null && targetSeason > 0) {
                            targetSeason
                        } else {
                            selectedSeason ?: targetSeason
                        }
                        copy(
                            watchHistory = historyMap,
                            selectedSeason = resolvedSeason,
                        )
                    }
                }
                if (applied) {
                    val effectiveSeason = uiState.value.selectedSeason
                    if (effectiveSeason != null && effectiveSeason > 0) {
                        loadSeasonCredits(effectiveSeason)
                    }
                }
            }
        }
        viewModelScope.launch {
            getBookmarks.subscribeAll().collect { bookmarks ->
                updateState { copy(bookmarks = bookmarks) }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            combine(
                DesktopDataStore.episodeRatingUpdates,
                uiState.map { Pair(it.response?.url, it.response?.apiName) }.distinctUntilChanged(),
                episodeRatingSyncGate.refreshTrigger.onStart { emit(Unit) },
            ) { _, _, _ ->
                DetailsWatchCoordinator.resolveCandidateShowKeys(
                    providerName = provider.name,
                    data = uiState.value.response,
                    fallbackUrl = url,
                )
            }.collectLatest { showKeys ->
                val readSeq = episodeRatingSyncGate.snapshotSeqBeforeRead() ?: return@collectLatest
                val ratings = DesktopDataStore.getEpisodeRatingsForShowKeys(showKeys)
                episodeRatingSyncGate.applyIfClean(readSeq) {
                    if (uiState.value.episodeUserRatings != ratings) {
                        updateState { copy(episodeUserRatings = ratings) }
                    }
                }
            }
        }
        viewModelScope.launch {
            trackingRepository.accounts.drop(1).collect { trackerCoordinator.refreshAll() }
        }
        viewModelScope.launch {
            trackingRepository.bindingsVersion.drop(1).collect { trackerCoordinator.refreshAll() }
        }
        viewModelScope.launch {
            trackingRepository.settingsVersion.drop(1).collect { trackerCoordinator.refreshAll() }
        }
        viewModelScope.launch {
            trackingRepository.auditVersion.drop(1).collect { version ->
                if (version > 0L) {
                    trackerCoordinator.refreshAll(forceRemoteFetch = true)
                }
            }
        }
    }

    override fun handleEvent(event: DetailsUiEvent) {
        when (event) {
            is DetailsUiEvent.OnLoad -> load()
            is DetailsUiEvent.OnRetry -> retry()
            is DetailsUiEvent.OnOpenLinksPanel -> openLinksPanel(event.data)
            is DetailsUiEvent.OnCloseLinksPanel -> closeLinksPanel()
            is DetailsUiEvent.OnRequestAutoPlay -> handleAutoPlay()
            is DetailsUiEvent.OnMarkAutoPlayHandled -> updateState { copy(hasAutoPlayed = true) }
            is DetailsUiEvent.OnPlayEpisode -> handlePlayEpisode(event.ep)
            is DetailsUiEvent.OnDownloadEpisode -> handleDownloadEpisode(event.ep)
            is DetailsUiEvent.OnToggleEpisodeWatched -> handleToggleEpisodeWatched(event.ep, event.isWatched)
            is DetailsUiEvent.OnRemoveEpisodeWatched -> handleRemoveEpisodeWatched(event.ep)
            is DetailsUiEvent.OnSetEpisodeUserRating -> handleSetEpisodeUserRating(event.ep, event.rating100)
            is DetailsUiEvent.OnToggleSeasonWatched -> handleToggleSeasonWatched(event.episodes, event.isWatched)
            is DetailsUiEvent.OnToggleEpisodesStackedView -> handleToggleEpisodesStackedView(event.isStacked)
            is DetailsUiEvent.OnSetEpisodeViewMode -> handleSetEpisodeViewMode(event.viewMode)
            is DetailsUiEvent.OnRefresh -> refresh()
            is DetailsUiEvent.OnAddBookmark -> {
                viewModelScope.launch(Dispatchers.IO) {
                    bookmarksRepository.addBookmark(event.bookmark)
                }
            }
            is DetailsUiEvent.OnRemoveBookmark -> {
                viewModelScope.launch(Dispatchers.IO) {
                    bookmarksRepository.removeBookmark(event.id)
                }
            }
            is DetailsUiEvent.OnSelectSeason -> selectSeason(event.season)
            is DetailsUiEvent.OnShowPlaybackError -> updateState { copy(playbackError = event.message) }
            is DetailsUiEvent.OnDismissPlaybackError -> updateState { copy(playbackError = null) }
            is DetailsUiEvent.OnSelectTrailer -> updateState { copy(activeTrailer = event.trailer) }
            is DetailsUiEvent.OnSetPendingExternalUrl -> updateState { copy(pendingExternalUrl = event.url) }
            is DetailsUiEvent.OnTogglePinRightColumn -> handleTogglePinRightColumn()
            is DetailsUiEvent.OnOpenTrackerDrawer -> trackerCoordinator.openDrawer(event.providerId)
            is DetailsUiEvent.OnDismissTrackerDrawer -> trackerCoordinator.dismissDrawer()
            is DetailsUiEvent.OnSelectTrackerTab -> trackerCoordinator.selectTab(event.providerId)
            is DetailsUiEvent.OnRefreshTrackerState -> trackerCoordinator.refreshAll(forceRemoteFetch = true, targetProviderId = event.providerId)
            is DetailsUiEvent.OnTrackerSearchQueryChange -> trackerCoordinator.updateSearchQuery(event.providerId, event.query)
            is DetailsUiEvent.OnSearchTrackerCandidates -> trackerCoordinator.searchCandidates(event.providerId)
            is DetailsUiEvent.OnPinTrackerCandidate -> trackerCoordinator.pinCandidate(event.providerId, event.candidate)
            is DetailsUiEvent.OnSetTrackerOffset -> trackerCoordinator.updateOffset(event.providerId, event.offset)
            is DetailsUiEvent.OnSetTrackerRemoteStatus -> trackerCoordinator.updateRemoteStatus(event.providerId, event.status)
            is DetailsUiEvent.OnSetTrackerRemoteProgress -> trackerCoordinator.updateRemoteProgress(event.providerId, event.progress)
            is DetailsUiEvent.OnSetTrackerScore -> trackerCoordinator.updateScore(event.providerId, event.score100)
            is DetailsUiEvent.OnToggleTrackerFavorite -> trackerCoordinator.toggleFavorite(event.providerId)
            is DetailsUiEvent.OnToggleTrackerSearch -> trackerCoordinator.toggleSearch(event.providerId)
            is DetailsUiEvent.OnPushTrackerRemoteUpdate -> trackerCoordinator.pushRemoteUpdate(event.providerId)
            is DetailsUiEvent.OnRemoveFromTracker -> trackerCoordinator.removeEntry(event.providerId)
            is DetailsUiEvent.OnSyncEpisodeToTracker -> trackerCoordinator.syncEpisode(event.providerId, event.ep)
            is DetailsUiEvent.OnSyncReleasedEpisodesToTracker -> trackerCoordinator.syncReleasedEpisodes(event.providerId, event.episodes)
            is DetailsUiEvent.OnBlockTrackerShow -> trackerCoordinator.blockShow(event.providerId)
            is DetailsUiEvent.OnUnbindTrackerSeason -> trackerCoordinator.unbindSeason(event.providerId)
            is DetailsUiEvent.OnSetTrackerAutoSync -> trackerCoordinator.setAutoSync(event.providerId, event.enabled)
            is DetailsUiEvent.OnSetTrackerBindPolicy -> trackerCoordinator.setBindPolicy(event.providerId, event.policy)
        }
    }

    private fun load() {
        if (uiState.value.isInitialized) return
        updateState { copy(isInitialized = true) }
        loadDetails()
    }

    private data class StagedEnrichmentBuffer(
        val response: LoadResponse? = null,
        val logoUrl: String? = null,
        val backdropUrl: String? = null,
        val screenshots: List<String>? = null,
        val actors: List<ActorData>? = null,
        val trailers: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.TrailerData>? = null,
        val reviews: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.ReviewData>? = null,
        val thumbnailBumps: Int = 0,
        val episodeRatingSources: Map<Pair<Int, Int>, RatingSource> = emptyMap(),
        val imdbRating: Double? = null,
        val tmdbRating: Double? = null,
        val aniListRating: Double? = null,
        val tmdbId: Int? = null,
        val imdbId: String? = null,
        val aniListId: Int? = null,
        val malId: Int? = null,
        val tagline: String? = null,
        val status: String? = null,
        val studios: List<String> = emptyList(),
        val productionCompanies: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.ProductionCompany>? = null,
        val networkCompanies: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.ProductionCompany>? = null,
        val collectionName: String? = null,
        val collectionBackdrop: String? = null,
        val seasonsCount: Int? = null,
        val episodesCount: Int? = null,
        val seasonsMetadata: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.SeasonMetadata>? = null,
        val originalLanguage: String? = null,
        val releaseDate: String? = null,
        val country: String? = null,
        val collectionItems: List<SearchResponse> = emptyList(),
        val budget: Long? = null,
        val revenue: Long? = null,
        val networks: List<String>? = null,
        val year: Int? = null,
        val duration: Int? = null,
        val tags: List<String>? = null,
        val metadataActors: List<ActorData>? = null,
    )

    private fun mergeCompanyLists(
        existing: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.ProductionCompany>,
        incoming: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.ProductionCompany>?,
    ): List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.ProductionCompany> {
        if (incoming == null) return existing
        val merged = existing.toMutableList()
        incoming.forEach { candidate ->
            val idx = merged.indexOfFirst { it.name.trim().equals(candidate.name.trim(), ignoreCase = true) }
            if (idx >= 0) {
                if (merged[idx].logoUrl.isNullOrBlank() && !candidate.logoUrl.isNullOrBlank()) {
                    merged[idx] = candidate
                }
            } else {
                merged.add(candidate)
            }
        }
        return merged
    }

    private fun foldEnrichmentUpdate(buf: StagedEnrichmentBuffer, update: EnrichmentUpdate): StagedEnrichmentBuffer {
        return when (update) {
            is EnrichmentUpdate.RawData -> {
                val rawTmdbId = update.response.syncData["tmdb"]?.toIntOrNull()
                val rawSources = EpisodeRatingCoordinator.snapshotFor(update.response)
                buf.copy(
                    response = update.response,
                    tmdbId = buf.tmdbId ?: rawTmdbId,
                    episodeRatingSources = mergeEpisodeRatingSources(buf.episodeRatingSources, rawSources),
                )
            }
            is EnrichmentUpdate.LogoLoaded -> buf.copy(logoUrl = update.url)
            is EnrichmentUpdate.BackdropLoaded -> buf.copy(backdropUrl = update.url)
            is EnrichmentUpdate.ScreenshotsLoaded -> buf.copy(screenshots = update.urls)
            is EnrichmentUpdate.ExtractedColor -> buf
            is EnrichmentUpdate.ActorsLoaded -> {
                val currentHasDualCast = buf.actors?.any { it.voiceActor != null } == true
                val updateHasDualCast = update.actors.any { it.voiceActor != null }
                val resolvedActors = if (currentHasDualCast && !updateHasDualCast) buf.actors else update.actors
                buf.copy(actors = resolvedActors)
            }
            is EnrichmentUpdate.TrailersLoaded -> buf.copy(trailers = update.trailers)
            is EnrichmentUpdate.ReviewsLoaded -> buf.copy(reviews = update.reviews)
            is EnrichmentUpdate.EpisodeThumbnailsEnriched -> buf.copy(thumbnailBumps = buf.thumbnailBumps + 1)
            is EnrichmentUpdate.EpisodeRatingSourcesLoaded -> {
                if (update.sources.isEmpty()) {
                    buf
                } else {
                    buf.copy(
                        episodeRatingSources = mergeEpisodeRatingSources(buf.episodeRatingSources, update.sources),
                        thumbnailBumps = buf.thumbnailBumps + 1,
                    )
                }
            }
            is EnrichmentUpdate.RatingsLoaded -> buf.copy(
                imdbRating = update.imdb?.takeIf { it > 0.0 } ?: buf.imdbRating,
                tmdbRating = update.tmdb?.takeIf { it > 0.0 } ?: buf.tmdbRating,
                aniListRating = update.anilist?.takeIf { it > 0.0 } ?: buf.aniListRating,
            )
            is EnrichmentUpdate.IdentityResolved -> buf.copy(
                tmdbId = update.tmdbId ?: buf.tmdbId,
                imdbId = update.imdbId ?: buf.imdbId,
                aniListId = update.anilistId ?: buf.aniListId,
                malId = update.malId ?: buf.malId,
            )
            is EnrichmentUpdate.MetadataLoaded -> buf.copy(
                tagline = update.tagline ?: buf.tagline,
                status = update.status ?: buf.status,
                studios = if (update.studios.isNotEmpty()) update.studios else buf.studios,
                productionCompanies = update.productionCompanies ?: buf.productionCompanies,
                networkCompanies = update.networkCompanies ?: buf.networkCompanies,
                collectionName = update.collName ?: buf.collectionName,
                collectionBackdrop = update.collBg ?: buf.collectionBackdrop,
                seasonsCount = update.seasons ?: buf.seasonsCount,
                episodesCount = update.episodes ?: buf.episodesCount,
                seasonsMetadata = if (!update.seasonsMetadata.isNullOrEmpty()) update.seasonsMetadata else buf.seasonsMetadata,
                originalLanguage = update.lang ?: buf.originalLanguage,
                releaseDate = update.relDate ?: buf.releaseDate,
                country = update.country ?: buf.country,
                collectionItems = if (update.collItems.isNotEmpty()) update.collItems else buf.collectionItems,
                budget = update.budget ?: buf.budget,
                revenue = update.revenue ?: buf.revenue,
                networks = if (!update.networks.isNullOrEmpty()) update.networks else buf.networks,
                year = update.year ?: buf.year,
                duration = update.duration ?: buf.duration,
                tags = update.tags ?: buf.tags,
                metadataActors = if (buf.metadataActors?.any { it.voiceActor != null } == true && update.actors?.none { it.voiceActor != null } == true) {
                    buf.metadataActors
                } else {
                    update.actors ?: buf.metadataActors
                },
            )
            is EnrichmentUpdate.FullyEnriched, is EnrichmentUpdate.Error -> buf
        }
    }

    private fun loadDetails() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch(Dispatchers.IO) {
            updateState { copy(fetchFailed = false, isLoading = response == null, error = null) }

            if (uiState.value.response == null && uiState.value.fakeData == null) {
                val fake = provider.newMovieLoadResponse(
                    name = preloadedName ?: "",
                    url = url,
                    type = TvType.Movie,
                    dataUrl = url,
                ) {
                    this.posterUrl = preloadedPoster
                    this.backgroundPosterUrl = preloadedBg
                }
                updateState { copy(fakeData = fake) }
            }

            val bufferLock = kotlinx.coroutines.sync.Mutex()
            var buffer = StagedEnrichmentBuffer()
            var hasRevealed = uiState.value.response != null && !uiState.value.isLoading
            var deadlineJob: Job? = null

            fun flushLocked(isComplete: Boolean) {
                val snap = buffer
                val existingResp = uiState.value.response
                val effectiveResp = snap.response ?: existingResp
                if (effectiveResp == null && !hasRevealed) return

                var resolvedSeasonToFetch: Int? = null
                updateState {
                    val liveResp = snap.response ?: response
                    val isSeries = liveResp?.let { !it.isMovieResponse() } ?: false
                    val availableSeasons = when (liveResp) {
                        is TvSeriesLoadResponse -> liveResp.episodes.mapNotNull { it.season }.distinct().sorted()
                        is AnimeLoadResponse -> liveResp.episodes.values.flatten().mapNotNull { it.season }.distinct().sorted()
                        else -> emptyList()
                    }.filter { it > 0 }
                    val firstAvailableSeason = availableSeasons.firstOrNull() ?: 1

                    val resolvedSeason = if (isSeries) {
                        if (hasUserSelectedSeason && selectedSeason != null && selectedSeason in availableSeasons) {
                            selectedSeason
                        } else {
                            val autoTarget = DetailsWatchCoordinator.determineAutoPlayTarget(provider, liveResp, watchHistory)
                            val latestHistorySeason = autoTarget?.season ?: watchHistory.values.maxByOrNull { it.updateTime }?.season
                            initialSeason?.takeIf { it in availableSeasons }
                                ?: latestHistorySeason?.takeIf { it in availableSeasons }
                                ?: selectedSeason?.takeIf { it in availableSeasons }
                                ?: firstAvailableSeason
                        }
                    } else {
                        null
                    }
                    resolvedSeasonToFetch = resolvedSeason

                    val mergedProd = mergeCompanyLists(enrichedProductionCompanies, snap.productionCompanies)
                    val mergedNet = mergeCompanyLists(enrichedNetworksList, snap.networkCompanies)

                    val liveHasDualCast = enrichedActors?.any { it.voiceActor != null } == true
                    val candidateActors = snap.actors ?: snap.metadataActors
                    val resolvedActors = if (candidateActors == null) {
                        enrichedActors
                    } else if (liveHasDualCast && candidateActors.none { it.voiceActor != null }) {
                        enrichedActors
                    } else {
                        candidateActors
                    }

                    val resolvedTmdbId = snap.tmdbId ?: tmdbId ?: liveResp?.syncData?.get("tmdb")?.toIntOrNull()
                    copy(
                        response = liveResp,
                        resolvedTvType = liveResp?.type ?: resolvedTvType,
                        isLoading = false,
                        fakeData = if (liveResp != null) null else fakeData,
                        isEnriching = !isComplete,
                        enrichmentPhase = if (isComplete) {
                            com.lagradost.cloudstream3.desktop.ui.screens.details.contract.EnrichmentPhase.Complete
                        } else {
                            com.lagradost.cloudstream3.desktop.ui.screens.details.contract.EnrichmentPhase.InProgress
                        },
                        enrichedLogoUrl = snap.logoUrl ?: enrichedLogoUrl ?: liveResp?.logoUrl,
                        enrichedBackdropUrl = snap.backdropUrl ?: enrichedBackdropUrl ?: liveResp?.backgroundPosterUrl,
                        screenshots = snap.screenshots ?: screenshots,
                        enrichedActors = resolvedActors,
                        enrichedTrailers = snap.trailers ?: enrichedTrailers,
                        enrichedTrailerUrl = snap.trailers?.firstOrNull()?.url ?: enrichedTrailerUrl,
                        enrichedReviews = snap.reviews ?: enrichedReviews,
                        episodeThumbnailVersion = episodeThumbnailVersion + snap.thumbnailBumps,
                        episodeRatingSources = if (snap.episodeRatingSources.isNotEmpty()) {
                            mergeEpisodeRatingSources(episodeRatingSources, snap.episodeRatingSources)
                        } else {
                            episodeRatingSources
                        },
                        enrichedImdbRating = snap.imdbRating ?: enrichedImdbRating,
                        enrichedTmdbRating = snap.tmdbRating ?: enrichedTmdbRating,
                        enrichedAniListRating = snap.aniListRating ?: enrichedAniListRating,
                        tmdbId = resolvedTmdbId,
                        imdbId = snap.imdbId ?: imdbId,
                        anilistId = snap.aniListId ?: anilistId,
                        malId = snap.malId ?: malId,
                        enrichedTagline = snap.tagline ?: enrichedTagline,
                        enrichedStatus = snap.status ?: enrichedStatus,
                        enrichedStudios = if (snap.studios.isNotEmpty()) snap.studios else enrichedStudios,
                        enrichedProductionCompanies = mergedProd,
                        enrichedNetworksList = mergedNet,
                        enrichedCollectionName = snap.collectionName ?: enrichedCollectionName,
                        enrichedCollectionBackdrop = snap.collectionBackdrop ?: enrichedCollectionBackdrop,
                        enrichedSeasonsCount = snap.seasonsCount ?: enrichedSeasonsCount,
                        enrichedEpisodesCount = snap.episodesCount ?: enrichedEpisodesCount,
                        enrichedSeasonsMetadata = snap.seasonsMetadata ?: enrichedSeasonsMetadata,
                        enrichedOriginalLanguage = snap.originalLanguage ?: enrichedOriginalLanguage,
                        enrichedReleaseDate = snap.releaseDate ?: enrichedReleaseDate,
                        enrichedCountry = snap.country ?: enrichedCountry,
                        enrichedCollectionItems = if (snap.collectionItems.isNotEmpty()) snap.collectionItems else enrichedCollectionItems,
                        enrichedBudget = snap.budget ?: enrichedBudget,
                        enrichedRevenue = snap.revenue ?: enrichedRevenue,
                        enrichedNetworks = snap.networks ?: enrichedNetworks,
                        enrichedYear = snap.year ?: enrichedYear,
                        enrichedDuration = snap.duration ?: enrichedDuration,
                        enrichedTags = snap.tags ?: enrichedTags,
                        selectedSeason = resolvedSeason,
                    )
                }
                hasRevealed = true
                buffer = StagedEnrichmentBuffer()
                cacheEnrichedState(uiState.value)

                val targetSeason = resolvedSeasonToFetch
                if (targetSeason != null && targetSeason > 0) {
                    loadSeasonCredits(targetSeason)
                    if (isComplete) {
                        loadMissingSeasonEpisodes(targetSeason)
                    }
                }
                trackerCoordinator.refreshAll()
            }

            try {
                enrichmentFlowProvider(
                    provider,
                    url,
                    preloadedName,
                    preloadedPoster,
                    preloadedBg,
                    uiState.value.canonicalSeed ?: canonicalSeed,
                ).collect { update ->
                    when (update) {
                        is EnrichmentUpdate.RawData -> {
                            bufferLock.withLock {
                                buffer = foldEnrichmentUpdate(buffer, update)
                                if (!hasRevealed && deadlineJob == null && stabilizationTimeoutMs > 0L) {
                                    val streamScope = this@launch
                                    deadlineJob = streamScope.launch {
                                        kotlinx.coroutines.delay(stabilizationTimeoutMs)
                                        bufferLock.withLock {
                                            if (!hasRevealed) {
                                                flushLocked(isComplete = false)
                                            }
                                        }
                                    }
                                } else if (!hasRevealed && stabilizationTimeoutMs <= 0L) {
                                    flushLocked(isComplete = false)
                                }
                            }
                        }
                        is EnrichmentUpdate.FullyEnriched -> {
                            deadlineJob?.cancel()
                            bufferLock.withLock {
                                flushLocked(isComplete = true)
                            }
                        }
                        is EnrichmentUpdate.Error -> {
                            deadlineJob?.cancel()
                            AppLogger.e("DetailsViewModel", "Error loading details: ${update.message}")
                            updateState {
                                copy(
                                    fetchFailed = true,
                                    isLoading = false,
                                    isEnriching = false,
                                    error = update.message,
                                )
                            }
                        }
                        else -> {
                            bufferLock.withLock {
                                buffer = foldEnrichmentUpdate(buffer, update)
                            }
                        }
                    }
                }
            } finally {
                deadlineJob?.cancel()
            }
        }
    }

    private fun selectSeason(season: Int?) {
        updateState { copy(selectedSeason = season, hasUserSelectedSeason = true) }
        if (season != null && season > 0) {
            loadSeasonCredits(season)
            loadMissingSeasonEpisodes(season)
        }
        trackerCoordinator.refreshAll()
    }

    private fun loadMissingSeasonEpisodes(season: Int) {
        if (season <= 0) return
        val state = uiState.value
        val loaded = state.response ?: return
        if (loaded.isAnimeMedia()) return

        val tmdbId = state.tmdbId ?: loaded.syncData["tmdb"]?.toIntOrNull()
        val imdbId = state.imdbId ?: loaded.syncData["imdb"]?.takeIf { it.startsWith("tt") && it != "tt0000000" }
        if (tmdbId == null && imdbId == null) return

        val seasonEps = when (loaded) {
            is TvSeriesLoadResponse -> loaded.episodes.filter { (it.season ?: 1) == season }
            else -> emptyList()
        }
        if (seasonEps.isEmpty()) return

        val needsSeasonEnrichment = seasonEps.any { ep ->
            val epNum = ep.episode?.takeIf { it > 0 }
            val epScore = ep.score?.toDouble(10) ?: 0.0
            ep.posterUrl.isNullOrBlank() ||
                epScore <= 0.0 ||
                (epNum != null && (season to epNum) !in state.episodeRatingSources) ||
                (imdbId != null && MetadataConfig.imdbEnabled.value && epNum != null && state.episodeRatingSources[season to epNum] != RatingSource.IMDB)
        }
        if (!needsSeasonEnrichment) return
        if (!fetchedEpisodeSeasons.add(season)) return

        val existingSourcesSnapshot = state.episodeRatingSources
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val tmdbSources = if (tmdbId != null && MetadataConfig.tmdbEnabled.value) {
                    TmdbEnrichmentService.enrichSeason(
                        loaded = loaded,
                        tmdbId = tmdbId,
                        seasonNumber = season,
                        existingUiSources = existingSourcesSnapshot,
                    )
                } else {
                    emptyMap()
                }
                val afterTmdbSnapshot = mergeEpisodeRatingSources(existingSourcesSnapshot, tmdbSources)
                val imdbSources = if (imdbId != null && MetadataConfig.imdbEnabled.value) {
                    ImdbMetadataProvider.enrichSeason(
                        loaded = loaded,
                        imdbId = imdbId,
                        seasonNumber = season,
                        existingUiSources = afterTmdbSnapshot,
                    )
                } else {
                    emptyMap()
                }
                val mergedIncoming = mergeEpisodeRatingSources(tmdbSources, imdbSources)
                if (mergedIncoming.isNotEmpty() || seasonEps.any { !it.posterUrl.isNullOrBlank() || (it.score?.toDouble(10) ?: 0.0) > 0.0 }) {
                    updateState {
                        copy(
                            episodeRatingSources = mergeEpisodeRatingSources(episodeRatingSources, mergedIncoming),
                            episodeThumbnailVersion = episodeThumbnailVersion + 1,
                        )
                    }
                    cacheEnrichedState(uiState.value)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                fetchedEpisodeSeasons.remove(season)
                throw e
            }
        }
    }

    private fun loadSeasonCredits(season: Int) {
        val state = uiState.value
        if (season <= 0) return
        if (state.response?.isAnimeMedia() == true) return
        if (state.seasonCredits.containsKey(season)) return
        val tmdbId = state.tmdbId ?: state.response?.syncData?.get("tmdb")?.toIntOrNull() ?: return

        viewModelScope.launch(Dispatchers.IO) {
            val credits = TmdbEnrichmentService.fetchSeasonCredits(tmdbId, season)
            if (credits.isNotEmpty()) {
                updateState {
                    copy(
                        seasonCredits = seasonCredits + (season to credits),
                    )
                }
            }
        }
    }

    private fun handleAutoPlay() {
        if (uiState.value.hasAutoPlayed) return
        updateState { copy(hasAutoPlayed = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val resp = uiState.value.response ?: return@launch
            val targetEp = DetailsWatchCoordinator.determineAutoPlayTarget(
                provider = provider,
                resp = resp,
                watchHistory = uiState.value.watchHistory,
                targetEpisodeId = targetEpisodeId,
            )
            if (targetEp != null) {
                val tSeason = targetEp.season
                if (tSeason != null && tSeason > 0) {
                    updateState { copy(selectedSeason = tSeason) }
                }
                val patchedData = DetailsWatchCoordinator.patchEpisodeData(targetEp, resp)
                val history = DetailsWatchCoordinator.buildWatchHistory(provider.name, targetEp, resp)
                handlePlayRequest(Triple(provider, patchedData, history))
            }
        }
    }

    private fun handlePlayEpisode(ep: Episode) {
        viewModelScope.launch(Dispatchers.IO) {
            val data = uiState.value.response ?: return@launch
            val epSeason = ep.season
            if (epSeason != null && epSeason > 0) {
                updateState { copy(selectedSeason = epSeason, hasUserSelectedSeason = true) }
            }
            val patchedData = DetailsWatchCoordinator.patchEpisodeData(ep, data)
            val history = DetailsWatchCoordinator.buildWatchHistory(provider.name, ep, data)
            handlePlayRequest(Triple(provider, patchedData, history))
        }
    }

    private fun handleDownloadEpisode(ep: Episode) {
        val data = uiState.value.response ?: return
        val patchedData = DetailsWatchCoordinator.patchEpisodeData(ep, data)
        val history = DetailsWatchCoordinator.buildWatchHistory(provider.name, ep, data)
        openLinksPanel(Triple(provider, patchedData, history))
    }

    private fun handleSetEpisodeUserRating(ep: Episode, rating100: Int?) {
        val epNum = ep.episode ?: return
        if (epNum <= 0) return
        val seasonNum = (ep.season ?: 1).coerceAtLeast(1)
        val epKey = seasonNum to epNum
        val validScore = com.lagradost.common.storage.DesktopEpisodeRatingStore.normalizeRating100(rating100)
        val data = uiState.value.response

        episodeRatingSyncGate.mutateOptimistically {
            updateState {
                val next = if (validScore == null) {
                    episodeUserRatings - epKey
                } else {
                    episodeUserRatings + (epKey to validScore)
                }
                copy(episodeUserRatings = next)
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val canonicalKey = DetailsWatchCoordinator.resolveCanonicalShowKey(provider.name, data, url)
                val candidateKeys = DetailsWatchCoordinator.resolveCandidateShowKeys(provider.name, data, url)
                DesktopDataStore.setEpisodeRating(
                    showKey = canonicalKey,
                    season = seasonNum,
                    episode = epNum,
                    rating100 = validScore,
                    candidateAliasKeys = candidateKeys,
                )
            } finally {
                episodeRatingSyncGate.finishMutationWrite()
            }
        }
    }

    private fun handleRemoveEpisodeWatched(ep: com.lagradost.cloudstream3.Episode) {
        val data = uiState.value.response ?: return

        val matchingHistories = uiState.value.watchHistory.values.filter { ep.matchesHistory(it) || it.episodeId == ep.data }
        val candidateIds = (matchingHistories.mapNotNull { it.episodeId } + listOf(ep.data, DetailsWatchCoordinator.patchEpisodeData(ep, data))).distinct()

        // Optimistic in-memory update for instant UI feedback
        watchHistorySyncGate.mutateOptimistically {
            val updatedMap = uiState.value.watchHistory.toMutableMap()
            updatedMap.entries.removeAll { it.key == ep.data || ep.matchesHistory(it.value) }
            updateState { copy(watchHistory = updatedMap) }
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                DetailsWatchCoordinator.removeEpisodeWatched(
                    providerName = provider.name,
                    currentDataUrl = data.url,
                    fallbackUrl = url,
                    epData = ep.data,
                    removeWatchHistory = removeWatchHistory,
                    season = ep.season,
                    episode = ep.episode,
                    extraEpisodeIds = candidateIds,
                    data = data,
                )
            } finally {
                watchHistorySyncGate.finishMutationWrite()
            }
        }
    }

    private fun handleToggleEpisodeWatched(ep: Episode, isWatched: Boolean) {
        val data = uiState.value.response ?: return
        if (isWatched) {
            val localStatus = parseEpisodeReleaseStatus(ep, provider.name)
            val hasCachedLinks = com.lagradost.cloudstream3.desktop.ui.screens.player.LinkCache.get(ep.data) != null
            val allowedByTrackers = trackerCoordinator.isEpisodeReleasedForAllTrackers(ep, hasCachedLinks)
            if ((!hasCachedLinks && (localStatus.isUnreleased || localStatus.isMissingFromProvider)) || !allowedByTrackers) {
                sendEffect(DetailsUiEffect.ShowToast("Cannot mark unreleased episode as watched yet."))
                return
            }
        }

        // Optimistic in-memory update for instant UI feedback
        if (isWatched) {
            watchHistorySyncGate.mutateOptimistically {
                val updatedMap = uiState.value.watchHistory.toMutableMap()
                val effectiveApiName = DetailsWatchCoordinator.resolveEffectiveApiName(provider.name, data, url)
                val currentParentId = DesktopDataStore.watchHistoryId(effectiveApiName, data.url)
                val saved = updatedMap[ep.data] ?: updatedMap.values.find { ep.matchesHistory(it) }
                val dur = if (saved != null && saved.duration > 0L) saved.duration else 60L
                val isMovie = data.isMovieResponse(uiState.value.resolvedTvType)
                val newHist = WatchHistory(
                    parentId = currentParentId,
                    showName = data.name,
                    showUrl = data.url,
                    apiName = effectiveApiName,
                    posterUrl = data.posterUrl,
                    episodeThumbnailUrl = ep.posterUrl,
                    screenshotUrl = saved?.screenshotUrl,
                    episode = if (isMovie) null else ep.episode,
                    season = if (isMovie) null else ep.season,
                    episodeId = ep.data,
                    position = dur,
                    duration = dur,
                    updateTime = System.currentTimeMillis(),
                    episodeName = if (isMovie) null else ep.name,
                    episodeDescription = ep.description ?: data.plot,
                )
                updatedMap[ep.data] = newHist
                updateState { copy(watchHistory = updatedMap) }
            }

            viewModelScope.launch(Dispatchers.IO) {
                try {
                    DetailsWatchCoordinator.toggleEpisodeWatched(
                        providerName = provider.name,
                        data = data,
                        fallbackUrl = url,
                        ep = ep,
                        isWatched = true,
                    )
                } finally {
                    watchHistorySyncGate.finishMutationWrite()
                }
            }
            enqueueAutoTrackersForEpisode(data, ep)
        } else {
            val matchingHistories = uiState.value.watchHistory.values.filter { ep.matchesHistory(it) || it.episodeId == ep.data }
            val candidateIds = (matchingHistories.mapNotNull { it.episodeId } + listOf(ep.data, DetailsWatchCoordinator.patchEpisodeData(ep, data))).distinct()
            watchHistorySyncGate.mutateOptimistically {
                val updatedMap = uiState.value.watchHistory.toMutableMap()
                updatedMap.entries.removeAll { it.key == ep.data || ep.matchesHistory(it.value) }
                updateState { copy(watchHistory = updatedMap) }
            }

            viewModelScope.launch(Dispatchers.IO) {
                try {
                    DetailsWatchCoordinator.toggleEpisodeWatched(
                        providerName = provider.name,
                        data = data,
                        fallbackUrl = url,
                        ep = ep,
                        isWatched = false,
                        extraEpisodeIds = candidateIds,
                    )
                } finally {
                    watchHistorySyncGate.finishMutationWrite()
                }
            }
        }
    }

    private fun handleToggleSeasonWatched(episodes: List<Episode>, isWatched: Boolean) {
        val data = uiState.value.response ?: return
        val seasonNum = (episodes.firstOrNull()?.season ?: uiState.value.selectedSeason ?: 1).coerceAtLeast(1)
        val ceiling = uiState.value.trackers.strictLocalReleaseCeilingFor(seasonNum)
        val targetEpisodes = if (isWatched) {
            val released = EpisodeSectionState.filterReleasedEpisodes(
                episodes = episodes,
                providerName = provider.name,
                aniListCeilingEpisode = ceiling,
                episodeOffset = 0,
            )
            if (released.isEmpty()) {
                sendEffect(DetailsUiEffect.ShowToast("No released episodes in this season to mark watched yet."))
                return
            }
            if (released.size < episodes.size) {
                sendEffect(
                    DetailsUiEffect.ShowToast(
                        "Marked ${released.size} released episode${if (released.size == 1) "" else "s"} watched (skipped ${episodes.size - released.size} unreleased).",
                    ),
                )
            }
            released
        } else {
            episodes
        }

        // Optimistic in-memory update for instant UI feedback
        lateinit var optimisticMap: Map<String, WatchHistory>
        watchHistorySyncGate.mutateOptimistically {
            val updatedMap = uiState.value.watchHistory.toMutableMap()
            if (isWatched) {
                val effectiveApiName = DetailsWatchCoordinator.resolveEffectiveApiName(provider.name, data, url)
                val currentParentId = DesktopDataStore.watchHistoryId(effectiveApiName, data.url)
                val isMovie = data.isMovieResponse(uiState.value.resolvedTvType)
                targetEpisodes.forEach { ep ->
                    val saved = updatedMap[ep.data] ?: updatedMap.values.find { ep.matchesHistory(it) }
                    val dur = if (saved != null && saved.duration > 0L) saved.duration else 60L
                    updatedMap[ep.data] = WatchHistory(
                        parentId = currentParentId,
                        showName = data.name,
                        showUrl = data.url,
                        apiName = effectiveApiName,
                        posterUrl = data.posterUrl,
                        episodeThumbnailUrl = ep.posterUrl,
                        screenshotUrl = saved?.screenshotUrl,
                        episode = if (isMovie) null else ep.episode,
                        season = if (isMovie) null else ep.season,
                        episodeId = ep.data,
                        position = dur,
                        duration = dur,
                        updateTime = System.currentTimeMillis(),
                        episodeName = if (isMovie) null else ep.name,
                        episodeDescription = ep.description ?: data.plot,
                    )
                }
            } else {
                targetEpisodes.forEach { ep ->
                    updatedMap.entries.removeAll { it.key == ep.data || ep.matchesHistory(it.value) }
                }
            }
            optimisticMap = updatedMap
            updateState { copy(watchHistory = updatedMap) }
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val newBackup = DetailsWatchCoordinator.toggleSeasonWatched(
                    providerName = provider.name,
                    data = data,
                    fallbackUrl = url,
                    episodes = targetEpisodes,
                    isWatched = isWatched,
                    currentWatchHistory = optimisticMap,
                    backupSeasonHistory = uiState.value.backupSeasonHistory,
                )
                updateState { copy(backupSeasonHistory = newBackup) }
            } finally {
                watchHistorySyncGate.finishMutationWrite()
            }
        }
        if (isWatched) {
            val highestEp = targetEpisodes.maxByOrNull { it.episode ?: 0 } ?: targetEpisodes.lastOrNull()
            if (highestEp != null) {
                enqueueAutoTrackersForEpisode(data, highestEp)
            }
        }
    }

    private fun enqueueAutoTrackersForEpisode(
        data: LoadResponse,
        ep: Episode,
    ) {
        val engine = trackerSyncEngine ?: return
        val stateSnapshot = uiState.value
        val isMovieType = data is MovieLoadResponse || data.type in setOf(TvType.Movie, TvType.AnimeMovie)
        val epNum = ep.episode ?: if (isMovieType) 1 else return
        if (epNum <= 0) return

        val seasonNum = (ep.season ?: stateSnapshot.selectedSeason ?: 1).coerceAtLeast(1)
        val hasMultiSeasons = (stateSnapshot.enrichedSeasonsCount ?: 0) > 1 ||
            stateSnapshot.enrichedSeasonsMetadata.size > 1 ||
            data.hasDistinctMultipleSeasons()
        val effectiveUrl = data.url.takeIf { it.isNotBlank() } ?: url
        val effectiveApiName = data.apiName.takeIf { it.isNotBlank() } ?: provider.name

        engine.enqueueCompletionForConnectedTrackers(
            com.lagradost.cloudstream3.desktop.tracking.SyncCompletionRequest(
                apiName = effectiveApiName,
                showUrl = effectiveUrl,
                showTitle = data.name.takeIf { it.isNotBlank() } ?: preloadedName.orEmpty(),
                mappedSeason = seasonNum,
                episodeNum = epNum,
                year = stateSnapshot.enrichedYear ?: data.year,
                tvType = data.type,
                completionVerified = true,
                canonicalSeed = stateSnapshot.canonicalSeed,
                resolvedAnilistId = stateSnapshot.anilistId,
                resolvedMalId = stateSnapshot.malId,
                resolvedTmdbId = stateSnapshot.tmdbId,
                resolvedImdbId = stateSnapshot.imdbId,
                hasMultipleSeasons = hasMultiSeasons,
            ),
        )
    }

    private fun handleToggleEpisodesStackedView(isStacked: Boolean) {
        hasUserChangedEpisodeLayout = true
        val viewMode = if (isStacked) 1 else 0
        updateState { copy(isEpisodesStackedView = isStacked, episodeViewMode = viewMode) }
        viewModelScope.launch(Dispatchers.IO) {
            DesktopDataStore.setKey(PreferenceKeys.PREF_EPISODES_STACKED_VIEW, isStacked)
            DesktopDataStore.setKey(PreferenceKeys.PREF_EPISODES_VIEW_MODE, viewMode)
        }
    }

    private fun handleSetEpisodeViewMode(viewMode: Int) {
        hasUserChangedEpisodeLayout = true
        val isStacked = viewMode != 0
        updateState { copy(episodeViewMode = viewMode, isEpisodesStackedView = isStacked) }
        viewModelScope.launch(Dispatchers.IO) {
            DesktopDataStore.setKey(PreferenceKeys.PREF_EPISODES_VIEW_MODE, viewMode)
            DesktopDataStore.setKey(PreferenceKeys.PREF_EPISODES_STACKED_VIEW, isStacked)
        }
    }

    private fun handlePlayRequest(data: Triple<MainAPI, String, WatchHistory>, forceAutoPlay: Boolean? = null) {
        val isPureTorrent = com.lagradost.cloudstream3.desktop.torrent.DesktopTorrentEngine.isPureTorrentProvider(data.first)
        val isP2pOn = com.lagradost.cloudstream3.desktop.torrent.DesktopTorrentEngine.isP2pEnabled
        val shouldAutoPlay = (forceAutoPlay ?: uiState.value.autoPlayEnabled) && (!isPureTorrent || isP2pOn)
        if (shouldAutoPlay) {
            val linkHistory = data.third
            val epTitle = buildString {
                append(linkHistory.showName)
                if (linkHistory.season != null && linkHistory.episode != null) {
                    append(" - S${linkHistory.season}E${linkHistory.episode}")
                } else if (linkHistory.episode != null) {
                    append(" - E${linkHistory.episode}")
                }
            }
            val response = uiState.value.response
            val isLive = response?.type == TvType.Live
            val resumeMs = if (isLive) 0L else com.lagradost.player.impl.PlayerLinkHandler.resumeStartSeconds(linkHistory.position, linkHistory.duration) * 1000L

            val currentSeason = linkHistory.season ?: uiState.value.selectedSeason
            val seasonCast = if (currentSeason != null && currentSeason > 0) {
                uiState.value.seasonCredits[currentSeason]
            } else {
                null
            }
            val hasAnimeDualCast = uiState.value.enrichedActors?.any { it.voiceActor != null } == true
            val effectiveActors = if (hasAnimeDualCast) uiState.value.enrichedActors else (seasonCast ?: uiState.value.enrichedActors ?: response?.actors)

            val isMovie = response?.isMovieResponse(uiState.value.resolvedTvType) == true
            val candidateKeys = buildList {
                data.second.takeIf { it.isNotBlank() }?.let { add(it) }
                linkHistory.episodeId?.takeIf { it.isNotBlank() }?.let { add(it) }
                if (isMovie || isEmpty()) {
                    linkHistory.showUrl.takeIf { it.isNotBlank() }?.let { add(it) }
                    linkHistory.parentId.takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }.distinct()
            val cached = candidateKeys.firstNotNullOfOrNull { com.lagradost.cloudstream3.desktop.ui.screens.player.LinkCache.get(it) }
            val linksToPass = cached?.links ?: emptyList()
            val subsToPass = cached?.subtitles ?: emptyList()

            val stateSnapshot = uiState.value
            val hasMultipleSeasons = (stateSnapshot.enrichedSeasonsCount ?: 0) > 1 ||
                stateSnapshot.enrichedSeasonsMetadata.size > 1 ||
                response?.hasDistinctMultipleSeasons() == true

            sendEffect(
                DetailsUiEffect.NavigateToPlayer(
                    com.lagradost.cloudstream3.desktop.ui.VideoLaunchData(
                        links = linksToPass,
                        initialIndex = 0,
                        title = epTitle,
                        subtitles = subsToPass,
                        startPositionMs = resumeMs,
                        history = linkHistory,
                        loadResponse = response,
                        enrichedLogoUrl = stateSnapshot.enrichedLogoUrl,
                        enrichedBackdropUrl = stateSnapshot.enrichedBackdropUrl,
                        enrichedActors = effectiveActors,
                        canonicalSeed = stateSnapshot.canonicalSeed,
                        resolvedAnilistId = stateSnapshot.anilistId,
                        resolvedMalId = stateSnapshot.malId,
                        resolvedYear = stateSnapshot.enrichedYear ?: response?.year,
                        hasMultipleSeasons = hasMultipleSeasons,
                    ),
                ),
            )
        } else {
            handleEvent(DetailsUiEvent.OnOpenLinksPanel(data))
        }
    }

    private fun retry() {
        fetchedEpisodeSeasons.clear()
        updateState { copy(fetchFailed = false, isLoading = true, episodeRatingSources = emptyMap()) }
        DetailsCache.remove(url)
        loadDetails()
    }

    private fun refresh() {
        DetailsCache.remove(url)
        uiState.value.response?.url?.let { DetailsCache.remove(it) }
        EnrichedDetailsCache.remove(url)
        uiState.value.response?.url?.let { EnrichedDetailsCache.remove(it) }
        val titleToEvict = uiState.value.response?.name ?: uiState.value.preloadedName
        com.lagradost.cloudstream3.desktop.metadata.MetadataPipeline.clearCache(titleToEvict)
        fetchedEpisodeSeasons.clear()
        // Redundant toast removed in favor of native UI loading state
        updateState {
            copy(
                isInitialized = true,
                isLoading = true,
                fetchFailed = false,
                error = null,
                response = null,
                resolvedTvType = null,
                fakeData = null,
                isEnriching = false,
                enrichmentPhase = com.lagradost.cloudstream3.desktop.ui.screens.details.contract.EnrichmentPhase.Idle,
                enrichedLogoUrl = null,
                enrichedBackdropUrl = null,
                enrichedTagline = null,
                enrichedStatus = null,
                enrichedStudios = emptyList(),
                enrichedProductionCompanies = emptyList(),
                enrichedNetworksList = emptyList(),
                enrichedCollectionName = null,
                enrichedCollectionBackdrop = null,
                enrichedSeasonsCount = null,
                enrichedEpisodesCount = null,
                enrichedSeasonsMetadata = emptyList(),
                enrichedOriginalLanguage = null,
                enrichedReleaseDate = null,
                enrichedCountry = null,
                enrichedCollectionItems = emptyList(),
                enrichedBudget = null,
                enrichedRevenue = null,
                enrichedNetworks = emptyList(),
                enrichedYear = null,
                enrichedDuration = null,
                enrichedTags = null,
                enrichedActors = null,
                enrichedImdbRating = null,
                enrichedTmdbRating = null,
                enrichedAniListRating = null,
                enrichedReviews = emptyList(),
                enrichedTrailers = emptyList(),
                enrichedTrailerUrl = null,
                screenshots = null,
                tmdbId = canonicalSeed?.tmdbId,
                imdbId = canonicalSeed?.imdbId,
                anilistId = canonicalSeed?.anilistId,
                malId = canonicalSeed?.malId,
                seasonCredits = emptyMap(),
                episodeThumbnailVersion = 0,
                episodeRatingSources = emptyMap(),
            )
        }
        loadDetails()
    }

    private fun openLinksPanel(data: Triple<MainAPI, String, WatchHistory>) {
        val currentSeason = data.third.season ?: uiState.value.selectedSeason
        val seasonCast = if (currentSeason != null && currentSeason > 0) {
            uiState.value.seasonCredits[currentSeason]
        } else {
            null
        }
        val hasAnimeDualCast = uiState.value.enrichedActors?.any { it.voiceActor != null } == true
        val effectiveActors = if (hasAnimeDualCast) uiState.value.enrichedActors else (seasonCast ?: uiState.value.enrichedActors ?: uiState.value.response?.actors)

        val snapshot = uiState.value
        val hasMultipleSeasons = (snapshot.enrichedSeasonsCount ?: 0) > 1 ||
            snapshot.enrichedSeasonsMetadata.size > 1 ||
            snapshot.response?.hasDistinctMultipleSeasons() == true

        sendEffect(
            DetailsUiEffect.OpenLinks(
                Config.Links(
                    providerName = data.first.name,
                    dataUrl = data.second,
                    history = data.third,
                    loadResponse = snapshot.response,
                    enrichedActors = effectiveActors,
                    enrichedLogoUrl = snapshot.enrichedLogoUrl,
                    enrichedBackdropUrl = snapshot.enrichedBackdropUrl,
                    canonicalSeed = snapshot.canonicalSeed,
                    resolvedAnilistId = snapshot.anilistId,
                    resolvedMalId = snapshot.malId,
                    resolvedYear = snapshot.enrichedYear ?: snapshot.response?.year,
                    hasMultipleSeasons = hasMultipleSeasons,
                ),
            ),
        )
    }

    private fun handleTogglePinRightColumn() {
        hasUserToggledRightColumnPin = true
        val nextPinned = !uiState.value.isRightColumnPinned
        updateState { copy(isRightColumnPinned = nextPinned) }
        viewModelScope.launch(Dispatchers.IO) {
            DesktopDataStore.setKey(PreferenceKeys.DETAILS_RIGHT_COLUMN_PINNED, nextPinned)
        }
    }

    private fun closeLinksPanel() {
        updateState { copy(isPanelOpen = false, activeLinkData = null) }
    }

    private fun cacheEnrichedState(state: DetailsUiState) {
        EnrichedDetailsCache.put(url, state)
        state.response?.url?.let { rUrl -> if (rUrl != url) EnrichedDetailsCache.put(rUrl, state) }
    }

    override fun dispose() {
        trackerCoordinator.dispose()
        super.dispose()
    }
}
