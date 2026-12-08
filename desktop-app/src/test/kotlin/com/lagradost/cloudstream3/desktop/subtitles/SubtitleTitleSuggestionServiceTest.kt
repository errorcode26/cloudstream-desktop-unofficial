package com.lagradost.cloudstream3.desktop.subtitles

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.desktop.stremio.StremioManifestParser
import com.lagradost.cloudstream3.desktop.stremio.StremioTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SubtitleTitleSuggestionServiceTest {
    private val mapper = jacksonObjectMapper()

    @Test
    fun `parseQueryAndYear strips release tags and extracts year`() {
        val (title, year) = SubtitleTitleSuggestionService.parseQueryAndYear("Sample Movie (2022) 1080p BluRay x265")
        assertEquals("Sample Movie", title)
        assertEquals(2022, year)

        val (seriesTitle, seriesYear) = SubtitleTitleSuggestionService.parseQueryAndYear("Fixture Series S02E05 2021 WebRip")
        assertEquals("Fixture Series", seriesTitle)
        assertEquals(2021, seriesYear)
    }

    @Test
    fun `parseCatalogMeta and parseTmdbItem merge cleanly with richer release year`() {
        val catalogMeta = mapper.readTree(
            """
            {
              "id": "tt7654321",
              "type": "series",
              "name": "Example Horizon",
              "releaseInfo": "2019–2023"
            }
            """.trimIndent(),
        )
        val tmdbItem = mapper.readTree(
            """
            {
              "id": 445566,
              "media_type": "tv",
              "name": "Example Horizon",
              "first_air_date": "2019-06-14"
            }
            """.trimIndent(),
        )
        val otherMovie = mapper.readTree(
            """
            {
              "id": "tt1112223",
              "type": "movie",
              "name": "Example Horizon Documentary",
              "releaseInfo": "2020"
            }
            """.trimIndent(),
        )

        val parsedCatalog = SubtitleTitleSuggestionService.parseCatalogMeta(catalogMeta, "series", "Cinemeta")
        val parsedTmdb = SubtitleTitleSuggestionService.parseTmdbItem(tmdbItem, "multi")
        val parsedOther = SubtitleTitleSuggestionService.parseCatalogMeta(otherMovie, "movie", "Cinemeta")

        assertNotNull(parsedCatalog)
        assertNotNull(parsedTmdb)
        assertNotNull(parsedOther)

        val merged = SubtitleTitleSuggestionService.mergeAndRankSuggestions(
            raw = listOf(parsedTmdb!!, parsedCatalog!!, parsedOther!!),
            cleanQuery = "Example Horizon",
            targetYear = 2019,
            preferredType = "series",
            limit = 6,
        )

        assertEquals(2, merged.size)
        val top = merged.first()
        assertEquals("Example Horizon", top.title)
        assertEquals("2019–2023", top.releaseYear)
        assertEquals(2019, top.year)
        assertEquals("series", top.mediaType)
        assertEquals("tt7654321", top.imdbId)
        assertEquals(445566, top.tmdbId)
    }

    @Test
    fun `manifest parser captures searchable catalogs and transport preserves subtitle colons`() {
        val manifestJson = """
            {
              "id": "org.example.meta",
              "name": "Example Metadata",
              "resources": ["catalog", "meta"],
              "types": ["movie", "series"],
              "catalogs": [
                {
                  "type": "movie",
                  "id": "custom_movies",
                  "name": "Movies",
                  "extra": [{"name": "search", "isRequired": false}]
                },
                {
                  "type": "series",
                  "id": "curated_only",
                  "name": "Curated"
                }
              ]
            }
        """.trimIndent()

        val manifest = StremioManifestParser.parse("https://addon.example.com/manifest.json", manifestJson)
        assertTrue(manifest.catalogs[0].supportsSearch)
        assertFalse(manifest.catalogs[1].supportsSearch)

        val subUrl = StremioTransport.buildSubtitleUrl(
            manifestUrl = "https://subs.example.com/cfg/manifest.json?key=abc",
            type = "series",
            id = "tt1234567:2:5",
        )
        assertEquals("https://subs.example.com/cfg/subtitles/series/tt1234567:2:5.json?key=abc", subUrl)

        val searchUrl = StremioTransport.buildCatalogSearchUrl(
            manifestUrl = "https://addon.example.com/manifest.json?token=t1",
            type = "movie",
            catalogId = "custom_movies",
            searchQuery = "Sample Film",
        )
        assertEquals(
            "https://addon.example.com/catalog/movie/custom_movies/search=Sample%20Film.json?token=t1",
            searchUrl,
        )

        assertNull(
            SubtitleTitleSuggestionService.parseCatalogMeta(
                mapper.readTree("""{"id":"kitsu:42","type":"series","name":"Non Imdb"}"""),
                "series",
                "Addon",
            ),
        )
    }
}
