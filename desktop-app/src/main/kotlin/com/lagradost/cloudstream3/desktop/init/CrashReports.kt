package com.lagradost.cloudstream3.desktop.init

import com.lagradost.cloudstream3.desktop.AppConfig
import com.lagradost.common.logging.LogBuffer
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant

internal object CrashReports {
    private const val MAX_SECTION_CHARS = 24 * 1024

    fun latestFile(appDataDir: File): File = File(appDataDir, "logs/last-crash.txt")

    fun writeLatest(appDataDir: File, report: String): File {
        val target = latestFile(appDataDir)
        Files.createDirectories(target.parentFile.toPath())
        val temp = Files.createTempFile(target.parentFile.toPath(), "crash-report-", ".tmp")
        try {
            Files.writeString(temp, report)
            try {
                Files.move(temp, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
        return target
    }

    fun fatal(appDataDir: File, thread: Thread, throwable: Throwable, rootCause: Throwable, location: String): String =
        buildString {
            appendLine(header("Unhandled exception", ProcessHandle.current().pid()))
            appendLine("Thread: ${redact(thread.name).take(256)}")
            appendLine("Subsystem: ${classifySubsystem(rootCause)}")
            appendLine("Exception: ${rootCause.javaClass.name}")
            appendLine("Message: ${redact(rootCause.message.orEmpty()).take(2048)}")
            appendLine("Location: ${redact(location).take(512)}")
            appendLine()
            appendLine("Exception stack trace")
            appendLine(redact(LogBuffer.formatThrowable(throwable)).take(MAX_SECTION_CHARS))
            appendLine()
            appendRecentLogs(appDataDir)
        }

    fun unexpectedExit(appDataDir: File, previousPid: Long?, sessionStartedAt: Long): String = buildString {
        appendLine(header("Previous session ended unexpectedly", previousPid))
        val legacyCrash = File(appDataDir, "crash.log").takeIf { it.isFile && it.lastModified() >= sessionStartedAt }
        val nativeLog = previousPid?.let { findNativeCrash(appDataDir, it, sessionStartedAt) }
        when {
            nativeLog != null -> {
                appendLine("JVM fatal error excerpt")
                appendLine(nativeExcerpt(nativeLog))
            }
            legacyCrash != null -> {
                appendLine("Previous crash log excerpt")
                appendLine(redact(legacyCrash.readDiagnosticTail()).takeLast(MAX_SECTION_CHARS))
            }
            else -> appendLine("The process exited without recording an exception. The available application log follows.")
        }
        appendLine()
        appendRecentLogs(appDataDir)
    }

    fun nativeExcerpt(file: File): String {
        val header = file.readDiagnosticHead().lineSequence()
            .takeWhile { !it.contains("S U M M A R Y") && !it.contains("Command Line:", ignoreCase = true) }
            .take(120)
            .joinToString("\n")
        return redact(header).take(MAX_SECTION_CHARS)
    }

    private fun header(reason: String, pid: Long?): String = buildString {
        appendLine("CloudStream Desktop crash report")
        appendLine("Recorded: ${Instant.now()}")
        appendLine("Reason: $reason")
        appendLine("Process ID: ${pid ?: "Unknown"}")
        appendLine("App version: ${AppConfig.APP_VERSION}")
        appendLine("OS: ${System.getProperty("os.name")} (${System.getProperty("os.arch")})")
        appendLine("Java: ${System.getProperty("java.version")}")
    }

    private fun StringBuilder.appendRecentLogs(appDataDir: File) {
        appendLine("Recent application logs")
        val recent = readApplicationLog(File(appDataDir, "logs")).joinToString("\n")
        appendLine(redact(recent).takeLast(MAX_SECTION_CHARS).ifBlank { "(No application logs available)" })
    }

    private fun findNativeCrash(appDataDir: File, pid: Long, sessionStartedAt: Long): File? {
        val candidateDirs = listOf(appDataDir) + listOfNotNull(
            System.getProperty("user.dir"),
            System.getenv("TMP"),
            System.getenv("TEMP"),
            System.getProperty("java.io.tmpdir"),
        ).filter { it.isNotBlank() }.map(::File)
        return candidateDirs.asSequence()
            .map { File(it, "hs_err_pid$pid.log") }
            .filter { it.isFile && it.lastModified() >= sessionStartedAt }
            .maxByOrNull { it.lastModified() }
    }

    fun redact(text: String): String {
        val sanitized = LogBuffer.sanitize(text)
        val home = System.getProperty("user.home").orEmpty()
        if (home.isBlank()) return sanitized
        return sanitized.replace(home.replace('/', '\\'), "<user-home>", ignoreCase = true)
            .replace(home.replace('\\', '/'), "<user-home>", ignoreCase = true)
    }
}
