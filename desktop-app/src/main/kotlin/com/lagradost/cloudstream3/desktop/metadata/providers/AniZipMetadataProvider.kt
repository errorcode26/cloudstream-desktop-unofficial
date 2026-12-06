package com.lagradost.cloudstream3.desktop.metadata.providers

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.desktop.metadata.EpisodeRatingCoordinator
import com.lagradost.cloudstream3.desktop.metadata.MetadataConfig
import com.lagradost.cloudstream3.desktop.metadata.MetadataEnrichmentCallbacks
import com.lagradost.cloudstream3.desktop.metadata.MetadataEnrichmentContext
import com.lagradost.cloudstream3.desktop.metadata.MetadataMatch
import com.lagradost.cloudstream3.desktop.metadata.MetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.RatingSource
import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AniZipMetadataProvider : MetadataProvider {
    private const val TAG = "AniZipProvider"
    private const val DEFAULT_BASE_URL = "https://api.ani.zip"
    private val mapper = ObjectMapper()

    internal var baseUrlOverrideForTesting: String? = null

    override val id: String = "anizip"
    override val displayName: String = "AniZip (AniDB)"
    override val priority: Int = 2
    override val supportedTypes: Set<TvType> = setOf(
        TvType.Anime,
        TvType.AnimeMovie,
        TvType.OVA,
    )

    override suspend fun resolve(
        title: String,
        year: Int?,
        type: TvType,
        rawUrl: String?,
    ): MetadataMatch? = null

    override suspend fun enrich(
        loaded: LoadResponse,
        match: MetadataMatch?,
        context: MetadataEnrichmentContext,
        callbacks: MetadataEnrichmentCallbacks,
    ): Boolean {
        val anilistId = context.directAnilistId ?: match?.anilistId ?: loaded.syncData["anilist"]?.toIntOrNull()
        val malId = context.directMalId ?: match?.malId ?: loaded.syncData["mal"]?.toIntOrNull()
        val kitsuId = loaded.syncData["kitsu"]?.toIntOrNull()

        val base = (baseUrlOverrideForTesting ?: DEFAULT_BASE_URL).trimEnd('/')
        val requestUrl = when {
            anilistId != null && anilistId > 0 -> "$base/mappings?anilist_id=$anilistId"
            malId != null && malId > 0 -> "$base/mappings?mal_id=$malId"
            kitsuId != null && kitsuId > 0 -> "$base/mappings?kitsu_id=$kitsuId"
            else -> return false
        }

        return try {
            val responseText = withContext(Dispatchers.IO) {
                app.get(
                    url = requestUrl,
                    headers = mapOf("Accept" to "application/json"),
                    timeout = 8000L,
                ).text
            }
            if (responseText.isBlank()) return false
            val rootNode = mapper.readTree(responseText) ?: return false
            applyAniZipJson(
                loaded = loaded,
                rootNode = rootNode,
                callbacks = callbacks,
                overwrite = context.overwrite,
            )
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "AniZip enrichment failed ($requestUrl): ${e.message}")
            false
        }
    }

    internal fun extractClearLogoUrl(imagesNode: JsonNode?): String? {
        if (imagesNode == null || !imagesNode.isArray) return null
        val candidates = imagesNode.mapNotNull { img ->
            val kind = (img.get("coverType")?.asText() ?: img.get("type")?.asText())?.trim().orEmpty()
            if (!kind.equals("clearlogo", ignoreCase = true)) return@mapNotNull null
            val rawUrl = img.get("url")?.asText()?.trim()?.takeIf {
                it.isNotBlank() && it != "null" && (it.startsWith("http://") || it.startsWith("https://") || it.startsWith("//"))
            } ?: return@mapNotNull null
            val lang = img.get("language")?.asText()?.trim()?.lowercase()
            val url = com.lagradost.cloudstream3.desktop.utils.ImageUtils.enhanceLogoUrl(rawUrl) ?: return@mapNotNull null
            val priority = when (lang) {
                "en", "en-us" -> 0
                null, "" -> 1
                "ja", "jp" -> 2
                else -> 3
            }
            priority to url
        }
        return candidates.minByOrNull { it.first }?.second
    }

    internal data class ParsedAniZipEpisode(
        val key: String,
        val episodeNumber: Int?,
        val absoluteEpisodeNumber: Int?,
        val titleEn: String?,
        val titleJa: String?,
        val titleRomaji: String?,
        val overview: String?,
        val airDate: String?,
        val runtime: Int?,
        val imageUrl: String?,
        val rating: Double?,
    )

    internal suspend fun applyAniZipJson(
        loaded: LoadResponse,
        rootNode: JsonNode,
        callbacks: MetadataEnrichmentCallbacks,
        overwrite: Boolean = false,
        existingUiSources: Map<Pair<Int, Int>, RatingSource> = emptyMap(),
    ) {
        val mappingsNode = rootNode.get("mappings")
        val resolvedTmdb = mappingsNode?.get("themoviedb_id")?.asInt()?.takeIf { it > 0 }
        val resolvedImdb = mappingsNode?.get("imdb_id")?.asText()?.takeIf { it.startsWith("tt") && it != "tt0000000" }
        val resolvedAnilist = mappingsNode?.get("anilist_id")?.asInt()?.takeIf { it > 0 }
        val resolvedMal = mappingsNode?.get("mal_id")?.asInt()?.takeIf { it > 0 }

        if (resolvedTmdb != null || resolvedImdb != null || resolvedAnilist != null || resolvedMal != null) {
            withContext(Dispatchers.Main.immediate) {
                if (resolvedTmdb != null && loaded.syncData["tmdb"].isNullOrBlank()) {
                    loaded.syncData["tmdb"] = resolvedTmdb.toString()
                }
                if (resolvedImdb != null && loaded.syncData["imdb"].isNullOrBlank()) {
                    loaded.syncData["imdb"] = resolvedImdb
                }
                if (resolvedAnilist != null && loaded.syncData["anilist"].isNullOrBlank()) {
                    loaded.syncData["anilist"] = resolvedAnilist.toString()
                }
                if (resolvedMal != null && loaded.syncData["mal"].isNullOrBlank()) {
                    loaded.syncData["mal"] = resolvedMal.toString()
                }
            }
            if (resolvedAnilist != null || resolvedMal != null) {
                callbacks.onIdentityResolved(null, null, resolvedAnilist, resolvedMal)
            }
        }

        val resolvedLogoUrl = extractClearLogoUrl(rootNode.get("images"))
        if (!resolvedLogoUrl.isNullOrBlank()) {
            var appliedLogo = false
            withContext(Dispatchers.Main.immediate) {
                when (loaded) {
                    is com.lagradost.cloudstream3.MovieLoadResponse -> if (overwrite || loaded.logoUrl.isNullOrBlank()) {
                        loaded.logoUrl = resolvedLogoUrl
                        appliedLogo = true
                    }
                    is TvSeriesLoadResponse -> if (overwrite || loaded.logoUrl.isNullOrBlank()) {
                        loaded.logoUrl = resolvedLogoUrl
                        appliedLogo = true
                    }
                    is AnimeLoadResponse -> if (overwrite || loaded.logoUrl.isNullOrBlank()) {
                        loaded.logoUrl = resolvedLogoUrl
                        appliedLogo = true
                    }
                    else -> {}
                }
            }
            if (appliedLogo) {
                callbacks.onLogoLoaded(resolvedLogoUrl)
            }
        }

        val episodesNode = rootNode.get("episodes") ?: return
        if (!episodesNode.isObject) return

        val byKey = LinkedHashMap<String, ParsedAniZipEpisode>()
        val byEpisodeNum = LinkedHashMap<Int, ParsedAniZipEpisode>()
        val byAbsoluteNum = LinkedHashMap<Int, ParsedAniZipEpisode>()

        val fields = episodesNode.fields()
        while (fields.hasNext()) {
            val (key, epNode) = fields.next()
            if (!epNode.isObject) continue
            val epNum = epNode.get("episodeNumber")?.asInt()?.takeIf { it > 0 }
                ?: epNode.get("episode")?.asText()?.toIntOrNull()?.takeIf { it > 0 }
                ?: key.toIntOrNull()?.takeIf { it > 0 }
            val absNum = epNode.get("absoluteEpisodeNumber")?.asInt()?.takeIf { it > 0 }
            val titleNode = epNode.get("title")
            val parsed = ParsedAniZipEpisode(
                key = key,
                episodeNumber = epNum,
                absoluteEpisodeNumber = absNum,
                titleEn = titleNode?.get("en")?.asText()?.takeIf { it.isNotBlank() && it != "null" },
                titleJa = titleNode?.get("ja")?.asText()?.takeIf { it.isNotBlank() && it != "null" },
                titleRomaji = titleNode?.get("x-jat")?.asText()?.takeIf { it.isNotBlank() && it != "null" },
                overview = (epNode.get("overview")?.asText() ?: epNode.get("summary")?.asText())
                    ?.takeIf { it.isNotBlank() && it != "null" },
                airDate = (epNode.get("airDate")?.asText() ?: epNode.get("airdate")?.asText() ?: epNode.get("airDateUtc")?.asText())
                    ?.takeIf { it.isNotBlank() && it != "null" }
                    ?.take(10),
                runtime = (epNode.get("runtime")?.asInt()?.takeIf { it > 0 }
                    ?: epNode.get("length")?.asInt()?.takeIf { it > 0 }),
                imageUrl = epNode.get("image")?.asText()?.takeIf { it.isNotBlank() && it != "null" },
                rating = epNode.get("rating")?.asText()?.toDoubleOrNull()?.takeIf { it > 0.0 }
                    ?: epNode.get("rating")?.asDouble()?.takeIf { it > 0.0 },
            )
            byKey[key] = parsed
            if (epNum != null) byEpisodeNum.putIfAbsent(epNum, parsed)
            if (absNum != null) byAbsoluteNum.putIfAbsent(absNum, parsed)
        }

        if (byKey.isEmpty()) return

        val allEpisodes = when (loaded) {
            is TvSeriesLoadResponse -> loaded.episodes
            is AnimeLoadResponse -> loaded.episodes.values.flatten()
            else -> emptyList()
        }.filter { !it.data.startsWith("unreleased_") }

        if (allEpisodes.isEmpty()) return

        val preferredLang = MetadataConfig.animeTitleLanguage.value
        val ratedMap = LinkedHashMap<Pair<Int, Int>, RatingSource>()
        var anyModified = false

        withContext(Dispatchers.Main.immediate) {
            allEpisodes.forEach { ep ->
                val epNum = ep.episode ?: return@forEach
                val epSeason = ep.season ?: 1
                // Prefer exact entry key ("1" -> 1st episode of this cour) before absolute number fallback.
                val matchEp = byKey[epNum.toString()]
                    ?: byEpisodeNum[epNum]
                    ?: byAbsoluteNum[epNum]
                    ?: return@forEach

                val chosenTitle = when (preferredLang) {
                    "native" -> matchEp.titleJa ?: matchEp.titleRomaji ?: matchEp.titleEn
                    "romaji" -> matchEp.titleRomaji ?: matchEp.titleEn ?: matchEp.titleJa
                    else -> matchEp.titleEn ?: matchEp.titleRomaji ?: matchEp.titleJa
                }
                if (!chosenTitle.isNullOrBlank()) {
                    val curName = ep.name?.trim().orEmpty()
                    val isGeneric = curName.isBlank() || curName.matches(Regex("""^(?i)(Episode|Ep\.?)\s*\d+$"""))
                    if (isGeneric || overwrite) {
                        ep.name = chosenTitle
                        anyModified = true
                    }
                }

                val isMissingStill = ep.posterUrl.isNullOrBlank() ||
                    ep.posterUrl?.contains("imgbb") == true ||
                    ep.posterUrl == loaded.posterUrl
                if ((isMissingStill || overwrite) && matchEp.imageUrl != null) {
                    ep.posterUrl = matchEp.imageUrl
                    anyModified = true
                }

                if ((ep.description.isNullOrBlank() || overwrite) && matchEp.overview != null) {
                    val cleanOverview = matchEp.overview.trim()
                    val existingDate = ep.description?.let { Regex("""\|\|DATE:(.*?)\|\|""").find(it)?.value }.orEmpty()
                    ep.description = "$existingDate$cleanOverview"
                    anyModified = true
                }

                if (matchEp.airDate != null && ep.description?.contains("||DATE:") != true) {
                    val cleanDesc = (ep.description ?: "").replace(Regex("""\|\|DATE:.*?\|\|"""), "")
                    ep.description = "||DATE:${matchEp.airDate}||$cleanDesc"
                    anyModified = true
                }

                if (ep.runTime == null && matchEp.runtime != null) {
                    ep.runTime = matchEp.runtime
                    anyModified = true
                }

                if (matchEp.rating != null && EpisodeRatingCoordinator.applyScore(
                        loaded = loaded,
                        episode = ep,
                        season = epSeason,
                        episodeNumber = epNum,
                        score10p = matchEp.rating,
                        source = RatingSource.ANIDB,
                        existingUiSources = existingUiSources,
                    )
                ) {
                    ratedMap[epSeason to epNum] = RatingSource.ANIDB
                    anyModified = true
                }
            }
        }

        if (ratedMap.isNotEmpty()) {
            callbacks.onEpisodeRatingSourcesLoaded(ratedMap)
        }
        if (anyModified) {
            callbacks.onEpisodeThumbnailsEnriched()
        }
        AppLogger.i(TAG, "✓ AniZip enriched ${allEpisodes.size} anime episodes (${ratedMap.size} AniDB ratings)")
    }
}
