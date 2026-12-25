package com.lagradost.cloudstream3.desktop.sandbox.host

import okio.Buffer
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SandboxWorkerLogClassifierTest {

    @Test
    fun `classifies Java exception headers as errors while preserving INFO lines`() {
        assertEquals(SandboxStderrLevel.ERROR, classifyWorkerStderrLine("java.io.IOException: Access is denied"))
        assertEquals(SandboxStderrLevel.ERROR, classifyWorkerStderrLine("java.lang.NullPointerException"))
        assertEquals(SandboxStderrLevel.ERROR, classifyWorkerStderrLine("Caused by: java.lang.IllegalStateException: broken"))
        assertEquals(SandboxStderrLevel.ERROR, classifyWorkerStderrLine("Suppressed: java.io.IOException: nested"))
        assertEquals(SandboxStderrLevel.ERROR, classifyWorkerStderrLine("at java.base/java.io.WinNTFileSystem.getNameMax0(Native Method)"))
        assertEquals(SandboxStderrLevel.INFO, classifyWorkerStderrLine("21:00:00.000 [main] INFO  com.example.Worker - started"))
        assertEquals(SandboxStderrLevel.WARN, classifyWorkerStderrLine("21:00:00.000 [main] WARN  com.example.Worker - retrying"))
    }

    @Test
    fun `oversized diagnostic line is truncated and the following lines survive`() {
        val source = Buffer().writeUtf8("a".repeat(10) + "\n" + "b".repeat(100) + "\n" + "tail\n")
        assertEquals("a".repeat(10), source.readDiagnosticLine(64))
        val truncated = source.readDiagnosticLine(64)
        assertTrue(truncated != null && truncated.endsWith(" …[truncated]"))
        assertEquals(64, truncated.length - " …[truncated]".length)
        assertEquals("tail", source.readDiagnosticLine(64))
        assertNull(source.readDiagnosticLine(64))
    }

    @Test
    fun `a long line without a newline is cut at the limit`() {
        val source = Buffer().writeUtf8("c".repeat(200))
        val line = source.readDiagnosticLine(64)
        assertTrue(line != null && line.endsWith(" …[truncated]"))
        assertEquals(64, line.length - " …[truncated]".length)
        assertNull(source.readDiagnosticLine(64))
    }

    @Test
    fun `joinable stack trace lines are detected`() {
        assertTrue(isStackTraceContinuationLine("at java.base/java.io.WinNTFileSystem.getNameMax0(Native Method)"))
        assertTrue(isStackTraceContinuationLine("Caused by: java.lang.IllegalStateException: broken"))
        assertTrue(isStackTraceContinuationLine("... 12 more"))
        assertFalse(isStackTraceContinuationLine("java.io.IOException: Access is denied"))
    }

    @Test
    fun `detects native HotSpot fatal crash stdout lines`() {
        assertTrue(isWorkerCrashBannerLine("# A fatal error has been detected by the Java Runtime Environment:"))
        assertTrue(isWorkerCrashBannerLine("#  EXCEPTION_INVALID_HANDLE (0xc0000008) at pc=0x00007ffb1a15a50a"))
        assertTrue(isWorkerCrashBannerLine("# C:\\path\\hs_err_pid1234.log"))
        assertTrue(isWorkerCrashBannerLine("Terminating due to java.lang.OutOfMemoryError: Java heap space"))
        assertFalse(isWorkerCrashBannerLine("non-json noise"))
    }
}
