package com.lagradost.cloudstream3.desktop.os.linux.sandbox

import com.lagradost.cloudstream3.desktop.platform.sandbox.ProcessMemorySnapshot
import java.io.File

internal object LinuxProcessMemory {
    fun capture(pid: Long): ProcessMemorySnapshot? {
        if (pid <= 0L) return null
        val statusFile = File("/proc/$pid/status")
        if (!statusFile.isFile) return null
        return runCatching {
            var vmRssKb: Long? = null
            var rssAnonKb: Long? = null
            var vmDataKb: Long? = null

            statusFile.forEachLine { line ->
                when {
                    line.startsWith("VmRSS:") -> vmRssKb = parseProcKb(line)
                    line.startsWith("RssAnon:") -> rssAnonKb = parseProcKb(line)
                    line.startsWith("VmData:") -> vmDataKb = parseProcKb(line)
                }
            }

            val rssBytes = (vmRssKb ?: return null) * 1024L
            val privateBytes = (rssAnonKb ?: vmDataKb ?: vmRssKb ?: 0L) * 1024L
            ProcessMemorySnapshot(
                workingSetBytes = rssBytes,
                privateCommitBytes = privateBytes,
            )
        }.getOrNull()
    }

    /**
     * When outer wrappers (systemd-run, pasta, bwrap) enclose the worker JVM,
     * the inner java descendant holds the actual memory footprint rather than the wrapper PID.
     */
    fun captureTree(rootPid: Long): ProcessMemorySnapshot? {
        if (rootPid <= 0L) return null
        val handle = ProcessHandle.of(rootPid).orElse(null) ?: return capture(rootPid)
        var maxRss = 0L
        var bestSnapshot: ProcessMemorySnapshot? = null

        val candidatePids = mutableListOf(rootPid)
        runCatching {
            handle.descendants().forEach { child ->
                candidatePids += child.pid()
            }
        }

        for (pid in candidatePids) {
            val snap = capture(pid) ?: continue
            if (snap.workingSetBytes >= maxRss) {
                maxRss = snap.workingSetBytes
                bestSnapshot = snap
            }
        }
        return bestSnapshot
    }

    private fun parseProcKb(line: String): Long? {
        val number = line.substringAfter(':').trim().substringBefore(' ').trim()
        return number.toLongOrNull()
    }
}
