package com.lagradost.player.impl.proxy

import com.lagradost.common.logging.AppLogger
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respondBytesWriter
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal object StreamTransferEngine {

    private val contentRangePattern = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
    private val requestRangePattern = Regex("""bytes=(\d*)-(\d*)""", RegexOption.IGNORE_CASE)

    data class TransferRange(val status: Int, val skipBytes: Long, val length: Long?, val contentRange: String?)

    private fun contentRangeBounds(value: String?): LongRange? {
        val match = value?.let(contentRangePattern::matchEntire) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        return if (end >= start) start..end else null
    }

    private fun requestedBounds(header: String, size: Long): LongRange? {
        if (size <= 0L) return null
        val match = requestRangePattern.matchEntire(header) ?: return null
        val first = match.groupValues[1]
        val last = match.groupValues[2]
        if (first.isEmpty()) {
            val suffix = last.toLongOrNull()?.takeIf { it > 0 } ?: return null
            return maxOf(0, size - suffix)..(size - 1)
        }
        val start = first.toLongOrNull() ?: return null
        val end = if (last.isEmpty()) size - 1 else minOf(last.toLongOrNull() ?: return null, size - 1)
        return if (start <= end) start..end else null
    }

    /** Describes the exact bytes promised to mpv, including range-ignorant origins. */
    fun resolveTransferRange(response: Response, requestedRange: String?): TransferRange? {
        val size = response.body?.contentLength()?.takeIf { it >= 0L }
        if (response.code == 206) {
            val contentRange = response.header("Content-Range") ?: return null
            val bounds = contentRangeBounds(contentRange) ?: return null
            val length = bounds.last - bounds.first + 1
            if (size != null && size != length) return null
            if (requestedRange != null) {
                val total = contentRange.substringAfterLast('/').toLongOrNull()
                val requested = if (total != null) requestedBounds(requestedRange, total) else null
                val requestMatch = requestRangePattern.matchEntire(requestedRange)
                val firstPart = requestMatch?.groupValues?.get(1).orEmpty()
                val lastPart = requestMatch?.groupValues?.get(2).orEmpty()
                val explicitStart = firstPart.toLongOrNull()
                val explicitEnd = if (firstPart.isNotEmpty()) lastPart.toLongOrNull() else null
                val suffixLength = if (firstPart.isEmpty()) lastPart.toLongOrNull() else null
                if ((total != null && (requested == null || requested.first != bounds.first || bounds.last > requested.last)) ||
                    (explicitStart != null && explicitStart != bounds.first) ||
                    (explicitEnd != null && bounds.last > explicitEnd) ||
                    (total == null && suffixLength != null && length > suffixLength)) return null
            }
            return TransferRange(206, 0L, length, contentRange)
        }
        if (response.code == 200 && requestedRange != null && size != null) {
            val bounds = requestedBounds(requestedRange, size) ?: return null
            return TransferRange(206, bounds.first, bounds.last - bounds.first + 1, "bytes ${bounds.first}-${bounds.last}/$size")
        }
        if (response.code == 200 && requestedRange != null && !requestedRange.equals("bytes=0-", ignoreCase = true)) return null
        return TransferRange(response.code, 0L, size, null)
    }

    fun findTsSyncOffset(buffer: ByteArray, length: Int): Int {
        val syncByte = 0x47.toByte()
        val packetSize = 188
        for (i in 0 until length - packetSize * 2) {
            if (buffer[i] == syncByte &&
                buffer[i + packetSize] == syncByte &&
                buffer[i + packetSize * 2] == syncByte
            ) {
                return i
            }
        }
        return 0
    }

    private sealed class TransferOutcome {
        data object Complete : TransferOutcome()
        data object ClientDisconnected : TransferOutcome()
        data class UpstreamInterrupted(val cause: Exception) : TransferOutcome()
    }

    suspend fun transferStream(
        call: ApplicationCall,
        response: Response,
        parsedContentType: ContentType,
        finalCode: Int,
        contentLengthParam: Long?,
        skipBytes: Long,
        detectedTsOffset: Int,
        url: String,
        requestBuilder: Request.Builder,
        client: OkHttpClient,
        tracksListener: ProxyTracksListener?,
    ) {
        var streamStarted = false
        try {
            call.respondBytesWriter(
                contentType = parsedContentType,
                status = HttpStatusCode.fromValue(finalCode),
                contentLength = contentLengthParam,
            ) {
                streamStarted = true
                var currentResponse: Response? = response
                var streamSource = currentResponse?.body?.source() ?: throw Exception("No body")

                val ktorChannel = this
                val totalSkip = skipBytes + detectedTsOffset
                val originalStart = contentRangeBounds(response.header("Content-Range"))?.first ?: 0L
                val firstByte = originalStart + totalSkip
                val expectedBytes = contentLengthParam ?: (response.body?.contentLength()?.takeIf { it >= 0L }?.minus(totalSkip))
                var bytesForwarded = 0L
                var lastResumeOffset = -1L
                var retriesWithoutProgress = 0
                val buffer = ByteArray(131072)
                var bytesSinceFlush = 0L

                try {
                    if (totalSkip > 0) withContext(Dispatchers.IO) { streamSource.skip(totalSkip) }
                    tracksListener?.onLoadingComplete()
                    while (true) {
                        val outcome = withContext(Dispatchers.IO) {
                            try {
                                while (true) {
                                    val remaining = expectedBytes?.minus(bytesForwarded)
                                    if (remaining != null && remaining <= 0) break
                                    val readLimit = minOf(buffer.size.toLong(), remaining ?: buffer.size.toLong()).toInt()
                                    val readBytes = try {
                                        streamSource.read(buffer, 0, readLimit)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        return@withContext TransferOutcome.UpstreamInterrupted(e)
                                    }
                                    if (readBytes == -1) {
                                        if (expectedBytes != null && bytesForwarded < expectedBytes) {
                                            AppLogger.w("Proxy:LocalStream", "Premature EOF from CDN for $url at $bytesForwarded/$expectedBytes bytes")
                                            return@withContext TransferOutcome.UpstreamInterrupted(
                                                java.io.EOFException("Premature EOF at $bytesForwarded/$expectedBytes bytes"),
                                            )
                                        }
                                        break
                                    }

                                    try {
                                        ktorChannel.writeFully(buffer, 0, readBytes)
                                        bytesForwarded += readBytes
                                        bytesSinceFlush += readBytes
                                        if (bytesSinceFlush >= 524288L) {
                                            ktorChannel.flush()
                                            bytesSinceFlush = 0L
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        val isDisconnect = e is io.ktor.utils.io.ClosedWriteChannelException || ktorChannel.isClosedForWrite
                                        if (isDisconnect) {
                                            AppLogger.d("Proxy:LocalStream", "Client disconnected from socket for $url at $bytesForwarded bytes")
                                        } else {
                                            AppLogger.w("Proxy:LocalStream", "Write to MPV socket failed for $url at $bytesForwarded bytes: ${e.javaClass.simpleName}: ${e.message}")
                                        }
                                        return@withContext TransferOutcome.ClientDisconnected
                                    }
                                }
                                try {
                                    ktorChannel.flush()
                                } catch (e: Exception) {
                                    AppLogger.d("Proxy:LocalStream", "Ktor channel flush after stream completion: ${e.message}")
                                }
                                TransferOutcome.Complete
                            } catch (e: CancellationException) {
                                throw e
                            }
                        }

                        when (outcome) {
                            TransferOutcome.Complete -> break
                            TransferOutcome.ClientDisconnected -> {
                                AppLogger.d("Proxy:LocalStream", "Client disconnected from socket: $url at $bytesForwarded/$expectedBytes bytes")
                                break
                            }
                            is TransferOutcome.UpstreamInterrupted -> {
                                val e = outcome.cause
                                if (ktorChannel.isClosedForWrite) {
                                    AppLogger.d("Proxy:LocalStream", "Client disconnected from socket: $url at $bytesForwarded/$expectedBytes bytes")
                                    break
                                }
                                AppLogger.w("Proxy:LocalStream", "Stream transfer interrupted: $url at $bytesForwarded/$expectedBytes bytes. Exception: ${e.message}")

                                if (expectedBytes != null && bytesForwarded >= expectedBytes) {
                                    break
                                }

                                AppLogger.w("Proxy:LocalStream", "CDN connection dropped mid-stream at $bytesForwarded/$expectedBytes bytes. Resuming transparently...")
                                withContext(Dispatchers.IO) {
                                    currentResponse?.body?.close()
                                }

                                // The resume offset is absolute in the original media, even
                                // when mpv's original request started at a nonzero range.
                                val nextByte = firstByte + bytesForwarded
                                if (nextByte == lastResumeOffset) {
                                    retriesWithoutProgress++
                                    if (retriesWithoutProgress >= 3) throw e
                                } else {
                                    lastResumeOffset = nextByte
                                    retriesWithoutProgress = 0
                                }
                                val lastByte = expectedBytes?.let { firstByte + it - 1 }?.toString().orEmpty()
                                val resumeBuilder = requestBuilder.build().newBuilder()
                                resumeBuilder.safeHeader("Range", "bytes=$nextByte-$lastByte")

                                var retrySuccess = false
                                for (attempt in 1..3) {
                                    try {
                                        val resp = client.newCall(resumeBuilder.build()).await()
                                        currentResponse = resp
                                        if (resp.code == 200 || (resp.code == 206 && contentRangeBounds(resp.header("Content-Range"))?.first == nextByte)) {
                                            streamSource = resp.body?.source() ?: throw Exception("No body")
                                            if (resp.code == 200 && nextByte > 0) {
                                                withContext(Dispatchers.IO) {
                                                    streamSource.skip(nextByte)
                                                }
                                            }
                                            retrySuccess = true
                                            break
                                        }
                                    } catch (retryEx: CancellationException) {
                                        throw retryEx
                                    } catch (_: Exception) {
                                        kotlinx.coroutines.delay(500L * attempt)
                                    }
                                    if (attempt < 3) {
                                        currentResponse?.body?.close()
                                    }
                                }

                                if (!retrySuccess && (currentResponse?.code in listOf(400, 403, 405, 416))) {
                                    withContext(Dispatchers.IO) {
                                        currentResponse?.body?.close()
                                    }
                                    val noRangeBuilder = requestBuilder.build().newBuilder()
                                    noRangeBuilder.removeHeader("Range")
                                    for (attempt in 1..2) {
                                        try {
                                            val fallbackResp = client.newCall(noRangeBuilder.build()).await()
                                            if (fallbackResp.code == 200) {
                                                currentResponse = fallbackResp
                                                streamSource = fallbackResp.body?.source() ?: throw Exception("No body")
                                                if (nextByte > 0) {
                                                    withContext(Dispatchers.IO) {
                                                        streamSource.skip(nextByte)
                                                    }
                                                }
                                                retrySuccess = true
                                                break
                                            } else {
                                                withContext(Dispatchers.IO) {
                                                    fallbackResp.body?.close()
                                                }
                                            }
                                        } catch (cancel: CancellationException) {
                                            throw cancel
                                        } catch (fallbackEx: Exception) {
                                            currentResponse?.close()
                                            AppLogger.d("Proxy:LocalStream", "No-range fallback retry $attempt failed for $url: ${fallbackEx.message}")
                                            kotlinx.coroutines.delay(300L * attempt)
                                        }
                                    }
                                }

                                if (!retrySuccess) {
                                    AppLogger.e("Proxy:LocalStream", "Failed to transparently resume CDN stream.")
                                    throw e
                                }
                            }
                        }
                    }
                } finally {
                    withContext(Dispatchers.IO) {
                        try {
                            currentResponse?.body?.close()
                        } catch (ignored: Exception) {
                            AppLogger.w("Proxy:LocalStream", "Failed to close response body: ${ignored.message}", ignored)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (!streamStarted) {
                withContext(Dispatchers.IO) {
                    try {
                        response.body?.close()
                    } catch (ignored: Exception) {
                        AppLogger.w("Proxy:LocalStream", "Failed to close response body on early error: ${ignored.message}", ignored)
                    }
                }
            }
            throw e
        }
    }
}
