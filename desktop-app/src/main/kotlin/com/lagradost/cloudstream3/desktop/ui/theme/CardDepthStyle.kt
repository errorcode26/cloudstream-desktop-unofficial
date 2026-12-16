package com.lagradost.cloudstream3.desktop.ui.theme

import androidx.compose.runtime.Immutable
import kotlin.math.abs

enum class CardDepthSurface(val label: String) {
    POSTERS("Posters"),
    CONTINUE_WATCHING("Continue Watching"),
    EPISODE_CARDS("Episode Cards"),
    CAST("Cast & People"),
    TRAILERS("Trailers"),
}

enum class CardDepthPreset(
    val label: String,
    val description: String,
) {
    OFF("Off", "No rim highlights or surface sheen"),
    SUBTLE("Subtle", "Delicate top edge highlight for minimal distraction"),
    BALANCED("Balanced", "Natural overhead rim light, gentle glass sheen, and bottom contour"),
    CRISP("Crisp", "Stronger wrap-around bevel rim and brighter top sheen"),
    CUSTOM("Custom", "Tuned in the Card Depth Studio"),
}

@Immutable
data class CardDepthStyleState(
    val enabled: Boolean = true,
    val edgeStrengthPercent: Int = DEFAULT_EDGE_STRENGTH_PERCENT,
    val sheenStrengthPercent: Int = DEFAULT_SHEEN_STRENGTH_PERCENT,
    val edgeCoveragePercent: Int = DEFAULT_EDGE_COVERAGE_PERCENT,
    val bottomContourAlphaPercent: Int = DEFAULT_BOTTOM_CONTOUR_PERCENT,
    val restingCardEdgeEnabled: Boolean = true,
    val edgeThicknessDp: Float = DEFAULT_EDGE_THICKNESS_DP,
    val applyToPosters: Boolean = true,
    val applyToContinueWatching: Boolean = true,
    val applyToEpisodeCards: Boolean = true,
    val applyToCast: Boolean = true,
    val applyToTrailers: Boolean = true,
) {
    val edgeStrength: Float
        get() = (edgeStrengthPercent.coerceIn(0, 100) / 100f)

    val sheenStrength: Float
        get() = (sheenStrengthPercent.coerceIn(0, 100) / 100f)

    val edgeCoverage: Float
        get() = (edgeCoveragePercent.coerceIn(0, 100) / 100f)

    val bottomContourAlpha: Float
        get() = (bottomContourAlphaPercent.coerceIn(0, 100) / 100f)

    fun isEnabledFor(surface: CardDepthSurface): Boolean {
        if (!enabled) return false
        return when (surface) {
            CardDepthSurface.POSTERS -> applyToPosters
            CardDepthSurface.CONTINUE_WATCHING -> applyToContinueWatching
            CardDepthSurface.EPISODE_CARDS -> applyToEpisodeCards
            CardDepthSurface.CAST -> applyToCast
            CardDepthSurface.TRAILERS -> applyToTrailers
        }
    }

    fun withSurfaceEnabled(surface: CardDepthSurface, value: Boolean): CardDepthStyleState = when (surface) {
        CardDepthSurface.POSTERS -> copy(applyToPosters = value)
        CardDepthSurface.CONTINUE_WATCHING -> copy(applyToContinueWatching = value)
        CardDepthSurface.EPISODE_CARDS -> copy(applyToEpisodeCards = value)
        CardDepthSurface.CAST -> copy(applyToCast = value)
        CardDepthSurface.TRAILERS -> copy(applyToTrailers = value)
    }

    fun activeSurfaceCount(): Int =
        CardDepthSurface.entries.count { isEnabledFor(it) }

    fun normalized(): CardDepthStyleState = copy(
        edgeStrengthPercent = edgeStrengthPercent.coerceIn(0, 100),
        sheenStrengthPercent = sheenStrengthPercent.coerceIn(0, 100),
        edgeCoveragePercent = edgeCoveragePercent.coerceIn(0, 100),
        bottomContourAlphaPercent = bottomContourAlphaPercent.coerceIn(0, 100),
        edgeThicknessDp = (if (edgeThicknessDp.isFinite()) edgeThicknessDp else DEFAULT_EDGE_THICKNESS_DP)
            .coerceIn(MIN_EDGE_THICKNESS_DP, MAX_EDGE_THICKNESS_DP),
    )

    fun matchingPreset(): CardDepthPreset = when {
        !enabled -> CardDepthPreset.OFF
        edgeStrengthPercent == SUBTLE_EDGE_STRENGTH_PERCENT &&
            sheenStrengthPercent == SUBTLE_SHEEN_STRENGTH_PERCENT &&
            edgeCoveragePercent == SUBTLE_EDGE_COVERAGE_PERCENT &&
            bottomContourAlphaPercent == SUBTLE_BOTTOM_CONTOUR_PERCENT &&
            abs(edgeThicknessDp - SUBTLE_EDGE_THICKNESS_DP) < 0.02f -> CardDepthPreset.SUBTLE
        edgeStrengthPercent == DEFAULT_EDGE_STRENGTH_PERCENT &&
            sheenStrengthPercent == DEFAULT_SHEEN_STRENGTH_PERCENT &&
            edgeCoveragePercent == DEFAULT_EDGE_COVERAGE_PERCENT &&
            bottomContourAlphaPercent == DEFAULT_BOTTOM_CONTOUR_PERCENT &&
            abs(edgeThicknessDp - DEFAULT_EDGE_THICKNESS_DP) < 0.02f -> CardDepthPreset.BALANCED
        edgeStrengthPercent == CRISP_EDGE_STRENGTH_PERCENT &&
            sheenStrengthPercent == CRISP_SHEEN_STRENGTH_PERCENT &&
            edgeCoveragePercent == CRISP_EDGE_COVERAGE_PERCENT &&
            bottomContourAlphaPercent == CRISP_BOTTOM_CONTOUR_PERCENT &&
            abs(edgeThicknessDp - CRISP_EDGE_THICKNESS_DP) < 0.02f -> CardDepthPreset.CRISP
        else -> CardDepthPreset.CUSTOM
    }

    fun applyingPreset(preset: CardDepthPreset): CardDepthStyleState = when (preset) {
        CardDepthPreset.OFF -> copy(enabled = false)
        CardDepthPreset.SUBTLE -> copy(
            enabled = true,
            edgeStrengthPercent = SUBTLE_EDGE_STRENGTH_PERCENT,
            sheenStrengthPercent = SUBTLE_SHEEN_STRENGTH_PERCENT,
            edgeCoveragePercent = SUBTLE_EDGE_COVERAGE_PERCENT,
            bottomContourAlphaPercent = SUBTLE_BOTTOM_CONTOUR_PERCENT,
            edgeThicknessDp = SUBTLE_EDGE_THICKNESS_DP,
        )
        CardDepthPreset.BALANCED -> copy(
            enabled = true,
            edgeStrengthPercent = DEFAULT_EDGE_STRENGTH_PERCENT,
            sheenStrengthPercent = DEFAULT_SHEEN_STRENGTH_PERCENT,
            edgeCoveragePercent = DEFAULT_EDGE_COVERAGE_PERCENT,
            bottomContourAlphaPercent = DEFAULT_BOTTOM_CONTOUR_PERCENT,
            edgeThicknessDp = DEFAULT_EDGE_THICKNESS_DP,
        )
        CardDepthPreset.CRISP -> copy(
            enabled = true,
            edgeStrengthPercent = CRISP_EDGE_STRENGTH_PERCENT,
            sheenStrengthPercent = CRISP_SHEEN_STRENGTH_PERCENT,
            edgeCoveragePercent = CRISP_EDGE_COVERAGE_PERCENT,
            bottomContourAlphaPercent = CRISP_BOTTOM_CONTOUR_PERCENT,
            edgeThicknessDp = CRISP_EDGE_THICKNESS_DP,
        )
        CardDepthPreset.CUSTOM -> this
    }

    companion object {
        const val SUBTLE_EDGE_STRENGTH_PERCENT = 28
        const val SUBTLE_SHEEN_STRENGTH_PERCENT = 6
        const val SUBTLE_EDGE_COVERAGE_PERCENT = 0
        const val SUBTLE_BOTTOM_CONTOUR_PERCENT = 14
        const val SUBTLE_EDGE_THICKNESS_DP = 0.85f

        const val DEFAULT_EDGE_STRENGTH_PERCENT = 42
        const val DEFAULT_SHEEN_STRENGTH_PERCENT = 10
        const val DEFAULT_EDGE_COVERAGE_PERCENT = 25
        const val DEFAULT_BOTTOM_CONTOUR_PERCENT = 22
        const val DEFAULT_EDGE_THICKNESS_DP = 1.15f

        const val CRISP_EDGE_STRENGTH_PERCENT = 56
        const val CRISP_SHEEN_STRENGTH_PERCENT = 18
        const val CRISP_EDGE_COVERAGE_PERCENT = 100
        const val CRISP_BOTTOM_CONTOUR_PERCENT = 16
        const val CRISP_EDGE_THICKNESS_DP = 1.65f

        const val MIN_EDGE_THICKNESS_DP = 0.5f
        const val MAX_EDGE_THICKNESS_DP = 3.0f
    }
}
