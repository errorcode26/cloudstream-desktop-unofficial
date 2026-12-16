package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.request.crossfade
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.desktop.ui.components.CardBoundsHolder
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopFocusableCard
import com.lagradost.cloudstream3.desktop.ui.components.posterDepthEffect
import com.lagradost.cloudstream3.desktop.ui.components.shimmerBackground
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.common.storage.WatchHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Episode card component.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun EpisodeCard(
    ep: Episode,
    isLatest: Boolean,
    history: WatchHistory?,
    provider: MainAPI,
    data: LoadResponse,
    uiState: com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiState?,
    isAntiSpoiler: Boolean = false,
    showTrackerIndicators: Boolean = true,
    hasRemoteTrackerWatched: Boolean = false,
    reserveFooterSpace: Boolean = false,
    compactFooterLabels: Boolean = false,
    thumbnailVersion: Int = 0,
    lockUnreleasedEpisodes: Boolean = true,
    modifier: Modifier = Modifier,
    enableDownloadButtons: Boolean = true,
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

    val boundsHolder = remember { CardBoundsHolder() }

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
    val fallbackUrl = p.fallbackUrl
    val progress = p.progress
    val isWatched = p.isWatched
    val shouldHideSpoilers = p.shouldHideSpoilers
    val finalTitle = p.finalTitle
    val runTimeStr = p.runTimeStr
    val cleanDesc = p.cleanDesc
    val hasDesc = p.hasDesc
    val formattedDate = p.formattedDate
    val durationText = p.durationText

    val isPanelOpen = uiState?.isPanelOpen == true
    val activeHistory = uiState?.activeLinkData?.third
    val isActiveForPanel = isPanelOpen && activeHistory != null && ep.matchesHistory(activeHistory)

    val cardStyle = com.lagradost.cloudstream3.desktop.ui.components.LocalPosterCardStyle.current
    val cardShape = remember(cardStyle.roundingDp) {
        RoundedCornerShape(cardStyle.roundingDp.coerceIn(6, 20).dp)
    }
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
    val userRatingKey = episodeUserRatingKey(ep)
    val userRating100 = userRatingKey?.let { uiState?.episodeUserRatings?.get(it) }
    val currentUserRating100 by rememberUpdatedState(userRating100)
    val onShowEpisodeMenu: () -> Unit = {
        val latestHistory = currentHistory
        com.lagradost.cloudstream3.desktop.ui.components.GlobalContextMenuState.showForEpisode(
            bounds = boundsHolder.bounds,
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

    val scale by animateFloatAsState(
        targetValue = when {
            isActiveForPanel -> 1.04f
            isActiveVisual && isContextMenuEnabled && !isEpisodeLocked -> 1.02f
            else -> 1f
        },
        animationSpec = tween(220),
        label = "epCardScale",
    )

    // thumbnailVersion is intentionally read here so Compose re-evaluates epImg when episode
    // thumbnails are enriched in-place (plain field mutations don't trigger recompose otherwise).
    @Suppress("UNUSED_EXPRESSION")
    thumbnailVersion

    val heroColor = MaterialTheme.colorScheme.primary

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
    val hasSyncedTracker = showTrackerIndicators && trackerBadges.any { it.isSynced }
    val isWatchedOrSynced = isWatched || hasSyncedTracker
    val shouldReserveFooter = reserveFooterSpace || (showTrackerIndicators && hasRemoteTrackerWatched)
    val showTrackerFooter = !shouldHideSpoilers &&
        !isEpisodeLocked &&
        (shouldReserveFooter || hasSyncedTracker || isWatched || (userRating100 ?: 0) > 0)

    Column(
        modifier = modifier.then(if (isActiveForPanel) Modifier.zIndex(25f) else if (isActiveVisual) Modifier.zIndex(1f) else Modifier),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 13.5f)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        ) {
        val depthStyle = cardStyle.depthStyle
        val restingEdgeDp = depthStyle.edgeThicknessDp
        val activeEdgeDp = maxOf(restingEdgeDp + 0.35f, 1.35f)
        val episodeBorderWidth = when {
            isActiveForPanel || (isActiveVisual && isContextMenuEnabled && !isEpisodeLocked) -> activeEdgeDp.dp
            isEpisodeLocked || depthStyle.restingCardEdgeEnabled -> restingEdgeDp.dp
            else -> 0.dp
        }
        val episodeBorderColor = when {
            isActiveForPanel -> Color.White.copy(alpha = 0.50f)
            isEpisodeLocked -> Color(0xFFFFB74D).copy(alpha = 0.45f)
            isActiveVisual && isContextMenuEnabled -> Color.White.copy(alpha = 0.34f)
            depthStyle.restingCardEdgeEnabled -> Color.White.copy(alpha = 0.14f)
            else -> Color.Transparent
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .shadow(
                    elevation = if (isActiveVisual && isContextMenuEnabled && !isEpisodeLocked) 8.dp else 2.dp,
                    shape = cardShape,
                    spotColor = Color.Black,
                    ambientColor = Color.Transparent,
                )
                .then(
                    if (episodeBorderWidth > 0.dp && episodeBorderColor != Color.Transparent) {
                        Modifier.border(
                            width = episodeBorderWidth,
                            color = episodeBorderColor,
                            shape = cardShape,
                        )
                    } else {
                        Modifier
                    },
                )
                .clip(cardShape)
                .onGloballyPositioned { coordinates ->
                    boundsHolder.bounds = Rect(
                        offset = coordinates.positionInWindow(),
                        size = Size(coordinates.size.width.toFloat(), coordinates.size.height.toFloat()),
                    )
                }
                .posterDepthEffect(
                    cardShape,
                    enabled = cardStyle.depthEffectEnabled,
                    surface = com.lagradost.cloudstream3.desktop.ui.theme.CardDepthSurface.EPISODE_CARDS,
                )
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
                .pointerInput(ep, isEpisodeLocked, releaseStatus.isMissingFromProvider) {
                    detectTapGestures(
                        onTap = { currentOnActivateEpisode() },
                    )
                },
        ) {
            val isNarrow = maxWidth < 320.dp

            // Base dark container background
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF141518)),
            )

            // Card background image
            val context = coil3.compose.LocalPlatformContext.current
            val performanceMode = cardStyle.performanceModeEnabled
            val displayUrl = targetUrl ?: fallbackUrl
            // Performance mode: skip Skia baking entirely and render the raw thumbnail directly.
            if (performanceMode && displayUrl != null) {
                val blurMod = if (shouldHideSpoilers) Modifier.blur(16.dp) else Modifier
                coil3.compose.AsyncImage(
                    model = displayUrl,
                    contentDescription = ep.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().then(blurMod),
                )
                Box(
                    modifier = Modifier.fillMaxSize().background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0.55f to Color.Transparent,
                            0.85f to Color(0xFF0A0B0E).copy(alpha = 0.82f),
                            1.0f to Color(0xFF0A0B0E),
                        ),
                    ),
                )
            } else {
            var bakedBitmap by remember(targetUrl, fallbackUrl, shouldHideSpoilers) {
                mutableStateOf(
                    targetUrl?.let { EpisodeCardBaker.getFromCache(it, shouldHideSpoilers) }
                        ?: fallbackUrl?.let { EpisodeCardBaker.getFromCache(it, shouldHideSpoilers) }
                )
            }

            if (targetUrl != null || fallbackUrl != null) {
                LaunchedEffect(targetUrl, fallbackUrl, shouldHideSpoilers) {
                    if (bakedBitmap == null) {
                        withContext(Dispatchers.IO) {
                            val candidateUrls = listOfNotNull(targetUrl, fallbackUrl).distinct()
                            for (url in candidateUrls) {
                                try {
                                    val request = coil3.request.ImageRequest.Builder(context)
                                    .data(url)
                                    .size(640, 360)
                                    .crossfade(false)
                                    .build()
                                val result = coil3.SingletonImageLoader.get(context).execute(request)
                                if (result is coil3.request.SuccessResult) {
                                    val skiaBitmap = (result.image as? coil3.BitmapImage)?.bitmap
                                    if (skiaBitmap != null) {
                                        bakedBitmap = EpisodeCardBaker.getOrBake(url, skiaBitmap, shouldHideSpoilers)
                                        break
                                    }
                                }
                                } catch (e: Throwable) { com.lagradost.common.logging.AppLogger.d("EpisodeCard", "Bitmap baking error: ${e.message}") }
                            }
                        }
                    }
                }
            }

            Crossfade(
                targetState = bakedBitmap,
                animationSpec = tween(280),
                modifier = Modifier.fillMaxSize(),
            ) { bitmap ->
                if (bitmap != null) {
                    androidx.compose.foundation.Image(
                        bitmap = bitmap,
                        contentDescription = ep.name,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (uiState?.isEnriching == true) {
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
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Surface(
                                shape = androidx.compose.foundation.shape.CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.size(if (isNarrow) 36.dp else 46.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                        modifier = Modifier.size(if (isNarrow) 20.dp else 26.dp),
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
                }
            }

            } // end else (baked path)

            // Anti-spoiler overlay
            if (shouldHideSpoilers && !isHovered && !isEpisodeLocked) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.Black.copy(alpha = 0.6f))
                            .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text("Hidden by Anti-spoiler", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Lock & Unreleased Center Overlay
            if (isEpisodeLocked) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.50f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF1C1914).copy(alpha = 0.92f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFB74D).copy(alpha = 0.70f)),
                        shadowElevation = 8.dp,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                Icons.Default.Lock,
                                contentDescription = "Unreleased",
                                tint = Color(0xFFFFB74D),
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = releaseStatus.statusBadgeText ?: "Unreleased",
                                color = Color(0xFFFFB74D),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.3.sp,
                                ),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            // Rating badge
            if (rating10p != null && !shouldHideSpoilers) {
                val epKey = (ep.season ?: 1) to (ep.episode ?: 0)
                com.lagradost.cloudstream3.desktop.ui.badges.DesktopBadgeComponents.EpisodeRatingBadge(
                    score10p = rating10p,
                    source = uiState?.episodeRatingSources?.get(epKey),
                    isNarrow = isNarrow,
                    compact = false,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(if (isNarrow) 8.dp else 12.dp),
                )
            }

            // Top-Right: Watched completion indicator or Unreleased indicator
            if ((isWatched && !isEpisodeLocked) || (releaseStatus.isUnreleased && !lockUnreleasedEpisodes)) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(if (isNarrow) 8.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isWatched && !isEpisodeLocked) {
                        Box(
                            modifier = Modifier
                                .size(if (isNarrow) 22.dp else 26.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .border(1.dp, Color.White.copy(alpha = 0.30f), androidx.compose.foundation.shape.CircleShape)
                                .pointerInput(ep) {
                                    detectTapGestures {
                                        currentOnRemoveEpisodeWatched(ep)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = "Watched",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(if (isNarrow) 13.dp else 16.dp),
                            )
                        }
                    } else if (releaseStatus.isUnreleased && !lockUnreleasedEpisodes) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF1C1914).copy(alpha = 0.90f))
                                .border(0.5.dp, Color(0xFFFFB74D).copy(alpha = 0.60f), RoundedCornerShape(6.dp))
                                .padding(horizontal = if (isNarrow) 5.dp else 7.dp, vertical = 2.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    Icons.Default.Lock,
                                    contentDescription = "Locked",
                                    tint = Color(0xFFFFB74D),
                                    modifier = Modifier.size(if (isNarrow) 9.dp else 11.dp),
                                )
                                Text(
                                    text = "Upcoming",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = if (isNarrow) 9.5.sp else 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    color = Color(0xFFFFB74D),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }

            // Bottom overlay: Episode badge, Title, Synopsis & Metadata in a clean safe zone
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = if (isNarrow) 12.dp else 18.dp, end = if (isNarrow) 12.dp else 18.dp, bottom = if (progress > 0f) (if (isNarrow) 14.dp else 20.dp) else (if (isNarrow) 8.dp else 14.dp)),
                verticalArrangement = Arrangement.spacedBy(if (isNarrow) 2.dp else 4.dp),
            ) {
                // Row 0: Episode Code Badge (e.g. S4 • EPISODE 1)
                val epNum = ep.episode
                val epText = if (epNum != null) {
                    if (ep.season != null) "S${ep.season} • EPISODE $epNum" else "EPISODE $epNum"
                } else {
                    "EPISODE"
                }

                Text(
                    text = epText,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = if (isNarrow) 11.sp else 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                    ),
                    color = Color(0xFFE2E8F0).copy(alpha = 0.80f),
                )

                // Row 1: Full-Width Episode Title
                Text(
                    text = if (shouldHideSpoilers) "Episode title hidden" else finalTitle,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = if (isNarrow) 16.sp else 19.5.sp,
                        lineHeight = if (isNarrow) 20.sp else 24.sp,
                    ),
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isActiveVisual) Color(0xFFB0C4FF) else Color.White,
                    modifier = Modifier
                        .fillMaxWidth()
                        .run { if (shouldHideSpoilers) this.blur(2.dp) else this },
                )

                // Row 2: Synopsis / Plot
                Text(
                    text = when {
                        shouldHideSpoilers -> "Description hidden."
                        hasDesc -> cleanDesc
                        runTimeStr != null -> "Runtime: $runTimeStr"
                        else -> "No description available."
                    },
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = if (isNarrow) 12.5.sp else 14.5.sp,
                        lineHeight = if (isNarrow) 16.sp else 20.sp,
                    ),
                    color = Color(0xFFD1D5DB).copy(alpha = if (hasDesc && !shouldHideSpoilers) 0.88f else 0.45f),
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.run { if (shouldHideSpoilers && hasDesc) this.blur(5.dp) else this },
                )

                // Row 3: Duration on Left & Air Date on Right
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (durationText != null) {
                        Text(
                            text = durationText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = if (isNarrow) 11.sp else 12.5.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = Color.White.copy(alpha = 0.65f),
                            maxLines = 1,
                            softWrap = false,
                        )
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    if (formattedDate != null) {
                        Text(
                            text = formattedDate,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = if (isNarrow) 11.sp else 12.5.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = Color.White.copy(alpha = 0.55f),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            // Bottom progress bar (floating higher inside the card)
            if (progress > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(start = if (isNarrow) 10.dp else 14.dp, end = if (isNarrow) 10.dp else 14.dp, bottom = if (isNarrow) 4.dp else 6.dp)
                        .height(if (isNarrow) 3.dp else 3.5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.22f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(2.5.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
        }

        if (showTrackerFooter) {
            Spacer(modifier = Modifier.height(8.dp))
            EpisodeTrackerWatchedFooter(
                badges = if (showTrackerIndicators) trackerBadges else emptyList(),
                isWatchedOrSynced = isWatchedOrSynced,
                userRating100 = userRating100,
                reserveSpaceWhenEmpty = shouldReserveFooter,
                compactStatusLabels = compactFooterLabels,
                onOpenTrackerDrawer = onOpenTrackerDrawer,
                onRateEpisode = if (userRatingKey != null && onRateEpisode != null) {
                    { score -> onRateEpisode(ep, score) }
                } else {
                    null
                },
            )
        }
    }
}
