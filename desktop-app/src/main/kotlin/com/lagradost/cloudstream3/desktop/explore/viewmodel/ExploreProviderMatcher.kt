package com.lagradost.cloudstream3.desktop.explore.viewmodel

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.data.providers.LazyPluginProvider
import com.lagradost.cloudstream3.desktop.explore.models.ExploreItem
import com.lagradost.cloudstream3.desktop.explore.models.ProviderMatch
import com.lagradost.cloudstream3.desktop.explore.search.AddonSearchResultGroup
import com.lagradost.cloudstream3.desktop.init.SafeModeState
import com.lagradost.cloudstream3.desktop.init.loadPluginForJarOnDemand
import com.lagradost.cloudstream3.desktop.init.remainingPluginArchives
import com.lagradost.cloudstream3.desktop.metadata.stremio.StremioAddonClient
import com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository
import com.lagradost.cloudstream3.desktop.torrent.DesktopTorrentEngine
import com.lagradost.cloudstream3.desktop.ui.badges.CardTitleSanitizer
import com.lagradost.common.logging.AppLogger
import com.lagradost.runtime.executor.SafePluginInvoker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Handles provider discovery, plugin searching, Stremio metadata enrichment,
 * and fuzzy title matching against scraping providers.
 */
internal object ExploreProviderMatcher {

    private fun readyProviders(): List<MainAPI> {
        val selected = ActiveProviderRepository.currentSelectedProvider.value
        return APIHolder.allProviders.filter {
            it !is LazyPluginProvider && ActiveProviderRepository.isRealContentProvider(it)
        }.sortedBy { it !== selected }
    }

    private fun <T : Any> searchProviders(
        searchSemaphore: Semaphore,
        search: suspend (MainAPI) -> T?,
    ): Flow<T> = searchAvailableProviders(
        ready = ::readyProviders,
        loadRemaining = { onAvailable ->
            if (!SafeModeState.isSafeMode.value) {
                for (archive in remainingPluginArchives()) {
                    if (SafeModeState.isSafeMode.value) break
                    if (loadPluginForJarOnDemand(archive)) onAvailable()
                }
            }
        },
        providerKey = ActiveProviderRepository::getProviderKey,
        searchSemaphore = searchSemaphore,
        search = search,
    )

    fun searchPlugins(
        query: String,
        searchSemaphore: Semaphore,
    ): Flow<List<AddonSearchResultGroup>> = searchProviders(searchSemaphore) { provider ->
        if ((!provider.hasMainPage && provider.supportedTypes.isEmpty()) ||
            (!DesktopTorrentEngine.isP2pReady && DesktopTorrentEngine.isPureTorrentProvider(provider))
        ) return@searchProviders null
        val results = SafePluginInvoker.invokeOrNull(
            tag = "Explore:PluginSearch:${provider.name}",
            timeoutMs = SafePluginInvoker.TIMEOUT_SEARCH_MS,
        ) { provider.search(query, 1) }?.items.orEmpty()
        if (results.isEmpty()) return@searchProviders null
        AddonSearchResultGroup(addonName = provider.name, items = results.map { result ->
            ExploreItem(
                id = result.url,
                type = when (result.type) {
                    TvType.TvSeries -> "series"
                    TvType.Anime, TvType.AnimeMovie, TvType.OVA -> "anime"
                    else -> "movie"
                },
                name = result.name,
                posterUrl = result.posterUrl,
                providerName = provider.name,
                itemUrl = result.url,
                genres = emptyList(),
            )
        })
    }.runningFold(emptyList()) { groups, group -> groups + group }

    suspend fun resolveProviderMatches(
        item: ExploreItem,
        searchSemaphore: Semaphore,
        onEnrichmentUpdated: (ExploreItem) -> Unit,
        onMatchesUpdated: (List<ProviderMatch>) -> Unit,
        refresh: Boolean = false,
    ) = coroutineScope {
        // 1. Asynchronously enrich metadata (logo, backdrop, etc.)
        if (!refresh) launch {
            try {
                val meta = StremioAddonClient.getMeta(item.id, item.type)
                if (meta != null) {
                    val enriched = item.copy(
                        logoUrl = meta.logo?.takeIf { it.isNotBlank() } ?: item.logoUrl,
                        backgroundUrl = (meta.background?.replace("t/p/original//", "t/p/original/"))?.takeIf { it.isNotBlank() } ?: item.backgroundUrl,
                        posterUrl = meta.poster?.takeIf { it.isNotBlank() } ?: item.posterUrl,
                        description = meta.description?.takeIf { it.isNotBlank() } ?: item.description,
                        rating = meta.imdbRating?.toDoubleOrNull() ?: item.rating,
                        releaseYear = meta.releaseInfo?.takeIf { it.isNotBlank() } ?: item.releaseYear,
                        genres = if (meta.genres.isNullOrEmpty()) item.genres else meta.genres,
                    )
                    onEnrichmentUpdated(enriched)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.d("ExploreProviderMatcher", "Stremio meta enrichment skipped: ${e.message}")
            }
        }

        val cleanTitle = CardTitleSanitizer.sanitize(item.name).displayTitle
        val searchTitle = cleanTitle.ifBlank { item.name }
        val aggregatedMatches = mutableListOf<ProviderMatch>()
        searchProviders(searchSemaphore) { provider ->
            val results = SafePluginInvoker.invokeOrNull(
                tag = "Explore:Search:${provider.name}",
                timeoutMs = SafePluginInvoker.TIMEOUT_SEARCH_MS,
            ) { provider.search(searchTitle, 1) }?.items.orEmpty()
            results.mapNotNull { result ->
                if (!ExploreFilterEngine.isTitleRelevant(searchTitle, result.name)) return@mapNotNull null
                val meta = CardTitleSanitizer.sanitize(result.name)
                ProviderMatch(provider.name, result, meta.displayTitle, meta.qualityText, meta.hasSub, meta.hasDub)
            }.takeIf { it.isNotEmpty() }
        }.collect { matches ->
            aggregatedMatches.addAll(matches)
            if (!refresh) onMatchesUpdated(aggregatedMatches.toList())
        }
        onMatchesUpdated(aggregatedMatches.toList())
    }
}

internal fun <T : Any> searchAvailableProviders(
    ready: () -> List<MainAPI>,
    loadRemaining: suspend (onAvailable: () -> Unit) -> Unit,
    providerKey: (MainAPI) -> String,
    searchSemaphore: Semaphore,
    search: suspend (MainAPI) -> T?,
): Flow<T> = channelFlow {
    val dispatched = mutableSetOf<String>()
    fun dispatchReady() {
        coroutineContext.ensureActive()
        for (provider in ready()) {
            if (!dispatched.add(providerKey(provider))) continue
            launch {
                searchSemaphore.withPermit {
                    try {
                        search(provider)?.let { send(it) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLogger.d("ExploreProviderMatcher", "Provider search error for ${provider.name}: ${e.message}")
                    }
                }
            }
        }
    }
    dispatchReady()
    loadRemaining(::dispatchReady)
}
