package com.lagradost.mihon.worker

import android.webkit.CookieManager
import android.webkit.WebView
import com.lagradost.mihon.ipc.MihonProtocolSerializer
import com.lagradost.mihon.ipc.MihonWorkerRequest
import com.lagradost.mihon.ipc.MihonWorkerResponse
import com.lagradost.mihon.runtime.MihonEngine
import eu.kanade.tachiyomi.network.interceptor.ChallengeSolveResult
import eu.kanade.tachiyomi.network.interceptor.CloudflareSolverBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.URLConnection
import java.nio.charset.StandardCharsets

/**
 * Headless entrypoint executing exclusively inside an isolated Windows AppContainer and Job Object.
 * Speaks line-delimited JSON-RPC over stdin/stdout with zero shared OkHttp/ASM classpath from UI host.
 */
object MihonWorkerMain {
    private val logger = LoggerFactory.getLogger(MihonWorkerMain::class.java)

    @JvmStatic
    fun main(args: Array<String>) {
        System.setProperty("java.awt.headless", "true")
        System.setProperty("mihon.sandbox.worker", "true")
        System.setProperty("java.util.prefs.PreferencesFactory", NoOpPreferencesFactory::class.java.name)
        val osName = System.getProperty("os.name", "").lowercase()
        if (osName.contains("nux") || osName.contains("nix")) {
            try {
                LinuxSandboxGuard.lockdownOrFail()
            } catch (t: Throwable) {
                System.err.println("FATAL: Linux sandbox seccomp guard failed (${t.message}); refusing unsandboxed Mihon worker startup.")
                kotlin.system.exitProcess(99)
            }
        }
        runCatching { URLConnection.setDefaultUseCaches("jar", false) }

        val rawStdout = System.out
        System.setOut(System.err)

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            logger.error("Unhandled Mihon worker exception on '${thread.name}': ${throwable.message}", throwable)
        }

        val initialRoot = System.getProperty("mihon.compat.dir")
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?: File(System.getProperty("java.io.tmpdir"), "mihon-compat-worker")

        initializeEngine(initialRoot)
        runLoop(System.`in`, rawStdout)
    }

    internal fun initializeEngine(compatRootDir: File) {
        val bridge = CloudflareSolverBridge { url, host, headers ->
            val resp = MihonWorkerHostBridge.requestWebViewSolveBlocking(url, host, headers)
            if (resp != null && resp.success) {
                ChallengeSolveResult(cookies = resp.cookies, userAgent = resp.userAgent)
            } else {
                null
            }
        }
        val webViewHook: (WebView, String, Map<String, String>) -> Unit = { webView, url, headers ->
            val client = webView.webViewClient
            client?.onPageStarted(webView, url, null)
            try {
                val host = runCatching { java.net.URI(url).host }.getOrNull().orEmpty()
                val resp = if (host.isNotBlank()) {
                    MihonWorkerHostBridge.requestWebViewSolveBlocking(url, host, headers)
                } else {
                    null
                }
                if (resp != null && resp.success && resp.cookies.isNotEmpty()) {
                    MihonEngine.syncCookies(resp.cookies)
                    val cookieMgr = CookieManager.getInstance()
                    resp.cookies.forEach { cookie ->
                        cookieMgr.setCookie(url, "${cookie.name}=${cookie.value}")
                    }
                }
            } finally {
                client?.onPageFinished(webView, url)
            }
        }
        MihonEngine.initialize(
            compatRootDir = compatRootDir,
            cloudflareBridge = bridge,
            webViewLoadHook = webViewHook,
        )
    }

    internal fun runLoop(
        input: InputStream,
        output: OutputStream,
    ) {
        val reader = BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8), 65536)
        val writer = BufferedWriter(OutputStreamWriter(output, StandardCharsets.UTF_8), 65536)
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        MihonWorkerHostBridge.rpcWriter = writer

        val inFlightRequests = java.util.concurrent.atomic.AtomicInteger(0)
        val gcDirty = java.util.concurrent.atomic.AtomicBoolean(false)
        val gcMutex = Mutex()
        var postActionGcJob: Job? = null

        fun scheduleDebouncedGc() {
            if (!gcDirty.get()) return
            scope.launch {
                gcMutex.withLock {
                    postActionGcJob?.cancel()
                    postActionGcJob = scope.launch {
                        delay(2_500L)
                        if (inFlightRequests.get() == 0 && gcDirty.compareAndSet(true, false)) {
                            runCatching { System.gc() }
                        }
                    }
                }
            }
        }

        try {
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                val parsed = try {
                    MihonProtocolSerializer.parseWorkerInbound(line)
                } catch (t: Throwable) {
                    logger.warn("Malformed inbound line ignored: ${t.message}")
                    continue
                }
                when (parsed) {
                    is MihonProtocolSerializer.WorkerInboundMessage.CallbackReply -> {
                        MihonWorkerHostBridge.completeCallback(parsed.value)
                    }
                    is MihonProtocolSerializer.WorkerInboundMessage.Request -> {
                        val req = parsed.value
                        inFlightRequests.incrementAndGet()
                        scope.launch {
                            try {
                                val response = handleRequest(req)
                                synchronized(writer) {
                                    MihonProtocolSerializer.writeLine(writer, MihonProtocolSerializer.encode(response))
                                }
                            } finally {
                                when (req.action) {
                                    MihonWorkerRequest.ACTION_LOAD_EXTENSION,
                                    MihonWorkerRequest.ACTION_UNLOAD_EXTENSION,
                                    MihonWorkerRequest.ACTION_POPULAR_MANGA,
                                    MihonWorkerRequest.ACTION_LATEST_UPDATES,
                                    MihonWorkerRequest.ACTION_SEARCH_MANGA,
                                    MihonWorkerRequest.ACTION_MANGA_DETAILS,
                                    MihonWorkerRequest.ACTION_CHAPTER_LIST,
                                    MihonWorkerRequest.ACTION_PAGE_LIST,
                                    MihonWorkerRequest.ACTION_FETCH_IMAGE -> gcDirty.set(true)
                                }
                                if (inFlightRequests.decrementAndGet() == 0 && gcDirty.get()) {
                                    scheduleDebouncedGc()
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            postActionGcJob?.cancel()
            MihonWorkerHostBridge.failAllPending("Worker input stream closed")
            MihonWorkerHostBridge.rpcWriter = null
            scope.cancel()
            runCatching { MihonEngine.shutdown() }
        }
    }

    internal suspend fun handleRequest(req: MihonWorkerRequest): MihonWorkerResponse =
        try {
            val payloadJson: String? = when (req.action) {
                MihonWorkerRequest.ACTION_PING -> "\"pong\""

                MihonWorkerRequest.ACTION_INIT -> {
                    val dirPath = req.sandboxDataDir
                    if (!dirPath.isNullOrBlank()) {
                        initializeEngine(File(dirPath))
                    }
                    req.cookies?.let { MihonEngine.syncCookies(it) }
                    "true"
                }

                MihonWorkerRequest.ACTION_FETCH_REPO -> {
                    val url = requireNotNull(req.repoUrl) { "Missing repoUrl" }
                    MihonProtocolSerializer.encode(MihonEngine.fetchRepoCatalog(url))
                }

                MihonWorkerRequest.ACTION_LOAD_EXTENSION -> {
                    val extPath = requireNotNull(req.extensionPath) { "Missing extensionPath" }
                    val jarCache = req.translatedJarPath?.takeIf { it.isNotBlank() }?.let(::File)
                    MihonProtocolSerializer.encode(MihonEngine.loadExtension(File(extPath), jarCache))
                }

                MihonWorkerRequest.ACTION_UNLOAD_EXTENSION -> {
                    val pkg = requireNotNull(req.pkgName) { "Missing pkgName" }
                    MihonProtocolSerializer.encode(MihonEngine.unloadExtension(pkg))
                }

                MihonWorkerRequest.ACTION_GET_LOADED_EXTENSIONS -> {
                    MihonProtocolSerializer.encode(MihonEngine.getLoadedExtensions())
                }

                MihonWorkerRequest.ACTION_POPULAR_MANGA -> {
                    val sourceId = requireNotNull(req.sourceId) { "Missing sourceId" }
                    MihonProtocolSerializer.encode(MihonEngine.getPopularManga(sourceId, req.page ?: 1))
                }

                MihonWorkerRequest.ACTION_LATEST_UPDATES -> {
                    val sourceId = requireNotNull(req.sourceId) { "Missing sourceId" }
                    MihonProtocolSerializer.encode(MihonEngine.getLatestUpdates(sourceId, req.page ?: 1))
                }

                MihonWorkerRequest.ACTION_SEARCH_MANGA -> {
                    val sourceId = requireNotNull(req.sourceId) { "Missing sourceId" }
                    MihonProtocolSerializer.encode(
                        MihonEngine.getSearchManga(
                            sourceId = sourceId,
                            query = req.query.orEmpty(),
                            page = req.page ?: 1,
                            filters = req.filters,
                        ),
                    )
                }

                MihonWorkerRequest.ACTION_GET_FILTERS -> {
                    val sourceId = requireNotNull(req.sourceId) { "Missing sourceId" }
                    MihonProtocolSerializer.encode(MihonEngine.getFilters(sourceId))
                }

                MihonWorkerRequest.ACTION_MANGA_DETAILS -> {
                    val sourceId = requireNotNull(req.sourceId) { "Missing sourceId" }
                    val manga = requireNotNull(req.manga) { "Missing manga" }
                    MihonProtocolSerializer.encode(MihonEngine.getMangaDetails(sourceId, manga))
                }

                MihonWorkerRequest.ACTION_CHAPTER_LIST -> {
                    val sourceId = requireNotNull(req.sourceId) { "Missing sourceId" }
                    val manga = requireNotNull(req.manga) { "Missing manga" }
                    MihonProtocolSerializer.encode(MihonEngine.getChapterList(sourceId, manga))
                }

                MihonWorkerRequest.ACTION_PAGE_LIST -> {
                    val sourceId = requireNotNull(req.sourceId) { "Missing sourceId" }
                    val chapter = requireNotNull(req.chapter) { "Missing chapter" }
                    MihonProtocolSerializer.encode(MihonEngine.getPageList(sourceId, chapter))
                }

                MihonWorkerRequest.ACTION_RESOLVE_IMAGE_URL -> {
                    val sourceId = requireNotNull(req.sourceId) { "Missing sourceId" }
                    val pageItem = requireNotNull(req.pageItem) { "Missing pageItem" }
                    MihonProtocolSerializer.encode(MihonEngine.resolveImageUrl(sourceId, pageItem))
                }

                MihonWorkerRequest.ACTION_FETCH_IMAGE -> {
                    val imageUrl = requireNotNull(req.imageUrl) { "Missing imageUrl" }
                    MihonProtocolSerializer.encode(
                        MihonEngine.fetchImage(
                            sourceId = req.sourceId,
                            url = imageUrl,
                            headers = req.imageHeaders.orEmpty(),
                        ),
                    )
                }

                MihonWorkerRequest.ACTION_GET_PREFERENCES -> {
                    val sourceId = requireNotNull(req.sourceId) { "Missing sourceId" }
                    MihonProtocolSerializer.encode(MihonEngine.getPreferences(sourceId))
                }

                MihonWorkerRequest.ACTION_SET_PREFERENCE -> {
                    val sourceId = requireNotNull(req.sourceId) { "Missing sourceId" }
                    val key = requireNotNull(req.prefKey) { "Missing prefKey" }
                    val valueJson = requireNotNull(req.prefValueJson) { "Missing prefValueJson" }
                    MihonProtocolSerializer.encode(MihonEngine.setPreference(sourceId, key, valueJson))
                }

                MihonWorkerRequest.ACTION_SYNC_COOKIES -> {
                    MihonEngine.syncCookies(req.cookies.orEmpty())
                    "true"
                }

                MihonWorkerRequest.ACTION_MEMORY_SNAPSHOT -> {
                    MihonProtocolSerializer.encode(MihonEngine.memorySnapshot())
                }

                else -> throw IllegalArgumentException("Unknown worker action '${req.action}'")
            }
            MihonWorkerResponse(id = req.id, success = true, payloadJson = payloadJson)
        } catch (t: Throwable) {
            logger.warn("Request ${req.id} (${req.action}) failed: ${t::class.java.simpleName}: ${t.message}", t)
            MihonWorkerResponse(
                id = req.id,
                success = false,
                error = "${t::class.java.simpleName}: ${t.message}",
            )
        }
}
