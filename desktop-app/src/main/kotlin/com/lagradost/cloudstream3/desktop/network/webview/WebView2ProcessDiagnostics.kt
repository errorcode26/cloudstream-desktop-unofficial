package com.lagradost.cloudstream3.desktop.network.webview

import com.lagradost.cloudstream3.desktop.sandbox.windows.ProcessMemorySnapshot
import com.lagradost.cloudstream3.desktop.sandbox.windows.WindowsProcessMemory
import com.sun.jna.Platform
import com.sun.jna.platform.win32.COM.WbemcliUtil.WmiQuery
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WinError
import com.sun.jna.platform.win32.WinNT
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.Locale

enum class WebView2Profile(val label: String) {
    PLAYER("Player controls / trailer"),
    BROWSER("Browser tasks"),
    UNKNOWN("Unknown profile"),
}

data class WebView2ProfileSample(
    val profile: WebView2Profile,
    val processCount: Int,
    val memorySampleCount: Int,
    val memory: ProcessMemorySnapshot?,
    val cpuPercentOfOneCore: Double?,
)

data class WebView2ProcessReport(val profiles: List<WebView2ProfileSample>)

internal data class WebView2ProcessInfo(val pid: Long, val parentPid: Long?, val commandLine: String?)

internal object WebView2ProcessDiagnostics {
    private const val SAMPLE_MILLIS = 250L
    private val dataDirArgument = Regex(
        """(?:^|\s)(?:"--user-data-dir=([^"]+)"|--user-data-dir=(?:"([^"]+)"|(\S+)))""",
        RegexOption.IGNORE_CASE,
    )

    internal fun profilesFor(processes: List<WebView2ProcessInfo>): Map<Long, WebView2Profile> {
        val byPid = processes.associateBy { it.pid }
        return processes.associate { process ->
            val visited = HashSet<Long>()
            var candidate: WebView2ProcessInfo? = process
            var profile = WebView2Profile.UNKNOWN
            while (candidate != null && visited.add(candidate.pid)) {
                val argument = candidate.commandLine?.let(dataDirArgument::find)
                val directory = argument?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
                    ?.replace('\\', '/')?.trimEnd('/')?.lowercase(Locale.ROOT)
                profile = when {
                    directory?.endsWith("/cloudstreamwebview2") == true -> WebView2Profile.PLAYER
                    directory?.endsWith("/cloudstreamdesktop/webview2_runtime") == true -> WebView2Profile.BROWSER
                    else -> WebView2Profile.UNKNOWN
                }
                if (profile != WebView2Profile.UNKNOWN) break
                candidate = candidate.parentPid?.let(byPid::get)
            }
            process.pid to profile
        }
    }

    suspend fun capture(owner: ProcessHandle): WebView2ProcessReport? {
        if (!Platform.isWindows()) return null
        return try {
            captureWindows(owner)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun captureWindows(owner: ProcessHandle): WebView2ProcessReport? {
        val children = owner.descendants().use { stream -> stream.toList() }
        if (children.isEmpty()) return WebView2ProcessReport(emptyList())
        val childByPid = children.associateBy { it.pid() }
        val processes = try {
            queryOwnedWebView2(childByPid.keys)
        } catch (_: Exception) {
            children.mapNotNull { child ->
                val info = child.info()
                val executable = info.command().orElse("").substringAfterLast('\\').substringAfterLast('/')
                if (!executable.equals("msedgewebview2.exe", ignoreCase = true)) return@mapNotNull null
                WebView2ProcessInfo(child.pid(), child.parent().orElse(null)?.pid(), info.commandLine().orElse(null))
            }.takeIf { it.isNotEmpty() } ?: return null
        }
        val profiles = profilesFor(processes)
        if (profiles.isEmpty()) return WebView2ProcessReport(emptyList())

        val sampledPids = profiles.keys.mapNotNull(childByPid::get)
        val startedAt = System.nanoTime()
        val cpuBefore = sampledPids.associate { it.pid() to it.cpuNanos() }
        delay(SAMPLE_MILLIS)
        val elapsed = System.nanoTime() - startedAt
        val cpuAfter = sampledPids.associate { it.pid() to it.cpuNanos() }
        val memory = sampledPids.filter { it.isAlive }.associate { it.pid() to readMemory(it.pid()) }

        return WebView2ProcessReport(
            profiles.entries.filter { memory.containsKey(it.key) }.groupBy({ it.value }, { it.key })
                .map { (profile, pids) ->
                    val processMemory = pids.mapNotNull(memory::get)
                    val cpuDeltas = pids.mapNotNull { pid ->
                        val before = cpuBefore[pid] ?: return@mapNotNull null
                        val after = cpuAfter[pid] ?: return@mapNotNull null
                        (after - before).takeIf { it >= 0 }
                    }
                    WebView2ProfileSample(
                        profile = profile,
                        processCount = pids.size,
                        memorySampleCount = processMemory.size,
                        memory = if (processMemory.isEmpty()) null else ProcessMemorySnapshot(
                            processMemory.sumOf { it.workingSetBytes },
                            processMemory.sumOf { it.privateCommitBytes },
                        ),
                        cpuPercentOfOneCore = if (cpuDeltas.size == pids.size && elapsed > 0) {
                            cpuDeltas.sum() * 100.0 / elapsed
                        } else null,
                    )
                }.sortedBy { it.profile.ordinal },
        )
    }

    private fun ProcessHandle.cpuNanos(): Long? = info().totalCpuDuration().orElse(null)?.toNanos()

    private fun readMemory(pid: Long): ProcessMemorySnapshot? {
        val kernel = Kernel32.INSTANCE
        val handle = kernel.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION, false, pid.toInt()) ?: return null
        return try {
            WindowsProcessMemory.capture(handle)
        } finally {
            kernel.CloseHandle(handle)
        }
    }

    private enum class ProcessColumn { PROCESSID, PARENTPROCESSID, COMMANDLINE }

    private fun queryOwnedWebView2(pids: Set<Long>): List<WebView2ProcessInfo> {
        val ole = Ole32.INSTANCE
        val initialized = ole.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED).toInt()
        check(initialized >= 0 || initialized == WinError.RPC_E_CHANGED_MODE)
        try {
            val processFilter = pids.joinToString(" OR ") { "ProcessId=$it" }
            val table = "Win32_Process WHERE Name='msedgewebview2.exe' AND ($processFilter)"
            val result = WmiQuery(table, ProcessColumn::class.java).execute(1500)
            return (0 until result.resultCount).mapNotNull { row ->
                val pid = (result.getValue(ProcessColumn.PROCESSID, row) as? Number)?.toLong() ?: return@mapNotNull null
                WebView2ProcessInfo(
                    pid,
                    (result.getValue(ProcessColumn.PARENTPROCESSID, row) as? Number)?.toLong(),
                    result.getValue(ProcessColumn.COMMANDLINE, row) as? String,
                )
            }
        } finally {
            if (initialized >= 0) ole.CoUninitialize()
        }
    }
}
