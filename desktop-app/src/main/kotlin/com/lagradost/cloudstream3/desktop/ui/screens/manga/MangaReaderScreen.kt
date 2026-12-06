package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.DesktopDimens
import com.lagradost.cloudstream3.desktop.ui.LocalFullscreenController
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopDrilldownScaffold
import com.lagradost.cloudstream3.desktop.ui.components.DesktopFilledTonalButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.ToastType
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class ReaderHoverZone {
    NONE,
    LEFT,
    CENTER,
    RIGHT,
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MangaReaderScreen(
    viewModel: MangaReaderViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val theme = LocalDesktopTheme.current
    val performanceMode by AppearanceConfig.performanceModeEnabled.collectAsState()
    val fullscreenController = LocalFullscreenController.current
    val coroutineScope = rememberCoroutineScope()
    val hudHazeState = remember { HazeState() }
    val useCanvasBlur = !theme.isAmoled && !performanceMode

    val webtoonListState = rememberLazyListState()
    val pagedVerticalScroll = rememberScrollState()
    val pagedHorizontalScroll = rememberScrollState()
    val readerFocusRequester = remember { FocusRequester() }

    var showModeMenu by remember { mutableStateOf(false) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var sliderPreviewPage by remember { mutableStateOf<Int?>(null) }
    var hoverZone by remember { mutableStateOf(ReaderHoverZone.NONE) }
    var lastWheelFlipMs by remember { mutableLongStateOf(0L) }
    var wheelDeltaAccum by remember { mutableFloatStateOf(0f) }
    var webtoonScrollReadyKey by remember { mutableStateOf<String?>(null) }

    // Keep keyboard shortcuts reliably bound to the reading canvas whenever popups close
    LaunchedEffect(
        state.currentChapter.url,
        state.showChapterDrawer,
        state.showShortcutsSheet,
        showModeMenu,
    ) {
        if (!state.showChapterDrawer && !state.showShortcutsSheet && !showModeMenu) {
            runCatching { readerFocusRequester.requestFocus() }
        }
    }

    // Reset pan/scroll cleanly when changing page or chapter in Paged/Spread modes
    LaunchedEffect(state.currentChapter.url, state.currentPageIndex, state.readingMode, state.fitMode) {
        panOffset = Offset.Zero
        if (state.readingMode.isPaged) {
            pagedVerticalScroll.scrollTo(0)
            pagedHorizontalScroll.scrollTo(0)
        }
    }

    LaunchedEffect(state.zoomScale) {
        if (state.zoomScale <= 1.02f) {
            panOffset = Offset.Zero
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.effectFlow.collect { effect ->
            when (effect) {
                is MangaReaderUiEffect.ScrollToPage -> {
                    val currentState = viewModel.uiState.value
                    if (currentState.readingMode == MangaReadingMode.VERTICAL_WEBTOON &&
                        effect.pageIndex in currentState.pages.indices
                    ) {
                        if (effect.animated) {
                            webtoonListState.animateScrollToItem(effect.pageIndex)
                        } else {
                            webtoonListState.scrollToItem(effect.pageIndex)
                        }
                    }
                }
                is MangaReaderUiEffect.ShowMessage -> {
                    if (effect.isError) {
                        AppToastManager.showToast(effect.message, ToastType.ERROR)
                    } else {
                        AppToastManager.showInfo(effect.message)
                    }
                }
            }
        }
    }

    val activeWebtoonKey = if (state.readingMode == MangaReadingMode.VERTICAL_WEBTOON && state.pages.isNotEmpty()) {
        "${state.currentChapter.url}|${state.pages.size}"
    } else {
        null
    }

    // Ensure Webtoon LazyColumn finishes positioning on currentPageIndex before tracking scroll progress.
    LaunchedEffect(activeWebtoonKey) {
        val readyKey = activeWebtoonKey ?: run {
            webtoonScrollReadyKey = null
            return@LaunchedEffect
        }
        webtoonScrollReadyKey = null
        val snap = viewModel.uiState.value
        val targetIdx = snap.currentPageIndex.coerceIn(0, snap.pages.lastIndex)
        webtoonListState.scrollToItem(targetIdx, 0)
        withFrameNanos { }
        webtoonScrollReadyKey = readyKey
    }

    // Sync reading progress smoothly as user scrolls through Webtoon mode (handles short final items too).
    LaunchedEffect(webtoonListState, activeWebtoonKey, webtoonScrollReadyKey) {
        val readyKey = activeWebtoonKey ?: return@LaunchedEffect
        if (webtoonScrollReadyKey != readyKey) return@LaunchedEffect
        snapshotFlow {
            val pages = state.pages
            if (pages.isEmpty()) {
                null
            } else {
                val lastIdx = pages.lastIndex
                val layoutInfo = webtoonListState.layoutInfo
                val lastVisiblePage = layoutInfo.visibleItemsInfo
                    .lastOrNull { it.index < pages.size }
                val hasScrolledFromTop =
                    webtoonListState.firstVisibleItemIndex > 0 || webtoonListState.firstVisibleItemScrollOffset > 0
                if (!webtoonListState.canScrollForward &&
                    hasScrolledFromTop &&
                    lastVisiblePage != null &&
                    lastVisiblePage.index >= lastIdx
                ) {
                    lastIdx
                } else {
                    webtoonListState.firstVisibleItemIndex.coerceIn(0, lastIdx)
                }
            }
        }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { visibleIdx ->
                viewModel.onEvent(MangaReaderUiEvent.OnPageChanged(visibleIdx))
            }
    }

    val canvasBackground = when (state.backdrop) {
        MangaReaderBackdrop.THEME -> Color.Transparent
        MangaReaderBackdrop.DARK_SLATE -> Color(0xFF0E1117).copy(alpha = 0.96f)
        MangaReaderBackdrop.AMOLED_BLACK -> Color.Black
    }

    val currentSpreads = remember(state.pages, state.readingMode) {
        if (state.readingMode.isDoublePage) {
            MangaReaderViewModel.buildSpreadRanges(state.pages)
        } else {
            emptyList()
        }
    }
    val activeSpreadRange = remember(currentSpreads, state.currentPageIndex, state.pages.size) {
        if (state.readingMode.isDoublePage) {
            currentSpreads.firstOrNull { state.currentPageIndex in it }
                ?: (state.currentPageIndex..state.currentPageIndex)
        } else {
            state.currentPageIndex..state.currentPageIndex
        }
    }

    fun stepLeftAction() {
        val ev = if (state.readingMode.isRtl) MangaReaderUiEvent.OnNextPage else MangaReaderUiEvent.OnPreviousPage
        viewModel.onEvent(ev)
    }

    fun stepRightAction() {
        val ev = if (state.readingMode.isRtl) MangaReaderUiEvent.OnPreviousPage else MangaReaderUiEvent.OnNextPage
        viewModel.onEvent(ev)
    }

    fun adjustZoom(delta: Float) {
        viewModel.onEvent(MangaReaderUiEvent.OnSetZoomScale(state.zoomScale + delta))
    }

    fun cycleReadingMode() {
        val modes = MangaReadingMode.entries
        val next = modes[(modes.indexOf(state.readingMode) + 1) % modes.size]
        viewModel.onEvent(MangaReaderUiEvent.OnSetReadingMode(next))
        AppToastManager.showInfo("Mode: ${next.label}")
    }

    fun cycleFitMode() {
        val fits = MangaPageFitMode.entries
        val next = fits[(fits.indexOf(state.fitMode) + 1) % fits.size]
        viewModel.onEvent(MangaReaderUiEvent.OnSetFitMode(next))
        AppToastManager.showInfo("Fit: ${next.label}")
    }

    DesktopDrilldownScaffold(
        onBack = {
            when {
                state.showShortcutsSheet -> viewModel.onEvent(MangaReaderUiEvent.OnSetShortcutsSheetOpen(false))
                state.showChapterDrawer -> viewModel.onEvent(MangaReaderUiEvent.OnSetChapterDrawerOpen(false))
                else -> onBack()
            }
        },
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier
            .focusRequester(readerFocusRequester)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                if (keyEvent.key == Key.Escape) {
                    if (state.showShortcutsSheet) {
                        viewModel.onEvent(MangaReaderUiEvent.OnSetShortcutsSheetOpen(false))
                        return@onPreviewKeyEvent true
                    }
                    if (state.showChapterDrawer) {
                        viewModel.onEvent(MangaReaderUiEvent.OnSetChapterDrawerOpen(false))
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }

                // Do not steal typing keys while user types into the Chapter Drawer filter box
                if (state.showChapterDrawer) return@onPreviewKeyEvent false

                val ctrl = keyEvent.isCtrlPressed
                val shift = keyEvent.isShiftPressed
                when (keyEvent.key) {
                    Key.DirectionRight, Key.D -> {
                        if (ctrl) {
                            viewModel.onEvent(MangaReaderUiEvent.OnNextChapter)
                        } else {
                            stepRightAction()
                        }
                        true
                    }
                    Key.DirectionLeft, Key.A -> {
                        if (ctrl) {
                            viewModel.onEvent(MangaReaderUiEvent.OnPreviousChapter)
                        } else {
                            stepLeftAction()
                        }
                        true
                    }
                    Key.DirectionDown, Key.S -> {
                        if (state.readingMode == MangaReadingMode.VERTICAL_WEBTOON) {
                            coroutineScope.launch { webtoonListState.scrollBy(260f) }
                        } else if (pagedVerticalScroll.canScrollForward) {
                            coroutineScope.launch { pagedVerticalScroll.scrollBy(220f) }
                        } else {
                            viewModel.onEvent(MangaReaderUiEvent.OnNextPage)
                        }
                        true
                    }
                    Key.DirectionUp, Key.W -> {
                        if (state.readingMode == MangaReadingMode.VERTICAL_WEBTOON) {
                            coroutineScope.launch { webtoonListState.scrollBy(-260f) }
                        } else if (pagedVerticalScroll.canScrollBackward) {
                            coroutineScope.launch { pagedVerticalScroll.scrollBy(-220f) }
                        } else {
                            viewModel.onEvent(MangaReaderUiEvent.OnPreviousPage)
                        }
                        true
                    }
                    Key.Spacebar -> {
                        if (shift) {
                            if (state.readingMode == MangaReadingMode.VERTICAL_WEBTOON) {
                                val vpHeight = webtoonListState.layoutInfo.viewportSize.height.toFloat().coerceAtLeast(500f)
                                if (webtoonListState.canScrollBackward) {
                                    coroutineScope.launch { webtoonListState.scrollBy(-vpHeight * 0.82f) }
                                } else {
                                    viewModel.onEvent(MangaReaderUiEvent.OnPreviousPage)
                                }
                            } else if (pagedVerticalScroll.canScrollBackward) {
                                coroutineScope.launch { pagedVerticalScroll.scrollBy(-380f) }
                            } else {
                                viewModel.onEvent(MangaReaderUiEvent.OnPreviousPage)
                            }
                        } else {
                            if (state.readingMode == MangaReadingMode.VERTICAL_WEBTOON) {
                                val vpHeight = webtoonListState.layoutInfo.viewportSize.height.toFloat().coerceAtLeast(500f)
                                if (webtoonListState.canScrollForward) {
                                    coroutineScope.launch { webtoonListState.scrollBy(vpHeight * 0.82f) }
                                } else {
                                    viewModel.onEvent(MangaReaderUiEvent.OnNextPage)
                                }
                            } else if (pagedVerticalScroll.canScrollForward) {
                                coroutineScope.launch { pagedVerticalScroll.scrollBy(380f) }
                            } else {
                                viewModel.onEvent(MangaReaderUiEvent.OnNextPage)
                            }
                        }
                        true
                    }
                    Key.PageDown -> {
                        if (state.readingMode == MangaReadingMode.VERTICAL_WEBTOON) {
                            val vpHeight = webtoonListState.layoutInfo.viewportSize.height.toFloat().coerceAtLeast(500f)
                            if (webtoonListState.canScrollForward) {
                                coroutineScope.launch { webtoonListState.scrollBy(vpHeight * 0.82f) }
                            } else {
                                viewModel.onEvent(MangaReaderUiEvent.OnNextPage)
                            }
                        } else {
                            viewModel.onEvent(MangaReaderUiEvent.OnNextPage)
                        }
                        true
                    }
                    Key.PageUp -> {
                        if (state.readingMode == MangaReadingMode.VERTICAL_WEBTOON) {
                            val vpHeight = webtoonListState.layoutInfo.viewportSize.height.toFloat().coerceAtLeast(500f)
                            if (webtoonListState.canScrollBackward) {
                                coroutineScope.launch { webtoonListState.scrollBy(-vpHeight * 0.82f) }
                            } else {
                                viewModel.onEvent(MangaReaderUiEvent.OnPreviousPage)
                            }
                        } else {
                            viewModel.onEvent(MangaReaderUiEvent.OnPreviousPage)
                        }
                        true
                    }
                    Key.N, Key.RightBracket -> {
                        viewModel.onEvent(MangaReaderUiEvent.OnNextChapter)
                        true
                    }
                    Key.P, Key.LeftBracket -> {
                        viewModel.onEvent(MangaReaderUiEvent.OnPreviousChapter)
                        true
                    }
                    Key.MoveHome -> {
                        viewModel.onEvent(MangaReaderUiEvent.OnJumpToPage(0))
                        true
                    }
                    Key.MoveEnd -> {
                        if (state.pages.isNotEmpty()) {
                            viewModel.onEvent(MangaReaderUiEvent.OnJumpToPage(state.pages.lastIndex))
                        }
                        true
                    }
                    Key.Equals, Key.NumPadAdd -> {
                        adjustZoom(+0.15f)
                        true
                    }
                    Key.Minus, Key.NumPadSubtract -> {
                        adjustZoom(-0.15f)
                        true
                    }
                    Key.Zero, Key.NumPad0 -> {
                        viewModel.onEvent(MangaReaderUiEvent.OnResetZoom)
                        true
                    }
                    Key.M -> {
                        cycleReadingMode()
                        true
                    }
                    Key.V -> {
                        cycleFitMode()
                        true
                    }
                    Key.H, Key.Enter, Key.NumPadEnter -> {
                        viewModel.onEvent(MangaReaderUiEvent.OnToggleOverlayControls)
                        true
                    }
                    Key.F, Key.F11 -> {
                        fullscreenController?.toggle?.invoke()
                        true
                    }
                    Key.C -> {
                        viewModel.onEvent(MangaReaderUiEvent.OnSetChapterDrawerOpen(!state.showChapterDrawer))
                        true
                    }
                    Key.R -> {
                        viewModel.onEvent(MangaReaderUiEvent.OnReloadChapter)
                        true
                    }
                    Key.Slash -> {
                        viewModel.onEvent(MangaReaderUiEvent.OnSetShortcutsSheetOpen(!state.showShortcutsSheet))
                        true
                    }
                    else -> false
                }
            },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(canvasBackground)
                    .then(if (useCanvasBlur) Modifier.hazeSource(state = hudHazeState) else Modifier)
                    // Ctrl+Wheel zooms smoothly across all modes; Right-click toggles HUD; Middle-click toggles fullscreen
                    .pointerInput(state.readingMode, state.zoomScale, state.fitMode) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Scroll && event.keyboardModifiers.isCtrlPressed) {
                                val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                if (dy != 0f) {
                                    adjustZoom(if (dy < 0f) 0.15f else -0.15f)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
                }
                .pointerInput(fullscreenController) {
                    awaitPointerEventScope {
                        var secondaryPressed = false
                        var tertiaryPressed = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            when (event.type) {
                                PointerEventType.Press -> {
                                    secondaryPressed = event.button == PointerButton.Secondary
                                    tertiaryPressed = event.button == PointerButton.Tertiary
                                }
                                PointerEventType.Release -> {
                                    if (secondaryPressed && event.button == PointerButton.Secondary) {
                                        viewModel.onEvent(MangaReaderUiEvent.OnToggleOverlayControls)
                                        runCatching { readerFocusRequester.requestFocus() }
                                    } else if (tertiaryPressed && event.button == PointerButton.Tertiary) {
                                        fullscreenController?.toggle?.invoke()
                                        runCatching { readerFocusRequester.requestFocus() }
                                    }
                                    secondaryPressed = false
                                    tertiaryPressed = false
                                }
                                else -> Unit
                            }
                        }
                    }
                },
        ) {
            when {
                state.isLoadingPages -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = if (state.isRefreshingChapters) {
                                    "Refreshing chapter list..."
                                } else {
                                    "Loading ${state.currentChapter.name}..."
                                },
                                fontSize = 13.sp,
                                color = theme.TextMuted,
                            )
                        }
                    }
                }

                state.errorMessage != null && state.pages.isEmpty() -> {
                    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = theme.SurfaceCard.copy(alpha = 0.88f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
                            modifier = Modifier.widthIn(max = 520.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = state.currentChapter.name,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = theme.TextPrimary,
                                )
                                Text(
                                    text = state.errorMessage ?: "Failed loading chapter pages",
                                    fontSize = 12.sp,
                                    color = theme.TextMuted,
                                    textAlign = TextAlign.Center,
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    DesktopButton(
                                        onClick = { viewModel.onEvent(MangaReaderUiEvent.OnReloadChapter) },
                                        modifier = Modifier.height(38.dp),
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Retry")
                                    }
                                    if (state.canRefreshChapterList) {
                                        DesktopFilledTonalButton(
                                            onClick = { viewModel.onEvent(MangaReaderUiEvent.OnRefreshChaptersAndReload) },
                                            modifier = Modifier.height(38.dp),
                                        ) {
                                            Text("Refresh Chapter List")
                                        }
                                    }
                                }
                                if (state.hasPreviousChapter || state.hasNextChapter) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        if (state.hasPreviousChapter) {
                                            DesktopOutlinedButton(
                                                onClick = { viewModel.onEvent(MangaReaderUiEvent.OnPreviousChapter) },
                                                modifier = Modifier.height(36.dp),
                                            ) {
                                                Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Text("Prev Ch", fontSize = 12.sp)
                                            }
                                        }
                                        if (state.hasNextChapter) {
                                            DesktopOutlinedButton(
                                                onClick = { viewModel.onEvent(MangaReaderUiEvent.OnNextChapter) },
                                                modifier = Modifier.height(36.dp),
                                            ) {
                                                Text("Next Ch", fontSize = 12.sp)
                                                Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = null, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                state.readingMode == MangaReadingMode.VERTICAL_WEBTOON -> {
                    val baseWidthDp = (880f * state.zoomScale).dp
                    LazyColumn(
                        state = webtoonListState,
                        contentPadding = PaddingValues(
                            top = if (state.showOverlayControls) DesktopDimens.DrilldownTopPadding else 0.dp,
                            bottom = DesktopDimens.WatermarkBottomInset + 72.dp,
                            start = 8.dp,
                            end = 18.dp,
                        ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(state.webtoonGapDp.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(state.zoomScale) {
                                detectTapGestures(
                                    onTap = {
                                        viewModel.onEvent(MangaReaderUiEvent.OnToggleOverlayControls)
                                        runCatching { readerFocusRequester.requestFocus() }
                                    },
                                    onDoubleTap = {
                                        val nextZoom = if (state.zoomScale > 1.05f) 1.0f else 1.35f
                                        viewModel.onEvent(MangaReaderUiEvent.OnSetZoomScale(nextZoom))
                                        runCatching { readerFocusRequester.requestFocus() }
                                    },
                                )
                            },
                    ) {
                        items(state.pages, key = { "${state.currentChapter.url}_${it.index}" }) { pageState ->
                            LaunchedEffect(state.currentChapter.url, pageState.index) {
                                viewModel.ensurePageLoaded(pageState.index)
                            }
                            ReaderPageItem(
                                pageState = pageState,
                                onRetry = { viewModel.onEvent(MangaReaderUiEvent.OnRetryPage(pageState.index)) },
                                fitMode = MangaPageFitMode.FIT_WIDTH,
                                modifier = Modifier.widthIn(max = baseWidthDp).fillMaxWidth(),
                            )
                        }

                        item(key = "${state.currentChapter.url}_end_card") {
                            ChapterCompletionCard(
                                currentChapter = state.currentChapter,
                                previousChapter = state.previousChapterDto,
                                nextChapter = state.nextChapterDto,
                                onPreviousChapter = { viewModel.onEvent(MangaReaderUiEvent.OnPreviousChapter) },
                                onNextChapter = { viewModel.onEvent(MangaReaderUiEvent.OnNextChapter) },
                                onOpenChapters = { viewModel.onEvent(MangaReaderUiEvent.OnSetChapterDrawerOpen(true)) },
                                modifier = Modifier
                                    .widthIn(max = baseWidthDp)
                                    .fillMaxWidth()
                                    .padding(top = 24.dp, bottom = 16.dp),
                            )
                        }
                    }
                    DesktopVerticalScrollbar(
                        listState = webtoonListState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                }

                else -> {
                    // Edge-to-edge Single or Double Page viewport
                    val activeIndices = if (state.readingMode.isDoublePage) {
                        activeSpreadRange.toList()
                    } else {
                        listOf(state.currentPageIndex)
                    }
                    LaunchedEffect(state.currentChapter.url, state.currentPageIndex, state.readingMode) {
                        activeIndices.forEach { idx ->
                            viewModel.ensurePageLoaded(idx)
                        }
                    }

                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            // Mouse Wheel turns pages when unzoomed/at scroll boundary
                            .pointerInput(
                                state.currentChapter.url,
                                state.currentPageIndex,
                                state.readingMode,
                                state.fitMode,
                                state.zoomScale,
                            ) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (event.type == PointerEventType.Scroll && !event.keyboardModifiers.isCtrlPressed) {
                                            val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                            if (dy == 0f) continue
                                            val scrollBlockedByInner =
                                                (dy > 0f && pagedVerticalScroll.canScrollForward) ||
                                                    (dy < 0f && pagedVerticalScroll.canScrollBackward)
                                            if (!scrollBlockedByInner) {
                                                val now = System.currentTimeMillis()
                                                wheelDeltaAccum += dy
                                                if (abs(wheelDeltaAccum) >= 0.45f && now - lastWheelFlipMs >= 100L) {
                                                    if (wheelDeltaAccum > 0f) {
                                                        viewModel.onEvent(MangaReaderUiEvent.OnNextPage)
                                                    } else {
                                                        viewModel.onEvent(MangaReaderUiEvent.OnPreviousPage)
                                                    }
                                                    lastWheelFlipMs = now
                                                    wheelDeltaAccum = 0f
                                                    event.changes.forEach { it.consume() }
                                                } else if (now - lastWheelFlipMs >= 100L) {
                                                    event.changes.forEach { it.consume() }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            // Drag-to-pan whenever zoomed or displaying overflowing 1:1 original size
                            .pointerInput(state.zoomScale, state.fitMode, state.currentChapter.url, state.currentPageIndex) {
                                if (state.zoomScale > 1.02f || state.fitMode == MangaPageFitMode.ORIGINAL) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        val maxPanX = ((size.width * state.zoomScale - size.width) / 2f).coerceAtLeast(240f)
                                        val maxPanY = ((size.height * state.zoomScale - size.height) / 2f).coerceAtLeast(240f)
                                        panOffset = Offset(
                                            x = (panOffset.x + dragAmount.x).coerceIn(-maxPanX, maxPanX),
                                            y = (panOffset.y + dragAmount.y).coerceIn(-maxPanY, maxPanY),
                                        )
                                    }
                                }
                            }
                            // Hover feedback for edge click-to-turn zones
                            .pointerInput(state.zoomScale) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        when (event.type) {
                                            PointerEventType.Move, PointerEventType.Enter -> {
                                                val x = event.changes.firstOrNull()?.position?.x ?: 0f
                                                val w = size.width.toFloat().coerceAtLeast(1f)
                                                hoverZone = when {
                                                    state.zoomScale > 1.02f -> ReaderHoverZone.NONE
                                                    x < w * 0.28f -> ReaderHoverZone.LEFT
                                                    x > w * 0.72f -> ReaderHoverZone.RIGHT
                                                    else -> ReaderHoverZone.CENTER
                                                }
                                            }
                                            PointerEventType.Exit -> hoverZone = ReaderHoverZone.NONE
                                            else -> Unit
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        val density = LocalDensity.current
                        val maxWidthDp = maxWidth
                        val maxHeightDp = maxHeight
                        val scaledZoom = if (state.fitMode == MangaPageFitMode.FIT_HEIGHT) 1.0f else state.zoomScale
                        val layerScale = if (state.fitMode == MangaPageFitMode.FIT_HEIGHT) state.zoomScale else 1.0f

                        val orderedIndices = if (state.readingMode.isDoublePage && activeIndices.size == 2 && state.readingMode.isRtl) {
                            listOf(activeIndices[1], activeIndices[0])
                        } else {
                            activeIndices
                        }

                        val stageModifier = Modifier
                            .fillMaxSize()
                            .let { base ->
                                if (state.fitMode == MangaPageFitMode.FIT_WIDTH || state.fitMode == MangaPageFitMode.ORIGINAL) {
                                    base.verticalScroll(pagedVerticalScroll)
                                } else {
                                    base
                                }
                            }
                            .let { base ->
                                if (state.fitMode == MangaPageFitMode.ORIGINAL ||
                                    (state.fitMode == MangaPageFitMode.FIT_WIDTH && state.zoomScale > 1.02f)
                                ) {
                                    base.horizontalScroll(pagedHorizontalScroll)
                                } else {
                                    base
                                }
                            }
                            .graphicsLayer {
                                scaleX = layerScale
                                scaleY = layerScale
                                translationX = panOffset.x
                                translationY = panOffset.y
                            }

                        Box(
                            modifier = stageModifier,
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(if (orderedIndices.size > 1) 8.dp else 0.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = when (state.fitMode) {
                                    MangaPageFitMode.FIT_HEIGHT -> Modifier
                                        .fillMaxSize()
                                        .padding(
                                            horizontal = 8.dp,
                                            vertical = if (state.showOverlayControls) 56.dp else 4.dp,
                                        )
                                    MangaPageFitMode.FIT_WIDTH -> Modifier
                                        .width((maxWidthDp * scaledZoom.coerceAtLeast(0.5f)))
                                        .heightIn(min = maxHeightDp)
                                        .padding(
                                            top = if (state.showOverlayControls) DesktopDimens.DrilldownTopPadding else 0.dp,
                                            bottom = if (state.showOverlayControls) DesktopDimens.WatermarkBottomInset + 72.dp else 8.dp,
                                            start = 12.dp,
                                            end = 12.dp,
                                        )
                                    MangaPageFitMode.ORIGINAL -> Modifier
                                        .padding(16.dp)
                                },
                            ) {
                                orderedIndices.forEach { idx ->
                                    val pageState = state.pages.getOrNull(idx) ?: return@forEach
                                    val naturalWidthDp = pageState.bitmap?.let { bmp ->
                                        with(density) { (bmp.width.toDp() * state.zoomScale) }
                                    }
                                    val itemModifier = when (state.fitMode) {
                                        MangaPageFitMode.FIT_HEIGHT -> {
                                            if (orderedIndices.size > 1) {
                                                Modifier.weight(1f).fillMaxHeight()
                                            } else {
                                                Modifier.fillMaxSize()
                                            }
                                        }
                                        MangaPageFitMode.FIT_WIDTH -> {
                                            if (orderedIndices.size > 1) {
                                                Modifier.weight(1f)
                                            } else {
                                                Modifier.fillMaxWidth()
                                            }
                                        }
                                        MangaPageFitMode.ORIGINAL -> {
                                            if (naturalWidthDp != null) {
                                                Modifier.width(naturalWidthDp)
                                            } else {
                                                Modifier.widthIn(max = 720.dp).fillMaxWidth()
                                            }
                                        }
                                    }
                                    ReaderPageItem(
                                        pageState = pageState,
                                        onRetry = { viewModel.onEvent(MangaReaderUiEvent.OnRetryPage(pageState.index)) },
                                        fitMode = state.fitMode,
                                        modifier = itemModifier,
                                    )
                                }
                            }
                        }

                        // Invisible Click Navigation Overlay when unzoomed and pages have no error Retry button:
                        // Left 28% / Right 28% = instant 0ms turn; Center 44% = toggle HUD / double-click zoom
                        val hasActiveErrorCard = activeIndices.any { state.pages.getOrNull(it)?.errorMessage != null }
                        if (state.zoomScale <= 1.02f && !hasActiveErrorCard) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                Box(
                                    modifier = Modifier
                                        .weight(0.28f)
                                        .fillMaxHeight()
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(interactionSource = null, indication = null) {
                                            stepLeftAction()
                                            runCatching { readerFocusRequester.requestFocus() }
                                        },
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(0.44f)
                                        .fillMaxHeight()
                                        .pointerInput(state.zoomScale) {
                                            detectTapGestures(
                                                onTap = {
                                                    viewModel.onEvent(MangaReaderUiEvent.OnToggleOverlayControls)
                                                    runCatching { readerFocusRequester.requestFocus() }
                                                },
                                                onDoubleTap = {
                                                    val target = if (state.zoomScale > 1.05f) 1.0f else 1.75f
                                                    viewModel.onEvent(MangaReaderUiEvent.OnSetZoomScale(target))
                                                    runCatching { readerFocusRequester.requestFocus() }
                                                },
                                            )
                                        },
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(0.28f)
                                        .fillMaxHeight()
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(interactionSource = null, indication = null) {
                                            stepRightAction()
                                            runCatching { readerFocusRequester.requestFocus() }
                                        },
                                )
                            }
                        } else {
                            // When zoomed past 1.0x, double-clicking anywhere resets zoom back to 100%
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(Unit) {
                                        detectTapGestures(
                                            onDoubleTap = {
                                                panOffset = Offset.Zero
                                                viewModel.onEvent(MangaReaderUiEvent.OnResetZoom)
                                            },
                                        )
                                    },
                            )
                        }

                        // Subtle directional edge hover arrows so mouse click targets are immediately discoverable
                        val leftArrowAlpha by animateFloatAsState(if (hoverZone == ReaderHoverZone.LEFT) 0.85f else 0f)
                        val rightArrowAlpha by animateFloatAsState(if (hoverZone == ReaderHoverZone.RIGHT) 0.85f else 0f)
                        if (leftArrowAlpha > 0.02f) {
                            Surface(
                                shape = CircleShape,
                                color = theme.SurfaceCard.copy(alpha = 0.80f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f)),
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .padding(start = 18.dp)
                                    .size(42.dp)
                                    .alpha(leftArrowAlpha),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = null, modifier = Modifier.size(22.dp))
                                }
                            }
                        }
                        if (rightArrowAlpha > 0.02f) {
                            Surface(
                                shape = CircleShape,
                                color = theme.SurfaceCard.copy(alpha = 0.80f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f)),
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(end = 18.dp)
                                    .size(42.dp)
                                    .alpha(rightArrowAlpha),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = null, modifier = Modifier.size(22.dp))
                                }
                            }
                        }
                    }
                }
            }
            }

            ReaderHudEdgeScrims(
                visible = state.showOverlayControls && !state.showChapterDrawer && !state.showShortcutsSheet,
            )

            ReaderCornerProgressPill(
                visible = !state.showOverlayControls && state.showCornerIndicator && state.pages.isNotEmpty(),
                state = state,
                spreadRange = activeSpreadRange,
                hazeState = hudHazeState,
                onClick = { viewModel.onEvent(MangaReaderUiEvent.OnToggleOverlayControls) },
                modifier = Modifier.align(Alignment.BottomEnd),
            )

            MangaReaderTopHud(
                visible = state.showOverlayControls,
                state = state,
                spreadRange = activeSpreadRange,
                hazeState = hudHazeState,
                showModeMenu = showModeMenu,
                onSetModeMenuOpen = { showModeMenu = it },
                onToggleChapterDrawer = { viewModel.onEvent(MangaReaderUiEvent.OnSetChapterDrawerOpen(!state.showChapterDrawer)) },
                onSelectReadingMode = { mode -> viewModel.onEvent(MangaReaderUiEvent.OnSetReadingMode(mode)) },
                onCycleFitMode = { cycleFitMode() },
                onCycleWebtoonGap = {
                    val nextGap = when (state.webtoonGapDp) {
                        0 -> 6
                        6 -> 12
                        else -> 0
                    }
                    viewModel.onEvent(MangaReaderUiEvent.OnSetWebtoonGap(nextGap))
                },
                onCycleBackdrop = {
                    val entries = MangaReaderBackdrop.entries
                    val next = entries[(entries.indexOf(state.backdrop) + 1) % entries.size]
                    viewModel.onEvent(MangaReaderUiEvent.OnSetBackdrop(next))
                },
                onReloadChapter = { viewModel.onEvent(MangaReaderUiEvent.OnReloadChapter) },
                onToggleShortcutsSheet = { viewModel.onEvent(MangaReaderUiEvent.OnSetShortcutsSheetOpen(!state.showShortcutsSheet)) },
                onHideHud = { viewModel.onEvent(MangaReaderUiEvent.OnToggleOverlayControls) },
                modifier = Modifier.align(Alignment.TopCenter),
            )

            MangaReaderBottomHud(
                visible = state.showOverlayControls && state.pages.isNotEmpty(),
                state = state,
                spreadRange = activeSpreadRange,
                previewPage = sliderPreviewPage,
                hazeState = hudHazeState,
                onPreviewPageChanged = { sliderPreviewPage = it },
                onCommitPreviewPage = {
                    val target = sliderPreviewPage
                    sliderPreviewPage = null
                    if (target != null) {
                        viewModel.onEvent(MangaReaderUiEvent.OnJumpToPage(target))
                    }
                    runCatching { readerFocusRequester.requestFocus() }
                },
                onPreviousChapter = { viewModel.onEvent(MangaReaderUiEvent.OnPreviousChapter) },
                onNextChapter = { viewModel.onEvent(MangaReaderUiEvent.OnNextChapter) },
                onPreviousPage = { viewModel.onEvent(MangaReaderUiEvent.OnPreviousPage) },
                onNextPage = { viewModel.onEvent(MangaReaderUiEvent.OnNextPage) },
                onAdjustZoom = { delta -> adjustZoom(delta) },
                onResetZoom = { viewModel.onEvent(MangaReaderUiEvent.OnResetZoom) },
                modifier = Modifier.align(Alignment.BottomCenter),
            )

            // Virtualized Slide-Over Chapter Drawer (supports huge chapter lists cleanly)
            AnimatedVisibility(
                visible = state.showChapterDrawer,
                enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
                exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(
                        top = DesktopDimens.DrilldownTopPadding,
                        bottom = DesktopDimens.WatermarkBottomInset + 10.dp,
                        end = 16.dp,
                    ),
            ) {
                ReaderChapterDrawer(
                    chaptersAscending = state.chaptersAscending,
                    currentChapterUrl = state.currentChapter.url,
                    hazeState = hudHazeState,
                    onSelectChapter = { ch -> viewModel.onEvent(MangaReaderUiEvent.OnOpenChapter(ch)) },
                    onClose = { viewModel.onEvent(MangaReaderUiEvent.OnSetChapterDrawerOpen(false)) },
                )
            }

            // Keyboard & Mouse Controls Cheat-Sheet Overlay
            AnimatedVisibility(
                visible = state.showShortcutsSheet,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                ReaderShortcutsOverlay(
                    onClose = { viewModel.onEvent(MangaReaderUiEvent.OnSetShortcutsSheetOpen(false)) },
                )
            }
        }
    }
}

@Composable
private fun ReaderPageItem(
    pageState: MangaReaderPageState,
    onRetry: () -> Unit,
    fitMode: MangaPageFitMode,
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
            Image(
                bitmap = bmp,
                contentDescription = "Page ${pageState.index + 1}",
                contentScale = contentScale,
                filterQuality = FilterQuality.High,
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
private fun ChapterCompletionCard(
    currentChapter: com.lagradost.mihon.ipc.MihonChapterDto,
    previousChapter: com.lagradost.mihon.ipc.MihonChapterDto?,
    nextChapter: com.lagradost.mihon.ipc.MihonChapterDto?,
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
private fun ReaderChapterDrawer(
    chaptersAscending: List<com.lagradost.mihon.ipc.MihonChapterDto>,
    currentChapterUrl: String,
    hazeState: HazeState?,
    onSelectChapter: (com.lagradost.mihon.ipc.MihonChapterDto) -> Unit,
    onClose: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    var sortDescending by remember { mutableStateOf(true) }
    var filterQuery by remember { mutableStateOf("") }
    val drawerListState = rememberLazyListState()

    val displayChapters = remember(chaptersAscending, sortDescending, filterQuery) {
        val base = if (sortDescending) chaptersAscending.asReversed() else chaptersAscending
        if (filterQuery.isBlank()) {
            base
        } else {
            val q = filterQuery.trim()
            base.filter { it.name.contains(q, ignoreCase = true) }
        }
    }

    LaunchedEffect(currentChapterUrl, sortDescending) {
        if (filterQuery.isBlank()) {
            val idx = displayChapters.indexOfFirst { it.url == currentChapterUrl }
            if (idx >= 0) {
                drawerListState.scrollToItem((idx - 2).coerceAtLeast(0))
            }
        }
    }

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
                    text = "Chapters (${chaptersAscending.size})",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    DesktopIconButton(onClick = { sortDescending = !sortDescending }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.SwapVert, contentDescription = "Toggle chapter order", modifier = Modifier.size(16.dp))
                    }
                    DesktopIconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close drawer", modifier = Modifier.size(16.dp))
                    }
                }
            }

            OutlinedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                placeholder = { Text("Filter chapters...", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = drawerListState,
                    contentPadding = PaddingValues(end = 12.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(displayChapters, key = { it.url }) { ch ->
                        val isActive = ch.url == currentChapterUrl
                        Surface(
                            shape = RoundedCornerShape(10.dp),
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
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectChapter(ch) },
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

@Composable
private fun ReaderShortcutsOverlay(
    onClose: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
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
                .widthIn(min = 420.dp, max = 560.dp)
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
                    DesktopIconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", modifier = Modifier.size(16.dp))
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                Text("Mouse Controls", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                ShortcutRow("Mouse Wheel", "Scroll (Webtoon / Fit Width) or flip pages (Paged)")
                ShortcutRow("Ctrl + Mouse Wheel", "Zoom in / out smoothly")
                ShortcutRow("Left / Right Edge Click", "Turn pages in Paged/Spread modes (respects RTL)")
                ShortcutRow("Left Drag (when zoomed)", "Pan magnified page smoothly")
                ShortcutRow("Double Click", "Quick zoom toggle (Center in Paged / anywhere in Webtoon)")
                ShortcutRow("Right Click", "Show / hide reader HUD overlay")
                ShortcutRow("Middle Click", "Toggle fullscreen")

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                Text("Keyboard Bindings", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                ShortcutRow("Left / Right, A / D", "Turn pages (direction-aware in RTL)")
                ShortcutRow("Up / Down, W / S", "Smooth scroll (Webtoon / Fit Width) or page turn")
                ShortcutRow("Space / PageDown", "Next page or advance at chapter end (Shift+Space = Back)")
                ShortcutRow("N / ] / Ctrl+Right", "Next chapter")
                ShortcutRow("P / [ / Ctrl+Left", "Previous chapter")
                ShortcutRow("Home / End", "First / last page")
                ShortcutRow("+ / - / 0", "Zoom in / out / reset 100%")
                ShortcutRow("M / V / H / C / F", "Mode / Fit / HUD / Chapter Drawer / Fullscreen")
                ShortcutRow("R / ?", "Reload chapter / Toggle this help card")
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
