package com.lagradost.cloudstream3.desktop.player.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.desktop.player.QualityDataHelper
import com.lagradost.cloudstream3.desktop.ui.DesktopDimens
import com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlin.math.PI
import kotlin.math.sin

@Composable
internal fun ComposePlayerProbingOverlay(
    visible: Boolean,
    title: String,
    subtitle: String,
    backdropUrl: String?,
    logoUrl: String?,
    statusText: String,
    links: List<ExtractorLink>,
    currentLinkIndex: Int,
    failedLinks: Map<Int, String>,
    isScraping: Boolean,
    isExhausted: Boolean,
    exhaustionReason: String?,
    exhaustionDiagnostics: String?,
    onBack: () -> Unit,
    onRetry: (() -> Unit)?,
    onSkipScraping: (() -> Unit)?,
    onSelectLink: (String) -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(340)) + scaleOut(targetScale = 1.045f, animationSpec = tween(340)),
    ) {
        var detailsExpanded by remember { mutableStateOf(false) }
        var logoFailed by remember(logoUrl) { mutableStateOf(false) }
        val accent = MaterialTheme.colorScheme.primary
        val heroEntrance = remember { Animatable(0f) }
        val metaEntrance = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            heroEntrance.animateTo(
                targetValue = 1f,
                animationSpec = tween(420, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)),
            )
        }
        LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(80)
            metaEntrance.animateTo(
                targetValue = 1f,
                animationSpec = tween(380, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)),
            )
        }
        val kenBurns = rememberInfiniteTransition(label = "probingBackdrop")
        val backdropScale by kenBurns.animateFloat(
            initialValue = 1.04f,
            targetValue = 1.09f,
            animationSpec = infiniteRepeatable(
                animation = tween(14_000, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "kenBurnsScale",
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .background(Color(0xFF0E1016)),
        ) {
            if (!backdropUrl.isNullOrBlank()) {
                AsyncImage(
                    model = backdropUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val s = if (isExhausted) 1.05f else backdropScale
                            scaleX = s
                            scaleY = s
                        }
                        .blur(14.dp),
                    alpha = 0.84f,
                )
            }

            // Balanced cinema scrim — keeps artwork colors vibrant while framing text cleanly
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color(0x4D080A0F),
                            0.45f to Color(0x33080A0F),
                            1f to Color(0x8F080A0F),
                        ),
                    )
                    .background(
                        Brush.radialGradient(
                            0f to Color(0x1F080A0F),
                            0.60f to Color(0x4D080A0F),
                            1f to Color(0x99080A0F),
                        ),
                    ),
            )

            // Soft center glow cushion behind hero title/logo so text pops without darkening the whole frame
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(width = 620.dp, height = 280.dp)
                    .background(
                        Brush.radialGradient(
                            0f to Color(0x52080A0F),
                            0.65f to Color(0x1E080A0F),
                            1f to Color.Transparent,
                        ),
                    ),
            )

            // Frameless back button matching .probing-top-back-btn
            PlayerHudIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                shape = RoundedCornerShape(12.dp),
                frameless = true,
                size = 42.dp,
                iconSize = 24.dp,
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(
                        horizontal = DesktopDimens.TopChromeHorizontalPadding,
                        vertical = DesktopDimens.TopChromeTopPadding,
                    ),
            )

            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Hero logo or title (staggered lift + subtle scale-in)
                Box(
                    modifier = Modifier.graphicsLayer {
                        val h = heroEntrance.value
                        alpha = h
                        translationY = (1f - h) * 18.dp.toPx()
                        val s = 0.94f + 0.06f * h
                        scaleX = s
                        scaleY = s
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    if (!logoUrl.isNullOrBlank() && !logoFailed) {
                        AsyncImage(
                            model = logoUrl,
                            contentDescription = title,
                            contentScale = ContentScale.Fit,
                            onError = { logoFailed = true },
                            modifier = Modifier.heightIn(max = 116.dp).widthIn(max = 440.dp),
                        )
                    } else {
                        Text(
                            text = title.ifBlank { "Loading…" },
                            color = Color.White,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Column(
                    modifier = Modifier.graphicsLayer {
                        val m = metaEntrance.value
                        alpha = m
                        translationY = (1f - m) * 12.dp.toPx()
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {

                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.height(6.dp))

                // Silk wave progress bar (matches player.css .probing-wave-bar)
                val progressFraction = when {
                    isExhausted -> 1f
                    links.isEmpty() -> 0.22f
                    currentLinkIndex >= 0 -> ((currentLinkIndex + 1f) / (links.size.coerceAtLeast(1) + 1f)).coerceIn(0.25f, 0.92f)
                    else -> 0.4f
                }
                ProbingSilkWaveBar(
                    progress = progressFraction,
                    isExhausted = isExhausted,
                    modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth().height(28.dp),
                )

                Text(
                    text = if (isExhausted) (exhaustionReason?.ifBlank { "No playable sources found." } ?: "No playable sources found.") else statusText,
                    color = if (isExhausted) Color(0xFFFCA5A5) else Color.White.copy(alpha = 0.86f),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = if (isExhausted) 4 else 1,
                    overflow = TextOverflow.Ellipsis,
                )

                ProbingStatusMetaRow(
                    sourcesCount = links.size,
                    detailsExpanded = detailsExpanded,
                    onToggleDetails = { detailsExpanded = !detailsExpanded },
                )

                // Expandable Source Details list
                AnimatedVisibility(visible = detailsExpanded) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(ComposePlayerTokens.SurfacePopover)
                            .border(1.dp, ComposePlayerTokens.BorderDefault, RoundedCornerShape(14.dp))
                            .padding(8.dp),
                    ) {
                        if (links.isEmpty()) {
                            Text(
                                text = "Finding sources…",
                                color = Color.White.copy(alpha = 0.6f),
                                fontSize = 12.5.sp,
                                modifier = Modifier.align(Alignment.Center).padding(20.dp),
                            )
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                itemsIndexed(links) { idx, item ->
                                    val failedMsg = failedLinks[idx]
                                    val active = idx == currentLinkIndex
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (active) accent.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.03f))
                                            .clickable { onSelectLink(item.url) }
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text = item.name,
                                            color = if (failedMsg != null) Color.White.copy(alpha = 0.45f) else Color.White,
                                            fontSize = 12.5.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (item.quality > 0) {
                                            Text(
                                                text = QualityDataHelper.formatQuality(item.quality),
                                                color = Color.White.copy(alpha = 0.72f),
                                                fontSize = 11.sp,
                                            )
                                        }
                                        Text(
                                            text = when {
                                                failedMsg != null -> "FAILED"
                                                active -> "ACTIVE"
                                                else -> "READY"
                                            },
                                            color = when {
                                                failedMsg != null -> Color(0xFFF87171)
                                                active -> accent
                                                else -> Color(0xFF34D399)
                                            },
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Action buttons
                if (isScraping && links.isNotEmpty() && onSkipScraping != null && !isExhausted) {
                    PlayerGlassPill(
                        label = "Skip Loading",
                        leadingIcon = Icons.Default.SkipNext,
                        shape = RoundedCornerShape(12.dp),
                        onClick = onSkipScraping,
                    )
                }

                if (isExhausted) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onRetry != null) {
                            PlayerGlassPill(
                                label = "Retry",
                                leadingIcon = Icons.Default.Refresh,
                                active = true,
                                shape = RoundedCornerShape(12.dp),
                                onClick = onRetry,
                            )
                        }
                        PlayerGlassPill(
                            label = "Choose Server",
                            leadingIcon = Icons.Default.Storage,
                            shape = RoundedCornerShape(12.dp),
                            onClick = { detailsExpanded = true },
                        )
                        if (!exhaustionDiagnostics.isNullOrBlank()) {
                            PlayerGlassPill(
                                label = "Copy Diagnostics",
                                leadingIcon = Icons.Default.ContentCopy,
                                shape = RoundedCornerShape(12.dp),
                                onClick = { ExternalLinkHandler.copyToClipboard(exhaustionDiagnostics) },
                            )
                        }
                        PlayerGlassPill(
                            label = "Back",
                            leadingIcon = Icons.AutoMirrored.Filled.ArrowBack,
                            shape = RoundedCornerShape(12.dp),
                            onClick = onBack,
                        )
                    }
                }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ProbingStatusMetaRow(
    sourcesCount: Int,
    detailsExpanded: Boolean,
    onToggleDetails: () -> Unit,
) {
    var detailsHovered by remember { mutableStateOf(false) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sourcesCount > 0) {
            Text(
                text = "$sourcesCount ${if (sourcesCount == 1) "source" else "sources"}",
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Box(
                modifier = Modifier
                    .size(3.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color.White.copy(alpha = 0.55f)),
            )
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(if (detailsHovered || detailsExpanded) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                .onPointerEvent(PointerEventType.Enter) { detailsHovered = true }
                .onPointerEvent(PointerEventType.Exit) { detailsHovered = false }
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(onClick = onToggleDetails)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Source details",
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Icon(
                imageVector = if (detailsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.84f),
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun ProbingSilkWaveBar(
    progress: Float,
    isExhausted: Boolean,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "silkWave")
    val phaseA by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1900, easing = LinearEasing), RepeatMode.Restart),
        label = "waveA",
    )
    val phaseB by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2900, easing = LinearEasing), RepeatMode.Restart),
        label = "waveB",
    )
    val activeColorA = if (isExhausted) Color(0xD9EF4444) else Color(0xF0FFFFFF)
    val activeColorB = if (isExhausted) Color(0x59EF4444) else Color(0x5CFFFFFF)

    // Offscreen compositing so DstIn masks feather both outer edges and the progress tip cleanly (no hard cut, no dot).
    Canvas(
        modifier = modifier.graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
        },
    ) {
        val w = size.width
        val h = size.height
        val cy = h / 2f
        val steps = 96
        val pA = if (isExhausted) 0f else phaseA
        val pB = if (isExhausted) 0f else phaseB
        val fillEnd = w * progress.coerceIn(0.10f, 1f)

        // Match player.html gentle wavelengths (~45px & ~60px on a 340px viewport)
        fun buildWave(amp: Float, wavelengthPx: Float, phase: Float): Path = Path().apply {
            for (i in 0..steps) {
                val x = (i.toFloat() / steps) * w
                val y = cy + amp * sin((x / wavelengthPx) * 2f * PI.toFloat() + phase)
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
        }

        val waveA = buildWave(amp = h * 0.25f, wavelengthPx = 45.dp.toPx(), phase = pA)
        val waveB = buildWave(amp = h * 0.18f, wavelengthPx = 60.dp.toPx(), phase = pB)
        val baseStrokeA = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val baseStrokeB = Stroke(width = 0.85.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val activeStrokeA = Stroke(width = 1.35.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val activeStrokeB = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

        // 1. Draw base dim waves across full width
        drawPath(waveA, color = Color.White.copy(alpha = 0.16f), style = baseStrokeA)
        drawPath(waveB, color = Color.White.copy(alpha = 0.08f), style = baseStrokeB)

        // 2. Draw active bright waves using a smooth horizontal gradient alpha brush (soft trailing fade, no hard cut)
        val tailStart = ((fillEnd - 22.dp.toPx()) / w).coerceIn(0f, 1f)
        val tailEnd = (fillEnd / w).coerceIn(tailStart + 0.001f, 1f)
        val fadeBrushA = Brush.horizontalGradient(
            0f to activeColorA,
            tailStart to activeColorA,
            tailEnd to Color.Transparent,
            1f to Color.Transparent,
            startX = 0f,
            endX = w,
        )
        val fadeBrushB = Brush.horizontalGradient(
            0f to activeColorB,
            tailStart to activeColorB,
            tailEnd to Color.Transparent,
            1f to Color.Transparent,
            startX = 0f,
            endX = w,
        )
        drawPath(waveA, brush = fadeBrushA, style = activeStrokeA)
        drawPath(waveB, brush = fadeBrushB, style = activeStrokeB)

        // 3. Soft outer edge feathering mask matching .probing-wave-bar (transparent 0% -> #000 7% -> #000 93% -> transparent 100%)
        drawRect(
            brush = Brush.horizontalGradient(
                0f to Color.Transparent,
                0.07f to Color.Black,
                0.93f to Color.Black,
                1f to Color.Transparent,
                startX = 0f,
                endX = w,
            ),
            size = Size(w, h),
            blendMode = BlendMode.DstIn,
        )
    }
}
