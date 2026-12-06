package com.lagradost.cloudstream3.desktop.sandbox.mihon

import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxSecurityPolicy
import com.lagradost.cloudstream3.desktop.sandbox.host.solveForWorker
import com.lagradost.cloudstream3.desktop.sandbox.host.verificationTarget
import com.lagradost.cloudstream3.desktop.sandbox.windows.WindowsAppContainerApi
import com.lagradost.cloudstream3.desktop.sandbox.windows.WindowsAppContainerLauncher
import com.lagradost.cloudstream3.desktop.sandbox.windows.WindowsJobObject
import com.lagradost.cloudstream3.desktop.sandbox.windows.WindowsSandboxAcl
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.mihon.ipc.MihonCookieDto
import com.lagradost.mihon.ipc.MihonProtocolSerializer
import com.lagradost.mihon.ipc.MihonWorkerCallbackRequest
import com.lagradost.mihon.ipc.MihonWorkerCallbackResponse
import com.lagradost.mihon.ipc.MihonWorkerRequest
import com.lagradost.mihon.ipc.MihonWorkerResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.buffer
import okio.source
import org.slf4j.LoggerFactory
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages the isolated Mihon worker process inside its own Windows AppContainer
 * and Win32 Job Object using a dedicated, non-conflicting mihon-worker-libs classpath.
 */
class MihonProcessManager(
    val containerName: String = "Mihon.PluginWorker.Sandbox.v1",
    val memoryLimitBytes: Long = 3072L * 1024L * 1024L,
    private val scope: CoroutineScope,
    private val onPostLaunch: suspend () -> Unit = {},
) : Closeable {

    companion object {
        private val grantedSids = ConcurrentHashMap.newKeySet<String>()
        private const val WORKER_MAIN_CLASS = "com.lagradost.mihon.worker.MihonWorkerMain"
    }

    private data class PendingRequest(
        val generation: Long,
        val deferred: CompletableDeferred<MihonWorkerResponse>,
    )

    private val logger = LoggerFactory.getLogger(MihonProcessManager::class.java)
    private val mutex = Mutex()
    private val processStateLock = Any()
    private val workerGeneration = AtomicLong(0L)
    private val pendingRequests = ConcurrentHashMap<Long, PendingRequest>()
    private val lastSolveAttempts = LinkedHashMap<String, Long>()

    @Volatile
    private var currentJobObject: WindowsJobObject? = null
    @Volatile
    private var currentProcess: WindowsAppContainerLauncher.SandboxedProcess? = null
    @Volatile
    private var processWriter: BufferedWriter? = null
    @Volatile
    private var activeStartupJob: Deferred<Unit>? = null
    @Volatile
    private var currentCallbackJob: Job? = null
    @Volatile
    private var lastExitCode: String = "none"

    @Volatile
    var isHostAvailable: Boolean = true
        private set

    fun isAlive(): Boolean = currentProcess?.isAlive() == true

    suspend fun ensureStarted() = mutex.withLock {
        ensureStartedLocked()
    }

    private suspend fun ensureStartedLocked() {
        val inFlight = activeStartupJob
        if (inFlight != null) {
            if (inFlight.isActive) {
                inFlight.await()
                if (isAlive()) return
            } else {
                activeStartupJob = null
            }
        }
        if (isAlive()) return

        val startup = scope.async<Unit> {
            try {
                launchWorkerInternal()
                onPostLaunch()
            } catch (t: Throwable) {
                recycleWorker()
                throw t
            }
        }
        activeStartupJob = startup
        try {
            startup.await()
        } finally {
            if (activeStartupJob === startup && startup.isCompleted) {
                activeStartupJob = null
            }
        }
    }

    internal fun resolveWorkerLibsDir(): File {
        val candidates = mutableListOf<File>()
        System.getProperty("mihon.worker.libs.dir")?.takeIf { it.isNotBlank() }?.let {
            candidates.add(File(it))
        }
        runCatching {
            val codeSource = MihonProcessManager::class.java.protectionDomain?.codeSource?.location
            if (codeSource != null) {
                val loc = File(codeSource.toURI())
                val appBase = if (loc.isDirectory) loc else loc.parentFile
                appBase?.let { dir ->
                    candidates.add(File(dir, "resources/mihon-worker-libs"))
                    candidates.add(File(dir, "mihon-worker-libs"))
                    dir.parentFile?.let { root ->
                        candidates.add(File(root, "app/resources/mihon-worker-libs"))
                        candidates.add(File(root, "resources/mihon-worker-libs"))
                    }
                }
            }
        }
        candidates.add(File(System.getProperty("user.dir"), "engines/mihon/mihon-worker/build/mihon-worker-libs"))
        candidates.add(File(System.getProperty("user.dir"), "../engines/mihon/mihon-worker/build/mihon-worker-libs"))

        return candidates.firstOrNull { dir ->
            dir.isDirectory && dir.listFiles { f -> f.extension.equals("jar", ignoreCase = true) }?.isNotEmpty() == true
        } ?: throw FileNotFoundException(
            "mihon-worker-libs directory not found or empty. Checked: ${candidates.joinToString("; ") { it.absolutePath }}",
        )
    }

    private fun resolveWorkerJavaExecutable(): File {
        val javaHome = File(System.getProperty("java.home"))
        val candidates = mutableListOf<File>()
        candidates.add(File(javaHome, "bin/CloudStream-Worker.exe"))
        candidates.add(File(javaHome, "CloudStream-Worker.exe"))
        candidates.add(File(javaHome, "bin/javaw.exe"))
        candidates.add(File(javaHome, "bin/java.exe"))
        javaHome.parentFile?.let { appRoot ->
            candidates.add(File(appRoot, "runtime/bin/CloudStream-Worker.exe"))
            candidates.add(File(appRoot, "runtime/bin/javaw.exe"))
            candidates.add(File(appRoot, "runtime/bin/java.exe"))
        }
        System.getenv("JAVA_HOME")?.let { envHome ->
            candidates.add(File(envHome, "bin/CloudStream-Worker.exe"))
            candidates.add(File(envHome, "bin/javaw.exe"))
            candidates.add(File(envHome, "bin/java.exe"))
        }
        return candidates.firstOrNull { it.isFile && it.exists() } ?: run {
            isHostAvailable = false
            throw FileNotFoundException("Sandbox worker executable not found in ${candidates.size} locations")
        }
    }

    private fun mihonSandboxDir(): File = File(PlatformPaths.sandboxDir, "mihon").apply {
        if (!exists()) mkdirs()
    }

    private fun launchWorkerInternal() {
        logger.info("Initializing Mihon sandboxed extension worker in container '$containerName'...")
        AppLogger.i("Mihon:Sandbox", "Initializing sandboxed Mihon worker in container '$containerName'...")

        val sid = WindowsAppContainerApi.getOrCreateAppContainer(
            containerName = containerName,
            displayName = "Mihon Extension Sandbox",
            description = "Sandboxed low-privilege runtime for Mihon manga extensions",
            capabilities = listOf(WindowsAppContainerApi.CAPABILITY_INTERNET_CLIENT),
        ) ?: throw IOException("Failed to obtain AppContainer SID for '$containerName'")

        val workerLibsDir = resolveWorkerLibsDir()
        val mihonRoot = mihonSandboxDir()
        val workerTmp = File(mihonRoot, "tmp").apply { mkdirs() }
        // Remove stale temp DLLs/files from prior sessions that may carry restrictive ACLs.
        workerTmp.listFiles()?.forEach { file ->
            if (file.isFile) runCatching { file.delete() }
        }
        val workerCompatDir = File(mihonRoot, "profile_${DesktopDataStore.activeProfileId}").apply { mkdirs() }
        val extensionsDir = File(PlatformPaths.appDataDir, "extensions").apply { mkdirs() }

        if (grantedSids.add(sid)) {
            WindowsSandboxAcl.grantFolderAccess(workerLibsDir, sid, readOnly = true, allowExecute = true)
            WindowsSandboxAcl.grantFolderAccess(extensionsDir, sid, readOnly = true, allowExecute = true)
            WindowsSandboxAcl.grantFolderAccess(mihonRoot, sid, readOnly = false, allowExecute = false)

            val javaHome = File(System.getProperty("java.home"))
            if (javaHome.exists()) {
                WindowsSandboxAcl.grantFolderAccess(javaHome, sid, readOnly = true, allowExecute = true)
            }
        }
        // Native compression codecs and extension cache temp files require traverse + temp access in worker dirs.
        WindowsSandboxAcl.grantFolderAccess(workerTmp, sid, readOnly = false, allowExecute = true)
        WindowsSandboxAcl.grantFolderAccess(workerCompatDir, sid, readOnly = false, allowExecute = true)

        val javaExeFile = resolveWorkerJavaExecutable()
        javaExeFile.parentFile?.let { exeDir ->
            val exeRoot = exeDir.parentFile
            if (exeRoot != null && exeRoot.exists()) {
                runCatching { WindowsSandboxAcl.grantJvmRuntimeAccess(exeRoot, sid) }
            } else {
                runCatching { WindowsSandboxAcl.grantFolderAccess(exeDir, sid, readOnly = true, allowExecute = true) }
            }
        }

        val job = WindowsJobObject(
            jobName = "CS3_MihonWorker_Job_${System.currentTimeMillis()}",
            memoryLimitBytes = memoryLimitBytes,
        )

        val classpathArg = "${workerLibsDir.absolutePath}${File.separator}*"
        val commandLine = "\"${javaExeFile.absolutePath}\" " +
            "-Djava.awt.headless=true " +
            "-Dmihon.sandbox.worker=true " +
            "-Dmihon.compat.dir=\"${workerCompatDir.absolutePath}\" " +
            "-Djava.io.tmpdir=\"${workerTmp.absolutePath}\" " +
            "-Djna.tmpdir=\"${workerTmp.absolutePath}\" " +
            "-Djava.util.prefs.PreferencesFactory=com.lagradost.mihon.worker.NoOpPreferencesFactory " +
            "-XX:+DisableAttachMechanism -Djdk.attach.allowAttachSelf=false " +
            "-XX:TieredStopAtLevel=1 -Xss1m -Xms32m -Xmx768m -XX:MaxMetaspaceSize=320m -XX:ReservedCodeCacheSize=96m -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=20 -XX:+ExitOnOutOfMemoryError " +
            "-cp \"$classpathArg\" " +
            WORKER_MAIN_CLASS

        val process = try {
            WindowsAppContainerLauncher.launch(
                commandLine = commandLine,
                containerName = containerName,
                workingDir = mihonRoot,
                capabilities = listOf(WindowsAppContainerApi.CAPABILITY_INTERNET_CLIENT),
                jobObject = job,
            )
        } catch (t: Throwable) {
            runCatching { job.close() }
            throw t
        }

        val generation = workerGeneration.incrementAndGet()
        val writer = BufferedWriter(OutputStreamWriter(process.stdin, StandardCharsets.UTF_8), 65536)
        val callbackJob = SupervisorJob(scope.coroutineContext[Job])
        val callbackScope = CoroutineScope(scope.coroutineContext + callbackJob)

        val reply: (MihonWorkerCallbackResponse) -> Unit = { response ->
            synchronized(writer) {
                if (callbackJob.isActive) {
                    MihonProtocolSerializer.writeLine(writer, MihonProtocolSerializer.encode(response))
                }
            }
        }

        synchronized(processStateLock) {
            this.currentProcess = process
            this.currentJobObject = job
            this.processWriter = writer
            this.currentCallbackJob = callbackJob
        }

        val stderrTail = java.util.Collections.synchronizedList(ArrayList<String>(24))
        val stderrJob = scope.launch {
            val errReader = process.stderr.source().buffer()
            try {
                while (isActive) {
                    val line = errReader.readUtf8Line() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) {
                        synchronized(stderrTail) {
                            if (stderrTail.size >= 24) stderrTail.removeAt(0)
                            stderrTail.add(trimmed)
                        }
                        when {
                            trimmed.contains(" ERROR ") ||
                                trimmed.startsWith("[ERROR]") ||
                                trimmed.startsWith("Error:") ||
                                trimmed.startsWith("Exception") ||
                                trimmed.startsWith("Caused by:") ||
                                trimmed.startsWith("at ") ||
                                trimmed.contains("Cannot create VM", ignoreCase = true) ||
                                trimmed.contains("fatal", ignoreCase = true) ||
                                trimmed.contains("NoClassDefFoundError") ||
                                trimmed.contains("OutOfMemoryError") ->
                                AppLogger.e("Mihon:Worker", trimmed)
                            trimmed.contains(" WARN ") || trimmed.startsWith("[WARN]") ->
                                AppLogger.w("Mihon:Worker", trimmed)
                            trimmed.contains(" INFO ") || trimmed.startsWith("[INFO]") ->
                                AppLogger.i("Mihon:Worker", trimmed)
                            else -> AppLogger.d("Mihon:Worker", trimmed)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }

        scope.launch {
            val reader = process.stdout.source().buffer()
            try {
                while (isActive) {
                    val line = reader.readUtf8Line() ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) continue

                    when (val inbound = MihonProtocolSerializer.parseHostInbound(trimmed)) {
                        is MihonProtocolSerializer.HostInboundMessage.Callback -> {
                            val cbReq = inbound.value
                            if (callbackJob.isActive) {
                                callbackScope.launch {
                                    handleCallback(cbReq, reply)
                                }
                            }
                        }
                        is MihonProtocolSerializer.HostInboundMessage.Response -> {
                            val resp = inbound.value
                            val pending = pendingRequests[resp.id]
                            if (pending != null && pending.generation == generation) {
                                pendingRequests.remove(resp.id, pending)
                                pending.deferred.complete(resp)
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                logger.warn("Mihon worker stdout stream closed: ${t.message}")
            } finally {
                callbackJob.cancel()
                handleWorkerTermination(process, job, generation, stderrJob, stderrTail)
            }
        }

        AppLogger.i("Mihon:Sandbox", "Mihon worker started successfully (PID: ${process.pid})")
    }

    @Synchronized
    private fun reserveSolve(host: String): Boolean {
        val now = System.nanoTime()
        val window = java.util.concurrent.TimeUnit.SECONDS.toNanos(3)
        lastSolveAttempts.entries.removeIf { now - it.value >= window }
        if (host in lastSolveAttempts || lastSolveAttempts.size >= 256) return false
        lastSolveAttempts[host] = now
        return true
    }

    private suspend fun handleCallback(
        cbReq: MihonWorkerCallbackRequest,
        reply: (MihonWorkerCallbackResponse) -> Unit,
    ) {
        if (cbReq.action != MihonWorkerCallbackRequest.ACTION_WEBVIEW_SOLVE) {
            reply(MihonWorkerCallbackResponse(cbReq.callbackId, success = false, error = "Unsupported callback action"))
            return
        }

        val target = verificationTarget(cbReq.url, cbReq.host)
        if (target == null || SandboxSecurityPolicy.isBlockedOrPrivateUrl(target.toString())) {
            reply(MihonWorkerCallbackResponse(cbReq.callbackId, success = false, error = "Invalid or private target host"))
            return
        }

        if (!reserveSolve(target.host)) {
            reply(MihonWorkerCallbackResponse(cbReq.callbackId, success = false, error = "Throttled: solve too frequent"))
            return
        }

        val isBypassAllowed = DesktopDataStore.getKey<Boolean>(DesktopDataStore.PREF_ALLOW_CF_BYPASS) ?: false
        if (!isBypassAllowed) {
            reply(MihonWorkerCallbackResponse(cbReq.callbackId, success = false, error = "WebView solver disabled in Settings"))
            return
        }

        val csResp = try {
            withContext(Dispatchers.IO) {
                solveForWorker(cbReq.callbackId, target, cbReq.headers.orEmpty())
            }
        } catch (t: Throwable) {
            reply(MihonWorkerCallbackResponse(cbReq.callbackId, success = false, error = t.message ?: "Verification failed"))
            return
        }

        reply(
            MihonWorkerCallbackResponse(
                callbackId = cbReq.callbackId,
                success = csResp.success,
                error = csResp.error,
                cookies = csResp.cookies?.map { c ->
                    MihonCookieDto(
                        name = c.name,
                        value = c.value,
                        domain = c.domain,
                        path = c.path,
                        expiresAt = c.expiresAt,
                        secure = c.secure,
                        httpOnly = c.httpOnly,
                        hostOnly = c.hostOnly,
                    )
                }.orEmpty(),
                userAgent = csResp.userAgent,
            ),
        )
    }

    private suspend fun handleWorkerTermination(
        terminatedProcess: WindowsAppContainerLauncher.SandboxedProcess,
        terminatedJob: WindowsJobObject,
        terminatedGeneration: Long,
        stderrJob: Job,
        stderrTail: List<String>,
    ) {
        val isActiveInstance = synchronized(processStateLock) {
            if (currentProcess === terminatedProcess) {
                currentProcess = null
                processWriter = null
                currentJobObject = null
                currentCallbackJob = null
                true
            } else {
                false
            }
        }

        if (!isActiveInstance) {
            failPendingForGeneration(terminatedGeneration, "Mihon worker recycled")
            return
        }

        withContext(NonCancellable) {
            withTimeoutOrNull(250L) { stderrJob.join() }
        }

        val exit = runCatching { terminatedProcess.exitValue() }.getOrNull()
        val exitHex = exit?.let { "0x" + Integer.toHexString(it).uppercase() } ?: "unknown"
        lastExitCode = "$exit ($exitHex)"
        val tailSummary = synchronized(stderrTail) {
            stderrTail.takeLast(6).joinToString(" | ")
        }
        if (tailSummary.isNotBlank()) {
            AppLogger.e("Mihon:Sandbox", "Mihon worker exited ($exitHex) stderr: $tailSummary")
        } else {
            AppLogger.e("Mihon:Sandbox", "Mihon worker exited ($exitHex) with no stderr output")
        }
        val reason = if (tailSummary.isNotBlank() && exit != 0) {
            "Mihon worker exited unexpectedly ($exitHex): ${tailSummary.takeLast(240)}"
        } else {
            "Mihon worker exited unexpectedly ($exitHex)"
        }
        failPendingForGeneration(terminatedGeneration, reason)
        runCatching { terminatedProcess.close() }
        runCatching { terminatedJob.close() }
    }

    private fun failPendingForGeneration(
        generation: Long,
        reason: String,
    ) {
        val it = pendingRequests.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.value.generation == generation) {
                it.remove()
                entry.value.deferred.completeExceptionally(IOException(reason))
            }
        }
    }

    private fun registerAndWriteLocked(request: MihonWorkerRequest): PendingRequest {
        val gen: Long
        synchronized(processStateLock) {
            if (!isAlive() || processWriter == null) {
                throw IOException("Mihon worker is not running (exit: $lastExitCode)")
            }
            gen = workerGeneration.get()
        }
        val pending = PendingRequest(gen, CompletableDeferred())
        pendingRequests[request.id] = pending
        try {
            val writer = processWriter ?: throw IOException("Mihon worker writer unavailable")
            synchronized(writer) {
                MihonProtocolSerializer.writeLine(writer, MihonProtocolSerializer.encode(request))
            }
        } catch (t: Throwable) {
            pendingRequests.remove(request.id, pending)
            throw t
        }
        return pending
    }

    private suspend fun awaitResponse(
        request: MihonWorkerRequest,
        pending: PendingRequest,
        timeoutMs: Long,
        recycleOnTimeout: Boolean = true,
    ): MihonWorkerResponse {
        try {
            return withTimeoutOrNull(timeoutMs) { pending.deferred.await() }
                ?: run {
                    if (recycleOnTimeout) {
                        recycleWorker(expectedGeneration = pending.generation)
                    }
                    throw IOException("Mihon worker request timed out after ${timeoutMs}ms (action: ${request.action})")
                }
        } finally {
            pendingRequests.remove(request.id, pending)
        }
    }

    suspend fun sendRequest(
        request: MihonWorkerRequest,
        timeoutMs: Long = 30_000L,
    ): MihonWorkerResponse {
        val pending = mutex.withLock {
            ensureStartedLocked()
            registerAndWriteLocked(request)
        }
        return awaitResponse(request, pending, timeoutMs, recycleOnTimeout = true)
    }

    /**
     * Sends [request] only when the worker is already alive; never respawns a dead worker
     * for unloads or memory probes.
     */
    suspend fun sendIfAlive(
        request: MihonWorkerRequest,
        timeoutMs: Long = 5_000L,
        recycleOnTimeout: Boolean = false,
    ): MihonWorkerResponse? {
        val pending = mutex.withLock {
            if (!isAlive()) return@withLock null
            try {
                registerAndWriteLocked(request)
            } catch (_: IOException) {
                null
            }
        } ?: return null
        return awaitResponse(request, pending, timeoutMs, recycleOnTimeout = recycleOnTimeout)
    }

    suspend fun sendDirectAwaitLocked(
        request: MihonWorkerRequest,
        timeoutMs: Long,
    ): MihonWorkerResponse {
        val pending = registerAndWriteLocked(request)
        return awaitResponse(request, pending, timeoutMs)
    }

    fun recycleWorker(expectedGeneration: Long? = null) {
        var oldProc: WindowsAppContainerLauncher.SandboxedProcess? = null
        var oldJob: WindowsJobObject? = null
        var oldGen = 0L
        var oldStartup: Deferred<Unit>? = null
        synchronized(processStateLock) {
            val currentGen = workerGeneration.get()
            if (expectedGeneration != null && currentGen != expectedGeneration) return
            oldProc = currentProcess
            oldJob = currentJobObject
            oldGen = currentGen
            oldStartup = activeStartupJob
            currentProcess = null
            processWriter = null
            currentJobObject = null
            activeStartupJob = null
            currentCallbackJob?.cancel()
            currentCallbackJob = null
        }
        oldStartup?.cancel()
        if (oldGen > 0L) {
            failPendingForGeneration(oldGen, "Mihon worker recycled (exit: $lastExitCode)")
        }
        runCatching { oldProc?.destroy() }
        runCatching { oldJob?.close() }
    }

    override fun close() {
        recycleWorker()
    }
}
