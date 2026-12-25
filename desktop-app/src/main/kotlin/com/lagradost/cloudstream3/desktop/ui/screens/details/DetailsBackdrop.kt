package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.utils.ImageUtils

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

/**
 * Full-bleed blurred and shaded ambient backdrop matching DetailsScreen's settings,
 * shared by drilldown screens navigated from Details (Full Cast & Crew, Person).
 */
@Composable
fun AmbientBlurredBackdrop(
    backdropUrl: String?,
    modifier: Modifier = Modifier,
) {
    val heroBackgroundBlurEnabled by AppearanceConfig.heroBackgroundBlurEnabled.collectAsState()
    val heroBackdropBlurRadius by AppearanceConfig.heroBackdropBlurRadius.collectAsState()
    val heroBackdropDarkening by AppearanceConfig.heroBackdropDarkening.collectAsState()
    val performanceModeEnabled by AppearanceConfig.performanceModeEnabled.collectAsState()
    val isLightMode = LocalDesktopTheme.current.isLightMode
    val shadeColor = if (isLightMode) MaterialTheme.colorScheme.background else Color.Black

    val resolvedUrl = remember(backdropUrl) {
        backdropUrl?.takeIf { it.isNotBlank() }?.let { ImageUtils.enhanceBackdropUrl(it) ?: it }
    }

    if (!heroBackgroundBlurEnabled || performanceModeEnabled) return

    Crossfade(
        targetState = resolvedUrl,
        animationSpec = tween(400),
        modifier = modifier.fillMaxSize().clipToBounds(),
        label = "ambient_blurred_backdrop",
    ) { url ->
        if (!url.isNullOrBlank()) {
            val context = LocalPlatformContext.current
            val request = remember(url, context) {
                ImageRequest.Builder(context)
                    .data(url)
                    .size(640, 360)
                    .crossfade(false)
                    .build()
            }
            Box(modifier = Modifier.fillMaxSize()) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(heroBackdropBlurRadius.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            shadeColor.copy(
                                alpha = if (isLightMode) {
                                    (heroBackdropDarkening + 0.12f).coerceIn(0f, 0.90f)
                                } else {
                                    heroBackdropDarkening
                                },
                            ),
                        ),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.00f to shadeColor.copy(alpha = 0.24f),
                                0.45f to shadeColor.copy(alpha = 0.14f),
                                0.78f to shadeColor.copy(alpha = 0.30f),
                                1.00f to shadeColor.copy(alpha = 0.52f),
                            ),
                        ),
                )
            }
        }
    }
}
