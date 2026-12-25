package com.lagradost.player.impl.proxy

import com.lagradost.common.logging.AppLogger
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Base64

internal object ProxyRequestHandler {

    /** Retry-After is either delay seconds or an HTTP-date (RFC 9110). */
    private fun parseRetryAfterSeconds(value: String?): Long? {
        val raw = value?.trim().orEmpty()
        if (raw.isEmpty()) return null
        raw.toLongOrNull()?.let { return it }
        return runCatching {
            java.time.ZonedDateTime.parse(raw, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                .toInstant().epochSecond - java.time.Instant.now().epochSecond
        }.getOrNull()
    }

    suspend fun handleRequest(
        call: ApplicationCall,
        sessions: Map<String, LocalStreamProxy.ProxySession>,
        port: Int,
        getClientForSession: (LocalStreamProxy.ProxySession?) -> OkHttpClient,
        resolveEffectiveUserAgent: (String?, String?, String?) -> String,
        tracksListener: ProxyTracksListener?,
    ) {
        var stage = "request parsing"
        try {
            val sessionId = call.request.queryParameters["s"]
            val encodedUrl = call.request.queryParameters["u"]
            val isFlatVtt = call.request.queryParameters["flatvtt"] == "true"
            val action = call.request.queryParameters["action"]
            val rep = call.request.queryParameters["rep"]
            val clearKey = call.request.queryParameters["ck"]
            val kid = call.request.queryParameters["kid"]
            val k = call.request.queryParameters["k"]
            val encodedInit = call.request.queryParameters["init"]
            val initUrl = encodedInit?.let {
                try {
                    String(Base64.getUrlDecoder().decode(it), Charsets.UTF_8)
                } catch (e: Exception) {
                    AppLogger.d("Proxy:LocalStream", "Init URL decode note: ${e.message}")
                    null
                }
            }

            if (sessionId == null || encodedUrl == null) {
                call.respond(HttpStatusCode.NotFound)
                return
            }

            val url = String(Base64.getUrlDecoder().decode(encodedUrl), Charsets.UTF_8)
            val session = sessions[sessionId]

            if (session == null) {
                call.respond(HttpStatusCode.NotFound)
                return
            }

            stage = "cache lookup"
            val cachedDeferred = session.masterCache[url]
            if (cachedDeferred != null) {
                val cached = cachedDeferred.await()
                val available = if (cached?.reusable == true) true else session.masterCache.remove(url, cachedDeferred)
                if (available && cached != null && cached.bytes.isNotEmpty()) {
                    call.response.header("Content-Type", "application/vnd.apple.mpegurl")
                    call.respondBytes(cached.bytes, status = HttpStatusCode.OK)
                    return
                }
            }

            if (action == "init_decrypt" || action == "init") {
                val cached = ProxyPrefetchEngine.initSegmentCache[url]
                if (cached != null && System.currentTimeMillis() - cached.timestamp < ProxyPrefetchEngine.INIT_CACHE_TTL_MS) {
                    call.response.header("Content-Type", "video/mp4")
                    call.response.header("Accept-Ranges", "bytes")
                    call.respondBytes(cached.data, status = HttpStatusCode.OK)
                    return
                }
            }

            if (action == "decrypt") {
                val cacheKey = "${url}_${kid ?: ""}_${k ?: ""}"
                val cached = ProxyPrefetchEngine.decryptedSegmentCache[cacheKey]
                if (cached != null && System.currentTimeMillis() - cached.timestamp < ProxyPrefetchEngine.SEGMENT_CACHE_TTL_MS) {
                    call.response.header("Content-Type", "video/mp4")
                    call.response.header("Accept-Ranges", "bytes")
                    call.respondBytes(cached.data, status = HttpStatusCode.OK)
                    return
                }
            }

            if (action == "dash" && rep != null) {
                val cachedEntry = session.mpdCache[url]
                if (cachedEntry != null) {
                    val age = System.currentTimeMillis() - cachedEntry.timestamp
                    if (!cachedEntry.isDynamic || age < 1000L) {
                        val m3u8 = NativeMpdConverter().convertMediaPlaylist(cachedEntry.content, rep, port, sessionId, url, clearKey)
                        call.response.header("Content-Type", "application/vnd.apple.mpegurl")
                        call.respondBytes(m3u8.toByteArray(Charsets.UTF_8), status = HttpStatusCode.OK)
                        return
                    }
                }
            }

            stage = "local file lookup"
            // Local File Interception: bypass network stack for local subtitle paths
            val isLocalFilePath = (url.length >= 3 && url[1] == ':' && (url[2] == '\\' || url[2] == '/')) ||
                url.startsWith("/")
            if (isLocalFilePath) {
                val file = File(url)
                if (!file.exists() || !file.isFile) {
                    call.respond(HttpStatusCode.NotFound)
                    return
                }
                val ext = file.extension.lowercase()
                val contentType = when (ext) {
                    "srt" -> ContentType.parse("text/plain; charset=utf-8")
                    "vtt" -> ContentType.parse("text/vtt; charset=utf-8")
                    "ass", "ssa" -> ContentType.parse("text/plain; charset=utf-8")
                    else -> ContentType.Application.OctetStream
                }
                val bytes = withContext(Dispatchers.IO) {
                    file.readBytes()
                }
                call.respondBytes(bytes, contentType, HttpStatusCode.OK)
                return
            }

            stage = "upstream fetch"
            val mergedHeaders = session.headers.toMutableMap()
            val keysToRemove = mergedHeaders.keys.filter {
                it.equals("Accept-Encoding", ignoreCase = true) ||
                    it.equals("Host", ignoreCase = true)
            }
            keysToRemove.forEach { mergedHeaders.remove(it) }

            val parsedUri = try {
                URI(url)
            } catch (e: Exception) {
                AppLogger.d("Proxy:LocalStream", "Parsed URI note: ${e.message}")
                null
            }

            val sessionHost = try {
                val base = session.originalUrl
                    ?: session.headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value
                    ?: session.headers.entries.firstOrNull { it.key.equals("Origin", ignoreCase = true) }?.value
                if (base != null) URI(base).host?.lowercase() else null
            } catch (e: Exception) {
                AppLogger.d("Proxy:LocalStream", "Request session host note: ${e.message}")
                null
            }
            val requestHost = parsedUri?.host?.lowercase()
            val isCrossOrigin = sessionHost != null && requestHost != null &&
                !requestHost.equals(sessionHost, ignoreCase = true) &&
                !requestHost.endsWith(".$sessionHost", ignoreCase = true) &&
                !sessionHost.endsWith(".$requestHost", ignoreCase = true)

            if (isCrossOrigin) {
                val sessionOrigin = session.headers.entries.firstOrNull { it.key.equals("Origin", ignoreCase = true) }?.value
                    ?: if (sessionHost != null) "https://$sessionHost" else null
                if (sessionOrigin != null) {
                    mergedHeaders["Origin"] = sessionOrigin
                }
                val sessionReferer = session.headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value
                    ?: if (sessionHost != null) "https://$sessionHost/" else null
                if (sessionReferer != null) {
                    mergedHeaders["Referer"] = sessionReferer
                }
            }

            val path = (parsedUri?.path ?: url.substringBefore('?')).lowercase()
            val query = (parsedUri?.query ?: url.substringAfter('?', "")).lowercase()
            val isM3u8Url = path.endsWith(".m3u8") ||
                path.endsWith(".m3u") ||
                path.contains(".m3u8") ||
                path.contains("/playlist") ||
                path.contains("/manifest") ||
                query.contains(".m3u8") ||
                query.contains("format=m3u8") ||
                query.contains("type=m3u8")

            if (!isM3u8Url) {
                mergedHeaders["Accept-Encoding"] = "identity"
                call.request.headers["Range"]?.let {
                    mergedHeaders["Range"] = it
                }
            } else {
                mergedHeaders.remove("Accept-Encoding")
                mergedHeaders.keys.filter { it.equals("Range", ignoreCase = true) }.forEach { mergedHeaders.remove(it) }
            }

            // Honour the upstream cooldown instead of sending segments into a 429 storm.
            val cooldownUntil = requestHost?.let { session.upstreamCooldowns[it] } ?: 0L
            if (cooldownUntil > System.currentTimeMillis()) {
                val waitSeconds = (cooldownUntil - System.currentTimeMillis()) / 1000L + 1L
                AppLogger.d("Proxy:LocalStream", "Host $requestHost is cooling down after HTTP 429, answering 503 for ${waitSeconds}s: $url")
                call.response.header("Retry-After", waitSeconds.toString())
                call.respond(HttpStatusCode.ServiceUnavailable)
                return
            }

            val currentUa = mergedHeaders.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
            val effectiveUa = resolveEffectiveUserAgent(sessionHost, requestHost, currentUa)
            mergedHeaders.keys.filter { it.equals("User-Agent", ignoreCase = true) }.toList().forEach { mergedHeaders.remove(it) }
            mergedHeaders["User-Agent"] = effectiveUa
            val requestBuilder = Request.Builder().url(url).cacheControl(CacheControl.FORCE_NETWORK)
            mergedHeaders.forEach { (k, v) -> requestBuilder.safeHeader(k, v) }

            var response: okhttp3.Response? = null
            var lastError: Exception? = null
            val client = getClientForSession(session)
            val maxAttempts = if (isM3u8Url) 1 else 3
            for (attempt in 1..maxAttempts) {
                try {
                    response = client.newCall(requestBuilder.build()).await()
                    if (response.isSuccessful || response.code in 400..499) break
                } catch (e: Exception) {
                    lastError = e
                }
                if (attempt < maxAttempts) {
                    response?.body?.close()
                    delay(100L * attempt)
                }
            }

            val hasRangeHeader = mergedHeaders.keys.any { it.equals("Range", ignoreCase = true) }
            if (response != null && !response.isSuccessful && hasRangeHeader) {
                val code = response.code
                if (code == 403 || code == 400 || code == 416 || code == 405) {
                    AppLogger.w("Proxy:LocalStream", "Range request failed with HTTP $code, retrying WITHOUT Range header for URL: $url")
                    response.body?.close()
                    val retryHeaders = mergedHeaders.toMutableMap()
                    retryHeaders.keys.filter { it.equals("Range", ignoreCase = true) }.toList().forEach { retryHeaders.remove(it) }
                    val retryBuilder = Request.Builder().url(url).cacheControl(CacheControl.FORCE_NETWORK)
                    retryHeaders.forEach { (k, v) -> retryBuilder.safeHeader(k, v) }

                    var retryResponse: okhttp3.Response? = null
                    // A 403 is usually a real denial (missing cookie, expired signed URL): try once, not three times.
                    val retryAttempts = if (code == 403) 1 else 3
                    for (attempt in 1..retryAttempts) {
                        try {
                            retryResponse = client.newCall(retryBuilder.build()).await()
                            if (retryResponse.isSuccessful || retryResponse.code in 400..499) break
                        } catch (e: Exception) {
                            lastError = e
                        }
                        if (attempt < retryAttempts) {
                            retryResponse?.body?.close()
                            delay(200L * attempt)
                        }
                    }
                    if (retryResponse != null && retryResponse.isSuccessful) {
                        response = retryResponse
                    } else {
                        retryResponse?.body?.close()
                    }
                }
            }

            if (response == null) {
                AppLogger.e("Proxy:LocalStream", "Proxy Request Failed after $maxAttempts attempts! URL: $url Error: ${lastError?.message}")
                val status = if (lastError is SocketTimeoutException) HttpStatusCode.GatewayTimeout else HttpStatusCode.BadGateway
                call.respond(status)
                return
            }

            if (!response.isSuccessful) {
                AppLogger.e("Proxy:LocalStream", "Proxy Request Failed! Code: ${response.code} URL: $url")
                if (response.code == 403 || response.code == 429) {
                    val retryAfterSeconds = parseRetryAfterSeconds(response.header("Retry-After"))
                    // Key the cooldown by the host that answered: a redirect may land on another host.
                    LocalStreamProxy.recordUpstreamRejection(
                        sessionId,
                        response.code,
                        response.request.url.host.lowercase(),
                        retryAfterSeconds,
                    )
                }
                if (response.code == 416) response.header("Content-Range")?.let { call.response.header("Content-Range", it) }
                response.body?.close()
                call.respond(HttpStatusCode.fromValue(response.code))
                return
            }

            if (action == "init_decrypt") {
                stage = "initialization segment processing"
                val rawBytes = withContext(Dispatchers.IO) {
                    response.use { it.body.source().readByteArray() }
                }
                ProxyPrefetchEngine.rawInitSegmentCache[url] = InitCacheEntry(rawBytes, System.currentTimeMillis())
                val cleaned = StreamDecryptor.cleanInitSegment(rawBytes)
                ProxyPrefetchEngine.initSegmentCache[url] = InitCacheEntry(cleaned, System.currentTimeMillis())
                ProxyPrefetchEngine.cleanupSegmentCache()
                call.response.header("Content-Type", "video/mp4")
                call.response.header("Accept-Ranges", "bytes")
                call.respondBytes(cleaned, status = HttpStatusCode.OK)
                return
            }

            if (action == "decrypt") {
                stage = "media segment processing"
                val mediaBytes = withContext(Dispatchers.IO) {
                    response.use { it.body.source().readByteArray() }
                }

                var rawInitBytes: ByteArray? = null
                if (initUrl != null) {
                    rawInitBytes = ProxyPrefetchEngine.rawInitSegmentCache[initUrl]?.data
                    if (rawInitBytes == null) {
                        try {
                            val initReqBuilder = Request.Builder().url(initUrl)
                            mergedHeaders.forEach { (k, v) -> initReqBuilder.safeHeader(k, v) }
                            val fetchedRaw = client.newCall(initReqBuilder.build()).await().use { initResp ->
                                if (initResp.isSuccessful) initResp.body.source().readByteArray() else null
                            }
                            if (fetchedRaw != null && fetchedRaw.isNotEmpty()) {
                                rawInitBytes = fetchedRaw
                                ProxyPrefetchEngine.rawInitSegmentCache[initUrl] = InitCacheEntry(fetchedRaw, System.currentTimeMillis())
                                val cleaned = StreamDecryptor.cleanInitSegment(fetchedRaw)
                                ProxyPrefetchEngine.initSegmentCache[initUrl] = InitCacheEntry(cleaned, System.currentTimeMillis())
                                ProxyPrefetchEngine.cleanupSegmentCache()
                            }
                        } catch (e: Exception) {
                            AppLogger.w("Proxy:LocalStream", "Failed to fetch init segment: ${e.message}")
                        }
                    }
                }

                val decrypted = try {
                    StreamDecryptor.decryptMediaSegment(
                        mediaSegment = mediaBytes,
                        keyIdHex = kid ?: "",
                        keyHex = k ?: "",
                        initSegment = rawInitBytes,
                    )
                } catch (e: Exception) {
                    AppLogger.e("Proxy:LocalStream", "Decryption failed for $url: ${e.message}", e)
                    mediaBytes
                }

                val cacheKey = "${url}_${kid ?: ""}_${k ?: ""}"
                ProxyPrefetchEngine.decryptedSegmentCache[cacheKey] = SegmentCacheEntry(decrypted, System.currentTimeMillis())
                ProxyPrefetchEngine.cleanupSegmentCache()

                ProxyPrefetchEngine.prefetchNextSegments(
                    currentSegmentUrl = url,
                    initUrl = initUrl,
                    rawInitBytes = rawInitBytes,
                    kid = kid ?: "",
                    k = k ?: "",
                    session = session,
                    headers = mergedHeaders,
                    getClientForSession = getClientForSession,
                )

                call.response.header("Content-Type", "video/mp4")
                call.response.header("Accept-Ranges", "bytes")
                call.respondBytes(decrypted, status = HttpStatusCode.OK)
                return
            }

            if (action == "dash") {
                stage = "DASH playlist response"
                DashPlaylistResponse.respond(
                    call = call,
                    response = response,
                    session = session,
                    port = port,
                    sessionId = sessionId,
                    url = url,
                    representation = rep,
                    clearKey = clearKey,
                    tracksListener = tracksListener,
                )
                return
            }

            stage = "upstream body detection"
            val upstreamContentType = response.header("Content-Type") ?: ""
            val rawContentType = upstreamContentType.ifBlank { "application/octet-stream" }
            val isNonMediaType = rawContentType.contains("javascript", ignoreCase = true) ||
                rawContentType.contains("text/", ignoreCase = true) ||
                (rawContentType.contains("image/", ignoreCase = true) && !rawContentType.contains("mpegurl", ignoreCase = true))
            val contentTypeStr = if (isNonMediaType) "application/octet-stream" else rawContentType
            val isM3u8 = withContext(Dispatchers.IO) {
                try {
                    val s = response.body?.source()
                    if (s != null && s.request(1)) {
                        val peekLen = minOf(64L, s.buffer.size)
                        val peeked = s.peek().readUtf8(peekLen).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                        peeked.startsWith("#EXTM3U", ignoreCase = true) || peeked.startsWith("#EXT-X-", ignoreCase = true)
                    } else {
                        false
                    }
                } catch (e: Exception) {
                    false
                }
            }

            if (isM3u8) {
                stage = "HLS playlist response"
                val (m3u8Content, finalUrl) = withContext(Dispatchers.IO) {
                    response.use { it.body.source().readUtf8() to it.request.url.toString() }
                }

                if (isFlatVtt && HlsSubtitleFlattener.canFlatten(m3u8Content)) {
                    stage = "HLS subtitle response"
                    HlsSubtitleFlattener.respond(call, m3u8Content, finalUrl, session.headers, client)
                    return
                }

                val rewritten = HlsRewriter.rewriteM3u8(m3u8Content, finalUrl, sessionId, tracksListener)
                val bytes = rewritten.toByteArray(Charsets.UTF_8)

                if (HlsRewriter.classifyPlaylist(m3u8Content) == HlsRewriter.PlaylistKind.MASTER) {
                    session.masterCache[url] = kotlinx.coroutines.CompletableDeferred(
                        LocalStreamProxy.PrefetchedPlaylist(bytes, reusable = true),
                    )
                    ProxyPrefetchEngine.prefetchMasterRenditions(sessionId, session, m3u8Content, finalUrl, getClientForSession, resolveEffectiveUserAgent, tracksListener)
                }

                call.response.header("Content-Type", "application/vnd.apple.mpegurl")
                call.respondBytes(bytes, status = HttpStatusCode.OK)
                return
            } else {
                stage = "media transfer"
                val origRange = call.request.headers["Range"]
                val transferRange = StreamTransferEngine.resolveTransferRange(response, origRange)
                if (transferRange == null) {
                    val size = response.body?.contentLength() ?: -1L
                    response.close()
                    if (response.code == 200 && size >= 0) {
                        call.response.header("Content-Range", "bytes */$size")
                        call.respond(HttpStatusCode.fromValue(416))
                    } else {
                        call.respond(HttpStatusCode.BadGateway)
                    }
                    return
                }

                var detectedTsOffset = 0
                val lowerContentType = contentTypeStr.lowercase()
                val lowerUrlPath = url.substringBefore('?').lowercase()
                val isKnownNonTsExt = lowerUrlPath.endsWith(".mkv") ||
                    lowerUrlPath.endsWith(".mp4") ||
                    lowerUrlPath.endsWith(".webm") ||
                    lowerUrlPath.endsWith(".mov") ||
                    lowerUrlPath.endsWith(".m4v") ||
                    lowerUrlPath.endsWith(".avi") ||
                    lowerUrlPath.endsWith(".flv") ||
                    lowerUrlPath.endsWith(".m4s") ||
                    lowerUrlPath.endsWith(".aac") ||
                    lowerUrlPath.endsWith(".m4a") ||
                    lowerUrlPath.endsWith(".flac") ||
                    lowerUrlPath.endsWith(".mp3") ||
                    lowerUrlPath.endsWith(".opus") ||
                    lowerUrlPath.endsWith(".ogg")
                val upstreamLength = response.body?.contentLength() ?: -1L
                val mayBeTs = lowerContentType.contains("mp2t") ||
                    lowerContentType.contains("mpegts") ||
                    lowerUrlPath.endsWith(".ts") ||
                    (lowerContentType.contains("octet-stream") && !isKnownNonTsExt && upstreamLength <= 32L * 1024L * 1024L)
                if (origRange == null && response.code == 200 && mayBeTs) {
                    detectedTsOffset = withContext(Dispatchers.IO) {
                        try {
                            val peekSource = response.body?.source()?.peek()
                            if (peekSource != null) {
                                val peekBuf = ByteArray(32768)
                                val n = peekSource.read(peekBuf)
                                if (n > 188 * 3 && peekBuf[0] != 0x47.toByte()) {
                                    val offset = StreamTransferEngine.findTsSyncOffset(peekBuf, n)
                                    if (offset > 0) {
                                        AppLogger.i("Proxy:LocalStream", "Stripping $offset bytes of prepended header from segment: $url")
                                        offset
                                    } else {
                                        0
                                    }
                                } else {
                                    0
                                }
                            } else {
                                0
                            }
                        } catch (e: Exception) {
                            AppLogger.d("Proxy:LocalStream", "TS sync offset probe note: ${e.message}")
                            0
                        }
                    }
                }

                val contentLengthParam = transferRange.length?.let { maxOf(0L, it - detectedTsOffset) }

                val parsedContentType = try {
                    ContentType.parse(contentTypeStr)
                } catch (e: Exception) {
                    ContentType.Application.OctetStream
                }

                transferRange.contentRange?.let { call.response.header("Content-Range", it) }

                val acceptRanges = response.header("Accept-Ranges") ?: if (transferRange.status == 206) "bytes" else null
                acceptRanges?.let { call.response.header("Accept-Ranges", it) }

                StreamTransferEngine.transferStream(
                    call = call,
                    response = response,
                    parsedContentType = parsedContentType,
                    finalCode = transferRange.status,
                    contentLengthParam = contentLengthParam,
                    skipBytes = transferRange.skipBytes,
                    detectedTsOffset = detectedTsOffset,
                    url = url,
                    requestBuilder = requestBuilder,
                    client = client,
                    tracksListener = tracksListener,
                )
                return
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val isChannelClosed = e is io.ktor.utils.io.ClosedWriteChannelException ||
                e.cause is io.ktor.utils.io.ClosedWriteChannelException ||
                (e is java.io.IOException && e.message?.contains("Broken pipe", ignoreCase = true) == true)
            if (isChannelClosed) {
                AppLogger.d("Proxy:LocalStream", "Client disconnected from stream (normal player seek or exit)")
            } else {
                AppLogger.e("Proxy:LocalStream", "Failed during $stage (${e.javaClass.simpleName})")
                try {
                    call.respond(HttpStatusCode.InternalServerError)
                } catch (ex: Exception) {
                    AppLogger.e("Proxy:LocalStream", "Failed to send 500 status to client", ex)
                }
            }
        }
    }
}
