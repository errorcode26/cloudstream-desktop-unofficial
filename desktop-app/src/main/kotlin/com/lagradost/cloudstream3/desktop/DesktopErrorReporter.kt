package com.lagradost.cloudstream3.desktop

import com.lagradost.common.logging.AppLogger
import com.lagradost.common.logging.LogBuffer

object DesktopErrorReporter {
    private const val MAX_RETAINED_ERRORS = 100
    private const val MAX_ERROR_CHARS = 8 * 1024

    private val lock = Any()
    private val errors = ArrayDeque<String>()
    private var errorCount = 0

    @Volatile
    var onUpdate: ((Int) -> Unit)? = null

    fun report(title: String, throwable: Throwable? = null) {
        val message = buildString {
            append("[")
            append(System.currentTimeMillis())
            append("] ")
            append(LogBuffer.sanitize(title))
            if (throwable != null) {
                append("\n")
                append(LogBuffer.formatThrowable(throwable))
            }
        }
        synchronized(lock) {
            if (errors.size == MAX_RETAINED_ERRORS) errors.removeFirst()
            errors.addLast(message.take(MAX_ERROR_CHARS))
            errorCount++
        }
        AppLogger.i(message)
        onUpdate?.invoke(getCount())
    }

    fun getSnapshot(): String {
        synchronized(lock) {
            return if (errors.isEmpty()) {
                "No errors yet."
            } else {
                errors.joinToString("\n\n")
            }
        }
    }

    fun getCount(): Int {
        synchronized(lock) {
            return errorCount
        }
    }
}
