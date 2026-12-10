package com.lagradost.cloudstream3.desktop.ui.screens.manga

import com.lagradost.cloudstream3.desktop.downloader.MangaChapterDownloadTask
import com.lagradost.cloudstream3.desktop.downloader.MangaDownloadManager
import com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonResponseCache
import com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonSandboxedHost
import com.lagradost.cloudstream3.desktop.ui.base.BaseMviViewModel
import com.lagradost.mihon.ipc.MihonChapterDto
import com.lagradost.mihon.ipc.MihonMangaDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class MangaDetailsViewModel(
    val sourceId: Long,
    val sourceName: String,
    initialManga: MihonMangaDto,
    private val bookmarksFlow: StateFlow<List<MangaBookmarkEntry>> = MangaLibraryStore.bookmarks,
    private val progressFlow: StateFlow<Map<String, MangaReadingProgress>> = MangaLibraryStore.progressMap,
    private val fetchDetailsAction: suspend (Long, MihonMangaDto) -> MihonMangaDto = { sid, manga ->
        MihonSandboxedHost.instance.getMangaDetails(sid, manga)
    },
    private val fetchChaptersAction: suspend (Long, MihonMangaDto) -> List<MihonChapterDto> = { sid, manga ->
        MihonSandboxedHost.instance.getChapterList(sid, manga)
    },
    private val toggleBookmarkAction: suspend (Long, String, MihonMangaDto) -> Boolean = { sid, sName, manga ->
        MangaLibraryStore.toggleBookmark(sid, sName, manga)
    },
    initialChapterViewMode: MangaChapterViewMode = MangaLibraryStore.currentReaderSettings().chapterViewMode,
    private val saveChapterViewModeAction: suspend (MangaChapterViewMode) -> Unit = { mode ->
        MangaLibraryStore.saveChapterViewMode(mode)
    },
    initialSortDescending: Boolean = MangaLibraryStore.currentReaderSettings().chapterSortDescending,
    initialUnreadOnly: Boolean = MangaLibraryStore.currentReaderSettings().chapterUnreadOnly,
    private val saveSortOrderAction: suspend (Boolean) -> Unit = { desc ->
        MangaLibraryStore.saveDetailsPreferences(chapterSortDescending = desc)
    },
    private val saveUnreadOnlyAction: suspend (Boolean) -> Unit = { unread ->
        MangaLibraryStore.saveDetailsPreferences(chapterUnreadOnly = unread)
    },
    private val markChaptersReadAction: suspend (Long, String, MihonMangaDto, Collection<MihonChapterDto>, Boolean) -> Unit = { sid, sName, m, chs, read ->
        MangaLibraryStore.markChaptersRead(sid, sName, m, chs, read)
    },
    private val downloadsFlow: StateFlow<List<MangaChapterDownloadTask>> = MangaDownloadManager.tasks,
    private val enqueueDownloadsAction: (Long, String, MihonMangaDto, List<MihonChapterDto>) -> Unit = { sid, sName, m, chs ->
        MangaDownloadManager.enqueueChapters(sid, sName, m, chs)
    },
    private val deleteDownloadsAction: suspend (Collection<MangaChapterDownloadTask>) -> Unit = { tasks ->
        MangaDownloadManager.deleteChapters(tasks)
    },
    private val pauseDownloadAction: (String) -> Unit = { taskId -> MangaDownloadManager.pauseChapter(taskId) },
    private val resumeDownloadAction: (String) -> Unit = { taskId -> MangaDownloadManager.resumeChapter(taskId) },
    private val cancelDownloadAction: (String) -> Unit = { taskId -> MangaDownloadManager.cancelAndRemoveTask(taskId) },
    private val getDownloadedChaptersAction: (Long, String) -> List<MihonChapterDto> = { sid, mUrl ->
        MangaDownloadManager.getDownloadedChaptersForManga(sid, mUrl)
    },
) : BaseMviViewModel<MangaDetailsUiState, MangaDetailsUiEvent, MangaDetailsUiEffect>(
    initialState = MangaDetailsUiState(
        sourceId = sourceId,
        sourceName = sourceName,
        manga = initialManga,
        sortDescending = initialSortDescending,
        unreadOnly = initialUnreadOnly,
        chapterViewMode = initialChapterViewMode,
        isBookmarked = bookmarksFlow.value.any { it.compositeKey == MangaLibraryStore.compositeKey(sourceId, initialManga.url) },
        readingProgress = progressFlow.value[MangaLibraryStore.compositeKey(sourceId, initialManga.url)],
    ),
) {
    private var loadJob: Job? = null

    init {
        val targetKey = MangaLibraryStore.compositeKey(sourceId, initialManga.url)
        viewModelScope.launch {
            bookmarksFlow.collect { list ->
                updateState { copy(isBookmarked = list.any { it.compositeKey == targetKey }) }
            }
        }
        viewModelScope.launch {
            progressFlow.collect { map ->
                updateState { copy(readingProgress = map[targetKey]) }
            }
        }
        viewModelScope.launch {
            downloadsFlow.collect { taskList ->
                val forSeries = taskList
                    .filter { it.mangaKey == targetKey }
                    .associateBy { it.chapter.url }
                updateState { copy(chapterDownloads = forSeries) }
            }
        }
        loadDetailsAndChapters(forceRefresh = false)
    }

    override fun handleEvent(event: MangaDetailsUiEvent) {
        when (event) {
            MangaDetailsUiEvent.OnRefresh -> loadDetailsAndChapters(forceRefresh = true)
            MangaDetailsUiEvent.OnToggleSortOrder -> {
                val nextDesc = !uiState.value.sortDescending
                updateState {
                    copy(
                        sortDescending = nextDesc,
                        chapters = chapters.reversed(),
                    )
                }
                viewModelScope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) { saveSortOrderAction(nextDesc) }
                    }
                }
            }
            MangaDetailsUiEvent.OnToggleUnreadOnly -> {
                val nextUnread = !uiState.value.unreadOnly
                updateState { copy(unreadOnly = nextUnread) }
                viewModelScope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) { saveUnreadOnlyAction(nextUnread) }
                    }
                }
            }
            MangaDetailsUiEvent.OnToggleBookmark -> toggleBookmark()
            is MangaDetailsUiEvent.OnSetChapterViewMode -> {
                updateState { copy(chapterViewMode = event.mode) }
                viewModelScope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) { saveChapterViewModeAction(event.mode) }
                    }
                }
            }
            is MangaDetailsUiEvent.OnChapterFilterChanged -> {
                updateState { copy(chapterFilterQuery = event.query) }
            }
            is MangaDetailsUiEvent.OnMarkChapterRead -> {
                val snap = uiState.value
                viewModelScope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            markChaptersReadAction(sourceId, sourceName, snap.manga, listOf(event.chapter), event.read)
                        }
                    }
                }
            }
            is MangaDetailsUiEvent.OnMarkPreviousChaptersRead -> {
                val snap = uiState.value
                val ascending = orderChaptersForDisplay(snap.chapters, descending = false)
                val targetIdx = ascending.indexOfFirst { it.url == event.chapter.url }
                if (targetIdx >= 0) {
                    val targets = ascending.subList(0, targetIdx + 1)
                    viewModelScope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                markChaptersReadAction(sourceId, sourceName, snap.manga, targets, true)
                            }
                        }
                    }
                }
            }
            is MangaDetailsUiEvent.OnDownloadChapters -> {
                val snap = uiState.value
                if (event.chapters.isNotEmpty()) {
                    viewModelScope.launch(Dispatchers.IO) {
                        enqueueDownloadsAction(sourceId, sourceName, snap.manga, event.chapters)
                    }
                }
            }
            is MangaDetailsUiEvent.OnDeleteDownloadedChapters -> {
                val map = uiState.value.chapterDownloads
                val tasks = event.chapters.mapNotNull { map[it.url] }
                if (tasks.isNotEmpty()) {
                    viewModelScope.launch(Dispatchers.IO) {
                        deleteDownloadsAction(tasks)
                        sendEffect(
                            MangaDetailsUiEffect.ShowMessage(
                                if (tasks.size == 1) "Deleted offline chapter '${tasks.first().chapter.name}'"
                                else "Deleted ${tasks.size} downloaded chapters",
                            ),
                        )
                    }
                }
            }
            is MangaDetailsUiEvent.OnPauseChapterDownload -> {
                val id = uiState.value.chapterDownloads[event.chapterUrl]?.id ?: return
                viewModelScope.launch(Dispatchers.IO) { pauseDownloadAction(id) }
            }
            is MangaDetailsUiEvent.OnResumeChapterDownload -> {
                val id = uiState.value.chapterDownloads[event.chapterUrl]?.id ?: return
                viewModelScope.launch(Dispatchers.IO) { resumeDownloadAction(id) }
            }
            is MangaDetailsUiEvent.OnCancelChapterDownload -> {
                val id = uiState.value.chapterDownloads[event.chapterUrl]?.id ?: return
                viewModelScope.launch(Dispatchers.IO) { cancelDownloadAction(id) }
            }
        }
    }

    private fun loadDetailsAndChapters(forceRefresh: Boolean = false) {
        val baseManga = uiState.value.manga
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (forceRefresh) {
                MihonResponseCache.invalidateManga(sourceId, baseManga.url)
            }
            updateState {
                copy(
                    isLoadingDetails = true,
                    isLoadingChapters = true,
                    errorMessage = null,
                )
            }
            try {
                withContext(Dispatchers.IO) {
                    // Run details then chapters sequentially: some Mihon sources forbid concurrent getMangaUpdate calls per manga.
                    val detailsResult = runCatching { fetchDetailsAction(sourceId, baseManga) }
                    val mergedManga = detailsResult.getOrNull()?.let { fetched ->
                        baseManga.copy(
                            title = fetched.title.ifBlank { baseManga.title },
                            artist = fetched.artist ?: baseManga.artist,
                            author = fetched.author ?: baseManga.author,
                            description = fetched.description ?: baseManga.description,
                            genre = fetched.genre ?: baseManga.genre,
                            status = if (fetched.status != 0) fetched.status else baseManga.status,
                            thumbnailUrl = fetched.thumbnailUrl ?: baseManga.thumbnailUrl,
                            updateStrategy = fetched.updateStrategy,
                            initialized = true,
                            sourceId = sourceId,
                            memoJson = mergeMemoJson(baseManga.memoJson, fetched.memoJson),
                        )
                    } ?: baseManga

                    val chaptersResult = runCatching { fetchChaptersAction(sourceId, mergedManga) }
                    val rawChapters = chaptersResult.getOrNull()
                    val offlineFallbackChapters = if (rawChapters == null) {
                        getDownloadedChaptersAction(sourceId, mergedManga.url)
                    } else {
                        emptyList()
                    }
                    val resolvedChapters = rawChapters ?: offlineFallbackChapters
                    val ordered = if (resolvedChapters.isNotEmpty()) {
                        orderChaptersForDisplay(resolvedChapters, uiState.value.sortDescending)
                    } else {
                        uiState.value.chapters
                    }

                    val firstError = detailsResult.exceptionOrNull()?.message
                        ?: chaptersResult.exceptionOrNull()?.message
                    val usedOfflineFallback = rawChapters == null && offlineFallbackChapters.isNotEmpty()

                    updateState {
                        copy(
                            manga = mergedManga,
                            chapters = ordered,
                            isOfflineFallback = usedOfflineFallback,
                            isLoadingDetails = false,
                            isLoadingChapters = false,
                            errorMessage = if (rawChapters == null && !usedOfflineFallback) firstError else null,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateState {
                    copy(
                        isLoadingDetails = false,
                        isLoadingChapters = false,
                        errorMessage = e.message ?: "Failed loading manga details",
                    )
                }
            }
        }
    }

    private fun toggleBookmark() {
        val snapshot = uiState.value
        viewModelScope.launch {
            try {
                val nowSaved = withContext(Dispatchers.IO) {
                    toggleBookmarkAction(sourceId, sourceName, snapshot.manga)
                }
                updateState { copy(isBookmarked = nowSaved) }
                sendEffect(
                    MangaDetailsUiEffect.ShowMessage(
                        if (nowSaved) "Added '${snapshot.manga.title}' to Manga bookmarks" else "Removed from Manga bookmarks",
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sendEffect(MangaDetailsUiEffect.ShowMessage(e.message ?: "Failed updating bookmark", isError = true))
            }
        }
    }

    companion object {
        internal fun mergeMemoJson(
            baseMemoJson: String,
            fetchedMemoJson: String,
        ): String {
            if (baseMemoJson.isBlank() || baseMemoJson == "{}") {
                return fetchedMemoJson.ifBlank { "{}" }
            }
            if (fetchedMemoJson.isBlank() || fetchedMemoJson == "{}") {
                return baseMemoJson
            }
            return runCatching {
                val baseObj = Json.parseToJsonElement(baseMemoJson).jsonObject
                val fetchedObj = Json.parseToJsonElement(fetchedMemoJson).jsonObject
                Json.encodeToString(JsonObject.serializer(), JsonObject(baseObj + fetchedObj))
            }.getOrDefault(fetchedMemoJson)
        }

        private val CHAPTER_NAME_NUMBER_REGEX =
            Regex("""(?i)(?:\bch(?:apter)?\.?\s*|\bep(?:isode)?\.?\s*|#)(\d+(?:\.\d+)?)|^\s*(\d+(?:\.\d+)?)\b""")

        internal fun parseChapterNumberFromName(name: String): Float? {
            val match = CHAPTER_NAME_NUMBER_REGEX.find(name) ?: return null
            val raw = match.groupValues[1].ifBlank { match.groupValues[2] }
            return raw.toFloatOrNull()
        }

        private fun shouldReverseToChronological(rawChapters: List<MihonChapterDto>): Boolean {
            val validNumbers = rawChapters.mapNotNull { it.chapterNumber.takeIf { num -> num >= 0f } }
            val distinctValid = validNumbers.distinct()
            if (distinctValid.size > 1) {
                return validNumbers.first() > validNumbers.last()
            }
            val parsedNameNumbers = rawChapters.mapNotNull { parseChapterNumberFromName(it.name) }
            if (parsedNameNumbers.distinct().size > 1 && parsedNameNumbers.size >= rawChapters.size / 2) {
                return parsedNameNumbers.first() > parsedNameNumbers.last()
            }
            val uploadDates = rawChapters.mapNotNull { it.dateUpload.takeIf { ts -> ts > 0L } }
            if (uploadDates.distinct().size > 1) {
                return uploadDates.first() > uploadDates.last()
            }
            // Mihon sources almost universally return latest chapter at index 0 when metadata gives no direction signal.
            return true
        }

        internal fun orderChaptersForDisplay(
            rawChapters: List<MihonChapterDto>,
            descending: Boolean,
        ): List<MihonChapterDto> {
            if (rawChapters.size <= 1) return rawChapters
            val validNumbers = rawChapters.mapNotNull { it.chapterNumber.takeIf { num -> num >= 0f } }
            val distinctValid = validNumbers.distinct()
            val chronological = if (shouldReverseToChronological(rawChapters)) rawChapters.reversed() else rawChapters
            val ascending = if (distinctValid.size > 1 && validNumbers.size >= rawChapters.size / 2) {
                var anchorNumber = Float.NEGATIVE_INFINITY
                chronological.mapIndexed { idx, chapter ->
                    val key = if (chapter.chapterNumber >= 0f) {
                        anchorNumber = chapter.chapterNumber
                        chapter.chapterNumber
                    } else {
                        anchorNumber
                    }
                    Triple(key, idx, chapter)
                }.sortedWith(compareBy<Triple<Float, Int, MihonChapterDto>>({ it.first }, { it.second }))
                    .map { it.third }
            } else {
                chronological
            }
            return if (descending) ascending.reversed() else ascending
        }
    }
}
