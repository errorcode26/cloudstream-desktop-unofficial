package com.lagradost.cloudstream3.desktop.ui.screens.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopNavigationTransitions
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.components.desktopFocusZone
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.components.desktopTextInputFocus
import com.lagradost.cloudstream3.desktop.ui.components.handleEscapeKey
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.settings.appearance.*

enum class LeafTab(val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    APPEARANCE("Appearance & Theme", Icons.Outlined.Palette),
    PLAYER("Playback & Media", Icons.Outlined.PlayCircle),
    STREAM_PRIORITIES("Stream Priorities", Icons.Outlined.Tune),
    AUDIO("Audio & Equalizer", Icons.Outlined.GraphicEq),
    SUBTITLES("Subtitles & Styling", Icons.Outlined.Subtitles),
    DOWNLOADS("Downloads Engine", Icons.Outlined.Download),
    ACCOUNTS("Profiles & Accounts", Icons.Outlined.AccountCircle),
    INTEGRATIONS("Metadata & Providers", Icons.Outlined.AutoAwesome),
    EXTENSIONS("Extensions & Sources", Icons.Outlined.Extension),
    ADDON_CATALOGS("Add-on Shelves", Icons.Outlined.Tune),
    NETWORK("Network & DNS", Icons.Outlined.Router),
    DEVELOPER("Developer & Logs", Icons.Outlined.Terminal),
    ADVANCED("Advanced & Storage", Icons.Outlined.FolderOpen),
    UPDATES("Updates", Icons.Outlined.SystemUpdateAlt),
    ABOUT("About", Icons.Outlined.Info),

    // Compatibility aliases for SettingsSearchIndex and legacy references
    THEME("Theme & Colors", Icons.Outlined.Palette),
    LAYOUT("Layout & Dock", Icons.Outlined.Palette),
    DETAILS("Details Page", Icons.Outlined.Palette),
    EFFECTS("Backdrop & Effects", Icons.Outlined.Palette),
    SHORTCUTS("Keyboard Shortcuts", Icons.Outlined.Keyboard),
    SUBTITLES_LEAF("Subtitles & Styling", Icons.Outlined.Subtitles),
    ADDONS("External Addons", Icons.Outlined.Extension),
}

// Keeps SettingsSearchIndex compiling without changes
typealias SettingsTab = LeafTab

enum class SettingsSubScreen(val title: String) {
    APPEARANCE_NAV_DOCK("Navigation & Dock"),
    APPEARANCE_THEME_WALLPAPER("Theme & Colors"),
    APPEARANCE_TYPOGRAPHY("Typography"),
    APPEARANCE_WALLPAPER_AMBIENCE("Wallpaper & Ambience"),
    APPEARANCE_POSTERS_BADGES("Posters & Cards"),
    APPEARANCE_HOME_FEED("Home Screen"),
    EXPLORE_CATALOGS("Explore & Catalog Shelves"),
    DETAILS_LAYOUT("Details Page Layout & Sections"),
    POSTER_EDITOR("Poster Studio"),
    PLAYER_RENDERING_ENGINE("Video & Hardware Engine"),
    PLAYER_AUDIO_EQ("Audio Processing & Equalizer"),
    PLAYER_AUTOPLAY_SKIP("Auto-Play & Skip Automation"),
    PLAYER_DOWNLOADS("Downloads & Storage Engine"),
    STREAM_PRIORITIES("Stream Scraping & Priorities"),
    SUBTITLES("Subtitle Styling Studio"),
    KEYBOARD_SHORTCUTS("Keyboard Shortcuts & Hotkeys"),
    INTEGRATIONS_TMDB("TMDB Engine Studio"),
    INTEGRATIONS_ANIME("Anime Engines Studio"),
    ACCOUNTS_ANILIST("AniList Account"),
    ACCOUNTS_MAL("MyAnimeList Account"),
    ACCOUNTS_SIMKL("SIMKL Account"),
}

object SettingsSession {
    var selectedLeaf by mutableStateOf(LeafTab.APPEARANCE)
    var activeSubScreen by mutableStateOf<SettingsSubScreen?>(null)
    var highlightedSetting by mutableStateOf<String?>(null)
    val settingsViewModel by lazy { SettingsViewModel() }
}

internal val MAIN_NAV_ITEMS: List<LeafTab> = listOf(
    LeafTab.APPEARANCE,
    LeafTab.PLAYER,
    LeafTab.ACCOUNTS,
    LeafTab.INTEGRATIONS,
    LeafTab.EXTENSIONS,
    LeafTab.NETWORK,
    LeafTab.DEVELOPER,
    LeafTab.ADVANCED,
)

internal val BOTTOM_NAV_ITEMS: List<LeafTab> = listOf(
    LeafTab.UPDATES,
    LeafTab.ABOUT,
)

@OptIn(androidx.compose.animation.ExperimentalAnimationApi::class)
@Composable
fun ComposeSettingsScreen(
    onNavigate: (Config) -> Unit,
    viewModel: com.lagradost.cloudstream3.desktop.ui.screens.settings.PluginSettingsViewModel? = null,
) {
    var selectedLeaf by SettingsSession::selectedLeaf
    var activeSubScreen by SettingsSession::activeSubScreen
    val settingsViewModel = SettingsSession.settingsViewModel
    val reducedMotion = DesktopNavigationTransitions.rememberReducedMotion()
    val isPosterEditorOpen = activeSubScreen == SettingsSubScreen.POSTER_EDITOR

    AnimatedContent(
        targetState = isPosterEditorOpen,
        transitionSpec = {
            DesktopNavigationTransitions.focusCanvasTransform(
                entering = targetState,
                reducedMotion = reducedMotion,
            )
        },
        label = "SettingsPosterEditorTransition",
        modifier = Modifier.fillMaxSize(),
    ) { posterEditorOpen ->
        FocusLayerBoundary(
            active = (posterEditorOpen == isPosterEditorOpen),
            restoreFocus = false,
            modifier = Modifier.fillMaxSize(),
        ) {
    if (posterEditorOpen) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .handleEscapeKey { activeSubScreen = null },
        ) {
            SettingsPosterEditorScreen(onBack = { activeSubScreen = null })
        }
    } else {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .handleEscapeKey(enabled = activeSubScreen != null) {
                    activeSubScreen = null
                },
        ) {
            val isCompactHeight = maxHeight < 780.dp
            val isCompactWidth = maxWidth < 1000.dp
            val screenHorizontalPadding = if (isCompactWidth) 6.dp else com.lagradost.cloudstream3.desktop.ui.DesktopDimens.TabInnerHorizontalPadding
            val screenVerticalPadding = if (isCompactHeight) 6.dp else com.lagradost.cloudstream3.desktop.ui.DesktopDimens.TabInnerVerticalPadding
            val titleBottomPadding = if (isCompactHeight) 10.dp else 20.dp
            val searchBottomPadding = if (isCompactHeight) 8.dp else 14.dp
            val itemVerticalPadding = if (isCompactHeight) 5.dp else 9.dp
            val dividerVerticalPadding = if (isCompactHeight) 4.dp else 8.dp
            val rightPaneStartPadding = if (isCompactWidth) 14.dp else 24.dp

            val leftPaneRequester = remember { androidx.compose.ui.focus.FocusRequester() }
            val rightPaneRequester = remember { androidx.compose.ui.focus.FocusRequester() }

            Row(modifier = Modifier.fillMaxSize().padding(horizontal = screenHorizontalPadding, vertical = screenVerticalPadding)) {
                val theme = LocalDesktopTheme.current
                val sidebarWidth = if (isCompactWidth) 208.dp else 244.dp
                val railShape = RoundedCornerShape(20.dp)
                val railColor = when {
                    theme.isLightMode -> theme.SurfaceCard.copy(alpha = 0.94f)
                    theme.isAmoled -> Color(0xFF0A0A0D)
                    else -> theme.SurfaceCard.copy(alpha = theme.cardOpacity.coerceAtLeast(0.76f))
                }
                val railBorder = when {
                    theme.isLightMode -> theme.Divider
                    theme.isAmoled -> Color.White.copy(alpha = 0.10f)
                    else -> Color.White.copy(alpha = 0.07f)
                }

                // ── Left Pane ─────────────────────────────────────────────
                Surface(
                    shape = railShape,
                    color = railColor,
                    border = BorderStroke(0.75.dp, railBorder),
                    modifier = Modifier
                        .width(sidebarWidth)
                        .fillMaxHeight()
                        .desktopFocusZone(
                            zoneRequester = leftPaneRequester,
                            restoreFocus = true,
                            right = rightPaneRequester,
                        ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                    ) {
                    Text(
                        text = "Settings",
                        style = if (isCompactHeight) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(bottom = titleBottomPadding, start = 8.dp),
                    )

                    var searchQuery by remember { mutableStateOf("") }

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text("Search...", color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), fontSize = 13.sp)
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                DesktopIconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(20.dp)) {
                                    Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(13.dp))
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = searchBottomPadding)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(12.dp),
                            )
                            .desktopTextInputFocus(
                                shape = RoundedCornerShape(12.dp),
                                singleLine = true,
                            ) {
                                if (searchQuery.isNotEmpty()) {
                                    searchQuery = ""
                                    true
                                } else {
                                    false
                                }
                            },
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.20f),
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )

                    if (searchQuery.isNotBlank()) {
                        val query = searchQuery.lowercase()
                        val results = remember(query) {
                            SettingsSearchIndex.searchIndex.filter {
                                it.title.lowercase().contains(query) || it.keywords.any { kw -> kw.lowercase().contains(query) }
                            }
                        }
                        if (results.isEmpty()) {
                            Text(
                                "No results.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(start = 8.dp, top = 4.dp),
                            )
                        } else {
                            val searchScrollState = rememberScrollState()
                            Box(modifier = Modifier.fillMaxSize()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .desktopDragScroll(searchScrollState, Orientation.Vertical)
                                        .verticalScroll(searchScrollState)
                                        .padding(end = 6.dp),
                                ) {
                                    results.forEach { result ->
                                        val breadcrumb = if (result.subScreen != null) "${result.tab.title} > ${result.subScreen.title}" else result.tab.title

                                        val resultInteraction = remember { MutableInteractionSource() }
                                        val resultShape = MaterialTheme.shapes.medium
                                        Surface(
                                            onClick = {
                                                selectedLeaf = result.tab
                                                activeSubScreen = result.subScreen
                                                SettingsSession.highlightedSetting = result.uiLabel
                                                searchQuery = ""
                                            },
                                            interactionSource = resultInteraction,
                                            shape = resultShape,
                                            color = Color.Transparent,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(bottom = 4.dp)
                                                .desktopInteractiveFocus(
                                                    interactionSource = resultInteraction,
                                                    shape = resultShape,
                                                ),
                                        ) {
                                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                                Text(
                                                    result.title,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    fontWeight = FontWeight.Medium,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                )
                                                Text(
                                                    breadcrumb,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    modifier = Modifier.padding(top = 1.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar(
                                    scrollState = searchScrollState,
                                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                )
                            }
                        }
                    } else {
                        val navScrollState = rememberScrollState()
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .desktopDragScroll(navScrollState, Orientation.Vertical)
                                    .verticalScroll(navScrollState)
                                    .padding(end = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 1.dp else 2.dp),
                            ) {
                                MAIN_NAV_ITEMS.forEach { tab ->
                                    SidebarLeafItem(
                                        title = tab.title,
                                        icon = tab.icon,
                                        isSelected = selectedLeaf == tab && activeSubScreen == null,
                                        verticalPadding = itemVerticalPadding,
                                        onClick = {
                                            selectedLeaf = tab
                                            activeSubScreen = null
                                        },
                                    )
                                }

                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = dividerVerticalPadding),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                )

                                BOTTOM_NAV_ITEMS.forEach { tab ->
                                    SidebarLeafItem(
                                        title = tab.title,
                                        icon = tab.icon,
                                        isSelected = selectedLeaf == tab && activeSubScreen == null,
                                        verticalPadding = itemVerticalPadding,
                                        onClick = {
                                            selectedLeaf = tab
                                            activeSubScreen = null
                                        },
                                    )
                                }
                            }
                            com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar(
                                scrollState = navScrollState,
                                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                            )
                        }
                    }
                    }
                }

                // ── Right Pane ────────────────────────────────────────────
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(start = rightPaneStartPadding)
                        .desktopFocusZone(
                            zoneRequester = rightPaneRequester,
                            restoreFocus = false,
                            left = leftPaneRequester,
                        ),
                    contentAlignment = Alignment.TopStart,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AnimatedContent(
                            targetState = activeSubScreen,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = {
                                DesktopNavigationTransitions.directionalContentTransform(
                                    isForward = targetState != null,
                                    reducedMotion = reducedMotion,
                                )
                            },
                            label = "SettingsSubScreenTransition",
                        ) { currentSubScreen ->
                            FocusLayerBoundary(
                                active = (currentSubScreen == activeSubScreen),
                                restoreFocus = false,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                            if (currentSubScreen != null) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        com.lagradost.cloudstream3.desktop.ui.components.DesktopInlineBackButton(
                                            onClick = { activeSubScreen = null },
                                        )

                                        Column {
                                            Text(
                                                text = "${SettingsSession.selectedLeaf.title}  ›  ${currentSubScreen.title}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Text(
                                                text = currentSubScreen.title,
                                                style = MaterialTheme.typography.titleLarge,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }

                                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                        when (currentSubScreen) {
                                            SettingsSubScreen.APPEARANCE_NAV_DOCK -> SettingsNavDockScreen()
                                            SettingsSubScreen.APPEARANCE_THEME_WALLPAPER -> SettingsThemeWallpaperScreen()
                                            SettingsSubScreen.APPEARANCE_TYPOGRAPHY -> SettingsTypographyScreen()
                                            SettingsSubScreen.APPEARANCE_WALLPAPER_AMBIENCE -> SettingsWallpaperAmbienceScreen()
                                            SettingsSubScreen.APPEARANCE_POSTERS_BADGES -> SettingsPostersBadgesScreen(onNavigateToSubScreen = { activeSubScreen = it })
                                            SettingsSubScreen.APPEARANCE_HOME_FEED -> SettingsHomeFeedScreen(onNavigateToSubScreen = { activeSubScreen = it })
                                            SettingsSubScreen.EXPLORE_CATALOGS -> SettingsExploreCatalogsScreen(onNavigate = onNavigate)
                                            SettingsSubScreen.DETAILS_LAYOUT -> SettingsDetailsSectionsScreen()
                                            SettingsSubScreen.POSTER_EDITOR -> SettingsPosterEditorScreen(onBack = { activeSubScreen = null })
                                            SettingsSubScreen.PLAYER_RENDERING_ENGINE -> SettingsPlayerRenderingScreen(viewModel = settingsViewModel)
                                            SettingsSubScreen.PLAYER_AUDIO_EQ -> SettingsPlayerAudioScreen(viewModel = settingsViewModel)
                                            SettingsSubScreen.PLAYER_AUTOPLAY_SKIP -> SettingsPlayerAutoPlayScreen(viewModel = settingsViewModel)
                                            SettingsSubScreen.PLAYER_DOWNLOADS -> SettingsPlayerDownloadsScreen(viewModel = settingsViewModel)
                                            SettingsSubScreen.STREAM_PRIORITIES -> SettingsStreamPrioritiesScreen(viewModel = settingsViewModel)
                                            SettingsSubScreen.SUBTITLES -> SettingsSubtitleEditorScreen(viewModel = settingsViewModel)
                                            SettingsSubScreen.KEYBOARD_SHORTCUTS -> SettingsShortcutsScreen()
                                            SettingsSubScreen.INTEGRATIONS_TMDB -> SettingsTmdbScreen()
                                            SettingsSubScreen.INTEGRATIONS_ANIME -> SettingsAnimeScreen()
                                            SettingsSubScreen.ACCOUNTS_ANILIST,
                                            SettingsSubScreen.ACCOUNTS_MAL,
                                            SettingsSubScreen.ACCOUNTS_SIMKL -> {
                                                val trackerId = when (currentSubScreen) {
                                                    SettingsSubScreen.ACCOUNTS_MAL -> com.lagradost.cloudstream3.desktop.tracking.TrackerIds.MAL
                                                    SettingsSubScreen.ACCOUNTS_SIMKL -> com.lagradost.cloudstream3.desktop.tracking.TrackerIds.SIMKL
                                                    else -> com.lagradost.cloudstream3.desktop.tracking.TrackerIds.ANILIST
                                                }
                                                val trackerAccountVm = remember(trackerId) {
                                                    com.lagradost.cloudstream3.desktop.ui.screens.library.LibraryTrackerViewModel(trackerId = trackerId)
                                                }
                                                DisposableEffect(trackerAccountVm) {
                                                    onDispose { trackerAccountVm.dispose() }
                                                }
                                                com.lagradost.cloudstream3.desktop.ui.screens.library.dialogs.SettingsTrackerAccountScreen(
                                                    viewModel = trackerAccountVm,
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                AnimatedContent(
                                    targetState = selectedLeaf,
                                    transitionSpec = {
                                        DesktopNavigationTransitions.peerContentTransform(reducedMotion)
                                    },
                                    label = "SettingsLeafTransition",
                                    modifier = Modifier.fillMaxSize(),
                                ) { currentLeaf ->
                                    FocusLayerBoundary(
                                        active = (currentLeaf == selectedLeaf),
                                        restoreFocus = false,
                                        modifier = Modifier.fillMaxSize(),
                                    ) {
                                    when (currentLeaf) {
                                        LeafTab.APPEARANCE -> SettingsAppearanceScreen(onNavigateToSubScreen = { activeSubScreen = it })
                                        LeafTab.LAYOUT -> SettingsNavDockScreen()
                                        LeafTab.PLAYER -> SettingsPlayerHubScreen(viewModel = settingsViewModel, onNavigateToSubScreen = { activeSubScreen = it })
                                        LeafTab.STREAM_PRIORITIES -> SettingsStreamPrioritiesScreen(viewModel = settingsViewModel)
                                        LeafTab.AUDIO -> SettingsPlayerAudioScreen(viewModel = settingsViewModel)
                                        LeafTab.SUBTITLES,
                                        LeafTab.SUBTITLES_LEAF,
                                        -> SettingsSubtitleEditorScreen(viewModel = settingsViewModel)
                                        LeafTab.DOWNLOADS -> SettingsPlayerDownloadsScreen(viewModel = settingsViewModel)
                                        LeafTab.ADVANCED -> SettingsAdvancedScreen(viewModel = settingsViewModel)
                                        LeafTab.ACCOUNTS -> SettingsAccounts(
                                            viewModel = settingsViewModel,
                                            onNavigate = onNavigate,
                                            onNavigateToSubScreen = { activeSubScreen = it },
                                        )
                                        LeafTab.INTEGRATIONS -> SettingsIntegrations(onNavigateToSubScreen = { activeSubScreen = it })
                                        LeafTab.ADDON_CATALOGS -> SettingsExploreCatalogsScreen(onNavigate = onNavigate)
                                        LeafTab.EXTENSIONS,
                                        LeafTab.ADDONS,
                                        -> SettingsExtensions(
                                            onNavigate = onNavigate,
                                            initialTab = if (currentLeaf == LeafTab.ADDONS) 3 else 0,
                                        )
                                        LeafTab.NETWORK -> SettingsNetworkScreen(viewModel = settingsViewModel)
                                        LeafTab.DEVELOPER -> SettingsDeveloper(viewModel = settingsViewModel)
                                        LeafTab.UPDATES -> SettingsUpdatesScreen(viewModel = settingsViewModel)
                                        LeafTab.ABOUT -> SettingsAboutScreen()
                                        LeafTab.THEME -> SettingsThemeWallpaperScreen()
                                        LeafTab.DETAILS -> SettingsDetailsSectionsScreen()
                                        LeafTab.EFFECTS -> SettingsHomeFeedScreen(onNavigateToSubScreen = { activeSubScreen = it })
                                        LeafTab.SHORTCUTS -> SettingsShortcutsScreen()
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
    }
        }
    }
}

@Composable
private fun SidebarLeafItem(
    title: String,
    icon: ImageVector,
    isSelected: Boolean,
    verticalPadding: androidx.compose.ui.unit.Dp = 9.dp,
    onClick: () -> Unit,
) {
    val itemInteraction = remember { MutableInteractionSource() }
    val isHovered by itemInteraction.collectIsHoveredAsState()
    val itemShape = RoundedCornerShape(12.dp)
    val primary = MaterialTheme.colorScheme.primary
    val containerColor = when {
        isSelected -> primary.copy(alpha = 0.14f)
        isHovered -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
        else -> Color.Transparent
    }
    Surface(
        onClick = onClick,
        interactionSource = itemInteraction,
        shape = itemShape,
        color = containerColor,
        modifier = Modifier
            .fillMaxWidth()
            .hoverable(itemInteraction)
            .desktopInteractiveFocus(interactionSource = itemInteraction, shape = itemShape),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = verticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (isSelected) primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = if (isSelected) {
                        primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                    },
                )
            }
            Text(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
