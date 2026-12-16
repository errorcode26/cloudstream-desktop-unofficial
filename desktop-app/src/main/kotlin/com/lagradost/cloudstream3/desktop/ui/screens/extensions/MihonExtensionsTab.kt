package com.lagradost.cloudstream3.desktop.ui.screens.extensions

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.ExtensionOff
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.repo.mihon.MihonInstalledExtensionEntry
import com.lagradost.cloudstream3.desktop.repo.mihon.MihonRepositoryManager
import com.lagradost.cloudstream3.desktop.repo.mihon.MihonSavedRepoEntry
import com.lagradost.cloudstream3.desktop.ui.PremiumIcons
import com.lagradost.cloudstream3.desktop.ui.components.AppDropdownMenu
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamCustomDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopFilledTonalButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopMaterialFilterChip
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopSwitch
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.ExtensionCard
import com.lagradost.cloudstream3.desktop.ui.components.FlagImage
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.ToastType
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.mihon.MihonExtensionsSubTab
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.mihon.MihonExtensionsUiEffect
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.mihon.MihonExtensionsUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.mihon.MihonExtensionsUiState
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.mihon.MihonExtensionsViewModel
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes
import com.lagradost.cloudstream3.desktop.utils.NativeFileDialog
import com.lagradost.mihon.ipc.MihonPreferenceSchemaDto
import com.lagradost.mihon.ipc.MihonProtocolSerializer
import com.lagradost.mihon.ipc.MihonRepoExtensionDto
import com.lagradost.mihon.ipc.MihonSourceDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

internal fun filterMihonCatalogForSavedRepos(
    catalogByRepo: Map<String, List<MihonRepoExtensionDto>>,
    savedRepos: List<MihonSavedRepoEntry>,
): Map<String, List<MihonRepoExtensionDto>> {
    if (savedRepos.isEmpty()) return emptyMap()
    val savedNormUrls = savedRepos.map { MihonRepositoryManager.normalizeRepoUrl(it.repoUrl).lowercase() }.toSet()
    return catalogByRepo.filterKeys { repoUrl ->
        MihonRepositoryManager.normalizeRepoUrl(repoUrl).lowercase() in savedNormUrls
    }
}

@Composable
fun MihonExtensionsTab(
    viewModel: MihonExtensionsViewModel,
    onNavigate: (Config) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()
    val theme = LocalDesktopTheme.current
    val isLightMode = theme.isLightMode

    var pendingRepoRemoval by remember { mutableStateOf<MihonSavedRepoEntry?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.onEvent(MihonExtensionsUiEvent.OnRefreshState)
        viewModel.effectFlow.collect { effect ->
            when (effect) {
                is MihonExtensionsUiEffect.ShowMessage -> {
                    if (effect.isError) {
                        AppToastManager.showToast(effect.message, ToastType.ERROR)
                    } else {
                        AppToastManager.showInfo(effect.message)
                    }
                }
            }
        }
    }

    val repoNameByUrl = remember(state.savedRepos) {
        state.savedRepos.associate { it.repoUrl to it.name.ifBlank { it.repoUrl } }
    }
    val installedByPkg = remember(state.installedExtensions) {
        state.installedExtensions.associateBy { it.pkgName }
    }
    val scopedCatalogByRepo = remember(state.catalogByRepo, state.savedRepos) {
        filterMihonCatalogForSavedRepos(state.catalogByRepo, state.savedRepos)
    }
    val catalogCount = remember(scopedCatalogByRepo) {
        scopedCatalogByRepo.values.sumOf { it.size }
    }

    val activeSection = when (state.activeSubTab) {
        MihonExtensionsSubTab.REPOSITORIES -> ExtensionEcosystemSection.REPOSITORIES
        MihonExtensionsSubTab.INSTALLED -> ExtensionEcosystemSection.INSTALLED
        MihonExtensionsSubTab.BROWSE -> ExtensionEcosystemSection.CATALOG
    }

    ExtensionEcosystemWorkspace(
        activeSection = activeSection,
        onSelectSection = { section ->
            val mapped = when (section) {
                ExtensionEcosystemSection.REPOSITORIES -> MihonExtensionsSubTab.REPOSITORIES
                ExtensionEcosystemSection.INSTALLED -> MihonExtensionsSubTab.INSTALLED
                ExtensionEcosystemSection.CATALOG -> MihonExtensionsSubTab.BROWSE
            }
            viewModel.onEvent(MihonExtensionsUiEvent.OnSelectSubTab(mapped))
        },
        repositoriesCount = state.savedRepos.size,
        installedCount = state.installedExtensions.size,
        catalogCount = catalogCount,
        trailingAction = {
            DesktopButton(
                onClick = { onNavigate(Config.MangaHome) },
                enabled = state.activeSources.isNotEmpty(),
                modifier = Modifier.height(40.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "Open Manga (${state.activeSources.size})",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
    ) { section ->
        when (section) {
            ExtensionEcosystemSection.INSTALLED -> MihonInstalledSubTab(
                state = state,
                repoNameByUrl = repoNameByUrl,
                viewModel = viewModel,
                onNavigateToBrowse = {
                    viewModel.onEvent(MihonExtensionsUiEvent.OnSelectSubTab(MihonExtensionsSubTab.BROWSE))
                },
                onInspectRepo = { repoUrl ->
                    viewModel.onEvent(MihonExtensionsUiEvent.OnInspectRepository(repoUrl))
                },
            )
            ExtensionEcosystemSection.CATALOG -> MihonBrowseSubTab(
                state = state,
                scopedCatalogByRepo = scopedCatalogByRepo,
                installedByPkg = installedByPkg,
                repoNameByUrl = repoNameByUrl,
                viewModel = viewModel,
                onNavigateToRepos = {
                    viewModel.onEvent(MihonExtensionsUiEvent.OnSelectSubTab(MihonExtensionsSubTab.REPOSITORIES))
                },
                onInspectRepo = { repoUrl ->
                    viewModel.onEvent(MihonExtensionsUiEvent.OnInspectRepository(repoUrl))
                },
            )
            ExtensionEcosystemSection.REPOSITORIES -> MihonRepositoriesSubTab(
                state = state,
                installedByPkg = installedByPkg,
                viewModel = viewModel,
                onRequestRemoveRepo = { repo -> pendingRepoRemoval = repo },
            )
        }
    }

    // Remove Repository Confirmation Dialog
    val targetRepo = pendingRepoRemoval
    CloudstreamAlertDialog(
        show = targetRepo != null,
        onDismissRequest = { pendingRepoRemoval = null },
        title = { Text("Remove Mihon Repository?") },
        text = {
            val repoLabel = targetRepo?.let { it.name.ifBlank { it.repoUrl } }.orEmpty()
            Text(
                "Remove '$repoLabel' from this profile? Already-installed extensions remain available until uninstalled.",
                fontSize = 13.sp,
            )
        },
        dismissButton = {
            DesktopTextButton(onClick = { pendingRepoRemoval = null }) {
                Text("Cancel")
            }
        },
        confirmButton = {
            DesktopTextButton(
                onClick = {
                    targetRepo?.let { viewModel.onEvent(MihonExtensionsUiEvent.OnRemoveRepository(it.repoUrl)) }
                    pendingRepoRemoval = null
                },
            ) {
                Text("Remove", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            }
        },
    )

    // Source & Preference Configuration Dialog
    val configExt = state.configExtension
    CloudstreamCustomDialog(
        show = configExt != null,
        onDismissRequest = { viewModel.onEvent(MihonExtensionsUiEvent.OnCloseExtensionConfig) },
        modifier = Modifier.fillMaxWidth(0.85f).fillMaxHeight(0.85f),
    ) {
        if (configExt != null) {
            MihonExtensionConfigDialogContent(
                extension = configExt,
                selectedSourceId = state.configSelectedSourceId,
                preferences = state.configPreferences,
                isLoadingPreferences = state.isLoadingPreferences,
                onSelectSource = { viewModel.onEvent(MihonExtensionsUiEvent.OnSelectConfigSource(it)) },
                onUpdatePreference = { sourceId, key, valueJson ->
                    viewModel.onEvent(MihonExtensionsUiEvent.OnUpdateSourcePreference(sourceId, key, valueJson))
                },
                onClose = { viewModel.onEvent(MihonExtensionsUiEvent.OnCloseExtensionConfig) },
            )
        }
    }
}

@Composable
private fun MihonInstalledSubTab(
    state: MihonExtensionsUiState,
    repoNameByUrl: Map<String, String>,
    viewModel: MihonExtensionsViewModel,
    onNavigateToBrowse: () -> Unit,
    onInspectRepo: (String) -> Unit,
) {
    val installed = state.installedExtensions
    var searchQuery by remember { mutableStateOf("") }
    var selectedPkgNames by remember { mutableStateOf(emptySet<String>()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
    val extMinSize = (posterWidthDp * 2.2f).coerceAtLeast(320f).dp

    val filteredInstalled = remember(installed, searchQuery, repoNameByUrl) {
        if (searchQuery.isBlank()) {
            installed
        } else {
            val q = searchQuery.trim()
            installed.filter { entry ->
                val resolvedRepo = repoNameByUrl[entry.repoUrl] ?: entry.repoName
                entry.name.contains(q, ignoreCase = true) ||
                    entry.pkgName.contains(q, ignoreCase = true) ||
                    resolvedRepo.contains(q, ignoreCase = true) ||
                    entry.sources.any { it.name.contains(q, ignoreCase = true) }
            }
        }
    }

    val validSelected = remember(selectedPkgNames, installed) {
        val currentPkgs = installed.map { it.pkgName }.toHashSet()
        selectedPkgNames.filter { it in currentPkgs }.toSet()
    }

    CloudstreamAlertDialog(
        show = showBatchDeleteConfirm,
        onDismissRequest = { showBatchDeleteConfirm = false },
        title = { Text("Confirm Uninstall") },
        text = { Text("Are you sure you want to uninstall ${validSelected.size} Mihon extension(s)? This action cannot be undone.") },
        confirmButton = {
            DesktopTextButton(
                onClick = {
                    showBatchDeleteConfirm = false
                    val targets = validSelected.toList()
                    if (targets.isNotEmpty()) {
                        viewModel.onEvent(MihonExtensionsUiEvent.OnUninstallMultiple(targets))
                        selectedPkgNames = emptySet()
                    }
                },
            ) {
                Text("Uninstall", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            DesktopTextButton(onClick = { showBatchDeleteConfirm = false }) {
                Text("Cancel")
            }
        },
    )

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ExtensionSectionHeader(
            title = "Installed Mihon Extensions",
            count = installed.size,
            subtitle = "Manage installed manga extensions, configure sources, or sideload local archives",
            leadingIcon = Icons.AutoMirrored.Filled.MenuBook,
            actions = {
                DesktopFilledTonalButton(
                    onClick = {
                        coroutineScope.launch(Dispatchers.IO) {
                            val selected = NativeFileDialog.open(
                                title = "Load Local Mihon Extension (.jar / .apk)",
                                allowedExtensions = listOf(".jar", ".apk"),
                                category = NativeFileDialog.Category.EXTENSIONS,
                            )
                            if (selected != null && selected.isFile) {
                                viewModel.onEvent(MihonExtensionsUiEvent.OnInstallLocalArchive(selected))
                            }
                        }
                    },
                    enabled = !state.isSideloading,
                ) {
                    if (state.isSideloading) {
                        CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                    } else {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("Load Local")
                }

                AnimatedVisibility(
                    visible = validSelected.isNotEmpty(),
                    enter = fadeIn() + expandHorizontally(),
                    exit = fadeOut() + shrinkHorizontally(),
                ) {
                    DesktopButton(
                        onClick = { showBatchDeleteConfirm = true },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text("Uninstall (${validSelected.size})")
                    }
                }
            },
        )

        if (installed.isNotEmpty()) {
            ExtensionSearchToolbar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = "Search ${installed.size} Mihon extensions by name, source, or repository...",
                matchCount = filteredInstalled.size,
            )
        }

        when {
            installed.isEmpty() -> {
                ExtensionEmptyStateCard(
                    icon = Icons.Outlined.ExtensionOff,
                    title = "Nothing Installed",
                    description = "Install Mihon manga extensions from your repositories or load a local .jar / .apk archive.",
                    actionLabel = "Browse Catalog",
                    actionIcon = Icons.AutoMirrored.Filled.ArrowForward,
                    onAction = onNavigateToBrowse,
                )
            }
            filteredInstalled.isEmpty() -> {
                ExtensionEmptyStateCard(
                    icon = Icons.Outlined.FolderOpen,
                    title = "No matching extensions",
                    description = "No installed Mihon extensions matched \"$searchQuery\".",
                    actionLabel = "Clear Search",
                    onAction = { searchQuery = "" },
                )
            }
            else -> {
                ExtensionAdaptiveGrid(
                    minColumnWidth = extMinSize,
                    modifier = Modifier.weight(1f),
                ) {
                    items(filteredInstalled, key = { it.pkgName }) { entry ->
                        val catalogMatch = state.catalogByRepo[entry.repoUrl]
                            ?.firstOrNull { it.pkgName.equals(entry.pkgName, ignoreCase = true) }
                        val hasUpdate = catalogMatch != null && catalogMatch.versionCode > entry.versionCode
                        val resolvedRepoName = repoNameByUrl[entry.repoUrl] ?: entry.repoName.ifBlank { "Local" }
                        val hasSavedRepo = entry.repoUrl.isNotBlank() && state.savedRepos.any {
                            it.repoUrl.equals(entry.repoUrl, ignoreCase = true)
                        }
                        val sourceChips = buildList {
                            if (entry.isNsfw) add("18+")
                            entry.sources.take(if (entry.isNsfw) 2 else 3).forEach { add(it.name) }
                        }
                        val descriptionText = if (entry.sources.isEmpty()) {
                            entry.pkgName
                        } else {
                            "${entry.sources.size} source(s): " + entry.sources.take(4).joinToString(", ") { it.name }
                        }

                        ExtensionCard(
                            name = entry.name,
                            internalName = entry.pkgName,
                            version = entry.versionCode,
                            versionText = entry.versionName,
                            repoName = resolvedRepoName,
                            language = entry.lang,
                            tvTypes = sourceChips,
                            iconUrl = entry.iconUrl ?: catalogMatch?.iconUrl,
                            isInstalled = true,
                            installStatus = "Installed",
                            isInstalling = entry.pkgName in state.busyPkgNames,
                            onInstallClick = {},
                            onUninstallClick = {
                                viewModel.onEvent(MihonExtensionsUiEvent.OnUninstallExtension(entry.pkgName))
                            },
                            hasUpdate = hasUpdate,
                            onUpdateClick = catalogMatch?.let { cat ->
                                { viewModel.onEvent(MihonExtensionsUiEvent.OnInstallCatalogExtension(cat)) }
                            },
                            description = descriptionText,
                            onRepoClick = if (hasSavedRepo) {
                                { onInspectRepo(entry.repoUrl) }
                            } else {
                                null
                            },
                            showCheckbox = true,
                            isChecked = entry.pkgName in validSelected,
                            onCheckedChange = { checked ->
                                selectedPkgNames = if (checked) validSelected + entry.pkgName else validSelected - entry.pkgName
                            },
                            showSettings = entry.sources.isNotEmpty(),
                            onSettingsClick = {
                                viewModel.onEvent(MihonExtensionsUiEvent.OnOpenExtensionConfig(entry))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MihonBrowseSubTab(
    state: MihonExtensionsUiState,
    scopedCatalogByRepo: Map<String, List<MihonRepoExtensionDto>>,
    installedByPkg: Map<String, MihonInstalledExtensionEntry>,
    repoNameByUrl: Map<String, String>,
    viewModel: MihonExtensionsViewModel,
    onNavigateToRepos: () -> Unit,
    onInspectRepo: (String) -> Unit,
) {
    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
    val extMinSize = (posterWidthDp * 2.2f).coerceAtLeast(320f).dp

    var showLangDropdown by remember { mutableStateOf(false) }
    var showRepoDropdown by remember { mutableStateOf(false) }

    val availableLanguages = remember(scopedCatalogByRepo) {
        scopedCatalogByRepo.values.flatten()
            .mapNotNull { it.lang.takeIf { lang -> lang.isNotBlank() } }
            .distinct()
            .sorted()
    }

    val filteredCatalog = remember(
        scopedCatalogByRepo,
        state.searchQuery,
        state.selectedLangFilter,
        state.selectedRepoFilter,
        state.showNsfw,
    ) {
        val query = state.searchQuery.trim()
        scopedCatalogByRepo.entries
            .filter { (repoUrl, _) ->
                state.selectedRepoFilter == null || repoUrl.equals(state.selectedRepoFilter, ignoreCase = true)
            }
            .flatMap { (repoUrl, extensions) ->
                val resolvedRepoName = repoNameByUrl[repoUrl] ?: repoUrl
                extensions.map { ext -> Triple(repoUrl, resolvedRepoName, ext) }
            }
            .filter { (_, _, ext) ->
                val matchesQuery = query.isEmpty() ||
                    ext.name.contains(query, ignoreCase = true) ||
                    ext.pkgName.contains(query, ignoreCase = true) ||
                    ext.sources.any { it.name.contains(query, ignoreCase = true) }
                val matchesLang = state.selectedLangFilter == null ||
                    ext.lang.equals(state.selectedLangFilter, ignoreCase = true)
                val matchesNsfw = state.showNsfw || !ext.isNsfw
                matchesQuery && matchesLang && matchesNsfw
            }
            .sortedBy { it.third.name.lowercase() }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ExtensionSearchToolbar(
            query = state.searchQuery,
            onQueryChange = { viewModel.onEvent(MihonExtensionsUiEvent.OnSearchQueryChanged(it)) },
            placeholder = "Search Mihon extensions (${filteredCatalog.size})...",
            matchCount = filteredCatalog.size,
            modifier = Modifier.padding(bottom = 12.dp),
            trailingControls = {
                // Language Dropdown
                Box {
                    DesktopFilledTonalButton(
                        onClick = { showLangDropdown = true },
                        modifier = Modifier.height(44.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Text(
                            state.selectedLangFilter?.uppercase()?.let { "Lang: $it" } ?: "Lang: All",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    AppDropdownMenu(expanded = showLangDropdown, onDismissRequest = { showLangDropdown = false }) {
                        DropdownMenuItem(
                            text = { Text("All Languages", fontSize = 12.sp) },
                            onClick = {
                                viewModel.onEvent(MihonExtensionsUiEvent.OnSelectLangFilter(null))
                                showLangDropdown = false
                            },
                        )
                        availableLanguages.forEach { lang ->
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FlagImage(lang, modifier = Modifier.size(16.dp))
                                        Text(lang.uppercase(), fontSize = 12.sp)
                                    }
                                },
                                onClick = {
                                    viewModel.onEvent(MihonExtensionsUiEvent.OnSelectLangFilter(lang))
                                    showLangDropdown = false
                                },
                            )
                        }
                    }
                }

                // Repository Dropdown
                Box {
                    DesktopFilledTonalButton(
                        onClick = { showRepoDropdown = true },
                        modifier = Modifier.height(44.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        val repoLabel = state.selectedRepoFilter?.let { repoNameByUrl[it] ?: "Repo" } ?: "Repo: All"
                        Text(repoLabel, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    AppDropdownMenu(expanded = showRepoDropdown, onDismissRequest = { showRepoDropdown = false }) {
                        DropdownMenuItem(
                            text = { Text("All Repositories", fontSize = 12.sp) },
                            onClick = {
                                viewModel.onEvent(MihonExtensionsUiEvent.OnSelectRepoFilter(null))
                                showRepoDropdown = false
                            },
                        )
                        state.savedRepos.forEach { repo ->
                            DropdownMenuItem(
                                text = { Text(repo.name.ifBlank { repo.repoUrl }, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                onClick = {
                                    viewModel.onEvent(MihonExtensionsUiEvent.OnSelectRepoFilter(repo.repoUrl))
                                    showRepoDropdown = false
                                },
                            )
                        }
                    }
                }

                DesktopMaterialFilterChip(
                    selected = state.showNsfw,
                    onClick = { viewModel.onEvent(MihonExtensionsUiEvent.OnToggleShowNsfw(!state.showNsfw)) },
                    label = { Text("Show 18+", fontSize = 12.sp) },
                )

                DesktopFilledTonalButton(
                    onClick = { viewModel.onEvent(MihonExtensionsUiEvent.OnSyncAllRepositories) },
                    enabled = !state.isSyncingRepos && state.savedRepos.isNotEmpty(),
                    modifier = Modifier.height(44.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    if (state.isSyncingRepos) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sync", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            },
        )

        if (filteredCatalog.isEmpty()) {
            val noRepos = state.savedRepos.isEmpty()
            ExtensionEmptyStateCard(
                icon = if (noRepos) Icons.Outlined.FolderOpen else Icons.Outlined.Extension,
                title = if (noRepos) "No Mihon Repositories" else "No Matching Extensions",
                description = if (noRepos) {
                    "Add a Mihon repository index URL in the Repositories tab to browse and install manga extensions."
                } else {
                    "No extensions matched your current search query or filters."
                },
                actionLabel = if (noRepos) "Add Repository" else "Clear Search",
                actionIcon = if (noRepos) Icons.AutoMirrored.Filled.ArrowForward else null,
                onAction = if (noRepos) {
                    onNavigateToRepos
                } else {
                    { viewModel.onEvent(MihonExtensionsUiEvent.OnSearchQueryChanged("")) }
                },
            )
        } else {
            ExtensionAdaptiveGrid(minColumnWidth = extMinSize) {
                items(filteredCatalog, key = { (repoUrl, _, ext) -> "${repoUrl}_${ext.pkgName}" }) { (repoUrl, repoName, ext) ->
                        val installed = installedByPkg[ext.pkgName]
                        val hasUpdate = installed != null && ext.versionCode > installed.versionCode
                        val sources = installed?.sources?.takeIf { it.isNotEmpty() } ?: ext.sources
                        val sourceChips = buildList {
                            if (ext.isNsfw) add("18+")
                            sources.take(if (ext.isNsfw) 2 else 3).forEach { add(it.name) }
                        }
                        val descriptionText = if (sources.isEmpty()) {
                            ext.pkgName
                        } else {
                            "${sources.size} source(s): " + sources.take(4).joinToString(", ") { it.name }
                        }

                        ExtensionCard(
                            name = ext.name,
                            internalName = ext.pkgName,
                            version = ext.versionCode,
                            versionText = ext.versionName,
                            repoName = repoName,
                            language = ext.lang,
                            tvTypes = sourceChips,
                            iconUrl = ext.iconUrl ?: installed?.iconUrl,
                            isInstalled = installed != null,
                            installStatus = if (installed != null) "Installed" else "Not Installed",
                            isInstalling = ext.pkgName in state.busyPkgNames,
                            onInstallClick = {
                                viewModel.onEvent(MihonExtensionsUiEvent.OnInstallCatalogExtension(ext))
                            },
                            hasUpdate = hasUpdate,
                            onUpdateClick = {
                                viewModel.onEvent(MihonExtensionsUiEvent.OnInstallCatalogExtension(ext))
                            },
                            description = descriptionText,
                            onRepoClick = { onInspectRepo(repoUrl) },
                            showSettings = installed != null && sources.isNotEmpty(),
                            onSettingsClick = {
                                installed?.let { viewModel.onEvent(MihonExtensionsUiEvent.OnOpenExtensionConfig(it)) }
                            },
                        )
                    }
                }
            }
        }
    }

@Composable
private fun MihonRepositoriesSubTab(
    state: MihonExtensionsUiState,
    installedByPkg: Map<String, MihonInstalledExtensionEntry>,
    viewModel: MihonExtensionsViewModel,
    onRequestRemoveRepo: (MihonSavedRepoEntry) -> Unit,
) {
    val inspectedRepo = state.savedRepos.firstOrNull {
        state.inspectedRepoUrl != null && it.repoUrl.equals(state.inspectedRepoUrl, ignoreCase = true)
    }

    if (inspectedRepo != null) {
        var repoSearchQuery by remember(inspectedRepo.repoUrl) { mutableStateOf("") }
        val repoExtensions = remember(state.catalogByRepo, inspectedRepo.repoUrl, repoSearchQuery) {
            val all = state.catalogByRepo[inspectedRepo.repoUrl].orEmpty()
            if (repoSearchQuery.isBlank()) {
                all
            } else {
                val q = repoSearchQuery.trim()
                all.filter { ext ->
                    ext.name.contains(q, ignoreCase = true) ||
                        ext.pkgName.contains(q, ignoreCase = true) ||
                        ext.sources.any { it.name.contains(q, ignoreCase = true) }
                }
            }
        }

        val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
        val extMinSize = (posterWidthDp * 2.2f).coerceAtLeast(320f).dp
        val displayRepoName = inspectedRepo.name.ifBlank { inspectedRepo.repoUrl }
        val detailIconCandidates = remember(inspectedRepo.repoUrl, inspectedRepo.iconUrl, inspectedRepo.website) {
            com.lagradost.cloudstream3.desktop.repo.RepoIconResolver.resolveCandidates(
                primaryIconUrl = inspectedRepo.iconUrl,
                repoUrl = inspectedRepo.repoUrl,
                websiteUrl = inspectedRepo.website,
            )
        }

        ExtensionRepoDetailScaffold(
            repoName = displayRepoName,
            repoUrl = inspectedRepo.repoUrl,
            itemCount = repoExtensions.size,
            itemCountLabel = if (repoExtensions.size == 1) "Extension" else "Extensions",
            searchQuery = repoSearchQuery,
            onSearchQueryChange = { repoSearchQuery = it },
            searchPlaceholder = "Search extensions inside $displayRepoName...",
            copyLabel = "Copy Repo URL",
            copiedLabel = "Copied URL!",
            onCopyUrl = {
                val selection = StringSelection(inspectedRepo.repoUrl)
                Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
            },
            onBack = { viewModel.onEvent(MihonExtensionsUiEvent.OnInspectRepository(null)) },
            onRemove = { onRequestRemoveRepo(inspectedRepo) },
            avatarContent = {
                RepoLogoAvatar(
                    name = displayRepoName,
                    iconCandidates = detailIconCandidates,
                    size = 42.dp,
                )
            },
        ) {
            if (repoExtensions.isEmpty()) {
                ExtensionEmptyStateCard(
                    icon = Icons.Outlined.FolderOpen,
                    title = "No extensions found",
                    description = if (repoSearchQuery.isBlank()) {
                        "This repository index currently contains no listed extensions."
                    } else {
                        "No extensions matched \"$repoSearchQuery\" in $displayRepoName."
                    },
                    actionLabel = if (repoSearchQuery.isNotBlank()) "Clear Search" else null,
                    onAction = if (repoSearchQuery.isNotBlank()) {
                        { repoSearchQuery = "" }
                    } else {
                        null
                    },
                )
            } else {
                ExtensionAdaptiveGrid(minColumnWidth = extMinSize) {
                    items(repoExtensions, key = { it.pkgName }) { ext ->
                        val installed = installedByPkg[ext.pkgName]
                        val hasUpdate = installed != null && ext.versionCode > installed.versionCode
                        val sources = installed?.sources?.takeIf { it.isNotEmpty() } ?: ext.sources
                        ExtensionCard(
                            name = ext.name,
                            internalName = ext.pkgName,
                            version = ext.versionCode,
                            versionText = ext.versionName,
                            repoName = displayRepoName,
                            language = ext.lang,
                            tvTypes = buildList {
                                if (ext.isNsfw) add("18+")
                                sources.take(if (ext.isNsfw) 2 else 3).forEach { add(it.name) }
                            },
                            iconUrl = ext.iconUrl ?: installed?.iconUrl,
                            isInstalled = installed != null,
                            installStatus = if (installed != null) "Installed" else "Not Installed",
                            isInstalling = ext.pkgName in state.busyPkgNames,
                            onInstallClick = {
                                viewModel.onEvent(MihonExtensionsUiEvent.OnInstallCatalogExtension(ext))
                            },
                            hasUpdate = hasUpdate,
                            onUpdateClick = {
                                viewModel.onEvent(MihonExtensionsUiEvent.OnInstallCatalogExtension(ext))
                            },
                            description = if (sources.isEmpty()) ext.pkgName else "${sources.size} source(s): " + sources.take(4).joinToString(", ") { it.name },
                            showSettings = installed != null && sources.isNotEmpty(),
                            onSettingsClick = {
                                installed?.let { viewModel.onEvent(MihonExtensionsUiEvent.OnOpenExtensionConfig(it)) }
                            },
                        )
                    }
                }
            }
        }
        return
    }

    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()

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
                title = "Mihon Repositories",
                count = state.savedRepos.size,
                subtitle = "Add index.min.json or index.pb repository URLs to sync manga extensions",
                leadingIcon = Icons.Default.Folder,
            )

            ExtensionUrlInstallBar(
                url = state.repoUrlInput,
                onUrlChange = { viewModel.onEvent(MihonExtensionsUiEvent.OnRepoUrlInputChanged(it)) },
                placeholder = "Paste Mihon repository index URL (index.min.json or index.pb)...",
                buttonLabel = "Add Repo",
                buttonIcon = Icons.Default.Add,
                isSubmitting = state.isAddingRepo,
                onSubmit = {
                    if (state.repoUrlInput.isNotBlank() && !state.isAddingRepo) {
                        viewModel.onEvent(MihonExtensionsUiEvent.OnAddRepository)
                    }
                },
            )

            if (state.savedRepos.isEmpty()) {
                ExtensionEmptyStateCard(
                    icon = Icons.Outlined.FolderOpen,
                    title = "No Mihon Repositories Yet",
                    description = "Paste an index.min.json or index.pb repository URL above to index and install manga extensions.",
                    modifier = Modifier.weight(1f),
                )
            } else {
                ExtensionAdaptiveGrid(
                    minColumnWidth = repoMinSize,
                    modifier = Modifier.weight(1f),
                ) {
                    items(state.savedRepos, key = { it.repoUrl }) { repo ->
                        val extCount = state.catalogByRepo[repo.repoUrl]?.size ?: 0
                        val repoDisplayName = repo.name.ifBlank { repo.repoUrl }
                        val iconCandidates = remember(repo.repoUrl, repo.iconUrl, repo.website) {
                            com.lagradost.cloudstream3.desktop.repo.RepoIconResolver.resolveCandidates(
                                primaryIconUrl = repo.iconUrl,
                                repoUrl = repo.repoUrl,
                                websiteUrl = repo.website,
                            )
                        }
                        RepoDirectoryCard(
                            name = repoDisplayName,
                            url = repo.repoUrl,
                            itemCount = extCount,
                            itemCountUnit = if (extCount == 1) "extension" else "extensions",
                            iconCandidates = iconCandidates,
                            minHeight = cardMinHeight,
                            contentPadding = cardPadding,
                            onInspect = { viewModel.onEvent(MihonExtensionsUiEvent.OnInspectRepository(repo.repoUrl)) },
                            onCopyUrl = {
                                val selection = StringSelection(repo.repoUrl)
                                Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
                            },
                            onRemove = { onRequestRemoveRepo(repo) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MihonExtensionConfigDialogContent(
    extension: MihonInstalledExtensionEntry,
    selectedSourceId: Long?,
    preferences: List<MihonPreferenceSchemaDto>,
    isLoadingPreferences: Boolean,
    onSelectSource: (Long) -> Unit,
    onUpdatePreference: (Long, String, String) -> Unit,
    onClose: () -> Unit,
) {
    val listState = rememberLazyListState()
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(extension.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                "${extension.pkgName} • v${extension.versionName} • ${extension.sources.size} source(s)",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (extension.sources.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                extension.sources.forEach { source ->
                    DesktopMaterialFilterChip(
                        selected = source.id == selectedSourceId,
                        onClick = { onSelectSource(source.id) },
                        label = {
                            Text("${source.name} (${source.lang.uppercase()})", fontSize = 12.sp)
                        },
                    )
                }
            }
        }

        val activeSource = extension.sources.firstOrNull { it.id == selectedSourceId }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                activeSource == null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No sources reported by this extension.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                !activeSource.isConfigurable -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "'${activeSource.name}' has no configurable preferences.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                isLoadingPreferences -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                preferences.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("This source exposes no preference items.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(end = 14.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .desktopDragScroll(listState, Orientation.Vertical),
                    ) {
                        items(preferences, key = { "${it.sourceId}_${it.key}" }) { pref ->
                            MihonPreferenceRow(
                                pref = pref,
                                onUpdate = { valueJson -> onUpdatePreference(pref.sourceId, pref.key, valueJson) },
                            )
                        }
                    }
                    DesktopVerticalScrollbar(
                        listState = listState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DesktopButton(
                onClick = onClose,
                modifier = Modifier.height(40.dp),
            ) {
                Text("Done")
            }
        }
    }
}

@Composable
private fun MihonPreferenceRow(
    pref: MihonPreferenceSchemaDto,
    onUpdate: (String) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = theme.SurfaceElevated.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        when (pref.type) {
            "switch" -> {
                val checked = (pref.currentValue ?: pref.defaultValue)?.toBooleanStrictOrNull() ?: false
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(pref.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        pref.summary?.takeIf { it.isNotBlank() }?.let {
                            Text(it, fontSize = 11.sp, color = theme.TextMuted)
                        }
                    }
                    DesktopSwitch(
                        checked = checked,
                        onCheckedChange = { newVal ->
                            onUpdate(MihonProtocolSerializer.encode(newVal))
                        },
                    )
                }
            }
            "list" -> {
                var expanded by remember(pref.key) { mutableStateOf(false) }
                val currentVal = pref.currentValue ?: pref.defaultValue ?: ""
                val currentIndex = pref.entryValues.indexOf(currentVal)
                val currentLabel = if (currentIndex in pref.entries.indices) pref.entries[currentIndex] else currentVal
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(pref.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        pref.summary?.takeIf { it.isNotBlank() }?.let {
                            Text(it, fontSize = 11.sp, color = theme.TextMuted)
                        }
                    }
                    Box {
                        DesktopOutlinedButton(
                            onClick = { expanded = true },
                            modifier = Modifier.height(36.dp),
                        ) {
                            Text(currentLabel.ifBlank { "Select" }, fontSize = 12.sp)
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        AppDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            pref.entryValues.forEachIndexed { idx, value ->
                                val label = pref.entries.getOrElse(idx) { value }
                                DropdownMenuItem(
                                    text = { Text(label, fontSize = 12.sp) },
                                    onClick = {
                                        onUpdate(MihonProtocolSerializer.encode(value))
                                        expanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
            "multi_select" -> {
                val selectedValues = remember(pref.currentValue, pref.defaultValue) {
                    runCatching {
                        MihonProtocolSerializer.decode<List<String>>(pref.currentValue ?: pref.defaultValue ?: "[]").toSet()
                    }.getOrDefault(emptySet())
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(pref.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    pref.summary?.takeIf { it.isNotBlank() }?.let {
                        Text(it, fontSize = 11.sp, color = theme.TextMuted)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        pref.entryValues.forEachIndexed { idx, value ->
                            val label = pref.entries.getOrElse(idx) { value }
                            val isSelected = value in selectedValues
                            DesktopMaterialFilterChip(
                                selected = isSelected,
                                onClick = {
                                    val updated = if (isSelected) selectedValues - value else selectedValues + value
                                    onUpdate(MihonProtocolSerializer.encode(updated.toList()))
                                },
                                label = { Text(label, fontSize = 11.sp) },
                            )
                        }
                    }
                }
            }
            else -> {
                var draft by remember(pref.key, pref.currentValue) {
                    mutableStateOf(pref.currentValue ?: pref.defaultValue ?: "")
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(pref.title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        )
                    }
                    DesktopTextButton(
                        onClick = { onUpdate(MihonProtocolSerializer.encode(draft)) },
                    ) {
                        Text("Save")
                    }
                }
            }
        }
    }
}
