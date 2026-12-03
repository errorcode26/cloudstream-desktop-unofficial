package com.lagradost.cloudstream3.desktop.explore.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.TvSeriesSearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.explore.models.ExploreItem
import com.lagradost.cloudstream3.desktop.explore.models.ProviderMatch
import com.lagradost.cloudstream3.desktop.explore.viewmodel.PickerSearchThrottle
import com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private val titleSeparators = Regex("""[^\p{L}\p{M}\p{N}]+""")
private val seriesTypes = setOf(TvType.TvSeries, TvType.AsianDrama, TvType.Anime, TvType.Cartoon)
private val movieTypes = setOf(TvType.Movie, TvType.AnimeMovie)
private val animeTypes = setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)
private fun String.matchTitle() = lowercase().replace(titleSeparators, " ").trim()

private fun ProviderMatch.rowKey() = providerName + "\u0000" + searchResponse.url

internal enum class PickerMatchGroup(val label: String) {
    EXACT("Exact matches"),
    SAME_TITLE("Same title · year unconfirmed"),
    OTHER("Other matches"),
}

internal fun ProviderMatch.pickerMatchGroup(item: ExploreItem): PickerMatchGroup {
    val title = item.name.matchTitle()
    if (title.isEmpty()) return PickerMatchGroup.OTHER
    val candidateTitle = displayTitle.matchTitle()
    val expectedType = when (item.type.lowercase()) {
        "series" -> seriesTypes
        "movie" -> movieTypes
        "anime" -> animeTypes
        else -> null
    }
    if (expectedType != null && searchResponse.type !in expectedType) return PickerMatchGroup.OTHER

    val year = pickerResultYear(title)
    if (candidateTitle != title && (year == null || candidateTitle != "$title $year")) return PickerMatchGroup.OTHER
    val expectedYear = item.releaseYear?.take(4)?.toIntOrNull()
    return when {
        expectedYear == null || year == expectedYear -> PickerMatchGroup.EXACT
        year == null -> PickerMatchGroup.SAME_TITLE
        else -> PickerMatchGroup.OTHER
    }
}

internal fun ProviderMatch.pickerResultYear(normalizedTitle: String): Int? {
    val structuredYear = when (val response = searchResponse) {
        is MovieSearchResponse -> response.year
        is TvSeriesSearchResponse -> response.year
        else -> null
    }?.takeIf { it in 1900..2099 }
    if (structuredYear != null) return structuredYear
    val prefix = "$normalizedTitle "
    val raw = searchResponse.name.matchTitle()
    return raw.takeIf { normalizedTitle.isNotEmpty() && it.startsWith(prefix) }
        ?.removePrefix(prefix)?.substringBefore(' ')?.takeIf { it.length == 4 }
        ?.toIntOrNull()?.takeIf { it in 1900..2099 }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreProviderSourcesPane(
    item: ExploreItem,
    matches: List<ProviderMatch>,
    isSearching: Boolean,
    onDismissRequest: () -> Unit,
    onSelectMatch: (ProviderMatch) -> Unit,
    onNavigateToExtensions: ((Int) -> Unit)?,
    modifier: Modifier = Modifier,
    onRefresh: (() -> Unit)? = null,
) {
    val theme = LocalDesktopTheme.current
    val pluginIcons by DesktopRepositoryManager.remotePluginIcons.collectAsState()
    val distinctMatches = remember(matches) { matches.distinctBy { it.rowKey() } }
    val providerNames = remember(distinctMatches) { distinctMatches.map { it.providerName }.toSet() }
    val providerIcons = remember(providerNames, pluginIcons) {
        providerNames.associateWith(DesktopRepositoryManager::getPluginIcon)
    }
    val filters = remember(distinctMatches) {
        linkedMapOf(
            "All" to distinctMatches,
            "4K UHD" to distinctMatches.filter { it.qualityText?.contains("4k", ignoreCase = true) == true },
            "1080p" to distinctMatches.filter { it.qualityText?.contains("1080") == true },
        )
    }
    var quality by remember(item.id) { mutableStateOf("All") }
    val visibleMatches = filters.getValue(quality)
    val groups = remember(item.name, item.releaseYear, item.type, visibleMatches) {
        visibleMatches.groupBy { it.pickerMatchGroup(item) }
    }
    val scrollState = key(item.id, quality) { rememberLazyListState() }
    val hasExactMatches = groups[PickerMatchGroup.EXACT].orEmpty().isNotEmpty()
    val selectedTitle = remember(item.name) { item.name.matchTitle() }
    var hasScrolled by remember(scrollState) { mutableStateOf(false) }
    LaunchedEffect(scrollState) {
        snapshotFlow { scrollState.isScrollInProgress }.first { it }
        hasScrolled = true
    }
    LaunchedEffect(scrollState, hasExactMatches) {
        if (hasExactMatches && !hasScrolled && !scrollState.isScrollInProgress) {
            scrollState.requestScrollToItem(0)
        }
    }
    var coolingDown by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id, isSearching, coolingDown) {
        if (isSearching) {
            coolingDown = true
        } else if (coolingDown) {
            delay(PickerSearchThrottle.INTERVAL_MILLIS)
            coolingDown = false
        }
    }

    val shape = RoundedCornerShape(22.dp)
    val panelTop = theme.SurfaceElevated.copy(alpha = 0.87f)
    val panelBottom = theme.SurfaceCard.copy(alpha = 0.96f)
    Column(
        modifier.clip(shape)
            .background(Brush.verticalGradient(listOf(panelTop, panelBottom)))
            .border(1.dp, Brush.verticalGradient(listOf(theme.TextPrimary.copy(alpha = 0.18f), theme.TextPrimary.copy(alpha = 0.05f))), shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Where to watch", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = theme.TextPrimary)
            if (onRefresh != null) {
                DesktopOutlinedButton(
                    enabled = !isSearching && !coolingDown,
                    onClick = {
                        if (!isSearching && !coolingDown) {
                            coolingDown = true
                            onRefresh()
                        }
                    },
                ) {
                    if (isSearching) CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isSearching) "Searching…" else "Refresh")
                }
            } else if (isSearching && distinctMatches.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                    Text("Searching…", style = MaterialTheme.typography.labelMedium, color = theme.TextMuted)
                }
            }
        }
        if (distinctMatches.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                filters.forEach { (name, results) ->
                    if (name == "All" || results.isNotEmpty() || name == quality) {
                        ProviderFilterPill("$name (${results.size})", selected = quality == name, onClick = { quality = name })
                    }
                }
            }
        }
        if (visibleMatches.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (isSearching && onRefresh == null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    if (!isSearching) Icon(Icons.Default.Search, contentDescription = null, tint = theme.TextMuted)
                    Text(
                        when {
                            isSearching -> "Searching extensions…"
                            quality != "All" -> "No matches at this quality"
                            else -> "No extension matches found"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = theme.TextPrimary,
                    )
                    if (!isSearching && quality == "All" && onNavigateToExtensions != null) {
                        DesktopOutlinedButton(onClick = {
                            onDismissRequest()
                            onNavigateToExtensions(0)
                        }) { Text("Browse extensions") }
                    }
                }
            }
        } else {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(
                    state = scrollState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(end = 12.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PickerMatchGroup.entries.forEach { group ->
                        val groupMatches = groups[group].orEmpty()
                        if (groupMatches.isEmpty()) return@forEach
                        item(key = group.name, contentType = "heading") { MatchSectionLabel(group.label) }
                        items(groupMatches, key = { it.rowKey() }, contentType = { "match" }) { match ->
                            ProviderStreamCard(
                                match = match,
                                iconUrl = providerIcons[match.providerName],
                                year = match.pickerResultYear(selectedTitle),
                                onClick = { onSelectMatch(match) },
                            )
                        }
                    }
                }
                DesktopVerticalScrollbar(scrollState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun MatchSectionLabel(label: String, modifier: Modifier = Modifier) {
    Text(
        text = label,
        modifier = modifier.padding(start = 12.dp, top = 8.dp, bottom = 2.dp),
        style = MaterialTheme.typography.labelMedium,
        color = LocalDesktopTheme.current.TextMuted,
    )
}
