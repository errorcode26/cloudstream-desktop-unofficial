package com.lagradost.cloudstream3.desktop.os.linux.sandbox

import com.lagradost.cloudstream3.desktop.platform.sandbox.ProcessMemorySnapshot
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxDirectoryGrant
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedProcessHandle
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerBackend
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerLaunchSpec
import com.lagradost.common.platform.PlatformPaths
import org.slf4j.LoggerFactory
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

internal object LinuxSandboxBackend : SandboxedWorkerBackend {
    private val logger = LoggerFactory.getLogger(LinuxSandboxBackend::class.java)
    private val rssWatchdogScheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "cs3-linux-rss-watchdog").apply { isDaemon = true }
    }

    private data class NativeBinaries(
        val launcher: File,
        val preload: File,
    )

    private fun probeCommand(vararg command: String): Boolean = runCatching {
        val proc = ProcessBuilder(*command).redirectErrorStream(true).start()
        val finished = proc.waitFor(3, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            false
        } else {
            proc.exitValue() == 0
        }
    }.getOrDefault(false)

    private val bwrapUserNsSupported: Boolean by lazy {
        val bwrap = File("/usr/bin/bwrap").takeIf { it.isFile && it.canExecute() } ?: return@lazy false
        probeCommand(
            bwrap.absolutePath,
            "--bind", "/", "/",
            "--dev", "/dev",
            "--proc", "/proc",
            "--cap-drop", "ALL",
            "--new-session",
            "--unshare-pid",
            "--unshare-ipc",
            "--unshare-uts",
            "--die-with-parent",
            "/bin/true",
        )
    }

    private val pastaNetNsSupported: Boolean by lazy {
        if (!bwrapUserNsSupported) return@lazy false
        val pasta = listOf("/usr/bin/pasta", "/bin/pasta").map(::File)
            .firstOrNull { it.isFile && it.canExecute() } ?: return@lazy false
        probeCommand(
            pasta.absolutePath,
            "--config-net",
            "--no-map-gw",
            "--quiet",
            "--",
            "/bin/true",
        )
    }

    private val systemdScopeSupported: Boolean by lazy {
        val systemdRun = listOf("/usr/bin/systemd-run", "/bin/systemd-run").map(::File)
            .firstOrNull { it.isFile && it.canExecute() } ?: return@lazy false
        probeCommand(
            systemdRun.absolutePath,
            "--user",
            "--scope",
            "--quiet",
            "--",
            "/bin/true",
        )
    }

    override val isSupported: Boolean
        get() = PlatformPaths.currentOS == PlatformPaths.OS.LINUX && findNativeBinaries() != null

    override fun captureCurrentProcessMemory(): ProcessMemorySnapshot? {
        if (PlatformPaths.currentOS != PlatformPaths.OS.LINUX) return null
        return LinuxProcessMemory.capture(ProcessHandle.current().pid())
    }

    override fun launch(spec: SandboxedWorkerLaunchSpec): SandboxedProcessHandle {
        val binaries = findNativeBinaries()
            ?: throw FileNotFoundException(
                "Linux sandbox binaries (cs3-sandbox-launcher / libcs3_linux_sandbox.so) not found.",
            )

        if (!spec.workingDir.exists()) spec.workingDir.mkdirs()
        spec.readWriteTempDir?.let { if (!it.exists()) it.mkdirs() }
        spec.sandboxHomeDir?.let { if (!it.exists()) it.mkdirs() }

        val javaExe = resolveWorkerJavaExecutable(spec.anchorClass)
        val javaHome = javaExe.parentFile?.parentFile ?: File(System.getProperty("java.home"))

        val command = mutableListOf<String>()
        if (systemdScopeSupported && spec.memoryLimitBytes > 0L) {
            val cpuQuotaPercent = (70 * Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
            command += listOf(
                "systemd-run",
                "--user",
                "--scope",
                "--quiet",
                "-p",
                "MemoryMax=${spec.memoryLimitBytes}",
                "-p",
                "MemorySwapMax=0",
                "-p",
                "CPUQuota=${cpuQuotaPercent}%",
                "--",
            )
        }
        if (pastaNetNsSupported) {
            command += listOf(
                "pasta",
                "--config-net",
                "--no-map-gw",
                "--quiet",
                "--",
            )
        }
        if (bwrapUserNsSupported) {
            command += listOf(
                "/usr/bin/bwrap",
                "--bind", "/", "/",
                "--dev", "/dev",
                "--proc", "/proc",
                "--cap-drop", "ALL",
                "--new-session",
                "--unshare-pid",
                "--unshare-ipc",
                "--unshare-uts",
                "--die-with-parent",
                "--",
            )
        }

        command += binaries.launcher.absolutePath
        command += listOf("--preload", binaries.preload.absolutePath)
        command += listOf("--java-home", javaHome.absolutePath)
        sanitizeWorkerLdLibraryPath(
            System.getenv("LD_LIBRARY_PATH"),
            extraSafeDirs = listOfNotNull(javaHome, binaries.preload.parentFile),
        )?.let { sanitizedLdPath ->
            command += listOf("--ld-library-path", sanitizedLdPath)
        }
        spec.readWriteTempDir?.let { command += listOf("--tmp", it.absolutePath) }
        val homeDir = spec.sandboxHomeDir ?: spec.readWriteTempDir
        homeDir?.let { command += listOf("--home", it.absolutePath) }
        command += "--net-bind-deny"
        command += listOf("--net-guard", "1")

        addSystemRuntimeGrants(command, javaHome)
        binaries.preload.parentFile?.let { jniDir ->
            if (jniDir.exists()) {
                command += listOf("--rx", jniDir.absolutePath)
            }
        }
        addSpecGrants(command, spec)

        command += "--"
        command += javaExe.absolutePath
        command += "-XX:+PerfDisableSharedMem"
        command += "-Dcloudstream.linux.sandbox.preload=${binaries.preload.absolutePath}"
        for (rawArg in spec.jvmArgs) {
            command += stripWrappingKeyQuotes(rawArg)
        }
        command += "-cp"
        command += spec.classpath
        command += spec.mainClass

        val process = try {
            ProcessBuilder(command)
                .directory(spec.workingDir)
                .redirectErrorStream(false)
                .start()
        } catch (t: Throwable) {
            throw IOException("Failed launching Linux sandbox worker: ${t.message}", t)
        }

        logger.info(
            "Launched Linux sandboxed worker (PID: {}, cgroup={}, netns={}, userns={}, landlock=true, seccomp=true)",
            process.pid(),
            systemdScopeSupported,
            pastaNetNsSupported,
            bwrapUserNsSupported,
        )
        return LinuxSandboxedProcessHandle(process, spec.memoryLimitBytes)
    }

    private fun stripWrappingKeyQuotes(arg: String): String {
        val eqIdx = arg.indexOf('=')
        if (eqIdx <= 0) return arg
        val value = arg.substring(eqIdx + 1)
        return if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) {
            arg.substring(0, eqIdx + 1) + value.substring(1, value.length - 1)
        } else {
            arg
        }
    }

    private fun addSystemRuntimeGrants(command: MutableList<String>, javaHome: File) {
        val rxPaths = listOf(
            "/usr",
            "/lib",
            "/lib64",
            "/lib32",
            "/app",
            javaHome.absolutePath,
        )
        val roPaths = listOf(
            "/etc/ssl",
            "/etc/ca-certificates",
            "/etc/pki",
            "/etc/crypto-policies",
            "/etc/java",
            "/etc/ld.so.cache",
            "/etc/resolv.conf",
            "/etc/hosts",
            "/etc/nsswitch.conf",
            "/etc/localtime",
            "/etc/alternatives",
            "/etc/passwd",
            "/run/systemd/resolve",
            "/proc/self",
            "/proc/cpuinfo",
            "/proc/meminfo",
            "/proc/stat",
            "/proc/version",
            "/sys/devices/system/cpu",
            "/sys/fs/cgroup",
            "/sys/kernel/mm/transparent_hugepage",
        )
        val rwPaths = listOf(
            "/dev/null",
            "/dev/zero",
            "/dev/urandom",
            "/dev/random",
        )
        val grantedRo = HashSet<String>()
        fun addRoIfExists(path: String) {
            if (File(path).exists() && grantedRo.add(path)) {
                command += listOf("--ro", path)
            }
        }
        for (path in rxPaths) {
            if (File(path).exists()) {
                command += listOf("--rx", path)
            }
        }
        for (path in roPaths) {
            addRoIfExists(path)
        }
        // Distros such as Fedora/Debian often symlink $JAVA_HOME/conf and lib/security into /etc/.
        for (sub in listOf("conf", "lib/security")) {
            runCatching { File(javaHome, sub).canonicalFile }.getOrNull()?.let { target ->
                addRoIfExists(target.absolutePath)
            }
        }
        for (path in rwPaths) {
            if (File(path).exists()) {
                command += listOf("--rw", path)
            }
        }
    }

    private fun addSpecGrants(command: MutableList<String>, spec: SandboxedWorkerLaunchSpec) {
        val seen = HashSet<String>()
        fun appendGrant(flag: String, dir: File) {
            val abs = dir.absolutePath
            if (seen.add("$flag:$abs")) {
                command += listOf(flag, abs)
            }
        }

        val extensionsPath = runCatching { PlatformPaths.extensionsDir.canonicalPath }.getOrNull()
        for (grant in spec.grants) {
            if (!grant.directory.exists()) grant.directory.mkdirs()
            val isExtensionArchiveDir = extensionsPath != null &&
                runCatching { grant.directory.canonicalPath == extensionsPath }.getOrDefault(false)
            val effectiveGrant = if (isExtensionArchiveDir && grant.readOnly) {
                grant.copy(allowExecute = false)
            } else {
                grant
            }
            appendGrant(grantFlag(effectiveGrant), grant.directory)
        }

        spec.readWriteTempDir?.let { tempDir ->
            appendGrant("--rwx", tempDir)
        }
        spec.sandboxHomeDir?.let { homeDir ->
            if (homeDir != spec.readWriteTempDir) {
                appendGrant("--rw", homeDir)
            }
        }

        if (spec.grantClasspathParents) {
            val gradleCache = File(System.getProperty("user.home"), ".gradle/caches")
            val gradleCachePrefix = gradleCache.absolutePath
            if (gradleCache.isDirectory) {
                appendGrant("--ro", gradleCache)
            }
            val entries = spec.classpath.split(File.pathSeparator).filter { it.isNotBlank() }
            for (entry in entries) {
                val f = File(entry)
                if (!f.exists()) continue
                if (gradleCache.isDirectory && f.absolutePath.startsWith(gradleCachePrefix)) {
                    continue
                }
                val target = if (f.isDirectory) f else f.parentFile ?: f
                appendGrant("--ro", target)
            }
        }
    }

    internal fun sanitizeWorkerLdLibraryPath(
        rawLdLibraryPath: String?,
        extraSafeDirs: List<File> = emptyList(),
        requireExisting: Boolean = true,
    ): String? {
        if (rawLdLibraryPath.isNullOrBlank()) return null
        val allowedRoots = listOf("/app", "/usr", "/lib", "/lib64", "/lib32")
        val extraPrefixes = extraSafeDirs.map { normalizePathForPrefix(it.path) }
        val filtered = rawLdLibraryPath.split(':')
            .asSequence()
            .map { it.trim() }
            .filter { it.startsWith("/") && it != "/" && !it.contains("..") }
            .filter { candidate ->
                val norm = normalizePathForPrefix(candidate)
                val inSafeSystemRoot = allowedRoots.any { root ->
                    norm == root || norm.startsWith("$root/")
                }
                val inExtraSafeDir = extraPrefixes.any { prefix ->
                    norm == prefix || norm.startsWith("$prefix/")
                }
                (inSafeSystemRoot || inExtraSafeDir) && (!requireExisting || File(candidate).isDirectory)
            }
            .distinct()
            .toList()
        return filtered.takeIf { it.isNotEmpty() }?.joinToString(":")
    }

    private fun normalizePathForPrefix(path: String): String {
        val normalized = path.replace('\\', '/').trimEnd('/')
        return normalized.ifEmpty { "/" }
    }

    private fun grantFlag(grant: SandboxDirectoryGrant): String = when {
        grant.readOnly && grant.allowExecute -> "--rx"
        grant.readOnly -> "--ro"
        grant.allowExecute -> "--rwx"
        else -> "--rw"
    }

    private fun findNativeBinaries(): NativeBinaries? {
        val roots = buildList {
            System.getProperty("cloudstream.linux.sandbox.dir")?.takeIf { it.isNotBlank() }?.let {
                add(File(it))
            }
            System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let {
                add(File(it))
            }
            runCatching {
                val codeSource = LinuxSandboxBackend::class.java.protectionDomain?.codeSource?.location
                if (codeSource != null) {
                    val loc = File(codeSource.toURI())
                    val appBase = if (loc.isDirectory) loc else loc.parentFile
                    appBase?.let { dir ->
                        add(File(dir, "resources"))
                        dir.parentFile?.let { root ->
                            add(File(root, "app/resources"))
                            add(File(root, "resources"))
                        }
                    }
                }
            }
            add(File("desktop-app/appResources/linux"))
            add(File("appResources/linux"))
            add(File("../desktop-app/appResources/linux"))
        }

        for (root in roots) {
            val launcher = File(root, "bin/cs3-sandbox-launcher")
            val preload = File(root, "jni/libcs3_linux_sandbox.so")
            if (launcher.isFile && preload.isFile) {
                if (!launcher.canExecute()) {
                    runCatching { launcher.setExecutable(true, false) }
                }
                if (launcher.canExecute()) {
                    return NativeBinaries(launcher = launcher.absoluteFile, preload = preload.absoluteFile)
                }
            }
        }
        return null
    }

    private fun resolveWorkerJavaExecutable(anchorClass: Class<*>?): File {
        val javaHome = File(System.getProperty("java.home"))
        val candidates = mutableListOf(
            File(javaHome, "bin/java"),
            File(javaHome, "java"),
        )
        javaHome.parentFile?.let { appRoot ->
            candidates += File(appRoot, "runtime/bin/java")
        }
        anchorClass?.let { anchor ->
            runCatching {
                val codeSource = anchor.protectionDomain?.codeSource?.location ?: return@runCatching
                val loc = File(codeSource.toURI())
                val appBase = if (loc.isDirectory) loc else loc.parentFile
                appBase?.parentFile?.let { installRoot ->
                    candidates += File(installRoot, "runtime/bin/java")
                }
            }
        }
        System.getenv("JAVA_HOME")?.let { envHome ->
            candidates += File(envHome, "bin/java")
        }
        return candidates.firstOrNull { it.isFile && it.canExecute() }
            ?: throw FileNotFoundException(
                "Worker java executable not found. Checked: ${candidates.joinToString { it.absolutePath }}",
            )
    }

    private class LinuxSandboxedProcessHandle(
        private val process: Process,
        private val memoryLimitBytes: Long,
    ) : SandboxedProcessHandle {
        private val watchdogFuture: ScheduledFuture<*>? = if (memoryLimitBytes > 0L) {
            rssWatchdogScheduler.scheduleAtFixedRate(
                {
                    if (!process.isAlive) return@scheduleAtFixedRate
                    val snap = LinuxProcessMemory.captureTree(process.pid()) ?: return@scheduleAtFixedRate
                    if (snap.workingSetBytes > memoryLimitBytes) {
                        logger.warn(
                            "Linux worker PID {} exceeded memory limit ({} MB > {} MB); terminating.",
                            process.pid(),
                            snap.workingSetBytes / (1024L * 1024L),
                            memoryLimitBytes / (1024L * 1024L),
                        )
                        destroy()
                    }
                },
                1500L,
                1500L,
                TimeUnit.MILLISECONDS,
            )
        } else {
            null
        }

        override val pid: Int get() = process.pid().toInt()
        override val stdin: OutputStream get() = process.outputStream
        override val stdout: InputStream get() = process.inputStream
        override val stderr: InputStream get() = process.errorStream
        override fun isAlive(): Boolean = process.isAlive
        override fun waitFor(): Boolean = process.waitFor() == 0
        override fun exitValue(): Int = process.exitValue()
        override fun memorySnapshot(): ProcessMemorySnapshot? = LinuxProcessMemory.captureTree(process.pid())

        private fun destroyTree() {
            watchdogFuture?.cancel(false)
            runCatching {
                process.descendants().forEach { child ->
                    runCatching { child.destroyForcibly() }
                }
            }
            process.destroyForcibly()
        }

        override fun destroy() {
            destroyTree()
        }

        override fun close() {
            destroyTree()
            runCatching { process.waitFor(2, TimeUnit.SECONDS) }
        }
    }
}
