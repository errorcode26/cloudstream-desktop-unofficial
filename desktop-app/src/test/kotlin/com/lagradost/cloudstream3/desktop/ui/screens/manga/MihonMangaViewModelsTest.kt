package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.ui.graphics.ImageBitmap
import com.lagradost.cloudstream3.desktop.repo.mihon.MihonInstalledExtensionEntry
import com.lagradost.cloudstream3.desktop.repo.mihon.MihonSavedRepoEntry
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.mihon.MihonExtensionsSubTab
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.mihon.MihonExtensionsUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.mihon.MihonExtensionsViewModel
import com.lagradost.mihon.ipc.MihonChapterDto
import com.lagradost.mihon.ipc.MihonFilterDto
import com.lagradost.mihon.ipc.MihonImageBytesDto
import com.lagradost.mihon.ipc.MihonMangaDto
import com.lagradost.mihon.ipc.MihonMangasPageDto
import com.lagradost.mihon.ipc.MihonPageDto
import com.lagradost.mihon.ipc.MihonPreferenceSchemaDto
import com.lagradost.mihon.ipc.MihonRepoCatalogDto
import com.lagradost.mihon.ipc.MihonRepoExtensionDto
import com.lagradost.mihon.ipc.MihonSourceDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MihonMangaViewModelsTest {

    private suspend fun awaitUntil(
        timeoutMs: Long = 5_000L,
        predicate: () -> Boolean,
    ) {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                delay(15L)
            }
        }
    }

    @Test
    fun `MihonExtensionsViewModel manages repo add, install, config preferences, and removal`() = runBlocking {
        val repos = MutableStateFlow<List<MihonSavedRepoEntry>>(emptyList())
        val catalog = MutableStateFlow<Map<String, List<MihonRepoExtensionDto>>>(emptyMap())
        val installed = MutableStateFlow<List<MihonInstalledExtensionEntry>>(emptyList())
        val sources = MutableStateFlow<List<MihonSourceDto>>(emptyList())

        var storedPrefValue = "false"
        val sampleSource = MihonSourceDto(
            id = 101L,
            name = "Sample Reader",
            lang = "en",
            supportsLatest = true,
            isConfigurable = true,
            hasFilters = true,
            pkgName = "com.example.reader",
        )
        val sampleRepoExt = MihonRepoExtensionDto(
            name = "Sample Reader",
            pkgName = "com.example.reader",
            versionName = "1.4",
            versionCode = 4,
            lang = "en",
            apkUrl = "https://example.invalid/reader.apk",
            jarUrl = "https://example.invalid/reader.jar",
            repoUrl = "https://example.invalid/index.pb",
            sources = listOf(sampleSource),
        )

        val vm = MihonExtensionsViewModel(
            reposFlow = repos,
            catalogFlow = catalog,
            installedFlow = installed,
            activeSourcesFlow = sources,
            addRepoAction = { url ->
                val dto = MihonRepoCatalogDto(
                    repoUrl = url,
                    name = "Test Repo",
                    extensions = listOf(sampleRepoExt),
                )
                repos.value = listOf(MihonSavedRepoEntry(repoUrl = url, name = dto.name))
                catalog.value = mapOf(url to dto.extensions)
                dto
            },
            removeRepoAction = { url ->
                repos.value = repos.value.filterNot { it.repoUrl == url }
                catalog.value = catalog.value - url
            },
            syncAllAction = { 1 },
            installFromRepoAction = { ext ->
                val entry = MihonInstalledExtensionEntry(
                    pkgName = ext.pkgName,
                    name = ext.name,
                    versionName = ext.versionName,
                    versionCode = ext.versionCode,
                    lang = ext.lang,
                    repoUrl = ext.repoUrl,
                    sources = ext.sources,
                )
                installed.value = listOf(entry)
                sources.value = ext.sources
                entry
            },
            installLocalAction = { error("not used") },
            uninstallAction = { pkg ->
                installed.value = installed.value.filterNot { it.pkgName == pkg }
                sources.value = emptyList()
            },
            refreshStoreAction = {},
            fetchPreferencesAction = { sourceId ->
                listOf(
                    MihonPreferenceSchemaDto(
                        sourceId = sourceId,
                        key = "hd_images",
                        type = "switch",
                        title = "High Quality Images",
                        defaultValue = "false",
                        currentValue = storedPrefValue,
                    ),
                )
            },
            setPreferenceAction = { _, _, valueJson ->
                storedPrefValue = valueJson
                true
            },
        )

        try {
            vm.onEvent(MihonExtensionsUiEvent.OnRepoUrlInputChanged("https://example.invalid/index.pb"))
            vm.onEvent(MihonExtensionsUiEvent.OnAddRepository)
            awaitUntil { !vm.uiState.value.isAddingRepo && vm.uiState.value.savedRepos.size == 1 }
            assertEquals("", vm.uiState.value.repoUrlInput)

            vm.onEvent(MihonExtensionsUiEvent.OnInstallCatalogExtension(sampleRepoExt))
            awaitUntil { vm.uiState.value.installedExtensions.size == 1 && vm.uiState.value.busyPkgNames.isEmpty() }

            vm.onEvent(MihonExtensionsUiEvent.OnOpenExtensionConfig(vm.uiState.value.installedExtensions.first()))
            awaitUntil { vm.uiState.value.configPreferences.size == 1 }
            assertEquals("false", vm.uiState.value.configPreferences.first().currentValue)

            vm.onEvent(MihonExtensionsUiEvent.OnUpdateSourcePreference(101L, "hd_images", "true"))
            awaitUntil { vm.uiState.value.configPreferences.firstOrNull()?.currentValue == "true" }

            vm.onEvent(MihonExtensionsUiEvent.OnCloseExtensionConfig)
            assertNull(vm.uiState.value.configExtension)

            vm.onEvent(MihonExtensionsUiEvent.OnSelectSubTab(MihonExtensionsSubTab.BROWSE))
            assertEquals(MihonExtensionsSubTab.BROWSE, vm.uiState.value.activeSubTab)

            vm.onEvent(MihonExtensionsUiEvent.OnInspectRepository("https://example.invalid/index.pb"))
            assertEquals(MihonExtensionsSubTab.REPOSITORIES, vm.uiState.value.activeSubTab)
            assertEquals("https://example.invalid/index.pb", vm.uiState.value.inspectedRepoUrl)

            vm.onEvent(MihonExtensionsUiEvent.OnUninstallMultiple(listOf("com.example.reader")))
            awaitUntil { vm.uiState.value.installedExtensions.isEmpty() }

            vm.onEvent(MihonExtensionsUiEvent.OnSelectRepoFilter("https://example.invalid/index.pb"))
            vm.onEvent(MihonExtensionsUiEvent.OnRemoveRepository("https://example.invalid/index.pb"))
            awaitUntil { vm.uiState.value.savedRepos.isEmpty() }
            assertNull(vm.uiState.value.selectedRepoFilter)
            assertNull(vm.uiState.value.inspectedRepoUrl)
        } finally {
            vm.dispose()
        }
    }

    @Test
    fun `MangaHomeViewModel switches sources, paginates cleanly, and falls back from unsupported latest`() = runBlocking {
        val s1 = MihonSourceDto(id = 1L, name = "Alpha Source", lang = "en", supportsLatest = true, hasFilters = true)
        val s2 = MihonSourceDto(id = 2L, name = "Beta Source", lang = "jp", supportsLatest = false, hasFilters = false)
        val sourcesFlow = MutableStateFlow(listOf(s1, s2))
        val bookmarksFlow = MutableStateFlow<List<MangaBookmarkEntry>>(emptyList())
        val progressFlow = MutableStateFlow<Map<String, MangaReadingProgress>>(emptyMap())

        var lastSearchQuery = ""
        var lastFilterValue: String? = null

        val vm = MangaHomeViewModel(
            activeSourcesFlow = sourcesFlow,
            bookmarksFlow = bookmarksFlow,
            progressFlow = progressFlow,
            refreshStoreAction = {},
            removeProgressAction = { key -> progressFlow.value = progressFlow.value - key },
            clearProgressAction = { progressFlow.value = emptyMap() },
            fetchPopularAction = { sid, page ->
                when (sid) {
                    1L -> MihonMangasPageDto(
                        mangas = listOf(MihonMangaDto(url = "/alpha/$page", title = "Alpha $page")),
                        hasNextPage = page == 1,
                    )
                    else -> MihonMangasPageDto(
                        mangas = listOf(MihonMangaDto(url = "/beta/$page", title = "Beta $page")),
                        hasNextPage = false,
                    )
                }
            },
            fetchLatestAction = { _, _ ->
                MihonMangasPageDto(listOf(MihonMangaDto(url = "/latest/1", title = "Latest Entry")), hasNextPage = false)
            },
            fetchSearchAction = { _, query, _, filters ->
                lastSearchQuery = query
                lastFilterValue = filters?.firstOrNull()?.stateString
                MihonMangasPageDto(listOf(MihonMangaDto(url = "/search/1", title = "Result: $query")), hasNextPage = false)
            },
            fetchFiltersAction = { sid ->
                if (sid == 1L) listOf(MihonFilterDto(index = 0, type = "text", name = "Author", stateString = "")) else emptyList()
            },
            initialSettings = MangaReaderSettings(),
            saveHomePrefsAction = { _, _ -> },
        )

        try {
            awaitUntil {
                !vm.uiState.value.isLoading &&
                    !vm.uiState.value.isLoadingLatest &&
                    vm.uiState.value.mangas.size == 1 &&
                    vm.uiState.value.latestMangas.size == 1
            }
            assertEquals(MangaBrowseMode.DISCOVER, vm.uiState.value.browseMode)
            assertEquals("Alpha 1", vm.uiState.value.mangas.first().title)
            assertEquals("Latest Entry", vm.uiState.value.latestMangas.first().title)
            assertTrue(vm.uiState.value.hasNextPage)

            progressFlow.value = mapOf(
                "1|/alpha/1" to MangaReadingProgress(
                    sourceId = 1L,
                    mangaUrl = "/alpha/1",
                    chapterUrl = "/ch/1",
                    chapterName = "Ch. 1",
                    pageIndex = 3,
                    totalPages = 10,
                ),
                "2|/beta/1" to MangaReadingProgress(
                    sourceId = 2L,
                    mangaUrl = "/beta/1",
                    chapterUrl = "/ch/2",
                    chapterName = "Ch. 2",
                    pageIndex = 1,
                    totalPages = 8,
                ),
            )
            awaitUntil { vm.uiState.value.progressMap.size == 2 }

            vm.onEvent(MangaHomeUiEvent.OnRemoveContinueReading("1|/alpha/1"))
            awaitUntil { !vm.uiState.value.progressMap.containsKey("1|/alpha/1") }
            assertEquals(setOf("2|/beta/1"), vm.uiState.value.progressMap.keys)

            vm.onEvent(MangaHomeUiEvent.OnClearContinueReading)
            awaitUntil { vm.uiState.value.progressMap.isEmpty() }

            vm.onEvent(MangaHomeUiEvent.OnLoadNextPage)
            awaitUntil { !vm.uiState.value.isLoadingMore && vm.uiState.value.mangas.size == 2 }
            assertEquals(listOf("Alpha 1", "Alpha 2"), vm.uiState.value.mangas.map { it.title })
            assertFalse(vm.uiState.value.hasNextPage)

            vm.onEvent(MangaHomeUiEvent.OnSelectMode(MangaBrowseMode.LATEST))
            awaitUntil { !vm.uiState.value.isLoading && vm.uiState.value.mangas.firstOrNull()?.title == "Latest Entry" }

            // Switch to s2 which has supportsLatest = false -> falls back to POPULAR
            vm.onEvent(MangaHomeUiEvent.OnSelectSource(2L))
            awaitUntil { !vm.uiState.value.isLoading && vm.uiState.value.selectedSourceId == 2L && vm.uiState.value.mangas.firstOrNull()?.title == "Beta 1" }
            assertEquals(MangaBrowseMode.POPULAR, vm.uiState.value.browseMode)

            // Search with filters on s1
            vm.onEvent(MangaHomeUiEvent.OnSelectSource(1L))
            awaitUntil { !vm.uiState.value.isLoading && vm.uiState.value.filters.size == 1 }
            vm.onEvent(MangaHomeUiEvent.OnSearchQueryChanged("chronicles"))
            vm.onEvent(MangaHomeUiEvent.OnApplyFilters(listOf(MihonFilterDto(index = 0, type = "text", name = "Author", stateString = "A. Writer"))))
            awaitUntil { !vm.uiState.value.isLoading && vm.uiState.value.mangas.firstOrNull()?.title == "Result: chronicles" }
            assertEquals("chronicles", lastSearchQuery)
            assertEquals("A. Writer", lastFilterValue)
        } finally {
            vm.dispose()
        }
    }

    @Test
    fun `MangaDetailsViewModel sorts chapters, updates details, and toggles bookmarks`() = runBlocking {
        val initialManga = MihonMangaDto(url = "/manga/1", title = "Starter Title")
        val bookmarksFlow = MutableStateFlow<List<MangaBookmarkEntry>>(emptyList())
        val progressFlow = MutableStateFlow<Map<String, MangaReadingProgress>>(emptyMap())
        var inFlightDetails = false
        var overlapDetected = false
        val savedViewModes = CopyOnWriteArrayList<MangaChapterViewMode>()

        val vm = MangaDetailsViewModel(
            sourceId = 9L,
            sourceName = "Test Source",
            initialManga = initialManga,
            bookmarksFlow = bookmarksFlow,
            progressFlow = progressFlow,
            fetchDetailsAction = { _, manga ->
                inFlightDetails = true
                delay(40L)
                inFlightDetails = false
                manga.copy(description = "Detailed synopsis", author = "K. Author", status = 1, initialized = true)
            },
            fetchChaptersAction = { _, _ ->
                if (inFlightDetails) overlapDetected = true
                listOf(
                    MihonChapterDto(url = "/ch/3", name = "Chapter 3", chapterNumber = 3f),
                    MihonChapterDto(url = "/ch/1", name = "Chapter 1", chapterNumber = 1f),
                    MihonChapterDto(url = "/ch/2", name = "Chapter 2", chapterNumber = 2f),
                )
            },
            toggleBookmarkAction = { sid, sName, manga ->
                val exists = bookmarksFlow.value.any { it.manga.url == manga.url }
                if (exists) {
                    bookmarksFlow.value = emptyList()
                    false
                } else {
                    bookmarksFlow.value = listOf(MangaBookmarkEntry(sid, sName, manga))
                    true
                }
            },
            initialChapterViewMode = MangaChapterViewMode.COMPACT,
            saveChapterViewModeAction = { mode -> savedViewModes.add(mode) },
            initialSortDescending = true,
            initialUnreadOnly = false,
            saveSortOrderAction = {},
            saveUnreadOnlyAction = {},
            markChaptersReadAction = { _, _, _, _, _ -> },
        )

        try {
            awaitUntil { !vm.uiState.value.isLoadingDetails && !vm.uiState.value.isLoadingChapters }
            assertFalse(overlapDetected, "Details and chapters must not call getMangaUpdate concurrently")
            assertEquals("Detailed synopsis", vm.uiState.value.manga.description)
            assertEquals(MangaChapterViewMode.COMPACT, vm.uiState.value.chapterViewMode)
            // Default sortDescending = true -> Ch 3, 2, 1
            assertEquals(listOf(3f, 2f, 1f), vm.uiState.value.chapters.map { it.chapterNumber })

            vm.onEvent(MangaDetailsUiEvent.OnToggleSortOrder)
            assertEquals(listOf(1f, 2f, 3f), vm.uiState.value.chapters.map { it.chapterNumber })
            assertFalse(vm.uiState.value.sortDescending)

            vm.onEvent(MangaDetailsUiEvent.OnSetChapterViewMode(MangaChapterViewMode.LIST))
            assertEquals(MangaChapterViewMode.LIST, vm.uiState.value.chapterViewMode)
            awaitUntil { savedViewModes.lastOrNull() == MangaChapterViewMode.LIST }

            vm.onEvent(MangaDetailsUiEvent.OnChapterFilterChanged("Chapter 2"))
            assertEquals("Chapter 2", vm.uiState.value.chapterFilterQuery)

            vm.onEvent(MangaDetailsUiEvent.OnToggleBookmark)
            awaitUntil { vm.uiState.value.isBookmarked }
            assertEquals(1, bookmarksFlow.value.size)

            vm.onEvent(MangaDetailsUiEvent.OnToggleBookmark)
            awaitUntil { !vm.uiState.value.isBookmarked }
            assertTrue(bookmarksFlow.value.isEmpty())
        } finally {
            vm.dispose()
        }
    }

    @Test
    fun `webtoon keeps visible pages and discards distant image results after a jump`() = runBlocking {
        val manga = MihonMangaDto(url = "/manga/reader", title = "Reader Test")
        val chapter = MihonChapterDto(url = "/chapter/1", name = "Chapter 1", chapterNumber = 1f)
        val nextChapter = MihonChapterDto(url = "/chapter/2", name = "Chapter 2", chapterNumber = 2f)
        val firstPageStarted = CompletableDeferred<Job>()
        val releaseFirstPage = CompletableDeferred<Unit>()
        val firstPageReturned = CompletableDeferred<Unit>()
        val payload = MihonImageBytesDto(
            base64Data = Base64.getEncoder().encodeToString(byteArrayOf(1)),
            contentType = "image/png",
        )
        val vm = MangaReaderViewModel(
            sourceId = 55L,
            sourceName = "Test Source",
            manga = manga,
            chapters = listOf(chapter, nextChapter),
            initialChapter = chapter,
            fetchPageListAction = { _, _ ->
                List(75) { index -> MihonPageDto(index, "/p/$index", "https://example.invalid/$index.png") }
            },
            fetchImageAction = { _, url, _ ->
                if (url.endsWith("/0.png")) {
                    firstPageStarted.complete(currentCoroutineContext().job)
                    releaseFirstPage.await()
                    firstPageReturned.complete(Unit)
                }
                payload
            },
            decodeBitmap = { ImageBitmap(2, 2) },
            submitProgressAction = {},
            initialSettings = MangaReaderSettings(readingMode = MangaReadingMode.VERTICAL_WEBTOON),
            findOfflineChapterPagesAction = { _, _ -> null },
        )

        try {
            val sentRequest = withTimeout(5_000L) { firstPageStarted.await() }
            withContext(Dispatchers.Main) {
                vm.onEvent(MangaReaderUiEvent.OnWebtoonViewportChanged(chapter.url, 0, listOf(0, 20)))
            }
            awaitUntil { vm.uiState.value.pages[20].bitmap != null }

            withContext(Dispatchers.Main) {
                vm.onEvent(MangaReaderUiEvent.OnWebtoonViewportChanged(chapter.url, 50, listOf(50)))
                vm.onEvent(MangaReaderUiEvent.OnWebtoonViewportChanged(nextChapter.url, 2, listOf(2)))
            }
            awaitUntil { vm.uiState.value.pages[50].bitmap != null }
            assertEquals(50, vm.uiState.value.currentPageIndex)
            assertNull(vm.uiState.value.pages[20].bitmap)
            assertFalse(vm.uiState.value.pages[0].isLoading)
            assertTrue(sentRequest.isActive)
            releaseFirstPage.complete(Unit)
            withTimeout(5_000L) { firstPageReturned.await() }
            assertNull(vm.uiState.value.pages[0].bitmap)
        } finally {
            releaseFirstPage.complete(Unit)
            vm.dispose()
        }
    }

    @Test
    fun `MangaReaderViewModel loads pages, resolves urls, saves progress, and switches chapters`() = runBlocking {
        val manga = MihonMangaDto(url = "/manga/99", title = "Reader Test")
        val ch1 = MihonChapterDto(url = "/ch/1", name = "Ch. 1", chapterNumber = 1f)
        val ch2 = MihonChapterDto(url = "/ch/2", name = "Ch. 2", chapterNumber = 2f)
        val savedProgress = CopyOnWriteArrayList<MangaReadingProgress>()
        val encodedDummy = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))

        val vm = MangaReaderViewModel(
            sourceId = 55L,
            sourceName = "Test Source",
            manga = manga,
            // Supply newest-first like sources typically do
            chapters = listOf(ch2, ch1),
            initialChapter = ch1,
            fetchPageListAction = { _, chapter ->
                if (chapter.url == ch1.url) {
                    listOf(
                        MihonPageDto(index = 0, url = "/p0", imageUrl = null),
                        MihonPageDto(index = 1, url = "/p1", imageUrl = "https://example.invalid/p1.png"),
                    )
                } else {
                    listOf(MihonPageDto(index = 0, url = "/c2p0", imageUrl = "https://example.invalid/c2p0.png"))
                }
            },
            resolveImageUrlAction = { _, page -> "https://example.invalid/resolved${page.url}.png" },
            fetchImageAction = { _, _, _ -> MihonImageBytesDto(base64Data = encodedDummy, contentType = "image/png") },
            decodeBitmap = { ImageBitmap(width = 2, height = 2) },
            submitProgressAction = { progress -> savedProgress.add(progress) },
            initialSettings = MangaReaderSettings(),
            saveSettingsAction = {},
        )

        try {
            awaitUntil {
                !vm.uiState.value.isLoadingPages &&
                    vm.uiState.value.pages.size == 2 &&
                    vm.uiState.value.pages.all { it.bitmap != null }
            }
            assertTrue(vm.uiState.value.hasNextChapter)
            assertFalse(vm.uiState.value.hasPreviousChapter)
            assertTrue(savedProgress.any { it.chapterUrl == ch1.url && it.pageIndex == 0 })

            vm.onEvent(MangaReaderUiEvent.OnNextPage)
            awaitUntil { vm.uiState.value.currentPageIndex == 1 && savedProgress.any { it.chapterUrl == ch1.url && it.pageIndex == 1 } }

            // At last page of Ch. 1, OnNextPage advances cleanly into Ch. 2
            vm.onEvent(MangaReaderUiEvent.OnNextPage)
            awaitUntil {
                vm.uiState.value.currentChapter.url == ch2.url &&
                    !vm.uiState.value.isLoadingPages &&
                    vm.uiState.value.pages.size == 1 &&
                    vm.uiState.value.pages.first().bitmap != null
            }
            assertNotNull(vm.uiState.value.pages.first().bitmap)
            assertTrue(vm.uiState.value.hasPreviousChapter)
            assertFalse(vm.uiState.value.hasNextChapter)

            vm.onEvent(MangaReaderUiEvent.OnSetZoomScale(9.0f))
            assertEquals(2.2f, vm.uiState.value.zoomScale)
        } finally {
            vm.dispose()
        }
    }

    @Test
    fun `chapter ordering handles uniform zeros, negative extras, and reader wraps back to last page`() = runBlocking {
        val uniformZeroNewestFirst = listOf(
            MihonChapterDto(url = "/z3", name = "Chapter 3", chapterNumber = 0f),
            MihonChapterDto(url = "/z2", name = "Chapter 2", chapterNumber = 0f),
            MihonChapterDto(url = "/z1", name = "Chapter 1", chapterNumber = 0f),
        )
        assertEquals(
            listOf("/z1", "/z2", "/z3"),
            MangaDetailsViewModel.orderChaptersForDisplay(uniformZeroNewestFirst, descending = false).map { it.url },
        )

        val mixedWithExtraNewestFirst = listOf(
            MihonChapterDto(url = "/c2", name = "Ch. 2", chapterNumber = 2f),
            MihonChapterDto(url = "/extra", name = "Bonus", chapterNumber = -1f),
            MihonChapterDto(url = "/c1", name = "Ch. 1", chapterNumber = 1f),
        )
        assertEquals(
            listOf("/c1", "/extra", "/c2"),
            MangaDetailsViewModel.orderChaptersForDisplay(mixedWithExtraNewestFirst, descending = false).map { it.url },
        )

        val manga = MihonMangaDto(url = "/manga/wrap", title = "Wrap Test")
        val ch1 = MihonChapterDto(url = "/wrap/1", name = "Ch. 1", chapterNumber = 1f)
        val ch2 = MihonChapterDto(url = "/wrap/2", name = "Ch. 2", chapterNumber = 2f)
        val encodedDummy = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))
        val savedSettings = CopyOnWriteArrayList<MangaReaderSettings>()

        val vm = MangaReaderViewModel(
            sourceId = 77L,
            sourceName = "Wrap Source",
            manga = manga,
            chapters = listOf(ch2, ch1),
            initialChapter = ch2,
            fetchPageListAction = { _, chapter ->
                if (chapter.url == ch1.url) {
                    listOf(
                        MihonPageDto(index = 0, url = "/c1p0", imageUrl = "https://example.invalid/c1p0.png"),
                        MihonPageDto(index = 1, url = "/c1p1", imageUrl = "https://example.invalid/c1p1.png"),
                        MihonPageDto(index = 2, url = "/c1p2", imageUrl = "https://example.invalid/c1p2.png"),
                    )
                } else {
                    listOf(MihonPageDto(index = 0, url = "/c2p0", imageUrl = "https://example.invalid/c2p0.png"))
                }
            },
            fetchImageAction = { _, _, _ -> MihonImageBytesDto(base64Data = encodedDummy, contentType = "image/png") },
            decodeBitmap = { ImageBitmap(width = 100, height = 150) },
            submitProgressAction = {},
            initialSettings = MangaReaderSettings(
                readingMode = MangaReadingMode.SINGLE_RTL,
                fitMode = MangaPageFitMode.FIT_WIDTH,
            ),
            saveSettingsAction = { savedSettings.add(it) },
        )

        try {
            awaitUntil { !vm.uiState.value.isLoadingPages && vm.uiState.value.pages.size == 1 }
            assertEquals(MangaReadingMode.SINGLE_RTL, vm.uiState.value.readingMode)
            assertEquals(MangaPageFitMode.FIT_WIDTH, vm.uiState.value.fitMode)

            // Stepping backward from page 0 of Ch. 2 wraps directly to last page (index 2) of Ch. 1
            vm.onEvent(MangaReaderUiEvent.OnPreviousPage)
            awaitUntil {
                vm.uiState.value.currentChapter.url == ch1.url &&
                    !vm.uiState.value.isLoadingPages &&
                    vm.uiState.value.currentPageIndex == 2
            }
            assertEquals(2, vm.uiState.value.currentPageIndex)

            vm.onEvent(MangaReaderUiEvent.OnSetWebtoonGap(6))
            awaitUntil { savedSettings.any { it.webtoonGapDp == 6 } }
        } finally {
            vm.dispose()
        }
    }

    @Test
    fun `MangaReaderViewModel pairs spreads with wide landscape detection and auto-refreshes stale chapter list`() = runBlocking {
        val manga = MihonMangaDto(url = "/manga/spread", title = "Spread Test")
        val staleCh1 = MihonChapterDto(url = "/stale/1", name = "Chapter 1", chapterNumber = 1f)
        val freshCh1 = MihonChapterDto(url = "/fresh/1", name = "Chapter 1", chapterNumber = 1f)
        val freshCh2 = MihonChapterDto(url = "/fresh/2", name = "Chapter 2", chapterNumber = 2f)
        val encodedDummy = Base64.getEncoder().encodeToString(byteArrayOf(5, 6, 7))
        var refreshCalls = 0

        val vm = MangaReaderViewModel(
            sourceId = 88L,
            sourceName = "Spread Source",
            manga = manga,
            chapters = listOf(staleCh1),
            initialChapter = staleCh1,
            fetchChaptersAction = { _, _ ->
                refreshCalls++
                listOf(freshCh2, freshCh1)
            },
            fetchPageListAction = { _, chapter ->
                if (chapter.url == staleCh1.url) {
                    throw IllegalStateException("Refresh the chapter list.")
                }
                listOf(
                    MihonPageDto(index = 0, url = "/p0", imageUrl = "https://example.invalid/portrait0.png"),
                    MihonPageDto(index = 1, url = "/p1", imageUrl = "https://example.invalid/portrait1.png"),
                    MihonPageDto(index = 2, url = "/p2", imageUrl = "https://example.invalid/wide2.png"),
                    MihonPageDto(index = 3, url = "/p3", imageUrl = "https://example.invalid/portrait3.png"),
                    MihonPageDto(index = 4, url = "/p4", imageUrl = "https://example.invalid/portrait4.png"),
                )
            },
            fetchImageAction = { _, url, _ ->
                // Encode sentinel byte matching wide vs portrait image
                val marker = if (url.contains("wide")) byteArrayOf(1) else byteArrayOf(0)
                MihonImageBytesDto(base64Data = Base64.getEncoder().encodeToString(marker), contentType = "image/png")
            },
            decodeBitmap = { bytes ->
                if (bytes.firstOrNull() == 1.toByte()) {
                    ImageBitmap(width = 200, height = 100) // wide double-page spread
                } else {
                    ImageBitmap(width = 100, height = 150) // standard portrait page
                }
            },
            submitProgressAction = {},
            initialSettings = MangaReaderSettings(readingMode = MangaReadingMode.DOUBLE_LTR),
            saveSettingsAction = {},
        )

        try {
            awaitUntil {
                !vm.uiState.value.isLoadingPages &&
                    vm.uiState.value.currentChapter.url == freshCh1.url &&
                    vm.uiState.value.pages.all { it.bitmap != null }
            }
            assertTrue(refreshCalls >= 1)
            assertTrue(vm.uiState.value.hasNextChapter)

            val spreads = MangaReaderViewModel.buildSpreadRanges(vm.uiState.value.pages)
            assertEquals(listOf(0..1, 2..2, 3..4), spreads)

            assertEquals(0, vm.uiState.value.currentPageIndex)
            vm.onEvent(MangaReaderUiEvent.OnNextPage)
            assertEquals(2, vm.uiState.value.currentPageIndex)
            vm.onEvent(MangaReaderUiEvent.OnNextPage)
            assertEquals(3, vm.uiState.value.currentPageIndex)
            vm.onEvent(MangaReaderUiEvent.OnPreviousPage)
            assertEquals(2, vm.uiState.value.currentPageIndex)
            vm.onEvent(MangaReaderUiEvent.OnPreviousPage)
            assertEquals(0, vm.uiState.value.currentPageIndex)
        } finally {
            vm.dispose()
        }
    }

    @Test
    fun `MangaReaderViewModel serializes progress recording, guards loading turns, completes last spread, and resumes saved pages`() = runBlocking {
        val manga = MihonMangaDto(url = "/manga/nav-record", title = "Nav & Recording")
        val ch1 = MihonChapterDto(url = "/nr/1", name = "Chapter 1", chapterNumber = 1f)
        val ch2 = MihonChapterDto(url = "/nr/2", name = "Chapter 2", chapterNumber = 2f)
        val ch3 = MihonChapterDto(url = "/nr/3", name = "Chapter 3", chapterNumber = 3f)
        val encodedDummy = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))
        val recordedWrites = CopyOnWriteArrayList<MangaReadingProgress>()
        var delayCh2LoadMs = 0L
        val writer = MangaProgressWriter { _, progress ->
            if (progress.chapterUrl == ch1.url && ch1.url in progress.readChapterUrls) delay(45L)
            recordedWrites.add(progress)
        }

        val vm = MangaReaderViewModel(
            sourceId = 99L,
            sourceName = "Test Source",
            manga = manga,
            chapters = listOf(ch3, ch2, ch1),
            initialChapter = ch1,
            fetchPageListAction = { _, ch ->
                when (ch.url) {
                    ch1.url -> listOf(
                        MihonPageDto(index = 0, url = "/c1p0", imageUrl = "https://example.invalid/c1p0.png"),
                        MihonPageDto(index = 1, url = "/c1p1", imageUrl = "https://example.invalid/c1p1.png"),
                        MihonPageDto(index = 2, url = "/c1p2", imageUrl = "https://example.invalid/c1p2.png"),
                        MihonPageDto(index = 3, url = "/c1p3", imageUrl = "https://example.invalid/c1p3.png"),
                    )
                    ch2.url -> {
                        if (delayCh2LoadMs > 0L) delay(delayCh2LoadMs)
                        listOf(
                            MihonPageDto(index = 0, url = "/c2p0", imageUrl = "https://example.invalid/c2p0.png"),
                            MihonPageDto(index = 1, url = "/c2p1", imageUrl = "https://example.invalid/c2p1.png"),
                            MihonPageDto(index = 2, url = "/c2p2", imageUrl = "https://example.invalid/c2p2.png"),
                            MihonPageDto(index = 3, url = "/c2p3", imageUrl = "https://example.invalid/c2p3.png"),
                            MihonPageDto(index = 4, url = "/c2p4", imageUrl = "https://example.invalid/c2p4.png"),
                            MihonPageDto(index = 5, url = "/c2p5", imageUrl = "https://example.invalid/c2p5.png"),
                        )
                    }
                    else -> listOf(
                        MihonPageDto(index = 0, url = "/c3p0", imageUrl = "https://example.invalid/c3p0.png"),
                    )
                }
            },
            fetchImageAction = { _, _, _ -> MihonImageBytesDto(base64Data = encodedDummy, contentType = "image/png") },
            decodeBitmap = { ImageBitmap(width = 100, height = 150) },
            submitProgressAction = { writer.submit(0, it) },
            initialSettings = MangaReaderSettings(readingMode = MangaReadingMode.DOUBLE_LTR),
            saveSettingsAction = {},
        )

        try {
            awaitUntil { !vm.uiState.value.isLoadingPages && vm.uiState.value.pages.size == 4 }

            // Advancing to the second spread (2..3) in a 4-page double-page chapter marks Ch. 1 complete!
            vm.onEvent(MangaReaderUiEvent.OnNextPage)
            assertEquals(2, vm.uiState.value.currentPageIndex)
            assertFalse(vm.uiState.value.canStepPageForward)
            awaitUntil { recordedWrites.any { it.chapterUrl == ch1.url && ch1.url in it.readChapterUrls } }

            // Reset recorded writes and navigate to Ch. 2 while Ch. 2 load takes 80ms; extra OnNextPage during load must NOT skip to Ch. 3!
            recordedWrites.clear()
            delayCh2LoadMs = 80L
            vm.onEvent(MangaReaderUiEvent.OnNextChapter)
            assertTrue(vm.uiState.value.isLoadingPages)
            vm.onEvent(MangaReaderUiEvent.OnNextPage)
            assertEquals(ch2.url, vm.uiState.value.currentChapter.url, "OnNextPage during chapter loading must not skip chapters")

            awaitUntil { !vm.uiState.value.isLoadingPages && vm.uiState.value.currentChapter.url == ch2.url }
            awaitUntil { recordedWrites.any { it.chapterUrl == ch2.url } }
            writer.flush()
            assertTrue(recordedWrites.any { ch1.url in it.readChapterUrls })
            assertEquals(ch2.url, recordedWrites.last().chapterUrl)

            // Turn to mid-chapter spread (2..3 of 6 pages) in Ch. 2, switch to Ch. 3, then Prev Ch -> resumes at index 2;
            // returning to completed Ch. 1 via Prev Ch restarts at 0 rather than finished last spread.
            vm.onEvent(MangaReaderUiEvent.OnNextPage)
            assertEquals(2, vm.uiState.value.currentPageIndex)

            delayCh2LoadMs = 0L
            vm.onEvent(MangaReaderUiEvent.OnOpenChapter(ch3))
            awaitUntil { !vm.uiState.value.isLoadingPages && vm.uiState.value.currentChapter.url == ch3.url }

            vm.onEvent(MangaReaderUiEvent.OnPreviousChapter)
            awaitUntil { !vm.uiState.value.isLoadingPages && vm.uiState.value.currentChapter.url == ch2.url }
            assertEquals(2, vm.uiState.value.currentPageIndex)

            vm.onEvent(MangaReaderUiEvent.OnPreviousChapter)
            awaitUntil { !vm.uiState.value.isLoadingPages && vm.uiState.value.currentChapter.url == ch1.url }
            assertEquals(0, vm.uiState.value.currentPageIndex)
        } finally {
            vm.dispose()
            writer.flush()
        }
    }

    @Test
    fun `orderChaptersForDisplay respects ascending unnumbered chapter names and dates`() {
        val ascByName = listOf(
            MihonChapterDto(url = "/n1", name = "Chapter 1", chapterNumber = 0f),
            MihonChapterDto(url = "/n2", name = "Chapter 2", chapterNumber = 0f),
            MihonChapterDto(url = "/n3", name = "Chapter 3", chapterNumber = 0f),
        )
        assertEquals(
            listOf("/n1", "/n2", "/n3"),
            MangaDetailsViewModel.orderChaptersForDisplay(ascByName, descending = false).map { it.url },
        )

        val ascByDate = listOf(
            MihonChapterDto(url = "/d1", name = "Prologue", chapterNumber = -1f, dateUpload = 1000L),
            MihonChapterDto(url = "/d2", name = "Side Story", chapterNumber = -1f, dateUpload = 2000L),
            MihonChapterDto(url = "/d3", name = "Epilogue", chapterNumber = -1f, dateUpload = 3000L),
        )
        assertEquals(
            listOf("/d1", "/d2", "/d3"),
            MangaDetailsViewModel.orderChaptersForDisplay(ascByDate, descending = false).map { it.url },
        )
    }
}
