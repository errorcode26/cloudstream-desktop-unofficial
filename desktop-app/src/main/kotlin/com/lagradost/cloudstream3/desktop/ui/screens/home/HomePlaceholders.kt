package com.lagradost.cloudstream3.desktop.ui.screens.home

import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.desktop.ui.DockPosition
import com.lagradost.cloudstream3.desktop.ui.LocalSafeArea
import com.lagradost.cloudstream3.desktop.ui.components.SkeletonHeroSpotlight
import com.lagradost.cloudstream3.desktop.ui.components.SkeletonShelfRow
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig

@Composable
fun HomeHeroCarouselPlaceholder(modifier: Modifier = Modifier) {
    SkeletonHeroSpotlight(modifier = modifier)
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun CategoryRowPlaceholder(
    title: String? = null,
    showLargeHeader: Boolean = false,
    aspectRatio: Float = 2f / 3f,
    modifier: Modifier = Modifier,
) {
    val windowInfo = LocalWindowInfo.current
    val density = LocalDensity.current
    val rawWidth = with(density) { windowInfo.containerSize.width.toDp() }
    val isCompact = rawWidth < 600.dp
    val dockPosition by AppearanceConfig.dockPosition.collectAsState()
    val safeArea = LocalSafeArea.current
    val dir = LocalLayoutDirection.current
    val safeStart = safeArea.calculateStartPadding(dir)
    val safeEnd = safeArea.calculateEndPadding(dir)

    val paddingStart = when {
        isCompact -> 8.dp
        safeStart > 22.dp -> safeStart
        dockPosition == DockPosition.LEFT -> 88.dp
        else -> 22.dp
    }
    val paddingEnd = when {
        isCompact -> 8.dp
        safeEnd > 22.dp -> safeEnd
        dockPosition == DockPosition.RIGHT -> 88.dp
        else -> 22.dp
    }

    SkeletonShelfRow(
        title = title.takeUnless { it.isNullOrBlank() || showLargeHeader && it == "Loading..." },
        showHeader = true,
        aspectRatio = aspectRatio,
        startPadding = paddingStart,
        endPadding = paddingEnd,
        showTitleLines = true,
        modifier = modifier,
    )
}
