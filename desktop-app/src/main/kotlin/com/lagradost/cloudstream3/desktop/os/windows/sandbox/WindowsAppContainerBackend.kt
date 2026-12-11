package com.lagradost.cloudstream3.desktop.os.windows.sandbox

import com.lagradost.cloudstream3.desktop.platform.sandbox.ProcessMemorySnapshot
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxDirectoryGrant
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedProcessHandle
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerBackend
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerLaunchSpec
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import com.sun.jna.Platform
import com.sun.jna.platform.win32.Kernel32
import org.slf4j.LoggerFactory
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

internal object WindowsAppContainerBackend : SandboxedWorkerBackend {
    private val logger = LoggerFactory.getLogger(WindowsAppContainerBackend::class.java)
    private val grantedContainers = ConcurrentHashMap.newKeySet<String>()

    override val isSupported: Boolean = Platform.isWindows()

    override fun captureCurrentProcessMemory(): ProcessMemorySnapshot? {
        if (!Platform.isWindows()) return null
        return WindowsProcessMemory.capture(Kernel32.INSTANCE.GetCurrentProcess())
    }

    override fun launch(spec: SandboxedWorkerLaunchSpec): SandboxedProcessHandle {
        val sid = WindowsAppContainerApi.getOrCreateAppContainer(
            containerName = spec.containerName,
            displayName = spec.displayName,
            description = spec.description,
            capabilities = listOf(WindowsAppContainerApi.CAPABILITY_INTERNET_CLIENT),
        ) ?: throw IOException("Failed to obtain AppContainer SID for '${spec.containerName}'")

        applyAcls(spec, sid)

        val javaExeFile = resolveWorkerJavaExecutable(spec.anchorClass)
        grantExecutableAccess(javaExeFile, sid)

        val job = WindowsJobObject(
            jobName = "CS3_${spec.containerName}_${System.currentTimeMillis()}",
            memoryLimitBytes = spec.memoryLimitBytes,
        )

        val commandLine = buildString {
            append('"').append(javaExeFile.absolutePath).append('"')
            for (arg in spec.jvmArgs) {
                append(' ').append(arg)
            }
            append(" -cp \"").append(spec.classpath).append("\" ")
            append(spec.mainClass)
        }

        val process = try {
            WindowsAppContainerLauncher.launch(
                commandLine = commandLine,
                containerName = spec.containerName,
                workingDir = spec.workingDir,
                capabilities = listOf(WindowsAppContainerApi.CAPABILITY_INTERNET_CLIENT),
                jobObject = job,
                sandboxHomeDir = spec.sandboxHomeDir,
                tempDir = spec.readWriteTempDir,
            )
        } catch (t: Throwable) {
            runCatching { job.close() }
            throw t
        }

        return WindowsSandboxedProcessHandle(process, job)
    }

    private fun applyAcls(spec: SandboxedWorkerLaunchSpec, sid: String) {
        val cacheKey = "${spec.containerName}:$sid"
        val isFirstGrant = grantedContainers.add(cacheKey)
        val coveredRoots = mutableSetOf<File>()

        if (isFirstGrant) {
            for (grant in spec.grants) {
                if (!grant.directory.exists()) grant.directory.mkdirs()
                runCatching {
                    WindowsSandboxAcl.grantFolderAccess(
                        folder = grant.directory,
                        sidString = sid,
                        readOnly = grant.readOnly,
                        allowExecute = grant.allowExecute,
                    )
                }.onFailure { t ->
                    logger.warn("Failed granting ACL to ${grant.directory.absolutePath}: ${t.message}")
                }
                if (grant.readOnly && grant.allowExecute) {
                    coveredRoots.add(grant.directory)
                }
            }

            if (spec.grantClasspathParents) {
                grantClasspathParentAcls(spec.classpath, sid, coveredRoots)
            }
        }

        // Dynamic temp/profile dirs must retain traverse + write rights across restarts.
        spec.readWriteTempDir?.let { tempDir ->
            if (!tempDir.exists()) tempDir.mkdirs()
            WindowsSandboxAcl.grantFolderAccess(tempDir, sid, readOnly = false, allowExecute = true)
        }
        spec.sandboxHomeDir?.let { homeDir ->
            if (homeDir.exists()) {
                for (grant in spec.grants) {
                    if (!grant.readOnly && grant.allowExecute && grant.directory != spec.readWriteTempDir) {
                        WindowsSandboxAcl.grantFolderAccess(
                            grant.directory,
                            sid,
                            readOnly = false,
                            allowExecute = true,
                        )
                    }
                }
            }
        }
    }

    private fun grantClasspathParentAcls(
        classpath: String,
        sid: String,
        coveredRoots: MutableSet<File>,
    ) {
        val gradleCache = File(System.getProperty("user.home"), ".gradle/caches")
        if (gradleCache.exists()) {
            val aclMarker = File(PlatformPaths.sandboxDir, ".gradle_acl_${sid.hashCode()}")
            if (!aclMarker.exists()) {
                coveredRoots.add(gradleCache)
                runCatching {
                    WindowsSandboxAcl.grantFolderAccess(gradleCache, sid, readOnly = true, allowExecute = true)
                    aclMarker.createNewFile()
                }
            }
        }

        val javaHome = File(System.getProperty("java.home"))
        if (javaHome.exists()) {
            coveredRoots.add(javaHome)
            runCatching {
                WindowsSandboxAcl.grantFolderAccess(javaHome, sid, readOnly = true, allowExecute = true)
            }.onFailure { t ->
                logger.warn("Failed granting ACL to ${javaHome.absolutePath}: ${t.message}")
            }
        }

        val entries = classpath.split(File.pathSeparator).filter { it.isNotBlank() }
        val extraRoots = mutableSetOf<String>()
        for (entry in entries) {
            val file = File(entry)
            val absPath = file.absolutePath
            val alreadyCovered = coveredRoots.any { root ->
                absPath.startsWith(root.absolutePath, ignoreCase = true)
            }
            if (!alreadyCovered) {
                val parent = (if (file.isDirectory) file else file.parentFile)?.absolutePath ?: continue
                if (extraRoots.add(parent)) {
                    runCatching {
                        WindowsSandboxAcl.grantFolderAccess(File(parent), sid, readOnly = true, allowExecute = true)
                    }.onFailure { t ->
                        logger.debug("Failed granting external classpath ACL to $parent: ${t.message}")
                    }
                }
            }
        }
    }

    private fun resolveWorkerJavaExecutable(anchorClass: Class<*>?): File {
        val javaHome = File(System.getProperty("java.home"))
        val candidates = mutableListOf(
            File(javaHome, "bin/CloudStream-Worker.exe"),
            File(javaHome, "CloudStream-Worker.exe"),
            File(javaHome, "bin/javaw.exe"),
            File(javaHome, "javaw.exe"),
            File(javaHome, "bin/java.exe"),
            File(javaHome, "java.exe"),
        )
        javaHome.parentFile?.let { appRoot ->
            candidates.add(File(appRoot, "runtime/bin/CloudStream-Worker.exe"))
            candidates.add(File(appRoot, "runtime/bin/javaw.exe"))
            candidates.add(File(appRoot, "runtime/bin/java.exe"))
            candidates.add(File(appRoot, "bin/CloudStream-Worker.exe"))
        }
        anchorClass?.let { anchor ->
            runCatching {
                val codeSource = anchor.protectionDomain?.codeSource?.location ?: return@runCatching
                val loc = File(codeSource.toURI())
                val appBase = if (loc.isDirectory) loc else loc.parentFile
                appBase?.parentFile?.let { installRoot ->
                    candidates.add(File(installRoot, "runtime/bin/CloudStream-Worker.exe"))
                    candidates.add(File(installRoot, "runtime/bin/javaw.exe"))
                    candidates.add(File(installRoot, "runtime/bin/java.exe"))
                }
            }.onFailure { e ->
                logger.debug("CodeSource worker candidate lookup note: ${e.message}")
            }
        }
        System.getenv("JAVA_HOME")?.let { envHome ->
            candidates.add(File(envHome, "bin/CloudStream-Worker.exe"))
            candidates.add(File(envHome, "bin/javaw.exe"))
            candidates.add(File(envHome, "bin/java.exe"))
        }

        val resolved = candidates.firstOrNull { it.isFile && it.exists() }
        if (resolved == null) {
            val checkedPaths = candidates.joinToString("; ") { it.absolutePath }
            val runtimeContents = runCatching {
                File(javaHome, "bin").listFiles()?.joinToString { it.name } ?: "none"
            }.getOrDefault("unreadable")
            logger.error("Sandbox worker executable not found. Checked: [$checkedPaths]. runtime/bin contents: [$runtimeContents]")
            throw FileNotFoundException(
                "Sandbox worker executable not found at ${File(javaHome, "bin/CloudStream-Worker.exe").absolutePath}. " +
                    "Checked ${candidates.size} candidate locations.",
            )
        }
        return resolved
    }

    private fun grantExecutableAccess(javaExeFile: File, sid: String) {
        val exeDir = javaExeFile.parentFile ?: return
        if (!exeDir.exists()) return
        runCatching {
            val exeRoot = exeDir.parentFile
            if (exeRoot != null && exeRoot.exists()) {
                WindowsSandboxAcl.grantJvmRuntimeAccess(exeRoot, sid)
            } else {
                WindowsSandboxAcl.grantFolderAccess(exeDir, sid, readOnly = true, allowExecute = true)
            }
        }.onFailure { t ->
            logger.debug("Granting ACL for worker binary dir ${exeDir.absolutePath}: ${t.message}")
        }
    }

    private class WindowsSandboxedProcessHandle(
        private val process: WindowsAppContainerLauncher.SandboxedProcess,
        private val job: WindowsJobObject,
    ) : SandboxedProcessHandle {
        override val pid: Int get() = process.pid
        override val stdin: OutputStream get() = process.stdin
        override val stdout: InputStream get() = process.stdout
        override val stderr: InputStream get() = process.stderr
        override fun isAlive(): Boolean = process.isAlive()
        override fun waitFor(): Boolean = process.waitFor()
        override fun exitValue(): Int = process.exitValue()
        override fun memorySnapshot(): ProcessMemorySnapshot? = process.memorySnapshot()

        override fun destroy() {
            try {
                process.destroy()
            } finally {
                runCatching { job.close() }
            }
        }

        override fun close() {
            try {
                process.close()
            } finally {
                runCatching { job.close() }
            }
        }
    }
}
