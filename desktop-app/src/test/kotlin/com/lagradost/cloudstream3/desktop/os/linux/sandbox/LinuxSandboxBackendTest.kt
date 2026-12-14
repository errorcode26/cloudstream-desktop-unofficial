package com.lagradost.cloudstream3.desktop.os.linux.sandbox

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LinuxSandboxBackendTest {

    @Test
    fun `sanitizeWorkerLdLibraryPath keeps trusted runtime paths and rejects unsafe entries`() {
        val preloadDir = File("/opt/cloudstream/lib/app/resources/jni")
        val preloadUnixPath = preloadDir.invariantSeparatorsPath
        val raw = listOf(
            "",
            ".",
            "relative/dir",
            "/",
            "/tmp/evil",
            "/home/user/.local/lib",
            "/app/lib/../escape",
            "/app/lib",
            "/usr/lib/x86_64-linux-gnu",
            "/lib64",
            preloadUnixPath,
            "/app/lib",
        ).joinToString(":")

        val sanitized = LinuxSandboxBackend.sanitizeWorkerLdLibraryPath(
            rawLdLibraryPath = raw,
            extraSafeDirs = listOf(preloadDir),
            requireExisting = false,
        )

        assertEquals(
            listOf("/app/lib", "/usr/lib/x86_64-linux-gnu", "/lib64", preloadUnixPath).joinToString(":"),
            sanitized,
        )
    }

    @Test
    fun `sanitizeWorkerLdLibraryPath returns null when all entries are rejected`() {
        assertNull(LinuxSandboxBackend.sanitizeWorkerLdLibraryPath(null, requireExisting = false))
        assertNull(LinuxSandboxBackend.sanitizeWorkerLdLibraryPath(".:/tmp:/home/u/lib", requireExisting = false))
    }
}
