package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.DockPosition
import com.lagradost.cloudstream3.desktop.ui.LocalIsUiForegroundActive
import com.lagradost.cloudstream3.desktop.ui.LocalSafeArea
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.ui.theme.HeroBannerStyle

private data class ShimmerPalette(
    val baseColor: Color,
    val highlightColor: Color,
    val borderColor: Color,
    val containerColor: Color,
)

@Composable
private fun rememberShimmerPalette(alphaMultiplier: Float = 1f): ShimmerPalette {
    val theme = LocalDesktopTheme.current
    val factor = alphaMultiplier.coerceIn(0.15f, 1.5f)
    return remember(theme.isLightMode, theme.isAmoled, theme.Divider, theme.SurfaceCard, factor) {
        when {
            theme.isLightMode -> ShimmerPalette(
                baseColor = Color(0xFF0F172A).copy(alpha = (0.075f * factor).coerceIn(0f, 1f)),
                highlightColor = Color.White.copy(alpha = (0.62f * factor).coerceIn(0f, 1f)),
                borderColor = theme.Divider.copy(alpha = 0.45f),
                containerColor = theme.SurfaceCard.copy(alpha = 0.72f),
            )
            theme.isAmoled -> ShimmerPalette(
                baseColor = Color.White.copy(alpha = (0.045f * factor).coerceIn(0f, 1f)),
                highlightColor = Color.White.copy(alpha = (0.115f * factor).coerceIn(0f, 1f)),
                borderColor = Color.White.copy(alpha = 0.08f),
                containerColor = Color.White.copy(alpha = 0.025f),
            )
            else -> ShimmerPalette(
                baseColor = Color.White.copy(alpha = (0.065f * factor).coerceIn(0f, 1f)),
                highlightColor = Color.White.copy(alpha = (0.155f * factor).coerceIn(0f, 1f)),
                borderColor = Color.White.copy(alpha = 0.09f),
                containerColor = Color.White.copy(alpha = 0.03f),
            )
        }
    }
}

fun Modifier.shimmerBackground(): Modifier = shimmerBackground(alphaMultiplier = 1f)

fun Modifier.shimmerBackground(alphaMultiplier: Float): Modifier = composed {
    val isForegroundActive = LocalIsUiForegroundActive.current
    val performanceMode by AppearanceConfig.performanceModeEnabled.collectAsState()
    val palette = rememberShimmerPalette(alphaMultiplier)

    if (!isForegroundActive || performanceMode) {
        return@composed this.background(palette.baseColor)
    }

    val transition = rememberInfiniteTransition(label = "DesktopShimmerSweep")
    val progress = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1350, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "DesktopShimmerProgress",
    )
    val colors = remember(palette.baseColor, palette.highlightColor) {
        listOf(
            palette.baseColor,
            palette.baseColor,
            palette.highlightColor,
            palette.baseColor,
            palette.baseColor,
        )
    }

    this.drawBehind {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@drawBehind
        val t = progress.value
        val bandWidth = (w * 0.58f).coerceIn(110f, 520f)
        val travel = w + (h * 0.35f) + bandWidth * 2f
        val startX = -bandWidth + (travel * t)
        drawRect(
            brush = Brush.linearGradient(
                colors = colors,
                start = Offset(startX, 0f),
                end = Offset(startX + bandWidth, h * 0.35f),
            ),
        )
    }
}

@Composable
fun DesktopLoadingIndicator(
    label: String? = null,
    size: Dp = 34.dp,
    strokeWidth: Dp = 2.8.dp,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
            modifier = Modifier.size(size),
            strokeWidth = strokeWidth,
        )
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = theme.TextMuted,
            )
        }
    }
}

@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(8.dp),
    showBorder: Boolean = true,
    alphaMultiplier: Float = 1f,
) {
    val palette = rememberShimmerPalette(alphaMultiplier)
    Box(
        modifier = modifier
            .clip(shape)
            .shimmerBackground(alphaMultiplier)
            .then(if (showBorder) Modifier.border(0.75.dp, palette.borderColor, shape) else Modifier),
    )
}

@Composable
fun SkeletonPosterCard(
    modifier: Modifier = Modifier,
    aspectRatio: Float = 2f / 3f,
    showTitleLine: Boolean = true,
    showSubtitleLine: Boolean = false,
    cornerRadiusDp: Dp? = null,
) {
    val posterRoundingDp by AppearanceConfig.posterRoundingDp.collectAsState()
    val effectiveCorner = cornerRadiusDp ?: posterRoundingDp.dp
    val cardShape = RoundedCornerShape(effectiveCorner)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ShimmerBox(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio),
            shape = cardShape,
            showBorder = true,
        )
        if (showTitleLine) {
            ShimmerBox(
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .height(13.dp),
                shape = RoundedCornerShape(4.dp),
                showBorder = false,
                alphaMultiplier = 0.85f,
            )
        }
        if (showSubtitleLine) {
            ShimmerBox(
                modifier = Modifier
                    .fillMaxWidth(0.46f)
                    .height(11.dp),
                shape = RoundedCornerShape(4.dp),
                showBorder = false,
                alphaMultiplier = 0.7f,
            )
        }
    }
}

@Composable
fun SkeletonShelfRow(
    title: String? = null,
    showHeader: Boolean = true,
    headerWidth: Dp = 176.dp,
    aspectRatio: Float = 2f / 3f,
    startPadding: Dp = 0.dp,
    endPadding: Dp = 0.dp,
    spacing: Dp? = null,
    showTitleLines: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
    val homeSpacingDp by AppearanceConfig.homeSpacingDp.collectAsState()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = startPadding, end = endPadding),
    ) {
        val isCompact = maxWidth < 600.dp
        val effectiveSpacing = spacing ?: (if (isCompact) 8.dp else homeSpacingDp.dp)
        val baseWidth = when {
            isCompact && aspectRatio > 1.2f -> 160.dp
            isCompact -> 115.dp
            aspectRatio > 1.2f -> (posterWidthDp.dp * 1.45f)
            else -> posterWidthDp.dp
        }
        val netWidth = (maxWidth - 20.dp).coerceAtLeast(120.dp)
        val exactColumns = (netWidth + effectiveSpacing) / (baseWidth + effectiveSpacing)
        val columns = if (isCompact) 3 else exactColumns.toInt().coerceAtLeast(1)
        val itemWidth = if (isCompact) {
            baseWidth
        } else {
            (((netWidth + effectiveSpacing) / columns) - effectiveSpacing).coerceAtLeast(96.dp)
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            if (showHeader) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (!title.isNullOrBlank()) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = theme.TextPrimary,
                        )
                    } else {
                        ShimmerBox(
                            modifier = Modifier
                                .width(headerWidth)
                                .height(20.dp),
                            shape = RoundedCornerShape(6.dp),
                            showBorder = false,
                        )
                    }
                    ShimmerBox(
                        modifier = Modifier
                            .width(64.dp)
                            .height(14.dp),
                        shape = RoundedCornerShape(6.dp),
                        showBorder = false,
                        alphaMultiplier = 0.75f,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(effectiveSpacing),
            ) {
                repeat(columns) {
                    SkeletonPosterCard(
                        aspectRatio = aspectRatio,
                        showTitleLine = showTitleLines,
                        modifier = Modifier.width(itemWidth),
                    )
                }
            }
        }
    }
}

@Composable
fun SkeletonPosterGrid(
    itemCount: Int = 18,
    minItemSize: Dp? = null,
    aspectRatio: Float = 2f / 3f,
    horizontalSpacing: Dp? = null,
    verticalSpacing: Dp? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    showTitleLines: Boolean = true,
    showSubtitleLines: Boolean = false,
    showHeaderBar: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
    val homeSpacingDp by AppearanceConfig.homeSpacingDp.collectAsState()
    val homeVerticalSpacingDp by AppearanceConfig.homeVerticalSpacingDp.collectAsState()
    val effectiveMinSize = minItemSize ?: if (aspectRatio > 1.2f) (posterWidthDp.dp * 1.45f) else posterWidthDp.dp
    val effectiveHSpacing = horizontalSpacing ?: homeSpacingDp.dp
    val effectiveVSpacing = verticalSpacing ?: (if (homeVerticalSpacingDp > 0) homeVerticalSpacingDp.dp else 16.dp)

    Column(modifier = modifier.fillMaxSize()) {
        if (showHeaderBar) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding)
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ShimmerBox(
                    modifier = Modifier.width(180.dp).height(24.dp),
                    shape = RoundedCornerShape(6.dp),
                    showBorder = false,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(3) {
                        ShimmerBox(
                            modifier = Modifier.width(72.dp).height(30.dp),
                            shape = RoundedCornerShape(8.dp),
                        )
                    }
                }
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = effectiveMinSize),
            userScrollEnabled = false,
            contentPadding = if (showHeaderBar) {
                val dir = LocalLayoutDirection.current
                PaddingValues(
                    start = contentPadding.calculateStartPadding(dir),
                    end = contentPadding.calculateEndPadding(dir),
                    bottom = contentPadding.calculateBottomPadding(),
                )
            } else {
                contentPadding
            },
            horizontalArrangement = Arrangement.spacedBy(effectiveHSpacing),
            verticalArrangement = Arrangement.spacedBy(effectiveVSpacing),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(itemCount) {
                SkeletonPosterCard(
                    aspectRatio = aspectRatio,
                    showTitleLine = showTitleLines,
                    showSubtitleLine = showSubtitleLines,
                )
            }
        }
    }
}

@Composable
fun SkeletonCardGrid(
    itemCount: Int = 9,
    minCardWidth: Dp = 280.dp,
    cardHeight: Dp = 132.dp,
    spacing: Dp = 14.dp,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val palette = rememberShimmerPalette()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = minCardWidth),
        userScrollEnabled = false,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalArrangement = Arrangement.spacedBy(spacing),
        modifier = modifier.fillMaxSize(),
    ) {
        items(itemCount) {
            Surface(
                modifier = Modifier.fillMaxWidth().height(cardHeight),
                shape = RoundedCornerShape(14.dp),
                color = palette.containerColor,
                border = BorderStroke(1.dp, palette.borderColor),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    ShimmerBox(
                        modifier = Modifier.size(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ShimmerBox(
                            modifier = Modifier.fillMaxWidth(0.62f).height(16.dp),
                            shape = RoundedCornerShape(4.dp),
                            showBorder = false,
                        )
                        ShimmerBox(
                            modifier = Modifier.fillMaxWidth(0.88f).height(12.dp),
                            shape = RoundedCornerShape(4.dp),
                            showBorder = false,
                            alphaMultiplier = 0.78f,
                        )
                        ShimmerBox(
                            modifier = Modifier.width(86.dp).height(20.dp),
                            shape = RoundedCornerShape(6.dp),
                            showBorder = false,
                            alphaMultiplier = 0.7f,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SkeletonMediaList(
    rowCount: Int = 8,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val palette = rememberShimmerPalette()
    Column(
        modifier = modifier.fillMaxSize().padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(rowCount) {
            Surface(
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(10.dp),
                color = palette.containerColor,
                border = BorderStroke(0.75.dp, palette.borderColor),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ShimmerBox(
                            modifier = Modifier.fillMaxWidth(0.42f).height(14.dp),
                            shape = RoundedCornerShape(4.dp),
                            showBorder = false,
                        )
                        ShimmerBox(
                            modifier = Modifier.fillMaxWidth(0.24f).height(10.dp),
                            shape = RoundedCornerShape(4.dp),
                            showBorder = false,
                            alphaMultiplier = 0.75f,
                        )
                    }
                    ShimmerBox(
                        modifier = Modifier.size(30.dp),
                        shape = RoundedCornerShape(8.dp),
                        showBorder = false,
                        alphaMultiplier = 0.75f,
                    )
                }
            }
        }
    }
}

@Composable
fun SkeletonHeroSpotlight(
    modifier: Modifier = Modifier,
) {
    val windowInfo = LocalWindowInfo.current
    val density = LocalDensity.current
    val safeArea = LocalSafeArea.current
    val layoutDirection = LocalLayoutDirection.current
    val heroBannerStyle by AppearanceConfig.heroBannerStyle.collectAsState()
    val dockPosition by AppearanceConfig.dockPosition.collectAsState()
    val palette = rememberShimmerPalette()

    val rawWidth = with(density) { windowInfo.containerSize.width.toDp() }
    val isWindowCompact = rawWidth < 600.dp
    val isCardsCarousel = heroBannerStyle == HeroBannerStyle.CARDS_CAROUSEL

    val dynamicHeight = when {
        isCardsCarousel && isWindowCompact -> 290.dp
        isCardsCarousel -> 380.dp
        isWindowCompact -> 430.dp
        else -> with(density) { (windowInfo.containerSize.height * 0.78f).toDp() }.coerceIn(400.dp, 760.dp)
    }

    val safeStart = safeArea.calculateStartPadding(layoutDirection)
    val safeEnd = safeArea.calculateEndPadding(layoutDirection)
    val paddingStart = when {
        isWindowCompact -> 16.dp
        safeStart > 24.dp -> safeStart + 12.dp
        dockPosition == DockPosition.LEFT -> 98.dp
        else -> 32.dp
    }
    val paddingEnd = when {
        isWindowCompact -> 16.dp
        safeEnd > 24.dp -> safeEnd + 12.dp
        dockPosition == DockPosition.RIGHT -> 98.dp
        else -> 32.dp
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isCardsCarousel) {
                    Modifier.padding(start = paddingStart, end = paddingEnd)
                } else {
                    Modifier
                },
            )
            .height(dynamicHeight),
        shape = if (isCardsCarousel) RoundedCornerShape(18.dp) else RoundedCornerShape(0.dp),
        color = palette.containerColor,
        border = if (isCardsCarousel) BorderStroke(1.dp, palette.borderColor) else null,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomStart,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (isCardsCarousel) 28.dp else paddingStart,
                        end = if (isCardsCarousel) 28.dp else paddingEnd,
                        bottom = if (isWindowCompact) 20.dp else 44.dp,
                        top = 24.dp,
                    ),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(if (isWindowCompact) 1f else 0.52f),
                ) {
                    ShimmerBox(
                        modifier = Modifier
                            .width(if (isWindowCompact) 190.dp else 320.dp)
                            .height(if (isWindowCompact) 34.dp else 48.dp),
                        shape = RoundedCornerShape(10.dp),
                        showBorder = false,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ShimmerBox(modifier = Modifier.width(48.dp).height(18.dp), shape = RoundedCornerShape(6.dp), showBorder = false)
                        ShimmerBox(modifier = Modifier.width(64.dp).height(18.dp), shape = RoundedCornerShape(6.dp), showBorder = false)
                        ShimmerBox(modifier = Modifier.width(56.dp).height(18.dp), shape = RoundedCornerShape(6.dp), showBorder = false)
                    }
                    Spacer(Modifier.height(10.dp))
                    ShimmerBox(
                        modifier = Modifier.fillMaxWidth(0.92f).height(14.dp),
                        shape = RoundedCornerShape(4.dp),
                        showBorder = false,
                        alphaMultiplier = 0.82f,
                    )
                    Spacer(Modifier.height(6.dp))
                    ShimmerBox(
                        modifier = Modifier.fillMaxWidth(0.68f).height(14.dp),
                        shape = RoundedCornerShape(4.dp),
                        showBorder = false,
                        alphaMultiplier = 0.72f,
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = if (isWindowCompact) Modifier.fillMaxWidth() else Modifier,
                    ) {
                        ShimmerBox(
                            modifier = Modifier
                                .height(if (isWindowCompact) 44.dp else 50.dp)
                                .then(if (isWindowCompact) Modifier.weight(1f) else Modifier.width(172.dp)),
                            shape = RoundedCornerShape(12.dp),
                        )
                        ShimmerBox(
                            modifier = Modifier
                                .height(if (isWindowCompact) 44.dp else 50.dp)
                                .then(if (isWindowCompact) Modifier.weight(1f) else Modifier.width(136.dp)),
                            shape = RoundedCornerShape(12.dp),
                        )
                    }
                }

                if (!isWindowCompact && !isCardsCarousel) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(5) { idx ->
                            ShimmerBox(
                                modifier = Modifier
                                    .width(if (idx == 0) 20.dp else 7.dp)
                                    .height(7.dp),
                                shape = CircleShape,
                                showBorder = false,
                                alphaMultiplier = if (idx == 0) 1.1f else 0.65f,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SkeletonSplitMediaCatalog(
    sidebarWidth: Dp = 415.dp,
    portraitAspectRatio: Float = 2f / 3f,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    Row(
        modifier = modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Column(
            modifier = Modifier
                .width(sidebarWidth)
                .fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ShimmerBox(
                modifier = if (portraitAspectRatio > 1f) {
                    Modifier.fillMaxWidth().height(160.dp)
                } else {
                    Modifier.width(196.dp).aspectRatio(portraitAspectRatio)
                },
                shape = RoundedCornerShape(16.dp),
            )
            Spacer(Modifier.height(18.dp))
            ShimmerBox(
                modifier = Modifier.width(210.dp).height(26.dp),
                shape = RoundedCornerShape(6.dp),
                showBorder = false,
            )
            Spacer(Modifier.height(8.dp))
            ShimmerBox(
                modifier = Modifier.width(110.dp).height(22.dp),
                shape = RoundedCornerShape(12.dp),
                showBorder = false,
                alphaMultiplier = 0.8f,
            )
            Spacer(Modifier.height(20.dp))
            HorizontalDivider(color = theme.Divider.copy(alpha = 0.45f))
            Spacer(Modifier.height(18.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                repeat(3) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        ShimmerBox(
                            modifier = Modifier.width(84.dp).height(11.dp),
                            shape = RoundedCornerShape(3.dp),
                            showBorder = false,
                            alphaMultiplier = 0.7f,
                        )
                        ShimmerBox(
                            modifier = Modifier.width(150.dp).height(14.dp),
                            shape = RoundedCornerShape(4.dp),
                            showBorder = false,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                ShimmerBox(
                    modifier = Modifier.fillMaxWidth(0.95f).height(12.dp),
                    shape = RoundedCornerShape(4.dp),
                    showBorder = false,
                    alphaMultiplier = 0.8f,
                )
                ShimmerBox(
                    modifier = Modifier.fillMaxWidth(0.84f).height(12.dp),
                    shape = RoundedCornerShape(4.dp),
                    showBorder = false,
                    alphaMultiplier = 0.72f,
                )
                ShimmerBox(
                    modifier = Modifier.fillMaxWidth(0.62f).height(12.dp),
                    shape = RoundedCornerShape(4.dp),
                    showBorder = false,
                    alphaMultiplier = 0.65f,
                )
            }
        }

        VerticalDivider(
            color = theme.Divider.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxHeight().padding(vertical = 8.dp),
        )

        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            SkeletonPosterGrid(
                itemCount = 12,
                minItemSize = 155.dp,
                horizontalSpacing = 16.dp,
                verticalSpacing = 20.dp,
                showHeaderBar = true,
                showTitleLines = true,
            )
        }
    }
}
