package com.lagradost.cloudstream3.desktop.ui.screens.details

import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.desktop.metadata.CanonicalMediaSeed
import com.lagradost.cloudstream3.desktop.metadata.MetadataEnrichmentCallbacks
import com.lagradost.cloudstream3.desktop.metadata.MetadataPipeline
import com.lagradost.cloudstream3.desktop.metadata.RatingSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

sealed interface EnrichmentUpdate {
    data class RawData(val response: LoadResponse) : EnrichmentUpdate
    data class ExtractedColor(val color: Long) : EnrichmentUpdate
    data class LogoLoaded(val url: String) : EnrichmentUpdate
    data class BackdropLoaded(val url: String) : EnrichmentUpdate
    data class ScreenshotsLoaded(val urls: List<String>) : EnrichmentUpdate
    data class ActorsLoaded(val actors: List<com.lagradost.cloudstream3.ActorData>) : EnrichmentUpdate
    data class TrailersLoaded(val trailers: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.TrailerData>) : EnrichmentUpdate
    data class ReviewsLoaded(val reviews: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.ReviewData>) : EnrichmentUpdate
    data class MetadataLoaded(
        val tagline: String?,
        val status: String?,
        val studios: List<String>,
        val collName: String?,
        val collBg: String?,
        val seasons: Int?,
        val episodes: Int?,
        val seasonsMetadata: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.SeasonMetadata>?,
        val lang: String?,
        val relDate: String?,
        val country: String?,
        val collItems: List<SearchResponse>,
        val budget: Long?,
        val revenue: Long?,
        val networks: List<String>?,
        val year: Int?,
        val duration: Int?,
        val tags: List<String>?,
        val actors: List<com.lagradost.cloudstream3.ActorData>?,
        val productionCompanies: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.ProductionCompany>? = null,
        val networkCompanies: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.ProductionCompany>? = null,
    ) : EnrichmentUpdate
    data class RatingsLoaded(
        val imdb: Double? = null,
        val tmdb: Double? = null,
        val anilist: Double? = null,
    ) : EnrichmentUpdate
    data class IdentityResolved(
        val tmdbId: Int? = null,
        val imdbId: String? = null,
        val anilistId: Int? = null,
        val malId: Int? = null,
    ) : EnrichmentUpdate
    data object EpisodeThumbnailsEnriched : EnrichmentUpdate
    data class EpisodeRatingSourcesLoaded(val sources: Map<Pair<Int, Int>, RatingSource>) : EnrichmentUpdate
    data object FullyEnriched : EnrichmentUpdate
    data class Error(val message: String) : EnrichmentUpdate
}

object GetEnrichedDetailsUseCase {
    operator fun invoke(
        provider: MainAPI,
        url: String,
        preloadedName: String? = null,
        preloadedPoster: String? = null,
        preloadedBg: String? = null,
        canonicalSeed: CanonicalMediaSeed? = null,
    ): Flow<EnrichmentUpdate> = callbackFlow {
        val rawData = try {
            DetailsRepository.fetchRaw(provider, url, fallbackName = preloadedName)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            val errorMsg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to fetch details from ${provider.name}"
            trySend(EnrichmentUpdate.Error(errorMsg))
            close()
            return@callbackFlow
        }

        if (rawData == null) {
            trySend(EnrichmentUpdate.Error("Failed to fetch details from ${provider.name}"))
            close()
            return@callbackFlow
        }

        trySend(EnrichmentUpdate.RawData(rawData))

        val enrichJob = launch {
            var logoEmitted = false
            var backdropEmitted = false
            MetadataPipeline.enrich(
                loaded = rawData,
                url = url,
                fetchCast = true,
                canonicalSeed = canonicalSeed,
                callbacks = MetadataEnrichmentCallbacks(
                    onLogoLoaded = { logo ->
                        logoEmitted = true
                        trySend(EnrichmentUpdate.LogoLoaded(logo))
                    },
                    onBackdropLoaded = { backdrop ->
                        backdropEmitted = true
                        trySend(EnrichmentUpdate.BackdropLoaded(backdrop))
                    },
                    onScreenshotsLoaded = { screenshots ->
                        trySend(EnrichmentUpdate.ScreenshotsLoaded(screenshots))
                    },
                    onActorsLoaded = { actors ->
                        trySend(EnrichmentUpdate.ActorsLoaded(actors))
                    },
                    onTrailersLoaded = { trailers ->
                        trySend(EnrichmentUpdate.TrailersLoaded(trailers))
                    },
                    onReviewsLoaded = { reviews ->
                        trySend(EnrichmentUpdate.ReviewsLoaded(reviews))
                    },
                    onEpisodeThumbnailsEnriched = {
                        trySend(EnrichmentUpdate.EpisodeThumbnailsEnriched)
                    },
                    onEpisodeRatingSourcesLoaded = { sources ->
                        if (sources.isNotEmpty()) {
                            trySend(EnrichmentUpdate.EpisodeRatingSourcesLoaded(sources))
                        }
                    },
                    onRatingsLoaded = { imdb, tmdb, anilist ->
                        trySend(EnrichmentUpdate.RatingsLoaded(imdb = imdb, tmdb = tmdb, anilist = anilist))
                    },
                    onIdentityResolved = { tmdbId, imdbId, anilistId, malId ->
                        trySend(EnrichmentUpdate.IdentityResolved(tmdbId = tmdbId, imdbId = imdbId, anilistId = anilistId, malId = malId))
                    },
                    onMetadataLoaded = { tagline, status, studios, collName, collBg, seasonsCount, episodesCount, seasonsMetadata, origLang, releaseDate, country, collItems, budget, revenue, networks, year, duration, tags, actors, productionCompanies, networkCompanies ->
                        trySend(
                            EnrichmentUpdate.MetadataLoaded(
                                tagline, status, studios, collName, collBg, seasonsCount, episodesCount, seasonsMetadata, origLang, releaseDate, country, collItems, budget, revenue, networks, year, duration, tags, actors, productionCompanies, networkCompanies,
                            ),
                        )
                    },
                    onEnrichmentComplete = {
                        if (!backdropEmitted) {
                            rawData.backgroundPosterUrl?.let {
                                trySend(EnrichmentUpdate.BackdropLoaded(it))
                            }
                        }
                        if (!logoEmitted) {
                            rawData.logoUrl?.let {
                                trySend(EnrichmentUpdate.LogoLoaded(it))
                            }
                        }
                        trySend(EnrichmentUpdate.FullyEnriched)
                        close()
                    },
                ),
            )
        }
        awaitClose {
            enrichJob.cancel()
        }
    }.flowOn(Dispatchers.IO)
}
