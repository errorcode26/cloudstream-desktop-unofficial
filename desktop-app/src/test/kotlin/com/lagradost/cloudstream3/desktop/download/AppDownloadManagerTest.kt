package com.lagradost.cloudstream3.desktop.download

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AppDownloadManagerTest {
    @Test
    fun `restarting a download keeps the new attempt completed`() = runBlocking {
        val tempDir = Files.createTempDirectory("cs_app_dl_restart_").toFile()
        val server = MockWebServer()
        val id = "restart_race_test"
        val releaseFirst = CountDownLatch(1)
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("second-attempt"))
            server.start()
            val target = File(tempDir, "app.bin")
            val entered = CompletableDeferred<Unit>()
            AppDownloadManager.startDownload(
                id = id,
                title = "First attempt",
                url = "http://127.0.0.1:1/unused",
                targetFile = target,
                resolveSource = {
                    entered.complete(Unit)
                    releaseFirst.await(5, TimeUnit.SECONDS)
                    currentCoroutineContext().ensureActive()
                    AppDownloadManager.ResolvedDownload(url = server.url("/second").toString())
                },
            )
            entered.await()
            val secondJob = AppDownloadManager.startDownload(
                id = id,
                title = "Second attempt",
                url = server.url("/second").toString(),
                targetFile = target,
            )
            secondJob.join()
            assertEquals(TaskStatus.COMPLETED, AppDownloadManager.getTask(id)?.status)
            assertEquals("second-attempt", target.readText())

            releaseFirst.countDown()
            delay(250)
            assertEquals(
                TaskStatus.COMPLETED,
                AppDownloadManager.getTask(id)?.status,
                "A stale attempt must not overwrite the new task status",
            )
            assertEquals("second-attempt", target.readText())
            assertTrue(target.exists())
        } finally {
            releaseFirst.countDown()
            AppDownloadManager.dismissTask(id)
            server.shutdown()
            tempDir.deleteRecursively()
        }
    }
}
