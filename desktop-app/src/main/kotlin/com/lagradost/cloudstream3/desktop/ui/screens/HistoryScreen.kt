package com.lagradost.cloudstream3.desktop.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.desktop.data.history.findWatchHistoryProvider
import com.lagradost.cloudstream3.desktop.explore.ui.ExploreProviderDialog
import com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository
import com.lagradost.cloudstream3.desktop.ui.DesktopDimens
import com.lagradost.cloudstream3.desktop.ui.badges.CardMetadataConfig
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopNavigationTransitions
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTabHeader
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTabScaffold
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.SkeletonPosterGrid
import com.lagradost.cloudstream3.desktop.ui.components.WatchHistoryCard
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.history.HistoryViewModel
import com.lagradost.cloudstream3.desktop.ui.screens.history.contract.HistoryUiEffect
import com.lagradost.cloudstream3.desktop.ui.screens.history.contract.HistoryUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.history.rememberWatchHistoryNavigation
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig

@Composable
fun ComposeHistoryScreen(
    onNavigate: (Config) -> Unit,
    viewModel: HistoryViewModel,
) {
    val uiState by viewModel.uiState.collectAsState()
    val historyList = remember(uiState.historyList) {
        uiState.historyList.filter { it.apiName != "Torbox" && !it.parentId.startsWith("torbox_") }
    }

    var showClearConfirmDialog by remember { mutableStateOf(false) }
    val historyNavigation = rememberWatchHistoryNavigation(onNavigate) { history ->
        viewModel.onEvent(HistoryUiEvent.OnStartReLink(history))
    }

    LaunchedEffect(viewModel.effectFlow) {
        viewModel.effectFlow.collect { effect ->
            when (effect) {
                is HistoryUiEffect.ShowToast -> {
                    AppToastManager.showInfo(effect.message)
                }
            }
        }
    }

    DesktopTabScaffold(
        header = {
            DesktopTabHeader(title = "Continue Watching") {
                if (!uiState.isLoading && historyList.isNotEmpty()) {
                    com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton(
                        onClick = { showClearConfirmDialog = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text("Clear All")
                    }
                }
            }
        },
        dialogs = {
            CloudstreamAlertDialog(
                show = showClearConfirmDialog,
                onDismissRequest = { showClearConfirmDialog = false },
                title = { Text("Clear Watch History?") },
                text = { Text("This will permanently remove all your watch history. You won't be able to resume anything.") },
                confirmButton = {
                    com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton(
                        onClick = {
                            showClearConfirmDialog = false
                            viewModel.onEvent(HistoryUiEvent.ClearAll)
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Clear All") }
                },
                dismissButton = {
                    com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton(onClick = { showClearConfirmDialog = false }) { Text("Cancel") }
                },
            )

            uiState.orphanRecoveryHistory?.let { orphan ->
                val exploreItem = uiState.orphanExploreItem
                if (exploreItem != null) {
                    ExploreProviderDialog(
                        item = exploreItem,
                        matches = uiState.matchedResults,
                        isSearching = uiState.isSearchingMatches,
                        onRefresh = { viewModel.onEvent(HistoryUiEvent.OnStartReLink(orphan)) },
                        watchHistory = orphan,
                        onDismissRequest = {
                            viewModel.onEvent(HistoryUiEvent.OnDismissRecoveryModal)
                        },
                        onSelectMatch = { match ->
                            viewModel.onEvent(HistoryUiEvent.OnSelectReLinkMatch(orphan, match))
                        },
                        onOpenAddonMode = { item ->
                            viewModel.onEvent(HistoryUiEvent.OnSelectReLinkAddon(orphan, item))
                        },
                        onNavigateToExtensions = { tab ->
                            viewModel.onEvent(HistoryUiEvent.OnDismissRecoveryModal)
                            onNavigate(Config.Extensions(initialTab = tab))
                        },
                    )
                }
            }
        },
    ) {
        val reducedMotion = DesktopNavigationTransitions.rememberReducedMotion()
        val historyStage = when {
            uiState.isLoading -> HistoryStage.LOADING
            historyList.isEmpty() -> HistoryStage.EMPTY
            else -> HistoryStage.GRID
        }
        AnimatedContent(
            targetState = historyStage,
            transitionSpec = {
                DesktopNavigationTransitions.peerContentTransform(reducedMotion = reducedMotion)
            },
            label = "HistoryStageTransition",
            modifier = Modifier.fillMaxSize(),
        ) { stage ->
            FocusLayerBoundary(
                active = (stage == historyStage),
                restoreFocus = false,
                modifier = Modifier.fillMaxSize(),
            ) {
                when (stage) {
                    HistoryStage.LOADING -> {
                        SkeletonPosterGrid(
                            itemCount = 9,
                            minItemSize = 340.dp,
                            aspectRatio = 16f / 9f,
                            horizontalSpacing = 16.dp,
                            verticalSpacing = 16.dp,
                            contentPadding = PaddingValues(end = 14.dp, top = 4.dp, bottom = DesktopDimens.WatermarkBottomInset),
                            showTitleLines = false,
                        )
                    }
                    HistoryStage.EMPTY -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = "Your watch history is empty",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(bottom = 16.dp),
                            )
                            com.lagradost.cloudstream3.desktop.ui.components.DesktopButton(onClick = { onNavigate(Config.Home) }) {
                                Text("Browse Home")
                            }
                        }
                    }
                    HistoryStage.GRID -> {
                        val providerBadgeDisplayMode by AppearanceConfig.providerBadgeDisplayMode.collectAsState()
                        val autoCleanTitles by CardMetadataConfig.autoCleanTitles.collectAsState()
                        val isCleanMode by AppearanceConfig.cleanModeEnabled.collectAsState()

                        val providers by ActiveProviderRepository.allRealProviders.collectAsState()
                        val providerMap = remember(historyList, providers) {
                            val mounted = APIHolder.allProviders.toList()
                            historyList.associate { item ->
                                item.parentId to findWatchHistoryProvider(item, mounted)
                            }
                        }

                        // Grid of 16:9 History cards
                        val gridState = rememberLazyGridState()
                        Box(modifier = Modifier.fillMaxSize()) {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = 340.dp),
                                state = gridState,
                                contentPadding = PaddingValues(end = 14.dp, top = 4.dp, bottom = DesktopDimens.WatermarkBottomInset),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .desktopDragScroll(gridState, Orientation.Vertical),
                            ) {
                                items(historyList, key = { it.parentId }) { history ->
                                    val provider = providerMap[history.parentId]
                                    val onOpen = { historyNavigation.open(history, autoPlay = false) }
                                    WatchHistoryCard(
                                        history = history,
                                        provider = provider,
                                        modifier = Modifier
                                            .animateItem()
                                            .fillMaxWidth()
                                            .aspectRatio(16f / 9f),
                                        providerBadgeDisplayMode = providerBadgeDisplayMode,
                                        autoCleanTitles = autoCleanTitles,
                                        isCleanMode = isCleanMode,
                                        isLoading = historyNavigation.isLoading(history),
                                        onRemove = {
                                            viewModel.onEvent(HistoryUiEvent.RemoveItem(history.parentId))
                                        },
                                        onReLink = onOpen.takeIf { provider == null && historyNavigation.isMissing(history) },
                                        onClick = onOpen,
                                        onPlayClick = { historyNavigation.open(history, autoPlay = true) },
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
        }
    }
}

private enum class HistoryStage {
    LOADING,
    EMPTY,
    GRID,
}
