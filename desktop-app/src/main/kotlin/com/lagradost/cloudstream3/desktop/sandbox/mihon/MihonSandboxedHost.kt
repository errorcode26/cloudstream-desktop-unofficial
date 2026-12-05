package com.lagradost.cloudstream3.desktop.sandbox.mihon

import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.mihon.ipc.MihonChapterDto
import com.lagradost.mihon.ipc.MihonCookieDto
import com.lagradost.mihon.ipc.MihonExtensionDto
import com.lagradost.mihon.ipc.MihonFilterDto
import com.lagradost.mihon.ipc.MihonImageBytesDto
import com.lagradost.mihon.ipc.MihonMangaDto
import com.lagradost.mihon.ipc.MihonMangasPageDto
import com.lagradost.mihon.ipc.MihonMemorySnapshotDto
import com.lagradost.mihon.ipc.MihonPageDto
import com.lagradost.mihon.ipc.MihonPreferenceSchemaDto
import com.lagradost.mihon.ipc.MihonProtocolSerializer
import com.lagradost.mihon.ipc.MihonRepoCatalogDto
import com.lagradost.mihon.ipc.MihonWorkerRequest
import com.lagradost.mihon.ipc.MihonWorkerResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Host supervisor in the main desktop JVM that communicates over stdio IPC with the
 * AppContainer-isolated Mihon worker process.
 */
class MihonSandboxedHost(
    val containerName: String = "Mihon.PluginWorker.Sandbox.v1",
    val memoryLimitBytes: Long = 3072L * 1024L * 1024L,
) : Closeable {

    companion object {
        val instance: MihonSandboxedHost by lazy { MihonSandboxedHost() }
    }

    private data class ExtensionMount(
        val archiveFile: File,
        val translatedJarCache: File?,
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val lifecycleMutex = Mutex()
    private val nextRequestId = AtomicLong(1L)
    private val loadedArchives = ConcurrentHashMap<String, ExtensionMount>()

    private val processManager: MihonProcessManager = MihonProcessManager(
        containerName = containerName,
        memoryLimitBytes = memoryLimitBytes,
        scope = scope,
        onPostLaunch = { onWorkerStarted() },
    )

    private suspend fun onWorkerStarted() {
        val pingResp = processManager.sendDirectAwaitLocked(
            MihonWorkerRequest(id = nextRequestId.getAndIncrement(), action = MihonWorkerRequest.ACTION_PING),
            15_000L,
        )
        if (!pingResp.success) {
            throw IOException("Mihon worker failed readiness ping: ${pingResp.error}")
        }

        val profileId = DesktopDataStore.activeProfileId
        val compatDir = File(File(PlatformPaths.sandboxDir, "mihon"), "profile_$profileId").apply { mkdirs() }
        val initResp = processManager.sendDirectAwaitLocked(
            MihonWorkerRequest(
                id = nextRequestId.getAndIncrement(),
                action = MihonWorkerRequest.ACTION_INIT,
                sandboxDataDir = compatDir.absolutePath,
                profileId = profileId,
            ),
            15_000L,
        )
        if (!initResp.success) {
            throw IOException("Mihon worker init failed: ${initResp.error}")
        }

        loadedArchives.entries.removeIf { !it.value.archiveFile.exists() }
        for ((_, mount) in loadedArchives) {
            runCatching {
                processManager.sendDirectAwaitLocked(
                    MihonWorkerRequest(
                        id = nextRequestId.getAndIncrement(),
                        action = MihonWorkerRequest.ACTION_LOAD_EXTENSION,
                        extensionPath = mount.archiveFile.absolutePath,
                        translatedJarPath = mount.translatedJarCache?.absolutePath,
                    ),
                    30_000L,
                )
            }
        }
    }

    suspend fun start() = processManager.ensureStarted()

    fun isAlive(): Boolean = processManager.isAlive()

    private suspend inline fun <reified T> callDecoded(
        action: String,
        timeoutMs: Long = 30_000L,
        crossinline buildRequest: (Long) -> MihonWorkerRequest,
    ): T {
        val req = buildRequest(nextRequestId.getAndIncrement())
        val resp: MihonWorkerResponse = processManager.sendRequest(req, timeoutMs)
        if (!resp.success) {
            throw IOException(resp.error ?: "Mihon worker action '$action' failed")
        }
        val payload = resp.payloadJson ?: throw IOException("Mihon worker action '$action' returned empty payload")
        return MihonProtocolSerializer.decode(payload)
    }

    suspend fun ping(timeoutMs: Long = 15_000L): Boolean {
        val req = MihonWorkerRequest(id = nextRequestId.getAndIncrement(), action = MihonWorkerRequest.ACTION_PING)
        return processManager.sendRequest(req, timeoutMs).success
    }

    suspend fun reinitForProfile(profileId: Int) = lifecycleMutex.withLock {
        loadedArchives.clear()
        processManager.recycleWorker()
        val compatDir = File(File(PlatformPaths.sandboxDir, "mihon"), "profile_$profileId").apply { mkdirs() }
        val resp = processManager.sendRequest(
            MihonWorkerRequest(
                id = nextRequestId.getAndIncrement(),
                action = MihonWorkerRequest.ACTION_INIT,
                sandboxDataDir = compatDir.absolutePath,
                profileId = profileId,
            ),
            20_000L,
        )
        if (!resp.success) {
            throw IOException("Failed switching Mihon worker to profile $profileId: ${resp.error}")
        }
    }

    suspend fun fetchRepoCatalog(repoUrl: String): MihonRepoCatalogDto =
        callDecoded(MihonWorkerRequest.ACTION_FETCH_REPO, timeoutMs = 45_000L) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_FETCH_REPO,
                repoUrl = repoUrl,
            )
        }

    suspend fun loadExtension(
        archiveFile: File,
        translatedJarCache: File? = null,
    ): MihonExtensionDto = lifecycleMutex.withLock {
        val ext = callDecoded<MihonExtensionDto>(MihonWorkerRequest.ACTION_LOAD_EXTENSION, timeoutMs = 45_000L) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_LOAD_EXTENSION,
                extensionPath = archiveFile.absolutePath,
                translatedJarPath = translatedJarCache?.absolutePath,
            )
        }
        loadedArchives[ext.pkgName] = ExtensionMount(archiveFile, translatedJarCache)
        ext
    }

    suspend fun unloadExtension(pkgName: String): Boolean = lifecycleMutex.withLock {
        loadedArchives.remove(pkgName)
        if (!processManager.isAlive()) return@withLock true
        callDecoded(MihonWorkerRequest.ACTION_UNLOAD_EXTENSION, timeoutMs = 15_000L) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_UNLOAD_EXTENSION,
                pkgName = pkgName,
            )
        }
    }

    suspend fun getLoadedExtensions(): List<MihonExtensionDto> =
        callDecoded(MihonWorkerRequest.ACTION_GET_LOADED_EXTENSIONS) { id ->
            MihonWorkerRequest(id = id, action = MihonWorkerRequest.ACTION_GET_LOADED_EXTENSIONS)
        }

    suspend fun getPopularManga(
        sourceId: Long,
        page: Int = 1,
    ): MihonMangasPageDto =
        callDecoded(MihonWorkerRequest.ACTION_POPULAR_MANGA) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_POPULAR_MANGA,
                sourceId = sourceId,
                page = page,
            )
        }

    suspend fun getLatestUpdates(
        sourceId: Long,
        page: Int = 1,
    ): MihonMangasPageDto =
        callDecoded(MihonWorkerRequest.ACTION_LATEST_UPDATES) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_LATEST_UPDATES,
                sourceId = sourceId,
                page = page,
            )
        }

    suspend fun getSearchManga(
        sourceId: Long,
        query: String,
        page: Int = 1,
        filters: List<MihonFilterDto>? = null,
    ): MihonMangasPageDto =
        callDecoded(MihonWorkerRequest.ACTION_SEARCH_MANGA) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_SEARCH_MANGA,
                sourceId = sourceId,
                query = query,
                page = page,
                filters = filters,
            )
        }

    suspend fun getFilters(sourceId: Long): List<MihonFilterDto> =
        callDecoded(MihonWorkerRequest.ACTION_GET_FILTERS) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_GET_FILTERS,
                sourceId = sourceId,
            )
        }

    suspend fun getMangaDetails(
        sourceId: Long,
        manga: MihonMangaDto,
    ): MihonMangaDto =
        callDecoded(MihonWorkerRequest.ACTION_MANGA_DETAILS) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_MANGA_DETAILS,
                sourceId = sourceId,
                manga = manga,
            )
        }

    suspend fun getChapterList(
        sourceId: Long,
        manga: MihonMangaDto,
    ): List<MihonChapterDto> =
        callDecoded(MihonWorkerRequest.ACTION_CHAPTER_LIST) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_CHAPTER_LIST,
                sourceId = sourceId,
                manga = manga,
            )
        }

    suspend fun getPageList(
        sourceId: Long,
        chapter: MihonChapterDto,
    ): List<MihonPageDto> =
        callDecoded(MihonWorkerRequest.ACTION_PAGE_LIST) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_PAGE_LIST,
                sourceId = sourceId,
                chapter = chapter,
            )
        }

    suspend fun resolveImageUrl(
        sourceId: Long,
        page: MihonPageDto,
    ): String =
        callDecoded(MihonWorkerRequest.ACTION_RESOLVE_IMAGE_URL) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_RESOLVE_IMAGE_URL,
                sourceId = sourceId,
                pageItem = page,
            )
        }

    suspend fun fetchImage(
        sourceId: Long?,
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): MihonImageBytesDto =
        callDecoded(MihonWorkerRequest.ACTION_FETCH_IMAGE, timeoutMs = 45_000L) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_FETCH_IMAGE,
                sourceId = sourceId,
                imageUrl = url,
                imageHeaders = headers,
            )
        }

    suspend fun getPreferences(sourceId: Long): List<MihonPreferenceSchemaDto> =
        callDecoded(MihonWorkerRequest.ACTION_GET_PREFERENCES) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_GET_PREFERENCES,
                sourceId = sourceId,
            )
        }

    suspend fun setPreference(
        sourceId: Long,
        key: String,
        valueJson: String,
    ): Boolean =
        callDecoded(MihonWorkerRequest.ACTION_SET_PREFERENCE) { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_SET_PREFERENCE,
                sourceId = sourceId,
                prefKey = key,
                prefValueJson = valueJson,
            )
        }

    suspend fun syncCookies(cookies: List<MihonCookieDto>): Boolean {
        val req = MihonWorkerRequest(
            id = nextRequestId.getAndIncrement(),
            action = MihonWorkerRequest.ACTION_SYNC_COOKIES,
            cookies = cookies,
        )
        return processManager.sendRequest(req, 15_000L).success
    }

    suspend fun memorySnapshot(): MihonMemorySnapshotDto =
        callDecoded(MihonWorkerRequest.ACTION_MEMORY_SNAPSHOT) { id ->
            MihonWorkerRequest(id = id, action = MihonWorkerRequest.ACTION_MEMORY_SNAPSHOT)
        }

    override fun close() {
        loadedArchives.clear()
        processManager.close()
    }
}
