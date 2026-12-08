package com.lagradost.cloudstream3.desktop.sandbox.host

import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerCallbackRequest
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerCallbackResponse
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerProtocolSerializer
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerRequest
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerResponse
import com.lagradost.cloudstream3.desktop.sandbox.windows.WindowsAppContainerApi
import com.lagradost.cloudstream3.desktop.sandbox.windows.WindowsAppContainerLauncher
import com.lagradost.cloudstream3.desktop.sandbox.windows.WindowsJobObject
import com.lagradost.cloudstream3.desktop.sandbox.windows.WindowsSandboxAcl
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
) : Closeable {

    companion object {
        private val grantedSids = ConcurrentHashMap.newKeySet<String>()
    }

    private data class PendingWorkerRequest(
        val generation: Long,
        val deferred: CompletableDeferred<WorkerResponse>,
    )

    private val logger = LoggerFactory.getLogger(SandboxProcessManager::class.java)

    val mutex = Mutex()
    private val processStateLock = Any()
    private val workerGeneration = AtomicLong(0L)
    private val pendingRequests = ConcurrentHashMap<Long, PendingWorkerRequest>()
    private val callbackSlots = SandboxCallbackSlots()
    private var currentCallbackJob: Job? = null

    @Volatile
    private var currentJobObject: WindowsJobObject? = null
    @Volatile
    private var currentProcess: WindowsAppContainerLauncher.SandboxedProcess? = null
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

        val sid = WindowsAppContainerApi.getOrCreateAppContainer(
            containerName = containerName,
            displayName = "CloudStream Extension Sandbox",
            description = "Sandboxed low-privilege runtime for CloudStream plugins",
            capabilities = listOf(
                WindowsAppContainerApi.CAPABILITY_INTERNET_CLIENT
            )
        ) ?: throw IOException("Failed to obtain AppContainer SID for '$containerName'")

        if (grantedSids.add(sid)) {
            val extensionsDir = PlatformPaths.extensionsDir
            if (!extensionsDir.exists()) extensionsDir.mkdirs()
            WindowsSandboxAcl.grantFolderAccess(extensionsDir, sid, readOnly = true, allowExecute = true)

            val sandboxDir = PlatformPaths.sandboxDir
            if (!sandboxDir.exists()) sandboxDir.mkdirs()
            WindowsSandboxAcl.grantFolderAccess(sandboxDir, sid, readOnly = false, allowExecute = false)

            val sandboxTmp = File(sandboxDir, "tmp")
            if (!sandboxTmp.exists()) sandboxTmp.mkdirs()
            WindowsSandboxAcl.grantFolderAccess(sandboxTmp, sid, readOnly = false, allowExecute = false)

            val pluginCacheDir = PlatformPaths.pluginCacheDir
            if (!pluginCacheDir.exists()) pluginCacheDir.mkdirs()
            WindowsSandboxAcl.grantFolderAccess(pluginCacheDir, sid, readOnly = false, allowExecute = false)

            val topRoots = mutableSetOf<File>()

            val gradleCache = File(System.getProperty("user.home"), ".gradle/caches")
            if (gradleCache.exists()) {
                val aclMarker = File(PlatformPaths.sandboxDir, ".gradle_acl_${sid.hashCode()}")
                if (!aclMarker.exists()) {
                    topRoots.add(gradleCache)
                    try {
                        aclMarker.createNewFile()
                    } catch (_: Throwable) {}
                }
            }

            val javaHome = File(System.getProperty("java.home"))
            if (javaHome.exists()) topRoots.add(javaHome)

            for (root in topRoots) {
                try {
                    WindowsSandboxAcl.grantFolderAccess(root, sid, readOnly = true, allowExecute = true)
                } catch (t: Throwable) {
                    logger.warn("Failed granting ACL to root ${root.absolutePath}: ${t.message}")
                }
            }

            val classpath = SandboxSecurityPolicy.pruneWorkerClasspath(System.getProperty("java.class.path") ?: "")
            val classpathEntries = classpath.split(File.pathSeparator).filter { it.isNotBlank() }
            val extraRoots = mutableSetOf<String>()

            for (entry in classpathEntries) {
                val file = File(entry)
                val absPath = file.absolutePath
                val alreadyCovered = topRoots.any { root ->
                    absPath.startsWith(root.absolutePath, ignoreCase = true)
                }
                if (!alreadyCovered) {
                    val parent = (if (file.isDirectory) file else file.parentFile)?.absolutePath ?: continue
                    if (extraRoots.add(parent)) {
                        try {
                            WindowsSandboxAcl.grantFolderAccess(File(parent), sid, readOnly = true, allowExecute = true)
                        } catch (t: Throwable) {
                            logger.debug("Failed granting external classpath ACL to $parent: ${t.message}")
                        }
                    }
                }
            }
        }

        val javaHome = File(System.getProperty("java.home"))
        val candidateFiles = mutableListOf<File>()

        candidateFiles.add(File(javaHome, "bin/CloudStream-Worker.exe"))
        candidateFiles.add(File(javaHome, "CloudStream-Worker.exe"))
        candidateFiles.add(File(javaHome, "bin/javaw.exe"))
        candidateFiles.add(File(javaHome, "javaw.exe"))
        candidateFiles.add(File(javaHome, "bin/java.exe"))
        candidateFiles.add(File(javaHome, "java.exe"))

        javaHome.parentFile?.let { appRoot ->
            candidateFiles.add(File(appRoot, "runtime/bin/CloudStream-Worker.exe"))
            candidateFiles.add(File(appRoot, "runtime/bin/javaw.exe"))
            candidateFiles.add(File(appRoot, "runtime/bin/java.exe"))
            candidateFiles.add(File(appRoot, "bin/CloudStream-Worker.exe"))
        }

        try {
            val codeSource = SandboxedPluginHost::class.java.protectionDomain?.codeSource?.location
            if (codeSource != null) {
                val loc = File(codeSource.toURI())
                val appBase = if (loc.isDirectory) loc else loc.parentFile
                appBase?.parentFile?.let { installRoot ->
                    candidateFiles.add(File(installRoot, "runtime/bin/CloudStream-Worker.exe"))
                    candidateFiles.add(File(installRoot, "runtime/bin/javaw.exe"))
                    candidateFiles.add(File(installRoot, "runtime/bin/java.exe"))
                }
            }
        } catch (e: Throwable) { logger.debug("CodeSource worker candidate lookup note: ${e.message}") }

        System.getenv("JAVA_HOME")?.let { envHome ->
            candidateFiles.add(File(envHome, "bin/CloudStream-Worker.exe"))
            candidateFiles.add(File(envHome, "bin/javaw.exe"))
            candidateFiles.add(File(envHome, "bin/java.exe"))
        }

        val javaExeFile = candidateFiles.firstOrNull { it.isFile && it.exists() }
        if (javaExeFile == null) {
            isHostAvailable = false
            val checkedPaths = candidateFiles.joinToString("; ") { it.absolutePath }
            val runtimeContents = try {
                File(javaHome, "bin").listFiles()?.joinToString { it.name } ?: "none"
            } catch (e: Throwable) { logger.debug("Runtime bin contents lookup note: ${e.message}"); "unreadable" }
            logger.error("Sandbox worker executable not found. Checked: [$checkedPaths]. runtime/bin contents: [$runtimeContents]")
            throw java.io.FileNotFoundException(
                "Sandbox worker executable not found at ${File(javaHome, "bin/CloudStream-Worker.exe").absolutePath}. " +
                "Checked ${candidateFiles.size} candidate locations."
            )
        }

        val exeDir = javaExeFile.parentFile
        if (exeDir != null && exeDir.exists()) {
            try {
                val exeRoot = exeDir.parentFile
                if (exeRoot != null && exeRoot.exists()) {
                    WindowsSandboxAcl.grantJvmRuntimeAccess(exeRoot, sid)
                } else {
                    WindowsSandboxAcl.grantFolderAccess(exeDir, sid, readOnly = true, allowExecute = true)
                }
            } catch (t: Throwable) {
                logger.debug("Granting ACL for worker binary dir ${exeDir.absolutePath}: ${t.message}")
            }
        }
        val javaExe = javaExeFile.absolutePath

        val job = WindowsJobObject(
            jobName = "CS3_PluginWorker_Job_${System.currentTimeMillis()}",
            memoryLimitBytes = memoryLimitBytes
        )

        val sandboxTmp = File(PlatformPaths.sandboxDir, "tmp").apply {
            try {
                if (exists()) {
                    listFiles()?.forEach { file ->
                        try { file.deleteRecursively() } catch (t: Throwable) {
                            logger.debug("Failed cleaning sandbox tmp file ${file.name}: ${t.message}")
                        }
                    }
                } else {
                    mkdirs()
                }
            } catch (t: Throwable) {
                logger.debug("Failed preparing sandbox tmp dir: ${t.message}")
            }
        }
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
        val commandLine = "\"$javaExe\" " +
            "-Djava.awt.headless=true " +
            "-Dlogback.configurationFile=logback-worker.xml " +
            "-Dcloudstream.sandbox.worker=true " +
            "-Dcloudstream.data.dir=\"${PlatformPaths.appDataDir.absolutePath}\" " +
            "-Djava.io.tmpdir=\"${sandboxTmp.absolutePath}\" " +
            "-Djna.tmpdir=\"${sandboxTmp.absolutePath}\" " +
            "-Djava.util.prefs.PreferencesFactory=com.lagradost.cloudstream3.desktop.sandbox.worker.NoOpPreferencesFactory " +
            "-XX:+DisableAttachMechanism -Djdk.attach.allowAttachSelf=false " +
            "-XX:TieredStopAtLevel=1 -Xss1m -Xms32m -Xmx512m -XX:MaxMetaspaceSize=256m -XX:ReservedCodeCacheSize=64m -XX:+UseSerialGC -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=20 -XX:+ExitOnOutOfMemoryError " +
            "-cp \"$workerClasspath\" " +
            "com.lagradost.cloudstream3.desktop.sandbox.worker.PluginWorkerMain"

        val process = try {
            WindowsAppContainerLauncher.launch(
                commandLine = commandLine,
                containerName = containerName,
                workingDir = PlatformPaths.sandboxDir,
                capabilities = listOf(
                    WindowsAppContainerApi.CAPABILITY_INTERNET_CLIENT
                ),
                jobObject = job
            )
        } catch (t: Throwable) {
            try { job.close() } catch (_: Throwable) {}
            throw t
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
            this.currentJobObject = job
            this.processWriter = writer
            this.currentCallbackJob = callbackJob
        }

        // Background stderr logger (launched before stdout reader so termination can join it deterministically)
        val stderrJob = scope.launch {
            val errReader = process.stderr.source().buffer()
            val activeWorkerNetworkRequests = HashMap<Long, Long>()
            try {
                while (isActive) {
                    val errLine = errReader.readWorkerLine(SandboxResourceLimits.LOG_LINE_BYTES) ?: break
                    val trimmed = errLine.trim()
                    if (trimmed.isEmpty()) continue

                    if (trimmed.startsWith("[CS_NET] START|")) {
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
                    } else {
                        when (classifyWorkerStderrLine(trimmed)) {
                            SandboxStderrLevel.ERROR -> com.lagradost.common.logging.AppLogger.e("Sandbox:Worker", trimmed)
                            SandboxStderrLevel.WARN -> com.lagradost.common.logging.AppLogger.w("Sandbox:Worker", trimmed)
                            SandboxStderrLevel.INFO -> com.lagradost.common.logging.AppLogger.i("Sandbox:Worker", trimmed)
                            SandboxStderrLevel.DEBUG -> com.lagradost.common.logging.AppLogger.d("Sandbox:Worker", trimmed)
                        }
                    }
                }
            } catch (e: SandboxSizeLimit) {
                logger.warn("Recycling worker after oversized diagnostic line: {}", e.message)
                recycleWorker(expectedGeneration = generation)
            } catch (t: Throwable) {
                logger.debug("Worker stderr reader stopped: ${t.message}")
            } finally {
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
                        logger.debug("Ignoring non-JSON worker message ({} characters)", trimmed.length)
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
                handleWorkerTermination(process, job, generation, stderrJob)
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
        terminatedProcess: WindowsAppContainerLauncher.SandboxedProcess,
        terminatedJob: WindowsJobObject,
        terminatedGeneration: Long,
        stderrJob: Job,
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
        try { terminatedJob.close() } catch (_: Throwable) {}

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
            return withTimeoutOrNull(timeoutMs) {
                pending.deferred.await()
            } ?: run {
                if (recycleOnTimeout) {
                    logger.warn("Request ${request.id} (action: '${request.action}') timed out after ${timeoutMs}ms on host. Recycling worker.")
                    recycleWorker(expectedGeneration = pending.generation)
                }
                throw IOException("Sandbox worker request timed out after ${timeoutMs}ms (action: ${request.action})")
            }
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
        var oldProc: WindowsAppContainerLauncher.SandboxedProcess? = null
        var oldJob: WindowsJobObject? = null
        var oldGen: Long = 0L
        var oldStartup: Deferred<Unit>? = null
        synchronized(processStateLock) {
            val currentGen = workerGeneration.get()
            if (expectedGeneration != null && currentGen != expectedGeneration) {
                return
            }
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
        try {
            oldJob?.close()
        } catch (_: Throwable) {}
    }

    override fun close() {
        recycleWorker()
    }
}
