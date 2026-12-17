package com.lagradost.cloudstream3.desktop.player

import com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState
import com.lagradost.common.logging.AppLogger
import com.sun.jna.Pointer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Background event processing loop for the native MPV engine.
 * Dispatches property changes, log diagnostics, track updates, and error events.
 */
internal class MpvEventLoop(
    private val scope: CoroutineScope,
    @Volatile var playerState: PlayerState?,
    private val trackManager: MpvTrackManager,
    private val onPlaybackReady: () -> Unit,
    private val onPlaybackError: (String) -> Unit,
    private val onFinished: () -> Unit,
    private val onPositionChange: (positionMs: Long, durationMs: Long) -> Unit,
    private val onEventLoopReady: ((handle: Pointer) -> Unit)?,
    private val isLiveProvider: () -> Boolean,
    private val isPausedFlow: MutableStateFlow<Boolean>,
    private val volumeFlow: MutableStateFlow<Double>,
    private val speedFlow: MutableStateFlow<Double>,
    private val isDestroyed: AtomicBoolean,
) {
    companion object {
        private const val LIVE_STALL_MS = 12_000L
        private const val MIN_GENUINE_EOF_DURATION_SEC = 60.0

        /**
         * Declared durations are frequently longer than the playable content (missing final
         * segment, padding, ad slate). Requiring 85% here rejected genuine end-of-file and
         * routed it to the premature-error path, so completion never ran. 75% still rejects
         * mid-stream drops while accepting a real end-of-file on an inflated timeline.
         */
        private const val MIN_GENUINE_EOF_RATIO = 0.75

        /** Stale samples emitted by an outgoing file before MPV_EVENT_START_FILE must be ignored. */
        internal fun shouldIgnoreSampleDuringTransition(
            waitingForReset: Boolean,
            hasStartedCurrentFile: Boolean,
        ): Boolean = waitingForReset && !hasStartedCurrentFile

        internal const val INITIAL_BUFFER_TARGET_SEC = 5.0
        internal const val LIVE_BUFFER_TARGET_SEC = 3.0
        private val CACHE_EOF_REGEX = Regex(""""eof"\s*:\s*true""")
        private val FAILED_DECODER_CODEC_REGEX = Regex("""failed to initialize a decoder for codec '([^']+)'""", RegexOption.IGNORE_CASE)

        internal fun extractFailedDecoderCodec(text: String): String? =
            FAILED_DECODER_CODEC_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }

        internal fun detectVideoDecoderFailure(
            prefix: String,
            text: String,
            seenOpenH264Failure: Boolean,
        ): String? {
            if (prefix != "vd") return null
            val codec = extractFailedDecoderCodec(text) ?: return null
            val lowerCodec = codec.lowercase()
            return if ((lowerCodec == "h264" || lowerCodec.contains("avc")) &&
                (seenOpenH264Failure || com.lagradost.common.platform.PlatformPaths.currentOS == com.lagradost.common.platform.PlatformPaths.OS.LINUX)
            ) {
                "Unsupported video codec '$codec' (system OpenH264/FFmpeg H.264 decoder unavailable or stubbed)"
            } else {
                "Unsupported video codec '$codec' (system decoder unavailable)"
            }
        }

        internal fun isDemuxerCacheEof(cacheStateJson: String?): Boolean =
            !cacheStateJson.isNullOrBlank() && CACHE_EOF_REGEX.containsMatchIn(cacheStateJson)

        internal fun resolveInitialBufferTargetSec(
            durSec: Double,
            posSec: Double,
            isLive: Boolean,
        ): Double {
            val baseTarget = if (isLive) LIVE_BUFFER_TARGET_SEC else INITIAL_BUFFER_TARGET_SEC
            if (durSec <= 0.0) return baseTarget
            val remaining = (durSec - posSec.coerceAtLeast(0.0) - 0.25).coerceAtLeast(0.2)
            return minOf(baseTarget, remaining)
        }

        internal fun isInitialBufferReady(
            hasStartedFile: Boolean,
            waitingForReset: Boolean,
            pausedForCache: Boolean,
            demuxerCacheSec: Double,
            posSec: Double,
            durSec: Double,
            cacheEof: Boolean,
            voConfigured: Boolean,
            isAudioOnly: Boolean,
            isPausedByUser: Boolean,
            isLive: Boolean,
        ): Boolean {
            if (!hasStartedFile || waitingForReset) return false
            if (pausedForCache) return false
            if (!isAudioOnly && !voConfigured) return false
            val targetSec = resolveInitialBufferTargetSec(durSec, posSec, isLive)
            if (demuxerCacheSec >= targetSec || cacheEof) {
                return true
            }
            return isPausedByUser && cacheEof
        }

        internal fun resolveRuntimeLiveState(
            currentLive: Boolean,
            hasStartedFile: Boolean,
            hasEverPlayed: Boolean,
            posSec: Double,
            durSec: Double,
            isSeekable: Boolean,
            manifestLive: Boolean?,
        ): Boolean {
            if (manifestLive != null) return manifestLive
            if (!hasStartedFile) return false
            if (durSec > 0.0 || isSeekable) return false
            if (hasEverPlayed && posSec > 1.0) return true
            return currentLive
        }
    }

    private fun isGenuineEndOfFile(posSec: Double, durSec: Double): Boolean {
        if (durSec < MIN_GENUINE_EOF_DURATION_SEC) return false
        return posSec >= durSec * MIN_GENUINE_EOF_RATIO ||
            (durSec > 120.0 && posSec >= durSec - 10.0)
    }

    @Volatile
    var lastPos = 0.0

    @Volatile
    var lastDur = 0.0

    @Volatile
    var lastDemuxerCacheSec = 0.0

    @Volatile
    private var peakInitialCacheSec = 0.0

    @Volatile
    var hasEverPlayed = false

    @Volatile
    var waitingForTimePosReset = false

    @Volatile
    var hasStartedCurrentFile = true

    @Volatile
    private var bufferingSince = 0L
    private var lastLiveRecoveryMs = 0L

    private var eventJob: Job? = null

    fun notifyLoadFile() {
        waitingForTimePosReset = true
        hasStartedCurrentFile = false
        hasEverPlayed = false
        lastPos = 0.0
        lastDur = 0.0
        lastDemuxerCacheSec = 0.0
        peakInitialCacheSec = 0.0
    }

    fun stop() {
        cancelAndDetachJob()
    }

    internal fun cancelAndDetachJob(): Job? {
        val job = eventJob
        eventJob = null
        job?.cancel()
        return job
    }

    fun start(handle: Pointer) {
        onEventLoopReady?.invoke(handle)

        eventJob = scope.launch(Dispatchers.IO) {
            val lib = MpvLibrary.INSTANCE
            lib.mpv_observe_property(handle, 1L, "time-pos", 5) // Double
            lib.mpv_observe_property(handle, 2L, "duration", 5) // Double
            lib.mpv_observe_property(handle, 3L, "pause", 3) // Flag
            lib.mpv_observe_property(handle, 4L, "eof-reached", 3) // Flag
            lib.mpv_observe_property(handle, 5L, "volume", 5) // Double
            lib.mpv_observe_property(handle, 6L, "speed", 5) // Double
            lib.mpv_observe_property(handle, 7L, "core-idle", 3) // Flag
            lib.mpv_observe_property(handle, 8L, "paused-for-cache", 3) // Flag
            lib.mpv_observe_property(handle, 9L, "mute", 3) // Flag
            lib.mpv_observe_property(handle, 10L, "seekable", 3) // Flag
            lib.mpv_observe_property(handle, 11L, "demuxer-cache-duration", 5) // Double

            var lastPositionPollMs = 0L
            var lastTrackPollMs = 0L
            var lastStatsPollMs = 0L
            var lastUiPositionEmit = 0L
            var diagnosticLogged = false
            var voConfigLogged = false
            var playbackStartedAt = 0L
            var hasFiredFinished = false
            var lastStreamErrorReason: String? = null
            var reportedFatalLogError = false
            var openH264InitFailed = false
            var failedVideoCodec: String? = null
            var prematureEofSinceMs = 0L

            fun refreshCoordinatesFromMpv() {
                val polledDur = MpvLibrary.getPropertyDouble(handle, "duration", -1.0)
                if (polledDur > 0.0) {
                    lastDur = polledDur
                }
                val polledPos = MpvLibrary.getPropertyDouble(handle, "time-pos", -1.0)
                if (polledPos > 0.0 || (polledPos >= 0.0 && lastPos <= 0.0)) {
                    lastPos = polledPos
                }
            }

            fun syncEofCoordinates() {
                refreshCoordinatesFromMpv()
                val posMs = (lastPos * 1000.0).toLong()
                val durMs = (lastDur * 1000.0).toLong()
                playerState?.syncFinalPositionAtEof(posMs, durMs)
                onPositionChange(posMs, durMs)
            }

            fun fireGenuineEofIfReady(source: String): Boolean {
                refreshCoordinatesFromMpv()
                if (!isGenuineEndOfFile(lastPos, lastDur)) return false
                hasFiredFinished = true
                prematureEofSinceMs = 0L
                syncEofCoordinates()
                AppLogger.i("DesktopMpvEngine", "Stream reached genuine EOF ($source) at ${lastPos}s of ${lastDur}s.")
                onFinished()
                return true
            }

            fun isEffectiveLiveState(): Boolean =
                isLiveProvider() || (playerState?._isLiveStream?.value == true)

            fun evaluateInitialPlaybackReady() {
                if (hasEverPlayed || !hasStartedCurrentFile || waitingForTimePosReset) return
                val polledCache = MpvLibrary.getPropertyDouble(handle, "demuxer-cache-duration", -1.0)
                if (polledCache >= 0.0) {
                    lastDemuxerCacheSec = polledCache
                    if (polledCache > peakInitialCacheSec) {
                        peakInitialCacheSec = polledCache
                    }
                }
                playerState?._bufferMs?.value = ((lastPos + lastDemuxerCacheSec) * 1000.0).toLong()

                val isPausedForCache = MpvLibrary.getPropertyString(handle, "paused-for-cache") == "yes"
                val isPausedByUser = MpvLibrary.getPropertyString(handle, "pause") == "yes"
                val isAudioOnly = (playerState?._isAudioOnlyStream?.value == true) ||
                    (playerState?._isAudioMode?.value == true)
                if (!isAudioOnly && failedVideoCodec != null && MpvLibrary.getPropertyString(handle, "video-codec").isNullOrBlank()) {
                    return
                }
                val voConfigured = isAudioOnly || MpvLibrary.getPropertyString(handle, "vo-configured") == "yes"
                val cacheEof = isDemuxerCacheEof(MpvLibrary.getPropertyString(handle, "demuxer-cache-state"))
                val effectiveLive = isEffectiveLiveState()
                val effectiveCacheSec = maxOf(lastDemuxerCacheSec, peakInitialCacheSec)

                if (
                    isInitialBufferReady(
                        hasStartedFile = hasStartedCurrentFile,
                        waitingForReset = waitingForTimePosReset,
                        pausedForCache = isPausedForCache,
                        demuxerCacheSec = effectiveCacheSec,
                        posSec = lastPos,
                        durSec = lastDur,
                        cacheEof = cacheEof,
                        voConfigured = voConfigured,
                        isAudioOnly = isAudioOnly,
                        isPausedByUser = isPausedByUser,
                        isLive = effectiveLive,
                    )
                ) {
                    hasEverPlayed = true
                    playbackStartedAt = System.currentTimeMillis()
                    playerState?._isBuffering?.value = false
                    playerState?._isProbing?.value = false
                    // Restore fast mid-stream rebuffer resume wait now that the initial 5s buffer succeeded.
                    val resumeWait = if (effectiveLive) "0.5" else "1.0"
                    lib.mpv_set_property_string(handle, "cache-pause-wait", resumeWait)
                    AppLogger.i(
                        "DesktopMpvEngine",
                        "Initial buffer gate cleared: cache=${"%.2f".format(lastDemuxerCacheSec)}s, peak=${"%.2f".format(peakInitialCacheSec)}s, eof=$cacheEof, vo=$voConfigured, pos=${"%.2f".format(lastPos)}s",
                    )
                    onPlaybackReady()
                }
            }

            fun evaluateRuntimeLive() {
                val state = playerState ?: return
                val manifestLive = com.lagradost.player.impl.proxy.LocalStreamProxyState.isManifestLive.value
                val resolved = resolveRuntimeLiveState(
                    currentLive = state._isLiveStream.value,
                    hasStartedFile = !waitingForTimePosReset,
                    hasEverPlayed = hasEverPlayed,
                    posSec = lastPos,
                    durSec = lastDur,
                    isSeekable = state._isSeekable.value,
                    manifestLive = manifestLive,
                )
                if (state._isLiveStream.value != resolved) {
                    state._isLiveStream.value = resolved
                    AppLogger.d(
                        "DesktopMpvEngine",
                        "Runtime live state -> $resolved (dur=${lastDur}s, seekable=${state._isSeekable.value}, manifest=$manifestLive)"
                    )
                }
            }

            while (isActive && !isDestroyed.get()) {
                try {
                    val eventPtr = lib.mpv_wait_event(handle, 0.05)
                    if (eventPtr != null) {
                        val event = MpvLibrary.MpvEvent(eventPtr)
                        when (event.event_id) {
                            1 -> { // MPV_EVENT_SHUTDOWN
                                AppLogger.i("DesktopMpvEngine", "MPV Engine shutting down (MPV_EVENT_SHUTDOWN)")
                                break
                            }
                            6 -> { // MPV_EVENT_START_FILE
                                AppLogger.i("DesktopMpvEngine", "Starting new media stream (MPV_EVENT_START_FILE)")
                                lastStreamErrorReason = null
                                reportedFatalLogError = false
                                openH264InitFailed = false
                                failedVideoCodec = null
                                hasStartedCurrentFile = true
                                waitingForTimePosReset = false
                                hasEverPlayed = false
                                lastPos = 0.0
                                lastDur = 0.0
                                lastDemuxerCacheSec = 0.0
                                peakInitialCacheSec = 0.0
                                bufferingSince = 0L
                                playbackStartedAt = 0L
                                diagnosticLogged = false
                                voConfigLogged = false
                                hasFiredFinished = false
                                prematureEofSinceMs = 0L
                                trackManager.reset()
                                playerState?._positionMs?.value = 0L
                                playerState?._durationMs?.value = 0L
                                playerState?._bufferMs?.value = 0L
                                playerState?._isAudioOnlyStream?.value = false
                                playerState?._fileSize?.value = 0L
                                playerState?._isLiveStream?.value = false
                            }
                            7 -> { // MPV_EVENT_END_FILE
                                val endFilePtr = event.data
                                if (endFilePtr != null) {
                                    val endFile = MpvLibrary.MpvEventEndFile(endFilePtr)
                                    AppLogger.i("DesktopMpvEngine", "Media ended (reason=${endFile.reason}, error=${endFile.error})")
                                    val isLive = isLiveProvider()
                                    if (endFile.reason == 4) { // MPV_END_FILE_REASON_ERROR
                                        val errDesc = lastStreamErrorReason ?: when (endFile.error) {
                                            -2 -> "Failed to load stream (Dead link or HTTP Error)"
                                            -3 -> "Stream format unsupported"
                                            -4 -> "No audio/video streams found"
                                            -8 -> "Connection timed out"
                                            else -> "Stream playback error (code ${endFile.error})"
                                        }
                                        AppLogger.e("DesktopMpvEngine", "Stream error: $errDesc")
                                        if (!reportedFatalLogError) {
                                            reportedFatalLogError = true
                                            onPlaybackError(errDesc)
                                        }
                                    } else if (endFile.reason == 0) { // MPV_END_FILE_REASON_EOF
                                        if (isLive) {
                                            try {
                                                lib.mpv_command_string(handle, "seek 100 absolute-percent")
                                            } catch (e: Exception) {
                                                AppLogger.e("DesktopMpvEngine", "Live recovery failed", e)
                                            }
                                        } else {
                                            if (hasEverPlayed && !waitingForTimePosReset) {
                                                refreshCoordinatesFromMpv()
                                            }
                                            if (!hasEverPlayed || lastDur < MIN_GENUINE_EOF_DURATION_SEC || (lastPos < 1.0 && lastStreamErrorReason != null)) {
                                                val errDesc = lastStreamErrorReason ?: "Stream ended before minimum valid playback (dur=${lastDur.toInt()}s)"
                                                AppLogger.e("DesktopMpvEngine", "Stream ended before valid playback: $errDesc")
                                                onPlaybackError(errDesc)
                                            } else {
                                                val isPremature = !isGenuineEndOfFile(lastPos, lastDur)
                                                if (isPremature) {
                                                    val errDesc = lastStreamErrorReason ?: "Stream ended prematurely at ${lastPos.toInt()}s"
                                                    AppLogger.w("DesktopMpvEngine", "Premature EOF at ${lastPos}s of ${lastDur}s: $errDesc")
                                                    onPlaybackError(errDesc)
                                                } else if (!hasFiredFinished) {
                                                    fireGenuineEofIfReady("end-file")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            2 -> { // MPV_EVENT_LOG_MESSAGE
                                val logData = event.data
                                if (logData != null) {
                                    val logMsg = MpvLibrary.MpvEventLogMessage(logData)
                                    val prefix = logMsg.prefix?.trim().orEmpty()
                                    val text = logMsg.text?.trimEnd('\r', '\n') ?: ""
                                    val level = logMsg.level?.lowercase()
                                    if (level in listOf("error", "fatal", "warn")) {
                                        val lower = text.lowercase()
                                        if (level in listOf("error", "fatal")) {
                                            AppLogger.e("DesktopMpvEngine:mpv", "[$prefix] $text")
                                        } else if (
                                            prefix.contains("vo") ||
                                            prefix.contains("gpu") ||
                                            prefix.contains("placebo") ||
                                            lower.contains("border-background") ||
                                            lower.contains("gpu-next")
                                        ) {
                                            AppLogger.w("DesktopMpvEngine:mpv", "[$prefix] $text")
                                        }
                                        when {
                                            lower.contains("403") || lower.contains("forbidden") -> lastStreamErrorReason = "HTTP 403 Forbidden"
                                            lower.contains("404") || lower.contains("not found") -> lastStreamErrorReason = "HTTP 404 Not Found"
                                            lower.contains("401") || lower.contains("unauthorized") -> lastStreamErrorReason = "HTTP 401 Unauthorized"
                                            lower.contains("429") || lower.contains("too many requests") -> lastStreamErrorReason = "HTTP 429 Rate Limited"
                                            lower.contains("502") || lower.contains("bad gateway") -> lastStreamErrorReason = "HTTP 502 Bad Gateway"
                                            lower.contains("503") || lower.contains("service unavailable") -> lastStreamErrorReason = "HTTP 503 Service Unavailable"
                                            lower.contains("500") || lower.contains("internal server error") -> lastStreamErrorReason = "HTTP 500 Server Error"
                                            lower.contains("timed out") || lower.contains("timeout") -> lastStreamErrorReason = "Connection Timed Out"
                                            lower.contains("certificate") || lower.contains("tls") || lower.contains("ssl") -> lastStreamErrorReason = "SSL/TLS Handshake Error"
                                            lower.contains("connection refused") -> lastStreamErrorReason = "Connection Refused"
                                            lower.contains("could not resolve") || lower.contains("name resolution") -> lastStreamErrorReason = "DNS / Host Resolution Failed"
                                            lower.contains("invalid data") || lower.contains("unsupported") -> lastStreamErrorReason = "Unsupported Stream Format"
                                            lower.contains("dxgi_error_device_removed") || lower.contains("0x887a0005") -> {
                                                lastStreamErrorReason = "GPU Decoder Device Reset (Corrupted/Encrypted Bitstream)"
                                                if (!hasEverPlayed) {
                                                    AppLogger.e("DesktopMpvEngine", "Hardware decoder crashed before playback started: $lastStreamErrorReason")
                                                    onPlaybackError(lastStreamErrorReason)
                                                }
                                            }
                                            lower.contains("cabac_init_idc overflow") || (lower.contains("slice type") && lower.contains("too large")) -> {
                                                lastStreamErrorReason = "Encrypted Stream Bitstream Error"
                                            }
                                        }
                                        if (prefix.startsWith("ffmpeg") && lower.contains("libopenh264") && lower.contains("unable to create decoder")) {
                                            openH264InitFailed = true
                                        }
                                        val codecFailure = detectVideoDecoderFailure(prefix, text, openH264InitFailed)
                                        if (codecFailure != null) {
                                            lastStreamErrorReason = codecFailure
                                            failedVideoCodec = extractFailedDecoderCodec(text) ?: failedVideoCodec
                                            val isAudioOnly = (playerState?._isAudioOnlyStream?.value == true) ||
                                                (playerState?._isAudioMode?.value == true)
                                            if (!hasEverPlayed && !reportedFatalLogError && !isAudioOnly &&
                                                MpvLibrary.getPropertyString(handle, "video-codec").isNullOrBlank()
                                            ) {
                                                reportedFatalLogError = true
                                                AppLogger.e("DesktopMpvEngine", "Video decoder initialization failed: $codecFailure")
                                                onPlaybackError(codecFailure)
                                            }
                                        }
                                        if (!hasEverPlayed && !reportedFatalLogError &&
                                            level in listOf("error", "fatal") &&
                                            (prefix == "lavf" || prefix.startsWith("ffmpeg")) &&
                                            lower.contains("fatal error")
                                        ) {
                                            reportedFatalLogError = true
                                            val fatalReason = lastStreamErrorReason ?: "Unsupported or unreadable stream format"
                                            AppLogger.e("DesktopMpvEngine", "Immediate fatal demux error: $fatalReason")
                                            onPlaybackError(fatalReason)
                                        }
                                    }
                                }
                            }
                            8 -> { // MPV_EVENT_FILE_LOADED
                                waitingForTimePosReset = false
                                lastTrackPollMs = System.currentTimeMillis()
                                trackManager.pollTracksAndChapters(handle)
                                val seekableStr = MpvLibrary.getPropertyString(handle, "seekable")
                                if (seekableStr != null) {
                                    playerState?._isSeekable?.value = (seekableStr == "yes")
                                }
                                val initialDur = MpvLibrary.getPropertyString(handle, "duration")?.toDoubleOrNull()
                                if (initialDur != null && initialDur > 0.0) {
                                    lastDur = initialDur
                                    playerState?._durationMs?.value = (initialDur * 1000).toLong()
                                }
                                evaluateRuntimeLive()
                            }
                            18 -> { // MPV_EVENT_VIDEO_RECONFIG
                                if (!voConfigLogged) {
                                    voConfigLogged = true
                                    val curVo = MpvLibrary.getPropertyString(handle, "current-vo")
                                    val curHwdec = MpvLibrary.getPropertyString(handle, "hwdec-current")
                                    val borderBg = MpvLibrary.getPropertyString(handle, "border-background")
                                    AppLogger.i("DesktopMpvEngine", "Video reconfig -> vo=$curVo, hwdec=$curHwdec, border-background=$borderBg")
                                }
                            }
                            21 -> { // MPV_EVENT_PLAYBACK_RESTART
                                if (shouldIgnoreSampleDuringTransition(waitingForTimePosReset, hasStartedCurrentFile)) continue
                                waitingForTimePosReset = false
                                lastTrackPollMs = System.currentTimeMillis()
                                trackManager.pollTracksAndChapters(handle)
                                evaluateInitialPlaybackReady()
                            }
                            22 -> { // MPV_EVENT_PROPERTY_CHANGE
                                val propPtr = event.data
                                if (propPtr != null) {
                                    val prop = MpvLibrary.MpvEventProperty(propPtr)
                                    val name = prop.name
                                    val propData = prop.data
                                    if (name != null && prop.format != 0 && propData != null) {
                                        when (name) {
                                            "time-pos" -> {
                                                if (prop.format == 5) {
                                                    if (shouldIgnoreSampleDuringTransition(waitingForTimePosReset, hasStartedCurrentFile)) continue
                                                    val newPos = propData.getDouble(0)
                                                    if (newPos >= 0.0) lastPos = newPos
                                                    if (hasStartedCurrentFile && lastPos > 0.1) waitingForTimePosReset = false
                                                    evaluateInitialPlaybackReady()

                                                    if (!diagnosticLogged && playbackStartedAt > 0 &&
                                                        System.currentTimeMillis() - playbackStartedAt > 30_000
                                                    ) {
                                                        diagnosticLogged = true
                                                        val dVo = MpvLibrary.getPropertyString(handle, "current-vo")
                                                        val dHwdec = MpvLibrary.getPropertyString(handle, "hwdec-current")
                                                        val dCodec = MpvLibrary.getPropertyString(handle, "video-codec")
                                                        val dFps = MpvLibrary.getPropertyString(handle, "estimated-vf-fps")
                                                        val dW = MpvLibrary.getPropertyString(handle, "width")
                                                        val dH = MpvLibrary.getPropertyString(handle, "height")
                                                        AppLogger.i("DesktopMpvEngine", "MPV 30s Diag -> VO: $dVo, HWDEC: $dHwdec, Codec: $dCodec, FPS: $dFps, Res: ${dW}x$dH")
                                                    }

                                                    val now = System.currentTimeMillis()
                                                    if (!waitingForTimePosReset && hasEverPlayed && now - lastUiPositionEmit >= 100) {
                                                        lastUiPositionEmit = now
                                                        val posMs = (lastPos * 1000).toLong()
                                                        playerState?.updatePositionFromPlayer(posMs)
                                                        onPositionChange(posMs, (lastDur * 1000).toLong())
                                                        evaluateRuntimeLive()
                                                    }
                                                }
                                            }
                                            "duration" -> {
                                                if (prop.format == 5) {
                                                    lastDur = propData.getDouble(0)
                                                    playerState?._durationMs?.value = (lastDur * 1000).toLong()
                                                    evaluateRuntimeLive()
                                                }
                                            }
                                            "pause" -> {
                                                if (prop.format == 3) {
                                                    val paused = propData.getInt(0) != 0
                                                    isPausedFlow.value = paused
                                                    playerState?._isPaused?.value = paused
                                                }
                                            }
                                            "paused-for-cache" -> {
                                                if (prop.format == 3) {
                                                    val isBuffering = propData.getInt(0) != 0
                                                    playerState?._isBuffering?.value = isBuffering
                                                    if (isBuffering) {
                                                        if (bufferingSince == 0L) bufferingSince = System.currentTimeMillis()
                                                    } else {
                                                        bufferingSince = 0L
                                                    }
                                                    evaluateInitialPlaybackReady()
                                                }
                                            }
                                            "demuxer-cache-duration" -> {
                                                if (prop.format == 5) {
                                                    val cacheSec = propData.getDouble(0)
                                                    if (cacheSec >= 0.0 && !shouldIgnoreSampleDuringTransition(waitingForTimePosReset, hasStartedCurrentFile)) {
                                                        lastDemuxerCacheSec = cacheSec
                                                        if (!hasEverPlayed && cacheSec > peakInitialCacheSec) {
                                                            peakInitialCacheSec = cacheSec
                                                        }
                                                        playerState?._bufferMs?.value = ((lastPos + cacheSec) * 1000.0).toLong()
                                                        evaluateInitialPlaybackReady()
                                                    }
                                                }
                                            }
                                            "mute" -> {
                                                if (prop.format == 3) playerState?._isMuted?.value = propData.getInt(0) != 0
                                            }
                                            "volume" -> {
                                                if (prop.format == 5) {
                                                    val vol = propData.getDouble(0).toFloat()
                                                    volumeFlow.value = vol.toDouble()
                                                    playerState?._volume?.value = vol
                                                }
                                            }
                                            "speed" -> {
                                                if (prop.format == 5) {
                                                    val sp = propData.getDouble(0).toFloat()
                                                    speedFlow.value = sp.toDouble()
                                                    playerState?._playbackSpeed?.value = sp
                                                }
                                            }
                                            "core-idle" -> {
                                                if (prop.format == 3 && !hasEverPlayed) {
                                                    playerState?._isProbing?.value = propData.getInt(0) != 0
                                                }
                                            }
                                            "seekable" -> {
                                                if (prop.format == 3) {
                                                    val isSeekable = propData.getInt(0) != 0
                                                    playerState?._isSeekable?.value = isSeekable
                                                    evaluateRuntimeLive()
                                                }
                                            }
                                            "eof-reached" -> {
                                                if (prop.format == 3) {
                                                    val isEof = propData.getInt(0) != 0
                                                    if (isEof && hasEverPlayed && !hasFiredFinished && !waitingForTimePosReset) {
                                                        fireGenuineEofIfReady("property")
                                                    } else if (!isEof && lastDur > 0 && lastPos < lastDur - 5.0) {
                                                        hasFiredFinished = false
                                                        prematureEofSinceMs = 0L
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 100ms fallback position poll
                    val now = System.currentTimeMillis()
                    if (now - lastPositionPollMs >= 100L) {
                        lastPositionPollMs = now
                        val currentDur = MpvLibrary.getPropertyDouble(handle, "duration", -1.0)
                        if (currentDur > 0.0 && !shouldIgnoreSampleDuringTransition(waitingForTimePosReset, hasStartedCurrentFile)) {
                            lastDur = currentDur
                            playerState?._durationMs?.value = (currentDur * 1000).toLong()
                        }
                        val pollPos = MpvLibrary.getPropertyDouble(handle, "time-pos", -1.0)
                        if (pollPos >= 0.0 && !shouldIgnoreSampleDuringTransition(waitingForTimePosReset, hasStartedCurrentFile)) {
                            lastPos = pollPos
                            if (hasStartedCurrentFile && lastPos > 0.1) waitingForTimePosReset = false
                        }
                        if (!hasEverPlayed && !shouldIgnoreSampleDuringTransition(waitingForTimePosReset, hasStartedCurrentFile)) {
                            evaluateInitialPlaybackReady()
                        }

                        if (now - lastUiPositionEmit >= 100) {
                            lastUiPositionEmit = now
                            if (!waitingForTimePosReset && hasEverPlayed) {
                                val posMs = (lastPos * 1000).toLong()
                                playerState?.updatePositionFromPlayer(posMs)
                                onPositionChange(posMs, (lastDur * 1000).toLong())
                                evaluateRuntimeLive()
                            }
                            MpvLibrary.getPropertyString(handle, "paused-for-cache")?.let { s ->
                                val isBuf = (s == "yes")
                                playerState?._isBuffering?.value = isBuf
                                if (isBuf) {
                                    if (bufferingSince == 0L) bufferingSince = now
                                } else {
                                    bufferingSince = 0L
                                }
                            }
                            val isLive = isLiveProvider()
                            if (isLive && !isPausedFlow.value && hasEverPlayed && bufferingSince > 0L) {
                                val stalledMs = now - bufferingSince
                                if (stalledMs >= LIVE_STALL_MS && now - lastLiveRecoveryMs > 30_000L) {
                                    lastLiveRecoveryMs = now
                                    bufferingSince = 0L
                                    AppLogger.w("DesktopMpvEngine", "Live stream stalled in buffering for ${stalledMs}ms: recovering at live edge")
                                    try {
                                        MpvLibrary.INSTANCE.mpv_command_string(handle, "seek 100 absolute-percent")
                                    } catch (e: Exception) {
                                        AppLogger.e("DesktopMpvEngine", "Live watchdog recovery failed", e)
                                    }
                                }
                            }
                            val isEofPolled = MpvLibrary.getPropertyString(handle, "eof-reached") == "yes"
                            if (isEofPolled && hasEverPlayed && !hasFiredFinished && !waitingForTimePosReset) {
                                if (!fireGenuineEofIfReady("polled") && !isLive) {
                                    // With keep-open=yes, a mid-stream connection drop holds eof-reached=yes without END_FILE.
                                    if (prematureEofSinceMs == 0L) {
                                        prematureEofSinceMs = now
                                    } else if (now - prematureEofSinceMs >= 1500L) {
                                        hasFiredFinished = true
                                        prematureEofSinceMs = 0L
                                        val errDesc = lastStreamErrorReason ?: "Stream stalled at premature EOF (${lastPos.toInt()}s / ${lastDur.toInt()}s)"
                                        AppLogger.w("DesktopMpvEngine", errDesc)
                                        onPlaybackError(errDesc)
                                    }
                                }
                            } else if (!isEofPolled) {
                                prematureEofSinceMs = 0L
                                if (lastDur > 0 && lastPos < lastDur - 5.0) {
                                    hasFiredFinished = false
                                }
                            }
                        }
                    }

                    // 500ms stats poll when Stats for Nerds overlay is active
                    if (playerState?._showStats?.value == true && now - lastStatsPollMs >= 500L) {
                        lastStatsPollMs = now
                        playerState?.let { ps ->
                            trackManager.pollVideoStats(handle, ps)
                        }
                    }

                    // 2000ms periodic track & chapter poll
                    if (now - lastTrackPollMs >= 2000L) {
                        lastTrackPollMs = now
                        trackManager.pollTracksAndChapters(handle)
                    }
                } catch (e: CancellationException) {
                    break
                } catch (e: Throwable) {
                    AppLogger.e("DesktopMpvEngine", "Event loop error: ${e.message}")
                    delay(100)
                }
            }
        }
    }
}
