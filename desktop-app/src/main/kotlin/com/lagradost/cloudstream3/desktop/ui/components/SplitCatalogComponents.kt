package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import kotlinx.coroutines.delay

@Composable
fun SplitCatalogLayout(
    modifier: Modifier = Modifier,
    sidebarWidth: Dp = 415.dp,
    splitBreakpoint: Dp = 900.dp,
    sidebarContent: @Composable (isScrollable: Boolean) -> Unit,
    catalogContent: @Composable () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
    ) {
        if (maxWidth >= splitBreakpoint) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(sidebarWidth)
                        .fillMaxHeight(),
                ) {
                    sidebarContent(true)
                }

                VerticalDivider(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(vertical = 12.dp),
                    color = if (theme.isLightMode) {
                        theme.Divider.copy(alpha = 0.55f)
                    } else {
                        Color.White.copy(alpha = 0.08f)
                    },
                    thickness = 1.dp,
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    catalogContent()
                }
            }
        } else {
            val compactScrollState = rememberScrollState()
            val catalogViewportHeight = if (constraints.hasBoundedHeight) maxHeight else 640.dp
            Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .desktopDragScroll(compactScrollState, Orientation.Vertical)
                        .verticalScroll(compactScrollState)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    sidebarContent(false)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(catalogViewportHeight),
                    ) {
                        catalogContent()
                    }
                }
                DesktopVerticalScrollbar(
                    scrollState = compactScrollState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
fun SplitSidebarScrollPane(
    isScrollable: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    val theme = LocalDesktopTheme.current
    val scrollbarInteractionSource = remember { MutableInteractionSource() }
    val isScrollbarHovered by scrollbarInteractionSource.collectIsHoveredAsState()
    val isScrolling = scrollState.isScrollInProgress
    var isScrollbarVisible by remember { mutableStateOf(false) }

    LaunchedEffect(isScrolling, isScrollbarHovered) {
        if (isScrolling || isScrollbarHovered) {
            isScrollbarVisible = true
        } else {
            delay(1000)
            isScrollbarVisible = false
        }
    }

    val scrollbarAlpha by animateFloatAsState(
        targetValue = if (isScrollbarVisible) 1f else 0f,
        animationSpec = tween(durationMillis = 250),
        label = "split_sidebar_scrollbar_alpha",
    )

    Box(modifier = modifier) {
        val scrollingModifier = if (isScrollable) {
            Modifier
                .graphicsLayer {
                    compositingStrategy = if (scrollState.canScrollForward) {
                        CompositingStrategy.Offscreen
                    } else {
                        CompositingStrategy.Auto
                    }
                }
                .drawWithCache {
                    val fadeHeight = minOf(56.dp.toPx(), size.height / 3f)
                    val fadeStart = size.height - fadeHeight
                    val fade = Brush.verticalGradient(
                        colors = listOf(Color.Black, Color.Transparent),
                        startY = fadeStart,
                        endY = size.height,
                    )
                    onDrawWithContent {
                        drawContent()
                        if (scrollState.canScrollForward && fadeHeight > 0f) {
                            drawRect(brush = fade, blendMode = BlendMode.DstIn)
                        }
                    }
                }
                .desktopDragScroll(scrollState, Orientation.Vertical)
                .verticalScroll(scrollState)
        } else {
            Modifier
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(scrollingModifier)
                .padding(end = if (isScrollable) 14.dp else 0.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )

        if (isScrollable) {
            DesktopVerticalScrollbar(
                scrollState = scrollState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(vertical = 6.dp)
                    .graphicsLayer { alpha = scrollbarAlpha }
                    .hoverable(scrollbarInteractionSource),
                style = defaultScrollbarStyle().copy(
                    thickness = 5.dp,
                    shape = RoundedCornerShape(2.5.dp),
                    unhoverColor = if (theme.isLightMode) {
                        theme.TextMuted.copy(alpha = 0.45f)
                    } else {
                        Color.White.copy(alpha = 0.35f)
                    },
                    hoverColor = theme.Accent,
                ),
            )
        }
    }
}

@Composable
fun SplitSidebarDivider(
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    HorizontalDivider(
        modifier = modifier.fillMaxWidth(),
        color = if (theme.isLightMode) {
            theme.Divider.copy(alpha = 0.55f)
        } else {
            Color.White.copy(alpha = 0.08f)
        },
        thickness = 1.dp,
    )
}

@Composable
fun SplitSidebarDetailRow(
    label: String,
    value: String,
) {
    val theme = LocalDesktopTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = theme.TextMuted.copy(alpha = 0.65f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Normal),
            color = theme.TextPrimary,
        )
    }
}

@Composable
fun SplitCatalogSectionHeader(
    title: String,
    totalCount: Int,
    modifier: Modifier = Modifier,
    tabs: @Composable RowScope.() -> Unit,
) {
    val theme = LocalDesktopTheme.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = theme.TextPrimary,
            )
            DesktopBadgePill(
                text = "$totalCount titles",
                containerColor = if (theme.isLightMode) {
                    theme.Divider.copy(alpha = 0.32f)
                } else {
                    Color.White.copy(alpha = 0.08f)
                },
                contentColor = theme.TextMuted,
                shape = RoundedCornerShape(8.dp),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = tabs,
        )
    }
}

@Composable
fun SplitCategoryTabPill(
    title: String,
    count: Int,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val baseBg = if (theme.isLightMode) theme.SurfaceCard else Color.White.copy(alpha = 0.05f)
    val baseBorder = if (theme.isLightMode) theme.Divider.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.08f)

    val pillBg by animateColorAsState(
        targetValue = if (isSelected) theme.Accent else baseBg,
        animationSpec = tween(180),
        label = "splitTabBg",
    )
    val pillBorder by animateColorAsState(
        targetValue = if (isSelected) theme.Accent else baseBorder,
        animationSpec = tween(180),
        label = "splitTabBorder",
    )
    val textColor by animateColorAsState(
        targetValue = if (isSelected) Color.White else theme.TextPrimary,
        animationSpec = tween(180),
        label = "splitTabText",
    )

    val chipInteraction = remember { MutableInteractionSource() }
    val pillShape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.compact
    Surface(
        onClick = onClick,
        interactionSource = chipInteraction,
        shape = pillShape,
        color = pillBg,
        border = BorderStroke(1.dp, pillBorder),
        modifier = Modifier.desktopInteractiveFocus(interactionSource = chipInteraction, shape = pillShape),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium),
                color = textColor,
                maxLines = 1,
                softWrap = false,
            )
            DesktopCountPill(
                count = count,
                containerColor = if (isSelected) {
                    Color.White.copy(alpha = 0.25f)
                } else if (theme.isLightMode) {
                    theme.Divider.copy(alpha = 0.35f)
                } else {
                    Color.White.copy(alpha = 0.08f)
                },
                contentColor = if (isSelected) Color.White else theme.TextMuted,
                shape = CircleShape,
                style = MaterialTheme.typography.labelSmall,
                contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
fun SplitCatalogPosterCard(
    title: String,
    posterUrl: String?,
    fallbackIcon: ImageVector,
    topStartBadge: String?,
    rating: Double?,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val isActiveVisual = isHovered || isFocused
    val cardShape = RoundedCornerShape(12.dp)

    val scale by animateFloatAsState(
        targetValue = if (isActiveVisual) 1.03f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "splitCatalogCardScale",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .hoverable(interactionSource)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = cardShape, showRing = false)
            .clickable(interactionSource = interactionSource, indication = null) { onClick() },
    ) {
        val depthStyle = LocalCardDepthStyle.current
        Surface(
            shape = cardShape,
            color = if (theme.isLightMode) theme.SurfaceCard else Color(0xFF141416),
            border = if (isActiveVisual || depthStyle.restingCardEdgeEnabled) {
                BorderStroke(
                    if (isActiveVisual) 1.25.dp else 1.dp,
                    when {
                        isActiveVisual -> theme.Accent.copy(alpha = 0.80f)
                        theme.isLightMode -> theme.Divider
                        else -> Color.White.copy(alpha = 0.08f)
                    },
                )
            } else {
                null
            },
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .posterDepthEffect(shape = cardShape)
                .desktopFocusRing(isFocused = isFocused, shape = cardShape),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (!posterUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = posterUrl,
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(if (theme.isLightMode) theme.SurfaceElevated else Color(0xFF181818)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = fallbackIcon,
                            contentDescription = null,
                            tint = theme.TextMuted.copy(alpha = 0.45f),
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }

                if (!topStartBadge.isNullOrBlank()) {
                    DesktopBadgePill(
                        text = topStartBadge,
                        containerColor = Color.Black.copy(alpha = 0.75f),
                        contentColor = Color.White,
                        fontWeight = FontWeight.Bold,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp),
                    )
                }

                if (rating != null && rating > 0) {
                    DesktopBadgePill(
                        text = String.format(java.util.Locale.US, "%.1f", rating),
                        containerColor = Color.Black.copy(alpha = 0.75f),
                        contentColor = Color.White,
                        fontWeight = FontWeight.Bold,
                        leadingIcon = Icons.Default.Star,
                        leadingIconSize = 12.dp,
                        leadingIconTint = Color(0xFFFFC107),
                        itemSpacing = 3.dp,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (isActiveVisual) theme.Accent else theme.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = theme.TextMuted.copy(alpha = 0.75f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
