package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.lagradost.cloudstream3.desktop.downloader.MangaDownloadManager
import com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonResponseCache
import com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonSandboxedHost
import com.lagradost.cloudstream3.desktop.ui.base.BaseMviViewModel
import com.lagradost.mihon.ipc.MihonChapterDto
import com.lagradost.mihon.ipc.MihonImageBytesDto
import com.lagradost.mihon.ipc.MihonMangaDto
import com.lagradost.mihon.ipc.MihonPageDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import java.io.File
import java.util.Base64

class MangaReaderViewModel(
    val sourceId: Long,
    val sourceName: String,
    val manga: MihonMangaDto,
    chapters: List<MihonChapterDto>,
    initialChapter: MihonChapterDto,
    private val initialPageIndex: Int = 0,
    private val fetchPageListAction: suspend (Long, MihonChapterDto) -> List<MihonPageDto> = { sid, ch ->
        MihonSandboxedHost.instance.getPageList(sid, ch)
    },
    private val resolveImageUrlAction: suspend (Long, MihonPageDto) -> String = { sid, page ->
        MihonSandboxedHost.instance.resolveImageUrl(sid, page)
    },
    private val fetchImageAction: suspend (Long, String, Map<String, String>) -> MihonImageBytesDto = { sid, url, headers ->
        MihonSandboxedHost.instance.fetchImage(sid, url, headers)
    },
    private val fetchChaptersAction: suspend (Long, MihonMangaDto) -> List<MihonChapterDto> = { sid, m ->
        MihonSandboxedHost.instance.getChapterList(sid, m)
    },
    private val decodeBitmap: (ByteArray) -> ImageBitmap = { bytes ->
        Image.makeFromEncoded(bytes).toComposeImageBitmap()
    },
    private val submitProgressAction: (MangaReadingProgress) -> Unit = MangaLibraryStore.readerProgressSink(),
    initialSettings: MangaReaderSettings = MangaLibraryStore.currentReaderSettings(),
    private val saveSettingsAction: suspend (MangaReaderSettings) -> Unit = { settings ->
        MangaLibraryStore.saveReaderSettings(settings)
    },
    private val findOfflineChapterPagesAction: (Long, String) -> List<File>? = { sid, chUrl ->
        MangaDownloadManager.getOfflineChapterPages(sid, chUrl)
    },
    private val resolveSavedPageForChapterAction: (MihonChapterDto) -> Int = { chapter ->
        val progress = MangaLibraryStore.progressMap.value[MangaLibraryStore.compositeKey(sourceId, manga.url)]
        if (progress != null && !progress.isChapterCompleted(chapter.url)) {
            progress.progressForChapter(chapter.url)?.pageIndex ?: 0
        } else {
            0
        }
    },
) : BaseMviViewModel<MangaReaderUiState, MangaReaderUiEvent, MangaReaderUiEffect>(
    initialState = MangaReaderUiState(
        sourceId = sourceId,
        sourceName = sourceName,
        manga = manga,
        chaptersAscending = normalizeAscending(chapters, initialChapter),
        currentChapter = initialChapter,
        currentPageIndex = initialPageIndex.coerceAtLeast(0),
        readingMode = initialSettings.readingMode,
        fitMode = initialSettings.fitMode,
        zoomScale = initialSettings.zoomScale.coerceIn(0.5f, 2.2f),
        webtoonGapDp = initialSettings.webtoonGapDp.coerceIn(0, 24),
        backdrop = initialSettings.backdrop,
        displayFilter = initialSettings.displayFilter.coerced(),
        showCornerIndicator = initialSettings.showCornerIndicator,
    ),
) {
    private val imageLoadSemaphore = Semaphore(3)
    private var chapterJob: Job? = null
    private var hydrateChaptersJob: Job? = null
    private var persistSettingsJob: Job? = null
    private val activePageJobs = mutableMapOf<Int, Job>()
    private val activePageJobsLock = Any()
    private var visibleWebtoonPages = emptySet<Int>()
    private val sessionChapterPages = mutableMapOf<String, Int>()
    private val sessionCompletedChapters = mutableSetOf<String>()

    init {
        loadChapter(initialChapter, initialPageIndex)
        if (chapters.size <= 1) {
            hydrateChaptersQuietly()
        }
    }

    override fun handleEvent(event: MangaReaderUiEvent) {
        when (event) {
            is MangaReaderUiEvent.OnOpenChapter -> {
                updateState { copy(showChapterDrawer = false) }
                val snap = uiState.value
                if (findChapterIndex(listOf(snap.currentChapter), event.chapter) == 0 && snap.errorMessage == null) {
                    return
                }
                if (snap.pages.isNotEmpty()) {
                    sessionChapterPages[snap.currentChapter.url] = snap.currentPageIndex
                    persistProgress(pageIndex = snap.currentPageIndex)
                }
                val targetPage = event.initialPageIndex ?: resolveInitialPageForChapter(event.chapter)
                loadChapter(event.chapter, targetPage)
            }
            MangaReaderUiEvent.OnPreviousChapter -> openAdjacentChapter(delta = -1, startAtEnd = false)
            MangaReaderUiEvent.OnNextChapter -> openAdjacentChapter(delta = +1, startAtEnd = false)
            is MangaReaderUiEvent.OnWebtoonViewportChanged -> {
                val state = uiState.value
                if (state.readingMode == MangaReadingMode.VERTICAL_WEBTOON &&
                    !state.isLoadingPages && state.currentChapter.url == event.chapterUrl
                ) {
                    visibleWebtoonPages = event.visiblePageIndices.toSet()
                    onPageFocused(event.focusedPageIndex)
                }
            }
            is MangaReaderUiEvent.OnJumpToPage -> {
                val pages = uiState.value.pages
                if (pages.isNotEmpty()) {
                    val target = normalizeTargetForMode(
                        rawIndex = event.pageIndex.coerceIn(0, pages.lastIndex),
                        pages = pages,
                        mode = uiState.value.readingMode,
                    )
                    onPageFocused(target)
                    sendEffect(MangaReaderUiEffect.ScrollToPage(target))
                }
            }
            MangaReaderUiEvent.OnNextPage -> stepPageForward()
            MangaReaderUiEvent.OnPreviousPage -> stepPageBackward()
            is MangaReaderUiEvent.OnSetReadingMode -> {
                if (uiState.value.readingMode != event.mode) visibleWebtoonPages = emptySet()
                val targetPage = normalizeTargetForMode(
                    rawIndex = uiState.value.currentPageIndex,
                    pages = uiState.value.pages,
                    mode = event.mode,
                )
                updateState { copy(readingMode = event.mode, currentPageIndex = targetPage) }
                persistReaderSettings()
                prefetchWindowAround(targetPage)
                sendEffect(MangaReaderUiEffect.ScrollToPage(targetPage))
            }
            is MangaReaderUiEvent.OnSetFitMode -> {
                updateState { copy(fitMode = event.fitMode, zoomScale = 1.0f) }
                persistReaderSettings()
            }
            is MangaReaderUiEvent.OnSetZoomScale -> {
                updateState { copy(zoomScale = event.scale.coerceIn(0.5f, 2.2f)) }
                persistReaderSettings()
            }
            MangaReaderUiEvent.OnResetZoom -> {
                updateState { copy(zoomScale = 1.0f) }
                persistReaderSettings()
            }
            is MangaReaderUiEvent.OnSetWebtoonGap -> {
                updateState { copy(webtoonGapDp = event.gapDp.coerceIn(0, 24)) }
                persistReaderSettings()
            }
            is MangaReaderUiEvent.OnSetBackdrop -> {
                updateState { copy(backdrop = event.backdrop) }
                persistReaderSettings()
            }
            is MangaReaderUiEvent.OnSelectRenderPreset -> {
                val capUpscale = uiState.value.displayFilter.capWebtoonUpscale
                val presetConfig = MangaDisplayFilterConfig.forPreset(
                    preset = event.preset,
                    capWebtoonUpscale = capUpscale,
                )
                updateState { copy(displayFilter = presetConfig) }
                persistReaderSettings()
            }
            is MangaReaderUiEvent.OnSetDisplayFilter -> {
                val normalized = event.config.withUserTweakedParams()
                updateState { copy(displayFilter = normalized) }
                persistReaderSettings(debounced = true)
            }
            MangaReaderUiEvent.OnResetDisplayFilter -> {
                updateState { copy(displayFilter = MangaDisplayFilterConfig()) }
                persistReaderSettings()
            }
            MangaReaderUiEvent.OnToggleCornerIndicator -> {
                updateState { copy(showCornerIndicator = !showCornerIndicator) }
                persistReaderSettings()
            }
            MangaReaderUiEvent.OnToggleOverlayControls -> {
                updateState { copy(showOverlayControls = !showOverlayControls) }
            }
            is MangaReaderUiEvent.OnSetChapterDrawerOpen -> {
                updateState {
                    copy(
                        showChapterDrawer = event.open,
                        showDisplaySheet = if (event.open) false else showDisplaySheet,
                        showShortcutsSheet = if (event.open) false else showShortcutsSheet,
                    )
                }
            }
            MangaReaderUiEvent.OnToggleChapterDrawerSort -> {
                updateState { copy(chapterDrawerSortDescending = !chapterDrawerSortDescending) }
            }
            is MangaReaderUiEvent.OnChapterDrawerFilterChange -> {
                updateState { copy(chapterDrawerFilterQuery = event.query) }
            }
            is MangaReaderUiEvent.OnSetDisplaySheetOpen -> {
                updateState {
                    copy(
                        showDisplaySheet = event.open,
                        showChapterDrawer = if (event.open) false else showChapterDrawer,
                        showShortcutsSheet = if (event.open) false else showShortcutsSheet,
                    )
                }
            }
            is MangaReaderUiEvent.OnSetShortcutsSheetOpen -> {
                updateState {
                    copy(
                        showShortcutsSheet = event.open,
                        showChapterDrawer = if (event.open) false else showChapterDrawer,
                        showDisplaySheet = if (event.open) false else showDisplaySheet,
                    )
                }
            }
            is MangaReaderUiEvent.OnRetryPage -> {
                ensurePageLoaded(event.pageIndex, forceReload = true)
            }
            MangaReaderUiEvent.OnReloadChapter -> {
                loadChapter(uiState.value.currentChapter, uiState.value.currentPageIndex)
            }
            MangaReaderUiEvent.OnRefreshChaptersAndReload -> {
                refreshChaptersAndLoad(uiState.value.currentChapter, uiState.value.currentPageIndex)
            }
        }
    }

    private fun stepPageForward() {
        val state = uiState.value
        if (state.isLoadingPages) return
        val pages = state.pages
        if (pages.isEmpty()) {
            if (state.hasNextChapter) openAdjacentChapter(+1, startAtEnd = false)
            return
        }
        val nextIndex = if (state.readingMode.isDoublePage) {
            val spreads = buildSpreadRanges(pages)
            val spreadPos = spreads.indexOfFirst { state.currentPageIndex in it }
            if (spreadPos in 0 until spreads.lastIndex) spreads[spreadPos + 1].first else null
        } else {
            val next = state.currentPageIndex + 1
            if (next <= pages.lastIndex) next else null
        }
        if (nextIndex != null) {
            onPageFocused(nextIndex)
            sendEffect(MangaReaderUiEffect.ScrollToPage(nextIndex))
        } else if (state.hasNextChapter) {
            openAdjacentChapter(delta = +1, startAtEnd = false)
        } else {
            persistProgress(pageIndex = state.currentPageIndex, forceComplete = true)
        }
    }

    private fun stepPageBackward() {
        val state = uiState.value
        if (state.isLoadingPages) return
        val pages = state.pages
        if (pages.isEmpty()) {
            if (state.hasPreviousChapter) openAdjacentChapter(-1, startAtEnd = true)
            return
        }
        val prevIndex = if (state.readingMode.isDoublePage) {
            val spreads = buildSpreadRanges(pages)
            val spreadPos = spreads.indexOfFirst { state.currentPageIndex in it }
            if (spreadPos > 0) spreads[spreadPos - 1].first else null
        } else {
            val prev = state.currentPageIndex - 1
            if (prev >= 0) prev else null
        }
        if (prevIndex != null) {
            onPageFocused(prevIndex)
            sendEffect(MangaReaderUiEffect.ScrollToPage(prevIndex))
        } else if (state.hasPreviousChapter) {
            openAdjacentChapter(delta = -1, startAtEnd = true)
        }
    }

    private fun openAdjacentChapter(
        delta: Int,
        startAtEnd: Boolean,
    ) {
        val state = uiState.value
        val nextIndex = state.currentChapterPos + delta
        if (nextIndex in state.chaptersAscending.indices) {
            if (state.pages.isNotEmpty()) {
                if (delta > 0) {
                    // Advancing forward marks the finished chapter as read before opening the next chapter.
                    sessionCompletedChapters.add(state.currentChapter.url)
                    sessionChapterPages.remove(state.currentChapter.url)
                    persistProgress(
                        pageIndex = state.pages.lastIndex.coerceAtLeast(0),
                        extraReadUrls = setOf(state.currentChapter.url),
                        forceComplete = true,
                    )
                } else {
                    sessionChapterPages[state.currentChapter.url] = state.currentPageIndex
                    persistProgress(pageIndex = state.currentPageIndex)
                }
            }
            val targetChapter = state.chaptersAscending[nextIndex]
            val targetPage = if (startAtEnd) Int.MAX_VALUE else resolveInitialPageForChapter(targetChapter)
            loadChapter(targetChapter, initialPage = targetPage)
        }
    }

    private fun resolveInitialPageForChapter(chapter: MihonChapterDto): Int {
        if (chapter.url in sessionCompletedChapters) return 0
        sessionChapterPages[chapter.url]?.let { return it }
        return resolveSavedPageForChapterAction(chapter).coerceAtLeast(0)
    }

    private fun hydrateChaptersQuietly() {
        hydrateChaptersJob?.cancel()
        hydrateChaptersJob = viewModelScope.launch {
            runCatching {
                val raw = withContext(Dispatchers.IO) { fetchChaptersAction(sourceId, manga) }
                if (raw.isNotEmpty()) {
                    val asc = normalizeAscending(raw, uiState.value.currentChapter)
                    val matched = matchChapter(asc, uiState.value.currentChapter) ?: uiState.value.currentChapter
                    updateState {
                        copy(
                            chaptersAscending = asc,
                            currentChapter = matched,
                        )
                    }
                }
            }
        }
    }

    private fun cancelAllPageJobs() {
        visibleWebtoonPages = emptySet()
        cancelPageJobs { true }
    }

    private fun refreshChaptersAndLoad(
        targetChapter: MihonChapterDto,
        initialPage: Int,
    ) {
        chapterJob?.cancel()
        cancelAllPageJobs()

        chapterJob = viewModelScope.launch {
            MihonResponseCache.invalidateManga(sourceId, manga.url)
            MihonResponseCache.invalidateChapter(sourceId, targetChapter.url)
            updateState {
                copy(
                    isRefreshingChapters = true,
                    isLoadingPages = true,
                    errorMessage = null,
                )
            }
            try {
                val rawChapters = withContext(Dispatchers.IO) {
                    fetchChaptersAction(sourceId, manga)
                }
                val ascending = if (rawChapters.isNotEmpty()) {
                    normalizeAscending(rawChapters, targetChapter)
                } else {
                    uiState.value.chaptersAscending
                }
                val resolvedChapter = matchChapter(ascending, targetChapter) ?: targetChapter
                updateState {
                    copy(
                        chaptersAscending = ascending,
                        currentChapter = resolvedChapter,
                        isRefreshingChapters = false,
                    )
                }
                loadChapterInternal(
                    chapter = resolvedChapter,
                    initialPage = initialPage,
                    allowAutoChapterRefresh = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateState {
                    copy(
                        isRefreshingChapters = false,
                        isLoadingPages = false,
                        errorMessage = e.message ?: "Failed refreshing chapter list",
                    )
                }
            }
        }
    }

    private fun loadChapter(
        chapter: MihonChapterDto,
        initialPage: Int,
    ) {
        chapterJob?.cancel()
        cancelAllPageJobs()

        // Mark loading state synchronously so back-to-back page turns never skip chapters before Main dispatch runs.
        updateState {
            copy(
                currentChapter = chapter,
                pages = emptyList(),
                currentPageIndex = initialPage.coerceAtLeast(0),
                isLoadingPages = true,
                isOfflineChapter = false,
                errorMessage = null,
            )
        }

        chapterJob = viewModelScope.launch {
            loadChapterInternal(
                chapter = chapter,
                initialPage = initialPage,
                allowAutoChapterRefresh = true,
            )
        }
    }

    private suspend fun loadChapterInternal(
        chapter: MihonChapterDto,
        initialPage: Int,
        allowAutoChapterRefresh: Boolean,
    ) {
        updateState {
            copy(
                currentChapter = chapter,
                pages = emptyList(),
                currentPageIndex = initialPage.coerceAtLeast(0),
                isLoadingPages = true,
                isOfflineChapter = false,
                errorMessage = null,
            )
        }
        try {
            val offlineFiles = withContext(Dispatchers.IO) {
                findOfflineChapterPagesAction(sourceId, chapter.url)
            }
            val isOffline = !offlineFiles.isNullOrEmpty()
            val pageStates = if (!offlineFiles.isNullOrEmpty()) {
                offlineFiles.mapIndexed { idx, file ->
                    MangaReaderPageState(
                        index = idx,
                        page = MihonPageDto(index = idx, url = file.absolutePath, imageUrl = file.toURI().toString()),
                        offlineFilePath = file.absolutePath,
                    )
                }
            } else {
                val rawPages = withContext(Dispatchers.IO) {
                    fetchPageListAction(sourceId, chapter)
                }
                rawPages.mapIndexed { idx, dto ->
                    MangaReaderPageState(
                        index = idx,
                        page = dto,
                    )
                }
            }
            val clampedInitial = if (pageStates.isEmpty()) 0 else initialPage.coerceIn(0, pageStates.lastIndex)
            val safeInitial = normalizeTargetForMode(clampedInitial, pageStates, uiState.value.readingMode)
            updateState {
                copy(
                    pages = pageStates,
                    currentPageIndex = safeInitial,
                    isLoadingPages = false,
                    isOfflineChapter = isOffline,
                    errorMessage = if (pageStates.isEmpty()) "Chapter returned 0 pages." else null,
                )
            }
            if (pageStates.isNotEmpty()) {
                persistProgress(safeInitial)
                sendEffect(MangaReaderUiEffect.ScrollToPage(safeInitial))
                prefetchWindowAround(safeInitial)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            val needsChapterRefresh = allowAutoChapterRefresh &&
                (msg.contains("refresh", ignoreCase = true) || msg.contains("chapter list", ignoreCase = true))
            if (needsChapterRefresh) {
                runCatching {
                    val freshRaw = withContext(Dispatchers.IO) { fetchChaptersAction(sourceId, manga) }
                    if (freshRaw.isNotEmpty()) {
                        val freshAsc = normalizeAscending(freshRaw, chapter)
                        val rematched = matchChapter(freshAsc, chapter)
                        if (rematched != null) {
                            updateState { copy(chaptersAscending = freshAsc, currentChapter = rematched) }
                            loadChapterInternal(
                                chapter = rematched,
                                initialPage = initialPage,
                                allowAutoChapterRefresh = false,
                            )
                            return
                        }
                    }
                }
            }
            updateState {
                copy(
                    isLoadingPages = false,
                    errorMessage = msg.ifBlank { "Failed loading chapter pages" },
                )
            }
        }
    }

    private fun onPageFocused(pageIndex: Int) {
        val state = uiState.value
        if (state.pages.isEmpty()) return
        val clamped = pageIndex.coerceIn(0, state.pages.lastIndex)
        if (clamped != state.currentPageIndex) {
            updateState { copy(currentPageIndex = clamped) }
            persistProgress(clamped)
        }
        prefetchWindowAround(clamped)
    }

    private fun prefetchWindowAround(centerIndex: Int) {
        val pages = uiState.value.pages
        if (pages.isEmpty()) return
        val visible = visibleWebtoonPages
        if (pages.size > 36) {
            val retained = (centerIndex - 16)..(centerIndex + 16)
            fun outsideWindow(index: Int) = index !in retained && index !in visible

            cancelPageJobs(::outsideWindow)
            updateState {
                var trimmed: MutableList<MangaReaderPageState>? = null
                for (page in this.pages) {
                    if (outsideWindow(page.index) && (page.bitmap != null || page.isLoading)) {
                        val next = trimmed ?: this.pages.toMutableList().also { trimmed = it }
                        next[page.index] = page.copy(bitmap = null, isLoading = false)
                    }
                }
                trimmed?.let { copy(pages = it) } ?: this
            }
        }
        ensurePageLoaded(centerIndex)
        visible.forEach { ensurePageLoaded(it) }
        val start = (centerIndex - 2).coerceAtLeast(0)
        val end = (centerIndex + 4).coerceAtMost(pages.lastIndex)
        for (idx in start..end) {
            if (idx != centerIndex && idx !in visible) ensurePageLoaded(idx)
        }
    }

    private fun cancelPageJobs(shouldCancel: (Int) -> Boolean) {
        val cancelled = synchronized(activePageJobsLock) {
            val jobs = activePageJobs.filterKeys(shouldCancel).values.toList()
            activePageJobs.keys.removeAll(shouldCancel)
            jobs
        }
        cancelled.forEach { it.cancel() }
    }

    private fun ensurePageLoaded(
        pageIndex: Int,
        forceReload: Boolean = false,
    ) {
        val job = synchronized(activePageJobsLock) {
            val state = uiState.value
            val target = state.pages.getOrNull(pageIndex) ?: return
            if (state.isLoadingPages || (!forceReload && (target.bitmap != null || pageIndex in activePageJobs))) {
                return
            }
            val load = viewModelScope.launch(start = CoroutineStart.LAZY) {
                val owner = coroutineContext.job
                updatePageState(pageIndex, owner) { copy(isLoading = true, errorMessage = null) }
                try {
                    val bitmap = imageLoadSemaphore.withPermit {
                        withContext(Dispatchers.IO) { loadBitmap(target, forceReload) }
                    }
                    updatePageState(pageIndex, owner) { copy(bitmap = bitmap, isLoading = false, errorMessage = null) }
                } catch (e: Exception) {
                    coroutineContext.ensureActive()
                    updatePageState(pageIndex, owner) {
                        copy(isLoading = false, errorMessage = e.message ?: "Image load failed")
                    }
                }
            }
            activePageJobs.put(pageIndex, load)?.cancel()
            load.invokeOnCompletion {
                synchronized(activePageJobsLock) {
                    activePageJobs.remove(pageIndex, load)
                }
            }
            load
        }
        job.start()
    }

    private suspend fun loadBitmap(target: MangaReaderPageState, forceReload: Boolean): ImageBitmap {
        val offlineFile = target.offlineFilePath?.let(::File)
        if (!forceReload && offlineFile != null && offlineFile.exists() && offlineFile.length() > 0L) {
            val bytes = offlineFile.readBytes()
            currentCoroutineContext().ensureActive()
            return decodeBitmap(bytes)
        }
        // The worker cannot cancel a sent request. Keep its permit until it replies.
        val imageUrl = target.page.imageUrl?.takeIf { it.isNotBlank() }
            ?: withContext(NonCancellable) { resolveImageUrlAction(sourceId, target.page) }
        currentCoroutineContext().ensureActive()
        require(imageUrl.isNotBlank()) { "Page ${target.index + 1} did not resolve an image URL" }
        if (forceReload) MihonResponseCache.invalidateImage(sourceId, imageUrl, target.page.headers)
        val payload = withContext(NonCancellable) { fetchImageAction(sourceId, imageUrl, target.page.headers) }
        currentCoroutineContext().ensureActive()
        return decodeBitmap(Base64.getDecoder().decode(payload.base64Data))
    }

    private fun updatePageState(
        pageIndex: Int,
        owner: Job,
        transform: MangaReaderPageState.() -> MangaReaderPageState,
    ) {
        synchronized(activePageJobsLock) {
            if (activePageJobs[pageIndex] !== owner) return
            updateState {
                val page = pages.getOrNull(pageIndex) ?: return@updateState this
                copy(pages = pages.toMutableList().apply { this[pageIndex] = page.transform() })
            }
        }
    }

    private fun persistProgress(
        pageIndex: Int,
        extraReadUrls: Set<String> = emptySet(),
        forceComplete: Boolean = false,
    ) {
        val state = uiState.value
        if (state.pages.isEmpty() && !forceComplete) return
        val completed = forceComplete || isAtChapterCompletion(pageIndex, state.pages, state.readingMode)
        val completedUrls = extraReadUrls.toMutableSet()
        if (completed) {
            completedUrls.add(state.currentChapter.url)
            sessionCompletedChapters.add(state.currentChapter.url)
            sessionChapterPages.remove(state.currentChapter.url)
        } else if (state.pages.isNotEmpty()) {
            sessionChapterPages[state.currentChapter.url] = pageIndex
        }
        val recordedPage = if (completed && state.readingMode.isDoublePage && state.pages.isNotEmpty()) {
            state.pages.lastIndex
        } else {
            pageIndex
        }
        val progress = MangaReadingProgress(
            sourceId = sourceId,
            mangaUrl = manga.url,
            chapterUrl = state.currentChapter.url,
            chapterName = state.currentChapter.name,
            pageIndex = recordedPage,
            totalPages = state.pages.size,
            sourceName = sourceName,
            mangaTitle = manga.title,
            thumbnailUrl = manga.thumbnailUrl,
            readChapterUrls = completedUrls,
        )
        submitProgressAction(progress)
    }

    private fun isAtChapterCompletion(
        pageIndex: Int,
        pages: List<MangaReaderPageState>,
        mode: MangaReadingMode,
    ): Boolean {
        if (pages.isEmpty()) return false
        val lastIdx = pages.lastIndex
        if (mode.isDoublePage) {
            val lastSpread = buildSpreadRanges(pages).lastOrNull() ?: return false
            return pageIndex in lastSpread || pageIndex >= lastIdx
        }
        return pages.size > 1 && pageIndex >= lastIdx
    }

    private fun persistReaderSettings(debounced: Boolean = false) {
        val state = uiState.value
        val snapshot = MangaReaderSettings(
            readingMode = state.readingMode,
            fitMode = state.fitMode,
            zoomScale = state.zoomScale,
            webtoonGapDp = state.webtoonGapDp,
            backdrop = state.backdrop,
            displayFilter = state.displayFilter,
            showCornerIndicator = state.showCornerIndicator,
        )
        persistSettingsJob?.cancel()
        persistSettingsJob = viewModelScope.launch {
            if (debounced) {
                delay(120L)
            }
            runCatching {
                withContext(Dispatchers.IO) { saveSettingsAction(snapshot) }
            }
        }
    }

    override fun dispose() {
        persistSettingsJob?.cancel()
        chapterJob?.cancel()
        hydrateChaptersJob?.cancel()
        cancelAllPageJobs()
        super.dispose()
    }

    companion object {
        internal fun normalizeAscending(
            chapters: List<MihonChapterDto>,
            fallbackChapter: MihonChapterDto,
        ): List<MihonChapterDto> {
            val base = chapters.ifEmpty { listOf(fallbackChapter) }
            return MangaDetailsViewModel.orderChaptersForDisplay(base, descending = false)
        }

        internal fun buildSpreadRanges(pages: List<MangaReaderPageState>): List<IntRange> {
            if (pages.isEmpty()) return emptyList()
            val spreads = mutableListOf<IntRange>()
            var idx = 0
            while (idx < pages.size) {
                val first = pages[idx]
                if (first.isWideSpread || idx + 1 >= pages.size) {
                    spreads.add(idx..idx)
                    idx += 1
                } else {
                    val second = pages[idx + 1]
                    if (second.isWideSpread) {
                        spreads.add(idx..idx)
                        idx += 1
                    } else {
                        spreads.add(idx..(idx + 1))
                        idx += 2
                    }
                }
            }
            return spreads
        }

        internal fun normalizeTargetForMode(
            rawIndex: Int,
            pages: List<MangaReaderPageState>,
            mode: MangaReadingMode,
        ): Int {
            if (pages.isEmpty()) return 0
            val clamped = rawIndex.coerceIn(0, pages.lastIndex)
            if (!mode.isDoublePage) return clamped
            val spreads = buildSpreadRanges(pages)
            return spreads.firstOrNull { clamped in it }?.first ?: clamped
        }

        internal fun findChapterIndex(
            chapters: List<MihonChapterDto>,
            target: MihonChapterDto,
        ): Int {
            if (chapters.isEmpty()) return -1
            chapters.indexOfFirst { it.url == target.url }.takeIf { it >= 0 }?.let { return it }
            val normTarget = normalizeChapterUrl(target.url)
            chapters.indexOfFirst { normalizeChapterUrl(it.url) == normTarget }.takeIf { it >= 0 }?.let { return it }
            if (target.chapterNumber >= 0f) {
                chapters.indexOfFirst { it.chapterNumber >= 0f && it.chapterNumber == target.chapterNumber }
                    .takeIf { it >= 0 }
                    ?.let { return it }
            }
            return chapters.indexOfFirst { it.name.equals(target.name, ignoreCase = true) }
        }

        private fun normalizeChapterUrl(url: String): String = url.trim().trimEnd('/')

        internal fun matchChapter(
            chapters: List<MihonChapterDto>,
            target: MihonChapterDto,
        ): MihonChapterDto? = chapters.getOrNull(findChapterIndex(chapters, target))
    }
}
