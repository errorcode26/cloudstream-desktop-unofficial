package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.profile.ProfileAvatar
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.profile.contract.ProfileUiEvent
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.ui.theme.ClockDisplayMode
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes
import com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler
import com.lagradost.cloudstream3.desktop.utils.appScope
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TopBar(
    isHome: Boolean,
    homeUiState: com.lagradost.cloudstream3.desktop.ui.screens.home.contract.HomeUiState? = null,
    homeActionDispatcher: ((com.lagradost.cloudstream3.desktop.ui.screens.home.contract.HomeUiEvent) -> Unit)? = null,
    onBack: () -> Unit = {},
    onOpenProfileManager: (() -> Unit)? = null,
    showDock: Boolean = false,
    currentTitle: String = "",
    onNavigate: (com.lagradost.cloudstream3.desktop.ui.navigation.Config) -> Unit = {},
    onSearchClick: () -> Unit = {},
) {
    val dockPosition by AppearanceConfig.dockPosition.collectAsState()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val isCompact = maxWidth < 600.dp
        val effectiveDockPosition = if (isCompact) com.lagradost.cloudstream3.desktop.ui.DockPosition.BOTTOM else dockPosition
        val isTopDock = effectiveDockPosition == com.lagradost.cloudstream3.desktop.ui.DockPosition.TOP && !isCompact && showDock
        val navPaddingStart = if (isCompact) {
            com.lagradost.cloudstream3.desktop.ui.DesktopDimens.TopChromeCompactHorizontalPadding
        } else {
            com.lagradost.cloudstream3.desktop.ui.DesktopDimens.TopChromeHorizontalPadding
        }
        val navPaddingEnd = navPaddingStart
        // Aligns 42dp edge pills with DesktopDimens.TopChromeTopPadding (20dp normal / 12dp compact).
        val navPaddingTop = if (isCompact) {
            com.lagradost.cloudstream3.desktop.ui.DesktopDimens.TopChromeCompactTopPadding
        } else {
            (com.lagradost.cloudstream3.desktop.ui.DesktopDimens.TopChromeTopPadding - 5.dp).coerceAtLeast(0.dp)
        }
        val navPaddingBottom = if (isCompact) 6.dp else 7.dp

        val navStyle by AppearanceConfig.navigationStyle.collectAsState()
        val isSeamless = navStyle == com.lagradost.cloudstream3.desktop.ui.theme.NavigationStyle.SEAMLESS_BAR
        val isSeamlessTop = isTopDock && isSeamless

        val hazeState = com.lagradost.cloudstream3.desktop.ui.LocalHazeState.current
        val theme = LocalDesktopTheme.current
        val isLightMode = theme.isLightMode
        val amoledMode = theme.isAmoled
        val performanceMode by AppearanceConfig.performanceModeEnabled.collectAsState()

        val shouldHaveBackground = isSeamlessTop

        val targetBlurRadius by androidx.compose.animation.core.animateDpAsState(
            targetValue = if (shouldHaveBackground) 24.dp else 0.dp,
            animationSpec = androidx.compose.animation.core.tween(250),
        )
        val targetTintAlpha by androidx.compose.animation.core.animateFloatAsState(
            targetValue = if (isSeamlessTop) {
                if (amoledMode) 0.94f else 0.85f
            } else {
                0.0f
            },
            animationSpec = androidx.compose.animation.core.tween(250),
        )

        val tintColor = when {
            isLightMode -> theme.SurfaceCard
            amoledMode -> Color.Black
            else -> Color(0xFF0F0F14)
        }

        val glassBase = when {
            isLightMode -> theme.SurfaceElevated
            amoledMode -> Color.Black
            else -> Color(0xFF14141A)
        }
        val glassGradient = if (amoledMode) {
            androidx.compose.ui.graphics.SolidColor(Color.Black)
        } else {
            androidx.compose.ui.graphics.Brush.linearGradient(
                colors = listOf(
                    glassBase.copy(alpha = 0.75f),
                    glassBase.copy(alpha = 0.60f),
                ),
            )
        }
        val borderGradient = if (amoledMode) {
            androidx.compose.ui.graphics.SolidColor(Color.White.copy(alpha = 0.12f))
        } else {
            androidx.compose.ui.graphics.Brush.linearGradient(
                colors = listOf(
                    if (isLightMode) theme.Divider.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.35f),
                    if (isLightMode) theme.Divider.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.15f),
                ),
            )
        }

        val hazeModifier = if (hazeState != null && targetBlurRadius > 0.dp && !amoledMode && !performanceMode) {
            Modifier.hazeEffect(
                state = hazeState,
                style = dev.chrisbanes.haze.HazeStyle(
                    backgroundColor = tintColor.copy(alpha = 0.65f),
                    tint = dev.chrisbanes.haze.HazeTint(tintColor.copy(alpha = 0.65f)),
                    blurRadius = targetBlurRadius,
                    noiseFactor = 0f,
                ),
            )
        } else {
            Modifier
        }

        val borderModifier = if (targetTintAlpha > 0.05f) {
            Modifier.drawWithCache {
                onDrawWithContent {
                    drawContent()
                    drawLine(
                        color = if (isLightMode) theme.Divider else Color.White.copy(alpha = 0.12f),
                        start = Offset(0f, size.height),
                        end = Offset(size.width, size.height),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }
        } else {
            Modifier
        }

        val backgroundModifier = if (targetTintAlpha > 0.01f) {
            Modifier.background(tintColor.copy(alpha = targetTintAlpha))
        } else {
            Modifier
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(backgroundModifier)
                .then(hazeModifier)
                .then(borderModifier)
                .pointerInput(Unit) {
                    detectTapGestures { }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = navPaddingStart, end = navPaddingEnd, top = navPaddingTop, bottom = navPaddingBottom)
                    .height(if (isCompact) 42.dp else 52.dp),
            ) {
                // Top-Left: Clock & Date Widget anchored to corner
                if (!isCompact) {
                    Box(modifier = Modifier.align(Alignment.CenterStart)) {
                        ClockWidget(alignment = Alignment.Start)
                    }
                }

                if (isTopDock) {
                    // Center: 100% Window-Centered Navigation Dock (Seamless or Floating Island Pill)
                    Box(
                        modifier = Modifier.align(Alignment.Center),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSeamless) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DockItemsList(
                                    currentTitle = currentTitle,
                                    isHorizontal = true,
                                    indicatorAtTop = true,
                                    onNavigate = onNavigate,
                                    onSearchClick = onSearchClick,
                                )
                                Box(
                                    modifier = Modifier
                                        .height(20.dp)
                                        .width(1.dp)
                                        .background(if (isLightMode) theme.Divider else Color.White.copy(alpha = 0.2f)),
                                )
                                com.lagradost.cloudstream3.desktop.ui.components.DockProfileAvatar(
                                    isExpanded = false,
                                    isHorizontal = true,
                                    onOpenProfileManager = onOpenProfileManager,
                                )
                            }
                        } else {
                            val topDockHazeModifier = if (hazeState != null && !amoledMode && !performanceMode) {
                                Modifier.hazeEffect(
                                    state = hazeState,
                                    style = dev.chrisbanes.haze.HazeStyle(
                                        backgroundColor = if (isLightMode) Color(0xFFF0F0F4).copy(alpha = 0.50f) else Color(0xFF14141A).copy(alpha = 0.35f),
                                        tint = dev.chrisbanes.haze.HazeTint(if (isLightMode) Color.White.copy(alpha = 0.35f) else Color(0xFF0F0F14).copy(alpha = 0.40f)),
                                        blurRadius = 24.dp,
                                        noiseFactor = 0.05f,
                                    ),
                                )
                            } else {
                                Modifier
                            }

                            val pillShape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp)
                            Box(
                                modifier = Modifier
                                    .height(52.dp)
                                    .wrapContentWidth()
                                    .shadow(
                                        elevation = 16.dp,
                                        shape = pillShape,
                                        clip = false,
                                        ambientColor = Color.Transparent,
                                        spotColor = Color.Black.copy(alpha = 0.35f),
                                    ),
                            ) {
                                // Main Glass Pill Container
                                Box(
                                    modifier = Modifier
                                        .clip(pillShape)
                                        .then(topDockHazeModifier)
                                        .then(
                                            if (hazeState != null && !amoledMode && !performanceMode) {
                                                Modifier.background(
                                                    Brush.verticalGradient(
                                                        listOf(
                                                            Color.White.copy(alpha = if (isLightMode) 0.15f else 0.06f),
                                                            Color.White.copy(alpha = if (isLightMode) 0.05f else 0.02f),
                                                        ),
                                                    ),
                                                )
                                            } else {
                                                Modifier.background(glassGradient)
                                            },
                                        )
                                        .border(1.2.dp, borderGradient, pillShape)
                                        .pointerInput(Unit) {
                                            detectTapGestures { }
                                        },
                                    ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        DockItemsList(
                                            currentTitle = currentTitle,
                                            isHorizontal = true,
                                            indicatorAtTop = false,
                                            onNavigate = onNavigate,
                                            onSearchClick = onSearchClick,
                                        )
                                        Box(
                                            modifier = Modifier
                                                .height(20.dp)
                                                .width(1.dp)
                                                .background(if (isLightMode) theme.Divider else Color.White.copy(alpha = 0.2f)),
                                        )
                                        com.lagradost.cloudstream3.desktop.ui.components.DockProfileAvatar(
                                            isExpanded = false,
                                            isHorizontal = true,
                                            onOpenProfileManager = onOpenProfileManager,
                                            onOpenCreateProfile = { onNavigate(Config.ProfileEdit(profileId = null, switchOnCreate = true)) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Top-Right: Home Actions & Profile Avatar Pill
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isCompact) 8.dp else 12.dp),
                ) {
                    TopBarDownloadPill()

                    TopBarDiscordButton()

                    TopBarNotificationCenter()

                    if (isHome && homeUiState != null && homeUiState.providers.isNotEmpty()) {
                        TopBarProviderPill(
                            homeUiState = homeUiState,
                            homeActionDispatcher = homeActionDispatcher,
                        )
                    }

                    TopBarProfilePill(
                        onOpenProfileManager = onOpenProfileManager,
                        onNavigate = onNavigate,
                    )

                    FullscreenToggleButton()
                }
            }
        }
    }
}

@Composable
private fun TopBarDiscordButton() {
    val showDiscord by AppearanceConfig.topBarShowDiscord.collectAsState()
    if (!showDiscord) return

    val scope = rememberCoroutineScope()
    var isFlyoutOpen by remember { mutableStateOf(false) }

    val theme = LocalDesktopTheme.current
    val isLightMode = theme.isLightMode
    val isAmoled = theme.isAmoled
    val discordBlurple = Color(0xFF5865F2)
    val buttonBg = if (isLightMode) Color.White.copy(alpha = 0.85f) else Color(0xFF1E1E24).copy(alpha = 0.50f)
    val buttonBorder = if (isLightMode) Color.Black.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.12f)
    val hoverBorder = discordBlurple.copy(alpha = 0.65f)

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val buttonShape = LocalDesktopButtonShapes.current.icon

    Box {
        Surface(
            modifier = Modifier
                .size(42.dp)
                .clip(buttonShape)
                .desktopInteractiveFocus(interactionSource = interactionSource, shape = buttonShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = { isFlyoutOpen = !isFlyoutOpen },
                )
                .border(
                    1.dp,
                    if (isHovered || isFocused || isFlyoutOpen) hoverBorder else buttonBorder,
                    buttonShape,
                ),
            color = buttonBg,
            shape = buttonShape,
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = BrandIcons.Discord,
                    contentDescription = "Community Discord",
                    tint = if (isHovered || isFocused || isFlyoutOpen) discordBlurple else discordBlurple.copy(alpha = 0.90f),
                    modifier = Modifier.size(19.dp),
                )
            }
        }

        DropdownMenu(
            expanded = isFlyoutOpen,
            onDismissRequest = { isFlyoutOpen = false },
            modifier = Modifier
                .width(304.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    when {
                        isLightMode -> Color(0xFFFAFAFC)
                        isAmoled -> Color(0xFF0F0F12)
                        else -> Color(0xFF16161A)
                    },
                )
                .border(
                    1.dp,
                    if (isLightMode) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.12f),
                    RoundedCornerShape(16.dp),
                )
                .padding(12.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = discordBlurple.copy(alpha = 0.13f),
                    border = BorderStroke(1.dp, discordBlurple.copy(alpha = 0.30f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = discordBlurple.copy(alpha = 0.18f),
                            modifier = Modifier.size(38.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = BrandIcons.Discord,
                                    contentDescription = null,
                                    tint = discordBlurple,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Desktop Community Discord",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = DISCORD_INVITE_URL.removePrefix("https://"),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Text(
                    text = "Troubleshooting, alpha build updates, and desktop bug reports.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DesktopButton(
                        onClick = {
                            isFlyoutOpen = false
                            appScope.launch(Dispatchers.IO) {
                                openDiscordInvite()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = discordBlurple,
                            contentColor = Color.White,
                        ),
                        shape = LocalDesktopButtonShapes.current.compact,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open Discord", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }

                    DesktopOutlinedButton(
                        onClick = {
                            scope.launch {
                                val copied = withContext(Dispatchers.IO) {
                                    ExternalLinkHandler.copyToClipboard(DISCORD_INVITE_URL)
                                }
                                isFlyoutOpen = false
                                if (copied) {
                                    AppToastManager.showSuccess("Discord invite copied to clipboard")
                                } else {
                                    AppToastManager.showError("Failed to copy Discord invite")
                                }
                            }
                        },
                        shape = LocalDesktopButtonShapes.current.compact,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy Invite", fontSize = 12.5.sp)
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                val hideInteraction = remember { MutableInteractionSource() }
                val isHideHovered by hideInteraction.collectIsHoveredAsState()
                val isHideFocused by hideInteraction.collectIsKeyboardFocusedAsState()
                val hideRowShape = RoundedCornerShape(10.dp)
                Surface(
                    shape = hideRowShape,
                    color = if (isHideHovered || isHideFocused) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f) else Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(hideRowShape)
                        .desktopInteractiveFocus(interactionSource = hideInteraction, shape = hideRowShape)
                        .clickable(interactionSource = hideInteraction, indication = null) {
                            isFlyoutOpen = false
                            AppearanceConfig.setTopBarShowDiscord(false)
                            AppToastManager.showInfo("Discord button hidden (re-enable in Appearance → Home Screen)")
                        },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.VisibilityOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = "Hide from top bar",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopBarProfilePill(
    onOpenProfileManager: (() -> Unit)? = null,
    onNavigate: (Config) -> Unit = {},
) {
    val showProfile by AppearanceConfig.topBarShowProfile.collectAsState()
    if (!showProfile) return

    val showProfileName by AppearanceConfig.topBarShowProfileName.collectAsState()
    val profileViewModel = rememberProfileViewModel()
    val profileState by profileViewModel.uiState.collectAsState()
    val profiles = profileState.profiles
    val activeProfile = profileState.activeProfile

    var showProfileFlyout by remember { mutableStateOf(false) }
    ProfilePinDialogHost(profileViewModel, profileState)

    val isLightMode = LocalDesktopTheme.current.isLightMode
    val buttonBg = if (isLightMode) Color.White.copy(alpha = 0.85f) else Color(0xFF1E1E24).copy(alpha = 0.50f)
    val buttonBorder = if (isLightMode) Color.Black.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.12f)
    val hoverBorder = if (isLightMode) Color.Black.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.25f)

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val isExpanded = showProfileName || isHovered || isFocused || showProfileFlyout

    val buttonShapes = LocalDesktopButtonShapes.current
    val profileButtonShape = if (isExpanded) buttonShapes.medium else buttonShapes.icon

    Box {
        Surface(
            modifier = Modifier
                .height(42.dp)
                .clip(profileButtonShape)
                .desktopInteractiveFocus(interactionSource = interactionSource, shape = profileButtonShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = { showProfileFlyout = true },
                )
                .border(
                    1.dp,
                    if (isHovered || isFocused) hoverBorder else buttonBorder,
                    profileButtonShape,
                ),
            color = buttonBg,
            shape = profileButtonShape,
        ) {
            Row(
                modifier = Modifier
                    .padding(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProfileAvatar(
                    profile = activeProfile,
                    size = 36.dp,
                    shape = RoundedCornerShape(8.dp),
                    fontSize = 15.sp,
                )

                androidx.compose.animation.AnimatedVisibility(
                    visible = isExpanded,
                    enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)) + androidx.compose.animation.expandHorizontally(androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)),
                    exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)) + androidx.compose.animation.shrinkHorizontally(androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp),
                    ) {
                        Text(
                            text = activeProfile.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.Default.KeyboardArrowDown,
                            contentDescription = "Switch Profile",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        DropdownMenu(
            expanded = showProfileFlyout,
            onDismissRequest = { showProfileFlyout = false },
            modifier = Modifier
                .width(280.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (isLightMode) Color(0xFFFAFAFC) else Color(0xFF16161A))
                .border(1.dp, if (isLightMode) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                .padding(8.dp),
        ) {
            // 1. Hero Card (Current Active Profile)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ProfileAvatar(
                        profile = activeProfile,
                        size = 38.dp,
                        shape = RoundedCornerShape(9.dp),
                        fontSize = 15.sp,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeProfile.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(Color(0xFF4CAF50)))
                            Text(
                                text = if (activeProfile.isKids) "Kids Profile • Active" else "Active Profile",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            val otherProfiles = remember(profiles, activeProfile) { profiles.filter { it.id != activeProfile.id } }
            if (otherProfiles.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "SWITCH ACCOUNT",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    letterSpacing = 0.8.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
                Spacer(Modifier.height(4.dp))

                otherProfiles.forEach { profile ->
                    val rowInteractionSource = remember { MutableInteractionSource() }
                    val isRowHovered by rowInteractionSource.collectIsHoveredAsState()
                    val isRowFocused by rowInteractionSource.collectIsKeyboardFocusedAsState()
                    val rowHighlight = isRowHovered || isRowFocused
                    val rowShape = RoundedCornerShape(10.dp)

                    Surface(
                        shape = rowShape,
                        color = if (rowHighlight) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f) else Color.Transparent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .desktopInteractiveFocus(interactionSource = rowInteractionSource, shape = rowShape)
                            .clickable(interactionSource = rowInteractionSource, indication = null) {
                                showProfileFlyout = false
                                profileViewModel.onEvent(ProfileUiEvent.OnSelectProfile(profile.id))
                            },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ProfileAvatar(
                                profile = profile,
                                size = 28.dp,
                                shape = RoundedCornerShape(7.dp),
                                fontSize = 12.sp,
                            )
                            Text(
                                text = profile.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (rowHighlight) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (rowHighlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                            if (profile.hasPin) {
                                Icon(
                                    Icons.Default.Lock,
                                    contentDescription = "PIN Protected",
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), modifier = Modifier.padding(horizontal = 4.dp))
            Spacer(Modifier.height(4.dp))

            // Action: Add Profile
            val addInteraction = remember { MutableInteractionSource() }
            val isAddHovered by addInteraction.collectIsHoveredAsState()
            val isAddFocused by addInteraction.collectIsKeyboardFocusedAsState()
            val addHighlight = isAddHovered || isAddFocused
            val flyoutRowShape = RoundedCornerShape(10.dp)
            Surface(
                shape = flyoutRowShape,
                color = if (addHighlight) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f) else Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(flyoutRowShape)
                    .desktopInteractiveFocus(interactionSource = addInteraction, shape = flyoutRowShape)
                    .clickable(interactionSource = addInteraction, indication = null) {
                        showProfileFlyout = false
                        onNavigate(Config.ProfileEdit(profileId = null, switchOnCreate = true))
                    },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (addHighlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Add Profile",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = if (addHighlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            // Action: Manage Profiles Hub
            val manageInteraction = remember { MutableInteractionSource() }
            val isManageHovered by manageInteraction.collectIsHoveredAsState()
            val isManageFocused by manageInteraction.collectIsKeyboardFocusedAsState()
            val manageHighlight = isManageHovered || isManageFocused
            Surface(
                shape = flyoutRowShape,
                color = if (manageHighlight) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f) else Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(flyoutRowShape)
                    .desktopInteractiveFocus(interactionSource = manageInteraction, shape = flyoutRowShape)
                    .clickable(interactionSource = manageInteraction, indication = null) {
                        showProfileFlyout = false
                        onOpenProfileManager?.invoke()
                    },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Default.ManageAccounts,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (manageHighlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Manage Profiles",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = if (manageHighlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

private fun clockPatternHasSeconds(pattern: String): Boolean {
    var inLiteral = false
    for (ch in pattern) {
        if (ch == '\'') {
            inLiteral = !inLiteral
        } else if (!inLiteral && ch in charArrayOf('s', 'S', 'A', 'n', 'N')) {
            return true
        }
    }
    return false
}

@Composable
private fun ClockWidget(alignment: Alignment.Horizontal = Alignment.Start) {
    val mode by AppearanceConfig.clockMode.collectAsState()
    if (mode == ClockDisplayMode.HIDDEN) return

    val timeFormat by AppearanceConfig.clockTimeFormat.collectAsState()
    val dateFormat by AppearanceConfig.clockDateFormat.collectAsState()
    val hasSeconds = remember(timeFormat) { clockPatternHasSeconds(timeFormat) }
    val timeFormatter = remember(timeFormat) {
        runCatching { java.time.format.DateTimeFormatter.ofPattern(timeFormat) }.getOrNull()
    }
    val dateFormatter = remember(dateFormat) {
        runCatching { java.time.format.DateTimeFormatter.ofPattern(dateFormat) }.getOrNull()
    }
    val isMinimized = com.lagradost.cloudstream3.desktop.ui.LocalWindowState.current?.isMinimized == true

    val now by produceState(
        initialValue = java.time.LocalDateTime.now(),
        key1 = hasSeconds,
        key2 = isMinimized,
    ) {
        value = java.time.LocalDateTime.now()
        if (isMinimized) return@produceState
        while (true) {
            val current = java.time.LocalDateTime.now()
            val delayMs = if (hasSeconds) {
                (1000L - (current.nano / 1_000_000L)).coerceIn(50L, 1000L)
            } else {
                val millisIntoMinute = current.second * 1000L + (current.nano / 1_000_000L)
                (60_000L - millisIntoMinute + 50L).coerceIn(200L, 60_200L)
            }
            delay(delayMs)
            value = java.time.LocalDateTime.now()
        }
    }

    val textAlign = if (alignment == Alignment.Start) androidx.compose.ui.text.style.TextAlign.Start else androidx.compose.ui.text.style.TextAlign.End
    val textShadow = androidx.compose.ui.graphics.Shadow(
        color = Color.Black.copy(alpha = 0.40f),
        offset = androidx.compose.ui.geometry.Offset(0f, 1f),
        blurRadius = 2f,
    )

    Column(
        horizontalAlignment = alignment,
        verticalArrangement = Arrangement.Center,
    ) {
        if (mode == ClockDisplayMode.TIME_ONLY || mode == ClockDisplayMode.BOTH) {
            Text(
                text = timeFormatter?.let { formatter ->
                    try {
                        now.format(formatter)
                    } catch (_: Exception) {
                        "--:--"
                    }
                } ?: "--:--",
                fontFamily = com.lagradost.cloudstream3.desktop.ui.theme.InterFontFamily,
                fontSize = if (mode == ClockDisplayMode.BOTH) 15.sp else 16.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp,
                color = Color.White,
                textAlign = textAlign,
                style = androidx.compose.ui.text.TextStyle(shadow = textShadow),
            )
        }
        if (mode == ClockDisplayMode.DATE_ONLY || mode == ClockDisplayMode.BOTH) {
            val isDateOnly = mode == ClockDisplayMode.DATE_ONLY
            Text(
                text = dateFormatter?.let { formatter ->
                    try {
                        now.format(formatter)
                    } catch (_: Exception) {
                        "---"
                    }
                } ?: "---",
                fontFamily = com.lagradost.cloudstream3.desktop.ui.theme.InterFontFamily,
                fontSize = if (isDateOnly) 14.5.sp else 12.sp,
                fontWeight = if (isDateOnly) FontWeight.SemiBold else FontWeight.Normal,
                letterSpacing = 0.2.sp,
                color = if (isDateOnly) Color.White else Color.White.copy(alpha = 0.70f),
                textAlign = textAlign,
                style = androidx.compose.ui.text.TextStyle(shadow = textShadow),
            )
        }
    }
}
