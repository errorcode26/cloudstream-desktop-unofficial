package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.desktop.ui.components.AppDropdownMenu
import com.lagradost.cloudstream3.desktop.ui.components.DesktopDropdownMenuItem
import com.lagradost.cloudstream3.desktop.ui.components.DesktopKeyboardFocusState
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopFocusRing
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import coil3.request.crossfade
import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.components.posterDepthEffect
import com.lagradost.cloudstream3.desktop.ui.components.posterHoverEffect
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiState
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopProfileShapes
import com.lagradost.cloudstream3.fixUrlNull

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailsCastSection(
    data: LoadResponse,
    provider: MainAPI,
    onActorClick: (ActorData) -> Unit = {},
    onNavigate: (Config) -> Unit = {},
    uiState: DetailsUiState? = null,
    horizontalPadding: androidx.compose.ui.unit.Dp = 24.dp,
    selectedSeason: Int? = null,
    seasonCredits: Map<Int, List<ActorData>>? = null,
    onSeasonChange: ((Int?) -> Unit)? = null,
    availableSeasons: List<Int> = emptyList(),
    backdropUrl: String? = null,
) {
    val baseActors = uiState?.enrichedActors ?: data.actors ?: emptyList()
    val hasAnimeDualCast = baseActors.any { it.voiceActor != null }
    val activeSeasonActors = if (selectedSeason != null && seasonCredits?.containsKey(selectedSeason) == true) {
        seasonCredits[selectedSeason]
    } else {
        null
    }

    // For anime with dual-cast characters, preserve the rich character+VA cards.
    // For live-action or when dual-cast is absent, allow season credits to take precedence.
    val actors = if (hasAnimeDualCast) {
        val seasonCrew = activeSeasonActors?.filter {
            val r = it.roleString?.trim() ?: ""
            r.contains("Director", ignoreCase = true) ||
                r.contains("Creator", ignoreCase = true) ||
                r.contains("Writer", ignoreCase = true) ||
                r.contains("Screenplay", ignoreCase = true) ||
                r.contains("Producer", ignoreCase = true)
        } ?: emptyList()
        (baseActors + seasonCrew).distinctBy { it.actor.name + (it.roleString ?: "") }
    } else {
        activeSeasonActors ?: baseActors
    }

    val directors = remember(actors) {
        actors.filter { it.roleString?.contains("Director", ignoreCase = true) == true }
    }
    val writers = remember(actors) {
        actors.filter {
            it.roleString?.contains("Creator", ignoreCase = true) == true ||
                it.roleString?.contains("Writer", ignoreCase = true) == true ||
                it.roleString?.contains("Screenplay", ignoreCase = true) == true
        }
    }
    val producers = remember(actors) {
        actors.filter {
            it.roleString?.contains("Producer", ignoreCase = true) == true
        }
    }
    val cast = remember(actors) {
        actors.filter {
            val r = it.roleString?.trim() ?: ""
            !r.equals("Director", ignoreCase = true) &&
                !r.equals("Creator", ignoreCase = true) &&
                !r.equals("Writer", ignoreCase = true) &&
                !r.equals("Screenplay", ignoreCase = true) &&
                !r.equals("Producer", ignoreCase = true) &&
                !r.equals("Executive Producer", ignoreCase = true)
        }.distinctBy { it.actor.name }
    }

    val openFullCast: () -> Unit = {
        onNavigate(
            Config.FullCast(
                mediaTitle = data.name,
                providerName = provider.name,
                cast = cast,
                directors = directors,
                writers = writers,
                producers = producers,
                tmdbId = uiState?.tmdbId ?: data.syncData["tmdb"]?.toIntOrNull(),
                availableSeasons = availableSeasons,
                initialSeason = selectedSeason,
                backdropUrl = backdropUrl,
            ),
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val isCompact = maxWidth < 600.dp
        val hPad = if (isCompact) 12.dp else horizontalPadding
        val cardWidth = if (isCompact) 110.dp else 140.dp
        val invertedMap = remember { androidx.compose.runtime.mutableStateMapOf<ActorData, Boolean>() }
        val keyCrew = remember(directors, writers) { (directors + writers).distinctBy { it.actor.name } }

        if (cast.isNotEmpty() || directors.isNotEmpty() || writers.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
            ) {
                // Header Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = hPad),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val hasMultipleSeasons = availableSeasons.size > 1
                        val castTitle = if (hasMultipleSeasons && activeSeasonActors != null && selectedSeason != null) {
                            if (selectedSeason == 0) "Specials Cast & Characters" else "Season $selectedSeason Cast & Characters"
                        } else {
                            "Cast & Crew"
                        }
                        Text(
                            text = castTitle,
                            style = if (isCompact) MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold) else MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )

                        if (availableSeasons.size > 1 && onSeasonChange != null) {
                            var seasonMenuExpanded by remember { mutableStateOf(false) }
                            val seasonChipShape = LocalDesktopButtonShapes.current.compact
                            val seasonInteraction = remember { MutableInteractionSource() }
                            Box {
                                Surface(
                                    onClick = { seasonMenuExpanded = true },
                                    shape = seasonChipShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    interactionSource = seasonInteraction,
                                    modifier = Modifier.desktopInteractiveFocus(interactionSource = seasonInteraction, shape = seasonChipShape),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = if (selectedSeason != null) "Season $selectedSeason" else "All Seasons",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Icon(
                                            Icons.Default.ArrowDropDown,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                AppDropdownMenu(
                                    expanded = seasonMenuExpanded,
                                    onDismissRequest = { seasonMenuExpanded = false },
                                ) {
                                    DesktopDropdownMenuItem(
                                        text = { Text("All Seasons (Series Cast)") },
                                        onClick = {
                                            seasonMenuExpanded = false
                                            onSeasonChange(null)
                                        },
                                    )
                                    availableSeasons.forEach { s ->
                                        DesktopDropdownMenuItem(
                                            text = { Text(if (s == 0) "Specials" else "Season $s") },
                                            onClick = {
                                                seasonMenuExpanded = false
                                                onSeasonChange(s)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (actors.size > 8 || producers.isNotEmpty()) {
                        com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton(
                            onClick = openFullCast,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = "View All",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = Color.White,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(if (isCompact) 10.dp else 16.dp))

                // Virtualized Horizontal Cast Row
                if (cast.isNotEmpty()) {
                    val castScrollState = rememberLazyListState()
                    LazyRow(
                        state = castScrollState,
                        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 10.dp else 16.dp),
                        contentPadding = PaddingValues(start = hPad, end = hPad, top = 8.dp, bottom = 12.dp),
                        modifier = Modifier.fillMaxWidth().desktopDragScroll(castScrollState),
                    ) {
                        items(cast, key = { it.actor.name + (it.roleString ?: "") }) { actor ->
                            ActorCard(
                                actor = actor,
                                provider = provider,
                                isInverted = invertedMap[actor] == true,
                                onInvertToggle = { invertedMap[actor] = !(invertedMap[actor] ?: false) },
                                onClick = { onActorClick(actor) },
                                modifier = Modifier.width(cardWidth),
                            )
                        }
                    }
                }

                // Directors & Creators Carousel (if present)
                if (keyCrew.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(if (isCompact) 18.dp else 24.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = hPad),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (writers.isNotEmpty()) "Directors & Creators" else "Directors",
                            style = if (isCompact) MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold) else MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    Spacer(modifier = Modifier.height(if (isCompact) 8.dp else 12.dp))

                    val crewScrollState = rememberLazyListState()
                    LazyRow(
                        state = crewScrollState,
                        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 10.dp else 16.dp),
                        contentPadding = PaddingValues(start = hPad, end = hPad, top = 8.dp, bottom = 12.dp),
                        modifier = Modifier.fillMaxWidth().desktopDragScroll(crewScrollState),
                    ) {
                        items(keyCrew, key = { it.actor.name + (it.roleString ?: "") }) { actor ->
                            ActorCard(
                                actor = actor,
                                provider = provider,
                                isInverted = false,
                                onInvertToggle = { },
                                onClick = { onActorClick(actor) },
                                modifier = Modifier.width(cardWidth),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactActorCard(
    actor: ActorData,
    provider: MainAPI,
    onClick: () -> Unit,
) {
    val actorImg = provider.fixUrlNull(actor.actor.image ?: actor.voiceActor?.image)
    val actorName = actor.actor.name
    val actorRole = actor.roleString
    val roleStr = when {
        actor.voiceActor?.name?.isNotBlank() == true -> "Voice: ${actor.voiceActor?.name}"
        !actorRole.isNullOrBlank() && !actorRole.equals("Director", ignoreCase = true) && !actorRole.equals("Creator", ignoreCase = true) -> {
            formatCharacterOrVoiceRole(actorRole)
        }
        else -> actor.roleString ?: actor.role?.name
    }

    val profileShapes = LocalDesktopProfileShapes.current

    Column(
        modifier = Modifier
            .width(76.dp)
            .clickable { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(profileShapes.compact)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, Color.White.copy(alpha = 0.15f), profileShapes.compact),
            contentAlignment = Alignment.Center,
        ) {
            if (actorImg != null) {
                AsyncImage(
                    model = coil3.request.ImageRequest.Builder(coil3.compose.LocalPlatformContext.current)
                        .data(actorImg)
                        .size(160, 160)
                        .crossfade(true)
                        .build(),
                    contentDescription = actorName,
                    contentScale = ContentScale.Crop,
                    alignment = profileShapes.portraitAlignment,
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    Icons.Default.Person,
                    contentDescription = actorName,
                    modifier = Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = actorName,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!roleStr.isNullOrBlank()) {
            Text(
                text = roleStr,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ActorCard(
    actor: ActorData,
    provider: MainAPI,
    isInverted: Boolean,
    onInvertToggle: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (mainImgRaw, cornerImgRaw) = if (!isInverted || actor.voiceActor?.image.isNullOrBlank()) {
        Pair(actor.actor.image, actor.voiceActor?.image)
    } else {
        Pair(actor.voiceActor?.image, actor.actor.image)
    }

    val (mainName, subName) = if (!isInverted || actor.voiceActor?.name.isNullOrBlank()) {
        Pair(actor.actor.name, actor.voiceActor?.name)
    } else {
        Pair(actor.voiceActor?.name ?: "", actor.actor.name)
    }

    val actorRole = actor.roleString
    val roleStr = when {
        actor.roleString?.equals("Director", ignoreCase = true) == true -> "DIRECTOR"
        actor.roleString?.equals("Creator", ignoreCase = true) == true -> "CREATOR"
        actor.roleString?.equals("Writer", ignoreCase = true) == true -> "WRITER"
        actor.roleString?.equals("Producer", ignoreCase = true) == true -> "PRODUCER"
        actor.roleString?.equals("Executive Producer", ignoreCase = true) == true -> "EXEC PRODUCER"
        else -> null
    }

    val secondaryText = formatCastSecondaryRole(
        subName = subName,
        actorRole = actorRole,
        isInverted = isInverted,
        isCrewRole = roleStr != null,
    )

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val profileShapes = LocalDesktopProfileShapes.current

    Column(
        modifier = modifier
            .hoverable(interactionSource)
            .desktopInteractiveFocus(
                interactionSource = interactionSource,
                shape = profileShapes.card,
                showRing = false,
            )
            .clickable(interactionSource = interactionSource, indication = null) { onClick() },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(profileShapes.portraitAspectRatio),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .posterHoverEffect(profileShapes.card, isFocused = isFocused, showFocusBorder = false)
                    .desktopFocusRing(
                        isFocused = isFocused && DesktopKeyboardFocusState.isKeyboardModeActive,
                        shape = profileShapes.card,
                    )
                    .clip(profileShapes.card)
                    .posterDepthEffect(
                        profileShapes.card,
                        surface = com.lagradost.cloudstream3.desktop.ui.theme.CardDepthSurface.CAST,
                    )
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                val actorImg = provider.fixUrlNull(mainImgRaw)
                if (actorImg != null) {
                    AsyncImage(
                        model = coil3.request.ImageRequest.Builder(coil3.compose.LocalPlatformContext.current)
                            .data(actorImg)
                            .size(if (profileShapes.isCircular) 480 else 400, if (profileShapes.isCircular) 480 else 600)
                            .crossfade(true)
                            .build(),
                        contentDescription = mainName,
                        contentScale = ContentScale.Crop,
                        alignment = profileShapes.portraitAlignment,
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Person,
                            contentDescription = mainName,
                            modifier = Modifier.size(54.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        )
                    }
                }

                // Bottom gradient scrim
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)),
                            ),
                        ),
                )

                // Role badge moves to bottom-center inside circular crops so arc clipping never slices corners.
                if (!roleStr.isNullOrBlank()) {
                    val roleBadgeShape = if (profileShapes.isCircular) CircleShape else RoundedCornerShape(6.dp)
                    Box(
                        modifier = Modifier
                            .then(
                                if (profileShapes.isCircular) {
                                    Modifier.padding(bottom = 8.dp).align(Alignment.BottomCenter)
                                } else {
                                    Modifier.padding(8.dp).align(Alignment.TopStart)
                                },
                            )
                            .background(Color.Black.copy(alpha = 0.68f), roleBadgeShape)
                            .border(0.5.dp, Color.White.copy(alpha = 0.18f), roleBadgeShape)
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = roleStr,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp,
                            ),
                            color = when (roleStr) {
                                "MAIN" -> MaterialTheme.colorScheme.primary
                                "SUPPORTING" -> Color(0xFF4DD0E1)
                                "DIRECTOR", "CREATOR" -> Color(0xFFFFB74D)
                                else -> MaterialTheme.colorScheme.primary
                            },
                        )
                    }
                }
            }

            // Bottom-right Dual Cast (Voice Actor) mini avatar badge
            val voiceActorImg = cornerImgRaw?.let { provider.fixUrlNull(it) }
            if (voiceActorImg != null) {
                val avatarInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(if (profileShapes.isCircular) 40.dp else 44.dp)
                        .align(Alignment.BottomEnd)
                        .offset(
                            x = if (profileShapes.isCircular) 0.dp else (-6).dp,
                            y = if (profileShapes.isCircular) 0.dp else (-6).dp,
                        )
                        .shadow(8.dp, profileShapes.badge)
                        .background(MaterialTheme.colorScheme.surface, profileShapes.badge)
                        .padding(2.5.dp)
                        .clip(profileShapes.badge)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .hoverable(avatarInteraction)
                        .desktopInteractiveFocus(interactionSource = avatarInteraction, shape = profileShapes.badge)
                        .clickable(interactionSource = avatarInteraction, indication = null) { onInvertToggle() },
                ) {
                    AsyncImage(
                        model = coil3.request.ImageRequest.Builder(coil3.compose.LocalPlatformContext.current)
                            .data(voiceActorImg)
                            .size(128, 128)
                            .crossfade(true)
                            .build(),
                        contentDescription = subName,
                        contentScale = ContentScale.Crop,
                        alignment = profileShapes.portraitAlignment,
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
                        modifier = Modifier.fillMaxSize().clip(profileShapes.badge),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        val labelAlignment = if (profileShapes.isCircular) TextAlign.Center else TextAlign.Start

        // Main Title (Character Name or Live Action Actor Name)
        Text(
            text = mainName,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = labelAlignment,
            color = if (isHovered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        )

        // Secondary Text (Voice Actor name or Live Action Character Role)
        if (!secondaryText.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = secondaryText,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = labelAlignment,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private val VOICE_SUFFIX_REGEX = Regex("(?i)\\s*\\(voice(?:\\s+actor)?\\)")

internal fun formatCastSecondaryRole(
    subName: String?,
    actorRole: String?,
    isInverted: Boolean,
    isCrewRole: Boolean,
): String? = when {
    !subName.isNullOrBlank() -> {
        if (!isInverted) {
            "Voice: $subName"
        } else {
            formatCharacterOrVoiceRole(subName)
        }
    }
    !actorRole.isNullOrBlank() && !isCrewRole -> formatCharacterOrVoiceRole(actorRole)
    else -> null
}

private fun formatCharacterOrVoiceRole(rawRole: String): String {
    val raw = rawRole.trim()
    return when {
        VOICE_SUFFIX_REGEX.containsMatchIn(raw) -> {
            val cleanChar = raw.replace(VOICE_SUFFIX_REGEX, "").trim()
            if (cleanChar.isNotEmpty()) "Voice of $cleanChar" else "Voice"
        }
        raw.startsWith("as ", ignoreCase = true) || raw.contains(" • ") -> raw
        else -> "as $raw"
    }
}
