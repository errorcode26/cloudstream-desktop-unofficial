package com.lagradost.cloudstream3.desktop.download

import com.lagradost.cloudstream3.desktop.utils.replaceFileAtomically
import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class TaskStatus {
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class DownloadTask(
    val id: String,
    val title: String,
    val targetFile: File,
    val tempFile: File,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val status: TaskStatus = TaskStatus.RUNNING,
    val errorMessage: String? = null,
    val job: Job? = null,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else -1f

    val percent: Int
        get() = if (totalBytes > 0L) (progress * 100).toInt() else 0

    val speedFormatted: String
        get() = when {
            speedBytesPerSec >= 1024 * 1024 -> String.format(Locale.ROOT, "%.1f MB/s", speedBytesPerSec.toFloat() / (1024f * 1024f))
            speedBytesPerSec >= 1024 -> String.format(Locale.ROOT, "%.0f KB/s", speedBytesPerSec.toFloat() / 1024f)
            else -> "$speedBytesPerSec B/s"
        }

    val downloadedMB: String
        get() = String.format(Locale.ROOT, "%.1f MB", bytesDownloaded.toFloat() / (1024f * 1024f))

    val totalMB: String
        get() = if (totalBytes > 0L) String.format(Locale.ROOT, "%.1f MB", totalBytes.toFloat() / (1024f * 1024f)) else "Unknown"

    val etaSeconds: Long
        get() = if (speedBytesPerSec > 0 && totalBytes > bytesDownloaded) {
            (totalBytes - bytesDownloaded) / speedBytesPerSec
        } else {
            0L
        }

    val etaFormatted: String
        get() = when {
            etaSeconds <= 0 -> ""
            etaSeconds < 60 -> "${etaSeconds}s remaining"
            else -> "${etaSeconds / 60}m ${etaSeconds % 60}s remaining"
        }
}

object AppDownloadManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()
    private val nextAttemptId = AtomicLong(0L)
    private val activeAttempts = ConcurrentHashMap<String, Long>()

    fun getTask(id: String): DownloadTask? = _tasks.value.firstOrNull { it.id == id }

    fun isTaskActive(id: String): Boolean = _tasks.value.any { it.id == id && it.status == TaskStatus.RUNNING }

    data class ResolvedDownload(
        val url: String,
        val verifyTempFile: ((File) -> Unit)? = null,
    )

    fun startDownload(
        id: String,
        title: String,
        url: String,
        targetFile: File,
        verifyTempFile: ((File) -> Unit)? = null,
        resolveSource: (suspend () -> ResolvedDownload)? = null,
        onComplete: ((File) -> Unit)? = null,
    ): Job {
        // Cancel the previous attempt first, then register a new attempt token and temp file
        // so stale cancellation handlers cannot delete or overwrite the new attempt.
        cancelDownload(id)

        val attemptId = nextAttemptId.incrementAndGet()
        activeAttempts[id] = attemptId
        targetFile.parentFile?.mkdirs()
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.download.$attemptId.tmp")

        var downloadJob: Job? = null
        val newTask = DownloadTask(
            id = id,
            title = title,
            targetFile = targetFile,
            tempFile = tempFile,
            bytesDownloaded = 0L,
            totalBytes = 0L,
            status = TaskStatus.RUNNING,
        )

        _tasks.update { current ->
            current.filterNot { it.id == id } + newTask
        }

        downloadJob = scope.launch {
            var lastSampleTime = System.currentTimeMillis()
            var bytesSinceSample = 0L
            var currentSpeed = 0L

            try {
                val resolved = resolveSource?.invoke() ?: ResolvedDownload(url = url, verifyTempFile = verifyTempFile)
                val downloadUrl = resolved.url
                val verifier = resolved.verifyTempFile ?: verifyTempFile

                AppLogger.i("AppDownloadManager: Starting download '$title' from $downloadUrl")
                val request = Request.Builder().url(downloadUrl).build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("HTTP ${response.code} ${response.message}")
                    }
                    val body = response.body
                    val contentLength = body.contentLength()

                    updateTask(id, attemptId) { it.copy(totalBytes = contentLength) }

                    val buffer = ByteArray(64 * 1024)
                    tempFile.outputStream().use { output ->
                        body.byteStream().use { input ->
                            var read: Int
                            var downloaded = 0L

                            while (input.read(buffer).also { read = it } != -1) {
                                output.write(buffer, 0, read)
                                downloaded += read
                                bytesSinceSample += read

                                val now = System.currentTimeMillis()
                                val elapsed = now - lastSampleTime
                                if (elapsed >= 500) {
                                    currentSpeed = (bytesSinceSample * 1000L) / elapsed
                                    lastSampleTime = now
                                    bytesSinceSample = 0L

                                    updateTask(id, attemptId) {
                                        it.copy(
                                            bytesDownloaded = downloaded,
                                            speedBytesPerSec = currentSpeed,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Verify size
                    if (contentLength > 0 && tempFile.length() < (contentLength * 0.95)) {
                        throw IllegalStateException("Downloaded file incomplete (${tempFile.length()} / $contentLength bytes)")
                    }

                    // Verify integrity on the temporary file before replacing any existing target binary.
                    verifier?.invoke(tempFile)
                    ensureActive()
                    if (activeAttempts[id] != attemptId) {
                        throw kotlinx.coroutines.CancellationException("Download attempt superseded")
                    }
                    replaceFileAtomically(tempFile, targetFile)

                    targetFile.setExecutable(true)
                    AppLogger.i("AppDownloadManager: Successfully downloaded '$title' to ${targetFile.absolutePath}")

                    updateTask(id, attemptId) {
                        it.copy(
                            bytesDownloaded = targetFile.length(),
                            status = TaskStatus.COMPLETED,
                            speedBytesPerSec = 0L,
                        )
                    }

                    onComplete?.invoke(targetFile)

                    // Auto-dismiss completed task asynchronously so join() callers aren't blocked by UI toast linger.
                    scope.launch {
                        delay(4000L)
                        if (activeAttempts[id] == attemptId) {
                            dismissTaskIfStatus(id, TaskStatus.COMPLETED)
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) {
                    AppLogger.i("AppDownloadManager: Download '$title' cancelled by user")
                    withContext(NonCancellable + Dispatchers.IO) {
                        if (tempFile.exists()) tempFile.delete()
                    }
                    updateTask(id, attemptId) { it.copy(status = TaskStatus.CANCELLED) }
                    scope.launch {
                        delay(1500L)
                        if (activeAttempts[id] == attemptId) {
                            dismissTaskIfStatus(id, TaskStatus.CANCELLED)
                        }
                    }
                } else {
                    AppLogger.e("AppDownloadManager: Download '$title' failed: ${e.message}", e)
                    withContext(NonCancellable + Dispatchers.IO) {
                        if (tempFile.exists()) tempFile.delete()
                    }
                    updateTask(id, attemptId) {
                        it.copy(
                            status = TaskStatus.FAILED,
                            errorMessage = e.message ?: "Download failed",
                            speedBytesPerSec = 0L,
                        )
                    }
                }
            }
        }

        updateTask(id, attemptId) { it.copy(job = downloadJob) }
        return downloadJob
    }

    fun cancelDownload(id: String) {
        val task = getTask(id) ?: return
        task.job?.cancel()
        scope.launch(Dispatchers.IO) {
            if (task.tempFile.exists()) task.tempFile.delete()
        }
        updateTask(id) { it.copy(status = TaskStatus.CANCELLED) }
        scope.launch {
            delay(1000L)
            dismissTaskIfStatus(id, TaskStatus.CANCELLED)
        }
    }

    fun dismissTask(id: String) {
        activeAttempts.remove(id)
        _tasks.update { current -> current.filterNot { it.id == id } }
    }

    private fun dismissTaskIfStatus(id: String, expectedStatus: TaskStatus) {
        _tasks.update { current -> current.filterNot { it.id == id && it.status == expectedStatus } }
    }

    private fun updateTask(id: String, attemptId: Long? = null, transform: (DownloadTask) -> DownloadTask) {
        _tasks.update { list ->
            if (attemptId != null && activeAttempts[id] != attemptId) {
                list
            } else {
                list.map { if (it.id == id) transform(it) else it }
            }
        }
    }
}
