package com.lagradost.cloudstream3.desktop.sandbox.host

import com.lagradost.cloudstream3.desktop.platform.sandbox.DesktopSandboxBackends
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxDirectoryGrant
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedProcessHandle
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerBackend
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerLaunchSpec
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerCallbackRequest
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerCallbackResponse
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerProtocolSerializer
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerRequest
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerResponse
import com.lagradost.common.platform.PlatformPaths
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
import java.io.IOException
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class SandboxProcessManager(
    val containerName: String = "CloudStream.PluginWorker.Sandbox.v2",
    val memoryLimitBytes: Long = 3072L * 1024L * 1024L,
    private val scope: CoroutineScope,
    private val createCallbackHandler: ((WorkerCallbackResponse) -> Unit) -> SandboxHostCallbackHandler,
    private val backend: SandboxedWorkerBackend = DesktopSandboxBackends.default,
) : Closeable {

    private data class PendingWorkerRequest(
        val generation: Long,
        val deferred: CompletableDeferred<WorkerResponse>,
    )

    private companion object {
        // One slow request fails only that request; a worker that stops answering is recycled after this many in a row.
        const val RECYCLE_AFTER_TIMEOUTS = 3L
        // How long a held stderr line waits for its stack trace before it is logged on its own.
        const val STDERR_IDLE_FLUSH_MS = 200L
    }

    private val logger = LoggerFactory.getLogger(SandboxProcessManager::class.java)
    private val consecutiveRequestTimeouts = AtomicLong(0L)

    val mutex = Mutex()
    private val processStateLock = Any()
    private val workerGeneration = AtomicLong(0L)
    private val pendingRequests = ConcurrentHashMap<Long, PendingWorkerRequest>()
    private val callbackSlots = SandboxCallbackSlots()
    private var currentCallbackJob: Job? = null

    @Volatile
    private var currentProcess: SandboxedProcessHandle? = null
    @Volatile
    private var processWriter: BufferedWriter? = null
    @Volatile
    private var activeStartupJob: Deferred<Unit>? = null
    @Volatile
    private var lastExitCode: String = "none"

    @Volatile
    var isHostAvailable: Boolean = true
        private set

    fun isAlive(): Boolean = currentProcess?.isAlive() == true

    suspend fun ensureStarted(onPostLaunch: suspend () -> Unit) = mutex.withLock {
        ensureStartedLocked(onPostLaunch)
    }

    suspend fun ensureStartedLocked(onPostLaunch: (suspend () -> Unit)?) {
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

        // Run worker spawn and plugin warmup on the manager's supervisor scope so an individual
        // caller's short timeout cannot abort initialization mid-way and leave a half-mounted worker.
        val startup = scope.async<Unit> {
            try {
                launchWorkerInternal()
                onPostLaunch?.invoke()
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

    private fun launchWorkerInternal() {
        logger.info("Initializing sandboxed extension worker in container '$containerName' (3 GB Cap)...")
        com.lagradost.common.logging.AppLogger.i("Sandbox:Process", "Initializing sandboxed extension worker in container '$containerName' (3 GB Cap)...")

        val extensionsDir = PlatformPaths.extensionsDir.apply { if (!exists()) mkdirs() }
        val sandboxDir = PlatformPaths.sandboxDir.apply { if (!exists()) mkdirs() }
        val cs3SandboxHome = File(sandboxDir, "cs3").apply { if (!exists()) mkdirs() }
        val sandboxNetworkDir = File(sandboxDir, "network").apply { if (!exists()) mkdirs() }
        val sandboxTmp = File(sandboxDir, "tmp").apply {
            runCatching {
                if (exists()) {
                    listFiles()?.forEach { file ->
                        runCatching { file.deleteRecursively() }
                            .onFailure { t -> logger.debug("Failed cleaning sandbox tmp file ${file.name}: ${t.message}") }
                    }
                } else {
                    mkdirs()
                }
            }.onFailure { t -> logger.debug("Failed preparing sandbox tmp dir: ${t.message}") }
        }
        val pluginCacheDir = PlatformPaths.pluginCacheDir.apply { if (!exists()) mkdirs() }

        var classpath = System.getProperty("java.class.path") ?: ""
        if (classpath.isBlank() || !classpath.contains(File.pathSeparator)) {
            try {
                val codeSource = SandboxedPluginHost::class.java.protectionDomain?.codeSource?.location
                if (codeSource != null) {
                    val locationFile = File(codeSource.toURI())
                    val appDir = if (locationFile.isDirectory) locationFile else locationFile.parentFile
                    if (appDir != null && appDir.isDirectory) {
                        val bundledJars = appDir.listFiles { f -> f.extension.equals("jar", ignoreCase = true) }
                        if (!bundledJars.isNullOrEmpty()) {
                            val resolvedCp = bundledJars.joinToString(File.pathSeparator) { it.absolutePath }
                            if (resolvedCp.isNotBlank()) {
                                classpath = resolvedCp
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                logger.warn("Could not dynamically resolve packaged app classpath: ${t.message}")
            }
        }
        val workerClasspath = SandboxSecurityPolicy.pruneWorkerClasspath(classpath)
        val spec = SandboxedWorkerLaunchSpec(
            containerName = containerName,
            displayName = "CloudStream Extension Sandbox",
            description = "Sandboxed low-privilege runtime for CloudStream plugins",
            memoryLimitBytes = memoryLimitBytes,
            workingDir = cs3SandboxHome,
            jvmArgs = listOf(
                "-Djava.awt.headless=true",
                "-Dlogback.configurationFile=logback-worker.xml",
                "-Dcloudstream.sandbox.worker=true",
                "-Dcloudstream.data.dir=\"${PlatformPaths.appDataDir.absolutePath}\"",
                "-Djava.io.tmpdir=\"${sandboxTmp.absolutePath}\"",
                "-Djna.tmpdir=\"${sandboxTmp.absolutePath}\"",
                "-Djava.util.prefs.PreferencesFactory=com.lagradost.cloudstream3.desktop.sandbox.worker.NoOpPreferencesFactory",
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
            classpath = workerClasspath,
            mainClass = "com.lagradost.cloudstream3.desktop.sandbox.worker.PluginWorkerMain",
            readWriteTempDir = sandboxTmp,
            sandboxHomeDir = cs3SandboxHome,
            grants = listOf(
                SandboxDirectoryGrant(extensionsDir, readOnly = true, allowExecute = true),
                SandboxDirectoryGrant(cs3SandboxHome, readOnly = false, allowExecute = false),
                SandboxDirectoryGrant(sandboxNetworkDir, readOnly = false, allowExecute = false),
                SandboxDirectoryGrant(sandboxTmp, readOnly = false, allowExecute = true),
                SandboxDirectoryGrant(pluginCacheDir, readOnly = false, allowExecute = false),
            ),
            grantClasspathParents = true,
            anchorClass = SandboxedPluginHost::class.java,
        )

        val process = try {
            backend.launch(spec)
        } catch (e: java.io.FileNotFoundException) {
            isHostAvailable = false
            throw e
        }

        val generation = workerGeneration.incrementAndGet()
        val writer = BufferedWriter(OutputStreamWriter(process.stdin, StandardCharsets.UTF_8), 8192)
        val callbackJob = SupervisorJob(scope.coroutineContext[Job])
        val callbackScope = CoroutineScope(scope.coroutineContext + callbackJob)
        val reply: (WorkerCallbackResponse) -> Unit = { response ->
            synchronized(writer) {
                if (callbackJob.isActive) {
                    WorkerProtocolSerializer.writeCallbackResponse(writer, response)
                    writer.newLine()
                    writer.flush()
                }
            }
        }
        val handler = createCallbackHandler(reply)
        synchronized(processStateLock) {
            this.currentProcess = process
            this.processWriter = writer
            this.currentCallbackJob = callbackJob
        }

        // Background stderr logger (launched before stdout reader so termination can join it deterministically)
        val stderrJob = scope.launch {
            val errReader = process.stderr.source().buffer()
            val activeWorkerNetworkRequests = HashMap<Long, Long>()
            // Hold one line back so a stack trace is logged as a single block under its message.
            val pendingLock = Any()
            var pendingLine: String? = null
            var pendingLevel = SandboxStderrLevel.ERROR
            var pendingFlushJob: Job? = null
            fun flushPendingLine() {
                var text: String? = null
                var level = SandboxStderrLevel.ERROR
                synchronized(pendingLock) {
                    text = pendingLine
                    level = pendingLevel
                    pendingLine = null
                }
                val line = text ?: return
                when (level) {
                    SandboxStderrLevel.ERROR -> com.lagradost.common.logging.AppLogger.e("Sandbox:Worker", line)
                    SandboxStderrLevel.WARN -> com.lagradost.common.logging.AppLogger.w("Sandbox:Worker", line)
                    SandboxStderrLevel.INFO -> com.lagradost.common.logging.AppLogger.i("Sandbox:Worker", line)
                    SandboxStderrLevel.DEBUG -> com.lagradost.common.logging.AppLogger.d("Sandbox:Worker", line)
                }
            }
            fun holdPendingLine(text: String, level: SandboxStderrLevel) {
                synchronized(pendingLock) {
                    pendingLine = text
                    pendingLevel = level
                    pendingFlushJob?.cancel()
                    // A lone line must not wait for the next stderr line: flush when the worker goes quiet.
                    pendingFlushJob = scope.launch {
                        kotlinx.coroutines.delay(STDERR_IDLE_FLUSH_MS)
                        flushPendingLine()
                    }
                }
            }
            fun hasPendingLine(): Boolean = synchronized(pendingLock) { pendingLine != null }
            try {
                while (isActive) {
                    val errLine = errReader.readDiagnosticLine(SandboxResourceLimits.LOG_LINE_BYTES) ?: break
                    val trimmed = errLine.trim()
                    if (trimmed.isEmpty()) continue

                    if (trimmed.startsWith("[CS_NET] START|")) {
                        flushPendingLine()
                        val payload = trimmed.removePrefix("[CS_NET] START|")
                        val parts = payload.split("|", limit = 5)
                        if (parts.size >= 5) {
                            val workerId = parts[0].toLongOrNull() ?: 0L
                            if (workerId in activeWorkerNetworkRequests || activeWorkerNetworkRequests.size >=
                                com.lagradost.common.net.NetworkTrafficBuffer.DEFAULT_MAX_CAPACITY) continue
                            val method = parts[1]
                            val host = parts[2]
                            val path = parts[3]
                            val url = parts[4]
                            val hostId = com.lagradost.common.net.NetworkTrafficBuffer.recordStart(
                                method = method,
                                url = url,
                                host = host,
                                path = path,
                                requestHeaders = emptyMap(),
                                requestBody = null,
                            )
                            activeWorkerNetworkRequests[workerId] = hostId
                            com.lagradost.common.logging.AppLogger.d("Sandbox:HTTP", "-> $method $url")
                        }
                    } else if (trimmed.startsWith("[CS_NET] END|")) {
                        flushPendingLine()
                        val payload = trimmed.removePrefix("[CS_NET] END|")
                        val parts = payload.split("|", limit = 4)
                        if (parts.size >= 3) {
                            val workerId = parts[0].toLongOrNull() ?: 0L
                            val statusCode = parts[1].toIntOrNull() ?: -1
                            val durationMs = parts[2].toLongOrNull() ?: 0L
                            val error = if (parts.size >= 4 && parts[3].isNotBlank()) parts[3] else null
                            val hostId = activeWorkerNetworkRequests.remove(workerId)
                            if (hostId != null) {
                                com.lagradost.common.net.NetworkTrafficBuffer.recordComplete(
                                    id = hostId,
                                    statusCode = statusCode,
                                    statusMessage = if (statusCode > 0) "HTTP $statusCode" else (error ?: "Failed"),
                                    durationMs = durationMs,
                                    responseHeaders = emptyMap(),
                                    responseBody = null,
                                    responseSize = 0L,
                                    contentType = null,
                                    error = error,
                                )
                            }
                            val statusLabel = if (statusCode > 0) "$statusCode" else (error ?: "FAILED")
                            com.lagradost.common.logging.AppLogger.d("Sandbox:HTTP", "<- $statusLabel (${durationMs}ms)")
                        }
                    } else if (isStackTraceContinuationLine(trimmed) && hasPendingLine()) {
                        synchronized(pendingLock) { pendingLine = "${pendingLine}\n$trimmed" }
                    } else {
                        flushPendingLine()
                        holdPendingLine(trimmed, classifyWorkerStderrLine(trimmed))
                    }
                }
            } catch (t: Throwable) {
                logger.debug("Worker stderr reader stopped: ${t.message}")
            } finally {
                flushPendingLine()
                com.lagradost.common.net.NetworkTrafficBuffer.forgetPending(activeWorkerNetworkRequests.values)
            }
        }

        // Background stdout reader
        scope.launch {
            val reader = process.stdout.source().buffer()
            try {
                while (isActive) {
                    val line = reader.readWorkerLine(SandboxResourceLimits.MESSAGE_BYTES) ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
                        logNonJsonWorkerStdoutLine("Sandbox:Worker", trimmed, logger)
                        continue
                    }

                    if (trimmed.contains("\"type\":\"CALLBACK_REQUEST\"") || trimmed.contains("\"callbackId\"")) {
                        try {
                            val cbReq = WorkerProtocolSerializer.deserializeCallbackRequest(trimmed)
                            if (!callbackJob.isActive) break
                            when (cbReq.action) {
                                WorkerCallbackRequest.ACTION_PROXY_FETCH, WorkerCallbackRequest.ACTION_SOLVE_CLOUDFLARE -> {
                                    if (!callbackSlots.tryLaunch(callbackScope) { handler.handleWorkerCallback(cbReq) }) {
                                        reply(WorkerCallbackResponse(cbReq.callbackId, success = false, statusCode = 429,
                                            error = "Sandbox callback capacity reached"))
                                    }
                                }
                                else -> handler.handleWorkerCallback(cbReq)
                            }
                        } catch (e: Throwable) {
                            logger.warn("Worker callback could not be processed ({})", e.javaClass.simpleName)
                        }
                        continue
                    }

                    try {
                        val resp = WorkerProtocolSerializer.deserializeResponse(trimmed)
                        val pending = pendingRequests[resp.id]
                        if (pending != null && pending.generation == generation) {
                            pendingRequests.remove(resp.id, pending)
                            pending.deferred.complete(resp)
                        }
                    } catch (e: Throwable) {
                        logger.warn("Invalid worker response ({})", e.javaClass.simpleName)
                    }
                }
            } catch (e: SandboxSizeLimit) {
                logger.warn("Recycling worker after oversized protocol frame: {}", e.message)
                recycleWorker(expectedGeneration = generation)
            } catch (e: Throwable) {
                logger.warn("Worker stdout reader stream closed: ${e.message}")
            } finally {
                callbackJob.cancel()
                handleWorkerTermination(process, generation, stderrJob)
            }
        }

        logger.info("Sandboxed worker process started successfully (PID: ${process.pid})")
        com.lagradost.common.logging.AppLogger.i("Sandbox:Process", "Sandboxed worker process started successfully (PID: ${process.pid})")
    }

    private fun failPendingForGeneration(generation: Long, reason: String) {
        val iterator = pendingRequests.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.generation == generation) {
                iterator.remove()
                entry.value.deferred.completeExceptionally(IOException(reason))
            }
        }
    }

    private suspend fun handleWorkerTermination(
        terminatedProcess: SandboxedProcessHandle,
        terminatedGeneration: Long,
        stderrJob: Job,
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
            // recycleWorker() already terminated and closed this instance's handles; avoid racing or double-closing.
            failPendingForGeneration(
                generation = terminatedGeneration,
                reason = "Sandboxed worker process recycled",
            )
            logger.debug("Stale worker generation {} finished cleanup", terminatedGeneration)
            return
        }

        // Wait deterministically for buffered stderr error lines to flush before closing handles.
        try {
            withContext(NonCancellable) {
                withTimeoutOrNull(250L) { stderrJob.join() }
            }
        } catch (_: Throwable) {}

        val exit = try { terminatedProcess.exitValue() } catch (_: Throwable) { null }
        val exitHex = exit?.let { "0x" + Integer.toHexString(it).uppercase() } ?: "unknown"
        lastExitCode = "$exit ($exitHex)"

        failPendingForGeneration(
            generation = terminatedGeneration,
            reason = "Sandboxed worker process terminated unexpectedly (exit: $exitHex)",
        )

        try { terminatedProcess.close() } catch (_: Throwable) {}

        scope.launch(Dispatchers.IO) {
            try {
                File(PlatformPaths.sandboxDir, "tmp").listFiles()?.forEach { file ->
                    try { file.deleteRecursively() } catch (t: Throwable) {
                        logger.debug("Failed cleaning sandbox tmp during termination: ${t.message}")
                    }
                }
            } catch (t: Throwable) {
                logger.debug("Failed accessing sandbox tmp during termination: ${t.message}")
            }
        }
        logger.warn("Sandboxed worker process terminated. Exit code: $exit ($exitHex). Ready for auto-recovery on next query.")
        com.lagradost.common.logging.AppLogger.w("Sandbox:Process", "Sandboxed worker process terminated. Exit code: $exit ($exitHex). Ready for auto-recovery on next query.")
    }

    private fun registerAndWriteLocked(request: WorkerRequest): PendingWorkerRequest {
        val activeGen: Long
        synchronized(processStateLock) {
            if (!isAlive() || processWriter == null) {
                throw IOException("Sandboxed worker process failed to start or terminated immediately (exit: $lastExitCode)")
            }
            activeGen = workerGeneration.get()
        }
        val pending = PendingWorkerRequest(activeGen, CompletableDeferred())
        pendingRequests[request.id] = pending
        try {
            sendDirect(request)
        } catch (t: Throwable) {
            pendingRequests.remove(request.id, pending)
            throw t
        }
        return pending
    }

    private suspend fun awaitRegisteredResponse(
        request: WorkerRequest,
        pending: PendingWorkerRequest,
        timeoutMs: Long,
        recycleOnTimeout: Boolean = true,
    ): WorkerResponse {
        try {
            // Only recycle the worker if THIS IPC wait exceeds timeoutMs; outer coroutine
            // cancellation (such as shorter caller deadlines) propagates without killing the worker.
            val response = withTimeoutOrNull(timeoutMs) {
                pending.deferred.await()
            }
            if (response != null) {
                consecutiveRequestTimeouts.set(0L)
                return response
            }
            val timeouts = consecutiveRequestTimeouts.incrementAndGet()
            if (recycleOnTimeout && timeouts >= RECYCLE_AFTER_TIMEOUTS) {
                logger.warn("Request ${request.id} (action: '${request.action}') timed out after ${timeoutMs}ms on host ($timeouts in a row). Recycling worker.")
                recycleWorker(expectedGeneration = pending.generation)
            } else {
                logger.warn("Request ${request.id} (action: '${request.action}') timed out after ${timeoutMs}ms on host. Failing this request only.")
            }
            throw IOException("Sandbox worker request timed out after ${timeoutMs}ms (action: ${request.action})")
        } finally {
            pendingRequests.remove(request.id, pending)
        }
    }

    suspend fun sendRequest(
        request: WorkerRequest,
        timeoutMs: Long = 30_000L,
        onEnsureStarted: (suspend () -> Unit)? = null
    ): WorkerResponse {
        val pending = mutex.withLock {
            ensureStartedLocked(onEnsureStarted)
            registerAndWriteLocked(request)
        }
        return awaitRegisteredResponse(request, pending, timeoutMs, recycleOnTimeout = true)
    }

    /**
     * Dispatches [request] only when the worker is already alive; never respawns a dead worker
     * for maintenance calls such as unloads or memory probes.
     */
    suspend fun sendIfAlive(
        request: WorkerRequest,
        timeoutMs: Long = 5_000L,
        recycleOnTimeout: Boolean = false,
    ): WorkerResponse? {
        val pending = mutex.withLock {
            if (!isAlive()) return@withLock null
            try {
                registerAndWriteLocked(request)
            } catch (_: IOException) {
                null
            }
        } ?: return null
        return awaitRegisteredResponse(request, pending, timeoutMs, recycleOnTimeout = recycleOnTimeout)
    }

    suspend fun sendDirectAwaitLocked(request: WorkerRequest, timeoutMs: Long): WorkerResponse {
        val pending = registerAndWriteLocked(request)
        return awaitRegisteredResponse(request, pending, timeoutMs)
    }

    internal suspend fun captureWorkerMemory(requestId: Long): com.lagradost.cloudstream3.desktop.sandbox.WorkerMemorySample? {
        val process = currentProcess?.takeIf { it.isAlive() } ?: return null
        val request = WorkerRequest(requestId, WorkerRequest.ACTION_MEMORY_SNAPSHOT)
        val response = try {
            withTimeoutOrNull(2_500L) {
                val pending = mutex.withLock {
                    if (currentProcess !== process) return@withTimeoutOrNull null
                    registerAndWriteLocked(request)
                }
                try {
                    pending.deferred.await()
                } finally {
                    pendingRequests.remove(request.id, pending)
                }
            }
        } catch (_: IOException) {
            null
        }
        if (currentProcess !== process || !process.isAlive()) return null
        val jvm = response?.takeIf { it.success }?.payloadJson?.let { payload ->
            try {
                WorkerProtocolSerializer.mapper.readValue(
                    payload, com.lagradost.cloudstream3.desktop.sandbox.protocol.JvmMemorySnapshot::class.java,
                )
            } catch (_: IOException) {
                null
            }
        }
        return com.lagradost.cloudstream3.desktop.sandbox.WorkerMemorySample(process.pid, process.memorySnapshot(), jvm)
    }

    fun sendDirect(request: WorkerRequest) {
        val writer = processWriter ?: throw IOException("Process stdin writer is not available (worker exited: $lastExitCode)")
        synchronized(writer) {
            WorkerProtocolSerializer.writeRequest(writer, request)
            writer.newLine()
            writer.flush()
        }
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
        var oldGen: Long = 0L
        var oldStartup: Deferred<Unit>? = null
        synchronized(processStateLock) {
            val currentGen = workerGeneration.get()
            if (expectedGeneration != null && currentGen != expectedGeneration) {
                return
            }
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
        consecutiveRequestTimeouts.set(0L)
        if (oldGen > 0L) {
            failPendingForGeneration(
                generation = oldGen,
                reason = "Sandboxed worker process recycled (exit: $lastExitCode)",
            )
        }
        try {
            oldProc?.destroy()
        } catch (t: Throwable) {
            logger.debug("Worker process destroy: ${t.message}")
        }
    }

    override fun close() {
        recycleWorker()
    }
}
