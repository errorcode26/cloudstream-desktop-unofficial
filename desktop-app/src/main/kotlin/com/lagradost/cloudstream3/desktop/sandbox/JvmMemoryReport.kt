package com.lagradost.cloudstream3.desktop.sandbox

import com.lagradost.cloudstream3.desktop.sandbox.protocol.JvmMemorySnapshot
import com.lagradost.cloudstream3.desktop.sandbox.protocol.MemoryPoolSnapshot
import com.lagradost.cloudstream3.desktop.sandbox.windows.ProcessMemorySnapshot
import com.lagradost.cloudstream3.desktop.sandbox.windows.WindowsProcessMemory
import com.sun.jna.Platform
import com.sun.jna.platform.win32.Kernel32
import java.time.Instant
import java.util.Locale

data class WorkerMemorySample(val pid: Int, val process: ProcessMemorySnapshot?, val jvm: JvmMemorySnapshot?)

data class JvmMemoryReport(
    val capturedAt: Instant,
    val desktopPid: Long,
    val desktopProcess: ProcessMemorySnapshot?,
    val desktopJvm: JvmMemorySnapshot,
    val worker: WorkerMemorySample?,
) {
    fun format(): String = buildString {
        appendLine(capturedAt.toString())
        appendLine("Desktop (PID $desktopPid)")
        appendSample(desktopProcess, desktopJvm)
        val sandbox = worker
        if (sandbox == null) {
            appendLine("Plugin worker unavailable")
        } else {
            appendLine("Plugin worker (PID ${sandbox.pid})")
            appendSample(sandbox.process, sandbox.jvm)
        }
    }.trimEnd()

    companion object {
        suspend fun capture(): JvmMemoryReport {
            val desktop = ProcessHandle.current()
            return JvmMemoryReport(
                capturedAt = Instant.now(),
                desktopPid = desktop.pid(),
                desktopProcess = if (Platform.isWindows()) {
                    WindowsProcessMemory.capture(Kernel32.INSTANCE.GetCurrentProcess())
                } else null,
                desktopJvm = JvmMemorySnapshot.capture(),
                worker = SandboxedPluginManager.captureWorkerMemory(),
            )
        }
    }
}

private fun StringBuilder.appendSample(process: ProcessMemorySnapshot?, jvm: JvmMemorySnapshot?) {
    if (process != null) {
        appendLine("  Working set ${process.workingSetBytes.mib()} · Private commit ${process.privateCommitBytes.mib()}")
    } else {
        appendLine("  Windows process counters unavailable")
    }
    if (jvm == null) {
        appendLine("  JVM counters unavailable")
        return
    }
    appendLine("  Heap ${jvm.heap.format()} · Max ${jvm.heap.maxBytes.mib()}")
    jvm.metaspace?.let { appendLine("  Metaspace ${it.format()}") }
    jvm.classSpace?.let { appendLine("  Compressed class space ${it.format()}") }
    jvm.directBufferBytes?.let { appendLine("  Direct buffers ${it.mib()}") }
    jvm.pluginCount?.let { appendLine("  Loaded plugins $it") }
    appendLine("  Loaded classes ${jvm.loadedClasses} · Live threads ${jvm.liveThreads} · Uptime ${jvm.uptimeMillis / 1000}s")
    for (gc in jvm.garbageCollectors) {
        val count = if (gc.count >= 0) "${gc.count} collections" else "count unavailable"
        val total = if (gc.totalMillis >= 0) "${gc.totalMillis} ms total" else "total time unavailable"
        val last = gc.lastEventMillis?.let { " · Last event $it ms" }.orEmpty()
        appendLine("  ${gc.name} · $count · $total$last")
    }
}

private fun MemoryPoolSnapshot.format() = "${usedBytes.mib()} used / ${committedBytes.mib()} committed"

private fun Long.mib() = if (this < 0) "unavailable" else String.format(Locale.ROOT, "%.1f MiB", this / 1048576.0)
