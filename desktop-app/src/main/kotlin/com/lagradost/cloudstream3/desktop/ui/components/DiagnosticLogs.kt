package com.lagradost.cloudstream3.desktop.ui.components

import com.lagradost.cloudstream3.desktop.AppConfig
import com.lagradost.cloudstream3.desktop.DesktopErrorReporter
import com.lagradost.cloudstream3.desktop.init.APPLICATION_LOG_LINES
import com.lagradost.cloudstream3.desktop.init.CrashReports
import com.lagradost.cloudstream3.desktop.init.readApplicationLog
import com.lagradost.cloudstream3.desktop.init.readDiagnosticHead
import com.lagradost.cloudstream3.desktop.init.readDiagnosticTail
import com.lagradost.cloudstream3.desktop.init.readPreviousSessionLog
import com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler
import com.lagradost.common.logging.LogBuffer
import com.lagradost.common.platform.PlatformPaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.time.LocalDateTime

/**
 * Diagnostic log retrieval and bundle generation for bug reporting and crash recovery.
 */
fun openLogsFolder(): Boolean {
    return try {
        val logsDir = File(com.lagradost.common.platform.PlatformPaths.appDataDir, "logs").apply {
            if (!exists()) mkdirs()
        }
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            Desktop.getDesktop().open(logsDir)
            true
        } else {
            ProcessBuilder("explorer.exe", logsDir.absolutePath).start()
            true
        }
    } catch (_: Throwable) {
        false
    }
}

suspend fun copyDiagnosticLogsToClipboard(): Boolean = copyReportToClipboard {
    buildDiagnosticReport(PlatformPaths.appDataDir, PlatformPaths.sandboxDir)
}

suspend fun copyLastCrashReportToClipboard(): Boolean = copyReportToClipboard {
    val appDataDir = PlatformPaths.appDataDir
    val crashText = CrashReports.latestFile(appDataDir).readDiagnosticHead()
        .takeIf { it.isNotBlank() }
        ?.let(CrashReports::redact)
        ?: return@copyReportToClipboard null
    val prevLines = readPreviousSessionLog(File(appDataDir, "logs"))
    if (prevLines.isNotEmpty() && !crashText.contains("Previous session logs")) {
        buildString {
            appendLine(crashText.trimEnd())
            appendLine()
            appendLine("=== PREVIOUS SESSION LOGS (before restart) ===")
            prevLines.forEach { appendLine(CrashReports.redact(it)) }
        }
    } else {
        crashText
    }
}

private suspend fun copyReportToClipboard(buildReport: () -> String?): Boolean = withContext(Dispatchers.IO) {
    try {
        val diagnosticInfo = buildReport() ?: return@withContext false
        ensureActive()
        ExternalLinkHandler.copyToClipboard(diagnosticInfo)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}

internal fun buildDiagnosticReport(appDataDir: File, sandboxDir: File): String =
    LogBuffer.sanitize(
        buildString {
            appendLine("============================================================")
            appendLine("CLOUDSTREAM DESKTOP - FULL DIAGNOSTIC REPORT")
            appendLine("Timestamp: ${LocalDateTime.now()}")
            appendLine("App Version: ${AppConfig.APP_VERSION}")
            appendLine("OS: ${System.getProperty("os.name")} (${System.getProperty("os.arch")})")
            appendLine("Java Runtime: ${System.getProperty("java.version")} (${System.getProperty("java.vendor")})")
            appendLine("============================================================")

            appendLine()
            appendLine("============================================================")
            appendLine("SECTION 1: NATIVE JVM & FATAL CRASH DUMP")
            appendLine("============================================================")

            var hasCrashSection = false
            val savedCrash = CrashReports.latestFile(appDataDir).readDiagnosticHead()
            if (savedCrash.isNotBlank()) {
                appendLine("[Saved Crash Report (last-crash.txt)]:")
                appendLine(savedCrash)
                hasCrashSection = true
            }
            val crashTail = if (hasCrashSection) "" else File(appDataDir, "crash.log").readDiagnosticTail()
            if (crashTail.isNotBlank()) {
                appendLine("[Fatal Unhandled Crash (crash.log)]:")
                appendLine(LogBuffer.sanitize(crashTail).takeLast(4000).trim())
                appendLine()
                hasCrashSection = true
            }

            val searchDirs = listOf(sandboxDir, appDataDir)
            val latestNativeCrash = searchDirs.flatMap { dir ->
                dir.listFiles { f -> f.name.startsWith("hs_err_pid") && f.name.endsWith(".log") }?.toList() ?: emptyList()
            }.filter { System.currentTimeMillis() - it.lastModified() < 48 * 3600 * 1000L }
                .maxByOrNull { it.lastModified() }

            val nativeCrashHead = latestNativeCrash?.let(CrashReports::nativeExcerpt).orEmpty()
            if (latestNativeCrash != null && nativeCrashHead.isNotBlank()) {
                appendLine("[Latest Native JVM Crash Dump (${latestNativeCrash.name})]:")
                appendLine(nativeCrashHead)
                hasCrashSection = true
            }

            if (!hasCrashSection) {
                appendLine("(No native JVM or fatal unhandled crashes recorded)")
            }

            appendLine()
            appendLine("============================================================")
            appendLine("SECTION 2: PREVIOUS SESSION LOGS (logs/previous-session.log)")
            appendLine("============================================================")
            val previousLines = readPreviousSessionLog(File(appDataDir, "logs"))
            if (previousLines.isNotEmpty()) {
                previousLines.forEach { appendLine(it) }
            } else {
                appendLine("(No previous session log archived)")
            }

            appendLine()
            appendLine("============================================================")
            appendLine("SECTION 3: CURRENT SESSION LOGS (logs/app.log)")
            appendLine("============================================================")
            val diskLines = readApplicationLog(File(appDataDir, "logs"))

            if (diskLines.isNotEmpty()) {
                diskLines.forEach { appendLine(it) }
            } else {
                val snapshot = LogBuffer.getSnapshot().takeLast(APPLICATION_LOG_LINES)
                if (snapshot.isNotEmpty()) {
                    appendLine(LogBuffer.exportLogsAsText(snapshot))
                } else {
                    appendLine("(No application logs recorded)")
                }
            }

            appendLine()
            appendLine("============================================================")
            appendLine("SECTION 4: RUNTIME ERROR REGISTRY (DesktopErrorReporter)")
            appendLine("============================================================")
            appendLine(DesktopErrorReporter.getSnapshot())
            appendLine("============================================================")
        },
    )
