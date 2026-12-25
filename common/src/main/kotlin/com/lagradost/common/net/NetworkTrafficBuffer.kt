package com.lagradost.common.net

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe ring buffer and reactive dispatcher for HTTP network requests in DevStudio.
 */
object NetworkTrafficBuffer {
    const val DEFAULT_MAX_CAPACITY: Int = 500

    private val idCounter = AtomicLong(1)
    private val entries = LinkedHashMap<Long, NetworkRequestEntry>(DEFAULT_MAX_CAPACITY, 0.75f, false)
    private val activeRequests = ConcurrentHashMap<Long, NetworkRequestEntry>()
    // Compound check/update/evict operations must stay atomic against concurrent writers.
    private val bufferLock = Any()

    private val _networkFlow = MutableSharedFlow<NetworkRequestEntry>(
        replay = 0,
        extraBufferCapacity = 200,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val networkFlow: SharedFlow<NetworkRequestEntry> = _networkFlow.asSharedFlow()

    fun recordStart(
        method: String,
        url: String,
        host: String,
        path: String,
        requestHeaders: Map<String, String>,
        requestBody: String? = null,
    ): Long {
        val id = idCounter.getAndIncrement()
        val entry = NetworkRequestEntry(
            id = id,
            timestamp = System.currentTimeMillis(),
            method = method,
            url = url,
            host = host,
            path = path,
            requestHeaders = requestHeaders,
            requestBody = requestBody,
        )

        synchronized(bufferLock) {
            activeRequests[id] = entry
            entries[id] = entry
            while (entries.size > DEFAULT_MAX_CAPACITY) {
                val it = entries.entries.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
        }

        _networkFlow.tryEmit(entry)
        return id
    }

    fun recordComplete(
        id: Long,
        statusCode: Int,
        statusMessage: String,
        durationMs: Long,
        responseHeaders: Map<String, String>,
        responseBody: String? = null,
        responseSize: Long = 0L,
        contentType: String? = null,
        error: String? = null,
    ) {
        val updated = synchronized(bufferLock) {
            val original = activeRequests.remove(id)
            val entry = (
                original ?: NetworkRequestEntry(
                    id = id,
                    method = "GET",
                    url = "",
                    host = "",
                    path = "",
                )
                ).copy(
                statusCode = statusCode,
                statusMessage = statusMessage,
                durationMs = durationMs,
                responseHeaders = responseHeaders,
                responseBody = responseBody,
                responseSize = responseSize,
                contentType = contentType,
                error = error,
            )

            entries[id] = entry
            while (entries.size > DEFAULT_MAX_CAPACITY) {
                val it = entries.entries.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
            entry
        }

        _networkFlow.tryEmit(updated)
    }

    fun getSnapshot(): List<NetworkRequestEntry> {
        return synchronized(bufferLock) {
            entries.values.toList()
        }
    }

    fun forgetPending(ids: Collection<Long>) {
        synchronized(bufferLock) { ids.forEach { activeRequests.remove(it) } }
    }

    fun clear() {
        synchronized(bufferLock) {
            entries.clear()
            activeRequests.clear()
        }
    }

    fun filter(
        snapshot: List<NetworkRequestEntry>,
        query: String? = null,
        methodFilter: String? = null,
        errorsOnly: Boolean = false,
    ): List<NetworkRequestEntry> {
        val cleanQuery = query?.trim()?.lowercase()
        return snapshot.filter { entry ->
            if (errorsOnly && !entry.isError) return@filter false
            if (!methodFilter.isNullOrBlank() && !entry.method.equals(methodFilter, ignoreCase = true)) return@filter false
            if (!cleanQuery.isNullOrBlank()) {
                val matches = entry.url.lowercase().contains(cleanQuery) ||
                    entry.host.lowercase().contains(cleanQuery) ||
                    entry.path.lowercase().contains(cleanQuery) ||
                    entry.statusCode.toString().contains(cleanQuery) ||
                    entry.method.lowercase().contains(cleanQuery) ||
                    (entry.error?.lowercase()?.contains(cleanQuery) == true)
                if (!matches) return@filter false
            }
            true
        }
    }

    fun exportAsText(entries: List<NetworkRequestEntry>): String {
        return buildString {
            for (entry in entries) {
                appendLine("[${entry.formattedTime}] [${entry.method}] [${entry.statusCode}] ${entry.durationMs}ms - ${entry.url}")
                if (entry.error != null) {
                    appendLine("  Error: ${entry.error}")
                }
            }
        }
    }
}
