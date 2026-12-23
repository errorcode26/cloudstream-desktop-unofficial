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
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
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
import com.lagradost.cloudstream3.desktop.platform.DesktopPlatformWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import java.awt.AlphaComposite
import java.awt.Font
import java.awt.Graphics2D
import java.awt.LinearGradientPaint
import java.awt.MultipleGradientPaint
import java.awt.RadialGradientPaint
import java.awt.RenderingHints
import java.awt.geom.Point2D
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.awt.Window
import javax.imageio.ImageIO
import javax.swing.RootPaneContainer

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
    bakedBackdropState: HandoffBackdropState = HandoffBackdropState.Fallback,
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
    val useNativeShield = owner != null && DesktopPlatformWindow.backend.supportsOverlayShield
    val holdNativeShield = useNativeShield && returnCoverDrawn != null
    val nativeShield = remember(holdNativeShield, owner) { arrayOfNulls<Window>(1) }
    DisposableEffect(nativeShield) {
        onDispose { nativeShield[0]?.dispose() }
    }
    val recordReturnArtwork = useNativeShield && showNativeReturnCover
    val artworkRecorded = remember(returnCoverDrawn) { CompletableDeferred<Unit>() }
    val density = LocalDensity.current
    val backdropCandidates = artwork.backdropCandidates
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
    val needsFallbackBackdrop = bakedBackdropState is HandoffBackdropState.Fallback && backdropCandidates.isNotEmpty()
    val backdropState by key(backdropCandidates, needsFallbackBackdrop) {
        produceState<HandoffBackdrop>(
            if (needsFallbackBackdrop) HandoffBackdrop.Loading else HandoffBackdrop.None,
            imageLoader,
        ) {
            if (!needsFallbackBackdrop) {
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
    val currentBakedBackdrop by rememberUpdatedState((bakedBackdropState as? HandoffBackdropState.Baked)?.backdrop)
    val currentBackdrop by rememberUpdatedState((backdropState as? HandoffBackdrop.Ready)?.image)
    val currentLogo by rememberUpdatedState((brand as? HandoffLogo.Ready)?.image)
    val currentHoldNativeShield by rememberUpdatedState(holdNativeShield)
    LaunchedEffect(recordReturnArtwork, returnCoverDrawn) {
        if (recordReturnArtwork && returnCoverDrawn != null) {
            artworkRecorded.await()
            val contentPane = (owner as? RootPaneContainer)?.contentPane ?: owner
            val transform = contentPane.graphicsConfiguration?.defaultTransform
            val scaleX = transform?.scaleX?.takeIf { it > 0.0 } ?: density.density.toDouble()
            val scaleY = transform?.scaleY?.takeIf { it > 0.0 } ?: density.density.toDouble()
            val width = (contentPane.width * scaleX).roundToInt()
            val height = (contentPane.height * scaleY).roundToInt()
            if (width > 0 && height > 0) {
                // Render shield offscreen in Java2D rather than GraphicsLayer.toImageBitmap()
                // to avoid Skiko RenderNode_nDrawInto access violations on blurred layers.
                val image = withContext(Dispatchers.Default) {
                    renderHandoffShieldImage(
                        width = width,
                        height = height,
                        title = artwork.title,
                        backdropImage = currentBackdrop,
                        bakedBackdropImage = currentBakedBackdrop?.awtImage,
                        logoImage = currentLogo,
                        density = density.density,
                        fontScale = density.fontScale,
                        playerZoom = playerZoom,
                    )
                }
                val shield = DesktopPlatformWindow.backend.showOverlayShield(owner, image)
                if (shield != null) {
                    if (currentHoldNativeShield) {
                        nativeShield[0] = shield
                    } else {
                        shield.dispose()
                    }
                }
            }
            returnCoverDrawn.complete(Unit)
        }
    }
    val artworkSettled = brand != HandoffLogo.Loading &&
        bakedBackdropState != HandoffBackdropState.Loading &&
        backdropState != HandoffBackdrop.Loading
    LaunchedEffect(artwork, preparing, playerVisible, artworkSettled, returnCoverDrawn) {
        when {
            playerVisible || returnCoverDrawn != null -> opacity.snapTo(1f)
            preparing && artworkSettled -> {
                opacity.animateTo(1f, tween(360))
                onEntranceFinished()
            }
            preparing -> Unit
            else -> opacity.animateTo(0f, tween(340))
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
                drawContent()
                if (recordReturnArtwork) {
                    artworkRecorded.complete(Unit)
                } else {
                    returnCoverDrawn.complete(Unit)
                }
            },
        ),
        contentAlignment = Alignment.Center,
    ) {
        val viewportPxW = with(density) { maxWidth.toPx() }
        val viewportPxH = with(density) { maxHeight.toPx() }

        val readyBaked = (bakedBackdropState as? HandoffBackdropState.Baked)?.backdrop
        if (readyBaked != null) {
            Image(
                bitmap = readyBaked.composeBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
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
                Box(Modifier.size(logoWidth, logoHeight), contentAlignment = Alignment.Center) {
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

private fun coil3.Image.toAwtBufferedImage(): BufferedImage? = runCatching {
    val bmp = (this as? coil3.BitmapImage)?.bitmap ?: return null
    val w = bmp.width
    val h = bmp.height
    if (w <= 0 || h <= 0) return null
    val bytes = bmp.readPixels(
        org.jetbrains.skia.ImageInfo(
            w,
            h,
            org.jetbrains.skia.ColorType.BGRA_8888,
            org.jetbrains.skia.ColorAlphaType.UNPREMUL,
        ),
        w * 4,
    ) ?: return null
    val argb = IntArray(w * h)
    ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(argb)
    BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply {
        setRGB(0, 0, w, h, argb, 0, w)
    }
}.getOrNull()

internal data class BakedHandoffBackdrop(
    val awtImage: BufferedImage,
    val composeBitmap: ImageBitmap,
    val file: File,
    val fileUri: String,
)

internal sealed interface HandoffBackdropState {
    data object Loading : HandoffBackdropState
    data class Baked(val backdrop: BakedHandoffBackdrop) : HandoffBackdropState
    data object Fallback : HandoffBackdropState
}

internal suspend fun bakeHandoffBackdrop(
    context: coil3.PlatformContext,
    imageLoader: ImageLoader,
    backdropCandidates: List<String>,
    widthPx: Int,
    heightPx: Int,
    density: Float,
    playerZoom: Float,
): BakedHandoffBackdrop? {
    val w = widthPx.takeIf { it > 0 } ?: 1280
    val h = heightPx.takeIf { it > 0 } ?: 720
    val ordered = backdropCandidates.sortedBy { if (it.startsWith("file:/")) 0 else 1 }
    var rawBackdrop: BufferedImage? = null
    for (uri in ordered) {
        val request = ImageRequest.Builder(context).data(artworkModel(uri))
            .size(Size.ORIGINAL).scale(Scale.FIT).crossfade(false).build()
        val result = withTimeoutOrNull(if (uri.startsWith("file:/")) 450 else 900) { imageLoader.execute(request) }
        if (result is SuccessResult) {
            rawBackdrop = result.image.toAwtBufferedImage()
            if (rawBackdrop != null) break
        }
    }
    val awtImage = withContext(Dispatchers.Default) {
        renderBakedBackdropImage(
            width = w,
            height = h,
            rawBackdrop = rawBackdrop,
            density = density,
            playerZoom = playerZoom,
        )
    }
    val composeBitmap = awtImage.toComposeImageBitmap()
    val file = withContext(Dispatchers.IO) {
        val directory = File(System.getProperty("java.io.tmpdir"), "CloudStreamWebView2")
        directory.mkdirs()
        File.createTempFile("cloudstream_handoff_", ".png", directory).also { outFile ->
            try {
                outFile.deleteOnExit()
                ImageIO.write(awtImage, "png", outFile)
            } catch (t: Throwable) {
                outFile.delete()
                throw t
            }
        }
    }
    return BakedHandoffBackdrop(
        awtImage = awtImage,
        composeBitmap = composeBitmap,
        file = file,
        fileUri = file.toPath().toUri().toString(),
    )
}

internal fun renderBakedBackdropImage(
    width: Int,
    height: Int,
    rawBackdrop: BufferedImage?,
    density: Float,
    playerZoom: Float,
): BufferedImage {
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    val baseBufferScale = min(1f, 960f / w.toFloat())
    val bgW = (w * baseBufferScale).roundToInt().coerceAtLeast(1)
    val bgH = (h * baseBufferScale).roundToInt().coerceAtLeast(1)
    val bgBuffer = BufferedImage(bgW, bgH, BufferedImage.TYPE_INT_RGB)
    val bgG = bgBuffer.createGraphics()
    try {
        bgG.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        bgG.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)

        val bgCenterX = bgW * 0.5f
        val bgCenterY = bgH * 0.45f
        val bgRadius = hypot(bgW * 0.5f, bgH * 0.55f).coerceAtLeast(1f)
        bgG.paint = RadialGradientPaint(
            Point2D.Float(bgCenterX, bgCenterY),
            bgRadius,
            floatArrayOf(0.0f, 0.65f, 1.0f),
            arrayOf(java.awt.Color(0x24, 0x24, 0x24), java.awt.Color(0x10, 0x10, 0x10), java.awt.Color(0x08, 0x08, 0x08)),
        )
        bgG.fillRect(0, 0, bgW, bgH)

        if (rawBackdrop != null) {
            val isPosterBlur = isPosterBlurForViewport(
                imageWidth = rawBackdrop.width.toFloat(),
                imageHeight = rawBackdrop.height.toFloat(),
                viewportWidthPx = w.toFloat(),
                viewportHeightPx = h.toFloat(),
                density = density,
                playerZoom = playerZoom,
            )
            val sigma = handoffBackdropBlurSigmaPx(isPosterBlur, density, playerZoom)
            val zoom = if (isPosterBlur) 1.18f else 1.08f
            val cropScale = max(bgW.toFloat() / rawBackdrop.width, bgH.toFloat() / rawBackdrop.height) * zoom
            val drawW = (rawBackdrop.width * cropScale).roundToInt().coerceAtLeast(1)
            val drawH = (rawBackdrop.height * cropScale).roundToInt().coerceAtLeast(1)
            val drawX = (bgW - drawW) / 2
            val drawY = (bgH - drawH) / 2

            val blurSource = BufferedImage(bgW, bgH, BufferedImage.TYPE_INT_RGB)
            val sg = blurSource.createGraphics()
            try {
                sg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                sg.drawImage(rawBackdrop, drawX, drawY, drawW, drawH, null)
            } finally {
                sg.dispose()
            }
            val blurRadius = (sigma * baseBufferScale).roundToInt().coerceIn(0, 48)
            if (blurRadius > 0) {
                boxBlurInPlace(blurSource, blurRadius)
            }
            if (isPosterBlur) {
                scaleBrightnessInPlace(blurSource, 0.8f)
            }
            bgG.drawImage(blurSource, 0, 0, bgW, bgH, null)

            bgG.paint = LinearGradientPaint(
                0f, 0f, 0f, bgH.toFloat(),
                floatArrayOf(0.0f, 0.40f, 1.0f),
                arrayOf(
                    java.awt.Color(0, 0, 0, (0.35f * 255f).roundToInt()),
                    java.awt.Color(0, 0, 0, (0.20f * 255f).roundToInt()),
                    java.awt.Color(0, 0, 0, (0.60f * 255f).roundToInt()),
                ),
            )
            bgG.fillRect(0, 0, bgW, bgH)
            bgG.paint = RadialGradientPaint(
                Point2D.Float(bgCenterX, bgCenterY),
                bgRadius,
                floatArrayOf(0.0f, 0.65f, 1.0f),
                arrayOf(
                    java.awt.Color(0, 0, 0, (0.15f * 255f).roundToInt()),
                    java.awt.Color(0, 0, 0, (0.50f * 255f).roundToInt()),
                    java.awt.Color(0, 0, 0, (0.78f * 255f).roundToInt()),
                ),
                MultipleGradientPaint.CycleMethod.NO_CYCLE,
            )
            bgG.fillRect(0, 0, bgW, bgH)
        }
    } finally {
        bgG.dispose()
    }
    return bgBuffer
}

internal fun renderHandoffShieldImage(
    width: Int,
    height: Int,
    title: String,
    backdropImage: coil3.Image?,
    bakedBackdropImage: BufferedImage? = null,
    logoImage: coil3.Image?,
    density: Float,
    fontScale: Float,
    playerZoom: Float,
): BufferedImage {
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
    val g = out.createGraphics()
    try {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

        val bgBuffer = bakedBackdropImage ?: renderBakedBackdropImage(
            width = w,
            height = h,
            rawBackdrop = backdropImage?.toAwtBufferedImage(),
            density = density,
            playerZoom = playerZoom,
        )
        drawCoverImage(g, bgBuffer, w, h)

        val effectiveZoom = playerZoom * density
        val maxLogoW = (w - 48f * effectiveZoom).coerceIn(0f, 380f * effectiveZoom)
        val maxLogoH = (h * 0.13f).coerceIn(64f * effectiveZoom, 124f * effectiveZoom)
        val rawLogo = logoImage?.toAwtBufferedImage()
        if (rawLogo != null && maxLogoW > 0f && maxLogoH > 0f) {
            val fit = min(maxLogoW / rawLogo.width, maxLogoH / rawLogo.height)
            val lw = (rawLogo.width * fit).roundToInt().coerceAtLeast(1)
            val lh = (rawLogo.height * fit).roundToInt().coerceAtLeast(1)
            g.composite = AlphaComposite.SrcOver
            g.drawImage(rawLogo, (w - lw) / 2, (h - lh) / 2, lw, lh, null)
        } else if (title.isNotBlank()) {
            val fontSizePx = (32f * (playerZoom / fontScale.coerceAtLeast(0.5f)) * density).roundToInt().coerceIn(14, 72)
            g.font = Font(Font.SANS_SERIF, Font.BOLD, fontSizePx)
            g.color = java.awt.Color.WHITE
            val fm = g.fontMetrics
            val maxTextW = min((680f * effectiveZoom).roundToInt(), (w - 48f * effectiveZoom).roundToInt()).coerceAtLeast(120)
            drawCenteredWrappedText(g, title, w / 2, h / 2, maxTextW, fm.height)
        }
    } finally {
        g.dispose()
    }
    return out
}

private fun drawCenteredWrappedText(
    g: Graphics2D,
    text: String,
    centerX: Int,
    centerY: Int,
    maxWidthPx: Int,
    lineHeight: Int,
) {
    val fm = g.fontMetrics
    val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val lines = mutableListOf<String>()
    var current = StringBuilder()
    for (word in words) {
        val candidate = if (current.isEmpty()) word else "$current $word"
        if (fm.stringWidth(candidate) <= maxWidthPx || current.isEmpty()) {
            current = StringBuilder(candidate)
        } else {
            lines.add(current.toString())
            current = StringBuilder(word)
        }
    }
    if (current.isNotEmpty()) lines.add(current.toString())
    val totalHeight = lines.size * lineHeight
    var y = centerY - totalHeight / 2 + fm.ascent
    for (line in lines) {
        val x = centerX - fm.stringWidth(line) / 2
        g.drawString(line, x, y)
        y += lineHeight
    }
}

private fun boxBlurInPlace(image: BufferedImage, radius: Int) {
    val w = image.width
    val h = image.height
    if (w <= 1 || h <= 1 || radius <= 0) return
    val src = IntArray(w * h)
    val tmp = IntArray(w * h)
    image.getRGB(0, 0, w, h, src, 0, w)
    val div = radius * 2 + 1
    repeat(3) {
        for (y in 0 until h) {
            val rowOff = y * w
            var sr = 0; var sg = 0; var sb = 0
            for (k in -radius..radius) {
                val p = src[rowOff + k.coerceIn(0, w - 1)]
                sr += (p ushr 16) and 0xFF
                sg += (p ushr 8) and 0xFF
                sb += p and 0xFF
            }
            for (x in 0 until w) {
                tmp[rowOff + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val addIdx = rowOff + (x + radius + 1).coerceAtMost(w - 1)
                val subIdx = rowOff + (x - radius).coerceAtLeast(0)
                val addP = src[addIdx]
                val subP = src[subIdx]
                sr += ((addP ushr 16) and 0xFF) - ((subP ushr 16) and 0xFF)
                sg += ((addP ushr 8) and 0xFF) - ((subP ushr 8) and 0xFF)
                sb += (addP and 0xFF) - (subP and 0xFF)
            }
        }
        for (x in 0 until w) {
            var sr = 0; var sg = 0; var sb = 0
            for (k in -radius..radius) {
                val p = tmp[k.coerceIn(0, h - 1) * w + x]
                sr += (p ushr 16) and 0xFF
                sg += (p ushr 8) and 0xFF
                sb += p and 0xFF
            }
            for (y in 0 until h) {
                src[y * w + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val addIdx = (y + radius + 1).coerceAtMost(h - 1) * w + x
                val subIdx = (y - radius).coerceAtLeast(0) * w + x
                val addP = tmp[addIdx]
                val subP = tmp[subIdx]
                sr += ((addP ushr 16) and 0xFF) - ((subP ushr 16) and 0xFF)
                sg += ((addP ushr 8) and 0xFF) - ((subP ushr 8) and 0xFF)
                sb += (addP and 0xFF) - (subP and 0xFF)
            }
        }
    }
    image.setRGB(0, 0, w, h, src, 0, w)
}

private fun scaleBrightnessInPlace(image: BufferedImage, factor: Float) {
    val w = image.width
    val h = image.height
    if (w <= 0 || h <= 0) return
    val pixels = IntArray(w * h)
    image.getRGB(0, 0, w, h, pixels, 0, w)
    for (idx in pixels.indices) {
        val p = pixels[idx]
        val r = (((p ushr 16) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        val g = (((p ushr 8) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        val b = ((p and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        pixels[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    image.setRGB(0, 0, w, h, pixels, 0, w)
}

private fun drawCoverImage(g: Graphics2D, image: BufferedImage, targetW: Int, targetH: Int) {
    if (image.width <= 0 || image.height <= 0 || targetW <= 0 || targetH <= 0) return
    val scale = max(targetW.toFloat() / image.width, targetH.toFloat() / image.height)
    val drawW = (image.width * scale).roundToInt().coerceAtLeast(1)
    val drawH = (image.height * scale).roundToInt().coerceAtLeast(1)
    val drawX = (targetW - drawW) / 2
    val drawY = (targetH - drawH) / 2
    g.drawImage(image, drawX, drawY, drawW, drawH, null)
}
