package com.lagradost.cloudstream3.desktop.ui.screens.extensions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.outlined.ExtensionOff
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopFilledTonalButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.components.ExtensionCard
import com.lagradost.cloudstream3.desktop.ui.screens.PluginSettingsDialog
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.contract.ExtensionsUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsToggleItem
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.runtime.loader.ExtensionLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun pluginHasSettings(plugin: LocalPlugin): Boolean {
    val prefName = plugin.internalName + "_"
    if (com.lagradost.common.storage.PluginSettingsSchemaRegistry.hasSettings(prefName, plugin.name)) return true
    return android.content.res.DesktopResourceRegistry.getLayoutXml("settings", plugin.internalName) != null ||
        android.content.res.DesktopResourceRegistry.getLayoutXml("${plugin.internalName}__settings") != null ||
        android.content.res.DesktopResourceRegistry.getLayoutXml("${plugin.internalName}_settings") != null
}

@Composable
fun InstalledTab(
    viewModel: ExtensionsViewModel,
    syncGeneration: Int,
    onNavigateToBrowse: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsState()
    val installedPlugins = uiState.installedPlugins
    var selectedPlugins by remember { mutableStateOf(setOf<LocalPlugin>()) }
    var searchQuery by remember { mutableStateOf("") }
    val remoteIcons = uiState.remotePluginIcons
    val coroutineScope = rememberCoroutineScope()

    val filteredInstalledPlugins = remember(installedPlugins, searchQuery) {
        if (searchQuery.isBlank()) {
            installedPlugins
        } else {
            val q = searchQuery.trim()
            installedPlugins.filter { plugin ->
                plugin.name.contains(q, ignoreCase = true) ||
                    plugin.internalName.contains(q, ignoreCase = true) ||
                    plugin.repoName.contains(q, ignoreCase = true)
            }
        }
    }

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var activeSettingsPlugin by remember { mutableStateOf<LocalPlugin?>(null) }

    LaunchedEffect(syncGeneration) {
        viewModel.onEvent(ExtensionsUiEvent.OnRefreshInstalled)
    }

    LaunchedEffect(installedPlugins) {
        val activePaths = installedPlugins.mapTo(hashSetOf()) { it.file.absolutePath }
        val pruned = selectedPlugins.filterTo(linkedSetOf()) { it.file.absolutePath in activePaths }
        if (pruned.size != selectedPlugins.size) {
            selectedPlugins = pruned
        }
    }

    activeSettingsPlugin?.let { plugin ->
        val prefName = plugin.internalName + "_"
        PluginSettingsDialog(
            pluginName = plugin.name,
            prefName = prefName,
            jarFile = plugin.file,
            onDismiss = {
                activeSettingsPlugin = null
            },
            onApplied = {
                activeSettingsPlugin = null
                viewModel.onEvent(ExtensionsUiEvent.OnReloadPluginAfterSettings(plugin.file, plugin.name))
            },
        )
    }

    if (showDeleteConfirm) {
        CloudstreamAlertDialog(
            show = true,
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Confirm Uninstall") },
            text = { Text("Are you sure you want to uninstall ${selectedPlugins.size} plugins? This action cannot be undone.") },
            confirmButton = {
                DesktopTextButton(
                    onClick = {
                        showDeleteConfirm = false
                        val toDelete = selectedPlugins.toList()
                        if (toDelete.isNotEmpty()) {
                            viewModel.onEvent(ExtensionsUiEvent.OnUninstallPlugins(toDelete))
                            selectedPlugins = emptySet()
                        }
                    },
                ) {
                    Text("Uninstall", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                DesktopTextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ExtensionSearchToolbar(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search ${installedPlugins.size} installed plugins...",
            matchCount = if (searchQuery.isNotBlank()) filteredInstalledPlugins.size else null,
            searchMaxWidth = 360.dp,
            trailingControls = {
                DesktopFilledTonalButton(
                    onClick = {
                        coroutineScope.launch(Dispatchers.IO) {
                            val sourceFile = com.lagradost.cloudstream3.desktop.utils.NativeFileDialog.open(
                                title = "Load Local Plugin (.cs3 / .jar)",
                                allowedExtensions = listOf(".cs3", ".jar"),
                                category = com.lagradost.cloudstream3.desktop.utils.NativeFileDialog.Category.EXTENSIONS,
                            )
                            if (sourceFile != null && sourceFile.exists()) {
                                viewModel.onEvent(ExtensionsUiEvent.OnLoadLocalPlugin(sourceFile))
                            }
                        }
                    },
                    modifier = Modifier.height(40.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Load Local")
                }

                if (filteredInstalledPlugins.isNotEmpty()) {
                    val visiblePaths = filteredInstalledPlugins.mapTo(hashSetOf()) { it.file.absolutePath }
                    val selectedPaths = selectedPlugins.mapTo(hashSetOf()) { s -> s.file.absolutePath }
                    val allVisibleSelected = filteredInstalledPlugins.all { it.file.absolutePath in selectedPaths }
                    DesktopOutlinedButton(
                        onClick = {
                            selectedPlugins = if (allVisibleSelected) {
                                selectedPlugins.filterNotTo(linkedSetOf()) { it.file.absolutePath in visiblePaths }
                            } else {
                                selectedPlugins + filteredInstalledPlugins
                            }
                        },
                        modifier = Modifier.height(40.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    ) {
                        Text(if (allVisibleSelected) "Clear" else "Select All (${filteredInstalledPlugins.size})")
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = selectedPlugins.isNotEmpty(),
                    enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandHorizontally(),
                    exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkHorizontally(),
                ) {
                    DesktopButton(
                        onClick = { showDeleteConfirm = true },
                        enabled = !uiState.isUninstalling,
                        modifier = Modifier.height(40.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text(if (uiState.isUninstalling) "Uninstalling..." else "Uninstall (${selectedPlugins.size})")
                    }
                }
            },
        )

        SettingsToggleItem(
            label = "Aggressive extension RAM saver",
            subtitle = "Dynamic lazy loading and idle memory eviction are active by default. Enable this for tighter worker caps and faster idle unloading (2m/5m).",
            checked = uiState.lowMemoryExtensions,
            onCheckedChange = { viewModel.onEvent(ExtensionsUiEvent.OnSetLowMemoryExtensions(it)) },
        )

        if (installedPlugins.size > 15) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "High extension count (${installedPlugins.size} installed). Keeping only active extensions ensures lower memory footprint and maximum search responsiveness.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
        val extMinSize = (posterWidthDp * 2.2f).coerceAtLeast(320f).dp

        when {
            installedPlugins.isEmpty() -> {
                ExtensionEmptyStateCard(
                    icon = Icons.Outlined.ExtensionOff,
                    title = "Nothing Installed",
                    description = "You haven't installed any extensions yet. Browse the catalog to find extensions to install.",
                    actionLabel = "Browse Catalog",
                    actionIcon = Icons.AutoMirrored.Filled.ArrowForward,
                    onAction = onNavigateToBrowse,
                )
            }
            filteredInstalledPlugins.isEmpty() -> {
                ExtensionEmptyStateCard(
                    icon = Icons.Outlined.FolderOpen,
                    title = "No matching plugins",
                    description = "No installed plugins matched \"$searchQuery\".",
                    actionLabel = "Clear Search",
                    onAction = { searchQuery = "" },
                )
            }
            else -> {
                ExtensionAdaptiveGrid(
                    minColumnWidth = extMinSize,
                    modifier = Modifier.weight(1f),
                ) {
                    items(filteredInstalledPlugins, key = { it.file.absolutePath }) { plugin ->
                    val finalIcon = plugin.iconUrl
                        ?: remoteIcons[plugin.internalName]
                        ?: remoteIcons[plugin.name]

                    val prefName = plugin.internalName + "_"

                    val instance = remember(plugin) {
                        ExtensionLoader.getPlugin(plugin.file.absolutePath) as? com.lagradost.cloudstream3.plugins.Plugin
                    }
                    val showSettings = pluginHasSettings(plugin)

                    val hasFailedMarker = remember(plugin, syncGeneration) {
                        val baseName = plugin.file.nameWithoutExtension.substringBefore("-jvm").substringBefore("-secure")
                        java.io.File(com.lagradost.common.platform.PlatformPaths.pluginCacheDir, "$baseName.d2j_failed").exists() ||
                            java.io.File(plugin.file.parentFile, "$baseName.d2j_failed").exists()
                    }
                    val isLoaded = instance != null || ExtensionLoader.plugins.containsKey(plugin.file.absolutePath)

                    ExtensionCard(
                        name = plugin.name,
                        internalName = plugin.internalName,
                        version = plugin.version,
                        repoName = plugin.repoName,
                        language = plugin.language,
                        tvTypes = plugin.tvTypes,
                        iconUrl = finalIcon,
                        isInstalled = true,
                        installStatus = if (hasFailedMarker) {
                            "Failed (Click to Retry)"
                        } else if (!isLoaded) {
                            "Disabled"
                        } else {
                            "Installed"
                        },
                        isInstalling = false,
                        onInstallClick = {
                            viewModel.onEvent(ExtensionsUiEvent.OnReloadPluginAfterSettings(plugin.file, plugin.name))
                        },
                        onUninstallClick = { viewModel.onEvent(ExtensionsUiEvent.OnUninstallPlugins(listOf(plugin))) },
                        description = plugin.description,
                        fileSize = plugin.fileSize,
                        onRepoClick = { viewModel.onEvent(ExtensionsUiEvent.OnInspectRepository(plugin.repoName)) },
                        showCheckbox = true,
                        isChecked = selectedPlugins.contains(plugin),
                        onCheckedChange = { isChecked ->
                            selectedPlugins = if (isChecked) {
                                selectedPlugins + plugin
                            } else {
                                selectedPlugins - plugin
                            }
                        },
                        showSettings = showSettings,
                        onSettingsClick = {
                            coroutineScope.launch(Dispatchers.IO) {
                                if (!ExtensionLoader.isPluginLoaded(plugin.file.absolutePath)) {
                                    com.lagradost.cloudstream3.desktop.init.loadPluginForJar(plugin.file)
                                }
                                if (!com.lagradost.common.storage.PluginSettingsSchemaRegistry.hasSettings(prefName, plugin.name)) {
                                    ExtensionLoader.scanAllXmlPreferences(plugin.file, plugin.internalName)
                                }
                                withContext(Dispatchers.Main) {
                                    activeSettingsPlugin = plugin
                                }
                            }
                        },
                    )
                }
            }
        }
        }
    }
}
