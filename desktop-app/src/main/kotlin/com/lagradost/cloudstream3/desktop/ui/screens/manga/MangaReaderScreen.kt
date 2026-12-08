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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.DesktopDimens
import com.lagradost.cloudstream3.desktop.ui.LocalFullscreenController
import com.lagradost.cloudstream3.desktop.ui.LocalRawScreenDensity
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopDrilldownScaffold
import com.lagradost.cloudstream3.desktop.ui.components.DesktopFilledTonalButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopKeyboardFocusState
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.ToastType
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.components.desktopTextInputFocus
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
    val rawDensity = LocalRawScreenDensity.current ?: LocalDensity.current
    val performanceMode by AppearanceConfig.performanceModeEnabled.collectAsState()
    val fullscreenController = LocalFullscreenController.current
    val coroutineScope = rememberCoroutineScope()
    val hudHazeState = remember { HazeState() }
    val useCanvasBlur = !theme.isAmoled && !performanceMode

    val webtoonListState = rememberLazyListState()
    val webtoonHorizontalScroll = rememberScrollState()
    val pagedVerticalScroll = rememberScrollState()
    val pagedHorizontalScroll = rememberScrollState()
    val readerFocusRequester = remember { FocusRequester() }

    var showModeMenu by remember { mutableStateOf(false) }
    var isCompareOriginalHeld by remember { mutableStateOf(false) }
    var canvasDirectlyFocused by remember { mutableStateOf(false) }
    var stageViewportSize by remember { mutableStateOf(IntSize.Zero) }
    var webtoonViewportSize by remember { mutableStateOf(IntSize.Zero) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var swipePreviewPx by remember { mutableFloatStateOf(0f) }
    var isCanvasMouseDragging by remember { mutableStateOf(false) }
    var dragVerticalTravelPx by remember { mutableFloatStateOf(0f) }
    var sliderPreviewPage by remember { mutableStateOf<Int?>(null) }
    var hoverZone by remember { mutableStateOf(ReaderHoverZone.NONE) }
    var wheelFlipState by remember { mutableStateOf(WheelFlipState()) }
    var webtoonScrollReadyKey by remember { mutableStateOf<String?>(null) }

    fun restoreCanvasFocus() {
        runCatching { readerFocusRequester.requestFocus() }
    }

    // Reclaim canvas focus when modals/HUD close or while in pointer mode, without yanking Tab focus off active HUD controls
    LaunchedEffect(
        state.currentChapter.url,
        state.showChapterDrawer,
        state.showDisplaySheet,
        state.showShortcutsSheet,
        showModeMenu,
        state.showOverlayControls,
    ) {
        if (!state.showChapterDrawer &&
            !state.showDisplaySheet &&
            !state.showShortcutsSheet &&
            !showModeMenu &&
            (!state.showOverlayControls || !DesktopKeyboardFocusState.isKeyboardModeActive)
        ) {
            withFrameNanos { }
            restoreCanvasFocus()
        }
    }

    // Reset pan/scroll cleanly when changing page or chapter in Paged/Spread modes
    LaunchedEffect(state.currentChapter.url, state.currentPageIndex, state.readingMode, state.fitMode) {
        panOffset = Offset.Zero
        swipePreviewPx = 0f
        isCanvasMouseDragging = false
        dragVerticalTravelPx = 0f
        wheelFlipState = WheelFlipState()
        if (state.readingMode.isPaged) {
            pagedVerticalScroll.scrollTo(0)
            pagedHorizontalScroll.scrollTo(0)
        } else {
            webtoonHorizontalScroll.scrollTo(0)
        }
    }

    LaunchedEffect(state.zoomScale, state.fitMode, stageViewportSize, state.readingMode) {
        swipePreviewPx = 0f
        if (state.zoomScale <= MangaReaderNavigationHelper.ZOOM_THRESHOLD ||
            state.fitMode != MangaPageFitMode.FIT_HEIGHT
        ) {
            panOffset = Offset.Zero
            if (state.readingMode == MangaReadingMode.VERTICAL_WEBTOON &&
                state.zoomScale <= MangaReaderNavigationHelper.ZOOM_THRESHOLD
            ) {
                webtoonHorizontalScroll.scrollTo(0)
            }
        } else {
            val maxPan = MangaReaderNavigationHelper.computeMaxPanOffset(
                viewportWidthPx = stageViewportSize.width.toFloat(),
                viewportHeightPx = stageViewportSize.height.toFloat(),
                zoomScale = state.zoomScale,
            )
            panOffset = MangaReaderNavigationHelper.clampPanOffset(panOffset, maxPan)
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

    fun setZoomAnchored(
        targetZoom: Float,
        focalPoint: Offset? = null,
        viewportSize: IntSize = stageViewportSize,
    ) {
        val oldZoom = state.zoomScale
        val newZoom = targetZoom.coerceIn(0.5f, 2.2f)
        if (state.readingMode.isPaged &&
            state.fitMode == MangaPageFitMode.FIT_HEIGHT &&
            viewportSize.width > 0 &&
            viewportSize.height > 0
        ) {
            val anchor = focalPoint ?: Offset(viewportSize.width / 2f, viewportSize.height / 2f)
            panOffset = MangaReaderNavigationHelper.computeZoomAnchorPan(
                currentPan = panOffset,
                oldZoom = oldZoom,
                newZoom = newZoom,
                focalPoint = anchor,
                viewportSize = Size(viewportSize.width.toFloat(), viewportSize.height.toFloat()),
            )
        }
        viewModel.onEvent(MangaReaderUiEvent.OnSetZoomScale(newZoom))
    }

    fun adjustZoom(
        delta: Float,
        focalPoint: Offset? = null,
        viewportSize: IntSize = stageViewportSize,
    ) {
        setZoomAnchored(
            targetZoom = state.zoomScale + delta,
            focalPoint = focalPoint,
            viewportSize = viewportSize,
        )
    }

    fun activePagedMaxPan(): Offset = MangaReaderNavigationHelper.computeMaxPanOffset(
        viewportWidthPx = stageViewportSize.width.toFloat(),
        viewportHeightPx = stageViewportSize.height.toFloat(),
        zoomScale = state.zoomScale,
    )

    fun tryPanOrTurn(delta: Offset, onBoundary: () -> Unit) {
        val outcome = MangaReaderNavigationHelper.tryConsumePanStep(
            currentPan = panOffset,
            maxPan = activePagedMaxPan(),
            delta = delta,
        )
        if (outcome.moved) {
            panOffset = outcome.nextPan
        } else {
            onBoundary()
        }
    }

    fun stepViewportVertical(forward: Boolean) {
        val vpHeight = when {
            state.readingMode == MangaReadingMode.VERTICAL_WEBTOON ->
                webtoonListState.layoutInfo.viewportSize.height.toFloat()
            else -> stageViewportSize.height.toFloat()
        }.takeIf { it > 0f } ?: 600f
        val stepPx = vpHeight * 0.82f
        val isPagedZoomedPan = state.readingMode.isPaged &&
            state.fitMode == MangaPageFitMode.FIT_HEIGHT &&
            state.zoomScale > MangaReaderNavigationHelper.ZOOM_THRESHOLD

        when {
            state.readingMode == MangaReadingMode.VERTICAL_WEBTOON -> {
                val canScroll = if (forward) webtoonListState.canScrollForward else webtoonListState.canScrollBackward
                if (canScroll) {
                    coroutineScope.launch { webtoonListState.scrollBy(if (forward) stepPx else -stepPx) }
                } else {
                    viewModel.onEvent(if (forward) MangaReaderUiEvent.OnNextPage else MangaReaderUiEvent.OnPreviousPage)
                }
            }
            isPagedZoomedPan -> {
                tryPanOrTurn(Offset(0f, if (forward) -stepPx else stepPx)) {
                    viewModel.onEvent(if (forward) MangaReaderUiEvent.OnNextPage else MangaReaderUiEvent.OnPreviousPage)
                }
            }
            forward && pagedVerticalScroll.canScrollForward -> {
                coroutineScope.launch { pagedVerticalScroll.scrollBy(stepPx) }
            }
            !forward && pagedVerticalScroll.canScrollBackward -> {
                coroutineScope.launch { pagedVerticalScroll.scrollBy(-stepPx) }
            }
            else -> {
                viewModel.onEvent(if (forward) MangaReaderUiEvent.OnNextPage else MangaReaderUiEvent.OnPreviousPage)
            }
        }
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
                state.showDisplaySheet -> viewModel.onEvent(MangaReaderUiEvent.OnSetDisplaySheetOpen(false))
                state.showChapterDrawer -> viewModel.onEvent(MangaReaderUiEvent.OnSetChapterDrawerOpen(false))
                showModeMenu -> showModeMenu = false
                else -> onBack()
            }
        },
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier
            .testTag("manga_reader_stage")
            .focusRequester(readerFocusRequester)
            .onFocusChanged { canvasDirectlyFocused = it.isFocused }
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                // Defer Escape to DesktopDrilldownScaffold.handleEscapeKey so KeyDown+KeyUp are consumed together.
                if (keyEvent.key == Key.Escape) return@onPreviewKeyEvent false

                if (state.showDisplaySheet) {
                    return@onPreviewKeyEvent if (keyEvent.key == Key.T && !keyEvent.isCtrlPressed) {
                        viewModel.onEvent(MangaReaderUiEvent.OnSetDisplaySheetOpen(false))
                        true
                    } else {
                        false
                    }
                }
                if (state.showChapterDrawer || showModeMenu) return@onPreviewKeyEvent false
                if (state.showShortcutsSheet) {
                    return@onPreviewKeyEvent if (keyEvent.key == Key.Slash || keyEvent.key == Key.F1) {
                        viewModel.onEvent(MangaReaderUiEvent.OnSetShortcutsSheetOpen(false))
                        true
                    } else {
                        false
                    }
                }

                // Preserve standard focus navigation and button activation while user has Tab focus on HUD/retry controls.
                if (!canvasDirectlyFocused && keyEvent.key in setOf(
                        Key.DirectionRight,
                        Key.DirectionLeft,
                        Key.DirectionUp,
                        Key.DirectionDown,
                        Key.Enter,
                        Key.NumPadEnter,
                        Key.Spacebar,
                    )
                ) {
                    return@onPreviewKeyEvent false
                }

                val isPagedZoomedPan = state.readingMode.isPaged &&
                    state.fitMode == MangaPageFitMode.FIT_HEIGHT &&
                    state.zoomScale > MangaReaderNavigationHelper.ZOOM_THRESHOLD
                val panStepPx = ((stageViewportSize.width.coerceAtLeast(stageViewportSize.height)).toFloat().takeIf { it > 0f } ?: 720f) * 0.16f

                val ctrl = keyEvent.isCtrlPressed
                val shift = keyEvent.isShiftPressed
                when (keyEvent.key) {
                    Key.DirectionRight, Key.D -> {
                        if (ctrl) {
                            viewModel.onEvent(MangaReaderUiEvent.OnNextChapter)
                        } else if (state.readingMode == MangaReadingMode.VERTICAL_WEBTOON) {
                            if (webtoonHorizontalScroll.canScrollForward) {
                                coroutineScope.launch { webtoonHorizontalScroll.scrollBy(panStepPx) }
                            } else {
                                stepRightAction()
                            }
                        } else if (isPagedZoomedPan) {
                            tryPanOrTurn(Offset(-panStepPx, 0f)) { stepRightAction() }
                        } else if (pagedHorizontalScroll.canScrollForward) {
                            coroutineScope.launch { pagedHorizontalScroll.scrollBy(panStepPx) }
                        } else {
                            stepRightAction()
                        }
                        true
                    }
                    Key.DirectionLeft, Key.A -> {
                        if (ctrl) {
                            viewModel.onEvent(MangaReaderUiEvent.OnPreviousChapter)
                        } else if (state.readingMode == MangaReadingMode.VERTICAL_WEBTOON) {
                            if (webtoonHorizontalScroll.canScrollBackward) {
                                coroutineScope.launch { webtoonHorizontalScroll.scrollBy(-panStepPx) }
                            } else {
                                stepLeftAction()
                            }
                        } else if (isPagedZoomedPan) {
                            tryPanOrTurn(Offset(panStepPx, 0f)) { stepLeftAction() }
                        } else if (pagedHorizontalScroll.canScrollBackward) {
                            coroutineScope.launch { pagedHorizontalScroll.scrollBy(-panStepPx) }
                        } else {
                            stepLeftAction()
                        }
                        true
                    }
                    Key.DirectionDown, Key.S -> {
                        if (state.readingMode == MangaReadingMode.VERTICAL_WEBTOON) {
                            coroutineScope.launch { webtoonListState.scrollBy(260f) }
                        } else if (isPagedZoomedPan) {
                            tryPanOrTurn(Offset(0f, -panStepPx)) {
                                viewModel.onEvent(MangaReaderUiEvent.OnNextPage)
                            }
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
                        } else if (isPagedZoomedPan) {
                            tryPanOrTurn(Offset(0f, panStepPx)) {
                                viewModel.onEvent(MangaReaderUiEvent.OnPreviousPage)
                            }
                        } else if (pagedVerticalScroll.canScrollBackward) {
                            coroutineScope.launch { pagedVerticalScroll.scrollBy(-220f) }
                        } else {
                            viewModel.onEvent(MangaReaderUiEvent.OnPreviousPage)
                        }
                        true
                    }
                    Key.Spacebar -> {
                        stepViewportVertical(forward = !shift)
                        true
                    }
                    Key.PageDown -> {
                        stepViewportVertical(forward = true)
                        true
                    }
                    Key.PageUp -> {
                        stepViewportVertical(forward = false)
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
                    Key.T -> {
                        viewModel.onEvent(MangaReaderUiEvent.OnSetDisplaySheetOpen(!state.showDisplaySheet))
                        true
                    }
                    Key.R -> {
                        viewModel.onEvent(MangaReaderUiEvent.OnReloadChapter)
                        true
                    }
                    Key.Slash, Key.F1 -> {
                        viewModel.onEvent(MangaReaderUiEvent.OnSetShortcutsSheetOpen(!state.showShortcutsSheet))
                        true
                    }
                    else -> false
                }
            },
    ) {
        val currentShowShortcuts by rememberUpdatedState(state.showShortcutsSheet)
        val currentShowDrawer by rememberUpdatedState(state.showChapterDrawer)
        val currentShowModeMenu by rememberUpdatedState(showModeMenu)
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Mouse Back / Forward side buttons work anywhere in the reader, closing overlays first.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        var backPressed = false
                        var forwardPressed = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            when (event.type) {
                                PointerEventType.Press -> {
                                    when (event.button) {
                                        PointerButton.Back -> {
                                            backPressed = true
                                            event.changes.forEach { it.consume() }
                                        }
                                        PointerButton.Forward -> {
                                            forwardPressed = true
                                            event.changes.forEach { it.consume() }
                                        }
                                        else -> Unit
                                    }
                                }
                                PointerEventType.Release -> {
                                    if (backPressed && event.button == PointerButton.Back) {
                                        event.changes.forEach { it.consume() }
                                        when {
                                            currentShowShortcuts -> viewModel.onEvent(MangaReaderUiEvent.OnSetShortcutsSheetOpen(false))
                                            currentShowDrawer -> viewModel.onEvent(MangaReaderUiEvent.OnSetChapterDrawerOpen(false))
                                            currentShowModeMenu -> showModeMenu = false
                                            else -> onBack()
                                        }
                                        backPressed = false
                                    } else if (forwardPressed && event.button == PointerButton.Forward) {
                                        event.changes.forEach { it.consume() }
                                        if (!currentShowShortcuts && !currentShowDrawer && !currentShowModeMenu) {
                                            viewModel.onEvent(MangaReaderUiEvent.OnNextPage)
                                            restoreCanvasFocus()
                                        }
                                        forwardPressed = false
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(canvasBackground)
                    .then(if (useCanvasBlur) Modifier.hazeSource(state = hudHazeState) else Modifier)
                    // Ctrl+Wheel zooms smoothly toward the cursor across all modes; Right-click toggles HUD; Middle-click toggles fullscreen
                    .pointerInput(state.readingMode, state.fitMode) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Scroll && event.keyboardModifiers.isCtrlPressed) {
                                val firstChange = event.changes.firstOrNull()
                                val dy = firstChange?.scrollDelta?.y ?: 0f
                                if (dy != 0f) {
                                    adjustZoom(
                                        delta = if (dy < 0f) 0.15f else -0.15f,
                                        focalPoint = firstChange?.position,
                                        viewportSize = size,
                                    )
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
                                        restoreCanvasFocus()
                                    } else if (tertiaryPressed && event.button == PointerButton.Tertiary) {
                                        fullscreenController?.toggle?.invoke()
                                        restoreCanvasFocus()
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
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .onSizeChanged { webtoonViewportSize = it }
                            .pointerInput(state.zoomScale) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (event.type == PointerEventType.Scroll &&
                                            !event.keyboardModifiers.isCtrlPressed &&
                                            event.keyboardModifiers.isShiftPressed
                                        ) {
                                            val delta = event.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                                            val hx = if (delta.x != 0f) delta.x else delta.y
                                            if (hx != 0f &&
                                                (webtoonHorizontalScroll.canScrollForward || webtoonHorizontalScroll.canScrollBackward)
                                            ) {
                                                coroutineScope.launch { webtoonHorizontalScroll.scrollBy(hx * 96f) }
                                                event.changes.forEach { it.consume() }
                                            }
                                        }
                                    }
                                }
                            },
                    ) {
                        val baseWidthDp = (880f * state.zoomScale).dp
                        val contentWidthDp = maxOf(maxWidth, baseWidthDp)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .horizontalScroll(webtoonHorizontalScroll)
                                .then(if (isCanvasMouseDragging) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                                .readerPrimaryMouseDrag(
                                    key1 = state.currentChapter.url,
                                    key2 = state.readingMode,
                                    key3 = state.zoomScale,
                                    enabled = !state.isLoadingPages && state.pages.isNotEmpty(),
                                    onDragStart = {
                                        isCanvasMouseDragging = true
                                        restoreCanvasFocus()
                                    },
                                    onDragDelta = { step, _ ->
                                        if (step.y != 0f) {
                                            webtoonListState.dispatchRawDelta(-step.y)
                                        }
                                        if (step.x != 0f &&
                                            (webtoonHorizontalScroll.canScrollForward || webtoonHorizontalScroll.canScrollBackward)
                                        ) {
                                            webtoonHorizontalScroll.dispatchRawDelta(-step.x)
                                        }
                                    },
                                    onDragEnd = { _ -> isCanvasMouseDragging = false },
                                    onDragCancel = { isCanvasMouseDragging = false },
                                ),
                        ) {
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
                                    .width(contentWidthDp)
                                    .fillMaxHeight()
                                    .pointerInput(state.zoomScale) {
                                        detectTapGestures(
                                            onTap = {
                                                viewModel.onEvent(MangaReaderUiEvent.OnToggleOverlayControls)
                                                restoreCanvasFocus()
                                            },
                                            onDoubleTap = {
                                                val nextZoom = if (state.zoomScale > 1.05f) 1.0f else 1.55f
                                                viewModel.onEvent(MangaReaderUiEvent.OnSetZoomScale(nextZoom))
                                                restoreCanvasFocus()
                                            },
                                        )
                                    },
                            ) {
                                items(state.pages, key = { "${state.currentChapter.url}_${it.index}" }) { pageState ->
                                    LaunchedEffect(state.currentChapter.url, pageState.index) {
                                        viewModel.ensurePageLoaded(pageState.index)
                                    }
                                    val webtoonPageModifier = if (
                                        state.displayFilter.capWebtoonUpscale &&
                                        state.zoomScale <= 1.02f &&
                                        pageState.bitmap != null &&
                                        pageState.bitmap.width > 0
                                    ) {
                                        val cappedNativeDp = with(rawDensity) { (pageState.bitmap.width * 1.15f).toDp() }
                                        Modifier.widthIn(max = minOf(baseWidthDp, cappedNativeDp)).fillMaxWidth()
                                    } else {
                                        Modifier.widthIn(max = baseWidthDp).fillMaxWidth()
                                    }
                                    ReaderPageItem(
                                        pageState = pageState,
                                        onRetry = { viewModel.onEvent(MangaReaderUiEvent.OnRetryPage(pageState.index)) },
                                        fitMode = MangaPageFitMode.FIT_WIDTH,
                                        displayFilter = state.displayFilter,
                                        compareOriginal = isCompareOriginalHeld,
                                        allowRuntimeShader = !performanceMode,
                                        modifier = webtoonPageModifier,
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
                        }
                        DesktopVerticalScrollbar(
                            listState = webtoonListState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                        )
                    }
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

                    val currentZoom by rememberUpdatedState(state.zoomScale)
                    val currentFitMode by rememberUpdatedState(state.fitMode)
                    val currentReadingMode by rememberUpdatedState(state.readingMode)

                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .onSizeChanged { stageViewportSize = it }
                            // Mouse Wheel pans zoomed/scrollable stages first, then accumulates cleanly to turn pages.
                            .pointerInput(state.currentChapter.url) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (event.type == PointerEventType.Scroll && !event.keyboardModifiers.isCtrlPressed) {
                                            val delta = event.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                                            if (delta == Offset.Zero) continue

                                            val isZoomedPan = currentFitMode == MangaPageFitMode.FIT_HEIGHT &&
                                                currentZoom > MangaReaderNavigationHelper.ZOOM_THRESHOLD
                                            val shiftHeld = event.keyboardModifiers.isShiftPressed
                                            val horizontalIntent = shiftHeld || abs(delta.x) > abs(delta.y)

                                            if (isZoomedPan) {
                                                val maxPan = MangaReaderNavigationHelper.computeMaxPanOffset(
                                                    viewportWidthPx = size.width.toFloat(),
                                                    viewportHeightPx = size.height.toFloat(),
                                                    zoomScale = currentZoom,
                                                )
                                                val panDelta = if (horizontalIntent) {
                                                    val hx = if (delta.x != 0f) delta.x else delta.y
                                                    Offset(-hx * 110f, 0f)
                                                } else {
                                                    Offset(0f, -delta.y * 110f)
                                                }
                                                val panOutcome = MangaReaderNavigationHelper.tryConsumePanStep(
                                                    currentPan = panOffset,
                                                    maxPan = maxPan,
                                                    delta = panDelta,
                                                )
                                                if (panOutcome.moved) {
                                                    panOffset = panOutcome.nextPan
                                                    wheelFlipState = WheelFlipState()
                                                    event.changes.forEach { it.consume() }
                                                    continue
                                                }
                                            }

                                            if (currentFitMode != MangaPageFitMode.FIT_HEIGHT) {
                                                if (horizontalIntent) {
                                                    val hx = if (delta.x != 0f) delta.x else delta.y
                                                    val hBlocked = (hx > 0f && pagedHorizontalScroll.canScrollForward) ||
                                                        (hx < 0f && pagedHorizontalScroll.canScrollBackward)
                                                    if (hBlocked) {
                                                        if (shiftHeld) {
                                                            coroutineScope.launch { pagedHorizontalScroll.scrollBy(hx * 96f) }
                                                            event.changes.forEach { it.consume() }
                                                        }
                                                        wheelFlipState = WheelFlipState()
                                                        continue
                                                    }
                                                } else {
                                                    val vBlocked = (delta.y > 0f && pagedVerticalScroll.canScrollForward) ||
                                                        (delta.y < 0f && pagedVerticalScroll.canScrollBackward)
                                                    if (vBlocked) {
                                                        wheelFlipState = WheelFlipState()
                                                        continue
                                                    }
                                                }
                                            }

                                            val rawAxisDelta = if (horizontalIntent) {
                                                if (delta.x != 0f) delta.x else delta.y
                                            } else {
                                                delta.y
                                            }
                                            val outcome = MangaReaderNavigationHelper.accumulateWheelFlip(
                                                state = wheelFlipState,
                                                rawDelta = rawAxisDelta,
                                                nowMs = System.currentTimeMillis(),
                                                invertDirection = horizontalIntent && currentReadingMode.isRtl,
                                            )
                                            wheelFlipState = outcome.nextState
                                            when (outcome.direction) {
                                                WheelFlipDirection.NEXT -> viewModel.onEvent(MangaReaderUiEvent.OnNextPage)
                                                WheelFlipDirection.PREVIOUS -> viewModel.onEvent(MangaReaderUiEvent.OnPreviousPage)
                                                WheelFlipDirection.NONE -> Unit
                                            }
                                            if (outcome.shouldConsume) {
                                                event.changes.forEach { it.consume() }
                                            }
                                        }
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
                                                    state.zoomScale > MangaReaderNavigationHelper.ZOOM_THRESHOLD -> ReaderHoverZone.NONE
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
                                translationX = panOffset.x + swipePreviewPx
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
                                    val effectiveItemDensity = if (state.fitMode == MangaPageFitMode.ORIGINAL) rawDensity else density
                                    val naturalWidthDp = pageState.bitmap?.let { bmp ->
                                        with(effectiveItemDensity) { (bmp.width.toDp() * state.zoomScale) }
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
                                    val itemExtraScale = if (state.fitMode == MangaPageFitMode.FIT_HEIGHT) state.zoomScale else 1.0f
                                    if (state.fitMode == MangaPageFitMode.ORIGINAL) {
                                        CompositionLocalProvider(LocalDensity provides rawDensity) {
                                            ReaderPageItem(
                                                pageState = pageState,
                                                onRetry = { viewModel.onEvent(MangaReaderUiEvent.OnRetryPage(pageState.index)) },
                                                fitMode = state.fitMode,
                                                displayFilter = state.displayFilter,
                                                compareOriginal = isCompareOriginalHeld,
                                                extraScaleFactor = itemExtraScale,
                                                allowRuntimeShader = !performanceMode,
                                                modifier = itemModifier,
                                            )
                                        }
                                    } else {
                                        ReaderPageItem(
                                            pageState = pageState,
                                            onRetry = { viewModel.onEvent(MangaReaderUiEvent.OnRetryPage(pageState.index)) },
                                            fitMode = state.fitMode,
                                            displayFilter = state.displayFilter,
                                            compareOriginal = isCompareOriginalHeld,
                                            extraScaleFactor = itemExtraScale,
                                            allowRuntimeShader = !performanceMode,
                                            modifier = itemModifier,
                                        )
                                    }
                                }
                            }
                        }

                        // Unified Drag + Click Navigation Overlay (layered below DesktopVerticalScrollbar):
                        // Left 28% / Right 28% = instant 0ms turn; Center 44% = toggle HUD / double-click zoom;
                        // Drag pans zoomed/scrollable views or horizontally swipes between pages cleanly.
                        val hasActiveErrorCard = activeIndices.any { state.pages.getOrNull(it)?.errorMessage != null }
                        val swipeThresholdPx = with(density) { 72.dp.toPx() }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(if (isCanvasMouseDragging) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                                .readerPrimaryMouseDrag(
                                    key1 = state.currentChapter.url,
                                    key2 = state.currentPageIndex,
                                    key3 = "${state.fitMode}_${state.zoomScale}",
                                    enabled = !state.isLoadingPages,
                                    onDragStart = {
                                        isCanvasMouseDragging = true
                                        dragVerticalTravelPx = 0f
                                        restoreCanvasFocus()
                                    },
                                    onDragDelta = { step, total ->
                                        val isZoomedPan = state.fitMode == MangaPageFitMode.FIT_HEIGHT &&
                                            state.zoomScale > MangaReaderNavigationHelper.ZOOM_THRESHOLD
                                        when {
                                            isZoomedPan -> {
                                                swipePreviewPx = 0f
                                                panOffset = MangaReaderNavigationHelper.clampPanOffset(
                                                    offset = panOffset + step,
                                                    maxPan = activePagedMaxPan(),
                                                )
                                            }
                                            state.fitMode != MangaPageFitMode.FIT_HEIGHT -> {
                                                val canScrollY = pagedVerticalScroll.maxValue > 0
                                                val canScrollX = pagedHorizontalScroll.maxValue > 0
                                                val swipeIntentOnly = !hasActiveErrorCard &&
                                                    !canScrollX &&
                                                    abs(total.x) > abs(total.y) * 1.35f &&
                                                    dragVerticalTravelPx <= 24f

                                                if (swipeIntentOnly) {
                                                    swipePreviewPx = MangaReaderNavigationHelper.computeDampedSwipePreviewX(total.x)
                                                } else {
                                                    swipePreviewPx = 0f
                                                    if (canScrollY && step.y != 0f) {
                                                        val beforeY = pagedVerticalScroll.value
                                                        pagedVerticalScroll.dispatchRawDelta(-step.y)
                                                        dragVerticalTravelPx += abs(pagedVerticalScroll.value - beforeY).toFloat()
                                                    }
                                                    if (canScrollX && step.x != 0f) {
                                                        pagedHorizontalScroll.dispatchRawDelta(-step.x)
                                                    }
                                                }
                                            }
                                            !hasActiveErrorCard -> {
                                                swipePreviewPx = MangaReaderNavigationHelper.computeDampedSwipePreviewX(total.x)
                                            }
                                        }
                                    },
                                    onDragEnd = { total ->
                                        val isZoomedPan = state.fitMode == MangaPageFitMode.FIT_HEIGHT &&
                                            state.zoomScale > MangaReaderNavigationHelper.ZOOM_THRESHOLD
                                        if (!isZoomedPan && !hasActiveErrorCard) {
                                            val canScrollX = state.fitMode != MangaPageFitMode.FIT_HEIGHT &&
                                                pagedHorizontalScroll.maxValue > 0
                                            when (
                                                MangaReaderNavigationHelper.resolveDragSwipeAction(
                                                    totalDrag = total,
                                                    thresholdPx = swipeThresholdPx,
                                                    canScrollX = canScrollX,
                                                    verticalTravelPx = dragVerticalTravelPx,
                                                )
                                            ) {
                                                DragSwipeAction.STEP_LEFT -> stepLeftAction()
                                                DragSwipeAction.STEP_RIGHT -> stepRightAction()
                                                DragSwipeAction.NONE -> Unit
                                            }
                                        }
                                        swipePreviewPx = 0f
                                        dragVerticalTravelPx = 0f
                                        isCanvasMouseDragging = false
                                    },
                                    onDragCancel = {
                                        swipePreviewPx = 0f
                                        dragVerticalTravelPx = 0f
                                        isCanvasMouseDragging = false
                                    },
                                ),
                        ) {
                        when {
                            hasActiveErrorCard -> Unit
                            state.zoomScale <= MangaReaderNavigationHelper.ZOOM_THRESHOLD -> {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    Box(
                                        modifier = Modifier
                                            .weight(0.28f)
                                            .fillMaxHeight()
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable(interactionSource = null, indication = null) {
                                                stepLeftAction()
                                                restoreCanvasFocus()
                                            },
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(0.44f)
                                            .fillMaxHeight()
                                            .pointerInput(state.zoomScale, stageViewportSize) {
                                                detectTapGestures(
                                                    onTap = {
                                                        viewModel.onEvent(MangaReaderUiEvent.OnToggleOverlayControls)
                                                        restoreCanvasFocus()
                                                    },
                                                    onDoubleTap = { tapOffset ->
                                                        val target = if (state.zoomScale > 1.05f) 1.0f else 1.75f
                                                        val anchorInStage = Offset(
                                                            x = (stageViewportSize.width * 0.28f) + tapOffset.x,
                                                            y = tapOffset.y,
                                                        )
                                                        setZoomAnchored(target, focalPoint = anchorInStage, viewportSize = stageViewportSize)
                                                        restoreCanvasFocus()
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
                                                restoreCanvasFocus()
                                            },
                                    )
                                }
                            }
                            else -> {
                                // When zoomed past 1.0x, single-click toggles HUD and double-clicking resets zoom to 100%
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .pointerInput(Unit) {
                                            detectTapGestures(
                                                onTap = {
                                                    viewModel.onEvent(MangaReaderUiEvent.OnToggleOverlayControls)
                                                    restoreCanvasFocus()
                                                },
                                                onDoubleTap = {
                                                    panOffset = Offset.Zero
                                                    viewModel.onEvent(MangaReaderUiEvent.OnResetZoom)
                                                    restoreCanvasFocus()
                                                },
                                            )
                                        },
                                )
                            }
                        }
                        }

                        if (state.fitMode == MangaPageFitMode.FIT_WIDTH || state.fitMode == MangaPageFitMode.ORIGINAL) {
                            DesktopVerticalScrollbar(
                                scrollState = pagedVerticalScroll,
                                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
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
                onToggleDisplaySheet = { viewModel.onEvent(MangaReaderUiEvent.OnSetDisplaySheetOpen(!state.showDisplaySheet)) },
                onReloadChapter = { viewModel.onEvent(MangaReaderUiEvent.OnReloadChapter) },
                onToggleShortcutsSheet = { viewModel.onEvent(MangaReaderUiEvent.OnSetShortcutsSheetOpen(!state.showShortcutsSheet)) },
                onHideHud = { viewModel.onEvent(MangaReaderUiEvent.OnToggleOverlayControls) },
                onRestoreCanvasFocus = { restoreCanvasFocus() },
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
                    restoreCanvasFocus()
                },
                onPreviousChapter = { viewModel.onEvent(MangaReaderUiEvent.OnPreviousChapter) },
                onNextChapter = { viewModel.onEvent(MangaReaderUiEvent.OnNextChapter) },
                onPreviousPage = { viewModel.onEvent(MangaReaderUiEvent.OnPreviousPage) },
                onNextPage = { viewModel.onEvent(MangaReaderUiEvent.OnNextPage) },
                onAdjustZoom = { delta -> adjustZoom(delta) },
                onResetZoom = { viewModel.onEvent(MangaReaderUiEvent.OnResetZoom) },
                onDirectPageJump = { target ->
                    sliderPreviewPage = null
                    viewModel.onEvent(MangaReaderUiEvent.OnJumpToPage(target))
                },
                onRestoreCanvasFocus = { restoreCanvasFocus() },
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

            // Live Display, Scaling & Shader Filters Popover
            AnimatedVisibility(
                visible = state.showDisplaySheet,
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
                ReaderDisplayPopover(
                    active = state.showDisplaySheet,
                    config = state.displayFilter,
                    isComparingOriginal = isCompareOriginalHeld,
                    isLiteShaderMode = performanceMode || MangaPageShaderEngine.isSoftwareRenderBackend(),
                    hazeState = hudHazeState,
                    onSelectPreset = { preset -> viewModel.onEvent(MangaReaderUiEvent.OnSelectRenderPreset(preset)) },
                    onUpdateConfig = { updated -> viewModel.onEvent(MangaReaderUiEvent.OnSetDisplayFilter(updated)) },
                    onResetConfig = { viewModel.onEvent(MangaReaderUiEvent.OnResetDisplayFilter) },
                    onCompareHoldingChanged = { holding -> isCompareOriginalHeld = holding },
                    onClose = { viewModel.onEvent(MangaReaderUiEvent.OnSetDisplaySheetOpen(false)) },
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
    val filterFocusRequester = remember { FocusRequester() }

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
                                (filterQuery.isNotBlank() || displayChapters.size == 1)
                            ) {
                                val topMatch = displayChapters.firstOrNull()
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
                        items(displayChapters, key = { it.url }) { ch ->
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
private fun ReaderShortcutsOverlay(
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
