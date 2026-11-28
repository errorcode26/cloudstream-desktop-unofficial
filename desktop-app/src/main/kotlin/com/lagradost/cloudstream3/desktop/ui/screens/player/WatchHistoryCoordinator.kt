package com.lagradost.cloudstream3.desktop.ui.screens.player

import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.desktop.domain.history.interactor.UpsertWatchHistory
import com.lagradost.cloudstream3.desktop.domain.player.interactor.SavePlaybackProgress
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.WatchHistory

internal object WatchHistoryCoordinator {

    /**
     * Saves the current episode watch progress.
     * If the current episode is completed (explicitly completed or >= WATCHED_THRESHOLD) and
     * [hasNextEpisode] is true, it also creates or updates a queued placeholder for [nextEpisode] so
     * the user can smoothly continue watching from the home/continue-watching row.
     */
    suspend fun saveWithNextEpisodeQueue(
        history: WatchHistory,
        hasNextEpisode: Boolean,
        nextEpisode: Episode?,
        saveProgress: SavePlaybackProgress,
        forceNotify: Boolean = false,
        allowCompletion: Boolean = true,
    ) {
        val currentDurSec = history.duration
        val currentPosSec = history.position
        val percentage = if (currentDurSec > 0) currentPosSec.toFloat() / currentDurSec else 0f
        val isCompleted = allowCompletion && percentage >= UpsertWatchHistory.WATCHED_THRESHOLD && currentDurSec > 0

        val finalHistory = if (isCompleted) {
            history.copy(position = currentDurSec)
        } else {
            history
        }

        saveProgress.await(finalHistory, forceNotify = forceNotify)

        if (isCompleted && hasNextEpisode && nextEpisode != null) {
            val nextEpReleaseStatus = com.lagradost.cloudstream3.desktop.ui.screens.details.parseEpisodeReleaseStatus(nextEpisode)
            val isNextEpUnreleased = nextEpReleaseStatus.isUnreleased ||
                nextEpReleaseStatus.isMissingFromProvider ||
                nextEpisode.data.startsWith("unreleased_") ||
                nextEpisode.data.startsWith("synthetic_") ||
                nextEpisode.data.isBlank()

            if (!isNextEpUnreleased) {
                val existingNext = DesktopDataStore.getEpisodeWatched(
                    parentId = history.parentId,
                    episodeId = nextEpisode.data,
                )
                if (existingNext == null) {
                    val nextEpHistory = WatchHistory(
                        parentId = history.parentId,
                        showName = history.showName,
                        showUrl = history.showUrl,
                        apiName = history.apiName,
                        posterUrl = history.posterUrl,
                        episodeThumbnailUrl = nextEpisode.posterUrl ?: history.posterUrl,
                        screenshotUrl = null,
                        episode = nextEpisode.episode,
                        season = nextEpisode.season,
                        episodeId = nextEpisode.data,
                        position = 0,
                        duration = 0,
                        updateTime = System.currentTimeMillis() + 1000,
                        episodeName = nextEpisode.name,
                        episodeDescription = nextEpisode.description,
                    )
                    saveProgress.awaitQueued(nextEpHistory, forceNotify = forceNotify)
                } else {
                    saveProgress.await(
                        existingNext.copy(
                            updateTime = System.currentTimeMillis() + 1000,
                            episodeThumbnailUrl = existingNext.episodeThumbnailUrl ?: nextEpisode.posterUrl ?: history.posterUrl,
                        ),
                        forceNotify = forceNotify,
                    )
                }
            }
        }
    }
}
