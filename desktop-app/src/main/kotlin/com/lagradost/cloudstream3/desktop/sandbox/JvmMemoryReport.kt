package com.lagradost.cloudstream3.desktop.sandbox

import com.lagradost.cloudstream3.desktop.network.webview.WebView2ProcessDiagnostics
import com.lagradost.cloudstream3.desktop.network.webview.WebView2ProcessReport
import com.lagradost.cloudstream3.desktop.player.webview.PlayerWebViewTiming
import com.lagradost.cloudstream3.desktop.player.webview.PlayerWebViewTimings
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
    val webView2: WebView2ProcessReport? = null,
    val playerWebViewTiming: PlayerWebViewTiming? = null,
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
        appendLine("WebView2")
        appendWebView2()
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
                webView2 = WebView2ProcessDiagnostics.capture(desktop),
                playerWebViewTiming = PlayerWebViewTimings.capture(),
            )
        }
    }

    private fun StringBuilder.appendWebView2() {
        val profiles = webView2?.profiles
        when {
            profiles == null -> appendLine("  Process counters unavailable")
            profiles.isEmpty() -> appendLine("  No CloudStream WebView2 child processes")
            else -> for (sample in profiles) {
                val memory = sample.memory
                val memoryText = if (memory == null) "Memory unavailable" else {
                    "Working set sum ${memory.workingSetBytes.mib()} · Private commit ${memory.privateCommitBytes.mib()}"
                }
                val partial = if (sample.memorySampleCount in 1 until sample.processCount) {
                    " (${sample.memorySampleCount}/${sample.processCount} measured)"
                } else ""
                val cpu = sample.cpuPercentOfOneCore?.let { String.format(Locale.ROOT, "%.1f%% of one core", it) }
                    ?: "unavailable"
                appendLine("  ${sample.profile.label} · ${sample.processCount} processes · $memoryText$partial · CPU $cpu")
            }
        }
        playerWebViewTiming?.let { timing ->
            val ready = timing.readyAfterMillis?.let { "$it ms" } ?: "signal not received"
            val close = when {
                timing.closeCallMillis != null -> "${timing.closeCallMillis} ms"
                timing.closeInProgressMillis != null -> "in progress for ${timing.closeInProgressMillis} ms"
                else -> "pending"
            }
            appendLine("  Latest player · Time to UI ready $ready · Native close call $close")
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
