package com.lagradost.cloudstream3.desktop.network

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetworkHealthMonitorTest {

    @BeforeEach
    fun setup() {
        NetworkHealthMonitor.resetForTesting()
    }

    @AfterEach
    fun teardown() {
        NetworkHealthMonitor.clockMillis = System::currentTimeMillis
        NetworkHealthMonitor.clockNanos = System::nanoTime
        NetworkHealthMonitor.resetForTesting()
    }

    @Test
    fun `stalled HTTP header wait triggers SLOW state and clears after fast recoveries`() {
        var nowMs = 10_000L
        NetworkHealthMonitor.clockMillis = { nowMs }
        NetworkHealthMonitor.clockNanos = { nowMs * 1_000_000L }

        val callId = NetworkHealthMonitor.startCallTracking("repo.example.com", isBackgroundAsset = false)
        NetworkHealthMonitor.evaluateNow()
        assertEquals(NetworkSpeedLevel.NORMAL, NetworkHealthMonitor.snapshot.value.level)

        nowMs += 3_200L
        NetworkHealthMonitor.evaluateNow()
        val slow = NetworkHealthMonitor.snapshot.value
        assertEquals(NetworkSpeedLevel.SLOW, slow.level)
        assertTrue(slow.isSlow)
        assertTrue(slow.measuredDelayMs >= 3_200L)
        assertTrue(slow.reason.contains("repo.example.com"))

        NetworkHealthMonitor.markResponseHeadersStarted(callId)
        NetworkHealthMonitor.finishCallTracking(callId, failed = false)

        // Two fast completions restore NORMAL cleanly
        repeat(2) {
            val fastId = NetworkHealthMonitor.startCallTracking("repo.example.com", isBackgroundAsset = false)
            nowMs += 200L
            NetworkHealthMonitor.markResponseHeadersStarted(fastId)
            NetworkHealthMonitor.finishCallTracking(fastId, failed = false)
        }

        val recovered = NetworkHealthMonitor.snapshot.value
        assertEquals(NetworkSpeedLevel.NORMAL, recovered.level)
        assertFalse(recovered.isSlow)
    }

    @Test
    fun `streaming media asset does not false-trigger slow header stall`() {
        var nowMs = 1_000L
        NetworkHealthMonitor.clockMillis = { nowMs }
        NetworkHealthMonitor.clockNanos = { nowMs * 1_000_000L }

        val mediaCall = NetworkHealthMonitor.startCallTracking("cdn.example.com", isBackgroundAsset = true)
        nowMs += 10_000L
        NetworkHealthMonitor.evaluateNow()
        assertEquals(NetworkSpeedLevel.NORMAL, NetworkHealthMonitor.snapshot.value.level)

        NetworkHealthMonitor.markResponseHeadersStarted(mediaCall)
        NetworkHealthMonitor.finishCallTracking(mediaCall, failed = false)
        assertEquals(NetworkSpeedLevel.NORMAL, NetworkHealthMonitor.snapshot.value.level)
    }

    @Test
    fun `probe latency and offline state transitions behave deterministically`() = runBlocking {
        var nowMs = 5_000L
        NetworkHealthMonitor.clockMillis = { nowMs }
        NetworkHealthMonitor.clockNanos = { nowMs * 1_000_000L }

        NetworkHealthMonitor.recordProbeResult(online = true, rttMs = 1_900L)
        assertEquals(NetworkSpeedLevel.SLOW, NetworkHealthMonitor.snapshot.value.level)
        assertEquals(1_900L, NetworkHealthMonitor.snapshot.value.measuredDelayMs)

        NetworkHealthMonitor.recordProbeResult(online = false, rttMs = 0L)
        assertEquals(NetworkSpeedLevel.OFFLINE, NetworkHealthMonitor.snapshot.value.level)
        assertFalse(NetworkHealthMonitor.snapshot.value.isSlow)

        NetworkHealthMonitor.recordProbeResult(online = true, rttMs = 120L)
        NetworkHealthMonitor.recordProbeResult(online = true, rttMs = 95L)
        assertEquals(NetworkSpeedLevel.NORMAL, NetworkHealthMonitor.snapshot.value.level)
    }
}
