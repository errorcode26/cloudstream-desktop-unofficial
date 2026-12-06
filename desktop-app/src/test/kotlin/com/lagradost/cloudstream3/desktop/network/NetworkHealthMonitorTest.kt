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
    fun `sub-10s delays stay NORMAL while stalled 10s+ wait triggers SLOW and clears on fast recovery`() {
        var nowMs = 10_000L
        NetworkHealthMonitor.clockMillis = { nowMs }
        NetworkHealthMonitor.clockNanos = { nowMs * 1_000_000L }

        val callId = NetworkHealthMonitor.startCallTracking("repo.example.com", isBackgroundAsset = false)
        nowMs += 9_500L
        NetworkHealthMonitor.evaluateNow()
        assertEquals(NetworkSpeedLevel.NORMAL, NetworkHealthMonitor.snapshot.value.level)

        nowMs += 600L // total 10_100ms >= 10_000ms
        NetworkHealthMonitor.evaluateNow()
        val slow = NetworkHealthMonitor.snapshot.value
        assertEquals(NetworkSpeedLevel.SLOW, slow.level)
        assertTrue(slow.isSlow)
        assertTrue(slow.measuredDelayMs >= 10_000L)
        assertTrue(slow.reason.contains("repo.example.com"))

        NetworkHealthMonitor.markResponseHeadersStarted(callId)
        NetworkHealthMonitor.finishCallTracking(callId, failed = false)

        // Two fast completions (< 3s) restore NORMAL cleanly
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
    fun `dismissing or recovering suppresses repeat slow banners during quiet cooldown`() {
        var nowMs = 20_000L
        NetworkHealthMonitor.clockMillis = { nowMs }
        NetworkHealthMonitor.clockNanos = { nowMs * 1_000_000L }

        val slowCall = NetworkHealthMonitor.startCallTracking("slow.example.com", isBackgroundAsset = false)
        nowMs += 11_000L
        NetworkHealthMonitor.evaluateNow()
        assertEquals(NetworkSpeedLevel.SLOW, NetworkHealthMonitor.snapshot.value.level)
        NetworkHealthMonitor.finishCallTracking(slowCall, failed = false)

        // Explicit user dismiss clears immediately and suppresses follow-ups for RE_ALERT_SUPPRESS_MS
        NetworkHealthMonitor.dismissSlowWarning()
        assertEquals(NetworkSpeedLevel.NORMAL, NetworkHealthMonitor.snapshot.value.level)

        val secondCall = NetworkHealthMonitor.startCallTracking("slow2.example.com", isBackgroundAsset = false)
        nowMs += 12_000L
        NetworkHealthMonitor.evaluateNow()
        assertEquals(NetworkSpeedLevel.NORMAL, NetworkHealthMonitor.snapshot.value.level)
        NetworkHealthMonitor.finishCallTracking(secondCall, failed = false)

        // Once suppression window elapses, genuine 10s+ stall alerts again
        nowMs += NetworkHealthMonitor.RE_ALERT_SUPPRESS_MS + 1_000L
        val thirdCall = NetworkHealthMonitor.startCallTracking("slow3.example.com", isBackgroundAsset = false)
        nowMs += 10_500L
        NetworkHealthMonitor.evaluateNow()
        assertEquals(NetworkSpeedLevel.SLOW, NetworkHealthMonitor.snapshot.value.level)
        NetworkHealthMonitor.finishCallTracking(thirdCall, failed = false)
    }

    @Test
    fun `streaming media asset does not false-trigger slow header stall`() {
        var nowMs = 1_000L
        NetworkHealthMonitor.clockMillis = { nowMs }
        NetworkHealthMonitor.clockNanos = { nowMs * 1_000_000L }

        val mediaCall = NetworkHealthMonitor.startCallTracking("cdn.example.com", isBackgroundAsset = true)
        nowMs += 15_000L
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

        // Moderate 1.9s probe RTT does not false-trigger slow banner
        NetworkHealthMonitor.recordProbeResult(online = true, rttMs = 1_900L)
        assertEquals(NetworkSpeedLevel.NORMAL, NetworkHealthMonitor.snapshot.value.level)

        // 10s+ probe latency triggers SLOW and single healthy probe clears it immediately
        NetworkHealthMonitor.recordProbeResult(online = true, rttMs = 10_500L)
        assertEquals(NetworkSpeedLevel.SLOW, NetworkHealthMonitor.snapshot.value.level)
        assertEquals(10_500L, NetworkHealthMonitor.snapshot.value.measuredDelayMs)

        NetworkHealthMonitor.recordProbeResult(online = true, rttMs = 120L)
        assertEquals(NetworkSpeedLevel.NORMAL, NetworkHealthMonitor.snapshot.value.level)

        NetworkHealthMonitor.recordProbeResult(online = false, rttMs = 0L)
        assertEquals(NetworkSpeedLevel.OFFLINE, NetworkHealthMonitor.snapshot.value.level)
        assertFalse(NetworkHealthMonitor.snapshot.value.isSlow)

        // Reconnecting online clears suppression and stays NORMAL
        NetworkHealthMonitor.recordProbeResult(online = true, rttMs = 95L)
        assertEquals(NetworkSpeedLevel.NORMAL, NetworkHealthMonitor.snapshot.value.level)
    }
}
