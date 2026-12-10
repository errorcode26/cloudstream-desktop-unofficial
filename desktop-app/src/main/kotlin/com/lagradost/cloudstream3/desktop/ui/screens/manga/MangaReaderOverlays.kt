package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.ToastType
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.components.desktopTextInputFocus
import com.lagradost.mihon.ipc.MihonChapterDto
import dev.chrisbanes.haze.HazeState

internal fun showMangaToast(message: String, isError: Boolean) {
    if (isError) {
        AppToastManager.showToast(message, ToastType.ERROR)
    } else {
        AppToastManager.showInfo(message)
    }
}

@Composable
internal fun ReaderPageItem(
    pageState: MangaReaderPageState,
    onRetry: () -> Unit,
    fitMode: MangaPageFitMode,
    displayFilter: MangaDisplayFilterConfig,
    compareOriginal: Boolean = false,
    extraScaleFactor: Float = 1.0f,
    allowRuntimeShader: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    val bmp = pageState.bitmap
    val contentScale = when (fitMode) {
        MangaPageFitMode.FIT_HEIGHT -> ContentScale.Fit
        MangaPageFitMode.FIT_WIDTH -> ContentScale.FillWidth
        MangaPageFitMode.ORIGINAL -> ContentScale.Fit
    }
    when {
        bmp != null -> {
            val painter = rememberMangaPagePainter(
                bitmap = bmp,
                displayFilter = displayFilter,
                compareOriginal = compareOriginal,
                extraScaleFactor = extraScaleFactor,
                allowRuntimeShader = allowRuntimeShader,
            )
            Image(
                painter = painter,
                contentDescription = "Page ${pageState.index + 1}",
                contentScale = contentScale,
                modifier = modifier,
            )
        }
        pageState.errorMessage != null -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = theme.SurfaceCard.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                modifier = modifier.height(320.dp),
            ) {
                Box(Modifier.fillMaxSize().padding(18.dp), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Page ${pageState.index + 1} failed: ${pageState.errorMessage}",
                            fontSize = 12.sp,
                            color = theme.TextMuted,
                            textAlign = TextAlign.Center,
                        )
                        DesktopButton(onClick = onRetry, modifier = Modifier.height(36.dp)) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Retry Page")
                        }
                    }
                }
            }
        }
        else -> {
            val placeholderModifier = if (fitMode == MangaPageFitMode.FIT_HEIGHT) {
                modifier.height(520.dp)
            } else {
                modifier.aspectRatio(0.70f)
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = theme.SurfaceCard.copy(alpha = 0.38f),
                modifier = placeholderModifier,
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        Text("Loading page ${pageState.index + 1}...", fontSize = 11.sp, color = theme.TextMuted)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChapterCompletionCard(
    currentChapter: MihonChapterDto,
    previousChapter: MihonChapterDto?,
    nextChapter: MihonChapterDto?,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onOpenChapters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = theme.SurfaceCard.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Finished: ${currentChapter.name}",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            if (nextChapter != null) {
                Text(
                    text = "Up Next: ${nextChapter.name}",
                    fontSize = 12.sp,
                    color = theme.TextMuted,
                    textAlign = TextAlign.Center,
                )
            } else {
                Text(
                    text = "You've reached the latest available chapter.",
                    fontSize = 12.sp,
                    color = theme.TextMuted,
                    textAlign = TextAlign.Center,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (previousChapter != null) {
                    DesktopOutlinedButton(onClick = onPreviousChapter, modifier = Modifier.height(38.dp)) {
                        Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Previous Chapter", fontSize = 12.sp)
                    }
                }
                DesktopOutlinedButton(onClick = onOpenChapters, modifier = Modifier.height(38.dp)) {
                    Text("All Chapters", fontSize = 12.sp)
                }
                if (nextChapter != null) {
                    DesktopButton(onClick = onNextChapter, modifier = Modifier.height(38.dp)) {
                        Text("Next Chapter", fontSize = 12.sp)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReaderChapterDrawer(
    totalChapters: Int,
    chapters: List<MihonChapterDto>,
    currentChapterUrl: String,
    sortDescending: Boolean,
    filterQuery: String,
    hazeState: HazeState?,
    onToggleSort: () -> Unit,
    onFilterQueryChange: (String) -> Unit,
    onSelectChapter: (MihonChapterDto) -> Unit,
    onClose: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val drawerListState = rememberLazyListState()
    val filterFocusRequester = remember { FocusRequester() }

    LaunchedEffect(currentChapterUrl, sortDescending) {
        if (filterQuery.isBlank()) {
            val idx = chapters.indexOfFirst { it.url == currentChapterUrl }
            if (idx >= 0) {
                drawerListState.scrollToItem((idx - 2).coerceAtLeast(0))
            }
        }
    }

    FocusLayerBoundary(
        active = true,
        trapFocus = true,
        restoreFocus = false,
        initialFocusRequester = filterFocusRequester,
        requestFocusWhenActive = true,
    ) {
        ReaderGlassContainer(
            shape = RoundedCornerShape(18.dp),
            hazeState = hazeState,
            modifier = Modifier.width(340.dp).fillMaxHeight(),
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Chapters ($totalChapters)",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        DesktopIconButton(onClick = onToggleSort, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.SwapVert, contentDescription = "Toggle chapter order", modifier = Modifier.size(16.dp))
                        }
                        DesktopIconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Close drawer", modifier = Modifier.size(16.dp))
                        }
                    }
                }

                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = onFilterQueryChange,
                    placeholder = { Text("Filter chapters... (Enter opens match)", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(filterFocusRequester)
                        .desktopTextInputFocus(
                            shape = RoundedCornerShape(8.dp),
                            singleLine = true,
                            onEscapeExit = {
                                onClose()
                                true
                            },
                        )
                        .onPreviewKeyEvent { keyEvent ->
                            if (keyEvent.type == KeyEventType.KeyDown &&
                                (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter) &&
                                (filterQuery.isNotBlank() || chapters.size == 1)
                            ) {
                                val topMatch = chapters.firstOrNull()
                                if (topMatch != null) {
                                    onSelectChapter(topMatch)
                                    true
                                } else {
                                    false
                                }
                            } else {
                                false
                            }
                        },
                )

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        state = drawerListState,
                        contentPadding = PaddingValues(end = 12.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(chapters, key = { it.url }) { ch ->
                            val isActive = ch.url == currentChapterUrl
                            val itemInteraction = remember(ch.url) { MutableInteractionSource() }
                            val itemShape = RoundedCornerShape(10.dp)
                            Surface(
                                shape = itemShape,
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                } else {
                                    theme.SurfaceElevated.copy(alpha = 0.55f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.50f) else Color.Transparent,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(itemShape)
                                    .desktopInteractiveFocus(interactionSource = itemInteraction, shape = itemShape)
                                    .clickable(
                                        interactionSource = itemInteraction,
                                        indication = null,
                                    ) { onSelectChapter(ch) },
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                    Text(
                                        text = ch.name,
                                        fontSize = 12.sp,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isActive) MaterialTheme.colorScheme.primary else theme.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    ch.scanlator?.takeIf { it.isNotBlank() }?.let { scanlator ->
                                        Text(
                                            text = scanlator,
                                            fontSize = 10.sp,
                                            color = theme.TextMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    DesktopVerticalScrollbar(
                        listState = drawerListState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ReaderShortcutsOverlay(
    onClose: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val closeFocusRequester = remember { FocusRequester() }
    FocusLayerBoundary(
        active = true,
        trapFocus = true,
        restoreFocus = false,
        initialFocusRequester = closeFocusRequester,
        requestFocusWhenActive = true,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(interactionSource = null, indication = null, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = theme.SurfaceCard.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .widthIn(min = 440.dp, max = 590.dp)
                    .padding(24.dp)
                    .clickable(interactionSource = null, indication = null) {},
            ) {
                Column(modifier = Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Reader Controls & Shortcuts", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        DesktopIconButton(
                            onClick = onClose,
                            modifier = Modifier.size(32.dp).focusRequester(closeFocusRequester),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Close", modifier = Modifier.size(16.dp))
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                    Text("Mouse Controls", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    ShortcutRow("Mouse Wheel", "Scroll, pan zoomed page, or turn pages")
                    ShortcutRow("Shift + Mouse Wheel", "Scroll horizontally or turn L/R pages")
                    ShortcutRow("Ctrl + Mouse Wheel", "Zoom toward cursor smoothly")
                    ShortcutRow("Left / Right Edge Click", "Turn pages in Paged/Spread modes (respects RTL)")
                    ShortcutRow("Left Drag", "Scroll (Webtoon), pan zoomed page, or swipe to turn")
                    ShortcutRow("Double Click", "Zoom toggle (anchored in Paged / center in Webtoon)")
                    ShortcutRow("Right / Middle Click", "Toggle reader HUD / Toggle fullscreen")
                    ShortcutRow("Mouse Back / Forward", "Close overlay or exit reader / Next page")

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                    Text("Keyboard Bindings", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    ShortcutRow("Arrows / WASD", "Pan zoomed page, scroll, or turn pages (RTL-aware)")
                    ShortcutRow("Space / PgUp / PgDn", "Step viewport or turn page (Shift+Space = Back)")
                    ShortcutRow("N / ] / Ctrl+Right", "Next chapter")
                    ShortcutRow("P / [ / Ctrl+Left", "Previous chapter")
                    ShortcutRow("Home / End", "First / last page")
                    ShortcutRow("+ / - / 0", "Zoom in / out / reset 100%")
                    ShortcutRow("M / V / H / C / T / F", "Mode / Fit / HUD / Chapters / Filters / Fullscreen")
                    ShortcutRow("R / ? / F1 / Esc", "Reload chapter / Help / Close overlay or back")
                }
            }
        }
    }
}

@Composable
private fun ShortcutRow(
    keys: String,
    action: String,
) {
    val theme = LocalDesktopTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = keys,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = theme.TextPrimary,
            modifier = Modifier.width(175.dp),
        )
        Text(
            text = action,
            fontSize = 11.sp,
            color = theme.TextMuted,
            modifier = Modifier.weight(1f),
        )
    }
}
