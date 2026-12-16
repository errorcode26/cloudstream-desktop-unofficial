package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.crossfade
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.desktop.ui.components.CardBoundsHolder
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.LocalCardDepthStyle
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopFocusableCard
import com.lagradost.cloudstream3.desktop.ui.components.posterDepthEffect
import com.lagradost.cloudstream3.desktop.ui.components.shimmerBackground
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.common.storage.WatchHistory

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun EpisodeListItem(
    ep: Episode,
    isLatest: Boolean,
    history: WatchHistory?,
    provider: MainAPI,
    data: LoadResponse,
    uiState: com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiState?,
    isAntiSpoiler: Boolean = false,
    showTrackerIndicators: Boolean = true,
    thumbnailVersion: Int = 0,
    lockUnreleasedEpisodes: Boolean = true,
    uiCardOpacity: Float = 0.65f,
    modifier: Modifier = Modifier,
    enableDownloadButtons: Boolean = false,
    isContextMenuEnabled: Boolean = true,
    onPlay: (Episode) -> Unit,
    onDownload: ((Episode) -> Unit)? = null,
    onToggleWatched: (Episode, Boolean) -> Unit,
    onRemoveEpisodeWatched: (Episode) -> Unit,
    onMarkPreviousWatched: ((Episode) -> Unit)? = null,
    onSyncEpisodeToTracker: ((String, Episode) -> Unit)? = null,
    onRateEpisode: ((Episode, Int?) -> Unit)? = null,
    onOpenTrackerDrawer: ((String) -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val isActiveVisual = isHovered || isFocused
    val posterDepthEffectEnabled by AppearanceConfig.posterDepthEffectEnabled.collectAsState()
    val thumbnailBoundsHolder = remember { CardBoundsHolder() }

    val currentHistory by rememberUpdatedState(history)
    val currentData by rememberUpdatedState(data)
    val currentProvider by rememberUpdatedState(provider)
    val currentUiState by rememberUpdatedState(uiState)
    val currentOnPlay by rememberUpdatedState(onPlay)
    val currentOnDownload by rememberUpdatedState(onDownload)
    val currentOnToggleWatched by rememberUpdatedState(onToggleWatched)
    val currentOnRemoveEpisodeWatched by rememberUpdatedState(onRemoveEpisodeWatched)
    val currentOnMarkPreviousWatched by rememberUpdatedState(onMarkPreviousWatched)
    val currentOnRateEpisode by rememberUpdatedState(onRateEpisode)

    val p = rememberEpisodePresentation(
        ep = ep,
        history = history,
        provider = provider,
        data = data,
        uiState = uiState,
        isAntiSpoiler = isAntiSpoiler,
        lockUnreleasedEpisodes = lockUnreleasedEpisodes,
        thumbnailVersion = thumbnailVersion,
    )
    val releaseStatus = p.releaseStatus
    val isEpisodeLocked = p.isEpisodeLocked
    val targetUrl = p.targetUrl
    val progress = p.progress
    val isWatched = p.isWatched
    val shouldHideSpoilers = p.shouldHideSpoilers
    val finalTitle = p.finalTitle
    val runTimeStr = p.runTimeStr
    val cleanDesc = p.cleanDesc
    val hasDesc = p.hasDesc
    val formattedDate = p.formattedDate
    val rating10p = ep.score?.toFloat(10)?.takeIf { it > 0.0f }
    val trackerBadges = if (showTrackerIndicators) {
        rememberEpisodeTrackerBadges(
            ep = ep,
            releaseStatus = releaseStatus,
            trackersState = uiState?.trackers,
        )
    } else {
        emptyList()
    }
    val userRatingKey = episodeUserRatingKey(ep)
    val userRating100 = userRatingKey?.let { uiState?.episodeUserRatings?.get(it) }
    val currentUserRating100 by rememberUpdatedState(userRating100)
    val hasSyncedTracker = showTrackerIndicators && trackerBadges.any { it.isSynced }
    val isWatchedOrSynced = isWatched || hasSyncedTracker
    val showTrackerFooter = !shouldHideSpoilers &&
        !isEpisodeLocked &&
        (hasSyncedTracker || isWatched || (userRating100 ?: 0) > 0)

    val baseColor = MaterialTheme.colorScheme.surfaceVariant
    val heroColor = MaterialTheme.colorScheme.primary

    val isPanelOpen = uiState?.isPanelOpen == true
    val activeHistory = uiState?.activeLinkData?.third
    val isActiveForPanel = isPanelOpen && activeHistory != null && ep.matchesHistory(activeHistory)

    val cardShape = RoundedCornerShape(16.dp)
    val onActivateEpisode: () -> Unit = {
        val hasCachedLinks = com.lagradost.cloudstream3.desktop.ui.screens.player.LinkCache.get(ep.data) != null
        if (isEpisodeLocked && !hasCachedLinks) {
            if (releaseStatus.isMissingFromProvider) {
                val msg = releaseStatus.statusBadgeText ?: "Episode is not available on ${currentProvider.name}."
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showWarning(msg)
            } else {
                val dateText = releaseStatus.formattedDate ?: releaseStatus.statusBadgeText ?: "a future date"
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showInfo("Episode is unreleased (Scheduled for $dateText)")
            }
        } else {
            currentOnPlay(ep)
        }
    }
    val onShowEpisodeMenu: () -> Unit = {
        val latestHistory = currentHistory
        com.lagradost.cloudstream3.desktop.ui.components.GlobalContextMenuState.showForEpisode(
            bounds = thumbnailBoundsHolder.bounds,
            episode = ep,
            loadResponse = currentData,
            history = latestHistory,
            provider = currentProvider,
            isAntiSpoiler = isAntiSpoiler,
            enableDownloadButtons = enableDownloadButtons,
            userRating100 = currentUserRating100,
            onPlay = currentOnPlay,
            onDownload = currentOnDownload,
            onToggleWatched = currentOnToggleWatched,
            onRemoveEpisodeWatched = currentOnRemoveEpisodeWatched,
            onMarkPreviousWatched = currentOnMarkPreviousWatched,
            onRateEpisode = currentOnRateEpisode,
        )
    }
    val currentOnActivateEpisode by rememberUpdatedState(onActivateEpisode)

    val cardBg = if (isActiveForPanel) {
        heroColor.copy(alpha = 0.18f)
    } else if (isEpisodeLocked) {
        baseColor.copy(alpha = (uiCardOpacity * 0.7f).coerceAtLeast(0.35f))
    } else if (isActiveVisual) {
        baseColor.copy(alpha = (uiCardOpacity + 0.15f).coerceAtMost(1f))
    } else {
        baseColor.copy(alpha = uiCardOpacity)
    }
    val restingCardEdgeEnabled = LocalCardDepthStyle.current.restingCardEdgeEnabled
    val borderColor = if (isActiveForPanel) {
        heroColor
    } else if (isEpisodeLocked) {
        Color(0xFFFFB74D).copy(alpha = 0.35f)
    } else if (isActiveVisual) {
        heroColor.copy(alpha = 0.55f)
    } else if (isLatest) {
        heroColor.copy(alpha = 0.35f)
    } else if (restingCardEdgeEnabled) {
        Color.White.copy(alpha = 0.08f)
    } else {
        Color.Transparent
    }

    Surface(
        shape = cardShape,
        color = cardBg,
        border = borderColor.takeIf { it != Color.Transparent }?.let { BorderStroke(if (isActiveForPanel) 2.dp else 1.dp, it) },
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .hoverable(interactionSource)
            .desktopFocusableCard(
                interactionSource = interactionSource,
                shape = cardShape,
                onClick = { currentOnActivateEpisode() },
                onSecondaryClick = if (isContextMenuEnabled) onShowEpisodeMenu else null,
            )
            .pointerInput(ep, isContextMenuEnabled) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == androidx.compose.ui.input.pointer.PointerEventType.Release &&
                            event.button == androidx.compose.ui.input.pointer.PointerButton.Secondary &&
                            !event.changes.any { it.isConsumed } &&
                            isContextMenuEnabled
                        ) {
                            onShowEpisodeMenu()
                        }
                    }
                }
            }
            .pointerInput(ep, isEpisodeLocked) {
                detectTapGestures(
                    onTap = { currentOnActivateEpisode() },
                )
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 1. Thumbnail
            Column(modifier = Modifier.width(340.dp)) {
            val thumbnailShape = RoundedCornerShape(12.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .onGloballyPositioned { coordinates ->
                        thumbnailBoundsHolder.bounds = Rect(
                            offset = coordinates.positionInWindow(),
                            size = Size(coordinates.size.width.toFloat(), coordinates.size.height.toFloat()),
                        )
                    }
                    .clip(thumbnailShape)
                    .posterDepthEffect(
                        thumbnailShape,
                        enabled = posterDepthEffectEnabled,
                        surface = com.lagradost.cloudstream3.desktop.ui.theme.CardDepthSurface.EPISODE_CARDS,
                    )
                    .then(
                        if (targetUrl == null && uiState?.isEnriching == true) {
                            Modifier.shimmerBackground()
                        } else {
                            Modifier.background(
                                androidx.compose.ui.graphics.Brush.verticalGradient(
                                    listOf(Color(0xFF1E222B), Color(0xFF121418)),
                                ),
                            )
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (targetUrl != null) {
                    val context = coil3.compose.LocalPlatformContext.current
                    val imageRequest = remember(targetUrl) {
                        coil3.request.ImageRequest.Builder(context)
                            .data(targetUrl)
                            .crossfade(true)
                            .build()
                    }
                    AsyncImage(
                        model = imageRequest,
                        contentDescription = ep.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .run { if (shouldHideSpoilers) this.blur(16.dp) else this }
                            .run { if (isEpisodeLocked) this.blur(4.dp) else this },
                    )
                } else if (uiState?.isEnriching != true) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                        if (ep.episode != null) {
                            Text(
                                text = "EPISODE ${ep.episode}",
                                color = Color.White.copy(alpha = 0.45f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp,
                            )
                        }
                    }
                }

                // Lock Overlay or Hover Play Icon Overlay
                if (isEpisodeLocked) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.50f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF1C1914).copy(alpha = 0.92f),
                            border = BorderStroke(1.dp, Color(0xFFFFB74D).copy(alpha = 0.70f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    Icons.Default.Lock,
                                    contentDescription = "Unreleased",
                                    tint = Color(0xFFFFB74D),
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = releaseStatus.statusBadgeText ?: "Unreleased",
                                    color = Color(0xFFFFB74D),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                } else if (isActiveVisual) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(heroColor.copy(alpha = 0.95f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = "Play",
                                tint = Color.White,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                }

                // Bottom progress bar
                if (progress > 0f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(3.5.dp)
                            .background(Color.White.copy(alpha = 0.25f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress.coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .background(heroColor),
                        )
                    }
                }
            }
            }

            Spacer(modifier = Modifier.width(24.dp))

            // 2. Details
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val epLabel = ep.episode?.let { epNum ->
                    if (ep.season != null) "S${ep.season} E$epNum" else "Ep $epNum"
                }
                if (epLabel != null || runTimeStr != null || formattedDate != null) {
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (epLabel != null) {
                            DesktopBadgePill(
                                text = epLabel,
                                containerColor = heroColor.copy(alpha = 0.14f),
                                contentColor = heroColor,
                                border = BorderStroke(0.75.dp, heroColor.copy(alpha = 0.35f)),
                                style = MaterialTheme.typography.labelMedium,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                        if (runTimeStr != null) {
                            if (epLabel != null) {
                                Text(
                                    text = "•",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.35f),
                                )
                            }
                            Text(
                                text = runTimeStr,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                color = Color.White.copy(alpha = 0.65f),
                            )
                        }
                        if (formattedDate != null) {
                            if (epLabel != null || runTimeStr != null) {
                                Text(
                                    text = "•",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.35f),
                                )
                            }
                            Text(
                                text = formattedDate,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                color = if (isEpisodeLocked) Color(0xFFFFB74D) else Color.White.copy(alpha = 0.60f),
                            )
                        }
                    }
                }

                // Row 1: Title and rating
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (shouldHideSpoilers) "Episode title hidden" else finalTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                        color = if (isEpisodeLocked) {
                            Color.White.copy(alpha = 0.75f)
                        } else if (isActiveVisual) {
                            heroColor
                        } else {
                            Color.White
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )

                    if (rating10p != null && !shouldHideSpoilers) {
                        val epKey = (ep.season ?: 1) to (ep.episode ?: 0)
                        com.lagradost.cloudstream3.desktop.ui.badges.DesktopBadgeComponents.EpisodeRatingBadge(
                            score10p = rating10p,
                            source = uiState?.episodeRatingSources?.get(epKey),
                            compact = true,
                        )
                    }
                }

                // Row 2: Synopsis
                Box(modifier = Modifier.widthIn(max = 750.dp)) {
                    Text(
                        text = when {
                            shouldHideSpoilers -> "Description hidden by Anti-spoiler."
                            hasDesc -> cleanDesc
                            else -> "No description available for this episode."
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 14.sp, lineHeight = 21.5.sp),
                        color = Color.White.copy(alpha = if (hasDesc && !shouldHideSpoilers) 0.78f else 0.45f),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (showTrackerFooter) {
                    EpisodeTrackerWatchedFooter(
                        badges = if (showTrackerIndicators) trackerBadges else emptyList(),
                        isWatchedOrSynced = isWatchedOrSynced,
                        userRating100 = userRating100,
                        reserveSpaceWhenEmpty = false,
                        compactStatusLabels = false,
                        onOpenTrackerDrawer = onOpenTrackerDrawer,
                        onRateEpisode = if (userRatingKey != null && onRateEpisode != null) {
                            { score -> onRateEpisode(ep, score) }
                        } else {
                            null
                        },
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }

            // 3. Right Status Indicator
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isWatched && !isEpisodeLocked) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xFF4CAF50).copy(alpha = 0.92f))
                            .pointerInput(ep) {
                                detectTapGestures {
                                    currentOnRemoveEpisodeWatched(ep)
                                }
                            }
                            .padding(8.dp),
                    ) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = "Watched",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}
