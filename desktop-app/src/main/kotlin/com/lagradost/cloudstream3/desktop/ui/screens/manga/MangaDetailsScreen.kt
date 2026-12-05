package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed as listItemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.DesktopDimens
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopDrilldownScaffold
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.ToastType
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.mihon.ipc.MihonChapterDto
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val markdownLinkRegex = Regex("\\[([^\\]]+)]\\([^)]+\\)")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MangaDetailsScreen(
    viewModel: MangaDetailsViewModel,
    onBack: () -> Unit,
    onNavigate: (Config) -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val theme = LocalDesktopTheme.current
    val uiCardOpacity by AppearanceConfig.uiCardOpacity.collectAsState()
    val posterRoundingDp by AppearanceConfig.posterRoundingDp.collectAsState()
    val chapterListState = rememberLazyListState()
    val chapterGridState = rememberLazyGridState()
    val infoScrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.effectFlow.collect { effect ->
            when (effect) {
                is MangaDetailsUiEffect.ShowMessage -> {
                    if (effect.isError) {
                        AppToastManager.showToast(effect.message, ToastType.ERROR)
                    } else {
                        AppToastManager.showInfo(effect.message)
                    }
                }
            }
        }
    }

    val continueChapter: Pair<MihonChapterDto, Int>? = remember(state.chapters, state.readingProgress) {
        val progress = state.readingProgress
        val matched = if (progress != null) {
            state.chapters.firstOrNull { it.url == progress.chapterUrl }?.let { it to progress.pageIndex }
        } else {
            null
        }
        matched ?: run {
            val asc = MangaDetailsViewModel.orderChaptersForDisplay(state.chapters, descending = false)
            asc.firstOrNull()?.let { it to 0 }
        }
    }

    val filteredChapters = remember(state.chapters, state.chapterFilterQuery) {
        val q = state.chapterFilterQuery.trim()
        if (q.isBlank()) {
            state.chapters
        } else {
            state.chapters.filter { ch ->
                ch.name.contains(q, ignoreCase = true) ||
                    (cleanScanlator(ch.scanlator)?.contains(q, ignoreCase = true) == true)
            }
        }
    }

    val openReader: (MihonChapterDto) -> Unit = { chapter ->
        val isCurrentProgress = state.readingProgress?.chapterUrl == chapter.url
        val initialPage = if (isCurrentProgress) state.readingProgress?.pageIndex ?: 0 else 0
        onNavigate(
            Config.MangaReader(
                sourceId = state.sourceId,
                sourceName = state.sourceName,
                manga = state.manga,
                chapter = chapter,
                chapters = state.chapters,
                initialPageIndex = initialPage,
            ),
        )
    }

    DesktopDrilldownScaffold(
        onBack = onBack,
        backgroundOverlay = {
            if (!state.manga.thumbnailUrl.isNullOrBlank()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    MangaCoverImage(
                        sourceId = state.sourceId,
                        url = state.manga.thumbnailUrl,
                        contentDescription = "",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(0.20f)
                            .blur(28.dp),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Transparent,
                                        theme.Background.copy(alpha = 0.78f),
                                    ),
                                ),
                            ),
                    )
                }
            }
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // Left Metadata & Action Panel
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = theme.SurfaceCard.copy(alpha = uiCardOpacity.coerceAtLeast(0.74f)),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                modifier = Modifier.width(376.dp).fillMaxHeight(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(infoScrollState)
                            .padding(start = 18.dp, top = 18.dp, bottom = 18.dp, end = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(posterRoundingDp.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                                shadowElevation = 4.dp,
                            ) {
                                MangaCoverImage(
                                    sourceId = state.sourceId,
                                    url = state.manga.thumbnailUrl,
                                    contentDescription = state.manga.title,
                                    modifier = Modifier
                                        .width(124.dp)
                                        .aspectRatio(DesktopDimens.PosterAspectRatio),
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Text(
                                    text = state.manga.title,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 23.sp,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)),
                                    ) {
                                        Text(
                                            text = state.sourceName,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }

                                    StatusBadge(status = state.manga.status)
                                }

                                state.manga.author?.takeIf { it.isNotBlank() }?.let { author ->
                                    Text(
                                        text = "Author: $author",
                                        fontSize = 11.sp,
                                        color = theme.TextMuted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                state.manga.artist?.takeIf { it.isNotBlank() && it != state.manga.author }?.let { artist ->
                                    Text(
                                        text = "Artist: $artist",
                                        fontSize = 11.sp,
                                        color = theme.TextMuted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        // Resume Progress Callout
                        state.readingProgress?.let { progress ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = theme.SurfaceElevated.copy(alpha = 0.65f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = progress.chapterName,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = theme.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (progress.totalPages > 0) {
                                            Text(
                                                text = "Page ${progress.pageIndex + 1} / ${progress.totalPages}",
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                    }
                                    if (progress.totalPages > 0) {
                                        val fraction = ((progress.pageIndex + 1).toFloat() / progress.totalPages.toFloat()).coerceIn(0f, 1f)
                                        LinearProgressIndicator(
                                            progress = { fraction },
                                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                                        )
                                    }
                                }
                            }
                        }

                        // Grouped Action Zone (AGENTS.md §9.5)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            DesktopButton(
                                onClick = {
                                    val target = continueChapter ?: return@DesktopButton
                                    onNavigate(
                                        Config.MangaReader(
                                            sourceId = state.sourceId,
                                            sourceName = state.sourceName,
                                            manga = state.manga,
                                            chapter = target.first,
                                            chapters = state.chapters,
                                            initialPageIndex = target.second,
                                        ),
                                    )
                                },
                                enabled = continueChapter != null,
                                modifier = Modifier.fillMaxWidth().height(40.dp),
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                val label = if (state.readingProgress != null && continueChapter != null) {
                                    "Continue ${continueChapter.first.name}"
                                } else {
                                    "Start Reading"
                                }
                                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DesktopOutlinedButton(
                                    onClick = { viewModel.onEvent(MangaDetailsUiEvent.OnToggleBookmark) },
                                    modifier = Modifier.weight(1f).height(40.dp),
                                ) {
                                    Icon(
                                        if (state.isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (state.isBookmarked) "Bookmarked" else "Bookmark", fontSize = 12.sp)
                                }
                                DesktopOutlinedButton(
                                    onClick = { viewModel.onEvent(MangaDetailsUiEvent.OnRefresh) },
                                    modifier = Modifier.weight(1f).height(40.dp),
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Refresh", fontSize = 12.sp)
                                }
                            }
                        }

                        val genres = remember(state.manga.genre) {
                            state.manga.genre
                                ?.split(",")
                                ?.map { it.trim() }
                                ?.filter { it.isNotBlank() }
                                .orEmpty()
                        }
                        if (genres.isNotEmpty()) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                genres.forEach { tag ->
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = theme.SurfaceElevated.copy(alpha = 0.80f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)),
                                    ) {
                                        Text(
                                            text = tag,
                                            fontSize = 11.sp,
                                            color = theme.TextPrimary,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }

                        val cleanDescription = remember(state.manga.description) {
                            formatMangaDescription(state.manga.description)
                        }
                        if (cleanDescription.isNotBlank()) {
                            Text(
                                text = cleanDescription,
                                fontSize = 12.sp,
                                color = theme.TextMuted,
                                lineHeight = 18.sp,
                            )
                        }
                    }

                    DesktopVerticalScrollbar(
                        scrollState = infoScrollState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 8.dp, horizontal = 3.dp),
                    )
                }
            }

            // Right Chapter Browser Panel
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = theme.SurfaceCard.copy(alpha = uiCardOpacity.coerceAtLeast(0.72f)),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) {
                Column(modifier = Modifier.fillMaxSize().padding(18.dp)) {
                    // Header + Controls Row
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val countText = if (state.chapterFilterQuery.isNotBlank()) {
                                "Chapters (${filteredChapters.size} / ${state.chapters.size})"
                            } else {
                                "Chapters (${state.chapters.size})"
                            }
                            Text(
                                text = countText,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                            )

                            val lastReadIndex = remember(filteredChapters, state.readingProgress) {
                                val targetUrl = state.readingProgress?.chapterUrl ?: return@remember -1
                                filteredChapters.indexOfFirst { it.url == targetUrl }
                            }
                            if (lastReadIndex >= 0) {
                                DesktopTextButton(
                                    onClick = {
                                        coroutineScope.launch {
                                            when (state.chapterViewMode) {
                                                MangaChapterViewMode.LIST -> chapterListState.animateScrollToItem(lastReadIndex)
                                                MangaChapterViewMode.CARDS, MangaChapterViewMode.COMPACT ->
                                                    chapterGridState.animateScrollToItem(lastReadIndex)
                                            }
                                        }
                                    },
                                ) {
                                    Text("Jump to Current", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ChapterViewModeToggle(
                                activeMode = state.chapterViewMode,
                                onSelectMode = { viewModel.onEvent(MangaDetailsUiEvent.OnSetChapterViewMode(it)) },
                            )

                            DesktopOutlinedButton(
                                onClick = { viewModel.onEvent(MangaDetailsUiEvent.OnToggleSortOrder) },
                                modifier = Modifier.height(36.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp),
                            ) {
                                Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.sortDescending) "Newest First" else "Oldest First", fontSize = 12.sp)
                            }
                        }
                    }

                    // Filter Box (only shown when chapters are loaded)
                    if (state.chapters.size > 6) {
                        OutlinedTextField(
                            value = state.chapterFilterQuery,
                            onValueChange = { viewModel.onEvent(MangaDetailsUiEvent.OnChapterFilterChanged(it)) },
                            placeholder = { Text("Filter chapters by title or number...", fontSize = 12.sp) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(17.dp)) },
                            trailingIcon = {
                                if (state.chapterFilterQuery.isNotEmpty()) {
                                    IconButton(
                                        onClick = { viewModel.onEvent(MangaDetailsUiEvent.OnChapterFilterChanged("")) },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(Icons.Default.Clear, contentDescription = "Clear filter", modifier = Modifier.size(15.dp))
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        )
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            state.isLoadingChapters && state.chapters.isEmpty() -> {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                            }
                            state.errorMessage != null && state.chapters.isEmpty() -> {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(state.errorMessage ?: "Failed loading chapters", color = theme.TextMuted)
                                        DesktopButton(onClick = { viewModel.onEvent(MangaDetailsUiEvent.OnRefresh) }) {
                                            Text("Retry")
                                        }
                                    }
                                }
                            }
                            state.chapters.isEmpty() -> {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(40.dp), tint = theme.TextMuted)
                                        Text("No chapters found on source.", color = theme.TextMuted)
                                    }
                                }
                            }
                            filteredChapters.isEmpty() -> {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("No chapters match \"${state.chapterFilterQuery}\"", color = theme.TextMuted, fontSize = 13.sp)
                                        DesktopOutlinedButton(onClick = { viewModel.onEvent(MangaDetailsUiEvent.OnChapterFilterChanged("")) }) {
                                            Text("Clear Filter", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                            state.chapterViewMode == MangaChapterViewMode.LIST -> {
                                LazyColumn(
                                    state = chapterListState,
                                    contentPadding = PaddingValues(end = 14.dp, bottom = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    listItemsIndexed(filteredChapters, key = { idx, ch -> "${ch.url}_$idx" }) { _, chapter ->
                                        val isCurrent = state.readingProgress?.chapterUrl == chapter.url
                                        MangaChapterListRow(
                                            chapter = chapter,
                                            readingProgress = if (isCurrent) state.readingProgress else null,
                                            onClick = { openReader(chapter) },
                                        )
                                    }
                                }
                                DesktopVerticalScrollbar(
                                    listState = chapterListState,
                                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                )
                            }
                            state.chapterViewMode == MangaChapterViewMode.CARDS -> {
                                LazyVerticalGrid(
                                    columns = GridCells.Adaptive(minSize = 240.dp),
                                    state = chapterGridState,
                                    contentPadding = PaddingValues(end = 14.dp, bottom = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    gridItemsIndexed(filteredChapters, key = { idx, ch -> "${ch.url}_$idx" }) { _, chapter ->
                                        val isCurrent = state.readingProgress?.chapterUrl == chapter.url
                                        MangaChapterGridCard(
                                            chapter = chapter,
                                            readingProgress = if (isCurrent) state.readingProgress else null,
                                            onClick = { openReader(chapter) },
                                        )
                                    }
                                }
                                DesktopVerticalScrollbar(
                                    gridState = chapterGridState,
                                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                )
                            }
                            else -> {
                                LazyVerticalGrid(
                                    columns = GridCells.Adaptive(minSize = 126.dp),
                                    state = chapterGridState,
                                    contentPadding = PaddingValues(end = 14.dp, bottom = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    gridItemsIndexed(filteredChapters, key = { idx, ch -> "${ch.url}_$idx" }) { _, chapter ->
                                        val isCurrent = state.readingProgress?.chapterUrl == chapter.url
                                        MangaChapterCompactTile(
                                            chapter = chapter,
                                            isHighlighted = isCurrent,
                                            onClick = { openReader(chapter) },
                                        )
                                    }
                                }
                                DesktopVerticalScrollbar(
                                    gridState = chapterGridState,
                                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(status: Int) {
    val theme = LocalDesktopTheme.current
    val (label, dotColor) = when (status) {
        1 -> "Ongoing" to Color(0xFF22C55E)
        2 -> "Completed" to Color(0xFF38BDF8)
        3 -> "Licensed" to Color(0xFFA855F7)
        4 -> "Publishing Finished" to Color(0xFF38BDF8)
        5 -> "Cancelled" to Color(0xFFEF4444)
        6 -> "On Hiatus" to Color(0xFFF59E0B)
        else -> "Unknown" to theme.TextMuted
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = theme.SurfaceElevated.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun ChapterViewModeToggle(
    activeMode: MangaChapterViewMode,
    onSelectMode: (MangaChapterViewMode) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = theme.SurfaceElevated.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
        modifier = Modifier.height(36.dp),
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewModeChip(
                icon = Icons.Default.GridView,
                label = "Cards",
                selected = activeMode == MangaChapterViewMode.CARDS,
                onClick = { onSelectMode(MangaChapterViewMode.CARDS) },
            )
            ViewModeChip(
                icon = Icons.Default.Apps,
                label = "Compact",
                selected = activeMode == MangaChapterViewMode.COMPACT,
                onClick = { onSelectMode(MangaChapterViewMode.COMPACT) },
            )
            ViewModeChip(
                icon = Icons.AutoMirrored.Filled.ViewList,
                label = "List",
                selected = activeMode == MangaChapterViewMode.LIST,
                onClick = { onSelectMode(MangaChapterViewMode.LIST) },
            )
        }
    }
}

@Composable
private fun ViewModeChip(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.20f) else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) else null,
        modifier = Modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(7.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.primary else theme.TextMuted,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary else theme.TextMuted,
            )
        }
    }
}

@Composable
private fun MangaChapterGridCard(
    chapter: MihonChapterDto,
    readingProgress: MangaReadingProgress?,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = RoundedCornerShape(12.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isHighlighted = readingProgress != null
    val metaLine = buildChapterMetaLine(chapter)

    Surface(
        shape = shape,
        color = when {
            isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
            isHovered -> theme.SurfaceElevated.copy(alpha = 0.88f)
            else -> theme.SurfaceElevated.copy(alpha = 0.56f)
        },
        border = BorderStroke(
            1.dp,
            when {
                isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                isHovered -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.16f)
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .hoverable(interactionSource)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = shape)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = chapter.name,
                    fontSize = 13.sp,
                    fontWeight = if (isHighlighted) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (isHighlighted) MaterialTheme.colorScheme.primary else theme.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 6.dp),
                )
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Read chapter",
                    tint = if (isHighlighted || isHovered) MaterialTheme.colorScheme.primary else theme.TextMuted,
                    modifier = Modifier.size(16.dp),
                )
            }

            if (metaLine.isNotBlank()) {
                Text(
                    text = metaLine,
                    fontSize = 11.sp,
                    color = theme.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = if (isHighlighted) "Resume reading" else "Ready to read",
                    fontSize = 11.sp,
                    color = theme.TextMuted.copy(alpha = 0.72f),
                    maxLines = 1,
                )
            }

            if (readingProgress != null && readingProgress.totalPages > 0) {
                val fraction = ((readingProgress.pageIndex + 1).toFloat() / readingProgress.totalPages.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                )
            }
        }
    }
}

@Composable
private fun MangaChapterCompactTile(
    chapter: MihonChapterDto,
    isHighlighted: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = RoundedCornerShape(10.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val dateLabel = if (chapter.dateUpload > 0L) formatUploadDate(chapter.dateUpload) else ""

    Surface(
        shape = shape,
        color = when {
            isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
            isHovered -> theme.SurfaceElevated.copy(alpha = 0.90f)
            else -> theme.SurfaceElevated.copy(alpha = 0.56f)
        },
        border = BorderStroke(
            1.dp,
            when {
                isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.60f)
                isHovered -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.16f)
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .hoverable(interactionSource)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = shape)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = chapter.name,
                fontSize = 12.sp,
                fontWeight = if (isHighlighted) FontWeight.Bold else FontWeight.SemiBold,
                color = if (isHighlighted) MaterialTheme.colorScheme.primary else theme.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (dateLabel.isNotBlank()) {
                Text(
                    text = dateLabel,
                    fontSize = 10.sp,
                    color = theme.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MangaChapterListRow(
    chapter: MihonChapterDto,
    readingProgress: MangaReadingProgress?,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = RoundedCornerShape(10.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isHighlighted = readingProgress != null
    val metaLine = buildChapterMetaLine(chapter)

    Surface(
        shape = shape,
        color = when {
            isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
            isHovered -> theme.SurfaceElevated.copy(alpha = 0.84f)
            else -> theme.SurfaceElevated.copy(alpha = 0.52f)
        },
        border = BorderStroke(
            1.dp,
            when {
                isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.48f)
                isHovered -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f)
                else -> Color.Transparent
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .hoverable(interactionSource)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = shape)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = chapter.name,
                    fontSize = 13.sp,
                    fontWeight = if (isHighlighted) FontWeight.Bold else FontWeight.Medium,
                    color = if (isHighlighted) MaterialTheme.colorScheme.primary else theme.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (metaLine.isNotBlank()) {
                    Text(
                        text = metaLine,
                        fontSize = 11.sp,
                        color = theme.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (readingProgress != null && readingProgress.totalPages > 0) {
                    Text(
                        text = "Page ${readingProgress.pageIndex + 1}/${readingProgress.totalPages}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Read chapter",
                    tint = if (isHighlighted || isHovered) MaterialTheme.colorScheme.primary else theme.TextMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private fun cleanScanlator(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isBlank() || trimmed.equals("unknown", ignoreCase = true)) {
        return null
    }
    return trimmed
}

private fun buildChapterMetaLine(chapter: MihonChapterDto): String {
    val parts = buildList {
        cleanScanlator(chapter.scanlator)?.let { add(it) }
        if (chapter.dateUpload > 0L) {
            val formatted = formatUploadDate(chapter.dateUpload)
            if (formatted.isNotBlank()) add(formatted)
        }
    }
    return parts.joinToString(" • ")
}

private fun formatMangaDescription(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return markdownLinkRegex.replace(raw.trim()) { match -> match.groupValues[1] }
        .replace(Regex("\\n{3,}"), "\n\n")
}

private fun formatUploadDate(epochMs: Long): String = runCatching {
    SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(epochMs))
}.getOrDefault("")
