package spike.mpv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.delay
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
import java.awt.FileDialog
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities
import kotlin.math.max
import kotlin.math.roundToInt

private const val GL_TEXTURE_2D = 0x0DE1
private const val GL_RGBA8 = 0x8058

private data class SampleStream(val label: String, val url: String)

private val SAMPLE_STREAMS = listOf(
    SampleStream("BBB HLS", "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"),
    SampleStream("BBB 1080p MP4", "https://download.blender.org/demo/movies/BBB/bbb_sunflower_1080p_30fps_normal.mp4"),
    SampleStream("Tears HLS", "https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8"),
)

private val HWDEC_MODES = listOf("auto-safe", "vaapi-copy", "vaapi", "nvdec-copy", "nvdec", "no")

private data class Telemetry(
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val cacheSec: Double = 0.0,
    val paused: Boolean = false,
    val buffering: Boolean = false,
    val videoFps: Double = 0.0,
    val dropCount: Long = 0L,
    val voDropCount: Long = 0L,
    val width: Long = 0L,
    val height: Long = 0L,
    val hwdec: String = "—",
    val codec: String = "—",
    val cpuPct: Double = 0.0,
    val rssMb: Long = 0L,
    val glInfo: String = "—",
    val mpvRenderMs: Double = 0.0,
    val mpvDrawsPerSec: Int = 0,
    val uiFramesPerSec: Int = 0,
)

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

private fun extractDirectContext(skiaLayer: SkiaLayer?): DirectContext? {
    if (skiaLayer == null) return null
    return runCatching {
        val redrawerMethod = skiaLayer.javaClass.getMethod("getRedrawer\$skiko")
        val redrawer = redrawerMethod.invoke(skiaLayer) ?: return null
        val handlerField = generateSequence<Class<*>>(redrawer.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("contextHandler") }.getOrNull() }
            .firstOrNull() ?: return null
        handlerField.isAccessible = true
        val handler = handlerField.get(redrawer) ?: return null
        val ctxField = generateSequence<Class<*>>(handler.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("context") }.getOrNull() }
            .firstOrNull() ?: return null
        ctxField.isAccessible = true
        ctxField.get(handler) as? DirectContext
    }.onFailure {
        System.err.println("[mpv-spike] Failed to reflect Skia DirectContext: ${it.message}")
    }.getOrNull()
}

private class ProcCpuSampler {
    private var prevProcTicks = -1L
    private var prevWallNs = -1L

    fun sample(): Pair<Double, Long> {
        val cpuPct = runCatching {
            val stat = File("/proc/self/stat").readText()
            val afterComm = stat.substringAfterLast(") ").split(' ')
            val utime = afterComm[11].toLong()
            val stime = afterComm[12].toLong()
            val totalTicks = utime + stime
            val nowNs = System.nanoTime()
            val pct = if (prevProcTicks >= 0 && nowNs > prevWallNs) {
                val deltaSec = (totalTicks - prevProcTicks) / 100.0 // Linux USER_HZ = 100
                val wallSec = (nowNs - prevWallNs) / 1e9
                (deltaSec / wallSec) * 100.0
            } else {
                0.0
            }
            prevProcTicks = totalTicks
            prevWallNs = nowNs
            pct
        }.getOrDefault(0.0)

        val rssMb = runCatching {
            val line = File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("VmRSS:") }
            }
            val kb = line?.substringAfter("VmRSS:")?.trim()?.substringBefore(' ')?.toLongOrNull() ?: 0L
            kb / 1024L
        }.getOrDefault(0L)

        return cpuPct to rssMb
    }
}

private fun formatTime(seconds: Double): String {
    if (!seconds.isFinite() || seconds < 0) return "0:00"
    val total = seconds.toLong()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    MpvGlBridge.ensureLoaded()
    val initialUrl = args.firstOrNull()?.takeIf { it.isNotBlank() } ?: SAMPLE_STREAMS.first().url
    val initialHwdec = System.getenv("SPIKE_HWDEC")?.takeIf { it.isNotBlank() } ?: "auto-safe"

    application {
        val windowState = rememberWindowState(width = 1280.dp, height = 720.dp)
        Window(
            onCloseRequest = {
                MpvGlBridge.setFrameCallback(null)
                exitApplication()
            },
            title = "CloudStream Spike — Compose + libmpv GL FBO",
            state = windowState,
        ) {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFFF6B00))) {
                MpvSpikeScreen(
                    composeWindow = window,
                    initialUrl = initialUrl,
                    initialHwdec = initialHwdec,
                    isFullscreen = windowState.placement == WindowPlacement.Fullscreen,
                    onToggleFullscreen = {
                        windowState.placement = if (windowState.placement == WindowPlacement.Fullscreen) {
                            WindowPlacement.Floating
                        } else {
                            WindowPlacement.Fullscreen
                        }
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun MpvSpikeScreen(
    composeWindow: java.awt.Window,
    initialUrl: String,
    initialHwdec: String,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
) {
    val hazeState = remember { HazeState() }
    var activeUrl by remember { mutableStateOf(initialUrl) }
    var activeHwdec by remember { mutableStateOf(initialHwdec) }
    var blurEnabled by remember { mutableStateOf(true) }
    var flipY by remember { mutableStateOf(false) }
    var useFinish by remember { mutableStateOf(false) }
    var volume by remember { mutableFloatStateOf(100f) }
    var muted by remember { mutableStateOf(false) }
    var telemetry by remember { mutableStateOf(Telemetry()) }
    var controlsVisible by remember { mutableStateOf(true) }
    var lastPointerMoveNs by remember { mutableLongStateOf(System.nanoTime()) }
    var isDraggingSeek by remember { mutableStateOf(false) }
    var dragSeekFraction by remember { mutableFloatStateOf(0f) }
    var statusError by remember { mutableStateOf<String?>(null) }

    // Bumped only when libmpv signals a new frame (or on resize/flip toggle)
    val frameSignal = remember { mutableLongStateOf(0L) }
    val pendingRedraw = remember { AtomicBoolean(false) }
    val focusRequester = remember { FocusRequester() }
    val skiaLayer = remember(composeWindow) { findSkiaLayer(composeWindow) }

    // GPU texture ownership strictly lives on the GL render thread
    val glState = remember {
        object {
            var directContext: DirectContext? = null
            var glInitialized: Boolean = false
            var texWidth: Int = 0
            var texHeight: Int = 0
            var skiaImages: Array<Image?> = arrayOf(null, null)
            var activeSlot: Int = 0
            var lastRenderedSignal: Long = -1L
            var lastFlipY: Boolean = false
            var glInfo: String = "—"

            var mpvDrawCounter: Int = 0
            var uiFrameCounter: Int = 0
            var lastMpvRenderMs: Double = 0.0
            var lastRateResetNs: Long = System.nanoTime()
            var mpvDrawsPerSec: Int = 0
            var uiFramesPerSec: Int = 0
        }
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    DisposableEffect(Unit) {
        val rc = MpvGlBridge.nativeInitMpv(activeHwdec)
        if (rc < 0) {
            statusError = "mpv_initialize failed (rc=$rc)"
        } else {
            MpvGlBridge.setFrameCallback {
                if (pendingRedraw.compareAndSet(false, true)) {
                    SwingUtilities.invokeLater {
                        pendingRedraw.set(false)
                        frameSignal.longValue += 1L
                        skiaLayer?.needRedraw()
                    }
                }
            }
            MpvGlBridge.nativeLoadUrl(activeUrl)
        }
        onDispose {
            MpvGlBridge.setFrameCallback(null)
            runCatching {
                MpvGlBridge.nativeDetachFbos()
                for (i in glState.skiaImages.indices) {
                    glState.skiaImages[i]?.close()
                    glState.skiaImages[i] = null
                }
                MpvGlBridge.nativeDestroy()
            }
        }
    }

    // Auto-hide controls after 3s idle when playing
    LaunchedEffect(lastPointerMoveNs, telemetry.paused, isDraggingSeek) {
        controlsVisible = true
        if (!telemetry.paused && !isDraggingSeek) {
            delay(3000)
            controlsVisible = false
        }
    }

    // Poll telemetry cheaply every 500ms (no redraw triggered unless text changes)
    LaunchedEffect(Unit) {
        val sampler = ProcCpuSampler()
        while (true) {
            MpvGlBridge.nativeDrainEvents()
            val (cpu, rss) = sampler.sample()
            val now = System.nanoTime()
            val elapsedSec = max(0.001, (now - glState.lastRateResetNs) / 1e9)
            val mpvFps = (glState.mpvDrawCounter / elapsedSec).roundToInt()
            val uiFps = (glState.uiFrameCounter / elapsedSec).roundToInt()
            glState.mpvDrawCounter = 0
            glState.uiFrameCounter = 0
            glState.lastRateResetNs = now
            glState.mpvDrawsPerSec = mpvFps
            glState.uiFramesPerSec = uiFps

            telemetry = Telemetry(
                positionSec = MpvGlBridge.nativeGetDouble("time-pos", 0.0),
                durationSec = MpvGlBridge.nativeGetDouble("duration", 0.0),
                cacheSec = MpvGlBridge.nativeGetDouble("demuxer-cache-duration", 0.0),
                paused = MpvGlBridge.nativeGetFlag("pause", false),
                buffering = MpvGlBridge.nativeGetFlag("paused-for-cache", false) ||
                    (MpvGlBridge.nativeGetFlag("core-idle", false) && !MpvGlBridge.nativeGetFlag("pause", false)),
                videoFps = MpvGlBridge.nativeGetDouble("estimated-vf-fps", 0.0),
                dropCount = MpvGlBridge.nativeGetLong("drop-frame-count", 0L),
                voDropCount = MpvGlBridge.nativeGetLong("vo-drop-frame-count", 0L),
                width = MpvGlBridge.nativeGetLong("width", 0L),
                height = MpvGlBridge.nativeGetLong("height", 0L),
                hwdec = MpvGlBridge.nativeGetString("hwdec-current")?.ifBlank { "no" } ?: "no",
                codec = MpvGlBridge.nativeGetString("video-codec")?.substringBefore(' ') ?: "—",
                cpuPct = cpu,
                rssMb = rss,
                glInfo = glState.glInfo,
                mpvRenderMs = glState.lastMpvRenderMs,
                mpvDrawsPerSec = mpvFps,
                uiFramesPerSec = uiFps,
            )
            delay(500)
        }
    }

    val glassStyle = remember {
        HazeStyle(
            backgroundColor = Color(0xAA0E1016),
            tint = HazeTint(Color(0x660E1016)),
            blurRadius = 22.dp,
            noiseFactor = 0.04f,
        )
    }

    fun Modifier.maybeGlass(shape: androidx.compose.ui.graphics.Shape): Modifier =
        if (blurEnabled) {
            this.clip(shape).hazeEffect(state = hazeState, style = glassStyle)
        } else {
            this.clip(shape).background(Color(0xCC0E1016))
        }.border(1.dp, Color.White.copy(alpha = 0.14f), shape)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onPointerEvent(PointerEventType.Move) { lastPointerMoveNs = System.nanoTime() }
            .onPointerEvent(PointerEventType.Press) { lastPointerMoveNs = System.nanoTime() }
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    lastPointerMoveNs = System.nanoTime()
                    when (event.key) {
                        Key.Spacebar -> {
                            MpvGlBridge.nativeCommandString("cycle pause")
                            true
                        }
                        Key.DirectionLeft -> {
                            MpvGlBridge.nativeCommandString("seek -10 relative")
                            true
                        }
                        Key.DirectionRight -> {
                            MpvGlBridge.nativeCommandString("seek 10 relative")
                            true
                        }
                        Key.F, Key.F11 -> {
                            onToggleFullscreen()
                            true
                        }
                        Key.M -> {
                            muted = !muted
                            MpvGlBridge.nativeSetPropertyString("mute", if (muted) "yes" else "no")
                            true
                        }
                        else -> false
                    }
                } else false
            },
    ) {
        // ── Live GPU video surface (zero CPU readback) ─────────────────────
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = hazeState)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    MpvGlBridge.nativeCommandString("cycle pause")
                    lastPointerMoveNs = System.nanoTime()
                },
        ) {
            glState.uiFrameCounter++
            val w = size.width.toInt().coerceAtLeast(1)
            val h = size.height.toInt().coerceAtLeast(1)
            val signal = frameSignal.longValue // Subscribe Compose Canvas to mpv frame callbacks

            drawIntoCanvas { composeCanvas ->
                val nativeCanvas = composeCanvas.nativeCanvas
                val ctx = glState.directContext ?: extractDirectContext(skiaLayer)?.also {
                    glState.directContext = it
                    System.err.println("[mpv-spike] Acquired Skia DirectContext: $it")
                }
                if (ctx == null) {
                    statusError = "Waiting for Skia DirectContext from SkiaLayer…"
                    return@drawIntoCanvas
                }

                if (!glState.glInitialized) {
                    val rc = MpvGlBridge.nativeInitGlRenderContext()
                    if (rc < 0) {
                        statusError = "nativeInitGlRenderContext failed (rc=$rc)"
                        return@drawIntoCanvas
                    }
                    glState.glInitialized = true
                    glState.glInfo = MpvGlBridge.nativeGetGlInfo()
                }
                if (statusError != null) statusError = null

                val resized = (w != glState.texWidth || h != glState.texHeight || glState.skiaImages[0] == null || glState.skiaImages[1] == null)
                val flipChanged = (flipY != glState.lastFlipY)
                val shouldCallMpv = resized || flipChanged || (signal != glState.lastRenderedSignal)

                if (shouldCallMpv) {
                    // Flush Skia queued commands before mpv touches the shared GL context
                    ctx.flush()

                    if (resized) {
                        MpvGlBridge.nativeDetachFbos()
                        for (i in 0..1) {
                            glState.skiaImages[i]?.close()
                            glState.skiaImages[i] = null
                            val texId = MpvGlBridge.nativeCreateAndAttachTexture(i, w, h)
                            if (texId != 0) {
                                val backendTex = BackendTexture.makeGL(w, h, false, texId, GL_TEXTURE_2D, GL_RGBA8)
                                glState.skiaImages[i] = Image.adoptTextureFrom(
                                    ctx,
                                    backendTex,
                                    SurfaceOrigin.TOP_LEFT,
                                    ColorType.RGBA_8888,
                                )
                                backendTex.close()
                            }
                        }
                        glState.texWidth = w
                        glState.texHeight = h
                        glState.activeSlot = 0
                    }

                    val t0 = System.nanoTime()
                    val nextSlot = MpvGlBridge.nativeRenderFrame(w, h, flipY, resized || flipChanged, useFinish)
                    if (nextSlot in 0..1) {
                        glState.activeSlot = nextSlot
                        glState.lastMpvRenderMs = (System.nanoTime() - t0) / 1e6
                        glState.mpvDrawCounter++
                    }
                    glState.lastRenderedSignal = signal
                    glState.lastFlipY = flipY

                    // Tell Skia external GL calls mutated state (program, FBO, blend, textures, etc.)
                    ctx.resetGLAll()
                }

                val img = glState.skiaImages[glState.activeSlot]
                if (img != null) {
                    // mpv renders letterboxed video into the FBO at window aspect ratio, so draw 1:1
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

        // ── Top Bar (telemetry + quick toggles, no overlap) ────────────────
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .maybeGlass(RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    text = "CPU ${"%.1f".format(Locale.US, telemetry.cpuPct)}% | RAM ${telemetry.rssMb}MB | " +
                        "UI ${telemetry.uiFramesPerSec}fps | MPV ${telemetry.mpvDrawsPerSec}/s (${"%.2f".format(Locale.US, telemetry.mpvRenderMs)}ms) | " +
                        "${telemetry.width}x${telemetry.height} ${"%.1f".format(Locale.US, telemetry.videoFps)}fps | " +
                        "hw=${telemetry.hwdec} | drop=${telemetry.dropCount}/${telemetry.voDropCount}",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }

            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Row(
                    modifier = Modifier
                        .maybeGlass(RoundedCornerShape(12.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = telemetry.glInfo.substringBefore(" | ").take(28),
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                    SmallChip(label = if (blurEnabled) "Haze ON" else "Haze OFF", active = blurEnabled) {
                        blurEnabled = !blurEnabled
                    }
                    SmallChip(label = if (useFinish) "glFinish" else "glFlush", active = useFinish) {
                        useFinish = !useFinish
                    }
                    SmallChip(label = if (flipY) "FlipY ON" else "FlipY OFF", active = flipY) {
                        flipY = !flipY
                    }
                }
            }
        }

        // Error banner if init failed
        statusError?.let { err ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color(0xDD7F1D1D), RoundedCornerShape(12.dp))
                    .padding(18.dp),
            ) {
                Text(err, color = Color.White, fontSize = 14.sp)
            }
        }

        // ── Buffering indicator ────────────────────────────────────────────
        if (telemetry.buffering) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(42.dp),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 3.dp,
            )
        }

        // ── Bottom Controls Bar (frosted glass over live video) ────────────
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .maybeGlass(RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Seekbar row
                val dur = max(0.0, telemetry.durationSec)
                val pos = if (isDraggingSeek) dragSeekFraction * dur else telemetry.positionSec.coerceIn(0.0, max(0.0, dur))
                val fraction = if (dur > 0.0) (pos / dur).toFloat().coerceIn(0f, 1f) else 0f

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(formatTime(pos), color = Color.White, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    Slider(
                        value = fraction,
                        onValueChange = { f ->
                            isDraggingSeek = true
                            dragSeekFraction = f
                            lastPointerMoveNs = System.nanoTime()
                        },
                        onValueChangeFinished = {
                            if (dur > 0.0) {
                                MpvGlBridge.nativeCommandString("seek ${dragSeekFraction * dur} absolute")
                            }
                            isDraggingSeek = false
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${formatTime(dur)}  (+${"%.0f".format(Locale.US, telemetry.cacheSec)}s)",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }

                // Buttons row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(onClick = { MpvGlBridge.nativeCommandString("cycle pause") }) {
                        Icon(
                            if (telemetry.paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = "Play/Pause",
                            tint = Color.White,
                        )
                    }
                    IconButton(onClick = { MpvGlBridge.nativeCommandString("seek -10 relative") }) {
                        Icon(Icons.Default.Replay10, contentDescription = "-10s", tint = Color.White)
                    }
                    IconButton(onClick = { MpvGlBridge.nativeCommandString("seek 10 relative") }) {
                        Icon(Icons.Default.Forward10, contentDescription = "+10s", tint = Color.White)
                    }
                    IconButton(onClick = {
                        muted = !muted
                        MpvGlBridge.nativeSetPropertyString("mute", if (muted) "yes" else "no")
                    }) {
                        Icon(
                            if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "Mute",
                            tint = Color.White,
                        )
                    }
                    Slider(
                        value = if (muted) 0f else volume,
                        onValueChange = {
                            volume = it
                            muted = false
                            MpvGlBridge.nativeSetPropertyString("mute", "no")
                            MpvGlBridge.nativeSetPropertyString("volume", it.roundToInt().toString())
                        },
                        valueRange = 0f..100f,
                        modifier = Modifier.width(100.dp),
                    )

                    Spacer(Modifier.weight(1f))

                    // Sample stream presets + Local file
                    SAMPLE_STREAMS.forEach { sample ->
                        SmallChip(label = sample.label, active = activeUrl == sample.url) {
                            activeUrl = sample.url
                            MpvGlBridge.nativeLoadUrl(sample.url)
                        }
                    }
                    SmallChip(label = "Local…", active = false) {
                        val dlg = FileDialog(null as java.awt.Frame?, "Open Video", FileDialog.LOAD)
                        dlg.isVisible = true
                        val file = dlg.file
                        val dir = dlg.directory
                        if (file != null && dir != null) {
                            val full = File(dir, file).absolutePath
                            activeUrl = full
                            MpvGlBridge.nativeLoadUrl(full)
                        }
                    }

                    IconButton(onClick = onToggleFullscreen) {
                        Icon(
                            if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            contentDescription = "Fullscreen",
                            tint = Color.White,
                        )
                    }
                }

                // hwdec live switcher row
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("hwdec:", color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    HWDEC_MODES.forEach { mode ->
                        SmallChip(label = mode, active = activeHwdec == mode) {
                            activeHwdec = mode
                            MpvGlBridge.nativeSetPropertyString("hwdec", mode)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "codec=${telemetry.codec}  |  Space=Play  Arrows=±10s  F=Fullscreen  M=Mute",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
    }
}

@Composable
private fun SmallChip(label: String, active: Boolean, onClick: () -> Unit) {
    val bg = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.12f)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(label, color = Color.White, fontSize = 11.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
    }
}
