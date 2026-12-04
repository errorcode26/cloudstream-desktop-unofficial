package com.lagradost.cloudstream3.desktop.metadata

import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.metadata.providers.AniZipMetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.providers.CinemetaMetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.providers.ImdbMetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.providers.TmdbMetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.providers.TvMazeMetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.stremio.StremioAddonClient
import com.lagradost.cloudstream3.desktop.player.PlayerSyncStateBuilder
import com.lagradost.cloudstream3.desktop.ui.screens.details.EpisodeHistoryLookup
import com.lagradost.cloudstream3.desktop.ui.screens.details.TmdbEpisodeEnricher
import com.lagradost.cloudstream3.mapper
import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import kotlin.test.assertFalse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RatingSystemTest {

    private val testMainDispatcher = UnconfinedTestDispatcher()

    private val testApi = object : MainAPI() {
        override var name = "TestProvider"
        override var mainUrl = "https://example.invalid"
    }

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testMainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `tmdb episode enricher assigns TMDB source for positive scores and ignores zero ratings`() = runBlocking {
        val loaded = testApi.newTvSeriesLoadResponse(
            name = "Sample Series",
            url = "https://example.invalid/series",
            type = TvType.TvSeries,
            episodes = listOf(
                testApi.newEpisode("ep1") {
                    season = 13
                    episode = 1
                },
                testApi.newEpisode("ep2") {
                    season = 13
                    episode = 2
                },
            ),
        )

        val seasonJson = mapper.readTree(
            """
            {
              "episodes": [
                {
                  "episode_number": 1,
                  "name": "Rated Episode",
                  "overview": "First episode",
                  "air_date": "2024-01-10",
                  "still_path": "/still1.jpg",
                  "vote_average": 8.4
                },
                {
                  "episode_number": 2,
                  "name": "Zero Rated Episode",
                  "overview": "Second episode",
                  "air_date": "2024-01-17",
                  "still_path": "/still2.jpg",
                  "vote_average": 0.0
                }
              ]
            }
            """.trimIndent(),
        )

        val sources = TmdbEpisodeEnricher.enrichSeasonNode(
            loaded = loaded,
            seasonNum = 13,
            seasonNode = seasonJson,
            overwrite = false,
        )

        assertEquals(mapOf((13 to 1) to RatingSource.TMDB), sources)
        assertEquals(8.4, loaded.episodes[0].score!!.toDouble(10), 0.05)
        assertNull(loaded.episodes[1].score)
    }

    @Test
    fun `tvmaze enrichment populates episode scores with TVMAZE source and never emits into anilist slot`() = runBlocking {
        val ep1 = testApi.newEpisode("ep1") {
            season = 1
            episode = 1
        }
        val ep2 = testApi.newEpisode("ep2") {
            season = 1
            episode = 2
        }
        val loaded = testApi.newTvSeriesLoadResponse(
            name = "Sample Western Drama",
            url = "https://example.invalid/drama",
            type = TvType.TvSeries,
            episodes = listOf(ep1, ep2),
        ) {
            backgroundPosterUrl = "https://example.invalid/bg.jpg"
            logoUrl = "https://example.invalid/logo.png"
        }

        val show = TvMazeMetadataProvider.TvMazeShow(
            id = 42,
            name = "Sample Western Drama",
            type = "Scripted",
            language = "English",
            genres = listOf("Drama"),
            status = "Running",
            runtime = 45,
            averageRuntime = 45,
            premiered = "2022-05-01",
            ended = null,
            officialSite = null,
            rating = TvMazeMetadataProvider.TvMazeRating(8.1),
            network = null,
            webChannel = null,
            image = null,
            summary = "Sample plot",
            externals = TvMazeMetadataProvider.TvMazeExternals(imdb = null, thetvdb = null),
            embedded = TvMazeMetadataProvider.TvMazeEmbedded(
                cast = emptyList(),
                episodes = listOf(
                    TvMazeMetadataProvider.TvMazeEpisode(
                        id = 101,
                        name = "Pilot",
                        season = 1,
                        number = 1,
                        airdate = "2022-05-01",
                        airtime = null,
                        airstamp = null,
                        runtime = 45,
                        rating = TvMazeMetadataProvider.TvMazeRating(8.7),
                        image = null,
                        summary = "Pilot summary",
                    ),
                    TvMazeMetadataProvider.TvMazeEpisode(
                        id = 102,
                        name = "Unrated Followup",
                        season = 1,
                        number = 2,
                        airdate = "2022-05-08",
                        airtime = null,
                        airstamp = null,
                        runtime = 45,
                        rating = TvMazeMetadataProvider.TvMazeRating(0.0),
                        image = null,
                        summary = "Second summary",
                    ),
                ),
                nextepisode = null,
            ),
        )

        var emittedAniList: Double? = -1.0
        var emittedImdb: Double? = -1.0
        var emittedTmdb: Double? = -1.0
        val episodeSources = mutableMapOf<Pair<Int, Int>, RatingSource>()

        val applied = TvMazeMetadataProvider.enrich(
            loaded = loaded,
            match = MetadataMatch(
                providerId = TvMazeMetadataProvider.id,
                matchedTitle = "Sample Western Drama",
                rawData = show,
            ),
            context = MetadataEnrichmentContext(rawUrl = "https://example.invalid/drama"),
            callbacks = MetadataEnrichmentCallbacks(
                onRatingsLoaded = { imdb, tmdb, anilist ->
                    emittedImdb = imdb
                    emittedTmdb = tmdb
                    emittedAniList = anilist
                },
                onEpisodeRatingSourcesLoaded = { episodeSources.putAll(it) },
            ),
        )

        assertTrue(applied)
        assertEquals(8.1, loaded.score!!.toDouble(10), 0.05)
        assertEquals(-1.0, emittedAniList)
        assertEquals(-1.0, emittedImdb)
        assertEquals(-1.0, emittedTmdb)
        assertEquals(mapOf((1 to 1) to RatingSource.TVMAZE), episodeSources)
        assertEquals(8.7, loaded.episodes[0].score!!.toDouble(10), 0.05)
        assertNull(loaded.episodes[1].score)
    }

    @Test
    fun `cinemeta enrichment attributes IMDB vs PROVIDER episode rating sources and ignores zero scores`() = runBlocking {
        val loaded = testApi.newTvSeriesLoadResponse(
            name = "Sample Mystery Show",
            url = "https://example.invalid/mystery",
            type = TvType.TvSeries,
            episodes = listOf(
                testApi.newEpisode("e1") { season = 1; episode = 1 },
                testApi.newEpisode("e2") { season = 1; episode = 2 },
                testApi.newEpisode("e3") { season = 1; episode = 3 },
            ),
        )

        val metaItem = StremioAddonClient.StremioMetaItem(
            id = "tt9999999",
            type = "series",
            name = "Sample Mystery Show",
            imdbRating = "0.0",
            videos = listOf(
                StremioAddonClient.StremioVideo(
                    season = 1,
                    episode = 1,
                    title = "Ep One",
                    imdbRating = "9.1",
                ),
                StremioAddonClient.StremioVideo(
                    season = 1,
                    episode = 2,
                    title = "Ep Two",
                    imdbRating = null,
                    rating = "7.8",
                ),
                StremioAddonClient.StremioVideo(
                    season = 1,
                    episode = 3,
                    title = "Ep Three",
                    imdbRating = "0.0",
                    rating = "0",
                ),
            ),
        )

        val titleRatings = mutableListOf<Triple<Double?, Double?, Double?>>()
        val episodeSources = mutableMapOf<Pair<Int, Int>, RatingSource>()

        val applied = CinemetaMetadataProvider.enrich(
            loaded = loaded,
            match = MetadataMatch(
                providerId = CinemetaMetadataProvider.id,
                matchedTitle = "Sample Mystery Show",
                imdbId = "tt9999999",
                rawData = metaItem,
            ),
            context = MetadataEnrichmentContext(rawUrl = "https://example.invalid/mystery"),
            callbacks = MetadataEnrichmentCallbacks(
                onRatingsLoaded = { imdb, tmdb, anilist -> titleRatings += Triple(imdb, tmdb, anilist) },
                onEpisodeRatingSourcesLoaded = { episodeSources.putAll(it) },
            ),
        )

        assertTrue(applied)
        assertTrue(titleRatings.isEmpty())
        assertNull(loaded.score)
        assertEquals(
            mapOf(
                (1 to 1) to RatingSource.IMDB,
                (1 to 2) to RatingSource.PROVIDER,
            ),
            episodeSources,
        )
        assertEquals(9.1, loaded.episodes[0].score!!.toDouble(10), 0.05)
        assertEquals(7.8, loaded.episodes[1].score!!.toDouble(10), 0.05)
        assertNull(loaded.episodes[2].score)
    }

    @Test
    fun `imdb provider parses graphql response and attributes IMDB on show and episodes while skipping anime`() = runBlocking {
        val loaded = testApi.newTvSeriesLoadResponse(
            name = "Breaking Bad",
            url = "https://example.invalid/bb",
            type = TvType.TvSeries,
            episodes = listOf(
                testApi.newEpisode("e1") { season = 2; episode = 1 },
                testApi.newEpisode("e2") { season = 2; episode = 2 },
            ),
        )
        val graphqlJson = mapper.readTree(
            """
            {
              "data": {
                "title": {
                  "ratingsSummary": { "aggregateRating": 9.5 },
                  "episodes": {
                    "episodes": {
                      "edges": [
                        {
                          "node": {
                            "series": { "episodeNumber": { "seasonNumber": 2, "episodeNumber": 1 } },
                            "ratingsSummary": { "aggregateRating": 8.6 }
                          }
                        },
                        {
                          "node": {
                            "series": { "episodeNumber": { "seasonNumber": 2, "episodeNumber": 2 } },
                            "ratingsSummary": { "aggregateRating": 9.3 }
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        )

        var showImdb: Double? = null
        val epSources = ImdbMetadataProvider.applyImdbResponse(
            loaded = loaded,
            rootNode = graphqlJson,
            callbacks = MetadataEnrichmentCallbacks(
                onRatingsLoaded = { imdb, _, _ -> showImdb = imdb },
            ),
        )

        assertEquals(9.5, showImdb)
        assertEquals(mapOf((2 to 1) to RatingSource.IMDB, (2 to 2) to RatingSource.IMDB), epSources)
        assertEquals(8.6, loaded.episodes[0].score!!.toDouble(10), 0.05)
        assertEquals(9.3, loaded.episodes[1].score!!.toDouble(10), 0.05)

        val animeLoaded = testApi.newAnimeLoadResponse("Attack on Titan", "https://example.invalid/aot", TvType.Anime)
        assertFalse(
            ImdbMetadataProvider.enrich(
                loaded = animeLoaded,
                match = MetadataMatch("imdb", "Attack on Titan", imdbId = "tt2560140"),
                context = MetadataEnrichmentContext(rawUrl = "https://example.invalid/aot", directImdbId = "tt2560140"),
                callbacks = MetadataEnrichmentCallbacks(),
            ),
        )
    }

    @Test
    fun `anizip enriches anime sequel episodes cleanly with ANIDB attribution even with mixed-case airDate keys`() = runBlocking {
        val ep1 = testApi.newEpisode("ep1") {
            name = "Episode 1"
            season = 1
            episode = 1
        }
        val anime = testApi.newAnimeLoadResponse("Attack on Titan Season 2", "https://example.invalid/aot2", TvType.Anime) {
            this.episodes = mutableMapOf(DubStatus.Subbed to listOf(ep1))
        }

        val anizipJson = mapper.readTree(
            """
            {
              "mappings": {
                "anilist_id": 20958,
                "mal_id": 25777,
                "imdb_id": "tt2560140",
                "themoviedb_id": "1429"
              },
              "episodes": {
                "1": {
                  "seasonNumber": 2,
                  "episodeNumber": 1,
                  "absoluteEpisodeNumber": 26,
                  "title": { "en": "Beast Titan", "x-jat": "Kemono no Kyojin", "ja": "獣の巨人" },
                  "airDate": "2017-04-01",
                  "airdate": "2017-04-01",
                  "runtime": 24,
                  "overview": "A surprising threat appears.",
                  "image": "https://example.invalid/ep1_still.jpg",
                  "rating": "8.19"
                }
              }
            }
            """.trimIndent(),
        )

        val episodeSources = mutableMapOf<Pair<Int, Int>, RatingSource>()
        var resolvedTmdb: Int? = -1
        var resolvedMal: Int? = null
        AniZipMetadataProvider.applyAniZipJson(
            loaded = anime,
            rootNode = anizipJson,
            callbacks = MetadataEnrichmentCallbacks(
                onIdentityResolved = { tmdb, _, _, mal ->
                    resolvedTmdb = tmdb
                    resolvedMal = mal
                },
                onEpisodeRatingSourcesLoaded = { episodeSources.putAll(it) },
            ),
        )

        assertNull(resolvedTmdb)
        assertEquals(25777, resolvedMal)
        assertEquals("Beast Titan", ep1.name)
        assertEquals("https://example.invalid/ep1_still.jpg", ep1.posterUrl)
        assertTrue(ep1.description!!.contains("||DATE:2017-04-01||A surprising threat appears."))
        assertEquals(24, ep1.runTime)
        assertEquals(RatingSource.ANIDB, episodeSources[1 to 1])
        assertEquals(8.2, ep1.score!!.toDouble(10), 0.1)
    }

    @Test
    fun `tmdb excludes anime types and animation tag does not misclassify western cartoons`() = runBlocking {
        assertFalse(TmdbMetadataProvider.supportedTypes.contains(TvType.Anime))
        assertFalse(TmdbMetadataProvider.supportedTypes.contains(TvType.AnimeMovie))
        assertFalse(TmdbMetadataProvider.supportedTypes.contains(TvType.OVA))

        val westernCartoon = testApi.newTvSeriesLoadResponse("Arcane", "https://example.invalid/arcane", TvType.Cartoon, emptyList()) {
            tags = listOf("Animation", "Action")
        }
        assertFalse(westernCartoon.isAnimeMedia())

        val animeSeries = testApi.newAnimeLoadResponse("Frieren", "https://example.invalid/frieren", TvType.Anime)
        assertTrue(animeSeries.isAnimeMedia())
    }

    @Test
    fun `cinemeta maps real name and overview fields onto episodes`() = runBlocking {
        val ep1 = testApi.newEpisode("e1") { season = 1; episode = 1 }
        val loaded = testApi.newTvSeriesLoadResponse("Show", "https://example.invalid/s", TvType.TvSeries, listOf(ep1))
        val json = """{"meta":{"id":"tt1234567","type":"series","name":"Show","videos":[{"season":1,"episode":1,"name":"Pilot Title","overview":"Pilot overview","firstAired":"2020-01-01T00:00:00Z"}]}}"""
        val meta = mapper.readValue(json, StremioAddonClient.StremioMetaResponse::class.java).meta!!
        CinemetaMetadataProvider.enrich(
            loaded = loaded,
            match = MetadataMatch("cinemeta", "Show", imdbId = "tt1234567", rawData = meta),
            context = MetadataEnrichmentContext("https://example.invalid/s"),
            callbacks = MetadataEnrichmentCallbacks(),
        )
        assertEquals("Pilot Title", ep1.name)
        assertTrue(ep1.description!!.contains("||DATE:2020-01-01||Pilot overview"))
    }

    @Test
    fun `player pause rating badges map every RatingSource to its own badge`() {
        listOf(
            RatingSource.IMDB to "imdb",
            RatingSource.TMDB to "tmdb",
            RatingSource.ANIDB to "anidb",
            RatingSource.TVMAZE to "tvmaze",
            RatingSource.KITSU to "kitsu",
            RatingSource.ANILIST to "anilist",
            RatingSource.MAL to "mal",
        ).forEach { (source, expectedKey) ->
            val payload = PlayerSyncStateBuilder.buildMetadataUpdatePayload(
                plot = null,
                year = 2024,
                tags = emptyList(),
                contentRating = null,
                rating = 8.0,
                isProbing = false,
                isScraping = false,
                backdropUrl = null,
                logoUrl = null,
                currentLinkIndex = 0,
                failedLinks = emptyMap(),
                links = emptyList(),
                liveFileSize = 0L,
                providerName = "Test",
                episodes = emptyList(),
                currentEpisodeId = null,
                currentEpisodeNumber = 1,
                currentSeasonNumber = 1,
                seriesPosterUrl = null,
                episodeHistoryLookup = EpisodeHistoryLookup(emptyMap()),
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                videoTracks = emptyList(),
                proxyAudioTracks = emptyList(),
                proxySubtitleTracks = emptyList(),
                proxyVideoTracks = emptyList(),
                autoFetchedSubtitleTracks = emptyList(),
                startPositionMs = 0L,
                title = "Episode 1",
                activeShader = null,
                activeLazyVideoTrackUrl = null,
                activeLazyAudioTrackUrl = null,
                resolution = null,
                activeSubtitleOverrideEnabled = false,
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
                resolvedImdbId = null,
                episodeScore = 8.4,
                episodeRatingSource = source,
            )
            assertEquals(1, payload.value.ratingBadges.size)
            assertEquals(expectedKey, payload.value.ratingBadges.first().source)
            assertEquals("8.4", payload.value.ratingBadges.first().scoreText)
            assertTrue(!payload.value.ratingBadges.first().iconUrl.isNullOrBlank(), "Expected iconUrl for $source")
        }
    }
}
