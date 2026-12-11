package com.lagradost.cloudstream3.desktop.metadata

import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.addEpisodes
import com.lagradost.cloudstream3.desktop.metadata.providers.AniListMetadataProvider
import com.lagradost.cloudstream3.desktop.ui.screens.details.EpisodeSectionState
import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnimeMovieClassificationTest {

    private val testApi = object : MainAPI() {
        override var name: String = "TestAnimeExt"
    }

    @Test
    fun `isMovieResponse handles single and dual-dub AnimeMovie and TvSeriesLoadResponse entries`() = runBlocking {
        val subDubMovie = testApi.newAnimeLoadResponse("Your Name", "https://example.test/your-name", TvType.AnimeMovie) {
            addEpisodes(DubStatus.Subbed, listOf(testApi.newEpisode("ep-sub") { season = 1; episode = 1 }))
            addEpisodes(DubStatus.Dubbed, listOf(testApi.newEpisode("ep-dub") { season = 1; episode = 1 }))
        }
        assertTrue(subDubMovie.isMovieResponse())
        assertEquals(1, subDubMovie.maxEpisodesPerBucket())
        assertFalse(subDubMovie.hasDistinctMultipleSeasons())

        val unavailableMovie = testApi.newAnimeLoadResponse("Upcoming Film", "https://example.test/upcoming", TvType.AnimeMovie)
        assertTrue(unavailableMovie.isMovieResponse())

        val mislabeledMultiEpisode = testApi.newAnimeLoadResponse("Multi OVA", "https://example.test/ova", TvType.AnimeMovie) {
            addEpisodes(
                DubStatus.Subbed,
                listOf(
                    testApi.newEpisode("ep-1") { season = 1; episode = 1 },
                    testApi.newEpisode("ep-2") { season = 1; episode = 2 },
                ),
            )
        }
        assertFalse(mislabeledMultiEpisode.isMovieResponse())

        val tvSeriesAnimeMovie = testApi.newTvSeriesLoadResponse(
            "Spirited Away",
            "https://example.test/spirited-away",
            TvType.AnimeMovie,
            listOf(testApi.newEpisode("ep-1") { season = 1; episode = 1 }),
        )
        assertTrue(tvSeriesAnimeMovie.isMovieResponse())

        val airingSingleEpisodeShow = testApi.newAnimeLoadResponse("Weekly Show", "https://example.test/weekly", TvType.Anime) {
            addEpisodes(DubStatus.Subbed, listOf(testApi.newEpisode("ep-1") { season = 1; episode = 1 }))
        }
        assertFalse(airingSingleEpisodeShow.isMovieResponse())
        assertTrue(airingSingleEpisodeShow.isMovieResponse(typeOverride = TvType.AnimeMovie))

        val multiSeasonShow = testApi.newAnimeLoadResponse("Long Show", "https://example.test/long", TvType.Anime) {
            addEpisodes(
                DubStatus.Subbed,
                listOf(
                    testApi.newEpisode("s1e1") { season = 1; episode = 1 },
                    testApi.newEpisode("s2e1") { season = 2; episode = 1 },
                ),
            )
        }
        assertTrue(multiSeasonShow.hasDistinctMultipleSeasons())
    }

    @Test
    fun `canPromoteSingleEntryAnimeToMovie guards against series titles and multi-episode buckets`() = runBlocking {
        val mislabeledMovie = testApi.newAnimeLoadResponse("A Silent Voice", "https://example.test/movie", TvType.Anime) {
            addEpisodes(DubStatus.Subbed, listOf(testApi.newEpisode("sub") { episode = 1 }))
            addEpisodes(DubStatus.Dubbed, listOf(testApi.newEpisode("dub") { episode = 1 }))
        }
        assertTrue(mislabeledMovie.canPromoteSingleEntryAnimeToMovie("https://example.test/movie"))

        val explicitSeason = testApi.newAnimeLoadResponse("Test Anime Season 2", "https://example.test/s2", TvType.Anime) {
            addEpisodes(DubStatus.Subbed, listOf(testApi.newEpisode("ep1") { episode = 1 }))
        }
        assertFalse(explicitSeason.canPromoteSingleEntryAnimeToMovie("https://example.test/s2"))

        val multiEp = testApi.newAnimeLoadResponse("Two Eps", "https://example.test/two", TvType.Anime) {
            addEpisodes(
                DubStatus.Subbed,
                listOf(
                    testApi.newEpisode("ep1") { episode = 1 },
                    testApi.newEpisode("ep2") { episode = 2 },
                ),
            )
        }
        assertFalse(multiEp.canPromoteSingleEntryAnimeToMovie("https://example.test/two"))
    }

    @Test
    fun `AniList format compatibility allows movie fallback only for single-entry candidates with TV tie-break`() {
        assertFalse(AniListMetadataProvider.isFormatCompatible("MOVIE", TvType.Anime, allowAnimeMovieFallback = false))
        assertTrue(AniListMetadataProvider.isFormatCompatible("MOVIE", TvType.Anime, allowAnimeMovieFallback = true))
        assertTrue(AniListMetadataProvider.isFormatCompatible("MOVIE", TvType.AnimeMovie, allowAnimeMovieFallback = false))

        assertNull(
            AniListMetadataProvider.scoreStrictCandidate(
                cleanQuery = "Your Name",
                candidateTitles = listOf("Your Name"),
                canonicalYear = 2016,
                candidateYear = 2016,
                candidateFormat = "MOVIE",
                requestedType = TvType.Anime,
                allowAnimeMovieFallback = false,
            ),
        )

        val fallbackMovieScore = AniListMetadataProvider.scoreStrictCandidate(
            cleanQuery = "Your Name",
            candidateTitles = listOf("Your Name"),
            canonicalYear = 2016,
            candidateYear = 2016,
            candidateFormat = "MOVIE",
            requestedType = TvType.Anime,
            allowAnimeMovieFallback = true,
        )
        val tvScore = AniListMetadataProvider.scoreStrictCandidate(
            cleanQuery = "Your Name",
            candidateTitles = listOf("Your Name"),
            canonicalYear = 2016,
            candidateYear = 2016,
            candidateFormat = "TV",
            requestedType = TvType.Anime,
            allowAnimeMovieFallback = true,
        )
        assertNotNull(fallbackMovieScore)
        assertNotNull(tvScore)
        assertTrue(tvScore > fallbackMovieScore, "TV entry should outscore fallback MOVIE on tie")
    }

    @Test
    fun `resolvePrimaryEpisodes picks a single dub stream for movie-like AnimeLoadResponse`() = runBlocking {
        val dualMovie = testApi.newAnimeLoadResponse("Suzume", "https://example.test/suzume", TvType.AnimeMovie) {
            addEpisodes(DubStatus.Subbed, listOf(testApi.newEpisode("sub-url") { episode = 1 }))
            addEpisodes(DubStatus.Dubbed, listOf(testApi.newEpisode("dub-url") { episode = 1 }))
        }
        val selected = EpisodeSectionState.resolvePrimaryEpisodes(dualMovie)
        assertEquals(1, selected.size)

        val movieDirect = testApi.newMovieLoadResponse("Direct Movie", "https://example.test/direct", TvType.AnimeMovie, "data")
        assertTrue(movieDirect.isMovieResponse())
    }
}
