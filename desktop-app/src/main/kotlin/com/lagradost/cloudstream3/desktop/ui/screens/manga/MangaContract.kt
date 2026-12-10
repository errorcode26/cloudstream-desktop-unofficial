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
import kotlinx.serialization.Serializable
import kotlin.math.abs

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

@Serializable
enum class MangaRenderPreset(
    val label: String,
    val shortLabel: String,
) {
    ORIGINAL("Original", "Original"),
    CRISP_INK("Crisp Ink", "Crisp"),
    WEBTOON_HD("Webtoon HD", "Webtoon"),
    WARM_PAPER("Warm Paper", "Warm"),
    NIGHT_DIM("Night Dim", "Night"),
    DARK_INVERT("Dark Ink", "Dark"),
    EINK_CONTRAST("E-Ink", "E-Ink"),
    CUSTOM("Custom", "Custom"),
}

@Immutable
@Serializable
data class MangaDisplayFilterConfig(
    val preset: MangaRenderPreset = MangaRenderPreset.ORIGINAL,
    val sharpness: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 1.0f,
    val gamma: Float = 1.0f,
    val blackPoint: Float = 0.0f,
    val whitePoint: Float = 1.0f,
    val warmth: Float = 0.0f,
    val saturation: Float = 1.0f,
    val grayscale: Boolean = false,
    val invertLuminance: Boolean = false,
    val capWebtoonUpscale: Boolean = true,
) {
    val requiresPixelShader: Boolean
        get() = sharpness > EPS ||
            abs(brightness) > EPS ||
            abs(contrast - 1.0f) > EPS ||
            abs(gamma - 1.0f) > EPS ||
            blackPoint > EPS ||
            whitePoint < 1.0f - EPS ||
            warmth > EPS ||
            abs(saturation - 1.0f) > EPS ||
            grayscale ||
            invertLuminance

    fun coerced(): MangaDisplayFilterConfig {
        val safeBlack = blackPoint.coerceIn(0f, 0.25f)
        val safeWhite = whitePoint.coerceIn((safeBlack + 0.20f).coerceAtMost(0.95f), 1.0f)
        return copy(
            sharpness = sharpness.coerceIn(0f, 1.0f),
            brightness = brightness.coerceIn(-0.45f, 0.45f),
            contrast = contrast.coerceIn(0.6f, 1.8f),
            gamma = gamma.coerceIn(0.6f, 1.6f),
            blackPoint = safeBlack,
            whitePoint = safeWhite,
            warmth = warmth.coerceIn(0f, 1.0f),
            saturation = saturation.coerceIn(0f, 1.6f),
        )
    }

    fun withUserTweakedParams(): MangaDisplayFilterConfig {
        val normalized = coerced()
        val matched = MangaRenderPreset.entries
            .firstOrNull { it != MangaRenderPreset.CUSTOM && forPreset(it, capWebtoonUpscale).sameToneParamsAs(normalized) }
            ?: MangaRenderPreset.CUSTOM
        return normalized.copy(preset = matched)
    }

    private fun sameToneParamsAs(other: MangaDisplayFilterConfig): Boolean =
        abs(sharpness - other.sharpness) < EPS &&
            abs(brightness - other.brightness) < EPS &&
            abs(contrast - other.contrast) < EPS &&
            abs(gamma - other.gamma) < EPS &&
            abs(blackPoint - other.blackPoint) < EPS &&
            abs(whitePoint - other.whitePoint) < EPS &&
            abs(warmth - other.warmth) < EPS &&
            abs(saturation - other.saturation) < EPS &&
            grayscale == other.grayscale &&
            invertLuminance == other.invertLuminance

    companion object {
        private const val EPS = 0.005f

        fun forPreset(
            preset: MangaRenderPreset,
            capWebtoonUpscale: Boolean = true,
        ): MangaDisplayFilterConfig = when (preset) {
            MangaRenderPreset.ORIGINAL, MangaRenderPreset.CUSTOM -> MangaDisplayFilterConfig(
                preset = preset,
                capWebtoonUpscale = capWebtoonUpscale,
            )
            MangaRenderPreset.CRISP_INK -> MangaDisplayFilterConfig(
                preset = MangaRenderPreset.CRISP_INK,
                sharpness = 0.42f,
                contrast = 1.12f,
                gamma = 0.96f,
                blackPoint = 0.04f,
                whitePoint = 0.94f,
                capWebtoonUpscale = capWebtoonUpscale,
            )
            MangaRenderPreset.WEBTOON_HD -> MangaDisplayFilterConfig(
                preset = MangaRenderPreset.WEBTOON_HD,
                sharpness = 0.56f,
                contrast = 1.08f,
                gamma = 0.97f,
                blackPoint = 0.02f,
                whitePoint = 0.97f,
                saturation = 1.08f,
                capWebtoonUpscale = capWebtoonUpscale,
            )
            MangaRenderPreset.WARM_PAPER -> MangaDisplayFilterConfig(
                preset = MangaRenderPreset.WARM_PAPER,
                sharpness = 0.18f,
                brightness = -0.02f,
                contrast = 0.96f,
                warmth = 0.38f,
                saturation = 0.92f,
                capWebtoonUpscale = capWebtoonUpscale,
            )
            MangaRenderPreset.NIGHT_DIM -> MangaDisplayFilterConfig(
                preset = MangaRenderPreset.NIGHT_DIM,
                sharpness = 0.22f,
                brightness = -0.14f,
                contrast = 0.98f,
                gamma = 1.08f,
                whitePoint = 0.90f,
                warmth = 0.25f,
                saturation = 0.90f,
                capWebtoonUpscale = capWebtoonUpscale,
            )
            MangaRenderPreset.DARK_INVERT -> MangaDisplayFilterConfig(
                preset = MangaRenderPreset.DARK_INVERT,
                sharpness = 0.30f,
                contrast = 1.08f,
                blackPoint = 0.03f,
                whitePoint = 0.96f,
                invertLuminance = true,
                capWebtoonUpscale = capWebtoonUpscale,
            )
            MangaRenderPreset.EINK_CONTRAST -> MangaDisplayFilterConfig(
                preset = MangaRenderPreset.EINK_CONTRAST,
                sharpness = 0.60f,
                contrast = 1.24f,
                gamma = 0.92f,
                blackPoint = 0.08f,
                whitePoint = 0.90f,
                grayscale = true,
                capWebtoonUpscale = capWebtoonUpscale,
            )
        }
    }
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
    val displayFilter: MangaDisplayFilterConfig = MangaDisplayFilterConfig(),
    val showOverlayControls: Boolean = true,
    val showCornerIndicator: Boolean = true,
    val showChapterDrawer: Boolean = false,
    val showDisplaySheet: Boolean = false,
    val showShortcutsSheet: Boolean = false,
    val chapterDrawerSortDescending: Boolean = true,
    val chapterDrawerFilterQuery: String = "",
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

    val filteredDrawerChapters: List<MihonChapterDto>
        get() {
            val base = if (chapterDrawerSortDescending) chaptersAscending.asReversed() else chaptersAscending
            val q = chapterDrawerFilterQuery.trim()
            return if (q.isEmpty()) base else base.filter { it.name.contains(q, ignoreCase = true) }
        }
}

sealed interface MangaReaderUiEvent : UiEvent {
    data class OnOpenChapter(val chapter: MihonChapterDto, val initialPageIndex: Int? = null) : MangaReaderUiEvent
    data object OnPreviousChapter : MangaReaderUiEvent
    data object OnNextChapter : MangaReaderUiEvent
    data class OnWebtoonViewportChanged(
        val chapterUrl: String,
        val focusedPageIndex: Int,
        val visiblePageIndices: List<Int>,
    ) : MangaReaderUiEvent
    data class OnJumpToPage(val pageIndex: Int) : MangaReaderUiEvent
    data object OnNextPage : MangaReaderUiEvent
    data object OnPreviousPage : MangaReaderUiEvent
    data class OnSetReadingMode(val mode: MangaReadingMode) : MangaReaderUiEvent
    data class OnSetFitMode(val fitMode: MangaPageFitMode) : MangaReaderUiEvent
    data class OnSetZoomScale(val scale: Float) : MangaReaderUiEvent
    data object OnResetZoom : MangaReaderUiEvent
    data class OnSetWebtoonGap(val gapDp: Int) : MangaReaderUiEvent
    data class OnSetBackdrop(val backdrop: MangaReaderBackdrop) : MangaReaderUiEvent
    data class OnSelectRenderPreset(val preset: MangaRenderPreset) : MangaReaderUiEvent
    data class OnSetDisplayFilter(val config: MangaDisplayFilterConfig) : MangaReaderUiEvent
    data object OnResetDisplayFilter : MangaReaderUiEvent
    data object OnToggleCornerIndicator : MangaReaderUiEvent
    data object OnToggleOverlayControls : MangaReaderUiEvent
    data class OnSetChapterDrawerOpen(val open: Boolean) : MangaReaderUiEvent
    data object OnToggleChapterDrawerSort : MangaReaderUiEvent
    data class OnChapterDrawerFilterChange(val query: String) : MangaReaderUiEvent
    data class OnSetDisplaySheetOpen(val open: Boolean) : MangaReaderUiEvent
    data class OnSetShortcutsSheetOpen(val open: Boolean) : MangaReaderUiEvent
    data class OnRetryPage(val pageIndex: Int) : MangaReaderUiEvent
    data object OnReloadChapter : MangaReaderUiEvent
    data object OnRefreshChaptersAndReload : MangaReaderUiEvent
}

sealed interface MangaReaderUiEffect : UiEffect {
    data class ScrollToPage(val pageIndex: Int, val animated: Boolean = false) : MangaReaderUiEffect
    data class ShowMessage(val message: String, val isError: Boolean = false) : MangaReaderUiEffect
}
