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
