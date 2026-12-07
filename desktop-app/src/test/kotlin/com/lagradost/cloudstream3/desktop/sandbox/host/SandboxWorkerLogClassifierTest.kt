package com.lagradost.cloudstream3.desktop.sandbox.host

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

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
}
