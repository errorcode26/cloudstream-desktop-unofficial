package com.lagradost.cloudstream3.desktop.data.history

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.desktop.data.providers.LazyPluginProvider
import com.lagradost.cloudstream3.desktop.init.SafeModeState
import com.lagradost.cloudstream3.desktop.init.installedPluginArchives
import com.lagradost.cloudstream3.desktop.init.loadPluginForJarOnDemand
import com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository
import com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager
import com.lagradost.common.storage.WatchHistory
import com.lagradost.runtime.loader.ExtensionLoader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.net.URI

internal sealed interface WatchHistorySource {
    data class Ready(val provider: MainAPI) : WatchHistorySource
    data object Missing : WatchHistorySource
    data object Unavailable : WatchHistorySource
}

private fun watchHistoryProviderCandidates(history: WatchHistory, providers: List<MainAPI>): List<MainAPI> {
    val repository = history.apiName.substringBefore("::", missingDelimiterValue = "")
    val name = history.apiName.substringAfter("::")
    return providers.filter { provider ->
        val providerRepo = com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository
            .getRepoDisplayLabel(provider.sourcePlugin)
            ?: provider.sourcePlugin?.let { File(it).parentFile?.name }
        val entryRepo = provider.sourcePlugin?.let {
            com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getEntryForJar(File(it))?.repoName
        }
        provider.name.equals(name, ignoreCase = true) && (
            repository.isEmpty() ||
                repository.equals(entryRepo, ignoreCase = true) ||
                repository.equals(providerRepo, ignoreCase = true)
            )
    }
}

internal fun findWatchHistoryProvider(history: WatchHistory, providers: List<MainAPI>): MainAPI? {
    val matching = watchHistoryProviderCandidates(history, providers).filterNot { it is LazyPluginProvider }
    if (matching.size <= 1) return matching.singleOrNull()

    val host = historyHost(history.showUrl) ?: return null
    return matching.singleOrNull { historyHost(it.mainUrl) == host }
}

private fun historyHost(url: String): String? = runCatching { URI(url).host?.lowercase()?.removePrefix("www.") }.getOrNull()

internal class WatchHistorySourceResolver(
    private val providers: () -> List<MainAPI> = { APIHolder.allProviders.toList() },
    private val installed: () -> List<File> = { installedPluginArchives(strict = true) },
    private val sourceHints: (WatchHistory, List<File>) -> Set<File> = ::findArchiveHints,
    private val isLoaded: (File) -> Boolean = { ExtensionLoader.isPluginLoaded(it.absolutePath) },
    private val load: suspend (File) -> Boolean = ::loadPluginForJarOnDemand,
    private val safeMode: () -> Boolean = { SafeModeState.isSafeMode.value },
) {
    suspend fun resolve(history: WatchHistory): WatchHistorySource {
        findWatchHistoryProvider(history, providers())?.let { return WatchHistorySource.Ready(it) }
        if (history.apiName.isBlank() || safeMode()) return WatchHistorySource.Unavailable

        val repository = history.apiName.substringBefore("::", missingDelimiterValue = "")
        val archives = try {
            installed().filter { archive ->
                val entryRepo = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getEntryForJar(archive)?.repoName
                repository.isEmpty() ||
                    entryRepo.equals(repository, ignoreCase = true) ||
                    archive.parentFile?.name.equals(repository, ignoreCase = true)
            }
        } catch (_: IOException) {
            return WatchHistorySource.Unavailable
        }
        val hints = sourceHints(history, archives)
        var couldNotCheck = false
        // Older entries only record the provider name. One archive can register multiple providers.
        for (archive in hints.ifEmpty { archives.toSet() }) {
            currentCoroutineContext().ensureActive()
            if (safeMode()) return WatchHistorySource.Unavailable
            if (!isLoaded(archive) && !load(archive)) couldNotCheck = true
            findWatchHistoryProvider(history, providers())?.let { return WatchHistorySource.Ready(it) }
        }
        if (hints.isNotEmpty() || couldNotCheck || watchHistoryProviderCandidates(history, providers()).isNotEmpty()) {
            return WatchHistorySource.Unavailable
        }
        return WatchHistorySource.Missing
    }
}

private fun findArchiveHints(history: WatchHistory, archives: List<File>): Set<File> {
    val name = history.apiName.substringAfter("::")
    val stubPaths = ActiveProviderRepository.allRealProviders.value.filterIsInstance<LazyPluginProvider>()
        .filter { it.name.equals(name, ignoreCase = true) }
        .mapNotNull { it.sourcePlugin }.toSet()
    return archives.filterTo(mutableSetOf()) { archive ->
        val manifest = DesktopRepositoryManager.readPluginManifest(archive)
        archive.absolutePath in stubPaths || archive.nameWithoutExtension.equals(name, ignoreCase = true) ||
            manifest?.get("internalName")?.toString().equals(name, ignoreCase = true) ||
            manifest?.get("name")?.toString().equals(name, ignoreCase = true)
    }
}
