package com.lagradost.cloudstream3.desktop.player.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image as ComposeImage
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.desktop.player.PlayerConfig
import com.lagradost.cloudstream3.desktop.player.QualityDataHelper
import com.lagradost.cloudstream3.desktop.player.skip.SkipInterval
import com.lagradost.cloudstream3.desktop.ui.DesktopDimens
import com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState
import com.lagradost.cloudstream3.utils.ExtractorLink
import dev.chrisbanes.haze.HazeState
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val CLOCK_FMT = DateTimeFormatter.ofPattern("HH:mm")
private val DATE_META_TAG_REGEX = Regex("""\|\|DATE:(.*?)\|\|""", RegexOption.IGNORE_CASE)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ComposePlayerTopBar(
    visible: Boolean,
    hazeState: HazeState,
    title: String,
    activeLink: ExtractorLink?,
    sourceBadgeText: String,
    showClock: Boolean,
    showEndTime: Boolean,
    showServerQuality: Boolean,
    positionMs: Long,
    durationMs: Long,
    nextEpisode: Episode?,
    activePanel: ActivePlayerPanel,
    btnShape: Shape,
    onBack: () -> Unit,
    onOpenQuality: () -> Unit,
    onOpenAudioSubs: () -> Unit,
    onNextEpisode: (() -> Unit)?,
) {
    var clockText by remember { mutableStateOf(LocalTime.now().format(CLOCK_FMT)) }
    LaunchedEffect(showClock, showEndTime) {
        if (!showClock && !showEndTime) return@LaunchedEffect
        while (true) {
            clockText = LocalTime.now().format(CLOCK_FMT)
            kotlinx.coroutines.delay(15_000)
        }
    }
    val endsAtText = remember(clockText, positionMs, durationMs) {
        if (durationMs <= 0L || positionMs >= durationMs) "" else {
            val remSec = ((durationMs - positionMs) / 1000L).coerceAtLeast(0L)
            LocalTime.now().plusSeconds(remSec).format(CLOCK_FMT)
        }
    }
    var hoverNextEpBtn by remember { mutableStateOf(false) }
    var hoverNextEpCard by remember { mutableStateOf(false) }
    val showNextEpPreview = hoverNextEpBtn || hoverNextEpCard

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically { -16 } + fadeIn(),
        exit = slideOutVertically { -16 } + fadeOut(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to Color(0xD1000000),
                        0.5f to Color(0x70000000),
                        0.82f to Color(0x1F000000),
                        1f to Color.Transparent,
                    ),
                )
                .padding(
                    start = DesktopDimens.TopChromeHorizontalPadding,
                    end = DesktopDimens.TopChromeHorizontalPadding,
                    top = DesktopDimens.TopChromeTopPadding,
                    bottom = 44.dp,
                ),
        ) {
            // Left: frameless back button + title + active server/quality subtitle
            Row(
                modifier = Modifier.align(Alignment.TopStart).widthIn(max = 540.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PlayerHudIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    shape = btnShape,
                    frameless = true,
                    size = 42.dp,
                    iconSize = 24.dp,
                    onClick = onBack,
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (showServerQuality && sourceBadgeText.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                Icons.Default.Storage,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.62f),
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = sourceBadgeText,
                                color = Color.White.copy(alpha = 0.68f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Center: frameless Clock | Ends at readout
            if (showClock || (showEndTime && endsAtText.isNotBlank())) {
                Row(
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (showClock) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Schedule, contentDescription = null, tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(14.dp))
                            Text(clockText, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (showClock && showEndTime && endsAtText.isNotBlank()) {
                        Box(Modifier.width(1.dp).height(14.dp).background(Color.White.copy(alpha = 0.16f)))
                    }
                    if (showEndTime && endsAtText.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("ENDS AT", color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                            Text(endsAtText, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // Right: topMediaPillGroup (Quality [Auto], Audio & Subtitles, Next Episode)
            Box(modifier = Modifier.align(Alignment.TopEnd)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val qualityLabel = activeLink?.quality
                        ?.takeIf { it > 0 }
                        ?.let { QualityDataHelper.formatQuality(it) }
                        ?.takeUnless { it.equals("Unknown", ignoreCase = true) }
                        ?: "Auto"
                    PlayerGlassPill(
                        label = "Quality",
                        badgeText = qualityLabel,
                        leadingIcon = Icons.Default.PlayCircleOutline,
                        active = activePanel == ActivePlayerPanel.QUALITY_SERVER,
                        frameless = true,
                        shape = btnShape,
                        onClick = onOpenQuality,
                    )
                    PlayerGlassPill(
                        label = "Audio & Subtitles",
                        leadingIcon = Icons.Default.ClosedCaption,
                        active = activePanel == ActivePlayerPanel.AUDIO_SUBS || activePanel == ActivePlayerPanel.SUBTITLE_APPEARANCE,
                        frameless = true,
                        shape = btnShape,
                        onClick = onOpenAudioSubs,
                    )
                    if (nextEpisode != null && onNextEpisode != null) {
                        Box(
                            modifier = Modifier
                                .onPointerEvent(PointerEventType.Enter) { hoverNextEpBtn = true }
                                .onPointerEvent(PointerEventType.Exit) { hoverNextEpBtn = false },
                        ) {
                            PlayerGlassPill(
                                label = "Next Episode",
                                leadingIcon = Icons.Default.SkipNext,
                                frameless = true,
                                shape = btnShape,
                                onClick = onNextEpisode,
                            )
                        }
                    }
                }
            }
        }
        // Floating Next Episode Hover Preview Card — placed outside the top bar Box so it never gets clipped or shifts top buttons.
        if (nextEpisode != null && onNextEpisode != null) {
            AnimatedVisibility(
                visible = visible && showNextEpPreview,
                enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { 8 },
                exit = fadeOut(tween(140)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        top = DesktopDimens.TopChromeTopPadding + 38.dp,
                        end = DesktopDimens.TopChromeHorizontalPadding,
                    ),
            ) {
                val rawDesc = nextEpisode.description.orEmpty()
                val dateStr = remember(rawDesc) {
                    DATE_META_TAG_REGEX.find(rawDesc)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                }
                val cleanDesc = remember(rawDesc) {
                    rawDesc.replace(DATE_META_TAG_REGEX, "").trim()
                }
                val metaLine = buildString {
                    append("S${nextEpisode.season ?: 1} E${nextEpisode.episode ?: "?"}")
                    if (dateStr.isNotBlank()) append("  •  $dateStr")
                    nextEpisode.runTime?.takeIf { it > 0 }?.let { append("  •  $it min") }
                }
                // Hover bridge padding so moving cursor from button down to card stays open seamlessly
                Box(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .onPointerEvent(PointerEventType.Enter) { hoverNextEpCard = true }
                        .onPointerEvent(PointerEventType.Exit) { hoverNextEpCard = false },
                ) {
                    Row(
                        modifier = Modifier
                            .width(460.dp)
                            .playerGlass(hazeState, RoundedCornerShape(12.dp), panel = true)
                            .border(
                                1.dp,
                                if (hoverNextEpCard) ComposePlayerTokens.BorderStrong else ComposePlayerTokens.BorderDefault,
                                RoundedCornerShape(12.dp),
                            )
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(onClick = onNextEpisode)
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 168.dp, height = 95.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF0D0E10))
                                .border(
                                    1.dp,
                                    if (hoverNextEpCard) Color.White.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.14f),
                                    RoundedCornerShape(8.dp),
                                ),
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.28f),
                                modifier = Modifier.align(Alignment.Center).size(26.dp),
                            )
                            if (!nextEpisode.posterUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = nextEpisode.posterUrl,
                                    contentDescription = nextEpisode.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            0.5f to Color.Transparent,
                                            1f to Color(0xAA000000),
                                        ),
                                    ),
                            )
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(start = 7.dp, bottom = 6.dp)
                                    .size(14.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = nextEpisode.name?.takeIf(String::isNotBlank) ?: "Episode ${nextEpisode.episode ?: ""}",
                                color = Color.White,
                                fontSize = 15.sp,
                                lineHeight = 19.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = metaLine,
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (cleanDesc.isNotBlank()) {
                                Text(
                                    text = cleanDesc,
                                    color = Color.White.copy(alpha = 0.62f),
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ComposePlayerBottomBar(
    visible: Boolean,
    hazeState: HazeState,
    playerTheme: String = "modern_default",
    positionMs: Long,
    durationMs: Long,
    bufferMs: Long,
    isPaused: Boolean,
    isMuted: Boolean,
    volume: Float,
    maxVolume: Float = 100f,
    isLive: Boolean,
    playbackSpeed: Float,
    activeAspectLabel: String,
    episodesCount: Int,
    chapters: List<PlayerState.Chapter>,
    skipIntervals: List<SkipInterval>,
    activePanel: ActivePlayerPanel,
    btnShape: Shape,
    trickplayBitmap: ImageBitmap?,
    hoverFraction: Float?,
    isDraggingSeek: Boolean,
    dragSeekFraction: Float,
    onHoverFractionChange: (Float?) -> Unit,
    onSeekStart: (Float) -> Unit,
    onSeekDrag: (Float) -> Unit,
    onSeekEnd: () -> Unit,
    onSeekTap: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onSeekRelative: (Long) -> Unit,
    onToggleMute: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onJumpLive: () -> Unit,
    onTogglePanel: (ActivePlayerPanel) -> Unit,
    onToggleFullscreen: () -> Unit,
    isPipMode: Boolean = false,
    onTogglePip: (() -> Unit)? = null,
    onControlsHeightChanged: (Int) -> Unit = {},
) {
    val accent = MaterialTheme.colorScheme.primary
    val isHorizon = playerTheme == "horizon_cinema"
    val effectivePos = if (isDraggingSeek && durationMs > 0L) (dragSeekFraction * durationMs).toLong() else positionMs.coerceIn(0L, durationMs.coerceAtLeast(1L))
    val progressFraction = if (durationMs > 0L) (effectivePos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val bufferFraction = if (durationMs > 0L) (bufferMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    var seekBarWidthPx by remember { mutableFloatStateOf(1f) }
    var seekBarOffsetXPx by remember { mutableFloatStateOf(0f) }
    var tooltipAreaWidthPx by remember { mutableFloatStateOf(1f) }
    val density = LocalDensity.current
    val seekMs = PlayerConfig.getSeekDurationSeconds() * 1000L

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically { 16 } + fadeIn(),
        exit = slideOutVertically { 16 } + fadeOut(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.42f to Color(if (isHorizon) 0x47000000 else 0x7A000000),
                        1f to Color(if (isHorizon) 0xB8000000 else 0xE0000000),
                    ),
                )
                .padding(
                    start = DesktopDimens.TopChromeHorizontalPadding,
                    end = DesktopDimens.TopChromeHorizontalPadding,
                    top = if (isHorizon) 32.dp else 36.dp,
                    bottom = if (isHorizon) 20.dp else 18.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(if (isHorizon) 10.dp else 6.dp),
        ) {
            // Hover Trickplay Thumbnail Card + Tooltip
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { tooltipAreaWidthPx = it.width.toFloat().coerceAtLeast(1f) },
            ) {
                val hFrac = hoverFraction
                if (hFrac != null && durationMs > 0L && !isLive) {
                    val tipW = with(density) { 168.dp.toPx() }
                    val anchorX = (if (isHorizon) seekBarOffsetXPx else 0f) + hFrac * seekBarWidthPx
                    val offsetDp = with(density) {
                        (anchorX - tipW / 2f).coerceIn(0f, (tooltipAreaWidthPx - tipW).coerceAtLeast(0f)).toDp()
                    }
                    Column(
                        modifier = Modifier
                            .offset(x = offsetDp)
                            .padding(bottom = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (trickplayBitmap != null) {
                            Box(
                                modifier = Modifier
                                    .size(width = 168.dp, height = 94.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF0A0B0F))
                                    .border(1.dp, ComposePlayerTokens.BorderStrong, RoundedCornerShape(10.dp)),
                            ) {
                                ComposeImage(
                                    bitmap = trickplayBitmap,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xEA101218))
                                .border(1.dp, ComposePlayerTokens.BorderDefault, RoundedCornerShape(999.dp))
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = formatPlayerTime((hFrac * durationMs).toLong()),
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            // Controls Dock Container (measured separately from trickplay hover tooltip for dynamic subtitle lift)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { if (it.height > 0) onControlsHeightChanged(it.height) },
                verticalArrangement = Arrangement.spacedBy(if (isHorizon) 10.dp else 6.dp),
            ) {
            // Seekbar Row (Standard: full-width | Horizon Cinema: elapsed — seekbar — duration)
            val seekbarContent: @Composable (Modifier) -> Unit = { seekModifier ->
                Box(
                    modifier = seekModifier
                        .height(22.dp)
                        .onSizeChanged { seekBarWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                        .onPointerEvent(PointerEventType.Move) { ev ->
                            val x = ev.changes.firstOrNull()?.position?.x ?: return@onPointerEvent
                            onHoverFractionChange((x / seekBarWidthPx).coerceIn(0f, 1f))
                        }
                        .onPointerEvent(PointerEventType.Exit) { onHoverFractionChange(null) }
                        .pointerInput(durationMs) {
                            detectTapGestures { offset ->
                                if (durationMs > 0L) {
                                    val f = (offset.x / seekBarWidthPx).coerceIn(0f, 1f)
                                    onSeekTap((f * durationMs).toLong())
                                }
                            }
                        }
                        .pointerInput(durationMs) {
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    onSeekStart((offset.x / seekBarWidthPx).coerceIn(0f, 1f))
                                },
                                onDragEnd = onSeekEnd,
                                onDragCancel = onSeekEnd,
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    val f = (change.position.x / seekBarWidthPx).coerceIn(0f, 1f)
                                    onSeekDrag(f)
                                    onHoverFractionChange(f)
                                },
                            )
                        },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Canvas(modifier = Modifier.fillMaxWidth().height(18.dp)) {
                        val cy = size.height / 2f
                        val trackH = if (hoverFraction != null || isDraggingSeek) 6f else 4f
                        drawLine(Color.White.copy(alpha = 0.22f), Offset(0f, cy), Offset(size.width, cy), strokeWidth = trackH, cap = StrokeCap.Round)
                        if (bufferFraction > 0f) {
                            drawLine(Color.White.copy(alpha = 0.36f), Offset(0f, cy), Offset(size.width * bufferFraction, cy), strokeWidth = trackH, cap = StrokeCap.Round)
                        }
                        val hF = hoverFraction
                        if (hF != null) {
                            drawLine(Color.White.copy(alpha = 0.32f), Offset(0f, cy), Offset(size.width * hF, cy), strokeWidth = trackH, cap = StrokeCap.Round)
                        }
                        // Skip interval highlights
                        if (durationMs > 0L) {
                            skipIntervals.forEach { inv ->
                                val sx = (inv.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) * size.width
                                val ex = (inv.endMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) * size.width
                                drawLine(Color(0xFFFACC15).copy(alpha = 0.72f), Offset(sx, cy), Offset(ex, cy), strokeWidth = trackH)
                            }
                            chapters.forEach { ch ->
                                val cx = (ch.timeMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) * size.width
                                drawLine(Color.Black.copy(alpha = 0.85f), Offset(cx, cy - trackH), Offset(cx, cy + trackH), strokeWidth = 2f)
                            }
                        }
                        drawLine(accent, Offset(0f, cy), Offset(size.width * progressFraction, cy), strokeWidth = trackH, cap = StrokeCap.Round)
                        val thumbR = if (hoverFraction != null || isDraggingSeek) 8f else 6f
                        drawCircle(accent, radius = thumbR, center = Offset(size.width * progressFraction, cy))
                    }
                }
            }

            if (isHorizon) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = formatPlayerTime(effectivePos),
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.widthIn(min = 44.dp),
                    )
                    seekbarContent(
                        Modifier
                            .weight(1f)
                            .onPlaced { seekBarOffsetXPx = it.positionInParent().x },
                    )
                    Text(
                        text = formatPlayerTime(durationMs),
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(min = 44.dp),
                    )
                }
            } else {
                seekbarContent(Modifier.fillMaxWidth())
            }

            val rightUtilityCluster: @Composable () -> Unit = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isHorizon) 6.dp else 4.dp),
                ) {
                    if (episodesCount > 1) {
                        PlayerGlassPill(
                            label = "Episodes",
                            leadingIcon = Icons.Default.VideoLibrary,
                            active = activePanel == ActivePlayerPanel.EPISODES,
                            frameless = true,
                            shape = btnShape,
                            onClick = { onTogglePanel(ActivePlayerPanel.EPISODES) },
                        )
                        Box(Modifier.padding(horizontal = 6.dp).width(1.dp).height(22.dp).background(Color.White.copy(alpha = 0.16f)))
                    }
                    if (chapters.isNotEmpty()) {
                        PlayerHudIconButton(
                            icon = Icons.Default.Bookmarks,
                            contentDescription = "Chapters",
                            shape = btnShape,
                            frameless = true,
                            active = activePanel == ActivePlayerPanel.CHAPTERS,
                            onClick = { onTogglePanel(ActivePlayerPanel.CHAPTERS) },
                        )
                    }
                    PlayerHudIconButton(
                        icon = Icons.Default.Speed,
                        contentDescription = "Speed",
                        shape = btnShape,
                        frameless = true,
                        active = activePanel == ActivePlayerPanel.SPEED,
                        badgeText = if (abs(playbackSpeed - 1.0f) >= 0.01f) "${playbackSpeed}x" else null,
                        onClick = { onTogglePanel(ActivePlayerPanel.SPEED) },
                    )
                    PlayerHudIconButton(
                        icon = Icons.Default.AspectRatio,
                        contentDescription = "Aspect & Zoom",
                        shape = btnShape,
                        frameless = true,
                        active = activePanel == ActivePlayerPanel.ASPECT,
                        badgeText = activeAspectLabel.takeIf { it != "Fit" },
                        onClick = { onTogglePanel(ActivePlayerPanel.ASPECT) },
                    )
                    PlayerHudIconButton(
                        icon = Icons.Default.Settings,
                        contentDescription = "Settings",
                        shape = btnShape,
                        frameless = true,
                        active = activePanel == ActivePlayerPanel.SETTINGS,
                        onClick = { onTogglePanel(ActivePlayerPanel.SETTINGS) },
                    )
                    if (onTogglePip != null) {
                        PlayerHudIconButton(
                            icon = Icons.Default.PictureInPictureAlt,
                            contentDescription = if (isPipMode) "Exit Picture-in-Picture" else "Picture-in-Picture",
                            shape = btnShape,
                            frameless = true,
                            active = isPipMode,
                            onClick = onTogglePip,
                        )
                    }
                    PlayerHudIconButton(
                        icon = Icons.Default.Fullscreen,
                        contentDescription = "Fullscreen",
                        shape = btnShape,
                        frameless = true,
                        onClick = onToggleFullscreen,
                    )
                }
            }

            val liveBadge: @Composable () -> Unit = {
                if (isLive) {
                    Row(
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .clip(CircleShape)
                            .background(Color(0x33EF4444))
                            .border(1.dp, Color(0xAAEF4444), CircleShape)
                            .clickable(onClick = onJumpLive)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFFEF4444)))
                        Text("LIVE", color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (isHorizon) {
                // Horizon Cinema: Volume left, centered [Rewind][Play/Pause][Forward] cockpit, utilities right
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val keepVolumeOpen = maxWidth >= 760.dp
                    Row(
                        modifier = Modifier.align(Alignment.CenterStart),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        VolumeControlCluster(
                            volume = volume,
                            maxVolume = maxVolume,
                            isMuted = isMuted,
                            btnShape = btnShape,
                            alwaysExpanded = keepVolumeOpen,
                            onToggleMute = onToggleMute,
                            onVolumeChange = onVolumeChange,
                        )
                        liveBadge()
                    }
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PlayerHudIconButton(
                            icon = Icons.Default.Replay10,
                            contentDescription = "Rewind",
                            shape = btnShape,
                            frameless = true,
                            size = 40.dp,
                            iconSize = 23.dp,
                            onClick = { onSeekRelative(-seekMs) },
                        )
                        PlayerHudIconButton(
                            icon = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = "Play/Pause",
                            shape = btnShape,
                            frameless = true,
                            size = 48.dp,
                            iconSize = 32.dp,
                            onClick = onTogglePlay,
                        )
                        PlayerHudIconButton(
                            icon = Icons.Default.Forward10,
                            contentDescription = "Forward",
                            shape = btnShape,
                            frameless = true,
                            size = 40.dp,
                            iconSize = 23.dp,
                            onClick = { onSeekRelative(seekMs) },
                        )
                    }
                    Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                        rightUtilityCluster()
                    }
                }
            } else {
                // Standard (modern_default): Frameless left-aligned controls row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PlayerHudIconButton(
                        icon = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = "Play/Pause",
                        shape = btnShape,
                        frameless = true,
                        size = 48.dp,
                        iconSize = 32.dp,
                        onClick = onTogglePlay,
                    )
                    PlayerHudIconButton(
                        icon = Icons.Default.Replay10,
                        contentDescription = "Rewind",
                        shape = btnShape,
                        frameless = true,
                        size = 40.dp,
                        iconSize = 23.dp,
                        onClick = { onSeekRelative(-seekMs) },
                    )
                    PlayerHudIconButton(
                        icon = Icons.Default.Forward10,
                        contentDescription = "Forward",
                        shape = btnShape,
                        frameless = true,
                        size = 40.dp,
                        iconSize = 23.dp,
                        onClick = { onSeekRelative(seekMs) },
                    )
                    VolumeControlCluster(
                        volume = volume,
                        maxVolume = maxVolume,
                        isMuted = isMuted,
                        btnShape = btnShape,
                        onToggleMute = onToggleMute,
                        onVolumeChange = onVolumeChange,
                    )
                    liveBadge()
                    Text(
                        text = "${formatPlayerTime(effectivePos)} / ${formatPlayerTime(durationMs)}",
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    rightUtilityCluster()
                }
            }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun VolumeControlCluster(
    volume: Float,
    maxVolume: Float,
    isMuted: Boolean,
    btnShape: Shape,
    alwaysExpanded: Boolean = false,
    onToggleMute: () -> Unit,
    onVolumeChange: (Float) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    var isHoveredGroup by remember { mutableStateOf(false) }
    var isHoveredTrack by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    val safeMax = maxVolume.coerceAtLeast(100f)
    val displayVol = if (isMuted) 0f else volume.coerceIn(0f, safeMax)
    val fraction = (displayVol / safeMax).coerceIn(0f, 1f)
    val expanded = alwaysExpanded || isHoveredGroup || isDragging
    val sliderWidth by animateDpAsState(
        targetValue = if (expanded) 104.dp else 0.dp,
        animationSpec = tween(durationMillis = 210),
        label = "volumeSliderWidth",
    )
    val sliderAlpha by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "volumeSliderAlpha",
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (isHoveredTrack || isDragging) 1.28f else 1f,
        animationSpec = tween(durationMillis = 140),
        label = "volumeThumbScale",
    )
    val trackHeightDp by animateDpAsState(
        targetValue = if (isHoveredTrack || isDragging) 6.dp else 4.dp,
        animationSpec = tween(durationMillis = 140),
        label = "volumeTrackHeight",
    )

    val volIcon = when {
        isMuted || volume <= 0f -> Icons.AutoMirrored.Filled.VolumeOff
        volume < 33f -> Icons.AutoMirrored.Filled.VolumeMute
        volume < 66f -> Icons.AutoMirrored.Filled.VolumeDown
        else -> Icons.AutoMirrored.Filled.VolumeUp
    }

    val currentOnVolumeChange by rememberUpdatedState(onVolumeChange)
    val currentSafeMax by rememberUpdatedState(safeMax)

    fun updateFromX(rawX: Float) {
        val pad = 8f
        val usable = (trackWidthPx - pad * 2f).coerceAtLeast(1f)
        val frac = ((rawX - pad) / usable).coerceIn(0f, 1f)
        currentOnVolumeChange((frac * currentSafeMax).toInt().toFloat())
    }

    Row(
        modifier = Modifier
            .onPointerEvent(PointerEventType.Enter) { isHoveredGroup = true }
            .onPointerEvent(PointerEventType.Exit) { isHoveredGroup = false },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerHudIconButton(
            icon = volIcon,
            contentDescription = if (isMuted) "Unmute" else "Mute",
            shape = btnShape,
            frameless = true,
            size = 40.dp,
            iconSize = 22.dp,
            onClick = onToggleMute,
        )
        Box(
            modifier = Modifier
                .width(sliderWidth)
                .height(32.dp)
                .alpha(sliderAlpha)
                .padding(start = if (sliderWidth > 2.dp) 2.dp else 0.dp, end = if (sliderWidth > 2.dp) 4.dp else 0.dp)
                .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerHoverIcon(PointerIcon.Hand)
                .onPointerEvent(PointerEventType.Enter) { isHoveredTrack = true }
                .onPointerEvent(PointerEventType.Exit) { isHoveredTrack = false }
                .pointerInput(Unit) {
                    detectTapGestures { offset -> updateFromX(offset.x) }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            updateFromX(offset.x)
                        },
                        onDragEnd = { isDragging = false },
                        onDragCancel = { isDragging = false },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            updateFromX(change.position.x)
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            if (sliderWidth > 12.dp) {
                val trackH = with(LocalDensity.current) { trackHeightDp.toPx() }
                Canvas(modifier = Modifier.fillMaxWidth().height(24.dp)) {
                    val pad = 8f
                    val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                    val cy = size.height / 2f
                    val activeX = pad + usable * fraction
                    // Inactive track
                    drawLine(
                        color = Color.White.copy(alpha = 0.22f),
                        start = Offset(pad, cy),
                        end = Offset(size.width - pad, cy),
                        strokeWidth = trackH,
                        cap = StrokeCap.Round,
                    )
                    // Active accent fill
                    if (fraction > 0f) {
                        drawLine(
                            color = accent,
                            start = Offset(pad, cy),
                            end = Offset(activeX, cy),
                            strokeWidth = trackH,
                            cap = StrokeCap.Round,
                        )
                    }
                    // Subtle thumb shadow + crisp white circle
                    val baseR = 6.dp.toPx() * thumbScale
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.55f),
                        radius = baseR + 1.5f,
                        center = Offset(activeX, cy + 1f),
                    )
                    drawCircle(
                        color = Color.White,
                        radius = baseR,
                        center = Offset(activeX, cy),
                    )
                }
            }
        }
    }
}

@Composable
internal fun VolumeOsdPill(
    visible: Boolean,
    volume: Float,
    maxVolume: Float = 100f,
    isMuted: Boolean,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
) {
    val safeMax = maxVolume.coerceAtLeast(100f)
    val volIcon = when {
        isMuted || volume <= 0f -> Icons.AutoMirrored.Filled.VolumeOff
        volume < 33f -> Icons.AutoMirrored.Filled.VolumeMute
        volume < 66f -> Icons.AutoMirrored.Filled.VolumeDown
        else -> Icons.AutoMirrored.Filled.VolumeUp
    }
    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        Row(
            modifier = Modifier
                .playerGlass(hazeState, RoundedCornerShape(999.dp))
                .background(Color(0xD8101218), RoundedCornerShape(999.dp))
                .padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = volIcon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(19.dp),
            )
            Box(Modifier.width(100.dp).height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))) {
                val frac = if (isMuted) 0f else (volume / safeMax).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
            }
            Text(
                text = if (isMuted) "Muted" else "${volume.toInt()}%",
                color = Color.White,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.widthIn(min = 42.dp),
            )
        }
    }
}

/**
 * Compact floating Picture-in-Picture overlay for the Linux Compose GL player.
 * Supports screen-space drag-to-move (works even without GTK/WebKit booted),
 * click to play/pause, double-click to restore, hover controls, and slim scrub bar.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ComposePlayerPipOverlay(
    title: String,
    window: java.awt.Window?,
    hazeState: HazeState,
    positionMs: Long,
    durationMs: Long,
    isPaused: Boolean,
    onTogglePlay: () -> Unit,
    onSeekRelative: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onExitPip: () -> Unit,
    onClose: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    var isHovered by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var seekBarWidthPx by remember { mutableFloatStateOf(1f) }

    val showOverlay = isHovered || isPaused || isScrubbing
    val effectivePos = if (isScrubbing && durationMs > 0L) {
        (scrubFraction * durationMs).toLong()
    } else {
        positionMs.coerceIn(0L, durationMs.coerceAtLeast(1L))
    }
    val progressFraction = if (durationMs > 0L) {
        (effectivePos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val remainingMs = (durationMs - effectivePos).coerceAtLeast(0L)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .border(1.dp, Color.White.copy(alpha = 0.16f))
            .onPointerEvent(PointerEventType.Enter) { isHovered = true }
            .onPointerEvent(PointerEventType.Exit) { isHovered = false }
            .pointerInput(window) {
                var startPointerX = 0
                var startPointerY = 0
                var startWinX = 0
                var startWinY = 0
                detectDragGestures(
                    onDragStart = {
                        val w = window ?: return@detectDragGestures
                        runCatching {
                            val pt = java.awt.MouseInfo.getPointerInfo().location
                            startPointerX = pt.x
                            startPointerY = pt.y
                            startWinX = w.x
                            startWinY = w.y
                        }
                    },
                    onDrag = { change, _ ->
                        val w = window ?: return@detectDragGestures
                        change.consume()
                        runCatching {
                            val pt = java.awt.MouseInfo.getPointerInfo().location
                            w.setLocation(
                                startWinX + (pt.x - startPointerX),
                                startWinY + (pt.y - startPointerY),
                            )
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTogglePlay() },
                    onDoubleTap = { onExitPip() },
                )
            },
    ) {
        AnimatedVisibility(
            visible = showOverlay,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(200)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top scrim + compact title + Expand / Close
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xC8000000), Color.Transparent),
                            ),
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlayerHudIconButton(
                            icon = Icons.Default.OpenInFull,
                            contentDescription = "Return to Full Player",
                            shape = RoundedCornerShape(8.dp),
                            size = 28.dp,
                            iconSize = 15.dp,
                            onClick = onExitPip,
                        )
                        PlayerHudIconButton(
                            icon = Icons.Default.Close,
                            contentDescription = "Close Player",
                            shape = RoundedCornerShape(8.dp),
                            size = 28.dp,
                            iconSize = 15.dp,
                            onClick = onClose,
                        )
                    }
                }

                // Center compact transport controls
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .playerGlass(hazeState, RoundedCornerShape(999.dp))
                        .background(Color(0x880B0D12), RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PlayerHudIconButton(
                        icon = Icons.Default.Replay10,
                        contentDescription = "Rewind 10s",
                        shape = CircleShape,
                        frameless = true,
                        size = 32.dp,
                        iconSize = 19.dp,
                        onClick = { onSeekRelative(-10_000L) },
                    )
                    PlayerHudIconButton(
                        icon = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = "Play/Pause",
                        shape = CircleShape,
                        frameless = true,
                        size = 40.dp,
                        iconSize = 26.dp,
                        onClick = onTogglePlay,
                    )
                    PlayerHudIconButton(
                        icon = Icons.Default.Forward10,
                        contentDescription = "Forward 10s",
                        shape = CircleShape,
                        frameless = true,
                        size = 32.dp,
                        iconSize = 19.dp,
                        onClick = { onSeekRelative(10_000L) },
                    )
                }

                // Bottom scrim + slim seekbar + remaining time
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color(0xD8000000)),
                            ),
                        )
                        .padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = formatPlayerTime(effectivePos),
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                        )
                        if (durationMs > 0L) {
                            Text(
                                text = "-${formatPlayerTime(remainingMs)}",
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                            .onSizeChanged { seekBarWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .pointerInput(durationMs) {
                                detectTapGestures { offset ->
                                    if (durationMs > 0L) {
                                        val frac = (offset.x / seekBarWidthPx).coerceIn(0f, 1f)
                                        onSeekTo((frac * durationMs).toLong())
                                    }
                                }
                            }
                            .pointerInput(durationMs) {
                                detectHorizontalDragGestures(
                                    onDragStart = { offset ->
                                        isScrubbing = true
                                        scrubFraction = (offset.x / seekBarWidthPx).coerceIn(0f, 1f)
                                    },
                                    onDragEnd = {
                                        if (durationMs > 0L) {
                                            onSeekTo((scrubFraction * durationMs).toLong())
                                        }
                                        isScrubbing = false
                                    },
                                    onDragCancel = { isScrubbing = false },
                                    onHorizontalDrag = { change, _ ->
                                        change.consume()
                                        scrubFraction = (change.position.x / seekBarWidthPx).coerceIn(0f, 1f)
                                    },
                                )
                            },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.28f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(progressFraction)
                                    .fillMaxHeight()
                                    .background(accent),
                            )
                        }
                    }
                }
            }
        }
    }
}
