package com.lagradost.cloudstream3.desktop.ui.components

import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.joran.JoranConfigurator
import ch.qos.logback.core.rolling.RollingFileAppender
import ch.qos.logback.core.rolling.SizeBasedTriggeringPolicy
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.RandomAccessFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DiagnosticLogsTest {
    @TempDir
    lateinit var dataDir: File

    @Test
    fun `report uses recent entries from active and rotated logs and redacts tokens`() {
        val logsDir = File(dataDir, "logs").apply { mkdirs() }
        File(logsDir, "app.1.log").writeText(
            (1..251).joinToString("\r\n", postfix = "\r\n") { "archive-entry-$it" },
        )
        val secret = "diagnostic-fixture-secret"
        val activeLog = File(logsDir, "app.log")
        RandomAccessFile(activeLog, "rw").use { file ->
            file.writeBytes("large-prefix-that-must-be-skipped\r\n")
            file.seek(64L * 1024 * 1024)
            file.write("\r\nactive-entry-1\r\nactive-entry-2 café token=$secret\r\n".toByteArray())
        }

        val report = buildDiagnosticReport(dataDir, dataDir)
        val entries = report.lineSequence().filter { it.startsWith("archive-entry-") || it.startsWith("active-entry-") }.toList()
        assertEquals(250, entries.size)
        assertEquals("archive-entry-4", entries.first())
        assertEquals("active-entry-2 café token=***MASKED***", entries.last())
        assertFalse(report.contains(secret))
        assertFalse(report.contains("large-prefix-that-must-be-skipped"))
    }

    @Test
    fun `report reads bounded crash file excerpts`() {
        RandomAccessFile(File(dataDir, "crash.log"), "rw").use { file ->
            file.writeBytes("old-crash-marker\n")
            file.seek(32L * 1024 * 1024)
            file.writeBytes("\nlatest-crash-marker\n")
        }
        RandomAccessFile(File(dataDir, "hs_err_pid123.log"), "rw").use { file ->
            file.writeBytes("native-crash-heading\n")
            file.writeBytes("native-frame\n".repeat(120))
            file.seek(32L * 1024 * 1024)
            file.writeBytes("\nlarge-native-crash-tail\n")
        }

        val report = buildDiagnosticReport(dataDir, File(dataDir, "worker"))
        assertTrue(report.contains("latest-crash-marker"))
        assertTrue(report.contains("native-crash-heading"))
        assertEquals(119, report.lineSequence().count { it == "native-frame" })
        assertFalse(report.contains("old-crash-marker"))
        assertFalse(report.contains("large-native-crash-tail"))
    }

    @Test
    fun `production log config retains three archives`() {
        val config = checkNotNull(javaClass.getResource("/logback.xml")).readText()
            .replace(
                Regex("""<define name="LOG_DIR"[^>]+/>"""),
                "<property name=\"LOG_DIR\" value=\"${dataDir.invariantSeparatorsPath}\" />",
            )
        val context = LoggerContext()
        try {
            JoranConfigurator().apply { this.context = context }.doConfigure(config.byteInputStream())
            val appender = assertIs<RollingFileAppender<*>>(context.getLogger("ROOT").getAppender("FILE"))
            assertTrue(appender.isStarted)
            val activeLog = File(dataDir, "app.log")
            val trigger = assertIs<SizeBasedTriggeringPolicy<*>>(appender.triggeringPolicy)
            assertEquals(8L * 1024 * 1024, trigger.maxFileSize.size)
            assertEquals(1000L, trigger.checkIncrement.milliseconds)
            repeat(5) { index ->
                activeLog.appendText("archive-$index")
                appender.rollover()
            }
            assertEquals(
                listOf("app.1.log", "app.2.log", "app.3.log", "app.log"),
                dataDir.list().orEmpty().sorted(),
            )
            assertEquals("archive-4", File(dataDir, "app.1.log").readText())
            assertEquals("archive-2", File(dataDir, "app.3.log").readText())
        } finally {
            context.stop()
        }
    }

    @Test
    fun `previous session logs and crash archives survive restart without startup log pollution`() {
        val logsDir = File(dataDir, "logs").apply { mkdirs() }
        val appLog = File(logsDir, "app.log")
        appLog.writeText("crashed-session-line-1\ncrashed-session-fatal-marker\n")

        com.lagradost.cloudstream3.desktop.init.CrashReports.archivePreviousAppLogIfPresent(dataDir)
        // Simulate new startup overwriting/appending app.log
        appLog.writeText("new-session-startup-line\n")

        val unexpectedReport = com.lagradost.cloudstream3.desktop.init.CrashReports.unexpectedExit(
            dataDir,
            previousPid = 999999L,
            sessionStartedAt = System.currentTimeMillis() - 10_000L,
        )
        assertTrue(unexpectedReport.contains("crashed-session-fatal-marker"))
        assertFalse(unexpectedReport.contains("new-session-startup-line"))

        val savedCrash = com.lagradost.cloudstream3.desktop.init.CrashReports.writeLatest(dataDir, unexpectedReport)
        assertTrue(savedCrash.isFile)
        val archivedFiles = com.lagradost.cloudstream3.desktop.init.CrashReports.archiveDir(dataDir).listFiles().orEmpty()
        assertTrue(archivedFiles.isNotEmpty())

        val bundle = buildDiagnosticReport(dataDir, dataDir)
        assertTrue(bundle.contains("SECTION 2: PREVIOUS SESSION LOGS (logs/previous-session.log)"))
        assertTrue(bundle.contains("crashed-session-fatal-marker"))
        assertTrue(bundle.contains("new-session-startup-line"))
    }
}
