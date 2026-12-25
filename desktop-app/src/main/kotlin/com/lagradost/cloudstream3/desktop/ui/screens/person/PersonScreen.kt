package com.lagradost.cloudstream3.desktop.ui.screens.person

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.explore.models.ExploreItem
import com.lagradost.cloudstream3.desktop.explore.ui.ExploreProviderDialog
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
import com.lagradost.cloudstream3.desktop.ui.screens.person.model.FilmographyCategory
import com.lagradost.cloudstream3.desktop.ui.screens.person.model.PersonDetail
import com.lagradost.cloudstream3.desktop.ui.screens.person.model.PersonMediaCredit
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import java.time.LocalDate
import java.time.Period

@Composable
fun PersonScreen(
    name: String,
    image: String? = null,
    tmdbId: Int? = null,
    backdropUrl: String? = null,
    onBack: () -> Unit,
    onNavigate: (Config) -> Unit,
    viewModel: PersonViewModel = remember { PersonViewModel() },
) {
    val uiState by viewModel.uiState.collectAsState()
    val theme = LocalDesktopTheme.current

    LaunchedEffect(name, tmdbId) {
        viewModel.loadPerson(name, tmdbId)
    }

    DesktopDrilldownScaffold(
        onBack = onBack,
        backgroundOverlay = {
            AmbientBlurredBackdrop(
                backdropUrl = backdropUrl?.takeIf { it.isNotBlank() } ?: uiState.personDetail?.profileUrl ?: image,
            )
        },
        dialogs = {
            val selectedCredit = uiState.selectedCreditForMatch
            if (selectedCredit != null) {
                val exploreItem = remember(selectedCredit) {
                    ExploreItem(
                        id = selectedCredit.tmdbId.toString(),
                        type = if (selectedCredit.mediaType == TvType.TvSeries) "series" else "movie",
                        name = selectedCredit.title,
                        posterUrl = selectedCredit.posterUrl,
                        backgroundUrl = selectedCredit.backdropUrl,
                        releaseYear = selectedCredit.releaseYear,
                        description = selectedCredit.overview,
                        rating = selectedCredit.voteAverage,
                        tmdbId = selectedCredit.tmdbId,
                    )
                }
                ExploreProviderDialog(
                    item = exploreItem,
                    matches = uiState.providerMatches,
                    isSearching = uiState.isSearchingProviders,
                    onRefresh = { viewModel.onEvent(PersonUiEvent.SelectCreditForMatch(selectedCredit)) },
                    characterOrJob = selectedCredit.characterOrJob,
                    onDismissRequest = { viewModel.onEvent(PersonUiEvent.CloseProviderPicker) },
                    onOpenDetails = { providerName, url, title ->
                        viewModel.onEvent(PersonUiEvent.CloseProviderPicker)
                        onNavigate(
                            Config.Details(
                                providerName = providerName,
                                url = url,
                                preloadedName = title,
                                preloadedPoster = selectedCredit.posterUrl,
                                preloadedBg = selectedCredit.backdropUrl,
                            ),
                        )
                    },
                    onOpenAddonMode = { item ->
                        viewModel.onEvent(PersonUiEvent.CloseProviderPicker)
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
                )
            }
        },
    ) {
        if (uiState.isLoading) {
            com.lagradost.cloudstream3.desktop.ui.components.SkeletonSplitMediaCatalog(
                sidebarWidth = 415.dp,
                portraitAspectRatio = 2f / 3f,
            )
        } else if (uiState.error != null && uiState.personDetail == null) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Default.Person,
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
                    onClick = { viewModel.onEvent(PersonUiEvent.Retry) },
                    colors = ButtonDefaults.buttonColors(containerColor = theme.Accent),
                ) {
                    Text("Retry", color = Color.White)
                }
            }
        } else {
            val detail = uiState.personDetail ?: return@DesktopDrilldownScaffold
            SplitCatalogLayout(
                sidebarContent = { isScrollable ->
                    PersonHeroSidebar(
                        detail = detail,
                        fallbackImage = image,
                        isScrollable = isScrollable,
                        modifier = if (isScrollable) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
                    )
                },
                catalogContent = {
                    FilmographySection(
                        uiState = uiState,
                        onSelectCategory = { viewModel.onEvent(PersonUiEvent.SelectCategory(it)) },
                        onCreditClick = { viewModel.onEvent(PersonUiEvent.SelectCreditForMatch(it)) },
                    )
                },
            )
        }
    }
}

@Composable
private fun PersonHeroSidebar(
    detail: PersonDetail,
    fallbackImage: String?,
    isScrollable: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    SplitSidebarScrollPane(
        isScrollable = isScrollable,
        modifier = modifier,
    ) {
        val profileShapes = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopProfileShapes.current
        Surface(
            shape = profileShapes.hero,
            color = if (theme.isLightMode) theme.SurfaceCard else Color(0xFF141416),
            border = BorderStroke(
                1.dp,
                if (theme.isLightMode) theme.Divider else Color.White.copy(alpha = 0.12f),
            ),
            modifier = Modifier
                .width(240.dp)
                .aspectRatio(profileShapes.portraitAspectRatio)
                .posterDepthEffect(shape = profileShapes.hero),
        ) {
            val photoUrl = detail.profileUrl ?: fallbackImage
            if (!photoUrl.isNullOrBlank()) {
                AsyncImage(
                    model = photoUrl,
                    contentDescription = detail.name,
                    contentScale = ContentScale.Crop,
                    alignment = profileShapes.portraitAlignment,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        modifier = Modifier.size(76.dp),
                        tint = theme.TextMuted.copy(alpha = 0.4f),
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

        Spacer(modifier = Modifier.height(20.dp))
        SplitSidebarDivider()
        Spacer(modifier = Modifier.height(20.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                text = "Personal Info",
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
                if (!detail.birthday.isNullOrBlank()) {
                    SplitSidebarDetailRow(label = "Born", value = detail.birthday)
                }

                val age = calculateAge(detail.birthday, detail.deathday)
                if (age != null) {
                    val isDeceased = !detail.deathday.isNullOrBlank()
                    val ageLabel = if (isDeceased) "Age at Death" else "Age"
                    SplitSidebarDetailRow(label = ageLabel, value = "$age years old")
                }

                if (!detail.deathday.isNullOrBlank()) {
                    SplitSidebarDetailRow(label = "Died", value = detail.deathday)
                }

                if (!detail.placeOfBirth.isNullOrBlank()) {
                    SplitSidebarDetailRow(label = "Birthplace", value = detail.placeOfBirth)
                }

                SplitSidebarDetailRow(
                    label = "Credits",
                    value = "${detail.movieCredits.size} Movies • ${detail.tvCredits.size} TV Shows",
                )
            }
        }

        if (!detail.biography.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(20.dp))
            SplitSidebarDivider()
            Spacer(modifier = Modifier.height(20.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.Start,
            ) {
                Text(
                    text = "Biography",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        shadow = getTextShadow(),
                    ),
                    color = theme.TextPrimary,
                )

                Spacer(modifier = Modifier.height(12.dp))

                val cleanBio = remember(detail.biography) {
                    detail.biography.replace("\r\n", "\n").trim()
                }

                Text(
                    text = cleanBio,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        lineHeight = 22.sp,
                        letterSpacing = 0.15.sp,
                        shadow = getTextShadow(),
                    ),
                    color = theme.TextPrimary.copy(alpha = 0.84f),
                    textAlign = TextAlign.Start,
                )
            }
        }
    }
}

private fun calculateAge(birthDateStr: String?, deathDateStr: String? = null): String? {
    if (birthDateStr.isNullOrBlank()) return null
    return try {
        val birthDate = LocalDate.parse(birthDateStr.trim())
        val endDate = if (!deathDateStr.isNullOrBlank()) {
            LocalDate.parse(deathDateStr.trim())
        } else {
            LocalDate.now()
        }
        val years = Period.between(birthDate, endDate).years
        if (years >= 0) years.toString() else null
    } catch (_: Exception) {
        null
    }
}

@Composable
private fun FilmographySection(
    uiState: PersonUiState,
    onSelectCategory: (FilmographyCategory) -> Unit,
    onCreditClick: (PersonMediaCredit) -> Unit,
) {
    val detail = uiState.personDetail ?: return
    val theme = LocalDesktopTheme.current
    val posterWidthDp by AppearanceConfig.posterWidthDp.collectAsState()

    Column(modifier = Modifier.fillMaxSize()) {
        SplitCatalogSectionHeader(
            title = "Filmography",
            totalCount = detail.allCredits.size,
        ) {
            SplitCategoryTabPill(
                title = "All",
                count = detail.allCredits.size,
                isSelected = uiState.selectedCategory == FilmographyCategory.ALL,
                onClick = { onSelectCategory(FilmographyCategory.ALL) },
            )
            SplitCategoryTabPill(
                title = "Movies",
                count = detail.movieCredits.size,
                isSelected = uiState.selectedCategory == FilmographyCategory.MOVIES,
                onClick = { onSelectCategory(FilmographyCategory.MOVIES) },
            )
            SplitCategoryTabPill(
                title = "TV Shows",
                count = detail.tvCredits.size,
                isSelected = uiState.selectedCategory == FilmographyCategory.TV_SHOWS,
                onClick = { onSelectCategory(FilmographyCategory.TV_SHOWS) },
            )
        }

        val reducedMotion = DesktopNavigationTransitions.rememberReducedMotion()
        val allGridState = rememberLazyGridState()
        val moviesGridState = rememberLazyGridState()
        val tvGridState = rememberLazyGridState()

        AnimatedContent(
            targetState = uiState.selectedCategory,
            transitionSpec = { DesktopNavigationTransitions.peerContentTransform(reducedMotion) },
            label = "PersonFilmographyCategoryTransition",
            modifier = Modifier.fillMaxSize(),
        ) { targetCategory ->
            val displayedCredits = when (targetCategory) {
                FilmographyCategory.ALL -> detail.allCredits
                FilmographyCategory.MOVIES -> detail.movieCredits
                FilmographyCategory.TV_SHOWS -> detail.tvCredits
            }
            val gridState = when (targetCategory) {
                FilmographyCategory.ALL -> allGridState
                FilmographyCategory.MOVIES -> moviesGridState
                FilmographyCategory.TV_SHOWS -> tvGridState
            }

            if (displayedCredits.isEmpty()) {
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
                        itemsIndexed(
                            items = displayedCredits,
                            key = { index, credit -> "${credit.mediaType}-${credit.tmdbId}-$index" },
                        ) { _, credit ->
                            val subtitleText = listOfNotNull(
                                credit.characterOrJob?.takeIf { it.isNotBlank() },
                                credit.releaseYear?.takeIf { it.isNotBlank() },
                            ).joinToString(" • ")
                            SplitCatalogPosterCard(
                                title = credit.title,
                                posterUrl = credit.posterUrl,
                                fallbackIcon = if (credit.mediaType == TvType.TvSeries) Icons.Default.Tv else Icons.Default.Movie,
                                topStartBadge = credit.releaseYear,
                                rating = credit.voteAverage,
                                subtitle = subtitleText,
                                onClick = { onCreditClick(credit) },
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
