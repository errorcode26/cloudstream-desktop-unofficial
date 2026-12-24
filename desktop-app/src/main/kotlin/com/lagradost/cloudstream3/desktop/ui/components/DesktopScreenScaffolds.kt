package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.desktop.ui.DesktopDimens

/**
 * Corner-anchored floating header actions shared across full-bleed drilldown screens.
 */
@Composable
fun DesktopFloatingTopActions(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    showWindowControls: Boolean = true,
    isHome: Boolean = false,
    isCompact: Boolean = false,
) {
    val horiz = if (isCompact) DesktopDimens.TopChromeCompactHorizontalPadding else DesktopDimens.TopChromeHorizontalPadding
    val top = if (isCompact) DesktopDimens.TopChromeCompactTopPadding else DesktopDimens.TopChromeTopPadding
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = horiz, end = horiz, top = top),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        DesktopBackButton(onClick = onBack)
        if (showWindowControls) {
            WindowControlsPill(isHome = isHome, isCompact = isCompact)
        }
    }
}

/**
 * Standard full-bleed drilldown container with transparent root (preserving [DesktopShellBackground]),
 * consistent safe margins below the floating header, and standardized top corner navigation chrome.
 */
@Composable
fun DesktopDrilldownScaffold(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    enableEscapeBack: Boolean = true,
    showWindowControls: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(
        start = DesktopDimens.DrilldownHorizontalPadding,
        end = DesktopDimens.DrilldownHorizontalPadding,
        top = DesktopDimens.DrilldownTopPadding,
        bottom = DesktopDimens.DrilldownBottomPadding,
    ),
    backgroundOverlay: @Composable BoxScope.() -> Unit = {},
    dialogs: @Composable BoxScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val topActionsRequester = remember { FocusRequester() }
    val bodyRequester = remember { FocusRequester() }

    val rootModifier = modifier
        .fillMaxSize()
        .handleEscapeKey(enabled = enableEscapeBack, onEscape = onBack)

    Box(modifier = rootModifier) {
        backgroundOverlay()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .desktopFocusZone(
                    zoneRequester = bodyRequester,
                    restoreFocus = true,
                    up = topActionsRequester,
                ),
            content = content,
        )

        DesktopFloatingTopActions(
            onBack = onBack,
            showWindowControls = showWindowControls,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .desktopFocusZone(
                    zoneRequester = topActionsRequester,
                    restoreFocus = false,
                    down = bodyRequester,
                ),
        )

        dialogs()
    }
}

/**
 * Standard header row shared across top-level dock tab screens (`Downloads`, `Continue Watching`, `Library`, `Extensions`).
 */
@Composable
fun DesktopTabHeader(
    title: String,
    modifier: Modifier = Modifier,
    titleBadge: (@Composable RowScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            titleBadge?.invoke(this)
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = actions,
        )
    }
}

/**
 * Standard layout scaffold for dock tab screens (`applySafePadding = true`) with transparent root,
 * uniform inner dock gutters, optional header and filter bar slots, and a flexible body container.
 */
@Composable
fun DesktopTabScaffold(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(
        horizontal = DesktopDimens.TabInnerHorizontalPadding,
        vertical = DesktopDimens.TabInnerVerticalPadding,
    ),
    verticalSpacing: Dp = 16.dp,
    header: (@Composable () -> Unit)? = null,
    filterBar: (@Composable () -> Unit)? = null,
    dialogs: @Composable BoxScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
        ) {
            header?.invoke()
            filterBar?.invoke()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                content = content,
            )
        }

        dialogs()
    }
}
