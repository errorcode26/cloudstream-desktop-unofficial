package com.lagradost.cloudstream3.desktop.sandbox.windows

import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Structure
import com.sun.jna.platform.win32.BaseTSD.SIZE_T
import com.sun.jna.platform.win32.WinNT.HANDLE
import com.sun.jna.win32.StdCallLibrary

data class ProcessMemorySnapshot(val workingSetBytes: Long, val privateCommitBytes: Long)

internal object WindowsProcessMemory {
    interface Psapi : StdCallLibrary {
        fun GetProcessMemoryInfo(process: HANDLE, counters: Counters, size: Int): Boolean
    }

    @Structure.FieldOrder(
        "cb", "pageFaultCount", "peakWorkingSet", "workingSet", "peakPagedPool", "pagedPool",
        "peakNonPagedPool", "nonPagedPool", "pagefileUsage", "peakPagefileUsage", "privateUsage",
    )
    class Counters : Structure() {
        @JvmField var cb = 0
        @JvmField var pageFaultCount = 0
        @JvmField var peakWorkingSet = SIZE_T()
        @JvmField var workingSet = SIZE_T()
        @JvmField var peakPagedPool = SIZE_T()
        @JvmField var pagedPool = SIZE_T()
        @JvmField var peakNonPagedPool = SIZE_T()
        @JvmField var nonPagedPool = SIZE_T()
        @JvmField var pagefileUsage = SIZE_T()
        @JvmField var peakPagefileUsage = SIZE_T()
        @JvmField var privateUsage = SIZE_T()
    }

    private val psapi by lazy { Native.load("psapi", Psapi::class.java) }

    fun capture(process: HANDLE): ProcessMemorySnapshot? {
        if (!Platform.isWindows()) return null
        val counters = Counters()
        counters.cb = counters.size()
        if (!psapi.GetProcessMemoryInfo(process, counters, counters.cb)) return null
        return ProcessMemorySnapshot(counters.workingSet.toLong(), counters.privateUsage.toLong())
    }
}
