package com.lagradost.cloudstream3.desktop.metadata

import com.fasterxml.jackson.databind.ObjectMapper
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.metadata.providers.AniZipMetadataProvider
import com.lagradost.cloudstream3.desktop.ui.screens.details.TmdbEnrichmentService
import com.lagradost.cloudstream3.newAnimeLoadResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AniZipMetadataProviderTest {

    private val mapper = ObjectMapper()
    private val testApi = object : MainAPI() {}

    @Test
    fun `applyAniZipJson extracts clearlogo and tmdb imdb cross-mappings even without episodes`() = runBlocking {
        val loaded = testApi.newAnimeLoadResponse(
            name = "Sample Anime Movie",
            url = "https://example.invalid/anime-movie",
            type = TvType.AnimeMovie,
        ) {}

        val json = mapper.readTree(
            """
            {
              "mappings": {
                "anilist_id": 101922,
                "mal_id": 38000,
                "themoviedb_id": 635302,
                "imdb_id": "tt11032374"
              },
              "images": [
                { "coverType": "Fanart", "url": "https://cdn.example.invalid/fanart.jpg" },
                { "coverType": "Clearlogo", "language": "ja", "url": "https://cdn.example.invalid/logo-ja.png" },
                { "coverType": "Clearlogo", "language": "en", "url": "//image.tmdb.org/t/p/w500/anime-en.png" }
              ]
            }
            """.trimIndent(),
        )

        var resolvedTmdbCallback: Int? = -1
        var resolvedAnilistCallback: Int? = null
        var resolvedLogoCallback: String? = null

        AniZipMetadataProvider.applyAniZipJson(
            loaded = loaded,
            rootNode = json,
            callbacks = MetadataEnrichmentCallbacks(
                onLogoLoaded = { resolvedLogoCallback = it },
                onIdentityResolved = { tmdbId, _, anilistId, _ ->
                    resolvedTmdbCallback = tmdbId
                    resolvedAnilistCallback = anilistId
                },
            ),
        )

        assertEquals("635302", loaded.syncData["tmdb"])
        assertEquals("tt11032374", loaded.syncData["imdb"])
        assertEquals("101922", loaded.syncData["anilist"])
        assertEquals("38000", loaded.syncData["mal"])
        assertEquals(null, resolvedTmdbCallback)
        assertEquals(101922, resolvedAnilistCallback)
        assertEquals("https://image.tmdb.org/t/p/original/anime-en.png", loaded.logoUrl)
        assertEquals("https://image.tmdb.org/t/p/original/anime-en.png", resolvedLogoCallback)
    }

    @Test
    fun `pickBestTmdbLogoUrl always selects original resolution for PNG logos`() {
        val logosNode = mapper.readTree(
            """
            [
              { "file_path": "/sample_logo.png", "iso_639_1": "en", "vote_average": 5.5, "vote_count": 10 }
            ]
            """.trimIndent(),
        )

        val resolved = TmdbEnrichmentService.pickBestTmdbLogoUrl(
            logosNode = logosNode,
            cleanName = "Sample Show",
            enforceSubtitleVoteGate = true,
        )

        assertEquals("https://image.tmdb.org/t/p/original/sample_logo.png", resolved)
    }
}
