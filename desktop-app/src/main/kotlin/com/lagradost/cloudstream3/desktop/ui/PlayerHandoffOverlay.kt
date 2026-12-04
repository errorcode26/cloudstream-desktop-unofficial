package com.lagradost.cloudstream3.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import coil3.compose.AsyncImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.asPainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.crossfade
import coil3.size.Scale
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CompletableDeferred
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.fixUrlNull
import org.jetbrains.skia.ImageFilter
import com.lagradost.cloudstream3.desktop.utils.ImageUtils
import com.lagradost.cloudstream3.desktop.player.DesktopPlayerShield
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import javax.swing.JWindow

private fun artworkModel(uri: String): Any =
    if (uri.startsWith("file:/")) runCatching { File(URI(uri)) }.getOrNull() ?: uri else uri

internal data class PlayerHandoffArtwork(val title: String, val backdropUri: String?, val logoCandidates: List<String> = emptyList()) {
    companion object {
        fun from(video: VideoLaunchData): PlayerHandoffArtwork {
            val backdrop = sequenceOf(
                video.enrichedBackdropUrl,
                video.loadResponse?.backgroundPosterUrl,
                video.loadResponse?.posterUrl,
                video.history.posterUrl,
            ).filterNotNull().filter(String::isNotBlank).distinct().firstNotNullOfOrNull { url ->
                val normalized = if (url.startsWith("//")) "https:$url" else url
                ImageUtils.getCachedDiskFileUri(normalized, isBackdrop = true)
                    ?.takeIf { it.startsWith("file:/") }
            }
            return PlayerHandoffArtwork(video.history.showName.ifBlank { video.title.orEmpty() }, backdrop, logoCandidatesFor(video))
        }

        fun logoCandidatesFor(video: VideoLaunchData): List<String> {
            val urls = logoSourcesFor(video)
            val cached = urls.mapNotNull { url ->
                ImageUtils.getCachedDiskFileUri(url)?.takeIf { it.startsWith("file:/") }
            }
            return (cached + urls).distinct()
        }

        fun logoSourcesFor(video: VideoLaunchData): List<String> {
            val provider = video.loadResponse?.apiName?.let(APIHolder::getApiFromNameNull)
                ?: APIHolder.getApiFromNameNull(video.history.apiName)
            return listOfNotNull(video.enrichedLogoUrl, video.loadResponse?.logoUrl)
                .filter(String::isNotBlank)
                .map { url ->
                    when {
                        url.startsWith("//") -> "https:$url"
                        url.startsWith("file:/") || url.startsWith("data:image/") -> url
                        else -> provider?.fixUrlNull(url) ?: url
                    }
                }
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
    val logoSettled = brand != HandoffLogo.Loading
    LaunchedEffect(artwork, preparing, playerVisible, logoSettled, returnCoverDrawn) {
        when {
            playerVisible || returnCoverDrawn != null -> opacity.snapTo(1f)
            preparing && logoSettled -> {
                opacity.animateTo(1f, tween(300))
                onEntranceFinished()
            }
            preparing -> Unit
            else -> opacity.animateTo(0f, tween(280))
        }
    }

    val backdrop = remember(context, artwork.backdropUri) {
        artwork.backdropUri?.let { ImageRequest.Builder(context).data(artworkModel(it)).size(960, 540).crossfade(false).build() }
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().graphicsLayer {
            alpha = when {
                returnCoverDrawn != null -> 1f
                playerVisible -> 0f
                else -> opacity.value
            }
        }.clipToBounds().then(
            if (returnCoverDrawn == null) Modifier else Modifier.drawWithContent {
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
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(
            0f to Color(0xFF242424), 0.65f to Color(0xFF101010), 1f to Color(0xFF080808),
        )))
        if (backdrop != null) {
            AsyncImage(
                model = backdrop,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().scale(1.10f).blur(12.dp),
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                listOf(Color.Black.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.40f), Color.Black.copy(alpha = 0.75f)),
            )))
        }
        val title: @Composable () -> Unit = {
            Text(
                text = artwork.title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 32.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(0.9f),
            )
        }
        // Match the CSS title slot and drop-shadow in player.css at the WebView's zoom.
        val logoWidth = (maxWidth - 48.dp * playerZoom).coerceIn(0.dp, 380.dp * playerZoom)
        val logoHeight = (maxHeight * 0.13f).coerceIn(64.dp * playerZoom, 124.dp * playerZoom)
        when (val logo = brand) {
            HandoffLogo.Loading -> Unit
            HandoffLogo.Missing -> title()
            is HandoffLogo.Ready -> {
                val painter = remember(logo.image, context) { logo.image.asPainter(context, FilterQuality.High) }
                val pixelScale = LocalDensity.current.density * playerZoom
                val shadow = remember(pixelScale) {
                    ImageFilter.makeDropShadow(0f, 4f * pixelScale, 20f * pixelScale, 20f * pixelScale, 0xE6000000.toInt())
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
