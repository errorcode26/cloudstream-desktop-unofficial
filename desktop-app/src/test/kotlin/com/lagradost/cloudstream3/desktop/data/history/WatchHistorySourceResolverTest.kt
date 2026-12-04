package com.lagradost.cloudstream3.desktop.data.history

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.desktop.data.providers.LazyPluginProvider
import com.lagradost.common.storage.WatchHistory
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertSame

class WatchHistorySourceResolverTest {
    private val originalArchive = File("extensions/original/source.jar")
    private val otherArchive = File("extensions/other/other.jar")
    private val history = WatchHistory(
        parentId = "saved-title",
        showName = "Saved title",
        showUrl = "https://example.test/title",
        apiName = "Original source",
        posterUrl = null,
        episodeThumbnailUrl = null,
        screenshotUrl = null,
        episode = 3,
        season = 1,
        episodeId = "episode-3",
        position = 1_000,
        duration = 4_000,
    )

    private fun provider(label: String, archive: File): MainAPI = object : MainAPI() {
        override var name = label
        override var mainUrl = "https://example.test"
    }.apply { sourcePlugin = archive.path }

    @Test
    fun `installed cold source loads its own archive and resumes`() = runTest {
        val original = provider(history.apiName, originalArchive)
        val ready = mutableListOf<MainAPI>(LazyPluginProvider(history.apiName, originalArchive.path))
        val resolver = WatchHistorySourceResolver(
            providers = { ready },
            installed = { listOf(otherArchive, originalArchive) },
            sourceHints = { _, _ -> setOf(originalArchive) },
            isLoaded = { false },
            load = {
                assertEquals(originalArchive, it)
                ready.add(original)
                true
            },
            safeMode = { false },
        )

        assertSame(original, (resolver.resolve(history) as WatchHistorySource.Ready).provider)
    }

    @Test
    fun `an installed archive with a failed load does not cause relink`() = runTest {
        val resolver = WatchHistorySourceResolver(
            providers = { emptyList() },
            installed = { listOf(originalArchive) },
            sourceHints = { _, _ -> setOf(originalArchive) },
            isLoaded = { false },
            load = { false },
            safeMode = { false },
        )

        assertEquals(WatchHistorySource.Unavailable, resolver.resolve(history))
    }

    @Test
    fun `a legacy entry can find a secondary provider without a manifest name match`() = runTest {
        val original = provider(history.apiName, originalArchive)
        val ready = mutableListOf<MainAPI>()
        val resolver = WatchHistorySourceResolver(
            providers = { ready },
            installed = { listOf(originalArchive) },
            sourceHints = { _, _ -> emptySet() },
            isLoaded = { false },
            load = { ready.add(original) },
            safeMode = { false },
        )

        assertSame(original, (resolver.resolve(history) as WatchHistorySource.Ready).provider)
    }

    @Test
    fun `a different provider on the same host does not stand in for a missing source`() = runTest {
        val resolver = WatchHistorySourceResolver(
            providers = { listOf(provider("Other source", otherArchive)) },
            installed = { listOf(otherArchive) },
            sourceHints = { _, _ -> emptySet() },
            isLoaded = { true },
            load = { error("Already mounted") },
            safeMode = { false },
        )

        assertEquals(WatchHistorySource.Missing, resolver.resolve(history))
    }

    @Test
    fun `an unreadable extension directory does not cause relink`() = runTest {
        val resolver = WatchHistorySourceResolver(
            providers = { emptyList() },
            installed = { throw IOException("Cannot list extensions") },
            safeMode = { false },
        )

        assertEquals(WatchHistorySource.Unavailable, resolver.resolve(history))
    }
}
