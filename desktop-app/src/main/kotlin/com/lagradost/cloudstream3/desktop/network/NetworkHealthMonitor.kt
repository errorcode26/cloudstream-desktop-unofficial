package com.lagradost.cloudstream3.desktop.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class NetworkSpeedLevel {
    NORMAL,
    SLOW,
    OFFLINE,
}

data class NetworkHealthSnapshot(
    val level: NetworkSpeedLevel = NetworkSpeedLevel.NORMAL,
    val measuredDelayMs: Long = 0L,
    val activeOperation: String? = null,
    val stalledCount: Int = 0,
    val reason: String = "",
) {
    val isSlow: Boolean get() = level == NetworkSpeedLevel.SLOW
}

/**
 * Tracks real transport milestones (DNS/connect/TTFB waits from OkHttp calls, connectivity probe RTTs,
 * and active network-bound operations) to detect genuinely slow or stalled connections without
 * misclassifying normal large downloads or fast local errors.
 */
object NetworkHealthMonitor {
    internal const val STALL_THRESHOLD_MS = 2_800L
    internal const val SLOW_TTFB_THRESHOLD_MS = 2_200L
    internal const val SLOW_PROBE_RTT_THRESHOLD_MS = 1_500L
    internal const val FAST_RECOVERY_TTFB_MS = 1_000L
    internal const val COOLDOWN_MS = 6_000L

    private data class InFlightCall(
        val id: Long,
        val host: String,
        val isBackgroundAsset: Boolean,
        val startNanos: Long,
        @Volatile var headersStarted: Boolean = false,
    )

    private data class ActiveOp(
        val id: Long,
        val label: String,
        val startNanos: Long,
    )

    private val nextId = AtomicLong(1L)
    private val activeCalls = ConcurrentHashMap<Long, InFlightCall>()
    private val activeOps = ConcurrentHashMap<Long, ActiveOp>()

    private val _snapshot = MutableStateFlow(NetworkHealthSnapshot())
    val snapshot: StateFlow<NetworkHealthSnapshot> = _snapshot.asStateFlow()

    @Volatile private var lastSlowEventAtMs: Long = 0L
    @Volatile private var lastSlowLatencyMs: Long = 0L
    @Volatile private var lastSlowReason: String = ""
    @Volatile private var lastSlowOperation: String? = null
    @Volatile private var consecutiveFastRecoveries: Int = 0
    @Volatile private var isOnlineState: Boolean = true
    @Volatile internal var clockMillis: () -> Long = System::currentTimeMillis
    @Volatile internal var clockNanos: () -> Long = System::nanoTime

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val tickerLock = Any()
    private var tickerJob: Job? = null

    fun recordProbeResult(online: Boolean, rttMs: Long) {
        isOnlineState = online
        if (!online) {
            consecutiveFastRecoveries = 0
            recomputeLocked()
            return
        }
        val nowMs = clockMillis()
        if (rttMs >= SLOW_PROBE_RTT_THRESHOLD_MS) {
            markSlowSample(
                nowMs = nowMs,
                delayMs = rttMs,
                operation = "Connectivity probe",
                reason = "High network latency (${formatSeconds(rttMs)})",
            )
        } else {
            recordFastCompletion(rttMs)
        }
        recomputeLocked()
    }

    fun onOnlineStateChanged(online: Boolean) {
        isOnlineState = online
        if (!online) {
            consecutiveFastRecoveries = 0
        }
        recomputeLocked()
    }

    fun startCallTracking(host: String, isBackgroundAsset: Boolean = false): Long {
        val id = nextId.getAndIncrement()
        if (isLocalHost(host)) return -1L
        activeCalls[id] = InFlightCall(
            id = id,
            host = host,
            isBackgroundAsset = isBackgroundAsset,
            startNanos = clockNanos(),
        )
        ensureTickerRunning()
        return id
    }

    fun markResponseHeadersStarted(callId: Long) {
        if (callId < 0L) return
        val call = activeCalls[callId] ?: return
        call.headersStarted = true
        val elapsedMs = (clockNanos() - call.startNanos) / 1_000_000L
        if (!call.isBackgroundAsset) {
            if (elapsedMs >= SLOW_TTFB_THRESHOLD_MS) {
                markSlowSample(
                    nowMs = clockMillis(),
                    delayMs = elapsedMs,
                    operation = call.host,
                    reason = "Slow response from ${call.host} (${formatSeconds(elapsedMs)})",
                )
            } else {
                recordFastCompletion(elapsedMs)
            }
            recomputeLocked()
        }
    }

    fun finishCallTracking(callId: Long, failed: Boolean = false) {
        if (callId < 0L) return
        val call = activeCalls.remove(callId) ?: return
        val elapsedMs = (clockNanos() - call.startNanos) / 1_000_000L
        if (failed && !call.isBackgroundAsset && isOnlineState && elapsedMs >= STALL_THRESHOLD_MS) {
            markSlowSample(
                nowMs = clockMillis(),
                delayMs = elapsedMs,
                operation = call.host,
                reason = "Timed out reaching ${call.host} (${formatSeconds(elapsedMs)})",
            )
        }
        recomputeLocked()
    }

    suspend fun <T> trackOperation(
        label: String,
        block: suspend () -> T,
    ): T {
        val opId = nextId.getAndIncrement()
        val startNs = clockNanos()
        activeOps[opId] = ActiveOp(id = opId, label = label, startNanos = startNs)
        ensureTickerRunning()
        return try {
            block()
        } finally {
            activeOps.remove(opId)
            val elapsedMs = (clockNanos() - startNs) / 1_000_000L
            if (elapsedMs < FAST_RECOVERY_TTFB_MS && isOnlineState) {
                recordFastCompletion(elapsedMs)
            }
            recomputeLocked()
        }
    }

    fun evaluateNow() {
        recomputeLocked()
    }

    fun resetForTesting() {
        activeCalls.clear()
        activeOps.clear()
        lastSlowEventAtMs = 0L
        lastSlowLatencyMs = 0L
        lastSlowReason = ""
        lastSlowOperation = null
        consecutiveFastRecoveries = 0
        isOnlineState = true
        _snapshot.value = NetworkHealthSnapshot()
        synchronized(tickerLock) {
            tickerJob?.cancel()
            tickerJob = null
        }
    }

    private fun markSlowSample(
        nowMs: Long,
        delayMs: Long,
        operation: String?,
        reason: String,
    ) {
        lastSlowEventAtMs = nowMs
        lastSlowLatencyMs = delayMs
        lastSlowOperation = operation
        lastSlowReason = reason
        consecutiveFastRecoveries = 0
        ensureTickerRunning()
    }

    private fun recordFastCompletion(ttfbMs: Long) {
        if (ttfbMs <= FAST_RECOVERY_TTFB_MS && lastSlowEventAtMs > 0L) {
            consecutiveFastRecoveries++
            if (consecutiveFastRecoveries >= 2) {
                lastSlowEventAtMs = 0L
                lastSlowLatencyMs = 0L
                lastSlowReason = ""
                lastSlowOperation = null
            }
        }
    }

    private fun recomputeLocked() {
        if (!isOnlineState) {
            _snapshot.value = NetworkHealthSnapshot(
                level = NetworkSpeedLevel.OFFLINE,
                reason = "No internet connection",
            )
            return
        }

        val nowNanos = clockNanos()
        val nowMs = clockMillis()

        val stalledCalls = activeCalls.values.filter { !it.headersStarted && !it.isBackgroundAsset }
            .map { it to ((nowNanos - it.startNanos) / 1_000_000L) }
            .filter { (_, elapsed) -> elapsed >= STALL_THRESHOLD_MS }

        val stalledOps = activeOps.values
            .map { it to ((nowNanos - it.startNanos) / 1_000_000L) }
            .filter { (_, elapsed) -> elapsed >= STALL_THRESHOLD_MS }

        val worstCall = stalledCalls.maxByOrNull { it.second }
        val worstOp = stalledOps.maxByOrNull { it.second }

        if (worstOp != null || worstCall != null) {
            val useOp = worstOp != null && (worstCall == null || worstOp.second >= worstCall.second)
            val delayMs = if (useOp) worstOp!!.second else worstCall!!.second
            val opName = if (useOp) worstOp!!.first.label else worstCall!!.first.host
            val reason = if (useOp) {
                "${worstOp!!.first.label} (${formatSeconds(delayMs)})"
            } else {
                "Waiting on ${worstCall!!.first.host} (${formatSeconds(delayMs)})"
            }
            lastSlowEventAtMs = nowMs
            lastSlowLatencyMs = delayMs
            lastSlowOperation = opName
            lastSlowReason = reason
            consecutiveFastRecoveries = 0

            _snapshot.value = NetworkHealthSnapshot(
                level = NetworkSpeedLevel.SLOW,
                measuredDelayMs = delayMs,
                activeOperation = opName,
                stalledCount = stalledCalls.size + stalledOps.size,
                reason = reason,
            )
            return
        }

        val inCooldown = lastSlowEventAtMs > 0L && (nowMs - lastSlowEventAtMs) < COOLDOWN_MS
        if (inCooldown) {
            _snapshot.value = NetworkHealthSnapshot(
                level = NetworkSpeedLevel.SLOW,
                measuredDelayMs = lastSlowLatencyMs,
                activeOperation = lastSlowOperation,
                stalledCount = 0,
                reason = lastSlowReason,
            )
            return
        }

        lastSlowEventAtMs = 0L
        lastSlowLatencyMs = 0L
        lastSlowReason = ""
        lastSlowOperation = null
        _snapshot.value = NetworkHealthSnapshot(level = NetworkSpeedLevel.NORMAL)
    }

    private fun ensureTickerRunning() {
        synchronized(tickerLock) {
            if (tickerJob?.isActive == true) return
            tickerJob = scope.launch {
                while (isActive) {
                    delay(500L)
                    recomputeLocked()
                    val nowMs = clockMillis()
                    val hasCooldown = lastSlowEventAtMs > 0L && (nowMs - lastSlowEventAtMs) < COOLDOWN_MS
                    if (activeCalls.isEmpty() && activeOps.isEmpty() && !hasCooldown) {
                        break
                    }
                }
            }
        }
    }

    private fun isLocalHost(host: String): Boolean {
        val h = host.lowercase(Locale.US)
        return h == "localhost" || h == "127.0.0.1" || h == "::1"
    }

    internal fun formatSeconds(ms: Long): String {
        return String.format(Locale.US, "%.1fs", ms / 1000.0)
    }
}
