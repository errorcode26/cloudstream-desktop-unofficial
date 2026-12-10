package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.tracking.MatchResolution
import com.lagradost.cloudstream3.desktop.tracking.TrackerIds
import com.lagradost.cloudstream3.desktop.tracking.TrackerMediaCandidate
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsTrackerEntryState
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEvent
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes

@Composable
internal fun TrackerSearchDrawerSection(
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
                color = TrackerStatusSky.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, TrackerStatusSky.copy(alpha = 0.35f)),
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
                            color = TrackerStatusSky,
                        )
                        Text(
                            text = topCand.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = theme.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DesktopBadgePill(
                        text = "Quick Link",
                        containerColor = TrackerStatusSky,
                        contentColor = Color(0xFF0A0E17),
                        shape = chipShape,
                        fontWeight = FontWeight.Bold,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        onClick = { onEvent(DetailsUiEvent.OnPinTrackerCandidate(providerId, topCand)) },
                    )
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
                    DesktopBadgePill(
                        text = "$pct% Match",
                        containerColor = TrackerStatusGreen.copy(alpha = 0.14f),
                        contentColor = TrackerStatusGreen,
                        shape = RoundedCornerShape(5.dp),
                        border = BorderStroke(0.6.dp, TrackerStatusGreen.copy(alpha = 0.35f)),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 1.5.dp),
                    )
                }
            }
            DesktopBadgePill(
                text = if (isSelected) "Pinned" else "Pin Match",
                containerColor = if (isSelected) brandColor else brandColor.copy(alpha = 0.14f),
                contentColor = if (isSelected) Color.White else brandColor,
                shape = chipShape,
                border = BorderStroke(1.dp, brandColor.copy(alpha = 0.45f)),
                fontWeight = FontWeight.Bold,
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp),
            )
        }
    }
}
