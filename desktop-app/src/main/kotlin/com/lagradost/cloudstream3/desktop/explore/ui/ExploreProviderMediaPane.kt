package com.lagradost.cloudstream3.desktop.explore.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.explore.models.ExploreItem
import com.lagradost.cloudstream3.desktop.stremio.ManagedStremioAddon
import com.lagradost.cloudstream3.desktop.stremio.StremioAddonManager
import com.lagradost.cloudstream3.desktop.stremio.StremioAddonType
import com.lagradost.cloudstream3.desktop.stremio.matchesType
import com.lagradost.cloudstream3.desktop.ui.PremiumIcons
import com.lagradost.cloudstream3.desktop.ui.badges.DesktopBadgeComponents
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.common.storage.WatchHistory
import com.lagradost.player.impl.PlayerLinkHandler

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreProviderMediaPane(
    item: ExploreItem,
    watchHistory: WatchHistory?,
    characterOrJob: String?,
    onOpenAddonMode: ((ExploreItem) -> Unit)?,
    onNavigateToExtensions: ((Int) -> Unit)?,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    rating: Double? = null,
) {
    val theme = LocalDesktopTheme.current
    val addons by StremioAddonManager.addons.collectAsState()
    val enabled = remember(addons) { addons.filter { it.enabled } }
    val streams = remember(enabled) { enabled.filter { it.providesStreams } }
    var synopsisExpanded by remember(item.id) { mutableStateOf(false) }
    var synopsisOverflows by remember(item.id, item.description) { mutableStateOf(false) }
    var showAddons by remember(item.id) { mutableStateOf(false) }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = !compact).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ExploreProviderHero(item, characterOrJob, watchHistory, compact, rating)
            if (!compact && item.genres.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item.genres.filter(String::isNotBlank).distinct().take(4).forEach { genre ->
                        Surface(
                            color = theme.TextPrimary.copy(alpha = 0.08f),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                genre,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = theme.TextPrimary,
                            )
                        }
                    }
                }
            }
            item.description?.takeIf(String::isNotBlank)?.let { synopsis ->
                Text(
                    text = synopsis,
                    style = MaterialTheme.typography.bodyMedium,
                    color = theme.TextMuted,
                    maxLines = if (synopsisExpanded) Int.MAX_VALUE else if (compact) 2 else 7,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!synopsisExpanded) synopsisOverflows = it.hasVisualOverflow },
                )
                if (synopsisExpanded || synopsisOverflows) {
                    TextButton(onClick = { synopsisExpanded = !synopsisExpanded }) {
                        Text(if (synopsisExpanded) "Read less" else "Read more")
                    }
                }
            }
            if (enabled.isNotEmpty()) {
                TextButton(onClick = { showAddons = !showAddons }) {
                    Text(if (showAddons) "Hide installed add-ons" else "Installed add-ons (${enabled.size})")
                }
                if (showAddons) ExploreProviderAddonSection(enabled, streams)
            }
        }

        val openAddon = streams.isNotEmpty() && onOpenAddonMode != null
        val setupAddon = streams.isEmpty() && onNavigateToExtensions != null
        if (openAddon || setupAddon) {
            if (!compact) HorizontalDivider(color = theme.TextPrimary.copy(alpha = 0.16f))
            DesktopButton(
                onClick = {
                    if (openAddon) onOpenAddonMode.invoke(item)
                    else {
                        onDismissRequest()
                        onNavigateToExtensions?.invoke(3)
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = theme.TextPrimary,
                    contentColor = theme.Background,
                ),
            ) {
                Icon(
                    if (openAddon) Icons.Default.PlayArrow else Icons.Default.Settings,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(if (openAddon) addonActionLabel(watchHistory) else "Set up add-ons")
            }
        }
    }
}

private fun addonActionLabel(history: WatchHistory?): String {
    if (history == null || history.duration <= 0L) return "Play with add-ons"
    if (PlayerLinkHandler.isCompleted(history.position, history.duration)) return "Watch again with add-ons"
    val episode = listOfNotNull(history.season?.let { "S$it" }, history.episode?.let { "E$it" }).joinToString("")
    val progress = (history.position.toDouble() * 100 / history.duration).toInt().coerceIn(1, 99)
    val label = if (episode.isEmpty()) "Resume with add-ons" else "Resume $episode"
    return "$label ($progress%)"
}

@Composable
private fun ExploreProviderHero(
    item: ExploreItem,
    characterOrJob: String?,
    watchHistory: WatchHistory?,
    compact: Boolean,
    rating: Double?,
) {
    val theme = LocalDesktopTheme.current
    val typeLabel = when (item.type.lowercase()) {
        "movie" -> "Movie"
        "series" -> "TV series"
        "anime" -> "Anime"
        else -> item.type.replaceFirstChar { it.titlecase() }
    }
    val metadata = listOfNotNull(item.releaseYear, typeLabel.takeIf(String::isNotBlank)).joinToString("  ·  ")
    val posterContent: @Composable () -> Unit = {
        val poster = item.posterUrl?.takeIf(String::isNotBlank)
        if (poster != null) {
            AsyncImage(
                model = poster,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.width(if (compact) 54.dp else 152.dp)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, theme.TextPrimary.copy(alpha = 0.17f), RoundedCornerShape(12.dp)),
            )
        }
    }
    val titleContent: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = item.name,
                style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = theme.TextPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (metadata.isNotEmpty()) {
                    Text(metadata, style = MaterialTheme.typography.labelLarge, color = theme.TextMuted)
                }
                rating?.let { DesktopBadgeComponents.RatingGoldBadge(it) }
            }
            if (!characterOrJob.isNullOrBlank()) {
                Text(
                    text = if (characterOrJob.startsWith("as ", ignoreCase = true)) characterOrJob else "as $characterOrJob",
                    style = MaterialTheme.typography.bodySmall,
                    color = theme.TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (watchHistory != null && watchHistory.duration > 0L) {
                LinearProgressIndicator(
                    progress = { (watchHistory.position.toFloat() / watchHistory.duration).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }
        }
    }
    if (compact) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            posterContent()
            titleContent(Modifier.weight(1f))
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            posterContent()
            titleContent(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ExploreProviderAddonSection(
    enabledAddons: List<ManagedStremioAddon>,
    streamAddons: List<ManagedStremioAddon>,
) {
    val theme = LocalDesktopTheme.current
    var selectedAddonType by remember { mutableStateOf(StremioAddonType.STREAMING) }

    val subtitleAddons = remember(enabledAddons) { enabledAddons.filter { it.providesSubtitles } }
    val metadataAddons = remember(enabledAddons) { enabledAddons.filter { it.providesMetadata } }
    val catalogAddons = remember(enabledAddons) { enabledAddons.filter { it.providesCatalogs } }

    val displayedAddons = remember(enabledAddons, selectedAddonType) {
        enabledAddons.filter { it.matchesType(selectedAddonType) }
    }

    val availableFilterTypes = remember(enabledAddons) {
        listOf(
            StremioAddonType.STREAMING,
            StremioAddonType.SUBTITLES,
            StremioAddonType.METADATA,
            StremioAddonType.ALL,
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = PremiumIcons.Extensions,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "INSTALLED ADDONS",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = theme.TextMuted,
                )
            }
            if (displayedAddons.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                ) {
                    Text(
                        text = "${displayedAddons.size} Ready",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }

        // Smart Capability Filter Chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            availableFilterTypes.forEach { type ->
                val isSelected = selectedAddonType == type
                val count = when (type) {
                    StremioAddonType.ALL -> enabledAddons.size
                    StremioAddonType.STREAMING -> streamAddons.size
                    StremioAddonType.SUBTITLES -> subtitleAddons.size
                    StremioAddonType.METADATA -> metadataAddons.size
                    StremioAddonType.CATALOG -> catalogAddons.size
                    StremioAddonType.OTHER -> 0
                }
                val pillShape = RoundedCornerShape(6.dp)
                val chipInteraction = remember { MutableInteractionSource() }
                val chipBg = if (isSelected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                } else {
                    Color.White.copy(alpha = 0.04f)
                }
                val chipBorder = if (isSelected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                } else {
                    Color.White.copy(alpha = 0.08f)
                }
                val chipTextColor = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    theme.TextMuted
                }

                Surface(
                    shape = pillShape,
                    color = chipBg,
                    border = BorderStroke(0.5.dp, chipBorder),
                    modifier = Modifier
                        .clip(pillShape)
                        .hoverable(chipInteraction)
                        .desktopInteractiveFocus(interactionSource = chipInteraction, shape = pillShape)
                        .clickable(
                            interactionSource = chipInteraction,
                            indication = null,
                            onClick = { selectedAddonType = type },
                        ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = when (type) {
                                StremioAddonType.STREAMING -> "Streams"
                                StremioAddonType.SUBTITLES -> "Subtitles"
                                StremioAddonType.METADATA -> "Metadata"
                                StremioAddonType.ALL -> "All"
                                else -> type.label
                            },
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = chipTextColor,
                        )
                        Text(
                            text = "($count)",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = chipTextColor.copy(alpha = 0.8f),
                        )
                    }
                }
            }
        }

        if (displayedAddons.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color.White.copy(alpha = 0.03f),
                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.08f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = theme.TextMuted,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = when (selectedAddonType) {
                            StremioAddonType.STREAMING -> "No streaming addons active. Install a torrent/stream addon in Extensions to stream directly."
                            StremioAddonType.SUBTITLES -> "No subtitle addons active. Install subtitle providers in Extensions to resolve external subtitles."
                            StremioAddonType.METADATA -> "No metadata addons active."
                            else -> "No active addons in this category."
                        },
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = theme.TextMuted,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                displayedAddons.take(3).forEach { addon ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color.White.copy(alpha = 0.04f),
                        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.08f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                if (!addon.logoUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = addon.logoUrl,
                                        contentDescription = addon.name,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(RoundedCornerShape(4.dp)),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = addon.name.take(1).uppercase(),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                Text(
                                    text = addon.name,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = theme.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = when {
                                        addon.providesStreams -> MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                                        addon.providesSubtitles -> Color(0xFF00B4D8).copy(alpha = 0.15f)
                                        addon.providesMetadata -> Color(0xFFFFA726).copy(alpha = 0.15f)
                                        else -> Color.White.copy(alpha = 0.08f)
                                    },
                                ) {
                                    Text(
                                        text = when {
                                            addon.providesStreams -> "Stream"
                                            addon.providesSubtitles -> "Subtitles"
                                            addon.providesMetadata -> "Metadata"
                                            addon.providesCatalogs -> "Catalog"
                                            else -> "Addon"
                                        },
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = when {
                                            addon.providesStreams -> MaterialTheme.colorScheme.primary
                                            addon.providesSubtitles -> Color(0xFF00B4D8)
                                            addon.providesMetadata -> Color(0xFFFFA726)
                                            else -> theme.TextMuted
                                        },
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                    )
                                }
                                if (addon.version.isNotBlank()) {
                                    Text(
                                        text = "v${addon.version}",
                                        fontSize = 10.sp,
                                        color = theme.TextMuted.copy(alpha = 0.6f),
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF22C55E)),
                                )
                                Text(
                                    text = "Active",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFF22C55E),
                                )
                            }
                        }
                    }
                }
                if (displayedAddons.size > 3) {
                    Text(
                        text = "+ ${displayedAddons.size - 3} more active addons",
                        fontSize = 10.5.sp,
                        color = theme.TextMuted.copy(alpha = 0.7f),
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }
    }
}
