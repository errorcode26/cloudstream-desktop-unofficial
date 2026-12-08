package com.lagradost.cloudstream3.desktop.ui.screens.extensions

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Update
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.DesktopDimens
import com.lagradost.cloudstream3.desktop.ui.PremiumIcons
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopFilledTonalButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTabHeader
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTabScaffold
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.contract.ExtensionsUiEffect
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.contract.ExtensionsUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.mihon.MihonExtensionsUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.mihon.MihonExtensionsViewModel
import com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsAddons
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal data class ExtensionsRouteState(
    val ecosystemIndex: Int,
    val cloudstreamSection: ExtensionEcosystemSection = ExtensionEcosystemSection.CATALOG,
    val showUpdateHistory: Boolean = false,
)

internal fun resolveExtensionRouteState(initialTab: Int): ExtensionsRouteState = when (initialTab) {
    1 -> ExtensionsRouteState(ecosystemIndex = 0, cloudstreamSection = ExtensionEcosystemSection.INSTALLED)
    2 -> ExtensionsRouteState(ecosystemIndex = 0, cloudstreamSection = ExtensionEcosystemSection.REPOSITORIES)
    3 -> ExtensionsRouteState(ecosystemIndex = 1)
    4 -> ExtensionsRouteState(ecosystemIndex = 2)
    5 -> ExtensionsRouteState(ecosystemIndex = 0, showUpdateHistory = true)
    else -> ExtensionsRouteState(ecosystemIndex = 0, cloudstreamSection = ExtensionEcosystemSection.CATALOG)
}

@Composable
fun ComposeExtensionScreen(
    onNavigate: (Config) -> Unit,
    initialTab: Int = 0,
    viewModel: ExtensionsViewModel,
    isInsideSettings: Boolean = false,
    mihonViewModel: MihonExtensionsViewModel? = null,
) {
    data class ExtensionEcosystemTabItem(
        val title: String,
        val icon: androidx.compose.ui.graphics.vector.ImageVector,
        val isExternal: Boolean = false,
    )

    val initialRoute = remember(initialTab) { resolveExtensionRouteState(initialTab) }
    var selectedEcosystem by remember(initialTab) { mutableStateOf(initialRoute.ecosystemIndex) }
    var cloudstreamSection by remember(initialTab) { mutableStateOf(initialRoute.cloudstreamSection) }
    var showUpdateHistory by remember(initialTab) { mutableStateOf(initialRoute.showUpdateHistory) }

    val ownedMihonViewModel = remember(mihonViewModel) {
        if (mihonViewModel == null) MihonExtensionsViewModel() else null
    }
    DisposableEffect(ownedMihonViewModel) {
        onDispose { ownedMihonViewModel?.dispose() }
    }
    val activeMihonViewModel = mihonViewModel ?: ownedMihonViewModel!!
    val tabs = remember {
        listOf(
            ExtensionEcosystemTabItem("CloudStream", PremiumIcons.Extensions),
            ExtensionEcosystemTabItem("Stremio Addons", Icons.Default.Public, isExternal = true),
            ExtensionEcosystemTabItem("Mihon Manga", Icons.AutoMirrored.Filled.MenuBook),
        )
    }
    val uiState by viewModel.uiState.collectAsState()
    val mihonUiState by activeMihonViewModel.uiState.collectAsState()
    val syncGen = uiState.syncGeneration
    val inspectedRepoName = uiState.inspectedRepoName
    val activeDetailRepo = remember(uiState.savedRepositories, inspectedRepoName, selectedEcosystem, showUpdateHistory) {
        if (!showUpdateHistory && selectedEcosystem == 0 && !inspectedRepoName.isNullOrBlank()) {
            uiState.savedRepositories.find { it.name.equals(inspectedRepoName, ignoreCase = true) }
        } else {
            null
        }
    }

    LaunchedEffect(inspectedRepoName) {
        if (!inspectedRepoName.isNullOrBlank()) {
            showUpdateHistory = false
            selectedEcosystem = 0
            cloudstreamSection = ExtensionEcosystemSection.REPOSITORIES
        }
    }

    LaunchedEffect(viewModel.effectFlow) {
        viewModel.effectFlow.collect { effect ->
            when (effect) {
                is ExtensionsUiEffect.ClearActiveProvider -> {
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        DesktopDataStore.removeProfileKey("preferred_provider_name")
                    }
                    com.lagradost.common.logging.AppLogger.i(
                        "ExtensionsScreen: cleared active provider '${effect.removedProviderName}' after plugin removal.",
                    )
                }
                is ExtensionsUiEffect.ShowNotification -> {
                    com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showInfo(effect.message)
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompactHeight = maxHeight < 780.dp
        val isCompactWidth = maxWidth < 950.dp
        val tabHorizontalPadding = if (isCompactWidth) 10.dp else 14.dp
        val tabVerticalPadding = if (isCompactHeight) 6.dp else 9.dp
        val dividerBottomPadding = if (isCompactHeight) 8.dp else 12.dp
        val bannerBottomPadding = if (isCompactHeight) 8.dp else 14.dp
        val isSyncingActiveTab = if (selectedEcosystem == 2) mihonUiState.isSyncingRepos else uiState.isSyncing
        val scope = rememberCoroutineScope()
        var isRecommendationDismissed by remember {
            mutableStateOf(DesktopDataStore.getKey<Boolean>("extensions_profile_scope_banner_dismissed") == true)
        }

        val actionBarContent: @Composable RowScope.() -> Unit = {
            if (uiState.activeProfileName.isNotBlank() && selectedEcosystem != 1 && !showUpdateHistory) {
                DesktopBadgePill(
                    text = "Profile: ${uiState.activeProfileName}",
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)),
                    shape = RoundedCornerShape(8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    leadingIcon = Icons.Default.Person,
                    leadingIconSize = 14.dp,
                    itemSpacing = 6.dp,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            DesktopFilledTonalButton(
                onClick = { showUpdateHistory = !showUpdateHistory },
                contentPadding = if (isCompactHeight) PaddingValues(horizontal = 10.dp, vertical = 6.dp) else PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                colors = if (showUpdateHistory) {
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    ButtonDefaults.filledTonalButtonColors()
                },
            ) {
                Icon(Icons.Default.Update, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Update Logs", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }

            if (!showUpdateHistory && selectedEcosystem != 1) {
                DesktopFilledTonalButton(
                    onClick = {
                        if (!isSyncingActiveTab) {
                            if (selectedEcosystem == 2) {
                                activeMihonViewModel.onEvent(MihonExtensionsUiEvent.OnSyncAllRepositories)
                            } else {
                                viewModel.onEvent(ExtensionsUiEvent.OnSyncAllRepos)
                            }
                        }
                    },
                    contentPadding = if (isCompactHeight) PaddingValues(horizontal = 10.dp, vertical = 6.dp) else ButtonDefaults.ContentPadding,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                ) {
                    if (isSyncingActiveTab) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Refreshing...")
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Refresh All")
                    }
                }
            }
        }

        if (activeDetailRepo != null) {
            val detailPadding = if (isInsideSettings) {
                PaddingValues(0.dp)
            } else {
                PaddingValues(
                    horizontal = DesktopDimens.TabInnerHorizontalPadding,
                    vertical = DesktopDimens.TabInnerVerticalPadding,
                )
            }
            Box(modifier = Modifier.fillMaxSize().padding(detailPadding)) {
                CloudstreamRepoDetailScreen(
                    repo = activeDetailRepo,
                    viewModel = viewModel,
                    onBack = { viewModel.onEvent(ExtensionsUiEvent.OnInspectRepository("")) },
                )
            }
        } else {
        DesktopTabScaffold(
            contentPadding = if (isInsideSettings) {
                PaddingValues(0.dp)
            } else {
                PaddingValues(
                    horizontal = DesktopDimens.TabInnerHorizontalPadding,
                    vertical = DesktopDimens.TabInnerVerticalPadding,
                )
            },
            verticalSpacing = if (isCompactHeight) 8.dp else 12.dp,
            header = if (!isInsideSettings) {
                {
                    DesktopTabHeader(title = "Extensions", actions = actionBarContent)
                }
            } else {
                null
            },
            filterBar = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(if (isCompactWidth) 6.dp else 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        tabs.forEachIndexed { index, tab ->
                            val isSelected = !showUpdateHistory && selectedEcosystem == index
                            val isExternalTab = tab.isExternal
                            val accentColor = if (isExternalTab) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                            val tabInteraction = remember { MutableInteractionSource() }
                            val tabShape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.medium

                            Surface(
                                onClick = {
                                    showUpdateHistory = false
                                    selectedEcosystem = index
                                },
                                interactionSource = tabInteraction,
                                shape = tabShape,
                                color = when {
                                    isSelected && isExternalTab -> accentColor.copy(alpha = 0.20f)
                                    isSelected -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                },
                                border = if (isSelected) BorderStroke(1.dp, accentColor.copy(alpha = 0.55f)) else null,
                                modifier = Modifier.desktopInteractiveFocus(
                                    interactionSource = tabInteraction,
                                    shape = tabShape,
                                ),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = tabHorizontalPadding, vertical = tabVerticalPadding),
                                ) {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = null,
                                        tint = when {
                                            isSelected && isExternalTab -> accentColor
                                            isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(16.dp),
                                    )

                                    Text(
                                        text = tab.title,
                                        color = when {
                                            isSelected && isExternalTab -> accentColor
                                            isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                    }

                    if (isInsideSettings) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(start = 12.dp),
                            content = actionBarContent,
                        )
                    }
                }
            },
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                HorizontalDivider(
                    modifier = Modifier.padding(bottom = dividerBottomPadding),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                )

            if (!isRecommendationDismissed && !showUpdateHistory && (selectedEcosystem == 0 || selectedEcosystem == 2)) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)),
                    modifier = Modifier.fillMaxWidth().padding(bottom = bannerBottomPadding),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = if (isCompactHeight) 5.dp else 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Repositories and extensions are scoped per profile (${uiState.activeProfileName.ifBlank { "Active" }}). Identical extensions across profiles reuse cached binaries automatically without re-downloading.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.90f),
                            modifier = Modifier.weight(1f),
                        )
                        DesktopIconButton(
                            onClick = {
                                isRecommendationDismissed = true
                                scope.launch(Dispatchers.IO) {
                                    DesktopDataStore.setKey("extensions_profile_scope_banner_dismissed", true)
                                }
                            },
                            modifier = Modifier.size(20.dp),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Dismiss", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                        }
                    }
                }
            }

            // Full Width Content Area with Dedicated Ecosystem Views
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                val activeViewKey = if (showUpdateHistory) -1 else selectedEcosystem
                AnimatedContent(
                    targetState = activeViewKey,
                    transitionSpec = {
                        (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 20 })
                            .togetherWith(fadeOut(tween(100)))
                    },
                    label = "ExtensionTabTransition",
                    modifier = Modifier.fillMaxSize(),
                ) { targetView ->
                    FocusLayerBoundary(
                        active = (targetView == activeViewKey),
                        restoreFocus = false,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        when (targetView) {
                            -1 -> UpdateHistoryTab(
                                viewModel = viewModel,
                                onBack = { showUpdateHistory = false },
                            )
                            0 -> ExtensionEcosystemWorkspace(
                                activeSection = cloudstreamSection,
                                onSelectSection = { next ->
                                    cloudstreamSection = next
                                    if (next != ExtensionEcosystemSection.REPOSITORIES && !inspectedRepoName.isNullOrBlank()) {
                                        viewModel.onEvent(ExtensionsUiEvent.OnInspectRepository(""))
                                    }
                                },
                                repositoriesCount = uiState.savedRepositories.size,
                                installedCount = uiState.installedPlugins.size,
                                catalogCount = uiState.plugins.size,
                            ) { section ->
                                when (section) {
                                    ExtensionEcosystemSection.REPOSITORIES -> RepositoriesTab(
                                        viewModel = viewModel,
                                        onBrowseSelectedRepos = { cloudstreamSection = ExtensionEcosystemSection.CATALOG },
                                    )
                                    ExtensionEcosystemSection.INSTALLED -> InstalledTab(
                                        viewModel = viewModel,
                                        syncGeneration = syncGen,
                                        onNavigateToBrowse = { cloudstreamSection = ExtensionEcosystemSection.CATALOG },
                                    )
                                    ExtensionEcosystemSection.CATALOG -> BrowseTab(
                                        viewModel = viewModel,
                                        syncGeneration = syncGen,
                                        onNavigateToRepos = { cloudstreamSection = ExtensionEcosystemSection.REPOSITORIES },
                                    )
                                }
                            }
                            1 -> SettingsAddons(
                                viewModel = viewModel,
                                onNavigate = onNavigate,
                                isInsideSettings = isInsideSettings,
                            )
                            2 -> MihonExtensionsTab(
                                viewModel = activeMihonViewModel,
                                onNavigate = onNavigate,
                            )
                        }
                    }
                }
            }
        }
        }
    }

        // ── Global Security & Permission Dialogs (Available on all tabs) ─────
        uiState.pluginRequiringBypass?.let { (bypassRepo, bypassPlugin, reason) ->
            val isDialogInstalling = uiState.isDialogInstalling
            val cleanReason = reason
                .removePrefix("Plugin Security Notice: ")
                .removePrefix("Plugin Security: ")
                .trim()

            com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog(
                show = true,
                onDismissRequest = { if (!isDialogInstalling) viewModel.onEvent(ExtensionsUiEvent.OnClearBypass) },
                title = { Text("Trust & Install Extension?") },
                text = {
                    if (isDialogInstalling) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(16.dp))
                            Text("Installing, please wait...")
                        }
                    } else {
                        val devInfo = bypassPlugin.authorName?.let { " by $it" } ?: ""
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "You are installing '${bypassPlugin.name}'$devInfo from repository '$bypassRepo'.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )

                            if (cleanReason.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                                ) {
                                    Text(
                                        text = cleanReason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }

                            Text(
                                text = "Only install extensions from sources you trust. Untrusted plugins may read app data.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                confirmButton = {
                    if (!isDialogInstalling) {
                        DesktopButton(
                            onClick = {
                                viewModel.onEvent(
                                    ExtensionsUiEvent.OnBypassSecurityAndInstall(bypassRepo, bypassPlugin),
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        ) {
                            Text("Trust & Install")
                        }
                    }
                },
                dismissButton = {
                    if (!isDialogInstalling) {
                        DesktopOutlinedButton(onClick = { viewModel.onEvent(ExtensionsUiEvent.OnClearBypass) }) {
                            Text("Cancel")
                        }
                    }
                },
            )
        }

        if (uiState.pluginsRequiringBatchBypass.isNotEmpty()) {
            val batch = uiState.pluginsRequiringBatchBypass
            val isDialogInstalling = uiState.isDialogInstalling
            val listState = androidx.compose.foundation.lazy.rememberLazyListState()

            com.lagradost.cloudstream3.desktop.ui.components.CloudstreamCustomDialog(
                show = true,
                onDismissRequest = { if (!isDialogInstalling) viewModel.onEvent(ExtensionsUiEvent.OnClearBatchBypass) },
                modifier = Modifier.fillMaxWidth(0.85f).fillMaxHeight(0.85f),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Trust & Install ${batch.size} Flagged Extension${if (batch.size == 1) "" else "s"}?",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "These extensions triggered security warnings during batch install. Only trust extensions from repositories you trust.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        androidx.compose.foundation.lazy.LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(
                                count = batch.size,
                                key = { idx -> "${batch[idx].first}:${batch[idx].second.internalName}" },
                            ) { idx ->
                                val (bRepo, bPlugin, bReason) = batch[idx]
                                val cleanReason = bReason
                                    .removePrefix("Plugin Security Notice: ")
                                    .removePrefix("Plugin Security: ")
                                    .trim()
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = "${bPlugin.name}  •  $bRepo",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        if (cleanReason.isNotBlank()) {
                                            Text(
                                                text = cleanReason,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar(
                            listState = listState,
                            modifier = Modifier.align(Alignment.CenterEnd),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (isDialogInstalling) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Installing trusted extensions...", style = MaterialTheme.typography.bodyMedium)
                        } else {
                            DesktopOutlinedButton(
                                onClick = { viewModel.onEvent(ExtensionsUiEvent.OnClearBatchBypass) },
                                modifier = Modifier.height(40.dp),
                            ) {
                                Text("Skip All")
                            }
                            Spacer(Modifier.width(10.dp))
                            DesktopButton(
                                onClick = { viewModel.onEvent(ExtensionsUiEvent.OnBypassSecurityAndInstallAll) },
                                modifier = Modifier.height(40.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            ) {
                                Text("Trust & Install All (${batch.size})")
                            }
                        }
                    }
                }
            }
        }

        uiState.pluginRequiringPermission?.let { (reqRepo, reqPlugin, reqPermission) ->
            val isDialogInstalling = uiState.isDialogInstalling
            com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog(
                show = true,
                onDismissRequest = { if (!isDialogInstalling) viewModel.onEvent(ExtensionsUiEvent.OnClearPermissionRequest) },
                title = { Text("Permission Required") },
                text = {
                    if (isDialogInstalling) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(16.dp))
                            Text("Installing, please wait...")
                        }
                    } else {
                        Text("The plugin '${reqPlugin.name}' requires the following permission to function:\n\n• $reqPermission\n\nDo you want to grant this permission and install the plugin?")
                    }
                },
                confirmButton = {
                    if (!isDialogInstalling) {
                        DesktopTextButton(
                            onClick = {
                                viewModel.onEvent(
                                    ExtensionsUiEvent.OnGrantPermissionAndInstall(reqRepo, reqPlugin, reqPermission),
                                )
                            },
                        ) {
                            Text("Grant & Install", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                },
                dismissButton = {
                    if (!isDialogInstalling) {
                        DesktopTextButton(onClick = { viewModel.onEvent(ExtensionsUiEvent.OnClearPermissionRequest) }) {
                            Text("Cancel")
                        }
                    }
                },
            )
        }
    }
}
