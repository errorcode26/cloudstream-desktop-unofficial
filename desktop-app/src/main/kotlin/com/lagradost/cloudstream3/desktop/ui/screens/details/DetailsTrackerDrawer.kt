package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.desktop.tracking.BindMode
import com.lagradost.cloudstream3.desktop.tracking.MatchResolution
import com.lagradost.cloudstream3.desktop.tracking.TrackerBindPolicy
import com.lagradost.cloudstream3.desktop.tracking.TrackerIds
import com.lagradost.cloudstream3.desktop.tracking.TrackerMediaCandidate
import com.lagradost.cloudstream3.desktop.tracking.TrackerRegistry
import com.lagradost.cloudstream3.desktop.tracking.UnifiedWatchStatus
import com.lagradost.cloudstream3.desktop.ui.LocalHazeState
import com.lagradost.cloudstream3.desktop.ui.badges.DesktopBadgeComponents
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopDirectionalFocusNavigation
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.components.handleEscapeKey
import com.lagradost.cloudstream3.desktop.ui.components.nonFocusableTap
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsTrackerEntryState
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsTrackersUiState
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEvent
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes
import com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import java.util.Locale

private val StatusGreen = Color(0xFF4ADE80)
private val StatusSky = Color(0xFF38BDF8)
private val StatusGold = Color(0xFFFBBF24)
private val StatusRose = Color(0xFFFB7185)
private val StatusAmber = Color(0xFFF59E0B)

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
                            entry.boundEntry != null -> StatusGreen
                            entry.searchResults.isNotEmpty() -> StatusSky
                            else -> brandAccent
                        }
                        Surface(
                            shape = chipShape,
                            color = badgeColor.copy(alpha = 0.14f),
                            border = BorderStroke(0.8.dp, badgeColor.copy(alpha = 0.36f)),
                        ) {
                            Text(
                                text = "${trackerShortLabel(entry.descriptor.id)} • $badgeLabel$boundScoreLabel",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = badgeColor,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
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
                    trackerEntry.boundEntry != null -> StatusGreen
                    trackerEntry.searchResults.isNotEmpty() -> StatusSky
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
                                Box(modifier = Modifier.size(5.dp).background(StatusGreen, CircleShape))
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
    val bannerColor = if (isError) MaterialTheme.colorScheme.error else StatusGreen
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrackerMatchSummaryCard(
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
                        Surface(
                            shape = chipShape,
                            color = if (isInLibrary) StatusGreen.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f),
                            border = BorderStroke(
                                0.8.dp,
                                if (isInLibrary) StatusGreen.copy(alpha = 0.42f) else theme.Divider.copy(alpha = 0.45f),
                            ),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .background(if (isInLibrary) StatusGreen else theme.TextMuted, CircleShape),
                                )
                                Text(
                                    text = if (isInLibrary) "In List" else "Not Listed",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isInLibrary) StatusGreen else theme.TextMuted,
                                )
                            }
                        }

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
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            },
                        ) {
                            Surface(
                                shape = chipShape,
                                color = brandColor.copy(alpha = 0.13f),
                                border = BorderStroke(0.8.dp, brandColor.copy(alpha = 0.36f)),
                            ) {
                                Text(
                                    text = modeLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = brandColor,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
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
private fun TrackerStatusSection(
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
private fun TrackerProgressSection(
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
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isMovieWatched) brandColor.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f),
                ) {
                    Text(
                        text = if (isMovieWatched) "Watched" else "Unwatched",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isMovieWatched) brandColor else theme.TextMuted,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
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
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = brandColor.copy(alpha = 0.14f),
                    border = BorderStroke(0.8.dp, brandColor.copy(alpha = 0.30f)),
                ) {
                    Text(
                        text = "Ep ${entry.editProgress}$totalLabel",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = brandColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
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
private fun TrackerRatingSection(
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
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (entry.editScore > 0) StatusGold.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f),
                ) {
                    val scoreLabel = when {
                        providerId == TrackerIds.SIMKL && entry.remoteStatus == null && entry.isLoadingStatus -> "Checking…"
                        providerId == TrackerIds.SIMKL && entry.remoteStatus == null -> "Unavailable"
                        entry.editScore > 0 -> String.format(Locale.US, "%.1f / 10", entry.editScore / 10.0)
                        else -> "Unrated"
                    }
                    Text(
                        text = scoreLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (entry.editScore > 0) StatusGold else theme.TextMuted,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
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
private fun DrawerPreferencesStrip(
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
            accent = if (entry.isAutoSyncEnabled) StatusGreen else theme.TextMuted,
            active = entry.isAutoSyncEnabled,
            showDot = true,
            onClick = onToggleAutoSync,
            modifier = Modifier.weight(1f),
        )
        DrawerPreferenceTile(
            label = "Match",
            value = policyValue,
            accent = if (isAutoMatch) StatusSky else theme.TextPrimary,
            active = isAutoMatch,
            showDot = false,
            onClick = { onCycleBindPolicy(nextPolicy) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DrawerPreferenceTile(
    label: String,
    value: String,
    accent: Color,
    active: Boolean,
    showDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    val tileShape = LocalDesktopButtonShapes.current.compact
    val interaction = remember { MutableInteractionSource() }
    val bg = when {
        active -> accent.copy(alpha = 0.12f)
        theme.isLightMode -> theme.SurfaceElevated.copy(alpha = 0.7f)
        theme.isAmoled -> Color(0xFF121216)
        else -> Color.White.copy(alpha = 0.05f)
    }
    val borderColor = when {
        active -> accent.copy(alpha = 0.40f)
        theme.isLightMode -> theme.Divider.copy(alpha = 0.55f)
        else -> Color.White.copy(alpha = 0.10f)
    }

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = tileShape,
        color = bg,
        border = BorderStroke(0.9.dp, borderColor),
        modifier = modifier
            .height(38.dp)
            .desktopInteractiveFocus(interaction, tileShape)
            .pointerHoverIcon(PointerIcon.Hand),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 11.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (showDot) {
                    Box(modifier = Modifier.size(6.dp).background(accent, CircleShape))
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.TextMuted,
                    maxLines = 1,
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (active) accent else theme.TextPrimary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TrackerAdvancedDrawerSection(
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
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = StatusAmber.copy(alpha = 0.16f),
                    ) {
                        val prefix = if (entry.editOffset > 0) "+" else ""
                        Text(
                            text = "Offset $prefix${entry.editOffset}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.Bold,
                            color = StatusAmber,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp),
                        )
                    }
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

@Composable
private fun DrawerStepperControl(
    valueLabel: String,
    canDecrement: Boolean,
    canIncrement: Boolean,
    decrementDescription: String,
    incrementDescription: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = LocalDesktopButtonShapes.current.compact
    val decInteraction = remember { MutableInteractionSource() }
    val incInteraction = remember { MutableInteractionSource() }
    val dividerColor = if (theme.isLightMode) theme.Divider.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.12f)

    Surface(
        shape = shape,
        color = if (theme.isLightMode) theme.SurfaceElevated.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.055f),
        border = BorderStroke(0.9.dp, dividerColor),
        modifier = Modifier.height(34.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxHeight()
                    .width(34.dp)
                    .desktopInteractiveFocus(decInteraction, RoundedCornerShape(topStart = 7.dp, bottomStart = 7.dp), enabled = canDecrement)
                    .then(if (canDecrement) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                    .clickable(interactionSource = decInteraction, indication = null, enabled = canDecrement, onClick = onDecrement),
            ) {
                Icon(
                    Icons.Default.Remove,
                    contentDescription = decrementDescription,
                    tint = if (canDecrement) theme.TextPrimary else theme.TextMuted.copy(alpha = 0.35f),
                    modifier = Modifier.size(15.dp),
                )
            }
            Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(dividerColor))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.widthIn(min = 52.dp).padding(horizontal = 10.dp),
            ) {
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = theme.TextPrimary,
                )
            }
            Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(dividerColor))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxHeight()
                    .width(34.dp)
                    .desktopInteractiveFocus(incInteraction, RoundedCornerShape(topEnd = 7.dp, bottomEnd = 7.dp), enabled = canIncrement)
                    .then(if (canIncrement) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                    .clickable(interactionSource = incInteraction, indication = null, enabled = canIncrement, onClick = onIncrement),
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = incrementDescription,
                    tint = if (canIncrement) theme.TextPrimary else theme.TextMuted.copy(alpha = 0.35f),
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun DrawerCompactIconAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    size: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = LocalDesktopButtonShapes.current.icon
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsKeyboardFocusedAsState()

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = shape,
        color = when {
            hovered || focused -> if (theme.isLightMode) theme.SurfaceElevated else Color.White.copy(alpha = 0.14f)
            theme.isLightMode -> theme.SurfaceElevated.copy(alpha = 0.72f)
            else -> Color.White.copy(alpha = 0.06f)
        },
        border = BorderStroke(
            0.9.dp,
            when {
                hovered || focused -> if (theme.isLightMode) theme.Accent.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.28f)
                theme.isLightMode -> theme.Divider.copy(alpha = 0.5f)
                else -> Color.White.copy(alpha = 0.10f)
            },
        ),
        modifier = Modifier
            .size(size)
            .desktopInteractiveFocus(interaction, shape)
            .pointerHoverIcon(PointerIcon.Hand),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = theme.TextPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun DrawerGlassCard(
    modifier: Modifier = Modifier,
    accentTint: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = RoundedCornerShape(14.dp)
    val baseFill = when {
        theme.isLightMode -> Color.White.copy(alpha = 0.64f)
        theme.isAmoled -> Color(0xFF111115)
        else -> Color.White.copy(alpha = 0.052f)
    }
    val borderColor = when {
        accentTint != null -> accentTint.copy(alpha = if (theme.isLightMode) 0.35f else 0.26f)
        theme.isLightMode -> theme.Divider.copy(alpha = 0.50f)
        else -> Color.White.copy(alpha = 0.10f)
    }
    Surface(
        shape = shape,
        color = baseFill,
        border = BorderStroke(0.9.dp, borderColor),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
private fun DrawerSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val theme = LocalDesktopTheme.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title.uppercase(Locale.US),
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.5.sp),
            fontWeight = FontWeight.SemiBold,
            color = theme.TextMuted,
        )
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                content = trailing,
            )
        }
    }
}

@Composable
private fun TrackerPosterThumbnail(
    posterUrl: String?,
    trackerId: String,
    brandColor: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalPlatformContext.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(brandColor.copy(alpha = 0.14f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), shape),
        contentAlignment = Alignment.Center,
    ) {
        DesktopBadgeComponents.TrackerBrandIcon(trackerId = trackerId, size = 18.dp)
        if (!posterUrl.isNullOrBlank()) {
            AsyncImage(
                model = remember(posterUrl, context) {
                    ImageRequest.Builder(context)
                        .data(posterUrl)
                        .size(160, 240)
                        .crossfade(true)
                        .build()
                },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun TrackerSearchDrawerSection(
    entry: DetailsTrackerEntryState,
    brandColor: Color,
    onEvent: (DetailsUiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    val chipShape = LocalDesktopButtonShapes.current.compact
    val providerId = entry.descriptor.id
    val providerName = entry.descriptor.displayName
    val listState = rememberLazyListState()
    val candidates = entry.searchResults

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (entry.boundEntry != null) {
            DrawerGlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Switch $providerName Match",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = theme.TextPrimary,
                        )
                        Text(
                            text = "Currently linking Season ${entry.mappedSeason}",
                            style = MaterialTheme.typography.labelSmall,
                            color = theme.TextMuted,
                        )
                    }
                    DesktopOutlinedButton(
                        onClick = { onEvent(DetailsUiEvent.OnToggleTrackerSearch(providerId)) },
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text("Back", fontSize = 12.sp)
                    }
                }
            }
        } else if (entry.resolution is MatchResolution.BlockedByUser) {
            DrawerGlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Tracking paused for Season ${entry.mappedSeason} on $providerName.",
                    style = MaterialTheme.typography.bodySmall,
                    color = theme.TextMuted,
                )
            }
        } else if (candidates.isNotEmpty()) {
            val topCand = candidates.first()
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = StatusSky.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, StatusSky.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Suggested Match on $providerName",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = StatusSky,
                        )
                        Text(
                            text = topCand.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = theme.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        onClick = { onEvent(DetailsUiEvent.OnPinTrackerCandidate(providerId, topCand)) },
                        shape = chipShape,
                        color = StatusSky,
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text(
                            text = "Quick Link",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0A0E17),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        } else {
            val infoText = when (val res = entry.resolution) {
                is MatchResolution.NeedsConfirmation -> res.reason
                is MatchResolution.Skipped -> res.reason
                else -> "Search and pin exact $providerName entry for Season ${entry.mappedSeason}."
            }
            Text(text = infoText, style = MaterialTheme.typography.bodySmall, color = theme.TextMuted)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = entry.searchQuery,
                onValueChange = { onEvent(DetailsUiEvent.OnTrackerSearchQueryChange(providerId, it)) },
                placeholder = { Text("Search $providerName...") },
                singleLine = true,
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp), tint = theme.TextMuted)
                },
                modifier = Modifier.weight(1f),
            )
            DesktopOutlinedButton(
                onClick = { onEvent(DetailsUiEvent.OnSearchTrackerCandidates(providerId)) },
                enabled = !entry.isSearching && entry.searchQuery.isNotBlank(),
                border = BorderStroke(1.dp, if (theme.isLightMode) theme.Divider else Color.White.copy(alpha = 0.22f)),
                contentPadding = PaddingValues(horizontal = 14.dp),
                modifier = Modifier.height(50.dp),
            ) {
                if (entry.isSearching) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = brandColor)
                } else {
                    Text("Search", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = theme.TextPrimary)
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (candidates.isEmpty() && !entry.isSearching) {
                val emptyHint = when {
                    entry.hasSearched && entry.searchQuery.isNotBlank() ->
                        "No $providerName matches found for '${entry.searchQuery}'. Try editing the title above."
                    providerId == TrackerIds.ANILIST || providerId == TrackerIds.MAL ->
                        "Search by English or Romaji title to pick the exact $providerName entry."
                    else ->
                        "Search by title to pick the exact $providerName entry."
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = emptyHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = theme.TextMuted,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(end = 10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(candidates, key = { "${it.providerId}:${it.remoteMediaId}" }) { candidate ->
                        DrawerCandidateRow(
                            candidate = candidate,
                            brandColor = brandColor,
                            shortTag = entry.descriptor.shortTag,
                            isSelected = entry.boundEntry?.remoteMediaId == candidate.remoteMediaId,
                            onSelect = { onEvent(DetailsUiEvent.OnPinTrackerCandidate(providerId, candidate)) },
                        )
                    }
                }
                DesktopVerticalScrollbar(
                    listState = listState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                )
            }
        }

        if (entry.boundEntry == null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                if (entry.resolution is MatchResolution.BlockedByUser) {
                    DesktopOutlinedButton(
                        onClick = { onEvent(DetailsUiEvent.OnUnbindTrackerSeason(providerId)) },
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("Allow Tracking")
                    }
                } else {
                    DesktopTextButton(
                        onClick = { onEvent(DetailsUiEvent.OnBlockTrackerShow(providerId)) },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Don't track this title on $providerName", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerCandidateRow(
    candidate: TrackerMediaCandidate,
    brandColor: Color,
    shortTag: String,
    isSelected: Boolean,
    onSelect: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val chipShape = LocalDesktopButtonShapes.current.compact
    val pct = candidate.matchScore?.times(100)?.toInt()?.coerceIn(1, 100)
    val rowInteraction = remember { MutableInteractionSource() }

    Surface(
        onClick = onSelect,
        interactionSource = rowInteraction,
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) brandColor.copy(alpha = 0.14f) else if (theme.isLightMode) Color.White.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.052f),
        border = BorderStroke(1.dp, if (isSelected) brandColor else if (theme.isLightMode) theme.Divider.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f)),
        modifier = Modifier
            .fillMaxWidth()
            .desktopInteractiveFocus(rowInteraction, RoundedCornerShape(12.dp))
            .pointerHoverIcon(PointerIcon.Hand),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TrackerPosterThumbnail(
                posterUrl = candidate.posterUrl,
                trackerId = candidate.providerId,
                brandColor = brandColor,
                modifier = Modifier.size(width = 42.dp, height = 58.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = candidate.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isSelected) brandColor else theme.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = buildList {
                    candidate.format?.let { add(it) }
                    candidate.seasonYear?.let { add(it.toString()) }
                    candidate.episodes?.let { add("$it eps") }
                    add("$shortTag #${candidate.remoteMediaId}")
                }.joinToString(" • ")
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = theme.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (pct != null && pct >= 75) {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = StatusGreen.copy(alpha = 0.14f),
                        border = BorderStroke(0.6.dp, StatusGreen.copy(alpha = 0.35f)),
                    ) {
                        Text(
                            text = "$pct% Match",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = StatusGreen,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp),
                        )
                    }
                }
            }
            Surface(
                shape = chipShape,
                color = if (isSelected) brandColor else brandColor.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, brandColor.copy(alpha = 0.45f)),
            ) {
                Text(
                    text = if (isSelected) "Pinned" else "Pin Match",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSelected) Color.White else brandColor,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                )
            }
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
