package com.lagradost.cloudstream3.desktop.metadata

import com.lagradost.cloudstream3.desktop.utils.ImageUtils

internal enum class ArtworkSource(val priority: Int) {
    TMDB(3),
    CINEMETA(2),
    SECONDARY(1),
    SCRAPER(0),
}

/**
 * Coordinates concurrent banner and logo updates across TMDB, Cinemeta, and secondary providers
 * so higher-quality priority assets never race or get overwritten by lower-resolution sources.
 */
internal class ArtworkArbitrator(
    initialBackdropUrl: String? = null,
    initialPosterUrl: String? = null,
    initialLogoUrl: String? = null,
) {
    private data class RankedBackdrop(
        val url: String,
        val source: ArtworkSource,
        val isPosterFallback: Boolean,
        val resolutionTier: Int,
        val order: Int,
    ) : Comparable<RankedBackdrop> {
        private val isPrioritySource: Int get() = if (source == ArtworkSource.TMDB || source == ArtworkSource.CINEMETA) 1 else 0
        private val nonPosterFlag: Int get() = if (!isPosterFallback) 1 else 0

        override fun compareTo(other: RankedBackdrop): Int {
            // Prefer real landscape banners from TMDB/Cinemeta over any portrait poster fallback,
            // then compare priority group, resolution tier, and TMDB > Cinemeta tie-breaker.
            compareValuesBy(
                this,
                other,
                { it.nonPosterFlag },
                { it.isPrioritySource },
                { it.resolutionTier },
                { it.source.priority },
            ).let { cmp ->
                if (cmp != 0) return cmp
            }
            return other.order.compareTo(this.order)
        }
    }

    private data class RankedLogo(
        val url: String,
        val source: ArtworkSource,
        val resolutionTier: Int,
        val order: Int,
    ) : Comparable<RankedLogo> {
        private val isPrioritySource: Int get() = if (source == ArtworkSource.TMDB || source == ArtworkSource.CINEMETA) 1 else 0

        override fun compareTo(other: RankedLogo): Int {
            compareValuesBy(
                this,
                other,
                { it.isPrioritySource },
                { it.resolutionTier },
                { it.source.priority },
            ).let { cmp ->
                if (cmp != 0) return cmp
            }
            return other.order.compareTo(this.order)
        }
    }

    private val lock = Any()
    private var seq = 0
    private val backdrops = mutableListOf<RankedBackdrop>()
    private val logos = mutableListOf<RankedLogo>()
    private var winningBackdrop: RankedBackdrop? = null
    private var winningLogo: RankedLogo? = null

    init {
        if (!initialBackdropUrl.isNullOrBlank()) {
            val isPoster = !initialPosterUrl.isNullOrBlank() &&
                normalizeUrl(initialBackdropUrl) == normalizeUrl(initialPosterUrl)
            submitBackdrop(initialBackdropUrl, ArtworkSource.SCRAPER, isPosterFallback = isPoster)
        }
        if (!initialLogoUrl.isNullOrBlank()) {
            submitLogo(initialLogoUrl, ArtworkSource.SCRAPER)
        }
    }

    fun submitBackdrop(
        rawUrl: String?,
        source: ArtworkSource,
        isPosterFallback: Boolean = false,
    ): String? {
        val enhanced = ImageUtils.enhanceBackdropUrl(normalizeUrl(rawUrl)) ?: return null
        val entry = RankedBackdrop(
            url = enhanced,
            source = source,
            isPosterFallback = isPosterFallback,
            resolutionTier = scoreBackdropResolution(enhanced, source),
            order = synchronized(lock) { seq++ },
        )
        synchronized(lock) {
            upsertBackdropLocked(entry)
            val currentBest = winningBackdrop
            if (currentBest == null || entry > currentBest) {
                winningBackdrop = entry
                return entry.url
            }
            return null
        }
    }

    fun submitLogo(
        rawUrl: String?,
        source: ArtworkSource,
    ): String? {
        val enhanced = ImageUtils.enhanceLogoUrl(normalizeUrl(rawUrl)) ?: return null
        val entry = RankedLogo(
            url = enhanced,
            source = source,
            resolutionTier = scoreLogoResolution(enhanced, source),
            order = synchronized(lock) { seq++ },
        )
        synchronized(lock) {
            upsertLogoLocked(entry)
            val currentBest = winningLogo
            if (currentBest == null || entry > currentBest) {
                winningLogo = entry
                return entry.url
            }
            return null
        }
    }

    fun bestBackdrop(): String? = synchronized(lock) { winningBackdrop?.url }

    fun bestLogo(): String? = synchronized(lock) { winningLogo?.url }

    fun hasPriorityBackdrop(): Boolean = synchronized(lock) {
        val src = winningBackdrop?.source
        (src == ArtworkSource.TMDB || src == ArtworkSource.CINEMETA) && winningBackdrop?.isPosterFallback == false
    }

    fun hasPriorityLogo(): Boolean = synchronized(lock) {
        val src = winningLogo?.source
        src == ArtworkSource.TMDB || src == ArtworkSource.CINEMETA
    }

    fun orderedBackdrops(): List<String> = synchronized(lock) {
        backdrops.sortedDescending().map { it.url }.distinct()
    }

    fun orderedLogos(): List<String> = synchronized(lock) {
        logos.sortedDescending().flatMap { ImageUtils.logoCandidatesFor(it.url) }.distinct()
    }

    fun wrapCallbacks(
        source: ArtworkSource,
        downstream: MetadataEnrichmentCallbacks,
        isPosterUrl: (String) -> Boolean = { false },
    ): MetadataEnrichmentCallbacks {
        return downstream.copy(
            onLogoLoaded = { logoUrl ->
                submitLogo(logoUrl, source)?.let { winner ->
                    downstream.onLogoLoaded(winner)
                }
            },
            onBackdropLoaded = { backdropUrl ->
                val norm = normalizeUrl(backdropUrl).orEmpty()
                submitBackdrop(backdropUrl, source, isPosterFallback = isPosterUrl(norm))?.let { winner ->
                    downstream.onBackdropLoaded(winner)
                }
            },
        )
    }

    private fun upsertBackdropLocked(candidate: RankedBackdrop) {
        val idx = backdrops.indexOfFirst { it.url == candidate.url }
        if (idx >= 0) {
            if (candidate > backdrops[idx]) backdrops[idx] = candidate
        } else {
            backdrops.add(candidate)
        }
    }

    private fun upsertLogoLocked(candidate: RankedLogo) {
        val idx = logos.indexOfFirst { it.url == candidate.url }
        if (idx >= 0) {
            if (candidate > logos[idx]) logos[idx] = candidate
        } else {
            logos.add(candidate)
        }
    }

    companion object {
        fun sourceForProviderId(providerId: String): ArtworkSource = when (providerId.lowercase()) {
            "tmdb" -> ArtworkSource.TMDB
            "cinemeta" -> ArtworkSource.CINEMETA
            "anizip", "anilist", "kitsu", "tvmaze" -> ArtworkSource.SECONDARY
            else -> ArtworkSource.SCRAPER
        }

        private fun normalizeUrl(url: String?): String? {
            if (url.isNullOrBlank()) return null
            val trimmed = url.trim()
            if (trimmed == "null") return null
            return if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        }

        private fun scoreBackdropResolution(url: String, source: ArtworkSource): Int {
            val lower = url.lowercase()
            return when {
                lower.contains("/t/p/original/") -> 4
                lower.contains("/background/original/") || lower.contains("/background/large/") -> 3
                lower.contains("/t/p/w1280/") || lower.contains("/background/medium/") -> 2
                lower.contains("/t/p/w780/") || lower.contains("/t/p/w500/") -> 1
                source == ArtworkSource.TMDB || source == ArtworkSource.CINEMETA -> 2
                else -> 1
            }
        }

        private fun scoreLogoResolution(url: String, source: ArtworkSource): Int {
            val lower = url.lowercase()
            return when {
                lower.substringBefore('?').endsWith(".svg") -> 4
                lower.contains("/t/p/original/") || lower.contains("/logo/original/") -> 3
                lower.contains("/logo/large/") || lower.contains("/t/p/w1280/") -> 2
                lower.contains("/logo/medium/") || lower.contains("/t/p/w500/") -> 1
                lower.contains("/logo/small/") || lower.contains("/t/p/w300/") -> 0
                source == ArtworkSource.TMDB || source == ArtworkSource.CINEMETA -> 2
                else -> 1
            }
        }
    }
}
