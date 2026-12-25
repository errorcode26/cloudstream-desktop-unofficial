package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager
import com.lagradost.cloudstream3.desktop.ui.badges.CardMetadataConfig
import com.lagradost.cloudstream3.desktop.ui.badges.CardTitleSanitizer
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.ui.theme.ProviderBadgeDisplayMode
import com.lagradost.cloudstream3.fixUrlNull
import com.lagradost.common.storage.WatchHistory
import com.lagradost.player.impl.PlayerLinkHandler

internal class BoundsHolder {
    var bounds: Rect = Rect.Zero
}

@Composable
internal fun WatchHistoryLoadingOverlay(
    label: String,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier.background(Color.Black.copy(alpha = 0.68f)),
    ) {
        Column(
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.5.dp,
                color = primary,
            )
            Text(
                text = label,
                color = Color.White,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LinearProgressIndicator(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
            color = primary,
            trackColor = Color.White.copy(alpha = 0.16f),
        )
    }
}

@kotlin.OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun WatchHistoryCard(
    history: WatchHistory,
    provider: MainAPI?,
    modifier: Modifier = Modifier.width(380.dp).height(380.dp * 9f / 16f),
    isContextMenuEnabled: Boolean = true,
    providerBadgeDisplayMode: ProviderBadgeDisplayMode? = null,
    autoCleanTitles: Boolean? = null,
    isCleanMode: Boolean? = null,
    isLoading: Boolean = false,
    onRemove: () -> Unit,
    onClick: () -> Unit,
    onPlayClick: (() -> Unit)? = null,
    onReLink: (() -> Unit)? = null,
) {
    val style = LocalPosterCardStyle.current
    val uiCardOpacity = style.cardOpacity
    val shape = remember(style.roundingDp) { RoundedCornerShape(style.roundingDp.dp) }
    val isLightMode = LocalDesktopTheme.current.isLightMode

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val isActiveVisual = isHovered || (isFocused && DesktopKeyboardFocusState.isKeyboardModeActive)
    val scale by animateFloatAsState(
        targetValue = if (isActiveVisual) 1.035f else 1f,
        animationSpec = spring(stiffness = 440f, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "scale",
    )

    val progress = if (history.duration > 0) {
        if (PlayerLinkHandler.isCompleted(history.position, history.duration)) {
            1f
        } else {
            (history.position.toFloat() / history.duration.toFloat()).coerceIn(0f, 1f)
        }
    } else {
        0f
    }

    val isSeries = history.season != null || history.episode != null
    val seText = if (isSeries) {
        listOf(
            history.season?.let { "S$it" } ?: "",
            history.episode?.let { "E$it" } ?: "",
        ).filter { it.isNotBlank() }.joinToString(" ")
    } else {
        ""
    }

    val isUpNext = history.duration == 0L && history.position == 0L
    val isNewSeason = false
    val isNewEpisode = false

    val boundsHolder = remember { BoundsHolder() }
    val primary = MaterialTheme.colorScheme.primary

    val currentHistory by rememberUpdatedState(history)
    val currentProvider by rememberUpdatedState(provider)
    val currentOnRemove by rememberUpdatedState(onRemove)
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnPlayClick by rememberUpdatedState(onPlayClick)
    val currentOnReLink by rememberUpdatedState(onReLink)

    val effectiveBadgeMode = providerBadgeDisplayMode ?: style.providerBadgeDisplayMode
    val effectiveAutoClean = autoCleanTitles ?: style.autoCleanTitles
    val effectiveCleanMode = isCleanMode ?: style.isCleanMode

    val displayTitle = remember(history.showName, effectiveAutoClean, effectiveCleanMode) {
        if (effectiveAutoClean || effectiveCleanMode) {
            CardTitleSanitizer.sanitize(history.showName, autoClean = true).displayTitle
        } else {
            history.showName
        }
    }

    val pluginIconUrl = remember(provider?.name) {
        DesktopRepositoryManager.getPluginIcon(provider?.name)
    }

    val restingBorder = when {
        !style.depthStyle.restingCardEdgeEnabled -> Color.Transparent
        isLightMode -> Color.Black.copy(alpha = 0.10f)
        else -> Color.White.copy(alpha = 0.11f)
    }
    val hoverBorder = if (isLightMode) Color.Black.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.34f)
    Box(
        modifier = modifier
            .zIndex(if (isActiveVisual) 1f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isActiveVisual || style.depthStyle.restingCardEdgeEnabled) {
                        val restingThickness = style.depthStyle.edgeThicknessDp
                        val activeThickness = maxOf(restingThickness + 0.35f, 1.35f)
                        Modifier.border(
                            width = if (isActiveVisual) activeThickness.dp else restingThickness.dp,
                            color = if (isActiveVisual) hoverBorder else restingBorder,
                            shape = shape,
                        )
                    } else {
                        Modifier
                    },
                )
                .clip(shape)
                .posterDepthEffect(
                    shape = shape,
                    enabled = style.depthEffectEnabled,
                    surface = com.lagradost.cloudstream3.desktop.ui.theme.CardDepthSurface.CONTINUE_WATCHING,
                )
                .hoverable(interactionSource)
                .onGloballyPositioned { coordinates ->
                    boundsHolder.bounds = Rect(
                        offset = coordinates.positionInWindow(),
                        size = Size(coordinates.size.width.toFloat(), coordinates.size.height.toFloat()),
                    )
                }
                .desktopFocusableCard(
                    interactionSource = interactionSource,
                    shape = shape,
                    onClick = { currentOnClick() },
                    onSecondaryClick = if (isContextMenuEnabled) {
                        {
                            GlobalContextMenuState.showForWatchHistory(
                                bounds = boundsHolder.bounds,
                                history = currentHistory,
                                provider = currentProvider,
                                onRemove = currentOnRemove,
                                onClick = currentOnClick,
                                onPlayClick = currentOnPlayClick,
                                onReLink = currentOnReLink,
                            )
                        }
                    } else {
                        null
                    },
                )
                .pointerInput(isContextMenuEnabled) {
                    awaitPointerEventScope {
                        var downPos: androidx.compose.ui.geometry.Offset? = null
                        while (true) {
                            val event = awaitPointerEvent()
                            when (event.type) {
                                PointerEventType.Press -> {
                                    downPos = event.changes.firstOrNull()?.position
                                }
                                PointerEventType.Release -> {
                                    val isConsumed = event.changes.any { it.isConsumed }
                                    val upPos = event.changes.firstOrNull()?.position
                                    val hasDragged = if (downPos != null && upPos != null) {
                                        kotlin.math.hypot(upPos.x - downPos.x, upPos.y - downPos.y) > viewConfiguration.touchSlop
                                    } else {
                                        false
                                    }

                                    if (!isConsumed && !hasDragged) {
                                        if (isContextMenuEnabled && event.button == PointerButton.Secondary) {
                                            GlobalContextMenuState.showForWatchHistory(
                                                bounds = boundsHolder.bounds,
                                                history = currentHistory,
                                                provider = currentProvider,
                                                onRemove = currentOnRemove,
                                                onClick = currentOnClick,
                                                onPlayClick = currentOnPlayClick,
                                                onReLink = currentOnReLink,
                                            )
                                        } else if (event.button == PointerButton.Primary) {
                                            currentOnClick()
                                        }
                                    }
                                    downPos = null
                                }
                            }
                        }
                    }
                },
        ) {
            val rawImgUrl = provider?.fixUrlNull(history.episodeThumbnailUrl) ?: history.episodeThumbnailUrl
                ?: history.screenshotUrl
                ?: provider?.fixUrlNull(history.posterUrl) ?: history.posterUrl
            val imgUrl = remember(rawImgUrl) { com.lagradost.cloudstream3.desktop.utils.ImageUtils.enhancePosterUrl(rawImgUrl) }

            // Full-bleed background image
            if (imgUrl != null) {
                AsyncImage(
                    model = imgUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = uiCardOpacity)))
            }

            // Dark gradient scrim
            Box(
                modifier = Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.5f to Color.Black.copy(alpha = 0.25f),
                        1.0f to Color.Black.copy(alpha = 0.95f),
                    ),
                ),
            )

            // Top-left provider branding (if enabled in appearance settings)
            if (onReLink != null) {
                DesktopBadgePill(
                    text = "Source missing",
                    containerColor = Color(0xFFE65100).copy(alpha = 0.9f),
                    contentColor = Color.White,
                    border = BorderStroke(1.dp, Color(0xFFFFA726).copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(4.dp),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                )
            } else if (provider != null && !effectiveCleanMode && effectiveBadgeMode != ProviderBadgeDisplayMode.HIDDEN) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                ) {
                    when (effectiveBadgeMode) {
                        ProviderBadgeDisplayMode.HIDDEN -> {}
                        ProviderBadgeDisplayMode.ICON_ONLY -> {
                            if (pluginIconUrl != null) {
                                AsyncImage(
                                    model = pluginIconUrl,
                                    contentDescription = provider.name,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .border(0.5.dp, Color.White.copy(alpha = 0.3f), CircleShape),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(primary.copy(alpha = 0.85f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = provider.name.take(1).uppercase(),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color.White,
                                    )
                                }
                            }
                        }
                        ProviderBadgeDisplayMode.FULL_BADGE -> {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.Black.copy(alpha = 0.6f))
                                    .border(0.5.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = provider.name.uppercase(),
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.5.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // NEW EPISODE / NEW SEASON Badge Overlay
            if (isNewSeason || isNewEpisode) {
                val badgeBg = if (isNewSeason) Color(0xFFB45309) else Color(0xFF1D4ED8)
                val badgeLabel = if (isNewSeason) "NEW SEASON" else "NEW EPISODE"
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = badgeBg,
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp),
                ) {
                    Text(
                        text = badgeLabel,
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.6.sp,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.5.dp),
                    )
                }
            }

            // Bottom content: Title, Episode Name, and time left
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = displayTitle,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )

                    val isCaughtUp = progress >= 1f && isSeries
                    val timeLeftText = when {
                        isCaughtUp -> "Caught Up"
                        isNewSeason -> "New Season"
                        isNewEpisode -> "New Episode"
                        isUpNext -> "Up Next"
                        progress >= 1f -> "Completed"
                        history.duration > 0 -> {
                            val leftSeconds = maxOf(0L, history.duration - history.position)
                            val leftMins = leftSeconds / 60L
                            if (leftMins >= 60) {
                                "${leftMins / 60}h ${leftMins % 60}m left"
                            } else if (leftMins > 0) {
                                "${leftMins}m left"
                            } else {
                                "<1m left"
                            }
                        }
                        else -> "${(progress * 100).toInt()}%"
                    }

                    val statusColor = when {
                        isCaughtUp -> Color(0xFF34D399)
                        isNewSeason -> Color(0xFFF59E0B)
                        isNewEpisode -> Color(0xFF60A5FA)
                        isUpNext -> primary
                        else -> Color.White.copy(alpha = 0.85f)
                    }

                    Text(
                        text = timeLeftText,
                        color = statusColor,
                        fontSize = 11.5.sp,
                        fontWeight = if (isUpNext || isCaughtUp) FontWeight.Bold else FontWeight.SemiBold,
                    )
                }

                val seText = if (isSeries) {
                    listOf(
                        history.season?.let { "S$it" } ?: "",
                        history.episode?.let { "E$it" } ?: "",
                    ).filter { it.isNotBlank() }.joinToString(" ")
                } else {
                    ""
                }
                val epSub = buildString {
                    if (seText.isNotBlank()) append(seText)
                    val epName = history.episodeName
                    if (!epName.isNullOrBlank()) {
                        if (isNotEmpty()) append(" • ")
                        append(epName)
                    }
                }
                if (epSub.isNotBlank()) {
                    Text(
                        text = epSub,
                        color = Color.White.copy(alpha = 0.80f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Floating progress bar with padding (hidden for newly queued / up next episodes)
            if (!isUpNext && history.duration > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .height(4.dp)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
                        .background(Color.Black.copy(alpha = 0.5f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .fillMaxHeight()
                            .background(DesktopUi.Accent),
                    )
                }
            }

            if (isLoading) {
                WatchHistoryLoadingOverlay(
                    label = if (provider == null) "Loading extension…" else "Opening…",
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
    }
}

@kotlin.OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun WatchHistoryCardDetailed(
    history: com.lagradost.common.storage.WatchHistory,
    provider: MainAPI?,
    modifier: Modifier = Modifier.width(350.dp).height(115.dp),
    isContextMenuEnabled: Boolean = true,
    autoCleanTitles: Boolean? = null,
    isCleanMode: Boolean? = null,
    isLoading: Boolean = false,
    onRemove: () -> Unit,
    onClick: () -> Unit,
    onPlayClick: (() -> Unit)? = null,
    onReLink: (() -> Unit)? = null,
) {
    val style = LocalPosterCardStyle.current
    val uiCardOpacity = style.cardOpacity
    val shape = remember(style.roundingDp) { RoundedCornerShape(style.roundingDp.dp) }
    val cardShape = remember(style.roundingDp) { RoundedCornerShape(style.roundingDp.dp + 2.dp) }
    val isLightMode = LocalDesktopTheme.current.isLightMode

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val isActiveVisual = isHovered || (isFocused && DesktopKeyboardFocusState.isKeyboardModeActive)
    val scale by animateFloatAsState(
        targetValue = if (isActiveVisual) 1.03f else 1f,
        animationSpec = spring(stiffness = 440f, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "scale",
    )

    val progress = if (history.duration > 0) {
        if (PlayerLinkHandler.isCompleted(history.position, history.duration)) {
            1f
        } else {
            (history.position.toFloat() / history.duration.toFloat()).coerceIn(0f, 1f)
        }
    } else {
        0f
    }

    val isSeries = history.season != null || history.episode != null
    val seText = if (isSeries) {
        listOf(
            history.season?.let { "S$it" } ?: "",
            history.episode?.let { "E$it" } ?: "",
        ).filter { it.isNotBlank() }.joinToString(" ")
    } else {
        ""
    }

    val isUpNext = history.duration == 0L && history.position == 0L
    val isNewSeason = false
    val isNewEpisode = false

    val boundsHolder = remember { BoundsHolder() }
    val primary = MaterialTheme.colorScheme.primary
    val backgroundColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = uiCardOpacity)

    val currentHistory by rememberUpdatedState(history)
    val currentProvider by rememberUpdatedState(provider)
    val currentOnRemove by rememberUpdatedState(onRemove)
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnPlayClick by rememberUpdatedState(onPlayClick)
    val currentOnReLink by rememberUpdatedState(onReLink)

    val effectiveAutoClean = autoCleanTitles
        ?: CardMetadataConfig.autoCleanTitles.collectAsState().value
    val effectiveCleanMode = isCleanMode
        ?: AppearanceConfig.cleanModeEnabled.collectAsState().value

    val displayTitle = remember(history.showName, effectiveAutoClean, effectiveCleanMode) {
        if (effectiveAutoClean || effectiveCleanMode) {
            CardTitleSanitizer.sanitize(history.showName, autoClean = true).displayTitle
        } else {
            history.showName
        }
    }

    val restingDetailedBorder = when {
        !style.depthStyle.restingCardEdgeEnabled -> Color.Transparent
        isLightMode -> Color.Black.copy(alpha = 0.10f)
        else -> Color.White.copy(alpha = 0.11f)
    }
    val hoverDetailedBorder = if (isLightMode) Color.Black.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.34f)
    Box(
        modifier = modifier
            .zIndex(if (isActiveVisual) 1f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isActiveVisual || style.depthStyle.restingCardEdgeEnabled) {
                        val restingThickness = style.depthStyle.edgeThicknessDp
                        val activeThickness = maxOf(restingThickness + 0.35f, 1.35f)
                        Modifier.border(
                            width = if (isActiveVisual) activeThickness.dp else restingThickness.dp,
                            color = if (isActiveVisual) hoverDetailedBorder else restingDetailedBorder,
                            shape = cardShape,
                        )
                    } else {
                        Modifier
                    },
                )
                .clip(cardShape)
                .background(backgroundColor)
                .hoverable(interactionSource)
                .onGloballyPositioned { coordinates ->
                    boundsHolder.bounds = Rect(
                        offset = coordinates.positionInWindow(),
                        size = Size(coordinates.size.width.toFloat(), coordinates.size.height.toFloat()),
                    )
                }
                .desktopFocusableCard(
                    interactionSource = interactionSource,
                    shape = cardShape,
                    onClick = { currentOnClick() },
                    onSecondaryClick = if (isContextMenuEnabled) {
                        {
                            GlobalContextMenuState.showForWatchHistory(
                                bounds = boundsHolder.bounds,
                                history = currentHistory,
                                provider = currentProvider,
                                onRemove = currentOnRemove,
                                onClick = currentOnClick,
                                onPlayClick = currentOnPlayClick,
                                onReLink = currentOnReLink,
                            )
                        }
                    } else {
                        null
                    },
                )
                .pointerInput(isContextMenuEnabled) {
                    awaitPointerEventScope {
                        var downPos: androidx.compose.ui.geometry.Offset? = null
                        while (true) {
                            val event = awaitPointerEvent()
                            when (event.type) {
                                PointerEventType.Press -> {
                                    downPos = event.changes.firstOrNull()?.position
                                }
                                PointerEventType.Release -> {
                                    val isConsumed = event.changes.any { it.isConsumed }
                                    val upPos = event.changes.firstOrNull()?.position
                                    val hasDragged = if (downPos != null && upPos != null) {
                                        kotlin.math.hypot(upPos.x - downPos.x, upPos.y - downPos.y) > viewConfiguration.touchSlop
                                    } else {
                                        false
                                    }

                                    if (!isConsumed && !hasDragged) {
                                        if (isContextMenuEnabled && event.button == PointerButton.Secondary) {
                                            GlobalContextMenuState.showForWatchHistory(
                                                bounds = boundsHolder.bounds,
                                                history = currentHistory,
                                                provider = currentProvider,
                                                onRemove = currentOnRemove,
                                                onClick = currentOnClick,
                                                onPlayClick = currentOnPlayClick,
                                                onReLink = currentOnReLink,
                                            )
                                        } else if (event.button == PointerButton.Primary) {
                                            currentOnClick()
                                        }
                                    }
                                    downPos = null
                                }
                            }
                        }
                    }
                },
        ) {
            // Left: 16:9 Landscape Still
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .aspectRatio(16f / 9f)
                    .clip(shape)
                    .posterDepthEffect(
                        shape = shape,
                        enabled = style.depthEffectEnabled,
                        surface = com.lagradost.cloudstream3.desktop.ui.theme.CardDepthSurface.CONTINUE_WATCHING,
                    ),
            ) {
                val rawImgUrl = provider?.fixUrlNull(history.episodeThumbnailUrl) ?: history.episodeThumbnailUrl
                    ?: history.screenshotUrl
                    ?: provider?.fixUrlNull(history.posterUrl) ?: history.posterUrl
                val imgUrl = remember(rawImgUrl) { com.lagradost.cloudstream3.desktop.utils.ImageUtils.enhancePosterUrl(rawImgUrl) }

                if (imgUrl != null) {
                    AsyncImage(
                        model = imgUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)))
                }

                // Dark gradient
                Box(
                    modifier = Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.6f to Color.Black.copy(alpha = 0.3f),
                            1.0f to Color.Black.copy(alpha = 0.9f),
                        ),
                    ),
                )

                // NEW EPISODE / NEW SEASON Badge Overlay
                if (isNewSeason || isNewEpisode) {
                    val badgeBg = if (isNewSeason) Color(0xFFB45309) else Color(0xFF1D4ED8)
                    val badgeLabel = if (isNewSeason) "NEW SEASON" else "NEW EPISODE"
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = badgeBg,
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp),
                    ) {
                        Text(
                            text = badgeLabel,
                            color = Color.White,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.6.sp,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                }

                // Floating progress bar above bottom edge of thumbnail
                if (!isUpNext && history.duration > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.Black.copy(alpha = 0.6f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(2.dp))
                                .background(primary),
                        )
                    }
                }
            }

            // Right: Content Details & Synopsis
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                val epHeader = remember(seText, history.episodeName) {
                    buildString {
                        if (seText.isNotBlank()) append(seText)
                        val epName = history.episodeName
                        if (!epName.isNullOrBlank()) {
                            if (isNotEmpty()) append(" • ")
                            append(epName)
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (onReLink != null) {
                        Text("Source missing", color = MaterialTheme.colorScheme.error, fontSize = 10.sp)
                    }
                    // Show Title Row
                    Text(
                        text = displayTitle,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = Color.White,
                        maxLines = if (epHeader.isNotBlank()) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // Episode Title
                    if (epHeader.isNotBlank()) {
                        Text(
                            text = epHeader,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Bottom: Time Remaining
                val timeLeftText = when {
                    isNewSeason -> "New Season"
                    isNewEpisode -> "New Episode"
                    isUpNext -> "Up Next"
                    progress >= 1f -> "Completed"
                    history.duration > 0 -> {
                        val leftSeconds = maxOf(0L, history.duration - history.position)
                        val leftMins = leftSeconds / 60L
                        if (leftMins >= 60) {
                            "${leftMins / 60}h ${leftMins % 60}m left"
                        } else if (leftMins > 0) {
                            "${leftMins}m left"
                        } else {
                            "<1m left"
                        }
                    }
                    else -> null
                }

                if (timeLeftText != null) {
                    val statusColor = when {
                        isNewSeason -> Color(0xFFF59E0B)
                        isNewEpisode -> Color(0xFF60A5FA)
                        isUpNext -> primary
                        else -> Color.White.copy(alpha = 0.75f)
                    }

                    Text(
                        text = timeLeftText,
                        fontSize = 11.sp,
                        fontWeight = if (isUpNext) FontWeight.Bold else FontWeight.Medium,
                        color = statusColor,
                    )
                }
            }
        }
        if (isLoading) {
            WatchHistoryLoadingOverlay(
                label = if (provider == null) "Loading extension…" else "Opening…",
                modifier = Modifier.matchParentSize().clip(cardShape),
            )
        }
    }
}
