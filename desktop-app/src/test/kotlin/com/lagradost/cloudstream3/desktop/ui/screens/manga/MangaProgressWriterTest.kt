package com.lagradost.cloudstream3.desktop.ui.screens.manga

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MangaProgressWriterTest {
    @Test
    fun `slow storage coalesces page turns and keeps chapter history by profile`() = runBlocking {
        val writeStarted = CompletableDeferred<Unit>()
        val releaseWrite = CompletableDeferred<Unit>()
        val writes = mutableListOf<Pair<Int, MangaReadingProgress>>()
        val writer = MangaProgressWriter { profileId, progress ->
            if (writeStarted.complete(Unit)) releaseWrite.await()
            writes += profileId to progress
        }
        val first = MangaReadingProgress(
            sourceId = 1,
            mangaUrl = "/manga",
            chapterUrl = "/chapter/1",
            chapterName = "Chapter 1",
            totalPages = 250,
        )
        val second = first.copy(chapterUrl = "/chapter/2", chapterName = "Chapter 2")

        writer.submit(10, first)
        try {
            withTimeout(5_000L) { writeStarted.await() }
            repeat(250) { page -> writer.submit(10, first.copy(pageIndex = page)) }
            writer.submit(11, second.copy(pageIndex = 7))
            writer.submit(10, first.copy(pageIndex = 4))
            writer.submit(10, second.copy(pageIndex = 21))
        } finally {
            releaseWrite.complete(Unit)
            withTimeout(5_000L) { writer.flush() }
        }

        assertEquals(listOf(10, 11, 10), writes.map { it.first })
        assertEquals(7, writes[1].second.pageIndex)
        val latest = writes.last().second
        assertEquals(second.chapterUrl, latest.chapterUrl)
        assertEquals(21, latest.pageIndex)
        assertEquals(4, latest.progressForChapter(first.chapterUrl)?.pageIndex)
        assertTrue(latest.isChapterCompleted(first.chapterUrl))
    }
}
