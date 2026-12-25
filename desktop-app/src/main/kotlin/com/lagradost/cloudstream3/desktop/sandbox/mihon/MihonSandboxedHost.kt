package com.lagradost.cloudstream3.desktop.sandbox.mihon

import com.lagradost.cloudstream3.desktop.core.preference.PreferenceKeys
import com.lagradost.cloudstream3.desktop.network.NetworkHealthMonitor
import com.lagradost.cloudstream3.desktop.repo.ExtensionUpdateCoordinator
import com.lagradost.cloudstream3.desktop.sandbox.cache.BoundedExtensionWorkingSet
import com.lagradost.cloudstream3.desktop.sandbox.cache.DesktopExtensionMemoryBudget
import com.lagradost.cloudstream3.desktop.sandbox.cache.MemoryPressure
import com.lagradost.cloudstream3.desktop.sandbox.cache.WorkingSetMemoryUsage
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.common.logging.AppLogger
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
        internal const val MAX_CRASH_RESTORE_EXTENSIONS = 2
        private const val IDLE_SWEEP_INTERVAL_MS = 30_000L
        private const val CRITICAL_RECYCLE_METASPACE_RATIO = 0.90

        @Volatile
        private var initializedInstance: MihonSandboxedHost? = null

        val instance: MihonSandboxedHost
            get() = initializedInstance ?: synchronized(this) {
                initializedInstance ?: MihonSandboxedHost().also { initializedInstance = it }
            }

        fun closeIfInitialized() {
            val existing = initializedInstance ?: return
            synchronized(this) {
                initializedInstance = null
            }
            existing.close()
        }
    }

    data class ExtensionMount(
        val archiveFile: File,
        val translatedJarCache: File? = null,
        val pkgName: String = "",
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val lifecycleMutex = Mutex()
    private val nextRequestId = AtomicLong(1L)
    private val loadedArchives = ConcurrentHashMap<String, ExtensionMount>()
    private val sourceToPkgName = ConcurrentHashMap<Long, String>()

    @Volatile
    private var sourceArchiveResolver: ((Long) -> ExtensionMount?)? = null

    internal val workingSet = BoundedExtensionWorkingSet<String>(
        maxResidentProvider = {
            DesktopExtensionMemoryBudget.baseMaxResident(isMihon = true)
        },
        idlePolicyProvider = {
            DesktopExtensionMemoryBudget.DEFAULT_IDLE_POLICY
        },
    )

    private val processManager: MihonProcessManager = MihonProcessManager(
        containerName = containerName,
        memoryLimitBytes = memoryLimitBytes,
        scope = scope,
        onPostLaunch = { onWorkerStarted() },
    )

    init {
        scope.launch {
            while (isActive) {
                delay(IDLE_SWEEP_INTERVAL_MS)
                if (!processManager.isAlive()) {
                    workingSet.resetIdleShutdownClock()
                    continue
                }
                try {
                    if (workingSet.residentSize() > 0) {
                        val sweep = workingSet.evictIdleEntries(
                            onEvict = { evictPkg -> unloadExtensionFromWorkerOnly(evictPkg) },
                            queryMemory = ::queryWorkerMemoryUsage,
                        )
                        if (sweep.evictedKeys.isNotEmpty()) {
                            AppLogger.i(
                                "MihonSandboxedHost",
                                "Idle sweep evicted ${sweep.evictedKeys.size} Mihon extension(s) (${sweep.remainingResident} resident)",
                            )
                        }
                        if (sweep.remainingResident == 0 &&
                            workingSet.totalPins() == 0 &&
                            sweep.pressure == MemoryPressure.CRITICAL &&
                            sweep.maxRatio >= CRITICAL_RECYCLE_METASPACE_RATIO
                        ) {
                            AppLogger.w("MihonSandboxedHost", "Mihon worker remained critically constrained while idle (${String.format("%.2f", sweep.maxRatio)}); recycling worker process.")
                            processManager.recycleWorker()
                            workingSet.resetIdleShutdownClock()
                            continue
                        }
                    }
                    val shutdownGraceNs = DesktopExtensionMemoryBudget.IDLE_WORKER_SHUTDOWN_GRACE_NS
                    if (workingSet.residentSize() == 0 &&
                        workingSet.totalPins() == 0 &&
                        processManager.recycleIfIdle {
                            workingSet.shouldShutdownIdleWorker(graceNs = shutdownGraceNs)
                        }
                    ) {
                        workingSet.resetIdleShutdownClock()
                        AppLogger.i("MihonSandboxedHost", "Shut down idle Mihon worker process to reclaim memory.")
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    AppLogger.d("MihonSandboxedHost", "Idle sweep note: ${t.message}")
                }
            }
        }
    }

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
        val restoreKeys = workingSet.keysToRestoreAfterCrash(MAX_CRASH_RESTORE_EXTENSIONS)
        val restoreSet = restoreKeys.toSet()
        workingSet.snapshotResidentKeys().forEach { key ->
            if (key !in restoreSet) workingSet.markUnloaded(key)
        }
        loadedArchives.entries.removeIf { it.key !in restoreSet }

        for (pkg in restoreKeys) {
            val mount = loadedArchives[pkg] ?: continue
            val outcome = runCatching {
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
            val resp = outcome.getOrNull()
            if (resp != null && resp.success) {
                workingSet.markResident(pkg)
            } else {
                workingSet.markUnloaded(pkg)
            }
        }
    }

    fun registerSourceArchiveResolver(resolver: (Long) -> ExtensionMount?) {
        sourceArchiveResolver = resolver
    }

    fun setPrimaryExtensions(pkgNames: Collection<String>) {
        workingSet.setPrimaryKeys(pkgNames)
    }

    suspend fun start() = processManager.ensureStarted()

    fun isAlive(): Boolean = processManager.isAlive()

    private suspend fun tryMemorySnapshot(): MihonMemorySnapshotDto? {
        val resp = runCatching {
            processManager.sendIfAlive(
                MihonWorkerRequest(
                    id = nextRequestId.getAndIncrement(),
                    action = MihonWorkerRequest.ACTION_MEMORY_SNAPSHOT,
                ),
                timeoutMs = 2_500L,
                recycleOnTimeout = false,
            )
        }.getOrNull() ?: return null
        val payload = resp.takeIf { it.success }?.payloadJson ?: return null
        return runCatching { MihonProtocolSerializer.decode<MihonMemorySnapshotDto>(payload) }.getOrNull()
    }

    private suspend fun queryWorkerMemoryUsage(): WorkingSetMemoryUsage? {
        val snap = tryMemorySnapshot() ?: return null
        val maxMeta = if (snap.metaspaceMaxBytes > 0L) snap.metaspaceMaxBytes else 320L * 1024L * 1024L
        val usedMeta = if (snap.metaspaceUsedBytes > 0L) snap.metaspaceUsedBytes else snap.nonHeapUsedBytes
        return WorkingSetMemoryUsage(
            heapUsedBytes = snap.heapUsedBytes,
            heapMaxBytes = snap.heapMaxBytes,
            nonHeapUsedBytes = usedMeta,
            nonHeapMaxBytes = maxMeta,
        )
    }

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

    private suspend inline fun <reified T> callSourceDecoded(
        sourceId: Long,
        action: String,
        operationLabel: String,
        timeoutMs: Long = 30_000L,
        crossinline buildRequest: (Long) -> MihonWorkerRequest,
    ): T {
        val initialPkg = sourceToPkgName[sourceId]
        val initialMount = initialPkg?.let { loadedArchives[it] } ?: sourceArchiveResolver?.invoke(sourceId)
        val initialWaitPkg = initialMount?.pkgName?.ifBlank { initialPkg ?: "" } ?: initialPkg
        val waitKeys = buildList {
            if (!initialWaitPkg.isNullOrBlank()) add(ExtensionUpdateCoordinator.mihonLookupKey(initialWaitPkg))
            initialMount?.archiveFile?.let { add(ExtensionUpdateCoordinator.jarLookupKey(it)) }
        }
        ExtensionUpdateCoordinator.awaitIfUpdating(waitKeys) { flight ->
            AppToastManager.showInfo(
                "Extension '${flight.displayName}' is being updated, please wait...",
                durationMs = 4000L,
            )
        }

        val existingPkg = sourceToPkgName[sourceId]
        val mount = existingPkg?.let { loadedArchives[it] } ?: sourceArchiveResolver?.invoke(sourceId)
        val pkgName = mount?.pkgName?.ifBlank { existingPkg ?: "" } ?: existingPkg

        return NetworkHealthMonitor.trackOperation(operationLabel) {
            if (pkgName != null && mount != null && mount.archiveFile.isFile) {
                workingSet.withLease(
                    key = pkgName,
                    ensureMounted = { loadExtensionIntoWorker(mount.archiveFile, mount.translatedJarCache) },
                    onEvict = { evictPkg -> unloadExtensionFromWorkerOnly(evictPkg) },
                    queryMemory = ::queryWorkerMemoryUsage,
                ) {
                    callDecoded(action, timeoutMs, buildRequest)
                }
            } else {
                callDecoded(action, timeoutMs, buildRequest)
            }
        }
    }

    suspend fun ping(timeoutMs: Long = 15_000L): Boolean {
        val req = MihonWorkerRequest(id = nextRequestId.getAndIncrement(), action = MihonWorkerRequest.ACTION_PING)
        return processManager.sendRequest(req, timeoutMs).success
    }

    suspend fun reinitForProfile(profileId: Int) = lifecycleMutex.withLock {
        loadedArchives.clear()
        sourceToPkgName.clear()
        workingSet.clear()
        workingSet.clearPrimaryKeys()
        MihonResponseCache.clearAll()
        processManager.recycleWorker()
        // ensureStarted() invokes onWorkerStarted() which sends ACTION_PING + ACTION_INIT for profileId.
        processManager.ensureStarted()
    }

    suspend fun fetchRepoCatalog(repoUrl: String): MihonRepoCatalogDto =
        NetworkHealthMonitor.trackOperation("Fetching manga repository") {
            callDecoded(MihonWorkerRequest.ACTION_FETCH_REPO, timeoutMs = 45_000L) { id ->
                MihonWorkerRequest(
                    id = id,
                    action = MihonWorkerRequest.ACTION_FETCH_REPO,
                    repoUrl = repoUrl,
                )
            }
        }

    suspend fun loadExtension(
        archiveFile: File,
        translatedJarCache: File? = null,
        pkgNameHint: String? = null,
        forceReload: Boolean = false,
    ): MihonExtensionDto {
        val resolvedHint = pkgNameHint?.takeIf { it.isNotBlank() }
            ?: run {
                val canonical = runCatching { archiveFile.canonicalPath }.getOrDefault(archiveFile.absolutePath)
                loadedArchives.entries.firstOrNull { (_, mount) ->
                    runCatching { mount.archiveFile.canonicalPath }.getOrDefault(mount.archiveFile.absolutePath) == canonical
                }?.key
            }
        if (resolvedHint != null) {
            var loadedDto: MihonExtensionDto? = null
            workingSet.mountIfNeeded(
                key = resolvedHint,
                forceReload = forceReload,
                ensureMounted = { loadedDto = loadExtensionIntoWorker(archiveFile, translatedJarCache) },
                onEvict = { evictPkg -> unloadExtensionFromWorkerOnly(evictPkg) },
                queryMemory = ::queryWorkerMemoryUsage,
            )
            loadedDto?.let { return it }
            if (loadedArchives.containsKey(resolvedHint) && !forceReload) {
                getLoadedExtensions().firstOrNull { it.pkgName == resolvedHint }?.let { return it }
            }
        }

        val usage = if (workingSet.residentSize() >= 1) queryWorkerMemoryUsage() else null
        val dynamicCap = workingSet.estimateDynamicCapacity(usage)
        val pressure = usage?.pressureLevel(0.72, 0.85) ?: MemoryPressure.NORMAL
        val targetBeforeMount = (dynamicCap - 1).coerceAtLeast(0)
        workingSet.trimToBudget(
            pressure = if (pressure == MemoryPressure.CRITICAL) MemoryPressure.CRITICAL else MemoryPressure.NORMAL,
            targetCount = targetBeforeMount,
            onEvict = { evictPkg -> unloadExtensionFromWorkerOnly(evictPkg) },
        )
        val ext = loadExtensionIntoWorker(archiveFile, translatedJarCache)
        workingSet.markResident(ext.pkgName)
        return ext
    }

    private suspend fun loadExtensionIntoWorker(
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
        val mount = ExtensionMount(archiveFile = archiveFile, translatedJarCache = translatedJarCache, pkgName = ext.pkgName)
        loadedArchives[ext.pkgName] = mount
        ext.sources.forEach { src -> sourceToPkgName[src.id] = ext.pkgName }
        ext
    }

    suspend fun unloadExtension(pkgName: String): Boolean {
        return workingSet.withExclusiveDrain(pkgName) {
            workingSet.markUnloaded(pkgName)
            loadedArchives.remove(pkgName)
            val affectedSources = sourceToPkgName.entries.filter { it.value == pkgName }.map { it.key }
            affectedSources.forEach { srcId ->
                sourceToPkgName.remove(srcId)
                MihonResponseCache.invalidateSourceCatalog(srcId)
            }
            unloadExtensionFromWorkerOnly(pkgName)
        }
    }

    private suspend fun unloadExtensionFromWorkerOnly(pkgName: String): Boolean = lifecycleMutex.withLock {
        if (!processManager.isAlive()) return@withLock true
        val req = MihonWorkerRequest(
            id = nextRequestId.getAndIncrement(),
            action = MihonWorkerRequest.ACTION_UNLOAD_EXTENSION,
            pkgName = pkgName,
        )
        try {
            val resp = processManager.sendIfAlive(req, timeoutMs = 5_000L, recycleOnTimeout = true)
            if (resp != null && !resp.success) {
                AppLogger.w("MihonSandboxedHost", "Worker unload rejected for $pkgName: ${resp.error}; recycling worker.")
                processManager.recycleWorker()
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            AppLogger.w("MihonSandboxedHost", "Worker unload failed for $pkgName (${t.message}); recycling worker.")
            processManager.recycleWorker()
        }
        true
    }

    suspend fun getLoadedExtensions(): List<MihonExtensionDto> =
        callDecoded(MihonWorkerRequest.ACTION_GET_LOADED_EXTENSIONS) { id ->
            MihonWorkerRequest(id = id, action = MihonWorkerRequest.ACTION_GET_LOADED_EXTENSIONS)
        }

    suspend fun getPopularManga(
        sourceId: Long,
        page: Int = 1,
        forceRefresh: Boolean = false,
    ): MihonMangasPageDto =
        MihonResponseCache.getOrFetchCatalog(
            sourceId = sourceId,
            feedType = "popular",
            page = page,
            forceRefresh = forceRefresh,
        ) {
            callSourceDecoded(sourceId, MihonWorkerRequest.ACTION_POPULAR_MANGA, "Loading manga catalog") { id ->
                MihonWorkerRequest(
                    id = id,
                    action = MihonWorkerRequest.ACTION_POPULAR_MANGA,
                    sourceId = sourceId,
                    page = page,
                )
            }
        }

    suspend fun getLatestUpdates(
        sourceId: Long,
        page: Int = 1,
        forceRefresh: Boolean = false,
    ): MihonMangasPageDto =
        MihonResponseCache.getOrFetchCatalog(
            sourceId = sourceId,
            feedType = "latest",
            page = page,
            forceRefresh = forceRefresh,
        ) {
            callSourceDecoded(sourceId, MihonWorkerRequest.ACTION_LATEST_UPDATES, "Loading latest chapters") { id ->
                MihonWorkerRequest(
                    id = id,
                    action = MihonWorkerRequest.ACTION_LATEST_UPDATES,
                    sourceId = sourceId,
                    page = page,
                )
            }
        }

    suspend fun getSearchManga(
        sourceId: Long,
        query: String,
        page: Int = 1,
        filters: List<MihonFilterDto>? = null,
        forceRefresh: Boolean = false,
    ): MihonMangasPageDto =
        MihonResponseCache.getOrFetchCatalog(
            sourceId = sourceId,
            feedType = "search",
            query = query,
            filters = filters,
            page = page,
            forceRefresh = forceRefresh,
        ) {
            callSourceDecoded(sourceId, MihonWorkerRequest.ACTION_SEARCH_MANGA, "Searching manga source") { id ->
                MihonWorkerRequest(
                    id = id,
                    action = MihonWorkerRequest.ACTION_SEARCH_MANGA,
                    sourceId = sourceId,
                    query = query,
                    page = page,
                    filters = filters,
                )
            }
        }

    suspend fun getFilters(
        sourceId: Long,
        forceRefresh: Boolean = false,
    ): List<MihonFilterDto> =
        MihonResponseCache.getOrFetchFilters(sourceId = sourceId, forceRefresh = forceRefresh) {
            callSourceDecoded(sourceId, MihonWorkerRequest.ACTION_GET_FILTERS, "Loading source filters") { id ->
                MihonWorkerRequest(
                    id = id,
                    action = MihonWorkerRequest.ACTION_GET_FILTERS,
                    sourceId = sourceId,
                )
            }
        }

    suspend fun getMangaDetails(
        sourceId: Long,
        manga: MihonMangaDto,
        forceRefresh: Boolean = false,
    ): MihonMangaDto =
        MihonResponseCache.getOrFetchMangaDetails(sourceId, manga.url, forceRefresh = forceRefresh) {
            callSourceDecoded(sourceId, MihonWorkerRequest.ACTION_MANGA_DETAILS, "Loading manga details") { id ->
                MihonWorkerRequest(
                    id = id,
                    action = MihonWorkerRequest.ACTION_MANGA_DETAILS,
                    sourceId = sourceId,
                    manga = manga,
                )
            }
        }

    suspend fun getChapterList(
        sourceId: Long,
        manga: MihonMangaDto,
        forceRefresh: Boolean = false,
    ): List<MihonChapterDto> =
        MihonResponseCache.getOrFetchChapterList(sourceId, manga.url, forceRefresh = forceRefresh) {
            callSourceDecoded(sourceId, MihonWorkerRequest.ACTION_CHAPTER_LIST, "Loading chapter list") { id ->
                MihonWorkerRequest(
                    id = id,
                    action = MihonWorkerRequest.ACTION_CHAPTER_LIST,
                    sourceId = sourceId,
                    manga = manga,
                )
            }
        }

    suspend fun getPageList(
        sourceId: Long,
        chapter: MihonChapterDto,
        forceRefresh: Boolean = false,
    ): List<MihonPageDto> =
        MihonResponseCache.getOrFetchPageList(sourceId, chapter.url, forceRefresh = forceRefresh) {
            callSourceDecoded(sourceId, MihonWorkerRequest.ACTION_PAGE_LIST, "Loading chapter pages") { id ->
                MihonWorkerRequest(
                    id = id,
                    action = MihonWorkerRequest.ACTION_PAGE_LIST,
                    sourceId = sourceId,
                    chapter = chapter,
                )
            }
        }

    suspend fun resolveImageUrl(
        sourceId: Long,
        page: MihonPageDto,
    ): String =
        callSourceDecoded(sourceId, MihonWorkerRequest.ACTION_RESOLVE_IMAGE_URL, "Resolving manga image") { id ->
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
        forceRefresh: Boolean = false,
    ): MihonImageBytesDto =
        MihonResponseCache.getOrFetchImage(sourceId, url, headers, forceRefresh = forceRefresh) {
            if (sourceId != null) {
                callSourceDecoded(sourceId, MihonWorkerRequest.ACTION_FETCH_IMAGE, "Fetching manga page", timeoutMs = 45_000L) { id ->
                    MihonWorkerRequest(
                        id = id,
                        action = MihonWorkerRequest.ACTION_FETCH_IMAGE,
                        sourceId = sourceId,
                        imageUrl = url,
                        imageHeaders = headers,
                    )
                }
            } else {
                NetworkHealthMonitor.trackOperation("Fetching manga page") {
                    callDecoded(MihonWorkerRequest.ACTION_FETCH_IMAGE, timeoutMs = 45_000L) { id ->
                        MihonWorkerRequest(
                            id = id,
                            action = MihonWorkerRequest.ACTION_FETCH_IMAGE,
                            sourceId = null,
                            imageUrl = url,
                            imageHeaders = headers,
                        )
                    }
                }
            }
        }

    suspend fun getPreferences(sourceId: Long): List<MihonPreferenceSchemaDto> =
        callSourceDecoded(sourceId, MihonWorkerRequest.ACTION_GET_PREFERENCES, "Loading source settings") { id ->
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
        callSourceDecoded<Boolean>(sourceId, MihonWorkerRequest.ACTION_SET_PREFERENCE, "Updating source settings") { id ->
            MihonWorkerRequest(
                id = id,
                action = MihonWorkerRequest.ACTION_SET_PREFERENCE,
                sourceId = sourceId,
                prefKey = key,
                prefValueJson = valueJson,
            )
        }.also {
            MihonResponseCache.invalidateSourceCatalog(sourceId)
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
        scope.cancel()
        loadedArchives.clear()
        sourceToPkgName.clear()
        workingSet.clear()
        MihonResponseCache.clearAll()
        processManager.close()
    }
}
