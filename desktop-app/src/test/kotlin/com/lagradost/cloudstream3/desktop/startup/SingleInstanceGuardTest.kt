package com.lagradost.cloudstream3.desktop.startup

import com.lagradost.cloudstream3.desktop.init.SingleInstanceGuard
import java.nio.file.Files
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
            val first = SingleInstanceGuard.tryAcquire(tempDir)
            assertNotNull(first)
            assertTrue(first.lockFile.isFile)
            assertEquals(ProcessHandle.current().pid(), SingleInstanceGuard.readLockOwnerPid(first.lockFile))

            val duplicate = SingleInstanceGuard.tryAcquire(tempDir)
            assertNull(duplicate)

            first.close()

            val reacquired = SingleInstanceGuard.tryAcquire(tempDir)
            assertNotNull(reacquired)
            reacquired.close()
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
