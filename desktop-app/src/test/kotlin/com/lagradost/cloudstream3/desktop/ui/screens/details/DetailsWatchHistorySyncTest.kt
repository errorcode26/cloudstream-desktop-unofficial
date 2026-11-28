package com.lagradost.cloudstream3.desktop.ui.screens.details

import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.data.tracking.TrackingRepositoryImpl
import com.lagradost.cloudstream3.desktop.domain.bookmarks.interactor.GetBookmarks
import com.lagradost.cloudstream3.desktop.domain.bookmarks.repository.BookmarksRepository
import com.lagradost.cloudstream3.desktop.domain.history.interactor.GetWatchHistory
import com.lagradost.cloudstream3.desktop.domain.history.interactor.RemoveWatchHistory
import com.lagradost.cloudstream3.desktop.domain.history.interactor.UpsertWatchHistory
import com.lagradost.cloudstream3.desktop.domain.history.repository.WatchHistoryRepository
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiState
import com.lagradost.common.storage.DesktopBookmark
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.DesktopWatchHistoryStore
import com.lagradost.common.storage.WatchHistory
import com.lagradost.player.impl.PlayerLinkHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

@OptIn(ExperimentalCoroutinesApi::class)
class DetailsWatchHistorySyncTest {

    private lateinit var tempDir: File
    private var prevDataDir: String? = null
    private val trackedCacheUrls = mutableListOf<String>()

    private class FakeWatchHistoryRepository : WatchHistoryRepository {
        private val store = ConcurrentHashMap<String, WatchHistory>()
        private val updates = MutableStateFlow(0)

        private fun rowKey(history: WatchHistory): String =
            "${history.parentId}::${history.episodeId ?: "s${history.season ?: -1}e${history.episode ?: -1}"}"

        override fun subscribeAll(): Flow<List<WatchHistory>> =
            updates.map { store.values.toList() }

        override fun subscribeByParent(parentId: String): Flow<List<WatchHistory>> =
            updates.map { store.values.filter { it.parentId == parentId } }

        override suspend fun getByParent(parentId: String): List<WatchHistory> =
            store.values.filter { it.parentId == parentId }

        override suspend fun getByEpisode(parentId: String, episodeId: String): WatchHistory? =
            store.values.firstOrNull { it.parentId == parentId && it.episodeId == episodeId }

        override suspend fun upsert(history: WatchHistory, forceNotify: Boolean) {
            store[rowKey(history)] = history
            updates.value += 1
        }

        override suspend fun deleteByParent(parentId: String) {
            store.entries.removeIf { it.value.parentId == parentId }
            updates.value += 1
        }

        override suspend fun deleteByEpisode(
            parentId: String,
            episodeId: String,
            season: Int?,
            episode: Int?,
            extraEpisodeIds: List<String>,
        ) {
            val targets = (extraEpisodeIds + episodeId).filter { it.isNotBlank() }.toSet()
            store.entries.removeIf { (_, row) ->
                row.parentId == parentId && (
                    row.episodeId in targets ||
                        (season != null && episode != null && row.season == season && row.episode == episode)
                    )
            }
            updates.value += 1
        }

        override suspend fun deleteAll() {
            store.clear()
            updates.value += 1
        }
    }

    private class FakeBookmarksRepository : BookmarksRepository {
        private val flow = MutableStateFlow<Map<String, DesktopBookmark>>(emptyMap())
        override fun subscribeAll(): StateFlow<Map<String, DesktopBookmark>> = flow
        override suspend fun getAll(): List<DesktopBookmark> = flow.value.values.toList()
        override suspend fun getById(id: String): DesktopBookmark? = flow.value[id]
        override suspend fun isBookmarked(id: String): Boolean = flow.value.containsKey(id)
        override suspend fun addBookmark(bookmark: DesktopBookmark) {
            flow.value = flow.value + (bookmark.id to bookmark)
        }
        override suspend fun removeBookmark(id: String) {
            flow.value = flow.value - id
        }
    }

    @BeforeEach
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        prevDataDir = System.getProperty("cloudstream.data.dir")
        tempDir = Files.createTempDirectory("cs_details_sync_test_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
        EnrichedDetailsCache.clear()
        trackedCacheUrls.clear()
    }

    @AfterEach
    fun teardown() {
        trackedCacheUrls.forEach { DetailsCache.remove(it) }
        trackedCacheUrls.clear()
        EnrichedDetailsCache.clear()
        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDir.deleteRecursively()
        Dispatchers.resetMain()
    }

    @Test
    @Suppress("DEPRECATION_ERROR", "DEPRECATION")
    fun `resolveCandidateParentIds covers provider fallback canonical response and legacy ids`() {
        val canonicalUrl = "https://source.example.invalid/series/42"
        val fallbackUrl = "https://router.example.invalid/item/99"
        val ep1 = Episode(data = "ep-42-1", name = "Ep 1", season = 1, episode = 1)
        val response = TvSeriesLoadResponse(
            name = "Cross Provider Show",
            url = canonicalUrl,
            apiName = "SourcePlugin",
            type = TvType.TvSeries,
            episodes = listOf(ep1),
        )

        val candidates = DetailsWatchCoordinator.resolveCandidateParentIds(
            providerName = "MetaPlugin",
            data = response,
            fallbackUrl = fallbackUrl,
        )

        assertTrue(candidates.contains(DesktopWatchHistoryStore.watchHistoryId("SourcePlugin", canonicalUrl)))
        assertTrue(candidates.contains(DesktopWatchHistoryStore.watchHistoryId("MetaPlugin", canonicalUrl)))
        assertTrue(candidates.contains(DesktopWatchHistoryStore.watchHistoryId("MetaPlugin", fallbackUrl)))
        assertTrue(candidates.contains(DesktopWatchHistoryStore.watchHistoryId("SourcePlugin", fallbackUrl)))
        assertTrue(candidates.distinct().size == candidates.size)
    }

    @Test
    fun `mergeWatchHistoryRows prioritizes completed rows over newer partial and queued rows and keeps blank ids distinct`() {
        val queuedNewer = WatchHistory(
            parentId = "p0_A_1",
            showName = "Show",
            showUrl = "https://a.example/show",
            apiName = "A",
            posterUrl = null,
            episodeThumbnailUrl = null,
            screenshotUrl = null,
            episode = 1,
            season = 1,
            episodeId = "ep-1",
            position = 0L,
            duration = 0L,
            updateTime = 3000L,
        )
        val partialNewer = queuedNewer.copy(
            parentId = "p0_B_1",
            apiName = "B",
            position = 200L,
            duration = 1200L,
            updateTime = 4000L,
        )
        val completedOlder = queuedNewer.copy(
            parentId = "p0_C_1",
            apiName = "C",
            position = 1140L,
            duration = 1200L,
            updateTime = 1500L,
        )
        val blankEp1 = queuedNewer.copy(
            episode = 1,
            season = 1,
            episodeId = "",
            position = 1200L,
            duration = 1200L,
        )
        val blankEp2 = queuedNewer.copy(
            episode = 2,
            season = 1,
            episodeId = null,
            position = 0L,
            duration = 0L,
        )

        val merged = DetailsWatchCoordinator.mergeWatchHistoryRows(
            listOf(queuedNewer, partialNewer, completedOlder, blankEp1, blankEp2),
        )

        val winner = merged["ep-1"]
        assertNotNull(winner)
        assertEquals(1140L, winner!!.position)
        assertTrue(PlayerLinkHandler.isCompleted(winner.position, winner.duration))

        assertTrue(merged.values.any { it.season == 1 && it.episode == 1 && it.position == 1200L })
        assertTrue(merged.values.any { it.season == 1 && it.episode == 2 && it.position == 0L })
    }

    @Test
    @Suppress("DEPRECATION_ERROR", "DEPRECATION")
    fun `EpisodeHistoryLookup prefers completed season-episode row over direct incomplete or queued mirror row`() {
        val ep1MirrorB = Episode(data = "mirror-b-s1e1", name = "Episode 1", season = 1, episode = 1)
        val directQueued = WatchHistory(
            parentId = "p0_B_1",
            showName = "Show",
            showUrl = "https://b.example/show",
            apiName = "B",
            posterUrl = null,
            episodeThumbnailUrl = null,
            screenshotUrl = null,
            episode = 1,
            season = 1,
            episodeId = ep1MirrorB.data,
            position = 0L,
            duration = 0L,
            updateTime = 5000L,
        )
        val fallbackCompleted = directQueued.copy(
            parentId = "p0_A_1",
            apiName = "A",
            episodeId = "mirror-a-s1e1",
            position = 1350L,
            duration = 1400L,
            updateTime = 2000L,
        )

        val lookup = EpisodeHistoryLookup(
            mapOf(
                directQueued.episodeId!! to directQueued,
                fallbackCompleted.episodeId!! to fallbackCompleted,
            ),
        )
        val resolved = lookup.find(ep1MirrorB)
        assertNotNull(resolved)
        assertEquals(1350L, resolved!!.position)
        assertTrue(PlayerLinkHandler.isCompleted(resolved.position, resolved.duration))
    }

    @Test
    @Suppress("DEPRECATION_ERROR", "DEPRECATION")
    fun `DetailsViewModel clears stale cached watchHistory and re-queries after redirected response loads and completes`() = runBlocking {
        val navUrl = "https://router.example.invalid/title/77"
        val canonicalUrl = "https://canonical.example.invalid/series/77"
        trackedCacheUrls += navUrl
        trackedCacheUrls += canonicalUrl

        val ep1 = Episode(data = "canonical-ep-1", name = "Episode 1", season = 1, episode = 1)
        val ep2 = Episode(data = "canonical-ep-2", name = "Episode 2", season = 1, episode = 2)
        val ep3 = Episode(data = "canonical-ep-3", name = "Episode 3", season = 1, episode = 3)
        val canonicalResponse = TvSeriesLoadResponse(
            name = "Redirected Series",
            url = canonicalUrl,
            apiName = "CanonicalSource",
            type = TvType.TvSeries,
            episodes = listOf(ep1, ep2, ep3),
        )
        DetailsCache.put(navUrl, canonicalResponse)

        val fakeProvider = object : MainAPI() {
            override var name: String = "NavRouter"
            override var mainUrl: String = "https://router.example.invalid"
            override val supportedTypes = setOf(TvType.TvSeries)
            override suspend fun load(url: String): LoadResponse? = canonicalResponse
        }

        val fakeHistoryRepo = FakeWatchHistoryRepository()
        val canonicalParentId = DesktopWatchHistoryStore.watchHistoryId("CanonicalSource", canonicalUrl)
        val completedEp1 = WatchHistory(
            parentId = canonicalParentId,
            showName = "Redirected Series",
            showUrl = canonicalUrl,
            apiName = "CanonicalSource",
            posterUrl = null,
            episodeThumbnailUrl = null,
            screenshotUrl = null,
            episode = 1,
            season = 1,
            episodeId = ep1.data,
            position = 1380L,
            duration = 1440L,
            updateTime = 1000L,
        )
        fakeHistoryRepo.upsert(completedEp1, forceNotify = true)

        val staleState = DetailsUiState(
            watchHistory = mapOf("stale-ep" to completedEp1.copy(episodeId = "stale-ep", position = 10L)),
        )

        val vm = DetailsViewModel(
            provider = fakeProvider,
            url = navUrl,
            cachedResponse = null,
            cachedUiState = staleState,
            getWatchHistory = GetWatchHistory(fakeHistoryRepo),
            upsertWatchHistory = UpsertWatchHistory(fakeHistoryRepo),
            removeWatchHistory = RemoveWatchHistory(fakeHistoryRepo),
            getBookmarks = GetBookmarks(FakeBookmarksRepository()),
            bookmarksRepository = FakeBookmarksRepository(),
            trackingRepository = TrackingRepositoryImpl(),
            trackerSyncEngine = null,
        )

        try {
            assertFalse(
                vm.uiState.value.watchHistory.containsKey("stale-ep"),
                "Cached DetailsUiState must not leak stale watchHistory across visits",
            )

            vm.onEvent(DetailsUiEvent.OnLoad)

            repeat(150) {
                if (vm.uiState.value.response != null && vm.uiState.value.watchHistory.containsKey(ep1.data)) {
                    return@repeat
                }
                delay(20)
            }

            assertNotNull(vm.uiState.value.response)
            val initialLookup = EpisodeHistoryLookup(vm.uiState.value.watchHistory)
            val ep1State = initialLookup.find(ep1)
            assertNotNull(ep1State, "Watch history under canonical url+apiName must load once response resolves")
            assertEquals(1380L, ep1State!!.position)
            assertTrue(PlayerLinkHandler.isCompleted(ep1State.position, ep1State.duration))

            // Simulate finishing Ep 2 in the player (Ep 2 completed + Ep 3 queued at 0/0)
            fakeHistoryRepo.upsert(
                completedEp1.copy(
                    episode = 2,
                    episodeId = ep2.data,
                    position = 1440L,
                    duration = 1440L,
                    updateTime = 2000L,
                ),
                forceNotify = true,
            )
            fakeHistoryRepo.upsertQueued(
                completedEp1.copy(
                    episode = 3,
                    episodeId = ep3.data,
                    position = 0L,
                    duration = 0L,
                    updateTime = 3000L,
                ),
                forceNotify = true,
            )

            repeat(150) {
                val h = vm.uiState.value.watchHistory
                if (h[ep2.data]?.position == 1440L && h.containsKey(ep3.data)) return@repeat
                delay(20)
            }

            val updatedLookup = EpisodeHistoryLookup(vm.uiState.value.watchHistory)
            val ep2State = updatedLookup.find(ep2)
            assertNotNull(ep2State)
            assertTrue(PlayerLinkHandler.isCompleted(ep2State!!.position, ep2State.duration))
            val ep3State = updatedLookup.find(ep3)
            assertNotNull(ep3State)
            assertEquals(0L, ep3State!!.position)
            assertFalse(PlayerLinkHandler.isCompleted(ep3State.position, ep3State.duration))
        } finally {
            vm.dispose()
        }
    }
}
