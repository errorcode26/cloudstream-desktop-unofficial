package com.lagradost.cloudstream3.desktop.repo.mihon

import com.lagradost.cloudstream3.desktop.core.preference.PreferenceKeys
import com.lagradost.cloudstream3.desktop.init.PluginWarmupState
import com.lagradost.cloudstream3.desktop.network.NetworkHealthMonitor
import com.lagradost.cloudstream3.desktop.network.NetworkMonitor
import com.lagradost.cloudstream3.desktop.profile.ProfileManager
import com.lagradost.cloudstream3.desktop.repo.ExtensionRetryUtils
import com.lagradost.cloudstream3.desktop.repo.ExtensionUpdateCoordinator
import com.lagradost.cloudstream3.desktop.repo.PluginFileUtils
import com.lagradost.cloudstream3.desktop.repo.PluginNetworkClient
import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxSecurityPolicy
import com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonSandboxedHost
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.mihon.ipc.MihonExtensionDto
import com.lagradost.mihon.ipc.MihonProtocolSerializer
import com.lagradost.mihon.ipc.MihonRepoCatalogDto
import com.lagradost.mihon.ipc.MihonRepoExtensionDto
import com.lagradost.mihon.ipc.MihonSourceDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Coordinates per-profile Mihon repositories, shared CAS storage under `extensions/.cas/mihon/`,
 * reference-counted garbage collection, and runtime loading via [MihonSandboxedHost].
 */
object MihonRepositoryManager {
    const val PROFILE_MIHON_REPOS_KEY = "profile_mihon_repos_v1"
    const val PROFILE_MIHON_EXTENSIONS_KEY = "profile_mihon_extensions_v1"
    const val MIHON_CAS_INDEX_KEY = "mihon_cas_blob_index_v1"

    private val mutex = Mutex()

    @Volatile
    internal var extensionsRootProvider: () -> File = { PluginFileUtils.getExtensionsDir() }

    @Volatile
    internal var allProfileIdsProvider: () -> List<Int> = {
        val loaded = ProfileManager.profiles.value.map { it.id }
        if (loaded.isNotEmpty()) loaded else listOf(DesktopDataStore.activeProfileId)
    }

    @Volatile
    internal var workerLoadHook: suspend (File) -> MihonExtensionDto = { file ->
        MihonSandboxedHost.instance.loadExtension(file)
    }

    @Volatile
    internal var workerUnloadHook: suspend (String) -> Boolean = { pkg ->
        MihonSandboxedHost.instance.unloadExtension(pkg)
    }

    @Volatile
    internal var workerFetchRepoHook: suspend (String) -> MihonRepoCatalogDto = { repoUrl ->
        MihonSandboxedHost.instance.fetchRepoCatalog(repoUrl)
    }

    @Volatile
    internal var workerProfileResetHook: suspend (Int) -> Unit = { profileId ->
        MihonSandboxedHost.instance.reinitForProfile(profileId)
    }

    @Volatile
    internal var urlBlockedCheck: (String) -> Boolean = SandboxSecurityPolicy::isBlockedOrPrivateUrl

    @Volatile
    internal var onlineCheckHook: () -> Boolean = { NetworkMonitor.isOnline.value }

    @Volatile
    internal var primaryExtensionsHook: (Collection<String>) -> Unit = { pkgs ->
        MihonSandboxedHost.instance.setPrimaryExtensions(pkgs)
    }

    @Volatile
    internal var registerArchiveResolverHook: ((Long) -> MihonSandboxedHost.ExtensionMount?) -> Unit = { resolver ->
        MihonSandboxedHost.instance.registerSourceArchiveResolver(resolver)
    }

    private val _savedRepos = MutableStateFlow<List<MihonSavedRepoEntry>>(emptyList())
    val savedRepos: StateFlow<List<MihonSavedRepoEntry>> = _savedRepos.asStateFlow()

    private val _catalogByRepo = MutableStateFlow<Map<String, List<MihonRepoExtensionDto>>>(emptyMap())
    val catalogByRepo: StateFlow<Map<String, List<MihonRepoExtensionDto>>> = _catalogByRepo.asStateFlow()

    private val _installedExtensions = MutableStateFlow<List<MihonInstalledExtensionEntry>>(emptyList())
    val installedExtensions: StateFlow<List<MihonInstalledExtensionEntry>> = _installedExtensions.asStateFlow()

    private val _activeSources = MutableStateFlow<List<MihonSourceDto>>(emptyList())
    val activeSources: StateFlow<List<MihonSourceDto>> = _activeSources.asStateFlow()

    fun casDir(): File = File(File(extensionsRootProvider(), ".cas"), "mihon").apply {
        if (!exists()) mkdirs()
    }

    fun casFileFor(
        sha256: String,
        archiveExtension: String = "jar",
    ): File {
        val ext = archiveExtension.lowercase().trim().let { if (it == "apk") "apk" else "jar" }
        return File(casDir(), "${normalizeSha256(sha256)}.$ext")
    }

    private fun catalogCacheFile(): File = File(extensionsRootProvider(), "mihon_repo_cache.json")

    fun normalizeSha256(raw: String?): String {
        val stripped = raw?.trim()?.lowercase()?.removePrefix("sha256:")?.trim() ?: return ""
        return if (stripped.length == 64 && stripped.all { it in '0'..'9' || it in 'a'..'f' }) stripped else ""
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun getProfileRepos(profileId: Int = DesktopDataStore.activeProfileId): List<MihonSavedRepoEntry> {
        val raw = DesktopDataStore.getProfileKey<String>(PROFILE_MIHON_REPOS_KEY, profileId) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            MihonProtocolSerializer.decode<List<MihonSavedRepoEntry>>(raw)
        }.getOrElse {
            AppLogger.w("MihonRepositoryManager: Failed decoding repos for profile $profileId: ${it.message}")
            emptyList()
        }
    }

    private fun saveProfileRepos(
        repos: List<MihonSavedRepoEntry>,
        profileId: Int = DesktopDataStore.activeProfileId,
    ) {
        val deduped = repos.distinctBy { it.repoUrl.trim().trimEnd('/') }
        DesktopDataStore.setProfileKey(PROFILE_MIHON_REPOS_KEY, MihonProtocolSerializer.encode(deduped), profileId)
        if (profileId == DesktopDataStore.activeProfileId) {
            _savedRepos.value = deduped
        }
    }

    fun getProfileExtensions(profileId: Int = DesktopDataStore.activeProfileId): List<MihonInstalledExtensionEntry> {
        val raw = DesktopDataStore.getProfileKey<String>(PROFILE_MIHON_EXTENSIONS_KEY, profileId) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            MihonProtocolSerializer.decode<List<MihonInstalledExtensionEntry>>(raw)
                .filter { normalizeSha256(it.sha256).isNotBlank() }
        }.getOrElse {
            AppLogger.w("MihonRepositoryManager: Failed decoding extensions for profile $profileId: ${it.message}")
            emptyList()
        }
    }

    private fun saveProfileExtensions(
        entries: List<MihonInstalledExtensionEntry>,
        profileId: Int = DesktopDataStore.activeProfileId,
    ) {
        val deduped = entries.distinctBy { it.pkgName }
        DesktopDataStore.setProfileKey(PROFILE_MIHON_EXTENSIONS_KEY, MihonProtocolSerializer.encode(deduped), profileId)
        if (profileId == DesktopDataStore.activeProfileId) {
            _installedExtensions.value = deduped
            _activeSources.value = deduped.flatMap { it.sources }
        }
    }

    private fun readCasIndex(): Map<String, MihonCasBlobRecord> {
        val raw = DesktopDataStore.getKey<String>(MIHON_CAS_INDEX_KEY) ?: return emptyMap()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            MihonProtocolSerializer.decode<Map<String, MihonCasBlobRecord>>(raw)
        }.getOrDefault(emptyMap())
    }

    private fun writeCasIndex(index: Map<String, MihonCasBlobRecord>) {
        DesktopDataStore.setKey(MIHON_CAS_INDEX_KEY, MihonProtocolSerializer.encode(index))
    }

    suspend fun initialize() = withContext(Dispatchers.IO) {
        loadCatalogCacheFromDisk()
        val profileId = DesktopDataStore.activeProfileId
        refreshStateFlows(profileId)
        ensureArchiveResolverRegistered()
        initializeActiveExtensionOnly(profileId)
    }

    fun refreshStateFlows(profileId: Int = DesktopDataStore.activeProfileId) {
        _savedRepos.value = getProfileRepos(profileId)
        val installed = getProfileExtensions(profileId)
        _installedExtensions.value = installed
        _activeSources.value = installed.flatMap { it.sources }
    }

    suspend fun reloadForActiveProfile() = withContext(Dispatchers.IO) {
        val profileId = DesktopDataStore.activeProfileId
        refreshStateFlows(profileId)
        ensureArchiveResolverRegistered()
        runCatching { workerProfileResetHook(profileId) }
        initializeActiveExtensionOnly(profileId)
    }

    fun recordActiveSourceSelection(
        sourceId: Long,
        profileId: Int = DesktopDataStore.activeProfileId,
    ) {
        DesktopDataStore.setProfileKey(PreferenceKeys.PREF_MIHON_LAST_ACTIVE_SOURCE_ID, sourceId, profileId)
        val owner = getProfileExtensions(profileId)
            .firstOrNull { ext -> ext.sources.any { it.id == sourceId } }
        if (owner != null) {
            DesktopDataStore.setProfileKey(PreferenceKeys.PREF_MIHON_LAST_ACTIVE_PKG, owner.pkgName, profileId)
            primaryExtensionsHook(listOf(owner.pkgName))
        }
    }

    internal fun resolveMountForSource(
        sourceId: Long,
        profileId: Int = DesktopDataStore.activeProfileId,
    ): MihonSandboxedHost.ExtensionMount? {
        val entry = getProfileExtensions(profileId)
            .firstOrNull { ext -> ext.sources.any { it.id == sourceId } }
            ?: return null
        val file = casFileFor(entry.sha256, entry.archiveExtension)
        if (!file.isFile) return null
        return MihonSandboxedHost.ExtensionMount(archiveFile = file, pkgName = entry.pkgName)
    }

    private fun ensureArchiveResolverRegistered() {
        registerArchiveResolverHook { sourceId ->
            resolveMountForSource(sourceId, DesktopDataStore.activeProfileId)
        }
    }

    internal fun selectActiveExtensionForProfile(
        profileId: Int,
        installed: List<MihonInstalledExtensionEntry>,
    ): MihonInstalledExtensionEntry? {
        if (installed.isEmpty()) return null
        val lastPkg = DesktopDataStore.getProfileKey<String>(PreferenceKeys.PREF_MIHON_LAST_ACTIVE_PKG, profileId)
        if (!lastPkg.isNullOrBlank()) {
            installed.firstOrNull { it.pkgName.equals(lastPkg, ignoreCase = true) }?.let { return it }
        }
        val lastSourceId = DesktopDataStore.getProfileKey<Long>(PreferenceKeys.PREF_MIHON_LAST_ACTIVE_SOURCE_ID, profileId)
        if (lastSourceId != null && lastSourceId > 0L) {
            installed.firstOrNull { ext -> ext.sources.any { it.id == lastSourceId } }?.let { return it }
        }
        return if (installed.size == 1) installed.first() else null
    }

    private suspend fun initializeActiveExtensionOnly(profileId: Int) {
        val installed = _installedExtensions.value
        val activeEntry = selectActiveExtensionForProfile(profileId, installed) ?: run {
            primaryExtensionsHook(emptyList())
            return
        }
        primaryExtensionsHook(listOf(activeEntry.pkgName))

        if (onlineCheckHook()) {
            val updated = runCatching {
                checkAndApplyActiveExtensionUpdate(activeEntry, profileId)
            }.onFailure {
                AppLogger.d("MihonRepositoryManager", "Active extension update check note for ${activeEntry.pkgName}: ${it.message}")
            }.getOrDefault(false)
            if (updated) return
        }

        val file = casFileFor(activeEntry.sha256, activeEntry.archiveExtension)
        if (file.isFile) {
            try {
                ExtensionRetryUtils.retryOnTransientError(
                    maxAttempts = 2,
                    initialDelayMs = 350L,
                    onRetry = { _, _ -> runCatching { workerUnloadHook(activeEntry.pkgName) } },
                ) {
                    workerLoadHook(file)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                runCatching { workerUnloadHook(activeEntry.pkgName) }
                AppLogger.w("Mihon startup load failed for ${activeEntry.pkgName}: ${e.message}")
                AppToastManager.showError(
                    "Failed to load '${activeEntry.name}': ${ExtensionRetryUtils.formatFailureReason(e)}",
                )
            }
        }
    }

    suspend fun checkAndApplyActiveExtensionUpdate(
        entry: MihonInstalledExtensionEntry,
        profileId: Int = DesktopDataStore.activeProfileId,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!onlineCheckHook()) return@withContext false
        val repoUrl = entry.repoUrl.trim()
        if (repoUrl.isBlank() || repoUrl.equals("local", ignoreCase = true) || urlBlockedCheck(repoUrl)) {
            return@withContext false
        }

        PluginWarmupState.setCheckingUpdates()
        var terminalStateSet = false
        try {
            val catalog = NetworkHealthMonitor.trackOperation("Checking updates for ${entry.name}") {
                ExtensionRetryUtils.retryOnTransientError(maxAttempts = 2) {
                    withTimeoutOrNull(4_000L) {
                        val fetched = workerFetchRepoHook(repoUrl)
                        mutex.withLock {
                            val updated = _catalogByRepo.value.toMutableMap()
                            updated[repoUrl] = fetched.extensions
                            _catalogByRepo.value = updated
                            saveCatalogCacheToDisk(updated)
                        }
                        fetched
                    } ?: throw IOException("Repository update check timed out")
                }
            }
            val remote = catalog.extensions.firstOrNull { it.pkgName.equals(entry.pkgName, ignoreCase = true) }
                ?: return@withContext false

            if (remote.versionCode <= entry.versionCode) return@withContext false

            val fingerprint = ExtensionUpdateCoordinator.buildFingerprint(
                version = remote.versionCode,
                sourceUrl = remote.jarUrl?.takeIf { it.isNotBlank() } ?: remote.apkUrl,
            )
            val ledgerKey = ExtensionUpdateCoordinator.mihonLedgerKey(profileId, entry.pkgName)
            if (ExtensionUpdateCoordinator.shouldSkipAutoUpdate(ledgerKey, fingerprint, force = false)) {
                return@withContext false
            }

            val currentCasFile = casFileFor(entry.sha256, entry.archiveExtension)
            ExtensionUpdateCoordinator.runUpdateFlight(
                primaryKey = ExtensionUpdateCoordinator.mihonLookupKey(entry.pkgName),
                aliases = listOf(ExtensionUpdateCoordinator.jarLookupKey(currentCasFile)),
                displayName = entry.name,
                fromVersion = entry.versionCode,
                toVersion = remote.versionCode,
                driveWarmupPill = true,
            ) {
                try {
                    ExtensionRetryUtils.retryOnTransientError(maxAttempts = 2) {
                        runCatching { workerUnloadHook(entry.pkgName) }
                        installFromRepo(remote, profileId)
                    }
                    ExtensionUpdateCoordinator.clearRejection(ledgerKey)
                    refreshStateFlows(profileId)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    ExtensionUpdateCoordinator.recordFailure(ledgerKey, fingerprint, t)
                    if (currentCasFile.isFile) {
                        runCatching { workerLoadHook(currentCasFile) }
                    }
                    throw t
                }
            }
            PluginWarmupState.setUpdateSuccess(entry.name, remote.versionCode)
            terminalStateSet = true
            AppToastManager.showInfo("${entry.name} updated to v${remote.versionName}.")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLogger.w("Mihon active extension update failed for '${entry.pkgName}': ${e.message}")
            PluginWarmupState.setUpdateFailed(entry.name)
            terminalStateSet = true
            AppToastManager.showError(
                "Update failed for '${entry.name}': ${ExtensionRetryUtils.formatFailureReason(e)}",
            )
            false
        } finally {
            if (!terminalStateSet) {
                PluginWarmupState.reset()
            }
        }
    }

    private fun loadCatalogCacheFromDisk() {
        val file = catalogCacheFile()
        if (!file.isFile) return
        runCatching {
            val decoded = MihonProtocolSerializer.decode<Map<String, List<MihonRepoExtensionDto>>>(file.readText())
            _catalogByRepo.value = decoded
        }
    }

    private fun saveCatalogCacheToDisk(map: Map<String, List<MihonRepoExtensionDto>>) {
        runCatching {
            val f = catalogCacheFile()
            f.parentFile?.mkdirs()
            f.writeText(MihonProtocolSerializer.encode(map))
        }
    }

    internal fun normalizeRepoUrl(rawUrl: String): String = rawUrl.trim().trimEnd('/')

    private fun findReusableCatalogForRepo(
        normalizedUrl: String,
    ): Pair<MihonSavedRepoEntry?, List<MihonRepoExtensionDto>>? {
        val targetNorm = normalizeRepoUrl(normalizedUrl)
        val cachedEntry = _catalogByRepo.value.entries.firstOrNull { (key, extensions) ->
            extensions.isNotEmpty() && normalizeRepoUrl(key).equals(targetNorm, ignoreCase = true)
        } ?: return null

        val existingMeta = allProfileIdsProvider()
            .asSequence()
            .flatMap { getProfileRepos(it).asSequence() }
            .firstOrNull { normalizeRepoUrl(it.repoUrl).equals(targetNorm, ignoreCase = true) }

        return existingMeta to cachedEntry.value
    }

    suspend fun addRepository(rawRepoUrl: String): MihonRepoCatalogDto = withContext(Dispatchers.IO) {
        val normalizedUrl = normalizeRepoUrl(rawRepoUrl)
        require(!urlBlockedCheck(normalizedUrl)) {
            "Blocked or invalid Mihon repository URL: $normalizedUrl"
        }
        val profileId = DesktopDataStore.activeProfileId
        val cachedHit = findReusableCatalogForRepo(normalizedUrl)
        if (cachedHit != null) {
            val (existingMeta, cachedExtensions) = cachedHit
            val reusedCatalog = MihonRepoCatalogDto(
                repoUrl = normalizedUrl,
                name = existingMeta?.name?.ifBlank { normalizedUrl } ?: normalizedUrl,
                badgeLabel = existingMeta?.badgeLabel.orEmpty(),
                signingKey = existingMeta?.signingKey.orEmpty(),
                website = existingMeta?.website.orEmpty(),
                iconUrl = existingMeta?.iconUrl,
                extensions = cachedExtensions,
            )
            mutex.withLock {
                val repos = getProfileRepos(profileId).toMutableList()
                val entry = MihonSavedRepoEntry(
                    repoUrl = normalizedUrl,
                    name = reusedCatalog.name,
                    badgeLabel = reusedCatalog.badgeLabel,
                    signingKey = reusedCatalog.signingKey,
                    website = reusedCatalog.website,
                    iconUrl = reusedCatalog.iconUrl,
                )
                repos.removeAll { normalizeRepoUrl(it.repoUrl).equals(normalizedUrl, ignoreCase = true) }
                repos.add(entry)
                saveProfileRepos(repos, profileId)

                val updatedCatalog = _catalogByRepo.value.toMutableMap()
                if (!updatedCatalog.containsKey(normalizedUrl)) {
                    updatedCatalog[normalizedUrl] = cachedExtensions
                    _catalogByRepo.value = updatedCatalog
                    saveCatalogCacheToDisk(updatedCatalog)
                }
            }
            return@withContext reusedCatalog
        }

        val catalog = workerFetchRepoHook(normalizedUrl)
        mutex.withLock {
            val repos = getProfileRepos(profileId).toMutableList()
            val entry = MihonSavedRepoEntry(
                repoUrl = normalizedUrl,
                name = catalog.name.ifBlank { normalizedUrl },
                badgeLabel = catalog.badgeLabel,
                signingKey = catalog.signingKey,
                website = catalog.website,
                iconUrl = catalog.iconUrl,
            )
            repos.removeAll { normalizeRepoUrl(it.repoUrl).equals(normalizedUrl, ignoreCase = true) }
            repos.add(entry)
            saveProfileRepos(repos, profileId)

            val updatedCatalog = _catalogByRepo.value.toMutableMap()
            updatedCatalog[normalizedUrl] = catalog.extensions
            _catalogByRepo.value = updatedCatalog
            saveCatalogCacheToDisk(updatedCatalog)
        }
        catalog
    }

    suspend fun syncAllRepositories(profileId: Int = DesktopDataStore.activeProfileId): Int = withContext(Dispatchers.IO) {
        val repos = getProfileRepos(profileId)
        var syncedCount = 0
        for (repo in repos) {
            if (urlBlockedCheck(repo.repoUrl)) continue
            try {
                val catalog = workerFetchRepoHook(repo.repoUrl)
                mutex.withLock {
                    val existingRepos = getProfileRepos(profileId)
                    var metadataUpdated = false
                    val refreshedRepos = existingRepos.map { saved ->
                        if (saved.repoUrl.equals(repo.repoUrl, ignoreCase = true)) {
                            val next = saved.copy(
                                name = catalog.name.ifBlank { saved.name },
                                badgeLabel = catalog.badgeLabel.ifBlank { saved.badgeLabel },
                                signingKey = catalog.signingKey.ifBlank { saved.signingKey },
                                website = catalog.website.ifBlank { saved.website },
                                iconUrl = catalog.iconUrl ?: saved.iconUrl,
                            )
                            if (next != saved) metadataUpdated = true
                            next
                        } else {
                            saved
                        }
                    }
                    if (metadataUpdated) {
                        saveProfileRepos(refreshedRepos, profileId)
                    }
                    val updated = _catalogByRepo.value.toMutableMap()
                    updated[repo.repoUrl] = catalog.extensions
                    _catalogByRepo.value = updated
                    saveCatalogCacheToDisk(updated)
                }
                syncedCount++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.w("Failed syncing Mihon repo '${repo.repoUrl}': ${e.message}")
            }
        }
        syncedCount
    }

    suspend fun removeRepository(
        repoUrl: String,
        profileId: Int = DesktopDataStore.activeProfileId,
    ) = mutex.withLock {
        val remaining = getProfileRepos(profileId).filterNot { it.repoUrl.equals(repoUrl, ignoreCase = true) }
        saveProfileRepos(remaining, profileId)

        val stillUsedElsewhere = allProfileIdsProvider().any { otherId ->
            getProfileRepos(otherId).any { it.repoUrl.equals(repoUrl, ignoreCase = true) }
        }
        if (!stillUsedElsewhere) {
            val updated = _catalogByRepo.value.toMutableMap()
            updated.remove(repoUrl)
            _catalogByRepo.value = updated
            saveCatalogCacheToDisk(updated)
        }
    }

    suspend fun installFromRepo(
        ext: MihonRepoExtensionDto,
        profileId: Int = DesktopDataStore.activeProfileId,
    ): MihonInstalledExtensionEntry = withContext(Dispatchers.IO) {
        val downloadUrl = ext.jarUrl?.takeIf { it.isNotBlank() } ?: ext.apkUrl
        val archiveExt = if (downloadUrl.endsWith(".apk", ignoreCase = true) && ext.jarUrl.isNullOrBlank()) "apk" else "jar"
        require(!urlBlockedCheck(downloadUrl)) {
            "Blocked download URL for ${ext.pkgName}"
        }

        // Reuse existing CAS blob if already downloaded by another profile for the same URL+version
        val hit = findReusableBlob(downloadUrl, ext.pkgName, ext.versionCode)
        val casFile: File
        val sha256: String
        val resolvedExt: String

        if (hit != null) {
            casFile = casFileFor(hit.sha256, hit.archiveExtension)
            sha256 = hit.sha256
            resolvedExt = hit.archiveExtension
        } else {
            val stagingDir = File(extensionsRootProvider(), ".tmp").apply { mkdirs() }
            val staged = File(stagingDir, "mihon-${ext.pkgName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}-${System.nanoTime()}.$archiveExt")
            try {
                downloadArchive(downloadUrl, staged)
                val (committedFile, committedHash) = commitStagedFileLocked(
                    staged = staged,
                    archiveExt = archiveExt,
                    pkgName = ext.pkgName,
                    name = ext.name,
                    versionName = ext.versionName,
                    versionCode = ext.versionCode,
                    sourceUrl = downloadUrl,
                )
                casFile = committedFile
                sha256 = committedHash
                resolvedExt = archiveExt
            } finally {
                staged.delete()
            }
        }

        val loadedDto = workerLoadHook(casFile)
        val repoName = getProfileRepos(profileId)
            .firstOrNull { it.repoUrl.equals(ext.repoUrl, ignoreCase = true) }
            ?.name
            ?: ext.repoUrl
        val entry = MihonInstalledExtensionEntry(
            pkgName = loadedDto.pkgName.ifBlank { ext.pkgName },
            name = loadedDto.name.ifBlank { ext.name },
            versionName = loadedDto.versionName.ifBlank { ext.versionName },
            versionCode = if (loadedDto.versionCode > 0) loadedDto.versionCode else ext.versionCode,
            lang = loadedDto.lang.ifBlank { ext.lang },
            isNsfw = loadedDto.isNsfw || ext.isNsfw,
            repoUrl = ext.repoUrl,
            repoName = repoName,
            downloadUrl = downloadUrl,
            iconUrl = ext.iconUrl,
            sha256 = sha256,
            archiveExtension = resolvedExt,
            sources = loadedDto.sources.ifEmpty { ext.sources },
        )

        ExtensionUpdateCoordinator.clearRejection(ExtensionUpdateCoordinator.mihonLedgerKey(profileId, entry.pkgName))
        mutex.withLock {
            val list = getProfileExtensions(profileId).toMutableList()
            val previous = list.firstOrNull { it.pkgName.equals(entry.pkgName, ignoreCase = true) }
            list.removeAll { it.pkgName.equals(entry.pkgName, ignoreCase = true) }
            list.add(entry)
            saveProfileExtensions(list, profileId)
            if (previous != null && !previous.sha256.equals(sha256, ignoreCase = true)) {
                sweepUnreferencedBlobsLocked()
            }
        }
        entry
    }

    suspend fun installLocalArchive(
        archiveFile: File,
        profileId: Int = DesktopDataStore.activeProfileId,
    ): MihonInstalledExtensionEntry = withContext(Dispatchers.IO) {
        require(archiveFile.isFile && archiveFile.length() > 0L) {
            "Local extension archive missing: ${archiveFile.absolutePath}"
        }
        val archiveExt = if (archiveFile.extension.equals("apk", ignoreCase = true)) "apk" else "jar"
        val loadedPreview = workerLoadHook(archiveFile)
        val stagingDir = File(extensionsRootProvider(), ".tmp").apply { mkdirs() }
        val stagedCopy = File(stagingDir, "mihon-local-${System.nanoTime()}.$archiveExt")
        archiveFile.copyTo(stagedCopy, overwrite = true)
        val (casFile, sha256) = try {
            commitStagedFileLocked(
                staged = stagedCopy,
                archiveExt = archiveExt,
                pkgName = loadedPreview.pkgName,
                name = loadedPreview.name,
                versionName = loadedPreview.versionName,
                versionCode = loadedPreview.versionCode,
                sourceUrl = "local://${archiveFile.name}",
            )
        } finally {
            stagedCopy.delete()
        }

        val entry = MihonInstalledExtensionEntry(
            pkgName = loadedPreview.pkgName,
            name = loadedPreview.name,
            versionName = loadedPreview.versionName,
            versionCode = loadedPreview.versionCode,
            lang = loadedPreview.lang,
            isNsfw = loadedPreview.isNsfw,
            repoUrl = "local",
            repoName = "Local Sideload",
            downloadUrl = casFile.absolutePath,
            sha256 = sha256,
            archiveExtension = archiveExt,
            sources = loadedPreview.sources,
        )
        ExtensionUpdateCoordinator.clearRejection(ExtensionUpdateCoordinator.mihonLedgerKey(profileId, entry.pkgName))
        mutex.withLock {
            val list = getProfileExtensions(profileId).toMutableList()
            list.removeAll { it.pkgName.equals(entry.pkgName, ignoreCase = true) }
            list.add(entry)
            saveProfileExtensions(list, profileId)
        }
        entry
    }

    suspend fun uninstallExtension(
        pkgName: String,
        profileId: Int = DesktopDataStore.activeProfileId,
    ) = withContext(Dispatchers.IO) {
        if (profileId == DesktopDataStore.activeProfileId) {
            runCatching { workerUnloadHook(pkgName) }
        }
        ExtensionUpdateCoordinator.clearRejection(ExtensionUpdateCoordinator.mihonLedgerKey(profileId, pkgName))
        mutex.withLock {
            val remaining = getProfileExtensions(profileId).filterNot { it.pkgName.equals(pkgName, ignoreCase = true) }
            saveProfileExtensions(remaining, profileId)
            sweepUnreferencedBlobsLocked()
        }
    }

    suspend fun removeProfileDataAndSweep(profileId: Int) = mutex.withLock {
        DesktopDataStore.removeProfileKey(PROFILE_MIHON_REPOS_KEY, profileId)
        DesktopDataStore.removeProfileKey(PROFILE_MIHON_EXTENSIONS_KEY, profileId)
        DesktopDataStore.awaitPendingIo()
        runCatching {
            val dir = File(File(PlatformPaths.sandboxDir, "mihon"), "profile_$profileId")
            if (dir.exists()) dir.deleteRecursively()
        }
        sweepUnreferencedBlobsLocked()
    }

    suspend fun sweepUnreferencedBlobs(): List<String> = mutex.withLock {
        DesktopDataStore.awaitPendingIo()
        sweepUnreferencedBlobsLocked()
    }

    private fun sweepUnreferencedBlobsLocked(): List<String> {
        val activeHashes = mutableSetOf<String>()
        allProfileIdsProvider().forEach { id ->
            getProfileExtensions(id).forEach { entry ->
                val normalized = normalizeSha256(entry.sha256)
                if (normalized.isNotBlank()) activeHashes.add(normalized)
            }
        }
        val deleted = mutableListOf<String>()
        val index = readCasIndex().toMutableMap()
        val files = casDir().listFiles().orEmpty()
        for (file in files) {
            if (!file.isFile) continue
            val hash = normalizeSha256(file.nameWithoutExtension)
            if (hash.isNotBlank() && hash !in activeHashes) {
                if (file.delete()) {
                    deleted.add(hash)
                    index.remove(hash)
                }
            }
        }
        writeCasIndex(index)
        return deleted
    }

    private suspend fun commitStagedFileLocked(
        staged: File,
        archiveExt: String,
        pkgName: String,
        name: String,
        versionName: String,
        versionCode: Int,
        sourceUrl: String,
    ): Pair<File, String> = mutex.withLock {
        require(isValidZip(staged)) { "Downloaded Mihon archive for $pkgName is not a valid ZIP/APK/JAR" }
        val hash = computeSha256(staged)
        val casFile = casFileFor(hash, archiveExt)
        casFile.parentFile?.mkdirs()
        if (!casFile.isFile || computeSha256(casFile) != hash) {
            Files.copy(staged.toPath(), casFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        val index = readCasIndex().toMutableMap()
        index[hash] = MihonCasBlobRecord(
            sha256 = hash,
            pkgName = pkgName,
            name = name,
            versionName = versionName,
            versionCode = versionCode,
            archiveExtension = archiveExt,
            sourceUrl = sourceUrl,
            fileSize = casFile.length(),
        )
        writeCasIndex(index)
        casFile to hash
    }

    private fun findReusableBlob(
        sourceUrl: String,
        pkgName: String,
        versionCode: Int,
    ): MihonCasBlobRecord? {
        val index = readCasIndex()
        val match = index.values.firstOrNull { rec ->
            rec.pkgName.equals(pkgName, ignoreCase = true) &&
                rec.versionCode == versionCode &&
                rec.sourceUrl.equals(sourceUrl, ignoreCase = true)
        } ?: return null
        val file = casFileFor(match.sha256, match.archiveExtension)
        return if (file.isFile && computeSha256(file) == match.sha256) match else null
    }

    private fun downloadArchive(
        url: String,
        dest: File,
    ) {
        dest.parentFile?.mkdirs()
        val client = PluginNetworkClient.redirectClient.newBuilder()
            .eventListenerFactory(com.lagradost.cloudstream3.desktop.network.LeakSafeEventListener.FACTORY)
            .callTimeout(java.time.Duration.ofSeconds(60))
            .build()
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code} downloading Mihon extension from $url")
            }
            dest.outputStream().buffered().use { out ->
                resp.body.byteStream().copyTo(out)
            }
        }
    }

    private fun isValidZip(file: File): Boolean =
        runCatching {
            ZipFile(file).use { it.entries().hasMoreElements() }
        }.getOrDefault(false)
}
