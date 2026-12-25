package com.lagradost.cloudstream3.desktop.player.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.player.MpvGlRenderBridge
import com.lagradost.cloudstream3.desktop.player.BaseMpvPlayer
import com.lagradost.cloudstream3.desktop.player.DesktopTrickplayEngine
import com.lagradost.cloudstream3.desktop.player.MpvLibrary
import com.lagradost.cloudstream3.desktop.player.PlayerConfig
import com.lagradost.cloudstream3.desktop.player.QualityDataHelper
import com.lagradost.cloudstream3.desktop.player.skip.SkipInterval
import com.lagradost.cloudstream3.desktop.ui.LocalComposeWindow
import com.lagradost.cloudstream3.desktop.ui.PipState
import com.lagradost.cloudstream3.desktop.ui.components.PlayerShortcutsModal
import com.lagradost.cloudstream3.desktop.ui.screens.details.EpisodeHistoryLookup
import com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler
import com.lagradost.cloudstream3.desktop.utils.ImageUtils
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.WatchHistory
import com.lagradost.player.impl.PlayerLinkHandler
import com.lagradost.player.impl.proxy.LocalStreamProxyState
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.BackendTexture
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.DirectContext
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.SurfaceOrigin
import org.jetbrains.skiko.SkiaLayer
import java.awt.Component
import java.awt.Container
import java.util.Base64
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

private const val GL_TEXTURE_2D = 0x0DE1
private const val GL_RGBA8 = 0x8058

private val EMPTY_LIST_FLOW = flowOf(emptyList<Nothing>())
private val EMPTY_SKIP_LIST_FLOW = flowOf(emptyList<SkipInterval>())
private val FALSE_FLOW = flowOf(false)
private val MINUS_ONE_FLOW = flowOf(-1)
private val ZERO_LONG_FLOW = flowOf(0L)
private val EMPTY_STRING_FLOW = flowOf("")
private val NULL_STRING_FLOW = flowOf<String?>(null)
private val NONE_SHADER_FLOW = flowOf("None")
private val NULL_SKIP_FLOW = flowOf<SkipInterval?>(null)
private val ONE_FLOAT_FLOW = flowOf(1.0f)
private val HUNDRED_FLOAT_FLOW = flowOf(100f)

private val ASPECT_LABELS = mapOf(
    "original" to "Fit",
    "fill" to "Fill",
    "stretch" to "Stretch",
    "16:9" to "16:9",
    "4:3" to "4:3",
)

private fun formatBytesCompact(bytes: Long): String {
    if (bytes <= 0L) return ""
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, "%.2f GB", mb / 1024.0)
    } else {
        String.format(Locale.US, "%.0f MB", mb)
    }
}

private fun findSkiaLayer(root: Component?): SkiaLayer? {
    if (root == null) return null
    if (root is SkiaLayer) return root
    if (root is Container) {
        for (child in root.components) {
            findSkiaLayer(child)?.let { return it }
        }
    }
    return null
}

private object SkikoLinuxSurfaceAccess {
    private val hardwareLayerCls by lazy { runCatching { Class.forName("org.jetbrains.skiko.HardwareLayer") }.getOrNull() }
    private val surfaceCls by lazy { runCatching { Class.forName("org.jetbrains.skiko.LinuxDrawingSurface") }.getOrNull() }
    private val helperCls by lazy { runCatching { Class.forName("org.jetbrains.skiko.AWTLinuxDrawingSurfaceKt") }.getOrNull() }
    private val lockMethod by lazy {
        val hw = hardwareLayerCls ?: return@lazy null
        runCatching { helperCls?.getMethod("lockLinuxDrawingSurface", hw) }.getOrNull()
    }
    private val unlockMethod by lazy {
        val s = surfaceCls ?: return@lazy null
        runCatching { helperCls?.getMethod("unlockLinuxDrawingSurface", s) }.getOrNull()
    }
    private val getDisplayMethod by lazy { runCatching { surfaceCls?.getMethod("getDisplay") }.getOrNull() }
    private val getWindowMethod by lazy { runCatching { surfaceCls?.getMethod("getWindow") }.getOrNull() }
    private val getBackedLayerMethod by lazy { runCatching { SkiaLayer::class.java.getMethod("getBackedLayer\$skiko") }.getOrNull() }
    private val getRedrawerMethod by lazy { runCatching { SkiaLayer::class.java.getMethod("getRedrawer\$skiko") }.getOrNull() }

    fun getBackedLayer(skiaLayer: SkiaLayer): Component? =
        runCatching { getBackedLayerMethod?.invoke(skiaLayer) as? Component }.getOrNull()

    fun getRedrawer(skiaLayer: SkiaLayer): Any? =
        runCatching { getRedrawerMethod?.invoke(skiaLayer) }.getOrNull()

    fun withLockedSurface(backedLayer: Component, action: (displayPtr: Long, window: Long) -> Boolean): Boolean {
        val lock = lockMethod ?: return false
        val unlock = unlockMethod ?: return false
        val getDisplay = getDisplayMethod ?: return false
        val getWindow = getWindowMethod ?: return false
        val surface = runCatching { lock.invoke(null, backedLayer) }.getOrNull() ?: return false
        return try {
            val dpy = (getDisplay.invoke(surface) as? Long) ?: return false
            val win = (getWindow.invoke(surface) as? Long) ?: return false
            action(dpy, win)
        } finally {
            runCatching { unlock.invoke(null, surface) }
        }
    }
}

private data class SkiaGlContextSnapshot(
    val directContext: DirectContext,
    val redrawerHash: Int,
    /** Pointer to Skiko's heap-allocated GLXContext box (GLXContext*). */
    val glxContextPtr: Long,
    val backedLayer: Component?,
)

private fun extractSkiaGlContext(skiaLayer: SkiaLayer?): SkiaGlContextSnapshot? {
    if (skiaLayer == null) return null
    return runCatching {
        val redrawer = SkikoLinuxSurfaceAccess.getRedrawer(skiaLayer) ?: return null
        val handlerField = generateSequence<Class<*>>(redrawer.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("contextHandler") }.getOrNull() }
            .firstOrNull() ?: return null
        handlerField.isAccessible = true
        val handler = handlerField.get(redrawer) ?: return null
        val ctxField = generateSequence<Class<*>>(handler.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("context") }.getOrNull() }
            .firstOrNull() ?: return null
        ctxField.isAccessible = true
        val directCtx = ctxField.get(handler) as? DirectContext ?: return null
        val glxCtxPtr = runCatching {
            val f = redrawer.javaClass.getDeclaredField("context")
            f.isAccessible = true
            f.getLong(redrawer)
        }.getOrDefault(0L)
        SkiaGlContextSnapshot(
            directContext = directCtx,
            redrawerHash = System.identityHashCode(redrawer),
            glxContextPtr = glxCtxPtr,
            backedLayer = SkikoLinuxSurfaceAccess.getBackedLayer(skiaLayer),
        )
    }.onFailure {
        AppLogger.w("ComposeLinuxGlPlayer", "Failed to read Skia DirectContext: ${it.message}")
    }.getOrNull()
}

private fun withSkiaGlContext(
    snap: SkiaGlContextSnapshot,
    glBridge: MpvGlRenderBridge,
    block: () -> Unit,
): Boolean {
    val backedLayer = snap.backedLayer ?: return false
    if (!backedLayer.isDisplayable || snap.glxContextPtr == 0L) return false
    return SkikoLinuxSurfaceAccess.withLockedSurface(backedLayer) { displayPtr, window ->
        glBridge.withGlContext(displayPtr, window, snap.glxContextPtr, block)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ComposeLinuxGlPlayer(
    effectState: ComposePlayerEffectState,
    modifier: Modifier = Modifier.fillMaxSize(),
    link: ExtractorLink?,
    title: String? = null,
    seriesPosterUrl: String? = null,
    plot: String? = null,
    year: Int? = null,
    tags: List<String>? = null,
    contentRating: String? = null,
    rating: Double? = null,
    imdbScore: Double? = null,
    tmdbScore: Double? = null,
    anilistScore: Double? = null,
    isAnime: Boolean = false,
    providerName: String? = null,
    liveFileSize: Long = 0L,
    resolvedImdbId: String? = null,
    subtitles: List<SubtitleFile> = emptyList(),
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
    onSkipScraping: (() -> Unit)? = null,
    onFullscreenToggle: (() -> Unit)? = null,
    playerState: PlayerState? = null,
    links: List<ExtractorLink> = emptyList(),
    currentLinkIndex: Int = 0,
    episodes: List<Episode> = emptyList(),
    currentEpisodeId: String? = null,
    currentEpisodeNumber: Int? = null,
    currentSeasonNumber: Int? = null,
    isLoading: Boolean = false,
    loadingStatusText: String? = null,
    isProbing: Boolean = false,
    isScraping: Boolean = false,
    failedLinks: Map<Int, String> = emptyMap(),
    backdropUrl: String? = null,
    logoUrl: String? = null,
    onLinkChange: ((String) -> Unit)? = null,
    onEpisodeChange: ((String) -> Unit)? = null,
    onNextEpisode: (() -> Unit)? = null,
    onCancelCountdown: (() -> Unit)? = null,
    onReplayEpisode: (() -> Unit)? = null,
    onUserInteraction: (() -> Unit)? = null,
    onContinueFromInactivity: (() -> Unit)? = null,
    isLive: Boolean = false,
    isExiting: Boolean = false,
    isExhausted: Boolean = false,
    exhaustionReason: String? = null,
    exhaustionDiagnostics: String? = null,
    reloadKey: Int = 0,
    onRetryPlayback: (() -> Unit)? = null,
    onNativeOverlayAvailableChanged: ((available: Boolean) -> Unit)? = null,
    parentId: String? = null,
    actors: List<ActorData> = emptyList(),
) {
    val scope = rememberCoroutineScope()
    val window = LocalComposeWindow.current
    val hazeState = remember { HazeState() }
    val focusRequester = remember { FocusRequester() }
    val skiaLayer = remember(window) { findSkiaLayer(window) }

    val buttonShapeStyle by AppearanceConfig.buttonShapeStyle.collectAsState()
    val antiSpoilerEnabled by AppearanceConfig.antiSpoilerEnabled.collectAsState()
    val isPipMode by PipState.isPipMode.collectAsState()
    val btnRadius = ComposePlayerTokens.buttonRadius(buttonShapeStyle)
    val btnShape = remember(btnRadius) { RoundedCornerShape(btnRadius) }

    val closePlayer: () -> Unit = {
        if (PipState.isPipMode.value) PipState.setPipMode(false)
        onCloseRequest()
    }
    DisposableEffect(Unit) {
        onDispose {
            if (PipState.isPipMode.value) PipState.setPipMode(false)
        }
    }

    val positionMs by (playerState?.positionMs ?: ZERO_LONG_FLOW).collectAsState(0L)
    val durationMs by (playerState?.durationMs ?: ZERO_LONG_FLOW).collectAsState(0L)
    val bufferMs by (playerState?.bufferMs ?: ZERO_LONG_FLOW).collectAsState(0L)
    val isPaused by (playerState?.isPaused ?: FALSE_FLOW).collectAsState(false)
    val isBuffering by (playerState?.isBuffering ?: FALSE_FLOW).collectAsState(false)
    val volume by (playerState?.volume ?: HUNDRED_FLOAT_FLOW).collectAsState(100f)
    val isMuted by (playerState?.isMuted ?: FALSE_FLOW).collectAsState(false)
    val playbackSpeed by (playerState?.playbackSpeed ?: ONE_FLOAT_FLOW).collectAsState(1.0f)
    val subtitleDelayMs by (playerState?.subtitleDelayMs ?: ZERO_LONG_FLOW).collectAsState(0L)
    val audioTracks by (playerState?.audioTracks ?: EMPTY_LIST_FLOW).collectAsState(emptyList())
    val subtitleTracks by (playerState?.subtitleTracks ?: EMPTY_LIST_FLOW).collectAsState(emptyList())
    val videoTracks by (playerState?.videoTracks ?: EMPTY_LIST_FLOW).collectAsState(emptyList())
    val proxyAudioTracks by LocalStreamProxyState.lazyAudioTracks.collectAsState()
    val proxySubtitleTracks by LocalStreamProxyState.lazySubtitleTracks.collectAsState()
    val proxyVideoTracks by LocalStreamProxyState.lazyVideoTracks.collectAsState()
    val activeLazyVideoTrackUrl by (playerState?.activeLazyVideoTrackUrl ?: NULL_STRING_FLOW).collectAsState(null)
    val activeLazyAudioTrackUrl by (playerState?.activeLazyAudioTrackUrl ?: NULL_STRING_FLOW).collectAsState(null)
    val autoFetchedSubtitles by (playerState?.autoFetchedSubtitles ?: EMPTY_LIST_FLOW).collectAsState(emptyList())
    val chapters by (playerState?.chapters ?: EMPTY_LIST_FLOW).collectAsState(emptyList())
    val currentChapterIndex by (playerState?.currentChapterIndex ?: MINUS_ONE_FLOW).collectAsState(-1)
    val skipIntervals by (playerState?.skipIntervals ?: EMPTY_SKIP_LIST_FLOW).collectAsState(emptyList())
    val activeSkipInterval by (playerState?.activeSkipInterval ?: NULL_SKIP_FLOW).collectAsState(null)
    val showStats by (playerState?.showStats ?: FALSE_FLOW).collectAsState(false)
    val videoCodec by (playerState?.videoCodec ?: EMPTY_STRING_FLOW).collectAsState("")
    val audioCodec by (playerState?.audioCodec ?: EMPTY_STRING_FLOW).collectAsState("")
    val hwdecCurrent by (playerState?.hwdecCurrent ?: EMPTY_STRING_FLOW).collectAsState("")
    val resolution by (playerState?.resolution ?: EMPTY_STRING_FLOW).collectAsState("")
    val droppedFrames by (playerState?.droppedFrames ?: ZERO_LONG_FLOW).collectAsState(0L)
    val videoBitrate by (playerState?.videoBitrate ?: ZERO_LONG_FLOW).collectAsState(0L)
    val audioBitrate by (playerState?.audioBitrate ?: ZERO_LONG_FLOW).collectAsState(0L)
    val stateFileSize by (playerState?.fileSize ?: ZERO_LONG_FLOW).collectAsState(0L)
    val fpsFlow by (playerState?.fps ?: flowOf(0.0)).collectAsState(0.0)
    val isInterpolationEnabled by (playerState?.isInterpolationEnabled ?: FALSE_FLOW).collectAsState(false)
    val activeShader by (playerState?.activeShader ?: NONE_SHADER_FLOW).collectAsState("None")
    val stateToast by (playerState?.toastMessage ?: NULL_STRING_FLOW).collectAsState(null)

    val currentOnPresentationReady by rememberUpdatedState(onPresentationReady)
    val currentOnPresentationPainted by rememberUpdatedState(onPresentationPainted)
    val currentOnNativeOverlayAvailable by rememberUpdatedState(onNativeOverlayAvailableChanged)

    var showClock by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_SHOW_CLOCK) ?: true) }
    var showEndTime by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_SHOW_END_TIME) ?: true) }
    var showServerQuality by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_SHOW_SERVER_QUALITY) ?: true) }
    var playerTheme by remember { mutableStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_PLAYER_UI_THEME) ?: "modern_default") }
    var userBaseSubPos by remember { mutableIntStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_SUB_POS)?.toIntOrNull()?.coerceIn(0, 100) ?: 100) }
    var pauseInfoMode by remember { mutableStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_PAUSE_INFO_MODE) ?: "delay_5s") }
    var pauseShowCast by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_PAUSE_SHOW_CAST) ?: true) }
    var volumeMaxEnabled by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_AUDIO_VOLUME_MAX) ?: false) }
    val maxVolume = if (volumeMaxEnabled) 200f else 100f

    LaunchedEffect(Unit) {
        DesktopDataStore.keyUpdates.collect { key ->
            when (key) {
                PlayerConfig.PREF_AUDIO_VOLUME_MAX -> {
                    volumeMaxEnabled = DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_AUDIO_VOLUME_MAX) ?: false
                }
                PlayerConfig.PREF_PLAYER_UI_THEME -> {
                    playerTheme = DesktopDataStore.getKey<String>(PlayerConfig.PREF_PLAYER_UI_THEME) ?: "modern_default"
                }
                PlayerConfig.PREF_SUB_POS -> {
                    userBaseSubPos = DesktopDataStore.getKey<String>(PlayerConfig.PREF_SUB_POS)?.toIntOrNull()?.coerceIn(0, 100) ?: 100
                }
            }
        }
    }

    var bridgeReady by remember { mutableStateOf(false) }
    var activeValidatedLink by remember(link) { mutableStateOf<PlayerLinkHandler.ValidatedLink?>(null) }
    var activePanel by remember { mutableStateOf(ActivePlayerPanel.NONE) }
    var showShortcuts by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var showPauseInfo by remember { mutableStateOf(false) }
    var lastActivityNs by remember { mutableLongStateOf(System.nanoTime()) }
    var showResumePill by remember(currentEpisodeId, startPositionMs) { mutableStateOf(startPositionMs >= 5000L) }
    var isDraggingSeek by remember { mutableStateOf(false) }
    var dragSeekFraction by remember { mutableFloatStateOf(0f) }
    var hoverFraction by remember { mutableStateOf<Float?>(null) }
    var trickplayBitmap by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var activeAspect by remember(link) { mutableStateOf("original") }
    var zoomLevel by remember(link) { mutableFloatStateOf(0f) }
    var isLooping by remember(link) { mutableStateOf(false) }
    var contextMenuPos by remember { mutableStateOf<Offset?>(null) }
    var rootSizePx by remember { mutableStateOf(IntSize(1280, 720)) }
    var bottomControlsHeightPx by remember { mutableIntStateOf(0) }
    var lastAppliedSubPos by remember(link) { mutableIntStateOf(-1) }
    var volumeOsdVisible by remember { mutableStateOf(false) }
    var volumeOsdArmed by remember { mutableStateOf(false) }
    var volumeOsdNonce by remember { mutableIntStateOf(0) }
    var lastMpvRenderMs by remember { mutableStateOf(0.0) }
    var glInfo by remember { mutableStateOf("—") }
    var glError by remember { mutableStateOf<String?>(null) }

    val frameSignal = remember { mutableLongStateOf(0L) }
    val pendingRedraw = remember { AtomicBoolean(false) }

    fun applyAspect(mode: String) {
        activeAspect = mode
        when (mode) {
            "original" -> {
                playerState?.setMpvProperty("video-aspect-override", "no")
                playerState?.setMpvProperty("panscan", "0.0")
                playerState?.setMpvProperty("keepaspect", "yes")
            }
            "fill" -> {
                playerState?.setMpvProperty("video-aspect-override", "no")
                playerState?.setMpvProperty("panscan", "1.0")
                playerState?.setMpvProperty("keepaspect", "yes")
            }
            "stretch" -> {
                playerState?.setMpvProperty("video-aspect-override", "no")
                playerState?.setMpvProperty("panscan", "0.0")
                playerState?.setMpvProperty("keepaspect", "no")
            }
            "16:9", "4:3" -> {
                playerState?.setMpvProperty("video-aspect-override", mode)
                playerState?.setMpvProperty("panscan", "0.0")
                playerState?.setMpvProperty("keepaspect", "yes")
            }
        }
    }

    fun applyZoom(zoom: Float) {
        val clamped = zoom.coerceIn(0f, 3f)
        zoomLevel = clamped
        playerState?.setMpvProperty("video-zoom", String.format(Locale.US, "%.2f", clamped))
    }

    fun toggleLoop() {
        val next = !isLooping
        isLooping = next
        playerState?.setMpvProperty("loop-file", if (next) "inf" else "no")
        playerState?.showToast(if (next) "Loop enabled" else "Loop disabled")
    }

    fun takeScreenshot() {
        playerState?.executeCommand("screenshot video")
        playerState?.showToast("Screenshot saved to ${PlatformPaths.screenshotsDir.name}")
    }

    fun savePrefBool(key: String, value: Boolean) {
        scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(key, value) }
    }

    fun savePrefStr(key: String, value: String) {
        scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(key, value) }
    }

    val watchHistoryList by produceState<List<WatchHistory>>(initialValue = emptyList(), parentId) {
        if (parentId != null) {
            value = withContext(Dispatchers.IO) { DesktopDataStore.getWatchHistoryByParent(parentId) }
            DesktopDataStore.historyUpdates.collect {
                value = withContext(Dispatchers.IO) { DesktopDataStore.getWatchHistoryByParent(parentId) }
            }
        }
    }
    val episodeHistoryLookup = remember(watchHistoryList) {
        EpisodeHistoryLookup(watchHistoryList.associateBy { it.episodeId ?: "" })
    }

    val trickplayEngine = remember(link) {
        if (link != null) DesktopTrickplayEngine(scope) else null
    }
    LaunchedEffect(trickplayEngine, activeValidatedLink, isLoading, isProbing) {
        val v = activeValidatedLink
        if (!isLoading && !isProbing && trickplayEngine != null && v != null && !trickplayEngine.isStarted()) {
            trickplayEngine.configureLazy(v.url, v.headers)
        }
    }
    DisposableEffect(trickplayEngine) {
        onDispose { trickplayEngine?.stop() }
    }

    // Fetch hover trickplay thumbnail debounced
    LaunchedEffect(hoverFraction, durationMs, trickplayEngine) {
        val f = hoverFraction
        if (f == null || durationMs <= 0L || trickplayEngine == null || isLive) {
            trickplayBitmap = null
            return@LaunchedEffect
        }
        val targetMs = (f * durationMs).toLong()
        delay(90)
        val dataUri = trickplayEngine.requestThumbnail(targetMs) ?: return@LaunchedEffect
        val bmp = withContext(Dispatchers.IO) {
            runCatching {
                val base64 = dataUri.substringAfter("base64,", "")
                if (base64.isEmpty()) return@runCatching null
                val bytes = Base64.getDecoder().decode(base64)
                Image.makeFromEncoded(bytes).toComposeImageBitmap()
            }.getOrNull()
        }
        if (hoverFraction != null) trickplayBitmap = bmp
    }

    // Brief volume OSD trigger (skip initial composition emission)
    LaunchedEffect(volume, isMuted) {
        if (!volumeOsdArmed) {
            volumeOsdArmed = true
            return@LaunchedEffect
        }
        volumeOsdNonce += 1
    }
    LaunchedEffect(volumeOsdNonce) {
        if (volumeOsdNonce <= 0) return@LaunchedEffect
        volumeOsdVisible = true
        delay(1400)
        volumeOsdVisible = false
    }

    // Auto-hide resume pill
    LaunchedEffect(showResumePill, isProbing) {
        if (showResumePill && !isProbing) {
            delay(8000)
            showResumePill = false
        }
    }

    // Auto-hide controls after 3s idle when playing
    LaunchedEffect(lastActivityNs, isPaused, activePanel, isProbing, isDraggingSeek, showShortcuts, contextMenuPos) {
        controlsVisible = true
        if (!isPaused && activePanel == ActivePlayerPanel.NONE && !isProbing && !isDraggingSeek && !showShortcuts && contextMenuPos == null) {
            delay(3000)
            controlsVisible = false
        }
    }

    // Dynamic subtitle lift so mpv subtitles clear the bottom controls dock when HUD is visible
    val bottomHudVisible = controlsVisible && !isProbing && !isPipMode && activePanel != ActivePlayerPanel.EPISODES

    val togglePip: () -> Unit = {
        activePanel = ActivePlayerPanel.NONE
        contextMenuPos = null
        showShortcuts = false
        PipState.setPipMode(!PipState.isPipMode.value)
    }

    // Auto-hide mouse cursor when player UI auto-hides during active playback (Linux Compose GL player)
    val shouldHideCursor = !isPipMode &&
        !controlsVisible &&
        !isPaused &&
        !isProbing &&
        activePanel == ActivePlayerPanel.NONE &&
        !showShortcuts &&
        contextMenuPos == null
    val blankCursor = remember {
        runCatching {
            val img = java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            java.awt.Toolkit.getDefaultToolkit().createCustomCursor(
                img,
                java.awt.Point(0, 0),
                "cloudstream_player_blank_cursor",
            )
        }.getOrNull()
    }
    val blankPointerIcon = remember(blankCursor) { blankCursor?.let { PointerIcon(it) } }
    DisposableEffect(shouldHideCursor, skiaLayer, window, blankCursor) {
        val targetCursor = if (shouldHideCursor && blankCursor != null) {
            blankCursor
        } else {
            java.awt.Cursor.getDefaultCursor()
        }
        val backed = skiaLayer?.let { SkikoLinuxSurfaceAccess.getBackedLayer(it) }
        runCatching { skiaLayer?.cursor = targetCursor }
        runCatching { backed?.cursor = targetCursor }
        runCatching { window?.cursor = targetCursor }
        onDispose {
            val defaultCursor = java.awt.Cursor.getDefaultCursor()
            runCatching { skiaLayer?.cursor = defaultCursor }
            runCatching { backed?.cursor = defaultCursor }
            runCatching { window?.cursor = defaultCursor }
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(bottomHudVisible, userBaseSubPos, bottomControlsHeightPx, rootSizePx.height, playerState, link) {
        val ps = playerState ?: return@LaunchedEffect
        val targetSubPos = if (bottomHudVisible) {
            val dockPx = if (bottomControlsHeightPx > 0) bottomControlsHeightPx else with(density) { 108.dp.roundToPx() }
            val padPx = with(density) { 36.dp.roundToPx() } // bottom bar padding + breathing gap above seekbar
            val winH = rootSizePx.height.coerceAtLeast(360)
            val offsetPct = (((dockPx + padPx).toFloat() / winH.toFloat()) * 100f).roundToInt().coerceIn(8, 30)
            (userBaseSubPos - offsetPct).coerceAtLeast(35)
        } else {
            userBaseSubPos
        }
        if (targetSubPos != lastAppliedSubPos) {
            lastAppliedSubPos = targetSubPos
            ps.setMpvProperty("sub-pos", targetSubPos.toString())
        }
    }

    // Pause metadata overlay delay timer
    LaunchedEffect(isPaused, pauseInfoMode, lastActivityNs, activePanel, isProbing, showShortcuts, contextMenuPos) {
        if (!isPaused || pauseInfoMode == "off" || activePanel != ActivePlayerPanel.NONE || isProbing || showShortcuts || contextMenuPos != null) {
            showPauseInfo = false
            return@LaunchedEffect
        }
        val delayMs = when (pauseInfoMode) {
            "immediate" -> 0L
            "delay_5s" -> 5000L
            "delay_10s" -> 10000L
            "delay_20s" -> 20000L
            else -> 5000L
        }
        if (delayMs > 0L) {
            showPauseInfo = false
            delay(delayMs)
        }
        showPauseInfo = true
    }

    val glBridge = remember { DesktopPlayerNativeHost.current.glRenderBridge }

    LaunchedEffect(Unit) {
        bridgeReady = glBridge?.ensureLoaded() == true
        currentOnNativeOverlayAvailable?.invoke(bridgeReady)
        runCatching { focusRequester.requestFocus() }
        withFrameNanos { }
        currentOnPresentationReady()
        withFrameNanos { }
        currentOnPresentationPainted()
    }

    val glState = remember {
        object {
            var directContext: DirectContext? = null
            var redrawerHash: Int = 0
            var glxContextPtr: Long = 0L
            var glInitializedForHandle: Long = 0L
            var texWidth: Int = 0
            var texHeight: Int = 0
            var skiaImages: Array<Image?> = arrayOf(null, null)
            var activeSlot: Int = 0
            var lastRenderedSignal: Long = -1L
            var needsVidReattach: Boolean = false
            val disposed = AtomicBoolean(false)
        }
    }

    fun cleanupGlResources() {
        glState.disposed.set(true)
        val bridge = glBridge ?: return
        bridge.setFrameCallback(null)
        if (bridge.ensureLoaded()) {
            runCatching { bridge.detachFbos() }
            for (i in glState.skiaImages.indices) {
                runCatching { glState.skiaImages[i]?.close() }
                glState.skiaImages[i] = null
            }
            glState.texWidth = 0
            glState.texHeight = 0
            glState.activeSlot = 0
            glState.lastRenderedSignal = -1L
            glState.glInitializedForHandle = 0L
            glState.glxContextPtr = 0L
            glState.redrawerHash = 0
            runCatching { bridge.destroyRenderContext() }
        }
    }

    val activeEpisode = remember(episodes, currentEpisodeId) { episodes.find { it.data == currentEpisodeId } }
    val nextEpisode = remember(episodes, currentEpisodeId) {
        val idx = if (currentEpisodeId == null) -1 else episodes.indexOfFirst { it.data == currentEpisodeId }
        if (idx >= 0 && idx + 1 < episodes.size) episodes[idx + 1] else null
    }
    val episodeSubtitle = remember(activeEpisode) {
        activeEpisode?.let { ep ->
            val epName = ep.name?.takeIf(String::isNotBlank) ?: "Episode ${ep.episode}"
            "S${ep.season ?: 1}:E${ep.episode} • $epName"
        }.orEmpty()
    }
    val effectiveFileSize = if (liveFileSize > 0L) liveFileSize else stateFileSize
    val sourceBadgeText = remember(link, providerName, effectiveFileSize) {
        buildList {
            val server = link?.name?.takeIf(String::isNotBlank) ?: providerName?.takeIf(String::isNotBlank)
            if (!server.isNullOrBlank()) add(server)
            val q = link?.quality?.takeIf { it > 0 }?.let { QualityDataHelper.formatQuality(it) }
                ?.takeUnless { it.equals("Unknown", ignoreCase = true) }
            if (!q.isNullOrBlank()) add(q)
            val sz = formatBytesCompact(effectiveFileSize)
            if (sz.isNotBlank()) add(sz)
        }.joinToString(" • ")
    }
    val effectiveImdbId = remember(resolvedImdbId, parentId, currentEpisodeId) {
        resolvedImdbId?.takeIf(String::isNotBlank)
            ?: parentId?.takeIf { it.startsWith("tt", ignoreCase = true) }
            ?: currentEpisodeId?.takeIf { it.startsWith("tt", ignoreCase = true) }?.substringBefore(":")
    }
    val safeBackdrop = remember(backdropUrl) {
        backdropUrl?.let { raw ->
            val norm = if (raw.startsWith("//")) "https:$raw" else raw
            ImageUtils.getCachedDiskFileUri(norm, isBackdrop = true) ?: norm
        }
    }
    val safeLogo = remember(logoUrl) {
        logoUrl?.let { raw ->
            val norm = if (raw.startsWith("//")) "https:$raw" else raw
            ImageUtils.getCachedDiskFileUri(norm, isBackdrop = false) ?: norm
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
        onPlaybackReady = onPlaybackReady,
        onPlaybackError = onPlaybackError,
        onFinished = onFinished,
        onPositionChange = onPositionChange,
        onCloseRequest = closePlayer,
        isLive = isLive,
        isExiting = isExiting,
        onFullscreenToggle = onFullscreenToggle,
        playerState = playerState,
        useComposeGlSurface = true,
        onLinkValidated = { activeValidatedLink = it },
        onVideoWindowClosing = ::cleanupGlResources,
    ) { _, mpvHandle ->
        val handleValue = mpvHandle?.let { com.sun.jna.Pointer.nativeValue(it) } ?: 0L

        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black)
                .then(
                    if (shouldHideCursor && blankPointerIcon != null) {
                        Modifier.pointerHoverIcon(blankPointerIcon, overrideDescendants = true)
                    } else {
                        Modifier
                    },
                )
                .onSizeChanged { rootSizePx = it }
                .focusRequester(focusRequester)
                .focusable()
                .onPointerEvent(PointerEventType.Move) {
                    lastActivityNs = System.nanoTime()
                    onUserInteraction?.invoke()
                }
                .onPointerEvent(PointerEventType.Scroll) { event ->
                    if (activePanel != ActivePlayerPanel.NONE || contextMenuPos != null || showShortcuts || isProbing) return@onPointerEvent
                    val deltaY = event.changes.firstOrNull()?.scrollDelta?.y ?: return@onPointerEvent
                    if (deltaY == 0f) return@onPointerEvent
                    val step = if (deltaY < 0f) 5f else -5f
                    val nextVol = (volume + step).coerceIn(0f, maxVolume)
                    if (nextVol != volume) {
                        if (isMuted && nextVol > 0f) playerState?.setMute(false)
                        playerState?.setVolume(nextVol)
                    }
                    lastActivityNs = System.nanoTime()
                }
                .onPointerEvent(PointerEventType.Press) { event ->
                    lastActivityNs = System.nanoTime()
                    onUserInteraction?.invoke()
                    if (event.button == PointerButton.Secondary || event.buttons.isSecondaryPressed) {
                        val pos = event.changes.firstOrNull()?.position
                        if (pos != null && !isProbing) {
                            contextMenuPos = pos
                        }
                    } else if (event.button == PointerButton.Back) {
                        event.changes.forEach { it.consume() }
                    }
                }
                .onPointerEvent(PointerEventType.Release, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial) { event ->
                    if (event.button == PointerButton.Back) {
                        event.changes.forEach { it.consume() }
                        when {
                            contextMenuPos != null -> contextMenuPos = null
                            showShortcuts -> showShortcuts = false
                            activePanel == ActivePlayerPanel.SUBTITLE_APPEARANCE -> activePanel = ActivePlayerPanel.AUDIO_SUBS
                            activePanel != ActivePlayerPanel.NONE -> activePanel = ActivePlayerPanel.NONE
                            isPipMode -> PipState.setPipMode(false)
                            else -> closePlayer()
                        }
                    }
                }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    lastActivityNs = System.nanoTime()
                    onUserInteraction?.invoke()
                    val seekSec = PlayerConfig.getSeekDurationSeconds()
                    when (event.key) {
                        Key.Escape -> {
                            when {
                                contextMenuPos != null -> contextMenuPos = null
                                showShortcuts -> showShortcuts = false
                                activePanel == ActivePlayerPanel.SUBTITLE_APPEARANCE -> activePanel = ActivePlayerPanel.AUDIO_SUBS
                                activePanel != ActivePlayerPanel.NONE -> activePanel = ActivePlayerPanel.NONE
                                isPipMode -> PipState.setPipMode(false)
                                else -> closePlayer()
                            }
                            true
                        }
                        Key.P -> {
                            togglePip()
                            true
                        }
                        Key.Spacebar, Key.K -> {
                            playerState?.togglePlayPause()
                            true
                        }
                        Key.DirectionLeft -> {
                            val offset = if (event.isShiftPressed) -2000L else -seekSec * 1000L
                            playerState?.seekBy(offset)
                            true
                        }
                        Key.DirectionRight -> {
                            val offset = if (event.isShiftPressed) 2000L else seekSec * 1000L
                            playerState?.seekBy(offset)
                            true
                        }
                        Key.DirectionUp -> {
                            playerState?.setVolume((volume + 5f).coerceAtMost(maxVolume))
                            true
                        }
                        Key.DirectionDown -> {
                            playerState?.setVolume((volume - 5f).coerceAtLeast(0f))
                            true
                        }
                        Key.M -> {
                            playerState?.toggleMute()
                            true
                        }
                        Key.F, Key.F11 -> {
                            onFullscreenToggle?.invoke()
                            true
                        }
                        Key.C -> {
                            playerState?.cycleSubtitles()
                            true
                        }
                        Key.V -> {
                            playerState?.toggleSubtitleVisibility()
                            true
                        }
                        Key.Z -> {
                            playerState?.setSubtitleDelay(subtitleDelayMs - 100L)
                            true
                        }
                        Key.X -> {
                            playerState?.setSubtitleDelay(subtitleDelayMs + 100L)
                            true
                        }
                        Key.LeftBracket, Key.Minus -> {
                            playerState?.setPlaybackSpeed((playbackSpeed - 0.25f).coerceAtLeast(0.25f))
                            true
                        }
                        Key.RightBracket, Key.Equals -> {
                            playerState?.setPlaybackSpeed((playbackSpeed + 0.25f).coerceAtMost(3.0f))
                            true
                        }
                        Key.Backspace -> {
                            playerState?.setPlaybackSpeed(1.0f)
                            true
                        }
                        Key.S -> {
                            takeScreenshot()
                            true
                        }
                        Key.I -> {
                            playerState?.setShowStats(null)
                            true
                        }
                        Key.F1 -> {
                            showShortcuts = !showShortcuts
                            true
                        }
                        Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine -> {
                            val digit = event.key.keyCode - Key.Zero.keyCode
                            if (digit in 0..9 && durationMs > 0L) {
                                playerState?.seekTo((durationMs * digit) / 10L)
                                true
                            } else false
                        }
                        else -> false
                    }
                },
        ) {
            // ── Zero-copy GPU video Canvas (ping-pong double-buffered FBO) ────
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(hazeState)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = {
                                when {
                                    contextMenuPos != null -> contextMenuPos = null
                                    activePanel != ActivePlayerPanel.NONE -> activePanel = ActivePlayerPanel.NONE
                                    else -> playerState?.togglePlayPause()
                                }
                                lastActivityNs = System.nanoTime()
                            },
                            onDoubleTap = { onFullscreenToggle?.invoke() },
                        )
                    },
            ) {
                val w = size.width.toInt()
                val h = size.height.toInt()
                val signal = frameSignal.longValue

                if (!bridgeReady || handleValue == 0L || w < 2 || h < 2) return@Canvas

                drawIntoCanvas { composeCanvas ->
                    val bridge = glBridge ?: return@drawIntoCanvas
                    val nativeCanvas = composeCanvas.nativeCanvas
                    val liveSnap = extractSkiaGlContext(skiaLayer) ?: return@drawIntoCanvas
                    val ctx = liveSnap.directContext
                    if (glState.glInitializedForHandle != 0L &&
                        glState.glxContextPtr != 0L &&
                        liveSnap.glxContextPtr != 0L &&
                        liveSnap.glxContextPtr != glState.glxContextPtr
                    ) {
                        AppLogger.w(
                            "ComposeLinuxGlPlayer",
                            "Skia redrawer/GLX context replaced (redrawer ${glState.redrawerHash}->${liveSnap.redrawerHash}, glx=0x${glState.glxContextPtr.toString(16)}->0x${liveSnap.glxContextPtr.toString(16)}); re-attaching mpv_render_context",
                        )
                        glState.glInitializedForHandle = 0L
                        glState.texWidth = 0
                        glState.texHeight = 0
                        glState.needsVidReattach = true
                    }

                    val needsInit = glState.glInitializedForHandle != handleValue
                    val resized = w != glState.texWidth || h != glState.texHeight || glState.skiaImages[0] == null || glState.skiaImages[1] == null
                    val hasCachedFrame = glState.skiaImages[glState.activeSlot] != null
                    val shouldRender = !(isExiting && hasCachedFrame) && (resized || signal != glState.lastRenderedSignal)
                    if (needsInit || shouldRender) {
                        // Skiko runs SkiaLayer.update() (PictureRecorder) without calling makeCurrent, so
                        // another window's GLXContext (e.g. detached Dev Studio) may be current on the EDT.
                        val bound = withSkiaGlContext(liveSnap, bridge) {
                            if (needsInit) {
                                cleanupGlResources()
                                val rc = bridge.initRenderContext(handleValue, MpvLibrary.loadedLibraryName)
                                if (rc < 0) {
                                    glError = "GL render context init failed (rc=$rc)"
                                    AppLogger.e("ComposeLinuxGlPlayer", glError!!)
                                    return@withSkiaGlContext
                                }
                                glError = null
                                glState.disposed.set(false)
                                glState.directContext = ctx
                                glState.redrawerHash = liveSnap.redrawerHash
                                glState.glxContextPtr = liveSnap.glxContextPtr
                                glState.glInitializedForHandle = handleValue
                                glInfo = bridge.getGlInfo()
                                AppLogger.i(
                                    "ComposeLinuxGlPlayer",
                                    "GL context: $glInfo | redrawer=${liveSnap.redrawerHash} glx=0x${liveSnap.glxContextPtr.toString(16)}",
                                )
                                if (glState.needsVidReattach && mpvHandle != null) {
                                    glState.needsVidReattach = false
                                    val safeHandle = mpvHandle
                                    // Freeing mpv_render_context disables vo=libmpv (mpv/render.h); re-select vid so video resumes.
                                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                        val prevVid = runCatching { MpvLibrary.getPropertyString(safeHandle, "vid") }.getOrNull()
                                            ?.takeIf { it.isNotBlank() && it != "no" } ?: "auto"
                                        if (glState.disposed.get()) return@launch
                                        AppLogger.i("ComposeLinuxGlPlayer", "Re-attaching vo=libmpv after GLX context change (vid=$prevVid)")
                                        playerState?.setMpvProperty("vid", "no")
                                        kotlinx.coroutines.delay(50)
                                        if (!glState.disposed.get()) {
                                            playerState?.setMpvProperty("vid", prevVid)
                                        }
                                    }
                                }
                                bridge.setFrameCallback {
                                    if (!glState.disposed.get() && pendingRedraw.compareAndSet(false, true)) {
                                        SwingUtilities.invokeLater {
                                            pendingRedraw.set(false)
                                            if (glState.disposed.get()) return@invokeLater
                                            frameSignal.longValue += 1L
                                            if (skiaLayer != null && skiaLayer.isDisplayable) {
                                                runCatching { skiaLayer.needRender() }
                                            }
                                        }
                                    }
                                }
                            }

                            if (shouldRender) {
                                ctx.flush()
                                if (resized) {
                                    bridge.detachFbos()
                                    for (i in 0..1) {
                                        runCatching { glState.skiaImages[i]?.close() }
                                        glState.skiaImages[i] = null
                                    }
                                    // Execute deferred Skia texture deletions before allocating fresh IDs.
                                    ctx.flush()
                                    val newTexIds = IntArray(2)
                                    var allSlotsOk = true
                                    for (i in 0..1) {
                                        val texId = bridge.createAndAttachTexture(i, w, h)
                                        newTexIds[i] = texId
                                        if (texId == 0) allSlotsOk = false
                                    }
                                    ctx.resetGLAll()
                                    if (allSlotsOk) {
                                        for (i in 0..1) {
                                            val backendTex = BackendTexture.makeGL(w, h, false, newTexIds[i], GL_TEXTURE_2D, GL_RGBA8)
                                            glState.skiaImages[i] = Image.adoptTextureFrom(
                                                ctx,
                                                backendTex,
                                                SurfaceOrigin.TOP_LEFT,
                                                ColorType.RGBA_8888,
                                            )
                                            backendTex.close()
                                        }
                                    }
                                    if (allSlotsOk) {
                                        glState.texWidth = w
                                        glState.texHeight = h
                                        glState.activeSlot = 0
                                    }
                                }
                                val t0 = System.nanoTime()
                                val nextSlot = bridge.renderFrame(w, h, flipY = false, forceRender = resized)
                                when {
                                    nextSlot in 0..1 -> {
                                        glState.activeSlot = nextSlot
                                        lastMpvRenderMs = (System.nanoTime() - t0) / 1e6
                                        glState.lastRenderedSignal = signal
                                    }
                                    nextSlot == -2 -> {
                                        // FBO became incomplete — force texture/FBO recreation on next frame.
                                        glState.texWidth = 0
                                        glState.texHeight = 0
                                        if (skiaLayer != null && skiaLayer.isDisplayable) {
                                            runCatching { skiaLayer.needRender() }
                                        }
                                    }
                                    nextSlot == -3 -> {
                                        // Only tear down mpv_render_context if Skia's own GLX context actually changed;
                                        // transient mismatches skip this frame instead of killing vo=libmpv.
                                        val currentSnap = extractSkiaGlContext(skiaLayer)
                                        val skiaCtxChanged = currentSnap != null &&
                                            currentSnap.glxContextPtr != 0L &&
                                            currentSnap.glxContextPtr != glState.glxContextPtr
                                        if (skiaCtxChanged) {
                                            glState.glInitializedForHandle = 0L
                                            glState.texWidth = 0
                                            glState.texHeight = 0
                                            glState.needsVidReattach = true
                                            if (skiaLayer != null && skiaLayer.isDisplayable) {
                                                runCatching { skiaLayer.needRender() }
                                            }
                                        } else {
                                            AppLogger.w(
                                                "ComposeLinuxGlPlayer",
                                                "Skipping frame on transient GLX mismatch (redrawer=${liveSnap.redrawerHash}, skiaGlx=0x${liveSnap.glxContextPtr.toString(16)})",
                                            )
                                        }
                                    }
                                }
                                ctx.resetGLAll()
                            }
                        }
                        if (!bound) {
                            AppLogger.w("ComposeLinuxGlPlayer", "Skipping frame: could not bind Skia GLX context")
                        }
                    }

                    val img = glState.skiaImages[glState.activeSlot]
                    if (img != null) {
                        nativeCanvas.drawImageRect(
                            img,
                            Rect.makeWH(img.width.toFloat(), img.height.toFloat()),
                            Rect.makeWH(size.width, size.height),
                            SamplingMode.LINEAR,
                            null,
                            true,
                        )
                    }
                }
            }

            // ── Compact floating Picture-in-Picture overlay ───────────────────
            if (isPipMode) {
                ComposePlayerPipOverlay(
                    title = title.orEmpty(),
                    window = window,
                    hazeState = hazeState,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    isPaused = isPaused,
                    onTogglePlay = { playerState?.togglePlayPause() },
                    onSeekRelative = { delta -> playerState?.seekBy(delta) },
                    onSeekTo = { targetMs -> playerState?.seekTo(targetMs) },
                    onExitPip = { PipState.setPipMode(false) },
                    onClose = closePlayer,
                )
            }

            // ── Pause Metadata & Starring Cast Overlay ────────────────────────
            ComposePlayerPauseInfo(
                visible = !isPipMode && showPauseInfo && !isProbing,
                hazeState = hazeState,
                title = title.orEmpty(),
                episodeSubtitle = episodeSubtitle,
                logoUrl = safeLogo,
                plot = plot,
                year = year,
                tags = tags,
                contentRating = contentRating,
                rating = rating,
                imdbScore = imdbScore,
                tmdbScore = tmdbScore,
                anilistScore = anilistScore,
                actors = actors,
                isAnime = isAnime,
                showCast = pauseShowCast,
            )

            // ── Frameless Cinema Top Bar (hidden while Episodes drawer is open) ──
            Box(modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                ComposePlayerTopBar(
                    visible = !isPipMode && controlsVisible && !isProbing && activePanel != ActivePlayerPanel.EPISODES,
                    hazeState = hazeState,
                    title = title.orEmpty(),
                    activeLink = link,
                    sourceBadgeText = sourceBadgeText,
                    showClock = showClock,
                    showEndTime = showEndTime,
                    showServerQuality = showServerQuality,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    nextEpisode = nextEpisode,
                    activePanel = activePanel,
                    btnShape = btnShape,
                    onBack = closePlayer,
                    onOpenQuality = {
                        activePanel = if (activePanel == ActivePlayerPanel.QUALITY_SERVER) ActivePlayerPanel.NONE else ActivePlayerPanel.QUALITY_SERVER
                    },
                    onOpenAudioSubs = {
                        activePanel = if (activePanel == ActivePlayerPanel.AUDIO_SUBS) ActivePlayerPanel.NONE else ActivePlayerPanel.AUDIO_SUBS
                    },
                    onNextEpisode = if (nextEpisode != null && onNextEpisode != null) onNextEpisode else null,
                )
            }

            // ── Buffering spinner ─────────────────────────────────────────────
            if ((isBuffering || isLoading) && !isProbing) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center).size(44.dp),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 3.dp,
                )
            }

            // ── Volume OSD Pill (Top-Center, matches player.css .volume-osd) ──
            VolumeOsdPill(
                visible = volumeOsdVisible && !isProbing,
                volume = volume,
                maxVolume = maxVolume,
                isMuted = isMuted,
                hazeState = hazeState,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 78.dp),
            )

            // ── Skip Intro / Outro pill ───────────────────────────────────────
            val skip = activeSkipInterval
            if (!isPipMode && skip != null && !isProbing) {
                PlayerGlassPill(
                    label = "Skip ${skip.label}",
                    leadingIcon = Icons.Default.FastForward,
                    active = true,
                    shape = btnShape,
                    onClick = { playerState?.skipCurrentInterval() },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 28.dp, bottom = 128.dp),
                )
            }

            // ── Resume floating pill ──────────────────────────────────────────
            AnimatedVisibility(
                visible = !isPipMode && showResumePill && !isProbing && startPositionMs >= 5000L,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 28.dp, bottom = 128.dp),
            ) {
                Row(
                    modifier = Modifier
                        .playerGlass(hazeState, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Resumed at ${formatPlayerTime(startPositionMs)}", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    PlayerGlassPill(
                        label = "Start Over",
                        leadingIcon = Icons.Default.Replay,
                        shape = RoundedCornerShape(8.dp),
                        onClick = {
                            playerState?.seekTo(0L)
                            showResumePill = false
                        },
                    )
                    PlayerHudIconButton(
                        icon = Icons.Default.Close,
                        contentDescription = "Dismiss",
                        shape = RoundedCornerShape(8.dp),
                        size = 26.dp,
                        iconSize = 14.dp,
                        onClick = { showResumePill = false },
                    )
                }
            }

            // ── Stats for Nerds ───────────────────────────────────────────────
            if (!isPipMode && showStats && !isProbing) {
                StatsOverlayCard(
                    hazeState = hazeState,
                    videoCodec = videoCodec,
                    audioCodec = audioCodec,
                    resolution = resolution,
                    fps = fpsFlow,
                    videoBitrate = videoBitrate,
                    audioBitrate = audioBitrate,
                    hwdec = hwdecCurrent,
                    droppedFrames = droppedFrames,
                    glInfo = glInfo,
                    renderMs = lastMpvRenderMs,
                    onClose = { playerState?.setShowStats(false) },
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 28.dp, top = 76.dp),
                )
            }

            // ── Frameless Cinema Bottom Bar (hidden while Episodes drawer is open) ──
            Box(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                ComposePlayerBottomBar(
                    visible = !isPipMode && controlsVisible && !isProbing && activePanel != ActivePlayerPanel.EPISODES,
                    hazeState = hazeState,
                    playerTheme = playerTheme,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    bufferMs = bufferMs,
                    isPaused = isPaused,
                    isMuted = isMuted,
                    volume = volume,
                    maxVolume = maxVolume,
                    isLive = isLive,
                    playbackSpeed = playbackSpeed,
                    activeAspectLabel = ASPECT_LABELS[activeAspect] ?: "Fit",
                    episodesCount = episodes.size,
                    chapters = chapters,
                    skipIntervals = skipIntervals,
                    activePanel = activePanel,
                    btnShape = btnShape,
                    trickplayBitmap = trickplayBitmap,
                    hoverFraction = hoverFraction,
                    isDraggingSeek = isDraggingSeek,
                    dragSeekFraction = dragSeekFraction,
                    onHoverFractionChange = { hoverFraction = it },
                    onSeekStart = { frac ->
                        isDraggingSeek = true
                        dragSeekFraction = frac
                    },
                    onSeekDrag = { frac -> dragSeekFraction = frac },
                    onSeekEnd = {
                        if (durationMs > 0L) {
                            playerState?.seekTo((dragSeekFraction * durationMs).toLong())
                        }
                        isDraggingSeek = false
                    },
                    onSeekTap = { targetMs -> playerState?.seekTo(targetMs) },
                    onTogglePlay = { playerState?.togglePlayPause() },
                    onSeekRelative = { delta -> playerState?.seekBy(delta) },
                    onToggleMute = { playerState?.toggleMute() },
                    onVolumeChange = { vol ->
                        if (isMuted) playerState?.setMute(false)
                        playerState?.setVolume(vol)
                    },
                    onJumpLive = { playerState?.seekLive() },
                    onTogglePanel = { panel ->
                        activePanel = if (activePanel == panel) ActivePlayerPanel.NONE else panel
                    },
                    onToggleFullscreen = { onFullscreenToggle?.invoke() },
                    isPipMode = isPipMode,
                    onTogglePip = togglePip,
                    onControlsHeightChanged = { h -> bottomControlsHeightPx = h },
                )
            }

            // ── Episodes Right-Side Floating Obsidian Drawer ──────────────────
            AnimatedVisibility(
                visible = activePanel == ActivePlayerPanel.EPISODES,
                enter = slideInHorizontally(initialOffsetX = { it / 2 }) + fadeIn(),
                exit = slideOutHorizontally(targetOffsetX = { it / 2 }) + fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                EpisodesDrawer(
                    hazeState = hazeState,
                    title = title.orEmpty(),
                    episodes = episodes,
                    currentEpisodeId = currentEpisodeId,
                    episodeHistoryLookup = episodeHistoryLookup,
                    antiSpoilerEnabled = antiSpoilerEnabled,
                    providerName = providerName,
                    activePositionMs = positionMs,
                    activeDurationMs = durationMs,
                    onSelectEpisode = { id -> onEpisodeChange?.invoke(id) },
                    onLockedEpisodeClick = { msg -> playerState?.showToast(msg) },
                    onClose = { activePanel = ActivePlayerPanel.NONE },
                )
            }

            // ── Active Panel / Modal Scrim ────────────────────────────────────
            if (activePanel != ActivePlayerPanel.NONE && activePanel != ActivePlayerPanel.EPISODES) {
                val isBottomRightPopover = activePanel == ActivePlayerPanel.SPEED ||
                    activePanel == ActivePlayerPanel.ASPECT ||
                    activePanel == ActivePlayerPanel.CHAPTERS
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x66000000))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { activePanel = ActivePlayerPanel.NONE },
                    contentAlignment = if (isBottomRightPopover) Alignment.BottomEnd else Alignment.Center,
                ) {
                    val panelModifier = if (isBottomRightPopover) {
                        Modifier.padding(end = 28.dp, bottom = 92.dp)
                    } else Modifier

                    Box(modifier = panelModifier) {
                        when (activePanel) {
                            ActivePlayerPanel.QUALITY_SERVER -> QualityServerModal(
                                hazeState = hazeState,
                                links = links,
                                currentLinkIndex = currentLinkIndex,
                                failedLinks = failedLinks,
                                videoTracks = videoTracks,
                                proxyVideoTracks = proxyVideoTracks,
                                activeLazyVideoTrackUrl = activeLazyVideoTrackUrl,
                                onSelectVideoTrack = { playerState?.setVideoTrack(it) },
                                onSelectLazyVideoTrack = { t ->
                                    playerState?.loadLazyVideoTrack(PlayerState.LazyTrack(t.url, t.name, t.language, t.bitrate))
                                },
                                onSelectLink = { url -> onLinkChange?.invoke(url) },
                                onClose = { activePanel = ActivePlayerPanel.NONE },
                            )
                            ActivePlayerPanel.AUDIO_SUBS -> AudioSubsModal(
                                hazeState = hazeState,
                                defaultTitle = title.orEmpty(),
                                defaultSeason = currentSeasonNumber,
                                defaultEpisode = currentEpisodeNumber,
                                imdbId = effectiveImdbId,
                                audioTracks = audioTracks,
                                proxyAudioTracks = proxyAudioTracks,
                                activeLazyAudioTrackUrl = activeLazyAudioTrackUrl,
                                subtitleTracks = subtitleTracks,
                                proxySubtitleTracks = proxySubtitleTracks,
                                autoFetchedSubtitles = autoFetchedSubtitles,
                                onSelectAudio = { playerState?.setAudioTrack(it) },
                                onSelectLazyAudio = { t ->
                                    playerState?.loadLazyAudioTrack(PlayerState.LazyTrack(t.url, t.name, t.language, t.bitrate))
                                },
                                onSelectSubtitle = { playerState?.setSubtitleTrack(it) },
                                onSelectExternalSubtitle = { pathOrUrl ->
                                    if (pathOrUrl.startsWith("http", ignoreCase = true)) {
                                        val match = autoFetchedSubtitles.find { it.url == pathOrUrl }
                                            ?: proxySubtitleTracks.find { it.url == pathOrUrl }?.let {
                                                PlayerState.LazyTrack(it.url, it.name, it.language, it.bitrate)
                                            }
                                        if (match != null) playerState?.loadLazySubtitleTrack(match)
                                        else playerState?.loadExternalSubtitle(pathOrUrl)
                                    } else {
                                        playerState?.loadExternalSubtitle(pathOrUrl)
                                    }
                                },
                                onOpenCustomizeSubs = { activePanel = ActivePlayerPanel.SUBTITLE_APPEARANCE },
                                onOpenAudioSettings = { activePanel = ActivePlayerPanel.SETTINGS },
                                onClose = { activePanel = ActivePlayerPanel.NONE },
                            )
                            ActivePlayerPanel.SUBTITLE_APPEARANCE -> SubtitleAppearanceModal(
                                hazeState = hazeState,
                                subtitleDelayMs = subtitleDelayMs,
                                onSetSubDelay = { playerState?.setSubtitleDelay(it) },
                                onBack = { activePanel = ActivePlayerPanel.AUDIO_SUBS },
                                onClose = { activePanel = ActivePlayerPanel.NONE },
                                playerState = playerState,
                            )
                            ActivePlayerPanel.EPISODES -> Unit
                            ActivePlayerPanel.SPEED -> SpeedCompactPopover(
                                hazeState = hazeState,
                                playbackSpeed = playbackSpeed,
                                onSetSpeed = { playerState?.setPlaybackSpeed(it) },
                                onClose = { activePanel = ActivePlayerPanel.NONE },
                            )
                            ActivePlayerPanel.ASPECT -> AspectCompactPopover(
                                hazeState = hazeState,
                                activeAspect = activeAspect,
                                zoomLevel = zoomLevel,
                                onSetAspect = ::applyAspect,
                                onSetZoom = ::applyZoom,
                                onClose = { activePanel = ActivePlayerPanel.NONE },
                            )
                            ActivePlayerPanel.CHAPTERS -> ChaptersCompactPopover(
                                hazeState = hazeState,
                                chapters = chapters,
                                currentChapterIndex = currentChapterIndex,
                                onSeekMs = { playerState?.seekTo(it) },
                                onClose = { activePanel = ActivePlayerPanel.NONE },
                            )
                            ActivePlayerPanel.SETTINGS -> PlaybackSettingsModal(
                                hazeState = hazeState,
                                hwdecCurrent = hwdecCurrent,
                                isInterpolationEnabled = isInterpolationEnabled,
                                showStats = showStats,
                                showClock = showClock,
                                showEndTime = showEndTime,
                                showServerQuality = showServerQuality,
                                playerTheme = playerTheme,
                                pauseInfoMode = pauseInfoMode,
                                pauseShowCast = pauseShowCast,
                                activeShader = activeShader,
                                onShowClockChange = {
                                    showClock = it
                                    savePrefBool(PlayerConfig.PREF_SHOW_CLOCK, it)
                                },
                                onShowEndTimeChange = {
                                    showEndTime = it
                                    savePrefBool(PlayerConfig.PREF_SHOW_END_TIME, it)
                                },
                                onShowServerQualityChange = {
                                    showServerQuality = it
                                    savePrefBool(PlayerConfig.PREF_SHOW_SERVER_QUALITY, it)
                                },
                                onPlayerThemeChange = {
                                    playerTheme = it
                                    savePrefStr(PlayerConfig.PREF_PLAYER_UI_THEME, it)
                                },
                                onPauseInfoModeChange = {
                                    pauseInfoMode = it
                                    savePrefStr(PlayerConfig.PREF_PAUSE_INFO_MODE, it)
                                },
                                onPauseShowCastChange = {
                                    pauseShowCast = it
                                    savePrefBool(PlayerConfig.PREF_PAUSE_SHOW_CAST, it)
                                },
                                onToggleInterpolation = { playerState?.setInterpolation(it) },
                                onToggleStats = { playerState?.setShowStats(it) },
                                onSetHwdec = { mode ->
                                    playerState?.setMpvProperty("hwdec", mode)
                                    savePrefStr(PlayerConfig.PREF_HWDEC, mode)
                                },
                                onSetAspect = ::applyAspect,
                                onSetCrop = { mode -> scope.launch(Dispatchers.IO) { playerState?.applyLetterboxCrop(mode) } },
                                onSetShader = { shader -> playerState?.setShader(shader) },
                                onSetMpvProp = { prop, value -> playerState?.setMpvProperty(prop, value) },
                                onAudioFiltersChanged = { playerState?.updateAudioFilters() },
                                onClose = { activePanel = ActivePlayerPanel.NONE },
                            )
                            ActivePlayerPanel.PAUSE_INFO_SETTINGS -> PauseInfoSettingsModal(
                                hazeState = hazeState,
                                pauseInfoMode = pauseInfoMode,
                                pauseShowCast = pauseShowCast,
                                onModeChange = {
                                    pauseInfoMode = it
                                    savePrefStr(PlayerConfig.PREF_PAUSE_INFO_MODE, it)
                                },
                                onShowCastChange = {
                                    pauseShowCast = it
                                    savePrefBool(PlayerConfig.PREF_PAUSE_SHOW_CAST, it)
                                },
                                onClose = { activePanel = ActivePlayerPanel.NONE },
                            )
                            ActivePlayerPanel.NONE -> Unit
                        }
                    }
                }
            }

            // ── Right-Click Context Menu ──────────────────────────────────────
            val menuPos = contextMenuPos
            if (menuPos != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { contextMenuPos = null },
                ) {
                    val menuX = menuPos.x.roundToInt().coerceIn(0, (rootSizePx.width - 256).coerceAtLeast(0))
                    val menuY = menuPos.y.roundToInt().coerceIn(0, (rootSizePx.height - 420).coerceAtLeast(0))
                    Box(modifier = Modifier.offset { IntOffset(menuX, menuY) }) {
                        PlayerContextMenuCard(
                            hazeState = hazeState,
                            playerTheme = playerTheme,
                            onSelectPlayerTheme = {
                                playerTheme = it
                                savePrefStr(PlayerConfig.PREF_PLAYER_UI_THEME, it)
                            },
                            onOpenAudioSubs = { activePanel = ActivePlayerPanel.AUDIO_SUBS },
                            onOpenQuality = { activePanel = ActivePlayerPanel.QUALITY_SERVER },
                            onOpenChapters = { activePanel = ActivePlayerPanel.CHAPTERS },
                            onOpenSpeed = { activePanel = ActivePlayerPanel.SPEED },
                            onToggleLoop = ::toggleLoop,
                            isLooping = isLooping,
                            onScreenshot = ::takeScreenshot,
                            onCopyTimecode = {
                                val tc = formatPlayerTime(positionMs)
                                ExternalLinkHandler.copyToClipboard(tc)
                                playerState?.showToast("Copied timecode $tc")
                            },
                            onCopyUrl = {
                                val url = activeValidatedLink?.url ?: link?.url.orEmpty()
                                if (url.isNotBlank()) {
                                    ExternalLinkHandler.copyToClipboard(url)
                                    playerState?.showToast("Copied stream URL")
                                }
                            },
                            onOpenPauseSettings = { activePanel = ActivePlayerPanel.PAUSE_INFO_SETTINGS },
                            onToggleStats = { playerState?.setShowStats(null) },
                            onOpenSettings = { activePanel = ActivePlayerPanel.SETTINGS },
                            onDismiss = { contextMenuPos = null },
                        )
                    }
                }
            }

            // ── Video Ended / Up Next Card ────────────────────────────────────
            val endedPrompt = effectState.videoEndedPrompt
            if (endedPrompt != null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 28.dp, bottom = 104.dp)
                        .playerGlass(hazeState, RoundedCornerShape(14.dp), panel = true)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column {
                        Text(if (endedPrompt.hasNextEpisode) "Up Next" else "Playback Finished", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(if (endedPrompt.hasNextEpisode && endedPrompt.autoPlayEnabled) "Playing next episode…" else "Choose an action", color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
                    }
                    if (endedPrompt.hasNextEpisode) {
                        PlayerGlassPill(label = "Next Episode", active = true, shape = btnShape, onClick = {
                            effectState.videoEndedPrompt = null
                            onNextEpisode?.invoke()
                        })
                    }
                    PlayerGlassPill(label = "Replay", shape = btnShape, onClick = {
                        effectState.videoEndedPrompt = null
                        onReplayEpisode?.invoke()
                    })
                    PlayerHudIconButton(icon = Icons.Default.Close, contentDescription = "Cancel", shape = btnShape, size = 30.dp, iconSize = 16.dp, onClick = {
                        effectState.videoEndedPrompt = null
                        onCancelCountdown?.invoke()
                    })
                }
            }

            // ── Inactivity Prompt ─────────────────────────────────────────────
            if (effectState.inactivityPromptVisible) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color(0xAA000000)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 420.dp)
                            .playerGlass(hazeState, RoundedCornerShape(18.dp), panel = true)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Are you still watching?", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("Playback paused after consecutive episodes with no activity.", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PlayerGlassPill(label = "Continue Watching", active = true, shape = btnShape, onClick = {
                                effectState.inactivityPromptVisible = false
                                onContinueFromInactivity?.invoke()
                            })
                            PlayerGlassPill(label = "Exit Player", shape = btnShape, onClick = onCloseRequest)
                        }
                    }
                }
            }

            // ── Probing / Loading / Exhausted Overlay ─────────────────────────
            ComposePlayerProbingOverlay(
                visible = isProbing,
                title = title.orEmpty(),
                subtitle = episodeSubtitle,
                backdropUrl = safeBackdrop,
                logoUrl = safeLogo,
                statusText = loadingStatusText?.takeIf { it.isNotBlank() } ?: "Finding sources…",
                links = links,
                currentLinkIndex = currentLinkIndex,
                failedLinks = failedLinks,
                isScraping = isScraping,
                isExhausted = isExhausted,
                exhaustionReason = exhaustionReason,
                exhaustionDiagnostics = exhaustionDiagnostics,
                onBack = onCloseRequest,
                onRetry = onRetryPlayback,
                onSkipScraping = onSkipScraping,
                onSelectLink = { url -> onLinkChange?.invoke(url) },
            )

            // ── Toast HUD ─────────────────────────────────────────────────────
            val activeToast = effectState.toastMessage ?: stateToast
            AnimatedVisibility(
                visible = !activeToast.isNullOrBlank(),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 74.dp),
            ) {
                Box(
                    modifier = Modifier
                        .playerGlass(hazeState, RoundedCornerShape(999.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(activeToast.orEmpty(), color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                }
            }

            glError?.let { err ->
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color(0xDD7F1D1D), RoundedCornerShape(12.dp))
                        .padding(18.dp),
                ) {
                    Text(err, color = Color.White, fontSize = 13.5.sp)
                }
            }

            PlayerShortcutsModal(
                show = showShortcuts,
                onDismissRequest = { showShortcuts = false },
            )
        }
    }
}
