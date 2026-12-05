package com.lagradost.cloudstream3.desktop.downloader

import com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonSandboxedHost
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.common.logging.AppLogger
import com.lagradost.mihon.ipc.MihonChapterDto
import com.lagradost.mihon.ipc.MihonImageBytesDto
import com.lagradost.mihon.ipc.MihonMangaDto
import com.lagradost.mihon.ipc.MihonPageDto
import com.lagradost.mihon.ipc.MihonProtocolSerializer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

@Serializable
enum class MangaChapterDownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
}

@Serializable
data class MangaChapterDownloadTask(
    val id: String,
    val sourceId: Long,
    val sourceName: String,
    val manga: MihonMangaDto,
    val chapter: MihonChapterDto,
    val status: MangaChapterDownloadStatus = MangaChapterDownloadStatus.QUEUED,
    val totalPages: Int = 0,
    val downloadedPages: Int = 0,
    val totalBytes: Long = 0L,
    val directoryPath: String,
    val pageFiles: List<String> = emptyList(),
    val pageSpecs: List<MihonPageDto> = emptyList(),
    val addedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val errorMessage: String? = null,
) {
    val mangaKey: String
        get() = "$sourceId|${manga.url}"

    val progressFraction: Float
        get() = if (totalPages > 0) (downloadedPages.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f) else 0f

    val isActiveOrQueued: Boolean
        get() = status == MangaChapterDownloadStatus.DOWNLOADING || status == MangaChapterDownloadStatus.QUEUED
}

@Serializable
data class MangaSeriesDownloadManifest(
    val sourceId: Long,
    val sourceName: String,
    val manga: MihonMangaDto,
    val coverFileName: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

data class DownloadedMangaSeriesSummary(
    val sourceId: Long,
    val sourceName: String,
    val manga: MihonMangaDto,
    val coverFile: File?,
    val chapters: List<MangaChapterDownloadTask>,
    val totalBytes: Long,
    val latestCompletedAt: Long,
) {
    val mangaKey: String
        get() = "$sourceId|${manga.url}"
}

class MangaDownloadEngine(
    private val baseDirProvider: () -> File = { DesktopDownloadManager.downloadsDir },
    private val maxConcurrentProvider: () -> Int = { DesktopDownloadManager.getMaxConcurrent() },
    private val fetchPageListAction: suspend (Long, MihonChapterDto) -> List<MihonPageDto> = { sid, ch ->
        MihonSandboxedHost.instance.getPageList(sid, ch)
    },
    private val resolveImageUrlAction: suspend (Long, MihonPageDto) -> String = { sid, page ->
        MihonSandboxedHost.instance.resolveImageUrl(sid, page)
    },
    private val fetchImageAction: suspend (Long?, String, Map<String, String>) -> MihonImageBytesDto = { sid, url, headers ->
        MihonSandboxedHost.instance.fetchImage(sid, url, headers)
    },
    private val notifyToast: (String, Boolean) -> Unit = { msg, isError ->
        if (isError) AppToastManager.showError(msg) else AppToastManager.showSuccess(msg)
    },
    loadOnInit: Boolean = true,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val pausedOrCancelledIds = ConcurrentHashMap.newKeySet<String>()
    private val manifestWriteLock = Any()

    private val _tasks = MutableStateFlow<List<MangaChapterDownloadTask>>(emptyList())
    val tasks: StateFlow<List<MangaChapterDownloadTask>> = _tasks.asStateFlow()

    init {
        if (loadOnInit) {
            reloadFromDisk()
        }
    }

    fun mangaRootDir(): File = File(baseDirProvider(), "Manga").apply { mkdirs() }

    fun reloadFromDisk() {
        scope.launch {
            reloadFromDiskBlocking()
        }
    }

    internal fun reloadFromDiskBlocking() {
        val root = mangaRootDir()
        val discovered = mutableListOf<MangaChapterDownloadTask>()
        if (root.exists() && root.isDirectory) {
            root.walkTopDown().maxDepth(4).forEach { file ->
                if (file.isFile && file.name == CHAPTER_MANIFEST_FILE) {
                    runCatching {
                        val decoded = MihonProtocolSerializer.decode<MangaChapterDownloadTask>(file.readText())
                        val chapterDir = file.parentFile ?: return@runCatching
                        val reconciledStatus = if (decoded.status == MangaChapterDownloadStatus.DOWNLOADING) {
                            MangaChapterDownloadStatus.PAUSED
                        } else {
                            decoded.status
                        }
                        val verifiedFiles = decoded.pageFiles.filter { rel ->
                            val imgFile = File(chapterDir, rel)
                            imgFile.exists() && imgFile.length() > 0L
                        }
                        val fixed = if (
                            reconciledStatus == MangaChapterDownloadStatus.COMPLETED &&
                            (decoded.totalPages <= 0 || verifiedFiles.size < decoded.totalPages)
                        ) {
                            decoded.copy(
                                status = MangaChapterDownloadStatus.PAUSED,
                                directoryPath = chapterDir.absolutePath,
                                downloadedPages = verifiedFiles.size,
                                pageFiles = verifiedFiles,
                                completedAt = null,
                            )
                        } else {
                            decoded.copy(
                                status = reconciledStatus,
                                directoryPath = chapterDir.absolutePath,
                                downloadedPages = if (reconciledStatus == MangaChapterDownloadStatus.COMPLETED) {
                                    verifiedFiles.size
                                } else {
                                    decoded.downloadedPages.coerceAtMost(verifiedFiles.size.coerceAtLeast(decoded.downloadedPages))
                                },
                                pageFiles = verifiedFiles.ifEmpty { decoded.pageFiles },
                            )
                        }
                        if (fixed.status != decoded.status || fixed.directoryPath != decoded.directoryPath) {
                            writeChapterManifestAtomic(chapterDir, fixed)
                        }
                        discovered += fixed
                    }.onFailure { err ->
                        AppLogger.w("MangaDownloadEngine: failed reading manifest ${file.absolutePath}: ${err.message}")
                    }
                }
            }
        }
        _tasks.value = discovered.sortedBy { it.addedAt }
    }

    fun enqueueChapters(
        sourceId: Long,
        sourceName: String,
        manga: MihonMangaDto,
        chapters: List<MihonChapterDto>,
    ): List<String> {
        if (chapters.isEmpty()) return emptyList()

        val root = mangaRootDir()
        val sourceFolderName = "${sanitizeSegment(sourceName, 36)}_$sourceId"
        val mangaFolderName = "${sanitizeSegment(manga.title, 48)}_${shortHash(manga.url)}"
        val mangaDir = File(File(root, sourceFolderName), mangaFolderName).apply { mkdirs() }
        saveSeriesManifestIfNeeded(mangaDir, sourceId, sourceName, manga)

        val currentById = _tasks.value.associateBy { it.id }
        val addedTasks = mutableListOf<MangaChapterDownloadTask>()
        val resultIds = mutableListOf<String>()

        chapters.forEachIndexed { idx, chapter ->
            val taskId = taskId(sourceId, chapter.url)
            val existing = currentById[taskId]
            val existingDir = existing?.directoryPath?.let { File(it) }
            val existingCompleted = existing != null &&
                existing.status == MangaChapterDownloadStatus.COMPLETED &&
                existing.totalPages > 0 &&
                existingDir != null &&
                existing.pageFiles.size >= existing.totalPages &&
                existing.pageFiles.all { File(existingDir, it).let { f -> f.exists() && f.length() > 0L } }

            if (existingCompleted || existing?.isActiveOrQueued == true) {
                resultIds += taskId
                return@forEachIndexed
            }

            val chapterFolderName = "${sanitizeSegment(chapter.name, 48)}_${shortHash(chapter.url)}"
            val chapterDir = File(mangaDir, chapterFolderName).apply { mkdirs() }
            val nextTask = MangaChapterDownloadTask(
                id = taskId,
                sourceId = sourceId,
                sourceName = sourceName,
                manga = manga,
                chapter = chapter,
                status = MangaChapterDownloadStatus.QUEUED,
                totalPages = existing?.totalPages ?: 0,
                downloadedPages = existing?.downloadedPages ?: 0,
                totalBytes = existing?.totalBytes ?: 0L,
                directoryPath = chapterDir.absolutePath,
                pageFiles = existing?.pageFiles.orEmpty(),
                pageSpecs = existing?.pageSpecs.orEmpty(),
                addedAt = System.currentTimeMillis() + idx,
            )
            pausedOrCancelledIds.remove(taskId)
            writeChapterManifestAtomic(chapterDir, nextTask)
            addedTasks += nextTask
            resultIds += taskId
        }

        if (addedTasks.isNotEmpty()) {
            _tasks.update { prev ->
                val map = prev.associateBy { it.id }.toMutableMap()
                addedTasks.forEach { map[it.id] = it }
                map.values.sortedBy { it.addedAt }
            }
            val label = if (addedTasks.size == 1) {
                "Queued '${addedTasks.first().chapter.name}' for offline download"
            } else {
                "Queued ${addedTasks.size} chapters of '${manga.title}' for download"
            }
            notifyToast(label, false)
            dispatchNextTasks()
        } else if (chapters.isNotEmpty()) {
            val message = if (chapters.size == 1) {
                "'${chapters.first().name}' is already downloaded or queued."
            } else {
                "Selected chapters are already downloaded or queued."
            }
            notifyToast(message, false)
        }

        return resultIds
    }

    fun pauseChapter(taskId: String) {
        pausedOrCancelledIds.add(taskId)
        activeJobs.remove(taskId)?.cancel()
        updateTask(taskId) { task ->
            val updated = task.copy(status = MangaChapterDownloadStatus.PAUSED, errorMessage = null)
            writeChapterManifestAtomic(File(updated.directoryPath), updated)
            updated
        }
        dispatchNextTasks()
    }

    fun resumeChapter(taskId: String) {
        val current = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (current.status == MangaChapterDownloadStatus.COMPLETED) return
        pausedOrCancelledIds.remove(taskId)
        updateTask(taskId) { task ->
            val updated = task.copy(status = MangaChapterDownloadStatus.QUEUED, errorMessage = null)
            writeChapterManifestAtomic(File(updated.directoryPath), updated)
            updated
        }
        dispatchNextTasks()
    }

    fun pauseAll() {
        val activeIds = _tasks.value.filter { it.isActiveOrQueued }.map { it.id }
        activeIds.forEach { pauseChapter(it) }
    }

    fun resumeAll() {
        val resumable = _tasks.value.filter {
            it.status == MangaChapterDownloadStatus.PAUSED || it.status == MangaChapterDownloadStatus.FAILED
        }
        resumable.forEach { resumeChapter(it.id) }
    }

    fun cancelAll() {
        val active = _tasks.value.filter { it.isActiveOrQueued }
        active.forEach { cancelAndRemoveTask(it.id) }
    }

    fun cancelAndRemoveTask(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        pausedOrCancelledIds.add(taskId)
        activeJobs.remove(taskId)?.cancel()
        _tasks.update { prev -> prev.filterNot { it.id == taskId } }
        scope.launch {
            deleteChapterDirBlocking(File(task.directoryPath))
            dispatchNextTasks()
        }
    }

    suspend fun deleteChapters(tasksToDelete: Collection<MangaChapterDownloadTask>) {
        if (tasksToDelete.isEmpty()) return
        val ids = tasksToDelete.map { it.id }.toSet()
        ids.forEach { id ->
            pausedOrCancelledIds.add(id)
            activeJobs.remove(id)?.cancel()
        }
        _tasks.update { prev -> prev.filterNot { it.id in ids } }
        tasksToDelete.forEach { task ->
            deleteChapterDirBlocking(File(task.directoryPath))
        }
        dispatchNextTasks()
    }

    suspend fun deleteManga(sourceId: Long, mangaUrl: String) {
        val key = "$sourceId|$mangaUrl"
        val matching = _tasks.value.filter { it.mangaKey == key }
        deleteChapters(matching)
    }

    fun findChapterTask(sourceId: Long, chapterUrl: String): MangaChapterDownloadTask? {
        val id = taskId(sourceId, chapterUrl)
        return _tasks.value.firstOrNull { it.id == id }
    }

    fun getDownloadedChapter(sourceId: Long, chapterUrl: String): MangaChapterDownloadTask? {
        val task = findChapterTask(sourceId, chapterUrl) ?: return null
        if (task.status != MangaChapterDownloadStatus.COMPLETED) return null
        val dir = File(task.directoryPath)
        if (!dir.exists() || task.pageFiles.isEmpty()) return null
        return if (task.pageFiles.all { File(dir, it).let { f -> f.exists() && f.length() > 0L } }) task else null
    }

    fun getOfflineChapterPages(sourceId: Long, chapterUrl: String): List<File>? {
        val task = getDownloadedChapter(sourceId, chapterUrl) ?: return null
        val dir = File(task.directoryPath)
        return task.pageFiles.map { File(dir, it) }.takeIf { files ->
            files.isNotEmpty() && files.all { it.exists() && it.length() > 0L }
        }
    }

    fun getDownloadedChaptersForManga(sourceId: Long, mangaUrl: String): List<MihonChapterDto> {
        val key = "$sourceId|$mangaUrl"
        return _tasks.value
            .filter { it.mangaKey == key && it.status == MangaChapterDownloadStatus.COMPLETED }
            .map { it.chapter }
    }

    fun getCompletedSeriesSummaries(taskList: List<MangaChapterDownloadTask> = _tasks.value): List<DownloadedMangaSeriesSummary> {
        val completed = taskList.filter { it.status == MangaChapterDownloadStatus.COMPLETED }
        if (completed.isEmpty()) return emptyList()
        return completed
            .groupBy { it.mangaKey }
            .values
            .map { groupTasks ->
                val latest = groupTasks.maxBy { it.completedAt ?: it.addedAt }
                val firstDir = File(latest.directoryPath)
                val mangaDir = firstDir.parentFile
                val coverFile = findCoverFile(mangaDir)
                DownloadedMangaSeriesSummary(
                    sourceId = latest.sourceId,
                    sourceName = latest.sourceName,
                    manga = latest.manga,
                    coverFile = coverFile,
                    chapters = groupTasks.sortedByDescending { it.chapter.chapterNumber },
                    totalBytes = groupTasks.sumOf { it.totalBytes },
                    latestCompletedAt = latest.completedAt ?: latest.addedAt,
                )
            }
            .sortedByDescending { it.latestCompletedAt }
    }

    @Synchronized
    fun dispatchNextTasks() {
        val maxConcurrent = maxConcurrentProvider().coerceIn(1, 5)
        val running = _tasks.value.count { it.status == MangaChapterDownloadStatus.DOWNLOADING }
        val slots = (maxConcurrent - running).coerceAtLeast(0)
        if (slots <= 0) return

        val nextQueued = _tasks.value
            .filter { it.status == MangaChapterDownloadStatus.QUEUED }
            .take(slots)

        nextQueued.forEach { task ->
            startDownloadInternal(task.id)
        }
    }

    private fun startDownloadInternal(taskId: String) {
        if (activeJobs.containsKey(taskId)) return
        val snapshot = _tasks.value.firstOrNull { it.id == taskId } ?: return
        pausedOrCancelledIds.remove(taskId)
        updateTask(taskId) { it.copy(status = MangaChapterDownloadStatus.DOWNLOADING, errorMessage = null) }

        val job = scope.launch {
            val chapterDir = File(snapshot.directoryPath).apply { mkdirs() }
            try {
                if (pausedOrCancelledIds.contains(taskId)) {
                    throw CancellationException("Paused before page fetch")
                }

                val pages = snapshot.pageSpecs.takeIf { it.isNotEmpty() }
                    ?: fetchPageListAction(snapshot.sourceId, snapshot.chapter).also { fetched ->
                        updateTask(taskId) { task ->
                            val updated = task.copy(
                                totalPages = fetched.size,
                                pageSpecs = fetched,
                            )
                            writeChapterManifestAtomic(chapterDir, updated)
                            updated
                        }
                    }

                if (pages.isEmpty()) {
                    throw IllegalStateException("Chapter returned 0 pages.")
                }

                // Ensure manga cover is cached locally for offline library views
                chapterDir.parentFile?.let { mangaDir ->
                    ensureSeriesCoverDownloaded(mangaDir, snapshot.sourceId, snapshot.manga.thumbnailUrl)
                }

                val pageFileNames = MutableList<String?>(pages.size) { idx ->
                    existingPageFileForIndex(chapterDir, idx)?.name
                }
                val initialCompletedCount = pageFileNames.count { it != null }
                val initialBytes = pageFileNames.mapNotNull { name -> name?.let { File(chapterDir, it).length() } }.sum()
                updateTask(taskId) { task ->
                    task.copy(
                        totalPages = pages.size,
                        downloadedPages = initialCompletedCount,
                        totalBytes = initialBytes,
                    )
                }

                val pageSemaphore = Semaphore(3)
                val progressLock = Any()

                kotlinx.coroutines.coroutineScope {
                    pages.forEachIndexed { pageIndex, pageDto ->
                        if (pageFileNames[pageIndex] != null) return@forEachIndexed
                        launch {
                            pageSemaphore.withPermit {
                                if (pausedOrCancelledIds.contains(taskId)) {
                                    throw CancellationException("Download paused")
                                }
                                val imageUrl = pageDto.imageUrl?.takeIf { it.isNotBlank() }
                                    ?: resolveImageUrlAction(snapshot.sourceId, pageDto)
                                require(imageUrl.isNotBlank()) { "Page ${pageIndex + 1} did not resolve an image URL" }

                                val payload = fetchImageAction(snapshot.sourceId, imageUrl, pageDto.headers)
                                val bytes = Base64.getDecoder().decode(payload.base64Data)
                                require(bytes.isNotEmpty()) { "Page ${pageIndex + 1} returned empty image payload" }

                                val ext = detectImageExtension(bytes, payload.contentType)
                                val fileName = "%03d.%s".format(pageIndex + 1, ext)
                                val targetFile = File(chapterDir, fileName)
                                val tmpFile = File(chapterDir, "$fileName.tmp")
                                tmpFile.writeBytes(bytes)
                                runCatching {
                                    Files.move(
                                        tmpFile.toPath(),
                                        targetFile.toPath(),
                                        StandardCopyOption.REPLACE_EXISTING,
                                        StandardCopyOption.ATOMIC_MOVE,
                                    )
                                }.onFailure {
                                    if (targetFile.exists()) targetFile.delete()
                                    tmpFile.renameTo(targetFile)
                                }

                                synchronized(progressLock) {
                                    pageFileNames[pageIndex] = fileName
                                    val doneCount = pageFileNames.count { it != null }
                                    val currentBytes = pageFileNames.mapNotNull { rel -> rel?.let { File(chapterDir, it).length() } }.sum()
                                    updateTask(taskId) { task ->
                                        val updated = task.copy(
                                            totalPages = pages.size,
                                            downloadedPages = doneCount,
                                            totalBytes = currentBytes,
                                            pageFiles = pageFileNames.filterNotNull(),
                                        )
                                        if (doneCount == pages.size || doneCount % 4 == 0) {
                                            writeChapterManifestAtomic(chapterDir, updated)
                                        }
                                        updated
                                    }
                                }
                            }
                        }
                    }
                }

                if (pausedOrCancelledIds.contains(taskId)) {
                    throw CancellationException("Download paused")
                }

                val orderedFiles = pageFileNames.filterNotNull()
                if (orderedFiles.size < pages.size) {
                    throw IllegalStateException("Only ${orderedFiles.size}/${pages.size} pages saved.")
                }

                val finalBytes = orderedFiles.sumOf { File(chapterDir, it).length() }
                updateTask(taskId) { task ->
                    val completedTask = task.copy(
                        status = MangaChapterDownloadStatus.COMPLETED,
                        totalPages = pages.size,
                        downloadedPages = pages.size,
                        totalBytes = finalBytes,
                        pageFiles = orderedFiles,
                        completedAt = System.currentTimeMillis(),
                        errorMessage = null,
                    )
                    writeChapterManifestAtomic(chapterDir, completedTask)
                    completedTask
                }
            } catch (_: CancellationException) {
                if (pausedOrCancelledIds.contains(taskId)) {
                    updateTask(taskId) { task ->
                        val pausedTask = task.copy(status = MangaChapterDownloadStatus.PAUSED, errorMessage = null)
                        writeChapterManifestAtomic(chapterDir, pausedTask)
                        pausedTask
                    }
                }
            } catch (e: Exception) {
                AppLogger.e("MangaDownloadEngine: chapter download failed [$taskId]: ${e.message}", e)
                if (!pausedOrCancelledIds.contains(taskId)) {
                    updateTask(taskId) { task ->
                        val failedTask = task.copy(
                            status = MangaChapterDownloadStatus.FAILED,
                            errorMessage = e.message ?: "Chapter download failed",
                        )
                        writeChapterManifestAtomic(chapterDir, failedTask)
                        failedTask
                    }
                    notifyToast("Failed downloading '${snapshot.chapter.name}'", true)
                }
            } finally {
                activeJobs.remove(taskId)
                dispatchNextTasks()
            }
        }

        activeJobs[taskId] = job
    }

    private suspend fun ensureSeriesCoverDownloaded(
        mangaDir: File,
        sourceId: Long,
        coverUrl: String?,
    ) {
        if (coverUrl.isNullOrBlank()) return
        if (findCoverFile(mangaDir) != null) return
        runCatching {
            val payload = fetchImageAction(sourceId, coverUrl, emptyMap())
            val bytes = Base64.getDecoder().decode(payload.base64Data)
            if (bytes.isNotEmpty()) {
                val ext = detectImageExtension(bytes, payload.contentType)
                val coverFile = File(mangaDir, "cover.$ext")
                coverFile.writeBytes(bytes)
                val manifestFile = File(mangaDir, SERIES_MANIFEST_FILE)
                if (manifestFile.exists()) {
                    val current = MihonProtocolSerializer.decode<MangaSeriesDownloadManifest>(manifestFile.readText())
                    writeTextAtomic(manifestFile, MihonProtocolSerializer.encode(current.copy(coverFileName = coverFile.name)))
                }
            }
        }.onFailure { err ->
            AppLogger.d("MangaDownloadEngine", "Optional cover cache note: ${err.message}")
        }
    }

    private fun saveSeriesManifestIfNeeded(
        mangaDir: File,
        sourceId: Long,
        sourceName: String,
        manga: MihonMangaDto,
    ) {
        val file = File(mangaDir, SERIES_MANIFEST_FILE)
        val existingCover = findCoverFile(mangaDir)?.name
        val manifest = MangaSeriesDownloadManifest(
            sourceId = sourceId,
            sourceName = sourceName,
            manga = manga,
            coverFileName = existingCover,
            updatedAt = System.currentTimeMillis(),
        )
        writeTextAtomic(file, MihonProtocolSerializer.encode(manifest))
    }

    private fun writeChapterManifestAtomic(
        chapterDir: File,
        task: MangaChapterDownloadTask,
    ) {
        if (!chapterDir.exists()) chapterDir.mkdirs()
        val manifestFile = File(chapterDir, CHAPTER_MANIFEST_FILE)
        writeTextAtomic(manifestFile, MihonProtocolSerializer.encode(task))
    }

    private fun writeTextAtomic(
        target: File,
        content: String,
    ) {
        synchronized(manifestWriteLock) {
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(content)
            runCatching {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            }.onFailure {
                if (target.exists()) target.delete()
                tmp.renameTo(target)
            }
        }
    }

    private fun deleteChapterDirBlocking(chapterDir: File) {
        runCatching {
            val mangaDir = chapterDir.parentFile
            val sourceDir = mangaDir?.parentFile
            if (chapterDir.exists()) {
                chapterDir.deleteRecursively()
            }
            if (mangaDir != null && mangaDir.exists()) {
                val hasOtherChapters = mangaDir.listFiles()?.any { it.isDirectory } == true
                if (!hasOtherChapters) {
                    mangaDir.deleteRecursively()
                }
            }
            if (sourceDir != null && sourceDir.exists() && sourceDir.listFiles().isNullOrEmpty()) {
                sourceDir.delete()
            }
        }.onFailure { err ->
            AppLogger.w("MangaDownloadEngine: cleanup failed for ${chapterDir.absolutePath}: ${err.message}")
        }
    }

    private fun updateTask(
        taskId: String,
        transform: (MangaChapterDownloadTask) -> MangaChapterDownloadTask,
    ) {
        _tasks.update { prev ->
            prev.map { task -> if (task.id == taskId) transform(task) else task }
        }
    }

    companion object {
        private const val CHAPTER_MANIFEST_FILE = "chapter_manifest.json"
        private const val SERIES_MANIFEST_FILE = "manga_manifest.json"
        private val SUPPORTED_IMAGE_EXTS = listOf("jpg", "jpeg", "png", "webp", "gif", "avif")

        fun taskId(sourceId: Long, chapterUrl: String): String = "$sourceId|$chapterUrl"

        private fun existingPageFileForIndex(chapterDir: File, pageIndex: Int): File? {
            val prefix = "%03d".format(pageIndex + 1)
            return SUPPORTED_IMAGE_EXTS
                .asSequence()
                .map { ext -> File(chapterDir, "$prefix.$ext") }
                .firstOrNull { it.exists() && it.length() > 0L }
        }

        private fun findCoverFile(mangaDir: File?): File? {
            if (mangaDir == null || !mangaDir.exists()) return null
            return SUPPORTED_IMAGE_EXTS
                .asSequence()
                .map { ext -> File(mangaDir, "cover.$ext") }
                .firstOrNull { it.exists() && it.length() > 0L }
        }

        private fun detectImageExtension(bytes: ByteArray, contentType: String): String {
            if (bytes.size >= 12) {
                // PNG: 89 50 4E 47
                if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) {
                    return "png"
                }
                // WEBP: RIFF....WEBP
                if (bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
                    bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() && bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
                ) {
                    return "webp"
                }
                // GIF: GIF8
                if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()) {
                    return "gif"
                }
            }
            val lower = contentType.lowercase()
            return when {
                lower.contains("png") -> "png"
                lower.contains("webp") -> "webp"
                lower.contains("gif") -> "gif"
                lower.contains("avif") -> "avif"
                else -> "jpg"
            }
        }

        private fun sanitizeSegment(raw: String, maxLen: Int): String {
            val cleaned = DesktopDownloadManager.sanitizeFileName(raw).ifBlank { "item" }
            return if (cleaned.length <= maxLen) cleaned else cleaned.take(maxLen).trimEnd('.', ' ', '-')
        }

        private fun shortHash(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            return digest.take(4).joinToString("") { "%02x".format(it) }
        }
    }
}

object MangaDownloadManager {
    val engine = MangaDownloadEngine()

    val tasks: StateFlow<List<MangaChapterDownloadTask>>
        get() = engine.tasks

    fun reloadFromDisk() = engine.reloadFromDisk()

    fun enqueueChapters(
        sourceId: Long,
        sourceName: String,
        manga: MihonMangaDto,
        chapters: List<MihonChapterDto>,
    ): List<String> = engine.enqueueChapters(sourceId, sourceName, manga, chapters)

    fun pauseChapter(taskId: String) = engine.pauseChapter(taskId)
    fun resumeChapter(taskId: String) = engine.resumeChapter(taskId)
    fun pauseAll() = engine.pauseAll()
    fun resumeAll() = engine.resumeAll()
    fun cancelAll() = engine.cancelAll()
    fun cancelAndRemoveTask(taskId: String) = engine.cancelAndRemoveTask(taskId)

    suspend fun deleteChapters(tasksToDelete: Collection<MangaChapterDownloadTask>) = engine.deleteChapters(tasksToDelete)
    suspend fun deleteManga(sourceId: Long, mangaUrl: String) = engine.deleteManga(sourceId, mangaUrl)

    fun findChapterTask(sourceId: Long, chapterUrl: String): MangaChapterDownloadTask? =
        engine.findChapterTask(sourceId, chapterUrl)

    fun getDownloadedChapter(sourceId: Long, chapterUrl: String): MangaChapterDownloadTask? =
        engine.getDownloadedChapter(sourceId, chapterUrl)

    fun getOfflineChapterPages(sourceId: Long, chapterUrl: String): List<File>? =
        engine.getOfflineChapterPages(sourceId, chapterUrl)

    fun getDownloadedChaptersForManga(sourceId: Long, mangaUrl: String): List<MihonChapterDto> =
        engine.getDownloadedChaptersForManga(sourceId, mangaUrl)

    fun getCompletedSeriesSummaries(taskList: List<MangaChapterDownloadTask> = tasks.value): List<DownloadedMangaSeriesSummary> =
        engine.getCompletedSeriesSummaries(taskList)

    fun taskId(sourceId: Long, chapterUrl: String): String =
        MangaDownloadEngine.taskId(sourceId, chapterUrl)
}
