package com.lagradost.cloudstream3.desktop.ui.screens.player.contract

import androidx.compose.runtime.Immutable
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.desktop.ui.VideoLaunchData
import com.lagradost.cloudstream3.desktop.ui.base.UiState
import com.lagradost.cloudstream3.utils.ExtractorLink

@Immutable
data class PlayerUiState(
    val launchData: VideoLaunchData? = null,
    val nextEpisodeError: PlayerError? = null,
    val nextEpisodeLinks: List<ExtractorLink> = emptyList(),
    val nextEpisodeSubtitles: List<SubtitleFile> = emptyList(),
    val targetEpisodeData: Episode? = null,
    val failedLinks: Map<String, String> = emptyMap(),
    val countdownToNextEpisode: Int? = null,
    val autoPlayEnabled: Boolean = true,
    val consecutiveAutoplayCount: Int = 0,
    val showInactivityPrompt: Boolean = false,
    val sleepTimerMode: String = "OFF",
    val sleepTimerRemainingSec: Int? = null,
    val reloadNonce: Int = 0,
    val engineReloadNonce: Int = 0,
    /** Single source of truth for the scrape/playback pipeline state. */
    val phase: PlayerPhase = PlayerPhase.Idle,
) : UiState {

    // ---------------------------------------------------------------------------
    // Backward-compat derived properties - the UI reads these; no UI changes needed
    // ---------------------------------------------------------------------------

    val activeLink: ExtractorLink? get() = when (phase) {
        is PlayerPhase.Probing -> phase.link
        is PlayerPhase.Playing -> phase.link
        else -> null
    }

    /** True while the probing spinner should be shown over the video canvas. */
    val isProbingOverlay: Boolean get() =
        phase is PlayerPhase.Scraping || phase is PlayerPhase.Probing

    /** True while a scrape job is running in the background. */
    val isScrapingLinks: Boolean get() = when (phase) {
        is PlayerPhase.Scraping -> true
        is PlayerPhase.Probing -> phase.stillScraping
        is PlayerPhase.Playing -> phase.stillScraping
        else -> false
    }

    /** True while waiting for the first link to arrive (full loading overlay). */
    val isLoadingNextEpisode: Boolean get() = phase is PlayerPhase.Scraping

    val isLoadingPlayback: Boolean get() =
        isProbingOverlay || (phase is PlayerPhase.Playing && phase.link.url in failedLinks)

    // ---------------------------------------------------------------------------
    // Episode list helpers
    // ---------------------------------------------------------------------------

    val episodes: List<Episode> get() {
        val currentData = launchData ?: return emptyList()
        val raw = if (currentData.episodes.isNotEmpty()) {
            currentData.episodes
        } else {
            when (val resp = currentData.loadResponse) {
                is com.lagradost.cloudstream3.TvSeriesLoadResponse -> resp.episodes
                is com.lagradost.cloudstream3.AnimeLoadResponse -> {
                    val exactDub = resp.episodes.entries.firstOrNull { entry ->
                        entry.value.any { it.data == currentData.history.episodeId }
                    }?.key
                    val fallbackDub = exactDub ?: resp.episodes.entries.firstOrNull { entry ->
                        entry.value.any { currentData.history.episode != null && it.episode == currentData.history.episode }
                    }?.key
                    resp.episodes[fallbackDub] ?: resp.episodes.values.firstOrNull() ?: emptyList()
                }
                else -> emptyList()
            }
        }
        return com.lagradost.cloudstream3.desktop.utils.ArchivePackFilter.filterPlayableEpisodes(raw)
    }

    val hasNextEpisode: Boolean get() = nextEpisodeData != null

    val nextEpisodeData: Episode? get() {
        val eps = episodes
        val currentIndex = currentEpisodeIndex(eps)
        if (currentIndex == -1 || currentIndex + 1 >= eps.size) return null
        val nextEp = eps[currentIndex + 1]
        val lockUnreleased = com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.lockUnreleasedEpisodes.value
        val hasPlayableData = nextEp.data.isNotBlank() && !nextEp.data.startsWith("unreleased_") && !nextEp.data.startsWith("synthetic_")
        val hasCachedLinks = com.lagradost.cloudstream3.desktop.ui.screens.player.LinkCache.get(nextEp.data) != null
        if (lockUnreleased && !hasPlayableData && !hasCachedLinks) {
            val status = com.lagradost.cloudstream3.desktop.ui.screens.details.parseEpisodeReleaseStatus(nextEp)
            if (status.isUnreleased) return null
        }
        return nextEp
    }

    val hasPrevEpisode: Boolean get() = currentEpisodeIndex(episodes) > 0

    private fun currentEpisodeIndex(episodes: List<Episode>): Int {
        val history = launchData?.history ?: return -1
        val exact = episodes.indexOfFirst { it.data == history.episodeId }
        if (exact >= 0 || history.episode == null) return exact
        return episodes.indexOfFirst {
            it.episode == history.episode && (history.season == null || it.season == history.season)
        }
    }
}
