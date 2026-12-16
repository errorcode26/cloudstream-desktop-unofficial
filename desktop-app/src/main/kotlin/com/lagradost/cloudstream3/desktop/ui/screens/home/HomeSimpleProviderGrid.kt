package com.lagradost.cloudstream3.desktop.ui.screens.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.torrent.DesktopTorrentEngine
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus

@Composable
internal fun HomeSimpleProviderGrid(
    allProviders: List<MainAPI>,
    activeProviders: List<String>,
    providerTypeFilter: Set<TvType>,
    pluginIcons: Map<String, String>,
    onSelectProvider: (provider: MainAPI, pKey: String) -> Unit,
    onCustomizeProvider: (provider: MainAPI) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filteredProviders = if (providerTypeFilter.isEmpty()) {
        allProviders
    } else {
        allProviders.filter { p -> p.supportedTypes.any { it in providerTypeFilter } }
    }
    val sortedProviders = filteredProviders.sortedBy { it.name }
    val duplicateHomeNames = remember(sortedProviders) {
        sortedProviders.groupBy { it.name }.filterValues { it.size > 1 }.keys
    }

    val gridState = rememberLazyGridState()
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = 250.dp),
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
            .desktopDragScroll(gridState, Orientation.Vertical)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(sortedProviders.size, key = { index -> "${sortedProviders[index].name}_${sortedProviders[index].mainUrl}_${sortedProviders[index].sourcePlugin}_$index" }) { index ->
            val provider = sortedProviders[index]
            val pKey = com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository.getProviderKey(provider)
            val isSingleNameUnique = sortedProviders.count { it.name == provider.name } == 1
            val isActive = activeProviders.contains(pKey) || (isSingleNameUnique && activeProviders.contains(provider.name))

            val itemInteraction = remember { MutableInteractionSource() }
            val isHovered by itemInteraction.collectIsHoveredAsState()
            val itemShape = RoundedCornerShape(8.dp)
            val cardBackground by animateColorAsState(
                when {
                    isActive -> MaterialTheme.colorScheme.primaryContainer
                    isHovered -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
                    else -> MaterialTheme.colorScheme.surface
                },
            )
            val cardBorderColor by animateColorAsState(
                when {
                    isActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                    isHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(itemShape)
                    .background(cardBackground)
                    .border(BorderStroke(1.dp, cardBorderColor), itemShape)
                    .hoverable(itemInteraction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .desktopInteractiveFocus(interactionSource = itemInteraction, shape = itemShape, showRing = false)
                    .clickable(interactionSource = itemInteraction, indication = null) {
                        onSelectProvider(provider, pKey)
                    }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val url = fuzzyMatchPluginIcon(provider.name, pluginIcons)
                if (url != null) {
                    coil3.compose.AsyncImage(
                        model = url,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                } else {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Extension,
                            contentDescription = null,
                            tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                }

                Column(modifier = Modifier.weight(1f)) {
                    val repoTag = if (provider.name in duplicateHomeNames) {
                        com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository.getRepoDisplayLabel(provider.sourcePlugin)
                    } else {
                        null
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            provider.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = if (isActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (!repoTag.isNullOrBlank()) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                "($repoTag)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isActive) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!isActive && provider.mainPage.isEmpty()) {
                            Text(
                                "Select to load catalogs",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                "${provider.mainPage.size} catalogs",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isActive) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (DesktopTorrentEngine.isTorrentProvider(provider)) {
                            val isHybrid = DesktopTorrentEngine.isHybridTorrentProvider(provider)
                            Spacer(modifier = Modifier.width(6.dp))
                            DesktopBadgePill(
                                text = if (isHybrid) "⚡ Hybrid" else "⚡ Torrent",
                                containerColor = (if (isHybrid) Color(0xFF2563EB) else Color(0xFFF59E0B)).copy(alpha = 0.2f),
                                contentColor = if (isHybrid) Color(0xFF60A5FA) else Color(0xFFF59E0B),
                                shape = RoundedCornerShape(4.dp),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            )
                        }
                    }
                }

                com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton(onClick = {
                    if (!isActive && provider.mainPage.isEmpty()) {
                        AppToastManager.showInfo("Select this plugin first to load its catalogs.")
                    } else {
                        onCustomizeProvider(provider)
                    }
                }) {
                    Icon(
                        Icons.Default.Tune,
                        contentDescription = "Customize Catalogs",
                        tint = if (!isActive && provider.mainPage.isEmpty()) {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        } else if (isActive) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}
