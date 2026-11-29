package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.desktop.tracking.TrackerIds
import com.lagradost.cloudstream3.desktop.tracking.UnifiedWatchStatus
import com.lagradost.cloudstream3.newEpisode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class EpisodePresentationTest {

    private val dummyApi = object : MainAPI() {
        override var name = "TestApi"
        override var mainUrl = "https://example.invalid"
    }

    @Test
    fun `formatEpisodeTrackerSyncedLabel reflects completion vs watching in provider`() {
        val completedSimkl = EpisodeTrackerBadgeState(
            providerId = TrackerIds.SIMKL,
            displayName = "SIMKL",
            shortTag = "SK",
            accentColorHex = 0xFF00B7FFL,
            syncedColorHex = 0xFF22D3EEL,
            effectiveEpisode = 1,
            isSynced = true,
            isSyncing = false,
            watchStatus = UnifiedWatchStatus.COMPLETED,
            seriesScore100 = 80,
        )
        assertEquals("Completed in SIMKL", formatEpisodeTrackerSyncedLabel(completedSimkl, compact = false))
        assertEquals("Completed", formatEpisodeTrackerSyncedLabel(completedSimkl, compact = true))

        val watchingSimkl = completedSimkl.copy(watchStatus = UnifiedWatchStatus.WATCHING)
        assertEquals("Watched in SIMKL", formatEpisodeTrackerSyncedLabel(watchingSimkl, compact = false))
        assertEquals("Watched", formatEpisodeTrackerSyncedLabel(watchingSimkl, compact = true))

        val completedAniList = completedSimkl.copy(providerId = TrackerIds.ANILIST, displayName = "AniList", shortTag = "AL")
        assertEquals("Completed in AniList", formatEpisodeTrackerSyncedLabel(completedAniList, compact = false))
    }

    @Test
    fun `episodeUserRatingKey validates episode number and defaults season to 1`() {
        val noEp = dummyApi.newEpisode("ep_none") {
            this.episode = null
            this.season = 2
        }
        assertNull(episodeUserRatingKey(noEp))

        val zeroEp = dummyApi.newEpisode("ep_zero") {
            this.episode = 0
            this.season = 2
        }
        assertNull(episodeUserRatingKey(zeroEp))

        val epWithoutSeason = dummyApi.newEpisode("ep_1") {
            this.episode = 3
            this.season = null
        }
        assertEquals(1 to 3, episodeUserRatingKey(epWithoutSeason))

        val seasonTwoEp = dummyApi.newEpisode("ep_s2e4") {
            this.episode = 4
            this.season = 2
        }
        assertEquals(2 to 4, episodeUserRatingKey(seasonTwoEp))
    }

    @Test
    fun `footer renders Completed in SIMKL and interactive episode rating picker`() = runComposeUiTest {
        val badges = listOf(
            EpisodeTrackerBadgeState(
                providerId = TrackerIds.SIMKL,
                displayName = "SIMKL",
                shortTag = "SK",
                accentColorHex = 0xFF00B7FFL,
                syncedColorHex = 0xFF22D3EEL,
                effectiveEpisode = 1,
                isSynced = true,
                isSyncing = false,
                watchStatus = UnifiedWatchStatus.COMPLETED,
                seriesScore100 = 0,
            ),
        )
        var userRating100 by mutableStateOf<Int?>(null)
        var openedTrackerId: String? = null

        setContent {
            MaterialTheme {
                Box(modifier = Modifier.size(480.dp, 260.dp)) {
                    EpisodeTrackerWatchedFooter(
                        badges = badges,
                        isWatchedOrSynced = true,
                        userRating100 = userRating100,
                        onOpenTrackerDrawer = { openedTrackerId = it },
                        onRateEpisode = { next -> userRating100 = next },
                    )
                }
            }
        }

        waitForIdle()
        onNodeWithText("Completed in SIMKL").assertIsDisplayed()
        onNodeWithText("Not rated").assertIsDisplayed()

        onNodeWithText("Completed in SIMKL").performClick()
        assertEquals(TrackerIds.SIMKL, openedTrackerId)

        onNodeWithText("Not rated").performClick()
        waitForIdle()
        onNodeWithText("9").performClick()
        waitForIdle()

        assertEquals(90, userRating100)
        onNodeWithText("9/10").assertIsDisplayed()

        onNodeWithText("9/10").performClick()
        waitForIdle()
        onNodeWithText("Clear").performClick()
        waitForIdle()

        assertNull(userRating100)
        onNodeWithText("Not rated").assertIsDisplayed()
    }
}
