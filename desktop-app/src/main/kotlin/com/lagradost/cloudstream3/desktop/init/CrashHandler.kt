package com.lagradost.cloudstream3.desktop.init

import com.lagradost.common.platform.PlatformPaths
import java.awt.Color
import java.awt.Desktop
import java.awt.Dimension
import java.awt.Font
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.SwingUtilities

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

fun showFatalCrashDialog(thread: Thread, throwable: Throwable) {
    if (!isCrashDialogShowing.compareAndSet(false, true)) {
        System.err.println("Secondary fatal error: ${throwable.javaClass.name}")
        return
    }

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
            border = BorderFactory.createEmptyBorder(10, 10, 10, 10)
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
            font = Font("Consolas", Font.PLAIN, 11)
            background = Color(24, 24, 24)
            foreground = Color(220, 220, 220)
            caretPosition = 0
            border = BorderFactory.createEmptyBorder(6, 6, 6, 6)
        }
        val scrollPane = JScrollPane(textArea).apply {
            preferredSize = Dimension(720, 260)
        }
        panel.add(scrollPane)
        panel.add(Box.createVerticalStrut(6))

        val footerLabel = JLabel(savedReport?.let { "Report saved to: ${it.absolutePath}" } ?: "Could not save report. You can copy it below.")
        panel.add(footerLabel)

        val isDbCrash = subsystem == "Database & KeyValue Storage Engine" || rootCause is java.sql.SQLException
        val options = if (isDbCrash) {
            arrayOf("Repair Database", "Open Crash Report", "Copy Crash Report", "Restart in Safe Mode", "Close & Exit")
        } else {
            arrayOf("Open Crash Report", "Copy Crash Report", "Restart in Safe Mode", "Close & Exit")
        }
        var shouldExit = false
        while (!shouldExit) {
            val choice = JOptionPane.showOptionDialog(
                null,
                panel,
                "CloudStream Crash Reporter & Diagnostics",
                JOptionPane.DEFAULT_OPTION,
                JOptionPane.ERROR_MESSAGE,
                null,
                options,
                options[0],
            )

            val action = if (isDbCrash) {
                when (choice) {
                    0 -> "repair"
                    1 -> "notepad"
                    2 -> "copy"
                    3 -> "safe_mode"
                    else -> "exit"
                }
            } else {
                when (choice) {
                    0 -> "notepad"
                    1 -> "copy"
                    2 -> "safe_mode"
                    else -> "exit"
                }
            }

            when (action) {
                "repair" -> {
                    val ok = try {
                        com.lagradost.common.db.DatabaseFactory.repairDatabase()
                    } catch (e: Throwable) {
                        System.err.println("Database repair failure in crash handler: ${e.message}")
                        false
                    }
                    if (ok) {
                        footerLabel.text = "<html><font size='2' color='#388E3C'><b>✓ Corrupted database quarantined to .bak and rebuilt. Relaunch the app.</b></font></html>"
                    } else {
                        footerLabel.text = "<html><font size='2' color='#D32F2F'><b>Repair failed. Check logs for details.</b></font></html>"
                    }
                    panel.revalidate()
                    panel.repaint()
                }
                "notepad" -> {
                    if (savedReport == null) {
                        footerLabel.text = "No report file was saved. Copy the report to keep it."
                    } else {
                        try {
                            Desktop.getDesktop().open(savedReport)
                        } catch (_: Exception) {
                            footerLabel.text = "Could not open the saved crash report."
                        }
                    }
                }
                "copy" -> {
                    footerLabel.text = try {
                        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(crashReport), null)
                        "Crash report copied to clipboard."
                    } catch (_: Exception) {
                        "Could not copy the crash report."
                    }
                    panel.revalidate()
                    panel.repaint()
                }
                "safe_mode" -> {
                    // Restart in Safe Mode
                    try {
                        File(PlatformPaths.appDataDir, ".safe_mode").createNewFile()
                        footerLabel.text = "<html><font size='2' color='#E65100'><b>Safe Mode armed (.safe_mode created). Relaunch app to enter Safe Mode.</b></font></html>"
                        panel.revalidate()
                        panel.repaint()
                    } catch (e: Throwable) { System.err.println("CrashHandler internal note: ${e.message}") }
                }
                else -> {
                    shouldExit = true
                }
            }
        }
    } catch (t: Throwable) {
        t.printStackTrace()
    }
    kotlin.system.exitProcess(1)
}
