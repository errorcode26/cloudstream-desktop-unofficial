package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.desktop.AppConfig
import com.lagradost.cloudstream3.desktop.init.PluginWarmupState
import com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.PluginUpdateRecord
import com.lagradost.runtime.loader.ExtensionLoader
import com.lagradost.runtime.loader.PluginBytecodeTransformer
import com.lagradost.runtime.loader.PluginDexTranspiler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicLong

internal object PluginUpdateEngine {
    data class CheckResult(val prepared: Int, val failures: List<PluginUpdateRecord>)
    private val _isAutoUpdating = MutableStateFlow(false)
    val isAutoUpdating: StateFlow<Boolean> = _isAutoUpdating.asStateFlow()

    private val lastAutoUpdateTime = AtomicLong(0L)
    private const val AUTO_UPDATE_COOLDOWN = 15 * 60 * 1000L
    private val autoUpdateMutex = Mutex()
    private var cachedStore: Pair<File, PluginUpdateStore>? = null

    @Synchronized
    private fun updateStore(): PluginUpdateStore {
        val dataDirectory = PlatformPaths.appDataDir.canonicalFile
        cachedStore?.let { (directory, store) -> if (directory == dataDirectory) return store }
        val store = PluginUpdateStore(
            PlatformPaths.extensionsDir,
            File(dataDirectory, "plugin-updates"),
            PlatformPaths.pluginCacheDir,
        )
        cachedStore = dataDirectory to store
        return store
    }

    suspend fun applyPendingUpdates() = updateStore().applyPending()

    suspend fun <T> activateWithRollback(
        archive: File,
        unloadCandidate: suspend () -> Unit,
        load: suspend () -> T,
    ): T = updateStore().activate(
        archive = archive,
        unloadCandidate = unloadCandidate,
        onActivated = {
            RepositoryStorage.readPluginManifest(archive)?.let { manifest ->
                val version = manifest["version"]?.toString()?.toIntOrNull() ?: 0
                val name = manifest["name"]?.toString() ?: archive.nameWithoutExtension
                DesktopDataStore.addUpdateHistory(
                    listOf(PluginUpdateRecord(name, version, null, System.currentTimeMillis(), true, null)),
                )
                DesktopDataStore.setUnreadUpdates(true)
            }
        },
        onRolledBack = { AppToastManager.showWarning("Extension update failed. Restored ${archive.nameWithoutExtension}.") },
        load = load,
    )

    fun loadLocalPlugin(archive: File, forceRetry: Boolean = false, bypassSecurity: Boolean = false) =
        runBlocking {
            activateWithRollback(archive, { ExtensionLoader.unloadPlugin(archive.absolutePath) }) {
                ExtensionLoader.loadAndInit(archive, forceBypassSecurity = bypassSecurity, forceRetry = forceRetry)
            }
        }

    fun rescanAndLoadNewPlugins(directory: File): Int =
        ExtensionLoader.rescanAndLoadNewPlugins(directory) { archive ->
            if (SandboxedPluginManager.isEnabled()) ExtensionLoader.loadAndInit(archive) else loadLocalPlugin(archive)
        }

    fun rescanAndLoadActiveProfilePlugins(): Int {
        var loaded = 0
        for (archive in ProfileExtensionStore.getActiveExtensionFiles()) {
            if (!ExtensionLoader.isPluginLoaded(archive.absolutePath)) {
                try {
                    if (SandboxedPluginManager.isEnabled()) ExtensionLoader.loadAndInit(archive) else loadLocalPlugin(archive)
                    loaded++
                } catch (e: Throwable) {
                    AppLogger.e("Failed loading active profile extension ${archive.name}", e)
                }
            }
        }
        return loaded
    }

    suspend fun autoUpdatePlugins(force: Boolean = false): CheckResult = withContext(Dispatchers.IO) {
        autoUpdateMutex.withLock {
            val now = System.currentTimeMillis()
            val last = lastAutoUpdateTime.get()
            if (!force && last > 0L && now - last < AUTO_UPDATE_COOLDOWN) return@withLock CheckResult(0, emptyList())
            lastAutoUpdateTime.set(now)
            _isAutoUpdating.value = true
            try {
                var staged = 0
                val failures = mutableListOf<PluginUpdateRecord>()
                val casEntries = ProfileExtensionStore.getProfileExtensions()
                val casByInternal = casEntries.associateBy { it.internalName.lowercase().trim() }
                for (saved in RepositoryStorage.getSavedRepositories()) {
                    try {
                        val repo = PluginNetworkClient.fetchRepository(saved.url) ?: continue
                        val repoDir = PluginFileUtils.resolveRepoDir(repo.name)
                        val remotePlugins = coroutineScope {
                            repo.pluginLists.map { url -> async { getPluginList(url) } }.awaitAll().flatten()
                        }.distinctBy { it.internalName }

                        for (remote in remotePlugins) {
                            val casEntry = casByInternal[remote.internalName.lowercase().trim()]
                            if (casEntry != null) {
                                val casFile = ProfileExtensionStore.casFileFor(casEntry.sha256)
                                if (casFile.isFile) {
                                    val manifest = RepositoryStorage.readPluginManifest(casFile)
                                    val version = manifest?.get("version")?.toString()?.toIntOrNull() ?: casEntry.version
                                    val failed = File(PlatformPaths.pluginCacheDir, "${casFile.nameWithoutExtension}.d2j_failed").exists()
                                    val needsRepair = manifest == null || failed ||
                                        !PluginFileUtils.validatePluginArchive(casFile, remote.internalName)
                                    if (remote.version > version || needsRepair) {
                                        try {
                                            if (stageCasCowUpdate(repo.name, saved.url, casEntry, casFile, remote, force)) {
                                                staged++
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            AppLogger.w("Could not prepare CAS update for ${remote.internalName}: ${e.message}")
                                            failures.add(failedUpdate(remote, e))
                                        }
                                    }
                                    continue
                                }
                            }

                            if (repoDir == null) continue
                            val installed = listOf("jar", "cs3")
                                .map { File(repoDir, "${remote.internalName}.$it") }
                                .firstOrNull { it.isFile && it.canonicalFile.parentFile == repoDir }
                                ?: continue
                            val manifest = RepositoryStorage.readPluginManifest(installed)
                            val version = manifest?.get("version")?.toString()?.toIntOrNull() ?: 0
                            val failed = File(repoDir, "${installed.nameWithoutExtension}.d2j_failed").exists() ||
                                File(PluginDexTranspiler.runtimeCacheDirectory(installed), "${installed.nameWithoutExtension}.d2j_failed").exists()
                            val needsRepair = manifest == null || failed ||
                                !PluginFileUtils.validatePluginArchive(installed, remote.internalName)
                            if (remote.version <= version && !needsRepair) continue
                            try {
                                if (stage(repo.name, installed, remote, force) == PluginUpdateStore.Preparation.STAGED) staged++
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                AppLogger.w("Could not prepare extension update for ${installed.name}: ${e.message}")
                                failures.add(failedUpdate(remote, e))
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLogger.w("Could not check extension updates for repository '${saved.name}': ${e.message}")
                    }
                }
                if (staged > 0) AppToastManager.showInfo("Extension updates prepared. Restart to apply them.")
                if (failures.isNotEmpty()) {
                    DesktopDataStore.addUpdateHistory(failures)
                    DesktopDataStore.setUnreadUpdates(true)
                }
                CheckResult(staged, failures)
            } finally {
                _isAutoUpdating.value = false
            }
        }
    }

    suspend fun checkAndApplyActivePluginUpdate(activeJar: File): Boolean = withContext(Dispatchers.IO) {
        if (!activeJar.isFile) return@withContext false
        val entry = ProfileExtensionStore.getEntryForJar(activeJar)
        val manifest = RepositoryStorage.readPluginManifest(activeJar) ?: return@withContext false
        val version = manifest["version"]?.toString()?.toIntOrNull() ?: entry?.version ?: 0
        val identity = entry?.internalName ?: manifest["internalName"]?.toString() ?: activeJar.nameWithoutExtension
        val displayName = entry?.name ?: manifest["name"]?.toString() ?: identity
        val repo = RepositoryStorage.getSavedRepositories().firstOrNull {
            (entry != null && (it.url.equals(entry.repoUrl, ignoreCase = true) || it.name.equals(entry.repoName, ignoreCase = true))) ||
                PluginFileUtils.resolveRepoDir(it.name) == activeJar.canonicalFile.parentFile
        } ?: return@withContext false
        PluginWarmupState.setCheckingUpdates()

        try {
            val remote = withTimeoutOrNull(3_500L) {
                val repository = RepositoryStorage.repoCache[repo.url]
                    ?: PluginNetworkClient.fetchRepository(repo.url)?.also { RepositoryStorage.repoCache[repo.url] = it }
                    ?: return@withTimeoutOrNull null
                val lists = repository.pluginLists.ifEmpty { listOf(RepositoryStorage.getPluginsJsonUrl(repo.url)) }
                for (url in lists) {
                    val match = getPluginList(url).firstOrNull { it.internalName.equals(identity, ignoreCase = true) }
                    if (match != null) return@withTimeoutOrNull match
                }
                null
            } ?: return@withContext false
            if (remote.version <= version) return@withContext false

            if (ProfileExtensionStore.extractHashFromCasFile(activeJar) != null && entry != null) {
                val updated = stageCasCowUpdate(repo.name, repo.url, entry, activeJar, remote, force = false)
                if (updated) {
                    AppToastManager.showInfo("$displayName updated to v${remote.version}.")
                }
                updated
            } else {
                val staged = stage(repo.name, activeJar, remote, force = false)
                if (staged == PluginUpdateStore.Preparation.STAGED) {
                    AppToastManager.showInfo("$displayName update prepared. Restart to apply it.")
                }
                staged == PluginUpdateStore.Preparation.STAGED
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.e("Could not prepare active extension update for '$displayName'", e)
            false
        } finally {
            PluginWarmupState.reset()
        }
    }

    private suspend fun getPluginList(url: String): List<SitePlugin> = try {
        PluginNetworkClient.fetchPlugins(url).takeIf { it.isNotEmpty() }?.also {
            RepositoryStorage.pluginsCache[url] = it
        } ?: PluginCatalogSync.getCachedPlugins(url)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        PluginCatalogSync.getCachedPlugins(url)
    }

    private suspend fun stageCasCowUpdate(
        repoName: String,
        repoUrl: String,
        currentEntry: ProfileExtensionEntry,
        currentCasFile: File,
        remote: SitePlugin,
        force: Boolean,
    ): Boolean {
        val reused = ProfileExtensionStore.tryReuseForProfile(
            expectedHash = remote.fileHash,
            sourceUrl = remote.url,
            version = remote.version,
            internalName = remote.internalName,
            name = remote.name,
            repoName = repoName,
            repoUrl = repoUrl,
            tvTypes = remote.tvTypes ?: currentEntry.tvTypes,
            language = remote.language ?: currentEntry.language,
            iconUrl = remote.iconUrl ?: currentEntry.iconUrl,
            description = remote.description ?: currentEntry.description,
        )
        if (reused != null && !reused.entry.sha256.equals(currentEntry.sha256, ignoreCase = true)) {
            if (ExtensionLoader.isPluginLoaded(currentCasFile.absolutePath)) {
                if (SandboxedPluginManager.isEnabled()) {
                    SandboxedPluginManager.unloadPlugin(currentCasFile)
                } else {
                    ExtensionLoader.unloadPlugin(currentCasFile.absolutePath)
                }
            }
            if (SandboxedPluginManager.isEnabled()) {
                SandboxedPluginManager.loadPlugin(reused.jarFile)
            } else {
                loadLocalPlugin(reused.jarFile)
            }
            ProfileExtensionStore.sweepUnreferencedBlobs()
            return true
        }
        if (reused != null && !force) return false

        val tmpDir = File(PluginFileUtils.getExtensionsDir(), ".tmp").apply { mkdirs() }
        val stagedFile = File(tmpDir, "update-${remote.internalName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}-${System.nanoTime()}.jar")
        try {
            val downloaded = PluginFileUtils.downloadPlugin(repoName, remote, stagedArchive = stagedFile)
                ?: return false
            val candidateVersion = RepositoryStorage.readPluginManifest(downloaded)
                ?.get("version")?.toString()?.toIntOrNull()
            require(candidateVersion == remote.version) { "Downloaded version disagrees with the update catalog" }
            ExtensionLoader.transpileOrVerify(downloaded, verificationIdentity = currentCasFile)
            val result = ProfileExtensionStore.commitStagedArchiveForProfile(
                stagedArchive = downloaded,
                internalName = remote.internalName,
                name = remote.name,
                version = remote.version,
                repoName = repoName,
                repoUrl = repoUrl,
                sourceUrl = remote.url,
                tvTypes = remote.tvTypes ?: emptyList(),
                language = remote.language,
                iconUrl = remote.iconUrl,
                description = remote.description,
                expectedHash = remote.fileHash,
            )
            if (!result.entry.sha256.equals(currentEntry.sha256, ignoreCase = true)) {
                if (ExtensionLoader.isPluginLoaded(currentCasFile.absolutePath)) {
                    if (SandboxedPluginManager.isEnabled()) {
                        SandboxedPluginManager.unloadPlugin(currentCasFile)
                    } else {
                        ExtensionLoader.unloadPlugin(currentCasFile.absolutePath)
                    }
                }
                if (SandboxedPluginManager.isEnabled()) {
                    SandboxedPluginManager.loadPlugin(result.jarFile)
                } else {
                    loadLocalPlugin(result.jarFile)
                }
                ProfileExtensionStore.sweepUnreferencedBlobs()
            }
            return true
        } finally {
            if (stagedFile.exists()) stagedFile.delete()
        }
    }

    private suspend fun stage(repo: String, installed: File, remote: SitePlugin, force: Boolean): PluginUpdateStore.Preparation {
        val revision = listOf(remote.version, remote.fileHash, remote.jarHash, AppConfig.APP_VERSION, PluginBytecodeTransformer.CACHE_VERSION)
            .joinToString(":")
        return updateStore().prepare(
            installed = installed,
            revision = revision,
            force = force,
            download = { archive, cache -> PluginFileUtils.downloadPlugin(repo, remote, archive, cache) },
            verify = { archive, cache ->
                val candidateVersion = RepositoryStorage.readPluginManifest(archive)
                    ?.get("version")?.toString()?.toIntOrNull()
                require(candidateVersion == remote.version) { "Downloaded version disagrees with the update catalog" }
                ExtensionLoader.transpileOrVerify(archive, cacheDirectory = cache, verificationIdentity = installed).jarToLoad
            },
        )
    }

    private fun failedUpdate(plugin: SitePlugin, error: Exception) = PluginUpdateRecord(
        pluginName = plugin.name,
        version = plugin.version,
        iconUrl = plugin.iconUrl,
        timestamp = System.currentTimeMillis(),
        isSuccess = false,
        errorMessage = error.message ?: error.javaClass.simpleName,
    )
}
