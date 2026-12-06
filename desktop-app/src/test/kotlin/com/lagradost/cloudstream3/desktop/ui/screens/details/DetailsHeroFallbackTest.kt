package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import coil3.asImage
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.repo.HeroMeta
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.EnrichmentPhase
import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class DetailsHeroFallbackTest {

    private val dummyApi = object : MainAPI() {
        override var name = "TestApi"
        override var mainUrl = "https://example.invalid"
    }

    @Test
    fun `isGenuineLandscapeBackdrop rejects null posters and portrait or square dimensions`() {
        Bitmap().use { landscapeBmp ->
            landscapeBmp.allocPixels(ImageInfo.makeN32Premul(32, 18))
            Bitmap().use { portraitBmp ->
                portraitBmp.allocPixels(ImageInfo.makeN32Premul(18, 32))
                Bitmap().use { squareBmp ->
                    squareBmp.allocPixels(ImageInfo.makeN32Premul(24, 24))

                    assertFalse(isGenuineLandscapeBackdrop(null))
                    assertFalse(
                        isGenuineLandscapeBackdrop(
                            DetailsArtwork(ArtworkCandidate("https://cdn.example/p.jpg", isPoster = true), landscapeBmp.asImage()),
                        ),
                    )
                    assertFalse(
                        isGenuineLandscapeBackdrop(
                            DetailsArtwork(ArtworkCandidate("https://cdn.example/bg.jpg", isPoster = false), portraitBmp.asImage()),
                        ),
                    )
                    assertFalse(
                        isGenuineLandscapeBackdrop(
                            DetailsArtwork(ArtworkCandidate("https://cdn.example/sq.jpg", isPoster = false), squareBmp.asImage()),
                        ),
                    )
                    assertTrue(
                        isGenuineLandscapeBackdrop(
                            DetailsArtwork(ArtworkCandidate("https://cdn.example/bg.jpg", isPoster = false), landscapeBmp.asImage()),
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun `shouldShowHeroFallbackCard waits for enrichment and hides when genuine backdrop exists`() {
        assertFalse(shouldShowHeroFallbackCard(isLoading = true, hasGenuineBackdrop = false, enrichmentPhase = EnrichmentPhase.Complete))
        assertFalse(shouldShowHeroFallbackCard(isLoading = false, hasGenuineBackdrop = true, enrichmentPhase = EnrichmentPhase.Complete))
        assertFalse(shouldShowHeroFallbackCard(isLoading = false, hasGenuineBackdrop = false, enrichmentPhase = EnrichmentPhase.Idle))
        assertFalse(shouldShowHeroFallbackCard(isLoading = false, hasGenuineBackdrop = false, enrichmentPhase = EnrichmentPhase.InProgress))
        assertTrue(shouldShowHeroFallbackCard(isLoading = false, hasGenuineBackdrop = false, enrichmentPhase = EnrichmentPhase.Complete))
        assertTrue(shouldShowHeroFallbackCard(isLoading = false, hasGenuineBackdrop = false, enrichmentPhase = null))
    }

    @Test
    fun `resolveHeroFallbackCandidates prioritizes posterUrl then preloadedPoster then screenshots then episode thumbnail`() = runBlocking {
        val epS1 = dummyApi.newEpisode("https://example.invalid/e1") {
            this.season = 1
            this.episode = 1
            this.posterUrl = "/ep-s1.jpg"
        }
        val epS2 = dummyApi.newEpisode("https://example.invalid/e2") {
            this.season = 2
            this.episode = 1
            this.posterUrl = "/ep-s2.jpg"
        }
        val seriesWithPoster = dummyApi.newTvSeriesLoadResponse(
            name = "Show",
            url = "https://example.invalid/show",
            type = TvType.TvSeries,
            episodes = listOf(epS1, epS2),
        ) {
            this.posterUrl = "/poster.jpg"
        }

        val candidatesWithPoster = resolveHeroFallbackCandidates(
            provider = dummyApi,
            data = seriesWithPoster,
            preloadedPoster = "/preloaded.jpg",
            screenshots = listOf("/screen1.jpg"),
            selectedSeason = 2,
        )
        assertEquals(
            listOf(
                ArtworkCandidate("https://example.invalid/poster.jpg", isPoster = true),
                ArtworkCandidate("https://example.invalid/preloaded.jpg", isPoster = true),
                ArtworkCandidate("https://example.invalid/screen1.jpg", isPoster = false),
                ArtworkCandidate("https://example.invalid/ep-s2.jpg", isPoster = false),
            ),
            candidatesWithPoster,
        )

        val animeWithoutPoster = dummyApi.newAnimeLoadResponse(
            name = "Anime",
            url = "https://example.invalid/anime",
            type = TvType.Anime,
        ) {
            this.episodes = mutableMapOf(DubStatus.Subbed to listOf(epS1, epS2))
        }
        val episodeOnlyCandidates = resolveHeroFallbackCandidates(
            provider = dummyApi,
            data = animeWithoutPoster,
            preloadedPoster = null,
            screenshots = emptyList(),
            selectedSeason = 2,
        )
        assertEquals(
            listOf(ArtworkCandidate("https://example.invalid/ep-s2.jpg", isPoster = false)),
            episodeOnlyCandidates,
        )
    }

    @Test
    fun `shouldShowHomeHeroFallbackCard waits for meta and triggers when backdrop is missing or equals poster`() {
        val baseMeta = HeroMeta(
            title = "Sample",
            backdropUrl = null,
            logoUrl = null,
            tags = null,
            plot = null,
            score = null,
            year = null,
            type = TvType.Anime,
            contentRating = null,
            duration = null,
        )
        assertFalse(shouldShowHomeHeroFallbackCard(isCompact = true, meta = baseMeta, posterUrl = "https://cdn.example/poster.jpg"))
        assertFalse(shouldShowHomeHeroFallbackCard(isCompact = false, meta = null, posterUrl = "https://cdn.example/poster.jpg"))
        assertFalse(shouldShowHomeHeroFallbackCard(isCompact = false, meta = baseMeta, posterUrl = null))
        assertTrue(shouldShowHomeHeroFallbackCard(isCompact = false, meta = baseMeta, posterUrl = "https://cdn.example/poster.jpg"))
        assertTrue(
            shouldShowHomeHeroFallbackCard(
                isCompact = false,
                meta = baseMeta.copy(backdropUrl = "https://cdn.example/poster.jpg"),
                posterUrl = "https://cdn.example/poster.jpg",
            ),
        )
        assertFalse(
            shouldShowHomeHeroFallbackCard(
                isCompact = false,
                meta = baseMeta.copy(backdropUrl = "https://cdn.example/backdrop.jpg"),
                posterUrl = "https://cdn.example/poster.jpg",
            ),
        )
    }

    @Test
    fun `computeFallbackCardSize matches measured portrait and landscape aspect ratios and bounds`() {
        val (portraitW, portraitH) = computeFallbackCardSize(
            imageWidth = 600,
            imageHeight = 900,
            isPosterCandidate = true,
            isCompactHeight = false,
            isMediumHeight = false,
        )
        assertEquals(410.dp, portraitH)
        assertTrue(portraitW < portraitH)

        val (landscapeW, landscapeH) = computeFallbackCardSize(
            imageWidth = 1280,
            imageHeight = 720,
            isPosterCandidate = false,
            isCompactHeight = false,
            isMediumHeight = false,
        )
        assertEquals(440.dp, landscapeW)
        assertTrue(landscapeW > landscapeH)

        val (clampedW, clampedH) = computeFallbackCardSize(
            imageWidth = 600,
            imageHeight = 900,
            isPosterCandidate = true,
            isCompactHeight = false,
            isMediumHeight = false,
            maxCardHeight = 300.dp,
            maxCardWidth = 180.dp,
        )
        assertEquals(180.dp, clampedW)
        assertEquals(270.dp, clampedH)
    }

    @Test
    fun `DetailsHeroFallbackCard renders poster image cleanly when composed`() {
        Bitmap().use { bitmap ->
            bitmap.allocPixels(ImageInfo.makeN32Premul(200, 300))
            val artwork = DetailsArtwork(
                candidate = ArtworkCandidate("https://cdn.example/poster.jpg", isPoster = true),
                image = bitmap.asImage(),
            )
            runComposeUiTest {
                setContent {
                    Box {
                        DetailsHeroFallbackCard(
                            artwork = artwork,
                            title = "Showcase Title",
                            isCompactHeight = false,
                            isMediumHeight = false,
                            statsOverlayAlpha = 0f,
                            modifier = Modifier,
                        )
                    }
                }
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithContentDescription("Showcase Title").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithContentDescription("Showcase Title").assertIsDisplayed()
            }
        }
    }
}
