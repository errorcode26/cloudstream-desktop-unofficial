package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.gestures.Orientation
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
import androidx.compose.foundation.lazy.grid.LazyGridState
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
import com.lagradost.cloudstream3.desktop.ui.components.CategoryRowWithHeader
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamCustomDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopLoadingIndicator
import com.lagradost.cloudstream3.desktop.ui.components.DesktopNavigationTransitions
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.components.FlagImage
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.SkeletonPosterGrid
import com.lagradost.cloudstream3.desktop.ui.components.SkeletonShelfRow
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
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

    val bookmarksGridState = rememberLazyGridState()
    val popularGridState = rememberLazyGridState()
    val latestGridState = rememberLazyGridState()
    val searchGridState = rememberLazyGridState()
    fun browseGridStateFor(mode: MangaBrowseMode): LazyGridState = when (mode) {
        MangaBrowseMode.POPULAR -> popularGridState
        MangaBrowseMode.LATEST -> latestGridState
        MangaBrowseMode.SEARCH -> searchGridState
        else -> bookmarksGridState
    }
    val activeBrowseGridState = browseGridStateFor(state.browseMode)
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
                    showMangaToast(effect.message, effect.isError)
                }
            }
        }
    }

    // Reset grid scroll position on mode or source change
    LaunchedEffect(state.browseMode, state.selectedSourceId) {
        when (state.browseMode) {
            MangaBrowseMode.DISCOVER -> discoverListState.scrollToItem(0)
            MangaBrowseMode.BOOKMARKS -> bookmarksGridState.scrollToItem(0)
            else -> activeBrowseGridState.scrollToItem(0)
        }
    }

    // Automatic infinite scroll pagination (no manual Load More button)
    val shouldLoadMore by remember(activeBrowseGridState) {
        derivedStateOf {
            val layoutInfo = activeBrowseGridState.layoutInfo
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
        val reducedMotion = DesktopNavigationTransitions.rememberReducedMotion()
        val mangaStage: MangaHomeStage = when {
            state.browseMode == MangaBrowseMode.BOOKMARKS -> MangaHomeStage.Bookmarks
            state.activeSources.isEmpty() -> MangaHomeStage.NoSources
            state.isLoading && state.mangas.isEmpty() -> MangaHomeStage.Loading
            state.errorMessage != null && state.mangas.isEmpty() && state.latestMangas.isEmpty() -> MangaHomeStage.Error
            state.browseMode == MangaBrowseMode.DISCOVER -> MangaHomeStage.Discover
            state.mangas.isEmpty() -> MangaHomeStage.EmptyBrowse
            else -> MangaHomeStage.BrowseGrid(state.browseMode)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(hazeSourceModifier),
        ) {
            AnimatedContent(
                targetState = mangaStage,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    DesktopNavigationTransitions.peerContentTransform(reducedMotion = reducedMotion)
                },
                label = "MangaHomeStageTransition",
            ) { stage ->
                FocusLayerBoundary(
                    active = (stage == mangaStage),
                    restoreFocus = false,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    when (stage) {
                        MangaHomeStage.Bookmarks -> {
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
                            state = bookmarksGridState,
                            contentPadding = PaddingValues(
                                start = dockPaddingStart,
                                end = dockPaddingEnd + 14.dp,
                                top = contentTopPadding,
                                bottom = bottomInset,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(spacingDp),
                            verticalArrangement = Arrangement.spacedBy(verticalSpacingDp),
                            modifier = Modifier
                                .fillMaxSize()
                                .desktopDragScroll(bookmarksGridState, Orientation.Vertical),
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
                            gridState = bookmarksGridState,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .padding(top = contentTopPadding, bottom = bottomInset),
                        )
                    }
                }

                MangaHomeStage.NoSources -> {
                    EmptyMangaState(
                        icon = Icons.AutoMirrored.Filled.MenuBook,
                        title = "No Mihon Sources Installed",
                        subtitle = "Install a Mihon extension or add a repository to discover and read manga on Desktop.",
                        actionLabel = "Open Mihon Extensions",
                        onAction = { onNavigate(Config.Extensions(initialTab = 4)) },
                        modifier = Modifier.padding(top = contentTopPadding, bottom = bottomInset),
                    )
                }

                MangaHomeStage.Loading -> {
                    if (state.browseMode == MangaBrowseMode.DISCOVER) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = contentTopPadding, bottom = bottomInset),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            repeat(2) {
                                SkeletonShelfRow(
                                    startPadding = dockPaddingStart,
                                    endPadding = dockPaddingEnd,
                                )
                            }
                        }
                    } else {
                        SkeletonPosterGrid(
                            itemCount = 18,
                            minItemSize = posterWidthDp.dp,
                            horizontalSpacing = spacingDp,
                            verticalSpacing = verticalSpacingDp,
                            contentPadding = PaddingValues(
                                start = dockPaddingStart,
                                end = dockPaddingEnd,
                                top = contentTopPadding,
                                bottom = bottomInset,
                            ),
                        )
                    }
                }

                MangaHomeStage.Error -> {
                    EmptyMangaState(
                        icon = Icons.AutoMirrored.Filled.MenuBook,
                        title = "Failed Loading Manga",
                        subtitle = state.errorMessage ?: "Unknown source error",
                        actionLabel = "Retry",
                        onAction = { viewModel.onEvent(MangaHomeUiEvent.OnRetry) },
                        modifier = Modifier.padding(top = contentTopPadding, bottom = bottomInset),
                    )
                }

                MangaHomeStage.Discover -> {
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
                            modifier = Modifier
                                .fillMaxSize()
                                .desktopDragScroll(discoverListState, Orientation.Vertical),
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

                MangaHomeStage.EmptyBrowse -> {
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

                is MangaHomeStage.BrowseGrid -> {
                    val activeSource = state.selectedSource
                    val sourceId = state.selectedSourceId ?: 0L
                    val sourceName = activeSource?.name ?: "Source"
                    val modeGridState = browseGridStateFor(stage.mode)

                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = posterWidthDp.dp),
                        state = modeGridState,
                        contentPadding = PaddingValues(
                            start = dockPaddingStart,
                            end = dockPaddingEnd + 14.dp,
                            top = contentTopPadding,
                            bottom = bottomInset,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(spacingDp),
                        verticalArrangement = Arrangement.spacedBy(verticalSpacingDp),
                        modifier = Modifier
                            .fillMaxSize()
                            .desktopDragScroll(modeGridState, Orientation.Vertical),
                    ) {
                        if (stage.mode == MangaBrowseMode.SEARCH) {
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
                                    DesktopLoadingIndicator(size = 26.dp, strokeWidth = 2.5.dp)
                                }
                            }
                        }
                    }
                    DesktopVerticalScrollbar(
                        gridState = modeGridState,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight()
                            .padding(top = contentTopPadding, bottom = bottomInset),
                    )
                }
            }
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

private sealed interface MangaHomeStage {
    data object Bookmarks : MangaHomeStage
    data object NoSources : MangaHomeStage
    data object Loading : MangaHomeStage
    data object Error : MangaHomeStage
    data object Discover : MangaHomeStage
    data object EmptyBrowse : MangaHomeStage
    data class BrowseGrid(val mode: MangaBrowseMode) : MangaHomeStage
}
