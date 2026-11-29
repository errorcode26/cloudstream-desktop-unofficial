package com.lagradost.common.storage

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopEpisodeRatingStoreTest {

    private lateinit var tempDir: File
    private var prevDataDir: String? = null

    @BeforeTest
    fun setUp() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        DesktopDataStore.resetForTesting()
        tempDir = Files.createTempDirectory("cs_ep_rating_test_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
    }

    @AfterTest
    fun tearDown() {
        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDir.deleteRecursively()
    }

    @Test
    fun `persists updates clears and isolates episode ratings by profile`() {
        val canonicalKey = "DemoApi_1001"
        val legacyAlias = "FallbackApi_1001"

        DesktopDataStore.setEpisodeRating(
            showKey = canonicalKey,
            season = 2,
            episode = 1,
            rating100 = 80,
            candidateAliasKeys = listOf(canonicalKey, legacyAlias),
            profileId = 0,
        )
        DesktopDataStore.setEpisodeRating(
            showKey = canonicalKey,
            season = 2,
            episode = 1,
            rating100 = 50,
            candidateAliasKeys = listOf(canonicalKey),
            profileId = 1,
        )

        val profile0Map = DesktopDataStore.getEpisodeRatingsForShowKeys(listOf(canonicalKey, legacyAlias), profileId = 0)
        val profile1Map = DesktopDataStore.getEpisodeRatingsForShowKeys(listOf(canonicalKey), profileId = 1)
        assertEquals(80, profile0Map[2 to 1])
        assertEquals(50, profile1Map[2 to 1])

        // Clearing profile 0 leaves profile 1 untouched
        DesktopDataStore.setEpisodeRating(
            showKey = canonicalKey,
            season = 2,
            episode = 1,
            rating100 = null,
            candidateAliasKeys = listOf(canonicalKey, legacyAlias),
            profileId = 0,
        )
        assertTrue(DesktopDataStore.getEpisodeRatingsForShowKeys(listOf(canonicalKey, legacyAlias), profileId = 0).isEmpty())
        assertEquals(50, DesktopDataStore.getEpisodeRatingsForShowKeys(listOf(canonicalKey), profileId = 1)[2 to 1])

        // Profile wipe deletes only that profile's ratings
        DesktopDataStore.clearAllEpisodeRatings(profileId = 1)
        assertTrue(DesktopDataStore.getEpisodeRatingsForShowKeys(listOf(canonicalKey), profileId = 1).isEmpty())
    }
}
