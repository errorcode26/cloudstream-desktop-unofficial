package com.lagradost.cloudstream3.desktop.sandbox.mihon

import com.lagradost.cloudstream3.desktop.platform.sandbox.DesktopSandboxBackends
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxDirectoryGrant
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedProcessHandle
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerBackend
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerLaunchSpec
import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxCallbackSlots
import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxResourceLimits
import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxSecurityPolicy
import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxStderrLevel
import com.lagradost.cloudstream3.desktop.sandbox.host.classifyWorkerStderrLine
import com.lagradost.cloudstream3.desktop.sandbox.host.logNonJsonWorkerStdoutLine
import com.lagradost.cloudstream3.desktop.sandbox.host.readWorkerLine
import com.lagradost.cloudstream3.desktop.sandbox.host.solveForWorker
import com.lagradost.cloudstream3.desktop.sandbox.host.verificationTarget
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
 * Manages the isolated Mihon worker process inside its platform sandbox
 * using a dedicated, non-conflicting mihon-worker-libs classpath.
 */
class MihonProcessManager(
    val containerName: String = "Mihon.PluginWorker.Sandbox.v1",
    val memoryLimitBytes: Long = 3072L * 1024L * 1024L,
    private val scope: CoroutineScope,
    private val onPostLaunch: suspend () -> Unit = {},
    private val backend: SandboxedWorkerBackend = DesktopSandboxBackends.default,
) : Closeable {

    companion object {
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
    private var currentProcess: SandboxedProcessHandle? = null
    @Volatile
    private var processWriter: BufferedWriter? = null
    @Volatile
    private var activeStartupJob: Deferred<Unit>? = null
    @Volatile
    private var currentCallbackJob: Job? = null
    @Volatile
    private var lastExitCode: String = "none"

    @Volatile
    var isHostAvailable: Boolean = backend.isSupported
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

    private fun mihonSandboxDir(): File = File(PlatformPaths.sandboxDir, "mihon").apply {
        if (!exists()) mkdirs()
    }

    private fun launchWorkerInternal() {
        if (!backend.isSupported) {
            isHostAvailable = false
            throw IOException("Sandboxed Mihon worker backend is not supported on ${PlatformPaths.currentOS}")
        }
        logger.info("Initializing Mihon sandboxed extension worker in container '$containerName'...")
        AppLogger.i("Mihon:Sandbox", "Initializing sandboxed Mihon worker in container '$containerName'...")

        val workerLibsDir = resolveWorkerLibsDir()
        val mihonRoot = mihonSandboxDir()
        val workerTmp = File(mihonRoot, "tmp").apply { mkdirs() }
        // Remove stale temp DLLs/files from prior sessions that may carry restrictive ACLs.
        workerTmp.listFiles()?.forEach { file ->
            if (file.isFile) runCatching { file.delete() }
        }
        val workerCompatDir = File(mihonRoot, "profile_${DesktopDataStore.activeProfileId}").apply { mkdirs() }
        val extensionsDir = File(PlatformPaths.appDataDir, "extensions").apply { mkdirs() }
        val javaHome = File(System.getProperty("java.home"))

        val grants = buildList {
            add(SandboxDirectoryGrant(workerLibsDir, readOnly = true, allowExecute = false))
            add(SandboxDirectoryGrant(extensionsDir, readOnly = true, allowExecute = false))
            if (javaHome.exists()) {
                add(SandboxDirectoryGrant(javaHome, readOnly = true, allowExecute = true))
            }
            add(SandboxDirectoryGrant(workerTmp, readOnly = false, allowExecute = true))
            add(SandboxDirectoryGrant(workerCompatDir, readOnly = false, allowExecute = false))
        }

        val spec = SandboxedWorkerLaunchSpec(
            containerName = containerName,
            displayName = "Mihon Extension Sandbox",
            description = "Sandboxed low-privilege runtime for Mihon manga extensions",
            memoryLimitBytes = memoryLimitBytes,
            workingDir = workerCompatDir,
            jvmArgs = listOf(
                "-Djava.awt.headless=true",
                "-Dmihon.sandbox.worker=true",
                "-Dmihon.compat.dir=\"${workerCompatDir.absolutePath}\"",
                "-Djava.io.tmpdir=\"${workerTmp.absolutePath}\"",
                "-Djna.tmpdir=\"${workerTmp.absolutePath}\"",
                "-Djava.util.prefs.PreferencesFactory=com.lagradost.mihon.worker.NoOpPreferencesFactory",
                "-XX:+DisableAttachMechanism",
                "-Djdk.attach.allowAttachSelf=false",
                "-XX:TieredStopAtLevel=1",
                "-Xss1m",
                "-Xms32m",
                "-Xmx512m",
                "-XX:MaxMetaspaceSize=256m",
                "-XX:ReservedCodeCacheSize=64m",
                "-XX:+UseSerialGC",
                "-XX:MinHeapFreeRatio=10",
                "-XX:MaxHeapFreeRatio=20",
                "-XX:+ExitOnOutOfMemoryError",
            ),
            classpath = "${workerLibsDir.absolutePath}${File.separator}*",
            mainClass = WORKER_MAIN_CLASS,
            readWriteTempDir = workerTmp,
            sandboxHomeDir = workerCompatDir,
            grants = grants,
        )

        val process = try {
            backend.launch(spec)
        } catch (e: FileNotFoundException) {
            isHostAvailable = false
            throw e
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
            this.processWriter = writer
            this.currentCallbackJob = callbackJob
        }

        val stderrTail = java.util.Collections.synchronizedList(ArrayList<String>(24))
        val stderrJob = scope.launch {
            val errReader = process.stderr.source().buffer()
            try {
                while (isActive) {
                    val line = errReader.readWorkerLine(SandboxResourceLimits.LOG_LINE_BYTES) ?: break
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) {
                        synchronized(stderrTail) {
                            if (stderrTail.size >= 24) stderrTail.removeAt(0)
                            stderrTail.add(trimmed)
                        }
                        when (classifyWorkerStderrLine(trimmed)) {
                            SandboxStderrLevel.ERROR -> AppLogger.e("Mihon:Worker", trimmed)
                            SandboxStderrLevel.WARN -> AppLogger.w("Mihon:Worker", trimmed)
                            SandboxStderrLevel.INFO -> AppLogger.i("Mihon:Worker", trimmed)
                            SandboxStderrLevel.DEBUG -> AppLogger.d("Mihon:Worker", trimmed)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }

        val callbackSlots = SandboxCallbackSlots()
        scope.launch {
            val reader = process.stdout.source().buffer()
            try {
                while (isActive) {
                    val line = reader.readWorkerLine(SandboxResourceLimits.MESSAGE_BYTES) ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
                        logNonJsonWorkerStdoutLine("Mihon:Worker", trimmed, logger)
                        continue
                    }

                    when (val inbound = MihonProtocolSerializer.parseHostInbound(trimmed)) {
                        is MihonProtocolSerializer.HostInboundMessage.Callback -> {
                            val cbReq = inbound.value
                            if (callbackJob.isActive) {
                                val launched = callbackSlots.tryLaunch(callbackScope) {
                                    handleCallback(cbReq, reply)
                                }
                                if (!launched) {
                                    reply(
                                        MihonWorkerCallbackResponse(
                                            callbackId = cbReq.callbackId,
                                            success = false,
                                            error = "Too many concurrent sandbox callbacks",
                                        ),
                                    )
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
                handleWorkerTermination(process, generation, stderrJob, stderrTail)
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

        val solverSupported = com.lagradost.cloudstream3.network.CloudflareKiller.isSolverSupported
        if (!com.lagradost.cloudstream3.network.CloudflareKiller.isBypassEnabled()) {
            val reason = if (!solverSupported) "Cloudflare solver is not available on this platform" else "WebView solver disabled in Settings"
            reply(MihonWorkerCallbackResponse(cbReq.callbackId, success = false, error = reason))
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
        terminatedProcess: SandboxedProcessHandle,
        terminatedGeneration: Long,
        stderrJob: Job,
        stderrTail: List<String>,
    ) {
        val isActiveInstance = synchronized(processStateLock) {
            if (currentProcess === terminatedProcess) {
                currentProcess = null
                processWriter = null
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

    suspend fun recycleIfIdle(canRecycle: () -> Boolean): Boolean {
        if (!mutex.tryLock()) return false
        return try {
            if (!isAlive() || pendingRequests.isNotEmpty() || !canRecycle()) {
                false
            } else {
                recycleWorker()
                true
            }
        } finally {
            mutex.unlock()
        }
    }

    fun recycleWorker(expectedGeneration: Long? = null) {
        var oldProc: SandboxedProcessHandle? = null
        var oldGen = 0L
        var oldStartup: Deferred<Unit>? = null
        synchronized(processStateLock) {
            val currentGen = workerGeneration.get()
            if (expectedGeneration != null && currentGen != expectedGeneration) return
            oldProc = currentProcess
            oldGen = currentGen
            oldStartup = activeStartupJob
            currentProcess = null
            processWriter = null
            activeStartupJob = null
            currentCallbackJob?.cancel()
            currentCallbackJob = null
        }
        oldStartup?.cancel()
        if (oldGen > 0L) {
            failPendingForGeneration(oldGen, "Mihon worker recycled (exit: $lastExitCode)")
        }
        runCatching { oldProc?.destroy() }
    }

    override fun close() {
        recycleWorker()
    }
}
