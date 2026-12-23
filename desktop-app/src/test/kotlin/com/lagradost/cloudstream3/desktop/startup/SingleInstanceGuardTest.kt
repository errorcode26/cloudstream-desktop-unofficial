package com.lagradost.cloudstream3.desktop.startup

import com.lagradost.cloudstream3.desktop.init.SingleInstanceGuard
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SingleInstanceGuardTest {

    @Test
    fun testTryAcquirePreventsDuplicateUntilReleased() {
        val tempDir = Files.createTempDirectory("cs3-single-instance-test-").toFile()
        try {
            val first = assertNotNull(SingleInstanceGuard.tryAcquire(tempDir))
            first.use {
                assertTrue(first.lockFile.isFile)
                assertEquals(ProcessHandle.current().pid(), SingleInstanceGuard.readLockOwnerPid(first.lockFile))
                assertNull(SingleInstanceGuard.tryAcquire(tempDir))
                assertLockedInOtherProcess(tempDir, first.lockFile)
            }
            assertNull(SingleInstanceGuard.readLockOwnerPid(first.lockFile))

            assertNotNull(SingleInstanceGuard.tryAcquire(tempDir)).use { reacquired ->
                assertEquals(ProcessHandle.current().pid(), SingleInstanceGuard.readLockOwnerPid(reacquired.lockFile))
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun assertLockedInOtherProcess(tempDir: File, lockFile: File) {
        val probe = File(tempDir, "LockProbe.java").apply {
            writeText(
                """
                import java.nio.channels.FileChannel;
                import java.nio.file.Path;
                import java.nio.file.StandardOpenOption;

                class LockProbe {
                    public static void main(String[] args) throws Exception {
                        try (var channel = FileChannel.open(Path.of(args[0]), StandardOpenOption.WRITE);
                             var lock = channel.tryLock()) {
                            if (lock != null) System.exit(1);
                        }
                    }
                }
                """.trimIndent(),
            )
        }
        val javaBin = File(System.getProperty("java.home"), "bin")
        val java = File(javaBin, "java.exe").takeIf { it.isFile } ?: File(javaBin, "java")
        val process = ProcessBuilder(java.absolutePath, probe.absolutePath, lockFile.absolutePath)
            .inheritIO()
            .start()
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Lock probe timed out")
            assertEquals(0, process.exitValue(), "Another process acquired the active instance lock")
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }
}
