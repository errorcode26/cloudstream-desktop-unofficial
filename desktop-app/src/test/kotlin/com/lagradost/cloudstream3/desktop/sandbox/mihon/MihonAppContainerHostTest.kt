package com.lagradost.cloudstream3.desktop.sandbox.mihon

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

class MihonAppContainerHostTest {

    @Test
    fun `spawns MihonWorkerMain inside isolated Windows AppContainer and passes ping and memorySnapshot`() = runBlocking {
        val host = MihonSandboxedHost(containerName = "Mihon.PluginWorker.Test.Sandbox.v1")
        try {
            host.start()
            assertTrue(host.isAlive(), "Mihon AppContainer worker should be alive after start")
            assertTrue(host.ping(), "Mihon worker should reply to ping over stdin/stdout")
            val snap = host.memorySnapshot()
            assertTrue(snap.heapMaxBytes > 0L, "Expected positive heap max from isolated Mihon JVM")
        } finally {
            host.close()
        }
    }
}
