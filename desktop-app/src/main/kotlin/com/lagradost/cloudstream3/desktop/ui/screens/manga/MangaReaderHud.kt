package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.DesktopDimens
import com.lagradost.cloudstream3.desktop.ui.components.AppDropdownMenu
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopKeyboardFocusState
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlin.math.roundToInt

/**
 * Soft top and bottom gradient vignettes displayed behind the reader HUD bars so bright artwork
 * never washes out floating shell actions or typography.
 */
@Composable
internal fun ReaderHudEdgeScrims(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier.fillMaxSize(),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(92.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.56f),
                                Color.Black.copy(alpha = 0.22f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(148.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.28f),
                                Color.Black.copy(alpha = 0.64f),
                            ),
                        ),
                    ),
            )
        }
    }
}

/**
 * Shared frosted-glass surface matching [DesktopShellDock] and corner floating pills.
 */
@Composable
internal fun ReaderGlassContainer(
    shape: Shape,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    onTapContainer: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val performanceMode by AppearanceConfig.performanceModeEnabled.collectAsState()
    val useBlur = hazeState != null && !theme.isAmoled && !performanceMode

    val glassBase = when {
        theme.isLightMode -> theme.SurfaceElevated
        theme.isAmoled -> Color.Black
        else -> Color(0xFF14141A)
    }

    val hazeModifier = if (useBlur) {
        Modifier.hazeEffect(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = if (theme.isLightMode) {
                    Color(0xFFF0F0F4).copy(alpha = 0.58f)
                } else {
                    Color(0xFF14141A).copy(alpha = 0.44f)
                },
                tint = HazeTint(
                    if (theme.isLightMode) {
                        Color.White.copy(alpha = 0.40f)
                    } else {
                        Color(0xFF0F0F14).copy(alpha = 0.48f)
                    },
                ),
                blurRadius = 24.dp,
                noiseFactor = 0.04f,
            ),
        )
    } else {
        Modifier
    }

    val backgroundFill = if (useBlur) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (theme.isLightMode) 0.16f else 0.07f),
                Color.White.copy(alpha = if (theme.isLightMode) 0.06f else 0.02f),
            ),
        )
    } else {
        Brush.linearGradient(
            listOf(
                glassBase.copy(alpha = if (theme.isAmoled) 0.92f else 0.86f),
                glassBase.copy(alpha = if (theme.isAmoled) 0.84f else 0.78f),
            ),
        )
    }

    val borderBrush = Brush.linearGradient(
        listOf(
            if (theme.isLightMode) theme.Divider.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.30f),
            if (theme.isLightMode) theme.Divider.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f),
        ),
    )

    Box(
        modifier = modifier
            .shadow(
                elevation = 16.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Transparent,
                spotColor = Color.Black.copy(alpha = 0.42f),
            )
            .clip(shape)
            .then(hazeModifier)
            .background(backgroundFill)
            .border(1.dp, borderBrush, shape)
            // Absorb empty bar taps so they never trigger canvas page turns beneath the HUD.
            .pointerInput(onTapContainer) { detectTapGestures { onTapContainer?.invoke() } },
        content = content,
    )
}

@Composable
internal fun MangaReaderTopHud(
    visible: Boolean,
    state: MangaReaderUiState,
    spreadRange: IntRange,
    hazeState: HazeState?,
    showModeMenu: Boolean,
    onSetModeMenuOpen: (Boolean) -> Unit,
    onToggleChapterDrawer: () -> Unit,
    onSelectReadingMode: (MangaReadingMode) -> Unit,
    onCycleFitMode: () -> Unit,
    onCycleWebtoonGap: () -> Unit,
    onCycleBackdrop: () -> Unit,
    onToggleDisplaySheet: () -> Unit = {},
    onReloadChapter: () -> Unit,
    onToggleShortcutsSheet: () -> Unit,
    onHideHud: () -> Unit,
    onRestoreCanvasFocus: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    val pageProgressLabel = formatActivePageRange(state, spreadRange, previewPage = null)

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically { -it / 2 } + fadeIn(),
        exit = slideOutVertically { -it / 2 } + fadeOut(),
        // Symmetric 76.dp horizontal margin clears the 42.dp left Back button and right Fullscreen pill.
        modifier = modifier.padding(top = 7.dp, start = 76.dp, end = 76.dp),
    ) {
        ReaderGlassContainer(
            shape = CircleShape,
            hazeState = hazeState,
            onTapContainer = onRestoreCanvasFocus,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .widthIn(min = 120.dp, max = 270.dp)
                        .padding(horizontal = 4.dp),
                ) {
                    Text(
                        text = state.manga.title,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = theme.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val offlineTag = if (state.isOfflineChapter) "  •  Offline" else ""
                    Text(
                        text = "${state.currentChapter.name}  •  $pageProgressLabel / ${state.pages.size.coerceAtLeast(1)}$offlineTag",
                        fontSize = 11.sp,
                        color = theme.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                HudVerticalDivider()

                ReaderHudSegmentButton(
                    icon = Icons.AutoMirrored.Filled.List,
                    label = "Chapters",
                    badgeText = state.chaptersAscending.size.toString(),
                    active = state.showChapterDrawer,
                    tooltip = "Chapter list (C)",
                    onClick = onToggleChapterDrawer,
                )

                Box {
                    ReaderHudSegmentButton(
                        icon = if (state.readingMode.isPaged) Icons.Default.ViewAgenda else Icons.Default.SwapVert,
                        label = state.readingMode.shortLabel(),
                        trailingIcon = Icons.Default.KeyboardArrowDown,
                        active = showModeMenu,
                        tooltip = "Reading layout (M)",
                        onClick = { onSetModeMenuOpen(true) },
                    )
                    AppDropdownMenu(
                        expanded = showModeMenu,
                        onDismissRequest = { onSetModeMenuOpen(false) },
                    ) {
                        MangaReadingMode.entries.forEach { mode ->
                            val isSelected = mode == state.readingMode
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = mode.label,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else theme.TextPrimary,
                                    )
                                },
                                trailingIcon = if (isSelected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                                onClick = {
                                    onSelectReadingMode(mode)
                                    onSetModeMenuOpen(false)
                                },
                            )
                        }
                    }
                }

                if (state.readingMode.isPaged) {
                    ReaderHudSegmentButton(
                        label = state.fitMode.shortLabel(),
                        tooltip = "Cycle page fit (V)",
                        onRestoreCanvasFocus = onRestoreCanvasFocus,
                        onClick = onCycleFitMode,
                    )
                } else {
                    ReaderHudSegmentButton(
                        label = if (state.webtoonGapDp == 0) "No Gap" else "Gap ${state.webtoonGapDp}dp",
                        tooltip = "Cycle panel spacing",
                        onRestoreCanvasFocus = onRestoreCanvasFocus,
                        onClick = onCycleWebtoonGap,
                    )
                }

                ReaderHudSegmentButton(
                    icon = Icons.Default.Palette,
                    label = state.backdrop.shortLabel(),
                    tooltip = "Cycle canvas backdrop",
                    onRestoreCanvasFocus = onRestoreCanvasFocus,
                    onClick = onCycleBackdrop,
                )

                ReaderHudSegmentButton(
                    icon = Icons.Default.Tune,
                    label = if (state.displayFilter.preset == MangaRenderPreset.ORIGINAL) {
                        "Filters"
                    } else {
                        state.displayFilter.preset.shortLabel
                    },
                    active = state.showDisplaySheet || state.displayFilter.requiresPixelShader,
                    tooltip = "Display & shader filters (T)",
                    onClick = onToggleDisplaySheet,
                )

                HudVerticalDivider()

                ReaderHudIconButton(
                    icon = Icons.Default.Refresh,
                    contentDescription = "Reload chapter",
                    tooltip = "Reload chapter (R)",
                    onRestoreCanvasFocus = onRestoreCanvasFocus,
                    onClick = onReloadChapter,
                )

                ReaderHudIconButton(
                    icon = Icons.AutoMirrored.Filled.HelpOutline,
                    contentDescription = "Keyboard and mouse controls",
                    tooltip = "Controls & shortcuts (?)",
                    active = state.showShortcutsSheet,
                    onClick = onToggleShortcutsSheet,
                )

                ReaderHudIconButton(
                    icon = Icons.Default.VisibilityOff,
                    contentDescription = "Hide reader controls",
                    tooltip = "Hide bars (H / Right-click)",
                    onClick = onHideHud,
                )
            }
        }
    }
}

@Composable
internal fun MangaReaderBottomHud(
    visible: Boolean,
    state: MangaReaderUiState,
    spreadRange: IntRange,
    previewPage: Int?,
    hazeState: HazeState?,
    onPreviewPageChanged: (Int?) -> Unit,
    onCommitPreviewPage: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onAdjustZoom: (Float) -> Unit,
    onResetZoom: () -> Unit,
    onDirectPageJump: ((Int) -> Unit)? = null,
    onRestoreCanvasFocus: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically { it / 2 } + fadeIn(),
        exit = slideOutVertically { it / 2 } + fadeOut(),
        modifier = modifier
            .padding(horizontal = 24.dp)
            .padding(bottom = DesktopDimens.WatermarkBottomInset),
    ) {
        Column(
            modifier = Modifier.widthIn(min = 440.dp, max = 720.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.pages.size > 1) {
                val draggedPage = previewPage
                AnimatedVisibility(
                    visible = draggedPage != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    val pageIdx = (draggedPage ?: state.currentPageIndex).coerceIn(0, state.pages.lastIndex)
                    val density = LocalDensity.current
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        var badgeWidthPx by remember { mutableIntStateOf(0) }
                        val barWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                        val sideInsetPx = with(density) { 42.dp.toPx() }
                        val targetCenterX = resolveScrubberThumbCenterX(
                            currentPage = pageIdx,
                            pageCount = state.pages.size,
                            trackWidthPx = barWidthPx,
                            thumbInsetPx = sideInsetPx,
                            isRtl = state.readingMode.isRtl,
                        )
                        val badgeX = (targetCenterX - badgeWidthPx / 2f).roundToInt()
                            .coerceIn(0, (barWidthPx - badgeWidthPx).coerceAtLeast(0f).roundToInt())

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = theme.SurfaceElevated.copy(alpha = 0.96f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                            shadowElevation = 8.dp,
                            modifier = Modifier
                                .onSizeChanged { badgeWidthPx = it.width }
                                .offset { IntOffset(x = badgeX, y = 0) },
                        ) {
                            Text(
                                text = "Page ${pageIdx + 1}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = theme.TextPrimary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            ReaderGlassContainer(
                shape = RoundedCornerShape(22.dp),
                hazeState = hazeState,
                modifier = Modifier.fillMaxWidth(),
                onTapContainer = onRestoreCanvasFocus,
            ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.pages.size > 1) {
                    val activePage = previewPage ?: state.currentPageIndex
                    val isRtl = state.readingMode.isRtl
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (isRtl) "${state.pages.size}" else "1",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = theme.TextMuted,
                        )
                        ReaderPageScrubber(
                            currentPage = activePage,
                            pageCount = state.pages.size,
                            isDragging = previewPage != null,
                            isRtl = isRtl,
                            onValueChange = onPreviewPageChanged,
                            onValueChangeFinished = onCommitPreviewPage,
                            onDirectPageSelect = onDirectPageJump,
                            onRestoreCanvasFocus = onRestoreCanvasFocus,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (isRtl) "1" else "${state.pages.size}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = theme.TextMuted,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().height(34.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReaderHudSegmentButton(
                        icon = Icons.Default.SkipPrevious,
                        label = "Prev Ch",
                        enabled = state.hasPreviousChapter,
                        tooltip = "Previous chapter (P)",
                        onRestoreCanvasFocus = onRestoreCanvasFocus,
                        onClick = onPreviousChapter,
                    )

                    // Unified center page stepper capsule
                    val pageLabel = formatActivePageRange(state, spreadRange, previewPage)
                    val displayPageIdx = (previewPage ?: state.currentPageIndex).coerceIn(0, (state.pages.size - 1).coerceAtLeast(0))
                    val percent = if (state.pages.isNotEmpty()) {
                        (((displayPageIdx + 1).toFloat() / state.pages.size.toFloat()) * 100f).roundToInt()
                    } else {
                        0
                    }

                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (theme.isLightMode) {
                                    theme.SurfaceCard.copy(alpha = 0.72f)
                                } else {
                                    Color.White.copy(alpha = 0.06f)
                                },
                            )
                            .border(
                                1.dp,
                                if (theme.isLightMode) theme.Divider else Color.White.copy(alpha = 0.12f),
                                CircleShape,
                            )
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ReaderHudIconButton(
                            icon = Icons.AutoMirrored.Filled.NavigateBefore,
                            contentDescription = "Previous page",
                            tooltip = "Previous page",
                            enabled = state.canStepPageBackward || state.hasPreviousChapter,
                            size = 28.dp,
                            iconSize = 17.dp,
                            onRestoreCanvasFocus = onRestoreCanvasFocus,
                            onClick = onPreviousPage,
                        )
                        Text(
                            text = "$pageLabel / ${state.pages.size}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = theme.TextPrimary,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                        Text(
                            text = "$percent%",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = theme.TextMuted,
                            modifier = Modifier.padding(start = 5.dp, end = 6.dp),
                        )
                        ReaderHudIconButton(
                            icon = Icons.AutoMirrored.Filled.NavigateNext,
                            contentDescription = "Next page",
                            tooltip = "Next page",
                            enabled = state.canStepPageForward || state.hasNextChapter,
                            size = 28.dp,
                            iconSize = 17.dp,
                            onRestoreCanvasFocus = onRestoreCanvasFocus,
                            onClick = onNextPage,
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Unified zoom capsule
                        val zoomPercent = (state.zoomScale * 100f).roundToInt()
                        val isZoomed = zoomPercent != 100
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (theme.isLightMode) {
                                        theme.SurfaceCard.copy(alpha = 0.72f)
                                    } else {
                                        Color.White.copy(alpha = 0.06f)
                                    },
                                )
                                .border(
                                    1.dp,
                                    if (theme.isLightMode) theme.Divider else Color.White.copy(alpha = 0.12f),
                                    CircleShape,
                                )
                                .padding(horizontal = 3.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReaderHudIconButton(
                                icon = Icons.Default.ZoomOut,
                                contentDescription = "Zoom out",
                                tooltip = "Zoom out (-)",
                                size = 28.dp,
                                iconSize = 15.dp,
                                onRestoreCanvasFocus = onRestoreCanvasFocus,
                                onClick = { onAdjustZoom(-0.15f) },
                            )
                            Text(
                                text = "$zoomPercent%",
                                fontSize = 11.sp,
                                fontWeight = if (isZoomed) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isZoomed) MaterialTheme.colorScheme.primary else theme.TextPrimary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable {
                                        val pointerClick = !DesktopKeyboardFocusState.isKeyboardModeActive
                                        onResetZoom()
                                        if (pointerClick) onRestoreCanvasFocus()
                                    }
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                            )
                            ReaderHudIconButton(
                                icon = Icons.Default.ZoomIn,
                                contentDescription = "Zoom in",
                                tooltip = "Zoom in (+)",
                                size = 28.dp,
                                iconSize = 15.dp,
                                onRestoreCanvasFocus = onRestoreCanvasFocus,
                                onClick = { onAdjustZoom(+0.15f) },
                            )
                        }

                        ReaderHudSegmentButton(
                            label = "Next Ch",
                            trailingIcon = Icons.Default.SkipNext,
                            enabled = state.hasNextChapter,
                            tooltip = "Next chapter (N)",
                            onRestoreCanvasFocus = onRestoreCanvasFocus,
                            onClick = onNextChapter,
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
internal fun ReaderCornerProgressPill(
    visible: Boolean,
    state: MangaReaderUiState,
    spreadRange: IntRange,
    hazeState: HazeState?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier.padding(end = 18.dp, bottom = DesktopDimens.WatermarkBottomInset),
    ) {
        ReaderGlassContainer(
            shape = CircleShape,
            hazeState = hazeState,
            modifier = Modifier
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(onClick = onClick),
        ) {
            val pageLabel = formatActivePageRange(state, spreadRange, previewPage = null)
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp).widthIn(max = 280.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
                Text(
                    text = "${state.currentChapter.name}  •  $pageLabel / ${state.pages.size}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = theme.TextPrimary.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

internal fun resolveScrubberThumbCenterX(
    currentPage: Int,
    pageCount: Int,
    trackWidthPx: Float,
    thumbInsetPx: Float,
    isRtl: Boolean,
): Float {
    val maxIdx = (pageCount - 1).coerceAtLeast(1)
    val rawFraction = (currentPage.toFloat() / maxIdx.toFloat()).coerceIn(0f, 1f)
    val visualFraction = if (isRtl) 1f - rawFraction else rawFraction
    val safeInset = thumbInsetPx.coerceIn(0f, trackWidthPx / 2f)
    val travelPx = (trackWidthPx - 2f * safeInset).coerceAtLeast(0f)
    return safeInset + visualFraction * travelPx
}

internal fun resolveScrubPageIndex(
    pointerXPx: Float,
    pageCount: Int,
    trackWidthPx: Float,
    thumbInsetPx: Float,
    isRtl: Boolean,
): Int {
    if (pageCount <= 1) return 0
    val safeInset = thumbInsetPx.coerceIn(0f, trackWidthPx / 2f)
    val travelPx = (trackWidthPx - 2f * safeInset).coerceAtLeast(1f)
    val visualRatio = ((pointerXPx - safeInset) / travelPx).coerceIn(0f, 1f)
    val logicalFraction = if (isRtl) 1f - visualRatio else visualRatio
    return (logicalFraction * (pageCount - 1)).roundToInt().coerceIn(0, pageCount - 1)
}

/**
 * Custom Canvas-drawn page scrubber whose fill bar and thumb center share identical geometry,
 * avoiding Material3 Slider's internal 48dp minimum target and track-inset misalignment.
 */
@Composable
internal fun ReaderPageScrubber(
    currentPage: Int,
    pageCount: Int,
    isDragging: Boolean,
    isRtl: Boolean,
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
    onDirectPageSelect: ((Int) -> Unit)? = null,
    onRestoreCanvasFocus: (() -> Unit)? = null,
) {
    val theme = LocalDesktopTheme.current
    val density = LocalDensity.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()

    val trackHeight by animateDpAsState(
        targetValue = if (isHovered || isDragging || isFocused) 6.dp else 4.dp,
        label = "readerTrackHeight",
    )
    val thumbDiameter by animateDpAsState(
        targetValue = if (isHovered || isDragging || isFocused) 14.dp else 9.dp,
        label = "readerThumbDiameter",
    )

    val currentPageUpdated by rememberUpdatedState(currentPage)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    val currentOnDirectPageSelect by rememberUpdatedState(onDirectPageSelect)
    val currentOnRestoreFocus by rememberUpdatedState(onRestoreCanvasFocus)
    val maxThumbInsetPx = with(density) { 7.dp.toPx() }
    val borderThicknessPx = with(density) { 1.75.dp.toPx() }
    val activeTrackColor = MaterialTheme.colorScheme.primary
    val inactiveTrackColor = if (theme.isLightMode) {
        Color.Black.copy(alpha = 0.14f)
    } else {
        Color.White.copy(alpha = 0.18f)
    }

    fun commitSteppedPage(targetRaw: Int, restoreFocusIfPointer: Boolean) {
        if (pageCount <= 1) return
        val clamped = targetRaw.coerceIn(0, pageCount - 1)
        val direct = currentOnDirectPageSelect
        if (direct != null) {
            direct(clamped)
        } else {
            currentOnValueChange(clamped)
            currentOnValueChangeFinished()
        }
        if (restoreFocusIfPointer && !DesktopKeyboardFocusState.isKeyboardModeActive) {
            currentOnRestoreFocus?.invoke()
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .height(22.dp)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = RoundedCornerShape(8.dp))
            .focusable(interactionSource = interactionSource)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown || pageCount <= 1) return@onPreviewKeyEvent false
                val target = when (keyEvent.key) {
                    Key.DirectionLeft -> currentPageUpdated + if (isRtl) 1 else -1
                    Key.DirectionRight -> currentPageUpdated + if (isRtl) -1 else 1
                    Key.MoveHome -> 0
                    Key.MoveEnd -> pageCount - 1
                    else -> return@onPreviewKeyEvent false
                }
                commitSteppedPage(target, restoreFocusIfPointer = false)
                true
            }
            .hoverable(interactionSource)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(pageCount, isRtl) {
                if (pageCount <= 1) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        if (event.type == PointerEventType.Scroll) {
                            val delta = event.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                            val step = when {
                                delta.y != 0f -> if (delta.y > 0f) 1 else -1
                                delta.x != 0f -> {
                                    val horizontalSign = if (delta.x > 0f) 1 else -1
                                    if (isRtl) -horizontalSign else horizontalSign
                                }
                                else -> 0
                            }
                            if (step != 0) {
                                commitSteppedPage(currentPageUpdated + step, restoreFocusIfPointer = true)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val totalWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val dotCenterXPx = resolveScrubberThumbCenterX(
            currentPage = currentPage,
            pageCount = pageCount,
            trackWidthPx = totalWidthPx,
            thumbInsetPx = maxThumbInsetPx,
            isRtl = isRtl,
        )

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(pageCount, isRtl, totalWidthPx, maxThumbInsetPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        currentOnValueChange(
                            resolveScrubPageIndex(
                                pointerXPx = down.position.x,
                                pageCount = pageCount,
                                trackWidthPx = totalWidthPx,
                                thumbInsetPx = maxThumbInsetPx,
                                isRtl = isRtl,
                            ),
                        )
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                if (change.pressed) {
                                    if (change.positionChanged()) {
                                        change.consume()
                                    }
                                    currentOnValueChange(
                                        resolveScrubPageIndex(
                                            pointerXPx = change.position.x,
                                            pageCount = pageCount,
                                            trackWidthPx = totalWidthPx,
                                            thumbInsetPx = maxThumbInsetPx,
                                            isRtl = isRtl,
                                        ),
                                    )
                                } else {
                                    change.consume()
                                    break
                                }
                            }
                        } finally {
                            currentOnValueChangeFinished()
                        }
                    }
                },
        ) {
            val centerY = size.height / 2f
            val trackHeightPx = trackHeight.toPx()
            val trackTop = centerY - trackHeightPx / 2f
            val trackRadius = trackHeightPx / 2f

            drawRoundRect(
                color = inactiveTrackColor,
                topLeft = Offset(0f, trackTop),
                size = Size(size.width, trackHeightPx),
                cornerRadius = CornerRadius(trackRadius, trackRadius),
            )

            val fillStartX = if (isRtl) dotCenterXPx else 0f
            val fillWidthPx = if (isRtl) (size.width - dotCenterXPx).coerceAtLeast(0f) else dotCenterXPx
            if (fillWidthPx > 0f) {
                drawRoundRect(
                    color = activeTrackColor,
                    topLeft = Offset(fillStartX, trackTop),
                    size = Size(fillWidthPx, trackHeightPx),
                    cornerRadius = CornerRadius(trackRadius, trackRadius),
                )
            }

            val thumbRadiusPx = thumbDiameter.toPx() / 2f
            drawCircle(
                color = activeTrackColor,
                radius = thumbRadiusPx,
                center = Offset(dotCenterXPx, centerY),
            )
            drawCircle(
                color = Color.White,
                radius = (thumbRadiusPx - borderThicknessPx).coerceAtLeast(1f),
                center = Offset(dotCenterXPx, centerY),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReaderHudSegmentButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    badgeText: String? = null,
    active: Boolean = false,
    enabled: Boolean = true,
    tooltip: String? = null,
    onRestoreCanvasFocus: (() -> Unit)? = null,
) {
    val theme = LocalDesktopTheme.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()

    val bgColor by animateColorAsState(
        targetValue = when {
            !enabled -> Color.Transparent
            active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
            isHovered || isFocused -> if (theme.isLightMode) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.12f)
            else -> if (theme.isLightMode) Color.Black.copy(alpha = 0.03f) else Color.White.copy(alpha = 0.05f)
        },
        label = "hudSegmentBg",
    )
    val contentColor = when {
        !enabled -> theme.TextMuted.copy(alpha = 0.40f)
        active -> MaterialTheme.colorScheme.primary
        isHovered || isFocused -> theme.TextPrimary
        else -> theme.TextPrimary.copy(alpha = 0.88f)
    }
    val borderStroke = when {
        active -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        isHovered && enabled -> BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
        else -> BorderStroke(1.dp, Color.Transparent)
    }

    val buttonBody = @Composable {
        Surface(
            shape = CircleShape,
            color = bgColor,
            border = borderStroke,
            modifier = modifier
                .height(30.dp)
                .clip(CircleShape)
                .desktopInteractiveFocus(interactionSource = interactionSource, shape = CircleShape, enabled = enabled)
                .hoverable(interactionSource)
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    onClick = {
                        val pointerClick = !DesktopKeyboardFocusState.isKeyboardModeActive
                        onClick()
                        if (pointerClick) onRestoreCanvasFocus?.invoke()
                    },
                ),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Text(
                    text = label,
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badgeText != null) {
                    DesktopBadgePill(
                        text = badgeText,
                        containerColor = if (active) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
                        } else {
                            Color.White.copy(alpha = 0.10f)
                        },
                        contentColor = contentColor,
                        shape = CircleShape,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                if (trailingIcon != null) {
                    Icon(
                        imageVector = trailingIcon,
                        contentDescription = null,
                        tint = contentColor.copy(alpha = 0.85f),
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }

    if (tooltip != null) {
        TooltipArea(
            tooltip = { ReaderTooltipBubble(tooltip) },
            delayMillis = 450,
            content = buttonBody,
        )
    } else {
        buttonBody()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReaderHudIconButton(
    icon: ImageVector,
    contentDescription: String,
    tooltip: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 30.dp,
    iconSize: Dp = 16.dp,
    onRestoreCanvasFocus: (() -> Unit)? = null,
) {
    val theme = LocalDesktopTheme.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isHovered && enabled) 1.07f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "hudIconScale",
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            !enabled -> Color.Transparent
            active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
            isHovered || isFocused -> if (theme.isLightMode) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f)
            else -> Color.Transparent
        },
        label = "hudIconBg",
    )
    val tint = when {
        !enabled -> theme.TextMuted.copy(alpha = 0.38f)
        active -> MaterialTheme.colorScheme.primary
        isHovered || isFocused -> theme.TextPrimary
        else -> theme.TextPrimary.copy(alpha = 0.82f)
    }

    TooltipArea(
        tooltip = { ReaderTooltipBubble(tooltip) },
        delayMillis = 450,
    ) {
        Box(
            modifier = modifier
                .size(size)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(CircleShape)
                .background(bgColor)
                .desktopInteractiveFocus(interactionSource = interactionSource, shape = CircleShape, enabled = enabled)
                .hoverable(interactionSource)
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    onClick = {
                        val pointerClick = !DesktopKeyboardFocusState.isKeyboardModeActive
                        onClick()
                        if (pointerClick) onRestoreCanvasFocus?.invoke()
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@Composable
private fun HudVerticalDivider() {
    val theme = LocalDesktopTheme.current
    Box(
        modifier = Modifier
            .height(18.dp)
            .width(1.dp)
            .background(if (theme.isLightMode) theme.Divider else Color.White.copy(alpha = 0.14f)),
    )
}

@Composable
private fun ReaderTooltipBubble(text: String) {
    val theme = LocalDesktopTheme.current
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = theme.SurfaceElevated,
        border = BorderStroke(1.dp, theme.Divider),
        shadowElevation = 6.dp,
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = theme.TextPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

private fun formatActivePageRange(
    state: MangaReaderUiState,
    spreadRange: IntRange,
    previewPage: Int?,
): String =
    if (state.readingMode.isDoublePage && previewPage == null && spreadRange.first != spreadRange.last) {
        "${spreadRange.first + 1}-${spreadRange.last + 1}"
    } else {
        "${(previewPage ?: state.currentPageIndex) + 1}"
    }

private fun MangaReadingMode.shortLabel(): String = when (this) {
    MangaReadingMode.VERTICAL_WEBTOON -> "Webtoon"
    MangaReadingMode.SINGLE_LTR -> "Single LTR"
    MangaReadingMode.SINGLE_RTL -> "Single RTL"
    MangaReadingMode.DOUBLE_LTR -> "Double LTR"
    MangaReadingMode.DOUBLE_RTL -> "Double RTL"
}

private fun MangaPageFitMode.shortLabel(): String = when (this) {
    MangaPageFitMode.FIT_HEIGHT -> "Fit Height"
    MangaPageFitMode.FIT_WIDTH -> "Fit Width"
    MangaPageFitMode.ORIGINAL -> "1:1 Original"
}

private fun MangaReaderBackdrop.shortLabel(): String = when (this) {
    MangaReaderBackdrop.THEME -> "Theme"
    MangaReaderBackdrop.DARK_SLATE -> "Slate"
    MangaReaderBackdrop.AMOLED_BLACK -> "AMOLED"
}
