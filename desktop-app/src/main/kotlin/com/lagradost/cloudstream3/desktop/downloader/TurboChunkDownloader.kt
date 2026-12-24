package com.lagradost.cloudstream3.desktop.downloader

import com.lagradost.cloudstream3.desktop.utils.replaceFileAtomically
import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

typealias TurboChunkDownloader = DirectStreamDownloader

/**
 * Direct byte-range stream downloader for static files and local TorrServer endpoints.
 */
class DirectStreamDownloader(
    private val maxWorkers: Int = 8,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
) {
    private enum class ParallelOutcome { COMPLETED, FAILED, RANGE_UNSUPPORTED }

    data class ProbeResult(
        val totalBytes: Long,
        val supportsRange: Boolean,
        val contentType: String?,
    )

    suspend fun probe(url: String, headers: Map<String, String>): ProbeResult = withContext(Dispatchers.IO) {
        try {
            val reqBuilder = Request.Builder().url(url)
            headers.forEach { (k, v) -> reqBuilder.addHeader(k, v) }
            reqBuilder.addHeader("Range", "bytes=0-0")

            client.newCall(reqBuilder.build()).execute().use { res ->
                val contentRange = res.header("Content-Range")
                val contentLength = res.header("Content-Length")?.toLongOrNull() ?: 0L

                val totalBytes = if (!contentRange.isNullOrBlank() && contentRange.contains("/")) {
                    contentRange.substringAfter("/").toLongOrNull() ?: contentLength
                } else {
                    contentLength
                }

                val supportsRange = res.code == 206
                ProbeResult(
                    totalBytes = totalBytes,
                    supportsRange = supportsRange && totalBytes > 1_000_000L,
                    contentType = res.header("Content-Type"),
                )
            }
        } catch (e: Exception) {
            AppLogger.w("Probe failed: ${e.message}")
            ProbeResult(0L, false, null)
        }
    }

    suspend fun download(
        url: String,
        headers: Map<String, String>,
        destinationFile: File,
        tempPartFile: File,
        totalBytesEstimated: Long,
        onProgress: (downloadedBytes: Long, totalBytes: Long, speedBytesSec: Long) -> Unit,
        isCancelled: () -> Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val probe = probe(url, headers)
        val totalBytes = if (probe.totalBytes > 0L) probe.totalBytes else totalBytesEstimated

        destinationFile.parentFile?.mkdirs()
        tempPartFile.parentFile?.mkdirs()

        val speedTracker = SpeedTracker()

        val downloadOk = if (probe.supportsRange && totalBytes > 5_000_000L) {
            AppLogger.i("Starting parallel $maxWorkers-connection download for ${totalBytes / 1024 / 1024} MB ($url)")
            when (downloadParallel(
                url = url,
                headers = headers,
                tempFile = tempPartFile,
                totalBytes = totalBytes,
                numWorkers = maxWorkers,
                speedTracker = speedTracker,
                onProgress = onProgress,
                isCancelled = isCancelled,
            )) {
                ParallelOutcome.COMPLETED -> true
                ParallelOutcome.FAILED -> false
                ParallelOutcome.RANGE_UNSUPPORTED -> {
                    AppLogger.i("Server ignored range requests during parallel download; falling back to single stream")
                    tempPartFile.delete()
                    File(tempPartFile.parentFile, "${tempPartFile.name}.download.meta").delete()
                    File(tempPartFile.parentFile, "${tempPartFile.name}.offsets").delete()
                    downloadSingleStream(
                        url = url,
                        headers = headers,
                        tempFile = tempPartFile,
                        totalBytes = totalBytes,
                        speedTracker = speedTracker,
                        onProgress = onProgress,
                        isCancelled = isCancelled,
                    )
                }
            }
        } else {
            AppLogger.i("Server does not support range requests. Downloading progressive stream ($url)")
            downloadSingleStream(
                url = url,
                headers = headers,
                tempFile = tempPartFile,
                totalBytes = totalBytes,
                speedTracker = speedTracker,
                onProgress = onProgress,
                isCancelled = isCancelled,
            )
        }

        if (isCancelled() || !downloadOk) {
            return@withContext false
        }

        if (tempPartFile.exists() && tempPartFile.length() > 0L) {
            AppLogger.i("Download writing completed -> ${tempPartFile.absolutePath} (${tempPartFile.length() / 1024 / 1024} MB)")
            true
        } else {
            false
        }
    }

    private suspend fun downloadParallel(
        url: String,
        headers: Map<String, String>,
        tempFile: File,
        totalBytes: Long,
        numWorkers: Int,
        speedTracker: SpeedTracker,
        onProgress: (Long, Long, Long) -> Unit,
        isCancelled: () -> Boolean,
    ): ParallelOutcome = coroutineScope {
        // Clean up any legacy chunk directory from older versions
        val legacyChunkDir = File(tempFile.parentFile, "${tempFile.name}.chunks")
        if (legacyChunkDir.exists()) {
            legacyChunkDir.deleteRecursively()
        }

        val stateFile = File(tempFile.parentFile, "${tempFile.name}.download.meta")
        val legacyStateFile = File(tempFile.parentFile, "${tempFile.name}.offsets")
        val chunkSize = (totalBytes + numWorkers - 1) / numWorkers

        // Ensure destination parent exists
        tempFile.parentFile?.mkdirs()

        // Write resume metadata before pre-allocation so a sparse pre-allocated file is never mistaken for complete.
        if (!stateFile.exists() && !legacyStateFile.exists()) {
            try {
                stateFile.writeText(buildString {
                    appendLine("TOTAL:$totalBytes")
                    appendLine("WORKERS:$numWorkers")
                    for (i in 0 until numWorkers) appendLine("$i:0")
                })
            } catch (e: Exception) {
                AppLogger.w("Failed to initialize download state: ${e.message}")
            }
        }

        // Pre-allocate file directly to exact length using RandomAccessFile to ensure physical expansion
        try {
            if (!tempFile.exists() || tempFile.length() < totalBytes) {
                java.io.RandomAccessFile(tempFile, "rw").use { raf ->
                    raf.setLength(totalBytes)
                }
            }
        } catch (e: Exception) {
            AppLogger.w("File pre-allocation via RandomAccessFile failed: ${e.message}")
        }

        val channel = FileChannel.open(
            tempFile.toPath(),
            StandardOpenOption.CREATE,
            StandardOpenOption.READ,
            StandardOpenOption.WRITE,
        )

        // Restore worker progress from state file if resuming
        val workerProgress = Array(numWorkers) { AtomicLong(0L) }
        val activeMetaFile = if (stateFile.exists()) {
            stateFile
        } else if (legacyStateFile.exists()) {
            legacyStateFile
        } else {
            null
        }
        if (activeMetaFile != null && tempFile.exists() && tempFile.length() >= totalBytes) {
            try {
                activeMetaFile.readLines().forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("TOTAL:") || trimmed.startsWith("WORKERS:")) {
                        // Header metadata
                        return@forEach
                    }
                    val parts = trimmed.split(":")
                    if (parts.size == 2) {
                        val idx = parts[0].toIntOrNull()
                        val bytes = parts[1].toLongOrNull()
                        if (idx != null && bytes != null && idx in 0 until numWorkers) {
                            val startByte = idx * chunkSize
                            val endByte = ((idx + 1) * chunkSize - 1).coerceAtMost(totalBytes - 1)
                            val expectedLength = (endByte - startByte + 1).coerceAtLeast(0L)
                            workerProgress[idx].set(bytes.coerceIn(0L, expectedLength))
                        }
                    }
                }
            } catch (e: Exception) {
                AppLogger.w("Failed to read download state: ${e.message}")
            }
        }

        val initialBytes = (0 until numWorkers).sumOf { workerProgress[it].get() }
        val downloadedTotal = AtomicLong(initialBytes)
        val hasError = AtomicBoolean(false)
        val rangeUnsupported = AtomicBoolean(false)
        val lastStateSaveTime = AtomicLong(System.currentTimeMillis())

        onProgress(initialBytes.coerceAtMost(totalBytes), totalBytes, 0L)

        val saveState = {
            try {
                val tmpStateFile = File(tempFile.parentFile, "${stateFile.name}.tmp")
                val lines = buildString {
                    appendLine("TOTAL:$totalBytes")
                    appendLine("WORKERS:$numWorkers")
                    for (i in 0 until numWorkers) {
                        appendLine("$i:${workerProgress[i].get()}")
                    }
                }
                tmpStateFile.writeText(lines)
                if (tmpStateFile.exists()) {
                    replaceFileAtomically(tmpStateFile, stateFile)
                }
            } catch (e: Exception) {
                AppLogger.w("Failed to save download state: ${e.message}")
            }
        }

        val workers = (0 until numWorkers).map { workerIdx ->
            val startByte = workerIdx * chunkSize
            val endByte = ((workerIdx + 1) * chunkSize - 1).coerceAtMost(totalBytes - 1)
            val expectedChunkLength = (endByte - startByte + 1).coerceAtLeast(0L)

            launch(Dispatchers.IO) {
                if (startByte > endByte || isCancelled() || hasError.get()) return@launch

                val alreadyDownloaded = workerProgress[workerIdx].get()
                if (alreadyDownloaded >= expectedChunkLength) {
                    return@launch
                }

                var attempts = 0
                val maxAttempts = 5
                while (attempts < maxAttempts && !isCancelled() && !hasError.get() && !rangeUnsupported.get()) {
                    val currentOffset = workerProgress[workerIdx].get()
                    val requestStartByte = startByte + currentOffset
                    if (requestStartByte > endByte) {
                        break
                    }

                    try {
                        val reqBuilder = Request.Builder().url(url)
                        headers.forEach { (k, v) -> reqBuilder.addHeader(k, v) }
                        reqBuilder.addHeader("Range", "bytes=$requestStartByte-$endByte")

                        client.newCall(reqBuilder.build()).execute().use { response ->
                            if (response.code == 200) {
                                rangeUnsupported.set(true)
                                return@use
                            }
                            if (response.code != 206) {
                                throw IllegalStateException("Thread $workerIdx HTTP ${response.code}")
                            }
                            val contentRange = response.header("Content-Range")?.trim()?.lowercase()
                            val rangeStart = contentRange
                                ?.takeIf { it.startsWith("bytes ") }
                                ?.substringAfter(' ')
                                ?.substringBefore('-')
                                ?.toLongOrNull()
                            if (rangeStart != requestStartByte) {
                                throw IllegalStateException("Thread $workerIdx invalid Content-Range: $contentRange")
                            }

                            val body = response.body
                            val buffer = ByteArray(64 * 1024)
                            val byteBuffer = ByteBuffer.wrap(buffer)
                            var writePos = requestStartByte

                            body.byteStream().use { input ->
                                while (!isCancelled() && !hasError.get() && !rangeUnsupported.get()) {
                                    val read = input.read(buffer)
                                    if (read <= 0) break
                                    val remaining = endByte - writePos + 1
                                    if (remaining <= 0L) break
                                    val toWrite = minOf(read.toLong(), remaining).toInt()
                                    if (toWrite <= 0) break

                                    byteBuffer.position(0)
                                    byteBuffer.limit(toWrite)
                                    var writtenTotal = 0
                                    while (byteBuffer.hasRemaining()) {
                                        val written = channel.write(byteBuffer, writePos + writtenTotal)
                                        writtenTotal += written
                                    }

                                    writePos += toWrite
                                    workerProgress[workerIdx].addAndGet(toWrite.toLong())
                                    val total = downloadedTotal.addAndGet(toWrite.toLong())
                                    speedTracker.record(toWrite.toLong())

                                    // Periodic state flush every 1 second
                                    val now = System.currentTimeMillis()
                                    val prev = lastStateSaveTime.get()
                                    if (now - prev >= 1000L && lastStateSaveTime.compareAndSet(prev, now)) {
                                        saveState()
                                    }

                                    onProgress(
                                        total.coerceAtMost(totalBytes),
                                        totalBytes,
                                        speedTracker.getCurrentSpeed(),
                                    )
                                }
                            }
                        }
                        if (rangeUnsupported.get()) return@launch
                        break // Success on this worker
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        attempts++
                        AppLogger.w("Thread $workerIdx attempt $attempts failed: ${e.message}")
                        if (attempts >= maxAttempts) {
                            hasError.set(true)
                        }
                        delay(1000L * attempts)
                    }
                }
            }
        }

        try {
            workers.joinAll()
        } finally {
            withContext(NonCancellable) {
                try {
                    channel.force(true)
                } catch (e: Exception) { AppLogger.d("TurboDownloader", "Channel cleanup note: ${e.message}") }
                try {
                    channel.close()
                } catch (e: Exception) { AppLogger.d("TurboDownloader", "Channel cleanup note: ${e.message}") }
                saveState()
            }
        }

        if (isCancelled() || hasError.get()) {
            return@coroutineScope ParallelOutcome.FAILED
        }
        if (rangeUnsupported.get()) {
            return@coroutineScope ParallelOutcome.RANGE_UNSUPPORTED
        }

        // Verify all chunks completed in-place
        val allChunksValid = (0 until numWorkers).all { workerIdx ->
            val startByte = workerIdx * chunkSize
            val endByte = ((workerIdx + 1) * chunkSize - 1).coerceAtMost(totalBytes - 1)
            val expectedChunkLength = (endByte - startByte + 1).coerceAtLeast(0L)
            workerProgress[workerIdx].get() >= expectedChunkLength
        }

        if (!allChunksValid) {
            AppLogger.w("Download validation failed: some chunks incomplete")
            return@coroutineScope ParallelOutcome.FAILED
        }

        // Download completed in-place: zero assembly time, zero disk duplication
        AppLogger.i("Download completed directly in-place -> ${tempFile.name} ($totalBytes bytes)")
        stateFile.delete()
        legacyStateFile.delete()
        ParallelOutcome.COMPLETED
    }

    private fun removeIncompleteParallelState(tempFile: File): Boolean {
        val stateFile = File(tempFile.parentFile, "${tempFile.name}.download.meta")
        val legacyStateFile = File(tempFile.parentFile, "${tempFile.name}.offsets")
        val metaFile = when {
            stateFile.exists() -> stateFile
            legacyStateFile.exists() -> legacyStateFile
            else -> return false
        }
        val complete = try {
            var total = 0L
            var progress = 0L
            var workers = 0
            var parsedWorker = false
            metaFile.forEachLine { line ->
                val trimmed = line.trim()
                when {
                    trimmed.startsWith("TOTAL:") -> total = trimmed.removePrefix("TOTAL:").toLongOrNull() ?: 0L
                    trimmed.startsWith("WORKERS:") -> workers = trimmed.removePrefix("WORKERS:").toIntOrNull() ?: 0
                    trimmed.contains(':') -> {
                        val parts = trimmed.split(':', limit = 2)
                        val idx = parts.getOrNull(0)?.toIntOrNull()
                        val bytes = parts.getOrNull(1)?.toLongOrNull()
                        if (idx != null && bytes != null && idx in 0 until workers.coerceAtLeast(1)) {
                            progress += bytes.coerceAtLeast(0L)
                            parsedWorker = true
                        }
                    }
                }
            }
            parsedWorker && total > 0L && progress >= total
        } catch (_: Exception) {
            false
        }
        if (!complete) {
            tempFile.delete()
            stateFile.delete()
            legacyStateFile.delete()
            return true
        }
        return false
    }

    private suspend fun downloadSingleStream(
        url: String,
        headers: Map<String, String>,
        tempFile: File,
        totalBytes: Long,
        speedTracker: SpeedTracker,
        onProgress: (Long, Long, Long) -> Unit,
        isCancelled: () -> Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val hadIncompleteParallelState = removeIncompleteParallelState(tempFile)
        val existingBytes = if (tempFile.exists()) tempFile.length() else 0L
        if (totalBytes > 0 && existingBytes >= totalBytes && !hadIncompleteParallelState) {
            return@withContext true
        }

        // Emit initial progress immediately on startup or resume
        if (existingBytes > 0L) {
            onProgress(
                existingBytes.coerceAtMost(totalBytes),
                if (totalBytes > 0) totalBytes else existingBytes,
                0L,
            )
        }

        var attempts = 0
        val maxAttempts = 5

        while (attempts < maxAttempts && !isCancelled()) {
            val currentExisting = if (tempFile.exists()) tempFile.length() else 0L
            val reqBuilder = Request.Builder().url(url)
            headers.forEach { (k, v) -> reqBuilder.addHeader(k, v) }
            if (currentExisting > 0L) {
                reqBuilder.addHeader("Range", "bytes=$currentExisting-")
            }

            try {
                client.newCall(reqBuilder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("Download HTTP ${response.code}")
                    }
                    val isPartial = response.code == 206
                    val append = isPartial && currentExisting > 0L
                    val body = response.body
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = if (append) currentExisting else 0L

                    FileOutputStream(tempFile, append).use { output ->
                        body.byteStream().use { input ->
                            while (!isCancelled()) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                speedTracker.record(read.toLong())

                                onProgress(
                                    downloaded,
                                    if (totalBytes > 0) totalBytes else downloaded,
                                    speedTracker.getCurrentSpeed(),
                                )
                            }
                            output.flush()
                        }
                    }
                }
                return@withContext tempFile.exists() && tempFile.length() > 0L
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                attempts++
                AppLogger.w("Single stream download attempt $attempts failed: ${e.message}")
                delay(1000L * attempts)
            }
        }
        false
    }

    private class SpeedTracker {
        private var lastTime = System.currentTimeMillis()
        private var bytesSinceLast = 0L
        private var currentSpeed = 0L

        @Synchronized
        fun record(bytes: Long) {
            bytesSinceLast += bytes
            val now = System.currentTimeMillis()
            val elapsed = now - lastTime
            if (elapsed >= 500) {
                currentSpeed = (bytesSinceLast * 1000) / elapsed
                bytesSinceLast = 0L
                lastTime = now
            }
        }

        @Synchronized
        fun getCurrentSpeed(): Long = currentSpeed
    }
}
