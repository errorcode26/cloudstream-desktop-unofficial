package com.lagradost.cloudstream3.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamCustomDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBackButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.DesktopThemeColors.*
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.WindowControlsPill
import com.lagradost.cloudstream3.desktop.ui.components.desktopLazyColumnBoundaryScroll
import com.lagradost.cloudstream3.desktop.ui.components.handleEscapeKey
import com.lagradost.cloudstream3.desktop.ui.components.rememberDesktopVerticalBringIntoViewSpec
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.details.*
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEffect
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiEvent
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.utils.ImageUtils
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ComposeDetailsScreen(
    onNavigate: (Config) -> Unit,
    onBack: () -> Unit,
    viewModel: DetailsViewModel,
    autoPlay: Boolean = false,
) {
    val provider = viewModel.provider
    LaunchedEffect(viewModel) {
        viewModel.onEvent(DetailsUiEvent.OnLoad)
    }

    DisposableEffect(viewModel) {
        val unregister = com.lagradost.cloudstream3.desktop.ui.GlobalRefreshHandler.register {
            viewModel.onEvent(DetailsUiEvent.OnRefresh)
        }
        onDispose { unregister() }
    }

    val uiState by viewModel.uiState.collectAsState()
    val fetchFailed = uiState.fetchFailed
    val showHistory = uiState.watchHistory

    val response = uiState.response
    val fakeData = uiState.fakeData
    val isLoading = uiState.isLoading
    val error = uiState.error
    val isPanelOpen = uiState.isPanelOpen
    val activeLinkData = uiState.activeLinkData
    val screenshots = uiState.screenshots
    val heroBackgroundBlurEnabled by AppearanceConfig.heroBackgroundBlurEnabled.collectAsState()
    val heroBackdropBlurRadius by AppearanceConfig.heroBackdropBlurRadius.collectAsState()
    val heroBackdropDarkening by AppearanceConfig.heroBackdropDarkening.collectAsState()
    val performanceModeEnabled by AppearanceConfig.performanceModeEnabled.collectAsState()

    val playVideo = com.lagradost.cloudstream3.desktop.ui.LocalVideoPlayer.current

    val handlePlay: (com.lagradost.cloudstream3.Episode) -> Unit = remember(viewModel) {
        { ep -> viewModel.onEvent(DetailsUiEvent.OnPlayEpisode(ep)) }
    }

    val handleDownload: (com.lagradost.cloudstream3.Episode) -> Unit = remember(viewModel) {
        { ep -> viewModel.onEvent(DetailsUiEvent.OnDownloadEpisode(ep)) }
    }

    val handleToggleWatched: (com.lagradost.cloudstream3.Episode, Boolean) -> Unit = remember(viewModel) {
        { ep, isWatched -> viewModel.onEvent(DetailsUiEvent.OnToggleEpisodeWatched(ep, isWatched)) }
    }

    val handleToggleSeasonWatched: (List<com.lagradost.cloudstream3.Episode>, Boolean) -> Unit = remember(viewModel) {
        { episodes, isWatched -> viewModel.onEvent(DetailsUiEvent.OnToggleSeasonWatched(episodes, isWatched)) }
    }
    val handleRemoveEpisodeWatched: (com.lagradost.cloudstream3.Episode) -> Unit = remember(viewModel) {
        { ep -> viewModel.onEvent(DetailsUiEvent.OnRemoveEpisodeWatched(ep)) }
    }
    val handleToggleEpisodesStackedView: (Boolean) -> Unit = remember(viewModel) {
        { isStacked -> viewModel.onEvent(DetailsUiEvent.OnToggleEpisodesStackedView(isStacked)) }
    }
    val handleSetEpisodeViewMode: (Int) -> Unit = remember(viewModel) {
        { viewMode -> viewModel.onEvent(DetailsUiEvent.OnSetEpisodeViewMode(viewMode)) }
    }

    LaunchedEffect(viewModel.effectFlow) {
        viewModel.effectFlow.collect { effect ->
            when (effect) {
                is DetailsUiEffect.NavigateToPlayer -> playVideo(effect.launchData)
                is DetailsUiEffect.OpenLinks -> onNavigate(effect.config)
                is DetailsUiEffect.ShowErrorDialog -> viewModel.onEvent(DetailsUiEvent.OnShowPlaybackError(effect.message))
                is DetailsUiEffect.ShowToast -> com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showInfo(effect.message)
            }
        }
    }

    com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog(
        show = uiState.playbackError != null,
        onDismissRequest = { viewModel.onEvent(DetailsUiEvent.OnDismissPlaybackError) },
        title = { Text("Playback Failed") },
        text = { Text(uiState.playbackError ?: "Unknown error") },
        confirmButton = {
            com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton(onClick = { viewModel.onEvent(DetailsUiEvent.OnDismissPlaybackError) }) {
                Text("OK")
            }
        },
    )

    Surface(modifier = Modifier.fillMaxSize()) {
        LaunchedEffect(response, uiState.hasAutoPlayed) {
            if (!uiState.hasAutoPlayed && response != null) {
                if (autoPlay) {
                    viewModel.onEvent(DetailsUiEvent.OnRequestAutoPlay)
                } else {
                    // Mark as handled so it never triggers if the state recombines
                    viewModel.onEvent(DetailsUiEvent.OnMarkAutoPlayHandled)
                }
            }
        }
        val screensaverEnabled by AppearanceConfig.screensaverEnabled.collectAsState()
        val screenshot = rememberDetailsScreenshot(viewModel, screensaverEnabled, screenshots.orEmpty())
        val scrollState = key(viewModel) { rememberLazyListState() }

        val hazeState = remember { HazeState() }
        val isAmoled = LocalDesktopTheme.current.isAmoled
        val topActionsRequester = remember { FocusRequester() }
        val detailsContentRequester = remember { FocusRequester() }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .handleEscapeKey {
                    when {
                        uiState.trackers.isDrawerOpen -> viewModel.onEvent(DetailsUiEvent.OnDismissTrackerDrawer)
                        isPanelOpen -> viewModel.onEvent(DetailsUiEvent.OnCloseLinksPanel)
                        else -> onBack()
                    }
                },
        ) {
            val rootMaxWidth = maxWidth
            val currentStage = remember(isLoading, response, fetchFailed) {
                when {
                    fetchFailed && response == null -> com.lagradost.cloudstream3.desktop.ui.components.ScreenStage.ERROR
                    response != null -> com.lagradost.cloudstream3.desktop.ui.components.ScreenStage.CONTENT
                    isLoading -> com.lagradost.cloudstream3.desktop.ui.components.ScreenStage.LOADING
                    else -> com.lagradost.cloudstream3.desktop.ui.components.ScreenStage.ERROR
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(state = hazeState),
            ) {
                val providerPoster = provider.fixUrlNull(response?.posterUrl)
                val preloadedPoster = provider.fixUrlNull(viewModel.preloadedPoster)
                val enhancedProviderPoster = providerPoster?.let { ImageUtils.enhanceBackdropUrl(it) ?: it }
                val enhancedPreloadedPoster = preloadedPoster?.let { ImageUtils.enhanceBackdropUrl(it) ?: it }
                val backdrop = if (currentStage != com.lagradost.cloudstream3.desktop.ui.components.ScreenStage.ERROR) {
                    rememberDetailsArtwork(
                        owner = viewModel,
                        candidates = listOfNotNull(
                            provider.fixUrlNull(uiState.enrichedBackdropUrl),
                            provider.fixUrlNull(response?.backgroundPosterUrl),
                            providerPoster,
                            provider.fixUrlNull(viewModel.preloadedBg),
                            preloadedPoster,
                        )
                            .mapNotNull { url ->
                                ImageUtils.enhanceBackdropUrl(url)?.let { enhanced ->
                                    val isPosterCandidate = url == providerPoster ||
                                        url == preloadedPoster ||
                                        enhanced == enhancedProviderPoster ||
                                        enhanced == enhancedPreloadedPoster
                                    ArtworkCandidate(enhanced, isPoster = isPosterCandidate)
                                }
                            }
                            .distinctBy { it.url },
                        width = 1600,
                        height = 900,
                    )
                } else null
                val screenshotArtwork = if (currentStage != com.lagradost.cloudstream3.desktop.ui.components.ScreenStage.ERROR && screenshot != null) {
                    rememberDetailsArtwork(
                        owner = viewModel,
                        candidates = listOfNotNull(ImageUtils.enhanceBackdropUrl(screenshot)?.let { ArtworkCandidate(it) }),
                        width = 1600,
                        height = 900,
                    )
                } else null
                val activeBackdrop = screenshotArtwork ?: backdrop
                val hasGenuineBackdrop = com.lagradost.cloudstream3.desktop.ui.screens.details.isGenuineLandscapeBackdrop(activeBackdrop)
                if (currentStage != com.lagradost.cloudstream3.desktop.ui.components.ScreenStage.ERROR) {
                    DetailsBackdrop(
                        artwork = activeBackdrop?.let { art ->
                            if (!art.candidate.isPoster && art.image.width > 0 && art.image.height > 0 && art.image.width <= art.image.height) {
                                art.copy(candidate = art.candidate.copy(isPoster = true))
                            } else {
                                art
                            }
                        },
                        scrollState = scrollState,
                        showAmbient = heroBackgroundBlurEnabled && !performanceModeEnabled,
                        ambientBlur = heroBackdropBlurRadius.dp,
                        ambientDarkening = heroBackdropDarkening,
                    )
                }
                val logo = rememberDetailsArtwork(
                    owner = viewModel,
                    candidates = listOfNotNull(uiState.enrichedLogoUrl, response?.logoUrl)
                        .mapNotNull { provider.fixUrlNull(it)?.takeIf(String::isNotBlank) }
                        .flatMap { ImageUtils.logoCandidatesFor(it) }
                        .distinct()
                        .map { ArtworkCandidate(it) },
                    width = 1600,
                    height = 800,
                    logo = true,
                )
                val enableDownloadButtons = com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(com.lagradost.common.storage.DesktopDataStore.PREF_ENABLE_DOWNLOAD_BUTTONS) ?: true

                com.lagradost.cloudstream3.desktop.ui.components.ScreenStateCrossfade(
                    stage = currentStage,
                    modifier = Modifier.fillMaxSize(),
                    loadingContent = {
                        com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsLoadingView(
                            onBack = onBack,
                            preloadedName = viewModel.preloadedName,
                            providerName = provider.name,
                        )
                    },
                    content = {
                        val activeData = response ?: fakeData
                        if (activeData != null) {
                            val handleBack = {
                                if (uiState.trackers.isDrawerOpen) {
                                    viewModel.onEvent(DetailsUiEvent.OnDismissTrackerDrawer)
                                } else if (isPanelOpen) {
                                    viewModel.onEvent(DetailsUiEvent.OnCloseLinksPanel)
                                } else {
                                    onBack()
                                }
                            }
                            DetailsContent(
                                onNavigate = onNavigate,
                                onBack = handleBack,
                                provider = provider,
                                data = activeData,
                                screenshots = screenshots,
                                isLoading = false,
                                onPlay = handlePlay,
                                onDownload = handleDownload,
                                enableDownloadButtons = enableDownloadButtons,
                                onToggleWatched = handleToggleWatched,
                                onToggleSeasonWatched = handleToggleSeasonWatched,
                                onRemoveEpisodeWatched = handleRemoveEpisodeWatched,
                                onToggleEpisodesStackedView = handleToggleEpisodesStackedView,
                                onSetEpisodeViewMode = handleSetEpisodeViewMode,
                                uiState = uiState,
                                showHistory = showHistory,
                                scrollState = scrollState,
                                logo = logo,
                                hasGenuineBackdrop = hasGenuineBackdrop,
                                preloadedPoster = preloadedPoster,
                                onEvent = viewModel::onEvent,
                                topActionsRequester = topActionsRequester,
                                detailsContentRequester = detailsContentRequester,
                            )
                        }
                    },
                    errorContent = {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = LocalDesktopTheme.current.SurfaceElevated,
                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                                shadowElevation = 0.dp,
                                modifier = Modifier
                                    .padding(24.dp)
                                    .widthIn(max = 560.dp)
                                    .fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Warning,
                                        contentDescription = "Error",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(48.dp),
                                    )
                                    Spacer(modifier = Modifier.height(16.dp))
                                    Text(
                                        text = "Failed to load details from ${provider.name}",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    )
                                    if (!error.isNullOrBlank()) {
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
                                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.2f)),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(
                                                text = error,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.error,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(24.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton(
                                            onClick = { viewModel.onEvent(DetailsUiEvent.OnRefresh) },
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Retry")
                                        }
                                        com.lagradost.cloudstream3.desktop.ui.components.DesktopButton(
                                            onClick = onBack,
                                        ) {
                                            Text("Go Back")
                                        }
                                    }
                                }
                            }
                        }
                    },
                )
            }

            // Hoisted Tracker Drawer Layer (renders outside hazeSource so backdrop/content blur cleanly)
            val drawerData = response ?: fakeData
            if (drawerData != null) {
                val drawerLatestHistory = remember(showHistory) {
                    showHistory.values.maxByOrNull { it.updateTime }
                }
                val drawerIsMovieLike = remember(drawerData) { resolveIsMovieLike(drawerData) }
                val drawerAvailableSeasons = remember(drawerData) { resolveAvailableSeasons(drawerData) }
                val drawerCurrentSeason = remember(drawerAvailableSeasons, uiState.selectedSeason, drawerLatestHistory) {
                    resolveCurrentSeason(drawerAvailableSeasons, uiState.selectedSeason, drawerLatestHistory)
                }
                val drawerSeasonEpisodes = remember(drawerData, drawerCurrentSeason, drawerAvailableSeasons) {
                    resolveCurrentSeasonEpisodes(drawerData, drawerCurrentSeason, drawerAvailableSeasons)
                }
                val drawerShowName = remember(drawerData.name, uiState.preloadedName) {
                    drawerData.name.takeIf { it.isNotBlank() } ?: uiState.preloadedName.orEmpty()
                }
                com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsTrackerDrawerHost(
                    isOpen = uiState.trackers.isDrawerOpen,
                    showName = drawerShowName,
                    trackersState = uiState.trackers,
                    currentSeasonEpisodes = drawerSeasonEpisodes,
                    isMovieLike = drawerIsMovieLike,
                    hazeState = hazeState,
                    onEvent = viewModel::onEvent,
                )
            }

            // Hoisted Floating Top Action Layer (Corner-anchored)
            if (currentStage != com.lagradost.cloudstream3.desktop.ui.components.ScreenStage.LOADING) {
                FocusLayerBoundary(
                    active = !uiState.trackers.isDrawerOpen &&
                        !isPanelOpen &&
                        uiState.activeTrailer == null &&
                        uiState.pendingExternalUrl == null,
                    restoreFocus = false,
                    focusRequester = topActionsRequester,
                    down = detailsContentRequester,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .zIndex(100f),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        DesktopBackButton(onClick = onBack)

                        WindowControlsPill(
                            isHome = false,
                            isCompact = rootMaxWidth < 600.dp,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun DetailsContent(
    onNavigate: (Config) -> Unit,
    onBack: () -> Unit,
    provider: MainAPI,
    data: LoadResponse,
    screenshots: List<String>?,
    isLoading: Boolean = false,
    onPlay: (com.lagradost.cloudstream3.Episode) -> Unit,
    onDownload: ((com.lagradost.cloudstream3.Episode) -> Unit)? = null,
    enableDownloadButtons: Boolean = false,
    onToggleWatched: (com.lagradost.cloudstream3.Episode, Boolean) -> Unit,
    onToggleSeasonWatched: (List<com.lagradost.cloudstream3.Episode>, Boolean) -> Unit,
    onRemoveEpisodeWatched: (com.lagradost.cloudstream3.Episode) -> Unit,
    onToggleEpisodesStackedView: (Boolean) -> Unit,
    onSetEpisodeViewMode: ((Int) -> Unit)? = null,
    uiState: com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiState? = null,
    showHistory: Map<String, com.lagradost.common.storage.WatchHistory> = emptyMap(),
    scrollState: androidx.compose.foundation.lazy.LazyListState,
    logo: DetailsArtwork?,
    hasGenuineBackdrop: Boolean = true,
    preloadedPoster: String? = null,
    onEvent: (DetailsUiEvent) -> Unit = {},
    topActionsRequester: FocusRequester = remember { FocusRequester() },
    detailsContentRequester: FocusRequester = remember { FocusRequester() },
) {
    val coroutineScope = rememberCoroutineScope()

    val latestHistory = remember(data.url, uiState?.watchHistory) {
        uiState?.watchHistory?.values?.maxByOrNull { it.updateTime }
    }

    var trailersExpanded by remember { mutableStateOf(true) }
    var lightboxIndex by remember { mutableStateOf<Int?>(null) }

    val isMovieLike = remember(data) { resolveIsMovieLike(data) }

    val availableSeasons = remember(data) { resolveAvailableSeasons(data) }
    val currentSeason = resolveCurrentSeason(availableSeasons, uiState?.selectedSeason, latestHistory)

    val detailsSectionOrder by AppearanceConfig.detailsSectionOrder.collectAsState()
    val detailsDisabledSections by AppearanceConfig.detailsDisabledSections.collectAsState()

        val isTrackerDrawerOpen = uiState?.trackers?.isDrawerOpen == true
        val currentSeasonEps = remember(data, currentSeason, availableSeasons) {
            resolveCurrentSeasonEpisodes(data, currentSeason, availableSeasons)
        }

        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
        ) {
        val viewportHeight = maxHeight
        val viewportWidth = maxWidth
        val isWindowCompact = viewportWidth < 600.dp
        val isLinksPanelOpen = uiState?.isPanelOpen == true
        val mainLayerActive = !isTrackerDrawerOpen &&
            !isLinksPanelOpen &&
            lightboxIndex == null &&
            uiState?.activeTrailer == null &&
            uiState?.pendingExternalUrl == null
        val backdropDimModifier = if (isLinksPanelOpen) {
            Modifier.blur(45.dp).graphicsLayer { alpha = 0.20f }
        } else {
            Modifier
        }

        val playFocusRequester = remember { FocusRequester() }

        FocusLayerBoundary(
            active = mainLayerActive,
            restoreFocus = true,
            focusRequester = detailsContentRequester,
            initialFocusRequester = playFocusRequester,
            requestFocusWhenActive = mainLayerActive,
            up = topActionsRequester,
            modifier = Modifier.fillMaxSize(),
        ) {
        val remoteIcons by com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.remotePluginIcons.collectAsState()

        val heroAction: @Composable (Modifier) -> Unit = { modifier ->
            com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsPlayButton(
                modifier = modifier,
                buttonModifier = Modifier.focusRequester(playFocusRequester),
                data = data,
                provider = provider,
                latestHistory = latestHistory,
                onPlay = onPlay,
            )
        }

        val downloadAction: (@Composable (Modifier) -> Unit)? = if (enableDownloadButtons && onDownload != null && isMovieLike) {
            { modifier ->
                com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsDownloadButton(
                    modifier = modifier,
                    data = data,
                    provider = provider,
                    latestHistory = latestHistory,
                    onDownload = onDownload,
                )
            }
        } else {
            null
        }

        @OptIn(ExperimentalFoundationApi::class)
        val verticalBringIntoViewSpec = rememberDesktopVerticalBringIntoViewSpec(
            topClearance = 64.dp,
            bottomClearance = 24.dp,
        )

        @OptIn(ExperimentalFoundationApi::class)
        CompositionLocalProvider(LocalBringIntoViewSpec provides verticalBringIntoViewSpec) {
        LazyColumn(
            state = scrollState,
            modifier = Modifier
                .fillMaxSize()
                .desktopLazyColumnBoundaryScroll(
                    listState = scrollState,
                    topItemFocusRequester = playFocusRequester,
                )
                .then(if (isLinksPanelOpen) Modifier.blur(45.dp).graphicsLayer { alpha = 0.20f } else Modifier),
            contentPadding = PaddingValues(
                bottom = 32.dp,
            ),
        ) {
            item(key = "HeroAndTabs") {
                val heroMinHeight = if (isWindowCompact) {
                    null
                } else if (isMovieLike) {
                    minOf(740.dp, maxOf(500.dp, viewportHeight * 0.68f))
                } else {
                    minOf(720.dp, maxOf(480.dp, viewportHeight * 0.65f))
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .run {
                            if (heroMinHeight != null) this.heightIn(min = heroMinHeight) else this
                        }
                        .then(backdropDimModifier),
                    contentAlignment = if (isWindowCompact) Alignment.TopStart else Alignment.BottomStart,
                ) {
                    DetailsMetadata(
                        provider = provider,
                        data = data,
                        logo = logo,
                        heroAction = heroAction,
                        downloadAction = downloadAction,
                        isLoading = isLoading,
                        uiState = uiState,
                        screenshots = screenshots,
                        hasGenuineBackdrop = hasGenuineBackdrop,
                        preloadedPoster = preloadedPoster,
                        onPhotosClick = {
                            coroutineScope.launch { scrollState.animateScrollToItem(1) }
                        },
                        onCastClick = {
                            coroutineScope.launch { scrollState.animateScrollToItem(2) }
                        },
                        onActorClick = { actor ->
                            val searchName = actor.voiceActor?.name?.takeIf { it.isNotBlank() } ?: actor.actor.name
                            onNavigate(Config.Person(name = searchName, image = actor.actor.image, tmdbId = null))
                        },
                        onTrailerClick = { url ->
                            val trailer = uiState?.enrichedTrailers?.find { it.url == url }
                                ?: com.lagradost.cloudstream3.desktop.ui.screens.details.contract.TrailerData(id = url, name = "${data.name} Official Trailer", url = url)
                            onEvent(DetailsUiEvent.OnSelectTrailer(trailer))
                        },
                        onEvent = onEvent,
                    )
                }
            }

            detailsSectionOrder.filter { it !in detailsDisabledSections }.forEach { sectionKey ->
                when (sectionKey) {
                    com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsSectionKey.EPISODES -> {
                        if (!isMovieLike) {
                            item(key = "Episodes") {
                                BoxWithConstraints(modifier = Modifier.animateItem().fillMaxWidth()) {
                                    val hPadding = if (maxWidth < 1100.dp) 24.dp else 64.dp
                                    Box(modifier = Modifier.fillMaxWidth().padding(top = 40.dp)) {
                                        com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsEpisodeSection(
                                            provider = provider,
                                            data = data,
                                            showHistory = showHistory,
                                            latestHistory = latestHistory,
                                            isMovieLike = isMovieLike,
                                            isLoading = isLoading,
                                            uiState = uiState,
                                            enableDownloadButtons = enableDownloadButtons,
                                            onPlay = onPlay,
                                            onDownload = onDownload,
                                            onToggleWatched = onToggleWatched,
                                            onToggleSeasonWatched = onToggleSeasonWatched,
                                            onRemoveEpisodeWatched = onRemoveEpisodeWatched,
                                            onSetEpisodeUserRating = { ep, rating100 ->
                                                onEvent(DetailsUiEvent.OnSetEpisodeUserRating(ep, rating100))
                                            },
                                            onToggleEpisodesStackedView = onToggleEpisodesStackedView,
                                            onSetEpisodeViewMode = onSetEpisodeViewMode ?: {},
                                            onSyncEpisodeToTracker = { providerId, ep ->
                                                onEvent(DetailsUiEvent.OnSyncEpisodeToTracker(providerId, ep))
                                            },
                                            onOpenTrackerDrawer = { providerId ->
                                                onEvent(DetailsUiEvent.OnOpenTrackerDrawer(providerId))
                                            },
                                            selectedSeason = currentSeason,
                                            onSeasonChange = { onEvent(DetailsUiEvent.OnSelectSeason(it)) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsSectionKey.CAST -> {
                        item(key = "Cast") {
                            BoxWithConstraints(modifier = Modifier.animateItem().fillMaxWidth()) {
                                val hPadding = if (maxWidth < 1100.dp) 24.dp else 64.dp
                                Column(modifier = Modifier.fillMaxWidth().padding(top = 48.dp)) {
                                    com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsCastSection(
                                        data = data,
                                        provider = provider,
                                        uiState = uiState,
                                        onActorClick = { actor ->
                                            val searchName = actor.voiceActor?.name?.takeIf { it.isNotBlank() } ?: actor.actor.name
                                            onNavigate(Config.Person(name = searchName, image = actor.actor.image, tmdbId = null))
                                        },
                                        onNavigate = onNavigate,
                                        horizontalPadding = hPadding,
                                        selectedSeason = uiState?.selectedSeason ?: currentSeason,
                                        seasonCredits = uiState?.seasonCredits,
                                        onSeasonChange = { onEvent(DetailsUiEvent.OnSelectSeason(it)) },
                                        availableSeasons = availableSeasons,
                                    )
                                }
                            }
                        }
                    }
                    com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsSectionKey.INFO -> {
                        if (com.lagradost.cloudstream3.desktop.ui.screens.details.hasDetailsStats(uiState, data)) {
                            item(key = "Info") {
                                BoxWithConstraints(modifier = Modifier.animateItem().fillMaxWidth()) {
                                    val hPadding = if (maxWidth < 1100.dp) 24.dp else 64.dp
                                    val isMovie = data.type == TvType.Movie || data.type == TvType.AnimeMovie
                                    val sectionTitle = if (isMovie) "Movie Details" else "Show Details"
                                    Column(modifier = Modifier.fillMaxWidth().padding(top = 48.dp)) {
                                        Text(
                                            sectionTitle,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = hPadding).padding(bottom = 16.dp),
                                        )
                                        com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsStatsSection(
                                            data = data,
                                            uiState = uiState,
                                            modifier = Modifier.padding(horizontal = hPadding),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsSectionKey.NETWORKS -> {
                        if (com.lagradost.cloudstream3.desktop.ui.screens.details.hasNetworks(uiState)) {
                            item(key = "Networks") {
                                BoxWithConstraints(modifier = Modifier.animateItem().fillMaxWidth()) {
                                    val hPadding = if (maxWidth < 1100.dp) 24.dp else 64.dp
                                    Box(modifier = Modifier.fillMaxWidth().padding(top = 48.dp)) {
                                        com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsNetworksSection(
                                            uiState = uiState,
                                            modifier = Modifier.padding(horizontal = hPadding),
                                            onCompanyClick = { comp ->
                                                onNavigate(
                                                    Config.Studio(
                                                        name = comp.name,
                                                        companyId = comp.id.takeIf { it > 0 },
                                                        logoUrl = comp.logoUrl,
                                                        originCountry = comp.originCountry,
                                                        isNetwork = true,
                                                    ),
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsSectionKey.STUDIOS -> {
                        if (com.lagradost.cloudstream3.desktop.ui.screens.details.hasStudios(uiState)) {
                            item(key = "Studios") {
                                BoxWithConstraints(modifier = Modifier.animateItem().fillMaxWidth()) {
                                    val hPadding = if (maxWidth < 1100.dp) 24.dp else 64.dp
                                    Box(modifier = Modifier.fillMaxWidth().padding(top = 48.dp)) {
                                        com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsStudiosSection(
                                            uiState = uiState,
                                            modifier = Modifier.padding(horizontal = hPadding),
                                            onCompanyClick = { comp ->
                                                onNavigate(
                                                    Config.Studio(
                                                        name = comp.name,
                                                        companyId = comp.id.takeIf { it > 0 },
                                                        logoUrl = comp.logoUrl,
                                                        originCountry = comp.originCountry,
                                                        isNetwork = comp.isNetwork,
                                                    ),
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsSectionKey.TRAILERS -> {
                        val enrichedTrailers = uiState?.enrichedTrailers ?: emptyList()
                        if (enrichedTrailers.isNotEmpty()) {
                            item(key = "Trailers") {
                                BoxWithConstraints(modifier = Modifier.animateItem().fillMaxWidth()) {
                                    val hPadding = if (maxWidth < 1100.dp) 24.dp else 64.dp
                                    Box(modifier = Modifier.fillMaxWidth().padding(top = 48.dp)) {
                                        com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsTrailersSection(
                                            trailers = enrichedTrailers,
                                            trailersExpanded = trailersExpanded,
                                            onToggleExpand = { trailersExpanded = !trailersExpanded },
                                            onTrailerClick = { url ->
                                                val trailer = enrichedTrailers.find { it.url == url }
                                                    ?: com.lagradost.cloudstream3.desktop.ui.screens.details.contract.TrailerData(id = url, name = "${data.name} Official Trailer", url = url)
                                                onEvent(DetailsUiEvent.OnSelectTrailer(trailer))
                                            },
                                            horizontalPadding = hPadding,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsSectionKey.SCREENSHOTS -> {
                        if (!screenshots.isNullOrEmpty()) {
                            item(key = "Screenshots") {
                                BoxWithConstraints(modifier = Modifier.animateItem().fillMaxWidth()) {
                                    val hPadding = if (maxWidth < 1100.dp) 24.dp else 64.dp
                                    Box(modifier = Modifier.fillMaxWidth().padding(top = 48.dp)) {
                                        com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsScreenshotsSection(
                                            screenshots = screenshots,
                                            onThumbnailClick = { lightboxIndex = it },
                                            horizontalPadding = hPadding,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsSectionKey.COLLECTION -> {
                        val collName = uiState?.enrichedCollectionName
                        val collBg = uiState?.enrichedCollectionBackdrop
                        val collItems = uiState?.enrichedCollectionItems ?: emptyList()
                        if (!collName.isNullOrBlank()) {
                            item(key = "Collection") {
                                BoxWithConstraints(modifier = Modifier.animateItem().fillMaxWidth()) {
                                    val hPadding = if (maxWidth < 1100.dp) 24.dp else 64.dp
                                    Box(modifier = Modifier.fillMaxWidth().padding(top = 48.dp).then(backdropDimModifier)) {
                                        com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsCollectionSection(
                                            collName = collName,
                                            collBg = collBg,
                                            collItems = collItems,
                                            provider = provider,
                                            onNavigate = onNavigate,
                                            horizontalPadding = hPadding,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsSectionKey.RECOMMENDATIONS -> {
                        val validRecs = data.recommendations?.filterIsInstance<com.lagradost.cloudstream3.SearchResponse>()
                            ?.filter { com.lagradost.cloudstream3.APIHolder.getApiFromNameNull(it.apiName) != null } ?: emptyList()
                        if (validRecs.isNotEmpty()) {
                            item(key = "Recommendations") {
                                BoxWithConstraints(modifier = Modifier.animateItem().fillMaxWidth()) {
                                    val hPadding = if (maxWidth < 1100.dp) 24.dp else 64.dp
                                    Box(modifier = Modifier.fillMaxWidth().padding(top = 48.dp).then(backdropDimModifier)) {
                                        com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsRecommendationsSection(
                                            validRecs = validRecs,
                                            onNavigate = onNavigate,
                                            horizontalPadding = hPadding,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsSectionKey.REVIEWS -> {
                        if (uiState?.enrichedReviews?.isNotEmpty() == true) {
                            item(key = "Reviews") {
                                BoxWithConstraints(modifier = Modifier.animateItem().fillMaxWidth()) {
                                    val hPadding = if (maxWidth < 1100.dp) 24.dp else 64.dp
                                    Box(modifier = Modifier.fillMaxWidth().padding(top = 48.dp).then(backdropDimModifier)) {
                                        com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsReviewsSection(
                                            reviews = uiState.enrichedReviews,
                                            horizontalPadding = hPadding,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item(key = "Spacer") {
                Spacer(modifier = Modifier.height(96.dp))
            }
        }
        }

        DesktopVerticalScrollbar(
            listState = scrollState,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .padding(vertical = 6.dp),
        )
        } // end FocusLayerBoundary(mainLayerActive)

        val lightboxScreenshots = screenshots
        var lastValidLightboxIndex by remember { mutableStateOf(0) }
        LaunchedEffect(lightboxIndex) {
            lightboxIndex?.let {
                lastValidLightboxIndex = it
            }
        }

        // Render via CloudstreamCustomDialog so the lightbox sits above floating top controls and window chrome.
        CloudstreamCustomDialog(
            show = lightboxIndex != null && !lightboxScreenshots.isNullOrEmpty(),
            onDismissRequest = { lightboxIndex = null },
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            shape = RectangleShape,
        ) {
            if (!lightboxScreenshots.isNullOrEmpty()) {
                val safeIndex = (lightboxIndex ?: lastValidLightboxIndex).coerceIn(0, lightboxScreenshots.lastIndex)
                ScreenshotLightbox(
                    screenshots = lightboxScreenshots,
                    initialIndex = safeIndex,
                    onDismiss = { lightboxIndex = null },
                )
            }
        }

        if (uiState?.pendingExternalUrl != null) {
            com.lagradost.cloudstream3.desktop.utils.ExternalLinkConfirmationDialog(
                url = uiState.pendingExternalUrl,
                onDismiss = { onEvent(DetailsUiEvent.OnSetPendingExternalUrl(null)) },
            )
        }

        com.lagradost.cloudstream3.desktop.ui.screens.details.dialogs.TrailerPlayerDialog(
            trailer = uiState?.activeTrailer,
            onDismissRequest = { onEvent(DetailsUiEvent.OnSelectTrailer(null)) },
        )
    }
}

private fun resolveIsMovieLike(data: LoadResponse): Boolean =
    data is com.lagradost.cloudstream3.MovieLoadResponse ||
        data is com.lagradost.cloudstream3.TorrentLoadResponse ||
        data is com.lagradost.cloudstream3.LiveStreamLoadResponse ||
        (data is com.lagradost.cloudstream3.TvSeriesLoadResponse && data.episodes.size == 1 && data.type == com.lagradost.cloudstream3.TvType.Movie) ||
        (data is com.lagradost.cloudstream3.AnimeLoadResponse && data.episodes.values.sumOf { it.size } == 1 && data.type == com.lagradost.cloudstream3.TvType.AnimeMovie)

private fun resolveAvailableSeasons(data: LoadResponse): List<Int> {
    val rawList = when (data) {
        is com.lagradost.cloudstream3.TvSeriesLoadResponse -> data.episodes.mapNotNull { it.season }.distinct()
        is com.lagradost.cloudstream3.AnimeLoadResponse -> data.episodes.values.flatten().mapNotNull { it.season }.distinct()
        else -> emptyList()
    }
    val list = rawList.filter { it > 0 }.sorted() + rawList.filter { it <= 0 }.sorted()
    return if (list.isEmpty() && (data is com.lagradost.cloudstream3.TvSeriesLoadResponse || data is com.lagradost.cloudstream3.AnimeLoadResponse)) {
        listOf(1)
    } else {
        list
    }
}

private fun resolveCurrentSeason(
    availableSeasons: List<Int>,
    selectedSeason: Int?,
    latestHistory: com.lagradost.common.storage.WatchHistory?,
): Int = (
    selectedSeason?.takeIf { it in availableSeasons }
        ?: latestHistory?.season?.takeIf { it in availableSeasons }
        ?: availableSeasons.firstOrNull { it > 0 }
        ?: availableSeasons.firstOrNull()
        ?: 1
    )

private fun resolveCurrentSeasonEpisodes(
    data: LoadResponse,
    currentSeason: Int,
    availableSeasons: List<Int>,
): List<com.lagradost.cloudstream3.Episode> {
    val raw = when (data) {
        is com.lagradost.cloudstream3.TvSeriesLoadResponse -> data.episodes
        is com.lagradost.cloudstream3.AnimeLoadResponse -> data.episodes.values.flatten()
        else -> emptyList()
    }
    val seasonList = raw.filter { it.season == currentSeason || (it.season == null && availableSeasons.size <= 1) }
    return seasonList.ifEmpty { raw }
}
