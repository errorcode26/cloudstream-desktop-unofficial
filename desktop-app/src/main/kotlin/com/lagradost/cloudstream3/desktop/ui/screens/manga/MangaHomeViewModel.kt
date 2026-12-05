package com.lagradost.cloudstream3.desktop.ui.screens.manga

import com.lagradost.cloudstream3.desktop.repo.mihon.MihonRepositoryManager
import com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonResponseCache
import com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonSandboxedHost
import com.lagradost.cloudstream3.desktop.ui.base.BaseMviViewModel
import com.lagradost.mihon.ipc.MihonFilterDto
import com.lagradost.mihon.ipc.MihonMangaDto
import com.lagradost.mihon.ipc.MihonMangasPageDto
import com.lagradost.mihon.ipc.MihonSourceDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MangaHomeViewModel(
    private val activeSourcesFlow: StateFlow<List<MihonSourceDto>> = MihonRepositoryManager.activeSources,
    private val bookmarksFlow: StateFlow<List<MangaBookmarkEntry>> = MangaLibraryStore.bookmarks,
    private val progressFlow: StateFlow<Map<String, MangaReadingProgress>> = MangaLibraryStore.progressMap,
    private val refreshStoreAction: () -> Unit = { MangaLibraryStore.refreshForActiveProfile() },
    private val removeProgressAction: suspend (String) -> Unit = { MangaLibraryStore.removeProgress(it) },
    private val clearProgressAction: suspend () -> Unit = { MangaLibraryStore.clearProgress() },
    private val fetchPopularAction: suspend (Long, Int) -> MihonMangasPageDto = { sourceId, page ->
        MihonSandboxedHost.instance.getPopularManga(sourceId, page)
    },
    private val fetchLatestAction: suspend (Long, Int) -> MihonMangasPageDto = { sourceId, page ->
        MihonSandboxedHost.instance.getLatestUpdates(sourceId, page)
    },
    private val fetchSearchAction: suspend (Long, String, Int, List<MihonFilterDto>?) -> MihonMangasPageDto = { sourceId, query, page, filters ->
        MihonSandboxedHost.instance.getSearchManga(sourceId, query, page, filters)
    },
    private val fetchFiltersAction: suspend (Long) -> List<MihonFilterDto> = { sourceId ->
        MihonSandboxedHost.instance.getFilters(sourceId)
    },
    initialSettings: MangaReaderSettings = MangaLibraryStore.currentReaderSettings(),
    private val saveHomePrefsAction: suspend (MangaBrowseMode?, Long?) -> Unit = { mode, sid ->
        MangaLibraryStore.saveHomePreferences(mode, sid)
    },
) : BaseMviViewModel<MangaHomeUiState, MangaHomeUiEvent, MangaHomeUiEffect>(
    initialState = MangaHomeUiState(
        activeSources = activeSourcesFlow.value,
        selectedSourceId = initialSettings.lastSelectedSourceId
            ?.takeIf { savedId -> activeSourcesFlow.value.any { it.id == savedId } }
            ?: activeSourcesFlow.value.firstOrNull()?.id,
        browseMode = initialSettings.homeBrowseMode.takeIf { it != MangaBrowseMode.SEARCH } ?: MangaBrowseMode.DISCOVER,
        bookmarks = bookmarksFlow.value,
        progressMap = progressFlow.value,
    ),
) {
    private var activeLoadJob: Job? = null
    private var filterLoadJob: Job? = null

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { refreshStoreAction() }
            }
        }
        viewModelScope.launch {
            activeSourcesFlow.collect { sources ->
                val prevId = uiState.value.selectedSourceId
                val savedId = initialSettings.lastSelectedSourceId
                val nextSelected = when {
                    prevId != null && sources.any { it.id == prevId } -> prevId
                    savedId != null && sources.any { it.id == savedId } -> savedId
                    else -> sources.firstOrNull()?.id
                }
                val sourceChanged = nextSelected != prevId
                updateState {
                    copy(
                        activeSources = sources,
                        selectedSourceId = nextSelected,
                        browseMode = if (nextSelected != null && sources.firstOrNull { it.id == nextSelected }?.supportsLatest != true && browseMode == MangaBrowseMode.LATEST) {
                            MangaBrowseMode.POPULAR
                        } else {
                            browseMode
                        },
                    )
                }
                if (nextSelected != null && (sourceChanged || (uiState.value.mangas.isEmpty() && !uiState.value.isLoading && uiState.value.browseMode != MangaBrowseMode.BOOKMARKS))) {
                    loadFiltersForSource(nextSelected)
                    reloadCatalogPage()
                }
            }
        }
        viewModelScope.launch {
            bookmarksFlow.collect { list ->
                updateState { copy(bookmarks = list) }
            }
        }
        viewModelScope.launch {
            progressFlow.collect { map ->
                updateState { copy(progressMap = map) }
            }
        }
    }

    override fun handleEvent(event: MangaHomeUiEvent) {
        when (event) {
            MangaHomeUiEvent.OnRefreshSources -> {
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching { refreshStoreAction() }
                        runCatching { MihonRepositoryManager.refreshStateFlows() }
                        Unit
                    }
                    val snap = uiState.value
                    if (snap.selectedSourceId != null && snap.mangas.isEmpty() && snap.browseMode != MangaBrowseMode.BOOKMARKS) {
                        reloadCatalogPage()
                    }
                }
            }
            is MangaHomeUiEvent.OnSelectSource -> {
                if (uiState.value.selectedSourceId == event.sourceId && uiState.value.mangas.isNotEmpty()) return
                val prevMode = uiState.value.browseMode
                val targetSource = uiState.value.activeSources.firstOrNull { it.id == event.sourceId }
                val adjustedMode = if (prevMode == MangaBrowseMode.LATEST && targetSource?.supportsLatest != true) {
                    MangaBrowseMode.POPULAR
                } else {
                    prevMode
                }
                val modeToSave = if (adjustedMode != prevMode) adjustedMode else null
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching { saveHomePrefsAction(modeToSave, event.sourceId) }
                        runCatching { MihonRepositoryManager.recordActiveSourceSelection(event.sourceId) }
                    }
                }
                updateState {
                    copy(
                        selectedSourceId = event.sourceId,
                        browseMode = adjustedMode,
                        mangas = emptyList(),
                        latestMangas = emptyList(),
                        isLoadingLatest = false,
                        filters = emptyList(),
                        defaultFilters = emptyList(),
                        currentPage = 1,
                        hasNextPage = false,
                        errorMessage = null,
                    )
                }
                loadFiltersForSource(event.sourceId)
                if (adjustedMode != MangaBrowseMode.BOOKMARKS) {
                    reloadCatalogPage()
                }
            }
            is MangaHomeUiEvent.OnSelectMode -> {
                if (uiState.value.browseMode == event.mode) return
                updateState {
                    copy(
                        browseMode = event.mode,
                        mangas = if (event.mode == MangaBrowseMode.BOOKMARKS) mangas else emptyList(),
                        currentPage = 1,
                        hasNextPage = false,
                        errorMessage = null,
                    )
                }
                if (event.mode != MangaBrowseMode.SEARCH) {
                    viewModelScope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) { saveHomePrefsAction(event.mode, null) }
                        }
                    }
                }
                if (event.mode != MangaBrowseMode.BOOKMARKS) {
                    reloadCatalogPage()
                }
            }
            is MangaHomeUiEvent.OnSearchQueryChanged -> {
                updateState { copy(searchQuery = event.query) }
            }
            MangaHomeUiEvent.OnSubmitSearch -> {
                updateState {
                    copy(
                        browseMode = MangaBrowseMode.SEARCH,
                        currentPage = 1,
                        errorMessage = null,
                    )
                }
                reloadCatalogPage()
            }
            MangaHomeUiEvent.OnLoadNextPage -> loadNextPage()
            MangaHomeUiEvent.OnRetry -> {
                uiState.value.selectedSourceId?.let { MihonResponseCache.invalidateSourceCatalog(it) }
                reloadCatalogPage()
            }
            MangaHomeUiEvent.OnOpenFilters -> {
                updateState { copy(showFilterDialog = true) }
                val sourceId = uiState.value.selectedSourceId
                if (sourceId != null && uiState.value.filters.isEmpty()) {
                    loadFiltersForSource(sourceId)
                }
            }
            MangaHomeUiEvent.OnCloseFilters -> {
                updateState { copy(showFilterDialog = false) }
            }
            is MangaHomeUiEvent.OnApplyFilters -> {
                updateState {
                    copy(
                        filters = event.updatedFilters,
                        showFilterDialog = false,
                        browseMode = MangaBrowseMode.SEARCH,
                        currentPage = 1,
                        errorMessage = null,
                    )
                }
                reloadCatalogPage()
            }
            MangaHomeUiEvent.OnResetFilters -> {
                val sourceId = uiState.value.selectedSourceId
                if (sourceId != null) {
                    loadFiltersForSource(sourceId)
                }
            }
            is MangaHomeUiEvent.OnRemoveContinueReading -> {
                viewModelScope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) { removeProgressAction(event.compositeKey) }
                    }.onFailure { err ->
                        sendEffect(MangaHomeUiEffect.ShowMessage(err.message ?: "Failed removing reading progress", isError = true))
                    }
                }
            }
            MangaHomeUiEvent.OnClearContinueReading -> {
                viewModelScope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) { clearProgressAction() }
                    }.onFailure { err ->
                        sendEffect(MangaHomeUiEffect.ShowMessage(err.message ?: "Failed clearing Continue Reading", isError = true))
                    }
                }
            }
        }
    }

    private fun loadFiltersForSource(sourceId: Long) {
        val source = uiState.value.activeSources.firstOrNull { it.id == sourceId }
        if (source?.hasFilters != true) {
            updateState { copy(filters = emptyList(), defaultFilters = emptyList()) }
            return
        }
        filterLoadJob?.cancel()
        filterLoadJob = viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) { fetchFiltersAction(sourceId) }
                if (uiState.value.selectedSourceId == sourceId) {
                    updateState { copy(filters = loaded, defaultFilters = loaded) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Non-fatal: source might declare filters=true without filter entries
            }
        }
    }

    private fun reloadCatalogPage() {
        val snapshot = uiState.value
        val sourceId = snapshot.selectedSourceId ?: return
        if (snapshot.browseMode == MangaBrowseMode.BOOKMARKS) return

        val supportsLatest = snapshot.selectedSource?.supportsLatest == true
        activeLoadJob?.cancel()
        activeLoadJob = viewModelScope.launch {
            updateState {
                copy(
                    isLoading = true,
                    isLoadingLatest = snapshot.browseMode == MangaBrowseMode.DISCOVER && supportsLatest,
                    isLoadingMore = false,
                    currentPage = 1,
                    errorMessage = null,
                )
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    fetchPageForState(snapshot, page = 1)
                }
                if (uiState.value.selectedSourceId == sourceId) {
                    updateState {
                        copy(
                            mangas = result.mangas.map { it.copy(sourceId = sourceId) },
                            currentPage = 1,
                            hasNextPage = result.hasNextPage,
                            isLoading = false,
                            errorMessage = null,
                        )
                    }
                }
                if (snapshot.browseMode == MangaBrowseMode.DISCOVER && supportsLatest && uiState.value.selectedSourceId == sourceId) {
                    val latestList = try {
                        withContext(Dispatchers.IO) {
                            fetchLatestAction(sourceId, 1).mangas.map { it.copy(sourceId = sourceId) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                    if (uiState.value.selectedSourceId == sourceId) {
                        updateState {
                            copy(
                                latestMangas = latestList,
                                isLoadingLatest = false,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (uiState.value.selectedSourceId == sourceId) {
                    updateState {
                        copy(
                            isLoading = false,
                            isLoadingLatest = false,
                            errorMessage = e.message ?: "Failed loading catalog from source",
                        )
                    }
                }
            }
        }
    }

    private fun loadNextPage() {
        val snapshot = uiState.value
        val sourceId = snapshot.selectedSourceId ?: return
        if (snapshot.isLoading || snapshot.isLoadingMore || !snapshot.hasNextPage) return
        if (snapshot.browseMode == MangaBrowseMode.BOOKMARKS) return

        val nextPage = snapshot.currentPage + 1
        activeLoadJob = viewModelScope.launch {
            updateState { copy(isLoadingMore = true, errorMessage = null) }
            try {
                val result = withContext(Dispatchers.IO) {
                    fetchPageForState(snapshot, page = nextPage)
                }
                if (uiState.value.selectedSourceId == sourceId) {
                    updateState {
                        val existingUrls = mangas.map { it.url }.toHashSet()
                        val appended = result.mangas
                            .map { it.copy(sourceId = sourceId) }
                            .filter { it.url !in existingUrls }
                        copy(
                            mangas = mangas + appended,
                            currentPage = nextPage,
                            hasNextPage = result.hasNextPage && appended.isNotEmpty(),
                            isLoadingMore = false,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (uiState.value.selectedSourceId == sourceId) {
                    updateState { copy(isLoadingMore = false) }
                    sendEffect(MangaHomeUiEffect.ShowMessage(e.message ?: "Failed loading page $nextPage", isError = true))
                }
            }
        }
    }

    private suspend fun fetchPageForState(
        snapshot: MangaHomeUiState,
        page: Int,
    ): MihonMangasPageDto {
        val sourceId = requireNotNull(snapshot.selectedSourceId)
        return when (snapshot.browseMode) {
            MangaBrowseMode.DISCOVER, MangaBrowseMode.POPULAR -> fetchPopularAction(sourceId, page)
            MangaBrowseMode.LATEST -> fetchLatestAction(sourceId, page)
            MangaBrowseMode.SEARCH -> fetchSearchAction(
                sourceId,
                snapshot.searchQuery,
                page,
                snapshot.filters.takeIf { it.isNotEmpty() },
            )
            MangaBrowseMode.BOOKMARKS -> MihonMangasPageDto(mangas = emptyList(), hasNextPage = false)
        }
    }
}
