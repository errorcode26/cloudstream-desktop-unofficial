package com.lagradost.cloudstream3.desktop.tracking

import com.lagradost.cloudstream3.syncproviders.AuthData
import com.lagradost.cloudstream3.syncproviders.AuthToken
import com.lagradost.cloudstream3.syncproviders.AuthUser
import com.lagradost.cloudstream3.syncproviders.providers.SimklApi
import com.lagradost.cloudstream3.syncproviders.providers.SimklEpisodeSlot
import com.lagradost.cloudstream3.syncproviders.providers.SimklMediaKind
import com.lagradost.cloudstream3.syncproviders.providers.SimklMediaRef
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SimklSeasonTrackingTest {

    @Test
    fun `parseAllItemsJson extracts seasons watched map and resolveSeasonView isolates seasons`() {
        val json = """
            {
              "shows": [
                {
                  "status": "completed",
                  "user_rating": 9,
                  "watched_episodes_count": 20,
                  "total_episodes_count": 30,
                  "show": {
                    "title": "Sample Multi Season Show",
                    "year": 2022,
                    "ids": { "simkl": 5551 }
                  },
                  "seasons": [
                    {
                      "number": 1,
                      "episodes": [
                        {"number": 1}, {"number": 2}, {"number": 3}, {"number": 4}, {"number": 5},
                        {"number": 6}, {"number": 7}, {"number": 8}, {"number": 9}, {"number": 10},
                        {"number": 11}, {"number": 12}, {"number": 13}, {"number": 14}, {"number": 15},
                        {"number": 16}, {"number": 17}, {"number": 18}, {"number": 19}, {"number": 20}
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val items = SimklApi.parseAllItemsJson(json, SimklMediaKind.SHOW)
        assertEquals(1, items.size)
        val item = items.first()
        assertTrue(item.hasPerEpisodeWatchedMap)
        assertEquals(20, item.watchedEpisodeKeys.size)

        val slots = buildList {
            var ord = 0
            for (ep in 1..20) {
                ord++
                add(SimklEpisodeSlot(ordinal = ord, season = 1, episode = ep, aired = true, airDateEpochSec = 1000L))
            }
            for (ep in 1..10) {
                ord++
                add(SimklEpisodeSlot(ordinal = ord, season = 2, episode = ep, aired = true, airDateEpochSec = 2000L))
            }
        }

        val s1View = item.resolveSeasonView(episodeSlots = slots, mappedSeason = 1)
        assertEquals(20, s1View.seasonWatchedCount)
        assertEquals(20, s1View.seasonTotalEpisodes)
        assertTrue(s1View.releaseBounds.isMultiSeasonAggregate)

        val s2View = item.resolveSeasonView(episodeSlots = slots, mappedSeason = 2)
        assertEquals(0, s2View.seasonWatchedCount)
        assertEquals(10, s2View.seasonTotalEpisodes)
        assertTrue(s2View.releaseBounds.isMultiSeasonAggregate)

        val s2Status = UnifiedTrackerStatus(
            providerId = TrackerIds.SIMKL,
            remoteMediaId = item.ref.encode(),
            title = item.title,
            status = item.watchStatus,
            progress = s2View.seasonWatchedCount,
            totalEpisodes = s2View.seasonTotalEpisodes,
            score100 = item.userScore100,
            isFavourite = false,
            posterUrl = null,
            releaseBounds = s2View.releaseBounds,
            mappedSeason = 2,
            watchedEpisodes = s2View.watchedEpisodes,
        )
        assertFalse(s2Status.isEpisodeSynced(2, 1, s2View.releaseBounds))
        assertFalse(s2Status.isEpisodeSynced(1, 1, s2View.releaseBounds))
    }

    @Test
    fun `updateRemoteEntry targets mappedSeason explicitly in sync history payload`() = runBlocking {
        val capturedPosts = mutableListOf<Pair<String, String>>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/sync/activities") -> MockResponse().setBody("""{"tv_shows":{"all":"2026-01-01T00:00:00Z"}}""")
                    path.startsWith("/sync/all-items/shows") -> MockResponse().setBody(
                        """
                        {
                          "shows": [
                            {
                              "status": "watching",
                              "watched_episodes_count": 20,
                              "total_episodes_count": 30,
                              "show": { "title": "Sample Show", "ids": { "simkl": 5552 } },
                              "seasons": [
                                { "number": 1, "episodes": [ {"number": 1}, {"number": 20} ] }
                              ]
                            }
                          ]
                        }
                        """.trimIndent(),
                    )
                    path.startsWith("/sync/all-items/") -> MockResponse().setBody("{}")
                    path.startsWith("/tv/episodes/5552") -> MockResponse().setBody(
                        """
                        [
                          {"type":"episode","season":1,"episode":1,"aired":true},
                          {"type":"episode","season":2,"episode":1,"aired":true},
                          {"type":"episode","season":2,"episode":2,"aired":true}
                        ]
                        """.trimIndent(),
                    )
                    path.startsWith("/sync/history") -> {
                        capturedPosts += path to request.body.readUtf8()
                        MockResponse().setBody("""{"added":{"shows":1}}""")
                    }
                    else -> MockResponse().setBody("""{"added":{}}""")
                }
            }
        }
        server.start()

        val api = SimklApi(apiBaseUrl = server.url("").toString().trimEnd('/'))
        val wasWorkerMode = DesktopDataStore.isWorkerMode
        DesktopDataStore.enableWorkerMode()
        val prevClientId = api.customClientId()
        api.setCustomClientId("test-client-id")
        try {
            api.resetForTesting()
            api.apiBaseUrl = server.url("").toString().trimEnd('/')
            val auth = AuthData(
                user = AuthUser(id = 1, name = "tester"),
                token = AuthToken(accessToken = "access-123"),
            )
            val ok = api.updateRemoteEntry(
                auth = auth,
                ref = SimklMediaRef(SimklMediaKind.SHOW, 5552),
                status = UnifiedWatchStatus.WATCHING,
                progress = 1,
                score100 = null,
                mappedSeason = 2,
                explicitEpisodes = listOf(1),
            )
            assertTrue(ok)
            assertEquals(1, capturedPosts.size)
            val (path, body) = capturedPosts.first()
            assertTrue(path.startsWith("/sync/history"))
            assertTrue(body.contains("\"number\":2"), "Expected season 2 in payload: $body")
            assertTrue(body.contains("\"number\":1"), "Expected episode 1 in payload: $body")
            assertFalse(body.contains("\"number\":20"), "Must not touch season 1 episode 20: $body")
        } finally {
            api.setCustomClientId(prevClientId)
            DesktopDataStore.isWorkerMode = wasWorkerMode
            api.resetForTesting()
            server.shutdown()
        }
    }
}
