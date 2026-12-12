package com.lagradost.cloudstream3.desktop.os.linux.sandbox

import com.lagradost.cloudstream3.desktop.platform.sandbox.ProcessMemorySnapshot
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedProcessHandle
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerBackend
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerLaunchSpec

internal object LinuxSandboxBackend : SandboxedWorkerBackend {
    override val isSupported: Boolean = false

    override fun launch(spec: SandboxedWorkerLaunchSpec): SandboxedProcessHandle {
        throw UnsupportedOperationException("Linux worker sandboxing is not implemented yet.")
    }

    override fun captureCurrentProcessMemory(): ProcessMemorySnapshot? = null
}
