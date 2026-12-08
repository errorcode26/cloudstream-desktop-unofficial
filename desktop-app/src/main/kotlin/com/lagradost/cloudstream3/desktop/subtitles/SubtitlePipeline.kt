package com.lagradost.cloudstream3.desktop.subtitles

import com.lagradost.cloudstream3.subtitles.AbstractSubtitleEntities.SubtitleSearch
import com.lagradost.cloudstream3.syncproviders.AccountManager
import com.lagradost.common.logging.AppLogger
import com.lagradost.runtime.executor.SafePluginInvoker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

object SubtitlePipeline {
    private const val TAG = "SubtitlePipeline"

    suspend fun searchSubtitles(
        query: String,
        lang: String?,
        season: Int?,
        episode: Int?,
        imdbId: String? = null,
        tmdbId: Int? = null,
        year: Int? = null,
        mediaType: String? = null,
    ): List<Map<String, Any?>> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        val isSeriesHint = mediaType.equals("series", ignoreCase = true) ||
            (season != null && season > 0) ||
            (episode != null && episode > 0)

        var resolvedImdb = imdbId?.trim()?.takeIf { it.startsWith("tt", ignoreCase = true) }
            ?: cleanQuery.takeIf { it.matches(Regex("""^tt\d{5,}$""", RegexOption.IGNORE_CASE)) }?.lowercase()

        if (resolvedImdb == null && tmdbId != null && tmdbId > 0) {
            resolvedImdb = SubtitleTitleSuggestionService.resolveImdbFromTmdb(tmdbId, isSeriesHint)
        }

        val search = SubtitleSearch(
            query = cleanQuery,
            lang = lang?.takeIf { it.isNotBlank() && !it.equals("all", true) },
            imdbId = resolvedImdb,
            tmdbId = tmdbId?.takeIf { it > 0 },
            seasonNumber = season,
            epNumber = episode,
            year = year?.takeIf { it > 0 },
        )

        AppLogger.i(TAG, "Starting concurrent subtitle search for '$cleanQuery' [lang=${lang ?: "all"}, s=$season, e=$episode, imdb=$resolvedImdb, tmdb=$tmdbId]")

        val allResults = mutableListOf<Map<String, Any?>>()
        val deferredList = AccountManager.subtitleProviders.map { provider ->
            async {
                val auth = AccountManager.cachedAccounts[provider.idPrefix]?.firstOrNull()
                SafePluginInvoker.invokeOrNull(
                    tag = "SubSearch:${provider.name}",
                    providerName = provider.name,
                    timeoutMs = SafePluginInvoker.TIMEOUT_SEARCH_MS,
                ) {
                    provider.search(auth, search)
                }
            }
        }

        val providerResults = deferredList.awaitAll().filterNotNull()
        for (subList in providerResults) {
            for (sub in subList) {
                val norm = LanguageNormalizer.normalize(sub.lang)
                allResults.add(
                    mapOf(
                        "idPrefix" to sub.idPrefix,
                        "name" to sub.name,
                        "lang" to sub.lang,
                        "langName" to norm.displayName,
                        "langBadge" to norm.badge,
                        "data" to sub.data,
                        "source" to sub.source,
                        "seasonNumber" to sub.seasonNumber,
                        "epNumber" to sub.epNumber,
                    ),
                )
            }
        }

        AppLogger.i(TAG, "Completed: total ${allResults.size} subtitles aggregated")
        return@withContext allResults
    }
}
