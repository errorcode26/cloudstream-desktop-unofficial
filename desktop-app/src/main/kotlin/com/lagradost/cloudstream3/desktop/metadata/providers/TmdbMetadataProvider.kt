package com.lagradost.cloudstream3.desktop.metadata.providers

import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.desktop.metadata.MetadataEnrichmentCallbacks
import com.lagradost.cloudstream3.desktop.metadata.MetadataEnrichmentContext
import com.lagradost.cloudstream3.desktop.metadata.MetadataMatch
import com.lagradost.cloudstream3.desktop.metadata.MetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.isAnimeMedia
import com.lagradost.cloudstream3.desktop.ui.screens.details.TmdbEnrichmentService
import com.lagradost.cloudstream3.desktop.ui.screens.details.TmdbMatchResolver
import com.lagradost.cloudstream3.desktop.ui.screens.details.TmdbRateLimiter
import com.lagradost.cloudstream3.desktop.utils.TitleUtils
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object TmdbMetadataProvider : MetadataProvider {
    private const val TAG = "TmdbProvider"

    private val dummyApi = object : com.lagradost.cloudstream3.MainAPI() {
        override var name = "TMDB"
        override var mainUrl = "https://www.themoviedb.org"
    }

    override val id: String = "tmdb"
    override val displayName: String = "The Movie Database (TMDB)"
    override val priority: Int = 2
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
        if (type == TvType.Anime || type == TvType.AnimeMovie || type == TvType.OVA) return null
        val apiKey = TmdbEnrichmentService.TMDB_API_KEY
        if (apiKey.isBlank()) return null

        val (cleanName, titleParsedYear) = TitleUtils.cleanProviderTitle(title)
        val targetYear = year ?: titleParsedYear
        val urlClean = rawUrl.orEmpty().removePrefix("dummy_")
        val directImdbId = Regex("""\b(tt\d{6,10})\b""").find(urlClean)?.groupValues?.get(1)?.takeIf { it != "tt0000000" }
        val directTmdbId = Regex("""themoviedb\.org/(?:movie|tv)/(\d+)""").find(urlClean)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
        val isTv = type == TvType.TvSeries || type == TvType.AsianDrama || type == TvType.Cartoon

        val stubLoaded = if (type == TvType.Movie) {
            @Suppress("DEPRECATION", "DEPRECATION_ERROR")
            dummyApi.newMovieLoadResponse(title, urlClean, type, urlClean)
        } else {
            @Suppress("DEPRECATION", "DEPRECATION_ERROR")
            dummyApi.newTvSeriesLoadResponse(title, urlClean, type, emptyList())
        }

        val resolved = TmdbMatchResolver.resolve(
            loaded = stubLoaded,
            cleanName = cleanName,
            isAnime = false,
            isTv = isTv,
            tempYear = targetYear,
            directTmdbId = directTmdbId,
            directImdbId = directImdbId,
            apiKey = apiKey,
        ) ?: return null

        val resolvedImdbId = directImdbId ?: withContext(Dispatchers.IO) {
            runCatching {
                TmdbRateLimiter.acquire()
                val typeStr = if (resolved.isMovie) "movie" else "tv"
                val extUrl = "https://api.themoviedb.org/3/$typeStr/${resolved.id}/external_ids?api_key=$apiKey"
                app.get(extUrl, timeout = 5000L).parsedSafe<JsonNode>()
                    ?.get("imdb_id")?.asText()?.takeIf { it.startsWith("tt") && it != "tt0000000" }
            }.getOrNull()
        }

        return MetadataMatch(
            providerId = id,
            matchedTitle = cleanName,
            matchedYear = targetYear,
            imdbId = resolvedImdbId,
            tmdbId = resolved.id,
        )
    }

    override suspend fun enrich(
        loaded: LoadResponse,
        match: MetadataMatch?,
        context: MetadataEnrichmentContext,
        callbacks: MetadataEnrichmentCallbacks,
    ): Boolean {
        if (loaded.isAnimeMedia()) return false

        val directTmdbId = context.directTmdbId ?: match?.tmdbId
        val directImdbId = context.directImdbId ?: match?.imdbId

        return try {
            AppLogger.i(TAG, "Enriching via TMDB | directTmdbId=$directTmdbId | directImdbId=$directImdbId")
            TmdbEnrichmentService.enrich(
                loaded = loaded,
                url = context.rawUrl,
                fetchCast = context.fetchCast,
                onLogoLoaded = callbacks.onLogoLoaded,
                onBackdropLoaded = callbacks.onBackdropLoaded,
                onScreenshotsLoaded = callbacks.onScreenshotsLoaded,
                onActorsLoaded = callbacks.onActorsLoaded,
                onTrailersLoaded = callbacks.onTrailersLoaded,
                onReviewsLoaded = callbacks.onReviewsLoaded,
                onRatingsLoaded = callbacks.onRatingsLoaded,
                onIdentityResolved = callbacks.onIdentityResolved,
                onMetadataLoaded = callbacks.onMetadataLoaded,
                onEnrichmentComplete = {},
                directTmdbId = directTmdbId,
                directImdbId = directImdbId,
                overwrite = context.overwrite,
                onEpisodeThumbnailsEnriched = callbacks.onEpisodeThumbnailsEnriched,
                onEpisodeRatingSourcesLoaded = callbacks.onEpisodeRatingSourcesLoaded,
            )
            AppLogger.i(TAG, "✓ TMDB enrichment completed successfully")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.e(TAG, "✗ TMDB enrichment failed — ${e::class.simpleName}: ${e.message}")
            false
        }
    }
}
