package com.lagradost.mihon.runtime

import android.content.Context
import android.webkit.WebView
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
import com.lagradost.mihon.ipc.MihonSourceDto
import eu.kanade.tachiyomi.App
import eu.kanade.tachiyomi.createAppModule
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import eu.kanade.tachiyomi.network.interceptor.CloudflareSolverBridge
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Cookie
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import suwayomi.tachidesk.manga.impl.util.BytecodeEditor
import suwayomi.tachidesk.manga.impl.util.PackageTools
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import xyz.nulldev.androidcompat.AndroidCompat
import xyz.nulldev.androidcompat.AndroidCompatInitializer
import xyz.nulldev.androidcompat.androidCompatModule
import xyz.nulldev.androidcompat.pm.InstalledPackage
import xyz.nulldev.androidcompat.webkit.WorkerWebViewProvider
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Isolated Mihon extension runtime managing APK/DEX loading, Koin/Injekt wiring,
 * and source execution inside a sandboxed or test environment.
 */
object MihonEngine {
    private data class LoadedExtensionRecord(
        val dto: MihonExtensionDto,
        val jarPath: Path,
        val sourceIds: List<Long>,
    )

    private class MangaLockEntry(
        val mutex: Mutex = Mutex(),
        var refs: Int = 0,
    )

    private val lifecycleMutex = Mutex()
    private val loadedExtensions = ConcurrentHashMap<String, LoadedExtensionRecord>()
    private val loadedSources = ConcurrentHashMap<Long, Source>()
    private val sourceToPkgName = ConcurrentHashMap<Long, String>()
    private val mangaLockGuard = Any()
    private val mangaUpdateLocks = HashMap<String, MangaLockEntry>()

    @Volatile
    private var initializedRootDir: Path? = null

    fun initialize(
        compatRootDir: File,
        cloudflareBridge: CloudflareSolverBridge? = null,
        webViewLoadHook: ((WebView, String, Map<String, String>) -> Unit)? = null,
    ) {
        synchronized(this) {
            if (initializedRootDir == compatRootDir.toPath() && GlobalContext.getOrNull() != null) {
                CloudflareInterceptor.solverBridge = cloudflareBridge
                WorkerWebViewProvider.onLoadUrlRequest = webViewLoadHook
                return
            }

            if (GlobalContext.getOrNull() != null) {
                shutdownInternal()
            }

            CloudflareInterceptor.solverBridge = cloudflareBridge
            WorkerWebViewProvider.onLoadUrlRequest = webViewLoadHook

            AndroidCompatInitializer().init(compatRootDir)
            val app = App()
            startKoin {
                modules(
                    createAppModule(app),
                    androidCompatModule(),
                )
            }
            AndroidCompat().startApp(app)
            Injekt.get<NetworkHelper>().onUserAgentUpdated = {
                unloadSourceInstancesKeepExtensions()
            }
            initializedRootDir = compatRootDir.toPath()
        }
    }

    private fun unloadSourceInstancesKeepExtensions() {
        // Sources bind HttpSource.headers lazily; extension classes stay loaded cleanly.
    }

    suspend fun loadExtension(
        apkOrJarFile: File,
        translatedJarCacheFile: File? = null,
    ): MihonExtensionDto = lifecycleMutex.withLock {
        val path = apkOrJarFile.toPath()
        require(Files.exists(path)) { "Extension archive does not exist: ${apkOrJarFile.absolutePath}" }

        val isApk = apkOrJarFile.extension.equals("apk", ignoreCase = true)
        val pkgName: String
        val extDisplayName: String
        val versionName: String
        val versionCode: Int
        val rawSourceClass: String
        val isNsfw: Boolean
        val libVersion: String

        if (isApk) {
            val pkgInfo = PackageTools.getPackageInfo(path)
            pkgName = pkgInfo.packageName?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("APK has blank packageName: ${apkOrJarFile.name}")
            val metaData = pkgInfo.applicationInfo?.metaData
            rawSourceClass = metaData?.getString(PackageTools.METADATA_SOURCE_CLASS)
                ?.takeIf { it.isNotBlank() }
                ?: metaData?.getString(PackageTools.METADATA_SOURCE_FACTORY)?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Missing ${PackageTools.METADATA_SOURCE_CLASS} metadata in $pkgName")
            extDisplayName = metaData?.getString(PackageTools.METADATA_NAME)
                ?.takeIf { it.isNotBlank() }
                ?: pkgInfo.applicationInfo?.nonLocalizedLabel?.toString()?.takeIf { it.isNotBlank() }
                ?: pkgName
            versionName = pkgInfo.versionName ?: "0.0"
            versionCode = pkgInfo.versionCode
            isNsfw = metaData?.getString(PackageTools.METADATA_NSFW) == "1"
            libVersion = metaData?.getString(PackageTools.METADATA_EXTENSION_LIB) ?: ""
        } else {
            val manifest = PackageTools.getJarManifest(path)
            pkgName = manifest.packageName.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("JAR manifest has blank packageName: ${apkOrJarFile.name}")
            val metaList = manifest.application?.metaData.orEmpty()
            rawSourceClass = metaList.firstOrNull { it.name == PackageTools.METADATA_SOURCE_CLASS }?.value
                ?.takeIf { it.isNotBlank() }
                ?: metaList.firstOrNull { it.name == PackageTools.METADATA_SOURCE_FACTORY }?.value
                ?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Missing ${PackageTools.METADATA_SOURCE_CLASS} metadata in $pkgName")
            extDisplayName = metaList.firstOrNull { it.name == PackageTools.METADATA_NAME }?.value
                ?.takeIf { it.isNotBlank() }
                ?: manifest.application?.label?.takeIf { it.isNotBlank() }
                ?: pkgName
            versionName = manifest.versionName ?: "0.0"
            versionCode = manifest.versionCode ?: 0
            isNsfw = metaList.firstOrNull { it.name == PackageTools.METADATA_NSFW }?.value == "1"
            libVersion = metaList.firstOrNull { it.name == PackageTools.METADATA_EXTENSION_LIB }?.value ?: ""
        }

        val targetJar = (translatedJarCacheFile ?: File(File(compatTranslatedDir(), pkgName), "$pkgName.jar")).toPath()
        val loadableJar: Path = if (isApk) {
            Files.createDirectories(targetJar.parent)
            if (!Files.exists(targetJar) || Files.size(targetJar) == 0L) {
                PackageTools.dex2jar(path, targetJar, targetJar.parent)
            } else {
                val expectedStamp = BytecodeEditor.stampForSource(path)
                if (!BytecodeEditor.isUpToDate(targetJar, expectedStamp)) {
                    BytecodeEditor.fixAndroidClasses(targetJar, expectedStamp)
                }
            }
            targetJar
        } else {
            // Rewritten copies live inside compatTranslatedDir because source archives in .cas/mihon/ are read-only in AppContainer.
            BytecodeEditor.ensureTransformedJar(path, targetJar)
        }

        unloadLocked(pkgName)

        val classNames = rawSourceClass
            .split(";")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map { className ->
                if (className.startsWith(".")) "$pkgName$className" else className
            }

        val sources = mutableListOf<Source>()
        for (fqcn in classNames) {
            when (val instance = PackageTools.loadExtensionSources(loadableJar, fqcn)) {
                is Source -> sources += instance
                is SourceFactory -> sources += instance.createSources()
                else -> throw IllegalStateException("Class $fqcn in $pkgName does not implement Source or SourceFactory")
            }
        }

        val sourceDtos = sources.map { src ->
            loadedSources[src.id] = src
            sourceToPkgName[src.id] = pkgName
            src.toDto(pkgName)
        }

        val extDto = MihonExtensionDto(
            pkgName = pkgName,
            name = extDisplayName,
            versionName = versionName,
            versionCode = versionCode,
            lang = sources.firstOrNull()?.lang ?: "",
            isNsfw = isNsfw,
            libVersion = libVersion,
            sources = sourceDtos,
        )

        loadedExtensions[pkgName] = LoadedExtensionRecord(
            dto = extDto,
            jarPath = loadableJar,
            sourceIds = sources.map { it.id },
        )
        extDto
    }

    private fun compatTranslatedDir(): File {
        val root = initializedRootDir?.toFile() ?: File(System.getProperty("java.io.tmpdir"), "mihon-compat")
        return File(root, "translated-jars").apply { mkdirs() }
    }

    suspend fun unloadExtension(pkgName: String): Boolean = lifecycleMutex.withLock {
        unloadLocked(pkgName)
    }

    private fun unloadLocked(pkgName: String): Boolean {
        val existing = loadedExtensions.remove(pkgName) ?: return false
        existing.sourceIds.forEach { sourceId ->
            loadedSources.remove(sourceId)
            sourceToPkgName.remove(sourceId)
        }
        val jarStillUsed = loadedExtensions.values.any { it.jarPath == existing.jarPath }
        if (!jarStillUsed) {
            PackageTools.unloadJar(existing.jarPath)
        }
        return true
    }

    fun shutdown() {
        synchronized(this) {
            shutdownInternal()
            initializedRootDir = null
        }
    }

    private fun shutdownInternal() {
        unloadAll()
        if (GlobalContext.getOrNull() != null) {
            runCatching { Injekt.get<NetworkHelper>().shutdown() }
            runCatching { stopKoin() }
        }
    }

    fun unloadAll() {
        loadedExtensions.keys.toList().forEach { pkg ->
            unloadLocked(pkg)
        }
    }

    fun getLoadedExtensions(): List<MihonExtensionDto> = loadedExtensions.values.map { it.dto }

    suspend fun fetchRepoCatalog(repoUrl: String): com.lagradost.mihon.ipc.MihonRepoCatalogDto =
        MihonRepoClient.fetchCatalog(repoUrl)

    fun getSource(sourceId: Long): Source =
        loadedSources[sourceId] ?: throw NoSuchElementException("Mihon source $sourceId is not loaded")

    fun getFilters(sourceId: Long): List<MihonFilterDto> {
        val source = getSource(sourceId)
        return MihonFilterMapper.toDtoList(source.getFilterList())
    }

    suspend fun getPopularManga(
        sourceId: Long,
        page: Int,
    ): MihonMangasPageDto {
        val source = getSource(sourceId)
        val result = source.getPopularManga(page)
        return MihonMangasPageDto(
            mangas = result.mangas.map { it.toDto(sourceId) },
            hasNextPage = result.hasNextPage,
        )
    }

    suspend fun getLatestUpdates(
        sourceId: Long,
        page: Int,
    ): MihonMangasPageDto {
        val source = getSource(sourceId)
        require(source.supportsLatest) { "Source ${source.name} does not support latest updates" }
        val result = source.getLatestUpdates(page)
        return MihonMangasPageDto(
            mangas = result.mangas.map { it.toDto(sourceId) },
            hasNextPage = result.hasNextPage,
        )
    }

    suspend fun getSearchManga(
        sourceId: Long,
        query: String,
        page: Int,
        filters: List<MihonFilterDto>? = null,
    ): MihonMangasPageDto {
        val source = getSource(sourceId)
        val filterList = MihonFilterMapper.applyDtos(source.getFilterList(), filters)
        val result = source.getSearchManga(page, query, filterList)
        return MihonMangasPageDto(
            mangas = result.mangas.map { it.toDto(sourceId) },
            hasNextPage = result.hasNextPage,
        )
    }

    private suspend fun <T> withMangaUpdateLock(
        sourceId: Long,
        mangaUrl: String,
        block: suspend () -> T,
    ): T {
        val key = "$sourceId|$mangaUrl"
        val entry = synchronized(mangaLockGuard) {
            mangaUpdateLocks.getOrPut(key) { MangaLockEntry() }.also { it.refs++ }
        }
        return try {
            entry.mutex.withLock { block() }
        } finally {
            synchronized(mangaLockGuard) {
                entry.refs--
                if (entry.refs <= 0) {
                    mangaUpdateLocks.remove(key, entry)
                }
            }
        }
    }

    suspend fun getMangaDetails(
        sourceId: Long,
        mangaDto: MihonMangaDto,
    ): MihonMangaDto = withMangaUpdateLock(sourceId, mangaDto.url) {
        val source = getSource(sourceId)
        val update = source.getMangaUpdate(
            manga = mangaDto.toSManga(),
            chapters = emptyList(),
            fetchDetails = true,
            fetchChapters = false,
        )
        update.manga.toDto(
            sourceId = sourceId,
            fallbackUrl = mangaDto.url,
            fallbackTitle = mangaDto.title,
            fallbackThumbnail = mangaDto.thumbnailUrl,
        )
    }

    suspend fun getChapterList(
        sourceId: Long,
        mangaDto: MihonMangaDto,
    ): List<MihonChapterDto> = withMangaUpdateLock(sourceId, mangaDto.url) {
        val source = getSource(sourceId)
        val update = source.getMangaUpdate(
            manga = mangaDto.toSManga(),
            chapters = emptyList(),
            fetchDetails = false,
            fetchChapters = true,
        )
        update.chapters.map { it.toDto() }
    }

    suspend fun getPageList(
        sourceId: Long,
        chapterDto: MihonChapterDto,
    ): List<MihonPageDto> {
        val source = getSource(sourceId)
        val pages = source.getPageList(chapterDto.toSChapter())
        val defaultHeaders = if (source is HttpSource) source.headers.toMap() else emptyMap()
        return pages.mapIndexed { idx, p ->
            val resolvedUrl = if (!p.imageUrl.isNullOrBlank()) {
                p.imageUrl
            } else if (source is HttpSource && p.url.isNotBlank()) {
                runCatching { source.getImageUrl(p) }.getOrNull()
            } else {
                p.imageUrl
            }
            MihonPageDto(
                index = if (p.index >= 0) p.index else idx,
                url = p.url,
                imageUrl = resolvedUrl,
                headers = defaultHeaders,
            )
        }
    }

    suspend fun resolveImageUrl(
        sourceId: Long,
        pageDto: MihonPageDto,
    ): String {
        if (!pageDto.imageUrl.isNullOrBlank()) return pageDto.imageUrl!!
        val source = getSource(sourceId)
        val page = Page(index = pageDto.index, url = pageDto.url, imageUrl = pageDto.imageUrl)
        return if (source is HttpSource) {
            source.getImageUrl(page)
        } else {
            pageDto.url
        }
    }

    suspend fun fetchImage(
        sourceId: Long?,
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): MihonImageBytesDto {
        val source = sourceId?.let { loadedSources[it] }
        val response = if (source is HttpSource && headers.isEmpty()) {
            source.getImage(Page(index = 0, url = url, imageUrl = url))
        } else {
            val client = (source as? HttpSource)?.client ?: Injekt.get<NetworkHelper>().client
            val headerBuilder = Headers.Builder()
            if (source is HttpSource) {
                headerBuilder.addAll(source.headers)
            }
            headers.forEach { (k, v) -> headerBuilder[k] = v }
            client.newCall(GET(url, headerBuilder.build())).awaitSuccess()
        }
        return response.use { resp ->
            val bytes = resp.body.bytes()
            val contentType = resp.header("Content-Type") ?: "image/jpeg"
            MihonImageBytesDto(
                base64Data = Base64.getEncoder().encodeToString(bytes),
                contentType = contentType,
            )
        }
    }

    fun getPreferences(sourceId: Long): List<MihonPreferenceSchemaDto> {
        val source = getSource(sourceId) as? ConfigurableSource ?: return emptyList()
        return MihonPreferenceMapper.readSchemas(source)
    }

    fun setPreference(
        sourceId: Long,
        key: String,
        valueJson: String,
    ): Boolean {
        val source = getSource(sourceId) as? ConfigurableSource ?: return false
        return MihonPreferenceMapper.applyPreference(source, key, valueJson)
    }

    fun syncCookies(cookies: List<MihonCookieDto>) {
        if (cookies.isEmpty()) return
        val store = Injekt.get<NetworkHelper>().cookieStore
        cookies.groupBy { it.domain.removePrefix(".") }.forEach { (domain, list) ->
            val url = "https://$domain/".toHttpUrlOrNull() ?: return@forEach
            val okCookies = list.mapNotNull { dto ->
                runCatching {
                    val b = Cookie.Builder()
                        .name(dto.name)
                        .value(dto.value)
                        .path(dto.path.ifBlank { "/" })
                    if (dto.hostOnly) b.hostOnlyDomain(domain) else b.domain(domain)
                    dto.expiresAt?.let { b.expiresAt(it) }
                    if (dto.secure) b.secure()
                    if (dto.httpOnly) b.httpOnly()
                    b.build()
                }.getOrNull()
            }
            if (okCookies.isNotEmpty()) {
                store.addAll(url, okCookies)
            }
        }
    }

    fun memorySnapshot(): MihonMemorySnapshotDto {
        val mem = ManagementFactory.getMemoryMXBean()
        val heap = mem.heapMemoryUsage
        val nonHeap = mem.nonHeapMemoryUsage
        val metaspace = ManagementFactory.getMemoryPoolMXBeans()
            .firstOrNull { it.name == "Metaspace" }
            ?.usage
        return MihonMemorySnapshotDto(
            heapUsedBytes = heap.used,
            heapMaxBytes = heap.max,
            nonHeapUsedBytes = nonHeap.used,
            metaspaceUsedBytes = metaspace?.used ?: 0L,
            metaspaceMaxBytes = metaspace?.max ?: 0L,
            loadedExtensions = loadedExtensions.size,
            loadedSources = loadedSources.size,
        )
    }

    private fun Source.toDto(pkgName: String): MihonSourceDto =
        MihonSourceDto(
            id = id,
            name = name,
            lang = lang,
            baseUrl = (this as? HttpSource)?.baseUrl ?: "",
            supportsLatest = supportsLatest,
            isConfigurable = this is ConfigurableSource,
            hasFilters = getFilterList().list.isNotEmpty(),
            pkgName = pkgName,
        )

    private fun SManga.toDto(
        sourceId: Long,
        fallbackUrl: String = "",
        fallbackTitle: String = "",
        fallbackThumbnail: String? = null,
    ): MihonMangaDto {
        val resolvedUrl = runCatching { url }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallbackUrl
        val resolvedTitle = runCatching { title }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallbackTitle
        val encodedMemo = runCatching { Json.encodeToString(JsonObject.serializer(), memo) }.getOrDefault("{}")
        return MihonMangaDto(
            url = resolvedUrl,
            title = resolvedTitle,
            artist = artist,
            author = author,
            description = description,
            genre = genre,
            status = status,
            thumbnailUrl = thumbnail_url ?: fallbackThumbnail,
            updateStrategy = update_strategy.name,
            initialized = initialized,
            sourceId = sourceId,
            memoJson = encodedMemo,
        )
    }

    private fun MihonMangaDto.toSManga(): SManga =
        SManga.create().apply {
            this.url = this@toSManga.url
            this.title = this@toSManga.title
            this.artist = this@toSManga.artist
            this.author = this@toSManga.author
            this.description = this@toSManga.description
            this.genre = this@toSManga.genre
            this.status = this@toSManga.status
            this.thumbnail_url = this@toSManga.thumbnailUrl
            this.initialized = this@toSManga.initialized
            this.memo = decodeMemoObject(this@toSManga.memoJson)
        }

    private fun SChapter.toDto(): MihonChapterDto =
        MihonChapterDto(
            url = url,
            name = name,
            dateUpload = date_upload,
            chapterNumber = chapter_number,
            scanlator = scanlator,
            memoJson = runCatching { Json.encodeToString(JsonObject.serializer(), memo) }.getOrDefault("{}"),
        )

    private fun MihonChapterDto.toSChapter(): SChapter =
        SChapter.create().apply {
            this.url = this@toSChapter.url
            this.name = this@toSChapter.name
            this.date_upload = this@toSChapter.dateUpload
            this.chapter_number = this@toSChapter.chapterNumber
            this.scanlator = this@toSChapter.scanlator
            this.memo = decodeMemoObject(this@toSChapter.memoJson)
        }

    private fun decodeMemoObject(raw: String): JsonObject {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "{}") return JsonObject(emptyMap())
        return runCatching { Json.parseToJsonElement(trimmed).jsonObject }
            .getOrDefault(JsonObject(emptyMap()))
    }
}
