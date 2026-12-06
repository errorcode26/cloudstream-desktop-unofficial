package com.lagradost.cloudstream3.desktop.ui.screens.player.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.desktop.ui.VideoLaunchData
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.applyShadowMultiplier
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus

@Composable
fun EpisodesOverlay(
    launchData: VideoLaunchData,
    onClose: () -> Unit,
    onPlayEpisode: (Episode) -> Unit,
) {
    val loadResponse = launchData.loadResponse

    var selectedSeason by remember { mutableStateOf<Int?>(null) }
    var selectedDub by remember { mutableStateOf<DubStatus?>(null) }

    val seasons = remember(loadResponse) {
        if (loadResponse is TvSeriesLoadResponse) {
            val raw = loadResponse.episodes.mapNotNull { it.season }.distinct()
            raw.filter { it > 0 }.sorted() + raw.filter { it <= 0 }.sorted()
        } else {
            emptyList()
        }
    }

    val dubs = remember(loadResponse) {
        if (loadResponse is AnimeLoadResponse) {
            loadResponse.episodes.keys.toList()
        } else {
            emptyList()
        }
    }

    LaunchedEffect(loadResponse) {
        if (selectedSeason == null && seasons.isNotEmpty()) {
            // Find current episode season from history if possible
            selectedSeason = launchData.history.season ?: seasons.firstOrNull()
        }
        if (selectedDub == null && dubs.isNotEmpty()) {
            selectedDub = dubs.firstOrNull()
        }
    }

    val currentEpisodes = remember(loadResponse, selectedSeason, selectedDub) {
        when (loadResponse) {
            is TvSeriesLoadResponse -> {
                loadResponse.episodes.filter { selectedSeason == null || it.season == selectedSeason }
            }
            is AnimeLoadResponse -> {
                loadResponse.episodes[selectedDub] ?: emptyList<Episode>()
            }
            else -> emptyList<Episode>()
        }
    }

    val lockUnreleasedEpisodes by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.lockUnreleasedEpisodes.collectAsState()

    Box(
        modifier = Modifier
            .fillMaxHeight(0.85f)
            .width(420.dp)
            .padding(end = 24.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF0F0F16)) // Dark bluish/black exact to screenshot
            .pointerInput(Unit) { detectTapGestures(onTap = {}, onDoubleTap = {}) }
            .padding(24.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Close button (optional, but good for accessibility)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                DesktopIconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                }
            }

            if (loadResponse != null) {
                // Backdrop or Poster
                val headerImg = loadResponse.backgroundPosterUrl ?: loadResponse.posterUrl
                if (headerImg != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .padding(bottom = 16.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    ) {
                        coil3.compose.AsyncImage(
                            model = coil3.request.ImageRequest.Builder(coil3.compose.LocalPlatformContext.current)
                                .data(headerImg)
                                .size(1600, 800)
                                .build(),
                            contentDescription = "Show Backdrop",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                // Title
                Text(
                    text = loadResponse.name.uppercase(),
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 16.dp),
                    lineHeight = 24.sp,
                )

                // Meta info
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val duration = if (loadResponse is TvSeriesLoadResponse) {
                        loadResponse.duration
                    } else if (loadResponse is AnimeLoadResponse) {
                        loadResponse.duration
                    } else {
                        null
                    }
                    val year = if (loadResponse is TvSeriesLoadResponse) {
                        loadResponse.year
                    } else if (loadResponse is AnimeLoadResponse) {
                        loadResponse.year
                    } else {
                        null
                    }
                    Text(
                        text = if (duration != null) "${duration}m" else "",
                        color = Color.White,
                        fontSize = 14.sp,
                    )
                    Text(
                        text = if (year != null) "$year-" else "",
                        color = Color.White,
                        fontSize = 14.sp,
                    )
                }

                // Synopsis
                Text(
                    text = loadResponse.plot ?: "",
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 13.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 24.dp),
                    lineHeight = 18.sp,
                )

                // Season Selector
                if (seasons.isNotEmpty() || dubs.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val hasPrev = if (loadResponse is TvSeriesLoadResponse) {
                            seasons.indexOf(selectedSeason) > 0
                        } else if (loadResponse is AnimeLoadResponse) {
                            dubs.indexOf(selectedDub) > 0
                        } else {
                            false
                        }

                        val hasNext = if (loadResponse is TvSeriesLoadResponse) {
                            seasons.indexOf(selectedSeason) < seasons.size - 1
                        } else if (loadResponse is AnimeLoadResponse) {
                            dubs.indexOf(selectedDub) < dubs.size - 1
                        } else {
                            false
                        }

                        val prevInteraction = remember { MutableInteractionSource() }
                        val prevShape = RoundedCornerShape(6.dp)
                        Text(
                            text = "< Prev",
                            color = Color.White.copy(alpha = if (hasPrev) 1f else 0.5f),
                            fontSize = 14.sp,
                            modifier = Modifier
                                .clip(prevShape)
                                .desktopInteractiveFocus(interactionSource = prevInteraction, shape = prevShape, enabled = hasPrev)
                                .hoverable(prevInteraction, enabled = hasPrev)
                                .clickable(interactionSource = prevInteraction, indication = null, enabled = hasPrev) {
                                    if (loadResponse is TvSeriesLoadResponse) {
                                        val idx = seasons.indexOf(selectedSeason)
                                        if (idx > 0) selectedSeason = seasons[idx - 1]
                                    } else if (loadResponse is AnimeLoadResponse) {
                                        val idx = dubs.indexOf(selectedDub)
                                        if (idx > 0) selectedDub = dubs[idx - 1]
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )

                        var expanded by remember { mutableStateOf(false) }
                        Box(modifier = Modifier.zIndex(10f)) {
                            val selectorInteraction = remember { MutableInteractionSource() }
                            val selectorShape = RoundedCornerShape(6.dp)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(selectorShape)
                                    .desktopInteractiveFocus(interactionSource = selectorInteraction, shape = selectorShape)
                                    .hoverable(selectorInteraction)
                                    .clickable(interactionSource = selectorInteraction, indication = null) { expanded = !expanded }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                val selectorText = if (loadResponse is TvSeriesLoadResponse) {
                                    when (selectedSeason) {
                                        0 -> "Specials"
                                        null -> ""
                                        else -> "Season $selectedSeason"
                                    }
                                } else {
                                    selectedDub?.name ?: ""
                                }
                                Text(
                                    text = selectorText,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = Color.White)
                            }

                            androidx.compose.animation.AnimatedVisibility(
                                visible = expanded,
                                modifier = Modifier.align(Alignment.TopCenter).offset(y = 32.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0xFF1E1E28),
                                    tonalElevation = 8.dp,
                                    shadowElevation = 8.dp.applyShadowMultiplier(),
                                    modifier = Modifier.widthIn(min = 120.dp).heightIn(max = 300.dp),
                                ) {
                                    LazyColumn {
                                        if (loadResponse is TvSeriesLoadResponse) {
                                            items(seasons) { season ->
                                                val isSelected = season == selectedSeason
                                                val optionInteraction = remember { MutableInteractionSource() }
                                                Text(
                                                    text = if (season == 0) "Specials" else "Season $season",
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (isSelected) Color(0xFF9151FF) else Color.White,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .desktopInteractiveFocus(interactionSource = optionInteraction, shape = RoundedCornerShape(6.dp))
                                                        .hoverable(optionInteraction)
                                                        .clickable(interactionSource = optionInteraction, indication = null) {
                                                            selectedSeason = season
                                                            expanded = false
                                                        }
                                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                                )
                                            }
                                        } else if (loadResponse is AnimeLoadResponse) {
                                            items(dubs) { dub ->
                                                val isSelected = dub == selectedDub
                                                val optionInteraction = remember { MutableInteractionSource() }
                                                Text(
                                                    text = dub.name,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (isSelected) Color(0xFF9151FF) else Color.White,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .desktopInteractiveFocus(interactionSource = optionInteraction, shape = RoundedCornerShape(6.dp))
                                                        .hoverable(optionInteraction)
                                                        .clickable(interactionSource = optionInteraction, indication = null) {
                                                            selectedDub = dub
                                                            expanded = false
                                                        }
                                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        val nextInteraction = remember { MutableInteractionSource() }
                        val nextShape = RoundedCornerShape(6.dp)
                        Text(
                            text = "Next >",
                            color = Color.White.copy(alpha = if (hasNext) 1f else 0.5f),
                            fontSize = 14.sp,
                            modifier = Modifier
                                .clip(nextShape)
                                .desktopInteractiveFocus(interactionSource = nextInteraction, shape = nextShape, enabled = hasNext)
                                .hoverable(nextInteraction, enabled = hasNext)
                                .clickable(interactionSource = nextInteraction, indication = null, enabled = hasNext) {
                                    if (loadResponse is TvSeriesLoadResponse) {
                                        val idx = seasons.indexOf(selectedSeason)
                                        if (idx < seasons.size - 1) selectedSeason = seasons[idx + 1]
                                    } else if (loadResponse is AnimeLoadResponse) {
                                        val idx = dubs.indexOf(selectedDub)
                                        if (idx < dubs.size - 1) selectedDub = dubs[idx + 1]
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }

                // Episodes List
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(
                        items = currentEpisodes,
                        key = { it.data },
                    ) { ep ->
                        val isCurrent = ep.data == launchData.history.episodeId
                        EpisodeCard(
                            episode = ep,
                            showPosterUrl = loadResponse.posterUrl,
                            isCurrent = isCurrent,
                            lockUnreleasedEpisodes = lockUnreleasedEpisodes,
                            onClick = { onPlayEpisode(ep) },
                        )
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No episode data available.", color = Color.White)
                }
            }
        }
    }
}

@Composable
fun EpisodeCard(
    episode: Episode,
    showPosterUrl: String? = null,
    isCurrent: Boolean = false,
    lockUnreleasedEpisodes: Boolean = false,
    onClick: () -> Unit,
) {
    val releaseStatus = remember(episode.data, episode.description) { com.lagradost.cloudstream3.desktop.ui.screens.details.parseEpisodeReleaseStatus(episode) }
    val hasPlayableData = episode.data.isNotBlank() && !episode.data.startsWith("unreleased_") && !episode.data.startsWith("synthetic_")
    val hasCachedLinks = com.lagradost.cloudstream3.desktop.ui.screens.player.LinkCache.get(episode.data) != null
    val isEpisodeLocked = !hasPlayableData && !hasCachedLinks && releaseStatus.isUnreleased && lockUnreleasedEpisodes

    val cardInteraction = remember { MutableInteractionSource() }
    val isHovered by cardInteraction.collectIsHoveredAsState()
    val isFocused by cardInteraction.collectIsKeyboardFocusedAsState()
    val cardShape = RoundedCornerShape(8.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(if (isCurrent || isHovered || isFocused) Color.White.copy(alpha = 0.1f) else Color.Transparent)
            .desktopInteractiveFocus(interactionSource = cardInteraction, shape = cardShape, enabled = !isEpisodeLocked)
            .hoverable(cardInteraction, enabled = !isEpisodeLocked)
            .clickable(interactionSource = cardInteraction, indication = null, enabled = !isEpisodeLocked, onClick = onClick)
            .padding(if (isCurrent) 8.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Thumbnail
        Box(
            modifier = Modifier
                .width(120.dp)
                .height(68.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.DarkGray),
        ) {
            val fallback = episode.posterUrl ?: showPosterUrl
            if (fallback != null) {
                coil3.compose.AsyncImage(
                    model = coil3.request.ImageRequest.Builder(coil3.compose.LocalPlatformContext.current)
                        .data(fallback)
                        .size(320, 180)
                        .build(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                // Placeholder
                Icon(
                    imageVector = if (isEpisodeLocked) Icons.Default.Lock else Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = if (isEpisodeLocked) Color(0xFFFFB74D).copy(alpha = 0.7f) else Color.White.copy(alpha = 0.3f),
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            if (isEpisodeLocked) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Locked",
                        tint = Color(0xFFFFB74D),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(16.dp))

        // Info
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${episode.episode}. ${episode.name ?: "Episode ${episode.episode}"}",
                color = if (isEpisodeLocked) {
                    Color.White.copy(alpha = 0.5f)
                } else if (isCurrent) {
                    MaterialTheme.colorScheme.primary
                } else {
                    Color.White
                },
                fontSize = 14.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (isEpisodeLocked) (releaseStatus.statusBadgeText ?: "Unreleased") else (releaseStatus.formattedDate ?: "Episode ${episode.episode}"),
                color = if (isEpisodeLocked) Color(0xFFFFB74D) else Color.White.copy(alpha = 0.5f),
                fontSize = 12.sp,
                fontWeight = if (isEpisodeLocked) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}
