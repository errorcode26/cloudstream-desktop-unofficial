package com.lagradost.cloudstream3.desktop.ui.screens.extensions

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.LocalPlatformContext
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager
import com.lagradost.cloudstream3.desktop.ui.PremiumIcons
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopCountPill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopFilledTonalButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTitleBadgeRow
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes

@Composable
internal fun ExtensionSectionHeader(
    title: String,
    count: Int? = null,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (leadingIcon != null) {
                Surface(
                    modifier = Modifier.size(36.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = leadingIcon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                DesktopTitleBadgeRow(
                    title = title,
                    titleStyle = MaterialTheme.typography.titleMedium,
                    spacing = 8.dp,
                ) {
                    if (count != null) {
                        DesktopCountPill(count = count)
                    }
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.padding(start = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}

@Composable
internal fun ExtensionSearchToolbar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    matchCount: Int? = null,
    searchMaxWidth: Dp = 360.dp,
    modifier: Modifier = Modifier,
    trailingControls: @Composable RowScope.() -> Unit = {},
) {
    val isLightMode = LocalDesktopTheme.current.isLightMode
    val searchField: @Composable (Modifier) -> Unit = { fieldModifier ->
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (isLightMode) Color(0xFFF0F2F6) else Color.White.copy(alpha = 0.05f),
            border = BorderStroke(
                1.dp,
                if (isLightMode) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.10f),
            ),
            modifier = fieldModifier.height(40.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = "Search",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )

                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (query.isNotEmpty()) {
                    if (matchCount != null) {
                        DesktopBadgePill(
                            text = "$matchCount matches",
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                            contentColor = MaterialTheme.colorScheme.primary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }

                    Icon(
                        imageVector = Icons.Default.Clear,
                        contentDescription = "Clear",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onQueryChange("") },
                    )
                }
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        if (maxWidth < 740.dp) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                searchField(Modifier.fillMaxWidth())
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    content = trailingControls,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val cappedModifier = if (searchMaxWidth != Dp.Unspecified) {
                    Modifier.weight(1f, fill = false).widthIn(min = 220.dp, max = searchMaxWidth)
                } else {
                    Modifier.weight(1f)
                }
                searchField(cappedModifier)
                Row(
                    modifier = Modifier.padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    content = trailingControls,
                )
            }
        }
    }
}

@Composable
internal fun ExtensionUrlInstallBar(
    url: String,
    onUrlChange: (String) -> Unit,
    placeholder: String,
    buttonLabel: String,
    buttonIcon: ImageVector = Icons.Default.Add,
    leadingIcon: ImageVector = Icons.Default.Link,
    isSubmitting: Boolean = false,
    statusMessage: String? = null,
    isStatusError: Boolean = false,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLightMode = LocalDesktopTheme.current.isLightMode
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isLightMode) Color(0xFFF0F2F6) else Color.White.copy(alpha = 0.05f),
                border = BorderStroke(
                    1.dp,
                    if (isLightMode) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.12f),
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(18.dp),
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (url.isEmpty()) {
                            Text(
                                text = placeholder,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = url,
                            onValueChange = onUrlChange,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onPreviewKeyEvent { keyEvent ->
                                    if (keyEvent.type == KeyEventType.KeyDown &&
                                        (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter) &&
                                        url.isNotBlank() &&
                                        !isSubmitting
                                    ) {
                                        onSubmit()
                                        true
                                    } else {
                                        false
                                    }
                                },
                        )
                    }
                    if (url.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Default.Clear,
                            contentDescription = "Clear",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { onUrlChange("") },
                        )
                    }
                }
            }

            DesktopButton(
                onClick = onSubmit,
                enabled = url.isNotBlank() && !isSubmitting,
                modifier = Modifier.height(44.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Working...", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                } else {
                    Icon(buttonIcon, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(buttonLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        AnimatedVisibility(visible = !statusMessage.isNullOrBlank()) {
            val containerColor = if (isStatusError) {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
            } else {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
            }
            val textColor = if (isStatusError) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onPrimaryContainer
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = containerColor,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = statusMessage.orEmpty(),
                    color = textColor,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
internal fun ExtensionEmptyStateCard(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    iconTint: Color? = null,
    actionLabel: String? = null,
    actionIcon: ImageVector? = null,
    onAction: (() -> Unit)? = null,
) {
    val resolvedTint = iconTint ?: MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f)),
        ) {
            Column(
                modifier = Modifier.padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(resolvedTint.copy(alpha = 0.14f))
                        .border(1.dp, resolvedTint.copy(alpha = 0.28f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = resolvedTint,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                if (!actionLabel.isNullOrBlank() && onAction != null) {
                    Spacer(Modifier.height(4.dp))
                    DesktopButton(
                        onClick = onAction,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(actionLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        if (actionIcon != null) {
                            Spacer(Modifier.width(6.dp))
                            Icon(actionIcon, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExtensionAdaptiveGrid(
    minColumnWidth: Dp,
    modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(),
    horizontalSpacing: Dp = 12.dp,
    verticalSpacing: Dp = 12.dp,
    contentPadding: PaddingValues = PaddingValues(end = 14.dp, bottom = 16.dp),
    content: LazyGridScope.() -> Unit,
) {
    val effectiveMinColumnWidth = minColumnWidth.coerceAtLeast(300.dp)
    Box(modifier = modifier.fillMaxSize()) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(minSize = effectiveMinColumnWidth),
            modifier = Modifier
                .fillMaxSize()
                .desktopDragScroll(gridState, Orientation.Vertical),
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            content = content,
        )
        DesktopVerticalScrollbar(
            gridState = gridState,
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        )
    }
}

@Composable
internal fun ExtensionRepoDetailScaffold(
    repoName: String,
    repoUrl: String,
    itemCount: Int,
    itemCountLabel: String,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    searchPlaceholder: String,
    copyLabel: String,
    copiedLabel: String,
    onCopyUrl: () -> Unit,
    onBack: () -> Unit,
    onRemove: () -> Unit,
    avatarContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    toolbarTrailing: @Composable RowScope.() -> Unit = {},
    secondaryToolbar: @Composable () -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    var copied by remember(repoUrl) { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DesktopFilledTonalButton(
                    onClick = onBack,
                    modifier = Modifier.height(38.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "All Repositories",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                avatarContent()

                Column(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    DesktopTitleBadgeRow(
                        title = repoName,
                        titleStyle = MaterialTheme.typography.titleLarge,
                        titleFontWeight = FontWeight.ExtraBold,
                        spacing = 8.dp,
                    ) {
                        DesktopBadgePill(
                            text = "$itemCount $itemCountLabel",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = RoundedCornerShape(8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                    Text(
                        text = repoUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    onClick = {
                        onCopyUrl()
                        copied = true
                    },
                    shape = LocalDesktopButtonShapes.current.compact,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.height(38.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = if (copied) Color(0xFF81C784) else MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (copied) copiedLabel else copyLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (copied) Color(0xFF81C784) else MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                DesktopOutlinedButton(
                    onClick = onRemove,
                    modifier = Modifier.height(38.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Remove", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
            }
        }

        ExtensionSearchToolbar(
            query = searchQuery,
            onQueryChange = onSearchQueryChange,
            placeholder = searchPlaceholder,
            matchCount = itemCount,
            searchMaxWidth = 340.dp,
            trailingControls = toolbarTrailing,
        )

        secondaryToolbar()

        Box(modifier = Modifier.weight(1f).fillMaxWidth(), content = content)
    }
}

internal enum class ExtensionEcosystemSection(
    val label: String,
    val icon: ImageVector,
) {
    REPOSITORIES("Repositories", Icons.Default.Folder),
    INSTALLED("Installed", PremiumIcons.Extensions),
    CATALOG("Browse Catalog", Icons.Default.Explore),
}

@Composable
internal fun ExtensionEcosystemWorkspace(
    activeSection: ExtensionEcosystemSection,
    onSelectSection: (ExtensionEcosystemSection) -> Unit,
    repositoriesCount: Int,
    installedCount: Int,
    catalogCount: Int,
    trailingAction: @Composable RowScope.() -> Unit = {},
    modifier: Modifier = Modifier,
    content: @Composable (ExtensionEcosystemSection) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val isLightMode = theme.isLightMode
    val switcherShapes = LocalDesktopButtonShapes.current

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val switcherStrip: @Composable () -> Unit = {
                Surface(
                    shape = switcherShapes.medium,
                    color = if (isLightMode) theme.SurfaceElevated.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.05f),
                    border = BorderStroke(
                        0.5.dp,
                        if (isLightMode) theme.Divider.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.12f),
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val orderedSections = listOf(
                            ExtensionEcosystemSection.REPOSITORIES to repositoriesCount,
                            ExtensionEcosystemSection.INSTALLED to installedCount,
                            ExtensionEcosystemSection.CATALOG to catalogCount,
                        )
                        orderedSections.forEach { (section, count) ->
                            val isSelected = activeSection == section
                            val interaction = remember { MutableInteractionSource() }
                            val isHovered by interaction.collectIsHoveredAsState()
                            val isFocused by interaction.collectIsKeyboardFocusedAsState()
                            val isHighlighted = isHovered || isFocused

                            Box(
                                modifier = Modifier
                                    .height(36.dp)
                                    .clip(switcherShapes.compact)
                                    .background(
                                        when {
                                            isSelected -> MaterialTheme.colorScheme.primary
                                            isHighlighted -> if (isLightMode) Color.Black.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.08f)
                                            else -> Color.Transparent
                                        },
                                    )
                                    .hoverable(interaction)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .desktopInteractiveFocus(interactionSource = interaction, shape = switcherShapes.compact)
                                    .clickable(interactionSource = interaction, indication = null) {
                                        onSelectSection(section)
                                    }
                                    .padding(horizontal = 14.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    Icon(
                                        imageVector = section.icon,
                                        contentDescription = null,
                                        tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else theme.TextMuted,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = "${section.label} ($count)",
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        color = when {
                                            isSelected -> MaterialTheme.colorScheme.onPrimary
                                            isHighlighted -> theme.TextPrimary
                                            else -> theme.TextMuted
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (maxWidth < 760.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    switcherStrip()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                        content = trailingAction,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    switcherStrip()
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = trailingAction,
                    )
                }
            }
        }

        val reducedMotion = com.lagradost.cloudstream3.desktop.ui.components.DesktopNavigationTransitions.rememberReducedMotion()
        AnimatedContent(
            targetState = activeSection,
            transitionSpec = {
                com.lagradost.cloudstream3.desktop.ui.components.DesktopNavigationTransitions.peerContentTransform(reducedMotion)
            },
            label = "EcosystemSectionTransition",
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { targetSection ->
            FocusLayerBoundary(
                active = targetSection == activeSection,
                restoreFocus = false,
                modifier = Modifier.fillMaxSize(),
            ) {
                content(targetSection)
            }
        }
    }
}

@Composable
internal fun RepoLogoAvatar(
    name: String,
    iconCandidates: List<String>,
    size: Dp = 50.dp,
    shape: Shape = RoundedCornerShape(12.dp),
    modifier: Modifier = Modifier,
) {
    val activeCandidates = remember(iconCandidates) {
        iconCandidates.filterNot { DesktopRepositoryManager.isIconFailed(it) }
    }
    var candidateIndex by remember(activeCandidates) { mutableIntStateOf(0) }
    val currentUrl = activeCandidates.getOrNull(candidateIndex)

    if (!currentUrl.isNullOrBlank()) {
        val context = LocalPlatformContext.current
        val request = remember(currentUrl, context) {
            ImageRequest.Builder(context)
                .data(currentUrl)
                .size(128, 128)
                .crossfade(true)
                .listener(
                    onError = { _, _ ->
                        DesktopRepositoryManager.markIconFailed(currentUrl)
                        val nextIdx = activeCandidates.indexOfFirstIndexedAfter(candidateIndex) {
                            !DesktopRepositoryManager.isIconFailed(it)
                        }
                        candidateIndex = if (nextIdx >= 0) nextIdx else activeCandidates.size
                    },
                )
                .build()
        }
        Surface(
            modifier = modifier.size(size),
            shape = shape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        ) {
            SubcomposeAsyncImage(
                model = request,
                contentDescription = "$name repository logo",
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
                modifier = Modifier.fillMaxSize().clip(shape),
                loading = { RepoMonogramAvatar(name = name, size = size, shape = shape) },
                error = { RepoMonogramAvatar(name = name, size = size, shape = shape) },
            )
        }
    } else {
        RepoMonogramAvatar(name = name, size = size, shape = shape, modifier = modifier)
    }
}

private inline fun List<String>.indexOfFirstIndexedAfter(startExclusive: Int, predicate: (String) -> Boolean): Int {
    for (i in (startExclusive + 1) until size) {
        if (predicate(this[i])) return i
    }
    return -1
}

@Composable
internal fun RepoMonogramAvatar(
    name: String,
    size: Dp = 50.dp,
    shape: Shape = RoundedCornerShape(12.dp),
    modifier: Modifier = Modifier,
) {
    val colorHash = kotlin.math.abs(name.hashCode())
    val hue = (colorHash % 360).toFloat()
    val avatarColor = Color.hsv(hue, 0.58f, 0.72f)
    val initial = name.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(avatarColor)
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
internal fun RepoDirectoryCard(
    name: String,
    url: String,
    itemCount: Int,
    itemCountUnit: String,
    iconCandidates: List<String>,
    minHeight: Dp = 112.dp,
    contentPadding: Dp = 14.dp,
    onInspect: () -> Unit,
    onCopyUrl: () -> Unit,
    onRemove: () -> Unit,
    showCheckbox: Boolean = false,
    isChecked: Boolean = false,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val repoInteraction = remember { MutableInteractionSource() }
    val isRepoHovered by repoInteraction.collectIsHoveredAsState()
    val repoCardColor by animateColorAsState(
        when {
            isChecked -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
            isRepoHovered -> MaterialTheme.colorScheme.surfaceVariant
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
        },
        label = "repoCardBg",
    )
    val repoBorderColor by animateColorAsState(
        when {
            isChecked -> MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
            isRepoHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
        },
        label = "repoCardBorder",
    )
    var cardCopied by remember(url) { mutableStateOf(false) }

    Card(
        onClick = onInspect,
        interactionSource = repoInteraction,
        modifier = modifier
            .fillMaxWidth()
            .height(minHeight)
            .pointerHoverIcon(PointerIcon.Hand)
            .desktopInteractiveFocus(
                interactionSource = repoInteraction,
                shape = RoundedCornerShape(16.dp),
                showRing = false,
            ),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = repoCardColor),
        border = BorderStroke(1.dp, repoBorderColor),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (showCheckbox && onCheckedChange != null) {
                    Box(
                        modifier = Modifier.size(22.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = onCheckedChange,
                        )
                    }
                }
                RepoLogoAvatar(
                    name = name,
                    iconCandidates = iconCandidates,
                    size = 46.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = name,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    DesktopBadgePill(
                        text = "$itemCount $itemCountUnit",
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        contentColor = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.padding(start = 4.dp),
            ) {
                DesktopIconButton(
                    onClick = {
                        onCopyUrl()
                        cardCopied = true
                    },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = "Copy repository URL",
                        modifier = Modifier.size(16.dp),
                        tint = if (cardCopied) Color(0xFF81C784) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    )
                }
                DesktopIconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "Remove repository",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.75f),
                    )
                }
            }
        }
    }
}

private val REPO_SANDBOX_KEY_REGEX = Regex("[^a-zA-Z0-9.-]")

internal fun buildInstalledPluginKeySet(installedPlugins: List<LocalPlugin>): Set<String> {
    val set = mutableSetOf<String>()
    installedPlugins.forEach { installed ->
        val parent = installed.file.parentFile?.name ?: ""
        val cleanInstalledRepo = installed.repoName.replace(REPO_SANDBOX_KEY_REGEX, "_")
        set.add("$parent:${installed.internalName}")
        set.add("${installed.repoName}:${installed.internalName}")
        set.add("$cleanInstalledRepo:${installed.internalName}")
        set.add("internal:${installed.internalName.lowercase()}")
    }
    return set
}

internal fun isCatalogPluginInstalled(
    repoName: String,
    internalName: String,
    installedKeys: Set<String>,
): Boolean {
    val cleanRepo = repoName.replace(REPO_SANDBOX_KEY_REGEX, "_")
    return "$cleanRepo:$internalName" in installedKeys ||
        "$repoName:$internalName" in installedKeys ||
        "internal:${internalName.lowercase()}" in installedKeys
}

@Composable
internal fun ExtensionSelectionActionBar(
    totalCount: Int,
    selectedCount: Int,
    allSelected: Boolean,
    onToggleSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    selectAllLabel: String = "Select All ($totalCount)",
    modifier: Modifier = Modifier,
    leadingContent: @Composable RowScope.() -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            leadingContent()
            if (totalCount > 0) {
                DesktopOutlinedButton(
                    onClick = onToggleSelectAll,
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = if (allSelected) "Unselect All" else selectAllLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (selectedCount > 0) {
                DesktopOutlinedButton(
                    onClick = onClearSelection,
                    modifier = Modifier.height(34.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                ) {
                    Text("Clear ($selectedCount)", fontSize = 12.sp)
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = actions,
        )
    }
}
