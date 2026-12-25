package com.lagradost.cloudstream3.desktop.sandbox.host

internal enum class SandboxStderrLevel {
    ERROR,
    WARN,
    INFO,
    DEBUG,
}

private val JAVA_EXCEPTION_HEADER_REGEX = Regex(
    """^(?:Suppressed:\s+|Caused by:\s+)?(?:[a-zA-Z_$][\w$]*\.)*[A-Za-z_$][\w$]*(?:Exception|Error|Throwable)(?::.*|\s*)$""",
)

internal fun classifyWorkerStderrLine(trimmedLine: String): SandboxStderrLevel {
    return when {
        trimmedLine.contains(" ERROR ") ||
            trimmedLine.startsWith("[ERROR]") ||
            trimmedLine.startsWith("Error:") ||
            trimmedLine.startsWith("Exception") ||
            trimmedLine.startsWith("Caused by:") ||
            trimmedLine.startsWith("Suppressed:") ||
            trimmedLine.startsWith("at ") ||
            trimmedLine.startsWith("... ") ||
            trimmedLine.contains("Cannot create VM", ignoreCase = true) ||
            trimmedLine.contains("fatal", ignoreCase = true) ||
            JAVA_EXCEPTION_HEADER_REGEX.matches(trimmedLine) -> SandboxStderrLevel.ERROR
        trimmedLine.contains(" WARN ") || trimmedLine.startsWith("[WARN]") -> SandboxStderrLevel.WARN
        trimmedLine.contains(" INFO ") || trimmedLine.startsWith("[INFO]") -> SandboxStderrLevel.INFO
        else -> SandboxStderrLevel.DEBUG
    }
}

internal fun isStackTraceContinuationLine(trimmedLine: String): Boolean =
    trimmedLine.startsWith("at ") ||
        trimmedLine.startsWith("... ") ||
        trimmedLine.startsWith("Caused by:") ||
        trimmedLine.startsWith("Suppressed:")

internal fun isWorkerCrashBannerLine(trimmedLine: String): Boolean {
    return trimmedLine.startsWith("#") ||
        trimmedLine.contains("A fatal error has been detected", ignoreCase = true) ||
        trimmedLine.contains("EXCEPTION_") ||
        trimmedLine.contains("hs_err_pid", ignoreCase = true) ||
        trimmedLine.contains("OutOfMemoryError") ||
        trimmedLine.contains("Terminating due to", ignoreCase = true)
}

internal fun logNonJsonWorkerStdoutLine(
    appLogTag: String,
    trimmedLine: String,
    logger: org.slf4j.Logger,
) {
    if (trimmedLine.isEmpty()) return
    if (isWorkerCrashBannerLine(trimmedLine)) {
        com.lagradost.common.logging.AppLogger.e(appLogTag, trimmedLine)
    } else {
        logger.debug("Ignoring non-JSON worker message ({} characters)", trimmedLine.length)
    }
}
