package com.lagradost.cloudstream3.desktop.platform.sandbox

import com.lagradost.cloudstream3.desktop.platform.PlatformBackendRegistry
import com.lagradost.common.platform.PlatformPaths
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream

data class ProcessMemorySnapshot(
    val workingSetBytes: Long,
    val privateCommitBytes: Long,
)

data class SandboxDirectoryGrant(
    val directory: File,
    val readOnly: Boolean,
    val allowExecute: Boolean,
)

data class SandboxedWorkerLaunchSpec(
    val containerName: String,
    val displayName: String,
    val description: String,
    val memoryLimitBytes: Long,
    val workingDir: File,
    val jvmArgs: List<String>,
    val classpath: String,
    val mainClass: String,
    val readWriteTempDir: File? = null,
    val sandboxHomeDir: File? = null,
    val grants: List<SandboxDirectoryGrant> = emptyList(),
    val grantClasspathParents: Boolean = false,
    val anchorClass: Class<*>? = null,
    val logLabel: String = "Sandbox:Process",
)

interface SandboxedProcessHandle : Closeable {
    val pid: Int
    val stdin: OutputStream
    val stdout: InputStream
    val stderr: InputStream
    fun isAlive(): Boolean
    fun waitFor(): Boolean
    fun exitValue(): Int
    fun memorySnapshot(): ProcessMemorySnapshot?
    fun destroy()
}

interface SandboxedWorkerBackend {
    val isSupported: Boolean
    fun launch(spec: SandboxedWorkerLaunchSpec): SandboxedProcessHandle
    fun captureCurrentProcessMemory(): ProcessMemorySnapshot?
}

internal object UnsupportedSandboxBackend : SandboxedWorkerBackend {
    override val isSupported: Boolean = false

    override fun launch(spec: SandboxedWorkerLaunchSpec): SandboxedProcessHandle {
        throw UnsupportedOperationException(
            "OS-level worker sandboxing is not implemented for ${PlatformPaths.currentOS}",
        )
    }

    override fun captureCurrentProcessMemory(): ProcessMemorySnapshot? = null
}

object DesktopSandboxBackends {
    @Volatile
    var default: SandboxedWorkerBackend =
        PlatformBackendRegistry.activeProvider?.createSandboxBackend() ?: UnsupportedSandboxBackend
}
