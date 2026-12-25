package com.lagradost.cloudstream3.desktop.sandbox

import com.lagradost.cloudstream3.desktop.sandbox.host.ActiveLinkConsumer
import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxHostCallbackHandler
import com.lagradost.cloudstream3.desktop.repo.ExtensionRepositoryRegistrar
import com.lagradost.cloudstream3.desktop.sandbox.protocol.SerializableCookie
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerCallbackRequest
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerCallbackResponse
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerProtocolSerializer
import com.lagradost.cloudstream3.desktop.sandbox.worker.WorkerHostBridge
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.PluginSettingsSchemaRegistry
import com.lagradost.runtime.loader.ExtensionLoader
import com.sun.net.httpserver.HttpServer
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.BufferedWriter
import java.io.File
import java.io.StringWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class SandboxBridgeAndCallbackTest {

    private lateinit var tempDir: File
    private var prevDataDir: String? = null

    @BeforeEach
    fun setup() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        tempDir = Files.createTempDirectory("cs_sandbox_test_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
        PluginSettingsSchemaRegistry.schemas.remove("BridgeTest_")
        WorkerHostBridge.rpcWriter = null
        WorkerHostBridge.pendingCallbacks.clear()
    }

    @AfterEach
    fun teardown() {
        WorkerHostBridge.rpcWriter = null
        WorkerHostBridge.pendingCallbacks.clear()
        PluginSettingsSchemaRegistry.schemas.remove("BridgeTest_")
        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDir.deleteRecursively()
    }

    @Test
    fun `WorkerHostBridge returns null safely without writer and round-trips pending callback`() = runBlocking {
        assertNull(WorkerHostBridge.requestCloudflareSolve("https://example.invalid", "example.invalid"))

        val written = StringWriter()
        WorkerHostBridge.rpcWriter = BufferedWriter(written)

        val solveDeferred = CompletableDeferred<Any?>()
        val job = launch(Dispatchers.IO) {
            val res = WorkerHostBridge.requestCloudflareSolve(
                url = "https://example.invalid/challenge",
                host = "example.invalid",
                headers = mapOf("User-Agent" to "UA"),
            )
            solveDeferred.complete(res)
        }

        var callbackId: Long? = null
        repeat(50) {
            callbackId = WorkerHostBridge.pendingCallbacks.keys.firstOrNull()
            if (callbackId != null) return@repeat
            kotlinx.coroutines.delay(20)
        }
        val resolvedCallbackId = requireNotNull(callbackId)

        val pending = WorkerHostBridge.pendingCallbacks.remove(resolvedCallbackId)!!
        val wireResponse = WorkerProtocolSerializer.serializeCallbackResponse(
            WorkerCallbackResponse(
                callbackId = resolvedCallbackId,
                success = true,
                cookies = listOf(
                    SerializableCookie("cf_clearance", "host", "example.invalid", hostOnly = true),
                    SerializableCookie("cf_clearance", "domain", "example.invalid", path = "/challenge", hostOnly = false),
                ),
                userAgent = "SolvedUA/2.0",
            ),
        )
        pending.complete(WorkerProtocolSerializer.deserializeCallbackResponse(wireResponse))
        job.join()

        val result = solveDeferred.await() as com.lagradost.cloudstream3.desktop.sandbox.worker.HostSolveResult?
        assertNotNull(result)
        assertEquals("SolvedUA/2.0", result!!.userAgent)
        assertEquals(listOf(true, false), result.cookies.map { it.hostOnly })
        assertFalse(result.cookies.first().persistent)
        assertTrue(written.toString().contains("solveCloudflare"))
    }

    @Test
    fun `SandboxHostCallbackHandler enforces setting key allowlist SSRF guard and streams links`() = runBlocking {
        val pluginFile = File(tempDir, "DemoBridgePlugin.jar").apply { writeText("stub") }
        val consumers = ConcurrentHashMap<Long, ActiveLinkConsumer>()
        val emittedLinks = CopyOnWriteArrayList<String>()
        consumers[101L] = ActiveLinkConsumer(
            onLink = { emittedLinks.add(it.url) },
            onSubtitle = null,
        )

        val responses = CopyOnWriteArrayList<WorkerCallbackResponse>()
        val handler = SandboxHostCallbackHandler(
            activeLinkConsumers = consumers,
            loadedPluginPaths = setOf(pluginFile.absolutePath),
            sendCallbackResponse = { responses.add(it) },
        )

        val link = newExtractorLink("Src", "720p", "https://cdn.example.invalid/video.mp4", ExtractorLinkType.VIDEO)
        val linkJson = WorkerProtocolSerializer.mapper.writeValueAsString(link)
        handler.handleWorkerCallback(
            WorkerCallbackRequest(
                callbackId = 1L,
                action = WorkerCallbackRequest.ACTION_EMIT_LINK,
                requestId = 101L,
                linkJson = linkJson,
            ),
        )
        assertEquals(listOf("https://cdn.example.invalid/video.mp4"), emittedLinks)

        handler.handleWorkerCallback(
            WorkerCallbackRequest(
                callbackId = 2L,
                action = WorkerCallbackRequest.ACTION_SAVE_SETTING,
                key = "DemoBridgePlugin_quality",
                valueJson = "\"1080p\"",
                pluginPath = pluginFile.absolutePath,
            ),
        )
        assertEquals("1080p", DesktopDataStore.getKey<String>("DemoBridgePlugin_quality"))

        handler.handleWorkerCallback(
            WorkerCallbackRequest(
                callbackId = 3L,
                action = WorkerCallbackRequest.ACTION_REMOVE_SETTING,
                key = "DemoBridgePlugin_quality",
                pluginPath = pluginFile.absolutePath,
            ),
        )
        assertFalse(DesktopDataStore.containsKey("DemoBridgePlugin_quality"))

        handler.handleWorkerCallback(
            WorkerCallbackRequest(
                callbackId = 4L,
                action = WorkerCallbackRequest.ACTION_SAVE_SETTING,
                key = "unauthorized_other_key",
                valueJson = "\"hacked\"",
                pluginPath = pluginFile.absolutePath,
            ),
        )
        assertFalse(DesktopDataStore.containsKey("unauthorized_other_key"))

        handler.handleWorkerCallback(
            WorkerCallbackRequest(
                callbackId = 41L,
                action = WorkerCallbackRequest.ACTION_SAVE_SETTING,
                key = "OtherPlugin_quality",
                valueJson = "\"hacked\"",
                pluginPath = pluginFile.absolutePath,
            ),
        )
        assertFalse(DesktopDataStore.containsKey("OtherPlugin_quality"))

        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/secret") { ex ->
            val bytes = "secret".toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            handler.handleWorkerCallback(
                WorkerCallbackRequest(
                    callbackId = 5L,
                    action = WorkerCallbackRequest.ACTION_PROXY_FETCH,
                    url = "http://127.0.0.1:${server.address.port}/secret",
                ),
            )
            repeat(50) {
                if (responses.any { it.callbackId == 5L }) return@repeat
                kotlinx.coroutines.delay(20)
            }
            val ssrfResp = responses.firstOrNull { it.callbackId == 5L }
            assertNotNull(ssrfResp)
            assertFalse(ssrfResp!!.success)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `repository callback auto-registers valid URLs, strips fragments, deduplicates, and batches sync`() = runBlocking<Unit> {
        val savedRepos = mutableListOf<RepositoryData>()
        val syncedBatches = mutableListOf<List<String>>()
        val notifiedBatches = mutableListOf<List<String>>()
        val syncDone = CompletableDeferred<Unit>()
        val toastDone = CompletableDeferred<Unit>()
        val registrar = ExtensionRepositoryRegistrar(
            isBlocked = { url -> url.contains("blocked.invalid") },
            save = { repo ->
                if (savedRepos.any { it.url == repo.url }) {
                    false
                } else {
                    savedRepos.add(repo)
                    true
                }
            },
            syncBatch = { batch ->
                syncedBatches.add(batch.map { it.url })
                syncDone.complete(Unit)
            },
            notifySummary = { batch ->
                notifiedBatches.add(batch.map { it.name })
                toastDone.complete(Unit)
            },
        )
        val handler = SandboxHostCallbackHandler(ConcurrentHashMap(), emptySet(), {}, registrar::register)
        suspend fun addRepo(name: String?, url: String?, icon: String? = null) = handler.handleWorkerCallback(
            WorkerCallbackRequest(
                callbackId = 1L,
                action = WorkerCallbackRequest.ACTION_ADD_REPOSITORY,
                repoName = name,
                repoUrl = url,
                repoIcon = icon,
            ),
        )

        addRepo("Repo One", "https://example.invalid/one.json#frag", "https://example.invalid/icon.png")
        addRepo("Repo One Duplicate", "https://example.invalid/one.json", null)
        addRepo("Repo Two", "https://example.invalid/two.json", "https://blocked.invalid/bad-icon.png")
        addRepo("Blocked Repo", "https://blocked.invalid/repo.json", null)
        addRepo("Credentialed Repo", "https://user:pass@example.invalid/secret.json", null)
        addRepo("Invalid Scheme", "ftp://example.invalid/repo.json", null)

        assertEquals(
            listOf(
                RepositoryData("https://example.invalid/icon.png", "Repo One", "https://example.invalid/one.json"),
                RepositoryData(null, "Repo Two", "https://example.invalid/two.json"),
            ),
            savedRepos,
        )

        withTimeout(5_000L) {
            syncDone.await()
            toastDone.await()
        }
        assertEquals(
            listOf(listOf("https://example.invalid/one.json", "https://example.invalid/two.json")),
            syncedBatches,
        )
        assertEquals(listOf(listOf("Repo One", "Repo Two")), notifiedBatches)
    }

    @Test
    fun `worker cannot write desktop controls even when a setting schema exposes those names`() = runBlocking<Unit> {
        val handler = SandboxHostCallbackHandler(ConcurrentHashMap(), emptySet(), {})
        val hostKeys = listOf(DesktopDataStore.TRUSTED_PLUGINS_KEY, DesktopDataStore.PREF_ALLOW_CF_BYPASS)
        for (key in hostKeys) {
            PluginSettingsSchemaRegistry.register("BridgeTest_", key, "Boolean", false, isGlobal = true)
            handler.handleWorkerCallback(WorkerCallbackRequest(
                callbackId = 1L,
                action = WorkerCallbackRequest.ACTION_SAVE_SETTING,
                key = key,
                valueJson = "true",
            ))
            assertFalse(DesktopDataStore.containsKey(key))
        }
    }

    @Test
    fun `worker setting writes are scoped to the calling plugin`() = runBlocking<Unit> {
        val alpha = File(tempDir, "AlphaPlugin.jar").apply { writeText("stub") }
        val beta = File(tempDir, "BetaPlugin.jar").apply { writeText("stub") }
        val unknown = File(tempDir, "UnknownPlugin.jar").apply { writeText("stub") }
        val handler = SandboxHostCallbackHandler(
            activeLinkConsumers = ConcurrentHashMap(),
            loadedPluginPaths = setOf(alpha.absolutePath, beta.absolutePath),
            sendCallbackResponse = {},
        )

        // Alpha cannot write Beta's setting
        handler.handleWorkerCallback(
            WorkerCallbackRequest(
                callbackId = 1L,
                action = WorkerCallbackRequest.ACTION_SAVE_SETTING,
                key = "BetaPlugin_quality",
                valueJson = "\"4k\"",
                pluginPath = alpha.absolutePath,
            ),
        )
        assertFalse(DesktopDataStore.containsKey("BetaPlugin_quality"))

        // Missing or unloaded plugin identity is rejected
        handler.handleWorkerCallback(
            WorkerCallbackRequest(
                callbackId = 2L,
                action = WorkerCallbackRequest.ACTION_SAVE_SETTING,
                key = "AlphaPlugin_quality",
                valueJson = "\"4k\"",
                pluginPath = null,
            ),
        )
        assertFalse(DesktopDataStore.containsKey("AlphaPlugin_quality"))
        handler.handleWorkerCallback(
            WorkerCallbackRequest(
                callbackId = 3L,
                action = WorkerCallbackRequest.ACTION_SAVE_SETTING,
                key = "AlphaPlugin_quality",
                valueJson = "\"4k\"",
                pluginPath = unknown.absolutePath,
            ),
        )
        assertFalse(DesktopDataStore.containsKey("AlphaPlugin_quality"))

        // The owning plugin can write and remove its own key
        handler.handleWorkerCallback(
            WorkerCallbackRequest(
                callbackId = 4L,
                action = WorkerCallbackRequest.ACTION_SAVE_SETTING,
                key = "AlphaPlugin_quality",
                valueJson = "\"4k\"",
                pluginPath = alpha.absolutePath,
            ),
        )
        assertEquals("4k", DesktopDataStore.getKey<String>("AlphaPlugin_quality"))
        handler.handleWorkerCallback(
            WorkerCallbackRequest(
                callbackId = 5L,
                action = WorkerCallbackRequest.ACTION_REMOVE_SETTING,
                key = "AlphaPlugin_quality",
                pluginPath = beta.absolutePath,
            ),
        )
        assertEquals("4k", DesktopDataStore.getKey<String>("AlphaPlugin_quality"))
        handler.handleWorkerCallback(
            WorkerCallbackRequest(
                callbackId = 6L,
                action = WorkerCallbackRequest.ACTION_REMOVE_SETTING,
                key = "AlphaPlugin_quality",
                pluginPath = alpha.absolutePath,
            ),
        )
        assertFalse(DesktopDataStore.containsKey("AlphaPlugin_quality"))
    }

    @Test
    fun `filterRedirectHeaders retains credentials on same-origin and strips them cross-origin`() {
        val input = mapOf(
            "Host" to "origin.example",
            "Content-Length" to "12",
            "Authorization" to "Bearer token",
            "Proxy-Authorization" to "Basic abc",
            "Cookie" to "sid=xyz",
            "Accept" to "application/json",
            "User-Agent" to "UA",
        )

        val sameOrigin = SandboxHostCallbackHandler.filterRedirectHeaders(
            headers = input,
            initialUrl = "https://origin.example/v1/a",
            currentUrl = "https://origin.example:443/v2/b",
        )
        assertEquals(setOf("Authorization", "Proxy-Authorization", "Cookie", "Accept", "User-Agent"), sameOrigin.keys)

        val crossHost = SandboxHostCallbackHandler.filterRedirectHeaders(
            headers = input,
            initialUrl = "https://origin.example/v1/a",
            currentUrl = "https://other.example/steal",
        )
        assertEquals(setOf("Accept", "User-Agent"), crossHost.keys)

        val crossPort = SandboxHostCallbackHandler.filterRedirectHeaders(
            headers = input,
            initialUrl = "https://origin.example/v1/a",
            currentUrl = "https://origin.example:8443/other",
        )
        assertEquals(setOf("Accept", "User-Agent"), crossPort.keys)
    }

    @Test
    fun `withPluginContext propagates pluginPath across dispatcher switches`() = runBlocking {
        val out = StringWriter()
        WorkerHostBridge.rpcWriter = BufferedWriter(out)
        try {
            WorkerHostBridge.withPluginContext("/tmp/propagation-plugin.jar") {
                withContext(Dispatchers.Default) {
                    yield()
                    WorkerHostBridge.saveSetting("Propagation_key", "\"value\"")
                }
            }
            val line = out.toString()
            assertTrue(line.contains("\"pluginPath\":\"/tmp/propagation-plugin.jar\""), line)
        } finally {
            WorkerHostBridge.rpcWriter = null
        }
    }

    @Test
    fun `worker setting saves fall back to the calling plugin jar when context is empty`() = runBlocking {
        val fakeJar = File(tempDir, "FallbackPlugin.jar").apply { writeText("stub") }
        val loader = java.net.URLClassLoader(emptyArray(), null)
        ExtensionLoader.classLoaderToJar[loader] = fakeJar
        val out = StringWriter()
        WorkerHostBridge.rpcWriter = BufferedWriter(out)
        try {
            val proxy = java.lang.reflect.Proxy.newProxyInstance(loader, arrayOf(Runnable::class.java)) { _, method, _ ->
                if (method.name == "run") WorkerHostBridge.saveSetting("FallbackPlugin_key", "\"value\"")
                null
            }
            (proxy as Runnable).run()
            val line = out.toString()
            assertTrue(line.contains("FallbackPlugin.jar"), line)
            assertTrue(line.contains("FallbackPlugin_key"), line)
        } finally {
            WorkerHostBridge.rpcWriter = null
            ExtensionLoader.classLoaderToJar.remove(loader)
        }
    }
}
