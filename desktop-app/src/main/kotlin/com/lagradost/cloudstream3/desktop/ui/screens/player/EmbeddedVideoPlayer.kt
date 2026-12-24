package com.lagradost.cloudstream3.desktop.ui.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.desktop.player.ComposeNativeWebPlayer
import com.lagradost.cloudstream3.desktop.player.compose.ComposeLinuxGlPlayer
import com.lagradost.cloudstream3.desktop.player.compose.ComposePlayerEffectState
import com.lagradost.cloudstream3.desktop.player.compose.VideoEndedPrompt
import com.lagradost.cloudstream3.desktop.player.playerObjectMapper
import com.lagradost.cloudstream3.desktop.player.webview.NativePlayerBridge
import com.lagradost.cloudstream3.desktop.player.webview.WebViewSessionLifecycle
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.cloudstream3.desktop.ui.LocalFullscreenController
import com.lagradost.cloudstream3.desktop.ui.VideoLaunchData
import com.lagradost.cloudstream3.desktop.ui.PlayerHandoffArtwork
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiEffect
import com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.player.contract.PlayerPhase
import com.lagradost.cloudstream3.fixUrlNull
import java.util.concurrent.atomic.AtomicReference

internal fun isLinuxComposeGlPlayerEnabled(): Boolean =
    PlatformPaths.currentOS == PlatformPaths.OS.LINUX &&
        !System.getenv("CS3_LINUX_PLAYER_BACKEND").equals("webview", ignoreCase = true)

@Composable
internal fun EmbeddedVideoPlayer(
    launchData: VideoLaunchData,
    initialLogoCandidates: List<String>,
    viewModel: EmbeddedPlayerViewModel,
    modifier: Modifier = Modifier,
    bakedBackdropUri: String? = null,
    awaitBakedBackdropUri: suspend () -> String? = { null },
    isPresentationVisible: Boolean = true,
    isHandoffShieldActive: Boolean = false,
    isExiting: Boolean = false,
    onPresentationReady: () -> Unit = {},
    onPresentationPainted: () -> Unit = {},
    onClose: () -> Unit,
    onError: (String) -> Unit = {},
) {
    val coroutineScope = rememberCoroutineScope()
    val useLinuxComposeGlPlayer = remember { isLinuxComposeGlPlayerEnabled() }
    val composeEffectState = remember { ComposePlayerEffectState() }
    val webViewSession = remember { AtomicReference<WebViewSessionLifecycle.Session?>() }
    DisposableEffect(viewModel) {
        onDispose {
            viewModel.dispose()
        }
    }

    LaunchedEffect(launchData) {
        viewModel.onEvent(PlayerUiEvent.OnInit(launchData))
    }

    LaunchedEffect(viewModel, useLinuxComposeGlPlayer) {
        viewModel.effectFlow.collect { effect ->
            if (useLinuxComposeGlPlayer) {
                when (effect) {
                    is PlayerUiEffect.ShowToast -> {
                        composeEffectState.toastMessage = effect.message
                        kotlinx.coroutines.delay(3500)
                        if (composeEffectState.toastMessage == effect.message) {
                            composeEffectState.toastMessage = null
                        }
                    }
                    is PlayerUiEffect.ClosePlayer -> onClose()
                    is PlayerUiEffect.ShowError -> onError(effect.message)
                    is PlayerUiEffect.ShowVideoEnded -> {
                        composeEffectState.videoEndedPrompt = VideoEndedPrompt(effect.hasNextEpisode, effect.autoPlayEnabled)
                    }
                    is PlayerUiEffect.SyncSleepTimer -> composeEffectState.sleepTimerMode = effect.modeValue
                    is PlayerUiEffect.CancelCountdown -> composeEffectState.videoEndedPrompt = null
                    is PlayerUiEffect.ShowInactivityPrompt -> composeEffectState.inactivityPromptVisible = true
                    is PlayerUiEffect.HideInactivityPrompt -> composeEffectState.inactivityPromptVisible = false
                }
                return@collect
            }
            when (effect) {
                is PlayerUiEffect.ShowToast -> {
                    val json = playerObjectMapper.writeValueAsString(mapOf("type" to "show_toast", "message" to effect.message))
                    webViewSession.get()?.ifCurrent { NativePlayerBridge.postMessage(json) }
                }
                is PlayerUiEffect.ClosePlayer -> {
                    onClose()
                }
                is PlayerUiEffect.ShowError -> {
                    onError(effect.message)
                }
                is PlayerUiEffect.ShowVideoEnded -> {
                    webViewSession.get()?.ifCurrent {
                        NativePlayerBridge.executeScript(
                            "window.showVideoEnded && window.showVideoEnded(${effect.hasNextEpisode}, ${effect.autoPlayEnabled});",
                        )
                    }
                }
                is PlayerUiEffect.SyncSleepTimer -> {
                    val json = playerObjectMapper.writeValueAsString(mapOf("type" to "sync_sleep_timer", "value" to effect.modeValue))
                    webViewSession.get()?.ifCurrent { NativePlayerBridge.postMessage(json) }
                }
                is PlayerUiEffect.CancelCountdown -> {
                    webViewSession.get()?.ifCurrent { NativePlayerBridge.postMessage("""{"type":"cancel_countdown"}""") }
                }
                is PlayerUiEffect.ShowInactivityPrompt -> {
                    webViewSession.get()?.ifCurrent { NativePlayerBridge.postMessage("""{"type":"show_inactivity_prompt"}""") }
                }
                is PlayerUiEffect.HideInactivityPrompt -> {
                    webViewSession.get()?.ifCurrent { NativePlayerBridge.postMessage("""{"type":"hide_inactivity_prompt"}""") }
                }
            }
        }
    }

    val uiState by viewModel.uiState.collectAsState()
    val currentLaunchData = uiState.launchData
    val phase = uiState.phase
    val exhaustedPhase = phase as? PlayerPhase.Exhausted
    val isLoadingNextEpisode = uiState.isLoadingNextEpisode
    val targetEpisodeData = uiState.targetEpisodeData

    if (currentLaunchData == null && !useLinuxComposeGlPlayer) return

    val actualLaunchData = currentLaunchData ?: launchData

    val fullscreenController = LocalFullscreenController.current

    val playerState = viewModel.playerState
    var nativeOverlayAvailable by remember(uiState.engineReloadNonce) { mutableStateOf(true) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                // activeLink is owned entirely by the ViewModel — no local picking logic here.
                val activeLink = uiState.activeLink
                val safeLink = if (isExiting || isLoadingNextEpisode) null else activeLink

                val switchingEpisode = targetEpisodeData?.takeIf { it.data != actualLaunchData.history.episodeId }
                val rawDisplayLinks = if (switchingEpisode != null) {
                    uiState.nextEpisodeLinks
                } else {
                    uiState.nextEpisodeLinks.ifEmpty { actualLaunchData.links }
                }
                val currentDisplayLinks = rawDisplayLinks
                val activeUrl = activeLink?.url
                val displayLinkIndex = remember(currentDisplayLinks, activeUrl) {
                    if (activeUrl != null) {
                        currentDisplayLinks.indexOfFirst { it.url == activeUrl }.coerceAtLeast(0)
                    } else {
                        -1
                    }
                }
                val uiFailedLinks = remember(currentDisplayLinks, uiState.failedLinks) {
                    currentDisplayLinks
                        .mapIndexedNotNull { index, link -> uiState.failedLinks[link.url]?.let { index to it } }
                        .toMap()
                }

                val displayTitle = if (switchingEpisode != null) {
                    buildString {
                        append(actualLaunchData.history.showName)
                        val s = switchingEpisode.season
                        val e = switchingEpisode.episode
                        if (s != null && e != null) {
                            append(" - S${s}E$e")
                        } else if (e != null) {
                            append(" - E$e")
                        }
                        val name = switchingEpisode.name
                        if (!name.isNullOrBlank() && name != "Episode $e" && !name.equals(actualLaunchData.history.showName, ignoreCase = true)) {
                            append(" - $name")
                        }
                    }
                } else {
                    actualLaunchData.title
                }

                val displayEpisodeId = targetEpisodeData?.data ?: actualLaunchData.history.episodeId
                val displayEpisodeNumber = targetEpisodeData?.episode ?: actualLaunchData.history.episode
                val displaySeasonNumber = targetEpisodeData?.season ?: actualLaunchData.history.season
                val episodes = uiState.episodes
                val provider = actualLaunchData.loadResponse?.apiName?.let { com.lagradost.cloudstream3.APIHolder.getApiFromNameNull(it) }
                    ?: actualLaunchData.history.apiName.let { com.lagradost.cloudstream3.APIHolder.getApiFromNameNull(it) }

                val rawSeriesPoster = actualLaunchData.loadResponse?.posterUrl?.takeIf { it.isNotBlank() }
                    ?: actualLaunchData.history.posterUrl?.takeIf { it.isNotBlank() }
                    ?: actualLaunchData.loadResponse?.backgroundPosterUrl?.takeIf { it.isNotBlank() }
                val resolvedSeriesPosterUrl = rawSeriesPoster?.let { raw ->
                    (provider?.fixUrlNull(raw) ?: raw).let { if (it.startsWith("//")) "https:$it" else it }
                }

                val rawBackdrop = actualLaunchData.enrichedBackdropUrl?.takeIf { it.isNotBlank() }
                    ?: actualLaunchData.loadResponse?.backgroundPosterUrl?.takeIf { it.isNotBlank() }
                    ?: actualLaunchData.loadResponse?.posterUrl?.takeIf { it.isNotBlank() }
                    ?: actualLaunchData.history.posterUrl?.takeIf { it.isNotBlank() }
                val resolvedBackdropUrl = rawBackdrop?.let { raw ->
                    (provider?.fixUrlNull(raw) ?: raw).let { if (it.startsWith("//")) "https:$it" else it }
                }
                val backdropCandidates = listOfNotNull(
                    actualLaunchData.enrichedBackdropUrl,
                    actualLaunchData.loadResponse?.backgroundPosterUrl,
                    episodes.find { it.data == displayEpisodeId }?.posterUrl,
                    actualLaunchData.loadResponse?.posterUrl,
                    actualLaunchData.history.posterUrl,
                ).filter { it.isNotBlank() }.map { raw ->
                    (provider?.fixUrlNull(raw) ?: raw).let { if (it.startsWith("//")) "https:$it" else it }
                }.distinct()

                val logoCandidates = remember(actualLaunchData.enrichedLogoUrl, actualLaunchData.loadResponse?.logoUrl, provider) {
                    PlayerHandoffArtwork.logoSourcesFor(actualLaunchData)
                }

                val plot = targetEpisodeData?.description ?: actualLaunchData.loadResponse?.plot
                val year = uiState.launchData?.loadResponse?.year
                val tags = actualLaunchData.loadResponse?.tags
                val contentRating = actualLaunchData.loadResponse?.contentRating
                val rating = targetEpisodeData?.score?.toFloat(10)?.toDouble()
                    ?: actualLaunchData.loadResponse?.score?.toFloat(10)?.toDouble()
                val cacheShowUrl = actualLaunchData.loadResponse?.url ?: actualLaunchData.history.showUrl
                val enrichedCacheState = remember(cacheShowUrl) {
                    if (cacheShowUrl.isNotBlank()) com.lagradost.cloudstream3.desktop.ui.screens.details.EnrichedDetailsCache.get(cacheShowUrl) else null
                }
                val currentEpForRating = episodes.find { it.data == displayEpisodeId }
                val resolvedEpScore = currentEpForRating?.score?.toFloat(10)?.toDouble()?.takeIf { it > 0.0 }
                val epKey = (displaySeasonNumber ?: 1) to (displayEpisodeNumber ?: 0)
                val resolvedEpSource = enrichedCacheState?.episodeRatingSources?.get(epKey)
                    ?: actualLaunchData.loadResponse?.let {
                        com.lagradost.cloudstream3.desktop.metadata.EpisodeRatingCoordinator.snapshotFor(it)[epKey]
                    }
                // Always use the start position from launchData — it is the canonical
                // source of truth set by the ViewModel. Falling back to playerState.positionMs
                val computedStartPos = actualLaunchData.startPositionMs
                val targetEpLabel = targetEpisodeData?.let { ep ->
                    if (ep.season != null && ep.episode != null) {
                        "S${ep.season}E${ep.episode}: "
                    } else if (ep.episode != null) {
                        "E${ep.episode}: "
                    } else {
                        ""
                    }
                } ?: ""
                val displayLoadingStatus = when (phase) {
                    is PlayerPhase.Probing -> {
                        val qStr = if (phase.link.quality > 0) " (${com.lagradost.cloudstream3.desktop.player.QualityDataHelper.formatQuality(phase.link.quality)})" else ""
                        if (phase.isInitial) {
                            "${targetEpLabel}Connecting to ${phase.link.name}$qStr..."
                        } else if (phase.isRetry) {
                            "${targetEpLabel}Reconnecting..."
                        } else {
                            "${targetEpLabel}Trying next source: ${phase.link.name}$qStr..."
                        }
                    }
                    is PlayerPhase.Scraping -> {
                        "${targetEpLabel}Discovering available sources..."
                    }
                    else -> null
                }

                val isMetadataLive = actualLaunchData.loadResponse?.type == com.lagradost.cloudstream3.TvType.Live
                val isRuntimeLive by playerState.isLiveStream.collectAsState()
                val liveFileSize by playerState.fileSize.collectAsState()
                val effectiveIsLive = isMetadataLive || isRuntimeLive
                val isAnimeContent = actualLaunchData.loadResponse?.type == com.lagradost.cloudstream3.TvType.Anime ||
                    actualLaunchData.loadResponse?.type == com.lagradost.cloudstream3.TvType.AnimeMovie ||
                    (actualLaunchData.enrichedActors ?: actualLaunchData.loadResponse?.actors)?.any { it.voiceActor != null } == true
                val resolvedImdbId = remember(actualLaunchData.history.parentId, displayEpisodeId) {
                    actualLaunchData.history.parentId.takeIf { it.startsWith("tt", ignoreCase = true) }
                        ?: displayEpisodeId?.takeIf { it.startsWith("tt", ignoreCase = true) }?.substringBefore(":")
                }

                key(uiState.engineReloadNonce) {
                    if (useLinuxComposeGlPlayer) {
                        ComposeLinuxGlPlayer(
                            effectState = composeEffectState,
                            link = safeLink,
                            isExiting = isExiting,
                            reloadKey = uiState.reloadNonce,
                            title = displayTitle,
                            seriesPosterUrl = resolvedSeriesPosterUrl,
                            plot = plot,
                            year = year,
                            tags = tags,
                            contentRating = contentRating,
                            rating = rating,
                            imdbScore = enrichedCacheState?.enrichedImdbRating,
                            tmdbScore = enrichedCacheState?.enrichedTmdbRating,
                            anilistScore = enrichedCacheState?.enrichedAniListRating,
                            isAnime = isAnimeContent,
                            providerName = actualLaunchData.loadResponse?.apiName ?: actualLaunchData.history.apiName,
                            liveFileSize = liveFileSize,
                            resolvedImdbId = resolvedImdbId,
                            subtitles = actualLaunchData.subtitles,
                            startPositionMs = computedStartPos,
                            shouldPauseForResume = false,
                            onPlaybackReady = { viewModel.onEvent(PlayerUiEvent.OnPlaybackReady) },
                            onPlaybackError = { err ->
                                com.lagradost.common.logging.AppLogger.e("EmbeddedVideoPlayer: Playback error — $err")
                                val failedUrl = uiState.activeLink?.url
                                if (failedUrl != null && !PlayerErrorDiagnostics.isHostEnvironmentError(err)) {
                                    viewModel.onEvent(PlayerUiEvent.OnPlaybackError(failedUrl, reason = err))
                                } else {
                                    viewModel.onEvent(PlayerUiEvent.OnSystemPlaybackError(reason = err))
                                }
                            },
                            onFinished = { viewModel.onEvent(PlayerUiEvent.OnPlaybackFinished) },
                            onPositionChange = { posMs, durMs ->
                                if (safeLink == null || uiState.isLoadingPlayback) return@ComposeLinuxGlPlayer
                                playerState.updatePositionFromPlayer(posMs)
                                playerState.updateDurationFromPlayer(durMs)
                            },
                            onCloseRequest = onClose,
                            onPresentationReady = onPresentationReady,
                            onPresentationPainted = onPresentationPainted,
                            isPresentationVisible = isPresentationVisible,
                            onSkipScraping = { viewModel.onEvent(PlayerUiEvent.OnCancelScraping) },
                            onFullscreenToggle = { fullscreenController?.toggle?.invoke() },
                            playerState = playerState,
                            links = currentDisplayLinks,
                            currentLinkIndex = displayLinkIndex,
                            episodes = episodes,
                            currentEpisodeId = displayEpisodeId,
                            currentEpisodeNumber = displayEpisodeNumber,
                            currentSeasonNumber = displaySeasonNumber,
                            isLoading = uiState.isLoadingPlayback,
                            loadingStatusText = displayLoadingStatus,
                            isProbing = currentLaunchData == null || uiState.isProbingOverlay || exhaustedPhase != null,
                            isScraping = !isExiting && uiState.isScrapingLinks,
                            failedLinks = uiFailedLinks,
                            backdropUrl = resolvedBackdropUrl,
                            logoUrl = logoCandidates.firstOrNull(),
                            onLinkChange = { targetUrl -> viewModel.onEvent(PlayerUiEvent.OnLinkChange(targetUrl)) },
                            onEpisodeChange = { epId ->
                                episodes.find { it.data == epId }?.let { viewModel.onEvent(PlayerUiEvent.OnLoadEpisode(it)) }
                            },
                            onNextEpisode = { viewModel.onEvent(PlayerUiEvent.OnLoadNextEpisode) },
                            onCancelCountdown = { viewModel.onEvent(PlayerUiEvent.OnCancelCountdown) },
                            onReplayEpisode = { viewModel.onEvent(PlayerUiEvent.OnReplayEpisode) },
                            onUserInteraction = { viewModel.onEvent(PlayerUiEvent.OnUserInteraction) },
                            onContinueFromInactivity = { viewModel.onEvent(PlayerUiEvent.OnContinueFromInactivity) },
                            isLive = effectiveIsLive,
                            isExhausted = exhaustedPhase != null,
                            exhaustionReason = exhaustedPhase?.reason,
                            exhaustionDiagnostics = exhaustedPhase?.diagnostics,
                            onRetryPlayback = { viewModel.onEvent(PlayerUiEvent.OnRetryPlayback) },
                            onNativeOverlayAvailableChanged = { available -> nativeOverlayAvailable = available },
                            parentId = actualLaunchData.history.parentId,
                            actors = actualLaunchData.enrichedActors ?: actualLaunchData.loadResponse?.actors ?: emptyList(),
                        )
                    } else {
                        ComposeNativeWebPlayer(
                        sessionRef = webViewSession,
                        link = safeLink,
                        reloadKey = uiState.reloadNonce,
                    title = displayTitle,
                    seriesPosterUrl = resolvedSeriesPosterUrl,
                    plot = plot,
                    year = year,
                    tags = tags,
                    contentRating = contentRating,
                    rating = rating,
                    imdbScore = enrichedCacheState?.enrichedImdbRating,
                    tmdbScore = enrichedCacheState?.enrichedTmdbRating,
                    anilistScore = enrichedCacheState?.enrichedAniListRating,
                    episodeScore = resolvedEpScore,
                    episodeRatingSource = resolvedEpSource,
                    actors = actualLaunchData.enrichedActors ?: actualLaunchData.loadResponse?.actors ?: emptyList(),
                    isAnime = actualLaunchData.loadResponse?.type == com.lagradost.cloudstream3.TvType.Anime ||
                        actualLaunchData.loadResponse?.type == com.lagradost.cloudstream3.TvType.AnimeMovie ||
                        (actualLaunchData.enrichedActors ?: actualLaunchData.loadResponse?.actors)?.any { it.voiceActor != null } == true,
                    isLive = effectiveIsLive,
                    subtitles = actualLaunchData.subtitles,
                    isPresentationVisible = isPresentationVisible,
                    isHandoffShieldActive = isHandoffShieldActive,
                    onPresentationReady = onPresentationReady,
                    onPresentationPainted = onPresentationPainted,
                    startPositionMs = computedStartPos,
                    shouldPauseForResume = false,
                    links = currentDisplayLinks,
                    currentLinkIndex = displayLinkIndex,
                    episodes = episodes,
                    currentEpisodeId = displayEpisodeId,
                    currentEpisodeNumber = displayEpisodeNumber,
                    currentSeasonNumber = displaySeasonNumber,
                    parentId = actualLaunchData.history.parentId,
                    providerName = actualLaunchData.loadResponse?.apiName ?: actualLaunchData.history.apiName,
                    isLoading = uiState.isLoadingPlayback,
                    loadingStatusText = displayLoadingStatus,
                    isProbing = !isExiting && (uiState.isProbingOverlay || exhaustedPhase != null),
                    isScraping = !isExiting && uiState.isScrapingLinks,
                    failedLinks = uiFailedLinks,
                    backdropUrl = resolvedBackdropUrl,
                    backdropCandidates = backdropCandidates,
                    bakedBackdropUri = bakedBackdropUri,
                    awaitBakedBackdropUri = awaitBakedBackdropUri,
                    logoUrl = logoCandidates.firstOrNull(),
                    probingLogoCandidates = remember(initialLogoCandidates, actualLaunchData.history.showUrl, logoCandidates) {
                        if (actualLaunchData.history.showUrl == launchData.history.showUrl) {
                            (initialLogoCandidates + logoCandidates).distinct()
                        } else PlayerHandoffArtwork.logoCandidatesFor(actualLaunchData)
                    },
                    probingShowKey = actualLaunchData.history.showUrl,
                    probingShowTitle = actualLaunchData.history.showName,
                    isExhausted = exhaustedPhase != null,
                    exhaustionReason = exhaustedPhase?.reason,
                    exhaustionDiagnostics = exhaustedPhase?.diagnostics,
                    onRetryPlayback = {
                        viewModel.onEvent(PlayerUiEvent.OnRetryPlayback)
                    },
                    onNativeOverlayAvailableChanged = { available ->
                        nativeOverlayAvailable = available
                    },
                    onLinkChange = { targetUrl ->
                        viewModel.onEvent(PlayerUiEvent.OnLinkChange(targetUrl))
                    },
                    onEpisodeChange = { epId ->
                        val targetEp = episodes.find { it.data == epId }
                        if (targetEp != null) {
                            viewModel.onEvent(PlayerUiEvent.OnLoadEpisode(targetEp))
                        }
                    },
                    onNextEpisode = {
                        viewModel.onEvent(PlayerUiEvent.OnLoadNextEpisode)
                    },
                    onCancelCountdown = {
                        viewModel.onEvent(PlayerUiEvent.OnCancelCountdown)
                    },
                    onReplayEpisode = {
                        viewModel.onEvent(PlayerUiEvent.OnReplayEpisode)
                    },
                    onPlaybackReady = {
                        viewModel.onEvent(PlayerUiEvent.OnPlaybackReady)
                    },
                    onPositionChange = { posMs, durMs ->
                        if (safeLink == null || uiState.isLoadingPlayback) return@ComposeNativeWebPlayer
                        playerState.updatePositionFromPlayer(posMs)
                        playerState.updateDurationFromPlayer(durMs)
                    },
                    onCloseRequest = {
                        onClose()
                    },
                    onSkipScraping = {
                        viewModel.onEvent(PlayerUiEvent.OnCancelScraping)
                    },
                    onFinished = {
                        viewModel.onEvent(PlayerUiEvent.OnPlaybackFinished)
                    },
                    onPlaybackError = { err ->
                        com.lagradost.common.logging.AppLogger.e("EmbeddedVideoPlayer: Playback error — $err")
                        val failedUrl = uiState.activeLink?.url
                        if (failedUrl != null && !PlayerErrorDiagnostics.isHostEnvironmentError(err)) {
                            viewModel.onEvent(PlayerUiEvent.OnPlaybackError(failedUrl, reason = err))
                        } else {
                            viewModel.onEvent(PlayerUiEvent.OnSystemPlaybackError(reason = err))
                        }
                    },
                    onFullscreenToggle = {
                        fullscreenController?.toggle?.invoke()
                    },
                    onUserInteraction = { viewModel.onEvent(PlayerUiEvent.OnUserInteraction) },
                    onSetSleepTimer = { mode -> viewModel.onEvent(PlayerUiEvent.OnSetSleepTimer(mode)) },
                    onContinueFromInactivity = { viewModel.onEvent(PlayerUiEvent.OnContinueFromInactivity) },
                    playerState = playerState,
                    )
                    }
                }
            }

            if (exhaustedPhase != null && !nativeOverlayAvailable) {
                CloudstreamAlertDialog(
                    show = true,
                    onDismissRequest = { /* Require explicit Exit Player or Retry click so accidental scrim clicks don't close before reading */ },
                    title = {
                        Text(
                            text = "Playback Failed",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Playback could not start.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (exhaustedPhase.reason.isNotBlank()) {
                                Text(
                                    text = exhaustedPhase.reason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DesktopTextButton(
                                    onClick = {
                                        com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler.copyToClipboard(exhaustedPhase.diagnostics)
                                        com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showSuccess("Diagnostics copied to clipboard.")
                                    },
                                ) {
                                    Text("Copy Diagnostics")
                                }
                            }
                        }
                    },
                    confirmButton = {
                        DesktopButton(
                            onClick = onClose,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        ) {
                            Text("Exit Player")
                        }
                    },
                    dismissButton = {
                        DesktopTextButton(
                            onClick = {
                                viewModel.onEvent(PlayerUiEvent.OnInit(actualLaunchData))
                            },
                        ) {
                            Text("Retry")
                        }
                    },
                )
            }
        }
    } // end Column
} // end EmbeddedVideoPlayer
