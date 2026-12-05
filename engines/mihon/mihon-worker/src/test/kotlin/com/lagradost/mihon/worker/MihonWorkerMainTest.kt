package com.lagradost.mihon.worker

import com.lagradost.mihon.ipc.MihonMemorySnapshotDto
import com.lagradost.mihon.ipc.MihonProtocolSerializer
import com.lagradost.mihon.ipc.MihonWorkerRequest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.file.Path
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MihonWorkerMainTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `worker loop handles ping init and memorySnapshot over pipes cleanly`() = runBlocking {
        MihonWorkerMain.initializeEngine(tempDir.resolve("compat").toFile())

        val toWorkerIn = PipedInputStream()
        val hostWriter = PipedOutputStream(toWorkerIn)
        val fromWorkerIn = PipedInputStream()
        val workerOut = PipedOutputStream(fromWorkerIn)

        val workerThread = thread(isDaemon = true) {
            MihonWorkerMain.runLoop(toWorkerIn, workerOut)
        }

        val reader = fromWorkerIn.bufferedReader()
        val writer = hostWriter.bufferedWriter()

        fun sendAndReceive(req: MihonWorkerRequest) = run {
            MihonProtocolSerializer.writeLine(writer, MihonProtocolSerializer.encode(req))
            val line = reader.readLine()
            val msg = MihonProtocolSerializer.parseHostInbound(line)
            (msg as MihonProtocolSerializer.HostInboundMessage.Response).value
        }

        val pingResp = sendAndReceive(MihonWorkerRequest(id = 1L, action = MihonWorkerRequest.ACTION_PING))
        assertTrue(pingResp.success)
        assertEquals("\"pong\"", pingResp.payloadJson)

        val initResp = sendAndReceive(
            MihonWorkerRequest(
                id = 2L,
                action = MihonWorkerRequest.ACTION_INIT,
                sandboxDataDir = tempDir.resolve("compat-profile-0").toFile().absolutePath,
            ),
        )
        assertTrue(initResp.success)

        val memResp = sendAndReceive(MihonWorkerRequest(id = 3L, action = MihonWorkerRequest.ACTION_MEMORY_SNAPSHOT))
        assertTrue(memResp.success)
        val snap = MihonProtocolSerializer.decode<MihonMemorySnapshotDto>(memResp.payloadJson!!)
        assertTrue(snap.heapMaxBytes > 0L)

        writer.close()
        workerThread.join(5_000)
    }
}
