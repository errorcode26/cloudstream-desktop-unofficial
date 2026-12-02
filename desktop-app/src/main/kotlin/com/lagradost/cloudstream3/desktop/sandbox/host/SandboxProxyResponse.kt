package com.lagradost.cloudstream3.desktop.sandbox.host

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class SandboxProxyResponse(
    val code: Int,
    val redirect: String? = null,
    val contentType: String = "text/html",
    val body: String = "",
)

internal suspend fun Call.readSandboxResponse(): SandboxProxyResponse = suspendCancellableCoroutine { result ->
    result.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            result.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                val hop = response.use {
                    if (it.isRedirect) {
                        SandboxProxyResponse(it.code, redirect = it.header("Location").orEmpty())
                    } else {
                        SandboxProxyResponse(it.code, contentType = it.header("Content-Type") ?: "text/html",
                            body = it.body.readProxyText())
                    }
                }
                result.resume(hop)
            } catch (e: Exception) {
                result.resumeWithException(e)
            }
        }
    })
}
