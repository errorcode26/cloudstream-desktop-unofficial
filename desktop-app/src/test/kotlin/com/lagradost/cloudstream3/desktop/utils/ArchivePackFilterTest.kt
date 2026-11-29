package com.lagradost.cloudstream3.desktop.utils

import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.ui.VideoLaunchData
import com.lagradost.cloudstream3.desktop.ui.screens.details.EpisodeSectionState
import com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiState
import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.common.storage.WatchHistory
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ArchivePackFilterTest {

    private val dummyApi = object : MainAPI() {
        override var name = "TestProvider"
        override var mainUrl = "https://example.invalid"
    }

    @Test
    fun `filters archive extension episodes in url and json data`() = runBlocking {
        val zipUrlEp = dummyApi.newEpisode("https://cdn.example.invalid/files/Show.S01.1080p.zip?dl=1") {
            name = "Episode 21"
            season = 1
            episode = 21
        }
        val rarJsonEp = dummyApi.newEpisode("""{"url":"https:\/\/dl.example.invalid\/Season1.7z","id":22}""") {
            name = "Episode 22"
            season = 1
            episode = 22
        }
        val tarNameEp = dummyApi.newEpisode("ep-23") {
            name = "Season 1 Pack.rar"
            season = 1
            episode = 23
        }
        val zipTldHostEp = dummyApi.newEpisode("https://cdn.zip/stream/episode-5.mkv") {
            name = "Episode 5"
            season = 1
            episode = 5
        }

        assertTrue(ArchivePackFilter.isArchiveOrSeasonPackEpisode(zipUrlEp))
        assertTrue(ArchivePackFilter.isArchiveOrSeasonPackEpisode(rarJsonEp))
        assertTrue(ArchivePackFilter.isArchiveOrSeasonPackEpisode(tarNameEp))
        assertFalse(ArchivePackFilter.isArchiveOrSeasonPackEpisode(zipTldHostEp))
    }

    @Test
    fun `filters scene season pack entries lacking episode identifiers`() = runBlocking {
        val realEp = dummyApi.newEpisode("ep-20") {
            name = "Episode 20"
            season = 1
            episode = 20
        }
        val scenePackNoExt = dummyApi.newEpisode("ep-21") {
            name = "S01 – Sample.Show.S01.1080p.WEB-DL.H264"
            description = "Runtime: 1h 20m"
            season = 1
            episode = 21
        }
        val batchBracketEp = dummyApi.newEpisode("ep-22") {
            name = "Season 1 Batch [ZIP]"
            season = 1
            episode = 22
        }
        val rangePackEp = dummyApi.newEpisode("ep-23") {
            name = "Sample Show E01-E20 1080p Pack"
            season = 1
            episode = 23
        }

        assertFalse(ArchivePackFilter.isArchiveOrSeasonPackEpisode(realEp))
        assertTrue(ArchivePackFilter.isArchiveOrSeasonPackEpisode(scenePackNoExt))
        assertTrue(ArchivePackFilter.isArchiveOrSeasonPackEpisode(batchBracketEp))
        assertTrue(ArchivePackFilter.isArchiveOrSeasonPackEpisode(rangePackEp))
    }

    @Test
    fun `preserves legitimate episode titles containing similar words or scene tags`() = runBlocking {
        val sceneSingleEp = dummyApi.newEpisode("s1e5") {
            name = "Sample.Show.S01E05.1080p.WEB-DL"
            season = 1
            episode = 5
        }
        val animeNumberedEp = dummyApi.newEpisode("s2e12") {
            name = "[Group] Sample Show S2 - 12 (1080p)"
            season = 2
            episode = 12
        }
        val wordZipEp = dummyApi.newEpisode("s1e4") {
            name = "Zip Line Rescue"
            season = 1
            episode = 4
        }
        val wordPackEp = dummyApi.newEpisode("s1e6") {
            name = "The Wolf Pack"
            season = 1
            episode = 6
        }
        val doublePartPremiere = dummyApi.newEpisode("s1e1") {
            name = "E01-E02 Premiere 1080p"
            season = 1
            episode = 1
        }

        assertFalse(ArchivePackFilter.isArchiveOrSeasonPackEpisode(sceneSingleEp))
        assertFalse(ArchivePackFilter.isArchiveOrSeasonPackEpisode(animeNumberedEp))
        assertFalse(ArchivePackFilter.isArchiveOrSeasonPackEpisode(wordZipEp))
        assertFalse(ArchivePackFilter.isArchiveOrSeasonPackEpisode(wordPackEp))
        assertFalse(ArchivePackFilter.isArchiveOrSeasonPackEpisode(doublePartPremiere))
    }

    @Test
    fun `sanitizeLoadResponse and player state strip archive packs across tv and anime responses`() = runBlocking {
        val realEpisodes = (1..20).map { num ->
            dummyApi.newEpisode("ep-$num") {
                name = "Episode $num"
                season = 1
                episode = num
            }
        }
        val packEpisodes = listOf(
            dummyApi.newEpisode("ep-21") {
                name = "S01 – Sample.Show.S01.1080p.NF.WEB-DL"
                season = 1
                episode = 21
            },
            dummyApi.newEpisode("https://cdn.example.invalid/S01.zip") {
                name = "Episode 22"
                season = 1
                episode = 22
            },
        )
        val combined = realEpisodes + packEpisodes

        val tvResp = dummyApi.newTvSeriesLoadResponse("Sample Show", "https://example.invalid/show", TvType.TvSeries, combined) {}
        val stateBeforeSanitize = PlayerUiState(
            launchData = VideoLaunchData(
                links = emptyList(),
                initialIndex = 0,
                title = "Sample Show - S1E20",
                subtitles = emptyList(),
                startPositionMs = 0L,
                history = WatchHistory(
                    parentId = "p0_TestProvider_show",
                    showName = "Sample Show",
                    showUrl = "https://example.invalid/show",
                    apiName = "TestProvider",
                    posterUrl = null,
                    episodeThumbnailUrl = null,
                    screenshotUrl = null,
                    episode = 20,
                    season = 1,
                    episodeId = "ep-20",
                    position = 0L,
                    duration = 0L,
                ),
                loadResponse = tvResp,
            ),
        )
        assertEquals(20, stateBeforeSanitize.episodes.size)
        assertNull(stateBeforeSanitize.nextEpisodeData)

        ArchivePackFilter.sanitizeLoadResponse(tvResp)
        assertEquals(20, tvResp.episodes.size)
        assertEquals(20, tvResp.episodes.last().episode)

        val animeResp = dummyApi.newAnimeLoadResponse("Sample Anime", "https://example.invalid/anime", TvType.Anime) {}.apply {
            episodes = mutableMapOf(DubStatus.Subbed to combined)
        }
        val resolvedRaw = EpisodeSectionState.resolveRawEpisodes(animeResp, DubStatus.Subbed)
        assertEquals(20, resolvedRaw.size)
        assertEquals(listOf(1), EpisodeSectionState.resolveSeasons(animeResp))
        ArchivePackFilter.sanitizeLoadResponse(animeResp)
        assertEquals(20, animeResp.episodes[DubStatus.Subbed]?.size)
    }

    @Test
    fun `filters archive extractor links without dropping streamable pack files`() = runBlocking {
        val zipLink = newExtractorLink("Mirror", "1080p Pack.zip", "https://cdn.example.invalid/S01.zip", ExtractorLinkType.VIDEO) {
            quality = Qualities.P1080.value
        }
        val mkvFromPackLink = newExtractorLink("Addon", "Show.S01.1080p.BluRay - S01E05.mkv", "https://cdn.example.invalid/stream/ep5.mkv", ExtractorLinkType.VIDEO) {
            quality = Qualities.P1080.value
        }

        assertTrue(ArchivePackFilter.isArchiveLink(zipLink))
        assertFalse(ArchivePackFilter.isArchiveLink(mkvFromPackLink))
    }
}
