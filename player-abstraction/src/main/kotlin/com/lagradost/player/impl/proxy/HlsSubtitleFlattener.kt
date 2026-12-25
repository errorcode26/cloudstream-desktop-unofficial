package com.lagradost.player.impl.proxy

import com.lagradost.common.logging.AppLogger
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respondBytesWriter
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI

internal object HlsSubtitleFlattener {
    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    fun canFlatten(playlist: String): Boolean =
        !playlist.contains("#EXT-X-KEY") && !playlist.contains("#EXT-X-MAP")

    // Credentials are stripped per segment host so a same-site playlist cannot leak them to another host.
    internal fun buildSegmentHeaders(
        sessionHeaders: Map<String, String>,
        sessionHost: String?,
        segmentUrl: String,
    ): Map<String, String> {
        val headers = sessionHeaders.toMutableMap()
        headers.remove("Accept-Encoding")
        headers.remove("Host")
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            headers["User-Agent"] = DEFAULT_USER_AGENT
        }
        val segmentHost = try {
            URI(segmentUrl).host?.lowercase()
        } catch (_: Exception) {
            null
        }
        stripCrossOriginCredentials(headers, sessionHost, segmentHost)
        return headers
    }

    suspend fun respond(
        call: ApplicationCall,
        playlist: String,
        playlistUrl: String,
        sessionHost: String?,
        sessionHeaders: Map<String, String>,
        client: OkHttpClient,
    ) {
        call.response.header("Content-Type", "text/vtt")
        call.respondBytesWriter(status = HttpStatusCode.OK) {
            writeFully("WEBVTT\n\n".toByteArray(Charsets.UTF_8))
            val segmentUrls = playlist.lines()
                .filter { !it.startsWith("#") && it.trim().isNotEmpty() }
                .map { HlsRewriter.resolveUrl(playlistUrl, it.trim()) }

            for (batch in segmentUrls.chunked(16)) {
                val segments = coroutineScope {
                    val downloads = batch.map { url ->
                        val headers = buildSegmentHeaders(sessionHeaders, sessionHost, url)
                        async(Dispatchers.IO) { fetchSegment(url, headers, client) }
                    }
                    downloads.map { it.await() }
                }

                for (segment in segments) {
                    val cleaned = stripSegmentHeaderLines(segment)
                    if (cleaned.isEmpty()) continue
                    writeFully(cleaned.toByteArray(Charsets.UTF_8))
                }
                flush()
            }
        }
    }

    internal fun stripSegmentHeaderLines(segment: String): String {
        val normalized = segment.trimStart('\uFEFF').replace("\r\n", "\n").replace('\r', '\n')
        val keptBlocks = mutableListOf<String>()
        val currentBlock = mutableListOf<String>()

        fun flushBlock() {
            if (currentBlock.isEmpty()) return
            val hasCueTiming = currentBlock.any { it.contains("-->") }
            val trimmedLines = if (hasCueTiming) {
                currentBlock.dropWhile { line ->
                    val t = line.trim()
                    isWebVttHeaderLine(t) || t.startsWith("X-TIMESTAMP-MAP")
                }
            } else {
                val first = currentBlock.first().trim()
                val isMetadataBlock = isWebVttHeaderLine(first) ||
                    first.startsWith("X-TIMESTAMP-MAP") ||
                    first == "STYLE" ||
                    first == "REGION" ||
                    first == "NOTE" ||
                    first.startsWith("NOTE ") ||
                    first.startsWith("NOTE\t")
                if (isMetadataBlock) emptyList() else currentBlock.toList()
            }
            if (trimmedLines.isNotEmpty()) {
                keptBlocks.add(trimmedLines.joinToString("\n"))
            }
            currentBlock.clear()
        }

        for (line in normalized.lineSequence()) {
            if (line.trim().isEmpty()) {
                flushBlock()
            } else {
                currentBlock.add(line)
            }
        }
        flushBlock()
        return if (keptBlocks.isEmpty()) "" else keptBlocks.joinToString("\n\n") + "\n\n"
    }

    private fun isWebVttHeaderLine(trimmed: String): Boolean =
        trimmed == "WEBVTT" || trimmed.startsWith("WEBVTT ") || trimmed.startsWith("WEBVTT\t")

    private suspend fun fetchSegment(url: String, headers: Map<String, String>, client: OkHttpClient): String {
        val request = Request.Builder().url(url)
        headers.forEach { (name, value) -> request.safeHeader(name, value) }
        var failure = "empty response"
        for (attempt in 1..2) {
            try {
                client.newCall(request.build()).await().use { response ->
                    val content = response.body.source().readUtf8()
                    if (response.isSuccessful && content.isNotBlank()) return content
                    failure = if (response.isSuccessful) "empty response" else "HTTP ${response.code}"
                }
            } catch (e: Exception) {
                failure = e.javaClass.simpleName
                AppLogger.d("Proxy:HlsSubtitle", "Segment fetch attempt $attempt failed ($failure)")
            }
        }
        AppLogger.w("Proxy:HlsSubtitle", "Skipping subtitle segment after 2 fetch attempts ($failure)")
        return ""
    }
}
