package com.lagradost.cloudstream3.desktop.ui.screens.studio

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.explore.models.ExploreItem
import com.lagradost.cloudstream3.desktop.explore.ui.ExploreProviderDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopDrilldownScaffold
import com.lagradost.cloudstream3.desktop.ui.components.DesktopNavigationTransitions
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.SplitCatalogLayout
import com.lagradost.cloudstream3.desktop.ui.components.SplitCatalogPosterCard
import com.lagradost.cloudstream3.desktop.ui.components.SplitCatalogSectionHeader
import com.lagradost.cloudstream3.desktop.ui.components.SplitCategoryTabPill
import com.lagradost.cloudstream3.desktop.ui.components.SplitSidebarDetailRow
import com.lagradost.cloudstream3.desktop.ui.components.SplitSidebarDivider
import com.lagradost.cloudstream3.desktop.ui.components.SplitSidebarScrollPane
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.components.getTextShadow
import com.lagradost.cloudstream3.desktop.ui.components.posterDepthEffect
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.details.AmbientBlurredBackdrop
import com.lagradost.cloudstream3.desktop.ui.screens.studio.model.StudioCategory
import com.lagradost.cloudstream3.desktop.ui.screens.studio.model.StudioDetail
import com.lagradost.cloudstream3.desktop.ui.screens.studio.model.StudioMediaItem
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig

@Composable
fun StudioScreen(
    name: String,
    companyId: Int? = null,
    logoUrl: String? = null,
    originCountry: String? = null,
    isNetwork: Boolean = false,
    backdropUrl: String? = null,
    onBack: () -> Unit,
    onNavigate: (Config) -> Unit,
    viewModel: StudioViewModel = remember { StudioViewModel() },
) {
    val uiState by viewModel.uiState.collectAsState()
    val theme = LocalDesktopTheme.current

    LaunchedEffect(name, companyId, isNetwork) {
        viewModel.loadStudio(name, companyId, isNetwork)
    }

    DesktopDrilldownScaffold(
        onBack = onBack,
        backgroundOverlay = {
            AmbientBlurredBackdrop(
                backdropUrl = backdropUrl?.takeIf { it.isNotBlank() }
                    ?: uiState.studioDetail?.allTitles?.firstOrNull { !it.backdropUrl.isNullOrBlank() }?.backdropUrl,
            )
        },
        dialogs = {
            uiState.selectedItemForMatch?.let { selectedItem ->
                val exploreItem = remember(selectedItem) {
                    ExploreItem(
                        id = selectedItem.tmdbId.toString(),
                        type = if (selectedItem.mediaType == TvType.TvSeries) "series" else "movie",
                        name = selectedItem.title,
                        posterUrl = selectedItem.posterUrl,
                        backgroundUrl = selectedItem.backdropUrl,
                        releaseYear = selectedItem.releaseYear,
                        description = selectedItem.overview,
                        rating = selectedItem.voteAverage,
                        tmdbId = selectedItem.tmdbId,
                    )
                }
                ExploreProviderDialog(
                    item = exploreItem,
                    matches = uiState.providerMatches,
                    isSearching = uiState.isSearchingProviders,
                    onRefresh = { viewModel.onEvent(StudioUiEvent.SelectItemForMatch(selectedItem)) },
                    onDismissRequest = { viewModel.onEvent(StudioUiEvent.CloseProviderPicker) },
                    onOpenAddonMode = { item ->
                        viewModel.onEvent(StudioUiEvent.CloseProviderPicker)
                        onNavigate(
                            Config.Details(
                                providerName = "Stremio",
                                url = "stremio://${item.type}/${item.id}",
                                preloadedName = item.name,
                                preloadedPoster = item.posterUrl,
                                preloadedBg = item.backgroundUrl,
                            ),
                        )
                    },
                    onOpenDetails = { providerName, url, title ->
                        viewModel.onEvent(StudioUiEvent.CloseProviderPicker)
                        onNavigate(
                            Config.Details(
                                providerName = providerName,
                                url = url,
                                preloadedName = title,
                                preloadedPoster = selectedItem.posterUrl,
                                preloadedBg = selectedItem.backdropUrl,
                            ),
                        )
                    },
                )
            }
        },
    ) {
        if (uiState.isLoading) {
            com.lagradost.cloudstream3.desktop.ui.components.SkeletonSplitMediaCatalog(
                sidebarWidth = 415.dp,
                portraitAspectRatio = 16f / 9f,
            )
        } else if (uiState.error != null && uiState.studioDetail == null) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = if (uiState.isNetwork) Icons.Default.Tv else Icons.Default.Business,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = theme.TextMuted.copy(alpha = 0.5f),
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = uiState.error ?: "No information available",
                    style = MaterialTheme.typography.titleMedium,
                    color = theme.TextMuted,
                )
                Spacer(modifier = Modifier.height(16.dp))
                com.lagradost.cloudstream3.desktop.ui.components.DesktopButton(
                    onClick = { viewModel.onEvent(StudioUiEvent.Retry) },
                    colors = ButtonDefaults.buttonColors(containerColor = theme.Accent),
                ) {
                    Text("Retry", color = Color.White)
                }
            }
        } else {
            val detail = uiState.studioDetail ?: return@DesktopDrilldownScaffold
            SplitCatalogLayout(
                sidebarContent = { isScrollable ->
                    StudioHeroSidebar(
                        detail = detail,
                        fallbackLogo = logoUrl,
                        fallbackCountry = originCountry,
                        isScrollable = isScrollable,
                        modifier = if (isScrollable) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
                    )
                },
                catalogContent = {
                    StudioCatalogSection(
                        uiState = uiState,
                        onSelectCategory = { viewModel.onEvent(StudioUiEvent.SelectCategory(it)) },
                        onItemClick = { viewModel.onEvent(StudioUiEvent.SelectItemForMatch(it)) },
                    )
                },
            )
        }
    }
}

@Composable
private fun StudioHeroSidebar(
    detail: StudioDetail,
    fallbackLogo: String?,
    fallbackCountry: String?,
    isScrollable: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    var isDescExpanded by remember { mutableStateOf(false) }

    SplitSidebarScrollPane(
        isScrollable = isScrollable,
        modifier = modifier,
    ) {
        val logoShape = RoundedCornerShape(16.dp)
        // Frosted light-neutral card preserves dark TMDB studio/network wordmarks on dark and OLED themes.
        Surface(
            shape = logoShape,
            color = Color(0xFFF1F5F9),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
            modifier = Modifier
                .width(240.dp)
                .height(136.dp)
                .posterDepthEffect(shape = logoShape),
        ) {
            val logo = detail.logoUrl ?: fallbackLogo
            if (!logo.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = logo,
                        contentDescription = detail.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF1E293B)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (detail.isNetwork) Icons.Default.Tv else Icons.Default.Business,
                        contentDescription = null,
                        modifier = Modifier.size(54.dp),
                        tint = Color.White.copy(alpha = 0.6f),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        Text(
            text = detail.name,
            style = MaterialTheme.typography.headlineSmall.copy(
                fontWeight = FontWeight.Bold,
                shadow = getTextShadow(),
            ),
            color = theme.TextPrimary,
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(8.dp))

        DesktopBadgePill(
            text = if (detail.isNetwork) "Network" else "Production Studio",
            containerColor = theme.Accent.copy(alpha = 0.14f),
            contentColor = theme.Accent,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, theme.Accent.copy(alpha = 0.28f)),
            fontWeight = FontWeight.SemiBold,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        )

        Spacer(modifier = Modifier.height(20.dp))
        SplitSidebarDivider()
        Spacer(modifier = Modifier.height(20.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                text = if (detail.isNetwork) "Network Info" else "Studio Info",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    shadow = getTextShadow(),
                ),
                color = theme.TextPrimary,
            )

            Spacer(modifier = Modifier.height(12.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val country = detail.originCountry ?: fallbackCountry
                if (!country.isNullOrBlank()) {
                    SplitSidebarDetailRow(label = "Origin Country", value = country.uppercase())
                }

                if (!detail.headquarters.isNullOrBlank()) {
                    SplitSidebarDetailRow(label = "Headquarters", value = detail.headquarters)
                }

                val catalogSummary = if (detail.isNetwork && detail.movieTitles.isEmpty()) {
                    "${detail.tvTitles.size} TV Series"
                } else if (detail.tvTitles.isEmpty()) {
                    "${detail.movieTitles.size} Movies"
                } else {
                    "${detail.movieTitles.size} Movies • ${detail.tvTitles.size} TV Shows"
                }
                SplitSidebarDetailRow(label = "Catalog", value = catalogSummary)
            }
        }

        if (!detail.description.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(20.dp))
            SplitSidebarDivider()
            Spacer(modifier = Modifier.height(20.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.Start,
            ) {
                Text(
                    text = "About",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        shadow = getTextShadow(),
                    ),
                    color = theme.TextPrimary,
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = detail.description.replace("\r\n", "\n").trim(),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        lineHeight = 22.sp,
                        letterSpacing = 0.15.sp,
                        shadow = getTextShadow(),
                    ),
                    color = theme.TextPrimary.copy(alpha = 0.84f),
                    textAlign = TextAlign.Start,
                    maxLines = if (isDescExpanded) Int.MAX_VALUE else 7,
                    overflow = TextOverflow.Ellipsis,
                )

                if (detail.description.length > 280) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (isDescExpanded) "Show Less" else "Read More",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = theme.Accent,
                        modifier = Modifier
                            .clickable { isDescExpanded = !isDescExpanded }
                            .padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StudioCatalogSection(
    uiState: StudioUiState,
    onSelectCategory: (StudioCategory) -> Unit,
    onItemClick: (StudioMediaItem) -> Unit,
) {
    val detail = uiState.studioDetail ?: return
    val theme = LocalDesktopTheme.current
    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()
    val showMoviesTab = !detail.isNetwork || detail.movieTitles.isNotEmpty()
    val effectiveCategory = if (!showMoviesTab && uiState.selectedCategory == StudioCategory.MOVIES) {
        StudioCategory.ALL
    } else {
        uiState.selectedCategory
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SplitCatalogSectionHeader(
            title = "Catalog",
            totalCount = detail.allTitles.size,
        ) {
            SplitCategoryTabPill(
                title = "All",
                count = detail.allTitles.size,
                isSelected = effectiveCategory == StudioCategory.ALL,
                onClick = { onSelectCategory(StudioCategory.ALL) },
            )
            if (showMoviesTab) {
                SplitCategoryTabPill(
                    title = "Movies",
                    count = detail.movieTitles.size,
                    isSelected = effectiveCategory == StudioCategory.MOVIES,
                    onClick = { onSelectCategory(StudioCategory.MOVIES) },
                )
            }
            SplitCategoryTabPill(
                title = "TV Series",
                count = detail.tvTitles.size,
                isSelected = effectiveCategory == StudioCategory.TV_SHOWS,
                onClick = { onSelectCategory(StudioCategory.TV_SHOWS) },
            )
        }

        val reducedMotion = DesktopNavigationTransitions.rememberReducedMotion()
        val allGridState = rememberLazyGridState()
        val moviesGridState = rememberLazyGridState()
        val tvGridState = rememberLazyGridState()

        AnimatedContent(
            targetState = effectiveCategory,
            transitionSpec = { DesktopNavigationTransitions.peerContentTransform(reducedMotion) },
            label = "StudioCategoryTransition",
            modifier = Modifier.fillMaxSize(),
        ) { targetCategory ->
            val displayedTitles = when (targetCategory) {
                StudioCategory.ALL -> detail.allTitles
                StudioCategory.MOVIES -> detail.movieTitles
                StudioCategory.TV_SHOWS -> detail.tvTitles
            }
            val gridState = when (targetCategory) {
                StudioCategory.ALL -> allGridState
                StudioCategory.MOVIES -> moviesGridState
                StudioCategory.TV_SHOWS -> tvGridState
            }

            if (displayedTitles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No titles found in this category",
                        style = MaterialTheme.typography.bodyMedium,
                        color = theme.TextMuted,
                    )
                }
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(minSize = posterWidthDp.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .desktopDragScroll(gridState, Orientation.Vertical),
                        contentPadding = PaddingValues(end = 14.dp, bottom = 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        items(displayedTitles, key = { "${it.mediaType}-${it.tmdbId}" }) { item ->
                            val subtitleText = listOfNotNull(
                                if (item.mediaType == TvType.TvSeries) "TV Series" else "Movie",
                                item.releaseYear?.takeIf { it.isNotBlank() },
                            ).joinToString(" • ")
                            SplitCatalogPosterCard(
                                title = item.title,
                                posterUrl = item.posterUrl,
                                fallbackIcon = if (item.mediaType == TvType.TvSeries) Icons.Default.Tv else Icons.Default.Movie,
                                topStartBadge = item.releaseYear,
                                rating = item.voteAverage,
                                subtitle = subtitleText,
                                onClick = { onItemClick(item) },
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
