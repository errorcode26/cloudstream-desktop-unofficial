package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.lagradost.cloudstream3.desktop.downloader.MangaChapterDownloadStatus
import com.lagradost.cloudstream3.desktop.downloader.MangaDownloadManager
import com.lagradost.cloudstream3.desktop.ui.DesktopDimens
import com.lagradost.cloudstream3.desktop.ui.LocalHazeState
import com.lagradost.cloudstream3.desktop.ui.LocalSafeArea
import com.lagradost.cloudstream3.desktop.ui.components.AppDropdownMenu
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.ui.components.CategoryRowWithHeader
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamCustomDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.FlagImage
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.ToastType
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.components.desktopTextInputFocus
import com.lagradost.cloudstream3.desktop.ui.components.getTextShadow
import com.lagradost.cloudstream3.desktop.ui.components.handleEscapeKey
import com.lagradost.cloudstream3.desktop.ui.components.posterDepthEffect
import com.lagradost.cloudstream3.desktop.ui.components.posterHoverEffect
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes
import com.lagradost.cloudstream3.desktop.ui.theme.PosterTextAlignment
import com.lagradost.cloudstream3.desktop.ui.theme.PosterTitlePosition
import com.lagradost.mihon.ipc.MihonMangaDto
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource

private data class ContinueReadingMangaItem(
    val compositeKey: String,
    val sourceId: Long,
    val sourceName: String,
    val manga: MihonMangaDto,
    val progress: MangaReadingProgress,
)

@Composable
fun MangaHomeScreen(
    viewModel: MangaHomeViewModel,
    onNavigate: (Config) -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val theme = LocalDesktopTheme.current
    val safeArea = LocalSafeArea.current
    val layoutDirection = LocalLayoutDirection.current
    val hazeState = LocalHazeState.current
    val focusManager = LocalFocusManager.current

    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
    val homeSpacingDp by AppearanceConfig.homeSpacingDp.collectAsState()
    val homeVerticalSpacingDp by AppearanceConfig.homeVerticalSpacingDp.collectAsState()

    val gridState = rememberLazyGridState()
    val discoverListState = rememberLazyListState()
    var showClearContinueConfirm by remember { mutableStateOf(false) }

    val downloadTasks by MangaDownloadManager.tasks.collectAsState()
    val offlineChaptersByMangaKey by remember(downloadTasks) {
        derivedStateOf {
            downloadTasks
                .asSequence()
                .filter { it.status == MangaChapterDownloadStatus.COMPLETED }
                .groupingBy { MangaLibraryStore.compositeKey(it.sourceId, it.manga.url) }
                .eachCount()
        }
    }
    val activeFilterCount by remember(state.filters, state.defaultFilters) {
        derivedStateOf { countActiveMangaFilters(state.filters, state.defaultFilters) }
    }
    val activeFilterSummary by remember(state.filters, state.defaultFilters) {
        derivedStateOf { summarizeActiveMangaFilters(state.filters, state.defaultFilters, maxItems = 6) }
    }

    val dockPaddingStart = safeArea.calculateStartPadding(layoutDirection) + 20.dp
    val dockPaddingEnd = safeArea.calculateEndPadding(layoutDirection) + 20.dp
    val headerTopPadding = safeArea.calculateTopPadding().coerceAtLeast(52.dp)
    val bottomInset = safeArea.calculateBottomPadding().coerceAtLeast(16.dp) + 24.dp
    val spacingDp = homeSpacingDp.dp
    val verticalSpacingDp = if (homeVerticalSpacingDp > 0) homeVerticalSpacingDp.dp else 16.dp

    LaunchedEffect(viewModel) {
        viewModel.onEvent(MangaHomeUiEvent.OnRefreshSources)
        viewModel.effectFlow.collect { effect ->
            when (effect) {
                is MangaHomeUiEffect.ShowMessage -> {
                    if (effect.isError) {
                        AppToastManager.showToast(effect.message, ToastType.ERROR)
                    } else {
                        AppToastManager.showInfo(effect.message)
                    }
                }
            }
        }
    }

    // Reset grid scroll position on mode or source change
    LaunchedEffect(state.browseMode, state.selectedSourceId) {
        if (state.browseMode != MangaBrowseMode.DISCOVER) {
            gridState.scrollToItem(0)
        } else {
            discoverListState.scrollToItem(0)
        }
    }

    // Automatic infinite scroll pagination (no manual Load More button)
    val shouldLoadMore by remember {
        derivedStateOf {
            val layoutInfo = gridState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisibleIndex >= totalItems - 8
        }
    }

    LaunchedEffect(shouldLoadMore, state.isLoading, state.isLoadingMore, state.hasNextPage, state.browseMode) {
        if (shouldLoadMore &&
            !state.isLoading &&
            !state.isLoadingMore &&
            state.hasNextPage &&
            (state.browseMode == MangaBrowseMode.POPULAR ||
                state.browseMode == MangaBrowseMode.LATEST ||
                state.browseMode == MangaBrowseMode.SEARCH)
        ) {
            viewModel.onEvent(MangaHomeUiEvent.OnLoadNextPage)
        }
    }

    val continueReadingItems = remember(
        state.progressMap,
        state.bookmarks,
        state.mangas,
        state.latestMangas,
        state.selectedSource,
        state.activeSources,
    ) {
        if (state.progressMap.isEmpty()) {
            emptyList()
        } else {
            val sourceNamesById = state.activeSources.associate { it.id to it.name }
            val knownMangaByKey = LinkedHashMap<String, Triple<Long, String, MihonMangaDto>>()
            state.bookmarks.forEach { b ->
                knownMangaByKey[b.compositeKey] = Triple(b.sourceId, b.sourceName, b.manga)
            }
            val activeSource = state.selectedSource
            if (activeSource != null) {
                (state.mangas + state.latestMangas).forEach { m ->
                    val key = MangaLibraryStore.compositeKey(activeSource.id, m.url)
                    knownMangaByKey.putIfAbsent(key, Triple(activeSource.id, activeSource.name, m))
                }
            }
            state.progressMap.entries.mapNotNull { (key, progress) ->
                val resolved = knownMangaByKey[key]
                when {
                    resolved != null -> ContinueReadingMangaItem(
                        compositeKey = key,
                        sourceId = resolved.first,
                        sourceName = resolved.second,
                        manga = resolved.third,
                        progress = progress,
                    )
                    progress.mangaTitle.isNotBlank() -> ContinueReadingMangaItem(
                        compositeKey = key,
                        sourceId = progress.sourceId,
                        sourceName = progress.sourceName.ifBlank { sourceNamesById[progress.sourceId] ?: "Source" },
                        manga = MihonMangaDto(
                            url = progress.mangaUrl,
                            title = progress.mangaTitle,
                            thumbnailUrl = progress.thumbnailUrl,
                            sourceId = progress.sourceId,
                        ),
                        progress = progress,
                    )
                    else -> null
                }
            }.sortedByDescending { it.progress.updatedAt }
        }
    }

    val hazeSourceModifier = if (hazeState != null) Modifier.hazeSource(state = hazeState) else Modifier
    val canExitSearch = state.browseMode == MangaBrowseMode.SEARCH

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .handleEscapeKey(enabled = canExitSearch) {
                focusManager.clearFocus()
                viewModel.onEvent(MangaHomeUiEvent.OnSearchQueryChanged(""))
                viewModel.onEvent(MangaHomeUiEvent.OnSelectMode(MangaBrowseMode.DISCOVER))
            },
    ) {
        val availableHeaderWidth = maxWidth - dockPaddingStart - dockPaddingEnd
        val isCompactHeader = availableHeaderWidth < 1020.dp
        val contentTopPadding = headerTopPadding + if (isCompactHeader) 108.dp else 68.dp

        // Scrollable Full-Bleed Content Layer (sampled as Haze source for floating bar)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(hazeSourceModifier),
        ) {
            when {
                state.browseMode == MangaBrowseMode.BOOKMARKS -> {
                    val trimmedBookmarkQuery = state.searchQuery.trim()
                    val filteredBookmarks = remember(state.bookmarks, trimmedBookmarkQuery) {
                        if (trimmedBookmarkQuery.isBlank()) {
                            state.bookmarks
                        } else {
                            state.bookmarks.filter { bm ->
                                bm.manga.title.contains(trimmedBookmarkQuery, ignoreCase = true) ||
                                    bm.sourceName.contains(trimmedBookmarkQuery, ignoreCase = true)
                            }
                        }
                    }

                    if (state.bookmarks.isEmpty()) {
                        EmptyMangaState(
                            icon = Icons.Default.Bookmark,
                            title = "No Manga Bookmarks Yet",
                            subtitle = "Open any manga title and select Bookmark to save it in this profile.",
                            actionLabel = if (state.activeSources.isNotEmpty()) "Browse Discover" else null,
                            onAction = { viewModel.onEvent(MangaHomeUiEvent.OnSelectMode(MangaBrowseMode.DISCOVER)) },
                            modifier = Modifier.padding(top = contentTopPadding, bottom = bottomInset),
                        )
                    } else if (filteredBookmarks.isEmpty()) {
                        val activeSource = state.selectedSource
                        EmptyMangaState(
                            icon = Icons.Default.Search,
                            title = "No Bookmarks Match \"$trimmedBookmarkQuery\"",
                            subtitle = "No saved manga matched that filter in this profile.",
                            actionLabel = if (activeSource != null) "Search \"$trimmedBookmarkQuery\" on ${activeSource.name}" else "Clear Filter",
                            onAction = {
                                if (activeSource != null) {
                                    focusManager.clearFocus()
                                    viewModel.onEvent(MangaHomeUiEvent.OnSubmitSearch)
                                } else {
                                    viewModel.onEvent(MangaHomeUiEvent.OnSearchQueryChanged(""))
                                }
                            },
                            secondaryActionLabel = if (activeSource != null) "Clear Filter" else null,
                            onSecondaryAction = if (activeSource != null) {
                                { viewModel.onEvent(MangaHomeUiEvent.OnSearchQueryChanged("")) }
                            } else {
                                null
                            },
                            modifier = Modifier.padding(top = contentTopPadding, bottom = bottomInset),
                        )
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = posterWidthDp.dp),
                            state = gridState,
                            contentPadding = PaddingValues(
                                start = dockPaddingStart,
                                end = dockPaddingEnd + 14.dp,
                                top = contentTopPadding,
                                bottom = bottomInset,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(spacingDp),
                            verticalArrangement = Arrangement.spacedBy(verticalSpacingDp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (trimmedBookmarkQuery.isNotBlank()) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "bookmarks_filter_banner") {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = theme.SurfaceCard.copy(alpha = 0.72f),
                                        border = BorderStroke(1.dp, theme.Divider.copy(alpha = 0.55f)),
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = "Showing ${filteredBookmarks.size} of ${state.bookmarks.size} bookmarks matching \"$trimmedBookmarkQuery\"",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = theme.TextPrimary,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                state.selectedSource?.let { src ->
                                                    DesktopOutlinedButton(
                                                        onClick = {
                                                            focusManager.clearFocus()
                                                            viewModel.onEvent(MangaHomeUiEvent.OnSubmitSearch)
                                                        },
                                                        modifier = Modifier.height(30.dp),
                                                    ) {
                                                        Text("Search ${src.name}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                                    }
                                                }
                                                DesktopTextButton(
                                                    onClick = { viewModel.onEvent(MangaHomeUiEvent.OnSearchQueryChanged("")) },
                                                ) {
                                                    Text("Clear", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            items(filteredBookmarks, key = { it.compositeKey }) { bookmark ->
                                val progress = state.progressMap[bookmark.compositeKey]
                                val offlineCount = offlineChaptersByMangaKey[bookmark.compositeKey] ?: 0
                                MangaPosterCard(
                                    title = bookmark.manga.title,
                                    thumbnailUrl = bookmark.manga.thumbnailUrl,
                                    sourceId = bookmark.sourceId,
                                    badge = bookmark.sourceName,
                                    subtitle = progress?.chapterName,
                                    progressFraction = progressFraction(progress),
                                    offlineChapterCount = offlineCount,
                                    onClick = {
                                        onNavigate(
                                            Config.MangaDetails(
                                                sourceId = bookmark.sourceId,
                                                sourceName = bookmark.sourceName,
                                                manga = bookmark.manga,
                                            ),
                                        )
                                    },
                                )
                            }
                        }
                        DesktopVerticalScrollbar(
                            gridState = gridState,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .padding(top = contentTopPadding, bottom = bottomInset),
                        )
                    }
                }

                state.activeSources.isEmpty() -> {
                    EmptyMangaState(
                        icon = Icons.AutoMirrored.Filled.MenuBook,
                        title = "No Mihon Sources Installed",
                        subtitle = "Install a Mihon extension or add a repository to discover and read manga on Desktop.",
                        actionLabel = "Open Mihon Extensions",
                        onAction = { onNavigate(Config.Extensions(initialTab = 4)) },
                        modifier = Modifier.padding(top = contentTopPadding, bottom = bottomInset),
                    )
                }

                state.isLoading && state.mangas.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = contentTopPadding, bottom = bottomInset),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp),
                                strokeWidth = 3.dp,
                            )
                            Text(
                                text = "Loading from ${state.selectedSource?.name ?: "source"}...",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = theme.TextMuted,
                            )
                        }
                    }
                }

                state.errorMessage != null && state.mangas.isEmpty() && state.latestMangas.isEmpty() -> {
                    EmptyMangaState(
                        icon = Icons.AutoMirrored.Filled.MenuBook,
                        title = "Failed Loading Manga",
                        subtitle = state.errorMessage ?: "Unknown source error",
                        actionLabel = "Retry",
                        onAction = { viewModel.onEvent(MangaHomeUiEvent.OnRetry) },
                        modifier = Modifier.padding(top = contentTopPadding, bottom = bottomInset),
                    )
                }

                state.browseMode == MangaBrowseMode.DISCOVER -> {
                    val activeSource = state.selectedSource
                    val sourceId = state.selectedSourceId ?: 0L
                    val sourceName = activeSource?.name ?: "Source"

                    if (state.mangas.isEmpty() && state.latestMangas.isEmpty() && state.bookmarks.isEmpty()) {
                        EmptyMangaState(
                            icon = Icons.AutoMirrored.Filled.MenuBook,
                            title = "Nothing Found on $sourceName",
                            subtitle = "Try refreshing the source or switching to another Mihon source.",
                            actionLabel = "Retry",
                            onAction = { viewModel.onEvent(MangaHomeUiEvent.OnRetry) },
                            modifier = Modifier.padding(top = contentTopPadding, bottom = bottomInset),
                        )
                    } else {
                        LazyColumn(
                            state = discoverListState,
                            contentPadding = PaddingValues(top = contentTopPadding, bottom = bottomInset),
                            verticalArrangement = Arrangement.spacedBy(verticalSpacingDp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (continueReadingItems.isNotEmpty()) {
                                item(key = "shelf_continue_reading") {
                                    CategoryRowWithHeader(
                                        title = "Continue Reading",
                                        itemCount = continueReadingItems.size,
                                        trailingHeaderExtra = {
                                            DesktopTextButton(
                                                onClick = { showClearContinueConfirm = true },
                                            ) {
                                                Text(
                                                    text = "Clear All",
                                                    fontSize = 12.sp,
                                                    color = theme.TextMuted,
                                                )
                                            }
                                        },
                                        headerPadding = PaddingValues(
                                            start = dockPaddingStart,
                                            end = dockPaddingEnd,
                                            top = 4.dp,
                                            bottom = 6.dp,
                                        ),
                                        rowContentPadding = PaddingValues(
                                            start = dockPaddingStart,
                                            end = dockPaddingEnd,
                                            top = 6.dp,
                                            bottom = 12.dp,
                                        ),
                                        itemSpacing = spacingDp,
                                    ) {
                                        items(continueReadingItems, key = { "cr_${it.compositeKey}" }) { entry ->
                                            MangaPosterCard(
                                                title = entry.manga.title,
                                                thumbnailUrl = entry.manga.thumbnailUrl,
                                                sourceId = entry.sourceId,
                                                badge = entry.progress.chapterName,
                                                subtitle = entry.sourceName,
                                                progressFraction = progressFraction(entry.progress),
                                                offlineChapterCount = offlineChaptersByMangaKey[entry.compositeKey] ?: 0,
                                                onRemove = {
                                                    viewModel.onEvent(MangaHomeUiEvent.OnRemoveContinueReading(entry.compositeKey))
                                                },
                                                onClick = {
                                                    onNavigate(
                                                        Config.MangaDetails(
                                                            sourceId = entry.sourceId,
                                                            sourceName = entry.sourceName,
                                                            manga = entry.manga,
                                                        ),
                                                    )
                                                },
                                                modifier = Modifier.width(posterWidthDp.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            if (state.mangas.isNotEmpty()) {
                                item(key = "shelf_popular") {
                                    CategoryRowWithHeader(
                                        title = "Popular on $sourceName",
                                        itemCount = state.mangas.size,
                                        onViewAll = { viewModel.onEvent(MangaHomeUiEvent.OnSelectMode(MangaBrowseMode.POPULAR)) },
                                        headerPadding = PaddingValues(
                                            start = dockPaddingStart,
                                            end = dockPaddingEnd,
                                            top = 4.dp,
                                            bottom = 6.dp,
                                        ),
                                        rowContentPadding = PaddingValues(
                                            start = dockPaddingStart,
                                            end = dockPaddingEnd,
                                            top = 6.dp,
                                            bottom = 12.dp,
                                        ),
                                        itemSpacing = spacingDp,
                                    ) {
                                        itemsIndexed(state.mangas, key = { idx, m -> "pop_${idx}_${m.url}" }) { _, manga ->
                                            val key = MangaLibraryStore.compositeKey(sourceId, manga.url)
                                            val progress = state.progressMap[key]
                                            MangaPosterCard(
                                                title = manga.title,
                                                thumbnailUrl = manga.thumbnailUrl,
                                                sourceId = sourceId,
                                                badge = null,
                                                subtitle = progress?.chapterName,
                                                progressFraction = progressFraction(progress),
                                                offlineChapterCount = offlineChaptersByMangaKey[key] ?: 0,
                                                onClick = {
                                                    onNavigate(
                                                        Config.MangaDetails(
                                                            sourceId = sourceId,
                                                            sourceName = sourceName,
                                                            manga = manga,
                                                        ),
                                                    )
                                                },
                                                modifier = Modifier.width(posterWidthDp.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            if (activeSource?.supportsLatest == true && (state.latestMangas.isNotEmpty() || state.isLoadingLatest)) {
                                item(key = "shelf_latest") {
                                    if (state.latestMangas.isEmpty() && state.isLoadingLatest) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = dockPaddingStart, vertical = 12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                            Text("Loading latest updates...", fontSize = 12.sp, color = theme.TextMuted)
                                        }
                                    } else {
                                        CategoryRowWithHeader(
                                            title = "Latest Updates",
                                            itemCount = state.latestMangas.size,
                                            onViewAll = { viewModel.onEvent(MangaHomeUiEvent.OnSelectMode(MangaBrowseMode.LATEST)) },
                                            headerPadding = PaddingValues(
                                                start = dockPaddingStart,
                                                end = dockPaddingEnd,
                                                top = 4.dp,
                                                bottom = 6.dp,
                                            ),
                                            rowContentPadding = PaddingValues(
                                                start = dockPaddingStart,
                                                end = dockPaddingEnd,
                                                top = 6.dp,
                                                bottom = 12.dp,
                                            ),
                                            itemSpacing = spacingDp,
                                        ) {
                                            itemsIndexed(state.latestMangas, key = { idx, m -> "lat_${idx}_${m.url}" }) { _, manga ->
                                                val key = MangaLibraryStore.compositeKey(sourceId, manga.url)
                                                val progress = state.progressMap[key]
                                                MangaPosterCard(
                                                    title = manga.title,
                                                    thumbnailUrl = manga.thumbnailUrl,
                                                    sourceId = sourceId,
                                                    badge = null,
                                                    subtitle = progress?.chapterName,
                                                    progressFraction = progressFraction(progress),
                                                    offlineChapterCount = offlineChaptersByMangaKey[key] ?: 0,
                                                    onClick = {
                                                        onNavigate(
                                                            Config.MangaDetails(
                                                                sourceId = sourceId,
                                                                sourceName = sourceName,
                                                                manga = manga,
                                                            ),
                                                        )
                                                    },
                                                    modifier = Modifier.width(posterWidthDp.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (state.bookmarks.isNotEmpty()) {
                                item(key = "shelf_bookmarks") {
                                    CategoryRowWithHeader(
                                        title = "Bookmarks",
                                        itemCount = state.bookmarks.size,
                                        onViewAll = { viewModel.onEvent(MangaHomeUiEvent.OnSelectMode(MangaBrowseMode.BOOKMARKS)) },
                                        headerPadding = PaddingValues(
                                            start = dockPaddingStart,
                                            end = dockPaddingEnd,
                                            top = 4.dp,
                                            bottom = 6.dp,
                                        ),
                                        rowContentPadding = PaddingValues(
                                            start = dockPaddingStart,
                                            end = dockPaddingEnd,
                                            top = 6.dp,
                                            bottom = 12.dp,
                                        ),
                                        itemSpacing = spacingDp,
                                    ) {
                                        items(state.bookmarks, key = { "bm_${it.compositeKey}" }) { bookmark ->
                                            val progress = state.progressMap[bookmark.compositeKey]
                                            MangaPosterCard(
                                                title = bookmark.manga.title,
                                                thumbnailUrl = bookmark.manga.thumbnailUrl,
                                                sourceId = bookmark.sourceId,
                                                badge = bookmark.sourceName,
                                                subtitle = progress?.chapterName,
                                                progressFraction = progressFraction(progress),
                                                offlineChapterCount = offlineChaptersByMangaKey[bookmark.compositeKey] ?: 0,
                                                onClick = {
                                                    onNavigate(
                                                        Config.MangaDetails(
                                                            sourceId = bookmark.sourceId,
                                                            sourceName = bookmark.sourceName,
                                                            manga = bookmark.manga,
                                                        ),
                                                    )
                                                },
                                                modifier = Modifier.width(posterWidthDp.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        DesktopVerticalScrollbar(
                            listState = discoverListState,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .padding(top = contentTopPadding, bottom = bottomInset),
                        )
                    }
                }

                state.mangas.isEmpty() -> {
                    val hasSourceFilters = state.selectedSource?.hasFilters == true
                    val emptySubtitle = when {
                        state.browseMode == MangaBrowseMode.SEARCH && activeFilterSummary.isNotEmpty() -> {
                            val prefix = if (state.searchQuery.isNotBlank()) "\"${state.searchQuery.trim()}\" with " else ""
                            "No titles matched $prefix${activeFilterSummary.joinToString(", ")}."
                        }
                        state.browseMode == MangaBrowseMode.SEARCH -> {
                            "Try another query, adjust source filters, or return to Discover."
                        }
                        else -> "No titles were returned by ${state.selectedSource?.name ?: "this source"}."
                    }
                    EmptyMangaState(
                        icon = Icons.Default.Search,
                        title = if (activeFilterCount > 0) "No Matching Manga Found" else "No Results Found",
                        subtitle = emptySubtitle,
                        actionLabel = when {
                            state.browseMode == MangaBrowseMode.SEARCH && hasSourceFilters -> "Edit Filters"
                            state.browseMode == MangaBrowseMode.SEARCH -> "Back to Discover"
                            else -> "Reload"
                        },
                        onAction = {
                            when {
                                state.browseMode == MangaBrowseMode.SEARCH && hasSourceFilters -> {
                                    viewModel.onEvent(MangaHomeUiEvent.OnOpenFilters)
                                }
                                state.browseMode == MangaBrowseMode.SEARCH -> {
                                    viewModel.onEvent(MangaHomeUiEvent.OnSearchQueryChanged(""))
                                    viewModel.onEvent(MangaHomeUiEvent.OnSelectMode(MangaBrowseMode.DISCOVER))
                                }
                                else -> viewModel.onEvent(MangaHomeUiEvent.OnRetry)
                            }
                        },
                        secondaryActionLabel = when {
                            state.browseMode == MangaBrowseMode.SEARCH && activeFilterCount > 0 -> "Reset Filters"
                            state.browseMode == MangaBrowseMode.SEARCH && hasSourceFilters -> "Back to Discover"
                            else -> null
                        },
                        onSecondaryAction = when {
                            state.browseMode == MangaBrowseMode.SEARCH && activeFilterCount > 0 -> {
                                { viewModel.onEvent(MangaHomeUiEvent.OnResetFilters) }
                            }
                            state.browseMode == MangaBrowseMode.SEARCH && hasSourceFilters -> {
                                {
                                    viewModel.onEvent(MangaHomeUiEvent.OnSearchQueryChanged(""))
                                    viewModel.onEvent(MangaHomeUiEvent.OnSelectMode(MangaBrowseMode.DISCOVER))
                                }
                            }
                            else -> null
                        },
                        modifier = Modifier.padding(top = contentTopPadding, bottom = bottomInset),
                    )
                }

                else -> {
                    val activeSource = state.selectedSource
                    val sourceId = state.selectedSourceId ?: 0L
                    val sourceName = activeSource?.name ?: "Source"

                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = posterWidthDp.dp),
                        state = gridState,
                        contentPadding = PaddingValues(
                            start = dockPaddingStart,
                            end = dockPaddingEnd + 14.dp,
                            top = contentTopPadding,
                            bottom = bottomInset,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(spacingDp),
                        verticalArrangement = Arrangement.spacedBy(verticalSpacingDp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        if (state.browseMode == MangaBrowseMode.SEARCH) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "search_header_row") {
                                SearchResultsSummaryBanner(
                                    sourceName = sourceName,
                                    searchQuery = state.searchQuery,
                                    resultCount = state.mangas.size,
                                    hasNextPage = state.hasNextPage,
                                    hasSourceFilters = activeSource?.hasFilters == true,
                                    activeFilterCount = activeFilterCount,
                                    activeFilterSummary = activeFilterSummary,
                                    onBackToDiscover = {
                                        viewModel.onEvent(MangaHomeUiEvent.OnSearchQueryChanged(""))
                                        viewModel.onEvent(MangaHomeUiEvent.OnSelectMode(MangaBrowseMode.DISCOVER))
                                    },
                                    onEditFilters = { viewModel.onEvent(MangaHomeUiEvent.OnOpenFilters) },
                                    onResetFilters = { viewModel.onEvent(MangaHomeUiEvent.OnResetFilters) },
                                )
                            }
                        }

                        items(count = state.mangas.size, key = { idx -> "grid_${sourceId}_${idx}_${state.mangas[idx].url}" }) { idx ->
                            val manga = state.mangas[idx]
                            val key = MangaLibraryStore.compositeKey(sourceId, manga.url)
                            val progress = state.progressMap[key]
                            MangaPosterCard(
                                title = manga.title,
                                thumbnailUrl = manga.thumbnailUrl,
                                sourceId = sourceId,
                                badge = null,
                                subtitle = progress?.chapterName,
                                progressFraction = progressFraction(progress),
                                offlineChapterCount = offlineChaptersByMangaKey[key] ?: 0,
                                onClick = {
                                    onNavigate(
                                        Config.MangaDetails(
                                            sourceId = sourceId,
                                            sourceName = sourceName,
                                            manga = manga,
                                        ),
                                    )
                                },
                            )
                        }

                        if (state.isLoadingMore) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "infinite_scroll_spinner") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(26.dp),
                                        strokeWidth = 2.5.dp,
                                    )
                                }
                            }
                        }
                    }
                    DesktopVerticalScrollbar(
                        gridState = gridState,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight()
                            .padding(top = contentTopPadding, bottom = bottomInset),
                    )
                }
            }
        }

        // Top Floating Haze Glass Controls Overlay (ExploreScreen aesthetic without Hero banner)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .zIndex(10f),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(headerTopPadding + 60.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.22f),
                            0.55f to Color.Black.copy(alpha = 0.06f),
                            1.0f to Color.Transparent,
                        ),
                    ),
            )

            MangaFloatingHeaderControls(
                state = state,
                activeFilterCount = activeFilterCount,
                isCompactHeader = isCompactHeader,
                dockPaddingStart = dockPaddingStart,
                dockPaddingEnd = dockPaddingEnd,
                topPadding = headerTopPadding,
                onSelectSource = { viewModel.onEvent(MangaHomeUiEvent.OnSelectSource(it)) },
                onSelectMode = { viewModel.onEvent(MangaHomeUiEvent.OnSelectMode(it)) },
                onSearchQueryChanged = { viewModel.onEvent(MangaHomeUiEvent.OnSearchQueryChanged(it)) },
                onSubmitSearch = {
                    focusManager.clearFocus()
                    viewModel.onEvent(MangaHomeUiEvent.OnSubmitSearch)
                },
                onOpenFilters = { viewModel.onEvent(MangaHomeUiEvent.OnOpenFilters) },
                onRefresh = { viewModel.onEvent(MangaHomeUiEvent.OnRetry) },
                onOpenExtensions = { onNavigate(Config.Extensions(initialTab = 4)) },
            )
        }
    }

    // Clear Continue Reading Confirmation Dialog
    CloudstreamAlertDialog(
        show = showClearContinueConfirm,
        onDismissRequest = { showClearContinueConfirm = false },
        title = { Text("Clear Continue Reading?") },
        text = { Text("Remove all titles from your Continue Reading shelf? Your bookmarks remain saved.") },
        confirmButton = {
            DesktopTextButton(
                onClick = {
                    showClearContinueConfirm = false
                    viewModel.onEvent(MangaHomeUiEvent.OnClearContinueReading)
                },
            ) {
                Text("Clear All", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            DesktopTextButton(onClick = { showClearContinueConfirm = false }) {
                Text("Cancel")
            }
        },
    )

    // Source Filter Dialog
    CloudstreamCustomDialog(
        show = state.showFilterDialog,
        onDismissRequest = { viewModel.onEvent(MangaHomeUiEvent.OnCloseFilters) },
        modifier = Modifier.fillMaxWidth(0.85f).fillMaxHeight(0.85f),
    ) {
        MangaFilterDialogContent(
            sourceName = state.selectedSource?.name ?: "Source Filters",
            initialFilters = state.filters,
            defaultFilters = state.defaultFilters,
            onReset = { viewModel.onEvent(MangaHomeUiEvent.OnResetFilters) },
            onApply = { updated -> viewModel.onEvent(MangaHomeUiEvent.OnApplyFilters(updated)) },
            onClose = { viewModel.onEvent(MangaHomeUiEvent.OnCloseFilters) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchResultsSummaryBanner(
    sourceName: String,
    searchQuery: String,
    resultCount: Int,
    hasNextPage: Boolean,
    hasSourceFilters: Boolean,
    activeFilterCount: Int,
    activeFilterSummary: List<String>,
    onBackToDiscover: () -> Unit,
    onEditFilters: () -> Unit,
    onResetFilters: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val compactShape = LocalDesktopButtonShapes.current.compact

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = theme.SurfaceCard.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, theme.Divider.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        onClick = onBackToDiscover,
                        shape = compactShape,
                        color = theme.SurfaceElevated.copy(alpha = 0.8f),
                        border = BorderStroke(1.dp, theme.Divider.copy(alpha = 0.5f)),
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp))
                            Text("Discover", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    Text(
                        text = if (searchQuery.isBlank()) {
                            "$sourceName  ›  Filtered Catalog"
                        } else {
                            "$sourceName  ›  \"${searchQuery.trim()}\""
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = theme.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )

                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = theme.SurfaceElevated.copy(alpha = 0.65f),
                    ) {
                        Text(
                            text = "$resultCount${if (hasNextPage) "+" else ""} titles",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = theme.TextMuted,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }

                if (hasSourceFilters) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (activeFilterCount > 0) {
                            DesktopTextButton(onClick = onResetFilters) {
                                Text("Reset Filters", fontSize = 11.sp, color = theme.TextMuted)
                            }
                        }
                        DesktopOutlinedButton(
                            onClick = onEditFilters,
                            modifier = Modifier.height(30.dp),
                        ) {
                            Icon(Icons.Default.FilterList, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (activeFilterCount > 0) "Filters ($activeFilterCount)" else "Edit Filters",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            if (activeFilterSummary.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    activeFilterSummary.forEach { summary ->
                        val isExcluded = summary.startsWith("-") || summary.startsWith("Exclude:")
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (isExcluded) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (isExcluded) {
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
                                } else {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)
                                },
                            ),
                        ) {
                            Text(
                                text = summary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (isExcluded) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MangaFloatingHeaderControls(
    state: MangaHomeUiState,
    activeFilterCount: Int,
    isCompactHeader: Boolean,
    dockPaddingStart: Dp,
    dockPaddingEnd: Dp,
    topPadding: Dp,
    onSelectSource: (Long) -> Unit,
    onSelectMode: (MangaBrowseMode) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onOpenFilters: () -> Unit,
    onRefresh: () -> Unit,
    onOpenExtensions: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val hazeState = LocalHazeState.current
    val isAmoled = theme.isAmoled
    val isLightMode = theme.isLightMode
    val performanceModeEnabled by AppearanceConfig.performanceModeEnabled.collectAsState()
    val switcherShapes = LocalDesktopButtonShapes.current

    var showSourceMenu by remember { mutableStateOf(false) }

    val hazeModifier = if (hazeState != null && !isAmoled && !performanceModeEnabled) {
        Modifier
            .hazeEffect(
                state = hazeState,
                style = HazeStyle(
                    backgroundColor = if (isLightMode) Color(0xFFF0F0F4).copy(alpha = 0.50f) else Color(0xFF14141A).copy(alpha = 0.35f),
                    tint = HazeTint(if (isLightMode) Color.White.copy(alpha = 0.35f) else Color(0xFF0F0F14).copy(alpha = 0.40f)),
                    blurRadius = 24.dp,
                    noiseFactor = 0.05f,
                ),
            )
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = if (isLightMode) 0.15f else 0.06f),
                        Color.White.copy(alpha = if (isLightMode) 0.05f else 0.02f),
                    ),
                ),
            )
    } else {
        Modifier.background(
            if (isAmoled) {
                Color(0xFF0A0A0C).copy(alpha = 0.94f)
            } else if (isLightMode) {
                Color(0xFFF2F2F7).copy(alpha = 0.92f)
            } else {
                Color(0xFF16161C).copy(alpha = 0.90f)
            },
        )
    }

    val headerHeight = if (isCompactHeader) 92.dp else 50.dp
    val barShape = RoundedCornerShape(if (isCompactHeader) 20.dp else 25.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = dockPaddingStart, end = dockPaddingEnd, top = topPadding),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(headerHeight)
                .shadow(elevation = if (isAmoled) 0.dp else 16.dp, shape = barShape, clip = false)
                .clip(barShape)
                .then(hazeModifier)
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = if (isLightMode) 0.5f else 0.18f),
                            Color.White.copy(alpha = if (isLightMode) 0.2f else 0.04f),
                        ),
                    ),
                    shape = barShape,
                )
                .padding(horizontal = 14.dp, vertical = if (isCompactHeader) 8.dp else 0.dp),
            contentAlignment = Alignment.Center,
        ) {
            val sourceAndModeCluster: @Composable (Modifier) -> Unit = { clusterModifier ->
                Row(
                    modifier = clusterModifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.MenuBook,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Manga",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = theme.TextPrimary,
                            fontSize = 15.sp,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(18.dp)
                            .background(if (isLightMode) theme.Divider else Color.White.copy(alpha = 0.15f)),
                    )

                    // Source Picker Pill
                    Box {
                        val activeSource = state.selectedSource
                        val srcInteraction = remember { MutableInteractionSource() }
                        val isSrcHovered by srcInteraction.collectIsHoveredAsState()
                        val srcShape = switcherShapes.compact
                        Surface(
                            onClick = { if (state.activeSources.isNotEmpty()) showSourceMenu = true },
                            enabled = state.activeSources.isNotEmpty(),
                            interactionSource = srcInteraction,
                            shape = srcShape,
                            color = if (isSrcHovered) {
                                if (isLightMode) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.12f)
                            } else {
                                if (isLightMode) theme.SurfaceElevated.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.07f)
                            },
                            border = BorderStroke(
                                0.5.dp,
                                if (isLightMode) theme.Divider.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.14f),
                            ),
                            modifier = Modifier
                                .height(32.dp)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .desktopInteractiveFocus(interactionSource = srcInteraction, shape = srcShape),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (activeSource != null && activeSource.lang.isNotBlank()) {
                                    FlagImage(activeSource.lang, modifier = Modifier.size(14.dp))
                                }
                                Text(
                                    text = activeSource?.name ?: "No Sources",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = theme.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 150.dp),
                                )
                                Icon(
                                    imageVector = Icons.Default.ArrowDropDown,
                                    contentDescription = null,
                                    tint = theme.TextMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        AppDropdownMenu(expanded = showSourceMenu, onDismissRequest = { showSourceMenu = false }) {
                            state.activeSources.forEach { source ->
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            if (source.lang.isNotBlank()) {
                                                FlagImage(source.lang, modifier = Modifier.size(14.dp))
                                            }
                                            Text(
                                                "${source.name} (${source.lang.uppercase()})",
                                                fontSize = 12.sp,
                                                fontWeight = if (source.id == state.selectedSourceId) FontWeight.Bold else FontWeight.Normal,
                                            )
                                        }
                                    },
                                    onClick = {
                                        onSelectSource(source.id)
                                        showSourceMenu = false
                                    },
                                )
                            }
                        }
                    }

                    // Mode Segmented Switcher (Discover | Popular | Latest | Bookmarks)
                    Surface(
                        modifier = Modifier
                            .clip(switcherShapes.medium)
                            .border(
                                0.5.dp,
                                if (isLightMode) theme.Divider.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.12f),
                                switcherShapes.medium,
                            ),
                        color = if (isLightMode) theme.SurfaceElevated.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.05f),
                        shape = switcherShapes.medium,
                    ) {
                        Row(
                            modifier = Modifier.padding(2.5.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val pillModes = buildList {
                                add(MangaBrowseMode.DISCOVER)
                                add(MangaBrowseMode.POPULAR)
                                if (state.selectedSource?.supportsLatest == true) {
                                    add(MangaBrowseMode.LATEST)
                                }
                                add(MangaBrowseMode.BOOKMARKS)
                            }
                            pillModes.forEach { mode ->
                                val isSelected = state.browseMode == mode
                                val tabInteraction = remember { MutableInteractionSource() }
                                val isTabHovered by tabInteraction.collectIsHoveredAsState()
                                val isTabFocused by tabInteraction.collectIsKeyboardFocusedAsState()
                                val isHighlighted = isTabHovered || isTabFocused
                                val enabled = mode == MangaBrowseMode.BOOKMARKS || state.selectedSource != null

                                Box(
                                    modifier = Modifier
                                        .height(30.dp)
                                        .clip(switcherShapes.compact)
                                        .background(
                                            when {
                                                isSelected -> MaterialTheme.colorScheme.primary
                                                isHighlighted && enabled -> if (isLightMode) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.08f)
                                                else -> Color.Transparent
                                            },
                                        )
                                        .hoverable(tabInteraction)
                                        .desktopInteractiveFocus(interactionSource = tabInteraction, shape = switcherShapes.compact)
                                        .clickable(
                                            enabled = enabled,
                                            interactionSource = tabInteraction,
                                            indication = null,
                                        ) { onSelectMode(mode) }
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val label = if (mode == MangaBrowseMode.BOOKMARKS) {
                                        "Bookmarks (${state.bookmarks.size})"
                                    } else {
                                        mode.label
                                    }
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                        color = when {
                                            isSelected -> MaterialTheme.colorScheme.onPrimary
                                            !enabled -> theme.TextMuted.copy(alpha = 0.4f)
                                            isHighlighted -> theme.TextPrimary
                                            else -> theme.TextMuted
                                        },
                                        letterSpacing = 0.2.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val searchBoxCluster: @Composable (Modifier) -> Unit = { searchModifier ->
                if (state.activeSources.isNotEmpty() || state.browseMode == MangaBrowseMode.BOOKMARKS) {
                    val isBookmarkSearch = state.browseMode == MangaBrowseMode.BOOKMARKS
                    val searchActive = state.browseMode == MangaBrowseMode.SEARCH || (isBookmarkSearch && state.searchQuery.isNotBlank())
                    val placeholderText = if (isBookmarkSearch) {
                        "Filter bookmarks..."
                    } else {
                        "Search ${state.selectedSource?.name ?: "manga"}..."
                    }
                    Surface(
                        shape = switcherShapes.medium,
                        color = if (isLightMode) theme.SurfaceElevated.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(
                            1.dp,
                            when {
                                searchActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                                isLightMode -> theme.Divider.copy(alpha = 0.55f)
                                else -> Color.White.copy(alpha = 0.16f)
                            },
                        ),
                        modifier = searchModifier.height(34.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(start = 10.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = if (searchActive) MaterialTheme.colorScheme.primary else theme.TextMuted,
                                modifier = Modifier
                                    .size(15.dp)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable {
                                        if (!isBookmarkSearch || state.selectedSource != null) {
                                            onSubmitSearch()
                                        }
                                    },
                            )
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (state.searchQuery.isEmpty()) {
                                    Text(
                                        text = placeholderText,
                                        fontSize = 12.sp,
                                        color = theme.TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BasicTextField(
                                    value = state.searchQuery,
                                    onValueChange = onSearchQueryChanged,
                                    singleLine = true,
                                    textStyle = TextStyle(color = theme.TextPrimary, fontSize = 12.5.sp),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { onSubmitSearch() }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .desktopTextInputFocus(
                                            shape = RoundedCornerShape(6.dp),
                                            showRing = false,
                                        )
                                        .onPreviewKeyEvent { keyEvent ->
                                            if (keyEvent.type == KeyEventType.KeyDown &&
                                                (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)
                                            ) {
                                                onSubmitSearch()
                                                true
                                            } else {
                                                false
                                            }
                                        },
                                )
                            }
                            if (state.searchQuery.isNotEmpty() || state.browseMode == MangaBrowseMode.SEARCH) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = "Clear search",
                                    tint = theme.TextMuted,
                                    modifier = Modifier
                                        .size(15.dp)
                                        .clip(CircleShape)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable {
                                            onSearchQueryChanged("")
                                            if (state.browseMode == MangaBrowseMode.SEARCH) {
                                                onSelectMode(MangaBrowseMode.DISCOVER)
                                            }
                                        },
                                )
                            }
                            if (state.searchQuery.isNotBlank() && state.selectedSource != null) {
                                Surface(
                                    onClick = onSubmitSearch,
                                    shape = switcherShapes.compact,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.height(22.dp).pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                            contentDescription = "Submit Search",
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(12.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (isCompactHeader) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        sourceAndModeCluster(Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (state.activeSources.isNotEmpty()) {
                                HeaderIconCapsuleButton(
                                    icon = Icons.Default.Refresh,
                                    label = null,
                                    contentDescription = "Reload",
                                    onClick = onRefresh,
                                )
                            }
                            HeaderIconCapsuleButton(
                                icon = Icons.Default.Extension,
                                label = "Sources",
                                contentDescription = "Mihon Extensions",
                                onClick = onOpenExtensions,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        searchBoxCluster(Modifier.weight(1f))
                        if (state.selectedSource?.hasFilters == true) {
                            HeaderIconCapsuleButton(
                                icon = Icons.Default.FilterList,
                                label = if (activeFilterCount > 0) "Filters ($activeFilterCount)" else "Filters",
                                contentDescription = "Source Filters",
                                isActive = activeFilterCount > 0,
                                onClick = onOpenFilters,
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    sourceAndModeCluster(Modifier.weight(1f, fill = false))

                    Spacer(Modifier.width(12.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        searchBoxCluster(Modifier.width(265.dp))

                        if (state.selectedSource?.hasFilters == true) {
                            HeaderIconCapsuleButton(
                                icon = Icons.Default.FilterList,
                                label = if (activeFilterCount > 0) "Filters ($activeFilterCount)" else "Filters",
                                contentDescription = "Source Filters",
                                isActive = activeFilterCount > 0,
                                onClick = onOpenFilters,
                            )
                        }

                        if (state.activeSources.isNotEmpty()) {
                            HeaderIconCapsuleButton(
                                icon = Icons.Default.Refresh,
                                label = null,
                                contentDescription = "Reload",
                                onClick = onRefresh,
                            )
                        }

                        HeaderIconCapsuleButton(
                            icon = Icons.Default.Extension,
                            label = "Sources",
                            contentDescription = "Mihon Extensions",
                            onClick = onOpenExtensions,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderIconCapsuleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String?,
    contentDescription: String,
    isActive: Boolean = false,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val isLightMode = theme.isLightMode
    val shape = LocalDesktopButtonShapes.current.compact
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = shape,
        color = when {
            isActive -> MaterialTheme.colorScheme.primary.copy(alpha = if (isHovered) 0.24f else 0.16f)
            isHovered -> if (isLightMode) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.13f)
            else -> if (isLightMode) theme.SurfaceElevated.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.07f)
        },
        border = BorderStroke(
            0.5.dp,
            when {
                isActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                isLightMode -> theme.Divider.copy(alpha = 0.5f)
                else -> Color.White.copy(alpha = 0.14f)
            },
        ),
        modifier = Modifier
            .height(34.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .desktopInteractiveFocus(interactionSource = interaction, shape = shape),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (label != null) 10.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (isActive) MaterialTheme.colorScheme.primary else theme.TextPrimary,
                modifier = Modifier.size(15.dp),
            )
            if (label != null) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isActive) MaterialTheme.colorScheme.primary else theme.TextPrimary,
                )
            }
        }
    }
}

private fun progressFraction(progress: MangaReadingProgress?): Float? {
    if (progress == null || progress.totalPages <= 0) return null
    return ((progress.pageIndex + 1).toFloat() / progress.totalPages.toFloat()).coerceIn(0f, 1f)
}

@Composable
private fun MangaPosterCard(
    title: String,
    thumbnailUrl: String?,
    sourceId: Long,
    badge: String?,
    subtitle: String? = null,
    progressFraction: Float? = null,
    offlineChapterCount: Int = 0,
    onRemove: (() -> Unit)? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    val roundingDp by AppearanceConfig.posterRoundingDp.collectAsState()
    val posterTitlePosition by AppearanceConfig.posterTitlePosition.collectAsState()
    val posterTextAlignment by AppearanceConfig.posterTextAlignment.collectAsState()
    val posterTitleMaxLines by AppearanceConfig.posterTitleMaxLines.collectAsState()
    val posterHoverGlowEnabled by AppearanceConfig.posterHoverGlowEnabled.collectAsState()
    val posterDepthEffectEnabled by AppearanceConfig.posterDepthEffectEnabled.collectAsState()

    val shape = remember(roundingDp) { RoundedCornerShape(roundingDp.dp) }
    val primary = MaterialTheme.colorScheme.primary
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val isActiveVisual = isHovered || isFocused

    Column(modifier = modifier.fillMaxWidth()) {
        Box {
            if (isActiveVisual && posterHoverGlowEnabled) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .blur(32.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                        .background(primary.copy(alpha = 0.65f), shape),
                )
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .posterHoverEffect(shape, isFocused = isFocused)
                    .clip(shape)
                    .desktopInteractiveFocus(interactionSource = interactionSource, shape = shape)
                    .hoverable(interactionSource)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
                shape = shape,
                color = theme.SurfaceCard,
                tonalElevation = 2.dp,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(DesktopDimens.PosterAspectRatio)
                        .posterDepthEffect(shape, enabled = posterDepthEffectEnabled),
                ) {
                    MangaCoverImage(
                        sourceId = sourceId,
                        url = thumbnailUrl,
                        contentDescription = title,
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Subtle hover dark scrim
                    androidx.compose.animation.AnimatedVisibility(
                        visible = isActiveVisual,
                        enter = fadeIn(tween(200)),
                        exit = fadeOut(tween(200)),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.45f)),
                        )
                    }

                    // Frosted circular reader badge on hover (matches ExplorePosterCard 56dp circle)
                    androidx.compose.animation.AnimatedVisibility(
                        visible = isActiveVisual,
                        enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.8f, animationSpec = tween(200)),
                        exit = fadeOut(tween(200)) + scaleOut(targetScale = 0.8f, animationSpec = tween(200)),
                        modifier = Modifier.align(Alignment.Center),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.15f))
                                .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.MenuBook,
                                contentDescription = "Read",
                                tint = Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }

                    if (!badge.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(7.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.68f))
                                .border(0.5.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = badge,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (offlineChapterCount > 0 && !(onRemove != null && isActiveVisual)) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(7.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF0F291E).copy(alpha = 0.86f))
                                .border(0.5.dp, Color(0xFF4ADE80).copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.DownloadDone,
                                contentDescription = "$offlineChapterCount chapters offline",
                                tint = Color(0xFF4ADE80),
                                modifier = Modifier.size(10.dp),
                            )
                            Text(
                                text = "$offlineChapterCount",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                            )
                        }
                    }

                    if (onRemove != null) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = isActiveVisual,
                            enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.85f, animationSpec = tween(150)),
                            exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.85f, animationSpec = tween(150)),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(7.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.72f))
                                    .border(0.5.dp, Color.White.copy(alpha = 0.30f), CircleShape)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { onRemove() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove from Continue Reading",
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }

                    // Inside title overlay if AppearanceConfig uses INSIDE mode
                    androidx.compose.animation.AnimatedVisibility(
                        visible = isActiveVisual && posterTitlePosition == PosterTitlePosition.INSIDE,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        colorStops = arrayOf(
                                            0f to Color.Transparent,
                                            0.35f to Color.Black.copy(alpha = 0.7f),
                                            1f to Color.Black.copy(alpha = 0.92f),
                                        ),
                                    ),
                                )
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = title,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                lineHeight = 16.sp,
                            )
                        }
                    }

                    // Reading progress bar (ExplorePosterCard style)
                    if (progressFraction != null && progressFraction > 0f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(3.5.dp)
                                .background(Color.Black.copy(alpha = 0.6f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(progressFraction)
                                    .fillMaxHeight()
                                    .background(primary),
                            )
                        }
                    }
                }
            }
        }

        if (posterTitlePosition == PosterTitlePosition.BELOW) {
            Spacer(modifier = Modifier.height(5.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalAlignment = if (posterTextAlignment == PosterTextAlignment.LEFT) Alignment.Start else Alignment.CenterHorizontally,
            ) {
                Text(
                    text = title,
                    maxLines = posterTitleMaxLines,
                    minLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (posterTextAlignment == PosterTextAlignment.LEFT) TextAlign.Start else TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.labelLarge.copy(shadow = getTextShadow()),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    lineHeight = 15.sp,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = if (posterTextAlignment == PosterTextAlignment.LEFT) TextAlign.Start else TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = theme.TextMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyMangaState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String?,
    onAction: () -> Unit,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Card(
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(24.dp),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
        ) {
            Column(
                modifier = Modifier.padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(52.dp),
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                if (actionLabel != null || (secondaryActionLabel != null && onSecondaryAction != null)) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (actionLabel != null) {
                            DesktopButton(onClick = onAction, modifier = Modifier.height(40.dp)) {
                                Text(actionLabel, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (secondaryActionLabel != null && onSecondaryAction != null) {
                            DesktopOutlinedButton(onClick = onSecondaryAction, modifier = Modifier.height(40.dp)) {
                                Text(secondaryActionLabel, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}
