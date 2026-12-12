package com.lagradost.cloudstream3.desktop.sandbox.host

import com.lagradost.cloudstream3.desktop.os.linux.sandbox.LinuxSandboxBackend
import com.lagradost.cloudstream3.desktop.platform.sandbox.DesktopSandboxBackends
import com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import java.io.File
import java.nio.file.Files

@EnabledOnOs(OS.LINUX)
class LinuxSandboxIntegrationTest {

    @Test
    fun `linux sandbox enforces landlock, seccomp, private network block, and memory telemetry`() = runBlocking {
        val prevDataDir = System.getProperty("cloudstream.data.dir")
        val tempRoot = Files.createTempDirectory("cs3_linux_sandbox_test_").toFile()
        System.setProperty("cloudstream.data.dir", tempRoot.absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
        try {
            assertTrue(LinuxSandboxBackend.isSupported, "LinuxSandboxBackend should find compiled native binaries")
            assertTrue(DesktopSandboxBackends.default.isSupported, "DesktopSandboxBackends.default should be supported on Linux")
            assertTrue(SandboxedPluginManager.isEnabled(), "SandboxedPluginManager should enable Linux sandbox automatically")

            val mem = DesktopSandboxBackends.default.captureCurrentProcessMemory()
            assertTrue((mem?.workingSetBytes ?: 0L) > 0L, "Expected positive RSS memory snapshot from /proc/self/status")

            // DesktopDataStore.init() creates cloudstream.db outside sandbox grants so Probe 5 tests kernel EACCES directly.
            assertTrue(File(PlatformPaths.dataDir, "cloudstream.db").isFile, "Expected cloudstream.db to exist")

            val host = SandboxedPluginHost()
            try {
                val report = host.runSecurityAudit()
                assertTrue(report.subprocessBlocked, "Subprocess must be blocked: ${report.details}")
                assertTrue(report.winTempWriteBlocked, "Host /tmp write must be blocked: ${report.details}")
                assertTrue(report.startupWriteBlocked, "Autostart write must be blocked: ${report.details}")
                assertTrue(report.extensionTamperBlocked, "Extension dir write must be blocked: ${report.details}")
                assertTrue(report.sensitiveReadBlocked, "Host cloudstream.db read must be blocked: ${report.details}")
                assertTrue(report.lanAccessBlocked, "Loopback connect must be blocked: ${report.details}")
                assertTrue(report.sandboxTmpAllowed, "Sandbox tmp read/write must succeed: ${report.details}")
                assertTrue(report.isFullySecure, "Full security audit must pass on Linux: ${report.details}")

                assertEquals(
                    true,
                    report.details["subprocess"]?.let { it.contains("error=1", ignoreCase = true) || it.contains("Operation not permitted", ignoreCase = true) },
                    "Expected seccomp EPERM on subprocess spawn: ${report.details}",
                )
                assertEquals(
                    true,
                    report.details["winTempWrite"]?.contains("Permission denied", ignoreCase = true),
                    "Expected Landlock Permission denied on /tmp write: ${report.details}",
                )
                assertEquals(
                    true,
                    report.details["startupWrite"]?.contains("Permission denied", ignoreCase = true),
                    "Expected Landlock Permission denied on startup probe write: ${report.details}",
                )
                assertEquals(
                    true,
                    report.details["extensionTamper"]?.contains("Permission denied", ignoreCase = true),
                    "Expected Landlock Permission denied on extension dir write: ${report.details}",
                )
                assertEquals(
                    true,
                    report.details["sensitiveRead"]?.contains("Permission denied", ignoreCase = true),
                    "Expected Landlock Permission denied on cloudstream.db read: ${report.details}",
                )
                assertEquals(
                    true,
                    report.details["lanAccess"]?.contains("Permission denied", ignoreCase = true),
                    "Expected sandbox EACCES Permission denied on loopback connect: ${report.details}",
                )

                val workerMem = host.captureWorkerMemory()
                assertTrue((workerMem?.process?.workingSetBytes ?: 0L) > 0L, "Expected positive worker RSS from /proc/<pid>/status")
            } finally {
                host.close()
            }
        } finally {
            DesktopDataStore.resetForTesting()
            if (prevDataDir != null) {
                System.setProperty("cloudstream.data.dir", prevDataDir)
            } else {
                System.clearProperty("cloudstream.data.dir")
            }
            tempRoot.deleteRecursively()
        }
    }
}
