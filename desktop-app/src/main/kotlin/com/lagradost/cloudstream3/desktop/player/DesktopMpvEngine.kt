package com.lagradost.cloudstream3.desktop.player

import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost
import com.lagradost.cloudstream3.desktop.player.webview.NativePlayerBridge
import com.lagradost.cloudstream3.desktop.player.ytdl.DesktopYtDlpBinary
import com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.storage.DesktopDataStore
import com.sun.jna.Pointer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Headless controller for the native MPV core engine.
 * Decouples JNI pointer manipulation, background event loops, and hardware lifecycle from Compose.
 */
class DesktopMpvEngine(
    val scope: CoroutineScope,
    var playerState: PlayerState? = null,
    var onPlaybackReady: () -> Unit = {},
    var onPlaybackError: (String) -> Unit = {},
    var onFinished: () -> Unit = {},
    var onPositionChange: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> },
    var onEventLoopReady: ((handle: Pointer) -> Unit)? = null,
    @Volatile
    var isLive: Boolean = false,
) {
    @Volatile
    private var mpvHandle: Pointer? = null
    private val isDestroyed = AtomicBoolean(false)
    private val destroyCallbacks = mutableListOf<() -> Unit>()
    @Volatile
    private var destroyCompleted = false

    private fun isEffectiveLive(): Boolean = isLive || (playerState?._isLiveStream?.value == true)

    val nativeHandleValue: Long?
        get() = mpvHandle?.let { Pointer.nativeValue(it) }

    fun isHandleValid(): Boolean = mpvHandle != null && !isDestroyed.get()

    companion object {
        private const val LIVE_MARGIN_S = 6.0
    }

    private val _isPaused = MutableStateFlow(false)
    val isPaused = _isPaused.asStateFlow()

    private val _volume = MutableStateFlow(100.0)
    val volume = _volume.asStateFlow()

    private val _speed = MutableStateFlow(1.0)
    val speed = _speed.asStateFlow()

    private val trackManager = MpvTrackManager(playerState)
    private val eventLoop = MpvEventLoop(
        scope = scope,
        playerState = playerState,
        trackManager = trackManager,
        onPlaybackReady = { onPlaybackReady() },
        onPlaybackError = { err -> onPlaybackError(err) },
        onFinished = { onFinished() },
        onPositionChange = { pos, dur -> onPositionChange(pos, dur) },
        onEventLoopReady = onEventLoopReady,
        isLiveProvider = { isEffectiveLive() },
        isPausedFlow = _isPaused,
        volumeFlow = _volume,
        speedFlow = _speed,
        isDestroyed = isDestroyed,
    )

    fun updatePlayerState(state: PlayerState?) {
        playerState = state
        eventLoop.playerState = state
    }

    fun notifyLoadFile() {
        eventLoop.notifyLoadFile()
    }

    fun refreshTracksNow() {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        trackManager.pollTracksAndChapters(handle)
    }

    fun refreshStatsNow() {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        val ps = playerState ?: return
        trackManager.pollVideoStats(handle, ps)
    }

    /**
     * Initializes the native MPV instance and configures options before initialization.
     */
    fun createAndInitialize(
        canvasWid: Long,
        width: Int,
        height: Int,
        onPreInit: ((handle: Pointer, wid: Long, w: Int, h: Int) -> Unit)? = null,
        onPostInit: ((handle: Pointer) -> Unit)? = null,
        renderApiMode: Boolean = false,
    ): Pointer? {
        if (isDestroyed.get()) return null

        val lib = try {
            MpvLibrary.INSTANCE
        } catch (e: Throwable) {
            AppLogger.e("DesktopMpvEngine", "Exception loading libmpv: ${e.message}", e)
            destroy()
            onPlaybackError("MPV Engine error: ${e.message}")
            return null
        }

        val isLinux = com.lagradost.common.platform.PlatformPaths.currentOS == com.lagradost.common.platform.PlatformPaths.OS.LINUX
        if (!isLinux) {
            return initializeSingleHandle(lib, canvasWid, width, height, null, onPreInit, onPostInit)
        }
        if (renderApiMode) {
            val outcome = tryCreateAndInitLinuxGlHandle(lib, width, height, onPreInit)
            if (outcome.handle != null && outcome.initCode >= 0) {
                mpvHandle = outcome.handle
                return finishInitialization(lib, outcome.handle, onPostInit)
            }
            destroy()
            onPlaybackError(
                "MPV OpenGL render init failed (code=${outcome.initCode}${outcome.reason?.let { ", detail=$it" }.orEmpty()}).",
            )
            return null
        }

        val attempts = PlayerConfig.resolveLinuxGpuInitAttempts()
        var lastInitCode = -1
        var lastFailureReason: String? = null
        val triedLabels = mutableListOf<String>()
        for ((idx, attempt) in attempts.withIndex()) {
            if (isDestroyed.get()) return null
            val outcome = tryCreateAndInitLinuxHandle(lib, canvasWid, width, height, attempt, onPreInit)
            if (outcome.handle != null && outcome.initCode >= 0) {
                mpvHandle = outcome.handle
                return finishInitialization(lib, outcome.handle, onPostInit)
            }
            lastInitCode = outcome.initCode
            if (!outcome.reason.isNullOrBlank()) {
                lastFailureReason = outcome.reason
            }
            val codeTag = outcome.reason?.takeIf { it.isNotBlank() } ?: "code=${outcome.initCode}"
            triedLabels += "${attempt.label}(vo=${attempt.vo},$codeTag)"
            AppLogger.w(
                "DesktopMpvEngine",
                "Linux MPV init attempt ${idx + 1}/${attempts.size} (${attempt.label}) failed ($codeTag); trying fallback.",
            )
        }

        destroy()
        val displayEnv = System.getenv("DISPLAY")?.takeIf { it.isNotBlank() } ?: "<unset>"
        val sessionType = System.getenv("XDG_SESSION_TYPE")?.takeIf { it.isNotBlank() } ?: "<unset>"
        val reasonSuffix = lastFailureReason?.let { ", detail=$it" }.orEmpty()
        onPlaybackError(
            "MPV initialization failed (last code $lastInitCode, tried=${triedLabels.joinToString(", ")}, DISPLAY=$displayEnv, session=$sessionType$reasonSuffix).",
        )
        return null
    }

    private fun configureCommonMpvOptions(
        lib: MpvLibrary,
        handle: Pointer,
        canvasWid: Long,
    ) {
        // Disable native UI since we draw our own Compose / WebView UI
        lib.mpv_set_option_string(handle, "osc", "no")
        lib.mpv_set_option_string(handle, "osd-level", "0")
        lib.mpv_set_option_string(handle, "osd-bar", "no")

        // Apply user preferences (including VO driver, scalers, tone-mapping, and shaders)
        PlayerConfig.applyMpvSettings(handle, lib)

        if (canvasWid != 0L) {
            lib.mpv_set_option_string(handle, "wid", canvasWid.toString())
        }
        lib.mpv_set_option_string(handle, "input-default-bindings", "no")
        lib.mpv_set_option_string(handle, "input-vo-keyboard", "no")
        lib.mpv_set_option_string(handle, "save-position-on-quit", "no")
        lib.mpv_set_option_string(handle, "resume-playback", "no")
        lib.mpv_set_option_string(handle, "keep-open", "yes")

        val ytdlBinary = DesktopYtDlpBinary()
        if (ytdlBinary.isInstalled()) {
            val binaryPath = ytdlBinary.getBinaryFile().absolutePath.replace("\\", "/")
            lib.mpv_set_option_string(handle, "ytdl", "yes")
            lib.mpv_set_option_string(handle, "script-opts", "ytdl_hook-ytdl_path=$binaryPath")
            AppLogger.i("DesktopMpvEngine", "Embedded yt-dlp hook enabled: $binaryPath")
        } else {
            lib.mpv_set_option_string(handle, "ytdl", "no")
        }
        lib.mpv_set_option_string(handle, "idle", "yes")
    }

    private data class LinuxInitOutcome(
        val handle: Pointer?,
        val initCode: Int,
        val reason: String? = null,
    )

    private fun drainMpvFailureDetail(lib: MpvLibrary, handle: Pointer, attemptLabel: String): String? {
        var lastError: String? = null
        repeat(64) {
            val evPtr = lib.mpv_wait_event(handle, 0.0) ?: return@repeat
            val ev = MpvLibrary.MpvEvent(evPtr)
            if (ev.event_id == 0) return lastError
            if (ev.event_id == 2 && ev.data != null) {
                val logMsg = MpvLibrary.MpvEventLogMessage(ev.data)
                val level = logMsg.level?.lowercase().orEmpty()
                val prefix = logMsg.prefix?.trim().orEmpty()
                val text = logMsg.text?.trim()?.replace('\n', ' ').orEmpty()
                if (text.isNotBlank() && level in listOf("fatal", "error", "warn")) {
                    if (level == "fatal" || level == "error") {
                        AppLogger.e("DesktopMpvEngine:mpv", "[$attemptLabel/$prefix] $text")
                        lastError = text.take(160)
                    } else {
                        AppLogger.w("DesktopMpvEngine:mpv", "[$attemptLabel/$prefix] $text")
                    }
                }
            }
        }
        return lastError
    }

    private fun tryCreateAndInitLinuxGlHandle(
        lib: MpvLibrary,
        width: Int,
        height: Int,
        onPreInit: ((handle: Pointer, wid: Long, w: Int, h: Int) -> Unit)?,
    ): LinuxInitOutcome {
        runCatching { DesktopPlayerNativeHost.current.onBeforeMpvInit() }
        val handle = try {
            lib.mpv_create()
        } catch (e: Throwable) {
            AppLogger.e("DesktopMpvEngine", "mpv_create threw (linux-gl): ${e.message}", e)
            return LinuxInitOutcome(null, -1, "mpv_create:${e.javaClass.simpleName}")
        }
        if (handle == null) {
            return LinuxInitOutcome(null, -1, "mpv_create=null")
        }

        mpvHandle = handle
        return try {
            configureCommonMpvOptions(lib, handle, canvasWid = 0L)
            lib.mpv_set_option_string(handle, "input-cursor", "no")
            onPreInit?.invoke(handle, 0L, width, height)
            lib.mpv_set_option_string(handle, "vo", "libmpv")
            lib.mpv_set_option_string(handle, "gpu-api", "opengl")
            lib.mpv_set_option_string(handle, "force-window", "no")
            // vo=libmpv uses vo_gpu, which does not support vo_gpu_next's "spline" tone-mapping curve.
            val toneMapping = DesktopDataStore.getKey<String>(PlayerConfig.PREF_HDR_TONE_MAPPING) ?: "spline"
            if (toneMapping.equals("spline", ignoreCase = true)) {
                lib.mpv_set_option_string(handle, "tone-mapping", "bt.2390")
            }
            // hwdec is applied by PlayerConfig.applyMpvSettings; keep auto-safe if unset.
            val hwdecPref = DesktopDataStore.getKey<String>(PlayerConfig.PREF_HWDEC)?.takeIf { it.isNotBlank() } ?: "auto-safe"
            lib.mpv_set_option_string(handle, "hwdec", hwdecPref)

            AppLogger.i("DesktopMpvEngine", "Initializing Linux MPV render API (vo=libmpv, gpu-api=opengl, hwdec=$hwdecPref)")
            lib.mpv_request_log_messages(handle, "info")
            val initCode = lib.mpv_initialize(handle)
            if (initCode < 0) {
                val detail = drainMpvFailureDetail(lib, handle, "linux-gl")
                mpvHandle = null
                runCatching { lib.mpv_terminate_destroy(handle) }
                runCatching { DesktopPlayerNativeHost.current.onMpvDestroyed() }
                LinuxInitOutcome(null, initCode, detail)
            } else {
                runCatching { DesktopPlayerNativeHost.current.onAfterMpvInit() }
                LinuxInitOutcome(handle, initCode)
            }
        } catch (e: Throwable) {
            AppLogger.e("DesktopMpvEngine", "Exception during Linux GL MPV init: ${e.message}", e)
            mpvHandle = null
            runCatching { lib.mpv_terminate_destroy(handle) }
            runCatching { DesktopPlayerNativeHost.current.onMpvDestroyed() }
            LinuxInitOutcome(null, -1, e.message?.take(120) ?: e.javaClass.simpleName)
        }
    }

    private fun tryCreateAndInitLinuxHandle(
        lib: MpvLibrary,
        canvasWid: Long,
        width: Int,
        height: Int,
        attempt: PlayerConfig.LinuxGpuInitAttempt,
        onPreInit: ((handle: Pointer, wid: Long, w: Int, h: Int) -> Unit)?,
    ): LinuxInitOutcome {
        runCatching { DesktopPlayerNativeHost.current.onBeforeMpvInit() }
        val handle = try {
            lib.mpv_create()
        } catch (e: Throwable) {
            AppLogger.e("DesktopMpvEngine", "mpv_create threw (${attempt.label}): ${e.message}", e)
            return LinuxInitOutcome(null, -1, "mpv_create:${e.javaClass.simpleName}")
        }
        if (handle == null) {
            AppLogger.e("DesktopMpvEngine", "mpv_create returned null (${attempt.label})")
            return LinuxInitOutcome(null, -1, "mpv_create=null")
        }

        mpvHandle = handle
        return try {
            configureCommonMpvOptions(lib, handle, canvasWid)
            lib.mpv_set_option_string(handle, "input-cursor", "no")
            onPreInit?.invoke(handle, canvasWid, width, height)
            lib.mpv_set_option_string(handle, "vo", attempt.vo)
            if (attempt.vo != "x11") {
                lib.mpv_set_option_string(handle, "gpu-api", attempt.gpuApi)
                lib.mpv_set_option_string(handle, "gpu-context", attempt.gpuContext)
                attempt.gpuHwdecInterop?.let { interop ->
                    lib.mpv_set_option_string(handle, "gpu-hwdec-interop", interop)
                }
            }
            lib.mpv_set_option_string(handle, "hwdec", attempt.hwdec)

            AppLogger.i(
                "DesktopMpvEngine",
                "Initializing Linux MPV (${attempt.label}: vo=${attempt.vo}, gpu-context=${attempt.gpuContext}, hwdec=${attempt.hwdec})",
            )
            lib.mpv_request_log_messages(handle, "v")
            val checkSwRenderer = attempt.vo != "x11" && isLinuxSoftwareFallbackAllowed()
            val initCode = lib.mpv_initialize(handle)
            if (initCode < 0) {
                val detail = drainMpvFailureDetail(lib, handle, attempt.label)
                mpvHandle = null
                runCatching { lib.mpv_terminate_destroy(handle) }
                runCatching { DesktopPlayerNativeHost.current.onMpvDestroyed() }
                LinuxInitOutcome(null, initCode, detail)
            } else if (checkSwRenderer && detectSoftwareGlRenderer(lib, handle, attempt.label)) {
                mpvHandle = null
                runCatching { lib.mpv_terminate_destroy(handle) }
                runCatching { DesktopPlayerNativeHost.current.onMpvDestroyed() }
                LinuxInitOutcome(null, -1, "software-gl")
            } else {
                lib.mpv_request_log_messages(handle, "info")
                runCatching { DesktopPlayerNativeHost.current.onAfterMpvInit() }
                LinuxInitOutcome(handle, initCode)
            }
        } catch (e: Throwable) {
            AppLogger.e("DesktopMpvEngine", "Exception during Linux MPV attempt (${attempt.label}): ${e.message}", e)
            mpvHandle = null
            runCatching { lib.mpv_terminate_destroy(handle) }
            runCatching { DesktopPlayerNativeHost.current.onMpvDestroyed() }
            LinuxInitOutcome(null, -1, e.message?.take(120) ?: e.javaClass.simpleName)
        }
    }

    private fun initializeSingleHandle(
        lib: MpvLibrary,
        canvasWid: Long,
        width: Int,
        height: Int,
        attempt: PlayerConfig.LinuxGpuInitAttempt?,
        onPreInit: ((handle: Pointer, wid: Long, w: Int, h: Int) -> Unit)?,
        onPostInit: ((handle: Pointer) -> Unit)?,
    ): Pointer? {
        try {
            val handle = lib.mpv_create() ?: run {
                AppLogger.e("DesktopMpvEngine", "Failed to create MPV instance (mpv_create returned null)")
                onPlaybackError("Failed to initialize MPV Engine.")
                return null
            }
            mpvHandle = handle

            configureCommonMpvOptions(lib, handle, canvasWid)
            onPreInit?.invoke(handle, canvasWid, width, height)

            AppLogger.i("DesktopMpvEngine", "Initializing embedded MPV Engine")
            val initCode = lib.mpv_initialize(handle)
            if (initCode < 0) {
                AppLogger.e("DesktopMpvEngine", "mpv_initialize failed with code: $initCode")
                destroy()
                onPlaybackError("MPV initialization failed (code $initCode).")
                return null
            }

            return finishInitialization(lib, handle, onPostInit)
        } catch (e: Throwable) {
            AppLogger.e("DesktopMpvEngine", "Exception during MPV creation: ${e.message}", e)
            destroy()
            onPlaybackError("MPV Engine error: ${e.message}")
            return null
        }
    }

    private fun finishInitialization(
        lib: MpvLibrary,
        handle: Pointer,
        onPostInit: ((handle: Pointer) -> Unit)?,
    ): Pointer {
        lib.mpv_request_log_messages(handle, "info")
        onPostInit?.invoke(handle)

        val actualVo = MpvLibrary.getPropertyString(handle, "current-vo")
        val actualHwdec = MpvLibrary.getPropertyString(handle, "hwdec-current")
        AppLogger.i("DesktopMpvEngine", "MPV Engine initialized successfully: vo=$actualVo, hwdec=$actualHwdec")

        eventLoop.start(handle)
        return handle
    }

    fun executeCommand(command: String): Int {
        val handle = mpvHandle ?: return -1
        if (isDestroyed.get()) return -1
        return try {
            if (command.trimStart().substringBefore(' ') == "seek") eventLoop.notifySeek()
            MpvLibrary.INSTANCE.mpv_command_string(handle, command)
        } catch (e: Throwable) {
            AppLogger.e("DesktopMpvEngine", "executeCommand error for '$command': ${e.message}")
            -1
        }
    }

    fun executeCommandArray(args: Array<String?>): Int {
        val handle = mpvHandle ?: return -1
        if (isDestroyed.get()) return -1
        return try {
            if (args.firstOrNull() == "seek") eventLoop.notifySeek()
            MpvLibrary.INSTANCE.mpv_command(handle, args)
        } catch (e: Throwable) {
            AppLogger.e("DesktopMpvEngine", "executeCommandArray error: ${e.message}")
            -1
        }
    }

    fun setPropertyString(property: String, value: String): Int {
        val handle = mpvHandle ?: return -1
        if (isDestroyed.get()) return -1
        return try {
            MpvLibrary.INSTANCE.mpv_set_property_string(handle, property, value)
        } catch (e: Throwable) {
            AppLogger.e("DesktopMpvEngine", "setPropertyString error for '$property': ${e.message}")
            -1
        }
    }

    fun getPropertyString(property: String): String? {
        val handle = mpvHandle ?: return null
        if (isDestroyed.get()) return null
        return try {
            MpvLibrary.getPropertyString(handle, property)
        } catch (e: Throwable) {
            null
        }
    }

    fun getPropertyDouble(property: String, def: Double = 0.0): Double {
        val handle = mpvHandle ?: return def
        if (isDestroyed.get()) return def
        return try {
            MpvLibrary.getPropertyDouble(handle, property, def)
        } catch (e: Throwable) {
            def
        }
    }

    fun configureYtDlpIfInstalled() {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        val ytdlBinary = DesktopYtDlpBinary()
        if (ytdlBinary.isInstalled()) {
            val binaryPath = ytdlBinary.getBinaryFile().absolutePath.replace("\\", "/")
            setPropertyString("ytdl", "yes")
            setPropertyString("script-opts", "ytdl_hook-ytdl_path=$binaryPath")
            AppLogger.i("DesktopMpvEngine", "Dynamic yt-dlp hook applied: $binaryPath")
        }
    }

    fun loadFile(
        url: String,
        startPositionMs: Long = 0,
        headers: Map<String, String>? = null,
        subtitles: List<SubtitleFile> = emptyList(),
    ) {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return

        scope.launch(Dispatchers.IO) {
            eventLoop.notifyLoadFile()

            headers?.forEach { (key, value) ->
                MpvLibrary.INSTANCE.mpv_set_property_string(handle, "http-header-fields", "$key: $value")
            }

            if (startPositionMs > 0) {
                MpvLibrary.INSTANCE.mpv_set_property_string(handle, "start", "${startPositionMs / 1000.0}")
            } else {
                MpvLibrary.INSTANCE.mpv_set_property_string(handle, "start", "none")
            }

            val command = "loadfile \"$url\" replace"
            MpvLibrary.INSTANCE.mpv_command_string(handle, command)

            val candidateLangs = LanguagePriorityHelper.getOrderedSubtitleLanguages()
            val subEnabled = DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_SUB_ENABLED)
                ?: (DesktopDataStore.getKey<String>(PlayerConfig.PREF_PREFERRED_SUB_LANG) != "off")
            var hasSelectedOne = false

            subtitles.forEach { sub ->
                if (sub.url.isNotBlank()) {
                    val langTag = sub.langTag ?: sub.lang
                    val matchesPreferred = subEnabled && !hasSelectedOne && candidateLangs.any { prefLang ->
                        LanguageMatcher.matchesSubtitleTrack(lang = sub.langTag, title = sub.lang, name = sub.lang, prefLangCode = prefLang)
                    }
                    val flag = when {
                        !subEnabled -> "no"
                        matchesPreferred -> {
                            hasSelectedOne = true
                            "select"
                        }
                        else -> "auto"
                    }
                    val subCommand = "sub-add \"${sub.url}\" $flag \"${sub.lang}\" \"$langTag\""
                    MpvLibrary.INSTANCE.mpv_command_string(handle, subCommand)
                }
            }
        }
    }

    fun liveRange(): Pair<Double, Double>? {
        val handle = mpvHandle ?: return null
        val state = MpvLibrary.getPropertyString(handle, "demuxer-cache-state") ?: return null
        val ranges = Regex("""\{"start":(-?[\d.eE+-]+),"end":(-?[\d.eE+-]+)\}""").findAll(state.substringAfter("seekable-ranges", ""))
            .mapNotNull { m ->
                val s = m.groupValues[1].toDoubleOrNull()
                val e = m.groupValues[2].toDoubleOrNull()
                if (s != null && e != null && e > s) s to e else null
            }.toList()
        if (ranges.isEmpty()) return null
        val pos = eventLoop.lastPos
        return ranges.firstOrNull { pos >= it.first - 1.0 && pos <= it.second + 1.0 } ?: ranges.last()
    }

    private fun liveTarget(wanted: Double): Double {
        val (start, end) = liveRange() ?: return eventLoop.lastPos
        val low = start + 0.3
        val high = maxOf(low, if (end - LIVE_MARGIN_S > low) end - LIVE_MARGIN_S else (start + end) / 2.0)
        val target = wanted.coerceIn(low, high)
        if (target != wanted) {
            AppLogger.i("DesktopMpvEngine", "Live seek to ${"%.1f".format(wanted)} clamped to buffer reserve: ${"%.1f".format(target)} (range ${"%.1f".format(start)}..${"%.1f".format(end)})")
        }
        return target
    }

    fun seekTo(positionMs: Long) {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        scope.launch(Dispatchers.IO) {
            val target = if (isEffectiveLive()) liveTarget(positionMs / 1000.0) else positionMs / 1000.0
            val sec = String.format(Locale.ROOT, "%.3f", target)
            eventLoop.notifySeek()
            MpvLibrary.INSTANCE.mpv_command_string(handle, "seek $sec absolute")
        }
    }

    fun seekBy(offsetMs: Long) {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        scope.launch(Dispatchers.IO) {
            eventLoop.notifySeek()
            if (isEffectiveLive()) {
                val target = liveTarget(eventLoop.lastPos + offsetMs / 1000.0)
                val sec = String.format(Locale.ROOT, "%.3f", target)
                MpvLibrary.INSTANCE.mpv_command_string(handle, "seek $sec absolute")
            } else {
                val offsetSec = offsetMs / 1000.0
                MpvLibrary.INSTANCE.mpv_command_string(handle, "seek $offsetSec relative")
            }
        }
    }

    fun togglePause() {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        scope.launch(Dispatchers.IO) {
            val current = _isPaused.value
            MpvLibrary.INSTANCE.mpv_set_property_string(handle, "pause", if (current) "no" else "yes")
        }
    }

    fun pause() {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        scope.launch(Dispatchers.IO) {
            val res = MpvLibrary.INSTANCE.mpv_set_property_string(handle, "pause", "yes")
            if (res < 0) {
                MpvLibrary.INSTANCE.mpv_command_string(handle, "set pause yes")
            }
        }
    }

    fun play() {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        scope.launch(Dispatchers.IO) {
            val res = MpvLibrary.INSTANCE.mpv_set_property_string(handle, "pause", "no")
            if (res < 0) {
                MpvLibrary.INSTANCE.mpv_command_string(handle, "set pause no")
            }
        }
    }

    fun stop() {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        scope.launch(Dispatchers.IO) {
            try {
                MpvLibrary.INSTANCE.mpv_command_string(handle, "stop")
            } catch (e: Throwable) {
                AppLogger.w("DesktopMpvEngine", "Error stopping MPV: ${e.message}")
            }
        }
    }

    fun setSpeed(newSpeed: Double) {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        scope.launch(Dispatchers.IO) {
            MpvLibrary.INSTANCE.mpv_set_property_string(handle, "speed", newSpeed.toString())
        }
    }

    fun setVolume(newVolume: Double) {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        scope.launch(Dispatchers.IO) {
            MpvLibrary.INSTANCE.mpv_set_property_string(handle, "volume", newVolume.toString())
        }
    }

    fun toggleMute() {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        scope.launch(Dispatchers.IO) {
            MpvLibrary.INSTANCE.mpv_command_string(handle, "cycle mute")
        }
    }

    fun setMute(isMuted: Boolean) {
        val handle = mpvHandle ?: return
        if (isDestroyed.get()) return
        scope.launch(Dispatchers.IO) {
            MpvLibrary.INSTANCE.mpv_set_property_string(handle, "mute", if (isMuted) "yes" else "no")
        }
    }

    private fun isLinuxSoftwareFallbackAllowed(): Boolean {
        if (!System.getenv("CS3_MPV_GPU_CONTEXT").isNullOrBlank()) return false
        val prefVo = DesktopDataStore.getKey<String>(PlayerConfig.PREF_VO_DRIVER)
        return prefVo.isNullOrBlank() || prefVo == "gpu"
    }

    private fun detectSoftwareGlRenderer(lib: MpvLibrary, handle: Pointer, attemptLabel: String): Boolean {
        repeat(96) {
            val evPtr = lib.mpv_wait_event(handle, 0.0) ?: return false
            val ev = MpvLibrary.MpvEvent(evPtr)
            if (ev.event_id == 0) return false
            if (ev.event_id == 2 && ev.data != null) {
                val msg = MpvLibrary.MpvEventLogMessage(ev.data).text.orEmpty()
                val isSoftware = msg.contains("Detected suspected software renderer", ignoreCase = true) ||
                    (msg.contains("GL_RENDERER", ignoreCase = true) && (
                        msg.contains("llvmpipe", ignoreCase = true) ||
                            msg.contains("softpipe", ignoreCase = true) ||
                            msg.contains("swrast", ignoreCase = true)
                        ))
                if (isSoftware) {
                    AppLogger.w(
                        "DesktopMpvEngine",
                        "Linux software GL detected during $attemptLabel (${msg.trim()}); advancing fallback ladder.",
                    )
                    return true
                }
            }
        }
        return false
    }

    private fun markDestroyCompletedAndFlush() {
        synchronized(destroyCallbacks) {
            destroyCompleted = true
        }
        flushDestroyCallbacks()
    }

    private fun flushDestroyCallbacks() {
        val pending = synchronized(destroyCallbacks) {
            if (destroyCallbacks.isEmpty()) return
            destroyCallbacks.toList().also { destroyCallbacks.clear() }
        }
        pending.forEach { cb ->
            runCatching { cb() }.onFailure { t ->
                AppLogger.w("DesktopMpvEngine", "Post-destroy callback failed: ${t.message}")
            }
        }
    }

    fun destroy(onDestroyed: (() -> Unit)? = null) {
        if (onDestroyed != null) {
            synchronized(destroyCallbacks) {
                if (!destroyCompleted) {
                    destroyCallbacks.add(onDestroyed)
                } else {
                    runCatching { onDestroyed() }
                }
            }
        }
        if (!isDestroyed.compareAndSet(false, true)) {
            if (destroyCompleted) flushDestroyCallbacks()
            return
        }

        val handle = mpvHandle
        mpvHandle = null
        val eventJob = eventLoop.cancelAndDetachJob()

        if (handle == null) {
            markDestroyCompletedAndFlush()
            return
        }

        Thread({
            try {
                NativePlayerBridge.stopMpvSync(Pointer.nativeValue(handle))
            } catch (e: Throwable) {
                AppLogger.w("DesktopMpvEngine", "Error stopping WebView sync: ${e.message}")
            }
            // Wait for MpvEventLoop to leave mpv_wait_event before mpv_terminate_destroy destroys libmpv queues.
            runCatching { MpvLibrary.INSTANCE.mpv_wakeup(handle) }
            runCatching {
                runBlocking {
                    withTimeoutOrNull(1500L) {
                        eventJob?.join()
                    }
                }
            }
            try {
                AppLogger.i("DesktopMpvEngine", "Terminating native MPV instance off EDT...")
                MpvLibrary.INSTANCE.mpv_command_string(handle, "stop")
                MpvLibrary.INSTANCE.mpv_terminate_destroy(handle)
            } catch (e: Throwable) {
                AppLogger.w("DesktopMpvEngine", "Error during MPV destroy: ${e.message}")
            } finally {
                runCatching { DesktopPlayerNativeHost.current.onMpvDestroyed() }
                markDestroyCompletedAndFlush()
            }
        }, "cs3-mpv-destroy").apply {
            isDaemon = true
            start()
        }
    }
}
