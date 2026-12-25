package com.lagradost.cloudstream3.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import coil3.request.crossfade
import com.lagradost.cloudstream3.desktop.explore.ui.ExploreProviderDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopKeyboardFocusState
import com.lagradost.cloudstream3.desktop.ui.components.DesktopNavigationTransitions
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.components.desktopLazyColumnBoundaryScroll
import com.lagradost.cloudstream3.desktop.ui.components.rememberDesktopVerticalBringIntoViewSpec
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.home.*
import com.lagradost.cloudstream3.desktop.ui.screens.home.contract.HomeUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.history.rememberWatchHistoryNavigation
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.launch

@Composable
fun ComposeHomeScreen(
    onNavigate: (Config) -> Unit,
    viewModel: com.lagradost.cloudstream3.desktop.ui.screens.home.DesktopHomeViewModel,
) {
    val uiState by viewModel.uiState.collectAsState()
    val providers = uiState.providers
    val activeProviders = uiState.activeProviders
    val activeProviderApis = uiState.activeProviderApis
    val historyList = uiState.historyList
    val mergedPluginIcons = uiState.mergedPluginIcons
    val errorSnapshot = uiState.errorSnapshot

    val heroBackgroundBlurEnabled by AppearanceConfig.heroBackgroundBlurEnabled.collectAsState()
    val heroBackdropBlurRadius by AppearanceConfig.heroBackdropBlurRadius.collectAsState()
    val heroBackdropDarkening by AppearanceConfig.heroBackdropDarkening.collectAsState()
    val performanceModeEnabled by AppearanceConfig.performanceModeEnabled.collectAsState()
    val homeVerticalSpacingDp by AppearanceConfig.homeVerticalSpacingDp.collectAsState()
    val heroEnabled by AppearanceConfig.heroEnabled.collectAsState()
    val showContinueWatching by AppearanceConfig.showContinueWatching.collectAsState()

    DisposableEffect(viewModel) {
        val unregister = com.lagradost.cloudstream3.desktop.ui.GlobalRefreshHandler.register {
            viewModel.onEvent(HomeUiEvent.OnProviderRefresh)
        }
        onDispose { unregister() }
    }

    val hazeState = com.lagradost.cloudstream3.desktop.ui.LocalHazeState.current
    var currentHeroImageUrl by remember { mutableStateOf<String?>(null) }
    val enhancedHeroBackdropUrl = remember(currentHeroImageUrl) {
        com.lagradost.cloudstream3.desktop.utils.ImageUtils.enhanceBackdropUrl(currentHeroImageUrl)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (hazeState != null) Modifier.hazeSource(state = hazeState) else Modifier),
    ) {
        if (heroBackgroundBlurEnabled && !performanceModeEnabled) {
            Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
                androidx.compose.animation.Crossfade(
                    targetState = enhancedHeroBackdropUrl,
                    animationSpec = tween(900),
                    label = "home_global_backdrop_crossfade",
                    modifier = Modifier.fillMaxSize(),
                ) { targetBgUrl ->
                    if (targetBgUrl != null) {
                        val context = coil3.compose.LocalPlatformContext.current
                        val imageRequest = remember(context, targetBgUrl) {
                            coil3.request.ImageRequest.Builder(context)
                                .data(targetBgUrl)
                                .size(320, 180)
                                .build()
                        }
                        coil3.compose.AsyncImage(
                            model = imageRequest,
                            contentDescription = null,
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                            modifier = Modifier
                                .fillMaxSize()
                                .blur(
                                    heroBackdropBlurRadius.dp,
                                    edgeTreatment = androidx.compose.ui.draw.BlurredEdgeTreatment.Rectangle,
                                ),
                        )
                    }
                }
                if (enhancedHeroBackdropUrl != null) {
                    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = heroBackdropDarkening)))
                }
            }
        }

        // Main content area
        val allPages = remember(activeProviderApis, uiState.disabledCatalogs, uiState.orderedCatalogs, uiState.refreshEpoch) {
            activeProviderApis.flatMap { prov ->
                val disabledForProv = uiState.disabledCatalogs[prov.name] ?: emptySet()
                val orderedForProv = uiState.orderedCatalogs[prov.name] ?: emptyList()
                val enabledCatalogs = prov.mainPage.filter { it.name !in disabledForProv }
                val sortedCatalogs = if (orderedForProv.isNotEmpty()) {
                    val orderMap = orderedForProv.withIndex().associate { it.value to it.index }
                    enabledCatalogs.sortedBy { orderMap[it.name] ?: Int.MAX_VALUE }
                } else {
                    enabledCatalogs
                }
                sortedCatalogs.map { prov to it }
            }
        }

        LaunchedEffect(allPages) {
            allPages.take(3).forEach { (provider, pageData) ->
                viewModel.onEvent(HomeUiEvent.OnLoadCategory(provider, pageData))
            }
        }

        HomeManagementDialog(
            show = uiState.showHomeManagement,
            allProviders = providers,
            activeProviders = activeProviders,
            disabledCatalogs = uiState.disabledCatalogs,
            orderedCatalogs = uiState.orderedCatalogs,
            pluginIcons = mergedPluginIcons,
            onDismissRequest = { viewModel.onEvent(HomeUiEvent.OnShowHomeManagement(false)) },
            onSetSingleProvider = { name -> viewModel.onEvent(HomeUiEvent.OnSetSingleProvider(name)) },
            onToggleProviderActive = { name, isActive -> viewModel.onEvent(HomeUiEvent.OnToggleProviderActive(name, isActive)) },
            onMoveProvider = { from, to -> viewModel.onEvent(HomeUiEvent.OnMoveProvider(from, to)) },
            onToggleCatalog = { prov, cat, enabled -> viewModel.onEvent(HomeUiEvent.OnToggleCatalog(prov, cat, enabled)) },
            onMoveCatalog = { prov, from, to -> viewModel.onEvent(HomeUiEvent.OnMoveCatalog(prov, from, to)) },
            onResetCatalogOrder = { prov -> viewModel.onEvent(HomeUiEvent.OnResetCatalogOrder(prov)) },
        )

        uiState.orphanRecoveryHistory?.let { orphan ->
            val exploreItem = uiState.orphanExploreItem
            if (exploreItem != null) {
                ExploreProviderDialog(
                    item = exploreItem,
                    matches = uiState.matchedResults,
                    isSearching = uiState.isSearchingMatches,
                    onRefresh = { viewModel.onEvent(HomeUiEvent.OnStartReLink(orphan)) },
                    watchHistory = orphan,
                    onDismissRequest = { viewModel.onEvent(HomeUiEvent.OnDismissRecoveryModal) },
                    onSelectMatch = { match ->
                        viewModel.onEvent(HomeUiEvent.OnSelectReLinkMatch(orphan, match))
                    },
                    onOpenAddonMode = { item ->
                        viewModel.onEvent(HomeUiEvent.OnSelectReLinkAddon(orphan, item))
                    },
                )
            }
        }

        val reducedMotion = DesktopNavigationTransitions.rememberReducedMotion()
        val homeStage = when {
            allPages.isNotEmpty() -> HomeViewStage.CONTENT
            providers.isEmpty() -> HomeViewStage.EMPTY
            else -> HomeViewStage.LOADING
        }

        AnimatedContent(
            targetState = homeStage,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                DesktopNavigationTransitions.peerContentTransform(reducedMotion = reducedMotion)
            },
            label = "HomeViewStageTransition",
        ) { stage ->
            FocusLayerBoundary(
                active = (stage == homeStage),
                restoreFocus = false,
                modifier = Modifier.fillMaxSize(),
            ) {
                when (stage) {
                    HomeViewStage.CONTENT -> {
                        val listState = rememberLazyListState()
                        val coroutineScope = rememberCoroutineScope()

                        DisposableEffect(listState) {
                            val unregister = com.lagradost.cloudstream3.desktop.ui.GlobalScrollToTopHandler.register(
                                com.lagradost.cloudstream3.desktop.ui.NavScrollTarget.HOME,
                            ) {
                                coroutineScope.launch {
                                    if (listState.firstVisibleItemIndex > 5) {
                                        listState.scrollToItem(5)
                                    }
                                    listState.animateScrollToItem(0)
                                }
                            }
                            onDispose { unregister() }
                        }

                        val safeArea = com.lagradost.cloudstream3.desktop.ui.LocalSafeArea.current

                        // Extract individual safe padding components
                        val safeLeft = safeArea.calculateStartPadding(androidx.compose.ui.platform.LocalLayoutDirection.current)
                        val safeRight = safeArea.calculateEndPadding(androidx.compose.ui.platform.LocalLayoutDirection.current)
                        val safeTop = safeArea.calculateTopPadding()
                        val safeBottom = safeArea.calculateBottomPadding()

                        val primaryProvider = allPages.firstOrNull()?.first
                        val heroCandidates = remember(uiState.categories, allPages) {
                            allPages.mapNotNull { (prov, pageData) ->
                                uiState.categories["${prov.name}_${pageData.name}"]?.response?.items
                            }.flatten().flatMap { it.list }.distinctBy { it.url }.take(30)
                        }

                        val isAnyCategoryLoading = remember(uiState.categories, allPages) {
                            allPages.isNotEmpty() && allPages.any { (prov, pageData) ->
                                val cat = uiState.categories["${prov.name}_${pageData.name}"]
                                cat == null || cat.isLoading || (cat.response == null && cat.error == null)
                            }
                        }

                        val isHeroShowing = heroEnabled && (heroCandidates.isNotEmpty() || (isAnyCategoryLoading && heroCandidates.isEmpty()))

                        LaunchedEffect(isHeroShowing) {
                            if (!isHeroShowing) {
                                currentHeroImageUrl = null
                            }
                        }

                        @OptIn(ExperimentalFoundationApi::class)
                        val verticalBringIntoViewSpec = rememberDesktopVerticalBringIntoViewSpec(
                            topClearance = safeTop + 12.dp,
                            bottomClearance = safeBottom + 16.dp,
                        )

                        val isHeroInViewport by remember(listState) {
                            derivedStateOf { listState.firstVisibleItemIndex == 0 }
                        }
                        val heroFocusRequester = remember { FocusRequester() }
                        LaunchedEffect(isHeroShowing, heroCandidates.isNotEmpty()) {
                            if (isHeroShowing &&
                                heroCandidates.isNotEmpty() &&
                                !DesktopKeyboardFocusState.isKeyboardModeActive &&
                                listState.firstVisibleItemIndex == 0 &&
                                listState.firstVisibleItemScrollOffset == 0
                            ) {
                                runCatching { heroFocusRequester.requestFocus() }
                            }
                        }
                        Box(modifier = Modifier.fillMaxSize()) {
                            @OptIn(ExperimentalFoundationApi::class)
                            CompositionLocalProvider(LocalBringIntoViewSpec provides verticalBringIntoViewSpec) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .desktopDragScroll(listState, Orientation.Vertical)
                                    .desktopLazyColumnBoundaryScroll(
                                        listState = listState,
                                        topItemFocusRequester = if (isHeroShowing) heroFocusRequester else null,
                                    ),
                                verticalArrangement = Arrangement.spacedBy(homeVerticalSpacingDp.dp),
                                contentPadding = PaddingValues(
                                    top = if (isHeroShowing) 0.dp else safeTop + 8.dp,
                                    bottom = safeBottom + 32.dp,
                                ),
                            ) {
                                if (isHeroShowing) {
                                    item(key = "home_hero_banner_${uiState.refreshEpoch}") {
                                        Box(
                                            modifier = Modifier
                                                .focusRequester(heroFocusRequester)
                                                .focusGroup(),
                                        ) {
                                            AnimatedContent(
                                                targetState = heroCandidates.isNotEmpty(),
                                                transitionSpec = {
                                                    DesktopNavigationTransitions.peerContentTransform(reducedMotion = reducedMotion)
                                                },
                                                label = "HomeHeroContentTransition",
                                            ) { hasHeroCandidates ->
                                                if (hasHeroCandidates) {
                                                    HomeHeroCarousel(
                                                        items = heroCandidates,
                                                        provider = primaryProvider,
                                                        heroMetaMap = uiState.heroMetaMap,
                                                        allBookmarks = uiState.bookmarks,
                                                        isAutoSlidePaused = !isHeroInViewport,
                                                        backdropScrollAlpha = {
                                                            if (listState.firstVisibleItemIndex > 0) {
                                                                0f
                                                            } else {
                                                                val itemSize = listState.layoutInfo.visibleItemsInfo
                                                                    .firstOrNull { it.index == 0 }?.size ?: 0
                                                                if (itemSize <= 0) {
                                                                    1f
                                                                } else {
                                                                    val offset = listState.firstVisibleItemScrollOffset.toFloat()
                                                                    val fadeStart = itemSize * 0.25f
                                                                    val fadeEnd = itemSize * 0.94f
                                                                    (1f - ((offset - fadeStart) / (fadeEnd - fadeStart))).coerceIn(0f, 1f)
                                                                }
                                                            }
                                                        },
                                                        onPrefetchHeroItem = { prov, item ->
                                                            viewModel.onEvent(HomeUiEvent.OnPrefetchHeroItem(prov ?: primaryProvider, item))
                                                        },
                                                        onHeroBackgroundChanged = { url ->
                                                            currentHeroImageUrl = url
                                                        },
                                                        onItemClick = { item, backdrop, autoPlay ->
                                                            val provName = item.apiName.takeIf { it.isNotBlank() } ?: primaryProvider?.name ?: ""
                                                            onNavigate(
                                                                Config.Details(
                                                                    providerName = provName,
                                                                    url = item.url,
                                                                    preloadedName = item.name,
                                                                    preloadedPoster = item.posterUrl,
                                                                    preloadedBg = backdrop,
                                                                    autoPlay = autoPlay,
                                                                ),
                                                            )
                                                        },
                                                    )
                                                } else {
                                                    HomeHeroCarouselPlaceholder()
                                                }
                                            }
                                        }
                                    }
                                }

                                if (showContinueWatching && historyList.isNotEmpty()) {
                                    item(key = "home_continue_watching") {
                                        val historyNavigation = rememberWatchHistoryNavigation(onNavigate) { history ->
                                            viewModel.onEvent(HomeUiEvent.OnStartReLink(history))
                                        }
                                        HomeHistoryRow(
                                            historyList = historyList,
                                            providers = providers,
                                            onClearHistory = { viewModel.onEvent(HomeUiEvent.OnClearHistory) },
                                            onRemoveHistoryItem = { viewModel.onEvent(HomeUiEvent.OnRemoveHistoryItem(it)) },
                                            onViewAllClick = {
                                                onNavigate(Config.History)
                                            },
                                            navigation = historyNavigation,
                                        )
                                    }
                                }

                                items(allPages.size, key = { index -> "${allPages[index].first.name}_${allPages[index].first.mainUrl}_${allPages[index].second.name}_${uiState.refreshEpoch}_$index" }) { index ->
                                    val (currentProvider, pageData) = allPages[index]
                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        HomeCategorySection(
                                            pageData = pageData,
                                            provider = currentProvider,
                                            categoryState = uiState.categories["${currentProvider.name}_${pageData.name}"],
                                            onLoadCategory = {
                                                viewModel.onEvent(HomeUiEvent.OnLoadCategory(currentProvider, pageData))
                                            },
                                            outerPadding = 20.dp,
                                            onViewAll = { provider, title, items ->
                                                CategoryGridCache.put(provider.name, title, items)
                                                onNavigate(Config.CategoryGrid(provider.name, title))
                                            },
                                            onItemClick = { provider, item, backdrop, autoPlay ->
                                                onNavigate(Config.Details(provider.name, item.url, item.name, item.posterUrl, backdrop, autoPlay))
                                            },
                                        )
                                    }
                                }
                            }
                            }

                            DesktopVerticalScrollbar(
                                listState = listState,
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .fillMaxHeight()
                                    .padding(
                                        top = if (isHeroShowing) 6.dp else safeTop + 4.dp,
                                        bottom = safeBottom + 4.dp,
                                    ),
                            )
                        }
                    }

                    HomeViewStage.EMPTY -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = androidx.compose.material.icons.Icons.Default.Warning,
                                    contentDescription = "No providers",
                                    modifier = Modifier.size(64.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    com.lagradost.cloudstream3.desktop.utils.DesktopStrings.NO_PROVIDERS_FOUND,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    com.lagradost.cloudstream3.desktop.utils.DesktopStrings.PLEASE_INSTALL_PLUGINS,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(24.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    com.lagradost.cloudstream3.desktop.ui.components.DesktopButton(
                                        onClick = { onNavigate(Config.Extensions(initialTab = 0)) },
                                    ) {
                                        Text("Browse Plugins")
                                    }
                                    com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton(
                                        onClick = { onNavigate(Config.Extensions(initialTab = 3)) },
                                    ) {
                                        Text("Install Add-ons")
                                    }
                                }
                            }
                        }
                    }

                    HomeViewStage.LOADING -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                HomeHeroCarouselPlaceholder()
                                Spacer(modifier = Modifier.height(16.dp))
                                CategoryRowPlaceholder(title = null, showLargeHeader = false)
                                Spacer(modifier = Modifier.height(16.dp))
                                CategoryRowPlaceholder(title = null, showLargeHeader = false)
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class HomeViewStage {
    LOADING,
    EMPTY,
    CONTENT,
}
