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
import java.util.concurrent.atomic.AtomicReference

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
        private const val EOF_SETTLE_MS = 750L

        /** Stale samples emitted by an outgoing file before MPV_EVENT_START_FILE must be ignored. */
        internal fun shouldIgnoreSampleDuringTransition(
            waitingForReset: Boolean,
            hasStartedCurrentFile: Boolean,
        ): Boolean = waitingForReset && !hasStartedCurrentFile

        internal const val INITIAL_BUFFER_TARGET_SEC = 5.0
        internal const val LIVE_BUFFER_TARGET_SEC = 3.0
        private val LOG_LEVELS_WARN_OR_HIGHER = setOf("error", "fatal", "warn")
        private val LOG_LEVELS_ERROR_OR_FATAL = setOf("error", "fatal")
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

        internal fun isReadFailure(prefix: String, text: String): Boolean {
            val source = prefix.lowercase()
            if (!(source.startsWith("ffmpeg") || source.startsWith("stream") ||
                    source.startsWith("mkv") || source.startsWith("lavf") || source.startsWith("demux"))) return false
            val message = text.lowercase()
            return listOf("seek failed", "corrupt file detected", "http error", "server returned",
                "connection reset", "connection refused", "broken pipe", "failed to read",
                "read error", "input/output error", "unexpected eof", "premature eof",
                "expected element", "connection timed out").any(message::contains)
        }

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
    private val pendingSeekOrigin = AtomicReference<Double?>(null)

    fun notifySeek() {
        pendingSeekOrigin.updateAndGet { it ?: lastPos }
    }

    fun notifyLoadFile() {
        pendingSeekOrigin.set(null)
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
        cancelAndDetachJob()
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
            val endTracker = MpvPlaybackEndTracker()
            var eofReported = false
            var eofSinceMs = -1L
            var terminalEof = false

            fun syncConfirmedCoordinates() {
                val confirmedPosition = endTracker.confirmedPositionSec ?: return
                lastPos = confirmedPosition
                val posMs = (confirmedPosition * 1000.0).toLong()
                val durMs = (lastDur * 1000.0).toLong()
                playerState?.syncFinalPositionAtEof(posMs, durMs)
                onPositionChange(posMs, durMs)
            }

            fun reportPlaybackFailure(reason: String, seekFailure: Boolean = endTracker.awaitingRestart) {
                if (hasFiredFinished) return
                hasFiredFinished = true
                eofSinceMs = -1L
                val recoverableSeek = hasEverPlayed && seekFailure
                if (recoverableSeek) {
                    endTracker.seekFailed(pendingSeekOrigin.getAndSet(null))
                }
                syncConfirmedCoordinates()
                val failure = if (recoverableSeek) "Seek failed: $reason" else reason
                onPlaybackError(failure)
            }

            fun isEffectiveLiveState(): Boolean =
                isLiveProvider() || (playerState?._isLiveStream?.value == true)

            fun noteEof(terminal: Boolean = false) {
                if (hasFiredFinished || waitingForTimePosReset || !hasStartedCurrentFile || isEffectiveLiveState()) return
                if (eofSinceMs < 0L) eofSinceMs = System.nanoTime() / 1_000_000L
                terminalEof = terminalEof || terminal
            }

            fun evaluatePendingEof() {
                val nowMs = System.nanoTime() / 1_000_000L
                if (eofSinceMs < 0L || nowMs - eofSinceMs < EOF_SETTLE_MS || hasFiredFinished ||
                    waitingForTimePosReset || !hasStartedCurrentFile) return
                if (!terminalEof && !eofReported) {
                    eofSinceMs = -1L
                    return
                }
                if (hasEverPlayed && endTracker.canFinish(lastDur, nowMs)) {
                    hasFiredFinished = true
                    eofSinceMs = -1L
                    syncConfirmedCoordinates()
                    AppLogger.i("DesktopMpvEngine", "Stream reached verified EOF at ${lastPos}s of ${lastDur}s.")
                    onFinished()
                } else {
                    val reason = endTracker.readFailureReason ?: lastStreamErrorReason
                        ?: "Stream interrupted at ${lastPos.toInt()}s of ${lastDur.toInt()}s"
                    AppLogger.w("DesktopMpvEngine", "Unverified EOF at ${lastPos}s of ${lastDur}s: $reason")
                    reportPlaybackFailure(reason)
                }
            }

            fun evaluateInitialPlaybackReady() {
                if (hasEverPlayed || !hasStartedCurrentFile || waitingForTimePosReset ||
                    endTracker.awaitingRestart || eofReported) return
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
                            5 -> { // MPV_EVENT_COMMAND_REPLY
                                com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current
                                    .onMpvCommandReply(event.reply_userdata)
                            }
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
                                endTracker.reset()
                                eofReported = false
                                eofSinceMs = -1L
                                terminalEof = false
                                trackManager.reset()
                                playerState?._positionMs?.value = 0L
                                playerState?._durationMs?.value = 0L
                                playerState?._bufferMs?.value = 0L
                                playerState?._isAudioOnlyStream?.value = false
                                playerState?._fileSize?.value = 0L
                                playerState?._isLiveStream?.value = false
                            }
                            7 -> { // MPV_EVENT_END_FILE
                                if (shouldIgnoreSampleDuringTransition(waitingForTimePosReset, hasStartedCurrentFile)) continue
                                val endFilePtr = event.data
                                if (endFilePtr != null) {
                                    val endFile = MpvLibrary.MpvEventEndFile(endFilePtr)
                                    AppLogger.i("DesktopMpvEngine", "Media ended (reason=${endFile.reason}, error=${endFile.error})")
                                    val isLive = isEffectiveLiveState()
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
                                            reportPlaybackFailure(errDesc)
                                        }
                                    } else if (endFile.reason == 0) { // MPV_END_FILE_REASON_EOF
                                        if (isLive) {
                                            try {
                                                lib.mpv_command_string(handle, "seek 100 absolute-percent")
                                            } catch (e: Exception) {
                                                AppLogger.e("DesktopMpvEngine", "Live recovery failed", e)
                                            }
                                        } else {
                                            noteEof(terminal = true)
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
                                    if (level in LOG_LEVELS_WARN_OR_HIGHER) {
                                        val lower = text.lowercase()
                                        if (level in LOG_LEVELS_ERROR_OR_FATAL) {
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
                                        MpvStreamLogClassifier.classify(prefix, text)?.let { classified ->
                                            lastStreamErrorReason = classified.reason
                                            if (classified.isImmediateHardwareReset && !hasEverPlayed) {
                                                AppLogger.e("DesktopMpvEngine", "Hardware decoder crashed before playback started: $lastStreamErrorReason")
                                                reportPlaybackFailure(classified.reason)
                                            }
                                        }
                                        if (isReadFailure(prefix, text)) {
                                            val reason = lastStreamErrorReason?.takeIf { it.startsWith("HTTP ") }
                                                ?: "Stream read or seek failed"
                                            endTracker.recordReadFailure(reason, System.nanoTime() / 1_000_000L)
                                            // Some mpv versions report a rejected seek without sending EOF.
                                            // Recover immediately, even if the SEEK event has not arrived yet.
                                            if (hasEverPlayed && !isEffectiveLiveState() &&
                                                (level == "error" || level == "fatal") && lower.contains("seek failed")
                                            ) {
                                                reportPlaybackFailure(reason, seekFailure = true)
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
                                                reportPlaybackFailure(codecFailure)
                                            }
                                        }
                                        if (!hasEverPlayed && !reportedFatalLogError &&
                                            level in LOG_LEVELS_ERROR_OR_FATAL &&
                                            (prefix == "lavf" || prefix.startsWith("ffmpeg")) &&
                                            lower.contains("fatal error")
                                        ) {
                                            reportedFatalLogError = true
                                            val fatalReason = lastStreamErrorReason ?: "Unsupported or unreadable stream format"
                                            AppLogger.e("DesktopMpvEngine", "Immediate fatal demux error: $fatalReason")
                                            reportPlaybackFailure(fatalReason)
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
                            20 -> { // MPV_EVENT_SEEK
                                if (shouldIgnoreSampleDuringTransition(waitingForTimePosReset, hasStartedCurrentFile)) continue
                                endTracker.seekStarted(pendingSeekOrigin.getAndSet(null))
                                if (!terminalEof) eofSinceMs = -1L
                            }
                            21 -> { // MPV_EVENT_PLAYBACK_RESTART
                                if (shouldIgnoreSampleDuringTransition(waitingForTimePosReset, hasStartedCurrentFile)) continue
                                waitingForTimePosReset = false
                                eofReported = MpvLibrary.getPropertyString(handle, "eof-reached") == "yes"
                                val restartDuration = MpvLibrary.getPropertyDouble(handle, "duration", -1.0)
                                if (restartDuration > 0.0) lastDur = restartDuration
                                val restartPosition = MpvLibrary.getPropertyDouble(handle, "time-pos", -1.0)
                                if (endTracker.playbackRestarted(restartPosition, lastDur, eofReported)) {
                                    lastPos = restartPosition
                                    if (!eofReported) {
                                        terminalEof = false
                                        eofSinceMs = -1L
                                    }
                                    if (!terminalEof) {
                                        eofSinceMs = -1L
                                        if (lastDur <= 0.0 || lastPos < lastDur - 5.0) hasFiredFinished = false
                                    }
                                }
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
                                                    if (!endTracker.recordPosition(newPos, lastDur, eofReported)) continue
                                                    lastPos = newPos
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
                                                    eofReported = propData.getInt(0) != 0
                                                    if (eofReported) noteEof()
                                                    else if (!terminalEof) eofSinceMs = -1L
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Fallback position poll: keep 100ms while starting up; relax to 500ms while active
                    // (1000ms when paused) because time-pos/duration/eof-reached are already observed.
                    val now = System.currentTimeMillis()
                    val pollIntervalMs = when {
                        !hasEverPlayed -> 100L
                        isPausedFlow.value -> 1000L
                        else -> 500L
                    }
                    if (now - lastPositionPollMs >= pollIntervalMs) {
                        lastPositionPollMs = now
                        val currentDur = MpvLibrary.getPropertyDouble(handle, "duration", -1.0)
                        if (currentDur > 0.0 && !shouldIgnoreSampleDuringTransition(waitingForTimePosReset, hasStartedCurrentFile)) {
                            lastDur = currentDur
                            playerState?._durationMs?.value = (currentDur * 1000).toLong()
                        }
                        val pollPos = MpvLibrary.getPropertyDouble(handle, "time-pos", -1.0)
                        eofReported = MpvLibrary.getPropertyString(handle, "eof-reached") == "yes"
                        val acceptedPosition = !shouldIgnoreSampleDuringTransition(waitingForTimePosReset, hasStartedCurrentFile) &&
                            endTracker.recordPosition(pollPos, lastDur, eofReported)
                        if (acceptedPosition) {
                            lastPos = pollPos
                            if (hasStartedCurrentFile && lastPos > 0.1) waitingForTimePosReset = false
                        }
                        if (!hasEverPlayed && !shouldIgnoreSampleDuringTransition(waitingForTimePosReset, hasStartedCurrentFile)) {
                            evaluateInitialPlaybackReady()
                        }

                        if (now - lastUiPositionEmit >= 100) {
                            lastUiPositionEmit = now
                            if (!waitingForTimePosReset && hasEverPlayed && acceptedPosition) {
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
                        }
                        if (eofReported) noteEof()
                        else if (!terminalEof) eofSinceMs = -1L
                        evaluatePendingEof()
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
