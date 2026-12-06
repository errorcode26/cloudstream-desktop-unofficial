package com.lagradost.cloudstream3.desktop.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.lagradost.cloudstream3.desktop.stremio.ManagedStremioAddon
import com.lagradost.cloudstream3.desktop.stremio.StremioAddonManager
import com.lagradost.cloudstream3.desktop.stremio.StremioAddonType
import com.lagradost.cloudstream3.desktop.stremio.matchesType
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopSwitch
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.ExtensionAdaptiveGrid
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.ExtensionEmptyStateCard
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.ExtensionSearchToolbar
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.ExtensionSectionHeader
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.ExtensionUrlInstallBar
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.ExtensionsViewModel
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.contract.ExtensionsUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.settings.dialogs.AddonDetailsDialog
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig

@Composable
fun SettingsAddons(
    viewModel: ExtensionsViewModel,
    onNavigate: ((Config) -> Unit)? = null,
    isInsideSettings: Boolean = false,
) {
    val uiState by viewModel.uiState.collectAsState()
    val addons by StremioAddonManager.addons.collectAsState()

    var inputUrl by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var selectedTypeFilter by remember { mutableStateOf(StremioAddonType.ALL) }
    val filteredAddons = remember(addons, selectedTypeFilter, searchQuery) {
        val q = searchQuery.trim()
        addons.filter { addon ->
            val matchesCat = addon.matchesType(selectedTypeFilter)
            val matchesQuery = q.isEmpty() ||
                addon.name.contains(q, ignoreCase = true) ||
                addon.description.contains(q, ignoreCase = true) ||
                addon.manifestUrl.contains(q, ignoreCase = true)
            matchesCat && matchesQuery
        }
    }
    LaunchedEffect(uiState.stremioAddonStatus) {
        if (uiState.stremioAddonStatus?.first == true) {
            inputUrl = ""
        }
    }

    var addonToDelete by remember { mutableStateOf<ManagedStremioAddon?>(null) }
    var selectedAddonForDetails by remember { mutableStateOf<ManagedStremioAddon?>(null) }

    // Confirmation Dialog for Deletion (Rule 9.1: CloudstreamAlertDialog)
    addonToDelete?.let { addon ->
        CloudstreamAlertDialog(
            show = true,
            onDismissRequest = { addonToDelete = null },
            title = { Text("Remove Stremio Addon") },
            text = {
                Text("Are you sure you want to remove '${addon.name}'? You can re-install this manifest anytime.")
            },
            confirmButton = {
                DesktopTextButton(
                    onClick = {
                        viewModel.onEvent(ExtensionsUiEvent.OnRemoveStremioAddon(addon.manifestUrl))
                        addonToDelete = null
                    },
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                DesktopTextButton(onClick = { addonToDelete = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    // Addon Details Inspector Dialog (Rule 9.1: CloudstreamCustomDialog)
    selectedAddonForDetails?.let { addon ->
        AddonDetailsDialog(
            addon = addon,
            onDismiss = { selectedAddonForDetails = null },
            onRefresh = {
                viewModel.onEvent(ExtensionsUiEvent.OnRefreshStremioAddon(addon.manifestUrl))
                selectedAddonForDetails = null
            },
            onDelete = {
                addonToDelete = addon
                selectedAddonForDetails = null
            },
            onToggleEnabled = { enabled ->
                viewModel.onEvent(ExtensionsUiEvent.OnSetStremioAddonEnabled(addon.manifestUrl, enabled))
            },
        )
    }

    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()

    BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
        val isCompactHeight = maxHeight < 780.dp
        val isCompactWidth = maxWidth < 900.dp
        val addonGridMinSize = if (isCompactWidth) 360.dp else (posterWidthDp * 2.4f).coerceAtLeast(380f).dp

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 10.dp else 12.dp),
        ) {
            ExtensionSectionHeader(
                title = "Stremio Addons & Manifests",
                count = addons.size,
                subtitle = "Install community web manifests to expand video stream sources, subtitles, and catalogs",
                leadingIcon = Icons.Default.Public,
                actions = {
                    DesktopOutlinedButton(
                        onClick = {
                            SettingsSession.selectedLeaf = LeafTab.INTEGRATIONS
                            SettingsSession.activeSubScreen = SettingsSubScreen.EXPLORE_CATALOGS
                            if (!isInsideSettings) {
                                onNavigate?.invoke(Config.Settings)
                            }
                        },
                        shape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.compact,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text("Catalog Shelves", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                },
            )

            ExtensionUrlInstallBar(
                url = inputUrl,
                onUrlChange = { raw ->
                    val cleaned = if (raw.startsWith("stremio://", ignoreCase = true)) {
                        "https://" + raw.removePrefix("stremio://").removePrefix("STREMIO://")
                    } else {
                        raw
                    }
                    inputUrl = cleaned
                    if (uiState.stremioAddonStatus != null) {
                        viewModel.onEvent(ExtensionsUiEvent.OnClearStremioAddonStatus)
                    }
                },
                placeholder = "Paste manifest URL (https://.../manifest.json or stremio://...)",
                buttonLabel = "Install Addon",
                buttonIcon = Icons.Default.Add,
                isSubmitting = uiState.isInstallingStremioAddon,
                statusMessage = uiState.stremioAddonStatus?.second,
                isStatusError = uiState.stremioAddonStatus?.first == false,
                onSubmit = {
                    if (inputUrl.isNotBlank() && !uiState.isInstallingStremioAddon) {
                        viewModel.onEvent(ExtensionsUiEvent.OnAddStremioAddon(inputUrl.trim()))
                    }
                },
            )

            if (addons.isNotEmpty()) {
                ExtensionSearchToolbar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "Search ${addons.size} installed manifests...",
                    matchCount = filteredAddons.size,
                    trailingControls = {
                        val filterTypes = listOf(
                            StremioAddonType.ALL,
                            StremioAddonType.STREAMING,
                            StremioAddonType.SUBTITLES,
                            StremioAddonType.METADATA,
                            StremioAddonType.CATALOG,
                        )
                        filterTypes.forEach { type ->
                            val isSelected = selectedTypeFilter == type
                            val count = when (type) {
                                StremioAddonType.ALL -> addons.size
                                StremioAddonType.STREAMING -> addons.count { it.providesStreams }
                                StremioAddonType.SUBTITLES -> addons.count { it.providesSubtitles }
                                StremioAddonType.METADATA -> addons.count { it.providesMetadata }
                                StremioAddonType.CATALOG -> addons.count { it.providesCatalogs }
                                StremioAddonType.OTHER -> 0
                            }
                            val chipBg = if (isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            }
                            val chipBorder = if (isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.60f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f)
                            }
                            val icon = when (type) {
                                StremioAddonType.ALL -> Icons.Default.FilterList
                                StremioAddonType.STREAMING -> Icons.Default.Bolt
                                StremioAddonType.SUBTITLES -> Icons.Default.Subtitles
                                StremioAddonType.METADATA -> Icons.Default.Movie
                                StremioAddonType.CATALOG -> Icons.Default.Folder
                                StremioAddonType.OTHER -> Icons.Default.Extension
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = chipBg,
                                border = BorderStroke(1.dp, chipBorder),
                                modifier = Modifier.height(36.dp).clickable { selectedTypeFilter = type },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = type.badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                                    ) {
                                        Text(
                                            text = count.toString(),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                            fontSize = 10.sp,
                                        )
                                    }
                                }
                            }
                        }
                    },
                )
            }

            when {
                addons.isEmpty() -> {
                    ExtensionEmptyStateCard(
                        icon = Icons.Default.Public,
                        title = "No Stremio Addons Installed",
                        description = "Paste a community web manifest URL above to add stream sources, subtitles, metadata, or catalogs.",
                        modifier = Modifier.weight(1f),
                    )
                }
                filteredAddons.isEmpty() -> {
                    ExtensionEmptyStateCard(
                        icon = Icons.Outlined.FolderOpen,
                        title = "No matching Stremio addons",
                        description = "No addons matched your current search or '${selectedTypeFilter.label}' filter.",
                        actionLabel = "Reset Filters",
                        onAction = {
                            searchQuery = ""
                            selectedTypeFilter = StremioAddonType.ALL
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                else -> {
                    ExtensionAdaptiveGrid(
                        minColumnWidth = addonGridMinSize,
                        modifier = Modifier.weight(1f),
                    ) {
                        items(filteredAddons, key = { it.manifestUrl }) { addon ->
                            val actualIndex = addons.indexOf(addon)
                            AddonItemCard(
                                addon = addon,
                                isFirst = actualIndex == 0,
                                isLast = actualIndex == addons.size - 1,
                                isCompactHeight = isCompactHeight,
                                onToggleEnabled = { enabled ->
                                    viewModel.onEvent(ExtensionsUiEvent.OnSetStremioAddonEnabled(addon.manifestUrl, enabled))
                                },
                                onMoveUp = {
                                    if (actualIndex > 0) viewModel.onEvent(ExtensionsUiEvent.OnMoveStremioAddon(actualIndex, actualIndex - 1))
                                },
                                onMoveDown = {
                                    if (actualIndex in 0 until addons.size - 1) viewModel.onEvent(ExtensionsUiEvent.OnMoveStremioAddon(actualIndex, actualIndex + 1))
                                },
                                onRefresh = {
                                    viewModel.onEvent(ExtensionsUiEvent.OnRefreshStremioAddon(addon.manifestUrl))
                                },
                                onDelete = { addonToDelete = addon },
                                onInspect = { selectedAddonForDetails = addon },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddonItemCard(
    addon: ManagedStremioAddon,
    isFirst: Boolean,
    isLast: Boolean,
    isCompactHeight: Boolean = false,
    onToggleEnabled: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRefresh: () -> Unit,
    onDelete: () -> Unit,
    onInspect: () -> Unit,
) {
    val cardPadding = if (isCompactHeight) 12.dp else 16.dp
    val logoSize = if (isCompactHeight) 60.dp else 72.dp
    val context = LocalPlatformContext.current

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onInspect),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (addon.enabled) {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f)
            },
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(cardPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Reorder buttons (Priority ordering)
            Column(
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(end = 8.dp),
            ) {
                DesktopIconButton(
                    onClick = onMoveUp,
                    enabled = !isFirst,
                    modifier = Modifier.size(22.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowUp,
                        contentDescription = "Move Up",
                        tint = if (!isFirst) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f),
                    )
                }
                DesktopIconButton(
                    onClick = onMoveDown,
                    enabled = !isLast,
                    modifier = Modifier.size(22.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Move Down",
                        tint = if (!isLast) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f),
                    )
                }
            }

            // High-Resolution Addon Logo Surface
            Surface(
                modifier = Modifier.size(logoSize),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    if (addon.enabled) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                ),
            ) {
                if (!addon.logoUrl.isNullOrBlank()) {
                    val logoRequest = remember(addon.logoUrl, context) {
                        ImageRequest.Builder(context)
                            .data(addon.logoUrl)
                            .size(192, 192)
                            .crossfade(true)
                            .build()
                    }
                    AsyncImage(
                        model = logoRequest,
                        contentDescription = addon.name,
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.High,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(6.dp)
                            .clip(RoundedCornerShape(10.dp)),
                    )
                } else {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Icon(
                            imageVector = when {
                                addon.providesStreams -> Icons.Default.Bolt
                                addon.providesSubtitles -> Icons.Default.Subtitles
                                addon.providesMetadata -> Icons.Default.Movie
                                else -> Icons.Default.Public
                            },
                            contentDescription = null,
                            tint = Color(0xFF00B4D8),
                            modifier = Modifier.size(if (isCompactHeight) 28.dp else 34.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.width(14.dp))

            // Info Section
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = addon.name,
                        style = if (isCompactHeight) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (addon.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                    ) {
                        Text(
                            text = "v${addon.version}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp,
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = Color(0xFF00B4D8).copy(alpha = 0.12f),
                    ) {
                        Text(
                            text = "Stremio",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF00B4D8),
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp,
                        )
                    }
                }

                if (addon.description.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = addon.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (isCompactHeight) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Capability Badges (Zero emojis, clean vector icons)
                Spacer(Modifier.height(if (isCompactHeight) 4.dp else 6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (addon.providesStreams) {
                        CapabilityChip(label = "Streams", color = MaterialTheme.colorScheme.primary, icon = Icons.Default.Bolt)
                    }
                    if (addon.providesSubtitles) {
                        CapabilityChip(label = "Subtitles", color = MaterialTheme.colorScheme.secondary, icon = Icons.Default.Subtitles)
                    }
                    if (addon.providesMetadata) {
                        CapabilityChip(label = "Metadata", color = MaterialTheme.colorScheme.tertiary, icon = Icons.Default.Movie)
                    }
                    if (addon.providesCatalogs || addon.catalogsSummary.isNotEmpty()) {
                        CapabilityChip(
                            label = "${addon.catalogsSummary.size.coerceAtLeast(1)} Catalogs",
                            color = Color(0xFF4CAF50),
                            icon = Icons.Default.Folder,
                        )
                    }
                    if (addon.isP2P) {
                        CapabilityChip(label = "P2P", color = Color(0xFFFF9800), icon = Icons.Default.Share)
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            // Action Buttons
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                DesktopIconButton(onClick = onInspect, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = "Inspect Addon Details",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }

                DesktopIconButton(onClick = onRefresh, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh Manifest",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }

                DesktopIconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete Addon",
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                        modifier = Modifier.size(18.dp),
                    )
                }

                DesktopSwitch(
                    checked = addon.enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun CapabilityChip(
    label: String,
    color: Color,
    icon: ImageVector? = null,
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.12f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(11.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = color,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
            )
        }
    }
}
