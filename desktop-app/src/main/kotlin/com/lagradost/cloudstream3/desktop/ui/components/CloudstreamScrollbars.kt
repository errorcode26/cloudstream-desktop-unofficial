package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

@Composable
fun defaultScrollbarStyle(): ScrollbarStyle {
    val isAmoled = LocalDesktopTheme.current.isAmoled
    return ScrollbarStyle(
        minimalHeight = 44.dp,
        thickness = 7.dp,
        shape = RoundedCornerShape(100),
        hoverDurationMillis = 180,
        unhoverColor = if (isAmoled) Color.White.copy(alpha = 0.24f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f),
        hoverColor = if (isAmoled) Color.White.copy(alpha = 0.58f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
    )
}

@Composable
fun defaultHorizontalScrollbarStyle(): ScrollbarStyle {
    val isAmoled = LocalDesktopTheme.current.isAmoled
    return ScrollbarStyle(
        minimalHeight = 40.dp,
        thickness = 6.dp,
        shape = RoundedCornerShape(100),
        hoverDurationMillis = 180,
        unhoverColor = if (isAmoled) Color.White.copy(alpha = 0.20f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.20f),
        hoverColor = if (isAmoled) Color.White.copy(alpha = 0.55f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
    )
}

@Composable
fun DesktopVerticalScrollbar(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    style: ScrollbarStyle = defaultScrollbarStyle(),
) {
    val density = LocalDensity.current
    val adapter = remember(listState, density) { MeasuredLazyListScrollbarAdapter(listState) }
    VerticalScrollbar(
        adapter = adapter,
        modifier = modifier,
        style = style,
    )
}

@Composable
fun DesktopVerticalScrollbar(
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
    style: ScrollbarStyle = defaultScrollbarStyle(),
) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(gridState),
        modifier = modifier,
        style = style,
    )
}

@Composable
fun DesktopVerticalScrollbar(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    style: ScrollbarStyle = defaultScrollbarStyle(),
) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(scrollState),
        modifier = modifier,
        style = style,
    )
}

@Composable
fun DesktopHorizontalScrollbar(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    style: ScrollbarStyle = defaultHorizontalScrollbarStyle(),
) {
    val density = LocalDensity.current
    val adapter = remember(listState, density) { MeasuredLazyListScrollbarAdapter(listState) }
    HorizontalScrollbar(
        adapter = adapter,
        modifier = modifier,
        style = style,
    )
}

@Composable
fun DesktopHorizontalScrollbar(
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
    style: ScrollbarStyle = defaultHorizontalScrollbarStyle(),
) {
    HorizontalScrollbar(
        adapter = rememberScrollbarAdapter(gridState),
        modifier = modifier,
        style = style,
    )
}

@Composable
fun DesktopHorizontalScrollbar(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    style: ScrollbarStyle = defaultHorizontalScrollbarStyle(),
) {
    HorizontalScrollbar(
        adapter = rememberScrollbarAdapter(scrollState),
        modifier = modifier,
        style = style,
    )
}
