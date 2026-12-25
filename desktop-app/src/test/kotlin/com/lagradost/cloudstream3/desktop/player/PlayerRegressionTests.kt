package com.lagradost.cloudstream3.desktop.player

import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.desktop.domain.history.interactor.UpsertWatchHistory
import com.lagradost.cloudstream3.desktop.domain.history.repository.WatchHistoryRepository
import com.lagradost.cloudstream3.desktop.domain.player.interactor.SavePlaybackProgress
import com.lagradost.cloudstream3.desktop.metadata.RatingSource
import com.lagradost.cloudstream3.desktop.ui.VideoLaunchData
import com.lagradost.cloudstream3.desktop.ui.badges.BadgeManager
import com.lagradost.cloudstream3.desktop.ui.badges.StreamTechTagExtractor
import com.lagradost.cloudstream3.desktop.ui.badges.TechTagType
import com.lagradost.cloudstream3.desktop.ui.screens.details.EpisodeHistoryLookup
import com.lagradost.cloudstream3.desktop.ui.screens.player.EmbeddedPlayerViewModel
import com.lagradost.cloudstream3.desktop.ui.screens.player.LinkCache
import com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerScrapeCoordinator
import com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState
import com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerStreamScraper
import com.lagradost.cloudstream3.desktop.ui.screens.player.WatchHistoryCoordinator
import com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerPhase
import com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiState
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.WatchHistory
import com.lagradost.player.impl.proxy.HlsRewriter
import com.lagradost.player.impl.proxy.LocalStreamProxyState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class PlayerRegressionTests {

    private lateinit var tempDir: File
    private var prevDataDir: String? = null
    private lateinit var testScope: CoroutineScope

    private class FakeWatchHistoryRepository(
        private val upsertDelayMs: Long = 0L,
    ) : WatchHistoryRepository {
        private val store = ConcurrentHashMap<String, WatchHistory>()
        private val updates = MutableStateFlow(0)
        val recordedUpserts = CopyOnWriteArrayList<WatchHistory>()

        override fun subscribeAll(): Flow<List<WatchHistory>> =
            updates.map { store.values.toList() }

        override fun subscribeByParent(parentId: String): Flow<List<WatchHistory>> =
            updates.map { store.values.filter { it.parentId == parentId } }

        override suspend fun getByParent(parentId: String): List<WatchHistory> =
            store.values.filter { it.parentId == parentId }

        override suspend fun getByEpisode(parentId: String, episodeId: String): WatchHistory? =
            store[episodeId]

        override suspend fun upsert(history: WatchHistory, forceNotify: Boolean) {
            if (upsertDelayMs > 0L) delay(upsertDelayMs)
            val key = history.episodeId ?: history.parentId
            store[key] = history
            recordedUpserts.add(history)
            updates.value += 1
        }

        override suspend fun deleteByParent(parentId: String) {
            store.entries.removeIf { it.value.parentId == parentId }
        }

        override suspend fun deleteByEpisode(
            parentId: String,
            episodeId: String,
            season: Int?,
            episode: Int?,
            extraEpisodeIds: List<String>,
        ) {
            store.remove(episodeId)
            extraEpisodeIds.forEach { store.remove(it) }
        }

        override suspend fun deleteAll() {
            store.clear()
        }
    }

    @BeforeEach
    fun setup() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        tempDir = Files.createTempDirectory("cs_player_reg_test_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
        val testBadgesDir = File(tempDir, "badges").apply { mkdirs() }
        val defaultStyleDir = File(testBadgesDir, BadgeManager.DEFAULT_STYLE).apply { mkdirs() }
        listOf("hevc.png", "torbox.png").forEach { name ->
            File(defaultStyleDir, name).writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
        }
        listOf("rating_imdb.png", "rating_tmdb.png").forEach { name ->
            File(testBadgesDir, name).writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
        }
        File(testBadgesDir, "tracker_anilist.svg").writeText("<svg xmlns=\"http://www.w3.org/2000/svg\"/>")
        BadgeManager.badgesRootOverrideForTesting = testBadgesDir
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @AfterEach
    fun teardown() {
        BadgeManager.badgesRootOverrideForTesting = null
        testScope.cancel()
        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDir.deleteRecursively()
    }

    @Test
    fun `pending failover cannot replace a manually retried source`() = runBlocking {
        val first = newExtractorLink("Offline", "First", File(tempDir, "first.mkv").absolutePath, ExtractorLinkType.VIDEO)
        val second = newExtractorLink("Offline", "Second", File(tempDir, "second.mkv").absolutePath, ExtractorLinkType.VIDEO)
        val history = WatchHistory(
            parentId = "failover",
            showName = "Local video",
            showUrl = first.url,
            apiName = "Offline",
            posterUrl = null,
            episodeThumbnailUrl = null,
            screenshotUrl = null,
            episode = null,
            season = null,
            episodeId = first.url,
            position = 0L,
            duration = 0L,
        )
        val vm = EmbeddedPlayerViewModel(trackerSyncEngine = null, trackingRepository = null)
        try {
            vm.onEvent(PlayerUiEvent.OnInit(VideoLaunchData(
                links = listOf(first, second),
                initialIndex = 0,
                title = history.showName,
                subtitles = emptyList(),
                startPositionMs = 0L,
                history = history,
            )))
            vm.onEvent(PlayerUiEvent.OnLinkChange(first.url))
            vm.onEvent(PlayerUiEvent.OnPlaybackReady)
            assertTrue(vm.uiState.value.phase is PlayerPhase.Playing)
            vm.onEvent(PlayerUiEvent.OnPlaybackError(first.url, "HTTP 403"))
            assertTrue(vm.uiState.value.isLoadingPlayback)
            val previousAttempt = vm.uiState.value.reloadNonce
            vm.onEvent(PlayerUiEvent.OnLinkChange(first.url))
            assertEquals(previousAttempt + 1, vm.uiState.value.reloadNonce)
            vm.onEvent(PlayerUiEvent.OnPlaybackReady)
            delay(1_100)
            assertEquals(first.url, vm.uiState.value.activeLink?.url)
            assertTrue(vm.uiState.value.phase is PlayerPhase.Playing)
            assertFalse(vm.uiState.value.isLoadingPlayback)
        } finally {
            vm.dispose()
        }
    }

    @Test
    @Suppress("DEPRECATION_ERROR")
    fun `clicking Next Episode at 80 percent marks episode completed despite outgoing stale ticks`() = runBlocking {
        val fakeRepo = FakeWatchHistoryRepository(upsertDelayMs = 40L)
        val saveInteractor = SavePlaybackProgress(fakeRepo, UpsertWatchHistory(fakeRepo))
        var fakeClockMs = 1_000_000L

        val ep1File = File(tempDir, "ep1.mkv").apply { writeText("stub1") }
        val ep2File = File(tempDir, "ep2.mkv").apply { writeText("stub2") }

        val ep1 = Episode(data = ep1File.absolutePath, name = "Episode 1", season = 1, episode = 1)
        val ep2 = Episode(data = ep2File.absolutePath, name = "Episode 2", season = 1, episode = 2)
        val ep1Link = newExtractorLink("Offline", "Ep1", ep1File.absolutePath, ExtractorLinkType.VIDEO) {
            this.quality = Qualities.P1080.value
        }

        val initialHistory = WatchHistory(
            parentId = "offline_show_1",
            showName = "Sample Show",
            showUrl = ep1File.absolutePath,
            apiName = "Offline",
            posterUrl = null,
            episodeThumbnailUrl = null,
            screenshotUrl = null,
            episode = 1,
            season = 1,
            episodeId = ep1File.absolutePath,
            position = 0L,
            duration = 1440L,
        )

        val launchData = VideoLaunchData(
            links = listOf(ep1Link),
            initialIndex = 0,
            title = "Sample Show - S1E1",
            subtitles = emptyList(),
            startPositionMs = 0L,
            history = initialHistory,
            episodes = listOf(ep1, ep2),
        )

        val vm = EmbeddedPlayerViewModel(
            savePlaybackProgress = saveInteractor,
            trackerSyncEngine = null,
            trackingRepository = null,
            clockMs = { fakeClockMs },
        )

        try {
            vm.onEvent(PlayerUiEvent.OnInit(launchData))
            vm.onEvent(PlayerUiEvent.OnPlaybackReady)

            // Wait until phase becomes Playing
            repeat(40) {
                if (vm.uiState.value.phase is PlayerPhase.Playing) return@repeat
                delay(15)
            }
            assertTrue(vm.uiState.value.phase is PlayerPhase.Playing)

            vm.playerState._durationMs.value = 1_440_000L
            vm.playerState._isBuffering.value = false
            vm.playerState._isPaused.value = false

            // Simulate continuous genuine playback up to 1158s (~80.4%)
            for (sec in 0L..1158L step 3L) {
                fakeClockMs += 3_000L
                vm.playerState.updatePositionFromPlayer(sec * 1000L)
                delay(1)
            }
            // Wait for any periodic save around 80% before switching episode
            delay(120)

            // Click Next Episode right at 80.4% (below 85% auto-threshold, >= 80% Next-Episode threshold)
            vm.onEvent(PlayerUiEvent.OnLoadEpisode(ep2))

            // Simulate outgoing MPV ticks arriving right after OnLoadEpisode before engine stops
            vm.playerState.updatePositionFromPlayer(1163_000L)
            vm.playerState.updatePositionFromPlayer(1168_000L)

            repeat(50) {
                val saved = fakeRepo.getByEpisode("offline_show_1", ep1File.absolutePath)
                if (saved != null && saved.position == 1440L) return@repeat
                delay(25)
            }

            // Wait longer to confirm late async periodic jobs do NOT downgrade completed ep1 back below 1440s
            delay(200)
            val finalEp1History = fakeRepo.getByEpisode("offline_show_1", ep1File.absolutePath)
            assertNotNull(finalEp1History, "Episode 1 history must be persisted")
            assertEquals(1440L, finalEp1History!!.position, "Episode 1 at 80% Next Episode must remain completed (1440s)")
            assertTrue(UpsertWatchHistory.isWatched(finalEp1History.position, finalEp1History.duration))
        } finally {
            vm.dispose()
        }
    }

    @Test
    @Suppress("DEPRECATION_ERROR")
    fun `PlayerScrapeCoordinator invokes completion guard reset hook on online episode cache hit`() = runBlocking {
        val guardResetCount = AtomicInteger(0)
        var committedLaunch: VideoLaunchData? = null
        val ep1 = Episode(data = "https://cdn.example.invalid/ep1", name = "Ep 1", season = 1, episode = 1)
        val ep2 = Episode(data = "https://cdn.example.invalid/ep2", name = "Ep 2", season = 1, episode = 2)
        val ep2Link = newExtractorLink("SrcA", "1080p HEVC", "https://cdn.example.invalid/ep2.mkv", ExtractorLinkType.VIDEO) {
            this.quality = Qualities.P1080.value
        }

        val currentHistory = WatchHistory(
            parentId = "p0_SrcA_1",
            showName = "Sample Series",
            showUrl = "https://cdn.example.invalid/show",
            apiName = "SrcA",
            posterUrl = null,
            episodeThumbnailUrl = null,
            screenshotUrl = null,
            episode = 1,
            season = 1,
            episodeId = ep1.data,
            position = 900L,
            duration = 1440L,
        )
        val baseLaunch = VideoLaunchData(
            links = listOf(ep2Link),
            initialIndex = 0,
            title = "Sample Series - S1E1",
            subtitles = emptyList(),
            startPositionMs = 0L,
            history = currentHistory,
            episodes = listOf(ep1, ep2),
        )

        var state = PlayerUiState(
            launchData = baseLaunch,
            targetEpisodeData = ep2,
            phase = PlayerPhase.Scraping,
        )

        val testProvider = object : MainAPI() {
            override var name = "SrcA"
            override var mainUrl = "https://cdn.example.invalid"
        }
        LinkCache.set(ep2.data, listOf(ep2Link), emptyList())

        val coordinator = PlayerScrapeCoordinator(
            scope = testScope,
            scraper = PlayerStreamScraper(testScope),
            getState = { state },
            updateState = { updater -> state = state.updater() },
            updatePhase = { phase, failed ->
                state = state.copy(phase = phase, failedLinks = failed ?: state.failedLinks)
            },
            onPlaybackError = { _, _ -> },
            getScrapeFlowControl = { null },
            onNewEpisodeLaunchCommitted = { launch ->
                guardResetCount.incrementAndGet()
                committedLaunch = launch
            },
        )

        coordinator.startScrape(testProvider, ep2.data, baseLaunch, ep2).join()

        assertEquals(1, guardResetCount.get(), "Online episode switch must trigger completion guard reset")
        assertNotNull(committedLaunch)
        assertEquals(ep2.data, committedLaunch!!.history.episodeId)
    }

    @Test
    @Suppress("DEPRECATION_ERROR")
    fun `WatchHistoryCoordinator queues next episode at 85 percent auto-watched threshold`() = runBlocking {
        val fakeRepo = FakeWatchHistoryRepository()
        val saveInteractor = SavePlaybackProgress(fakeRepo, UpsertWatchHistory(fakeRepo))

        val ep1History = WatchHistory(
            parentId = "p0_test_99",
            showName = "Sample Show",
            showUrl = "https://cdn.example.invalid/show",
            apiName = "Test",
            posterUrl = null,
            episodeThumbnailUrl = null,
            screenshotUrl = null,
            episode = 1,
            season = 1,
            episodeId = "ep1",
            position = 850L,
            duration = 1000L,
        )
        val ep2 = Episode(data = "ep2", name = "Episode 2", season = 1, episode = 2)

        WatchHistoryCoordinator.saveWithNextEpisodeQueue(
            history = ep1History,
            hasNextEpisode = true,
            nextEpisode = ep2,
            saveProgress = saveInteractor,
            forceNotify = true,
            allowCompletion = true,
        )

        val savedEp1 = fakeRepo.getByEpisode("p0_test_99", "ep1")
        val queuedEp2 = fakeRepo.getByEpisode("p0_test_99", "ep2")
        assertNotNull(savedEp1)
        assertEquals(1000L, savedEp1!!.position, "85% automatic watch must normalize to 100% completed")
        assertNotNull(queuedEp2, "Completed episode at 85% must enqueue next episode")
    }

    @Test
    fun `MpvEventLoop transition guard suppresses outgoing stale samples until START_FILE`() {
        assertTrue(MpvEventLoop.shouldIgnoreSampleDuringTransition(waitingForReset = true, hasStartedCurrentFile = false))
        assertFalse(MpvEventLoop.shouldIgnoreSampleDuringTransition(waitingForReset = true, hasStartedCurrentFile = true))
        assertFalse(MpvEventLoop.shouldIgnoreSampleDuringTransition(waitingForReset = false, hasStartedCurrentFile = false))
    }

    @Test
    fun `PlayerState reset preserves persisted mute preference across episodes`() {
        DesktopDataStore.setKey(PlayerConfig.PREF_AUDIO_MUTED, true)
        val playerState = PlayerState()
        assertTrue(playerState.isMuted.value)

        playerState._positionMs.value = 123_000L
        playerState.reset()

        assertEquals(0L, playerState.positionMs.value)
        assertTrue(playerState.isMuted.value, "Reset must preserve persisted mute state")
    }

    @Test
    fun `StreamTechTagExtractor and BadgeManager resolve badges and fallback styles cleanly`() {
        val tags = StreamTechTagExtractor.extract(
            "[TB+] Movie.2025.2160p.REMUX.DV.HEVC.10bit.TrueHD.Atmos.7.1.Dual Audio.HIN.ENG",
        )
        val texts = tags.map { it.text }
        assertTrue("TorBox" in texts)
        assertTrue("REMUX" in texts)
        assertTrue("Dolby Vision" in texts)
        assertTrue("HEVC" in texts)
        assertTrue("10-bit" in texts)
        assertTrue("Atmos" in texts)
        assertTrue("TrueHD" in texts)
        assertTrue("7.1" in texts)
        assertTrue("Dual Audio" in texts)
        assertTrue("HIN" in texts)
        assertTrue("ENG" in texts)
        assertEquals(TechTagType.CODEC, tags.first { it.text == "HEVC" }.type)

        // Verify fallback from unknown style -> Badges-Black-White and real asset existence
        val fallbackUri = BadgeManager.getBadgeUri("hevc.png", style = "NonExistent-Custom-Style")
        assertNotNull(fallbackUri, "Missing style must fall back to default style badge URI")
        assertTrue(fallbackUri!!.startsWith("file:///"))

        assertNull(BadgeManager.getBadgeUri("definitely_missing_badge_asset_xyz.png"))

        val imdbUri = BadgeManager.getRootAssetUri("rating_imdb.png")
        val tmdbUri = BadgeManager.getRootAssetUri("rating_tmdb.png")
        val aniUri = BadgeManager.getRootAssetUri("tracker_anilist.svg")
        assertNotNull(imdbUri)
        assertNotNull(tmdbUri)
        assertNotNull(aniUri)
    }

    @Test
    @Suppress("DEPRECATION_ERROR")
    fun `PlayerSyncStateBuilder populates resolved techTags, pause ratingBadges and 85 percent seen threshold`() {
        val link = runBlocking {
            newExtractorLink(
            source = "SrcA",
            name = "[TB+] Sample.2160p.REMUX.HEVC.Atmos",
            url = "https://cdn.example.invalid/stream.mkv",
            type = ExtractorLinkType.VIDEO,
        ) {
            quality = Qualities.P2160.value
        }
        }
        val ep85 = Episode(data = "ep85", name = "Episode 85", season = 1, episode = 1)
        val ep80 = Episode(data = "ep80", name = "Episode 80", season = 1, episode = 2)

        val history = mapOf(
            "ep85" to WatchHistory(
                parentId = "p0_SrcA_1",
                showName = "Sample Show",
                showUrl = "https://cdn.example.invalid/show",
                apiName = "SrcA",
                posterUrl = null,
                episodeThumbnailUrl = null,
                screenshotUrl = null,
                episode = 1,
                season = 1,
                episodeId = "ep85",
                position = 850L,
                duration = 1000L,
            ),
            "ep80" to WatchHistory(
                parentId = "p0_SrcA_1",
                showName = "Sample Show",
                showUrl = "https://cdn.example.invalid/show",
                apiName = "SrcA",
                posterUrl = null,
                episodeThumbnailUrl = null,
                screenshotUrl = null,
                episode = 2,
                season = 1,
                episodeId = "ep80",
                position = 800L,
                duration = 1000L,
            ),
        )

        val metadataUpdate = PlayerSyncStateBuilder.buildMetadataUpdatePayload(
            plot = "Plot",
            year = 2025,
            tags = listOf("Drama"),
            contentRating = "TV-14",
            rating = 8.4,
            isProbing = true,
            isScraping = false,
            backdropUrl = null,
            logoUrl = null,
            currentLinkIndex = 0,
            failedLinks = emptyMap(),
            links = listOf(link),
            liveFileSize = 0L,
            providerName = "SrcA",
            episodes = listOf(ep85, ep80),
            currentEpisodeId = "ep85",
            currentEpisodeNumber = 1,
            currentSeasonNumber = 1,
            seriesPosterUrl = null,
            episodeHistoryLookup = EpisodeHistoryLookup(history),
            audioTracks = emptyList(),
            subtitleTracks = emptyList(),
            videoTracks = emptyList(),
            proxyAudioTracks = emptyList(),
            proxySubtitleTracks = emptyList(),
            proxyVideoTracks = emptyList(),
            autoFetchedSubtitleTracks = emptyList(),
            startPositionMs = 0L,
            title = "Sample Show",
            activeShader = "None",
            activeLazyVideoTrackUrl = null,
            activeLazyAudioTrackUrl = null,
            resolution = null,
            activeSubtitleOverrideEnabled = true,
            isLive = false,
            isAudioOnlyStream = false,
            isAudioMode = false,
            chapters = emptyList(),
            currentChapterIndex = -1,
            activeSkipInterval = null,
            skipIntervals = emptyList(),
            actors = emptyList(),
            isAnime = false,
            isExhausted = false,
            exhaustionReason = null,
            exhaustionDiagnostics = null,
            resolvedImdbId = "tt1234567",
            imdbScore = 8.6,
            tmdbScore = 8.2,
            anilistScore = 8.1,
            episodeScore = null,
            episodeRatingSource = null,
        )

        val syncState = metadataUpdate.value
        assertNotNull(syncState.badgesBaseUrl)
        val linkPayload = syncState.links.single()
        assertTrue(linkPayload.techTags.any { it.text == "TorBox" && it.badgeUrl?.startsWith("file:///") == true })
        assertTrue(linkPayload.techTags.any { it.text == "HEVC" && it.badgeUrl?.startsWith("file:///") == true })

        assertEquals(listOf("imdb", "tmdb", "anilist"), syncState.ratingBadges.map { it.source })
        assertEquals("81%", syncState.ratingBadges.last().scoreText)
        assertTrue(syncState.ratingBadges.all { it.iconUrl?.startsWith("file:///") == true })

        // Verify episode watched threshold alignment at 85% vs 80%
        assertTrue(syncState.episodes[0].isSeen, "Episode at 85% should be marked seen")
        assertFalse(syncState.episodes[1].isSeen, "Episode at 80% before explicit Next Episode flush should remain in-progress")
    }

    @Test
    fun `PlayerState syncFinalPositionAtEof clears pending seek lock and accepts near-EOF position`() {
        val state = PlayerState()
        state._durationMs.value = 1_440_000L
        state.notifySeekTo(1_200_000L)

        // A synthetic near-EOF tick cannot acknowledge a seek to the middle.
        state.updatePositionFromPlayer(1_439_000L)
        assertEquals(1_200_000L, state.positionMs.value)
        assertEquals(1_200_000L, state.targetSeekMs)

        // syncFinalPositionAtEof force-clears seek lock even for arbitrary clamped coordinates
        state.notifySeekTo(900_000L)
        state.syncFinalPositionAtEof(posMs = 1_438_500L, durMs = 1_440_000L)
        assertEquals(-1L, state.targetSeekMs)
        assertEquals(1_438_500L, state.positionMs.value)
        assertEquals(1_440_000L, state.durationMs.value)
    }

    @Test
    @Suppress("DEPRECATION_ERROR")
    fun `EmbeddedPlayerViewModel completes short-episode EOF despite longer series metadata and does not delete prior history on 0ms error`() = runBlocking {
        val fakeRepo = FakeWatchHistoryRepository()
        val saveInteractor = SavePlaybackProgress(fakeRepo, UpsertWatchHistory(fakeRepo))
        var fakeClockMs = 2_000_000L

        val parentId = "p0_SrcA_999"
        val ep1File = File(tempDir, "ep1_eof.mkv").apply { writeText("stub1") }
        val ep2File = File(tempDir, "ep2_eof.mkv").apply { writeText("stub2") }

        val ep1 = Episode(data = ep1File.absolutePath, name = "Episode 1", season = 1, episode = 1)
        val ep2 = Episode(data = ep2File.absolutePath, name = "Episode 2", season = 1, episode = 2)
        val ep1Link = newExtractorLink("Offline", "Ep1", ep1File.absolutePath, ExtractorLinkType.VIDEO) {
            this.quality = Qualities.P1080.value
        }

        // Pre-existing completed Ep 1 row in DesktopDataStore must survive a failed load on Ep 2 at 0ms
        DesktopDataStore.setLastWatched(
            WatchHistory(
                parentId = parentId,
                showName = "Sample Show",
                showUrl = "https://cdn.example.invalid/show",
                apiName = "Offline",
                posterUrl = null,
                episodeThumbnailUrl = null,
                screenshotUrl = null,
                episode = 1,
                season = 1,
                episodeId = ep1.data,
                position = 600L,
                duration = 600L,
            ),
            forceNotify = true,
        )

        val mockSeriesResponse = com.lagradost.cloudstream3.TvSeriesLoadResponse(
            name = "Sample Show",
            url = "https://cdn.example.invalid/show",
            apiName = "Offline",
            type = com.lagradost.cloudstream3.TvType.TvSeries,
            episodes = listOf(ep1, ep2),
            duration = 60, // Show metadata says 60m while Ep 1 stream is 10m (600s)
        )

        val launchData = VideoLaunchData(
            links = listOf(ep1Link),
            initialIndex = 0,
            title = "Sample Show - S1E1",
            subtitles = emptyList(),
            startPositionMs = 0L,
            history = WatchHistory(
                parentId = parentId,
                showName = "Sample Show",
                showUrl = "https://cdn.example.invalid/show",
                apiName = "Offline",
                posterUrl = null,
                episodeThumbnailUrl = null,
                screenshotUrl = null,
                episode = 1,
                season = 1,
                episodeId = ep1.data,
                position = 0L,
                duration = 0L,
            ),
            loadResponse = mockSeriesResponse,
            episodes = listOf(ep1, ep2),
        )

        val vm = EmbeddedPlayerViewModel(
            savePlaybackProgress = saveInteractor,
            trackerSyncEngine = null,
            trackingRepository = null,
            clockMs = { fakeClockMs },
        )

        val receivedEffects = CopyOnWriteArrayList<com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiEffect>()
        val effectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.effectFlow.collect { receivedEffects.add(it) }
        }

        try {
            vm.onEvent(PlayerUiEvent.OnInit(launchData))
            vm.onEvent(PlayerUiEvent.OnPlaybackReady)
            repeat(40) {
                if (vm.uiState.value.phase is PlayerPhase.Playing) return@repeat
                delay(15)
            }
            assertTrue(vm.uiState.value.phase is PlayerPhase.Playing)

            vm.playerState._durationMs.value = 600_000L
            vm.playerState._isBuffering.value = false
            vm.playerState._isPaused.value = false

            // Watch 200s -> skip -> reach EOF at 592s/600s
            for (sec in 0L..200L step 4L) {
                fakeClockMs += 1_000L
                vm.playerState.updatePositionFromPlayer(sec * 1000L)
                delay(1)
            }
            vm.playerState.syncFinalPositionAtEof(posMs = 592_000L, durMs = 600_000L)
            vm.onEvent(PlayerUiEvent.OnPlaybackFinished)

            repeat(50) {
                val saved = fakeRepo.getByEpisode(parentId, ep1.data)
                val queued = fakeRepo.getByEpisode(parentId, ep2.data)
                val hasEndedEffect = receivedEffects.any {
                    it is com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiEffect.ShowVideoEnded
                }
                if (saved != null && saved.position == 600L && queued != null && hasEndedEffect) return@repeat
                delay(25)
            }
            val savedEp1 = fakeRepo.getByEpisode(parentId, ep1.data)
            assertNotNull(savedEp1)
            assertEquals(600L, savedEp1!!.position, "EOF with skipped section and differing series average duration must mark completed")
            assertNotNull(fakeRepo.getByEpisode(parentId, ep2.data), "Completed ep1 must queue ep2")
            assertTrue(
                receivedEffects.any { it is com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiEffect.ShowVideoEnded },
                "Verified EOF completion must emit ShowVideoEnded effect",
            )

            // Drive all retries to Exhausted at 0ms -> prior DesktopDataStore ep1 row must stay intact
            vm.playerState.reset()
            repeat(3) {
                if (vm.uiState.value.phase !is PlayerPhase.Exhausted) {
                    vm.onEvent(PlayerUiEvent.OnPlaybackError(ep1Link.url, "Dead link"))
                    delay(20)
                }
            }
            assertTrue(vm.uiState.value.phase is PlayerPhase.Exhausted)
            assertNotNull(
                DesktopDataStore.getEpisodeWatched(parentId, ep1.data),
                "Failing playback at 0ms must never delete existing series watch history",
            )
        } finally {
            effectJob.cancel()
            vm.dispose()
        }
    }

    @Test
    @Suppress("DEPRECATION_ERROR")
    fun `EmbeddedPlayerViewModel completes a scrubbed-to-end episode on genuine EOF and keeps it completed after Next Episode`() = runBlocking {
        val fakeRepo = FakeWatchHistoryRepository()
        val saveInteractor = SavePlaybackProgress(fakeRepo, UpsertWatchHistory(fakeRepo))
        var fakeClockMs = 3_000_000L

        val parentId = "p0_Offline_scrub_eof"
        val ep1File = File(tempDir, "ep1_scrub_eof.mkv").apply { writeText("stub1") }
        val ep2File = File(tempDir, "ep2_scrub_eof.mkv").apply { writeText("stub2") }

        val ep1 = Episode(data = ep1File.absolutePath, name = "Episode 1", season = 1, episode = 1)
        val ep2 = Episode(data = ep2File.absolutePath, name = "Episode 2", season = 1, episode = 2)
        val ep1Link = newExtractorLink("Offline", "Ep1", ep1File.absolutePath, ExtractorLinkType.VIDEO) {
            this.quality = Qualities.P1080.value
        }

        val launchData = VideoLaunchData(
            links = listOf(ep1Link),
            initialIndex = 0,
            title = "Sample Show - S1E1",
            subtitles = emptyList(),
            startPositionMs = 0L,
            history = WatchHistory(
                parentId = parentId,
                showName = "Sample Show",
                showUrl = "https://cdn.example.invalid/show",
                apiName = "Offline",
                posterUrl = null,
                episodeThumbnailUrl = null,
                screenshotUrl = null,
                episode = 1,
                season = 1,
                episodeId = ep1.data,
                position = 0L,
                duration = 0L,
            ),
            episodes = listOf(ep1, ep2),
        )

        val vm = EmbeddedPlayerViewModel(
            savePlaybackProgress = saveInteractor,
            trackerSyncEngine = null,
            trackingRepository = null,
            clockMs = { fakeClockMs },
        )

        val receivedEffects = CopyOnWriteArrayList<com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiEffect>()
        val effectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.effectFlow.collect { receivedEffects.add(it) }
        }

        try {
            vm.onEvent(PlayerUiEvent.OnInit(launchData))
            vm.onEvent(PlayerUiEvent.OnPlaybackReady)
            repeat(40) {
                if (vm.uiState.value.phase is PlayerPhase.Playing) return@repeat
                delay(15)
            }
            assertTrue(vm.uiState.value.phase is PlayerPhase.Playing)

            vm.playerState._durationMs.value = 3_033_216L
            vm.playerState._isBuffering.value = false
            vm.playerState._isPaused.value = false

            // A few seconds at the start, then scrub to ~99% and play the final stretch to a real EOF
            for (sec in 0L..5L) {
                fakeClockMs += 1_000L
                vm.playerState.updatePositionFromPlayer(sec * 1000L)
                delay(1)
            }
            vm.playerState.notifySeekTo(2998_000L)
            for (sec in 2999L..3028L) {
                fakeClockMs += 1_000L
                vm.playerState.updatePositionFromPlayer(sec * 1000L)
                delay(1)
            }

            vm.playerState.syncFinalPositionAtEof(posMs = 3_028_150L, durMs = 3_033_216L)
            vm.onEvent(PlayerUiEvent.OnPlaybackFinished)

            repeat(50) {
                val saved = fakeRepo.getByEpisode(parentId, ep1.data)
                val queued = fakeRepo.getByEpisode(parentId, ep2.data)
                val hasEndedEffect = receivedEffects.any {
                    it is com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiEffect.ShowVideoEnded
                }
                if (saved != null && saved.position == 3033L && queued != null && hasEndedEffect) return@repeat
                delay(25)
            }
            val savedEp1 = fakeRepo.getByEpisode(parentId, ep1.data)
            assertNotNull(savedEp1)
            assertEquals(3033L, savedEp1!!.position, "Genuine EOF after scrubbing to the end must mark the episode watched instead of clamping it to 75%")
            assertNotNull(fakeRepo.getByEpisode(parentId, ep2.data), "Completed ep1 must queue ep2")
            assertTrue(
                receivedEffects.any { it is com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiEffect.ShowVideoEnded },
                "Verified EOF must emit ShowVideoEnded so auto-next can run",
            )

            // Head to the next episode: the outgoing flush must not downgrade ep1 back to a partial position
            vm.onEvent(PlayerUiEvent.OnLoadEpisode(ep2))
            delay(300)
            assertEquals(3033L, fakeRepo.getByEpisode(parentId, ep1.data)?.position, "Next Episode must not downgrade the completed ep1")
        } finally {
            effectJob.cancel()
            vm.dispose()
        }
    }

    @Test
    @Suppress("DEPRECATION_ERROR")
    fun `EmbeddedPlayerViewModel marks ep1 completed on pre-roll OnLoadNextEpisode after skipped sections and completes short unnumbered series episode`() = runBlocking {
        val fakeRepo = FakeWatchHistoryRepository()
        val saveInteractor = SavePlaybackProgress(fakeRepo, UpsertWatchHistory(fakeRepo))
        var fakeClockMs = 4_000_000L

        val parentId = "p0_Offline_preroll_next"
        val ep1File = File(tempDir, "ep1_preroll.mkv").apply { writeText("stub1") }
        val ep2File = File(tempDir, "ep2_preroll.mkv").apply { writeText("stub2") }

        val ep1 = Episode(data = ep1File.absolutePath, name = "Episode 1", season = 1, episode = 1)
        val ep2 = Episode(data = ep2File.absolutePath, name = "Special", season = 1, episode = null)
        val ep1Link = newExtractorLink("Offline", "Ep1", ep1File.absolutePath, ExtractorLinkType.VIDEO) {
            this.quality = Qualities.P1080.value
        }
        val seriesResponse = com.lagradost.cloudstream3.TvSeriesLoadResponse(
            name = "Sample Show",
            url = "https://cdn.example.invalid/show_preroll",
            apiName = "Offline",
            type = com.lagradost.cloudstream3.TvType.TvSeries,
            episodes = listOf(ep1, ep2),
        )

        val launchData = VideoLaunchData(
            links = listOf(ep1Link),
            initialIndex = 0,
            title = "Sample Show - S1E1",
            subtitles = emptyList(),
            startPositionMs = 0L,
            history = WatchHistory(
                parentId = parentId,
                showName = "Sample Show",
                showUrl = "https://cdn.example.invalid/show_preroll",
                apiName = "Offline",
                posterUrl = null,
                episodeThumbnailUrl = null,
                screenshotUrl = null,
                episode = 1,
                season = 1,
                episodeId = ep1.data,
                position = 0L,
                duration = 0L,
            ),
            loadResponse = seriesResponse,
            episodes = listOf(ep1, ep2),
        )

        val vm = EmbeddedPlayerViewModel(
            savePlaybackProgress = saveInteractor,
            trackerSyncEngine = null,
            trackingRepository = null,
            clockMs = { fakeClockMs },
        )

        try {
            vm.onEvent(PlayerUiEvent.OnInit(launchData))
            vm.onEvent(PlayerUiEvent.OnPlaybackReady)
            repeat(40) {
                if (vm.uiState.value.phase is PlayerPhase.Playing) return@repeat
                delay(15)
            }
            assertTrue(vm.uiState.value.phase is PlayerPhase.Playing)

            vm.playerState._durationMs.value = 1_440_000L
            vm.playerState._isBuffering.value = false
            vm.playerState._isPaused.value = false

            // Skip OP/recap, watch 180s -> jump to final stretch -> Up Next pre-roll fires OnLoadNextEpisode 12s before EOF
            for (sec in 90L..180L step 3L) {
                fakeClockMs += 1_000L
                vm.playerState.updatePositionFromPlayer(sec * 1000L)
                delay(1)
            }
            vm.playerState.notifySeekTo(1_395_000L)
            for (sec in 1396L..1428L) {
                fakeClockMs += 1_000L
                vm.playerState.updatePositionFromPlayer(sec * 1000L)
                delay(1)
            }

            vm.onEvent(PlayerUiEvent.OnLoadNextEpisode)

            var waitedMs = 0
            while (waitedMs < 5_000) {
                val savedEp1 = fakeRepo.getByEpisode(parentId, ep1.data)
                if (savedEp1 != null && savedEp1.position == 1440L) break
                delay(25)
                waitedMs += 25
            }
            val savedEp1 = fakeRepo.getByEpisode(parentId, ep1.data)
            assertNotNull(savedEp1)
            assertEquals(1440L, savedEp1!!.position, "Pre-roll OnLoadNextEpisode must mark ep1 completed instead of clamping to 75%")

            // Unnumbered series episode (episode == null) under 900s (e.g. 420s special) must also complete at EOF
            var launchWaitMs = 0
            while (launchWaitMs < 5_000 && vm.uiState.value.launchData?.history?.episodeId != ep2.data) {
                delay(15)
                launchWaitMs += 15
            }
            vm.onEvent(PlayerUiEvent.OnPlaybackReady)
            var playingWaitMs = 0
            while (playingWaitMs < 5_000 && vm.uiState.value.phase !is PlayerPhase.Playing) {
                delay(15)
                playingWaitMs += 15
            }
            assertTrue(vm.uiState.value.phase is PlayerPhase.Playing)
            vm.playerState._durationMs.value = 420_000L
            vm.playerState._isBuffering.value = false
            vm.playerState._isPaused.value = false
            for (sec in 0L..120L step 3L) {
                fakeClockMs += 1_000L
                vm.playerState.updatePositionFromPlayer(sec * 1000L)
                delay(1)
            }
            vm.playerState.syncFinalPositionAtEof(posMs = 416_000L, durMs = 420_000L)
            vm.onEvent(PlayerUiEvent.OnPlaybackFinished)

            var ep2WaitMs = 0
            while (ep2WaitMs < 5_000) {
                val savedEp2 = fakeRepo.getByEpisode(parentId, ep2.data)
                if (savedEp2 != null && savedEp2.position == 420L) break
                delay(25)
                ep2WaitMs += 25
            }
            val savedEp2 = fakeRepo.getByEpisode(parentId, ep2.data)
            assertNotNull(savedEp2)
            assertEquals(420L, savedEp2!!.position, "Unnumbered series episode (episode == null) under 900s must not use movie min duration floor")
        } finally {
            vm.dispose()
        }
    }

    @Test
    fun `MpvEventLoop resolveRuntimeLiveState rejects VOD heuristics and follows protocol truth`() {
        assertFalse(
            MpvEventLoop.resolveRuntimeLiveState(
                currentLive = false,
                hasStartedFile = false,
                hasEverPlayed = false,
                posSec = 0.0,
                durSec = 0.0,
                isSeekable = false,
                manifestLive = null,
            ),
            "Initial probing before file starts must not be flagged live",
        )
        assertFalse(
            MpvEventLoop.resolveRuntimeLiveState(
                currentLive = false,
                hasStartedFile = true,
                hasEverPlayed = true,
                posSec = 0.5,
                durSec = 0.0,
                isSeekable = false,
                manifestLive = null,
            ),
            "Early playback <= 1s with transient duration=0 must not be flagged live",
        )
        assertFalse(
            MpvEventLoop.resolveRuntimeLiveState(
                currentLive = false,
                hasStartedFile = true,
                hasEverPlayed = true,
                posSec = 10.0,
                durSec = 3337.0,
                isSeekable = true,
                manifestLive = null,
            ),
            "Finite-duration seekable VOD must remain VOD",
        )
        assertFalse(
            MpvEventLoop.resolveRuntimeLiveState(
                currentLive = false,
                hasStartedFile = true,
                hasEverPlayed = true,
                posSec = 10.0,
                durSec = 3337.0,
                isSeekable = false,
                manifestLive = null,
            ),
            "Unseekable finite MKV must remain VOD",
        )
        assertTrue(
            MpvEventLoop.resolveRuntimeLiveState(
                currentLive = false,
                hasStartedFile = true,
                hasEverPlayed = true,
                posSec = 2.5,
                durSec = 0.0,
                isSeekable = false,
                manifestLive = null,
            ),
            "Active unseekable stream with no duration past 1s must be detected as live",
        )
        assertFalse(
            MpvEventLoop.resolveRuntimeLiveState(
                currentLive = true,
                hasStartedFile = true,
                hasEverPlayed = true,
                posSec = 3.0,
                durSec = 1800.0,
                isSeekable = false,
                manifestLive = null,
            ),
            "Live state must clear once demuxer reports finite duration",
        )
        assertFalse(
            MpvEventLoop.resolveRuntimeLiveState(
                currentLive = true,
                hasStartedFile = true,
                hasEverPlayed = true,
                posSec = 5.0,
                durSec = 0.0,
                isSeekable = false,
                manifestLive = false,
            ),
            "VOD HLS manifest flag must override runtime fallback",
        )
        assertTrue(
            MpvEventLoop.resolveRuntimeLiveState(
                currentLive = false,
                hasStartedFile = true,
                hasEverPlayed = true,
                posSec = 5.0,
                durSec = 120.0,
                isSeekable = true,
                manifestLive = true,
            ),
            "Live HLS manifest flag must take precedence even with DVR window",
        )
    }

    @Test
    @Suppress("DEPRECATION_ERROR")
    fun `episode titles containing Live do not skew seekability rank or falsify HLS live state`(): Unit = runBlocking {
        val vodWithLiveInTitle = newExtractorLink(
            source = "TestSource",
            name = "2160p | Live Free and Die",
            url = "https://cdn.example.invalid/Example.Show.S02E03.Live.Free.and.Die.2160p.mkv?response-content-disposition=attachment%3B%20filename%3D%22Live.Free.and.Die.mkv%22",
            type = ExtractorLinkType.VIDEO,
        ) {
            this.quality = Qualities.P2160.value
        }
        assertEquals(
            1,
            QualityDataHelper.getSeekabilityRank(vodWithLiveInTitle),
            "Progressive MKV containing 'Live' in title/URL must keep VOD rank 1",
        )

        LocalStreamProxyState.reset()
        try {
            val vodPlaylist = """
                #EXTM3U
                #EXT-X-VERSION:3
                #EXT-X-TARGETDURATION:6
                #EXTINF:6.0,
                seg0.ts
                #EXT-X-ENDLIST
            """.trimIndent()
            HlsRewriter.rewriteM3u8(
                content = vodPlaylist,
                baseUrl = "https://cdn.example.invalid/live_free_and_die/index.m3u8",
                sessionId = "sess-vod",
                tracksListener = LocalStreamProxyState,
            )
            assertEquals(false, LocalStreamProxyState.isManifestLive.value)

            val eventPlaylist = """
                #EXTM3U
                #EXT-X-VERSION:3
                #EXT-X-PLAYLIST-TYPE:EVENT
                #EXT-X-TARGETDURATION:6
                #EXTINF:6.0,
                seg0.ts
            """.trimIndent()
            HlsRewriter.rewriteM3u8(
                content = eventPlaylist,
                baseUrl = "https://cdn.example.invalid/stream/event.m3u8",
                sessionId = "sess-live",
                tracksListener = LocalStreamProxyState,
            )
            assertEquals(true, LocalStreamProxyState.isManifestLive.value)
        } finally {
            LocalStreamProxyState.reset()
        }
    }

    @Test
    fun `initial buffer gate holds playback ready until 5s buffered and VO configured`() {
        assertFalse(
            MpvEventLoop.isInitialBufferReady(
                hasStartedFile = true,
                waitingForReset = false,
                pausedForCache = false,
                demuxerCacheSec = 1.8,
                posSec = 0.0,
                durSec = 1800.0,
                cacheEof = false,
                voConfigured = true,
                isAudioOnly = false,
                isPausedByUser = false,
                isLive = false,
            ),
            "Should stay in probing until at least 5.0s of VOD footage is buffered",
        )

        assertFalse(
            MpvEventLoop.isInitialBufferReady(
                hasStartedFile = true,
                waitingForReset = false,
                pausedForCache = true,
                demuxerCacheSec = 5.2,
                posSec = 0.0,
                durSec = 1800.0,
                cacheEof = false,
                voConfigured = true,
                isAudioOnly = false,
                isPausedByUser = false,
                isLive = false,
            ),
            "Should wait while mpv reports paused-for-cache=yes",
        )

        assertFalse(
            MpvEventLoop.isInitialBufferReady(
                hasStartedFile = true,
                waitingForReset = false,
                pausedForCache = false,
                demuxerCacheSec = 5.5,
                posSec = 0.0,
                durSec = 1800.0,
                cacheEof = false,
                voConfigured = false,
                isAudioOnly = false,
                isPausedByUser = false,
                isLive = false,
            ),
            "Video stream should wait for initial VO configuration / decoded frame",
        )

        assertTrue(
            MpvEventLoop.isInitialBufferReady(
                hasStartedFile = true,
                waitingForReset = false,
                pausedForCache = false,
                demuxerCacheSec = 5.0,
                posSec = 0.0,
                durSec = 1800.0,
                cacheEof = false,
                voConfigured = true,
                isAudioOnly = false,
                isPausedByUser = false,
                isLive = false,
            ),
            "Should clear gate once 5.0s is buffered and VO is configured",
        )

        assertTrue(
            MpvEventLoop.isInitialBufferReady(
                hasStartedFile = true,
                waitingForReset = false,
                pausedForCache = false,
                demuxerCacheSec = 2.1,
                posSec = 0.0,
                durSec = 2.4,
                cacheEof = true,
                voConfigured = true,
                isAudioOnly = false,
                isPausedByUser = false,
                isLive = false,
            ),
            "Short clip reaching demuxer EOF under 5s must still start playback cleanly",
        )

        assertTrue(
            MpvEventLoop.isDemuxerCacheEof("""{"cache-duration":2.1,"eof":true,"underrun":false}"""),
        )
        assertFalse(
            MpvEventLoop.isDemuxerCacheEof("""{"cache-duration":2.1,"eof":false}"""),
        )
    }

    @Test
    fun `EmbeddedPlayerViewModel honors full playing retry budget across reconnects`() = runBlocking {
        val fakeRepo = FakeWatchHistoryRepository()
        val saveInteractor = SavePlaybackProgress(fakeRepo)
        val linkFile = File(tempDir, "retry_test.mkv").apply { writeText("stub") }
        val epLink = newExtractorLink("Offline", "Main", linkFile.absolutePath, ExtractorLinkType.VIDEO) {
            this.quality = Qualities.P1080.value
        }
        val launchData = VideoLaunchData(
            links = listOf(epLink),
            initialIndex = 0,
            title = "Retry Test",
            subtitles = emptyList(),
            startPositionMs = 0L,
            history = WatchHistory(
                parentId = "retry-parent",
                showName = "Retry Test",
                showUrl = "https://cdn.example.invalid/retry",
                apiName = "Offline",
                posterUrl = null,
                episodeThumbnailUrl = null,
                screenshotUrl = null,
                episode = 1,
                season = 1,
                episodeId = "retry-ep-1",
                position = 0L,
                duration = 0L,
            ),
        )
        val vm = EmbeddedPlayerViewModel(
            savePlaybackProgress = saveInteractor,
            trackerSyncEngine = null,
            trackingRepository = null,
        )
        try {
            vm.onEvent(PlayerUiEvent.OnInit(launchData))
            vm.onEvent(PlayerUiEvent.OnPlaybackReady)
            repeat(40) {
                if (vm.uiState.value.phase is PlayerPhase.Playing) return@repeat
                delay(15)
            }
            assertTrue(vm.uiState.value.phase is PlayerPhase.Playing)
            vm.playerState._durationMs.value = 1_800_000L
            vm.playerState.syncFinalPositionAtEof(600_000L, 1_800_000L)

            vm.onEvent(PlayerUiEvent.OnPlaybackError(epLink.url, "Seek failed: HTTP 403 Forbidden"))
            repeat(40) {
                val ph = vm.uiState.value.phase
                if (ph is PlayerPhase.Probing && ph.isRetry && vm.uiState.value.reloadNonce == 1) return@repeat
                delay(15)
            }
            val firstRetry = vm.uiState.value.phase as PlayerPhase.Probing
            assertTrue(firstRetry.isRetry)
            assertEquals(1, vm.uiState.value.reloadNonce)
            assertEquals(600_000L, vm.uiState.value.launchData?.startPositionMs)

            // A second failure while the first reconnect probe is still active must
            // still consume the 2nd playing retry rather than exhausting after 1 try.
            vm.onEvent(PlayerUiEvent.OnPlaybackError(epLink.url, "Seek failed: HTTP 403 Forbidden"))
            repeat(40) {
                val ph = vm.uiState.value.phase
                if (ph is PlayerPhase.Probing && ph.isRetry && vm.uiState.value.reloadNonce == 2) return@repeat
                delay(15)
            }
            val secondRetry = vm.uiState.value.phase as PlayerPhase.Probing
            assertTrue(secondRetry.isRetry)
            assertEquals(2, vm.uiState.value.reloadNonce)

            // Only after exhausting MAX_PLAYING_RETRIES (2) should single-link playback exhaust.
            vm.onEvent(PlayerUiEvent.OnPlaybackError(epLink.url, "Seek failed: HTTP 403 Forbidden"))
            repeat(40) {
                if (vm.uiState.value.phase is PlayerPhase.Exhausted) return@repeat
                delay(15)
            }
            assertTrue(vm.uiState.value.phase is PlayerPhase.Exhausted)
        } finally {
            vm.dispose()
        }
    }
}
