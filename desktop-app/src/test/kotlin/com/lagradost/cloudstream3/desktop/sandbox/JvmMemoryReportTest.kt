package com.lagradost.cloudstream3.desktop.sandbox

import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxedPluginHost
import com.lagradost.cloudstream3.desktop.sandbox.protocol.JvmMemorySnapshot
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerProtocolSerializer
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerRequest
import com.lagradost.cloudstream3.desktop.sandbox.worker.PluginWorkerMain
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
}
