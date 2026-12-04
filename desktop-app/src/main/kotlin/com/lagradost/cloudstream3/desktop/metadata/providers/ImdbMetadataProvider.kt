package com.lagradost.cloudstream3.desktop.metadata.providers

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.desktop.metadata.EpisodeRatingCoordinator
import com.lagradost.cloudstream3.desktop.metadata.MetadataEnrichmentCallbacks
import com.lagradost.cloudstream3.desktop.metadata.MetadataEnrichmentContext
import com.lagradost.cloudstream3.desktop.metadata.MetadataMatch
import com.lagradost.cloudstream3.desktop.metadata.MetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.RatingSource
import com.lagradost.cloudstream3.desktop.metadata.isAnimeMedia
import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody

object ImdbMetadataProvider : MetadataProvider {
    private const val TAG = "ImdbProvider"
    private const val DEFAULT_GRAPHQL_URL = "https://caching.graphql.imdb.com/"
    private val mapper = ObjectMapper()
    private val IMDB_ID_REGEX = Regex("""\b(tt\d{6,10})\b""")

    internal var graphqlEndpointOverrideForTesting: String? = null

    override val id: String = "imdb"
    override val displayName: String = "IMDb"
    override val priority: Int = 1
    override val supportedTypes: Set<TvType> = setOf(
        TvType.Movie,
        TvType.TvSeries,
        TvType.Cartoon,
        TvType.Documentary,
        TvType.AsianDrama,
    )

    override suspend fun resolve(
        title: String,
        year: Int?,
        type: TvType,
        rawUrl: String?,
    ): MetadataMatch? {
        val directImdb = rawUrl?.let { IMDB_ID_REGEX.find(it)?.groupValues?.get(1) }
            ?.takeIf { it != "tt0000000" }
            ?: return null

        return MetadataMatch(
            providerId = id,
            matchedTitle = title,
            matchedYear = year,
            imdbId = directImdb,
        )
    }

    override suspend fun enrich(
        loaded: LoadResponse,
        match: MetadataMatch?,
        context: MetadataEnrichmentContext,
        callbacks: MetadataEnrichmentCallbacks,
    ): Boolean {
        if (loaded.isAnimeMedia()) return false

        val imdbId = context.directImdbId
            ?: match?.imdbId
            ?: loaded.syncData["imdb"]?.takeIf { it.startsWith("tt") && it != "tt0000000" }
            ?: return false

        val isMovie = loaded.type == TvType.Movie || loaded.type == TvType.AnimeMovie
        val seasons = if (isMovie) {
            emptyList()
        } else {
            val allEpisodes = when (loaded) {
                is TvSeriesLoadResponse -> loaded.episodes
                else -> emptyList()
            }
            allEpisodes.mapNotNull { it.season }.filter { it > 0 }.distinct().ifEmpty { listOf(1) }.take(12)
        }

        return try {
            val ratedMap = fetchAndApplyRatings(
                loaded = loaded,
                imdbId = imdbId,
                seasons = seasons,
                isMovie = isMovie,
                callbacks = callbacks,
            )
            AppLogger.i(TAG, "IMDb enrichment finished for $imdbId (${ratedMap.size} episodes rated)")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "IMDb enrichment failed for $imdbId: ${e.message}")
            false
        }
    }

    suspend fun enrichSeason(
        loaded: LoadResponse,
        imdbId: String,
        seasonNumber: Int,
        existingUiSources: Map<Pair<Int, Int>, RatingSource> = emptyMap(),
    ): Map<Pair<Int, Int>, RatingSource> {
        if (loaded.isAnimeMedia() || seasonNumber <= 0 || !imdbId.startsWith("tt")) return emptyMap()
        return try {
            fetchAndApplyRatings(
                loaded = loaded,
                imdbId = imdbId,
                seasons = listOf(seasonNumber),
                isMovie = false,
                callbacks = MetadataEnrichmentCallbacks(),
                existingUiSources = existingUiSources,
                includeShowRating = false,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "IMDb season $seasonNumber enrichment failed for $imdbId: ${e.message}")
            emptyMap()
        }
    }

    private suspend fun fetchAndApplyRatings(
        loaded: LoadResponse,
        imdbId: String,
        seasons: List<Int>,
        isMovie: Boolean,
        callbacks: MetadataEnrichmentCallbacks,
        existingUiSources: Map<Pair<Int, Int>, RatingSource> = emptyMap(),
        includeShowRating: Boolean = true,
    ): Map<Pair<Int, Int>, RatingSource> = withContext(Dispatchers.IO) {
        val endpoint = graphqlEndpointOverrideForTesting ?: DEFAULT_GRAPHQL_URL
        val combinedRated = LinkedHashMap<Pair<Int, Int>, RatingSource>()

        if (isMovie || seasons.isEmpty()) {
            val query = """
                {
                  title(id: "$imdbId") {
                    ratingsSummary { aggregateRating }
                  }
                }
            """.trimIndent()
            val root = executeGraphQl(endpoint, query) ?: return@withContext emptyMap()
            applyImdbResponse(
                loaded = loaded,
                rootNode = root,
                callbacks = callbacks,
                existingUiSources = existingUiSources,
                includeShowRating = includeShowRating,
            )
            return@withContext combinedRated
        }

        // Fetch per season cleanly so large shows stay well within page limits and support multi-season shows.
        seasons.forEachIndexed { idx, seasonNum ->
            var cursor: String? = null
            var pages = 0
            do {
                val afterClause = cursor?.let { ", after: \"$it\"" } ?: ""
                val showHeaderField = if (idx == 0 && pages == 0 && includeShowRating) {
                    "ratingsSummary { aggregateRating }"
                } else {
                    ""
                }
                val query = """
                    {
                      title(id: "$imdbId") {
                        $showHeaderField
                        episodes {
                          episodes(first: 100$afterClause, filter: { includeSeasons: ["$seasonNum"] }) {
                            pageInfo { hasNextPage endCursor }
                            edges {
                              node {
                                series { episodeNumber { seasonNumber episodeNumber } }
                                ratingsSummary { aggregateRating }
                              }
                            }
                          }
                        }
                      }
                    }
                """.trimIndent()
                val root = executeGraphQl(endpoint, query) ?: break
                val batch = applyImdbResponse(
                    loaded = loaded,
                    rootNode = root,
                    callbacks = callbacks,
                    existingUiSources = existingUiSources,
                    includeShowRating = (idx == 0 && pages == 0 && includeShowRating),
                )
                combinedRated.putAll(batch)

                val pageInfo = root.get("data")?.get("title")?.get("episodes")?.get("episodes")?.get("pageInfo")
                val hasNext = pageInfo?.get("hasNextPage")?.asBoolean() == true
                cursor = if (hasNext) pageInfo.get("endCursor")?.asText()?.takeIf { it.isNotBlank() } else null
                pages++
            } while (cursor != null && pages < 5)
        }

        if (combinedRated.isNotEmpty()) {
            callbacks.onEpisodeRatingSourcesLoaded(combinedRated)
            callbacks.onEpisodeThumbnailsEnriched()
        }
        combinedRated
    }

    private suspend fun executeGraphQl(endpoint: String, query: String): JsonNode? {
        val bodyJson = mapper.writeValueAsString(mapOf("query" to query))
        val text = app.post(
            url = endpoint,
            requestBody = bodyJson.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()),
            headers = mapOf(
                "Content-Type" to "application/json",
                "Accept" to "application/json",
                "x-imdb-client-name" to "imdb-web-next",
            ),
            timeout = 8000L,
        ).text
        if (text.isBlank()) return null
        return runCatching { mapper.readTree(text) }.getOrNull()
    }

    internal suspend fun applyImdbResponse(
        loaded: LoadResponse,
        rootNode: JsonNode,
        callbacks: MetadataEnrichmentCallbacks,
        existingUiSources: Map<Pair<Int, Int>, RatingSource> = emptyMap(),
        includeShowRating: Boolean = true,
    ): Map<Pair<Int, Int>, RatingSource> {
        val titleNode = rootNode.get("data")?.get("title") ?: return emptyMap()
        val ratedMap = LinkedHashMap<Pair<Int, Int>, RatingSource>()

        val showScore = if (includeShowRating) {
            titleNode.get("ratingsSummary")?.get("aggregateRating")?.asDouble()?.takeIf { it > 0.0 }
        } else {
            null
        }

        val parsedEpisodes = mutableMapOf<Pair<Int, Int>, Double>()
        val edges = titleNode.get("episodes")?.get("episodes")?.get("edges")
        if (edges != null && edges.isArray) {
            edges.forEach { edge ->
                val node = edge.get("node") ?: return@forEach
                val epNumNode = node.get("series")?.get("episodeNumber") ?: return@forEach
                val sNum = epNumNode.get("seasonNumber")?.asInt() ?: return@forEach
                val eNum = epNumNode.get("episodeNumber")?.asInt() ?: return@forEach
                val score = node.get("ratingsSummary")?.get("aggregateRating")?.asDouble()?.takeIf { it > 0.0 } ?: return@forEach
                if (eNum > 0) {
                    parsedEpisodes[sNum to eNum] = score
                }
            }
        }

        if (showScore != null || parsedEpisodes.isNotEmpty()) {
            withContext(Dispatchers.Main.immediate) {
                if (showScore != null) {
                    val currentScore = loaded.score?.toDouble(10) ?: 0.0
                    if (loaded.score == null || currentScore <= 0.0) {
                        loaded.score = Score.from10(showScore)
                    }
                }
                if (parsedEpisodes.isNotEmpty() && loaded is TvSeriesLoadResponse) {
                    loaded.episodes.forEach { ep ->
                        val sNum = ep.season ?: 1
                        val eNum = ep.episode ?: return@forEach
                        val score10p = parsedEpisodes[sNum to eNum] ?: return@forEach
                        if (EpisodeRatingCoordinator.applyScore(
                                loaded = loaded,
                                episode = ep,
                                season = sNum,
                                episodeNumber = eNum,
                                score10p = score10p,
                                source = RatingSource.IMDB,
                                existingUiSources = existingUiSources,
                            )
                        ) {
                            ratedMap[sNum to eNum] = RatingSource.IMDB
                        }
                    }
                }
            }
            if (showScore != null) {
                callbacks.onRatingsLoaded(showScore, null, null)
            }
        }

        return ratedMap
    }
}
