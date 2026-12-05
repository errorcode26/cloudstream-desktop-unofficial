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
    val catalogCount = remember(state.catalogByRepo) {
        state.catalogByRepo.values.sumOf { it.size }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Unified Sub-Tab Strip (matches Cloudstream's Installed / Browse / Repositories structure)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val switcherShapes = LocalDesktopButtonShapes.current
            Surface(
                shape = switcherShapes.medium,
                color = if (isLightMode) theme.SurfaceElevated.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.05f),
                border = BorderStroke(
                    0.5.dp,
                    if (isLightMode) theme.Divider.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.12f),
                ),
            ) {
                Row(
                    modifier = Modifier.padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val orderedTabs = listOf(
                        MihonExtensionsSubTab.INSTALLED to Pair(PremiumIcons.Extensions, state.installedExtensions.size),
                        MihonExtensionsSubTab.BROWSE to Pair(Icons.Default.Explore, catalogCount),
                        MihonExtensionsSubTab.REPOSITORIES to Pair(Icons.Default.Folder, state.savedRepos.size),
                    )
                    orderedTabs.forEach { (subTab, meta) ->
                        val (icon, count) = meta
                        val isSelected = state.activeSubTab == subTab
                        val interaction = remember { MutableInteractionSource() }
                        val isHovered by interaction.collectIsHoveredAsState()
                        val isFocused by interaction.collectIsKeyboardFocusedAsState()
                        val isHighlighted = isHovered || isFocused

                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(switcherShapes.compact)
                                .background(
                                    when {
                                        isSelected -> MaterialTheme.colorScheme.primary
                                        isHighlighted -> if (isLightMode) Color.Black.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.08f)
                                        else -> Color.Transparent
                                    },
                                )
                                .hoverable(interaction)
                                .desktopInteractiveFocus(interactionSource = interaction, shape = switcherShapes.compact)
                                .clickable(interactionSource = interaction, indication = null) {
                                    viewModel.onEvent(MihonExtensionsUiEvent.OnSelectSubTab(subTab))
                                }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else theme.TextMuted,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = "${subTab.label} ($count)",
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else if (isHighlighted) {
                                        theme.TextPrimary
                                    } else {
                                        theme.TextMuted
                                    },
                                )
                            }
                        }
                    }
                }
            }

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
        }

        // Sub-Tab Content Area
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = state.activeSubTab,
                transitionSpec = {
                    (fadeIn(tween(160)) togetherWith fadeOut(tween(100)))
                },
                label = "MihonSubTabTransition",
                modifier = Modifier.fillMaxSize(),
            ) { subTab ->
                when (subTab) {
                    MihonExtensionsSubTab.INSTALLED -> MihonInstalledSubTab(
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
                    MihonExtensionsSubTab.BROWSE -> MihonBrowseSubTab(
                        state = state,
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
                    MihonExtensionsSubTab.REPOSITORIES -> MihonRepositoriesSubTab(
                        state = state,
                        installedByPkg = installedByPkg,
                        viewModel = viewModel,
                        onRequestRemoveRepo = { repo -> pendingRepoRemoval = repo },
                    )
                }
            }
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
    var selectedPkgNames by remember { mutableStateOf(emptySet<String>()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
    val extMinSize = (posterWidthDp * 2.2f).coerceAtLeast(320f).dp
    val gridState = rememberLazyGridState()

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

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Installed Mihon Extensions (${installed.size})",
                style = MaterialTheme.typography.titleMedium,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
            }
        }

        if (installed.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Card(
                    modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    ),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Outlined.ExtensionOff,
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                        )
                        Text(
                            "Nothing Installed",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "Install Mihon manga extensions from your repositories or load a local .jar / .apk archive.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        DesktopButton(
                            onClick = onNavigateToBrowse,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text("Browse Catalog", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = extMinSize),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(end = 14.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(installed, key = { it.pkgName }) { entry ->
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
                DesktopVerticalScrollbar(
                    gridState = gridState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun MihonBrowseSubTab(
    state: MihonExtensionsUiState,
    installedByPkg: Map<String, MihonInstalledExtensionEntry>,
    repoNameByUrl: Map<String, String>,
    viewModel: MihonExtensionsViewModel,
    onNavigateToRepos: () -> Unit,
    onInspectRepo: (String) -> Unit,
) {
    val isLightMode = LocalDesktopTheme.current.isLightMode
    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
    val extMinSize = (posterWidthDp * 2.2f).coerceAtLeast(320f).dp
    val gridState = rememberLazyGridState()

    var showLangDropdown by remember { mutableStateOf(false) }
    var showRepoDropdown by remember { mutableStateOf(false) }

    val availableLanguages = remember(state.catalogByRepo) {
        state.catalogByRepo.values.flatten()
            .mapNotNull { it.lang.takeIf { lang -> lang.isNotBlank() } }
            .distinct()
            .sorted()
    }

    val filteredCatalog = remember(
        state.catalogByRepo,
        state.searchQuery,
        state.selectedLangFilter,
        state.selectedRepoFilter,
        state.showNsfw,
    ) {
        val query = state.searchQuery.trim()
        state.catalogByRepo.entries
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
        // Browse Search + Filters Bar (matching Cloudstream's BrowseTab 1:1)
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(
                        width = 0.5.dp,
                        color = if (isLightMode) Color.Black.copy(alpha = 0.1f) else Color.White.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                    ),
                shape = RoundedCornerShape(12.dp),
                color = if (isLightMode) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.05f),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (state.searchQuery.isEmpty()) {
                            Text(
                                "Search Mihon extensions (${filteredCatalog.size})...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                        BasicTextField(
                            value = state.searchQuery,
                            onValueChange = { viewModel.onEvent(MihonExtensionsUiEvent.OnSearchQueryChanged(it)) },
                            singleLine = true,
                            textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (state.searchQuery.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Default.Clear,
                            contentDescription = "Clear",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable { viewModel.onEvent(MihonExtensionsUiEvent.OnSearchQueryChanged("")) },
                        )
                    }
                }
            }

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
        }

        if (filteredCatalog.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Card(
                    modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    ),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val noRepos = state.savedRepos.isEmpty()
                        Icon(
                            if (noRepos) Icons.Outlined.FolderOpen else Icons.Outlined.Extension,
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                        )
                        Text(
                            if (noRepos) "No Mihon Repositories" else "No Matching Extensions",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            if (noRepos) {
                                "Add a Mihon repository index URL in the Repositories tab to browse and install manga extensions."
                            } else {
                                "No extensions matched your current search query or language filter."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        if (noRepos) {
                            Spacer(Modifier.height(6.dp))
                            DesktopButton(
                                onClick = onNavigateToRepos,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            ) {
                                Text("Add Repository", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(6.dp))
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = extMinSize),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(end = 14.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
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
                DesktopVerticalScrollbar(
                    gridState = gridState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                )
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
        val detailGridState = rememberLazyGridState()
        var copied by remember(inspectedRepo.repoUrl) { mutableStateOf(false) }

        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    DesktopFilledTonalButton(
                        onClick = { viewModel.onEvent(MihonExtensionsUiEvent.OnInspectRepository(null)) },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("All Repositories")
                    }

                    Text(
                        inspectedRepo.name.ifBlank { inspectedRepo.repoUrl },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                    )

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            "${repoExtensions.size} Extensions",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        onClick = {
                            val selection = StringSelection(inspectedRepo.repoUrl)
                            Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
                            copied = true
                        },
                        shape = LocalDesktopButtonShapes.current.compact,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = if (copied) Color(0xFF81C784) else MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (copied) "Copied URL!" else "Copy Repo URL",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (copied) Color(0xFF81C784) else MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }

                    DesktopOutlinedButton(
                        onClick = { onRequestRemoveRepo(inspectedRepo) },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Remove")
                    }
                }
            }

            OutlinedTextField(
                value = repoSearchQuery,
                onValueChange = { repoSearchQuery = it },
                placeholder = { Text("Search extensions inside ${inspectedRepo.name.ifBlank { "repository" }}...") },
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                singleLine = true,
                shape = RoundedCornerShape(8.dp),
            )

            Box(modifier = Modifier.fillMaxSize()) {
                if (repoExtensions.isEmpty()) {
                    Text(
                        "No extensions found matching search.",
                        modifier = Modifier.align(Alignment.Center),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = extMinSize),
                        state = detailGridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(end = 14.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(repoExtensions, key = { it.pkgName }) { ext ->
                            val installed = installedByPkg[ext.pkgName]
                            val hasUpdate = installed != null && ext.versionCode > installed.versionCode
                            val sources = installed?.sources?.takeIf { it.isNotEmpty() } ?: ext.sources
                            ExtensionCard(
                                name = ext.name,
                                internalName = ext.pkgName,
                                version = ext.versionCode,
                                versionText = ext.versionName,
                                repoName = inspectedRepo.name.ifBlank { inspectedRepo.repoUrl },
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
                    DesktopVerticalScrollbar(
                        gridState = detailGridState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                }
            }
        }
        return
    }

    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
    val reposGridState = rememberLazyGridState()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompactHeight = maxHeight < 700.dp
        val isCompactWidth = maxWidth < 900.dp
        val repoMinSize = if (isCompactWidth) (posterWidthDp * 1.5f).dp else (posterWidthDp * 1.8f).dp
        val buttonHeight = if (isCompactHeight) 44.dp else 52.dp
        val cardPadding = if (isCompactHeight) 10.dp else 14.dp
        val cardMinHeight = if (isCompactHeight) 100.dp else 120.dp
        val inputBottomPadding = if (isCompactHeight) 6.dp else 10.dp
        val sectionSpacerHeight = if (isCompactHeight) 4.dp else 8.dp

        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = inputBottomPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = state.repoUrlInput,
                    onValueChange = { viewModel.onEvent(MihonExtensionsUiEvent.OnRepoUrlInputChanged(it)) },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Mihon repository index URL (index.min.json or index.pb)...") },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                )
                DesktopButton(
                    onClick = { viewModel.onEvent(MihonExtensionsUiEvent.OnAddRepository) },
                    enabled = !state.isAddingRepo && state.repoUrlInput.isNotBlank(),
                    modifier = Modifier.height(buttonHeight),
                    contentPadding = if (isCompactHeight) PaddingValues(horizontal = 14.dp, vertical = 6.dp) else ButtonDefaults.ContentPadding,
                ) {
                    if (state.isAddingRepo) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Add")
                }
            }

            Text("Saved Repositories (${state.savedRepos.size})", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(sectionSpacerHeight))

            if (state.savedRepos.isEmpty()) {
                Text(
                    "No Mihon repositories yet. Paste an index.min.json or index.pb URL above to browse extensions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = repoMinSize),
                        state = reposGridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(end = 14.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(state.savedRepos, key = { it.repoUrl }) { repo ->
                            val extCount = state.catalogByRepo[repo.repoUrl]?.size ?: 0
                            val repoDisplayName = repo.name.ifBlank { repo.repoUrl }
                            val repoInteraction = remember { MutableInteractionSource() }
                            val isRepoHovered by repoInteraction.collectIsHoveredAsState()
                            val repoCardColor by animateColorAsState(
                                if (isRepoHovered) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                            )
                            val repoBorderColor by animateColorAsState(
                                if (isRepoHovered) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                            )

                            Card(
                                onClick = { viewModel.onEvent(MihonExtensionsUiEvent.OnInspectRepository(repo.repoUrl)) },
                                interactionSource = repoInteraction,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = cardMinHeight)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .desktopInteractiveFocus(
                                        interactionSource = repoInteraction,
                                        shape = RoundedCornerShape(16.dp),
                                        showRing = false,
                                    ),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = repoCardColor),
                                border = BorderStroke(1.dp, repoBorderColor),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxSize().padding(cardPadding),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RepoAvatarBox(repoDisplayName)
                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                            Text(repoDisplayName, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                repo.repoUrl,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                "$extCount extension(s) available • Click to inspect",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }

                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        var cardCopied by remember(repo.repoUrl) { mutableStateOf(false) }
                                        DesktopIconButton(
                                            onClick = {
                                                val selection = StringSelection(repo.repoUrl)
                                                Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
                                                cardCopied = true
                                            },
                                        ) {
                                            Icon(
                                                Icons.Default.ContentCopy,
                                                contentDescription = "Copy repository URL",
                                                modifier = Modifier.size(18.dp),
                                                tint = if (cardCopied) Color(0xFF81C784) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                            )
                                        }
                                        DesktopIconButton(
                                            onClick = { onRequestRemoveRepo(repo) },
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Remove",
                                                modifier = Modifier.size(18.dp),
                                                tint = MaterialTheme.colorScheme.error.copy(alpha = 0.7f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    DesktopVerticalScrollbar(
                        gridState = reposGridState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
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
                        modifier = Modifier.fillMaxSize(),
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
