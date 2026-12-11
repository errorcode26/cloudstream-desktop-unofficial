package com.lagradost.cloudstream3.desktop.metadata

import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TorrentLoadResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.isMovieType
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.ReviewData
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.SeasonMetadata
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.TrailerData
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference

/**
 * Represents a resolved universal media match from a metadata resolver.
 */
data class MetadataMatch(
    val providerId: String,
    val matchedTitle: String,
    val matchedYear: Int? = null,
    val imdbId: String? = null,
    val tmdbId: Int? = null,
    val anilistId: Int? = null,
    val malId: Int? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val logoUrl: String? = null,
    val description: String? = null,
    val genres: List<String>? = null,
    val rating: Double? = null,
    val rawData: Any? = null,
)

enum class MediaSeedOrigin {
    EXPLORE,
    PROVIDER,
    DIRECT_SYNC_DATA,
}

/**
 * Canonical external identity hint passed from verified catalog entries (e.g. Explore)
 * or direct provider syncData. Never blindly auto-committed without verification.
 */
data class CanonicalMediaSeed(
    val origin: MediaSeedOrigin = MediaSeedOrigin.EXPLORE,
    val canonicalId: String? = null,
    val anilistId: Int? = null,
    val malId: Int? = null,
    val tmdbId: Int? = null,
    val imdbId: String? = null,
    val expectedTitle: String? = null,
    val expectedYear: Int? = null,
    val mediaType: String? = null,
) {
    companion object {
        fun fromCanonicalId(
            rawId: String?,
            anilistId: Int? = null,
            malId: Int? = null,
            tmdbId: Int? = null,
            imdbId: String? = null,
            expectedTitle: String? = null,
            expectedYear: Int? = null,
            mediaType: String? = null,
            origin: MediaSeedOrigin = MediaSeedOrigin.EXPLORE,
        ): CanonicalMediaSeed? {
            val trimmed = rawId?.trim().orEmpty()
            val cleanPrefixId = trimmed.substringBefore(":").trim()
            val parsedImdb = imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) }
                ?: cleanPrefixId.takeIf { it.startsWith("tt", ignoreCase = true) }
            val parsedTmdb = tmdbId?.takeIf { it > 0 }
                ?: trimmed.takeIf { it.startsWith("tmdb:", ignoreCase = true) }
                    ?.substringAfter(":")?.toIntOrNull()?.takeIf { it > 0 }
            val parsedAnilist = anilistId?.takeIf { it > 0 }
                ?: trimmed.takeIf { it.startsWith("anilist:", ignoreCase = true) }
                    ?.substringAfter(":")?.toIntOrNull()?.takeIf { it > 0 }
            val parsedMal = malId?.takeIf { it > 0 }
                ?: trimmed.takeIf { it.startsWith("mal:", ignoreCase = true) }
                    ?.substringAfter(":")?.toIntOrNull()?.takeIf { it > 0 }

            if (parsedImdb == null && parsedTmdb == null && parsedAnilist == null && parsedMal == null) {
                return null
            }

            return CanonicalMediaSeed(
                origin = origin,
                canonicalId = trimmed.ifBlank { null },
                anilistId = parsedAnilist,
                malId = parsedMal,
                tmdbId = parsedTmdb,
                imdbId = parsedImdb,
                expectedTitle = expectedTitle?.takeIf { it.isNotBlank() },
                expectedYear = expectedYear,
                mediaType = mediaType?.takeIf { it.isNotBlank() },
            )
        }
    }
}

/**
 * Context passed to metadata providers during enrichment.
 */
data class MetadataEnrichmentContext(
    val rawUrl: String,
    val isDummy: Boolean = false,
    val fetchCast: Boolean = true,
    val overwrite: Boolean = false,
    val directImdbId: String? = null,
    val directTmdbId: Int? = null,
    val directAnilistId: Int? = null,
    val directMalId: Int? = null,
    val canonicalSeed: CanonicalMediaSeed? = null,
)

fun LoadResponse.isAnimeMedia(): Boolean =
    this is AnimeLoadResponse ||
        type == TvType.Anime ||
        type == TvType.AnimeMovie ||
        type == TvType.OVA ||
        tags?.any { it.equals("anime", ignoreCase = true) } == true

private val SERIES_TITLE_TOKEN_REGEX =
    Regex("""(?i)\b(?:season|series|s\d{1,2}|episodes?|complete|all-episodes|web-series|tv-series)\b""")
private val SERIES_URL_TOKEN_REGEX =
    Regex("""(?i)\b(?:season|series|s\d{1,2}|episodes?|all-episodes|web-series|tv-series)\b""")
private val SERIES_TYPE_JSON_REGEX =
    Regex("""(?i)["']type["']\s*:\s*["'](?:tv|series|show)["']""")
private val TITLE_SEASON_REGEXES = listOf(
    Regex("""(?i)\b(?:season|series)\b\s*(\d+)"""),
    Regex("""(?i)\bs(\d{1,2})\b"""),
    Regex("""(?i)\bs(\d{1,2})e\d+"""),
)

fun LoadResponse.extractTitleSeason(): Int? =
    TITLE_SEASON_REGEXES.firstNotNullOfOrNull { regex ->
        regex.find(name)?.groupValues?.get(1)?.toIntOrNull()
    }

fun LoadResponse.hasSeriesIndicator(rawUrl: String? = null): Boolean {
    val cleanUrl = rawUrl?.removePrefix("dummy_").orEmpty()
    return extractTitleSeason() != null ||
        SERIES_TITLE_TOKEN_REGEX.containsMatchIn(name) ||
        (cleanUrl.isNotBlank() && SERIES_URL_TOKEN_REGEX.containsMatchIn(cleanUrl)) ||
        (cleanUrl.isNotBlank() && SERIES_TYPE_JSON_REGEX.containsMatchIn(cleanUrl)) ||
        SERIES_TYPE_JSON_REGEX.containsMatchIn(url)
}

fun LoadResponse.maxEpisodesPerBucket(): Int = when (this) {
    is TvSeriesLoadResponse -> episodes.size
    is AnimeLoadResponse -> episodes.values.maxOfOrNull { it.size } ?: 0
    else -> 0
}

fun LoadResponse.canPromoteSingleEntryAnimeToMovie(rawUrl: String? = null): Boolean =
    type == TvType.Anime &&
        maxEpisodesPerBucket() <= 1 &&
        !hasSeriesIndicator(rawUrl)

fun LoadResponse.isMovieResponse(typeOverride: TvType? = null): Boolean {
    val effectiveType = typeOverride ?: type
    return when (this) {
        is MovieLoadResponse,
        is TorrentLoadResponse,
        is LiveStreamLoadResponse -> true
        is TvSeriesLoadResponse -> effectiveType.isMovieType() && episodes.size <= 1
        is AnimeLoadResponse -> effectiveType.isMovieType() && episodes.values.all { it.size <= 1 }
        else -> effectiveType.isMovieType()
    }
}

fun LoadResponse.hasDistinctMultipleSeasons(): Boolean = when (this) {
    is TvSeriesLoadResponse -> episodes.mapNotNull { it.season }.distinct().size > 1
    is AnimeLoadResponse -> episodes.values.flatten().mapNotNull { it.season }.distinct().size > 1
    else -> false
}

enum class RatingSource {
    IMDB,
    TMDB,
    TVMAZE,
    ANILIST,
    MAL,
    ANIDB,
    KITSU,
    PROVIDER,
}

private fun RatingSource.authorityRank(): Int = when (this) {
    RatingSource.IMDB -> 8
    RatingSource.TMDB -> 7
    RatingSource.ANILIST -> 6
    RatingSource.MAL -> 5
    RatingSource.ANIDB -> 4
    RatingSource.KITSU -> 3
    RatingSource.TVMAZE -> 2
    RatingSource.PROVIDER -> 1
}

fun mergeRatingSource(current: RatingSource?, incoming: RatingSource): RatingSource =
    if (current != null && current.authorityRank() > incoming.authorityRank()) current else incoming

fun mergeEpisodeRatingSources(
    current: Map<Pair<Int, Int>, RatingSource>,
    incoming: Map<Pair<Int, Int>, RatingSource>,
): Map<Pair<Int, Int>, RatingSource> {
    if (incoming.isEmpty()) return current
    val merged = LinkedHashMap(current)
    for ((key, source) in incoming) {
        merged[key] = mergeRatingSource(merged[key], source)
    }
    return merged
}

/**
 * Coordinates episode-level score writes and source attribution across parallel enrichers
 * and cached [LoadResponse] instances without allowing lower-priority sources to overwrite
 * stronger ones or dropping attribution when scores already exist.
 */
object EpisodeRatingCoordinator {
    private class WeakIdentityKey(
        referent: LoadResponse,
        queue: ReferenceQueue<LoadResponse>,
    ) : WeakReference<LoadResponse>(referent, queue) {
        val identityHash: Int = System.identityHashCode(referent)

        override fun hashCode(): Int = identityHash

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is WeakIdentityKey) return false
            val a = get() ?: return false
            val b = other.get() ?: return false
            return a === b
        }
    }

    private val lock = Any()
    private val queue = ReferenceQueue<LoadResponse>()
    private val attributedSources = HashMap<WeakIdentityKey, MutableMap<Pair<Int, Int>, RatingSource>>()

    private fun expungeStaleLocked() {
        while (true) {
            val stale = queue.poll() as? WeakIdentityKey ?: break
            attributedSources.remove(stale)
        }
    }

    private fun sourcesForLocked(loaded: LoadResponse): MutableMap<Pair<Int, Int>, RatingSource>? =
        attributedSources[WeakIdentityKey(loaded, queue)]

    fun snapshotFor(loaded: LoadResponse): Map<Pair<Int, Int>, RatingSource> = synchronized(lock) {
        expungeStaleLocked()
        sourcesForLocked(loaded)?.toMap().orEmpty()
    }

    fun recordSourceIfHigher(
        loaded: LoadResponse,
        season: Int,
        episodeNumber: Int,
        source: RatingSource,
    ) {
        if (episodeNumber <= 0) return
        val key = season.coerceAtLeast(0) to episodeNumber
        synchronized(lock) {
            expungeStaleLocked()
            val map = attributedSources.getOrPut(WeakIdentityKey(loaded, queue)) { HashMap() }
            map[key] = mergeRatingSource(map[key], source)
        }
    }

    fun applyScore(
        loaded: LoadResponse,
        episode: Episode,
        season: Int,
        episodeNumber: Int,
        score10p: Double,
        source: RatingSource,
        existingUiSources: Map<Pair<Int, Int>, RatingSource> = emptyMap(),
    ): Boolean {
        if (score10p <= 0.0 || episodeNumber <= 0) return false
        val key = season.coerceAtLeast(0) to episodeNumber
        val currentScore = episode.score?.toDouble(10) ?: 0.0
        val currentAttributed = synchronized(lock) {
            expungeStaleLocked()
            val recorded = sourcesForLocked(loaded)?.get(key)
            val uiSource = existingUiSources[key]
            when {
                recorded != null && uiSource != null -> mergeRatingSource(recorded, uiSource)
                else -> recorded ?: uiSource
            }
        }

        val isFallbackSource = source == RatingSource.TVMAZE || source == RatingSource.PROVIDER
        if (currentAttributed == null && currentScore > 0.0 && isFallbackSource) {
            return false
        }
        if (currentAttributed != null &&
            currentScore > 0.0 &&
            currentAttributed.authorityRank() > source.authorityRank()
        ) {
            return false
        }

        episode.score = Score.from10(score10p)
        synchronized(lock) {
            expungeStaleLocked()
            val map = attributedSources.getOrPut(WeakIdentityKey(loaded, queue)) { HashMap() }
            map[key] = mergeRatingSource(map[key], source)
        }
        return true
    }

    fun clearForTesting() {
        synchronized(lock) {
            attributedSources.clear()
            while (queue.poll() != null) { /* drain stale refs */ }
        }
    }
}

/**
 * Unified callbacks for streaming progressive metadata updates to the UI layer.
 */
data class MetadataEnrichmentCallbacks(
    val onLogoLoaded: (String) -> Unit = {},
    val onBackdropLoaded: (String) -> Unit = {},
    val onScreenshotsLoaded: (List<String>) -> Unit = {},
    val onActorsLoaded: (List<ActorData>) -> Unit = {},
    val onTrailersLoaded: (List<TrailerData>) -> Unit = {},
    val onReviewsLoaded: (List<ReviewData>) -> Unit = {},
    val onEpisodeThumbnailsEnriched: () -> Unit = {},
    val onEpisodeRatingSourcesLoaded: (Map<Pair<Int, Int>, RatingSource>) -> Unit = {},
    val onRatingsLoaded: (imdb: Double?, tmdb: Double?, anilist: Double?) -> Unit = { _, _, _ -> },
    val onIdentityResolved: (tmdbId: Int?, imdbId: String?, anilistId: Int?, malId: Int?) -> Unit = { _, _, _, _ -> },
    val onMetadataLoaded: (
        tagline: String?,
        status: String?,
        studios: List<String>,
        collectionName: String?,
        collectionBg: String?,
        seasonsCount: Int?,
        episodesCount: Int?,
        seasons: List<SeasonMetadata>?,
        originalLang: String?,
        releaseDate: String?,
        country: String?,
        collectionItems: List<SearchResponse>,
        budget: Long?,
        revenue: Long?,
        networks: List<String>?,
        year: Int?,
        duration: Int?,
        tags: List<String>?,
        actors: List<ActorData>?,
        productionCompanies: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.ProductionCompany>?,
        networkCompanies: List<com.lagradost.cloudstream3.desktop.ui.screens.details.contract.ProductionCompany>?,
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
    val onEnrichmentComplete: () -> Unit = {},
)
