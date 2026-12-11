package com.lagradost.cloudstream3.desktop.sandbox

import com.lagradost.cloudstream3.desktop.platform.browser.WebView2ProcessReport
import com.lagradost.cloudstream3.desktop.platform.browser.WebView2Profile
import com.lagradost.cloudstream3.desktop.platform.browser.WebView2ProfileSample
import com.lagradost.cloudstream3.desktop.player.webview.PlayerWebViewTiming
import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxedPluginHost
import com.lagradost.cloudstream3.desktop.sandbox.protocol.JvmMemorySnapshot
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerProtocolSerializer
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerRequest
import com.lagradost.cloudstream3.desktop.sandbox.worker.PluginWorkerMain
import com.lagradost.cloudstream3.desktop.platform.sandbox.ProcessMemorySnapshot
import com.sun.jna.Platform
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmMemoryReportTest {
    @Test
    fun `worker snapshot survives a protocol round trip`() {
        val request = WorkerRequest(23L, WorkerRequest.ACTION_MEMORY_SNAPSHOT)
        val incoming = WorkerProtocolSerializer.deserializeRequest(WorkerProtocolSerializer.serializeRequest(request))
        assertEquals("memorySnapshot", incoming.action)
        val reply = PluginWorkerMain.memorySnapshotResponse(incoming.id)
        val response = WorkerProtocolSerializer.deserializeResponse(WorkerProtocolSerializer.serializeResponse(reply))
        assertTrue(response.success)
        assertEquals(request.id, response.id)
        val snapshot = WorkerProtocolSerializer.mapper.readValue(response.payloadJson, JvmMemorySnapshot::class.java)
        assertTrue(snapshot.heap.usedBytes in 1..snapshot.heap.committedBytes)
        assertTrue(snapshot.loadedClasses > 0)
        assertTrue(snapshot.liveThreads > 0)
        assertNotNull(snapshot.pluginCount)
        assertTrue(snapshot.garbageCollectors.isNotEmpty())
    }

    @Test
    fun `requesting memory on a cold sandbox leaves it stopped`() = runBlocking {
        SandboxedPluginHost().use { host ->
            assertNull(host.captureWorkerMemory())
            assertNull(host.captureWorkerMemory())
        }
    }

    @Test
    fun `desktop report can be captured and copied independently of a worker`() = runBlocking {
        val report = JvmMemoryReport.capture()
        assertEquals(ProcessHandle.current().pid(), report.desktopPid)
        if (Platform.isWindows()) {
            val process = assertNotNull(report.desktopProcess)
            assertTrue(process.workingSetBytes > 0)
            assertTrue(process.privateCommitBytes > 0)
        }
        val text = report.copy(worker = null).format()
        assertTrue(text.contains("Heap"))
        assertTrue(text.contains("Loaded classes"))
        assertTrue(text.contains("Plugin worker unavailable"))
    }

    @Test
    fun `report distinguishes WebView2 process memory and UI lifecycle time`() {
        val report = JvmMemoryReport(
            capturedAt = java.time.Instant.EPOCH,
            desktopPid = 42L,
            desktopProcess = null,
            desktopJvm = JvmMemorySnapshot.capture(),
            worker = null,
            webView2 = WebView2ProcessReport(
                listOf(WebView2ProfileSample(WebView2Profile.PLAYER, 2, 1, ProcessMemorySnapshot(1048576L, 2097152L), 12.5)),
            ),
            playerWebViewTiming = PlayerWebViewTiming(readyAfterMillis = 120, closeCallMillis = 30),
        ).format()

        assertTrue(report.contains("Player controls / trailer · 2 processes"))
        assertTrue(report.contains("Private commit 2.0 MiB (1/2 measured)"))
        assertTrue(report.contains("12.5% of one core"))
        assertTrue(report.contains("Time to UI ready 120 ms · Native close call 30 ms"))
    }
}
