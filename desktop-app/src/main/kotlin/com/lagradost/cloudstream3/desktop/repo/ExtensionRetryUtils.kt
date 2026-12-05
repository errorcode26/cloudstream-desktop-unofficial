package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.desktop.sandbox.host.PluginLoadFailureException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import java.io.IOException
import java.util.zip.ZipException

internal object ExtensionRetryUtils {

    fun isDefaultRetryable(error: Throwable): Boolean {
        return when (error) {
            is TimeoutCancellationException -> true
            is CancellationException -> false
            is SecurityException -> false
            is ZipException -> false
            is IllegalArgumentException -> false
            is PluginLoadFailureException -> !error.isPermanent
            is IOException -> true
            else -> {
                val cause = error.cause
                cause != null && cause !== error && isDefaultRetryable(cause)
            }
        }
    }

    suspend fun <T> retryOnTransientError(
        maxAttempts: Int = 2,
        initialDelayMs: Long = 350L,
        isRetryable: (Throwable) -> Boolean = ::isDefaultRetryable,
        onRetry: suspend (attempt: Int, error: Throwable) -> Unit = { _, _ -> },
        block: suspend (attempt: Int) -> T,
    ): T {
        val attempts = maxAttempts.coerceAtLeast(1)
        var lastError: Throwable? = null
        for (attempt in 1..attempts) {
            try {
                return block(attempt)
            } catch (t: Throwable) {
                lastError = t
                if (t is CancellationException && t !is TimeoutCancellationException) {
                    throw t
                }
                if (attempt >= attempts || !isRetryable(t)) {
                    throw t
                }
                onRetry(attempt, t)
                if (initialDelayMs > 0L) {
                    delay(initialDelayMs * attempt)
                }
            }
        }
        throw lastError ?: IllegalStateException("Retry loop exhausted without result")
    }

    fun formatFailureReason(error: Throwable?): String {
        if (error == null) return "Unknown error"
        return formatFailureMessage(error.message ?: error.javaClass.simpleName)
    }

    fun formatFailureMessage(raw: String?): String {
        val clean = raw?.lineSequence()
            ?.firstOrNull { it.isNotBlank() }
            ?.trim()
            ?.removePrefix("java.io.IOException:")
            ?.removePrefix("IOException:")
            ?.trim()
            ?: "Unknown error"
        return if (clean.length > 140) clean.take(137) + "..." else clean
    }
}
