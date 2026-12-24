package com.lagradost.cloudstream3.desktop.downloader

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TurboChunkDownloaderTest {
    @Test
    fun `parallel downloader falls back on ignored range and rejects incomplete preallocated state`() = runBlocking {
        val payload = ByteArray(5_100_000) { (it % 251).toByte() }
        val plainPayload = ByteArray(64) { (it + 1).toByte() }
        val tempDir = Files.createTempDirectory("cs_turbo_test_").toFile()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        server.createContext("/range-ignored") { ex ->
            try {
                val range = ex.requestHeaders.getFirst("Range")
                if (range == "bytes=0-0") {
                    ex.responseHeaders.add("Accept-Ranges", "bytes")
                    ex.responseHeaders.add("Content-Range", "bytes 0-0/${payload.size}")
                    ex.sendResponseHeaders(206, 1)
                    ex.responseBody.use { it.write(payload, 0, 1) }
                } else {
                    ex.responseHeaders.add("Accept-Ranges", "bytes")
                    ex.sendResponseHeaders(200, payload.size.toLong())
                    ex.responseBody.use { it.write(payload) }
                }
            } catch (_: java.io.IOException) {
            } finally {
                ex.close()
            }
        }
        server.createContext("/plain") { ex ->
            try {
                ex.responseHeaders.add("Content-Length", plainPayload.size.toString())
                ex.sendResponseHeaders(200, plainPayload.size.toLong())
                ex.responseBody.use { it.write(plainPayload) }
            } catch (_: java.io.IOException) {
            } finally {
                ex.close()
            }
        }
        server.start()
        try {
            val downloader = DirectStreamDownloader(maxWorkers = 2)
            val dest = File(tempDir, "movie.mp4")
            val part = File(tempDir, "stream.part")
            var lastProgress = 0L
            val ok = downloader.download(
                url = "http://127.0.0.1:${server.address.port}/range-ignored",
                headers = emptyMap(),
                destinationFile = dest,
                tempPartFile = part,
                totalBytesEstimated = payload.size.toLong(),
                onProgress = { downloaded, _, _ -> lastProgress = downloaded },
                isCancelled = { false },
            )
            assertTrue(ok)
            assertContentEquals(payload, part.readBytes())
            assertEquals(payload.size.toLong(), lastProgress)
            assertFalse(File(tempDir, "stream.part.download.meta").exists())

            val preallocated = File(tempDir, "preallocated.part")
            RandomAccessFile(preallocated, "rw").use { it.setLength(plainPayload.size.toLong()) }
            File(tempDir, "preallocated.part.download.meta")
                .writeText("TOTAL:${plainPayload.size}\nWORKERS:1\n0:0\n")
            val ok2 = downloader.download(
                url = "http://127.0.0.1:${server.address.port}/plain",
                headers = emptyMap(),
                destinationFile = File(tempDir, "plain.mp4"),
                tempPartFile = preallocated,
                totalBytesEstimated = plainPayload.size.toLong(),
                onProgress = { _, _, _ -> },
                isCancelled = { false },
            )
            assertTrue(ok2)
            assertContentEquals(plainPayload, preallocated.readBytes())
        } finally {
            server.stop(0)
            executor.shutdownNow()
            tempDir.deleteRecursively()
        }
    }
}
