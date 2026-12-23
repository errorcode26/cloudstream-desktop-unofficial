package com.lagradost.cloudstream3.desktop.player

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.desktop.player.ipc.PlayerInboundEvent
import com.lagradost.cloudstream3.desktop.player.webview.NativePlayerBridge
import com.lagradost.cloudstream3.desktop.player.webview.PlayerWebViewPage
import com.lagradost.cloudstream3.desktop.player.webview.PlayerWebViewTimings
import com.lagradost.cloudstream3.desktop.player.webview.WebViewSessionLifecycle
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.utils.ImageUtils
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.event.*
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal val playerObjectMapper = jacksonObjectMapper()

private val EMPTY_LIST_FLOW = flowOf(emptyList<Nothing>())
private val FALSE_FLOW = flowOf(false)
private val TRUE_FLOW = flowOf(true)
private val MINUS_ONE_FLOW = flowOf(-1)
private val NONE_FLOW = flowOf("None")
private val NULL_STRING_FLOW = flowOf<String?>(null)
private val NULL_SKIP_INTERVAL_FLOW = flowOf<com.lagradost.cloudstream3.desktop.player.skip.SkipInterval?>(null)
private val ZERO_LONG_FLOW = flowOf(0L)

@Composable
internal fun ComposeNativeWebPlayer(
    sessionRef: AtomicReference<WebViewSessionLifecycle.Session?>,
    modifier: Modifier = Modifier.fillMaxSize(),
    link: ExtractorLink?,
    title: String? = null,
    seriesPosterUrl: String? = null,
    subtitles: List<com.lagradost.cloudstream3.SubtitleFile> = emptyList(),
    startPositionMs: Long,
    shouldPauseForResume: Boolean = false,
    onPlaybackReady: () -> Unit,
    onPlaybackError: (String) -> Unit,
    onFinished: () -> Unit,
    onPositionChange: (Long, Long) -> Unit,
    onCloseRequest: () -> Unit,
    onPresentationReady: () -> Unit,
    onPresentationPainted: () -> Unit = {},
    isPresentationVisible: Boolean,
    isHandoffShieldActive: Boolean = false,
    onSkipScraping: (() -> Unit)? = null,
    onFullscreenToggle: (() -> Unit)? = null,
    playerState: com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState? = null,
    links: List<ExtractorLink> = emptyList(),
    currentLinkIndex: Int = 0,
    episodes: List<com.lagradost.cloudstream3.Episode> = emptyList(),
    currentEpisodeId: String? = null,
    currentEpisodeNumber: Int? = null,
    currentSeasonNumber: Int? = null,
    isLoading: Boolean = false,
    loadingStatusText: String? = null,
    isProbing: Boolean = false,
    isScraping: Boolean = false,
    failedLinks: Map<Int, String> = emptyMap(),
    backdropUrl: String? = null,
    backdropCandidates: List<String> = emptyList(),
    bakedBackdropUri: String? = null,
    awaitBakedBackdropUri: suspend () -> String? = { null },
    logoUrl: String? = null,
    probingLogoCandidates: List<String> = emptyList(),
    probingShowKey: String? = null,
    probingShowTitle: String? = null,
    onLinkChange: ((String) -> Unit)? = null,
    onEpisodeChange: ((String) -> Unit)? = null,
    onNextEpisode: (() -> Unit)? = null,
    onCancelCountdown: (() -> Unit)? = null,
    onReplayEpisode: (() -> Unit)? = null,
    onUserInteraction: (() -> Unit)? = null,
    onSetSleepTimer: ((String) -> Unit)? = null,
    onContinueFromInactivity: (() -> Unit)? = null,
    plot: String? = null,
    year: Int? = null,
    tags: List<String>? = null,
    contentRating: String? = null,
    rating: Double? = null,
    actors: List<com.lagradost.cloudstream3.ActorData> = emptyList(),
    isAnime: Boolean = false,
    isLive: Boolean = false,
    isExhausted: Boolean = false,
    exhaustionReason: String? = null,
    exhaustionDiagnostics: String? = null,
    reloadKey: Int = 0,
    onRetryPlayback: (() -> Unit)? = null,
    onNativeOverlayAvailableChanged: ((available: Boolean) -> Unit)? = null,
    parentId: String? = null,
    providerName: String? = null,
    imdbScore: Double? = null,
    tmdbScore: Double? = null,
    anilistScore: Double? = null,
    episodeScore: Double? = null,
    episodeRatingSource: com.lagradost.cloudstream3.desktop.metadata.RatingSource? = null,
) {
    val scope = rememberCoroutineScope()
    val webViewSession = remember { NativePlayerBridge.newSession() }
    val webViewTiming = remember { PlayerWebViewTimings.Session() }
    DisposableEffect(webViewSession, sessionRef) {
        sessionRef.set(webViewSession)
        onDispose { sessionRef.compareAndSet(webViewSession, null) }
    }
    val persistentSubtitles = remember { mutableStateListOf<String>() }
    val window = com.lagradost.cloudstream3.desktop.ui.LocalComposeWindow.current

    val primaryColor = androidx.compose.material3.MaterialTheme.colorScheme.primary
    val accentColorHex = remember(primaryColor) {
        String.format("#%02X%02X%02X", (primaryColor.red * 255).toInt(), (primaryColor.green * 255).toInt(), (primaryColor.blue * 255).toInt())
    }
    val accentColorRgb = remember(primaryColor) {
        "${(primaryColor.red * 255).toInt()}, ${(primaryColor.green * 255).toInt()}, ${(primaryColor.blue * 255).toInt()}"
    }

    val currentOnPlaybackReady by rememberUpdatedState(onPlaybackReady)
    val currentOnPlaybackError by rememberUpdatedState(onPlaybackError)
    val currentOnFinished by rememberUpdatedState(onFinished)
    val currentOnPositionChange by rememberUpdatedState(onPositionChange)
    val currentOnCloseRequest by rememberUpdatedState(onCloseRequest)
    val currentOnPresentationReady by rememberUpdatedState(onPresentationReady)
    val currentOnPresentationPainted by rememberUpdatedState(onPresentationPainted)
    val currentOnFullscreenToggle by rememberUpdatedState(onFullscreenToggle)
    val currentAwaitBakedBackdropUri by rememberUpdatedState(awaitBakedBackdropUri)

    val watchHistoryList by produceState<List<com.lagradost.common.storage.WatchHistory>>(initialValue = emptyList(), parentId) {
        if (parentId != null) {
            value = withContext(Dispatchers.IO) {
                com.lagradost.common.storage.DesktopDataStore.getWatchHistoryByParent(parentId)
            }
            com.lagradost.common.storage.DesktopDataStore.historyUpdates.collect {
                value = withContext(Dispatchers.IO) {
                    com.lagradost.common.storage.DesktopDataStore.getWatchHistoryByParent(parentId)
                }
            }
        }
    }

    val episodeHistoryLookup = remember(watchHistoryList) {
        com.lagradost.cloudstream3.desktop.ui.screens.details.EpisodeHistoryLookup(
            watchHistoryList.associateBy { it.episodeId ?: "" },
        )
    }

    val metadataTransport = remember(webViewSession) {
        PlayerMetadataTransport(
            parentScope = scope,
            mapper = playerObjectMapper,
            isCurrent = webViewSession::isCurrent,
            post = { json -> webViewSession.ifCurrent { NativePlayerBridge.postMessage(json) } },
        )
    }
    val sourcePayloadCache = remember(webViewSession) { PlayerSourcePayloadCache() }
    var isUiReady by remember { mutableStateOf(false) }
    var nativeOverlayUnavailable by remember { mutableStateOf(false) }
    var playbackReady by remember(currentEpisodeId, reloadKey, link?.url) { mutableStateOf(false) }
    var currentHandleValue by remember { mutableStateOf(0L) }
    val currentOnNativeOverlayAvailableChanged by rememberUpdatedState(onNativeOverlayAvailableChanged)
    LaunchedEffect(nativeOverlayUnavailable) {
        currentOnNativeOverlayAvailableChanged?.invoke(!nativeOverlayUnavailable)
    }
    val globalUiScale by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.globalUiScale.collectAsState()
    val buttonShapeStyle by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.buttonShapeStyle.collectAsState()
    val antiSpoilerEnabled by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.antiSpoilerEnabled.collectAsState()
    val buttonShapeCssValue = buttonShapeStyle.name.lowercase()
    LaunchedEffect(globalUiScale, isUiReady) {
        if (isUiReady) {
            webViewSession.ifCurrent { NativePlayerBridge.syncUiScale(globalUiScale) }
        }
    }
    LaunchedEffect(buttonShapeCssValue, isUiReady) {
        if (isUiReady) {
            runCatching {
                val payload = mapOf(
                    "type" to "button_shape_update",
                    "style" to buttonShapeCssValue,
                )
                val json = playerObjectMapper.writeValueAsString(payload)
                webViewSession.ifCurrent { NativePlayerBridge.postMessage(json) }
            }
        }
    }
    LaunchedEffect(antiSpoilerEnabled, isUiReady) {
        if (isUiReady) {
            runCatching {
                val payload = mapOf(
                    "type" to "anti_spoiler_update",
                    "enabled" to antiSpoilerEnabled,
                )
                val json = playerObjectMapper.writeValueAsString(payload)
                webViewSession.ifCurrent { NativePlayerBridge.postMessage(json) }
            }
        }
    }
    val audioTracks by (playerState?.audioTracks ?: EMPTY_LIST_FLOW).collectAsState(emptyList())
    val subtitleTracks by (playerState?.subtitleTracks ?: EMPTY_LIST_FLOW).collectAsState(emptyList())
    val videoTracks by (playerState?.videoTracks ?: EMPTY_LIST_FLOW).collectAsState(emptyList())
    val isAudioOnlyStream by (playerState?.isAudioOnlyStream ?: FALSE_FLOW).collectAsState(false)
    val isAudioMode by (playerState?.isAudioMode ?: FALSE_FLOW).collectAsState(false)
    val chapters by (playerState?.chapters ?: EMPTY_LIST_FLOW).collectAsState(emptyList())
    val currentChapterIndex by (playerState?.currentChapterIndex ?: MINUS_ONE_FLOW).collectAsState(-1)
    val isBuffering by (playerState?.isBuffering ?: FALSE_FLOW).collectAsState(false)

    val proxyAudioTracks by com.lagradost.player.impl.proxy.LocalStreamProxyState.lazyAudioTracks.collectAsState()
    val proxySubtitleTracks by com.lagradost.player.impl.proxy.LocalStreamProxyState.lazySubtitleTracks.collectAsState()
    val proxyVideoTracks by com.lagradost.player.impl.proxy.LocalStreamProxyState.lazyVideoTracks.collectAsState()

    val currentIsLoading by rememberUpdatedState(isLoading)
    val currentLoadingStatusText by rememberUpdatedState(loadingStatusText)
    val activeShader by (playerState?.activeShader ?: NONE_FLOW).collectAsState("None")
    val activeLazyVideoTrackUrl by (playerState?.activeLazyVideoTrackUrl ?: NULL_STRING_FLOW).collectAsState(null)
    val activeLazyAudioTrackUrl by (playerState?.activeLazyAudioTrackUrl ?: NULL_STRING_FLOW).collectAsState(null)
    val activeSkipInterval by (playerState?.activeSkipInterval ?: NULL_SKIP_INTERVAL_FLOW).collectAsState(null)
    val skipIntervals by (playerState?.skipIntervals ?: EMPTY_LIST_FLOW).collectAsState(emptyList())
    val resolution by (playerState?.resolution ?: NULL_STRING_FLOW).collectAsState(null)
    val liveFileSize by (playerState?.fileSize ?: ZERO_LONG_FLOW).collectAsState(0L)
    val subtitleSettingsVersion by (playerState?.subtitleSettingsVersion ?: ZERO_LONG_FLOW).collectAsState(0L)
    val activeSubtitleOverrideEnabled by (playerState?.subtitleOverrideEnabled ?: TRUE_FLOW).collectAsState(true)

    var hasAutoSelectedQuality by remember(link) { mutableStateOf(false) }

    val trickplayEngine = remember(link) {
        if (link != null) DesktopTrickplayEngine(scope) else null
    }
    val currentTrickplayEngine by rememberUpdatedState(trickplayEngine)

    val canStartTrickplay = !isLoading && !isProbing && !isAudioOnlyStream && !isAudioMode
    LaunchedEffect(trickplayEngine, link, title, canStartTrickplay) {
        if (canStartTrickplay && trickplayEngine != null && link != null && !trickplayEngine.isStarted()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val validated = com.lagradost.player.impl.PlayerLinkHandler.validate(link, title).getOrNull()
                    val targetUrl = validated?.url ?: link.url
                    val targetHeaders = validated?.headers ?: link.headers
                    trickplayEngine.configureLazy(targetUrl, targetHeaders)
                }
            }
        }
    }

    DisposableEffect(trickplayEngine) {
        onDispose {
            trickplayEngine?.stop()
        }
    }

    val resolvedImdbId = remember(parentId, currentEpisodeId) {
        parentId?.takeIf { it.startsWith("tt", ignoreCase = true) }
            ?: currentEpisodeId?.takeIf { it.startsWith("tt", ignoreCase = true) }?.substringBefore(":")
    }

    val autoFetchedSubtitles by (playerState?.autoFetchedSubtitles ?: EMPTY_LIST_FLOW).collectAsState(emptyList())
    val autoFetchedSubtitleTracks = remember(autoFetchedSubtitles) {
        autoFetchedSubtitles.map { LazyTrackPayload(it.url, it.name, it.language) }
    }

    LaunchedEffect(proxyVideoTracks, link) {
        if (!hasAutoSelectedQuality && proxyVideoTracks.isNotEmpty() && link?.quality != null && link.quality != com.lagradost.cloudstream3.utils.Qualities.Unknown.value) {
            val targetRes = link.quality
            val match = proxyVideoTracks.find { it.name.contains("${targetRes}p") }
                ?: proxyVideoTracks.minByOrNull {
                    val res = it.name.substringBefore("p").toIntOrNull() ?: Int.MAX_VALUE
                    kotlin.math.abs(res - targetRes)
                }
            if (match != null) {
                playerState?.loadLazyVideoTrack(
                    com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState.LazyTrack(match.url, match.name, match.language, match.bitrate),
                )
            }
            hasAutoSelectedQuality = true
        }
    }

    val resolvedBackdropCandidates = remember(backdropCandidates, backdropUrl, episodes, currentEpisodeId, seriesPosterUrl) {
        val urls = backdropCandidates.ifEmpty {
            listOfNotNull(backdropUrl, episodes.find { it.data == currentEpisodeId }?.posterUrl, seriesPosterUrl)
        }
        urls.filter { it.isNotBlank() }
            .map { if (it.startsWith("//")) "https:$it" else it }
            .flatMap { url -> listOfNotNull(ImageUtils.getCachedDiskFileUri(url, isBackdrop = true), url) }
            .distinct()
    }

    val heroTitle = probingShowTitle?.takeIf { it.isNotBlank() } ?: title.orEmpty()
    val probingArtwork = remember(heroTitle, probingShowKey, resolvedBackdropCandidates, probingLogoCandidates, parentId, bakedBackdropUri) {
        ProbingArtwork(
            showKey = probingShowKey?.takeIf { it.isNotBlank() } ?: parentId ?: heroTitle,
            title = heroTitle,
            backdropCandidates = resolvedBackdropCandidates,
            logoCandidates = probingLogoCandidates,
            bakedBackdropUri = bakedBackdropUri,
        )
    }

    fun requestMetadataSync() {
        val snapshotAudioTracks = audioTracks
        val snapshotSubtitleTracks = subtitleTracks
        val snapshotVideoTracks = videoTracks
        val snapshotProxyAudioTracks = proxyAudioTracks
        val snapshotProxySubtitleTracks = proxySubtitleTracks
        val snapshotProxyVideoTracks = proxyVideoTracks
        val snapshotActiveShader = activeShader
        val snapshotActiveLazyVideoUrl = activeLazyVideoTrackUrl
        val snapshotActiveLazyAudioUrl = activeLazyAudioTrackUrl
        val snapshotResolution = resolution
        val snapshotActiveSubOverride = activeSubtitleOverrideEnabled
        val snapshotChapters = chapters
        val snapshotCurrentChapterIndex = currentChapterIndex
        val snapshotActiveSkipInterval = activeSkipInterval
        val snapshotSkipIntervals = skipIntervals
        val snapshotLiveFileSize = liveFileSize
        val snapshotIsAudioOnlyStream = isAudioOnlyStream
        val snapshotIsAudioMode = isAudioMode
        metadataTransport.offer {
            PlayerSyncStateBuilder.buildMetadataUpdatePayload(
                plot = plot,
                year = year,
                tags = tags,
                contentRating = contentRating,
                rating = rating,
                isProbing = isProbing,
                isScraping = isScraping,
                backdropUrl = backdropUrl,
                probingArtwork = probingArtwork,
                logoUrl = logoUrl,
                currentLinkIndex = currentLinkIndex,
                failedLinks = failedLinks,
                links = links,
                liveFileSize = snapshotLiveFileSize,
                providerName = providerName,
                episodes = episodes,
                currentEpisodeId = currentEpisodeId,
                currentEpisodeNumber = currentEpisodeNumber,
                currentSeasonNumber = currentSeasonNumber,
                seriesPosterUrl = seriesPosterUrl,
                episodeHistoryLookup = episodeHistoryLookup,
                audioTracks = snapshotAudioTracks,
                subtitleTracks = snapshotSubtitleTracks,
                videoTracks = snapshotVideoTracks,
                proxyAudioTracks = snapshotProxyAudioTracks,
                proxySubtitleTracks = snapshotProxySubtitleTracks,
                proxyVideoTracks = snapshotProxyVideoTracks,
                autoFetchedSubtitleTracks = autoFetchedSubtitleTracks,
                startPositionMs = startPositionMs,
                title = title,
                activeShader = snapshotActiveShader,
                activeLazyVideoTrackUrl = snapshotActiveLazyVideoUrl,
                activeLazyAudioTrackUrl = snapshotActiveLazyAudioUrl,
                resolution = snapshotResolution,
                activeSubtitleOverrideEnabled = snapshotActiveSubOverride,
                isLive = isLive,
                isAudioOnlyStream = snapshotIsAudioOnlyStream,
                isAudioMode = snapshotIsAudioMode,
                chapters = snapshotChapters,
                currentChapterIndex = snapshotCurrentChapterIndex,
                activeSkipInterval = snapshotActiveSkipInterval,
                skipIntervals = snapshotSkipIntervals,
                actors = actors,
                isAnime = isAnime,
                isExhausted = isExhausted,
                exhaustionReason = exhaustionReason,
                exhaustionDiagnostics = exhaustionDiagnostics,
                resolvedImdbId = resolvedImdbId,
                imdbScore = imdbScore,
                tmdbScore = tmdbScore,
                anilistScore = anilistScore,
                episodeScore = episodeScore,
                episodeRatingSource = episodeRatingSource,
                sourceCache = sourcePayloadCache,
            )
        }
    }

    val currentRequestMetadataSync by rememberUpdatedState(::requestMetadataSync)
    val currentEpisodeChange by rememberUpdatedState(onEpisodeChange)
    val currentReplayEpisode by rememberUpdatedState(onReplayEpisode)
    val currentAutoFetchedSubtitleTracks by rememberUpdatedState(autoFetchedSubtitleTracks)

    fun pushMetadataToWebView() {
        try {
            val vol = playerState?._volume?.value ?: 100f
            val isMuted = playerState?._isMuted?.value ?: false
            val isBuf = playerState?._isBuffering?.value == true

            val payload = PlayerSyncStateBuilder.buildAppStateUpdatePayload(
                volume = vol,
                isMuted = isMuted,
                isBuffering = isBuf,
                isLoading = currentIsLoading,
                loadingStatusText = currentLoadingStatusText,
                fileSizeBytes = playerState?._fileSize?.value ?: 0L,
            )
            val json = playerObjectMapper.writeValueAsString(payload)
            webViewSession.ifCurrent { NativePlayerBridge.postMessage(json) }
        } catch (e: Throwable) {
            com.lagradost.common.logging.AppLogger.e("pushMetadataToWebView error: ${e.message}")
        }
    }

    var lastSyncPriorityKey by remember { mutableStateOf<Any?>(null) }
    var lastSyncPushAtMs by remember { mutableStateOf(0L) }
    LaunchedEffect(
        isUiReady, links, currentLinkIndex, episodes,
        currentEpisodeId, currentEpisodeNumber, currentSeasonNumber, audioTracks, subtitleTracks,
        videoTracks, chapters, currentChapterIndex, proxyAudioTracks, proxySubtitleTracks,
        proxyVideoTracks, autoFetchedSubtitleTracks, isProbing, isScraping,
        failedLinks, backdropUrl, probingArtwork, logoUrl, title,
        activeShader, activeLazyVideoTrackUrl, activeLazyAudioTrackUrl, activeSkipInterval, skipIntervals,
        resolution, liveFileSize, plot, year, tags,
        contentRating, rating, imdbScore, tmdbScore, anilistScore,
        episodeScore, episodeRatingSource, activeSubtitleOverrideEnabled, subtitleSettingsVersion, isLive,
        isAudioOnlyStream, isAudioMode, actors, isAnime, isExhausted,
        exhaustionReason, exhaustionDiagnostics, watchHistoryList, startPositionMs, resolvedImdbId,
        providerName, seriesPosterUrl,
    ) {
        if (isUiReady) {
            val priorityKey = listOf(
                isProbing,
                isExhausted,
                currentLinkIndex,
                failedLinks.size,
                currentEpisodeId,
                isAudioMode,
                activeLazyVideoTrackUrl,
                activeLazyAudioTrackUrl,
            )
            val isPriorityChange = priorityKey != lastSyncPriorityKey
            if (!isPriorityChange && isScraping && !isExhausted) {
                val minCadenceMs = if (links.size > 24) 550L else 220L
                val elapsed = System.nanoTime() / 1_000_000L - lastSyncPushAtMs
                if (elapsed < minCadenceMs) {
                    kotlinx.coroutines.delay(minCadenceMs - elapsed)
                }
            }
            lastSyncPriorityKey = priorityKey
            lastSyncPushAtMs = System.nanoTime() / 1_000_000L
            requestMetadataSync()
        }
    }

    val nearbyPosterUrls = remember(episodes, currentEpisodeId, currentEpisodeNumber, currentSeasonNumber) {
        val activeIndex = episodes.indexOfFirst { currentEpisodeId != null && it.data == currentEpisodeId }
            .takeIf { it >= 0 } ?: episodes.indexOfFirst {
            currentEpisodeNumber != null && it.episode == currentEpisodeNumber &&
                (currentSeasonNumber == null || it.season == null || it.season == currentSeasonNumber)
        }
        if (activeIndex < 0) emptyList() else episodes.subList(activeIndex, minOf(activeIndex + 3, episodes.size))
            .mapNotNull { it.posterUrl?.takeIf(String::isNotBlank) }
            .map { if (it.startsWith("//")) "https:$it" else it }
            .distinct()
    }
    LaunchedEffect(nearbyPosterUrls) {
        if (nearbyPosterUrls.isEmpty()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val context = PlatformContext.INSTANCE
            val imageLoader = SingletonImageLoader.get(context)
            for (url in nearbyPosterUrls) {
                val request = ImageRequest.Builder(context)
                    .data(url)
                    .size(320, 180)
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .build()
                imageLoader.execute(request)
            }
        }
    }

    val toastMessage by (playerState?.toastMessage ?: flowOf(null)).collectAsState(null)
    LaunchedEffect(toastMessage) {
        if (isUiReady && toastMessage != null) {
            val payload = mapOf(
                "type" to "show_toast",
                "message" to toastMessage,
            )
            val json = playerObjectMapper.writeValueAsString(payload)
            webViewSession.ifCurrent { NativePlayerBridge.postMessage(json) }
        }
    }

    val p2pTelemetry by com.lagradost.cloudstream3.desktop.torrent.DesktopTorrentEngine.telemetry.collectAsState()
    var lastSentP2pActive by remember(webViewSession) { mutableStateOf(false) }
    LaunchedEffect(isUiReady, p2pTelemetry) {
        if (isUiReady && (p2pTelemetry.active || lastSentP2pActive)) {
            lastSentP2pActive = p2pTelemetry.active
            val payload = P2pStatsUpdatePayload(
                active = p2pTelemetry.active,
                downloadSpeed = p2pTelemetry.downloadSpeed,
                uploadSpeed = p2pTelemetry.uploadSpeed,
                peers = p2pTelemetry.peers,
                seeds = p2pTelemetry.seeds,
                preloadedBytes = p2pTelemetry.preloadedBytes,
                totalBytes = p2pTelemetry.totalBytes,
                progressPercent = p2pTelemetry.progressPercent,
                statusText = p2pTelemetry.statusText,
            )
            try {
                val json = playerObjectMapper.writeValueAsString(payload)
                webViewSession.ifCurrent { NativePlayerBridge.postMessage(json) }
            } catch (e: Throwable) {
                com.lagradost.common.logging.AppLogger.e("pushP2pTelemetry error: ${e.message}")
            }
        }
    }

    LaunchedEffect(isLoading, isBuffering, loadingStatusText) {
        if (isUiReady) {
            pushMetadataToWebView()
        }
    }

    val inboundDispatcher = remember(window, playerState, resolvedImdbId, scope) {
        PlayerInboundDispatcher(
            scope = scope,
            window = window,
            playerState = playerState,
            persistentSubtitles = persistentSubtitles,
            resolvedImdbId = resolvedImdbId,
            getGlobalUiScale = { globalUiScale },
            getAutoFetchedSubtitleTracks = { currentAutoFetchedSubtitleTracks },
            getTrickplayEngine = { currentTrickplayEngine },
            pushMetadataToWebView = ::pushMetadataToWebView,
            pushSyncStateToWebView = { currentRequestMetadataSync() },
            onUiReady = {
                webViewTiming.ready()
                val wasReady = isUiReady
                metadataTransport.rendererReady()
                isUiReady = true
                pushMetadataToWebView()
                if (wasReady) currentRequestMetadataSync()
                val nativeHandle = playerState?.getNativeHandleValue() ?: currentHandleValue
                webViewSession.ifCurrent {
                    NativePlayerBridge.syncUiScale(globalUiScale)
                    if (nativeHandle != 0L) {
                        NativePlayerBridge.startMpvSync(nativeHandle)
                    }
                }
            },
            onFullscreenToggle = currentOnFullscreenToggle,
            onCloseRequest = currentOnCloseRequest,
            onRetryPlayback = onRetryPlayback,
            onLinkChange = onLinkChange,
            onEpisodeChange = { currentEpisodeChange?.invoke(it) },
            onNextEpisode = onNextEpisode,
            onCancelCountdown = onCancelCountdown,
            onReplayEpisode = { currentReplayEpisode?.invoke() },
            onUserInteraction = onUserInteraction,
            onSetSleepTimer = onSetSleepTimer,
            onContinueFromInactivity = onContinueFromInactivity,
            onSkipScraping = onSkipScraping,
        )
    }

    val currentInboundDispatcher by rememberUpdatedState(inboundDispatcher)
    val webViewPage = remember { AtomicReference<File?>(null) }
    val playbackWindow = remember { AtomicLong(0L) }

    LaunchedEffect(isPresentationVisible, isUiReady) {
        if (!isPresentationVisible || !isUiReady) return@LaunchedEffect
        withFrameNanos { }
        webViewSession.ifCurrent {
            NativePlayerBridge.postMessage("{\"type\":\"presentation_sync\"}")
        }
    }

    LaunchedEffect(isPresentationVisible, isHandoffShieldActive, isUiReady) {
        if (!isPresentationVisible || isHandoffShieldActive || !isUiReady) return@LaunchedEffect
        withFrameNanos { }
        webViewSession.ifCurrent {
            NativePlayerBridge.postMessage("{\"type\":\"presentation_visible\"}")
            NativePlayerBridge.focusWebView()
        }
    }

    LaunchedEffect(isPresentationVisible, isUiReady, playbackReady, currentEpisodeId) {
        if (!isPresentationVisible || !isUiReady || !playbackReady) return@LaunchedEffect
        withFrameNanos { }
        webViewSession.ifCurrent { NativePlayerBridge.postMessage("{\"type\":\"playback_ready\"}") }
    }

    fun closeWebView() {
        metadataTransport.close()
        val page = webViewPage.getAndSet(null)
        webViewSession.ifCurrent {
            webViewTiming.startClosing()
            NativePlayerBridge.hidePlaybackWindow(playbackWindow.getAndSet(0L))
        }
        webViewSession.close {
            page?.delete()
            webViewTiming.finishClosing()
        }
    }

    BaseMpvPlayer(
        modifier = modifier,
        link = link,
        reloadKey = reloadKey,
        title = title,
        subtitles = subtitles,
        startPositionMs = startPositionMs,
        shouldPauseForResume = shouldPauseForResume,
        onPlaybackReady = {
            if (webViewSession.isCurrent()) {
                playbackReady = true
                currentOnPlaybackReady()
            }
        },
        onPlaybackError = currentOnPlaybackError,
        onFinished = currentOnFinished,
        onPositionChange = { posMs, durMs ->
            currentOnPositionChange(posMs, durMs)
        },
        onCloseRequest = currentOnCloseRequest,
        nativeUiReady = { isUiReady },
        isLive = isLive,
        onFullscreenToggle = currentOnFullscreenToggle,
        playerState = playerState,
        onEventLoopReady = { h ->
            playerState?.updateAudioFilters()
            if (isUiReady) {
                webViewSession.ifCurrent { NativePlayerBridge.startMpvSync(com.sun.jna.Pointer.nativeValue(h)) }
            }
        },
        prepareVideoWindow = { canvasWid, w, h ->
            webViewTiming.begin()
            val renderWindow = try {
                coroutineScope {
                    val windowHandle = async { webViewSession.awaitWindow(canvasWid, w, h) }
                    val resolvedBakedUri = async {
                        runCatching { withTimeoutOrNull(1200) { currentAwaitBakedBackdropUri() } }.getOrNull()
                    }
                    val activeEpisode = episodes.find { it.data == currentEpisodeId }
                    val subtitle = activeEpisode?.let { episode ->
                        val name = episode.name?.takeIf(String::isNotBlank) ?: "Episode ${episode.episode}"
                        "S${episode.season ?: 1}:E${episode.episode} • $name"
                    }.orEmpty()
                    val initialArtwork = resolvedBakedUri.await()?.let { uri ->
                        probingArtwork.copy(bakedBackdropUri = uri)
                    } ?: probingArtwork
                    val page = withContext(Dispatchers.IO) {
                        PlayerWebViewPage.prepare(initialArtwork, subtitle, accentColorHex, accentColorRgb)
                            .also { webViewPage.getAndSet(it)?.delete() }
                    }
                    val handle = windowHandle.await()
                    if (handle != 0L) {
                        webViewSession.ifCurrent {
                            playbackWindow.set(handle)
                            NativePlayerBridge.setEventListener(object : NativePlayerBridge.NativePlayerEventListener {
                                override fun onPlayerEvent(type: String, value: String) {
                                    if (type != "message" || !webViewSession.isCurrent()) return
                                    val message = runCatching { playerObjectMapper.readTree(value) }.getOrNull()
                                    when (message?.get("type")?.asText()) {
                                        "metadata_applied" -> {
                                            message.get("value")?.asText()?.toLongOrNull()?.let { metadataTransport.acknowledge(it) }
                                        }
                                        "metadata_source_chunk_applied" -> {
                                            val value = message.path("value")
                                            val sequence = value.path("sequence").asText().toLongOrNull()
                                            val chunk = value.path("chunkIndex").asText().toIntOrNull()
                                            if (sequence != null && chunk != null) metadataTransport.acknowledge(sequence, chunk)
                                        }
                                        "player_renderer_exited" -> {
                                            val rawReason = message.get("value")?.asText()?.takeIf { it.isNotBlank() }
                                            val bridgeDiag = com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current.overlayBridgeError
                                            scope.launch(Dispatchers.Main) {
                                                if (webViewSession.isCurrent()) {
                                                    metadataTransport.close()
                                                    val detail = bridgeDiag ?: rawReason
                                                    val exitMsg = if (!detail.isNullOrBlank()) {
                                                        "Player web renderer process terminated unexpectedly ($detail)."
                                                    } else {
                                                        "Player web renderer process terminated unexpectedly."
                                                    }
                                                    com.lagradost.common.logging.AppLogger.w("Player:Web", exitMsg)
                                                    nativeOverlayUnavailable = true
                                                    currentOnPresentationReady()
                                                    currentOnPresentationPainted()
                                                    currentOnPlaybackError(exitMsg)
                                                }
                                            }
                                        }
                                        "presentation_ready" -> {
                                            scope.launch(Dispatchers.Main) {
                                                if (webViewSession.isCurrent()) currentOnPresentationReady()
                                            }
                                        }
                                        "presentation_painted" -> {
                                            scope.launch(Dispatchers.Main) {
                                                if (webViewSession.isCurrent()) currentOnPresentationPainted()
                                            }
                                        }
                                        else -> if (webViewSession.isCurrent()) {
                                            currentInboundDispatcher.dispatch(PlayerInboundEvent.fromJson(message, value))
                                        }
                                    }
                                }
                            })
                            NativePlayerBridge.loadUrl(page.toPath().toUri().toString())
                        }
                    }
                    handle
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.lagradost.common.logging.AppLogger.e("Player:Web", "Failed to open WebView", e)
                0L
            } catch (e: LinkageError) {
                com.lagradost.common.logging.AppLogger.e("Player:Web", "Native WebView bridge unavailable", e)
                0L
            } finally {
                if (!webViewSession.isCurrent()) webViewPage.getAndSet(null)?.delete()
            }
            if (renderWindow == 0L) {
                val diag = withContext(Dispatchers.IO) {
                    com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current
                        .inspectRuntimeDiagnostics()
                }
                val bridgeErr = com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current.overlayBridgeError
                val detailedError = bridgeErr ?: diag.dependencies
                    .firstOrNull { !it.isAvailable }
                    ?.let { "${it.name}: ${it.detail}${it.installHint?.let { h -> " ($h)" }.orEmpty()}" }
                    ?: "Could not open the player overlay window (${diag.summary})."
                com.lagradost.common.logging.AppLogger.e("Player:Web", "Native overlay unavailable: $detailedError")
                nativeOverlayUnavailable = true
                closeWebView()
                currentOnPresentationReady()
                currentOnPresentationPainted()
                currentOnPlaybackError(detailedError)
            }
            renderWindow
        },
        onVideoWindowClosing = ::closeWebView,
        withVideoWindow = webViewSession::ifCurrent,
        onPreInitialize = { handle, _, _, _ ->
            check(webViewSession.isCurrent()) { "Playback window closed during initialization." }
            webViewSession.ifCurrent { NativePlayerBridge.syncUiScale(globalUiScale) }
            PlayerConfig.applyPreInitOptions(handle, MpvLibrary.INSTANCE)
        },
        onPostInitialize = { handle ->
            if (webViewSession.isCurrent()) currentHandleValue = com.sun.jna.Pointer.nativeValue(handle)
        },
        videoRenderer = { videoCanvas, _ ->
            DisposableEffect(videoCanvas) {
                val syncLayout = {
                    webViewSession.ifCurrent { NativePlayerBridge.resizeWebViewForComponent(videoCanvas) }
                }
                val componentListener = object : ComponentAdapter() {
                    override fun componentResized(e: ComponentEvent) {
                        syncLayout()
                    }

                    override fun componentMoved(e: ComponentEvent) {
                        syncLayout()
                    }

                    override fun componentShown(e: ComponentEvent) {
                        syncLayout()
                    }
                }
                val propertyListener = java.beans.PropertyChangeListener { evt ->
                    if (evt.propertyName == "graphicsConfiguration") {
                        syncLayout()
                    }
                }
                var attachedAncestor: java.awt.Window? = null
                val ancestorWindowStateListener = java.awt.event.WindowStateListener { syncLayout() }
                val attachAncestor = {
                    val next = javax.swing.SwingUtilities.getWindowAncestor(videoCanvas)
                    if (next !== attachedAncestor) {
                        attachedAncestor?.removeComponentListener(componentListener)
                        attachedAncestor?.removeWindowStateListener(ancestorWindowStateListener)
                        attachedAncestor = next
                        next?.addComponentListener(componentListener)
                        next?.addWindowStateListener(ancestorWindowStateListener)
                    }
                }
                val hierarchyListener = java.awt.event.HierarchyListener { evt ->
                    if ((evt.changeFlags and java.awt.event.HierarchyEvent.PARENT_CHANGED.toLong()) != 0L ||
                        (evt.changeFlags and java.awt.event.HierarchyEvent.SHOWING_CHANGED.toLong()) != 0L
                    ) {
                        attachAncestor()
                        syncLayout()
                    }
                }
                videoCanvas.addComponentListener(componentListener)
                videoCanvas.addPropertyChangeListener("graphicsConfiguration", propertyListener)
                videoCanvas.addHierarchyListener(hierarchyListener)
                attachAncestor()
                syncLayout()
                onDispose {
                    attachedAncestor?.removeComponentListener(componentListener)
                    attachedAncestor?.removeWindowStateListener(ancestorWindowStateListener)
                    videoCanvas.removeHierarchyListener(hierarchyListener)
                    videoCanvas.removeComponentListener(componentListener)
                    videoCanvas.removePropertyChangeListener("graphicsConfiguration", propertyListener)

                    videoCanvas.isVisible = false
                    if (com.lagradost.cloudstream3.desktop.ui.PipState.isPipMode.value) {
                        com.lagradost.cloudstream3.desktop.ui.PipState.setPipMode(false)
                    }
                    if (com.lagradost.common.platform.PlatformPaths.currentOS != com.lagradost.common.platform.PlatformPaths.OS.LINUX) {
                        closeWebView()
                    }
                }
            }

            if (nativeOverlayUnavailable) {
                SideEffect {
                    videoCanvas.isVisible = false
                    videoCanvas.bounds = java.awt.Rectangle(0, 0, 0, 0)
                }
            } else {
                SwingPanel(
                    background = androidx.compose.ui.graphics.Color.Black,
                    factory = { videoCanvas },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        },
    )
}
