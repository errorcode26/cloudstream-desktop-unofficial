package com.lagradost.cloudstream3.desktop.init

import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

class CrashRecoveryManagerTest {

    @TempDir
    lateinit var tempDir: Path

    private var prevDataDir: String? = null

    @BeforeEach
    fun setup() {
        DesktopDataStore.resetForTesting()
        prevDataDir = System.getProperty("cloudstream.data.dir")
        System.setProperty("cloudstream.data.dir", tempDir.toFile().absolutePath)
        CrashRecoveryManager.resetForTesting()
    }

    @AfterEach
    fun teardown() {
        CrashRecoveryManager.resetForTesting()
        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
    }

    @Test
    fun `fresh session creates session lock and clean shutdown removes it`() {
        val lockFile = File(PlatformPaths.appDataDir, ".session_active")
        assertFalse(lockFile.exists())

        CrashRecoveryManager.checkPreviousSession()
        assertFalse(CrashRecoveryManager.hasCrashDetected)
        assertTrue(lockFile.exists())
        assertEqualsCurrentPid(lockFile)

        CrashRecoveryManager.markCleanShutdown()
        assertFalse(lockFile.exists())
    }

    @Test
    fun `dead PID with fatal crash log triggers crash recovery once until dismissed`() {
        val lockFile = File(PlatformPaths.appDataDir, ".session_active")
        val crashLog = File(PlatformPaths.appDataDir, "crash.log")
        lockFile.writeText("99999999")
        crashLog.writeText("FATAL: Unhandled exception\n")

        CrashRecoveryManager.checkPreviousSession()
        assertTrue(CrashRecoveryManager.hasCrashDetected)

        CrashRecoveryManager.dismiss()
        assertFalse(CrashRecoveryManager.hasCrashDetected)
        assertTrue(File(PlatformPaths.appDataDir, ".last_acknowledged_crash").exists())

        // Clean shutdown removes lock file; stale crash.log alone does not re-trigger
        CrashRecoveryManager.markCleanShutdown()
        CrashRecoveryManager.checkPreviousSession()
        assertFalse(CrashRecoveryManager.hasCrashDetected)
    }

    @Test
    fun `live PID lock file is treated as concurrent session without false crash`() {
        val lockFile = File(PlatformPaths.appDataDir, ".session_active")
        val crashLog = File(PlatformPaths.appDataDir, "crash.log")
        lockFile.writeText(ProcessHandle.current().pid().toString())
        crashLog.writeText("FATAL: Old exception\n")

        CrashRecoveryManager.checkPreviousSession()
        assertFalse(CrashRecoveryManager.hasCrashDetected)
    }

    @Test
    fun `fatal report survives removal of the active marker and stays on disk after dismissal`() {
        val dataDir = tempDir.toFile()
        val failure = IllegalStateException("Synthetic failure token=fixture-secret")
        val report = CrashReports.fatal(dataDir, Thread.currentThread(), failure, failure, "Fixture.kt:42")
        val saved = CrashReports.writeLatest(dataDir, report)
        assertTrue(saved.readText().contains("Fixture.kt:42"))
        assertTrue(saved.readText().contains("IllegalStateException"))
        assertFalse(saved.readText().contains("fixture-secret"))
        assertFalse(File(dataDir, ".session_active").exists())

        CrashRecoveryManager.checkPreviousSession()
        assertTrue(CrashRecoveryManager.hasCrashDetected)
        assertTrue(saved.readText() == report)
        CrashRecoveryManager.markCleanShutdown()
        CrashRecoveryManager.checkPreviousSession()
        assertTrue(CrashRecoveryManager.hasCrashDetected)
        CrashRecoveryManager.dismiss()
        CrashRecoveryManager.markCleanShutdown()
        CrashRecoveryManager.checkPreviousSession()
        assertFalse(CrashRecoveryManager.hasCrashDetected)
        assertTrue(saved.readText() == report)
    }

    @Test
    fun `abrupt exit saves the log tail even when there is no exception or native crash file`() {
        val dataDir = tempDir.toFile()
        File(dataDir, ".session_active").writeText("99999999")
        File(PlatformPaths.logsDir, "app.log").writeText("Last activity before exit\n")

        CrashRecoveryManager.checkPreviousSession()
        val report = CrashReports.latestFile(dataDir).readText()

        assertTrue(CrashRecoveryManager.hasCrashDetected)
        assertTrue(report.contains("Process ID: 99999999"))
        assertTrue(report.contains("Last activity before exit"))
        assertTrue(report.contains("exited without recording an exception"))
    }

    @Test
    fun `native recovery uses only the matching PID and excludes JVM command details`() {
        val dataDir = tempDir.toFile()
        val marker = File(dataDir, ".session_active")
        marker.writeText("99999999")
        assertTrue(marker.setLastModified(System.currentTimeMillis() - 10_000L))
        File(dataDir, "hs_err_pid99999999.log").writeText(
            "Matching native crash\n---------------  S U M M A R Y ------------\nCommand Line: private-detail\n",
        )
        File(dataDir, "hs_err_pid827.log").writeText("Unrelated native crash")

        CrashRecoveryManager.checkPreviousSession()
        val report = CrashReports.latestFile(dataDir).readText()

        assertTrue(report.contains("Matching native crash"))
        assertFalse(report.contains("Unrelated native crash"))
        assertFalse(report.contains("private-detail"))
    }

    private fun assertEqualsCurrentPid(lockFile: File) {
        val stored = lockFile.readText().trim().toLongOrNull()
        assertTrue(stored == ProcessHandle.current().pid())
    }
}
