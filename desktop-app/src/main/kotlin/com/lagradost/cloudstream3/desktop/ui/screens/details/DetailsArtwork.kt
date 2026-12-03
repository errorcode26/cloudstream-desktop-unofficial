package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import coil3.Image as CoilImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.crossfade
import coil3.size.Scale
import com.lagradost.cloudstream3.desktop.utils.ImageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal data class ArtworkCandidate(val url: String, val isPoster: Boolean = false)

internal data class DetailsArtwork(
    val candidate: ArtworkCandidate,
    val image: CoilImage,
    val isDarkLogo: Boolean = false,
)

@Composable
internal fun rememberDetailsScreenshot(owner: Any, enabled: Boolean, screenshots: List<String>): String? {
    var screenshot by remember(owner, enabled, screenshots) { mutableStateOf<String?>(null) }
    LaunchedEffect(owner, enabled, screenshots) {
        if (!enabled || screenshots.isEmpty()) return@LaunchedEffect
        var index = 0
        while (isActive) {
            delay(10_000)
            screenshot = screenshots[index]
            index = (index + 1) % screenshots.size
        }
    }
    return screenshot
}

@Composable
internal fun rememberDetailsArtwork(
    owner: Any,
    candidates: List<ArtworkCandidate>,
    width: Int,
    height: Int,
    logo: Boolean = false,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalPlatformContext.current),
): DetailsArtwork? {
    val context = LocalPlatformContext.current
    var displayed by remember(owner, context) { mutableStateOf<DetailsArtwork?>(null) }
    LaunchedEffect(owner, context, candidates, width, height, logo, imageLoader) {
        val current = displayed
        for (candidate in candidates) {
            if (current?.candidate?.url == candidate.url) {
                if (current.candidate != candidate) displayed = current.copy(candidate = candidate)
                break
            }
            val request = ImageRequest.Builder(context)
                .data(candidate.url)
                .size(width, height)
                .scale(if (logo || candidate.isPoster) Scale.FIT else Scale.FILL)
                .crossfade(false)
                .build()
            val result = imageLoader.execute(request)
            if (result is SuccessResult) {
                val isDark = logo && withContext(Dispatchers.Default) {
                    ImageUtils.isDarkLogoCached(candidate.url) ?: ImageUtils.isDarkImage(result.image).also {
                        ImageUtils.cacheDarkLogo(candidate.url, it)
                    }
                }
                ensureActive()
                displayed = DetailsArtwork(candidate, result.image, isDark)
                break
            }
            // A failed upgrade leaves the already decoded artwork on screen.
            if (current != null) break
        }
    }
    return displayed
}

@Composable
internal fun DetailsArtworkImage(
    artwork: DetailsArtwork,
    contentDescription: String?,
    contentScale: ContentScale,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    colorFilter: ColorFilter? = null,
) {
    val context = LocalPlatformContext.current
    val painter = remember(artwork.image, context) { artwork.image.asPainter(context, FilterQuality.High) }
    Image(
        painter = painter,
        contentDescription = contentDescription,
        modifier = modifier,
        alignment = alignment,
        contentScale = contentScale,
        colorFilter = colorFilter,
    )
}

@Composable
internal fun DetailsTitleArtwork(
    title: String,
    logo: DetailsArtwork?,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    shadow: (@Composable (DetailsArtwork) -> Unit)? = null,
    text: @Composable () -> Unit,
) {
    Crossfade(targetState = logo, modifier = modifier, animationSpec = tween(350), label = "details_title") { artwork ->
        Box(Modifier.fillMaxSize(), contentAlignment = alignment) {
            if (artwork == null) {
                text()
            } else {
                shadow?.invoke(artwork)
                DetailsArtworkImage(
                    artwork = artwork,
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.matchParentSize(),
                    alignment = alignment,
                    colorFilter = if (artwork.isDarkLogo) ColorFilter.colorMatrix(ImageUtils.InvertColorMatrix) else null,
                )
            }
        }
    }
}
