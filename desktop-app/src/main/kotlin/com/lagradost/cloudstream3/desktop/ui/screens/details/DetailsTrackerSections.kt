package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.desktop.tracking.BindMode
import com.lagradost.cloudstream3.desktop.tracking.TrackerBindPolicy
import com.lagradost.cloudstream3.desktop.tracking.TrackerIds
import com.lagradost.cloudstream3.desktop.tracking.TrackerRegistry
import com.lagradost.cloudstream3.desktop.tracking.UnifiedWatchStatus
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsTrackerEntryState
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEvent
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes
import com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TrackerMatchSummaryCard(
    entry: DetailsTrackerEntryState,
    brandColor: Color,
    isInLibrary: Boolean,
    onRefresh: () -> Unit,
    onChangeMatch: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val chipShape = LocalDesktopButtonShapes.current.compact
    val bound = entry.boundEntry ?: return
    val trackerProvider = TrackerRegistry.get(entry.descriptor.id)
    val posterUrl = entry.remoteStatus?.posterUrl

    DrawerGlassCard(
        accentTint = brandColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            TrackerPosterThumbnail(
                posterUrl = posterUrl,
                trackerId = entry.descriptor.id,
                brandColor = brandColor,
                modifier = Modifier.size(width = 56.dp, height = 80.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = bound.remoteTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = theme.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subtitleParts = buildList {
                            entry.releaseBounds.statusBadgeText?.let { add(it) }
                            add("Season ${entry.mappedSeason}")
                        }.joinToString(" • ")
                        Text(
                            text = subtitleParts,
                            style = MaterialTheme.typography.labelSmall,
                            color = theme.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        trackerProvider?.webUrl(bound.remoteMediaId)?.let { webUrl ->
                            DrawerCompactIconAction(
                                icon = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "Open in ${entry.descriptor.displayName}",
                                size = 30.dp,
                                onClick = { ExternalLinkHandler.launchSystemBrowser(webUrl) },
                            )
                        }
                        DrawerCompactIconAction(
                            icon = Icons.Default.Refresh,
                            contentDescription = "Refresh ${entry.descriptor.displayName}",
                            size = 30.dp,
                            onClick = onRefresh,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    ) {
                        DesktopBadgePill(
                            text = if (isInLibrary) "In List" else "Not Listed",
                            containerColor = if (isInLibrary) TrackerStatusGreen.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f),
                            contentColor = if (isInLibrary) TrackerStatusGreen else theme.TextMuted,
                            shape = chipShape,
                            border = BorderStroke(
                                0.8.dp,
                                if (isInLibrary) TrackerStatusGreen.copy(alpha = 0.42f) else theme.Divider.copy(alpha = 0.45f),
                            ),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            itemSpacing = 5.dp,
                            contentPadding = PaddingValues(horizontal = 7.dp, vertical = 3.dp),
                            leadingContent = {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .background(if (isInLibrary) TrackerStatusGreen else theme.TextMuted, CircleShape),
                                )
                            },
                        )

                        val modeLabel = if (bound.bindMode == BindMode.USER_PINNED) "Pinned" else "Auto-Matched"
                        TooltipArea(
                            tooltip = {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = theme.SurfaceElevated,
                                    border = BorderStroke(1.dp, theme.Divider.copy(alpha = 0.5f)),
                                ) {
                                    Text(
                                        text = "${entry.descriptor.shortTag} #${bound.remoteMediaId} • S${entry.mappedSeason}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = theme.TextPrimary,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            },
                        ) {
                            DesktopBadgePill(
                                text = modeLabel,
                                containerColor = brandColor.copy(alpha = 0.13f),
                                contentColor = brandColor,
                                shape = chipShape,
                                border = BorderStroke(0.8.dp, brandColor.copy(alpha = 0.36f)),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                contentPadding = PaddingValues(horizontal = 7.dp, vertical = 3.dp),
                            )
                        }
                    }

                    Spacer(Modifier.width(6.dp))
                    val switchInteraction = remember { MutableInteractionSource() }
                    Surface(
                        onClick = onChangeMatch,
                        interactionSource = switchInteraction,
                        shape = chipShape,
                        color = if (theme.isLightMode) theme.SurfaceElevated else Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(0.8.dp, if (theme.isLightMode) theme.Divider else Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier
                            .desktopInteractiveFocus(switchInteraction, chipShape)
                            .pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = theme.TextPrimary, modifier = Modifier.size(13.dp))
                            Text(
                                text = "Switch",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = theme.TextPrimary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrackerStatusSection(
    providerId: String,
    editStatus: UnifiedWatchStatus,
    isMovieEntry: Boolean,
    canMarkCompleted: Boolean,
    isSaving: Boolean,
    brandColor: Color,
    onSelectStatus: (UnifiedWatchStatus) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val chipShape = LocalDesktopButtonShapes.current.compact
    val statuses = remember(providerId, isMovieEntry) {
        UnifiedWatchStatus.supportedStatusesFor(providerId, isMovieEntry)
    }

    DrawerGlassCard(modifier = Modifier.fillMaxWidth()) {
        DrawerSectionHeader(title = "Watch Status")
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            statuses.forEach { statusEnum ->
                val selected = editStatus == statusEnum
                val isLockedCompleted = statusEnum == UnifiedWatchStatus.COMPLETED && !canMarkCompleted
                val fg = when {
                    isLockedCompleted -> theme.TextMuted.copy(alpha = 0.42f)
                    selected -> brandColor
                    else -> theme.TextMuted
                }
                val bg = when {
                    selected -> brandColor.copy(alpha = 0.18f)
                    theme.isLightMode -> theme.SurfaceElevated.copy(alpha = 0.72f)
                    else -> Color.White.copy(alpha = 0.05f)
                }
                val border = when {
                    selected -> brandColor.copy(alpha = 0.72f)
                    theme.isLightMode -> theme.Divider.copy(alpha = 0.55f)
                    else -> Color.White.copy(alpha = 0.10f)
                }
                val icon = when {
                    isLockedCompleted -> Icons.Default.Lock
                    statusEnum == UnifiedWatchStatus.WATCHING -> Icons.Default.PlayArrow
                    statusEnum == UnifiedWatchStatus.COMPLETED -> Icons.Default.Check
                    statusEnum == UnifiedWatchStatus.PLAN_TO_WATCH -> Icons.Default.Bookmark
                    statusEnum == UnifiedWatchStatus.PAUSED -> Icons.Default.Pause
                    statusEnum == UnifiedWatchStatus.DROPPED -> Icons.Default.Close
                    statusEnum == UnifiedWatchStatus.REWATCHING -> Icons.Default.Replay
                    else -> Icons.Default.PlayArrow
                }
                val interaction = remember { MutableInteractionSource() }
                Surface(
                    onClick = {
                        if (!isLockedCompleted) {
                            onSelectStatus(statusEnum)
                        }
                    },
                    enabled = !isLockedCompleted && !isSaving,
                    interactionSource = interaction,
                    shape = chipShape,
                    color = bg,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier
                        .height(34.dp)
                        .desktopInteractiveFocus(interaction, chipShape, enabled = !isLockedCompleted && !isSaving)
                        .then(if (!isLockedCompleted && !isSaving) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(horizontal = 11.dp),
                    ) {
                        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
                        Text(
                            text = statusEnum.label,
                            color = if (selected) theme.TextPrimary else fg,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TrackerProgressSection(
    providerId: String,
    entry: DetailsTrackerEntryState,
    isMovieEntry: Boolean,
    currentSeasonEpisodes: List<Episode>,
    brandColor: Color,
    onEvent: (DetailsUiEvent) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val bounds = entry.releaseBounds
    val ceiling = bounds.ceilingEpisode

    DrawerGlassCard(modifier = Modifier.fillMaxWidth()) {
        if (isMovieEntry) {
            val isMovieWatched = entry.editProgress >= 1
            DrawerSectionHeader(title = "Movie Progress") {
                DesktopBadgePill(
                    text = if (isMovieWatched) "Watched" else "Unwatched",
                    containerColor = if (isMovieWatched) brandColor.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f),
                    contentColor = if (isMovieWatched) brandColor else theme.TextMuted,
                    fontWeight = FontWeight.Bold,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                )
            }

            DesktopOutlinedButton(
                onClick = {
                    val nextWatched = !isMovieWatched
                    if (nextWatched) {
                        if (entry.editStatus == UnifiedWatchStatus.PLAN_TO_WATCH) {
                            onEvent(DetailsUiEvent.OnSetTrackerRemoteStatus(providerId, UnifiedWatchStatus.COMPLETED))
                        } else {
                            onEvent(DetailsUiEvent.OnSetTrackerRemoteProgress(providerId, 1))
                        }
                    } else {
                        if (entry.editStatus == UnifiedWatchStatus.COMPLETED) {
                            onEvent(DetailsUiEvent.OnSetTrackerRemoteStatus(providerId, UnifiedWatchStatus.PLAN_TO_WATCH))
                        } else {
                            onEvent(DetailsUiEvent.OnSetTrackerRemoteProgress(providerId, 0))
                        }
                    }
                },
                enabled = !entry.isSaving && (!bounds.isNotYetReleased || isMovieWatched),
                modifier = Modifier.fillMaxWidth().height(38.dp),
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isMovieWatched) "Mark as Unwatched" else "Mark as Watched",
                    fontSize = 12.5.sp,
                )
            }
        } else {
            val totalForBar = (bounds.totalEpisodes ?: bounds.ceilingEpisode ?: 0).coerceAtLeast(1)
            val targetFrac = if ((bounds.totalEpisodes ?: 0) > 0 || (bounds.ceilingEpisode ?: 0) > 0) {
                (entry.editProgress.toFloat() / totalForBar.toFloat()).coerceIn(0f, 1f)
            } else {
                if (entry.editProgress > 0) 0.5f else 0f
            }
            val animFrac by animateFloatAsState(
                targetValue = targetFrac,
                animationSpec = tween(260),
                label = "progressFill",
            )
            val totalLabel = bounds.totalEpisodes?.let { " / $it" } ?: ""

            DrawerSectionHeader(title = "Episode Progress") {
                DesktopBadgePill(
                    text = "Ep ${entry.editProgress}$totalLabel",
                    containerColor = brandColor.copy(alpha = 0.14f),
                    contentColor = brandColor,
                    border = BorderStroke(0.8.dp, brandColor.copy(alpha = 0.30f)),
                    fontWeight = FontWeight.Bold,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(CircleShape)
                    .background(if (theme.isLightMode) theme.Divider.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.08f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animFrac)
                        .fillMaxHeight()
                        .background(
                            Brush.horizontalGradient(listOf(brandColor.copy(alpha = 0.78f), brandColor)),
                            CircleShape,
                        ),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DrawerStepperControl(
                    valueLabel = "Ep ${entry.editProgress}",
                    canDecrement = entry.editProgress > 0 && !entry.isSaving,
                    canIncrement = !bounds.isNotYetReleased && (ceiling == null || entry.editProgress < ceiling) && !entry.isSaving,
                    decrementDescription = "Decrease episode",
                    incrementDescription = "Increase episode",
                    onDecrement = {
                        onEvent(DetailsUiEvent.OnSetTrackerRemoteProgress(providerId, entry.editProgress - 1))
                    },
                    onIncrement = {
                        onEvent(DetailsUiEvent.OnSetTrackerRemoteProgress(providerId, entry.editProgress + 1))
                    },
                )

                if (currentSeasonEpisodes.isNotEmpty() && !bounds.isNotYetReleased) {
                    val syncInteraction = remember { MutableInteractionSource() }
                    val syncShape = LocalDesktopButtonShapes.current.compact
                    Surface(
                        onClick = { onEvent(DetailsUiEvent.OnSyncReleasedEpisodesToTracker(providerId, currentSeasonEpisodes)) },
                        enabled = !entry.isSaving,
                        interactionSource = syncInteraction,
                        shape = syncShape,
                        color = brandColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, brandColor.copy(alpha = 0.38f)),
                        modifier = Modifier
                            .height(34.dp)
                            .desktopInteractiveFocus(syncInteraction, syncShape, enabled = !entry.isSaving)
                            .pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(horizontal = 12.dp),
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = null, tint = brandColor, modifier = Modifier.size(14.dp))
                            Text(
                                text = "Sync Aired",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = theme.TextPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TrackerRatingSection(
    providerId: String,
    entry: DetailsTrackerEntryState,
    onEvent: (DetailsUiEvent) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val chipShape = LocalDesktopButtonShapes.current.compact
    val selectedScoreTen = (entry.editScore / 10).coerceIn(0, 10)
    val canEditRating = !entry.isSaving && (providerId != TrackerIds.SIMKL || entry.remoteStatus != null)

    DrawerGlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Default.Star, contentDescription = null, tint = StatusGold, modifier = Modifier.size(15.dp))
                Text(
                    text = if (providerId == TrackerIds.SIMKL) "YOUR SIMKL RATING" else "YOUR RATING",
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.5.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = theme.TextMuted,
                )
                val scoreLabel = when {
                    providerId == TrackerIds.SIMKL && entry.remoteStatus == null && entry.isLoadingStatus -> "Checking…"
                    providerId == TrackerIds.SIMKL && entry.remoteStatus == null -> "Unavailable"
                    entry.editScore > 0 -> String.format(Locale.US, "%.1f / 10", entry.editScore / 10.0)
                    else -> "Unrated"
                }
                DesktopBadgePill(
                    text = scoreLabel,
                    containerColor = if (entry.editScore > 0) StatusGold.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f),
                    contentColor = if (entry.editScore > 0) StatusGold else theme.TextMuted,
                    fontWeight = FontWeight.Bold,
                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (entry.editScore > 0) {
                    val clearInteraction = remember { MutableInteractionSource() }
                    Surface(
                        onClick = { onEvent(DetailsUiEvent.OnSetTrackerScore(providerId, 0)) },
                        enabled = canEditRating,
                        interactionSource = clearInteraction,
                        shape = chipShape,
                        color = Color.White.copy(alpha = 0.06f),
                        border = BorderStroke(0.8.dp, theme.Divider.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .height(26.dp)
                            .desktopInteractiveFocus(clearInteraction, chipShape, enabled = canEditRating)
                            .pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 9.dp)) {
                            Text(
                                text = "Clear",
                                style = MaterialTheme.typography.labelSmall,
                                color = theme.TextMuted,
                            )
                        }
                    }
                }
                if (entry.descriptor.supportsFavorites) {
                    val favInteraction = remember { MutableInteractionSource() }
                    Surface(
                        onClick = { onEvent(DetailsUiEvent.OnToggleTrackerFavorite(providerId)) },
                        enabled = !entry.isSaving,
                        interactionSource = favInteraction,
                        shape = chipShape,
                        color = if (entry.isFavourite) StatusRose.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f),
                        border = BorderStroke(0.8.dp, if (entry.isFavourite) StatusRose.copy(alpha = 0.45f) else theme.Divider.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .height(26.dp)
                            .desktopInteractiveFocus(favInteraction, chipShape, enabled = !entry.isSaving)
                            .pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 8.dp),
                        ) {
                            Icon(
                                imageVector = if (entry.isFavourite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = "Favorite",
                                tint = if (entry.isFavourite) StatusRose else theme.TextMuted,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = if (entry.isFavourite) "Favorited" else "Favorite",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (entry.isFavourite) StatusRose else theme.TextMuted,
                            )
                        }
                    }
                }
            }
        }

        val barShape = RoundedCornerShape(10.dp)
        Surface(
            shape = barShape,
            color = if (theme.isLightMode) theme.SurfaceElevated.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.04f),
            border = BorderStroke(0.8.dp, if (theme.isLightMode) theme.Divider.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.10f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (scoreTen in 1..10) {
                    val isSelected = selectedScoreTen == scoreTen
                    val isUnderMeter = selectedScoreTen > 0 && scoreTen < selectedScoreTen
                    val cellBg by animateColorAsState(
                        targetValue = when {
                            isSelected -> StatusGold.copy(alpha = 0.28f)
                            isUnderMeter -> StatusGold.copy(alpha = 0.09f)
                            else -> Color.Transparent
                        },
                        animationSpec = tween(150),
                        label = "scoreCellBg_$scoreTen",
                    )
                    val cellInteraction = remember { MutableInteractionSource() }
                    Surface(
                        onClick = { onEvent(DetailsUiEvent.OnSetTrackerScore(providerId, scoreTen * 10)) },
                        enabled = canEditRating,
                        interactionSource = cellInteraction,
                        shape = RoundedCornerShape(7.dp),
                        color = cellBg,
                        border = if (isSelected) BorderStroke(1.dp, StatusGold.copy(alpha = 0.75f)) else null,
                        modifier = Modifier
                            .weight(1f)
                            .height(30.dp)
                            .desktopInteractiveFocus(cellInteraction, RoundedCornerShape(7.dp), enabled = canEditRating)
                            .pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "$scoreTen",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = when {
                                    isSelected -> StatusGold
                                    isUnderMeter -> theme.TextPrimary
                                    else -> theme.TextMuted
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DrawerPreferencesStrip(
    entry: DetailsTrackerEntryState,
    onToggleAutoSync: () -> Unit,
    onCycleBindPolicy: (TrackerBindPolicy) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val nextPolicy = when (entry.bindPolicy) {
        TrackerBindPolicy.STRICT_AUTO_AND_PINNED -> TrackerBindPolicy.EXPLORE_OR_PINNED_ONLY
        TrackerBindPolicy.EXPLORE_OR_PINNED_ONLY -> TrackerBindPolicy.MANUAL_PIN_ONLY
        TrackerBindPolicy.MANUAL_PIN_ONLY -> TrackerBindPolicy.STRICT_AUTO_AND_PINNED
    }
    val policyValue = when (entry.bindPolicy) {
        TrackerBindPolicy.STRICT_AUTO_AND_PINNED -> "Auto"
        TrackerBindPolicy.EXPLORE_OR_PINNED_ONLY -> "IDs Only"
        TrackerBindPolicy.MANUAL_PIN_ONLY -> "Manual"
    }
    val isAutoMatch = entry.bindPolicy == TrackerBindPolicy.STRICT_AUTO_AND_PINNED

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DrawerPreferenceTile(
            label = "Auto-Track",
            value = if (entry.isAutoSyncEnabled) "ON" else "OFF",
            accent = if (entry.isAutoSyncEnabled) TrackerStatusGreen else theme.TextMuted,
            active = entry.isAutoSyncEnabled,
            showDot = true,
            onClick = onToggleAutoSync,
            modifier = Modifier.weight(1f),
        )
        DrawerPreferenceTile(
            label = "Match",
            value = policyValue,
            accent = if (isAutoMatch) TrackerStatusSky else theme.TextPrimary,
            active = isAutoMatch,
            showDot = false,
            onClick = { onCycleBindPolicy(nextPolicy) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun TrackerAdvancedDrawerSection(
    entry: DetailsTrackerEntryState,
    isInLibrary: Boolean,
    onOffsetChange: (Int) -> Unit,
    onUnlink: () -> Unit,
    onNeverTrack: () -> Unit,
    onRemoveRequest: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    var expanded by remember { mutableStateOf(false) }
    val headerInteraction = remember { MutableInteractionSource() }

    DrawerGlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .desktopInteractiveFocus(headerInteraction, RoundedCornerShape(8.dp))
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = headerInteraction, indication = null) {
                    expanded = !expanded
                }
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Default.Tune, contentDescription = null, tint = theme.TextMuted, modifier = Modifier.size(15.dp))
                Text(
                    text = "Advanced Options",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = theme.TextPrimary,
                )
                if (entry.descriptor.supportsEpisodeOffset && entry.editOffset != 0) {
                    val prefix = if (entry.editOffset > 0) "+" else ""
                    DesktopBadgePill(
                        text = "Offset $prefix${entry.editOffset}",
                        containerColor = StatusAmber.copy(alpha = 0.16f),
                        contentColor = StatusAmber,
                        shape = RoundedCornerShape(5.dp),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 1.5.dp),
                    )
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = theme.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HorizontalDivider(color = if (theme.isLightMode) theme.Divider.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.08f))

                if (entry.descriptor.supportsEpisodeOffset) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Episode Offset", style = MaterialTheme.typography.labelMedium, color = theme.TextMuted)
                        DrawerStepperControl(
                            valueLabel = if (entry.editOffset >= 0) "+${entry.editOffset}" else "${entry.editOffset}",
                            canDecrement = !entry.isSaving,
                            canIncrement = !entry.isSaving,
                            decrementDescription = "Decrease episode offset",
                            incrementDescription = "Increase episode offset",
                            onDecrement = { onOffsetChange(entry.editOffset - 1) },
                            onIncrement = { onOffsetChange(entry.editOffset + 1) },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DesktopOutlinedButton(
                        onClick = onUnlink,
                        enabled = !entry.isSaving,
                        modifier = Modifier.weight(1f).height(36.dp),
                    ) {
                        Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Unlink", fontSize = 12.sp)
                    }
                    DesktopOutlinedButton(
                        onClick = onNeverTrack,
                        enabled = !entry.isSaving,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f).height(36.dp),
                    ) {
                        Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Never Track", fontSize = 12.sp)
                    }
                }

                if (isInLibrary && entry.descriptor.supportsLibraryRemoval) {
                    DesktopOutlinedButton(
                        onClick = onRemoveRequest,
                        enabled = !entry.isSaving,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth().height(36.dp),
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Remove from ${entry.descriptor.displayName}", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
