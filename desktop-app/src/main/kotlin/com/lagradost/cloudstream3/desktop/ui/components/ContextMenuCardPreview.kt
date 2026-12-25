package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig

@Composable
internal fun ContextMenuThumbnailCard(
    isEpisode: Boolean,
    posterUrl: String?,
    isWatched: Boolean,
    progress: Float,
    timeLeftText: String? = null,
    cardCornerRadius: Dp,
    modifier: Modifier = Modifier,
) {
    val posterDepthEffectEnabled by AppearanceConfig.posterDepthEffectEnabled.collectAsState()
    val cardShape = remember(cardCornerRadius) { RoundedCornerShape(cardCornerRadius) }

    Surface(
        modifier = modifier
            .testTag("context_menu_thumbnail")
            .posterDepthEffect(
                cardShape,
                enabled = posterDepthEffectEnabled,
                surface = if (isEpisode) {
                    com.lagradost.cloudstream3.desktop.ui.theme.CardDepthSurface.EPISODE_CARDS
                } else {
                    com.lagradost.cloudstream3.desktop.ui.theme.CardDepthSurface.POSTERS
                },
            ),
        shape = cardShape,
        color = Color(0xFF18181A),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (!posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = posterUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (isWatched) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFE24A4A)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Watched",
                        tint = Color.White,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            if (!isWatched && !timeLeftText.isNullOrBlank()) {
                DesktopBadgePill(
                    text = timeLeftText,
                    containerColor = Color.Black.copy(alpha = 0.72f),
                    contentColor = Color.White,
                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.20f)),
                    shape = RoundedCornerShape(5.dp),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.2.sp,
                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.5.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 20.dp),
                )
            }

            if (progress > 0f && !isWatched) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.Black.copy(alpha = 0.45f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ContextMenuHeaderMeta(
    isEpisode: Boolean,
    epDate: String?,
    epRuntimeText: String?,
    isWatched: Boolean,
    posterWidth: Dp,
    actionCardWidth: Dp,
    titleText: String?,
    subtitleText: String,
    epCleanPlot: String?,
    isAntiSpoiler: Boolean,
    headerProgress: () -> Float = { 1f },
) {
    if (titleText.isNullOrBlank()) return

    val headerMaxWidth = if (isEpisode) posterWidth else posterWidth.coerceAtLeast(actionCardWidth).coerceAtLeast(360.dp)
    val formattedDate = remember(epDate) {
        epDate?.trim()?.let { raw ->
            try {
                val parsed = java.time.LocalDate.parse(raw)
                parsed.format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.ENGLISH))
            } catch (_: Exception) {
                raw
            }
        }
    }

    val displaySubtitle = remember(subtitleText, epRuntimeText, formattedDate, isEpisode) {
        if (isEpisode) {
            listOfNotNull(
                subtitleText.takeIf { it.isNotBlank() },
                epRuntimeText.takeIf { !it.isNullOrBlank() },
                formattedDate.takeIf { !it.isNullOrBlank() },
            ).joinToString(" • ")
        } else {
            subtitleText
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = titleText,
            color = Color.White,
            fontSize = if (isEpisode) 24.sp else 23.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            lineHeight = 29.sp,
            letterSpacing = (-0.3).sp,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .then(if (isEpisode) Modifier.width(posterWidth) else Modifier.widthIn(max = headerMaxWidth))
                .padding(horizontal = if (isEpisode) 8.dp else 12.dp)
                .graphicsLayer {
                    val raw = headerProgress()
                    val clamped = raw.coerceIn(0f, 1f)
                    alpha = clamped
                    // Slide smoothly out from beneath the lifted card while keeping slight spring settle.
                    translationY = -(1f - raw) * 12.dp.toPx()
                    val scale = 0.94f + 0.06f * raw
                    scaleX = scale
                    scaleY = scale
                },
        )

        if (displaySubtitle.isNotBlank()) {
            Spacer(modifier = Modifier.height(if (isEpisode) 5.dp else 6.dp))
            Text(
                text = displaySubtitle,
                color = Color.White.copy(alpha = 0.70f),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .then(if (isEpisode) Modifier.width(posterWidth) else Modifier.widthIn(max = headerMaxWidth))
                    .padding(horizontal = if (isEpisode) 8.dp else 12.dp)
                    .graphicsLayer {
                        val raw = headerProgress()
                        val staggered = ((raw - 0.08f) / 0.92f).coerceIn(0f, 1f)
                        alpha = staggered
                        translationY = (1f - staggered) * 6.dp.toPx()
                    },
            )
        }

        if (isEpisode && !epCleanPlot.isNullOrBlank()) {
            var isSpoilerRevealed by remember { mutableStateOf(!isAntiSpoiler || isWatched) }
            val synopsisShape = RoundedCornerShape(12.dp)
            val spoilerInteraction = remember { MutableInteractionSource() }
            Spacer(modifier = Modifier.height(12.dp))
            Surface(
                modifier = Modifier
                    .testTag("context_menu_synopsis")
                    .width(posterWidth)
                    .graphicsLayer {
                        val raw = headerProgress()
                        val staggered = ((raw - 0.14f) / 0.86f).coerceIn(0f, 1f)
                        alpha = staggered
                        translationY = (1f - staggered) * 8.dp.toPx()
                    }
                    .clip(synopsisShape)
                    .then(
                        if (isAntiSpoiler && !isSpoilerRevealed) {
                            Modifier
                                .desktopInteractiveFocus(interactionSource = spoilerInteraction, shape = synopsisShape)
                                .clickable(interactionSource = spoilerInteraction, indication = null) {
                                    isSpoilerRevealed = true
                                }
                        } else {
                            Modifier
                        },
                    ),
                shape = synopsisShape,
                color = Color.White.copy(alpha = 0.05f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    if (!isSpoilerRevealed) {
                        Text(
                            text = "⚠️ Spoiler Hidden (Click to reveal synopsis)",
                            color = Color.White.copy(alpha = 0.5f),
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(
                            text = epCleanPlot,
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                            maxLines = 5,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Start,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ContextMenuCardPreview(
    isEpisode: Boolean,
    posterUrl: String?,
    epDate: String?,
    epRuntimeText: String?,
    isWatched: Boolean,
    progress: Float,
    posterWidth: Dp,
    posterHeight: Dp,
    actionCardWidth: Dp,
    titleText: String?,
    subtitleText: String,
    epCleanPlot: String?,
    isAntiSpoiler: Boolean,
    timeLeftText: String? = null,
) {
    val cardCornerRadius = remember(isEpisode, posterHeight) {
        if (isEpisode) {
            (posterHeight * 0.055f).coerceIn(14.dp, 16.dp)
        } else {
            (posterHeight * 0.052f).coerceIn(18.dp, 22.dp)
        }
    }

    ContextMenuThumbnailCard(
        isEpisode = isEpisode,
        posterUrl = posterUrl,
        isWatched = isWatched,
        progress = progress,
        timeLeftText = timeLeftText,
        cardCornerRadius = cardCornerRadius,
        modifier = Modifier
            .width(posterWidth)
            .height(posterHeight),
    )

    Spacer(modifier = Modifier.height(14.dp))

    ContextMenuHeaderMeta(
        isEpisode = isEpisode,
        epDate = epDate,
        epRuntimeText = epRuntimeText,
        isWatched = isWatched,
        posterWidth = posterWidth,
        actionCardWidth = actionCardWidth,
        titleText = titleText,
        subtitleText = subtitleText,
        epCleanPlot = epCleanPlot,
        isAntiSpoiler = isAntiSpoiler,
    )
}
