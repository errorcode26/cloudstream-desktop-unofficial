package com.lagradost.cloudstream3.desktop.ui.badges

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.metadata.RatingSource
import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class RatingBadgesTest {

    private val testApi = object : MainAPI() {
        override var name = "TestCatalog"
        override var mainUrl = "https://catalog.example.com"
    }

    @Test
    fun resolveEpisodeBadgeVisual_mapsEveryRatingSourceExplicitly() {
        val imdb = assertIs<DesktopBadgeComponents.EpisodeBadgeVisual.Logo>(
            DesktopBadgeComponents.resolveEpisodeBadgeVisual(RatingSource.IMDB, isNarrow = false, compact = false),
        )
        assertEquals("badges/rating_imdb.png", imdb.resourcePath)
        assertEquals("IMDb", imdb.contentDescription)

        val tmdb = assertIs<DesktopBadgeComponents.EpisodeBadgeVisual.Logo>(
            DesktopBadgeComponents.resolveEpisodeBadgeVisual(RatingSource.TMDB, isNarrow = false, compact = false),
        )
        assertEquals("badges/rating_tmdb.png", tmdb.resourcePath)
        assertEquals("TMDb", tmdb.contentDescription)

        val anilist = assertIs<DesktopBadgeComponents.EpisodeBadgeVisual.Logo>(
            DesktopBadgeComponents.resolveEpisodeBadgeVisual(RatingSource.ANILIST, isNarrow = false, compact = false),
        )
        assertEquals("badges/tracker_anilist.svg", anilist.resourcePath)
        assertEquals("AniList", anilist.contentDescription)

        val mal = assertIs<DesktopBadgeComponents.EpisodeBadgeVisual.Logo>(
            DesktopBadgeComponents.resolveEpisodeBadgeVisual(RatingSource.MAL, isNarrow = false, compact = false),
        )
        assertEquals("badges/rating_mal.png", mal.resourcePath)
        assertEquals("MyAnimeList", mal.contentDescription)

        val anidb = assertIs<DesktopBadgeComponents.EpisodeBadgeVisual.Logo>(
            DesktopBadgeComponents.resolveEpisodeBadgeVisual(RatingSource.ANIDB, isNarrow = false, compact = false),
        )
        assertEquals("badges/rating_anidb.png", anidb.resourcePath)
        assertEquals("AniDB", anidb.contentDescription)

        val kitsu = assertIs<DesktopBadgeComponents.EpisodeBadgeVisual.Logo>(
            DesktopBadgeComponents.resolveEpisodeBadgeVisual(RatingSource.KITSU, isNarrow = false, compact = false),
        )
        assertEquals("badges/rating_kitsu.svg", kitsu.resourcePath)
        assertEquals("Kitsu", kitsu.contentDescription)

        val tvm = assertIs<DesktopBadgeComponents.EpisodeBadgeVisual.Logo>(
            DesktopBadgeComponents.resolveEpisodeBadgeVisual(RatingSource.TVMAZE, isNarrow = false, compact = false),
        )
        assertEquals("badges/rating_tvmaze.png", tvm.resourcePath)
        assertEquals("TVmaze", tvm.contentDescription)

        assertIs<DesktopBadgeComponents.EpisodeBadgeVisual.GenericStar>(
            DesktopBadgeComponents.resolveEpisodeBadgeVisual(RatingSource.PROVIDER, isNarrow = false, compact = false),
        )
        assertIs<DesktopBadgeComponents.EpisodeBadgeVisual.GenericStar>(
            DesktopBadgeComponents.resolveEpisodeBadgeVisual(null, isNarrow = false, compact = false),
        )
    }

    @Test
    fun selectHeaderRatings_prefersAnimeScoreForAnimeAndImdbTmdbForShows() = runBlocking {
        val anime = testApi.newAnimeLoadResponse("Sample Anime", "https://catalog.example.com/a/1", TvType.Anime)
        val animeWithAniList = DesktopBadgeComponents.selectHeaderRatings(
            data = anime,
            imdbScore = 8.6,
            tmdbScore = 8.4,
            anilistScore = 8.8,
        )
        assertNull(animeWithAniList.imdbScore)
        assertNull(animeWithAniList.tmdbScore)
        assertEquals(8.8, animeWithAniList.anilistScore)

        val animeWithoutAniList = DesktopBadgeComponents.selectHeaderRatings(
            data = anime,
            imdbScore = 8.6,
            tmdbScore = 8.4,
            anilistScore = null,
        )
        assertEquals(8.6, animeWithoutAniList.imdbScore)
        assertEquals(8.4, animeWithoutAniList.tmdbScore)
        assertNull(animeWithoutAniList.anilistScore)

        val show = testApi.newTvSeriesLoadResponse("Sample Show", "https://catalog.example.com/tv/1", TvType.TvSeries, emptyList())
        val showSelection = DesktopBadgeComponents.selectHeaderRatings(
            data = show,
            imdbScore = 8.7,
            tmdbScore = 8.2,
            anilistScore = 9.0,
        )
        assertEquals(8.7, showSelection.imdbScore)
        assertEquals(8.2, showSelection.tmdbScore)
        assertNull(showSelection.anilistScore)
    }

    @Test
    fun episodeRatingBadge_composeUiRendersLogoAndTextForEachSource() = runComposeUiTest {
        setContent {
            MaterialTheme {
                Column {
                    DesktopBadgeComponents.EpisodeRatingBadge(score10p = 8.9f, source = RatingSource.IMDB)
                    DesktopBadgeComponents.EpisodeRatingBadge(score10p = 8.2f, source = RatingSource.TMDB)
                    DesktopBadgeComponents.EpisodeRatingBadge(score10p = 8.5f, source = RatingSource.ANILIST)
                    DesktopBadgeComponents.EpisodeRatingBadge(score10p = 8.4f, source = RatingSource.MAL)
                    DesktopBadgeComponents.EpisodeRatingBadge(score10p = 8.1f, source = RatingSource.ANIDB)
                    DesktopBadgeComponents.EpisodeRatingBadge(score10p = 7.9f, source = RatingSource.TVMAZE)
                    DesktopBadgeComponents.EpisodeRatingBadge(score10p = 7.6f, source = RatingSource.KITSU)
                }
            }
        }

        onNodeWithContentDescription("IMDb").assertExists()
        onNodeWithText("8.9").assertExists()
        onNodeWithContentDescription("TMDb").assertExists()
        onNodeWithText("8.2").assertExists()
        onNodeWithContentDescription("AniList").assertExists()
        onNodeWithText("8.5").assertExists()
        onNodeWithContentDescription("MyAnimeList").assertExists()
        onNodeWithText("8.4").assertExists()
        onNodeWithContentDescription("AniDB").assertExists()
        onNodeWithText("8.1").assertExists()
        onNodeWithContentDescription("TVmaze").assertExists()
        onNodeWithText("7.9").assertExists()
        onNodeWithContentDescription("Kitsu").assertExists()
        onNodeWithText("7.6").assertExists()
    }

    @Test
    fun mediaRatingsRow_composeUiDoesNotSpamAllBadgesOnAnimeOrShow() = runComposeUiTest {
        val anime = runBlocking {
            testApi.newAnimeLoadResponse("Sample Anime", "https://catalog.example.com/a/2", TvType.Anime)
        }
        val show = runBlocking {
            testApi.newTvSeriesLoadResponse("Sample Show", "https://catalog.example.com/tv/2", TvType.TvSeries, emptyList())
        }

        setContent {
            MaterialTheme {
                Column {
                    DesktopBadgeComponents.MediaRatingsRow(
                        data = anime,
                        tmdbId = 100,
                        imdbScore = 8.6,
                        tmdbScore = 8.4,
                        anilistScore = 8.8,
                        isCompact = false,
                        onOpenUrl = {},
                    )
                    DesktopBadgeComponents.MediaRatingsRow(
                        data = show,
                        tmdbId = 200,
                        imdbScore = 8.7,
                        tmdbScore = 8.2,
                        anilistScore = 9.0,
                        isCompact = false,
                        onOpenUrl = {},
                    )
                }
            }
        }

        // Only the AniList row emits 88% (anime row hides 8.6/8.4; show row hides 90%).
        onNodeWithText("88%").assertExists()
        onNodeWithText("90%").assertDoesNotExist()
        onNodeWithText("8.6").assertDoesNotExist()
        onNodeWithText("8.4").assertDoesNotExist()
        onNodeWithText("8.7").assertExists()
        onNodeWithText("8.2").assertExists()
        onAllNodesWithContentDescription("IMDb").assertCountEquals(0) // MediaRatingsRow uses null contentDescription on Compact/Branded badge images; texts verify exact rendered badges
    }
}
