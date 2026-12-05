package com.lagradost.cloudstream3.desktop.ui.screens.manga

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
) : BaseMviViewModel<MangaDetailsUiState, MangaDetailsUiEvent, MangaDetailsUiEffect>(
    initialState = MangaDetailsUiState(
        sourceId = sourceId,
        sourceName = sourceName,
        manga = initialManga,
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
        loadDetailsAndChapters()
    }

    override fun handleEvent(event: MangaDetailsUiEvent) {
        when (event) {
            MangaDetailsUiEvent.OnRefresh -> loadDetailsAndChapters()
            MangaDetailsUiEvent.OnToggleSortOrder -> {
                updateState {
                    copy(
                        sortDescending = !sortDescending,
                        chapters = chapters.reversed(),
                    )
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
        }
    }

    private fun loadDetailsAndChapters() {
        val baseManga = uiState.value.manga
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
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
                    val ordered = if (rawChapters != null) {
                        orderChaptersForDisplay(rawChapters, uiState.value.sortDescending)
                    } else {
                        uiState.value.chapters
                    }

                    val firstError = detailsResult.exceptionOrNull()?.message
                        ?: chaptersResult.exceptionOrNull()?.message

                    updateState {
                        copy(
                            manga = mergedManga,
                            chapters = ordered,
                            isLoadingDetails = false,
                            isLoadingChapters = false,
                            errorMessage = if (rawChapters == null) firstError else null,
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

        internal fun orderChaptersForDisplay(
            rawChapters: List<MihonChapterDto>,
            descending: Boolean,
        ): List<MihonChapterDto> {
            if (rawChapters.size <= 1) return rawChapters
            val validNumbers = rawChapters.mapNotNull { it.chapterNumber.takeIf { num -> num >= 0f } }
            val distinctValid = validNumbers.distinct()
            val shouldReverseFirst = if (distinctValid.size <= 1) {
                // Mihon sources almost universally return latest chapter at index 0 when numbers are unparsed/uniform
                true
            } else {
                validNumbers.first() > validNumbers.last()
            }
            val chronological = if (shouldReverseFirst) rawChapters.reversed() else rawChapters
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
