package com.lagradost.cloudstream3.desktop.sandbox.host

import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerCallbackResponse
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerProtocolSerializer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.buffer
import okio.source
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.InputStream
import java.io.StringWriter
import java.io.Writer
import java.lang.management.ManagementFactory
import java.util.zip.GZIPOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SandboxResourceLimitsTest {
    @Test
    fun `both line endings and a final unterminated frame respect UTF-8 byte limits`() {
        val source = Buffer().writeUtf8("éé\r\nabcd\nend")
        assertEquals("éé", source.readWorkerLine(4))
        assertEquals("abcd", source.readWorkerLine(4))
        assertEquals("end", source.readWorkerLine(4))
        assertNull(source.readWorkerLine(4))
        for (frame in listOf("ééx\n", "abcde\r\n", "abcde")) {
            assertFailsWith<SandboxSizeLimit> { Buffer().writeUtf8(frame).readWorkerLine(4) }
        }
    }

    private class RepeatingInput : InputStream() {
        var consumed = 0L
        override fun read(): Int = error("Expected a buffered read")
        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            bytes.fill(65, offset, offset + length)
            consumed += length
            return length
        }
    }

    @Test
    fun `unbounded inputs are rejected after at most one extra buffer segment`() {
        val ipc = RepeatingInput()
        val frameLimit = SandboxResourceLimits.MESSAGE_BYTES
        assertFailsWith<SandboxSizeLimit> { ipc.source().buffer().readWorkerLine(frameLimit) }
        assertTrue(ipc.consumed in (frameLimit + 1)..(frameLimit + 8192))

        val limit = SandboxResourceLimits.PROXY_BODY_BYTES
        for (declared in listOf(-1L, 1L, limit + 1)) {
            val input = RepeatingInput()
            val body = input.source().buffer().asResponseBody(contentLength = declared)
            assertFailsWith<SandboxSizeLimit> { body.use { it.readProxyText() } }
            if (declared > limit) assertEquals(0L, input.consumed)
            else assertTrue(input.consumed in (limit + 1)..(limit + 8192))
        }
    }

    @Test
    fun `body exactly at the limit keeps its declared encoding`() {
        val body = Buffer().writeByte(0xe9).asResponseBody("text/plain; charset=iso-8859-1".toMediaType())
        assertEquals("é", body.use { it.readProxyText(1) })
    }

    @Test
    fun `proxy caps decoded HTTP bytes and can serve the next request`() = runBlocking {
        MockWebServer().use { server ->
            val compressed = Buffer()
            GZIPOutputStream(compressed.outputStream()).use { gzip ->
                val block = ByteArray(8192)
                repeat((SandboxResourceLimits.PROXY_BODY_BYTES / block.size).toInt()) { gzip.write(block) }
                gzip.write(0)
            }
            server.enqueue(MockResponse().setHeader("Content-Encoding", "gzip").setBody(compressed))
            server.enqueue(MockResponse().setBody("ok"))
            val client = OkHttpClient()
            val request = Request.Builder().url(server.url("/")).build()
            assertFailsWith<SandboxSizeLimit> { client.newCall(request).readSandboxResponse() }
            assertEquals("ok", client.newCall(request).readSandboxResponse().body)
            val call = client.newCall(request)
            val pending = async(start = CoroutineStart.UNDISPATCHED) { call.readSandboxResponse() }
            pending.cancelAndJoin()
            assertTrue(call.isCanceled())
        }
    }

    @Test
    fun `overload starts no waiting jobs and cancelling the worker frees capacity`() = runBlocking {
        val slots = SandboxCallbackSlots(1)
        val worker = Job()
        val scope = CoroutineScope(coroutineContext + worker)
        val started = CompletableDeferred<Unit>()
        assertTrue(slots.tryLaunch(scope) {
            started.complete(Unit)
            kotlinx.coroutines.awaitCancellation()
        })
        started.await()
        repeat(100) { assertFalse(slots.tryLaunch(scope) { error("Over capacity") }) }
        worker.cancelAndJoin()
        val finished = CompletableDeferred<Unit>()
        assertTrue(slots.tryLaunch(this) { finished.complete(Unit) })
        finished.await()
    }

    @Test
    fun `consecutive streamed replies remain separate JSON frames`() {
        val text = StringWriter()
        val writer = text.buffered()
        val reply = WorkerCallbackResponse(1L, success = true, body = "one\ntwo\"")
        for (id in 1L..2L) {
            WorkerProtocolSerializer.writeCallbackResponse(writer, reply.copy(callbackId = id))
            writer.newLine()
        }
        writer.flush()
        assertEquals(listOf(reply, reply.copy(callbackId = 2L)), text.toString().trimEnd().lines()
            .map(WorkerProtocolSerializer::deserializeCallbackResponse))
    }

    @Test
    fun `writing a large reply avoids a second payload-sized allocation`() {
        val bean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        assumeTrue(bean?.isThreadAllocatedMemoryEnabled == true)
        val meter = requireNotNull(bean)
        val reply = WorkerCallbackResponse(1L, success = true, body = "x".repeat(1024 * 1024))
        Writer.nullWriter().buffered().use { writer ->
            fun measure(stream: Boolean): Long {
                val before = meter.currentThreadAllocatedBytes
                if (stream) WorkerProtocolSerializer.writeCallbackResponse(writer, reply)
                else writer.write(WorkerProtocolSerializer.serializeCallbackResponse(reply))
                writer.flush()
                return meter.currentThreadAllocatedBytes - before
            }
            measure(false)
            measure(true)
            val buffered = measure(false)
            val streamed = measure(true)
            println("1 MiB sandbox reply, writer-thread allocated bytes: buffered=$buffered streamed=$streamed")
            assertTrue(buffered - streamed >= 1024 * 1024,
                "Expected at least one payload-sized allocation saved, buffered=$buffered streamed=$streamed")
        }
    }
}
