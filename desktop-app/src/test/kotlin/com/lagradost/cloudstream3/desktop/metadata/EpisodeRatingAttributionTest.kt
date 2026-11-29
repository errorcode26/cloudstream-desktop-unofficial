package com.lagradost.cloudstream3.desktop.metadata

import com.fasterxml.jackson.databind.ObjectMapper
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.ui.screens.details.TmdbEpisodeEnricher
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpisodeRatingAttributionTest {

    private val testApi = object : MainAPI() {
        override var name = "TestCatalog"
        override var mainUrl = "https://catalog.example.com"
    }

    @AfterEach
    fun tearDown() {
        EpisodeRatingCoordinator.clearForTesting()
    }

    @Test
    fun mergeEpisodeRatingSources_enforcesAuthorityPriority() {
        val initial = mapOf(
            (1 to 1) to RatingSource.IMDB,
            (1 to 2) to RatingSource.TMDB,
            (1 to 3) to RatingSource.TVMAZE,
            (1 to 4) to RatingSource.PROVIDER,
        )
        val incoming = mapOf(
            (1 to 1) to RatingSource.TMDB,
            (1 to 2) to RatingSource.TVMAZE,
            (1 to 3) to RatingSource.TMDB,
            (1 to 4) to RatingSource.IMDB,
            (1 to 5) to RatingSource.ANILIST,
        )

        val merged = mergeEpisodeRatingSources(initial, incoming)

        assertEquals(RatingSource.IMDB, merged[1 to 1])
        assertEquals(RatingSource.TMDB, merged[1 to 2])
        assertEquals(RatingSource.TMDB, merged[1 to 3])
        assertEquals(RatingSource.IMDB, merged[1 to 4])
        assertEquals(RatingSource.ANILIST, merged[1 to 5])
    }

    @Test
    fun applyScore_upgradesPrePopulatedPluginScoreForTmdbAndImdbButProtectsFromDowngrade() = runBlocking {
        val ep = testApi.newEpisode("ep_1") {
            name = "Episode 1"
            season = 1
            episode = 1
            score = Score.from10(7.5)
        }
        val series = testApi.newTvSeriesLoadResponse("Sample Series", "https://catalog.example.com/1", TvType.TvSeries, listOf(ep))

        assertFalse(
            EpisodeRatingCoordinator.applyScore(
                loaded = series,
                episode = ep,
                season = 1,
                episodeNumber = 1,
                score10p = 7.2,
                source = RatingSource.TVMAZE,
            ),
        )
        assertEquals(7.5, ep.score!!.toDouble(10), 0.05)

        assertTrue(
            EpisodeRatingCoordinator.applyScore(
                loaded = series,
                episode = ep,
                season = 1,
                episodeNumber = 1,
                score10p = 8.2,
                source = RatingSource.TMDB,
            ),
        )
        assertEquals(8.2, ep.score!!.toDouble(10), 0.05)
        assertEquals(RatingSource.TMDB, EpisodeRatingCoordinator.snapshotFor(series)[1 to 1])

        assertTrue(
            EpisodeRatingCoordinator.applyScore(
                loaded = series,
                episode = ep,
                season = 1,
                episodeNumber = 1,
                score10p = 8.7,
                source = RatingSource.IMDB,
            ),
        )
        assertEquals(8.7, ep.score!!.toDouble(10), 0.05)
        assertEquals(RatingSource.IMDB, EpisodeRatingCoordinator.snapshotFor(series)[1 to 1])

        assertFalse(
            EpisodeRatingCoordinator.applyScore(
                loaded = series,
                episode = ep,
                season = 1,
                episodeNumber = 1,
                score10p = 8.1,
                source = RatingSource.TMDB,
            ),
        )
        assertEquals(8.7, ep.score!!.toDouble(10), 0.05)
        assertEquals(RatingSource.IMDB, EpisodeRatingCoordinator.snapshotFor(series)[1 to 1])
    }

    @Test
    fun tmdbEpisodeEnricher_attributesTmdbWhenScorePrePopulatedAndRespectsImdbClaim() = runBlocking {
        val ep1 = testApi.newEpisode("ep_1") {
            name = "Episode 1"
            season = 1
            episode = 1
            score = Score.from10(7.8)
        }
        val ep2 = testApi.newEpisode("ep_2") {
            name = "Episode 2"
            season = 1
            episode = 2
            score = Score.from10(9.1)
        }
        val series = testApi.newTvSeriesLoadResponse(
            "Sample Drama",
            "https://catalog.example.com/2",
            TvType.AsianDrama,
            listOf(ep1, ep2),
        )

        val seasonJson = ObjectMapper().readTree(
            """
            {
              "episodes": [
                { "episode_number": 1, "name": "Pilot", "vote_average": 8.4 },
                { "episode_number": 2, "name": "Chapter Two", "vote_average": 8.0 }
              ]
            }
            """.trimIndent(),
        )

        val sources = TmdbEpisodeEnricher.enrichSeasonNode(
            loaded = series,
            seasonNum = 1,
            seasonNode = seasonJson,
            overwrite = false,
            existingUiSources = mapOf((1 to 2) to RatingSource.IMDB),
        )

        assertEquals(RatingSource.TMDB, sources[1 to 1])
        assertNull(sources[1 to 2])
        assertEquals(8.4, ep1.score!!.toDouble(10), 0.05)
        assertEquals(9.1, ep2.score!!.toDouble(10), 0.05)
    }
}
