package com.lagradost.cloudstream3.desktop.ui.screens.manga

import com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonResponseCache
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.mihon.ipc.MihonChapterDto
import com.lagradost.mihon.ipc.MihonImageBytesDto
import com.lagradost.mihon.ipc.MihonMangaDto
import com.lagradost.mihon.ipc.MihonMangasPageDto
import com.lagradost.mihon.ipc.MihonPageDto
import com.lagradost.mihon.ipc.MihonSourceDto
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MihonCacheAndUiPersistenceTest {

    private lateinit var tempDir: File
    private var prevDataDir: String? = null

    @BeforeEach
    fun setup() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        tempDir = Files.createTempDirectory("mihon_ui_persist_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
        MihonResponseCache.clockMillis = System::currentTimeMillis
        MihonResponseCache.clearAll()
        MangaLibraryStore.refreshForActiveProfile()
    }

    @AfterEach
    fun teardown() {
        MihonResponseCache.clockMillis = System::currentTimeMillis
        MihonResponseCache.clearAll()
        DesktopDataStore.resetForTesting()
        MangaLibraryStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDir.deleteRecursively()
    }

    private suspend fun awaitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                delay(15L)
            }
        }
    }

    @Test
    fun `reader progress follows its opening profile and clear wins over queued saves`() = runBlocking {
        val oldProfileProvider = DesktopDataStore.activeProfileProvider
        val activeProfile = AtomicInteger(10)
        DesktopDataStore.activeProfileProvider = activeProfile::get
        try {
            val submitFromFirstProfile = MangaLibraryStore.readerProgressSink()
            val progress = MangaReadingProgress(
                sourceId = 1,
                mangaUrl = "/manga",
                chapterUrl = "/chapter/1",
                chapterName = "Chapter 1",
                pageIndex = 4,
                totalPages = 8,
            )
            activeProfile.set(11)
            MangaLibraryStore.refreshForActiveProfile()
            submitFromFirstProfile(progress)
            MangaLibraryStore.flushReaderProgress()

            assertTrue(MangaLibraryStore.progressMap.value.isEmpty())
            val submitFromSecondProfile = MangaLibraryStore.readerProgressSink()
            submitFromSecondProfile(progress.copy(pageIndex = 6))
            MangaLibraryStore.clearProgress()
            DesktopDataStore.awaitPendingIo()
            DesktopDataStore.resetForTesting()
            DesktopDataStore.init()
            DesktopDataStore.activeProfileProvider = activeProfile::get
            MangaLibraryStore.refreshForActiveProfile()
            assertTrue(MangaLibraryStore.progressMap.value.isEmpty())

            activeProfile.set(10)
            MangaLibraryStore.refreshForActiveProfile()
            assertEquals(4, MangaLibraryStore.getProgressForChapter(1, "/manga", "/chapter/1")?.pageIndex)
        } finally {
            MangaLibraryStore.flushReaderProgress()
            DesktopDataStore.awaitPendingIo()
            DesktopDataStore.activeProfileProvider = oldProfileProvider
        }
    }

    @Test
    fun `MihonResponseCache serves quick back-forward navigation without duplicate requests and respects TTL and invalidation`() = runBlocking {
        val nowMs = AtomicLong(100_000L)
        MihonResponseCache.clockMillis = { nowMs.get() }

        val detailsCalls = AtomicInteger(0)
        val chaptersCalls = AtomicInteger(0)
        val pageListCalls = AtomicInteger(0)
        val imageCalls = AtomicInteger(0)

        val manga = MihonMangaDto(url = "/m/1", title = "Sample Manga", sourceId = 55L)
        val chapter = MihonChapterDto(url = "/m/1/c1", name = "Chapter 1", chapterNumber = 1f)

        suspend fun fetchDetails() = MihonResponseCache.getOrFetchMangaDetails(55L, manga.url) {
            detailsCalls.incrementAndGet()
            manga.copy(description = "Cached synposis")
        }
        suspend fun fetchChapters() = MihonResponseCache.getOrFetchChapterList(55L, manga.url) {
            chaptersCalls.incrementAndGet()
            listOf(chapter)
        }
        suspend fun fetchPages() = MihonResponseCache.getOrFetchPageList(55L, chapter.url) {
            pageListCalls.incrementAndGet()
            listOf(MihonPageDto(index = 0, url = "/p/0", imageUrl = "https://cdn.example.com/0.jpg"))
        }
        suspend fun fetchImg() = MihonResponseCache.getOrFetchImage(55L, "https://cdn.example.com/0.jpg") {
            imageCalls.incrementAndGet()
            MihonImageBytesDto(base64Data = "AQID")
        }

        // First open fetches from source once
        fetchDetails(); fetchChapters(); fetchPages(); fetchImg()
        assertEquals(1, detailsCalls.get())
        assertEquals(1, chaptersCalls.get())
        assertEquals(1, pageListCalls.get())
        assertEquals(1, imageCalls.get())

        // Leaving and coming back within 60s hits memory cache cleanly
        nowMs.addAndGet(60_000L)
        fetchDetails(); fetchChapters(); fetchPages(); fetchImg()
        assertEquals(1, detailsCalls.get())
        assertEquals(1, chaptersCalls.get())
        assertEquals(1, pageListCalls.get())
        assertEquals(1, imageCalls.get())

        // Explicit invalidation bypasses cache on next open
        MihonResponseCache.invalidateManga(55L, manga.url)
        fetchDetails(); fetchChapters()
        assertEquals(2, detailsCalls.get())
        assertEquals(2, chaptersCalls.get())

        // Advancing beyond 5 minute TTL expires chapter list cache
        nowMs.addAndGet(6 * 60_000L)
        fetchChapters()
        assertEquals(3, chaptersCalls.get())
    }

    @Test
    fun `MangaDetailsViewModel and MangaHomeViewModel remember sort order, view mode, unread filter, and selected source across restarts`() = runBlocking {
        val manga = MihonMangaDto(url = "/m/42", title = "State Series", sourceId = 77L)
        val chapters = listOf(
            MihonChapterDto(url = "/m/42/c1", name = "Chapter 1", chapterNumber = 1f),
            MihonChapterDto(url = "/m/42/c2", name = "Chapter 2", chapterNumber = 2f),
        )

        val vm1 = MangaDetailsViewModel(
            sourceId = 77L,
            sourceName = "TestSource",
            initialManga = manga,
            fetchDetailsAction = { _, m -> m },
            fetchChaptersAction = { _, _ -> chapters },
        )
        awaitUntil { !vm1.uiState.value.isLoadingChapters }

        vm1.onEvent(MangaDetailsUiEvent.OnToggleSortOrder)
        vm1.onEvent(MangaDetailsUiEvent.OnSetChapterViewMode(MangaChapterViewMode.LIST))
        vm1.onEvent(MangaDetailsUiEvent.OnToggleUnreadOnly)

        awaitUntil {
            val saved = MangaLibraryStore.currentReaderSettings()
            !saved.chapterSortDescending &&
                saved.chapterViewMode == MangaChapterViewMode.LIST &&
                saved.chapterUnreadOnly
        }

        // Saving unrelated reader settings preserves UI sort/view/unread choices
        MangaLibraryStore.saveReaderSettings(
            MangaReaderSettings(
                readingMode = MangaReadingMode.SINGLE_RTL,
                fitMode = MangaPageFitMode.FIT_WIDTH,
            ),
        )
        val preserved = MangaLibraryStore.currentReaderSettings()
        assertFalse(preserved.chapterSortDescending)
        assertEquals(MangaChapterViewMode.LIST, preserved.chapterViewMode)
        assertTrue(preserved.chapterUnreadOnly)

        // Recreating Details ViewModel after reload restores Oldest First, List mode, Unread filter
        MangaLibraryStore.refreshForActiveProfile()
        val vm2 = MangaDetailsViewModel(
            sourceId = 77L,
            sourceName = "TestSource",
            initialManga = manga,
            fetchDetailsAction = { _, m -> m },
            fetchChaptersAction = { _, _ -> chapters },
        )
        awaitUntil { !vm2.uiState.value.isLoadingChapters }
        assertFalse(vm2.uiState.value.sortDescending)
        assertEquals(MangaChapterViewMode.LIST, vm2.uiState.value.chapterViewMode)
        assertTrue(vm2.uiState.value.unreadOnly)
        assertEquals("Chapter 1", vm2.uiState.value.chapters.first().name)

        // Home ViewModel remembers source & browse mode without refetching on OnRefreshSources
        val src1 = MihonSourceDto(id = 10L, name = "Source A", lang = "en", supportsLatest = true)
        val src2 = MihonSourceDto(id = 20L, name = "Source B", lang = "en", supportsLatest = true)
        val sourcesFlow = MutableStateFlow(listOf(src1, src2))
        val catalogFetches = AtomicInteger(0)

        val home1 = MangaHomeViewModel(
            activeSourcesFlow = sourcesFlow,
            fetchPopularAction = { sid, _ ->
                catalogFetches.incrementAndGet()
                MihonMangasPageDto(listOf(MihonMangaDto(url = "/s/$sid", title = "Item $sid")))
            },
            fetchLatestAction = { _, _ -> MihonMangasPageDto(emptyList()) },
            fetchSearchAction = { _, _, _, _ -> MihonMangasPageDto(emptyList()) },
            fetchFiltersAction = { emptyList() },
        )
        awaitUntil { home1.uiState.value.mangas.isNotEmpty() }
        home1.onEvent(MangaHomeUiEvent.OnSelectSource(20L))
        home1.onEvent(MangaHomeUiEvent.OnSelectMode(MangaBrowseMode.LATEST))

        awaitUntil {
            val s = MangaLibraryStore.currentReaderSettings()
            s.lastSelectedSourceId == 20L && s.homeBrowseMode == MangaBrowseMode.LATEST && !home1.uiState.value.isLoading
        }

        val countBeforeBackNav = catalogFetches.get()
        home1.onEvent(MangaHomeUiEvent.OnRefreshSources)
        delay(80L)
        assertEquals(countBeforeBackNav, catalogFetches.get(), "Returning to MangaHome with loaded catalog must not trigger redundant fetch")

        MangaLibraryStore.refreshForActiveProfile()
        val home2 = MangaHomeViewModel(
            activeSourcesFlow = sourcesFlow,
            fetchPopularAction = { sid, _ -> MihonMangasPageDto(listOf(MihonMangaDto(url = "/s/$sid", title = "Item $sid"))) },
            fetchLatestAction = { _, _ -> MihonMangasPageDto(emptyList()) },
            fetchSearchAction = { _, _, _, _ -> MihonMangasPageDto(emptyList()) },
            fetchFiltersAction = { emptyList() },
        )
        assertEquals(20L, home2.uiState.value.selectedSourceId)
        assertEquals(MangaBrowseMode.LATEST, home2.uiState.value.browseMode)
    }

    @Test
    fun `last reading position and read chapter history persist across reloads`() = runBlocking {
        val manga = MihonMangaDto(url = "/m/read", title = "Read History Series", sourceId = 88L)
        val ch1 = MihonChapterDto(url = "/m/read/1", name = "Chapter 1", chapterNumber = 1f)
        val ch2 = MihonChapterDto(url = "/m/read/2", name = "Chapter 2", chapterNumber = 2f)

        // Finishing page 10/10 of Chapter 1 auto-marks Chapter 1 as read
        MangaLibraryStore.saveProgress(
            MangaReadingProgress(
                sourceId = 88L,
                mangaUrl = manga.url,
                chapterUrl = ch1.url,
                chapterName = ch1.name,
                pageIndex = 9,
                totalPages = 10,
                mangaTitle = manga.title,
            ),
        )
        // Advancing to Chapter 2 page 4/12 preserves Chapter 1 in readChapterUrls
        MangaLibraryStore.saveProgress(
            MangaReadingProgress(
                sourceId = 88L,
                mangaUrl = manga.url,
                chapterUrl = ch2.url,
                chapterName = ch2.name,
                pageIndex = 3,
                totalPages = 12,
                mangaTitle = manga.title,
            ),
        )

        MangaLibraryStore.refreshForActiveProfile()
        val stored = MangaLibraryStore.progressMap.value[MangaLibraryStore.compositeKey(88L, manga.url)]!!
        assertEquals(ch2.url, stored.chapterUrl)
        assertEquals(3, stored.pageIndex)
        assertTrue(ch1.url in stored.readChapterUrls)
    }

    @Test
    fun `per-chapter progress survives chapter switches, 1-page chapters require explicit completion, and unmark resets cleanly`() = runBlocking {
        val manga = MihonMangaDto(url = "/m/multi", title = "Multi-Chapter Series", sourceId = 88L)
        val ch1 = MihonChapterDto(url = "/m/multi/1", name = "Chapter 1", chapterNumber = 1f)
        val ch2 = MihonChapterDto(url = "/m/multi/2", name = "Chapter 2", chapterNumber = 2f)
        val chOnePage = MihonChapterDto(url = "/m/multi/oneshot", name = "Chapter 3", chapterNumber = 3f)

        // Read Chapter 1 partially (page 5 / 12)
        MangaLibraryStore.saveProgress(
            MangaReadingProgress(
                sourceId = 88L,
                mangaUrl = manga.url,
                chapterUrl = ch1.url,
                chapterName = ch1.name,
                pageIndex = 4,
                totalPages = 12,
                mangaTitle = manga.title,
            ),
        )
        // Switch to Chapter 2 partially (page 2 / 15) -> must NOT erase Chapter 1's page 5/12 progress
        MangaLibraryStore.saveProgress(
            MangaReadingProgress(
                sourceId = 88L,
                mangaUrl = manga.url,
                chapterUrl = ch2.url,
                chapterName = ch2.name,
                pageIndex = 1,
                totalPages = 15,
                mangaTitle = manga.title,
            ),
        )
        // Open 1-page chapter initially (markCompleted = false) -> must NOT auto-mark complete on open
        MangaLibraryStore.saveProgress(
            MangaReadingProgress(
                sourceId = 88L,
                mangaUrl = manga.url,
                chapterUrl = chOnePage.url,
                chapterName = chOnePage.name,
                pageIndex = 0,
                totalPages = 1,
                mangaTitle = manga.title,
            ),
            markCompleted = false,
        )

        MangaLibraryStore.refreshForActiveProfile()
        val stored = MangaLibraryStore.progressMap.value[MangaLibraryStore.compositeKey(88L, manga.url)]!!
        assertEquals(4, stored.progressForChapter(ch1.url)?.pageIndex)
        assertEquals(12, stored.progressForChapter(ch1.url)?.totalPages)
        assertEquals(1, stored.progressForChapter(ch2.url)?.pageIndex)
        assertEquals(15, stored.progressForChapter(ch2.url)?.totalPages)
        assertFalse(stored.isChapterCompleted(ch1.url))
        assertFalse(stored.isChapterCompleted(chOnePage.url))

        // Completing 1-page chapter explicitly marks it read
        MangaLibraryStore.saveProgress(
            MangaReadingProgress(
                sourceId = 88L,
                mangaUrl = manga.url,
                chapterUrl = chOnePage.url,
                chapterName = chOnePage.name,
                pageIndex = 0,
                totalPages = 1,
                mangaTitle = manga.title,
            ),
            markCompleted = true,
        )
        assertTrue(
            MangaLibraryStore.progressMap.value[MangaLibraryStore.compositeKey(88L, manga.url)]!!.isChapterCompleted(chOnePage.url),
        )

        // Marking chapter unread clears its read/completed state cleanly
        MangaLibraryStore.markChaptersRead(88L, "Source", manga, listOf(chOnePage), read = false)
        assertFalse(
            MangaLibraryStore.progressMap.value[MangaLibraryStore.compositeKey(88L, manga.url)]!!.isChapterCompleted(chOnePage.url),
        )
    }
}
