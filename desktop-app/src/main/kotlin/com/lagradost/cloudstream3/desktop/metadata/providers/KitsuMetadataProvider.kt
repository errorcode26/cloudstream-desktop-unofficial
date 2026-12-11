package com.lagradost.cloudstream3.desktop.metadata.providers

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.desktop.metadata.MetadataEnrichmentCallbacks
import com.lagradost.cloudstream3.desktop.metadata.MetadataEnrichmentContext
import com.lagradost.cloudstream3.desktop.metadata.MetadataMatch
import com.lagradost.cloudstream3.desktop.metadata.MetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.canPromoteSingleEntryAnimeToMovie
import com.lagradost.cloudstream3.desktop.utils.StringUtils
import com.lagradost.cloudstream3.utils.AppUtils.tryParseJson
import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder

object KitsuMetadataProvider : MetadataProvider {
    private const val TAG = "KitsuProvider"
    private const val KITSU_API_URL = "https://kitsu.io/api/edge"

    override val id: String = "kitsu"
    override val displayName: String = "Kitsu"
    override val priority: Int = 1
    override val supportedTypes: Set<TvType> = setOf(
        TvType.Anime,
        TvType.AnimeMovie,
        TvType.OVA,
    )

    private data class KitsuResponse(
        @JsonProperty("data") val data: List<KitsuMedia>?,
    )

    private data class KitsuMedia(
        @JsonProperty("id") val id: String,
        @JsonProperty("attributes") val attributes: KitsuAttributes?,
    )

    private data class KitsuAttributes(
        @JsonProperty("canonicalTitle") val canonicalTitle: String?,
        @JsonProperty("titles") val titles: Map<String, String>?,
        @JsonProperty("synopsis") val synopsis: String?,
        @JsonProperty("averageRating") val averageRating: String?,
        @JsonProperty("startDate") val startDate: String?,
        @JsonProperty("subtype") val subtype: String? = null,
        @JsonProperty("posterImage") val posterImage: KitsuImage?,
        @JsonProperty("coverImage") val coverImage: KitsuImage?,
    )

    private data class KitsuImage(
        @JsonProperty("original") val original: String?,
        @JsonProperty("large") val large: String?,
    )

    override suspend fun resolve(
        title: String,
        year: Int?,
        type: TvType,
        rawUrl: String?,
    ): MetadataMatch? {
        val (cleanName, titleYear) = com.lagradost.cloudstream3.desktop.utils.TitleUtils.cleanProviderTitle(title)
        val targetYear = year ?: titleYear

        return try {
            val encodedName = URLEncoder.encode(cleanName, "UTF-8")
            val requestUrl = "${KITSU_API_URL}/anime?filter[text]=$encodedName&page[limit]=5"

            val response = withContext(Dispatchers.IO) {
                app.get(
                    url = requestUrl,
                    headers = mapOf("Accept" to "application/vnd.api+json"),
                    timeout = 6000L,
                ).text
            }

            val parsed = tryParseJson<KitsuResponse>(response)
            val mediaList = parsed?.data ?: return null

            var bestMatch: KitsuMedia? = null
            var bestScore = 0.0

            for (media in mediaList) {
                val attrs = media.attributes ?: continue

                val candidateTitles = mutableListOf<String>()
                attrs.canonicalTitle?.let { candidateTitles.add(it) }
                attrs.titles?.values?.forEach { candidateTitles.add(it) }

                for (candTitle in candidateTitles) {
                    val cleanCand = candTitle.lowercase().removePrefix("the ").trim()
                    val cleanQuery = cleanName.lowercase().removePrefix("the ").trim()

                    val strippedCand = cleanCand.replace(Regex("[^a-zA-Z0-9]"), "")
                    val strippedQuery = cleanQuery.replace(Regex("[^a-zA-Z0-9]"), "")

                    val isStrictMatch = strippedCand.equals(strippedQuery, ignoreCase = true)
                    var score = StringUtils.similarity(strippedQuery, strippedCand)
                    if (isStrictMatch) score = 1.0

                    // Year validation if present
                    if (targetYear != null && attrs.startDate != null) {
                        val releaseYear = attrs.startDate.substringBefore("-").toIntOrNull()
                        if (releaseYear != null && Math.abs(releaseYear - targetYear) > 1) {
                            continue
                        }
                    }

                    if (score > bestScore && score >= 0.75) {
                        bestScore = score
                        bestMatch = media
                        if (isStrictMatch) break
                    }
                }
                if (bestScore >= 0.95) break
            }

            val match = bestMatch ?: return null
            val matchAttrs = match.attributes ?: return null

            AppLogger.i(TAG, "✓ Kitsu Match: '${matchAttrs.canonicalTitle}' (ID: ${match.id}) score=$bestScore")

            val ratingValue = matchAttrs.averageRating?.toDoubleOrNull()?.let { it / 10.0 } // 82.5 -> 8.25

            MetadataMatch(
                providerId = id,
                matchedTitle = matchAttrs.canonicalTitle ?: cleanName,
                matchedYear = matchAttrs.startDate?.substringBefore("-")?.toIntOrNull() ?: targetYear,
                posterUrl = matchAttrs.posterImage?.original ?: matchAttrs.posterImage?.large,
                backdropUrl = matchAttrs.coverImage?.original ?: matchAttrs.coverImage?.large,
                description = matchAttrs.synopsis,
                rating = ratingValue,
                rawData = match,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "Kitsu resolve failed for '$cleanName'", e)
            null
        }
    }

    private data class KitsuEpisodesResponse(
        @JsonProperty("data") val data: List<KitsuEpisodeData>?,
    )

    private data class KitsuEpisodeData(
        @JsonProperty("id") val id: String,
        @JsonProperty("attributes") val attributes: KitsuEpisodeAttributes?,
    )

    private data class KitsuEpisodeAttributes(
        @JsonProperty("canonicalTitle") val canonicalTitle: String?,
        @JsonProperty("titles") val titles: Map<String, String>?,
        @JsonProperty("synopsis") val synopsis: String?,
        @JsonProperty("description") val description: String?,
        @JsonProperty("number") val number: Int?,
        @JsonProperty("relativeNumber") val relativeNumber: Int?,
        @JsonProperty("airdate") val airdate: String?,
        @JsonProperty("length") val length: Int?,
        @JsonProperty("thumbnail") val thumbnail: KitsuImage?,
    )

    override suspend fun enrich(
        loaded: LoadResponse,
        match: MetadataMatch?,
        context: MetadataEnrichmentContext,
        callbacks: MetadataEnrichmentCallbacks,
    ): Boolean {
        val resolvedMatch = if (match?.providerId == id) match else resolve(loaded.name, loaded.year, loaded.type, context.rawUrl)
        if (resolvedMatch == null) return false

        val rawKitsu = resolvedMatch.rawData as? KitsuMedia
        val kitsuId = rawKitsu?.id
        val isKitsuPrimary = com.lagradost.cloudstream3.desktop.metadata.MetadataConfig.animePrimaryProvider.value == id

        withContext(Dispatchers.Main.immediate) {
            if (rawKitsu?.attributes?.subtype?.equals("movie", ignoreCase = true) == true &&
                loaded.canPromoteSingleEntryAnimeToMovie(context.rawUrl)
            ) {
                loaded.type = TvType.AnimeMovie
            }
            val kitsuTitles = rawKitsu?.attributes?.titles
            val kitsuCanonical = rawKitsu?.attributes?.canonicalTitle
            val preferredTitle = when (com.lagradost.cloudstream3.desktop.metadata.MetadataConfig.animeTitleLanguage.value) {
                "english" -> kitsuTitles?.get("en") ?: kitsuTitles?.get("en_us") ?: loaded.name.takeIf { it.isNotBlank() } ?: kitsuCanonical ?: kitsuTitles?.get("en_jp")
                "native" -> kitsuTitles?.get("ja_jp") ?: kitsuCanonical ?: kitsuTitles?.get("en_jp")
                else -> kitsuTitles?.get("en_jp") ?: kitsuCanonical ?: kitsuTitles?.get("en")
            }
            if (!preferredTitle.isNullOrBlank() && (isKitsuPrimary || loaded.name.isBlank())) {
                loaded.name = preferredTitle
            }

            if (resolvedMatch.backdropUrl != null && (loaded.backgroundPosterUrl.isNullOrBlank() || isKitsuPrimary || context.overwrite)) {
                loaded.backgroundPosterUrl = resolvedMatch.backdropUrl
            }
            if (resolvedMatch.posterUrl != null && (loaded.posterUrl.isNullOrBlank() || isKitsuPrimary || context.overwrite)) {
                loaded.posterUrl = resolvedMatch.posterUrl
            }
            if (loaded.plot.isNullOrBlank() && !resolvedMatch.description.isNullOrBlank()) {
                loaded.plot = com.lagradost.cloudstream3.desktop.utils.TitleUtils.cleanPlot(resolvedMatch.description)
            }
            val kitsuRating = resolvedMatch.rating?.takeIf { it > 0.0 }
            if (kitsuRating != null && (loaded.score == null || loaded.score!!.toDouble(10) <= 0.0)) {
                loaded.score = Score.from10(kitsuRating)
            }
            if (kitsuId != null && loaded.syncData["kitsu"].isNullOrBlank()) {
                loaded.syncData["kitsu"] = kitsuId
            }

            AppLogger.i(TAG, "✓ Kitsu enrichment applied. Banner: ${resolvedMatch.backdropUrl}")
        }

        // Backfill missing episode stills/descriptions/airdates from Kitsu if needed
        if (!kitsuId.isNullOrBlank()) {
            enrichEpisodesFromKitsu(loaded, kitsuId, callbacks)
        }

        return true
    }

    private suspend fun enrichEpisodesFromKitsu(
        loaded: LoadResponse,
        kitsuId: String,
        callbacks: MetadataEnrichmentCallbacks,
    ) {
        val allEpisodes = when (loaded) {
            is com.lagradost.cloudstream3.TvSeriesLoadResponse -> loaded.episodes
            is com.lagradost.cloudstream3.AnimeLoadResponse -> loaded.episodes.values.flatten()
            else -> emptyList()
        }.filter { !it.data.startsWith("unreleased_") }
        if (allEpisodes.isEmpty()) return

        val needsAnyFill = allEpisodes.any { ep ->
            ep.posterUrl.isNullOrBlank() ||
                ep.posterUrl == loaded.posterUrl ||
                ep.description.isNullOrBlank() ||
                ep.name.isNullOrBlank()
        }
        if (!needsAnyFill) return

        try {
            val kitsuEpisodes = mutableListOf<KitsuEpisodeData>()
            val maxPages = 3
            for (page in 0 until maxPages) {
                val offset = page * 20
                val epUrl = "$KITSU_API_URL/anime/$kitsuId/episodes?page[limit]=20&page[offset]=$offset"
                val text = withContext(Dispatchers.IO) {
                    app.get(
                        url = epUrl,
                        headers = mapOf("Accept" to "application/vnd.api+json"),
                        timeout = 6000L,
                    ).text
                }
                val parsed = tryParseJson<KitsuEpisodesResponse>(text) ?: break
                val batch = parsed.data.orEmpty()
                if (batch.isEmpty()) break
                kitsuEpisodes.addAll(batch)
                if (batch.size < 20) break
            }

            if (kitsuEpisodes.isEmpty()) return

            val byNum = HashMap<Int, KitsuEpisodeAttributes>()
            kitsuEpisodes.forEach { item ->
                val attrs = item.attributes ?: return@forEach
                val num = attrs.relativeNumber ?: attrs.number ?: return@forEach
                byNum.putIfAbsent(num, attrs)
            }

            var modified = false
            withContext(Dispatchers.Main.immediate) {
                allEpisodes.forEach { ep ->
                    val epNum = ep.episode ?: return@forEach
                    val attrs = byNum[epNum] ?: return@forEach
                    val title = attrs.canonicalTitle ?: attrs.titles?.get("en") ?: attrs.titles?.get("en_us")
                    if (!title.isNullOrBlank()) {
                        val curName = ep.name?.trim().orEmpty()
                        if (curName.isBlank() || curName.matches(Regex("""^(?i)(Episode|Ep\.?)\s*\d+$"""))) {
                            ep.name = title
                            modified = true
                        }
                    }
                    val thumb = attrs.thumbnail?.original ?: attrs.thumbnail?.large
                    if (!thumb.isNullOrBlank() && (ep.posterUrl.isNullOrBlank() || ep.posterUrl == loaded.posterUrl)) {
                        ep.posterUrl = thumb
                        modified = true
                    }
                    val syn = (attrs.synopsis ?: attrs.description)?.takeIf { it.isNotBlank() }
                    if (ep.description.isNullOrBlank() && syn != null) {
                        ep.description = syn
                        modified = true
                    }
                    if (!attrs.airdate.isNullOrBlank() && ep.description?.contains("||DATE:") != true) {
                        val clean = (ep.description ?: "").replace(Regex("""\|\|DATE:.*?\|\|"""), "")
                        ep.description = "||DATE:${attrs.airdate.take(10)}||$clean"
                        modified = true
                    }
                    if (ep.runTime == null && attrs.length != null && attrs.length > 0) {
                        ep.runTime = attrs.length
                        modified = true
                    }
                }
            }
            if (modified) {
                callbacks.onEpisodeThumbnailsEnriched()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.d(TAG, "Kitsu episodes fetch skipped for anime/$kitsuId: ${e.message}")
        }
    }
}
