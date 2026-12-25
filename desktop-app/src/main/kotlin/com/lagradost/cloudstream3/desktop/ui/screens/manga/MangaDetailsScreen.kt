package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import com.lagradost.cloudstream3.desktop.downloader.MangaChapterDownloadStatus
import com.lagradost.cloudstream3.desktop.downloader.MangaChapterDownloadTask
import com.lagradost.cloudstream3.desktop.downloader.MangaDownloadManager
import com.lagradost.cloudstream3.desktop.ui.DesktopDimens
import com.lagradost.cloudstream3.desktop.ui.components.AppDropdownMenu
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopChipFlowRow
import com.lagradost.cloudstream3.desktop.ui.components.DesktopDrilldownScaffold
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.components.SkeletonMediaList
import com.lagradost.cloudstream3.desktop.ui.components.SkeletonPosterGrid
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.mihon.ipc.MihonChapterDto
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    val chapterCompactGridState = rememberLazyGridState()
    val infoScrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.effectFlow.collect { effect ->
            when (effect) {
                is MangaDetailsUiEffect.ShowMessage -> {
                    showMangaToast(effect.message, effect.isError)
                }
            }
        }
    }

    val readChapterUrls = remember(state.chapters, state.readingProgress) {
        val progress = state.readingProgress
        if (progress == null) {
            emptySet()
        } else {
            state.chapters.mapNotNull { ch ->
                ch.url.takeIf { progress.isChapterCompleted(it) }
            }.toSet() + progress.readChapterUrls
        }
    }
    val readCount = remember(state.chapters, readChapterUrls) {
        state.chapters.count { it.url in readChapterUrls }
    }
    val downloadedCount = remember(state.chapterDownloads) {
        state.chapterDownloads.values.count { it.status == MangaChapterDownloadStatus.COMPLETED }
    }
    val activeDownloadCount = remember(state.chapterDownloads) {
        state.chapterDownloads.values.count { it.isActiveOrQueued }
    }
    var showBulkDownloadMenu by remember { mutableStateOf(false) }
    var showDeleteAllDownloadedConfirm by remember { mutableStateOf(false) }

    val continueTarget: Triple<MihonChapterDto, Int, Boolean>? = remember(state.chapters, state.readingProgress, readChapterUrls) {
        val progress = state.readingProgress
        val asc = MangaDetailsViewModel.orderChaptersForDisplay(state.chapters, descending = false)
        if (progress != null) {
            val currentIdx = asc.indexOfFirst { it.url == progress.chapterUrl }
            if (currentIdx >= 0) {
                val current = asc[currentIdx]
                val isCompleted = progress.isChapterCompleted(current.url)
                if (!isCompleted) {
                    val savedPage = progress.progressForChapter(current.url)?.pageIndex ?: progress.pageIndex
                    Triple(current, savedPage, true)
                } else {
                    val nextUnread = asc.drop(currentIdx + 1).firstOrNull { !progress.isChapterCompleted(it.url) }
                        ?: asc.firstOrNull { !progress.isChapterCompleted(it.url) }
                    if (nextUnread != null) {
                        val savedPage = progress.progressForChapter(nextUnread.url)?.pageIndex ?: 0
                        Triple(nextUnread, savedPage, true)
                    } else {
                        Triple(current, 0, false)
                    }
                }
            } else {
                val nextUnread = asc.firstOrNull { !progress.isChapterCompleted(it.url) }
                if (nextUnread != null) {
                    val savedPage = progress.progressForChapter(nextUnread.url)?.pageIndex ?: 0
                    Triple(nextUnread, savedPage, readChapterUrls.isNotEmpty() || progress.chapterProgressMap.isNotEmpty())
                } else {
                    asc.firstOrNull()?.let { Triple(it, 0, false) }
                }
            }
        } else {
            asc.firstOrNull()?.let { Triple(it, 0, false) }
        }
    }

    val filteredChapters = remember(state.chapters, state.chapterFilterQuery, state.unreadOnly, readChapterUrls) {
        val q = state.chapterFilterQuery.trim()
        state.chapters.filter { ch ->
            val matchesRead = !state.unreadOnly || ch.url !in readChapterUrls
            val matchesQuery = q.isBlank() ||
                ch.name.contains(q, ignoreCase = true) ||
                (cleanScanlator(ch.scanlator)?.contains(q, ignoreCase = true) == true)
            matchesRead && matchesQuery
        }
    }

    val openReader: (MihonChapterDto) -> Unit = { chapter ->
        val progress = state.readingProgress
        val initialPage = if (progress?.isChapterCompleted(chapter.url) == true) {
            0
        } else {
            progress?.progressForChapter(chapter.url)?.pageIndex ?: 0
        }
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
        dialogs = {
            CloudstreamAlertDialog(
                show = showDeleteAllDownloadedConfirm,
                onDismissRequest = { showDeleteAllDownloadedConfirm = false },
                title = { Text("Delete Offline Chapters?") },
                text = {
                    Text(
                        "Remove all $downloadedCount downloaded chapters of '${state.manga.title}' from disk?",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
                confirmButton = {
                    DesktopButton(
                        onClick = {
                            showDeleteAllDownloadedConfirm = false
                            val completed = state.chapterDownloads.values
                                .filter { it.status == MangaChapterDownloadStatus.COMPLETED }
                                .map { it.chapter }
                            viewModel.onEvent(MangaDetailsUiEvent.OnDeleteDownloadedChapters(completed))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text("Delete All")
                    }
                },
                dismissButton = {
                    DesktopTextButton(onClick = { showDeleteAllDownloadedConfirm = false }) {
                        Text("Cancel")
                    }
                },
            )
        },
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
                            .desktopDragScroll(infoScrollState, Orientation.Vertical)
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

                                DesktopChipFlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalSpacing = 6.dp,
                                    verticalSpacing = 6.dp,
                                ) {
                                    DesktopBadgePill(
                                        text = state.sourceName,
                                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                        contentColor = MaterialTheme.colorScheme.primary,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                                    )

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
                                    if (readCount > 0 && state.chapters.isNotEmpty()) {
                                        Text(
                                            text = "$readCount of ${state.chapters.size} chapters read",
                                            fontSize = 10.sp,
                                            color = theme.TextMuted,
                                        )
                                    }
                                }
                            }
                        }

                        // Grouped Action Zone (AGENTS.md §9.5)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            DesktopButton(
                                onClick = {
                                    val target = continueTarget ?: return@DesktopButton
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
                                enabled = continueTarget != null,
                                modifier = Modifier.fillMaxWidth().height(40.dp),
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                val label = when {
                                    continueTarget == null -> "Start Reading"
                                    continueTarget.third && continueTarget.second > 0 ->
                                        "Continue ${continueTarget.first.name}"
                                    continueTarget.third ->
                                        "Next: ${continueTarget.first.name}"
                                    else -> "Start Reading"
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
                                    DesktopBadgePill(
                                        text = tag,
                                        containerColor = theme.SurfaceElevated.copy(alpha = 0.80f),
                                        contentColor = theme.TextPrimary,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Normal,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }

                        val parsedDescription = remember(state.manga.description) {
                            parseSynopsisAndTrackers(state.manga.description)
                        }
                        if (parsedDescription.synopsis.isNotBlank()) {
                            Text(
                                text = parsedDescription.synopsis,
                                fontSize = 12.sp,
                                color = theme.TextMuted,
                                lineHeight = 18.sp,
                            )
                        }
                        if (parsedDescription.trackers.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "Trackers",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = theme.TextMuted,
                                )
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    parsedDescription.trackers.forEach { trackerName ->
                                        DesktopBadgePill(
                                            text = trackerName,
                                            containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.12f),
                                            contentColor = MaterialTheme.colorScheme.secondary,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f)),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }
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

                            if (readCount > 0) {
                                DesktopBadgePill(
                                    text = "$readCount read",
                                    containerColor = theme.SurfaceElevated.copy(alpha = 0.72f),
                                    contentColor = theme.TextMuted,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f)),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }

                            if (downloadedCount > 0 || state.isOfflineFallback) {
                                DesktopBadgePill(
                                    text = if (state.isOfflineFallback) "Offline Mode • $downloadedCount ch" else "$downloadedCount offline",
                                    containerColor = Color(0xFF10B981).copy(alpha = 0.14f),
                                    contentColor = Color(0xFF10B981),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.35f)),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }

                            val lastReadIndex = remember(filteredChapters, state.readingProgress) {
                                val targetUrl = state.readingProgress?.chapterUrl ?: return@remember -1
                                filteredChapters.indexOfFirst { it.url == targetUrl }
                            }
                            if (lastReadIndex >= 0) {
                                DesktopBadgePill(
                                    text = "Jump to Current",
                                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                    contentColor = MaterialTheme.colorScheme.primary,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    leadingIcon = Icons.Default.MyLocation,
                                    leadingIconSize = 13.dp,
                                    itemSpacing = 4.dp,
                                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                    onClick = {
                                        coroutineScope.launch {
                                            when (state.chapterViewMode) {
                                                MangaChapterViewMode.LIST -> chapterListState.animateScrollToItem(lastReadIndex)
                                                MangaChapterViewMode.CARDS -> chapterGridState.animateScrollToItem(lastReadIndex)
                                                MangaChapterViewMode.COMPACT -> chapterCompactGridState.animateScrollToItem(lastReadIndex)
                                            }
                                        }
                                    },
                                )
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

                            Box {
                                DesktopOutlinedButton(
                                    onClick = { showBulkDownloadMenu = true },
                                    enabled = state.chapters.isNotEmpty(),
                                    modifier = Modifier.height(36.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (activeDownloadCount > 0) "Downloading ($activeDownloadCount)" else "Download",
                                        fontSize = 12.sp,
                                    )
                                }
                                AppDropdownMenu(
                                    expanded = showBulkDownloadMenu,
                                    onDismissRequest = { showBulkDownloadMenu = false },
                                ) {
                                    val ascChapters = MangaDetailsViewModel.orderChaptersForDisplay(state.chapters, descending = false)
                                    val unreadAsc = ascChapters.filter { it.url !in readChapterUrls }
                                    DropdownMenuItem(
                                        text = { Text("Next Unread Chapter", fontSize = 12.sp) },
                                        leadingIcon = { Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                        enabled = unreadAsc.isNotEmpty(),
                                        onClick = {
                                            showBulkDownloadMenu = false
                                            viewModel.onEvent(MangaDetailsUiEvent.OnDownloadChapters(unreadAsc.take(1)))
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Next 5 Unread Chapters", fontSize = 12.sp) },
                                        leadingIcon = { Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                        enabled = unreadAsc.isNotEmpty(),
                                        onClick = {
                                            showBulkDownloadMenu = false
                                            viewModel.onEvent(MangaDetailsUiEvent.OnDownloadChapters(unreadAsc.take(5)))
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Next 10 Unread Chapters", fontSize = 12.sp) },
                                        leadingIcon = { Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                        enabled = unreadAsc.isNotEmpty(),
                                        onClick = {
                                            showBulkDownloadMenu = false
                                            viewModel.onEvent(MangaDetailsUiEvent.OnDownloadChapters(unreadAsc.take(10)))
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("All Unread (${unreadAsc.size})", fontSize = 12.sp) },
                                        leadingIcon = { Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                        enabled = unreadAsc.isNotEmpty(),
                                        onClick = {
                                            showBulkDownloadMenu = false
                                            viewModel.onEvent(MangaDetailsUiEvent.OnDownloadChapters(unreadAsc))
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("All Chapters (${ascChapters.size})", fontSize = 12.sp) },
                                        leadingIcon = { Icon(Icons.Default.DownloadDone, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                        enabled = ascChapters.isNotEmpty(),
                                        onClick = {
                                            showBulkDownloadMenu = false
                                            viewModel.onEvent(MangaDetailsUiEvent.OnDownloadChapters(ascChapters))
                                        },
                                    )
                                    if (activeDownloadCount > 0) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                        DropdownMenuItem(
                                            text = { Text("Pause Series Queue", fontSize = 12.sp) },
                                            leadingIcon = { Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                            onClick = {
                                                showBulkDownloadMenu = false
                                                state.chapterDownloads.values.filter { it.isActiveOrQueued }.forEach {
                                                    viewModel.onEvent(MangaDetailsUiEvent.OnPauseChapterDownload(it.chapter.url))
                                                }
                                            },
                                        )
                                    }
                                    if (downloadedCount > 0) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                        DropdownMenuItem(
                                            text = { Text("Delete Downloaded ($downloadedCount)", fontSize = 12.sp, color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(15.dp)) },
                                            onClick = {
                                                showBulkDownloadMenu = false
                                                showDeleteAllDownloadedConfirm = true
                                            },
                                        )
                                    }
                                }
                            }

                            DesktopOutlinedButton(
                                onClick = { viewModel.onEvent(MangaDetailsUiEvent.OnToggleSortOrder) },
                                modifier = Modifier.height(36.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp),
                            ) {
                                Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.sortDescending) "Newest ↓" else "Oldest ↑", fontSize = 12.sp)
                            }
                        }
                    }

                    // Filter Box + Unread Toggle
                    if (state.chapters.size > 6 || state.unreadOnly) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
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
                                modifier = Modifier.weight(1f),
                            )

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (state.unreadOnly) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                } else {
                                    theme.SurfaceElevated.copy(alpha = 0.72f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (state.unreadOnly) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                                    },
                                ),
                                modifier = Modifier
                                    .height(50.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { viewModel.onEvent(MangaDetailsUiEvent.OnToggleUnreadOnly) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.VisibilityOff,
                                        contentDescription = null,
                                        tint = if (state.unreadOnly) MaterialTheme.colorScheme.primary else theme.TextMuted,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = "Unread",
                                        fontSize = 12.sp,
                                        fontWeight = if (state.unreadOnly) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (state.unreadOnly) MaterialTheme.colorScheme.primary else theme.TextPrimary,
                                    )
                                }
                            }
                        }
                    }

                    val reducedMotion = com.lagradost.cloudstream3.desktop.ui.components.DesktopNavigationTransitions.rememberReducedMotion()
                    val chapterStage = when {
                        state.isLoadingChapters && state.chapters.isEmpty() -> MangaChapterStage.LOADING
                        state.errorMessage != null && state.chapters.isEmpty() -> MangaChapterStage.ERROR
                        state.chapters.isEmpty() -> MangaChapterStage.EMPTY_SOURCE
                        filteredChapters.isEmpty() -> MangaChapterStage.EMPTY_FILTERED
                        state.chapterViewMode == MangaChapterViewMode.LIST -> MangaChapterStage.LIST
                        state.chapterViewMode == MangaChapterViewMode.CARDS -> MangaChapterStage.CARDS
                        else -> MangaChapterStage.COMPACT
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        AnimatedContent(
                            targetState = chapterStage,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = {
                                com.lagradost.cloudstream3.desktop.ui.components.DesktopNavigationTransitions.peerContentTransform(
                                    reducedMotion = reducedMotion,
                                )
                            },
                            label = "MangaDetailsChapterStageTransition",
                        ) { stage ->
                            com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary(
                                active = (stage == chapterStage),
                                restoreFocus = false,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                when (stage) {
                                    MangaChapterStage.LOADING -> {
                                        if (state.chapterViewMode == MangaChapterViewMode.LIST) {
                                            SkeletonMediaList(
                                                rowCount = 9,
                                                contentPadding = PaddingValues(end = 14.dp, bottom = 12.dp),
                                            )
                                        } else {
                                            SkeletonPosterGrid(
                                                itemCount = 12,
                                                minItemSize = if (state.chapterViewMode == MangaChapterViewMode.CARDS) 216.dp else 126.dp,
                                                aspectRatio = if (state.chapterViewMode == MangaChapterViewMode.CARDS) 1.55f else 2.2f,
                                                horizontalSpacing = if (state.chapterViewMode == MangaChapterViewMode.CARDS) 10.dp else 8.dp,
                                                verticalSpacing = if (state.chapterViewMode == MangaChapterViewMode.CARDS) 10.dp else 8.dp,
                                                contentPadding = PaddingValues(end = 14.dp, bottom = 12.dp),
                                                showTitleLines = false,
                                            )
                                        }
                                    }
                                    MangaChapterStage.ERROR -> {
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
                                    MangaChapterStage.EMPTY_SOURCE -> {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(40.dp), tint = theme.TextMuted)
                                                Text("No chapters found on source.", color = theme.TextMuted)
                                            }
                                        }
                                    }
                                    MangaChapterStage.EMPTY_FILTERED -> {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Text(
                                                    text = if (state.unreadOnly && state.chapterFilterQuery.isBlank()) {
                                                        "All chapters marked as read."
                                                    } else {
                                                        "No chapters match \"${state.chapterFilterQuery}\""
                                                    },
                                                    color = theme.TextMuted,
                                                    fontSize = 13.sp,
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    if (state.chapterFilterQuery.isNotBlank()) {
                                                        DesktopOutlinedButton(onClick = { viewModel.onEvent(MangaDetailsUiEvent.OnChapterFilterChanged("")) }) {
                                                            Text("Clear Filter", fontSize = 12.sp)
                                                        }
                                                    }
                                                    if (state.unreadOnly) {
                                                        DesktopOutlinedButton(onClick = { viewModel.onEvent(MangaDetailsUiEvent.OnToggleUnreadOnly) }) {
                                                            Text("Show All Chapters", fontSize = 12.sp)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    MangaChapterStage.LIST -> {
                                        Box(modifier = Modifier.fillMaxSize()) {
                                            LazyColumn(
                                                state = chapterListState,
                                                contentPadding = PaddingValues(end = 14.dp, bottom = 12.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .desktopDragScroll(chapterListState, Orientation.Vertical),
                                            ) {
                                                listItemsIndexed(filteredChapters, key = { idx, ch -> "${ch.url}_$idx" }) { _, chapter ->
                                                    val isCurrent = state.readingProgress?.chapterUrl == chapter.url
                                                    val isRead = chapter.url in readChapterUrls
                                                    val chapterProgress = state.readingProgress?.progressForChapter(chapter.url)
                                                        ?.takeIf { isCurrent || !isRead }
                                                    MangaChapterListRow(
                                                        chapter = chapter,
                                                        chapterProgress = chapterProgress,
                                                        isHighlighted = isCurrent,
                                                        isRead = isRead,
                                                        downloadTask = state.chapterDownloads[chapter.url],
                                                        actions = buildChapterActions(viewModel, chapter),
                                                        onClick = { openReader(chapter) },
                                                    )
                                                }
                                            }
                                            DesktopVerticalScrollbar(
                                                listState = chapterListState,
                                                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                            )
                                        }
                                    }
                                    MangaChapterStage.CARDS -> {
                                        Box(modifier = Modifier.fillMaxSize()) {
                                            LazyVerticalGrid(
                                                columns = GridCells.Adaptive(minSize = 216.dp),
                                                state = chapterGridState,
                                                contentPadding = PaddingValues(end = 14.dp, bottom = 12.dp),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .desktopDragScroll(chapterGridState, Orientation.Vertical),
                                            ) {
                                                gridItemsIndexed(filteredChapters, key = { idx, ch -> "${ch.url}_$idx" }) { _, chapter ->
                                                    val isCurrent = state.readingProgress?.chapterUrl == chapter.url
                                                    val isRead = chapter.url in readChapterUrls
                                                    val chapterProgress = state.readingProgress?.progressForChapter(chapter.url)
                                                        ?.takeIf { isCurrent || !isRead }
                                                    MangaChapterGridCard(
                                                        chapter = chapter,
                                                        chapterProgress = chapterProgress,
                                                        isHighlighted = isCurrent,
                                                        isRead = isRead,
                                                        downloadTask = state.chapterDownloads[chapter.url],
                                                        actions = buildChapterActions(viewModel, chapter),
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
                                    MangaChapterStage.COMPACT -> {
                                        Box(modifier = Modifier.fillMaxSize()) {
                                            LazyVerticalGrid(
                                                columns = GridCells.Adaptive(minSize = 126.dp),
                                                state = chapterCompactGridState,
                                                contentPadding = PaddingValues(end = 14.dp, bottom = 12.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .desktopDragScroll(chapterCompactGridState, Orientation.Vertical),
                                            ) {
                                                gridItemsIndexed(filteredChapters, key = { idx, ch -> "${ch.url}_$idx" }) { _, chapter ->
                                                    MangaChapterCompactTile(
                                                        chapter = chapter,
                                                        isHighlighted = state.readingProgress?.chapterUrl == chapter.url,
                                                        isRead = chapter.url in readChapterUrls,
                                                        downloadTask = state.chapterDownloads[chapter.url],
                                                        onClick = { openReader(chapter) },
                                                    )
                                                }
                                            }
                                            DesktopVerticalScrollbar(
                                                gridState = chapterCompactGridState,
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
        }
    }
}

private enum class MangaChapterStage {
    LOADING,
    ERROR,
    EMPTY_SOURCE,
    EMPTY_FILTERED,
    LIST,
    CARDS,
    COMPACT,
}

private fun buildChapterActions(
    viewModel: MangaDetailsViewModel,
    chapter: MihonChapterDto,
) = ChapterItemActions(
    onMarkRead = { read -> viewModel.onEvent(MangaDetailsUiEvent.OnMarkChapterRead(chapter, read)) },
    onMarkPreviousRead = { viewModel.onEvent(MangaDetailsUiEvent.OnMarkPreviousChaptersRead(chapter)) },
    onDownload = { viewModel.onEvent(MangaDetailsUiEvent.OnDownloadChapters(listOf(chapter))) },
    onPauseDownload = { viewModel.onEvent(MangaDetailsUiEvent.OnPauseChapterDownload(chapter.url)) },
    onResumeDownload = { viewModel.onEvent(MangaDetailsUiEvent.OnResumeChapterDownload(chapter.url)) },
    onDeleteDownload = { viewModel.onEvent(MangaDetailsUiEvent.OnDeleteDownloadedChapters(listOf(chapter))) },
)
