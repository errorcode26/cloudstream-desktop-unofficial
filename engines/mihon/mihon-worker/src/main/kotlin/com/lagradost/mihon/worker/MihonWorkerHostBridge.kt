package com.lagradost.mihon.worker

import com.lagradost.mihon.ipc.MihonProtocolSerializer
import com.lagradost.mihon.ipc.MihonWorkerCallbackRequest
import com.lagradost.mihon.ipc.MihonWorkerCallbackResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Writer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

internal object MihonWorkerHostBridge {
    @Volatile
    var rpcWriter: Writer? = null

    private val nextCallbackId = AtomicLong(1L)
    private val pendingCallbacks = ConcurrentHashMap<Long, CompletableDeferred<MihonWorkerCallbackResponse>>()

    fun completeCallback(response: MihonWorkerCallbackResponse) {
        pendingCallbacks.remove(response.callbackId)?.complete(response)
    }

    fun failAllPending(reason: String) {
        val entries = pendingCallbacks.entries.toList()
        entries.forEach { (id, deferred) ->
            pendingCallbacks.remove(id)
            deferred.complete(
                MihonWorkerCallbackResponse(
                    callbackId = id,
                    success = false,
                    error = reason,
                ),
            )
        }
    }

    fun requestWebViewSolveBlocking(
        url: String,
        host: String,
        headers: Map<String, String>,
        timeoutMs: Long = 120_000L,
    ): MihonWorkerCallbackResponse? = runBlocking {
        val writer = rpcWriter ?: return@runBlocking null
        val id = nextCallbackId.getAndIncrement()
        val deferred = CompletableDeferred<MihonWorkerCallbackResponse>()
        pendingCallbacks[id] = deferred

        val req = MihonWorkerCallbackRequest(
            callbackId = id,
            action = MihonWorkerCallbackRequest.ACTION_WEBVIEW_SOLVE,
            url = url,
            host = host,
            headers = headers,
        )
        try {
            synchronized(writer) {
                MihonProtocolSerializer.writeLine(writer, MihonProtocolSerializer.encode(req))
            }
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            pendingCallbacks.remove(id)
        }
    }
}
