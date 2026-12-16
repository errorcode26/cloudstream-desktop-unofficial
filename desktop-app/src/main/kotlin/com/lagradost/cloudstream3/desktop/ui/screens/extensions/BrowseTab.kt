package com.lagradost.cloudstream3.desktop.ui.screens.extensions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.components.AppDropdownMenu
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopFilledTonalButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.components.ExtensionCard
import com.lagradost.cloudstream3.desktop.ui.components.FlagImage
import com.lagradost.cloudstream3.desktop.ui.components.SkeletonCardGrid
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.contract.ExtensionsUiEvent
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig

@Composable
fun BrowseTab(
    viewModel: ExtensionsViewModel,
    syncGeneration: Int,
    onNavigateToRepos: () -> Unit = {},
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedLanguages by remember { mutableStateOf(emptySet<String>()) }
    var selectedCategories by remember { mutableStateOf(emptySet<String>()) }
    var showOnlyUninstalled by remember { mutableStateOf(false) }
    var selectedPluginKeys by remember { mutableStateOf(emptySet<String>()) }
    var showBulkUninstallConfirm by remember { mutableStateOf(false) }

    val uiState by viewModel.uiState.collectAsState()
    val plugins = uiState.plugins
    val isFetching = uiState.isFetching
    val selectedRepos = uiState.browseRepoFilter
    val installedPluginKeys = remember(uiState.installedPlugins) {
        buildInstalledPluginKeySet(uiState.installedPlugins)
    }

    LaunchedEffect(plugins) {
        val activeKeys = plugins.mapTo(hashSetOf()) { "${it.first}:${it.second.internalName}" }
        val pruned = selectedPluginKeys.filterTo(linkedSetOf()) { it in activeKeys }
        if (pruned.size != selectedPluginKeys.size) {
            selectedPluginKeys = pruned
        }
    }

    val languages = remember(plugins) {
        listOf("All") + plugins.mapNotNull { it.second.language?.takeIf { l -> l.isNotBlank() } }.distinct().sorted()
    }
    val categories = remember(plugins) {
        plugins.flatMap { it.second.tvTypes ?: emptyList() }.distinct().sorted()
    }
    val reposList = remember(plugins) {
        listOf("All") + plugins.map { it.first }.distinct().sorted()
    }

    var showLangDropdown by remember { mutableStateOf(false) }
    var showRepoDropdown by remember { mutableStateOf(false) }

    LaunchedEffect(syncGeneration) {
        if (syncGeneration > 0) {
            viewModel.onEvent(ExtensionsUiEvent.OnLoadPluginsFromManager)
        }
    }

    val filteredPlugins = remember(plugins, searchQuery, selectedLanguages, selectedCategories, selectedRepos, showOnlyUninstalled, installedPluginKeys) {
        plugins.filter { (repoName, plugin) ->
            val matchesSearch = plugin.name.contains(searchQuery, ignoreCase = true) ||
                plugin.internalName.contains(searchQuery, ignoreCase = true)
            val matchesLang = selectedLanguages.isEmpty() || plugin.language in selectedLanguages
            val matchesCat = selectedCategories.isEmpty() || plugin.tvTypes?.any { t -> t in selectedCategories } == true
            val matchesRepo = selectedRepos.isEmpty() || repoName in selectedRepos
            val isInst = isCatalogPluginInstalled(repoName, plugin.internalName, installedPluginKeys)
            matchesSearch && matchesLang && matchesCat && matchesRepo && (!showOnlyUninstalled || !isInst)
        }
    }

    val selectedCatalogItems = remember(filteredPlugins, selectedPluginKeys) {
        filteredPlugins.filter { (repoName, plugin) -> "$repoName:${plugin.internalName}" in selectedPluginKeys }
    }
    val selectedUninstalledItems = remember(selectedCatalogItems, installedPluginKeys) {
        selectedCatalogItems.filterNot { (repoName, plugin) ->
            isCatalogPluginInstalled(repoName, plugin.internalName, installedPluginKeys)
        }
    }
    val selectedInstalledItems = remember(selectedCatalogItems, installedPluginKeys) {
        selectedCatalogItems.filter { (repoName, plugin) ->
            isCatalogPluginInstalled(repoName, plugin.internalName, installedPluginKeys)
        }
    }

    if (showBulkUninstallConfirm && selectedInstalledItems.isNotEmpty()) {
        CloudstreamAlertDialog(
            show = true,
            onDismissRequest = { showBulkUninstallConfirm = false },
            title = { Text("Confirm Uninstall") },
            text = { Text("Are you sure you want to uninstall ${selectedInstalledItems.size} selected extension(s)?") },
            confirmButton = {
                DesktopTextButton(
                    onClick = {
                        showBulkUninstallConfirm = false
                        viewModel.onEvent(ExtensionsUiEvent.OnUninstallCatalogPlugins(selectedInstalledItems))
                        selectedPluginKeys = selectedPluginKeys - selectedInstalledItems.map { "${it.first}:${it.second.internalName}" }.toSet()
                    },
                ) {
                    Text("Uninstall", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                DesktopTextButton(onClick = { showBulkUninstallConfirm = false }) { Text("Cancel") }
            },
        )
    }

    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
    val extMinSize = (posterWidthDp * 2.2f).coerceAtLeast(320f).dp

    Column(modifier = Modifier.fillMaxSize()) {
        ExtensionSearchToolbar(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search ${plugins.size} plugins by name, language, or provider...",
            matchCount = if (searchQuery.isNotBlank()) filteredPlugins.size else null,
            searchMaxWidth = 340.dp,
            modifier = Modifier.padding(bottom = 8.dp),
            trailingControls = {
                // Language Filter — multi-select
                Box {
                    DesktopFilledTonalButton(
                        onClick = { showLangDropdown = true },
                        modifier = Modifier.height(40.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        when {
                            selectedLanguages.isEmpty() -> Text("Lang: All", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            selectedLanguages.size == 1 -> Row(verticalAlignment = Alignment.CenterVertically) {
                                FlagImage(selectedLanguages.first(), modifier = Modifier.padding(end = 4.dp).size(14.dp))
                                Text(selectedLanguages.first().uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            else -> Text("${selectedLanguages.size} Languages", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    AppDropdownMenu(expanded = showLangDropdown, onDismissRequest = { showLangDropdown = false }) {
                        if (selectedLanguages.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text("Clear", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold) },
                                onClick = { selectedLanguages = emptySet() },
                            )
                            HorizontalDivider()
                        }
                        languages.drop(1).forEach { lang ->
                            val isSelected = lang in selectedLanguages
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = isSelected, onCheckedChange = null, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(8.dp))
                                        FlagImage(lang, modifier = Modifier.padding(end = 6.dp).size(14.dp))
                                        Text(lang.uppercase(), fontSize = 12.sp)
                                    }
                                },
                                onClick = {
                                    selectedLanguages = if (isSelected) selectedLanguages - lang else selectedLanguages + lang
                                },
                            )
                        }
                    }
                }

                // Repository Filter — multi-select
                Box {
                    DesktopFilledTonalButton(
                        onClick = { showRepoDropdown = true },
                        modifier = Modifier.height(40.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        val repoLabel = when {
                            selectedRepos.isEmpty() -> "Repo: All"
                            selectedRepos.size == 1 -> selectedRepos.first().take(14) + if (selectedRepos.first().length > 14) "…" else ""
                            else -> "${selectedRepos.size} Repos"
                        }
                        Text(repoLabel, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    AppDropdownMenu(expanded = showRepoDropdown, onDismissRequest = { showRepoDropdown = false }) {
                        if (selectedRepos.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text("Clear", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold) },
                                onClick = { viewModel.onEvent(ExtensionsUiEvent.OnSetBrowseRepoFilter(emptySet())) },
                            )
                            HorizontalDivider()
                        }
                        reposList.drop(1).forEach { r ->
                            val isSelected = r in selectedRepos
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = isSelected, onCheckedChange = null, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(r, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                },
                                onClick = {
                                    val next = if (isSelected) selectedRepos - r else selectedRepos + r
                                    viewModel.onEvent(ExtensionsUiEvent.OnSetBrowseRepoFilter(next))
                                },
                            )
                        }
                    }
                }

                // Fetch Repos Action
                DesktopFilledTonalButton(
                    onClick = { viewModel.onEvent(ExtensionsUiEvent.OnFetchPlugins) },
                    enabled = !isFetching,
                    modifier = Modifier.height(40.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    if (isFetching) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Fetch", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            },
        )

        // Category chips + inline batch selection controls on one compact row
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val categoryChipsListState = rememberLazyListState()
            LazyRow(
                state = categoryChipsListState,
                modifier = Modifier
                    .weight(1f)
                    .desktopDragScroll(categoryChipsListState, Orientation.Horizontal),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item {
                    Surface(
                        onClick = { showOnlyUninstalled = !showOnlyUninstalled },
                        shape = RoundedCornerShape(20.dp),
                        color = if (showOnlyUninstalled) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (showOnlyUninstalled) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        ),
                    ) {
                        Text(
                            text = if (showOnlyUninstalled) "Not Installed ✓" else "Not Installed",
                            color = if (showOnlyUninstalled) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = if (showOnlyUninstalled) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                }

                if (categories.isNotEmpty()) {
                    item {
                        val isAllSelected = selectedCategories.isEmpty()
                        Surface(
                            onClick = { selectedCategories = emptySet() },
                            shape = RoundedCornerShape(20.dp),
                            color = if (isAllSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (isAllSelected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            ),
                        ) {
                            Text(
                                text = "All",
                                color = if (isAllSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                fontWeight = if (isAllSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }
                    }

                    items(categories) { category ->
                        val isSelected = category in selectedCategories
                        Surface(
                            onClick = {
                                selectedCategories = if (isSelected) selectedCategories - category else selectedCategories + category
                            },
                            shape = RoundedCornerShape(20.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (isSelected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            ),
                        ) {
                            Text(
                                text = category,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            if (filteredPlugins.isNotEmpty()) {
                val visibleKeys = filteredPlugins.mapTo(hashSetOf()) { "${it.first}:${it.second.internalName}" }
                val allVisibleSelected = filteredPlugins.all { "${it.first}:${it.second.internalName}" in selectedPluginKeys }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DesktopOutlinedButton(
                        onClick = {
                            selectedPluginKeys = if (allVisibleSelected) {
                                selectedPluginKeys - visibleKeys
                            } else {
                                val uninstalledVisible = filteredPlugins
                                    .filterNot { (repoName, plugin) -> isCatalogPluginInstalled(repoName, plugin.internalName, installedPluginKeys) }
                                    .mapTo(linkedSetOf()) { "${it.first}:${it.second.internalName}" }
                                if (uninstalledVisible.isNotEmpty() && selectedPluginKeys.none { it in visibleKeys }) {
                                    selectedPluginKeys + uninstalledVisible
                                } else {
                                    selectedPluginKeys + visibleKeys
                                }
                            }
                        },
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    ) {
                        Text(
                            text = if (allVisibleSelected) "Unselect All" else "Select All (${filteredPlugins.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (selectedCatalogItems.isNotEmpty()) {
                        DesktopOutlinedButton(
                            onClick = { selectedPluginKeys = emptySet() },
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Text("Clear (${selectedCatalogItems.size})", fontSize = 12.sp)
                        }
                    }
                    AnimatedVisibility(visible = selectedUninstalledItems.isNotEmpty() || uiState.batchInstallProgress != null) {
                        val prog = uiState.batchInstallProgress
                        DesktopButton(
                            onClick = {
                                viewModel.onEvent(ExtensionsUiEvent.OnInstallPlugins(selectedUninstalledItems))
                                selectedPluginKeys = selectedPluginKeys - selectedUninstalledItems.map { "${it.first}:${it.second.internalName}" }.toSet()
                            },
                            enabled = prog == null && selectedUninstalledItems.isNotEmpty(),
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = if (prog != null) "Installing ${prog.first}/${prog.second}..." else "Install (${selectedUninstalledItems.size})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    AnimatedVisibility(visible = selectedInstalledItems.isNotEmpty()) {
                        DesktopOutlinedButton(
                            onClick = { showBulkUninstallConfirm = true },
                            enabled = !uiState.isUninstalling,
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
                        ) {
                            Text("Uninstall (${selectedInstalledItems.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // ── Extension Cards Grid (or empty states) ──────────────────
        when {
            // No repos added yet — full onboarding CTA
            plugins.isEmpty() && !isFetching -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Card(
                        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        ),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(36.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Outlined.Extension,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "No Extensions Yet",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                "Extensions are installed from repositories. Add a repository first, then come back here to browse and install.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                            Spacer(Modifier.height(12.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                            Spacer(Modifier.height(4.dp))
                            // Step 1
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Surface(
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                        Text(
                                            "1",
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Add a Repository", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    Text(
                                        "Repositories are curated collections of extensions",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                DesktopButton(
                                    onClick = onNavigateToRepos,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                ) {
                                    Text("Go to Repositories", fontSize = 12.sp)
                                    Spacer(Modifier.width(4.dp))
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(14.dp))
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            // Step 2
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Surface(
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                        Text(
                                            "2",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "Browse & Install Extensions",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        "Come back here to search and install extensions",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Still fetching — show matched extension card skeletons
            plugins.isEmpty() && isFetching -> {
                SkeletonCardGrid(
                    itemCount = 9,
                    minCardWidth = 300.dp,
                    cardHeight = 132.dp,
                    contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                )
            }

            // Filters returned nothing
            filteredPlugins.isEmpty() -> {
                ExtensionEmptyStateCard(
                    icon = Icons.Outlined.FolderOpen,
                    title = "No extensions match your filters",
                    description = "Try clearing or adjusting your search query, language, repository, or category filter.",
                    actionLabel = "Clear all filters",
                    onAction = {
                        selectedLanguages = emptySet()
                        selectedCategories = emptySet()
                        showOnlyUninstalled = false
                        viewModel.onEvent(ExtensionsUiEvent.OnSetBrowseRepoFilter(emptySet()))
                        searchQuery = ""
                    },
                )
            }

            // Normal populated grid
            else -> {
                ExtensionAdaptiveGrid(minColumnWidth = extMinSize) {
                    items(filteredPlugins, key = { "${it.first}-${it.second.internalName}" }) { (repoName, plugin) ->
                        val iconUrl = plugin.iconUrl
                            ?: uiState.remotePluginIcons[plugin.internalName]
                            ?: uiState.remotePluginIcons[plugin.name]

                        val cleanRepo = remember(repoName) { repoName.replace(Regex("[^a-zA-Z0-9.-]"), "_") }
                        val isPluginInstalled = remember(plugin.internalName, cleanRepo, repoName, installedPluginKeys) {
                            isCatalogPluginInstalled(repoName, plugin.internalName, installedPluginKeys)
                        }
                        val isInstalling = uiState.installingPlugins.contains("$cleanRepo:${plugin.internalName}") ||
                            uiState.installingPlugins.contains("$repoName:${plugin.internalName}") ||
                            uiState.installingPlugins.contains(plugin.internalName)
                        val installStatus = when {
                            isPluginInstalled -> "Installed"
                            isInstalling -> "Installing..."
                            else -> ""
                        }
                        val selectionKey = "$repoName:${plugin.internalName}"

                        ExtensionCard(
                            name = plugin.name,
                            internalName = plugin.internalName,
                            version = plugin.version,
                            repoName = repoName,
                            language = plugin.language,
                            tvTypes = plugin.tvTypes,
                            iconUrl = iconUrl,
                            isInstalled = isPluginInstalled,
                            installStatus = installStatus,
                            isInstalling = isInstalling,
                            onInstallClick = {
                                if (!isInstalling && !isPluginInstalled) {
                                    viewModel.onEvent(ExtensionsUiEvent.OnInstallPlugin(repoName, plugin))
                                }
                            },
                            onUninstallClick = {
                                viewModel.onEvent(ExtensionsUiEvent.OnUninstallCatalogPlugins(listOf(repoName to plugin)))
                            },
                            showCheckbox = true,
                            isChecked = selectionKey in selectedPluginKeys,
                            onCheckedChange = { checked ->
                                selectedPluginKeys = if (checked) {
                                    selectedPluginKeys + selectionKey
                                } else {
                                    selectedPluginKeys - selectionKey
                                }
                            },
                            description = plugin.description,
                            fileSize = plugin.fileSize,
                        )
                    }
                }
            }
        }
    }
}
