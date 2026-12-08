package com.lagradost.cloudstream3.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.asPainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.crossfade
import coil3.size.Scale
import coil3.size.Size
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CompletableDeferred
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.fixUrlNull
import org.jetbrains.skia.ImageFilter
import com.lagradost.cloudstream3.desktop.utils.ImageUtils
import com.lagradost.cloudstream3.desktop.player.DesktopPlayerShield
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import javax.swing.JWindow

private fun artworkModel(uri: String): Any =
    if (uri.startsWith("file:/")) runCatching { File(URI(uri)) }.getOrNull() ?: uri else uri

internal fun isPosterBlurForViewport(
    imageWidth: Float,
    imageHeight: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    density: Float,
    playerZoom: Float,
): Boolean {
    val isWide = imageHeight > 0f && imageWidth >= imageHeight * 1.4f
    val zoomScale = (density * playerZoom).coerceAtLeast(0.01f)
    val cssViewportW = viewportWidthPx / zoomScale
    val cssViewportH = viewportHeightPx / zoomScale
    val fillsViewport = imageWidth >= cssViewportW && imageHeight >= cssViewportH
    return !isWide || !fillsViewport
}

// Chromium CSS filter: blur(Npx) passes N directly as Gaussian sigma, whereas Compose Modifier.blur scales radius by ~0.57735.
internal fun handoffBackdropBlurSigmaPx(
    isPosterBlur: Boolean,
    density: Float,
    playerZoom: Float,
): Float = (if (isPosterBlur) 24f else 8f) * density * playerZoom

internal data class PlayerHandoffArtwork(
    val title: String,
    val backdropUri: String? = null,
    val logoCandidates: List<String> = emptyList(),
    val backdropCandidates: List<String> = listOfNotNull(backdropUri),
) {
    companion object {
        private fun normalizeMediaUrl(
            url: String,
            provider: com.lagradost.cloudstream3.MainAPI?,
        ): String = when {
            url.startsWith("//") -> "https:$url"
            url.startsWith("file:/") || url.startsWith("data:image/") -> url
            else -> provider?.fixUrlNull(url) ?: url
        }

        private fun resolveProvider(video: VideoLaunchData): com.lagradost.cloudstream3.MainAPI? =
            video.loadResponse?.apiName?.let(APIHolder::getApiFromNameNull)
                ?: APIHolder.getApiFromNameNull(video.history.apiName)

        fun backdropCandidatesFor(video: VideoLaunchData): List<String> {
            val provider = resolveProvider(video)
            val episodePoster = video.history.episodeId?.let { epId ->
                video.episodes.find { it.data == epId }?.posterUrl
            }
            val urls = listOfNotNull(
                video.enrichedBackdropUrl,
                video.loadResponse?.backgroundPosterUrl,
                episodePoster,
                video.loadResponse?.posterUrl,
                video.history.posterUrl,
            )
                .filter(String::isNotBlank)
                .map { normalizeMediaUrl(it, provider) }
                .distinct()
            val cached = urls.mapNotNull { url ->
                ImageUtils.getCachedDiskFileUri(url, isBackdrop = true)?.takeIf { it.startsWith("file:/") }
            }
            return (cached + urls).distinct()
        }

        fun from(video: VideoLaunchData): PlayerHandoffArtwork {
            val backdrops = backdropCandidatesFor(video)
            return PlayerHandoffArtwork(
                title = video.history.showName.ifBlank { video.title.orEmpty() },
                backdropUri = backdrops.firstOrNull(),
                logoCandidates = logoCandidatesFor(video),
                backdropCandidates = backdrops,
            )
        }

        fun logoCandidatesFor(video: VideoLaunchData): List<String> {
            val urls = logoSourcesFor(video)
            val cached = urls.mapNotNull { url ->
                ImageUtils.getCachedDiskFileUri(url)?.takeIf { it.startsWith("file:/") }
            }
            return (cached + urls).distinct()
        }

        fun logoSourcesFor(video: VideoLaunchData): List<String> {
            val provider = resolveProvider(video)
            return listOfNotNull(video.enrichedLogoUrl, video.loadResponse?.logoUrl)
                .filter(String::isNotBlank)
                .map { normalizeMediaUrl(it, provider) }
                .flatMap { ImageUtils.logoCandidatesFor(it) }
                .distinct()
        }
    }
}

@Composable
internal fun RetainedBrowsingLayer(covered: Boolean, content: @Composable () -> Unit) {
    // Keep painters and scroll state alive without drawing the covered screen.
    Box(Modifier.fillMaxSize().drawWithContent {
        if (covered) drawRect(Color.Black) else drawContent()
    }) {
        content()
    }
}

@Composable
internal fun BoxScope.PlayerHandoffOverlay(
    artwork: PlayerHandoffArtwork?,
    preparing: Boolean,
    playerVisible: Boolean,
    playerZoom: Float = 1f,
    returnCoverDrawn: CompletableDeferred<Unit>? = null,
    showNativeReturnCover: Boolean = false,
    onEntranceFinished: () -> Unit = {},
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalPlatformContext.current),
) {
    val opacity = remember { Animatable(0f) }
    val isFading by remember { derivedStateOf { opacity.value > 0f } }
    if (artwork == null || (!preparing && !playerVisible && returnCoverDrawn == null && !isFading)) return
    val context = LocalPlatformContext.current
    val owner = LocalComposeWindow.current
    val useNativeShield = owner != null && System.getProperty("os.name").startsWith("Windows")
    val holdNativeShield = useNativeShield && returnCoverDrawn != null
    val nativeShield = remember(holdNativeShield, owner) { arrayOfNulls<JWindow>(1) }
    DisposableEffect(nativeShield) {
        onDispose { nativeShield[0]?.dispose() }
    }
    val returnLayer = rememberGraphicsLayer()
    val recordReturnArtwork = useNativeShield && showNativeReturnCover
    val artworkRecorded = remember(returnCoverDrawn) { CompletableDeferred<Unit>() }
    LaunchedEffect(recordReturnArtwork, returnCoverDrawn) {
        if (recordReturnArtwork && returnCoverDrawn != null) {
            artworkRecorded.await()
            val bitmap = returnLayer.toImageBitmap()
            val image = withContext(Dispatchers.Default) {
                BufferedImage(bitmap.width, bitmap.height, BufferedImage.TYPE_INT_RGB).apply {
                    bitmap.readPixels((raster.dataBuffer as java.awt.image.DataBufferInt).data)
                }
            }
            nativeShield[0] = DesktopPlayerShield.show(owner, image)
            returnCoverDrawn.complete(Unit)
        }
    }
    val brand by key(artwork.logoCandidates) {
        produceState<HandoffLogo>(HandoffLogo.Loading, imageLoader) {
            for (uri in artwork.logoCandidates) {
                val request = ImageRequest.Builder(context).data(artworkModel(uri))
                    .size(760, 248).scale(Scale.FIT).crossfade(false).build()
                // Use the same per-candidate deadline as decodeProbingImage in the player.
                val result = withTimeoutOrNull(900) { imageLoader.execute(request) }
                if (result is SuccessResult) {
                    value = HandoffLogo.Ready(result.image)
                    return@produceState
                }
            }
            value = HandoffLogo.Missing
        }
    }
    val backdropCandidates = artwork.backdropCandidates
    val backdropState by key(backdropCandidates) {
        produceState<HandoffBackdrop>(
            if (backdropCandidates.isEmpty()) HandoffBackdrop.None else HandoffBackdrop.Loading,
            imageLoader,
        ) {
            if (backdropCandidates.isEmpty()) {
                value = HandoffBackdrop.None
                return@produceState
            }
            val ordered = backdropCandidates.sortedBy { if (it.startsWith("file:/")) 0 else 1 }
            for (uri in ordered) {
                val request = ImageRequest.Builder(context).data(artworkModel(uri))
                    .size(Size.ORIGINAL).scale(Scale.FIT).crossfade(false).build()
                val result = withTimeoutOrNull(if (uri.startsWith("file:/")) 450 else 900) { imageLoader.execute(request) }
                if (result is SuccessResult) {
                    value = HandoffBackdrop.Ready(result.image)
                    return@produceState
                }
            }
            value = HandoffBackdrop.None
        }
    }
    val artworkSettled = brand != HandoffLogo.Loading && backdropState != HandoffBackdrop.Loading
    LaunchedEffect(artwork, preparing, playerVisible, artworkSettled, returnCoverDrawn) {
        when {
            playerVisible || returnCoverDrawn != null -> opacity.snapTo(1f)
            preparing && artworkSettled -> {
                opacity.animateTo(1f, tween(300))
                onEntranceFinished()
            }
            preparing -> Unit
            else -> opacity.animateTo(0f, tween(280))
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().graphicsLayer {
            alpha = when {
                returnCoverDrawn != null && !playerVisible -> 1f
                playerVisible -> 0f
                else -> opacity.value
            }
        }.clipToBounds().then(
            if (returnCoverDrawn == null || playerVisible) Modifier else Modifier.drawWithContent {
                if (recordReturnArtwork) {
                    returnLayer.record { this@drawWithContent.drawContent() }
                    drawLayer(returnLayer)
                    artworkRecorded.complete(Unit)
                } else {
                    drawContent()
                    returnCoverDrawn.complete(Unit)
                }
            },
        ),
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val viewportPxW = with(density) { maxWidth.toPx() }
        val viewportPxH = with(density) { maxHeight.toPx() }

        Box(
            Modifier.fillMaxSize().drawBehind {
                val center = Offset(size.width * 0.5f, size.height * 0.45f)
                val radius = hypot(size.width * 0.5f, size.height * 0.55f).coerceAtLeast(1f)
                drawRect(
                    brush = Brush.radialGradient(
                        0.0f to Color(0xFF242424),
                        0.65f to Color(0xFF101010),
                        1.0f to Color(0xFF080808),
                        center = center,
                        radius = radius,
                    ),
                )
            },
        )
        val readyBackdrop = backdropState as? HandoffBackdrop.Ready
        if (readyBackdrop != null) {
            val backdropPainter = remember(readyBackdrop.image, context) {
                readyBackdrop.image.asPainter(context, FilterQuality.High)
            }
            val isPosterBlur = isPosterBlurForViewport(
                imageWidth = readyBackdrop.image.width.toFloat(),
                imageHeight = readyBackdrop.image.height.toFloat(),
                viewportWidthPx = viewportPxW,
                viewportHeightPx = viewportPxH,
                density = density.density,
                playerZoom = playerZoom,
            )
            val posterBrightnessFilter = remember(isPosterBlur) {
                if (isPosterBlur) {
                    ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(0.8f, 0.8f, 0.8f, 1f) })
                } else {
                    null
                }
            }
            val blurSigmaPx = handoffBackdropBlurSigmaPx(
                isPosterBlur = isPosterBlur,
                density = density.density,
                playerZoom = playerZoom,
            )
            val backdropBlurEffect = remember(blurSigmaPx) {
                if (blurSigmaPx > 0f) {
                    ImageFilter.makeBlur(
                        blurSigmaPx,
                        blurSigmaPx,
                        org.jetbrains.skia.FilterTileMode.CLAMP,
                    ).asComposeRenderEffect()
                } else {
                    null
                }
            }
            Image(
                painter = backdropPainter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = posterBrightnessFilter,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(if (isPosterBlur) 1.18f else 1.08f)
                    .graphicsLayer {
                        renderEffect = backdropBlurEffect
                        clip = true
                    },
            )
            // Match #linkProbingGradient in player.css: linear scrim under a radial center-spotlight vignette.
            Box(
                Modifier.fillMaxSize().drawBehind {
                    drawRect(
                        brush = Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.35f),
                            0.40f to Color.Black.copy(alpha = 0.20f),
                            1.0f to Color.Black.copy(alpha = 0.60f),
                        ),
                    )
                    val center = Offset(size.width * 0.5f, size.height * 0.45f)
                    val radius = hypot(size.width * 0.5f, size.height * 0.55f).coerceAtLeast(1f)
                    drawRect(
                        brush = Brush.radialGradient(
                            0.0f to Color.Black.copy(alpha = 0.15f),
                            0.65f to Color.Black.copy(alpha = 0.50f),
                            1.0f to Color.Black.copy(alpha = 0.78f),
                            center = center,
                            radius = radius,
                        ),
                    )
                },
            )
        }
        // Match #linkProbingOverlay { padding: 0 24px }, #linkProbingContent { max-width: 680px }, and .probing-title-slot in player.css.
        val logoWidth = (maxWidth - 48.dp * playerZoom).coerceIn(0.dp, 380.dp * playerZoom)
        val logoHeight = (maxHeight * 0.13f).coerceIn(64.dp * playerZoom, 124.dp * playerZoom)
        val cssFontScale = (playerZoom / density.fontScale.coerceAtLeast(0.5f))
        val title: @Composable () -> Unit = {
            Box(
                modifier = Modifier
                    .padding(horizontal = 24.dp * playerZoom)
                    .widthIn(max = 680.dp * playerZoom)
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = logoHeight),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = artwork.title,
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = (32f * cssFontScale).sp,
                    letterSpacing = (-0.5f * cssFontScale).sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        when (val logo = brand) {
            HandoffLogo.Loading -> Unit
            HandoffLogo.Missing -> title()
            is HandoffLogo.Ready -> {
                val painter = remember(logo.image, context) { logo.image.asPainter(context, FilterQuality.High) }
                val pixelScale = density.density * playerZoom
                val shadow = remember(pixelScale) {
                    // CSS drop-shadow(0 4px 20px rgba(0,0,0,0.9)) maps blur radius 20px to Gaussian sigma 10px.
                    ImageFilter.makeDropShadow(0f, 4f * pixelScale, 10f * pixelScale, 10f * pixelScale, 0xE6000000.toInt())
                        .asComposeRenderEffect()
                }
                // Three standard deviations of transparent margin keep the shadow outside the logo bounds.
                Box(Modifier.size(logoWidth + 128.dp * playerZoom, logoHeight + 128.dp * playerZoom)
                    .graphicsLayer { renderEffect = shadow }, contentAlignment = Alignment.Center) {
                    Image(painter, artwork.title, Modifier.size(logoWidth, logoHeight), contentScale = ContentScale.Fit)
                }
            }
        }
        if (preparing) {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                        }
                    }
                },
            )
        }
    }
}

private sealed interface HandoffLogo {
    data object Loading : HandoffLogo
    data object Missing : HandoffLogo
    data class Ready(val image: coil3.Image) : HandoffLogo
}

private sealed interface HandoffBackdrop {
    data object Loading : HandoffBackdrop
    data object None : HandoffBackdrop
    data class Ready(val image: coil3.Image) : HandoffBackdrop
}
