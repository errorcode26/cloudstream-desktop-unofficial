package com.lagradost.cloudstream3.desktop.ui.screens.details

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.desktop.domain.tracking.repository.TrackingRepository
import com.lagradost.cloudstream3.desktop.tracking.BindMode
import com.lagradost.cloudstream3.desktop.tracking.EpisodeSyncCheck
import com.lagradost.cloudstream3.desktop.tracking.GuardDecision
import com.lagradost.cloudstream3.desktop.tracking.MatchRequest
import com.lagradost.cloudstream3.desktop.tracking.MatchResolution
import com.lagradost.cloudstream3.desktop.tracking.ReleaseBounds
import com.lagradost.cloudstream3.desktop.tracking.SimklTrackerProvider
import com.lagradost.cloudstream3.desktop.tracking.SyncState
import com.lagradost.cloudstream3.desktop.tracking.TrackerBindPolicy
import com.lagradost.cloudstream3.desktop.tracking.TrackerBinding
import com.lagradost.cloudstream3.desktop.tracking.TrackerDescriptor
import com.lagradost.cloudstream3.desktop.tracking.TrackerIds
import com.lagradost.cloudstream3.desktop.tracking.TrackerMediaCandidate
import com.lagradost.cloudstream3.desktop.tracking.TrackerProvider
import com.lagradost.cloudstream3.desktop.tracking.TrackerRegistry
import com.lagradost.cloudstream3.desktop.tracking.TrackerStatusUpdate
import com.lagradost.cloudstream3.desktop.tracking.TrackerSyncAuditEntry
import com.lagradost.cloudstream3.desktop.tracking.UnifiedLibraryEntry
import com.lagradost.cloudstream3.desktop.tracking.UnifiedTrackerStatus
import com.lagradost.cloudstream3.desktop.tracking.UnifiedWatchStatus
import com.lagradost.cloudstream3.desktop.tracking.buildTrackerShowKey
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsTrackerEntryState
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsTrackersUiState
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEffect
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiState
import com.lagradost.cloudstream3.syncproviders.AuthData
import com.lagradost.cloudstream3.syncproviders.AuthToken
import com.lagradost.cloudstream3.syncproviders.AuthUser
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DetailsTrackerCoordinatorTest {

    private val originalSimkl: TrackerProvider = TrackerRegistry.get(TrackerIds.SIMKL) ?: SimklTrackerProvider()

    @AfterTest
    fun tearDown() {
        TrackerRegistry.register(originalSimkl)
        DesktopDataStore.activeProfileProvider = { 0 }
    }

    @Test
    fun `concurrent refresh during pushRemoteUpdate does not resurrect isSaving spinner`() = runBlocking {
        DesktopDataStore.activeProfileProvider = { 1 }
        val showUrl = "https://example.invalid/show/1"
        val showKey = buildTrackerShowKey("TestProvider", showUrl)
        val initialBinding = TrackerBinding(
            profileId = 1L,
            trackerId = TrackerIds.SIMKL,
            showKey = showKey,
            mappedSeason = 1L,
            remoteMediaId = "show:9001",
            remoteTitle = "Sample Series",
            bindMode = BindMode.USER_PINNED,
            episodeOffset = 0L,
            expectedTotalEpisodes = 20L,
            updatedAt = 100L,
        )
        val repo = FakeTrackingRepository(
            trackerId = TrackerIds.SIMKL,
            initialBinding = initialBinding,
        )

        val resolveEntered = CompletableDeferred<Unit>()
        val resolveGate = CompletableDeferred<Unit>()
        val remoteFetchedAfterSave = CompletableDeferred<Unit>()
        val updateStarted = CompletableDeferred<Unit>()
        val allowUpdateFinish = CompletableDeferred<Unit>()
        val resolveCalls = AtomicInteger(0)

        val fakeSimkl = FakeTrackerProvider(
            onResolveMatch = { request, r ->
                if (resolveCalls.incrementAndGet() >= 2) {
                    resolveEntered.complete(Unit)
                    resolveGate.await()
                }
                MatchResolution.Bound(r.getBinding(request.showKey, request.mappedSeason, id)!!)
            },
            onGetRemoteStatus = { _, remoteId, _, season ->
                if (updateStarted.isCompleted && allowUpdateFinish.isCompleted) {
                    remoteFetchedAfterSave.complete(Unit)
                }
                UnifiedTrackerStatus(
                    providerId = id,
                    remoteMediaId = remoteId,
                    title = "Sample Series",
                    status = UnifiedWatchStatus.WATCHING,
                    progress = if (allowUpdateFinish.isCompleted) 12 else 10,
                    totalEpisodes = 20,
                    score100 = 90,
                    isFavourite = false,
                    posterUrl = null,
                    releaseBounds = ReleaseBounds(format = "SERIES", totalEpisodes = 20),
                    mappedSeason = season,
                )
            },
            onUpdateRemoteStatus = { _, _, _, _ ->
                updateStarted.complete(Unit)
                allowUpdateFinish.await()
                true
            },
        )
        TrackerRegistry.register(fakeSimkl)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val stateFlow = MutableStateFlow(
                DetailsUiState(
                    preloadedName = "Sample Series",
                    isLoading = false,
                    trackers = DetailsTrackersUiState(
                        entries = mapOf(
                            TrackerIds.SIMKL to DetailsTrackerEntryState(
                                descriptor = fakeSimkl.descriptor,
                                isConnected = true,
                                isEligible = true,
                                showKey = showKey,
                                mappedSeason = 1,
                                boundEntry = initialBinding,
                                resolution = MatchResolution.Bound(initialBinding),
                                editStatus = UnifiedWatchStatus.WATCHING,
                                editProgress = 12,
                                editScore = 90,
                            ),
                        ),
                        isDrawerOpen = true,
                        activeProviderId = TrackerIds.SIMKL,
                    ),
                ),
            )
            val coordinator = DetailsTrackerCoordinator(
                scope = scope,
                provider = fakeMainApi(),
                fallbackUrl = showUrl,
                preloadedName = "Sample Series",
                trackingRepository = repo,
                getState = { stateFlow.value },
                updateState = { reducer -> stateFlow.update(reducer) },
                sendEffect = {},
            )

            // Seed initial fingerprint cleanly via a first refresh.
            coordinator.refreshAll(forceRemoteFetch = true, targetProviderId = TrackerIds.SIMKL)
            withTimeout(5_000) {
                stateFlow.first {
                    val e = it.trackers.entries[TrackerIds.SIMKL]
                    e != null && !e.isLoadingStatus && e.remoteStatus?.progress == 10
                }
            }
            // User changes progress before saving.
            coordinator.updateRemoteProgress(TrackerIds.SIMKL, 12)

            // Mirror DetailsViewModel's auditVersion collector triggering a full refresh.
            scope.launch {
                repo.auditVersion.drop(1).collect { version ->
                    if (version > 0L) coordinator.refreshAll(forceRemoteFetch = true)
                }
            }

            // Start save; pause inside updateRemoteStatus while overlapping refreshAll begins.
            coordinator.pushRemoteUpdate(TrackerIds.SIMKL)
            withTimeout(5_000) { updateStarted.await() }
            assertTrue(stateFlow.value.trackers.entries[TrackerIds.SIMKL]?.isSaving == true)

            // Trigger an overlapping refresh pass that snapshots prevEntry.isSaving == true and suspends in resolveMatch.
            coordinator.refreshAll(forceRemoteFetch = true)
            withTimeout(5_000) { resolveEntered.await() }

            // Now let pushRemoteUpdate finish clearing isSaving = false while executeRefreshPass is still suspended.
            allowUpdateFinish.complete(Unit)
            withTimeout(5_000) {
                stateFlow.first { it.trackers.entries[TrackerIds.SIMKL]?.isSaving == false }
            }

            // Resume executeRefreshPass so its updateState merge runs after isSaving was cleared.
            resolveGate.complete(Unit)
            withTimeout(5_000) { remoteFetchedAfterSave.await() }
            withTimeout(5_000) {
                stateFlow.first {
                    val e = it.trackers.entries[TrackerIds.SIMKL]
                    e != null && !e.isLoadingStatus && e.remoteStatus?.progress == 12
                }
            }

            val finalEntry = stateFlow.value.trackers.entries[TrackerIds.SIMKL]!!
            assertFalse(finalEntry.isSaving, "isSaving must never stay true after overlapping refresh completes")
            assertFalse(finalEntry.feedbackIsError)
            assertTrue(finalEntry.feedbackMessage?.startsWith("Saved to SIMKL") == true)
        } finally {
            coordinatorDisposeSafe(scope)
        }
    }

    @Test
    fun `pushRemoteUpdate and removeEntry always clear isSaving on unexpected exception`() = runBlocking {
        DesktopDataStore.activeProfileProvider = { 1 }
        val showUrl = "https://example.invalid/show/2"
        val showKey = buildTrackerShowKey("TestProvider", showUrl)
        val initialBinding = TrackerBinding(
            profileId = 1L,
            trackerId = TrackerIds.SIMKL,
            showKey = showKey,
            mappedSeason = 1L,
            remoteMediaId = "show:9002",
            remoteTitle = "Failure Test Show",
            bindMode = BindMode.USER_PINNED,
            episodeOffset = 0L,
            expectedTotalEpisodes = 12L,
            updatedAt = 100L,
        )
        val repo = FakeTrackingRepository(TrackerIds.SIMKL, initialBinding)
        val fakeSimkl = FakeTrackerProvider(
            onResolveMatch = { request, r ->
                MatchResolution.Bound(r.getBinding(request.showKey, request.mappedSeason, id)!!)
            },
            onGetRemoteStatus = { _, _, _, _ -> null },
            onUpdateRemoteStatus = { _, _, _, _ -> throw IllegalStateException("Simulated post-write failure") },
            onRemoveEntry = { _, _ -> throw IllegalStateException("Simulated delete failure") },
        )
        TrackerRegistry.register(fakeSimkl)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val effects = mutableListOf<DetailsUiEffect>()
            val stateFlow = MutableStateFlow(
                DetailsUiState(
                    preloadedName = "Failure Test Show",
                    isLoading = false,
                    trackers = DetailsTrackersUiState(
                        entries = mapOf(
                            TrackerIds.SIMKL to DetailsTrackerEntryState(
                                descriptor = fakeSimkl.descriptor,
                                isConnected = true,
                                isEligible = true,
                                showKey = showKey,
                                mappedSeason = 1,
                                boundEntry = initialBinding,
                                resolution = MatchResolution.Bound(initialBinding),
                                editStatus = UnifiedWatchStatus.WATCHING,
                                editProgress = 3,
                            ),
                        ),
                        activeProviderId = TrackerIds.SIMKL,
                    ),
                ),
            )
            val coordinator = DetailsTrackerCoordinator(
                scope = scope,
                provider = fakeMainApi(),
                fallbackUrl = showUrl,
                preloadedName = "Failure Test Show",
                trackingRepository = repo,
                getState = { stateFlow.value },
                updateState = { reducer -> stateFlow.update(reducer) },
                sendEffect = { effects += it },
            )

            coordinator.pushRemoteUpdate(TrackerIds.SIMKL)
            withTimeout(5_000) {
                stateFlow.first {
                    val e = it.trackers.entries[TrackerIds.SIMKL]
                    e != null && !e.isSaving && e.feedbackMessage != null
                }
            }
            val afterPush = stateFlow.value.trackers.entries[TrackerIds.SIMKL]!!
            assertFalse(afterPush.isSaving)
            assertTrue(afterPush.feedbackIsError)
            assertEquals("Simulated post-write failure", afterPush.feedbackMessage)

            coordinator.removeEntry(TrackerIds.SIMKL)
            withTimeout(5_000) {
                stateFlow.first {
                    val e = it.trackers.entries[TrackerIds.SIMKL]
                    e != null && !e.isSaving && e.feedbackMessage == "Simulated delete failure"
                }
            }
            val afterRemove = stateFlow.value.trackers.entries[TrackerIds.SIMKL]!!
            assertFalse(afterRemove.isSaving)
            assertTrue(afterRemove.feedbackIsError)

            val fakeApi = fakeMainApi()
            val ep = fakeApi.newEpisode("https://example.invalid/ep/4") {
                this.episode = 4
                this.season = 1
            }
            coordinator.syncEpisode(TrackerIds.SIMKL, ep)
            withTimeout(5_000) {
                stateFlow.first {
                    val e = it.trackers.entries[TrackerIds.SIMKL]
                    e != null && e.syncingEpisodeNum == null && e.feedbackMessage == "Simulated post-write failure"
                }
            }
            val afterEp = stateFlow.value.trackers.entries[TrackerIds.SIMKL]!!
            assertNull(afterEp.syncingEpisodeNum)
            assertTrue(afterEp.feedbackIsError)
        } finally {
            coordinatorDisposeSafe(scope)
        }
    }

    @Test
    fun `switching seasons with shared SIMKL id re-fetches per-season status and syncs season 2 independently`() = runBlocking {
        DesktopDataStore.activeProfileProvider = { 1 }
        val showUrl = "https://example.invalid/show/3"
        val showKey = buildTrackerShowKey("TestProvider", showUrl)
        val s1Binding = TrackerBinding(
            profileId = 1L,
            trackerId = TrackerIds.SIMKL,
            showKey = showKey,
            mappedSeason = 1L,
            remoteMediaId = "show:9003",
            remoteTitle = "Sample Multi Season Series",
            bindMode = BindMode.USER_PINNED,
            episodeOffset = 0L,
            expectedTotalEpisodes = 20L,
            updatedAt = 100L,
        )
        val s2Binding = s1Binding.copy(mappedSeason = 2L, expectedTotalEpisodes = 10L)
        val repo = FakeTrackingRepository(TrackerIds.SIMKL, s1Binding)
        repo.saveBinding(s2Binding)

        val fetchedSeasons = mutableListOf<Int>()
        val syncedUpdates = mutableListOf<TrackerStatusUpdate>()
        val fakeSimkl = FakeTrackerProvider(
            onResolveMatch = { request, r ->
                MatchResolution.Bound(r.getBinding(request.showKey, request.mappedSeason, id)!!)
            },
            onGetRemoteStatus = { _, remoteId, _, season ->
                fetchedSeasons += season
                val s1Watched = (1..20).map { 1 to it }.toSet()
                UnifiedTrackerStatus(
                    providerId = id,
                    remoteMediaId = remoteId,
                    title = "Sample Multi Season Series",
                    status = UnifiedWatchStatus.WATCHING,
                    progress = if (season == 1) 20 else 0,
                    totalEpisodes = if (season == 1) 20 else 10,
                    score100 = 0,
                    isFavourite = false,
                    posterUrl = null,
                    releaseBounds = ReleaseBounds(
                        mediaStatus = "FINISHED",
                        format = "SERIES",
                        totalEpisodes = if (season == 1) 20 else 10,
                        isMultiSeasonAggregate = true,
                    ),
                    mappedSeason = season,
                    watchedEpisodes = s1Watched,
                )
            },
            onUpdateRemoteStatus = { _, _, update, _ ->
                syncedUpdates += update
                true
            },
        )
        TrackerRegistry.register(fakeSimkl)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val stateFlow = MutableStateFlow(
                DetailsUiState(
                    preloadedName = "Sample Multi Season Series",
                    isLoading = false,
                    selectedSeason = 1,
                ),
            )
            val coordinator = DetailsTrackerCoordinator(
                scope = scope,
                provider = fakeMainApi(),
                fallbackUrl = showUrl,
                preloadedName = "Sample Multi Season Series",
                trackingRepository = repo,
                getState = { stateFlow.value },
                updateState = { reducer -> stateFlow.update(reducer) },
                sendEffect = {},
            )

            coordinator.refreshAll()
            withTimeout(5_000) {
                stateFlow.first {
                    val e = it.trackers.entries[TrackerIds.SIMKL]
                    e != null && !e.isLoadingStatus && e.remoteStatus?.mappedSeason == 1
                }
            }
            assertEquals(20, stateFlow.value.trackers.entries[TrackerIds.SIMKL]?.remoteStatus?.progress)

            // Switch to Season 2 (same remoteMediaId "show:9003"): must re-fetch for season 2 instead of reusing S1 progress.
            stateFlow.update { it.copy(selectedSeason = 2) }
            coordinator.refreshAll()
            withTimeout(5_000) {
                stateFlow.first {
                    val e = it.trackers.entries[TrackerIds.SIMKL]
                    e != null && !e.isLoadingStatus && e.mappedSeason == 2 && e.remoteStatus?.mappedSeason == 2
                }
            }
            val s2Entry = stateFlow.value.trackers.entries[TrackerIds.SIMKL]!!
            assertEquals(0, s2Entry.remoteStatus?.progress)
            assertEquals(10, s2Entry.releaseBounds.totalEpisodes)
            assertFalse(s2Entry.remoteStatus!!.isEpisodeSynced(2, 1, s2Entry.releaseBounds))
            assertTrue(fetchedSeasons.contains(2))

            // Syncing S2E1 must NOT be blocked by S1 having 20 watched episodes.
            val epS2E1 = fakeMainApi().newEpisode("https://example.invalid/s2e1") {
                this.season = 2
                this.episode = 1
            }
            coordinator.syncEpisode(TrackerIds.SIMKL, epS2E1)
            withTimeout(5_000) {
                stateFlow.first {
                    val e = it.trackers.entries[TrackerIds.SIMKL]
                    e != null && e.syncingEpisodeNum == null && syncedUpdates.isNotEmpty()
                }
            }
            assertEquals(1, syncedUpdates.size)
            assertEquals(2, syncedUpdates.first().mappedSeason)
            assertEquals(listOf(1), syncedUpdates.first().explicitEpisodes)
        } finally {
            coordinatorDisposeSafe(scope)
        }
    }

    private fun coordinatorDisposeSafe(scope: CoroutineScope) {
        scope.cancel()
    }

    private fun fakeMainApi(): MainAPI = object : MainAPI() {
        override var name = "TestProvider"
        override var mainUrl = "https://example.invalid"
    }

    private class FakeTrackingRepository(
        trackerId: String,
        initialBinding: TrackerBinding,
    ) : TrackingRepository {
        private val authMap = mapOf(
            trackerId to arrayOf(
                AuthData(
                    user = AuthUser(id = 1, name = "tester"),
                    token = AuthToken(accessToken = "token-123"),
                ),
            ),
        )
        private val bindings = mutableMapOf(
            Triple(initialBinding.showKey, initialBinding.mappedSeason.toInt(), trackerId) to initialBinding,
        )
        private val _accounts = MutableStateFlow(authMap)
        override val accounts: StateFlow<Map<String, Array<AuthData>>> = _accounts.asStateFlow()
        private val _bindingsVersion = MutableStateFlow(0L)
        override val bindingsVersion: StateFlow<Long> = _bindingsVersion.asStateFlow()
        private val _auditVersion = MutableStateFlow(0L)
        override val auditVersion: StateFlow<Long> = _auditVersion.asStateFlow()
        private val _settingsVersion = MutableStateFlow(0L)
        override val settingsVersion: StateFlow<Long> = _settingsVersion.asStateFlow()

        override fun getAccountsForProvider(idPrefix: String): Array<AuthData>? = _accounts.value[idPrefix]
        override fun updateAccounts(idPrefix: String, accounts: Array<AuthData>) {
            _accounts.value = _accounts.value + (idPrefix to accounts)
        }
        override fun isAutoSyncEnabled(trackerId: String, profileId: Int?): Boolean = false
        override suspend fun setAutoSyncEnabled(enabled: Boolean, trackerId: String, profileId: Int?) {}
        override fun getBindPolicy(trackerId: String, profileId: Int?): TrackerBindPolicy = TrackerBindPolicy.STRICT_AUTO_AND_PINNED
        override suspend fun setBindPolicy(policy: TrackerBindPolicy, trackerId: String) {}
        override fun isConfirmBeforeSync(trackerId: String): Boolean = false
        override suspend fun setConfirmBeforeSync(enabled: Boolean, trackerId: String) {}

        override suspend fun getBinding(showKey: String, mappedSeason: Int, trackerId: String): TrackerBinding? =
            bindings[Triple(showKey, mappedSeason, trackerId)]

        override suspend fun getBindingsForShow(showKey: String, trackerId: String): List<TrackerBinding> =
            bindings.values.filter { it.showKey == showKey && it.trackerId == trackerId }

        override suspend fun getAllBindingsForProfile(trackerId: String): List<TrackerBinding> =
            bindings.values.filter { it.trackerId == trackerId }

        override suspend fun saveBinding(binding: TrackerBinding) {
            bindings[Triple(binding.showKey, binding.mappedSeason.toInt(), binding.trackerId)] = binding
            _bindingsVersion.update { it + 1L }
        }

        override suspend fun deleteBinding(showKey: String, mappedSeason: Int, trackerId: String) {
            bindings.remove(Triple(showKey, mappedSeason, trackerId))
            _bindingsVersion.update { it + 1L }
        }

        override suspend fun recordAudit(
            profileId: Long,
            trackerId: String,
            showName: String,
            remoteMediaId: String,
            episodeNum: Long,
            effectiveRemoteEpisode: Long,
            oldProgress: Long,
            newProgress: Long,
            statusApplied: String?,
            state: SyncState,
            reason: String?,
            timestamp: Long,
        ): Long {
            if (state != SyncState.PENDING) {
                _auditVersion.update { it + 1L }
            }
            return 1L
        }

        override suspend fun updateAuditState(rowId: Long, state: SyncState, reason: String?) {}
        override suspend fun getAuditLog(trackerId: String): List<TrackerSyncAuditEntry> = emptyList()
    }

    private class FakeTrackerProvider(
        private val onResolveMatch: suspend FakeTrackerProvider.(MatchRequest, TrackingRepository) -> MatchResolution,
        private val onGetRemoteStatus: suspend FakeTrackerProvider.(TrackingRepository, String, Int?, Int) -> UnifiedTrackerStatus?,
        private val onUpdateRemoteStatus: suspend FakeTrackerProvider.(TrackingRepository, String, TrackerStatusUpdate, ReleaseBounds) -> Boolean,
        private val onRemoveEntry: suspend FakeTrackerProvider.(TrackingRepository, String) -> Boolean = { _, _ -> true },
    ) : TrackerProvider {
        override val descriptor: TrackerDescriptor = TrackerDescriptor(
            id = TrackerIds.SIMKL,
            displayName = "SIMKL",
            shortTag = "SK",
            accentColorHex = 0xFF00B7FFL,
            syncedColorHex = 0xFF22D3EEL,
            supportsFavorites = false,
            supportsEpisodeOffset = true,
            supportsPerEpisodeSync = true,
            supportsLibraryRemoval = true,
            supportsTvAndMovies = true,
        )

        override fun isEligibleForMedia(tvType: TvType, hasAnimeSeed: Boolean, hasExistingBinding: Boolean): Boolean = true
        override fun webUrl(remoteMediaId: String): String = "https://simkl.com/tv/9001"
        override suspend fun resolveMatch(request: MatchRequest, repository: TrackingRepository): MatchResolution =
            onResolveMatch(request, repository)
        override suspend fun searchCandidates(query: String, year: Int?, tvType: TvType): List<TrackerMediaCandidate> = emptyList()
        override suspend fun getRemoteStatus(
            repository: TrackingRepository,
            remoteMediaId: String,
            fallbackTotalEpisodes: Int?,
            mappedSeason: Int,
        ): UnifiedTrackerStatus? = onGetRemoteStatus(repository, remoteMediaId, fallbackTotalEpisodes, mappedSeason)
        override suspend fun updateRemoteStatus(repository: TrackingRepository, remoteMediaId: String, update: TrackerStatusUpdate, bounds: ReleaseBounds): Boolean =
            onUpdateRemoteStatus(repository, remoteMediaId, update, bounds)
        override suspend fun removeEntry(repository: TrackingRepository, remoteMediaId: String): Boolean =
            onRemoveEntry(repository, remoteMediaId)
        override suspend fun toggleFavorite(repository: TrackingRepository, remoteMediaId: String): Boolean? = null
        override suspend fun fetchLibrary(repository: TrackingRepository): Result<List<UnifiedLibraryEntry>> = Result.success(emptyList())
        override fun validateStatusAndProgress(bounds: ReleaseBounds, status: UnifiedWatchStatus, progress: Int?): GuardDecision = GuardDecision.Allowed
        override fun canSyncEpisode(bounds: ReleaseBounds, rawEpisodeNumber: Int?, episodeOffset: Int, localReleaseBlocked: Boolean): EpisodeSyncCheck =
            EpisodeSyncCheck.Allowed((rawEpisodeNumber ?: 1) + episodeOffset)
        override fun nextStatusForManualEpisodeSync(bounds: ReleaseBounds, currentStatus: UnifiedWatchStatus, effectiveEpisode: Int): UnifiedWatchStatus =
            UnifiedWatchStatus.WATCHING
    }
}
