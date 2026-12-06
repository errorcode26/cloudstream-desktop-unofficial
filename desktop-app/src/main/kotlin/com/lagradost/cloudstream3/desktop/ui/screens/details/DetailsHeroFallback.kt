package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.desktop.repo.HeroMeta
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.EnrichmentPhase
import com.lagradost.cloudstream3.desktop.utils.ImageUtils
import com.lagradost.cloudstream3.fixUrlNull

/**
 * Checks whether [artwork] represents a genuine widescreen/landscape backdrop rather than a poster fallback.
 * Uses both candidate provenance (`isPoster`) and measured pixel dimensions (`width > height`).
 */
internal fun isGenuineLandscapeBackdrop(artwork: DetailsArtwork?): Boolean {
    if (artwork == null) return false
    if (artwork.candidate.isPoster) return false
    val w = artwork.image.width
    val h = artwork.image.height
    if (w <= 0 || h <= 0) return true
    return w > h
}

internal fun shouldShowHeroFallbackCard(
    isLoading: Boolean,
    hasGenuineBackdrop: Boolean,
    enrichmentPhase: EnrichmentPhase?,
): Boolean {
    if (isLoading || hasGenuineBackdrop) return false
    // Wait for enrichment to settle so titles without a native scraper backdrop don't flash before TMDB resolves.
    return enrichmentPhase == null || enrichmentPhase == EnrichmentPhase.Complete
}

internal fun shouldShowHomeHeroFallbackCard(
    isCompact: Boolean,
    meta: HeroMeta?,
    posterUrl: String?,
): Boolean {
    if (isCompact || meta == null) return false
    val validPoster = posterUrl?.takeIf(String::isNotBlank) ?: return false
    val backdrop = meta.backdropUrl?.takeIf(String::isNotBlank) ?: return true
    val enhancedBackdrop = ImageUtils.enhanceBackdropUrl(backdrop) ?: backdrop
    val enhancedPoster = ImageUtils.enhanceBackdropUrl(validPoster) ?: validPoster
    return enhancedBackdrop == enhancedPoster
}

internal fun firstEpisodeThumbnailUrl(
    data: LoadResponse,
    selectedSeason: Int? = null,
): String? = when (data) {
    is TvSeriesLoadResponse -> {
        val seasonMatch = selectedSeason?.let { target ->
            data.episodes.firstNotNullOfOrNull { ep ->
                if (ep.season == target) ep.posterUrl?.takeIf(String::isNotBlank) else null
            }
        }
        seasonMatch ?: data.episodes.firstNotNullOfOrNull { ep -> ep.posterUrl?.takeIf(String::isNotBlank) }
    }
    is AnimeLoadResponse -> {
        val allEpisodes = data.episodes.values.asSequence().flatten()
        val seasonMatch = selectedSeason?.let { target ->
            allEpisodes.firstNotNullOfOrNull { ep ->
                if (ep.season == target) ep.posterUrl?.takeIf(String::isNotBlank) else null
            }
        }
        seasonMatch ?: allEpisodes.firstNotNullOfOrNull { ep -> ep.posterUrl?.takeIf(String::isNotBlank) }
    }
    else -> null
}

internal fun resolveHeroFallbackCandidates(
    provider: MainAPI,
    data: LoadResponse,
    preloadedPoster: String? = null,
    screenshots: List<String>? = null,
    selectedSeason: Int? = null,
): List<ArtworkCandidate> {
    val posterUrls = listOfNotNull(data.posterUrl, preloadedPoster)
        .mapNotNull { raw ->
            provider.fixUrlNull(raw)?.takeIf(String::isNotBlank)?.let { fixed ->
                ImageUtils.enhancePosterUrl(fixed) ?: fixed
            }
        }
        .map { ArtworkCandidate(url = it, isPoster = true) }

    val stillUrls = buildList {
        screenshots?.forEach { raw ->
            provider.fixUrlNull(raw)?.takeIf(String::isNotBlank)?.let { add(it) }
        }
        firstEpisodeThumbnailUrl(data = data, selectedSeason = selectedSeason)
            ?.let { provider.fixUrlNull(it) }
            ?.takeIf(String::isNotBlank)
            ?.let { add(it) }
    }
        .mapNotNull { fixed -> ImageUtils.enhanceBackdropUrl(fixed) ?: fixed }
        .map { ArtworkCandidate(url = it, isPoster = false) }

    return (posterUrls + stillUrls).distinctBy { it.url }
}

internal fun computeFallbackCardSize(
    imageWidth: Int,
    imageHeight: Int,
    isPosterCandidate: Boolean,
    isCompactHeight: Boolean,
    isMediumHeight: Boolean,
    maxCardWidth: Dp? = null,
    maxCardHeight: Dp? = null,
): Pair<Dp, Dp> {
    val ratio = if (imageWidth > 0 && imageHeight > 0) {
        (imageWidth.toFloat() / imageHeight.toFloat()).coerceIn(0.58f, 1.85f)
    } else if (isPosterCandidate) {
        2f / 3f
    } else {
        16f / 9f
    }

    var (width, height) = if (ratio <= 1.1f) {
        val h = when {
            isCompactHeight -> 270.dp
            isMediumHeight -> 345.dp
            else -> 410.dp
        }
        (h * ratio) to h
    } else {
        val w = when {
            isCompactHeight -> 320.dp
            isMediumHeight -> 390.dp
            else -> 440.dp
        }
        w to (w / ratio)
    }

    if (maxCardHeight != null && height > maxCardHeight) {
        height = maxCardHeight
        width = height * ratio
    }
    if (maxCardWidth != null && width > maxCardWidth) {
        width = maxCardWidth
        height = width / ratio
    }
    return width to height
}

@Composable
internal fun DetailsHeroFallbackCard(
    artwork: DetailsArtwork,
    title: String,
    isCompactHeight: Boolean,
    isMediumHeight: Boolean,
    statsOverlayAlpha: Float = 0f,
    maxCardWidth: Dp? = null,
    maxCardHeight: Dp? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val (cardWidth, cardHeight) = computeFallbackCardSize(
        imageWidth = artwork.image.width,
        imageHeight = artwork.image.height,
        isPosterCandidate = artwork.candidate.isPoster,
        isCompactHeight = isCompactHeight,
        isMediumHeight = isMediumHeight,
        maxCardWidth = maxCardWidth,
        maxCardHeight = maxCardHeight,
    )
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val hoverScale by animateFloatAsState(
        targetValue = if (onClick != null && isHovered) 1.025f else 1f,
        animationSpec = tween(durationMillis = 180),
        label = "fallbackHoverScale",
    )
    val posterAlpha by animateFloatAsState(
        targetValue = 1f - (0.72f * statsOverlayAlpha.coerceIn(0f, 1f)),
        animationSpec = tween(durationMillis = 250),
        label = "fallbackPosterAlpha",
    )
    val clickModifier = if (onClick != null) {
        Modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
    } else {
        Modifier
    }

    Surface(
        modifier = modifier
            .size(width = cardWidth, height = cardHeight)
            .graphicsLayer {
                scaleX = hoverScale
                scaleY = hoverScale
            }
            .then(clickModifier),
        shape = RoundedCornerShape(14.dp),
        color = Color.Black.copy(alpha = 0.35f),
        shadowElevation = 24.dp,
        tonalElevation = 0.dp,
        border = BorderStroke(
            width = 1.dp,
            color = Color.White.copy(alpha = if (onClick != null && isHovered) 0.35f else 0.16f),
        ),
    ) {
        val context = LocalPlatformContext.current
        val painter = remember(artwork.image, context) {
            artwork.image.asPainter(context, FilterQuality.High)
        }
        Box(modifier = Modifier.fillMaxSize()) {
            Image(
                painter = painter,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = posterAlpha },
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.62f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.32f),
                        ),
                    ),
            )
            if (statsOverlayAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.68f * statsOverlayAlpha.coerceIn(0f, 1f))),
                )
            }
        }
    }
}
