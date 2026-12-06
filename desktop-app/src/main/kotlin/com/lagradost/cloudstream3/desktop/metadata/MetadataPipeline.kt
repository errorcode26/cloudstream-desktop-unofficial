package com.lagradost.cloudstream3.desktop.metadata

import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.desktop.metadata.providers.AniListMetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.providers.AniZipMetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.providers.CinemetaMetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.providers.ImdbMetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.providers.KitsuMetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.providers.TmdbMetadataProvider
import com.lagradost.cloudstream3.desktop.metadata.providers.TvMazeMetadataProvider
import com.lagradost.cloudstream3.desktop.repo.HeroCache
import com.lagradost.cloudstream3.desktop.repo.HeroMeta
import com.lagradost.cloudstream3.desktop.utils.TitleUtils
import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Orchestrator that coordinates metadata resolution, progressive enrichment,
 * and background caching across all registered [MetadataProvider] instances.
 */
object MetadataPipeline {
    private const val TAG = "MetadataPipeline"

    private val identityCache = ConcurrentHashMap<String, MetadataMatch>()
    private val inFlightResolutions = ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<MetadataMatch?>>()

    private val providers = mutableListOf<MetadataProvider>(
        TmdbMetadataProvider,
        ImdbMetadataProvider,
        TvMazeMetadataProvider,
        AniListMetadataProvider,
        AniZipMetadataProvider,
        KitsuMetadataProvider,
        CinemetaMetadataProvider,
    )

    /**
     * Registers an additional metadata provider into the pipeline.
     */
    fun registerProvider(provider: MetadataProvider) {
        synchronized(providers) {
            if (providers.none { it.id == provider.id }) {
                providers.add(provider)
            }
        }
    }

    /**
     * Unregisters a metadata provider by ID.
     */
    fun unregisterProvider(id: String) {
        synchronized(providers) {
            providers.removeAll { it.id == id }
        }
    }

    /**
     * Clears cached identity matches. If [title] is provided, only matches for that title are evicted.
     */
    fun clearCache(title: String? = null) {
        if (title.isNullOrBlank()) {
            identityCache.clear()
            inFlightResolutions.clear()
            AppLogger.d(TAG, "Cleared entire metadata identity cache")
        } else {
            val keyPrefix = title.lowercase().trim()
            var count = 0
            val it = identityCache.keys.iterator()
            while (it.hasNext()) {
                val key = it.next()
                if (key.startsWith(keyPrefix)) {
                    it.remove()
                    inFlightResolutions.remove(key)
                    count++
                }
            }
            AppLogger.d(TAG, "Evicted $count cache entries for '$title'")
        }
    }

    /**
     * Executes the full metadata enrichment lifecycle for the given [loaded] response.
     */
    suspend fun enrich(
        loaded: LoadResponse,
        url: String,
        fetchCast: Boolean = true,
        callbacks: MetadataEnrichmentCallbacks = MetadataEnrichmentCallbacks(),
        canonicalSeed: CanonicalMediaSeed? = null,
    ) {
        withContext(Dispatchers.IO) {
            val isDummy = url.startsWith("dummy_")
            val urlClean = url.removePrefix("dummy_")
            com.lagradost.cloudstream3.desktop.utils.ArchivePackFilter.sanitizeLoadResponse(loaded)

            // 1. Season adjustment from title if all episodes default to null or 1
            val titleSeason = Regex("""(?i)\b(?:season|series)\b\s*(\d+)""").find(loaded.name)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""(?i)\bs(\d{1,2})\b""").find(loaded.name)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""(?i)\bs(\d{1,2})e\d+""").find(loaded.name)?.groupValues?.get(1)?.toIntOrNull()

            val allEpisodes = when (loaded) {
                is com.lagradost.cloudstream3.TvSeriesLoadResponse -> loaded.episodes
                is com.lagradost.cloudstream3.AnimeLoadResponse -> loaded.episodes.values.flatten()
                else -> emptyList()
            }
            val hasMultipleSeasons = allEpisodes.mapNotNull { it.season }.distinct().size > 1
            if (titleSeason != null && titleSeason > 1 && !hasMultipleSeasons) {
                allEpisodes.forEach { ep -> ep.season = titleSeason }
            }

            // Fallback for providers returning blank, whitespace, or corrupted symbol titles
            if (loaded.name.isBlank() || loaded.name.all { !it.isLetterOrDigit() }) {
                val (slugTitle, slugYear) = TitleUtils.extractTitleFromUrlSlug(urlClean.ifBlank { loaded.url })
                if (slugTitle.isNotBlank()) {
                    AppLogger.w(TAG, "Loaded title was blank/invalid ('${loaded.name}'). Extracted from URL slug: '$slugTitle'")
                    loaded.name = slugTitle
                    if (loaded.year == null && slugYear != null) loaded.year = slugYear
                }
            }

            val (cleanName, titleYear) = TitleUtils.cleanProviderTitle(loaded.name)
            if (loaded.year == null && titleYear != null) {
                loaded.year = titleYear
            }

            // 2. Extract year from URL slug if available and not title prefix
            if (loaded.year == null) {
                try {
                    val pathSegment = urlClean.substringBefore("?").split("/").lastOrNull { it.isNotBlank() }
                    if (pathSegment != null) {
                        val yearMatches = Regex("""\b(19\d{2}|20\d{2})\b""").findAll(pathSegment).map { it.range.first to it.groupValues[1].toInt() }.toList()
                        val parsedYear = yearMatches.firstOrNull { (pos, _) ->
                            !(pos <= 2 && Regex("""^\d{4}\b""").containsMatchIn(cleanName))
                        }?.second
                        if (parsedYear != null) {
                            loaded.year = parsedYear
                        }
                    }
                } catch (e: Exception) { AppLogger.d("MetadataPipeline", "Year extraction from path segment skipped: ${e.message}") }
            }

            // Ground-Truth Type Disambiguation: If loaded has multiple episodes, series response, or season/series tokens, enforce TvSeries
            val hasSeriesPattern = Regex("""(?i)\b(?:season|series|s\d{1,2}|episodes?|complete|all-episodes|web-series|tv-series)\b""").containsMatchIn(loaded.name) ||
                Regex("""(?i)\b(?:season|series|s\d{1,2}|episodes?|all-episodes|web-series|tv-series)\b""").containsMatchIn(urlClean) ||
                Regex("""(?i)["']type["']\s*:\s*["'](?:tv|series|show)["']""").containsMatchIn(urlClean) ||
                Regex("""(?i)["']type["']\s*:\s*["'](?:tv|series|show)["']""").containsMatchIn(loaded.url)
            val isMovie = loaded.type == com.lagradost.cloudstream3.TvType.Movie || loaded.type == com.lagradost.cloudstream3.TvType.AnimeMovie
            if (isMovie && (allEpisodes.size > 1 || titleSeason != null || hasSeriesPattern)) {
                loaded.type = if (loaded.type == com.lagradost.cloudstream3.TvType.AnimeMovie) com.lagradost.cloudstream3.TvType.Anime else com.lagradost.cloudstream3.TvType.TvSeries
            }

            // Direct Scraper Ground-Truth ID Extraction (Fast-Path)
            val directImdbId = loaded.syncData["imdb"]?.takeIf { it.startsWith("tt") && it != "tt0000000" }
                ?: loaded.syncData.values.firstNotNullOfOrNull { raw ->
                    Regex("""\b(tt\d{6,10})\b""").find(raw)?.groupValues?.get(1)?.takeIf { it != "tt0000000" }
                }
                ?: Regex("""\b(tt\d{6,10})\b""").find(urlClean)?.groupValues?.get(1)?.takeIf { it != "tt0000000" }
                ?: Regex("""\b(tt\d{6,10})\b""").find(loaded.url)?.groupValues?.get(1)?.takeIf { it != "tt0000000" }

            val jsonTmdbId = Regex("""(?i)["']tmdb_?id["']\s*:\s*(\d+)""").find(urlClean)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
                ?: Regex("""(?i)["']tmdb_?id["']\s*:\s*(\d+)""").find(loaded.url)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
                ?: if (urlClean.contains("\"type\"") || loaded.url.contains("\"type\"")) {
                    Regex("""(?i)["']id["']\s*:\s*(\d+)""").find(urlClean)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
                        ?: Regex("""(?i)["']id["']\s*:\s*(\d+)""").find(loaded.url)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
                } else {
                    null
                }

            val directTmdbId = loaded.syncData["tmdb"]?.toIntOrNull()?.takeIf { it > 0 }
                ?: Regex("""themoviedb\.org/(?:movie|tv)/(\d+)""").find(urlClean)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
                ?: Regex("""themoviedb\.org/(?:movie|tv)/(\d+)""").find(loaded.url)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
                ?: jsonTmdbId
                ?: canonicalSeed?.tmdbId

            val directAnilistId = loaded.syncData["anilist"]?.toIntOrNull()?.takeIf { it > 0 }
                ?: Regex("""anilist\.co/anime/(\d+)""").find(urlClean)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
                ?: Regex("""anilist\.co/anime/(\d+)""").find(loaded.url)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
                ?: canonicalSeed?.anilistId

            val directMalId = loaded.syncData["mal"]?.toIntOrNull()?.takeIf { it > 0 }
                ?: Regex("""myanimelist\.net/anime/(\d+)""").find(urlClean)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
                ?: Regex("""myanimelist\.net/anime/(\d+)""").find(loaded.url)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
                ?: canonicalSeed?.malId

            val effectiveDirectImdbId = directImdbId ?: canonicalSeed?.imdbId

            AppLogger.i(TAG, "▶ START pipeline | raw='${loaded.name}' | clean='$cleanName' | year=${loaded.year} | type=${loaded.type} | directImdb=$effectiveDirectImdbId | directTmdb=$directTmdbId | directAnilist=$directAnilistId | directMal=$directMalId")
            if (cleanName.isBlank() && effectiveDirectImdbId == null && directTmdbId == null && directAnilistId == null) {
                AppLogger.w(TAG, "Cannot run metadata pipeline on blank title without IDs. Aborting.")
                return@withContext
            }

            val isAnime = loaded.isAnimeMedia()

            val currentProviders = synchronized(providers) { providers.toList() }
            val animeProviderIds = setOf("anilist", "anizip", "kitsu")
            val supportedProviders = currentProviders.filter { provider ->
                if (!MetadataConfig.isProviderEnabled(provider.id)) return@filter false
                if (isAnime) {
                    provider.id in animeProviderIds
                } else {
                    provider.id !in animeProviderIds && provider.supportedTypes.contains(loaded.type)
                }
            }
            val sortedResolvers = supportedProviders.sortedWith(
                compareBy(
                    {
                        if (isAnime) {
                            val primary = MetadataConfig.animePrimaryProvider.value
                            if (it.id == primary) {
                                0
                            } else if (it.id == "anilist" || it.id == "kitsu") {
                                1
                            } else {
                                2
                            }
                        } else {
                            when (it.id) {
                                "tmdb" -> 0
                                "imdb" -> 1
                                else -> 2
                            }
                        }
                    },
                    { it.priority },
                ),
            )

            // 3. Resolve Media Identity (Stage 1 Resolvers with Canonical Identity Caching & Cross-Provider ID Aggregation)
            val identityKey = "${cleanName.lowercase().trim()}_${loaded.year}_${loaded.type}_${directAnilistId}_${directMalId}_${directTmdbId}_${effectiveDirectImdbId}"
            var activeMatch: MetadataMatch? = identityCache[identityKey]

            if (activeMatch == null) {
                var isInitiator = false
                val deferred = inFlightResolutions.computeIfAbsent(identityKey) {
                    isInitiator = true
                    kotlinx.coroutines.CompletableDeferred()
                }

                if (isInitiator) {
                    try {
                        val resolved = coroutineScope {
                            val asyncList = sortedResolvers.map { resolver ->
                                resolver to async(Dispatchers.IO) {
                                    try {
                                        resolver.resolve(loaded.name, loaded.year, loaded.type, urlClean)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        AppLogger.w(TAG, "Resolver ${resolver.id} failed for '$cleanName'", e)
                                        null
                                    }
                                }
                            }

                            var bestMatch: MetadataMatch? = null
                            var mergedImdb: String? = null
                            var mergedTmdb: Int? = null
                            var mergedAnilist: Int? = null
                            var mergedMal: Int? = null
                            val wordCount = cleanName.split(Regex("""\s+""")).count { it.isNotBlank() }
                            val isTv = loaded.type == com.lagradost.cloudstream3.TvType.TvSeries ||
                                loaded.type == com.lagradost.cloudstream3.TvType.Anime ||
                                loaded.type == com.lagradost.cloudstream3.TvType.AsianDrama ||
                                loaded.type == com.lagradost.cloudstream3.TvType.Cartoon

                            for ((resolver, asyncJob) in asyncList) {
                                val match = asyncJob.await() ?: continue
                                if (loaded.year != null && match.matchedYear != null &&
                                    !com.lagradost.cloudstream3.desktop.utils.StringUtils.isYearCompatible(loaded.year, match.matchedYear, isTv, wordCount)
                                ) {
                                    AppLogger.w(TAG, "Rejecting ${resolver.id} match '${match.matchedTitle}' (${match.matchedYear}) due to year discrepancy with canonical year ${loaded.year}")
                                    continue
                                }
                                if (bestMatch == null) {
                                    bestMatch = match
                                    AppLogger.i(TAG, "✓ Stage 1 Identity Resolved by ${resolver.id} -> '${match.matchedTitle}' (${match.matchedYear})")
                                }
                                if (mergedImdb == null && !match.imdbId.isNullOrBlank()) mergedImdb = match.imdbId
                                if (mergedTmdb == null && match.tmdbId != null) mergedTmdb = match.tmdbId
                                if (mergedAnilist == null && match.anilistId != null) mergedAnilist = match.anilistId
                                if (mergedMal == null && match.malId != null) mergedMal = match.malId
                            }
                            bestMatch?.copy(
                                imdbId = bestMatch.imdbId ?: mergedImdb,
                                tmdbId = bestMatch.tmdbId ?: mergedTmdb,
                                anilistId = bestMatch.anilistId ?: mergedAnilist,
                                malId = bestMatch.malId ?: mergedMal,
                            )
                        }

                        if (resolved != null) {
                            identityCache[identityKey] = resolved
                        }
                        deferred.complete(resolved)
                    } catch (e: Throwable) {
                        deferred.completeExceptionally(e)
                        throw e
                    } finally {
                        inFlightResolutions.remove(identityKey)
                    }
                }

                activeMatch = try {
                    deferred.await()
                } catch (_: Exception) {
                    null
                }
            } else {
                AppLogger.i(TAG, "✓ Reusing cached match for '$cleanName' (IMDb: ${activeMatch.imdbId}, TMDB: ${activeMatch.tmdbId})")
            }

            // 4. Progressive Enrichment (Stage 1 -> Stage 2+ Concurrent Execution)
            val resolvedImdbId = effectiveDirectImdbId ?: activeMatch?.imdbId
            val resolvedTmdbId = directTmdbId ?: activeMatch?.tmdbId
            val resolvedAnilistId = directAnilistId ?: activeMatch?.anilistId
            val resolvedMalId = directMalId ?: activeMatch?.malId
            if (resolvedTmdbId != null || resolvedImdbId != null || resolvedAnilistId != null || resolvedMalId != null) {
                callbacks.onIdentityResolved(resolvedTmdbId, resolvedImdbId, resolvedAnilistId, resolvedMalId)
            }
            val lateImdbId = java.util.concurrent.atomic.AtomicReference<String?>(resolvedImdbId)
            val lateTmdbId = java.util.concurrent.atomic.AtomicInteger(resolvedTmdbId ?: 0)
            val lateAnilistId = java.util.concurrent.atomic.AtomicInteger(resolvedAnilistId ?: 0)
            val lateMalId = java.util.concurrent.atomic.AtomicInteger(resolvedMalId ?: 0)
            val wrappedCallbacks = callbacks.copy(
                onIdentityResolved = { tId, iId, aId, mId ->
                    if (tId != null && tId > 0) lateTmdbId.compareAndSet(0, tId)
                    if (!iId.isNullOrBlank()) lateImdbId.compareAndSet(null, iId)
                    if (aId != null && aId > 0) lateAnilistId.compareAndSet(0, aId)
                    if (mId != null && mId > 0) lateMalId.compareAndSet(0, mId)
                    callbacks.onIdentityResolved(tId, iId, aId, mId)
                },
            )

            val context = MetadataEnrichmentContext(
                rawUrl = if (isDummy) "dummy_$urlClean" else urlClean,
                isDummy = isDummy,
                fetchCast = fetchCast,
                directImdbId = resolvedImdbId,
                directTmdbId = resolvedTmdbId,
                directAnilistId = resolvedAnilistId,
                directMalId = resolvedMalId,
                canonicalSeed = canonicalSeed,
            )

            val sortedEnrichers = supportedProviders.sortedWith(
                compareBy(
                    {
                        if (isAnime) {
                            val primary = MetadataConfig.animePrimaryProvider.value
                            if (it.id == primary) {
                                0
                            } else if (it.id == "anilist" || it.id == "kitsu") {
                                1
                            } else {
                                2
                            }
                        } else {
                            when (it.id) {
                                "tmdb" -> 0
                                "imdb" -> 1
                                else -> 2
                            }
                        }
                    },
                    { it.priority },
                ),
            )

            val arbitrator = ArtworkArbitrator(
                initialBackdropUrl = loaded.backgroundPosterUrl,
                initialPosterUrl = loaded.posterUrl,
                initialLogoUrl = loaded.logoUrl,
            )

            // Run enrichers in parallel with per-source artwork arbitration so TMDB and Cinemeta
            // collaborate monotonically without overwriting higher-tier assets.
            coroutineScope {
                val enrichJobs = sortedEnrichers.map { enricher ->
                    val source = ArtworkArbitrator.sourceForProviderId(enricher.id)
                    val sourcedCallbacks = arbitrator.wrapCallbacks(source, wrappedCallbacks) { candidateUrl ->
                        !loaded.posterUrl.isNullOrBlank() && candidateUrl == loaded.posterUrl
                    }
                    async(Dispatchers.IO) {
                        try {
                            enricher.enrich(loaded, activeMatch, context, sourcedCallbacks)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            AppLogger.e(TAG, "Enricher ${enricher.id} failed", e)
                        }
                    }
                }
                enrichJobs.forEach { it.await() }
            }

            // Follow-up pass for secondary enrichers whose IDs arrived late during Stage 2
            val discoveredImdb = lateImdbId.get()
            if (!isAnime && resolvedImdbId.isNullOrBlank() && !discoveredImdb.isNullOrBlank() &&
                sortedEnrichers.any { it.id == ImdbMetadataProvider.id }
            ) {
                try {
                    val imdbCallbacks = arbitrator.wrapCallbacks(ArtworkSource.SECONDARY, wrappedCallbacks) { candidateUrl ->
                        !loaded.posterUrl.isNullOrBlank() && candidateUrl == loaded.posterUrl
                    }
                    ImdbMetadataProvider.enrich(
                        loaded = loaded,
                        match = activeMatch,
                        context = context.copy(directImdbId = discoveredImdb),
                        callbacks = imdbCallbacks,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLogger.w(TAG, "Follow-up IMDb enrichment failed for $discoveredImdb", e)
                }
            }
            val discoveredAnilist = lateAnilistId.get().takeIf { it > 0 }
            val discoveredMal = lateMalId.get().takeIf { it > 0 }
            if (isAnime && resolvedAnilistId == null && resolvedMalId == null &&
                (discoveredAnilist != null || discoveredMal != null) &&
                sortedEnrichers.any { it.id == AniZipMetadataProvider.id }
            ) {
                try {
                    val anizipCallbacks = arbitrator.wrapCallbacks(ArtworkSource.SECONDARY, wrappedCallbacks)
                    AniZipMetadataProvider.enrich(
                        loaded = loaded,
                        match = activeMatch,
                        context = context.copy(directAnilistId = discoveredAnilist, directMalId = discoveredMal),
                        callbacks = anizipCallbacks,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLogger.w(TAG, "Follow-up AniZip enrichment failed", e)
                }
            }

            // Capture secondary non-callback artwork mutations (e.g. AniList/Kitsu/TVmaze) at secondary tier
            loaded.backgroundPosterUrl?.let { bg ->
                arbitrator.submitBackdrop(bg, ArtworkSource.SECONDARY, isPosterFallback = (bg == loaded.posterUrl))
                    ?.let { winner -> wrappedCallbacks.onBackdropLoaded(winner) }
            }
            loaded.logoUrl?.let { logo ->
                arbitrator.submitLogo(logo, ArtworkSource.SECONDARY)
                    ?.let { winner -> wrappedCallbacks.onLogoLoaded(winner) }
            }

            if (isAnime) {
                val effectiveTmdbId = resolvedTmdbId ?: lateTmdbId.get().takeIf { it > 0 }
                val effectiveImdbId = resolvedImdbId ?: lateImdbId.get()
                if (MetadataConfig.isProviderEnabled("tmdb")) {
                    val tmdbCallbacks = arbitrator.wrapCallbacks(ArtworkSource.TMDB, wrappedCallbacks)
                    com.lagradost.cloudstream3.desktop.ui.screens.details.TmdbEnrichmentService.resolveAnimeArtwork(
                        loaded = loaded,
                        directTmdbId = effectiveTmdbId,
                        directImdbId = effectiveImdbId,
                        callbacks = tmdbCallbacks,
                    )
                }
                if ((!arbitrator.hasPriorityBackdrop() || !arbitrator.hasPriorityLogo()) &&
                    MetadataConfig.isProviderEnabled("cinemeta")
                ) {
                    val cinemetaCallbacks = arbitrator.wrapCallbacks(ArtworkSource.CINEMETA, wrappedCallbacks)
                    com.lagradost.cloudstream3.desktop.metadata.providers.CinemetaMetadataProvider.enrichAnimeArtworkFallback(
                        loaded = loaded,
                        directImdbId = effectiveImdbId,
                        callbacks = cinemetaCallbacks,
                    )
                }
            }

            // Finalize the highest-scoring TMDB/Cinemeta winner onto LoadResponse before HeroCache storage
            val finalBackdrop = arbitrator.bestBackdrop()
            val finalLogo = arbitrator.bestLogo()
            withContext(Dispatchers.Main.immediate) {
                if (finalBackdrop != null) {
                    loaded.backgroundPosterUrl = finalBackdrop
                }
                if (finalLogo != null) {
                    when (loaded) {
                        is com.lagradost.cloudstream3.MovieLoadResponse -> loaded.logoUrl = finalLogo
                        is com.lagradost.cloudstream3.TvSeriesLoadResponse -> loaded.logoUrl = finalLogo
                        is com.lagradost.cloudstream3.AnimeLoadResponse -> loaded.logoUrl = finalLogo
                        else -> {}
                    }
                }
            }

            // 5. Store high-res metadata into Hero cache
            val heroTitle = loaded.name.takeIf { it.isNotBlank() }
            val heroBackdrop = loaded.backgroundPosterUrl?.takeIf { it.isNotBlank() }
            val heroLogo = loaded.logoUrl?.takeIf { it.isNotBlank() }
            val heroTags = loaded.tags?.take(4) ?: emptyList()
            val heroPlot = TitleUtils.cleanPlot(loaded.plot)?.replace(Regex("""\s*\n+\s*"""), " ")?.take(250)
            val heroScore = loaded.score?.toString()

            val heroMeta = HeroMeta(
                title = heroTitle,
                backdropUrl = heroBackdrop,
                logoUrl = heroLogo,
                tags = heroTags,
                plot = heroPlot,
                score = heroScore,
                year = loaded.year,
                type = loaded.type,
                contentRating = loaded.contentRating,
                duration = loaded.duration,
            )
            val cacheKey = "${loaded.apiName}_$urlClean"
            HeroCache.put(cacheKey, heroMeta)

            callbacks.onEnrichmentComplete()
            AppLogger.i(TAG, "✓ Pipeline completed successfully for '${loaded.name}'")
        }
    }

    /**
     * Attempts to retrieve a verified IMDb ID from the in-memory identity cache.
     */
    fun getCachedImdbId(showName: String?): String? {
        if (showName.isNullOrBlank()) return null
        val (cleanName, _) = TitleUtils.cleanProviderTitle(showName)
        val cleanLower = cleanName.lowercase().trim()
        return identityCache.values.firstOrNull { match ->
            match.imdbId?.startsWith("tt", ignoreCase = true) == true &&
                (match.matchedTitle.equals(cleanName, ignoreCase = true) || match.matchedTitle.lowercase().trim() == cleanLower)
        }?.imdbId
    }
}
