package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.desktop.core.preference.PreferenceKeys
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.PluginUpdateRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Public repository coordinator facade for desktop extension repositories.
 * Delegates storage, synchronization, and updates to dedicated components.
 */
object DesktopRepositoryManager {
    const val AUTO_UPDATE_COOLDOWN_MS = 4 * 60 * 60 * 1000L // 4 hours

    fun getLastSyncTimestamp(): Long {
        return DesktopDataStore.getKey<Long>(PreferenceKeys.LAST_PLUGIN_SYNC_TIMESTAMP) ?: 0L
    }

    fun setLastSyncTimestamp(time: Long) {
        DesktopDataStore.setKey(PreferenceKeys.LAST_PLUGIN_SYNC_TIMESTAMP, time)
    }

    val savedRepositories: StateFlow<List<RepositoryData>>
        get() = RepositoryStorage.savedRepositories

    val remotePluginIcons: StateFlow<Map<String, String>>
        get() = PluginCatalogSync.remotePluginIcons

    fun getPluginIcon(providerName: String?): String? =
        PluginCatalogSync.getPluginIcon(providerName)

    val syncGeneration: StateFlow<Int>
        get() = PluginCatalogSync.syncGeneration

    fun incrementSyncGeneration() =
        PluginCatalogSync.incrementSyncGeneration()

    fun isIconFailed(url: String): Boolean =
        PluginCatalogSync.isIconFailed(url)

    fun markIconFailed(url: String) =
        PluginCatalogSync.markIconFailed(url)

    data class SyncReport(
        val reposRefreshed: Int,
        val catalogPlugins: Int,
        val updatesPrepared: Int,
        val iconsCached: Int,
        val newPluginsLoaded: Int,
    ) {
        val summary: String
            get() = "Sync done: $reposRefreshed repos, $catalogPlugins plugins listed, $updatesPrepared updates prepared, $iconsCached icons, $newPluginsLoaded newly loaded."
    }

    suspend fun initialize() = withContext(Dispatchers.IO) {
        ProfileExtensionStore.onUnloadBlobBeforeDelete = { blobFile ->
            if (com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager.isEnabled()) {
                com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager.unloadPlugin(blobFile)
            } else {
                com.lagradost.runtime.loader.ExtensionLoader.unloadPlugin(blobFile.absolutePath)
            }
        }
        RepositoryStorage.refreshSavedRepositoriesFromDisk()
        val cachedIcons = RepositoryStorage.loadCachesFromDisk()
        PluginCatalogSync.setInitialIcons(cachedIcons)
    }

    fun refreshForActiveProfile() {
        RepositoryStorage.refreshSavedRepositoriesFromDisk()
        PluginCatalogSync.refreshIconsForActiveProfile()
    }

    fun getSavedRepositories(): List<RepositoryData> =
        RepositoryStorage.getSavedRepositories()

    fun getRepositoryManifest(url: String): Repository? =
        RepositoryStorage.getRepositoryManifest(url)

    fun getPluginsJsonUrl(repoUrl: String): String =
        RepositoryStorage.getPluginsJsonUrl(repoUrl)

    suspend fun saveRepository(repository: RepositoryData): Boolean =
        RepositoryStorage.saveRepository(repository)

    suspend fun removeRepository(url: String) =
        RepositoryStorage.removeRepository(url)

    suspend fun removeRepositories(urls: Collection<String>): Int = withContext(Dispatchers.IO) {
        var removed = 0
        for (url in urls.distinct()) {
            RepositoryStorage.removeRepository(url)
            removed++
        }
        if (removed > 0) {
            PluginCatalogSync.refreshIconsForActiveProfile()
            PluginCatalogSync.incrementSyncGeneration()
        }
        removed
    }

    suspend fun syncRepositories(
        urls: Collection<String>,
        onProgress: (suspend (completed: Int, total: Int) -> Unit)? = null,
    ): Int = PluginCatalogSync.syncRepositories(urls, onProgress)

    suspend fun registerExtensionRepository(
        name: String?,
        url: String?,
        iconUrl: String? = null,
    ): Boolean = ExtensionRepositoryRegistrar.current.register(name, url, iconUrl)

    suspend fun addRepositoryFromInput(inputUrl: String): List<Repository>? =
        PluginCatalogSync.addRepositoryFromInput(inputUrl)

    suspend fun getCachedRepository(url: String): Repository? =
        PluginCatalogSync.getCachedRepository(url)

    suspend fun getCachedPlugins(listUrl: String): List<SitePlugin> =
        PluginCatalogSync.getCachedPlugins(listUrl)

    fun updateCachedPlugin(listUrl: String, freshPlugin: SitePlugin) {
        RepositoryStorage.updateCachedPlugin(listUrl, freshPlugin)
        PluginCatalogSync.incrementSyncGeneration()
    }

    fun readPluginManifest(jarFile: File): Map<String, Any>? =
        RepositoryStorage.readPluginManifest(jarFile)

    fun getExtensionsDir(): File =
        PluginFileUtils.getExtensionsDir()

    suspend fun downloadPlugin(repoName: String, plugin: SitePlugin): File? =
        downloadOrReusePlugin(repoName, plugin)?.jarFile

    suspend fun downloadOrReusePlugin(
        repoName: String,
        plugin: SitePlugin,
        profileId: Int = DesktopDataStore.activeProfileId,
    ): CasInstallResult? = withContext(Dispatchers.IO) {
        val repoUrl = getSavedRepositories().firstOrNull { it.name.equals(repoName, ignoreCase = true) }?.url.orEmpty()
        val reused = ProfileExtensionStore.tryReuseForProfile(
            profileId = profileId,
            expectedHash = plugin.fileHash,
            sourceUrl = plugin.url,
            version = plugin.version,
            internalName = plugin.internalName,
            name = plugin.name,
            repoName = repoName,
            repoUrl = repoUrl,
            tvTypes = plugin.tvTypes ?: emptyList(),
            language = plugin.language,
            iconUrl = plugin.iconUrl,
            description = plugin.description,
        )
        if (reused != null) {
            return@withContext reused
        }

        val stagingDir = File(getExtensionsDir(), ".tmp").apply { mkdirs() }
        val safeName = plugin.internalName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val stagedFile = File(stagingDir, "${safeName}-${System.nanoTime()}.jar")
        try {
            val downloaded = PluginFileUtils.downloadPlugin(repoName, plugin, stagedArchive = stagedFile)
                ?: return@withContext null
            val committed = ProfileExtensionStore.commitStagedArchiveForProfile(
                stagedArchive = downloaded,
                profileId = profileId,
                internalName = plugin.internalName,
                name = plugin.name,
                version = plugin.version,
                repoName = repoName,
                repoUrl = repoUrl,
                sourceUrl = plugin.url,
                tvTypes = plugin.tvTypes ?: emptyList(),
                language = plugin.language,
                iconUrl = plugin.iconUrl,
                description = plugin.description,
                expectedHash = plugin.fileHash,
            )
            // Also mirror any pre-seeded JVM bytecode cache under the CAS hash stem
            val downloadedStemJvm = File(com.lagradost.common.platform.PlatformPaths.pluginCacheDir, "${downloaded.nameWithoutExtension}-jvm.jar")
            val casStemJvm = File(com.lagradost.common.platform.PlatformPaths.pluginCacheDir, "${committed.entry.sha256}-jvm.jar")
            if (downloadedStemJvm.isFile && !casStemJvm.exists()) {
                runCatching {
                    java.nio.file.Files.copy(downloadedStemJvm.toPath(), casStemJvm.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                }
                downloadedStemJvm.delete()
            }
            committed
        } finally {
            if (stagedFile.exists()) stagedFile.delete()
        }
    }

    suspend fun importLocalArchiveForActiveProfile(localFile: File): CasInstallResult = withContext(Dispatchers.IO) {
        val manifest = readPluginManifest(localFile)
        val internalName = manifest?.get("internalName")?.toString()?.takeIf { it.isNotBlank() }
            ?: localFile.nameWithoutExtension
        val displayName = manifest?.get("name")?.toString()?.takeIf { it.isNotBlank() }
            ?: internalName
        val version = (manifest?.get("version") as? Number)?.toInt() ?: 1
        val tvTypes = (manifest?.get("tvTypes") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
        ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = localFile,
            internalName = internalName,
            name = displayName,
            version = version,
            repoName = "Local",
            repoUrl = "",
            sourceUrl = "",
            tvTypes = tvTypes,
            language = manifest?.get("language")?.toString(),
            iconUrl = manifest?.get("iconUrl")?.toString(),
            description = manifest?.get("description")?.toString(),
            deleteStagedOnHit = false,
        )
    }

    suspend fun uninstallPluginsFromActiveProfile(
        internalNames: Collection<String>,
        files: Collection<File> = emptyList(),
    ): CasGcReport = ProfileExtensionStore.uninstallFromProfile(
        internalNames = internalNames,
        filePaths = files,
    )

    fun clearCaches() =
        RepositoryStorage.clearCaches()

    suspend fun checkAndApplyPluginUpdates() {
        autoUpdatePlugins(force = true)
    }

    suspend fun refreshAllRepositoryMetadata(): Int =
        PluginCatalogSync.refreshAllRepositoryMetadata()

    suspend fun rebuildRemotePluginCatalog(
        onRepoFetched: (suspend (repoName: String, completed: Int, total: Int) -> Unit)? = null,
    ): Int = PluginCatalogSync.rebuildRemotePluginCatalog(onRepoFetched)

    val isAutoUpdating: StateFlow<Boolean>
        get() = PluginUpdateEngine.isAutoUpdating

    suspend fun autoUpdatePlugins(force: Boolean = false): List<PluginUpdateRecord> =
        PluginUpdateEngine.autoUpdatePlugins(force).failures

    suspend fun checkAndApplyActivePluginUpdate(activeJar: File): Boolean =
        PluginUpdateEngine.checkAndApplyActivePluginUpdate(activeJar)

    fun getAllPlugins(): List<Pair<String, SitePlugin>> =
        PluginCatalogSync.getAllPlugins()

    suspend fun syncAll(
        onProgress: (suspend (completed: Int, total: Int) -> Unit)? = null,
        force: Boolean = false,
        loadNewPlugins: Boolean = true,
    ): SyncReport = PluginCatalogSync.syncAll(onProgress, force, loadNewPlugins)
}
