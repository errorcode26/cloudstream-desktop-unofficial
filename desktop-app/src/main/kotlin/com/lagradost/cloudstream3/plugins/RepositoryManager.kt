package com.lagradost.cloudstream3.plugins

import com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager
import com.lagradost.cloudstream3.desktop.repo.ExtensionRepositoryApprovals
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import com.lagradost.common.logging.AppLogger

/**
 * Stub for Android's RepositoryManager class.
 * Aggregator extensions call this to register repositories.
 */
object RepositoryManager {

    suspend fun addRepository(repository: RepositoryData) {
        val rawUrl = repository.url.trim()
        val rawName = repository.name.trim()
        if (rawUrl.isBlank() || rawName.equals("No name", ignoreCase = true)) {
            AppLogger.w("RepositoryManager Stub: Ignoring invalid repository registration (name='$rawName', url='$rawUrl')")
            return
        }

        val icon = repository.iconUrl?.trim()?.takeIf { it.isNotEmpty() }
        val name = if (rawName.isNotBlank()) rawName else rawUrl
        val normalized = RepositoryData(iconUrl = icon, name = name, url = rawUrl)

        val isWorker = System.getProperty("cloudstream.sandbox.worker") == "true"
        if (isWorker) {
            AppLogger.i("RepositoryManager Stub: Forwarding addRepository for ${normalized.name} to host via IPC...")
            com.lagradost.cloudstream3.desktop.sandbox.worker.WorkerHostBridge.addRepository(
                name = normalized.name,
                url = normalized.url,
                iconUrl = normalized.iconUrl
            )
            return
        }

        ExtensionRepositoryApprovals.current.request(normalized.name, normalized.url)
    }

    suspend fun parseRepository(url: String): Repository? {
        AppLogger.i("RepositoryManager Stub: parseRepository called for $url")
        // Check cache / saved repository first to avoid blocking boot with remote network requests
        val cached = DesktopRepositoryManager.getRepositoryManifest(url)
        if (cached != null) {
            val lists = if (cached.pluginLists.isNullOrEmpty()) {
                listOf(DesktopRepositoryManager.getPluginsJsonUrl(url))
            } else {
                cached.pluginLists
            }
            return Repository(
                iconUrl = cached.iconUrl,
                name = cached.name,
                description = cached.description,
                manifestVersion = cached.manifestVersion,
                pluginLists = lists,
            ).also {
                AppLogger.i("RepositoryManager Stub: successfully parsed ${it.name} (from local cache with ${lists.size} lists)")
            }
        }
        val saved = DesktopRepositoryManager.getSavedRepositories().firstOrNull { it.url == url }
        if (saved != null) {
            val listUrl = DesktopRepositoryManager.getPluginsJsonUrl(saved.url)
            return Repository(
                iconUrl = saved.iconUrl,
                name = saved.name,
                description = null,
                manifestVersion = 1,
                pluginLists = listOf(listUrl),
            ).also {
                AppLogger.i("RepositoryManager Stub: successfully parsed ${it.name} (from saved repos with list: $listUrl)")
            }
        }

        val repo = com.lagradost.cloudstream3.desktop.repo.PluginNetworkClient.fetchRepository(url) ?: return null
        return Repository(
            iconUrl = repo.iconUrl,
            name = repo.name,
            description = repo.description,
            manifestVersion = repo.manifestVersion,
            pluginLists = repo.pluginLists,
        ).also {
            AppLogger.i("RepositoryManager Stub: successfully parsed ${it.name}")
        }
    }

    fun getRepositories(): Array<RepositoryData> {
        return DesktopRepositoryManager.getSavedRepositories().toTypedArray()
    }
}

/**
 * Android's internal Repository object used by RepositoryManager
 */
data class Repository(
    val iconUrl: String?,
    val name: String,
    val description: String?,
    val manifestVersion: Int,
    val pluginLists: List<String>,
)
