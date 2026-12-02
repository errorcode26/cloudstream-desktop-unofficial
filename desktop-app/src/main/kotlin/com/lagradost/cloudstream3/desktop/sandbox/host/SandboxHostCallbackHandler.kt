package com.lagradost.cloudstream3.desktop.sandbox.host

import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerCallbackRequest
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerCallbackResponse
import com.lagradost.cloudstream3.desktop.sandbox.protocol.WorkerProtocolSerializer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import org.slf4j.LoggerFactory
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class ActiveLinkConsumer(
    val onLink: ((com.lagradost.cloudstream3.utils.ExtractorLink) -> Unit)?,
    val onSubtitle: ((com.lagradost.cloudstream3.SubtitleFile) -> Unit)?,
)

class SandboxHostCallbackHandler(
    private val scope: CoroutineScope,
    private val activeLinkConsumers: ConcurrentHashMap<Long, ActiveLinkConsumer>,
    private val loadedPluginPaths: Set<String>,
    private val sendCallbackResponse: (WorkerCallbackResponse) -> Unit,
) {
    companion object {
        internal fun filterRedirectHeaders(
            headers: Map<String, String>,
            initialUrl: String,
            currentUrl: String,
        ): Map<String, String> {
            val origin = initialUrl.toHttpUrlOrNull()
            val target = currentUrl.toHttpUrlOrNull()
            val sameOrigin = origin != null && target != null &&
                origin.scheme == target.scheme &&
                origin.host.equals(target.host, ignoreCase = true) &&
                origin.port == target.port
            return headers.filterKeys { key ->
                val lower = key.lowercase()
                if (lower == "content-length" || lower == "host") return@filterKeys false
                sameOrigin || (lower != "authorization" && lower != "proxy-authorization" && lower != "cookie")
            }
        }
    }

    private val logger = LoggerFactory.getLogger(SandboxHostCallbackHandler::class.java)

    private val proxyClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    private val lastSolveAttempts = LinkedHashMap<String, Long>()
    private var repoCatalogSyncJob: Job? = null

    @Synchronized
    private fun reserveSolve(host: String): Boolean {
        val now = System.nanoTime()
        val window = java.util.concurrent.TimeUnit.SECONDS.toNanos(3)
        lastSolveAttempts.entries.removeIf { now - it.value >= window }
        if (host in lastSolveAttempts || lastSolveAttempts.size >= 256) return false
        lastSolveAttempts[host] = now
        return true
    }

    @Synchronized
    private fun scheduleBridgedCatalogSync() {
        repoCatalogSyncJob?.cancel()
        repoCatalogSyncJob = scope.launch(Dispatchers.IO) {
            delay(3500L)
            try {
                com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.rebuildRemotePluginCatalog()
                com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.incrementSyncGeneration()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error("Debounced catalog sync failed on host", e)
            }
        }
    }

    private fun isSettingKeyAllowed(key: String): Boolean {
        if (SandboxSecurityPolicy.PROTECTED_HOST_KEYS.any { key.equals(it, ignoreCase = true) }) {
            logger.error("Rejected unauthorized worker write to protected host key: $key")
            return false
        }

        val validPrefixes = loadedPluginPaths.mapNotNull { path ->
            val f = File(path)
            val m = com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.readPluginManifest(f)
            val id = m?.get("internalName")?.toString()?.takeIf { it.isNotBlank() }
                ?: m?.get("name")?.toString()?.takeIf { it.isNotBlank() }
                ?: f.nameWithoutExtension
            val clean = id.trim().replace(Regex("[^a-zA-Z0-9_]"), "_").trim('_')
            if (clean.length >= 3) "${clean}_" else null
        }.toSet()

        return (key.startsWith("cf_silenced_") && key.length > "cf_silenced_".length) ||
            validPrefixes.any { p -> key.startsWith(p) && key.length > p.length } ||
            com.lagradost.common.storage.PluginSettingsSchemaRegistry.schemas.values.flatMap { it.values }.any { it.storageKey == key }
    }

    suspend fun handleWorkerCallback(cbReq: WorkerCallbackRequest) {
        if (cbReq.action == WorkerCallbackRequest.ACTION_EMIT_LINK) {
            val reqId = cbReq.requestId ?: return
            val linkJson = cbReq.linkJson ?: return
            val consumer = activeLinkConsumers[reqId] ?: return
            try {
                val link = WorkerProtocolSerializer.mapper.readValue(linkJson, com.lagradost.cloudstream3.utils.ExtractorLink::class.java)
                if (link != null) {
                    consumer.onLink?.invoke(link)
                }
            } catch (e: Throwable) {
                logger.warn("Failed to deserialize streamed ExtractorLink: ${e.message}")
            }
            return
        }

        if (cbReq.action == WorkerCallbackRequest.ACTION_ADD_REPOSITORY) {
            val url = cbReq.repoUrl?.trim() ?: return
            if (url.isBlank() || SandboxSecurityPolicy.isBlockedOrPrivateUrl(url)) {
                logger.warn("Rejected worker repository callback targeting a private or invalid URL: $url")
                return
            }
            val rawName = cbReq.repoName?.trim()
            if (rawName.isNullOrBlank() || rawName.equals("No name", ignoreCase = true)) {
                logger.warn("Rejected worker repository callback with unparsed or empty repository name: '$rawName' ($url)")
                return
            }
            val name = rawName
            val icon = cbReq.repoIcon
            val normalized = com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData(iconUrl = icon, name = name, url = url)
            logger.info("Host handling ACTION_ADD_REPOSITORY from worker for: $name ($url)")
            withContext(Dispatchers.IO) {
                try {
                    val isNew = com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.saveRepository(normalized)
                    if (isNew) {
                        logger.info("Host saved newly bridged repository: $name. Scheduling debounced sync...")
                        com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.incrementSyncGeneration()
                        scheduleBridgedCatalogSync()
                    }
                } catch (t: Throwable) {
                    logger.warn("Host failed to save bridged repository $name: ${t.message}")
                }
            }
            return
        }

        if (cbReq.action == WorkerCallbackRequest.ACTION_EMIT_SUBTITLE) {
            val reqId = cbReq.requestId ?: return
            val subJson = cbReq.subtitleJson ?: return
            val consumer = activeLinkConsumers[reqId] ?: return
            try {
                val sub = WorkerProtocolSerializer.mapper.readValue(subJson, com.lagradost.cloudstream3.SubtitleFile::class.java)
                if (sub != null) {
                    consumer.onSubtitle?.invoke(sub)
                }
            } catch (e: Throwable) {
                logger.warn("Failed to deserialize streamed SubtitleFile: ${e.message}")
            }
            return
        }

        if (cbReq.action == WorkerCallbackRequest.ACTION_SAVE_SETTING) {
            val key = cbReq.key ?: return
            val valueJson = cbReq.valueJson ?: return
            if (isSettingKeyAllowed(key)) {
                com.lagradost.common.storage.DesktopDataStore.setRawJson(key, valueJson)
            } else {
                logger.warn("Rejected unauthorized worker setting write to key: $key")
            }
            return
        }

        if (cbReq.action == WorkerCallbackRequest.ACTION_REMOVE_SETTING) {
            val key = cbReq.key ?: return
            if (isSettingKeyAllowed(key)) {
                com.lagradost.common.storage.DesktopDataStore.removeKey(key)
            } else {
                logger.warn("Rejected unauthorized worker setting delete for key: $key")
            }
            return
        }

        if (cbReq.action == WorkerCallbackRequest.ACTION_PROXY_FETCH) {
            val url = cbReq.url ?: return
            val headers = cbReq.headers ?: emptyMap()
            val method = cbReq.method ?: "GET"
            val body = cbReq.body

            if (SandboxSecurityPolicy.isBlockedOrPrivateUrl(url)) {
                logger.warn("Rejected unauthorized SSRF/private proxy fetch callback to: $url")
                sendCallbackResponse(
                    WorkerCallbackResponse(
                        callbackId = cbReq.callbackId,
                        success = false,
                        statusCode = 403,
                        error = "SSRF blocked: Requests to loopback, private LAN, or invalid network destinations are permanently forbidden."
                    )
                )
                return
            }

            logger.info("Handling browser proxy fetch callback from sandboxed worker for $url")
            val (statusCode, contentType, respBody, err) = withContext(Dispatchers.IO) {
                try {
                    val initialHost = try { java.net.URI(url).host?.lowercase()?.trim() } catch (_: Throwable) { null }
                    val pinnedAddresses = if (initialHost != null) {
                        try {
                            java.net.InetAddress.getAllByName(initialHost).filter { a ->
                                !a.isLoopbackAddress && !a.isSiteLocalAddress && !a.isLinkLocalAddress && !a.isAnyLocalAddress && !SandboxSecurityPolicy.isCarrierGradeNat(a) && !SandboxSecurityPolicy.isIpv6UniqueLocal(addr = a)
                            }
                        } catch (_: Throwable) { emptyList() }
                    } else emptyList()

                    if (initialHost != null && pinnedAddresses.isEmpty()) {
                        return@withContext listOf(403, "text/plain", "", "SSRF blocked: resolved addresses are all private or unavailable")
                    }

                    // Strict pinned DNS resolver to prevent DNS rebinding TOCTOU
                    val pinnedDns = okhttp3.Dns { hostname ->
                        if (initialHost != null && hostname.equals(initialHost, ignoreCase = true)) {
                            pinnedAddresses
                        } else {
                            val resolved = java.net.InetAddress.getAllByName(hostname).filter { a ->
                                !a.isLoopbackAddress && !a.isSiteLocalAddress && !a.isLinkLocalAddress && !a.isAnyLocalAddress && !SandboxSecurityPolicy.isCarrierGradeNat(a) && !SandboxSecurityPolicy.isIpv6UniqueLocal(addr = a)
                            }
                            if (resolved.isEmpty()) {
                                throw java.net.UnknownHostException("SSRF blocked: Host $hostname resolved to private or invalid address")
                            }
                            resolved
                        }
                    }

                    val fetchClient = proxyClient.newBuilder()
                        .dns(pinnedDns)
                        .build()

                    var currentUrl = url
                    var redirectCount = 0
                    var finalCode = 500
                    var finalContentType = "text/plain"
                    var finalBody = ""

                    while (redirectCount <= 5) {
                        if (SandboxSecurityPolicy.isBlockedOrPrivateUrl(currentUrl)) {
                            return@withContext listOf(403, "text/plain", "", "SSRF blocked on redirect hop to: $currentUrl")
                        }

                        val reqBuilder = okhttp3.Request.Builder().url(currentUrl)
                        val reqBody = if (redirectCount == 0) body?.toRequestBody(null) else null
                        val reqMethod = if (redirectCount == 0) method else "GET"
                        if (reqMethod.equals("POST", ignoreCase = true) || reqMethod.equals("PUT", ignoreCase = true)) {
                            reqBuilder.method(reqMethod, reqBody ?: ByteArray(0).toRequestBody(null))
                        } else {
                            reqBuilder.method(reqMethod, null)
                        }
                        filterRedirectHeaders(headers, initialUrl = url, currentUrl = currentUrl).forEach { (k, v) ->
                            reqBuilder.header(k, v)
                        }
                        val okReq = reqBuilder.build()
                        val response = fetchClient.newCall(okReq).readSandboxResponse()

                        val loc = response.redirect
                        if (loc != null) {
                            if (loc.isBlank()) {
                                return@withContext listOf(502, "text/plain", "", "Redirect without Location header")
                            }
                            val resolvedLocation = try {
                                java.net.URI(currentUrl).resolve(loc).toASCIIString()
                            } catch (_: Throwable) {
                                return@withContext listOf(400, "text/plain", "", "Invalid redirect location: $loc")
                            }
                            currentUrl = resolvedLocation
                            redirectCount++
                        } else {
                            finalCode = response.code
                            finalContentType = response.contentType
                            finalBody = response.body
                            break
                        }
                    }

                    if (redirectCount > 5) {
                        listOf(508, "text/plain", "", "Too many redirects")
                    } else {
                        listOf(finalCode, finalContentType, finalBody, null)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SandboxSizeLimit) {
                    listOf(413, "text/plain", "", e.message)
                } catch (t: Exception) {
                    listOf(500, "text/plain", "", t.message)
                }
            }

            val cbResp = WorkerCallbackResponse(
                callbackId = cbReq.callbackId,
                success = (statusCode as Int) in 200..299,
                statusCode = statusCode,
                contentType = contentType as String?,
                body = respBody as String?,
                error = err as String?
            )
            sendCallbackResponse(cbResp)
            return
        }

        if (cbReq.action == WorkerCallbackRequest.ACTION_SOLVE_CLOUDFLARE) {
            val target = verificationTarget(cbReq.url, cbReq.host)
            if (target == null || SandboxSecurityPolicy.isBlockedOrPrivateUrl(target.toString())) {
                logger.warn("Rejected invalid or private sandbox verification target")
                sendCallbackResponse(
                    WorkerCallbackResponse(
                        callbackId = cbReq.callbackId,
                        success = false,
                        error = "Invalid or private verification target."
                    )
                )
                return
            }

            val host = target.host
            if (!reserveSolve(host)) {
                logger.warn("Throttling excessive Cloudflare solve callback requests for host: $host")
                sendCallbackResponse(
                    WorkerCallbackResponse(
                        callbackId = cbReq.callbackId,
                        success = false,
                        error = "Throttled: solve request too frequent"
                    )
                )
                return
            }

            if (com.lagradost.cloudstream3.desktop.init.PluginWarmupState.progress.value.isWarmingUp) {
                logger.warn("Suppressing interactive Cloudflare verification modal for $host during background warmup.")
                sendCallbackResponse(
                    WorkerCallbackResponse(
                        callbackId = cbReq.callbackId,
                        success = false,
                        error = "Suppressed during background warmup"
                    )
                )
                return
            }

            val isBypassAllowed = com.lagradost.common.storage.DesktopDataStore.getKey<Boolean>(
                com.lagradost.common.storage.DesktopDataStore.PREF_ALLOW_CF_BYPASS
            ) ?: false
            if (!isBypassAllowed) {
                logger.info("Cloudflare solver skipped for host $host: Disabled in Settings.")
                sendCallbackResponse(
                    WorkerCallbackResponse(
                        callbackId = cbReq.callbackId,
                        success = false,
                        error = "Cloudflare solver is disabled by user in Settings."
                    )
                )
                return
            }

            logger.info("Handling Cloudflare solve callback from sandboxed worker for host: $host")
            val response = try {
                withContext(Dispatchers.IO) {
                    solveForWorker(cbReq.callbackId, target, cbReq.headers.orEmpty())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn("Sandbox verification failed for {} ({})", host, e.javaClass.simpleName)
                WorkerCallbackResponse(cbReq.callbackId, success = false, error = "Verification failed.")
            }
            sendCallbackResponse(response)
        }
    }
}
