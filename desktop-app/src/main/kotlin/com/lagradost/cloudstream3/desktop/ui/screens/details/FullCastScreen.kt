package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.ui.text.style.TextOverflow
import com.lagradost.cloudstream3.desktop.ui.components.DesktopKeyboardFocusState
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.components.desktopFocusRing
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.crossfade
import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.desktop.ui.components.DesktopDrilldownScaffold
import com.lagradost.cloudstream3.desktop.ui.components.DesktopNavigationTransitions
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.SkeletonPosterGrid
import com.lagradost.cloudstream3.desktop.ui.components.posterDepthEffect
import com.lagradost.cloudstream3.desktop.ui.components.posterHoverEffect
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.FullCastUiEvent
import com.lagradost.cloudstream3.fixUrlNull

enum class FullCastCategory(val label: String) {
    ALL("All"),
    CAST("Cast"),
    DIRECTORS("Directors"),
    WRITERS("Writers & Creators"),
    PRODUCERS("Producers"),
}

@Composable
fun FullCastScreen(
    mediaTitle: String,
    provider: MainAPI?,
    onBack: () -> Unit,
    onNavigate: (Config) -> Unit,
    viewModel: FullCastViewModel,
    backdropUrl: String? = null,
) {
    val uiState by viewModel.uiState.collectAsState()
    val invertedMap = remember { mutableStateMapOf<ActorData, Boolean>() }
    val theme = LocalDesktopTheme.current

    DesktopDrilldownScaffold(
        onBack = onBack,
        backgroundOverlay = { AmbientBlurredBackdrop(backdropUrl = backdropUrl) },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
                // Header Row: Titles & Subtitle + Search Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 24.dp)) {
                        val hasMultipleSeasons = uiState.availableSeasons.size > 1
                        val titleText = if (hasMultipleSeasons && uiState.activeSeason != null) {
                            if (uiState.activeSeason == 0) "Specials Cast & Crew" else "Season ${uiState.activeSeason} Cast & Crew"
                        } else {
                            "Full Cast & Crew"
                        }
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = mediaTitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Search Field
                    OutlinedTextField(
                        value = uiState.searchQuery,
                        onValueChange = { viewModel.onEvent(FullCastUiEvent.OnUpdateSearchQuery(it)) },
                        placeholder = {
                            Text(
                                "Search cast or crew...",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = "Search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        trailingIcon = {
                            AnimatedVisibility(visible = uiState.searchQuery.isNotBlank()) {
                                com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton(onClick = { viewModel.onEvent(FullCastUiEvent.OnUpdateSearchQuery("")) }) {
                                    Icon(
                                        Icons.Default.Clear,
                                        contentDescription = "Clear search",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f),
                        ),
                        modifier = Modifier
                            .width(320.dp)
                            .height(52.dp),
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Category Filter Pills & Season Switcher
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        listOf(
                            FullCastCategory.ALL to uiState.totalCount,
                            FullCastCategory.CAST to uiState.castCount,
                            FullCastCategory.DIRECTORS to uiState.directorsCount,
                            FullCastCategory.WRITERS to uiState.writersCount,
                            FullCastCategory.PRODUCERS to uiState.producersCount,
                        ).filter { it.second > 0 }.forEach { (category, count) ->
                            val isSelected = uiState.selectedCategory == category
                            val chipBg by animateColorAsState(
                                targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                label = "castChipBg",
                            )
                            val chipTextColor by animateColorAsState(
                                targetValue = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                label = "castChipText",
                            )

                            val chipShape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.compact
                            Surface(
                                onClick = { viewModel.onEvent(FullCastUiEvent.OnSelectCategory(category)) },
                                shape = chipShape,
                                color = chipBg,
                                border = if (!isSelected) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)) else null,
                                modifier = Modifier.height(36.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = category.label,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium),
                                        color = chipTextColor,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    Text(
                                        text = count.toString(),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        ),
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f) else MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }

                    if (uiState.availableSeasons.size > 1) {
                        var seasonMenuExpanded by remember { mutableStateOf(false) }
                        val seasonButtonShape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.compact
                        Box {
                            Surface(
                                onClick = { seasonMenuExpanded = true },
                                shape = seasonButtonShape,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = if (uiState.activeSeason != null) "Season ${uiState.activeSeason}" else "All Seasons",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Icon(
                                        Icons.Default.ArrowDropDown,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = seasonMenuExpanded,
                                onDismissRequest = { seasonMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("All Seasons (Series Cast)") },
                                    onClick = {
                                        seasonMenuExpanded = false
                                        viewModel.onEvent(FullCastUiEvent.OnSelectSeason(null))
                                    },
                                )
                                uiState.availableSeasons.forEach { s ->
                                    DropdownMenuItem(
                                        text = { Text(if (s == 0) "Specials" else "Season $s") },
                                        onClick = {
                                            seasonMenuExpanded = false
                                            viewModel.onEvent(FullCastUiEvent.OnSelectSeason(s))
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                // Virtualized Grid
                val reducedMotion = DesktopNavigationTransitions.rememberReducedMotion()
                val castStage = when {
                    uiState.isLoadingSeasonCredits -> FullCastStage.LOADING
                    uiState.filteredMembers.isEmpty() -> FullCastStage.EMPTY
                    else -> FullCastStage.GRID
                }
                androidx.compose.animation.AnimatedContent(
                    targetState = castStage,
                    transitionSpec = {
                        DesktopNavigationTransitions.peerContentTransform(reducedMotion = reducedMotion)
                    },
                    label = "FullCastStageTransition",
                    modifier = Modifier.fillMaxWidth().weight(1f),
                ) { stage ->
                    FocusLayerBoundary(
                        active = (stage == castStage),
                        restoreFocus = false,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        when (stage) {
                            FullCastStage.LOADING -> {
                                SkeletonPosterGrid(
                                    itemCount = 15,
                                    minItemSize = 140.dp,
                                    aspectRatio = 2f / 3f,
                                    horizontalSpacing = 16.dp,
                                    verticalSpacing = 20.dp,
                                    contentPadding = PaddingValues(top = 4.dp, end = 12.dp, bottom = 32.dp),
                                    showTitleLines = true,
                                    showSubtitleLines = true,
                                )
                            }
                            FullCastStage.EMPTY -> {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            Icons.Default.Person,
                                            contentDescription = null,
                                            modifier = Modifier.size(56.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                        )
                                        Text(
                                            text = if (uiState.searchQuery.isNotBlank()) "No cast or crew found matching \"${uiState.searchQuery}\"" else "No members in this category",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            FullCastStage.GRID -> {
                                val gridState = rememberLazyGridState()
                                Box(modifier = Modifier.fillMaxSize()) {
                                    LazyVerticalGrid(
                                        state = gridState,
                                        columns = GridCells.Adaptive(minSize = 140.dp),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(20.dp),
                                        contentPadding = PaddingValues(top = 4.dp, end = 12.dp, bottom = 32.dp),
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .desktopDragScroll(gridState, Orientation.Vertical),
                                    ) {
                                        itemsIndexed(uiState.filteredMembers, key = { index, it -> "${it.actor.name}_${it.roleString}_${it.voiceActor?.name}_$index" }) { _, actor ->
                                            FullCastCard(
                                                actor = actor,
                                                provider = provider,
                                                isInverted = invertedMap[actor] == true,
                                                onInvertToggle = { invertedMap[actor] = !(invertedMap[actor] ?: false) },
                                                onClick = {
                                                    val searchName = actor.voiceActor?.name?.takeIf { it.isNotBlank() } ?: actor.actor.name
                                                    onNavigate(Config.Person(name = searchName, image = actor.actor.image, tmdbId = null, backdropUrl = backdropUrl))
                                                },
                                            )
                                        }
                                    }

                                    DesktopVerticalScrollbar(
                                        gridState = gridState,
                                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

private enum class FullCastStage {
    LOADING,
    EMPTY,
    GRID,
}

@Composable
private fun FullCastCard(
    actor: ActorData,
    provider: MainAPI?,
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
        actor.roleString?.equals("Producer", ignoreCase = true) == true -> "PRODUCER"
        actor.roleString?.equals("Executive Producer", ignoreCase = true) == true -> "EXEC PRODUCER"
        actor.roleString?.equals("Writer", ignoreCase = true) == true -> "WRITER"
        actor.roleString?.equals("Screenplay", ignoreCase = true) == true -> "SCREENPLAY"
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
    val profileShapes = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopProfileShapes.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .hoverable(interactionSource)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = profileShapes.card, showRing = false)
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
                val actorImg = provider?.fixUrlNull(mainImgRaw) ?: mainImgRaw
                if (!actorImg.isNullOrBlank()) {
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
                        .height(64.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)),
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
                            .background(Color.Black.copy(alpha = 0.72f), roleBadgeShape)
                            .border(0.5.dp, Color.White.copy(alpha = 0.2f), roleBadgeShape)
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = roleStr,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp,
                            ),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            color = when (roleStr) {
                                "MAIN" -> MaterialTheme.colorScheme.primary
                                "SUPPORTING" -> Color(0xFF4DD0E1)
                                "DIRECTOR", "CREATOR" -> Color(0xFFFFB74D)
                                "PRODUCER", "EXEC PRODUCER" -> Color(0xFFA5D6A7)
                                else -> MaterialTheme.colorScheme.primary
                            },
                        )
                    }
                }
            }

            // Bottom-right Dual Cast (Voice Actor) mini avatar badge
            val voiceActorImg = cornerImgRaw?.let { provider?.fixUrlNull(it) ?: it }
            if (!voiceActorImg.isNullOrBlank()) {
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
                        .clickable { onInvertToggle() },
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

        val labelAlignment = if (profileShapes.isCircular) {
            androidx.compose.ui.text.style.TextAlign.Center
        } else {
            androidx.compose.ui.text.style.TextAlign.Start
        }

        // Main Name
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

        // Secondary Text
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
