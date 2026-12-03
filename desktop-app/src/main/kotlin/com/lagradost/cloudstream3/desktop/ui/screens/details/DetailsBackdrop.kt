package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun DetailsBackdrop(
    artwork: DetailsArtwork?,
    scrollState: LazyListState,
    showAmbient: Boolean,
    ambientBlur: Dp,
    ambientDarkening: Float,
    modifier: Modifier = Modifier,
) {
    Crossfade(artwork, modifier.fillMaxSize(), tween(400), label = "details_backdrop") { frame ->
        if (frame != null) {
            Box(Modifier.fillMaxSize()) {
                if (showAmbient) {
                    DetailsArtworkImage(
                        artwork = frame,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().blur(ambientBlur, edgeTreatment = androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded),
                    )
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = ambientDarkening)))
                }
                HeroBackdrop(frame, scrollState)
            }
        }
    }
}

@Composable
private fun HeroBackdrop(artwork: DetailsArtwork, scrollState: LazyListState, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                if (scrollState.firstVisibleItemIndex == 0) {
                    val scrollOffset = scrollState.firstVisibleItemScrollOffset.toFloat()
                    translationY = -scrollOffset * 0.5f
                    alpha = 1f - (scrollOffset / (size.height * 0.8f)).coerceIn(0f, 1f)
                } else {
                    alpha = 0f
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = 0.99f }
                .drawWithCache {
                    val verticalFade = Brush.verticalGradient(
                        0.00f to Color.Black,
                        0.35f to Color.Black,
                        0.60f to Color.Black.copy(alpha = 0.85f),
                        0.80f to Color.Black.copy(alpha = 0.40f),
                        0.94f to Color.Black.copy(alpha = 0.08f),
                        1.00f to Color.Transparent,
                    )
                    val scrimBase = Color.Black
                    val logoVignette = Brush.horizontalGradient(
                        0.00f to scrimBase.copy(alpha = 0.85f),
                        0.08f to scrimBase.copy(alpha = 0.80f),
                        0.18f to scrimBase.copy(alpha = 0.70f),
                        0.30f to scrimBase.copy(alpha = 0.55f),
                        0.42f to scrimBase.copy(alpha = 0.35f),
                        0.54f to scrimBase.copy(alpha = 0.18f),
                        0.64f to scrimBase.copy(alpha = 0.06f),
                        0.72f to Color.Transparent,
                        1.00f to Color.Transparent,
                    )
                    val bottomScrim = Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.35f to Color.Transparent,
                        0.65f to Color.Transparent,
                        0.85f to Color(0xFF0F0F0F).copy(alpha = 0.88f),
                        1.00f to Color(0xFF0F0F0F),
                    )
                    onDrawWithContent {
                        drawContent()
                        drawRect(bottomScrim)
                        drawRect(logoVignette)
                        drawRect(verticalFade, blendMode = BlendMode.DstIn)
                    }
                },
        ) {
            DetailsArtworkImage(
                artwork = artwork,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = if (artwork.candidate.isPoster) Modifier.fillMaxSize().blur(18.dp) else Modifier.fillMaxSize(),
                alignment = Alignment.TopCenter,
            )
        }
    }
}
