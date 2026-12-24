package com.lagradost.cloudstream3.desktop.player.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.ActorData
import dev.chrisbanes.haze.HazeState
import java.util.Locale

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ComposePlayerPauseInfo(
    visible: Boolean,
    hazeState: HazeState,
    title: String,
    episodeSubtitle: String,
    logoUrl: String?,
    plot: String?,
    year: Int?,
    tags: List<String>?,
    contentRating: String?,
    rating: Double?,
    imdbScore: Double?,
    tmdbScore: Double?,
    anilistScore: Double?,
    actors: List<ActorData>,
    isAnime: Boolean,
    showCast: Boolean,
) {
    val starringCast = remember(actors) {
        actors.filter { ad ->
            val role = ad.roleString ?: ad.role?.name
            role?.equals("Director", ignoreCase = true) != true &&
                role?.equals("Creator", ignoreCase = true) != true &&
                role?.equals("Writer", ignoreCase = true) != true &&
                role?.equals("Producer", ignoreCase = true) != true &&
                role?.equals("Executive Producer", ignoreCase = true) != true
        }.take(8)
    }
    var castMode by remember { mutableStateOf("character") } // "character" | "va"
    var hoveredActor by remember { mutableStateOf<ActorData?>(null) }
    var logoFailed by remember(logoUrl) { mutableStateOf(false) }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = androidx.compose.animation.core.tween(350)),
        exit = fadeOut(animationSpec = androidx.compose.animation.core.tween(220)),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Bottom-left + bottom-right cinema radial vignettes (#pauseBackdrop)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0f to Color(0xCC000000),
                            0.55f to Color(0x33000000),
                            1f to if (showCast && starringCast.isNotEmpty()) Color(0xB8000000) else Color.Transparent,
                        ),
                    )
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.42f to Color(0x28000000),
                            1f to Color(0xE0000000),
                        ),
                    ),
            )

            // Bottom-left metadata column (#pauseInfoOverlay)
            AnimatedVisibility(
                visible = visible,
                enter = slideInVertically { 16 } + fadeIn(),
                exit = slideOutVertically { 16 } + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 36.dp, bottom = 148.dp, end = if (showCast && starringCast.isNotEmpty()) 350.dp else 48.dp)
                    .widthIn(max = 620.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "NOW PLAYING",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 2.2.sp,
                    )

                    if (!logoUrl.isNullOrBlank() && !logoFailed) {
                        AsyncImage(
                            model = logoUrl,
                            contentDescription = title,
                            contentScale = ContentScale.Fit,
                            alignment = Alignment.BottomStart,
                            onError = { logoFailed = true },
                            modifier = Modifier.heightIn(max = 84.dp).widthIn(max = 380.dp),
                        )
                    } else {
                        Text(
                            text = title,
                            color = Color.White,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 40.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Metadata badges row
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!contentRating.isNullOrBlank()) {
                            MetaBadge(contentRating.uppercase())
                        }
                        if (imdbScore != null && imdbScore > 0.0) {
                            MetaScoreBadge("IMDb ${String.format(Locale.US, "%.1f", imdbScore)}")
                        } else if (tmdbScore != null && tmdbScore > 0.0) {
                            MetaScoreBadge("TMDB ${String.format(Locale.US, "%.1f", tmdbScore)}")
                        } else if (anilistScore != null && anilistScore > 0.0) {
                            MetaScoreBadge("AniList ${String.format(Locale.US, "%.0f%%", anilistScore)}")
                        } else if (rating != null && rating > 0.0) {
                            MetaScoreBadge(String.format(Locale.US, "%.1f", rating))
                        }
                        if (year != null && year > 1900) {
                            Text(
                                text = year.toString(),
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        val cleanTags = tags?.filter { it.isNotBlank() }?.take(3)?.joinToString(" • ").orEmpty()
                        if (cleanTags.isNotBlank()) {
                            Text(
                                text = cleanTags,
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (episodeSubtitle.isNotBlank()) {
                        Text(
                            text = episodeSubtitle,
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (!plot.isNullOrBlank()) {
                        Text(
                            text = plot,
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 520.dp),
                        )
                    }
                }
            }

            // Bottom-right Starring Cast list + Hover Showcase Deck
            if (showCast && starringCast.isNotEmpty()) {
                val showcaseActor = hoveredActor
                AnimatedVisibility(
                    visible = showcaseActor != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 330.dp, bottom = 140.dp),
                ) {
                    if (showcaseActor != null) {
                        val useVa = isAnime && castMode == "va" && showcaseActor.voiceActor != null
                        val imgUrl = if (useVa) showcaseActor.voiceActor?.image ?: showcaseActor.actor.image else showcaseActor.actor.image
                        val displayName = if (useVa) showcaseActor.voiceActor?.name ?: showcaseActor.actor.name else showcaseActor.actor.name
                        val displayRole = if (useVa) "Voice of ${showcaseActor.actor.name}" else (showcaseActor.roleString ?: showcaseActor.role?.name.orEmpty())
                        Column(
                            modifier = Modifier
                                .width(220.dp)
                                .playerGlass(hazeState, RoundedCornerShape(16.dp), panel = true)
                                .background(Color(0xF008080C)),
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().height(250.dp).background(Color.Black)) {
                                if (!imgUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = imgUrl,
                                        contentDescription = displayName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Brush.verticalGradient(0.58f to Color.Transparent, 1f to Color(0xFF08080C))),
                                )
                            }
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "STARRING CAST",
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 1.6.sp,
                                )
                                Text(displayName, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2)
                                if (displayRole.isNotBlank()) {
                                    Text(displayRole, color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp, maxLines = 2)
                                }
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 36.dp, bottom = 140.dp)
                        .width(276.dp)
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "STARRING",
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.8.sp,
                        )
                        if (isAnime && starringCast.any { it.voiceActor != null }) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xE00E1018))
                                    .border(1.dp, ComposePlayerTokens.BorderStrong, CircleShape)
                                    .padding(2.dp),
                            ) {
                                CastModeBtn("Character", castMode == "character") { castMode = "character" }
                                CastModeBtn("Voice Cast", castMode == "va") { castMode = "va" }
                            }
                        }
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(starringCast) { actor ->
                            val useVa = isAnime && castMode == "va" && actor.voiceActor != null
                            val avatarUrl = if (useVa) actor.voiceActor?.image ?: actor.actor.image else actor.actor.image
                            val name = if (useVa) actor.voiceActor?.name ?: actor.actor.name else actor.actor.name
                            val role = if (useVa) actor.actor.name else (actor.roleString ?: actor.role?.name.orEmpty())
                            val isHovered = hoveredActor == actor
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isHovered) Color.White.copy(alpha = 0.1f) else Color.Transparent)
                                    .border(1.dp, if (isHovered) Color.White.copy(alpha = 0.18f) else Color.Transparent, RoundedCornerShape(10.dp))
                                    .onPointerEvent(PointerEventType.Enter) { hoveredActor = actor }
                                    .onPointerEvent(PointerEventType.Exit) { if (hoveredActor == actor) hoveredActor = null }
                                    .padding(horizontal = 6.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(modifier = Modifier.size(width = 40.dp, height = 52.dp)) {
                                    if (!avatarUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = avatarUrl,
                                            contentDescription = name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clip(RoundedCornerShape(8.dp))
                                                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(8.dp)),
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(Color.White.copy(alpha = 0.1f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    val badgeImg = if (useVa) actor.actor.image else actor.voiceActor?.image
                                    if (isAnime && !badgeImg.isNullOrBlank()) {
                                        AsyncImage(
                                            model = badgeImg,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .offset(x = 3.dp, y = 3.dp)
                                                .size(18.dp)
                                                .clip(CircleShape)
                                                .border(1.5.dp, Color(0xFF10121A), CircleShape),
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(name, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (role.isNotBlank()) {
                                        Text(role, color = Color.White.copy(alpha = 0.72f), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetaBadge(text: String) {
    Box(
        modifier = Modifier
            .height(22.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(5.dp))
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color.White.copy(alpha = 0.92f), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
    }
}

@Composable
private fun MetaScoreBadge(text: String) {
    Row(
        modifier = Modifier
            .height(22.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(5.dp))
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(Icons.Default.Star, contentDescription = null, tint = Color(0xFFEAB308), modifier = Modifier.size(11.dp))
        Text(text, color = Color.White.copy(alpha = 0.92f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CastModeBtn(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (active) Color.White.copy(alpha = 0.22f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(label, color = if (active) Color.White else Color.White.copy(alpha = 0.65f), fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}
