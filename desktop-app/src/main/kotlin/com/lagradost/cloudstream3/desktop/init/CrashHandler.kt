package com.lagradost.cloudstream3.desktop.init

import com.lagradost.cloudstream3.desktop.ui.components.openLogsFolder
import com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler
import com.lagradost.common.platform.PlatformPaths
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Desktop
import java.awt.Dialog
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.SwingUtilities
import javax.swing.WindowConstants

fun initCrashHandler() {
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        showFatalCrashDialog(thread, throwable)
    }
}

fun classifySubsystem(t: Throwable): String {
    return when (t) {
        is java.security.GeneralSecurityException,
        is java.security.InvalidParameterException,
        is javax.net.ssl.SSLException,
        is javax.net.ssl.SSLHandshakeException -> "Security & Cryptography / TLS Engine"
        is LinkageError,
        is ClassNotFoundException,
        is NoClassDefFoundError,
        is ExceptionInInitializerError -> "JVM Runtime & ClassLoading Engine"
        is kotlinx.coroutines.TimeoutCancellationException,
        is kotlinx.coroutines.CancellationException -> "Coroutine Concurrency & Lifecycles"
        is java.io.IOException,
        is java.nio.file.FileSystemException -> "Windows Disk & File I/O Engine"
        is java.sql.SQLException -> "Database & KeyValue Storage Engine"
        is OutOfMemoryError -> "Memory Exhaustion (OOM)"
        else -> "Application Core Runtime"
    }
}

private val isCrashDialogShowing = AtomicBoolean(false)

private fun flushApplicationLogsBeforeCrash(throwable: Throwable) {
    runCatching {
        val slf4jLogger = org.slf4j.LoggerFactory.getLogger("CrashHandler")
        slf4jLogger.error("Fatal unhandled exception: ${throwable.javaClass.name}: ${throwable.message}", throwable)
        val factory = org.slf4j.LoggerFactory.getILoggerFactory()
        if (factory is ch.qos.logback.classic.LoggerContext) {
            factory.stop()
        }
    }
}

fun showFatalCrashDialog(thread: Thread, throwable: Throwable) {
    if (!isCrashDialogShowing.compareAndSet(false, true)) {
        System.err.println("Secondary fatal error: ${throwable.javaClass.name}")
        return
    }

    flushApplicationLogsBeforeCrash(throwable)

    val rootCause = generateSequence(throwable) { it.cause }.take(32).last()
    val failingElement = throwable.stackTrace.firstOrNull { it.className.startsWith("com.lagradost") }
        ?: throwable.stackTrace.firstOrNull()
    val location = failingElement?.let { "${it.fileName ?: "Unknown"}:${it.lineNumber} in ${it.methodName}" }
        ?: "Unknown code location"
    val appDataDir = PlatformPaths.appDataDir
    val crashReport = try {
        CrashReports.fatal(appDataDir, thread, throwable, rootCause, location)
    } catch (_: Throwable) {
        "CloudStream Desktop crash report\nUnhandled exception: ${rootCause.javaClass.name}\nLocation: $location\n"
    }
    val savedReport = try {
        CrashReports.writeLatest(appDataDir, crashReport)
    } catch (e: Throwable) {
        System.err.println("Could not save crash report: ${e.javaClass.simpleName}")
        null
    }

    val showDialog = {
        renderAndShowCrashDialog(thread, rootCause, location, crashReport, savedReport)
    }
    if (!SwingUtilities.isEventDispatchThread()) {
        try {
            SwingUtilities.invokeAndWait { showDialog() }
            return
        } catch (e: Throwable) { System.err.println("CrashHandler internal note: ${e.message}") }
    }
    showDialog()
}

private fun renderAndShowCrashDialog(
    thread: Thread,
    rootCause: Throwable,
    location: String,
    crashReport: String,
    savedReport: File?,
) {
    try {
        val rootCauseClass = rootCause.javaClass.name
        val rootCauseMsg = CrashReports.redact(rootCause.message ?: "No detailed error message available.").take(512)
        val subsystem = classifySubsystem(rootCause)

        val panel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = BorderFactory.createEmptyBorder(14, 16, 12, 16)
        }

        val headerLabel = JLabel("<html><b><font size='5' color='#D32F2F'>Fatal Crash Detected</font></b></html>")
        val subsystemLabel = JLabel("<html><b>Subsystem:</b> <font color='#1976D2'>$subsystem</font></html>")
        val threadLabel = JLabel("Thread: ${thread.name.take(256)}")
        val errorLabel = JLabel("<html><b>Exception:</b> <code>$rootCauseClass</code></html>")
        val causeLabel = JLabel("Reason: $rootCauseMsg")
        val locLabel = JLabel("Location: $location")

        panel.add(headerLabel)
        panel.add(Box.createVerticalStrut(8))
        panel.add(subsystemLabel)
        panel.add(Box.createVerticalStrut(4))
        panel.add(threadLabel)
        panel.add(Box.createVerticalStrut(4))
        panel.add(errorLabel)
        panel.add(Box.createVerticalStrut(4))
        panel.add(causeLabel)
        panel.add(Box.createVerticalStrut(4))
        panel.add(locLabel)
        panel.add(Box.createVerticalStrut(10))

        val textArea = JTextArea(crashReport).apply {
            isEditable = false
            font = Font("Consolas", Font.PLAIN, 12)
            background = Color(24, 24, 24)
            foreground = Color(220, 220, 220)
            caretPosition = 0
            border = BorderFactory.createEmptyBorder(8, 8, 8, 8)
        }
        val scrollPane = JScrollPane(textArea).apply {
            preferredSize = Dimension(780, 320)
        }
        panel.add(scrollPane)
        panel.add(Box.createVerticalStrut(8))

        val footerLabel = JLabel(savedReport?.let { "Report saved to: ${it.absolutePath}" } ?: "Could not save report. Use Copy Crash Report below.")
        panel.add(footerLabel)

        val dialog = JDialog(null as java.awt.Window?, "CloudStream Crash Reporter & Diagnostics", Dialog.ModalityType.APPLICATION_MODAL)
        dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE

        val buttonBar = JPanel(FlowLayout(FlowLayout.RIGHT, 8, 8)).apply {
            border = BorderFactory.createEmptyBorder(0, 12, 8, 12)
        }

        val isDbCrash = subsystem == "Database & KeyValue Storage Engine" || rootCause is java.sql.SQLException
        if (isDbCrash) {
            val repairBtn = JButton("Repair Database").apply {
                addActionListener {
                    val ok = try {
                        com.lagradost.common.db.DatabaseFactory.repairDatabase()
                    } catch (e: Throwable) {
                        System.err.println("Database repair failure in crash handler: ${e.message}")
                        false
                    }
                    footerLabel.text = if (ok) {
                        "<html><font size='2' color='#388E3C'><b>Corrupted database quarantined to .bak and rebuilt. Relaunch the app.</b></font></html>"
                    } else {
                        "<html><font size='2' color='#D32F2F'><b>Repair failed. Check logs for details.</b></font></html>"
                    }
                }
            }
            buttonBar.add(repairBtn)
        }

        val copyBtn = JButton("Copy Crash Report").apply {
            addActionListener {
                val ok = ExternalLinkHandler.copyToClipboard(crashReport)
                footerLabel.text = if (ok) {
                    "<html><font size='2' color='#388E3C'><b>Copied full crash report (${crashReport.length} chars) to clipboard.</b></font></html>"
                } else {
                    "<html><font size='2' color='#D32F2F'><b>Clipboard unavailable. Click Open Crash Report or Open Logs Folder instead.</b></font></html>"
                }
            }
        }
        val openReportBtn = JButton("Open Crash Report").apply {
            addActionListener {
                if (savedReport == null || !savedReport.exists()) {
                    footerLabel.text = "No report file was saved. Use Copy Crash Report to keep it."
                } else {
                    try {
                        Desktop.getDesktop().open(savedReport)
                    } catch (_: Exception) {
                        runCatching { ProcessBuilder("notepad.exe", savedReport.absolutePath).start() }
                            .onFailure { footerLabel.text = "Could not open ${savedReport.absolutePath}" }
                    }
                }
            }
        }
        val openLogsBtn = JButton("Open Logs Folder").apply {
            addActionListener {
                if (!openLogsFolder()) {
                    footerLabel.text = "Logs folder: ${PlatformPaths.logsDir.absolutePath}"
                }
            }
        }
        val safeModeBtn = JButton("Restart in Safe Mode").apply {
            addActionListener {
                try {
                    File(PlatformPaths.appDataDir, ".safe_mode").createNewFile()
                    footerLabel.text = "<html><font size='2' color='#E65100'><b>Safe Mode armed (.safe_mode created). Relaunch app to enter Safe Mode.</b></font></html>"
                } catch (e: Throwable) {
                    footerLabel.text = "Failed arming Safe Mode: ${e.message}"
                }
            }
        }
        val exitBtn = JButton("Close & Exit").apply {
            addActionListener { dialog.dispose() }
        }

        buttonBar.add(copyBtn)
        buttonBar.add(openReportBtn)
        buttonBar.add(openLogsBtn)
        buttonBar.add(safeModeBtn)
        buttonBar.add(exitBtn)

        dialog.contentPane.layout = BorderLayout()
        dialog.contentPane.add(panel, BorderLayout.CENTER)
        dialog.contentPane.add(buttonBar, BorderLayout.SOUTH)
        dialog.pack()
        dialog.setLocationRelativeTo(null)
        dialog.isVisible = true
    } catch (t: Throwable) {
        t.printStackTrace()
    }
    kotlin.system.exitProcess(1)
}
