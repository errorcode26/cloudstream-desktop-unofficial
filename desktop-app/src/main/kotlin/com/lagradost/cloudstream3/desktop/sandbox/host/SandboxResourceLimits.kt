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
    const val CONCURRENT_CALLBACKS = 4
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
