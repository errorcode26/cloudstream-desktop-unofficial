package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import com.lagradost.cloudstream3.desktop.downloader.MangaChapterDownloadTask
import com.lagradost.cloudstream3.desktop.ui.base.UiEffect
import com.lagradost.cloudstream3.desktop.ui.base.UiEvent
import com.lagradost.cloudstream3.desktop.ui.base.UiState
import com.lagradost.mihon.ipc.MihonChapterDto
import com.lagradost.mihon.ipc.MihonFilterDto
import com.lagradost.mihon.ipc.MihonMangaDto
import com.lagradost.mihon.ipc.MihonPageDto
import com.lagradost.mihon.ipc.MihonSourceDto

enum class MangaBrowseMode(val label: String) {
    DISCOVER("Discover"),
    POPULAR("Popular"),
    LATEST("Latest"),
    SEARCH("Search"),
    BOOKMARKS("Bookmarks"),
}

enum class MangaReadingMode(val label: String) {
    VERTICAL_WEBTOON("Webtoon Scroll"),
    SINGLE_LTR("Single Page (LTR)"),
    SINGLE_RTL("Single Page (RTL)"),
    DOUBLE_LTR("Double Page (LTR)"),
    DOUBLE_RTL("Double Page (RTL)"),
    ;

    val isPaged: Boolean
        get() = this != VERTICAL_WEBTOON

    val isDoublePage: Boolean
        get() = this == DOUBLE_LTR || this == DOUBLE_RTL

    val isRtl: Boolean
        get() = this == SINGLE_RTL || this == DOUBLE_RTL
}

enum class MangaPageFitMode(val label: String) {
    FIT_HEIGHT("Fit Height"),
    FIT_WIDTH("Fit Width"),
    ORIGINAL("Original (1:1)"),
}

enum class MangaReaderBackdrop(val label: String) {
    THEME("Theme"),
    DARK_SLATE("Dark Canvas"),
    AMOLED_BLACK("AMOLED Black"),
}

@Immutable
data class MangaHomeUiState(
    val activeSources: List<MihonSourceDto> = emptyList(),
    val selectedSourceId: Long? = null,
    val browseMode: MangaBrowseMode = MangaBrowseMode.DISCOVER,
    val searchQuery: String = "",
    val mangas: List<MihonMangaDto> = emptyList(),
    val latestMangas: List<MihonMangaDto> = emptyList(),
    val bookmarks: List<MangaBookmarkEntry> = emptyList(),
    val progressMap: Map<String, MangaReadingProgress> = emptyMap(),
    val filters: List<MihonFilterDto> = emptyList(),
    val defaultFilters: List<MihonFilterDto> = emptyList(),
    val showFilterDialog: Boolean = false,
    val currentPage: Int = 1,
    val hasNextPage: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingLatest: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
) : UiState {
    val selectedSource: MihonSourceDto?
        get() = activeSources.firstOrNull { it.id == selectedSourceId }
}

sealed interface MangaHomeUiEvent : UiEvent {
    data object OnRefreshSources : MangaHomeUiEvent
    data class OnSelectSource(val sourceId: Long) : MangaHomeUiEvent
    data class OnSelectMode(val mode: MangaBrowseMode) : MangaHomeUiEvent
    data class OnSearchQueryChanged(val query: String) : MangaHomeUiEvent
    data object OnSubmitSearch : MangaHomeUiEvent
    data object OnLoadNextPage : MangaHomeUiEvent
    data object OnRetry : MangaHomeUiEvent
    data object OnOpenFilters : MangaHomeUiEvent
    data object OnCloseFilters : MangaHomeUiEvent
    data class OnApplyFilters(val updatedFilters: List<MihonFilterDto>) : MangaHomeUiEvent
    data object OnResetFilters : MangaHomeUiEvent
    data class OnRemoveContinueReading(val compositeKey: String) : MangaHomeUiEvent
    data object OnClearContinueReading : MangaHomeUiEvent
}

sealed interface MangaHomeUiEffect : UiEffect {
    data class ShowMessage(val message: String, val isError: Boolean = false) : MangaHomeUiEffect
}

enum class MangaChapterViewMode(val label: String) {
    CARDS("Cards"),
    COMPACT("Compact"),
    LIST("List"),
}

@Immutable
data class MangaDetailsUiState(
    val sourceId: Long,
    val sourceName: String,
    val manga: MihonMangaDto,
    val chapters: List<MihonChapterDto> = emptyList(),
    val sortDescending: Boolean = true,
    val unreadOnly: Boolean = false,
    val chapterViewMode: MangaChapterViewMode = MangaChapterViewMode.CARDS,
    val chapterFilterQuery: String = "",
    val isBookmarked: Boolean = false,
    val readingProgress: MangaReadingProgress? = null,
    val chapterDownloads: Map<String, MangaChapterDownloadTask> = emptyMap(),
    val isOfflineFallback: Boolean = false,
    val isLoadingDetails: Boolean = true,
    val isLoadingChapters: Boolean = true,
    val errorMessage: String? = null,
) : UiState

sealed interface MangaDetailsUiEvent : UiEvent {
    data object OnRefresh : MangaDetailsUiEvent
    data object OnToggleSortOrder : MangaDetailsUiEvent
    data object OnToggleUnreadOnly : MangaDetailsUiEvent
    data object OnToggleBookmark : MangaDetailsUiEvent
    data class OnSetChapterViewMode(val mode: MangaChapterViewMode) : MangaDetailsUiEvent
    data class OnChapterFilterChanged(val query: String) : MangaDetailsUiEvent
    data class OnMarkChapterRead(val chapter: MihonChapterDto, val read: Boolean) : MangaDetailsUiEvent
    data class OnMarkPreviousChaptersRead(val chapter: MihonChapterDto) : MangaDetailsUiEvent
    data class OnDownloadChapters(val chapters: List<MihonChapterDto>) : MangaDetailsUiEvent
    data class OnDeleteDownloadedChapters(val chapters: List<MihonChapterDto>) : MangaDetailsUiEvent
    data class OnPauseChapterDownload(val chapterUrl: String) : MangaDetailsUiEvent
    data class OnResumeChapterDownload(val chapterUrl: String) : MangaDetailsUiEvent
    data class OnCancelChapterDownload(val chapterUrl: String) : MangaDetailsUiEvent
}

sealed interface MangaDetailsUiEffect : UiEffect {
    data class ShowMessage(val message: String, val isError: Boolean = false) : MangaDetailsUiEffect
}

@Immutable
data class MangaReaderPageState(
    val index: Int,
    val page: MihonPageDto,
    val offlineFilePath: String? = null,
    val bitmap: ImageBitmap? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
) {
    val isWideSpread: Boolean
        get() = bitmap != null && bitmap.height > 0 && (bitmap.width.toFloat() / bitmap.height.toFloat()) > 1.15f
}

@Immutable
data class MangaReaderUiState(
    val sourceId: Long,
    val sourceName: String,
    val manga: MihonMangaDto,
    val chaptersAscending: List<MihonChapterDto>,
    val currentChapter: MihonChapterDto,
    val pages: List<MangaReaderPageState> = emptyList(),
    val currentPageIndex: Int = 0,
    val readingMode: MangaReadingMode = MangaReadingMode.VERTICAL_WEBTOON,
    val fitMode: MangaPageFitMode = MangaPageFitMode.FIT_HEIGHT,
    val zoomScale: Float = 1.0f,
    val webtoonGapDp: Int = 0,
    val backdrop: MangaReaderBackdrop = MangaReaderBackdrop.THEME,
    val showOverlayControls: Boolean = true,
    val showCornerIndicator: Boolean = true,
    val showChapterDrawer: Boolean = false,
    val showShortcutsSheet: Boolean = false,
    val isLoadingPages: Boolean = true,
    val isRefreshingChapters: Boolean = false,
    val isOfflineChapter: Boolean = false,
    val errorMessage: String? = null,
) : UiState {
    val currentChapterPos: Int
        get() = MangaReaderViewModel.findChapterIndex(chaptersAscending, currentChapter)

    val hasPreviousChapter: Boolean
        get() = currentChapterPos > 0

    val hasNextChapter: Boolean
        get() = currentChapterPos in 0 until (chaptersAscending.size - 1)

    val previousChapterDto: MihonChapterDto?
        get() = chaptersAscending.getOrNull(currentChapterPos - 1)

    val nextChapterDto: MihonChapterDto?
        get() = chaptersAscending.getOrNull(currentChapterPos + 1)

    val canStepPageForward: Boolean
        get() {
            if (isLoadingPages || pages.isEmpty()) return false
            if (!readingMode.isDoublePage) return currentPageIndex < pages.lastIndex
            val spreads = MangaReaderViewModel.buildSpreadRanges(pages)
            val spreadPos = spreads.indexOfFirst { currentPageIndex in it }
            return spreadPos in 0 until spreads.lastIndex
        }

    val canStepPageBackward: Boolean
        get() {
            if (isLoadingPages || pages.isEmpty()) return false
            if (!readingMode.isDoublePage) return currentPageIndex > 0
            val spreads = MangaReaderViewModel.buildSpreadRanges(pages)
            val spreadPos = spreads.indexOfFirst { currentPageIndex in it }
            return spreadPos > 0
        }

    val canRefreshChapterList: Boolean
        get() = errorMessage?.contains("chapter", ignoreCase = true) == true ||
            errorMessage?.contains("refresh", ignoreCase = true) == true ||
            chaptersAscending.size <= 1
}

sealed interface MangaReaderUiEvent : UiEvent {
    data class OnOpenChapter(val chapter: MihonChapterDto, val initialPageIndex: Int? = null) : MangaReaderUiEvent
    data object OnPreviousChapter : MangaReaderUiEvent
    data object OnNextChapter : MangaReaderUiEvent
    data class OnPageChanged(val pageIndex: Int) : MangaReaderUiEvent
    data class OnJumpToPage(val pageIndex: Int) : MangaReaderUiEvent
    data object OnNextPage : MangaReaderUiEvent
    data object OnPreviousPage : MangaReaderUiEvent
    data class OnSetReadingMode(val mode: MangaReadingMode) : MangaReaderUiEvent
    data class OnSetFitMode(val fitMode: MangaPageFitMode) : MangaReaderUiEvent
    data class OnSetZoomScale(val scale: Float) : MangaReaderUiEvent
    data object OnResetZoom : MangaReaderUiEvent
    data class OnSetWebtoonGap(val gapDp: Int) : MangaReaderUiEvent
    data class OnSetBackdrop(val backdrop: MangaReaderBackdrop) : MangaReaderUiEvent
    data object OnToggleCornerIndicator : MangaReaderUiEvent
    data object OnToggleOverlayControls : MangaReaderUiEvent
    data class OnSetChapterDrawerOpen(val open: Boolean) : MangaReaderUiEvent
    data class OnSetShortcutsSheetOpen(val open: Boolean) : MangaReaderUiEvent
    data class OnRetryPage(val pageIndex: Int) : MangaReaderUiEvent
    data object OnReloadChapter : MangaReaderUiEvent
    data object OnRefreshChaptersAndReload : MangaReaderUiEvent
}

sealed interface MangaReaderUiEffect : UiEffect {
    data class ScrollToPage(val pageIndex: Int, val animated: Boolean = false) : MangaReaderUiEffect
    data class ShowMessage(val message: String, val isError: Boolean = false) : MangaReaderUiEffect
}
