package com.lagradost.cloudstream3.desktop.metadata

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ArtworkArbitratorTest {

    @Test
    fun `tmdb upgrades low-res scraper and cinemeta cannot downgrade tmdb regardless of completion order`() {
        val arb = ArtworkArbitrator(
            initialBackdropUrl = "https://cdn.example.invalid/thumb.jpg",
            initialLogoUrl = "https://cdn.example.invalid/small-logo.png",
        )

        // Cinemeta arrives first and immediately upgrades scraper assets
        val cinemetaBannerWinner = arb.submitBackdrop("https://images.metahub.space/background/medium/tt1234567/img", ArtworkSource.CINEMETA)
        val cinemetaLogoWinner = arb.submitLogo("https://images.metahub.space/logo/medium/tt1234567/img", ArtworkSource.CINEMETA)
        assertEquals("https://images.metahub.space/background/medium/tt1234567/img", cinemetaBannerWinner)
        assertEquals("https://images.metahub.space/logo/medium/tt1234567/img", cinemetaLogoWinner)

        // TMDB arrives second with crisp original backdrop and logo assets and wins
        val tmdbBannerWinner = arb.submitBackdrop("https://image.tmdb.org/t/p/original/hero.jpg", ArtworkSource.TMDB)
        val tmdbLogoWinner = arb.submitLogo("https://image.tmdb.org/t/p/original/title.png", ArtworkSource.TMDB)
        assertEquals("https://image.tmdb.org/t/p/original/hero.jpg", tmdbBannerWinner)
        assertEquals("https://image.tmdb.org/t/p/original/title.png", tmdbLogoWinner)

        // Subsequent late secondary or Cinemeta emissions do not overwrite TMDB
        assertNull(arb.submitBackdrop("https://cdn.example.invalid/anilist-banner.jpg", ArtworkSource.SECONDARY))
        assertNull(arb.submitLogo("https://images.metahub.space/logo/medium/tt1234567/img", ArtworkSource.CINEMETA))

        assertEquals("https://image.tmdb.org/t/p/original/hero.jpg", arb.bestBackdrop())
        assertEquals("https://image.tmdb.org/t/p/original/title.png", arb.bestLogo())
    }

    @Test
    fun `cinemeta landscape banner beats tmdb portrait poster fallback and retains ordered fallbacks`() {
        val arb = ArtworkArbitrator()

        val posterFallbackWinner = arb.submitBackdrop(
            "https://image.tmdb.org/t/p/original/poster.jpg",
            ArtworkSource.TMDB,
            isPosterFallback = true,
        )
        assertEquals("https://image.tmdb.org/t/p/original/poster.jpg", posterFallbackWinner)

        val cinemetaBannerWinner = arb.submitBackdrop(
            "https://images.metahub.space/background/medium/tt9999999/img",
            ArtworkSource.CINEMETA,
            isPosterFallback = false,
        )
        assertEquals("https://images.metahub.space/background/medium/tt9999999/img", cinemetaBannerWinner)

        // Logo missing from TMDB is seamlessly filled by Cinemeta
        assertEquals(
            "https://images.metahub.space/logo/medium/tt9999999/img",
            arb.submitLogo("https://images.metahub.space/logo/medium/tt9999999/img", ArtworkSource.CINEMETA),
        )
        assertEquals(
            listOf(
                "https://images.metahub.space/logo/original/tt9999999/img",
                "https://images.metahub.space/logo/large/tt9999999/img",
                "https://images.metahub.space/logo/medium/tt9999999/img",
            ),
            arb.orderedLogos(),
        )
    }

    @Test
    fun `svg vector logo beats downscaled raster while secondary never overrides priority`() {
        val arb = ArtworkArbitrator()
        arb.submitLogo("https://images.metahub.space/logo/medium/tt0001111/img", ArtworkSource.CINEMETA)
        val svgWinner = arb.submitLogo("https://image.tmdb.org/t/p/original/vector-logo.svg", ArtworkSource.TMDB)
        assertEquals("https://image.tmdb.org/t/p/original/vector-logo.svg", svgWinner)
        assertNull(arb.submitLogo("https://cdn.example.invalid/anizip-logo.png", ArtworkSource.SECONDARY))
        assertEquals("https://image.tmdb.org/t/p/original/vector-logo.svg", arb.bestLogo())
    }
}
