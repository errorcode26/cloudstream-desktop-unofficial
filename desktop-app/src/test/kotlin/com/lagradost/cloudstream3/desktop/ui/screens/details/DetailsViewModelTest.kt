package com.lagradost.cloudstream3.desktop.ui.screens.details

import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.metadata.EpisodeRatingCoordinator
import com.lagradost.cloudstream3.desktop.metadata.RatingSource
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEffect
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiState
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.EnrichmentPhase
import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.WatchHistory
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DetailsViewModelTest {

    private var activeVm: DetailsViewModel? = null
    private lateinit var tempDir: File
    private var prevDataDir: String? = null

    @BeforeEach
    fun setUp() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        DesktopDataStore.resetForTesting()
        tempDir = Files.createTempDirectory("cs_details_vm_test_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
    }

    @AfterEach
    fun tearDown() {
        activeVm?.dispose()
        activeVm = null
        EpisodeRatingCoordinator.clearForTesting()
        runBlocking { DesktopDataStore.awaitPendingIoForTesting() }
        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDir.deleteRecursively()
    }

    private val testApi = object : MainAPI() {
        override var name = "TestDetailsProvider"
        override var mainUrl = "https://details.example.com"
    }

    @Test
    fun testInitialState_WithPreloadedData() {
        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/show/42",
            preloadedName = "Cyberpunk 2077",
            preloadedPoster = "https://details.example.com/poster.jpg",
            preloadedBg = "https://details.example.com/backdrop.jpg",
            initialSeason = 2,
        ).also { activeVm = it }

        val state = vm.uiState.value
        assertEquals("Cyberpunk 2077", state.preloadedName)
        assertEquals(2, state.selectedSeason)
        assertTrue(state.hasUserSelectedSeason)
        assertTrue(state.isLoading)
        assertFalse(state.isPanelOpen)
        assertNull(state.playbackError)
    }

    @Test
    fun downloadButtonPreferenceUpdatesAnOpenDetailsScreen() = runBlocking {
        val key = DesktopDataStore.PREF_ENABLE_DOWNLOAD_BUTTONS
        DesktopDataStore.setKey(key, false)
        val vm = DetailsViewModel(provider = testApi, url = "https://details.example.com/show/42")
            .also { activeVm = it }

        withTimeout(5_000) { vm.uiState.first { !it.enableDownloadButtons } }
        DesktopDataStore.setKey(key, true)
        withTimeout(5_000) { vm.uiState.first { it.enableDownloadButtons } }
        Unit
    }

    @Test
    fun testOnSelectSeason_UpdatesSelection() {
        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/show/42",
            initialSeason = 1,
        ).also { activeVm = it }

        assertEquals(1, vm.uiState.value.selectedSeason)

        vm.onEvent(DetailsUiEvent.OnSelectSeason(4))
        assertEquals(4, vm.uiState.value.selectedSeason)
        assertTrue(vm.uiState.value.hasUserSelectedSeason)

        vm.onEvent(DetailsUiEvent.OnSelectSeason(null))
        assertNull(vm.uiState.value.selectedSeason)
    }

    @Test
    fun testOnOpenLinksPanel_EmitsOpenLinksEffect() = runBlocking {
        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/show/42",
        ).also { activeVm = it }

        val history = WatchHistory(
            parentId = "https://details.example.com/show/42",
            showName = "Cyberpunk",
            showUrl = "https://details.example.com/show/42",
            apiName = testApi.name,
            posterUrl = null,
            episodeThumbnailUrl = null,
            screenshotUrl = null,
            episode = 1,
            season = 1,
            episodeId = "ep1",
            position = 0L,
            duration = 1000L,
            updateTime = 1000L,
        )
        val data = Triple(testApi, "ep1_data", history)

        var emittedEffect: DetailsUiEffect? = null
        val job = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            vm.effectFlow.collect { effect ->
                emittedEffect = effect
            }
        }

        vm.onEvent(DetailsUiEvent.OnOpenLinksPanel(data))
        kotlinx.coroutines.yield()

        val openLinks = emittedEffect as? DetailsUiEffect.OpenLinks
        assertNotNull(openLinks)
        assertEquals(testApi.name, openLinks.config.providerName)
        assertEquals("ep1_data", openLinks.config.dataUrl)
        assertEquals(history, openLinks.config.history)

        job.cancel()
    }

    @Test
    fun testOnPlaybackError_ShowAndDismiss() {
        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/show/42",
        ).also { activeVm = it }

        assertNull(vm.uiState.value.playbackError)

        vm.onEvent(DetailsUiEvent.OnShowPlaybackError("Stream 404 Not Found"))
        assertEquals("Stream 404 Not Found", vm.uiState.value.playbackError)

        vm.onEvent(DetailsUiEvent.OnDismissPlaybackError)
        assertNull(vm.uiState.value.playbackError)
    }

    @Test
    fun testOnTogglePinRightColumn_InvertsPinnedState() {
        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/show/42",
        ).also { activeVm = it }

        val initialPinned = vm.uiState.value.isRightColumnPinned
        vm.onEvent(DetailsUiEvent.OnTogglePinRightColumn)
        assertEquals(!initialPinned, vm.uiState.value.isRightColumnPinned)

        vm.onEvent(DetailsUiEvent.OnTogglePinRightColumn)
        assertEquals(initialPinned, vm.uiState.value.isRightColumnPinned)
    }

    @Test
    fun testOnToggleEpisodesStackedView_And_SetEpisodeViewMode() {
        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/show/42",
        ).also { activeVm = it }

        vm.onEvent(DetailsUiEvent.OnToggleEpisodesStackedView(true))
        assertTrue(vm.uiState.value.isEpisodesStackedView)

        vm.onEvent(DetailsUiEvent.OnToggleEpisodesStackedView(false))
        assertFalse(vm.uiState.value.isEpisodesStackedView)

        vm.onEvent(DetailsUiEvent.OnSetEpisodeViewMode(2))
        assertEquals(2, vm.uiState.value.episodeViewMode)
    }

    @Test
    fun testOnMarkAutoPlayHandled() {
        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/show/42",
        ).also { activeVm = it }

        assertFalse(vm.uiState.value.hasAutoPlayed)
        vm.onEvent(DetailsUiEvent.OnMarkAutoPlayHandled)
        assertTrue(vm.uiState.value.hasAutoPlayed)
    }

    @Test
    fun testOnToggleEpisodeWatched_OptimisticStateUpdates() = runBlocking {
        val seriesResponse = testApi.newTvSeriesLoadResponse("Test Show", "https://details.example.com/show/42", TvType.TvSeries, emptyList())

        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/show/42",
            cachedResponse = seriesResponse,
        ).also { activeVm = it }

        val ep = testApi.newEpisode("ep_payload_1") {
            this.name = "Episode 1"
            this.season = 1
            this.episode = 1
        }

        // Initially not in watch history
        assertTrue(vm.uiState.value.watchHistory.isEmpty())

        // Mark watched
        vm.onEvent(DetailsUiEvent.OnToggleEpisodeWatched(ep, isWatched = true))
        val entry = vm.uiState.value.watchHistory[ep.data]
        assertNotNull(entry)
        assertEquals(ep.data, entry.episodeId)
        assertEquals(entry.duration, entry.position) // Should be marked completed

        // Mark unwatched
        vm.onEvent(DetailsUiEvent.OnToggleEpisodeWatched(ep, isWatched = false))
        assertNull(vm.uiState.value.watchHistory[ep.data])
    }

    @Test
    fun testOnOpenAndDismissTrackerDrawer() {
        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/show/42",
        ).also { activeVm = it }

        assertFalse(vm.uiState.value.trackers.isDrawerOpen)
        vm.onEvent(DetailsUiEvent.OnOpenTrackerDrawer())
        assertTrue(vm.uiState.value.trackers.isDrawerOpen)

        vm.onEvent(DetailsUiEvent.OnDismissTrackerDrawer)
        assertFalse(vm.uiState.value.trackers.isDrawerOpen)
    }

    @Test
    fun testOnSetEpisodeUserRating_UpdatesStatePersistsAndClears() = runBlocking {
        val seriesResponse = testApi.newTvSeriesLoadResponse("Test Show", "https://details.example.com/show/99", TvType.TvSeries, emptyList())
        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/show/99",
            cachedResponse = seriesResponse,
        ).also { activeVm = it }

        val ep = testApi.newEpisode("ep_payload_s2_e1") {
            this.name = "Episode 1"
            this.season = 2
            this.episode = 1
        }

        vm.onEvent(DetailsUiEvent.OnSetEpisodeUserRating(ep, 90))
        assertEquals(90, vm.uiState.value.episodeUserRatings[2 to 1])

        val keys = DetailsWatchCoordinator.resolveCandidateShowKeys(testApi.name, seriesResponse, "https://details.example.com/show/99")
        var persisted: Int? = null
        repeat(40) {
            persisted = DesktopDataStore.getEpisodeRatingsForShowKeys(keys)[2 to 1]
            if (persisted == 90) return@repeat
            kotlinx.coroutines.delay(25)
        }
        assertEquals(90, persisted)

        vm.onEvent(DetailsUiEvent.OnSetEpisodeUserRating(ep, null))
        assertNull(vm.uiState.value.episodeUserRatings[2 to 1])

        var remainingCount = -1
        repeat(40) {
            val map = DesktopDataStore.getEpisodeRatingsForShowKeys(keys)
            remainingCount = map.size
            if (remainingCount == 0) return@repeat
            kotlinx.coroutines.delay(25)
        }
        assertEquals(0, remainingCount)
    }

    @Test
    fun testCachedResponse_RestoresEpisodeRatingSourcesImmediately() = runBlocking {
        val ep = testApi.newEpisode("ep_cached_1") {
            this.name = "Episode 1"
            this.season = 1
            this.episode = 1
            this.score = Score.from10(8.4)
        }
        val seriesResponse = testApi.newTvSeriesLoadResponse(
            "Test Cached Show",
            "https://details.example.com/show/101",
            TvType.TvSeries,
            listOf(ep),
        )
        EpisodeRatingCoordinator.applyScore(
            loaded = seriesResponse,
            episode = ep,
            season = 1,
            episodeNumber = 1,
            score10p = 8.4,
            source = RatingSource.TMDB,
        )

        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/show/101",
            cachedResponse = seriesResponse,
            cachedUiState = null,
        ).also { activeVm = it }

        assertEquals(RatingSource.TMDB, vm.uiState.value.episodeRatingSources[1 to 1])
    }

    @Test
    fun `loadDetails holds loading state and buffers updates until FullyEnriched`() = runBlocking {
        val updates = MutableSharedFlow<EnrichmentUpdate>(extraBufferCapacity = 16)
        val rawResp = testApi.newAnimeLoadResponse("Anime Movie", "https://details.example.com/anime/1", TvType.Anime)
        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/anime/1",
            enrichmentFlowProvider = { _, _, _, _, _, _ -> updates },
            stabilizationTimeoutMs = 5_000L,
        ).also { activeVm = it }

        vm.onEvent(DetailsUiEvent.OnLoad)
        kotlinx.coroutines.delay(50)

        updates.emit(EnrichmentUpdate.RawData(rawResp))
        updates.emit(EnrichmentUpdate.LogoLoaded("https://img.test/logo.png"))
        updates.emit(EnrichmentUpdate.BackdropLoaded("https://img.test/backdrop.jpg"))
        rawResp.type = TvType.AnimeMovie
        updates.emit(
            EnrichmentUpdate.MetadataLoaded(
                tagline = "Settled Tagline",
                status = "RELEASED",
                studios = listOf("Studio A"),
                collName = null,
                collBg = null,
                seasons = null,
                episodes = 1,
                seasonsMetadata = null,
                lang = "ja",
                relDate = null,
                country = "JP",
                collItems = emptyList(),
                budget = null,
                revenue = null,
                networks = null,
                year = 2024,
                duration = 110,
                tags = null,
                actors = null,
            ),
        )
        kotlinx.coroutines.delay(50)

        assertTrue(vm.uiState.value.isLoading, "Screen must stay in LOADING while enrichment stabilizes")
        assertNull(vm.uiState.value.response)
        assertNull(vm.uiState.value.enrichedLogoUrl)

        updates.emit(EnrichmentUpdate.FullyEnriched)
        withTimeout(5_000) {
            vm.uiState.first { !it.isLoading && it.response != null }
        }

        val finalState = vm.uiState.value
        assertEquals(TvType.AnimeMovie, finalState.resolvedTvType)
        assertEquals("https://img.test/logo.png", finalState.enrichedLogoUrl)
        assertEquals("https://img.test/backdrop.jpg", finalState.enrichedBackdropUrl)
        assertEquals("Settled Tagline", finalState.enrichedTagline)
        assertEquals(EnrichmentPhase.Complete, finalState.enrichmentPhase)
        assertFalse(finalState.isEnriching)
        assertNull(finalState.selectedSeason)
    }

    @Test
    fun `loadDetails reveals buffered state on stabilization deadline when enrichment stalls`() = runBlocking {
        val updates = MutableSharedFlow<EnrichmentUpdate>(extraBufferCapacity = 16)
        val rawResp = testApi.newTvSeriesLoadResponse(
            "Slow Show",
            "https://details.example.com/slow/1",
            TvType.TvSeries,
            listOf(testApi.newEpisode("ep1") { season = 1; episode = 1 }),
        )
        val vm = DetailsViewModel(
            provider = testApi,
            url = "https://details.example.com/slow/1",
            enrichmentFlowProvider = { _, _, _, _, _, _ -> updates },
            stabilizationTimeoutMs = 120L,
        ).also { activeVm = it }

        vm.onEvent(DetailsUiEvent.OnLoad)
        kotlinx.coroutines.delay(40)
        updates.emit(EnrichmentUpdate.RawData(rawResp))
        updates.emit(EnrichmentUpdate.LogoLoaded("https://img.test/early-logo.png"))

        withTimeout(5_000) {
            vm.uiState.first { !it.isLoading && it.response != null }
        }
        assertTrue(vm.uiState.value.isEnriching)
        assertEquals("https://img.test/early-logo.png", vm.uiState.value.enrichedLogoUrl)

        updates.emit(EnrichmentUpdate.RatingsLoaded(tmdb = 8.7))
        kotlinx.coroutines.delay(40)
        assertNull(vm.uiState.value.enrichedTmdbRating, "Late updates remain buffered until FullyEnriched")

        updates.emit(EnrichmentUpdate.FullyEnriched)
        withTimeout(5_000) {
            vm.uiState.first { !it.isEnriching }
        }
        assertEquals(8.7, vm.uiState.value.enrichedTmdbRating)
        Unit
    }
}
