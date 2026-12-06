package com.lagradost.cloudstream3.desktop.ui.screens.extensions

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.contract.ExtensionsUiEvent
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig

@Composable
fun RepositoriesTab(viewModel: ExtensionsViewModel) {
    var repoUrl by remember { mutableStateOf("") }
    val uiState by viewModel.uiState.collectAsState()
    val repos = uiState.savedRepositories

    val allPlugins = uiState.plugins
    val installedPlugins = uiState.installedPlugins
    val inspectedRepoName = uiState.inspectedRepoName
    var selectedRepoForDetail by remember { mutableStateOf<com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData?>(null) }
    var repoSearchQuery by remember { mutableStateOf("") }
    var pendingRemoveRepo by remember { mutableStateOf<com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData?>(null) }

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
                        if (selectedRepoForDetail?.url == target.url) {
                            selectedRepoForDetail = null
                            repoSearchQuery = ""
                            viewModel.onEvent(ExtensionsUiEvent.OnInspectRepository(""))
                        }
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

    LaunchedEffect(inspectedRepoName, repos) {
        if (!inspectedRepoName.isNullOrBlank()) {
            val match = repos.find { it.name.equals(inspectedRepoName, ignoreCase = true) }
            if (match != null) {
                selectedRepoForDetail = match
            }
        }
    }

    val repo = selectedRepoForDetail
    if (repo != null) {
        val repoPlugins = remember(allPlugins, repo.name, repoSearchQuery) {
            allPlugins
                .filter { it.first == repo.name }
                .map { it.second }
                .filter {
                    if (repoSearchQuery.isBlank()) {
                        true
                    } else {
                        it.name.contains(repoSearchQuery, ignoreCase = true) ||
                            it.description?.contains(repoSearchQuery, ignoreCase = true) == true
                    }
                }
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
            copiedLabel = "Copied JSON URL!",
            onCopyUrl = {
                val installUrl = com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.getPluginsJsonUrl(repo.url)
                val selection = java.awt.datatransfer.StringSelection(installUrl)
                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
            },
            onBack = {
                selectedRepoForDetail = null
                repoSearchQuery = ""
                viewModel.onEvent(ExtensionsUiEvent.OnInspectRepository(""))
            },
            onRemove = { pendingRemoveRepo = repo },
            avatarContent = {
                RepoLogoAvatar(
                    name = repo.name,
                    iconCandidates = iconCandidates,
                    size = 42.dp,
                )
            },
        ) {
            if (repoPlugins.isEmpty()) {
                ExtensionEmptyStateCard(
                    icon = Icons.Outlined.FolderOpen,
                    title = "No plugins found",
                    description = if (repoSearchQuery.isBlank()) {
                        "This repository currently has no listed plugins."
                    } else {
                        "No plugins matched \"$repoSearchQuery\" in ${repo.name}."
                    },
                    actionLabel = if (repoSearchQuery.isNotBlank()) "Clear Search" else null,
                    onAction = if (repoSearchQuery.isNotBlank()) {
                        { repoSearchQuery = "" }
                    } else {
                        null
                    },
                )
            } else {
                val cleanRepo = remember(repo.name) { repo.name.replace(Regex("[^a-zA-Z0-9.-]"), "_") }
                val installedPluginKeys = remember(installedPlugins) {
                    val set = mutableSetOf<String>()
                    installedPlugins.forEach { installed ->
                        val parent = installed.file.parentFile?.name ?: ""
                        val cleanInstalledRepo = installed.repoName.replace(Regex("[^a-zA-Z0-9.-]"), "_")
                        set.add("$parent:${installed.internalName}")
                        set.add("${installed.repoName}:${installed.internalName}")
                        set.add("$cleanInstalledRepo:${installed.internalName}")
                    }
                    set
                }

                ExtensionAdaptiveGrid(minColumnWidth = 360.dp) {
                    items(repoPlugins, key = { it.internalName }) { plugin ->
                        val pluginIconUrl = plugin.iconUrl
                            ?: uiState.remotePluginIcons[plugin.internalName]
                            ?: uiState.remotePluginIcons[plugin.name]

                        val isInstalled = remember(plugin.internalName, cleanRepo, repo.name, installedPluginKeys) {
                            installedPluginKeys.contains("$cleanRepo:${plugin.internalName}") ||
                                installedPluginKeys.contains("${repo.name}:${plugin.internalName}")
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
                            description = plugin.description,
                            fileSize = plugin.fileSize,
                        )
                    }
                }
            }
        }
    } else {
        val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
        val requests by viewModel.repositoryRequests.collectAsState()
        var reviewUrl by remember { mutableStateOf<String?>(null) }
        requests.firstOrNull { it.url == reviewUrl }?.let { request ->
            CloudstreamAlertDialog(
                show = true,
                onDismissRequest = { reviewUrl = null },
                title = { Text("Add extension repository?") },
                text = {
                    Column(Modifier.heightIn(max = 230.dp).verticalScroll(rememberScrollState())) {
                        Text(request.name, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(8.dp))
                        SelectionContainer { Text(request.url, style = MaterialTheme.typography.bodySmall) }
                    }
                },
                confirmButton = {
                    DesktopButton(onClick = {
                        reviewUrl = null
                        viewModel.onEvent(ExtensionsUiEvent.OnApproveExtensionRepository(request.url))
                    }) { Text("Add repository") }
                },
                dismissButton = {
                    DesktopTextButton(onClick = {
                        reviewUrl = null
                        viewModel.onEvent(ExtensionsUiEvent.OnDeclineExtensionRepository(request.url))
                    }) { Text("Decline") }
                },
            )
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isCompactHeight = maxHeight < 700.dp
            val isCompactWidth = maxWidth < 900.dp
            val repoMinSize = if (isCompactWidth) (posterWidthDp * 1.5f).dp else (posterWidthDp * 1.8f).dp
            val cardPadding = if (isCompactHeight) 12.dp else 14.dp
            val cardMinHeight = if (isCompactHeight) 100.dp else 116.dp

            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ExtensionSectionHeader(
                    title = "Plugin Repositories",
                    count = repos.size,
                    subtitle = "Add repository URLs or short codes to index and install plugins",
                    leadingIcon = Icons.Default.Folder,
                    actions = {
                        if (requests.isNotEmpty()) {
                            DesktopOutlinedButton(
                                onClick = { reviewUrl = requests.firstOrNull()?.url },
                            ) {
                                Text(if (requests.size == 1) "Review request" else "Review requests (${requests.size})")
                            }
                        }
                    },
                )

                ExtensionUrlInstallBar(
                    url = repoUrl,
                    onUrlChange = { repoUrl = it },
                    placeholder = "Paste repository URL or short code...",
                    buttonLabel = "Add Repo",
                    buttonIcon = Icons.Default.Add,
                    statusMessage = uiState.statusText.takeIf { it.isNotBlank() },
                    onSubmit = {
                        if (repoUrl.isNotBlank()) {
                            viewModel.onEvent(ExtensionsUiEvent.OnAddRepositoryFromInput(repoUrl.trim()))
                            repoUrl = ""
                        }
                    },
                )

                if (repos.isEmpty()) {
                    ExtensionEmptyStateCard(
                        icon = Icons.Outlined.FolderOpen,
                        title = "No Repositories Added",
                        description = "Add a valid repository URL or short code above to index and browse plugins.",
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    ExtensionAdaptiveGrid(
                        minColumnWidth = repoMinSize,
                        modifier = Modifier.weight(1f),
                    ) {
                        items(repos, key = { it.url }) { repo ->
                            val pluginCount = allPlugins.count { it.first == repo.name }
                            val manifest = remember(repo.url) {
                                com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.getRepositoryManifest(repo.url)
                            }
                            val iconCandidates = remember(repo.url, repo.iconUrl, manifest?.iconUrl) {
                                com.lagradost.cloudstream3.desktop.repo.RepoIconResolver.resolveCandidates(
                                    primaryIconUrl = manifest?.iconUrl ?: repo.iconUrl,
                                    repoUrl = repo.url,
                                )
                            }
                            RepoDirectoryCard(
                                name = repo.name,
                                url = repo.url,
                                itemCount = pluginCount,
                                itemCountUnit = if (pluginCount == 1) "plugin" else "plugins",
                                iconCandidates = iconCandidates,
                                minHeight = cardMinHeight,
                                contentPadding = cardPadding,
                                onInspect = { selectedRepoForDetail = repo },
                                onCopyUrl = {
                                    val installUrl = com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.getPluginsJsonUrl(repo.url)
                                    val selection = java.awt.datatransfer.StringSelection(installUrl)
                                    java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
                                },
                                onRemove = { pendingRemoveRepo = repo },
                            )
                        }
                    }
                }
            }
        }
    }
}
