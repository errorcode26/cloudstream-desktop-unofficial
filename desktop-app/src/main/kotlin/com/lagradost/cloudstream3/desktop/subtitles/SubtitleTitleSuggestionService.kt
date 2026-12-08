package com.lagradost.cloudstream3.desktop.subtitles

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.desktop.metadata.MetadataConfig
import com.lagradost.cloudstream3.desktop.stremio.StremioAddonManager
import com.lagradost.cloudstream3.desktop.stremio.StremioTransport
import com.lagradost.cloudstream3.desktop.ui.screens.details.TmdbEnrichmentService
import com.lagradost.cloudstream3.desktop.ui.screens.details.TmdbRateLimiter
import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

data class SubtitleTitleSuggestion(
    val title: String,
    val releaseYear: String? = null,
    val year: Int? = null,
    val mediaType: String,
    val imdbId: String? = null,
    val tmdbId: Int? = null,
    val source: String,
)

object SubtitleTitleSuggestionService {
    private const val TAG = "SubTitleSuggest"
    private const val PUBLIC_CATALOG_MANIFEST_URL = "https://v3-cinemeta.strem.io/manifest.json"
    private const val MAX_CACHE_ENTRIES = 128

    private val mapper = jacksonObjectMapper()
    private val tmdbToImdbCache = ConcurrentHashMap<String, String>()
    private val YEAR_SUFFIX_REGEX = Regex("""(?:^|\s)[\(\[]?((?:19|20)\d{2})[\)\]]?(?=\s|$)""")
    private val RELEASE_NOISE_REGEX = Regex(
        """(?i)\b(2160p|1080p|720p|480p|4k|uhd|hdr\d*|dv|dolby|web[-_. ]?dl|webrip|bluray|brrip|bdrip|x264|x265|h264|h265|hevc|av1|aac|ac3|eac3|dts|remux|proper|repack|extended|uncut|directors?\.cut)\b""",
    )
    private val EPISODE_TAG_REGEX = Regex("""(?i)\b(?:s\d{1,2}e\d{1,3}|season\s*\d+|episode\s*\d+|s\d{1,2})\b""")

    suspend fun suggestTitles(
        rawQuery: String,
        preferredType: String? = null,
        limit: Int = 8,
    ): List<SubtitleTitleSuggestion> = withContext(Dispatchers.IO) {
        val (cleanTitle, extractedYear) = parseQueryAndYear(rawQuery)
        if (cleanTitle.length < 2) return@withContext emptyList()

        // Direct IMDb ID entry supports immediate manual override without lookup delay.
        if (cleanTitle.matches(Regex("""^tt\d{5,}$""", RegexOption.IGNORE_CASE))) {
            return@withContext listOf(
                SubtitleTitleSuggestion(
                    title = cleanTitle.lowercase(),
                    releaseYear = null,
                    year = extractedYear,
                    mediaType = preferredType ?: "movie",
                    imdbId = cleanTitle.lowercase(),
                    source = "IMDb ID",
                ),
            )
        }

        val catalogDeferred = async {
            withTimeoutOrNull(3500L) {
                fetchCatalogSuggestions(cleanTitle, preferredType)
            }.orEmpty()
        }
        val tmdbDeferred = async {
            withTimeoutOrNull(3500L) {
                fetchTmdbSuggestions(cleanTitle, preferredType)
            }.orEmpty()
        }

        val combined = catalogDeferred.await() + tmdbDeferred.await()
        mergeAndRankSuggestions(combined, cleanTitle, extractedYear, preferredType, limit)
    }

    suspend fun resolveImdbFromTmdb(tmdbId: Int, isSeries: Boolean): String? = withContext(Dispatchers.IO) {
        if (tmdbId <= 0) return@withContext null
        val mediaType = if (isSeries) "tv" else "movie"
        val cacheKey = "$mediaType:$tmdbId"
        tmdbToImdbCache[cacheKey]?.let { return@withContext it }

        val apiKey = TmdbEnrichmentService.TMDB_API_KEY
        if (apiKey.isBlank()) return@withContext null

        try {
            TmdbRateLimiter.acquire()
            val url = "https://api.themoviedb.org/3/$mediaType/$tmdbId/external_ids?api_key=$apiKey"
            val body = app.get(url, timeout = 3500L).text
            val imdbId = mapper.readTree(body).get("imdb_id")?.asText()
                ?.trim()
                ?.takeIf { it.startsWith("tt", ignoreCase = true) && !it.equals("tt0000000", ignoreCase = true) }
            if (imdbId != null) {
                if (tmdbToImdbCache.size >= MAX_CACHE_ENTRIES) {
                    tmdbToImdbCache.clear()
                }
                tmdbToImdbCache[cacheKey] = imdbId
            }
            imdbId
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.d(TAG, "TMDB external_ids lookup failed for $cacheKey: ${e.message}")
            null
        }
    }

    suspend fun resolveBestImdbId(rawQuery: String, isSeries: Boolean): String? = withContext(Dispatchers.IO) {
        val (cleanTitle, extractedYear) = parseQueryAndYear(rawQuery)
        if (cleanTitle.isBlank()) return@withContext null
        if (cleanTitle.matches(Regex("""^tt\d{5,}$""", RegexOption.IGNORE_CASE))) {
            return@withContext cleanTitle.lowercase()
        }

        val typeHint = if (isSeries) "series" else "movie"
        val suggestions = suggestTitles(rawQuery, preferredType = typeHint, limit = 6)
        val best = suggestions.firstOrNull { candidate ->
            val typeOk = candidate.mediaType.equals(typeHint, ignoreCase = true)
            val yearOk = extractedYear == null || candidate.year == null || kotlin.math.abs(candidate.year - extractedYear) <= 1
            typeOk && yearOk && isTitleMatch(cleanTitle, candidate.title)
        } ?: suggestions.firstOrNull { isTitleMatch(cleanTitle, it.title) }
            ?: return@withContext null

        best.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) }
            ?: best.tmdbId?.let { resolveImdbFromTmdb(it, best.mediaType.equals("series", ignoreCase = true)) }
    }

    private suspend fun fetchCatalogSuggestions(
        query: String,
        preferredType: String?,
    ): List<SubtitleTitleSuggestion> {
        val targets = mutableListOf<Pair<String, List<Pair<String, String>>>>()
        val enabledMeta = StremioAddonManager.getEnabledMetadataAddons()

        for (addon in enabledMeta) {
            val cats = addon.searchableCatalogs.mapNotNull { cat ->
                val catType = cat.type.lowercase()
                if (catType in setOf("movie", "series") && cat.id.isNotBlank()) {
                    catType to cat.id
                } else {
                    null
                }
            }.distinct()
            val effectiveCats = cats.ifEmpty { listOf("movie" to "top", "series" to "top") }
            targets.add(addon.manifestUrl to effectiveCats)
        }

        val customMetaUrl = MetadataConfig.stremioAddonUrl.value.trim()
        if (MetadataConfig.stremioAddonEnabled.value && customMetaUrl.isNotBlank()) {
            val normalizedCustom = StremioTransport.normalizeManifestUrl(customMetaUrl)
            if (targets.none { it.first.equals(normalizedCustom, ignoreCase = true) }) {
                targets.add(normalizedCustom to listOf("movie" to "top", "series" to "top"))
            }
        }

        if (targets.none { it.first.contains("v3-cinemeta.strem.io", ignoreCase = true) }) {
            targets.add(PUBLIC_CATALOG_MANIFEST_URL to listOf("movie" to "top", "series" to "top"))
        }

        val prioritized = targets.flatMap { (manifestUrl, cats) ->
            val orderedCats = if (preferredType != null) {
                cats.sortedByDescending { it.first.equals(preferredType, ignoreCase = true) }
            } else {
                cats
            }
            orderedCats.map { (type, catId) -> Triple(manifestUrl, type, catId) }
        }

        val deferred = prioritized.take(4).map { (manifestUrl, type, catId) ->
            manifestUrl to (type to catId)
        }
        return coroutineScope {
            deferred.map { (manifestUrl, typeAndCat) ->
                async {
                    queryCatalogUrl(manifestUrl, typeAndCat.first, typeAndCat.second, query)
                }
            }.awaitAll().flatten()
        }
    }

    private suspend fun queryCatalogUrl(
        manifestUrl: String,
        type: String,
        catalogId: String,
        query: String,
    ): List<SubtitleTitleSuggestion> {
        return try {
            val url = StremioTransport.buildCatalogSearchUrl(manifestUrl, type, catalogId, query)
            val body = app.get(url, headers = mapOf("Accept" to "application/json"), timeout = 3000L).text
            val root = mapper.readTree(body)
            val metas = root.get("metas") ?: return emptyList()
            val sourceLabel = if (manifestUrl.contains("v3-cinemeta", ignoreCase = true)) "Cinemeta" else "Addon"

            metas.take(6).mapNotNull { meta ->
                parseCatalogMeta(meta, fallbackType = type, source = sourceLabel)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun parseCatalogMeta(
        meta: JsonNode,
        fallbackType: String,
        source: String,
    ): SubtitleTitleSuggestion? {
        val id = meta.get("id")?.asText()?.trim() ?: return null
        if (!id.startsWith("tt", ignoreCase = true)) return null
        val name = meta.get("name")?.asText()?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val rawType = meta.get("type")?.asText()?.trim()?.lowercase()
        val mediaType = if (rawType == "series" || rawType == "tv") "series" else if (rawType == "movie") "movie" else fallbackType
        val releaseInfo = meta.get("releaseInfo")?.asText()?.trim()?.takeIf { it.isNotBlank() }
            ?: meta.get("year")?.asText()?.trim()?.takeIf { it.isNotBlank() }
        val year = releaseInfo?.let { Regex("""(19\d{2}|20\d{2})""").find(it)?.value?.toIntOrNull() }
            ?: meta.get("year")?.asInt()?.takeIf { it in 1880..2100 }
        return SubtitleTitleSuggestion(
            title = name,
            releaseYear = releaseInfo ?: year?.toString(),
            year = year,
            mediaType = mediaType,
            imdbId = id,
            source = source,
        )
    }

    private suspend fun fetchTmdbSuggestions(
        query: String,
        preferredType: String?,
    ): List<SubtitleTitleSuggestion> {
        val apiKey = TmdbEnrichmentService.TMDB_API_KEY
        if (apiKey.isBlank()) return emptyList()

        return try {
            TmdbRateLimiter.acquire()
            val encoded = URLEncoder.encode(query, "UTF-8")
            val endpoint = when (preferredType?.lowercase()) {
                "movie" -> "movie"
                "series", "tv" -> "tv"
                else -> "multi"
            }
            val url = "https://api.themoviedb.org/3/search/$endpoint?api_key=$apiKey&query=$encoded&page=1"
            val body = app.get(url, timeout = 3000L).text
            val results = mapper.readTree(body).get("results") ?: return emptyList()

            val mapped = results.mapNotNull { item ->
                parseTmdbItem(item, endpoint)
            }
            if (mapped.isNotEmpty() || endpoint == "multi") {
                mapped.take(6)
            } else {
                // Retry multi search if a guessed type returned zero TMDB hits (e.g. searching a movie while watching a series).
                TmdbRateLimiter.acquire()
                val multiUrl = "https://api.themoviedb.org/3/search/multi?api_key=$apiKey&query=$encoded&page=1"
                val multiBody = app.get(multiUrl, timeout = 3000L).text
                mapper.readTree(multiBody).get("results")?.mapNotNull { parseTmdbItem(it, "multi") }?.take(6).orEmpty()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun parseTmdbItem(item: JsonNode, endpoint: String): SubtitleTitleSuggestion? {
        val rawType = item.get("media_type")?.asText()?.lowercase()
            ?: if (endpoint == "movie") "movie" else if (endpoint == "tv") "tv" else return null
        if (rawType != "movie" && rawType != "tv") return null

        val mediaType = if (rawType == "tv") "series" else "movie"
        val title = (if (rawType == "tv") item.get("name")?.asText() else item.get("title")?.asText())
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val tmdbId = item.get("id")?.asInt()?.takeIf { it > 0 } ?: return null
        val dateStr = if (rawType == "tv") item.get("first_air_date")?.asText() else item.get("release_date")?.asText()
        val year = dateStr?.take(4)?.toIntOrNull()?.takeIf { it in 1880..2100 }

        return SubtitleTitleSuggestion(
            title = title,
            releaseYear = year?.toString(),
            year = year,
            mediaType = mediaType,
            tmdbId = tmdbId,
            source = "TMDB",
        )
    }

    internal fun mergeAndRankSuggestions(
        raw: List<SubtitleTitleSuggestion>,
        cleanQuery: String,
        targetYear: Int?,
        preferredType: String?,
        limit: Int,
    ): List<SubtitleTitleSuggestion> {
        val byKey = LinkedHashMap<String, SubtitleTitleSuggestion>()
        for (item in raw) {
            val normTitle = normalizeForMatch(item.title)
            val key = "$normTitle|${item.mediaType}|${item.year ?: 0}"
            val existing = byKey[key]
            if (existing == null) {
                // Also merge when same imdbId already appeared.
                val imdbKey = item.imdbId?.lowercase()?.let { id ->
                    byKey.entries.firstOrNull { it.value.imdbId.equals(id, ignoreCase = true) }?.key
                }
                if (imdbKey != null) {
                    byKey[imdbKey] = mergeSuggestionPair(byKey.getValue(imdbKey), item)
                } else {
                    byKey[key] = item
                }
            } else {
                byKey[key] = mergeSuggestionPair(existing, item)
            }
        }

        val normQ = normalizeForMatch(cleanQuery)
        return byKey.values
            .sortedWith(
                compareByDescending<SubtitleTitleSuggestion> {
                    val nt = normalizeForMatch(it.title)
                    var score = 0
                    if (nt == normQ) score += 100
                    else if (nt.startsWith(normQ)) score += 60
                    else if (nt.contains(normQ)) score += 30
                    if (targetYear != null && it.year == targetYear) score += 40
                    if (!preferredType.isNullOrBlank() && it.mediaType.equals(preferredType, ignoreCase = true)) score += 15
                    if (it.imdbId != null) score += 20
                    if (it.tmdbId != null) score += 5
                    score
                }.thenByDescending { it.year ?: 0 },
            )
            .take(limit)
    }

    private fun mergeSuggestionPair(
        a: SubtitleTitleSuggestion,
        b: SubtitleTitleSuggestion,
    ): SubtitleTitleSuggestion {
        val richerRelease = when {
            a.releaseYear != null && b.releaseYear != null ->
                if (b.releaseYear.length > a.releaseYear.length) b.releaseYear else a.releaseYear
            else -> a.releaseYear ?: b.releaseYear
        }
        val combinedSource = if (a.source == b.source) a.source else "Cinemeta · TMDB"
        return a.copy(
            releaseYear = richerRelease,
            year = a.year ?: b.year,
            imdbId = a.imdbId ?: b.imdbId,
            tmdbId = a.tmdbId ?: b.tmdbId,
            source = combinedSource,
        )
    }

    internal fun parseQueryAndYear(rawQuery: String): Pair<String, Int?> {
        var working = rawQuery.trim()
        val yearMatch = YEAR_SUFFIX_REGEX.findAll(working).lastOrNull()
        val extractedYear = yearMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (yearMatch != null) {
            working = working.removeRange(yearMatch.range).trim()
        }
        working = working
            .replace(EPISODE_TAG_REGEX, " ")
            .replace(RELEASE_NOISE_REGEX, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return (working.ifBlank { rawQuery.trim() }) to extractedYear
    }

    internal fun isTitleMatch(query: String, candidate: String): Boolean {
        val qTokens = tokenize(query)
        val cTokens = tokenize(candidate)
        if (qTokens.isEmpty() || cTokens.isEmpty()) return false
        if (qTokens == cTokens) return true
        val intersection = qTokens.intersect(cTokens)
        return intersection.size.toDouble() / qTokens.size >= 0.7 && intersection.isNotEmpty()
    }

    private fun normalizeForMatch(text: String): String {
        return Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun tokenize(text: String): Set<String> {
        val cleaned = normalizeForMatch(text)
            .replace(Regex("(?i)\\b(season\\s*\\d+|s\\d+|\\d{4})\\b"), " ")
        return cleaned.split(" ").filter { it.length > 1 }.toSet()
    }
}
