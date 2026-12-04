package com.lagradost.cloudstream3.desktop.init

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import java.io.File

/**
 * Manages detection of abnormal terminations, native crashes, and unhandled exceptions
 * between application sessions with zero false positives on clean exits.
 */
object CrashRecoveryManager {
    private val sessionLockFile: File
        get() = File(PlatformPaths.appDataDir, ".session_active")
    private val acknowledgedCrashFile: File
        get() = File(PlatformPaths.appDataDir, ".last_acknowledged_crash")

    var hasCrashDetected by mutableStateOf(false)
        private set

    internal fun resetForTesting() {
        hasCrashDetected = false
    }

    /**
     * Inspects previous session health during pre-UI startup.
     * Evaluates dirty exits and new fatal crash artifacts without false-positive durations.
     */
    fun checkPreviousSession() {
        try {
            val appDataDir = PlatformPaths.appDataDir
            val marker = sessionLockFile
            val previousStartedAt = marker.lastModified()
            val previousPid = marker.readDiagnosticHead().trim().toLongOrNull()
            val previousProcessIsAlive = previousPid != null && previousPid > 0 &&
                ProcessHandle.of(previousPid).map { it.isAlive }.orElse(false)
            val unexpectedExit = marker.isFile && !previousProcessIsAlive
            val report = CrashReports.latestFile(appDataDir)
            val lastAcknowledged = acknowledgedCrashFile.readDiagnosticHead().trim().toLongOrNull() ?: 0L

            if (unexpectedExit && (!report.isFile || report.lastModified() < previousStartedAt)) {
                try {
                    CrashReports.writeLatest(appDataDir, CrashReports.unexpectedExit(appDataDir, previousPid, previousStartedAt))
                } catch (e: Exception) {
                    AppLogger.w("CrashRecoveryManager: Could not save the previous session report: ${e.javaClass.simpleName}")
                }
            }
            hasCrashDetected = unexpectedExit || report.lastModified() > lastAcknowledged
            marker.writeText(ProcessHandle.current().pid().toString())
        } catch (t: Throwable) {
            AppLogger.d("CrashRecoveryManager: Session check warning: ${t.message}")
        }
    }

    /**
     * Deletes the active session marker on normal, clean application shutdown.
     */
    fun markCleanShutdown() {
        try {
            if (sessionLockFile.exists()) {
                sessionLockFile.delete()
            }
        } catch (e: Throwable) { AppLogger.d("CrashRecoveryManager", "Session marker operation note: ${e.message}") }
    }

    fun dismiss() {
        if (!hasCrashDetected) return
        hasCrashDetected = false
        try {
            val reportTimestamp = CrashReports.latestFile(PlatformPaths.appDataDir).lastModified()
            acknowledgedCrashFile.writeText(reportTimestamp.toString())
        } catch (e: Throwable) { AppLogger.d("CrashRecoveryManager", "Session marker operation note: ${e.message}") }
    }
}
