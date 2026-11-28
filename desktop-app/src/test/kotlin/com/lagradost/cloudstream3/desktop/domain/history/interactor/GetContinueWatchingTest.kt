package com.lagradost.cloudstream3.desktop.domain.history.interactor

import com.lagradost.common.storage.WatchHistory
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GetContinueWatchingTest {

    private fun createHistory(
        parentId: String,
        showName: String = "Test Show",
        apiName: String = "TestProvider",
        episode: Int? = 1,
        season: Int? = 1,
        position: Long = 0L,
        duration: Long = 1000L,
        updateTime: Long = 1000L,
    ) = WatchHistory(
        parentId = parentId,
        showName = showName,
        showUrl = "https://example.com/$parentId",
        apiName = apiName,
        posterUrl = "https://example.com/$parentId/poster.jpg",
        episodeThumbnailUrl = null,
        screenshotUrl = null,
        episode = episode,
        season = season,
        episodeId = "$parentId-ep-$episode",
        position = position,
        duration = duration,
        updateTime = updateTime,
    )

    @Test
    fun testIgnoresOfflineAndLocalEntries() {
        val input = listOf(
            createHistory(parentId = "offline-1", apiName = "Offline"),
            createHistory(parentId = "offline-2", apiName = "TestProvider"),
            createHistory(parentId = "local", apiName = "TestProvider"),
            createHistory(parentId = "valid-show", position = 500L, duration = 1000L),
        )

        val result = GetContinueWatching.filterContinueWatching(input)
        assertEquals(1, result.size)
        assertEquals("valid-show", result[0].parentId)
    }

    @Test
    fun testDiscardsShowsWithNoProgressAndNoCompletion() {
        val input = listOf(
            createHistory(parentId = "zero-progress", position = 0L, duration = 0L),
            createHistory(parentId = "active-show", position = 300L, duration = 1000L),
        )

        val result = GetContinueWatching.filterContinueWatching(input)
        assertEquals(1, result.size)
        assertEquals("active-show", result[0].parentId)
    }

    @Test
    fun testAdvancesCompletedEpisodeToNext() {
        // 96% watched is considered completed by PlayerLinkHandler
        val input = listOf(
            createHistory(
                parentId = "series-1",
                episode = 3,
                season = 1,
                position = 960L,
                duration = 1000L,
                updateTime = 2000L,
            ),
        )

        val result = GetContinueWatching.filterContinueWatching(input)
        assertEquals(1, result.size)
        val advanced = result[0]
        assertEquals(4, advanced.episode)
        assertEquals(null, advanced.episodeId)
        assertEquals(0L, advanced.position)
        assertEquals(0L, advanced.duration)
        assertNull(advanced.episodeName)
        assertNull(advanced.episodeDescription)
    }

    @Test
    fun testPrefersQueuedZeroProgressNextEpisodeAcrossSeasons() {
        val input = listOf(
            createHistory(
                parentId = "series-1",
                episode = 12,
                season = 1,
                position = 1440L,
                duration = 1440L,
                updateTime = 2000L,
            ),
            WatchHistory(
                parentId = "series-1",
                showName = "Test Show",
                showUrl = "https://example.com/series-1",
                apiName = "TestProvider",
                posterUrl = null,
                episodeThumbnailUrl = null,
                screenshotUrl = null,
                episode = 1,
                season = 2,
                episodeId = "series-1-s2-e1",
                position = 0L,
                duration = 0L,
                updateTime = 3000L,
                episodeName = "Season 2 Premiere",
            ),
        )

        val result = GetContinueWatching.filterContinueWatching(input)
        assertEquals(1, result.size)
        assertEquals(2, result[0].season)
        assertEquals(1, result[0].episode)
        assertEquals("series-1-s2-e1", result[0].episodeId)
    }

    @Test
    fun testReturnsLatestInProgressEpisode() {
        val input = listOf(
            // Episode 1 completed earlier
            createHistory(
                parentId = "series-1",
                episode = 1,
                position = 960L,
                duration = 1000L,
                updateTime = 1000L,
            ),
            // Episode 2 in progress currently
            createHistory(
                parentId = "series-1",
                episode = 2,
                position = 400L,
                duration = 1000L,
                updateTime = 2000L,
            ),
        )

        val result = GetContinueWatching.filterContinueWatching(input)
        assertEquals(1, result.size)
        assertEquals(2, result[0].episode)
        assertEquals(400L, result[0].position)
    }

    @Test
    fun testSortsByUpdateTimeDescending() {
        val input = listOf(
            createHistory(parentId = "older", position = 200L, updateTime = 1000L),
            createHistory(parentId = "newer", position = 200L, updateTime = 5000L),
            createHistory(parentId = "middle", position = 200L, updateTime = 3000L),
        )

        val result = GetContinueWatching.filterContinueWatching(input)
        assertEquals(3, result.size)
        assertEquals("newer", result[0].parentId)
        assertEquals("middle", result[1].parentId)
        assertEquals("older", result[2].parentId)
    }
}
