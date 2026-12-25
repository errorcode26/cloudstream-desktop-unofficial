package com.lagradost.cloudstream3.desktop.sandbox.host

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import okhttp3.ResponseBody
import okio.BufferedSource
import java.io.IOException

internal object SandboxResourceLimits {
    const val MESSAGE_BYTES = 8L * 1024 * 1024
    const val LOG_LINE_BYTES = 64L * 1024
    const val PROXY_BODY_BYTES = 4L * 1024 * 1024
    const val CONCURRENT_CALLBACKS = 8
}

internal class SandboxSizeLimit(message: String) : IOException(message)

internal fun BufferedSource.readWorkerLine(limit: Long): String? {
    val newline = indexOf('\n'.code.toByte(), 0, limit + 2)
    if (newline >= 0) {
        if (newline <= limit || (newline == limit + 1 && buffer[newline - 1] == '\r'.code.toByte())) {
            return readUtf8LineStrict(limit)
        }
    } else if (buffer.size <= limit) {
        return if (buffer.size == 0L) null else readUtf8(buffer.size)
    }
    throw SandboxSizeLimit("Worker line exceeded $limit bytes")
}

/**
 * Reads one diagnostic line. A line longer than [limit] is cut at [limit] bytes and the rest of
 * that line is thrown away, so one huge log line cannot break the worker stream.
 */
internal fun BufferedSource.readDiagnosticLine(limit: Long): String? {
    if (!request(1)) return null
    val kept = okio.Buffer()
    var truncated = false
    while (true) {
        if (!request(1)) break
        // Scan only buffered bytes: a newline-free line must not grow the host buffer past limit.
        val newline = indexOf('\n'.code.toByte(), 0, buffer.size)
        val chunkEnd = if (newline >= 0) newline else buffer.size
        val room = limit - kept.size
        val take = minOf(chunkEnd, room)
        if (take > 0) read(kept, take)
        if (chunkEnd > room) truncated = true
        val drop = chunkEnd - take + (if (newline >= 0) 1 else 0)
        if (drop > 0) skip(drop)
        if (newline >= 0) break
    }
    val text = kept.readUtf8()
    return if (truncated) "$text …[truncated]" else text
}

internal fun ResponseBody.readProxyText(limit: Long = SandboxResourceLimits.PROXY_BODY_BYTES): String {
    if (contentLength() > limit || source().request(limit + 1)) {
        throw SandboxSizeLimit("Proxy body exceeded $limit bytes")
    }
    return string()
}

internal class SandboxCallbackSlots(capacity: Int = SandboxResourceLimits.CONCURRENT_CALLBACKS) {
    private val permits = Semaphore(capacity)

    fun tryLaunch(scope: CoroutineScope, callback: suspend () -> Unit): Boolean {
        if (!permits.tryAcquire()) return false
        scope.launch { callback() }.invokeOnCompletion { permits.release() }
        return true
    }
}
