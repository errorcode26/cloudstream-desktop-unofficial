package com.lagradost.cloudstream3.desktop.ui.screens.extensions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopFilledTonalButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.contract.ExtensionsUiEvent
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData

@Composable
internal fun CloudstreamRepoDetailScreen(
    repo: RepositoryData,
    viewModel: ExtensionsViewModel,
    onBack: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsState()
    val allPlugins = uiState.plugins
    val installedPlugins = uiState.installedPlugins
    var repoSearchQuery by remember(repo.url) { mutableStateOf("") }
    var showOnlyUninstalled by remember(repo.url) { mutableStateOf(false) }
    var selectedDetailInternalNames by remember(repo.url) { mutableStateOf(emptySet<String>()) }
    var showDetailUninstallConfirm by remember(repo.url) { mutableStateOf(false) }
    var showRemoveRepoConfirm by remember(repo.url) { mutableStateOf(false) }

    val installedPluginKeys = remember(installedPlugins) {
        buildInstalledPluginKeySet(installedPlugins)
    }
    val allRepoPlugins = remember(allPlugins, repo.name) {
        allPlugins.filter { it.first == repo.name }.map { it.second }
    }
    val repoPlugins = remember(allRepoPlugins, repoSearchQuery, showOnlyUninstalled, installedPluginKeys, repo.name) {
        allRepoPlugins.filter { plugin ->
            val matchesSearch = repoSearchQuery.isBlank() ||
                plugin.name.contains(repoSearchQuery, ignoreCase = true) ||
                plugin.internalName.contains(repoSearchQuery, ignoreCase = true) ||
                plugin.description?.contains(repoSearchQuery, ignoreCase = true) == true
            val isInst = isCatalogPluginInstalled(repo.name, plugin.internalName, installedPluginKeys)
            matchesSearch && (!showOnlyUninstalled || !isInst)
        }
    }

    val selectedItems = remember(repoPlugins, selectedDetailInternalNames) {
        repoPlugins.filter { it.internalName in selectedDetailInternalNames }
    }
    val selectedUninstalled = remember(selectedItems, installedPluginKeys, repo.name) {
        selectedItems.filterNot { isCatalogPluginInstalled(repo.name, it.internalName, installedPluginKeys) }
    }
    val selectedInstalled = remember(selectedItems, installedPluginKeys, repo.name) {
        selectedItems.filter { isCatalogPluginInstalled(repo.name, it.internalName, installedPluginKeys) }
    }

    if (showRemoveRepoConfirm) {
        CloudstreamAlertDialog(
            show = true,
            onDismissRequest = { showRemoveRepoConfirm = false },
            title = { Text("Remove Repository") },
            text = { Text("Remove \"${repo.name}\" (${repo.url}) from your saved repositories?") },
            confirmButton = {
                DesktopTextButton(
                    onClick = {
                        showRemoveRepoConfirm = false
                        viewModel.onEvent(ExtensionsUiEvent.OnRemoveRepository(repo.url))
                        onBack()
                    },
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                DesktopTextButton(onClick = { showRemoveRepoConfirm = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showDetailUninstallConfirm && selectedInstalled.isNotEmpty()) {
        CloudstreamAlertDialog(
            show = true,
            onDismissRequest = { showDetailUninstallConfirm = false },
            title = { Text("Confirm Uninstall") },
            text = { Text("Uninstall ${selectedInstalled.size} selected extension(s) from ${repo.name}?") },
            confirmButton = {
                DesktopTextButton(
                    onClick = {
                        showDetailUninstallConfirm = false
                        viewModel.onEvent(
                            ExtensionsUiEvent.OnUninstallCatalogPlugins(
                                selectedInstalled.map { repo.name to it },
                            ),
                        )
                        selectedDetailInternalNames = selectedDetailInternalNames - selectedInstalled.map { it.internalName }.toSet()
                    },
                ) {
                    Text("Uninstall", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                DesktopTextButton(onClick = { showDetailUninstallConfirm = false }) { Text("Cancel") }
            },
        )
    }

    val manifest = remember(repo.url) {
        com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.getRepositoryManifest(repo.url)
    }
    val iconCandidates = remember(repo.url, repo.iconUrl, manifest?.iconUrl) {
        com.lagradost.cloudstream3.desktop.repo.RepoIconResolver.resolveCandidates(
            primaryIconUrl = manifest?.iconUrl ?: repo.iconUrl,
            repoUrl = repo.url,
        )
    }

    ExtensionRepoDetailScaffold(
        repoName = repo.name,
        repoUrl = repo.url,
        itemCount = repoPlugins.size,
        itemCountLabel = if (repoPlugins.size == 1) "Plugin" else "Plugins",
        searchQuery = repoSearchQuery,
        onSearchQueryChange = { repoSearchQuery = it },
        searchPlaceholder = "Search plugins inside ${repo.name}...",
        copyLabel = "Copy JSON URL",
        copiedLabel = "Copied!",
        onCopyUrl = {
            val installUrl = com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.getPluginsJsonUrl(repo.url)
            val selection = java.awt.datatransfer.StringSelection(installUrl)
            java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
        },
        onBack = onBack,
        onRemove = { showRemoveRepoConfirm = true },
        avatarContent = {
            RepoLogoAvatar(
                name = repo.name,
                iconCandidates = iconCandidates,
                size = 42.dp,
            )
        },
        toolbarTrailing = {
            Surface(
                onClick = { showOnlyUninstalled = !showOnlyUninstalled },
                shape = RoundedCornerShape(10.dp),
                color = if (showOnlyUninstalled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                border = BorderStroke(
                    1.dp,
                    if (showOnlyUninstalled) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                ),
                modifier = Modifier.height(40.dp),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (showOnlyUninstalled) "Not Installed ✓" else "Not Installed",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (showOnlyUninstalled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (repoPlugins.isNotEmpty()) {
                val visibleIds = repoPlugins.mapTo(hashSetOf()) { it.internalName }
                val allVisibleSelected = repoPlugins.all { it.internalName in selectedDetailInternalNames }
                DesktopOutlinedButton(
                    onClick = {
                        selectedDetailInternalNames = if (allVisibleSelected) {
                            selectedDetailInternalNames - visibleIds
                        } else {
                            val uninstalledIds = repoPlugins
                                .filterNot { isCatalogPluginInstalled(repo.name, it.internalName, installedPluginKeys) }
                                .mapTo(linkedSetOf()) { it.internalName }
                            if (uninstalledIds.isNotEmpty() && selectedDetailInternalNames.none { it in visibleIds }) {
                                selectedDetailInternalNames + uninstalledIds
                            } else {
                                selectedDetailInternalNames + visibleIds
                            }
                        }
                    },
                    modifier = Modifier.height(40.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = if (allVisibleSelected) "Unselect All" else "Select All (${repoPlugins.size})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            if (selectedItems.isNotEmpty()) {
                DesktopOutlinedButton(
                    onClick = { selectedDetailInternalNames = emptySet() },
                    modifier = Modifier.height(40.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                ) {
                    Text("Clear (${selectedItems.size})", fontSize = 12.sp)
                }
            }

            AnimatedVisibility(visible = selectedUninstalled.isNotEmpty() || uiState.batchInstallProgress != null) {
                val prog = uiState.batchInstallProgress
                DesktopButton(
                    onClick = {
                        viewModel.onEvent(
                            ExtensionsUiEvent.OnInstallPlugins(selectedUninstalled.map { repo.name to it }),
                        )
                        selectedDetailInternalNames = selectedDetailInternalNames - selectedUninstalled.map { it.internalName }.toSet()
                    },
                    enabled = prog == null && selectedUninstalled.isNotEmpty(),
                    modifier = Modifier.height(40.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = if (prog != null) "Installing ${prog.first}/${prog.second}..." else "Install (${selectedUninstalled.size})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            AnimatedVisibility(visible = selectedInstalled.isNotEmpty()) {
                DesktopOutlinedButton(
                    onClick = { showDetailUninstallConfirm = true },
                    enabled = !uiState.isUninstalling,
                    modifier = Modifier.height(40.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
                ) {
                    Text("Uninstall (${selectedInstalled.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        },
    ) {
        if (repoPlugins.isEmpty()) {
            ExtensionEmptyStateCard(
                icon = Icons.Outlined.FolderOpen,
                title = "No plugins found",
                description = if (repoSearchQuery.isBlank() && !showOnlyUninstalled) {
                    "This repository currently has no listed plugins."
                } else {
                    "No plugins matched your current filters in ${repo.name}."
                },
                actionLabel = if (repoSearchQuery.isNotBlank() || showOnlyUninstalled) "Clear Filters" else null,
                onAction = if (repoSearchQuery.isNotBlank() || showOnlyUninstalled) {
                    {
                        repoSearchQuery = ""
                        showOnlyUninstalled = false
                    }
                } else {
                    null
                },
            )
        } else {
            val cleanRepo = remember(repo.name) { repo.name.replace(Regex("[^a-zA-Z0-9.-]"), "_") }

            ExtensionAdaptiveGrid(minColumnWidth = 360.dp) {
                items(repoPlugins, key = { it.internalName }) { plugin ->
                    val pluginIconUrl = plugin.iconUrl
                        ?: uiState.remotePluginIcons[plugin.internalName]
                        ?: uiState.remotePluginIcons[plugin.name]

                    val isInstalled = remember(plugin.internalName, cleanRepo, repo.name, installedPluginKeys) {
                        isCatalogPluginInstalled(repo.name, plugin.internalName, installedPluginKeys)
                    }
                    val isInstalling = uiState.installingPlugins.contains("$cleanRepo:${plugin.internalName}") ||
                        uiState.installingPlugins.contains("${repo.name}:${plugin.internalName}") ||
                        uiState.installingPlugins.contains(plugin.internalName)
                    val installStatus = when {
                        isInstalled -> "Installed"
                        isInstalling -> "Installing..."
                        else -> ""
                    }

                    com.lagradost.cloudstream3.desktop.ui.components.ExtensionCard(
                        name = plugin.name,
                        internalName = plugin.internalName,
                        version = plugin.version,
                        repoName = repo.name,
                        language = plugin.language,
                        tvTypes = plugin.tvTypes,
                        iconUrl = pluginIconUrl,
                        isInstalled = isInstalled,
                        installStatus = installStatus,
                        isInstalling = isInstalling,
                        onInstallClick = {
                            if (!isInstalling && !isInstalled) {
                                viewModel.onEvent(ExtensionsUiEvent.OnInstallPlugin(repo.name, plugin))
                            }
                        },
                        onUninstallClick = {
                            viewModel.onEvent(ExtensionsUiEvent.OnUninstallPlugin(repo.name, plugin.internalName))
                        },
                        showCheckbox = true,
                        isChecked = plugin.internalName in selectedDetailInternalNames,
                        onCheckedChange = { checked ->
                            selectedDetailInternalNames = if (checked) {
                                selectedDetailInternalNames + plugin.internalName
                            } else {
                                selectedDetailInternalNames - plugin.internalName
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

@Composable
fun RepositoriesTab(
    viewModel: ExtensionsViewModel,
    onBrowseSelectedRepos: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsState()
    val repos = uiState.savedRepositories
    val allPlugins = uiState.plugins

    var showAddRepoDialog by remember { mutableStateOf(false) }
    var repoUrl by remember { mutableStateOf("") }
    var pendingRemoveRepo by remember { mutableStateOf<RepositoryData?>(null) }

    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
    var selectedRepoUrls by remember { mutableStateOf(emptySet<String>()) }
    var repoFilterQuery by remember { mutableStateOf("") }
    var showBulkRemoveConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(repos) {
        val activeUrls = repos.mapTo(hashSetOf()) { it.url }
        val pruned = selectedRepoUrls.filterTo(linkedSetOf()) { it in activeUrls }
        if (pruned.size != selectedRepoUrls.size) {
            selectedRepoUrls = pruned
        }
    }

    if (showAddRepoDialog) {
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            focusRequester.requestFocus()
        }
        val submitAdd = {
            val trimmed = repoUrl.trim()
            if (trimmed.isNotEmpty()) {
                viewModel.onEvent(ExtensionsUiEvent.OnAddRepositoryFromInput(trimmed))
                repoUrl = ""
                showAddRepoDialog = false
            }
        }
        CloudstreamAlertDialog(
            show = true,
            onDismissRequest = {
                showAddRepoDialog = false
                repoUrl = ""
            },
            title = { Text("Add Repository") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Enter a repository JSON URL or short code.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = repoUrl,
                        onValueChange = { repoUrl = it },
                        singleLine = true,
                        placeholder = { Text("https://.../repo.json or short code") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .onPreviewKeyEvent { keyEvent ->
                                if (keyEvent.type == KeyEventType.KeyDown &&
                                    (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)
                                ) {
                                    submitAdd()
                                    true
                                } else {
                                    false
                                }
                            },
                    )
                }
            },
            confirmButton = {
                DesktopButton(
                    onClick = submitAdd,
                    enabled = repoUrl.isNotBlank(),
                    modifier = Modifier.height(36.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                ) {
                    Text("Add Repo", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                DesktopTextButton(
                    onClick = {
                        showAddRepoDialog = false
                        repoUrl = ""
                    },
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    pendingRemoveRepo?.let { target ->
        CloudstreamAlertDialog(
            show = true,
            onDismissRequest = { pendingRemoveRepo = null },
            title = { Text("Remove Repository") },
            text = { Text("Remove \"${target.name}\" (${target.url}) from your saved repositories?") },
            confirmButton = {
                DesktopTextButton(
                    onClick = {
                        viewModel.onEvent(ExtensionsUiEvent.OnRemoveRepository(target.url))
                        pendingRemoveRepo = null
                    },
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                DesktopTextButton(onClick = { pendingRemoveRepo = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    val filteredRepos = remember(repos, repoFilterQuery) {
        val q = repoFilterQuery.trim()
        if (q.isEmpty()) repos else repos.filter {
            it.name.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true)
        }
    }
    val selectedRepos = remember(repos, selectedRepoUrls) {
        repos.filter { it.url in selectedRepoUrls }
    }

    if (showBulkRemoveConfirm && selectedRepos.isNotEmpty()) {
        CloudstreamAlertDialog(
            show = true,
            onDismissRequest = { showBulkRemoveConfirm = false },
            title = { Text("Remove ${selectedRepos.size} Repositories") },
            text = {
                Text("Remove ${selectedRepos.size} selected repositories from your profile? Plugins belonging exclusively to those repositories will also be uninstalled.")
            },
            confirmButton = {
                DesktopTextButton(
                    onClick = {
                        showBulkRemoveConfirm = false
                        viewModel.onEvent(ExtensionsUiEvent.OnRemoveRepositories(selectedRepos.map { it.url }))
                        selectedRepoUrls = emptySet()
                    },
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                DesktopTextButton(onClick = { showBulkRemoveConfirm = false }) { Text("Cancel") }
            },
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompactHeight = maxHeight < 700.dp
        val repoMinSize = (posterWidthDp * 2.15f).coerceAtLeast(340f).dp
        val cardPadding = if (isCompactHeight) 12.dp else 14.dp
        val cardMinHeight = if (isCompactHeight) 92.dp else 100.dp

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ExtensionSearchToolbar(
                query = repoFilterQuery,
                onQueryChange = { repoFilterQuery = it },
                placeholder = "Filter ${repos.size} saved repositories...",
                matchCount = if (repoFilterQuery.isNotBlank()) filteredRepos.size else null,
                searchMaxWidth = 340.dp,
                trailingControls = {
                    if (filteredRepos.isNotEmpty()) {
                        val visibleUrls = filteredRepos.mapTo(hashSetOf()) { it.url }
                        val allVisibleSelected = filteredRepos.all { it.url in selectedRepoUrls }
                        DesktopOutlinedButton(
                            onClick = {
                                selectedRepoUrls = if (allVisibleSelected) {
                                    selectedRepoUrls - visibleUrls
                                } else {
                                    selectedRepoUrls + visibleUrls
                                }
                            },
                            modifier = Modifier.height(40.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = if (allVisibleSelected) "Unselect All" else "Select All (${filteredRepos.size})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    if (selectedRepos.isNotEmpty()) {
                        DesktopOutlinedButton(
                            onClick = { selectedRepoUrls = emptySet() },
                            modifier = Modifier.height(40.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Text("Clear (${selectedRepos.size})", fontSize = 12.sp)
                        }
                    }

                    AnimatedVisibility(visible = selectedRepos.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DesktopButton(
                                onClick = {
                                    viewModel.onEvent(
                                        ExtensionsUiEvent.OnSetBrowseRepoFilter(selectedRepos.map { it.name }.toSet()),
                                    )
                                    onBrowseSelectedRepos()
                                },
                                modifier = Modifier.height(40.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            ) {
                                Text("Browse (${selectedRepos.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            DesktopFilledTonalButton(
                                onClick = {
                                    viewModel.onEvent(ExtensionsUiEvent.OnSyncRepositories(selectedRepos.map { it.url }))
                                },
                                enabled = !uiState.isSyncing,
                                modifier = Modifier.height(40.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Sync (${selectedRepos.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            DesktopOutlinedButton(
                                onClick = { showBulkRemoveConfirm = true },
                                modifier = Modifier.height(40.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
                            ) {
                                Text("Remove (${selectedRepos.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    AnimatedVisibility(visible = selectedRepos.isEmpty()) {
                        DesktopButton(
                            onClick = { showAddRepoDialog = true },
                            modifier = Modifier.height(40.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Add Repo", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                },
            )

            if (repos.isEmpty()) {
                ExtensionEmptyStateCard(
                    icon = Icons.Outlined.FolderOpen,
                    title = "No Repositories Added",
                    description = "Add a repository JSON URL or short code to index and browse extensions.",
                    actionLabel = "Add Repo",
                    actionIcon = Icons.Default.Add,
                    onAction = { showAddRepoDialog = true },
                    modifier = Modifier.weight(1f),
                )
            } else if (filteredRepos.isEmpty()) {
                ExtensionEmptyStateCard(
                    icon = Icons.Outlined.FolderOpen,
                    title = "No matching repositories",
                    description = "No repositories matched \"$repoFilterQuery\".",
                    actionLabel = "Clear Filter",
                    onAction = { repoFilterQuery = "" },
                    modifier = Modifier.weight(1f),
                )
            } else {
                ExtensionAdaptiveGrid(
                    minColumnWidth = repoMinSize,
                    modifier = Modifier.weight(1f),
                ) {
                    items(filteredRepos, key = { it.url }) { repoItem ->
                        val pluginCount = allPlugins.count { it.first == repoItem.name }
                        val manifest = remember(repoItem.url) {
                            com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.getRepositoryManifest(repoItem.url)
                        }
                        val iconCandidates = remember(repoItem.url, repoItem.iconUrl, manifest?.iconUrl) {
                            com.lagradost.cloudstream3.desktop.repo.RepoIconResolver.resolveCandidates(
                                primaryIconUrl = manifest?.iconUrl ?: repoItem.iconUrl,
                                repoUrl = repoItem.url,
                            )
                        }
                        RepoDirectoryCard(
                            name = repoItem.name,
                            url = repoItem.url,
                            itemCount = pluginCount,
                            itemCountUnit = if (pluginCount == 1) "plugin" else "plugins",
                            iconCandidates = iconCandidates,
                            minHeight = cardMinHeight,
                            contentPadding = cardPadding,
                            onInspect = { viewModel.onEvent(ExtensionsUiEvent.OnInspectRepository(repoItem.name)) },
                            onCopyUrl = {
                                val installUrl = com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.getPluginsJsonUrl(repoItem.url)
                                val selection = java.awt.datatransfer.StringSelection(installUrl)
                                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
                            },
                            onRemove = { pendingRemoveRepo = repoItem },
                            showCheckbox = true,
                            isChecked = repoItem.url in selectedRepoUrls,
                            onCheckedChange = { checked ->
                                selectedRepoUrls = if (checked) {
                                    selectedRepoUrls + repoItem.url
                                } else {
                                    selectedRepoUrls - repoItem.url
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
