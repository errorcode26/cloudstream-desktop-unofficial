package com.lagradost.cloudstream3.desktop.repo

import com.fasterxml.jackson.core.type.TypeReference
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * Handles disk persistence and in-memory caching for repositories,
 * plugin lists, and local JAR manifests.
 */
internal object RepositoryStorage {
    private val reposFile: File
        get() = File(PluginFileUtils.getExtensionsDir(), "repos.json")
    private val repoCacheFile: File
        get() = File(PluginFileUtils.getExtensionsDir(), "repo_cache.json")
    private val pluginsCacheFile: File
        get() = File(PluginFileUtils.getExtensionsDir(), "plugins_cache.json")

    val repoCache = ConcurrentHashMap<String, Repository>()
    val pluginsCache = ConcurrentHashMap<String, List<SitePlugin>>()
    private val manifestCache = ConcurrentHashMap<String, Pair<Long, Map<String, Any>>>()

    private val _savedRepositories = MutableStateFlow<List<RepositoryData>>(emptyList())
    val savedRepositories: StateFlow<List<RepositoryData>> = _savedRepositories.asStateFlow()

    private val syncMutex = Mutex()

    fun normalizeRepoUrl(url: String): String = url.trim().trimEnd('/')

    fun getSavedRepositories(): List<RepositoryData> = _savedRepositories.value

    fun getRepositoryManifest(url: String): Repository? {
        repoCache[url]?.let { return it }
        val target = normalizeRepoUrl(url)
        return repoCache.entries.firstOrNull { normalizeRepoUrl(it.key).equals(target, ignoreCase = true) }?.value
    }

    fun getPluginsJsonUrl(repoUrl: String): String {
        val cached = repoCache[repoUrl]?.pluginLists?.firstOrNull()
        if (!cached.isNullOrBlank()) return cached
        if (repoUrl.endsWith("repo.json", ignoreCase = true)) {
            return repoUrl.replace("repo.json", "builds/plugins.json", ignoreCase = true)
        }
        return repoUrl
    }

    fun refreshSavedRepositoriesFromDisk(profileId: Int = DesktopDataStore.activeProfileId) {
        _savedRepositories.value = readRepositoriesFromDisk(profileId)
    }

    fun readRepositoriesFromDisk(profileId: Int = DesktopDataStore.activeProfileId): List<RepositoryData> {
        val stored = ProfileExtensionStore.getProfileRepositories(profileId)
        if (stored != null) {
            return stored.map { normalizeRepositoryData(it) }
        }
        val migrated = DesktopDataStore.getKey<Boolean>(ProfileExtensionStore.MIGRATION_DONE_KEY) == true
        if (!migrated && profileId == 0 && reposFile.exists()) {
            return readLegacyReposJson()
        }
        return emptyList()
    }

    private fun readLegacyReposJson(): List<RepositoryData> {
        if (!reposFile.exists()) return emptyList()
        return try {
            val root = PluginNetworkClient.mapper.readTree(reposFile.readText())
            if (!root.isArray) return emptyList()
            if (root.size() > 0 && root[0].isTextual) {
                val urls = PluginNetworkClient.mapper.readValue(root.toString(), object : TypeReference<List<String>>() {})
                urls.map { url -> RepositoryData(name = url, url = url) }.map { normalizeRepositoryData(it) }
            } else {
                PluginNetworkClient.mapper.readValue(root.toString(), object : TypeReference<List<RepositoryData>>() {})
                    .map { normalizeRepositoryData(it) }
            }
        } catch (e: Exception) {
            AppLogger.i("Failed to read repos.json: ${e.message}")
            emptyList()
        }
    }

    fun writeRepositoriesToDisk(repos: List<RepositoryData>, profileId: Int = DesktopDataStore.activeProfileId) {
        try {
            val normalized = repos.map { normalizeRepositoryData(it) }.distinctBy { it.url.trim().trimEnd('/') }
            ProfileExtensionStore.saveProfileRepositories(normalized, profileId)
            if (profileId == DesktopDataStore.activeProfileId) {
                _savedRepositories.value = normalized
            }
        } catch (e: Exception) {
            AppLogger.w("Could not write repositories for profile $profileId: ${e.message}")
        }
    }

    fun normalizeRepositoryData(data: RepositoryData): RepositoryData {
        val icon = data.iconUrl?.trim()?.takeIf { it.isNotEmpty() }
        val name = data.name.trim().ifEmpty { data.url }
        return data.copy(iconUrl = icon, name = name)
    }

    suspend fun saveRepository(
        repository: RepositoryData,
        updateExisting: Boolean = true,
        profileId: Int = DesktopDataStore.activeProfileId,
    ): Boolean = syncMutex.withLock {
        val incoming = normalizeRepositoryData(repository)
        val incomingNorm = normalizeRepoUrl(incoming.url)
        val current = readRepositoriesFromDisk(profileId).toMutableList()
        val index = current.indexOfFirst { normalizeRepoUrl(it.url).equals(incomingNorm, ignoreCase = true) }
        val isNew = index < 0
        if (index >= 0) {
            if (!updateExisting) return false
            val existing = current[index]
            val updatedName = if (incoming.name.isNotBlank() && incoming.name != incoming.url) incoming.name else existing.name
            val updatedIcon = incoming.iconUrl ?: existing.iconUrl
            if (existing.name == updatedName && existing.iconUrl == updatedIcon) {
                return false
            }
            current[index] = existing.copy(
                name = updatedName,
                iconUrl = updatedIcon,
            )
        } else {
            current.add(incoming)
        }
        writeRepositoriesToDisk(current.distinctBy { normalizeRepoUrl(it.url).lowercase() }, profileId)
        isNew
    }

    suspend fun removeRepository(url: String, profileId: Int = DesktopDataStore.activeProfileId) = syncMutex.withLock {
        val targetNorm = normalizeRepoUrl(url)
        val currentList = readRepositoriesFromDisk(profileId)
        val repoToRemove = currentList.find { normalizeRepoUrl(it.url).equals(targetNorm, ignoreCase = true) }

        val current = currentList.filterNot { normalizeRepoUrl(it.url).equals(targetNorm, ignoreCase = true) }
        writeRepositoriesToDisk(current, profileId)

        val stillUsedElsewhere = ProfileExtensionStore.allProfileIdsProvider()
            .filter { it != profileId }
            .any { otherId ->
                ProfileExtensionStore.getProfileRepositories(otherId)
                    ?.any { normalizeRepoUrl(it.url).equals(targetNorm, ignoreCase = true) } == true
            }

        val matchingCacheKey = repoCache.keys.firstOrNull { normalizeRepoUrl(it).equals(targetNorm, ignoreCase = true) }
        val repo = if (stillUsedElsewhere) {
            matchingCacheKey?.let { repoCache[it] }
        } else {
            matchingCacheKey?.let { key ->
                repoCache.remove(key)?.also { removed ->
                    for (listUrl in removed.pluginLists) {
                        pluginsCache.remove(listUrl)
                    }
                    saveCachesToDisk()
                }
            }
        }

        val nameToUse = repo?.name ?: repoToRemove?.name
        val installedForRepo = ProfileExtensionStore.getProfileExtensions(profileId).filter { entry ->
            entry.repoUrl.equals(url, ignoreCase = true) ||
                (!nameToUse.isNullOrBlank() && entry.repoName.equals(nameToUse, ignoreCase = true))
        }
        if (installedForRepo.isNotEmpty()) {
            ProfileExtensionStore.uninstallFromProfile(
                profileId = profileId,
                internalNames = installedForRepo.map { it.internalName },
            )
        }
        if (!stillUsedElsewhere && !nameToUse.isNullOrBlank()) {
            PluginFileUtils.deleteRepositoryDirectory(nameToUse)
        }
    }

    fun loadCachesFromDisk(): Map<String, String> {
        val cachedIcons = mutableMapOf<String, String>()
        try {
            if (repoCacheFile.exists()) {
                val data: Map<String, Repository> = PluginNetworkClient.mapper.readValue(
                    repoCacheFile,
                    object : TypeReference<Map<String, Repository>>() {},
                )
                repoCache.putAll(data)
            }
            if (pluginsCacheFile.exists()) {
                val data: Map<String, List<SitePlugin>> = PluginNetworkClient.mapper.readValue(
                    pluginsCacheFile,
                    object : TypeReference<Map<String, List<SitePlugin>>>() {},
                )
                pluginsCache.putAll(data)
            }
            pluginsCache.values.flatten().forEach { plugin ->
                val icon = plugin.iconUrl
                if (!icon.isNullOrEmpty()) {
                    cachedIcons[plugin.internalName] = icon
                    cachedIcons[plugin.name] = icon
                }
            }
        } catch (e: Exception) {
            AppLogger.e("Failed to load repository caches from disk", e)
        }
        return cachedIcons
    }

    fun saveCachesToDisk() {
        try {
            repoCacheFile.parentFile?.mkdirs()
            PluginNetworkClient.mapper.writeValue(repoCacheFile, HashMap(repoCache))
            PluginNetworkClient.mapper.writeValue(pluginsCacheFile, HashMap(pluginsCache))
        } catch (e: Exception) {
            AppLogger.e("Failed to save repository caches to disk", e)
        }
    }

    fun clearCaches() {
        repoCache.clear()
        pluginsCache.clear()
    }

    fun updateCachedPlugin(listUrl: String, freshPlugin: SitePlugin) {
        val current = pluginsCache[listUrl] ?: return
        val updated = current.map { if (it.internalName == freshPlugin.internalName) freshPlugin else it }
        pluginsCache[listUrl] = updated
        saveCachesToDisk()
    }

    fun readPluginManifest(jarFile: File): Map<String, Any>? {
        if (!jarFile.exists() || jarFile.length() <= 0L) return null
        val lastModified = jarFile.lastModified()
        val cached = manifestCache[jarFile.absolutePath]
        if (cached != null && cached.first == lastModified) {
            return cached.second
        }
        try {
            ZipFile(jarFile).use { zip ->
                val manifestEntry = zip.getEntry("manifest.json") ?: return null
                zip.getInputStream(manifestEntry).use { input ->
                    val data: Map<String, Any> = PluginNetworkClient.mapper.readValue(input, object : TypeReference<Map<String, Any>>() {})
                    manifestCache[jarFile.absolutePath] = Pair(lastModified, data)
                    return data
                }
            }
        } catch (e: Exception) {
            AppLogger.w("Failed to read plugin manifest from ${jarFile.name}: ${e.message}")
            return null
        }
    }
}
