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
import java.awt.event.*
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

private val playerObjectMapper = jacksonObjectMapper()

private val EMPTY_LIST_FLOW = flowOf(emptyList<Nothing>())
private val FALSE_FLOW = flowOf(false)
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

    var isUiReady by remember { mutableStateOf(false) }
    var playbackReady by remember(currentEpisodeId, reloadKey, link?.url) { mutableStateOf(false) }
    var currentHandleValue by remember { mutableStateOf(0L) }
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
    var subtitleSettingsVersion by remember { mutableStateOf(0L) }
    var activeSubtitleOverrideEnabled by remember {
        mutableStateOf(
            com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(
                PlayerConfig.PREF_ENABLE_SUB_OVERRIDE,
            ) ?: true,
        )
    }

    LaunchedEffect(playerState) {
        com.lagradost.common.storage.DesktopDataStore.keyUpdates.collect { key ->
            if (key.startsWith("player_sub_") || key == PlayerConfig.PREF_ENABLE_SUB_OVERRIDE) {
                when (key) {
                    PlayerConfig.PREF_ENABLE_SUB_OVERRIDE -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(key) ?: true
                        activeSubtitleOverrideEnabled = v
                        playerState?.setSubtitleOverrideEnabled(v)
                    }
                    PlayerConfig.PREF_SUB_COLOR -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<String>(key) ?: "#FFFFFF"
                        playerState?.setMpvProperty("sub-color", v)
                    }
                    PlayerConfig.PREF_SUB_SIZE -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<String>(key) ?: "45"
                        playerState?.setMpvProperty("sub-font-size", v)
                    }
                    PlayerConfig.PREF_SUB_FONT -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<String>(key)
                        playerState?.setSubtitleFont(v)
                    }
                    PlayerConfig.PREF_SUB_BG -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<String>(key) ?: "#00000000"
                        playerState?.setSubtitleBackground(v)
                    }
                    PlayerConfig.PREF_SUB_BORDER_COLOR -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<String>(key) ?: "#000000"
                        playerState?.setMpvProperty("sub-border-color", v)
                    }
                    PlayerConfig.PREF_SUB_BORDER_SIZE -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<String>(key) ?: "3"
                        playerState?.setMpvProperty("sub-border-size", v)
                    }
                    PlayerConfig.PREF_SUB_SHADOW_COLOR -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<String>(key) ?: "#00000000"
                        playerState?.setMpvProperty("sub-shadow-color", v)
                    }
                    PlayerConfig.PREF_SUB_SHADOW_OFFSET -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<String>(key) ?: "0"
                        playerState?.setMpvProperty("sub-shadow-offset", v)
                    }
                    PlayerConfig.PREF_SUB_BLUR -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<String>(key) ?: "0"
                        playerState?.setMpvProperty("sub-blur", v)
                    }
                    PlayerConfig.PREF_SUB_BOLD -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<String>(key) ?: "no"
                        playerState?.setMpvProperty("sub-bold", v)
                    }
                    PlayerConfig.PREF_SUB_ITALIC -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<String>(key) ?: "no"
                        playerState?.setMpvProperty("sub-italic", v)
                    }
                    PlayerConfig.PREF_SUB_POS -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<String>(key) ?: "100"
                        playerState?.setSubtitlePosition(v.toIntOrNull() ?: 100)
                    }
                    PlayerConfig.PREF_SUB_REMOVE_CAPTIONS -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(key) ?: false
                        playerState?.setSubFilterSdh(v)
                    }
                    PlayerConfig.PREF_SUB_REMOVE_BLOAT -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(key) ?: true
                        playerState?.setSubFilterBloat(v)
                    }
                    PlayerConfig.PREF_SUB_UPPERCASE -> {
                        val v = com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(key) ?: false
                        playerState?.setSubUppercase(v)
                    }
                }
                subtitleSettingsVersion++
            }
        }
    }

    var hasAutoSelectedQuality by remember(link) { mutableStateOf(false) }

    val trickplayEngine = remember(link) {
        if (link != null) DesktopTrickplayEngine(scope) else null
    }
    val currentTrickplayEngine by rememberUpdatedState(trickplayEngine)

    LaunchedEffect(trickplayEngine, link, title) {
        if (trickplayEngine != null && link != null) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val validated = com.lagradost.player.impl.PlayerLinkHandler.validate(link, title).getOrNull()
                    val targetUrl = validated?.url ?: link.url
                    val targetHeaders = validated?.headers ?: link.headers
                    trickplayEngine.start(targetUrl, targetHeaders)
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

    val autoFetchedSubtitles by (playerState?.autoFetchedSubtitles ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList())).collectAsState(emptyList())
    val autoFetchedSubtitleTracks = remember(autoFetchedSubtitles) {
        autoFetchedSubtitles.map { LazyTrackPayload(it.url, it.name, it.language) }
    }
    LaunchedEffect(title, parentId, currentSeasonNumber, currentEpisodeNumber, episodes, currentEpisodeId, isUiReady) {
        if (!isUiReady) return@LaunchedEffect
        val ep = episodes.find { it.data == currentEpisodeId }
        val s = currentSeasonNumber ?: ep?.season
        val e = currentEpisodeNumber ?: ep?.episode
        playerState?.autoFetchSubtitles(
            title = title,
            parentId = parentId,
            season = s,
            episode = e,
            year = year,
            imdbId = resolvedImdbId,
        )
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
    val probingArtwork = remember(heroTitle, probingShowKey, resolvedBackdropCandidates, probingLogoCandidates, parentId) {
        ProbingArtwork(
            showKey = probingShowKey?.takeIf { it.isNotBlank() } ?: parentId ?: heroTitle,
            title = heroTitle,
            backdropCandidates = resolvedBackdropCandidates,
            logoCandidates = probingLogoCandidates,
        )
    }

    fun buildAndPostSyncState(
        snapshotLinks: List<com.lagradost.cloudstream3.utils.ExtractorLink> = links,
        snapshotCurrentLinkIndex: Int = currentLinkIndex,
        snapshotFailedLinks: Map<Int, String> = failedLinks,
        snapshotIsProbing: Boolean = isProbing,
        snapshotIsScraping: Boolean = isScraping,
        snapshotEpisodes: List<com.lagradost.cloudstream3.Episode> = episodes,
        snapshotCurrentEpisodeId: String? = currentEpisodeId,
        snapshotCurrentEpisodeNumber: Int? = currentEpisodeNumber,
        snapshotCurrentSeasonNumber: Int? = currentSeasonNumber,
        snapshotHistoryLookup: com.lagradost.cloudstream3.desktop.ui.screens.details.EpisodeHistoryLookup = episodeHistoryLookup,
        snapshotAudioTracks: List<com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState.VideoTrack> = audioTracks,
        snapshotSubtitleTracks: List<com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState.VideoTrack> = subtitleTracks,
        snapshotVideoTracks: List<com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState.VideoTrack> = videoTracks,
        snapshotProxyAudioTracks: List<com.lagradost.player.impl.proxy.ProxyTrack> = proxyAudioTracks,
        snapshotProxySubtitleTracks: List<com.lagradost.player.impl.proxy.ProxyTrack> = proxySubtitleTracks,
        snapshotProxyVideoTracks: List<com.lagradost.player.impl.proxy.ProxyTrack> = proxyVideoTracks,
        snapshotAutoFetchedSubtitleTracks: List<LazyTrackPayload> = autoFetchedSubtitleTracks,
        snapshotActiveShader: String? = activeShader,
        snapshotActiveLazyVideoUrl: String? = activeLazyVideoTrackUrl,
        snapshotActiveLazyAudioUrl: String? = activeLazyAudioTrackUrl,
        snapshotResolution: String? = resolution,
        snapshotActiveSubOverride: Boolean = activeSubtitleOverrideEnabled,
        snapshotChapters: List<com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState.Chapter> = chapters,
        snapshotCurrentChapterIndex: Int = currentChapterIndex,
        snapshotActiveSkipInterval: com.lagradost.cloudstream3.desktop.player.skip.SkipInterval? = activeSkipInterval,
        snapshotSkipIntervals: List<com.lagradost.cloudstream3.desktop.player.skip.SkipInterval> = skipIntervals,
        snapshotLiveFileSize: Long = liveFileSize,
        snapshotIsAudioOnlyStream: Boolean = isAudioOnlyStream,
        snapshotIsAudioMode: Boolean = isAudioMode,
        snapshotIsExhausted: Boolean = isExhausted,
        snapshotExhaustionReason: String? = exhaustionReason,
        snapshotExhaustionDiagnostics: String? = exhaustionDiagnostics,
    ) {
        try {
            val payload = PlayerSyncStateBuilder.buildMetadataUpdatePayload(
                plot = plot,
                year = year,
                tags = tags,
                contentRating = contentRating,
                rating = rating,
                isProbing = snapshotIsProbing,
                isScraping = snapshotIsScraping,
                backdropUrl = backdropUrl,
                probingArtwork = probingArtwork,
                logoUrl = logoUrl,
                currentLinkIndex = snapshotCurrentLinkIndex,
                failedLinks = snapshotFailedLinks,
                links = snapshotLinks,
                liveFileSize = snapshotLiveFileSize,
                providerName = providerName,
                episodes = snapshotEpisodes,
                currentEpisodeId = snapshotCurrentEpisodeId,
                currentEpisodeNumber = snapshotCurrentEpisodeNumber,
                currentSeasonNumber = snapshotCurrentSeasonNumber,
                seriesPosterUrl = seriesPosterUrl,
                episodeHistoryLookup = snapshotHistoryLookup,
                audioTracks = snapshotAudioTracks,
                subtitleTracks = snapshotSubtitleTracks,
                videoTracks = snapshotVideoTracks,
                proxyAudioTracks = snapshotProxyAudioTracks,
                proxySubtitleTracks = snapshotProxySubtitleTracks,
                proxyVideoTracks = snapshotProxyVideoTracks,
                autoFetchedSubtitleTracks = snapshotAutoFetchedSubtitleTracks,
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
                isExhausted = snapshotIsExhausted,
                exhaustionReason = snapshotExhaustionReason,
                exhaustionDiagnostics = snapshotExhaustionDiagnostics,
                resolvedImdbId = resolvedImdbId,
                imdbScore = imdbScore,
                tmdbScore = tmdbScore,
                anilistScore = anilistScore,
                episodeScore = episodeScore,
                episodeRatingSource = episodeRatingSource,
            )

            val json = playerObjectMapper.writeValueAsString(payload)
            webViewSession.ifCurrent { NativePlayerBridge.postMessage(json) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            com.lagradost.common.logging.AppLogger.e("pushSyncStateToWebView error: ${e.message}")
        }
    }

    fun pushSyncStateToWebView() {
        buildAndPostSyncState()
    }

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
    LaunchedEffect(isUiReady, isLoading, links, currentLinkIndex, episodes, currentEpisodeId, currentEpisodeNumber, currentSeasonNumber, audioTracks, subtitleTracks, videoTracks, chapters, currentChapterIndex, proxyAudioTracks, proxySubtitleTracks, proxyVideoTracks, autoFetchedSubtitleTracks, loadingStatusText, isProbing, isScraping, failedLinks, backdropUrl, probingArtwork, logoUrl, title, activeShader, activeLazyVideoTrackUrl, activeLazyAudioTrackUrl, activeSkipInterval, skipIntervals, resolution, liveFileSize, plot, year, tags, contentRating, rating, imdbScore, tmdbScore, anilistScore, episodeScore, episodeRatingSource, activeSubtitleOverrideEnabled, subtitleSettingsVersion, isLive, isAudioOnlyStream, isAudioMode, actors, isAnime, isExhausted, exhaustionReason, exhaustionDiagnostics, watchHistoryList) {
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
            lastSyncPriorityKey = priorityKey
            if (!isPriorityChange && isScraping && !isExhausted) {
                val minCadenceMs = if (links.size > 24) 550L else 220L
                val elapsed = System.currentTimeMillis() - lastSyncPushAtMs
                if (elapsed < minCadenceMs) {
                    kotlinx.coroutines.delay(minCadenceMs - elapsed)
                }
            }
            val snapLinks = links
            val snapCurrentLinkIndex = currentLinkIndex
            val snapFailedLinks = failedLinks
            val snapIsProbing = isProbing
            val snapIsScraping = isScraping
            val snapEpisodes = episodes
            val snapCurrentEpisodeId = currentEpisodeId
            val snapCurrentEpisodeNumber = currentEpisodeNumber
            val snapCurrentSeasonNumber = currentSeasonNumber
            val snapHistoryLookup = episodeHistoryLookup
            val snapAudioTracks = audioTracks
            val snapSubtitleTracks = subtitleTracks
            val snapVideoTracks = videoTracks
            val snapProxyAudioTracks = proxyAudioTracks
            val snapProxySubtitleTracks = proxySubtitleTracks
            val snapProxyVideoTracks = proxyVideoTracks
            val snapAutoFetchedSubTracks = autoFetchedSubtitleTracks
            val snapActiveShader = activeShader
            val snapActiveLazyVideoUrl = activeLazyVideoTrackUrl
            val snapActiveLazyAudioUrl = activeLazyAudioTrackUrl
            val snapResolution = resolution
            val snapActiveSubOverride = activeSubtitleOverrideEnabled
            val snapChapters = chapters
            val snapCurrentChapterIndex = currentChapterIndex
            val snapActiveSkipInterval = activeSkipInterval
            val snapSkipIntervals = skipIntervals
            val snapLiveFileSize = liveFileSize
            val snapIsAudioOnlyStream = isAudioOnlyStream
            val snapIsAudioMode = isAudioMode
            val snapIsExhausted = isExhausted
            val snapExhaustionReason = exhaustionReason
            val snapExhaustionDiagnostics = exhaustionDiagnostics
            lastSyncPushAtMs = System.currentTimeMillis()
            withContext(Dispatchers.Default) {
                buildAndPostSyncState(
                    snapshotLinks = snapLinks,
                    snapshotCurrentLinkIndex = snapCurrentLinkIndex,
                    snapshotFailedLinks = snapFailedLinks,
                    snapshotIsProbing = snapIsProbing,
                    snapshotIsScraping = snapIsScraping,
                    snapshotEpisodes = snapEpisodes,
                    snapshotCurrentEpisodeId = snapCurrentEpisodeId,
                    snapshotCurrentEpisodeNumber = snapCurrentEpisodeNumber,
                    snapshotCurrentSeasonNumber = snapCurrentSeasonNumber,
                    snapshotHistoryLookup = snapHistoryLookup,
                    snapshotAudioTracks = snapAudioTracks,
                    snapshotSubtitleTracks = snapSubtitleTracks,
                    snapshotVideoTracks = snapVideoTracks,
                    snapshotProxyAudioTracks = snapProxyAudioTracks,
                    snapshotProxySubtitleTracks = snapProxySubtitleTracks,
                    snapshotProxyVideoTracks = snapProxyVideoTracks,
                    snapshotAutoFetchedSubtitleTracks = snapAutoFetchedSubTracks,
                    snapshotActiveShader = snapActiveShader,
                    snapshotActiveLazyVideoUrl = snapActiveLazyVideoUrl,
                    snapshotActiveLazyAudioUrl = snapActiveLazyAudioUrl,
                    snapshotResolution = snapResolution,
                    snapshotActiveSubOverride = snapActiveSubOverride,
                    snapshotChapters = snapChapters,
                    snapshotCurrentChapterIndex = snapCurrentChapterIndex,
                    snapshotActiveSkipInterval = snapActiveSkipInterval,
                    snapshotSkipIntervals = snapSkipIntervals,
                    snapshotLiveFileSize = snapLiveFileSize,
                    snapshotIsAudioOnlyStream = snapIsAudioOnlyStream,
                    snapshotIsAudioMode = snapIsAudioMode,
                    snapshotIsExhausted = snapIsExhausted,
                    snapshotExhaustionReason = snapExhaustionReason,
                    snapshotExhaustionDiagnostics = snapExhaustionDiagnostics,
                )
            }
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
    LaunchedEffect(isUiReady, p2pTelemetry) {
        if (isUiReady) {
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
        if (isUiReady && playerState?.getNativeHandleValue() != null) {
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
            getAutoFetchedSubtitleTracks = { autoFetchedSubtitleTracks },
            getTrickplayEngine = { currentTrickplayEngine },
            pushMetadataToWebView = ::pushMetadataToWebView,
            pushSyncStateToWebView = ::pushSyncStateToWebView,
            onUiReady = {
                webViewTiming.ready()
                isUiReady = true
                pushMetadataToWebView()
                pushSyncStateToWebView()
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
            onEpisodeChange = onEpisodeChange,
            onNextEpisode = onNextEpisode,
            onCancelCountdown = onCancelCountdown,
            onReplayEpisode = onReplayEpisode,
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
                    val activeEpisode = episodes.find { it.data == currentEpisodeId }
                    val subtitle = activeEpisode?.let { episode ->
                        val name = episode.name?.takeIf(String::isNotBlank) ?: "Episode ${episode.episode}"
                        "S${episode.season ?: 1}:E${episode.episode} • $name"
                    }.orEmpty()
                    val page = withContext(Dispatchers.IO) {
                        PlayerWebViewPage.prepare(probingArtwork, subtitle, accentColorHex, accentColorRgb)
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
                closeWebView()
                AppToastManager.showError("Could not open the playback window. Try opening it again.")
                currentOnCloseRequest()
            }
            renderWindow
        },
        onVideoWindowClosing = ::closeWebView,
        withVideoWindow = webViewSession::ifCurrent,
        onPreInitialize = { handle, _, _, _ ->
            check(webViewSession.isCurrent()) { "Playback window closed during initialization." }
            webViewSession.ifCurrent { NativePlayerBridge.syncUiScale(globalUiScale) }
            val voDriver = PlayerConfig.resolveEffectiveVoDriver()
            MpvLibrary.INSTANCE.mpv_set_option_string(handle, "vo", voDriver)
            val gpuApi = com.lagradost.common.storage.DesktopDataStore.getKey<String>(PlayerConfig.PREF_GPU_API) ?: "d3d11"
            MpvLibrary.INSTANCE.mpv_set_option_string(handle, "gpu-api", gpuApi)

            val delaySec = com.lagradost.common.storage.DesktopDataStore.getKey<Float>(PlayerConfig.PREF_AUDIO_DELAY) ?: 0f
            MpvLibrary.INSTANCE.mpv_set_option_string(handle, "audio-delay", delaySec.toString())

            val audioMax = com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_AUDIO_VOLUME_MAX) ?: false
            if (audioMax) {
                MpvLibrary.INSTANCE.mpv_set_option_string(handle, "volume-max", "200")
            }
        },
        onPostInitialize = { handle ->
            if (webViewSession.isCurrent()) currentHandleValue = com.sun.jna.Pointer.nativeValue(handle)
        },
        videoRenderer = { videoCanvas, _ ->
            DisposableEffect(videoCanvas) {
                val componentListener = object : ComponentAdapter() {
                    override fun componentResized(e: ComponentEvent) {
                        webViewSession.ifCurrent { NativePlayerBridge.resizeWebViewForComponent(e.component) }
                    }

                    override fun componentMoved(e: ComponentEvent) {
                        webViewSession.ifCurrent { NativePlayerBridge.resizeWebViewForComponent(e.component) }
                    }
                }
                val propertyListener = java.beans.PropertyChangeListener { evt ->
                    if (evt.propertyName == "graphicsConfiguration") {
                        webViewSession.ifCurrent { NativePlayerBridge.resizeWebViewForComponent(videoCanvas) }
                    }
                }
                videoCanvas.addComponentListener(componentListener)
                videoCanvas.addPropertyChangeListener("graphicsConfiguration", propertyListener)
                webViewSession.ifCurrent { NativePlayerBridge.resizeWebViewForComponent(videoCanvas) }
                onDispose {
                    videoCanvas.removeComponentListener(componentListener)
                    videoCanvas.removePropertyChangeListener("graphicsConfiguration", propertyListener)

                    videoCanvas.isVisible = false
                    if (com.lagradost.cloudstream3.desktop.ui.PipState.isPipMode.value) {
                        com.lagradost.cloudstream3.desktop.ui.PipState.setPipMode(false)
                    }
                    closeWebView()
                }
            }

            SwingPanel(
                background = androidx.compose.ui.graphics.Color.Black,
                factory = { videoCanvas },
                modifier = Modifier.fillMaxSize(),
            )
        },
    )
}
