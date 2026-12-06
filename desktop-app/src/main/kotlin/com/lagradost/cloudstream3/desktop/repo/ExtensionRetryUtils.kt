package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.desktop.sandbox.host.PluginLoadFailureException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import java.io.IOException
import java.util.zip.ZipException

internal enum class FailureCategory {
    TRANSIENT,
    DETERMINISTIC,
    CANCELLED,
}

internal object ExtensionRetryUtils {

    private val deterministicMessageMarkers = listOf(
        "ClassNotFoundException",
        "NoClassDefFoundError",
        "VerifyError",
        "ClassFormatError",
        "UnsupportedClassVersionError",
        "ZipException",
        "SecurityException",
        "NoSuchMethodError",
        "NoSuchFieldError",
        "IncompatibleClassChangeError",
        "un-transpilable",
        "no valid JAR was produced",
        "disagrees with the update catalog",
        "checksum mismatch",
        "corrupted or not a valid ZIP",
        "pluginClassName",
        "SHA-256 mismatch",
    )

    fun isDeterministicErrorMessage(message: String?): Boolean {
        val msg = message ?: return false
        return deterministicMessageMarkers.any { marker -> msg.contains(marker, ignoreCase = true) }
    }

    fun classifyFailure(error: Throwable): FailureCategory {
        if (error is CancellationException && error !is TimeoutCancellationException) {
            return FailureCategory.CANCELLED
        }
        val deterministic = generateSequence(error) { it.cause }
            .take(16)
            .any { t ->
                when (t) {
                    is TimeoutCancellationException -> false
                    is CancellationException -> false
                    is PluginLoadFailureException -> t.isPermanent
                    is SecurityException,
                    is ZipException,
                    is IllegalArgumentException,
                    is LinkageError,
                    is ClassNotFoundException -> true
                    else -> isDeterministicErrorMessage(t.message)
                }
            }
        if (deterministic) return FailureCategory.DETERMINISTIC
        return if (isDefaultRetryable(error)) FailureCategory.TRANSIENT else FailureCategory.DETERMINISTIC
    }

    fun isDeterministicFailure(error: Throwable): Boolean =
        classifyFailure(error) == FailureCategory.DETERMINISTIC

    fun isDefaultRetryable(error: Throwable): Boolean {
        return when (error) {
            is TimeoutCancellationException -> true
            is CancellationException -> false
            is SecurityException -> false
            is ZipException -> false
            is IllegalArgumentException -> false
            is LinkageError -> false
            is ClassNotFoundException -> false
            is PluginLoadFailureException -> !error.isPermanent
            is IOException -> {
                val msg = error.message.orEmpty()
                deterministicMessageMarkers.none { msg.contains(it, ignoreCase = true) }
            }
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
