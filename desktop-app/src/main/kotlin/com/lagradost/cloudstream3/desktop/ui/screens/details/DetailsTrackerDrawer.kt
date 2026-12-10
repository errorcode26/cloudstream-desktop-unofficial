package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.desktop.tracking.MatchResolution
import com.lagradost.cloudstream3.desktop.tracking.TrackerBindPolicy
import com.lagradost.cloudstream3.desktop.tracking.TrackerIds
import com.lagradost.cloudstream3.desktop.tracking.UnifiedWatchStatus
import com.lagradost.cloudstream3.desktop.ui.LocalHazeState
import com.lagradost.cloudstream3.desktop.ui.badges.DesktopBadgeComponents
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.desktopDirectionalFocusNavigation
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.components.handleEscapeKey
import com.lagradost.cloudstream3.desktop.ui.components.nonFocusableTap
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsTrackerEntryState
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsTrackersUiState
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEvent
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import java.util.Locale

@Composable
fun DetailsTrackerDrawerHost(
    isOpen: Boolean,
    showName: String,
    trackersState: DetailsTrackersUiState,
    currentSeasonEpisodes: List<Episode>,
    onEvent: (DetailsUiEvent) -> Unit,
    modifier: Modifier = Modifier,
    isMovieLike: Boolean = false,
    hazeState: HazeState? = null,
) {
    Box(modifier = modifier.fillMaxSize().zIndex(90f)) {
        AnimatedVisibility(
            visible = isOpen,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(150)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.36f))
                    .nonFocusableTap {
                        onEvent(DetailsUiEvent.OnDismissTrackerDrawer)
                    },
            )
        }

        AnimatedVisibility(
            visible = isOpen,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(tween(200)),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(tween(160)),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(top = 56.dp, end = 16.dp, bottom = 16.dp),
        ) {
            FocusLayerBoundary(
                active = isOpen,
                trapFocus = true,
                requestFocusWhenActive = true,
                modifier = Modifier
                    .handleEscapeKey(enabled = isOpen) {
                        onEvent(DetailsUiEvent.OnDismissTrackerDrawer)
                    }
                    .desktopDirectionalFocusNavigation(enabled = isOpen),
            ) {
                DetailsTrackerDrawerPanel(
                    showName = showName,
                    trackersState = trackersState,
                    currentSeasonEpisodes = currentSeasonEpisodes,
                    isMovieLike = isMovieLike,
                    hazeState = hazeState,
                    onEvent = onEvent,
                )
            }
        }
    }
}

@Composable
private fun DetailsTrackerDrawerPanel(
    showName: String,
    trackersState: DetailsTrackersUiState,
    currentSeasonEpisodes: List<Episode>,
    onEvent: (DetailsUiEvent) -> Unit,
    modifier: Modifier = Modifier,
    isMovieLike: Boolean = false,
    hazeState: HazeState? = null,
) {
    val theme = LocalDesktopTheme.current
    val performanceMode by AppearanceConfig.performanceModeEnabled.collectAsState()
    val effectiveHaze = hazeState ?: LocalHazeState.current
    val useHaze = effectiveHaze != null && !theme.isAmoled && !performanceMode

    val available = trackersState.availableTrackers
    val entry = trackersState.activeEntry
    val brandAccent = entry?.let { Color(it.descriptor.accentColorHex) } ?: theme.Accent
    val bodyScroll = rememberScrollState()
    var showRemoveConfirm by remember(entry?.descriptor?.id) { mutableStateOf(false) }

    val drawerShape = RoundedCornerShape(22.dp)
    val panelHazeModifier = if (useHaze) {
        val bgTint = if (theme.isLightMode) Color(0xFFF3F4F8).copy(alpha = 0.72f) else Color(0xFF0E1016).copy(alpha = 0.62f)
        val tintColor = if (theme.isLightMode) Color.White.copy(alpha = 0.50f) else Color(0xFF0B0D12).copy(alpha = 0.54f)
        Modifier.hazeEffect(
            state = effectiveHaze,
            style = HazeStyle(
                backgroundColor = bgTint,
                tint = HazeTint(tintColor),
                blurRadius = 28.dp,
                noiseFactor = 0.04f,
            ),
        )
    } else {
        Modifier
    }

    val panelBackgroundModifier = when {
        theme.isAmoled -> Modifier.background(Color(0xFF08080B).copy(alpha = 0.96f))
        useHaze -> Modifier.background(
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (theme.isLightMode) 0.24f else 0.08f),
                    brandAccent.copy(alpha = if (theme.isLightMode) 0.03f else 0.035f),
                    Color.White.copy(alpha = if (theme.isLightMode) 0.08f else 0.02f),
                ),
            ),
        )
        else -> Modifier.background(theme.SurfaceCard.copy(alpha = 0.96f))
    }

    val borderBrush = when {
        theme.isAmoled -> SolidColor(Color.White.copy(alpha = 0.14f))
        theme.isLightMode -> SolidColor(theme.Divider.copy(alpha = 0.65f))
        else -> Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.26f),
                brandAccent.copy(alpha = 0.24f),
                Color.White.copy(alpha = 0.09f),
            ),
        )
    }

    Box(
        modifier = modifier
            .widthIn(min = 412.dp, max = 468.dp)
            .fillMaxWidth(0.94f)
            .fillMaxHeight()
            .shadow(
                elevation = 24.dp,
                shape = drawerShape,
                clip = false,
                ambientColor = Color.Transparent,
                spotColor = Color.Black.copy(alpha = 0.45f),
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(drawerShape)
                .then(panelHazeModifier)
                .then(panelBackgroundModifier)
                .border(1.dp, borderBrush, drawerShape)
                .nonFocusableTap {},
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
            ) {
                DrawerHeader(
                    showName = showName,
                    entry = entry,
                    availableCount = available.size,
                    isMovieLike = isMovieLike,
                    brandAccent = brandAccent,
                    onClose = { onEvent(DetailsUiEvent.OnDismissTrackerDrawer) },
                )

                if (available.size > 1) {
                    Spacer(Modifier.height(12.dp))
                    DrawerProviderSwitcher(
                        available = available,
                        activeProviderId = entry?.descriptor?.id,
                        isMovieLike = isMovieLike,
                        onSelectTab = { providerId ->
                            onEvent(DetailsUiEvent.OnSelectTrackerTab(providerId))
                        },
                    )
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = if (theme.isLightMode) theme.Divider.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.09f))
                Spacer(Modifier.height(12.dp))

                if (entry == null) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        DrawerGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "No eligible connected trackers for this title. Connect a tracker under Settings -> Profiles & Accounts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = theme.TextMuted,
                            )
                        }
                    }
                    return@Column
                }

                val providerId = entry.descriptor.id
                val brandColor = Color(entry.descriptor.accentColorHex)
                val bound = entry.boundEntry
                val bounds = entry.releaseBounds
                val remote = entry.remoteStatus
                val isInLibrary = remote?.status != null && remote.status != UnifiedWatchStatus.NONE

                entry.feedbackMessage?.let { msg ->
                    DrawerFeedbackBanner(
                        message = msg,
                        isError = entry.feedbackIsError,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    )
                }

                if (bound != null && !entry.showSearchDrawer) {
                    val isMovieEntry = isMovieLike ||
                        bounds.format.equals("MOVIE", ignoreCase = true) ||
                        bound.remoteMediaId.startsWith("movie:", ignoreCase = true)

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(bodyScroll)
                                .padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            TrackerMatchSummaryCard(
                                entry = entry,
                                brandColor = brandColor,
                                isInLibrary = isInLibrary,
                                onRefresh = { onEvent(DetailsUiEvent.OnRefreshTrackerState(providerId)) },
                                onChangeMatch = { onEvent(DetailsUiEvent.OnToggleTrackerSearch(providerId)) },
                            )

                            TrackerStatusSection(
                                providerId = providerId,
                                editStatus = entry.editStatus,
                                isMovieEntry = isMovieEntry,
                                canMarkCompleted = bounds.canMarkCompleted,
                                isSaving = entry.isSaving,
                                brandColor = brandColor,
                                onSelectStatus = { status ->
                                    onEvent(DetailsUiEvent.OnSetTrackerRemoteStatus(providerId, status))
                                },
                            )

                            TrackerProgressSection(
                                providerId = providerId,
                                entry = entry,
                                isMovieEntry = isMovieEntry,
                                currentSeasonEpisodes = currentSeasonEpisodes,
                                brandColor = brandColor,
                                onEvent = onEvent,
                            )

                            TrackerRatingSection(
                                providerId = providerId,
                                entry = entry,
                                onEvent = onEvent,
                            )

                            DrawerPreferencesStrip(
                                entry = entry,
                                onToggleAutoSync = {
                                    onEvent(DetailsUiEvent.OnSetTrackerAutoSync(providerId, !entry.isAutoSyncEnabled))
                                },
                                onCycleBindPolicy = { next ->
                                    onEvent(DetailsUiEvent.OnSetTrackerBindPolicy(providerId, next))
                                },
                            )

                            TrackerAdvancedDrawerSection(
                                entry = entry,
                                isInLibrary = isInLibrary,
                                onOffsetChange = { next -> onEvent(DetailsUiEvent.OnSetTrackerOffset(providerId, next)) },
                                onUnlink = { onEvent(DetailsUiEvent.OnUnbindTrackerSeason(providerId)) },
                                onNeverTrack = { onEvent(DetailsUiEvent.OnBlockTrackerShow(providerId)) },
                                onRemoveRequest = { showRemoveConfirm = true },
                            )
                        }

                        DesktopVerticalScrollbar(
                            scrollState = bodyScroll,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = if (theme.isLightMode) theme.Divider.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.09f))
                    Spacer(Modifier.height(12.dp))

                    val awaitingInitialSimkl = providerId == TrackerIds.SIMKL && entry.remoteStatus == null && entry.isLoadingStatus
                    val canSaveEntry = !entry.isSaving && (providerId != TrackerIds.SIMKL || entry.remoteStatus != null)
                    DesktopButton(
                        onClick = { onEvent(DetailsUiEvent.OnPushTrackerRemoteUpdate(providerId)) },
                        enabled = canSaveEntry,
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                    ) {
                        if (entry.isSaving || awaitingInitialSimkl) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (entry.isSaving) "Saving to ${entry.descriptor.displayName}..." else "Checking ${entry.descriptor.displayName}...",
                                fontWeight = FontWeight.SemiBold,
                            )
                        } else {
                            Icon(
                                imageVector = if (isInLibrary) Icons.Default.Check else Icons.Default.Add,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = if (isInLibrary) "Save to ${entry.descriptor.displayName}" else "Add to ${entry.descriptor.displayName}",
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                } else {
                    TrackerSearchDrawerSection(
                        entry = entry,
                        brandColor = brandColor,
                        onEvent = onEvent,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = if (theme.isLightMode) theme.Divider.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.09f))
                    Spacer(Modifier.height(10.dp))

                    DrawerPreferencesStrip(
                        entry = entry,
                        onToggleAutoSync = {
                            onEvent(DetailsUiEvent.OnSetTrackerAutoSync(providerId, !entry.isAutoSyncEnabled))
                        },
                        onCycleBindPolicy = { next ->
                            onEvent(DetailsUiEvent.OnSetTrackerBindPolicy(providerId, next))
                        },
                    )
                }
            }
        }
    }

    if (showRemoveConfirm && entry != null) {
        val providerName = entry.descriptor.displayName
        CloudstreamAlertDialog(
            show = true,
            onDismissRequest = { showRemoveConfirm = false },
            title = { Text("Remove from $providerName?") },
            text = {
                Text(
                    "Remove '${entry.boundEntry?.remoteTitle ?: showName}' from your $providerName list? Your local watch history stays untouched.",
                )
            },
            confirmButton = {
                DesktopButton(
                    onClick = {
                        showRemoveConfirm = false
                        onEvent(DetailsUiEvent.OnRemoveFromTracker(entry.descriptor.id))
                    },
                    modifier = Modifier.height(40.dp),
                ) {
                    Text("Remove Entry")
                }
            },
            dismissButton = {
                DesktopOutlinedButton(
                    onClick = { showRemoveConfirm = false },
                    modifier = Modifier.height(40.dp),
                ) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun DrawerHeader(
    showName: String,
    entry: DetailsTrackerEntryState?,
    availableCount: Int,
    isMovieLike: Boolean,
    brandAccent: Color,
    onClose: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val chipShape = LocalDesktopButtonShapes.current.compact
    val activeIsMovie = isMovieLike ||
        entry?.releaseBounds?.format.equals("MOVIE", ignoreCase = true) ||
        entry?.boundEntry?.remoteMediaId?.startsWith("movie:", ignoreCase = true) == true

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = brandAccent.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, brandAccent.copy(alpha = 0.34f)),
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    if (entry != null) {
                        DesktopBadgeComponents.TrackerBrandIcon(
                            trackerId = entry.descriptor.id,
                            size = 20.dp,
                        )
                    } else {
                        Icon(Icons.Default.Sync, contentDescription = null, tint = brandAccent, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Media Tracking",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = theme.TextPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (availableCount == 1 && entry != null) {
                        val badgeLabel = formatTrackerProgressLabel(entry, activeIsMovie)
                        val boundScoreLabel = if (entry.boundEntry != null) {
                            val score100 = entry.remoteStatus?.score100
                            when {
                                score100 == null -> ""
                                score100 > 0 -> String.format(Locale.US, " • ★ %.1f/10", score100 / 10.0)
                                else -> " • Not rated"
                            }
                        } else {
                            ""
                        }
                        val badgeColor = when {
                            entry.boundEntry != null -> TrackerStatusGreen
                            entry.searchResults.isNotEmpty() -> TrackerStatusSky
                            else -> brandAccent
                        }
                        DesktopBadgePill(
                            text = "${trackerShortLabel(entry.descriptor.id)} • $badgeLabel$boundScoreLabel",
                            containerColor = badgeColor.copy(alpha = 0.14f),
                            contentColor = badgeColor,
                            shape = chipShape,
                            border = BorderStroke(0.8.dp, badgeColor.copy(alpha = 0.36f)),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = if (activeIsMovie) "$showName • Movie" else "$showName • Season ${entry?.mappedSeason ?: 1}",
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        DrawerCompactIconAction(
            icon = Icons.Default.Close,
            contentDescription = "Close Tracker Drawer",
            size = 34.dp,
            onClick = onClose,
        )
    }
}

@Composable
private fun DrawerProviderSwitcher(
    available: List<DetailsTrackerEntryState>,
    activeProviderId: String?,
    isMovieLike: Boolean,
    onSelectTab: (String) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val pillShape = RoundedCornerShape(12.dp)
    val railColor = when {
        theme.isLightMode -> theme.SurfaceElevated.copy(alpha = 0.65f)
        theme.isAmoled -> Color(0xFF101014)
        else -> Color.White.copy(alpha = 0.045f)
    }
    Surface(
        shape = pillShape,
        color = railColor,
        border = BorderStroke(0.8.dp, if (theme.isLightMode) theme.Divider.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            available.forEach { trackerEntry ->
                val selected = trackerEntry.descriptor.id == activeProviderId
                val brandColor = Color(trackerEntry.descriptor.accentColorHex)
                val tabIsMovie = isMovieLike ||
                    trackerEntry.releaseBounds.format.equals("MOVIE", ignoreCase = true) ||
                    trackerEntry.boundEntry?.remoteMediaId?.startsWith("movie:", ignoreCase = true) == true
                val subText = formatTrackerProgressLabel(trackerEntry, tabIsMovie)
                val subColor = when {
                    !selected -> theme.TextMuted.copy(alpha = 0.80f)
                    trackerEntry.boundEntry != null -> TrackerStatusGreen
                    trackerEntry.searchResults.isNotEmpty() -> TrackerStatusSky
                    else -> brandColor
                }
                val tabInteraction = remember { MutableInteractionSource() }
                Surface(
                    onClick = { onSelectTab(trackerEntry.descriptor.id) },
                    interactionSource = tabInteraction,
                    shape = RoundedCornerShape(9.dp),
                    color = if (selected) brandColor.copy(alpha = 0.16f) else Color.Transparent,
                    border = if (selected) BorderStroke(1.dp, brandColor.copy(alpha = 0.50f)) else null,
                    modifier = Modifier
                        .weight(1f)
                        .desktopInteractiveFocus(tabInteraction, RoundedCornerShape(9.dp))
                        .pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            DesktopBadgeComponents.TrackerBrandIcon(
                                trackerId = trackerEntry.descriptor.id,
                                size = 13.dp,
                            )
                            Text(
                                text = trackerShortLabel(trackerEntry.descriptor.id),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) theme.TextPrimary else theme.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (trackerEntry.isAutoSyncEnabled && trackerEntry.resolution !is MatchResolution.BlockedByUser) {
                                Box(modifier = Modifier.size(5.dp).background(TrackerStatusGreen, CircleShape))
                            }
                            Text(
                                text = subText,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = subColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerFeedbackBanner(
    message: String,
    isError: Boolean,
    modifier: Modifier = Modifier,
) {
    val bannerColor = if (isError) MaterialTheme.colorScheme.error else TrackerStatusGreen
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bannerColor.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, bannerColor.copy(alpha = 0.42f)),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (isError) Icons.Default.ErrorOutline else Icons.Default.Check,
                contentDescription = null,
                tint = bannerColor,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = message,
                color = bannerColor,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun trackerShortLabel(providerId: String): String = when (providerId) {
    TrackerIds.MAL -> "MAL"
    TrackerIds.SIMKL -> "SIMKL"
    else -> "AniList"
}

private fun formatTrackerProgressLabel(entry: DetailsTrackerEntryState, isMovie: Boolean): String = when {
    entry.resolution is MatchResolution.BlockedByUser -> "Off"
    entry.boundEntry != null -> {
        if (isMovie) {
            entry.remoteStatus?.status?.takeIf { it != UnifiedWatchStatus.NONE }?.label
                ?: if (entry.editProgress >= 1) "Watched" else "Linked"
        } else {
            val prog = entry.remoteStatus?.progress ?: entry.editProgress
            val tot = entry.remoteStatus?.totalEpisodes ?: entry.boundEntry.expectedTotalEpisodes?.toInt()
            if (tot != null && tot > 0) "$prog/$tot" else "Ep $prog"
        }
    }
    entry.searchResults.isNotEmpty() -> "Match Found"
    entry.bindPolicy == TrackerBindPolicy.MANUAL_PIN_ONLY -> "Manual"
    else -> "Link"
}
