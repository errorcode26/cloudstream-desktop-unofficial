package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import com.lagradost.cloudstream3.desktop.downloader.MangaChapterDownloadStatus
import com.lagradost.cloudstream3.desktop.downloader.MangaChapterDownloadTask
import com.lagradost.cloudstream3.desktop.downloader.MangaDownloadEngine
import com.lagradost.mihon.ipc.MihonChapterDto
import com.lagradost.mihon.ipc.MihonFilterDto
import com.lagradost.mihon.ipc.MihonImageBytesDto
import com.lagradost.mihon.ipc.MihonMangaDto
import com.lagradost.mihon.ipc.MihonPageDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MangaDownloadAndFilterTest {

    private suspend fun awaitUntil(
        timeoutMs: Long = 20_000L,
        predicate: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate()) {
            if (System.currentTimeMillis() >= deadline) {
                throw AssertionError("Condition was not satisfied within ${timeoutMs}ms")
            }
            delay(20L)
        }
    }

    @Test
    fun `MangaDownloadEngine downloads pages with magic-byte detection and survives disk reload`() = runBlocking {
        val tempDir = Files.createTempDirectory("manga_dl_persist").toFile()
        try {
            val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
            val webpBytes = "RIFF1234WEBPabcd".toByteArray()
            val coverBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 9, 8, 7, 6)

            val manga = MihonMangaDto(
                url = "/manga/offline-test",
                title = "Offline Serialization Test",
                thumbnailUrl = "https://example.invalid/cover.jpg",
                sourceId = 42L,
            )
            val ch1 = MihonChapterDto(url = "/ch/1", name = "Chapter 1", chapterNumber = 1f)

            val engine1 = MangaDownloadEngine(
                baseDirProvider = { tempDir },
                maxConcurrentProvider = { 2 },
                fetchPageListAction = { _, _ ->
                    listOf(
                        MihonPageDto(index = 0, url = "/p1", imageUrl = "https://example.invalid/p1"),
                        MihonPageDto(index = 1, url = "/p2", imageUrl = "https://example.invalid/p2"),
                    )
                },
                resolveImageUrlAction = { _, page -> page.imageUrl.orEmpty() },
                fetchImageAction = { _, url, _ ->
                    when {
                        url.endsWith("/p1") -> MihonImageBytesDto(Base64.getEncoder().encodeToString(pngBytes), "application/octet-stream")
                        url.endsWith("/p2") -> MihonImageBytesDto(Base64.getEncoder().encodeToString(webpBytes), "application/octet-stream")
                        url.endsWith("cover.jpg") -> MihonImageBytesDto(Base64.getEncoder().encodeToString(coverBytes), "image/jpeg")
                        else -> error("Unexpected url $url")
                    }
                },
                notifyToast = { _, _ -> },
                loadOnInit = false,
            )

            engine1.enqueueChapters(sourceId = 42L, sourceName = "Test Source", manga = manga, chapters = listOf(ch1))
            awaitUntil {
                engine1.tasks.value.firstOrNull()?.status == MangaChapterDownloadStatus.COMPLETED
            }

            val completedTask = assertNotNull(engine1.getDownloadedChapter(42L, ch1.url))
            assertEquals(listOf("001.png", "002.webp"), completedTask.pageFiles)
            assertEquals((pngBytes.size + webpBytes.size).toLong(), completedTask.totalBytes)

            val offlinePages = assertNotNull(engine1.getOfflineChapterPages(42L, ch1.url))
            assertEquals(2, offlinePages.size)
            assertTrue(offlinePages[0].readBytes().contentEquals(pngBytes))
            assertTrue(offlinePages[1].readBytes().contentEquals(webpBytes))

            val summaries = engine1.getCompletedSeriesSummaries()
            assertEquals(1, summaries.size)
            assertNotNull(summaries.first().coverFile)

            // Simulate app restart with a fresh engine loading manifests from disk
            val engine2 = MangaDownloadEngine(
                baseDirProvider = { tempDir },
                maxConcurrentProvider = { 2 },
                fetchPageListAction = { _, _ -> error("Should not call network on reload") },
                resolveImageUrlAction = { _, _ -> error("Should not call network on reload") },
                fetchImageAction = { _, _, _ -> error("Should not call network on reload") },
                notifyToast = { _, _ -> },
                loadOnInit = false,
            )
            engine2.reloadFromDiskBlocking()

            val reloadedPages = assertNotNull(engine2.getOfflineChapterPages(42L, ch1.url))
            assertEquals(2, reloadedPages.size)
            assertEquals(listOf(ch1.url), engine2.getDownloadedChaptersForManga(42L, manga.url).map { it.url })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `MangaDownloadEngine pause and resume preserves partial pages without re-fetching`() = runBlocking {
        val tempDir = Files.createTempDirectory("manga_dl_resume").toFile()
        try {
            val pageBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 7, 7, 7, 7)
            val fetchCounts = ConcurrentHashMap<String, AtomicInteger>()
            val page1Written = CompletableDeferred<Unit>()
            val allowPage2Finish = CompletableDeferred<Unit>()

            val manga = MihonMangaDto(url = "/manga/resume", title = "Resume Test", sourceId = 11L)
            val ch1 = MihonChapterDto(url = "/ch/resume-1", name = "Chapter 1", chapterNumber = 1f)

            val engine = MangaDownloadEngine(
                baseDirProvider = { tempDir },
                maxConcurrentProvider = { 1 },
                fetchPageListAction = { _, _ ->
                    listOf(
                        MihonPageDto(index = 0, url = "/p1", imageUrl = "https://example.invalid/r1.png"),
                        MihonPageDto(index = 1, url = "/p2", imageUrl = "https://example.invalid/r2.png"),
                    )
                },
                resolveImageUrlAction = { _, page -> page.imageUrl.orEmpty() },
                fetchImageAction = { _, url, _ ->
                    fetchCounts.computeIfAbsent(url) { AtomicInteger(0) }.incrementAndGet()
                    if (url.endsWith("r2.png")) {
                        page1Written.complete(Unit)
                        allowPage2Finish.await()
                    }
                    MihonImageBytesDto(Base64.getEncoder().encodeToString(pageBytes), "image/png")
                },
                notifyToast = { _, _ -> },
                loadOnInit = false,
            )

            val ids = engine.enqueueChapters(11L, "Resume Source", manga, listOf(ch1))
            val taskId = ids.single()

            // Wait until page 1 is persisted on disk before pausing during page 2
            try {
                awaitUntil {
                    val t = engine.findChapterTask(11L, ch1.url)
                    t != null && File(t.directoryPath, "001.png").exists()
                }
            } catch (e: AssertionError) {
                val t = engine.findChapterTask(11L, ch1.url)
                val files = t?.directoryPath?.let { File(it).list()?.toList() }
                throw AssertionError(
                    "Page 1 was not written: status=${t?.status} error=${t?.errorMessage} " +
                        "pages=${t?.pageFiles} files=$files fetchCounts=$fetchCounts",
                    e,
                )
            }
            page1Written.await()

            engine.pauseChapter(taskId)
            allowPage2Finish.complete(Unit)

            awaitUntil {
                engine.findChapterTask(11L, ch1.url)?.status == MangaChapterDownloadStatus.PAUSED
            }

            engine.resumeChapter(taskId)
            awaitUntil {
                engine.findChapterTask(11L, ch1.url)?.status == MangaChapterDownloadStatus.COMPLETED
            }

            assertEquals(1, fetchCounts["https://example.invalid/r1.png"]?.get())
            assertEquals(2, engine.getOfflineChapterPages(11L, ch1.url)?.size)

            // Deleting chapter cleans up both state and disk files
            val task = engine.findChapterTask(11L, ch1.url)!!
            engine.deleteChapters(listOf(task))
            assertNull(engine.findChapterTask(11L, ch1.url))
            assertNull(engine.getOfflineChapterPages(11L, ch1.url))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `MangaReaderViewModel reads downloaded offline pages without network calls`() = runBlocking {
        val tempDir = Files.createTempDirectory("manga_reader_offline").toFile()
        try {
            val file1 = File(tempDir, "001.png").apply { writeBytes(byteArrayOf(11, 12, 13)) }
            val file2 = File(tempDir, "002.png").apply { writeBytes(byteArrayOf(21, 22, 23)) }
            val manga = MihonMangaDto(url = "/manga/offline-reader", title = "Offline Reader")
            val ch1 = MihonChapterDto(url = "/ch/offline-1", name = "Offline Ch 1", chapterNumber = 1f)

            val vm = MangaReaderViewModel(
                sourceId = 99L,
                sourceName = "Offline Source",
                manga = manga,
                chapters = listOf(ch1),
                initialChapter = ch1,
                fetchPageListAction = { _, _ -> throw AssertionError("Network page list should not be called offline") },
                fetchImageAction = { _, _, _ -> throw AssertionError("Network image fetch should not be called offline") },
                findOfflineChapterPagesAction = { _, _ -> listOf(file1, file2) },
                decodeBitmap = { ImageBitmap(width = 80, height = 120) },
                submitProgressAction = {},
                initialSettings = MangaReaderSettings(),
                saveSettingsAction = {},
            )

            try {
                awaitUntil {
                    !vm.uiState.value.isLoadingPages &&
                        vm.uiState.value.pages.size == 2 &&
                        vm.uiState.value.pages.all { it.bitmap != null }
                }
                assertTrue(vm.uiState.value.isOfflineChapter)
                assertNull(vm.uiState.value.errorMessage)
            } finally {
                vm.dispose()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `MangaDetailsViewModel falls back to downloaded chapters offline and wires download events`() = runBlocking {
        val manga = MihonMangaDto(url = "/manga/details-offline", title = "Offline Details", sourceId = 55L)
        val ch1 = MihonChapterDto(url = "/ch/1", name = "Chapter 1", chapterNumber = 1f)
        val ch2 = MihonChapterDto(url = "/ch/2", name = "Chapter 2", chapterNumber = 2f)
        val downloadsFlow = MutableStateFlow<List<MangaChapterDownloadTask>>(emptyList())
        val enqueued = mutableListOf<List<MihonChapterDto>>()
        val paused = mutableListOf<String>()
        val resumed = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val deleted = mutableListOf<String>()

        val vm = MangaDetailsViewModel(
            sourceId = 55L,
            sourceName = "Test Source",
            initialManga = manga,
            fetchDetailsAction = { _, _ -> throw RuntimeException("No internet") },
            fetchChaptersAction = { _, _ -> throw RuntimeException("No internet") },
            getDownloadedChaptersAction = { _, _ -> listOf(ch1, ch2) },
            downloadsFlow = downloadsFlow,
            enqueueDownloadsAction = { _, _, _, list -> enqueued += list },
            pauseDownloadAction = { paused += it },
            resumeDownloadAction = { resumed += it },
            cancelDownloadAction = { cancelled += it },
            deleteDownloadsAction = { tasks -> deleted += tasks.map { it.id } },
        )

        try {
            awaitUntil { !vm.uiState.value.isLoadingChapters && vm.uiState.value.chapters.size == 2 }
            assertTrue(vm.uiState.value.isOfflineFallback)
            assertNull(vm.uiState.value.errorMessage)
            assertEquals(listOf(ch2.url, ch1.url), vm.uiState.value.chapters.map { it.url })

            vm.onEvent(MangaDetailsUiEvent.OnDownloadChapters(listOf(ch1)))

            val completedTask = MangaChapterDownloadTask(
                id = "55|/ch/1",
                sourceId = 55L,
                sourceName = "Test Source",
                manga = manga,
                chapter = ch1,
                status = MangaChapterDownloadStatus.COMPLETED,
                totalPages = 1,
                downloadedPages = 1,
                directoryPath = "tmp",
            )
            downloadsFlow.value = listOf(completedTask)
            awaitUntil { vm.uiState.value.chapterDownloads.containsKey(ch1.url) }

            vm.onEvent(MangaDetailsUiEvent.OnPauseChapterDownload(ch1.url))
            vm.onEvent(MangaDetailsUiEvent.OnResumeChapterDownload(ch1.url))
            vm.onEvent(MangaDetailsUiEvent.OnCancelChapterDownload(ch1.url))
            vm.onEvent(MangaDetailsUiEvent.OnDeleteDownloadedChapters(listOf(ch1)))

            awaitUntil { deleted.contains("55|/ch/1") && enqueued.size == 1 }
            assertEquals(listOf("55|/ch/1"), paused)
            assertEquals(listOf("55|/ch/1"), resumed)
            assertEquals(listOf("55|/ch/1"), cancelled)
        } finally {
            vm.dispose()
        }
    }

    @Test
    fun `countActiveMangaFilters and summarizeActiveMangaFilters track baseline diffs accurately`() {
        val baseline = listOf(
            MihonFilterDto(index = 0, type = "text", name = "Author", stateString = ""),
            MihonFilterDto(index = 1, type = "checkbox", name = "Completed Only", stateBoolean = false),
            MihonFilterDto(index = 2, type = "select", name = "Status", values = listOf("All", "Ongoing", "Completed"), stateInt = 0),
            MihonFilterDto(index = 3, type = "sort", name = "Sort By", values = listOf("Latest", "Popular"), sortIndex = 0, sortAscending = false),
            MihonFilterDto(
                index = 4,
                type = "group",
                name = "Genres",
                children = listOf(
                    MihonFilterDto(index = 0, type = "tristate", name = "Action", stateInt = 0),
                    MihonFilterDto(index = 1, type = "tristate", name = "Gore", stateInt = 0),
                ),
            ),
        )

        assertEquals(0, countActiveMangaFilters(baseline, baseline))
        assertTrue(summarizeActiveMangaFilters(baseline, baseline).isEmpty())

        val modified = listOf(
            MihonFilterDto(index = 0, type = "text", name = "Author", stateString = "Oda"),
            MihonFilterDto(index = 1, type = "checkbox", name = "Completed Only", stateBoolean = true),
            MihonFilterDto(index = 2, type = "select", name = "Status", values = listOf("All", "Ongoing", "Completed"), stateInt = 2),
            MihonFilterDto(index = 3, type = "sort", name = "Sort By", values = listOf("Latest", "Popular"), sortIndex = 1, sortAscending = true),
            MihonFilterDto(
                index = 4,
                type = "group",
                name = "Genres",
                children = listOf(
                    MihonFilterDto(index = 0, type = "tristate", name = "Action", stateInt = 1),
                    MihonFilterDto(index = 1, type = "tristate", name = "Gore", stateInt = 2),
                ),
            ),
        )

        assertEquals(6, countActiveMangaFilters(modified, baseline))
        val summary = summarizeActiveMangaFilters(modified, baseline, maxItems = 10)
        assertEquals(
            listOf(
                "Author: Oda",
                "Completed Only",
                "Status: Completed",
                "Sort: Popular ↑",
                "+Action",
                "-Gore",
            ),
            summary,
        )
        assertFalse(summary.isEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `MangaReaderScreen webtoon next chapter transition never crashes when pages clear`() = runComposeUiTest {
        val manga = MihonMangaDto(url = "/manga/webtoon-next", title = "Next Chapter Regression", sourceId = 77L)
        val ch1 = MihonChapterDto(url = "/ch/1", name = "Chapter 1", chapterNumber = 1f)
        val ch2 = MihonChapterDto(url = "/ch/2", name = "Chapter 2", chapterNumber = 2f)
        val releaseCh2 = CompletableDeferred<Unit>()
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)

        val vm = MangaReaderViewModel(
            sourceId = 77L,
            sourceName = "Test Webtoon Source",
            manga = manga,
            chapters = listOf(ch2, ch1),
            initialChapter = ch1,
            fetchPageListAction = { _, chapter ->
                if (chapter.url == ch2.url) {
                    releaseCh2.await()
                }
                listOf(MihonPageDto(index = 0, url = "/p0", imageUrl = "https://example.invalid/p0.png"))
            },
            fetchImageAction = { _, _, _ ->
                MihonImageBytesDto(Base64.getEncoder().encodeToString(pngBytes), "image/png")
            },
            findOfflineChapterPagesAction = { _, _ -> null },
            decodeBitmap = { ImageBitmap(width = 120, height = 200) },
            submitProgressAction = {},
            initialSettings = MangaReaderSettings(readingMode = MangaReadingMode.VERTICAL_WEBTOON),
            saveSettingsAction = {},
        )

        try {
            runBlocking {
                awaitUntil { !vm.uiState.value.isLoadingPages && vm.uiState.value.pages.size == 1 }
            }

            setContent {
                MangaReaderScreen(viewModel = vm, onBack = {})
            }
            waitForIdle()

            // Trigger Next Chapter while ch2 fetch suspends so state.pages is empty across recompositions
            vm.onEvent(MangaReaderUiEvent.OnNextChapter)
            runBlocking {
                awaitUntil { vm.uiState.value.pages.isEmpty() }
            }
            waitForIdle()
            assertTrue(vm.uiState.value.pages.isEmpty())

            releaseCh2.complete(Unit)
            runBlocking {
                awaitUntil {
                    vm.uiState.value.currentChapter.url == ch2.url &&
                        !vm.uiState.value.isLoadingPages &&
                        vm.uiState.value.pages.size == 1
                }
            }
            waitForIdle()
            assertEquals(ch2.url, vm.uiState.value.currentChapter.url)
        } finally {
            releaseCh2.complete(Unit)
            vm.dispose()
        }
    }
}
